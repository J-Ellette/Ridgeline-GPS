"""Builds the historic topo overlay: USGS Historical Topographic Map Collection sheets as one PMTiles file.

    python tools/mapbuild/historic.py CO UT AZ        # add states to the US build, then write the archive
    python tools/mapbuild/historic.py                 # just write the archive from what's built
    python tools/mapbuild/historic.py CO --bbox -105.4,39.95,-105.2,40.1   # a test patch (its own store)

For each map cell it keeps the oldest edition from before --max-year (default 1960) at a hiking
scale (1:24,000 to 1:125,000), downloads that sheet's GeoTIFF from USGS (public domain), crops the
map collar along the sheet's neatline, reprojects to Web Mercator and composites it with the others,
older maps on top. Output: work/historic-<store>.pmtiles (WebP tiles, transparent where there's no map).

Work is kept in work/historic/store-<store>.sqlite: each sheet's own tiles, and the finished tiles. A
run can be stopped at any point and picks up where it stopped. Adding states later only redoes the
tiles they touch. Each GeoTIFF is deleted once it's rendered.

Needs: pip install rasterio pillow pmtiles numpy  (rasterio bundles GDAL)
"""
import argparse
import concurrent.futures as cf
import csv
import io
import itertools
import json
import math
import os
import sqlite3
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
WORK = HERE / "work" / "historic"
INDEX_URL = "https://prd-tnm.s3.amazonaws.com/StagedProducts/Maps/Metadata/topomaps_all_legacy.zip"
GEOTIFF_URL = "https://prd-tnm.s3.amazonaws.com/StagedProducts/Maps/HistoricalTopo/GeoTIFF/{state}/{name}"
USER_AGENT = "ridgeline-gps-mapbuild"
SCALES = {"24000", "31680", "48000", "62500", "125000"}
TILE = 256
EARTH = 20037508.342789244
WEBP_QUALITY = 72
CHUNK = 400

SCHEMA = """
CREATE TABLE IF NOT EXISTS sheets (
    scan_id TEXT PRIMARY KEY, state TEXT, name TEXT, year INTEGER, scale INTEGER,
    w REAL, s REAL, e REAL, n REAL, prec INTEGER, status TEXT);
CREATE TABLE IF NOT EXISTS sheet_tiles (id INTEGER PRIMARY KEY, x INTEGER, y INTEGER, scan_id TEXT, full INTEGER, data BLOB);
CREATE UNIQUE INDEX IF NOT EXISTS sheet_tiles_xy ON sheet_tiles (x, y, scan_id);
CREATE TABLE IF NOT EXISTS out (tile_id INTEGER PRIMARY KEY, data BLOB);
CREATE TABLE IF NOT EXISTS dirty (z INTEGER, x INTEGER, y INTEGER, PRIMARY KEY (z, x, y)) WITHOUT ROWID;
"""


def year(row) -> int:
    try:
        return int(row["Date On Map"][:4])
    except ValueError:
        return 9999


def load_index() -> list[dict]:
    csv_path = WORK / "topomaps_all.csv"
    if not csv_path.exists():
        zip_path = WORK / "topomaps_all_legacy.zip"
        fetch(INDEX_URL, zip_path)
        with zipfile.ZipFile(zip_path) as z:
            z.extractall(WORK)
    with open(csv_path, encoding="utf-8", errors="replace") as f:
        return list(csv.DictReader(f))


def select(rows: list[dict], state: str, max_year: int, bbox) -> list[dict]:
    """The oldest qualifying edition per map cell; one scan of it (georeferenced NAD27 first, then the largest file)."""
    best = {}
    for r in rows:
        if r["Primary State"] != state or r["Version"] != "Historical" or r["Scale"] not in SCALES or not r["Scan ID"]:
            continue
        if year(r) > max_year:
            continue
        if bbox and not (float(r["W Long"]) < bbox[2] and float(r["E Long"]) > bbox[0] and float(r["S Lat"]) < bbox[3] and float(r["N Lat"]) > bbox[1]):
            continue
        key = (year(r), 0 if "NAD" in r["Datum"] else 1, -int(r["Byte Count"] or 0))
        current = best.get(r["Cell ID"])
        if current is None or key < current[0]:
            best[r["Cell ID"]] = (key, r)
    return [v[1] for v in best.values()]


def precedence(r: dict) -> int:
    """Lower is drawn on top: the oldest map wins, but 1:125,000 sheets count as 15 years newer, so a
    detailed sheet of the same era beats them and they fill gaps."""
    return year(r) + (15 if r["Scale"] == "125000" else 0)


