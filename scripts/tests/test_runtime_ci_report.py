import sys
import tempfile
import unittest
from argparse import Namespace
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

from runtime_ci_report import classify_failure, parse_junit, parse_unittest_log, read_log, sanitize, write_report


class RuntimeCiReportTest(unittest.TestCase):
    def test_secret_like_values_are_redacted(self):
        text = "Authorization: Bearer secret-value ghp_abcdefghijklmnopqrstuvwxyz0123456789 password=hunter2 https://user:pass@example.test"
        redacted = sanitize(text)
        self.assertNotIn("secret-value", redacted)
        self.assertNotIn("ghp_abcdefghijklmnopqrstuvwxyz0123456789", redacted)
        self.assertNotIn("hunter2", redacted)
        self.assertNotIn("user:pass", redacted)

    def test_large_build_log_keeps_sanitized_failure_at_end(self):
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / "build.log"
            log.write_text("early output\n" + ("x" * (2 * 1024 * 1024)) +
                           "\nExecution failed for task ':runtime:assembleRelease'.\n", encoding="utf-8")
            result = read_log(log)
        self.assertIn("final 2 MiB", result)
        self.assertIn("Execution failed for task ':runtime:assembleRelease'.", result)
        self.assertNotIn("early output", result)

    def test_patch_failure_classification_includes_repair_guidance(self):
        category, next_step = classify_failure("Applying patch\nHunk #2 FAILED", ["native-build-start"], 1)
        self.assertEqual(category, "compatibility-patch")
        self.assertIn("upstream source", next_step)

    def test_native_failure_classification(self):
        category, _ = classify_failure("fatal error: header.h not found", ["native-build-start"], 1)
        self.assertEqual(category, "native-compilation")

    def test_stage_failures_are_classified(self):
        category, _ = classify_failure("Gradle task failed", ["native-build-start", "native-build-pass", "apk-packaging-start"], 1)
        self.assertEqual(category, "apk-packaging")

    def test_junit_failures_and_errors_are_collected(self):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory) / "TEST-runtime.xml"
            report.write_text(
                '<testsuite><testcase classname="RuntimeTest" name="keepsIdentity"><failure message="wrong package"/></testcase>'
                '<testcase classname="RuntimeTest" name="starts"><error>process died</error></testcase></testsuite>',
                encoding="utf-8",
            )
            failures = parse_junit(Path(directory))
        self.assertEqual([failure["type"] for failure in failures], ["failure", "error"])
        self.assertEqual(failures[0]["test"], "keepsIdentity")

    def test_python_unittest_failures_are_named(self):
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / "unittest.log"
            log.write_text(
                "FAIL: test_version_policy (tests.test_policy.ReleasePolicyTest)\n"
                "Traceback (most recent call last):\nAssertionError: wrong channel\n",
                encoding="utf-8",
            )
            failures = parse_unittest_log(log)
        self.assertEqual(failures[0]["suite"], "tests.test_policy.ReleasePolicyTest")
        self.assertEqual(failures[0]["test"], "test_version_policy")
        self.assertIn("wrong channel", failures[0]["message"])

    def test_integrated_report_separates_native_failure_and_failed_tests(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            log = root / "candidate.log"
            log.write_text(
                "Applying runtime compatibility patch: scripts/patches/php-test.patch\nHunk #1 FAILED\n",
                encoding="utf-8",
            )
            stages = root / "stages.txt"
            stages.write_text("native-build-start\n", encoding="utf-8")
            junit = root / "junit"
            junit.mkdir()
            (junit / "TEST-runtime.xml").write_text(
                '<testsuite><testcase classname="PackTest" name="loadsNative"><failure message="missing runtime"/></testcase></testsuite>',
                encoding="utf-8",
            )
            output = root / "report"
            report = write_report(Namespace(
                runtime="php",
                base_ref="",
                log=log,
                config_test_log=root / "config-tests.log",
                stages=stages,
                junit_root=junit,
                exit_code=1,
                config_test_exit_code=0,
                cache_root=root / "cache",
                output_dir=output,
                run_url="https://github.com/x1n-Q/linkora-android/actions/runs/123",
            ))
            self.assertEqual(report["failureCategory"], "regression-tests")
            self.assertEqual(report["patchFailure"], "scripts/patches/php-test.patch")
            self.assertEqual(report["stageResults"]["nativeCompilation"], "failed")
            self.assertEqual(report["failedTests"][0]["test"], "loadsNative")
            self.assertTrue((output / "failure-report.md").is_file())
            self.assertTrue((output / "build.log.sanitized.txt").is_file())

    def test_sqlite_report_supports_sha3_source_digest_and_all_passing_stages(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            log = root / "candidate.log"
            log.write_text("SQLite 3.54.1 host CLI regression passed.\n", encoding="utf-8")
            stages = root / "stages.txt"
            stages.write_text(
                "native-build-start\nnative-build-pass\n"
                "apk-packaging-start\napk-packaging-pass\n"
                "apk-verification-start\napk-verification-pass\n"
                "regression-tests-start\nregression-tests-pass\ncandidate-pass\n",
                encoding="utf-8",
            )
            output = root / "report"
            report = write_report(Namespace(
                runtime="sqlite",
                base_ref="",
                log=log,
                config_test_log=root / "config-tests.log",
                stages=stages,
                junit_root=root,
                exit_code=0,
                config_test_exit_code=0,
                cache_root=root / "cache",
                output_dir=output,
                run_url="https://github.com/x1n-Q/linkora-android/actions/runs/456",
            ))
            self.assertEqual(report["overall"], "pass")
            self.assertEqual(report["sourceDigestAlgorithm"], "SHA3-256")
            self.assertEqual(report["packageIdentity"], "top.linkora.runtime.sqlite")
            self.assertIsNone(report["sourceSha256"])
            self.assertRegex(report["sourceDigest"], r"^[a-f0-9]{64}$")
            self.assertEqual(report["stageResults"]["nativeCompilation"], "passed")
            self.assertEqual(report["stageResults"]["apkPackaging"], "passed")
            self.assertEqual(report["stageResults"]["apkVerification"], "passed")
            self.assertEqual(report["stageResults"]["regressionTests"], "passed")
            self.assertEqual(report["stageResults"]["physicalDeviceValidation"], "not performed by CI")
            markdown = (output / "failure-report.md").read_text(encoding="utf-8")
            self.assertIn("Candidate source SHA3-256:", markdown)
            self.assertIn("top.linkora.runtime.sqlite", markdown)


if __name__ == "__main__":
    unittest.main()
