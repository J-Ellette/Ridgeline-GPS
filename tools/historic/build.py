"""
Historical Hikes and Treks (Session 23C): builds the app's journeys file from the hand-written journeys.

    python tools/historic/build.py            # check everything and write the app's file
    python tools/historic/build.py --offline  # skip the passage check (no downloads)
    python tools/historic/build.py --check    # check everything, and that the app's file is up to date; writes nothing

Each journey in `journeys/` names a source in `sources.json`. The build checks the content rules:
- every source was published before 1931;
- every stop quotes a short passage that really is in the source text (downloaded once into `cache/`,
  which git ignores). Gutenberg texts must match exactly, apart from quote marks, italics and spacing;
  OCR scans must match closely, since the scan has misread letters;
- every journey is in at least one of the categories of `Historic_trails.md`;
- every stretch of the line has a confidence tier, and its stops exist;
- every "How they did it" passage (Session H13) is in its own manual, which was published before 1931.

It writes `core/data/src/main/assets/historic/journeys.json`, which ships inside the app, and which
`tools/mapbuild/publish.py journeys --product journeys` puts on R2 for the phones that already have the app
(Session W6). Its `revision` goes up by one when anything in it changed, so a phone can tell which is newer.

Version 2 (Sessions H01-H15) adds the Pro collection: a journey with `"pro": true` is for Pro accounts.
The app's file is format 2 and has every journey, each with its `pro` flag. Apps from before format 2 read
`journeys/v1/` and would show every journey in it free, so they get `v1/journeys.json` here: format 1,
with only the free journeys.
"""
from __future__ import annotations

import argparse
import difflib
import json
import math
import re
import sys
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
OUT = ROOT / "core" / "data" / "src" / "main" / "assets" / "historic" / "journeys.json"
OUT_V1 = HERE / "v1" / "journeys.json"
CACHE = HERE / "cache"
USER_AGENT = "RidgelineGPS-build/1.0"

FORMAT_VERSION = 2
PUBLIC_DOMAIN_BEFORE = 1931
MAX_PASSAGE_WORDS = 70
OCR_MIN_MATCH = 0.88

# The categories of Historic_trails.md, in its order (the app lists them in this order too).
CATEGORIES = [
    "JOHN_MUIR", "APPALACHIAN", "ROCKIES", "CALIFORNIA", "PACIFIC_NORTHWEST", "SOUTHWEST", "ALASKA",
    "OVERLAND", "EXPLORATION", "PLAINS", "SOUTH", "HAWAII", "CAMPING", "ROUTES", "PERIODICALS",
]
TIERS = ["verified", "high", "reconstructed", "approximate"]


class Problem(Exception):
    pass


def normalize(text: str) -> str:
    """Quote marks, dashes, italics marks and spacing made plain, for comparing a passage with its source."""
    text = text.replace("’", "'").replace("‘", "'").replace("“", '"').replace("”", '"')
    text = text.replace("—", "--").replace("–", "-").replace("_", "")
    return re.sub(r"\s+", " ", text).strip()


def letters(text: str) -> str:
    """Only letters and digits, lower case, single-spaced: for matching OCR scans."""
    text = re.sub(r"-\s+", "", text)  # words broken across lines
    return re.sub(r"\s+", " ", re.sub(r"[^a-z0-9]+", " ", text.lower())).strip()


def in_source(passage: str, source_text: str, ocr: bool) -> bool:
    if not ocr:
        return normalize(passage) in normalize(source_text)
    p, s = letters(passage), letters(source_text)
    if p in s:
        return True
    # Find the passage's rarest long word in the scan and compare the text around it.
    words = sorted({w for w in p.split() if len(w) >= 6}, key=lambda w: s.count(w) or 10**9)
    for anchor in words[:3]:
        start = 0
        while (i := s.find(anchor, start)) >= 0:
            offset = p.find(anchor)
            window = s[max(0, i - offset - 20): i - offset + len(p) + 20]
            match = difflib.SequenceMatcher(None, p, window, autojunk=False)
            if sum(b.size for b in match.get_matching_blocks()) / len(p) >= OCR_MIN_MATCH:
                return True
            start = i + 1
    return False


