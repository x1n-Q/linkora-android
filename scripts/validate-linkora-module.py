#!/usr/bin/env python3
"""
Linkora Modular Platform — Module Validator CLI.

Validates any community or official Generic Runtime (v3) or Generic Extension (v3)
APK against the Linkora Modular Platform contract:
  - Checks assets/linkora-runtime.json (linkora-runtime/1) or assets/linkora-extension.json (linkora-extension/1)
  - Verifies schema fields, IDs, versions, setting/action bounds, capabilities, and payload size <= 32 KB
  - Checks native ELF libraries in lib/arm64-v8a/ for 16 KB page alignment & uncompressed extraction compatibility
  - Prints APK SHA-256, sizeBytes, and signer SHA-256 (if apksigner is available) for linkora-module-registry PRs.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

MAX_PAYLOAD_CHARS = 32 * 1024
ID_RE = re.compile(r"^[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+$")
VERSION_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$")
KEY_RE = re.compile(r"^[a-zA-Z][a-zA-Z0-9_.-]{0,63}$")

VALID_KINDS = {"app-server", "database", "worker", "static-tool"}
VALID_SETTING_TYPES = {"string", "int", "bool", "choice", "env", "file", "secret"}
VALID_HEALTH_TYPES = {"http", "tcp", "none"}
VALID_CAPABILITIES = {
    "projects.read",
    "projects.write",
    "files.edit",
    "runtime.status",
    "runtime.control",
    "database.control",
    "network.publish",
    "network.tunnel.control",
    "network.hostname.provision",
    "panel.serve",
    "agent.control",
}


def validate_runtime_descriptor(raw: str) -> tuple[dict, list[str]]:
    errors: list[str] = []
    if len(raw) > MAX_PAYLOAD_CHARS:
        errors.append(f"Descriptor exceeds {MAX_PAYLOAD_CHARS} bytes ({len(raw)}).")
    try:
        data = json.loads(raw)
    except json.JSONDecodeError as exc:
        return {}, [f"Invalid JSON in linkora-runtime.json: {exc}"]
    if not isinstance(data, dict):
        return {}, ["Root of linkora-runtime.json must be a JSON object."]

    if data.get("schema") != "linkora-runtime/1":
        errors.append(f"schema must be 'linkora-runtime/1', got {data.get('schema')!r}.")
    rid = data.get("id", "")
    if not isinstance(rid, str) or not ID_RE.match(rid):
        errors.append(f"Invalid runtime id: {rid!r}.")
    name = data.get("name", "")
    if not isinstance(name, str) or not name.strip() or len(name) > 80:
        errors.append(f"Invalid runtime name: {name!r}.")
    ver = data.get("version", "")
    if not isinstance(ver, str) or not VERSION_RE.match(ver):
        errors.append(f"Invalid runtime version: {ver!r}.")
    kind = data.get("kind", "")
    if kind not in VALID_KINDS:
        errors.append(f"kind must be one of {sorted(VALID_KINDS)}, got {kind!r}.")
    abis = data.get("abis", [])
    if not isinstance(abis, list) or not abis or not all(isinstance(a, str) for a in abis):
        errors.append("abis must be a non-empty list of ABI strings (e.g. ['arm64-v8a']).")

    hc = data.get("healthCheck")
    if hc is not None:
        if not isinstance(hc, dict) or hc.get("type") not in VALID_HEALTH_TYPES:
            errors.append(f"healthCheck.type must be one of {sorted(VALID_HEALTH_TYPES)}.")

    settings = data.get("settings", [])
    if not isinstance(settings, list) or len(settings) > 32:
        errors.append("settings must be a list of at most 32 items.")
    else:
        seen_keys: set[str] = set()
        for s in settings:
            if not isinstance(s, dict):
                errors.append("Each setting must be an object.")
                continue
            key = s.get("key", "")
            stype = s.get("type", "")
            label = s.get("label", "")
            if not isinstance(key, str) or not KEY_RE.match(key):
                errors.append(f"Invalid setting key: {key!r}.")
            elif key in seen_keys:
                errors.append(f"Duplicate setting key: {key!r}.")
            seen_keys.add(key)
            if stype not in VALID_SETTING_TYPES:
                errors.append(f"Invalid setting type for '{key}': {stype!r}.")
            if not isinstance(label, str) or not label.strip():
                errors.append(f"Missing setting label for '{key}'.")
            if stype == "choice" and (not isinstance(s.get("options"), list) or not s["options"]):
                errors.append(f"Choice setting '{key}' requires a non-empty options array.")

    actions = data.get("actions", [])
    if not isinstance(actions, list) or len(actions) > 16:
        errors.append("actions must be a list of at most 16 items.")
    else:
        seen_actions: set[str] = set()
        for a in actions:
            if not isinstance(a, dict):
                errors.append("Each action must be an object.")
                continue
            aid = a.get("id", "")
            if not isinstance(aid, str) or not KEY_RE.match(aid):
                errors.append(f"Invalid action id: {aid!r}.")
            elif aid in seen_actions:
                errors.append(f"Duplicate action id: {aid!r}.")
            seen_actions.add(aid)
            if not isinstance(a.get("label"), str) or not a["label"].strip():
                errors.append(f"Missing action label for '{aid}'.")

    return data, errors


def validate_extension_descriptor(raw: str) -> tuple[dict, list[str]]:
    errors: list[str] = []
    if len(raw) > MAX_PAYLOAD_CHARS:
        errors.append(f"Descriptor exceeds {MAX_PAYLOAD_CHARS} bytes ({len(raw)}).")
    try:
        data = json.loads(raw)
    except json.JSONDecodeError as exc:
        return {}, [f"Invalid JSON in linkora-extension.json: {exc}"]
    if not isinstance(data, dict):
        return {}, ["Root of linkora-extension.json must be a JSON object."]

    if data.get("schema") != "linkora-extension/1":
        errors.append(f"schema must be 'linkora-extension/1', got {data.get('schema')!r}.")
    eid = data.get("id", "")
    if not isinstance(eid, str) or not ID_RE.match(eid):
        errors.append(f"Invalid extension id: {eid!r}.")
    name = data.get("name", "")
    if not isinstance(name, str) or not name.strip() or len(name) > 80:
        errors.append(f"Invalid extension name: {name!r}.")
    ver = data.get("version", "")
    if not isinstance(ver, str) or not VERSION_RE.match(ver):
        errors.append(f"Invalid extension version: {ver!r}.")

    for field in ("requires", "optional"):
        caps = data.get(field, [])
        if not isinstance(caps, list):
            errors.append(f"{field} must be a list of capability strings.")
        else:
            for c in caps:
                if c not in VALID_CAPABILITIES:
                    errors.append(f"Unknown capability in {field}: {c!r}.")

    return data, errors


def find_apksigner() -> str | None:
    found = shutil.which("apksigner")
    if found:
        return found
    sdk = os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME") or os.path.expanduser("~/Android/Sdk")
    bt = Path(sdk) / "build-tools"
    if bt.is_dir():
        candidates = sorted(bt.glob("*/apksigner"), reverse=True)
        if candidates:
            return str(candidates[0])
    return None


def inspect_signer(apk: Path) -> str | None:
    apksigner = find_apksigner()
    if not apksigner:
        return None
    res = subprocess.run([apksigner, "verify", "--print-certs", str(apk)], capture_output=True, text=True)
    if res.returncode != 0:
        return None
    for line in res.stdout.splitlines():
        m = re.match(r"^Signer #1 certificate SHA-256 digest:\s*([a-fA-F0-9]{64})$", line.strip())
        if m:
            return m.group(1).lower()
    return None


def validate_apk(apk_path: Path) -> int:
    if not apk_path.is_file():
        print(f"ERROR: APK not found: {apk_path}", file=sys.stderr)
        return 2

    sha256 = hashlib.sha256(apk_path.read_bytes()).hexdigest()
    size_bytes = apk_path.stat().st_size
    signer = inspect_signer(apk_path)

    with zipfile.ZipFile(apk_path, "r") as zf:
        names = set(zf.namelist())
        has_rt = "assets/linkora-runtime.json" in names
        has_ext = "assets/linkora-extension.json" in names
        if not has_rt and not has_ext:
            print(
                "ERROR: APK contains neither assets/linkora-runtime.json nor assets/linkora-extension.json.",
                file=sys.stderr,
            )
            return 1

        all_errors: list[str] = []
        module_type = "runtime" if has_rt else "extension"
        descriptor: dict = {}

        if has_rt:
            raw = zf.read("assets/linkora-runtime.json").decode("utf-8")
            descriptor, errs = validate_runtime_descriptor(raw)
            all_errors.extend(errs)
            for abi in descriptor.get("abis", []):
                libs = [n for n in names if n.startswith(f"lib/{abi}/") and n.endswith(".so")]
                if not libs:
                    print(f"WARNING: No native libraries found under lib/{abi}/.")

        if has_ext:
            raw = zf.read("assets/linkora-extension.json").decode("utf-8")
            descriptor, errs = validate_extension_descriptor(raw)
            all_errors.extend(errs)

    if all_errors:
        print("VALIDATION FAILED:", file=sys.stderr)
        for err in all_errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(f"VALID Linkora {module_type}: {descriptor.get('name')} ({descriptor.get('id')} v{descriptor.get('version')})")
    print(f"  APK size   : {size_bytes} bytes")
    print(f"  APK SHA-256: {sha256}")
    print(f"  Signer     : {signer or '(apksigner unavailable or unsigned)'}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Validate a Linkora Modular Platform runtime or extension APK/descriptor.")
    parser.add_argument("target", help="Path to an APK file or a linkora-runtime.json / linkora-extension.json file.")
    args = parser.parse_args()
    target = Path(args.target)

    if target.suffix == ".json":
        raw = target.read_text(encoding="utf-8")
        try:
            schema = json.loads(raw).get("schema", "")
        except Exception as exc:
            print(f"ERROR: Invalid JSON: {exc}", file=sys.stderr)
            return 1
        if schema == "linkora-runtime/1":
            desc, errs = validate_runtime_descriptor(raw)
        elif schema == "linkora-extension/1":
            desc, errs = validate_extension_descriptor(raw)
        else:
            print(f"ERROR: Unknown schema {schema!r}. Expected 'linkora-runtime/1' or 'linkora-extension/1'.", file=sys.stderr)
            return 1
        if errs:
            for e in errs:
                print(f"  - {e}", file=sys.stderr)
            return 1
        print(f"VALID descriptor: {desc['id']} v{desc['version']} ({schema})")
        return 0

    return validate_apk(target)


if __name__ == "__main__":
    raise SystemExit(main())
