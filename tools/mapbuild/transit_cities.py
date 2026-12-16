"""D07A city audit. Rank by Census place population, then verify actual trail starts and service."""
import argparse
import csv
import gzip
import json
import zipfile
from collections import defaultdict
from datetime import date
from pathlib import Path

import shapefile
import shapely

from trails import STATES
from transit import restore
from transit_feeds import WORK, fetch

POP = "https://www2.census.gov/programs-surveys/popest/datasets/2020-2025/cities/totals/sub-est2025.csv"
SHAPES = "https://www2.census.gov/geo/tiger/GENZ2025/shp/cb_2025_us_place_500k.zip"


def census(url):
    path = WORK / url.split("/")[-1]
    if not path.exists():
        tmp = path.with_suffix(".part")
        fetch(url, tmp, 128 << 20)
        tmp.replace(path)
    return path


def places():
    with census(POP).open(encoding="latin1", newline="") as source:
        population = {r["STATE"] + r["PLACE"]: int(r["POPESTIMATE2025"])
                      for r in csv.DictReader(source) if r["SUMLEV"] == "162"}
    # Hawaii has no incorporated cities. The annual file includes only Urban Honolulu.
    # Hawaii State Data Book, table 1.12, 2020 CDPs, by size.
    population.update({"1571550": 350964, "1506290": 50922, "1514650": 44186,
                       "1562600": 45295, "1579700": 43485})
    reader = shapefile.Reader(str(census(SHAPES)))
    ranked = defaultdict(list)
    for r in reader.iterRecords():
        if r.GEOID in population:
            ranked[r.STUSPS].append((population[r.GEOID], r.NAME, r.oid))
    for code in STATES:
        for rank, (size, name, oid) in enumerate(sorted(ranked[code], reverse=True), 1):
            yield code, rank, name, size, reader, oid


def read_preview(apk):
    """Read exactly what ships in the debug APK for a pre-transit catalog."""
    with zipfile.ZipFile(apk) as z:
        lines = z.read("d07.tsv").decode("utf8").splitlines()
    preview = {}
    for line in lines:
        key, meters, routes = line.split("\t")
        preview[key] = {"meters": int(meters), "routes": routes}
    return preview


def catalog(path, preview):
    with gzip.open(path) as source:
        header = json.loads(next(source))
        for _ in range(header["count"]):
            row = json.loads(next(source))
            lat, lon = map(float, row["start"])
            service = row.get("transit")
            if "transit" not in header and not service:
                service = preview.get(f"{row['id']}/{lat}/{lon}")
            yield row["name"], row["id"], lat, lon, service


def target_count(code):
    return 1 if code == "DC" else 2


def audit(folder, index, preview):
    stops = [(lon, lat) for cell in index.cells.values() for lat, lon in cell]
    stop_tree = shapely.STRtree(shapely.points(stops))
    selected = defaultdict(int)
    missing = set()
    for code, rank, name, size, reader, oid in places():
        if code in missing or selected[code] >= target_count(code):
            continue
        if rank == 1:
            path = folder / (code + ".ndjson.gz")
            trails = list(catalog(path, preview)) if path.is_file() else []
            if not trails:
                print(f"{code}: missing or empty catalog")
                missing.add(code)
                continue
            starts = shapely.STRtree(shapely.points([(t[3], t[2]) for t in trails]))
        area = shapely.make_valid(shapely.geometry.shape(reader.shape(oid).__geo_interface__))
        count = len(stop_tree.query(area, predicate="covers"))
        hits = starts.query(area, predicate="covers")
        matches = []
        for i in hits:
            trail, tid, lat, lon, service = trails[i]
            if service and service.get("routes") and 0 <= service.get("meters", -1) <= 800:
                matches.append((trail.startswith("Unnamed"), service["meters"], trail, tid,
                                lat, lon, service["routes"]))
        chosen = bool(count and matches)
        selected[code] += int(chosen)
        example = min(matches)[1:] if matches else [""] * 6
        yield [code, rank, name, size, 2020 if code == "HI" else 2025, count, len(hits),
               len(matches), "yes" if chosen else "no", *example]


def report(folder, target, apk=None):
    index = restore(WORK / "stops-v1.zip", date.today().strftime("%Y%m%d"))
    preview = read_preview(apk) if apk else {}
    totals = defaultdict(int)
    with target.open("w", newline="", encoding="utf8") as out:
        writer = csv.writer(out, lineterminator="\n")
        writer.writerow("state rank city population year stops starts matches selected meters trail id lat lon routes".split())
        for row in audit(folder, index, preview):
            totals[row[0]] += int(row[8] == "yes")
            writer.writerow(row)
    gaps = [code for code in STATES if totals[code] < target_count(code)]
    print(f"Verified {sum(totals.values())}/101 cities. Report: {target}")
    if gaps:
        raise SystemExit("City coverage below target: " + ", ".join(gaps))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("target", type=Path)
    parser.add_argument("--apk", type=Path, help="Use packaged debug data for legacy state files")
    args = parser.parse_args()
    report(args.folder, args.target, args.apk)
