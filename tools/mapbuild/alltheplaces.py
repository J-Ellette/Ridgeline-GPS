"""All the Places (CC0) resupply hours and shops for the monthly trail build (Session SP3).

Only selected US spiders are read. The latest completed run is preferred; an empty or much smaller
spider keeps its last good copy, or searches recent completed runs when there is no local copy.
"""
from __future__ import annotations

import argparse
import bisect
import datetime
import json
import re
import sqlite3
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
WORK = HERE / "work" / "alltheplaces"
API = "https://alltheplaces-data.openaddresses.io/runs"
UA = "RidgelineGPS-build/1.0"
SOURCE = "All the Places"
STATES = set("AL AK AZ AR CA CO CT DE DC FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS MO MT NE NV NH NJ NM NY NC ND OH OK OR PA RI SC SD TN TX UT VT VA WA WV WI WY".split())

# A spider can publish a partial run with a successful HTTP status (Walmart 95 vs 4,037, Publix 108 vs 1,459).
CHAINS = {
    "usps": ("POST_OFFICE", 25000),
    "dollar_general": ("CONVENIENCE_STORE", 18000),
    "walmart_us": ("GROCERY", 2500),
    "safeway": ("GROCERY", 700),
    "kroger_us": ("GROCERY", 1500),
    "albertsons": ("GROCERY", 900),
    "publix_us": ("GROCERY", 1000),
    "food_lion_us": ("GROCERY", 800),
    "giant_food_stores": ("GROCERY", 100),
    "giant_food_us": ("GROCERY", 100),
    "giant_eagle_us": ("GROCERY", 150),
    "trader_joes_us": ("GROCERY", 400),
    "whole_foods": ("GROCERY", 300),
    "rei_us": ("OUTFITTER", 100),
    "loves_us": ("GAS_STATION", 400),
    "pilot_flying_j": ("GAS_STATION", 400),
}
SHOP = {"supermarket", "grocery", "greengrocer"}
WALMART_SHOP = SHOP | {"department_store"}
DAY = re.compile(r"\b(?:Mo|Tu|We|Th|Fr|Sa|Su)\b")
DATE = re.compile(r"\b\d{4}-\d{2}-\d{2}\b|\bPH\b")


def log(*args):
    print(*args, file=sys.stderr, flush=True)


def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=120) as response:
        return json.load(response)


def latest():
    return get(f"{API}/latest.json")


def history():
    return get(f"{API}/history.json")


def spider_url(run, spider):
    output = run.get("output_url")
    base = output.rsplit("/", 1)[0] if output else f"https://alltheplaces-data.openaddresses.io/runs/{run['run_id']}"
    return f"{base}/output/{spider}.geojson"


def older_runs(latest, limit=8):
    runs = history()
    cutoff = latest.get("start_time") or ""
    return sorted((r for r in runs if r.get("run_id") != latest["run_id"] and r.get("start_time", "") < cutoff
                   and r.get("end_time") is not None), key=lambda r: r["start_time"], reverse=True)[:limit]


def category(spider, p):
    if spider == "usps":
        return "POST_OFFICE" if p.get("amenity") == "post_office" else None
    if spider == "dollar_general":
        return "CONVENIENCE_STORE" if p.get("shop") in ("variety_store", "convenience", "general") else None
    if spider == "walmart_us":
        return "GROCERY" if p.get("shop") in WALMART_SHOP else None
    if spider == "rei_us":
        return "OUTFITTER" if p.get("shop") in ("outdoor", "mountaineering") else None
    if spider in ("loves_us", "pilot_flying_j"):
        return "GAS_STATION" if p.get("amenity") == "fuel" or p.get("highway") == "services" else None
    return "GROCERY" if p.get("shop") in SHOP else None


def us(p):
    country = str(p.get("addr:country") or "").upper()
    state = str(p.get("addr:state") or "").upper()
    return country == "US" or (not country and state in STATES)


def regular_hours(value):
    value = str(value or "").strip()
    return value if value and (not DATE.search(value) or DAY.search(value)) else ""


