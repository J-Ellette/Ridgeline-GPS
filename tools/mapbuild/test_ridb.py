"""Offline tests for the Recreation.gov exporter."""
import gzip
import sqlite3
import tempfile
import unittest
import zipfile
from pathlib import Path

from ridb import build, point, text


class RidbTest(unittest.TestCase):
    def test_plain_text(self):
        self.assertEqual("$8 & $10", text("<p>$8 &amp; $10</p><script>ignore</script>"))

    def test_bad_coordinates(self):
        for lat, lon in [("", ""), ("0", "0"), ("-48", "-120"), ("40", "110")]:
            self.assertIsNone(point({"Latitude": lat, "Longitude": lon}))

    def test_export(self):
        with tempfile.TemporaryDirectory() as tmp:
            source, output = Path(tmp) / "data.zip", Path(tmp) / "catalog.gz"
            with zipfile.ZipFile(source, "w") as z:
                def table(name, header, *rows):
                    z.writestr(name + "_API_v1.csv", "\n".join([header, *rows]))
                table("Organizations", "OrgID,OrgName", "77,USDA Forest Service")
                table("OrgEntities", "EntityID,EntityType,OrgID", "1,Campground,77")
                table("Facilities", "FacilityID,FacilityName,FacilityTypeDescription,Enabled,FacilityLatitude,"
                      "FacilityLongitude,FacilityUseFeeDescription,StayLimit,ParentOrgID,Reservable,FacilityDescription",
                      "1,Pines,Campground,true,39,-106,<b>$8</b>,7 days,,true,",
                      "2,Park,Permit,true,0,0,,,77,true,Rules",
                      "3,Closed,Campground,false,40,-105,,,,false,")
                table("Campsites", "CampsiteID,FacilityID,CampsiteType,CampsiteName,Loop,CampsiteLatitude,CampsiteLongitude",
                      "4,1,Tent,001,A,39,-106", "5,1,MANAGEMENT,002,A,39,-106", "6,1,RV,003,B,0,0")
                table("CampsiteAttributes", "EntityID,AttributeName,AttributeValue", "4,Max Num of People,6")
                table("PermitEntranceZones", "PermitEntranceID,Zone", "7,Lake")
                table("PermitEntranceAttributes", "EntityID,AttributeName,AttributeValue", "7,Important Information,No boats")
                table("PermitEntrances", "FacilityID,PermitEntranceID,PermitEntranceName,PermitEntranceType,"
                      "PermitEntranceDescription,Latitude,Longitude",
                      "2,7,Creek,Trailhead,Hike,40,-105", "2,8,End,Entry Point,EXIT ONLY,40,-105")
            build(source, output)
            db = sqlite3.connect(":memory:")
            db.deserialize(gzip.decompress(output.read_bytes()))
            self.assertEqual([("c1",), ("p7",), ("s4",)], db.execute("SELECT id FROM places ORDER BY id").fetchall())
            self.assertEqual(("Lake", "Hike No boats"), db.execute("SELECT zone,note FROM places WHERE id='p7'").fetchone())
            self.assertEqual(("6",), db.execute("SELECT people FROM places WHERE id='s4'").fetchone())
            self.assertEqual(("$8", "USDA Forest Service", "1 × Tent, 1 × RV"),
                             db.execute("SELECT fee,agency,summary FROM facilities WHERE id=1").fetchone())
            db.close()


if __name__ == "__main__":
    unittest.main()
