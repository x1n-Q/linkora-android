#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/runtime_build_common.sh
source "$repo_root/scripts/runtime_build_common.sh"

runtime_id=postgresql
python3 "$repo_root/scripts/runtime_build_config.py" validate
version="$(runtime_config_get "$runtime_id" version)"
source_url="$(runtime_config_get "$runtime_id" source.url)"
source_sha256="$(runtime_config_get "$runtime_id" source.sha256)"
sidecar_url="$(runtime_config_get "$runtime_id" releaseVerification.archiveSha256Url)"
sidecar_url="${sidecar_url//\{version\}/$version}"
api="$(runtime_config_get "$runtime_id" android.api)"
abi="$(runtime_config_get "$runtime_id" android.abi)"
package_name="$(runtime_config_get "$runtime_id" packageName)"
ndk_revision="$(runtime_config_get "$runtime_id" android.ndkRevision)"

runtime_require_commands curl sha256sum tar patch make install file readelf python3 cmp
ndk_home="$(runtime_get_ndk "$runtime_id")"
toolchain="$ndk_home/toolchains/llvm/prebuilt/linux-x86_64"
cc="$toolchain/bin/aarch64-linux-android${api}-clang"
ar="$toolchain/bin/llvm-ar"
ranlib="$toolchain/bin/llvm-ranlib"
strip="$toolchain/bin/llvm-strip"
for tool in "$cc" "$ar" "$ranlib" "$strip"; do
  [[ -x "$tool" ]] || { echo "Android NDK tool is missing: $tool" >&2; exit 1; }
done

runtime_get_work_dir "$runtime_id"
work_dir="$RUNTIME_WORK_DIR"
source_archive="$work_dir/downloads/postgresql-${version}.tar.bz2"
sidecar="$source_archive.sha256"
runtime_download_verified "$source_url" "$source_archive" "$source_sha256"
if [[ ! -f "$sidecar" ]]; then
  curl --proto '=https' --tlsv1.2 --fail --location --silent --show-error \
    "$sidecar_url" --output "$sidecar.part.$$"
  mv "$sidecar.part.$$" "$sidecar"
fi
sidecar_digest="$(awk '$1 ~ /^[a-f0-9]{64}$/ { print $1 }' "$sidecar")"
[[ "$sidecar_digest" == "$source_sha256" ]] || {
  echo "PostgreSQL official SHA-256 sidecar does not match the pinned source digest." >&2
  exit 1
}

python3 - "$source_archive" <<'PY'
import pathlib
import sys
import tarfile

archive = pathlib.Path(sys.argv[1])
with tarfile.open(archive, "r:bz2") as source:
    for member in source.getmembers():
        path = pathlib.PurePosixPath(member.name)
        if path.is_absolute() or ".." in path.parts:
            raise SystemExit(f"Unsafe PostgreSQL source path: {member.name}")
        if member.issym() or member.islnk():
            target = pathlib.PurePosixPath(member.linkname)
            if target.is_absolute():
                raise SystemExit(f"Unsafe PostgreSQL source link: {member.name}")
            resolved = pathlib.PurePosixPath(member.name).parent.joinpath(target)
            depth = 0
            for part in resolved.parts:
                depth += -1 if part == ".." else (0 if part == "." else 1)
                if depth < 0:
                    raise SystemExit(f"Escaping PostgreSQL source link: {member.name}")
PY

patch_fingerprint="$(runtime_patch_fingerprint "$runtime_id")"
toolchain_fingerprint="$(printf '%s:%s:export-dynamic' "$ndk_home" "$ndk_revision" | sha256sum | cut -d ' ' -f 1)"
build_identity="${version}-${source_sha256:0:12}-${patch_fingerprint:0:12}-ndk${ndk_revision}-api${api}-${abi}-${toolchain_fingerprint:0:12}"
candidate_dir="$work_dir/candidates/$build_identity"
cached_native_dir="$candidate_dir/native"
cached_asset_dir="$candidate_dir/assets"
cache_marker="$candidate_dir/build.identity"
payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:-$work_dir/candidate-payloads}"
payload_dir="$payload_root/postgresql"
native_dir="$payload_dir/jniLibs/$abi"
assets_dir="$payload_dir/assets"
asset_zip="$assets_dir/postgresql-runtime.zip"
mkdir -p "$work_dir/sources" "$work_dir/attempts" "$candidate_dir" \
  "$native_dir" "$assets_dir"
