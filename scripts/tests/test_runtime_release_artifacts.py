import json
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]


class RuntimeReleaseArtifactTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.catalog = json.loads(
            (ROOT / "app/src/main/assets/marketplace/catalog-v1.json").read_text()
        )
        cls.runtime_config = json.loads((ROOT / "runtime-build-config.json").read_text())
        cls.python_listing = next(
            module for module in cls.catalog["modules"]
            if module["id"] == "top.linkora.runtime.python"
        )
        cls.python_config = cls.runtime_config["runtimes"]["python"]
        cls.python_verifier = (
            ROOT / "scripts/verify-python-release-artifact.sh"
        ).read_text()

    def test_python_release_gate_matches_marketplace_and_build_identity(self):
        distribution = self.python_listing["distribution"]
        expected = {
            "expected_sha256": distribution["sha256"],
            "expected_size": str(distribution["sizeBytes"]),
            "expected_signer": distribution["signerSha256"],
        }
        for variable, value in expected.items():
            self.assertRegex(
                self.python_verifier,
                rf'(?m)^{variable}="?{re.escape(value)}"?$',
            )
        self.assertEqual(self.python_listing["packageName"], self.python_config["packageName"])
        self.assertEqual(self.python_listing["versionCode"], self.python_config["apkVersionCode"])
        self.assertEqual(self.python_listing["version"].split("-")[0], self.python_config["version"])
        self.assertIn('"$repo_root/scripts/verify-python-runtime.sh" "$apk"', self.python_verifier)

    def test_signed_build_uses_isolated_python_payload_after_other_runtime_tasks(self):
        script = (ROOT / "scripts/build-signed-release.sh").read_text()
        existing_release_tasks = script.index(":runtime-connector:assembleRelease")
        python_build = script.index('"$repo_root/scripts/build-python-runtime.sh"')
        python_package = script.index(":runtime-python:assembleRelease")
        self.assertLess(existing_release_tasks, python_build)
        self.assertLess(python_build, python_package)
        self.assertIn('mktemp -d "${TMPDIR:-/tmp}/linkora-python-release-payload.', script)
        self.assertIn('"-PlinkoraRuntimePayloadRoot=$LINKORA_RUNTIME_PAYLOAD_ROOT"', script)

    def test_release_verifier_uses_python_specific_binder_gate(self):
        script = (ROOT / "scripts/verify-release-artifacts.sh").read_text()
        self.assertIn('verify_apk sqlite', script)
        self.assertIn('"$repo_root/scripts/verify-python-release-artifact.sh"', script)


if __name__ == "__main__":
    unittest.main()
