"""Fire history for the app (Session M2): where wildfires have burned in the US since 1984, as one PMTiles
overlay on R2.

    python tools/mapbuild/burns.py              # builds work/burns-us.pmtiles
    python tools/mapbuild/burns.py --refresh    # ... downloading MTBS again even if it's already in work/burns/
    python tools/mapbuild/publish.py us --product burns --prune   # then publishes it (burns/us-<YYYY-MM>.pmtiles)

Sources, both public domain:
  - MTBS (Monitoring Trends in Burn Severity, USGS and USFS): burned area perimeters since 1984 for larger
    fires (about 1,000 acres in the West, 500 in the East). Wildfires only: prescribed burns and MTBS's
    "Other" are left out. MTBS runs a year or so behind.
  - NIFC's interagency perimeters (WFIGS, all years) for the wildfires of 500 acres or more of this year and
    the two before that MTBS hasn't assessed yet, matched to MTBS by IRWIN ID, then by name and year.

Each burn keeps its name, year, size and source; the app colours it by years since the fire, names it on a
tap, and measures how far a trail or route runs through it from the same tiles. Vector tiles to zoom 12.
Needs duckdb (with its spatial extension), shapely, and Java 21 for Planetiler (build.py downloads it).
"""
import argparse
import datetime
import json
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
WORK = HERE / "work"
OUT = WORK / "burns"
MTBS_URL = ("https://edcintl.cr.usgs.gov/downloads/sciweb1/shared/MTBS_Fire/data/composite_data/"
            "burned_area_extent_shapefile/mtbs_perimeter_data.zip")
MTBS_SHAPES = "mtbs_perims_DD.shp"
WFIGS_QUERY = ("https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/"
               "WFIGS_Interagency_Perimeters/FeatureServer/0/query")
# MTBS's incident types that are wildfires; "Prescribed Fire" and "Other" aren't.
WILDFIRE_TYPES = ("Wildfire", "Wildland Fire Use", "Complex", "Unknown")
NIFC_MIN_ACRES = 500
NIFC_YEARS = 3          # this year and the two before
PAGE = 2000             # WFIGS's most features a request
SIMPLIFY_DEG = 0.0001   # about 10 m; MTBS is mapped from 30 m Landsat cells
OVERLAP = 0.5           # a NIFC fire this much inside an MTBS burn (of the smaller) is that burn
MAX_ZOOM = 12
MIN_ZOOM = 4


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


def fire_name(raw: str | None) -> str:
    """MTBS and NIFC names are in capitals ("CAMERON PEAK"): "Cameron Peak". Unnamed fires stay unnamed."""
    words = (raw or "").strip().split()
    if not words:
        return ""
    def word(w: str) -> str:
        # Keep codes and numerals as they are ("WF-12", "II", "#3").
        if any(c.isdigit() for c in w) or w.upper() in ("I", "II", "III", "IV", "V", "VI", "NF", "SP"):
            return w.upper()
        return "-".join(p[:1].upper() + p[1:].lower() for p in w.split("-"))
    return " ".join(word(w) for w in words)


def irwin(value: str | None) -> str | None:
    """IRWIN IDs as one form: upper case, no braces."""
    v = (value or "").strip().strip("{}").upper()
    return v or None


def download(url: str, path: Path, attempts: int = 4) -> None:
    part = path.with_suffix(path.suffix + ".part")
    for attempt in range(1, attempts + 1):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "RidgelineGPS-mapbuild"}),
                                        timeout=120) as r, open(part, "wb") as f:
                while chunk := r.read(1 << 20):
                    f.write(chunk)
            part.replace(path)
            return
        except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
            if attempt == attempts:
                raise
            log(f"  download failed ({e}); trying again")
            time.sleep(10 * attempt)


def mtbs_features(zip_path: Path) -> list[dict]:
    """MTBS's wildfire perimeters as GeoJSON features (simplified to about 10 m)."""
    import duckdb
    con = duckdb.connect()
    con.execute("INSTALL spatial; LOAD spatial")
    types = ", ".join(f"'{t}'" for t in WILDFIRE_TYPES)
    rows = con.execute(f"""
        SELECT event_id, incid_name, substr(ig_date, 1, 4), burnbndac, irwinid,
               ST_AsGeoJSON(ST_SimplifyPreserveTopology(ST_MakeValid(geom), {SIMPLIFY_DEG}))
        FROM ST_Read('/vsizip/{zip_path.as_posix()}/{MTBS_SHAPES}')
        WHERE incid_type IN ({types}) AND geom IS NOT NULL
    """).fetchall()
    features = []
    for event, name, year, acres, irwin_id, geometry in rows:
        if not geometry or not (year or "").isdigit():
            continue
        g = polygons(json.loads(geometry))
        if g is None:
            continue
        features.append(feature(g, name, int(year), acres, "MTBS", event, irwin(irwin_id)))
    return features


