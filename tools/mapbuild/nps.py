"""SP2. National park visitor centers and campgrounds from the NPS API, compacted for monthly offline use.

    python tools/mapbuild/nps.py                 # fetches with NPS_API_KEY (or DEMO_KEY), writes work/nps/places-v1.db.gz
    python tools/mapbuild/nps.py --reuse         # rebuilds from the JSON saved in work/nps/ (no network)
    python tools/mapbuild/nps.py --publish       # ... then checks it against the published copy and uploads it to R2

The key comes from the NPS_API_KEY environment variable and is never printed or written to the output.
Campgrounds also on Recreation.gov are matched to the RIDB catalog (R1) here, so the app shows one marker.
No photos, descriptions longer than a sentence or two, or visitor data are kept.
"""
import argparse
import datetime
import gzip
import json
import os
import re
import sqlite3
import sys
import time
from math import cos, radians, sqrt
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, urlopen

HERE = Path(__file__).resolve().parent
WORK = HERE / "work" / "nps"
API = "https://developer.nps.gov/api/v1/"
KEY = "nps/places-v1.db.gz"
RIDB_KEY = "ridb/places-v1.db.gz"
BUNDLED_RIDB = HERE.parents[1] / "core" / "data" / "src" / "main" / "assets" / "ridb-v1.bin"
DAYS = ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
# Words that say what a place is rather than which one it is.
GENERIC = {"campground", "campgrounds", "camp", "cg", "the", "of", "and", "at", "area", "nps", "overnight", "public", "use"}


def fetch(endpoint: str, key: str) -> list:
    """Every record of one endpoint, a page at a time."""
    found, start = [], 0
    while True:
        url = API + endpoint + "?" + urlencode({"limit": 500, "start": start})
        request = Request(url, headers={"X-Api-Key": key, "User-Agent": "RidgelineGPS-nps-build/1.0"})
        for attempt in range(4):
            try:
                with urlopen(request, timeout=180) as response:
                    page = json.load(response)
                break
            except OSError:
                if attempt == 3:
                    raise
                time.sleep(30 * (attempt + 1))
        data = page.get("data", [])
        found += data
        start += len(data)
        if not data or start >= int(page.get("total", 0)):
            return found


def inside(lat: float, lon: float) -> bool:
    # The fifty states, Puerto Rico and the Virgin Islands, Guam and American Samoa; no zero placeholders.
    return (17 <= lat <= 72 and -180 <= lon <= -64) or (51 <= lat <= 55 and 170 <= lon <= 180) \
        or (13 <= lat <= 16 and 144 <= lon <= 146) or (-15 <= lat <= -14 and -171 <= lon <= -168)


def point(row):
    try:
        lat, lon = float(row.get("latitude")), float(row.get("longitude"))
    except (TypeError, ValueError):
        return None
    if inside(lat, lon):
        return lat, lon
    # A few records drop the minus sign from the longitude (Washington, D.C. at 77.0 east).
    if lon > 0 and inside(lat, -lon):
        return lat, -lon


def clean(value) -> str:
    return " ".join(str(value or "").split())


def link(value: str) -> str:
    value = clean(value)
    if not re.match(r"^https?://[^\s/]+\.[^\s]+$", value, re.I):
        return ""
    # Government sites all serve https; an http link would be blocked by the app's network rules.
    return re.sub(r"^http://", "https://", value, flags=re.I)


def phone(contacts) -> str:
    for number in (contacts or {}).get("phoneNumbers", []):
        if number.get("type", "Voice") not in ("Voice", ""):
            continue
        digits = re.sub(r"\D", "", number.get("phoneNumber", ""))
        if len(digits) == 11 and digits.startswith("1"):
            digits = digits[1:]
        if len(digits) == 10:
            extension = clean(number.get("extension"))
            text = f"({digits[:3]}) {digits[3:6]}-{digits[6:]}"
            return text + (f" ext. {extension}" if extension.isdigit() else "")
    return ""


def hours(blocks) -> str:
    """One line per set of hours: its name, then Monday to Sunday, tab separated."""
    lines = []
    for block in blocks or []:
        standard = block.get("standardHours") or {}
        days = [clean(standard.get(day)) for day in DAYS]
        if any(days):
            lines.append("\t".join([clean(block.get("name"))] + days))
    return "\n".join(lines)


def closures(blocks, today: str) -> str:
    """Dated exceptions not yet over: start, end, name and the hours that day (Closed when none are given)."""
    lines = set()
    for block in blocks or []:
        for exception in block.get("exceptions") or []:
            start, end = clean(exception.get("startDate")), clean(exception.get("endDate"))
            if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", start) or not re.fullmatch(r"\d{4}-\d{2}-\d{2}", end):
                continue
            if end < today:
                continue
            values = sorted({clean(v) for v in (exception.get("exceptionHours") or {}).values() if clean(v)})
            when = "Closed" if not values or values == ["Closed"] else ", ".join(v for v in values if v != "Closed")
            lines.add("\t".join([start, end, clean(exception.get("name")), when]))
    return "\n".join(sorted(lines))


