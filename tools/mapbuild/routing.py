"""Mirrors BRouter's routing data for the US, so the app's route planner (Session 15) routes on the phone
from our own host instead of depending on BRouter's server.

    python tools/mapbuild/routing.py                              # fetch the current tiles that cover the US
    python tools/mapbuild/publish.py routing --product routing    # upload new tiles, then routing/manifest.json

BRouter's routing data (https://brouter.de/brouter/segments4/) comes in 5x5 degree tiles named by their
south-west corner (W105_N35.rd5 covers 105-100 W, 35-40 N), rebuilt from OpenStreetMap every few days.
We take the tiles that touch a state, with the lookups.dat and hiking profile they were built for (the app
must read tiles with the same lookups.dat), and write:

    work/routing/out/<version>/<tile>.rd5, lookups.dat, hiking-mountain.brf
    work/routing/out/manifest.json   {"format": "ridgeline-routing", "format_version": 1, "version": ...,
                                      "lookups": {path, bytes, sha256}, "profile": {...},
                                      "tiles": [{"name": "W105_N35", "path", "bytes", "sha256"}, ...]}

<version> is the date of the newest tile. A tile that hasn't changed since the last run isn't downloaded
again. The data is OpenStreetMap's, so it's under the ODbL like the trail files: credit "© OpenStreetMap
contributors" and BRouter.

Needs: pip install shapely
"""
import argparse
import datetime
import email.utils
import hashlib
import json
import re
import sys
import time
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
WORK = HERE / "work" / "routing"
SEGMENTS_URL = "https://brouter.de/brouter/segments4/"
PROFILES_URL = "https://brouter.de/brouter/profiles2/"
PROFILE = "hiking-mountain.brf"
USER_AGENT = "RidgelineGPS-build/1.0"
FORMAT_VERSION = 1
TILE = re.compile(r'href="([EW])(\d+)_([NS])(\d+)\.rd5"')


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


def get(url: str) -> urllib.request.addinfourl:
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": USER_AGENT}), timeout=120)


def tile_box(ew, lon, ns, lat):
    """(west, south, east, north) of a tile from its name parts."""
    w = -lon if ew == "W" else lon
    s = -lat if ns == "S" else lat
    return w, s, w + 5, s + 5


def us_tiles(listing: str) -> list[str]:
    """Tiles in the listing that touch a state (the same Census boundaries the trail files use)."""
    import shapely
    from trails import STATES, state_names
    states = shapely.union_all([p for code, (_, p) in state_names().items() if code in STATES])
    names = []
    for ew, lon, ns, lat in sorted(set(TILE.findall(listing))):
        w, s, e, n = tile_box(ew, int(lon), ns, int(lat))
        if states.intersects(shapely.box(w, s, e, n)):
            names.append(f"{ew}{lon}_{ns}{lat}")
    return names


def fetch(url: str, dest: Path) -> datetime.datetime:
    """Downloads url to dest (via a .part file) unless dest is already as new; returns its Last-Modified."""
    head = urllib.request.Request(url, method="HEAD", headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(head, timeout=60) as r:
        modified = email.utils.parsedate_to_datetime(r.headers["Last-Modified"])
        size = int(r.headers.get("Content-Length", -1))
    if dest.exists() and dest.stat().st_size == size and dest.stat().st_mtime >= modified.timestamp():
        return modified
    part = dest.with_suffix(dest.suffix + ".part")
    with get(url) as r, open(part, "wb") as f:
        while chunk := r.read(1 << 20):
            f.write(chunk)
    if size >= 0 and part.stat().st_size != size:
        sys.exit(f"{url}: got {part.stat().st_size} of {size} bytes")
    part.replace(dest)
    t = modified.timestamp()
    import os
    os.utime(dest, (t, t))
    return modified


def entry(path: Path, key: str) -> dict:
    data = path.read_bytes()
    return {"path": key, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--only", nargs="*", help="just these tiles, e.g. W105_N35 (for testing)")
    args = parser.parse_args()

    with get(SEGMENTS_URL) as r:
        listing = r.read().decode("utf-8", "replace")
    names = args.only or us_tiles(listing)
    log(f"{len(names)} tiles cover the US")
    cache = WORK / "cache"
    cache.mkdir(parents=True, exist_ok=True)
    newest = None
    for i, name in enumerate(names, 1):
        t0 = time.time()
        modified = fetch(f"{SEGMENTS_URL}{name}.rd5", cache / f"{name}.rd5")
        newest = max(newest or modified, modified)
        log(f"[{i}/{len(names)}] {name}.rd5 {(cache / f'{name}.rd5').stat().st_size / 1e6:.0f} MB ({time.time() - t0:.0f} s)")
    for extra in ("lookups.dat", PROFILE):
        fetch(PROFILES_URL + extra, cache / extra)

    version = newest.strftime("%Y-%m-%d")
    out = WORK / "out" / version
    out.mkdir(parents=True, exist_ok=True)
    tiles = []
    for name in names:
        src, dst = cache / f"{name}.rd5", out / f"{name}.rd5"
        if not dst.exists() or dst.stat().st_size != src.stat().st_size:
            dst.write_bytes(src.read_bytes())
        tiles.append({"name": name, **entry(dst, f"routing/{version}/{name}.rd5")})
    for extra in ("lookups.dat", PROFILE):
        (out / extra).write_bytes((cache / extra).read_bytes())
    manifest = {
        "format": "ridgeline-routing", "format_version": FORMAT_VERSION, "version": version,
        "source": "BRouter segments4 (brouter.de), built from OpenStreetMap",
        "license": "ODbL-1.0", "attribution": "© OpenStreetMap contributors; routing data by BRouter",
        "lookups": entry(out / "lookups.dat", f"routing/{version}/lookups.dat"),
        "profile": entry(out / PROFILE, f"routing/{version}/{PROFILE}"),
        "tiles": tiles,
    }
    (WORK / "out" / "manifest.json").write_text(json.dumps(manifest, indent=1))
    log(f"Manifest: {len(tiles)} tiles, {sum(t['bytes'] for t in tiles) / 1e9:.2f} GB, version {version}")


if __name__ == "__main__":
    main()