def source_text(key: str, source: dict) -> str:
    CACHE.mkdir(exist_ok=True)
    path = CACHE / f"{key}.txt"
    if not path.exists():
        request = urllib.request.Request(source["text_url"], headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(request, timeout=120) as response:
            path.write_bytes(response.read())
    return path.read_text(encoding="utf-8", errors="replace")


def distance_m(a, b) -> float:
    lat1, lon1, lat2, lon2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((lat2 - lat1) / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2
    return 2 * 6_371_000 * math.asin(math.sqrt(h))


def point(p: dict, where: str) -> list[float]:
    lat, lon = p.get("lat"), p.get("lon")
    if not isinstance(lat, (int, float)) or not isinstance(lon, (int, float)) or not (-90 <= lat <= 90 and -180 <= lon <= 180):
        raise Problem(f"{where}: needs lat and lon")
    return [round(lat, 5), round(lon, 5)]


def build_journey(j: dict, sources: dict, texts: dict | None) -> dict:
    jid = j.get("id") or "?"
    for field in ("id", "title", "source", "travelled", "year", "method", "summary", "stops", "segments"):
        if not j.get(field):
            raise Problem(f"{jid}: missing {field}")
    if not re.fullmatch(r"[a-z0-9-]+", jid):
        raise Problem(f"{jid}: the id must be lower case letters, digits and hyphens")
    src = sources.get(j["source"])
    if src is None:
        raise Problem(f"{jid}: unknown source {j['source']}")
    if src["published"] >= PUBLIC_DOMAIN_BEFORE:
        raise Problem(f"{jid}: {src['book']} was published in {src['published']}, not before {PUBLIC_DOMAIN_BEFORE}")
    categories = j.get("categories") or []
    if not categories or any(c not in CATEGORIES for c in categories):
        raise Problem(f"{jid}: categories must be some of {CATEGORIES}")

    stops, located = [], {}
    for s in j["stops"]:
        where = f"{jid}/{s.get('id')}"
        for field in ("id", "name", "date", "placed", "chapter", "passage"):
            if not s.get(field):
                raise Problem(f"{where}: missing {field}")
        if s["id"] in {x["id"] for x in stops}:
            raise Problem(f"{where}: repeated stop id")
        words = len(s["passage"].split())
        if words > MAX_PASSAGE_WORDS:
            raise Problem(f"{where}: the passage is {words} words; keep it under {MAX_PASSAGE_WORDS}")
        if texts is not None and not in_source(s["passage"], texts[j["source"]], src.get("ocr", False)):
            raise Problem(f"{where}: the passage isn't in {src['book']}: {s['passage'][:60]}…")
        stop = {k: s[k] for k in ("id", "name", "date", "placed", "chapter", "passage")}
        if "lat" in s or "lon" in s:
            stop["at"] = point(s, where)
            located[s["id"]] = stop["at"]
        stops.append(stop)

    first = next((s for s in stops if "at" in s), None)
    if first is None:
        raise Problem(f"{jid}: no stop is placed on the map")
    segments, previous, length = [], first["id"], 0.0
    for seg in j["segments"]:
        where = f"{jid}: segment to {seg.get('to')}"
        if seg.get("to") not in located:
            raise Problem(f"{where}: the stop isn't placed")
        if seg.get("tier") not in TIERS:
            raise Problem(f"{where}: tier must be one of {TIERS}")
        if not seg.get("why"):
            raise Problem(f"{where}: say why it's drawn this way")
        line = [located[previous]] + [[round(a, 5), round(b, 5)] for a, b in seg.get("via", [])] + [located[seg["to"]]]
        length += sum(distance_m(a, b) for a, b in zip(line, line[1:]))
        segments.append({"from": previous, "to": seg["to"], "tier": seg["tier"], "why": seg["why"], "line": line})
        previous = seg["to"]

    ids = [s["id"] for s in stops]
    sections = []
    for sec in j.get("sections", []):
        if sec.get("from") not in ids or sec.get("to") not in ids or not sec.get("name"):
            raise Problem(f"{jid}: section {sec.get('name')} needs a name and stops that exist")
        # The app draws a section as the segments from its first stop to its last, so both must be on the line.
        start = next((i for i, g in enumerate(segments) if g["from"] == sec["from"]), -1)
        end = next((i for i, g in enumerate(segments) if g["to"] == sec["to"]), -1)
        if start < 0 or end < start:
            raise Problem(f"{jid}: section {sec['name']} must run between placed stops, in order")
        sections.append({"name": sec["name"], "from": sec["from"], "to": sec["to"]})

    # Only journeys someone can walk today are mapped (owner, Dec 7): every one needs a route.
    walk = j.get("walk_today") or {}
    pts = walk.get("points") or []
    if len(pts) < 2 or not walk.get("name") or not walk.get("note"):
        raise Problem(f"{jid}: walk_today needs a name, a note and at least two points; a journey that can't be walked today isn't mapped")
    for p in pts:
        if p.get("stop") and p["stop"] not in ids:
            raise Problem(f"{jid}: walk_today point {p['name']} names an unknown stop")
    walk_out = {
        "name": walk["name"], "note": walk["note"], "differs": walk.get("differs", ""),
        "points": [dict(name=p["name"], at=point(p, f"{jid}/walk"), **({"stop": p["stop"]} if p.get("stop") else {})) for p in pts],
    }

    then_lines = [then_line(t, jid) for t in j.get("then_lines", [])]
    how = [how_passage(h, jid, sources, texts) for h in j.get("how", [])]
    if how and "CAMPING" not in categories:
        # The camping category lists the journeys that carry these passages (Session H13).
        categories = categories + ["CAMPING"]

    out = {
        "id": jid, "title": j["title"], "author": src["author"], "book": src["book"], "published": src["published"],
        "edition": src["edition"], "publicDomain": src["public_domain"], "url": src["url"],
        "travelled": j["travelled"], "year": j["year"], "method": j["method"], "categories": categories,
        "summary": j["summary"], "context": j.get("context", ""), "lengthMeters": round(length),
        "stops": stops, "segments": segments, "sections": sections, "walkToday": walk_out,
        "pro": bool(j.get("pro", False)),
    }
    if then_lines:
        out["thenLines"] = then_lines
    if how:
        out["how"] = how
    return out


def how_passage(h: dict, jid: str, sources: dict, texts: dict | None) -> dict:
    """A "How they did it" passage (Session H13): a few lines from a period camping manual, shown on a
    journey like the one it describes. It's checked against its manual as a stop is against its book.
    Older apps skip the journeys file's `how` key, so this stays within format 2."""
    where = f"{jid}: how they did it ({h.get('about')})"
    for field in ("about", "source", "chapter", "passage"):
        if not h.get(field):
            raise Problem(f"{where}: missing {field}")
    src = sources.get(h["source"])
    if src is None:
        raise Problem(f"{where}: unknown source {h['source']}")
    if src["published"] >= PUBLIC_DOMAIN_BEFORE:
        raise Problem(f"{where}: {src['book']} was published in {src['published']}, not before {PUBLIC_DOMAIN_BEFORE}")
    words = len(h["passage"].split())
    if words > MAX_PASSAGE_WORDS:
        raise Problem(f"{where}: the passage is {words} words; keep it under {MAX_PASSAGE_WORDS}")
    if texts is not None and not in_source(h["passage"], texts[h["source"]], src.get("ocr", False)):
        raise Problem(f"{where}: the passage isn't in {src['book']}: {h['passage'][:60]}…")
    return {"about": h["about"], "author": src["author"], "book": src["book"], "published": src["published"],
            "url": src["url"], "chapter": h["chapter"], "passage": h["passage"]}


THEN_DIR = HERE / "then"


def then_line(t: dict, jid: str) -> dict:
    """How a place looked then (Session H07), such as an old ice front: lines from a file in then/.

    The journey gives a name, a note saying where the line comes from, and the file and key of its lines.
    Older apps skip the journeys file's `thenLines` key, so this stays within format 2.
    """
    where = f"{jid}: then line {t.get('name')}"
    if not t.get("name") or not t.get("note") or not t.get("file") or t.get("key") is None:
        raise Problem(f"{where} needs a name, a note, a file and a key")
    path = THEN_DIR / f"{t['file']}.json"
    if not path.exists():
        raise Problem(f"{where}: no file then/{t['file']}.json")
    lines = json.loads(path.read_text(encoding="utf-8"))["lines"].get(str(t["key"]))
    if not lines or any(len(line) < 2 for line in lines):
        raise Problem(f"{where}: then/{t['file']}.json has no lines of two points or more for {t['key']}")
    return {"name": t["name"], "note": t["note"], "lines": [[[round(a, 5), round(b, 5)] for a, b in line] for line in lines]}


def build(journeys_dir: Path, sources: dict, offline: bool) -> dict:
    raw = [json.loads(p.read_text(encoding="utf-8")) for p in sorted(journeys_dir.glob("*.json"))]
    texts = None
    if not offline:
        used = {j["source"] for j in raw} | {h["source"] for j in raw for h in j.get("how", []) if h.get("source")}
        texts = {key: source_text(key, sources[key]) for key in used if key in sources}
    journeys = [build_journey(j, sources, texts) for j in raw]
    if len({j["id"] for j in journeys}) != len(journeys):
        raise Problem("two journeys share an id")
    journeys.sort(key=lambda j: (CATEGORIES.index(j["categories"][0]), j["year"]))
    return {"version": FORMAT_VERSION, "categories": CATEGORIES, "journeys": journeys}


def free_v1(out: dict) -> dict:
    """The file for apps from before format 2: the free journeys only, in format 1 (no `pro` flag)."""
    free = [{k: v for k, v in j.items() if k != "pro"} for j in out["journeys"] if not j["pro"]]
    return {"version": 1, "categories": out["categories"], "journeys": free}


def with_revision(out: dict, previous: dict | None) -> dict:
    """[out] with the revision after [previous]'s, or the same one if nothing changed."""
    before = (previous or {}).get("revision", 0)
    same = previous is not None and before > 0 and {k: v for k, v in previous.items() if k != "revision"} == out
    return {"version": out["version"], "revision": before if same else before + 1, **{k: v for k, v in out.items() if k != "version"}}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--offline", action="store_true", help="skip checking passages against the sources")
    parser.add_argument("--check", action="store_true", help="write nothing; fail if the app's file isn't up to date")
    args = parser.parse_args()
    sources = json.loads((HERE / "sources.json").read_text(encoding="utf-8"))
    try:
        out = build(HERE / "journeys", sources, args.offline)
    except Problem as e:
        print(f"Problem: {e}", file=sys.stderr)
        return 1
    files = []
    for path, data in ((OUT, out), (OUT_V1, free_v1(out))):
        previous = json.loads(path.read_text(encoding="utf-8")) if path.exists() else None
        files.append((path, with_revision(data, previous), previous))
    if args.check:
        for path, data, previous in files:
            if data != previous:
                print(f"Problem: {path.relative_to(ROOT)} isn't up to date; run build.py", file=sys.stderr)
                return 1
        print(f"Revision {files[0][1]['revision']}: {len(out['journeys'])} journeys, up to date.")
        return 0
    for path, data, _ in files:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    pro = sum(j["pro"] for j in out["journeys"])
    print(f"Revision {files[0][1]['revision']}: {len(out['journeys'])} journeys ({pro} Pro), {sum(len(j['stops']) for j in out['journeys'])} stops -> {OUT.relative_to(ROOT)}")
    print(f"Revision {files[1][1]['revision']}: {len(files[1][1]['journeys'])} free journeys for older apps -> {OUT_V1.relative_to(ROOT)}")
    if args.offline:
        print("Passages weren't checked (--offline).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
