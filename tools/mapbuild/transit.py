"""Session D07. Match trail starts to scheduled bus and rail stops, offline at build time.

Use the agency links in the FTA National Transit Database. A feed is a namespace:
even within one agency stop_id, trip_id and route_id can repeat across archives.
"""
import csv
import gzip
import io
import json
import math
import sys
import zipfile
from collections import defaultdict
from datetime import date
from pathlib import Path
from urllib.request import Request, urlopen

DIRECTORY = "https://data.transportation.gov/api/v3/views/2u7n-ub22/export.csv?accessType=DOWNLOAD"
# Reviewed agency IDs and hosts. One row per mode/contract, often the same zip.
AGENCIES = {
    "80006": ("CO", "nodejs-prod.rtd-denver.com"),
    "00001": ("WA", "metro.kingcounty.gov"),
    "00040": ("WA", "www.soundtransit.org"),
}
MODES = {"0": "Light rail", "1": "Subway", "2": "Train", "3": "Bus", "11": "Bus", "12": "Monorail"}


def rows(feed, name):
    with feed.open(name + ".txt") as raw:
        yield from csv.DictReader(io.TextIOWrapper(raw, encoding="utf-8-sig", newline=""))


def stops(feed, today):
    # Include upcoming timetables (agencies sometimes post the next change early).
    services = set()
    if "calendar.txt" in feed.namelist():
        services.update(r["service_id"] for r in rows(feed, "calendar") if r["end_date"] >= today)
    if "calendar_dates.txt" in feed.namelist():
        services.update(r["service_id"] for r in rows(feed, "calendar_dates")
                        if r["date"] >= today and r["exception_type"] == "1")
    routes = {}
    for r in rows(feed, "routes"):
        mode = MODES.get(r["route_type"])
        name = r.get("route_short_name", "").strip() or r.get("route_long_name", "").strip()
        if mode and name:
            routes[r["route_id"]] = mode + " " + " ".join(name.split())
    trips = {r["trip_id"]: routes[r["route_id"]] for r in rows(feed, "trips")
             if r["route_id"] in routes and r["service_id"] in services}
    serving = defaultdict(set)
    for r in rows(feed, "stop_times"):
        route = trips.get(r["trip_id"])
        # For arrival at a hike the rider must be able to get off here.
        if route and r.get("drop_off_type") != "1":
            serving[r["stop_id"]].add(route)
    for r in rows(feed, "stops"):
        names = serving.get(r["stop_id"])
        if names and r.get("location_type", "") in ("", "0"):
            yield float(r["stop_lat"]), float(r["stop_lon"]), names


class Transit:
    def __init__(self):
        self.cells = defaultdict(dict)

    def add(self, points):
        for lat, lon, names in points:
            cell = self.cells[math.floor(lat * 100), math.floor(lon * 100)]
            cell.setdefault((lat, lon), set()).update(names)

    def nearest(self, lat, lon):
        # A hundredth of a degree spans 1.11 km north/south. Widen the
        # longitude search at higher latitudes, then test the actual radius.
        y, x = math.floor(lat * 100), math.floor(lon * 100)
        width = math.ceil(0.73 / math.cos(math.radians(lat)))
        best = None
        for i in range(y - 1, y + 2):
            for j in range(x - width, x + width + 1):
                for (a, b), names in self.cells.get((i, j), {}).items():
                    h = (math.sin(math.radians(a - lat) / 2) ** 2 +
                         math.cos(math.radians(lat)) * math.cos(math.radians(a)) *
                         math.sin(math.radians(b - lon) / 2) ** 2)
                    meters = 12742000 * math.asin(math.sqrt(h))
                    if meters <= 800 and (best is None or meters < best[0]):
                        best = meters, names
        if best:
            return {"meters": round(best[0]), "routes": ", ".join(sorted(best[1]))}


def load(codes):
    index = Transit()
    wanted = {key: host for key, (state, host) in AGENCIES.items() if state in codes}
    if not wanted:
        return index
    with urlopen(DIRECTORY, timeout=60) as response:
        links = defaultdict(set)
        for row in csv.DictReader(io.TextIOWrapper(response, encoding="utf-8-sig")):
            key, url = row["NTD ID"], row["Weblink"]
            if key in wanted and url.startswith("https://" + wanted[key] + "/"):
                links[key].add(url)
    for key in wanted:
        if not links[key]:
            raise ValueError(f"NTD {key}: check GTFS link and host")
        for url in sorted(links[key]):
            try:
                request = Request(url, headers={"User-Agent": "RidgelineGPS-mapbuild"})
                with urlopen(request, timeout=90) as response, zipfile.ZipFile(io.BytesIO(response.read())) as feed:
                    index.add(list(stops(feed, date.today().strftime("%Y%m%d"))))
            except (OSError, ValueError, KeyError, zipfile.BadZipFile, csv.Error) as error:
                print(f"Skipping GTFS {url}: {error}", file=sys.stderr)
    return index


def preview(index, folder, target):
    """Generate a debug-only bridge for already published state files."""
    target.parent.mkdir(parents=True, exist_ok=True)
    with target.open("w", encoding="utf8", newline="") as out:
        for code in ("CO", "WA"):
            with gzip.open(folder / (code + ".ndjson.gz")) as source:
                total = 0
                for _ in range(json.loads(next(source))["count"]):
                    trail = json.loads(next(source))
                    lat, lon = map(float, trail["start"])
                    match = index.nearest(lat, lon)
                    if match:
                        total += 1
                        print(f"{trail['id']}/{lat}/{lon}", match["meters"], match["routes"], sep="\t", file=out)
                        if total <= 4:
                            print(code, trail["name"], lat, lon, match)
                print(code, total)


if __name__ == "__main__":
    preview(load(["CO", "WA"]), Path(sys.argv[1]), Path(sys.argv[2]))
