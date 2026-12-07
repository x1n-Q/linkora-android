import hashlib
import importlib.util
import io
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location(
    "prepare_python_runtime_test_dependencies",
    ROOT / "scripts/prepare_python_runtime_test_dependencies.py",
)
dependencies = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = dependencies
SPEC.loader.exec_module(dependencies)


def wheel_bytes(name="demo", version="1.0", tag="py3-none-any"):
    dist_info = f"{name}-{version}.dist-info"
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w") as archive:
        archive.writestr(f"{name}/", "")
        archive.writestr(f"{name}/__init__.py", "VALUE = 1\n")
        archive.writestr(
            f"{dist_info}/METADATA",
            f"Metadata-Version: 2.1\nName: {name}\nVersion: {version}\n\n",
        )
        archive.writestr(
            f"{dist_info}/WHEEL",
            f"Wheel-Version: 1.0\nRoot-Is-Purelib: true\nTag: {tag}\n",
        )
    return output.getvalue()


class PythonRuntimeTestDependenciesTest(unittest.TestCase):
    def test_pins_complete_offline_flask_and_fastapi_dependency_closure(self):
        manifest = dependencies.load_manifest()
        packages = {
            dependencies.normalized_name(item["distribution"]): item
            for item in manifest["wheels"]
        }
        self.assertEqual(manifest["pythonVersion"], "3.14.10")
        self.assertEqual(packages["flask"]["version"], "3.1.3")
        self.assertEqual(packages["fastapi"]["version"], "0.123.0")
        self.assertEqual(packages["markupsafe"]["tags"], ["cp314-cp314-android_24_arm64_v8a"])
        self.assertIn("pydantic", packages)
        self.assertIn("uvicorn", packages)
        self.assertTrue(all(item["url"].startswith("https://files.pythonhosted.org/") for item in packages.values()))

    def test_requirements_are_exact_and_hash_locked(self):
        manifest = dependencies.load_manifest()
        text = dependencies.requirements_text(manifest)
        self.assertEqual(len(text.splitlines()), len(manifest["wheels"]))
        self.assertIn("Flask==3.1.3 --hash=sha256:f4bcbefc", text)
        self.assertIn("MarkupSafe==3.0.4 --hash=sha256:4ed644d7", text)
        self.assertNotIn(" @ https://", text)

    def test_stage_verifies_artifact_digest_and_wheel_metadata(self):
        content = wheel_bytes()
        artifact = {
            "distribution": "demo",
            "version": "1.0",
            "filename": "demo-1.0-py3-none-any.whl",
            "sha256": hashlib.sha256(content).hexdigest(),
            "tags": ["py3-none-any"],
        }
        manifest = {"wheels": [artifact], "maxWheelhouseBytes": 1024}
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "wheelhouse"
            result = dependencies.stage_wheelhouse(manifest, output, fetch=lambda _: content)
            self.assertEqual(result["wheelCount"], 1)
            self.assertEqual((output / artifact["filename"]).read_bytes(), content)
            self.assertIn("demo==1.0 --hash=sha256:", (output / "requirements.txt").read_text())
            self.assertTrue(dependencies.clean_wheelhouse(output))
            self.assertFalse(output.exists())

    def test_stage_rejects_bad_digest_without_leaving_partial_assets(self):
        content = wheel_bytes()
        artifact = {
            "distribution": "demo",
            "version": "1.0",
            "filename": "demo-1.0-py3-none-any.whl",
            "sha256": "0" * 64,
            "tags": ["py3-none-any"],
        }
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "wheelhouse"
            with self.assertRaisesRegex(dependencies.WheelhouseError, "SHA-256"):
                dependencies.stage_wheelhouse({"wheels": [artifact]}, output, fetch=lambda _: content)
            self.assertFalse(output.exists())

    def test_stage_rejects_metadata_or_tag_mismatch(self):
        content = wheel_bytes(name="other", version="1.0")
        artifact = {
            "distribution": "demo",
            "version": "1.0",
            "filename": "demo-1.0-py3-none-any.whl",
            "sha256": hashlib.sha256(content).hexdigest(),
            "tags": ["py3-none-any"],
        }
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(dependencies.WheelhouseError, "metadata"):
                dependencies.stage_wheelhouse(
                    {"wheels": [artifact]}, Path(directory) / "wheelhouse", fetch=lambda _: content,
                )

    def test_clean_refuses_to_remove_an_unowned_directory(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "wheelhouse"
            output.mkdir()
            (output / "keep.txt").write_text("user data")
            with self.assertRaisesRegex(dependencies.WheelhouseError, "non-generated"):
                dependencies.clean_wheelhouse(output)
            self.assertTrue((output / "keep.txt").is_file())


if __name__ == "__main__":
    unittest.main()
