"""Read-only Guardian ArcGIS checks. Run with Python 3.11+ from any directory."""
import concurrent.futures
import datetime as dt
import json
import re
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
ANDROID = HERE.parents[1] / "core/data/src/main/java/com/jamesellette/trailmaster/core/data/guardian"
ENTRY = re.compile(
    r'LocalFeed\("([\w-]+)", "[^"]+", Codes\.(\w+), ([-.,\d ]+),\s*'
    r'"([a-f0-9]{32})", "(\d*)", "(\w+)", "([a-f0-9]{8,32})"\)'
)


def registry():
    local = (ANDROID / "LocalFeed.kt").read_text(encoding="utf8")
    sources = (ANDROID / "GuardianSources.kt").read_text(encoding="utf8")
    entries = ENTRY.findall(local)
    if not entries or len(entries) != local.count('LocalFeed("'):
        raise ValueError("Review LocalFeed.kt format before running the audit")
    fields = re.findall(r'nearby\(urls\.(localOverrides|oregon|california)[^,]*, area,\s*"([^"]+)",\s*"([^"]+)"', sources)
    queries = {name: (where, columns) for name, where, columns in fields}
    for key, codes, bounds, item, host, org, view in entries:
        west, east, south, north = map(float, bounds.split(","))
        url = (f"https://services{host}.arcgis.com/{org}/arcgis/rest/services/"
               f"NoticesAndEvacuations_public_{view}/FeatureServer/0")
        yield key, codes, url, item, (west, south, east, north), *queries["localOverrides"]
    for key, box in [("oregon", (-124.8, 41.98, -116.4, 46.4)),
                     ("california", (-124.5, 32.5, -114.1, 42.01))]:
        url = re.search(rf'val {key}: String = "(https://services.arcgis.com/[\w/]+?)/query"', sources)[1]
        yield key, key, url, None, box, *queries[key]


def fetch(url, **params):
    target = url + "?" + urllib.parse.urlencode({"f": "json", **params})
    for attempt in range(2):
        try:
            with urllib.request.urlopen(target, timeout=15) as response:
                data = json.loads(response.read(8_000_000))
            if "error" in data:
                raise ValueError(f"ArcGIS error {data['error'].get('code')}")
            return data
        except urllib.error.URLError:
            if attempt:
                raise
            time.sleep(2)


def domain(layer, key):
    field = {"oregon": "Fire_Evacuation_Level", "california": "STATUS"}.get(key, "evactype")
    status = next(f for f in layer["fields"] if f["name"] == field)
    values = (status.get("domain") or {}).get("codedValues", [])
    return {str(v["code"]): v["name"].strip() for v in values}



def validate_layer(key, layer, columns, expected):
    if layer.get("geometryType") != "esriGeometryPolygon":
        raise ValueError("expected polygon layer")
    fields = {f["name"]: f["type"] for f in layer["fields"]}
    missing = set(columns.split(",")) - fields.keys()
    if missing:
        raise ValueError("missing fields " + ", ".join(sorted(missing)))
    dates = {"oregon": ["last_edited_date"], "california": ["EDIT_DATE"]}
    for field in dates.get(key, ["dateissued", "startdate", "enddate", "EditDate"]):
        if fields[field] != "esriFieldTypeDate":
            raise ValueError(f"unexpected timestamp type for {field}")
    actual = domain(layer, key)
    changed = sorted(k for k in actual.keys() | expected.keys() if actual.get(k) != expected.get(k))
    if changed:
        raise ValueError("review changed status codes " + ", ".join(changed))


def validate_response(data, key, now):
    if data.get("exceededTransferLimit") or (data.get("properties") or {}).get("exceededTransferLimit"):
        raise ValueError("partial response")
    if data.get("type") != "FeatureCollection" or not isinstance(data.get("features"), list):
        raise ValueError("invalid GeoJSON collection")
    dates = {"oregon": "last_edited_date", "california": "EDIT_DATE"}
    stale = 0
    issues = 0
    for row in data["features"]:
        props = row["properties"]
        if (row.get("geometry") or {}).get("type") not in {"Polygon", "MultiPolygon"}:
            raise ValueError("missing incident polygon")
        edited = props.get(dates.get(key, "EditDate"))
        issued = props.get("dateissued") if key not in dates else edited
        if not all(isinstance(t, (int, float)) and 0 < t <= now for t in (edited, issued)) or issued > edited:
            issues += 1
        elif now - edited > 86400000:
            stale += 1
    return {"rows": len(data["features"]), "older_than_24h": stale, "invalid_times": issues}


def audit(row, codes, now):
    key, profile, url, item, bounds, where, columns = row
    try:
        if item:
            metadata = fetch("https://www.arcgis.com/sharing/rest/content/items/" + item)
            if metadata.get("url", "").rstrip("/") != url.removesuffix("/0"):
                raise ValueError("published service URL changed")
        validate_layer(key, fetch(url), columns, codes.get(key, codes[profile]))
        data = fetch(url + "/query", f="geojson", where=where, outFields=columns,
                     geometry=",".join(map(str, bounds)), geometryType="esriGeometryEnvelope",
                     inSR=4326, outSR=4326, spatialRel="esriSpatialRelIntersects",
                     returnGeometry="true", geometryPrecision=5)
        return {"source": key, **validate_response(data, key, now)}
    except (ValueError, KeyError, TypeError, AttributeError, StopIteration, OSError) as error:
        return {"source": key, "error": str(error) or type(error).__name__}


def main():
    rows = list(registry())
    if len({row[0] for row in rows}) != len(rows):
        raise ValueError("duplicate source identifier")
    codes = json.loads((HERE / "status-codes.json").read_text(encoding="utf8"))
    now = dt.datetime.now(dt.timezone.utc)
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        results = list(pool.map(lambda row: audit(row, codes, int(now.timestamp() * 1000)), rows))
    print(json.dumps({"started": now.isoformat(), "sources": results}, indent=2))
    return int(any("error" in r or r["invalid_times"] for r in results))


if __name__ == "__main__":
    sys.exit(main())
