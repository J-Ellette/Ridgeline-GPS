"""Tests for suggestions.py (Session 22C). Run: python -m unittest tools/mapbuild/names/test_suggestions.py"""
import csv
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from suggestions import merge_official, osm_edit, same_from  # noqa: E402


class SuggestionsTest(unittest.TestCase):
    def test_osm_edit_links(self):
        self.assertEqual("https://www.openstreetmap.org/edit?way=310900144", osm_edit("u310900144"))
        self.assertEqual("https://www.openstreetmap.org/edit?relation=7", osm_edit("r7"))
        self.assertEqual("", osm_edit("x7"))

    def test_same_name_from_different_hikers(self):
        rows = [
            {"id": "a", "trail_id": "u1", "name": "Two Rivers Trail", "user_id": "h1"},
            {"id": "b", "trail_id": "u1", "name": "two rivers trail ", "user_id": "h2"},
            {"id": "c", "trail_id": "u1", "name": "Two Rivers Trail", "user_id": "h1"},  # same hiker again
            {"id": "d", "trail_id": "u1", "name": "River Loop", "user_id": "h3"},
        ]
        self.assertEqual({"a": 2, "b": 2, "c": 2, "d": 1}, same_from(rows))

    def test_accepted_names_join_the_official_list(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "official_names.csv"
            path.write_text(
                "trail_id,name,state,land,source,evidence,osm_way,approved_by_hand\n"
                "u1,Old Guess Trail,OK,Keystone State Park,edit comment,x,https://www.openstreetmap.org/way/1,\n"
                "u2,Other Trail,OK,,owner,,,\n",
                encoding="utf-8")
            merge_official([{"trail_id": "u1", "name": "Two Rivers Trail ", "source": "sign", "link": "", "note": "at the lot"},
                            {"trail_id": "w9", "name": "Ridge Loop", "source": "park_map", "link": "https://example.org", "note": ""}],
                           path)
            with open(path, encoding="utf-8-sig", newline="") as fh:
                rows = {r["trail_id"]: r for r in csv.DictReader(fh)}
            self.assertEqual(3, len(rows))
            self.assertEqual("Two Rivers Trail", rows["u1"]["name"])
            self.assertEqual(("hiker", "yes", "OK", "Keystone State Park"),
                             (rows["u1"]["source"], rows["u1"]["approved_by_hand"], rows["u1"]["state"], rows["u1"]["land"]))
            self.assertEqual("sign; at the lot", rows["u1"]["evidence"])
            self.assertEqual("https://www.openstreetmap.org/edit?way=9", rows["w9"]["osm_way"])
            self.assertEqual("Other Trail", rows["u2"]["name"])


if __name__ == "__main__":
    unittest.main()
