"""List the trail files' unnamed trails with the land they're on (or near), for naming by hand.

    python names/list_unnamed.py work/trails 2026-12-05c names

Writes unnamed-trails.csv (one row per trail, with empty columns for the official name and its source) and
by-land.csv (one row per park, forest or other land unit). Land types come from PAD-US's manager codes.
"""
import collections, csv, gzip, json, sys
from pathlib import Path

root, release, out_dir = Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3])
padus = root / "padus" / "v2"
M_TO_MI = 1 / 1609.344

# PAD-US manager code -> (level, land type), in the order the lists are sorted.
LAND_TYPES = {
    "NPS": ("Federal", "National Park Service"),
    "USFS": ("Federal", "National forest"),
    "BLM": ("Federal", "Bureau of Land Management"),
    "FWS": ("Federal", "National wildlife refuge"),
    "USACE": ("Federal", "Army Corps of Engineers"),
    "USBR": ("Federal", "Bureau of Reclamation"),
    "TVA": ("Federal", "Tennessee Valley Authority"),
    "OTHF": ("Federal", "Other federal"), "DOD": ("Federal", "Other federal"), "DOE": ("Federal", "Other federal"),
    "ARS": ("Federal", "Other federal"), "NRCS": ("Federal", "Other federal"),
    "SPR": ("State", "State park"),
    "SDNR": ("State", "State natural resources (often state forests)"),
    "SFW": ("State", "State fish and wildlife"),
    "SDC": ("State", "State conservation"),
    "SLB": ("State", "State trust land"),
    "SDOL": ("State", "State land"),
    "OTHS": ("State", "Other state"),
    "REG": ("Local", "Regional park"),
    "CNTY": ("Local", "County park"),
    "CITY": ("Local", "City park"),
    "RWD": ("Local", "Water district"),
    "UNKL": ("Local", "Other local"),
    "JNT": ("Other", "Jointly managed"),
    "TRIB": ("Other", "Tribal"),
    "NGO": ("Other", "Land trust or nonprofit"),
}
ORDER = {code: i for i, code in enumerate(LAND_TYPES)}
NO_LAND = ("Other", "No named land")

# PAD-US names garbled by a find-and-replace of abbreviations inside words ("Sp" -> "State Park").
PADUS_FIXES = {
    "Boiling State Parkrings State Park": "Boiling Springs State Park",
    "State Parkring Valley State Park": "Spring Valley State Park",
    "Buckeye Hills Regioutstanding Natural Areal Park": "Buckeye Hills Regional Park",
    "State Parkavinaw State Park": "Spavinaw State Park",
    "Powder State Parkrings Greenspace I": "Powder Springs Greenspace I",
    "Naugatuck State Forestt": "Naugatuck State Forest",
    "Okmulgee Public Hunting Areaa": "Okmulgee Public Hunting Area",
    "Carlson Conservation Areaea": "Carlson Conservation Area",
}

rows, stats = [], collections.Counter()
for f in sorted((root / "out" / release).glob("*.ndjson.gz")):
    code = f.name[:2]
    feats = json.load(open(padus / f"{code}.json", encoding="utf-8"))
    feats = feats["features"] if isinstance(feats, dict) else feats
    managers = collections.defaultdict(collections.Counter)
    for x in feats:
        p = x.get("properties") or {}
        nm = (p.get("Unit_Nm") or "").strip()
        if nm and p.get("Mang_Name") not in (None, "UNK", "PVT"):
            managers[nm.lower()][p["Mang_Name"]] += 1
    for line in gzip.open(f, "rt", encoding="utf-8"):
        r = json.loads(line)
        if not r.get("unnamed"):
            continue
        name = r["name"]
        if " · " in name:
            land, where = name.split(" · ", 1)[1], "on"
        elif " near " in name:
            land, where = name.split(" near ", 1)[1], "near"
        else:
            land, where = "", ""
        found = managers.get(land.lower()) if land else None
        mcode = next((m for m, _ in found.most_common() if m in LAND_TYPES), None) if found else None
        level, kind = LAND_TYPES[mcode] if mcode else NO_LAND
        stats[kind] += 1
        tid = r["id"]
        lat, lon = r["start"]
        rows.append({
            "state": code, "level": level, "land_type": kind, "land": PADUS_FIXES.get(land, land),
            "on_or_near": where, "trail_id": tid,
            "length_mi": round(r["length_m"] * M_TO_MI, 2), "length_km": round(r["length_m"] / 1000, 2),
            "start_lat": lat, "start_lon": lon,
            "osm_way": f"https://www.openstreetmap.org/way/{tid[1:]}",
            "map": f"https://www.openstreetmap.org/?mlat={lat}&mlon={lon}#map=16/{lat}/{lon}",
            "official_name": "", "source_url": "", "source_title": "", "source_date": "", "notes": "",
            "_order": ORDER.get(mcode, len(ORDER)),
        })

rows.sort(key=lambda r: (r["state"], r["_order"], r["land"], -r["length_km"]))
out_dir.mkdir(parents=True, exist_ok=True)
fields = [k for k in rows[0] if not k.startswith("_")]
with open(out_dir / "unnamed-trails.csv", "w", newline="", encoding="utf-8-sig") as fh:
    w = csv.DictWriter(fh, fieldnames=fields, extrasaction="ignore")
    w.writeheader()
    w.writerows(rows)

groups = collections.defaultdict(list)
for r in rows:
    groups[(r["state"], r["_order"], r["level"], r["land_type"], r["land"])].append(r)
with open(out_dir / "by-land.csv", "w", newline="", encoding="utf-8-sig") as fh:
    w = csv.writer(fh)
    w.writerow(["state", "level", "land_type", "land", "unnamed_trails", "total_mi", "longest_mi", "done"])
    for (state, _, level, kind, land), g in sorted(groups.items()):
        miles = [r["length_mi"] for r in g]
        w.writerow([state, level, kind, land, len(g), round(sum(miles), 1), max(miles), ""])

print(len(rows), "trails,", len(groups), "lands")
for kind, n in stats.most_common():
    print(f"  {kind}: {n}")
