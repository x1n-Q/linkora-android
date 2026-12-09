import hashlib
import json
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]


class OpenJdkCandidateTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        payload_root = Path(os.environ.get("LINKORA_RUNTIME_PAYLOAD_ROOT", ROOT / "runtime-payloads")).resolve()
        cls.payload = payload_root / "openjdk"
        if not cls.payload.exists():
            raise unittest.SkipTest("OpenJDK candidate payload has not been built.")
        cls.manifest = json.loads((cls.payload / "candidate-manifest.json").read_text())

    def test_manifest_is_bound_to_central_pins_and_target(self):
        config = json.loads((ROOT / "runtime-build-config.json").read_text())["runtimes"]["openjdk"]
        self.assertEqual("openjdk", self.manifest["runtime"])
        self.assertEqual(config["version"], self.manifest["version"])
        self.assertEqual(config["android"]["api"], self.manifest["androidApi"])
        self.assertEqual(config["android"]["abi"], self.manifest["abi"])
        self.assertEqual(config["source"]["commit"], self.manifest["upstreamCommit"])
        self.assertEqual(config["source"]["tree"], self.manifest["upstreamTree"])
        self.assertEqual(config["buildRecipe"]["commit"], self.manifest["buildRecipeCommit"])
        self.assertEqual(config["buildRecipe"]["tree"], self.manifest["buildRecipeTree"])
        self.assertEqual(
            [
                {"path": patch["path"], "sha256": patch["sha256"]}
                for patch in config["patches"] + config["postRecipePatches"]
            ],
            self.manifest["compatibilityPatches"],
        )

    def test_launcher_and_runtime_asset_match_the_build_manifest(self):
        launcher = self.payload / "jniLibs/arm64-v8a/libjava_runtime.so"
        asset = self.payload / "assets/openjdk-runtime.zip"
        self.assertEqual(self.manifest["launcherSha256"], hashlib.sha256(launcher.read_bytes()).hexdigest())
        self.assertEqual(self.manifest["runtimeAssetSha256"], hashlib.sha256(asset.read_bytes()).hexdigest())
        elf = subprocess.run(["readelf", "-h", str(launcher)], check=True, capture_output=True, text=True).stdout
        self.assertIn("AArch64", elf)
        self.assertRegex(elf, r"Type:\s+DYN \(")
        self.assertRegex(elf, r"Entry point address:\s+0x[1-9a-fA-F][0-9a-fA-F]*")
        program_headers = subprocess.run(["readelf", "-l", str(launcher)], check=True, capture_output=True, text=True).stdout
        self.assertIn("INTERP", program_headers)
        self.assertIn("/system/bin/linker64", program_headers)
        dynamic = subprocess.run(["readelf", "-d", str(launcher)], check=True, capture_output=True, text=True).stdout
        self.assertRegex(dynamic, r"\((GNU_)?HASH\)")

    def test_runtime_image_elf_binaries_retain_android_symbol_hash_tables(self):
        asset = self.payload / "assets/openjdk-runtime.zip"
        with zipfile.ZipFile(asset) as archive, tempfile.TemporaryDirectory() as directory:
            for entry in archive.infolist():
                if entry.is_dir():
                    continue
                data = archive.read(entry.filename)
                if not data.startswith(b"\x7fELF"):
                    continue
                target = Path(directory) / Path(entry.filename).name
                target.write_bytes(data)
                dynamic = subprocess.run(
                    ["readelf", "-d", str(target)], check=True, capture_output=True, text=True
                ).stdout
                if "Dynamic section" in dynamic:
                    self.assertRegex(
                        dynamic,
                        r"\((GNU_)?HASH\)",
                        f"OpenJDK ELF {entry.filename} is missing DT_HASH/DT_GNU_HASH for Android linker",
                    )

    def test_java_sound_jni_is_present_without_a_linux_alsa_dependency(self):
        asset = self.payload / "assets/openjdk-runtime.zip"
        with zipfile.ZipFile(asset) as archive:
            sound_library = archive.read("lib/libjsound.so")
        with tempfile.TemporaryDirectory() as directory:
            library_path = Path(directory) / "libjsound.so"
            library_path.write_bytes(sound_library)
            dynamic = subprocess.run(
                ["readelf", "-d", str(library_path)], check=True, capture_output=True, text=True
            ).stdout
            undefined = subprocess.run(
                ["nm", "-D", "--undefined-only", str(library_path)],
                check=True,
                capture_output=True,
                text=True,
            ).stdout
        self.assertNotIn("libasound.so", dynamic)
        self.assertNotRegex(undefined, r"\bsnd_[A-Za-z0-9_]+")

    def test_runtime_image_is_safe_complete_and_retains_openjdk_licenses(self):
        archive_path = self.payload / "assets/openjdk-runtime.zip"
        with zipfile.ZipFile(archive_path) as archive:
            entries = archive.infolist()
            self.assertLessEqual(len(entries), 100_000)
            names = set()
            expanded = 0
            for entry in entries:
                normalized = entry.filename.replace("\\", "/")
                parts = normalized.rstrip("/").split("/")
                self.assertFalse(normalized.startswith("/"), normalized)
                self.assertNotIn("", parts, normalized)
                self.assertNotIn(".", parts, normalized)
                self.assertNotIn("..", parts, normalized)
                self.assertNotIn(normalized, names, normalized)
                names.add(normalized)
                self.assertNotEqual(0o120000, (entry.external_attr >> 16) & 0o170000, normalized)
                expanded += entry.file_size
            self.assertLessEqual(expanded, 1_500 * 1024 * 1024)
            required = {
                "release", "lib/modules", "lib/server/libjvm.so",
                "legal/java.base/LICENSE", "legal/java.base/ASSEMBLY_EXCEPTION",
            }
            self.assertTrue(required.issubset(names), sorted(required - names))
            release = archive.read("release").decode()
            self.assertIn(f'JAVA_VERSION="{self.manifest["version"]}"', release)
            self.assertTrue(archive.read("legal/java.base/LICENSE").strip())
            self.assertTrue(archive.read("legal/java.base/ASSEMBLY_EXCEPTION").strip())


