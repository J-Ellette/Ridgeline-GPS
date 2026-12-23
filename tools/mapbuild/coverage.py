"""FCC BDC outdoor mobile coverage (Session M6), as carrier and technology vector polygons.

An FCC username and API token are required (FCC_API_USERNAME and FCC_API_HASH). The public data API
requires an FCC account; never put credentials in this repository. Use --states 08 for Colorado, or
--states all for the US. --list prints file IDs and record counts without downloading them.
"""
import argparse
import gzip
import json
import math
import os
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.parse
import urllib.request
import urllib.error
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
WORK = HERE / "work"
OUT = WORK / "coverage"
API = "https://broadbandmap.fcc.gov/api/public/map"
API_ALTERNATE = "https://bdc.fcc.gov/api/public/map"
STATES_URL = "https://www2.census.gov/geo/tiger/GENZ2024/shp/cb_2024_us_state_500k.zip"
CARRIERS = {
    "att": ("AT&T", "AT&T Mobility", "AT&T Wireless", "New Cingular Wireless"),
    "tmobile": ("T-Mobile", "T-Mobile USA", "T-Mobile US", "T-Mobile Central"),
    "verizon": ("Verizon", "Cellco Partnership", "Verizon Wireless"),
}
TECH = {"4g": ("4G LTE", "LTE", "4G"), "5g": ("5G-NR", "5G NR", "5G")}
MIN_ZOOM = 4
MAX_ZOOM = 11
SIMPLIFY = 0.001
RESOLUTION = 0.001
MIN_COMPONENT_CELLS = 4
NATIONWIDE_STATES = tuple(f"{n:02d}" for n in range(1, 57)
                          if n not in (3, 7, 14, 43, 52))
RATE_SECONDS = 13
_last_fcc_download = 0.0


class FccUnavailable(ValueError):
    pass


def request(path, headers=None, params=None):
    url = API + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, headers={"User-Agent": "RidgelineGPS-mapbuild", **(headers or {})})
    with urllib.request.urlopen(req, timeout=120) as response:
        return json.load(response)


def auth():
    username = os.environ.get("FCC_API_USERNAME")
    token = os.environ.get("FCC_API_HASH")
    if not username or not token:
        raise ValueError("Set FCC_API_USERNAME and FCC_API_HASH (the FCC's public data API token)")
    return {"username": username, "hash_value": token}


def dates(headers):
    return sorted({r["as_of_date"] for r in request("/listAsOfDates", headers)["data"]
                   if r.get("data_type") == "availability"})


def carrier(name):
    value = (name or "").lower().replace("&", "and").replace("-", " ").replace(".", "")
    for key, names in CARRIERS.items():
        for n in names:
            n = n.lower().replace("&", "and").replace("-", " ").replace(".", "")
            if value == n or value.startswith(n + " ") or value.startswith(n + " dba"):
                return key
    return None


def technology(code, description):
    value = str(code or "").lower()
    desc = str(description or "").lower().replace(" ", "").replace("-", "")
    if value in ("40", "400", "4g", "lte") or desc in ("4glte", "lte", "4g"):
        return "4g"
    if value in ("50", "500", "5g", "5gnr") or desc in ("5gnr", "5g"):
        return "5g"
    return None


def choose(rows, states):
    """Only raw provider outdoor mobile broadband; exclude hexagons, voice and in-vehicle/other settings."""
    chosen = {}
    for row in rows:
        key = carrier(row.get("provider_name"))
        tech = technology(row.get("technology_code"), row.get("technology_code_desc"))
        state = str(row.get("state_fips") or "").zfill(2)
        if (not key or not tech or row.get("category") != "Provider" or row.get("subcategory") != "Raw Coverage"
                or row.get("technology_type") != "Mobile Broadband" or (states != {"all"} and state not in states)):
            continue
        name = str(row.get("file_name") or "").lower()
        if any(x in name for x in ("vehicle", "indoor", "voice")):
            continue
        if "outdoor" not in name and "stationary" not in name and not any(x in name for x in ("mobile_broadband", "mobilebroadband")):
            continue
        # Some filings carry the outdoor stationary and in-vehicle shape in separate tables in the same raw file.
        group = (state, key, tech, str(row.get("provider_id") or row.get("provider_name") or key))
        previous = chosen.get(group)
        def rank(r):
            speed = str(r.get("speed_tier") or "")
            return (speed == "7/1", str(r.get("file_name") or ""), int(r.get("file_id") or 0))
        if previous is None or rank(row) > rank(previous):
            chosen[group] = row
    return chosen


