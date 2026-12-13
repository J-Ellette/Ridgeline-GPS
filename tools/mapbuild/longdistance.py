"""Builds the long-distance routes file: the AT, PCT, CDT, John Muir Trail and Long Trail in order,
section by section, with an elevation profile for each section.

    python tools/mapbuild/longdistance.py                       # after trails.py (uses its OSM extract)
    python tools/mapbuild/publish.py trails --product trails    # uploads it with the trail files

Each route is made of OpenStreetMap route relations that are already trails in the state files (the
PCT's California Section A to Washington Section L, the AT state by state, the CDT by state), picked
by the rules in ROUTES. They're joined south to north from the route's southern terminus: each
section's line runs in the route's direction, and its climb and descent are measured that way.

For each section: its trail ID (so the app can open the section's own trail page), name, length,
ascent and descent (AWS Terrain Tiles at zoom 13, every 25 m, as trails.py), its line (3 m
simplified), and an elevation profile every PROFILE_SPACING_M, so the app can draw a 2,650-mile
profile with no elevation tiles. Gaps between sections (where OSM's relations don't meet) are
recorded rather than bridged.

Session 17C adds, as extra fields that older apps ignore (so the format stays 1):

- "miles": trail-mile anchors [[metres along our line, official mile], ...], with "approximate" and the
  miles' "credit". The PCT's come from the PCTA's centerline (landmarks/pct-miles.json, made by pct_miles.py,
  CC BY 4.0), the AT's from the NPS's half-mile points (landmarks/at-miles.json, made by at_miles.py) and
  the CDT's from the Forest Service's official centerline (landmarks/cdt-miles.json, made by cdt_miles.py),
  the JMT's from the Inyo National Forest's itinerary miles at its passes (landmarks/jmt-miles.json, by hand):
  each landmark mile is placed at its nearest point on our line. Routes with no landmark miles
  stretch our line evenly to the published length, are marked approximate, and the app hides them.
- "alternates": OSM's alternate routes for the route (the CDT's, tagged CDT-ALT or named "... Alternate"),
  each with its line and where its ends meet the main route.
- "towns": resupply towns (OSM place=town/village) within TOWN_RADIUS_M of the route that have a post office,
  grocery or convenience store within SERVICE_RADIUS_M, each at its nearest point along the route with its
  distance off trail and its nearest services (from pois.py's store); in a cluster closer than
  TOWN_SPACING_M along the trail, the one with the most services, then nearest the trail.

National Scenic Trails are checked against the USGS National Digital Trails segments that carry the
trail's designation (agency data, public domain): the share of the route within 25 m of one.

Writes work/trails/out/<version>/long-distance.ndjson.gz (a header line, then one route per line)
and adds a "long_distance" entry to work/trails/out/manifest.json.

Needs: pip install duckdb shapely pyproj numpy pillow
"""
import argparse
import datetime
import gzip
import hashlib
import json
import sqlite3
import sys
import time
from pathlib import Path

import numpy as np

import trails as T

ARGS = None

PROFILE_SPACING_M = 100.0
TOWN_RADIUS_M = 8_000.0    # about 5 miles off trail
TOWN_SPACING_M = 5_000.0   # towns closer than this along the trail: keep the best
RESUPPLY = {"POST_OFFICE", "GROCERY", "CONVENIENCE_STORE"}  # a town needs one of these
SERVICE_RADIUS_M = 3_000.0  # around the town centre
SERVICES = ("POST_OFFICE", "GROCERY", "CONVENIENCE_STORE", "LODGING", "BUS_STOP", "RESTAURANT")

# Published total lengths in miles (Wikipedia, Dec 2026: AT "2,197.4 mi in 2024", PCT 2,653 mi, CDT 3,028 mi
# as measured by the CDTC, JMT 211 mi, Long Trail 272 mi), used to stretch our line to official-looking miles.
OFFICIAL_MILES = {"at": 2197.4, "pct": 2653.0, "cdt": 3028.0, "jmt": 211.0, "lt": 272.0}

