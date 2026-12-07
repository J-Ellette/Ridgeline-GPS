"""Fill in name hints for the unnamed-trails list from OpenStreetMap's API, 100 trails per request.

    python tools/mapbuild/names/osm_lookup.py unnamed-trails-reviewed.csv unnamed-trails-auto.csv

For each trail's OSM way (the lowest way ID of the trail) it reads the way as it is now and the comment of the
edit that last saved it (the text on the way's OSM page), and adds:

  osm_status      current, deleted, or missing
  osm_name_now    the way's name, if a mapper has named it since our trail build
  osm_other_names official_name, alt_name, old_name, loc_name, name:en, ref, note, description, operator
  edit_comment    the last edit's comment, and edit_date
  auto_name       the best guess: osm_name_now, then the other names, then a trail name found in the comment
  auto_from       where auto_name came from: "osm name", "osm other name", "edit comment" (a "... Trail"
                  name found in it), "edit comment text" (the comment itself, tidied, when it isn't just
                  "Added trail" and the like: often a name such as "Neka Hot Spring"), or empty

Rows you've already filled in (selected_name or official_name) keep their values. Answers are cached in
tools/mapbuild/work/osm-lookup-cache.json, so a rerun only asks for what's new. Requests are one at a time,
a second apart, with the build's generic User-Agent, within OSM's API usage policy.
"""
import csv, json, re, sys, time, urllib.error, urllib.request
from collections import Counter
from pathlib import Path

API = "https://api.openstreetmap.org/api/0.6"
UA = "RidgelineGPS-build/1.0"
BATCH = 100
CACHE = Path(__file__).resolve().parents[1] / "work" / "osm-lookup-cache.json"
OTHER_NAME_TAGS = ("official_name", "alt_name", "old_name", "loc_name", "name:en", "ref", "note", "description",
                   "operator")
NEW_FIELDS = ("osm_status", "osm_name_now", "osm_other_names", "edit_comment", "edit_date", "auto_name", "auto_from")
TRAIL_WORDS = r"(?:Trail|Trails|Path|Loop|Trace|Track|Cutoff|Cut-off|Connector|Spur|Route|Greenway|Boardwalk|Way)"
# Two to eight capitalised words ending in a trail word: "Added Lake Creek Trail and fixed tags" -> "Lake Creek Trail".
TRAIL_IN_TEXT = re.compile(rf"\b((?:[A-Z][\w'.&-]*\s+){{1,7}}{TRAIL_WORDS})\b")
NOT_A_NAME = re.compile(r"^(?:Added|Add|Adding|Fixed|Fix|Updated|Update|Mapped|Map|Created|New|Survey|Surveyed|"
                        r"Strava|Imagery|Bing|Esri|Maxar|GPS|Unnamed|Social|Informal|Hiking|Foot|Bike|MTB|Mtb|The)\s+",
                        re.I)


def get(url: str):
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/json"})
    for attempt in range(4):
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return json.load(r)
        except urllib.error.HTTPError as e:
            if e.code in (404, 410):
                return None
            if e.code not in (429, 500, 502, 503, 504) or attempt == 3:
                raise
        except (urllib.error.URLError, TimeoutError):
            if attempt == 3:
                raise
        time.sleep(10 * (attempt + 1))


def fetch_ways(ids: list[str], cache: dict) -> None:
    """Ways by ID; a batch with a missing ID gets a 404, so it is split until the missing one is found."""
    if not ids:
        return
    time.sleep(1)
    data = get(f"{API}/ways.json?ways={','.join(ids)}")
    if data is None:
        if len(ids) == 1:
            cache["ways"][ids[0]] = {"missing": True}
            return
        mid = len(ids) // 2
        fetch_ways(ids[:mid], cache)
        fetch_ways(ids[mid:], cache)
        return
    for el in data.get("elements", []):
        cache["ways"][str(el["id"])] = {"visible": el.get("visible", True), "tags": el.get("tags", {}),
                                        "changeset": el.get("changeset"), "timestamp": el.get("timestamp")}
    for i in ids:
        cache["ways"].setdefault(i, {"missing": True})


