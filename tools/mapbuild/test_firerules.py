"""Tests for firerules.py: python -m unittest tools/mapbuild/test_firerules.py"""
import datetime
import sys
import unittest
from unittest.mock import Mock, patch
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import firerules as F  # noqa: E402

NOW = datetime.datetime(2026, 12, 17, 15, 0, tzinfo=datetime.timezone.utc)
TODAY = NOW.date()


def ms(day: str) -> int:
    return int(datetime.datetime.fromisoformat(day).replace(tzinfo=datetime.timezone.utc).timestamp() * 1000)


def square(x, y, size=0.1):
    return {"type": "Polygon", "coordinates": [[[x, y], [x + size, y], [x + size, y + size], [x, y + size], [x, y]]]}


def feature(props, geometry=None):
    return {"type": "Feature", "properties": props, "geometry": geometry or square(-105.0, 35.0)}


class StageWords(unittest.TestCase):
    def test_sources_own_words(self):
        cases = {
            "Fire Restriction - Stage 1": "1", "Stage_2": "2", "STAGE 1": "1", "Stage I": "1", "Stage II": "2",
            "Fire Closure - Stage 3": "3", "Closure": "3", "None": "none", "NONE": "none", "": None, None: None,
            "No Restrictions and Closures": "none", "No Fire Restrictions in Effect": "none", "Normal Fire Regulations": "none",
            "Year Round": "yearround", "YEAR ROUND": "yearround", "Prevention_Order": "yearround",
            "Undefined": None, "Special Order": "other", "Fire Restrictions Below 8,000 Feet": "other",
        }
        for words, stage in cases.items():
            self.assertEqual(F.stage_of(words), stage, words)

    def test_dates_and_links(self):
        self.assertEqual(F.day(ms("2026-08-31")), "2026-08-31")
        self.assertIsNone(F.day(None))
        self.assertEqual(F.link("dffm.az.gov"), "https://dffm.az.gov")
        self.assertEqual(F.link(" https://x.gov/a "), "https://x.gov/a")
        self.assertIsNone(F.link(" "))
        self.assertIsNone(F.link("call the office"))

    def test_current(self):
        self.assertTrue(F.current("2026-08-31", "2026-12-31", TODAY))
        self.assertFalse(F.current("2026-08-31", "2026-12-16", TODAY))
        self.assertFalse(F.current("2026-12-18", None, TODAY))
        self.assertTrue(F.current(None, None, TODAY))


class Normalizing(unittest.TestCase):
    def test_forest_service_order(self):
        a = {"ordertype": "Fire Restriction - Stage 1", "ordername": "Kiowa / Rita Blanca NG Stage I", "forestname": "Cibola National Forest",
             "startdate": ms("2026-08-31"), "enddate": ms("2026-12-31"), "rescinddate": None, "hyperlink": "https://www.fs.usda.gov/r03/cibola/alerts",
             "statement": "Stage 1 in effect."}
        n = F._r3(a, TODAY)
        self.assertEqual((n["stage"], n["unit"], n["since"], n["until"]), ("1", "Cibola National Forest", "2026-08-31", "2026-12-31"))
        self.assertIsNone(F._r3({**a, "rescinddate": ms("2026-10-01")}, TODAY))
        self.assertIsNone(F._r3({**a, "enddate": ms("2026-12-01")}, TODAY))

    def test_utah_keeps_only_orders_in_effect(self):
        a = {"Status": "Active", "RestrictionType": "Stage 1", "Agency": "04-USFS", "OrderNum": "0408-26-07", "EffectiveDate": "2026-07-04",
             "RescindedDate": None, "Link": "https://x.gov", "AreaDescription": "Fishlake"}
        self.assertEqual(F._utah(a, TODAY)["unit"], "Forest Service")
        self.assertIsNone(F._utah({**a, "Status": "Rescinded"}, TODAY))
        self.assertIsNone(F._utah({**a, "Status": "Superseded"}, TODAY))
        self.assertEqual(F._utah({**a, "Status": "Standing", "RestrictionType": "Special Order"}, TODAY)["stage"], "yearround")

    def test_new_mexico_forestry_reads_its_notes(self):
        self.assertEqual(F._nm_state({"Stage": None, "Notes": "Campfires, open fires prohibited", "County": "Sierra"}, TODAY)["stage"], "other")
        self.assertEqual(F._nm_state({"Stage": None, "Notes": "No Restrictions", "County": "Taos"}, TODAY)["stage"], "none")

    def test_nevada_area_letters_give_way_to_the_zone(self):
        n = F._nevada({"FireRestrictionStage": "Stage_1", "FireRestrictionArea": "A", "FireRestrictionZone": "Southern Nevada"}, TODAY)
        self.assertEqual(n["unit"], "Southern Nevada")


