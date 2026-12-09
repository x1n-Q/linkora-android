#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
runtime_dir="$repo_root/runtime-go"
config_get() {
	python3 "$repo_root/scripts/runtime_build_config.py" get go "$1"
}
python3 "$repo_root/scripts/runtime_build_config.py" validate
apk="${1:-$repo_root/$(config_get apkPath)}"
payload="${2:-$runtime_dir/build/go-payload/go/jniLibs/arm64-v8a/libgo_runtime.so}"
package_name="$(config_get packageName)"
version="$(config_get version)"
version_code="$(config_get apkVersionCode)"
version_name="$(config_get apkVersionName)"

for command in unzip sha256sum file readelf grep; do
	command -v "$command" >/dev/null || {
		echo "Missing required command: $command" >&2
		exit 1
	}
done
find_aapt() {
	local sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
	local candidate
	for candidate in "$sdk_root"/build-tools/*/aapt; do
		if [[ -x "$candidate" ]]; then
			printf '%s\n' "$candidate"
			return 0
		fi
	done
	command -v aapt
}
aapt="$(find_aapt)" || { echo "Android SDK aapt is required for APK manifest verification." >&2; exit 1; }
[[ -f "$apk" ]] || { echo "Go runtime APK is missing: $apk" >&2; exit 1; }
[[ -f "$payload" ]] || { echo "Go runtime payload is missing: $payload" >&2; exit 1; }

badging="$("$aapt" dump badging "$apk")"
grep -Fq "package: name='$package_name' versionCode='$version_code' versionName='$version_name'" <<<"$badging" || {
	echo "Go APK package/version does not match runtime-build-config.json." >&2
	exit 1
}
manifest_tree="$("$aapt" dump xmltree "$apk" AndroidManifest.xml)"
grep -Eq 'A: android:hasCode\([^)]*\)=\(type 0x12\)0x0([[:space:]]|$)' <<<"$manifest_tree" || {
	echo "Go runtime APK must set android:hasCode=false." >&2
	exit 1
}
if grep -Eq '^[[:space:]]*E: (activity|service|receiver|provider)([[:space:]]|$)' <<<"$manifest_tree"; then
	echo "Code-free Go runtime APK must not declare Android components." >&2
	exit 1
fi

entries="$(unzip -Z1 "$apk")"
for required in \
	AndroidManifest.xml \
	lib/arm64-v8a/libgo_runtime.so \
	assets/licenses/GO-LICENSE.txt; do
	grep -Fxq "$required" <<<"$entries" || {
		echo "Go runtime APK is missing $required" >&2
		exit 1
	}
done

apk_payload_sha="$(unzip -p "$apk" lib/arm64-v8a/libgo_runtime.so | sha256sum | cut -d ' ' -f 1)"
expected_payload_sha="$(sha256sum "$payload" | cut -d ' ' -f 1)"
[[ "$apk_payload_sha" == "$expected_payload_sha" ]] || {
	echo "APK Go executable differs from the verified build payload." >&2
	exit 1
}
apk_license_sha="$(unzip -p "$apk" assets/licenses/GO-LICENSE.txt | sha256sum | cut -d ' ' -f 1)"
source_license_sha="$(sha256sum "$runtime_dir/src/main/assets/licenses/GO-LICENSE.txt" | cut -d ' ' -f 1)"
[[ "$apk_license_sha" == "$source_license_sha" ]] || {
	echo "APK Go license notice differs from source." >&2
	exit 1
}

header="$(readelf -h "$payload")"
grep -Fq 'AArch64' <<<"$header" || { echo "Go payload is not ARM64." >&2; exit 1; }
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header" || {
	echo "Go payload is not a PIE executable." >&2
	exit 1
}
program_headers="$(readelf -l "$payload")"
grep -Fq '/system/bin/linker64' <<<"$program_headers" || {
	echo "Go payload does not target Android's ARM64 dynamic linker." >&2
	exit 1
}
file "$payload" | grep -Fq 'ARM aarch64' || {
	echo "file(1) does not recognize Go payload as ARM64." >&2
	exit 1
}

echo "Go executable/APK integrity verified."
printf 'Payload SHA-256: %s\nAPK SHA-256: ' "$expected_payload_sha"
sha256sum "$apk" | cut -d ' ' -f 1
