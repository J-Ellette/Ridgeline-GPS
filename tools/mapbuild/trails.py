"""Builds the trail database: one downloadable file of trails per state, from OpenStreetMap and USGS.

    python tools/mapbuild/trails.py CO                          # extract (if needed) and build Colorado
    python tools/mapbuild/trails.py CO UT --pbf work/colorado-latest.osm.pbf
    python tools/mapbuild/trails.py --all                       # every state and DC
    python tools/mapbuild/publish.py trails --product trails    # upload work/trails/out/<version>/ and the manifest

Steps:
  1. Extract (DuckDB spatial, no database server): OSM hiking route relations (route=hiking/foot) and
     named footpaths (highway=path/footway/bridleway/cycleway). Connected ways with the same name become
     one trail; ways already in a route relation of the same name are left to the relation.
     Kept in work/trails/osm-<pbf name>.sqlite, so states can be built again without re-reading OSM.
  2. Tidy (dedupe.py): a trail mapped twice (a route and named ways, "Precipice Trail" and "The Precipice
     Trail") is kept once, and pieces of one trail split by a gap are joined; the dropped IDs are kept
     as the trail's "aliases".
  3. Measure: length, ascent and descent (AWS Terrain Tiles at zoom 13, from USGS 3DEP in the US),
     loop or point-to-point, the start point (a trailhead if one is near an end, else the lower end),
     bounds, simplified geometry, and a difficulty from a Naismith-style time estimate.
  4. Verify: compare each trail with the USGS National Digital Trails (from the National
     Transportation Dataset, public domain). Mostly on an agency trail -> verified (with the agency's
     dog rule, where it has one). The land manager is whoever manages most of the land the trail
     crosses, from USGS PAD-US 4.1 (public domain).
  5. Write work/trails/out/<version>/<STATE>.ndjson.gz (a header line, then one trail per line) and
     update work/trails/out/manifest.json, which lists each region's latest file with its own version,
     path (trails/<version>/<STATE>.ndjson.gz on the host), size and SHA-256. A trail that crosses a
     state line is in both files with the same ID.

The files are a database derived from OpenStreetMap, so they are published under the ODbL (see the
manifest's licence fields) at public URLs.

Needs: pip install duckdb shapely pyproj numpy pillow
"""
import argparse
import concurrent.futures as cf
import datetime
import gzip
import hashlib
import io
import json
import math
import re
import sqlite3
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from collections import Counter, defaultdict
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
WORK = HERE / "work" / "trails"
STATES_URL = "https://www2.census.gov/geo/tiger/GENZ2024/shp/cb_2024_us_state_500k.zip"
NTD_URL = "https://prd-tnm.s3.amazonaws.com/StagedProducts/Tran/GPKG/TRAN_{name}_State_GPKG.zip"
DEM_URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"
DEM_ZOOM = 13
USER_AGENT = "RidgelineGPS-build/1.0"

FORMAT_VERSION = 2  # 2: hiker POIs after the trails (Session 13)
# The 50 states and DC (Census codes); territories aren't in the US OSM extract.
STATES = ("AL AK AZ AR CA CO CT DE DC FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS MO MT NE NV NH NJ "
          "NM NY NC ND OH OK OR PA RI SC SD TN TX UT VT VA WA WV WI WY").split()

PATH_HIGHWAYS = ("path", "footway", "bridleway", "cycleway")
MIN_NAMED_LENGTH_M = 300          # shorter named paths are connectors, not trails
# Unnamed trails (Session 21B): connected unnamed paths this long, tagged for hiking or unpaved, mostly on
# public land, become "Unnamed trail · <land>" so a trail drawn on the Outdoors map can be selected.
MIN_UNNAMED_LENGTH_M = 1000
UNNAMED_PUBLIC_FRACTION = 0.5
UNNAMED_PREFIX = "Unnamed trail"
NEARBY_UNIT_M = 500  # an unnamed hiking trail off public land is named after public land this close


def hiking_tagged(t: dict) -> bool:
    """Tagged as a hiking trail by its mapper, not just a path."""
    return t.get("hiking") in ("yes", "designated") or bool(t.get("sac_scale")) or bool(t.get("trail_visibility"))


def keep_unnamed(t: dict, public: float, private: float) -> str | None:
    """Whether an unnamed trail is kept: "on" (mostly on public land), "near" (tagged for hiking and not
    mostly private; PAD-US misses some public land) or None."""
    if public >= UNNAMED_PUBLIC_FRACTION:
        return "on"
    if hiking_tagged(t) and private < UNNAMED_PUBLIC_FRACTION:
        return "near"
    return None


OFFICIAL_NAME_COVER = 0.6   # an unnamed trail takes an agency's name when this much of it is on agency trails
OFFICIAL_NAME_SHARE = 0.8   # ... and one name covers this much of that


def pick_official_name(names_at: list[set[str]], points: int) -> str | None:
    """From the agency trail names near each matched point of a trail (`points` sampled in all), the one name
    for it, or None when too little matches or the names disagree."""
    if not points or len(names_at) / points < OFFICIAL_NAME_COVER:
        return None
    counts = Counter(n for names in names_at for n in names)
    if not counts:
        return None
    ranked = counts.most_common()
    name, n = ranked[0]
    if len(ranked) > 1 and ranked[1][1] == n:
        return None  # two agency trails along all of it (a shared stretch): which name is a guess
    ok = n / len(names_at) >= OFFICIAL_NAME_SHARE and trail_name(name)
    return tidy_agency_name(name) if ok else None


REVIEWED_NAMES = HERE / "official_names.csv"


def reviewed_names(path: Path = REVIEWED_NAMES, renames: bool = False) -> dict[str, str]:
    """Names by trail ID, checked by hand (official_names.csv, made by names/make_official_names.py and
    names/suggestions.py). Empty when there's no file.

    For unnamed trails every row counts. With [renames], only the rows that may replace a name OSM already
    has: hikers' "Suggest a name change" (Session 22C), source "hiker", approved by hand."""
    if not path.exists():
        return {}
    import csv
    with open(path, encoding="utf-8-sig", newline="") as fh:
        rows = [r for r in csv.DictReader(fh) if r.get("name", "").strip()]
    if renames:
        rows = [r for r in rows if r.get("source") == "hiker" and r.get("approved_by_hand") == "yes"]
    return {r["trail_id"]: r["name"].strip() for r in rows}


def title_case(name: str) -> str:
    """Names agencies keep in capitals ("DOCTOR PARK", Forest Service) as written on a sign; others unchanged."""
    if not name.isupper():
        return name
    small = {"of", "the", "and", "to", "at", "on", "in", "a"}
    words = name.lower().split()
    return " ".join(w if i and w in small else w[:1].upper() + w[1:] for i, w in enumerate(words))


def tidy_agency_name(name: str) -> str:
    """An agency's name as the app shows it: single spaces, sign capitals, and "Trl" written out."""
    return re.sub(r"\bTrl\b\.?", "Trail", title_case(" ".join(name.split())), flags=re.I)


# Open on foot: not foot=no/private, and not access=no/private unless foot says walkers may (Turkey Mountain,
# Tulsa: its trails are access=no + foot=yes + bicycle=yes, "closed to everything but walkers and bikes").
FOOT_OK = ("yes", "designated", "permissive")
OPEN_ON_FOOT_SQL = """coalesce(tags['foot'], '') NOT IN ('no', 'private')
                AND (coalesce(tags['access'], '') NOT IN ('private', 'no')
                     OR coalesce(tags['foot'], '') IN ('yes', 'designated', 'permissive'))"""


def open_on_foot(t: dict) -> bool:
    """OPEN_ON_FOOT_SQL in Python."""
    return t.get("foot") not in ("no", "private") and (t.get("access") not in ("private", "no") or t.get("foot") in FOOT_OK)


def is_track_candidate(t: dict) -> bool:
    """An unnamed track open on foot (TRACK_SQL in Python): kept later only where it's in a park."""
    return not t.get("name") and t.get("highway") == "track" and open_on_foot(t) and t.get("area") != "yes"


def clip_to_parks(parts: list[np.ndarray], parks: list, units: list[str]) -> tuple[list[np.ndarray], str | None]:
    """The trail's pieces inside the park shapes (lon/lat), and the named park holding most of its length."""
    import shapely
    from shapely.ops import linemerge
    if not parks:
        return [], None
    line = shapely.MultiLineString(parts)
    inside = line.intersection(shapely.union_all(parks))
    lines = [g for g in getattr(inside, "geoms", [inside]) if g.geom_type in ("LineString", "MultiLineString")]
    flat = [s for g in lines for s in getattr(g, "geoms", [g])]
    if not flat:
        return [], None
    merged = linemerge(flat) if len(flat) > 1 else flat[0]
    pieces = [np.asarray(g.coords) for g in getattr(merged, "geoms", [merged]) if len(g.coords) >= 2]
    by_unit = Counter()
    for park, unit in zip(parks, units):
        if unit:
            by_unit[unit] += line.intersection(park).length
    return pieces, (by_unit.most_common(1)[0][0] if by_unit else None)
