import unittest
import tempfile
import gzip
import json
import urllib.error
from pathlib import Path
from unittest.mock import patch

import coverage


def row(provider, tech, fid, speed=None, state="08", sub="Raw Coverage", name="mobile_broadband_raw"):
    return {"provider_name": provider, "provider_id": provider, "technology_code": tech,
            "speed_tier": speed, "state_fips": state, "subcategory": sub, "category": "Provider",
            "technology_type": "Mobile Broadband", "file_name": name, "file_id": fid}


class CoverageTest(unittest.TestCase):
    def test_carriers_and_technologies(self):
        self.assertEqual(coverage.carrier("AT&T Inc."), "att")
        self.assertEqual(coverage.carrier("T-Mobile USA, Inc."), "tmobile")
        self.assertEqual(coverage.carrier("Cellco Partnership"), "verizon")
        self.assertIsNone(coverage.carrier("A regional carrier"))
        self.assertEqual(coverage.technology("400", None), "4g")
        self.assertEqual(coverage.technology("500", "5G-NR"), "5g")
        self.assertIsNone(coverage.technology("300", "3G"))

    def test_raw_outdoor_files_and_5g_speed(self):
        rows = [row("AT&T", "400", 1), row("AT&T", "500", 2, "35/3"), row("AT&T", "500", 3, "7/1"),
                row("AT&T", "500", 4, "7/1", sub="Hexagon Coverage"),
                row("AT&T", "400", 5, state="06"), row("AT&T", "400", 6, name="mobile_broadband_vehicle")]
        chosen = coverage.choose(rows, {"08"})
        self.assertEqual([r["file_id"] for r in chosen.values()], [1, 3])

    def test_different_provider_ids_are_kept(self):
        rows = [row("T-Mobile USA", "400", 1), row("T-Mobile Central", "400", 2)]
        self.assertEqual(len(coverage.choose(rows, {"08"})), 2)

    def test_extent_is_not_a_claim(self):
        shape = {"type": "Polygon", "coordinates": [[[0, 0], [1, 0], [1, 1], [0, 0]]]}
        self.assertEqual(coverage.feature(shape, "att", "extent", False, True)["properties"],
                         {"carrier": "att", "tech": "extent", "display": False, "extent": True})
        self.assertTrue(coverage.feature(shape, "att", "4g+5g", True)["properties"]["display"])

    def test_download_path_uses_geopackage_and_availability(self):
        with tempfile.TemporaryDirectory() as tmp:
            def fetched(_url, path, _headers):
                path.write_bytes(b"archive")
            with patch.object(coverage, "download", side_effect=fetched) as download, \
                    patch.object(coverage, "raw_archive", return_value=Path("raw.gpkg")), \
                    patch.object(coverage, "boundary", return_value={}), \
                    patch.object(coverage, "grid_extent", return_value=(0, 0, 1, 1)), \
                    patch.object(coverage, "rasterize", side_effect=ValueError("No outdoor raw polygon layer")):
                with self.assertRaisesRegex(ValueError, "No outdoor raw polygon layer"):
                    list(coverage.make_features({("08", "att", "4g", "1"): row("AT&T", "400", 123)}, {}, Path(tmp), Path("states.zip")))
                self.assertTrue(download.call_args.args[0].endswith("/availability/123/2"))
                self.assertEqual(list(Path(tmp).glob("08-*")), [])

    def test_grid_bounds_are_snapped_outward(self):
        shape = {"type": "Polygon", "coordinates": [[[0.0001, 0.0002], [0.0022, 0.0002], [0.0022, 0.0033], [0.0001, 0.0002]]]}
        self.assertEqual(coverage.grid_extent(shape), (0, 0, 0.003, 0.004))

    def test_rasterize_uses_native_gdal_and_grid(self):
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / "grid.tif"
            def run(cmd, check):
                self.assertTrue(check)
                self.assertEqual(cmd[0], "gdal_rasterize")
                self.assertIn("-init", cmd)
                self.assertIn("0.001", cmd)
                target.write_bytes(b"raster")
            with patch.object(coverage, "geometry_tables", return_value=["coverage"]), patch.object(coverage.subprocess, "run", side_effect=run):
                coverage.rasterize(Path("input.gpkg"), target, (0, 0, 1, 1))

    def test_raster_union_and_vectorization(self):
        import numpy as np
        import rasterio
        from rasterio.transform import from_origin
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            profile = {"driver": "GTiff", "height": 3, "width": 3, "count": 1, "dtype": "uint8",
                       "transform": from_origin(0, 3, 1, 1), "crs": "EPSG:4326"}
            first = root / "first.tif"
            second = root / "second.tif"
            a = np.array([[1, 1, 0], [1, 1, 0], [0, 0, 0]], dtype="uint8")
            b = np.array([[0, 0, 0], [0, 0, 0], [0, 0, 1]], dtype="uint8")
            for p, data in ((first, a), (second, b)):
                with rasterio.open(p, "w", **profile) as dst:
                    dst.write(data, 1)
            union = coverage.carrier_technologies({"4g": first, "5g": second}, root / "union.tif")
            with rasterio.open(union) as src:
                self.assertEqual(src.read(1).sum(), 4)
            self.assertEqual({value for _, value in coverage.polygons(union, values=True)}, {1})

    def test_schema_keeps_carrier_technology_and_extent(self):
        spec = coverage.schema(Path("coverage.geojson"))
        for key in ("carrier", "tech", "display", "extent"):
            self.assertIn(f"key: {key}", spec)

    def test_nationwide_batches_cover_50_states_and_dc_once(self):
        states = coverage.selected_states("all")
        self.assertEqual(51, len(states))
        self.assertIn("02", states)
        self.assertIn("11", states)
        self.assertIn("15", states)
        groups = coverage.batches(states, 5)
        self.assertEqual(11, len(groups))
        self.assertEqual(list(states), [s for group in groups for s in group.split(",")])
        self.assertEqual("nationwide", coverage.scope(states))
        self.assertEqual("colorado", coverage.scope(("08",)))
        self.assertEqual(0.003, coverage.resolution_for("02"))
        self.assertEqual(0.002, coverage.resolution_for("15"))
        self.assertEqual(0.001, coverage.resolution_for("08"))

    def test_batches_stream_features_and_reject_missing_states(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            chosen = {("08", "att", "4g", "1"): row("AT&T", "400", 1)}
            feature = coverage.feature({"type": "Point", "coordinates": [0, 0]}, "att", "4g", True)
            with patch.object(coverage, "state_features", return_value=iter([feature])):
                coverage.write_batch(("08",), chosen, {}, root, root / "states.zip", "0")
            data = root / "coverage-batch-0.jsonl.gz"
            with gzip.open(data, "rt") as f:
                self.assertEqual(feature, json.loads(f.readline()))
            self.assertEqual([feature], list(coverage.batch_features(root, ("08",))))
            with self.assertRaisesRegex(ValueError, "Missing states"):
                list(coverage.batch_features(root, ("08", "09")))

    def test_tiles_streams_a_generator(self):
        import build
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / "coverage.pmtiles"
            feature = coverage.feature({"type": "Point", "coordinates": [0, 0]}, "att", "4g", True)
            with patch.object(build, "ensure_planetiler", return_value=Path("planetiler.jar")), \
                    patch.object(coverage.subprocess, "run") as run:
                self.assertEqual(2, coverage.tiles(iter([feature, feature]), target, "1g"))
            geo = target.parent / "coverage" / "coverage.geojson"
            self.assertEqual([feature, feature], json.loads(geo.read_text())["features"])
            self.assertTrue(run.called)

    def test_missing_carrier_is_unknown_not_a_failed_state(self):
        chosen = {("02", "att", "4g", "1"): row("AT&T", "400", 1),
                  ("02", "verizon", "4g", "2"): row("Verizon", "400", 2)}
        self.assertEqual(["02/tmobile"], coverage.validate_files(("02",), chosen))
        with self.assertRaisesRegex(ValueError, "No carrier data"):
            coverage.validate_files(("01",), chosen)

    def test_raw_download_retries_shapefile_after_geopackage_rejection(self):
        row_data = row("AT&T", "400", 123)
        rejected = urllib.error.HTTPError("https://example.test", 403, "Forbidden", {}, None)
        with patch.object(coverage, "download", side_effect=[rejected, None]) as download:
            coverage.download_raw(row_data, {}, Path("file.zip"))
        self.assertEqual(2, download.call_count)
        self.assertTrue(download.call_args_list[1].args[0].endswith("/123/1"))

    def test_raw_download_tries_documented_fcc_host(self):
        row_data = row("AT&T", "400", 123)
        rejected = urllib.error.HTTPError("https://example.test", 403, "Forbidden", {}, None)
        with patch.object(coverage, "download", side_effect=[rejected, rejected, None]) as download:
            coverage.download_raw(row_data, {}, Path("file.zip"))
        self.assertTrue(download.call_args_list[2].args[0].startswith("https://bdc.fcc.gov/"))

    def test_unavailable_current_file_uses_prior_filing(self):
        current = row("Verizon", "500", 123, state="48")
        old = row("Verizon", "500", 100, state="48")
        rejected = urllib.error.HTTPError("https://example.test", 403, "Forbidden", {}, None)
        with patch.object(coverage, "download", side_effect=[rejected, rejected, rejected, rejected, None]) as download, \
                patch.object(coverage, "dates", return_value=["2025-12-31", "2026-06-30"]), \
                patch.object(coverage, "request", side_effect=[{"data": [current]}, {"data": [old]}]):
            self.assertEqual("2025-12-31", coverage.download_raw(current, {}, Path("file.zip"), "2026-06-30"))
        self.assertTrue(download.call_args.args[0].endswith("/100/2"))

    def test_unavailable_technology_keeps_other_carrier_technology(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            chosen = {("48", "verizon", "4g", "1"): row("Verizon", "400", 1, state="48"),
                      ("48", "verizon", "5g", "1"): row("Verizon", "500", 2, state="48")}
            def fetched(_url, path, _headers):
                path.write_bytes(b"archive")
            def raw(row_data, _headers, archive, _day):
                if row_data["technology_code"] == "500":
                    raise coverage.FccUnavailable("unavailable")
                archive.write_bytes(b"archive")
            with patch.object(coverage, "boundary", return_value={}), patch.object(coverage, "grid_extent", return_value=(0, 0, 1, 1)), \
                    patch.object(coverage, "download", side_effect=fetched), patch.object(coverage, "download_raw", side_effect=raw), \
                    patch.object(coverage, "raw_archive", return_value=Path("raw.gpkg")), patch.object(coverage, "rasterize"), \
                    patch.object(coverage, "carrier_technologies", return_value=Path("union.tif")), \
                    patch.object(coverage, "polygons", return_value=iter([])):
                missing = []
                list(coverage.state_features("48", chosen, {}, root, root / "states.zip", "2026-06-30", missing))
                self.assertEqual(["48/verizon/5g"], missing)


if __name__ == "__main__":
    unittest.main()