def normalize(spider, feature, collected):
    p = feature.get("properties") or {}
    g = feature.get("geometry") or {}
    coords = g.get("coordinates")
    if not us(p) or p.get("end_date") or g.get("type") != "Point" or not coords or len(coords) < 2:
        return None
    cat = category(spider, p)
    if not cat:
        return None
    lon, lat = coords[:2]
    if not isinstance(lon, (int, float)) or not isinstance(lat, (int, float)) or not (-180 <= lon <= 180 and -90 <= lat <= 90):
        return None
    name = p.get("name") or p.get("brand") or p.get("branch") or ""
    if spider == "usps":
        name = p.get("branch") or p.get("name") or "United States Postal Service"
        if "post office" not in name.lower() and "postal service" not in name.lower() and "usps" not in name.lower():
            name = f"{name.title()} Post Office"
    if not name:
        return None
    tags = {"data_source": SOURCE}
    hours = regular_hours(p.get("opening_hours"))
    if hours:
        tags.update({"opening_hours": hours, "hours_source": SOURCE, "hours_collected": collected})
    for key, target in (("shower", "showers"), ("laundry", "laundry")):
        value = p.get(key)
        if value in ("yes", "no"):
            tags[target] = value
            tags["amenities_source"] = SOURCE
    for key in ("phone", "website"):
        if p.get(key):
            tags[key] = str(p[key])
    ref = p.get("@place_id") or p.get("ref") or feature.get("id")
    return {"id": f"atp:{spider}:{ref}" if ref else f"atp:{spider}:{lon}:{lat}",
            "category": cat, "name": name, "lon": float(lon), "lat": float(lat), "tags": tags}


def read_spider(run, spider):
    data = get(spider_url(run, spider))
    features = data["features"] if isinstance(data, dict) and "features" in data else data if isinstance(data, list) else []
    collected = (data.get("dataset_attributes", {}).get("spider:collection_time") or run.get("end_time") or run.get("start_time") or "")[:10]
    places = [p for f in features if (p := normalize(spider, f, collected))]
    return places, collected


def cached(spider):
    path = WORK / f"{spider}.json"
    if not path.exists():
        return None
    return json.loads(path.read_text(encoding="utf-8"))


def save(spider, data):
    WORK.mkdir(parents=True, exist_ok=True)
    path = WORK / f"{spider}.json"
    part = path.with_suffix(".part")
    part.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    part.replace(path)


def refresh(chains=CHAINS, force=False):
    try:
        current = latest_run = latest()
    except (OSError, ValueError) as e:
        saved = {spider: old for spider in chains if (old := cached(spider))}
        if not saved:
            raise
        log(f"All the Places run metadata unavailable ({type(e).__name__}: {e}); using {len(saved)} cached chains")
        return saved
    runs = None
    result = {}
    for spider, (_, minimum) in chains.items():
        old = cached(spider)
        if old and not force and latest_run["run_id"] in (old.get("run"), old.get("checked_run")):
            result[spider] = old
            continue
        try:
            places, collected = read_spider(latest_run, spider)
        except (OSError, ValueError, KeyError) as e:
            log(f"{spider}: {type(e).__name__}: {e}; using last good copy if present")
            places, collected = [], ""
        if len(places) < minimum or (old and len(places) < len(old["places"]) * 0.8):
            log(f"{spider}: {len(places)} is empty or much smaller (minimum {minimum}, previous {len(old['places']) if old else 0})")
            if old:
                old = {**old, "checked_run": latest_run["run_id"]}
                save(spider, old)
                result[spider] = old
                continue
            if runs is None:
                try:
                    runs = older_runs(latest_run)
                except (OSError, ValueError) as e:
                    log(f"All the Places history unavailable ({type(e).__name__}: {e})")
                    runs = []
            for run in runs:
                try:
                    prior, date = read_spider(run, spider)
                except (OSError, ValueError, KeyError) as e:
                    log(f"{spider}: {run['run_id']} unavailable ({type(e).__name__})")
                    continue
                if len(prior) >= minimum:
                    places, collected, current = prior, date, run
                    log(f"{spider}: using {run['run_id']} ({len(places)} places)")
                    break
        if len(places) < minimum:
            if old:
                result[spider] = old
            else:
                log(f"{spider}: no usable copy; leaving it out")
            continue
        if old:
            prior = {p["id"]: p for p in old["places"]}
            for place in places:
                previous = prior.get(place["id"])
                if previous and not place["tags"].get("opening_hours") and previous["tags"].get("opening_hours"):
                    place["tags"].update({k: previous["tags"][k] for k in ("opening_hours", "hours_source", "hours_collected") if k in previous["tags"]})
        data = {"run": current["run_id"], "checked_run": latest_run["run_id"], "collected": collected, "places": places}
        save(spider, data)
        result[spider] = data
        current = latest_run
    return result