def download(url, path, headers=None):
    if path.exists():
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_suffix(path.suffix + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": "RidgelineGPS-mapbuild", **(headers or {})})
    global _last_fcc_download
    if url.startswith(API + "/downloads/downloadFile/"):
        wait = RATE_SECONDS - (time.monotonic() - _last_fcc_download)
        if _last_fcc_download and wait > 0:
            time.sleep(wait)
        _last_fcc_download = time.monotonic()
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=180) as source, part.open("wb") as dest:
                shutil.copyfileobj(source, dest)
            break
        except urllib.error.HTTPError as e:
            if e.code not in (403, 422, 429) or attempt == 2:
                raise
            if attempt == 0:
                try:
                    message = json.loads(e.read(1000)).get("message")
                    if message:
                        print(f"FCC HTTP {e.code}: {str(message)[:200]}", flush=True)
                except (ValueError, OSError):
                    pass
            time.sleep(65 if e.code == 429 else 15 * (attempt + 1))
        except (urllib.error.URLError, TimeoutError):
            if attempt == 2:
                raise
            time.sleep(5 * (attempt + 1))
    part.replace(path)


def selected_states(value):
    if value == "all":
        return NATIONWIDE_STATES
    states = tuple(sorted({s.strip().zfill(2) for s in value.split(",") if s.strip()}))
    if not states or any(s not in NATIONWIDE_STATES for s in states):
        raise ValueError(f"Invalid state FIPS in {value!r}; use 50 states plus DC, or all")
    return states


def batches(states, size=5):
    if size < 1:
        raise ValueError("Batch size must be positive")
    return [",".join(states[i:i + size]) for i in range(0, len(states), size)]


def scope(states):
    return "nationwide" if set(states) == set(NATIONWIDE_STATES) else "colorado" if set(states) == {"08"} else "partial"


def resolution_for(state):
    # Alaska's bounding box spans the date line; Hawaii's spans distant islands. Keep their rasters
    # within runner memory without changing Colorado's grid.
    return {"02": 0.003, "15": 0.002}.get(state, RESOLUTION)


def feature(geometry, carrier_id, tech, display, extent=False, state=None, filing=None):
    props = {"carrier": carrier_id, "tech": tech, "display": display, "extent": extent}
    if state:
        props["state"] = state
    if filing:
        props["filing"] = filing
    return {"type": "Feature", "geometry": geometry, "properties": props}


def boundary(state, cache):
    import shapefile
    if not cache.exists():
        download(STATES_URL, cache)
    with zipfile.ZipFile(cache) as archive:
        name = next(n for n in archive.namelist() if n.endswith(".shp"))
        base = name[:-4]
        with archive.open(name) as shp, archive.open(base + ".dbf") as dbf, archive.open(base + ".shx") as shx:
            reader = shapefile.Reader(shp=shp, dbf=dbf, shx=shx)
            for sr in reader.iterShapeRecords():
                if str(sr.record["STATEFP"]).zfill(2) == state:
                    return sr.shape.__geo_interface__
    raise ValueError(f"No Census boundary for state {state}")


def geometry_tables(path):
    """A raw FCC GeoPackage: select outdoor stationary/propagation polygons, never in-vehicle or hexagons."""
    import sqlite3
    with sqlite3.connect(path) as db:
        tables = [r[0] for r in db.execute("SELECT table_name FROM gpkg_geometry_columns")]
        for name in tables:
            lower = name.lower()
            if any(x in lower for x in ("hex", "h3", "vehicle", "indoor")):
                continue
            if len(tables) > 1 and not any(x in lower for x in ("outdoor", "stationary", "coverage", "propagation", "raw", "mobile")):
                continue
            yield name


def raw_archive(path, directory):
    if path.suffix.lower() == ".gpkg":
        return path
    with zipfile.ZipFile(path) as archive:
        members = [n for n in archive.namelist() if n.lower().endswith(".gpkg") and not n.startswith("__MACOSX")]
        if len(members) == 1:
            output = directory / Path(members[0]).name
            if not output.exists():
                archive.extract(members[0], directory)
                (directory / members[0]).replace(output)
            return output
        if members:
            raise ValueError(f"{path}: expected one GeoPackage, got {len(members)}")
        shapes = [n for n in archive.namelist() if n.lower().endswith(".shp") and not n.startswith("__MACOSX")]
        if len(shapes) != 1:
            raise ValueError(f"{path}: expected one GeoPackage or shapefile, got {len(shapes)} shapefiles")
        shp = shapes[0]
        for member in archive.namelist():
            if member.lower().rsplit(".", 1)[0] == shp.lower().rsplit(".", 1)[0] and member.lower().endswith((".shp", ".shx", ".dbf", ".prj")):
                archive.extract(member, directory)
        output = directory / (Path(shp).stem + ".gpkg")
        subprocess.run(["ogr2ogr", "-f", "GPKG", str(output), str(directory / shp)], check=True)
        return output


