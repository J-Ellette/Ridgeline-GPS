"""Forest Service roads and trails with their numbers (Session X1), as one PMTiles overlay on R2.

    python tools/mapbuild/fsroads.py               # builds work/fsroads-us.pmtiles
    python tools/mapbuild/publish.py us --product fsroads --prune   # then publishes it (the owner's job)

X1 set out to show FSTopo, the Forest Service's topographic map. FSTopo is now published as the Forest Service
Basemap, a vector tile service on ArcGIS Online, and part of its road data comes from licensed HERE data (through
the HIFLD dataset). So the overlay is built instead from the Forest Service's own data, the same data FSTopo
draws its forest roads and trails from, published in the Enterprise Data Warehouse (EDW) and public domain:
  - National Forest System roads (EDW_RoadBasic_01): about 174,000, each with its route number as signed
    ("330", "1001A"), name, operational maintenance level and surface;
  - National Forest System trails (EDW_TrailNFSPublish_01): about 86,000, each with its trail number and name.
Only land trails are kept (not snow or water trails). MVUM, the motor vehicle use map, belongs to the Offroad app,
so who may drive a road isn't carried: only what the road is built for ("High-clearance vehicles").

What a feature carries: kind ("road" or "trail"), ref (the number), name, and for roads level and surface in
plain words. Vector tiles, zoom 9 to 14. Needs Java 21 for Planetiler (build.py downloads it); nothing else beyond
the standard library.
"""
import argparse
import json
import re
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from easements import _get_json, log, tidy  # noqa: E402  (the same Forest Service server and the same tidying)

WORK = HERE / "work"
OUT = WORK / "fsroads"
ROADS = "https://apps.fs.usda.gov/arcx/rest/services/EDW/EDW_RoadBasic_01/MapServer/0"
TRAILS = "https://apps.fs.usda.gov/arcx/rest/services/EDW/EDW_TrailNFSPublish_01/MapServer/0"
PAGE = 1000
PAUSE_S = 0.5
MIN_ZOOM = 9
MAX_ZOOM = 14
# Lines are simplified on the server to about 5 m, which the map can't show at zoom 14 anyway.
OFFSET = 0.00005

# Operational maintenance level: what the road is kept up for today ("2 - HIGH CLEARANCE VEHICLES").
LEVELS = {"1": "Closed to vehicles", "2": "High-clearance vehicles", "3": "Passenger cars",
          "4": "Passenger cars", "5": "Passenger cars"}
# Surface codes ("AGG - CRUSHED AGGREGATE OR GRAVEL") in three words a hiker can use.
SURFACES = {"AC": "Paved", "BST": "Paved", "PCC": "Paved", "P": "Paved", "AGG": "Gravel", "IMP": "Dirt",
            "NAT": "Dirt", "CSOIL": "Dirt", "FSOIL": "Dirt"}
# A number as the Forest Service records it. Regions write them differently ("330", "1001A", "17N03",
# "0260-050-05", "C020I", "1500655"), so any short code with a digit counts, kept exactly as recorded.
NUMBER = re.compile(r"^(?=.*[0-9])[0-9A-Z][0-9A-Z./-]{0,11}$")


def number(raw: str | None) -> str:
    """The route or trail number as the sign shows it, or "" when the record holds something else (a name, "NA")."""
    text = re.sub(r"\s+", "", (raw or "").upper())
    return text if NUMBER.match(text) else ""


def trail_number(raw: str | None) -> str:
    """A trail number without the leading zeros the Forest Service pads some with ("0679.A" is signed 679.A, and
    the trail page says so too). Road numbers keep theirs: some regions really write them ("0260-050-05")."""
    ref = number(raw)
    return re.sub(r"^0+(?=[0-9])", "", ref)


def level(raw: str | None) -> str:
    return LEVELS.get((raw or "").strip()[:1], "")


def surface(raw: str | None) -> str:
    return SURFACES.get((raw or "").split("-")[0].strip().upper(), "")


def name(raw: str | None, ref: str) -> str:
    """A tidied name, dropping one that only repeats the number ("FS 330"), is itself a number ("1043") or says
    nothing ("UNNAMED")."""
    text = (raw or "").strip()
    bare = re.sub(r"^(FS|FR|NFSR|FDR|FSR|TR|TRAIL|ROAD|RD)\s*#?\s*", "", text, flags=re.I).replace(" ", "").upper()
    if not text or bare == ref or number(text) or text.upper() in ("UNNAMED", "UNKNOWN", "NA", "N/A", "NONE", "NO NAME"):
        return ""
    return tidy(text)


