"""Offline tests for D07A place rankings and catalog eligibility."""
import gzip
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import shapely

from transit import Transit
from transit_cities import audit, catalog


class CitiesTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)

    def write(self, state, header):
        with gzip.open(self.folder / (state + ".ndjson.gz"), "wt") as out:
            print(json.dumps({"count": 4, **header}), file=out)
            for i in range(4):
                print(json.dumps({"name": "Walk", "id": str(i), "start": [40, -100 + i],
                                  "transit": {"routes": "Bus 7", "meters": 801 if i == 0 else 800}}), file=out)

    def test_skip_unmatched_and_stop_after_two_or_one_in_dc(self):
        index = Transit()
        index.add([(40, -100 + i, {"Bus 7"}) for i in range(4)])
        ranked = []
        for state in ("KS", "DC"):
            self.write(state, {"transit": True})
            ranked.extend((state, i + 1, str(i), 100 - i, self, i) for i in range(4))
        with patch("transit_cities.places", return_value=ranked):
            rows = list(audit(self.folder, index, {}))
        self.assertEqual([("KS", 2), ("KS", 3), ("DC", 2)],
                         [(row[0], row[1]) for row in rows if row[8] == "yes"])

    def shape(self, i):
        return shapely.box(-100.1 + i, 39.9, -99.9 + i, 40.1)

    def test_new_catalog_ignores_old_debug_service(self):
        path = self.folder / "KS.ndjson.gz"
        preview = {"x/40.0/-100.0": {"routes": "Bus 2", "meters": 100}}
        for header, expected in [({}, preview["x/40.0/-100.0"]), ({"transit": True}, None)]:
            with gzip.open(path, "wt") as out:
                print(json.dumps({"count": 1, **header}), file=out)
                print(json.dumps({"id": "x", "name": "Walk", "start": [40, -100]}), file=out)
            self.assertEqual(expected, next(catalog(path, preview))[-1])


if __name__ == "__main__":
    unittest.main()
