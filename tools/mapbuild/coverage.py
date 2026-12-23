"""FCC BDC outdoor mobile coverage (Session M6), as carrier and technology vector polygons.

An FCC username and API token are required (FCC_API_USERNAME and FCC_API_HASH). The public data API
requires an FCC account; never put credentials in this repository. Use --states 08 for Colorado, or
--states all for the US. --list prints file IDs and record counts without downloading them.
"""
import argparse
import json
import os
import shutil
import subprocess
import sys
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
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=180) as source, part.open("wb") as dest:
                shutil.copyfileobj(source, dest)
            break
        except urllib.error.HTTPError as e:
            if e.code != 429 or attempt == 2:
                raise
            time.sleep(65)
        except (urllib.error.URLError, TimeoutError):
            if attempt == 2:
                raise
            time.sleep(5 * (attempt + 1))
    part.replace(path)


def feature(geometry, carrier_id, tech, display, extent=False):
    return {"type": "Feature", "geometry": geometry, "properties": {
        "carrier": carrier_id, "tech": tech, "display": display, "extent": extent}}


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


def geometries(path):
    """A raw FCC GeoPackage: select outdoor stationary/propagation polygons, never in-vehicle or hexagons."""
    import sqlite3
    from shapely import from_wkb, make_valid
    with sqlite3.connect(path) as db:
        tables = [r[0] for r in db.execute("SELECT table_name FROM gpkg_geometry_columns")]
        for name in tables:
            lower = name.lower()
            if any(x in lower for x in ("hex", "h3", "vehicle", "indoor")):
                continue
            if len(tables) > 1 and not any(x in lower for x in ("outdoor", "stationary", "coverage", "propagation", "raw", "mobile")):
                continue
            columns = [r[1] for r in db.execute(f'PRAGMA table_info("{name}")')]
            geo = db.execute("SELECT column_name FROM gpkg_geometry_columns WHERE table_name=?", (name,)).fetchone()[0]
            setting = next((c for c in columns if c.lower() in ("setting", "coverage_type", "environment", "environmnt", "type")), None)
            for row in db.execute(f'SELECT "{geo}"' + (f', "{setting}"' if setting else "") + f' FROM "{name}"'):
                if not row[0] or (setting and row[1] is not None and
                                  (str(row[1]).lower() not in ("0", "1", "2") and any(x in str(row[1]).lower() for x in ("vehicle", "indoor")))):
                    continue
                blob = row[0]
                if blob[:2] != b"GP":
                    continue
                flags = blob[3]
                envelope = (0, 32, 48, 48, 64)[(flags >> 1) & 7]
                geom = make_valid(from_wkb(blob[8 + envelope:]))
                if geom.geom_type in ("Polygon", "MultiPolygon") and not geom.is_empty:
                    yield geom


def raw_archive(path, directory):
    if path.suffix.lower() == ".gpkg":
        return path
    with zipfile.ZipFile(path) as archive:
        members = [n for n in archive.namelist() if n.lower().endswith(".gpkg") and not n.startswith("__MACOSX")]
        if len(members) != 1:
            raise ValueError(f"{path}: expected one GeoPackage, got {len(members)}")
        output = directory / Path(members[0]).name
        if not output.exists():
            archive.extract(members[0], directory)
            (directory / members[0]).replace(output)
        return output


def combine_shapes(shapes):
    from shapely import union_all
    return union_all(shapes).simplify(SIMPLIFY, preserve_topology=True)


def make_features(chosen, headers, output, states_cache):
    import shapely
    features = []
    grouped = {}
    for (state, carrier_id, tech, _provider), row in sorted(chosen.items()):
        archive = output / f"{row['file_id']}.zip"
        download(f"{API}/downloads/downloadFile/availability/{row['file_id']}/2", archive, headers)
        print(f"{state}/{carrier_id}/{tech}: {archive.stat().st_size:,} raw bytes")
        raw = raw_archive(archive, output)
        shapes = list(geometries(raw))
        if not shapes:
            raise ValueError(f"No outdoor raw polygons in {row['file_id']} ({state}, {carrier_id}, {tech})")
        grouped.setdefault((state, carrier_id), {}).setdefault(tech, []).extend(shapes)
    for (state, carrier_id), technologies in grouped.items():
        if not technologies:
            raise ValueError(f"Missing carrier technology for {state}/{carrier_id}")
        features.append(feature(boundary(state, states_cache), carrier_id, "extent", False, True))
        all_shapes = []
        for tech, shapes in technologies.items():
            all_shapes += shapes
            features.append(feature(shapely.geometry.mapping(combine_shapes(shapes)), carrier_id, tech, False))
        features.append(feature(shapely.geometry.mapping(combine_shapes(all_shapes)), carrier_id, "4g+5g", True))
    return features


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
"""


def tiles(features, target, memory):
    from build import ensure_planetiler
    if not features:
        raise ValueError("Refusing to publish an empty coverage archive")
    geo = OUT / "coverage.geojson"
    geo.write_text(json.dumps({"type": "FeatureCollection", "features": features}, separators=(",", ":")), encoding="utf-8")
    spec = OUT / "coverage.yml"
    spec.write_text(schema(geo), encoding="utf-8")
    subprocess.run(["java", f"-Xmx{memory}", "-jar", str(ensure_planetiler()), "generate-custom",
                    f"--schema={spec}", f"--output={target}", "--force", f"--minzoom={MIN_ZOOM}",
                    f"--maxzoom={MAX_ZOOM}"], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--date", help="FCC availability as-of date (YYYY-MM-DD); default: latest")
    parser.add_argument("--states", default="08", help="comma-separated FIPS, e.g. 08 for Colorado; all for nationwide")
    parser.add_argument("--list", action="store_true", help="list selected file IDs and names without downloading")
    parser.add_argument("--memory", default="6g")
    parser.add_argument("--output", type=Path, default=WORK / "coverage-us.pmtiles")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    headers = auth()
    day = args.date or dates(headers)[-1]
    states = {s.zfill(2) for s in args.states.split(",")}
    rows = request(f"/downloads/listAvailabilityData/{day}", headers, {"category": "Provider", "technology_type": "Mobile Broadband"})
    chosen = choose(rows["data"], states)
    for key, row in sorted(chosen.items()):
        print(key, row.get("file_id"), row.get("file_name"), row.get("record_count"))
    if not chosen:
        raise ValueError(f"No matching carrier raw outdoor mobile coverage for {day}/{args.states}")
    if args.list:
        return
    if states != {"all"}:
        for state in states:
            if not all(any(s == state and carrier == c and tech == t for s, carrier, tech, _ in chosen) for c in CARRIERS for t in TECH):
                raise ValueError(f"Missing carrier/technology for state {state}")
    if states == {"all"}:
        # Prevent silently losing a state or carrier in a later filing.
        if len({s for s, _, _, _ in chosen}) < 50:
            raise ValueError("Nationwide run found fewer than 50 states")
    features = make_features(chosen, headers, OUT, OUT / "states.zip")
    tiles(features, args.output, args.memory)
    (OUT / "filing.json").write_text(json.dumps({"date": day, "states": sorted(states), "files": len(chosen)}), encoding="utf-8")
    print(f"{len(chosen)} files, {len(features)} features: {args.output} ({args.output.stat().st_size:,} bytes)")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.CalledProcessError) as e:
        sys.exit(str(e))
