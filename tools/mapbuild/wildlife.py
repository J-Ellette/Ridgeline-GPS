"""
Wildlife and plants near each trail, from iNaturalist research-grade observations in GBIF's monthly
snapshot on AWS (s3://gbif-open-data-us-east-1, read anonymously; no account or API limits).

    python tools/mapbuild/wildlife.py              # extract the latest snapshot's US records (cached)
    python tools/mapbuild/trails.py --all          # uses the extract to add species to each trail

Used by trails.py: per trail, the species seen within CORRIDOR_M of it, how many observations, and in
which months. Only records under LICENCES are used (see the build sheet's licensing decision); widening
it later is a one-line change and a rebuild. Records with obscured or imprecise locations (sensitive
species, private locations) are left out rather than sharpened.
"""
from __future__ import annotations

import concurrent.futures as cf
import datetime
import json
import re
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
WORK = HERE / "work" / "wildlife"
BUCKET = "gbif-open-data-us-east-1"
INATURALIST = "50c9509d-22c7-4a22-a47d-8c48425ef4a7"  # iNaturalist research-grade observations on GBIF
# Licences we use. CC BY-NC (most of iNaturalist) is left out while the app is sold; adding it is a
# one-line change here ("CC_BY_NC_4_0") and a rebuild.
LICENCES = ("CC0_1_0", "CC_BY_4_0")
MAX_UNCERTAINTY_M = 250   # obscured records carry uncertainties of kilometres; these are left out
CORRIDOR_M = 100          # how close to the trail an observation must be
MAX_SPECIES = 40          # per trail, the most-seen
MIN_OBSERVATIONS = 2      # a species seen once near a trail isn't listed
MIN_EXTRACT = 1_000_000   # fewer US observations than this means the snapshot or its vocabulary changed
USER_AGENT = "RidgelineGPS-mapbuild/1.0"


def log(msg: str) -> None:
    print(msg, flush=True)


def latest_snapshot() -> str:
    """The newest monthly snapshot date (e.g. 2026-11-01)."""
    url = f"https://{BUCKET}.s3.us-east-1.amazonaws.com/?list-type=2&prefix=occurrence/&delimiter=/"
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": USER_AGENT}), timeout=60) as r:
        dates = re.findall(r"<Prefix>occurrence/(\d{4}-\d{2}-\d{2})/</Prefix>", r.read().decode())
    return max(dates)


def observations(snapshot: str | None = None) -> Path:
    """Extracts US iNaturalist observations (allowed licences, precise locations) into a local Parquet
    file, cached per snapshot. About 1,200 of the snapshot's ~10,000 files hold iNaturalist's records;
    a first pass over the small dataset column finds them, then only those are read in full."""
    import duckdb

    snapshot = snapshot or latest_snapshot()
    out = WORK / f"inat-us-{snapshot}.parquet"
    if out.exists():
        log(f"Using {out.name}")
        return out
    WORK.mkdir(parents=True, exist_ok=True)
    con = duckdb.connect()
    con.execute(f"INSTALL httpfs; LOAD httpfs; SET s3_region='us-east-1'; SET threads=48; SET temp_directory='{(WORK / 'tmp').as_posix()}'")
    glob = f"s3://{BUCKET}/occurrence/{snapshot}/occurrence.parquet/*"
    t0 = time.time()
    files = [f for (f,) in con.execute(f"""SELECT DISTINCT filename FROM read_parquet('{glob}', filename=true)
                                          WHERE datasetkey = '{INATURALIST}'""").fetchall()]
    log(f"GBIF {snapshot}: iNaturalist records in {len(files)} files ({time.time() - t0:.0f} s)")
    licences = ", ".join(f"'{x}'" for x in LICENCES)
    part = out.with_suffix(".part")
    con.execute(f"""
        COPY (
          SELECT species, kingdom, class, decimallongitude AS lon, decimallatitude AS lat, CAST(month AS TINYINT) AS month
          FROM read_parquet({files})
          WHERE datasetkey = '{INATURALIST}' AND countrycode = 'US' AND license IN ({licences})
            AND species IS NOT NULL AND month IS NOT NULL
            -- GBIF's vocabulary changed in Dec 2026 (PRESENT became DETECTED): leave out only absences.
            AND (occurrencestatus IS NULL OR occurrencestatus NOT IN ('ABSENT', 'NOT_DETECTED'))
            AND decimallatitude IS NOT NULL AND decimallongitude IS NOT NULL
            AND (coordinateuncertaintyinmeters IS NULL OR coordinateuncertaintyinmeters <= {MAX_UNCERTAINTY_M})
            AND kingdom IN ('Animalia', 'Plantae', 'Fungi')
          ORDER BY lon
        ) TO '{part.as_posix()}' (FORMAT PARQUET, COMPRESSION ZSTD)""")
    n = con.execute(f"SELECT count(*), count(DISTINCT species) FROM read_parquet('{part.as_posix()}')").fetchone()
    if n[0] < MIN_EXTRACT:
        part.unlink()
        raise RuntimeError(f"GBIF {snapshot}: only {n[0]:,} US observations matched; check the snapshot's columns "
                           f"and values before publishing (expected about 9 million)")
    part.replace(out)
    log(f"Wrote {out.name}: {n[0]:,} observations of {n[1]:,} species in {time.time() - t0:.0f} s")
    return out


