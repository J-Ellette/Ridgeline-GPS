"""Uploads a built map to Cloudflare R2 and points the app's manifest at it.

    python tools/mapbuild/publish.py colorado                      # uploads work/outdoors-colorado.pmtiles
    python tools/mapbuild/publish.py co --product historic         # uploads work/historic-co.pmtiles
    python tools/mapbuild/publish.py us --product burns            # uploads work/burns-us.pmtiles (burns.py)
    python tools/mapbuild/publish.py us --product easements        # uploads work/easements-us.pmtiles (easements.py)
    python tools/mapbuild/publish.py us --product fsroads          # uploads work/fsroads-us.pmtiles (fsroads.py)
    python tools/mapbuild/publish.py colorado --dry-run            # shows what would happen
    python tools/mapbuild/publish.py trails --product trails       # uploads new trail files (and the long-distance routes file), then trails/manifest.json
    python tools/mapbuild/publish.py routing --product routing     # uploads new routing tiles (routing.py), then routing/manifest.json
    python tools/mapbuild/publish.py journeys --product journeys   # uploads the Historical Hikes journeys (tools/historic/build.py): journeys/v2 (all, with Pro) and journeys/v1 (free only, for older apps)
    python tools/mapbuild/publish.py us --prune                    # ... then deletes superseded versions (keeps one)
    python tools/mapbuild/publish.py cache --pull                  # build caches from R2 (monthly job), --push to save
    python tools/mapbuild/publish.py cache --push --only osm       # ... just one of them (padus, ntd, wildlife, osm, inat, dem)

The archive gets a versioned name (<product>/<region>-<YYYY-MM>.pmtiles), so phones mid-download
keep reading a file that never changes; the manifest (<product>/manifest.json) is replaced last.
Trail files (trails.py) already carry their own versioned paths in work/trails/out/manifest.json:
files not yet on R2 are uploaded, then the manifest.
Credentials come from environment variables or ~/.gradle/gradle.properties and are never printed:
R2_ACCOUNT_ID, R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY (and R2_BUCKET, default ridgeline-maps).
Needs boto3: pip install boto3
"""
import argparse
import datetime
import gzip
import hashlib
import json
import os
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
KEYS = ("R2_ACCOUNT_ID", "R2_ACCESS_KEY_ID", "R2_SECRET_ACCESS_KEY", "R2_BUCKET")


def settings() -> dict:
    found = {}
    props = Path.home() / ".gradle" / "gradle.properties"
    if props.exists():
        for line in props.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.lstrip().startswith("#"):
                key, value = line.split("=", 1)
                if key.strip() in KEYS:
                    found[key.strip()] = value.strip()
    for key in KEYS:
        if os.environ.get(key):
            found[key] = os.environ[key]
    found.setdefault("R2_BUCKET", "ridgeline-maps")
    missing = [k for k in KEYS if not found.get(k)]
    if missing:
        sys.exit(f"Missing settings: {', '.join(missing)} (see the docstring)")
    return found


def upload(r2, archive: Path, bucket: str, key: str, config) -> None:
    r2.upload_file(
        str(archive), bucket, key, Config=config,
        # Each versioned file never changes, so phones and the CDN may keep it for a long time.
        ExtraArgs={"ContentType": "application/vnd.pmtiles", "CacheControl": "public, max-age=31536000, immutable"},
    )


def client(s: dict):
    import boto3
    from botocore.config import Config
    return boto3.client(
        "s3",
        endpoint_url=f"https://{s['R2_ACCOUNT_ID']}.r2.cloudflarestorage.com",
        aws_access_key_id=s["R2_ACCESS_KEY_ID"],
        aws_secret_access_key=s["R2_SECRET_ACCESS_KEY"],
        region_name="auto",
        # Home connections drop long uploads now and then: retry each part with back-off.
        config=Config(retries={"max_attempts": 10, "mode": "adaptive"}, connect_timeout=30, read_timeout=300),
    )


