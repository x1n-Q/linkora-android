#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
qa=false
if [[ "${1:-}" == "--qa" ]]; then
  qa=true
  shift
fi
apk="${1:-}"
payload_dir="${2:-}"
config_get() { python3 "$repo_root/scripts/runtime_build_config.py" get postgresql "$1"; }
python3 "$repo_root/scripts/runtime_build_config.py" validate
[[ -f "$apk" && -d "$payload_dir" ]] || {
  echo "Usage: $0 [--qa] <candidate-apk> <postgresql-payload-directory>" >&2
  exit 2
}

version="$(config_get version)"
package_name="$(config_get packageName)"
version_code="$(config_get apkVersionCode)"
version_name="$version-$version_code"
if [[ "$qa" == true ]]; then
  package_name+=".qa"
  version_name+="-qa"
fi
expected_runtime_sha="${LINKORA_POSTGRESQL_RUNTIME_SHA256:-}"
expected_asset_sha="${LINKORA_POSTGRESQL_ASSET_SHA256:-}"
[[ "$expected_runtime_sha" =~ ^[a-f0-9]{64}$ && "$expected_asset_sha" =~ ^[a-f0-9]{64}$ ]] || {
  echo "PostgreSQL APK verification requires the build's native and support-asset SHA-256 values." >&2
  exit 1
}

find_android_tool() {
  local name="$1" sdk_root candidate
  if command -v "$name" >/dev/null 2>&1; then command -v "$name"; return; fi
  sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
  while IFS= read -r candidate; do
    if [[ -x "$candidate" ]]; then printf '%s\n' "$candidate"; return; fi
  done < <(find "$sdk_root/build-tools" -mindepth 2 -maxdepth 2 -type f -name "$name" -print 2>/dev/null | sort -Vr)
  echo "Missing Android SDK verification tool: $name" >&2
  return 1
}

for command in unzip sha256sum file readelf python3 grep cmp; do
  command -v "$command" >/dev/null || { echo "Missing verifier command: $command" >&2; exit 1; }
done
aapt="$(find_android_tool aapt)"
apksigner="$(find_android_tool apksigner)"

native_payload="$payload_dir/jniLibs/arm64-v8a/libpostgres.so"
asset_payload="$payload_dir/assets/postgresql-runtime.zip"
manifest_payload="$payload_dir/assets/postgresql-payload.sha256"
[[ -f "$native_payload" && -f "$asset_payload" && -f "$manifest_payload" ]] || {
  echo "PostgreSQL candidate payload is incomplete." >&2
  exit 1
}
[[ "$(sha256sum "$native_payload" | cut -d ' ' -f 1)" == "$expected_runtime_sha" ]]
[[ "$(sha256sum "$asset_payload" | cut -d ' ' -f 1)" == "$expected_asset_sha" ]]
file "$native_payload" | grep -Fq 'ARM aarch64'
grep -Fq '/system/bin/linker64' < <(readelf -l "$native_payload")

badging="$("$aapt" dump badging "$apk")"
grep -Fq "package: name='$package_name'" <<<"$badging"
grep -Fq "versionCode='$version_code'" <<<"$badging"
grep -Fq "versionName='$version_name'" <<<"$badging"
grep -Fq "native-code: 'arm64-v8a'" <<<"$badging"
"$apksigner" verify "$apk" >/dev/null
manifest="$("$aapt" dump xmltree "$apk" AndroidManifest.xml)"
grep -Fq 'top.linkora.permission.BIND_MODULE' <<<"$manifest"
if [[ "$qa" == true ]]; then
  grep -Fq 'top.linkora.permission.BIND_MODULE_QA' <<<"$manifest"
fi
grep -Fq 'top.linkora.runtime.v2.BIND' <<<"$manifest"
grep -Fq 'top.linkora.provider.ID' <<<"$manifest"
grep -Fq 'top.linkora.runtime.postgresql' <<<"$manifest"
grep -Fq 'database.postgresql' <<<"$manifest"
grep -Fq 'top.linkora.runtime.postgresql.OPEN' <<<"$manifest"

entries="$(unzip -Z1 "$apk")"
for required in \
  lib/arm64-v8a/libpostgres.so \
  lib/arm64-v8a/libinitdb.so \
  lib/arm64-v8a/libpsql.so \
  assets/postgresql-runtime.zip \
  assets/postgresql-payload.sha256 \
  assets/licenses/POSTGRESQL-COPYRIGHT.txt \
  AndroidManifest.xml; do
  grep -Fxq "$required" <<<"$entries" || { echo "PostgreSQL APK is missing $required." >&2; exit 1; }
done
[[ "$(unzip -p "$apk" lib/arm64-v8a/libpostgres.so | sha256sum | cut -d ' ' -f 1)" == "$expected_runtime_sha" ]]
[[ "$(unzip -p "$apk" assets/postgresql-runtime.zip | sha256sum | cut -d ' ' -f 1)" == "$expected_asset_sha" ]]
cmp -s <(unzip -p "$apk" assets/licenses/POSTGRESQL-COPYRIGHT.txt) \
  "$repo_root/runtime-postgresql/src/main/assets/licenses/POSTGRESQL-COPYRIGHT.txt"