# Landmark miles to calibrate to, per route: (name, lon, lat, mile), typed in by hand (facts from a guidebook).
LANDMARK_MILES: dict[str, list[tuple[str, float, float, float]]] = {}
# Landmark files, per route: {"points": [[lon, lat, mile], ...], "credit": ...} (see pct_miles.py).
LANDMARK_FILES = {"pct": T.HERE / "landmarks" / "pct-miles.json", "at": T.HERE / "landmarks" / "at-miles.json",
                  "cdt": T.HERE / "landmarks" / "cdt-miles.json", "jmt": T.HERE / "landmarks" / "jmt-miles.json"}
LANDMARK_OFF_M = 300.0     # a landmark further than this from our line is where the routes differ: skipped
LANDMARK_STEP_M = 50.0     # our line is measured this finely to place landmarks
FILE_NAME = "long-distance.ndjson.gz"
FORMAT = "ridgeline-long-distance"
FORMAT_VERSION = 1


def _tags(t: dict, key: str) -> str:
    return str(t.get(key) or "")


# Each route: how to pick its relations from the OSM extract, what to call each section, its southern
# (or starting) terminus as lon/lat, the USGS designation to check it against, and the states it crosses.
ROUTES = [
    {
        "id": "at", "name": "Appalachian Trail", "official": "Appalachian National Scenic Trail",
        "pick": lambda tid, name, t: _tags(t, "ref") == "AT" and name == "Appalachian Trail" and _tags(t, "network") == "nwn",
        "section": lambda name, t: _tags(t, "description").replace("Appalachian Trail - ", "").replace("Appalachian Trail � ", "") or name,
        "start": (-84.1938, 34.6266),  # Springer Mountain, Georgia
        "nst": "Appalachian",
        "states": "GA NC TN VA WV MD PA NJ NY CT MA VT NH ME",
    },
    {
        "id": "pct", "name": "Pacific Crest Trail", "official": "Pacific Crest National Scenic Trail",
        "pick": lambda tid, name, t: _tags(t, "ref") == "PCT" and name.startswith("PCT - "),
        "section": lambda name, t: name.removeprefix("PCT - "),
        "start": (-116.4677, 32.5897),  # the Mexican border at Campo, California
        "nst": "Pacific Crest",
        "states": "CA OR WA",
    },
    {
        "id": "cdt", "name": "Continental Divide Trail", "official": "Continental Divide National Scenic Trail",
        "pick": lambda tid, name, t: _tags(t, "ref") == "CDT" and name.startswith("CDT - "),
        "section": lambda name, t: name.removeprefix("CDT - ").removesuffix(" Section"),
        "start": (-108.5300, 31.4986),  # Crazy Cook Monument, New Mexico
        "nst": "Continental Divide",
        "states": "NM CO WY ID MT",
        "alternate": lambda tid, name, t: (_tags(t, "ref") == "CDT-ALT" or ("CDT" in name and ("Alternate" in name or name.endswith(" Route"))))
        and "Old Route" not in name and "Misc" not in name,
    },
    {
        "id": "jmt", "name": "John Muir Trail", "official": None,
        "pick": lambda tid, name, t: _tags(t, "ref") == "JMT" and name == "John Muir Trail",
        "section": lambda name, t: name,
        "start": (-119.5585, 37.7317),  # Happy Isles, Yosemite Valley (most hike it southbound)
        "nst": None,
        "states": "CA",
    },
    {
        "id": "lt", "name": "Long Trail", "official": None,
        "pick": lambda tid, name, t: _tags(t, "ref") == "LT" and name == "Long Trail" and _tags(t, "network") == "rwn",
        "section": lambda name, t: name,
        "start": (-73.1530, 42.7454),  # the Massachusetts line, Vermont
        "nst": None,
        "states": "VT",
    },
]


def chain(sections: list[dict], start: tuple[float, float]) -> list[dict]:
    """Orders and orients the sections from [start]: each next one is the section with an end nearest
    the current end, turned to start there. Records the gap to the previous section in metres."""
    left = list(sections)
    at = start
    out = []
    while left:
        best = None
        for s in left:
            line = s["line"]
            for flip, end in ((False, line[0]), (True, line[-1])):
                d = T.haversine(at[0], at[1], end[0], end[1])
                if best is None or d < best[0]:
                    best = (d, s, flip)
        d, s, flip = best
        left.remove(s)
        if flip:
            s["line"] = s["line"][::-1]
        s["gap_before_m"] = 0.0 if not out else round(float(d), 1)
        s["start_offset_m"] = round(float(d), 1) if not out else None
        out.append(s)
        at = tuple(s["line"][-1])
    return out


