"""python -m unittest tools/mapbuild/test_longdistance.py"""
import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import longdistance as L  # noqa: E402
import pct_miles as P  # noqa: E402

L.T.log = lambda _m: None


class MileAnchorsTest(unittest.TestCase):
    def test_landmarks_that_land_on_the_wrong_part_of_the_line_are_dropped(self):
        # Mile 3 landed back near the start (where a line passes close to itself).
        pairs = [(0.0, 0.0), (1_600.0, 1.0), (3_200.0, 2.0), (500.0, 3.0), (6_400.0, 4.0)]
        self.assertEqual([(0.0, 0.0), (1_600.0, 1.0), (3_200.0, 2.0), (6_400.0, 4.0)], L.increasing(pairs))
        self.assertEqual([], L.increasing([]))

    def test_the_pct_is_calibrated_from_its_landmark_file_with_the_pctas_credit(self):
        points, credit = L.landmarks("pct")
        self.assertGreater(len(points), 2_600)
        self.assertEqual(0.0, points[0][2])
        self.assertIn("Pacific Crest Trail Association", credit)
        self.assertIn("CC BY 4.0", credit)

    def test_the_at_is_calibrated_from_the_nps_mile_points(self):
        points, credit = L.landmarks("at")
        self.assertGreater(len(points), 4_300)
        self.assertEqual((0.0, 0.5), (points[0][2], points[1][2]))
        self.assertIn("National Park Service", credit)

    def test_the_cdt_is_calibrated_from_the_forest_services_centerline(self):
        points, credit = L.landmarks("cdt")
        self.assertGreater(len(points), 3_000)
        self.assertEqual(0.0, points[0][2])
        self.assertLess(points[0][1], points[-1][1], "south to north")
        self.assertIn("Forest Service", credit)

    def test_the_jmt_is_calibrated_from_the_forest_services_itinerary_miles(self):
        points, credit = L.landmarks("jmt")
        self.assertEqual((0.0, 211.0), (points[0][2], points[-1][2]))
        self.assertIn("Inyo National Forest", credit)

    def test_distances_along_follow_the_bends(self):
        # A zigzag: straight hops between points every 1 km would cut the corners.
        zig = np.array([[-119.0 + i * 0.001, 37.0 + (i % 2) * 0.004] for i in range(41)])
        _, along = L.walk_line([zig], 1_000.0)
        self.assertAlmostEqual(L.T.line_length(zig), along[-1], delta=1.0)

    def test_a_route_with_no_landmarks_is_stretched_and_approximate(self):
        line = np.array([[-110.0, 40.0], [-110.0, 40.1]])
        miles = L.mile_anchors({"id": "lt"}, [line], 11_000.0)
        self.assertTrue(miles["approximate"])
        self.assertEqual([[0.0, 0.0], [11_000.0, 272.0]], miles["anchors"])
        self.assertNotIn("credit", miles)


class PctMilesTest(unittest.TestCase):
    def test_a_landmark_every_mile_along_the_line(self):
        # About 3.45 mi due north.
        line = [(-120.0, 45.0), (-120.0, 45.05)]
        points, total = P.landmarks(line, 1.0)
        self.assertAlmostEqual(3.45, total, places=1)
        self.assertEqual([0.0, 1.0, 2.0, 3.0], [p[2] for p in points])
        self.assertAlmostEqual(45.0 + 0.05 / total, points[1][1], places=5)

    def test_pieces_are_joined_south_to_north_whichever_way_they_run(self):
        sections = {s: [[(0.0, i * 2.0), (0.0, i * 2.0 + 1.0)], [(0.0, i * 2.0 + 2.0), (0.0, i * 2.0 + 1.0)]]
                    for i, s in enumerate(P.SECTIONS)}
        line, gaps = P.join(sections)
        self.assertEqual([], gaps)
        lats = [p[1] for p in line]
        self.assertEqual(sorted(lats), lats)
        self.assertEqual(0.0, lats[0])


if __name__ == "__main__":
    unittest.main()
