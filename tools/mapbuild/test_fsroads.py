"""Tests for fsroads.py (Session X1): python -m unittest tools/mapbuild/test_fsroads.py"""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import fsroads  # noqa: E402


def line():
    return {"type": "LineString", "coordinates": [[-105.1, 39.0], [-105.09, 39.01]]}


class Number(unittest.TestCase):
    def test_numbers_are_kept_as_recorded(self):
        for raw in ("330", "1001A", "17N03", "0260-050-05", "C020I", "1500655", "29.2B"):
            self.assertEqual(raw, fsroads.number(raw))

    def test_spaces_trimmed_and_case_raised(self):
        self.assertEqual("1001A", fsroads.number(" 1001a "))

    def test_names_and_blanks_are_not_numbers(self):
        for raw in ("ELM LOOP", "NA", "", None, "UNKNOWN"):
            self.assertEqual("", fsroads.number(raw))


class TrailNumber(unittest.TestCase):
    def test_leading_zeros_dropped_as_signed(self):
        self.assertEqual("679.A", fsroads.trail_number("0679.A"))
        self.assertEqual("611", fsroads.trail_number("611"))
        self.assertEqual("0", fsroads.trail_number("0"))

    def test_trails_use_it_and_roads_keep_theirs(self):
        [t] = fsroads.trails([{"type": "Feature", "geometry": line(), "properties": {
            "trail_no": "0679.A", "trail_name": "DEVILS HEAD SPUR", "trail_type": "TERRA"}}])
        self.assertEqual("679.A", t["properties"]["ref"])
        [r] = fsroads.roads([{"type": "Feature", "geometry": line(), "properties": {"id": "0260-050-05"}}])
        self.assertEqual("0260-050-05", r["properties"]["ref"])


class Name(unittest.TestCase):
    def test_tidied(self):
        self.assertEqual("Sheep Driveway Rd.", fsroads.name("SHEEP DRIVEWAY RD.", "40290"))

    def test_a_name_that_repeats_the_number_is_dropped(self):
        self.assertEqual("", fsroads.name("FS 330", "330"))
        self.assertEqual("", fsroads.name("0260-050-05", "0260-050-05"))

    def test_a_name_that_is_another_number_is_dropped(self):
        self.assertEqual("", fsroads.name("1043", "C020I"))

    def test_placeholders_are_dropped(self):
        self.assertEqual("", fsroads.name("UNNAMED", "12"))
        self.assertEqual("", fsroads.name(None, "12"))


class Words(unittest.TestCase):
    def test_levels(self):
        self.assertEqual("High-clearance vehicles", fsroads.level("2 - HIGH CLEARANCE VEHICLES"))
        self.assertEqual("Passenger cars", fsroads.level("3 - SUITABLE FOR PASSENGER CARS"))
        self.assertEqual("Passenger cars", fsroads.level("5 - HIGH DEGREE OF USER COMFORT"))
        self.assertEqual("Closed to vehicles", fsroads.level("1 - BASIC CUSTODIAL CARE (CLOSED)"))
        self.assertEqual("", fsroads.level(None))

    def test_surfaces(self):
        self.assertEqual("Gravel", fsroads.surface("AGG - CRUSHED AGGREGATE OR GRAVEL"))
        self.assertEqual("Paved", fsroads.surface("AC - ASPHALT"))
        self.assertEqual("Paved", fsroads.surface("P - PAVED"))
        self.assertEqual("Dirt", fsroads.surface("NAT - NATIVE MATERIAL"))
        self.assertEqual("", fsroads.surface(None))


class Features(unittest.TestCase):
    def test_road(self):
        [f] = fsroads.roads([{"type": "Feature", "geometry": line(), "properties": {
            "ID": "330", "NAME": "RAMPART RANGE", "OPER_MAINT_LEVEL": "2 - HIGH CLEARANCE VEHICLES",
            "SURFACE_TYPE": "NAT - NATIVE MATERIAL"}}])
        self.assertEqual({"kind": "road", "ref": "330", "name": "Rampart Range", "level": "High-clearance vehicles",
                          "surface": "Dirt"}, f["properties"])

    def test_only_land_trails_are_kept(self):
        out = fsroads.trails([
            {"type": "Feature", "geometry": line(), "properties": {"trail_no": "610", "trail_name": "BIG SPRINGS", "trail_type": "TERRA"}},
            {"type": "Feature", "geometry": line(), "properties": {"trail_no": "611", "trail_name": "SKI LOOP", "trail_type": "SNOW"}},
            {"type": "Feature", "geometry": line(), "properties": {"trail_no": "612", "trail_name": "RIVER", "trail_type": "WATER"}},
        ])
        self.assertEqual([("trail", "610", "Big Springs")], [(f["properties"]["kind"], f["properties"]["ref"],
                                                              f["properties"]["name"]) for f in out])

    def test_features_without_geometry_are_skipped(self):
        self.assertEqual([], fsroads.roads([{"type": "Feature", "geometry": None, "properties": {"id": "1"}}]))

    def test_schema_has_one_layer_with_roads_before_trails(self):
        spec = fsroads.schema(Path("lines.geojson"))
        self.assertIn("- id: fs\n", spec)
        self.assertIn(f"min_zoom: {fsroads.MIN_ZOOM}\n    include_when:\n      kind: road", spec)
        self.assertIn(f"min_zoom: {fsroads.MIN_ZOOM + 1}\n    include_when:\n      kind: trail", spec)
        self.assertIn("attribution: USDA Forest Service", spec)


class Window(unittest.TestCase):
    def test_a_failing_page_is_split_and_only_the_bad_record_skipped(self):
        # A fake server: IDs 100..107 exist; any query that includes 103 fails, as one bad record does on the EDW.
        def fake(url, params):
            lo, hi = [int(x) for x in __import__("re").findall(r"\d+", params["where"])]
            if lo <= 103 < hi:
                raise OSError("HTTP Error 500")
            return {"features": [{"id": i} for i in range(max(lo, 100), min(hi, 108))]}
        saved, saved_log = fsroads._get_json, fsroads.log
        fsroads._get_json, fsroads.log = fake, lambda *a: None
        try:
            got = fsroads.window("layer", "objectid", 100, 108)
        finally:
            fsroads._get_json, fsroads.log = saved, saved_log
        self.assertEqual([100, 101, 102, 104, 105, 106, 107], [f["id"] for f in got])


if __name__ == "__main__":
    unittest.main()