successful=0
cleanup() {
  if [[ "$successful" == 0 && -n "${attempt_dir:-}" ]]; then
    echo "PostgreSQL source and build diagnostics preserved: $attempt_dir" >&2
  fi
  if [[ "$successful" == 1 && -n "${attempt_dir:-}" ]]; then rm -rf "$attempt_dir"; fi
  runtime_cleanup
}
trap cleanup EXIT

stage_cached_payload() {
  rm -rf "$native_dir"
  mkdir -p "$native_dir" "$assets_dir"
  cp -a "$cached_native_dir/." "$native_dir/"
  install -D -m 644 "$cached_asset_dir/postgresql-runtime.zip" "$asset_zip"
  install -D -m 644 "$cached_asset_dir/postgresql-payload.sha256" \
    "$assets_dir/postgresql-payload.sha256"
}

if [[ -f "$cache_marker" ]] && grep -Fxq "$build_identity" "$cache_marker" && \
    [[ -x "$cached_native_dir/libpostgres.so" && -f "$cached_asset_dir/postgresql-runtime.zip" &&
       -f "$cached_asset_dir/postgresql-payload.sha256" ]]; then
  stage_cached_payload
  printf 'Reused PostgreSQL candidate cache: %s\n' "$build_identity"
  sha256sum "$native_dir/libpostgres.so" "$asset_zip"
  successful=1
  exit 0
fi

attempt_dir="$work_dir/attempts/postgresql-${build_identity}-$$"
mkdir -p "$attempt_dir"
source_dir="$attempt_dir/source"
build_dir="$attempt_dir/build"
install_root="$attempt_dir/install"
mkdir -p "$source_dir" "$build_dir" "$install_root"

tar --extract --bzip2 --no-same-owner --no-same-permissions \
  --directory "$source_dir" --strip-components=1 --file "$source_archive"
[[ -f "$source_dir/configure" && -f "$source_dir/src/backend/main/main.c" &&
   -f "$source_dir/COPYRIGHT" ]] || {
  echo "Verified PostgreSQL archive is missing expected source files." >&2
  exit 1
}
cmp -s "$source_dir/COPYRIGHT" \
  "$repo_root/runtime-postgresql/src/main/assets/licenses/POSTGRESQL-COPYRIGHT.txt" || {
  echo "Packaged PostgreSQL notice differs from the verified upstream COPYRIGHT file." >&2
  exit 1
}
while IFS= read -r patch_path; do
  patch_file="$repo_root/$patch_path"
  expected="$(python3 - "$repo_root/runtime-build-config.json" "$runtime_id" "$patch_path" <<'PY'
import json
import sys
with open(sys.argv[1], encoding="utf-8") as stream:
    config = json.load(stream)
for patch in config["runtimes"][sys.argv[2]]["patches"]:
    if patch["path"] == sys.argv[3]:
        print(patch["sha256"])
        break
else:
    raise SystemExit("Patch is not declared in runtime-build-config.json")
PY
  )"
  echo "$expected  $patch_file" | sha256sum --check --status || {
    echo "PostgreSQL compatibility patch digest mismatch: $patch_path" >&2
    exit 1
  }
  patch --batch --forward --fuzz=0 --strip=1 --directory="$source_dir" < "$patch_file"
done < <(runtime_config_patches "$runtime_id")

mkdir -p "$candidate_dir" "$build_dir" "$install_root" "$native_dir" "$assets_dir"
export CC="$cc" AR="$ar" RANLIB="$ranlib"
export CFLAGS="-O2 -fstack-protector-strong -D_FORTIFY_SOURCE=2"
export BISON="${BISON:-$(command -v bison)}"
export FLEX="${FLEX:-$(command -v flex)}"
[[ -x "$BISON" && -x "$FLEX" ]] || {
  echo "PostgreSQL source build requires host bison and flex." >&2
  exit 1
}

(
  cd "$build_dir"
  pgac_cv_prog_cc_LDFLAGS_EX_BE__Wl___export_dynamic=yes \
  "$source_dir/configure" \
    --build=x86_64-pc-linux-gnu \
    --host=aarch64-linux-android \
    --prefix="/data/user/0/$package_name/files/postgresql" \
    --with-includes="$ndk_home/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/include" \
    --without-icu --without-readline --without-zlib --without-openssl \
    --without-gssapi --without-pam --without-ldap --without-bonjour \
    --without-selinux --without-systemd --without-libxml --without-libxslt \
    --without-lz4 --without-zstd --disable-nls --disable-rpath
  make -j"${POSTGRESQL_BUILD_JOBS:-2}" world-bin
  make install-world-bin DESTDIR="$install_root"
)

installed="$install_root/data/user/0/$package_name/files/postgresql"
[[ -x "$installed/bin/postgres" && -x "$installed/bin/initdb" &&
   -d "$installed/share" && -d "$installed/lib" ]] || {
  echo "PostgreSQL install tree is missing required server assets." >&2
  exit 1
}

