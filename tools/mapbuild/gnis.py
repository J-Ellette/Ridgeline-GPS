"""Place names from the USGS Geographic Names Information System (GNIS, public domain) for the trail files
(Session D02): springs, waterfalls, passes and summits that OpenStreetMap lacks, with their official and
alternate names.

    python tools/mapbuild/gnis.py CO     # the pilot: how many places GNIS adds in Colorado, and the review list

Used by pois.py: `Gnis(states).for_state(code)` gives the state's features, and `compare(...)` sorts each one
against OSM's places of the same kind:

- matched: OSM has it, a matching name within MATCH_M; nothing is added;
- named: OSM has an unnamed spring or waterfall within UNNAMED_M; OSM's point takes the GNIS name;
- review: OSM has one of the same kind close by under another name (within OTHER_NAME_M), or the same name
  further away (within FAR_M); listed in work/gnis/review-<state>.csv for a person to decide, not guessed;
- added: GNIS only; it goes in as its own place, "Source: USGS GNIS".

Source: the USGS's state gazetteers (GeoPackage), https://prd-tnm.s3.amazonaws.com/StagedProducts/GeographicNames/FullModel/,
cached in work/gnis/ and fetched again when the USGS publishes a newer one.
"""
from __future__ import annotations

import csv
import math
import re
import sqlite3
import sys
import unicodedata
import urllib.request
import zipfile
from email.utils import parsedate_to_datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
WORK = HERE / "work" / "gnis"
URL = "https://prd-tnm.s3.amazonaws.com/StagedProducts/GeographicNames/FullModel/Gazetteer_{state}_GPKG.zip"
UA = "RidgelineGPS-build/1.0"

# GNIS feature class -> the app's PoiCategory. ("Gap" is GNIS's class for passes, saddles and notches.)
KINDS = {"Spring": "SPRING", "Summit": "PEAK", "Falls": "WATERFALL", "Gap": "MOUNTAIN_PASS"}
# OSM categories that can be the same place.
SAME_KIND = {"SPRING": {"SPRING", "DRINKING_WATER"}, "PEAK": {"PEAK"}, "WATERFALL": {"WATERFALL"},
             "MOUNTAIN_PASS": {"MOUNTAIN_PASS"}}
# A matching name this close is the same place (summits and passes are big, and mapped at different spots).
MATCH_M = {"SPRING": 500, "PEAK": 1000, "WATERFALL": 500, "MOUNTAIN_PASS": 1000}
# An unnamed OSM spring or waterfall this close is the same one: it takes GNIS's name.
UNNAMED_M = {"SPRING": 100, "WATERFALL": 150}
# Another name this close: the same place named differently, or two places; a person decides.
OTHER_NAME_M = {"SPRING": 50, "PEAK": 200, "WATERFALL": 100, "MOUNTAIN_PASS": 200}
# The same name up to this far off: probably the same place, one of the two misplaced.
FAR_M = 5000

# Former names the Board on Geographic Names replaced as slurs (Secretarial Order 3404, 2021, and earlier
# decisions): kept out of the alternate names, so search never offers them.
SLURS = re.compile(r"\b(squaw|nigger|negro|jap|chinaman|half ?breed|redskin)s?\b", re.I)


def log(*a):
    print(*a, file=sys.stderr, flush=True)


def gazetteer(state: str) -> Path:
    """The state's gazetteer GeoPackage, downloaded once and again when the USGS has a newer one."""
    WORK.mkdir(parents=True, exist_ok=True)
    gpkg = WORK / f"Gazetteer_{state}_GPKG.gpkg"
    url = URL.format(state=state)
    req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": UA})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            published = parsedate_to_datetime(r.headers["Last-Modified"]).timestamp()
    except OSError:
        if gpkg.exists():
            return gpkg  # the USGS is down: last edition's names are still right
        raise
    if gpkg.exists() and gpkg.stat().st_mtime >= published:
        return gpkg
    log(f"Downloading {url}")
    zipped = WORK / f"Gazetteer_{state}_GPKG.zip"
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=600) as r, \
            open(zipped, "wb") as f:
        while chunk := r.read(1 << 20):
            f.write(chunk)
    with zipfile.ZipFile(zipped) as z:
        name = next(n for n in z.namelist() if n.endswith(".gpkg"))
        part = gpkg.with_suffix(".part")
        part.write_bytes(z.read(name))
    part.replace(gpkg)
    zipped.unlink()
    return gpkg


# GNIS marks a place that's gone "(historical)": a spring that no longer flows mustn't be offered as water.
HISTORICAL = re.compile(r"\(historical\)", re.I)


def tidy(name: str) -> str:
    """A GNIS name as people write it: without "(not official)", and all-capital names (some variants) in title case."""
    name = " ".join(re.sub(r"\s*\(not official\)", "", name, flags=re.I).split())
    return name.title() if name.isupper() else name


