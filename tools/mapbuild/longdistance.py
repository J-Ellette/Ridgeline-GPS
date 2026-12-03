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

PROFILE_SPACING_M = 100.0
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
    gaps = [s["gap_before_m"] for s in out_sections if s["gap_before_m"] > 500]
    T.log(f"{spec['id']}: {len(out_sections)} sections, {total / 1609.344:,.0f} mi, "
          f"climbs {rec['ascent_m'] * 3.28084:,.0f} ft; start {sections[0]['start_offset_m']:,.0f} m from the terminus; "
          f"{len(gaps)} gaps over 500 m" + (f" (largest {max(gaps) / 1000:.1f} km)" if gaps else ""))
    return rec


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--pbf", default=str(T.HERE / "work" / "us-latest.osm.pbf"))
    parser.add_argument("--version", default=datetime.date.today().isoformat())
    parser.add_argument("routes", nargs="*", help="route IDs (default: all)")
    args = parser.parse_args()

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