python3 - "$apk" "$payload_dir" "$repo_root/runtime-build-config.json" <<'PY'
import hashlib
import io
import json
import pathlib
import subprocess
import sys
import zipfile

apk = sys.argv[1]
payload = pathlib.Path(sys.argv[2])
config_path = pathlib.Path(sys.argv[3])
with config_path.open(encoding="utf-8") as stream:
    names = json.load(stream)["runtimes"]["postgresql"]["nativeExecutables"]
apk_zip = zipfile.ZipFile(apk)
for name in names:
    entry = f"lib/arm64-v8a/lib{name}.so"
    packaged = apk_zip.read(entry)
    source = (payload / "jniLibs/arm64-v8a" / f"lib{name}.so").read_bytes()
    if hashlib.sha256(packaged).digest() != hashlib.sha256(source).digest():
        raise SystemExit(f"APK native executable mismatch: {name}")
    if b"/system/bin/linker64" not in subprocess.check_output(
        ["readelf", "-l", str(payload / "jniLibs/arm64-v8a" / f"lib{name}.so")]
    ):
        raise SystemExit(f"Unexpected ELF interpreter: {name}")

support = zipfile.ZipFile(io.BytesIO(apk_zip.read("assets/postgresql-runtime.zip")))
names_in_zip = support.namelist()
if len(names_in_zip) != len(set(names_in_zip)):
    raise SystemExit("PostgreSQL support archive has duplicate paths")
for name in names_in_zip:
    path = pathlib.PurePosixPath(name)
    if path.is_absolute() or ".." in path.parts:
        raise SystemExit(f"Unsafe packaged support path: {name}")
required = {"share/postgres.bki", "share/postgresql.conf.sample", "lib/plpgsql.so"}
if not required.issubset(names_in_zip):
    raise SystemExit(f"Missing PostgreSQL runtime support files: {sorted(required - set(names_in_zip))}")
system_libraries = {"libc.so", "libm.so", "libdl.so"}
forbidden_sysv_symbols = {"shmget", "shmat", "shmctl", "shmdt", "semget", "semop", "semctl"}
for name in names:
    binary = payload / "jniLibs/arm64-v8a" / f"lib{name}.so"
    dynamic = subprocess.check_output(["readelf", "-d", str(binary)], text=True)
    if "(GNU_HASH)" not in dynamic and "(HASH)" not in dynamic:
        raise SystemExit(f"PostgreSQL executable is missing DT_GNU_HASH/DT_HASH: {name}")
    dynsyms = subprocess.check_output(["readelf", "--dyn-syms", "-W", str(binary)], text=True)
    found_sysv = sorted(
        sym for sym in forbidden_sysv_symbols
        if any(
            len(parts) >= 8 and parts[6] == "UND" and parts[7].split("@", 1)[0] == sym
            for parts in (line.split() for line in dynsyms.splitlines())
        )
    )
    if found_sysv:
        raise SystemExit(f"PostgreSQL executable imports Android-seccomp-blocked SysV IPC symbols ({name}): {found_sysv}")
    if name == "postgres":
        exported = {
            parts[7].split("@", 1)[0]
            for parts in (line.split() for line in dynsyms.splitlines())
            if len(parts) >= 8 and parts[6] != "UND"
        }
        for required_sym in ("str_tolower", "MemoryContextAlloc"):
            if required_sym not in exported:
                raise SystemExit(
                    f"libpostgres.so is missing exported backend symbol {required_sym!r}; "
                    "check -Wl,--export-dynamic during Android cross-build"
                )
    needed = [line.split("[", 1)[1].split("]", 1)[0] for line in dynamic.splitlines()
              if "NEEDED" in line and "[" in line]
    missing = {library for library in needed
               if library not in system_libraries and f"lib/{library}" not in names_in_zip}
    if missing:
        raise SystemExit(f"Missing Android runtime shared libraries for {name}: {sorted(missing)}")
asset_manifest = apk_zip.read("assets/postgresql-payload.sha256").decode("utf-8").splitlines()
for line in asset_manifest:
    digest, relative = line.split("  ", 1)
    if hashlib.sha256(support.read(relative)).hexdigest() != digest:
        raise SystemExit(f"PostgreSQL support file hash mismatch: {relative}")
print(f"Verified {len(names)} Android executables and {len(asset_manifest)} support files in the APK")
PY

printf 'Verified PostgreSQL runtime APK: %s %s (%s)\n' "$package_name" "$version" "$apk"
printf 'Native postgres SHA-256: %s\n' "$expected_runtime_sha"
printf 'Support archive SHA-256: %s\n' "$expected_asset_sha"
