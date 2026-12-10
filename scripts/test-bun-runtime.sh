#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
python3 "$repo_root/scripts/runtime_build_config.py" validate
apk="$repo_root/$(python3 "$repo_root/scripts/runtime_build_config.py" get bun apkPath)"
payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:-$repo_root/runtime-bun-modular/build/bun-payload}"
payload="$payload_root/bun/jniLibs/arm64-v8a/libbun_runtime.so"
[[ -f "$apk" && -f "$payload" ]] || {
  echo "Build the Bun candidate before running its artifact regression." >&2
  exit 1
}
"$repo_root/scripts/verify-bun-runtime.sh" "$apk" "$payload"
printf 'Bun host artifact regression passed. JavaScript, TypeScript, HTTP, lifecycle and resource execution require Android device instrumentation.\n'
