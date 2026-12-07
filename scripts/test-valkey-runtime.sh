#!/usr/bin/env bash
set -euo pipefail
umask 077

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=runtime-valkey/valkey-source.sh
source "$repo_root/runtime-valkey/valkey-source.sh"

for command in curl git gpg python3 tar make cc ss ps awk grep sha256sum; do
  command -v "$command" >/dev/null || {
    echo "Missing Valkey host regression command: $command" >&2
    exit 1
  }
done
valkey_verify_upstream

test_id="$(date -u +%Y%m%dT%H%M%SZ)-$$"
test_root="$valkey_work/regression/$test_id"
source_dir="$test_root/source"
mkdir -p "$source_dir" "$test_root/runtime/data" "$test_root/runtime/logs"
valkey_checkout_source "$source_dir" | tee "$test_root/source-integrity.txt"

make -C "$source_dir" -j"${VALKEY_HOST_TEST_JOBS:-2}" \
  MALLOC=libc USE_JEMALLOC=no BUILD_TLS=no BUILD_RDMA=no USE_SYSTEMD=no \
  USE_LIBBACKTRACE=no OPTIMIZATION=-O2 \
  > >(tee "$test_root/host-build.log") 2>&1
server="$source_dir/src/valkey-server"
client="$source_dir/src/valkey-cli"
[[ -x "$server" && -x "$client" ]] || {
  echo "Host build did not produce Valkey server and CLI binaries." >&2
  exit 1
}
[[ "$("$server" --version)" == "Valkey server v=$VALKEY_VERSION"* ]]

data_dir="$test_root/runtime/data"
log_dir="$test_root/runtime/logs"
port="$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1]); s.close()')"
password="$(python3 -c 'import secrets; print(secrets.token_urlsafe(36))')"
pidfile="$test_root/runtime/valkey.pid"
config_file="$test_root/runtime/valkey.conf"
server_pid=""

python3 - "$config_file" "$port" "$password" "$data_dir" "$log_dir" "$pidfile" <<'PY'
import json
import sys

path, port, password, data_dir, log_dir, pidfile = sys.argv[1:]
settings = [
    ("bind", "127.0.0.1"),
    ("protected-mode", "yes"),
    ("port", port),
    ("requirepass", password),
    ("dir", data_dir),
    ("dbfilename", "dump.rdb"),
    ("appendonly", "yes"),
    ("appenddirname", "appendonlydir"),
    ("appendfsync", "always"),
    ("save", ""),
    ("maxmemory", "32mb"),
    ("maxmemory-policy", "noeviction"),
    ("daemonize", "yes"),
    ("pidfile", pidfile),
    ("logfile", f"{log_dir}/valkey.log"),
]
with open(path, "w", encoding="utf-8") as stream:
    for name, value in settings:
        stream.write(name + " " + json.dumps(value) + "\n")
PY
chmod 600 "$config_file"

start_server() {
  "$server" "$config_file"
  for _ in $(seq 1 80); do
    if [[ -s "$pidfile" ]] && REDISCLI_AUTH="$password" "$client" \
        -h 127.0.0.1 -p "$port" --no-auth-warning PING >/dev/null 2>&1; then
      server_pid="$(<"$pidfile")"
      return 0
    fi
    sleep 0.1
  done
  cat "$log_dir/valkey.log" >&2
  echo "Valkey did not become ready." >&2
  return 1
}

stop_server() {
  if [[ -n "$server_pid" ]] && kill -0 "$server_pid" 2>/dev/null; then
    REDISCLI_AUTH="$password" "$client" -h 127.0.0.1 -p "$port" \
      --no-auth-warning SHUTDOWN NOSAVE >/dev/null 2>&1 || true
    for _ in $(seq 1 50); do
      kill -0 "$server_pid" 2>/dev/null || break
      sleep 0.1
    done
    if kill -0 "$server_pid" 2>/dev/null; then
      kill -TERM "$server_pid" 2>/dev/null || true
      for _ in $(seq 1 30); do
        kill -0 "$server_pid" 2>/dev/null || break
        sleep 0.1
      done
    fi
  fi
  server_pid=""
}
trap stop_server EXIT

