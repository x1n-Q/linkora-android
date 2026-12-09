#!/usr/bin/env bash
set -euo pipefail

RUNTIME_BUILD_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUNTIME_TEMP_WORK_DIR=""
RUNTIME_WORK_DIR=""

runtime_config_get() {
  local runtime="$1"
  shift
  local key="$1"
  shift
  local part
  for part in "$@"; do
    key="$key.$part"
  done
  python3 "$RUNTIME_BUILD_ROOT/scripts/runtime_build_config.py" get "$runtime" "$key"
}

runtime_config_source_digest() {
  python3 - "$RUNTIME_BUILD_ROOT/runtime-build-config.json" "$1" <<'PY'
import json
import sys

with open(sys.argv[1], encoding="utf-8") as stream:
    source = json.load(stream)["runtimes"][sys.argv[2]]["source"]
digest = source.get("sha256") or source.get("sha3_256")
if not digest:
    raise SystemExit(f"{sys.argv[2]} source digest is missing")
print(digest)
PY
}

runtime_config_patches() {
  local runtime="$1"
  python3 - "$RUNTIME_BUILD_ROOT/runtime-build-config.json" "$runtime" <<'PY'
import json
import sys

with open(sys.argv[1], encoding="utf-8") as stream:
    config = json.load(stream)
for patch in config["runtimes"][sys.argv[2]]["patches"]:
    print(patch["path"])
PY
}

runtime_require_commands() {
  local command
  for command in "$@"; do
    command -v "$command" >/dev/null || {
      echo "Missing required command: $command" >&2
      return 1
    }
  done
}

runtime_get_ndk() {
  local runtime="$1"
  local revision ndk_home sdk_root
  revision="$(runtime_config_get "$runtime" android.ndkRevision)"
  ndk_home="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
  if [[ -z "$ndk_home" ]]; then
    sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
    ndk_home="$sdk_root/ndk/$revision"
  fi
  if [[ ! -f "$ndk_home/source.properties" ]] ||
      ! grep -Fq "Pkg.Revision = $revision" "$ndk_home/source.properties"; then
    echo "Android NDK $revision is required; set ANDROID_NDK_HOME to that exact revision." >&2
    return 1
  fi
  printf '%s\n' "$ndk_home"
}

runtime_get_work_dir() {
  local runtime="$1"
  local specific_var global_cache
  specific_var="$(printf '%s' "$runtime" | tr '[:lower:]' '[:upper:]')_BUILD_WORK_DIR"
  global_cache="${LINKORA_RUNTIME_BUILD_CACHE:-}"
  if [[ -n "${!specific_var:-}" ]]; then
    mkdir -p "${!specific_var}"
    RUNTIME_WORK_DIR="${!specific_var}"
  elif [[ -n "$global_cache" ]]; then
    local version source_hash
    version="$(runtime_config_get "$runtime" version)"
    source_hash="$(runtime_config_source_digest "$runtime")"
    local work_dir="$global_cache/$runtime-$version-${source_hash:0:12}"
    mkdir -p "$work_dir"
    RUNTIME_WORK_DIR="$work_dir"
  else
    RUNTIME_TEMP_WORK_DIR="$(mktemp -d -t "linkora-$runtime-runtime.XXXXXX")"
    RUNTIME_WORK_DIR="$RUNTIME_TEMP_WORK_DIR"
  fi
}

runtime_cleanup() {
  if [[ -n "$RUNTIME_TEMP_WORK_DIR" && -d "$RUNTIME_TEMP_WORK_DIR" ]]; then
    rm -rf "$RUNTIME_TEMP_WORK_DIR"
  fi
}

runtime_download_verified() {
  local url="$1"
  local destination="$2"
  local expected_sha256="$3"
  local actual_sha256 temporary
  mkdir -p "$(dirname "$destination")"

  if [[ -f "$destination" ]]; then
    actual_sha256="$(sha256sum "$destination" | cut -d ' ' -f 1)"
    if [[ "$actual_sha256" == "$expected_sha256" ]]; then
      return 0
    fi
    rm -f "$destination"
  fi

  temporary="$destination.part.$$"
  rm -f "$temporary"
  if ! curl --fail --location --silent --show-error "$url" --output "$temporary"; then
    rm -f "$temporary"
    return 1
  fi
  actual_sha256="$(sha256sum "$temporary" | cut -d ' ' -f 1)"
  if [[ "$actual_sha256" != "$expected_sha256" ]]; then
    rm -f "$temporary"
    echo "Source digest mismatch for $url" >&2
    return 1
  fi
  mv "$temporary" "$destination"
}

runtime_download_verified_sha3() {
  local url="$1"
  local destination="$2"
  local expected_sha3="$3"
  local actual_sha3 temporary
  mkdir -p "$(dirname "$destination")"

  if [[ -f "$destination" ]]; then
    actual_sha3="$(python3 - "$destination" <<'PY'
import hashlib
import sys

digest = hashlib.sha3_256()
with open(sys.argv[1], "rb") as stream:
    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
        digest.update(chunk)
print(digest.hexdigest())
PY
    )"
    if [[ "$actual_sha3" == "$expected_sha3" ]]; then
      return 0
    fi
    rm -f "$destination"
  fi

  temporary="$destination.part.$$"
  rm -f "$temporary"
  if ! curl --fail --location --silent --show-error "$url" --output "$temporary"; then
    rm -f "$temporary"
    return 1
  fi
  actual_sha3="$(python3 - "$temporary" <<'PY'
import hashlib
import sys

digest = hashlib.sha3_256()
with open(sys.argv[1], "rb") as stream:
    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
        digest.update(chunk)
print(digest.hexdigest())
PY
  )"
  if [[ "$actual_sha3" != "$expected_sha3" ]]; then
    rm -f "$temporary"
    echo "Source SHA3-256 mismatch for $url" >&2
    return 1
  fi
  mv "$temporary" "$destination"
}

runtime_patch_fingerprint() {
  local runtime="$1"
  local patch_path
  while IFS= read -r patch_path; do
    sha256sum "$RUNTIME_BUILD_ROOT/$patch_path"
  done < <(runtime_config_patches "$runtime") | sha256sum | cut -d ' ' -f 1
}
