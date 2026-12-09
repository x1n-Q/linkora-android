#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/runtime_build_common.sh
source "$repo_root/scripts/runtime_build_common.sh"

runtime_id="php"
version="$(runtime_config_get "$runtime_id" version)"
source_sha256="$(runtime_config_get "$runtime_id" source.sha256)"
sqlite_version="$(runtime_config_get "$runtime_id" dependencies.sqliteVersion)"
sqlite_sha256="$(runtime_config_get "$runtime_id" dependencies.sqliteSha256)"
sqlite_url="$(runtime_config_get "$runtime_id" dependencies.sqliteUrl)"
sqlite_url="${sqlite_url//\{version\}/$sqlite_version}"
php_url="$(runtime_config_get "$runtime_id" source.url)"
php_url="${php_url//\{version\}/$version}"
android_api="$(runtime_config_get "$runtime_id" android.api)"
android_abi="$(runtime_config_get "$runtime_id" android.abi)"
patch_fingerprint="$(runtime_patch_fingerprint "$runtime_id")"
build_jobs="${PHP_BUILD_JOBS:-4}"

runtime_require_commands curl sha256sum tar make patch install file readelf grep cut python3
ndk_home="$(runtime_get_ndk "$runtime_id")"
toolchain="$ndk_home/toolchains/llvm/prebuilt/linux-x86_64"
target_prefix="aarch64-linux-android"
cc="$toolchain/bin/${target_prefix}${android_api}-clang"
cxx="$toolchain/bin/${target_prefix}${android_api}-clang++"
ar="$toolchain/bin/llvm-ar"
ranlib="$toolchain/bin/llvm-ranlib"
strip="$toolchain/bin/llvm-strip"

for tool in "$cc" "$cxx" "$ar" "$ranlib" "$strip"; do
  [[ -x "$tool" ]] || {
    echo "NDK tool is missing: $tool" >&2
    exit 1
  }
done

runtime_get_work_dir "$runtime_id"
work_dir="$RUNTIME_WORK_DIR"
trap runtime_cleanup EXIT
toolchain_fingerprint="$(printf '%s' "$ndk_home" | sha256sum | cut -d ' ' -f 1)"

sqlite_identity="${sqlite_version}-${sqlite_sha256:0:12}-ndk$(runtime_config_get "$runtime_id" android.ndkRevision)-api${android_api}-${android_abi}-${toolchain_fingerprint:0:12}"
sqlite_archive="$work_dir/downloads/sqlite-autoconf-${sqlite_version}.tar.gz"
sqlite_source="$work_dir/sources/sqlite-autoconf-${sqlite_identity}"
sqlite_prefix="$work_dir/dependencies/sqlite-${sqlite_identity}"
php_archive="$work_dir/downloads/php-${version}.tar.xz"
source_identity="${version}-${source_sha256:0:12}-${patch_fingerprint:0:12}-ndk$(runtime_config_get "$runtime_id" android.ndkRevision)-api${android_api}-${android_abi}-${toolchain_fingerprint:0:12}"
php_source="$work_dir/sources/php-${source_identity}"
payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:-$repo_root/runtime-payloads}"
output="$payload_root/php/jniLibs/$android_abi/libphp_runtime.so"
candidate_dir="$work_dir/candidates/php-${source_identity}"
candidate="$candidate_dir/libphp_runtime.so"

runtime_download_verified "$sqlite_url" "$sqlite_archive" "$sqlite_sha256"
runtime_download_verified \
  "$php_url" \
  "$php_archive" \
  "$source_sha256"

if [[ ! -f "$sqlite_source/configure" ]]; then
  mkdir -p "$work_dir/sources"
  staging="$(mktemp -d "$work_dir/sources/sqlite-extract.XXXXXX")"
  tar -xzf "$sqlite_archive" -C "$staging"
  extracted="$staging/sqlite-autoconf-${sqlite_version}"
  [[ -f "$extracted/configure" ]] || {
    echo "SQLite archive did not contain the expected source tree." >&2
    exit 1
  }
  rm -rf "$sqlite_source"
  mv "$extracted" "$sqlite_source"
  rmdir "$staging"
fi

