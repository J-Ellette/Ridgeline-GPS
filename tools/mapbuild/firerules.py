"""Fire restrictions and campfire bans for the app (Session X6): the official layers that land managers and state
forestry agencies publish, turned into one small file the phone keeps for offline.

    python tools/mapbuild/firerules.py              # builds work/firerules/
    python tools/mapbuild/firerules.py --publish    # ... then uploads it and firerules/v1/manifest.json to R2
    python tools/mapbuild/firerules.py --list       # prints the sources table (docs, the build sheet)

There's no national source. Each layer below is an agency's own (most hosted on NIFC's ArcGIS Online, the
interagency wildfire host), checked Dec 17, 2026: who owns it, which fields it has, and what its stages mean.
Each is turned into the same few fields: stage ("none", "yearround", "1", "2", "3" for a closure, "other"), what's
banned in plain words where the source says, since, until, the issuing unit and a link to the order.

Honest gaps, as the app shows them:
  - a source that can't be fetched keeps its last areas and says "couldn't check since …" (its last good check);
    nothing is ever turned into "no restrictions" by a failure
  - orders past their end date, rescinded or superseded are left out
  - some layers speak only for state and private land (state forestry, counties): their orders are shown "on state
    and private land", and their "none" areas are dropped, so they never stand for a national forest's silence
  - "none" means "none listed by this source", never "allowed"; places no source covers say to check with the
    land manager (the app's own line)

Each source's own last edit is kept, so the app can say "updated Jul 3" when a layer hasn't been touched for months.

A run whose result matches the live file publishes no new file: only the manifest's "checked" time moves, so
phones download again only when something changed, and still know when the job last looked (if the job stops,
the app says how old its file is).

File format v1: gzipped JSON
    {"format": "ridgeline-firerules", "format_version": 1, "version": "2026-12-17T15:00:00Z",
     "sources": [{"id", "name", "owner", "covers", "lands", "url", "updated", "ok", "checked"}],
     "areas":   [{"src", "stage", "title", "what", "where", "unit", "since", "until", "link", "bbox", "rings"}]}
title: the order's name or number; what: what's banned, in the source's words; where: the area, in the order's
words (when the source gives it); unit: who issued it or where it applies. Any of these may be missing.
version: when this content was first built. updated: the layer's own last edit (yyyy-mm-dd), if it says. checked:
only on a source that failed this time, its last good check (UTC), or null if it never had one.
rings: lists of whole numbers, lon and lat in 1/100000 degree: the first point as is, each next one as the change
from the one before (lon, lat, dlon, dlat, ...). A point is inside an area when an odd number of its rings hold it
(holes and multipart areas both work). bbox: [west, south, east, north] in degrees. Dates are yyyy-mm-dd; times UTC.

Phones read firerules/v1/manifest.json, then the file it names (a new name each run). Two days of files are kept.
Credentials as publish.py. Needs boto3 to publish; nothing else outside the standard library.
"""
import argparse
import datetime
import gzip
import hashlib
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE / "work" / "firerules"
FORMAT = "ridgeline-firerules"
FORMAT_VERSION = 1
UA = "RidgelineGPS-build/1.0 (fire restrictions; https://ridgelinegps.com)"
KEEP_FILES = 8
PAGE = 1000
# Simplification, in degrees (done here: hosted layers don't all honor maxAllowableOffset), and the smallest ring
# kept (the larger side of its box). Checkerboard land makes tens of thousands of parcel rings: "none" areas only
# say where a source was asked, so about 2 km and rings over 5 km; standing year-round orders 500 m and 1 km;
# everything else 50 m and 100 m. A dropped ring is safe: a place in no area gets "check with the land manager".
TOLERANCE = {"none": 0.02, "yearround": 0.005}
MIN_SIZE = {"none": 0.05, "yearround": 0.01}
OTHER_TOLERANCE, OTHER_MIN_SIZE = 0.0005, 0.001
FINE = 0.0005
AGENCIES = {"USFS": "Forest Service", "BLM": "Bureau of Land Management", "NPS": "National Park Service",
            "FWS": "Fish and Wildlife Service", "BIA": "Bureau of Indian Affairs", "FFSL": "Utah Forestry, Fire and State Lands"}