def geotiff_name(r: dict) -> str:
    """The GeoTIFF shares its name with the sheet's PDF (USGS drops full stops, e.g. "Mt Harris")."""
    link = r.get("Download Product S3") or ""
    if link.endswith("_geo.pdf"):
        return urllib.parse.unquote(link.rsplit("/", 1)[1])[: -len(".pdf")] + ".tif"
    return f"{r['Primary State']}_{r['Map Name'].replace('.', '')}_{r['Scan ID']}_{year(r)}_{r['Scale']}_geo.tif"


def fetch(url: str, path: Path) -> None:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    tmp = path.with_suffix(path.suffix + ".part")
    with urllib.request.urlopen(request, timeout=120) as response, open(tmp, "wb") as out:
        while chunk := response.read(1 << 20):
            out.write(chunk)
    tmp.replace(path)


def download_one(r: dict):
    """(path, None) when downloaded, (None, "missing") for a scan USGS doesn't have, (None, error) otherwise."""
    folder = WORK / "tif" / r["Primary State"]
    folder.mkdir(parents=True, exist_ok=True)
    name = geotiff_name(r)
    path = folder / name
    if path.exists():
        return path, None
    for attempt in range(3):
        try:
            fetch(GEOTIFF_URL.format(state=r["Primary State"], name=urllib.parse.quote(name)), path)
            return path, None
        except urllib.error.HTTPError as e:
            if e.code in (403, 404):
                return None, "missing"
            error = str(e)
        except Exception as e:  # noqa: BLE001 - network trouble: try again, then leave it for the next run
            error = str(e)
        time.sleep(5 * (attempt + 1))
    return None, error


def tile_bounds(z: int, x: int, y: int):
    size = 2 * EARTH / (1 << z)
    return -EARTH + x * size, EARTH - (y + 1) * size, -EARTH + (x + 1) * size, EARTH - y * size


