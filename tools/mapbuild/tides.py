"""Tide stations for the phone (Session D01): NOAA CO-OPS harmonic constants and subordinate-station offsets,
in one small file, so the app can work out the tide for any day with no connection.

    python tools/mapbuild/tides.py            # into work/tides/
    python tools/mapbuild/tides.py --publish  # ... then tides/v1/ on R2 (.github/workflows/tides-yearly.yml)

Source: NOAA CO-OPS metadata API (public domain), https://api.tidesandcurrents.noaa.gov/mdapi/prod/:

- every harmonic (reference) station's constituents (amplitude in metres and Greenwich phase) and its datums,
  one request per station, one request a second;
- every subordinate station's offsets from its reference station (minutes for the high and low tide times;
  a ratio, R, or feet to add, F, for their heights), in one request;
- NOAA's own high and low predictions for each reference station over three days, to check ours against.

Each reference station goes in only if the phone's maths (tidepredict.py, the same as Tides.kt) gets NOAA's highs
and lows within Check.FEET, and their times within Check.MINUTES unless the heights agree within
Check.FLAT_FEET: NOAA predicts some shallow-water stations (Anchorage) with more constituents than its API lists,
and those would be wrong on the phone. A subordinate station goes in when its reference station does. work/tides/check.json lists every station's result.

A reference station's height above mean lower low water (MLLW) at time t is

    (MSL - MLLW) + sum over constituents of f * H * cos(speed * t + (V0 + u) - phase)

which the app works out (core/model Tides.kt). A subordinate station's highs and lows are its reference
station's, moved by its offsets, as NOAA's own tables are made.

The file is gzipped JSON:

    {"format": "ridgeline-tides", "format_version": 1, "date": "2026-12-15",
     "constituents": ["M2", "S2", ...],
     "stations": [{"id", "name", "state", "lat", "lon", "zone", "z0": MSL above MLLW (m),
                   "a": [amplitude, mm per constituent], "p": [Greenwich phase, tenths of a degree]}],
     "subordinate": [{"id", "name", "state", "lat", "lon", "zone", "ref", "th", "tl" (minutes),
                      "hh", "hl" (height offsets), "adj": "R" or "F"}]}

A station's "zone" is the IANA time zone NOAA's own tables are in, from its standard offset and whether it
observes daylight saving time.
"""
from __future__ import annotations

import argparse
import datetime
import gzip
import hashlib
import json
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import tidepredict  # noqa: E402
OUT = HERE / "work" / "tides"
API = "https://api.tidesandcurrents.noaa.gov/mdapi/prod/webapi"
UA = "RidgelineGPS-build/1.0"
FORMAT_VERSION = 1
PAUSE = 1.0  # seconds between requests: NOAA blocks a client that asks faster for a while
DATA_API = "https://api.tidesandcurrents.noaa.gov/api/prod/datagetter"

# NOAA's 37 constituents, in the order its harcon lists them.
CONSTITUENTS = (
    "M2", "S2", "N2", "K1", "M4", "O1", "M6", "MK3", "S4", "MN4", "NU2", "S6", "MU2", "2N2", "OO1", "LAM2", "S1",
    "M1", "J1", "MM", "SSA", "SA", "MSF", "MF", "RHO", "Q1", "T2", "R2", "2Q1", "P1", "2SM2", "M3", "L2", "2MK3",
    "K2", "M8", "MS4",
)

# (standard offset from UTC in hours, observes daylight saving) -> the zone NOAA's tables use.
ZONES = {
    (-5, True): "America/New_York", (-6, True): "America/Chicago", (-7, True): "America/Denver",
    (-7, False): "America/Phoenix", (-8, True): "America/Los_Angeles", (-9, True): "America/Anchorage",
    (-10, True): "America/Adak", (-10, False): "Pacific/Honolulu", (-4, False): "America/Puerto_Rico",
    (-4, True): "America/Halifax", (-11, False): "Pacific/Pago_Pago", (10, False): "Pacific/Guam",
    (12, False): "Pacific/Kwajalein", (-5, False): "America/Panama", (-6, False): "America/Belize",
    (9, False): "Pacific/Palau", (11, False): "Pacific/Pohnpei", (-8, False): "Etc/GMT+8", (-9, False): "Etc/GMT+9",
}