NIFC = "https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services"


# --- Turning each source's words into the same few stages ---------------------------------------------------------

def stage_of(text) -> str | None:
    """The stage a source's own words name; None for "undefined" (not reported)."""
    t = " ".join(str(text or "").replace("_", " ").split()).lower()
    if t in ("none", "no", "normal fire regulations") or t.startswith("no restriction") or t.startswith("no fire restriction"):
        return "none"
    if t in ("", "undefined", "unknown", "n/a", "not applicable"):
        return None
    if "year round" in t or "year-round" in t or "prevention order" in t:
        return "yearround"
    if re.search(r"stage (3|iii)\b", t) or "closure" in t:
        return "3"
    if re.search(r"stage (2|ii)\b", t):
        return "2"
    if re.search(r"stage (1|i)\b", t):
        return "1"
    return "other"


def day(ms) -> str | None:
    """An ArcGIS date (ms since 1970) as yyyy-mm-dd, or None."""
    if ms in (None, "", 0):
        return None
    try:
        return datetime.datetime.fromtimestamp(int(ms) / 1000, datetime.timezone.utc).date().isoformat()
    except (TypeError, ValueError, OverflowError, OSError):
        return None


def text(v) -> str | None:
    s = " ".join(str(v).split()) if v is not None else ""
    return s or None


def link(v) -> str | None:
    s = text(v)
    if not s:
        return None
    if not s.startswith("http"):
        s = "https://" + s if re.match(r"^[a-z0-9.-]+\.[a-z]{2,}(/|$)", s, re.I) else None
    return s


def current(since, until, today: datetime.date) -> bool:
    """False for an order that hasn't started or has ended."""
    if since and since > today.isoformat():
        return False
    if until and until < today.isoformat():
        return False
    return True


# --- The sources ---------------------------------------------------------------------------------------------------
# Each: id, name (as the app shows it), owner, covers (where it speaks for), lands ("all" or "nonfederal"), the layer
# URL, the fields to ask for, and norm(attributes, today) -> dict or None (None: leave the feature out).

def _r3(a, today):
    if a.get("rescinddate"):
        return None
    since, until = day(a.get("startdate")), day(a.get("enddate"))
    if not current(since, until, today):
        return None
    return dict(stage=stage_of(a.get("ordertype")), title=text(a.get("ordername")), what=text(a.get("statement")) or text(a.get("description")),
                unit=text(a.get("forestname")), since=since, until=until, link=link(a.get("hyperlink")))


def _nps(a, today):
    return dict(stage=stage_of(a.get("FireRestriction")), title=None, what=text(a.get("RestrictionNotes")),
                unit=text(a.get("UNIT_NAME")), since=None, until=None, link=link(a.get("RestrictionLink")))


def _nevada(a, today):
    raw = a.get("FireRestrictionStage")
    stage = "other" if str(raw).lower() == "shooting" else stage_of(raw)
    area = text(a.get("FireRestrictionArea"))
    return dict(stage=stage, title=None, what=text(a.get("Notes")) or ("Target shooting restrictions" if stage == "other" else None),
                unit=area if area and len(area) > 2 else text(a.get("FireRestrictionZone")), since=day(a.get("FireRestrictionDate")),
                until=None, link=link(a.get("FireRestrictionOrderLink")))


def _idaho(a, today):
    return dict(stage=stage_of(a.get("Stage")), title=None, what=None,
                unit=" · ".join(x for x in (text(a.get("Rstrct_Are")), text(a.get("ID_AGNCY_NAME"))) if x),
                since=None, until=None, link="https://www.idahofireinfo.com/")


def _rma(a, today):
    return dict(stage=stage_of(a.get("restriction_status")), title=None, what=None,
                unit=text(a.get("admin_unit_nm")) or text(a.get("county_name")), since=None, until=None, link=link(a.get("restriction_order")))


def _dated(stage_field, since_field, until_field, what_field, unit_fields, link_field):
    def norm(a, today):
        since, until = day(a.get(since_field)), day(a.get(until_field))
        stage = stage_of(a.get(stage_field))
        if stage not in ("none", None) and not current(since, until, today):
            return None
        unit = " · ".join(x for x in (text(a.get(f)) for f in unit_fields) if x) or None
        return dict(stage=stage, title=None, what=text(a.get(what_field)) if what_field else None, unit=unit,
                    since=since, until=until, link=link(a.get(link_field)))
    return norm


