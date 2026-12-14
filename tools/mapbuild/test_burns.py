"""Tests for burns.py: python -m unittest tools/mapbuild/test_burns.py"""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import burns  # noqa: E402


def square(x, y, size=0.1):
    return {"type": "Polygon", "coordinates": [[[x, y], [x + size, y], [x + size, y + size], [x, y + size], [x, y]]]}


def fire(name, year, geometry, source, acres=1000, irwin=None, fid="f"):
    return burns.feature(geometry, name, year, acres, source, fid, burns.irwin(irwin))


class BurnsTest(unittest.TestCase):
    def test_names(self):
        self.assertEqual(burns.fire_name("CAMERON PEAK"), "Cameron Peak")
        self.assertEqual(burns.fire_name("EAST TROUBLESOME"), "East Troublesome")
        self.assertEqual(burns.fire_name("WF-12 SOUTH-FORK"), "WF-12 South-Fork")
        self.assertEqual(burns.fire_name("COMPLEX II"), "Complex II")
        self.assertEqual(burns.fire_name("  "), "")
        self.assertEqual(burns.fire_name(None), "")

    def test_irwin_ids_are_compared_in_one_form(self):
        self.assertEqual(burns.irwin("{53741a13-c52b}"), "53741A13-C52B")
        self.assertIsNone(burns.irwin(""))

    def test_only_polygons_are_kept_and_rounded(self):
        g = burns.polygons({"type": "GeometryCollection", "geometries": [
            {"type": "LineString", "coordinates": [[0, 0], [1, 1]]},
            {"type": "Polygon", "coordinates": [[[0.123456789, 0], [1, 0], [1, 1], [0.123456789, 0]]]},
        ]})
        self.assertEqual(g["type"], "MultiPolygon")
        self.assertEqual(len(g["coordinates"]), 1)
        self.assertEqual(g["coordinates"][0][0][0], [0.12346, 0])
        self.assertIsNone(burns.polygons({"type": "Point", "coordinates": [0, 0]}))
        self.assertIsNone(burns.polygons(None))

    def test_nifc_adds_only_fires_mtbs_lacks(self):
        mtbs = [
            fire("CAMERON PEAK", 2020, square(-105.6, 40.6), "MTBS", irwin="{AAA}"),
            fire("MIDDLE FORK COMPLEX", 2024, square(-110, 44, 0.5), "MTBS"),
        ]
        nifc = [
            fire("Cameron Peak II", 2020, square(-100, 30), "NIFC", irwin="aaa"),          # same IRWIN ID
            fire("CAMERON PEAK", 2020, square(-101, 31), "NIFC"),                          # same name and year
            fire("NELLIE", 2024, square(-109.9, 44.1), "NIFC"),                            # inside the complex
            fire("OLD BURN AGAIN", 2026, square(-109.9, 44.1), "NIFC", irwin="b"),        # same place, years later
            fire("NEW ONE", 2026, square(-120, 45), "NIFC", acres=600, irwin="c"),
            fire("NEW ONE", 2026, square(-120, 45, 0.2), "NIFC", acres=900, irwin="c"),   # a second perimeter: the larger
        ]
        merged = burns.merge(mtbs, nifc)
        added = [(f["properties"]["name"], f["properties"]["acres"]) for f in merged[len(mtbs):]]
        self.assertEqual(sorted(added), [("New One", 900), ("Old Burn Again", 1000)])

    def test_schema_names_the_layer_and_its_fields(self):
        text = burns.schema(Path("work/burns/burns.geojson"))
        self.assertIn("- id: burns", text)
        for key in ("name", "year", "acres", "src"):
            self.assertIn(f"- key: {key}", text)
        self.assertIn("type: geojson", text)


if __name__ == "__main__":
    unittest.main()
