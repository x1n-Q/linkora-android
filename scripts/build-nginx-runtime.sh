#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
config_get() {
  python3 "$repo_root/scripts/runtime_build_config.py" get nginx "$1"
}
python3 "$repo_root/scripts/runtime_build_config.py" validate
readonly version="$(config_get version)"
readonly package_name="$(config_get packageName)"
readonly archive_sha256="$(config_get source.sha256)"
readonly signing_fingerprint="$(config_get releaseVerification.signingFingerprint)"
readonly signing_key_url="$(config_get releaseVerification.signingKeyUrl)"
readonly patch_sha256="$(config_get patches.0.sha256)"
readonly patch_path="$repo_root/$(config_get patches.0.path)"
readonly ndk_revision="$(config_get android.ndkRevision)"
readonly api="$(config_get android.api)"
readonly abi="$(config_get android.abi)"
readonly source_url="$(config_get source.url)"
readonly signature_url="$(config_get source.signatureUrl)"

runtime_require_commands() {
  local command
  for command in "$@"; do
    command -v "$command" >/dev/null || {
      echo "Missing required command: $command" >&2
      return 1
    }
  done
}

runtime_require_commands curl sha256sum gpg tar make install file readelf awk grep cut cmp chmod mv mkdir mktemp patch cp

ndk_home="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [[ -z "$ndk_home" ]]; then
  sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
  ndk_home="$sdk_root/ndk/$ndk_revision"
fi
if [[ ! -f "$ndk_home/source.properties" ]] ||
    ! grep -Fq "Pkg.Revision = $ndk_revision" "$ndk_home/source.properties"; then
  echo "Android NDK $ndk_revision is required; set ANDROID_NDK_HOME to that exact revision." >&2
  exit 1
fi

toolchain="$ndk_home/toolchains/llvm/prebuilt/linux-x86_64"
cc="$toolchain/bin/aarch64-linux-android${api}-clang"
strip="$toolchain/bin/llvm-strip"
for tool in "$cc" "$strip"; do
  [[ -x "$tool" ]] || {
    echo "Android NDK tool is missing: $tool" >&2
    exit 1
  }
done

cache_root="${LINKORA_RUNTIME_BUILD_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/linkora-runtime-builds}"
work_dir="${NGINX_BUILD_WORK_DIR:-$cache_root/nginx-${version}}"
mkdir -p "$work_dir/downloads" "$work_dir/sources" "$work_dir/gnupg"
chmod 700 "$work_dir/gnupg"
archive="$work_dir/downloads/nginx-${version}.tar.gz"
signature="$archive.asc"
key_file="$work_dir/downloads/nginx-signing-key.asc"
source_dir=""

download_https() {
  local url="$1" destination="$2" temporary
  temporary="$destination.part.$$"
  if [[ -f "$destination" ]]; then
    return 0
  fi
  if ! curl --proto '=https' --tlsv1.2 --fail --location --silent --show-error \
      "$url" --output "$temporary"; then
    rm -f "$temporary"
    return 1
  fi
  mv "$temporary" "$destination"
}

download_https "$source_url" "$archive"
download_https "$signature_url" "$signature"
download_https "$signing_key_url" "$key_file"
echo "$archive_sha256  $archive" | sha256sum --check --status || {
  echo "NGINX source archive SHA-256 does not match the pinned upstream digest." >&2
  exit 1
}

export GNUPGHOME="$work_dir/gnupg"
gpg --batch --import "$key_file" >/dev/null 2>&1
key_fingerprints="$(gpg --batch --with-colons --fingerprint --list-keys |
  awk -F: '$1 == "fpr" { print toupper($10) }')"
grep -Fxq "$signing_fingerprint" <<<"$key_fingerprints" || {
  echo "Downloaded nginx.org signing key does not have the pinned fingerprint." >&2
  exit 1
}
if ! signature_status="$(gpg --batch --status-fd=1 --verify "$signature" "$archive" 2>&1)"; then
  printf '%s\n' "$signature_status" >&2
  echo "NGINX source signature verification failed." >&2
  exit 1
fi
grep -Fq "[GNUPG:] VALIDSIG $signing_fingerprint " <<<"$signature_status" || {
  printf '%s\n' "$signature_status" >&2
  echo "NGINX archive was not signed by the pinned upstream release key." >&2
  exit 1
}

tar -tzf "$archive" | awk '
  substr($0, 1, 1) == "/" || $0 ~ /(^|\/)\.\.($|\/)/ {
    print "Unsafe path in signed NGINX archive: " $0 > "/dev/stderr"
    bad = 1
  }
  END { exit bad }
'
source_dir="$(mktemp -d "$work_dir/sources/nginx-${version}.XXXXXX")"
build_succeeded=0
cleanup() {
  if [[ -n "$source_dir" && -d "$source_dir" ]]; then
    if [[ "$build_succeeded" == 1 ]]; then
      rm -rf "$source_dir"
    else
      local failure_dir="$work_dir/failures/nginx-${version}-$$"
      mkdir -p "$failure_dir"
      for diagnostic in objs/autoconf.err objs/ngx_auto_config.h objs/ngx_auto_headers.h objs/Makefile; do
        if [[ -f "$source_dir/$diagnostic" ]]; then
          cp "$source_dir/$diagnostic" "$failure_dir/$(basename "$diagnostic")"
        fi
      done
      echo "NGINX configure/build diagnostics preserved at $failure_dir" >&2
    fi
  fi
}
trap cleanup EXIT
tar --extract --gzip --no-same-owner --no-same-permissions \
  --directory "$source_dir" --strip-components=1 --file "$archive"
