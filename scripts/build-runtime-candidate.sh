#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
runtime_id="${1:-}"
case "$runtime_id" in
  node|php|sqlite|python|nginx|postgresql|valkey|go|openjdk|bun) ;;
  *)
    echo "Usage: $0 <node|php|sqlite|python|nginx|postgresql|valkey|go|openjdk|bun>" >&2
    exit 2
    ;;
esac

python3 "$repo_root/scripts/runtime_build_config.py" validate
build_cache="${LINKORA_RUNTIME_BUILD_CACHE:-$HOME/.cache/linkora-runtime-builds}"
mkdir -p "$build_cache"
export LINKORA_RUNTIME_BUILD_CACHE="$build_cache"
candidate_root="$(mktemp -d "$build_cache/candidate-${runtime_id}.XXXXXX")"
cleanup() {
  rm -rf "$candidate_root"
}
trap cleanup EXIT

export LINKORA_RUNTIME_PAYLOAD_ROOT="$candidate_root/runtime-payloads"
mkdir -p "$LINKORA_RUNTIME_PAYLOAD_ROOT"
stage_file="${LINKORA_CI_STAGE_FILE:-}"
mark_stage() {
  if [[ -n "$stage_file" ]]; then
    printf '%s\n' "$1" >> "$stage_file"
  fi
}
if [[ -n "$stage_file" ]]; then
  : > "$stage_file"
fi

build_method="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" buildMethod 2>/dev/null || printf 'source')"
if [[ "$build_method" == "verified-upstream-binary" ]]; then
  mark_stage "upstream-artifact-verification-start"
else
  mark_stage "native-build-start"
fi
"$repo_root/scripts/build-${runtime_id}-runtime.sh"
if [[ "$build_method" == "verified-upstream-binary" ]]; then
  mark_stage "upstream-artifact-verification-pass"
  mark_stage "native-source-compilation-not-performed"
else
  mark_stage "native-build-pass"
fi

case "$runtime_id" in
  node)
    runtime_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/node/jniLibs/arm64-v8a/libnode_runtime.so"
    cxx_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/node/jniLibs/arm64-v8a/libc++_shared.so"
    export LINKORA_NODE_RUNTIME_SHA256="$(sha256sum "$runtime_file" | cut -d ' ' -f 1)"
    export LINKORA_NODE_CXX_SHA256="$(sha256sum "$cxx_file" | cut -d ' ' -f 1)"
    ;;
  php)
    runtime_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/php/jniLibs/arm64-v8a/libphp_runtime.so"
    export LINKORA_PHP_RUNTIME_SHA256="$(sha256sum "$runtime_file" | cut -d ' ' -f 1)"
    ;;
  sqlite)
    runtime_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/sqlite/jniLibs/arm64-v8a/libsqlite3_runtime.so"
    export LINKORA_SQLITE_RUNTIME_SHA256="$(sha256sum "$runtime_file" | cut -d ' ' -f 1)"
    ;;
  python)
    runtime_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/python/jniLibs/arm64-v8a/libpython_runtime.so"
    asset_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/python/assets/python-runtime.zip"
    export LINKORA_PYTHON_RUNTIME_SHA256="$(sha256sum "$runtime_file" | cut -d ' ' -f 1)"
    export LINKORA_PYTHON_RUNTIME_ASSET_SHA256="$(sha256sum "$asset_file" | cut -d ' ' -f 1)"
    ;;
  nginx)
    runtime_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/nginx/jniLibs/arm64-v8a/libnginx_runtime.so"
    export LINKORA_NGINX_RUNTIME_SHA256="$(sha256sum "$runtime_file" | cut -d ' ' -f 1)"
    ;;
  postgresql)
    runtime_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/postgresql/jniLibs/arm64-v8a/libpostgres.so"
    asset_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/postgresql/assets/postgresql-runtime.zip"
    export LINKORA_POSTGRESQL_RUNTIME_SHA256="$(sha256sum "$runtime_file" | cut -d ' ' -f 1)"
    export LINKORA_POSTGRESQL_ASSET_SHA256="$(sha256sum "$asset_file" | cut -d ' ' -f 1)"
    ;;
  valkey)
    runtime_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/valkey/jniLibs/arm64-v8a/libvalkey_runtime.so"
    export LINKORA_VALKEY_RUNTIME_SHA256="$(sha256sum "$runtime_file" | cut -d ' ' -f 1)"
    ;;
  go)
    runtime_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/go/jniLibs/arm64-v8a/libgo_runtime.so"
    export LINKORA_GO_RUNTIME_SHA256="$(sha256sum "$runtime_file" | cut -d ' ' -f 1)"
    ;;
  openjdk)
    runtime_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/openjdk/jniLibs/arm64-v8a/libjava_runtime.so"
    asset_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/openjdk/assets/openjdk-runtime.zip"
    export LINKORA_OPENJDK_RUNTIME_SHA256="$(sha256sum "$runtime_file" | cut -d ' ' -f 1)"
    export LINKORA_OPENJDK_RUNTIME_ASSET_SHA256="$(sha256sum "$asset_file" | cut -d ' ' -f 1)"
    ;;
  bun)
    runtime_file="$LINKORA_RUNTIME_PAYLOAD_ROOT/bun/jniLibs/arm64-v8a/libbun_runtime.so"
    export LINKORA_BUN_RUNTIME_SHA256="$(sha256sum "$runtime_file" | cut -d ' ' -f 1)"
    ;;
