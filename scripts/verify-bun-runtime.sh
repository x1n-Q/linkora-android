#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
apk="${1:-$repo_root/runtime-bun/build/outputs/apk/debug/LinkoraBunRuntime-debug.apk}"
payload="${2:-$repo_root/runtime-bun/build/bun-payload/bun/jniLibs/arm64-v8a/libbun_runtime.so}"
config_get() { python3 "$repo_root/scripts/runtime_build_config.py" get bun "$1"; }
python3 "$repo_root/scripts/runtime_build_config.py" validate

package_name="$(config_get packageName)"
version="$(config_get version)"
version_code="$(config_get apkVersionCode)"
version_name="$(config_get apkVersionName)"
license_path="$(config_get releaseVerification.licensePath)"
license_sha="$(config_get releaseVerification.licenseSha256)"
for command in unzip sha256sum readelf grep; do
  command -v "$command" >/dev/null || { echo "Missing required verifier command: $command" >&2; exit 1; }
done

find_android_tool() {
  local name="$1" sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}" candidate
  if command -v "$name" >/dev/null 2>&1; then command -v "$name"; return; fi
  while IFS= read -r candidate; do
    if [[ -x "$candidate" ]]; then printf '%s\n' "$candidate"; return; fi
  done < <(find "$sdk_root/build-tools" -mindepth 2 -maxdepth 2 -type f -name "$name" -print 2>/dev/null | sort -Vr)
  echo "Missing Android SDK tool: $name" >&2
  return 1
}

aapt="$(find_android_tool aapt)"
apksigner="$(find_android_tool apksigner)"
[[ -f "$apk" && -f "$payload" ]] || { echo "Bun APK or verified payload is missing." >&2; exit 1; }
badging="$("$aapt" dump badging "$apk")"
grep -Fq "package: name='$package_name' versionCode='$version_code' versionName='$version_name'" <<<"$badging" || {
  echo "Bun APK identity/version does not match runtime-build-config.json." >&2
  exit 1
}
grep -Fq "native-code: 'arm64-v8a'" <<<"$badging" || { echo "Bun APK lacks ARM64." >&2; exit 1; }
"$apksigner" verify "$apk" >/dev/null
manifest="$("$aapt" dump xmltree "$apk" AndroidManifest.xml)"
grep -Eq 'A: android:hasCode\([^)]*\)=\(type 0x12\)0x0([[:space:]]|$)' <<<"$manifest" || {
  echo "Bun runtime APK must be code-free." >&2
  exit 1
}
if grep -Eq '^[[:space:]]*E: (activity|service|receiver|provider)([[:space:]]|$)' <<<"$manifest"; then
  echo "Code-free Bun APK must not declare Android components." >&2
  exit 1
fi
for metadata in '"top.linkora.runtime.ID"' '"bun"' \
  '"top.linkora.runtime.PROTOCOL"' '0x1' \
  '"top.linkora.runtime.VERSION"' "\"$version\"" \
  '"top.linkora.runtime.ABI"' '"arm64-v8a"' \
  '"top.linkora.runtime.EXECUTABLE"' '"libbun_runtime.so"'; do
  grep -Fq "$metadata" <<<"$manifest" || { echo "Bun manifest metadata missing: $metadata" >&2; exit 1; }
done

temporary="$(mktemp -d)"
trap 'rm -rf -- "$temporary"' EXIT
entries="$(unzip -Z1 "$apk")"
for entry in AndroidManifest.xml lib/arm64-v8a/libbun_runtime.so assets/licenses/BUN-LICENSE.md; do
  grep -Fxq "$entry" <<<"$entries" || { echo "Bun APK is missing $entry" >&2; exit 1; }
done
unzip -p "$apk" lib/arm64-v8a/libbun_runtime.so > "$temporary/libbun_runtime.so"
unzip -p "$apk" assets/licenses/BUN-LICENSE.md > "$temporary/BUN-LICENSE.md"
apk_payload_sha="$(sha256sum "$temporary/libbun_runtime.so" | cut -d ' ' -f 1)"
payload_sha="$(sha256sum "$payload" | cut -d ' ' -f 1)"
[[ "$apk_payload_sha" == "$payload_sha" ]] || { echo "Bun APK payload differs from the verified binary." >&2; exit 1; }
[[ "$(sha256sum "$temporary/BUN-LICENSE.md" | cut -d ' ' -f 1)" == "$license_sha" ]] || {
  echo "Bun APK license notice differs from the pinned upstream notice at $license_path." >&2
  exit 1
}
header="$(readelf -h "$temporary/libbun_runtime.so")"
grep -Fq 'AArch64' <<<"$header"
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header"
grep -Fq '/system/bin/linker64' <<<"$(readelf -l "$temporary/libbun_runtime.so")"

printf 'Bun code-free APK identity and embedded ARM64 payload verified: %s %s\n' "$package_name" "$version"
printf 'Payload SHA-256: %s\nAPK SHA-256: ' "$payload_sha"
sha256sum "$apk" | cut -d ' ' -f 1
