#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
qa_mode=""
if [[ "${1:-}" == "--qa" ]]; then
  qa_mode="qa"
  shift
elif [[ "${1:-}" == "--runtime-qa" ]]; then
  qa_mode="runtimeQa"
  shift
fi
apk="${1:-$repo_root/runtime-python/build/outputs/apk/debug/runtime-python-debug.apk}"
payload="${2:-${LINKORA_RUNTIME_PAYLOAD_ROOT:-$repo_root/runtime-payloads}/python}"
expected_package="$(python3 "$repo_root/scripts/runtime_build_config.py" get python packageName)"
expected_version="$(python3 "$repo_root/scripts/runtime_build_config.py" get python version)"
expected_version_code="$(python3 "$repo_root/scripts/runtime_build_config.py" get python apkVersionCode)"
expected_abi="$(python3 "$repo_root/scripts/runtime_build_config.py" get python android.abi)"
expected_executable_sha256="${LINKORA_PYTHON_RUNTIME_SHA256:-}"
expected_asset_sha256="${LINKORA_PYTHON_RUNTIME_ASSET_SHA256:-}"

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
[[ -f "$apk" ]] || { echo "Python Binder APK not found: $apk" >&2; exit 1; }
[[ "$expected_executable_sha256" =~ ^[a-f0-9]{64}$ ]] || {
  echo "LINKORA_PYTHON_RUNTIME_SHA256 must identify the staged launcher." >&2; exit 1;
}
[[ "$expected_asset_sha256" =~ ^[a-f0-9]{64}$ ]] || {
  echo "LINKORA_PYTHON_RUNTIME_ASSET_SHA256 must identify the staged stdlib archive." >&2; exit 1;
}

qa_suffix=""
expected_permission="top.linkora.permission.BIND_MODULE"
if [[ "$qa_mode" == "qa" ]]; then
  expected_package+=".qa"
  qa_suffix="-qa"
  expected_permission="top.linkora.permission.BIND_MODULE_QA"
elif [[ "$qa_mode" == "runtimeQa" ]]; then
  expected_package+=".runtimeqa"
  qa_suffix="-runtime-qa"
  expected_permission="top.linkora.permission.BIND_MODULE_RUNTIME_QA"
fi
expected_version_name="$expected_version-$expected_version_code$qa_suffix"
badging="$("$aapt" dump badging "$apk")"
grep -Fq "package: name='$expected_package' versionCode='$expected_version_code' versionName='$expected_version_name'" <<<"$badging" || {
  echo "Python APK identity/version does not match $expected_package ($expected_version_name)." >&2; exit 1;
}
grep -Fq "sdkVersion:'$(python3 "$repo_root/scripts/runtime_build_config.py" get python android.api)'" <<<"$badging" || {
  echo "Python APK minSdk does not match the configured Android API." >&2; exit 1;
}
grep -Fq "native-code: '$expected_abi'" <<<"$badging" || {
  echo "Python APK does not include the configured $expected_abi ABI." >&2; exit 1;
}
"$apksigner" verify "$apk" >/dev/null

manifest="$("$aapt" dump xmltree "$apk" AndroidManifest.xml)"
for required in \
  'top.linkora.runtime.v2.BIND' \
  "$expected_permission" \
  'top.linkora.provider.ID' \
  'top.linkora.runtime.python' \
  'top.linkora.provider.PROTOCOL_MIN' \
  'top.linkora.provider.PROTOCOL_MAX' \
  'top.linkora.provider.PROVIDES' \
  'python.script.execution' \
  'runtime.status' \
  'runtime.control' \
  'top.linkora.runtime.python.OPEN'; do
  grep -Fq "$required" <<<"$manifest" || {
    echo "Python Binder APK is missing required discovery or authorization metadata: $required" >&2; exit 1;
  }
done
grep -Fq "$expected_permission" <<<"$manifest" || {
  echo "Python Binder APK does not declare expected authorization permission: $expected_permission" >&2; exit 1;
}
if [[ -z "$qa_mode" ]] && grep -Eq 'top.linkora.permission.BIND_MODULE_(QA|RUNTIME_QA)' <<<"$manifest"; then
  echo "Production/debug Python APK unexpectedly uses a QA Binder permission." >&2; exit 1
fi

temporary="$(mktemp -d)"
trap 'rm -rf "$temporary"' EXIT
unzip -p "$apk" "lib/$expected_abi/libpython_runtime.so" > "$temporary/libpython_runtime.so"
unzip -p "$apk" assets/python-runtime.zip > "$temporary/python-runtime.zip"
actual_executable_sha256="$(sha256sum "$temporary/libpython_runtime.so" | cut -d ' ' -f 1)"
actual_asset_sha256="$(sha256sum "$temporary/python-runtime.zip" | cut -d ' ' -f 1)"
[[ "$actual_executable_sha256" == "$expected_executable_sha256" ]] || { echo "Python launcher hash mismatch." >&2; exit 1; }
[[ "$actual_asset_sha256" == "$expected_asset_sha256" ]] || { echo "Python stdlib archive hash mismatch." >&2; exit 1; }

