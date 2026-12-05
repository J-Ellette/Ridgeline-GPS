"""Tests for trails.py's unnamed-trail rules (Session 21B): python tools/mapbuild/test_trails.py."""
import unittest

from trails import is_unnamed_candidate, place_name


class UnnamedTest(unittest.TestCase):
    def test_paths_and_hiking_footways_count(self):
        # Keystone State Park's trail: an unnamed dirt footway tagged for hiking.
        self.assertTrue(is_unnamed_candidate({"highway": "footway", "hiking": "yes", "surface": "dirt"}))
        self.assertTrue(is_unnamed_candidate({"highway": "path"}))
        self.assertTrue(is_unnamed_candidate({"highway": "bridleway"}))
        self.assertTrue(is_unnamed_candidate({"highway": "footway", "surface": "gravel"}))

    def test_sidewalks_and_closed_ways_dont(self):
        self.assertFalse(is_unnamed_candidate({"highway": "footway"}))  # a paved footway: likely a sidewalk
        self.assertFalse(is_unnamed_candidate({"highway": "footway", "footway": "sidewalk", "surface": "dirt"}))
        self.assertFalse(is_unnamed_candidate({"highway": "path", "access": "private"}))
        self.assertFalse(is_unnamed_candidate({"highway": "path", "informal": "yes"}))
        self.assertFalse(is_unnamed_candidate({"highway": "path", "name": "Mesa Trail"}))  # named: the other rule
        self.assertFalse(is_unnamed_candidate({"highway": "cycleway"}))

    def test_land_names_read_like_places(self):
        self.assertEqual("Keystone State Park", place_name("Keystone State Park"))
        self.assertEqual("Pike National Forest", place_name("Pike National Forest"))
        self.assertIsNone(place_name("B. L. I. P. Ii"))
        self.assertIsNone(place_name("Abbey, Benedictine"))
        self.assertIsNone(place_name(None))


if __name__ == "__main__":
    unittest.main()
