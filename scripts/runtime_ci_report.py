#!/usr/bin/env python3
"""Build a sanitized, actionable runtime candidate failure/validation report."""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import tarfile
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath
from urllib.parse import urlparse

from runtime_build_config import ROOT, load_config


MAX_LOG_BYTES = 2 * 1024 * 1024
MAX_SOURCE_BYTES = 350 * 1024 * 1024
MAX_MEMBER_BYTES = 512 * 1024
MAX_DIFF_LINES = 180
REDACTIONS = [
    (re.compile(r"(?i)(authorization\s*:\s*bearer\s+)[^\s\"']+"), r"\1[REDACTED]"),
    (re.compile(r"\b(?:gh[pousr]_[A-Za-z0-9_]{20,}|github_pat_[A-Za-z0-9_]{20,})\b"), "[REDACTED_TOKEN]"),
    (re.compile(r"(?i)\b(password|passwd|token|secret|api[_-]?key)(\s*[=:]\s*)[^\s&\"']+"), r"\1\2[REDACTED]"),
    (re.compile(r"(https?://)[^\s/@:]+:[^\s/@]+@"), r"\1[REDACTED]@"),
]
PATCH_RE = re.compile(r"Applying runtime compatibility patch:\s*(\S+)")
UNIT_TEST_RE = re.compile(r"^(FAIL|ERROR):\s+(\S+)\s+\(([^)]+)\)", re.MULTILINE)


def sanitize(text: str) -> str:
    for pattern, replacement in REDACTIONS:
        text = pattern.sub(replacement, text)
    return text


def read_log(path: Path) -> str:
    if not path.is_file():
        return "No build log was captured."
    with path.open("rb") as stream:
        stream.seek(0, 2)
        size = stream.tell()
        truncated = size > MAX_LOG_BYTES
        if truncated:
            stream.seek(-MAX_LOG_BYTES, 2)
            stream.readline()
        else:
            stream.seek(0)
        raw = stream.read(MAX_LOG_BYTES)
    text = raw.decode("utf-8", errors="replace")
    lines = text.splitlines()[-1600:]
    text = sanitize("\n".join(lines))
    if truncated:
        text = "[Earlier log content omitted; showing the final 2 MiB of the build log.]\n" + text
    return text


def classify_failure(log: str, stages: list[str], exit_code: int) -> tuple[str, str]:
    if exit_code == 0:
        return "candidate-success", "The candidate runner completed successfully. Confirm each stage below; this is not device validation."
    active_stage = stages[-1] if stages and stages[-1].endswith("-start") else ""
    if re.search(r"patch.*(FAILED|failed|cannot|can't find)|Hunk #\d+ FAILED", log, re.I):
        return "compatibility-patch", "A source compatibility patch failed to apply. Compare the patch targets with the selected upstream source before editing the patch."
    if re.search(r"digest mismatch|SHA-?256.*(mismatch|failed)|signature verification failed|not in the pinned allowlist", log, re.I):
        return "source-integrity", "Upstream source integrity verification failed. Do not update the expected digest from the downloaded archive; confirm the authoritative upstream metadata/signature first."
    if active_stage == "native-build-start" or re.search(r"configure: error|fatal error:|undefined reference|error: .*compil|make\[\d+\]: \*\*\*", log, re.I):
        return "native-compilation", "Native configure/compile/link failed. Inspect the first compiler error and compatibility patch context; keep the configured regression suite unchanged."
    if active_stage == "apk-packaging-start" or re.search(r"assemble(Debug|Release)|Execution failed for task .*assemble|AAPT: error", log, re.I):
        return "apk-packaging", "Gradle/APK packaging failed after or during the native build. Inspect the first failed Gradle task and preserve the standalone runtime package identity."
    if active_stage == "apk-verification-start" or re.search(r"APK is missing|APK failed|contains a different native library|Runtime pack APK verified", log, re.I):
        return "apk-verification", "The APK did not pass its pack/identity/content verification. Do not bypass the verifier or change its expected digest to accept an unverified payload."
    if active_stage == "regression-tests-start" or re.search(r"Running regression:|AssertionError|FAILED \(|Traceback", log, re.I):
        return "regression-tests", "A configured regression test failed. Fix the runtime behavior or compatibility layer; do not weaken, skip, or delete the failing test."
    return "candidate-failure", "The candidate runner failed without a recognized signature. Inspect the sanitized log and identify the earliest actionable error before changing code."


