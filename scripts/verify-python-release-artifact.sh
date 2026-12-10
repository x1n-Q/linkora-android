#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
apk="${1:-$repo_root/runtime-python/build/outputs/apk/release/runtime-python-release.apk}"
expected_sha256="288715e135115657eeb56f8921ed13a302eb65bf012b72d9a0272c2aa8fb3f57"
expected_size=12908193
expected_signer="30938a07ba42ca042033a78ac75f1730a5463d780e3d9a9119a762fa540c222d"

for tool in sha256sum stat unzip; do
  command -v "$tool" >/dev/null || { echo "Missing verification tool: $tool" >&2; exit 1; }
done
[[ -f "$apk" ]] || { echo "Python release APK not found: $apk" >&2; exit 1; }

actual_sha256="$(sha256sum "$apk" | cut -d ' ' -f 1)"
[[ "$actual_sha256" == "$expected_sha256" ]] || {
  echo "Python APK hash differs from the reviewed Marketplace release pin." >&2
  exit 1
}
actual_size="$(stat -c '%s' "$apk")"
[[ "$actual_size" == "$expected_size" ]] || {
  echo "Python APK size differs from the reviewed Marketplace release pin." >&2
  exit 1
}

sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
apksigner="$(command -v apksigner || find "$sdk_root/build-tools" -mindepth 2 -maxdepth 2 -type f -name apksigner -print 2>/dev/null | sort -Vr | head -n 1)"
[[ -x "$apksigner" ]] || { echo "Android apksigner was not found." >&2; exit 1; }
"$apksigner" verify --verbose "$apk" >/dev/null
actual_signer="$("$apksigner" verify --print-certs "$apk" 2>/dev/null | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
[[ "$actual_signer" == "$expected_signer" ]] || {
  echo "Python APK does not use the reviewed Linkora production signer." >&2
  exit 1
}

temporary="$(mktemp -d)"
trap 'rm -rf "$temporary"' EXIT
unzip -p "$apk" lib/arm64-v8a/libpython_runtime.so > "$temporary/libpython_runtime.so"
unzip -p "$apk" assets/python-runtime.zip > "$temporary/python-runtime.zip"
launcher_sha256="$(sha256sum "$temporary/libpython_runtime.so" | cut -d ' ' -f 1)"
asset_sha256="$(sha256sum "$temporary/python-runtime.zip" | cut -d ' ' -f 1)"

LINKORA_PYTHON_RUNTIME_SHA256="$launcher_sha256" \
LINKORA_PYTHON_RUNTIME_ASSET_SHA256="$asset_sha256" \
  "$repo_root/scripts/verify-python-runtime.sh" "$apk"

printf 'Python release APK verified: %s bytes, SHA-256 %s, production signer %s\n' \
  "$actual_size" "$actual_sha256" "$actual_signer"
