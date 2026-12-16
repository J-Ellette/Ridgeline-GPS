"""Sessions D07 and D07A. Match trail starts to scheduled bus and rail stops, offline at build time.

Use the agency links in the FTA National Transit Database. A feed is a namespace:
even within one agency stop_id, trip_id and route_id can repeat across archives.
"""
import csv
import gzip
import io
import json
import math
import re
import zipfile
from collections import defaultdict
from datetime import date, datetime, timedelta
from concurrent.futures import ProcessPoolExecutor
from multiprocessing import get_context
from pathlib import Path

from transit_feeds import WORK, directory, downloads, key

MODES = {"0": "Light rail", "1": "Subway", "2": "Train", "3": "Bus", "11": "Bus", "12": "Monorail"}


def rows(feed, name):
    with feed.open(member(feed, name)) as raw:
        yield from csv.DictReader(io.TextIOWrapper(raw, encoding="utf-8-sig", newline=""), skipinitialspace=True)


def table_name(path):
    return re.sub(r"(?: [(]2[)])?[.](?:txt|csv)$", "", path.split("/")[-1].lower())


def service_date(value):
    if "/" in value:
        return datetime.strptime(value, "%m/%d/%Y").strftime("%Y%m%d")
    return value


def member(feed, name):
    # A few agencies wrap the whole schedule in a folder. Never mix multiple feeds.
    files = [f for f in feed.namelist() if table_name(f) == name
             and not f.startswith("__MACOSX/")]
    if name + ".txt" in files and "trips.txt" in feed.namelist():
        return name + ".txt"
    if len(files) != 1:
        raise ValueError("missing or ambiguous " + name)
    return files[0]


def services_until(feed, today):
    # Keep the last actual operating day, including additions and cancellations.
    # Cached stops can then be expired route by route without storing raw trips.
    until = defaultdict(str)
    removed = defaultdict(set)
    files = {table_name(n) for n in feed.namelist() if not n.startswith("__MACOSX/")}
    if "calendar_dates" in files:
        for r in rows(feed, "calendar_dates"):
            sid, day = r["service_id"], service_date(r["date"])
            if day < today:
                continue
            datetime.strptime(day, "%Y%m%d")
            if r["exception_type"] == "1":
                until[sid] = max(until[sid], day)
            elif r["exception_type"] == "2":
                removed[sid].add(day)
    if "calendar" in files:
        weekdays = "monday tuesday wednesday thursday friday saturday sunday".split()
        for r in rows(feed, "calendar"):
            sid = r["service_id"]
            first = max(today, service_date(r.get("start_date", today)))
            end = service_date(r["end_date"])
            if end < first:
                continue
            day = datetime.strptime(end, "%Y%m%d").date()
            allowed = {i for i, name in enumerate(weekdays) if r.get(name, "1") == "1"}
            if not allowed:
                continue
            while (stamp := day.strftime("%Y%m%d")) >= first:
                if day.weekday() in allowed and stamp not in removed[sid]:
                    until[sid] = max(until[sid], stamp)
                    break
                day -= timedelta(days=1)
    elif "calendar_dates" not in files:
        raise ValueError("missing calendar")
    return until


def timed_stops(feed, today):
    services = services_until(feed, today)
    routes = {}
    for r in rows(feed, "routes"):
        mode = MODES.get(r["route_type"])
        name = r.get("route_short_name", "").strip() or r.get("route_long_name", "").strip()
        if mode and name:
            routes[r["route_id"]] = mode + " " + " ".join(name.split())
    trips = {r["trip_id"]: (routes[r["route_id"]], services[r["service_id"]])
             for r in rows(feed, "trips")
             if r["route_id"] in routes and r["service_id"] in services}
    if not trips:
        return
    serving = defaultdict(dict)
    # stop_times can be millions of rows. Read only the three fields we need.
    with feed.open(member(feed, "stop_times")) as raw:
        reader = csv.reader(io.TextIOWrapper(raw, encoding="utf-8-sig", newline=""), skipinitialspace=True)
        columns = next(reader)
        trip, stop = columns.index("trip_id"), columns.index("stop_id")
        drop = columns.index("drop_off_type") if "drop_off_type" in columns else None
        for row in reader:
            if not row or (drop is not None and len(row) > drop and row[drop] == "1"):
                continue
            service = trips.get(row[trip])
            if service and row[stop]:
                route, end = service
                names = serving[row[stop]]
                if end > names.get(route, ""):
                    names[route] = end
    for r in rows(feed, "stops"):
        names = serving.get(r["stop_id"])
        if names and r.get("location_type", "") in ("", "0"):
            try:
                lat, lon = float(r["stop_lat"]), float(r["stop_lon"])
            except (TypeError, ValueError):
                continue
            if -90 < lat < 90 and -180 <= lon <= 180:
                yield lat, lon, names