class NationalScenicTrail:
    """USGS National Digital Trails segments designated as one National Scenic Trail, in CONUS Albers metres."""

    def __init__(self, designation: str, states: list[str], names: dict):
        import duckdb
        import shapely
        self.proj = T.Projected("CO")  # EPSG:5070, CONUS Albers
        con = duckdb.connect()
        con.execute("LOAD spatial")
        geoms = []
        for code in states:
            safe = names[code][0].replace(" ", "_")
            gpkg = T.WORK / "ntd" / f"TRAN_{safe}_State_GPKG.gpkg"
            if not gpkg.exists():
                T.AgencyTrails(names[code][0], self.proj)  # downloads it
            rows = con.execute(f"""
                SELECT ST_AsWKB(ST_Force2D(SHAPE)) FROM ST_Read('{gpkg.as_posix()}', layer='Trans_TrailSegment')
                WHERE nationaltraildesignation LIKE 'NST - {designation}%'""").fetchall()
            geoms += [shapely.from_wkb(bytes(r[0])) for r in rows]
        self.count = len(geoms)
        self.tree = shapely.STRtree(self.proj.geoms(np.array(geoms))) if geoms else None

    def fraction(self, lines: list[np.ndarray]) -> float:
        if self.tree is None:
            return 0.0
        points = self.proj.points(lines, 200.0)
        idx_pt, _ = self.tree.query(points, predicate="dwithin", distance=T.MATCH_TOLERANCE_M)
        return len(np.unique(idx_pt)) / len(points)


def build_route(spec: dict, db: sqlite3.Connection, dem: "T.Dem", names: dict) -> dict | None:
    import shapely
    picked = []
    for tid, name, tags, parts in db.execute("SELECT id, name, tags, parts FROM trails WHERE id LIKE 'r%'"):
        t = json.loads(tags)
        if spec["pick"](tid, name, t):
            main = np.asarray(json.loads(parts)[0])
            picked.append({"trail_id": tid, "name": spec["section"](name, t), "line": main})
    if not picked:
        T.log(f"{spec['id']}: no relations matched; skipped")
        return None
    sections = chain(picked, spec["start"])

    tiles = set()
    for s in sections:
        s["samples"] = T.densify(s["line"], T.SAMPLE_M)
        tiles |= dem.tiles_for(s["samples"])
    dem.fetch(tiles)

    out_sections = []
    for s in sections:
        line = s["line"]
        length = T.line_length(line)
        up, down = T.climb(dem.sample(s["samples"]))
        profile_pts = T.densify(line, PROFILE_SPACING_M)
        elev = dem.sample(profile_pts)
        # Fill holes (sea, missing tiles) from neighbours, so the profile has no gaps.
        if np.isnan(elev).all():
            elev = np.zeros(len(elev))
        elif np.isnan(elev).any():
            idx = np.arange(len(elev))
            ok = ~np.isnan(elev)
            elev = np.interp(idx, idx[ok], elev[ok])
        simplified = shapely.simplify(shapely.LineString(line), T.SIMPLIFY_M / 111_320.0)
        out_sections.append({
            "trail_id": s["trail_id"],
            "name": s["name"],
            "length_m": round(length, 1),
            "ascent_m": round(up, 1),
            "descent_m": round(down, 1),
            "gap_before_m": s["gap_before_m"],
            "geometry": T.encode_polyline(np.asarray(simplified.coords)),
            # Elevations in whole metres every profile_spacing_m along the line, from its start;
            # the last one is at the line's end.
            "profile": [int(round(v)) for v in elev],
        })
    lines = [s["line"] for s in sections]
    allc = np.concatenate(lines)
    agency = None
    if spec["nst"]:
        nst = NationalScenicTrail(spec["nst"], spec["states"].split(), names)
        agency = round(nst.fraction(lines), 3)
        T.log(f"{spec['id']}: {nst.count} USGS segments designated NST - {spec['nst']}; {agency:.0%} of the route on them")
    total = sum(s["length_m"] for s in out_sections)
    rec = {
        "id": spec["id"],
        "name": spec["name"],
        "official_name": spec["official"],
        "length_m": round(total, 1),
        "ascent_m": round(sum(s["ascent_m"] for s in out_sections), 1),
        "descent_m": round(sum(s["descent_m"] for s in out_sections), 1),
        "start": [round(float(sections[0]["line"][0][1]), 6), round(float(sections[0]["line"][0][0]), 6)],
        "bounds": [round(float(allc[:, 1].min()), 6), round(float(allc[:, 0].min()), 6),
                   round(float(allc[:, 1].max()), 6), round(float(allc[:, 0].max()), 6)],
        "profile_spacing_m": PROFILE_SPACING_M,
        "agency_match": agency,
        "sources": ["osm"] + (["usgs-ndt"] if agency else []),
        "sections": out_sections,
    }
    route_line, along = walk_line(lines)
    rec["miles"] = mile_anchors(spec, lines, total)
    rec["alternates"] = alternates(spec, db, route_line, along)
    rec["towns"] = towns(route_line, along)
    T.log(f"{spec['id']}: {len(rec['alternates'])} alternates, {len(rec['towns'])} resupply towns")
    gaps = [s["gap_before_m"] for s in out_sections if s["gap_before_m"] > 500]
    T.log(f"{spec['id']}: {len(out_sections)} sections, {total / 1609.344:,.0f} mi, "
          f"climbs {rec['ascent_m'] * 3.28084:,.0f} ft; start {sections[0]['start_offset_m']:,.0f} m from the terminus; "
          f"{len(gaps)} gaps over 500 m" + (f" (largest {max(gaps) / 1000:.1f} km)" if gaps else ""))
    return rec


