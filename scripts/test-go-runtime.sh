#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
config_get() {
	python3 "$repo_root/scripts/runtime_build_config.py" get go "$1"
}
python3 "$repo_root/scripts/runtime_build_config.py" validate
version="$(config_get version)"
toolchain_sha256="$(config_get buildToolchain.sha256)"
runtime_cache="${LINKORA_RUNTIME_BUILD_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/linkora-runtime-builds}/go-runtime"
go_bin="$runtime_cache/toolchains/go${version}-linux-amd64-${toolchain_sha256}/$(config_get buildToolchain.compilerPath)"
[[ -x "$go_bin" ]] || {
	echo "Verified Go toolchain is not cached; run scripts/build-runtime-candidate.sh go first." >&2
	exit 1
}

mkdir -p "$runtime_cache/candidates"
host_binary="$(mktemp "$runtime_cache/candidates/linkora-go-host.XXXXXX")"
log_file="$(mktemp "$runtime_cache/candidates/linkora-go-host-log.XXXXXX")"
stdout_file="$(mktemp "$runtime_cache/candidates/linkora-go-host-stdout.XXXXXX")"
server_pid=""
cleanup() {
	if [[ -n "$server_pid" ]] && kill -0 "$server_pid" 2>/dev/null; then
		kill -TERM "$server_pid" 2>/dev/null || true
		wait "$server_pid" 2>/dev/null || true
	fi
	rm -f -- "$host_binary" "$log_file" "$stdout_file"
}
trap cleanup EXIT

(
	cd "$repo_root/runtime-go"
	GOTOOLCHAIN=local GOPROXY=off GOSUMDB=off GOENV=off GOCACHE="$runtime_cache/go-cache" \
		"$go_bin" test -count=1 ./...
)
(
	cd "$repo_root/runtime-go"
	CGO_ENABLED=0 GOOS=linux GOARCH=amd64 GOTOOLCHAIN=local GOPROXY=off GOSUMDB=off GOENV=off \
		"$go_bin" build -trimpath -buildvcs=false \
		-ldflags "-s -w -buildid= -X main.runtimeVersion=$version -X main.targetOS=linux -X main.targetArch=amd64" \
		-o "$host_binary" ./cmd/linkora-go-runtime
)

"$host_binary" -listen 127.0.0.1:0 -log-file "$log_file" >"$stdout_file" 2>&1 &
server_pid=$!
listen_address=""
for _ in $(seq 1 100); do
	listen_address="$(sed -n 's/.*LISTEN_ADDR=//p' "$log_file" | head -1)"
	[[ -n "$listen_address" ]] && break
	if ! kill -0 "$server_pid" 2>/dev/null; then
		cat "$stdout_file" >&2
		echo "Go HTTP process exited before listening." >&2
		exit 1
	fi
	sleep 0.1
done
[[ "$listen_address" == 127.0.0.1:* ]] || {
	echo "Go HTTP process did not bind to a loopback ephemeral port: $listen_address" >&2
	exit 1
}
health="$(curl --fail --silent --show-error "http://$listen_address/healthz")"
grep -Fq '"status":"ok"' <<<"$health"
grep -Fq '"runtime":"go"' <<<"$health"
grep -Fq '"os":"linux"' <<<"$health"
version_response="$(curl --fail --silent --show-error "http://$listen_address/version")"
grep -Fq "\"version\":\"$version\"" <<<"$version_response"
post_status="$(curl --silent --output /dev/null --write-out '%{http_code}' -X POST "http://$listen_address/healthz")"
[[ "$post_status" == 405 ]] || {
	echo "Go HTTP process accepted an unsupported POST request (status $post_status)." >&2
	exit 1
}
grep -Fq 'LISTEN_ADDR=' "$log_file"

kill -TERM "$server_pid"
for _ in $(seq 1 100); do
	if ! kill -0 "$server_pid" 2>/dev/null; then
		break
	fi
	sleep 0.05
done
if kill -0 "$server_pid" 2>/dev/null; then
	echo "Go HTTP process did not exit after SIGTERM." >&2
	exit 1
fi
wait "$server_pid"
server_pid=""
echo "Go host unit, loopback HTTP, file logging, method rejection, and graceful SIGTERM regressions passed."
