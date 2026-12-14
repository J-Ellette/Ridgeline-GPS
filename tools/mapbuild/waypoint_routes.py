"""Long trails OSM has only in pieces, joined from waypoints by BRouter along mapped paths, tracks and roads
(Session L1). Each route's line is kept in routes/<id>.json and read by longdistance.py, so the monthly
build doesn't need BRouter; run this again when OSM maps more of a route.

    java -cp brouter.jar btools.server.RouteServer <segments> <profiles> <profiles> 17777 1 localhost
    python tools/mapbuild/waypoint_routes.py                     # every route, via http://localhost:17777
    python tools/mapbuild/waypoint_routes.py western-rim --brouter http://localhost:17777

<segments> needs the routing tiles that cover the routes (our mirror: <map host>/routing/<version>/<tile>.rd5,
or brouter.de) and <profiles> the lookups.dat and hiking-mountain.brf from the same place.

Waypoints are the route's ends and the ends of its mapped pieces, in order, so BRouter follows each piece and
joins the next by the shortest hiking way. The result is OSM data (ODbL), routed by BRouter.
"""
import argparse
import json
import sys
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE / "routes"

# Each: id, name, the OSM way or relation whose trail page sections open, and (lon, lat) waypoints in order.
ROUTES = {
    "western-rim": {
        "name": "Western Rim Trail", "official": "Western Rim National Recreation Trail",
        # Hells Canyon, #1774: from Dug Bar landing south along the rim (the end the owner gave, Dec 13). OSM has
        # three named pieces (ways 803443329, 5207242 and 851929775); BRouter joins them.
        "trail_id": "w803443329",
        "waypoints": [(-116.6877, 45.8037), (-116.6888, 45.8037), (-116.6267, 45.6765), (-116.6403, 45.5006),
                      (-116.6489, 45.4849), (-116.7329, 45.3992), (-116.7557, 45.2634), (-116.7738, 45.2303)],
    },
}


def route(spec: dict, brouter: str) -> dict:
    url = (f"{brouter}/brouter?lonlats=" + "|".join(f"{x:.6f},{y:.6f}" for x, y in spec["waypoints"])
           + "&profile=hiking-mountain&alternativeidx=0&format=geojson")
    g = json.loads(urllib.request.urlopen(url, timeout=300).read())
    feature = g["features"][0]
    coords = [[round(c[0], 6), round(c[1], 6)] for c in feature["geometry"]["coordinates"]]
    return {
        "name": spec["name"], "official": spec.get("official"), "trail_id": spec["trail_id"],
        "waypoints": spec["waypoints"], "length_m": float(feature["properties"]["track-length"]),
        "credit": "© OpenStreetMap contributors (ODbL), routed by BRouter", "line": coords,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("routes", nargs="*", help="route IDs (default: all)")
    parser.add_argument("--brouter", default="http://localhost:17777")
    args = parser.parse_args()
    OUT.mkdir(exist_ok=True)
    for rid, spec in ROUTES.items():
        if args.routes and rid not in args.routes:
            continue
        doc = route(spec, args.brouter)
        (OUT / f"{rid}.json").write_text(json.dumps(doc, separators=(",", ":")), encoding="utf-8")
        print(f"{rid}: {doc['length_m'] / 1609.344:.1f} mi, {len(doc['line'])} points")
    return 0


if __name__ == "__main__":
    sys.exit(main())
