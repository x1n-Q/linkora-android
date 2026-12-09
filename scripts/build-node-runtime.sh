#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/runtime_build_common.sh
source "$repo_root/scripts/runtime_build_common.sh"

runtime_id="node"
version="$(runtime_config_get "$runtime_id" version)"
source_sha256="$(runtime_config_get "$runtime_id" source.sha256)"
android_api="$(runtime_config_get "$runtime_id" android.api)"
android_abi="$(runtime_config_get "$runtime_id" android.abi)"
patch_fingerprint="$(runtime_patch_fingerprint "$runtime_id")"
build_jobs="${NODE_BUILD_JOBS:-4}"
ndk_home="$(runtime_get_ndk "$runtime_id")"

runtime_require_commands curl sha256sum cut tar make patch gcc g++ install file readelf grep python3
toolchain="$ndk_home/toolchains/llvm/prebuilt/linux-x86_64"
target_prefix="aarch64-linux-android"
cc="$toolchain/bin/${target_prefix}${android_api}-clang"
cxx="$toolchain/bin/${target_prefix}${android_api}-clang++"
strip="$toolchain/bin/llvm-strip"

for tool in "$cc" "$cxx" "$strip"; do
  [[ -x "$tool" ]] || {
    echo "NDK tool is missing: $tool" >&2
    exit 1
  }
done

runtime_get_work_dir "$runtime_id"
work_dir="$RUNTIME_WORK_DIR"
trap runtime_cleanup EXIT
toolchain_fingerprint="$(printf '%s' "$ndk_home" | sha256sum | cut -d ' ' -f 1)"

source_url="$(runtime_config_get "$runtime_id" source.url)"
source_url="${source_url//\{version\}/$version}"
archive="$work_dir/downloads/node-v${version}.tar.xz"
source_identity="${version}-${source_sha256:0:12}-${patch_fingerprint:0:12}-ndk$(runtime_config_get "$runtime_id" android.ndkRevision)-api${android_api}-${android_abi}-${toolchain_fingerprint:0:12}"
source_dir="$work_dir/sources/node-${source_identity}"
staging_output="$work_dir/candidates/node-${source_identity}"
candidate="$staging_output/node"
candidate_cxx="$staging_output/libc++_shared.so"
payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:-$repo_root/runtime-payloads}"
output="$payload_root/node/jniLibs/$android_abi/libnode_runtime.so"
cxx_output="$payload_root/node/jniLibs/$android_abi/libc++_shared.so"

runtime_download_verified "$source_url" "$archive" "$source_sha256"
if [[ ! -f "$source_dir/configure" ]]; then
  mkdir -p "$work_dir/sources"
  staging="$(mktemp -d "$work_dir/sources/node-extract.XXXXXX")"
  tar -xJf "$archive" -C "$staging"
  extracted="$staging/node-v${version}"
  [[ -f "$extracted/configure" ]] || {
    echo "Node.js archive did not contain the expected source tree." >&2
    exit 1
  }
  rm -rf "$source_dir"
  mv "$extracted" "$source_dir"
  rmdir "$staging"
fi

patch_marker=".linkora-patched-${patch_fingerprint}"
configured_marker=".linkora-configured-${patch_fingerprint}"
cd "$source_dir"
if [[ ! -f "$patch_marker" ]]; then
  while IFS= read -r patch_path; do
    echo "Applying runtime compatibility patch: $patch_path"
    patch --strip=1 < "$repo_root/$patch_path"
  done < <(runtime_config_patches "$runtime_id")
  touch "$patch_marker"
fi

export CC="$cc"
export CXX="$cxx"
export CC_host="gcc"
export CXX_host="g++"
export GYP_DEFINES="target_arch=arm64 v8_target_arch=arm64 android_target_arch=arm64 host_os=linux OS=android android_ndk_path=$ndk_home"
if [[ ! -f "$configured_marker" ]]; then
  ./configure \
    --dest-cpu=arm64 \
    --dest-os=android \
    --cross-compiling \
    --openssl-no-asm \
    --without-intl
  touch "$configured_marker"
fi

make -j"$build_jobs"
mkdir -p "$staging_output"
"$strip" --strip-unneeded out/Release/node
install -m755 out/Release/node "$candidate"
install -m755 \
  "$toolchain/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" \
  "$candidate_cxx"
"$strip" --strip-unneeded "$candidate_cxx"
for artifact in "$candidate" "$candidate_cxx"; do
  file "$artifact" | grep -q "ARM aarch64" || {
    echo "Node.js build output is not an ARM64 ELF: $artifact" >&2
    exit 1
  }
  readelf -h "$artifact" | grep -q "AArch64" || {
    echo "Node.js ELF machine is not AArch64: $artifact" >&2
    exit 1
  }
done

mkdir -p "$(dirname "$output")"
install -m755 "$candidate" "$output.pending.$$"
install -m755 "$candidate_cxx" "$cxx_output.pending.$$"
mv -f "$output.pending.$$" "$output"
mv -f "$cxx_output.pending.$$" "$cxx_output"
install -Dm644 "$source_dir/LICENSE" \
  "$repo_root/app/src/main/assets/licenses/Node.js-LICENSE.txt"
install -Dm644 "$ndk_home/NOTICE.toolchain" \
  "$repo_root/app/src/main/assets/licenses/Android-NDK-NOTICE.txt"

sha256sum "$output" "$cxx_output"
file "$output" "$cxx_output"
