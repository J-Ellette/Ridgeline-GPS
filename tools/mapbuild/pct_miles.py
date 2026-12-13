"""Makes the PCT's landmark miles from the Pacific Crest Trail Association's centerline.

    python tools/mapbuild/pct_miles.py "C:/Github/Full PCT/Full_PCT.gpx"

The PCTA publishes its full centerline as a GPX (rebuilt each January,
https://pcta.app.box.com/s/wsv09z18lw4kwptjrxd79kj07xm6ufsr), under CC BY 4.0 with credit to the
Pacific Crest Trail Association (docs/permissions.md). It comes as 94 tracks, each California, Oregon
or Washington section in a few pieces, every point repeated. Joined south to north, the line measures
the official length (2,653.0 mi in the 2026 file), so a point's distance along it is its trail mile.

This writes a point every LANDMARK_STEP_MI as [lon, lat, mile] to landmarks/pct-miles.json (about 80 KB,
kept in the repo so the monthly build doesn't need the 500 MB GPX). longdistance.py projects them onto
our OpenStreetMap line to calibrate its miles. Run it again when the PCTA publishes a new centerline.

Needs only the Python standard library.
"""
import argparse
import datetime
import json
import math
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE / "landmarks" / "pct-miles.json"
NS = "{http://www.topografix.com/GPX/1/1}"
SECTIONS = ([f"CA Section {c}" for c in "ABCDEFGHIJKLMNOPQR"] + [f"OR Section {c}" for c in "BCDEFG"]
            + [f"WA Section {c}" for c in "HIJKL"])
LANDMARK_STEP_MI = 1.0
MILE_M = 1609.344
EARTH_M = 6371008.8
MAX_GAP_M = 50.0  # pieces and sections should meet; more than this is reported
CREDIT = "PCT mile markers © Pacific Crest Trail Association, CC BY 4.0"


def haversine(a: tuple[float, float], b: tuple[float, float]) -> float:
    la1, lo1, la2, lo2 = map(math.radians, (a[1], a[0], b[1], b[0]))
    h = math.sin((la2 - la1) / 2) ** 2 + math.cos(la1) * math.cos(la2) * math.sin((lo2 - lo1) / 2) ** 2
    return 2 * EARTH_M * math.asin(math.sqrt(h))


def read_pieces(gpx: Path) -> dict[str, list[list[tuple[float, float]]]]:
    """Each section's pieces, with repeated points dropped."""
    pieces: dict[str, list[list[tuple[float, float]]]] = defaultdict(list)
    for _, el in ET.iterparse(gpx):
        if el.tag != NS + "trk":
            continue
        name = (el.findtext(NS + "name") or "").strip()
        pts: list[tuple[float, float]] = []
        for p in el.iter(NS + "trkpt"):
            q = (float(p.get("lon")), float(p.get("lat")))
            if not pts or q != pts[-1]:
                pts.append(q)
        if len(pts) >= 2:
            pieces[name].append(pts)
        el.clear()
    return pieces


def join(pieces: dict[str, list[list[tuple[float, float]]]]) -> tuple[list[tuple[float, float]], list[str]]:
    """One line from the Mexican border to Canada: sections in order, each section's pieces chained by
    their nearest ends. Returns the line and any gaps found."""
    missing = [s for s in SECTIONS if s not in pieces]
    if missing:
        raise SystemExit(f"Sections missing from the GPX: {', '.join(missing)}")
    line: list[tuple[float, float]] = []
    gaps: list[str] = []
    for sec in SECTIONS:
        todo = list(pieces[sec])
        while todo:
            best = None
            for i, c in enumerate(todo):
                for rev in (False, True):
                    head = c[-1] if rev else c[0]
                    # The first piece of all starts at the southern terminus.
                    d = haversine(line[-1], head) if line else head[1]
                    if best is None or d < best[0]:
                        best = (d, i, rev)
            d, i, rev = best
            c = todo.pop(i)
            if rev:
                c = c[::-1]
            if line and d > MAX_GAP_M:
                gaps.append(f"{d:.0f} m in {sec}")
            line.extend(c[1:] if line and c[0] == line[-1] else c)
    return line, gaps


def landmarks(line: list[tuple[float, float]], step_mi: float) -> tuple[list[list[float]], float]:
    """[lon, lat, mile] every [step_mi] along the line, and the line's length in miles."""
    out: list[list[float]] = []
    along = 0.0
    nxt = 0.0
    for a, b in zip(line, line[1:]):
        seg = haversine(a, b)
        while seg > 0 and nxt * MILE_M <= along + seg:
            t = (nxt * MILE_M - along) / seg
            out.append([round(a[0] + (b[0] - a[0]) * t, 6), round(a[1] + (b[1] - a[1]) * t, 6), round(nxt, 1)])
            nxt += step_mi
        along += seg
    return out, along / MILE_M


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("gpx", type=Path, help="the PCTA's Full_PCT.gpx")
    parser.add_argument("--out", type=Path, default=OUT)
    args = parser.parse_args()
    line, gaps = join(read_pieces(args.gpx))
    points, total = landmarks(line, LANDMARK_STEP_MI)
    for g in gaps:
        print(f"Gap: {g}")
    print(f"{len(line):,} points, {total:,.1f} mi, {len(points):,} landmarks; "
          f"from {line[0][1]:.5f},{line[0][0]:.5f} to {line[-1][1]:.5f},{line[-1][0]:.5f}")
    args.out.parent.mkdir(parents=True, exist_ok=True)
    doc = {
        "route": "pct",
        "source": "Pacific Crest Trail Association, full PCT centerline (GPX)",
        "source_url": "https://pcta.app.box.com/s/wsv09z18lw4kwptjrxd79kj07xm6ufsr",
        "licence": "CC BY 4.0",
        "credit": CREDIT,
        "made": datetime.date.today().isoformat(),
        "length_mi": round(total, 1),
        "step_mi": LANDMARK_STEP_MI,
        "points": points,
    }
    args.out.write_text(json.dumps(doc, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Wrote {args.out} ({args.out.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
