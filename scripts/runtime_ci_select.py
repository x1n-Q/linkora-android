#!/usr/bin/env python3
"""Select only runtime packs affected by a pull request or manual build request."""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path

from runtime_build_config import ROOT, load_config


def changed_files(base_ref: str) -> list[str]:
    result = subprocess.run(
        ["git", "diff", "--name-only", f"{base_ref}...HEAD"],
        cwd=ROOT,
        check=True,
        capture_output=True,
        text=True,
    )
    return [line for line in result.stdout.splitlines() if line]


def base_runtime_config(base_ref: str) -> dict:
    tracked = subprocess.run(
        ["git", "ls-tree", "--name-only", base_ref, "--", "runtime-build-config.json"],
        cwd=ROOT,
        check=True,
        capture_output=True,
        text=True,
    ).stdout.strip()
    if not tracked:
        return {}
    old_text = subprocess.run(
        ["git", "show", f"{base_ref}:runtime-build-config.json"],
        cwd=ROOT,
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    return json.loads(old_text).get("runtimes", {})


def affected_runtimes(files: list[str], base_ref: str, config: dict) -> list[str]:
    selected: set[str] = set()
    ids = set(config["runtimes"])
    for path in files:
        if path == "runtime-build-config.json":
            old = base_runtime_config(base_ref)
            for runtime_id in ids:
                if old.get(runtime_id) != config["runtimes"].get(runtime_id):
                    selected.add(runtime_id)
        elif path.startswith("scripts/patches/"):
            for runtime_id in ids:
                if Path(path).name.startswith(f"{runtime_id}-"):
                    selected.add(runtime_id)
        elif path.startswith("scripts/build-") and path.endswith("-runtime.sh"):
            for runtime_id in ids:
                if path == f"scripts/build-{runtime_id}-runtime.sh":
                    selected.add(runtime_id)
        elif (path.startswith("scripts/verify-") or path.startswith("scripts/test-")) and path.endswith("-runtime.sh"):
            for runtime_id in ids:
                if path in {
                    f"scripts/verify-{runtime_id}-runtime.sh",
                    f"scripts/test-{runtime_id}-runtime.sh",
                }:
                    selected.add(runtime_id)
        elif path in {
            "scripts/python_runtime_build.py",
            "scripts/verify-python-runtime.sh",
            "scripts/test-python-runtime.sh",
        }:
            selected.add("python")
        elif path.startswith("app/src/androidTest/"):
            selected.update(ids)
        elif path.startswith("scripts/tests/"):
            selected.update(ids)
        elif path.startswith("runtime-bun-modular/") and "bun" in ids:
            selected.add("bun")
        elif path.startswith("runtime-"):
            for runtime_id in ids:
                if path.startswith(f"runtime-{runtime_id}/"):
                    selected.add(runtime_id)
        elif path in {
            "scripts/build-runtime-candidate.sh",
            "scripts/runtime_build_common.sh",
            "scripts/runtime_build_config.py",
            "scripts/monitor_runtime_releases.py",
            "scripts/run_runtime_device_tests.py",
            "scripts/runtime-device-test-config.json",
            "scripts/runtime_ci_report.py",
            "scripts/runtime_ci_select.py",
            "build.gradle.kts",
            "settings.gradle.kts",
            "gradle/wrapper/gradle-wrapper.properties",
            "gradlew",
        }:
            selected.update(ids)
    return sorted(selected)


def scheduled_monitor_runtimes(config: dict) -> list[str]:
    selected: list[str] = []
    for runtime_id, runtime in config["runtimes"].items():
        policy = runtime.get("releasePolicy", {})
        if policy.get("scheduled") is True and policy.get("validationStatus") == "validated":
            selected.append(runtime_id)
    return sorted(selected)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--event", choices=("pull-request", "manual", "scheduled-monitor"), required=True)
    parser.add_argument("--runtime", choices=tuple(load_config()["runtimes"]))
    parser.add_argument("--base-ref", default="")
    args = parser.parse_args()
    try:
        config = load_config()
        if args.event == "manual":
            if not args.runtime:
                raise ValueError("--runtime is required for a manual candidate build.")
            selected = [args.runtime]
        elif args.event == "scheduled-monitor":
            selected = scheduled_monitor_runtimes(config)
        else:
            if not args.base_ref:
                raise ValueError("--base-ref is required for pull request selection.")
            selected = affected_runtimes(changed_files(args.base_ref), args.base_ref, config)
        matrix = {
            "include": [
                {"runtime": runtime_id, "timeout": config["runtimes"][runtime_id]["ciTimeoutMinutes"]}
                for runtime_id in selected
            ]
        }
        print(f"matrix={json.dumps(matrix, separators=(',', ':'))}")
        print(f"max_parallel={config['ciPolicy']['maxParallelRuntimeBuilds']}")
        print(f"max_attempts={config['ciPolicy']['maximumWorkflowAttempts']}")
        print(f"empty={'true' if not selected else 'false'}")
        return 0
    except (KeyError, OSError, ValueError, subprocess.CalledProcessError, json.JSONDecodeError) as error:
        print(f"Runtime CI selection failed: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
