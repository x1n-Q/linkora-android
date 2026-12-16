import sys
import hashlib
import shlex
import struct
import subprocess
import tempfile
import unittest
import zipfile
import xml.etree.ElementTree as ET
from unittest import mock
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

from run_runtime_device_tests import (
    blank_checks,
    adb,
    await_device_ready,
    build_artifacts,
    DeviceTestError,
    load_config,
    nonempty_instrumentation_extras,
    packaged_asset_bytes,
    packaged_asset_sha256,
    packaged_native_library_hashes,
    packaged_native_sha256,
    parse_instrumentation,
    resource_summary,
    select_devices,
    test_statuses,
    validate_instrumentation_apk,
    validate_required_apk_entries,
)


def minimal_dex(class_descriptors):
    header = bytearray(112)
    header[:8] = b"dex\n035\0"
    string_count = type_count = class_count = len(class_descriptors)
    string_offset = len(header)
    type_offset = string_offset + string_count * 4
    class_offset = type_offset + type_count * 4
    data_offset = class_offset + class_count * 32
    data = bytearray(data_offset)
    data[:112] = header
    for position, count in ((56, string_count), (64, type_count), (96, class_count)):
        struct.pack_into("<I", data, position, count)
    for position, offset in ((60, string_offset), (68, type_offset), (100, class_offset)):
        struct.pack_into("<I", data, position, offset)
    for index, descriptor in enumerate(class_descriptors):
        encoded = descriptor.encode("ascii")
        item_offset = len(data)
        struct.pack_into("<I", data, string_offset + index * 4, item_offset)
        struct.pack_into("<I", data, type_offset + index * 4, index)
        struct.pack_into("<I", data, class_offset + index * 32, index)
        data.extend(bytes([len(encoded)]))
        data.extend(encoded)
        data.append(0)
    return bytes(data)