def _round(c):
    return [round(c[0], 5), round(c[1], 5)] if c and isinstance(c[0], (int, float)) else [_round(x) for x in c]


def polygons(g: dict | None) -> dict | None:
    """Just the polygons of [g] (making a shape valid can leave lines or points beside them), with coordinates
    to 5 decimals (about 1 m), or None if there are none."""
    if not g:
        return None
    if g.get("type") == "GeometryCollection":
        polys = []
        for part in g.get("geometries") or []:
            p = polygons(part)
            if p:
                polys += [p["coordinates"]] if p["type"] == "Polygon" else p["coordinates"]
        return {"type": "MultiPolygon", "coordinates": polys} if polys else None
    if g.get("type") not in ("Polygon", "MultiPolygon") or not g.get("coordinates"):
        return None
    return {"type": g["type"], "coordinates": _round(g["coordinates"])}


def feature(geometry: dict, name: str | None, year: int, acres, source: str, fid: str | None, irwin_id: str | None) -> dict:
    return {
        "type": "Feature",
        "geometry": geometry,
        "properties": {"name": fire_name(name), "year": year, "acres": int(round(float(acres or 0))), "src": source,
                       "fid": fid or "", "irwin": irwin_id or ""},
    }


def _get_json(url: str, attempts: int = 4) -> dict:
    for attempt in range(1, attempts + 1):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "RidgelineGPS-mapbuild"}),
                                        timeout=180) as r:
                data = json.loads(r.read())
            if "error" in data:
                raise IOError(f"WFIGS: {data['error']}")
            return data
        except (urllib.error.URLError, TimeoutError, ConnectionError, IOError) as e:
            if attempt == attempts:
                raise
            log(f"  WFIGS request failed ({e}); trying again")
            time.sleep(10 * attempt)
    raise AssertionError


def nifc_features(today: datetime.date) -> list[dict]:
    """WFIGS's perimeters of wildfires of NIFC_MIN_ACRES or more found this year and the two before."""
    first = today.year - NIFC_YEARS + 1
    features = []
    for year in range(first, today.year + 1):
        where = (f"attr_IncidentTypeCategory='WF' AND poly_GISAcres>={NIFC_MIN_ACRES} AND "
                 f"attr_FireDiscoveryDateTime>=DATE '{year}-01-01' AND attr_FireDiscoveryDateTime<DATE '{year + 1}-01-01'")
        offset = 0
        while True:
            params = urllib.parse.urlencode({
                "where": where, "outFields": "poly_IncidentName,attr_IncidentName,poly_GISAcres,poly_IRWINID,attr_IrwinID,attr_UniqueFireIdentifier",
                "returnGeometry": "true", "outSR": "4326", "maxAllowableOffset": SIMPLIFY_DEG, "geometryPrecision": 5,
                "orderByFields": "OBJECTID", "resultOffset": offset, "resultRecordCount": PAGE, "f": "geojson",
            })
            page = _get_json(f"{WFIGS_QUERY}?{params}")
            got = page.get("features") or []
            for f in got:
                p, g = f.get("properties") or {}, polygons(f.get("geometry"))
                if g is None:
                    continue
                name = p.get("poly_IncidentName") or p.get("attr_IncidentName")
                features.append(feature(g, name, year, p.get("poly_GISAcres"), "NIFC", p.get("attr_UniqueFireIdentifier"),
                                        irwin(p.get("poly_IRWINID") or p.get("attr_IrwinID"))))
            if len(got) < PAGE and not page.get("properties", {}).get("exceededTransferLimit"):
                break
            offset += len(got)
        log(f"  NIFC {year}: {sum(1 for f in features if f['properties']['year'] == year)} wildfires of {NIFC_MIN_ACRES}+ acres")
    return features


def _shape(f: dict):
    import shapely
    g = shapely.geometry.shape(f["geometry"])
    return g if g.is_valid else g.buffer(0)