class Areas(unittest.TestCase):
    SRC = {"id": "t", "lands": "all", "norm": lambda a, today: {"stage": F.stage_of(a["s"]), "unit": a.get("u"), "link": None}}

    def test_none_areas_merge_and_undefined_is_left_out(self):
        feats = [feature({"s": "None", "u": "A"}, square(-110, 40)), feature({"s": "None", "u": "B"}, square(-109, 40)),
                 feature({"s": "Undefined"}), feature({"s": "Stage 1", "u": "C"})]
        areas = F.areas_from(self.SRC, feats, TODAY)
        self.assertEqual(sorted(a["stage"] for a in areas), ["1", "none"])
        none = next(a for a in areas if a["stage"] == "none")
        self.assertEqual(len(none["rings"]), 2)
        self.assertNotIn("unit", none)

    def test_state_lands_none_never_stands_for_federal_silence(self):
        src = {**self.SRC, "lands": "nonfederal"}
        self.assertEqual(F.areas_from(src, [feature({"s": "None"})], TODAY), [])

    def test_tiny_parcels_dropped_but_never_the_whole_order(self):
        feats = [feature({"s": "Stage 1", "u": "C"}, square(-105, 35, 0.0002))]
        areas = F.areas_from(self.SRC, feats, TODAY)
        self.assertEqual(len(areas[0]["rings"]), 1)

    def test_rings_with_holes_and_parts(self):
        g = {"type": "MultiPolygon", "coordinates": [
            [[[0, 0], [10, 0], [10, 10], [0, 10], [0, 0]], [[4, 4], [6, 4], [6, 6], [4, 6], [4, 4]]],
            [[[20, 20], [21, 20], [21, 21], [20, 20]]]]}
        rings = F.rings_of(g)
        self.assertEqual(len(rings), 3)
        self.assertEqual(rings[0], [0, 0, 10, 0, 10, 10, 0, 10])
        self.assertEqual(F.bbox_of(rings), [0, 0, 21, 21])

    def test_pack_round_trip(self):
        ring = [-105.12345, 35.5, -105.1, 35.6, -105.0, 35.5]
        packed = F.pack(ring)
        self.assertEqual(packed[:2], [-10512345, 3550000])
        self.assertEqual(packed[2:4], [2345, 10000])
        self.assertEqual(F.unpack(packed), ring)

    def test_simplify_keeps_corners(self):
        ring = [0, 0, 0.5, 0.0001, 1, 0, 1, 1, 0, 1]
        self.assertEqual(F.simplify(ring, 0.01), [0, 0, 1, 0, 1, 1, 0, 1])


class Building(unittest.TestCase):
    def setUp(self):
        self.saved = F.SOURCES
        F.SOURCES = [
            {"id": "a", "name": "A", "owner": "A", "covers": "A", "lands": "all", "url": "u", "fields": "*",
             "norm": lambda a, today: {"stage": F.stage_of(a["s"]), "unit": "Unit A", "link": "https://a.gov"}},
            {"id": "b", "name": "B", "owner": "B", "covers": "B", "lands": "all", "url": "u", "fields": "*",
             "norm": lambda a, today: {"stage": F.stage_of(a["s"]), "unit": "Unit B", "link": None}},
        ]

    def tearDown(self):
        F.SOURCES = self.saved

    @staticmethod
    def fetcher(failing=()):
        def fetch(source, offset):
            if source["id"] in failing:
                raise IOError("timed out")
            return [feature({"s": "Stage 2" if source["id"] == "a" else "None"}, square(-105 if source["id"] == "a" else -100, 35))], "2026-12-01"
        return fetch

    def test_a_failed_source_keeps_its_last_areas_and_says_since_when(self):
        first, _ = F.build(None, NOW, self.fetcher())
        previous = {**F.decode(F.encode(first)), "checked": "2026-12-17T15:00:00Z"}
        later = NOW + datetime.timedelta(hours=4)
        second, log = F.build(previous, later, self.fetcher(failing=("a",)))
        a = next(s for s in second["sources"] if s["id"] == "a")
        self.assertEqual((a["ok"], a["checked"]), (False, "2026-12-17T15:00:00Z"))
        self.assertEqual([x["stage"] for x in second["areas"] if x["src"] == "a"], ["2"])
        self.assertIn("FAIL", log[0])
        # Still failing later: the last good check stays where it was.
        third, _ = F.build({**F.decode(F.encode(second)), "checked": "2026-12-17T19:00:00Z"}, later + datetime.timedelta(hours=4), self.fetcher(failing=("a",)))
        self.assertEqual(next(s for s in third["sources"] if s["id"] == "a")["checked"], "2026-12-17T15:00:00Z")

    def test_a_source_that_never_worked_has_no_areas(self):
        doc, _ = F.build(None, NOW, self.fetcher(failing=("a",)))
        a = next(s for s in doc["sources"] if s["id"] == "a")
        self.assertEqual((a["ok"], a["checked"]), (False, None))
        self.assertFalse([x for x in doc["areas"] if x["src"] == "a"])

    def test_unchanged_content_keeps_its_version(self):
        first, _ = F.build(None, NOW, self.fetcher())
        again, _ = F.build({**F.decode(F.encode(first)), "checked": "x"}, NOW + datetime.timedelta(hours=6), self.fetcher())
        self.assertEqual(again["version"], first["version"])
        changed, _ = F.build({**F.decode(F.encode(first)), "checked": "x"}, NOW + datetime.timedelta(hours=6), self.fetcher(failing=("b",)))
        self.assertNotEqual(changed["version"], first["version"])

    def test_incomplete_page_does_not_erase_previous_orders(self):
        for page in ({}, {"features": [], "exceededTransferLimit": True}):
            with patch.object(F, "get_json", side_effect=[{}, page]), self.assertRaises(ValueError):
                F.fetch(F.SOURCES[0], F.FINE)

    def test_only_a_missing_manifest_is_first_publication(self):
        store = Mock()
        store.exceptions.NoSuchKey = FileNotFoundError
        store.get_object.side_effect = FileNotFoundError()
        self.assertIsNone(F.live_file(store, "maps"))
        store.get_object.side_effect = TimeoutError()
        with self.assertRaises(TimeoutError):
            F.live_file(store, "maps")

    def test_manifest(self):
        doc, _ = F.build(None, NOW, self.fetcher())
        data = F.encode(doc)
        m = F.manifest_for(doc, data, "2026-12-17T16:00:00Z")
        self.assertEqual(m["path"], "firerules/v1/us-20261217-1500.json.gz")
        self.assertEqual((m["date"], m["version"], m["checked"], m["bytes"]), ("2026-12-17", "2026-12-17T15:00:00Z", "2026-12-17T16:00:00Z", len(data)))
        self.assertEqual(F.decode(data)["areas"][0]["rings"], doc["areas"][0]["rings"])


