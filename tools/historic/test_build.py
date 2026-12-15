"""Tests for build.py (Session 23C). Run: python -m unittest tools/historic/test_build.py"""
import copy
import json
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build  # noqa: E402

SOURCES = {
    "book": {"book": "A Walk", "author": "A. Walker", "published": 1900, "edition": "1900", "public_domain": "Before 1931.",
             "url": "https://example.org/a-walk", "text_url": "https://example.org/a-walk.txt", "ocr": False},
}
TEXT = "Chapter I.\n\nWe set out from the _old_ town at dawn,\nand by noon “stood on the summit” of the hill.\n"

JOURNEY = {
    "id": "a-walk", "title": "A Walk", "source": "book", "travelled": "June 1899", "year": 1899, "method": "foot",
    "categories": ["APPALACHIAN"], "summary": "A short walk.",
    "stops": [
        {"id": "town", "name": "The town", "date": "June 1, 1899", "lat": 40.0, "lon": -75.0, "placed": "The town", "chapter": "I",
         "passage": "We set out from the old town at dawn,"},
        {"id": "hill", "name": "The hill", "date": "June 1, 1899", "lat": 40.01, "lon": -75.0, "placed": "The summit", "chapter": "I",
         "passage": "and by noon \"stood on the summit\" of the hill."},
        {"id": "lost", "name": "A camp", "date": "June 1899", "placed": "Not placed", "chapter": "I", "passage": "We set out"},
    ],
    "segments": [{"to": "hill", "tier": "reconstructed", "why": "Up the road.", "via": [[40.005, -75.001]]}],
    "walk_today": {"name": "Up the hill", "note": "A path.", "points": [
        {"name": "Start", "lat": 40.0, "lon": -75.0}, {"name": "Top", "lat": 40.01, "lon": -75.0, "stop": "hill"}]},
}


