#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=runtime-valkey/valkey-source.sh
source "$repo_root/runtime-valkey/valkey-source.sh"

require_commands() {
  local command
  for command in "$@"; do
    command -v "$command" >/dev/null || {
      echo "Missing Valkey build command: $command" >&2
      return 1
    }
  done
}

require_commands curl git gpg python3 tar make install file readelf sha256sum awk grep cmp chmod patch flock
mkdir -p "$valkey_cache"
exec 9>"$valkey_cache/valkey-build.lock"
flock -x 9
valkey_verify_upstream

ndk_revision="$(runtime_config_get valkey android ndkRevision)"
api="$(runtime_config_get valkey android api)"
abi="$(runtime_config_get valkey android abi)"
ndk_home="$(runtime_get_ndk valkey)"
toolchain="$ndk_home/toolchains/llvm/prebuilt/linux-x86_64"
cc="$toolchain/bin/aarch64-linux-android${api}-clang"
ar="$toolchain/bin/llvm-ar"
ranlib="$toolchain/bin/llvm-ranlib"
strip="$toolchain/bin/llvm-strip"
for tool in "$cc" "$ar" "$ranlib" "$strip"; do
  [[ -x "$tool" ]] || {
    echo "Android NDK tool is missing: $tool" >&2
    exit 1
  }
done

build_id="${VALKEY_COMMIT:0:12}-ndk${ndk_revision}-api${api}-${abi}-$(date -u +%Y%m%dT%H%M%SZ)-$$"
build_root="$valkey_work/builds/android-$build_id"
source_dir="$build_root/source"
mkdir -p "$source_dir"
valkey_checkout_source "$source_dir" | tee "$build_root/source-integrity.txt"
compat_patch_rel="$(runtime_config_get valkey patches 0 path)"
compat_patch="$repo_root/$compat_patch_rel"
compat_patch_sha256="$(runtime_config_get valkey patches 0 sha256)"
echo "$compat_patch_sha256  $compat_patch" | sha256sum --check --status || {
  echo "Pinned Android compatibility patch digest mismatch." >&2
  exit 1
}
patch --fuzz=0 --batch --forward --strip=1 --directory="$source_dir" < "$compat_patch"
printf 'android_patch_sha256=%s\n' "$compat_patch_sha256" >> "$build_root/source-integrity.txt"

android_ccflags="-O2 -fPIC -D_GNU_SOURCE -D__ANDROID_UNAVAILABLE_SYMBOLS_ARE_WEAK__ -DNO_PROCESSOR_CLOCK"
android_server_cflags="-O2 -fPIE -D_GNU_SOURCE -D__ANDROID_UNAVAILABLE_SYMBOLS_ARE_WEAK__ -DNO_PROCESSOR_CLOCK"
android_ldflags="-pie -Wl,-z,relro -Wl,-z,now -Wl,-z,max-page-size=16384"
make -C "$source_dir" -j"${VALKEY_BUILD_JOBS:-2}" \
  CC="$cc" AR="$ar" RANLIB="$ranlib" \
  MALLOC=libc USE_JEMALLOC=no BUILD_TLS=no BUILD_RDMA=no USE_SYSTEMD=no \
  USE_LIBBACKTRACE=no OPTIMIZATION=-O2 \
  FINAL_LIBS='-lm -ldl -pthread' \
  CFLAGS="$android_ccflags" LDFLAGS="$android_ldflags" \
  SERVER_CFLAGS="$android_server_cflags" SERVER_LDFLAGS="$android_ldflags" \
  > >(tee "$build_root/android-build.log") 2>&1

candidate="$source_dir/src/valkey-server"
[[ -x "$candidate" ]] || {
  echo "Valkey build completed without src/valkey-server." >&2
  exit 1
}
"$strip" --strip-unneeded "$candidate"
chmod 755 "$candidate"

header="$(readelf -h "$candidate")"
grep -Fq 'AArch64' <<<"$header" || {
  echo "Valkey executable is not ARM64." >&2
  exit 1
}
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header" || {
  echo "Valkey executable is not a position-independent executable." >&2
  exit 1
}
grep -Fq '/system/bin/linker64' <<<"$(readelf -l "$candidate")" || {
  echo "Valkey executable does not use Android's ARM64 dynamic linker." >&2
  exit 1
}
needed="$(readelf -d "$candidate" | sed -n 's/.*Shared library: \[\(.*\)\].*/\1/p' | sort -u)"
if grep -Ev '^(libc\.so|libm\.so|libdl\.so|liblog\.so)$' <<<"$needed" | grep -q .; then
  printf 'Unexpected Android runtime dependency:\n%s\n' "$needed" >&2
  exit 1
fi

if [[ -n "${LINKORA_RUNTIME_PAYLOAD_ROOT:-}" ]]; then
  payload="$LINKORA_RUNTIME_PAYLOAD_ROOT/valkey/jniLibs/$abi/$(runtime_config_get valkey payloadName)"
else
  payload="$repo_root/runtime-valkey/build/generated/valkey/jniLibs/$abi/$(runtime_config_get valkey payloadName)"
fi
install -D -m 755 "$candidate" "$payload"
payload_sha256="$(sha256sum "$payload" | awk '{print $1}')"
printf 'Executable SHA-256: %s\n' "$payload_sha256"
printf 'Executable bytes: %s\n' "$(stat -c '%s' "$payload")"

if [[ -z "${LINKORA_RUNTIME_PAYLOAD_ROOT:-}" ]]; then
  export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
  gradle_project="$repo_root/$(runtime_config_get valkey gradleProjectDir)"
  "$repo_root/gradlew" -p "$gradle_project" --no-daemon \
    "-PlinkoraRuntimePayloadRoot=$repo_root/runtime-valkey/build/generated" \
    "-PlinkoraRuntimeVersion=$VALKEY_VERSION" \
    "-PlinkoraRuntimeVersionCode=$(runtime_config_get valkey apkVersionCode)" \
    "-PlinkoraRuntimeVersionName=$(runtime_config_get valkey apkVersionName)" \
    "$(runtime_config_get valkey gradleTask)"
  apk="$repo_root/$(runtime_config_get valkey apkPath)"
  LINKORA_VALKEY_RUNTIME_SHA256="$payload_sha256" \
    bash "$repo_root/$(runtime_config_get valkey verifyScript)" "$apk" "$payload"
  printf 'Valkey source: %s\n' "$VALKEY_VERSION"
  printf 'Valkey commit: %s (%s)\n' "$VALKEY_COMMIT" "$VALKEY_TREE"
  printf 'Android target: %s API %s, NDK %s\n' "$abi" "$api" "$ndk_revision"
  printf 'APK: %s\n' "$apk"
  printf 'APK SHA-256: %s\n' "$(sha256sum "$apk" | awk '{print $1}')"
fi
