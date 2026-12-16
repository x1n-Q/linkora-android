import copy
import hashlib
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

from monitor_runtime_releases import (
    ReleaseError,
    parse_node_release,
    parse_go_release,
    parse_openjdk_release,
    resolve_openjdk_release,
    version_tuple,
    parse_nginx_release,
    parse_php_release,
    parse_python_release_index,
    parse_python_release_page,
    parse_sqlite_release,
    parse_postgresql_index,
    parse_postgresql_sidecar,
    parse_valkey_releases,
    parse_bun_releases,
    update_config,
    fetch_release,
    render_pr_body,
    stream_verified_archive,
)
from runtime_build_config import load_config


class RuntimeReleaseMonitorTest(unittest.TestCase):
    @staticmethod
    def go_index(version="1.27.4"):
        return [{
            "version": f"go{version}",
            "stable": True,
            "files": [
                {"filename": f"go{version}.src.tar.gz", "version": f"go{version}", "kind": "source", "sha256": "a" * 64},
                {"filename": f"go{version}.linux-amd64.tar.gz", "version": f"go{version}", "kind": "archive", "os": "linux", "arch": "amd64", "sha256": "b" * 64},
            ],
        }]

    @staticmethod
    def go_runtime():
        return {
            "version": "1.27.2",
            "apkVersionCode": 41,
            "packageName": "top.linkora.runtime.go",
            "supportedSeries": "1.27",
            "releasePolicy": {
                "scheduled": False,
                "channel": "stable-and-security",
                "allowMajorUpgrade": False,
                "allowMinorUpgrade": False,
                "allowPatchUpgrade": True,
                "validationStatus": "unvalidated",
            },
            "releaseVerification": {"kind": "go-official-downloads-json"},
            "source": {"url": "https://go.dev/dl/go{version}.src.tar.gz", "sha256": "0" * 64},
            "buildToolchain": {"url": "https://go.dev/dl/go{version}.linux-amd64.tar.gz", "sha256": "1" * 64},
        }

    @staticmethod
    def go_release(version="1.27.4"):
        return {
            "version": version,
            "date": "2026-11-10",
            "security": True,
            "releaseUrl": "https://go.dev/doc/devel/release",
            "releaseNotesUrl": "https://go.dev/doc/devel/release",
            "releaseNotes": "includes security fixes to net/http",
            "sourceUrl": f"https://go.dev/dl/go{version}.src.tar.gz",
            "sourceSha256": "a" * 64,
            "buildToolchainUrl": f"https://go.dev/dl/go{version}.linux-amd64.tar.gz",
            "buildToolchainSha256": "b" * 64,
            "verificationMethod": "Go official downloads JSON hashes",
            "verifiedAt": "2026-12-07T00:00:00+00:00",
        }

    def test_go_selects_latest_stable_exact_supported_series_and_release_metadata(self):
        index = self.go_index("1.27.2") + self.go_index("1.27.4") + self.go_index("1.28.0")
        index.append({"version": "go1.27.5rc1", "stable": False, "files": []})
        history = """
          <h2>go1.27.4 (released 2026-11-10)</h2>
          <p>Go 1.27.4 includes security fixes to net/http and other packages.</p>
          <h2>go1.27.2 (released 2026-10-08)</h2>
          <p>Prior release information.</p>
        """
        release = parse_go_release(
            index,
            "1.27",
            history,
            "https://go.dev/doc/devel/release",
            "https://go.dev/dl/go{version}.src.tar.gz",
            "https://go.dev/dl/go{version}.linux-amd64.tar.gz",
        )
        self.assertEqual(release["version"], "1.27.4")
        self.assertEqual(release["date"], "2026-11-10")
        self.assertTrue(release["security"])
        self.assertEqual(release["sourceSha256"], "a" * 64)
        self.assertEqual(release["buildToolchainSha256"], "b" * 64)
        self.assertIn("security fixes", release["releaseNotes"])
        self.assertEqual(release["buildToolchainUrl"], "https://go.dev/dl/go1.27.4.linux-amd64.tar.gz")

    def test_go_prereleases_are_excluded_and_series_is_exact(self):
        index = [
            {"version": "go1.27.5rc1", "stable": False, "files": []},
            *self.go_index("1.28.0"),
        ]
        with self.assertRaisesRegex(ReleaseError, "no stable release"):
            parse_go_release(
                index, "1.27", "", "https://go.dev/doc/devel/release",
                "https://go.dev/dl/go{version}.src.tar.gz",
                "https://go.dev/dl/go{version}.linux-amd64.tar.gz",
            )

    def test_go_rejects_missing_or_malformed_hash_for_either_archive(self):
        for archive_name, value in (
            ("go1.27.4.src.tar.gz", None),
            ("go1.27.4.src.tar.gz", "z" * 64),
            ("go1.27.4.linux-amd64.tar.gz", None),
            ("go1.27.4.linux-amd64.tar.gz", "not-a-digest"),
        ):
            with self.subTest(archive=archive_name, value=value):
                index = self.go_index()
                archive = next(entry for entry in index[0]["files"] if entry["filename"] == archive_name)
                if value is None:
                    archive.pop("sha256")
                else:
                    archive["sha256"] = value
                with self.assertRaisesRegex(ReleaseError, "valid SHA-256"):
                    parse_go_release(
                        index, "1.27", "<h2>go1.27.4 (released 2026-11-10)</h2>",
                        "https://go.dev/doc/devel/release",
                        "https://go.dev/dl/go{version}.src.tar.gz",
                        "https://go.dev/dl/go{version}.linux-amd64.tar.gz",
                    )

    def test_go_update_changes_both_archive_pins_without_changing_identity_or_policy(self):
        runtime = self.go_runtime()
        config = {"runtimes": {"go": runtime}}
        old_runtime = copy.deepcopy(runtime)
        package = runtime["packageName"]
        policy = copy.deepcopy(runtime["releasePolicy"])
        release = self.go_release()
        status, updated = update_config("go", config, release)
        self.assertEqual(status, "update")
        self.assertEqual(updated["packageName"], package)
        self.assertEqual(updated["apkVersionCode"], 42)
        self.assertEqual(updated["apkVersionName"], "1.27.4-42")
        self.assertEqual(updated["releasePolicy"], policy)
        self.assertEqual(updated["source"]["url"], "https://go.dev/dl/go{version}.src.tar.gz")
        self.assertEqual(updated["source"]["sha256"], "a" * 64)
        self.assertEqual(updated["buildToolchain"]["url"], "https://go.dev/dl/go{version}.linux-amd64.tar.gz")
        self.assertEqual(updated["buildToolchain"]["sha256"], "b" * 64)
        body = render_pr_body("go", old_runtime, updated, release)
        self.assertIn("go1.27.4.src.tar.gz", body)
        self.assertIn("go1.27.4.linux-amd64.tar.gz", body)
        self.assertIn("`" + "a" * 64 + "`", body)
        self.assertIn("`" + "b" * 64 + "`", body)
        self.assertIn("security-related: **Yes**", body)
        self.assertIn("includes security fixes", body)

    def test_go_same_version_digest_mutation_is_rejected_for_both_archives(self):
        for digest_field in ("sourceSha256", "buildToolchainSha256"):
            with self.subTest(digest=digest_field):
                runtime = self.go_runtime()
                runtime["version"] = "1.27.4"
                runtime["source"]["sha256"] = "a" * 64
                runtime["buildToolchain"]["sha256"] = "b" * 64
                release = self.go_release("1.27.4")
                release[digest_field] = "c" * 64
                with self.assertRaisesRegex(ReleaseError, "checksum.*changed"):
                    update_config("go", {"runtimes": {"go": runtime}}, release)

    def test_go_downgrade_is_rejected(self):
        runtime = self.go_runtime()
        runtime["version"] = "1.27.4"
        with self.assertRaisesRegex(ReleaseError, "Refusing downgrade"):
            update_config("go", {"runtimes": {"go": runtime}}, self.go_release("1.27.3"))

    def test_go_fetch_downloads_and_verifies_source_and_host_toolchain(self):
        runtime = self.go_runtime()
        runtime["releaseVerification"] = {
            "kind": "go-official-downloads-json",
            "indexUrl": "https://go.dev/dl/?mode=json",
            "releaseNotesUrl": "https://go.dev/doc/devel/release",
        }
        index_bytes = json.dumps(self.go_index()).encode()
        notes = b"<h2>go1.27.4 (released 2026-11-10)</h2><p>Security fixes.</p>"
        with tempfile.TemporaryDirectory() as directory, patch(
            "monitor_runtime_releases.read_url", side_effect=[index_bytes, notes]
        ), patch("monitor_runtime_releases.stream_verified_archive") as verify_archive:
            release = fetch_release("go", runtime, Path(directory))
        self.assertEqual(release["sourceSha256"], "a" * 64)
        self.assertEqual(release["buildToolchainSha256"], "b" * 64)
        self.assertEqual(verify_archive.call_count, 2)
        self.assertEqual(verify_archive.call_args_list[0].args[1], "a" * 64)
        self.assertEqual(verify_archive.call_args_list[1].args[1], "b" * 64)

    def test_go_download_rejects_archive_bytes_that_do_not_match_published_digest(self):
        payload = b"not the official archive"
        with tempfile.TemporaryDirectory() as directory, patch(
            "urllib.request.urlopen", return_value=io.BytesIO(payload)
        ):
            with self.assertRaisesRegex(ReleaseError, "SHA256 mismatch"):
                stream_verified_archive(
                    "https://go.dev/dl/go1.27.4.src.tar.gz",
                    hashlib.sha256(b"different official archive").hexdigest(),
                    Path(directory) / "source.tar.gz",
                )

    def test_openjdk_versions_order_numerically_and_only_ga_tags_are_selected(self):
        self.assertGreater(version_tuple("17.0.21.10"), version_tuple("17.0.21.2"))
        release = parse_openjdk_release([
            {"name": "jdk-17.0.20-ga"},
            {"name": "jdk-17.0.21-ga"},
            {"name": "jdk-17.0.21.1-ga"},
            {"name": "jdk-17.0.22-ea"},
            {"name": "jdk-18.0.1-ga"},
        ], "17.0")
        self.assertEqual("17.0.21.1", release["version"])
        self.assertEqual("jdk-17.0.21.1-ga", release["tag"])
        with self.assertRaisesRegex(ReleaseError, "no stable GA tag"):
            parse_openjdk_release([{"name": "jdk-18.0.1-ga"}], "17.0")

    def test_openjdk_resolution_pins_commit_tree_and_reports_unsigned_tag(self):
        runtime = load_config()["runtimes"]["openjdk"]
        tag = "jdk-17.0.22-ga"
        commit = "a" * 40
        tree = "b" * 40
        responses = [
            json.dumps({"object": {"type": "tag", "sha": "c" * 40}}).encode(),
            json.dumps({"tag": tag, "object": {"sha": commit}, "verification": {"verified": False}}).encode(),
            json.dumps({"sha": commit, "commit": {"tree": {"sha": tree}, "committer": {"date": "2026-12-01T00:00:00Z"}}}).encode(),
        ]
        with tempfile.TemporaryDirectory() as directory, patch(
            "monitor_runtime_releases.read_url", side_effect=responses
        ), patch("monitor_runtime_releases.download_archive", return_value="d" * 64) as download:
            result = resolve_openjdk_release(runtime, {"version": "17.0.22", "tag": tag}, Path(directory))
        self.assertEqual(commit, result["commit"])
        self.assertEqual(tree, result["tree"])
        self.assertEqual("unsigned", result["tagSignature"])
        self.assertIsNone(result["security"])
        self.assertIn(commit, result["sourceUrl"])
        self.assertIn("this digest is an integrity pin, not an upstream signature or published checksum", result["verificationMethod"])
        self.assertIn(commit, download.call_args.args[0])

    def test_openjdk_update_blocks_downgrade_and_same_version_pin_changes(self):
        config = copy.deepcopy(load_config())
        config["runtimes"]["openjdk"]["version"] = "17.0.21.1"
        config["runtimes"]["openjdk"]["source"]["tag"] = "jdk-17.0.21.1-ga"
        release = {
            "version": "17.0.21.1",
            "sourceSha256": config["runtimes"]["openjdk"]["source"]["sha256"],
            "commit": "e" * 40,
            "tree": "f" * 40,
            "tag": "jdk-17.0.21.1-ga",
            "tagSignature": "unsigned",
        }
        with self.assertRaisesRegex(ReleaseError, "commit or tag metadata.*changed"):
            update_config("openjdk", config, release)
        release["version"] = "17.0.20"
        with self.assertRaisesRegex(ReleaseError, "Refusing downgrade"):
            update_config("openjdk", config, release)

    def test_openjdk_update_keeps_identity_and_labels_unsigned_integrity_claim(self):
        config = copy.deepcopy(load_config())
        config["runtimes"]["openjdk"]["version"] = "17.0.21.1"
        config["runtimes"]["openjdk"]["apkVersionCode"] = 17002101
        old = copy.deepcopy(config["runtimes"]["openjdk"])
        release = {
            "version": "17.0.22",
            "sourceSha256": "e" * 64,
            "sourceUrl": "https://github.com/openjdk/jdk17u/archive/" + "a" * 40 + ".tar.gz",
            "commit": "a" * 40,
            "tree": "b" * 40,
            "tag": "jdk-17.0.22-ga",
            "tagSignature": "unsigned",
            "date": "2026-12-01",
            "security": None,
            "releaseUrl": "https://github.com/openjdk/jdk17u/tree/jdk-17.0.22-ga",
            "releaseNotesUrl": "https://www.oracle.com/java/technologies/javase/17all-relnotes.html",
            "releaseNotes": "Review release notes.",
            "verificationMethod": "unsigned tag; commit-pinned archive digest",
            "verifiedAt": "2026-12-07T00:00:00+00:00",
        }
        status, updated = update_config("openjdk", config, release)
        self.assertEqual("update", status)
        self.assertEqual(old["packageName"], updated["packageName"])
        self.assertEqual("unvalidated", updated["releasePolicy"]["validationStatus"])
        self.assertEqual("a" * 40, updated["source"]["commit"])
        self.assertEqual(17002102, updated["apkVersionCode"])
        body = render_pr_body("openjdk", old, updated, release)
        self.assertIn("(unsigned)", body)
        self.assertIn("Unknown; review upstream release notes", body)
        self.assertIn("not an upstream-published checksum or signature", body)

    def test_python_index_selects_highest_stable_release_in_supported_series(self):
        html = """
        <a href="/downloads/release/python-3149/">Python 3.14.9 - Oct. 10, 2026</a>
        <a href="/downloads/release/python-31410/">Python 3.14.10 - Oct. 25, 2026</a>
        <a href="/downloads/release/python-3150/">Python 3.15.0 - Nov. 1, 2026</a>
        <a href="/downloads/release/python-31411rc1/">Python 3.14.11rc1 - Nov. 2, 2026</a>
        """
        release = parse_python_release_index(
            html, "3.14", "https://www.python.org/downloads/source/"
        )
        self.assertEqual(release["version"], "3.14.10")
        self.assertEqual(release["releaseUrl"], "https://www.python.org/downloads/release/python-31410/")
        self.assertEqual(release["date"], "Oct. 25, 2026")

    def test_python_release_page_binds_archive_sigstore_and_hash_to_same_row(self):
        version = "3.14.10"
        digest = "d" * 64
        html = f"""
        <p><strong>Release date:</strong> Oct. 25, 2026</p>
        <p>Python {version} is an expedited security release.</p>
        <table><tr>
          <td><a href="https://www.python.org/ftp/python/{version}/Python-{version}.tar.xz">XZ compressed source tarball</a></td>
          <td>Source release</td><td>23.1 MB</td>
          <td><a href="https://www.python.org/ftp/python/{version}/Python-{version}.tar.xz.sigstore">.sigstore</a></td>
          <td><code>{digest[:32]}<wbr>{digest[32:]}</code></td>
        </tr></table>
        """
        release = parse_python_release_page(html, {
            "version": version,
            "releaseUrl": f"https://www.python.org/downloads/release/python-31410/",
            "date": "Oct. 25, 2026",
        })
        self.assertEqual(release["sourceSha256"], digest)
        self.assertEqual(release["sourceUrl"], f"https://www.python.org/ftp/python/{version}/Python-{version}.tar.xz")
        self.assertEqual(release["sourceSigstoreUrl"], release["sourceUrl"] + ".sigstore")
        self.assertEqual(release["date"], "Oct. 25, 2026")
        self.assertTrue(release["security"])

    def test_python_release_page_rejects_ambiguous_archive_rows(self):
        version = "3.14.10"
        row = f'<tr><td><a href="https://www.python.org/ftp/python/{version}/Python-{version}.tar.xz">XZ compressed source tarball</a></td><td><a href="https://www.python.org/ftp/python/{version}/Python-{version}.tar.xz.sigstore">.sigstore</a></td><td>{"e" * 64}</td></tr>'
        with self.assertRaisesRegex(ReleaseError, "unambiguous"):
            parse_python_release_page(row + row, {"version": version, "releaseUrl": "https://www.python.org/downloads/release/python-31410/"})

    def test_php_release_api_selects_source_digest_and_security_status(self):
        release = parse_php_release({
            "version": "8.4.28",
            "date": "19 Nov 2026",
            "tags": ["security"],
            "source": [
                {"filename": "php-8.4.28.tar.gz", "sha256": "a" * 64},
                {"filename": "php-8.4.28.tar.xz", "sha256": "b" * 64},
            ],
        }, "8.4")
        self.assertEqual(release["sourceSha256"], "b" * 64)
        self.assertTrue(release["security"])
        self.assertEqual(release["version"], "8.4.28")

    def test_php_release_outside_supported_branch_is_rejected(self):
        with self.assertRaisesRegex(ReleaseError, "outside supported series"):
            parse_php_release({"version": "8.5.1", "source": []}, "8.4")

    def test_node_policy_selects_latest_stable_lts_only_inside_supported_major(self):
        release = parse_node_release([
            {"version": "v24.22.3", "date": "2026-11-11", "lts": "Krypton", "security": True},
            {"version": "v24.23.0", "date": "2026-11-30", "lts": "Krypton", "security": False},
            {"version": "v25.0.0", "date": "2026-11-01", "lts": False},
            {"version": "v26.14.0", "date": "2026-11-30", "lts": "Lithium"},
            {"version": "v24.24.0-rc.1", "date": "2026-12-01", "lts": "Krypton"},
        ], "24")
        self.assertEqual(release["version"], "24.23.0")
        self.assertEqual(release["ltsName"], "Krypton")

    def test_update_increments_apk_code_and_preserves_module_identity(self):
        config = copy.deepcopy(load_config())
        config["runtimes"]["php"]["version"] = "8.4.27"
        config["runtimes"]["php"]["apkVersionCode"] = 2
        before = config["runtimes"]["php"]["packageName"]
        status, updated = update_config("php", config, {
            "version": "8.4.28",
            "sourceSha256": "b" * 64,
            "date": "19 Nov 2026",
            "security": True,
            "releaseUrl": "https://www.php.net/releases/8_4_28.php",
            "verificationMethod": "official release metadata",
            "verifiedAt": "2026-12-06T00:00:00+00:00",
        })
        self.assertEqual(status, "update")
        self.assertEqual(updated["apkVersionCode"], 3)
        self.assertEqual(updated["packageName"], before)
        self.assertEqual(updated["source"]["sha256"], "b" * 64)

    def test_downgrade_and_major_upgrade_are_refused(self):
        config = copy.deepcopy(load_config())
        config["runtimes"]["php"]["version"] = "8.4.27"
        with self.assertRaisesRegex(ReleaseError, "Refusing downgrade"):
            update_config("php", config, {"version": "8.4.26", "sourceSha256": "a" * 64})
        with self.assertRaisesRegex(ReleaseError, "unsupported major upgrade"):
            update_config("php", config, {"version": "9.0.0", "sourceSha256": "a" * 64})

    def test_same_version_digest_change_is_refused(self):
        config = copy.deepcopy(load_config())
        with self.assertRaisesRegex(ReleaseError, "changed"):
            update_config("php", config, {
                "version": config["runtimes"]["php"]["version"],
                "sourceSha256": "0" * 64,
            })

    def test_node_monitoring_is_enabled_after_complete_candidate_build(self):
        node = load_config()["runtimes"]["node"]
        self.assertTrue(node["releasePolicy"]["scheduled"])
        self.assertIn(node["releasePolicy"]["validationStatus"], ("validated", "unvalidated"))

    def test_python_is_scheduled_after_candidate_build_and_device_validation(self):
        python = load_config()["runtimes"]["python"]
        self.assertTrue(python["releasePolicy"]["scheduled"])
        self.assertIn(python["releasePolicy"]["validationStatus"], ("validated", "unvalidated"))

    def test_node_can_follow_minor_release_lines_inside_lts_major(self):
        config = copy.deepcopy(load_config())
        config["runtimes"]["node"]["version"] = "24.22.3"
        config["runtimes"]["node"]["apkVersionCode"] = 1
        status, updated = update_config("node", config, {
            "version": "24.23.0",
            "sourceSha256": "c" * 64,
            "date": "30 Nov 2026",
            "security": False,
            "releaseUrl": "https://github.com/nodejs/node/releases/tag/v24.23.0",
            "verificationMethod": "signed Node checksums",
            "verifiedAt": "2026-12-06T00:00:00+00:00",
        })
        self.assertEqual(status, "update")
        self.assertEqual(updated["apkVersionCode"], 2)
        self.assertEqual(updated["releasePolicy"]["validationStatus"], "unvalidated")
        self.assertTrue(updated["releasePolicy"]["scheduled"])

    def test_sqlite_release_parser_uses_official_csv_sha3_and_notes(self):
        download = (
            "<!-- Download product data for scripts to read\n"
            "PRODUCT,VERSION,RELATIVE-URL,SIZE-IN-BYTES,SHA3-HASH\n"
            + "PRODUCT,3.54.2,2026/sqlite-autoconf-3540200.tar.gz,3330000," + "c" * 64 + "\n-->\n"
        )
        changes = "<h3>2026-12-01 (3.54.2)</h3><p>Fix a heap-buffer overflow.</p><h3>2026-10-16 (3.54.1)</h3>"
        release = parse_sqlite_release(
            download,
            changes,
            "3.54",
            "https://www.sqlite.org/changes.html",
        )
        self.assertEqual(release["version"], "3.54.2")
        self.assertEqual(release["archiveVersion"], "3540200")
        self.assertEqual(release["sourceSha3_256"], "c" * 64)
        self.assertEqual(release["sourceUrl"], "https://www.sqlite.org/2026/sqlite-autoconf-3540200.tar.gz")
        self.assertTrue(release["security"])

    def test_sqlite_update_preserves_source_identity_and_sha3_algorithm(self):
        config = copy.deepcopy(load_config())
        config["runtimes"]["sqlite"]["version"] = "3.54.1"
        config["runtimes"]["sqlite"]["apkVersionCode"] = 1
        before = config["runtimes"]["sqlite"]["packageName"]
        status, updated = update_config("sqlite", config, {
            "version": "3.54.2",
            "sourceSha3_256": "c" * 64,
            "archiveVersion": "3540200",
            "sourceUrl": "https://www.sqlite.org/2026/sqlite-autoconf-3540200.tar.gz",
            "date": "2026-12-01",
            "security": True,
            "releaseUrl": "https://www.sqlite.org/changes.html",
            "verificationMethod": "official SHA3",
        })
        self.assertEqual(status, "update")
        self.assertEqual(updated["packageName"], before)
        self.assertEqual(updated["apkVersionCode"], 2)
        self.assertEqual(updated["source"]["sha3_256"], "c" * 64)
        self.assertEqual(updated["source"]["archiveVersion"], "3540200")
        self.assertEqual(updated["source"]["url"], "https://www.sqlite.org/2026/sqlite-autoconf-3540200.tar.gz")

    def test_sqlite_major_series_upgrade_remains_blocked(self):
        with self.assertRaisesRegex(ReleaseError, "outside supported series"):
            parse_sqlite_release(
                "<!-- PRODUCT,VERSION,RELATIVE-URL,SIZE-IN-BYTES,SHA3-HASH\n"
                + "PRODUCT,4.0.0,2026/sqlite-autoconf-4000000.tar.gz,3330000," + "d" * 64 + "\n-->",
                "<h3>2026-12-01 (4.0.0)</h3>",
                "3.54",
                "https://www.sqlite.org/changes.html",
            )

    def test_sqlite_downgrade_and_same_version_sha3_mutation_are_refused(self):
        config = copy.deepcopy(load_config())
        config["runtimes"]["sqlite"]["version"] = "3.54.1"
        with self.assertRaisesRegex(ReleaseError, "Refusing downgrade"):
            update_config("sqlite", config, {
                "version": "3.54.0",
                "sourceSha3_256": "c" * 64,
                "archiveVersion": "3540000",
                "sourceUrl": "https://www.sqlite.org/2026/sqlite-autoconf-3540000.tar.gz",
            })
        with self.assertRaisesRegex(ReleaseError, "changed"):
            update_config("sqlite", config, {
                "version": config["runtimes"]["sqlite"]["version"],
                "sourceSha3_256": "0" * 64,
                "archiveVersion": config["runtimes"]["sqlite"]["source"]["archiveVersion"],
                "sourceUrl": config["runtimes"]["sqlite"]["source"]["url"],
            })

    def test_sqlite_pr_body_and_github_workflows_enforce_candidate_only_automation(self):
        config = copy.deepcopy(load_config())
        config["runtimes"]["sqlite"]["version"] = "3.54.1"
        config["runtimes"]["sqlite"]["apkVersionCode"] = 1
        old = copy.deepcopy(config["runtimes"]["sqlite"])
        release = {
            "version": "3.54.2",
            "sourceSha3_256": "c" * 64,
            "archiveVersion": "3540200",
            "sourceUrl": "https://www.sqlite.org/2026/sqlite-autoconf-3540200.tar.gz",
            "date": "2026-12-01",
            "security": True,
            "releaseUrl": "https://www.sqlite.org/changes.html",
            "verificationMethod": "SQLite official download-page CSV SHA3-256; downloaded autoconf archive SHA3-256 matches",
            "releaseNotes": "Fix a heap-buffer overflow.",
            "verifiedAt": "2026-12-08T00:00:00+00:00",
        }
        status, updated = update_config("sqlite", config, release)
        self.assertEqual("update", status)
        body = render_pr_body("sqlite", old, updated, release)
        self.assertIn("SHA3-256", body)
        self.assertIn("`" + "c" * 64 + "`", body)
        self.assertIn("top.linkora.runtime.sqlite", body)
        self.assertIn("will not be merged automatically", body)

        monitor_wf = (ROOT / ".github/workflows/runtime-release-monitor.yml").read_text(encoding="utf-8")
        candidate_wf = (ROOT / ".github/workflows/runtime-candidate.yml").read_text(encoding="utf-8")
        self.assertIn("--event scheduled-monitor", monitor_wf)
        self.assertIn("gh pr list --state open --head \"$GITHUB_REPOSITORY_OWNER:$branch\"", monitor_wf)
        self.assertIn("automation/runtime-release-$RUNTIME", monitor_wf)
        self.assertIn("gh workflow run runtime-candidate.yml", monitor_wf)
        self.assertIn("actions/cache@v6", monitor_wf)
        self.assertNotIn("gh pr merge", monitor_wf)
        self.assertNotIn("gh release create", monitor_wf)
        self.assertIn("runtime-sqlite/**", candidate_wf)
        self.assertIn("scripts/build-runtime-candidate.sh", candidate_wf)
        self.assertIn("actions/cache@v6", candidate_wf)
        self.assertIn("build-tools;36.0.0", candidate_wf)
        self.assertNotIn("gh pr merge", candidate_wf)
        self.assertNotIn("gh release create", candidate_wf)

    def test_nginx_release_selection_stays_in_supported_stable_series(self):
        index = """
          <a href="/download/nginx-1.30.7.tar.gz">nginx-1.30.7</a>
          <a href="/download/nginx-1.30.8.tar.gz">nginx-1.30.8</a>
          <a href="/download/nginx-1.31.0.tar.gz">nginx-1.31.0 mainline</a>
          <a href="https://example.org/download/nginx-1.30.9.tar.gz">wrong host</a>
        """
        changelog = "<h4>Changes with nginx 1.30.8</h4><p>Security fix for a buffer overflow.</p><h4>Changes with nginx 1.30.7</h4>"
        release = parse_nginx_release(index, changelog, "1.30", "https://nginx.org/en/download.html")
        self.assertEqual(release["version"], "1.30.8")
        self.assertEqual(release["sourceUrl"], "https://nginx.org/download/nginx-1.30.8.tar.gz")
        self.assertEqual(release["sourceSignatureUrl"], release["sourceUrl"] + ".asc")
        self.assertTrue(release["security"])

    def test_nginx_update_preserves_package_and_propagates_rotated_trusted_key(self):
        config = copy.deepcopy(load_config())
        config["runtimes"]["nginx"]["version"] = "1.30.8"
        config["runtimes"]["nginx"]["apkVersionCode"] = 1030008
        package = config["runtimes"]["nginx"]["packageName"]
        status, updated = update_config("nginx", config, {
            "version": "1.30.9",
            "sourceSha256": "e" * 64,
            "sourceUrl": "https://nginx.org/download/nginx-1.30.9.tar.gz",
            "sourceSignatureUrl": "https://nginx.org/download/nginx-1.30.9.tar.gz.asc",
            "signingKeyUrl": "https://nginx.org/keys/arut.key",
            "signingFingerprint": "43387825DDB1BB97EC36BA5D007C8D7C15D87369",
            "date": "unknown",
            "security": True,
            "releaseUrl": "https://nginx.org/en/CHANGES-1.30",
            "verificationMethod": "pinned upstream OpenPGP signature",
        })
        self.assertEqual(status, "update")
        self.assertEqual(updated["packageName"], package)
        self.assertEqual(updated["apkVersionCode"], 1030009)
        self.assertEqual(updated["source"]["signatureUrl"], "https://nginx.org/download/nginx-1.30.9.tar.gz.asc")
        self.assertEqual(updated["releaseVerification"]["signingKeyUrl"], "https://nginx.org/keys/arut.key")
        self.assertEqual(
            updated["releaseVerification"]["signingFingerprint"],
            "43387825DDB1BB97EC36BA5D007C8D7C15D87369",
        )

    def test_postgresql_index_sidecar_and_two_part_patch_policy(self):
        html = """
          <a href="v18.6/">v18.6/</a>
          <a href="v18.7/">v18.7/</a>
          <a href="v18.8beta1/">v18.8beta1/</a>
          <a href="v19.0/">v19.0/</a>
          <a href="https://example.org/v18.9/">wrong host</a>
        """
        release = parse_postgresql_index(html, "18", "https://www.postgresql.org/ftp/source/")
        self.assertEqual(release["version"], "18.7")
        self.assertEqual(release["sourceUrl"], "https://ftp.postgresql.org/pub/source/v18.7/postgresql-18.7.tar.bz2")

        digest = parse_postgresql_sidecar(
            f"{'a' * 64}  postgresql-18.8.tar.bz2\n",
            "postgresql-18.8.tar.bz2",
        )
        self.assertEqual(digest, "a" * 64)
        with self.assertRaisesRegex(ReleaseError, "did not contain exactly one entry"):
            parse_postgresql_sidecar(f"{'a' * 64}  other.tar.bz2\n", "postgresql-18.8.tar.bz2")

        config = copy.deepcopy(load_config())
        config["runtimes"]["postgresql"]["version"] = "18.7"
        config["runtimes"]["postgresql"]["apkVersionCode"] = 1807001
        status, updated = update_config("postgresql", config, {
            "version": "18.8",
            "sourceSha256": "a" * 64,
            "sourceUrl": "https://ftp.postgresql.org/pub/source/v18.8/postgresql-18.8.tar.bz2",
            "date": "2026-12-10",
            "security": True,
            "releaseUrl": "https://www.postgresql.org/docs/18/release-18-8.html",
            "verificationMethod": "PostgreSQL official SHA-256 sidecar",
        })
        self.assertEqual(status, "update")
        self.assertEqual(updated["version"], "18.8")
        self.assertEqual(updated["apkVersionCode"], 1807002)

        major_cfg = copy.deepcopy(load_config())
        major_cfg["runtimes"]["postgresql"]["version"] = "18.7"
        with self.assertRaisesRegex(ReleaseError, "major upgrade"):
            update_config("postgresql", major_cfg, {
                "version": "19.0",
                "sourceSha256": "b" * 64,
                "sourceUrl": "https://ftp.postgresql.org/pub/source/v19.0/postgresql-19.0.tar.bz2",
                "releaseUrl": "https://www.postgresql.org/docs/19/release-19-0.html",
                "verificationMethod": "PostgreSQL official SHA-256 sidecar",
            })

    def test_valkey_releases_parsing_and_commit_tree_update(self):
        releases = [
            {"tag_name": "9.2.2", "draft": False, "prerelease": False, "published_at": "2026-12-09T10:00:00Z", "html_url": "https://github.com/valkey-io/valkey/releases/tag/9.2.2", "body": "Security fixes: CVE-2026-12345"},
            {"tag_name": "9.2.3-rc1", "draft": False, "prerelease": True, "body": "rc"},
            {"tag_name": "9.3.0", "draft": False, "prerelease": False, "body": "next minor"},
        ]
        parsed = parse_valkey_releases(releases, "9.2")
        self.assertEqual(parsed["version"], "9.2.2")
        self.assertTrue(parsed["security"])

        config = copy.deepcopy(load_config())
        config["runtimes"]["valkey"]["version"] = "9.2.1"
        config["runtimes"]["valkey"]["apkVersionCode"] = 90201
        old = copy.deepcopy(config["runtimes"]["valkey"])
        status, updated = update_config("valkey", config, {
            **parsed,
            "commit": "c" * 40,
            "tree": "d" * 40,
            "sourceUrl": "https://github.com/valkey-io/valkey.git",
            "sourceSha256": "e" * 64,
            "verificationMethod": "Valkey signed commit verified",
        })
        self.assertEqual(status, "update")
        self.assertEqual(updated["version"], "9.2.2")
        self.assertEqual(updated["apkVersionCode"], 90202)
        self.assertEqual(updated["apkVersionName"], "9.2.2-90202")
        self.assertEqual(updated["source"]["url"], "https://github.com/valkey-io/valkey.git")
        self.assertEqual(updated["source"]["commit"], "c" * 40)
        self.assertEqual(updated["source"]["tree"], "d" * 40)
        body = render_pr_body("valkey", old, updated, {
            **parsed,
            "commit": "c" * 40,
            "tree": "d" * 40,
            "sourceUrl": "https://github.com/valkey-io/valkey.git",
            "sourceSha256": "e" * 64,
            "verificationMethod": "Valkey signed commit verified",
        })
        self.assertIn("`9.2.1` -> `9.2.2`", body)
        self.assertIn("c" * 40, body)

    def test_bun_releases_parsing_and_update(self):
        releases = [
            {
                "tag_name": "bun-v1.4.6",
                "draft": False,
                "prerelease": False,
                "published_at": "2026-12-10T00:00:00Z",
                "html_url": "https://github.com/oven-sh/bun/releases/tag/bun-v1.4.6",
                "body": "Bug fixes",
                "assets": [
                    {"name": "bun-linux-aarch64-android.zip"},
                    {"name": "SHASUMS256.txt.asc"},
                ],
            },
            {
                "tag_name": "bun-v1.4.7",
                "draft": False,
                "prerelease": False,
                "assets": [{"name": "SHASUMS256.txt.asc"}],
            },
        ]
        parsed = parse_bun_releases(releases, "1.4", "bun-linux-aarch64-android.zip", "SHASUMS256.txt.asc")
        self.assertEqual(parsed["version"], "1.4.6")
        self.assertEqual(parsed["tag"], "bun-v1.4.6")

        config = copy.deepcopy(load_config())
        config["runtimes"]["bun"]["version"] = "1.4.5"
        config["runtimes"]["bun"]["apkVersionCode"] = 10405
        status, updated = update_config("bun", config, {
            **parsed,
            "commit": "a" * 40,
            "tree": "b" * 40,
            "sourceUrl": "https://github.com/oven-sh/bun/releases/download/bun-v1.4.6/bun-linux-aarch64-android.zip",
            "sourceSha256": "f" * 64,
            "verificationMethod": "Bun signed SHASUMS256 verified",
        })
        self.assertEqual(status, "update")
        self.assertEqual(updated["version"], "1.4.6")
        self.assertEqual(updated["apkVersionCode"], 10406)
        self.assertEqual(updated["apkVersionName"], "1.4.6-10406")
        self.assertEqual(updated["source"]["commit"], "a" * 40)
        self.assertEqual(updated["source"]["tree"], "b" * 40)

    def test_all_released_runtimes_are_scheduled_and_wired_in_workflows(self):
        config = load_config()
        monitor_wf = (ROOT / ".github/workflows/runtime-release-monitor.yml").read_text(encoding="utf-8")
        candidate_wf = (ROOT / ".github/workflows/runtime-candidate.yml").read_text(encoding="utf-8")
        for runtime_id in ("bun", "nginx", "node", "openjdk", "php", "postgresql", "python", "sqlite", "valkey"):
            policy = config["runtimes"][runtime_id]["releasePolicy"]
            self.assertTrue(policy["scheduled"], runtime_id)
            self.assertIn(policy["validationStatus"], ("validated", "unvalidated"), runtime_id)
            self.assertIn(f"          - {runtime_id}", monitor_wf)
            self.assertIn(f"          - {runtime_id}", candidate_wf)
        self.assertFalse(config["runtimes"]["go"]["releasePolicy"]["scheduled"])
        self.assertEqual("unvalidated", config["runtimes"]["go"]["releasePolicy"]["validationStatus"])


if __name__ == "__main__":
    unittest.main()
