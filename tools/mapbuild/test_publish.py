"""python -m unittest tools/mapbuild/test_publish.py"""
import contextlib
import gzip
import hashlib
import io
import json
import sys
import tempfile
import unittest
from unittest import mock
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import publish  # noqa: E402

TEXT = json.dumps({"version": 1, "revision": 3, "journeys": [{"id": "a"}, {"id": "b"}]}).encode()


class JourneysTest(unittest.TestCase):
    def test_the_manifest_describes_the_file(self):
        manifest, packed = publish.journeys_release(TEXT)
        self.assertEqual(TEXT, gzip.decompress(packed))
        self.assertEqual(len(packed), manifest["bytes"])
        self.assertEqual(hashlib.sha256(packed).hexdigest(), manifest["sha256"])
        self.assertEqual(("journeys/v1/journeys-3.json.gz", 3, 2), (manifest["path"], manifest["revision"], manifest["count"]))
        self.assertEqual((manifest, packed), publish.journeys_release(TEXT), "the same every time")

    def test_only_a_newer_file_takes_the_place_of_the_live_one(self):
        new = {"revision": 3, "sha256": "x"}
        self.assertIsNone(publish.journeys_problem(new, None))
        self.assertIsNone(publish.journeys_problem(new, {"revision": 2, "sha256": "y"}))
        self.assertIsNone(publish.journeys_problem(new, dict(new)))
        self.assertIn("other contents", publish.journeys_problem(new, {"revision": 3, "sha256": "y"}))
        self.assertIn("already published", publish.journeys_problem(new, {"revision": 4, "sha256": "y"}))


class CoverageTest(unittest.TestCase):
    def test_nationwide_does_not_replace_colorado_key_for_same_filing(self):
        filing = {"date": "2026-06-30", "scope": "colorado", "states": ["08"]}
        colorado = publish.coverage_manifest("us", "2026-06-30", filing)
        self.assertEqual("coverage/us-2026-06-30.pmtiles", colorado["archive"])
        nationwide = publish.coverage_manifest("us", "2026-06-30", {**filing, "scope": "nationwide", "states": [f"{i:02d}" for i in range(51)]})
        self.assertEqual("coverage/us-2026-06-30-nationwide.pmtiles", nationwide["archive"])
        self.assertIsNone(publish.coverage_replacement(colorado, nationwide))
        self.assertIn("cannot replace", publish.coverage_replacement(nationwide, colorado))

    def test_pruning_keeps_both_scopes_for_the_current_filing(self):
        r2 = FakeR2()
        old = "coverage/us-2025-12-31-nationwide.pmtiles"
        colorado = "coverage/us-2026-06-30.pmtiles"
        national = "coverage/us-2026-06-30-nationwide.pmtiles"
        r2.store = {k: b"x" for k in (old, colorado, national)}
        publish.prune(r2, "b", "coverage", {national}, "us")
        self.assertEqual({old, colorado, national}, set(r2.store))


class NoSuchKey(Exception):
    pass


class FakeR2:
    """Just enough of boto3's S3 client for sync_cache, kept in memory."""

    exceptions = type("Exceptions", (), {"NoSuchKey": NoSuchKey})

    def __init__(self):
        self.store, self.uploads = {}, 0

    def get_paginator(self, _name):
        store = self.store

        class Pages:
            def paginate(self, Bucket, Prefix):  # noqa: N803 - boto3's names
                return [{"Contents": [{"Key": k, "Size": len(v)} for k, v in store.items() if k.startswith(Prefix)]}]
        return Pages()

    def upload_file(self, filename, _bucket, key, **_):
        self.store[key] = Path(filename).read_bytes()
        self.uploads += 1

    def download_file(self, _bucket, key, filename, **_):
        Path(filename).write_bytes(self.store[key])

    def delete_object(self, Bucket, Key):  # noqa: N803
        del self.store[Key]

    def put_object(self, Bucket, Key, Body, **_):  # noqa: N803
        self.store[Key] = Body

    def get_object(self, Bucket, Key):  # noqa: N803
        if Key not in self.store:
            raise NoSuchKey(Key)
        return {"Body": io.BytesIO(self.store[Key])}