entries="$(unzip -Z1 "$apk")"
[[ "$entries" == *$'\nclasses.dex\n'* || "$entries" == classes.dex* ]] || {
  echo "Python Binder APK is missing compiled Android service code." >&2; exit 1;
}
python3 - "$repo_root/runtime-build-config.json" "$temporary/python-runtime.zip" "$expected_abi" "$apk" <<'PY'
import hashlib
import json
import subprocess
import sys
import zipfile

config_path, runtime_zip, abi, apk = sys.argv[1:]
config = json.load(open(config_path, encoding="utf-8"))["runtimes"]["python"]
expected_libraries = set(config["nativeLibraries"])
with zipfile.ZipFile(apk) as package:
    packaged = {name.rsplit("/", 1)[-1] for name in package.namelist()
                if name.startswith(f"lib/{abi}/") and name.endswith(".so")}
    missing = expected_libraries - packaged
    if missing:
        raise SystemExit(f"Python APK is missing configured native libraries: {sorted(missing)}")
    if "assets/licenses/CPython-LICENSE.txt" not in package.namelist():
        raise SystemExit("Python APK is missing its CPython license.")
    if "assets/licenses/Python-stdlib-LICENSE.txt" not in package.namelist():
        raise SystemExit("Python APK is missing its standard-library license.")
    if "assets/licenses/Python-ANDROID-DEPENDENCIES.txt" not in package.namelist():
        raise SystemExit("Python APK is missing Android dependency notices.")
    if "assets/licenses/Android-NDK-NOTICE.txt" not in package.namelist():
        raise SystemExit("Python APK is missing the NDK notice.")
    for library in expected_libraries:
        path = f"lib/{abi}/{library}"
        data = package.read(path)
        if len(data) < 4 or data[:4] != b"\x7fELF":
            raise SystemExit(f"Packaged runtime library is not ELF: {library}")

required_modules = {
    "python3.14/encodings/__init__.py", "python3.14/http/server.py",
    "python3.14/sqlite3/__init__.py", "python3.14/subprocess.py",
    "python3.14/ssl.py", "python3.14/venv/__init__.py",
}
with zipfile.ZipFile(runtime_zip) as archive:
    names = set(archive.namelist())
    if required_modules - names:
        raise SystemExit(f"Python stdlib misses modules: {sorted(required_modules - names)}")
    if any(name.startswith("python3.14/lib-dynload/") and name.endswith(".so") for name in names):
        raise SystemExit("Native CPython extensions must be packaged in the APK lib directory, not the stdlib ZIP.")
    if any(name.startswith("python3.14/test/") for name in names):
        raise SystemExit("The upstream CPython test suite must not be packaged.")
PY

header="$(readelf -h "$temporary/libpython_runtime.so")"
grep -Fq 'AArch64' <<<"$header"
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header"
program_headers="$(readelf -l "$temporary/libpython_runtime.so")"
grep -Fq '/system/bin/linker64' <<<"$program_headers"
file "$temporary/libpython_runtime.so" | grep -Fq 'ARM aarch64'

if [[ -d "$payload/jniLibs/$expected_abi" ]]; then
  for library in "$payload/jniLibs/$expected_abi"/*.so; do
    [[ -f "$library" ]] || continue
    entry="lib/$expected_abi/${library##*/}"
    expected="$(sha256sum "$library" | cut -d ' ' -f 1)"
    actual="$(unzip -p "$apk" "$entry" | sha256sum | cut -d ' ' -f 1)"
    [[ "$actual" == "$expected" ]] || { echo "Python APK payload mismatch: ${library##*/}" >&2; exit 1; }
  done
  cmp -s "$payload/assets/python-runtime.zip" "$temporary/python-runtime.zip" || {
    echo "Packaged Python stdlib differs from the staged candidate." >&2; exit 1;
  }
fi

printf 'Python Binder APK verified: %s %s (%s), %s native libraries, API %s+\n' \
  "$expected_package" "$expected_version" "$expected_version_name" \
  "$(grep -c '^lib/' <<<"$entries")" "$(python3 "$repo_root/scripts/runtime_build_config.py" get python android.api)"
printf 'CPython launcher SHA-256: %s\nStdlib archive SHA-256: %s\n' \
  "$actual_executable_sha256" "$actual_asset_sha256"
