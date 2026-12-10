#!/usr/bin/env python3
"""Read and validate the runtime build manifest."""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
CONFIG_PATH = ROOT / "runtime-build-config.json"
SHA256_RE = re.compile(r"^[a-f0-9]{64}$")
VERSION_RE = re.compile(r"^\d+(?:\.\d+){1,3}$")
IDENTITY_RE = re.compile(r'^\s*applicationId\s*=\s*"([^"]+)"', re.MULTILINE)


def load_config(path: Path = CONFIG_PATH) -> dict:
    config = json.loads(path.read_text(encoding="utf-8"))
    validate_config(config, path.parent)
    return config


def validate_config(config: dict, root: Path = ROOT) -> None:
    if config.get("schemaVersion") != 1:
        raise ValueError("unsupported runtime build config schema")
    runtimes = config.get("runtimes")
    if not isinstance(runtimes, dict) or not runtimes:
        raise ValueError("runtimes must be a non-empty object")
    ci_policy = config.get("ciPolicy", {})
    if int(ci_policy.get("maxParallelRuntimeBuilds", 0)) < 1:
        raise ValueError("ciPolicy.maxParallelRuntimeBuilds must be positive")
    if not 1 <= int(ci_policy.get("maximumWorkflowAttempts", 0)) <= 2:
        raise ValueError("CI policy must allow one initial run and at most one manual rerun")
    if int(ci_policy.get("automaticRetries", -1)) != 0:
        raise ValueError("automatic candidate retries are prohibited")
    if ci_policy.get("candidateBuildsAreProductionReleases") is not False:
        raise ValueError("candidate builds must never be treated as production releases")

    for runtime_id, runtime in runtimes.items():
        version = runtime.get("version", "")
        if not VERSION_RE.fullmatch(version):
            raise ValueError(f"{runtime_id}: version must be a stable numeric release")
        series = runtime.get("supportedSeries", "")
        if not series or series != ".".join(version.split(".")[: len(series.split("."))]):
            raise ValueError(f"{runtime_id}: current version is outside supportedSeries")
        if not runtime.get("packageName", "").startswith("top.linkora.runtime."):
            raise ValueError(f"{runtime_id}: unexpected package identity")
        release_policy = runtime.get("releasePolicy", {})
        if release_policy.get("channel") not in {"stable-and-security", "lts"}:
            raise ValueError(f"{runtime_id}: unsupported release channel")
        for upgrade_key in ("allowMajorUpgrade", "allowMinorUpgrade", "allowPatchUpgrade"):
            if not isinstance(release_policy.get(upgrade_key), bool):
                raise ValueError(f"{runtime_id}: releasePolicy.{upgrade_key} must be boolean")
        if release_policy.get("allowPatchUpgrade") is not True:
            raise ValueError(f"{runtime_id}: automated release policy must explicitly allow patch upgrades")
        if release_policy.get("validationStatus") not in {"validated", "unvalidated"}:
            raise ValueError(f"{runtime_id}: validationStatus must be validated or unvalidated")
        if int(runtime.get("ciTimeoutMinutes", 0)) < 30:
            raise ValueError(f"{runtime_id}: CI timeout must be at least 30 minutes")
        verification = runtime.get("releaseVerification", {})
        if verification.get("kind") not in {
            "php-official-release-api",
            "node-signed-shasums",
            "sqlite-official-download-page",
            "python-sigstore",
            "nginx-openpgp-signature",
            "postgresql-official-sha256-sidecar",
            "valkey-github-signed-commit",
            "go-official-downloads-json",
            "openjdk-jdk17u-github-tags",
            "bun-openpgp-shasums",
        }:
            raise ValueError(f"{runtime_id}: unsupported upstream release verification")
        if verification["kind"] == "node-signed-shasums":
            for key in ("indexUrl", "checksumsUrl", "keyringUrl"):
                if not verification.get(key, "").startswith("https://"):
                    raise ValueError(f"{runtime_id}: Node release verification URL must use HTTPS")
            if not SHA256_RE.fullmatch(verification.get("keyringSha256", "")):
                raise ValueError(f"{runtime_id}: Node release keyring digest is invalid")
            fingerprints = verification.get("trustedPrimaryFingerprints", [])
            if not fingerprints or any(not re.fullmatch(r"[A-F0-9]{40}", value) for value in fingerprints):
                raise ValueError(f"{runtime_id}: Node signer fingerprints are invalid")
        elif verification["kind"] == "php-official-release-api":
            if not verification.get("indexUrl", "").startswith("https://www.php.net/releases/"):
                raise ValueError(f"{runtime_id}: PHP release metadata must use the official HTTPS release API")
        elif verification["kind"] == "sqlite-official-download-page":
            if verification.get("indexUrl") != "https://www.sqlite.org/download.html":
                raise ValueError(f"{runtime_id}: SQLite archive hashes must come from the official download page")
            if verification.get("changesUrl") != "https://www.sqlite.org/changes.html":
                raise ValueError(f"{runtime_id}: SQLite release notes must come from the official changes page")
        elif verification["kind"] == "python-sigstore":
            if verification.get("indexUrl") != "https://www.python.org/downloads/source/":
                raise ValueError(f"{runtime_id}: Python release metadata must use Python.org")
            if not verification.get("releasePageUrl", "").startswith(
                "https://www.python.org/downloads/release/python-"
            ):
                raise ValueError(f"{runtime_id}: Python release page must use Python.org HTTPS")
            if not verification.get("sigstoreIdentity", "").endswith("@python.org"):
                raise ValueError(f"{runtime_id}: Python Sigstore identity must be a Python.org account")
            if verification.get("sigstoreIssuer") != "https://github.com/login/oauth":
                raise ValueError(f"{runtime_id}: Python Sigstore OIDC issuer is not the pinned GitHub issuer")
            if not re.fullmatch(r"\d+\.\d+\.\d+", verification.get("sigstoreVersion", "")):
                raise ValueError(f"{runtime_id}: Python Sigstore CLI version must be pinned")
        elif verification["kind"] == "nginx-openpgp-signature":
            if verification.get("indexUrl") != "https://nginx.org/en/download.html":
                raise ValueError(f"{runtime_id}: NGINX release metadata must use nginx.org")
            if not verification.get("signingKeyUrl", "").startswith("https://nginx.org/keys/"):
                raise ValueError(f"{runtime_id}: NGINX signing key must be downloaded over HTTPS from nginx.org")
            if not re.fullmatch(r"[A-F0-9]{40}", verification.get("signingFingerprint", "")):
                raise ValueError(f"{runtime_id}: NGINX signer fingerprint is invalid")
            trusted_keys = verification.get("trustedSigningKeys")
            if trusted_keys is not None:
                if not isinstance(trusted_keys, list) or not trusted_keys:
                    raise ValueError(f"{runtime_id}: NGINX trustedSigningKeys must be a non-empty list")
                for entry in trusted_keys:
                    if not isinstance(entry, dict) or not entry.get("url", "").startswith("https://nginx.org/keys/"):
                        raise ValueError(f"{runtime_id}: NGINX trusted signing key must use https://nginx.org/keys/")
                    if not re.fullmatch(r"[A-F0-9]{40}", entry.get("fingerprint", "")):
                        raise ValueError(f"{runtime_id}: NGINX trusted signer fingerprint is invalid")
        elif verification["kind"] == "postgresql-official-sha256-sidecar":
            if verification.get("indexUrl") != "https://www.postgresql.org/ftp/source/":
                raise ValueError(f"{runtime_id}: PostgreSQL release metadata must use postgresql.org")
            if not verification.get("archiveSha256Url", "").startswith(
                "https://ftp.postgresql.org/pub/source/v"
            ):
                raise ValueError(f"{runtime_id}: PostgreSQL checksum sidecar must use the official HTTPS archive host")
        elif verification["kind"] == "valkey-github-signed-commit":
            if verification.get("repositoryUrl") != "https://github.com/valkey-io/valkey.git":
                raise ValueError(f"{runtime_id}: Valkey source must use the official upstream repository")
            for key in ("releaseApiUrl", "commitApiUrl"):
                if not verification.get(key, "").startswith("https://api.github.com/repos/valkey-io/valkey/"):
                    raise ValueError(f"{runtime_id}: GitHub release metadata URL is not the official HTTPS API")
            if verification.get("signingKeyUrl") != "https://github.com/web-flow.gpg":
                raise ValueError(f"{runtime_id}: Valkey signing key URL is not pinned to GitHub web-flow")
            if not re.fullmatch(r"[A-F0-9]{16}", verification.get("signingKeyId", "")):
                raise ValueError(f"{runtime_id}: Valkey signing key ID is invalid")
            if not re.fullmatch(r"[A-F0-9]{40}", verification.get("trustedPrimaryFingerprint", "")):
                raise ValueError(f"{runtime_id}: Valkey primary signer fingerprint is invalid")
        elif verification["kind"] == "go-official-downloads-json":
            if verification.get("indexUrl") != "https://go.dev/dl/?mode=json":
                raise ValueError(f"{runtime_id}: Go release metadata must use the official downloads JSON")
            if verification.get("releaseNotesUrl") != "https://go.dev/doc/devel/release":
                raise ValueError(f"{runtime_id}: Go release notes must use go.dev")
            toolchain = runtime.get("buildToolchain", {})
            if toolchain.get("compilerPath") != "bin/go":
                raise ValueError(f"{runtime_id}: Go host compiler path must be bin/go")
            if not toolchain.get("url", "").startswith("https://go.dev/dl/"):
                raise ValueError(f"{runtime_id}: Go host toolchain must use go.dev HTTPS")
            if not SHA256_RE.fullmatch(toolchain.get("sha256", "")):
                raise ValueError(f"{runtime_id}: Go host toolchain SHA-256 is invalid")
            build = runtime.get("build", {})
            if build != {"goos": "android", "goarch": "arm64", "goarm64": "v8.0", "cgoEnabled": False}:
                raise ValueError(f"{runtime_id}: unsupported Go cross-build configuration")
        elif verification["kind"] == "openjdk-jdk17u-github-tags":
            if verification.get("repositoryUrl") != "https://github.com/openjdk/jdk17u.git":
                raise ValueError(f"{runtime_id}: OpenJDK source must use the official jdk17u repository")
            for key, prefix in (
                ("tagsApiUrl", "https://api.github.com/repos/openjdk/jdk17u/tags"),
                ("tagApiUrl", "https://api.github.com/repos/openjdk/jdk17u/git/ref/tags/"),
                ("tagObjectApiUrl", "https://api.github.com/repos/openjdk/jdk17u/git/tags/"),
                ("commitApiUrl", "https://api.github.com/repos/openjdk/jdk17u/commits/"),
            ):
                if not verification.get(key, "").startswith(prefix):
                    raise ValueError(f"{runtime_id}: OpenJDK {key} must use the official GitHub HTTPS API")
            if verification.get("releaseNotesUrl") != "https://www.oracle.com/java/technologies/javase/17all-relnotes.html":
                raise ValueError(f"{runtime_id}: OpenJDK release notes must use Oracle's JDK 17 release notes")
            if verification.get("tagSignature") != "unsigned":
                raise ValueError(f"{runtime_id}: OpenJDK tag signature status must be stated explicitly")
        elif verification["kind"] == "bun-openpgp-shasums":
            if runtime_id != "bun" or runtime.get("buildMethod") != "verified-upstream-binary":
                raise ValueError("Bun must use the explicitly verified upstream Android binary build method")
            if verification.get("releaseUrl") != "https://github.com/oven-sh/bun/releases/download/bun-v{version}":
                raise ValueError("Bun release metadata must use official oven-sh release assets")
            if verification.get("checksumsAsset") != "SHASUMS256.txt.asc":
                raise ValueError("Bun must verify the signed upstream SHASUMS256 asset")
            if verification.get("assetName") != "bun-linux-aarch64-android.zip":
                raise ValueError("Bun must use the upstream Android ARM64 release artifact")
            if verification.get("signingFingerprint") != "F3DCC08A8572C0749B3E18888EAB4D40A7B22B59":
                raise ValueError("Bun checksum signer fingerprint is not the pinned upstream key")
            key_path = root / verification.get("signingKeyPath", "")
            if not key_path.is_file() or not SHA256_RE.fullmatch(verification.get("signingKeySha256", "")):
                raise ValueError("Bun release public key is missing or its SHA-256 is invalid")
            if hashlib.sha256(key_path.read_bytes()).hexdigest() != verification["signingKeySha256"]:
                raise ValueError("Bun release public key digest does not match the pinned upstream key")
            license_path = root / verification.get("licensePath", "")
            if not license_path.is_file() or not SHA256_RE.fullmatch(verification.get("licenseSha256", "")):
                raise ValueError("Bun license notice is missing or its SHA-256 is invalid")
            if hashlib.sha256(license_path.read_bytes()).hexdigest() != verification["licenseSha256"]:
                raise ValueError("Bun license notice digest does not match the pinned upstream notice")
            expected_url = f"{verification['releaseUrl'].replace('{version}', version)}/{verification['assetName']}"
            if runtime.get("source", {}).get("url") != expected_url:
                raise ValueError("Bun Android artifact URL must match the pinned official release tag")
            if not re.fullmatch(r"[0-9a-f]{40}", runtime.get("source", {}).get("commit", "")) or not re.fullmatch(
                r"[0-9a-f]{40}", runtime.get("source", {}).get("tree", "")
            ):
                raise ValueError("Bun source tag commit and tree must be pinned")
        gradle_project_dir = runtime.get("gradleProjectDir")
        gradle_task = str(runtime.get("gradleTask", ""))
        if gradle_project_dir:
            module_dir = gradle_project_dir
        elif gradle_task.startswith(":") and ":" in gradle_task[1:]:
            module_dir = gradle_task.split(":")[1]
        else:
            module_dir = f"runtime-{runtime_id}"
        build_file = root / module_dir / "build.gradle.kts"
        build_text = build_file.read_text(encoding="utf-8")
        identity = IDENTITY_RE.search(build_text)
        if identity is None or identity.group(1) != runtime["packageName"]:
            raise ValueError(f"{runtime_id}: manifest package identity does not match its APK")
        if int(runtime.get("apkVersionCode", 0)) < 1:
            raise ValueError(f"{runtime_id}: APK version code must be positive")
        if "apkVersionName" in runtime and not isinstance(runtime["apkVersionName"], str):
            raise ValueError(f"{runtime_id}: APK version name must be a string")
        source = runtime.get("source", {})
        source_digest = source.get("sha256") or source.get("sha3_256", "")
        if not SHA256_RE.fullmatch(source_digest):
            raise ValueError(f"{runtime_id}: source digest is invalid")
        if verification["kind"] == "sqlite-official-download-page" and not source.get("sha3_256"):
            raise ValueError(f"{runtime_id}: SQLite sources must use the official SHA3-256 digest")
        if verification["kind"] == "valkey-github-signed-commit":
            if not re.fullmatch(r"[0-9a-f]{40}", source.get("commit", "")):
                raise ValueError(f"{runtime_id}: Valkey source commit pin is invalid")
            if not re.fullmatch(r"[0-9a-f]{40}", source.get("tree", "")):
                raise ValueError(f"{runtime_id}: Valkey source tree pin is invalid")
        if verification["kind"] == "python-sigstore":
            if not source.get("sigstoreUrl", "").startswith("https://www.python.org/ftp/python/"):
                raise ValueError(f"{runtime_id}: Python Sigstore bundle must come from Python.org HTTPS")
            if not SHA256_RE.fullmatch(source.get("sigstoreSha256", "")):
                raise ValueError(f"{runtime_id}: Python Sigstore bundle digest is invalid")
            dependencies = runtime.get("androidSourceDependencies", [])
            if not dependencies:
                raise ValueError(f"{runtime_id}: Android cross-build dependencies must be pinned")
            names = set()
            for dependency in dependencies:
                name = dependency.get("name", "")
                if not name or Path(name).name != name or name in names:
                    raise ValueError(f"{runtime_id}: Android dependency archive name is missing or duplicated")
                names.add(name)
                if not dependency.get("url", "").startswith("https://"):
                    raise ValueError(f"{runtime_id}: Android dependency URL must use HTTPS")
                if not SHA256_RE.fullmatch(dependency.get("sha256", "")):
                    raise ValueError(f"{runtime_id}: Android dependency digest is invalid for {name}")
        if verification["kind"] == "nginx-openpgp-signature":
            if not source.get("signatureUrl", "").startswith("https://nginx.org/download/"):
                raise ValueError(f"{runtime_id}: NGINX archive signature must come from nginx.org over HTTPS")
        if verification["kind"] != "sqlite-official-download-page" and not source.get("sha256"):
            raise ValueError(f"{runtime_id}: source SHA-256 is required")
        if not source.get("url", "").startswith("https://"):
            raise ValueError(f"{runtime_id}: source URL must use HTTPS")
        if verification["kind"] == "go-official-downloads-json":
            if source.get("url") != "https://go.dev/dl/go{version}.src.tar.gz":
                raise ValueError(f"{runtime_id}: Go source archive URL template must use go.dev")
            if runtime.get("buildToolchain", {}).get("url") != "https://go.dev/dl/go{version}.linux-amd64.tar.gz":
                raise ValueError(f"{runtime_id}: Go compiler archive URL template must use go.dev")
        if verification["kind"] == "openjdk-jdk17u-github-tags":
            for field in ("commit", "tree"):
                if not re.fullmatch(r"[0-9a-f]{40}", source.get(field, "")):
                    raise ValueError(f"{runtime_id}: OpenJDK source {field} pin is invalid")
            if not re.fullmatch(r"jdk-17\.0\.\d+(?:\.\d+)?-ga", source.get("tag", "")):
                raise ValueError(f"{runtime_id}: OpenJDK GA tag is invalid")
            if source.get("tagSignature") != "unsigned":
                raise ValueError(f"{runtime_id}: OpenJDK source tag signature status must be explicit")
            if source.get("url") != f"https://github.com/openjdk/jdk17u/archive/{source['commit']}.tar.gz":
                raise ValueError(f"{runtime_id}: OpenJDK source URL must be pinned to its resolved commit")
            recipe = runtime.get("buildRecipe", {})
            toolchain = runtime.get("buildToolchain", {})
            for label, pinned in (("build recipe", recipe), ("boot JDK", toolchain)):
                if not pinned.get("url", "").startswith("https://") or not SHA256_RE.fullmatch(pinned.get("sha256", "")):
                    raise ValueError(f"{runtime_id}: OpenJDK {label} URL and SHA-256 must be pinned")
            host_dependencies = runtime.get("buildHostDependencies", {})
            if host_dependencies.get("ubuntuPackages") != [
                "autoconf", "libfontconfig1-dev", "libx11-dev", "libxrender-dev"
            ]:
                raise ValueError(f"{runtime_id}: required Ubuntu host build packages must be declared")
            required_headers = {
                "fontconfig/fontconfig.h",
                "X11/Xlib.h",
                "X11/extensions/Xrender.h",
            }
            if not required_headers.issubset(host_dependencies.get("requiredHeaders", [])):
                raise ValueError(f"{runtime_id}: required Fontconfig and X11 build headers must be declared")
            cmake = runtime.get("buildHostTools", {}).get("cmake", {})
            cmake_version = cmake.get("version", "")
            if not re.fullmatch(r"3\.\d+\.\d+", cmake_version):
                raise ValueError(f"{runtime_id}: pinned CMake version is invalid")
            if tuple(map(int, cmake_version.split("."))) < (3, 25, 0):
                raise ValueError(f"{runtime_id}: pinned CMake is older than the ELF cleaner minimum")
            cmake_archive = f"cmake-{cmake_version}-linux-x86_64.tar.gz"
            if cmake.get("archive") != cmake_archive or cmake.get("rootDirectory") != cmake_archive[:-7]:
                raise ValueError(f"{runtime_id}: pinned CMake archive layout is invalid")
            if cmake.get("url") != f"https://cmake.org/files/v3.31/{cmake_archive}":
                raise ValueError(f"{runtime_id}: CMake must use the official Kitware download URL")
            if not SHA256_RE.fullmatch(cmake.get("sha256", "")):
                raise ValueError(f"{runtime_id}: pinned CMake SHA-256 is invalid")
            if cmake.get("minimumVersion") != "3.25":
                raise ValueError(f"{runtime_id}: ELF cleaner CMake minimum must remain declared")
            for field in ("commit", "tree"):
                if not re.fullmatch(r"[0-9a-f]{40}", recipe.get(field, "")):
                    raise ValueError(f"{runtime_id}: OpenJDK build recipe {field} pin is invalid")
            dependencies = runtime.get("androidSourceDependencies", [])
            if len(dependencies) < 2:
                raise ValueError(f"{runtime_id}: OpenJDK Android source dependencies must be pinned")
            names = set()
            for dependency in dependencies:
                name = dependency.get("name", "")
                if not name or Path(name).name != name or name in names:
                    raise ValueError(f"{runtime_id}: OpenJDK dependency archive names must be unique")
                names.add(name)
                if not dependency.get("url", "").startswith("https://") or not SHA256_RE.fullmatch(dependency.get("sha256", "")):
                    raise ValueError(f"{runtime_id}: OpenJDK dependency URL and SHA-256 must be pinned")
            elf_cleaner = next((item for item in dependencies if item.get("buildTimeOnly") is True), None)
            if elf_cleaner is None or not re.fullmatch(r"[0-9a-f]{40}", elf_cleaner.get("commit", "")):
                raise ValueError(f"{runtime_id}: ELF cleaner must be a build-time-only pinned source dependency")
            post_patches = runtime.get("postRecipePatches", [])
            if not post_patches:
                raise ValueError(f"{runtime_id}: Android compatibility patches applied after the recipe are required")
            for patch in post_patches:
                patch_path = root / patch.get("path", "")
                expected = patch.get("sha256", "")
                if not SHA256_RE.fullmatch(expected) or not patch_path.is_file():
                    raise ValueError(f"{runtime_id}: post-recipe patch is missing or has invalid digest")
                actual = hashlib.sha256(patch_path.read_bytes()).hexdigest()
                if actual != expected:
                    raise ValueError(f"{runtime_id}: post-recipe patch digest mismatch: {patch['path']}")
            if runtime.get("android", {}).get("api") != 26:
                raise ValueError(f"{runtime_id}: OpenJDK candidate must target Android API 26")

        android = runtime.get("android", {})
        expected_api = 28 if runtime_id == "bun" else 26
        if android.get("abi") != "arm64-v8a" or android.get("api") != expected_api:
            raise ValueError(f"{runtime_id}: unsupported Android target")
        build_method = runtime.get("buildMethod", "source")
        if build_method not in {"source", "verified-upstream-binary"}:
            raise ValueError(f"{runtime_id}: unsupported runtime build method")
        if build_method == "source" and not android.get("ndkRevision"):
            raise ValueError(f"{runtime_id}: NDK revision is required")
        if build_method == "verified-upstream-binary" and verification["kind"] != "bun-openpgp-shasums":
            raise ValueError(f"{runtime_id}: upstream-binary mode requires a supported signed artifact verifier")
        for patch in runtime.get("patches", []):
            patch_path = root / patch["path"]
            expected = patch.get("sha256", "")
            if not SHA256_RE.fullmatch(expected) or not patch_path.is_file():
                raise ValueError(f"{runtime_id}: patch is missing or has invalid digest")
            actual = hashlib.sha256(patch_path.read_bytes()).hexdigest()
            if actual != expected:
                raise ValueError(f"{runtime_id}: patch digest mismatch: {patch['path']}")
        for patch in runtime.get("buildRecipePatches", []):
            patch_path = root / patch.get("path", "")
            expected = patch.get("sha256", "")
            if not SHA256_RE.fullmatch(expected) or not patch_path.is_file():
                raise ValueError(f"{runtime_id}: build recipe patch is missing or has invalid digest")
            actual = hashlib.sha256(patch_path.read_bytes()).hexdigest()
            if actual != expected:
                raise ValueError(f"{runtime_id}: build recipe patch digest mismatch: {patch['path']}")


def get_value(runtime_id: str, dotted_key: str) -> str:
    runtime = load_config()["runtimes"].get(runtime_id)
    if runtime is None:
        raise ValueError(f"unknown automated runtime: {runtime_id}")
    value = runtime
    for part in dotted_key.split("."):
        if isinstance(value, list):
            value = value[int(part)]
        else:
            value = value[part]
    if isinstance(value, (dict, list)):
        return json.dumps(value, separators=(",", ":"))
    return str(value)


def main() -> int:
    parser = argparse.ArgumentParser()
    subparsers = parser.add_subparsers(dest="command", required=True)
    subparsers.add_parser("validate")
    get_parser = subparsers.add_parser("get")
    get_parser.add_argument("runtime")
    get_parser.add_argument("key")
    args = parser.parse_args()
    try:
        if args.command == "validate":
            load_config()
            print("Runtime build config and compatibility patch digests verified.")
        else:
            print(get_value(args.runtime, args.key))
    except (KeyError, ValueError, OSError, json.JSONDecodeError) as error:
        print(error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