def publish_trails(dry_run: bool) -> None:
    out = HERE / "work" / "trails" / "out"
    manifest_path = out / "manifest.json"
    if not manifest_path.exists():
        sys.exit(f"{manifest_path} not found; run trails.py first")
    manifest = json.loads(manifest_path.read_text())
    s = None if dry_run else settings()
    r2 = None if dry_run else client(s)
    # The states' files, and the long-distance routes file (longdistance.py) if there is one.
    for region in manifest["regions"] + ([manifest["long_distance"]] if "long_distance" in manifest else []):
        key = region["path"]
        local = out / region["version"] / Path(key).name
        if not dry_run:
            try:
                head = r2.head_object(Bucket=s["R2_BUCKET"], Key=key)
                if head["ContentLength"] == region["bytes"]:
                    continue
            except r2.exceptions.ClientError:
                pass
        print(f"Upload {local.name} ({region['bytes'] / 1e6:.1f} MB) as {key}")
        if dry_run:
            continue
        if not local.exists() or local.stat().st_size != region["bytes"]:
            sys.exit(f"{local} is missing or doesn't match the manifest; the manifest was not changed")
        # Stored and served as gzip bytes (no Content-Encoding), so the app's checksum sees exactly this file.
        r2.upload_file(str(local), s["R2_BUCKET"], key, ExtraArgs={
            "ContentType": "application/gzip", "CacheControl": "public, max-age=31536000, immutable"})
    print(f"Then trails/manifest.json ({len(manifest['regions'])} regions)")
    if dry_run:
        return
    r2.put_object(
        Bucket=s["R2_BUCKET"], Key="trails/manifest.json", Body=manifest_path.read_bytes(),
        ContentType="application/json", CacheControl="public, max-age=300",
    )
    print("Published.")


def publish_routing(dry_run: bool) -> None:
    """Uploads the routing tiles routing.py mirrored (new or changed ones), then routing/manifest.json."""
    out = HERE / "work" / "routing" / "out"
    manifest_path = out / "manifest.json"
    if not manifest_path.exists():
        sys.exit(f"{manifest_path} not found; run routing.py first")
    manifest = json.loads(manifest_path.read_text())
    s = None if dry_run else settings()
    r2 = None if dry_run else client(s)
    files = [manifest["lookups"], manifest["profile"]] + manifest["tiles"]
    for f in files:
        key = f["path"]
        local = out / manifest["version"] / Path(key).name
        if not dry_run:
            try:
                if r2.head_object(Bucket=s["R2_BUCKET"], Key=key)["ContentLength"] == f["bytes"]:
                    continue
            except r2.exceptions.ClientError:
                pass
        print(f"Upload {local.name} ({f['bytes'] / 1e6:.1f} MB) as {key}")
        if dry_run:
            continue
        if not local.exists() or local.stat().st_size != f["bytes"]:
            sys.exit(f"{local} is missing or doesn't match the manifest; the manifest was not changed")
        r2.upload_file(str(local), s["R2_BUCKET"], key, ExtraArgs={
            "ContentType": "application/octet-stream", "CacheControl": "public, max-age=31536000, immutable"})
    print(f"Then routing/manifest.json ({len(manifest['tiles'])} tiles, version {manifest['version']})")
    if dry_run:
        return
    r2.put_object(
        Bucket=s["R2_BUCKET"], Key="routing/manifest.json", Body=manifest_path.read_bytes(),
        ContentType="application/json", CacheControl="public, max-age=300",
    )
    print("Published.")


JOURNEYS = HERE.parent.parent / "core" / "data" / "src" / "main" / "assets" / "historic" / "journeys.json"
# Apps from before the Pro collection read journeys/v1 and show all of it free: only the free journeys go there.
JOURNEYS_V1 = HERE.parent / "historic" / "v1" / "journeys.json"


def journeys_release(text: bytes) -> tuple[dict, bytes]:
    """The manifest and gzipped file for the journeys file [text] (Session W6). The same text always makes
    the same file. The folder is the file's format, so an app goes on reading the one it knows."""
    data = json.loads(text)
    packed = gzip.compress(text, mtime=0)
    folder = f"journeys/v{data['version']}"
    return {
        "format": "ridgeline-journeys", "format_version": data["version"], "revision": data["revision"],
        "path": f"{folder}/journeys-{data['revision']}.json.gz", "bytes": len(packed),
        "sha256": hashlib.sha256(packed).hexdigest(), "count": len(data["journeys"]),
    }, packed


