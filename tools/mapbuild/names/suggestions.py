"""Hikers' trail name suggestions (Session 22C): pull them into a sheet, review, apply.

    python tools/mapbuild/names/suggestions.py pull  name-suggestions.csv
        Pending suggestions, one row each, with a 7-day link to any sign photo and how many hikers
        independently sent the same name for the trail. Fill the "decision" column: accept or decline
        (leave it blank to decide later). You can fix the spelling in "name" before accepting.

    python tools/mapbuild/names/suggestions.py apply name-suggestions.csv
        Accepted names go into tools/mapbuild/official_names.csv (source "hiker", approved by hand), so
        the next trail build uses them; every decided row is marked accepted or declined on the server,
        which the hiker sees on the trail's page.

Needs SUPABASE_SERVICE_ROLE_KEY in the environment (the owner's; it reads every hiker's suggestions).
The sheet has no account IDs or emails: only what the hiker typed.
"""
import csv
import datetime
import json
import os
import sys
import urllib.parse
import urllib.request
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
OFFICIAL = HERE.parent / "official_names.csv"
URL = os.environ.get("SUPABASE_URL", "https://qnvpwiercwyguxycrchz.supabase.co")
TABLE = "trail_name_suggestions"
BUCKET = "name-photos"
PHOTO_LINK_SECONDS = 7 * 24 * 3600
SHEET = ["decision", "name", "current_name", "source", "link", "note", "photo", "same_from", "osm_edit",
         "trail_id", "created_at", "id"]
FIELDS = ["trail_id", "name", "state", "land", "source", "evidence", "osm_way", "approved_by_hand"]
UNNAMED_PREFIX = "Unnamed trail"


def key() -> str:
    k = os.environ.get("SUPABASE_SERVICE_ROLE_KEY", "").strip()
    if not k:
        sys.exit("Set SUPABASE_SERVICE_ROLE_KEY first (Supabase dashboard → Project Settings → API keys).")
    return k


def call(method: str, path: str, body=None, prefer: str | None = None):
    k = key()
    headers = {"apikey": k, "Authorization": f"Bearer {k}", "User-Agent": "RidgelineGPS-build/1.0"}
    data = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    if prefer:
        headers["Prefer"] = prefer
    req = urllib.request.Request(URL + path, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=60) as r:
        text = r.read().decode()
    return json.loads(text) if text else None


def osm_edit(trail_id: str) -> str:
    """The trail on OpenStreetMap's editor, as the app links it."""
    kind, number = trail_id[:1], trail_id[1:]
    if not number.isdigit():
        return ""
    if kind in "ukw":
        return f"https://www.openstreetmap.org/edit?way={number}"
    return f"https://www.openstreetmap.org/edit?relation={number}" if kind == "r" else ""


def same_from(rows: list[dict]) -> dict[str, int]:
    """For each suggestion, how many different hikers sent the same name (any case) for the same trail."""
    who = defaultdict(set)
    for r in rows:
        who[(r["trail_id"], r["name"].strip().lower())].add(r["user_id"])
    return {r["id"]: len(who[(r["trail_id"], r["name"].strip().lower())]) for r in rows}


def pull(out: str) -> None:
    rows = call("GET", f"/rest/v1/{TABLE}?status=eq.pending&order=trail_id,created_at&limit=5000")
    counts = same_from(rows)
    sheet = []
    for r in rows:
        photo = ""
        if r.get("photo_path"):
            signed = call("POST", f"/storage/v1/object/sign/{BUCKET}/{urllib.parse.quote(r['photo_path'])}",
                          {"expiresIn": PHOTO_LINK_SECONDS})
            photo = URL + "/storage/v1" + signed["signedURL"] if signed and signed.get("signedURL") else ""
        sheet.append({
            "decision": "", "name": r["name"], "current_name": r.get("current_name", ""), "source": r["source"],
            "link": r.get("link") or "", "note": r.get("note") or "", "photo": photo, "same_from": counts[r["id"]],
            "osm_edit": osm_edit(r["trail_id"]), "trail_id": r["trail_id"], "created_at": r["created_at"][:16],
            "id": r["id"],
        })
    with open(out, "w", encoding="utf-8-sig", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=SHEET)
        w.writeheader()
        w.writerows(sheet)
    print(f"{len(sheet)} pending suggestions → {out}")


def merge_official(accepted: list[dict], path: Path = OFFICIAL) -> int:
    """Adds or replaces [accepted] names in official_names.csv, by trail ID; returns how many."""
    existing = []
    if path.exists():
        with open(path, encoding="utf-8-sig", newline="") as fh:
            existing = list(csv.DictReader(fh))
    by_id = {r["trail_id"]: r for r in existing}
    for r in accepted:
        evidence = "; ".join(x for x in (r["source"], r.get("link", ""), r.get("note", "")) if x)
        old = by_id.get(r["trail_id"], {})
        by_id[r["trail_id"]] = {
            "trail_id": r["trail_id"], "name": r["name"].strip(), "state": old.get("state", ""),
            "land": old.get("land", ""), "source": "hiker", "evidence": evidence[:300],
            "osm_way": old.get("osm_way", "") or osm_edit(r["trail_id"]), "approved_by_hand": "yes",
        }
    rows = sorted(by_id.values(), key=lambda r: (r.get("state", ""), r.get("land", ""), r["name"]))
    with open(path, "w", encoding="utf-8-sig", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=FIELDS, extrasaction="ignore")
        w.writeheader()
        w.writerows(rows)
    return len(accepted)


def apply(src: str) -> None:
    with open(src, encoding="utf-8-sig", newline="") as fh:
        rows = list(csv.DictReader(fh))
    decided = [(r, r["decision"].strip().lower()) for r in rows if r["decision"].strip()]
    bad = [r["decision"] for r, d in decided if d not in ("accept", "decline")]
    if bad:
        sys.exit(f"Decisions must be accept or decline; found {sorted(set(bad))}")
    accepted = [r for r, d in decided if d == "accept"]
    twice = {r["trail_id"] for r in accepted if sum(a["trail_id"] == r["trail_id"] for a in accepted) > 1}
    if twice:
        sys.exit(f"More than one name accepted for {sorted(twice)}: keep one")
    print(f"{merge_official(accepted)} names added to {OFFICIAL}")
    now = datetime.datetime.now(datetime.timezone.utc).isoformat()
    for r, d in decided:
        status = "accepted" if d == "accept" else "declined"
        call("PATCH", f"/rest/v1/{TABLE}?id=eq.{r['id']}", {"status": status, "reviewed_at": now},
             prefer="return=minimal")
    print(f"{len(decided)} suggestions marked on the server ({len(accepted)} accepted)")
    print("They reach the app with the next trail build and publish.")


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] not in ("pull", "apply"):
        sys.exit(__doc__)
    {"pull": pull, "apply": apply}[sys.argv[1]](sys.argv[2])
