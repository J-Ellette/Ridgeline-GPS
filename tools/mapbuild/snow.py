"""Today's snow depth for the app (Session M1): NOAA NOHRSC's SNODAS analysis, made small enough to keep
on the phone.

    python tools/mapbuild/snow.py                    # builds work/snow/ for the newest day on NSIDC
    python tools/mapbuild/snow.py --date 2026-12-13  # a given day
    python tools/mapbuild/snow.py --publish          # ... then uploads it and snow/v1/manifest.json to R2

SNODAS is NOAA's daily model of the snowpack for the lower 48 at 30 arc-seconds (about 1 km), valid at
06 UTC, public domain. NSIDC keeps the daily archives (product G02158, "masked"), usually by mid-morning US
time. The snow depth grid (product code 1036, millimetres) is turned into whole inches, one byte a cell
(255: no data, 254: 254 in or more), in blocks of 120 x 120 cells (1 degree), each compressed alone, so the
phone reads only the blocks it needs. Mid-December that's under 1 MB for the whole country.

File format v1, big-endian:
    8 bytes    b"RSNOW1\\n\\0"
    int32      the analysis day, yyyymmdd
    int32 x2   columns, rows
    float64 x3 west edge, north edge, cell size (degrees)
    int32      block size (cells)
    per block, rows of blocks from the north-west: int32 offset, int32 length
               length 0: every cell 0 in;  length -1: no data;  else zlib-compressed bytes at offset
    the blocks

Phones read snow/v1/manifest.json, then the file it names (a new name each day, so a phone mid-download keeps
reading a file that never changes). A week of files is kept on R2.
Credentials as publish.py. Needs numpy (and boto3 to publish).
"""
import argparse
import datetime
import gzip
import hashlib
import io
import json
import struct
import sys
import tarfile
import time
import urllib.error
import urllib.request
import zlib
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
OUT = HERE / "work" / "snow"
NSIDC = "https://noaadata.apps.nsidc.org/NOAA/G02158/masked"
MAGIC = b"RSNOW1\n\0"
FORMAT_VERSION = 1
BLOCK = 120
NO_DATA = 255
MAX_INCHES = 254
KEEP_DAYS = 7
MM_PER_INCH = 25.4


def archive_url(day: datetime.date) -> str:
    return f"{NSIDC}/{day:%Y}/{day:%m_%b}/SNODAS_{day:%Y%m%d}.tar"


def download(day: datetime.date) -> bytes | None:
    """The day's archive, or None if NSIDC doesn't have it (yet)."""
    for attempt in range(4):
        try:
            with urllib.request.urlopen(archive_url(day), timeout=120) as r:
                return r.read()
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return None
            err = e
        except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
            err = e
        time.sleep(10 * (attempt + 1))
    raise SystemExit(f"NSIDC didn't answer for {day} ({type(err).__name__})")


def header(text: str) -> dict:
    """The NOHRSC header file's "Key: value" lines."""
    out = {}
    for line in text.splitlines():
        if ":" in line:
            k, v = line.split(":", 1)
            out[k.strip()] = v.strip()
    return out


def snow_depth(tar_bytes: bytes) -> tuple[np.ndarray, dict]:
    """The snow depth grid (millimetres, -9999 no data) and its header, from a SNODAS daily archive."""
    with tarfile.open(fileobj=io.BytesIO(tar_bytes)) as tar:
        names = [n for n in tar.getnames() if "ssmv11036tS" in n]
        dat = next((n for n in names if n.endswith(".dat.gz")), None)
        txt = next((n for n in names if n.endswith(".txt.gz")), None)
        if not dat or not txt:
            raise SystemExit("No snow depth grid (product 1036) in the archive")
        head = header(gzip.decompress(tar.extractfile(txt).read()).decode("latin-1"))
        raw = gzip.decompress(tar.extractfile(dat).read())
    cols, rows = int(head["Number of columns"]), int(head["Number of rows"])
    if head.get("Data bytes per pixel") != "2" or len(raw) != cols * rows * 2:
        raise SystemExit("Unexpected snow depth grid layout")
    return np.frombuffer(raw, dtype=">i2").reshape(rows, cols), head


def to_inches(mm: np.ndarray, no_data: int = -9999) -> np.ndarray:
    missing = mm == no_data
    inches = np.clip(np.round(np.where(missing, 0, mm) / MM_PER_INCH), 0, MAX_INCHES).astype(np.uint8)
    inches[missing] = NO_DATA
    return inches