def parse_junit(root: Path) -> list[dict]:
    failures: list[dict] = []
    if not root.exists():
        return failures
    for xml_path in sorted(root.rglob("*.xml")):
        try:
            tree = ET.parse(xml_path)
        except (ET.ParseError, OSError):
            continue
        for case in tree.iter("testcase"):
            problem = case.find("failure")
            if problem is None:
                problem = case.find("error")
            if problem is None:
                continue
            message = problem.get("message") or (problem.text or "").strip()
            failures.append({
                "suite": case.get("classname", "unknown"),
                "test": case.get("name", "unknown"),
                "type": problem.tag,
                "message": sanitize(message[:600]),
                "file": str(xml_path.relative_to(ROOT)) if xml_path.is_relative_to(ROOT) else xml_path.name,
            })
    return failures[:100]


def parse_unittest_log(path: Path) -> list[dict]:
    if not path.is_file():
        return []
    content = sanitize(path.read_text(encoding="utf-8", errors="replace"))
    matches = list(UNIT_TEST_RE.finditer(content))
    failures = []
    for index, match in enumerate(matches):
        end = matches[index + 1].start() if index + 1 < len(matches) else len(content)
        block = content[match.end():end]
        detail = next(
            (line.strip() for line in block.splitlines() if re.search(r"(Error|Exception|AssertionError):", line)),
            "See sanitized configuration test log for traceback.",
        )
        failures.append({
            "suite": match.group(3),
            "test": match.group(2),
            "type": "failure" if match.group(1) == "FAIL" else "error",
            "message": detail[:600],
            "file": path.name,
        })
    return failures[:100]


def git_text(*args: str) -> str:
    result = subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, check=False)
    return result.stdout if result.returncode == 0 else ""


def file_digest(path: Path, algorithm: str = "sha256") -> str:
    digest = hashlib.new(algorithm)
    with path.open("rb") as stream:
        while chunk := stream.read(1024 * 1024):
            digest.update(chunk)
    return digest.hexdigest()


def file_sha256(path: Path) -> str:
    return file_digest(path, "sha256")


def source_digest_info(runtime: dict) -> tuple[str, str]:
    source = runtime.get("source", {})
    if source.get("sha3_256"):
        return "sha3_256", source["sha3_256"]
    return "sha256", source["sha256"]


def config_at(ref: str) -> dict | None:
    if not ref:
        return None
    content = git_text("show", f"{ref}:runtime-build-config.json")
    try:
        return json.loads(content) if content else None
    except json.JSONDecodeError:
        return None


def download_verified_source(runtime_id: str, runtime: dict, version: str, cache_root: Path) -> Path:
    url = runtime["source"]["url"].replace("{version}", version)
    algorithm, expected = source_digest_info(runtime)
    name = Path(urlparse(url).path).name
    path = cache_root / f"{runtime_id}-{version}-{expected[:12]}" / "downloads" / name
    if path.is_file():
        digest = file_digest(path, algorithm)
        if digest == expected:
            return path
        path.unlink()
    request = urllib.request.Request(url, headers={"User-Agent": "Linkora-Candidate-Report/1.0"})
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(path.suffix + ".report-part")
    digest = hashlib.new(algorithm)
    total = 0
    try:
        with urllib.request.urlopen(request, timeout=60) as response, temporary.open("wb") as output:
            while chunk := response.read(1024 * 1024):
                total += len(chunk)
                if total > MAX_SOURCE_BYTES:
                    raise RuntimeError(f"source archive exceeds {MAX_SOURCE_BYTES} bytes")
                output.write(chunk)
                digest.update(chunk)
    except (urllib.error.URLError, TimeoutError, OSError, RuntimeError) as error:
        temporary.unlink(missing_ok=True)
        raise RuntimeError(f"could not retrieve {url}: {error}") from error
    if digest.hexdigest() != expected:
        temporary.unlink(missing_ok=True)
        raise RuntimeError(f"downloaded source checksum mismatch for {url}")
    temporary.replace(path)
    return path