def count(value) -> str:
    # Unknown stays unknown: only a plain number is kept.
    value = clean(value)
    return value if value.isdigit() else ""


def amenity(value) -> str:
    if isinstance(value, list):
        return ", ".join(part.strip() for part in ",".join(clean(v) for v in value).split(",") if part.strip())
    return clean(value)


def fees(rows) -> str:
    lines = []
    for row in rows or []:
        cost = clean(row.get("cost"))
        try:
            cost = f"${float(cost):,.2f}"
        except ValueError:
            continue
        lines.append(cost + "\t" + clean(row.get("title")))
    return "\n".join(lines)


def words(name: str) -> set:
    # Bracketed notes such as "(CO)" or "(HBO)" are labels, not names.
    return {w for w in re.findall(r"[a-z0-9]+", re.sub(r"\([^)]*\)", " ", name.lower())) if w not in GENERIC}


def similar(a: str, b: str, park: str = "") -> bool:
    x, y = words(a), words(b)
    if not x or not y:
        return False
    # Recreation.gov often adds the park's name: "Rocky Mountain National Park Moraine Park Campground".
    if x <= y and y - x <= words(park) or y <= x and x - y <= words(park):
        return True
    # Otherwise the same words: "Cottonwood Cove Campground" is not "Cottonwood Cove RV Park",
    # "Rio Grande Village RV" is not the campground, and a horse camp is not its namesake.
    return x == y


def metres(a, b) -> float:
    dy = (a[0] - b[0]) * 111_195
    dx = (a[1] - b[1]) * 111_195 * cos(radians(a[0]))
    return sqrt(dx * dx + dy * dy)


def ridb_campgrounds(path: Path) -> dict:
    """Recreation.gov campground id -> (name, (lat, lon)) from the R1 catalog."""
    db = sqlite3.connect(":memory:")
    db.deserialize(gzip.decompress(path.read_bytes()))
    rows = db.execute("SELECT f.id, f.name, p.lat, p.lon FROM places p JOIN facilities f ON f.id = p.facility "
                      "WHERE p.id LIKE 'c%'").fetchall()
    db.close()
    return {fid: (name, (lat, lon)) for fid, name, lat, lon in rows}


def ridb_match(row, pos, ridb: dict, park: str = ""):
    """The Recreation.gov campground this is, by its booking link or else by place and name."""
    found = re.search(r"recreation\.gov/camping/campgrounds/(\d+)", row.get("reservationUrl") or "")
    if found and int(found.group(1)) in ridb:
        return int(found.group(1))
    near = [(metres(pos, p), fid) for fid, (name, p) in ridb.items()
            if abs(p[0] - pos[0]) < 0.01 and abs(p[1] - pos[1]) < 0.015 and similar(row.get("name", ""), name, park)]
    near = [(d, fid) for d, fid in near if d <= 800]
    return min(near)[1] if near else None


def build(visitor_centers: list, campgrounds: list, parks: list, ridb: dict, target: Path, today: str) -> dict:
    names = {clean(p.get("parkCode")).lower(): clean(p.get("fullName")) for p in parks}
    with sqlite3.connect(":memory:") as db:
        db.executescript("""
            PRAGMA user_version=1;
            CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
            CREATE TABLE places(id TEXT PRIMARY KEY, lat REAL, lon REAL, name TEXT, park TEXT, park_name TEXT,
                                url TEXT, phone TEXT, hours TEXT, closures TEXT, season TEXT,
                                reservable TEXT, first_come TEXT, fees TEXT, water TEXT, toilets TEXT,
                                showers TEXT, lockers TEXT, cell TEXT, booking TEXT, ridb INTEGER);
        """)
        db.execute("INSERT INTO meta VALUES('collected', ?)", (today,))
        skipped = 0
        for kind, rows in (("v", visitor_centers), ("c", campgrounds)):
            for r in rows:
                pos = point(r)
                ident = clean(r.get("id"))
                if not pos or not re.fullmatch(r"[0-9A-Fa-f-]{36}", ident) or not clean(r.get("name")):
                    skipped += 1
                    continue
                park = clean(r.get("parkCode")).lower()
                blocks = r.get("operatingHours") or []
                a = r.get("amenities") or {}
                camp = kind == "c"
                season = clean(blocks[0].get("description"))[:400] if camp and blocks else ""
                db.execute("INSERT OR REPLACE INTO places VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", (
                    kind + ident.lower(), *pos, clean(r.get("name")), park, names.get(park, ""),
                    link(r.get("url")), phone(r.get("contacts")),
                    "" if camp else hours(blocks), closures(blocks, today), season,
                    count(r.get("numberOfSitesReservable")) if camp else "",
                    count(r.get("numberOfSitesFirstComeFirstServe")) if camp else "",
                    fees(r.get("fees")) if camp else "",
                    amenity(a.get("potableWater")) if camp else "", amenity(a.get("toilets")) if camp else "",
                    amenity(a.get("showers")) if camp else "", amenity(a.get("foodStorageLockers")) if camp else "",
                    amenity(a.get("cellPhoneReception")) if camp else "",
                    link(r.get("reservationUrl")) if camp else "",
                    ridb_match(r, pos, ridb, names.get(park, "")) if camp else None))
        db.execute("CREATE INDEX nearby ON places(lat, lon)")
        counts = dict(db.execute("SELECT substr(id,1,1), count(*) FROM places GROUP BY 1"))
        counts["matched"] = db.execute("SELECT count(*) FROM places WHERE ridb IS NOT NULL").fetchone()[0]
        counts["skipped"] = skipped
        if not counts.get("v") or not counts.get("c"):
            raise ValueError("Incomplete NPS data")
        db.commit()
        temporary = target.with_suffix(".tmp")
        with gzip.open(temporary, "wb") as out:
            out.write(db.serialize())
        temporary.replace(target)
    return counts


