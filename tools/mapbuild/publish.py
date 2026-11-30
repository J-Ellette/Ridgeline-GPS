"""Uploads a built map to Cloudflare R2 and points the app's manifest at it.

    python tools/mapbuild/publish.py colorado                      # uploads work/outdoors-colorado.pmtiles
    python tools/mapbuild/publish.py co --product historic         # uploads work/historic-co.pmtiles
    python tools/mapbuild/publish.py colorado --dry-run            # shows what would happen

The archive gets a versioned name (<product>/<region>-<YYYY-MM>.pmtiles), so phones mid-download
keep reading a file that never changes; the manifest (<product>/manifest.json) is replaced last.
Credentials come from environment variables or ~/.gradle/gradle.properties and are never printed:
R2_ACCOUNT_ID, R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY (and R2_BUCKET, default ridgeline-maps).
Needs boto3: pip install boto3
"""
import argparse
import datetime
import json
import os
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


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("region")
    parser.add_argument("--product", default="outdoors", choices=["outdoors", "historic"])
    parser.add_argument("--version", default=datetime.date.today().strftime("%Y-%m"))
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    archive = HERE / "work" / f"{args.product}-{args.region}.pmtiles"
    if not archive.exists():
        sys.exit(f"{archive} not found; run build.py (or historic.py) first")
    key = f"{args.product}/{args.region}-{args.version}.pmtiles"
    manifest = {"version": args.version, "region": args.region, "archive": key}
    print(f"Upload {archive.name} ({archive.stat().st_size / 1e6:.0f} MB) as {key}")
    print(f"Then manifest: {json.dumps(manifest)}")
    if args.dry_run:
        return

    import boto3
    from boto3.s3.transfer import TransferConfig
    from botocore.config import Config

    s = settings()
    r2 = boto3.client(
        "s3",
        endpoint_url=f"https://{s['R2_ACCOUNT_ID']}.r2.cloudflarestorage.com",
        aws_access_key_id=s["R2_ACCESS_KEY_ID"],
        aws_secret_access_key=s["R2_SECRET_ACCESS_KEY"],
        region_name="auto",
        # Home connections drop long uploads now and then: retry each part with back-off.
        config=Config(retries={"max_attempts": 10, "mode": "adaptive"}, connect_timeout=30, read_timeout=300),
    )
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


if __name__ == "__main__":
    main()
