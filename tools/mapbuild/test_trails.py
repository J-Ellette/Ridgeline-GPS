"""Tests for trails.py's unnamed-trail rules (Session 21B): python tools/mapbuild/test_trails.py."""
import unittest

import numpy as np
import shapely

from trails import (clip_to_parks, is_track_candidate, is_unnamed_candidate, keep_unnamed, open_on_foot, pick_official_name,
                    place_name, reviewed_names, title_case, trail_name, walking_park)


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

    def test_closed_to_all_but_walkers_is_open_on_foot(self):
        # Turkey Mountain, Tulsa: access=no + foot=yes + bicycle=yes (closed to vehicles and horses).
        turkey = {"highway": "path", "access": "no", "foot": "yes", "bicycle": "yes", "surface": "dirt"}
        self.assertTrue(open_on_foot(turkey))
        self.assertTrue(is_unnamed_candidate(turkey))
        self.assertTrue(open_on_foot({"access": "private", "foot": "permissive"}))
        self.assertTrue(open_on_foot({"access": "no", "foot": "designated"}))
        self.assertFalse(open_on_foot({"access": "no"}))
        self.assertFalse(open_on_foot({"access": "no", "bicycle": "yes", "foot": "no"}))  # bikes only
        self.assertFalse(open_on_foot({"foot": "private"}))
        self.assertFalse(is_track_candidate({"highway": "track", "access": "no", "motor_vehicle": "yes"}))
        self.assertTrue(is_track_candidate({"highway": "track", "access": "no", "foot": "yes"}))

    def test_which_unnamed_trails_are_kept(self):
        hiking = {"highway": "footway", "hiking": "yes", "surface": "dirt"}
        path = {"highway": "path"}
        self.assertEqual("on", keep_unnamed(path, public=0.8, private=0.0))
        # Keystone's trail: PAD-US has none of it as public land, but it's tagged for hiking and not private.
        self.assertEqual("near", keep_unnamed(hiking, public=0.0, private=0.0))
        self.assertEqual("near", keep_unnamed({"highway": "path", "sac_scale": "hiking"}, public=0.2, private=0.1))
        self.assertIsNone(keep_unnamed(hiking, public=0.0, private=0.7))  # mostly private land
        self.assertIsNone(keep_unnamed(path, public=0.2, private=0.0))  # a plain path off public land

    def test_tracks_open_on_foot_are_candidates(self):
        self.assertTrue(is_track_candidate({"highway": "track", "surface": "dirt"}))
        self.assertFalse(is_track_candidate({"highway": "track", "name": "Fire Road"}))  # named: the other rule
        self.assertFalse(is_track_candidate({"highway": "track", "access": "private"}))
        self.assertFalse(is_track_candidate({"highway": "track", "foot": "no"}))
        self.assertFalse(is_track_candidate({"highway": "path"}))

    def test_park_tracks_are_cut_to_the_park(self):
        # A park 0.01° square; a track running from inside it 0.01° east, out of it.
        park = shapely.box(-96.24, 36.17, -96.23, 36.18)
        track = [np.array([[-96.235, 36.175], [-96.225, 36.175]])]
        pieces, unit = clip_to_parks(track, [park], ["Keystone Ancient Forest"])
        self.assertEqual("Keystone Ancient Forest", unit)
        self.assertEqual(1, len(pieces))
        self.assertAlmostEqual(-96.23, pieces[0][:, 0].max(), places=6)  # stops at the park's edge
        self.assertAlmostEqual(-96.235, pieces[0][:, 0].min(), places=6)
        self.assertEqual(([], None), clip_to_parks(track, [], []))
        outside = [np.array([[-96.22, 36.175], [-96.21, 36.175]])]
        self.assertEqual([], clip_to_parks(outside, [park], ["X"])[0])

    def test_official_names_only_when_the_agency_trail_covers_it(self):
        frank = [{"Frank Trail"}] * 8
        self.assertEqual("Frank Trail", pick_official_name(frank, points=10))      # 80% on the agency's trail
        self.assertIsNone(pick_official_name(frank[:3], points=10))               # a spur touching it: 30%
        self.assertIsNone(pick_official_name([{"Frank Trail"}] * 4 + [{"Falls Trail"}] * 4, points=8))  # names disagree
        self.assertIsNone(pick_official_name([{"Frank Trail", "Fire Road"}] * 8, points=8))  # a shared stretch
        self.assertEqual("Frank Trail", pick_official_name([{"Frank Trail", "Fire Road"}] * 2 + [{"Frank Trail"}] * 6,
                                                           points=8))
        self.assertIsNone(pick_official_name([], points=0))
        self.assertEqual("Doctor Park", pick_official_name([{"DOCTOR PARK"}] * 5, points=5))
        self.assertEqual("Top of the World", title_case("TOP OF THE WORLD"))
        self.assertEqual("Copeland Lake - Wild Basin Trail", title_case("Copeland Lake - Wild Basin Trail"))
        self.assertIsNone(pick_official_name([{"Lake"}] * 5, points=5))  # one word: not a trail's name
        self.assertIsNone(pick_official_name([{"Lake Maintanence Road"}] * 5, points=5))
        self.assertTrue(trail_name("Sheep Mountain"))
        self.assertFalse(trail_name("Forest Fence"))

    def test_agency_names_need_no_park_or_trail_word(self):
        self.assertEqual("Cane Spring", pick_official_name([{"CANE SPRING"}] * 5, points=5))
        self.assertEqual("La Cima Trail", pick_official_name([{"La Cima Trl"}] * 5, points=5))
        self.assertEqual("Mel's Loop", pick_official_name([{"Mel's  Loop"}] * 5, points=5))
        self.assertEqual("Taber Nature Trail", pick_official_name([{"TABER NATURE TRL."}] * 5, points=5))
        for name in ("Savage River Trail", "Cripple Creek", "Goat Creek", "First Notch 2", "12-mile Loop", "Trout-Pine", "Snow Hollow", "Moose Peak"):
            self.assertTrue(trail_name(name), name)
        for name in ("Un-Named", "Unnamed Trl", "Untitled Path", "Walking Path", "Designated Route", "Cart Path",
                     "Tr 327", "NFST-4581", "Primary 156", "Fr 54/59 Bypass", "SHELBURNE SNOMO", "Two Top Loop (snowmo)",
                     "Squaw Creek", "UPPER SQ___ CREEK", "Negro Creek Trail", "Chinamans Gulch",
                     "Sawmill Snow", "High Ridge Xc Ski", "Skyline Drive (Road)", "Abbey, Benedictine"):
            self.assertFalse(trail_name(name), name)

    def test_park_tracks_only_in_walking_parks(self):
        self.assertTrue(walking_park("Keystone Ancient Forest"))
        self.assertTrue(walking_park("Big Bend Ranch State Park"))
        self.assertFalse(walking_park("Marinette County Forest"))  # logging roads
        self.assertFalse(walking_park("Ocotillo Wells State Vehicular Recreation Area"))
        self.assertFalse(walking_park("Proposed Open Space"))
        self.assertFalse(walking_park(""))  # an unnamed parcel

    def test_land_names_read_like_places(self):
        self.assertEqual("Keystone State Park", place_name("Keystone State Park"))
        self.assertEqual("Pike National Forest", place_name("Pike National Forest"))
        self.assertIsNone(place_name("B. L. I. P. Ii"))
        self.assertIsNone(place_name("Abbey, Benedictine"))
        self.assertIsNone(place_name(None))

    def test_reviewed_names_by_trail_id(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "official_names.csv"
            path.write_text("﻿trail_id,name,state\nu310900144,Two Rivers Trail ,OK\nk1,,OK\n", encoding="utf-8")
            self.assertEqual({"u310900144": "Two Rivers Trail"}, reviewed_names(path))  # a blank name is skipped
            self.assertEqual({}, reviewed_names(Path(d) / "none.csv"))

    def test_only_approved_hiker_names_rename_a_named_trail(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "official_names.csv"
            path.write_text(
                "trail_id,name,source,approved_by_hand\n"
                "w1,Ridge Loop,hiker,yes\n"   # a hiker's change, approved: applies
                "w2,Creek Path,hiker,\n"      # not approved yet
                "w3,Old Mill Trail,owner,yes\n",  # not a rename
                encoding="utf-8")
            self.assertEqual({"w1": "Ridge Loop"}, reviewed_names(path, renames=True))
            self.assertEqual(3, len(reviewed_names(path)))


class ReviewListTest(unittest.TestCase):
    def test_tidy_and_problems(self):
        import sys
        from pathlib import Path
        sys.path.insert(0, str(Path(__file__).parent / "names"))
        from make_official_names import problem, tidy
        self.assertEqual("Corbett's Glen Trail", tidy("corbett's glen  Trail"))
        self.assertEqual("Trail of the Cedars", tidy("trail of the cedars"))
        self.assertEqual("", problem("Lake Creek Trail", "Tongass National Forest"))
        self.assertEqual("a label, not a name", problem("Unmaintained Track", "Wekiwa Springs State Park"))
        self.assertEqual("only the land's name", problem("Black Creek Park Trail", "Black Creek Park"))
        self.assertEqual("only a park's name", problem("Forbes State Forest Trail", ""))
        self.assertTrue(problem("Appalachian Trail", "").startswith("long-distance"))
        self.assertTrue(problem("Falls Creek", "Bridger National Forest").startswith("no trail word"))


if __name__ == "__main__":
    unittest.main()