def download_raw(row, headers, archive, day=None):
    fid = row["file_id"]
    last = None
    for host in (API, API_ALTERNATE):
        for format_id in (2, 1):
            try:
                download(f"{host}/downloads/downloadFile/availability/{fid}/{format_id}", archive, headers)
                return day
            except urllib.error.HTTPError as e:
                if e.code not in (403, 422):
                    raise
                last = e
                print(f"FCC file {fid}, format {format_id}, {host}: HTTP {e.code}", flush=True)
                if host == API and format_id == 2 and day:
                    try:
                        rows = request(f"/downloads/listAvailabilityData/{day}", headers, {"category": "Provider", "technology_type": "Mobile Broadband"})["data"]
                    except urllib.error.HTTPError as listing:
                        if listing.code not in (403, 422, 429):
                            raise
                        rows = []
                    matching = [r for r in rows if str(r.get("provider_id")) == str(row.get("provider_id"))
                                and str(r.get("state_fips")).zfill(2) == str(row.get("state_fips")).zfill(2)
                                and technology(r.get("technology_code"), r.get("technology_code_desc")) == technology(row.get("technology_code"), row.get("technology_code_desc"))
                                and r.get("subcategory") == "Raw Coverage"]
                    if row.get("speed_tier"):
                        same_speed = [r for r in matching if r.get("speed_tier") == row["speed_tier"]]
                        if same_speed:
                            matching = same_speed
                    if matching:
                        latest = max(matching, key=lambda r: int(r["file_id"]))["file_id"]
                        if int(latest) > int(fid):
                            print(f"FCC replaced file {fid} with {latest}", flush=True)
                            fid = latest
                            try:
                                download(f"{API}/downloads/downloadFile/availability/{fid}/2", archive, headers)
                                return day
                            except urllib.error.HTTPError as replacement:
                                if replacement.code not in (403, 422):
                                    raise
    if day:
        prior = [d for d in dates(headers) if d < day]
        if prior:
            prior_day = prior[-1]
            rows = request(f"/downloads/listAvailabilityData/{prior_day}", headers, {"category": "Provider", "technology_type": "Mobile Broadband"})["data"]
            matching = choose(rows, {str(row["state_fips"]).zfill(2)})
            key = (str(row["state_fips"]).zfill(2), carrier(row.get("provider_name")),
                   technology(row.get("technology_code"), row.get("technology_code_desc")), str(row.get("provider_id")))
            old = matching.get(key)
            if old:
                for format_id in (2, 1):
                    try:
                        download(f"{API}/downloads/downloadFile/availability/{old['file_id']}/{format_id}", archive, headers)
                        print(f"FCC fallback: {row['state_fips']}/{row['provider_name']}/{row['technology_code']} uses {prior_day} (file {old['file_id']})", flush=True)
                        return prior_day
                    except urllib.error.HTTPError as e:
                        if e.code not in (403, 422):
                            raise
                        last = e
    raise FccUnavailable(f"FCC raw file {row['file_id']} unavailable as GeoPackage or shapefile (HTTP {last.code if last else 'unknown'})") from last


def grid_extent(geometry, resolution=RESOLUTION):
    from shapely.geometry import shape
    west, south, east, north = shape(geometry).bounds
    return (math.floor(west / resolution) * resolution, math.floor(south / resolution) * resolution,
            math.ceil(east / resolution) * resolution, math.ceil(north / resolution) * resolution)


def rasterize(raw, target, extent, resolution=RESOLUTION):
    """GDAL burns all records in native code. The grid is about 110 m at the equator."""
    tables = list(geometry_tables(raw))
    if not tables:
        raise ValueError(f"No outdoor raw polygon layer in {raw}")
    for table in tables:
        cmd = ["gdal_rasterize", "-burn", "1", "-l", table]
        if not target.exists():
            cmd += ["-ot", "Byte", "-of", "GTiff", "-co", "COMPRESS=DEFLATE", "-co", "TILED=YES",
                    "-init", "0", "-a_srs", "EPSG:4326", "-tr", str(resolution), str(resolution), "-te", *(str(v) for v in extent)]
        cmd += [str(raw), str(target)]
        subprocess.run(cmd, check=True)
    if not target.exists() or target.stat().st_size == 0:
        raise ValueError(f"No raster created for {raw}")