class BuildTest(unittest.TestCase):
    def build(self, journey):
        return build.build_journey(journey, SOURCES, {"book": TEXT})

    def test_a_good_journey(self):
        out = self.build(JOURNEY)
        self.assertEqual(["APPALACHIAN"], out["categories"])
        self.assertEqual([[40.0, -75.0], [40.005, -75.001], [40.01, -75.0]], out["segments"][0]["line"])
        self.assertAlmostEqual(1112, out["lengthMeters"], delta=15)
        # A stop with no place is kept for the page but not drawn.
        self.assertNotIn("at", out["stops"][2])
        self.assertEqual("hill", out["walkToday"]["points"][1]["stop"])

    def test_a_passage_must_be_in_the_book(self):
        bad = copy.deepcopy(JOURNEY)
        bad["stops"][0]["passage"] = "We set out from the new town at dawn,"
        with self.assertRaisesRegex(build.Problem, "isn't in A Walk"):
            self.build(bad)

    def test_the_rules(self):
        cases = [
            (lambda j: j.update(categories=["NARNIA"]), "categories"),
            (lambda j: j["segments"][0].update(tier="certain"), "tier"),
            (lambda j: j["segments"][0].update(to="lost"), "isn't placed"),
            (lambda j: j["stops"][0].update(passage="word " * 71), "70"),
            (lambda j: j.update(walk_today={"name": "x", "note": "y", "points": [{"name": "a", "lat": 1, "lon": 1}]}), "two points"),
            (lambda j: j.update(walk_today={"none": "Under a lake."}), "can't be walked today"),
            (lambda j: j.update(sections=[{"name": "Up", "from": "town", "to": "lost"}]), "between placed stops"),
        ]
        for change, message in cases:
            bad = copy.deepcopy(JOURNEY)
            change(bad)
            with self.assertRaisesRegex(build.Problem, message):
                self.build(bad)

    def test_how_they_did_it(self):
        """Passages from the camping manuals (Session H13): checked against their own book, and the journey
        is listed under Camping too."""
        sources = dict(SOURCES, manual={**SOURCES["book"], "book": "A Manual", "author": "A. Camper", "published": 1907})
        texts = {"book": TEXT, "manual": "Chapter IX.\n\nCarry a _light_ canoe,\nand a light outfit.\n"}
        j = copy.deepcopy(JOURNEY)
        j["how"] = [{"about": "A light canoe", "source": "manual", "chapter": "IX", "passage": "Carry a light canoe, and a light outfit."}]
        out = build.build_journey(j, sources, texts)
        self.assertEqual(["APPALACHIAN", "CAMPING"], out["categories"])
        self.assertEqual({"about": "A light canoe", "author": "A. Camper", "book": "A Manual", "published": 1907,
                          "url": "https://example.org/a-walk", "chapter": "IX", "passage": "Carry a light canoe, and a light outfit."},
                         out["how"][0])
        self.assertNotIn("how", self.build(JOURNEY))
        for change, message in [
            (dict(passage="Carry a heavy canoe."), "isn't in A Manual"),
            (dict(source="nobody"), "unknown source"),
            (dict(about=""), "missing about"),
        ]:
            bad = copy.deepcopy(j)
            bad["how"][0].update(change)
            with self.assertRaisesRegex(build.Problem, message):
                build.build_journey(bad, sources, texts)
        late = dict(sources, manual={**sources["manual"], "published": 1935})
        with self.assertRaisesRegex(build.Problem, "not before 1931"):
            build.build_journey(j, late, texts)

    def test_then_lines(self):
        """How places looked then (Session H07): lines from a file in then/, such as Glacier Bay's 1879 ice fronts."""
        j = copy.deepcopy(JOURNEY)
        j["then_lines"] = [{"name": "The ice in 1879", "note": "From the USGS.", "file": "glacier-bay-ice-fronts", "key": 1879}]
        out = self.build(j)
        line = out["thenLines"][0]
        self.assertEqual(("The ice in 1879", "From the USGS."), (line["name"], line["note"]))
        self.assertTrue(line["lines"] and all(len(part) >= 2 for part in line["lines"]))
        self.assertNotIn("thenLines", self.build(JOURNEY))
        for change, message in [
            (dict(note=""), "needs a name, a note"),
            (dict(file="no-such-file"), "no file"),
            (dict(key=1066), "no lines"),
        ]:
            bad = copy.deepcopy(j)
            bad["then_lines"][0].update(change)
            with self.assertRaisesRegex(build.Problem, message):
                self.build(bad)

    def test_only_books_published_before_1931(self):
        late = {"book": dict(SOURCES["book"], published=1931)}
        with self.assertRaisesRegex(build.Problem, "1931"):
            build.build_journey(JOURNEY, late, {"book": TEXT})

    def test_ocr_scans_match_closely(self):
        scan = "We had now arrived at the river, about a quarter of a mile above the jxmction of the Red Fork ; but the banks"
        self.assertTrue(build.in_source("We had now arrived at the river, about a quarter of a mile above the junction of the Red Fork;", scan, True))
        self.assertFalse(build.in_source("We had now arrived at the lake, ten miles below the mouth of the Grand River at the fort;", scan, True))

    def test_the_revision_goes_up_only_when_something_changed(self):
        out = {"version": 1, "categories": ["A"], "journeys": [{"id": "a"}]}
        first = build.with_revision(out, {**out})  # a file from before revisions
        self.assertEqual(1, first["revision"])
        self.assertEqual(first, build.with_revision(out, first))
        self.assertEqual(2, build.with_revision({**out, "journeys": [{"id": "b"}]}, first)["revision"])

    def test_the_apps_file_is_up_to_date(self):
        here = Path(build.__file__).parent
        sources = json.loads((here / "sources.json").read_text(encoding="utf-8"))
        shipped = json.loads(build.OUT.read_text(encoding="utf-8"))
        self.assertEqual(shipped, build.with_revision(build.build(here / "journeys", sources, offline=True), shipped))

    def test_the_real_journeys_follow_the_rules(self):
        here = Path(build.__file__).parent
        sources = json.loads((here / "sources.json").read_text(encoding="utf-8"))
        out = build.build(here / "journeys", sources, offline=True)
        self.assertGreaterEqual(len(out["journeys"]), 9)
        self.assertEqual(build.CATEGORIES, out["categories"])

    def test_pro_journeys_are_marked_and_kept_from_older_apps(self):
        """Version 2: the app's file marks Pro journeys; the file older apps read has only the free ones."""
        self.assertFalse(self.build(JOURNEY)["pro"])
        self.assertTrue(self.build({**JOURNEY, "pro": True})["pro"])
        out = {"version": 2, "categories": ["A"], "journeys": [{"id": "free", "pro": False}, {"id": "paid", "pro": True}]}
        self.assertEqual({"version": 1, "categories": ["A"], "journeys": [{"id": "free"}]}, build.free_v1(out))

    def test_older_apps_get_the_free_journeys_that_ship(self):
        shipped = json.loads(build.OUT.read_text(encoding="utf-8"))
        older = json.loads(build.OUT_V1.read_text(encoding="utf-8"))
        self.assertEqual(build.FORMAT_VERSION, shipped["version"])
        self.assertEqual(1, older["version"])
        self.assertEqual([j["id"] for j in shipped["journeys"] if not j["pro"]], [j["id"] for j in older["journeys"]])
        self.assertTrue(any(j["pro"] for j in shipped["journeys"]))


if __name__ == "__main__":
    unittest.main()
