#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/runtime_build_common.sh
source "$repo_root/scripts/runtime_build_common.sh"

runtime_id="sqlite"
version="$(runtime_config_get "$runtime_id" version)"
archive_version="$(runtime_config_get "$runtime_id" source.archiveVersion)"
source_sha3="$(runtime_config_get "$runtime_id" source.sha3_256)"
source_url="$(runtime_config_get "$runtime_id" source.url)"
api="$(runtime_config_get "$runtime_id" android.api)"
abi="$(runtime_config_get "$runtime_id" android.abi)"
ndk_revision="$(runtime_config_get "$runtime_id" android.ndkRevision)"

runtime_require_commands curl tar install file readelf sha256sum python3
ndk_home="$(runtime_get_ndk "$runtime_id")"
toolchain="$ndk_home/toolchains/llvm/prebuilt/linux-x86_64"
cc="$toolchain/bin/aarch64-linux-android${api}-clang"
strip="$toolchain/bin/llvm-strip"
for tool in "$cc" "$strip"; do
  [[ -x "$tool" ]] || {
    echo "Android NDK tool is missing: $tool" >&2
    exit 1
  }
done

runtime_get_work_dir "$runtime_id"
work_dir="$RUNTIME_WORK_DIR"
staging=""
cleanup() {
  if [[ -n "$staging" && -d "$staging" ]]; then
    rm -rf "$staging"
  fi
  runtime_cleanup
}
trap cleanup EXIT

toolchain_fingerprint="$(printf '%s' "$ndk_home:$ndk_revision" | sha256sum | cut -d ' ' -f 1)"
source_identity="${version}-${source_sha3:0:12}-ndk${ndk_revision}-api${api}-${abi}-${toolchain_fingerprint:0:12}"
archive="$work_dir/downloads/sqlite-autoconf-${archive_version}.tar.gz"
candidate_dir="$work_dir/candidates/sqlite-${source_identity}"
candidate="$candidate_dir/libsqlite3_runtime.so"
payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:-$work_dir/candidate-payloads}"
payload="$payload_root/sqlite/jniLibs/$abi/libsqlite3_runtime.so"

runtime_download_verified_sha3 "$source_url" "$archive" "$source_sha3"
mkdir -p "$work_dir/sources" "$candidate_dir"
staging="$(mktemp -d "$work_dir/sources/sqlite-extract.XXXXXX")"
tar -xzf "$archive" -C "$staging"
source_dir="$staging/sqlite-autoconf-${archive_version}"
if [[ ! -f "$source_dir/shell.c" || ! -f "$source_dir/sqlite3.c" || ! -f "$source_dir/sqlite3.h" ]]; then
  echo "Verified SQLite archive did not contain the expected CLI sources." >&2
  exit 1
fi

if ! grep -Eq "^#define SQLITE_VERSION[[:space:]]+\"$version\"$" "$source_dir/sqlite3.h"; then
  echo "SQLite source version does not match the pinned version $version." >&2
  exit 1
fi

mkdir -p "$candidate_dir" "$(dirname "$payload")"
temporary="$candidate.tmp.$$"
trap 'rm -f "$temporary"; cleanup' EXIT
"$cc" \
  -O2 -fPIE \
  -ffile-prefix-map="$source_dir=sqlite-autoconf-${archive_version}" \
  -DSQLITE_THREADSAFE=1 \
  -DSQLITE_ENABLE_FTS5=1 \
  -DSQLITE_ENABLE_RTREE=1 \
  -DSQLITE_ENABLE_DBSTAT_VTAB=1 \
  -DSQLITE_ENABLE_MATH_FUNCTIONS=1 \
  -DSQLITE_OMIT_LOAD_EXTENSION=1 \
  "$source_dir/shell.c" "$source_dir/sqlite3.c" \
  -Wl,-z,relro -Wl,-z,now -Wl,-z,max-page-size=16384 -Wl,--build-id=none \
  -pie -lm -ldl -o "$temporary"
"$strip" --strip-unneeded "$temporary"
chmod 755 "$temporary"
mv "$temporary" "$candidate"

header="$(readelf -h "$candidate")"
grep -Fq 'AArch64' <<<"$header" || {
  echo "SQLite CLI candidate is not ARM64." >&2
  exit 1
}
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header" || {
  echo "SQLite CLI candidate is not a position-independent Android executable." >&2
  exit 1
}
program_headers="$(readelf -l "$candidate")"
grep -Fq '/system/bin/linker64' <<<"$program_headers" || {
  echo "SQLite CLI candidate does not use Android's ARM64 dynamic linker." >&2
  exit 1
}
file "$candidate"
install -D -m 755 "$candidate" "$payload"
rm -rf "$staging"
staging=""

printf 'SQLite source: %s\n' "$version"
printf 'SQLite source SHA3-256: %s\n' "$source_sha3"
printf 'Android target: %s API %s, NDK %s\n' "$abi" "$api" "$ndk_revision"
printf 'Native candidate: %s\n' "$payload"
sha256sum "$payload"
