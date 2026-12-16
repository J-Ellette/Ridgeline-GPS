"""Public access easements for the app (Session D05): where a road or trail to public land crosses private land
on a federal easement, as one PMTiles overlay on R2.

    python tools/mapbuild/easements.py              # builds work/easements-us.pmtiles
    python tools/mapbuild/publish.py us --product easements --prune   # then publishes it (the owner's job)

Sources, both public domain, published under the MAPLand Act (2022) for app developers:
  - the Forest Service's MAPLand easement areas (EDW_MAPLandEasement_01, from April 2026): about 25,000 strips,
    mostly road corridors across private land;
  - the BLM's MAPLand easement lines and areas (BLM_Natl_MAPLand): about 4,900, mostly in the West.
The other agencies (NPS, FWS, Reclamation, the Army Corps) are added when they publish on the same standard.

What a feature carries: the agency, its unit ("Rocky Mountain Region", "Barstow Field Office"), a road or trail
name where the record has one, and, for the BLM, its restriction in plain words and the use it allows. Forest
Service records are mostly named after whoever granted the easement ("SMITH, JOHN A."): the app doesn't need a
landowner's name, so only the road and trail parts are kept ("Antone Creek Road No. 325.1", "Forest Road 2207").
The Forest Service's restriction field says the same thing on every record ("use restrictions may apply..."), so
the app says that once, with "Published easement: check local rules". Vector tiles, zoom 8 to 14.
Needs Java 21 for Planetiler (build.py downloads it); nothing else beyond the standard library.
"""
import argparse
import json
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
WORK = HERE / "work"
OUT = WORK / "easements"
UA = "RidgelineGPS-build/1.0"
FS_LAYER = "https://apps.fs.usda.gov/arcx/rest/services/EDW/EDW_MAPLandEasement_01/MapServer/0"
BLM_LINES = "https://gis.blm.gov/arcgis/rest/services/recreation/BLM_Natl_MAPLand/MapServer/0"
BLM_AREAS = "https://gis.blm.gov/arcgis/rest/services/recreation/BLM_Natl_MAPLand/MapServer/1"
PAGE = 1000
MIN_ZOOM = 8
MAX_ZOOM = 14

# A road or trail in a name ("ANTONE CREEK ROAD NO. 325.1", "Eight Mile Creek Road #10025", "HIMES CREEK TRAIL").
ROAD_WORD = re.compile(r"\b(ROAD|RD|TRAIL|TRL|TR|HIGHWAY|HWY|CUTOFF|LANE|LN|DRIVE|DR|WAY|ACCESS|TRACE)\b\.?", re.I)
# Parts that name an owner, not a road: people ("SMITH, JOHN"), companies and governments.
OWNER = re.compile(r"\b(INC|CO|CORP|CORPORATION|COMPANY|LLC|LTD|LBR|LUMBER|TIMBER|RAILROAD|RAILWAY|BANK|TRUST|ESTATE|"
                   r"ET ?AL|ET ?UX|STATE OF|CITY OF|COUNTY OF|DEPARTMENT|DEPT|BOARD|SCHOOLS?|CONSERVANCY|UNKNOWN|"
                   r"PAPERS?|MILL|BROS|RANCH|RANCHES|REALTY|TITLE|PORT OF|ASSOCIATION|ASSN|HOA|OWNERS|ACQ\d*)\b", re.I)
FOREST_ROAD = re.compile(r"_FR(\d+[A-Z]?(?:[-.]\d+[A-Z]?)?)_", re.I)
SMALL = {"of", "the", "and", "to", "a", "in", "on", "at"}
USES = {"non_motorized": "Non-motorized", "camping": "Camping", "trailhead": "Trailhead", "parking area": "Parking",
        "boat ramp": "Boat ramp", "multiple": "Multiple uses", "utilities": "Utilities"}


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


def tidy(name: str) -> str:
    """Capitals to title case, keeping road numbers and codes as they are: "Antone Creek Road No. 325.1"."""
    words = []
    for i, w in enumerate(name.split()):
        if any(c.isdigit() for c in w) or (len(w) <= 3 and w.isupper() and w.upper() in ("NF", "FS", "BLM", "NHT", "RNCA")):
            words.append(w.upper() if w.isalpha() else w)
        elif w.lower() in SMALL and i:
            words.append(w.lower())
        elif w.upper() == "NO." or w.upper() == "NO":
            words.append("No.")
        else:
            words.append("-".join(p[:1].upper() + p[1:].lower() for p in w.split("-")))
    return " ".join(words)


