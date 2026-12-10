#!/usr/bin/env python3
"""Find, authenticate, and stage an in-policy runtime source update."""

from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from datetime import datetime, timezone
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urljoin, urlparse

from runtime_build_config import ROOT, load_config


VERSION_RE = re.compile(r"^(\d+\.\d+(?:\.\d+){0,2})$")
OPENJDK_TAG_RE = re.compile(r"^jdk-(17\.0\.\d+(?:\.\d+)?)-ga$")
SHA_LINE_RE = re.compile(r"^([a-fA-F0-9]{64})\s+\*?(.+?)\s*$")
MAX_METADATA_BYTES = 8 * 1024 * 1024
MAX_ARCHIVE_BYTES = 350 * 1024 * 1024
USER_AGENT = "Linkora-Runtime-Release-Monitor/1.0"


class ReleaseError(RuntimeError):
    pass


def read_url(url: str, limit: int = MAX_METADATA_BYTES) -> bytes:
    parsed = urlparse(url)
    if parsed.scheme != "https" or not parsed.hostname:
        raise ReleaseError(f"Refusing non-HTTPS upstream URL: {url}")
    headers = {"User-Agent": USER_AGENT}
    if parsed.hostname == "api.github.com":
        headers["Accept"] = "application/vnd.github+json"
        token = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")
        if token:
            headers["Authorization"] = f"Bearer {token}"
    request = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=45) as response:
            if response.status != 200:
                raise ReleaseError(f"Upstream returned HTTP {response.status}: {url}")
            content_length = response.headers.get("Content-Length")
            if content_length and int(content_length) > limit:
                raise ReleaseError(f"Upstream response exceeds {limit} bytes: {url}")
            content = response.read(limit + 1)
    except (urllib.error.URLError, TimeoutError, OSError) as error:
        raise ReleaseError(f"Could not retrieve upstream metadata from {url}: {error}") from error
    if len(content) > limit:
        raise ReleaseError(f"Upstream response exceeds {limit} bytes: {url}")
    return content


def version_tuple(value: str) -> tuple[int, int, int, int]:
    match = VERSION_RE.fullmatch(value)
    if not match:
        raise ReleaseError(f"Non-stable version is not eligible for automation: {value}")
    parts = tuple(int(part) for part in match.group(1).split("."))
    return (*parts, *(0 for _ in range(4 - len(parts))))


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while chunk := stream.read(1024 * 1024):
            digest.update(chunk)
    return digest.hexdigest()


def file_digest(path: Path, algorithm: str) -> str:
    digest = hashlib.new(algorithm)
    with path.open("rb") as stream:
        while chunk := stream.read(1024 * 1024):
            digest.update(chunk)
    return digest.hexdigest()


def in_supported_series(version: str, series: str) -> bool:
    try:
        version_parts = version_tuple(version)
    except ReleaseError:
        return False
    try:
        series_parts = tuple(int(part) for part in series.split("."))
    except ValueError:
        return False
    return version_parts[: len(series_parts)] == series_parts


def parse_php_release(data: dict, series: str) -> dict:
    url_series = data.get("version", "")
    if not in_supported_series(url_series, series):
        raise ReleaseError(
            f"PHP official release API returned {url_series!r}, outside supported series {series}."
        )
    source_name = f"php-{url_series}.tar.xz"
    source = next((item for item in data.get("source", []) if item.get("filename") == source_name), None)
    if not source or not re.fullmatch(r"[a-fA-F0-9]{64}", source.get("sha256", "")):
        raise ReleaseError(f"PHP API did not provide a SHA-256 for {source_name}.")
    return {
        "version": url_series,
        "date": data.get("date", "unknown"),
        "security": "security" in data.get("tags", []),
        "releaseUrl": f"https://www.php.net/releases/{url_series.replace('.', '_')}.php",
        "sourceSha256": source["sha256"].lower(),
        "verificationMethod": "PHP official release JSON over HTTPS; downloaded archive SHA-256 matches the published value",
    }


def parse_node_release(index: list, series: str) -> dict:
    candidates = []
    for item in index:
        version = item.get("version", "").removeprefix("v")
        if not in_supported_series(version, series):
            continue
        if item.get("lts") is False or item.get("lts") is None:
            continue
        candidates.append((version_tuple(version), version, item))
    if not candidates:
        raise ReleaseError(f"Node official index has no stable LTS release in supported series {series}.")
    _, version, item = max(candidates, key=lambda candidate: candidate[0])
    return {
        "version": version,
        "date": item.get("date", "unknown"),
        "security": bool(item.get("security", False)),
        "releaseUrl": f"https://github.com/nodejs/node/releases/tag/v{version}",
        "ltsName": item.get("lts"),
    }