def polygons(path, values=False, simplify=SIMPLIFY):
    """Connected grid cells, vectorized once per technology (or per carrier union), not per FCC record."""
    import rasterio
    from rasterio.features import shapes
    from shapely.geometry import mapping, shape
    with rasterio.open(path) as src:
        data = src.read(1)
        if not data.any():
            raise ValueError(f"No outdoor raw polygons in {path}")
        for geom, value in shapes(data, mask=data > 0, connectivity=4, transform=src.transform):
            if value:
                g = shape(geom).simplify(simplify, preserve_topology=True)
                if not g.is_empty and g.geom_type in ("Polygon", "MultiPolygon"):
                    yield (mapping(g), int(value)) if values else mapping(g)


def carrier_technologies(rasters, target):
    import numpy as np
    import rasterio
    from scipy.ndimage import binary_closing, label
    first_tech = next(iter(rasters))
    with rasterio.open(rasters[first_tech]) as first:
        profile = first.profile
        data = np.zeros(first.shape, dtype="uint8")
    for tech, raster in rasters.items():
        flag = {"4g": 1, "5g": 2}[tech]
        with rasterio.open(raster) as src:
            if src.transform != profile["transform"] or src.shape != data.shape:
                raise ValueError("Coverage rasters don't share a grid")
            raw = src.read(1) > 0
            # FCC's modelled polygons can leave single-cell seams; join those, not multi-cell gaps.
            closed = binary_closing(raw, structure=np.ones((3, 3), dtype=bool)) | raw
            components, count = label(closed, structure=np.ones((3, 3), dtype=bool))
            sizes = np.bincount(components.ravel(), minlength=count + 1)
            sizes[0] = 0
            closed &= sizes[components] >= MIN_COMPONENT_CELLS
            data[closed] |= flag
            print(f"{tech}: {np.count_nonzero(raw):,} cells; {np.count_nonzero(closed):,} after joining seams and removing tiny islands", flush=True)
    with rasterio.open(target, "w", **profile) as dst:
        dst.write(data, 1)
    return target


def state_features(state, chosen, headers, output, states_cache, day=None, missing=None):
    """One state's raw files are temporary; only the final vector features escape this function."""
    boundaries = boundary(state, states_cache)
    grouped = {}
    source_dates = {}
    with tempfile.TemporaryDirectory(prefix=f"{state}-", dir=output) as temporary:
        root = Path(temporary)
        for (s, carrier_id, tech, _provider), row in sorted(chosen.items()):
            if s != state:
                continue
            archive = root / f"{row['file_id']}.zip"
            try:
                source_date = download_raw(row, headers, archive, day)
                if source_date:
                    source_dates[(carrier_id, tech)] = min(source_dates.get((carrier_id, tech), source_date), source_date)
                print(f"{state}/{carrier_id}/{tech}: {archive.stat().st_size:,} raw bytes", flush=True)
                raw = raw_archive(archive, root)
                raster = root / f"{carrier_id}-{tech}.tif"
                rasterize(raw, raster, grid_extent(boundaries, resolution_for(state)), resolution_for(state))
                grouped.setdefault(carrier_id, {})[tech] = raster
                print(f"{state}/{carrier_id}/{tech}: rasterized", flush=True)
            except FccUnavailable as e:
                other = [t for s, c, t, _ in chosen if s == state and c == carrier_id and t != tech]
                if not other:
                    raise
                print(f"{state}/{carrier_id}/{tech}: unavailable; keeping {', '.join(sorted(set(other)))} only ({e})", flush=True)
                if missing is not None:
                    missing.append(f"{state}/{carrier_id}/{tech}")
            finally:
                archive.unlink(missing_ok=True)
                if archive.suffix == ".zip":
                    for gpkg in root.glob("*.gpkg"):
                        gpkg.unlink(missing_ok=True)
        for carrier_id, technologies in grouped.items():
            yield feature(boundaries, carrier_id, "extent", False, True, state)
            union = carrier_technologies(technologies, root / f"{carrier_id}-union.tif")
            count = 0
            for geom, value in polygons(union, values=True, simplify=resolution_for(state)):
                tech = {1: "4g", 2: "5g", 3: "4g+5g"}[value]
                source = min(source_dates.get((carrier_id, t), day or "9999") for t in (("4g", "5g") if value == 3 else (tech,)))
                yield feature(geom, carrier_id, tech, True, state=state, filing=source if source != "9999" else None)
                count += 1
            print(f"{state}/{carrier_id}: vectorized {count:,} features", flush=True)


