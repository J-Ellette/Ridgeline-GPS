"""Shops and help from Overture Maps Places for the trail files and the long-distance routes file
(Session D04): groceries, convenience stores, outfitters, gas stations, post offices and urgent care that
OpenStreetMap lacks.

    python tools/mapbuild/overture.py CO     # the pilot: what Overture adds in Colorado, by kind

Overture's Places theme holds no OpenStreetMap data. It is published under CDLA Permissive 2.0, with
Foursquare's records under Apache 2.0 and AllThePlaces's under CC0 1.0, so it has no share-alike terms.
Each place keeps its upstream sources ("overture_sources") for the app's credit line. Joined to OSM in our
trail files, the files as a whole stay under the ODbL, as before.

Used by pois.py and longdistance.py: `Overture().places(w, s, e, n)` gives the places in a box, and
`compare(places, osm)` drops those OSM already has:

- the same kind of place within SAME_M (a grocery mapped as a convenience store counts), or
- a matching name within NAME_M.

Overture repeats places from different sources, so it's thinned against itself the same way first (the
higher confidence wins). Only open places (not marked closed) with a name and a confidence of at least
MIN_CONFIDENCE are kept: Overture's guide warns of "duplicates, a high junk rate".

Source: the newest release on Overture's public S3 bucket (no key), read by DuckDB with only the US's
rows fetched, cached in work/overture/places-<release>.sqlite.
"""
from __future__ import annotations

import json
import math
import re
import sqlite3
import sys
import time
import unicodedata
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
WORK = HERE / "work" / "overture"
BUCKET = "https://overturemaps-us-west-2.s3.amazonaws.com"
UA = "RidgelineGPS-build/1.0"

# The 50 states and DC: the lower 48, Alaska (east of the antimeridian) and Hawaii, as (w, s, e, n).
US_BOXES = [(-125.0, 24.4, -66.9, 49.5), (-180.0, 51.0, -129.9, 71.5), (-160.3, 18.8, -154.7, 22.3)]

MIN_CONFIDENCE = 0.7
SAME_M = 100.0   # the same kind this close: the same place
NAME_M = 500.0   # a matching name this close: the same place, mapped at a different spot
# Which OSM kinds an Overture place can be: a small grocery is often a convenience store in OSM.
SAME_KIND = {
    "GROCERY": {"GROCERY", "CONVENIENCE_STORE"},
    "CONVENIENCE_STORE": {"CONVENIENCE_STORE", "GROCERY", "GAS_STATION"},
    "OUTFITTER": {"OUTFITTER"},
    "GAS_STATION": {"GAS_STATION", "CONVENIENCE_STORE"},
    "POST_OFFICE": {"POST_OFFICE"},
    "URGENT_CARE": {"URGENT_CARE", "HOSPITAL"},
}

OUTFITTER_NAME = re.compile(r"outfit|outdoor|mountain|camp|hik|backpack|trail|climb|\bREI\b|gear|alpine|adventure|backcountry|wilderness|expedition", re.I)
NOT_OUTFITTER = re.compile(r"furniture|patio|association|\bhome\b|pool|\bspa\b|kitchen|grill|lighting|landscap|paintball"
                           r"|\bgames?\b|\bplay|motor|\barms\b|\bguns?\b|firearm|golf|bowling|\bboats?\b|marine|\batv\b|powersport|trampoline", re.I)
USPS_NAME = re.compile(r"post office|postal service|\bUSPS\b|\bpost\b", re.I)
NOT_USPS = re.compile(r"\bUPS\b|fedex|access point|\bstore\b|\bbox(es)?\b|parcel|ship|collection|kiosk|self[- ]service", re.I)
URGENT_NAME = re.compile(r"\b(urgent|immediate|walk[- ]in|express|after[- ]hours|rapid) ?care\b|\bemergency (room|center|department)\b", re.I)
NOT_CARE = re.compile(r"covid|testing|vaccin|dental|vet(erinary)?\b|animal|\bpet\b", re.I)
# Business-registry names and farm stands that come through as groceries.
NOT_SHOP = re.compile(r"\b(inc|llc|ltd|corp|corporation|enterprises?|holdings|company)\b|technolog|computer|media|distribut"
                      r"|formulation|brokers?\b|church|\bfarms?\b|ranch|orchard|\bstand\b|wholesale", re.I)
