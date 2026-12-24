"""TS01 register checks: python -m unittest discover -s tools -p 'test_attribution.py'."""
import json
import tempfile
import unittest
from pathlib import Path

import attribution


class AttributionTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        (self.root / "licenses").mkdir()
        (self.root / "licenses/MIT.txt").write_text("MIT terms", encoding="utf-8")
        self.register = {
            "schema": 1,
            "licenses": {"MIT": {"name": "MIT", "url": "https://example.test/mit", "text": "licenses/MIT.txt"}},
            "components": [{
                "id": "sample", "name": "Sample", "type": "vendored", "author": "Author",
                "copyright": "Copyright (c) 2026 Author", "sourceUrl": "https://example.test",
                "version": "v1", "upstreamPaths": ["src"], "localPaths": [], "builds": ["app"],
                "licenses": ["MIT"], "notices": [{"path": "notices/sample.txt", "required": True, "contains": ["Copyright (c) 2026 Author"]}],
                "changes": "None", "addedAt": "2026-12-24", "reviewedAt": "2026-12-24",
                "redistribution": "Keep notice", "reviewStatus": "verified", "creditAt": ["Profile notices"],
                "shipped": True,
            }],
        }

    def tearDown(self):
        self.temp.cleanup()

    def notice(self):
        path = self.root / "notices/sample.txt"
        path.parent.mkdir(exist_ok=True)
        path.write_text("Copyright (c) 2026 Author\nMIT terms", encoding="utf-8")

    def test_missing_notice_names_component(self):
        errors, _ = attribution.validate(self.register, self.root)
        self.assertTrue(any("sample: missing notice notices/sample.txt" in e for e in errors))

    def test_notice_marker_must_match(self):
        self.notice()
        (self.root / "notices/sample.txt").write_text("wrong notice", encoding="utf-8")
        errors, _ = attribution.validate(self.register, self.root)
        self.assertTrue(any("sample: notice notices/sample.txt lacks" in e for e in errors))

    def test_unregistered_dependency_is_an_error(self):
        self.notice()
        snapshot = {"builds": {"app": [{"group": "example", "name": "new", "version": "1"}]}}
        errors, _ = attribution.validate(self.register, self.root, snapshot)
        self.assertIn("maven:example:new: resolved in app but missing from register", errors)

    def test_each_build_version_is_checked(self):
        self.notice()
        entry = {"group": "example", "name": "dep", "version": "1", "pom": {"licenses": [{"name": "MIT"}]}}
        snapshot = {"builds": {"app": [entry], "wear": [{**entry, "version": "2"}]}}
        self.register = attribution.inventory(self.register, snapshot, self.root)
        errors, _ = attribution.validate(self.register, self.root, snapshot)
        self.assertEqual([], errors)
        snapshot["builds"]["wear"][0]["version"] = "3"
        errors, _ = attribution.validate(self.register, self.root, snapshot)
        self.assertIn("maven:example:dep: wear resolves 3, register has 2", errors)

    def test_offline_asset_keeps_license_and_notice_separately(self):
        self.notice()
        asset = self.root / "assets/notices.json"
        attribution.write_json(asset, attribution.asset(self.register, self.root))
        attribution.notice_assets(self.register, self.root, asset)
        data = json.loads(asset.read_text(encoding="utf-8"))
        self.assertEqual("MIT terms", data["licenses"]["MIT"]["text"])
        notice = data["components"][0]["notices"][0]
        self.assertEqual("Copyright (c) 2026 Author\nMIT terms", (asset.parent / notice["asset"]).read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
