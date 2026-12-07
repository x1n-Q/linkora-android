#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$repo_root/scripts/runtime_build_common.sh"
runtime_id="python"
version="$(runtime_config_get "$runtime_id" version)"
source_url="$(runtime_config_get "$runtime_id" source.url)"
source_sha256="$(runtime_config_get "$runtime_id" source.sha256)"
sigstore_url="$(runtime_config_get "$runtime_id" source.sigstoreUrl)"
sigstore_sha256="$(runtime_config_get "$runtime_id" source.sigstoreSha256)"
sigstore_version="$(runtime_config_get "$runtime_id" releaseVerification.sigstoreVersion)"
sigstore_identity="$(runtime_config_get "$runtime_id" releaseVerification.sigstoreIdentity)"
sigstore_issuer="$(runtime_config_get "$runtime_id" releaseVerification.sigstoreIssuer)"
api="$(runtime_config_get "$runtime_id" android.api)"
abi="$(runtime_config_get "$runtime_id" android.abi)"
ndk_revision="$(runtime_config_get "$runtime_id" android.ndkRevision)"
build_jobs="${PYTHON_BUILD_JOBS:-3}"

runtime_require_commands curl sha256sum tar install file readelf python3 unzip
[[ "$build_jobs" =~ ^[1-9][0-9]*$ ]] || {
  echo "PYTHON_BUILD_JOBS must be a positive integer." >&2
  exit 2
}
if (( build_jobs > 4 )); then build_jobs=4; fi

sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
export ANDROID_HOME="$sdk_root"
export ANDROID_API_LEVEL="$api"
ndk_home="$(runtime_get_ndk "$runtime_id")"
toolchain="$ndk_home/toolchains/llvm/prebuilt/linux-x86_64"
strip="$toolchain/bin/llvm-strip"
[[ -x "$toolchain/bin/llvm-readelf" && -x "$strip" ]] || {
  echo "The selected NDK does not contain its expected Linux ARM64 ELF tools." >&2
  exit 1
}

sigstore_bin="${LINKORA_SIGSTORE_BIN:-$(command -v sigstore || true)}"
[[ -x "$sigstore_bin" ]] || {
  echo "Install the pinned Sigstore CLI $sigstore_version or set LINKORA_SIGSTORE_BIN." >&2
  exit 1
}
sigstore_actual_version="$("$sigstore_bin" --version)"
[[ "$sigstore_actual_version" == *"$sigstore_version"* ]] || {
  echo "Expected Sigstore CLI $sigstore_version, found: $sigstore_actual_version" >&2
  exit 1
}

runtime_get_work_dir "$runtime_id"
work_dir="$RUNTIME_WORK_DIR"
trap runtime_cleanup EXIT
downloads="$work_dir/downloads"
source_archive="$downloads/Python-$version.tar.xz"
source_bundle="$downloads/Python-$version.tar.xz.sigstore"
dependency_cache="$work_dir/source-deps"
runtime_download_verified "$source_url" "$source_archive" "$source_sha256"
runtime_download_verified "$sigstore_url" "$source_bundle" "$sigstore_sha256"
"$sigstore_bin" verify identity \
  --bundle "$source_bundle" \
  --cert-identity "$sigstore_identity" \
  --cert-oidc-issuer "$sigstore_issuer" \
  "$source_archive"

dependency_archives=()
while IFS=$'\t' read -r dependency_name dependency_url dependency_sha256; do
  [[ -n "$dependency_name" ]] || continue
  dependency_archive="$dependency_cache/$dependency_name"
  runtime_download_verified "$dependency_url" "$dependency_archive" "$dependency_sha256"
  dependency_archives+=("$dependency_archive")
done < <(python3 "$repo_root/scripts/python_runtime_build.py" dependencies --config "$repo_root/runtime-build-config.json")
[[ "${#dependency_archives[@]}" -eq 6 ]] || {
  echo "Expected six pinned CPython Android dependencies, found ${#dependency_archives[@]}." >&2
  exit 1
}
python3 "$repo_root/scripts/python_runtime_build.py" validate-tars "$source_archive" "${dependency_archives[@]}"

source_fingerprint="$source_sha256"
source_parent="$work_dir/source/verified-$source_fingerprint"
source_dir="$source_parent/Python-$version"
source_marker="$source_parent/.source-sha256"
if [[ -d "$source_dir" ]]; then
  [[ -f "$source_marker" && "$(<"$source_marker")" == "$source_sha256" ]] || {
    echo "Refusing to reuse an unmarked or differently pinned CPython source tree: $source_dir" >&2
    exit 1
  }
else
  mkdir -p "$source_parent"
  python3 "$repo_root/scripts/python_runtime_build.py" extract-source \
    --archive "$source_archive" --destination "$source_dir" --version "$version"
  printf '%s\n' "$source_sha256" > "$source_marker.pending.$$"
  mv "$source_marker.pending.$$" "$source_marker"
fi

android_script="$source_dir/Android/android.py"
android_env="$source_dir/Android/android-env.sh"
[[ -f "$android_script" && -f "$android_env" ]] || {
  echo "Verified CPython source tree is missing Android/android.py or android-env.sh." >&2
  exit 1
}
dependency_fingerprint="$(printf '%s\n' "${dependency_archives[@]}" | xargs sha256sum | sha256sum | cut -d ' ' -f 1)"
toolchain_fingerprint="$(sha256sum "$ndk_home/source.properties" "$android_script" "$android_env" | sha256sum | cut -d ' ' -f 1)"
build_fingerprint="$(printf '%s\n' "$version" "$source_sha256" "$dependency_fingerprint" "$ndk_revision" "$api" "$abi" "$toolchain_fingerprint" | sha256sum | cut -d ' ' -f 1)"
cross_build_dir="$work_dir/cross-build/$build_fingerprint"
build_stamp="$cross_build_dir/.linkora-build-fingerprint"
launcher="$cross_build_dir/aarch64-linux-android/python"
prefix="$cross_build_dir/aarch64-linux-android/prefix"

