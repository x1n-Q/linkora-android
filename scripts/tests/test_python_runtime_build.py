import hashlib
import importlib.util
import io
import tarfile
import tempfile
import unittest
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location(
    "python_runtime_build", ROOT / "scripts/python_runtime_build.py"
)
python_runtime_build = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(python_runtime_build)


class PythonRuntimeBuildTest(unittest.TestCase):
    def test_tar_path_traversal_is_rejected(self):
        with tempfile.TemporaryDirectory() as temporary:
            archive_path = Path(temporary) / "unsafe.tar"
            with tarfile.open(archive_path, "w") as archive:
                info = tarfile.TarInfo("../outside")
                info.size = 1
                archive.addfile(info, io.BytesIO(b"x"))
            with self.assertRaisesRegex(ValueError, "Unsafe archive path"):
                python_runtime_build.validate_tar(archive_path)

    def test_tar_symlink_escape_is_rejected(self):
        with tempfile.TemporaryDirectory() as temporary:
            archive_path = Path(temporary) / "unsafe-link.tar"
            with tarfile.open(archive_path, "w") as archive:
                info = tarfile.TarInfo("Python-3.14.10/link")
                info.type = tarfile.SYMTYPE
                info.linkname = "../../outside"
                archive.addfile(info)
            with self.assertRaisesRegex(ValueError, "Unsafe archive link"):
                python_runtime_build.validate_tar(archive_path)

    def test_extract_source_rejects_unexpected_root_and_preserves_existing_tree(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            archive_path = root / "source.tar.xz"
            with tarfile.open(archive_path, "w:xz") as archive:
                payload = b"source"
                info = tarfile.TarInfo("Python-9.9.9/README")
                info.size = len(payload)
                archive.addfile(info, io.BytesIO(payload))
            destination = root / "extract" / "Python-3.14.10"
            with self.assertRaisesRegex(ValueError, "Unexpected CPython source archive root"):
                python_runtime_build.extract_source(archive_path, destination, "3.14.10")
            self.assertFalse(destination.exists())

    def test_stdlib_archive_is_deterministic_and_excludes_native_extensions(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            prefix_lib = root / "prefix/lib"
            for relative, content in (
                ("python3.14/os.py", b"os module"),
                ("python3.14/test/test_sample.py", b"test"),
                ("python3.14/lib-dynload/_sample.so", b"ELF"),
                ("ossl-modules/legacy.so", b"ELF"),
            ):
                path = prefix_lib / relative
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(content)
            first = root / "one.zip"
            second = root / "two.zip"
            python_runtime_build.package_runtime(prefix_lib, first)
            python_runtime_build.package_runtime(prefix_lib, second)
            self.assertEqual(hashlib.sha256(first.read_bytes()).digest(), hashlib.sha256(second.read_bytes()).digest())
            with zipfile.ZipFile(first) as archive:
                names = set(archive.namelist())
            self.assertIn("python3.14/os.py", names)
            self.assertNotIn("python3.14/test/test_sample.py", names)
            self.assertNotIn("python3.14/lib-dynload/_sample.so", names)
            self.assertIn("ossl-modules/legacy.so", names)

    def test_native_copy_includes_runtime_dependencies_and_omits_test_modules(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            prefix_lib = root / "prefix/lib"
            dynload = prefix_lib / "python3.14/lib-dynload"
            dynload.mkdir(parents=True)
            (prefix_lib / "libpython3.14.so").write_bytes(b"python")
            (dynload / "_ssl.cpython-314-aarch64-linux-android.so").write_bytes(b"ssl")
            (dynload / "_testcapi.cpython-314-aarch64-linux-android.so").write_bytes(b"test")
            (dynload / "_ctypes_test.cpython-314-aarch64-linux-android.so").write_bytes(b"test")
            (dynload / "_xxtestfuzz.cpython-314-aarch64-linux-android.so").write_bytes(b"test")
            launcher = root / "python"
            launcher.write_bytes(b"launcher")
            output = root / "jniLibs"
            copied = python_runtime_build.copy_native_payload(prefix_lib, launcher, output, "arm64-v8a")
            names = {item.name for item in copied}
            self.assertIn("libpython_runtime.so", names)
            self.assertIn("libpython3.14.so", names)
            self.assertIn("_ssl.cpython-314-aarch64-linux-android.so", names)
            self.assertNotIn("_testcapi.cpython-314-aarch64-linux-android.so", names)
            self.assertNotIn("_ctypes_test.cpython-314-aarch64-linux-android.so", names)
            self.assertNotIn("_xxtestfuzz.cpython-314-aarch64-linux-android.so", names)


if __name__ == "__main__":
    unittest.main()