def read(gpkg: Path) -> list[dict]:
    """The springs, summits, falls and gaps in a gazetteer, with their alternate names."""
    db = sqlite3.connect(f"file:{gpkg.as_posix()}?mode=ro", uri=True)
    alt: dict[int, list[str]] = {}
    for fid, name in db.execute("SELECT feature_id, feature_name FROM Gaz_Names WHERE feature_name_official != 1"):
        alt.setdefault(int(fid), []).append(name)
    out = []
    classes = ",".join(f"'{c}'" for c in KINDS)
    for fid, name, cls, lat, lon in db.execute(
            f"SELECT feature_id, feature_name, feature_class, prim_lat_dec, prim_long_dec FROM DomesticNames "
            f"WHERE feature_class IN ({classes})"):
        if not lat or not lon or (float(lat) == 0 and float(lon) == 0) or HISTORICAL.search(name):
            continue  # GNIS has no position for a few
        name = tidy(name)
        others = []
        for a in alt.get(int(fid), []):
            a = tidy(a)
            if a != name and a not in others and not SLURS.search(a) and not HISTORICAL.search(a):
                others.append(a)
        out.append({"id": f"g{fid}", "category": KINDS[cls], "name": name, "lat": float(lat), "lon": float(lon),
                    "alt_names": others})
    db.close()
    return out


ABBREVIATIONS = {"mt": "mount", "mtn": "mountain", "mtns": "mountains", "pk": "peak", "spg": "spring",
                 "spgs": "springs", "spr": "spring", "st": "saint", "ft": "fort", "n": "north", "s": "south",
                 "e": "east", "w": "west", "lk": "lake", "cr": "creek", "ck": "creek"}
GENERIC = {"spring", "peak", "mount", "mountain", "fall", "pass", "saddle", "gap", "notch", "the", "summit",
           "point", "hill", "butte", "knob", "dome"}


def words(name: str) -> list[str]:
    """[name]'s words for matching: no accents, case, punctuation or plural s; abbreviations spelled out."""
    s = unicodedata.normalize("NFKD", name).encode("ascii", "ignore").decode().lower()
    s = s.replace("&", " and ").replace("'", "")
    out = []
    for w in re.split(r"[^a-z0-9]+", s):
        if not w:
            continue
        w = ABBREVIATIONS.get(w, w)
        if len(w) > 3 and w.endswith("s") and not w.endswith("ss"):
            w = w[:-1]
        out.append(w)
    return out


def same_name(a: str, b: str) -> bool:
    """Whether two names are the same place's: equal words, or equal once the kind's words are set aside
    ("Mt. Elbert" and "Mount Elbert"; "Hanging Lake Falls" and "Hanging Lake Fall"; "Big Spring" and "Big Springs")."""
    wa, wb = words(a), words(b)
    if not wa or not wb:
        return False
    if wa == wb:
        return True
    ca, cb = [w for w in wa if w not in GENERIC], [w for w in wb if w not in GENERIC]
    return bool(ca) and ca == cb