[[ -f "$source_dir/configure" && -f "$source_dir/src/core/nginx.h" &&
   -f "$source_dir/LICENSE" ]] || {
  echo "Verified NGINX archive is missing expected source files." >&2
  exit 1
}
grep -Fq "#define NGINX_VERSION      \"$version\"" "$source_dir/src/core/nginx.h" || {
  echo "Extracted NGINX source version does not match $version." >&2
  exit 1
}
cmp -s "$source_dir/LICENSE" "$repo_root/runtime-nginx/src/main/assets/licenses/NGINX-LICENSE.txt" || {
  echo "Packaged NGINX license differs from the verified upstream LICENSE." >&2
  exit 1
}
echo "$patch_sha256  $patch_path" | sha256sum --check --status || {
  echo "NGINX cross-compiler compatibility patch failed its pinned SHA-256 check." >&2
  exit 1
}
patch --fuzz=0 --batch --forward --strip=1 --directory="$source_dir" < "$patch_path"

toolchain_fingerprint="$(printf '%s' "$ndk_home:$ndk_revision" | sha256sum | cut -d ' ' -f 1)"
build_identity="${version}-${archive_sha256:0:12}-${patch_sha256:0:12}-ndk${ndk_revision}-api${api}-${abi}-${toolchain_fingerprint:0:12}"
candidate_dir="$work_dir/candidates/$build_identity"
mkdir -p "$candidate_dir"
(
  cd "$source_dir"
  ./configure \
    --crossbuild=Linux::aarch64 \
    --with-cc="$cc" \
    --with-cc-opt='-O2 -fPIE -Wformat -Werror=format-security -D__ANDROID_UNAVAILABLE_SYMBOLS_ARE_WEAK__' \
    --with-ld-opt='-pie -Wl,-z,relro -Wl,-z,now -Wl,-z,max-page-size=16384' \
    --prefix="/data/user/0/$package_name/files/nginx" \
    --sbin-path="/data/user/0/$package_name/files/nginx/sbin/nginx" \
    --conf-path="/data/user/0/$package_name/files/nginx/conf/nginx.conf" \
    --pid-path="/data/user/0/$package_name/files/nginx/logs/nginx.pid" \
    --lock-path="/data/user/0/$package_name/files/nginx/logs/nginx.lock" \
    --error-log-path=stderr \
    --http-log-path=/dev/null \
    --without-pcre \
    --without-pcre2 \
    --without-http_rewrite_module \
    --without-http_gzip_module \
    --without-http_autoindex_module \
    --without-http_ssi_module \
    --without-http_userid_module \
    --without-http_auth_basic_module \
    --without-http_mirror_module \
    --without-http_fastcgi_module \
    --without-http_uwsgi_module \
    --without-http_scgi_module \
    --without-http_grpc_module \
    --without-http_memcached_module \
    --without-http_empty_gif_module \
    --without-http_browser_module \
    --without-http_upstream_hash_module \
    --without-http_upstream_ip_hash_module \
    --without-http_upstream_least_conn_module \
    --without-http_upstream_keepalive_module \
    --without-http-cache
)
make -C "$source_dir" -j"${NGINX_BUILD_JOBS:-4}"
install -m755 "$source_dir/objs/nginx" "$candidate_dir/libnginx_runtime.so.pending.$$"
"$strip" --strip-unneeded "$candidate_dir/libnginx_runtime.so.pending.$$"
chmod 755 "$candidate_dir/libnginx_runtime.so.pending.$$"
mv -f "$candidate_dir/libnginx_runtime.so.pending.$$" "$candidate_dir/libnginx_runtime.so"

header="$(readelf -h "$candidate_dir/libnginx_runtime.so")"
grep -Fq 'AArch64' <<<"$header" || {
  echo "Built NGINX runtime is not ARM64." >&2
  exit 1
}
grep -Fq 'DYN (Position-Independent Executable file)' <<<"$header" || {
  echo "Built NGINX runtime is not a position-independent executable." >&2
  exit 1
}
program_headers="$(readelf -l "$candidate_dir/libnginx_runtime.so")"
grep -Fq '/system/bin/linker64' <<<"$program_headers" || {
  echo "Built NGINX runtime does not use Android's ARM64 dynamic linker." >&2
  exit 1
}

payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:-$work_dir/candidate-payloads}"
payload="$payload_root/nginx/jniLibs/$abi/libnginx_runtime.so"
install -D -m755 "$candidate_dir/libnginx_runtime.so" "$payload"
printf 'NGINX source: %s\n' "$version"
printf 'NGINX source SHA-256: %s (official signature verified)\n' "$archive_sha256"
printf 'NGINX signing key fingerprint: %s\n' "$signing_fingerprint"
printf 'Android target: %s API %s, NDK %s\n' "$abi" "$api" "$ndk_revision"
printf 'Native candidate: %s\n' "$payload"
sha256sum "$payload"
file "$payload"
build_succeeded=1
