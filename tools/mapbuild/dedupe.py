"""Tidies a state's trails before they're written: one trail mapped twice becomes one, and pieces of one
trail split by a gap become one trail (Session 14B).

OpenStreetMap often has the same trail as a route relation and as named ways ("Precipice Trail" and
"The Precipice Trail"), a short named path inside a longer route of a related name ("Angels Landing
Trail" inside "Angels Landing Trail--West Rim Trail"), or one trail broken where the ways don't touch.

    kept, aliases = tidy(trails, proj)

`trails` are (id, name, tags, parts, length) as trails.py builds them; `aliases` maps each dropped ID to
the trail that replaced it, so the app can send saved trails and old links to the right one.
"""
import re
from collections import defaultdict

import numpy as np

COVER_SAMPLE_M = 20.0   # points this far apart along a trail are checked against the other
COVER_TOLERANCE_M = 20.0
COVERED_FRACTION = 0.9  # a trail this much on top of another (with a related name) is the same trail
JOIN_GAP_M = 100.0      # same-named pieces this close are one trail
JOIN_OVERLAP_MAX = 0.5  # ...unless they mostly overlap (then the covered rule decides)

# Words that don't tell trails apart, and names too generic to join on.
FILLER = {"the", "trail", "trails", "path", "tr", "trl", "footpath", "track", "route"}
GENERIC = {"", "connector", "loop", "spur", "access", "cutoff", "cut off", "shortcut", "nature", "service road",
           "fire road", "unnamed", "bike path", "multi use", "multi-use", "greenway", "boardwalk", "footbridge"}


def tokens(name: str) -> tuple[str, ...]:
    """Name words without filler: "The Precipice Trail" -> ("precipice",)."""
    words = re.findall(r"[a-z0-9]+", name.lower().replace("'", "").replace("’", ""))
    return tuple(w for w in words if w not in FILLER)


def _related(a: tuple, b: tuple) -> bool:
    """a's words all appear in b, in order (so "angels landing" is in "angels landing west rim")."""
    if not a or " ".join(a) in GENERIC:
        return False
    n = len(a)
    return any(b[i:i + n] == a for i in range(len(b) - n + 1))


def _rank(t) -> tuple:
    """Which of two copies to keep: a route relation, then the longer, then the lower ID."""
    tid, _, _, _, length = t
    return (0 if tid.startswith("r") else 1, -length, tid)


def tidy(trails: list, proj) -> tuple[list, dict[str, str]]:
    import shapely
    from trails import line_length

    if not trails:
        return trails, {}
    by_id = {t[0]: t for t in trails}
    names = {t[0]: tokens(t[1]) for t in trails}
    lines = {t[0]: proj.geoms(shapely.MultiLineString([p for p in t[3]])) for t in trails}
    ids = list(by_id)
    tree = shapely.STRtree([lines[i] for i in ids])

    def covered(a: str, b: str) -> float:
        pts = proj.points(by_id[a][3], COVER_SAMPLE_M)
        return float(np.mean(shapely.dwithin(pts, lines[b], COVER_TOLERANCE_M))) if len(pts) else 0.0

    # 1. Copies: a trail lying on another whose name contains its name. Best-ranked trails go first, so
    #    a pair of copies keeps the better one.
    alias: dict[str, str] = {}
    order = sorted(trails, key=_rank)
    for t in reversed(order):  # worst first: each is dropped into a better trail if one covers it
        a = t[0]
        for j in tree.query(lines[a], predicate="dwithin", distance=COVER_TOLERANCE_M):
            b = ids[j]
            if b == a or b in alias:
                continue
            # Same name: the better-ranked copy stays. A name inside the other's: the narrower one goes.
            if names[a] == names[b]:
                if _rank(by_id[b]) > _rank(t):
                    continue
            elif not _related(names[a], names[b]):
                continue
            if covered(a, b) >= COVERED_FRACTION:
                alias[a] = b
                break

    def target(i: str) -> str:
        while i in alias:
            i = alias[i]
        return i

    # 2. Pieces: the same name, close but not on top of each other.
    left = [t for t in order if t[0] not in alias]
    parent = {t[0]: t[0] for t in left}

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    left_ids = [t[0] for t in left]
    left_tree = shapely.STRtree([lines[i] for i in left_ids])
    for t in left:
        a = t[0]
        if " ".join(names[a]) in GENERIC:
            continue
        for j in left_tree.query(lines[a], predicate="dwithin", distance=JOIN_GAP_M):
            b = left_ids[j]
            if b == a or names[b] != names[a] or find(a) == find(b):
                continue
            if max(covered(a, b), covered(b, a)) > JOIN_OVERLAP_MAX:
                continue
            ra, rb = find(a), find(b)
            # The better-ranked root stays the group's ID.
            keep, drop = (ra, rb) if _rank(by_id[ra]) <= _rank(by_id[rb]) else (rb, ra)
            parent[drop] = keep

    groups = defaultdict(list)
    for t in left:
        groups[find(t[0])].append(t)
    kept = []
    for root, members in groups.items():
        base = by_id[root]
        if len(members) == 1:
            kept.append(base)
            continue
        parts = [p for m in members for p in m[3]]
        # The longest line stays first: it's the one the start and the profile come from.
        parts.sort(key=line_length, reverse=True)
        kept.append((root, base[1], base[2], parts, sum(m[4] for m in members)))
        for m in members:
            if m[0] != root:
                alias[m[0]] = root
    resolved = {a: target(a) for a in alias}
    kept.sort(key=lambda t: t[0])
    return kept, resolved
