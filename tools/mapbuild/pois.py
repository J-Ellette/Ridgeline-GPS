"""Points of interest for the trail files: water, campsites, shelters, lookouts, ranger stations,
trailheads, viewpoints, peaks, toilets and stream crossings, and (Session 17D) bus stops, convenience
stores, restaurants and cafés and parks near trails, from OpenStreetMap; with (Session D04) groceries,
outfitters and gas stations near trails, and urgent care anywhere, filled in from Overture Maps Places
(overture.py). Resupply towns, lodging and post offices are kept for the long-distance routes file
(longdistance.py), not the state files.

Used by trails.py: `extract(pbf)` reads the candidates out of the OSM file once (cached in
work/trails/pois-<pbf name>.sqlite), and `Pois.for_state(...)` picks the ones in a state that matter on
foot: most kinds only near a trail (water within 500 m, a toilet within 300 m, a town within 8 km of a
long-distance trail), peaks and fire lookouts anywhere. Each POI keeps a few OSM tags that the app's
detail sheet explains (seasonal, opening hours, fee, bear box, ...).
"""
import json
import re
import sqlite3
import time
from pathlib import Path

import numpy as np

import trails as T

# The tags a POI keeps for the app's detail sheet.
# Places whose Wikipedia article is worth a summary on their sheet (Session D06); not shops or services.
WIKI_CATEGORIES = {
    "PEAK", "MOUNTAIN_PASS", "WATERFALL", "FIRE_LOOKOUT", "VIEWPOINT", "RESUPPLY_TOWN", "PARK", "SHELTER",
    "SPRING", "RANGER_STATION", "BACKCOUNTRY_CAMPSITE", "WARMING_HUT", "YURT", "SNO_PARK",
}

DETAIL_TAGS = (
    "description", "opening_hours", "seasonal", "fee", "drinking_water", "intermittent", "backcountry",
    "reservation", "capacity", "bear_box", "food_storage", "shelter_type", "operator", "access",
    "toilets:disposal", "fireplace", "website", "wikipedia", "ele",
    # Help in an emergency (Session 23B): how to call, and whether a hospital takes emergencies.
    "phone", "contact:phone", "emergency:phone", "emergency",
    # USGS GNIS (Session D02): a place from GNIS ("data_source"), or an OSM point named from it ("name_source").
    "data_source", "name_source", "gnis_id",
    # Overture Maps Places (Session D04): its upstream sources, for the credit line.
    "overture_sources",
    # All the Places (Session SP3): hours and amenities on a matched OSM/Overture place.
    "hours_source", "hours_collected", "amenities_source", "showers", "shower", "laundry",
)

# How far from a trail each kind is kept, in metres (None: anywhere in the state).
NEAR_TRAIL_M = {
    "DRINKING_WATER": 500,
    "SPRING": 1000,
    "BACKCOUNTRY_CAMPSITE": 1000,
    "SHELTER": 1000,
    "FIRE_LOOKOUT": None,
    "RANGER_STATION": 2000,
    "TRAILHEAD_PARKING": 300,
    "VIEWPOINT": 500,
    "PEAK": None,
    "RESUPPLY_TOWN": 8000,  # of a long-distance trail
    "LODGING": 2000,
    "TOILET": 300,
    "STREAM_CROSSING": 30,
    # Everyday places for town walks and generated loops (Session 17D).
    "BUS_STOP": 400,
    "CONVENIENCE_STORE": 400,
    "RESTAURANT": 300,
    "PARK": 200,
    # Shops for a hike from town (Session D04), from OSM and Overture Maps Places.
    "GROCERY": 400,
    "OUTFITTER": 1000,
    "GAS_STATION": 400,
    # Winter places (Session 21C): few, and used from ski and snowshoe trails the state files don't hold.
    "WARMING_HUT": None,
    "YURT": None,
    "SNO_PARK": None,
    # Help in an emergency (Session 23B): wherever they are, so the nearest is always on the phone.
    "HOSPITAL": None,
    "URGENT_CARE": None,
    "RESCUE_BASE": None,
    # Landmarks (Session D02), from OSM and USGS GNIS: a waterfall or pass near a trail.
    "WATERFALL": 1000,
    "MOUNTAIN_PASS": 500,
}

# Long-distance resupply (Sessions 17C and 17D): towns, lodging, post offices and groceries belong to the
# long-distance routes file's resupply towns, not to ordinary trails in the state files.
NOT_IN_STATE_FILES = {"POST_OFFICE", "LODGING", "RESUPPLY_TOWN"}
# Car parks count as trailhead parking only this close to a trail's start or end.
PARKING_NEAR_END_M = 150

