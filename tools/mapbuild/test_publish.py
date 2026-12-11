"""python -m unittest tools/mapbuild/test_publish.py"""
import gzip
import hashlib
import json
import sys
import unittest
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


if __name__ == "__main__":
    unittest.main()