def make_features(chosen, headers, output, states_cache, states=None, day=None, missing=None):
    for state in states or sorted({k[0] for k in chosen}):
        yield from state_features(state, chosen, headers, output, states_cache, day, missing)


def batch_summary(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write_batch(states, chosen, headers, directory, states_cache, batch_id, day=None):
    directory.mkdir(parents=True, exist_ok=True)
    data = directory / f"coverage-batch-{batch_id}.jsonl.gz"
    summary = directory / f"coverage-batch-{batch_id}.json"
    count = 0
    fallbacks = set()
    missing = missing_carriers(states, chosen)
    with gzip.open(data, "wt", encoding="utf-8") as out:
        for item in make_features(chosen, headers, directory, states_cache, states, day, missing):
            out.write(json.dumps(item, separators=(",", ":")) + "\n")
            count += 1
            p = item["properties"]
            if day and p.get("filing") and p["filing"] != day:
                fallbacks.add((p["state"], p["carrier"], p["tech"], p["filing"]))
    if not count:
        raise ValueError(f"Empty batch {batch_id}")
    summary.write_text(json.dumps({"id": batch_id, "states": list(states), "features": count,
                                   "files": sum(k[0] in states for k in chosen),
                                   "missing": sorted(set(missing)), "date": day,
                                   "fallbacks": [list(v) for v in sorted(fallbacks)]}), encoding="utf-8")
    print(f"Batch {batch_id}: {count:,} features, {data.stat().st_size:,} compressed bytes", flush=True)


def batch_features(directory, states, day=None):
    expected = set(states)
    seen = set()
    files = 0
    for summary in sorted(directory.glob("coverage-batch-*.json")):
        info = batch_summary(summary)
        if day and info.get("date") and info["date"] != day:
            raise ValueError(f"{summary.name}: filing {info['date']} does not match {day}")
        current = set(info["states"])
        if not current or info["features"] <= 0 or info["files"] <= 0:
            raise ValueError(f"Empty batch: {summary.name}")
        if seen & current:
            raise ValueError(f"Duplicate states in batches: {sorted(seen & current)}")
        if current - expected:
            raise ValueError(f"Unexpected states in {summary.name}: {sorted(current - expected)}")
        seen |= current
        files += info["files"]
        data = summary.with_suffix(".jsonl.gz")
        if not data.exists():
            raise ValueError(f"Missing batch data: {data}")
        count = 0
        with gzip.open(data, "rt", encoding="utf-8") as stream:
            for line in stream:
                yield json.loads(line)
                count += 1
        if count != info["features"]:
            raise ValueError(f"{data}: expected {info['features']} features, got {count}")
    if seen != expected:
        raise ValueError(f"Missing states in batches: {sorted(expected - seen)}")
    if not files:
        raise ValueError("Batches contain no FCC files")


def schema(path):
    return f"""schema_name: Ridgeline cell coverage
schema_description: FCC BDC carrier-claimed outdoor mobile coverage
attribution: Map layer based on FCC BDC
sources:
  coverage:
    type: geojson
    local_path: {json.dumps(path.resolve().as_posix())}
layers:
- id: coverage
  features:
  - source: coverage
    geometry: polygon
    min_zoom: {MIN_ZOOM}
    attributes:
    - key: carrier
    - key: tech
    - key: display
    - key: extent
    - key: state
    - key: filing
"""


def tiles(features, target, memory):
    from build import ensure_planetiler
    geo = target.parent / "coverage" / "coverage.geojson"
    geo.parent.mkdir(parents=True, exist_ok=True)
    count = 0
    with geo.open("w", encoding="utf-8") as stream:
        stream.write('{"type":"FeatureCollection","features":[')
        for item in features:
            if count:
                stream.write(",")
            stream.write(json.dumps(item, separators=(",", ":")))
            count += 1
        stream.write("]}")
    if not count:
        raise ValueError("Refusing to publish an empty coverage archive")
    spec = geo.parent / "coverage.yml"
    spec.write_text(schema(geo), encoding="utf-8")
    print(f"Tiling {count:,} features from {geo.stat().st_size:,} bytes of GeoJSON", flush=True)
    subprocess.run(["java", f"-Xmx{memory}", "-jar", str(ensure_planetiler()), "generate-custom",
                    f"--schema={spec}", f"--output={target}", "--force", f"--minzoom={MIN_ZOOM}",
                    f"--maxzoom={MAX_ZOOM}"], check=True)
    return count


def missing_carriers(states, chosen):
    missing = []
    for state in states:
        for carrier_id in CARRIERS:
            available = {tech for s, c, tech, _ in chosen if s == state and c == carrier_id}
            if not available:
                missing.append(f"{state}/{carrier_id}")
            elif set(TECH) - available:
                print(f"FCC has no {','.join(sorted(set(TECH) - available))} file for {state}/{carrier_id}; using {','.join(sorted(available))}", flush=True)
    return missing


def validate_files(states, chosen):
    missing = missing_carriers(states, chosen)
    for state in states:
        if not any(s == state for s, _, _, _ in chosen):
            raise ValueError(f"No carrier data at all for {state}")
    if missing:
        print(f"No matched FCC filing for {', '.join(missing)}; these carriers stay unknown there", flush=True)
    return missing


def filing(path, day, states, files, features, missing=(), fallbacks=()):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps({"date": day, "states": list(states), "scope": scope(states),
                                "files": files, "features": features, "missing": list(missing),
                                "fallbacks": list(fallbacks)}), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--date", help="FCC availability as-of date (YYYY-MM-DD); default: latest")
    parser.add_argument("--states", default="08", help="comma-separated FIPS, e.g. 08 for Colorado; all for nationwide")
    parser.add_argument("--list", action="store_true", help="list selected file IDs and names without downloading")
    parser.add_argument("--memory", default="6g")
    parser.add_argument("--output", type=Path, default=WORK / "coverage-us.pmtiles")
    parser.add_argument("--batch-plan", action="store_true", help="print the GitHub matrix without credentials")
    parser.add_argument("--batch-size", type=int, default=5)
    parser.add_argument("--batch-dir", type=Path, help="write one compressed JSONL batch, not PMTiles")
    parser.add_argument("--batch-id", default="0")
    parser.add_argument("--assemble", type=Path, help="assemble completed JSONL batches into PMTiles")
    args = parser.parse_args()
    states = selected_states(args.states)
    if args.batch_plan:
        print(json.dumps({"include": [{"id": str(i), "states": b} for i, b in enumerate(batches(states, args.batch_size))]}))
        return
    OUT.mkdir(parents=True, exist_ok=True)
    if args.assemble:
        if not args.date:
            raise ValueError("--assemble needs the FCC filing date")
        count = tiles(batch_features(args.assemble, states, args.date), args.output, args.memory)
        summaries = [batch_summary(p) for p in args.assemble.glob("coverage-batch-*.json")]
        filing(OUT / "filing.json", args.date, states, sum(s["files"] for s in summaries), count,
               [v for s in summaries for v in s.get("missing", [])],
               [v for s in summaries for v in s.get("fallbacks", [])])
        print(f"{args.output}: {args.output.stat().st_size:,} bytes", flush=True)
        return
    headers = auth()
    day = args.date or dates(headers)[-1]
    rows = request(f"/downloads/listAvailabilityData/{day}", headers, {"category": "Provider", "technology_type": "Mobile Broadband"})
    chosen = choose(rows["data"], set(states))
    for key, row in sorted(chosen.items()):
        print(key, row.get("file_id"), row.get("file_name"), row.get("record_count"))
    if not chosen:
        raise ValueError(f"No matching carrier raw outdoor mobile coverage for {day}/{args.states}")
    if args.list:
        return
    missing = validate_files(states, chosen)
    for state in sorted({m.split("/")[0] for m in missing}):
        names = sorted({str(r.get("provider_name")) for r in rows["data"] if str(r.get("state_fips")).zfill(2) == state
                        and r.get("subcategory") == "Raw Coverage" and r.get("technology_type") == "Mobile Broadband"})
        if names:
            print(f"{state}: other FCC raw providers: {', '.join(names)}", flush=True)
    if args.batch_dir:
        write_batch(states, chosen, headers, args.batch_dir, OUT / "states.zip", args.batch_id, day)
        return
    count = tiles(make_features(chosen, headers, OUT, OUT / "states.zip", states, day, missing), args.output, args.memory)
    filing(OUT / "filing.json", day, states, len(chosen), count, sorted(set(missing)))
    print(f"{len(chosen)} files, {count} features: {args.output} ({args.output.stat().st_size:,} bytes)")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.CalledProcessError) as e:
        sys.exit(str(e))