def walk_line(lines: list[np.ndarray], step_m: float = 1_000.0) -> tuple[np.ndarray, np.ndarray]:
    """The route as points every [step_m] with their walking distance (gaps between sections not counted),
    as the app measures it (LongDistanceRoute.sectionStarts).

    Each point's distance is how far along the line it is, not the sum of straight hops between the points:
    those cut every bend, and on a winding trail came out about 8% short (found Dec 12 on the JMT)."""
    pts, along, offset = [], [], 0.0
    for line in lines:
        if len(line) < 2:
            continue
        seg = T.haversine(line[:-1, 0], line[:-1, 1], line[1:, 0], line[1:, 1])
        cum = np.concatenate([[0.0], np.cumsum(seg)])
        d = np.append(np.arange(0.0, cum[-1], step_m), cum[-1])
        pts.append(np.column_stack([np.interp(d, cum, line[:, 0]), np.interp(d, cum, line[:, 1])]))
        along.append(d + offset)
        offset += float(cum[-1])
    return np.concatenate(pts), np.concatenate(along)


def nearest_along(route: np.ndarray, along: np.ndarray, lon: float, lat: float) -> tuple[float, float]:
    """(metres along, metres off) for the route point nearest lon/lat."""
    d = T.haversine(route[:, 0], route[:, 1], lon, lat)
    i = int(np.argmin(d))
    return float(along[i]), float(d[i])


def landmarks(route_id: str) -> tuple[list[tuple[float, float, float]], str | None]:
    """A route's landmark miles as (lon, lat, mile), and the credit they need."""
    points = [(lon, lat, mile) for _, lon, lat, mile in LANDMARK_MILES.get(route_id, [])]
    credit = None
    path = LANDMARK_FILES.get(route_id)
    if path is not None and path.exists():
        doc = json.loads(path.read_text(encoding="utf-8"))
        points += [(float(lon), float(lat), float(mile)) for lon, lat, mile in doc["points"]]
        credit = doc.get("credit")
    return sorted(points, key=lambda p: p[2]), credit