# A PAD-US unit name is used only if it reads like a place ("Keystone State Park"), not a parcel or easement
# ("B. L. I. P. Ii", "Abbey, Benedictine").
PLACE_WORDS = ("park", "forest", "wilderness", "open space", "preserve", "refuge", "monument", "recreation",
               "natural area", "wildlife area", "management area", "conservation area", "lake", "reservoir",
               "trail", "greenway", "field office", "grassland", "seashore", "lakeshore", "canyon", "mountain")


def place_name(unit: str | None) -> str | None:
    if not unit or "," in unit:
        return None
    return unit if any(w in unit.lower() for w in PLACE_WORDS) else None


# Parks whose unnamed tracks aren't walking trails: forests logged on their roads, off-road vehicle areas, land
# not yet a park. A park with no usable name (most often an unnamed parcel in the desert) is left out too.
NOT_WALKING_PARKS = ("county forest", "state forest", "local forest", "community forest", "school forest",
                     "vehicular", "ohv", "atv", "off-highway", "off highway", "off-road", "motorized", "proposed")


def walking_park(unit: str | None) -> bool:
    """Whether a park's unnamed tracks are kept as trails (Keystone Ancient Forest's are)."""
    return place_name(unit) is not None and not any(w in unit.lower() for w in NOT_WALKING_PARKS)


# Agency names that aren't a trail's: one word ("Lake", "Trail") or a road, fence or line.
NOT_TRAIL_NAMES = ("road", "rd", "fence", "maintenance", "maintanence", "boundary", "powerline", "pipeline")


# Winter routes: often on the same ground as a hiking path, but not its name ("SHELBURNE SNOMO", "Obsidian Dome Ski").
WINTER_NAMES = ("snomo", "snowmo", "snowmobile", "snowshoe", "ski", "xc", "nordic", "winter", "smt")
# Words that only describe a trail: a name made of nothing else is a label ("Walking Path", "Designated Route").
LABEL_WORDS = ("trail", "trails", "trl", "tr", "path", "pathway", "walkway", "walking", "hiking", "route", "loop", "spur",
               "connector", "access", "public", "designated", "horse", "bike", "ohv", "atv", "cart", "the", "to", "of", "and")
NO_NAME = re.compile(r"\b(?:un-?named|untitled|unknown|no name)\b|\bgolf\b", re.I)


# Slurs still in old agency data, some since renamed or blanked out by the agency ("UPPER SQ___ CREEK"). A trail with
# one stays unnamed until its current name is found.
OFFENSIVE = re.compile(r"squaw|\bsq_+|\bnegro\b|\bchinam[ae]n|\bdark(?:ey|ie)|\bredskin|\binjun|\bjaps?\b|\bhalf.?breed", re.I)


def trail_name(name: str) -> bool:
    """Whether an agency's name for a trail reads like one ("CANE SPRING", "Goat Creek"), not a label, a road, a
    winter route or a route number ("Un-Named", "Tr 327", "NFST-4581"). It needn't say "trail" or name a park."""
    if "," in name or NO_NAME.search(name) or OFFENSIVE.search(name):
        return False
    words = [w.strip(".()#") for w in re.split(r"[\s/-]+", name.lower())]
    words = [w for w in words if w]
    if len(words) < 2 or words[-1] == "snow" or any(w in NOT_TRAIL_NAMES or w in WINTER_NAMES for w in words):
        return False
    if all(w in LABEL_WORDS for w in words):
        return False
    if any(c.isdigit() for c in name):  # "First Notch 2" is a name; "Primary 156" and "Fr 54/59 Bypass" are numbers
        return sum(len(w) > 2 and w.isalpha() and w not in ("ohv", "atv") for w in words) > 1
    return True


UNPAVED = ("dirt", "ground", "earth", "gravel", "fine_gravel", "compacted", "grass", "sand", "rock", "rocks",
           "pebblestone", "mud", "woodchips", "unpaved", "stone")
LOOP_CLOSE_M = 60                 # ends this close: a loop
TRAILHEAD_NEAR_M = 300
SIMPLIFY_M = 3.0                  # geometry tolerance in the files
SAMPLE_M = 25.0                   # elevation sample spacing
ASCENT_HYSTERESIS_M = 3.0         # ignore wiggles smaller than this (DEM noise)
MATCH_SAMPLE_M = 50.0
MATCH_TOLERANCE_M = 25.0
VERIFIED_FRACTION = 0.7
LONG_DISTANCE_M = 80_000

EARTH_R = 6_371_008.8


def log(*a):
    print(*a, flush=True)


# --------------------------------------------------------------------------------------------------
# Small geometry helpers (lon/lat in degrees, distances in metres)

def haversine(lon1, lat1, lon2, lat2):
    lon1, lat1, lon2, lat2 = map(np.radians, (lon1, lat1, lon2, lat2))
    a = np.sin((lat2 - lat1) / 2) ** 2 + np.cos(lat1) * np.cos(lat2) * np.sin((lon2 - lon1) / 2) ** 2
    return 2 * EARTH_R * np.arcsin(np.sqrt(np.minimum(a, 1.0)))


def line_length(coords: np.ndarray) -> float:
    if len(coords) < 2:
        return 0.0
    return float(haversine(coords[:-1, 0], coords[:-1, 1], coords[1:, 0], coords[1:, 1]).sum())


def densify(coords: np.ndarray, step: float) -> np.ndarray:
    """Points every `step` metres along the line (always including both ends)."""
    seg = haversine(coords[:-1, 0], coords[:-1, 1], coords[1:, 0], coords[1:, 1])
    cum = np.concatenate([[0.0], np.cumsum(seg)])
    total = cum[-1]
    if total <= 0:
        return coords[:1]
    d = np.append(np.arange(0.0, total, step), total)
    return np.column_stack([np.interp(d, cum, coords[:, 0]), np.interp(d, cum, coords[:, 1])])


def encode_polyline(coords: np.ndarray) -> str:
    """The app's PolylineCodec: Google's algorithm at 6 decimals, latitude first."""
    out = []
    last_lat = last_lon = 0
    for lon, lat in coords:
        ilat, ilon = int(round(lat * 1e6)), int(round(lon * 1e6))
        for v in (ilat - last_lat, ilon - last_lon):
            v = ~(v << 1) if v < 0 else v << 1
            while v >= 0x20:
                out.append(chr((0x20 | (v & 0x1F)) + 63))
                v >>= 5
            out.append(chr(v + 63))
        last_lat, last_lon = ilat, ilon
    return "".join(out)


# --------------------------------------------------------------------------------------------------
# 1. Extract from OSM

_UNPAVED_SQL = ", ".join(f"'{v}'" for v in UNPAVED)
# An unnamed way that may be a trail: a path or bridleway, or a footway tagged for hiking or unpaved; not a
# sidewalk, crossing, closed, private, informal (social) or area way.
UNNAMED_SQL = f"""tags['name'] IS NULL AND tags['highway'] IN ('path', 'footway', 'bridleway')
                AND (tags['highway'] <> 'footway' OR tags['hiking'] IN ('yes', 'designated')
                     OR tags['sac_scale'] IS NOT NULL OR tags['trail_visibility'] IS NOT NULL
                     OR tags['surface'] IN ({_UNPAVED_SQL}))
                AND coalesce(tags['footway'], '') NOT IN ('sidewalk', 'crossing', 'link', 'traffic_island')
                AND {OPEN_ON_FOOT_SQL}
                AND coalesce(tags['informal'], '') <> 'yes'
                AND coalesce(tags['area'], '') <> 'yes'"""


def is_unnamed_candidate(t: dict) -> bool:
    """UNNAMED_SQL in Python (for the ways already read)."""
    hw = t.get("highway")
    if t.get("name") or hw not in ("path", "footway", "bridleway"):
        return False
    if hw == "footway" and not (t.get("hiking") in ("yes", "designated") or t.get("sac_scale") or
                                t.get("trail_visibility") or t.get("surface") in UNPAVED):
        return False
    return (t.get("footway") not in ("sidewalk", "crossing", "link", "traffic_island") and
            open_on_foot(t) and t.get("informal") != "yes" and t.get("area") != "yes")


TRACK_SQL = f"""tags['name'] IS NULL AND tags['highway'] = 'track'
                AND {OPEN_ON_FOOT_SQL}
                AND coalesce(tags['area'], '') <> 'yes'"""
PARK_CELL_DEG = 0.25  # grid for matching tracks to park shapes in DuckDB

EXTRACT_VERSION = 4  # 2: unnamed paths (Session 21B); 3: unnamed tracks in parks; 4: access=no with foot=yes


def _extract_version(store: Path) -> int:
    try:
        with sqlite3.connect(store) as db:
            return int(db.execute("SELECT value FROM meta WHERE key = 'version'").fetchone()[0])
    except Exception:
        return 1