if [[ -f "$build_stamp" && "$(<"$build_stamp")" == "$build_fingerprint" &&
      -x "$launcher" && -f "$prefix/lib/libpython3.14.so" &&
      -d "$prefix/lib/python3.14/lib-dynload" ]]; then
  echo "Using the CPython Android build cache keyed by verified inputs: $build_fingerprint"
else
  run_upstream_build() {
    local target="$1"
    python3 - "$build_jobs" "$android_script" "$target" "$cross_build_dir" "$dependency_cache" <<'PY'
import os
import runpy
import sys

jobs = int(sys.argv[1])
script, target, cross_build, cache = sys.argv[2:]
os.cpu_count = lambda: jobs
sys.argv = [script, "build", target, "--cross-build-dir", cross_build, "--cache-dir", cache]
runpy.run_path(script, run_name="__main__")
PY
  }
  echo "Building the pinned CPython build-host interpreter with up to $build_jobs jobs."
  run_upstream_build build
  echo "Building CPython $version for $abi, Android API $api, NDK $ndk_revision."
  run_upstream_build aarch64-linux-android
  [[ -x "$launcher" && -f "$prefix/lib/libpython3.14.so" &&
      -d "$prefix/lib/python3.14/lib-dynload" ]] || {
    echo "The upstream CPython Android build did not produce the expected launcher, library and stdlib." >&2
    exit 1
  }
  printf '%s\n' "$build_fingerprint" > "$build_stamp.pending.$$"
  mv "$build_stamp.pending.$$" "$build_stamp"
fi

elf_header="$(readelf -h "$launcher")"
grep -Fq 'Machine:                           AArch64' <<<"$elf_header"
grep -Fq 'Type:                              DYN (Position-Independent Executable file)' <<<"$elf_header"
program_headers="$("$toolchain/bin/llvm-readelf" -l "$launcher")"
grep -Fq '/system/bin/linker64' <<<"$program_headers"
needed="$("$toolchain/bin/llvm-readelf" -d "$launcher")"
grep -Fq 'Shared library: [libpython3.14.so]' <<<"$needed"

payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:-$work_dir/candidate-payloads}"
mkdir -p "$payload_root"
payload="$payload_root/python"
[[ ! -e "$payload" ]] || {
  echo "Refusing to overwrite an existing Python candidate payload directory: $payload" >&2
  exit 1
}
payload_stage="$(mktemp -d "$payload_root/.python-payload.XXXXXX")"
cleanup_payload() {
  if [[ -n "${payload_stage:-}" && -d "$payload_stage" ]]; then rm -rf "$payload_stage"; fi
}
trap 'cleanup_payload; runtime_cleanup' EXIT

python3 "$repo_root/scripts/python_runtime_build.py" copy-native \
  --prefix-lib "$prefix/lib" --launcher "$launcher" \
  --output-dir "$payload_stage/jniLibs" --abi "$abi"
for library in "$payload_stage/jniLibs/$abi"/*.so; do
  "$strip" --strip-unneeded "$library"
done
python3 "$repo_root/scripts/python_runtime_build.py" package-runtime \
  --prefix-lib "$prefix/lib" --output "$payload_stage/assets/python-runtime.zip"
install -Dm644 "$source_dir/LICENSE" "$payload_stage/assets/licenses/CPython-LICENSE.txt"
install -Dm644 "$prefix/lib/python3.14/LICENSE.txt" \
  "$payload_stage/assets/licenses/Python-stdlib-LICENSE.txt"
install -Dm644 "$ndk_home/NOTICE.toolchain" \
  "$payload_stage/assets/licenses/Android-NDK-NOTICE.txt"
cat > "$payload_stage/assets/licenses/Python-ANDROID-DEPENDENCIES.txt" <<'NOTICE'
CPython Android native dependencies (versions and license families)

bzip2 1.0.8: bzip2 license; https://sourceware.org/bzip2/
libffi 3.4.4: MIT license; https://github.com/libffi/libffi
OpenSSL 3.5.9: Apache License 2.0; https://www.openssl.org/source/
SQLite 3.53.4: public domain; https://www.sqlite.org/copyright.html
xz 5.4.6: 0BSD license; https://tukaani.org/xz/
zstd 1.5.7: BSD 3-Clause license; https://github.com/facebook/zstd

The Android cross-build archives and their SHA-256 digests are pinned in
runtime-build-config.json. See the runtime documentation for full license sources.
NOTICE
mv "$payload_stage" "$payload"
payload_stage=""

printf 'CPython source: %s\n' "$version"
printf 'Source SHA-256: %s\n' "$source_sha256"
printf 'Source signature: Sigstore identity %s (%s)\n' "$sigstore_identity" "$sigstore_issuer"
printf 'Android target: %s API %s, NDK %s\n' "$abi" "$api" "$ndk_revision"
printf 'Native candidate libraries: %s\n' "$(find "$payload/jniLibs/$abi" -maxdepth 1 -type f -name '*.so' | wc -l)"
printf 'Standard-library asset: %s (%s bytes)\n' \
  "$payload/assets/python-runtime.zip" "$(stat -c '%s' "$payload/assets/python-runtime.zip")"
sha256sum "$payload/jniLibs/$abi/libpython_runtime.so" "$payload/assets/python-runtime.zip"
file "$payload/jniLibs/$abi/libpython_runtime.so"
