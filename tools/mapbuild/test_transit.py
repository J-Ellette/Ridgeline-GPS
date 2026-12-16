"""Offline regression checks for Session D07. Run python tools/mapbuild/test_transit.py."""
import gzip
import io
import json
import math
import unittest
import zipfile

from transit import Transit, stops, current_points, services_until, restore
from transit_feeds import check_url, discover, PublicRedirect
from unittest.mock import patch
from urllib.request import Request


class TransitTest(unittest.TestCase):
    def test_directory_groups_shared_feeds_and_reports_missing(self):
        data = (b"State,Mode,NTD ID,Agency Name,Weblink\n"
                b"DC,MB,001,A,https://example.org/a.zip\n"
                b"VA,CR,002,B,https://example.org/a.zip\n"
                b"VA,CR,002,B,https://example.org/a.zip\n"
                b"VA,FB,003,C,https://example.org/ferry.zip\n"
                b"MD,LR,004,D,http://example.org/plain.zip\n"
                b"PR,MB,005,E,https://example.org/e.zip\n")
        links, missing = discover(data, ["VA", "DC", "MD"])
        self.assertEqual({"https://example.org/a.zip": {("DC", "001", "A"), ("VA", "002", "B")}}, links)
        self.assertEqual({("MD", "004", "D")}, missing)

    def test_only_public_https(self):
        for url in ["http://example.org/a.zip", "https://127.0.0.1/a.zip"]:
            with self.assertRaises(ValueError):
                check_url(url)

    def test_redirect_never_downgrades_to_http(self):
        with patch("transit_feeds.check_url") as check:
            req = Request("https://example.org/a")
            redirected = PublicRedirect().redirect_request(req, None, 301, "", {}, "http://example.org/b")
            self.assertEqual("https://example.org/b", redirected.full_url)
            check.assert_called_once_with(redirected.full_url)

    def test_snapshot_serves_neighboring_state_and_counts_the_feed(self):
        snapshot = io.BytesIO()
        with zipfile.ZipFile(snapshot, "w") as z:
            z.writestr("feeds.json", json.dumps([{"id": "a", "agencies": [["VA", "001", "A"]]}]))
            z.writestr("a.json.gz", gzip.compress(json.dumps(
                ["20261201", [[39.0, -77.0, {"Train A": "20270131"}]]]).encode()))
        index = restore(snapshot, "20261216")
        self.assertEqual("Train A", index.nearest(39.001, -77.0)["routes"])
        self.assertEqual(1, index.feeds[0]["matches"])
        self.assertEqual("cached", index.feeds[0]["status"])

    def test_cached_routes_expire_individually(self):
        data = gzip.compress(json.dumps(["20261201", [[40, -105, {
            "Bus 1": "20261215", "Train A": "20270131"}]]]).encode())
        self.assertEqual([(40, -105, {"Train A"})], list(current_points(data, "20261216")))
        with self.assertRaises(ValueError):
            list(current_points(data, "20270116"))

    def test_last_service_excludes_cancellations_and_includes_upcoming(self):
        with zipfile.ZipFile(io.BytesIO(), "w") as z:
            z.writestr("folder/calendar.csv", "service_id, start_date, end_date, wednesday\n"
                       "a, 20261216, 20261216, 1\nb, 20261216, 20261216, 0\nc, 20270101, 20270103, 1")
            z.writestr("folder/calendar_dates.csv", "service_id,date,exception_type\n"
                       "a,20261216,2\nd,12/25/2026,1")
            self.assertEqual({"c": "20270103", "d": "20261225"}, dict(services_until(z, "20261216")))

    def test_exact_radius_before_rounding_across_cell_edges(self):
        index = Transit()
        index.add([(47.0, -122.0, {"Bus 204"})])
        for meters in (799.9, 800.1):
            match = index.nearest(47 - math.degrees(meters / 6371000), -122)
            self.assertEqual(meters < 800, bool(match))

    def test_westward_across_two_columns(self):
        index = Transit()
        index.add([(48, -122.0101, {"Train A"}), (48, -122.0101, {"Bus 1"})])
        self.assertEqual("Bus 1, Train A", index.nearest(48, -121.9999)["routes"])

    def test_nearest_stop_does_not_borrow_routes(self):
        index = Transit()
        index.add([(40, -105, {"Bus 1"}), (40.001, -105, {"Train B"})])
        self.assertEqual({"meters": 0, "routes": "Train B"}, index.nearest(40.001, -105))
        self.assertIsNone(index.nearest(39, -105))

    def test_service_trip_stop_join(self):
        with zipfile.ZipFile(io.BytesIO(), "w") as z:
            z.writestr("calendar.txt", "service_id,end_date\na,20270101\nb,20250101")
            z.writestr("calendar_dates.txt", "service_id,date,exception_type\nc,20261231,1")
            z.writestr("routes.txt", "route_id,route_type,route_short_name,route_long_name\n"
                       "1,3,204,\n2,2,,North Line\n3,4,Ferry,")
            z.writestr("trips.txt", "trip_id,route_id,service_id\np,1,a\nq,2,c\nr,1,b\ns,3,a")
            z.writestr("stop_times.txt", "trip_id,stop_id,drop_off_type\np,X,0\np,X,0\nq,X,\n"
                       "p,Y,1\nr,Y,0\ns,Y,0\np,Z,0")
            z.writestr("stops.txt", "stop_id,stop_lat,stop_lon,location_type\nX,40,-105,0\n"
                       "Y,41,-105,0\nZ,42,-105,1")
            self.assertEqual([(40, -105, {"Bus 204", "Train North Line"})], list(stops(z, "20261216")))


if __name__ == "__main__":
    unittest.main()
