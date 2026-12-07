#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
apk="${1:-}"
payload="${2:-}"
config_get() {
  python3 "$repo_root/scripts/runtime_build_config.py" get nginx "$1"
}
python3 "$repo_root/scripts/runtime_build_config.py" validate
version="$(config_get version)"
expected_version_code="$(config_get apkVersionCode)"
package_name="$(config_get packageName)"
expected_sha256="${LINKORA_NGINX_RUNTIME_SHA256:-}"

[[ "$expected_version_code" =~ ^[1-9][0-9]*$ ]] || {
  echo "LINKORA_NGINX_APK_VERSION_CODE must be a positive integer." >&2
  exit 1
}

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

[[ -f "$apk" && -f "$payload" ]] || {
  echo "Usage: $0 <candidate-apk> <native-payload>" >&2
  exit 2
}
[[ "$expected_sha256" =~ ^[a-f0-9]{64}$ ]] || {
  echo "LINKORA_NGINX_RUNTIME_SHA256 must contain the candidate payload SHA-256." >&2
  exit 1
}
aapt="$(find_android_tool aapt)"
apksigner="$(find_android_tool apksigner)"
for tool in unzip sha256sum file readelf grep; do
  command -v "$tool" >/dev/null || {
    echo "Missing required verification tool: $tool" >&2
    exit 1
  }
done

[[ "$(sha256sum "$payload" | cut -d ' ' -f 1)" == "$expected_sha256" ]] || {
  echo "Native candidate digest does not match LINKORA_NGINX_RUNTIME_SHA256." >&2
  exit 1
}
file "$payload" | grep -Fq 'ARM aarch64' || {
  echo "NGINX payload is not an ARM64 ELF executable." >&2
  exit 1
}
header="$(readelf -h "$payload")"
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header" || {
  echo "NGINX payload is not a position-independent executable." >&2
  exit 1
}
program_headers="$(readelf -l "$payload")"
grep -Fq '/system/bin/linker64' <<<"$program_headers" || {
  echo "NGINX payload has the wrong Android dynamic linker." >&2
  exit 1
}

badging="$("$aapt" dump badging "$apk")"
grep -Fq "package: name='$package_name'" <<<"$badging" || {
  echo "NGINX APK package identity does not match $package_name." >&2
  exit 1
}
grep -Fq "versionCode='$expected_version_code'" <<<"$badging" || {
  echo "NGINX APK versionCode does not match $expected_version_code." >&2
  exit 1
}
grep -Fq "versionName='$version-$expected_version_code'" <<<"$badging" || {
  echo "NGINX APK version metadata does not match $version." >&2
  exit 1
}
grep -Fq "native-code: 'arm64-v8a'" <<<"$badging" || {
  echo "NGINX APK does not contain the ARM64 ABI declaration." >&2
  exit 1
}
"$apksigner" verify "$apk" >/dev/null
manifest="$("$aapt" dump xmltree "$apk" AndroidManifest.xml)"
grep -Fq 'android:hasCode(0x0101000c)=(type 0x12)0x0' <<<"$manifest" || {
  echo "NGINX APK is not a code-free runtime pack." >&2
  exit 1
}
for component in 'E: activity ' 'E: service ' 'E: receiver ' 'E: provider '; do
  if grep -Fq "$component" <<<"$manifest"; then
    echo "NGINX code-free pack declares an Android component: $component" >&2
    exit 1
  fi
done
for metadata in \
  '"top.linkora.runtime.ID"' '"nginx"' \
  '"top.linkora.runtime.PROTOCOL"' '0x1' \
  '"top.linkora.runtime.VERSION"' "\"$version\"" \
  '"top.linkora.runtime.ABI"' '"arm64-v8a"' \
  '"top.linkora.runtime.EXECUTABLE"' '"libnginx_runtime.so"'; do
  grep -Fq "$metadata" <<<"$manifest" || {
    echo "NGINX runtime metadata is missing $metadata." >&2
    exit 1
  }
done

entries="$(unzip -Z1 "$apk")"
for required in \
  lib/arm64-v8a/libnginx_runtime.so \
  assets/nginx.conf \
  assets/licenses/NGINX-LICENSE.txt \
  AndroidManifest.xml; do
  grep -Fxq "$required" <<<"$entries" || {
    echo "NGINX APK is missing $required." >&2
    exit 1
  }
done
apk_payload_sha256="$(unzip -p "$apk" lib/arm64-v8a/libnginx_runtime.so | sha256sum | cut -d ' ' -f 1)"
[[ "$apk_payload_sha256" == "$expected_sha256" ]] || {
  echo "Packaged NGINX executable differs from the verified candidate." >&2
  exit 1
}
cmp -s \
  <(unzip -p "$apk" assets/nginx.conf) \
  "$repo_root/runtime-nginx/src/main/assets/nginx.conf" || {
  echo "Packaged NGINX configuration differs from the safe reviewed default." >&2
  exit 1
}
cmp -s \
  <(unzip -p "$apk" assets/licenses/NGINX-LICENSE.txt) \
  "$repo_root/runtime-nginx/src/main/assets/licenses/NGINX-LICENSE.txt" || {
  echo "Packaged NGINX license differs from the reviewed source notice." >&2
  exit 1
}
grep -Fq 'listen 127.0.0.1:8080;' "$repo_root/runtime-nginx/src/main/assets/nginx.conf" || {
  echo "Default NGINX configuration must bind only to the IPv4 loopback." >&2
  exit 1
}
grep -Fq 'error_log logs/error.log notice;' "$repo_root/runtime-nginx/src/main/assets/nginx.conf" || {
  echo "Default NGINX error log must remain in the runtime-private prefix." >&2
  exit 1
}
grep -Fq 'access_log logs/access.log linkora;' "$repo_root/runtime-nginx/src/main/assets/nginx.conf" || {
  echo "Default NGINX access log must remain in the runtime-private prefix." >&2
  exit 1
}
grep -Fq "log_format linkora '\$request_method \$status';" "$repo_root/runtime-nginx/src/main/assets/nginx.conf" || {
  echo "Default NGINX access logs must omit request paths, arguments and bodies." >&2
  exit 1
}
if grep -Eq '^[[:space:]]*user[[:space:]]' "$repo_root/runtime-nginx/src/main/assets/nginx.conf"; then
  echo "Default NGINX configuration must not attempt privilege changes." >&2
  exit 1
fi

printf 'NGINX runtime APK identity and ARM64 executable verified: %s %s\n' "$package_name" "$version"
printf 'Executable SHA-256: %s\n' "$apk_payload_sha256"
