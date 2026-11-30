"""Builds the historic topo overlay: USGS Historical Topographic Map Collection sheets as one PMTiles file.

    python tools/mapbuild/historic.py CO                       # Colorado
    python tools/mapbuild/historic.py CO --bbox -105.4,39.95,-105.2,40.1   # a test patch

For each map cell it keeps the oldest edition from before --max-year (default 1960) at a hiking
scale (1:24,000 to 1:125,000), downloads that sheet's GeoTIFF from USGS (public domain), crops the
map collar along the sheet's neatline, reprojects to Web Mercator and composites with older maps
on top. Output: work/historic-<state>.pmtiles (WebP tiles with transparency where there's no map).

Needs: pip install rasterio pillow pmtiles numpy  (rasterio bundles GDAL)
"""
import argparse
import concurrent.futures
import csv
import io
import json
import math
import sqlite3
import sys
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
    """Lower is drawn on top."""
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


def download(sheets: list[dict], state: str) -> list[tuple[dict, Path]]:
    folder = WORK / "tif" / state
    folder.mkdir(parents=True, exist_ok=True)

    def one(r):
        name = geotiff_name(r)
        path = folder / name
        if not path.exists():
            try:
                fetch(GEOTIFF_URL.format(state=state, name=urllib.parse.quote(name)), path)
            except Exception as e:  # noqa: BLE001 - a missing scan shouldn't stop the build
                print(f"  skip {name}: {e}")
                return None
        return r, path

    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        results = [x for x in pool.map(one, sheets) if x]
    print(f"{len(results)} of {len(sheets)} sheets available")
    return results


def tile_bounds(z: int, x: int, y: int):
    size = 2 * EARTH / (1 << z)
    return -EARTH + x * size, EARTH - (y + 1) * size, -EARTH + (x + 1) * size, EARTH - y * size