def _nm_state(a, today):
    """New Mexico Forestry leaves Stage empty and writes what's banned in Notes."""
    notes = text(a.get("Notes"))
    stage = stage_of(a.get("Stage"))
    if stage is None and notes and stage_of(notes) == "none":
        stage = "none"
    if stage in (None, "none") and notes and stage_of(notes) != "none" and re.search(r"prohibit|restrict|without use|\bban", notes, re.I):
        stage = "other"
    since, until = day(a.get("Start_Date")), day(a.get("End_Date"))
    if stage != "none" and not current(since, until, today):
        return None
    return dict(stage=stage, title=None, what=notes if stage != "none" else None, unit=text(a.get("County")),
                since=since, until=until, link=link(a.get("Website")) or "https://www.emnrd.nm.gov/sfd/fire-prevention-programs/fire-restrictions/")


def _blm_az(a, today):
    since, until = day(a.get("START_DATE")), day(a.get("END_DATE"))
    stage = stage_of(a.get("RESRICT_STG"))
    if stage not in ("none", None) and not current(since, until, today):
        return None
    return dict(stage=stage, title=text(a.get("ORDER_NAME")), what=text(a.get("PUBLIC_NOTES")), unit=text(a.get("ADM_UNIT_CD")),
                since=since, until=until, link=link(a.get("WEBSITE")))


def _montana(a, today):
    return dict(stage=stage_of(a.get("RestrictionType")), title=None, what=None,
                unit=" · ".join(x for x in (text(a.get("AreaName")), text(a.get("JurisdictionalUnitName"))) if x) or None,
                since=None, until=None, link=link(a.get("Restriction_Document")) or "https://www.mtfireinfo.org/")


def _utah(a, today):
    if str(a.get("Status") or "").lower() not in ("active", "standing", "recurring"):
        return None
    rescinded = text(a.get("RescindedDate"))
    if rescinded and rescinded < today.isoformat():
        return None
    raw = str(a.get("RestrictionType") or "")
    stage = stage_of(raw)
    if str(a.get("Status")).lower() == "standing" and stage == "other":
        stage = "yearround"
    agency = re.sub(r"^\d+-", "", text(a.get("Agency")) or "")
    agency = AGENCIES.get(agency, agency)
    return dict(stage=stage, title=text(a.get("OrderNum")), what=None, where=text(a.get("AreaDescription")),
                unit=text(a.get("Short_AreaDescription")) or agency or None, since=text(a.get("EffectiveDate")), until=rescinded if rescinded and rescinded < "2099" else None,
                link=link(a.get("Link")))


def _wa(a, today):
    level = text(a.get("BURN_BAN_LEVEL_NM")) or ""
    stage = "none" if level.lower().startswith("no burn ban") else "other"
    return dict(stage=stage, title=level or None, what=text(a.get("NOTES_TXT")), unit=text(a.get("FIREDANGER_AREA_NM")),
                since=None, until=None, link="https://www.dnr.wa.gov/burn-restrictions")