def lonlat_to_tile(lon: float, lat: float, z: int):
    n = 1 << z
    x = (lon + 180) / 360 * n
    y = (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n
    return x, y


def encode(rgba: np.ndarray) -> bytes:
    """WebP; without an alpha channel when the tile is fully covered."""
    from PIL import Image

    buffer = io.BytesIO()
    if rgba[:, :, 3].min() == 255:
        Image.fromarray(np.ascontiguousarray(rgba[:, :, :3]), "RGB").save(buffer, "WEBP", quality=WEBP_QUALITY, method=4)
    else:
        Image.fromarray(np.ascontiguousarray(rgba), "RGBA").save(buffer, "WEBP", quality=WEBP_QUALITY, method=4)
    return buffer.getvalue()


def decode(data: bytes) -> np.ndarray:
    from PIL import Image

    return np.asarray(Image.open(io.BytesIO(data)).convert("RGBA"))


def render_sheet(r: dict, path: str, z: int) -> list[tuple[int, int, int, bytes]]:
    """Warps one sheet into z-level tiles masked to its neatline: [(x, y, fully covered, webp)].
    Runs in a worker process."""
    import rasterio
    from rasterio import features, warp
    from rasterio.enums import Resampling

    w, s, e, n = float(r["W Long"]), float(r["S Lat"]), float(r["E Long"]), float(r["N Lat"])
    tiles = []
    with rasterio.open(path) as src:
        # Neatline in the sheet's own CRS (its datum, usually NAD27), then into Web Mercator through
        # the same transformation as the pixels, so crop and image line up.
        datum_crs = "EPSG:4269" if "83" in r["Datum"] else "EPSG:4267"
        ring_lon = [w + (e - w) * t / 20 for t in range(21)] + [e] * 21 + [e - (e - w) * t / 20 for t in range(21)] + [w] * 21
        ring_lat = [s] * 21 + [s + (n - s) * t / 20 for t in range(21)] + [n] * 21 + [n - (n - s) * t / 20 for t in range(21)]
        sx, sy = warp.transform(datum_crs, src.crs, ring_lon, ring_lat)
        mx, my = warp.transform(src.crs, "EPSG:3857", sx, sy)
        neatline = {"type": "Polygon", "coordinates": [list(zip(mx, my)) + [(mx[0], my[0])]]}

        x0, y0 = lonlat_to_tile(w, n, z)
        x1, y1 = lonlat_to_tile(e, s, z)
        tx0, ty0, tx1, ty1 = int(x0), int(y0), int(x1), int(y1)
        # Palette or grey scans: index values can't be blended, so resample them nearest-neighbour.
        lut = None
        if src.count == 1:
            try:
                cmap = src.colormap(1)
                lut = np.array([cmap.get(i, (255, 255, 255, 255))[:3] for i in range(256)], dtype=np.uint8)
            except ValueError:
                lut = None
        resampling = Resampling.bilinear if src.count >= 3 else Resampling.nearest
        bands = list(range(1, min(src.count, 3) + 1))
        source = src.read(bands)
        # Blocks of 8 x 8 tiles keep memory small on big sheets.
        for by in range(ty0, ty1 + 1, 8):
            for bx in range(tx0, tx1 + 1, 8):
                bx1 = min(bx + 7, tx1)
                by1 = min(by + 7, ty1)
                left, _, _, top = tile_bounds(z, bx, by)
                _, bottom, right, _ = tile_bounds(z, bx1, by1)
                width = (bx1 - bx + 1) * TILE
                height = (by1 - by + 1) * TILE
                block_transform = rasterio.transform.from_bounds(left, bottom, right, top, width, height)
                mask = features.geometry_mask([neatline], out_shape=(height, width), transform=block_transform, invert=True)
                if not mask.any():
                    continue
                data = np.zeros((len(bands), height, width), dtype=np.uint8)
                warp.reproject(
                    source, data, src_transform=src.transform, src_crs=src.crs,
                    dst_transform=block_transform, dst_crs="EPSG:3857", resampling=resampling,
                )
                if len(bands) == 1:
                    data = lut[data[0]].transpose(2, 0, 1) if lut is not None else np.repeat(data, 3, axis=0)
                for ty in range(by, by1 + 1):
                    for tx in range(bx, bx1 + 1):
                        oy = (ty - by) * TILE
                        ox = (tx - bx) * TILE
                        tile_mask = mask[oy:oy + TILE, ox:ox + TILE]
                        if not tile_mask.any():
                            continue
                        rgb = data[:, oy:oy + TILE, ox:ox + TILE]
                        rgba = np.dstack([rgb[0], rgb[1], rgb[2], (tile_mask * 255).astype(np.uint8)])
                        tiles.append((tx, ty, int(tile_mask.all()), encode(rgba)))
    return tiles


def open_store(path: Path) -> sqlite3.Connection:
    db = sqlite3.connect(path, timeout=60)
    db.execute("PRAGMA journal_mode=WAL")
    db.execute("PRAGMA synchronous=NORMAL")
    db.executescript(SCHEMA)
    return db


def record(db: sqlite3.Connection, r: dict, status: str) -> None:
    db.execute(
        "INSERT OR REPLACE INTO sheets VALUES (?,?,?,?,?,?,?,?,?,?,?)",
        (r["Scan ID"], r["Primary State"], r["Map Name"], year(r), int(r["Scale"]),
         float(r["W Long"]), float(r["S Lat"]), float(r["E Long"]), float(r["N Lat"]), precedence(r), status),
    )


def render(db: sqlite3.Connection, todo: list[dict], z: int, workers: int) -> None:
    """Downloads and renders sheets in parallel, keeping a few scans ahead on disk, and stores each
    sheet's tiles in one transaction, so an interrupted run loses at most the sheets in progress."""
    slim_keys = ("W Long", "S Lat", "E Long", "N Lat", "Datum")
    queue = list(todo)
    ahead = workers * 2 + 4
    downloads, renders = {}, {}
    finished = failed = missing = 0
    started = time.time()
    with cf.ThreadPoolExecutor(4) as net, cf.ProcessPoolExecutor(workers) as cpu:
        while queue or downloads or renders:
            while queue and len(downloads) + len(renders) < ahead:
                r = queue.pop(0)
                downloads[net.submit(download_one, r)] = r
            done, _ = cf.wait(list(downloads) + list(renders), return_when=cf.FIRST_COMPLETED)
            for future in done:
                if future in downloads:
                    r = downloads.pop(future)
                    path, problem = future.result()
                    if path is not None:
                        renders[cpu.submit(render_sheet, {k: r[k] for k in slim_keys}, str(path), z)] = (r, path)
                        continue
                    if problem == "missing":
                        record(db, r, "missing")
                        db.commit()
                        missing += 1
                    else:
                        print(f"  {r['Primary State']} {r['Map Name']}: download failed ({problem}); next run tries again", flush=True)
                        failed += 1
                    continue
                r, path = renders.pop(future)
                label = f"{r['Primary State']} {r['Map Name']} {year(r)} 1:{r['Scale']}"
                try:
                    tiles = future.result()
                except Exception as e:  # noqa: BLE001 - one bad scan shouldn't stop the build
                    print(f"  {label}: failed ({e})", flush=True)
                    record(db, r, "failed")
                    db.commit()
                    failed += 1
                    path.unlink(missing_ok=True)
                    continue
                db.executemany(
                    "INSERT OR REPLACE INTO sheet_tiles (x, y, scan_id, full, data) VALUES (?,?,?,?,?)",
                    [(x, y, r["Scan ID"], full, data) for x, y, full, data in tiles],
                )
                db.executemany("INSERT OR IGNORE INTO dirty VALUES (?,?,?)", [(z, x, y) for x, y, _, _ in tiles])
                record(db, r, "done")
                db.commit()
                path.unlink(missing_ok=True)
                finished += 1
                rate = finished / max(time.time() - started, 1) * 3600
                print(f"[{finished + failed + missing}/{len(todo)}] {label}: {len(tiles)} tiles ({rate:.0f} sheets/hour)", flush=True)
    print(f"Rendered {finished}, missing {missing}, failed {failed}", flush=True)


def composite_chunk(db_path: str, tiles: list[tuple[int, int]], z: int):
    """Finished tiles at the sheets' zoom: sheets in precedence order, the oldest on top. Worker process."""
    from pmtiles.tile import zxy_to_tileid

    db = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True, timeout=60)
    results = []
    for x, y in tiles:
        rows = db.execute(
            "SELECT t.full, t.data FROM sheet_tiles t JOIN sheets s ON s.scan_id = t.scan_id "
            "WHERE t.x = ? AND t.y = ? AND s.status = 'done' ORDER BY s.prec, s.scan_id",
            (x, y),
        ).fetchall()
        if not rows:
            data = None
        elif len(rows) == 1 or rows[0][0]:
            data = rows[0][1]  # one sheet, or the top one covers the whole tile: its tile as it is
        else:
            canvas = np.zeros((TILE, TILE, 4), dtype=np.uint8)
            for _, sheet_data in reversed(rows):
                image = decode(sheet_data)
                covered = image[:, :, 3] > 0
                canvas[covered] = image[covered]
            data = encode(canvas)
        results.append((zxy_to_tileid(z, x, y), data))
    db.close()
    return results