def metres(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """The distance between two points, flat-earth (fine within a few kilometres)."""
    k = math.cos(math.radians((lat1 + lat2) / 2))
    return 111_195 * math.hypot(lat2 - lat1, (lon2 - lon1) * k)


class Grid:
    """OSM places binned in roughly 5 km cells, for finding those near a point."""
    CELL = 0.05

    def __init__(self, rows: list[tuple]):
        self.cells: dict[tuple[int, int], list[tuple]] = {}
        for r in rows:  # (id, category, name, lon, lat, ...)
            self.cells.setdefault((int(r[4] // self.CELL), int(r[3] // self.CELL)), []).append(r)

    def near(self, lat: float, lon: float, categories: set[str], within: float) -> list[tuple[float, tuple]]:
        ci, cj = int(lat // self.CELL), int(lon // self.CELL)
        out = []
        for i in (ci - 1, ci, ci + 1):
            for j in (cj - 1, cj, cj + 1):
                for r in self.cells.get((i, j), ()):
                    if r[1] in categories:
                        d = metres(lat, lon, r[4], r[3])
                        if d <= within:
                            out.append((d, r))
        return sorted(out, key=lambda x: x[0])


def compare(gnis: list[dict], osm: list[tuple]) -> dict:
    """Sorts each GNIS feature against the OSM places [osm] ((id, category, name, lon, lat, ...) rows):
    {"matched": [(g, osm row)], "named": [(g, osm row)], "review": [(g, osm row, why, metres)], "added": [g]}."""
    grid = Grid(osm)
    out = {"matched": [], "named": [], "review": [], "added": []}
    named_ids: set[str] = set()
    for g in gnis:
        kinds = SAME_KIND[g["category"]]
        near = grid.near(g["lat"], g["lon"], kinds, FAR_M)
        names = [g["name"], *g["alt_names"]]
        match = next(((d, r) for d, r in near if r[2] and any(same_name(n, r[2]) for n in names)), None)
        if match and match[0] <= MATCH_M[g["category"]]:
            out["matched"].append((g, match[1]))
            continue
        other = next(((d, r) for d, r in near if r[2] and d <= OTHER_NAME_M[g["category"]]), None)
        if other:
            out["review"].append((g, other[1], "another name", other[0]))
            continue
        if match:
            out["review"].append((g, match[1], "same name, further off", match[0]))
            continue
        unnamed = next(((d, r) for d, r in near if not r[2] and r[1] == g["category"]
                        and d <= UNNAMED_M.get(g["category"], 0) and r[0] not in named_ids), None)
        if unnamed:
            named_ids.add(unnamed[1][0])
            out["named"].append((g, unnamed[1]))
            continue
        out["added"].append(g)
    return out


def write_review(path: Path, review: list) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["why", "kind", "gnis_id", "gnis_name", "gnis_lat", "gnis_lon", "osm_id", "osm_name", "osm_lat",
                    "osm_lon", "metres"])
        for g, r, why, d in sorted(review, key=lambda x: (x[0]["category"], x[2], x[0]["name"])):
            w.writerow([why, g["category"], g["id"], g["name"], g["lat"], g["lon"], r[0], r[2], r[4], r[3], round(d)])


class Gnis:
    """The GNIS features of the states being built."""

    def __init__(self, states: list[str]):
        self.states = states
        self.cache: dict[str, list[dict]] = {}

    def for_state(self, code: str) -> list[dict]:
        """The state's features; none (logged) if its gazetteer can't be had, so the state still builds."""
        if code not in self.cache:
            try:
                self.cache[code] = read(gazetteer(code))
            except (OSError, zipfile.BadZipFile, sqlite3.Error, StopIteration) as e:
                log(f"  GNIS {code}: {type(e).__name__}: {e}; this state goes without GNIS places")
                self.cache[code] = []
        return self.cache[code]


def pilot(code: str, states=None) -> dict:
    """The pilot's numbers for one state (Session D02): GNIS features in the state against OSM's places."""
    import pois
    import shapely
    import trails as T
    from shapely.prepared import prep

    polygon = (states or T.state_names())[code][1]
    inside = prep(polygon)
    # The US store if there is one (the monthly rebuild's), else a state's own (the Colorado pilot's).
    us = pois.store_path(T.WORK.parent / "us-latest.osm.pbf")
    store = us if us.exists() else pois.store_path(T.WORK.parent / "colorado-latest.osm.pbf")
    w, s, e, n = polygon.bounds
    db = sqlite3.connect(store)
    kinds = sorted({k for v in SAME_KIND.values() for k in v})
    rows = db.execute(f"SELECT id, category, name, lon, lat FROM pois WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? "
                      f"AND category IN ({','.join('?' * len(kinds))})", (s, n, w, e, *kinds)).fetchall()
    osm = [r for r, k in zip(rows, shapely.contains_xy(polygon, [r[3] for r in rows], [r[4] for r in rows])) if k]
    gnis = [g for g in Gnis([code]).for_state(code) if inside.contains(shapely.Point(g["lon"], g["lat"]))]
    result = compare(gnis, osm)
    write_review(WORK / f"review-{code}.csv", result["review"])
    log(f"{code}: OSM store {store.name}, {len(osm)} OSM places")
    return result


def table(title: str, r: dict) -> None:
    from collections import Counter
    kinds = sorted(KINDS.values())
    print(f"{title:16}" + "".join(f"{k:>15}" for k in kinds))
    for what in ("matched", "named", "review", "added"):
        c = Counter(x[0]["category"] if isinstance(x, tuple) else x["category"] for x in r[what])
        print(f"{what:16}" + "".join(f"{c[k]:>15}" for k in kinds))


def main() -> int:
    """`gnis.py CO UT` for those states, `gnis.py --all` for every state and DC, with a US total."""
    import trails as T
    args = [a.upper() for a in sys.argv[1:]] or ["CO"]
    codes = T.STATES if args == ["--ALL"] else args
    states = T.state_names()
    total = {"matched": [], "named": [], "review": [], "added": []}
    for code in codes:
        r = pilot(code, states)
        table(code, r)
        for k in total:
            total[k] += r[k]
    if len(codes) > 1:
        table("US", total)
    alt = sum(1 for g in total["added"] if g["alt_names"])
    print(f"added with alternate names: {alt}; review lists: {WORK / 'review-<state>.csv'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
