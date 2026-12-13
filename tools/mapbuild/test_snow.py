"""Tests for snow.py: python -m unittest tools/mapbuild/test_snow.py"""
import datetime
import gzip
import io
import struct
import sys
import tarfile
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import snow  # noqa: E402

DAY = datetime.date(2026, 12, 13)


def archive(mm: np.ndarray) -> bytes:
    """A SNODAS-like daily archive holding [mm] as the snow depth grid, plus another product."""
    rows, cols = mm.shape
    head = (f"Data bytes per pixel: 2\nNo data value: -9999.0\nNumber of columns: {cols}\nNumber of rows: {rows}\n"
            f"X-axis resolution: 0.5\nMinimum x-axis coordinate: -110.0\nMaximum y-axis coordinate: 45.0\n")
    files = {
        "us_ssmv11036tS__T0001TTNATS2026121305HP001.txt.gz": gzip.compress(head.encode()),
        "us_ssmv11036tS__T0001TTNATS2026121305HP001.dat.gz": gzip.compress(mm.astype(">i2").tobytes()),
        "us_ssmv11034tS__T0001TTNATS2026121305HP001.dat.gz": gzip.compress(b"swe, not depth"),
    }
    out = io.BytesIO()
    with tarfile.open(fileobj=out, mode="w") as tar:
        for name, data in files.items():
            info = tarfile.TarInfo(name)
            info.size = len(data)
            tar.addfile(info, io.BytesIO(data))
    return out.getvalue()


class SnowTest(unittest.TestCase):
    def test_round_trip_through_the_file(self):
        rows, cols = 250, 370  # three by four blocks, the last of each partial
        mm = np.zeros((rows, cols), dtype=np.int32)
        mm[:, 250:] = -9999  # the east side: no data (the last block column is all no data)
        mm[10, 20] = 254  # 10 in
        mm[11, 20] = 12  # under half an inch: 0
        mm[130, 130] = 13  # half an inch rounds up: 1
        mm[200, 5] = 32000  # deeper than a byte: 254
        manifest, data = snow.build(DAY, archive(mm))
        day, grid, (west, north, cell) = snow.decode(data)
        self.assertEqual(DAY, day)
        self.assertEqual((-110.0, 45.0, 0.5), (west, north, cell))
        self.assertEqual((rows, cols), grid.shape)
        self.assertEqual(10, grid[10, 20])
        self.assertEqual(0, grid[11, 20])
        self.assertEqual(1, grid[130, 130])
        self.assertEqual(254, grid[200, 5])
        self.assertEqual(snow.NO_DATA, grid[0, 300])
        self.assertEqual(0, grid[0, 0])
        self.assertEqual("snow/v1/us-20261213.bin", manifest["path"])
        self.assertEqual(len(data), manifest["bytes"])

    def test_empty_and_snowless_blocks_take_no_room(self):
        mm = np.zeros((240, 360), dtype=np.int32)
        mm[:, 240:] = -9999
        _, data = snow.build(DAY, archive(mm))
        index = [struct.unpack_from(">ii", data, 48 + k * 8) for k in range(6)]
        self.assertEqual([(0, 0), (0, 0), (0, -1)] * 2, index)
        self.assertEqual(48 + 6 * 8, len(data))

    def test_archive_without_snow_depth_is_refused(self):
        out = io.BytesIO()
        with tarfile.open(fileobj=out, mode="w"):
            pass
        with self.assertRaises(SystemExit):
            snow.snow_depth(out.getvalue())

    def test_archive_url(self):
        self.assertEqual("https://noaadata.apps.nsidc.org/NOAA/G02158/masked/2026/12_Dec/SNODAS_20261213.tar", snow.archive_url(DAY))


if __name__ == "__main__":
    unittest.main()