def stops(feed, today):
    for lat, lon, names in timed_stops(feed, today):
        yield lat, lon, set(names)


def convert(path, today):
    """Validate one archive in isolation. Never overwrite a good cache on a parsing error."""
    target = path.with_suffix(".json.gz")
    if target.exists() and target.stat().st_mtime >= path.stat().st_mtime:
        return None
    try:
        with zipfile.ZipFile(path) as feed:
            points = list(timed_stops(feed, today))
        tmp = target.with_suffix(".part")
        with gzip.open(tmp, "wt", encoding="utf8") as out:
            json.dump([today, points], out, separators=(",", ":"))
        tmp.replace(target)
    except Exception as exc:
        return type(exc).__name__


class Transit:
    def __init__(self):
        self.cells = defaultdict(dict)
        self.feeds = []
        self.regions = {}
        self.providers = defaultdict(list)

    def add(self, points, provider=None):
        for lat, lon, names in points:
            if provider is not None:
                self.providers[lat, lon].append(provider)
            cell = self.cells[math.floor(lat * 100), math.floor(lon * 100)]
            cell.setdefault((lat, lon), set()).update(names)

    def nearest(self, lat, lon):
        """Call once per trail record. Credit every feed sharing the nearest stop."""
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
                        best = meters, names, (a, b)
        if best:
            for i in set(self.providers.get(best[2], ())):
                self.feeds[i]["matches"] += 1
            return {"meters": round(best[0]), "routes": ", ".join(sorted(best[1]))}

    def record(self, code, count, matches):
        self.regions[code] = {"trails": count, "matches": matches}

    def report(self, target):
        # Multiple reporters can point to the same service. List every NTD ID
        # beside its feed, never sum shared stops as separate agencies.
        target.parent.mkdir(parents=True, exist_ok=True)
        data = {"as_of": date.today().isoformat(), "states": self.regions,
                "feeds": sorted(self.feeds, key=lambda row: row["id"])}
        target.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf8")
        print(f"Transit: {sum(s['matches'] for s in self.regions.values())} matches in "
              f"{len(self.regions)} catalogs. Coverage: {target}")


def current_points(data, today):
    stamp, points = json.loads(gzip.decompress(data))
    age = datetime.strptime(today, "%Y%m%d") - datetime.strptime(stamp, "%Y%m%d")
    if not timedelta() <= age <= timedelta(days=45):
        raise ValueError("stale snapshot")
    for lat, lon, routes in points:
        names = {name for name, end in routes.items() if end >= today}
        if names:
            yield lat, lon, names


def restore(bundle, today):
    """Use last month's validated stops if the national directory itself is down."""
    index = Transit()
    try:
        with zipfile.ZipFile(bundle) as prior:
            for row in json.loads(prior.read("feeds.json")):
                name = row["id"] + ".json.gz"
                if name not in prior.NameToInfo:
                    index.feeds.append(row)
                    continue
                try:
                    points = list(current_points(prior.read(name), today))
                except ValueError:
                    points = []
                index.add(points, len(index.feeds))
                row.update(status="cached" if points else "unavailable", stops=len(points),
                           matches=0, error="directory unavailable")
                index.feeds.append(row)
    except (KeyError, zipfile.BadZipFile, OSError) as exc:
        raise ValueError("No usable transit snapshot") from exc
    if not index.cells:
        raise ValueError("No unexpired transit stops")
    return index


