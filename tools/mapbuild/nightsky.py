"""How dark the night sky is (Session M3): NASA's Black Marble yearly night lights, turned into darkness bands
for the lower 48 and made small enough to keep on the phone.

    EARTHDATA_TOKEN=... python tools/mapbuild/nightsky.py            # the newest year, into work/nightsky/
    EARTHDATA_TOKEN=... python tools/mapbuild/nightsky.py --year 2024
    EARTHDATA_TOKEN=... python tools/mapbuild/nightsky.py --publish  # ... then nightsky/v1/ on R2

Source: VNP46A4, the yearly composite of VIIRS night-time radiance (nW/cm²/sr) from NASA's Black Marble team,
snow-free, all angles, 15 arc-seconds (about 500 m), on 10° tiles; public domain. LAADS needs a free NASA
Earthdata login to download: its token comes from EARTHDATA_TOKEN and is never printed.

Light from a town brightens the sky for tens of kilometres around it, so a dark valley beside a city isn't
dark sky. The radiance is averaged to 1 arc-minute cells (about 1.8 km), spread over the sky around it with a
weight falling as distance^-2.5 (Walker's law) out to 150 km, and the result is classed into bands:

    0 very dark, 1 dark, 2 rural, 3 suburban, 4 city; 255 no data

This is an estimate from satellite light, not a measurement of the sky overhead, and the app says so.

The file uses snow.py's block layout with its own tag (b"RNSKY1\\n\\0") and the year's 1 January as its date.
Phones read nightsky/v1/manifest.json, then the file it names. Needs numpy and h5py (and boto3 to publish).
"""
import argparse
import datetime
import hashlib
import json
import os
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import snow  # noqa: E402  (the block file format)

OUT = HERE / "work" / "nightsky"
LAADS = "https://ladsweb.modaps.eosdis.nasa.gov"
PRODUCT = "allData/5200/VNP46A4"
DATASET = "AllAngle_Composite_Snow_Free"
MAGIC = b"RNSKY1\n\0"
FORMAT_VERSION = 1
NO_DATA = 255

# The lower 48, and a margin around it whose lights still reach the sky inside (Canada, Mexico).
WEST, EAST, SOUTH, NORTH = -125.0, -66.0, 24.0, 50.0
MARGIN = 2.0
SOURCE_PER_DEGREE = 240          # 15 arc-seconds
TILE_DEGREES = 10
FACTOR = 4                       # 15 arc-seconds -> 1 arc-minute
PER_DEGREE = SOURCE_PER_DEGREE // FACTOR
CELL = 1.0 / PER_DEGREE
KM_PER_DEGREE = 111.32
REACH_KM = 150.0
SOFTEN_KM = 1.0
POWER = 2.5

# Sky light (weighted radiance, nW/cm²/sr) where each band ends: very dark below the first, city from the last.
BANDS = ("very dark", "dark", "rural", "suburban", "city")
# Set Dec 13 from the 2025 runs, against what's known of each check place's sky: the darkest parks 0.00-0.06
# (Great Sand Dunes, Cherry Springs); Bear Lake, Joshua Tree, Iowa farmland and Shenandoah 0.26-0.59 (dark, a town's
# glow on the horizon); small towns 4.7-5.8 (Estes Park, Gunnison, Bucyrus); Boulder, Fort Collins, Littleton and
# Tulsa 20-27; Colorado Springs 55, Denver 94, Manhattan 103. Half the lower 48 is under 0.04, 99% under 15.
THRESHOLDS = (0.15, 1.5, 10.0, 40.0)