class RuntimeDeviceTestsTest(unittest.TestCase):
    def test_runtime_apk_preflight_accepts_required_nonempty_payload_entries(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "python.apk"
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("lib/arm64-v8a/libpython_runtime.so", b"launcher")
                archive.writestr("assets/python-runtime.zip", b"stdlib")
            validate_required_apk_entries(apk, [
                "lib/arm64-v8a/libpython_runtime.so",
                "assets/python-runtime.zip",
            ])

    def test_runtime_apk_preflight_rejects_missing_or_empty_payload_entries(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "stale-python.apk"
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("assets/python-runtime.zip", b"")
            with self.assertRaisesRegex(DeviceTestError, "stale or incomplete"):
                validate_required_apk_entries(apk, [
                    "lib/arm64-v8a/libpython_runtime.so",
                    "assets/python-runtime.zip",
                ])

    def test_instrumentation_apk_preflight_accepts_class_filters_across_dex_files(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "tests.apk"
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr(
                    "classes.dex",
                    minimal_dex(["Ltop/linkora/mobile/runtime/RuntimeModuleDeviceTest;"]),
                )
                archive.writestr(
                    "classes2.dex",
                    minimal_dex(["Ltop/linkora/mobile/runtime/OpenJdkRuntimeDeviceTest;"]),
                )
            validate_instrumentation_apk(apk, [
                "top.linkora.mobile.runtime.RuntimeModuleDeviceTest",
                "top.linkora.mobile.runtime.OpenJdkRuntimeDeviceTest#executesJdkVersion",
            ])

    def test_instrumentation_apk_preflight_rejects_missing_configured_class(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "stale-tests.apk"
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr(
                    "classes.dex",
                    minimal_dex(["Ltop/linkora/mobile/runtime/RuntimeModuleDeviceTest;"]),
                )
            with self.assertRaisesRegex(DeviceTestError, "stale or incomplete"):
                validate_instrumentation_apk(apk, [
                    "top.linkora.mobile.runtime.OpenJdkRuntimeDeviceTest",
                ])

    def test_device_readiness_requires_completed_boot_and_package_manager(self):
        responses = iter([
            type("Result", (), {"stdout": "", "stderr": "", "returncode": 0})(),
            type("Result", (), {"stdout": "Service package: not found", "stderr": "", "returncode": 0})(),
            type("Result", (), {"stdout": "1", "stderr": "", "returncode": 0})(),
            type("Result", (), {"stdout": "Service package: found", "stderr": "", "returncode": 0})(),
        ])
        with mock.patch("run_runtime_device_tests.adb", side_effect=lambda *args, **kwargs: next(responses)), \
                mock.patch("run_runtime_device_tests.time.sleep"):
            self.assertEqual(await_device_ready("adb", "emulator-5554"), {
                "status": "passed", "bootCompleted": True, "packageManagerService": "ready",
            })

    def test_adb_shell_arguments_preserve_spaces_and_are_shell_quoted(self):
        observed = {}

        def capture(command, **kwargs):
            observed["command"] = command
            return None

        with mock.patch("run_runtime_device_tests.command", side_effect=capture):
            adb(
                "/sdk/platform-tools/adb",
                "emulator-5554",
                "shell",
                "am",
                "instrument",
                "-e",
                "runtime-expected-version-text",
                "Python 3.14.10",
                "test.package/androidx.test.runner.AndroidJUnitRunner",
            )

        remote_command = observed["command"][-1]
        self.assertEqual(
            shlex.split(remote_command),
            [
                "am",
                "instrument",
                "-e",
                "runtime-expected-version-text",
                "Python 3.14.10",
                "test.package/androidx.test.runner.AndroidJUnitRunner",
            ],
        )

    def test_profile_names_real_runtime_identity_and_scenarios(self):
        profile = load_config()["profiles"]["snapshot"]
        self.assertEqual(profile["runtimeId"], "top.linkora.runtime.snapshot")
        self.assertIn("projects.snapshot.v1", profile["requiredCapabilities"])
        self.assertTrue(profile["snapshotPersistence"])

    def test_profiles_cover_both_runtime_architectures_without_conflating_them(self):
        profiles = load_config()["profiles"]
        self.assertEqual(profiles["snapshot"]["model"], "binder_module")
        self.assertEqual(profiles["php-pack"]["model"], "code_free_runtime_pack")
        self.assertEqual(profiles["php-pack"]["coreExecutionAdapter"], "php-runtime-service")

    def test_device_profiles_select_only_the_matching_existing_android_test_adapter(self):
        profiles = load_config()["profiles"]
        binder_test = "top.linkora.mobile.runtime.RuntimeModuleDeviceTest"
        pack_test = "top.linkora.mobile.runtime.CodeFreeRuntimePackDeviceTest"
        self.assertEqual(profiles["snapshot"]["instrumentationClasses"], [binder_test])
        self.assertEqual(profiles["openjdk"]["instrumentationClasses"], [
            binder_test, "top.linkora.mobile.runtime.OpenJdkRuntimeDeviceTest",
        ])
        self.assertEqual(profiles["sqlite"]["instrumentationClasses"], [
            pack_test + "#codeFreeRuntimePackIsDiscoveredAndIntegrityVerified",
            pack_test + "#officialRuntimePackReleasePassesCoreTrustInspectionWhenInstalled",
            pack_test + "#nativeRuntimeExecutesConfiguredVersionProbe",
            pack_test + "#nativeRuntimeProcessCanBeStoppedAndRestarted",
            pack_test + "#nativeRuntimeCanReadAndWriteCorePrivateFilesystem",
            pack_test + "#nativeRuntimeDataPersistsAcrossChildProcessRestarts",
            pack_test + "#sqliteCliBatchSupportsCrudTransactionsAndErrors",
            pack_test + "#sqliteCliDatabasePersistsAcrossProcessRestarts",
            "top.linkora.mobile.runtime.SqliteCoreWorkflowDeviceTest#coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable",
            "top.linkora.mobile.runtime.SqliteCoreWorkflowDeviceTest#samplePhpProjectSqliteWorkflowAndMarketplaceBridgeWorkEndToEnd",
        ])
        self.assertEqual(profiles["python"]["instrumentationClasses"], [
            binder_test + "#installedPackageIsDiscoveredAndCompletesProtocolHandshake",
            binder_test + "#runtimeExecutionAndStatusRespondWithinContractLimits",
            binder_test + "#runtimePrivateFilesystemIsNotReadableByTheHost",
            binder_test + "#providerCanBeReactivatedAndReboundAfterProcessStop",
            "top.linkora.mobile.runtime.PythonRuntimeDeviceTest",
        ])
        self.assertEqual(profiles["python"]["requiredApkEntries"], [
            "lib/arm64-v8a/libpython_runtime.so",
            "assets/python-runtime.zip",
        ])
        self.assertEqual(profiles["nginx"]["instrumentationClasses"], [
            pack_test, "top.linkora.mobile.runtime.NginxRuntimePackDeviceTest",
        ])
        self.assertEqual(profiles["valkey"]["instrumentationClasses"], [
            pack_test, "top.linkora.mobile.runtime.ValkeyRuntimePackDeviceTest",
        ])
        self.assertEqual(profiles["go"]["instrumentationClasses"], [
            pack_test, "top.linkora.mobile.runtime.GoRuntimePackDeviceTest",
        ])
        self.assertTrue(all(name.startswith(pack_test + "#") for name in profiles["bun"]["instrumentationClasses"]))
        self.assertEqual(profiles["bun"]["nativeCommandTimeoutSeconds"], 120)
        self.assertIn(
            "top.linkora.mobile.runtime.CodeFreeRuntimePackDeviceTest#bunRuntimeExecutesJavaScriptAndTypeScript",
            profiles["bun"]["instrumentationClasses"],
        )
        self.assertEqual(profiles["bun"]["runtimeTestScenario"], "bun-cli")
        self.assertEqual(profiles["bun"]["packageName"], "top.linkora.runtime.bun.modular")
        self.assertEqual(profiles["bun"]["expectedVersionText"], "1.4.5")
        build_config = __import__("json").loads((ROOT / "runtime-build-config.json").read_text(encoding="utf-8"))
        self.assertEqual(profiles["bun"]["apk"], build_config["runtimes"]["bun"]["apkPath"])
        self.assertTrue(profiles["bun"]["bunJavaScriptExpectedText"])
        self.assertTrue(profiles["bun"]["bunTypeScriptExpectedText"])
        self.assertTrue(profiles["bun"]["networkScenario"])

    def test_instrumentation_extras_include_bun_commands_and_expected_outputs(self):
        from run_runtime_device_tests import run_instrumentation

        config = load_config()
        profile = config["profiles"]["bun"]
        observed = {}

        def fake_adb_shell_command(_adb, _serial, *args):
            observed["args"] = args
            return ["adb", "shell", "am", "instrument"]

        class FakeProcess:
            def __init__(self, *_args, **_kwargs):
                self.returncode = 0

            def poll(self):
                return self.returncode

            def wait(self, **_kwargs):
                return self.returncode

        with mock.patch("run_runtime_device_tests.adb_shell_command", side_effect=fake_adb_shell_command), \
                mock.patch("run_runtime_device_tests.subprocess.Popen", FakeProcess), \
                mock.patch("run_runtime_device_tests.sample_resources"), \
                mock.patch("run_runtime_device_tests.time.sleep"):
            run_instrumentation("adb", "emulator-5554", config["host"], profile,
                                profile["packageName"], profile["runtimeId"], "", 1)

        args = list(observed["args"])
        self.assertIn("runtime-bun-javascript-expected-text", args)
        self.assertIn(profile["bunJavaScriptExpectedText"], args)
        self.assertIn("runtime-bun-typescript-expected-text", args)
        self.assertIn(profile["bunTypeScriptExpectedText"], args)
        self.assertIn("runtime-native-command-timeout-seconds", args)
        self.assertIn("120", args)
        for key in ("bunJavaScriptArguments", "bunTypeScriptArguments"):
            self.assertIn(f"runtime-{key}", args)

    def test_invalid_instrumentation_class_filter_is_rejected(self):
        config = load_config()
        config["profiles"]["snapshot"]["instrumentationClasses"] = ["com.example;rm -rf"]
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "device-tests.json"
            import json
            path.write_text(json.dumps(config), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "instrumentation filters"):
                load_config(path)

    def test_instrumentation_method_filter_accepts_only_safe_method_identifier(self):
        config = load_config()
        config["profiles"]["sqlite"]["instrumentationClasses"] = [
            "top.linkora.mobile.runtime.CodeFreeRuntimePackDeviceTest#codeFreeRuntimePackIsDiscoveredAndIntegrityVerified",
        ]
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "device-tests.json"
            import json
            path.write_text(json.dumps(config), encoding="utf-8")
            self.assertEqual(
                load_config(path)["profiles"]["sqlite"]["instrumentationClasses"],
                config["profiles"]["sqlite"]["instrumentationClasses"],
            )
            config["profiles"]["sqlite"]["instrumentationClasses"] = [
                "top.linkora.mobile.runtime.CodeFreeRuntimePackDeviceTest#bad;filter",
            ]
            path.write_text(json.dumps(config), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "instrumentation filters"):
                load_config(path)

    def test_code_free_device_build_uses_candidate_pipeline_after_qa_apks(self):
        calls = []

        def fake_command(args, **kwargs):
            calls.append((args, kwargs))
            if len(calls) == 2:
                Path(kwargs["env"]["LINKORA_CI_STAGE_FILE"]).write_text(
                    "native-build-pass\napk-packaging-pass\napk-verification-pass\nregression-tests-pass\ncandidate-pass\n",
                    encoding="utf-8",
                )
            return subprocess.CompletedProcess(args, 0, stdout="candidate ok", stderr="")

        profile = load_config()["profiles"]["sqlite"]
        with mock.patch("run_runtime_device_tests.command", side_effect=fake_command):
            result = build_artifacts(profile)

        self.assertEqual(result["status"], "passed")
        self.assertNotIn(":runtime-sqlite:assembleDebug", calls[0][0])
        self.assertTrue(any("scripts/build-runtime-candidate.sh" in arg for arg in calls[1][0]))
        self.assertEqual(result["candidatePipeline"]["nativeCompilation"], "passed")

    def test_bun_device_build_reports_verified_binary_separately_from_compilation(self):
        calls = []

        def fake_command(args, **kwargs):
            calls.append((args, kwargs))
            if "scripts/build-runtime-candidate.sh" in " ".join(str(arg) for arg in args):
                Path(kwargs["env"]["LINKORA_CI_STAGE_FILE"]).write_text(
                    "upstream-artifact-verification-start\n"
                    "upstream-artifact-verification-pass\n"
                    "native-source-compilation-not-performed\n"
                    "apk-packaging-pass\napk-verification-pass\n"
                    "regression-tests-pass\ncandidate-pass\n",
                    encoding="utf-8",
                )
            return subprocess.CompletedProcess(args, 0, stdout="candidate ok", stderr="")

        profile = load_config()["profiles"]["bun"]
        with mock.patch("run_runtime_device_tests.command", side_effect=fake_command):
            result = build_artifacts(profile)

        self.assertEqual(result["status"], "passed")
        self.assertEqual(result["candidatePipeline"]["upstreamArtifactVerification"], "passed")
        self.assertEqual(result["candidatePipeline"]["nativeCompilation"], "not_performed")
        self.assertEqual(result["candidatePipeline"]["apkPackaging"], "passed")
        self.assertEqual(result["candidatePipeline"]["apkVerification"], "passed")
        self.assertEqual(result["candidatePipeline"]["regressionTests"], "passed")
        self.assertTrue(any("scripts/build-runtime-candidate.sh" in arg for arg in calls[1][0]))
        self.assertEqual(result["candidatePipeline"]["apkVerification"], "passed")
        self.assertEqual(result["candidatePipeline"]["regressionTests"], "passed")

    def test_go_device_build_uses_shared_candidate_pipeline(self):
        calls = []

        def fake_command(args, **kwargs):
            calls.append((args, kwargs))
            if len(calls) == 2:
                Path(kwargs["env"]["LINKORA_CI_STAGE_FILE"]).write_text(
                    "native-build-pass\napk-packaging-pass\napk-verification-pass\nregression-tests-pass\ncandidate-pass\n",
                    encoding="utf-8",
                )
            return subprocess.CompletedProcess(args, 0, stdout="candidate ok", stderr="")

        profile = load_config()["profiles"]["go"]
        with mock.patch("run_runtime_device_tests.command", side_effect=fake_command):
            result = build_artifacts(profile)

        self.assertEqual(result["status"], "passed")
        self.assertNotIn("assembleDebug", calls[0][0])
        candidate_command = calls[1][0]
        self.assertTrue(any("scripts/build-runtime-candidate.sh" in item for item in candidate_command))
        self.assertIn("go", candidate_command)
        self.assertEqual(result["candidatePipeline"]["nativeCompilation"], "passed")
        self.assertEqual(result["candidatePipeline"]["apkPackaging"], "passed")
        self.assertEqual(result["candidatePipeline"]["regressionTests"], "passed")

    def test_python_device_build_packages_payload_bound_runtime_qa_variant_inside_candidate_pipeline(self):
        calls = []

        def fake_command(args, **kwargs):
            calls.append((args, kwargs))
            if "scripts/build-runtime-candidate.sh" in " ".join(str(arg) for arg in args):
                Path(kwargs["env"]["LINKORA_CI_STAGE_FILE"]).write_text(
                    "native-build-pass\napk-packaging-pass\napk-verification-pass\n"
                    "qa-apk-packaging-pass\nqa-apk-verification-pass\n"
                    "device-qa-apk-packaging-pass\ndevice-qa-apk-verification-pass\n"
                    "regression-tests-pass\ncandidate-pass\n",
                    encoding="utf-8",
                )
            return subprocess.CompletedProcess(args, 0, stdout="candidate ok", stderr="")

        profile = load_config()["profiles"]["python"]
        with mock.patch("run_runtime_device_tests.command", side_effect=fake_command):
            result = build_artifacts(profile)

        self.assertEqual(result["status"], "passed")
        self.assertEqual(result["candidatePipeline"]["deviceVariantTask"], ":runtime-python:assembleRuntimeQa")
        self.assertEqual(result["candidatePipeline"]["deviceVariantPackaging"], "passed")
        self.assertEqual(result["candidatePipeline"]["deviceVariantVerification"], "passed")

    def test_new_code_free_profiles_need_qa_only_package_visibility(self):
        android_name = "{http://schemas.android.com/apk/res/android}name"
        qa = ET.parse(ROOT / "app/src/qa/AndroidManifest.xml").getroot()
        main = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
        qa_packages = {node.get(android_name) for node in qa.findall("queries/package")}
        main_packages = {node.get(android_name) for node in main.findall("queries/package")}
        self.assertTrue({
            "top.linkora.runtime.sqlite", "top.linkora.runtime.python", "top.linkora.runtime.nginx",
            "top.linkora.runtime.valkey", "top.linkora.runtime.go",
        }.issubset(qa_packages))
        self.assertTrue({
            "top.linkora.runtime.sqlite", "top.linkora.runtime.valkey", "top.linkora.runtime.nginx",
        }.issubset(main_packages))
        self.assertTrue({
            "top.linkora.runtime.python", "top.linkora.runtime.go",
        }.isdisjoint(main_packages))

        config = load_config()
        config["profiles"]["sqlite"]["packageName"] = "top.linkora.runtime.not-visible"
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "device-tests.json"
            import json
            path.write_text(json.dumps(config), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "visible in the QA host manifest"):
                load_config(path)

    def test_sqlite_profile_uses_existing_code_free_runtime_pack_model(self):
        profile = load_config()["profiles"]["sqlite"]
        self.assertEqual(profile["model"], "code_free_runtime_pack")
        self.assertTrue(profile["nativeLibrarySha256FromApk"])
        self.assertEqual(profile["adapter"], "sqlite-cli")
        self.assertEqual(profile["runtimeId"], "sqlite")

    def test_python_profile_uses_binder_module_adapter_and_android_scenarios(self):
        profile = load_config()["profiles"]["python"]
        self.assertEqual(profile["model"], "binder_module")
        self.assertEqual(profile["runtimeId"], "top.linkora.runtime.python")
        self.assertEqual(profile["packageName"], "top.linkora.runtime.python.runtimeqa")
        self.assertEqual(profile["protocolVersion"], 2)
        self.assertIn("python.script.execution", profile["requiredCapabilities"])
        self.assertEqual(profile["runtimeTestScenario"], "python-binder")
        self.assertTrue(profile["networkScenario"])
        self.assertTrue(profile["persistenceScenario"])

    def test_python_device_qa_uses_isolated_host_and_runtime_variants(self):
        import json

        config = load_config()
        host = config["host"]
        profile = config["profiles"]["python"]
        self.assertEqual(host["packageName"], "top.linkora.mobile.runtimeqa")
        self.assertEqual(host["variant"], "runtimeQa")
        self.assertIn(":app:assembleRuntimeQaAndroidTest", host["buildTasks"])
        self.assertEqual(profile["packageName"], "top.linkora.runtime.python.runtimeqa")
        runtime_build = json.loads((ROOT / "runtime-build-config.json").read_text(encoding="utf-8"))
        self.assertEqual(runtime_build["runtimes"]["python"]["deviceQaGradleTask"], ":runtime-python:assembleRuntimeQa")

    def test_nginx_profile_uses_code_free_pack_with_device_server_adapter(self):
        profile = load_config()["profiles"]["nginx"]
        self.assertEqual(profile["model"], "code_free_runtime_pack")
        self.assertEqual(profile["packageName"], "top.linkora.runtime.nginx")
        self.assertTrue(profile["networkConfigSha256FromApk"])
        self.assertEqual(profile["networkConfigAssetName"], "nginx.conf")
        self.assertEqual(profile["runtimeTestScenario"], "nginx-cli")
        self.assertTrue(profile["persistenceScenario"])

    def test_valkey_profile_uses_existing_pack_adapter_with_dedicated_server_tests(self):
        profile = load_config()["profiles"]["valkey"]
        self.assertEqual(profile["model"], "code_free_runtime_pack")
        self.assertEqual(profile["packageName"], "top.linkora.runtime.valkey")
        self.assertTrue(profile["nativeLibrarySha256FromApk"])
        self.assertEqual(profile["runtimeTestScenario"], "valkey-server")
        self.assertFalse(profile["networkScenario"])
        self.assertTrue(profile["persistenceScenario"])

    def test_go_profile_uses_shared_code_free_pack_adapter_and_host_go_candidate(self):
        profile = load_config()["profiles"]["go"]
        self.assertEqual(profile["model"], "code_free_runtime_pack")
        self.assertEqual(profile["packageName"], "top.linkora.runtime.go")
        self.assertEqual(profile["runtimeTestScenario"], "go-http")
        self.assertEqual(profile["candidateBuildRuntime"], "go")
        self.assertTrue(profile["nativeLibrarySha256FromApk"])
        self.assertTrue(profile["networkScenario"])
        self.assertTrue(profile["persistenceScenario"])

    def test_go_adapter_results_map_to_existing_device_report_categories(self):
        profile = load_config()["profiles"]["go"]
        checks = test_statuses(
            {
                "nativeRuntimeExecutesConfiguredVersionProbe": {"status": "passed"},
                "goRuntimeServesLoopbackOnlyAndReportsAndroidVersion": {"status": "passed"},
                "goRuntimeStopsAndRestartsCleanly": {"status": "passed"},
                "goRuntimeWritesStartupLogInsideHostPrivateStorage": {"status": "passed"},
                "goRuntimeLogPersistsAcrossProcessRestart": {"status": "passed"},
            },
            profile,
            {"status": "passed"},
            [],
        )
        for key in ("execution", "networking", "processLifecycle", "filesystemAccess", "persistence"):
            self.assertEqual(checks[key]["status"], "passed", key)

    def test_valkey_adapter_results_map_to_existing_device_report_categories(self):
        profile = load_config()["profiles"]["valkey"]
        checks = test_statuses(
            {
                "valkeyRuntimeAuthenticatesClientsAndServesLoopbackOnly": {"status": "passed"},
                "valkeyRuntimeAofPersistsDataAfterRestart": {"status": "passed"},
                "valkeyRuntimeStopsCleanlyAndStartsAgain": {"status": "passed"},
                "valkeyRuntimeEnforcesNoEvictionMemoryLimit": {"status": "passed"},
                "valkeyRuntimeStoresPersistenceInsideConfiguredPrivateDirectory": {"status": "passed"},
            },
            profile,
            {"status": "passed"},
            [],
        )
        for key in ("networking", "persistence", "processLifecycle", "execution", "filesystemAccess"):
            self.assertEqual(checks[key]["status"], "passed", key)

    def test_nginx_packaged_config_bytes_are_available_for_device_assertions(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "nginx.apk"
            payload = b"server { listen 127.0.0.1; }\n"
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("assets/nginx.conf", payload)
            self.assertEqual(packaged_asset_bytes(apk, "nginx.conf"), payload)
            self.assertEqual(packaged_asset_sha256(apk, "nginx.conf"), hashlib.sha256(payload).hexdigest())

    def test_dedicated_adapter_pass_overrides_generic_not_applicable_result(self):
        profile = load_config()["profiles"]["nginx"]
        checks = test_statuses(
            {
                "nativeRuntimeCanReadAndWriteCorePrivateFilesystem": {"status": "not_applicable"},
                "nginxRuntimeValidatesPackagedConfigAndWritesPid": {"status": "passed"},
                "nativeRuntimeCanServeConfiguredLoopbackEndpoint": {"status": "not_applicable"},
                "nginxRuntimeServesLoopbackAndRejectsPost": {"status": "passed"},
            },
            profile,
            {"status": "passed"},
            [],
        )
        self.assertEqual(checks["filesystemAccess"]["status"], "passed")
        self.assertEqual(checks["networking"]["status"], "passed")

    def test_failed_duplicate_stage_result_cannot_be_hidden_by_later_pass(self):
        profile = load_config()["profiles"]["nginx"]
        checks = test_statuses(
            {
                "nginxRuntimeServesLoopbackAndRejectsPost": {"status": "passed"},
                "nativeRuntimeCanServeConfiguredLoopbackEndpoint": {"status": "failed", "stream": "unexpected GET"},
            },
            profile,
            {"status": "passed"},
            [],
        )
        self.assertEqual(checks["networking"]["status"], "failed")

    def test_packaged_native_digest_is_derived_from_apk_payload(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "runtime.apk"
            payload = b"verified native test payload"
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("lib/arm64-v8a/libsqlite3_runtime.so", payload)
            self.assertEqual(
                packaged_native_sha256(apk, "arm64-v8a", "libsqlite3_runtime.so"),
                hashlib.sha256(payload).hexdigest(),
            )

    def test_python_native_libraries_and_asset_digests_are_derived_from_apk(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "python.apk"
            libraries = {
                "libpython_runtime.so": b"launcher",
                "libpython3.14.so": b"shared-python",
                "_sqlite3.cpython-314-aarch64-linux-android.so": b"sqlite-module",
            }
            asset = b"python stdlib zip"
            with zipfile.ZipFile(apk, "w") as archive:
                for name, content in libraries.items():
                    archive.writestr(f"lib/arm64-v8a/{name}", content)
                archive.writestr("assets/python-runtime.zip", asset)
            self.assertEqual(
                packaged_native_library_hashes(apk, "arm64-v8a"),
                {name: hashlib.sha256(data).hexdigest() for name, data in libraries.items()},
            )
            self.assertEqual(packaged_asset_sha256(apk, "python-runtime.zip"), hashlib.sha256(asset).hexdigest())

    def test_code_free_candidate_core_execution_stays_untested_until_trusted_release(self):
        profile = load_config()["profiles"]["php-pack"]
        checks = blank_checks(profile, "not_run")
        self.assertEqual(checks["coreExecution"]["status"], "untested")
        self.assertEqual(checks["discoveryAndHandshake"]["status"], "not_applicable")
        self.assertEqual(checks["filesystemIsolation"]["status"], "not_applicable")
        self.assertEqual(checks["filesystemAccess"]["status"], "not_run")

    def test_untrusted_candidate_skip_does_not_turn_core_execution_into_pass(self):
        profile = load_config()["profiles"]["php-pack"]
        checks = test_statuses(
            {"corePhpServiceStartsApprovedRuntimePack": {
                "status": "not_applicable", "stream": "debug APK is not catalog-trusted"}},
            profile,
            {"status": "passed"},
            [],
        )
        self.assertEqual(checks["coreExecution"]["status"], "untested")
        self.assertIn("not catalog-trusted", checks["coreExecution"]["reason"])

    def test_sqlite_core_workflow_maps_to_core_execution_regardless_of_php_skip_order(self):
        profile = load_config()["profiles"]["sqlite"]
        php_skip = {
            "status": "not_applicable",
            "class": "top.linkora.mobile.runtime.CodeFreeRuntimePackDeviceTest",
            "stream": "",
        }
        sqlite_pass = {
            "status": "passed",
            "class": "top.linkora.mobile.runtime.SqliteCoreWorkflowDeviceTest",
            "stream": ".",
        }
        checks_php_first = test_statuses(
            {
                "corePhpServiceStartsApprovedRuntimePack": php_skip,
                "coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable": sqlite_pass,
            },
            profile,
            {"status": "passed"},
            [],
        )
        checks_sqlite_first = test_statuses(
            {
                "coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable": sqlite_pass,
                "corePhpServiceStartsApprovedRuntimePack": php_skip,
            },
            profile,
            {"status": "passed"},
            [],
        )
        for checks in (checks_php_first, checks_sqlite_first):
            self.assertEqual(checks["coreExecution"]["status"], "passed")
            self.assertEqual(
                checks["coreExecution"]["class"],
                "top.linkora.mobile.runtime.SqliteCoreWorkflowDeviceTest",
            )

    def test_sqlite_core_workflow_failure_is_not_hidden_by_php_skip(self):
        profile = load_config()["profiles"]["sqlite"]
        checks = test_statuses(
            {
                "coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable": {
                    "status": "failed",
                    "class": "top.linkora.mobile.runtime.SqliteCoreWorkflowDeviceTest",
                    "stack": "AssertionError: Expected Ready",
                },
                "corePhpServiceStartsApprovedRuntimePack": {
                    "status": "not_applicable",
                    "class": "top.linkora.mobile.runtime.CodeFreeRuntimePackDeviceTest",
                    "stream": "",
                },
            },
            profile,
            {"status": "passed"},
            [],
        )
        self.assertEqual(checks["coreExecution"]["status"], "failed")

    def test_unmapped_instrumentation_failure_fails_instrumentation_check(self):
        profile = load_config()["profiles"]["sqlite"]
        checks = test_statuses(
            {
                "unmappedDeviceAssertion": {
                    "status": "failed",
                    "stack": "AssertionError",
                },
            },
            profile,
            {"status": "passed"},
            [],
        )
        self.assertEqual(checks["instrumentation"]["status"], "failed")
        self.assertEqual(checks["instrumentation"]["failedTests"], ["unmappedDeviceAssertion"])

    def test_binder_profile_marks_pack_and_core_execution_checks_not_applicable(self):
        checks = blank_checks(load_config()["profiles"]["snapshot"], "untested")
        self.assertEqual(checks["coreExecution"]["status"], "not_applicable")
        self.assertEqual(checks["packDiscoveryAndIntegrity"]["status"], "not_applicable")

    def test_no_device_marks_every_device_check_untested(self):
        profile = load_config()["profiles"]["snapshot"]
        checks = blank_checks(profile, "untested")
        self.assertEqual(checks["discoveryAndHandshake"]["status"], "untested")
        self.assertEqual(checks["execution"]["status"], "untested")
        self.assertEqual(checks["networking"]["status"], "not_applicable")

    def test_adb_serial_selection_requires_explicit_matrix_targets(self):
        online = [{"serial": "emulator-5554"}, {"serial": "phone-1"}]
        selected, reason = select_devices(online, [], [])
        self.assertEqual(selected, [])
        self.assertIn("pass --serial", reason)
        selected, reason = select_devices(online, [], ["phone-1"])
        self.assertEqual(selected, ["phone-1"])
        self.assertIsNone(reason)

    def test_instrumentation_results_keep_pass_fail_and_assumption_distinct(self):
        output = "\n".join([
            "INSTRUMENTATION_STATUS: class=RuntimeDeviceTest",
            "INSTRUMENTATION_STATUS: test=handshake",
            "INSTRUMENTATION_STATUS_CODE: 0",
            "INSTRUMENTATION_STATUS: class=RuntimeDeviceTest",
            "INSTRUMENTATION_STATUS: test=network",
            "INSTRUMENTATION_STATUS: stack=org.junit.AssumptionViolatedException: No network scenario",
            "INSTRUMENTATION_STATUS_CODE: -4",
            "INSTRUMENTATION_STATUS: class=RuntimeDeviceTest",
            "INSTRUMENTATION_STATUS: test=filesystem",
            "INSTRUMENTATION_STATUS: stack=denied",
            "INSTRUMENTATION_STATUS_CODE: -2",
            "INSTRUMENTATION_CODE: -1",
        ])
        results, fatal = parse_instrumentation(output)
        self.assertIsNone(fatal)
        self.assertEqual(results["handshake"]["status"], "passed")
        self.assertEqual(results["handshake"]["statusCode"], 0)
        self.assertEqual(results["network"]["status"], "skipped")
        self.assertEqual(results["network"]["statusCode"], -4)
        self.assertEqual(results["network"]["skipKind"], "assumption_failed")
        self.assertIn("No network scenario", results["network"]["reason"])
        self.assertEqual(results["filesystem"]["status"], "failed")
        self.assertEqual(results["filesystem"]["statusCode"], -2)

    def test_assumption_skipped_minus_four_tests_are_counted_as_skipped_not_passed(self):
        profile = load_config()["profiles"]["sqlite"]
        passed_names = [
            "codeFreeRuntimePackIsDiscoveredAndIntegrityVerified",
            "officialRuntimePackReleasePassesCoreTrustInspectionWhenInstalled",
            "nativeRuntimeExecutesConfiguredVersionProbe",
            "nativeRuntimeProcessCanBeStoppedAndRestarted",
            "nativeRuntimeCanReadAndWriteCorePrivateFilesystem",
            "nativeRuntimeDataPersistsAcrossChildProcessRestarts",
            "sqliteCliBatchSupportsCrudTransactionsAndErrors",
            "sqliteCliDatabasePersistsAcrossProcessRestarts",
            "coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable",
            "samplePhpProjectSqliteWorkflowAndMarketplaceBridgeWorkEndToEnd",
        ]
        skipped_pairs = [
            ("corePhpServiceStartsApprovedRuntimePack", "This profile has no Core PHP service scenario"),
            ("bunRuntimeExecutesJavaScriptAndTypeScript", "Bun runtime adapter is not selected"),
            ("pythonRuntimeImportsStandardLibraryAndRunsSubprocess", "Python runtime adapter is not selected"),
            ("pythonRuntimeCreatesAndRunsVirtualEnvironment", "Python runtime adapter is not selected"),
            ("nativeRuntimeCanServeConfiguredLoopbackEndpoint", "No native runtime network scenario was configured"),
        ]
        lines = []
        for name in passed_names:
            cls = (
                "top.linkora.mobile.runtime.SqliteCoreWorkflowDeviceTest"
                if name in {
                    "coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable",
                    "samplePhpProjectSqliteWorkflowAndMarketplaceBridgeWorkEndToEnd",
                }
                else "top.linkora.mobile.runtime.CodeFreeRuntimePackDeviceTest"
            )
            lines.extend([
                f"INSTRUMENTATION_STATUS: class={cls}",
                f"INSTRUMENTATION_STATUS: test={name}",
                "INSTRUMENTATION_STATUS: stream=.",
                "INSTRUMENTATION_STATUS_CODE: 0",
            ])
        for name, reason in skipped_pairs:
            lines.extend([
                "INSTRUMENTATION_STATUS: class=top.linkora.mobile.runtime.CodeFreeRuntimePackDeviceTest",
                f"INSTRUMENTATION_STATUS: test={name}",
                f"INSTRUMENTATION_STATUS: stack=org.junit.AssumptionViolatedException: {reason}",
                "INSTRUMENTATION_STATUS_CODE: -4",
            ])
        lines.append("INSTRUMENTATION_CODE: -1")

        parsed, fatal = parse_instrumentation("\n".join(lines))
        self.assertIsNone(fatal)
        checks = test_statuses(parsed, profile, {"status": "passed"}, [])
        instr = checks["instrumentation"]
        self.assertEqual(instr["status"], "partial")
        self.assertEqual(instr["totalTestCount"], 15)
        self.assertEqual(instr["completedTestCount"], 10)
        self.assertEqual(instr["passedTestCount"], 10)
        self.assertEqual(instr["skippedTestCount"], 5)
        self.assertEqual(instr["failedTestCount"], 0)
        self.assertEqual(instr["passedTests"], sorted(passed_names))
        self.assertEqual(
            [entry["test"] for entry in instr["skippedTests"]],
            sorted(name for name, _ in skipped_pairs),
        )
        self.assertTrue(all(entry["status"] == "skipped" and entry["statusCode"] == -4 for entry in instr["skippedTests"]))
        self.assertEqual(
            instr["testResults"]["samplePhpProjectSqliteWorkflowAndMarketplaceBridgeWorkEndToEnd"]["status"],
            "passed",
        )
        self.assertEqual(checks["coreExecution"]["status"], "passed")
        self.assertEqual(checks["execution"]["status"], "passed")
        self.assertEqual(checks["networking"]["status"], "not_applicable")

    def test_all_assumption_skipped_suite_cannot_report_instrumentation_passed(self):
        profile = load_config()["profiles"]["sqlite"]
        output = "\n".join([
            "INSTRUMENTATION_STATUS: class=top.linkora.mobile.runtime.CodeFreeRuntimePackDeviceTest",
            "INSTRUMENTATION_STATUS: test=nativeRuntimeExecutesConfiguredVersionProbe",
            "INSTRUMENTATION_STATUS: stack=org.junit.AssumptionViolatedException: skipped execution",
            "INSTRUMENTATION_STATUS_CODE: -4",
            "INSTRUMENTATION_STATUS: class=top.linkora.mobile.runtime.CodeFreeRuntimePackDeviceTest",
            "INSTRUMENTATION_STATUS: test=nativeRuntimeDataPersistsAcrossChildProcessRestarts",
            "INSTRUMENTATION_STATUS: stack=org.junit.AssumptionViolatedException: skipped persistence",
            "INSTRUMENTATION_STATUS_CODE: -4",
            "INSTRUMENTATION_CODE: -1",
        ])
        parsed, fatal = parse_instrumentation(output)
        self.assertIsNone(fatal)
        checks = test_statuses(parsed, profile, {"status": "passed"}, [])
        self.assertEqual(checks["instrumentation"]["status"], "skipped")
        self.assertEqual(checks["instrumentation"]["passedTestCount"], 0)
        self.assertEqual(checks["instrumentation"]["completedTestCount"], 0)
        self.assertEqual(checks["instrumentation"]["skippedTestCount"], 2)
        self.assertEqual(checks["execution"]["status"], "skipped")
        self.assertEqual(checks["persistence"]["status"], "skipped")

    def test_instrumentation_error_is_failure_not_a_skip(self):
        results, _ = parse_instrumentation(
            "INSTRUMENTATION_STATUS: class=RuntimeDeviceTest\n"
            "INSTRUMENTATION_STATUS: test=bind\n"
            "INSTRUMENTATION_STATUS: stack=SecurityException\n"
            "INSTRUMENTATION_STATUS_CODE: -1\n"
        )
        self.assertEqual(results["bind"]["status"], "failed")

    def test_empty_optional_extras_are_omitted_for_android_shell_parser(self):
        self.assertEqual(
            nonempty_instrumentation_extras({"runtime-package": "p", "runtime-network-url": "", "count": 0}),
            {"runtime-package": "p", "count": "0"},
        )

    def test_instrumentation_launch_error_is_reported(self):
        _, fatal = parse_instrumentation("Error: No instrumentation found for: runtime-network-url\n")
        self.assertEqual(fatal, "Error: No instrumentation found for: runtime-network-url")

    def test_resource_measurements_are_explicitly_untested_without_process_samples(self):
        self.assertEqual(resource_summary([])["status"], "untested")
        measured = resource_summary([
            {"pid": 100, "pssKb": 20_000, "cpuTicks": 400, "sampledAt": "t1"},
            {"pid": 100, "pssKb": 22_000, "cpuTicks": 460, "sampledAt": "t2"},
        ])
        self.assertEqual(measured["status"], "passed")
        self.assertEqual(measured["peakPssKb"], 22_000)
        self.assertEqual(measured["cpuTimeTicksDelta"], 60)
        self.assertEqual(measured["cpuTimeTicksDeltaByPid"], {"100": 60})
        restarted = resource_summary([
            {"pid": 100, "pssKb": 20_000, "cpuTicks": 400},
            {"pid": 101, "pssKb": 21_000, "cpuTicks": 12},
        ])
        self.assertIsNone(restarted["cpuTimeTicksDelta"])
        self.assertEqual(restarted["pssStatus"], "passed")
        self.assertEqual(restarted["cpuStatus"], "untested")
        self.assertEqual(restarted["status"], "partial")

    def test_missing_instrumentation_checks_cannot_be_reported_as_device_pass(self):
        profile = load_config()["profiles"]["snapshot"]
        checks = test_statuses({}, profile, {"status": "passed"}, [])
        self.assertEqual(checks["discoveryAndHandshake"]["status"], "not_run")
        self.assertEqual(checks["resourceConsumption"]["status"], "untested")

    def test_completed_suite_records_instrumentation_result(self):
        profile = load_config()["profiles"]["snapshot"]
        checks = test_statuses({"handshake": {"status": "passed"}}, profile, {"status": "passed"}, [])
        self.assertEqual(checks["instrumentation"]["status"], "passed")
        self.assertEqual(checks["instrumentation"]["completedTestCount"], 1)

    def test_optional_device_checks_remain_not_applicable_not_failed(self):
        profile = load_config()["profiles"]["snapshot"]
        checks = test_statuses(
            {"configuredRuntimeNetworkEndpointResponds": {"status": "not_applicable"}},
            profile,
            {"status": "passed"},
            [],
        )
        self.assertEqual(checks["networking"]["status"], "not_applicable")

    def test_marketplace_bridge_wires_sqlite_and_keeps_python_out_of_core_runtime_packs(self):
        bridge_src = (
            ROOT / "app/src/main/java/top/linkora/mobile/marketplace/MarketplaceRuntimeBridge.kt"
        ).read_text(encoding="utf-8")
        linkora_app_src = (
            ROOT / "app/src/main/java/top/linkora/mobile/ui/LinkoraApp.kt"
        ).read_text(encoding="utf-8")
        runtime_packs_src = (
            ROOT / "app/src/main/java/top/linkora/mobile/runtime/RuntimePacks.kt"
        ).read_text(encoding="utf-8")
        runtime_catalog_src = (
            ROOT / "app/src/main/java/top/linkora/mobile/runtime/RuntimePackCatalog.kt"
        ).read_text(encoding="utf-8")
        runtime_vm_src = (
            ROOT / "app/src/main/java/top/linkora/mobile/runtime/RuntimePackViewModel.kt"
        ).read_text(encoding="utf-8")

        self.assertIn("runtimePackState.sqlite", bridge_src)
        self.assertIn("if (artifact.downloadUrl.isBlank()) return null", bridge_src)
        self.assertIn("MarketplaceRuntimeBridge.resolveRuntimeId(", linkora_app_src)
        self.assertIn("MarketplaceRuntimeBridge.installableIds(", linkora_app_src)
        self.assertIn("MarketplaceRuntimeBridge.installedRuntimePackItems(", linkora_app_src)
        self.assertNotIn("top.linkora.runtime.python", runtime_packs_src)
        self.assertNotIn("RuntimePacks.Python", runtime_catalog_src)
        self.assertNotIn("RuntimePacks.Python", runtime_vm_src)

    def test_bundled_marketplace_catalog_lists_sqlite_and_python_candidates_with_integrity_metadata(self):
        import json

        catalog = json.loads(
            (ROOT / "app/src/main/assets/marketplace/catalog-v1.json").read_text(encoding="utf-8")
        )
        ids = {module["id"] for module in catalog["modules"]}
        sqlite = next(module for module in catalog["modules"] if module["id"] == "top.linkora.runtime.sqlite")
        self.assertTrue(sqlite["published"])
        self.assertEqual(sqlite["version"], "3.54.1")
        self.assertIn("runtime-packs-v0.7.1", sqlite["distribution"]["url"])
        python = next(module for module in catalog["modules"] if module["id"] == "top.linkora.runtime.python")
        self.assertTrue(python["published"])
        self.assertEqual(python["packageName"], "top.linkora.runtime.python")
        self.assertEqual(python["contractVersion"], 2)
        self.assertIn("Official Linkora CPython 3.14 runtime", python["description"])
        self.assertEqual(python["distribution"]["sha256"], "288715e135115657eeb56f8921ed13a302eb65bf012b72d9a0272c2aa8fb3f57")
        for module in catalog["modules"]:
            if module.get("published", True):
                dist = module["distribution"]
                self.assertTrue(dist["url"].startswith("https://"))
                self.assertRegex(dist["sha256"], r"^[a-f0-9]{64}$")
                self.assertRegex(dist["signerSha256"], r"^[a-f0-9]{64}$")

    def test_runtime_python_implements_v2_binder_contract_and_preserves_identity(self):
        import json

        android_ns = "{http://schemas.android.com/apk/res/android}"
        root_gradle = (ROOT / "build.gradle.kts").read_text(encoding="utf-8")
        py_gradle = (ROOT / "runtime-python/build.gradle.kts").read_text(encoding="utf-8")
        manifest = ET.parse(ROOT / "runtime-python/src/main/AndroidManifest.xml").getroot()
        service_src = (
            ROOT / "runtime-python/src/main/java/top/linkora/runtime/python/PythonRuntimeService.kt"
        ).read_text(encoding="utf-8")
        manager_src = (
            ROOT / "runtime-python/src/main/java/top/linkora/runtime/python/PythonProcessManager.kt"
        ).read_text(encoding="utf-8")
        activity_src = (
            ROOT / "runtime-python/src/main/java/top/linkora/runtime/python/PythonRuntimeActivity.kt"
        ).read_text(encoding="utf-8")
        verifier_src = (ROOT / "scripts/verify-python-runtime.sh").read_text(encoding="utf-8")
        device_config = json.loads(
            (ROOT / "scripts/runtime-device-test-config.json").read_text(encoding="utf-8")
        )["profiles"]["python"]
        build_config = json.loads((ROOT / "runtime-build-config.json").read_text(encoding="utf-8"))
        python_config = build_config["runtimes"]["python"]

        self.assertIn('"runtime-python"', root_gradle)
        self.assertIn('applicationId = "top.linkora.runtime.python"', py_gradle)
        self.assertIn('implementation(project(":module-contract"))', py_gradle)
        self.assertIn('applicationIdSuffix = ".qa"', py_gradle)
        self.assertIn('top.linkora.permission.BIND_MODULE_QA', py_gradle)
        self.assertIn(python_config["releasePolicy"]["validationStatus"], ("validated", "unvalidated"))
        self.assertTrue(python_config["releasePolicy"]["scheduled"])
        self.assertEqual(":runtime-python:assembleQa", python_config["qaGradleTask"])
        self.assertEqual("binder_module", device_config["model"])
        self.assertEqual("top.linkora.runtime.python.runtimeqa", device_config["packageName"])
        self.assertEqual(2, device_config["protocolVersion"])
        self.assertTrue(any(name.startswith("top.linkora.mobile.runtime.RuntimeModuleDeviceTest#")
                            for name in device_config["instrumentationClasses"]))
        self.assertIn("top.linkora.mobile.runtime.PythonRuntimeDeviceTest", device_config["instrumentationClasses"])
        self.assertIn("python.script.execution", device_config["requiredCapabilities"])

        app_node = manifest.find("application")
        self.assertIsNotNone(app_node)
        self.assertNotEqual(app_node.get(f"{android_ns}hasCode"), "false")
        service = app_node.find("service")
        self.assertIsNotNone(service)
        self.assertEqual(service.get(f"{android_ns}exported"), "true")
        self.assertEqual(service.get(f"{android_ns}permission"), "${linkoraModulePermission}")
        actions = {
            node.get(f"{android_ns}name")
            for node in service.findall("intent-filter/action")
        }
        self.assertIn("top.linkora.runtime.v2.BIND", actions)
        meta = {
            node.get(f"{android_ns}name"): node.get(f"{android_ns}value")
            for node in service.findall("meta-data")
        }
        self.assertEqual(meta["top.linkora.provider.ID"], "top.linkora.runtime.python")
        self.assertEqual(meta["top.linkora.provider.PROTOCOL_MIN"], "2")
        self.assertEqual(meta["top.linkora.provider.PROTOCOL_MAX"], "2")
        self.assertEqual(meta["top.linkora.provider.OPEN_ACTION"], "top.linkora.runtime.python.OPEN")
        self.assertIn("runtime.status", meta["top.linkora.provider.PROVIDES"])
        self.assertIn("runtime.control", meta["top.linkora.provider.PROVIDES"])

        self.assertIn("ILinkoraRuntime.Stub()", service_src)
        self.assertIn("authorizeCaller()", service_src)
        self.assertIn("LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION", service_src)
        self.assertIn("libpython_runtime.so", manager_src)
        self.assertIn("BuildConfig.PYTHON_LAUNCHER_SHA256", manager_src)
        self.assertIn("BuildConfig.PYTHON_ASSET_SHA256", manager_src)
        self.assertIn("ZipInputStream", manager_src)
        self.assertIn("ACTION_OPEN_DOCUMENT", activity_src)
        self.assertIn("top.linkora.runtime.v2.BIND", verifier_src)
        self.assertIn("BIND_MODULE_QA", verifier_src)
        self.assertIn("python-runtime.zip", verifier_src)
        self.assertNotIn('hasCode(0x0101000c)=(type 0x12)0x0', verifier_src)
        test_src = (
            ROOT / "app/src/androidTest/java/top/linkora/mobile/runtime/PythonRuntimeDeviceTest.kt"
        ).read_text(encoding="utf-8")
        provider_src = (
            ROOT / "app/src/runtimeQa/java/top/linkora/mobile/runtime/RuntimeTestContentProvider.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("pythonRuntimeImportsStandardLibraryAndRunsUserScript", test_src)
        self.assertIn("pythonPrivateFilesSurviveRuntimeProcessRestart", test_src)
        self.assertIn("pythonRuntimeServesLoopbackHttpFromItsOwnProcess", test_src)
        self.assertIn("ACTION_RUN_SCRIPT", test_src)
        self.assertIn("ParcelFileDescriptor.MODE_READ_ONLY", provider_src)


if __name__ == "__main__":
    unittest.main()
