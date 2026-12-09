#!/usr/bin/env python3
"""Install and exercise Linkora runtime modules on selected Android devices."""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
import re
import shutil
import shlex
import struct
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
import zipfile
from datetime import datetime, timezone
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_CONFIG = ROOT / "scripts/runtime-device-test-config.json"
DEFAULT_REPORT = ROOT / "build/reports/runtime-device-tests/runtime-device-test-report.json"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TEST_NAMES = {
    "installedPackageIsDiscoveredAndCompletesProtocolHandshake": "discoveryAndHandshake",
    "runtimeExecutionAndStatusRespondWithinContractLimits": "execution",
    "runtimePrivateFilesystemIsNotReadableByTheHost": "filesystemIsolation",
    "providerCanBeReactivatedAndReboundAfterProcessStop": "processLifecycle",
    "snapshotDataSurvivesProviderProcessRestartAndCanBeRemoved": "persistence",
    "configuredRuntimeNetworkEndpointResponds": "networking",
    "codeFreeRuntimePackIsDiscoveredAndIntegrityVerified": "packDiscoveryAndIntegrity",
    "officialRuntimePackReleasePassesCoreTrustInspectionWhenInstalled": "officialPackTrust",
    "nativeRuntimeExecutesConfiguredVersionProbe": "execution",
    "nativeRuntimeProcessCanBeStoppedAndRestarted": "processLifecycle",
    "nativeRuntimeCanReadAndWriteCorePrivateFilesystem": "filesystemAccess",
    "nativeRuntimeDataPersistsAcrossChildProcessRestarts": "persistence",
    "nativeRuntimeCanServeConfiguredLoopbackEndpoint": "networking",
    "nginxRuntimeValidatesPackagedConfigAndWritesPid": "filesystemAccess",
    "nginxRuntimeStopsAndRestarts": "processLifecycle",
    "nginxRuntimeRetainsDocumentAcrossRestart": "persistence",
    "nginxRuntimeServesLoopbackAndRejectsPost": "networking",
    "nginxRuntimeProxyLogsAndGracefullyReloads": "networking",
    "corePhpServiceStartsApprovedRuntimePack": "coreExecution",
    "coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable": "coreExecution",
    "sqliteCliBatchSupportsCrudTransactionsAndErrors": "execution",
    "sqliteCliDatabasePersistsAcrossProcessRestarts": "persistence",
    "pythonRuntimeImportsStandardLibraryAndRunsSubprocess": "execution",
    "pythonRuntimeCreatesAndRunsVirtualEnvironment": "execution",
    "pythonRuntimeImportsStandardLibraryAndRunsUserScript": "execution",
    "pythonPrivateFilesSurviveRuntimeProcessRestart": "persistence",
    "pythonRuntimeServesLoopbackHttpFromItsOwnProcess": "networking",
    "valkeyRuntimeAuthenticatesClientsAndServesLoopbackOnly": "networking",
    "valkeyRuntimeAofPersistsDataAfterRestart": "persistence",
    "valkeyRuntimeStopsCleanlyAndStartsAgain": "processLifecycle",
    "valkeyRuntimeEnforcesNoEvictionMemoryLimit": "execution",
    "valkeyRuntimeStoresPersistenceInsideConfiguredPrivateDirectory": "filesystemAccess",
    "goRuntimeServesLoopbackOnlyAndReportsAndroidVersion": "networking",
    "goRuntimeStopsAndRestartsCleanly": "processLifecycle",
    "goRuntimeWritesStartupLogInsideHostPrivateStorage": "filesystemAccess",
    "goRuntimeLogPersistsAcrossProcessRestart": "persistence",
}
STATUS_KEYS = (
    "apkInstallation", "upgrade", "discoveryAndHandshake", "packDiscoveryAndIntegrity", "officialPackTrust", "coreExecution",
    "execution", "processLifecycle", "filesystemIsolation", "filesystemAccess",
    "networking", "persistence", "resourceConsumption", "instrumentation",
)


class DeviceTestError(RuntimeError):
    pass


class InstrumentationTimeoutError(DeviceTestError):
    def __init__(self, timeout: int, output: str):
        self.output = output
        super().__init__(f"Instrumentation exceeded {timeout} seconds.")


def utc_now() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while chunk := stream.read(1024 * 1024):
            digest.update(chunk)
    return digest.hexdigest()


def load_config(path: Path = DEFAULT_CONFIG) -> dict:
    config = json.loads(path.read_text(encoding="utf-8"))
    if config.get("schemaVersion") != 1:
        raise ValueError("Unsupported runtime-device-test config schema.")
    if not config.get("host", {}).get("packageName") or not config.get("profiles"):
        raise ValueError("Runtime-device-test config requires a host and at least one profile.")
    supported_models = {"binder_module", "code_free_runtime_pack"}
    for name, profile in config["profiles"].items():
        instrumentation_classes = profile.get("instrumentationClasses", [])
        if not isinstance(instrumentation_classes, list) or any(
            not isinstance(class_name, str) or
            not re.fullmatch(
                r"[A-Za-z_$][A-Za-z0-9_$]*(\.[A-Za-z_$][A-Za-z0-9_$]*)+(#[A-Za-z_$][A-Za-z0-9_$]*)?",
                class_name,
            )
            for class_name in instrumentation_classes
        ):
            raise ValueError(f"Runtime profile {name} has invalid Android instrumentation filters.")
        model = profile.get("model", "binder_module")
        if model not in supported_models:
            raise ValueError(f"Runtime profile {name} uses unsupported model {model!r}.")
        required_apk_entries = profile.get("requiredApkEntries", [])
        if not isinstance(required_apk_entries, list) or any(
            not isinstance(entry, str) or not entry or entry.startswith("/")
            or ".." in entry.split("/")
            for entry in required_apk_entries
        ):
            raise ValueError(f"Runtime profile {name} has invalid required APK entries.")
        if model == "code_free_runtime_pack" and not all(
            profile.get(key) for key in ("executableName", "adapter")
        ):
            raise ValueError(f"Code-free runtime profile {name} lacks executable integrity configuration.")
        if model == "code_free_runtime_pack":
            has_pinned_digest = bool(profile.get("nativeLibrarySha256"))
            digest_from_apk = profile.get("nativeLibrarySha256FromApk") is True
            if has_pinned_digest == digest_from_apk:
                raise ValueError(
                    f"Code-free runtime profile {name} must use exactly one executable digest source."
                )
            if profile.get("nativeLibraryHashesFromApk") is True and not digest_from_apk:
                raise ValueError(f"Code-free runtime profile {name} must derive all library hashes from its APK.")
            if profile.get("runtimeAssetSha256FromApk") is True and not profile.get("runtimeAssetName"):
                raise ValueError(f"Code-free runtime profile {name} must name an asset whose hash is derived from its APK.")
        if profile.get("coreExecutionAdapter") not in (None, "php-runtime-service"):
            raise ValueError(f"Runtime profile {name} uses an unsupported Core execution adapter.")
    visible_packages: set[str] = set()
    for manifest_path in (ROOT / "app/src/main/AndroidManifest.xml", ROOT / "app/src/qa/AndroidManifest.xml"):
        manifest = ET.parse(manifest_path).getroot()
        queries = manifest.find("queries")
        if queries is not None:
            visible_packages.update(
                package.get(f"{ANDROID_NS}name", "") for package in queries.findall("package")
            )
    missing_queries = sorted({
        profile["packageName"] for profile in config["profiles"].values()
        if profile.get("model", "binder_module") == "code_free_runtime_pack"
        and profile.get("packageName") not in visible_packages
    })
    if missing_queries:
        raise ValueError(
            "Code-free runtime packages must be visible in the QA host manifest: "
            + ", ".join(missing_queries)
        )
    return config