def patch_targets(runtime: dict) -> list[str]:
    targets: set[str] = set()
    for patch in runtime.get("patches", []):
        try:
            text = (ROOT / patch["path"]).read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        for line in text.splitlines():
            if line.startswith("+++ b/"):
                target = line[6:].strip()
                if target and target != "/dev/null":
                    targets.add(target)
    return sorted(targets)


def read_tar_target(archive_path: Path, target: str) -> bytes | None:
    wanted = PurePosixPath(target)
    with tarfile.open(archive_path, "r:*") as archive:
        matches = []
        for member in archive.getmembers():
            member_path = PurePosixPath(member.name)
            if member.isfile() and member_path.parts[1:] == wanted.parts:
                matches.append(member)
        if not matches:
            return None
        member = matches[0]
        if member.size > MAX_MEMBER_BYTES:
            return None
        stream = archive.extractfile(member)
        return stream.read(MAX_MEMBER_BYTES + 1) if stream else None


def upstream_patch_context(runtime_id: str, old_runtime: dict, new_runtime: dict, cache_root: Path) -> list[str]:
    if old_runtime["version"] == new_runtime["version"]:
        return ["No source version change is recorded on the comparison base."]
    sections: list[str] = []
    targets = patch_targets(new_runtime)
    if not targets:
        return ["No compatibility patch targets could be parsed from the current patch set."]
    try:
        old_archive = download_verified_source(runtime_id, old_runtime, old_runtime["version"], cache_root)
        new_archive = download_verified_source(runtime_id, new_runtime, new_runtime["version"], cache_root)
    except (KeyError, OSError, RuntimeError) as error:
        return [f"Verified source comparison unavailable: {error}"]
    for target in targets[:12]:
        try:
            old_bytes = read_tar_target(old_archive, target)
            new_bytes = read_tar_target(new_archive, target)
        except (OSError, tarfile.TarError) as error:
            sections.append(f"`{target}`: could not read safely from verified archives: {error}")
            continue
        if old_bytes is None or new_bytes is None:
            sections.append(f"`{target}`: absent from one source version or larger than the report limit.")
            continue
        import difflib

        diff = list(difflib.unified_diff(
            old_bytes.decode("utf-8", errors="replace").splitlines(),
            new_bytes.decode("utf-8", errors="replace").splitlines(),
            fromfile=f"{old_runtime['version']}/{target}",
            tofile=f"{new_runtime['version']}/{target}",
            n=3,
        ))
        if diff:
            longest_backtick_run = max((len(run) for run in re.findall(r"`+", "\n".join(diff))), default=0)
            fence = "`" * max(3, longest_backtick_run + 1)
            sections.append(f"{fence}diff\n" + "\n".join(diff[:MAX_DIFF_LINES]) + f"\n{fence}")
        else:
            sections.append(f"`{target}`: no upstream change between the verified archives.")
    return sections


def parse_stages(path: Path) -> list[str]:
    if not path.is_file():
        return []
    return [line.strip() for line in path.read_text(encoding="utf-8", errors="replace").splitlines() if line.strip()]