class _GoReleaseHistory(HTMLParser):
    """Collect Go release-history headings and paragraphs without flattening section boundaries."""

    BLOCK_TAGS = {"h2", "h3", "h4", "p", "li"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.blocks: list[str] = []
        self._tag: str | None = None
        self._parts: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag in self.BLOCK_TAGS and self._tag is None:
            self._tag = tag
            self._parts = []

    def handle_endtag(self, tag: str) -> None:
        if tag == self._tag:
            value = re.sub(r"\s+", " ", " ".join(self._parts)).strip()
            if value:
                self.blocks.append(value)
            self._tag = None
            self._parts = []

    def handle_data(self, data: str) -> None:
        if self._tag and data.strip():
            self._parts.append(data.strip())


def parse_go_release(
    index: list,
    series: str,
    release_history_html: str,
    release_history_url: str,
    source_url_template: str,
    toolchain_url_template: str,
) -> dict:
    """Select the newest stable Go release and bind both official archive digests to it."""
    candidates = []
    for item in index:
        upstream_version = item.get("version", "")
        if item.get("stable") is not True or not upstream_version.startswith("go"):
            continue
        version = upstream_version[2:]
        if not in_supported_series(version, series):
            continue
        candidates.append((version_tuple(version), version, item))
    if not candidates:
        raise ReleaseError(f"Go official downloads index has no stable release in supported series {series}.")

    _, version, item = max(candidates, key=lambda candidate: candidate[0])
    files = item.get("files")
    if not isinstance(files, list):
        raise ReleaseError(f"Go official downloads index has no archive list for {version}.")

    expected_files = {
        f"go{version}.src.tar.gz": "source",
        f"go{version}.linux-amd64.tar.gz": "toolchain",
    }
    archive_digests = {}
    for filename, archive_kind in expected_files.items():
        matches = [entry for entry in files if entry.get("filename") == filename]
        if len(matches) != 1:
            raise ReleaseError(f"Go official downloads index must contain exactly one {filename} entry.")
        entry = matches[0]
        if entry.get("version") != f"go{version}":
            raise ReleaseError(f"Go official downloads index has a mismatched version for {filename}.")
        if archive_kind == "source" and entry.get("kind") != "source":
            raise ReleaseError(f"Go official downloads index did not classify {filename} as source.")
        if archive_kind == "toolchain" and (entry.get("kind") != "archive" or entry.get("os") != "linux" or entry.get("arch") != "amd64"):
            raise ReleaseError(f"Go official downloads index did not identify {filename} as the Linux/amd64 toolchain.")
        digest_value = entry.get("sha256")
        digest = digest_value.lower() if isinstance(digest_value, str) else ""
        if not re.fullmatch(r"[a-f0-9]{64}", digest):
            raise ReleaseError(f"Go official downloads index did not provide a valid SHA-256 for {filename}.")
        archive_digests[archive_kind] = digest

    source_url = source_url_template.replace("{version}", version)
    toolchain_url = toolchain_url_template.replace("{version}", version)
    for url, expected_name, label in (
        (source_url, f"go{version}.src.tar.gz", "source"),
        (toolchain_url, f"go{version}.linux-amd64.tar.gz", "host toolchain"),
    ):
        parsed = urlparse(url)
        if parsed.scheme != "https" or parsed.hostname != "go.dev" or Path(parsed.path).name != expected_name:
            raise ReleaseError(f"Configured Go {label} URL is not the expected official archive: {url}")

    history = _GoReleaseHistory()
    history.feed(release_history_html)
    release_pattern = re.compile(
        rf"^go{re.escape(version)}\s*\(released\s+(\d{{4}}-\d{{2}}-\d{{2}})\)(.*)$",
        re.IGNORECASE,
    )
    matching_notes = []
    for index, block in enumerate(history.blocks):
        match = release_pattern.fullmatch(block)
        if match:
            notes = match.group(2).strip()
            if not notes:
                following = []
                for next_block in history.blocks[index + 1:]:
                    if re.match(r"^go\d+\.\d+\.\d+\s*\(released\s+\d{4}-\d{2}-\d{2}\)", next_block, re.I):
                        break
                    if next_block.strip().lower() != "minor revisions":
                        following.append(next_block)
                notes = " ".join(following).strip()
            matching_notes.append((match.group(1), notes))
    if len(matching_notes) != 1:
        raise ReleaseError(f"Go release history has no unambiguous release entry for {version}.")
    release_date, release_notes = matching_notes[0]
    return {
        "version": version,
        "date": release_date,
        "security": bool(re.search(r"security|CVE|vulnerab", release_notes, re.IGNORECASE)),
        "releaseUrl": release_history_url,
        "releaseNotesUrl": release_history_url,
        "releaseNotes": release_notes[:2000],
        "sourceUrl": source_url,
        "sourceSha256": archive_digests["source"],
        "buildToolchainUrl": toolchain_url,
        "buildToolchainSha256": archive_digests["toolchain"],
        "verificationMethod": "Go official downloads JSON over HTTPS; source and Linux/amd64 toolchain archive SHA-256 values match downloaded bytes",
    }


def parse_openjdk_release(tags: list[dict], series: str) -> dict:
    candidates = []
    for item in tags:
        tag = item.get("name", "")
        match = OPENJDK_TAG_RE.fullmatch(tag)
        if not match:
            continue
        version = match.group(1)
        if in_supported_series(version, series):
            candidates.append((version_tuple(version), version, tag, item.get("commit", {}).get("sha", "")))
    if not candidates:
        raise ReleaseError(f"OpenJDK jdk17u has no stable GA tag in supported series {series}.")
    _, version, tag, listed_sha = max(candidates)
    return {"version": version, "tag": tag, "listedTagObjectSha": listed_sha}


def resolve_openjdk_release(runtime: dict, release: dict, cache_root: Path) -> dict:
    verification = runtime["releaseVerification"]
    tag_url = verification["tagApiUrl"].replace("{tag}", release["tag"])
    ref = json.loads(read_url(tag_url))
    git_object = ref.get("object", {})
    object_sha = git_object.get("sha", "")
    if not re.fullmatch(r"[0-9a-f]{40}", object_sha):
        raise ReleaseError("OpenJDK release tag did not resolve to a valid Git object.")
    if git_object.get("type") == "tag":
        tag_url = verification["tagObjectApiUrl"].replace("{object}", object_sha)
        tag_object = json.loads(read_url(tag_url))
        if tag_object.get("tag") != release["tag"]:
            raise ReleaseError("OpenJDK annotated tag object name does not match the selected GA tag.")
        commit = tag_object.get("object", {}).get("sha", "")
        signature = tag_object.get("verification") or {}
    elif git_object.get("type") == "commit":
        commit = object_sha
        signature = ref.get("verification") or {}
    else:
        raise ReleaseError("OpenJDK GA tag resolved to an unsupported Git object type.")
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ReleaseError("OpenJDK GA tag did not resolve to a valid commit.")

    commit_url = verification["commitApiUrl"].replace("{commit}", commit)
    commit_data = json.loads(read_url(commit_url))
    tree = commit_data.get("commit", {}).get("tree", {}).get("sha", "")
    commit_date = commit_data.get("commit", {}).get("committer", {}).get("date", "")
    if not re.fullmatch(r"[0-9a-f]{40}", tree):
        raise ReleaseError("OpenJDK commit metadata did not include a valid tree object.")
    if not commit_data.get("sha", "").startswith(commit):
        raise ReleaseError("OpenJDK commit API returned a different commit than the tag resolved.")

    repository = verification["repositoryUrl"].removesuffix(".git")
    source_url = f"{repository}/archive/{commit}.tar.gz"
    cache_dir = cache_root / f"openjdk-{release['version']}-{commit[:12]}"
    archive_path = cache_dir / "downloads" / f"jdk17u-{commit}.tar.gz"
    source_digest = download_archive(source_url, archive_path, allowed_hosts=("github.com",))
    return {
        **release,
        "sourceUrl": source_url,
        "sourceSha256": source_digest,
        "commit": commit,
        "tree": tree,
        "date": commit_date[:10] if commit_date else "unknown",
        "security": None,
        "releaseUrl": f"{repository}/tree/{release['tag']}",
        "releaseNotesUrl": verification["releaseNotesUrl"],
        "releaseNotes": (
            "The unsigned OpenJDK tag does not classify security fixes. Review Oracle's release notes "
            "and the upstream commit history before approving this candidate."
        ),
        "tagSignature": "unsigned",
        "verificationMethod": (
            "Official openjdk/jdk17u GA tag resolved through the GitHub HTTPS API to commit "
            f"{commit} and tree {tree}; SHA-256 {source_digest} was computed for the archive "
            "downloaded by commit. The upstream tag is unsigned; this digest is an integrity pin, "
            "not an upstream signature or published checksum."
        ),
    }


class _HtmlText(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.parts: list[str] = []

    def handle_data(self, data: str) -> None:
        if data.strip():
            self.parts.append(data.strip())


class _PythonReleaseHtml(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.links: list[dict] = []
        self.rows: list[list[dict]] = []
        self.parts: list[str] = []
        self._row: list[dict] | None = None
        self._cell: dict | None = None
        self._link: dict | None = None

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        values = dict(attrs)
        if tag == "tr":
            self._row = []
        elif tag in {"td", "th"} and self._row is not None:
            self._cell = {"text": "", "links": []}
            self._row.append(self._cell)
        elif tag == "a" and values.get("href"):
            self._link = {"href": values["href"], "text": ""}
            self.links.append(self._link)
            if self._cell is not None:
                self._cell["links"].append(self._link)

    def handle_endtag(self, tag: str) -> None:
        if tag == "a":
            self._link = None
        elif tag in {"td", "th"}:
            self._cell = None
        elif tag == "tr":
            if self._row is not None:
                self.rows.append(self._row)
            self._row = None

    def handle_data(self, data: str) -> None:
        if data.strip():
            self.parts.append(data.strip())
        if self._cell is not None:
            self._cell["text"] += data
        if self._link is not None:
            self._link["text"] += data


def parse_python_release_index(index_html: str, series: str, index_url: str) -> dict:
    parser = _PythonReleaseHtml()
    parser.feed(index_html)
    candidates = []
    for link in parser.links:
        match = re.search(r"\bPython\s+(\d+\.\d+\.\d+)\b", link["text"])
        if not match:
            continue
        version = match.group(1)
        if not in_supported_series(version, series):
            continue
        release_url = urljoin(index_url, link["href"])
        parsed = urlparse(release_url)
        if parsed.scheme != "https" or parsed.hostname != "www.python.org" or "/downloads/release/" not in parsed.path:
            continue
        date = link["text"].partition("-")[2].strip() or "unknown"
        candidates.append((version_tuple(version), version, release_url, date))
    if not candidates:
        raise ReleaseError(f"Python.org source index has no stable release in supported series {series}.")
    _, version, release_url, date = max(candidates, key=lambda candidate: candidate[0])
    return {"version": version, "releaseUrl": release_url, "date": date}


def parse_python_release_page(release_html: str, release: dict) -> dict:
    parser = _PythonReleaseHtml()
    parser.feed(release_html)
    expected_prefix = f"/ftp/python/{release['version']}/"
    candidates = []
    for row in parser.rows:
        row_text = " ".join(cell["text"] for cell in row)
        row_links = [link for cell in row for link in cell["links"]]
        source_links = [
            link for link in row_links
            if urlparse(urljoin("https://www.python.org", link["href"])).path.endswith(".tar.xz")
            and link["text"].strip().lower().find("xz") >= 0
        ]
        if not source_links:
            continue
        source_url = urljoin("https://www.python.org", source_links[0]["href"])
        source_path = urlparse(source_url).path
        if not source_path.startswith(expected_prefix) or Path(source_path).name != f"Python-{release['version']}.tar.xz":
            continue
        sigstore_links = [
            urljoin("https://www.python.org", link["href"])
            for link in row_links
            if urlparse(urljoin("https://www.python.org", link["href"])).path == source_path + ".sigstore"
        ]
        hashes = [
            checksum
            for cell in row
            if (checksum := re.sub(r"\s+", "", cell["text"])).lower()
            and re.fullmatch(r"(?i)[a-f0-9]{64}", checksum)
        ]
        if len(hashes) != 1 or len(sigstore_links) != 1:
            raise ReleaseError(f"Python.org release table does not provide one XZ SHA-256 and Sigstore bundle for {release['version']}.")
        candidates.append((source_url, sigstore_links[0], hashes[0].lower()))
    if len(candidates) != 1:
        raise ReleaseError(f"Python.org release page has no unambiguous XZ source row for {release['version']}.")

    page_text = " ".join(parser.parts)
    release_date = next(
        (
            parser.parts[index + 1].strip()
            for index, part in enumerate(parser.parts[:-1])
            if part.strip().lower() == "release date:"
        ),
        release.get("date", "unknown"),
    )
    security = bool(re.search(r"security (?:release|content|fix)|security-related", page_text, re.I))
    return {
        **release,
        "sourceUrl": candidates[0][0],
        "sourceSigstoreUrl": candidates[0][1],
        "sourceSha256": candidates[0][2],
        "date": release_date,
        "security": security,
        "releaseNotes": page_text[:2000],
    }


def parse_sqlite_release(download_html: str, changes_html: str, series: str, changes_url: str) -> dict:
    product_rows: list[list[str]] = []
    for comment in re.findall(r"<!--(.*?)-->", download_html, re.DOTALL):
        rows = list(csv.reader(io.StringIO(comment.strip())))
        for index, row in enumerate(rows):
            if [field.strip() for field in row][:5] == [
                "PRODUCT", "VERSION", "RELATIVE-URL", "SIZE-IN-BYTES", "SHA3-HASH",
            ]:
                product_rows.extend(rows[index + 1:])
                break
        if product_rows:
            break
    if not product_rows:
        raise ReleaseError("SQLite official download page did not contain its documented product CSV.")

    candidates = []
    for row in product_rows:
        if len(row) < 5 or row[0].strip() != "PRODUCT":
            continue
        version = row[1].strip()
        relative_url = row[2].strip()
        archive_match = re.search(r"sqlite-autoconf-(\d+)\.tar\.gz$", relative_url)
        digest = row[4].strip().lower()
        if not archive_match or not VERSION_RE.fullmatch(version):
            continue
        if not re.fullmatch(r"[a-f0-9]{64}", digest):
            raise ReleaseError(f"SQLite official page provided an invalid SHA3-256 for {relative_url}.")
        candidates.append((version_tuple(version), version, archive_match.group(1), relative_url, digest))
    if not candidates:
        raise ReleaseError("SQLite official download page did not list a stable autoconf source archive.")

    matching_series = [candidate for candidate in candidates if in_supported_series(candidate[1], series)]
    if not matching_series:
        latest = max(candidates, key=lambda candidate: candidate[0])[1]
        raise ReleaseError(f"SQLite official page lists {latest}, outside supported series {series}.")
    _, version, archive_version, relative_url, digest = max(matching_series, key=lambda candidate: candidate[0])

    text_parser = _HtmlText()
    text_parser.feed(changes_html)
    release_text = " ".join(text_parser.parts)
    heading = re.search(rf"(20\d{{2}}-\d{{2}}-\d{{2}})\s*\(\s*{re.escape(version)}\s*\)", release_text)
    if not heading:
        raise ReleaseError(f"SQLite changes page has no release entry for {version}.")
    next_heading = re.search(r"20\d{2}-\d{2}-\d{2}\s*\(\s*\d+\.\d+\.\d+\s*\)", release_text[heading.end():])
    section_end = heading.end() + next_heading.start() if next_heading else len(release_text)
    release_notes = release_text[heading.end():section_end].strip()

    return {
        "version": version,
        "date": heading.group(1),
        "security": bool(re.search(r"security|CVE|vulnerab|overflow|use-after-free|out-of-bounds", release_notes, re.I)),
        "releaseUrl": changes_url,
        "sourceSha3_256": digest,
        "archiveVersion": archive_version,
        "sourceUrl": urljoin("https://www.sqlite.org/", relative_url),
        "releaseNotes": release_notes[:2000],
        "verificationMethod": "SQLite official download-page CSV SHA3-256; downloaded autoconf archive SHA3-256 matches",
    }


def parse_nginx_release(download_html: str, changes_html: str, series: str, index_url: str) -> dict:
    parser = _PythonReleaseHtml()
    parser.feed(download_html)
    candidates = []
    for link in parser.links:
        url = urljoin(index_url, link["href"])
        parsed = urlparse(url)
        match = re.fullmatch(r"/download/nginx-(\d+\.\d+\.\d+)\.tar\.gz", parsed.path)
        if parsed.scheme != "https" or parsed.hostname != "nginx.org" or not match:
            continue
        version = match.group(1)
        if in_supported_series(version, series):
            candidates.append((version_tuple(version), version, url))
    if not candidates:
        raise ReleaseError(f"NGINX official download page has no stable source release in supported series {series}.")
    _, version, source_url = max(candidates, key=lambda item: item[0])

    release_url = f"https://nginx.org/en/CHANGES-{series}"
    if not changes_html:
        return {
            "version": version,
            "date": "unknown",
            "security": False,
            "releaseUrl": release_url,
            "sourceUrl": source_url,
            "sourceSignatureUrl": source_url + ".asc",
            "releaseNotes": "",
        }

    text_parser = _HtmlText()
    text_parser.feed(changes_html)
    changes_text = " ".join(text_parser.parts)
    heading = re.search(rf"Changes with nginx\s+{re.escape(version)}\b", changes_text, re.I)
    if not heading:
        raise ReleaseError(f"NGINX official changelog has no release entry for {version}.")
    next_heading = re.search(r"Changes with nginx\s+\d+\.\d+\.\d+\b", changes_text[heading.end():], re.I)
    section_end = heading.end() + next_heading.start() if next_heading else len(changes_text)
    release_notes = changes_text[heading.end():section_end].strip()
    return {
        "version": version,
        "date": "unknown",
        "security": bool(re.search(r"security|CVE|vulnerab|buffer overflow|out-of-bounds", release_notes, re.I)),
        "releaseUrl": release_url,
        "sourceUrl": source_url,
        "sourceSignatureUrl": source_url + ".asc",
        "releaseNotes": release_notes[:2000],
    }


def download_archive(
    url: str,
    destination: Path,
    allowed_hosts: tuple[str, ...] = ("nginx.org",),
) -> str:
    """Download a bounded HTTPS archive and return its SHA-256 for signature binding."""
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.is_file():
        return file_sha256(destination)
    parsed = urlparse(url)
    if parsed.scheme != "https" or parsed.hostname not in allowed_hosts:
        raise ReleaseError(f"Refusing non-official archive URL: {url}")
    temporary = destination.with_name(destination.name + f".part-{os.getpid()}")
    digest = hashlib.sha256()
    total = 0
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=90) as response, temporary.open("wb") as output:
            while chunk := response.read(1024 * 1024):
                total += len(chunk)
                if total > MAX_ARCHIVE_BYTES:
                    raise ReleaseError(f"Archive exceeds {MAX_ARCHIVE_BYTES} bytes: {url}")
                digest.update(chunk)
                output.write(chunk)
    except (urllib.error.URLError, TimeoutError, OSError, ReleaseError) as error:
        temporary.unlink(missing_ok=True)
        raise ReleaseError(f"Could not download upstream archive {url}: {error}") from error
    temporary.replace(destination)
    return digest.hexdigest()


def verify_nginx_signature(runtime: dict, archive: Path, signature: bytes, cache_dir: Path) -> tuple[str, str]:
    verification = runtime["releaseVerification"]
    key_entries = verification.get("trustedSigningKeys") or [
        {
            "url": verification["signingKeyUrl"],
            "fingerprint": verification["signingFingerprint"],
        }
    ]
    cache_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="nginx-release-verify-") as temporary_dir:
        temp = Path(temporary_dir)
        home = temp / "gnupg"
        home.mkdir(mode=0o700)
        signature_path = temp / "nginx-source.tar.gz.asc"
        signature_path.write_bytes(signature)
        environment = os.environ.copy()
        environment["GNUPGHOME"] = str(home)
        trusted_by_fpr: dict[str, str] = {}
        for index, entry in enumerate(key_entries):
            key_url = entry["url"]
            expected = entry["fingerprint"].upper()
            key_bytes = read_url(key_url, limit=4 * 1024 * 1024)
            key_path = temp / f"nginx-release-key-{index}.asc"
            key_path.write_bytes(key_bytes)
            imported = subprocess.run(
                ["gpg", "--batch", "--import", str(key_path)],
                check=False, capture_output=True, text=True, timeout=30, env=environment,
            )
            if imported.returncode:
                raise ReleaseError(f"Could not import NGINX signing key {key_url}: {imported.stderr.strip()[-1000:]}")
            trusted_by_fpr[expected] = key_url
        fingerprints = subprocess.run(
            ["gpg", "--batch", "--with-colons", "--fingerprint", "--list-keys"],
            check=True, capture_output=True, text=True, timeout=30, env=environment,
        )
        key_fingerprints = {
            line.split(":")[9].upper()
            for line in fingerprints.stdout.splitlines()
            if line.startswith("fpr:") and len(line.split(":")) > 9
        }
        missing = [fpr for fpr in trusted_by_fpr if fpr not in key_fingerprints]
        if missing:
            raise ReleaseError(
                f"NGINX signing key fingerprint(s) differ from pinned trusted fingerprints: {', '.join(missing)}"
            )
        result = subprocess.run(
            ["gpg", "--batch", "--status-fd=1", "--verify", str(signature_path), str(archive)],
            check=False, capture_output=True, text=True, timeout=45, env=environment,
        )
        status_text = result.stdout + result.stderr
        matched_fpr = None
        for line in result.stdout.splitlines():
            if not line.startswith("[GNUPG:] VALIDSIG "):
                continue
            fields = line.split()
            signer_fpr = fields[2].upper()
            primary_fpr = fields[11].upper() if len(fields) >= 12 else signer_fpr
            for candidate in (primary_fpr, signer_fpr):
                if candidate in trusted_by_fpr:
                    matched_fpr = candidate
                    break
            if matched_fpr:
                break
        if result.returncode or not matched_fpr:
            raise ReleaseError(f"NGINX source signature verification failed: {status_text.strip()[-1200:]}")
        return matched_fpr, trusted_by_fpr[matched_fpr]


def parse_postgresql_index(index_html: str, series: str, index_url: str) -> dict:
    parser = _PythonReleaseHtml()
    parser.feed(index_html)
    candidates = []
    for link in parser.links:
        href = link["href"]
        url = urljoin(index_url, href)
        parsed = urlparse(url)
        if parsed.scheme != "https" or parsed.hostname not in {"www.postgresql.org", "ftp.postgresql.org"}:
            continue
        match = re.search(r"/v(\d+\.\d+)/?$", parsed.path)
        if not match:
            continue
        version = match.group(1)
        if in_supported_series(version, series):
            candidates.append((version_tuple(version), version))
    if not candidates:
        raise ReleaseError(f"PostgreSQL source index has no stable release in supported series {series}.")
    _, version = max(candidates)
    source_url = f"https://ftp.postgresql.org/pub/source/v{version}/postgresql-{version}.tar.bz2"
    release_slug = version.replace(".", "-")
    return {
        "version": version,
        "date": "unknown",
        "security": None,
        "releaseUrl": f"https://www.postgresql.org/docs/{series}/release-{release_slug}.html",
        "releaseNotesUrl": f"https://www.postgresql.org/docs/release/{version}/",
        "sourceUrl": source_url,
    }


def parse_postgresql_sidecar(sidecar_text: str, archive_name: str) -> str:
    matches = []
    for line in sidecar_text.splitlines():
        match = SHA_LINE_RE.match(line.strip())
        if match and Path(match.group(2)).name == archive_name:
            matches.append(match.group(1).lower())
    if len(matches) != 1:
        raise ReleaseError(f"PostgreSQL official SHA-256 sidecar did not contain exactly one entry for {archive_name}.")
    return matches[0]


def parse_valkey_releases(releases: list[dict], series: str) -> dict:
    candidates = []
    for item in releases:
        if not isinstance(item, dict) or item.get("draft") or item.get("prerelease"):
            continue
        tag = str(item.get("tag_name") or "").strip()
        if not re.fullmatch(r"\d+\.\d+\.\d+", tag):
            continue
        if in_supported_series(tag, series):
            candidates.append((version_tuple(tag), tag, item))
    if not candidates:
        raise ReleaseError(f"Valkey GitHub releases have no stable release in supported series {series}.")
    _, version, item = max(candidates, key=lambda entry: entry[0])
    body = str(item.get("body") or "").strip()
    published = str(item.get("published_at") or "")
    return {
        "version": version,
        "tag": version,
        "date": published[:10] if published else "unknown",
        "security": bool(re.search(r"security|CVE|vulnerab", body, re.I)),
        "releaseUrl": str(item.get("html_url") or f"https://github.com/valkey-io/valkey/releases/tag/{version}"),
        "releaseNotesUrl": str(item.get("html_url") or f"https://github.com/valkey-io/valkey/releases/tag/{version}"),
        "releaseNotes": body[:2000],
    }


def verify_valkey_commit_signature(runtime: dict, commit_data: dict, key_bytes: bytes) -> tuple[str, str]:
    verification_cfg = runtime["releaseVerification"]
    commit_sha = str(commit_data.get("sha") or "")
    tree_sha = str(commit_data.get("commit", {}).get("tree", {}).get("sha") or "")
    if not re.fullmatch(r"[0-9a-f]{40}", commit_sha) or not re.fullmatch(r"[0-9a-f]{40}", tree_sha):
        raise ReleaseError("Valkey commit API response is missing valid commit or tree pins.")
    verification = commit_data.get("commit", {}).get("verification") or {}
    if not verification.get("verified") or verification.get("reason") != "valid":
        raise ReleaseError("GitHub did not validate the Valkey release commit signature.")
    signature = str(verification.get("signature") or "")
    payload = str(verification.get("payload") or "")
    if "BEGIN PGP SIGNATURE" not in signature or "END PGP SIGNATURE" not in signature or not payload:
        raise ReleaseError("Valkey commit response is missing its signed PGP payload or signature.")
    expected_primary = verification_cfg["trustedPrimaryFingerprint"].upper()
    expected_key_id = verification_cfg["signingKeyId"].upper()
    with tempfile.TemporaryDirectory(prefix="valkey-release-verify-") as temporary_dir:
        temp = Path(temporary_dir)
        home = temp / "gnupg"
        home.mkdir(mode=0o700)
        key_path = temp / "github-web-flow.gpg"
        sig_path = temp / "commit-signature.asc"
        payload_path = temp / "commit-payload.txt"
        key_path.write_bytes(key_bytes)
        sig_path.write_text(signature, encoding="ascii")
        payload_path.write_text(payload, encoding="utf-8")
        environment = os.environ.copy()
        environment["GNUPGHOME"] = str(home)
        imported = subprocess.run(
            ["gpg", "--batch", "--import", str(key_path)],
            check=False, capture_output=True, text=True, timeout=30, env=environment,
        )
        if imported.returncode:
            raise ReleaseError(f"Could not import Valkey signing key: {imported.stderr.strip()[-1000:]}")
        result = subprocess.run(
            ["gpg", "--batch", "--status-fd=1", "--verify", str(sig_path), str(payload_path)],
            check=False, capture_output=True, text=True, timeout=45, env=environment,
        )
        status_text = result.stdout + "\n" + result.stderr
        matched_primary = None
        matched_signer = None
        for line in result.stdout.splitlines():
            if not line.startswith("[GNUPG:] VALIDSIG "):
                continue
            fields = line.split()
            signer_fpr = fields[2].upper()
            primary_fpr = fields[11].upper() if len(fields) >= 12 else signer_fpr
            if primary_fpr == expected_primary and signer_fpr.endswith(expected_key_id):
                matched_primary = primary_fpr
                matched_signer = signer_fpr
                break
        if result.returncode or not matched_primary:
            raise ReleaseError(
                f"Valkey release commit signature failed local GPG verification: {status_text.strip()[-1200:]}"
            )
    return commit_sha, tree_sha


def compute_valkey_git_archive_sha256(
    repo_url: str,
    commit: str,
    expected_tree: str,
    cache_root: Path,
) -> str:
    parsed = urlparse(repo_url)
    if parsed.scheme != "https" or parsed.hostname != "github.com" or parsed.path != "/valkey-io/valkey.git":
        raise ReleaseError(f"Refusing non-official Valkey repository URL: {repo_url}")
    repo_dir = cache_root / "valkey-git-mirror"
    repo_dir.parent.mkdir(parents=True, exist_ok=True)
    if not (repo_dir / ".git").is_dir():
        repo_dir.mkdir(parents=True, exist_ok=True)
        subprocess.run(["git", "-C", str(repo_dir), "init", "--quiet"], check=True, timeout=30)
        subprocess.run(["git", "-C", str(repo_dir), "remote", "add", "origin", repo_url], check=True, timeout=30)
    origin = subprocess.run(
        ["git", "-C", str(repo_dir), "remote", "get-url", "origin"],
        check=True, capture_output=True, text=True, timeout=30,
    ).stdout.strip()
    if origin != repo_url:
        raise ReleaseError("Cached Valkey source mirror has an unexpected Git origin.")
    subprocess.run(
        ["git", "-C", str(repo_dir), "fetch", "--quiet", "--depth=1", "origin", commit],
        check=True, timeout=120,
    )
    actual_commit = subprocess.run(
        ["git", "-C", str(repo_dir), "rev-parse", "FETCH_HEAD^{commit}"],
        check=True, capture_output=True, text=True, timeout=30,
    ).stdout.strip()
    actual_tree = subprocess.run(
        ["git", "-C", str(repo_dir), "rev-parse", "FETCH_HEAD^{tree}"],
        check=True, capture_output=True, text=True, timeout=30,
    ).stdout.strip()
    if actual_commit != commit or actual_tree != expected_tree:
        raise ReleaseError("Fetched Valkey Git object does not match the verified commit and tree.")
    archive_proc = subprocess.Popen(
        ["git", "-C", str(repo_dir), "archive", "--format=tar", actual_commit],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    digest = hashlib.sha256()
    assert archive_proc.stdout is not None
    while chunk := archive_proc.stdout.read(1024 * 1024):
        digest.update(chunk)
    _, stderr = archive_proc.communicate(timeout=120)
    if archive_proc.returncode:
        raise ReleaseError(f"Could not generate deterministic Valkey source archive: {stderr.decode(errors='replace')[-1000:]}")
    return digest.hexdigest()


def resolve_valkey_release(runtime: dict, release: dict, cache_root: Path) -> dict:
    verification = runtime["releaseVerification"]
    commit_url = verification["commitApiUrl"].replace("{commit}", release["tag"])
    commit_data = json.loads(read_url(commit_url))
    key_bytes = read_url(verification["signingKeyUrl"], limit=4 * 1024 * 1024)
    commit_sha, tree_sha = verify_valkey_commit_signature(runtime, commit_data, key_bytes)
    archive_sha256 = compute_valkey_git_archive_sha256(
        verification["repositoryUrl"], commit_sha, tree_sha, cache_root
    )
    return {
        **release,
        "commit": commit_sha,
        "tree": tree_sha,
        "sourceUrl": verification["repositoryUrl"],
        "sourceSha256": archive_sha256,
        "verificationMethod": (
            f"Valkey release commit {commit_sha} (tree {tree_sha}) verified locally against pinned GitHub "
            f"web-flow key {verification['trustedPrimaryFingerprint']} (key ID {verification['signingKeyId']}); "
            "deterministic git archive SHA-256 recorded"
        ),
    }


def parse_bun_releases(
    releases: list[dict],
    series: str,
    asset_name: str,
    checksums_asset: str,
) -> dict:
    candidates = []
    for item in releases:
        if not isinstance(item, dict) or item.get("draft") or item.get("prerelease"):
            continue
        tag = str(item.get("tag_name") or "").strip()
        match = re.fullmatch(r"bun-v(\d+\.\d+\.\d+)", tag)
        if not match:
            continue
        version = match.group(1)
        if not in_supported_series(version, series):
            continue
        asset_names = {str(a.get("name") or "") for a in (item.get("assets") or []) if isinstance(a, dict)}
        if asset_name not in asset_names or checksums_asset not in asset_names:
            continue
        candidates.append((version_tuple(version), version, tag, item))
    if not candidates:
        raise ReleaseError(
            f"Bun GitHub releases have no stable release with {asset_name} and {checksums_asset} in series {series}."
        )
    _, version, tag, item = max(candidates, key=lambda entry: entry[0])
    body = str(item.get("body") or "").strip()
    published = str(item.get("published_at") or "")
    return {
        "version": version,
        "tag": tag,
        "date": published[:10] if published else "unknown",
        "security": bool(re.search(r"security|CVE|vulnerab", body, re.I)),
        "releaseUrl": str(item.get("html_url") or f"https://github.com/oven-sh/bun/releases/tag/{tag}"),
        "releaseNotesUrl": str(item.get("html_url") or f"https://github.com/oven-sh/bun/releases/tag/{tag}"),
        "releaseNotes": body[:2000],
    }


def verify_bun_signed_shasums(runtime: dict, signature_bytes: bytes, root: Path = ROOT) -> tuple[str, str]:
    verification = runtime["releaseVerification"]
    key_path = root / verification["signingKeyPath"]
    if not key_path.is_file():
        raise ReleaseError(f"Pinned Bun release signing key is missing: {key_path}")
    actual_key_sha = file_sha256(key_path)
    if actual_key_sha != verification["signingKeySha256"]:
        raise ReleaseError(
            f"Pinned Bun signing key SHA-256 mismatch: expected {verification['signingKeySha256']}, got {actual_key_sha}."
        )
    expected_fpr = verification["signingFingerprint"].upper()
    asset_name = verification["assetName"]
    with tempfile.TemporaryDirectory(prefix="bun-release-verify-") as temporary_dir:
        temp = Path(temporary_dir)
        home = temp / "gnupg"
        home.mkdir(mode=0o700)
        sig_path = temp / "SHASUMS256.txt.asc"
        out_path = temp / "SHASUMS256.txt"
        sig_path.write_bytes(signature_bytes)
        environment = os.environ.copy()
        environment["GNUPGHOME"] = str(home)
        imported = subprocess.run(
            ["gpg", "--batch", "--import", str(key_path)],
            check=False, capture_output=True, text=True, timeout=30, env=environment,
        )
        if imported.returncode:
            raise ReleaseError(f"Could not import Bun release key: {imported.stderr.strip()[-1000:]}")
        fingerprints = subprocess.run(
            ["gpg", "--batch", "--with-colons", "--fingerprint", "--list-keys"],
            check=True, capture_output=True, text=True, timeout=30, env=environment,
        )
        key_fingerprints = {
            line.split(":")[9].upper()
            for line in fingerprints.stdout.splitlines()
            if line.startswith("fpr:") and len(line.split(":")) > 9
        }
        if expected_fpr not in key_fingerprints:
            raise ReleaseError("Bun signing key fingerprint differs from the pinned trusted fingerprint.")
        result = subprocess.run(
            ["gpg", "--batch", "--assert-signer", expected_fpr, "--decrypt", "--output", str(out_path), str(sig_path)],
            check=False, capture_output=True, text=True, timeout=45, env=environment,
        )
        if result.returncode or not out_path.is_file():
            diagnostic = (result.stderr or result.stdout).strip()[-1200:]
            raise ReleaseError(f"Bun SHASUMS256.txt.asc signature verification failed: {diagnostic}")
        matches = []
        for line in out_path.read_text(encoding="utf-8", errors="replace").splitlines():
            match = SHA_LINE_RE.match(line.strip())
            if match and Path(match.group(2)).name == asset_name:
                matches.append(match.group(1).lower())
        if len(matches) != 1:
            raise ReleaseError(f"Signed Bun SHASUMS256 did not contain exactly one entry for {asset_name}.")
        return matches[0], expected_fpr


def resolve_bun_release(runtime: dict, release: dict) -> dict:
    verification = runtime["releaseVerification"]
    version = release["version"]
    tag = release["tag"]
    commit_data = json.loads(read_url(f"https://api.github.com/repos/oven-sh/bun/commits/{tag}"))
    commit_sha = str(commit_data.get("sha") or "")
    tree_sha = str(commit_data.get("commit", {}).get("tree", {}).get("sha") or "")
    if not re.fullmatch(r"[0-9a-f]{40}", commit_sha) or not re.fullmatch(r"[0-9a-f]{40}", tree_sha):
        raise ReleaseError("Bun GitHub commit metadata is missing valid commit or tree pins.")
    base_url = verification["releaseUrl"].replace("{version}", version)
    checksums_url = f"{base_url}/{verification['checksumsAsset']}"
    asset_url = f"{base_url}/{verification['assetName']}"
    signature_bytes = read_url(checksums_url)
    archive_sha, signer_fpr = verify_bun_signed_shasums(runtime, signature_bytes)
    return {
        **release,
        "commit": commit_sha,
        "tree": tree_sha,
        "sourceUrl": asset_url,
        "sourceSha256": archive_sha,
        "verificationMethod": (
            f"Bun signed {verification['checksumsAsset']} verified locally against pinned key "
            f"{signer_fpr}; Android ARM64 archive SHA-256 matched (tag {tag}, commit {commit_sha})"
        ),
    }


def stream_verified_archive(url: str, expected_digest: str, destination: Path, algorithm: str = "sha256") -> None:
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.is_file():
        digest = file_digest(destination, algorithm)
        if digest == expected_digest:
            return
        destination.unlink()

    parsed = urlparse(url)
    if parsed.scheme != "https":
        raise ReleaseError(f"Refusing non-HTTPS source archive URL: {url}")
    temporary = destination.with_name(destination.name + f".part-{os.getpid()}")
    digest = hashlib.new(algorithm)
    total = 0
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=90) as response, temporary.open("wb") as output:
            while chunk := response.read(1024 * 1024):
                total += len(chunk)
                if total > MAX_ARCHIVE_BYTES:
                    raise ReleaseError(f"Source archive exceeds {MAX_ARCHIVE_BYTES} bytes: {url}")
                digest.update(chunk)
                output.write(chunk)
    except (urllib.error.URLError, TimeoutError, OSError, ReleaseError) as error:
        temporary.unlink(missing_ok=True)
        raise ReleaseError(f"Could not download upstream source archive {url}: {error}") from error
    actual = digest.hexdigest()
    if actual != expected_digest:
        temporary.unlink(missing_ok=True)
        raise ReleaseError(
            f"Source archive {algorithm.upper()} mismatch for {url}: expected {expected_digest}, got {actual}."
        )
    temporary.replace(destination)


def signed_node_checksum(runtime: dict, version: str, archive_name: str, work_dir: Path) -> tuple[str, str]:
    verification = runtime["releaseVerification"]
    keyring = read_url(verification["keyringUrl"], limit=4 * 1024 * 1024)
    keyring_sha = hashlib.sha256(keyring).hexdigest()
    if keyring_sha != verification["keyringSha256"]:
        raise ReleaseError(
            f"Pinned Node release-key keyring digest mismatch: expected {verification['keyringSha256']}, got {keyring_sha}."
        )

    signature_url = verification["checksumsUrl"].replace("{version}", version)
    signature = read_url(signature_url)
    work_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="node-release-verify-") as temporary_dir:
        temp = Path(temporary_dir)
        keyring_path = temp / "release-keys.kbx"
        signature_path = temp / "SHASUMS256.txt.asc"
        checksum_path = temp / "SHASUMS256.txt"
        keyring_path.write_bytes(keyring)
        signature_path.write_bytes(signature)
        command = [
            "gpgv", "--status-fd", "1", "--keyring", str(keyring_path),
            "--output", str(checksum_path), str(signature_path),
        ]
        try:
            result = subprocess.run(command, check=False, capture_output=True, text=True, timeout=30)
        except (OSError, subprocess.TimeoutExpired) as error:
            raise ReleaseError(f"Could not verify Node signed checksums with gpgv: {error}") from error
        if result.returncode != 0:
            diagnostic = (result.stderr or result.stdout).strip()[-1200:]
            raise ReleaseError(f"Node SHASUMS signature verification failed: {diagnostic}")
        fingerprints = set()
        for line in result.stdout.splitlines():
            if not line.startswith("[GNUPG:] VALIDSIG "):
                continue
            fields = line.split()
            signer = fields[2].upper()
            primary = fields[-1].upper() if len(fields) >= 12 else signer
            fingerprints.update((signer, primary))
        trusted = {fingerprint.upper() for fingerprint in verification["trustedPrimaryFingerprints"]}
        if not fingerprints.intersection(trusted):
            raise ReleaseError(
                "Node checksum signature was valid but its primary signer fingerprint is not in the pinned allowlist."
            )
        if not checksum_path.is_file():
            raise ReleaseError("gpgv reported a valid signature but did not produce the signed checksum manifest.")
        matched = None
        for line in checksum_path.read_text(encoding="utf-8", errors="replace").splitlines():
            match = SHA_LINE_RE.match(line)
            if match and Path(match.group(2)).name == archive_name:
                matched = match.group(1).lower()
                break
        if not matched:
            raise ReleaseError(f"Signed Node checksum manifest has no entry for {archive_name}.")
        signer = sorted(fingerprints.intersection(trusted))[0]
        return matched, signer