def find_adb() -> str:
    explicit = os.environ.get("ADB")
    if explicit and Path(explicit).is_file():
        return explicit
    sdk = os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
    if sdk and (Path(sdk) / "platform-tools/adb").is_file():
        return str(Path(sdk) / "platform-tools/adb")
    located = shutil.which("adb")
    if located:
        return located
    raise DeviceTestError("ADB was not found. Set ANDROID_HOME, ANDROID_SDK_ROOT, or ADB.")


def find_sdk_tool(name: str) -> str:
    sdk = Path(os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME") or "")
    tool_dirs = sorted((sdk / "build-tools").glob("*"), reverse=True)
    for directory in tool_dirs:
        candidate = directory / name
        if candidate.is_file():
            return str(candidate)
    located = shutil.which(name)
    if located:
        return located
    raise DeviceTestError(f"Android SDK tool {name} was not found under {sdk / 'build-tools'}.")


def command(
    args: list[str], *, timeout: int = 60, check: bool = True,
    env: dict[str, str] | None = None,
) -> subprocess.CompletedProcess:
    result = subprocess.run(args, cwd=ROOT, capture_output=True, text=True, timeout=timeout, check=False, env=env)
    if check and result.returncode:
        detail = (result.stderr or result.stdout).strip()
        raise DeviceTestError(f"Command failed ({result.returncode}): {' '.join(args)}\n{detail[-4000:]}")
    return result


def adb_shell_command(adb_path: str, serial: str | None, *args: str) -> list[str]:
    prefix = [adb_path]
    if serial:
        prefix += ["-s", serial]
    return prefix + ["shell", shlex.join(args)]


def adb(adb_path: str, serial: str | None, *args: str, timeout: int = 60, check: bool = True):
    prefix = [adb_path]
    if serial:
        prefix += ["-s", serial]
    command_args = list(args)
    if command_args and command_args[0] == "shell":
        return command(
            adb_shell_command(adb_path, serial, *command_args[1:]),
            timeout=timeout,
            check=check,
        )
    return command(prefix + command_args, timeout=timeout, check=check)


def list_devices(adb_path: str) -> tuple[list[dict], list[dict]]:
    result = command([adb_path, "devices", "-l"])
    online: list[dict] = []
    unavailable: list[dict] = []
    for line in result.stdout.splitlines()[1:]:
        columns = line.split()
        if len(columns) < 2:
            continue
        serial, state = columns[:2]
        details = dict(
            item.split(":", 1) for item in columns[2:] if ":" in item
        )
        entry = {"serial": serial, "state": state, "details": details}
        (online if state == "device" else unavailable).append(entry)
    return online, unavailable


def apk_metadata(aapt: str, apk: Path) -> dict:
    if not apk.is_file():
        raise DeviceTestError(f"APK does not exist: {apk}")
    output = command([aapt, "dump", "badging", str(apk)]).stdout
    match = re.search(r"^package: name='([^']+)' versionCode='([^']*)' versionName='([^']*)'", output, re.M)
    if not match:
        raise DeviceTestError(f"Could not read APK package/version metadata: {apk}")
    return {
        "packageName": match.group(1),
        "versionCode": int(match.group(2) or "0"),
        "versionName": match.group(3),
        "sha256": sha256_file(apk),
        "path": str(apk.resolve()),
        "bytes": apk.stat().st_size,
    }


def packaged_native_sha256(apk: Path, abi: str, executable_name: str) -> str:
    member = f"lib/{abi}/{executable_name}"
    try:
        with zipfile.ZipFile(apk) as archive, archive.open(member) as source:
            digest = hashlib.sha256()
            for chunk in iter(lambda: source.read(1024 * 1024), b""):
                digest.update(chunk)
            return digest.hexdigest()
    except (OSError, KeyError, zipfile.BadZipFile) as error:
        raise DeviceTestError(f"Runtime APK does not contain a readable native payload at {member}: {error}") from error


def packaged_native_library_hashes(apk: Path, abi: str) -> dict[str, str]:
    prefix = f"lib/{abi}/"
    try:
        with zipfile.ZipFile(apk) as archive:
            members = sorted(
                name for name in archive.namelist()
                if name.startswith(prefix) and name.endswith(".so") and "/" not in name[len(prefix):]
            )
            if not members:
                raise DeviceTestError(f"Runtime APK has no native libraries under {prefix}.")
            results = {}
            for member in members:
                digest = hashlib.sha256()
                with archive.open(member) as source:
                    for chunk in iter(lambda: source.read(1024 * 1024), b""):
                        digest.update(chunk)
                results[Path(member).name] = digest.hexdigest()
            return results
    except (OSError, zipfile.BadZipFile) as error:
        raise DeviceTestError(f"Could not enumerate runtime APK native libraries: {error}") from error


def packaged_asset_sha256(apk: Path, asset_name: str) -> str:
    return hashlib.sha256(packaged_asset_bytes(apk, asset_name)).hexdigest()


def packaged_asset_bytes(apk: Path, asset_name: str) -> bytes:
    member = f"assets/{asset_name}"
    try:
        with zipfile.ZipFile(apk) as archive:
            return archive.read(member)
    except (OSError, KeyError, zipfile.BadZipFile) as error:
        raise DeviceTestError(f"Runtime APK does not contain a readable asset at {member}: {error}") from error


def validate_required_apk_entries(apk: Path, required_entries: list[str]) -> None:
    if not required_entries:
        return
    try:
        with zipfile.ZipFile(apk) as archive:
            members = set(archive.namelist())
            missing = sorted(set(required_entries) - members)
            empty = sorted(
                entry for entry in set(required_entries) & members
                if archive.getinfo(entry).file_size == 0
            )
    except (OSError, zipfile.BadZipFile) as error:
        raise DeviceTestError(f"Could not inspect required runtime APK contents: {error}") from error
    if missing or empty:
        problems = []
        if missing:
            problems.append("missing " + ", ".join(missing))
        if empty:
            problems.append("empty " + ", ".join(empty))
        raise DeviceTestError(
            "Runtime APK is stale or incomplete; required payload entries are "
            + "; ".join(problems)
            + ". Build it before device testing."
        )


def _dex_defined_classes(data: bytes) -> set[str]:
    if len(data) < 112 or not data.startswith(b"dex\n"):
        raise DeviceTestError("Instrumentation APK contains an invalid DEX file.")

    def table(count_offset: int, data_offset: int, item_size: int) -> tuple[int, int]:
        count, offset = struct.unpack_from("<II", data, count_offset)
        if count and (offset < 112 or offset + count * item_size > len(data)):
            raise DeviceTestError("Instrumentation DEX table is out of bounds.")
        return count, offset

    def read_uleb128(offset: int) -> tuple[int, int]:
        value = 0
        for index in range(5):
            if offset >= len(data):
                raise DeviceTestError("Instrumentation DEX string is truncated.")
            byte = data[offset]
            offset += 1
            value |= (byte & 0x7F) << (index * 7)
            if byte < 0x80:
                return value, offset
        raise DeviceTestError("Instrumentation DEX has an invalid ULEB128 value.")

    string_count, string_offset = table(56, 60, 4)
    type_count, type_offset = table(64, 68, 4)
    class_count, class_offset = table(96, 100, 32)
    descriptors: set[str] = set()
    for index in range(class_count):
        class_index = struct.unpack_from("<I", data, class_offset + index * 32)[0]
        if class_index >= type_count:
            raise DeviceTestError("Instrumentation DEX class definition has an invalid type index.")
        descriptor_index = struct.unpack_from("<I", data, type_offset + class_index * 4)[0]
        if descriptor_index >= string_count:
            raise DeviceTestError("Instrumentation DEX type has an invalid descriptor index.")
        string_data_offset = struct.unpack_from("<I", data, string_offset + descriptor_index * 4)[0]
        _, string_data_offset = read_uleb128(string_data_offset)
        end = data.find(b"\0", string_data_offset)
        if end < 0:
            raise DeviceTestError("Instrumentation DEX class descriptor is unterminated.")
        try:
            descriptors.add(data[string_data_offset:end].decode("ascii"))
        except UnicodeDecodeError as error:
            raise DeviceTestError("Instrumentation DEX class descriptor is not ASCII.") from error
    return descriptors


def validate_instrumentation_apk(apk: Path, instrumentation_classes: list[str]) -> None:
    if not apk.is_file():
        raise DeviceTestError(f"Instrumentation APK does not exist: {apk}")
    expected = {
        f"L{name.split('#', 1)[0].replace('.', '/')};"
        for name in instrumentation_classes
    }
    if not expected:
        return
    try:
        with zipfile.ZipFile(apk) as archive:
            dex_names = sorted(
                name for name in archive.namelist()
                if re.fullmatch(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex", name)
            )
            if not dex_names:
                raise DeviceTestError(f"Instrumentation APK has no DEX files: {apk}")
            packaged = set()
            for name in dex_names:
                packaged.update(_dex_defined_classes(archive.read(name)))
    except (OSError, zipfile.BadZipFile) as error:
        raise DeviceTestError(f"Could not inspect instrumentation APK {apk}: {error}") from error
    missing = sorted(expected - packaged)
    if missing:
        names = ", ".join(item[1:-1].replace("/", ".") for item in missing)
        raise DeviceTestError(
            f"Instrumentation APK is stale or incomplete; configured test class(es) are missing: {names}. "
            "Rebuild the QA Android test APK before running device tests."
        )


def installed_apk(adb_path: str, serial: str, package_name: str, destination: Path) -> Path | None:
    result = adb(adb_path, serial, "shell", "pm", "path", "--user", "0", package_name, check=False)
    match = re.search(r"^package:(.+)$", result.stdout.strip(), re.M)
    if not match:
        return None
    remote = match.group(1).strip()
    destination.parent.mkdir(parents=True, exist_ok=True)
    adb(adb_path, serial, "pull", remote, str(destination), timeout=120)
    return destination


def signer_sha256(apksigner: str, apk: Path) -> str:
    output = command([apksigner, "verify", "--print-certs", str(apk)]).stdout
    match = re.search(r"Signer #\d+ certificate SHA-256 digest:\s*([a-fA-F0-9]{64})", output)
    if not match:
        raise DeviceTestError(f"Could not read a verified APK signer digest: {apk}")
    return match.group(1).lower()


def install_guarded(
    adb_path: str,
    serial: str,
    apk: Path,
    metadata: dict,
    backups_dir: Path,
    *,
    replace_and_restore: bool,
    is_test_apk: bool = False,
) -> dict:
    package_name = metadata["packageName"]
    backup = installed_apk(adb_path, serial, package_name, backups_dir / f"{package_name}.apk")
    if backup is None:
        try:
            install_args = ["install", "-t"] if is_test_apk else ["install"]
            adb(adb_path, serial, *install_args, str(apk), timeout=180)
            verify_installed_apk(adb_path, serial, package_name, metadata, backups_dir)
        except (DeviceTestError, OSError, subprocess.TimeoutExpired):
            adb(adb_path, serial, "uninstall", package_name, timeout=180, check=False)
            raise
        return {"status": "passed", "action": "fresh_install", "newlyInstalled": True}

    installed_hash = sha256_file(backup)
    if installed_hash == metadata["sha256"]:
        return {
            "status": "passed", "action": "already_installed", "newlyInstalled": False,
            "installedSha256": installed_hash,
        }
    if is_test_apk:
        install_and_verify_existing(adb_path, serial, package_name, apk, metadata, backup, backups_dir, test_only=True)
        return {
            "status": "passed", "action": "updated_test_runner", "newlyInstalled": False,
            "backupApk": str(backup), "restoreApk": backup, "testOnly": True,
        }
    if not replace_and_restore:
        raise DeviceTestError(
            f"{package_name} is already installed with a different APK. Refusing to replace it; "
            "use --replace-and-restore on a dedicated test device if its signer and version allow it."
        )
    current_metadata = apk_metadata(find_sdk_tool("aapt"), backup)
    if metadata["versionCode"] < current_metadata["versionCode"]:
        raise DeviceTestError(
            f"Refusing runtime downgrade {current_metadata['versionCode']} -> {metadata['versionCode']} for {package_name}."
        )
    apksigner = find_sdk_tool("apksigner")
    if signer_sha256(apksigner, apk) != signer_sha256(apksigner, backup):
        raise DeviceTestError(
            f"Cannot safely update {package_name}: candidate and installed APK signing identities differ."
        )
    install_and_verify_existing(adb_path, serial, package_name, apk, metadata, backup, backups_dir)
    return {
        "status": "passed", "action": "updated_existing", "newlyInstalled": False,
        "previousVersionCode": current_metadata["versionCode"],
        "candidateVersionCode": metadata["versionCode"],
        "backupApk": str(backup), "restoreApk": backup,
        "upgradeStatus": "passed" if metadata["versionCode"] > current_metadata["versionCode"] else "not_applicable",
    }


def install_and_verify_existing(
    adb_path: str,
    serial: str,
    package_name: str,
    apk: Path,
    metadata: dict,
    backup: Path,
    backups_dir: Path,
    *,
    test_only: bool = False,
) -> None:
    try:
        install_args = ["install", "-r"] + (["-t"] if test_only else [])
        adb(adb_path, serial, *install_args, str(apk), timeout=180)
        verify_installed_apk(adb_path, serial, package_name, metadata, backups_dir)
    except (DeviceTestError, OSError, subprocess.TimeoutExpired) as error:
        if installed_apk_matches(adb_path, serial, package_name, metadata["sha256"], backups_dir):
            return
        restore_args = ["install", "-r", "-d"] + (["-t"] if test_only else [])
        restore_error = None
        try:
            restored = adb(adb_path, serial, *restore_args, str(backup), timeout=180, check=False)
            restore_error = (restored.stderr or restored.stdout).strip()[-2000:] if restored.returncode else None
        except (OSError, subprocess.TimeoutExpired) as failure:
            restore_error = str(failure)
        if not installed_apk_matches(adb_path, serial, package_name, sha256_file(backup), backups_dir):
            raise DeviceTestError(
                f"Candidate install/verification failed for {package_name} ({error}); "
                f"original APK restoration could not be verified: {restore_error or 'installed APK hash mismatch'}"
            ) from error
        raise


def verify_installed_apk(adb_path: str, serial: str, package_name: str, metadata: dict, directory: Path) -> None:
    if not installed_apk_matches(adb_path, serial, package_name, metadata["sha256"], directory):
        raise DeviceTestError(f"Installed base APK does not match the tested artifact for {package_name}.")


def installed_apk_matches(
    adb_path: str,
    serial: str,
    package_name: str,
    expected_hash: str,
    directory: Path,
) -> bool:
    installed = installed_apk(adb_path, serial, package_name, directory / f"installed-{package_name}.apk")
    return installed is not None and sha256_file(installed) == expected_hash


def restore_or_remove(adb_path: str, serial: str, package_name: str, install_result: dict, keep_new: bool) -> str:
    backup = install_result.get("restoreApk")
    if backup:
        restore_args = ["install", "-r", "-d"] + (["-t"] if install_result.get("testOnly") else [])
        restore_error = None
        try:
            result = adb(adb_path, serial, *restore_args, str(backup), timeout=180, check=False)
            restore_error = (result.stderr or result.stdout).strip()[-2000:] if result.returncode else None
        except (OSError, subprocess.TimeoutExpired) as error:
            restore_error = str(error)
        if not installed_apk_matches(adb_path, serial, package_name, sha256_file(backup), backup.parent):
            raise DeviceTestError(
                f"Could not verify restoration of original {package_name} APK after testing: "
                f"{restore_error or 'installed APK hash mismatch'}"
            )
        return "restored_original_apk_user_data_preserved" if restore_error is None else \
            "restored_original_apk_hash_verified_after_adb_error_user_data_preserved"
    if install_result.get("newlyInstalled") and not keep_new:
        result = adb(adb_path, serial, "uninstall", package_name, timeout=180, check=False)
        if result.returncode:
            raise DeviceTestError(f"Could not remove fresh test installation {package_name}.")
        return "removed_fresh_test_install"
    return "left_unchanged"


def parse_instrumentation(output: str) -> tuple[dict, str | None]:
    current: dict[str, str] = {}
    tests: dict[str, dict] = {}
    fatal: str | None = None
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            pair = line[len("INSTRUMENTATION_STATUS: "):]
            key, separator, value = pair.partition("=")
            if separator:
                current[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            try:
                status_code = int(line.rsplit(" ", 1)[1])
            except ValueError:
                current = {}
                continue
            test_name = current.get("test", "")
            if test_name and status_code in (0, -1, -2, -3, -4):
                if status_code == 0:
                    status = "passed"
                    skip_kind = None
                elif status_code == -4:
                    status = "skipped"
                    skip_kind = "assumption_failed"
                elif status_code == -3:
                    status = "skipped"
                    skip_kind = "ignored"
                else:
                    status = "failed"
                    skip_kind = None
                entry = {
                    "status": status,
                    "statusCode": status_code,
                    "class": current.get("class"),
                    "stack": current.get("stack"),
                    "stream": current.get("stream"),
                }
                if skip_kind is not None:
                    entry["skipKind"] = skip_kind
                    reason = (current.get("stack") or current.get("stream") or "").strip()
                    if reason:
                        entry["reason"] = reason
                tests[test_name] = entry
            current = {}
        elif line.startswith("INSTRUMENTATION_RESULT: shortMsg="):
            fatal = line.split("=", 1)[1]
        elif line.startswith("Error: "):
            fatal = line
    if not tests and fatal is None:
        fatal = "Instrumentation returned no per-test results."
    return tests, fatal


def nonempty_instrumentation_extras(extras: dict[str, object]) -> dict[str, str]:
    return {key: str(value) for key, value in extras.items() if value is not None and str(value) != ""}


def encode_json_argument(value: object) -> str:
    return base64.b64encode(json.dumps(value, separators=(",", ":")).encode("utf-8")).decode("ascii")


def pid_values(adb_path: str, serial: str, package_name: str) -> list[int]:
    result = adb(adb_path, serial, "shell", "pidof", package_name, check=False)
    return [int(value) for value in result.stdout.split() if value.isdigit()]


def cpu_ticks(adb_path: str, serial: str, pid: int) -> int | None:
    result = adb(adb_path, serial, "shell", "cat", f"/proc/{pid}/stat", check=False)
    if result.returncode:
        return None
    content = result.stdout.strip()
    close = content.rfind(")")
    if close < 0:
        return None
    fields = content[close + 1:].split()
    try:
        return int(fields[11]) + int(fields[12])
    except (IndexError, ValueError):
        return None


def pss_kb(adb_path: str, serial: str, package_name: str) -> int | None:
    result = adb(adb_path, serial, "shell", "dumpsys", "meminfo", package_name, timeout=20, check=False)
    if result.returncode:
        return None
    patterns = (
        r"^\s*TOTAL\s+PSS:\s*([\d,]+)\s*kB",
        r"^\s*TOTAL\s+([\d,]+)\s+[\d,]+\s+[\d,]+",
    )
    for pattern in patterns:
        match = re.search(pattern, result.stdout, re.M | re.I)
        if match:
            return int(match.group(1).replace(",", ""))
    return None


def pss_kb_for_pid(adb_path: str, serial: str, pid: int) -> int | None:
    result = adb(adb_path, serial, "shell", "dumpsys", "meminfo", str(pid), timeout=20, check=False)
    if result.returncode:
        return None
    patterns = (
        r"^\s*TOTAL\s+PSS:\s*([\d,]+)\s*kB",
        r"^\s*TOTAL\s+([\d,]+)\s+[\d,]+\s+[\d,]+",
    )
    for pattern in patterns:
        match = re.search(pattern, result.stdout, re.M | re.I)
        if match:
            return int(match.group(1).replace(",", ""))
    return None


def runtime_child_pid(adb_path: str, serial: str, host_package: str, marker: str) -> int | None:
    if not marker or not re.fullmatch(r"cache/[A-Za-z0-9_.-]+", marker):
        return None
    result = adb(adb_path, serial, "shell", "run-as", host_package, "cat", marker, check=False)
    match = re.search(r"\b(\d{1,10})\b", result.stdout) if result.returncode == 0 else None
    return int(match.group(1)) if match else None


def sample_resources(
    adb_path: str,
    serial: str,
    package_name: str,
    samples: list[dict],
    *,
    runtime_model: str = "binder_module",
    host_package: str = "",
    child_pid_marker: str = "",
) -> None:
    if runtime_model == "code_free_runtime_pack":
        pid = runtime_child_pid(adb_path, serial, host_package, child_pid_marker)
        if pid is not None:
            samples.append({
                "pid": pid,
                "processRole": "runtime_child",
                "pssKb": pss_kb_for_pid(adb_path, serial, pid),
                "cpuTicks": cpu_ticks(adb_path, serial, pid),
                "sampledAt": utc_now(),
            })
        return
    for pid in pid_values(adb_path, serial, package_name):
        pss = pss_kb(adb_path, serial, package_name)
        ticks = cpu_ticks(adb_path, serial, pid)
        samples.append({"pid": pid, "processRole": "binder_provider", "pssKb": pss,
                        "cpuTicks": ticks, "sampledAt": utc_now()})


def device_properties(adb_path: str, serial: str) -> dict:
    def prop(name: str) -> str:
        return adb(adb_path, serial, "shell", "getprop", name).stdout.strip()
    qemu = prop("ro.kernel.qemu") == "1"
    return {
        "serial": serial,
        "type": "emulator" if qemu or serial.startswith("emulator-") else "physical",
        "manufacturer": prop("ro.product.manufacturer"),
        "model": prop("ro.product.model"),
        "device": prop("ro.product.device"),
        "androidRelease": prop("ro.build.version.release"),
        "apiLevel": int(prop("ro.build.version.sdk") or "0"),
        "status": "running",
    }


def await_device_ready(adb_path: str, serial: str, timeout: int = 300) -> dict:
    deadline = time.monotonic() + timeout
    last_boot = "unknown"
    last_package_service = "unknown"
    while time.monotonic() < deadline:
        boot = adb(adb_path, serial, "shell", "getprop", "sys.boot_completed", timeout=15, check=False)
        last_boot = boot.stdout.strip() or "unset"
        package_service = adb(adb_path, serial, "shell", "service", "check", "package", timeout=15, check=False)
        last_package_service = (package_service.stdout or package_service.stderr).strip()
        if boot.returncode == 0 and last_boot == "1" and package_service.returncode == 0 and "found" in last_package_service.lower():
            return {
                "status": "passed",
                "bootCompleted": True,
                "packageManagerService": "ready",
            }
        time.sleep(2)
    raise DeviceTestError(
        f"Android did not finish booting within {timeout}s; "
        f"sys.boot_completed={last_boot}, package service={last_package_service}."
    )


def run_instrumentation(
    adb_path: str,
    serial: str,
    host: dict,
    profile: dict,
    runtime_package: str,
    runtime_id: str,
    network_url: str,
    timeout: int,
) -> tuple[dict, str, list[dict]]:
    test_package = host["testPackage"]
    runner = host["runner"]
    extras = {
        "runtime-package": runtime_package,
        "runtime-id": runtime_id,
        "runtime-model": profile.get("model", "binder_module"),
        "runtime-protocol": str(profile.get("protocolVersion", 2)),
        "runtime-capabilities": ",".join(profile.get("requiredCapabilities", [])),
        "runtime-execute-request-base64": base64.b64encode(
            profile.get("executeRequest", "").encode("utf-8")
        ).decode("ascii"),
        "runtime-execute-field": profile.get("expectedExecuteField", ""),
        "runtime-execute-value": profile.get("expectedExecuteValue", ""),
        "runtime-network-url": network_url,
        "runtime-network-start-request-base64": base64.b64encode(
            profile.get("networkStartRequest", "").encode("utf-8")
        ).decode("ascii"),
        "runtime-network-status": str(profile.get("networkExpectedStatus", 200)),
        "runtime-version": profile.get("runtimeVersion", ""),
        "runtime-abi": profile.get("abi", ""),
        "runtime-executable": profile.get("executableName", ""),
        "runtime-native-library-sha256": profile.get("nativeLibrarySha256", ""),
        "runtime-expected-version-text": profile.get("expectedVersionText", ""),
        "runtime-filesystem-expected-text": profile.get("filesystemExpectedText", ""),
        "runtime-network-body": profile.get("networkExpectedBody", ""),
        "runtime-resource-process-pid-file": profile.get("resourceProcessPidFile", ""),
        "runtime-core-execution-adapter": profile.get("coreExecutionAdapter", ""),
        "runtime-test-scenario": profile.get("runtimeTestScenario", ""),
        "runtime-sqlite-expected-batch-text": profile.get("sqliteExpectedBatchText", ""),
        "runtime-sqlite-expected-failure-exit-code": profile.get("sqliteExpectedFailureExitCode", ""),
        "runtime-asset-name": profile.get("runtimeAssetName", ""),
        "runtime-asset-sha256": profile.get("runtimeAssetSha256", ""),
        "runtime-native-library-hashes-base64": encode_json_argument(profile.get("nativeLibraryHashes", {}))
            if profile.get("nativeLibraryHashes") else "",
        "runtime-network-document-file": profile.get("networkDocumentFile", ""),
        "runtime-network-config-base64": profile.get("networkConfigBase64", ""),
        "runtime-network-config-sha256": profile.get("networkConfigSha256", ""),
        "runtime-bun-javascript-expected-text": profile.get("bunJavaScriptExpectedText", ""),
        "runtime-bun-typescript-expected-text": profile.get("bunTypeScriptExpectedText", ""),
        "runtime-native-command-timeout-seconds": profile.get("nativeCommandTimeoutSeconds", ""),
    }
    for key in ("versionArguments", "filesystemWriteArguments", "filesystemReadArguments",
                "lifecycleArguments", "networkArguments", "sqliteBatchArguments",
                "sqliteReadDatabaseArguments", "sqliteInvalidSqlArguments",
                "pythonImportArguments", "pythonSubprocessArguments", "pythonVenvArguments",
                "bunJavaScriptArguments", "bunTypeScriptArguments"):
        if key in profile:
            extras[f"runtime-{key}"] = encode_json_argument(profile[key])
    instrument_args = ["am", "instrument", "-w", "-r"]
    test_classes = profile.get("instrumentationClasses", [])
    if test_classes:
        instrument_args += ["-e", "class", ",".join(test_classes)]
    for key, value in nonempty_instrumentation_extras(extras).items():
        instrument_args += ["-e", key, value]
    instrument_args.append(f"{test_package}/{runner}")
    command_line = adb_shell_command(adb_path, serial, *instrument_args)
    samples: list[dict] = []
    with tempfile.TemporaryFile(mode="w+t", encoding="utf-8") as output:
        process = subprocess.Popen(command_line, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT, text=True)
        started = time.monotonic()
        next_sample = started
        while process.poll() is None:
            now = time.monotonic()
            if now - started >= timeout:
                adb(adb_path, serial, "shell", "am", "force-stop", test_package, check=False)
                process.kill()
                process.wait(timeout=10)
                output.seek(0)
                raise InstrumentationTimeoutError(timeout, output.read())
            if now >= next_sample:
                sample_resources(
                    adb_path, serial, runtime_package, samples,
                    runtime_model=profile.get("model", "binder_module"),
                    host_package=host["packageName"],
                    child_pid_marker=profile.get("resourceProcessPidFile", ""),
                )
                next_sample = time.monotonic() + 5
            time.sleep(min(1, max(0.1, next_sample - time.monotonic())))
        process.wait()
        sample_resources(
            adb_path, serial, runtime_package, samples,
            runtime_model=profile.get("model", "binder_module"),
            host_package=host["packageName"],
            child_pid_marker=profile.get("resourceProcessPidFile", ""),
        )
        output.seek(0)
        text = output.read()
    tests, fatal = parse_instrumentation(text)
    if process.returncode and fatal is None:
        fatal = f"Instrumentation exited with code {process.returncode}."
    if fatal:
        tests["instrumentationInfrastructure"] = {"status": "failed", "message": fatal}
    return tests, text, samples


def resource_summary(samples: list[dict]) -> dict:
    runtime_child_samples = [sample for sample in samples if sample.get("processRole") == "runtime_child"]
    measured_samples = runtime_child_samples or samples
    pss_values = [sample["pssKb"] for sample in measured_samples if sample.get("pssKb") is not None]
    if not samples or not pss_values:
        return {"status": "untested", "reason": "The runtime process was not observable during instrumentation."}
    cpu_by_pid: dict[str, list[int]] = {}
    for sample in measured_samples:
        if sample.get("cpuTicks") is not None:
            cpu_by_pid.setdefault(str(sample["pid"]), []).append(sample["cpuTicks"])
    cpu_delta_by_pid = {
        pid: max(values) - min(values)
        for pid, values in cpu_by_pid.items()
        if len(values) > 1
    }
    cpu_status = "passed" if cpu_delta_by_pid else "untested"
    return {
        "status": "passed" if cpu_status == "passed" else "partial",
        "pssStatus": "passed",
        "cpuStatus": cpu_status,
        "cpuReason": None if cpu_status == "passed" else
            "No process PID had multiple CPU-time observations during the instrumentation window.",
        "sampleCount": len(samples),
        "peakPssKb": max(pss_values),
        "minimumPssKb": min(pss_values),
        "cpuTimeTicksDelta": sum(cpu_delta_by_pid.values()) if cpu_delta_by_pid else None,
        "cpuTimeTicksDeltaByPid": cpu_delta_by_pid,
        "cpuTimeDeltaScope": "Observed intervals per PID across the complete instrumentation run, not operation-only CPU time.",
        "processScope": "native runtime child process" if runtime_child_samples else "independent Binder provider process",
        "samples": measured_samples,
    }


def blank_checks(profile: dict, status: str) -> dict:
    checks = {key: {"status": status} for key in STATUS_KEYS}
    if profile.get("model", "binder_module") == "code_free_runtime_pack":
        checks["coreExecution"] = {
            "status": "untested",
            "reason": "The actual Core runtime path requires an installed, catalog-trusted runtime APK.",
        }
        checks["discoveryAndHandshake"] = {
            "status": "not_applicable",
            "reason": "Code-free packs do not export a Binder service or perform a Binder handshake.",
        }
        checks["filesystemIsolation"] = {
            "status": "not_applicable",
            "reason": "The native executable runs under the Linkora host UID and intentionally shares host storage access.",
        }
    else:
        checks["coreExecution"] = {
            "status": "not_applicable",
            "reason": "This runtime executes in its independent provider process, not through a Core runtime pack.",
        }
        checks["packDiscoveryAndIntegrity"] = {
            "status": "not_applicable",
            "reason": "This runtime is an independently installed Binder provider, not a code-free pack.",
        }
        checks["filesystemAccess"] = {
            "status": "not_applicable",
            "reason": "Filesystem access is asserted as isolation for this Binder provider.",
        }
        checks["officialPackTrust"] = {
            "status": "not_applicable",
            "reason": "Core release trust inspection applies to code-free runtime packs, not Binder providers.",
        }
    if not profile.get("persistenceScenario") and not profile.get("snapshotPersistence"):
        checks["persistence"] = {"status": "not_applicable", "reason": "No persistence scenario is configured."}
    if not profile.get("networkScenario"):
        checks["networking"] = {"status": "not_applicable", "reason": "This runtime profile has no network scenario."}
    return checks


def test_statuses(test_results: dict, profile: dict, installation: dict, samples: list[dict]) -> dict:
    checks = blank_checks(profile, "not_run")
    checks["apkInstallation"] = installation
    for test_name, result in test_results.items():
        key = TEST_NAMES.get(test_name)
        status = result.get("status")
        if key:
            if key == "coreExecution" and status in {"skipped", "not_applicable"}:
                if test_status_priority("untested") >= test_status_priority(checks[key].get("status")):
                    checks[key] = {
                        "status": "untested",
                        "reason": result.get("reason") or result.get("stack") or result.get("stream") or
                            "Core execution was not run because the installed runtime is not an exact catalog-trusted release APK.",
                    }
            elif status in {"skipped", "not_applicable"}:
                if checks[key].get("status") == "not_run":
                    checks[key] = {
                        **result,
                        "status": "skipped" if status == "skipped" else "not_applicable",
                    }
            elif test_status_priority(status) > test_status_priority(checks[key].get("status")):
                checks[key] = result
        elif test_name == "instrumentationInfrastructure":
            checks["instrumentation"] = result
    real_tests = {
        name: result for name, result in test_results.items()
        if name != "instrumentationInfrastructure"
    }
    passed_tests = sorted(
        name for name, result in real_tests.items()
        if result.get("status") == "passed"
    )
    skipped_tests = [
        {
            "test": name,
            "class": result.get("class"),
            "status": "skipped",
            "statusCode": result.get("statusCode"),
            "skipKind": result.get("skipKind"),
            "reason": result.get("reason") or result.get("stack") or result.get("stream") or None,
        }
        for name, result in sorted(real_tests.items())
        if result.get("status") in {"skipped", "not_applicable"}
    ]
    failed_tests = sorted(
        name for name, result in real_tests.items()
        if result.get("status") == "failed"
    )
    per_test_results = {
        name: {
            "status": "skipped" if result.get("status") == "not_applicable" else result.get("status"),
            "class": result.get("class"),
            "statusCode": result.get("statusCode"),
            **(
                {"skipKind": result.get("skipKind")}
                if result.get("skipKind") is not None else {}
            ),
            **(
                {"reason": result.get("reason") or result.get("stack")}
                if result.get("status") in {"skipped", "not_applicable"}
                and (result.get("reason") or result.get("stack")) else {}
            ),
        }
        for name, result in sorted(real_tests.items())
    }
    if checks["instrumentation"]["status"] == "not_run":
        total_count = len(real_tests)
        passed_count = len(passed_tests)
        skipped_count = len(skipped_tests)
        failed_count = len(failed_tests)
        executed_count = passed_count + failed_count
        if failed_tests:
            instrumentation_status = "failed"
        elif total_count == 0:
            instrumentation_status = "not_run"
        elif passed_count == 0 and skipped_count > 0:
            instrumentation_status = "skipped"
        elif skipped_count > 0:
            instrumentation_status = "partial"
        else:
            instrumentation_status = "passed"
        checks["instrumentation"] = {
            "status": instrumentation_status,
            "totalTestCount": total_count,
            "completedTestCount": executed_count,
            "passedTestCount": passed_count,
            "skippedTestCount": skipped_count,
            "failedTestCount": failed_count,
            "passedTests": passed_tests,
            "skippedTests": skipped_tests,
            "failedTests": failed_tests,
            "testResults": per_test_results,
        }
    checks["resourceConsumption"] = resource_summary(samples)
    return checks


def test_status_priority(status: str | None) -> int:
    return {
        "not_run": 0,
        "not_applicable": 1,
        "skipped": 2,
        "untested": 2,
        "partial": 3,
        "passed": 4,
        "failed": 5,
    }.get(status or "", 0)


def select_devices(online: list[dict], unavailable: list[dict], requested: list[str]) -> tuple[list[str], str | None]:
    if requested:
        available = {device["serial"] for device in online}
        missing = [serial for serial in requested if serial not in available]
        return ([serial for serial in requested if serial in available],
                f"Requested ADB serial(s) are not online: {', '.join(missing)}" if missing else None)
    if len(online) == 1:
        return [online[0]["serial"]], None
    if not online:
        return [], "No online ADB emulator or physical device is connected."
    return [], "Multiple ADB devices are online; pass --serial for each target to run explicitly."


def run_device(
    adb_path: str,
    serial: str,
    aapt: str,
    host: dict,
    runtime: dict,
    profile: dict,
    args: argparse.Namespace,
    output_dir: Path,
) -> dict:
    readiness = await_device_ready(adb_path, serial)
    device = device_properties(adb_path, serial)
    device["readiness"] = readiness
    device.update({"status": "failed", "checks": blank_checks(profile, "not_run"), "logs": {}})
    backups = Path(tempfile.mkdtemp(prefix="linkora-runtime-device-backup-"))
    install_actions: list[tuple[str, dict]] = []
    stage = "apkInstallation"
    try:
        host_apk = ROOT / host["apk"]
        runtime_apk = Path(args.apk).resolve() if args.apk else ROOT / profile["apk"]
        test_apk = ROOT / host["testApk"]
        for path in (host_apk, runtime_apk, test_apk):
            if not path.is_file():
                raise DeviceTestError(f"Required APK is missing: {path}; build it or remove --no-build.")
        host_metadata = apk_metadata(aapt, host_apk)
        runtime_metadata = apk_metadata(aapt, runtime_apk)
        validate_required_apk_entries(runtime_apk, profile.get("requiredApkEntries", []))
        test_profile = profile
        if profile.get("nativeLibrarySha256FromApk") is True:
            test_profile = {
                **profile,
                "nativeLibrarySha256": packaged_native_sha256(
                    runtime_apk, profile.get("abi", ""), profile["executableName"]
                ),
            }
        if profile.get("nativeLibraryHashesFromApk") is True:
            test_profile = {
                **test_profile,
                "nativeLibraryHashes": packaged_native_library_hashes(
                    runtime_apk, profile.get("abi", "")
                ),
            }
        if profile.get("runtimeAssetSha256FromApk") is True:
            test_profile = {
                **test_profile,
                "runtimeAssetSha256": packaged_asset_sha256(
                    runtime_apk, profile["runtimeAssetName"]
                ),
            }
        if profile.get("networkConfigSha256FromApk") is True:
            asset_name = profile.get("networkConfigAssetName", "")
            asset_bytes = packaged_asset_bytes(runtime_apk, asset_name)
            test_profile = {
                **test_profile,
                "networkConfigSha256": hashlib.sha256(asset_bytes).hexdigest(),
                "networkConfigBase64": base64.b64encode(asset_bytes).decode("ascii"),
            }
        test_metadata = apk_metadata(aapt, test_apk)
        for metadata, expected in (
            (host_metadata, host["packageName"]),
            (runtime_metadata, profile["packageName"]),
            (test_metadata, host["testPackage"]),
        ):
            if metadata["packageName"] != expected:
                raise DeviceTestError(f"APK package identity mismatch: expected {expected}, got {metadata['packageName']}.")
        device["runtimeArtifact"] = runtime_metadata
        device["hostArtifact"] = host_metadata
        device["runtimeModel"] = profile.get("model", "binder_module")
        device["executionBoundary"] = (
            "The runtime is a code-free APK package; Core launches its native executable as a child under the host UID."
            if profile.get("model") == "code_free_runtime_pack" else
            "The runtime implementation runs in its independent Android package process and is called over Binder."
        )

        host_install = install_guarded(
            adb_path, serial, host_apk, host_metadata, backups,
            replace_and_restore=args.replace_and_restore,
        )
        install_actions.append((host["packageName"], host_install))
        runtime_install = install_guarded(
            adb_path, serial, runtime_apk, runtime_metadata, backups,
            replace_and_restore=args.replace_and_restore,
        )
        install_actions.append((profile["packageName"], runtime_install))
        test_install = install_guarded(
            adb_path, serial, test_apk, test_metadata, backups,
            replace_and_restore=True, is_test_apk=True,
        )
        install_actions.append((host["testPackage"], test_install))

        device["checks"]["apkInstallation"] = {
            "status": "passed",
            "hostAction": host_install["action"],
            "runtimeAction": runtime_install["action"],
            "runtimePackage": profile["packageName"],
            "runtimeVersionCode": runtime_metadata["versionCode"],
            "runtimeVersionName": runtime_metadata["versionName"],
        }
        device["checks"]["upgrade"] = {
            "status": runtime_install.get("upgradeStatus", "not_applicable"),
            "reason": "A version upgrade is only exercised when replacing a different installed runtime with a higher versionCode."
            if "upgradeStatus" not in runtime_install else None,
            "previousVersionCode": runtime_install.get("previousVersionCode"),
            "candidateVersionCode": runtime_install.get("candidateVersionCode"),
        }

        stage = "instrumentation"
        test_results, test_output, samples = run_instrumentation(
            adb_path,
            serial,
            host,
            test_profile,
            profile["packageName"],
            runtime["runtimeId"],
            args.network_url or profile.get("networkUrl", ""),
            args.instrumentation_timeout,
        )
        device["checks"].update(test_statuses(test_results, test_profile, device["checks"]["apkInstallation"], samples))
        device["checks"]["upgrade"] = {
            "status": runtime_install.get("upgradeStatus", "not_applicable"),
            "reason": "A version upgrade is only exercised when replacing a different installed runtime with a higher versionCode."
            if "upgradeStatus" not in runtime_install else None,
            "previousVersionCode": runtime_install.get("previousVersionCode"),
            "candidateVersionCode": runtime_install.get("candidateVersionCode"),
        }
        device["logs"]["instrumentation"] = test_output[-30000:]
        failures = [key for key, result in device["checks"].items() if result.get("status") == "failed"]
        incomplete = [key for key, result in device["checks"].items()
                      if result.get("status") in {"not_run", "untested", "partial", "skipped"}]
        device["status"] = "failed" if failures else "partial" if incomplete else "passed"
        device["failureCount"] = len(failures)
        device["incompleteChecks"] = incomplete
        device["failures"] = failures
    except (DeviceTestError, OSError, subprocess.TimeoutExpired, ValueError) as error:
        device["error"] = str(error)
        device["checks"][stage] = {"status": "failed", "reason": str(error)}
        if isinstance(error, InstrumentationTimeoutError):
            device["logs"]["instrumentation"] = error.output[-30000:]
        device["status"] = "failed"
    finally:
        restoration_errors = []
        for package_name, result in reversed(install_actions):
            try:
                outcome = restore_or_remove(
                    adb_path, serial, package_name, result,
                    keep_new=args.keep_new_installs,
                )
                device.setdefault("cleanup", {})[package_name] = outcome
            except (DeviceTestError, OSError, subprocess.TimeoutExpired) as error:
                restoration_errors.append(str(error))
        if restoration_errors:
            device["status"] = "failed"
            device["cleanupErrors"] = restoration_errors
            device["backupDirectory"] = str(backups)
        else:
            shutil.rmtree(backups, ignore_errors=True)
    return device


def build_artifacts(profile: dict, host: dict | None = None) -> dict:
    if host is None:
        host = load_config()["host"]
    runtime_task = profile.get("buildTask")
    candidate_runtime = profile.get("candidateBuildRuntime")
    if not runtime_task or (not candidate_runtime and not re.fullmatch(r":[A-Za-z0-9:_-]+", runtime_task)):
        raise DeviceTestError("Each runtime profile must define a valid Gradle buildTask.")
    qa_tasks = host.get("buildTasks", [":app:assembleQa", ":app:assembleQaAndroidTest"])
    tasks = qa_tasks if candidate_runtime else [*qa_tasks, runtime_task]
    qa_result = command([str(ROOT / "gradlew"), "--no-daemon", *tasks], timeout=1800, check=False)
    qa_log = qa_result.stdout + qa_result.stderr
    if qa_result.returncode:
        return {
            "status": "failed", "tasks": tasks, "exitCode": qa_result.returncode,
            "logTail": qa_log[-12000:],
        }
    if not candidate_runtime:
        return {"status": "passed", "tasks": tasks, "exitCode": 0, "logTail": qa_log[-12000:]}
    if candidate_runtime not in {"node", "php", "sqlite", "python", "nginx", "valkey", "go", "openjdk", "bun"}:
        raise DeviceTestError(f"Unsupported runtime candidate pipeline: {candidate_runtime!r}.")
    build_config = json.loads((ROOT / "runtime-build-config.json").read_text(encoding="utf-8"))
    runtime_config = build_config["runtimes"][candidate_runtime]
    build_timeout = int(runtime_config["ciTimeoutMinutes"]) * 60
    with tempfile.TemporaryDirectory(prefix=f"linkora-{candidate_runtime}-candidate-stage-") as directory:
        stage_file = Path(directory) / "candidate-stages.txt"
        env = os.environ.copy()
        env["LINKORA_CI_STAGE_FILE"] = str(stage_file)
        candidate_result = command(
            ["bash", str(ROOT / "scripts/build-runtime-candidate.sh"), candidate_runtime],
            timeout=build_timeout,
            check=False,
            env=env,
        )
        candidate_log = candidate_result.stdout + candidate_result.stderr
        stages = stage_file.read_text(encoding="utf-8").splitlines() if stage_file.is_file() else []
    is_verified_binary = runtime_config.get("buildMethod") == "verified-upstream-binary"
    device_qa_task = runtime_config.get("deviceQaGradleTask")
    device_qa_packaging = (
        "passed" if "device-qa-apk-packaging-pass" in stages else
        "failed" if device_qa_task and candidate_result.returncode == 0 else
        "not_run" if device_qa_task else "not_applicable"
    )
    device_qa_verification = (
        "passed" if "device-qa-apk-verification-pass" in stages else
        "failed" if device_qa_task and candidate_result.returncode == 0 else
        "not_run" if device_qa_task else "not_applicable"
    )
    candidate_status = "passed" if candidate_result.returncode == 0 and device_qa_packaging != "failed" and device_qa_verification != "failed" else "failed"
    return {
        "status": candidate_status,
        "tasks": tasks,
        "exitCode": candidate_result.returncode,
        "logTail": (qa_log + "\n" + candidate_log)[-12000:],
        "candidatePipeline": {
            "runtime": candidate_runtime,
            "status": candidate_status,
            "stages": stages,
            "nativeCompilation": (
                "passed" if "native-build-pass" in stages else
                "not_performed" if is_verified_binary and "native-source-compilation-not-performed" in stages else
                "failed"
            ),
            "upstreamArtifactVerification": (
                "passed" if "upstream-artifact-verification-pass" in stages else
                "failed" if is_verified_binary else "not_applicable"
            ),
            "apkPackaging": "passed" if "apk-packaging-pass" in stages else "not_run",
            "apkVerification": "passed" if "apk-verification-pass" in stages else "not_run",
            "regressionTests": "passed" if "regression-tests-pass" in stages else "not_run",
            "deviceVariantTask": device_qa_task,
            "deviceVariantPackaging": device_qa_packaging,
            "deviceVariantVerification": device_qa_verification,
        },
    }


def write_report(path: Path, report: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, default=DEFAULT_CONFIG)
    parser.add_argument("--profile", default="snapshot")
    parser.add_argument("--apk", type=Path, help="Override the profile's runtime candidate APK.")
    parser.add_argument("--serial", action="append", default=[], help="ADB serial; repeat to test a device matrix.")
    parser.add_argument("--expected-device", action="append", default=[], help="Matrix label to record as untested when not connected.")
    parser.add_argument("--network-url", default="", help="Runtime-owned endpoint to probe after its configured start request.")
    parser.add_argument("--replace-and-restore", action="store_true", help="Temporarily replace a different installed APK only when signer matches; restore original afterward.")
    parser.add_argument("--keep-new-installs", action="store_true", help="Leave packages newly installed by this test on the device.")
    parser.add_argument("--no-build", action="store_true", help="Use already-built APKs instead of building QA artifacts.")
    parser.add_argument("--instrumentation-timeout", type=int, default=1200)
    parser.add_argument("--output", type=Path, default=DEFAULT_REPORT)
    args = parser.parse_args()

    report = {
        "schemaVersion": 1,
        "generatedAt": utc_now(),
        "framework": "Linkora Runtime Device Tests",
        "build": {"status": "not_run"},
        "profile": args.profile,
        "runtimeModel": None,
        "devices": [],
        "untestedMatrixTargets": [],
        "summary": {"passedDevices": 0, "failedDevices": 0, "untestedDevices": 0},
        "policy": {
            "productionPackagesAreNeverUninstalled": True,
            "differentInstalledRuntimeIsNotReplacedWithoutOptIn": True,
            "originalApksAreRestoredAfterOptInReplacement": True,
            "devicePassRequiresActualInstrumentation": True,
        },
    }
    try:
        config = load_config(args.config)
        if args.profile not in config["profiles"]:
            raise DeviceTestError(f"Unknown runtime test profile: {args.profile}")
        profile = config["profiles"][args.profile]
        report["runtimeModel"] = profile.get("model", "binder_module")
        report["architectureBoundary"] = (
            "Independent APK and UID for the installed pack; Core launches the pack's native executable under the host UID."
            if report["runtimeModel"] == "code_free_runtime_pack" else
            "Independent APK, UID, process, and Binder service; Core calls the provider through the module contract."
        )
        host = config["host"]
        runtime = {**profile, "runtimeId": profile["runtimeId"]}
        if not args.no_build:
            report["build"] = build_artifacts(profile, host)
            if report["build"]["status"] != "passed":
                raise DeviceTestError("QA host, instrumentation, or runtime APK build failed.")
        else:
            report["build"] = {"status": "not_run", "reason": "--no-build selected; using existing artifacts."}

        test_apk = ROOT / host["testApk"]
        validate_instrumentation_apk(test_apk, profile.get("instrumentationClasses", []))
        report["instrumentationArtifact"] = {
            "status": "passed",
            "path": str(test_apk.resolve()),
            "sha256": sha256_file(test_apk),
            "verifiedClasses": profile.get("instrumentationClasses", []),
        }

        adb_path = find_adb()
        online, unavailable = list_devices(adb_path)
        report["adb"] = {"path": adb_path, "onlineDeviceCount": len(online)}
        for device in unavailable:
            report["devices"].append({
                "serial": device["serial"], "type": "unknown", "status": "untested",
                "reason": f"ADB device state is {device['state']}.", "checks": blank_checks(profile, "untested"),
            })
        for label in args.expected_device:
            report["untestedMatrixTargets"].append({
                "label": label, "status": "untested", "reason": "No connected ADB serial was assigned to this expected matrix target.",
            })
        online_serials = {device["serial"] for device in online}
        for serial in args.serial:
            if serial not in online_serials:
                report["devices"].append({
                    "serial": serial, "type": "unknown", "status": "untested",
                    "reason": "Requested ADB serial is not connected and online.",
                    "checks": blank_checks(profile, "untested"),
                })
        selected, selection_error = select_devices(online, unavailable, args.serial)
        if selection_error and not selected:
            if len(online) == 0:
                report["devices"].append({
                    "serial": None, "type": "unknown", "status": "untested", "reason": selection_error,
                    "checks": blank_checks(profile, "untested"),
                })
            else:
                for item in online:
                    report["devices"].append({
                        "serial": item["serial"], "type": "emulator" if item["serial"].startswith("emulator-") else "physical",
                        "status": "untested", "reason": selection_error,
                        "checks": blank_checks(profile, "untested"),
                    })
        if selected:
            aapt = find_sdk_tool("aapt")
            for serial in selected:
                result = run_device(adb_path, serial, aapt, host, runtime, profile, args, args.output.parent / "backups")
                report["devices"].append(result)
        report["summary"] = {
            "passedDevices": sum(item["status"] == "passed" for item in report["devices"]),
            "failedDevices": sum(item["status"] == "failed" for item in report["devices"]),
            "partialDevices": sum(item["status"] == "partial" for item in report["devices"]),
            "untestedDevices": sum(item["status"] == "untested" for item in report["devices"])
                + len(report["untestedMatrixTargets"]),
        }
        report["overall"] = (
            "failed" if report["summary"]["failedDevices"] else
            "untested" if not report["devices"] or report["summary"]["passedDevices"] == 0 and report["summary"]["partialDevices"] == 0 else
            "partial" if report["summary"]["partialDevices"] or report["summary"]["untestedDevices"] else "passed"
        )
        report["deviceValidation"] = "performed" if report["summary"]["passedDevices"] or report["summary"]["failedDevices"] else "not performed"
        write_report(args.output, report)
        print(json.dumps({"report": str(args.output.resolve()), "overall": report["overall"], "summary": report["summary"]}, sort_keys=True))
        if report["summary"]["failedDevices"]:
            return 1
        if report["summary"]["passedDevices"] == 0 and report["summary"]["partialDevices"] == 0:
            return 3
        if report["summary"]["partialDevices"] or report["summary"]["untestedDevices"]:
            return 4
        return 0
    except (DeviceTestError, OSError, ValueError, json.JSONDecodeError, subprocess.TimeoutExpired) as error:
        report["overall"] = "failed"
        report["error"] = str(error)
        report["deviceValidation"] = "not performed"
        write_report(args.output, report)
        print(json.dumps({"report": str(args.output.resolve()), "overall": "failed", "error": str(error)}), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