class OpenJdkCrossBuildIsolationTest(unittest.TestCase):
    def test_freetype_cross_build_isolates_host_headers_and_pkg_config(self):
        build_script = (ROOT / "scripts/build-openjdk-runtime.sh").read_text(encoding="utf-8")
        self.assertIn(
            "env -u CFLAGS -u CXXFLAGS -u CPPFLAGS -u PKG_CONFIG_PATH -u PKG_CONFIG_SYSROOT_DIR",
            build_script,
        )
        self.assertIn("PKG_CONFIG=false", build_script)
        self.assertIn('PKG_CONFIG_LIBDIR=""', build_script)
        self.assertIn('EXTRA_ARGS="--with-bzip2=no --with-brotli=no --with-librsvg=no"', build_script)
        self.assertIn('export CFLAGS="-I$ANDROID_INCLUDE"', build_script)
        self.assertNotIn('export CFLAGS="${CFLAGS:+$CFLAGS }-I$ANDROID_INCLUDE -I$x11_include"', build_script)
        self.assertIn("sh ./config.sub aarch64-linux-android", build_script)
        self.assertIn('"$elf_cleaner" --api-level "$LINKORA_ANDROID_API" "$file"', build_script)

    def test_ci_openjdk_host_dependency_install_is_bounded_and_noninteractive(self):
        workflow = (ROOT / ".github/workflows/runtime-candidate.yml").read_text(encoding="utf-8")
        self.assertIn("Acquire::ForceIPv4=true", workflow)
        self.assertIn("Acquire::http::Pipeline-Depth=0", workflow)
        self.assertIn("Acquire::http::Timeout=15", workflow)
        self.assertIn("Acquire::https::Timeout=15", workflow)
        self.assertIn("Dpkg::Use-Pty=0", workflow)
        self.assertIn("DEBIAN_FRONTEND=noninteractive", workflow)
        self.assertIn("timeout --foreground --kill-after=15s", workflow)
        self.assertIn("http://archive.ubuntu.com/ubuntu/", workflow)

    def test_openjdk_device_test_requests_service_metadata(self):
        device_test = (
            ROOT / "app/src/androidTest/java/top/linkora/mobile/runtime/OpenJdkRuntimeDeviceTest.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("PackageManager.GET_META_DATA", device_test)

    def test_openjdk_output_capture_handles_pipe_close_on_stop(self):
        manager = (
            ROOT / "runtime-openjdk/src/main/java/top/linkora/runtime/openjdk/OpenJdkProcessManager.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("catch (_: java.io.IOException)", manager)

    def test_openjdk_activity_and_same_uid_binder_are_usable(self):
        service = (
            ROOT / "runtime-openjdk/src/main/java/top/linkora/runtime/openjdk/OpenJdkRuntimeService.kt"
        ).read_text(encoding="utf-8")
        activity = (
            ROOT / "runtime-openjdk/src/main/java/top/linkora/runtime/openjdk/OpenJdkRuntimeActivity.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("android.os.Binder.getCallingUid() == android.os.Process.myUid()", service)
        self.assertIn('.setType("*/*")', activity)
        self.assertNotIn('.setType("application/java-archive")', activity)


if __name__ == "__main__":
    unittest.main(argv=[sys.argv[0]], verbosity=2)
