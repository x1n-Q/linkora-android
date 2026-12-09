#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$repo_root/scripts/runtime_build_common.sh"
runtime_require_commands file grep python3 readelf sha256sum unzip
python3 "$repo_root/scripts/runtime_build_config.py" validate

qa=false
if [[ "${1:-}" == "--qa" ]]; then
  qa=true
  shift
fi
apk="${1:?Usage: verify-openjdk-runtime.sh [--qa] <apk> <payload-directory>}"
payload="${2:?Usage: verify-openjdk-runtime.sh [--qa] <apk> <payload-directory>}"
[[ -f "$apk" ]] || { echo "OpenJDK APK is missing: $apk" >&2; exit 1; }
[[ -d "$payload" ]] || { echo "OpenJDK payload directory is missing: $payload" >&2; exit 1; }

version="$(runtime_config_get openjdk version)"
version_code="$(runtime_config_get openjdk apkVersionCode)"
version_name="$(runtime_config_get openjdk apkVersionName)"
package_name="$(runtime_config_get openjdk packageName)"
if [[ "$qa" == true ]]; then
  package_name+=".qa"
  version_name+="-qa"
fi

sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
aapt=""
for candidate in "$sdk_root"/build-tools/*/aapt; do
  if [[ -x "$candidate" ]]; then aapt="$candidate"; fi
done
[[ -n "$aapt" ]] || { echo "Android SDK aapt is required." >&2; exit 1; }

badging="$("$aapt" dump badging "$apk")"
grep -Fq "package: name='$package_name' versionCode='$version_code' versionName='$version_name'" <<<"$badging" || {
  echo "OpenJDK APK identity/version does not match the pinned candidate." >&2
  exit 1
}
grep -Fq "native-code: 'arm64-v8a'" <<<"$badging" || {
  echo "OpenJDK APK is missing its ARM64 runtime launcher." >&2
  exit 1
}
manifest="$("$aapt" dump xmltree "$apk" AndroidManifest.xml)"
grep -Fq 'top.linkora.runtime.v2.BIND' <<<"$manifest" || {
  echo "OpenJDK APK does not declare the generic runtime Binder action." >&2
  exit 1
}
grep -Fq 'top.linkora.provider.ID' <<<"$manifest" || {
  echo "OpenJDK APK is missing generic runtime discovery metadata." >&2
  exit 1
}
grep -Fq 'java.jar.execution' <<<"$manifest" || {
  echo "OpenJDK APK does not advertise Java JAR execution." >&2
  exit 1
}
grep -Fq 'top.linkora.permission.BIND_MODULE' <<<"$manifest" || {
  echo "OpenJDK APK does not use Linkora's signature-protected module permission." >&2
  exit 1
}
if [[ "$qa" == true ]]; then
  grep -Fq 'top.linkora.permission.BIND_MODULE_QA' <<<"$manifest" || {
    echo "OpenJDK QA APK does not use the isolated QA signature permission." >&2
    exit 1
  }
fi

launcher="$payload/jniLibs/arm64-v8a/libjava_runtime.so"
asset="$payload/assets/openjdk-runtime.zip"
manifest_file="$payload/candidate-manifest.json"
[[ -f "$launcher" && -f "$asset" && -f "$manifest_file" ]] || {
  echo "OpenJDK payload is missing its launcher, runtime image or build manifest." >&2
  exit 1
}
entries="$(unzip -Z1 "$apk")"
for required in \
  "lib/arm64-v8a/libjava_runtime.so" \
  "assets/openjdk-runtime.zip" \
  "assets/openjdk-runtime-manifest.json"; do
  grep -Fxq "$required" <<<"$entries" || { echo "OpenJDK APK is missing $required" >&2; exit 1; }
done

expected_launcher="$(sha256sum "$launcher" | cut -d ' ' -f 1)"
expected_asset="$(sha256sum "$asset" | cut -d ' ' -f 1)"
[[ "$(unzip -p "$apk" lib/arm64-v8a/libjava_runtime.so | sha256sum | cut -d ' ' -f 1)" == "$expected_launcher" ]] || {
  echo "Packaged Java launcher differs from the verified native payload." >&2
  exit 1
}
[[ "$(unzip -p "$apk" assets/openjdk-runtime.zip | sha256sum | cut -d ' ' -f 1)" == "$expected_asset" ]] || {
  echo "Packaged OpenJDK image differs from the verified runtime asset." >&2
  exit 1
}
cmp -s "$manifest_file" <(unzip -p "$apk" assets/openjdk-runtime-manifest.json) || {
  echo "Packaged OpenJDK candidate manifest differs from the build manifest." >&2
  exit 1
}

header="$(readelf -h "$launcher")"
grep -Fq 'AArch64' <<<"$header" || { echo "Java launcher is not AArch64." >&2; exit 1; }
grep -Eq 'Type:[[:space:]]+DYN \(' <<<"$header" &&
    grep -Eq 'Entry point address:[[:space:]]+0x[1-9a-fA-F][0-9a-fA-F]*' <<<"$header" || {
  echo "Java launcher is not an Android PIE executable." >&2
  exit 1
}
program_headers="$(readelf -l "$launcher")"
grep -Fq 'INTERP' <<<"$program_headers" && grep -Fq '/system/bin/linker64' <<<"$program_headers" || {
  echo "Java launcher does not target Android's ARM64 linker." >&2
  exit 1
}
launcher_dynamic="$(readelf -d "$launcher")"
grep -Eq '\((GNU_)?HASH\)' <<<"$launcher_dynamic" || {
  echo "Java launcher is missing DT_HASH/DT_GNU_HASH required by Android's dynamic linker." >&2
  exit 1
}
file "$launcher" | grep -Fq 'ARM aarch64' || { echo "Java launcher file type is not ARM64." >&2; exit 1; }

python3 - "$asset" "$version" "$expected_launcher" "$expected_asset" "$manifest_file" <<'PY'
import hashlib
import json
import sys
import zipfile

archive_path, version, launcher_hash, asset_hash, manifest_path = sys.argv[1:]
manifest = json.load(open(manifest_path, encoding="utf-8"))
if manifest.get("runtime") != "openjdk" or manifest.get("version") != version:
    raise SystemExit("OpenJDK candidate manifest has the wrong runtime/version.")
if manifest.get("abi") != "arm64-v8a" or manifest.get("androidApi") != 26:
    raise SystemExit("OpenJDK candidate manifest has the wrong Android target.")
if manifest.get("launcherSha256") != launcher_hash or manifest.get("runtimeAssetSha256") != asset_hash:
    raise SystemExit("OpenJDK candidate manifest hashes do not match the packaged payload.")
for key in ("upstreamCommit", "upstreamTree", "buildRecipeCommit", "buildRecipeTree"):
    value = manifest.get(key, "")
    if len(value) != 40 or any(char not in "0123456789abcdef" for char in value):
        raise SystemExit(f"OpenJDK candidate manifest has an invalid {key}.")

with zipfile.ZipFile(archive_path) as archive:
    entries = archive.infolist()
    if len(entries) > 100_000:
        raise SystemExit("OpenJDK runtime image has too many ZIP entries.")
    expanded = 0
    names = set()
    for entry in entries:
        name = entry.filename.replace("\\", "/")
        parts = name.rstrip("/").split("/")
        if name.startswith("/") or not name.rstrip("/") or any(p in ("", ".", "..") for p in parts):
            raise SystemExit(f"Unsafe OpenJDK runtime archive path: {entry.filename}")
        if name in names:
            raise SystemExit(f"Duplicate OpenJDK runtime archive path: {name}")
        names.add(name)
        mode = (entry.external_attr >> 16) & 0o170000
        if mode == 0o120000:
            raise SystemExit(f"Symlink is not allowed in the runtime image: {name}")
        expanded += entry.file_size
        if expanded > 1_500 * 1024 * 1024:
            raise SystemExit("OpenJDK runtime image exceeds the extraction size limit.")
    required = {
        "release", "lib/modules", "lib/server/libjvm.so",
        "legal/java.base/LICENSE", "legal/java.base/ASSEMBLY_EXCEPTION",
    }
    missing = sorted(required - names)
    if missing:
        raise SystemExit("OpenJDK runtime image is missing required runtime/license files: " + ", ".join(missing))
    release = archive.read("release").decode("utf-8", errors="strict")
    if f'JAVA_VERSION="{version}"' not in release:
        raise SystemExit("OpenJDK image release metadata does not match the candidate version.")
    for required_file in ("legal/java.base/LICENSE", "legal/java.base/ASSEMBLY_EXCEPTION"):
        if not archive.read(required_file).strip():
            raise SystemExit(f"OpenJDK legal notice is empty: {required_file}")
PY

echo "OpenJDK runtime APK and native image verified: $apk"
printf 'Launcher SHA-256: %s\nImage SHA-256: %s\nAPK SHA-256: ' "$expected_launcher" "$expected_asset"
sha256sum "$apk" | cut -d ' ' -f 1