def log(*a):
    print(*a, file=sys.stderr, flush=True)


def get_json(url: str, attempts: int = 5) -> dict:
    for i in range(attempts):
        try:
            time.sleep(PAUSE)
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=60) as r:
                return json.load(r)
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as e:
            if i == attempts - 1:
                raise
            # 403 and 429 are NOAA's "too fast": wait minutes, not seconds.
            slow = isinstance(e, urllib.error.HTTPError) and e.code in (403, 429)
            wait = 60 * (i + 1) if slow else 2 ** i
            log(f"  retry in {wait} s {url}: {e}")
            time.sleep(wait)
    raise AssertionError


def zone(tzcorr, dst) -> str | None:
    try:
        return ZONES.get((int(tzcorr), bool(dst)))
    except (TypeError, ValueError):
        return None


def reference(raw: dict) -> dict | None:
    """One reference station from its expanded metadata (harcon and datums), or None if it can't predict."""
    hc = (raw.get("harmonicConstituents") or {}).get("HarmonicConstituents") or []
    datums = {d["name"]: d["value"] for d in (raw.get("datums") or {}).get("datums") or [] if d.get("value") is not None}
    if "MSL" not in datums or "MLLW" not in datums:
        return None
    by = {c["name"]: c for c in hc}
    if "M2" not in by and "K1" not in by:
        return None
    amps, phases = [], []
    for name in CONSTITUENTS:
        c = by.get(name)
        amps.append(int(round(float(c["amplitude"]) * 1000)) if c else 0)
        phases.append(int(round(float(c["phase_GMT"]) * 10)) % 3600 if c else 0)
    if not any(amps):
        return None
    z = zone(raw.get("timezonecorr"), raw.get("observedst"))
    if z is None:
        return None
    return {
        "id": raw["id"], "name": raw["name"].strip(), "state": raw.get("state") or "",
        "lat": round(float(raw["lat"]), 5), "lon": round(float(raw["lng"]), 5), "zone": z,
        "z0": round(float(datums["MSL"]) - float(datums["MLLW"]), 3), "a": amps, "p": phases,
    }


def subordinate(raw: dict, refs: dict[str, dict]) -> dict | None:
    """One subordinate station with its offsets, if its reference station is in the file."""
    o = raw.get("tidepredoffsets") or {}
    ref = refs.get(o.get("refStationId"))
    adj = o.get("heightAdjustedType")
    if ref is None or adj not in ("R", "F"):
        return None
    keys = ("timeOffsetHighTide", "timeOffsetLowTide", "heightOffsetHighTide", "heightOffsetLowTide")
    if any(o.get(k) is None for k in keys):
        return None
    if adj == "R" and (o["heightOffsetHighTide"] <= 0 or o["heightOffsetLowTide"] <= 0):
        return None
    # Subordinate stations don't say whether they observe DST; one in its reference station's standard zone does
    # as that one does, and otherwise as places in that offset usually do.
    tz = raw.get("timezonecorr")
    ref_std = next((k[0] for k, v in ZONES.items() if v == ref["zone"]), None)
    z = ref["zone"] if tz == ref_std else zone(tz, tz not in (-10, -4, -11, 10, 12, 9, 11))
    if z is None:
        return None
    return {
        "id": raw["id"], "name": raw["name"].strip(), "state": raw.get("state") or "",
        "lat": round(float(raw["lat"]), 5), "lon": round(float(raw["lng"]), 5), "zone": z, "ref": ref["id"],
        "th": int(o["timeOffsetHighTide"]), "tl": int(o["timeOffsetLowTide"]),
        "hh": float(o["heightOffsetHighTide"]), "hl": float(o["heightOffsetLowTide"]), "adj": adj,
    }


