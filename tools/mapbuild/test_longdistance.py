"""python -m unittest tools/mapbuild/test_longdistance.py"""
import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import longdistance as L  # noqa: E402
import pct_miles as P  # noqa: E402

L.T.log = lambda _m: None


class ElevationTest(unittest.TestCase):
    def test_corrupt_pixels_are_missing_before_interpolation(self):
        import tempfile
        from PIL import Image

        with tempfile.TemporaryDirectory() as folder:
            dem = L.T.Dem()
            dem.dir = Path(folder)
            path = dem.path(1, 2)
            path.parent.mkdir()
            image = Image.new("RGB", (256, 256), (128, 225, 0))
            image.putpixel((1, 0), (0, 0, 0))
            image.putpixel((2, 0), (255, 255, 255))
            image.putpixel((3, 0), (127, 170, 0))
            image.save(path)
            tile = dem.tile(1, 2)
            self.assertEqual(225, tile[0, 0])
            self.assertTrue(np.isnan(tile[0, 1:3]).all())
            self.assertEqual(-86, tile[0, 3])

    def test_only_known_damaged_michigan_tile_loses_the_false_zero_strip(self):
        import tempfile
        from unittest.mock import patch
        from PIL import Image

        with tempfile.TemporaryDirectory() as folder:
            dem = L.T.Dem()
            dem.dir = Path(folder)
            path = dem.path(2138, 2975)
            path.parent.mkdir()
            Image.new("RGB", (256, 256), (128, 0, 0)).save(path)
            self.assertEqual(0, dem.tile(2138, 2975)[120, 50])
            dem.cache.clear()
            with patch.object(L.T.hashlib, "sha256") as digest:
                digest.return_value.hexdigest.return_value = (
                    "35e3acf73c13e75011034f1191ad769ebb491ff02f0a843dee9ec38d668156d5"
                )
                tile = dem.tile(2138, 2975)
            self.assertTrue(np.isnan(tile[120, 50]))
            self.assertEqual(0, tile[120, 200])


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


def _rel(tid, name, *parts):
    ps = [np.asarray(p, dtype=float) for p in parts]
    return {"trail_id": tid, "name": name, "line": ps[0], "parts": ps}


def _north(lon, lat0, lat1, n=20):
    return [(lon, lat0 + (lat1 - lat0) * k / n) for k in range(n + 1)]


class MainLineTest(unittest.TestCase):
    """Session L1: a route's main line from its relations."""
    spec = {"from": "S"}

    def test_a_spur_drops_out_and_the_line_runs_south_to_north(self):
        main = _north(-110.0, 40.0, 40.5)
        spur = [(-110.0, 40.25), (-109.98, 40.25)]  # to a shelter, from the middle
        sections = L.main_line([_rel("r1", "Trail", main, spur)], self.spec)
        self.assertEqual(1, len(sections))
        line = sections[0]["line"]
        self.assertAlmostEqual(40.0, line[0][1])
        self.assertAlmostEqual(40.5, line[-1][1])
        self.assertTrue(all(abs(x + 110.0) < 1e-9 for x in line[:, 0]))

    def test_a_long_gap_stays_a_gap_and_starts_a_section(self):
        a, b = _north(-110.0, 40.0, 40.3), _north(-110.0, 40.4, 40.7)
        sections = L.main_line([_rel("r1", "Trail", b, a)], self.spec)
        self.assertEqual(2, len(sections))
        self.assertAlmostEqual(11_120, sections[1]["gap_before_m"], delta=50)
        self.assertEqual(0.0, sections[0]["gap_before_m"])

    def test_segments_name_their_stretch_of_the_whole_trail(self):
        whole = _north(-110.0, 40.0, 40.6, 60)
        seg = _north(-110.0, 40.2, 40.4, 20)
        sections = L.main_line([_rel("r1", "Trail", whole), _rel("r2", "Segment 2", seg)], self.spec)
        self.assertEqual(["Trail", "Segment 2", "Trail"], [s["name"] for s in sections])
        self.assertEqual(["r1", "r2", "r1"], [s["trail_id"] for s in sections])

    def test_a_winding_trail_isnt_cut_by_a_short_jump_across(self):
        # A horseshoe: its two arms end 2 km apart, 60 km round by the trail.
        arm1, top, arm2 = _north(-110.0, 40.0, 40.25), [(-110.0 + k * 0.0025, 40.25) for k in range(11)], _north(-109.975, 40.25, 40.0)
        line = arm1 + top[1:] + arm2[1:]
        sections = L.main_line([_rel("r1", "Trail", line[:30], line[29:])], {"from": "W", "ends": (line[0], line[-1])})
        total = sum(L.T.line_length(s["line"]) for s in sections)
        self.assertGreater(total, 50_000)

    def test_a_loop_goes_round_from_its_extreme_point(self):
        ring = [(-110.0 + 0.1 * np.cos(a), 40.0 + 0.1 * np.sin(a)) for a in np.linspace(0, 2 * np.pi, 73)]
        sections = L.main_line([_rel("r1", "Loop", ring[:40], ring[39:])], {"from": "N", "loop": True})
        line = np.concatenate([s["line"] for s in sections])
        self.assertAlmostEqual(40.1, line[0][1], places=3)
        circumference = 2 * np.pi * 0.1 * 111_320 * (1 + np.cos(np.radians(40))) / 2
        self.assertAlmostEqual(1.0, sum(L.T.line_length(s["line"]) for s in sections) / circumference, delta=0.15)

    def test_the_new_routes_have_unique_ids_and_every_one_a_way_to_pick_or_a_file(self):
        routes = L.ROUTES + L.MORE_ROUTES
        self.assertEqual(len(routes), len({r["id"] for r in routes}))
        self.assertEqual(54, len(routes))
        for r in L.MORE_ROUTES:
            self.assertTrue("pick" in r or Path(r["file"]).exists(), r["id"])
            self.assertIn(r["from"], "SNWE")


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


class TownServicesTest(unittest.TestCase):
    def test_hours_and_amenities_are_kept_with_the_service(self):
        place = {"id": "atp:loves:1", "name": "Love's", "lon": -105, "lat": 39,
                 "tags": {"opening_hours": "Mo-Su 00:00-24:00", "hours_collected": "2026-12-20",
                          "showers": "yes", "laundry": "no"}}
        service = L.service_record(place, 250)
        self.assertEqual("alltheplaces", service["src"])
        self.assertEqual("Mo-Su 00:00-24:00", service["details"]["opening_hours"])
        self.assertEqual("yes", service["details"]["showers"])
        self.assertEqual("no", service["details"]["laundry"])


if __name__ == "__main__":
    unittest.main()