# Groups the app shows (its SpeciesGroup names), from GBIF's classification.
def group(kingdom: str, cls: str | None) -> str:
    if kingdom == "Plantae":
        return "PLANT"
    if kingdom == "Fungi":
        return "FUNGUS"
    return {"Aves": "BIRD", "Mammalia": "MAMMAL", "Reptilia": "REPTILE", "Squamata": "REPTILE",
            "Testudines": "REPTILE", "Crocodylia": "REPTILE", "Amphibia": "AMPHIBIAN", "Insecta": "INSECT",
            "Arachnida": "ARACHNID", "Actinopterygii": "FISH", "Teleostei": "FISH", "Elasmobranchii": "FISH", "Gastropoda": "MOLLUSC",
            "Bivalvia": "MOLLUSC", "Cephalopoda": "MOLLUSC"}.get(cls or "", "OTHER_ANIMAL")


def pick_english(results: list[dict]) -> str | None:
    """ITIS's English name (the US authority for common names; if it lists several, the one most
    sources use), else the one most of GBIF's sources agree on. GBIF's "eng" names include some mislabelled Spanish, French and German
    ones, which agreement outvotes."""
    votes, spellings = {}, {}
    for x in results:
        name = (x.get("vernacularName") or "").strip()
        if x.get("language") != "eng" or not name:
            continue
        norm = re.sub(r"[-\s]+", " ", name.lower())
        itis, total = votes.get(norm, (0, 0))
        votes[norm] = (itis + ("ITIS" in str(x.get("source", ""))), total + 1)
        spellings.setdefault(norm, {}).setdefault(name, 0)
        spellings[norm][name] += 1
    if not votes:
        return None
    best = max(votes, key=lambda n: (votes[n], n))
    # The commonest spelling, preferring one with capitals and hyphens ("Golden-mantled Ground Squirrel").
    return max(spellings[best], key=lambda v: (spellings[best][v], "-" in v, v != v.lower()))