class Check:
    """Our highs and lows against NOAA's published ones for the same days."""
    DAYS = 3
    MINUTES = 20   # a once-a-day tide's flat turn (Pensacola) moves its time by up to a quarter hour
    FEET = 0.25

    @staticmethod
    def extremes_feet(curve: "tidepredict.Curve", hours: float):
        return [(t, m * tidepredict.FEET_PER_METER, high) for t, m, high in curve.extremes(hours)]

    @staticmethod
    def compare(noaa, ours) -> tuple[float, float]:
        """The worst time (minutes) and height (feet) differences, matching each of NOAA's to our nearest of its kind."""
        worst_m = worst_f = 0.0
        for t, ft, high in noaa:
            same = [o for o in ours if o[2] == high]
            if not same:
                return float("inf"), float("inf")
            o = min(same, key=lambda o: abs((o[0] - t).total_seconds()))
            worst_m = max(worst_m, abs((o[0] - t).total_seconds()) / 60)
            worst_f = max(worst_f, abs(o[1] - ft))
        return worst_m, worst_f

    # Where the heights agree this closely, a later or earlier time is the flat stand of a small once-a-day tide
    # (the Gulf coast): the water is nearly still for an hour at the turn, so its minute isn't well defined.
    FLAT_FEET = 0.1

    @classmethod
    def good(cls, minutes: float, feet: float) -> bool:
        return feet <= cls.FEET and (minutes <= cls.MINUTES or feet <= cls.FLAT_FEET)

    @classmethod
    def station(cls, s: dict, start: datetime.date) -> tuple[float, float]:
        end = start + datetime.timedelta(days=cls.DAYS - 1)
        d = get_json(f"{DATA_API}?product=predictions&application=RidgelineGPS&begin_date={start:%Y%m%d}"
                     f"&end_date={end:%Y%m%d}&datum=MLLW&station={s['id']}&time_zone=gmt&interval=hilo&units=english&format=json")
        noaa = [(datetime.datetime.strptime(x["t"], "%Y-%m-%d %H:%M").replace(tzinfo=datetime.timezone.utc), float(x["v"]), x["type"] == "H")
                for x in d.get("predictions") or []]
        if not noaa:
            return float("inf"), float("inf")
        t0 = noaa[0][0] - datetime.timedelta(hours=6)
        hours = (noaa[-1][0] - t0).total_seconds() / 3600 + 6
        constituents = [(n, a / 1000, p / 10) for n, a, p in zip(CONSTITUENTS, s["a"], s["p"])]
        return cls.compare(noaa, cls.extremes_feet(tidepredict.Curve(s["z0"], constituents, t0), hours))


def fetch(start: datetime.date) -> tuple[list[dict], list[dict], dict]:
    ids = [s["id"] for s in get_json(f"{API}/stations.json?type=harcon")["stations"]]
    log(f"{len(ids)} harmonic stations")
    refs: list[dict] = []
    checked: dict = {}
    for n, i in enumerate(ids, 1):
        s = reference(get_json(f"{API}/stations/{i}.json?expand=harcon,datums&units=metric")["stations"][0])
        if s:
            try:
                minutes, feet = Check.station(s, start)
            except (urllib.error.URLError, TimeoutError, json.JSONDecodeError, ValueError) as e:
                minutes = feet = float("inf")
                log(f"  {i}: no NOAA predictions to check against ({e})")
            ok = Check.good(minutes, feet)
            checked[i] = {"name": s["name"], "minutes": round(minutes, 1), "feet": round(feet, 3), "kept": ok}
            if ok:
                refs.append(s)
            else:
                log(f"  {i} {s['name']}: left out, {minutes:.0f} min and {feet:.2f} ft from NOAA")
        if n % 100 == 0:
            log(f"  {n}/{len(ids)}, {len(refs)} kept")
    by_id = {s["id"]: s for s in refs}
    subs = [s for raw in get_json(f"{API}/stations.json?type=tidepredictions&expand=tidepredoffsets")["stations"]
            if raw.get("type") == "S" and (s := subordinate(raw, by_id))]
    return sorted(refs, key=lambda s: s["id"]), sorted(subs, key=lambda s: s["id"]), checked