def counts_of(data: bytes) -> dict:
    with sqlite3.connect(":memory:") as db:
        db.deserialize(gzip.decompress(data))
        if db.execute("PRAGMA quick_check").fetchone() != ("ok",):
            raise ValueError("Invalid catalog")
        return dict(db.execute("SELECT substr(id,1,1), count(*) FROM places GROUP BY 1"))


def check(new: dict, old: dict | None) -> None:
    """Keep the last good file: refuse a run that is small or shrank against what phones already have."""
    if new.get("v", 0) < 400 or new.get("c", 0) < 400:
        raise ValueError(f"Review unexpectedly low NPS counts before publishing: {new}")
    for kind in "vc":
        if old and new.get(kind, 0) < 0.9 * old.get(kind, 0):
            raise ValueError(f"NPS counts shrank from {old} to {new}; not publishing")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--reuse", action="store_true", help="rebuild from the saved JSON")
    parser.add_argument("--publish", action="store_true", help="upload to R2 after the checks")
    parser.add_argument("--ridb", type=Path, help="R1 catalog to match against (default: R2 when publishing, else the bundled copy)")
    args = parser.parse_args()
    WORK.mkdir(parents=True, exist_ok=True)
    sources = {"visitorcenters": WORK / "visitorcenters.json", "campgrounds": WORK / "campgrounds.json", "parks": WORK / "parks.json"}
    if not args.reuse:
        key = os.environ.get("NPS_API_KEY") or ("" if args.publish else "DEMO_KEY")
        if not key:
            sys.exit("Set NPS_API_KEY to publish (DEMO_KEY allows only a few requests an hour)")
        for endpoint, path in sources.items():
            path.write_text(json.dumps(fetch(endpoint, key)), encoding="utf-8")
    loaded = {endpoint: json.loads(path.read_text(encoding="utf-8")) for endpoint, path in sources.items()}
    client = config = None
    ridb_path = args.ridb or BUNDLED_RIDB
    if args.publish:
        from publish import client as r2_client, settings
        config = settings()
        client = r2_client(config)
        if not args.ridb:
            from botocore.exceptions import ClientError
            try:
                client.download_file(config["R2_BUCKET"], RIDB_KEY, str(WORK / "ridb.db.gz"))
                ridb_path = WORK / "ridb.db.gz"
            except ClientError as error:
                # Before the first Recreation.gov run, match against the copy the app ships.
                print("Recreation.gov catalog not on R2 yet, using the bundled copy:", error)
    target = WORK / "places-v1.db.gz"
    today = datetime.date.today().isoformat()
    counts = build(loaded["visitorcenters"], loaded["campgrounds"], loaded["parks"], ridb_campgrounds(ridb_path), target, today)
    print("Visitor centers (v), campgrounds (c), matched to Recreation.gov, skipped:", counts)
    if args.publish:
        try:
            old = counts_of(client.get_object(Bucket=config["R2_BUCKET"], Key=KEY)["Body"].read())
        except client.exceptions.NoSuchKey:
            old = None
        check(counts_of(target.read_bytes()), old)
        client.upload_file(str(target), config["R2_BUCKET"], KEY, ExtraArgs={
            "ContentType": "application/gzip", "CacheControl": "public, max-age=86400"})
        print("Published", KEY)


if __name__ == "__main__":
    main()