def forest_service_name(raw: str | None) -> str:
    """The roads and trails in a Forest Service record's name, without the landowner; "" if there are none."""
    if not raw:
        return ""
    m = FOREST_ROAD.search(raw)
    if m:
        return f"Forest Road {m.group(1)}"
    text = re.sub(r"\([^)]*\)", " ", raw)           # "(STATE OF MONTANA)", "(PLUS 4)"
    text = text.replace("Mult. LSC Names:", " ")
    roads = []
    for part in re.split(r"[,:;/\r\n]| - |\bET AL\.?", text, flags=re.I):
        part = " ".join(part.split()).strip(" .")
        if not part or not ROAD_WORD.search(part) or OWNER.search(part):
            continue
        name = tidy(part)
        if name not in roads:
            roads.append(name)
    if not roads:
        return ""
    if len(roads) > 2:
        return f"{roads[0]}, {roads[1]} and {len(roads) - 2} more"
    return " and ".join(roads)


def blm_name(raw: str | None) -> str:
    """A BLM record's name, which names a place or road ("RED CANYON TRAIL; EAB"): the clerk's initials after a
    semicolon dropped, alternatives joined with a slash."""
    if not raw or raw.strip().lower() == "none":
        return ""
    text = re.sub(r";\s*[A-Z]{1,4}\s*$", "", raw.strip())
    # Alternatives joined with a slash; bits with no letters ("/1/") are filing codes, left out.
    parts = re.split(r"[|;/]", text)
    text = " / ".join(p.strip() for p in parts if re.search(r"[A-Za-z]", p))
    text = re.sub(r"\s*,\s*", ", ", text)
    return text if any(c.islower() for c in text) else tidy(text)


def unit_name(raw: str | None) -> str:
    """ "R02 Rocky Mountain Region" -> "Rocky Mountain Region"; "BARSTOW FIELD OFFICE" -> "Barstow Field Office";
    BLM's shortened "PALM SPRINGS/S COAST FLD OFC" -> "Palm Springs/S Coast Field Office"."""
    if not raw:
        return ""
    text = re.sub(r"^R\d{2}\s+", "", raw.strip())
    text = re.sub(r"\bFLD\b", "FIELD", text, flags=re.I)
    text = re.sub(r"\bOFC\b", "OFFICE", text, flags=re.I)
    text = re.sub(r"\bDIST\b", "DISTRICT", text, flags=re.I)
    # The BLM's names are cut at 25 characters, or shortened: "Grand Junction Field Offi", "Little Snake Fo".
    office = " Field Office" if any(c.islower() for c in text) else " FIELD OFFICE"
    text = re.sub(r"\s(FO|F|FIE|FIEL|FIELD|FIELD O\w*)$", office, text, flags=re.I)
    return text if any(c.islower() for c in text) else "/".join(tidy(p) for p in text.split("/"))


def blm_restriction(raw: str | None) -> tuple[str, str]:
    """BLM's restriction field, "TYPE;from;to;text;allowed use", as (a note in plain words, the use allowed)."""
    parts = [(p or "").strip() for p in (raw or "").split(";")] + [""] * 5
    kind, start, end, text, use = parts[:5]
    if text.lower() in ("none", "unk"):
        text = ""
    note = ""
    if kind.upper() == "DATE_RANGE":
        when = f"from {start} to {end}" if start and end else "for part of the year"
        note = text or f"Closed {when}"
    elif kind.upper() == "EVENT":
        note = text or "Restrictions apply at times; check with the BLM"
    elif kind.upper() == "OTHER":
        note = text or "Other restrictions; check with the BLM"
    elif text:
        note = text
    return note, USES.get(use.lower(), "")


def _get_json(url: str, params: dict, attempts: int = 4) -> dict:
    full = f"{url}?{urllib.parse.urlencode(params)}"
    for attempt in range(1, attempts + 1):
        try:
            with urllib.request.urlopen(urllib.request.Request(full, headers={"User-Agent": UA}), timeout=180) as r:
                data = json.loads(r.read())
            if "error" in data:
                raise IOError(f"{url}: {data['error']}")
            return data
        except (urllib.error.URLError, TimeoutError, ConnectionError, IOError) as e:
            if attempt == attempts:
                raise
            log(f"  request failed ({e}); trying again")
            time.sleep(10 * attempt)
    raise AssertionError


