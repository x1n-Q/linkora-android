#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
apk="${1:-$repo_root/runtime-valkey/build/outputs/apk/debug/LinkoraValkeyCandidate-debug.apk}"
payload="${2:-}"
expected_sha256="${LINKORA_VALKEY_RUNTIME_SHA256:-}"

find_android_tool() {
  local name="$1" sdk_root candidate
  if command -v "$name" >/dev/null 2>&1; then
    command -v "$name"
    return
  fi
  sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
  while IFS= read -r candidate; do
    if [[ -x "$candidate" ]]; then
      printf '%s\n' "$candidate"
      return
    fi
  done < <(find "$sdk_root/build-tools" -mindepth 2 -maxdepth 2 -type f -name "$name" -print 2>/dev/null | sort -Vr)
  echo "Missing Android SDK verification tool: $name" >&2
  return 1
}

[[ -f "$apk" ]] || {
  echo "Valkey candidate APK not found: $apk" >&2
  exit 1
}
package_name="$(python3 "$repo_root/scripts/runtime_build_config.py" get valkey packageName)"
runtime_version="$(python3 "$repo_root/scripts/runtime_build_config.py" get valkey version)"
version_code="$(python3 "$repo_root/scripts/runtime_build_config.py" get valkey apkVersionCode)"
version_name="$(python3 "$repo_root/scripts/runtime_build_config.py" get valkey apkVersionName)"
[[ "$expected_sha256" =~ ^[a-f0-9]{64}$ ]] || {
  echo "LINKORA_VALKEY_RUNTIME_SHA256 must contain the ARM64 executable SHA-256." >&2
  exit 1
}
[[ -z "$payload" || -f "$payload" ]] || {
  echo "Valkey executable candidate not found: $payload" >&2
  exit 1
}
aapt="$(find_android_tool aapt)"
apksigner="$(find_android_tool apksigner)"
for tool in unzip sha256sum readelf grep cmp; do
  command -v "$tool" >/dev/null || {
    echo "Missing required verification command: $tool" >&2
    exit 1
  }
done

badging="$("$aapt" dump badging "$apk")"
grep -Fq "package: name='$package_name'" <<<"$badging" || {
  echo "Valkey APK package identity does not match." >&2
  exit 1
}
grep -Fq "versionCode='$version_code'" <<<"$badging" || {
  echo "Valkey APK versionCode does not match the pinned candidate." >&2
  exit 1
}
grep -Fq "versionName='$version_name'" <<<"$badging" || {
  echo "Valkey APK versionName does not match the pinned release." >&2
  exit 1
}
grep -Fq "native-code: 'arm64-v8a'" <<<"$badging" || {
  echo "Valkey APK does not declare the ARM64 ABI." >&2
  exit 1
}
"$apksigner" verify "$apk" >/dev/null
manifest="$("$aapt" dump xmltree "$apk" AndroidManifest.xml)"
grep -Fq 'android:hasCode(0x0101000c)=(type 0x12)0x0' <<<"$manifest" || {
  echo "Valkey APK is not a code-free runtime pack." >&2
  exit 1
}
for component in 'E: activity ' 'E: service ' 'E: receiver ' 'E: provider '; do
  if grep -Fq "$component" <<<"$manifest"; then
    echo "Valkey code-free pack declares an Android component: $component" >&2
    exit 1
  fi
done
for metadata in \
  '"top.linkora.runtime.ID"' '"valkey"' \
  '"top.linkora.runtime.PROTOCOL"' '0x1' \
  '"top.linkora.runtime.VERSION"' "\"$runtime_version\"" \
  '"top.linkora.runtime.ABI"' '"arm64-v8a"' \
  '"top.linkora.runtime.EXECUTABLE"' '"libvalkey_runtime.so"'; do
  grep -Fq "$metadata" <<<"$manifest" || {
    echo "Valkey runtime metadata is missing $metadata." >&2
    exit 1
  }
done

archive_entries="$(unzip -Z1 "$apk")"
grep -Fxq 'lib/arm64-v8a/libvalkey_runtime.so' <<<"$archive_entries" || {
  echo "Valkey APK is missing its ARM64 server executable." >&2
  exit 1
}
grep -Fxq 'assets/licenses/VALKEY-COPYING.txt' <<<"$archive_entries" || {
  echo "Valkey APK is missing its BSD license notice." >&2
  exit 1
}
temporary="$(mktemp -d)"
unzip -p "$apk" lib/arm64-v8a/libvalkey_runtime.so > "$temporary/libvalkey_runtime.so"
apk_payload_sha256="$(sha256sum "$temporary/libvalkey_runtime.so" | awk '{print $1}')"
[[ "$apk_payload_sha256" == "$expected_sha256" ]] || {
  echo "Packaged Valkey executable does not match the expected SHA-256." >&2
  exit 1
}
if [[ -n "$payload" ]]; then
  cmp -s "$payload" "$temporary/libvalkey_runtime.so" || {
    echo "APK payload differs from the native build candidate." >&2
    exit 1
  }
fi
header="$(readelf -h "$temporary/libvalkey_runtime.so")"
grep -Fq 'AArch64' <<<"$header"
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header"
grep -Fq '/system/bin/linker64' <<<"$(readelf -l "$temporary/libvalkey_runtime.so")"

printf 'Valkey code-free APK verified: %s %s (ARM64/API 26 candidate)\n' "$package_name" "$runtime_version"
printf 'Executable SHA-256: %s\n' "$apk_payload_sha256"
