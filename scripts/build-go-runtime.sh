#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
config_get() {
	python3 "$repo_root/scripts/runtime_build_config.py" get go "$1"
}

python3 "$repo_root/scripts/runtime_build_config.py" validate
version="$(config_get version)"
source_url="$(config_get source.url)"
source_sha256="$(config_get source.sha256)"
toolchain_url="$(config_get buildToolchain.url)"
toolchain_sha256="$(config_get buildToolchain.sha256)"
compiler_path="$(config_get buildToolchain.compilerPath)"
api="$(config_get android.api)"
abi="$(config_get android.abi)"
ndk_revision="$(config_get android.ndkRevision)"
goos="$(config_get build.goos)"
goarch="$(config_get build.goarch)"
goarm64="$(config_get build.goarm64)"
cgo_enabled="$(config_get build.cgoEnabled)"
case "$cgo_enabled" in
	false|False|FALSE) cgo_value=0 ;;
	true|True|TRUE) cgo_value=1 ;;
	*) echo "Invalid Go CGO setting from runtime-build-config.json: $cgo_enabled" >&2; exit 1 ;;
esac
source_url="${source_url//\{version\}/$version}"
toolchain_url="${toolchain_url//\{version\}/$version}"

require_commands() {
	local command
	for command in "$@"; do
		command -v "$command" >/dev/null || {
			echo "Missing required command: $command" >&2
			exit 1
		}
	done
}

require_commands curl sha256sum tar file grep awk sed install cmp cp mv mkdir mktemp flock

cache_root="${LINKORA_RUNTIME_BUILD_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/linkora-runtime-builds}"
runtime_cache="$cache_root/go-runtime"
downloads="$runtime_cache/downloads"
toolchains="$runtime_cache/toolchains"
mkdir -p "$downloads" "$toolchains" "$cache_root/locks"
exec 9>"$cache_root/locks/go-runtime.lock"
flock 9

source_archive="$downloads/go${version}.src.tar.gz"
toolchain_archive="$downloads/go${version}.linux-amd64.tar.gz"
upstream_cache="${GO_UPSTREAM_CACHE:-/mnt/linkora-emulator/go-runtime-poc/downloads}"

copy_or_download() {
	local name="$1" url="$2" digest="$3" destination="$4" cached
	cached="$upstream_cache/$name"
	if [[ -f "$destination" ]]; then
		if echo "$digest  $destination" | sha256sum --check --status; then
			return
		fi
		echo "Cached Go archive exists with the wrong pinned digest; refusing to overwrite: $destination" >&2
		exit 1
	fi
	local temporary="$destination.part.$$"
	if [[ -f "$cached" ]]; then
		cp -- "$cached" "$temporary"
	else
		curl --proto '=https' --tlsv1.2 --fail --location --silent --show-error \
			"$url" --output "$temporary"
	fi
	if ! echo "$digest  $temporary" | sha256sum --check --status; then
		rm -f -- "$temporary"
		echo "Official Go SHA-256 mismatch for $name." >&2
		exit 1
	fi
	mv -n -- "$temporary" "$destination"
	if [[ -e "$temporary" ]]; then
		rm -f -- "$temporary"
	fi
}

validate_archive_paths() {
	tar -tzf "$1" | awk '
		/^(\/|[A-Za-z]:)/ || /(^|\/)\.\.($|\/)/ {
			print "Unsafe path in verified Go archive: " $0 > "/dev/stderr"
			bad = 1
		}
		END { exit bad }
	'
}

copy_or_download "go${version}.src.tar.gz" "$source_url" "$source_sha256" "$source_archive"
copy_or_download "go${version}.linux-amd64.tar.gz" "$toolchain_url" "$toolchain_sha256" "$toolchain_archive"
validate_archive_paths "$source_archive"
validate_archive_paths "$toolchain_archive"

source_version="$(tar -xOzf "$source_archive" go/VERSION | sed -n '1p')"
[[ "$source_version" == "go$version" ]] || {
	echo "Verified Go source archive contains VERSION '$source_version', expected go$version." >&2
	exit 1
}
license_temp="$(mktemp "$runtime_cache/go-license.XXXXXX")"
trap 'rm -f -- "$license_temp"' EXIT
tar -xOzf "$source_archive" go/LICENSE > "$license_temp"
cmp -s "$license_temp" "$repo_root/runtime-go/src/main/assets/licenses/GO-LICENSE.txt" || {
	echo "Packaged Go license differs from the verified source archive." >&2
	exit 1
}
rm -f -- "$license_temp"
trap - EXIT

toolchain_dir="$toolchains/go${version}-linux-amd64-${toolchain_sha256}"
go_bin="$toolchain_dir/$compiler_path"
if [[ -d "$toolchain_dir" ]]; then
	[[ -x "$go_bin" ]] || {
		echo "Pinned Go toolchain cache is incomplete; preserving it for inspection: $toolchain_dir" >&2
		exit 1
	}