def verify_python_sigstore(runtime: dict, source_archive: Path, bundle: bytes, bundle_path: Path) -> str:
    verification = runtime["releaseVerification"]
    expected_version = verification["sigstoreVersion"]
    sigstore_bin = os.environ.get("LINKORA_SIGSTORE_BIN") or shutil.which("sigstore")
    if not sigstore_bin:
        raise ReleaseError(f"Install the pinned Sigstore CLI {expected_version} or set LINKORA_SIGSTORE_BIN.")
    try:
        version_result = subprocess.run(
            [sigstore_bin, "--version"], check=True, capture_output=True, text=True, timeout=15
        )
    except (OSError, subprocess.SubprocessError) as error:
        raise ReleaseError(f"Could not inspect the Sigstore CLI: {error}") from error
    if expected_version not in version_result.stdout:
        raise ReleaseError(
            f"Expected Sigstore CLI {expected_version}, found {version_result.stdout.strip() or version_result.stderr.strip()}."
        )
    bundle_path.parent.mkdir(parents=True, exist_ok=True)
    temporary = bundle_path.with_name(bundle_path.name + f".part-{os.getpid()}")
    temporary.write_bytes(bundle)
    temporary.replace(bundle_path)
    digest = file_sha256(bundle_path)
    command = [
        sigstore_bin, "verify", "identity", "--bundle", str(bundle_path),
        "--cert-identity", verification["sigstoreIdentity"],
        "--cert-oidc-issuer", verification["sigstoreIssuer"], str(source_archive),
    ]
    try:
        result = subprocess.run(command, check=False, capture_output=True, text=True, timeout=60)
    except (OSError, subprocess.TimeoutExpired) as error:
        raise ReleaseError(f"Could not run Python source Sigstore verification: {error}") from error
    if result.returncode:
        diagnostic = (result.stderr or result.stdout).strip()[-2000:]
        raise ReleaseError(f"Python source Sigstore identity verification failed: {diagnostic}")
    return digest