esac

gradle_task="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" gradleTask)"
apk_path="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" apkPath)"
verify_script="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" verifyScript)"
gradle_project_dir="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" gradleProjectDir 2>/dev/null || true)"
runtime_version="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" version)"
apk_version_code="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" apkVersionCode)"
apk_version_name="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" apkVersionName 2>/dev/null || true)"
gradle_args=(--no-daemon "-PlinkoraRuntimePayloadRoot=$LINKORA_RUNTIME_PAYLOAD_ROOT")
if [[ -n "$apk_version_name" ]]; then
  gradle_args+=("-PlinkoraRuntimeVersion=$runtime_version" "-PlinkoraRuntimeVersionCode=$apk_version_code" "-PlinkoraRuntimeVersionName=$apk_version_name")
fi
apk="$repo_root/$apk_path"
mark_stage "apk-packaging-start"
if [[ -n "$gradle_project_dir" ]]; then
  "$repo_root/gradlew" -p "$repo_root/$gradle_project_dir" "${gradle_args[@]}" "$gradle_task"
else
  "$repo_root/gradlew" "${gradle_args[@]}" "$gradle_task"
fi
mark_stage "apk-packaging-pass"
mark_stage "apk-verification-start"
if [[ "$runtime_id" == nginx ]]; then
  "$repo_root/$verify_script" "$apk" "$runtime_file"
elif [[ "$runtime_id" == postgresql ]]; then
  "$repo_root/$verify_script" "$apk" "$LINKORA_RUNTIME_PAYLOAD_ROOT/postgresql"
elif [[ "$runtime_id" == valkey ]]; then
  "$repo_root/$verify_script" "$apk" "$runtime_file"
elif [[ "$runtime_id" == go ]]; then
  "$repo_root/$verify_script" "$apk" "$runtime_file"
elif [[ "$runtime_id" == openjdk ]]; then
  "$repo_root/$verify_script" "$apk" "$LINKORA_RUNTIME_PAYLOAD_ROOT/openjdk"
elif [[ "$runtime_id" == bun ]]; then
  "$repo_root/$verify_script" "$apk" "$runtime_file"
else
  "$repo_root/$verify_script" "$apk"
fi

qa_gradle_task="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" qaGradleTask 2>/dev/null || true)"
if [[ -n "$qa_gradle_task" ]]; then
  qa_apk_path="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" qaApkPath)"
  qa_apk="$repo_root/$qa_apk_path"
  mark_stage "qa-apk-packaging-start"
  if [[ -n "$gradle_project_dir" ]]; then
    "$repo_root/gradlew" -p "$repo_root/$gradle_project_dir" "${gradle_args[@]}" "$qa_gradle_task"
  else
    "$repo_root/gradlew" "${gradle_args[@]}" "$qa_gradle_task"
  fi
  mark_stage "qa-apk-packaging-pass"
  "$repo_root/$verify_script" --qa "$qa_apk" "$LINKORA_RUNTIME_PAYLOAD_ROOT/$runtime_id"
  mark_stage "qa-apk-verification-pass"
fi
device_qa_gradle_task="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" deviceQaGradleTask 2>/dev/null || true)"
if [[ -n "$device_qa_gradle_task" ]]; then
  device_qa_apk_path="$(python3 "$repo_root/scripts/runtime_build_config.py" get "$runtime_id" deviceQaApkPath)"
  device_qa_apk="$repo_root/$device_qa_apk_path"
  mark_stage "device-qa-apk-packaging-start"
  if [[ -n "$gradle_project_dir" ]]; then
    "$repo_root/gradlew" -p "$repo_root/$gradle_project_dir" "${gradle_args[@]}" "$device_qa_gradle_task"
  else
    "$repo_root/gradlew" "${gradle_args[@]}" "$device_qa_gradle_task"
  fi
  mark_stage "device-qa-apk-packaging-pass"
  "$repo_root/$verify_script" --runtime-qa "$device_qa_apk" "$LINKORA_RUNTIME_PAYLOAD_ROOT/$runtime_id"
  mark_stage "device-qa-apk-verification-pass"
fi
mark_stage "apk-verification-pass"

mark_stage "regression-tests-start"
python3 - "$repo_root/runtime-build-config.json" "$runtime_id" "$repo_root" <<'PY'
import json
import os
import subprocess
import sys

config_path, runtime_id, root = sys.argv[1:]
with open(config_path, encoding="utf-8") as stream:
    runtime = json.load(stream)["runtimes"][runtime_id]
environment = os.environ.copy()
for command in runtime["regressionCommands"]:
    print("Running regression:", " ".join(command), flush=True)
    subprocess.run(command, cwd=root, env=environment, check=True)
PY
mark_stage "regression-tests-pass"
mark_stage "candidate-pass"

printf 'Verified candidate APK: %s\n' "$apk"
printf 'Candidate native payload SHA-256: '
sha256sum "$runtime_file"
echo "The candidate was built from an isolated payload directory; checked-in runtime binaries were not changed."
