"""Turn the owner's reviewed list into the names the trail build applies.

    python tools/mapbuild/names/make_official_names.py unnamed-trails-Official.csv tools/mapbuild

Reads the "New Official Name" column (blank: still unnamed). Each name is tidied (spaces, and capitals for
words written in lower case: "corbett's glen Trail" -> "Corbett's Glen Trail"), then either:
  - goes into official_names.csv, which build_state applies to the trail with that ID, or
  - goes into names/names-to-check.csv with the reason, when it looks like a label rather than a name
    ("Unmaintained Track"), only the park's name ("Ohiopyle State Park Trail"), or a long-distance trail
    ("Appalachian Trail": a piece outside the trail's own route may be an old route or a side trail).
A name moved from names-to-check.csv into official_names.csv by hand is kept on the next run.
"""
import csv, re, sys
from pathlib import Path

SMALL = {"of", "the", "and", "to", "at", "on", "in", "a", "an", "by", "for", "via"}
GENERIC = set("""
trail trails track tracks path paths loop spur connector connectors road rd way route unmaintained maintained
horse equestrian bike bikes biking mountain mtb walking hiking hike foot nature fitness neighborhood new old
emergency access service motorcycle motorbike dirt dirtbike singletrack single atv ohv nordic ski snowmobile
unofficial nonsystem non-system social informal user-created cutoff cut-off shortcut fire break firebreak
utility powerline pipeline multi use multi-use multiuse paved unpaved gravel portage water canoe
""".split())
LONG_TRAILS = ("appalachian trail", "pacific crest", "continental divide", "florida trail", "arizona trail",
               "benton mackaye", "ice age trail", "north country trail", "colorado trail", "pinhoti",
               "iron belle", "long trail", "mountains-to-sea", "mountains to sea", "superior hiking trail",
               "buckeye trail", "pacific northwest trail", "great divide", "american discovery", "potomac heritage",
               "natchez trace", "ozark highlands trail", "ouachita trail", "tahoe rim trail", "john muir trail",
               "wonderland trail", "foothills trail", "sheltowee", "allegheny trail", "finger lakes trail",
               "cohos trail", "catamount trail", "palouse to cascades", "great western trail", "centennial trail")
PARK_WORDS = ("state park", "national forest", "national park", "state forest", "recreation area",
              "wildlife area", "county park", "regional park", "national recreation area", "preserve")


def tidy(name: str) -> str:
    name = re.sub(r"\s+", " ", name).strip(" .,;:-")
    words = name.split(" ")
    out = []
    for i, w in enumerate(words):
        if w[:1].islower() and not (i and w in SMALL):
            w = w[:1].upper() + w[1:]
        out.append(w)
    return " ".join(out)


def problem(name: str, land: str) -> str:
    low = name.lower()
    words = re.findall(r"[a-z]+(?:-[a-z]+)?", low)
    if not words or all(w in GENERIC for w in words):
        return "a label, not a name"
    if any(w in low for w in ("unofficial", "nonsystem", "non-system", "social trail", "informal")):
        return "says it isn't an official trail"
    if any(t in low for t in LONG_TRAILS):
        return "long-distance trail: check this piece is on it"
    rest = low
    for w in ("trail", "trails", "loop", "path"):
        rest = re.sub(rf"\b{w}\b", "", rest)
    rest = rest.strip()
    if land and rest and rest == land.lower().strip():
        return "only the land's name"
    if any(p in rest for p in PARK_WORDS) and len(rest.split()) <= 5:
        return "only a park's name"
    if not TRAIL_WORD.search(name):
        return "no trail word: may be a place (a creek, a park), not the trail"
    return ""


TRAIL_WORD = re.compile(r"\b(?:trail|trails|loop|path|paths|trace|way|route|cutoff|spur|connector|greenway|track|"
                        r"walk|boardwalk|run|ridge|pass|rails?)\b", re.I)


FIELDS = ["trail_id", "name", "state", "land", "source", "evidence", "osm_way", "approved_by_hand"]


def main(src: str, out_dir: str) -> None:
    out = Path(out_dir)
    applied_path = out / "official_names.csv"
    check_path = out / "names" / "names-to-check.csv"
    kept = {}
    if applied_path.exists():  # hand-approved names stay
        with open(applied_path, encoding="utf-8-sig", newline="") as fh:
            kept = {r["trail_id"]: r for r in csv.DictReader(fh) if r.get("approved_by_hand") == "yes"}
    with open(src, encoding="utf-8-sig", newline="") as fh:
        rows = list(csv.DictReader(fh))
    applied, check = [], []
    seen = set()
    for r in rows:
        raw = (r.get("New Official Name") or "").strip()
        if not raw:
            continue
        name = tidy(raw)
        seen.add(r["trail_id"])
        base = {"trail_id": r["trail_id"], "name": name, "state": r["state"], "land": r["land"],
                "source": r.get("auto_from") or "owner", "evidence": r.get("edit_comment", ""),
                "osm_way": r["osm_way"]}
        if r["trail_id"] in kept:
            applied.append({**base, "name": kept[r["trail_id"]]["name"], "approved_by_hand": "yes"})
            continue
        why = problem(name, r["land"])
        if why:
            check.append({**base, "reason": why})
        else:
            applied.append({**base, "approved_by_hand": ""})
    # Approved names not in this sheet (hikers' suggestions from names/suggestions.py) stay as they are.
    applied += [{f: r.get(f, "") for f in FIELDS} for tid, r in kept.items() if tid not in seen]
    applied.sort(key=lambda r: (r["state"], r["land"], r["name"]))
    check.sort(key=lambda r: (r["reason"], r["name"]))
    fields = FIELDS
    with open(applied_path, "w", encoding="utf-8-sig", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=fields)
        w.writeheader()
        w.writerows(applied)
    with open(check_path, "w", encoding="utf-8-sig", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=["reason"] + fields[:-1])
        w.writeheader()
        w.writerows(check)
    print(f"{len(applied)} names to apply ({applied_path}), {len(check)} to check ({check_path})")
    from collections import Counter
    for why, n in Counter(r["reason"] for r in check).most_common():
        print(f"  {why}: {n}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