# Shelters that aren't for hikers.
NOT_HIKER_SHELTERS = {"public_transport", "picnic_shelter", "field_shelter", "parking", "changing_rooms"}


# Winter places have no OSM tag of their own beyond building=yurt: they're found by name (Session 21C).
SNO_PARK_NAME = re.compile(r"\bsno[- ]?park\b", re.I)
WARMING_HUT_NAME = re.compile(r"\bwarming (hut|house|shelter|cabin)\b", re.I)
YURT_NAME = re.compile(r"\byurts?\b", re.I)
NOT_WINTER_PLACES = {"restaurant", "cafe", "fast_food", "bar", "pub"}


def winter_category(t: dict) -> str | None:
    """WARMING_HUT, YURT or SNO_PARK, or None. Restaurants and shops named for a yurt or hut, trails and ski
    runs named for one, and private yurts (a building with no name or tourism tag: usually someone's home) aren't."""
    if t.get("amenity") in NOT_WINTER_PLACES or t.get("shop") or t.get("highway") or t.get("piste:type") \
            or t.get("access") in ("private", "no"):
        return None
    name = t.get("name", "")
    if SNO_PARK_NAME.search(name) and t.get("amenity") in (None, "parking"):
        return "SNO_PARK"
    if WARMING_HUT_NAME.search(name):
        return "WARMING_HUT"
    if YURT_NAME.search(name) or (t.get("building") in ("yurt", "ger") and (name or t.get("tourism"))):
        return "YURT"
    return None


OUTFITTER_NAME = re.compile(r"outfit|outdoor|mountain|camp|hik|backpack|trail|climb|\bREI\b|gear|alpine|adventure|backcountry|wilderness|expedition", re.I)
URGENT_CARE_NAME = re.compile(r"\b(urgent|immediate|walk[- ]in|express) ?care\b", re.I)
RESCUE_NAME = re.compile(r"\b(search (and|&) rescue|mountain rescue|SAR (team|base|unit))\b", re.I)


def emergency_category(t: dict) -> str | None:
    """HOSPITAL (one that takes emergencies, or doesn't say), URGENT_CARE or RESCUE_BASE (Session 23B), or None."""
    amenity, healthcare = t.get("amenity"), t.get("healthcare")
    if (amenity == "hospital" or healthcare == "hospital") and t.get("emergency") != "no":
        return "HOSPITAL"
    if (amenity in ("clinic", "doctors") or healthcare in ("clinic", "doctor")) and (
            t.get("urgent_care") == "yes" or "urgent" in t.get("healthcare:speciality", "")
            or URGENT_CARE_NAME.search(t.get("name", ""))):
        return "URGENT_CARE"
    if t.get("emergency") == "mountain_rescue" or (t.get("emergency") and RESCUE_NAME.search(t.get("name", ""))):
        return "RESCUE_BASE"
    return None


