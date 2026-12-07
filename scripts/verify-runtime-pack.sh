#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
apk="${1:-$repo_root/runtime-node/build/outputs/apk/debug/runtime-node-debug.apk}"

for command in unzip sha256sum cut; do
  command -v "$command" >/dev/null || {
    echo "Missing required command: $command" >&2
    exit 1
  }
done

"$repo_root/scripts/verify-bundled-runtime.sh"
[[ -f "$apk" ]] || {
  echo "Runtime pack APK is missing: $apk" >&2
  exit 1
}

entries="$(unzip -Z1 "$apk")"
for required in \
  lib/arm64-v8a/libnode_runtime.so \
  lib/arm64-v8a/libc++_shared.so \
  assets/node/npm.zip \
  assets/Node.js-LICENSE.txt \
  assets/npm-LICENSE.txt \
  assets/Android-NDK-NOTICE.txt \
  AndroidManifest.xml; do
  grep -Fxq "$required" <<<"$entries" || {
    echo "Runtime pack APK is missing $required" >&2
    exit 1
  }
done

node_runtime_sha256="${LINKORA_NODE_RUNTIME_SHA256:-c03a6a63832dc27dec14d6879a194242c7f2142301471c18d67354fe137d2b6a}"
node_cxx_sha256="${LINKORA_NODE_CXX_SHA256:-cd61762848882a16c8244c964a6f396c0caa0b440588a210ce9cc4ab0e6d9f0c}"
for artifact in \
  "lib/arm64-v8a/libnode_runtime.so:$node_runtime_sha256" \
  "lib/arm64-v8a/libc++_shared.so:$node_cxx_sha256"; do
  entry="${artifact%%:*}"
  expected="${artifact#*:}"
  actual="$(unzip -p "$apk" "$entry" | sha256sum | cut -d ' ' -f 1)"
  if [[ "$actual" != "$expected" ]]; then
    echo "Runtime pack APK contains an unexpected native library: $entry" >&2
    exit 1
  fi
done

echo "Node.js Runtime Pack APK verified: $(basename "$apk")"
