# Runtime Build Infrastructure

The PHP and Node.js runtime APKs are independently installed Android packages.
Their package IDs remain `top.linkora.runtime.php` and
`top.linkora.runtime.node`; neither native executable is built into Linkora Core.

## Build a Candidate

The manifest `runtime-build-config.json` is the source of truth for upstream
versions, source digests, Android NDK/API/ABI, compatibility patches, APK
version codes, packaging tasks, and regression commands. The configured source
digest is checked on every download. Patch digests are checked before use, and
the NDK revision must match exactly.

On Linux with the Android SDK/NDK installed:

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
./scripts/build-runtime-candidate.sh php
./scripts/build-runtime-candidate.sh node
```

Each candidate build uses an isolated native payload directory, packages the
standalone debug APK, verifies its architecture and contents, and runs that
runtime's regression commands. The default persistent cache is
`~/.cache/linkora-runtime-builds`; set `LINKORA_RUNTIME_BUILD_CACHE` to relocate
it. The older `PHP_BUILD_WORK_DIR` and `NODE_BUILD_WORK_DIR` variables remain
available for direct native builds.

Candidate APKs are unsigned debug builds and are written under the matching
runtime module's `build/outputs/apk/debug/` directory. This command does not
publish, sign, or change the checked-in runtime payloads. A candidate is not a
production release: device validation and coordinated runtime trust metadata
updates are still required before distribution.

## Version and Patch Updates

`runtime-build-config.json` contains the runtime-specific release channel,
supported series, upgrade limits, verification method and validation status.
Version policy is runtime-specific. PHP permits patch releases only within its
8.4 branch. Node permits the maintained LTS line within major 24 (including
upstream minor release lines) while blocking major upgrades. PHP uses the official php.net release JSON and
requires the downloaded source archive to match its published SHA-256. Node's
manual release path verifies the signed `SHASUMS256.txt.asc` with a keyring
pinned by SHA-256 and an allowlist of Node release-key fingerprints, then
verifies the downloaded source archive against that signed manifest.

The `Runtime Upstream Release Monitor` runs weekly for PHP and can also be run
manually for PHP or Node from the default branch. It downloads and verifies the
source archive before changing the manifest, increments `apkVersionCode`, and
opens at most one PR per runtime on the reserved
`automation/runtime-release-<runtime>` branch. Its PR records the release date,
security flag, upstream release link, source URL, verification method and exact
source digest. An open update PR blocks another PR for that runtime. A stale
reserved branch without an open PR is left untouched and reported for human
cleanup.

The generated PR explicitly dispatches `Runtime Candidate Build` for that
branch. Candidate builds reuse `scripts/build-runtime-candidate.sh`, the
runtime-specific build scripts, the pinned NDK, APK pack verifier, and the
manifest regression commands. They write native outputs under the isolated
candidate payload directory and upload an unsigned debug APK only as a
short-lived CI artifact. They do not update checked-in runtime binaries, sign,
merge, or publish production releases.

PHP monitoring is enabled and its current build has passed the complete local
candidate pipeline. Node remains `unvalidated` and scheduled monitoring is
disabled until its complete cross-build, APK packaging, verifier, and
regression suite succeed. A maintainer may manually exercise its signed source
check and candidate workflow. MariaDB remains manual because its current build
depends on pinned Termux Android packages rather than reproducible upstream
source inputs.

Candidate CI separately records native compilation, APK packaging, APK
verification, regression tests, and physical-device validation. The last is
always marked “not performed by CI”; APK/CI success must not be described as a
device pass. Failures upload a Codex/Muse handoff report with sanitized build
logs, JUnit failures, release pins, patch identity and verified upstream diffs
for compatibility-patch target files when available. No agent invocation is
made because no supported Codex/Muse CI interface is configured here.

There are no automatic retries. A workflow run allows one initial attempt and
at most one manual rerun. Builds for the same runtime are serialized by a
runtime-specific concurrency group; `ciPolicy.maxParallelRuntimeBuilds` is the
default cross-runtime limit. A repository Actions variable named
`RUNTIME_CI_MAX_PARALLEL` may override that limit. Repair work belongs on a
separate human-created branch, such as `repair/runtime-php/<issue>`, and must
preserve all tests and source verification. Configure repository branch rules
to require a human review, a Code Owner review, and successful candidate checks
before merging. `.github/CODEOWNERS` assigns these runtime-sensitive paths to
`@x1n-Q`; the repository must enable “Require review from Code Owners” for that
assignment to become a merge gate.

The MariaDB pack is intentionally outside these automated source builds. Its
current recipe repackages pinned Termux Android packages; it does not yet have a
reproducible upstream-source Android build input.

## Checks

```sh
python3 scripts/runtime_build_config.py validate
python3 -m unittest discover -s scripts/tests -p 'test_*.py'
```

Release checks can be exercised without editing the manifest:

```sh
python3 scripts/monitor_runtime_releases.py --runtime php --mode manual \
  --dry-run --output-dir "$TMPDIR/linkora-release-check"
```

The report tool never invokes an agent, starts a repair branch, retries a build,
or publishes an APK. Human review is required for every source, patch, or
version-policy change.