def category(t: dict) -> str | None:
    """The app's PoiCategory for a feature's OSM tags, or None. Car parks are "PARKING" until proven trailheads."""
    if help_ := emergency_category(t):
        return help_
    if winter := winter_category(t):
        return winter
    amenity, tourism, natural = t.get("amenity"), t.get("tourism"), t.get("natural")
    highway, man_made, place = t.get("highway"), t.get("man_made"), t.get("place")
    if amenity in ("drinking_water", "water_point") or (man_made == "water_tap" and t.get("drinking_water") != "no") \
            or (man_made == "water_well" and t.get("drinking_water") == "yes"):
        return "DRINKING_WATER"
    if natural == "spring":
        return "SPRING"
    if tourism == "camp_site":
        return "BACKCOUNTRY_CAMPSITE"
    if tourism in ("wilderness_hut", "alpine_hut") or (amenity == "shelter" and t.get("shelter_type") not in NOT_HIKER_SHELTERS):
        return "SHELTER"
    if (man_made == "tower" and t.get("tower:type") == "fire_lookout") or (man_made == "tower" and "lookout" in t.get("name", "").lower()):
        return "FIRE_LOOKOUT"
    if amenity == "ranger_station":
        return "RANGER_STATION"
    if highway == "trailhead":
        return "TRAILHEAD_PARKING"
    if amenity == "parking" and t.get("access") not in ("private", "no", "customers"):
        return "PARKING"
    if tourism == "viewpoint":
        return "VIEWPOINT"
    if natural in ("peak", "volcano") and t.get("name"):
        return "PEAK"
    if t.get("waterway") == "waterfall" or natural == "waterfall":
        return "WATERFALL"
    if (natural == "saddle" or t.get("mountain_pass") == "yes") and t.get("name"):
        return "MOUNTAIN_PASS"
    if place in ("town", "village") and t.get("name"):
        return "RESUPPLY_TOWN"
    if tourism in ("hotel", "motel", "hostel", "guest_house", "chalet"):
        return "LODGING"
    if amenity == "toilets" and t.get("access") not in ("private", "no", "customers"):
        return "TOILET"
    if t.get("ford") in ("yes", "stepping_stones") or highway == "ford":
        return "STREAM_CROSSING"
    # Town services (Session 17C) and everyday places for town walks (17D).
    shop, leisure = t.get("shop"), t.get("leisure")
    if amenity == "post_office":
        return "POST_OFFICE"
    if shop in ("supermarket", "grocery", "greengrocer"):
        return "GROCERY"
    if shop in ("convenience", "general"):
        return "CONVENIENCE_STORE"
    if amenity in ("restaurant", "cafe", "fast_food"):
        return "RESTAURANT"
    # Session D04: outfitters and gas stations, for resupply and "Around town".
    if shop in ("outdoor", "mountaineering") or (shop == "sports" and OUTFITTER_NAME.search(t.get("name", ""))):
        return "OUTFITTER"
    if amenity == "fuel" and t.get("access") not in ("private", "no", "customers"):
        return "GAS_STATION"
    if highway == "bus_stop" or amenity == "bus_station" or (t.get("public_transport") == "platform" and t.get("bus") == "yes"):
        return "BUS_STOP"
    if leisure == "park" and t.get("name"):
        return "PARK"
    return None


# Raised when the candidates change, so an older store is read again (v2: winter places, Session 21C;
# v4: hospitals, urgent care and rescue bases, Session 23B; v5: waterfalls and passes, Session D02;
# v6: outfitters and gas stations, Session D04).
STORE_VERSION = 6


def store_path(pbf: Path) -> Path:
    return T.WORK / f"pois-v{STORE_VERSION}-{pbf.name.removesuffix('.osm.pbf')}.sqlite"