SOURCES = [
    dict(id="usfs-r3", name="Forest Service Southwestern Region", owner="USDA Forest Service", covers="National forests and grasslands in Arizona and New Mexico (orders in effect only)", lands="all",
         url="https://apps.fs.usda.gov/fsgisx02/rest/services/r03/r03_FireRestriction_01/MapServer/0",
         fields="ordername,ordertype,description,statement,forestname,startdate,enddate,rescinddate,hyperlink,pub_date", norm=_r3, updated_field="pub_date"),
    dict(id="nps", name="National Park Service", owner="National Park Service (on NIFC's host)", covers="National park units", lands="all",
         url=f"{NIFC}/NPS_Unit_Fire_Restrictions_(Public_VIew)/FeatureServer/0",
         fields="UNIT_NAME,FireRestriction,RestrictionNotes,RestrictionLink", norm=_nps),
    dict(id="nv", name="Nevada fire restrictions", owner="Nevada interagency (nevadafireinfo.org, on NIFC's host)", covers="Nevada's fire restriction zones, all agencies", lands="all",
         url=f"{NIFC}/Nevada_Fire_Restrictions_Public_View/FeatureServer/0",
         fields="FireRestrictionZone,FireRestrictionArea,FireRestrictionStage,FireRestrictionOrderLink,FireRestrictionDate,Notes", norm=_nevada),
    dict(id="id", name="Idaho fire restrictions", owner="Idaho interagency fire restriction areas (on NIFC's host)", covers="Idaho, by land manager", lands="all",
         url=f"{NIFC}/Idaho_Fire_Restrictions_v2/FeatureServer/1", fields="Name,ID_AGNCY_NAME,Stage,Rstrct_Are", norm=_idaho),
    dict(id="mt", name="Montana fire restrictions", owner="Montana DNRC and partners", covers="Montana, by jurisdiction", lands="all",
         url="https://services2.arcgis.com/DRQySz3VhPgOv7Bo/arcgis/rest/services/Fire_Restrictions_by_Jurisdiction_Update_-_Read_Only_view/FeatureServer/3",
         fields="AreaName,JurisdictionalUnitName,RestrictionType,Restriction_Document", norm=_montana),
    dict(id="ut", name="Utah fire restrictions", owner="Utah Division of Forestry, Fire and State Lands", covers="Utah orders from all agencies (in effect only)", lands="all",
         url="https://services.arcgis.com/ZzrwjTRez6FJiOq4/arcgis/rest/services/Fire_Restrictions/FeatureServer/0",
         fields="OrderNum,Agency,EffectiveDate,RescindedDate,AreaDescription,Short_AreaDescription,Link,RestrictionType,Status", norm=_utah),
    dict(id="rma-blm", name="BLM Rocky Mountain Area", owner="Bureau of Land Management (on NIFC's host)", covers="BLM land in Colorado, Wyoming, South Dakota and Nebraska", lands="all",
         url=f"{NIFC}/Rocky_Mountain_Area_BLM_Fire_Restriction_Polygons_NEW_VIEW/FeatureServer/0",
         fields="admin_unit_nm,county_name,restriction_status,restriction_order", norm=_rma),
    dict(id="wy-blm", name="BLM Wyoming", owner="Bureau of Land Management", covers="BLM land in Wyoming", lands="all",
         url=f"{NIFC}/BLM_WY_Fire_Restrictions_view/FeatureServer/2", fields="admin_unit_nm,county_name,restriction_status,restriction_order", norm=_rma),
    dict(id="rma-bia", name="BIA Rocky Mountain Area", owner="Bureau of Indian Affairs (on NIFC's host)", covers="Tribal land in the Rocky Mountain Area", lands="all",
         url=f"{NIFC}/Rocky_Mountain_Area_BIA_Fire_Restriction_Polygons_VIEW/FeatureServer/0",
         fields="admin_unit_nm,county_name,restriction_status,restriction_order", norm=_rma),
    dict(id="rma-fws", name="Fish and Wildlife Service Rocky Mountain Area", owner="US Fish and Wildlife Service (on NIFC's host)", covers="Wildlife refuges in the Rocky Mountain Area", lands="all",
         url=f"{NIFC}/Rocky_Mountain_Area_FWS_Fire_Restriction_Polygons_NEW_VIEW/FeatureServer/1",
         fields="admin_unit_nm,county_name,restriction_status,restriction_order", norm=_rma),
    dict(id="nm-blm", name="BLM New Mexico", owner="Bureau of Land Management (on NIFC's host)", covers="BLM land in New Mexico", lands="all",
         url=f"{NIFC}/NM_BLM_Fire_Restrictions_Public/FeatureServer/0", fields="District,Field,Stage,Website,Start_Date,End_Date,Comments",
         norm=_dated("Stage", "Start_Date", "End_Date", "Comments", ("Field", "District"), "Website")),
    dict(id="az-blm", name="BLM Arizona", owner="Bureau of Land Management (on NIFC's host)", covers="BLM land in Arizona", lands="all",
         url=f"{NIFC}/2023_BLM_AZ_Fire_Restrictions_view/FeatureServer/0", fields="RESRICT_STG,ORDER_NAME,ORDER_NUM,WEBSITE,START_DATE,END_DATE,PUBLIC_NOTES,ADM_UNIT_CD", norm=_blm_az),
    dict(id="az-blm-year", name="BLM Arizona year-round order", owner="Bureau of Land Management (on NIFC's host)", covers="BLM land in Arizona", lands="all",
         url=f"{NIFC}/2023_BLM_AZ_Year-Round_Fire_Restrictions_Public_View/FeatureServer/0", fields="RESRICT_STG,ORDER_NAME,ORDER_NUM,WEBSITE,START_DATE,END_DATE,PUBLIC_NOTES,ADM_UNIT_CD", norm=_blm_az),
    dict(id="sw-bia", name="BIA Southwest", owner="Bureau of Indian Affairs (on NIFC's host)", covers="Tribal land in Arizona and New Mexico", lands="all",
         url=f"{NIFC}/SW_BIA_Fire_Restrictions_Public/FeatureServer/0", fields="IND_NAME,AGENCY_NAM,Website,Stage,Start_Date,End_Date,Notes",
         norm=_dated("Stage", "Start_Date", "End_Date", "Notes", ("IND_NAME",), "Website")),
    dict(id="nm-state", name="New Mexico Forestry", owner="New Mexico Forestry Division (on NIFC's host)", covers="State and private land in New Mexico, by county", lands="nonfederal",
         url=f"{NIFC}/New_Mexico_Division_of_Forestry_Fire_Restrictions___Public/FeatureServer/0", fields="County,Website,Start_Date,End_Date,Notes,Stage",
         norm=_nm_state),
    dict(id="az-state", name="Arizona Forestry and Fire Management", owner="Arizona DFFM (on NIFC's host)", covers="State and private land in Arizona", lands="nonfederal",
         url=f"{NIFC}/AZ_DFFM_Fire_Restrictions_Public/FeatureServer/0", fields="NAME,Stage,StartDate,WebSite,FireRestri",
         norm=_dated("Stage", "StartDate", None, "FireRestri", ("NAME",), "WebSite")),
    dict(id="wy-county", name="Wyoming counties", owner="Wyoming counties (on NIFC's host)", covers="County land and private land in Wyoming", lands="nonfederal",
         url=f"{NIFC}/WY_County_Fire_Restrictions_(view)/FeatureServer/1", fields="admin_unit_nm,county_name,restriction_status,restriction_order", norm=_rma),
    dict(id="wa-dnr", name="Washington DNR burn restrictions", owner="Washington Department of Natural Resources", covers="Land DNR protects (state and private forest land) in Washington", lands="nonfederal",
         url="https://gis.dnr.wa.gov/site3/rest/services/Public_Wildfire/WADNR_PUBLIC_WD_WildfireDanger/MapServer/1",
         fields="FIREDANGER_AREA_NM,BURN_BAN_LEVEL_NM,NOTES_TXT", norm=_wa),
]