def journeys_problem(new: dict, live: dict | None) -> str | None:
    """Why [new] can't take [live]'s place, if it can't. Phones only take a higher revision."""
    if live is None or new["revision"] > live["revision"] or new == live:
        return None
    if new["revision"] == live["revision"]:
        return f"revision {live['revision']} is already published with other contents; build from the latest file"
    return f"revision {live['revision']} is already published and this is {new['revision']}; to go back, undo the change and build again"


def publish_journeys(dry_run: bool) -> None:
    """Checks every passage against its book again, then uploads each journeys file and its manifest:
    format 2 (every journey, Pro ones marked) and format 1 (the free ones, for apps from before Pro)."""
    if subprocess.run([sys.executable, str(HERE.parent / "historic" / "build.py"), "--check"]).returncode != 0:
        sys.exit("Nothing was published.")
    releases = [journeys_release(path.read_bytes()) for path in (JOURNEYS, JOURNEYS_V1)]
    for manifest, _ in releases:
        where = f"journeys/v{manifest['format_version']}/manifest.json"
        print(f"Upload {manifest['path']} ({manifest['count']} journeys, {manifest['bytes'] / 1e3:.0f} KB), then {where}")
    if dry_run:
        return
    s = settings()
    r2 = client(s)
    lives = []
    for manifest, _ in releases:
        where = f"journeys/v{manifest['format_version']}/manifest.json"
        try:
            live = json.loads(r2.get_object(Bucket=s["R2_BUCKET"], Key=where)["Body"].read())
        except r2.exceptions.NoSuchKey:
            live = None
        # Both are checked before either is uploaded, so a refusal leaves the host as it was.
        if problem := journeys_problem(manifest, live):
            sys.exit(f"Not published ({where}): {problem}.")
        lives.append(live)
    for (manifest, packed), live in zip(releases, lives):
        where = f"journeys/v{manifest['format_version']}/manifest.json"
        if manifest == live:
            print(f"{where}: already published.")
            continue
        # Served as gzip bytes (no Content-Encoding), so the app's checksum sees exactly this file.
        r2.put_object(Bucket=s["R2_BUCKET"], Key=manifest["path"], Body=packed,
                      ContentType="application/gzip", CacheControl="public, max-age=31536000, immutable")
        r2.put_object(Bucket=s["R2_BUCKET"], Key=where, Body=json.dumps(manifest, indent=1).encode(),
                      ContentType="application/json", CacheControl="public, max-age=300")
        print(f"{where}: published.")


def prune(r2, bucket: str, product: str, current: set[str], region: str = "") -> None:
    """Deletes superseded versions of a product on R2, keeping the current ones and the newest one
    before them (a phone may still be part-way through reading it)."""
    if product == "coverage":
        import re
        keys = [o["Key"] for page in r2.get_paginator("list_objects_v2").paginate(Bucket=bucket, Prefix=f"coverage/{region}-")
                for o in page.get("Contents", []) if o["Key"].endswith(".pmtiles")]
        versions = {k: re.search(r"(\d{4}-\d{2}-\d{2})", k).group(1) for k in keys if re.search(r"(\d{4}-\d{2}-\d{2})", k)}
        live = {versions[k] for k in current if k in versions}
        older = sorted(d for d in set(versions.values()) - live if not live or d < max(live))
        keep = live | set(older[-1:])
        for k in keys:
            if k not in current and versions.get(k) not in keep:
                print(f"Delete superseded {k}")
                r2.delete_object(Bucket=bucket, Key=k)
        return
    if product in ("trails", "routing"):
        # Versions are folders: trails/<version>/<STATE>.ndjson.gz, routing/<version>/<tile>.rd5
        keys = [o["Key"] for page in r2.get_paginator("list_objects_v2").paginate(Bucket=bucket, Prefix=f"{product}/")
                for o in page.get("Contents", []) if o["Key"].count("/") == 2]
        version = lambda k: k.split("/")[1]
    else:
        # Only this region's archives (outdoors/us-2026-11.pmtiles, outdoors/us-2026-12.pmtiles, ...).
        keys = [o["Key"] for page in r2.get_paginator("list_objects_v2").paginate(Bucket=bucket, Prefix=f"{product}/{region}-")
                for o in page.get("Contents", []) if o["Key"].endswith(".pmtiles")]
        version = lambda k: k
    versions = sorted({version(k) for k in keys})
    older = [v for v in versions if v not in current and v < max(current)]
    keep = set(current) | set(older[-1:])
    for k in keys:
        if version(k) not in keep:
            print(f"Delete superseded {k}")
            r2.delete_object(Bucket=bucket, Key=k)