def encode(inches: np.ndarray, day: datetime.date, west: float, north: float, cell: float, magic: bytes = MAGIC) -> bytes:
    """The grid in the block format above; [magic] names what it holds (night sky files use the same layout)."""
    rows, cols = inches.shape
    bx, by = -(-cols // BLOCK), -(-rows // BLOCK)
    blobs, index = [], []
    offset = len(magic) + 4 + 8 + 24 + 4 + bx * by * 8
    for j in range(by):
        for i in range(bx):
            blk = inches[j * BLOCK:(j + 1) * BLOCK, i * BLOCK:(i + 1) * BLOCK]
            if (blk == NO_DATA).all():
                index.append((0, -1))
                continue
            if (blk == 0).all() and blk.shape == (BLOCK, BLOCK):
                index.append((0, 0))
                continue
            # Edge blocks are padded with no data, so every stored block is BLOCK x BLOCK.
            full = np.full((BLOCK, BLOCK), NO_DATA, dtype=np.uint8)
            full[:blk.shape[0], :blk.shape[1]] = blk
            data = zlib.compress(full.tobytes(), 9)
            index.append((offset, len(data)))
            blobs.append(data)
            offset += len(data)
    out = bytearray(magic)
    out += struct.pack(">i", int(day.strftime("%Y%m%d")))
    out += struct.pack(">ii", cols, rows)
    out += struct.pack(">ddd", west, north, cell)
    out += struct.pack(">i", BLOCK)
    for off, length in index:
        out += struct.pack(">ii", off, length)
    for b in blobs:
        out += b
    return bytes(out)


def decode(data: bytes, magic: bytes = MAGIC) -> tuple[datetime.date, np.ndarray, tuple[float, float, float]]:
    """Reads a file back (for tests and checks): the day, the inches grid and west, north, cell."""
    if data[:8] != magic:
        raise ValueError("Not a snow file")
    day = datetime.datetime.strptime(str(struct.unpack_from(">i", data, 8)[0]), "%Y%m%d").date()
    cols, rows = struct.unpack_from(">ii", data, 12)
    west, north, cell = struct.unpack_from(">ddd", data, 20)
    block = struct.unpack_from(">i", data, 44)[0]
    bx, by = -(-cols // block), -(-rows // block)
    grid = np.full((by * block, bx * block), NO_DATA, dtype=np.uint8)
    for k in range(bx * by):
        off, length = struct.unpack_from(">ii", data, 48 + k * 8)
        j, i = divmod(k, bx)
        if length == 0:
            grid[j * block:(j + 1) * block, i * block:(i + 1) * block] = 0
        elif length > 0:
            blk = np.frombuffer(zlib.decompress(data[off:off + length]), dtype=np.uint8).reshape(block, block)
            grid[j * block:(j + 1) * block, i * block:(i + 1) * block] = blk
    return day, grid[:rows, :cols], (west, north, cell)


def build(day: datetime.date, tar_bytes: bytes) -> tuple[dict, bytes]:
    mm, head = snow_depth(tar_bytes)
    cell = float(head["X-axis resolution"])
    west = float(head["Minimum x-axis coordinate"])
    north = float(head["Maximum y-axis coordinate"])
    data = encode(to_inches(mm, int(float(head["No data value"]))), day, west, north, cell)
    manifest = {
        "format": "ridgeline-snow", "format_version": FORMAT_VERSION, "date": day.isoformat(),
        "path": f"snow/v{FORMAT_VERSION}/us-{day:%Y%m%d}.bin", "bytes": len(data),
        "sha256": hashlib.sha256(data).hexdigest(), "source": "NOAA NOHRSC SNODAS",
    }
    return manifest, data


def newest(start: datetime.date, days_back: int = 3) -> tuple[datetime.date, bytes]:
    for k in range(days_back + 1):
        day = start - datetime.timedelta(days=k)
        tar = download(day)
        if tar is not None:
            return day, tar
        print(f"NSIDC has no file for {day} yet")
    raise SystemExit(f"No SNODAS file from {start - datetime.timedelta(days=days_back)} to {start}")


def publish(manifest: dict, data: bytes) -> None:
    import publish as P
    s = P.settings()
    r2 = P.client(s)
    where = f"snow/v{FORMAT_VERSION}/manifest.json"
    try:
        live = json.loads(r2.get_object(Bucket=s["R2_BUCKET"], Key=where)["Body"].read())
    except r2.exceptions.NoSuchKey:
        live = None
    if live and live.get("date", "") > manifest["date"]:
        print(f"Not published: {live['date']} is already live")
        return
    if live == manifest:
        print("Already published.")
        return
    r2.put_object(Bucket=s["R2_BUCKET"], Key=manifest["path"], Body=data,
                  ContentType="application/octet-stream", CacheControl="public, max-age=31536000, immutable")
    r2.put_object(Bucket=s["R2_BUCKET"], Key=where, Body=json.dumps(manifest, indent=1).encode(),
                  ContentType="application/json", CacheControl="public, max-age=300")
    print(f"Published {manifest['path']} ({manifest['bytes'] / 1e3:.0f} KB)")
    # A week of days on R2; older ones go.
    keys = sorted(o["Key"] for page in r2.get_paginator("list_objects_v2").paginate(Bucket=s["R2_BUCKET"], Prefix=f"snow/v{FORMAT_VERSION}/us-")
                  for o in page.get("Contents", []))
    for k in keys[:-KEEP_DAYS]:
        print(f"Delete {k}")
        r2.delete_object(Bucket=s["R2_BUCKET"], Key=k)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--date", type=datetime.date.fromisoformat, help="the day (default: the newest on NSIDC)")
    parser.add_argument("--publish", action="store_true")
    args = parser.parse_args()
    if args.date:
        tar = download(args.date)
        if tar is None:
            sys.exit(f"NSIDC has no file for {args.date}")
        day = args.date
    else:
        day, tar = newest(datetime.datetime.now(datetime.timezone.utc).date())
    manifest, data = build(day, tar)
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / Path(manifest["path"]).name).write_bytes(data)
    (OUT / "manifest.json").write_text(json.dumps(manifest, indent=1))
    _, grid, _ = decode(data)
    snowy = int(((grid != NO_DATA) & (grid >= 1)).sum())
    print(f"{day}: {manifest['bytes'] / 1e3:.0f} KB, {snowy:,} cells with an inch or more, deepest {int(grid[grid != NO_DATA].max())} in")
    if args.publish:
        sys.path.insert(0, str(HERE))
        publish(manifest, data)


if __name__ == "__main__":
    main()
