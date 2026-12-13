"""Makes the CDT's landmark miles from the Forest Service's official CDT centerline.

    python tools/mapbuild/cdt_miles.py

The USDA Forest Service (Region 2) publishes "Continental Divide National Scenic Trail (official)"
(ArcGIS item a3c39d7218a74c5a84a18d219d1da7e2): the trail's official route, surveyed with mapping-grade GPS,
credited to USFS Region 2, the National Park Service Intermountain Region, the Continental Divide Trail
Coalition and Bear Creek Survey. Published publicly by the Forest Service with no licence terms, only a
no-warranty disclaimer (docs/permissions.md). Its "CDT Primary Route" is one line from the Mexican border
at Crazy Cook to Canada, about 3,025 mi, so a point's distance along it is its trail mile. The two
alternates (Rocky Mountain National Park loop, Chief Mountain) are left out.

This writes a point every LANDMARK_STEP_MI as [lon, lat, mile] to landmarks/cdt-miles.json, kept in the
repo so the monthly build needs no network for it. longdistance.py places them on our OpenStreetMap line.
Run it again when the Forest Service updates the layer.

Needs only the Python standard library.
"""
import argparse
import datetime
import json
import urllib.request
from pathlib import Path

import pct_miles as P

HERE = Path(__file__).resolve().parent
OUT = HERE / "landmarks" / "cdt-miles.json"
SERVICE = "https://services1.arcgis.com/gGHDlz6USftL5Pau/arcgis/rest/services/ContinentalDivideNST/FeatureServer/0/query"
ITEM = "https://www.arcgis.com/home/item.html?id=a3c39d7218a74c5a84a18d219d1da7e2"
PRIMARY = "CDT Primary Route"
CREDIT = "CDT mile points: USDA Forest Service, from the official CDNST centerline"


def fetch() -> list[tuple[float, float]]:
    """The primary route as one line, south to north."""
    url = f"{SERVICE}?where=Label%3D%27{PRIMARY.replace(' ', '+')}%27&outFields=Label&outSR=4326&f=json"
    with urllib.request.urlopen(url, timeout=300) as r:
        doc = json.load(r)
    if "error" in doc:
        raise SystemExit(f"The Forest Service service said: {doc['error']}")
    paths = [p for f in doc.get("features", []) for p in f["geometry"]["paths"]]
    if len(paths) != 1:
        raise SystemExit(f"Expected the primary route as one line, got {len(paths)} pieces")
    line: list[tuple[float, float]] = []
    for x, y, *_ in paths[0]:
        q = (float(x), float(y))
        if not line or q != line[-1]:
            line.append(q)
    return line if line[0][1] < line[-1][1] else line[::-1]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=Path, default=OUT)
    args = parser.parse_args()
    line = fetch()
    points, total = P.landmarks(line, P.LANDMARK_STEP_MI)
    print(f"{len(line):,} points, {total:,.1f} mi, {len(points):,} landmarks; "
          f"from {line[0][1]:.5f},{line[0][0]:.5f} to {line[-1][1]:.5f},{line[-1][0]:.5f}")
    if not 2_900 < total < 3_200:
        raise SystemExit(f"{total:.0f} mi isn't the CDT's length: not writing")
    args.out.parent.mkdir(parents=True, exist_ok=True)
    doc = {
        "route": "cdt",
        "source": "USDA Forest Service Region 2, Continental Divide National Scenic Trail (official), CDT Primary Route",
        "source_url": ITEM,
        "licence": "Published by the USDA Forest Service with no licence terms; no warranty",
        "credit": CREDIT,
        "made": datetime.date.today().isoformat(),
        "length_mi": round(total, 1),
        "step_mi": P.LANDMARK_STEP_MI,
        "points": points,
    }
    args.out.write_text(json.dumps(doc, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Wrote {args.out} ({args.out.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
