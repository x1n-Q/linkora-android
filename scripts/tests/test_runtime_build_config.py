import copy
import hashlib
import sys
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

from runtime_build_config import load_config, validate_config


class RuntimeBuildConfigTest(unittest.TestCase):
    def setUp(self):
        self.config = load_config()

    def test_existing_runtime_identity_is_preserved(self):
        for runtime_id, runtime in self.config["runtimes"].items():
            gradle_project_dir = runtime.get("gradleProjectDir")
            gradle_task = str(runtime.get("gradleTask", ""))
            if gradle_project_dir:
                module_dir = gradle_project_dir
            elif gradle_task.startswith(":") and ":" in gradle_task[1:]:
                module_dir = gradle_task.split(":")[1]
            else:
                module_dir = f"runtime-{runtime_id}"
            text = (ROOT / module_dir / "build.gradle.kts").read_text()
            self.assertIn(f'applicationId = "{runtime["packageName"]}"', text)

    def test_compatibility_patch_digests_are_current(self):
        for runtime_id, runtime in self.config["runtimes"].items():
            for patch in runtime["patches"]:
                actual = hashlib.sha256((ROOT / patch["path"]).read_bytes()).hexdigest()
                self.assertEqual(actual, patch["sha256"], runtime_id)

    def test_unsupported_series_change_is_rejected(self):
        config = copy.deepcopy(self.config)
        config["runtimes"]["php"]["version"] = "9.0.0"
        with self.assertRaisesRegex(ValueError, "outside supportedSeries"):
            validate_config(config)

    def test_package_identity_change_is_rejected(self):
        config = copy.deepcopy(self.config)
        config["runtimes"]["node"]["packageName"] = "top.linkora.runtime.other"
        with self.assertRaisesRegex(ValueError, "does not match its APK"):
            validate_config(config)

    def test_patch_digest_change_is_rejected(self):
        config = copy.deepcopy(self.config)
        config["runtimes"]["php"]["patches"][0]["sha256"] = "0" * 64
        with self.assertRaisesRegex(ValueError, "patch digest mismatch"):
            validate_config(config)

    def test_unpinned_source_is_rejected(self):
        config = copy.deepcopy(self.config)
        config["runtimes"]["php"]["source"]["sha256"] = "not-a-digest"
        with self.assertRaisesRegex(ValueError, "source digest is invalid"):
            validate_config(config)

    def test_sqlite_uses_pinned_sha3_and_an_independent_apk_identity(self):
        sqlite = self.config["runtimes"]["sqlite"]
        self.assertEqual("sqlite-official-download-page", sqlite["releaseVerification"]["kind"])
        self.assertEqual("top.linkora.runtime.sqlite", sqlite["packageName"])
        self.assertEqual("3", sqlite["supportedSeries"])
        self.assertRegex(sqlite["source"]["sha3_256"], r"^[a-f0-9]{64}$")
        self.assertTrue(sqlite["releasePolicy"]["scheduled"])
        self.assertIn(sqlite["releasePolicy"]["validationStatus"], ("validated", "unvalidated"))
        self.assertFalse(sqlite["releasePolicy"]["allowMajorUpgrade"])
        self.assertTrue(sqlite["releasePolicy"]["allowMinorUpgrade"])
        self.assertTrue(sqlite["releasePolicy"]["allowPatchUpgrade"])

        config = copy.deepcopy(self.config)
        config["runtimes"]["sqlite"]["source"]["sha3_256"] = "bad"
        with self.assertRaisesRegex(ValueError, "source digest is invalid"):
            validate_config(config)

    def test_nginx_uses_pinned_official_signature_and_independent_package(self):
        nginx = self.config["runtimes"]["nginx"]
        self.assertEqual("nginx-openpgp-signature", nginx["releaseVerification"]["kind"])
        self.assertEqual("top.linkora.runtime.nginx", nginx["packageName"])
        self.assertEqual("1.30", nginx["supportedSeries"])
        self.assertTrue(nginx["releasePolicy"]["scheduled"])
        self.assertIn(nginx["releasePolicy"]["validationStatus"], ("validated", "unvalidated"))
        self.assertEqual("arm64-v8a", nginx["android"]["abi"])
        self.assertGreaterEqual(len(nginx["releaseVerification"]["trustedSigningKeys"]), 2)

        bad = copy.deepcopy(self.config)
        bad["runtimes"]["nginx"]["releaseVerification"]["trustedSigningKeys"][0]["url"] = "https://example.org/key.asc"
        with self.assertRaisesRegex(ValueError, "https://nginx.org/keys/"):
            validate_config(bad)

    def test_valkey_source_pins_and_candidate_policy_are_centralized(self):
        valkey = self.config["runtimes"]["valkey"]
        self.assertEqual("valkey-github-signed-commit", valkey["releaseVerification"]["kind"])
        self.assertEqual("top.linkora.runtime.valkey", valkey["packageName"])
        self.assertEqual("9.2", valkey["supportedSeries"])
        self.assertRegex(valkey["source"]["commit"], r"^[a-f0-9]{40}$")
        self.assertRegex(valkey["source"]["tree"], r"^[a-f0-9]{40}$")
        self.assertTrue(valkey["releasePolicy"]["scheduled"])
        self.assertIn(valkey["releasePolicy"]["validationStatus"], ("validated", "unvalidated"))

        config = copy.deepcopy(self.config)
        config["runtimes"]["valkey"]["source"]["commit"] = "bad"
        with self.assertRaisesRegex(ValueError, "Valkey source commit pin is invalid"):
            validate_config(config)

    def test_go_pack_uses_central_official_source_and_host_toolchain_pins(self):
        go = self.config["runtimes"]["go"]
        self.assertEqual("go-official-downloads-json", go["releaseVerification"]["kind"])
        self.assertEqual("top.linkora.runtime.go", go["packageName"])
        self.assertEqual("1.27", go["supportedSeries"])
        self.assertFalse(go["releasePolicy"]["scheduled"])
        self.assertEqual("unvalidated", go["releasePolicy"]["validationStatus"])
        self.assertEqual("https://go.dev/dl/go{version}.src.tar.gz", go["source"]["url"])
        self.assertEqual("https://go.dev/dl/go{version}.linux-amd64.tar.gz", go["buildToolchain"]["url"])
        self.assertEqual(
            {"goos": "android", "goarch": "arm64", "goarm64": "v8.0", "cgoEnabled": False},
            go["build"],
        )

        config = copy.deepcopy(self.config)
        config["runtimes"]["go"]["buildToolchain"]["sha256"] = "bad"
        with self.assertRaisesRegex(ValueError, "Go host toolchain SHA-256"):
            validate_config(config)

    def test_openjdk_four_part_version_and_build_inputs_are_pinned(self):
        runtime = self.config["runtimes"]["openjdk"]
        self.assertRegex(runtime["version"], r"^17\.0\.\d+(\.\d+)?$")
        self.assertEqual("top.linkora.runtime.openjdk", runtime["packageName"])
        self.assertEqual("openjdk-jdk17u-github-tags", runtime["releaseVerification"]["kind"])
        self.assertEqual("unsigned", runtime["source"]["tagSignature"])
        self.assertEqual("openjdk", runtime["releaseVerification"]["kind"].split("-")[0])
        self.assertTrue(runtime["releasePolicy"]["scheduled"])
        self.assertIn(runtime["releasePolicy"]["validationStatus"], ("validated", "unvalidated"))
        self.assertEqual("27.1.12297006", runtime["android"]["ndkRevision"])
        self.assertTrue(all(len(dep["sha256"]) == 64 for dep in runtime["androidSourceDependencies"]))
        self.assertEqual(
            ["autoconf", "libfontconfig1-dev", "libx11-dev", "libxrender-dev"],
            runtime["buildHostDependencies"]["ubuntuPackages"],
        )
        self.assertIn("X11/extensions/Xrender.h", runtime["buildHostDependencies"]["requiredHeaders"])
        self.assertEqual("3.31.12", runtime["buildHostTools"]["cmake"]["version"])
        self.assertEqual(
            "https://cmake.org/files/v3.31/cmake-3.31.12-linux-x86_64.tar.gz",
            runtime["buildHostTools"]["cmake"]["url"],
        )
        self.assertRegex(runtime["buildHostTools"]["cmake"]["sha256"], r"^[a-f0-9]{64}$")
        sound_patch = runtime["postRecipePatches"][0]
        self.assertEqual("scripts/patches/openjdk-17-android-jsound.patch", sound_patch["path"])
        self.assertRegex(sound_patch["sha256"], r"^[a-f0-9]{64}$")
        sound_patch_text = (ROOT / sound_patch["path"]).read_text(encoding="utf-8")
        self.assertIn("findstring android,$(TARGET)", sound_patch_text)
        self.assertIn("linux/native/libjsound", sound_patch_text)
        self.assertNotIn("OPENJDK_TARGET_AUTOCONF_NAME", sound_patch_text)
        cleaner = next(dep for dep in runtime["androidSourceDependencies"] if dep.get("buildTimeOnly"))
        self.assertTrue(cleaner["url"].startswith("https://"))
        self.assertRegex(runtime["source"]["commit"], r"^[a-f0-9]{40}$")

        config = copy.deepcopy(self.config)
        config["runtimes"]["openjdk"]["version"] = "17.0.21-ea"
        with self.assertRaisesRegex(ValueError, "stable numeric release"):
            validate_config(config)

        config = copy.deepcopy(self.config)
        config["runtimes"]["openjdk"]["postRecipePatches"][0]["sha256"] = "0" * 64
        with self.assertRaisesRegex(ValueError, "post-recipe patch digest mismatch"):
            validate_config(config)

    def test_bun_uses_signed_official_android_binary_without_claiming_source_compilation(self):
        bun = self.config["runtimes"]["bun"]
        self.assertEqual("verified-upstream-binary", bun["buildMethod"])
        self.assertEqual("bun-openpgp-shasums", bun["releaseVerification"]["kind"])
        self.assertEqual("top.linkora.runtime.bun.modular", bun["packageName"])
        self.assertEqual(":runtime-bun-modular:assembleDebug", bun["gradleTask"])
        self.assertEqual(28, bun["android"]["api"])
        self.assertEqual("arm64-v8a", bun["android"]["abi"])
        self.assertTrue(bun["releasePolicy"]["scheduled"])
        self.assertIn(bun["releasePolicy"]["validationStatus"], ("validated", "unvalidated"))
        self.assertEqual("F3DCC08A8572C0749B3E18888EAB4D40A7B22B59",
                         bun["releaseVerification"]["signingFingerprint"])

        config = copy.deepcopy(self.config)
        config["runtimes"]["bun"]["android"]["api"] = 26
        with self.assertRaisesRegex(ValueError, "unsupported Android target"):
            validate_config(config)

        config = copy.deepcopy(self.config)
        config["runtimes"]["bun"]["releaseVerification"]["signingFingerprint"] = "0" * 40
        with self.assertRaisesRegex(ValueError, "Bun checksum signer fingerprint"):
            validate_config(config)


if __name__ == "__main__":
    unittest.main()