# --- Fetching ------------------------------------------------------------------------------------------------------

def get_json(url: str, tries: int = 3) -> dict:
    last = None
    for attempt in range(tries):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=120) as r:
                d = json.load(r)
            if isinstance(d, dict) and "error" in d:
                raise IOError(f"Service error: {d['error'].get('message')}")
            return d
        except (urllib.error.URLError, IOError, ValueError, TimeoutError) as e:
            last = e
            time.sleep(5 * (attempt + 1))
    raise IOError(f"{url}: {last}")


def fetch(source: dict, offset: float) -> tuple[list[dict], str | None]:
    """The layer's features (GeoJSON, WGS 84, simplified by [offset] degrees) and its last edit, if it says."""
    info = get_json(source["url"] + "?f=json")
    edit = (info.get("editingInfo") or {}).get("lastEditDate") or (info.get("editingInfo") or {}).get("dataLastEditDate")
    features, start = [], 0
    while True:
        q = urllib.parse.urlencode({
            "where": "1=1", "outFields": source["fields"], "returnGeometry": "true", "outSR": 4326, "f": "geojson",
            "maxAllowableOffset": offset, "geometryPrecision": 5, "resultOffset": start, "resultRecordCount": PAGE,
            "orderByFields": info.get("objectIdField") or "",
        })
        page = get_json(f"{source['url']}/query?{q}")
        got = page.get("features")
        if not isinstance(got, list):
            raise ValueError("Missing GeoJSON features")
        features += got
        if len(got) < PAGE and not (page.get("properties") or {}).get("exceededTransferLimit") and not page.get("exceededTransferLimit"):
            break
        start += len(got)
        if not got or start > 50_000:
            raise ValueError("Incomplete agency response")
    return features, day(edit)