def extract(pbf: Path) -> Path:
    """Reads POI candidates (nodes, and areas as their centre) into a small SQLite store."""
    import duckdb
    store = store_path(pbf)
    if store.exists() and store.stat().st_mtime > pbf.stat().st_mtime:
        T.log(f"Using {store.name}")
        return store
    t0 = time.time()
    tmp = T.WORK / "duckdb-tmp"
    tmp.mkdir(parents=True, exist_ok=True)
    con = duckdb.connect()
    con.execute(f"INSTALL spatial; LOAD spatial; SET memory_limit='6GB'; SET temp_directory='{tmp.as_posix()}'")
    src = f"ST_ReadOSM('{pbf.as_posix()}')"
    wanted = r"""(
        tags['amenity'] IN ('drinking_water', 'water_point', 'shelter', 'ranger_station', 'parking', 'toilets')
        OR tags['man_made'] IN ('water_tap', 'water_well', 'tower')
        OR tags['natural'] IN ('spring', 'peak', 'volcano', 'saddle', 'waterfall')
        OR tags['waterway'] = 'waterfall'
        OR tags['mountain_pass'] = 'yes'
        OR tags['tourism'] IN ('camp_site', 'wilderness_hut', 'alpine_hut', 'viewpoint', 'hotel', 'motel', 'hostel', 'guest_house', 'chalet')
        OR tags['highway'] IN ('trailhead', 'ford')
        OR tags['place'] IN ('town', 'village')
        OR tags['ford'] IN ('yes', 'stepping_stones')
        OR tags['amenity'] IN ('post_office', 'restaurant', 'cafe', 'fast_food', 'bus_station')
        OR tags['shop'] IN ('supermarket', 'grocery', 'greengrocer', 'convenience', 'general', 'outdoor', 'mountaineering', 'sports')
        OR tags['amenity'] = 'fuel'
        OR tags['highway'] = 'bus_stop'
        OR (tags['public_transport'] = 'platform' AND tags['bus'] = 'yes')
        OR tags['leisure'] = 'park'
        OR tags['building'] IN ('yurt', 'ger')
        OR tags['amenity'] IN ('hospital', 'clinic', 'doctors')
        OR tags['healthcare'] IN ('hospital', 'clinic', 'doctor')
        OR tags['emergency'] = 'mountain_rescue'
        OR (tags['emergency'] IS NOT NULL AND regexp_matches(coalesce(tags['name'], ''), '(?i)search (and|&) rescue|mountain rescue'))
        OR regexp_matches(coalesce(tags['name'], ''), '(?i)\b(sno[- ]?park|warming (hut|house|shelter|cabin)|yurts?)\b'))"""
    T.log(f"Reading POIs from {pbf.name}")
    con.execute(f"CREATE TABLE pn AS SELECT id, tags, lon, lat FROM {src} WHERE kind = 'node' AND {wanted}")
    con.execute(f"CREATE TABLE pw AS SELECT id, tags, refs FROM {src} WHERE kind = 'way' AND {wanted}")
    con.execute("CREATE TABLE pwn AS SELECT id AS way, unnest(refs) AS node FROM pw")
    con.execute(f"CREATE TABLE wn AS SELECT id, lon, lat FROM {src} WHERE kind = 'node' AND id IN (SELECT node FROM pwn)")
    T.log(f"  {con.execute('SELECT count(*) FROM pn').fetchone()[0]} nodes, {con.execute('SELECT count(*) FROM pw').fetchone()[0]} areas "
          f"({time.time() - t0:.0f} s)")

    part = store.with_suffix(".part")
    part.unlink(missing_ok=True)
    db = sqlite3.connect(part)
    db.execute("CREATE TABLE pois (id TEXT PRIMARY KEY, category TEXT, name TEXT, lon REAL, lat REAL, tags TEXT)")
    db.execute("CREATE INDEX pois_ll ON pois (lat, lon)")

    def add(rows, prefix):
        out = []
        for oid, tags, lon, lat in rows:
            t = dict(tags or {})
            cat = category(t)
            if cat is None or lon is None or lat is None:
                continue
            out.append((f"{prefix}{oid}", cat, t.get("name", ""), float(lon), float(lat), json.dumps(t, ensure_ascii=False)))
        db.executemany("INSERT OR REPLACE INTO pois VALUES (?, ?, ?, ?, ?, ?)", out)
        return len(out)

    n = add(con.execute("SELECT id, tags, lon, lat FROM pn").fetchall(), "n")
    w = add(con.execute("""
        SELECT pw.id, pw.tags, avg(wn.lon), avg(wn.lat) FROM pw JOIN pwn ON pwn.way = pw.id JOIN wn ON wn.id = pwn.node
        GROUP BY pw.id, pw.tags""").fetchall(), "w")
    db.commit()
    db.close()
    part.replace(store)
    T.log(f"  {n + w} POI candidates ({n} points, {w} areas) in {time.time() - t0:.0f} s")
    return store