def fetch_release(runtime_id: str, runtime: dict, cache_root: Path) -> dict:
    series = runtime["supportedSeries"]
    verification = runtime["releaseVerification"]
    if verification["kind"] == "php-official-release-api":
        index_url = verification["indexUrl"].replace("{series}", series)
        data = json.loads(read_url(index_url))
        release = parse_php_release(data, series)
    elif verification["kind"] == "node-signed-shasums":
        data = json.loads(read_url(verification["indexUrl"]))
        release = parse_node_release(data, series)
        archive_name = f"node-v{release['version']}.tar.xz"
        work_dir = cache_root / f"{runtime_id}-{release['version']}-{runtime['source']['sha256'][:12]}"
        archive_sha, signer = signed_node_checksum(runtime, release["version"], archive_name, work_dir)
        release.update(
            sourceSha256=archive_sha,
            verificationMethod=(
                "Node signed SHASUMS256.txt.asc verified with the pinned nodejs/release-keys keyring; "
                f"trusted primary signer {signer}"
            ),
        )
    elif verification["kind"] == "go-official-downloads-json":
        index_url = verification["indexUrl"]
        notes_url = verification["releaseNotesUrl"]
        if any(urlparse(url).scheme != "https" or urlparse(url).hostname != "go.dev" for url in (index_url, notes_url)):
            raise ReleaseError("Go release metadata URLs must use the official go.dev HTTPS host.")
        data = json.loads(read_url(index_url))
        if not isinstance(data, list):
            raise ReleaseError("Go official downloads index did not return a JSON release list.")
        notes_html = read_url(notes_url).decode("utf-8", errors="strict")
        release = parse_go_release(
            data,
            series,
            notes_html,
            notes_url,
            runtime["source"]["url"],
            runtime["buildToolchain"]["url"],
        )
        build_cache = cache_root / (
            f"{runtime_id}-{release['version']}-{release['sourceSha256'][:12]}-"
            f"{release['buildToolchainSha256'][:12]}"
        )
        source_archive = build_cache / "downloads" / Path(urlparse(release["sourceUrl"]).path).name
        toolchain_archive = build_cache / "downloads" / Path(urlparse(release["buildToolchainUrl"]).path).name
        stream_verified_archive(release["sourceUrl"], release["sourceSha256"], source_archive)
        stream_verified_archive(
            release["buildToolchainUrl"], release["buildToolchainSha256"], toolchain_archive
        )
    elif verification["kind"] == "openjdk-jdk17u-github-tags":
        tags = json.loads(read_url(verification["tagsApiUrl"]))
        if not isinstance(tags, list):
            raise ReleaseError("OpenJDK jdk17u tag API did not return a Git tag list.")
        release = resolve_openjdk_release(runtime, parse_openjdk_release(tags, series), cache_root)
    elif verification["kind"] == "sqlite-official-download-page":
        download_html = read_url(verification["indexUrl"]).decode("utf-8", errors="strict")
        changes_html = read_url(verification["changesUrl"]).decode("utf-8", errors="strict")
        release = parse_sqlite_release(download_html, changes_html, series, verification["changesUrl"])
    elif verification["kind"] == "python-sigstore":
        index_html = read_url(verification["indexUrl"]).decode("utf-8", errors="strict")
        release = parse_python_release_index(index_html, series, verification["indexUrl"])
        release_page = read_url(release["releaseUrl"]).decode("utf-8", errors="strict")
        release = parse_python_release_page(release_page, release)
    elif verification["kind"] == "nginx-openpgp-signature":
        index_html = read_url(verification["indexUrl"]).decode("utf-8", errors="strict")
        release = parse_nginx_release(index_html, "", series, verification["indexUrl"])
        changes_url = release["releaseUrl"]
        changes_html = read_url(changes_url).decode("utf-8", errors="strict")
        release = parse_nginx_release(index_html, changes_html, series, verification["indexUrl"])
    elif verification["kind"] == "postgresql-official-sha256-sidecar":
        index_html = read_url(verification["indexUrl"]).decode("utf-8", errors="strict")
        release = parse_postgresql_index(index_html, series, verification["indexUrl"])
        sidecar_url = verification["archiveSha256Url"].replace("{version}", release["version"])
        sidecar_text = read_url(sidecar_url).decode("utf-8", errors="strict")
        archive_name = Path(urlparse(release["sourceUrl"]).path).name
        release["sourceSha256"] = parse_postgresql_sidecar(sidecar_text, archive_name)
        release["verificationMethod"] = (
            f"PostgreSQL official SHA-256 sidecar ({sidecar_url}) matched downloaded archive {archive_name}"
        )
    elif verification["kind"] == "valkey-github-signed-commit":
        releases_data = json.loads(read_url("https://api.github.com/repos/valkey-io/valkey/releases?per_page=100"))
        if not isinstance(releases_data, list):
            raise ReleaseError("Valkey GitHub releases API did not return a release list.")
        release = resolve_valkey_release(runtime, parse_valkey_releases(releases_data, series), cache_root)
    elif verification["kind"] == "bun-openpgp-shasums":
        releases_data = json.loads(read_url("https://api.github.com/repos/oven-sh/bun/releases?per_page=100"))
        if not isinstance(releases_data, list):
            raise ReleaseError("Bun GitHub releases API did not return a release list.")
        parsed_release = parse_bun_releases(
            releases_data,
            series,
            verification["assetName"],
            verification["checksumsAsset"],
        )
        release = resolve_bun_release(runtime, parsed_release)
    else:
        raise ReleaseError(f"Unsupported source verification method for {runtime_id}.")

    if not in_supported_series(release["version"], series):
        raise ReleaseError(f"Upstream proposed {release['version']} outside supported series {series}.")
    source_digest = release.get("sourceSha256") or release.get("sourceSha3_256")
    algorithm = "sha3_256" if release.get("sourceSha3_256") else "sha256"
    release_url = release.get("sourceUrl") or runtime["source"]["url"].replace("{version}", release["version"])
    archive_name = Path(urlparse(release_url).path).name
    build_cache = cache_root / f"{runtime_id}-{release['version']}-{(source_digest or 'signature-pending')[:12]}"
    archive_path = build_cache / "downloads" / archive_name
    if verification["kind"] == "nginx-openpgp-signature":
        archive_digest = download_archive(release_url, archive_path)
        signature = read_url(release["sourceSignatureUrl"], limit=MAX_METADATA_BYTES)
        signer, signer_key_url = verify_nginx_signature(runtime, archive_path, signature, build_cache / "gnupg")
        release["sourceSha256"] = archive_digest
        release["signingFingerprint"] = signer
        release["signingKeyUrl"] = signer_key_url
        release["verificationMethod"] = (
            "NGINX source archive detached OpenPGP signature verified against nginx.org key "
            f"{signer} ({signer_key_url}); SHA-256 recorded from the verified archive"
        )
    elif verification["kind"] not in (
        "go-official-downloads-json",
        "nginx-openpgp-signature",
        "openjdk-jdk17u-github-tags",
        "valkey-github-signed-commit",
    ):
        stream_verified_archive(release_url, source_digest, archive_path, algorithm)
    if verification["kind"] == "python-sigstore":
        bundle_url = release["sourceSigstoreUrl"]
        bundle = read_url(bundle_url, limit=MAX_METADATA_BYTES)
        bundle_path = archive_path.with_name(archive_path.name + ".sigstore")
        release["sourceSigstoreSha256"] = verify_python_sigstore(
            runtime, archive_path, bundle, bundle_path
        )
        release["verificationMethod"] = (
            "Python.org release table SHA-256 matched the source archive; Sigstore bundle verified "
            f"with identity {verification['sigstoreIdentity']} from {verification['sigstoreIssuer']} "
            f"using Sigstore CLI {verification['sigstoreVersion']}"
        )
    else:
        release["verificationMethod"] = release.get("verificationMethod", "")
    release["sourceUrl"] = release_url
    release["verifiedAt"] = datetime.now(timezone.utc).replace(microsecond=0).isoformat()
    return release