def build(refs: list[dict], subs: list[dict], date: datetime.date) -> tuple[dict, bytes]:
    body = {
        "format": "ridgeline-tides", "format_version": FORMAT_VERSION, "date": date.isoformat(),
        "source": "NOAA CO-OPS", "constituents": list(CONSTITUENTS), "stations": refs, "subordinate": subs,
    }
    data = gzip.compress(json.dumps(body, separators=(",", ":"), ensure_ascii=False).encode(), mtime=0)
    manifest = {
        "format": "ridgeline-tides", "format_version": FORMAT_VERSION, "date": date.isoformat(),
        "path": f"tides/v{FORMAT_VERSION}/tides-{date.isoformat()}.json.gz", "bytes": len(data),
        "sha256": hashlib.sha256(data).hexdigest(), "source": "NOAA CO-OPS",
        "stations": len(refs), "subordinate": len(subs),
    }
    return manifest, data


# A new file must keep this share of the published one's stations: a run that NOAA blocked part-way leaves
# stations out (their check fails) rather than stopping, and that file mustn't replace a good one.
KEEP = 0.95
# With nothing published yet, the least a whole run gives (Dec 2026: 1,251 and 2,236).
MIN_STATIONS, MIN_SUBORDINATE = 1100, 2000


def short(manifest: dict, old: dict | None) -> str | None:
    """Why [manifest] is too small to publish over [old] (the live manifest, if any), or None if it isn't."""
    need_refs = int(old["stations"] * KEEP) if old else MIN_STATIONS
    need_subs = int(old["subordinate"] * KEEP) if old else MIN_SUBORDINATE
    if manifest["stations"] < need_refs or manifest["subordinate"] < need_subs:
        return (f"{manifest['stations']} reference and {manifest['subordinate']} subordinate stations; "
                f"at least {need_refs} and {need_subs} are needed")
    return None


def publish(manifest: dict, data: bytes) -> None:
    import publish as P
    s = P.settings()
    r2 = P.client(s)
    try:
        old = json.load(r2.get_object(Bucket=s["R2_BUCKET"], Key=f"tides/v{FORMAT_VERSION}/manifest.json")["Body"])
    except r2.exceptions.NoSuchKey:
        old = None
    if why := short(manifest, old):
        raise SystemExit(f"Not published: {why}. See work/tides/check.json; NOAA may have blocked the run.")
    r2.put_object(Bucket=s["R2_BUCKET"], Key=manifest["path"], Body=data,
                  ContentType="application/octet-stream", CacheControl="public, max-age=31536000, immutable")
    r2.put_object(Bucket=s["R2_BUCKET"], Key=f"tides/v{FORMAT_VERSION}/manifest.json",
                  Body=json.dumps(manifest, indent=1).encode(), ContentType="application/json", CacheControl="public, max-age=300")
    print(f"Published {manifest['path']} ({manifest['bytes'] / 1e3:.0f} kB)")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--publish", action="store_true")
    args = parser.parse_args()
    today = datetime.date.today()
    refs, subs, checked = fetch(today)
    manifest, data = build(refs, subs, today)
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "check.json").write_text(json.dumps(checked, indent=1))
    (OUT / Path(manifest["path"]).name).write_bytes(data)
    (OUT / "manifest.json").write_text(json.dumps(manifest, indent=1))
    log(f"{len(refs)} reference and {len(subs)} subordinate stations, {len(data) / 1e3:.0f} kB")
    if args.publish:
        publish(manifest, data)
    return 0


if __name__ == "__main__":
    sys.exit(main())