def rings_of(geometry: dict | None) -> list[list[float]]:
    """Every ring of a (multi)polygon as a flat [lon, lat, ...] list, 5 decimals, closing point dropped."""
    if not geometry:
        return []
    if geometry.get("type") == "Polygon":
        polys = [geometry["coordinates"]]
    elif geometry.get("type") == "MultiPolygon":
        polys = geometry["coordinates"]
    else:
        return []
    out = []
    for poly in polys:
        for ring in poly:
            pts = [(round(x, 5), round(y, 5)) for x, y, *_ in ring]
            if len(pts) > 1 and pts[0] == pts[-1]:
                pts = pts[:-1]
            if len(pts) >= 3:
                out.append([c for p in pts for c in p])
    return out


def bbox_of(rings: list[list[float]]) -> list[float]:
    xs = [r[i] for r in rings for i in range(0, len(r), 2)]
    ys = [r[i] for r in rings for i in range(1, len(r), 2)]
    return [min(xs), min(ys), max(xs), max(ys)]


def areas_from(source: dict, features: list[dict], today: datetime.date) -> list[dict]:
    out = []
    for f in features:
        a = f.get("properties") or {}
        n = source["norm"](a, today)
        if n is None or n.get("stage") is None:
            continue
        if n["stage"] == "none" and source["lands"] != "all":
            continue
        rings = rings_of(f.get("geometry"))
        if not rings:
            continue
        out.append({"src": source["id"], **{k: v for k, v in n.items() if v is not None}, "bbox": bbox_of(rings), "rings": rings})
    return merge(out)


def merge(areas: list[dict]) -> list[dict]:
    """Areas of one source that say the same thing become one entry with all their rings (all "none" areas of a
    source, and an order drawn as many parcels); each is then simplified by its stage's tolerance."""
    groups: dict[str, dict] = {}
    for a in areas:
        if a["stage"] == "none":
            a = {"src": a["src"], "stage": "none", "rings": a["rings"]}
        key = json.dumps({k: v for k, v in a.items() if k not in ("rings", "bbox")}, sort_keys=True)
        if key in groups:
            groups[key]["rings"] += a["rings"]
        else:
            groups[key] = {**a, "rings": list(a["rings"])}
    out = []
    for g in groups.values():
        tol = TOLERANCE.get(g["stage"], OTHER_TOLERANCE)
        least = MIN_SIZE.get(g["stage"], OTHER_MIN_SIZE)
        rings = [simplify(r, tol) for r in g["rings"] if size_of(r) >= least]
        rings = [r for r in rings if len(r) >= 6] or [max(g["rings"], key=size_of)]
        out.append({**g, "bbox": bbox_of(rings), "rings": rings})
    return out


def size_of(ring: list[float]) -> float:
    x0, y0, x1, y1 = bbox_of([ring])
    return max(x1 - x0, y1 - y0)


def simplify(ring: list[float], tol: float) -> list[float]:
    """Douglas-Peucker on a flat closed ring, keeping at least a triangle."""
    pts = [(ring[i], ring[i + 1]) for i in range(0, len(ring), 2)]
    if len(pts) <= 4:
        return ring
    keep = [False] * len(pts)
    keep[0] = keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        i, j = stack.pop()
        (ax, ay), (bx, by) = pts[i], pts[j]
        dx, dy = bx - ax, by - ay
        norm = (dx * dx + dy * dy) ** 0.5
        best, at = -1.0, -1
        for k in range(i + 1, j):
            px, py = pts[k]
            d = abs(dy * (px - ax) - dx * (py - ay)) / norm if norm else ((px - ax) ** 2 + (py - ay) ** 2) ** 0.5
            if d > best:
                best, at = d, k
        if at >= 0 and best > tol:
            keep[at] = True
            stack += [(i, at), (at, j)]
    out = [p for p, k in zip(pts, keep) if k]
    if len(out) < 3:
        return []
    return [round(c, 5) for p in out for c in p]