class CacheTest(unittest.TestCase):
    def sync(self, r2, here, push, only=None):
        with mock.patch.object(publish, "settings", lambda: {"R2_BUCKET": "b"}), \
                mock.patch.object(publish, "client", lambda _s: r2), mock.patch.object(publish, "HERE", here), \
                contextlib.redirect_stdout(io.StringIO()):
            publish.sync_cache(push=push, only=only)

    def test_the_extract_alone_and_its_updates(self):
        r2 = FakeR2()
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as b:
            a, b = Path(a), Path(b)
            (a / "work").mkdir()
            (a / "work" / "us-latest.osm.pbf").write_bytes(b"dec 5")
            (a / "work" / "colorado-latest.osm.pbf").write_bytes(b"not cached")
            padus = a / publish.CACHE_FILES["padus"][0]
            padus.mkdir(parents=True)
            (padus / "CO.json").write_text("[]")
            (a / publish.DEM_DIR / "100").mkdir(parents=True)
            (a / publish.DEM_DIR / "100" / "5.png").write_bytes(b"five")

            self.sync(r2, a, push=True, only="osm")
            self.assertEqual({"build-cache/osm/us-latest.osm.pbf": b"dec 5"}, r2.store, "--only osm sends nothing else")

            self.sync(r2, b, push=False)
            self.assertEqual(b"dec 5", (b / "work" / "us-latest.osm.pbf").read_bytes())
            (b / "work" / "us-latest.osm.pbf").write_bytes(b"dec 15 (updated)")  # build.py --update
            self.sync(r2, b, push=True, only="osm")
            self.assertEqual(b"dec 15 (updated)", r2.store["build-cache/osm/us-latest.osm.pbf"])

    def test_only_the_newest_wildlife_snapshot_is_kept(self):
        r2 = FakeR2()
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as b:
            a, b = Path(a), Path(b)
            wildlife = a / publish.CACHE_FILES["inat"][0]
            wildlife.mkdir(parents=True)
            (wildlife / "inat-us-2026-12-01.parquet").write_bytes(b"december")
            (wildlife / "inat-us-2026-12-01.part").write_bytes(b"half written")
            self.sync(r2, a, push=True, only="inat")
            self.assertEqual({"build-cache/inat/inat-us-2026-12-01.parquet": b"december"}, r2.store)

            self.sync(r2, b, push=False, only="inat")
            folder = b / publish.CACHE_FILES["inat"][0]
            self.assertEqual(b"december", (folder / "inat-us-2026-12-01.parquet").read_bytes())
            (folder / "inat-us-2027-01-01.parquet").write_bytes(b"january")  # next month's snapshot
            self.sync(r2, b, push=True, only="inat")
            self.assertEqual({"build-cache/inat/inat-us-2027-01-01.parquet": b"january"}, r2.store, "december deleted")

            self.sync(r2, a, push=True, only="inat")  # a computer still holding december
            self.assertEqual({"build-cache/inat/inat-us-2027-01-01.parquet": b"january"}, r2.store, "older never wins")

    def test_a_fresh_machine_gets_back_what_was_saved(self):
        r2 = FakeR2()
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as b:
            a, b = Path(a), Path(b)
            tiles = {"100/5.png": b"five", "101/6.png": b"six", "300/7.png": b"seven", "300/8.png": b""}  # "" is sea
            for name, data in tiles.items():
                (a / publish.DEM_DIR / name).parent.mkdir(parents=True, exist_ok=True)
                (a / publish.DEM_DIR / name).write_bytes(data)
            padus = a / publish.CACHE_FILES["padus"][0]
            padus.mkdir(parents=True)
            (padus / "CO.json").write_text("[]")

            self.sync(r2, a, push=True)
            self.assertIn("build-cache/padus/v2/CO.json", r2.store)
            self.assertEqual({"1": 2, "4": 2}, json.loads(r2.store["build-cache/dem13/index.json"]), "64 columns a bundle")
            before = r2.uploads
            self.sync(r2, a, push=True)
            self.assertEqual(before, r2.uploads, "nothing new, nothing sent")

            self.sync(r2, b, push=False)
            for name, data in tiles.items():
                self.assertEqual(data, (b / publish.DEM_DIR / name).read_bytes())
            self.assertEqual("[]", (b / publish.CACHE_FILES["padus"][0] / "CO.json").read_text())

            (a / publish.DEM_DIR / "101/9.png").write_bytes(b"nine")
            self.sync(r2, a, push=True)
            self.assertEqual(before + 1, r2.uploads, "only the bundle that gained a tile")


if __name__ == "__main__":
    unittest.main()