def fetch_changesets(ids: list[str], cache: dict) -> None:
    time.sleep(1)
    data = get(f"{API}/changesets.json?changesets={','.join(ids)}&limit={len(ids)}") or {}
    for cs in data.get("changesets", []):
        cache["changesets"][str(cs["id"])] = {"comment": (cs.get("tags") or {}).get("comment", ""),
                                              "date": (cs.get("closed_at") or cs.get("created_at") or "")[:10]}
    for i in ids:
        cache["changesets"].setdefault(i, {"comment": "", "date": ""})


def name_in_comment(comment: str) -> str:
    for m in TRAIL_IN_TEXT.finditer(comment or ""):
        name = m.group(1).strip()
        while True:  # "Added Lake Creek Trail" -> "Lake Creek Trail"
            trimmed = NOT_A_NAME.sub("", name, count=1)
            if trimmed == name:
                break
            name = trimmed
        if len(name.split()) >= 2:
            return name
    return ""


# Comments that say what was done, not what was mapped: once these words are taken out, nothing is left.
GENERIC_WORDS = set("""
a an and the of to in on at near for with from by around area areas vicinity some more other few several new
add added adding addition additions adds update updated updates updating fix fixed fixes fixing edit edits edited
editing tweak tweaked tweaks change changed changes correct corrected correction corrections improve improved
improvements improvement map mapped mapping remap remapped draw drew drawn trace traced survey surveyed align
aligned alignment realign realigned connect connected connection connections join joined split merge merged
delete deleted remove removed extend extended minor small major misc various detail details detailed cleanup clean
up tag tags tagging retag retagged geometry geometries position moved move adjust adjusted
trail trails path paths footway footways track tracks road roads way ways highway highways hiking hike foot bike
mtb bicycle horse bridleway service driveway driveways parking lot lots building buildings house houses stream
streams creek creeks river rivers waterway waterways water lake lakes pond ponds wetland wetlands forest wood woods
landuse natural boundary boundaries power powerline powerlines line lines node nodes trailhead trailheads
imagery bing esri maxar mapbox strava gps gpx track survey local knowledge based on per using via from
missing existing visible informal social unofficial access gate gates bridge bridges crossing crossings sign signs
osm openstreetmap josm id ideditor streetcomplete everydoor rapid maproulette
bit overlap overlaps overlapping named unnamed small large waterbody waterbodies piste pistes cabin cabins number
available there also finished finish this that these those it its as or into onto out off over under geometry
shape shapes route routes routing data import imported import validation validate validated error errors issue
issues duplicate duplicates node way relation relations member members area
usfs nps blm fws usace usbr nf nwr usgs tiger nhd padus
""".split())
HASHTAG = re.compile(r"#\S+|https?://\S+|\b[\w.-]+\.(?:lt|com|org|net|io)/\S*|\b[\w:]+=[\w:;-]+")
PREFIX = re.compile(r"^[A-Z]{2,3}(?:-[A-Z]{2})?\s*:\s*[^-–]*[-–]\s*")  # "USA-AK: Chugach NF - "
LEADING_VERB = re.compile(r"^(?:add(?:ed|ing|s)?|update[ds]?|fix(?:ed|es)?|mapp?(?:ed)?|created?|drew|trace[d]?|"
                          r"edit(?:ed|s)?|tweak(?:ed|s)?|new)\b[\s:,-]*", re.I)
MAX_COMMENT_WORDS = 12
MAX_NAME_WORDS = 6          # a comment used as a name guess: this short ...
MAX_TRAILS_PER_COMMENT = 3  # ... and on no more of the list's trails than this


def comment_text(comment: str) -> str:
    """The comment, if it names something: hashtags, "USA-AK: Chugach NF - " and a leading "Added" taken off;
    empty when what's left is only generic edit words or too long to be a name."""
    text = HASHTAG.sub("", comment or "").strip(" .,;:-")
    text = PREFIX.sub("", text).strip()
    text = LEADING_VERB.sub("", text).strip(" .,;:-")
    words = re.findall(r"[^\W\d_]+", text.lower())
    if not words or len(text.split()) > MAX_COMMENT_WORDS:
        return ""
    if all(w in GENERIC_WORDS for w in words):
        return ""
    if not re.search(r"[A-Za-z]", text) or re.fullmatch(r"[^A-Za-z]*", text):
        return ""
    return text