def park_tracks(con, coords: dict, parent: dict, find) -> list[tuple]:
    """
    Unnamed tracks in parks (Session 21B): in a city, county, regional or state park a track is usually a
    walking trail (Keystone Ancient Forest's). Tracks (in DuckDB table `tk`, nodes in `tkn`) whose bounds meet
    a park's, matched on a PARK_CELL_DEG grid, are read; those that cross a park are joined when connected.
    build_state cuts them to the park. Adds the tracks' lines to `coords`.
    """
    import shapely
    parks, rows = [], []
    for code in STATES:
        for f in padus_features(code):
            if (f.get("properties") or {}).get("Mang_Name") in PARK_MANAGERS:
                g = _valid(shapely.from_geojson(json.dumps(f["geometry"])))
                if g is None or g.is_empty:
                    continue
                w, s, e, n = g.bounds
                k = len(parks)
                parks.append(g)
                for cx in range(math.floor(w / PARK_CELL_DEG), math.floor(e / PARK_CELL_DEG) + 1):
                    for cy in range(math.floor(s / PARK_CELL_DEG), math.floor(n / PARK_CELL_DEG) + 1):
                        rows.append((k, cx, cy, w, s, e, n))
    cols = list(zip(*rows)) if rows else [[]] * 7
    con.execute("""CREATE TABLE pc AS SELECT unnest(?::INT[]) AS k, unnest(?::INT[]) AS cx, unnest(?::INT[]) AS cy,
                   unnest(?::DOUBLE[]) AS w, unnest(?::DOUBLE[]) AS s, unnest(?::DOUBLE[]) AS e, unnest(?::DOUBLE[]) AS n""",
                [list(c) for c in cols])
    d = PARK_CELL_DEG
    con.execute("""CREATE TABLE tb AS SELECT t.way, min(nd.lon) AS w, min(nd.lat) AS s, max(nd.lon) AS e, max(nd.lat) AS n
                   FROM tkn t JOIN n nd ON nd.id = t.node GROUP BY t.way""")
    con.execute(f"""
        CREATE TABLE tcand AS SELECT DISTINCT tc.way, pc.k FROM (
            SELECT way, w, s, e, n, cx, unnest(generate_series(floor(s / {d})::INT, floor(n / {d})::INT)) AS cy
            FROM (SELECT way, w, s, e, n, unnest(generate_series(floor(w / {d})::INT, floor(e / {d})::INT)) AS cx FROM tb)
        ) tc JOIN pc ON tc.cx = pc.cx AND tc.cy = pc.cy
        WHERE tc.e >= pc.w AND tc.w <= pc.e AND tc.n >= pc.s AND tc.s <= pc.n""")
    lines = {}
    cur = con.execute("""
        SELECT t.way, list(nd.lon ORDER BY t.i), list(nd.lat ORDER BY t.i) FROM tkn t JOIN n nd ON nd.id = t.node
        WHERE t.way IN (SELECT way FROM tcand) GROUP BY t.way""")
    while batch := cur.fetchmany(50_000):
        for way, lons, lats in batch:
            if len(lons) >= 2:
                lines[way] = np.column_stack([np.asarray(lons), np.asarray(lats)])
    pairs = [(w, k) for w, k in con.execute("SELECT way, k FROM tcand").fetchall() if w in lines]
    if pairs:
        hits = shapely.intersects(np.array([shapely.LineString(lines[w]) for w, _ in pairs], dtype=object),
                                  np.array([parks[k] for _, k in pairs], dtype=object))
        kept = sorted({w for (w, _), hit in zip(pairs, hits) if hit})
    else:
        kept = []
    tags = {wid: dict(t or {}) for wid, t in con.execute(
        "SELECT id, tags FROM tk WHERE id IN (SELECT unnest(?::BIGINT[]))", [kept]).fetchall()}
    for w in kept:
        coords[w] = lines[w]
        parent[w] = w
    con.execute("CREATE TABLE kt AS SELECT unnest(?::BIGINT[]) AS way", [kept])
    for a, b in con.execute("""
        SELECT a.way, b.way FROM tkn a JOIN tkn b ON a.node = b.node AND a.way < b.way
        JOIN kt ka ON ka.way = a.way JOIN kt kb ON kb.way = b.way""").fetchall():
        ra, rb = find(a), find(b)
        if ra != rb:
            parent[max(ra, rb)] = min(ra, rb)
    groups = defaultdict(list)
    for w in kept:
        groups[find(w)].append(w)
    log(f"  {len(kept)} unnamed tracks in or by {len(parks)} parks, in {len(groups)} connected groups")
    out = []
    for members in groups.values():
        longest = max(members, key=lambda w: line_length(coords[w]))
        out.append(("k", min(members), "", tags.get(longest, {}), sorted(members)))
    return out


def osm_store_path(pbf: Path) -> Path:
    return WORK / f"osm-{pbf.name.removesuffix('.osm.pbf')}.sqlite"