class Pois:
    """The POI store, queried a state at a time."""

    def __init__(self, store: Path, gnis=None, overture=None, wiki=None, alltheplaces=None):
        self.db = sqlite3.connect(store)
        # Wikipedia summaries (wikipedia.Wikipedia, Session D06), or None for none.
        self.wiki = wiki
        # USGS GNIS place names (gnis.Gnis), or None for OSM alone.
        self.gnis = gnis
        # Overture Maps Places (overture.Overture), or None for OSM alone.
        self.overture = overture
        self.alltheplaces = alltheplaces
        # Wikidata elevation and prominence by Q-id, from peaks_wikidata.py; absent means OSM alone.
        path = T.WORK / "wikidata-peaks.json"
        self.wikidata = json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}

    def for_state(self, polygon, proj, dem: "T.Dem", trail_parts: list[list[np.ndarray]], long_distance: list[bool],
                  trail_ends: np.ndarray, code: str | None = None) -> list[dict]:
        """The state's POIs that matter on foot, as trail-file records."""
        import shapely
        from shapely.prepared import prep
        w, s, e, n = polygon.bounds
        rows = self.db.execute("SELECT id, category, name, lon, lat, tags FROM pois WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
                               (s, n, w, e)).fetchall()
        inside = prep(polygon)
        pts = shapely.points(np.array([[r[3], r[4]] for r in rows]).reshape(-1, 2))
        keep_in_state = [inside.contains(p) for p in pts]
        rows = [r for r, k in zip(rows, keep_in_state) if k]
        rows, alt_names = self.with_gnis(rows, inside, code)
        rows = self.with_overture(rows, inside, polygon.bounds, code)
        rows = self.with_alltheplaces(rows, inside, polygon.bounds)
        if not rows:
            return []

        lines = [shapely.LineString(p) for parts in trail_parts for p in parts if len(p) >= 2]
        long_lines = [shapely.LineString(p) for parts, ld in zip(trail_parts, long_distance) if ld for p in parts if len(p) >= 2]
        trails_tree = shapely.STRtree(proj.geoms(np.array(lines))) if lines else None
        long_tree = shapely.STRtree(proj.geoms(np.array(long_lines))) if long_lines else None
        ends_tree = shapely.STRtree(proj.geoms(shapely.points(trail_ends))) if len(trail_ends) else None
        xy = proj.geoms(shapely.points(np.array([[r[3], r[4]] for r in rows])))

        def near(tree, i, dist):
            return tree is not None and len(tree.query(xy[i], predicate="dwithin", distance=dist)) > 0

        kept = []
        for i, (pid, cat, name, lon, lat, tags) in enumerate(rows):
            if cat in NOT_IN_STATE_FILES:
                continue
            if cat == "PARKING":
                if not near(ends_tree, i, PARKING_NEAR_END_M):
                    continue
                cat = "TRAILHEAD_PARKING"
            limit = NEAR_TRAIL_M[cat]
            if limit is not None:
                tree = long_tree if cat == "RESUPPLY_TOWN" else trails_tree
                if not near(tree, i, limit):
                    continue
            kept.append((pid, cat, name, lon, lat, json.loads(tags)))
        kept = drop_twins(kept, proj)

        # Elevation: OSM's ele tag where there is one, else the elevation tiles (zoom 13, as for trails).
        wd = [self.wikidata.get(k[5].get("wikidata", "")) if k[1] == "PEAK" else None for k in kept]
        tagged = [_metres(k[5].get("ele")) for k in kept]
        # A peak with no OSM ele takes Wikidata's (CC0) before the elevation tiles are sampled.
        tagged = [v if v is not None else (w or {}).get("ele") for v, w in zip(tagged, wd)]
        need = [i for i, v in enumerate(tagged) if v is None]
        sampled = {}
        if need:
            coords = np.array([[kept[i][3], kept[i][4]] for i in need])
            dem.fetch(dem.tiles_for(coords))
            sampled = dict(zip(need, dem.sample(coords).tolist()))
        out = []
        for i, (pid, cat, name, lon, lat, t) in enumerate(kept):
            ele = tagged[i] if tagged[i] is not None else sampled.get(i)
            details = {k: t[k] for k in DETAIL_TAGS if k in t and k != "ele"}
            if wd[i] and wd[i].get("prominence") is not None:
                details["prominence_m"] = str(round(wd[i]["prominence"]))
            rec = {
                "poi": pid,
                "category": cat,
                "name": name,
                "lat": round(lat, 6),
                "lon": round(lon, 6),
                "ele_m": None if ele is None or np.isnan(ele) else round(float(ele), 1),
                "details": details,
            }
            if alt_names.get(pid):
                rec["alt_names"] = alt_names[pid]
            out.append(rec)
        self.with_wikipedia(out, [k[5] for k in kept])
        out.sort(key=lambda r: r["poi"])
        return out

    def with_wikipedia(self, records: list[dict], tags: list[dict]):
        """Adds the English article's title ("wikipedia": "en:...") and its opening summary ("wikipedia_summary")
        to the places worth reading about that link one (Session D06)."""
        if self.wiki is None:
            return
        import wikipedia as W
        picked = [(r, W.ref(t)) for r, t in zip(records, tags) if r["category"] in WIKI_CATEGORIES]
        picked = [(r, ref) for r, ref in picked if ref]
        for (r, _), s in zip(picked, self.wiki.summaries([ref for _, ref in picked])):
            if s and W.matches(r["name"], s["title"]):
                r["details"]["wikipedia"] = "en:" + s["title"]
                r["details"]["wikipedia_summary"] = s["summary"]


    def with_gnis(self, rows: list[tuple], inside, code: str | None) -> tuple[list[tuple], dict[str, list[str]]]:
        """[rows] with the state's GNIS places (gnis.py): those OSM lacks added, unnamed OSM springs and waterfalls
        named, and GNIS's other names for each, by POI id. Unchanged without GNIS."""
        if self.gnis is None or code is None:
            return rows, {}
        import gnis as G
        import shapely
        features = [g for g in self.gnis.for_state(code) if inside.contains(shapely.Point(g["lon"], g["lat"]))]
        result = G.compare(features, rows)
        alt: dict[str, list[str]] = {}
        renamed: dict[str, dict] = {}
        for g, r in result["matched"]:
            others = [n for n in (g["name"], *g["alt_names"]) if not G.same_name(n, r[2])]
            if others:
                alt[r[0]] = others
        for g, r in result["named"]:
            renamed[r[0]] = g
            if g["alt_names"]:
                alt[r[0]] = g["alt_names"]
        out = []
        for r in rows:
            g = renamed.get(r[0])
            if g:
                tags = json.loads(r[5])
                tags.update({"name_source": "USGS GNIS", "gnis_id": g["id"][1:]})
                r = (r[0], r[1], g["name"], r[3], r[4], json.dumps(tags, ensure_ascii=False))
            out.append(r)
        for g in result["added"]:
            out.append((g["id"], g["category"], g["name"], g["lon"], g["lat"],
                        json.dumps({"data_source": "USGS GNIS", "gnis_id": g["id"][1:]})))
            if g["alt_names"]:
                alt[g["id"]] = g["alt_names"]
        G.write_review(G.WORK / f"review-{code}.csv", result["review"])
        T.log(f"  GNIS: {len(features)} places; {len(result['matched'])} in OSM, {len(result['named'])} naming OSM points, "
              f"{len(result['review'])} for review, {len(result['added'])} added before the near-trail rule")
        return out, alt


    def with_overture(self, rows: list[tuple], inside, bounds, code: str | None) -> list[tuple]:
        """[rows] with the Overture places in the state that OSM lacks (overture.py). Unchanged without Overture."""
        if self.overture is None:
            return rows
        import overture as O
        import shapely
        w, s, e, n = bounds
        places = [p for p in self.overture.places(w, s, e, n) if inside.contains(shapely.Point(p["lon"], p["lat"]))]
        result = O.compare(places, [(r[1], r[2], r[3], r[4]) for r in rows])
        added = [(p["id"], p["category"], p["name"], p["lon"], p["lat"], json.dumps(p["tags"], ensure_ascii=False))
                 for p in result["added"]]
        T.log(f"  Overture {self.overture.release}: {len(places)} places; {len(result['in_osm'])} in OSM, "
              f"{len(result['repeated'])} repeated, {len(added)} added before the near-trail rule")
        return rows + added

    def with_alltheplaces(self, rows: list[tuple], inside, bounds) -> list[tuple]:
        if self.alltheplaces is None:
            return rows
        import alltheplaces as A
        import shapely
        w, s, e, n = bounds
        places = [p for p in self.alltheplaces.near(w, s, e, n) if inside.contains(shapely.Point(p["lon"], p["lat"]))]
        existing = [A.row(*r) for r in rows]
        merged, added, matched = A.merge(existing, places)
        T.log(f"  All the Places: {len(matched)} matched, {len(added)} absent before the near-trail rule")
        return [(p["id"], p["category"], p["name"], p["lon"], p["lat"], json.dumps(p["tags"], ensure_ascii=False))
                for p in merged + added]