# Places to check the bands by (printed with each build).
CHECKS = {
    "Great Sand Dunes NP, CO": (37.73, -105.51),
    "West Elk Wilderness, CO": (38.72, -107.20),
    "Denver, CO": (39.74, -104.99),
    "Boulder, CO": (40.015, -105.27),
    "Colorado Springs, CO": (38.83, -104.82),
    "Grand Canyon North Rim, AZ": (36.20, -112.06),
    "Big Bend NP, TX": (29.25, -103.25),
    "Cherry Springs SP, PA": (41.66, -77.82),
    "Turkey Mountain, Tulsa, OK": (36.07, -96.00),
    "Rocky Mountain NP, Bear Lake, CO": (40.31, -105.65),
    "Estes Park, CO": (40.377, -105.52),
    "Gunnison, CO": (38.545, -106.925),
    "Fort Collins, CO": (40.585, -105.08),
    "Littleton, CO": (39.61, -105.02),
    "Joshua Tree NP, CA": (33.98, -116.05),
    "Shenandoah NP, Big Meadows, VA": (38.52, -78.44),
    "Iowa farmland, near Jefferson": (42.0, -94.5),
    "Bucyrus, OH (small town)": (40.8, -83.0),
    "Manhattan, NY": (40.75, -73.99),
}


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


