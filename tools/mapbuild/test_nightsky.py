"""Tests for nightsky.py: python -m unittest tools/mapbuild/test_nightsky.py"""
import sys
import tempfile
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import nightsky as N  # noqa: E402
import snow  # noqa: E402


class NightSkyTest(unittest.TestCase):
    def test_tiles_cover_the_lower_48_and_its_margin(self):
        t = N.tiles()
        self.assertIn((5, 4), t)    # Pacific Northwest
        self.assertIn((11, 5), t)   # New England
        self.assertIn((7, 4), t)    # northern Colorado (110-100° W, 50-40° N)
        self.assertIn((7, 5), t)    # southern Colorado (40-30° N)
        self.assertIn((9, 6), t)    # Florida and the Gulf
        self.assertIn((5, 3), t)    # southern Canada, for the margin
        self.assertNotIn((4, 4), t)
        self.assertEqual(N.tile_name("VNP46A4.A2025001.h08v05.002.2025161112912.h5"), (8, 5))
        self.assertIsNone(N.tile_name("readme.txt"))

    def test_reads_the_composite_with_its_scale_and_fill(self):
        import h5py
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "t.h5"
            with h5py.File(path, "w") as f:
                ds = f.create_dataset("HDFEOS/GRIDS/VIIRS_Grid_DNB_2d/Data Fields/AllAngle_Composite_Snow_Free",
                                      data=np.array([[10, 65535], [0, 250]], dtype=np.uint16))
                ds.attrs["_FillValue"] = np.uint16(65535)
                ds.attrs["scale_factor"] = np.float32(0.1)
                f.create_dataset("HDFEOS/GRIDS/VIIRS_Grid_DNB_2d/Data Fields/AllAngle_Composite_Snow_Free_Num",
                                 data=np.zeros((2, 2), dtype=np.uint16))
            r = N.radiance(path)
        self.assertAlmostEqual(r[0, 0], 1.0, places=5)
        self.assertTrue(np.isnan(r[0, 1]))
        self.assertAlmostEqual(r[1, 1], 25.0, places=4)

    def test_shrink_ignores_missing_cells(self):
        a = np.array([[1.0, 3.0, np.nan, np.nan], [np.nan, 2.0, np.nan, np.nan]])
        s = N.shrink(a, 2)
        self.assertAlmostEqual(s[0, 0], 2.0)
        self.assertTrue(np.isnan(s[0, 1]))

    def test_light_spreads_but_is_not_made(self):
        k = N.kernel(37.0)
        self.assertAlmostEqual(k.sum(), 1.0, places=9)
        self.assertTrue(np.allclose(k, k[::-1, ::-1]))
        light = np.zeros((301, 301))
        light[150, 150] = 1000.0
        sky = N.spread(light, k)
        self.assertAlmostEqual(sky.sum(), 1000.0, delta=1.0)
        self.assertEqual(np.unravel_index(np.argmax(sky), sky.shape), (150, 150))
        # Falls off with distance, and nothing past the reach.
        self.assertGreater(sky[150, 160], sky[150, 190])
        self.assertLess(sky[150, 0], 1e-6)

    def test_bands(self):
        sky = np.array([0.1, 0.6, 2.0, 15.0, 50.0, 3.0])
        known = np.array([True, True, True, True, True, False])
        self.assertEqual(N.classify(sky, known).tolist(), [0, 1, 2, 3, 4, N.NO_DATA])

    def test_a_city_and_the_dark_far_from_it(self):
        west, north = N.WEST - N.MARGIN, N.NORTH + N.MARGIN
        rows = int(round((north - (N.SOUTH - N.MARGIN)) * N.PER_DEGREE))
        cols = int(round((N.EAST + N.MARGIN - west) * N.PER_DEGREE))
        light = np.full((rows, cols), 0.05)
        # A city 20 km across where Denver is.
        r, c = int((north - 39.74) * N.PER_DEGREE), int((-104.99 - west) * N.PER_DEGREE)
        light[r - 5:r + 6, c - 7:c + 8] = 80.0
        manifest, data, sky = N.build(light, west, north, 2025)
        day, bands, (w, n, cell) = snow.decode(data, magic=N.MAGIC)
        self.assertEqual((day.year, w, n), (2025, N.WEST, N.NORTH))
        self.assertEqual(manifest["path"], "nightsky/v1/us-2025.bin")
        self.assertEqual(N.at(bands, 39.74, -104.99), 4)            # city
        self.assertEqual(N.at(bands, 37.73, -105.51), 0)            # Great Sand Dunes, 250 km away: very dark
        self.assertGreater(N.at(sky, 39.9, -104.5), N.at(sky, 37.73, -105.51))
        with self.assertRaises(ValueError):
            snow.decode(data)  # not a snow file


if __name__ == "__main__":
    unittest.main()
