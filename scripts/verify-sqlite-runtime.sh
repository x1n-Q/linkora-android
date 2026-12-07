#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
apk="${1:-$repo_root/runtime-sqlite/build/outputs/apk/qa/runtime-sqlite-qa.apk}"
expected_package="$(python3 "$repo_root/scripts/runtime_build_config.py" get sqlite packageName)"
expected_version="$(python3 "$repo_root/scripts/runtime_build_config.py" get sqlite version)"
expected_payload_sha256="${LINKORA_SQLITE_RUNTIME_SHA256:-}"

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
  echo "Missing required Android SDK verification tool: $name" >&2
  return 1
}

aapt="$(find_android_tool aapt)"
apksigner="$(find_android_tool apksigner)"
for tool in unzip sha256sum readelf; do
  command -v "$tool" >/dev/null || {
    echo "Missing required verification tool: $tool" >&2
    exit 1
  }
done
[[ -f "$apk" ]] || {
  echo "SQLite runtime APK not found: $apk" >&2
  exit 1
}
[[ "$expected_payload_sha256" =~ ^[a-f0-9]{64}$ ]] || {
  echo "LINKORA_SQLITE_RUNTIME_SHA256 must contain the native candidate's SHA-256." >&2
  exit 1
}

badging="$("$aapt" dump badging "$apk")"
grep -Fq "package: name='$expected_package'" <<<"$badging" || {
  echo "SQLite APK package identity does not match $expected_package." >&2
  exit 1
}
grep -Fq "native-code: 'arm64-v8a'" <<<"$badging" || {
  echo "SQLite APK does not contain the ARM64 ABI declaration." >&2
  exit 1
}
"$apksigner" verify "$apk" >/dev/null
manifest="$("$aapt" dump xmltree "$apk" AndroidManifest.xml)"
grep -Fq 'android:hasCode(0x0101000c)=(type 0x12)0x0' <<<"$manifest" || {
  echo "SQLite runtime APK is not code-free." >&2
  exit 1
}
for component in 'E: activity ' 'E: service ' 'E: receiver ' 'E: provider '; do
  if grep -Fq "$component" <<<"$manifest"; then
    echo "SQLite code-free pack declares an Android component: $component" >&2
    exit 1
  fi
done
for metadata in \
  '"top.linkora.runtime.ID"' '"sqlite"' \
  '"top.linkora.runtime.PROTOCOL"' '0x1' \
  '"top.linkora.runtime.VERSION"' "\"$expected_version\"" \
  '"top.linkora.runtime.ABI"' '"arm64-v8a"' \
  '"top.linkora.runtime.EXECUTABLE"' '"libsqlite3_runtime.so"'; do
  grep -Fq "$metadata" <<<"$manifest" || {
    echo "SQLite code-free pack is missing runtime manifest metadata: $metadata" >&2
    exit 1
  }
done

temporary="$(mktemp -d)"
trap 'rm -rf "$temporary"' EXIT
unzip -p "$apk" lib/arm64-v8a/libsqlite3_runtime.so > "$temporary/libsqlite3_runtime.so"
actual_sha256="$(sha256sum "$temporary/libsqlite3_runtime.so" | cut -d ' ' -f 1)"
[[ "$actual_sha256" == "$expected_payload_sha256" ]] || {
  echo "SQLite payload digest mismatch: expected $expected_payload_sha256, got $actual_sha256." >&2
  exit 1
}
header="$(readelf -h "$temporary/libsqlite3_runtime.so")"
grep -Fq 'AArch64' <<<"$header"
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header"
unzip -Z1 "$apk" > "$temporary/archive-entries.txt"
grep -Fxq 'assets/licenses/sqlite-public-domain.txt' "$temporary/archive-entries.txt" || {
  echo "SQLite APK is missing its public-domain notice." >&2
  exit 1
}

printf 'SQLite runtime APK identity and ARM64 payload verified: %s (%s)\n' "$expected_package" "$expected_version"
printf 'Packaged executable SHA-256: %s\n' "$actual_sha256"
