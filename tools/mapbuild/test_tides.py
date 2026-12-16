"""Tests for tides.py and tidepredict.py (Session D01): python -m unittest tools/mapbuild/test_tides.py"""
import datetime as dt
import json
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import tidepredict  # noqa: E402
import tides  # noqa: E402

FIXTURES = json.loads((HERE / "testdata" / "tides-noaa.json").read_text())


def gmt(s):
    return dt.datetime.strptime(s, "%Y-%m-%d %H:%M").replace(tzinfo=dt.timezone.utc)


class PredictTest(unittest.TestCase):
    def worst(self, station):
        f = FIXTURES[station]
        noaa = [(gmt(t), v, k == "H") for t, v, k in f["noaa"]]
        start = noaa[0][0] - dt.timedelta(hours=6)
        hours = (noaa[-1][0] - start).total_seconds() / 3600 + 6
        ours = tides.Check.extremes_feet(tidepredict.Curve(f["z0"], f["c"], start), hours)
        return tides.Check.compare(noaa, ours)

    def test_matches_noaa(self):
        for station in ("9442396", "9418024"):
            minutes, feet = self.worst(station)
            self.assertLessEqual(minutes, 5, station)
            self.assertLessEqual(feet, 0.08, station)

    def test_anchorage_is_caught(self):
        # NOAA predicts Anchorage with constituents its API doesn't list: the check must leave it out.
        minutes, feet = self.worst("9455920")
        self.assertFalse(tides.Check.good(minutes, feet))
        self.assertTrue(tides.Check.good(*self.worst("9442396")))


class BuildTest(unittest.TestCase):
    def raw(self, **over):
        hc = {"HarmonicConstituents": [
            {"name": "M2", "amplitude": 0.6, "phase_GMT": 200.9}, {"name": "K1", "amplitude": 0.365, "phase_GMT": 225.6}]}
        d = {"datums": [{"name": "MSL", "value": 8.054}, {"name": "MLLW", "value": 7.047}]}
        r = {"id": "9418024", "name": "Shelter Cove", "state": "CA", "lat": 40.025, "lng": -124.058,
             "timezonecorr": -8, "observedst": True, "harmonicConstituents": hc, "datums": d}
        r.update(over)
        return r

    def test_reference(self):
        s = tides.reference(self.raw())
        self.assertEqual("America/Los_Angeles", s["zone"])
        self.assertEqual(1.007, s["z0"])
        self.assertEqual(600, s["a"][tides.CONSTITUENTS.index("M2")])
        self.assertEqual(2256, s["p"][tides.CONSTITUENTS.index("K1")])
        self.assertEqual(len(tides.CONSTITUENTS), len(s["a"]))
        # No datums, no station: heights couldn't be given above MLLW.
        self.assertIsNone(tides.reference(self.raw(datums={"datums": []})))
        self.assertIsNone(tides.reference(self.raw(timezonecorr=3)))

    def test_subordinate(self):
        ref = tides.reference(self.raw())
        raw = {"id": "1", "name": "Somewhere", "state": "CA", "lat": 40.1, "lng": -124.1, "timezonecorr": -8,
               "tidepredoffsets": {"refStationId": "9418024", "heightAdjustedType": "R", "timeOffsetHighTide": 5,
                                   "timeOffsetLowTide": -3, "heightOffsetHighTide": 0.9, "heightOffsetLowTide": 0.95}}
        s = tides.subordinate(raw, {"9418024": ref})
        self.assertEqual(("9418024", 5, -3, "R", "America/Los_Angeles"), (s["ref"], s["th"], s["tl"], s["adj"], s["zone"]))
        self.assertIsNone(tides.subordinate(raw, {}))

    def test_build_gzips_and_describes(self):
        manifest, data = tides.build([tides.reference(self.raw())], [], dt.date(2026, 12, 15))
        import gzip
        body = json.loads(gzip.decompress(data))
        self.assertEqual("ridgeline-tides", body["format"])
        self.assertEqual("tides/v1/tides-2026-12-15.json.gz", manifest["path"])
        self.assertEqual(len(data), manifest["bytes"])

    def test_a_short_file_is_not_published(self):
        live = {"stations": 1251, "subordinate": 2236}
        self.assertIsNone(tides.short({"stations": 1240, "subordinate": 2230}, live))
        self.assertIn("1188", tides.short({"stations": 600, "subordinate": 2236}, live))
        self.assertIsNotNone(tides.short({"stations": 1251, "subordinate": 1000}, live))
        self.assertIsNotNone(tides.short({"stations": 900, "subordinate": 2236}, None))
        self.assertIsNone(tides.short({"stations": 1251, "subordinate": 2236}, None))


if __name__ == "__main__":
    unittest.main()