def tiles() -> list[tuple[int, int]]:
    """The (h, v) Black Marble tiles over the area and its margin: h from 180° W, v from 90° N, 10° each."""
    h0, h1 = int((WEST - MARGIN + 180) // TILE_DEGREES), int((EAST + MARGIN + 180 - 1e-9) // TILE_DEGREES)
    v0, v1 = int((90 - (NORTH + MARGIN)) // TILE_DEGREES), int((90 - (SOUTH - MARGIN) - 1e-9) // TILE_DEGREES)
    return [(h, v) for v in range(v0, v1 + 1) for h in range(h0, h1 + 1)]


def tile_name(name: str) -> tuple[int, int] | None:
    """(h, v) from a file name like VNP46A4.A2025001.h08v05.002.2025....h5."""
    for part in name.split("."):
        if len(part) == 6 and part[0] == "h" and part[3] == "v" and part[1:3].isdigit() and part[4:].isdigit():
            return int(part[1:3]), int(part[4:])
    return None


def _get(url: str, token: str | None = None, attempts: int = 4) -> bytes:
    headers = {"User-Agent": "RidgelineGPS-mapbuild"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    for attempt in range(1, attempts + 1):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=300) as r:
                if "urs.earthdata.nasa.gov" in r.geturl():
                    raise SystemExit("LAADS asked for an Earthdata login: check EARTHDATA_TOKEN")
                return r.read()
        except urllib.error.HTTPError as e:
            if e.code in (401, 403):
                raise SystemExit(f"LAADS refused the download (HTTP {e.code}): check EARTHDATA_TOKEN")
            if attempt == attempts:
                raise
        except (urllib.error.URLError, TimeoutError, ConnectionError):
            if attempt == attempts:
                raise
        log(f"  request failed; trying again")
        time.sleep(15 * attempt)
    raise AssertionError


def listing(path: str) -> list[dict]:
    return json.loads(_get(f"{LAADS}/api/v2/content/details/{path}?limit=2000"))["content"]


def newest_year() -> int:
    years = sorted(int(c["name"]) for c in listing(PRODUCT) if c["name"].isdigit())
    return years[-1]


def radiance(h5_path: Path) -> np.ndarray:
    """The tile's snow-free all-angle composite radiance (nW/cm²/sr), NaN where there's none; row 0 north."""
    import h5py
    found = []
    with h5py.File(h5_path, "r") as f:
        f.visititems(lambda name, obj: found.append(name) if isinstance(obj, h5py.Dataset) and name.split("/")[-1] == DATASET else None)
        if not found:
            raise SystemExit(f"{h5_path.name} has no {DATASET}")
        ds = f[found[0]]
        raw = ds[()].astype(np.float64)

        def attr(key, default):
            v = ds.attrs.get(key, default)
            return float(np.asarray(v).ravel()[0])
        fill = attr("_FillValue", 65535)
        scale = attr("scale_factor", 0.1)
        offset = attr("add_offset", 0.0)
    out = raw * scale + offset
    out[raw == fill] = np.nan
    return out


def shrink(a: np.ndarray, factor: int = FACTOR) -> np.ndarray:
    """Means of factor x factor cells, ignoring NaN (NaN where all are)."""
    r, c = a.shape[0] // factor, a.shape[1] // factor
    b = a[:r * factor, :c * factor].reshape(r, factor, c, factor)
    with np.errstate(invalid="ignore"):
        n = np.sum(~np.isnan(b), axis=(1, 3))
        s = np.nansum(b, axis=(1, 3))
        return np.where(n > 0, s / np.maximum(n, 1), np.nan)


def kernel(latitude: float) -> np.ndarray:
    """Weights by distance, (d + SOFTEN_KM)^-POWER out to REACH_KM, summing to 1."""
    dy = KM_PER_DEGREE * CELL
    dx = dy * np.cos(np.radians(latitude))
    ry, rx = int(REACH_KM / dy), int(REACH_KM / dx)
    y, x = np.mgrid[-ry:ry + 1, -rx:rx + 1]
    d = np.hypot(x * dx, y * dy)
    k = np.where(d <= REACH_KM, (d + SOFTEN_KM) ** -POWER, 0.0)
    return k / k.sum()


def spread(light: np.ndarray, k: np.ndarray) -> np.ndarray:
    """[light] (NaN as 0) convolved with [k] by FFT, same shape."""
    a = np.nan_to_num(light, nan=0.0)
    ky, kx = k.shape
    shape = (a.shape[0] + ky - 1, a.shape[1] + kx - 1)
    fy = [1 << (n - 1).bit_length() for n in shape]
    out = np.fft.irfft2(np.fft.rfft2(a, fy) * np.fft.rfft2(k, fy), fy)
    oy, ox = ky // 2, kx // 2
    return out[oy:oy + a.shape[0], ox:ox + a.shape[1]]


def classify(sky: np.ndarray, known: np.ndarray, thresholds=THRESHOLDS) -> np.ndarray:
    bands = np.digitize(sky, thresholds).astype(np.uint8)
    bands[~known] = NO_DATA
    return bands


def mosaic(year: int, token: str) -> tuple[np.ndarray, float, float]:
    """The area and its margin at 1 arc-minute: radiance, its west and north edges."""
    west, north = WEST - MARGIN, NORTH + MARGIN
    rows = int(round((north - (SOUTH - MARGIN)) * PER_DEGREE))
    cols = int(round(((EAST + MARGIN) - west) * PER_DEGREE))
    out = np.full((rows, cols), np.nan)
    files = {tile_name(c["name"]): c for c in listing(f"{PRODUCT}/{year}/001") if c["name"].endswith(".h5")}
    raw_dir = OUT / "raw" / str(year)
    raw_dir.mkdir(parents=True, exist_ok=True)
    for h, v in tiles():
        entry = files.get((h, v))
        if entry is None:
            log(f"  h{h:02d}v{v:02d}: no file (all sea)")
            continue
        path = raw_dir / entry["name"]
        if not path.exists() or path.stat().st_size != entry["size"]:
            log(f"  h{h:02d}v{v:02d}: downloading {entry['size'] / 1e6:.0f} MB")
            part = path.with_suffix(".part")
            part.write_bytes(_get(entry["downloadsLink"], token))
            part.replace(path)
        small = shrink(radiance(path))
        if not os.environ.get("NIGHTSKY_KEEP_RAW"):
            path.unlink()  # 100+ MB each: a runner's disk is small
        tile_west, tile_north = -180 + h * TILE_DEGREES, 90 - v * TILE_DEGREES
        r0, c0 = int(round((north - tile_north) * PER_DEGREE)), int(round((tile_west - west) * PER_DEGREE))
        ys, xs = max(0, -r0), max(0, -c0)
        ye, xe = min(small.shape[0], rows - r0), min(small.shape[1], cols - c0)
        if ye > ys and xe > xs:
            out[r0 + ys:r0 + ye, c0 + xs:c0 + xe] = small[ys:ye, xs:xe]
    return out, west, north


def build(light: np.ndarray, west: float, north: float, year: int) -> tuple[dict, bytes, np.ndarray]:
    """The file and manifest for the lower 48 from [light] (radiance with its margin), and the sky light."""
    sky = spread(light, kernel((NORTH + SOUTH) / 2))
    r0, c0 = int(round((north - NORTH) * PER_DEGREE)), int(round((WEST - west) * PER_DEGREE))
    rows, cols = int(round((NORTH - SOUTH) * PER_DEGREE)), int(round((EAST - WEST) * PER_DEGREE))
    sky = sky[r0:r0 + rows, c0:c0 + cols]
    known = ~np.isnan(light[r0:r0 + rows, c0:c0 + cols])
    bands = classify(sky, known)
    data = snow.encode(bands, datetime.date(year, 1, 1), WEST, NORTH, CELL, magic=MAGIC)
    manifest = {
        "format": "ridgeline-nightsky", "format_version": FORMAT_VERSION, "year": year, "date": f"{year}-01-01",
        "path": f"nightsky/v{FORMAT_VERSION}/us-{year}.bin", "bytes": len(data),
        "sha256": hashlib.sha256(data).hexdigest(), "source": "NASA Black Marble VNP46A4",
        "bands": list(BANDS), "thresholds": list(THRESHOLDS),
    }
    return manifest, data, sky


def at(grid: np.ndarray, lat: float, lon: float):
    r, c = int((NORTH - lat) * PER_DEGREE), int((lon - WEST) * PER_DEGREE)
    return grid[r, c] if 0 <= r < grid.shape[0] and 0 <= c < grid.shape[1] else None


def publish(manifest: dict, data: bytes) -> None:
    import publish as P
    s = P.settings()
    r2 = P.client(s)
    r2.put_object(Bucket=s["R2_BUCKET"], Key=manifest["path"], Body=data,
                  ContentType="application/octet-stream", CacheControl="public, max-age=31536000, immutable")
    r2.put_object(Bucket=s["R2_BUCKET"], Key=f"nightsky/v{FORMAT_VERSION}/manifest.json",
                  Body=json.dumps(manifest, indent=1).encode(), ContentType="application/json", CacheControl="public, max-age=300")
    print(f"Published {manifest['path']} ({manifest['bytes'] / 1e6:.1f} MB)")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--year", type=int, help="the composite's year (default: the newest on LAADS)")
    parser.add_argument("--publish", action="store_true")
    args = parser.parse_args()
    token = os.environ.get("EARTHDATA_TOKEN", "").strip()
    if not token:
        sys.exit("Set EARTHDATA_TOKEN (a NASA Earthdata download token)")
    year = args.year or newest_year()
    log(f"Black Marble VNP46A4 {year}: {len(tiles())} tiles")
    light, west, north = mosaic(year, token)
    manifest, data, sky = build(light, west, north, year)
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / Path(manifest["path"]).name).write_bytes(data)
    (OUT / "manifest.json").write_text(json.dumps(manifest, indent=1))
    _, bands, _ = snow.decode(data, magic=MAGIC)
    counts = [int((bands == b).sum()) for b in range(len(BANDS))]
    total = max(sum(counts), 1)
    log(f"{manifest['bytes'] / 1e6:.1f} MB; " + ", ".join(f"{n} {100 * c / total:.0f}%" for n, c in zip(BANDS, counts)))
    land = sky[bands != NO_DATA]
    if land.size:
        qs = (10, 25, 50, 75, 90, 95, 99)
        log("sky light percentiles: " + ", ".join(f"{q}% {v:.2f}" for q, v in zip(qs, np.percentile(land, qs))))
    for place, (lat, lon) in CHECKS.items():
        b = at(bands, lat, lon)
        log(f"  {place}: sky light {at(sky, lat, lon):.2f} -> {BANDS[b] if b is not None and b < len(BANDS) else 'no data'}")
    if args.publish:
        publish(manifest, data)
    return 0


if __name__ == "__main__":
    sys.exit(main())
