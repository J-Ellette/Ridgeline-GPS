import json
import unittest
from unittest.mock import patch

import audit


class AuditTests(unittest.TestCase):
    def test_android_registry(self):
        rows = list(audit.registry())
        codes = json.loads((audit.HERE / "status-codes.json").read_text(encoding="utf8"))
        self.assertEqual(len(rows), len({r[0] for r in rows}))
        self.assertEqual(len(rows), len({r[2] for r in rows}))
        self.assertTrue({"california", "oregon", "harvey-ks", "missoula-mt", "yosemite-nps"} <= {r[0] for r in rows})
        for key, profile, url, _, box, _, columns, names in rows:
            self.assertIn(profile, codes)
            self.assertRegex(url, r"/FeatureServer/\d+$")
            self.assertTrue({names["status"], names["edited"]} <= set(columns.split(",")))
            self.assertLess(box[0], box[2])
            self.assertLess(box[1], box[3])

    def test_code_meaning_change_is_flagged(self):
        layer = {"geometryType": "esriGeometryPolygon", "fields": [
            {"name": "evactype", "type": "esriFieldTypeString",
             "domain": {"codedValues": [{"code": "Level 2", "name": "Order"}]}}
        ]}
        layer["fields"].extend({"name": key, "type": "esriFieldTypeDate"} for key in
                               ("dateissued", "startdate", "enddate", "EditDate"))
        with self.assertRaisesRegex(ValueError, "changed status"):
            audit.validate_layer(dict(status="evactype", edited="EditDate", issued="dateissued"), layer, "evactype", {"Level 2": "Warning"})

    def test_empty_is_distinct_from_failure(self):
        empty = {"type": "FeatureCollection", "features": []}
        self.assertEqual(0, audit.validate_response(empty, audit.STATE_FIELDS["oregon"], 1)["rows"])
        for bad in [{}, {**empty, "exceededTransferLimit": True},
                    {**empty, "properties": {"exceededTransferLimit": True}}]:
            with self.assertRaises(ValueError):
                audit.validate_response(bad, audit.STATE_FIELDS["oregon"], 1)
        with patch.object(audit, "fetch", side_effect=TimeoutError("offline")):
            self.assertIn("error", audit.audit(next(audit.registry()), {}, 1))

    def test_age_and_invalid_dates_are_separate(self):
        rows = [{"geometry": {"type": "Polygon"}, "properties": {"EDIT_DATE": stamp}}
                for stamp in [1, 2, None, 90000000]]
        result = audit.validate_response({"type": "FeatureCollection", "features": rows},
                                         audit.STATE_FIELDS["california"], 86400002)
        self.assertEqual({"rows": 4, "older_than_24h": 1, "invalid_times": 2}, result)


if __name__ == "__main__":
    unittest.main()
