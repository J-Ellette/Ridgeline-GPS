"""Tests for pois.py's winter places (Session 21C): python tools/mapbuild/test_pois.py."""
import unittest

from pois import category, drop_twins
from trails import Projected


class WinterPlacesTest(unittest.TestCase):
    def test_found_by_name_or_yurt_building(self):
        # Berthoud Pass's warming hut is mapped as toilets; its name says what it is.
        self.assertEqual("WARMING_HUT", category({"name": "Berthoud Pass Warming Hut", "amenity": "toilets"}))
        self.assertEqual("WARMING_HUT", category({"name": "Nordic Council Warming Hut", "tourism": "alpine_hut"}))
        self.assertEqual("YURT", category({"name": "Sawmill Yurt"}))
        self.assertEqual("YURT", category({"name": "Clark Peak Yurt", "building": "ger"}))
        self.assertEqual("SNO_PARK", category({"name": "Mt. Hood Meadows Sno-Park", "amenity": "parking"}))
        self.assertEqual("SNO_PARK", category({"name": "Swift Creek Sno Park"}))

    def test_not_restaurants_trails_or_homes(self):
        self.assertEqual("RESTAURANT", category({"name": "Yurt Dinners", "amenity": "restaurant"}))
        self.assertIsNone(category({"name": "Yurt Loop", "highway": "path"}))
        self.assertIsNone(category({"building": "yurt"}))  # no name or tourism tag: usually someone's home
        self.assertIsNone(category({"name": "Snoqualmie Park"}))

    def test_help_in_an_emergency(self):
        self.assertEqual("HOSPITAL", category({"amenity": "hospital", "name": "Hillcrest Hospital"}))
        self.assertEqual("HOSPITAL", category({"healthcare": "hospital", "emergency": "yes"}))
        self.assertIsNone(category({"amenity": "hospital", "emergency": "no", "name": "Rehab Center"}))
        self.assertEqual("URGENT_CARE", category({"amenity": "clinic", "name": "Cleveland Urgent Care"}))
        self.assertEqual("URGENT_CARE", category({"healthcare": "clinic", "healthcare:speciality": "urgent_care"}))
        self.assertEqual("URGENT_CARE", category({"amenity": "doctors", "urgent_care": "yes"}))
        self.assertIsNone(category({"amenity": "clinic", "name": "Family Dental"}))
        self.assertEqual("RESCUE_BASE", category({"emergency": "mountain_rescue", "name": "Alpine Rescue Team"}))
        self.assertEqual("RESCUE_BASE", category({"emergency": "ambulance_station", "name": "County Search and Rescue"}))
        self.assertIsNone(category({"name": "Search and Rescue Dog Park", "leisure": "dog_park"}))
        self.assertIsNone(category({"name": "Private Yurt", "access": "private"}))
        self.assertEqual("SHELTER", category({"amenity": "shelter"}))  # an ordinary shelter is still one
        # Bear Valley's Nordic trail to its hut, and San Francisco's café named Warming Hut.
        self.assertIsNone(category({"name": "11. Warming Hut", "piste:type": "nordic"}))
        self.assertIsNone(category({"name": "Warming Hut Park Store", "shop": "gift"}))

    def test_shops(self):
        # Session D04: outfitters and gas stations.
        self.assertEqual("OUTFITTER", category({"name": "Mountain Chalet", "shop": "outdoor"}))
        self.assertEqual("OUTFITTER", category({"name": "Ute Mountaineer", "shop": "mountaineering"}))
        self.assertEqual("OUTFITTER", category({"name": "Backcountry Experience", "shop": "sports"}))
        self.assertIsNone(category({"name": "Golf Galaxy", "shop": "sports"}))
        self.assertEqual("GAS_STATION", category({"name": "Conoco", "amenity": "fuel"}))
        self.assertEqual("GROCERY", category({"name": "Safeway", "shop": "supermarket"}))

    def test_a_hut_mapped_twice_is_kept_once(self):
        proj = Projected("CA")
        point = ("n1", "WARMING_HUT", "Osborne Ridge Warming Hut", -120.029158, 38.454669, {})
        building = ("w2", "WARMING_HUT", "Osborne Ridge Warming Hut", -120.029177, 38.454643, {})
        far = ("w3", "WARMING_HUT", "Osborne Ridge Warming Hut", -120.05, 38.47, {})  # another 2 km off
        water = ("w4", "DRINKING_WATER", "", -120.029177, 38.454643, {})
        kept = drop_twins([building, point, far, water], proj)
        self.assertEqual(["n1", "w3", "w4"], sorted(k[0] for k in kept))


if __name__ == "__main__":
    unittest.main()
