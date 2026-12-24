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
  TOWN_SPACING_M along the trail, the one with the most services, then nearest the trail. With --overture
  (Session D04), groceries, convenience stores, outfitters, gas stations and post offices OSM lacks are
  filled in from Overture Maps Places (overture.py), each marked "src": "overture": only a kind OSM has none of
  within SERVICE_RADIUS_M, since Overture's nearest of a kind is sometimes a specialty shop.

Session L1 (Dec 13) adds 49 more US long trails (MORE_ROUTES), from the Arizona Trail to the Wonderland Trail.
Their relations are messier (spurs to shelters, side trails, overlapping segment and whole-trail relations,
pieces that don't quite meet), so each is found as the shortest way along its relations between its two ends
(main_line): spurs and doubled stretches drop out, gaps of more than JOIN_M stay gaps between sections, and
sections are cut where the relation changes (a segment relation names its stretch). Loops go round from their
extreme point; the Buckeye Trail, a loop with a branch, keeps every section. The Western Rim Trail, which OSM
has only in pieces, is a line made from waypoints by BRouter (waypoint_routes.py, routes/western-rim.json).
Their miles are approximate (no official mile source yet), so the app hides them, as for routes without one.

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
import re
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
SERVICES = ("POST_OFFICE", "GROCERY", "CONVENIENCE_STORE", "OUTFITTER", "GAS_STATION", "LODGING", "BUS_STOP", "RESTAURANT")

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


def ids(*numbers: int):
    """Picks these OSM route relations."""
    want = {f"r{n}" for n in numbers}
    return lambda tid, name, t: tid in want


def named(pattern: str, exclude: str | None = None, also: tuple[int, ...] = (), without: tuple[int, ...] = ()):
    """Picks route relations whose name matches [pattern] (and not [exclude]), plus the relations [also]."""
    rx, ex = re.compile(pattern), re.compile(exclude) if exclude else None
    add, drop = {f"r{n}" for n in also}, {f"r{n}" for n in without}
    return lambda tid, name, t: tid in add or (tid not in drop and bool(rx.search(name)) and not (ex and ex.search(name)))


def renamed(pattern: str, template: str, otherwise: str):
    """Section names from relation names: [template] filled from [pattern]'s groups, or [otherwise] where it doesn't match."""
    rx = re.compile(pattern)
    return lambda name, t: (lambda m: m.expand(template).strip() if m else otherwise)(rx.search(name))


STATE_NAMES = {"MI": "Michigan", "OH": "Ohio", "MN": "Minnesota", "NY": "New York", "ND": "North Dakota",
               "PA": "Pennsylvania", "WI": "Wisconsin", "VT": "Vermont"}

# Session L1 (Dec 13): more US long trails. Each is found as the shortest way along its OSM relations between its
# two ends (see main_line), so spurs, side trails, overlaps and doubled alternates drop out and gaps stay gaps.
# "from" is the end it starts at, as most walk it: the more southern (S), northern (N), western (W) or eastern (E).
# Loops ("loop") start at that extreme and go round. States are only for the USGS check of National Scenic Trails.


def _more(id: str, name: str, pick, start_from: str = "S", official: str | None = None, section=None,
          nst: str | None = None, states: str = "", alternate=None, loop: bool = False, ends=None, whole: bool = False) -> dict:
    return {"id": id, "name": name, "official": official, "pick": pick, "section": section or (lambda n, t: name),
            "from": start_from, "nst": nst, "states": states, "graph": not whole, "loop": loop, "ends": ends,
            **({"start": None, "whole": True} if whole else {}),
            **({"alternate": alternate} if alternate else {})}


MORE_ROUTES = [
    _more("arizona", "Arizona Trail", ids(2804113), "S", "Arizona National Scenic Trail", nst="Arizona", states="AZ",
          alternate=named(r"^Arizona Trail .*Bypass")),
    _more("backbone", "Backbone Trail", ids(2748910), "E"),
    _more("baker", "Baker Trail", ids(9078832), "S"),
    _more("bartram", "Bartram Trail", ids(9955138), "S"),
    _more("batona", "Batona Trail", ids(4129027), "N"),
    # Plum Island to Duxbury Bay (its farthest-apart ends are the north end and a branch's end).
    _more("bay-circuit", "Bay Circuit Trail", ids(363668), "N", ends=((-70.809, 42.799), (-70.718, 42.003))),
    _more("benton-mackaye", "Benton MacKaye Trail", ids(1675439), "S"),
    _more("bigfoot", "Bigfoot Trail", ids(18971291), "S"),
    _more("big-seki", "Big SEKI Loop", ids(11628437), "N", loop=True),
    _more("border-route", "Border Route Trail", ids(5996078), "E"),
    _more("boundary-msh", "Boundary Trail (Mount St. Helens)", ids(5628775), "W"),
    # A loop with a branch: every section is the trail, so all are kept, in order from Headlands Beach.
    _more("buckeye", "Buckeye Trail", named(r"^Buckeye Trail \("), "N",
          section=renamed(r"^Buckeye Trail \((.*)\)", r"\1", "Buckeye Trail"), whole=True),
    _more("cohos", "Cohos Trail", ids(14765821), "S"),
    _more("colorado-trail", "Colorado Trail", named(r"^Colorado Trail Seg\. \d+", also=(19469030, 19469031)), "N",
          section=renamed(r"^Colorado Trail Seg\. (\d+) (.*)", r"Segment \1: \2", "Colorado Trail")),
    _more("finger-lakes", "Finger Lakes Trail", named(r"^Finger Lakes Trail \(.* Region\)$"), "W",
          section=renamed(r"^Finger Lakes Trail \((.*)\)", r"\1", "Finger Lakes Trail"),
          alternate=named(r"^Finger Lakes Trail .*Bypass")),
    _more("florida", "Florida Trail", named(r"^Florida National Scenic Trail - (Southern|Central|Northern|Panhandle) Region$"), "S",
          "Florida National Scenic Trail", section=renamed(r" - (.*)$", r"\1", "Florida Trail"), nst="Florida", states="FL",
          alternate=named(r"^Florida Trail High Water")),
    _more("foothills", "Foothills Trail", ids(4572989), "W"),
    _more("knobstone", "Knobstone Trail", ids(4644135), "S"),
    _more("laurel-highlands", "Laurel Highlands Hiking Trail", ids(7192246), "S"),
    _more("lone-star", "Lone Star Hiking Trail", ids(7014936), "W"),
    _more("long-path", "Long Path", named(r"^Long Path - Section \d+$", also=(919642,)), "S",
          section=renamed(r"^Long Path - (Section \d+)$", r"\1", "Long Path")),
    _more("loyalsock", "Loyalsock Trail", ids(19820621), "W"),
    _more("maah-daah-hey", "Maah Daah Hey Trail", ids(11562289), "S"),
    _more("midstate-ma", "Midstate Trail (Massachusetts)", ids(5503042), "S"),
    _more("mid-state-pa", "Mid State Trail (Pennsylvania)", ids(1022044), "S"),
    _more("monadnock-sunapee", "Monadnock-Sunapee Greenway", ids(3888871), "S"),
    _more("mountains-to-sea", "Mountains-to-Sea Trail", named(r"^Mountains-to-Sea Trail: Segment \d+A?$"), "W",
          section=renamed(r": (Segment .*)$", r"\1", "Mountains-to-Sea Trail"),
          alternate=named(r"^Mountains-to-Sea Trail(: Hunting Season Detour| Alternate)")),
    _more("new-england", "New England Trail", ids(3672563), "S", "New England National Scenic Trail", nst="New England", states="CT MA"),
    _more("north-country", "North Country Trail", named(r"^North Country National Scenic Trail \([A-Z]{2}\)$"), "E",
          "North Country National Scenic Trail", nst="North Country", states="VT NY PA OH MI WI MN ND",
          section=lambda n, t: STATE_NAMES.get(n[-3:-1], n)),
    _more("northville-placid", "Northville-Placid Trail", ids(4286650), "S"),
    _more("oregon-coast", "Oregon Coast Trail", ids(8310290), "N"),
    _more("ouachita", "Ouachita Trail", ids(3838499), "W"),
    _more("ozark-highlands", "Ozark Highlands Trail", ids(10868744), "W"),
    _more("ozark", "Ozark Trail", ids(16710911, 21428987), "N"),
    _more("pacific-northwest", "Pacific Northwest Trail", named(r"^Pacific Northwest Trail 0\d "), "E",
          "Pacific Northwest National Scenic Trail", nst="Pacific Northwest", states="MT ID WA",
          section=renamed(r"^Pacific Northwest Trail 0\d (.*)$", r"\1", "Pacific Northwest Trail")),
    _more("palmetto", "Palmetto Trail", named(r"^Palmetto Trail|Passage [Oo]f [Tt]he Palmetto Trail$", exclude=r"Connector|to Gate", without=(13490565,)), "E",
          section=renamed(r"^(?:Palmetto Trail: )?(.*?)(?: [Oo]f [Tt]he Palmetto Trail)?$", r"\1", "Palmetto Trail")),
    _more("pinhoti", "Pinhoti Trail", ids(1642836), "S"),
    _more("centennial-sd", "Centennial Trail (South Dakota)", ids(7330792), "S"),
    _more("superior-hiking", "Superior Hiking Trail", ids(1612587), "S"),
    _more("susquehannock", "Susquehannock Trail", ids(13079897), "N", loop=True),
    _more("tahoe-rim", "Tahoe Rim Trail", ids(3094865), "N", loop=True),
    _more("theodore-solomons", "Theodore Solomons Trail", ids(5549623), "N"),
    _more("uinta-highline", "Uinta Highline Trail", ids(13716825), "W"),
    _more("wonderland", "Wonderland Trail", ids(4111743), "W", loop=True),
    # Group B: mostly mapped; their gaps are shown as gaps.
    _more("grand-enchantment", "Grand Enchantment Trail", named(r"^Grand Enchantment Trail Segment \d+:", also=(4485206,)), "W",
          section=renamed(r"^Grand Enchantment Trail (Segment \d+): (.*)$", r"\1: \2", "Grand Enchantment Trail"),
          alternate=named(r"^Grand Enchantment Trail (Alternative|Segment \d+ Alternative)")),
    _more("sky-islands", "Sky Islands Traverse", ids(3296063), "N", loop=True),
    _more("sheltowee", "Sheltowee Trace", named(r"^Sheltowee Trace NRT Section \d+"), "N",
          section=renamed(r"^Sheltowee Trace NRT (Section \d+)(?: \"(.*)\")?$", r"\1 \2", "Sheltowee Trace")),
    _more("tuscarora", "Tuscarora Trail", ids(10449263), "S"),
    # Built from waypoints (waypoint_routes.py): its line is kept in routes/western-rim.json.
    {"id": "western-rim", "name": "Western Rim Trail", "official": "Western Rim National Recreation Trail",
     "file": T.HERE / "routes" / "western-rim.json", "from": "N", "whole": True, "start": None, "nst": None, "states": ""},
]

SMALL_GAP_M = 50.0    # finding a main line, gaps this small (pieces that don't quite meet) count as trail,
SHORT_GAP_M = 1_000.0  # a metre across a gap up to this counts as SHORT_GAP_COST metres of trail,
SHORT_GAP_COST = 3.0
GAP_COST = 100.0      # and across a longer gap as GAP_COST: a gap is crossed only where no trail goes round
JOIN_M = 200.0        # gaps up to this are joined into the line; longer ones start a new section
SNAP_M = 150.0        # a piece's end this close to another piece's line connects to it there
MIN_RUN_M = 3_000.0   # a stretch along one relation shorter than this is named as the stretch before it


def _graph(picked: list[dict]):
    """The picked relations' lines as a graph: vertices shared by position, each edge with its length and the
    relation it's from (the shortest relation that has it, so a segment names its stretch, not the whole trail)."""
    index: dict[tuple[float, float], int] = {}
    coords: list[tuple[float, float]] = []
    adj: dict[int, dict[int, tuple[float, int | None]]] = {}
    ends: list[int] = []
    order = sorted(range(len(picked)), key=lambda i: -sum(T.line_length(p) for p in picked[i]["parts"]))
    for label in order:
        for part in picked[label]["parts"]:
            if len(part) < 2:
                continue
            nodes = []
            for lon, lat in part[:, :2]:
                key = (round(float(lon), 6), round(float(lat), 6))
                i = index.get(key)
                if i is None:
                    i = index[key] = len(coords)
                    coords.append(key)
                nodes.append(i)
            seg = T.haversine(part[:-1, 0], part[:-1, 1], part[1:, 0], part[1:, 1])
            for a, b, w in zip(nodes[:-1], nodes[1:], seg):
                if a != b:
                    adj.setdefault(a, {})[b] = (float(w), label)
                    adj.setdefault(b, {})[a] = (float(w), label)
            ends += [nodes[0], nodes[-1]]
    xy = np.asarray(coords)
    ends = sorted(set(ends))

    def gap(a: int, b: int, d: float):
        if a != b and b not in adj.get(a, {}):
            w = d if d <= SMALL_GAP_M else d * (SHORT_GAP_COST if d <= SHORT_GAP_M else GAP_COST)
            adj.setdefault(a, {})[b] = (w, None)
            adj.setdefault(b, {})[a] = (w, None)

    # Across gaps: every end to every other end (Group B's gaps run to tens of km)...
    e = xy[ends]
    for k, a in enumerate(ends):
        d = T.haversine(e[k, 0], e[k, 1], e[:, 0], e[:, 1])
        for j in np.nonzero(d > 0)[0]:
            gap(a, ends[j], float(d[j]))
    # ...and an end to the nearest point of a line it stops just short of.
    cell = SNAP_M / 111_320.0
    grid: dict[tuple[int, int], list[int]] = {}
    for i, (lon, lat) in enumerate(coords):
        grid.setdefault((int(lon // cell), int(lat // cell)), []).append(i)
    for a in ends:
        cx, cy = int(xy[a, 0] // cell), int(xy[a, 1] // cell)
        near = [i for dx in (-1, 0, 1) for dy in (-1, 0, 1) for i in grid.get((cx + dx, cy + dy), []) if i != a and i not in adj.get(a, {})]
        if near:
            d = T.haversine(xy[a, 0], xy[a, 1], xy[near, 0], xy[near, 1])
            j = int(np.argmin(d))
            if d[j] <= SNAP_M:
                gap(a, near[j], float(d[j]))
    return xy, adj, ends


def _shortest(adj: dict, src: int, dst: int, avoid: set | None = None) -> list[int] | None:
    import heapq
    dist, prev, heap = {src: 0.0}, {}, [(0.0, src)]
    while heap:
        d, u = heapq.heappop(heap)
        if u == dst:
            break
        if d > dist[u]:
            continue
        for v, (w, _) in adj.get(u, {}).items():
            if avoid and (min(u, v), max(u, v)) in avoid:
                w *= 50.0
            nd = d + w
            if nd < dist.get(v, float("inf")):
                dist[v], prev[v] = nd, u
                heapq.heappush(heap, (nd, v))
    if dst != src and dst not in prev:
        return None
    path = [dst]
    while path[-1] != src:
        path.append(prev[path[-1]])
    return path[::-1]


def _extreme(xy: np.ndarray, nodes, side: str) -> int:
    nodes = list(nodes)
    key = {"S": lambda i: xy[i, 1], "N": lambda i: -xy[i, 1], "W": lambda i: xy[i, 0], "E": lambda i: -xy[i, 0]}[side]
    return min(nodes, key=key)


def main_line(picked: list[dict], spec: dict) -> list[dict]:
    """A route's line, as the shortest way along its relations between its two ends (the two piece ends furthest
    apart), or for a loop from its extreme point to the point furthest from it and back the other way. Spurs and
    doubled stretches drop out; gaps over JOIN_M stay gaps. Then cut into sections where the relation changes."""
    xy, adj, ends = _graph(picked)
    if spec.get("loop"):
        start = _extreme(xy, range(len(xy)), spec["from"])
        far = int(np.argmax(T.haversine(xy[start, 0], xy[start, 1], xy[:, 0], xy[:, 1])))
        out = _shortest(adj, start, far)
        back = _shortest(adj, far, start, avoid={(min(a, b), max(a, b)) for a, b in zip(out, out[1:])})
        path = out + back[1:]
    elif spec.get("ends"):
        (x0, y0), (x1, y1) = spec["ends"]
        e = xy[ends]
        start = ends[int(np.argmin(T.haversine(x0, y0, e[:, 0], e[:, 1])))]
        path = _shortest(adj, start, ends[int(np.argmin(T.haversine(x1, y1, e[:, 0], e[:, 1])))])
    else:
        e = xy[ends]
        best = (0.0, ends[0], ends[-1])
        for k, a in enumerate(ends):
            d = T.haversine(e[k, 0], e[k, 1], e[:, 0], e[:, 1])
            j = int(np.argmax(d))
            if d[j] > best[0]:
                best = (float(d[j]), a, ends[j])
        _, a, b = best
        start = _extreme(xy, (a, b), spec["from"])
        path = _shortest(adj, start, b if start == a else a)
    if not path or len(path) < 2:
        raise ValueError("no way between its ends")

    # Walk the path: (node, label of the edge into it, metres of gap before it).
    steps, label = [], None
    for u, v in zip(path, path[1:]):
        w, lab = adj[u][v]
        d = float(T.haversine(xy[u, 0], xy[u, 1], xy[v, 0], xy[v, 1]))
        if lab is None:
            steps.append((v, label, d if d > JOIN_M else 0.0))
        else:
            label = lab
            steps.append((v, lab, 0.0))
    first = next((lab for _, lab, _ in steps if lab is not None), 0)

    # Runs of one relation, a new run at each gap.
    runs: list[dict] = []
    for i, (v, lab, gap_m) in enumerate(steps):
        lab = first if lab is None else lab
        if not runs or gap_m > 0 or lab != runs[-1]["label"]:
            prev_node = path[0] if i == 0 else steps[i - 1][0]
            runs.append({"label": lab, "gap": gap_m, "nodes": [v] if gap_m > 0 else [prev_node, v]})
        else:
            runs[-1]["nodes"].append(v)
    # Short runs take the name of the run before them (or after, at the start or after a gap).
    for r in runs:
        r["m"] = T.line_length(xy[r["nodes"]]) if len(r["nodes"]) > 1 else 0.0
    merged: list[dict] = []
    for r in runs:
        if merged and r["gap"] == 0 and (r["m"] < MIN_RUN_M or r["label"] == merged[-1]["label"]):
            merged[-1]["nodes"] += r["nodes"][1:]
            merged[-1]["m"] += r["m"]
        elif merged and merged[-1]["m"] < MIN_RUN_M and r["gap"] == 0:
            r["nodes"] = merged[-1]["nodes"] + r["nodes"][1:]
            r["gap"] = merged[-1]["gap"]
            r["m"] += merged[-1]["m"]
            merged[-1] = r
        else:
            merged.append(r)
    sections = []
    for r in merged:
        if len(r["nodes"]) < 2:
            continue
        p = picked[r["label"]]
        sections.append({"trail_id": p["trail_id"], "name": p["name"], "line": xy[r["nodes"]],
                         "gap_before_m": round(r["gap"], 1) if sections else 0.0, "start_offset_m": 0.0 if not sections else None})
    return sections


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
            path = T.usgs_trails(names[code][0])
            rows = con.execute(f"""
                SELECT wkb FROM '{path.as_posix()}' WHERE nst LIKE 'NST - {designation}%'""").fetchall()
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
    if spec.get("file"):
        doc = json.loads(Path(spec["file"]).read_text(encoding="utf-8"))
        line = np.asarray(doc["line"], dtype=float)
        picked.append({"trail_id": doc["trail_id"], "name": doc["name"], "line": line, "parts": [line]})
    for tid, name, tags, parts in [] if spec.get("file") else db.execute("SELECT id, name, tags, parts FROM trails WHERE id LIKE 'r%'"):
        t = json.loads(tags)
        if spec["pick"](tid, name, t):
            ps = [np.asarray(p, dtype=float) for p in json.loads(parts)]
            picked.append({"trail_id": tid, "name": spec["section"](name, t), "line": ps[0], "parts": ps, "tags": t})
    if not picked:
        T.log(f"{spec['id']}: no relations matched; skipped")
        return None
    if spec.get("whole"):
        # Every relation is a section, in order from the route's extreme end.
        allends = np.array([pt[:2] for p in picked for pt in (p["line"][0], p["line"][-1])])
        side = {"S": (1, 1), "N": (1, -1), "W": (0, 1), "E": (0, -1)}[spec["from"]]
        start = tuple(allends[int(np.argmin(allends[:, side[0]] * side[1]))])
        sections = chain(picked, start)
    else:
        sections = main_line(picked, spec) if spec.get("graph") else chain(picked, spec["start"])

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
    rec["_wiki"] = wiki_ref(spec, picked)
    T.log(f"{spec['id']}: {len(rec['alternates'])} alternates, {len(rec['towns'])} resupply towns")
    gaps = [s["gap_before_m"] for s in out_sections if s["gap_before_m"] > 500]
    T.log(f"{spec['id']}: {len(out_sections)} sections, {total / 1609.344:,.0f} mi, "
          f"climbs {rec['ascent_m'] * 3.28084:,.0f} ft; start {sections[0]['start_offset_m']:,.0f} m from the terminus; "
          f"{len(gaps)} gaps over 500 m" + (f" (largest {max(gaps) / 1000:.1f} km)" if gaps else ""))
    return rec


# The route's Wikipedia article where its OSM relations link none, only a section's item, or another page
# (Session D06). Checked against Wikipedia on Dec 16, 2026.
WIKIPEDIA = {
    "pct": "Pacific Crest Trail", "cdt": "Continental Divide Trail", "colorado-trail": "Colorado Trail",
    "buckeye": "Buckeye Trail", "finger-lakes": "Finger Lakes Trail", "long-path": "Long Path",
    "loyalsock": "Loyalsock Trail", "sheltowee": "Sheltowee Trace Trail", "susquehannock": "Susquehannock Trail",
    "laurel-highlands": "Laurel Highlands Hiking Trail", "centennial-sd": "Centennial Trail (South Dakota)",
    "grand-enchantment": "Grand Enchantment Trail",
}


def wiki_ref(spec: dict, picked: list[dict]) -> tuple[str | None, str | None] | None:
    """The route's (wikipedia, wikidata) pair: WIKIPEDIA's title, else the one its relations link most."""
    if spec["id"] in WIKIPEDIA:
        return "en:" + WIKIPEDIA[spec["id"]], None
    from collections import Counter
    refs = Counter((p.get("tags", {}).get("wikipedia"), p.get("tags", {}).get("wikidata")) for p in picked)
    refs.pop((None, None), None)
    return refs.most_common(1)[0][0] if refs else None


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
    ov = _overture()
    atp = _alltheplaces()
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
        near = p.execute(f"SELECT id, category, name, lon, lat, tags FROM pois WHERE category IN ({','.join('?' * len(SERVICES))}) "
                         "AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
                         (*SERVICES, lat - dlat, lat + dlat, lon - dlon, lon + dlon)).fetchall()
        import alltheplaces as A
        existing = [A.row(*r) for r in near]
        if ov is not None:
            import overture as O
            # A margin, so a store just outside the circle that OSM has still rules out Overture's copy.
            m = O.NAME_M / 111_320.0
            places = ov.places(lon - dlon, lat - dlat, lon + dlon, lat + dlat, set(SERVICES))
            osm = p.execute(f"SELECT category, name, lon, lat FROM pois WHERE category IN ({','.join('?' * len(SERVICES))}) "
                            "AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
                            (*SERVICES, lat - dlat - m, lat + dlat + m, lon - dlon - 2 * m, lon + dlon + 2 * m)).fetchall()
            existing += [o for o in O.compare(places, osm)["added"]]
        added = []
        if atp is not None:
            existing, added, _ = A.merge(existing, atp.near(lon - dlon, lat - dlat, lon + dlon, lat + dlon))
        services = {}
        # OSM's first; Overture only fills a kind OSM has none of nearby (its nearest "grocery" can be a jerky shop).
        for place in sorted(existing, key=lambda r: r["id"].startswith(("o", "atp:"))):
            cat = place["category"]
            d = float(T.haversine(lon, lat, place["lon"], place["lat"]))
            if place["id"].startswith("o") and cat in services and services[cat].get("src") is None:
                continue
            if d <= SERVICE_RADIUS_M and (cat not in services or d < services[cat]["m"]):
                services[cat] = service_record(place, d)
        if not RESUPPLY & services.keys():
            if not any(p["category"] in RESUPPLY for p in added):
                continue  # nowhere to buy food or collect a box
        extras = []
        for place in added:
            d = float(T.haversine(lon, lat, place["lon"], place["lat"]))
            if d <= SERVICE_RADIUS_M:
                if place["category"] not in services:
                    services[place["category"]] = service_record(place, d)
                else:
                    extras.append({"category": place["category"], **service_record(place, d)})
        extras.sort(key=lambda s: s["m"])
        out.append({"poi": pid, "name": name, "lat": round(lat, 6), "lon": round(lon, 6),
                    "along_m": round(at, 1), "off_m": round(off), "services": services,
                    **({"extras": extras[:8]} if extras else {})})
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


def service_record(place, distance):
    tags = place.get("tags") or {}
    fields = ("opening_hours", "hours_source", "hours_collected", "amenities_source", "showers", "shower",
              "laundry", "phone", "website", "data_source", "overture_sources")
    details = {k: tags[k] for k in fields if tags.get(k)}
    src = "alltheplaces" if place["id"].startswith("atp:") else "overture" if place["id"].startswith("o") else None
    return {"name": place["name"], "lat": round(place["lat"], 6), "lon": round(place["lon"], 6),
            "m": round(distance), **({"src": src} if src else {}), **({"details": details} if details else {})}


def _overture():
    """Overture Maps Places for the towns' services (Session D04), or None without --overture or if it's down."""
    if not getattr(ARGS, "overture", False):
        return None


def _alltheplaces():
    if not getattr(ARGS, "alltheplaces", False):
        return None
    import alltheplaces
    try:
        return alltheplaces.AllThePlaces()
    except (OSError, ValueError) as e:
        T.log(f"All the Places unavailable ({type(e).__name__}: {e}); towns from OSM/Overture only")
        return None
    import overture
    try:
        return overture.Overture()
    except Exception as e:  # noqa: BLE001 - Overture's bucket being down mustn't stop the rebuild
        T.log(f"Overture places unavailable ({type(e).__name__}: {e}); towns from OSM alone")
        return None


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--pbf", default=str(T.HERE / "work" / "us-latest.osm.pbf"))
    parser.add_argument("--version", default=datetime.date.today().isoformat())
    parser.add_argument("--overture", action="store_true",
                        help="fill in towns' shops from Overture Maps Places (Session D04)")
    parser.add_argument("--alltheplaces", action="store_true",
                        help="add selected All the Places hours and missing shops (Session SP3)")
    parser.add_argument("--wikipedia", action="store_true",
                        help="add each route's Wikipedia summary (Session D06)")
    parser.add_argument("routes", nargs="*", help="route IDs (default: all)")
    args = parser.parse_args()
    global ARGS
    ARGS = args

    t0 = time.time()
    store = T.extract(Path(args.pbf))
    db = sqlite3.connect(store)
    dem = T.Dem()
    names = T.state_names()
    specs = [r for r in ROUTES + MORE_ROUTES if not args.routes or r["id"] in args.routes]
    routes = []
    for spec in specs:
        try:
            rec = build_route(spec, db, dem, names)
        except Exception as e:  # noqa: BLE001  one route's odd data (a new OSM edit) mustn't stop the rest
            if spec in ROUTES:
                raise
            T.log(f"{spec['id']}: skipped ({type(e).__name__}: {e})")
            rec = None
        if rec is not None:
            routes.append(rec)

    refs = [r.pop("_wiki", None) for r in routes]
    if args.wikipedia:
        import wikipedia
        found = [(r, ref) for r, ref in zip(routes, refs) if ref]
        for (r, _), summary in zip(found, wikipedia.Wikipedia().summaries([ref for _, ref in found])):
            if summary:
                r["wikipedia"] = summary  # {"title", "summary"}; the app reads it with the route's extras
        T.log(f"Wikipedia summaries for {sum('wikipedia' in r for r in routes)} of {len(routes)} routes")

    out_dir = T.WORK / "out" / args.version
    out_dir.mkdir(parents=True, exist_ok=True)
    path = out_dir / FILE_NAME
    part = path.with_suffix(".part")
    header = {
        "format": FORMAT, "format_version": FORMAT_VERSION, "version": args.version, "count": len(routes),
        "license": "ODbL-1.0", "license_url": "https://opendatacommons.org/licenses/odbl/1-0/",
        "attribution": "© OpenStreetMap contributors (ODbL); USGS National Digital Trails (public domain); elevation: USGS 3DEP via AWS Terrain Tiles"
                       + ("; town shops: Overture Maps Foundation (CDLA Permissive 2.0; Foursquare data Apache 2.0)" if args.overture else "")
                       + ("; shop hours and amenities: All the Places (CC0 1.0)" if args.alltheplaces else "")
                       + ("; summaries: Wikipedia (CC BY-SA 4.0), each with its article" if args.wikipedia else ""),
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
