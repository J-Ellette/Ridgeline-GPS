"""Makes the AT's landmark miles from the National Park Service's mile points.

    python tools/mapbuild/at_miles.py

The NPS (Appalachian National Scenic Trail, APPA) publishes "APPA Mile Points From Springer Mountain":
a point every half mile along the AT centerline, mile 0 at Springer Mountain to Katahdin (IRMA
reference 2307722, ArcGIS item 5308c5e569664837a8790b99ef516119). Published by the NPS with no licence
terms, only a disclaimer: reference only, no warranty, not for navigation, and the miles come from GIS data
rather than guidebooks (docs/permissions.md). The layer also holds a second set of x.5 points with a
"TEST" value, kilometres from the trail in places; those are left out.

This writes [lon, lat, mile] for every point to landmarks/at-miles.json (about 140 KB, kept in the repo
so the monthly build needs no network for it). longdistance.py places them on our OpenStreetMap line.
Run it again when the NPS updates the layer.

Needs only the Python standard library.
"""
import argparse
import datetime
import json
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE / "landmarks" / "at-miles.json"
SERVICE = "https://services1.arcgis.com/fBc8EJBxQRMcHlei/arcgis/rest/services/MilePointsFromSpringer/FeatureServer/0/query"
ITEM = "https://nps.maps.arcgis.com/home/item.html?id=5308c5e569664837a8790b99ef516119"
PAGE = 1000
CREDIT = "AT mile points: National Park Service (reference only)"


def fetch() -> list[dict]:
    feats: list[dict] = []
    while True:
        url = (f"{SERVICE}?where=1%3D1&outFields=MileNumber,TEST&outSR=4326&f=json"
               f"&orderByFields=OBJECTID&resultOffset={len(feats)}&resultRecordCount={PAGE}")
        with urllib.request.urlopen(url, timeout=120) as r:
            page = json.load(r)
        if "error" in page:
            raise SystemExit(f"The NPS service said: {page['error']}")
        got = page.get("features", [])
        feats += got
        if not got or not page.get("exceededTransferLimit"):
            return feats


def points(feats: list[dict]) -> list[list[float]]:
    """The main set: one point per mile number, in mile order (the "TEST" points left out)."""
    out: dict[float, list[float]] = {}
    for f in feats:
        a, g = f.get("attributes", {}), f.get("geometry") or {}
        mile = a.get("MileNumber")
        if a.get("TEST") or mile is None or "x" not in g:
            continue
        out.setdefault(float(mile), [round(g["x"], 6), round(g["y"], 6), float(mile)])
    return [out[m] for m in sorted(out)]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=Path, default=OUT)
    args = parser.parse_args()
    feats = fetch()
    pts = points(feats)
    if len(pts) < 4_000 or pts[0][2] != 0.0:
        raise SystemExit(f"Only {len(pts)} points, from mile {pts[0][2] if pts else '?'}: not the whole trail")
    print(f"{len(feats):,} features, {len(pts):,} mile points, mile {pts[0][2]} to {pts[-1][2]}; "
          f"from {pts[0][1]:.5f},{pts[0][0]:.5f} to {pts[-1][1]:.5f},{pts[-1][0]:.5f}")
    args.out.parent.mkdir(parents=True, exist_ok=True)
    doc = {
        "route": "at",
        "source": "National Park Service, APPA Mile Points From Springer Mountain",
        "source_url": ITEM,
        "licence": "US Government work published by the NPS; no licence terms; reference only",
        "credit": CREDIT,
        "made": datetime.date.today().isoformat(),
        "length_mi": pts[-1][2],
        "step_mi": 0.5,
        "points": pts,
    }
    args.out.write_text(json.dumps(doc, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Wrote {args.out} ({args.out.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