def update_config(runtime_id: str, config: dict, release: dict) -> tuple[str, dict]:
    runtime = config["runtimes"][runtime_id]
    current_version = runtime["version"]
    current_tuple = version_tuple(current_version)
    proposed_tuple = version_tuple(release["version"])
    digest_key = "sha3_256" if "sourceSha3_256" in release else "sha256"
    release_digest = release.get("sourceSha3_256") or release.get("sourceSha256", "")
    current_digest = runtime["source"].get(digest_key, "")
    verification_kind = runtime.get("releaseVerification", {}).get("kind")
    is_go = verification_kind == "go-official-downloads-json"
    is_openjdk = verification_kind == "openjdk-jdk17u-github-tags"
    is_valkey = verification_kind == "valkey-github-signed-commit"
    is_bun = verification_kind == "bun-openpgp-shasums"
    if is_go:
        toolchain_digest = release.get("buildToolchainSha256", "")
        current_toolchain_digest = runtime.get("buildToolchain", {}).get("sha256", "")
        if not re.fullmatch(r"[a-fA-F0-9]{64}", release_digest):
            raise ReleaseError("Go release is missing a valid official source archive SHA-256.")
        if not re.fullmatch(r"[a-fA-F0-9]{64}", toolchain_digest):
            raise ReleaseError("Go release is missing a valid official host-toolchain archive SHA-256.")
    if is_openjdk:
        if not re.fullmatch(r"[a-fA-F0-9]{64}", release_digest):
            raise ReleaseError("OpenJDK release is missing a commit-pinned source archive SHA-256.")
        for field in ("commit", "tree"):
            if not re.fullmatch(r"[0-9a-f]{40}", release.get(field, "")):
                raise ReleaseError(f"OpenJDK release is missing a valid resolved {field} pin.")
        if release.get("tagSignature") != "unsigned":
            raise ReleaseError("OpenJDK upstream tag signature status must be explicit.")
    if is_valkey or is_bun:
        label = "Valkey" if is_valkey else "Bun"
        if not re.fullmatch(r"[a-fA-F0-9]{64}", release_digest):
            raise ReleaseError(f"{label} release is missing a valid verified archive SHA-256.")
        for field in ("commit", "tree"):
            if not re.fullmatch(r"[0-9a-f]{40}", release.get(field, "")):
                raise ReleaseError(f"{label} release is missing a valid resolved {field} pin.")
    if proposed_tuple < current_tuple:
        raise ReleaseError(
            f"Refusing downgrade for {runtime_id}: pinned {current_version}, upstream reports {release['version']}."
        )
    if proposed_tuple == current_tuple:
        if release_digest != current_digest:
            raise ReleaseError(
                f"Upstream checksum for already-pinned {current_version} changed; refusing to rewrite a release in place."
            )
        if is_go and toolchain_digest != current_toolchain_digest:
            raise ReleaseError(
                f"Upstream host-toolchain checksum for already-pinned {current_version} changed; refusing to rewrite a release in place."
            )
        if is_openjdk and any(
            release.get(field) != runtime["source"].get(field)
            for field in ("commit", "tree", "tag", "tagSignature")
        ):
            raise ReleaseError(
                f"OpenJDK commit or tag metadata for already-pinned {current_version} changed; refusing to rewrite a release in place."
            )
        if (is_valkey or is_bun) and any(
            release.get(field) != runtime["source"].get(field)
            for field in ("commit", "tree")
        ):
            label = "Valkey" if is_valkey else "Bun"
            raise ReleaseError(
                f"{label} commit or tree metadata for already-pinned {current_version} changed; refusing to rewrite a release in place."
            )
        return "current", runtime

    policy = runtime["releasePolicy"]
    if not policy.get("allowPatchUpgrade"):
        raise ReleaseError(f"Patch upgrades are disabled for {runtime_id}.")
    two_part_series = (
        len(runtime["supportedSeries"].split(".")) == 1
        and len(current_version.split(".")) == 2
        and len(release["version"].split(".")) == 2
    )
    if two_part_series:
        if proposed_tuple[0] != current_tuple[0] and not policy.get("allowMajorUpgrade"):
            raise ReleaseError(f"Refusing unsupported major upgrade {current_version} -> {release['version']}.")
    elif proposed_tuple[:2] != current_tuple[:2]:
        if proposed_tuple[0] != current_tuple[0] and not policy.get("allowMajorUpgrade"):
            raise ReleaseError(f"Refusing unsupported major upgrade {current_version} -> {release['version']}.")
        if proposed_tuple[0] == current_tuple[0] and not policy.get("allowMinorUpgrade"):
            raise ReleaseError(f"Refusing unsupported minor upgrade {current_version} -> {release['version']}.")
    if runtime["apkVersionCode"] >= 2_147_483_647:
        raise ReleaseError(f"Cannot increment APK versionCode beyond Android's signed integer limit for {runtime_id}.")

    runtime["version"] = release["version"]
    runtime["apkVersionCode"] += 1
    runtime["releasePolicy"]["validationStatus"] = "unvalidated"
    runtime["source"][digest_key] = release_digest
    if is_go:
        runtime["buildToolchain"]["sha256"] = toolchain_digest
        runtime["apkVersionName"] = f"{release['version']}-{runtime['apkVersionCode']}"
    if is_openjdk:
        runtime["source"].update({key: release[key] for key in ("commit", "tree", "tag", "tagSignature")})
        runtime["apkVersionName"] = f"{release['version']}-{runtime['apkVersionCode']}"
    if is_valkey or is_bun:
        runtime["source"].update({key: release[key] for key in ("commit", "tree")})
        runtime["apkVersionName"] = f"{release['version']}-{runtime['apkVersionCode']}"
    if release.get("sourceUrl") and not is_go and not is_valkey:
        runtime["source"]["url"] = release["sourceUrl"]
    if release.get("sourceSigstoreUrl"):
        runtime["source"]["sigstoreUrl"] = release["sourceSigstoreUrl"]
    if release.get("sourceSignatureUrl"):
        runtime["source"]["signatureUrl"] = release["sourceSignatureUrl"]
    if verification_kind == "nginx-openpgp-signature":
        if release.get("signingKeyUrl"):
            runtime["releaseVerification"]["signingKeyUrl"] = release["signingKeyUrl"]
        if release.get("signingFingerprint"):
            runtime["releaseVerification"]["signingFingerprint"] = release["signingFingerprint"]
    if release.get("sourceSigstoreSha256"):
        runtime["source"]["sigstoreSha256"] = release["sourceSigstoreSha256"]
    if release.get("archiveVersion"):
        runtime["source"]["archiveVersion"] = release["archiveVersion"]
    runtime["releaseMetadata"] = {
        key: release[key]
        for key in (
            "date", "security", "releaseUrl", "releaseNotesUrl", "verificationMethod",
            "verifiedAt", "releaseNotes", "commit", "tree", "tag", "tagSignature",
        )
        if key in release
    }
    return "update", runtime