# A grocery known only to BrightQuery (a business register) needs a shop's word in its name.
GROCERY_NAME = re.compile(r"market|grocer|food|mercado|abarrote|supermercado|pantry|co-?op\b|\bmart\b|safeway|soopers"
                          r"|albertsons|walmart|trader joe|sprouts|whole foods|natural", re.I)
NOT_FUEL = re.compile(r"charg|\bEV\b|propane|tesla|supercharger", re.I)

# Overture's taxonomy (its "primary" category) for each kind we want.
PRIMARIES = (
    "grocery_store", "supermarket", "greengrocer", "organic_grocery_store", "international_grocery_store",
    "mexican_grocery_store", "asian_grocery_store", "indian_grocery_store", "convenience_store",
    "outdoor_store", "sporting_goods_store", "hunting_and_fishing_supply",
    "gas_station", "truck_gas_station", "fueling_station",
    "post_office",
    "urgent_care_clinic", "walk_in_clinic", "emergency_or_urgent_care_facility",
)

# Upstream datasets, as the app's credit names them. Overture's own conflation records aren't a source.
SOURCE_NAMES = {"meta": "Meta", "Microsoft": "Microsoft", "Foursquare": "Foursquare", "BrightQuery": "BrightQuery",
                "AllThePlaces": "AllThePlaces"}
NOT_SOURCES = {"Overture", "Overture-signals"}


def log(*a):
    print(*a, file=sys.stderr, flush=True)


def category(primary: str | None, name: str) -> str | None:
    """The app's PoiCategory for an Overture place, or None."""
    if not primary or not name:
        return None
    if primary.endswith("grocery_store") or primary in ("supermarket", "greengrocer"):
        return None if NOT_SHOP.search(name) else "GROCERY"
    if primary == "convenience_store":
        return "CONVENIENCE_STORE"
    if primary == "outdoor_store":
        return None if NOT_OUTFITTER.search(name) else "OUTFITTER"
    if primary in ("sporting_goods_store", "hunting_and_fishing_supply"):
        return "OUTFITTER" if OUTFITTER_NAME.search(name) and not NOT_OUTFITTER.search(name) else None
    if primary in ("gas_station", "truck_gas_station", "fueling_station"):
        return None if NOT_FUEL.search(name) else "GAS_STATION"
    if primary == "post_office":
        return "POST_OFFICE" if USPS_NAME.search(name) and not NOT_USPS.search(name) else None
    if primary in ("urgent_care_clinic", "walk_in_clinic"):
        return None if NOT_CARE.search(name) else "URGENT_CARE"
    if primary == "emergency_or_urgent_care_facility":
        # Mostly individual doctors under this heading: only places named as urgent care count.
        return "URGENT_CARE" if URGENT_NAME.search(name) and not NOT_CARE.search(name) else None
    return None


def registered_only_ok(cat: str, name: str, credited: list[str]) -> bool:
    """False for a grocery or outfitter known only to BrightQuery, a business register, whose name doesn't say it's
    a shop: about half of those in Colorado were offices and distributors."""
    if credited != ["BrightQuery"]:
        return True
    if cat == "GROCERY":
        return bool(GROCERY_NAME.search(name))
    if cat == "OUTFITTER":
        return bool(OUTFITTER_NAME.search(name))
    return True


def latest_release() -> str:
    """The newest release folder on Overture's bucket, such as 2026-11-18.0."""
    req = urllib.request.Request(f"{BUCKET}/?list-type=2&prefix=release/&delimiter=/", headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=60) as r:
        text = r.read().decode()
    releases = re.findall(r"<Prefix>release/([^/<]+)/</Prefix>", text)
    if not releases:
        raise RuntimeError("No Overture releases listed")
    return max(releases)


def store_path(release: str) -> Path:
    return WORK / f"places-{release}.sqlite"