else
	toolchain_stage="$(mktemp -d "$toolchains/.go${version}.stage.XXXXXX")"
	cleanup_stage() { [[ -z "${toolchain_stage:-}" ]] || rm -rf -- "$toolchain_stage"; }
	trap cleanup_stage EXIT
	tar --extract --gzip --no-same-owner --no-same-permissions --directory "$toolchain_stage" \
		--strip-components=1 --file "$toolchain_archive"
	[[ -x "$toolchain_stage/$compiler_path" ]] || {
		echo "Verified Go host archive does not contain $compiler_path." >&2
		exit 1
	}
	grep -Fq "go version go$version " <("$toolchain_stage/$compiler_path" version) || {
		echo "Go host compiler version does not match central pin $version." >&2
		exit 1
	}
	mv -n -- "$toolchain_stage" "$toolchain_dir"
	if [[ -d "$toolchain_stage" ]]; then
		echo "Pinned Go toolchain cache appeared concurrently; preserving the existing cache." >&2
		exit 1
	fi
	toolchain_stage=""
	trap - EXIT
fi
grep -Fq "go version go$version " <("$go_bin" version) || {
	echo "Cached Go compiler version does not match central pin $version." >&2
	exit 1
}

ndk_home="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-$HOME/Android/Sdk/ndk/$ndk_revision}}"
if [[ ! -f "$ndk_home/source.properties" ]] ||
	! grep -Fq "Pkg.Revision = $ndk_revision" "$ndk_home/source.properties"; then
	echo "Android NDK $ndk_revision is required; set ANDROID_NDK_HOME to that exact revision." >&2
	exit 1
fi
ndk_tools="$ndk_home/toolchains/llvm/prebuilt/linux-x86_64/bin"
ndk_readelf="$ndk_tools/llvm-readelf"
ndk_strip="$ndk_tools/llvm-strip"
for tool in "$ndk_readelf" "$ndk_strip"; do
	[[ -x "$tool" ]] || {
		echo "Required NDK tool is missing: $tool" >&2
		exit 1
	}
done

payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:-$repo_root/runtime-go/build/go-payload}"
payload="$payload_root/go/jniLibs/$abi/libgo_runtime.so"
candidate_dir="$runtime_cache/candidates/go${version}-source${source_sha256:0:12}-tool${toolchain_sha256:0:12}-api${api}-${abi}"
mkdir -p "$candidate_dir"
temporary_binary="$(mktemp "$candidate_dir/libgo_runtime.so.XXXXXX")"
trap 'rm -f -- "$temporary_binary"' EXIT
(
	cd "$repo_root/runtime-go"
	CGO_ENABLED="$cgo_value" \
		GOOS="$goos" GOARCH="$goarch" GOARM64="$goarm64" \
		GOTOOLCHAIN=local GOPROXY=off GOSUMDB=off GOENV=off \
		"$go_bin" build -trimpath -buildvcs=false \
		-ldflags "-s -w -buildid= -X main.runtimeVersion=$version -X main.targetOS=$goos -X main.targetArch=$goarch" \
		-o "$temporary_binary" ./cmd/linkora-go-runtime
)
"$ndk_strip" --strip-unneeded "$temporary_binary"
chmod 755 "$temporary_binary"
readelf_header="$("$ndk_readelf" -h "$temporary_binary")"
grep -Fq 'AArch64' <<<"$readelf_header" || {
	echo "Cross-built Go executable is not AArch64." >&2
	exit 1
}
grep -Eq 'Type:[[:space:]]+DYN ' <<<"$readelf_header" || {
	echo "Cross-built Go executable is not PIE." >&2
	exit 1
}
file "$temporary_binary" | grep -Fq 'pie executable' || {
	echo "Cross-built Go ELF is not recognized as a PIE executable." >&2
	exit 1
}
readelf_program_headers="$("$ndk_readelf" -l "$temporary_binary")"
grep -Fq '/system/bin/linker64' <<<"$readelf_program_headers" || {
	echo "Cross-built Go executable does not use Android's ARM64 linker." >&2
	exit 1
}
install -D -m755 "$temporary_binary" "$payload"
rm -f -- "$temporary_binary"
trap - EXIT

gradle_project_dir="$(config_get gradleProjectDir)"
gradle_task="$(config_get gradleTask)"
apk_path="$(config_get apkPath)"
"$repo_root/gradlew" -p "$repo_root/$gradle_project_dir" --no-daemon --offline \
	"-PlinkoraRuntimePayloadRoot=$payload_root" "$gradle_task"
apk="$repo_root/$apk_path"
[[ -f "$apk" ]] || {
	echo "Gradle did not produce the configured Go runtime APK: $apk" >&2
	exit 1
}
"$repo_root/$(config_get verifyScript)" "$apk" "$payload"

printf 'Go source: %s (official download-list SHA-256 %s)\n' "$version" "$source_sha256"
printf 'Go Linux/AMD64 host toolchain SHA-256: %s\n' "$toolchain_sha256"
printf 'Target: %s/%s API %s, NDK %s; CGO_ENABLED=%s\n' "$goos" "$goarch" "$api" "$ndk_revision" "$cgo_enabled"
printf 'Executable payload: %s\n' "$payload"
sha256sum "$payload" "$apk"
file "$payload"