def increasing(pairs: list[tuple[float, float]]) -> list[tuple[float, float]]:
    """The longest run of (metres, mile) pairs, in mile order, whose metres also only go up: drops landmarks
    that landed on the wrong part of our line (where it passes close to itself)."""
    import bisect
    tails: list[float] = []
    tail_idx: list[int] = []
    prev = [-1] * len(pairs)
    for i, (m, _) in enumerate(pairs):
        k = bisect.bisect_left(tails, m)
        if k == len(tails):
            tails.append(m)
            tail_idx.append(i)
        else:
            tails[k] = m
            tail_idx[k] = i
        prev[i] = tail_idx[k - 1] if k > 0 else -1
    out, i = [], tail_idx[-1] if tail_idx else -1
    while i >= 0:
        out.append(pairs[i])
        i = prev[i]
    return out[::-1]


def place(fine: np.ndarray, fine_along: np.ndarray, points: list[tuple[float, float, float]]) -> tuple[list[tuple[float, float]], int]:
    """Each landmark at its nearest point on our line, as (metres along, mile); and how many were too far off."""
    placed, far = [], 0
    for lon, lat, mile in points:
        at, off = nearest_along(fine, fine_along, lon, lat)
        if off <= LANDMARK_OFF_M:
            placed.append((at, mile))
        else:
            far += 1
    return placed, far


def mile_anchors(spec: dict, lines: list[np.ndarray], total_m: float) -> dict:
    official = OFFICIAL_MILES.get(spec["id"])
    points, credit = landmarks(spec["id"])
    anchors: list[list[float]] = []
    if points:
        fine, fine_along = walk_line(lines, LANDMARK_STEP_M)
        placed, far = place(fine, fine_along, points)
        kept = increasing(placed)
        T.log(f"{spec['id']}: {len(kept)} of {len(points)} landmark miles placed "
              f"({far} over {LANDMARK_OFF_M:.0f} m from our line, {len(placed) - len(kept)} out of order)")
        anchors = [[round(m, 1), round(mile, 2)] for m, mile in kept]
    calibrated = len(anchors) >= 2
    if not calibrated:
        # Stretch our line evenly to the published length.
        anchors = [[0.0, 0.0]] + ([[round(total_m, 1), official]] if official else [])
    return {"anchors": anchors, "approximate": not calibrated, "official_length_mi": official,
            **({"credit": credit} if calibrated and credit else {})}


def alternates(spec: dict, db: sqlite3.Connection, route: np.ndarray, along: np.ndarray) -> list[dict]:
    import shapely
    rule = spec.get("alternate")
    if rule is None:
        return []
    out = []
    for tid, name, tags, parts in db.execute("SELECT id, name, tags, parts FROM trails WHERE id LIKE 'r%'"):
        t = json.loads(tags)
        if not rule(tid, name, t) or spec["pick"](tid, name, t):
            continue
        line = np.asarray(json.loads(parts)[0])
        length = T.line_length(line)
        if length < 1_000:
            continue
        a0, off0 = nearest_along(route, along, line[0][0], line[0][1])
        a1, off1 = nearest_along(route, along, line[-1][0], line[-1][1])
        if min(off0, off1) > 5_000:
            continue  # not near this route at all
        if a0 > a1:
            line, a0, a1, off0, off1 = line[::-1], a1, a0, off1, off0
        simplified = shapely.simplify(shapely.LineString(line), T.SIMPLIFY_M / 111_320.0)
        out.append({
            "trail_id": tid, "name": name, "length_m": round(length, 1),
            "from_m": round(a0, 1), "to_m": round(a1, 1),
            "geometry": T.encode_polyline(np.asarray(simplified.coords)),
        })
    out.sort(key=lambda a: a["from_m"])
    return out


