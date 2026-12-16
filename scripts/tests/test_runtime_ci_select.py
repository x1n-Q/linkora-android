import sys
import subprocess
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

from runtime_ci_select import affected_runtimes, scheduled_monitor_runtimes
from runtime_build_config import load_config


class RuntimeCiSelectTest(unittest.TestCase):
    def test_runtime_specific_source_and_patch_changes_select_only_that_pack(self):
        selected = affected_runtimes([
            "runtime-php/src/main/AndroidManifest.xml",
            "scripts/patches/php-8.4.27-android.patch",
            "docs/php-runtime-build.md",
        ], "origin/main", load_config())
        self.assertEqual(selected, ["php"])

    def test_sqlite_specific_build_verify_test_and_module_changes_select_only_sqlite(self):
        selected = affected_runtimes([
            "runtime-sqlite/build.gradle.kts",
            "scripts/build-sqlite-runtime.sh",
            "scripts/verify-sqlite-runtime.sh",
            "scripts/test-sqlite-runtime.sh",
        ], "origin/main", load_config())
        self.assertEqual(selected, ["sqlite"])

    def test_scheduled_monitor_selects_only_validated_scheduled_runtimes(self):
        import copy

        config = load_config()
        expected_released = ["bun", "nginx", "node", "openjdk", "php", "postgresql", "python", "sqlite", "valkey"]
        for runtime_id in expected_released:
            self.assertTrue(config["runtimes"][runtime_id]["releasePolicy"]["scheduled"], runtime_id)
        self.assertFalse(config["runtimes"]["go"]["releasePolicy"]["scheduled"])

        selected = scheduled_monitor_runtimes(config)
        expected_live = sorted(
            runtime_id
            for runtime_id, runtime in config["runtimes"].items()
            if runtime["releasePolicy"].get("scheduled")
            and runtime["releasePolicy"].get("validationStatus") == "validated"
        )
        self.assertEqual(selected, expected_live)
        self.assertNotIn("go", selected)
        for runtime_id in selected:
            policy = config["runtimes"][runtime_id]["releasePolicy"]
            self.assertTrue(policy["scheduled"])
            self.assertEqual("validated", policy["validationStatus"])

        all_validated = copy.deepcopy(config)
        for runtime_id in expected_released:
            all_validated["runtimes"][runtime_id]["releasePolicy"]["validationStatus"] = "validated"
        self.assertEqual(scheduled_monitor_runtimes(all_validated), expected_released)

        all_validated["runtimes"]["sqlite"]["releasePolicy"]["validationStatus"] = "unvalidated"
        self.assertNotIn("sqlite", scheduled_monitor_runtimes(all_validated))

    def test_shared_candidate_pipeline_selects_all_automated_runtimes(self):
        config = load_config()
        selected = affected_runtimes(["scripts/runtime_build_common.sh"], "origin/main", config)
        self.assertEqual(selected, sorted(config["runtimes"]))

    def test_initial_runtime_config_selects_all_defined_runtimes(self):
        config = load_config()
        missing_base_file = subprocess.CompletedProcess(
            args=[], returncode=0, stdout="", stderr=""
        )
        with patch("runtime_ci_select.subprocess.run", return_value=missing_base_file):
            selected = affected_runtimes(["runtime-build-config.json"], "origin/main", config)
        self.assertEqual(selected, sorted(config["runtimes"]))

    def test_python_build_and_package_changes_select_only_python(self):
        selected = affected_runtimes([
            "scripts/python_runtime_build.py",
            "scripts/verify-python-runtime.sh",
            "runtime-python/build.gradle.kts",
        ], "origin/main", load_config())
        self.assertEqual(selected, ["python"])

    def test_bun_modular_changes_select_bun(self):
        selected = affected_runtimes([
            "runtime-bun-modular/src/main/assets/linkora-runtime.json",
        ], "origin/main", load_config())
        self.assertEqual(selected, ["bun"])

    def test_android_device_adapter_changes_select_all_runtime_models(self):
        config = load_config()
        selected = affected_runtimes([
            "app/src/androidTest/java/top/linkora/mobile/runtime/CodeFreeRuntimePackDeviceTest.kt",
            "scripts/runtime-device-test-config.json",
        ], "origin/main", config)
        self.assertEqual(selected, sorted(config["runtimes"]))

    def test_unrelated_ui_change_selects_no_runtime(self):
        selected = affected_runtimes(["app/src/main/java/top/linkora/mobile/MainActivity.kt"], "origin/main", load_config())
        self.assertEqual(selected, [])

    def test_postgresql_is_supported_in_candidate_workflow_and_selection(self):
        selected = affected_runtimes([
            "runtime-postgresql/build.gradle.kts",
            "scripts/build-postgresql-runtime.sh",
        ], "origin/main", load_config())
        self.assertEqual(selected, ["postgresql"])
        workflow = (ROOT / ".github/workflows/runtime-candidate.yml").read_text(encoding="utf-8")
        self.assertIn('"runtime-postgresql/**"', workflow)
        self.assertIn("          - postgresql", workflow)


if __name__ == "__main__":
    unittest.main()