native_list="$(runtime_config_get "$runtime_id" nativeExecutables)"
python3 - "$native_list" "$installed/bin" "$native_dir" "$toolchain" <<'PY'
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys

names = json.loads(sys.argv[1])
source_dir = pathlib.Path(sys.argv[2])
destination_dir = pathlib.Path(sys.argv[3])
readelf = pathlib.Path(sys.argv[4]) / "bin/llvm-readelf"
destination_dir.mkdir(parents=True, exist_ok=True)
for name in names:
    source = source_dir / name
    if not source.is_file() or not os.access(source, os.X_OK):
        raise SystemExit(f"Missing executable from PostgreSQL install: {source}")
    destination = destination_dir / f"lib{name}.so"
    shutil.copyfile(source, destination)
    destination.chmod(0o755)
    header = subprocess.check_output([readelf, "-h", destination], text=True)
    program = subprocess.check_output([readelf, "-l", destination], text=True)
    if (
        "AArch64" not in header
        or not re.search(r"Type:\s+DYN\b", header)
        or not re.search(r"Entry point address:\s+0x[1-9a-fA-F][0-9a-fA-F]*\b", header)
    ):
        raise SystemExit(f"Not an ARM64 PIE executable: {destination}")
    if "/system/bin/linker64" not in program:
        raise SystemExit(f"Wrong Android dynamic linker: {destination}")
PY

temporary_assets="$attempt_dir/assets"
mkdir -p "$temporary_assets"
python3 - "$installed" "$temporary_assets/postgresql-runtime.zip" \
  "$temporary_assets/postgresql-payload.sha256" <<'PY'
import hashlib
import pathlib
import sys
import zipfile

install = pathlib.Path(sys.argv[1])
archive_path = pathlib.Path(sys.argv[2])
manifest_path = pathlib.Path(sys.argv[3])
roots = [install / "share", install / "lib"]
entries = []
with zipfile.ZipFile(archive_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
    for root in roots:
        if not root.is_dir():
            raise SystemExit(f"Missing PostgreSQL payload directory: {root}")
        for source in sorted(root.rglob("*")):
            if not source.is_file() and not source.is_symlink():
                continue
            relative = source.relative_to(install).as_posix()
            if relative.startswith("lib/") and not (
                source.name.endswith(".so") or ".so." in source.name
            ):
                continue
            resolved = source.resolve(strict=True)
            if not resolved.is_relative_to(root):
                raise SystemExit(f"Shared object symlink escapes PostgreSQL install: {source}")
            data = resolved.read_bytes()
            entry = zipfile.ZipInfo(relative, date_time=(1980, 1, 1, 0, 0, 0))
            entry.compress_type = zipfile.ZIP_DEFLATED
            entry.external_attr = 0o100644 << 16
            archive.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
            entries.append(f"{hashlib.sha256(data).hexdigest()}  {relative}")
manifest_path.write_text("\n".join(entries) + "\n", encoding="utf-8")
PY

rm -rf "$cached_native_dir" "$cached_asset_dir"
mkdir -p "$cached_native_dir" "$cached_asset_dir"
cp -a "$native_dir/." "$cached_native_dir/"
install -m 644 "$temporary_assets/postgresql-runtime.zip" "$cached_asset_dir/postgresql-runtime.zip"
install -m 644 "$temporary_assets/postgresql-payload.sha256" "$cached_asset_dir/postgresql-payload.sha256"
printf '%s\n' "$build_identity" > "$cache_marker.tmp.$$"
mv -f "$cache_marker.tmp.$$" "$cache_marker"
rm -rf "$native_dir"
mkdir -p "$native_dir"
cp -a "$cached_native_dir/." "$native_dir/"
install -m 644 "$cached_asset_dir/postgresql-runtime.zip" "$asset_zip"
install -m 644 "$cached_asset_dir/postgresql-payload.sha256" \
  "$assets_dir/postgresql-payload.sha256"

printf 'PostgreSQL source: %s\n' "$version"
printf 'PostgreSQL official source sidecar and pinned SHA-256 verified: %s\n' "$source_sha256"
printf 'Android target: %s API %s, NDK %s\n' "$abi" "$api" "$ndk_revision"
printf 'Native executables: %s\n' "$(find "$native_dir" -maxdepth 1 -type f | wc -l)"
printf 'Bundled PostgreSQL support-asset ZIP: %s\n' "$asset_zip"
sha256sum "$native_dir/libpostgres.so" "$asset_zip"
successful=1
