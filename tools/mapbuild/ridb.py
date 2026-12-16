"""R1. Compact Recreation.gov's daily RIDB CSV export for monthly offline use."""
import argparse
import csv
import gzip
import html
import io
import re
import shutil
import sqlite3
import zipfile
from collections import Counter, defaultdict
from pathlib import Path
from urllib.request import urlopen

WORK = Path(__file__).resolve().parent / "work" / "ridb"
URL = "https://ridb.recreation.gov/downloads/RIDBFullExport_V1_CSV.zip"
KEY = "ridb/places-v1.db.gz"


def rows(z, name):
    with z.open(name + "_API_v1.csv") as raw:
        yield from csv.DictReader(io.TextIOWrapper(raw, encoding="utf-8-sig", newline=""))


def text(value):
    value = re.sub(r"<(script|style|iframe)\b.*?</\1>", " ", value or "", flags=re.I | re.S)
    return " ".join(html.unescape(re.sub(r"<[^>]*>", " ", value)).split())


def point(row, prefix=""):
    try:
        lat, lon = float(row[prefix + "Latitude"]), float(row[prefix + "Longitude"])
    except (ValueError, TypeError):
        return None
    # Reject zero placeholders, flipped hemispheres and impossible coordinates.
    if (17 <= lat <= 72 and -180 <= lon <= -64) or (51 <= lat <= 55 and 170 <= lon <= 180):
        return lat, lon


def build(source, target):
    csv.field_size_limit(8 << 20)
    with zipfile.ZipFile(source) as z, sqlite3.connect(":memory:") as db:
        db.executescript("""
            PRAGMA user_version=1;
            CREATE TABLE facilities(id INTEGER PRIMARY KEY, name TEXT, agency TEXT, fee TEXT,
                                    stay TEXT, summary TEXT, reservable INTEGER);
            CREATE TABLE places(id TEXT PRIMARY KEY, facility INTEGER, lat REAL, lon REAL,
                                name TEXT, kind TEXT, note TEXT, zone TEXT, people TEXT, vehicles TEXT);
        """)
        orgs = {r["OrgID"]: text(r["OrgName"]) for r in rows(z, "Organizations")}
        agency = {r["EntityID"]: orgs.get(r["OrgID"], "") for r in rows(z, "OrgEntities")
                  if r["EntityType"] in ("Campground", "Permit")}
        facilities = {r["FacilityID"]: r for r in rows(z, "Facilities")
                      if r["FacilityTypeDescription"] in ("Campground", "Permit")
                      and r["Enabled"].lower() == "true" and r["FacilityID"].isdigit()
                      and "(OLD)" not in r["FacilityName"].upper()}
        limits = defaultdict(dict)
        for r in rows(z, "CampsiteAttributes"):
            if r["AttributeName"] in ("Max Num of People", "Max Num of Vehicles"):
                limits[r["EntityID"]][r["AttributeName"]] = text(r["AttributeValue"])
        groups = defaultdict(Counter)
        for r in rows(z, "Campsites"):
            fid, sid = r["FacilityID"], r["CampsiteID"]
            kind = text(r["CampsiteType"])
            if fid not in facilities or kind.upper() == "MANAGEMENT":
                continue
            groups[fid][kind] += 1
            pos = point(r, "Campsite")
            if pos and sid.isdigit():
                db.execute("INSERT INTO places VALUES(?,?,?,?,?,?,?,?,?,?)", (
                    "s" + sid, fid, *pos, text(r["CampsiteName"]), kind, text(r["Loop"]), "",
                    limits[sid].get("Max Num of People", ""), limits[sid].get("Max Num of Vehicles", "")))
        zones, notes = defaultdict(list), defaultdict(list)
        for r in rows(z, "PermitEntranceZones"):
            zones[r["PermitEntranceID"]].append(text(r["Zone"]))
        for r in rows(z, "PermitEntranceAttributes"):
            if r["AttributeName"] == "Important Information":
                notes[r["EntityID"]].append(text(r["AttributeValue"]))
        for r in rows(z, "PermitEntrances"):
            fid, eid = r["FacilityID"], r["PermitEntranceID"]
            pos = point(r)
            desc = text(r["PermitEntranceDescription"])
            if not pos or facilities.get(fid, {}).get("FacilityTypeDescription") != "Permit":
                continue
            if "EXIT ONLY" in desc.upper() or "EXIT ONLY" in r["PermitEntranceName"].upper():
                continue
            db.execute("INSERT INTO places VALUES(?,?,?,?,?,?,?,?,?,?)", (
                "p" + eid, fid, *pos, text(r["PermitEntranceName"]), text(r["PermitEntranceType"]),
                " ".join([desc] + notes[eid]).strip(), ", ".join(sorted(set(zones[eid]))), "", ""))
        for fid, r in facilities.items():
            summary = ", ".join(f"{n} × {k}" for k, n in groups[fid].most_common())
            if r["FacilityTypeDescription"] == "Permit":
                summary = text(r["FacilityDescription"])[:1200]
            db.execute("INSERT INTO facilities VALUES(?,?,?,?,?,?,?)", (
                fid, text(r["FacilityName"]), agency.get(fid) or orgs.get(r["ParentOrgID"], ""),
                text(r["FacilityUseFeeDescription"]), text(r["StayLimit"]), summary, int(r["Reservable"] == "true")))
            pos = point(r, "Facility")
            if pos and r["FacilityTypeDescription"] == "Campground":
                db.execute("INSERT INTO places VALUES(?,?,?,?,?,?,?,?,?,?)",
                           ("c" + fid, fid, *pos, "", "", "", "", "", ""))
        db.execute("CREATE INDEX nearby ON places(lat, lon)")
        counts = dict(db.execute("SELECT substr(id,1,1), count(*) FROM places GROUP BY 1"))
        if not all(counts.get(k) for k in "csp"):
            raise ValueError("Incomplete RIDB export")
        print("Mapped campgrounds, individual sites and permit entrances:", counts)
        db.commit()
        temporary = target.with_suffix(".tmp")
        with gzip.open(temporary, "wb") as out:
            out.write(db.serialize())
        temporary.replace(target)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--reuse", action="store_true")
    parser.add_argument("--publish", action="store_true")
    args = parser.parse_args()
    WORK.mkdir(parents=True, exist_ok=True)
    source = WORK / "data.zip"
    target = WORK / "places-v1.db.gz"
    if not args.reuse:
        with urlopen(URL, timeout=180) as response, source.with_suffix(".part").open("wb") as out:
            shutil.copyfileobj(response, out)
        source.with_suffix(".part").replace(source)
    build(source, target)
    if args.publish:
        # Reject a partial export rather than replacing the national catalog with a small subset.
        with sqlite3.connect(":memory:") as db:
            data = gzip.decompress(target.read_bytes())
            if len(data) > 96 << 20:
                raise ValueError("Catalog exceeds the app's decompression limit")
            db.deserialize(data)
            counts = dict(db.execute("SELECT substr(id,1,1),count(*) FROM places GROUP BY 1"))
            if counts["c"] < 4000 or counts["s"] < 80000 or counts["p"] < 100:
                raise ValueError(f"Review unexpectedly low RIDB counts before publishing: {counts}")
            if db.execute("PRAGMA quick_check").fetchone() != ("ok",):
                raise ValueError("Invalid catalog")
        from publish import client, settings
        config = settings()
        client(config).upload_file(str(target), config["R2_BUCKET"], KEY, ExtraArgs={
            "ContentType": "application/gzip", "CacheControl": "public, max-age=86400"})