# The app's reader is tested against this file (core/data FireRulesFileTest): regenerate it with
#   python tools/mapbuild/test_firerules.py --write-fixture
FIXTURE = Path(__file__).resolve().parents[2] / "core" / "data" / "src" / "test" / "resources" / "firerules-sample.json.gz"


def sample_doc() -> dict:
    def box(w, s, e, n):
        return [w, s, e, s, e, n, w, n]
    src = {"owner": "o", "covers": "c", "lands": "all", "url": "https://example.gov/layer"}
    return {
        "format": F.FORMAT, "format_version": F.FORMAT_VERSION, "version": "2026-12-17T15:00:00Z",
        "sources": [
            {"id": "usfs-r3", "name": "Forest Service Southwestern Region", **src, "updated": "2026-08-31", "ok": True},
            {"id": "nps", "name": "National Park Service", **src, "updated": "2026-07-03", "ok": True},
            {"id": "mt", "name": "Montana fire restrictions", **src, "updated": None, "ok": False, "checked": "2026-12-17T11:00:00Z"},
        ],
        "areas": [
            {"src": "usfs-r3", "stage": "1", "title": "03-03-07-26-17", "what": "Stage 1 in effect.", "unit": "Cibola National Forest",
             "since": "2026-08-31", "until": "2026-12-31", "link": "https://www.fs.usda.gov/r03/cibola/alerts",
             "bbox": [-103.5, 36.0, -103.0, 36.5], "rings": [box(-103.5, 36.0, -103.0, 36.5), box(-103.3, 36.2, -103.2, 36.3)]},
            {"src": "usfs-r3", "stage": "2", "unit": "Ended order", "since": "2026-06-01", "until": "2026-12-01",
             "bbox": [-103.5, 36.0, -103.0, 36.5], "rings": [box(-103.5, 36.0, -103.0, 36.5)]},
            {"src": "nps", "stage": "none", "bbox": [-110.0, 44.0, -109.0, 45.0], "rings": [box(-110.0, 44.0, -109.0, 45.0)]},
            {"src": "mt", "stage": "3", "unit": "Somewhere closed", "where": "North of the river",
             "bbox": [-112.0, 46.0, -111.0, 47.0], "rings": [box(-112.0, 46.0, -111.0, 47.0)]},
        ],
    }


class Fixture(unittest.TestCase):
    def test_the_apps_fixture_is_what_this_writes(self):
        self.assertEqual(F.decode(FIXTURE.read_bytes()), F.decode(F.encode(sample_doc())),
                         "regenerate: python tools/mapbuild/test_firerules.py --write-fixture")


if __name__ == "__main__" and "--write-fixture" in sys.argv:
    FIXTURE.parent.mkdir(parents=True, exist_ok=True)
    FIXTURE.write_bytes(F.encode(sample_doc()))
    print(f"Wrote {FIXTURE}")
    sys.exit(0)

if __name__ == "__main__":
    unittest.main()