def fetch(layer: str, fields: str, reuse: bool = False) -> list[dict]:
    """Every feature of an EDW layer as GeoJSON in WGS84, in windows of object IDs (pages never exceed the server's
    limit). Kept in work/fsroads/raw-*.json; [reuse] reads that copy instead."""
    raw = OUT / f"raw-{layer.rstrip('/').split('/')[-3].lower()}.json"
    if reuse and raw.exists():
        return json.loads(raw.read_text(encoding="utf-8"))
    stats = _get_json(f"{layer}/query", {"where": "1=1", "f": "json", "outStatistics": json.dumps([
        {"statisticType": "min", "onStatisticField": "objectid", "outStatisticFieldName": "lo"},
        {"statisticType": "max", "onStatisticField": "objectid", "outStatisticFieldName": "hi"}])})
    a = {k.lower(): v for k, v in stats["features"][0]["attributes"].items()}
    lo, hi = int(a["lo"]), int(a["hi"])
    features = []
    for start in range(lo, hi + 1, PAGE):
        features += window(layer, fields, start, start + PAGE)
        if (start - lo) // PAGE % 50 == 0:
            log(f"  {start - lo:,} of {hi - lo:,} IDs; {len(features):,} features")
        time.sleep(PAUSE_S)
    raw.write_text(json.dumps(features, separators=(",", ":")), encoding="utf-8")
    return features


def window(layer: str, fields: str, start: int, end: int) -> list[dict]:
    """The features with object IDs in [start, end). The server now and then can't answer a page (HTTP 500, often
    one bad record): after the usual retries the window is split in two, down to a single record, which is skipped."""
    try:
        page = _get_json(f"{layer}/query", {
            "where": f"objectid >= {start} AND objectid < {end}", "outFields": fields, "returnGeometry": "true",
            "outSR": "4326", "geometryPrecision": 5, "maxAllowableOffset": OFFSET, "f": "geojson"})
        return page.get("features") or []
    except (OSError, ValueError) as e:
        if end - start <= 1:
            log(f"  skipped object {start} ({e})")
            return []
        mid = (start + end) // 2
        return window(layer, fields, start, mid) + window(layer, fields, mid, end)


def _props(f: dict) -> dict:
    return {k.lower(): v for k, v in (f.get("properties") or {}).items()}


def roads(features: list[dict]) -> list[dict]:
    out = []
    for f in features:
        p = _props(f)
        if not f.get("geometry"):
            continue
        ref = number(p.get("id"))
        out.append(feature(f["geometry"], "road", ref, name(p.get("name"), ref),
                           level(p.get("oper_maint_level")), surface(p.get("surface_type"))))
    return out


def trails(features: list[dict]) -> list[dict]:
    out = []
    for f in features:
        p = _props(f)
        if not f.get("geometry") or (p.get("trail_type") or "").upper() != "TERRA":
            continue
        ref = trail_number(p.get("trail_no"))
        out.append(feature(f["geometry"], "trail", ref, name(p.get("trail_name"), ref), "", ""))
    return out


def feature(geometry: dict, kind: str, ref: str, label: str, lvl: str, surf: str) -> dict:
    return {"type": "Feature", "geometry": geometry,
            "properties": {"kind": kind, "ref": ref, "name": label, "level": lvl, "surface": surf}}


def schema(lines: Path) -> str:
    """Planetiler's schema: one "fs" layer of lines; roads from zoom 9, trails from 10."""
    attributes = "".join(f"    - key: {k}\n" for k in ("kind", "ref", "name", "level", "surface"))
    return f"""schema_name: Ridgeline Forest Service roads and trails
schema_description: National Forest System roads and trails with their numbers (USDA Forest Service EDW, public domain)
attribution: USDA Forest Service
sources:
  lines:
    type: geojson
    local_path: {json.dumps(lines.resolve().as_posix())}
layers:
- id: fs
  features:
  - source: lines
    geometry: line
    min_zoom: {MIN_ZOOM}
    include_when:
      kind: road
    attributes:
{attributes}  - source: lines
    geometry: line
    min_zoom: {MIN_ZOOM + 1}
    include_when:
      kind: trail
    attributes:
{attributes}"""


def tiles(features: list[dict], output: Path, memory: str) -> None:
    from build import ensure_planetiler
    jar = ensure_planetiler()
    lines = OUT / "lines.geojson"
    with open(lines, "w", encoding="utf-8") as f:
        json.dump({"type": "FeatureCollection", "features": features}, f, separators=(",", ":"))
    spec = OUT / "fsroads.yml"
    spec.write_text(schema(lines), encoding="utf-8")
    subprocess.run(["java", f"-Xmx{memory}", "-jar", str(jar), "generate-custom", f"--schema={spec}",
                    f"--output={output}", "--force", f"--minzoom={MIN_ZOOM}", f"--maxzoom={MAX_ZOOM}"], check=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--memory", default="4g", help="Java heap for Planetiler")
    parser.add_argument("--reuse", action="store_true", help="use the last fetched copy in work/fsroads (development)")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    log("Forest Service roads")
    r = roads(fetch(ROADS, "objectid,id,name,oper_maint_level,surface_type", args.reuse))
    log(f"  {len(r):,} roads; {sum(1 for f in r if f['properties']['ref']):,} numbered")
    log("Forest Service trails")
    t = trails(fetch(TRAILS, "objectid,trail_no,trail_name,trail_type", args.reuse))
    log(f"  {len(t):,} land trails; {sum(1 for f in t if f['properties']['ref']):,} numbered")
    output = WORK / "fsroads-us.pmtiles"
    tiles(r + t, output, args.memory)
    log(f"Wrote {output} ({output.stat().st_size / 1e6:.1f} MB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