class Names:
    """English common names from GBIF (matching the scientific name, preferring iNaturalist's name),
    cached on disk. Species are identified by scientific name: GBIF's snapshot now mixes numeric and new
    text taxon keys, so its keys aren't stable enough to store."""

    def __init__(self):
        self.path = WORK / "common-names.json"
        self.names: dict[str, str | None] = json.loads(self.path.read_text()) if self.path.exists() else {}

    @staticmethod
    def _json(url: str):
        for attempt in range(4):
            try:
                req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
                with urllib.request.urlopen(req, timeout=60) as r:
                    return json.load(r)
            except Exception:
                if attempt == 3:
                    raise
                time.sleep(2 ** attempt)

    def _lookup(self, scientific: str) -> tuple[str, str | None]:
        try:
            match = self._json("https://api.gbif.org/v1/species/match?" + urllib.parse.urlencode({"name": scientific, "rank": "SPECIES"}))
            key = match.get("usageKey") if match.get("matchType") in ("EXACT", "FUZZY") else None
            if key is None:
                return scientific, None
            results = self._json(f"https://api.gbif.org/v1/species/{key}/vernacularNames?limit=300").get("results", [])
        except Exception:
            return scientific, None
        return scientific, pick_english(results)

    def fetch(self, scientific_names) -> None:
        missing = sorted(set(scientific_names) - self.names.keys())
        if not missing:
            return
        log(f"  looking up {len(missing)} common names")
        with cf.ThreadPoolExecutor(8) as pool:
            for i, (sci, name) in enumerate(pool.map(self._lookup, missing), 1):
                self.names[sci] = name
                if i % 2000 == 0:
                    log(f"    {i}/{len(missing)}")
                    self.save()
        self.save()

    def save(self) -> None:
        tmp = self.path.with_suffix(".part")
        tmp.write_text(json.dumps(self.names))
        tmp.replace(self.path)

    def __getitem__(self, scientific: str) -> str | None:
        name = self.names.get(scientific)
        return name[:1].upper() + name[1:] if name else None


class Wildlife:
    """The observations around one state's trails, matched to trails."""

    def __init__(self, parquet: Path, bounds: tuple[float, float, float, float], proj, names: Names):
        import duckdb
        import numpy as np
        import shapely

        w, s, e, n = bounds
        rows = duckdb.connect().execute(f"""SELECT species, kingdom, class, lon, lat, month FROM '{parquet.as_posix()}'
                                            WHERE lon BETWEEN {w} AND {e} AND lat BETWEEN {s} AND {n}""").fetchnumpy()
        self.count = len(rows["species"])
        self.sci, self.code = np.unique(np.asarray(rows["species"], dtype=object), return_inverse=True) if self.count else ([], None)
        self.group = {}
        for i, (kingdom, cls) in enumerate(zip(rows["kingdom"], rows["class"])):
            self.group.setdefault(int(self.code[i]), group(kingdom, cls))
        self.month = np.asarray(rows["month"], dtype=np.int64)
        xy = np.column_stack(proj.t.transform(rows["lon"], rows["lat"])) if self.count else None
        self.tree = shapely.STRtree(shapely.points(xy)) if self.count else None
        self.names = names

    def near(self, line_xy) -> list[tuple[str, str, int, int]]:
        """[(scientific name, group, observations, month bits with bit 0 = January)], most-seen first."""
        import numpy as np

        if self.tree is None:
            return []
        idx = np.unique(self.tree.query(line_xy, predicate="dwithin", distance=CORRIDOR_M))
        if not len(idx):
            return []
        codes, months = self.code[idx], self.month[idx]
        out = []
        for c in np.unique(codes):
            sel = codes == c
            count = int(sel.sum())
            if count < MIN_OBSERVATIONS:
                continue
            bits = 0
            for m in np.unique(months[sel]):
                if 1 <= m <= 12:
                    bits |= 1 << int(m - 1)
            out.append((str(self.sci[c]), self.group[int(c)], count, bits))
        out.sort(key=lambda x: (-x[2], x[0]))
        return out[:MAX_SPECIES]


def species_table(trail_species: list[list[tuple]], names: Names) -> tuple[list[list], list[list[list[int]]]]:
    """A file's species list ([[scientific, English or null, group], ...]) and each trail's entries as
    [[index into that list, observations, month bits], ...]."""
    groups = {sci: grp for entries in trail_species for sci, grp, _, _ in entries}
    names.fetch(groups)
    order = sorted(groups)
    index = {sci: i for i, sci in enumerate(order)}
    table = [[sci, names[sci], groups[sci]] for sci in order]
    return table, [[[index[sci], n, bits] for sci, _, n, bits in entries] for entries in trail_species]


def credit(snapshot: str) -> str:
    return (f"Wildlife: iNaturalist contributors via GBIF.org (occurrence snapshot {snapshot}; "
            f"research-grade observations licensed CC0 or CC BY 4.0)")


if __name__ == "__main__":
    p = observations(sys.argv[1] if len(sys.argv) > 1 else None)
    print(p)
