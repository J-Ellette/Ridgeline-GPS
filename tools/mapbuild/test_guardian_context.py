import json
import unittest
from datetime import date
from tools.mapbuild.guardian_context import declarations


class SnapshotTest(unittest.TestCase):
    def test_only_open_county_declarations(self):
        row = dict(fipsStateCode="08", fipsCountyCode="069", tribalRequest=False, disasterCloseoutDate=None,
                   incidentEndDate=None, declarationDate="2026-12-10T00:00:00Z", femaDeclarationString="DR-TEST",
                   declarationTitle="EXERCISE")
        data = [row, row, dict(row,fipsCountyCode="000"), dict(row,fipsCountyCode="061",tribalRequest=True),
                dict(row,fipsCountyCode="062",incidentEndDate="2026-12-11"),
                dict(row,fipsCountyCode="063",disasterCloseoutDate="2026-12-11")]
        snapshot = declarations(date(2026,12,18), lambda url: json.dumps({"DisasterDeclarationsSummaries":data}))
        self.assertEqual(snapshot["counties"],{"08069":{"DR-TEST":["2026-12-10","EXERCISE"]}})

    def test_bad_response_does_not_publish_an_empty_map(self):
        with self.assertRaises(KeyError):
            declarations(date.today(), lambda url: "{}")