def lonlat_to_tile(lon: float, lat: float, z: int):
    n = 1 << z
    x = (lon + 180) / 360 * n
    y = (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n
    return x, y


def render_sheet(r: dict, path: Path, z: int, db: sqlite3.Connection) -> int:
    """Warps one sheet into z-level tiles, masked to its neatline, and paints it over what's there."""
    import rasterio
    from rasterio import features, warp
    from rasterio.enums import Resampling

    w, s, e, n = float(r["W Long"]), float(r["S Lat"]), float(r["E Long"]), float(r["N Lat"])
    with rasterio.open(path) as src:
        # Neatline in the sheet's own CRS (its datum, usually NAD27), then into Web Mercator through
        # the same transformation as the pixels, so crop and image line up.
        datum_crs = "EPSG:4267" if "27" in r["Datum"] else "EPSG:4269" if "83" in r["Datum"] else "EPSG:4267"
        ring_lon = [w + (e - w) * t / 20 for t in range(21)] + [e] * 21 + [e - (e - w) * t / 20 for t in range(21)] + [w] * 21
        ring_lat = [s] * 21 + [s + (n - s) * t / 20 for t in range(21)] + [n] * 21 + [n - (n - s) * t / 20 for t in range(21)]
        sx, sy = warp.transform(datum_crs, src.crs, ring_lon, ring_lat)
        mx, my = warp.transform(src.crs, "EPSG:3857", sx, sy)
        neatline = {"type": "Polygon", "coordinates": [list(zip(mx, my)) + [(mx[0], my[0])]]}

        x0, y0 = lonlat_to_tile(w, n, z)
        x1, y1 = lonlat_to_tile(e, s, z)
        tx0, ty0, tx1, ty1 = int(x0), int(y0), int(x1), int(y1)
        count = 0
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
        if True:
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
                            paint(db, z, tx, ty, rgba)
                            count += 1
        return count


def paint(db: sqlite3.Connection, z: int, x: int, y: int, rgba: np.ndarray) -> None:
    """Paints rgba over the stored tile (newer sheets were painted first, so older ones end up on top)."""
    row = db.execute("SELECT data FROM tiles WHERE z=? AND x=? AND y=?", (z, x, y)).fetchone()
    if row:
        base = np.frombuffer(row[0], dtype=np.uint8).reshape(TILE, TILE, 4).copy()
        top = rgba[:, :, 3:4] > 0
        base = np.where(top, rgba, base)
    else:
        base = rgba
    db.execute("INSERT OR REPLACE INTO tiles VALUES (?,?,?,?)", (z, x, y, np.ascontiguousarray(base).tobytes()))


def build_pyramid(db: sqlite3.Connection, max_zoom: int, min_zoom: int) -> None:
    from PIL import Image

    for z in range(max_zoom, min_zoom, -1):
        parents = {(x // 2, y // 2) for x, y in db.execute("SELECT x, y FROM tiles WHERE z=?", (z,))}
        for px, py in parents:
            canvas = np.zeros((TILE * 2, TILE * 2, 4), dtype=np.uint8)
            for dx in (0, 1):
                for dy in (0, 1):
                    row = db.execute("SELECT data FROM tiles WHERE z=? AND x=? AND y=?", (z, px * 2 + dx, py * 2 + dy)).fetchone()
                    if row:
                        canvas[dy * TILE:(dy + 1) * TILE, dx * TILE:(dx + 1) * TILE] = np.frombuffer(row[0], dtype=np.uint8).reshape(TILE, TILE, 4)
            small = np.asarray(Image.fromarray(canvas, "RGBA").resize((TILE, TILE), Image.LANCZOS))
            db.execute("INSERT OR REPLACE INTO tiles VALUES (?,?,?,?)", (z - 1, px, py, small.tobytes()))
        db.commit()
        print(f"  zoom {z - 1}: {len(parents)} tiles")


def write_pmtiles(db: sqlite3.Connection, output: Path, min_zoom: int, max_zoom: int, bounds, attribution: dict) -> None:
    from PIL import Image
    from pmtiles.tile import Compression, TileType, zxy_to_tileid
    from pmtiles.writer import Writer

    rows = []
    for z, x, y in db.execute("SELECT z, x, y FROM tiles"):
        rows.append((zxy_to_tileid(z, x, y), z, x, y))
    rows.sort()
    with open(output, "wb") as f:
        writer = Writer(f)
        for tile_id, z, x, y in rows:
            data = db.execute("SELECT data FROM tiles WHERE z=? AND x=? AND y=?", (z, x, y)).fetchone()[0]
            image = Image.fromarray(np.frombuffer(data, dtype=np.uint8).reshape(TILE, TILE, 4), "RGBA")
            buffer = io.BytesIO()
            image.save(buffer, "WEBP", quality=72, method=4)
            writer.write_tile(tile_id, buffer.getvalue())
        writer.finalize(
            {
                "tile_type": TileType.WEBP,
                "tile_compression": Compression.NONE,
                "min_zoom": min_zoom,
                "max_zoom": max_zoom,
                "min_lon_e7": int(bounds[0] * 1e7), "min_lat_e7": int(bounds[1] * 1e7),
                "max_lon_e7": int(bounds[2] * 1e7), "max_lat_e7": int(bounds[3] * 1e7),
                "center_zoom": min_zoom + 2,
                "center_lon_e7": int((bounds[0] + bounds[2]) / 2 * 1e7), "center_lat_e7": int((bounds[1] + bounds[3]) / 2 * 1e7),
            },
            attribution,
        )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("state", help="Two-letter state code, e.g. CO")
    parser.add_argument("--max-year", type=int, default=1960)
    parser.add_argument("--min-zoom", type=int, default=8)
    parser.add_argument("--max-zoom", type=int, default=15)
    parser.add_argument("--bbox", help="west,south,east,north: only sheets touching this box (for tests)")
    args = parser.parse_args()
    bbox = [float(v) for v in args.bbox.split(",")] if args.bbox else None

    WORK.mkdir(parents=True, exist_ok=True)
    sheets = select(load_index(), args.state, args.max_year, bbox)
    print(f"Selected {len(sheets)} sheets ({sum(int(r['Byte Count'] or 0) for r in sheets) / 1e9:.1f} GB)")
    available = download(sheets, args.state)

    suffix = args.state.lower() + ("-test" if bbox else "")
    db_path = WORK / f"tiles-{suffix}.sqlite"
    db_path.unlink(missing_ok=True)
    db = sqlite3.connect(db_path)
    db.execute("CREATE TABLE tiles (z INTEGER, x INTEGER, y INTEGER, data BLOB, PRIMARY KEY (z, x, y))")
    # Newest first, so older maps (painted later) end up on top: the oldest map wins. Coarse 1:125,000
    # sheets count as 15 years newer, so a detailed sheet of the same era beats them; they fill gaps.
    available.sort(key=lambda pair: -precedence(pair[0]))
    for i, (r, path) in enumerate(available, 1):
        try:
            n = render_sheet(r, path, args.max_zoom, db)
            print(f"[{i}/{len(available)}] {r['Map Name']} {year(r)} 1:{r['Scale']}: {n} tiles")
        except Exception as e:  # noqa: BLE001
            print(f"[{i}/{len(available)}] {r['Map Name']}: failed ({e})")
        db.commit()
    build_pyramid(db, args.max_zoom, args.min_zoom)

    west = min(float(r["W Long"]) for r, _ in available)
    south = min(float(r["S Lat"]) for r, _ in available)
    east = max(float(r["E Long"]) for r, _ in available)
    north = max(float(r["N Lat"]) for r, _ in available)
    output = HERE / "work" / f"historic-{suffix}.pmtiles"
    write_pmtiles(db, output, args.min_zoom, args.max_zoom, (west, south, east, north), {
        "name": "Ridgeline GPS historic topo maps",
        "attribution": "USGS Historical Topographic Map Collection",
        "sheets": [{"name": r["Map Name"], "year": year(r), "scale": int(r["Scale"]),
                    "bounds": [float(r["W Long"]), float(r["S Lat"]), float(r["E Long"]), float(r["N Lat"])]} for r, _ in available],
    })
    print(f"Built {output} ({output.stat().st_size / 1e6:.0f} MB)")


if __name__ == "__main__":
    main()
