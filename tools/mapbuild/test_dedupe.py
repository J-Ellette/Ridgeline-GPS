"""Tests for dedupe.py: python tools/mapbuild/test_dedupe.py (needs numpy, shapely, pyproj)."""
import unittest

import numpy as np

import dedupe
from trails import Projected


def line(lon0, lat0, lon1, lat1, n=40):
    return np.column_stack([np.linspace(lon0, lon1, n), np.linspace(lat0, lat1, n)])


def trail(tid, name, *parts):
    from trails import line_length
    return (tid, name, {}, list(parts), sum(line_length(p) for p in parts))


class TidyTest(unittest.TestCase):
    proj = Projected("ME")

    def test_a_copy_under_a_near_identical_name_goes_into_the_route(self):
        geom = line(-68.194, 44.3491, -68.1879, 44.3514)
        kept, aliases = dedupe.tidy([trail("w2", "The Precipice Trail", geom.copy()), trail("r1", "Precipice Trail", geom.copy())], self.proj)
        self.assertEqual(["r1"], [t[0] for t in kept])
        self.assertEqual({"w2": "r1"}, aliases)

    def test_a_named_path_inside_a_longer_route_of_a_related_name_goes(self):
        whole = line(-68.30, 44.30, -68.26, 44.34)
        spur = whole[10:20].copy()
        kept, aliases = dedupe.tidy([trail("r7", "Angels Landing Trail--West Rim Trail", whole), trail("w9", "Angels Landing Trail", spur)], self.proj)
        self.assertEqual(["r7"], [t[0] for t in kept])
        self.assertEqual({"w9": "r7"}, aliases)

    def test_pieces_split_by_a_gap_are_joined(self):
        a = line(-68.30, 44.30, -68.29, 44.30)
        b = line(-68.2895, 44.30, -68.28, 44.30)  # ~40 m gap
        kept, aliases = dedupe.tidy([trail("w1", "Ocean Path", a), trail("w5", "Ocean Path", b)], self.proj)
        self.assertEqual(1, len(kept))
        self.assertEqual(2, len(kept[0][3]))
        self.assertEqual(1, len(aliases))
        self.assertAlmostEqual(kept[0][4], trail("x", "", a)[4] + trail("x", "", b)[4])

    def test_different_trails_stay_apart(self):
        a = line(-68.30, 44.30, -68.29, 44.30)
        far = line(-68.20, 44.30, -68.19, 44.30)  # same name, kilometres away
        near_other = a.copy()  # same line, unrelated name
        kept, aliases = dedupe.tidy([trail("w1", "Ocean Path", a), trail("w2", "Ocean Path", far), trail("w3", "Beehive Trail", near_other)], self.proj)
        self.assertEqual(3, len(kept))
        self.assertEqual({}, aliases)

    def test_generic_names_are_never_joined(self):
        a = line(-68.30, 44.30, -68.29, 44.30)
        b = line(-68.2895, 44.30, -68.28, 44.30)
        kept, _ = dedupe.tidy([trail("w1", "Connector Trail", a), trail("w2", "Connector", b)], self.proj)
        self.assertEqual(2, len(kept))

    def test_name_words(self):
        self.assertEqual(("precipice",), dedupe.tokens("The Precipice Trail"))
        self.assertTrue(dedupe._related(dedupe.tokens("Angels Landing Trail"), dedupe.tokens("Angels Landing Trail--West Rim Trail")))
        self.assertFalse(dedupe._related(dedupe.tokens("Rim"), dedupe.tokens("Angels Landing")))


if __name__ == "__main__":
    unittest.main()
