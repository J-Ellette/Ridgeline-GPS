"""Tests for gnis.py (Session D02): python tools/mapbuild/test_gnis.py."""
import sqlite3
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import gnis  # noqa: E402


def feature(fid, kind, name, lat, lon, alt=()):
    return {"id": f"g{fid}", "category": kind, "name": name, "lat": lat, "lon": lon, "alt_names": list(alt)}


# About 0.001 degrees of latitude is 111 m.
class NamesTest(unittest.TestCase):
    def test_same_name(self):
        self.assertTrue(gnis.same_name("Mt. Elbert", "Mount Elbert"))
        self.assertTrue(gnis.same_name("Big Spring", "Big Springs"))
        self.assertTrue(gnis.same_name("Longs Peak", "Long's Peak"))
        self.assertTrue(gnis.same_name("Bishop Peak", "Bishop Mountain"))  # the kind's word set aside
        self.assertTrue(gnis.same_name("Señor Spring", "Senor Spring"))
        self.assertFalse(gnis.same_name("Cold Spring", "Hot Spring"))
        self.assertFalse(gnis.same_name("Spring", "Peak"))  # nothing but the kind's words: not a match
        self.assertFalse(gnis.same_name("North Twin Peak", "South Twin Peak"))

    def test_tidy(self):
        self.assertEqual("Chief Cheley Peak", gnis.tidy("Chief Cheley Peak (not official)"))
        self.assertEqual("O-Wi-Yu-Kuts Plateau", gnis.tidy("O-WI-YU-KUTS  PLATEAU"))
        self.assertEqual("McClure Pass", gnis.tidy("McClure Pass"))


class CompareTest(unittest.TestCase):
    osm = [
        ("n1", "PEAK", "Mount Elbert", -106.4453, 39.1178),
        ("n2", "SPRING", "", -105.0, 40.0),
        ("n3", "PEAK", "Point 12345", -105.5, 39.5),
        ("n4", "WATERFALL", "Ouzel Falls", -105.583, 40.198),
        ("n5", "DRINKING_WATER", "Lost Spring", -105.2, 40.2),
    ]

    def sort(self, *features):
        r = gnis.compare(list(features), self.osm)
        return {k: [x[0]["id"] if isinstance(x, tuple) else x["id"] for x in v] for k, v in r.items()}

    def test_matched_when_osm_has_it_by_name(self):
        r = self.sort(feature(1, "PEAK", "Mt Elbert", 39.1180, -106.4450),
                      feature(2, "SPRING", "Lost Spring", 40.2004, -105.2))  # a tap mapped at the spring
        self.assertEqual(["g1", "g2"], r["matched"])

    def test_an_alternate_name_matches_too(self):
        r = self.sort(feature(3, "WATERFALL", "Ouzel Fall", 40.1985, -105.583, alt=["Ouzel Falls"]))
        self.assertEqual(["g3"], r["matched"])

    def test_an_unnamed_osm_spring_takes_the_name(self):
        r = self.sort(feature(4, "SPRING", "Bear Spring", 40.0005, -105.0),
                      feature(5, "SPRING", "Elk Spring", 40.0006, -105.0))  # the same unnamed spring isn't named twice
        self.assertEqual(["g4"], r["named"])
        self.assertEqual(["g5"], r["added"])

    def test_disagreements_are_listed_for_review(self):
        r = self.sort(feature(6, "PEAK", "Grizzly Peak", 39.5005, -105.5),  # another name 55 m off
                      feature(7, "PEAK", "Mount Elbert", 39.15, -106.4453))  # the same name 3.6 km off
        self.assertEqual(["g6", "g7"], r["review"])

    def test_added_when_osm_lacks_it(self):
        r = self.sort(feature(8, "MOUNTAIN_PASS", "Hagerman Pass", 39.26, -106.48),
                      feature(9, "SPRING", "Far Spring", 40.01, -105.0))  # 1.1 km from the unnamed one
        self.assertEqual(["g8", "g9"], r["added"])


class ReadTest(unittest.TestCase):
    def test_reads_kinds_and_other_names_without_slurs_or_lost_places(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "g.gpkg"
            db = sqlite3.connect(path)
            db.execute("CREATE TABLE DomesticNames (feature_id, feature_name, feature_class, prim_lat_dec, prim_long_dec)")
            db.execute("CREATE TABLE Gaz_Names (feature_id, feature_name, feature_name_official)")
            db.executemany("INSERT INTO DomesticNames VALUES (?, ?, ?, ?, ?)", [
                (1, "Petite Tetons", "Summit", 39.1, -105.1),
                (2, "Whiskey Springs", "Spring", 39.2, -105.2),
                (3, "Old Spring (historical)", "Spring", 39.3, -105.3),
                (4, "Clear Creek", "Stream", 39.4, -105.4),
                (5, "Nowhere Spring", "Spring", 0, 0),
                (6, "Rifle Falls", "Falls", 39.6, -107.7),
            ])
            db.executemany("INSERT INTO Gaz_Names VALUES (?, ?, ?)", [
                (1, "Petite Tetons", 1), (1, "Squaw Mountain", 2), (1, "LITTLE TETONS", 2),
                (2, "Whiskey Springs", 1), (2, "Whiskey Spring", 2), (2, "Whiskey Spring", 3),
            ])
            db.commit()
            db.close()
            got = {g["id"]: g for g in gnis.read(path)}
        self.assertEqual({"g1", "g2", "g6"}, set(got))
        self.assertEqual(["Little Tetons"], got["g1"]["alt_names"])
        self.assertEqual(["Whiskey Spring"], got["g2"]["alt_names"])
        self.assertEqual(("PEAK", "SPRING", "WATERFALL"), (got["g1"]["category"], got["g2"]["category"], got["g6"]["category"]))



class FailureTest(unittest.TestCase):
    def test_a_state_without_its_gazetteer_still_builds(self):
        def down(code):
            raise OSError("USGS is down")
        real = gnis.gazetteer
        gnis.gazetteer = down
        try:
            self.assertEqual([], gnis.Gnis(["CO"]).for_state("CO"))
        finally:
            gnis.gazetteer = real


if __name__ == "__main__":
    unittest.main()