def fetch(release: str | None = None) -> Path:
    """The US places we want from [release] (default: the newest), read once into a small SQLite store."""
    import duckdb
    WORK.mkdir(parents=True, exist_ok=True)
    if release is None:
        try:
            release = latest_release()
        except OSError:
            stores = sorted(WORK.glob("places-*.sqlite"))
            if stores:
                return stores[-1]  # Overture's bucket is unreachable: last month's places are still useful
            raise
    store = store_path(release)
    if store.exists():
        return store
    t0 = time.time()
    con = duckdb.connect()
    con.execute("INSTALL httpfs; LOAD httpfs; INSTALL spatial; LOAD spatial;"
                "SET s3_region='us-west-2'; SET s3_access_key_id=''; SET s3_secret_access_key='';")
    url = f"s3://overturemaps-us-west-2/release/{release}/theme=places/type=place/*.parquet"
    boxes = " OR ".join(f"(bbox.xmin BETWEEN {w} AND {e} AND bbox.ymin BETWEEN {s} AND {n})" for w, s, e, n in US_BOXES)
    wanted = ", ".join(f"'{p}'" for p in PRIMARIES)
    log(f"Reading Overture places {release}")
    rows = con.execute(f"""
        SELECT id, names.primary, taxonomy.primary, confidence, ST_X(geometry), ST_Y(geometry),
               list_transform(sources, lambda s: s.dataset), phones, websites, addresses
        FROM read_parquet('{url}')
        WHERE ({boxes}) AND taxonomy.primary IN ({wanted})
          AND coalesce(operating_status, 'open') = 'open' AND confidence >= {MIN_CONFIDENCE}
          AND names.primary IS NOT NULL""").fetchall()
    part = store.with_suffix(".part")
    part.unlink(missing_ok=True)
    db = sqlite3.connect(part)
    db.execute("CREATE TABLE places (id TEXT PRIMARY KEY, category TEXT, name TEXT, lon REAL, lat REAL, confidence REAL, tags TEXT)")
    db.execute("CREATE INDEX places_ll ON places (lat, lon)")
    out = []
    for oid, name, primary, conf, lon, lat, sources, phones, websites, addresses in rows:
        country = next((a["country"] for a in addresses or [] if a and a.get("country")), None)
        if country not in (None, "US"):
            continue
        cat = category(primary, name)
        if cat is None:
            continue
        credited = sorted({SOURCE_NAMES.get(d, d) for d in sources or [] if d and d not in NOT_SOURCES})
        if not registered_only_ok(cat, name, credited):
            continue
        tags = {"data_source": "Overture Maps", "overture_sources": ", ".join(credited)}
        if phone := next((x for x in phones or [] if x), None):
            tags["phone"] = phone
        if website := next((x for x in websites or [] if x), None):
            tags["website"] = website
        out.append((f"o{oid}", cat, name, float(lon), float(lat), float(conf), json.dumps(tags, ensure_ascii=False)))
    db.executemany("INSERT OR REPLACE INTO places VALUES (?, ?, ?, ?, ?, ?, ?)", out)
    db.execute("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
    db.execute("INSERT INTO meta VALUES ('release', ?)", (release,))
    db.commit()
    db.close()
    part.replace(store)
    log(f"  {len(out)} places kept of {len(rows)} read, in {time.time() - t0:.0f} s")
    return store


class Overture:
    """The places store, queried a box at a time."""

    def __init__(self, store: Path | None = None):
        self.store = store or fetch()
        self.db = sqlite3.connect(self.store)
        self.release = self.db.execute("SELECT value FROM meta WHERE key = 'release'").fetchone()[0]

    def places(self, w: float, s: float, e: float, n: float, categories=None) -> list[dict]:
        rows = self.db.execute("SELECT id, category, name, lon, lat, confidence, tags FROM places "
                               "WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?", (s, n, w, e)).fetchall()
        return [{"id": r[0], "category": r[1], "name": r[2], "lon": r[3], "lat": r[4], "confidence": r[5],
                 "tags": {k: v for k, v in json.loads(r[6]).items() if v}}
                for r in rows if categories is None or r[1] in categories]


def metres(lon1, lat1, lon2, lat2) -> float:
    dlat = math.radians(lat2 - lat1)
    dlon = math.radians(lon2 - lon1) * math.cos(math.radians((lat1 + lat2) / 2))
    return 6_371_000.0 * math.hypot(dlat, dlon)


def key(name: str) -> str:
    """A name reduced for matching: case, accents, punctuation, "the" and store numbers set aside."""
    s = unicodedata.normalize("NFKD", name).encode("ascii", "ignore").decode().lower()
    s = re.sub(r"#\s*\d+|\bno\.?\s*\d+|\bstore\s*\d+", " ", s)
    s = re.sub(r"[^a-z0-9 ]+", " ", s)
    words = [w for w in s.split() if w not in ("the", "inc", "llc", "co")]
    return " ".join(words)


def same_name(a: str, b: str) -> bool:
    ka, kb = key(a), key(b)
    return bool(ka) and bool(kb) and (ka == kb or ka.startswith(kb + " ") or kb.startswith(ka + " "))


class _Grid:
    """Points bucketed by about 1 km, for nearby lookups."""

    def __init__(self):
        self.cells: dict[tuple[int, int], list] = {}

    @staticmethod
    def cell(lon, lat):
        return int(math.floor(lat * 100)), int(math.floor(lon * 100 * max(0.2, math.cos(math.radians(lat)))))

    def add(self, lon, lat, item):
        self.cells.setdefault(self.cell(lon, lat), []).append(item)

    def near(self, lon, lat):
        cy, cx = self.cell(lon, lat)
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                yield from self.cells.get((cy + dy, cx + dx), ())


def _duplicate(p: dict, others) -> bool:
    kinds = SAME_KIND[p["category"]]
    for cat, name, lon, lat in others:
        if cat not in kinds:
            continue
        d = metres(p["lon"], p["lat"], lon, lat)
        if d <= SAME_M or (d <= NAME_M and name and same_name(p["name"], name)):
            return True
    return False


def compare(places: list[dict], osm: list[tuple]) -> dict:
    """[places] sorted against OSM's [osm] rows of (category, name, lon, lat): "in_osm", "repeated" (Overture's
    own duplicates) and "added". NAME_M is under the grid's reach (about 1 km), so nothing is missed."""
    grid = _Grid()
    for cat, name, lon, lat in osm:
        grid.add(lon, lat, (cat, name, lon, lat))
    result = {"in_osm": [], "repeated": [], "added": []}
    kept = _Grid()
    for p in sorted(places, key=lambda p: (-p["confidence"], p["id"])):
        if p["category"] not in SAME_KIND:
            continue
        if _duplicate(p, grid.near(p["lon"], p["lat"])):
            result["in_osm"].append(p)
        elif _duplicate(p, kept.near(p["lon"], p["lat"])):
            result["repeated"].append(p)
        else:
            result["added"].append(p)
            kept.add(p["lon"], p["lat"], (p["category"], p["name"], p["lon"], p["lat"]))
    return result


def main():
    """The pilot for one state: what Overture adds there, by kind."""
    import argparse
    import shapely
    import trails as T
    import pois as P
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("state", help="a state's code, such as CO")
    parser.add_argument("--pbf", default=str(HERE / "work" / "us-latest.osm.pbf"))
    args = parser.parse_args()
    from shapely.prepared import prep
    polygon = T.state_names()[args.state.upper()][1]
    w, s, e, n = polygon.bounds
    ov = Overture()
    inside = prep(polygon)
    places = [p for p in ov.places(w, s, e, n) if inside.contains(shapely.Point(p["lon"], p["lat"]))]
    store = sqlite3.connect(P.extract(Path(args.pbf)))
    osm = store.execute("SELECT category, name, lon, lat FROM pois WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
                        (s - 0.01, n + 0.01, w - 0.01, e + 0.01)).fetchall()
    r = compare(places, osm)
    log(f"Overture {ov.release}, {args.state}: {len(places)} places")
    for cat in SAME_KIND:
        counts = [sum(1 for p in r[k] if p["category"] == cat) for k in ("in_osm", "repeated", "added")]
        osm_n = sum(1 for o in osm if o[0] == cat)
        log(f"  {cat:18} OSM {osm_n:6}  Overture: in OSM {counts[0]:5}, repeated {counts[1]:5}, added {counts[2]:5}")


if __name__ == "__main__":
    sys.exit(main())
