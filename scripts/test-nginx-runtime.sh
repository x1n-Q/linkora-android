#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
config_get() {
  python3 "$repo_root/scripts/runtime_build_config.py" get nginx "$1"
}
python3 "$repo_root/scripts/runtime_build_config.py" validate
readonly version="$(config_get version)"
readonly archive_sha256="$(config_get source.sha256)"
readonly signing_fingerprint="$(config_get releaseVerification.signingFingerprint)"
readonly patch_sha256="$(config_get patches.0.sha256)"
readonly patch_path="$repo_root/$(config_get patches.0.path)"
cache_root="${LINKORA_RUNTIME_BUILD_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/linkora-runtime-builds}"
work_dir="${NGINX_BUILD_WORK_DIR:-$cache_root/nginx-${version}}"
archive="$work_dir/downloads/nginx-${version}.tar.gz"
signature="$archive.asc"

for tool in cc make curl tar gpg sha256sum python3 awk grep cmp install mktemp patch; do
  command -v "$tool" >/dev/null || {
    echo "Missing host regression-test tool: $tool" >&2
    exit 1
  }
done
[[ -f "$archive" && -f "$signature" ]] || {
  echo "Verified NGINX sources are not cached. Run scripts/build-nginx-runtime.sh first." >&2
  exit 1
}
echo "$archive_sha256  $archive" | sha256sum --check --status || {
  echo "Cached NGINX source failed its pinned SHA-256 check." >&2
  exit 1
}
export GNUPGHOME="$work_dir/gnupg"
key_fingerprints="$(gpg --batch --with-colons --fingerprint --list-keys |
  awk -F: '$1 == "fpr" { print toupper($10) }')"
grep -Fxq "$signing_fingerprint" <<<"$key_fingerprints" || {
  echo "Pinned NGINX release signing key is absent from the verified cache." >&2
  exit 1
}
if ! signature_status="$(gpg --batch --status-fd=1 --verify "$signature" "$archive" 2>&1)"; then
  printf '%s\n' "$signature_status" >&2
  echo "Cached NGINX source signature failed verification." >&2
  exit 1
fi
grep -Fq "[GNUPG:] VALIDSIG $signing_fingerprint " <<<"$signature_status" || {
  echo "Cached NGINX archive was not signed by the pinned upstream key." >&2
  exit 1
}
test_root="$(mktemp -d "$work_dir/host-tests.XXXXXX")"
host_source="$test_root/source"
host_build="$test_root/build"
test_runtime="$test_root/runtime"
mkdir -p "$host_source" "$host_build" "$test_runtime/conf" "$test_runtime/logs" "$test_runtime/html"
nginx_pid=""
upstream_pid=""
nginx="$host_build/nginx"
cleanup() {
  if [[ -n "$nginx_pid" ]] && kill -0 "$nginx_pid" 2>/dev/null; then
    "$nginx" -p "$test_runtime/" -c conf/nginx.conf -s quit >/dev/null 2>&1 || true
    for _ in $(seq 1 50); do
      [[ ! -e "$test_runtime/logs/nginx.pid" ]] && break
      sleep 0.1
    done
    kill -TERM "$nginx_pid" 2>/dev/null || true
    wait "$nginx_pid" 2>/dev/null || true
  fi
  if [[ -n "$upstream_pid" ]]; then
    kill "$upstream_pid" 2>/dev/null || true
    wait "$upstream_pid" 2>/dev/null || true
  fi
  rm -rf "$test_root"
}
trap cleanup EXIT
tar --extract --gzip --no-same-owner --no-same-permissions \
  --directory "$host_source" --strip-components=1 --file "$archive"
cmp -s "$host_source/LICENSE" "$repo_root/runtime-nginx/src/main/assets/licenses/NGINX-LICENSE.txt" || {
  echo "Verified source license and packaged license differ." >&2
  exit 1
}
echo "$patch_sha256  $patch_path" | sha256sum --check --status || {
  echo "NGINX Android cross-build patch failed its pinned SHA-256 check." >&2
  exit 1
}
patch --fuzz=0 --batch --forward --strip=1 --directory="$host_source" < "$patch_path"