def write_report(args: argparse.Namespace) -> dict:
    args.output_dir.mkdir(parents=True, exist_ok=True)
    config = load_config()
    runtime = config["runtimes"][args.runtime]
    base = config_at(args.base_ref)
    old_runtime = (base or {}).get("runtimes", {}).get(args.runtime, runtime)
    log = read_log(args.log)
    (args.output_dir / "build.log.sanitized.txt").write_text(log + "\n", encoding="utf-8")
    config_test_failures = parse_unittest_log(args.config_test_log)
    if args.config_test_log.is_file():
        (args.output_dir / "config-tests.log.sanitized.txt").write_text(
            read_log(args.config_test_log) + "\n", encoding="utf-8"
        )
    stages = parse_stages(args.stages)
    category, recommendation = classify_failure(log, stages, args.exit_code)
    test_failures = (parse_junit(args.junit_root) + config_test_failures)[:100]
    if test_failures and args.exit_code != 0:
        category = "regression-tests"
        recommendation = "A JUnit regression case failed. Preserve the test and fix the runtime behavior; do not skip or weaken the case."
    if args.config_test_exit_code != 0:
        category = "configuration-tests"
        recommendation = "Runtime manifest/configuration tests failed. Correct the manifest or test failure without relaxing policy, integrity, identity, or compatibility checks."

    cache_root = Path(args.cache_root).expanduser()
    upstream = upstream_patch_context(args.runtime, old_runtime, runtime, cache_root)
    overall_exit = 0 if args.exit_code == 0 and args.config_test_exit_code == 0 else 1
    patches = [match.group(1) for match in (PATCH_RE.search(line) for line in log.splitlines()) if match]
    base_digest_algo, base_digest = source_digest_info(old_runtime)
    candidate_digest_algo, candidate_digest = source_digest_info(runtime)
    digest_label = "SHA3-256" if candidate_digest_algo == "sha3_256" else "SHA-256"
    report = {
        "runtime": args.runtime,
        "generatedAt": datetime.now(timezone.utc).replace(microsecond=0).isoformat(),
        "baseRef": args.base_ref or "not supplied",
        "workflowRunUrl": args.run_url or "not supplied",
        "exitCode": overall_exit,
        "candidateExitCode": args.exit_code,
        "configTestExitCode": args.config_test_exit_code,
        "overall": "pass" if overall_exit == 0 else "failure",
        "failureCategory": category,
        "version": {"base": old_runtime.get("version"), "candidate": runtime.get("version")},
        "sourceDigestAlgorithm": digest_label,
        "baseSourceDigest": base_digest,
        "sourceDigest": candidate_digest,
        "baseSourceSha256": base_digest if base_digest_algo == "sha256" else None,
        "sourceSha256": candidate_digest if candidate_digest_algo == "sha256" else None,
        "releaseMetadata": runtime.get("releaseMetadata", {}),
        "packageIdentity": runtime["packageName"],
        "validationStatus": runtime.get("releasePolicy", {}).get("validationStatus", "unknown"),
        "stageResults": {
            "nativeCompilation": "passed" if "native-build-pass" in stages else ("failed" if stages and stages[-1] == "native-build-start" else "not reached"),
            "apkPackaging": "passed" if "apk-packaging-pass" in stages else ("failed" if stages and stages[-1] == "apk-packaging-start" else "not reached"),
            "apkVerification": "passed" if "apk-verification-pass" in stages else ("failed" if stages and stages[-1] == "apk-verification-start" else "not reached"),
            "regressionTests": "passed" if "regression-tests-pass" in stages else ("failed" if stages and stages[-1] == "regression-tests-start" else "not reached"),
            "manifestAndPolicyTests": "passed" if args.config_test_exit_code == 0 else "failed",
            "physicalDeviceValidation": "not performed by CI",
        },
        "failedTests": test_failures,
        "patchFailure": patches[-1] if patches else None,
        "recommendation": recommendation,
        "upstreamPatchContext": upstream,
        "agentInvocation": "not performed; no supported Codex or Muse invocation interface is configured",
        "publishStatus": "not published; candidate build only",
    }
    (args.output_dir / "failure-report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    test_section = "\n".join(
        f"- `{failure['suite']}.{failure['test']}` ({failure['type']}): {failure['message']}" for failure in test_failures
    ) or "No failed test cases were found. Runtime-specific regression commands may report directly in the build log."
    upstream_section = "\n\n".join(upstream)
    patch = report["patchFailure"] or "No active compatibility patch was identified in the captured log."
    markdown = f"""# Runtime Candidate {'Validation' if overall_exit == 0 else 'Failure'} Report: {args.runtime}

Generated: {report['generatedAt']}  
Run result: **{report['overall']}** (candidate `{args.exit_code}`, config tests `{args.config_test_exit_code}`)  
Failure category: `{category}`

Workflow run: {report['workflowRunUrl']}

## Candidate

- Version: `{old_runtime.get('version')}` -> `{runtime.get('version')}`
- Base source {digest_label}: `{base_digest}`
- Candidate source {digest_label}: `{candidate_digest}`
- Package identity: `{runtime['packageName']}` (preserved)
- Upstream release: {runtime.get('releaseMetadata', {}).get('releaseUrl', 'not recorded')}
- Runtime validation status: `{report['validationStatus']}`

## Stage Results

| Stage | Result |
| --- | --- |
| Native compilation | {report['stageResults']['nativeCompilation']} |
| APK packaging | {report['stageResults']['apkPackaging']} |
| APK verification | {report['stageResults']['apkVerification']} |
| Regression tests | {report['stageResults']['regressionTests']} |
| Manifest and policy tests | {report['stageResults']['manifestAndPolicyTests']} |
| Physical-device validation | not performed by CI |

## Recommended Repair

{recommendation}

Last patch applied before the failure: `{patch}`

## Failed Tests

{test_section}

## Upstream Changes at Compatibility Patch Targets

{upstream_section}

## Codex / Muse Handoff

Use this report and `build.log.sanitized.txt` as repair context. Make the smallest compatibility correction against the verified source archive. Preserve package IDs, signing boundaries, Android isolation, and every existing test. Add regression coverage for the failure. Do not weaken or skip tests, change the expected source digest to bypass verification, merge automatically, sign a production APK, or publish a repaired build. A human must review and approve any repair branch/PR. Re-run the candidate workflow on the repair commit; CI success is not device validation.

Agent invocation: not performed; no supported Codex/Muse CI API is configured. No automatic retry was attempted.
"""
    (args.output_dir / "failure-report.md").write_text(markdown, encoding="utf-8")
    return report


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--runtime", choices=tuple(load_config()["runtimes"]), default="php")
    parser.add_argument("--exit-code", type=int)
    parser.add_argument("--config-test-exit-code", type=int, default=0)
    parser.add_argument("--log", type=Path, required=True)
    parser.add_argument("--config-test-log", type=Path, default=Path("/nonexistent"))
    parser.add_argument("--stages", type=Path, default=Path("/nonexistent"))
    parser.add_argument("--junit-root", type=Path, default=ROOT)
    parser.add_argument("--base-ref", default="")
    parser.add_argument("--run-url", default="")
    parser.add_argument("--cache-root", default="~/.cache/linkora-runtime-builds")
    parser.add_argument("--output-dir", type=Path)
    parser.add_argument("--sanitize-only", action="store_true")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    try:
        if args.sanitize_only:
            if args.output is None or args.exit_code is not None:
                parser.error("--sanitize-only requires --output and does not accept --exit-code")
            args.output.parent.mkdir(parents=True, exist_ok=True)
            args.output.write_text(read_log(args.log) + "\n", encoding="utf-8")
            print(f"Wrote sanitized log: {args.output}")
            return 0
        if args.exit_code is None or args.output_dir is None:
            parser.error("--exit-code and --output-dir are required unless --sanitize-only is used")
        report = write_report(args)
        print(f"Wrote {args.output_dir / 'failure-report.md'} ({report['overall']}, {report['failureCategory']})")
        return 0
    except (OSError, ValueError, KeyError, json.JSONDecodeError) as error:
        print(f"Could not generate runtime failure report: {error}")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
