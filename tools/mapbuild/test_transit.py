"""Offline regression checks for Session D07. Run python tools/mapbuild/test_transit.py."""
import io
import math
import unittest
import zipfile

from transit import Transit, stops


class TransitTest(unittest.TestCase):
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