def fetch(layer: str, fields: str, oid: str, reuse: bool = False) -> list[dict]:
    """Every feature of an ArcGIS layer as GeoJSON in WGS84, in windows of object IDs (so a page never exceeds the
    server's limit, whether or not it pages). Kept in work/easements/raw-*.json; [reuse] reads that copy instead."""
    raw = OUT / f"raw-{re.sub(r'[^a-z0-9]+', '-', layer.lower().split('//')[1])[:80]}.json"
    if reuse and raw.exists():
        return json.loads(raw.read_text(encoding="utf-8"))
    stats = _get_json(f"{layer}/query", {"where": "1=1", "f": "json", "outStatistics": json.dumps([
        {"statisticType": "min", "onStatisticField": oid, "outStatisticFieldName": "lo"},
        {"statisticType": "max", "onStatisticField": oid, "outStatisticFieldName": "hi"}])})
    a = stats["features"][0]["attributes"]
    lo, hi = int(a.get("lo") or a.get("LO")), int(a.get("hi") or a.get("HI"))
    features = []
    for start in range(lo, hi + 1, PAGE):
        page = _get_json(f"{layer}/query", {
            "where": f"{oid} >= {start} AND {oid} < {start + PAGE}", "outFields": fields, "returnGeometry": "true",
            "outSR": "4326", "geometryPrecision": 6, "f": "geojson"})
        features += page.get("features") or []
    raw.write_text(json.dumps(features, separators=(",", ":")), encoding="utf-8")
    return features


def _props(f: dict) -> dict:
    return {k.lower(): v for k, v in (f.get("properties") or {}).items()}


def forest_service(features: list[dict]) -> list[dict]:
    out = []
    for f in features:
        p = _props(f)
        if not f.get("geometry"):
            continue
        out.append(feature(f["geometry"], "Forest Service", unit_name(p.get("agency_unit")),
                           forest_service_name(p.get("feature_name")), "", ""))
    return out


def blm(features: list[dict]) -> list[dict]:
    out = []
    for f in features:
        p = _props(f)
        if not f.get("geometry"):
            continue
        note, use = blm_restriction(p.get("restrictions"))
        name = blm_name(p.get("map_label") or p.get("feature_name"))
        out.append(feature(f["geometry"], "BLM", unit_name(p.get("agency_unit")), name, note, use))
    return out


def feature(geometry: dict, agency: str, unit: str, name: str, note: str, use: str) -> dict:
    return {"type": "Feature", "geometry": geometry,
            "properties": {"agency": agency, "unit": unit, "name": name, "note": note, "use": use}}


def schema(areas: Path, lines: Path) -> str:
    """Planetiler's schema: one "easements" layer of polygons and lines."""
    attributes = "".join(f"    - key: {k}\n" for k in ("agency", "unit", "name", "note", "use"))
    return f"""schema_name: Ridgeline public access easements
schema_description: Federal public access easements under the MAPLand Act (Forest Service and BLM, public domain)
attribution: USDA Forest Service; Bureau of Land Management
sources:
  areas:
    type: geojson
    local_path: {json.dumps(areas.resolve().as_posix())}
  lines:
    type: geojson
    local_path: {json.dumps(lines.resolve().as_posix())}
layers:
- id: easements
  features:
  - source: areas
    geometry: polygon
    min_zoom: {MIN_ZOOM}
    attributes:
{attributes}  - source: lines
    geometry: line
    min_zoom: {MIN_ZOOM}
    attributes:
{attributes}"""


def tiles(features: list[dict], output: Path, memory: str) -> None:
    sys.path.insert(0, str(HERE))
    from build import ensure_planetiler
    jar = ensure_planetiler()
    areas, lines = OUT / "areas.geojson", OUT / "lines.geojson"
    for path, kinds in ((areas, ("Polygon", "MultiPolygon")), (lines, ("LineString", "MultiLineString"))):
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"type": "FeatureCollection", "features": [ft for ft in features if ft["geometry"]["type"] in kinds]},
                      f, separators=(",", ":"))
    spec = OUT / "easements.yml"
    spec.write_text(schema(areas, lines), encoding="utf-8")
    subprocess.run(["java", f"-Xmx{memory}", "-jar", str(jar), "generate-custom", f"--schema={spec}",
                    f"--output={output}", "--force", f"--minzoom={MIN_ZOOM}", f"--maxzoom={MAX_ZOOM}"], check=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--memory", default="4g", help="Java heap for Planetiler")
    parser.add_argument("--reuse", action="store_true", help="use the last fetched copy in work/easements (development)")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    log("Forest Service easements")
    fs = forest_service(fetch(FS_LAYER, "objectid,feature_name,agency_unit", "objectid", args.reuse))
    log(f"  {len(fs):,} areas; {sum(1 for f in fs if f['properties']['name']):,} with a road or trail name")
    log("BLM easements")
    fields = "OBJECTID,FEATURE_NAME,MAP_LABEL,AGENCY_UNIT,RESTRICTIONS"
    b = blm(fetch(BLM_LINES, fields, "OBJECTID", args.reuse)) + blm(fetch(BLM_AREAS, fields, "OBJECTID", args.reuse))
    log(f"  {len(b):,} lines and areas; {sum(1 for f in b if f['properties']['note']):,} with a restriction")
    output = WORK / "easements-us.pmtiles"
    tiles(fs + b, output, args.memory)
    log(f"Wrote {output} ({output.stat().st_size / 1e6:.1f} MB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