cli() {
  REDISCLI_AUTH="$password" "$client" -h 127.0.0.1 -p "$port" --no-auth-warning "$@"
}

start_server
listener="$(ss -H -ltn "sport = :$port" | awk '{print $4}')"
[[ "$listener" == "127.0.0.1:$port" ]] || {
  echo "Valkey listener is not restricted to IPv4 loopback: $listener" >&2
  exit 1
}
unauthenticated="$(env -u REDISCLI_AUTH "$client" -h 127.0.0.1 -p "$port" \
  --no-auth-warning PING 2>&1 || true)"
if grep -Fxq 'PONG' <<<"$unauthenticated"; then
  echo "Unauthenticated Valkey client unexpectedly received PONG." >&2
  exit 1
fi
grep -Fq 'NOAUTH' <<<"$unauthenticated" || {
  echo "Unauthenticated Valkey request failed for an unexpected reason: $unauthenticated" >&2
  exit 1
}
[[ "$(cli PING)" == "PONG" ]]

[[ "$(cli SET contract:crud created)" == "OK" ]]
[[ "$(cli GET contract:crud)" == "created" ]]
[[ "$(cli SET contract:crud updated)" == "OK" ]]
[[ "$(cli GET contract:crud)" == "updated" ]]
[[ "$(cli DEL contract:crud)" == "1" ]]
[[ "$(cli EXISTS contract:crud)" == "0" ]]
[[ "$(cli HSET contract:hash field value)" == "1" ]]
[[ "$(cli HGET contract:hash field)" == "value" ]]
[[ "$(cli SET contract:expiry short PX 1800)" == "OK" ]]
ttl="$(cli PTTL contract:expiry)"
[[ "$ttl" =~ ^[0-9]+$ && "$ttl" -gt 0 ]]
sleep 2
[[ "$(cli EXISTS contract:expiry)" == "0" ]]
[[ "$(cli SET contract:persistent after-restart)" == "OK" ]]
[[ "$(cli CONFIG GET maxmemory | tail -1)" == "33554432" ]]
[[ "$(cli CONFIG GET maxmemory-policy | tail -1)" == "noeviction" ]]

blob="$test_root/runtime/memory-payload"
head -c 1048576 /dev/zero | tr '\000' V > "$blob"
oom_key=""
for index in $(seq 1 64); do
  output="$(cli -x SET "contract:memory:$index" < "$blob" 2>&1 || true)"
  if grep -qi 'OOM command not allowed' <<<"$output"; then
    oom_key="contract:memory:$index"
    break
  fi
  if [[ "$output" != "OK" ]]; then
    echo "Memory-limit write failed unexpectedly: $output" >&2
    exit 1
  fi
done
[[ -n "$oom_key" ]] || {
  echo "Valkey accepted writes beyond maxmemory without returning OOM." >&2
  exit 1
}
[[ "$(cli EXISTS "$oom_key")" == "0" ]]
rss_kib="$(ps -o rss= -p "$server_pid" | awk '{print $1}')"
[[ "$rss_kib" =~ ^[0-9]+$ && "$rss_kib" -gt 0 ]]

stop_server
for _ in $(seq 1 50); do
  if ! ss -H -ltn "sport = :$port" | grep -q .; then
    break
  fi
  sleep 0.1
done
start_server
[[ "$(cli GET contract:persistent)" == "after-restart" ]]
[[ "$(cli PING)" == "PONG" ]]
stop_server

printf 'Valkey %s host regressions passed: signed source, auth, loopback bind, CRUD, expiry, AOF persistence/restart, noeviction memory limit.\n' "$VALKEY_VERSION"
printf 'Disposable host server observed RSS: %s KiB (host test only)\n' "$rss_kib"
echo 'This host regression is not Android device validation.'
