"""Offline tests for the national park places builder (SP2)."""
import gzip
import sqlite3
import tempfile
import unittest
from pathlib import Path

from nps import build, check, closures, point, similar


def place(**extra):
    row = {"id": "6DB1E2A3-0000-4000-8000-000000000001", "name": "Pines Campground", "parkCode": "ABCD",
           "latitude": "39.1", "longitude": "-106.2", "url": "http://www.nps.gov/abcd/camp.htm",
           "contacts": {"phoneNumbers": [{"phoneNumber": "1-970-555-0100", "type": "Voice", "extension": ""}]},
           "operatingHours": [], "amenities": {}, "fees": [], "reservationUrl": ""}
    row.update(extra)
    return row


class NpsTest(unittest.TestCase):
    def test_coordinates(self):
        self.assertIsNone(point({"latitude": "", "longitude": ""}))
        self.assertIsNone(point({"latitude": "0", "longitude": "0"}))
        self.assertEqual((38.9, -77.0), point({"latitude": "38.9", "longitude": "77.0"}))
        self.assertEqual((13.4, 144.7), point({"latitude": "13.4", "longitude": "144.7"}))

    def test_names(self):
        self.assertTrue(similar("Ponderosa Campground", "Ponderosa Campground (CO)"))
        self.assertTrue(similar("Moraine Park Campground", "Rocky Mountain National Park Moraine Park Campground",
                                "Rocky Mountain National Park"))
        self.assertFalse(similar("Cottonwood Cove Campground", "Cottonwood Cove RV Park"))
        self.assertFalse(similar("Bridalveil Creek Horse Camp", "Bridalveil Creek Campground"))
        self.assertFalse(similar("Group Campsite", "Indian Well Campground"))

    def test_closures(self):
        blocks = [{"exceptions": [
            {"startDate": "2026-11-26", "endDate": "2026-11-26", "name": "Thanksgiving", "exceptionHours": {}},
            {"startDate": "2026-12-25", "endDate": "2026-12-25", "name": "Christmas", "exceptionHours": {"friday": "Closed"}},
            {"startDate": "2026-12-24", "endDate": "2026-12-24", "name": "Eve", "exceptionHours": {"thursday": "9:00AM - 1:00PM"}},
        ]}]
        self.assertEqual("2026-12-24\t2026-12-24\tEve\t9:00AM - 1:00PM\n2026-12-25\t2026-12-25\tChristmas\tClosed",
                         closures(blocks, "2026-12-20"))

    def test_build(self):
        hours = [{"name": "Summer", "description": "Open May to October.", "exceptions": [],
                  "standardHours": {d: "9:00AM - 5:00PM" for d in
                                    ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")}}]
        centers = [place(name="Main Visitor Center", operatingHours=hours)]
        camps = [
            place(id="6DB1E2A3-0000-4000-8000-000000000002", operatingHours=hours,
                  numberOfSitesFirstComeFirstServe="12", numberOfSitesReservable="",
                  amenities={"potableWater": ["Water", " but not potable"], "showers": [], "cellPhoneReception": ""},
                  fees=[{"cost": "20", "title": "Camping Fee"}, {"cost": "free?", "title": "Bad"}]),
            place(id="6DB1E2A3-0000-4000-8000-000000000003", name="Lakeside", latitude="", longitude=""),
            place(id="6DB1E2A3-0000-4000-8000-000000000004", name="Booked Camp", latitude="40", longitude="-105",
                  reservationUrl="https://www.recreation.gov/camping/campgrounds/77"),
        ]
        parks = [{"parkCode": "abcd", "fullName": "Abcd National Park"}]
        ridb = {77: ("Somewhere Else", (41.0, -100.0)), 88: ("Pines Campground (CO)", (39.1005, -106.2))}
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / "nps.gz"
            counts = build(centers, camps, parks, ridb, target, "2026-12-20")
            self.assertEqual({"v": 1, "c": 2, "matched": 2, "skipped": 1}, counts)
            db = sqlite3.connect(":memory:")
            db.deserialize(gzip.decompress(target.read_bytes()))
            self.assertEqual(("2026-12-20",), db.execute("SELECT value FROM meta WHERE key='collected'").fetchone())
            v = db.execute("SELECT park_name, url, phone, hours FROM places WHERE id LIKE 'v%'").fetchone()
            self.assertEqual(("Abcd National Park", "https://www.nps.gov/abcd/camp.htm", "(970) 555-0100"), v[:3])
            self.assertTrue(v[3].startswith("Summer\t9:00AM - 5:00PM"))
            c = db.execute("SELECT first_come, reservable, water, showers, cell, fees, season, ridb FROM places "
                           "WHERE id = 'c6db1e2a3-0000-4000-8000-000000000002'").fetchone()
            # Unknown stays unknown: blank, never "no".
            self.assertEqual(("12", "", "Water, but not potable", "", "", "$20.00\tCamping Fee", "Open May to October.", 88), c)
            self.assertEqual((77,), db.execute("SELECT ridb FROM places WHERE name = 'Booked Camp'").fetchone())
            db.close()

    def test_publish_checks(self):
        check({"v": 700, "c": 650}, {"v": 714, "c": 662})
        with self.assertRaises(ValueError):
            check({"v": 700, "c": 300}, None)
        with self.assertRaises(ValueError):
            check({"v": 600, "c": 650}, {"v": 714, "c": 662})


if __name__ == "__main__":
    unittest.main()