def main(src: str, dst: str) -> None:
    with open(src, encoding="utf-8-sig", newline="") as fh:
        rows = list(csv.DictReader(fh))
    fields = list(rows[0].keys()) + [f for f in NEW_FIELDS if f not in rows[0]]
    cache = json.loads(CACHE.read_text(encoding="utf-8")) if CACHE.exists() else {"ways": {}, "changesets": {}}

    def save_cache():
        CACHE.parent.mkdir(parents=True, exist_ok=True)
        CACHE.write_text(json.dumps(cache), encoding="utf-8")

    way_ids = sorted({r["trail_id"][1:] for r in rows} - cache["ways"].keys(), key=int)
    for n in range(0, len(way_ids), BATCH):
        fetch_ways(way_ids[n:n + BATCH], cache)
        print(f"ways {min(n + BATCH, len(way_ids))}/{len(way_ids)}", flush=True)
        if n // BATCH % 10 == 9:
            save_cache()
    save_cache()

    cs_ids = sorted({str(w["changeset"]) for w in cache["ways"].values() if w.get("changeset")}
                    - cache["changesets"].keys(), key=int)
    for n in range(0, len(cs_ids), BATCH):
        fetch_changesets(cs_ids[n:n + BATCH], cache)
        print(f"edits {min(n + BATCH, len(cs_ids))}/{len(cs_ids)}", flush=True)
        if n // BATCH % 10 == 9:
            save_cache()
    save_cache()

    # A comment on many of the trails is a bulk edit ("More dirt roads", "Specify path surfaces"), not a name.
    def comment_of(r):
        w = cache["ways"].get(r["trail_id"][1:], {})
        return cache["changesets"].get(str(w.get("changeset")), {}).get("comment", "")
    shared = Counter(comment_of(r) for r in rows)

    counts = {"osm name": 0, "osm other name": 0, "edit comment": 0, "edit comment text": 0, "": 0}
    for r in rows:
        w = cache["ways"].get(r["trail_id"][1:], {"missing": True})
        tags = w.get("tags", {})
        cs = cache["changesets"].get(str(w.get("changeset")), {"comment": "", "date": ""})
        others = "; ".join(f"{k}={tags[k]}" for k in OTHER_NAME_TAGS if tags.get(k))
        r["osm_status"] = "missing" if w.get("missing") else ("current" if w.get("visible", True) else "deleted")
        r["osm_name_now"] = tags.get("name", "")
        r["osm_other_names"] = others
        r["edit_comment"] = cs["comment"]
        r["edit_date"] = cs["date"]
        other = next((tags[k] for k in ("official_name", "alt_name", "old_name", "loc_name", "name:en") if tags.get(k)), "")
        if r["osm_name_now"]:
            r["auto_name"], r["auto_from"] = r["osm_name_now"], "osm name"
        elif other:
            r["auto_name"], r["auto_from"] = other, "osm other name"
        elif (found := name_in_comment(cs["comment"])):
            r["auto_name"], r["auto_from"] = found, "edit comment"
        elif (shared[cs["comment"]] <= MAX_TRAILS_PER_COMMENT and (found := comment_text(cs["comment"]))
              and len(found.split()) <= MAX_NAME_WORDS):
            r["auto_name"], r["auto_from"] = found, "edit comment text"
        else:
            r["auto_name"], r["auto_from"] = "", ""
        counts[r["auto_from"]] = counts.get(r["auto_from"], 0) + 1

    with open(dst, "w", encoding="utf-8-sig", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=fields, extrasaction="ignore")
        w.writeheader()
        w.writerows(rows)
    print(f"{len(rows)} trails written to {dst}")
    for k, v in counts.items():
        print(f"  {k or 'no guess'}: {v}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
