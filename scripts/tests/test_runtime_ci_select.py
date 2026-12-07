import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

from runtime_ci_select import affected_runtimes
from runtime_build_config import load_config


class RuntimeCiSelectTest(unittest.TestCase):
    def test_runtime_specific_source_and_patch_changes_select_only_that_pack(self):
        selected = affected_runtimes([
            "runtime-php/src/main/AndroidManifest.xml",
            "scripts/patches/php-8.4.27-android.patch",
            "docs/php-runtime-build.md",
        ], "origin/main", load_config())
        self.assertEqual(selected, ["php"])

    def test_shared_candidate_pipeline_selects_all_automated_runtimes(self):
        config = load_config()
        selected = affected_runtimes(["scripts/runtime_build_common.sh"], "origin/main", config)
        self.assertEqual(selected, sorted(config["runtimes"]))

    def test_python_build_and_package_changes_select_only_python(self):
        selected = affected_runtimes([
            "scripts/python_runtime_build.py",
            "scripts/verify-python-runtime.sh",
            "runtime-python/build.gradle.kts",
        ], "origin/main", load_config())
        self.assertEqual(selected, ["python"])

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


if __name__ == "__main__":
    unittest.main()