def coverage_manifest(region: str, version: str, filing: dict) -> dict:
    scope = filing.get("scope")
    if scope not in ("colorado", "nationwide", "partial"):
        raise ValueError(f"Invalid cell coverage scope: {scope!r}")
    if filing.get("date") != version:
        raise ValueError(f"Cell coverage filing date {filing.get('date')} does not match {version}")
    states = filing.get("states")
    if not isinstance(states, list) or not states:
        raise ValueError("Cell coverage filing has no states")
    if (scope == "nationwide" and len(states) != 51) or (scope == "colorado" and states != ["08"]):
        raise ValueError("Cell coverage scope does not match its states")
    suffix = "-nationwide" if scope == "nationwide" else "-states-" + "-".join(states) if scope == "partial" else ""
    return {"version": version, "region": region, "archive": f"coverage/{region}-{version}{suffix}.pmtiles",
            "scope": scope, "states": states, "missing": filing.get("missing", []),
            "fallbacks": filing.get("fallbacks", [])}


def coverage_replacement(live: dict | None, incoming: dict) -> str | None:
    if live and live.get("scope") == "nationwide" and incoming["scope"] != "nationwide" and incoming["version"] <= live["version"]:
        return "A partial archive cannot replace the published nationwide coverage for the same or an older filing"
    return None


# Slow lookups worth keeping between monthly runs (all public data), so a fresh build machine doesn't
# fetch them again: local folder -> R2 prefix, and the files in it. Each file is uploaded once and
# downloaded when it's missing here or a different size.
CACHE_FILES = {
    # D07A: normalized GTFS stop/route rows with expiry dates, no raw agency feeds.
    "transit": ("work/transit", "build-cache/transit", "stops-v1.zip"),
    "padus": ("work/trails/padus/v2", "build-cache/padus/v2", "*.json"),  # PAD-US parcels per state
    "ntd": (f"work/trails/ntd/trails-{datetime.date.today().year}", f"build-cache/ntd/trails-{datetime.date.today().year}",
            "*.parquet"),  # USGS trail layers, trimmed from the 37 GB of state packages (trails.usgs_trails)
    "wildlife": ("work/wildlife", "build-cache/wildlife", "common-names.json"),
    # The US OSM extract (12 GB): Geofabrik's server has been too slow for a whole copy in one run (Dec 13
    # and 15), so the monthly job brings this one up to date with the daily change files (build.py --update).
    "osm": ("work", "build-cache/osm", "us-latest.osm.pbf"),
    # The US iNaturalist observations from GBIF's monthly snapshot (wildlife.observations): about 37 minutes
    # to extract, so a second run in the same month reuses it. Named by snapshot date.
    "inat": ("work/wildlife", "build-cache/inat", "inat-us-*.parquet"),
    "alltheplaces": ("work/alltheplaces", "build-cache/alltheplaces", "*.json"),
}
# Entries where only the newest file (by name, which sorts by date) is kept: older ones on R2 are deleted.
LATEST_ONLY = {"inat"}
# Elevation tiles (about 100,000 for the US, 11 GB): bundled into one tar per 64 columns of tiles, with an
# index of how many tiles each bundle holds, so only bundles that gained tiles are sent again.
DEM_DIR, DEM_PREFIX, DEM_GROUP = "work/trails/dem/13", "build-cache/dem13", 64


def _remote(r2, bucket: str, prefix: str) -> dict[str, int]:
    return {o["Key"]: o["Size"] for page in r2.get_paginator("list_objects_v2").paginate(Bucket=bucket, Prefix=prefix + "/")
            for o in page.get("Contents", [])}