def build(previous: dict | None, now: datetime.datetime, fetcher=fetch) -> tuple[dict, list[str]]:
    """The new file's content, and a line per source for the log. A failed source keeps [previous]'s areas.
    [previous] is the live file with "checked", the live manifest's last check, added. When nothing changed, the
    result is [previous]'s own content and version."""
    today = now.date()
    stamp = now.strftime("%Y-%m-%dT%H:%M:%SZ")
    last_check = (previous or {}).get("checked")
    old_sources = {s["id"]: s for s in (previous or {}).get("sources", [])}
    old_areas = (previous or {}).get("areas", [])
    sources, areas, log = [], [], []
    for s in SOURCES:
        meta = {k: s[k] for k in ("id", "name", "owner", "covers", "lands", "url")}
        try:
            fine, edited = fetcher(s, FINE)
            got = areas_from(s, fine, today)
            if s.get("updated_field"):
                stamps = [day((f.get("properties") or {}).get(s["updated_field"])) for f in fine]
                edited = max([x for x in stamps if x] or [None], key=lambda x: x or "") or edited
            sources.append({**meta, "updated": edited, "ok": True})
            areas += got
            counts = {}
            for a in got:
                counts[a["stage"]] = counts.get(a["stage"], 0) + 1
            log.append(f"{s['id']:12} ok   {len(fine):5} features -> {counts} (updated {edited})")
        except Exception as e:  # noqa: BLE001  one source failing never stops the others
            old = old_sources.get(s["id"])
            # Its last good check: kept from the last failure, else the last run's (when it was fine).
            since = (old or {}).get("checked") if old and not old.get("ok") else (last_check if old else None)
            sources.append({**meta, "updated": (old or {}).get("updated"), "ok": False, "checked": since})
            areas += [a for a in old_areas if a["src"] == s["id"]]
            log.append(f"{s['id']:12} FAIL {e} (kept its last good check: {since})")
    doc = {"format": FORMAT, "format_version": FORMAT_VERSION, "version": stamp, "sources": sources, "areas": areas}
    if previous and same(doc, previous):
        doc["version"] = previous["version"]
    return doc, log


def same(a: dict, b: dict) -> bool:
    """Same content, whenever built: compared as the file stores it (packed rings)."""
    def body(d):
        return json.dumps({"format_version": d.get("format_version"), "sources": d.get("sources"),
                           "areas": [{**x, "rings": [pack(r) for r in x["rings"]]} for x in d.get("areas", [])]}, sort_keys=True)
    return body(a) == body(b)


def pack(ring: list[float]) -> list[int]:
    """[lon, lat, ...] in degrees as whole 1e-5 degrees, each point after the first as the change from the last."""
    out, px, py = [], 0, 0
    for i in range(0, len(ring), 2):
        x, y = round(ring[i] * 1e5), round(ring[i + 1] * 1e5)
        out += [x - px, y - py]
        px, py = x, y
    return out


def unpack(ring: list[int]) -> list[float]:
    out, x, y = [], 0, 0
    for i in range(0, len(ring), 2):
        x, y = x + ring[i], y + ring[i + 1]
        out += [x / 1e5, y / 1e5]
    return out


def encode(doc: dict) -> bytes:
    """The file's bytes: rings packed (see the top)."""
    packed = {**doc, "areas": [{**a, "rings": [pack(r) for r in a["rings"]]} for a in doc["areas"]]}
    return gzip.compress(json.dumps(packed, separators=(",", ":"), ensure_ascii=False).encode(), mtime=0)


def decode(data: bytes) -> dict:
    doc = json.loads(gzip.decompress(data))
    return {**doc, "areas": [{**a, "rings": [unpack(r) for r in a["rings"]]} for a in doc["areas"]]}