if [[ ! -f "$sqlite_prefix/lib/libsqlite3.a" ]]; then
  mkdir -p "$sqlite_prefix"
  (
    cd "$sqlite_source"
    env \
      CC="$cc" \
      AR="$ar" \
      RANLIB="$ranlib" \
      CFLAGS="-O2 -fPIC -DSQLITE_ENABLE_FTS5 -DSQLITE_ENABLE_RTREE" \
      ac_cv_header_zlib_h=no \
      ./configure \
        --host="$target_prefix" \
        --build=x86_64-pc-linux-gnu \
        --prefix="$sqlite_prefix" \
        --disable-shared \
        --enable-static
    make -j"$build_jobs"
    make install
  )
fi

if [[ ! -f "$php_source/configure" ]]; then
  mkdir -p "$work_dir/sources"
  staging="$(mktemp -d "$work_dir/sources/php-extract.XXXXXX")"
  tar -xJf "$php_archive" -C "$staging"
  extracted="$staging/php-${version}"
  [[ -f "$extracted/configure" ]] || {
    echo "PHP archive did not contain the expected source tree." >&2
    exit 1
  }
  rm -rf "$php_source"
  mv "$extracted" "$php_source"
  rmdir "$staging"
fi

cd "$php_source"
patched_marker=".linkora-patched-${patch_fingerprint}"
configured_marker=".linkora-configured-${patch_fingerprint}"
if [[ ! -f "$patched_marker" ]]; then
  patch_path="$(runtime_config_get "$runtime_id" patches 0.path)"
  echo "Applying runtime compatibility patch: $patch_path"
  patch --strip=1 < "$repo_root/$patch_path"
  touch "$patched_marker"
fi

if [[ ! -f "$configured_marker" ]]; then
  env \
    CC="$cc" \
    CXX="$cxx" \
    AR="$ar" \
    RANLIB="$ranlib" \
    STRIP="$strip" \
    SQLITE_CFLAGS="-I$sqlite_prefix/include" \
    SQLITE_LIBS="-L$sqlite_prefix/lib -lsqlite3 -lm" \
    CFLAGS="-O2 -fPIC" \
    LDFLAGS="-Wl,-z,max-page-size=16384" \
    ac_cv_c_bigendian_php=no \
    ac_cv_func_dn_skipname=no \
    ac_cv_func_res_nsearch=no \
    php_cv_sizeof_intmax_t=8 \
    ./configure \
      --host="$target_prefix" \
      --build=x86_64-pc-linux-gnu \
      --prefix=/data/user/0/top.linkora.mobile/files/php \
      --disable-all \
      --disable-cgi \
      --disable-phpdbg \
      --without-pear \
      --without-libxml \
      --without-openssl \
      --without-curl \
      --without-zlib \
      --enable-bcmath \
      --enable-calendar \
      --enable-ctype \
      --enable-exif \
      --enable-fileinfo \
      --enable-filter \
      --enable-mysqlnd \
      --disable-mysqlnd-compression-support \
      --enable-pdo \
      --enable-session \
      --enable-sockets \
      --enable-tokenizer \
      --with-mhash \
      --with-mysqli=mysqlnd \
      --with-pdo-mysql=mysqlnd \
      --with-sqlite3 \
      --with-pdo-sqlite
  patch_path="$(runtime_config_get "$runtime_id" patches 1.path)"
  echo "Applying runtime compatibility patch: $patch_path"
  patch --strip=1 < "$repo_root/$patch_path"
  touch "$configured_marker"
fi

make -j"$build_jobs"
mkdir -p "$candidate_dir"
"$strip" --strip-unneeded sapi/cli/php
install -m755 sapi/cli/php "$candidate"
file "$candidate" | grep -q "ARM aarch64" || {
  echo "Built PHP runtime is not an ARM64 ELF executable." >&2
  exit 1
}
readelf -h "$candidate" | grep -q "AArch64" || {
  echo "Built PHP runtime ELF machine is not AArch64." >&2
  exit 1
}

mkdir -p "$(dirname "$output")"
install -m755 "$candidate" "$output.pending.$$"
mv -f "$output.pending.$$" "$output"
install -Dm644 "$php_source/LICENSE" "$repo_root/app/src/main/assets/licenses/PHP-LICENSE.txt"
install -Dm644 "$ndk_home/NOTICE.toolchain" \
  "$repo_root/app/src/main/assets/licenses/Android-NDK-NOTICE.txt"

sha256sum "$output"
file "$output"