# A winter place mapped twice (a point and its building) within this distance, under one name, is kept once.
TWIN_M = 200
WINTER = {"WARMING_HUT", "YURT", "SNO_PARK"}


def drop_twins(kept: list[tuple], proj) -> list[tuple]:
    """[kept] without a second copy of a winter place: same category and name within TWIN_M (the point wins)."""
    import shapely
    out, seen = [], {}
    # Points ("n...") first, so a hut's point is kept over its building.
    for k in sorted(kept, key=lambda k: (k[0][0] != "n", k[0])):
        pid, cat, name, lon, lat, _ = k
        if cat in WINTER and name:
            here = proj.geoms(shapely.points(np.array([[lon, lat]])))[0]
            twins = seen.setdefault((cat, name.lower()), [])
            if any(shapely.distance(here, o) <= TWIN_M for o in twins):
                continue
            twins.append(here)
        out.append(k)
    return out


def _metres(value) -> float | None:
    """OSM's ele tag in metres (it's metres unless it says ft)."""
    if value is None:
        return None
    v = str(value).strip().lower().replace(",", "")
    try:
        if v.endswith("ft") or v.endswith("'"):
            return float(v.rstrip("ft'").strip()) * 0.3048
        return float(v.removesuffix("m").strip())
    except ValueError:
        return None