def row(pid, cat, name, lon, lat, tags):
    return {"id": pid, "category": cat, "name": name, "lon": lon, "lat": lat,
            "tags": json.loads(tags) if isinstance(tags, str) else tags}


def merge(existing, places):
    """Enrich OSM/Overture places and add ATP-only shops, using D04's kind/name/distance rules."""
    import overture as O
    grid = O._Grid()
    for p in existing:
        grid.add(p["lon"], p["lat"], p)
    out = [dict(p, tags=dict(p.get("tags") or {})) for p in existing]
    by_id = {p["id"]: p for p in out}
    added = []
    matched = []
    for p in sorted(places, key=lambda p: (p["name"], p["id"])):
        nearby = list(grid.near(p["lon"], p["lat"]))
        candidates = []
        for old in nearby:
            if old["category"] not in O.SAME_KIND.get(p["category"], {p["category"]}):
                continue
            d = O.metres(p["lon"], p["lat"], old["lon"], old["lat"])
            if d <= O.SAME_M or (d <= O.NAME_M and O.same_name(p["name"], old["name"])):
                candidates.append((d, old))
        if candidates:
            _, old = min(candidates, key=lambda x: (not x[1]["id"].startswith(("n", "w")), not bool(x[1].get("tags", {}).get("opening_hours")), x[0]))
            matched.append((p, old))
            tags = by_id[old["id"]]["tags"]
            if p["tags"].get("opening_hours") and not tags.get("opening_hours"):
                tags.update({k: p["tags"][k] for k in ("opening_hours", "hours_source", "hours_collected") if k in p["tags"]})
            for k in ("showers", "laundry"):
                old_key = "shower" if k == "showers" else k
                if p["tags"].get(k) and not tags.get(k) and not tags.get(old_key):
                    tags[k] = p["tags"][k]
                    tags["amenities_source"] = SOURCE
            continue
        if O._duplicate(p, [(q["category"], q["name"], q["lon"], q["lat"]) for q in added if q["category"] in O.SAME_KIND.get(p["category"], {p["category"]})]):
            continue
        added.append(p)
    return out, added, matched


class AllThePlaces:
    def __init__(self, data=None):
        self.data = data if data is not None else refresh()
        self.places = [p for d in self.data.values() for p in d["places"]]
        self.by_lat = sorted(self.places, key=lambda p: p["lat"])
        self.lats = [p["lat"] for p in self.by_lat]

    def near(self, w, s, e, n):
        return [p for p in self.by_lat[bisect.bisect_left(self.lats, s):bisect.bisect_right(self.lats, n)]
                if w <= p["lon"] <= e]


def audit(store, source, state=None, overture=None):
    db = sqlite3.connect(store)
    rows = [row(*r) for r in db.execute("SELECT id,category,name,lon,lat,tags FROM pois")]
    if state:
        import trails
        polygon = trails.state_names()[state.upper()][1]
        import shapely
        rows = [r for r in rows if polygon.contains(shapely.Point(r["lon"], r["lat"]))]
    if overture:
        import overture as O
        ov = O.Overture(overture)
        w, s, e, n = polygon.bounds if state else (-180, -90, 180, 90)
        places = [p for p in ov.places(w, s, e, n) if not state or polygon.contains(shapely.Point(p["lon"], p["lat"]))]
        osm = [(r["category"], r["name"], r["lon"], r["lat"]) for r in rows]
        rows += O.compare(places, osm)["added"]
    for spider, data in source.data.items():
        places = data["places"]
        if state:
            places = [p for p in places if polygon.contains(shapely.Point(p["lon"], p["lat"]))]
        _, added, matched = merge(rows, places)
        hours = sum(bool(old["tags"].get("opening_hours")) for _, old in matched)
        log(f"{spider}: {len(places)} ATP, {len(matched)} matched {'OSM/Overture' if overture else 'OSM'} ({hours} already have hours), {len(added)} absent")
        if spider == "dollar_general" and overture:
            for p in added[:8]:
                log(f"  missing Dollar General: {p['name']} {p['lat']:.5f},{p['lon']:.5f}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--refresh", action="store_true")
    parser.add_argument("--audit", type=Path)
    parser.add_argument("--state")
    parser.add_argument("--overture-store", type=Path)
    args = parser.parse_args()
    source = AllThePlaces(refresh(force=args.refresh))
    if args.audit:
        audit(args.audit, source, args.state, args.overture_store)
    for spider, data in source.data.items():
        log(f"{spider}: {len(data['places'])} ({data['run']}, {data['collected']})")


if __name__ == "__main__":
    main()