def towns(route: np.ndarray, along: np.ndarray) -> list[dict]:
    """Resupply towns near the route, from pois.py's store, with their nearest services."""
    import pois
    store = pois.store_path(Path(ARGS.pbf))
    if not store.exists():
        T.log("No POI store: run pois.py first; no towns")
        return []
    p = sqlite3.connect(store)
    pad = 0.2
    w, s = route[:, 0].min() - pad, route[:, 1].min() - pad
    e, n = route[:, 0].max() + pad, route[:, 1].max() + pad
    rows = p.execute("SELECT id, name, lon, lat FROM pois WHERE category = 'RESUPPLY_TOWN' AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
                     (s, n, w, e)).fetchall()
    out = []
    for pid, name, lon, lat in rows:
        at, off = nearest_along(route, along, lon, lat)
        if off > TOWN_RADIUS_M:
            continue
        dlat = SERVICE_RADIUS_M / 111_320.0
        dlon = dlat / max(0.2, np.cos(np.radians(lat)))
        near = p.execute(f"SELECT category, name, lon, lat FROM pois WHERE category IN ({','.join('?' * len(SERVICES))}) "
                         "AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
                         (*SERVICES, lat - dlat, lat + dlat, lon - dlon, lon + dlon)).fetchall()
        services = {}
        for cat, sname, slon, slat in near:
            d = float(T.haversine(lon, lat, slon, slat))
            if d <= SERVICE_RADIUS_M and (cat not in services or d < services[cat]["m"]):
                services[cat] = {"name": sname, "lat": round(slat, 6), "lon": round(slon, 6), "m": round(d)}
        if not RESUPPLY & services.keys():
            continue  # nowhere to buy food or collect a box
        out.append({"poi": pid, "name": name, "lat": round(lat, 6), "lon": round(lon, 6),
                    "along_m": round(at, 1), "off_m": round(off), "services": services})
    out.sort(key=lambda t: t["along_m"])
    # Where towns crowd together (the AT through the east), keep the best of each cluster: the most
    # services, then the nearest the trail.
    thinned = []
    for t in out:
        if thinned and t["along_m"] - thinned[-1]["along_m"] < TOWN_SPACING_M:
            prev = thinned[-1]
            if (len(t["services"]), -t["off_m"]) > (len(prev["services"]), -prev["off_m"]):
                thinned[-1] = t
            continue
        thinned.append(t)
    return thinned


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--pbf", default=str(T.HERE / "work" / "us-latest.osm.pbf"))
    parser.add_argument("--version", default=datetime.date.today().isoformat())
    parser.add_argument("routes", nargs="*", help="route IDs (default: all)")
    args = parser.parse_args()
    global ARGS
    ARGS = args

    t0 = time.time()
    store = T.extract(Path(args.pbf))
    db = sqlite3.connect(store)
    dem = T.Dem()
    names = T.state_names()
    specs = [r for r in ROUTES if not args.routes or r["id"] in args.routes]
    routes = [r for r in (build_route(spec, db, dem, names) for spec in specs) if r is not None]

    out_dir = T.WORK / "out" / args.version
    out_dir.mkdir(parents=True, exist_ok=True)
    path = out_dir / FILE_NAME
    part = path.with_suffix(".part")
    header = {
        "format": FORMAT, "format_version": FORMAT_VERSION, "version": args.version, "count": len(routes),
        "license": "ODbL-1.0", "license_url": "https://opendatacommons.org/licenses/odbl/1-0/",
        "attribution": "© OpenStreetMap contributors (ODbL); USGS National Digital Trails (public domain); elevation: USGS 3DEP via AWS Terrain Tiles",
    }
    with gzip.open(part, "wt", encoding="utf-8", compresslevel=9) as f:
        f.write(json.dumps(header, separators=(",", ":")) + "\n")
        for r in routes:
            f.write(json.dumps(r, separators=(",", ":"), ensure_ascii=False) + "\n")
    part.replace(path)
    data = path.read_bytes()

    manifest_path = T.WORK / "out" / "manifest.json"
    manifest = json.loads(manifest_path.read_text()) if manifest_path.exists() else {}
    manifest["long_distance"] = {
        "version": args.version, "path": f"trails/{args.version}/{FILE_NAME}",
        "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(), "count": len(routes),
        "routes": [{"id": r["id"], "name": r["name"], "length_m": r["length_m"]} for r in routes],
    }
    manifest_path.write_text(json.dumps(manifest, indent=1))
    T.log(f"Wrote {path.name} ({len(data) / 1e6:.1f} MB, {len(routes)} routes) in {time.time() - t0:.0f} s")


if __name__ == "__main__":
    sys.exit(main())