def _dem_groups(root: Path) -> dict[str, list[Path]]:
    groups: dict[str, list[Path]] = {}
    if root.is_dir():
        for column in root.iterdir():
            if column.is_dir() and column.name.isdigit():
                tiles = [t for t in column.glob("*.png")]
                if tiles:
                    groups.setdefault(str(int(column.name) // DEM_GROUP), []).extend(tiles)
    return groups


def sync_cache(push: bool, only: str | None = None) -> None:
    import concurrent.futures as cf
    import tarfile
    import tempfile
    from boto3.s3.transfer import TransferConfig
    s = settings()
    r2, bucket = client(s), s["R2_BUCKET"]
    # 64 MB parts, 8 at a time: the 12 GB extract in about 190 parts rather than 1,500.
    transfer = TransferConfig(multipart_chunksize=64 << 20, max_concurrency=8)

    for name, (local, prefix, pattern) in CACHE_FILES.items():
        if only and name != only:
            continue
        folder = HERE / local
        remote = _remote(r2, bucket, prefix)
        if push:
            files = sorted(folder.glob(pattern))
            if name in LATEST_ONLY:
                # Never let an older local snapshot replace a newer one on R2.
                newest = max([f.name for f in files] + [k.rsplit("/", 1)[1] for k in remote], default=None)
                files = [f for f in files if f.name == newest]
            files = [f for f in files if remote.get(f"{prefix}/{f.name}") != f.stat().st_size]
            for f in files:
                r2.upload_file(str(f), bucket, f"{prefix}/{f.name}", Config=transfer)
            print(f"Saved {len(files)} new file(s) from {local}")
            if name in LATEST_ONLY and newest:
                for key in remote:
                    if key.rsplit("/", 1)[1] < newest:
                        print(f"Delete superseded {key}")
                        r2.delete_object(Bucket=bucket, Key=key)
        else:
            got = 0
            for key, size in remote.items():
                dest = folder / key.rsplit("/", 1)[1]
                if not dest.exists() or dest.stat().st_size != size:
                    folder.mkdir(parents=True, exist_ok=True)
                    r2.download_file(bucket, key, str(dest.with_suffix(".part")), Config=transfer)
                    dest.with_suffix(".part").replace(dest)
                    got += 1
            print(f"Restored {got} file(s) to {local} ({len(remote)} in the cache)")

    if only and only != "dem":
        return
    root = HERE / DEM_DIR
    index_key = f"{DEM_PREFIX}/index.json"
    try:
        index = json.loads(r2.get_object(Bucket=bucket, Key=index_key)["Body"].read())
    except r2.exceptions.NoSuchKey:
        index = {}
    groups = _dem_groups(root)
    if push:
        todo = [g for g, tiles in groups.items() if len(tiles) > index.get(g, 0)]

        def send(g):
            with tempfile.TemporaryDirectory() as tmp:
                tar = Path(tmp) / f"{g}.tar"
                with tarfile.open(tar, "w") as tf:
                    for t in groups[g]:
                        tf.add(t, arcname=t.relative_to(root).as_posix())
                r2.upload_file(str(tar), bucket, f"{DEM_PREFIX}/{g}.tar")
            return g

        with cf.ThreadPoolExecutor(4) as pool:
            for g in pool.map(send, todo):
                index[g] = len(groups[g])
        if todo:
            r2.put_object(Bucket=bucket, Key=index_key, Body=json.dumps(index).encode(), ContentType="application/json")
        print(f"Saved {len(todo)} elevation bundle(s) ({sum(len(groups[g]) for g in todo)} tiles)")
    else:
        todo = [g for g, count in index.items() if len(groups.get(g, [])) < count]

        def fetch(g):
            with tempfile.TemporaryDirectory() as tmp:
                tar = Path(tmp) / f"{g}.tar"
                r2.download_file(bucket, f"{DEM_PREFIX}/{g}.tar", str(tar))
                with tarfile.open(tar) as tf:
                    tf.extractall(root, filter="data")
            return g

        root.mkdir(parents=True, exist_ok=True)
        with cf.ThreadPoolExecutor(4) as pool:
            list(pool.map(fetch, todo))
        print(f"Restored {len(todo)} elevation bundle(s) ({sum(index[g] for g in todo)} tiles)")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("region")
    parser.add_argument("--product", default="outdoors", choices=["outdoors", "historic", "burns", "easements", "fsroads", "coverage", "trails", "routing", "journeys"])
    parser.add_argument("--version", default=datetime.date.today().strftime("%Y-%m"))
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--prune", action="store_true", help="then delete superseded versions, keeping one")
    parser.add_argument("--pull", action="store_true", help="with region 'cache': restore build caches")
    parser.add_argument("--push", action="store_true", help="with region 'cache': save build caches")
    parser.add_argument("--only", choices=[*CACHE_FILES, "dem"], help="with region 'cache': just this one")
    args = parser.parse_args()
    if args.region == "cache":
        if args.pull == args.push:
            parser.error("cache needs --pull or --push")
        sync_cache(push=args.push, only=args.only)
        return
    if args.product == "journeys":
        publish_journeys(args.dry_run)
        return
    if args.product == "routing":
        publish_routing(args.dry_run)
        if args.prune and not args.dry_run:
            s = settings()
            version = json.loads((HERE / "work" / "routing" / "out" / "manifest.json").read_text())["version"]
            prune(client(s), s["R2_BUCKET"], "routing", {version})
        return
    if args.product == "trails":
        publish_trails(args.dry_run)
        if args.prune and not args.dry_run:
            s = settings()
            manifest = json.loads((HERE / "work" / "trails" / "out" / "manifest.json").read_text())
            current = {r["version"] for r in manifest["regions"]}
            if "long_distance" in manifest:
                current.add(manifest["long_distance"]["version"])
            prune(client(s), s["R2_BUCKET"], "trails", current)
        return

    archive = HERE / "work" / f"{args.product}-{args.region}.pmtiles"
    if not archive.exists():
        sys.exit(f"{archive} not found; run build.py (or historic.py, burns.py, easements.py, fsroads.py, coverage.py) first")
    key = f"{args.product}/{args.region}-{args.version}.pmtiles"
    manifest = {"version": args.version, "region": args.region, "archive": key}
    if args.product == "coverage":
        filing = HERE / "work" / "coverage" / "filing.json"
        if not filing.exists():
            sys.exit(f"{filing} not found; run coverage.py first so publication includes its scope")
        manifest = coverage_manifest(args.region, args.version, json.loads(filing.read_text()))
        key = manifest["archive"]
    print(f"Upload {archive.name} ({archive.stat().st_size / 1e6:.0f} MB) as {key}")
    print(f"Then manifest: {json.dumps(manifest)}")
    if args.dry_run:
        return

    from boto3.s3.transfer import TransferConfig

    s = settings()
    r2 = client(s)
    if args.product == "coverage":
        try:
            live = json.loads(r2.get_object(Bucket=s["R2_BUCKET"], Key="coverage/manifest.json")["Body"].read())
        except r2.exceptions.NoSuchKey:
            live = None
        if problem := coverage_replacement(live, manifest):
            sys.exit(f"Not published: {problem}.")
    # A few parts at a time: more parallel uploads just saturate a home connection and get dropped.
    big_parts = TransferConfig(multipart_threshold=64 * 1024 * 1024, multipart_chunksize=64 * 1024 * 1024, max_concurrency=4)
    try:
        upload(r2, archive, s["R2_BUCKET"], key, big_parts)
    except Exception as e:  # noqa: BLE001 - report without dumping the endpoint (it contains the account ID)
        sys.exit(f"Upload failed ({type(e).__name__}); the manifest was not changed. Run again to retry.")
    r2.put_object(
        Bucket=s["R2_BUCKET"], Key=f"{args.product}/manifest.json", Body=json.dumps(manifest).encode(),
        ContentType="application/json", CacheControl="public, max-age=300",
    )
    print("Published.")
    if args.prune:
        prune(r2, s["R2_BUCKET"], args.product, {key}, args.region)


if __name__ == "__main__":
    main()
