"""Tests for overture.py (Session D04): python tools/mapbuild/test_overture.py."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import overture as O  # noqa: E402


def place(pid, cat, name, lat, lon, conf=0.9):
    return {"id": f"o{pid}", "category": cat, "name": name, "lat": lat, "lon": lon, "confidence": conf, "tags": {}}


class CategoryTest(unittest.TestCase):
    def test_shops(self):
        self.assertEqual("GROCERY", O.category("grocery_store", "City Market"))
        self.assertEqual("GROCERY", O.category("supermarket", "Safeway"))
        self.assertEqual("CONVENIENCE_STORE", O.category("convenience_store", "Kum & Go"))
        self.assertEqual("GAS_STATION", O.category("gas_station", "Conoco"))
        self.assertIsNone(O.category("fueling_station", "Tesla Supercharger"))
        self.assertIsNone(O.category("restaurant", "Moonlight Pizza"))
        self.assertIsNone(O.category("grocery_store", ""))

    def test_outfitters(self):
        self.assertEqual("OUTFITTER", O.category("outdoor_store", "Mountain Chalet"))
        self.assertIsNone(O.category("outdoor_store", "Sunset Patio Furniture"))
        # Sporting goods only when the name says outdoors: not a golf or team-sports shop.
        self.assertEqual("OUTFITTER", O.category("sporting_goods_store", "REI"))
        self.assertEqual("OUTFITTER", O.category("sporting_goods_store", "Backcountry Experience"))
        self.assertIsNone(O.category("sporting_goods_store", "Golf Galaxy"))

    def test_not_shops(self):
        self.assertIsNone(O.category("grocery_store", "Front Range Computerworks, Inc."))
        self.assertIsNone(O.category("grocery_store", "Indian Ridge Farm"))
        self.assertIsNone(O.category("outdoor_store", "Hustle Paintball"))
        self.assertIsNone(O.category("outdoor_store", "Rainbow Play Systems"))
        self.assertIsNone(O.category("post_office", "USPS Collection Point"))

    def test_business_register_alone(self):
        self.assertFalse(O.registered_only_ok("GROCERY", "Williamson Company", ["BrightQuery"]))
        self.assertTrue(O.registered_only_ok("GROCERY", "Rockies Indian Groceries", ["BrightQuery"]))
        self.assertTrue(O.registered_only_ok("GROCERY", "Williamson Company", ["BrightQuery", "Meta"]))
        self.assertTrue(O.registered_only_ok("GAS_STATION", "Coal Mine Gas Express", ["BrightQuery"]))

    def test_post_offices(self):
        self.assertEqual("POST_OFFICE", O.category("post_office", "United States Postal Service"))
        self.assertEqual("POST_OFFICE", O.category("post_office", "Leadville Post Office"))
        self.assertIsNone(O.category("post_office", "The UPS Store"))
        self.assertIsNone(O.category("post_office", "UPS Access Point"))
        self.assertIsNone(O.category("post_office", "FedEx Office Print & Ship Center"))

    def test_urgent_care(self):
        self.assertEqual("URGENT_CARE", O.category("urgent_care_clinic", "Vail Health Urgent Care"))
        self.assertEqual("URGENT_CARE", O.category("walk_in_clinic", "Salida Walk-In Clinic"))
        self.assertIsNone(O.category("urgent_care_clinic", "COVID Testing Site"))
        self.assertIsNone(O.category("walk_in_clinic", "Animal Hospital Walk-In"))
        # Mostly doctors' names under this heading: only urgent care by name.
        self.assertEqual("URGENT_CARE", O.category("emergency_or_urgent_care_facility", "Peak Urgent Care"))
        self.assertIsNone(O.category("emergency_or_urgent_care_facility", "Dr. Jane Smith, MD"))


class NamesTest(unittest.TestCase):
    def test_same_name(self):
        self.assertTrue(O.same_name("Safeway", "Safeway #1234"))
        self.assertTrue(O.same_name("The Mountain Chalet", "Mountain Chalet"))
        self.assertTrue(O.same_name("City Market", "City Market Pharmacy"))
        self.assertFalse(O.same_name("City Market", "Market Street Deli"))
        self.assertFalse(O.same_name("", "Safeway"))


# About 0.001 degrees of latitude is 111 m.
class CompareTest(unittest.TestCase):
    def test_osm_has_it_close_by(self):
        r = O.compare([place(1, "GROCERY", "Safeway", 39.0, -106.0)], [("GROCERY", "Safeway", -106.0, 39.0005)])
        self.assertEqual(["o1"], [p["id"] for p in r["in_osm"]])

    def test_osm_has_it_by_name_further_off(self):
        # 330 m off but the same name: the same store, mapped at the car park.
        r = O.compare([place(1, "GROCERY", "Safeway #12", 39.0, -106.0)], [("GROCERY", "Safeway", -106.0, 39.003)])
        self.assertEqual(1, len(r["in_osm"]))
        # 330 m off with another name: a second store.
        r = O.compare([place(1, "GROCERY", "City Market", 39.0, -106.0)], [("GROCERY", "Safeway", -106.0, 39.003)])
        self.assertEqual(1, len(r["added"]))

    def test_related_kinds_count(self):
        # A gas station OSM maps as a convenience store is the same place.
        r = O.compare([place(1, "GAS_STATION", "Shell", 39.0, -106.0)], [("CONVENIENCE_STORE", "Shell", -106.0, 39.0003)])
        self.assertEqual(1, len(r["in_osm"]))
        # A post office beside a grocery is not.
        r = O.compare([place(1, "POST_OFFICE", "Post Office", 39.0, -106.0)], [("GROCERY", "Safeway", -106.0, 39.0003)])
        self.assertEqual(1, len(r["added"]))
        # Urgent care in a hospital OSM maps: already there.
        r = O.compare([place(1, "URGENT_CARE", "St. Vincent Urgent Care", 39.0, -106.0)],
                      [("HOSPITAL", "St. Vincent Hospital", -106.0, 39.0005)])
        self.assertEqual(1, len(r["in_osm"]))

    def test_overture_repeats_itself(self):
        places = [place(1, "OUTFITTER", "Mountain Chalet", 39.0, -106.0, 0.95),
                  place(2, "OUTFITTER", "The Mountain Chalet", 39.002, -106.0, 0.8)]
        r = O.compare(places, [])
        self.assertEqual(["o1"], [p["id"] for p in r["added"]])  # the surer one kept
        self.assertEqual(["o2"], [p["id"] for p in r["repeated"]])

    def test_far_apart_both_added(self):
        places = [place(1, "GROCERY", "Safeway", 39.0, -106.0), place(2, "GROCERY", "Safeway", 39.1, -106.0)]
        self.assertEqual(2, len(O.compare(places, [("GROCERY", "Safeway", -106.0, 39.05)])["added"]))


if __name__ == "__main__":
    unittest.main()
