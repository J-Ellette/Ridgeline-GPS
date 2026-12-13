"""Builds the Ridgeline Outdoors map for one Geofabrik region.

    python tools/mapbuild/build.py colorado          # development
    python tools/mapbuild/build.py us --memory 6g     # the full US (see README.md for disk and memory)

Downloads Planetiler and the OSM extract into tools/mapbuild/work (checksums verified), then
writes work/outdoors-<region>.pmtiles. Re-running skips downloads that are already there.
"""
import argparse
import hashlib
import subprocess
import sys
import urllib.request
from pathlib import Path

PLANETILER_VERSION = "0.10.2"
PLANETILER_URL = f"https://github.com/onthegomap/planetiler/releases/download/v{PLANETILER_VERSION}/planetiler.jar"
GEOFABRIK = {
    "colorado": "https://download.geofabrik.de/north-america/us/colorado-latest.osm.pbf",
    "us": "https://download.geofabrik.de/north-america/us-latest.osm.pbf",
}
HERE = Path(__file__).resolve().parent
WORK = HERE / "work"
USER_AGENT = "ridgeline-gps-mapbuild"


def fetch(url: str, path: Path) -> None:
    print(f"Downloading {url}")
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request) as response, open(path, "wb") as out:
        while chunk := response.read(1 << 20):
            out.write(chunk)


def digest(path: Path, algorithm: str) -> str:
    h = hashlib.new(algorithm)
    with open(path, "rb") as f:
        while chunk := f.read(1 << 20):
            h.update(chunk)
    return h.hexdigest()


def text(url: str) -> str:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request) as response:
        return response.read().decode()


def ensure_planetiler() -> Path:
    jar = WORK / "planetiler.jar"
    if not jar.exists():
        fetch(PLANETILER_URL, jar)
    expected = text(PLANETILER_URL + ".sha256").split()[0]
    if digest(jar, "sha256") != expected:
        jar.unlink()
        sys.exit("Planetiler checksum mismatch; deleted the download, run again")
    return jar


def ensure_extract(region: str) -> Path:
    url = GEOFABRIK[region]
    pbf = WORK / f"{region}-latest.osm.pbf"
    if not pbf.exists():
        fetch(url, pbf)
        expected = text(url + ".md5").split()[0]
        if digest(pbf, "md5") != expected:
            pbf.unlink()
            sys.exit("OSM extract checksum mismatch; deleted the download, run again")
    return pbf


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("region", choices=sorted(GEOFABRIK))
    parser.add_argument("--memory", default="6g", help="Java heap, e.g. 6g for a state, 24g for the US")
    parser.add_argument("--extract-only", action="store_true",
                        help="only download the region's OSM extract (the trail files need it without the map)")
    args = parser.parse_args()

    WORK.mkdir(exist_ok=True)
    if args.extract_only:
        print(f"Extract: {ensure_extract(args.region)}")
        return
    jar = ensure_planetiler()
    pbf = ensure_extract(args.region)
    # Hiking route relations come from the trail pipeline's extraction (cached), so the map's routes
    # carry the same IDs as the trail files.
    import trails
    trails.write_routes(trails.extract(pbf), WORK / "trails" / f"routes-{args.region}.gpkg")
    output = WORK / f"outdoors-{args.region}.pmtiles"
    command = [
        "java", f"-Xmx{args.memory}", "-jar", str(jar), "generate-custom",
        f"--schema={HERE / 'ridgeline-outdoors.yml'}",
        f"--area={args.region}",
        f"--output={output}",
        f"--tmpdir={WORK / 'tmp'}",
        "--force",
        # Never use --nodemap-type=array on Windows: it writes a ~90 GB file there (no sparse files).
    ]
    print(" ".join(command))
    subprocess.run(command, check=True, cwd=HERE)
    print(f"Built {output} ({output.stat().st_size / 1e6:.0f} MB)")


if __name__ == "__main__":
    main()