def merge(mtbs: list[dict], nifc: list[dict]) -> list[dict]:
    """MTBS, plus the NIFC fires MTBS doesn't have yet: not matched by IRWIN ID, by name and year, or by
    place (mostly inside an MTBS burn of within a year: often a fire MTBS mapped as part of a complex).
    One NIFC perimeter per fire (the largest)."""
    import shapely
    ids = {f["properties"]["irwin"] for f in mtbs if f["properties"]["irwin"]}
    named = {(f["properties"]["name"].lower(), f["properties"]["year"]) for f in mtbs if f["properties"]["name"]}
    recent = [f for f in mtbs if f["properties"]["year"] >= min((f["properties"]["year"] for f in nifc), default=0) - 1]
    shapes = [_shape(f) for f in recent]
    tree = shapely.STRtree(shapes) if shapes else None
    best: dict[str, dict] = {}
    for f in nifc:
        p = f["properties"]
        if p["irwin"] in ids or (p["name"] and (p["name"].lower(), p["year"]) in named):
            continue
        if tree is not None:
            g = _shape(f)
            same = False
            for i in tree.query(g, predicate="intersects"):
                if abs(recent[i]["properties"]["year"] - p["year"]) > 1:
                    continue
                try:
                    shared = g.intersection(shapes[i]).area
                except shapely.errors.GEOSException:
                    continue
                if shared > OVERLAP * min(g.area, shapes[i].area):
                    same = True
                    break
            if same:
                continue
        key = p["irwin"] or f"{p['name'].lower()}|{p['year']}|{p['fid']}"
        if key not in best or p["acres"] > best[key]["properties"]["acres"]:
            best[key] = f
    return mtbs + list(best.values())


def schema(geojson: Path) -> str:
    """Planetiler's schema for the overlay: one "burns" layer of polygons."""
    return f"""schema_name: Ridgeline fire history
schema_description: Burned areas since 1984 (MTBS and NIFC, public domain)
attribution: MTBS (USGS, USFS); NIFC
sources:
  burns:
    type: geojson
    local_path: {json.dumps(geojson.resolve().as_posix())}
layers:
- id: burns
  features:
  - source: burns
    geometry: polygon
    min_zoom: {MIN_ZOOM}
    attributes:
    - key: name
    - key: year
    - key: acres
    - key: src
"""


def tiles(features: list[dict], output: Path, memory: str) -> None:
    sys.path.insert(0, str(HERE))
    from build import ensure_planetiler
    jar = ensure_planetiler()
    geojson = OUT / "burns.geojson"
    with open(geojson, "w", encoding="utf-8") as f:
        # Only what the tiles carry; IDs stay in the build.
        json.dump({"type": "FeatureCollection", "features": [
            {**ft, "properties": {k: ft["properties"][k] for k in ("name", "year", "acres", "src")}} for ft in features]},
            f, separators=(",", ":"))
    spec = OUT / "burns.yml"
    spec.write_text(schema(geojson), encoding="utf-8")
    log(f"Tiles: {geojson.stat().st_size / 1e6:.0f} MB of GeoJSON -> {output.name}")
    subprocess.run(["java", f"-Xmx{memory}", "-jar", str(jar), "generate-custom", f"--schema={spec}",
                    f"--output={output}", "--force", f"--minzoom={MIN_ZOOM}", f"--maxzoom={MAX_ZOOM}"], check=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--refresh", action="store_true", help="download MTBS again even if work/burns has it")
    parser.add_argument("--memory", default="4g", help="Java heap for Planetiler")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    zip_path = OUT / "mtbs_perimeter_data.zip"
    if args.refresh or not zip_path.exists():
        log("Downloading MTBS perimeters (about 420 MB)")
        download(MTBS_URL, zip_path)
    mtbs = mtbs_features(zip_path)
    years = [f["properties"]["year"] for f in mtbs]
    log(f"MTBS: {len(mtbs):,} wildfires, {min(years)}-{max(years)}")
    nifc = nifc_features(datetime.date.today())
    burns = merge(mtbs, nifc)
    log(f"NIFC adds {len(burns) - len(mtbs)} fires MTBS hasn't assessed yet; {len(burns):,} in all")
    tiles(burns, WORK / "burns-us.pmtiles", args.memory)
    log(f"Wrote {WORK / 'burns-us.pmtiles'} ({(WORK / 'burns-us.pmtiles').stat().st_size / 1e6:.0f} MB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