def manifest_for(doc: dict, data: bytes, checked: str) -> dict:
    stamp = doc["version"]
    return {
        "format": FORMAT, "format_version": FORMAT_VERSION, "date": stamp[:10], "version": stamp, "checked": checked,
        "path": f"firerules/v{FORMAT_VERSION}/us-{stamp[:16].replace('-', '').replace(':', '').replace('T', '-')}.json.gz",
        "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(), "source": "Agency fire restriction layers (see sources)",
    }


# --- Publishing ----------------------------------------------------------------------------------------------------

def live_file(r2, bucket: str) -> dict | None:
    """The file the phones read now, with its manifest's "checked", so a failed source can keep its last areas."""
    try:
        response = r2.get_object(Bucket=bucket, Key=f"firerules/v{FORMAT_VERSION}/manifest.json")
    except r2.exceptions.NoSuchKey:
        return None  # Only a missing manifest means first publication.
    m = json.loads(response["Body"].read())
    data = r2.get_object(Bucket=bucket, Key=m["path"])["Body"].read()
    if hashlib.sha256(data).hexdigest() != m["sha256"]:
        raise ValueError("Damaged live restrictions file")
    # Preserve the exact compressed bytes when only the check time changes.
    return {**decode(data), "checked": m.get("checked"), "_data": data}


def publish(r2, bucket: str, manifest: dict, data: bytes, changed: bool) -> None:
    if changed:
        r2.put_object(Bucket=bucket, Key=manifest["path"], Body=data, ContentType="application/octet-stream",
                      CacheControl="public, max-age=31536000, immutable")
    r2.put_object(Bucket=bucket, Key=f"firerules/v{FORMAT_VERSION}/manifest.json", Body=json.dumps(manifest, indent=1).encode(),
                  ContentType="application/json", CacheControl="public, max-age=300")
    print(f"Published {manifest['path']} ({manifest['bytes'] / 1e3:.0f} KB)" if changed else f"No change: {manifest['path']} checked {manifest['checked']}")
    keys = sorted(o["Key"] for page in r2.get_paginator("list_objects_v2").paginate(Bucket=bucket, Prefix=f"firerules/v{FORMAT_VERSION}/us-")
                  for o in page.get("Contents", []))
    for k in keys[:-KEEP_FILES]:
        print(f"Delete {k}")
        r2.delete_object(Bucket=bucket, Key=k)


def sources_table() -> str:
    rows = ["| Source | Owner | Covers | Layer |", "| --- | --- | --- | --- |"]
    for s in SOURCES:
        rows.append(f"| {s['name']} | {s['owner']} | {s['covers']} | {s['url']} |")
    return "\n".join(rows)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--publish", action="store_true")
    parser.add_argument("--list", action="store_true", help="print the sources as a Markdown table")
    args = parser.parse_args()
    if args.list:
        print(sources_table())
        return
    previous, r2, bucket = None, None, None
    if args.publish:
        sys.path.insert(0, str(HERE))
        import publish as P
        s = P.settings()
        r2, bucket = P.client(s), s["R2_BUCKET"]
        previous = live_file(r2, bucket)
    elif (OUT / "firerules.json.gz").exists() and (OUT / "manifest.json").exists():
        previous = {**decode((OUT / "firerules.json.gz").read_bytes()), "checked": json.loads((OUT / "manifest.json").read_text()).get("checked")}
    now = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)
    doc, log = build(previous, now)
    print("\n".join(log))
    if not any(s["ok"] for s in doc["sources"]):
        sys.exit("Every source failed: nothing published")
    changed = not previous or doc["version"] != previous["version"]
    data = previous["_data"] if args.publish and not changed else encode(doc)
    manifest = manifest_for(doc, data, now.strftime("%Y-%m-%dT%H:%M:%SZ"))
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "firerules.json.gz").write_bytes(data)
    (OUT / "manifest.json").write_text(json.dumps(manifest, indent=1))
    active = sum(1 for a in doc["areas"] if a["stage"] not in ("none", "yearround"))
    print(f"{len(doc['areas'])} areas ({active} with a stage or order in effect), {len(data) / 1e3:.0f} KB")
    if args.publish:
        publish(r2, bucket, manifest, data, changed)


if __name__ == "__main__":
    main()