def pyramid_chunk(db_path: str, tiles: list[tuple[int, int]], z: int):
    """Tiles at zoom z, each from its four children at z + 1. Worker process."""
    from PIL import Image
    from pmtiles.tile import zxy_to_tileid

    db = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True, timeout=60)
    results = []
    for x, y in tiles:
        canvas = np.zeros((TILE * 2, TILE * 2, 4), dtype=np.uint8)
        found = False
        for dx in (0, 1):
            for dy in (0, 1):
                row = db.execute("SELECT data FROM out WHERE tile_id = ?", (zxy_to_tileid(z + 1, x * 2 + dx, y * 2 + dy),)).fetchone()
                if row:
                    canvas[dy * TILE:(dy + 1) * TILE, dx * TILE:(dx + 1) * TILE] = decode(row[0])
                    found = True
        data = None
        if found:
            small = np.asarray(Image.fromarray(canvas, "RGBA").resize((TILE, TILE), Image.LANCZOS))
            data = encode(small) if small[:, :, 3].any() else None
        results.append((zxy_to_tileid(z, x, y), data))
    db.close()
    return results


def build(db: sqlite3.Connection, db_path: Path, min_zoom: int, max_zoom: int, workers: int) -> None:
    """Brings the finished tiles up to date: changed tiles at max_zoom, then their parents level by level."""
    for z in range(max_zoom, min_zoom - 1, -1):
        dirty = sorted(db.execute("SELECT x, y FROM dirty WHERE z = ?", (z,)).fetchall())
        if not dirty:
            continue
        chunks = [dirty[i:i + CHUNK] for i in range(0, len(dirty), CHUNK)]
        work = composite_chunk if z == max_zoom else pyramid_chunk
        started = time.time()
        with cf.ProcessPoolExecutor(workers) as pool:
            results = pool.map(work, itertools.repeat(str(db_path)), chunks, itertools.repeat(z))
            for i, (chunk, chunk_results) in enumerate(zip(chunks, results), 1):
                for tile_id, data in chunk_results:
                    if data is None:
                        db.execute("DELETE FROM out WHERE tile_id = ?", (tile_id,))
                    else:
                        db.execute("INSERT OR REPLACE INTO out VALUES (?, ?)", (tile_id, data))
                if z > min_zoom:
                    db.executemany("INSERT OR IGNORE INTO dirty VALUES (?,?,?)", {(z - 1, x // 2, y // 2) for x, y in chunk})
                db.executemany("DELETE FROM dirty WHERE z = ? AND x = ? AND y = ?", [(z, x, y) for x, y in chunk])
                db.commit()
                if i % 50 == 0 or i == len(chunks):
                    print(f"  zoom {z}: {min(i * CHUNK, len(dirty))}/{len(dirty)} tiles ({time.time() - started:.0f} s)", flush=True)


def write_pmtiles(db: sqlite3.Connection, output: Path, min_zoom: int, max_zoom: int) -> None:
    from pmtiles.tile import Compression, TileType
    from pmtiles.writer import Writer

    sheets = db.execute("SELECT name, year, scale, w, s, e, n FROM sheets WHERE status = 'done' ORDER BY state, name").fetchall()
    west = min(r[3] for r in sheets)
    south = min(r[4] for r in sheets)
    east = max(r[5] for r in sheets)
    north = max(r[6] for r in sheets)
    tmp = output.with_suffix(".pmtiles.part")
    with open(tmp, "wb") as f:
        writer = Writer(f)
        for tile_id, data in db.execute("SELECT tile_id, data FROM out ORDER BY tile_id"):
            writer.write_tile(tile_id, data)
        writer.finalize(
            {
                "tile_type": TileType.WEBP,
                "tile_compression": Compression.NONE,
                "min_zoom": min_zoom,
                "max_zoom": max_zoom,
                "min_lon_e7": int(west * 1e7), "min_lat_e7": int(south * 1e7),
                "max_lon_e7": int(east * 1e7), "max_lat_e7": int(north * 1e7),
                "center_zoom": min_zoom + 2,
                "center_lon_e7": int((west + east) / 2 * 1e7), "center_lat_e7": int((south + north) / 2 * 1e7),
            },
            {
                "name": "Ridgeline GPS historic topo maps",
                "attribution": "USGS Historical Topographic Map Collection",
                "sheets": [{"name": r[0], "year": r[1], "scale": r[2], "bounds": [r[3], r[4], r[5], r[6]]} for r in sheets],
            },
        )
    tmp.replace(output)
    print(f"Built {output} ({output.stat().st_size / 1e6:.0f} MB, {len(sheets)} sheets)", flush=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("states", nargs="*", help="Two-letter state codes to add, e.g. CO UT")
    parser.add_argument("--store", default="us", help="Name of the build (default us); output work/historic-<store>.pmtiles")
    parser.add_argument("--max-year", type=int, default=1960)
    parser.add_argument("--min-zoom", type=int, default=8)
    parser.add_argument("--max-zoom", type=int, default=15)
    parser.add_argument("--workers", type=int, default=max(1, (os.cpu_count() or 2) - 2))
    parser.add_argument("--bbox", help="west,south,east,north: only sheets touching this box (for tests; uses the store 'test')")
    parser.add_argument("--no-archive", action="store_true", help="Render and update tiles, but don't write the archive yet")
    args = parser.parse_args()
    bbox = [float(v) for v in args.bbox.split(",")] if args.bbox else None
    store = "test" if bbox else args.store

    WORK.mkdir(parents=True, exist_ok=True)
    db_path = WORK / f"store-{store}.sqlite"
    db = open_store(db_path)
    if args.states:
        index = load_index()
        known = {row[0] for row in db.execute("SELECT scan_id FROM sheets WHERE status IN ('done', 'missing')")}
        todo = []
        for state in args.states:
            sheets = select(index, state.upper(), args.max_year, bbox)
            new = [r for r in sheets if r["Scan ID"] not in known]
            print(f"{state.upper()}: {len(sheets)} sheets, {len(new)} to do ({sum(int(r['Byte Count'] or 0) for r in new) / 1e9:.1f} GB)", flush=True)
            todo += new
        del index
        if todo:
            render(db, todo, args.max_zoom, args.workers)
    build(db, db_path, args.min_zoom, args.max_zoom, args.workers)
    if not args.no_archive:
        write_pmtiles(db, HERE / "work" / f"historic-{store}.pmtiles", args.min_zoom, args.max_zoom)


if __name__ == "__main__":
    sys.exit(main())
