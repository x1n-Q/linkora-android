#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
apk="${1:-$repo_root/runtime-python/build/outputs/apk/debug/runtime-python-debug.apk}"
expected_package="$(python3 "$repo_root/scripts/runtime_build_config.py" get python packageName)"
expected_version="$(python3 "$repo_root/scripts/runtime_build_config.py" get python version)"
expected_executable_sha256="${LINKORA_PYTHON_RUNTIME_SHA256:-}"
expected_asset_sha256="${LINKORA_PYTHON_RUNTIME_ASSET_SHA256:-}"
payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:-$repo_root/runtime-payloads}"

find_android_tool() {
  local name="$1" sdk_root candidate
  if command -v "$name" >/dev/null 2>&1; then
    command -v "$name"
    return
  fi
  sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
  while IFS= read -r candidate; do
    if [[ -x "$candidate" ]]; then printf '%s\n' "$candidate"; return; fi
  done < <(find "$sdk_root/build-tools" -mindepth 2 -maxdepth 2 -type f -name "$name" -print 2>/dev/null | sort -Vr)
  echo "Missing Android SDK verification tool: $name" >&2
  return 1
}

aapt="$(find_android_tool aapt)"
apksigner="$(find_android_tool apksigner)"
for tool in unzip sha256sum readelf python3; do
  command -v "$tool" >/dev/null || { echo "Missing verification tool: $tool" >&2; exit 1; }
done
[[ -f "$apk" ]] || { echo "Python runtime APK not found: $apk" >&2; exit 1; }
[[ "$expected_executable_sha256" =~ ^[a-f0-9]{64}$ ]] || {
  echo "LINKORA_PYTHON_RUNTIME_SHA256 must identify the fresh launcher." >&2; exit 1;
}
[[ "$expected_asset_sha256" =~ ^[a-f0-9]{64}$ ]] || {
  echo "LINKORA_PYTHON_RUNTIME_ASSET_SHA256 must identify the fresh stdlib archive." >&2; exit 1;
}

badging="$("$aapt" dump badging "$apk")"
grep -Fq "package: name='$expected_package'" <<<"$badging"
grep -Fq "versionName='$expected_version-" <<<"$badging"
grep -Fq "native-code: 'arm64-v8a'" <<<"$badging"
"$apksigner" verify "$apk" >/dev/null
manifest="$("$aapt" dump xmltree "$apk" AndroidManifest.xml)"
grep -Fq 'android:hasCode(0x0101000c)=(type 0x12)0x0' <<<"$manifest" || {
  echo "Python runtime APK is not code-free." >&2; exit 1;
}
for component in 'E: activity ' 'E: service ' 'E: receiver ' 'E: provider '; do
  if grep -Fq "$component" <<<"$manifest"; then
    echo "Python pack unexpectedly declares Android component: $component" >&2; exit 1
  fi
done
for metadata in \
  '"top.linkora.runtime.ID"' '"python"' \
  '"top.linkora.runtime.PROTOCOL"' '0x1' \
  '"top.linkora.runtime.VERSION"' "\"$expected_version\"" \
  '"top.linkora.runtime.ABI"' '"arm64-v8a"' \
  '"top.linkora.runtime.EXECUTABLE"' '"libpython_runtime.so"'; do
  grep -Fq "$metadata" <<<"$manifest" || { echo "Python pack missing metadata: $metadata" >&2; exit 1; }
done

temporary="$(mktemp -d)"
trap 'rm -rf "$temporary"' EXIT
unzip -p "$apk" lib/arm64-v8a/libpython_runtime.so > "$temporary/libpython_runtime.so"
unzip -p "$apk" assets/python-runtime.zip > "$temporary/python-runtime.zip"
actual_executable_sha256="$(sha256sum "$temporary/libpython_runtime.so" | cut -d ' ' -f 1)"
actual_asset_sha256="$(sha256sum "$temporary/python-runtime.zip" | cut -d ' ' -f 1)"
[[ "$actual_executable_sha256" == "$expected_executable_sha256" ]] || { echo "Python launcher hash mismatch." >&2; exit 1; }
[[ "$actual_asset_sha256" == "$expected_asset_sha256" ]] || { echo "Python stdlib archive hash mismatch." >&2; exit 1; }

entries="$(unzip -Z1 "$apk")"
for required in \
  lib/arm64-v8a/libpython3.14.so lib/arm64-v8a/libssl_python.so \
  lib/arm64-v8a/libcrypto_python.so lib/arm64-v8a/libsqlite3_python.so \
  assets/python-runtime.zip assets/licenses/CPython-LICENSE.txt \
  assets/licenses/Python-stdlib-LICENSE.txt \
  assets/licenses/Python-ANDROID-DEPENDENCIES.txt \
  assets/licenses/Android-NDK-NOTICE.txt; do
  grep -Fxq "$required" <<<"$entries" || { echo "Python APK is missing $required" >&2; exit 1; }
done
native_count="$(grep -Ec '^lib/arm64-v8a/[^/]+\.so$' <<<"$entries")"
(( native_count >= 50 )) || { echo "Only $native_count ARM64 libraries are packaged." >&2; exit 1; }
python3 - "$temporary/python-runtime.zip" <<'PY'
import sys
import zipfile

required = {
    "python3.14/encodings/__init__.py", "python3.14/http/server.py",
    "python3.14/sqlite3/__init__.py", "python3.14/subprocess.py",
    "python3.14/ssl.py", "python3.14/venv/__init__.py",
}
with zipfile.ZipFile(sys.argv[1]) as archive:
    names = set(archive.namelist())
    missing = required - names
    if missing:
        raise SystemExit(f"Python stdlib archive misses: {sorted(missing)}")
    if any(name.startswith("python3.14/lib-dynload/") and name.endswith(".so") for name in names):
        raise SystemExit("CPython extension modules must be packaged under lib/arm64-v8a, not the ZIP.")
    if any(name.startswith("python3.14/test/") for name in names):
        raise SystemExit("Python stdlib archive includes the upstream test suite.")
PY

header="$(readelf -h "$temporary/libpython_runtime.so")"
grep -Fq 'AArch64' <<<"$header"
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header"
program_headers="$(readelf -l "$temporary/libpython_runtime.so")"
grep -Fq '/system/bin/linker64' <<<"$program_headers"

payload_libs="$payload_root/python/jniLibs/arm64-v8a"
if [[ -d "$payload_libs" ]]; then
  for library in "$payload_libs"/*.so; do
    entry="lib/arm64-v8a/${library##*/}"
    expected="$(sha256sum "$library" | cut -d ' ' -f 1)"
    actual="$(unzip -p "$apk" "$entry" | sha256sum | cut -d ' ' -f 1)"
    [[ "$actual" == "$expected" ]] || { echo "APK payload mismatch: ${library##*/}" >&2; exit 1; }
  done
fi

printf 'CPython code-free APK verified: %s %s, %s ARM64 native libraries\n' "$expected_package" "$expected_version" "$native_count"
printf 'Launcher SHA-256: %s\nStdlib archive SHA-256: %s\n' "$actual_executable_sha256" "$actual_asset_sha256"
