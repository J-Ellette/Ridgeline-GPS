"""SP3: selected All the Places chains, cache fallback and D04 matching."""
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import alltheplaces as A


def feature(ref="1", lon=-105, lat=39, **props):
    return {"type": "Feature", "id": ref, "geometry": {"type": "Point", "coordinates": [lon, lat]},
            "properties": {"@place_id": ref, "addr:country": "US", **props}}


def place(pid, cat, name, lon=-105, lat=39, **tags):
    return {"id": pid, "category": cat, "name": name, "lon": lon, "lat": lat, "tags": tags}


class AllThePlacesTest(unittest.TestCase):
    def test_normalizes_usps_and_filters_pharmacies(self):
        p = A.normalize("usps", feature(branch="LEADVILLE", amenity="post_office", opening_hours="Mo-Fr 09:00-16:00"), "2026-12-20")
        self.assertEqual("Leadville Post Office", p["name"])
        self.assertEqual("2026-12-20", p["tags"]["hours_collected"])
        self.assertIsNone(A.normalize("safeway", feature(name="Safeway Pharmacy", amenity="pharmacy"), "2026-12-20"))

    def test_amenities_are_explicit(self):
        p = A.normalize("loves_us", feature(name="Love's", highway="services", shower="yes", laundry="no"), "2026-12-20")
        self.assertEqual("yes", p["tags"]["showers"])
        self.assertEqual("no", p["tags"]["laundry"])

    def test_osm_hours_win_and_missing_hours_are_enriched(self):
        osm = place("n1", "GROCERY", "Safeway", opening_hours="Mo-Fr 08:00-18:00")
        atp = place("atp:1", "GROCERY", "Safeway", opening_hours="Mo-Fr 09:00-19:00", hours_source=A.SOURCE)
        merged, added, matched = A.merge([osm], [atp])
        self.assertEqual("Mo-Fr 08:00-18:00", merged[0]["tags"]["opening_hours"])
        self.assertEqual(1, len(matched))
        self.assertEqual([], added)
        osm = place("n1", "GROCERY", "Safeway")
        merged, _, _ = A.merge([osm], [atp])
        self.assertEqual("Mo-Fr 09:00-19:00", merged[0]["tags"]["opening_hours"])

    def test_missing_shop_added_once_and_overture_match_enriched(self):
        osm = place("n1", "GROCERY", "City Market", lon=-105.01)
        overture = place("o1", "CONVENIENCE_STORE", "Dollar General", lon=-105.02)
        atp = place("atp:1", "CONVENIENCE_STORE", "Dollar General", lon=-105.02, opening_hours="Mo-Su 08:00-22:00")
        merged, added, matched = A.merge([osm, overture], [atp, atp])
        self.assertEqual([], added)
        self.assertEqual(2, len(matched))
        self.assertEqual("Mo-Su 08:00-22:00", merged[1]["tags"]["opening_hours"])
        missing = place("atp:2", "CONVENIENCE_STORE", "Dollar General", lon=-105.1)
        self.assertEqual(1, len(A.merge([osm], [missing])[1]))

    def test_partial_current_chain_uses_previous_complete_run(self):
        current = {"run_id": "current", "start_time": "2026-12-12", "output_url": "https://example/current/output.zip"}
        prior = {"run_id": "prior", "start_time": "2026-12-05", "output_url": "https://example/prior/output.zip"}
        with tempfile.TemporaryDirectory() as tmp, patch.object(A, "WORK", Path(tmp)), \
                patch.object(A, "latest", return_value=current), patch.object(A, "older_runs", return_value=[prior]), \
                patch.object(A, "read_spider", side_effect=[([], ""), ([{"id": "1"}] * 10, "2026-12-05")]):
            data = A.refresh({"walmart_us": ("GROCERY", 5)})
        self.assertEqual("prior", data["walmart_us"]["run"])
        self.assertEqual(10, len(data["walmart_us"]["places"]))

    def test_missing_chain_keeps_cached_copy(self):
        current = {"run_id": "current", "start_time": "2026-12-12"}
        old = {"run": "old", "collected": "2026-12-01", "places": [{"id": "1"}] * 10}
        with tempfile.TemporaryDirectory() as tmp, patch.object(A, "WORK", Path(tmp)), \
                patch.object(A, "latest", return_value=current), patch.object(A, "cached", return_value=old), \
                patch.object(A, "read_spider", side_effect=OSError("down")):
            self.assertEqual({**old, "checked_run": "current"}, A.refresh({"walmart_us": ("GROCERY", 5)})["walmart_us"])


if __name__ == "__main__":
    unittest.main()