def extract(pbf: Path) -> Path:
    """Reads trails out of the OSM file into a small SQLite store (skipped if it's newer than the file)."""
    import duckdb
    import shapely
    from shapely.ops import linemerge

    store = osm_store_path(pbf)
    if store.exists() and store.stat().st_mtime > pbf.stat().st_mtime and _extract_version(store) == EXTRACT_VERSION:
        log(f"Using {store.name}")
        return store
    t0 = time.time()
    tmp = WORK / "duckdb-tmp"
    tmp.mkdir(parents=True, exist_ok=True)
    con = duckdb.connect()
    con.execute(f"INSTALL spatial; LOAD spatial; SET memory_limit='6GB'; SET temp_directory='{tmp.as_posix()}'")
    src = f"ST_ReadOSM('{pbf.as_posix()}')"

    log(f"Reading route relations from {pbf.name}")
    con.execute(f"""
        CREATE TABLE rel AS SELECT id, tags, refs, ref_types FROM {src}
        WHERE kind = 'relation' AND tags['type'] = 'route' AND tags['route'] IN ('hiking', 'foot')""")
    con.execute("""
        CREATE TABLE relway AS
        SELECT DISTINCT id AS rel, ref AS way FROM (SELECT id, unnest(refs) AS ref, unnest(ref_types) AS t FROM rel)
        WHERE t = 'way'""")

    log("Reading ways")
    hw = ", ".join(f"'{h}'" for h in PATH_HIGHWAYS)
    con.execute(f"""
        CREATE TABLE w AS SELECT id, tags, refs FROM {src}
        WHERE kind = 'way' AND (
            id IN (SELECT way FROM relway)
            OR (tags['highway'] IN ({hw}) AND tags['name'] IS NOT NULL
                AND coalesce(tags['footway'], '') NOT IN ('sidewalk', 'crossing')
                AND {OPEN_ON_FOOT_SQL}
                AND coalesce(tags['area'], '') <> 'yes')
            OR ({UNNAMED_SQL})
            OR ({TRACK_SQL}))""")
    # Unnamed tracks are kept apart: only those in parks are read further (below).
    con.execute(f"CREATE TABLE tk AS SELECT id, tags, refs FROM w WHERE ({TRACK_SQL}) AND id NOT IN (SELECT way FROM relway)")
    con.execute("DELETE FROM w WHERE id IN (SELECT id FROM tk)")
    con.execute("CREATE TABLE wn AS SELECT id AS way, unnest(refs) AS node, generate_subscripts(refs, 1) AS i FROM w")
    con.execute("CREATE TABLE tkn AS SELECT id AS way, unnest(refs) AS node, generate_subscripts(refs, 1) AS i FROM tk")

    log("Reading nodes")
    con.execute(f"""
        CREATE TABLE n AS SELECT id, lon, lat FROM {src}
        WHERE kind = 'node' AND id IN (SELECT node FROM wn UNION ALL SELECT node FROM tkn)""")
    con.execute(f"""
        CREATE TABLE th AS SELECT lon, lat FROM {src}
        WHERE kind = 'node' AND (tags['highway'] = 'trailhead' OR tags['amenity'] = 'parking')""")

    counts = con.execute("SELECT (SELECT count(*) FROM rel), (SELECT count(*) FROM w), (SELECT count(*) FROM th)").fetchone()
    log(f"  {counts[0]} route relations, {counts[1]} ways, {counts[2]} trailheads and car parks ({time.time() - t0:.0f} s)")

    # Way geometries.
    coords: dict[int, np.ndarray] = {}
    cur = con.execute("""
        SELECT wn.way, list(n.lon ORDER BY wn.i), list(n.lat ORDER BY wn.i)
        FROM wn JOIN n ON n.id = wn.node GROUP BY wn.way""")
    while rows := cur.fetchmany(50_000):
        for way, lons, lats in rows:
            if len(lons) >= 2:
                coords[way] = np.column_stack([np.asarray(lons), np.asarray(lats)])
    way_tags = {wid: dict(tags or {}) for wid, tags in con.execute("SELECT id, tags FROM w").fetchall()}

    trails = []

    # Route relations.
    for rid, tags, refs, types in con.execute("SELECT id, tags, refs, ref_types FROM rel").fetchall():
        tags = dict(tags or {})
        members = [r for r, t in zip(refs, types) if t == "way" and r in coords]
        name = tags.get("name") or tags.get("ref")
        if not members or not name:
            continue
        trails.append(("r", rid, name, tags, members))

    # Named ways: connected ways with the same name, unless their relation already has that name.
    def norm(s):
        return " ".join(s.lower().split())

    covered = set()
    rel_names = {rid: norm(dict(tags or {}).get("name") or "") for rid, tags in con.execute("SELECT id, tags FROM rel").fetchall()}
    for rid, way in con.execute("SELECT rel, way FROM relway").fetchall():
        name = way_tags.get(way, {}).get("name")
        if name and norm(name) == rel_names.get(rid):
            covered.add(way)

    named = {wid: norm(t["name"]) for wid, t in way_tags.items()
             if t.get("name") and t.get("highway") in PATH_HIGHWAYS and wid not in covered
             and t.get("footway") not in ("sidewalk", "crossing") and open_on_foot(t)
             and t.get("area") != "yes" and wid in coords}
    parent = {w: w for w in named}

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    con.execute("CREATE TABLE nw AS SELECT unnest(?::BIGINT[]) AS way, unnest(?::VARCHAR[]) AS name",
                [list(named), list(named.values())])
    for a, b in con.execute("""
        SELECT a.way, b.way FROM wn a JOIN wn b ON a.node = b.node AND a.way < b.way
        JOIN nw na ON na.way = a.way JOIN nw nb ON nb.way = b.way AND nb.name = na.name""").fetchall():
        ra, rb = find(a), find(b)
        if ra != rb:
            parent[max(ra, rb)] = min(ra, rb)
    groups = defaultdict(list)
    for w in named:
        groups[find(w)].append(w)
    for root, members in groups.items():
        names = Counter(way_tags[w]["name"] for w in members)
        tags = dict(way_tags[min(members)])
        trails.append(("w", min(members), names.most_common(1)[0][0], tags, sorted(members)))

    # Unnamed paths (Session 21B): connected unnamed candidates, not in any hiking route, become one trail.
    in_routes = {w for _, w in con.execute("SELECT rel, way FROM relway").fetchall()}
    unnamed = [wid for wid, t in way_tags.items() if wid in coords and wid not in in_routes and is_unnamed_candidate(t)]
    for w in unnamed:
        parent[w] = w
    con.execute("CREATE TABLE uw AS SELECT unnest(?::BIGINT[]) AS way", [unnamed])
    for a, b in con.execute("""
        SELECT a.way, b.way FROM wn a JOIN wn b ON a.node = b.node AND a.way < b.way
        JOIN uw ua ON ua.way = a.way JOIN uw ub ON ub.way = b.way""").fetchall():
        ra, rb = find(a), find(b)
        if ra != rb:
            parent[max(ra, rb)] = min(ra, rb)
    ugroups = defaultdict(list)
    for w in unnamed:
        ugroups[find(w)].append(w)
    for members in ugroups.values():
        # The tags of the longest way speak for the group.
        longest = max(members, key=lambda w: line_length(coords[w]))
        trails.append(("u", min(members), "", dict(way_tags[longest]), sorted(members)))
    log(f"  {len(unnamed)} unnamed paths in {len(ugroups)} connected groups")
    trails += park_tracks(con, coords, parent, find)

    # Merge each trail's ways into as few lines as possible.
    WORK.mkdir(parents=True, exist_ok=True)
    part = store.with_suffix(".part")
    part.unlink(missing_ok=True)
    db = sqlite3.connect(part)
    db.execute("""CREATE TABLE trails (id TEXT PRIMARY KEY, name TEXT, tags TEXT, parts TEXT,
                  w REAL, s REAL, e REAL, n REAL, length REAL)""")
    db.execute("CREATE TABLE trailheads (lon REAL, lat REAL)")
    db.execute("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
    db.execute("INSERT INTO meta VALUES ('version', ?)", (str(EXTRACT_VERSION),))
    db.executemany("INSERT INTO trailheads VALUES (?, ?)", con.execute("SELECT lon, lat FROM th").fetchall())
    kept = 0
    for kind, oid, name, tags, members in trails:
        lines = shapely.MultiLineString([coords[w] for w in members])
        merged = linemerge(lines)
        parts = [np.asarray(g.coords) for g in getattr(merged, "geoms", [merged])]
        parts = [p for p in parts if len(p) >= 2]
        length = sum(line_length(p) for p in parts)
        if not parts or (kind == "w" and length < MIN_NAMED_LENGTH_M) or (kind in ("u", "k") and length < MIN_UNNAMED_LENGTH_M):
            continue
        parts.sort(key=line_length, reverse=True)
        allc = np.concatenate(parts)
        keep_tags = {k: v for k, v in tags.items() if k in (
            "name", "ref", "network", "operator", "description", "dog", "highway", "sac_scale", "trail_visibility",
            "surface", "website", "wikipedia", "wikidata", "osmc:symbol", "distance", "access", "fee", "hiking", "mtb")}
        db.execute("INSERT INTO trails VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", (
            f"{kind}{oid}", name, json.dumps(keep_tags),
            json.dumps([np.round(p, 7).tolist() for p in parts]),
            float(allc[:, 0].min()), float(allc[:, 1].min()), float(allc[:, 0].max()), float(allc[:, 1].max()), length))
        kept += 1
    db.commit()
    db.close()
    part.replace(store)
    log(f"Extracted {kept} trails ({sum(1 for t in trails if t[0] == 'r')} route relations) in {time.time() - t0:.0f} s")
    return store


ROUTE_NETWORKS = {"iwn": "national", "nwn": "national", "rwn": "regional"}  # anything else: local


def write_routes(store: Path, out: Path) -> Path:
    """Writes the hiking route relations as a GeoPackage for the Outdoors map (layer "route"), with the
    same IDs as the trail files, so the map and the trail database agree on what a route is."""
    import duckdb

    if out.exists() and out.stat().st_mtime > store.stat().st_mtime:
        return out
    db = sqlite3.connect(store)
    rows = []
    for tid, name, tags, parts in db.execute("SELECT id, name, tags, parts FROM trails WHERE id LIKE 'r%'"):
        t = json.loads(tags)
        lines = ", ".join("(" + ", ".join(f"{x} {y}" for x, y in p) + ")" for p in json.loads(parts))
        network = str(t.get("network", "")).split(":")[-1].lower()
        rows.append((tid, name, t.get("ref"), ROUTE_NETWORKS.get(network, "local"), f"MULTILINESTRING ({lines})"))
    db.close()
    part = out.with_name(out.stem + ".part.gpkg")
    part.unlink(missing_ok=True)
    con = duckdb.connect()
    con.execute("INSTALL spatial; LOAD spatial; SET geometry_always_xy = true")  # longitude, latitude
    con.execute("CREATE TABLE routes (trail_id VARCHAR, name VARCHAR, ref VARCHAR, network VARCHAR, wkt VARCHAR)")
    con.executemany("INSERT INTO routes VALUES (?, ?, ?, ?, ?)", rows)
    con.execute(f"""COPY (SELECT trail_id, name, ref, network, ST_GeomFromText(wkt) AS geom FROM routes)
                    TO '{part.as_posix()}' WITH (FORMAT GDAL, DRIVER 'GPKG', SRS 'EPSG:4326', LAYER_NAME 'routes')""")
    con.close()
    part.replace(out)
    log(f"Wrote {len(rows)} hiking routes to {out.name}")
    return out


# --------------------------------------------------------------------------------------------------
# 2. Elevation

class Dem:
    """Terrarium elevation tiles, downloaded once into work/trails/dem/ and sampled bilinearly."""

    def __init__(self):
        self.dir = WORK / "dem" / str(DEM_ZOOM)
        self.cache: dict[tuple[int, int], np.ndarray | None] = {}

    def tile_xy(self, lon, lat):
        n = 2 ** DEM_ZOOM
        x = (np.asarray(lon) + 180.0) / 360.0 * n
        lat_r = np.radians(np.asarray(lat))
        y = (1.0 - np.arcsinh(np.tan(lat_r)) / math.pi) / 2.0 * n
        return x, y

    def tiles_for(self, coords: np.ndarray) -> set[tuple[int, int]]:
        x, y = self.tile_xy(coords[:, 0], coords[:, 1])
        return set(zip(np.floor(x).astype(int).tolist(), np.floor(y).astype(int).tolist()))

    def path(self, x, y):
        return self.dir / str(x) / f"{y}.png"

    def fetch(self, tiles: set[tuple[int, int]]):
        missing = [t for t in tiles if not self.path(*t).exists()]
        if not missing:
            return
        log(f"Downloading {len(missing)} elevation tiles")

        def get(t):
            p = self.path(*t)
            p.parent.mkdir(parents=True, exist_ok=True)
            for attempt in range(4):
                try:
                    req = urllib.request.Request(DEM_URL.format(z=DEM_ZOOM, x=t[0], y=t[1]), headers={"User-Agent": USER_AGENT})
                    with urllib.request.urlopen(req, timeout=60) as r:
                        data = r.read()
                    p.with_suffix(".part").write_bytes(data)
                    p.with_suffix(".part").replace(p)
                    return
                except urllib.error.HTTPError as e:
                    if e.code in (403, 404):
                        p.write_bytes(b"")  # no tile here (sea)
                        return
                except Exception:
                    pass
                time.sleep(2 ** attempt)

        with cf.ThreadPoolExecutor(16) as pool:
            for i, _ in enumerate(pool.map(get, missing), 1):
                if i % 2000 == 0:
                    log(f"  {i}/{len(missing)}")

    def tile(self, x, y):
        key = (x, y)
        if key not in self.cache:
            if len(self.cache) > 4000:
                self.cache.clear()
            from PIL import Image
            p = self.path(x, y)
            arr = None
            if p.exists() and p.stat().st_size:
                rgb = np.asarray(Image.open(p).convert("RGB"), dtype=np.float32)
                arr = rgb[:, :, 0] * 256.0 + rgb[:, :, 1] + rgb[:, :, 2] / 256.0 - 32768.0
                # US land routes only. Mask voids and corrupt pixels before bilinear
                # interpolation can spread them into profiles and ascent totals.
                arr[(arr < -100) | (arr > 6300)] = np.nan
                # This Michigan tile also contains a strip of plausible-looking zeros
                # beside the void. Only mask the damaged block on the known bad file.
                if (DEM_ZOOM, x, y) == (13, 2138, 2975) and hashlib.sha256(p.read_bytes()).hexdigest() == (
                    "35e3acf73c13e75011034f1191ad769ebb491ff02f0a843dee9ec38d668156d5"
                ):
                    arr[108:158, 24:136] = np.nan
            self.cache[key] = arr
        return self.cache[key]

    def sample(self, coords: np.ndarray) -> np.ndarray:
        x, y = self.tile_xy(coords[:, 0], coords[:, 1])
        px, py = x * 256 - 0.5, y * 256 - 0.5
        x0, y0 = np.floor(px).astype(np.int64), np.floor(py).astype(np.int64)
        dx, dy = px - x0, py - y0

        def value(xx, yy):
            out = np.full(len(xx), np.nan)
            keys = (xx // 256) * (1 << 24) + (yy // 256)
            for k in np.unique(keys):
                m = keys == k
                t = self.tile(int(k >> 24), int(k & 0xFFFFFF))
                if t is not None:
                    out[m] = t[yy[m] % 256, xx[m] % 256]
            return out

        return (value(x0, y0) * (1 - dx) * (1 - dy) + value(x0 + 1, y0) * dx * (1 - dy)
                + value(x0, y0 + 1) * (1 - dx) * dy + value(x0 + 1, y0 + 1) * dx * dy)


def climb(elev: np.ndarray) -> tuple[float, float]:
    """Ascent and descent along a profile, ignoring changes smaller than the hysteresis."""
    e = elev[~np.isnan(elev)]
    if len(e) < 2:
        return 0.0, 0.0
    up = down = 0.0
    ref = e[0]
    for v in e[1:]:
        if v - ref >= ASCENT_HYSTERESIS_M:
            up += v - ref
            ref = v
        elif ref - v >= ASCENT_HYSTERESIS_M:
            down += ref - v
            ref = v
    return up, down


LEVELS = ["EASY", "MODERATE", "HARD", "STRENUOUS"]


def difficulty(length_m: float, ascent_m: float, descent_m: float, loop: bool) -> str:
    """
    Effort for the hike most people do: a loop once round, anything else out and back. Naismith's rule
    (5 km/h plus an hour per 600 m of climb) gives the hours; a steep climb (15% average grade, or 25%)
    moves it up one or two levels.
    """
    if loop:
        dist, climb_m = length_m, ascent_m
    else:
        dist, climb_m = 2 * length_m, ascent_m + descent_m
    hours = dist / 5000.0 + climb_m / 600.0
    level = 0 if hours < 1.5 else 1 if hours < 3.0 else 2 if hours < 5.5 else 3
    grade = max(ascent_m, descent_m) / length_m if length_m > 0 else 0.0
    level += 2 if grade >= 0.25 else 1 if grade >= 0.15 else 0
    return LEVELS[min(level, 3)]


# --------------------------------------------------------------------------------------------------
# 3. Verification (USGS National Digital Trails) and land managers (USGS PAD-US)

def metric_crs(code: str) -> str:
    """A projection in metres for the state: CONUS Albers, or Alaska's or Hawaii's own."""
    return {"AK": "EPSG:3338", "HI": "EPSG:32604"}.get(code, "EPSG:5070")


def state_names() -> dict[str, tuple[str, object]]:
    """Census code -> (name, polygon)."""
    import duckdb
    import shapely
    path = WORK / "cb_2024_us_state_500k.zip"
    if not path.exists():
        download(STATES_URL, path)
    con = duckdb.connect()
    con.execute("LOAD spatial")
    rows = con.execute(f"SELECT STUSPS, NAME, ST_AsWKB(geom) FROM ST_Read('/vsizip/{path.as_posix()}/cb_2024_us_state_500k.shp')").fetchall()
    return {code: (name, shapely.from_wkb(bytes(wkb))) for code, name, wkb in rows}


def download(url: str, path: Path):
    log(f"Downloading {url}")
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_suffix(path.suffix + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=120) as r, open(part, "wb") as f:
        while chunk := r.read(1 << 20):
            f.write(chunk)
    part.replace(path)


def _valid(g):
    """The geometry repaired if it's invalid (point-in-polygon tests on a self-crossing ring go wrong)."""
    import shapely
    if g is None or shapely.is_valid(g):
        return g
    try:
        return shapely.make_valid(g)
    except shapely.errors.GEOSException:
        return g.buffer(0)


def _get(url: str, attempts: int = 5) -> bytes:
    for attempt in range(attempts):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(req, timeout=180) as r:
                return r.read()
        except Exception:
            if attempt == attempts - 1:
                raise
            time.sleep(5 * 2 ** attempt)


class Projected:
    """Geometry in the state's metric projection."""

    def __init__(self, code: str):
        from pyproj import Transformer
        self.t = Transformer.from_crs("EPSG:4326", metric_crs(code), always_xy=True)

    def geoms(self, geoms):
        import shapely
        return shapely.transform(geoms, lambda c: np.column_stack(self.t.transform(c[:, 0], c[:, 1])))

    def points(self, parts: list[np.ndarray], step: float):
        """Points every `step` metres along the trail."""
        import shapely
        pts = np.concatenate([densify(p, step) for p in parts])
        x, y = self.t.transform(pts[:, 0], pts[:, 1])
        return shapely.points(x, y)


def usgs_trails(state_name: str) -> Path:
    """
    A state's USGS National Digital Trails segments, trimmed from the USGS transportation package to
    the columns used here: work/trails/ntd/trails-<year>/<State>.parquet (wkb, pets_desc, name, nst).
    The package is mostly roads (Colorado's: 894 MB, its trails 52 MB), so only the trimmed file is
    kept in the monthly job's cache; a new year's folder downloads the packages again, once a year.
    """
    import duckdb

    safe = state_name.replace(" ", "_")
    out = WORK / "ntd" / f"trails-{datetime.date.today().year}" / f"{safe}.parquet"
    if out.exists():
        return out
    gpkg = WORK / "ntd" / f"TRAN_{safe}_State_GPKG.gpkg"
    downloaded = not gpkg.exists()
    if downloaded:
        z = WORK / "ntd" / f"TRAN_{safe}_State_GPKG.zip"
        download(NTD_URL.format(name=safe), z)
        with zipfile.ZipFile(z) as zf:
            zf.extract(gpkg.name, gpkg.parent)
        z.unlink()
    out.parent.mkdir(parents=True, exist_ok=True)
    part = out.with_suffix(".part")
    con = duckdb.connect()
    con.execute("LOAD spatial")
    con.execute(f"""
        COPY (SELECT ST_AsWKB(ST_Force2D(SHAPE)) AS wkb, pets_desc, name, nationaltraildesignation AS nst
              FROM ST_Read('{gpkg.as_posix()}', layer='Trans_TrailSegment'))
        TO '{part.as_posix()}' (FORMAT parquet, COMPRESSION zstd)""")
    con.close()
    part.replace(out)
    if downloaded:
        gpkg.unlink()  # only one this run fetched: a package already here is left alone
    return out


class AgencyTrails:
    """
    A state's USGS National Digital Trails segments (agency trail data: USFS, NPS, BLM, FWS, state and
    local sources). Their maintainer field isn't used for the land manager: some states' collections
    label every trail "State".
    """

    def __init__(self, state_name: str, proj: Projected):
        import duckdb
        import shapely

        con = duckdb.connect()
        rows = con.execute(f"SELECT wkb, pets_desc, name FROM '{usgs_trails(state_name).as_posix()}'").fetchall()
        self.proj = proj
        self.pets = [r[1] for r in rows]
        self.names = [(r[2] or "").strip() for r in rows]
        self.tree = shapely.STRtree(proj.geoms(shapely.from_wkb([bytes(r[0]) for r in rows])))
        log(f"  {len(rows)} USGS trail segments")

    def match(self, parts: list[np.ndarray]) -> tuple[float, bool | None]:
        """(fraction of the trail within MATCH_TOLERANCE_M of an agency trail, the agency's dog rule or None)."""
        points = self.proj.points(parts, MATCH_SAMPLE_M)
        idx_pt, idx_geom = self.tree.query(points, predicate="dwithin", distance=MATCH_TOLERANCE_M)
        if len(idx_pt) == 0:
            return 0.0, None
        pets = Counter(self.pets[g] for g in idx_geom if self.pets[g] in ("Yes", "No"))
        dogs = None if not pets else pets.most_common(1)[0][0] == "Yes"
        return len(np.unique(idx_pt)) / len(points), dogs

    def official_name(self, parts: list[np.ndarray]) -> str | None:
        """The agency's name for an unnamed trail it also has (public domain), when one name covers it."""
        points = self.proj.points(parts, MATCH_SAMPLE_M)
        idx_pt, idx_geom = self.tree.query(points, predicate="dwithin", distance=MATCH_TOLERANCE_M)
        names_at = defaultdict(set)
        for pt, g in zip(idx_pt.tolist(), idx_geom.tolist()):
            if self.names[g]:
                names_at[pt].add(self.names[g])
        return pick_official_name(list(names_at.values()), len(points))


PADUS_QUERY = "https://edits.nationalmap.gov/arcgis/rest/services/PAD-US/PAD_US_4_1/MapServer/0/query"
# PAD-US manager names -> the app's LandManager. Other federal, state and district managers -> OTHER.
PADUS_MANAGERS = {
    "NPS": "NATIONAL_PARK", "USFS": "NATIONAL_FOREST", "BLM": "BLM", "FWS": "FISH_AND_WILDLIFE",
    "SPR": "STATE_PARK", "CITY": "LOCAL_PARK", "CNTY": "LOCAL_PARK", "REG": "LOCAL_PARK", "RWD": "LOCAL_PARK",
    "UNKL": "LOCAL_PARK", "PVT": "PRIVATE", "NGO": "PRIVATE",
}
LAND_MIN_FRACTION = 0.3   # less of the trail than this on PAD-US land: manager unknown


def padus_features(code: str) -> list[dict]:
    """A state's PAD-US 4.1 fee (ownership) parcels with a shape, as GeoJSON features, from the USGS map
    service, cached in work/trails/padus/ (v2: with the unit's name, "Keystone State Park"; Session 21B)."""
    path = WORK / "padus" / "v2" / f"{code}.json"
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        # Parcels by ID, 200 at a time, shapes simplified to about 50 m (plenty to tell whose
        # land a trail is on). Some parcels (Alaska's) have close to a million points and time the
        # service out: a batch that does is split into tens, then single parcels simplified to
        # about 800 m, and a parcel that still fails is left out (its trails may show "unknown").
        ids = json.loads(_get(f"{PADUS_QUERY}?" + urllib.parse.urlencode(
            {"where": f"State_Nm='{code}'", "returnIdsOnly": "true", "f": "json"})))["objectIds"] or []
        ids.sort()

        def fetch(batch, tolerance):
            params = urllib.parse.urlencode({
                "objectIds": ",".join(map(str, batch)), "outFields": "Mang_Name,Unit_Nm", "outSR": 4326,
                "f": "geojson", "maxAllowableOffset": tolerance})
            return json.loads(_get(f"{PADUS_QUERY}?{params}", attempts=2)).get("features", [])

        features, skipped = [], []
        for i in range(0, len(ids), 200):
            try:
                features += fetch(ids[i:i + 200], 0.0005)
                continue
            except Exception:
                log(f"  PAD-US timed out on parcels {i}-{i + 199}; asking for fewer at a time")
            for j in range(i, min(i + 200, len(ids)), 10):
                try:
                    features += fetch(ids[j:j + 10], 0.002)
                    continue
                except Exception:
                    pass
                for one in ids[j:j + 10]:
                    try:
                        features += fetch([one], 0.008)
                    except Exception:
                        skipped.append(one)
                        log(f"  PAD-US parcel {one} timed out; left out")
        log(f"  {len(features)} of {len(ids)} PAD-US parcels" + (f" ({len(skipped)} left out)" if skipped else ""))
        path.with_suffix(".part").write_text(json.dumps(features))
        path.with_suffix(".part").replace(path)
    return [f for f in json.loads(path.read_text()) if f.get("geometry")]


# PAD-US managers of city, county, regional and state parks: where an unnamed track is usually a walking trail
# (on national forest, BLM and wildlife land it's usually a road for vehicles).
PARK_MANAGERS = ("SPR", "CITY", "CNTY", "REG", "UNKL")


class LandManagers:
    """A state's PAD-US parcels: who manages the land along a trail, and its name."""

    def __init__(self, code: str, proj: Projected):
        import shapely
        features = padus_features(code)
        geoms = np.array([_valid(g) for g in shapely.from_geojson([json.dumps(f["geometry"]) for f in features])],
                         dtype=object)
        self.managers = [(f.get("properties") or {}).get("Mang_Name") for f in features]
        self.units = [((f.get("properties") or {}).get("Unit_Nm") or "").strip() for f in features]
        self.proj = proj
        self.tree = shapely.STRtree(proj.geoms(geoms))
        parks = [i for i, m in enumerate(self.managers) if m in PARK_MANAGERS and walking_park(self.units[i])]
        self.park_geoms = [geoms[i] for i in parks]
        self.park_units = [self.units[i] for i in parks]
        self.park_tree = shapely.STRtree(self.park_geoms) if parks else None
        log(f"  {len(features)} PAD-US parcels")

    def park_clip(self, parts: list[np.ndarray]) -> tuple[list[np.ndarray], str | None]:
        """The trail cut to city, county, regional and state park land, and the park most of it is in."""
        if self.park_tree is None:
            return [], None
        import shapely
        idx = self.park_tree.query(shapely.MultiLineString(parts), predicate="intersects")
        return clip_to_parks(parts, [self.park_geoms[i] for i in idx], [self.park_units[i] for i in idx])

    def manager(self, parts: list[np.ndarray]) -> str:
        """Whoever manages most of the land along the trail, or UNKNOWN."""
        points = self.proj.points(parts, MATCH_SAMPLE_M)
        idx_pt, idx_geom = self.tree.query(points, predicate="intersects")
        counts, seen = Counter(), set()
        for pt, g in zip(idx_pt.tolist(), idx_geom.tolist()):
            m = self.managers[g]
            if m and m != "UNK" and pt not in seen:
                seen.add(pt)
                counts[PADUS_MANAGERS.get(m, "OTHER")] += 1
        if not counts or len(seen) / len(points) < LAND_MIN_FRACTION:
            return "UNKNOWN"
        return counts.most_common(1)[0][0]

    def unit(self, parts: list[np.ndarray]) -> tuple[str | None, float]:
        """The named public land most of the trail is on ("Keystone State Park") and the share of the trail
        on public land of any kind (not private or unknown)."""
        points = self.proj.points(parts, MATCH_SAMPLE_M)
        idx_pt, idx_geom = self.tree.query(points, predicate="intersects")
        names, public = Counter(), set()
        for pt, g in zip(idx_pt.tolist(), idx_geom.tolist()):
            m = self.managers[g]
            if not m or m in ("UNK", "PVT", "NGO"):
                continue
            public.add(pt)
            if self.units[g]:
                names[self.units[g]] += 1
        share = len(public) / len(points) if len(points) else 0.0
        return (names.most_common(1)[0][0] if names else None), share

    def private_share(self, parts: list[np.ndarray]) -> float:
        """The share of the trail on private land (PAD-US private or NGO parcels)."""
        points = self.proj.points(parts, MATCH_SAMPLE_M)
        idx_pt, idx_geom = self.tree.query(points, predicate="intersects")
        private = {pt for pt, g in zip(idx_pt.tolist(), idx_geom.tolist()) if self.managers[g] in ("PVT", "NGO")}
        return len(private) / len(points) if len(points) else 0.0

    def nearby_unit(self, parts: list[np.ndarray]) -> str | None:
        """The named public land closest to most of the trail, within NEARBY_UNIT_M."""
        points = self.proj.points(parts, MATCH_SAMPLE_M)
        idx_pt, idx_geom = self.tree.query(points, predicate="dwithin", distance=NEARBY_UNIT_M)
        names = Counter(self.units[g] for g in idx_geom.tolist()
                        if self.units[g] and self.managers[g] not in (None, "UNK", "PVT", "NGO"))
        return names.most_common(1)[0][0] if names else None


# --------------------------------------------------------------------------------------------------
# 4. Build a state's file

def build_state(code: str, name: str, polygon, store: Path, version: str, dem: Dem, out_dir: Path,
                observations: Path | None = None, names=None, snapshot: str | None = None, pois=None, wiki=None, transit_index=None) -> dict:
    import shapely
    from shapely.prepared import prep

    t0 = time.time()
    db = sqlite3.connect(store)
    w, s, e, n = polygon.bounds
    rows = db.execute("SELECT id, name, tags, parts, length FROM trails WHERE e >= ? AND w <= ? AND n >= ? AND s <= ?",
                      (w, e, s, n)).fetchall()
    inside = prep(polygon)
    trails = []
    for tid, tname, tags, parts, length in rows:
        parts = [np.asarray(p) for p in json.loads(parts)]
        if inside.intersects(shapely.MultiLineString(parts)):
            trails.append((tid, tname, json.loads(tags), parts, length))
    proj = Projected(code)
    # One trail mapped twice becomes one; pieces of one trail split by a gap are joined (Session 14B).
    import dedupe
    unnamed = [t for t in trails if t[0].startswith("u")]
    tracks = [t for t in trails if t[0].startswith("k")]
    trails = [t for t in trails if not t[0].startswith(("u", "k"))]
    found = len(trails)
    trails, aliases = dedupe.tidy(trails, proj)
    aliases_of = defaultdict(list)
    for old, new in aliases.items():
        aliases_of[new].append(old)
    log(f"{code}: {len(trails)} trails ({found - len(trails)} copies and pieces merged)")

    # Unnamed trails (Session 21B): kept when mostly on public land, named after it; or when tagged for
    # hiking and not mostly private, named after public land nearby (PAD-US misses some, such as the
    # Corps of Engineers land below Keystone Dam).
    land = LandManagers(code, proj)
    kept_unnamed = 0
    for tid, _, tags, parts, length in unnamed:
        unit, public = land.unit(parts)
        private = land.private_share(parts) if public < UNNAMED_PUBLIC_FRACTION else 0.0
        keep = keep_unnamed(tags, public, private)
        if keep is None:
            continue
        if keep == "on":
            unit = place_name(unit)
            label = f"{UNNAMED_PREFIX} · {unit}" if unit else UNNAMED_PREFIX
        else:
            near = place_name(land.nearby_unit(parts))
            label = f"{UNNAMED_PREFIX} near {near}" if near else UNNAMED_PREFIX
        trails.append((tid, label, {**tags, "unnamed": "yes"}, parts, length))
        kept_unnamed += 1
    log(f"  {kept_unnamed} of {len(unnamed)} unnamed trails kept (on public land)")

    # Unnamed tracks in city, county, regional and state parks: the part inside the park, if 1 km or more.
    kept_tracks = 0
    for tid, _, tags, parts, _ in tracks:
        pieces, unit = land.park_clip(parts)
        inside = sum(line_length(p) for p in pieces)
        if inside < MIN_UNNAMED_LENGTH_M:
            continue
        label = f"{UNNAMED_PREFIX} · {unit}"
        trails.append((tid, label, {**tags, "unnamed": "yes"}, pieces, inside))
        kept_tracks += 1
    log(f"  {kept_tracks} of {len(tracks)} unnamed park tracks kept")

    trailheads = np.asarray(db.execute("SELECT lon, lat FROM trailheads WHERE lon BETWEEN ? AND ? AND lat BETWEEN ? AND ?",
                                       (w - 0.1, e + 0.1, s - 0.1, n + 0.1)).fetchall() or np.empty((0, 2)))
    th_tree = shapely.STRtree(shapely.points(trailheads)) if len(trailheads) else None

    tiles = set()
    samples = {}
    for tid, _, _, parts, _ in trails:
        samples[tid] = [densify(p, SAMPLE_M) for p in parts]
        for sp in samples[tid]:
            tiles |= dem.tiles_for(sp)
    dem.fetch(tiles)

    agency = AgencyTrails(name, proj)
    names_checked = reviewed_names()
    names_changed = reviewed_names(renames=True)  # hikers' accepted name changes (Session 22C)
    log(f"  {sum(1 for t in trails if t[0] in names_checked)} unnamed trails named from official_names.csv")
    wild = None
    if observations is not None:
        import wildlife
        # Over the trails' own extent (not the state's), so a trail across a state line gets the same
        # species in both files.
        tb = np.array([[p[:, 0].min(), p[:, 1].min(), p[:, 0].max(), p[:, 1].max()] for t in trails for p in t[3]])             if trails else np.array([[w, s, e, n]])
        wild = wildlife.Wildlife(observations, (tb[:, 0].min() - 0.01, tb[:, 1].min() - 0.01,
                                                tb[:, 2].max() + 0.01, tb[:, 3].max() + 0.01), proj, names)
        log(f"  {wild.count:,} wildlife observations")
    updated = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    out_dir.mkdir(parents=True, exist_ok=True)
    path = out_dir / f"{code}.ndjson.gz"
    part = path.with_suffix(".part")
    stats = Counter()
    records = []
    wiki_refs = []
    for tid, tname, tags, parts, length in trails:
        main = parts[0]
        # Start: a trailhead near one end of the main line, else its lower end. Lines run from the start.
        ends = [main[0], main[-1]]
        elev_main = dem.sample(samples[tid][0])
        loop = haversine(main[0][0], main[0][1], main[-1][0], main[-1][1]) <= LOOP_CLOSE_M
        start_at_end = False
        if not loop:
            near = [_nearest_m(th_tree, trailheads, p) if th_tree is not None else math.inf for p in ends]
            if min(near) <= TRAILHEAD_NEAR_M and near[0] != near[1]:
                start_at_end = near[1] < near[0]
            elif not np.isnan(elev_main[[0, -1]]).any():
                start_at_end = elev_main[-1] < elev_main[0]
        if start_at_end:
            parts[0] = main = main[::-1]
            samples[tid][0] = samples[tid][0][::-1]
            elev_main = elev_main[::-1]
        up = down = 0.0
        for i, sp in enumerate(samples[tid]):
            u, d = climb(elev_main if i == 0 else dem.sample(sp))
            up, down = up + u, down + d

        fraction, agency_dogs = agency.match(parts)
        reviewed = names_checked.get(tid) if tags.get("unnamed") == "yes" else names_changed.get(tid)
        official = None
        if reviewed:
            tname = reviewed  # checked by hand (official_names.csv)
        else:
            official = agency.official_name(parts) if tags.get("unnamed") == "yes" and fraction > 0 else None
            if official:
                tname = official  # USGS National Digital Trails' name (public domain)
        manager = land.manager(parts)
        verified = fraction >= VERIFIED_FRACTION
        dog = tags.get("dog")
        dogs = False if dog == "no" else True if dog in ("yes", "leashed", "unleashed") else agency_dogs if verified else None

        simplified = [shapely.simplify(shapely.LineString(p), SIMPLIFY_M / 111_320.0) for p in parts]
        enc = " ".join(encode_polyline(np.asarray(g.coords)) for g in simplified if len(g.coords) >= 2)
        allc = np.concatenate(parts)
        rec = {
            "id": tid,
            "name": tname,
            "description": tags.get("description", ""),
            "length_m": round(length, 1),
            "ascent_m": round(up, 1),
            "descent_m": round(down, 1),
            "shape": "LOOP" if loop else "POINT_TO_POINT",
            "difficulty": difficulty(length, up, down, loop),
            "land_manager": manager,
            "verification": "VERIFIED" if verified else "UNVERIFIED",
            "start": [round(float(main[0][1]), 6), round(float(main[0][0]), 6)],
            "bounds": [round(float(allc[:, 1].min()), 6), round(float(allc[:, 0].min()), 6),
                       round(float(allc[:, 1].max()), 6), round(float(allc[:, 0].max()), 6)],
            "geometry": enc,
            "long_distance": length >= LONG_DISTANCE_M or tags.get("network") in ("nwn", "rwn") and tid.startswith("r"),
            "dogs": dogs,
            "permit": None,
            "updated": updated,
            "ref": tags.get("ref"),
            "agency_match": round(fraction, 2),
            "sources": ["osm"] + (["usgs-ndt"] if fraction > 0 else []),
        }
        if transit_index is not None:
            stop = transit_index.nearest(*rec["start"])
            if stop:
                rec["transit"] = stop
                stats["transit"] += 1
        if reviewed:
            rec["name_source"] = "reviewed"  # named, or renamed (hikers), from official_names.csv
        elif official:
            rec["name_source"] = "usgs-ndt"  # unnamed in OSM; named from the agency's trail data
        elif tags.get("unnamed") == "yes":
            rec["unnamed"] = True  # no name in OSM yet: "Suggest a name" (Session 22C)
        if aliases_of.get(tid):
            # IDs this trail replaced (copies and pieces), so saved trails and old links still find it.
            rec["aliases"] = sorted(aliases_of[tid])
        if wild is not None:
            near = wild.near(proj.geoms(shapely.MultiLineString(parts)))
            rec["species"] = near  # replaced by indices into the header's list below
            if near:
                rec["sources"].append("inaturalist-gbif")
                stats["wildlife"] += 1
        if wiki is not None and (tags.get("wikipedia") or tags.get("wikidata")):
            wiki_refs.append((rec, (tags.get("wikipedia"), tags.get("wikidata"))))
        records.append(rec)
        stats[rec["verification"]] += 1
        stats[rec["difficulty"]] += 1

    # Session D06: a trail that links a Wikipedia article gets its opening summary ({"title", "summary"}).
    if wiki_refs:
        import wikipedia
        for (rec, _), summary in zip(wiki_refs, wiki.summaries([r for _, r in wiki_refs])):
            if summary and wikipedia.matches(rec["name"], summary["title"]):
                rec["wikipedia"] = summary
                stats["wikipedia"] += 1
    records.sort(key=lambda r: r["id"])
    poi_records = []
    if pois is not None:
        ld = {r["id"]: r["long_distance"] for r in records}
        ends = np.array([p for t in trails for p in (t[3][0][0], t[3][0][-1])]) if trails else np.empty((0, 2))
        poi_records = pois.for_state(polygon, proj, dem, [t[3] for t in trails], [ld[t[0]] for t in trails], ends, code)
        stats.update(f"poi:{p['category']}" for p in poi_records)
    header = {
        "format": "ridgeline-trails", "format_version": FORMAT_VERSION, "region": code, "name": name,
        "version": version, "count": len(records), "poi_count": len(poi_records),
        "license": "ODbL-1.0", "license_url": "https://opendatacommons.org/licenses/odbl/1-0/",
        "attribution": "© OpenStreetMap contributors (ODbL); USGS National Digital Trails and PAD-US (public domain); elevation: USGS 3DEP via AWS Terrain Tiles",
    }
    if transit_index is not None:
        header["transit"] = True
        if stats["transit"]:
            header["attribution"] += "; transit: agency GTFS via FTA National Transit Database"
    if pois is not None and pois.gnis is not None:
        header["attribution"] += "; place names: USGS GNIS (public domain)"
    if pois is not None and pois.overture is not None:
        header["attribution"] += ("; shops and urgent care: Overture Maps Foundation (CDLA Permissive 2.0; "
                                  "Foursquare data Apache 2.0; AllThePlaces CC0 1.0)")
    if pois is not None and pois.alltheplaces is not None:
        header["attribution"] += "; shop hours and amenities: All the Places (CC0 1.0)"
    if wiki is not None:
        # The summaries' text stays CC BY-SA; the app credits each one with its article and the licence.
        header["attribution"] += "; summaries: Wikipedia (CC BY-SA 4.0), each with its article"
    if wild is not None:
        import wildlife
        # header "species": [[scientific name, English name or null, group], ...]; each trail's
        # "species": [[index into that list, observations, month bits (bit 0 = January)], ...].
        header["species"], per_trail = wildlife.species_table([r["species"] for r in records], names)
        for r, entries in zip(records, per_trail):
            r["species"] = entries
        header["wildlife_attribution"] = wildlife.credit(snapshot)
    with gzip.open(part, "wt", encoding="utf-8", compresslevel=9) as f:
        f.write(json.dumps(header, separators=(",", ":")) + "\n")
        for r in records:
            f.write(json.dumps(r, separators=(",", ":"), ensure_ascii=False) + "\n")
        # Then the POIs, one per line ({"poi": id, ...}).
        for r in poi_records:
            f.write(json.dumps(r, separators=(",", ":"), ensure_ascii=False) + "\n")
    part.replace(path)
    data = path.read_bytes()
    entry = {
        "code": code, "name": name, "version": version, "path": f"trails/{version}/{path.name}",
        "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(),
        "count": len(records), "poi_count": len(poi_records),
        "bounds": [round(s, 4), round(w, 4), round(n, 4), round(e, 4)],
    }
    log(f"{code}: wrote {path.name} ({len(data) / 1e6:.1f} MB, {len(records)} trails; "
        f"{stats['VERIFIED']} verified; easy {stats['EASY']}, moderate {stats['MODERATE']}, hard {stats['HARD']}, "
        f"strenuous {stats['STRENUOUS']}; wildlife on {stats['wildlife']}; {len(poi_records)} POIs: "
        + ", ".join(f"{k[4:].lower()} {v}" for k, v in sorted(stats.items()) if k.startswith("poi:")) + f") in {time.time() - t0:.0f} s")
    if transit_index is not None:
        transit_index.record(code, len(records), stats["transit"])
    return entry


def _nearest_m(tree, pts, p) -> float:
    import shapely
    i = tree.nearest(shapely.Point(p[0], p[1]))
    q = pts[i]
    return float(haversine(p[0], p[1], q[0], q[1]))


def write_manifest(version: str, entries: list[dict]):
    """work/trails/out/manifest.json: every region's latest file (regions keep their own versions)."""
    path = WORK / "out" / "manifest.json"
    old = json.loads(path.read_text()) if path.exists() else {}
    regions = {r["code"]: r for r in old.get("regions", [])}
    regions.update({e["code"]: e for e in entries})
    manifest = {
        "format": "ridgeline-trails", "format_version": FORMAT_VERSION, "version": version,
        "regions": sorted(regions.values(), key=lambda r: r["name"]),
        "license": "ODbL-1.0", "license_url": "https://opendatacommons.org/licenses/odbl/1-0/",
        "attribution": "© OpenStreetMap contributors (ODbL); USGS National Digital Trails (public domain)",
    }
    if "long_distance" in old:
        manifest["long_distance"] = old["long_distance"]  # longdistance.py's entry, until it runs again
    path.write_text(json.dumps(manifest, indent=1))
    log(f"Manifest: {len(manifest['regions'])} regions")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("states", nargs="*", help="Census codes, e.g. CO UT")
    parser.add_argument("--all", action="store_true", help="every state and DC")
    parser.add_argument("--pbf", default=str(HERE / "work" / "us-latest.osm.pbf"))
    parser.add_argument("--version", default=datetime.date.today().isoformat())
    parser.add_argument("--no-wildlife", action="store_true", help="leave out the species seen near each trail")
    parser.add_argument("--no-pois", action="store_true", help="leave out the hiker POIs (water, campsites, ...)")
    parser.add_argument("--gnis", action="store_true",
                        help="add USGS GNIS springs, waterfalls, passes and summits OSM lacks (Session D02)")
    parser.add_argument("--overture", action="store_true",
                        help="add Overture Maps groceries, outfitters, gas stations and urgent care OSM lacks (Session D04)")
    parser.add_argument("--alltheplaces", action="store_true",
                        help="add selected All the Places shop hours and missing shops (Session SP3)")
    parser.add_argument("--transit", action="store_true",
                        help="Match trail starts to NTD bus and rail stops nationwide")
    parser.add_argument("--wikipedia", action="store_true",
                        help="add Wikipedia's opening summary to places and trails that link an article (Session D06)")
    parser.add_argument("--snapshot", help="GBIF snapshot date for wildlife (default: the latest)")
    parser.add_argument("--usgs-only", action="store_true",
                        help="only trim the states' USGS trail layers (to fill the build cache), nothing else")
    args = parser.parse_args()
    codes = STATES if args.all else [c.upper() for c in args.states]
    if not codes:
        parser.error("name some states, or --all")
    unknown = [c for c in codes if c not in STATES]
    if unknown:
        parser.error(f"unknown state codes: {unknown}")
    if args.usgs_only:
        states = state_names()
        for c in codes:
            log(f"{c}: {usgs_trails(states[c][0])}")
        return

    store = extract(Path(args.pbf))
    transit_index = None
    if args.transit:
        import transit
        try:
            transit_index = transit.load()
        except (OSError, ValueError, KeyError) as e:
            log(f"NTD transit unavailable ({e}); building without it")
    wiki_source = None
    if args.wikipedia:
        import wikipedia
        wiki_source = wikipedia.Wikipedia()
    poi_source = None
    if not args.no_pois:
        import pois
        gnis_source = None
        if args.gnis:
            import gnis
            gnis_source = gnis.Gnis(codes)
        overture_source = None
        if args.overture:
            import overture
            try:
                overture_source = overture.Overture()
            except Exception as e:  # noqa: BLE001 - Overture's bucket being down mustn't stop the rebuild
                log(f"Overture places unavailable ({type(e).__name__}: {e}); building without them")
        atp_source = None
        if args.alltheplaces:
            import alltheplaces
            try:
                atp_source = alltheplaces.AllThePlaces()
            except (OSError, ValueError) as e:
                log(f"All the Places unavailable ({type(e).__name__}: {e}); using OSM/Overture only")
        poi_source = pois.Pois(pois.extract(Path(args.pbf)), gnis_source, overture_source, wiki_source, atp_source)
    states = state_names()
    dem = Dem()
    observations = names = snapshot = None
    if not args.no_wildlife:
        import wildlife
        snapshot = args.snapshot or wildlife.latest_snapshot()
        observations, names = wildlife.observations(snapshot), wildlife.Names()
    out_dir = WORK / "out" / args.version
    entries, failed = [], []
    for c in codes:
        try:
            entries.append(build_state(c, states[c][0], states[c][1], store, args.version, dem, out_dir,
                                       observations, names, snapshot, poi_source, wiki_source, transit_index))
        except Exception as e:  # noqa: BLE001 - one state's source being down shouldn't stop the rest
            log(f"{c}: FAILED ({type(e).__name__}: {e}); run again with just {c} later")
            failed.append(c)
    if transit_index is not None:
        transit_index.report(transit.WORK / "coverage.json")
    write_manifest(args.version, entries)
    if failed:
        log(f"Failed: {' '.join(failed)}")
        return 1


if __name__ == "__main__":
    sys.exit(main())