if [[ ! -f "$host_source/Makefile" ]]; then
  (
    cd "$host_source"
    ./configure \
      --prefix="$test_runtime" \
      --sbin-path="$host_build/nginx" \
      --conf-path="$test_runtime/conf/nginx.conf" \
      --pid-path="$test_runtime/logs/nginx.pid" \
      --lock-path="$test_runtime/logs/nginx.lock" \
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
fi
make -C "$host_source" -j"${NGINX_HOST_TEST_JOBS:-2}" >/dev/null
install -m755 "$host_source/objs/nginx" "$host_build/nginx"
[[ "$("$nginx" -v 2>&1)" == "nginx version: nginx/$version" ]]

cp "$repo_root/runtime-nginx/src/main/assets/nginx.conf" "$test_runtime/conf/nginx.conf"
port="$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()')"
sed -i "s/127\.0\.0\.1:8080;/127.0.0.1:${port};/" "$test_runtime/conf/nginx.conf"
printf 'linkora-nginx-host-regression\n' > "$test_runtime/html/index.html"
grep -Fq "listen 127.0.0.1:$port;" "$test_runtime/conf/nginx.conf"
! grep -Eq '^[[:space:]]*user[[:space:]]' "$test_runtime/conf/nginx.conf"
"$nginx" -p "$test_runtime/" -c conf/nginx.conf -t

upstream_ready="$test_runtime/upstream.port"
python3 "$repo_root/scripts/tests/nginx_upstream_fixture.py" "$upstream_ready" \
  >"$test_runtime/upstream.log" 2>&1 &
upstream_pid=$!
for _ in $(seq 1 50); do
  [[ -s "$upstream_ready" ]] && break
  sleep 0.1
done
[[ -s "$upstream_ready" ]] || {
  cat "$test_runtime/upstream.log" >&2
  echo "Loopback proxy fixture did not start." >&2
  exit 1
}
upstream_port="$(<"$upstream_ready")"
mkdir -p "$test_runtime/html-v2"
printf 'linkora-nginx-reload-regression\n' > "$test_runtime/html-v2/index.html"
cat > "$test_runtime/conf/nginx.conf" <<EOF
worker_processes 1;
error_log logs/error.log notice;
pid logs/nginx.pid;
events { worker_connections 128; }
http {
    log_format linkora '\$request_method \$status';
    access_log logs/access.log linkora;
    server_tokens off;
    server {
        listen 127.0.0.1:${port};
        server_name localhost;
        root html;
        index index.html;
        location /proxy/ {
            limit_except GET HEAD { deny all; }
            proxy_pass http://127.0.0.1:${upstream_port}/;
        }
        location / {
            limit_except GET HEAD { deny all; }
            try_files \$uri \$uri/ =404;
        }
    }
}
EOF
"$nginx" -p "$test_runtime/" -c conf/nginx.conf -t

"$nginx" -p "$test_runtime/" -c conf/nginx.conf -g 'daemon off;' \
  >"$test_runtime/nginx.log" 2>&1 &
nginx_pid=$!
ready=false
for _ in $(seq 1 50); do
  if curl --fail --silent "http://127.0.0.1:$port/" \
      --output "$test_runtime/response" 2>/dev/null; then
    ready=true
    break
  fi
  sleep 0.1
done
[[ "$ready" == true ]] || {
  cat "$test_runtime/nginx.log" >&2
  echo "NGINX did not serve its loopback test document." >&2
  exit 1
}
grep -Fxq 'linkora-nginx-host-regression' "$test_runtime/response"
curl --fail --silent "http://127.0.0.1:$port/?token=must-not-be-logged" --output /dev/null
curl --fail --silent "http://127.0.0.1:$port/proxy/check?token=must-not-be-logged" \
  --output "$test_runtime/proxy-response"
grep -Fxq 'linkora-nginx-proxy-regression' "$test_runtime/proxy-response"
status="$(curl --silent --output /dev/null --write-out '%{http_code}' \
  --request POST --data 'blocked' "http://127.0.0.1:$port/proxy/")"
[[ "$status" == 403 ]] || {
  echo "NGINX proxy configuration returned HTTP $status for a denied POST." >&2
  exit 1
}
grep -Fq 'GET 200' "$test_runtime/logs/access.log"
grep -Fq 'POST 403' "$test_runtime/logs/access.log"
! grep -Fq 'must-not-be-logged' "$test_runtime/logs/access.log"
[[ -s "$test_runtime/logs/error.log" ]]

sed -i 's/root html;/root html-v2;/' "$test_runtime/conf/nginx.conf"
"$nginx" -p "$test_runtime/" -c conf/nginx.conf -s reload
ready=false
for _ in $(seq 1 50); do
  if curl --fail --silent "http://127.0.0.1:$port/" \
      --output "$test_runtime/reloaded-response" 2>/dev/null &&
      grep -Fxq 'linkora-nginx-reload-regression' "$test_runtime/reloaded-response"; then
    ready=true
    break
  fi
  sleep 0.1
done
[[ "$ready" == true ]] || {
  cat "$test_runtime/logs/error.log" >&2
  echo "NGINX did not apply the changed document root after graceful reload." >&2
  exit 1
}
grep -Fq 'SIGHUP' "$test_runtime/logs/error.log"

"$nginx" -p "$test_runtime/" -c conf/nginx.conf -s quit
for _ in $(seq 1 50); do
  [[ ! -e "$test_runtime/logs/nginx.pid" ]] && break
  sleep 0.1
done
[[ ! -e "$test_runtime/logs/nginx.pid" ]] || {
  echo "NGINX did not remove its PID file after graceful shutdown." >&2
  exit 1
}
wait "$nginx_pid"
nginx_pid=""
"$nginx" -p "$test_runtime/" -c conf/nginx.conf -g 'daemon off;' \
  >"$test_runtime/nginx-restart.log" 2>&1 &
nginx_pid=$!
ready=false
for _ in $(seq 1 50); do
  if curl --fail --silent "http://127.0.0.1:$port/" \
      --output "$test_runtime/restarted-response" 2>/dev/null; then
    ready=true
    break
  fi
  sleep 0.1
done
[[ "$ready" == true ]]
grep -Fxq 'linkora-nginx-reload-regression' "$test_runtime/restarted-response"
"$nginx" -p "$test_runtime/" -c conf/nginx.conf -s quit
for _ in $(seq 1 50); do
  [[ ! -e "$test_runtime/logs/nginx.pid" ]] && break
  sleep 0.1
done
[[ ! -e "$test_runtime/logs/nginx.pid" ]]
wait "$nginx_pid"
nginx_pid=""
kill "$upstream_pid"
wait "$upstream_pid" 2>/dev/null || true
upstream_pid=""

printf 'NGINX %s host regressions passed: version, config syntax, static GET, loopback proxy, denied POST, private logs, graceful reload, stop and restart.\n' "$version"
echo 'This host test is not Android device validation.'