def load(offline=False):
    # Build the same nationwide index even for a single state: an agency's
    # reporting address says little about which side of a border its stops serve.
    from trails import STATES
    today = date.today().strftime("%Y%m%d")
    index = Transit()
    if offline:
        from transit_feeds import discover
        links, missing = discover((WORK / "directory.csv").read_bytes(), STATES)
    else:
        try:
            links, missing = directory(STATES)
        except (OSError, ValueError, KeyError, csv.Error):
            print("NTD directory unavailable, trying last validated stops")
            return restore(WORK / "stops-v1.zip", today)
    for agency in sorted(missing):
        index.feeds.append({"id": "missing-" + agency[1], "agencies": [agency],
                            "status": "no HTTPS link", "stops": 0})
    if offline:
        log = WORK / "failures.json"
        failures = json.loads(log.read_text()) if log.exists() else {}
        sources = ((url, WORK / (key(url) + ".zip"), failures.get(key(url), "not downloaded")) for url in links)
    else:
        sources = downloads(links)
    # Workers return only a status. The large stop_times tables stay on disk.
    jobs = {}
    with ProcessPoolExecutor(max_workers=4, mp_context=get_context("spawn")) as pool:
        for url, path, error in sources:
            if path and path.exists():
                jobs[url] = pool.submit(convert, path, today)
            else:
                jobs[url] = error
    # Cache only validated transit rows, never agency URLs or original archives.
    # One bundle avoids thousands of R2 operations on the monthly build machine.
    bundle = WORK / "stops-v1.zip"
    tmp = WORK / "stops-v1.tmp"
    previous = None
    if bundle.exists():
        try:
            previous = zipfile.ZipFile(bundle)
        except zipfile.BadZipFile:
            print("Transit: invalid previous snapshot")
    try:
        with zipfile.ZipFile(tmp, "w") as out:
            for url in sorted(jobs):
                job = jobs[url]
                failure = job if isinstance(job, str) else job.result()
                name = key(url) + ".json.gz"
                local = WORK / name
                points = []
                status = "unavailable"
                try:
                    data = local.read_bytes() if local.exists() else previous.read(name) if previous else None
                    if data:
                        points = list(current_points(data, today))
                        index.add(points, len(index.feeds))
                        status = "cached" if failure else "loaded"
                        out.writestr(name, data)
                except (OSError, KeyError, ValueError, zipfile.BadZipFile) as exc:
                    failure = failure or type(exc).__name__
                index.feeds.append({"id": key(url), "agencies": sorted(links[url]),
                                    "status": status, "error": failure, "stops": len(points), "matches": 0})
            out.writestr("feeds.json", json.dumps(index.feeds))
    finally:
        if previous:
            previous.close()
    if not index.cells:
        raise ValueError("No usable national transit stops")
    tmp.replace(bundle)
    return index


def preview(index, folder, target):
    """Generate a debug-only bridge for already published state files."""
    from trails import STATES
    target.parent.mkdir(parents=True, exist_ok=True)
    seen = set()
    with target.open("w", encoding="utf8", newline="") as out:
        for code in STATES:
            with gzip.open(folder / (code + ".ndjson.gz")) as source:
                count = json.loads(next(source))["count"]
                total = 0
                for _ in range(count):
                    trail = json.loads(next(source))
                    lat, lon = map(float, trail["start"])
                    match = index.nearest(lat, lon)
                    if match:
                        total += 1
                        identity = f"{trail['id']}/{lat}/{lon}"
                        if identity not in seen:
                            print(identity, match["meters"], match["routes"], sep="\t", file=out)
                            seen.add(identity)
                index.record(code, count, total)
                print(code, total, "/", count)


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("target", type=Path)
    parser.add_argument("--offline", action="store_true", help="Use locally downloaded archives")
    parser.add_argument("--report", type=Path, default=WORK / "coverage.json")
    args = parser.parse_args()
    transit = load(args.offline)
    preview(transit, args.folder, args.target)
    transit.report(args.report)
