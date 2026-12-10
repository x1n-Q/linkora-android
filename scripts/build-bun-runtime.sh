#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$repo_root/scripts/runtime_build_common.sh"

runtime_id="bun"
version="$(runtime_config_get "$runtime_id" version)"
source_url="$(runtime_config_get "$runtime_id" source.url)"
archive_sha256="$(runtime_config_get "$runtime_id" source.sha256)"
api="$(runtime_config_get "$runtime_id" android.api)"
abi="$(runtime_config_get "$runtime_id" android.abi)"
release_url="$(runtime_config_get "$runtime_id" releaseVerification.releaseUrl)"
release_url="${release_url//\{version\}/$version}"
checksums_asset="$(runtime_config_get "$runtime_id" releaseVerification.checksumsAsset)"
signing_fingerprint="$(runtime_config_get "$runtime_id" releaseVerification.signingFingerprint)"
signing_key_path="$(runtime_config_get "$runtime_id" releaseVerification.signingKeyPath)"
signing_key_sha256="$(runtime_config_get "$runtime_id" releaseVerification.signingKeySha256)"
asset_name="$(runtime_config_get "$runtime_id" releaseVerification.assetName)"
license_path="$(runtime_config_get "$runtime_id" releaseVerification.licensePath)"
license_sha256="$(runtime_config_get "$runtime_id" releaseVerification.licenseSha256)"

[[ "$api" == 28 && "$abi" == arm64-v8a ]] || {
  echo "Bun's upstream Android ARM64 artifact is pinned to API 28; refusing another target." >&2
  exit 1
}
runtime_require_commands curl gpg unzip readelf sha256sum install awk grep sed sort mktemp chmod flock
echo "$signing_key_sha256  $repo_root/$signing_key_path" | sha256sum --check --status || {
  echo "Pinned Bun release signing key digest mismatch." >&2
  exit 1
}
echo "$license_sha256  $repo_root/$license_path" | sha256sum --check --status || {
  echo "Pinned Bun license notice digest mismatch." >&2
  exit 1
}

runtime_get_work_dir "$runtime_id"
work_dir="$RUNTIME_WORK_DIR"
build_cache="${LINKORA_RUNTIME_BUILD_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/linkora-runtime-builds}"
mkdir -p "$build_cache/locks"
exec 9>"$build_cache/locks/bun-runtime.lock"
flock 9
downloads="$work_dir/downloads"
mkdir -p "$downloads"
archive="$downloads/bun-linux-aarch64-android-$version.zip"
signature="$downloads/SHASUMS256-$version.txt.asc"
checksums="$downloads/SHASUMS256-$version.verified.txt"
checksums_temporary="$checksums.tmp.$$"
payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:-$repo_root/runtime-bun-modular/build/bun-payload}"
payload="$payload_root/bun/jniLibs/$abi/libbun_runtime.so"
gnupg_home="$(mktemp -d "$work_dir/gnupg.XXXXXX")"
staging="$(mktemp -d "$work_dir/extract.XXXXXX")"
candidate_dir="$work_dir/candidates/bun-$version-$archive_sha256-api$api-$abi"
candidate="$candidate_dir/libbun_runtime.so"
temporary="$candidate.tmp.$$"

cleanup() {
  rm -f -- "$checksums_temporary"
  rm -f -- "$temporary"
  rm -rf -- "$gnupg_home" "$staging"
  runtime_cleanup
}
trap cleanup EXIT
chmod 700 "$gnupg_home"

runtime_download_verified "$source_url" "$archive" "$archive_sha256"
curl --proto '=https' --tlsv1.2 --fail --location --silent --show-error \
  "$release_url/$checksums_asset" --output "$signature"
gpg --homedir "$gnupg_home" --batch --import "$repo_root/$signing_key_path" >/dev/null
actual_fingerprint="$(gpg --homedir "$gnupg_home" --batch --with-colons --fingerprint | awk -F: '$1 == "fpr" { print $10; exit }')"
[[ "${actual_fingerprint^^}" == "${signing_fingerprint^^}" ]] || {
  echo "Imported Bun signer fingerprint $actual_fingerprint does not match the pinned key." >&2
  exit 1
}
gpg --homedir "$gnupg_home" --batch --assert-signer "$signing_fingerprint" \
  --decrypt --output "$checksums_temporary" "$signature"
mv -f -- "$checksums_temporary" "$checksums"

signed_digest="$(awk -v asset="$asset_name" '$2 == asset { print $1; count++ } END { if (count != 1) exit 1 }' "$checksums")" || {
  echo "Signed Bun checksums do not contain exactly one $asset_name entry." >&2
  exit 1
}
[[ "$signed_digest" == "$archive_sha256" ]] || {
  echo "Bun signed checksum differs from the central source pin." >&2
  exit 1
}
echo "$archive_sha256  $archive" | sha256sum --check --status || {
  echo "Bun Android artifact SHA-256 differs from the signed upstream checksum." >&2
  exit 1
}

entries="$(unzip -Z1 "$archive")"
expected_entries=$'bun-linux-aarch64-android/\nbun-linux-aarch64-android/bun'
[[ "$entries" == "$expected_entries" ]] || {
  echo "Verified Bun archive has an unexpected file layout; refusing extraction." >&2
  exit 1
}
mkdir -p "$candidate_dir" "$(dirname "$payload")"
unzip -p "$archive" bun-linux-aarch64-android/bun > "$temporary"
chmod 755 "$temporary"

header="$(readelf -h "$temporary")"
grep -Fq 'AArch64' <<<"$header" || { echo "Bun artifact is not ARM64." >&2; exit 1; }
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header" || {
  echo "Bun artifact is not an Android-compatible PIE executable." >&2
  exit 1
}
program_headers="$(readelf -l "$temporary")"
grep -Fq '/system/bin/linker64' <<<"$program_headers" || {
  echo "Bun artifact does not use Android's ARM64 dynamic linker." >&2
  exit 1
}
needed="$(readelf -d "$temporary" | sed -n 's/.*Shared library: \[\(.*\)\].*/\1/p' | sort)"
expected_needed=$'libc.so\nlibdl.so\nlibm.so'
[[ "$needed" == "$expected_needed" ]] || {
  echo "Bun artifact has unexpected dynamic dependencies: ${needed//$'\n'/, }" >&2
  exit 1
}

mv "$temporary" "$candidate"
install -D -m 755 "$candidate" "$payload"
printf 'Bun %s upstream Android artifact verified: %s\n' "$version" "$asset_name"
printf 'Upstream build: verified release binary; this script did not compile Bun from source.\n'
printf 'Target: %s API %s; ABI: %s\nPayload: %s\n' "$abi" "$api" "$payload"
sha256sum "$payload"