def render_pr_body(runtime_id: str, old_runtime: dict, runtime: dict, release: dict) -> str:
    verification_kind = runtime.get("releaseVerification", {}).get("kind")
    security = "Unknown; review upstream release notes" if release.get("security") is None else (
        "Yes" if release.get("security") else "No"
    )
    validation = runtime["releasePolicy"]["validationStatus"]
    digest_key = "sha3_256" if "sourceSha3_256" in release else "sha256"
    digest_label = "SHA3-256" if digest_key == "sha3_256" else "SHA-256"
    proposed_digest = release.get("sourceSha3_256") or release.get("sourceSha256")
    digest_claim = (
        "Proposed commit-pinned source archive integrity digest"
        if verification_kind == "openjdk-jdk17u-github-tags"
        else f"Proposed verified source {digest_label}"
    )
    current_digest_claim = (
        "Current source archive integrity digest"
        if verification_kind == "openjdk-jdk17u-github-tags"
        else f"Current source {digest_label}"
    )
    commit_details = ""
    if verification_kind == "openjdk-jdk17u-github-tags":
        commit_details = (
            f"- Upstream tag: `{release.get('tag', '')}` (unsigned)\n"
            f"- Resolved commit: `{release.get('commit', '')}`\n"
            f"- Resolved source tree: `{release.get('tree', '')}`\n"
            "- Integrity note: the archive digest is computed from the commit-pinned GitHub archive; "
            "it is not an upstream-published checksum or signature.\n"
        )
    elif verification_kind in ("valkey-github-signed-commit", "bun-openpgp-shasums"):
        commit_details = (
            f"- Upstream tag: `{release.get('tag', '')}`\n"
            f"- Resolved commit: `{release.get('commit', '')}`\n"
            f"- Resolved source tree: `{release.get('tree', '')}`\n"
        )
    toolchain_details = ""
    if "buildToolchainSha256" in release:
        toolchain_details = (
            f"- Host build toolchain archive: `{release['buildToolchainUrl']}`\n"
            f"- Current host toolchain SHA-256: `{old_runtime['buildToolchain']['sha256']}`\n"
            f"- Proposed verified host toolchain SHA-256: `{release['buildToolchainSha256']}`\n"
        )
    notes_details = ""
    if release.get("releaseNotes"):
        notes_details = f"\n### Upstream release notes\n\n{release['releaseNotes']}\n"
    return f"""## Runtime upstream candidate

- Runtime: `{runtime_id}`
- Version: `{old_runtime['version']}` -> `{runtime['version']}`
- Supported series: `{runtime['supportedSeries']}`
- Release channel: `{runtime['releasePolicy']['channel']}`
- Release date: `{release.get('date', 'unknown')}`
- Release notes: `{release.get('releaseNotesUrl', release['releaseUrl'])}`
- Upstream marks this release as security-related: **{security}**
- Source archive: `{release['sourceUrl']}`
- {current_digest_claim}: `{old_runtime['source'][digest_key]}`
- {digest_claim}: `{proposed_digest}`
{commit_details.rstrip()}
{toolchain_details.rstrip()}
- Sigstore bundle SHA-256: `{release.get('sourceSigstoreSha256', 'not applicable')}`
- Verification: {release['verificationMethod']}
- Upstream release information: {release['releaseUrl']}
- APK versionCode: `{old_runtime['apkVersionCode']}` -> `{runtime['apkVersionCode']}`
- Package identity remains: `{runtime['packageName']}`
- Runtime validation status before this candidate: **{validation}**
{notes_details}

The candidate workflow is dispatched for this isolated branch. It separately reports native compilation, APK packaging, APK verification, and configured regression results. A successful CI build is not physical-device validation.

Human review is required. This pull request will not be merged automatically and no production artifact will be published by this workflow.
"""


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--runtime",
        required=True,
        choices=("php", "node", "sqlite", "python", "nginx", "postgresql", "valkey", "go", "openjdk", "bun"),
    )
    parser.add_argument("--mode", required=True, choices=("scheduled", "manual"))
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--dry-run", action="store_true", help="verify and report without changing the manifest")
    args = parser.parse_args()

    args.output_dir.mkdir(parents=True, exist_ok=True)
    report_path = args.output_dir / "release-check.json"
    body_path = args.output_dir / "pull-request-body.md"
    cache_root = Path(os.environ.get("LINKORA_RUNTIME_BUILD_CACHE", Path.home() / ".cache/linkora-runtime-builds"))
    try:
        config = load_config()
        runtime = config["runtimes"][args.runtime]
        if args.mode == "scheduled" and not runtime["releasePolicy"].get("scheduled"):
            result = {
                "status": "disabled",
                "runtime": args.runtime,
                "message": "Scheduled monitoring is disabled until this runtime's full build is validated.",
            }
        else:
            old_runtime = json.loads(json.dumps(runtime))
            release = fetch_release(args.runtime, runtime, cache_root)
            status, updated_runtime = update_config(args.runtime, config, release)
            result = {
                "status": status,
                "runtime": args.runtime,
                "currentVersion": old_runtime["version"],
                "proposedVersion": release["version"],
                "sourceDigest": release.get("sourceSha3_256") or release.get("sourceSha256"),
                "sourceDigestAlgorithm": "SHA3-256" if "sourceSha3_256" in release else "SHA-256",
                "buildToolchainDigest": release.get("buildToolchainSha256"),
                "verificationMethod": release["verificationMethod"],
                "releaseUrl": release["releaseUrl"],
                "releaseDate": release.get("date", "unknown"),
                "releaseNotesUrl": release.get("releaseNotesUrl", release["releaseUrl"]),
                "releaseNotes": release.get("releaseNotes", ""),
                "buildToolchainUrl": release.get("buildToolchainUrl"),
                "security": release.get("security", False),
            }
            if status == "update":
                if not args.dry_run:
                    (ROOT / "runtime-build-config.json").write_text(
                        json.dumps(config, indent=2) + "\n", encoding="utf-8"
                    )
                body_path.write_text(
                    render_pr_body(args.runtime, old_runtime, updated_runtime, release), encoding="utf-8"
                )
            else:
                result["message"] = "The pinned version and upstream source digest are already current."
        report_path.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(result, sort_keys=True))
        return 0
    except (KeyError, OSError, ValueError, json.JSONDecodeError, ReleaseError) as error:
        result = {
            "status": "error",
            "runtime": args.runtime,
            "message": str(error),
            "nextAction": "Inspect the upstream metadata, verification evidence, supported-series policy, and attached CI report before changing pins.",
        }
        report_path.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(result, sort_keys=True), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
