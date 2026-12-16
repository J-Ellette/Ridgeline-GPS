"""Tests for easements.py (Session D05): python tools/mapbuild/test_easements.py."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import easements as E  # noqa: E402


class ForestServiceNameTest(unittest.TestCase):
    def test_roads_and_trails_kept(self):
        self.assertEqual("Antone Creek Road No. 325.1", E.forest_service_name("ANTONE CREEK ROAD NO. 325.1 (STATE OF MONTANA)"))
        self.assertEqual("Himes Creek Trail", E.forest_service_name("HIMES CREEK TRAIL"))
        self.assertEqual("Clark Creek Road #7441.1", E.forest_service_name("CLARK CREEK ROAD #7441.1 (A.W. ALLRED, ET UX)"))
        self.assertEqual("Monson Canyon Road", E.forest_service_name("ONEIDA COUNTY\r\nMonson Canyon Road"))
        self.assertEqual("Wright Creek Road and Trout Ridge Road",
                         E.forest_service_name("INMAN-POULSEN TIMBER CORPORATION - WRIGHT CREEK ROAD, TROUT RIDGE ROAD"))

    def test_forest_road_numbers(self):
        self.assertEqual("Forest Road 2207", E.forest_service_name("CHI_HINES, ELAINE D_FR2207_5460"))
        self.assertEqual("Forest Road 604a", E.forest_service_name("WAY_STROW, CHRIS A., ET UX_FR604a_5460"))

    def test_owners_left_out(self):
        # A landowner's name isn't what a hiker needs: these have no road or trail, so no name at all.
        for raw in ("West Pole Hill Road Association", "Futurity Way Ranch", "GOOLSBY, CLAIRE KEY", "FIRST NATIONAL BANK OF MARION", "DUZAN, LORAINE", "SEALASKA CORP.",
                    "BURLINGTON NORTHERN RAILROAD COMPANY RD. 1200271", "SILLER BROS INC., UNKNOWN RD. 15N14E, ACQ505", None):
            self.assertEqual("", E.forest_service_name(raw), raw)
        self.assertNotIn("Runyan", E.forest_service_name("NORTH FORK YAAK RIVER ROAD NO. 5828 (CHARLES R. RUNYAN, ET AL)"))
        self.assertEqual("Eight Mile Creek Road #10025",
                         E.forest_service_name("BRANSON, JOSEPH D. & MARTHA M, Eight Mile Creek Road #10025"))

    def test_many_roads_shortened(self):
        self.assertEqual("Ariana-Sterling Road, Backus Creek Road and 2 more", E.forest_service_name(
            "Mult. LSC Names: ARIANA-STERLING ROAD:BACKUS CREEK ROAD:BUTCHER CREEK ROAD:ST. REGIS PAPER COMPANY:SUNDAY CREEK ROAD"))


class BlmTest(unittest.TestCase):
    def test_names(self):
        self.assertEqual("Red Canyon Trail", E.blm_name("RED CANYON TRAIL; EAB"))
        self.assertEqual("Sportsmans Island / Wadsworth Island", E.blm_name("SPORTSMANS ISLAND|WADSWORTH ISLAND"))
        self.assertEqual("Muddy Creek Rd", E.blm_name("Muddy Creek Rd"))
        self.assertEqual("", E.blm_name("None"))
        self.assertEqual("Gunnision R Sma", E.blm_name("Gunnision R Sma / /1/"))

    def test_restrictions_in_plain_words(self):
        self.assertEqual(("", ""), E.blm_restriction("NONE;;;;"))
        self.assertEqual(("Day use only", "Non-motorized"), E.blm_restriction("NONE;;;Day use only;Non_motorized"))
        self.assertEqual(("Closed from 09/20 to 04/10", ""), E.blm_restriction("DATE_RANGE;09/20;04/10;;"))
        self.assertEqual(("Restrictions apply at times; check with the BLM", ""), E.blm_restriction("EVENT;;;;"))
        self.assertEqual(("", ""), E.blm_restriction("NONE;;;None;UNK"))

    def test_units(self):
        self.assertEqual("Rocky Mountain Region", E.unit_name("R02 Rocky Mountain Region"))
        self.assertEqual("Grand Junction Field Office", E.unit_name("Grand Junction Field Offi"))
        self.assertEqual("Little Snake Field Office", E.unit_name("Little Snake Fo"))
        self.assertEqual("Palm Springs/S Coast Field Office", E.unit_name("PALM SPRINGS/S COAST FLD OFC"))


if __name__ == "__main__":
    unittest.main()
