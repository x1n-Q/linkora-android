#!/usr/bin/env python3
"""Safe source extraction and deterministic CPython Android asset packaging."""

from __future__ import annotations

import argparse
import json
import pathlib
import posixpath
import shutil
import sys
import tarfile
import zipfile


def validate_tar(path: pathlib.Path) -> list[tarfile.TarInfo]:
    with tarfile.open(path, "r:*") as archive:
        members = archive.getmembers()
    seen: set[str] = set()
    for member in members:
        raw_parts = member.name.split("/")
        if raw_parts and raw_parts[-1] == "":
            raw_parts.pop()
        name = pathlib.PurePosixPath(member.name)
        if (not member.name or name.is_absolute() or "\\" in member.name or
                any(part in ("", ".", "..") for part in raw_parts)):
            raise ValueError(f"Unsafe archive path in {path.name}: {member.name}")
        if member.name in seen:
            raise ValueError(f"Duplicate archive path in {path.name}: {member.name}")
        seen.add(member.name)
        if member.issym() or member.islnk():
            target = pathlib.PurePosixPath(member.linkname)
            target_base = name.parent if member.issym() else pathlib.PurePosixPath()
            resolved = pathlib.PurePosixPath(posixpath.normpath(str(target_base / target)))
            if (target.is_absolute() or "\\" in member.linkname or
                    resolved == pathlib.PurePosixPath("..") or
                    ".." in resolved.parts):
                raise ValueError(f"Unsafe archive link in {path.name}: {member.name} -> {member.linkname}")
    return members


def extract_source(archive_path: pathlib.Path, destination: pathlib.Path, version: str) -> None:
    members = validate_tar(archive_path)
    expected_root = f"Python-{version}"
    roots = {pathlib.PurePosixPath(member.name).parts[0] for member in members}
    if roots != {expected_root}:
        raise ValueError(f"Unexpected CPython source archive root: {sorted(roots)}")
    if destination.exists():
        raise ValueError(f"Refusing to overwrite an existing source tree: {destination}")
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tarfile.open(archive_path, "r:xz") as archive:
        archive.extractall(destination.parent, filter="data")
    extracted = destination.parent / expected_root
    if extracted != destination:
        extracted.rename(destination)


def dependency_rows(config_path: pathlib.Path) -> None:
    config = json.loads(config_path.read_text(encoding="utf-8"))
    for item in config["runtimes"]["python"]["androidSourceDependencies"]:
        print("\t".join((item["name"], item["url"], item["sha256"])))


def package_runtime(prefix_lib: pathlib.Path, output: pathlib.Path) -> None:
    roots = [prefix_lib / "python3.14", prefix_lib / "ossl-modules", prefix_lib / "engines-3"]
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for root in roots:
            if not root.exists():
                continue
            for path in sorted(root.rglob("*")):
                if not path.is_file() or path.is_symlink():
                    continue
                relative = path.relative_to(prefix_lib)
                if "__pycache__" in relative.parts or relative.suffix in {".pyc", ".pyo"}:
                    continue
                if relative.parts[:2] in {
                    ("python3.14", "test"), ("python3.14", "tests"),
                }:
                    continue
                if (relative.parts[0] == "python3.14" and "lib-dynload" in relative.parts and
                        (path.suffix == ".so" or path.name.startswith(("_test", "xx")))):
                    continue
                info = zipfile.ZipInfo(relative.as_posix(), date_time=(1980, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_STORED if path.suffix == ".so" else zipfile.ZIP_DEFLATED
                info.external_attr = (0o100644 << 16)
                with path.open("rb") as source:
                    archive.writestr(info, source.read())


def copy_native_payload(
    prefix_lib: pathlib.Path,
    launcher: pathlib.Path,
    output_dir: pathlib.Path,
    abi: str,
) -> list[pathlib.Path]:
    if abi != "arm64-v8a":
        raise ValueError(f"Unsupported Android ABI for the Python pack: {abi}")
    if not launcher.is_file():
        raise ValueError(f"Android Python launcher is missing: {launcher}")
    dynload = prefix_lib / "python3.14" / "lib-dynload"
    if not dynload.is_dir():
        raise ValueError(f"CPython dynamic module directory is missing: {dynload}")
    sources = [
        path for path in prefix_lib.glob("*.so")
        if path.is_file() and not path.is_symlink()
    ]
    sources.extend(
        path for path in dynload.glob("*.so")
        if path.is_file() and not path.is_symlink()
        and not _is_test_extension(path.name)
    )
    if not sources:
        raise ValueError("No Android shared libraries were produced by the CPython build.")
    names = [path.name for path in sources]
    if len(names) != len(set(names)):
        raise ValueError("CPython produced colliding shared-library basenames.")
    destination = output_dir / abi
    destination.mkdir(parents=True, exist_ok=True)
    copied: list[pathlib.Path] = []
    for source in sorted(sources):
        target = destination / source.name
        shutil.copyfile(source, target)
        target.chmod(0o755)
        copied.append(target)
    executable = destination / "libpython_runtime.so"
    shutil.copyfile(launcher, executable)
    executable.chmod(0o755)
    copied.append(executable)
    return copied


def _is_test_extension(name: str) -> bool:
    module_name = name.split(".", 1)[0]
    return module_name.startswith(("_test", "xx", "_xx")) or module_name.endswith("_test")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    dependencies = commands.add_parser("dependencies")
    dependencies.add_argument("--config", type=pathlib.Path, required=True)
    validate = commands.add_parser("validate-tars")
    validate.add_argument("archives", nargs="+", type=pathlib.Path)
    extract = commands.add_parser("extract-source")
    extract.add_argument("--archive", type=pathlib.Path, required=True)
    extract.add_argument("--destination", type=pathlib.Path, required=True)
    extract.add_argument("--version", required=True)
    package = commands.add_parser("package-runtime")
    package.add_argument("--prefix-lib", type=pathlib.Path, required=True)
    package.add_argument("--output", type=pathlib.Path, required=True)
    native = commands.add_parser("copy-native")
    native.add_argument("--prefix-lib", type=pathlib.Path, required=True)
    native.add_argument("--launcher", type=pathlib.Path, required=True)
    native.add_argument("--output-dir", type=pathlib.Path, required=True)
    native.add_argument("--abi", required=True)
    args = parser.parse_args()
    try:
        if args.command == "dependencies":
            dependency_rows(args.config)
        elif args.command == "validate-tars":
            for archive in args.archives:
                validate_tar(archive)
        elif args.command == "extract-source":
            extract_source(args.archive, args.destination, args.version)
        else:
            if args.command == "package-runtime":
                package_runtime(args.prefix_lib, args.output)
            else:
                for path in copy_native_payload(args.prefix_lib, args.launcher, args.output_dir, args.abi):
                    print(path)
    except (OSError, ValueError, tarfile.TarError, json.JSONDecodeError) as error:
        print(f"Python runtime asset preparation failed: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
