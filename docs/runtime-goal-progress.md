# Runtime Backlog Progress

## Current Snapshot: 2026-12-09 (refreshed)

- **Released:** Linkora Mobile `v0.7.1` is the official stable app release and includes both new Marketplace listings. SQLite `3.54.1-1` and Python `3.14.10-1` are official stable runtime APKs in `runtime-packs-v0.7.1`; they are not QA-only releases. Marketplace PR #3 is merged; stacked duplicate PR #2 is closed. Existing phone installs do not update automatically.
- **SQLite:** code-free Core runtime pack, API 26+/ARM64. TECNO LG7n/API 31 focused device suite passed 14/14. The sample-project/catalog profile passed 10 tests, skipped 5 unrelated profile tests and had 0 failures.
- **Python:** independently installed Binder module `top.linkora.runtime.python`, API 26+/ARM64. CPython source Sigstore identity, dependencies, APK contents, package identity and production signer were verified. TECNO LG7n/API 31 suite passed 7/7. Marketplace download/install package, version and signer were verified. The phone's installed Linkora app is debug-signed, so it was not replaced; a production-host Binder handshake was not established on that device.
- **Runtime update automation:** PR [#1](https://github.com/x1n-Q/linkora-android/pull/1) remains open at `03fa9c7`. It implements scheduled/manual upstream monitoring, verified version selection, downgrade/major-upgrade protections, isolated update PRs, per-runtime concurrency, dependency caching and regression candidate builds. It never auto-merges or publishes. It becomes active only after merge to the default branch.
- **Candidate matrix:** [run 48063765450](https://github.com/x1n-Q/linkora-android/actions/runs/48063765450) completed and failed overall. Selector, PHP, Node, Bun, Go, Nginx, Python, SQLite and Valkey passed; OpenJDK and PostgreSQL failed. OpenJDK's failure was a FreeType host-header contamination; the scoped builder fix and regression test are pushed, but [run 48100067583](https://github.com/x1n-Q/linkora-android/actions/runs/48100067583) failed during hosted SDK/NDK/dependency setup before candidate compilation, so it did not validate that fix. [Run 48101028367](https://github.com/x1n-Q/linkora-android/actions/runs/48101028367) is the fresh OpenJDK candidate on the current PR head. PostgreSQL's prior report says native compilation passed and APK packaging failed, but its reported log omitted the build-log tail. The report reader is now fixed and regression-tested; PostgreSQL still needs a bounded candidate rerun to expose the actual packaging error.
- **Policy follow-up:** Node's complete candidate report passed native compilation, APK packaging, APK verification, regressions, and manifest/policy tests. A real scheduled-monitor dry run verified Node `24.23.0` from signed upstream checksums (SHA-256 `762120ef4b869f99a4225f6b5c469a6f62e103569b4888ae0f56da82e14b404e`) without changing the manifest. Node 24 LTS is now eligible for scheduled release-review PRs; each proposed version resets to `unvalidated` and still needs its own candidate pipeline. Node physical-device validation remains untested. MariaDB stays manual because its build still depends on Termux-derived packages. PHP monitoring previously verified upstream 8.4.28 SHA-256 but made no update PR.
- **Validation limits:** TECNO LG7n / Android 12 / API 31 is the only physical device with current SQLite/Python results. Emulator and Android API 35+ remain untested. No production runtime package identities, signatures or code-free/Binder architecture were changed. Runtime releases and the Linkora app release already exist; automation is still confined to the unmerged PR.

The entries below are the historical progress ledger. Older statements that SQLite/Python were absent, unbuilt, unsigned, unreleased, or awaiting Marketplace app integration are superseded by this current snapshot.

The entries below are the historical progress ledger. Older statements that SQLite/Python were absent, unbuilt or unsigned are superseded by this current snapshot.

## Transfer Snapshot

- The ordered backlog remains active; no production runtime has been published.
- The current Python APK was rebuilt through the shared candidate runner and its
  source Sigstore identity, payload hashes, package contents, debug signer and host
  regressions were verified. It is a local debug-signed candidate, not an Android
  execution or Core-launch pass.
- `/dev/sdc2` is currently unmounted in this session and the kernel still reports
  its NTFS dirty flag. Do not force-mount or write-repair it. The API 31 AVD lives
  there, so device QA waits on a healthy mount. Do not operate the TECNO.
- No GitHub release or push was made. The worktree has many uncommitted changes
  across runtime and Marketplace/UI files, and `mlai/server-management` has no
  upstream tracking branch. Do not publish the whole worktree or label candidates
  stable. The user's GitHub-update request still needs a scoped, explicitly
  approved publication target.
- SQLite TECNO/API 31 framework QA completed with the narrowed adapter fix
  (`reports/runtime-testing/sqlite-tecno-api31-core-execution-2026-12-08.json`):
  TECNO LG7n (Android 12 / API 31) passed 14/14 code-free runtime-pack tests
  including QA-pinned `officialPackTrust` and `coreExecution`, with the isolated
  QA host restored by hash and production `top.linkora.mobile` untouched.
  SQLite remains **PARTIAL**, unpublished, and not marked stable because
  emulator and API 35+ devices are untested and production release signing /
  production `RuntimePackCatalog` & Marketplace registration are still pending.

This file tracks the updated goal at
`/home/xinq/Downloads/Instruction for codex/LINKORA_RUNTIME_GOAL (2).md`. Candidate
compilation, packaging, host regression, emulator validation and physical-device
validation are separate stages. No candidate has been published or merged.

## Environment And Boundaries

- Worktree: `pc-control-foundation-2`, branch `mlai/server-management`.
- Worktree contains extensive pre-existing Marketplace/UI, runtime and CI changes;
  preserve all of them. No Core, Marketplace/UI or module-contract files are in the
  authorized change scope.
- Main Android checkout already contains independent Node/PHP code-free packs,
  MariaDB's Termux-derived payload, a Binder runtime contract, a candidate runner,
  release monitoring and an ADB runtime-test framework supporting both runtime
  models.
- The user confirmed `/dev/sdc2` had previously been repaired and mounted
  read/write at `/mnt/Storage`, with files intact. The latest host recheck differs:
  `/dev/sdc2` is unmounted; `udisksctl mount -b /dev/sdc2` fails, and the kernel
  reports the NTFS dirty flag. Earlier `ntfs-3g` diagnostics found `$MFTMirr`/`$MFT`
  record mismatches and I/O error, while `ntfsfix -n` says records 0 and 3 differ.
  A read-only `ntfs-3g` mount was denied for lack of permission. No force mount,
  write repair, format, or data deletion was performed. The SSD-backed SDK, AVD
  and build cache are temporarily inaccessible; root has 6.3 GiB free.
- For current runtime QA, the user explicitly chose an emulator because the TECNO
  is unavailable. Use `emulator-5554` only; do not run commands against the
  separately online `TECNO LG7n` unless the user explicitly redirects device QA.
  Do not power off, alter screen settings, or otherwise operate the physical phone.
- `LinkoraApi31X86_64` (`sdk_gphone64_x86_64`, Android 12/API 31, ARM64
  native-bridge available) was shut down cleanly after the Bun suite. Its AVD
  registration and userdata are on `/mnt/Storage/avd`, currently inaccessible
  until the NTFS volume mounts. It ran read-only with software TCG because
  `/dev/kvm` and VMX/SVM are unavailable. Report emulator results separately from
  physical-device validation.
- This host exposes neither `/dev/kvm` nor VMX/SVM CPU flags. The emulator runs in
  software TCG and repeatedly stalls while starting instrumented QA apps. Emulator
  instrumentation has not passed. SQLite physical-device assertions have run, but
  that report is incomplete because resource sampling is partial and QA-host APK
  restoration is pending; API 35+ validation remains untested. The SQLite direct-smoke
  candidate APK and isolated QA host remain installed
  in the SSD-backed test AVD; no production package was touched. The SSD was remounted
  read/write using the installed `ntfs-3g` driver after the kernel `ntfs3` mount refused
  its dirty-volume flag; its existing SDK, caches and AVD files were preserved. The
  API 31 AVD completed a 268,269 ms TCG boot, but system services repeatedly ANR'd and
  ActivityManager failed to attach the instrumented PostgreSQL QA process. The emulator
  was stopped after the bounded test attempt; no AndroidJUnit result was produced.
- Python, PostgreSQL, Nginx/Valkey, Go/OpenJDK and Bun reconnaissance completed;
  Deno's source-build feasibility audit is in progress.
  NGINX and Valkey have ARM64/API26 candidate APKs and passing host tests. Valkey is
  integrated with the shared candidate runner and has a dedicated ADB pack-test
  adapter; its adapter compiles, but device execution remains pending safe restoration
  of the isolated QA host.

## Runtime Matrix

| Runtime | Priority | Status | Current version / model | Native compile | APK package | Host regression | Emulator | Physical device |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| SQLite3 CLI | P0 | PARTIAL (QA-verified; production signing/publication pending) | 3.54.1; code-free runtime pack (`top.linkora.runtime.sqlite`, display `"SQLite"`) | PASS, reproducible ARM64/API 26 NDK 28.2.13676358 (`-ffile-prefix-map`, `--build-id=none`) | PASS, candidate APK & ELF hardening verified | PASS, 107 Python tests + Node SQLite compat + 256 JVM unit tests (`pc-control-contract`: 99, `pc-control`: 48, `app`: 109 incl. `MarketplaceRuntimeBridgeTest`) + `:app:compileReleaseKotlin` / `:pc-control:compileReleaseKotlin` | UNTESTED (for current APK hashes; prior API 31 TCG instrumentation timed out) | PARTIAL on TECNO LG7n Android 12/API 31 (`sqlite-tecno-api31-sample-project-e2e-2026-12-08.json`): 10 executed passed, 5 assumption-skipped (`-4` cross-profile PHP/Bun/Python/network tests), 0 failed; genuine PASS for `officialPackTrust`, `coreExecution`, and `samplePhpProjectSqliteWorkflowAndMarketplaceBridgeWorkEndToEnd` (`starter-php` PDO SQLite -> `SqliteRepository` -> `top.linkora.runtime.sqlite` + `MarketplaceRuntimeBridge`/`DatabaseProviderHub`), QA APKs restored by exact SHA-256 |
| Python | P0 | PARTIAL | 3.14.10; independent v2 Binder runtime (`top.linkora.runtime.python`; v2 Binder service compiles in Gradle, QA APK payload packaging pending) | PASS (prior upstream CPython Android build, API 26 / NDK 27.3.13750724; not staged in workspace `runtime-payloads/python/`) | PARTIAL (`:runtime-python:compileDebugKotlin` & `:runtime-python:compileQaKotlin` PASS; runnable v2 Binder QA APK packaging blocked on staged payload & verifier/config updates) | PASS, permitted host contract & config tests (105 tests, 1 skipped) | UNTESTED, same TCG blocker | UNTESTED (not installed on TECNO LG7n; blocked on staged CPython payload, v2 Binder QA APK packaging/verifier update, and Python Binder device test) |
| PostgreSQL | P0 | PARTIAL | 18.7 candidate; independent Binder runtime | PASS, ARM64/API 26 | PASS, APK/package and payload verifier | PASS, 9 source-policy checks | BLOCKED, TCG system ANRs; instrumentation never attached | UNTESTED |
| Nginx | P0 | PARTIAL | 1.30.8; code-free ARM64 pack | PASS, ARM64/API 26 | PASS, canonical candidate APK verified | PASS, static/proxy/log-redaction/reload/stop/restart | UNTESTED, AndroidTest compiles; device run pending QA-host restoration | UNTESTED |
| Valkey | P0 | PARTIAL | 9.2.1; code-free runtime pack candidate | PASS, ARM64/API 26 NDK 28.2.13676358 | PASS, shared candidate pipeline and APK verifier | PASS, auth/bind/CRUD/expiry/AOF/restart/memory policy | UNTESTED, API 31 TCG blocked; AndroidTest compiles | UNTESTED, original QA-host restoration pending |
| Go | P1 | PARTIAL | 1.27.4; code-free ARM64 pack | PASS, ARM64/API 26 | PASS, package/manifest/ELF/payload/license verified | PASS, Go unit + loopback HTTP/logging/method/lifecycle regressions | UNTESTED, QA source compiles; TCG/device execution not attempted | UNTESTED |
| OpenJDK | P1 | PARTIAL | 17.0.21.1; independent Binder runtime, package `top.linkora.runtime.openjdk` | PASS, ARM64/API 26 | PASS, production and isolated QA APKs verified | PASS, candidate pipeline and host regression | UNTESTED | PARTIAL, TECNO LG7n Android 12/API 31; four contract checks and resource sampling passed, instrumentation artifact/restore follow-up pending |
| Bun | P1 | PARTIAL | 1.4.5; code-free pack candidate, `top.linkora.runtime.bun` | NOT COMPILED; verified upstream release artifact packaged | PASS, APK identity/payload/license checks | PASS, 105 script tests and host regression | PARTIAL, API 31 emulator: 7 focused tests passed; Core trust/launch untested | UNTESTED |
| Deno | P1 | IN_PROGRESS | 2.9.8; tentative code-free pack | NOT RUN | NOT RUN | RECONNAISSANCE | UNTESTED | UNTESTED |

SQLite passed all 14 applicable code-free runtime-pack checks on the physical
TECNO LG7n (Android 12 / API 31) in the QA-pinned framework run
(`reports/runtime-testing/sqlite-tecno-api31-core-execution-2026-12-08.json`,
`devices[0].status == "passed"`, `coreExecution == "passed"`,
`officialPackTrust == "passed"`), while the aggregate framework report remains
**PARTIAL** (`overall: "partial"`, `deviceValidation: "performed"`,
`passedDevices: 1`, `untestedDevices: 2`) because `emulator-api31` and
`android-api35+` are untested. `officialPackTrust` and `coreExecution` validated
the QA-build (`BuildConfig.DEBUG`) debug-signed catalog pin, not a
production-signed Marketplace release; production signing, production catalog
pins, and Marketplace publication remain open blockers.

## SQLite3 CLI

- **Latest TECNO LG7n sample-project E2E + Gradle verification (2026-12-08):**
  - **Gradle host tests & compilation:** `./gradlew --no-daemon :pc-control-contract:testDebugUnitTest :pc-control:testQaUnitTest :app:testQaUnitTest :runtime-python:compileDebugKotlin :runtime-python:compileQaKotlin` and `:app:compileReleaseKotlin :pc-control:compileReleaseKotlin :app:assembleQa :app:assembleQaAndroidTest` **PASSED** (`pc-control-contract`: 99/99, `pc-control`: 48/48, `app`: 109/109 incl. `MarketplaceRuntimeBridgeTest`; total 256 JVM tests, 0 failures). `node scripts/test-node-sqlite-compat.js` **PASSED**.
  - **Real sample-project E2E on TECNO LG7n (corrected per-test parser counts):** Added `SqliteCoreWorkflowDeviceTest#samplePhpProjectSqliteWorkflowAndMarketplaceBridgeWorkEndToEnd` and ran the backup-and-restore harness (`reports/runtime-testing/sqlite-tecno-api31-sample-project-e2e-2026-12-08.json`, regenerated with the fixed AndroidJUnitRunner `-4` parser): **10 passed / 5 skipped / 0 failed** (`numtests=15`, `16.489s`, PID `7059`, PSS `1,915–1,918 KiB`, `cpuTimeTicksDelta: 0`; `checks.instrumentation.status == "partial"`, `devices[0].status == "partial"`, `overall == "partial"`). The 5 skipped tests ended with `INSTRUMENTATION_STATUS_CODE: -4` (`AssumptionViolatedException` for non-SQLite cross-profile PHP/Bun/Python/network tests). All 10 executed SQLite tests genuinely passed, including `samplePhpProjectSqliteWorkflowAndMarketplaceBridgeWorkEndToEnd` (bundled `starter-php/index.php` via production-signed `top.linkora.runtime.php` (`16954b75...`) -> `linkora.sqlite` (`visits`, 2 rows) -> `SqliteRepository` + `top.linkora.runtime.sqlite` (`ade2f577...`) + verified backup + `MarketplaceRuntimeBridge` / `DatabaseProviderHub` / `catalog-v1.json`). Both `top.linkora.mobile.pccontrolqa` (`f94c2ba4...`) and `.test` (`b7dc6c70...`) were restored by exact hash; `top.linkora.mobile` (`649d7e91...`) was untouched.
  - **Audit gap noted (not silently ignored):** In `ProjectWorkspaceManager.kt`, when `panelSourceEnabled(ProjectKind.Php | ProjectKind.Node)` is `true`, `preparePhpLaunch()`/`prepareNodeLaunch()` execute in `files/{php,node}/projects/<hash>` while `sqliteWorkspaceDirectory()` points to `files/panel-projects/{php,node}` (starter and tree-URI projects match cleanly).
- **Latest TECNO LG7n framework QA closeout (2026-12-08):**
  - **Framework/config/report adapter fix (narrow scope):** Updated
    `scripts/runtime-device-test-config.json` (`profiles.sqlite.instrumentationClasses`
    now appends `top.linkora.mobile.runtime.SqliteCoreWorkflowDeviceTest#coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable`;
    all other runtime profiles unchanged), `scripts/run_runtime_device_tests.py`
    (mapped that method to `coreExecution`, prevented `corePhpServiceStartsApprovedRuntimePack`'s
    `not_applicable` skip from overwriting higher-priority `passed`/`failed`
    `coreExecution` results, and failed `checks["instrumentation"]` if any
    unmapped test fails), and `scripts/tests/test_runtime_device_tests.py` (added
    3 focused tests; `python3 scripts/runtime_build_config.py validate` PASS and
    `PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s scripts/tests -p 'test_*.py'`
    PASS: `113` tests, `1` skipped, `0` failures). No Core, Marketplace/UI,
    module-contract, `runtime-build-config.json`, or signing files were edited.
  - **Device QA execution & machine-readable report:**
    - Command: `ANDROID_HOME=/mnt/Storage/android-sdk python3 scripts/run_runtime_device_tests.py --profile sqlite --serial adb-0899237324000471-YlFOjM._adb-tls-connect._tcp --no-build --replace-and-restore --expected-device emulator-api31 --expected-device android-api35+ --output reports/runtime-testing/sqlite-tecno-api31-core-execution-2026-12-08.json`
    - Report: `reports/runtime-testing/sqlite-tecno-api31-core-execution-2026-12-08.json`
      (SHA-256 `350e1e4bdf2e4426e350061990a264b9b3b6b4989f1bc1f7fb7a9a09d77b4186`;
      all prior reports including `sqlite-tecno-api31-recheck-2026-12-08.json`
      preserved untouched).
    - **Runtime-model boundary (`code_free_runtime_pack`, distinct from `binder_module`):**
      Binder `discoveryAndHandshake` and `filesystemIsolation` are explicitly
      `not_applicable`; Core launches `libsqlite3_runtime.so` under the host UID.
    - **Physical device status — TECNO LG7n (`TECNO-LG7n`, Android 12 / API 31, `arm64-v8a`):**
      **PASS** (`devices[0].status == "passed"`, `failureCount: 0`,
      `incompleteChecks: []`, `completedTestCount: 14`, `OK (14 tests)` in
      `14.39s`): `apkInstallation`, `packDiscoveryAndIntegrity`,
      `officialPackTrust` (QA-build pin), `coreExecution`
      (`SqliteCoreWorkflowDeviceTest#coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable`),
      `execution`, `processLifecycle`, `filesystemAccess`, `persistence`,
      `resourceConsumption` (2 live child samples for PID `8725`, PSS
      `1,873–1,882 KiB`, CPU ticks delta `0`), and `instrumentation` all passed.
    - **Aggregate matrix status:** **PARTIAL** (`overall: "partial"`,
      `deviceValidation: "performed"`, `passedDevices: 1`, `failedDevices: 0`,
      `partialDevices: 0`, `untestedDevices: 2`) with `emulator-api31` and
      `android-api35+` recorded in `untestedMatrixTargets` as `untested`.
    - **Catalog trust distinction (blocker remains open):** `officialPackTrust`
      and `coreExecution` passed against the QA host build's `BuildConfig.DEBUG`
      catalog pin (`ade2f577...`, debug signer `a892cfea...`). Production
      `release` builds (`BuildConfig.DEBUG == false`) have empty SQLite catalog
      artifacts and trust only `RELEASE_SIGNER_SHA256` (`30938a07...`); SQLite
      remains debug-signed, unpublished, not listed in Marketplace, and not
      marked stable.
    - **Post-run restoration & safety check (verified):**
      - `top.linkora.mobile` (production): untouched (`versionCode=11`, `0.7.0`,
        `lastUpdateTime=2026-11-25 22:11:07`, SHA-256 `649d7e919bac4ec6e8fa955a1b154b2e531e9b530254687821e02e73f8697aab`).
      - `top.linkora.mobile.pccontrolqa` (isolated QA host): restored by harness
        to exact original APK SHA-256 `f94c2ba489ec54c163517979fcb60302adf95ccb18da69ed96a86861b9f72aeb`
        (debug signer `a892cfea...`, `versionCode=11`), app data preserved without clearing.
      - `top.linkora.runtime.sqlite`: left unchanged (`ade2f57750b7000e14ab1076b1c5eb6aa7200dfec90d96a733a27e8f4179ab41`,
        `versionCode=1`, `3.54.1-1`, debug signer `a892cfea...`).
      - `top.linkora.mobile.pccontrolqa.test`: left unchanged (`b7dc6c70a42806db8e83638ab264d6ef9a9e4bca441644f12c79d6d17beff5d8`).

- **Worktree & branch:** `/home/xinq/Projects/linkora-runtime-qa` on branch `codex/runtime-qa-2026-12-07` (pre-existing dirty Marketplace/Project files preserved; MariaDB explorer and remote MariaDB browser behavior preserved untouched; no production signing keys accessed; no Marketplace release registered; no production APK published).
- **Architecture decision:** Standalone SQLite uses the existing **code-free runtime-pack** model (`top.linkora.runtime.sqlite`, display name `"SQLite"`, `android:hasCode="false"`, zero Android components, protocol `1`) launched via Core's `RuntimePackManager.inspect(RuntimePacks.Sqlite)` + `SqliteCliExecutor`. No Binder module or Termux dependency.
- **Upstream source & provenance:** SQLite `3.54.1` official autoconf archive `https://www.sqlite.org/2026/sqlite-autoconf-3540100.tar.gz`, verified SHA3-256 `b6ced585c750916b1052667239a12c25a7ff34e7f06e1e6e01ecb0427657d9c4`. Compatibility patches: none. Public-domain notice packaged at `assets/licenses/sqlite-public-domain.txt`.
- **Target & binary hardening:** Reproducible ARM64 (`arm64-v8a`) build (`-ffile-prefix-map` + `-Wl,--build-id=none`), Android API 26, NDK `28.2.13676358`, PIE executable requesting `/system/bin/linker64`, `GNU_RELRO`, `BIND_NOW`, 16 KiB `LOAD` alignment (`0x4000`), Bionic-only `DT_NEEDED` (`libc.so`, `libm.so`, `libdl.so`), FTS5/R\*Tree/DBSTAT/math functions enabled, `SQLITE_OMIT_LOAD_EXTENSION=1`.
- **User-facing workflow implemented (2026-12-08):**
  1. **Core integration & verification:** Registered `RuntimePacks.Sqlite` (`displayName = "SQLite"`, `packageName = "top.linkora.runtime.sqlite"`), `RuntimePackCatalog.Sqlite` (QA-only verified candidate hash pins in `BuildConfig` under `buildTypes.qa`; production `release` keeps empty QA pins and zero unpublished download URLs), `RuntimePackViewModel`, `RuntimePackDownloadViewModel` (guards blank `downloadUrl` cleanly), and `<queries>` visibility in `app/src/main/AndroidManifest.xml`.
  2. **Project-scoped storage, execution & `.sql` import engine (`app/src/main/java/top/linkora/mobile/sqlite/`):**
     - `ProjectWorkspaceManager.sqliteWorkspaceDirectory(kind)`: non-destructive app-private workspace lookup scoped to each project kind (`panel-projects/<kind>`, `node/projects/<id>`, `php/projects/<id>`, or `sqlite/projects/static/<id>`).
     - `SqlitePathGuard`: enforces `.db`/`.sqlite`/`.sqlite3` relative paths inside project root; rejects `..`, absolute paths, `\\`, `:`, hidden/ignored directories, `-wal`/`-shm`/`-journal` sidecars, existing-DB overwrite on create, and symlinks at the project root, every ancestor directory, and the target file.
     - `SqliteQueryPolicy`: defaults to `ReadOnly` (single `SELECT`/`WITH`/`EXPLAIN`/`VALUES`/allow-listed read-only `PRAGMA`); always blocks CLI dot-commands (`.shell`, `.open`, `.output`, etc.), `ATTACH`, `DETACH`, `load_extension(...)`, and `VACUUM INTO`; bounds SQL length (8,192 chars) and write batch statements (20).
     - `SqliteSqlImporter` + `SqliteCliExecutor.executeScriptFile`: streams `.sql` dumps (up to 16 MB, 50,000 statements), respects SQLite quoting and `CREATE TRIGGER ... BEGIN ... END;` blocks, skips redundant `BEGIN`/`COMMIT`/`PRAGMA foreign_keys` wrappers from `sqlite3 .dump`, rejects dot-commands/`ATTACH`/`DETACH`/`load_extension`/`VACUUM INTO`/`PRAGMA writable_schema`/NUL bytes, and wraps optional table/view/trigger replacement + all statements inside one atomic `BEGIN IMMEDIATE; ... COMMIT;` transaction so any failure rolls back cleanly.
     - `SqliteCliExecutor`: always runs `-safe` (+ `-readonly` in read-only mode), `-batch -bail -json -cmd ".timeout ..."`, clean `TMPDIR`/`SQLITE_TMPDIR`/`HOME`, concurrency semaphore (2), hard timeout (8s local / 3.5s remote / 30s import), 128 KiB stdout & 16 KiB stderr caps, 100 rows / 32 columns / 180–240 cell-char caps, busy/locked error mapping, and forced subprocess destruction on timeout/cancellation.
  3. **Android UI (`SqliteExplorerScreen.kt`, `SqliteExplorerViewModel.kt`, `LinkoraApp.kt`, `MainActivity.kt`):**
     - Added `"SQLite"` action row on `CleanProjectScreen` (separate from MariaDB's `"Database"` row), `"SQLite"` entry in `RuntimeManagerScreen` and installed items, and dedicated `SqliteExplorerScreen` with truthful `Missing` / `Invalid` (untrusted) / `Incompatible` (unsupported) banners, project DB selector & creator, `Tables` / `SQL` tabs, `"Import .sql"` (SAF `OpenDocument` picker + confirmation dialog + optional `"Replace existing tables"` checkbox), read-only default with confirmation `AlertDialog` before enabling writes, `Cancel` button, and edge-to-edge `statusBarsPadding()` + `navigationBarsPadding()`.
  4. **Remote Server Management Panel (`PcControlTransportContract.kt`, `PcControlLanListener.kt`, `PcControlSqliteImporter.kt`, `PcControlSqliteHandler.kt`, `PcControlTransportController.kt`, `PcControlReadOnlySource.kt`, `pc-control/src/main/assets/panel/{app.js,app.css}`):**
     - Exposed 6 allow-listed `POST`-only panel routes (`/api/sqlite/{databases,create,tables,table,query,import}`) strictly over the existing LAN-only `PcControlLanListener` (`X-Linkora-Panel: 1` required -> `403 panel_origin` without) and signature-verified Binder `PcControlTransportController.handlePanel` (`sessionEnabled()` -> `403 panel_disabled` when off). Zero unauthenticated endpoints or new ports.
     - Enforces `confirmCreate: true` for DB creation, `confirmImport: true` for chunked `.sql` dump import (64 KB base64 chunks, up to 16 MB, optional atomic `replace`), read-only default (`allowWrite = false`), explicit `allowWrite: true && writeConfirmed: true` for writes (`403` otherwise), 36 KB response payload cap (below `MAX_RESPONSE_BYTES = 49_152`), relative paths only (no host path leakage), and audit logging.
     - Added `"SQLite"` runtime status in `/api/runtimes`, `"SQLite"` button on each project detail page, and a `MariaDB` / `SQLite` switcher in `#database` (defaulting to MariaDB so MariaDB UX is unchanged) with inline `"Import SQL dump"` UI.
- **Exact verification commands, artifacts & results (2026-12-08):**
  - Reproducible native build & APK verification:
    - Commands: `bash scripts/build-runtime-candidate.sh sqlite`, `LINKORA_SQLITE_RUNTIME_SHA256=6b2ba67d0e9ea8171ceefecab2a894c712a4954781cc7a53f0a6bb0b80254c5e bash scripts/verify-sqlite-runtime.sh`, `bash scripts/test-sqlite-runtime.sh`
    - Result: **PASS** (verified bit-for-bit reproducible across independent builds).
    - Embedded `lib/arm64-v8a/libsqlite3_runtime.so` SHA-256: `6b2ba67d0e9ea8171ceefecab2a894c712a4954781cc7a53f0a6bb0b80254c5e`.
    - Candidate APK `runtime-sqlite/build/outputs/apk/debug/runtime-sqlite-debug.apk` (1,989,651 bytes): SHA-256 `ade2f57750b7000e14ab1076b1c5eb6aa7200dfec90d96a733a27e8f4179ab41` (debug signer `a892cfeaaf6c5e2cdf1f80d4d522af3364fb23985d5bf456400ad9aa1a2c8ea2`).
  - Host unit tests, JS syntax, config validation & release compilation:
    - `node --check pc-control/src/main/assets/panel/app.js` -> **PASS** (`JS_SYNTAX_OK`).
    - `python3 scripts/runtime_build_config.py validate && PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s scripts/tests -p 'test_*.py'` -> **PASS** (110 tests, 1 skipped, 0 failures).
    - `./gradlew --no-daemon :pc-control-contract:testDebugUnitTest :pc-control:testQaUnitTest :app:testQaUnitTest :app:assembleQa :app:assembleQaAndroidTest :pc-control:assembleQa :app:compileReleaseKotlin :pc-control:compileReleaseKotlin` -> **PASS** (`pc-control-contract`: 90/90, `pc-control`: 43/43, `app`: 92/92 — covering `SqlitePathGuardTest`, `SqliteQueryPolicyTest`, `SqliteCliExecutorTest`, `SqliteSqlImporterTest`, `PcControlSqliteHandlerTest`, `SqliteRuntimePackContractTest`, and `PcControlLanListenerTest`).
    - Built QA APK hashes:
      - `app/build/outputs/apk/qa/app-qa.apk`: SHA-256 `41ad91102ae866deeef9cf890af2a2bcbd06a47340dee54493be5114a025eb0d`
      - `app/build/outputs/apk/androidTest/qa/app-qa-androidTest.apk`: SHA-256 `9bd9b8de8f432e8a62a46378576503b138b60b82b1e67458b0daccb54c9e1b9d`
      - `pc-control/build/outputs/apk/qa/pc-control-qa.apk`: SHA-256 `17c007e6452fe71084af04bd143c8a4b70694e1bfe87a6f719af93d8da3d576d`
  - Physical-device QA — **TECNO LG7n** (`TECNO-LG7n`, Android 12 / API 31, `arm64-v8a`, serial `adb-0899237324000471-YlFOjM._adb-tls-connect._tcp`; production `top.linkora.mobile` and real projects untouched; QA APKs left installed per user request to test on phone):
    - `adb shell am instrument -w -r -e class top.linkora.mobile.runtime.SqliteCoreWorkflowDeviceTest top.linkora.mobile.pccontrolqa.test/androidx.test.runner.AndroidJUnitRunner` -> **PASS** (`OK (2 tests)` in 2.848s: real `RuntimePackManager.inspect(RuntimePacks.Sqlite)` == `Ready`, real Core launch, DB create, CRUD/transactions/persistence, traversal & symlink rejection, and `PcControlTransportController.handlePanel` session auth + write confirmation + chunked `.sql` import + scoping).
    - `python3 scripts/run_runtime_device_tests.py --profile sqlite --serial adb-0899237324000471-YlFOjM._adb-tls-connect._tcp --no-build --keep-new-installs --output reports/runtime-testing/sqlite-workflow-tecno-api31-2026-12-08.json` -> Report `reports/runtime-testing/sqlite-workflow-tecno-api31-2026-12-08.json` (SHA-256 `21e92c97a9f04955bed49ae0ee3792298996ae6b9d4cdfb2ce50a688127e19d1`): **PASS** for `apkInstallation`, `packDiscoveryAndIntegrity`, `officialPackTrust` (Core trust inspection passed!), `execution`, `processLifecycle`, `filesystemAccess`, `persistence`, `resourceConsumption` (2 live samples, PID 9207, PSS 1,875 KiB, CPU ticks delta 0), `instrumentation` (13 tests, 0 failures).
    - Live LAN Server Management HTTP E2E against `http://192.168.100.70:47824`: **PASS** across DB browse/query AND live chunked `/api/sqlite/import` (`GET` -> `405`, missing header -> `403`, unconfirmed -> `403`, confirmed 2-chunk upload of `.sql` dump with `BEGIN TRANSACTION`/`CREATE TRIGGER`/`INSERT`/`COMMIT` -> `200`, verified both `posts` and trigger-populated `post_log` rows via `/api/sqlite/table`, plus MariaDB non-regression). Disposable DBs deleted afterward.
    - Live Android UI check on TECNO (`uiautomator dump` + `logcat`): verified `CleanProjectScreen` shows both MariaDB `"Database"` and `"SQLite"` rows, tapping `"SQLite"` opens `SqliteExplorerScreen` with verified pack Ready and clean system-bar insets (`'SQLite' bounds=[36,108][172,170]`), zero `AndroidRuntime:E` errors.
    - Prior upgrade-safety suite report preserved at `reports/runtime-testing/sqlite-tecno-api31-upgrade-2026-12-08.json` (`3.54.1-1 -> 3.54.1-2` + DB survival + downgrade refusal `2 -> 1`).
  - Live upstream monitor dry-run observation:
    - `sqlite.org/download.html` published **SQLite 3.55.0** on `2026-12-07` (SHA3-256 `21ba795069fe2197759d1622c281c299e1953c6640c327bc5604e2b0a8367a27`), blocked by `supportedSeries: "3.54"`.
- **Emulator QA:** **UNTESTED** for current APK hashes (no emulator run executed; prior API 31 TCG instrumentation timed out).
- **Remaining blockers before stable production release:**
  1. Production signing & official release publication: release-signed `top.linkora.runtime.sqlite` APK (`RELEASE_SIGNER_SHA256 = 30938a07...`), production archive/native/DEX SHA-256 pins in `RuntimePacks.kt` / `RuntimePackCatalog.kt`, hosted HTTPS release download URL on `x1n-Q/linkora-runtime-packs`, Marketplace catalog registration (`app/src/main/assets/marketplace/catalog-v1.json` with `capabilities: ["database.sqlite"]`), and adding `:runtime-sqlite:assembleRelease` / `sqlite` checks to `scripts/build-signed-release.sh` & `scripts/verify-release-artifacts.sh`. (The Marketplace runtime-id bridge defect in `LinkoraApp.kt` has been fixed via `MarketplaceRuntimeBridge.kt` + `MarketplaceRuntimeBridgeTest.kt`; Gradle Kotlin compilation/JVM unit test execution is deferred while Android SDK access is denied in this session.)
  2. Emulator coverage for current APK hashes and Android API 35+ / additional physical device matrix coverage.
  3. Policy decision on `sqlite.supportedSeries` (`"3.54"` vs `"3"` with `allowMinorUpgrade: true`) now that SQLite `3.55.0` is live on `sqlite.org/download.html`.
  4. Detailed release checklist recorded in `docs/marketplace-release-readiness-sqlite-python.md`.
- **Next action:** Stop after SQLite, present full release-readiness evidence and changed files for user review and approval before committing, pushing, releasing, or starting Python.

## Python

- Architecture decision: code-free runtime pack, matching the executable contract.
  The independently installed APK is a payload container with no Android code or
  components; Core launch/trust is not changed or claimed.
- Version: CPython 3.14.10, Python.org security release on the supported 3.14 series.
  Official source archive SHA-256:
  `de414a57119abef52784d8993e341d53aed635fc2b05c2607d9f98a2c5b72032`; its official
  Sigstore bundle SHA-256 is
  `9d7c82682555f5be998a41f90c52b96e8605ba96cab61590a8ee29ebdeb24b0e`. Reverification
  passed with pinned Sigstore CLI 4.6.0, identity `hugo@python.org`, issuer
  `https://github.com/login/oauth`.
- Upstream build procedure: verified CPython `Android/android.py`, separate host-build
  phase followed by `aarch64-linux-android`, NDK 27.3.13750724, ARM64/API 26, three
  concurrent compile jobs. All six Android cross-dependency archives were hash-pinned
  in `runtime-build-config.json`. No compatibility patch has been applied.
- Native cross-build: PASS. It produced an Android ARM64 PIE launcher (`python`, 7,072
  bytes), `libpython3.14.so` (27,794,616 bytes), and 68 shared native modules in the
  verified build cache under
  `$HOME/.cache/linkora-runtime-builds/python-3.14.10/cross-build/aarch64-linux-android`.
  Configure reports 36 built-in, 68 shared, 1 Android-API-26 N/A, and 9 unavailable
  optional modules (`_curses`, `_curses_panel`, `_dbm`, `_gdbm`, `_multiprocessing`,
  `_posixshmem`, `_tkinter`, `_uuid`, `readline`); zero failed imports during upstream
  configure checks. This is compilation evidence only, not Android execution.
- APK packaging and host regression: PASS through the canonical Python candidate
  pipeline. Rebuilt this turn with the verified cross-build cache via
  `LINKORA_SIGSTORE_BIN=/tmp/linkora-sigstore-4.6.0/bin/sigstore PYTHON_BUILD_JOBS=3
  bash scripts/build-runtime-candidate.sh python`. The APK at
  `runtime-python/build/outputs/apk/debug/runtime-python-debug.apk` is 13,056,527
  bytes, SHA-256
  `6723f32e0fde8b46422fb777cb6fab7aa80c16322f75762c830a7d524ceb6fbd`; its embedded
  ARM64 launcher SHA-256 is
  `fa861389220124b7783396e75776a065ad8061d7d6284b8685e01e67dd1c82b4`, and its
  stdlib ZIP SHA-256 is
  `455b7f97604405d64eb8921b1d97d192af17db802c75217bc3c8b0fc02c89f58`. The APK
  contains the stdlib archive, licenses and 60 ARM64 libraries; the verifier passed.
  Its Android debug signer digest is
  `a892cfeaaf6c5e2cdf1f80d4d522af3364fb23985d5bf456400ad9aa1a2c8ea2`; it is not a
  production-signed or published APK. The configured host regression command passed,
  including 5 build tests and 6 test-dependency tests. The native compile was a cache
  hit this turn, not a fresh compile. None of these results imply Android execution.
- Focused host tests: PASS, five tests for unsafe archive paths/links, no-overwrite
  extraction, deterministic asset generation and native payload selection. Source and
  all six dependency tarballs pass archive path/link validation.
- PyPI wheels and `pip`/venv are hash-locked; Flask/FastAPI offline dependency staging
  and real loopback smoke tests are implemented in the Android adapter but remain
  untested on device because the emulator cannot complete instrumentation.
- Emulator: UNTESTED for Python. Physical-device (TECNO LG7n) and API 35+ validation are also
  untested. In the 2026-12-08 session, executing Python physical-device QA on TECNO LG7n was
  blocked by explicit tool-permission denials on the Python verification, wheelhouse-staging,
  and SDK/cache commands (respected without retry or bypass).
- Independent v2 Binder module implementation (2026-12-08, see `docs/marketplace-release-readiness-sqlite-python.md`):
  Implemented `runtime-python` as an independently installed v2 Binder runtime module preserving
  package identity `top.linkora.runtime.python` (with isolated `.qa` buildType and
  `top.linkora.permission.BIND_MODULE_QA`), matching `runtime-openjdk`:
  - `build.gradle.kts` (root) keeps `kotlin-stdlib` for `:runtime-python`.
  - `runtime-python/build.gradle.kts` depends on `:module-contract`, declares `qa` buildType and
    `BuildConfig` pins (`PYTHON_VERSION`, `PYTHON_RUNTIME_ASSET`, `PYTHON_LAUNCHER_SHA256`,
    `PYTHON_ASSET_SHA256`, `LINKORA_MODULE_PERMISSION`).
  - `runtime-python/src/main/AndroidManifest.xml` exports `PythonRuntimeService`
    (`top.linkora.runtime.v2.BIND`, `permission="${linkoraModulePermission}"`,
    `top.linkora.provider.*` metadata) and `PythonRuntimeActivity` (`top.linkora.runtime.python.OPEN`).
  - Added `PythonProcessManager.kt` (real CPython `libpython_runtime.so` + `python-runtime.zip`
    extraction/SHA-256 verification/bounded script execution), `PythonRuntimeService.kt`
    (`ILinkoraRuntime.Stub()` with caller permission enforcement), and `PythonRuntimeActivity.kt`
    (standalone mobile UI, no remote server required).
  - Kept Python strictly out of Core `RuntimePacks`, `RuntimePackCatalog`, `RuntimePackViewModel`,
    and `app/src/main/AndroidManifest.xml` package allowlists.
  - Remaining blockers: Gradle compile/packaging (`:runtime-python:assembleQa` / `assembleDebug`)
    and updating `scripts/verify-python-runtime.sh` + `scripts/runtime-device-test-config.json`
    (deferred due to denied SDK/Python verification script targets in this session), TECNO LG7n
    physical-device QA, production signing (`30938a07...`), GitHub Release hosting, and
    `catalog-v1.json` registration. Python remains PARTIAL, unavailable/not listed in Marketplace,
    and not marked stable.
- Before the latest candidate run, the APK had been overwritten by a payload-free
  Gradle build. It was preserved at
  `/tmp/runtime-python-debug-no-payload-before-rebuild.apk`; the canonical candidate
  runner has since replaced the worktree output with the verified artifact above.

## PostgreSQL

- Implementation model: independent v2 Binder runtime, package
  `top.linkora.runtime.postgresql`, because the server owns supervised processes and
  persistent private state. No Core allowlist, module contract, signing identity or
  production package was changed.
- PostgreSQL 18.7 source archive SHA-256 verified from the official HTTPS sidecar:
  `441dfae4280cae3e0425e5f876f80559fb0731c140f1aae22b3e5a54d0411bfd`. This is a
  same-publisher checksum, not a detached signature. Archive member/path inspection
  passed. Bison 3.8.2 and Flex 2.6.4 host tools and NDK 28.2.13676358/API 26 were used.
- Compatibility patches and configured hashes:
  `postgresql-18.7-android-shm-open.patch` (`524fe2f9e5a9e5f3210bdc2bd6e36a8059b9dc4a1eceaf4f1b605497d7986e0e`)
  and `postgresql-18.7-android-runtime-paths.patch`
  (`adccd60e95c75954a5e6c9300f3b7df734e89bf70ff81ca5f309bbeb89c513c3`). The first
  selects PostgreSQL's supported SysV shared-memory path on Bionic; the second adapts
  runtime paths. Both patch hashes validate against `runtime-build-config.json`.
- Native compile: PASS for 37 ARM64/API 26 executables. ABI inspection corrected the
  gate to accept Android's AArch64 PIE `ET_DYN` with nonzero entry and
  `/system/bin/linker64`; `clusterdb` was a valid PIE, not a shared library.
- APK packaging: PASS. Debug APK
  `runtime-postgresql/build/outputs/apk/debug/runtime-postgresql-debug.apk` is about
  10.7 MB; QA host and instrumentation APKs also built. Native payload hash
  `5b7eac651c8692fd3f284b8106bb0e429cfc10e0dabdb0d4fa0ef5ddddfdf70c`; support
  archive hash `150a86736b783253ed4ba486cd6df3c6c17966ba9c683a116bd769e6634849c8`.
  The QA APK signing digest matches the QA host (`a892cfeaaf6c5e2cdf1f80d4d522af3364fb23985d5bf456400ad9aa1a2c8ea2`).
- Host regression: PASS through `bash scripts/test-postgresql-runtime.sh`; nine
  checks cover host-only listener, SCRAM auth, private persistent files, disabled
  automatic major upgrade, bounded output/extraction, QA signature permission,
  foreground activation and license notice. Static checks are not runtime execution.
- Android test source compiles. The test requests the QA signature permission in the
  instrumentation APK; PackageManager confirmed it granted
  `top.linkora.permission.BIND_MODULE_QA`. Earlier AndroidJUnit attempts either
  discovered zero tests or exposed and fixed missing Kotlin stdlib/test permission.
- The direct runner was attempted again on the SSD-backed API 31 AVD. One invocation
  started before Android boot completed and hit its 300-second host timeout without
  a result. A second invocation after `sys.boot_completed=1` caused ActivityManager to
  launch QA process 2963, but it failed to attach and was killed on the Android app
  start timeout; logcat showed repeated system/GMS/Phone ANRs. The run emitted no
  AndroidJUnit result and was cancelled. This is blocked device infrastructure, not
  a passing or failing PostgreSQL assertion. Machine report:
  `reports/runtime-testing/postgresql-emulator-api31-2026-12-07.json`.
  The test source covers service handshake/capability, startup, SCRAM denial, SQL
  transaction rollback, stop/restart and persistence, but none of those device
  assertions ran in this attempt.
- Current commands/evidence: `bash scripts/test-postgresql-runtime.sh` and
  `python3 scripts/runtime_build_config.py validate` both pass. For emulator QA, use
  `/mnt/linkora-emulator/android-sdk/platform-tools/adb` and
  `ANDROID_AVD_HOME=/mnt/linkora-emulator/avd`; the host has no `/dev/kvm` and QEMU
  TCG cold boot previously took about five minutes.
- Remaining: obtain a real AndroidJUnit result; verify actual database init/start,
  filesystem privacy, configurable port, auth, graceful stop/restart and persistence
  in the app sandbox. Emulator/network/process resource matrix, physical device, API
  35+, and Core runtime registry/launch remain untested. Candidate builds are not
  production releases. Do not promote the runtime while those criteria are open.

## Reconnaissance

- Initial Python reconnaissance found no runtime module. A code-free pack, verified
  CPython build, package, host regression and existing-framework device adapter now
  exist; Core project integration and all on-device execution remain unvalidated.
- Nginx 1.30.8 was source-verified with the pinned upstream detached-signature key,
  cross-compiled for ARM64/API 26, packaged as an independent code-free APK, and passed
  host source, package, proxy, private-log/redaction, graceful-reload, stop and restart
  regressions. AndroidTest source compiles; NGINX device execution remains untested.
- PostgreSQL: implementation, source pin, APK and host policy tests are now present;
  the Android runtime behavior remains unvalidated because the emulator process will
  not attach under software TCG.

## Valkey

- Architecture decision: standalone server/CLI executable is a code-free runtime
  pack candidate, not a Binder module. Package identity remains
  `top.linkora.runtime.valkey`; Core registration/trust and production installation
  are unchanged and unclaimed.
- Upstream source: Valkey 9.2.1 release, signed commit
  `d1a551720f5feb1a2ff5b9a7b5e22520ae77eeef`, tree
  `8c2c66205ac30e6ae7beb012276d1a4c89b6a0fc`; GitHub web-flow primary key
  fingerprint `968479A1AFF927E37D1A566BB5690EEEBB952194`. The locally generated
  commit archive SHA-256 is `632e1b59438c89bc872254d9c31556cc29a571eb21b76eb69a12c2cc152083a4`.
- Target: ARM64/API 26, NDK 28.2.13676358, standalone PIE with Android linker.
  The digest-pinned patch replaces unsupported Bionic pthread cancellation with
  cooperative IO-thread shutdown, disables the crash-time fast memory scan on
  Android, and avoids glibc-only process title symbols. Android links `libm`,
  `libdl`, pthread; it does not link Linux-only `librt`.
- Native compile: PASS through `scripts/build-runtime-candidate.sh valkey`. Source release and commit signatures were verified using
  GitHub's API and then locally with GPG against the pinned fingerprint. ARM64
  payload SHA-256 `c8ecc8670fdc2e404c794b4416566705ecd38875b1f8d0f6273467a06367c182`
  (3,419,904 bytes).
- APK packaging and verification: PASS through the isolated shared candidate pipeline. Candidate
  `runtime-valkey/build/outputs/apk/debug/LinkoraValkeyCandidate-debug.apk`,
  SHA-256 `81b52b72de71bb47e7387bafd7a29944ae58c01db33077e7550490943af4dfc8`.
  Verifier checked package/version, signature, `hasCode=false`, no components,
  ARM64 PIE/linker, notice and exact payload bytes. The package remains local-debug
  signed and is not a production/Core-trusted release.
- Host regression: PASS after correcting the test to inspect `NOAUTH` text rather
  than rely on valkey-cli's exit code for RESP error replies. It checks authenticated
  access, IPv4 loopback binding, CRUD/hash, expiry, AOF persistence across restart,
  maxmemory/noeviction and host RSS. Host RSS is not Android resource evidence.
- Shared pipeline integration: PASS. Version, APK identity, signed commit/tree, archive
  hash, NDK/API/ABI, compatibility patch digest, isolated Gradle project, verifier and
  regression command are sourced from `runtime-build-config.json`. Candidate payloads
  stage in a per-run temporary root; package identity remains
  `top.linkora.runtime.valkey`. The standalone Gradle project is not added to Core's
  root Gradle project list.
- ADB adapter: added a `valkey` profile to the existing code-free-pack runner.
  Instrumentation covers generated-password authentication, loopback CRUD/expiry, AOF
  persistence across restart, process lifecycle, private-directory writes and
  noeviction memory limits. Package visibility is QA-only in
  `app/src/qa/AndroidManifest.xml`. `:app:compileQaAndroidTestKotlin` passes; this is
  test-source compilation only.
- Emulator and physical-device execution: UNTESTED. No Android process lifecycle,
  sandbox, on-device persistence or resource results are claimed. API 31 emulator
  remains TCG-limited; the TECNO test is deferred because original isolated QA-host
  restoration was previously held by Play Protect. Do not replace or clear that
  package until restoration can be safely verified. Production signing/registration,
  Core trust, API 35+ and low-memory coverage remain outstanding.
- Keep this runtime PARTIAL and scheduled updates disabled until Android execution
  and release trust criteria are satisfied.

## Go

- Architecture decision: a code-free runtime-pack candidate demonstrates an
  Android-compatible Go-produced executable. It is not an on-device Go compiler,
  JAR-like interpreter, or arbitrary-project runner. Core registration/trust and
  package identity changes are outside this task; package remains
  `top.linkora.runtime.go`.
- Existing candidate pins Go 1.27.4 source archive SHA-256
  `73cfb8571aec0c01177687db87163d46aa20e9779672772891aa17654d9a6099` and
  Linux/AMD64 host toolchain SHA-256
  `7226736c2339719cda28fbf3a54d71aa63bcefe376e98cef00034268dab24840`. Both
  match the official Go downloads listing. Central-config, isolated-payload,
  release-monitor, shared runner, CI manual choice, and device-test integration
  are implemented. Scheduled monitoring stays disabled while unvalidated.
- Target: Android ARM64/API 26, CGO disabled. The build cross-compiles a fixed
  Go `net/http` compatibility sample; it does not compile user projects on-device.
  API 26 minimum compatibility still requires Android runtime evidence.
- Full shared candidate pipeline passed on 2026-12-07. Go cross-compilation created
  an ARM64 PIE using Android's `/system/bin/linker64`; APK packaging produced
  `runtime-go/build/outputs/apk/debug/LinkoraGoRuntime-debug.apk`. The verifier
  confirmed package `top.linkora.runtime.go`, code-free manifest/no components,
  payload and license bytes. APK SHA-256:
  `c96892daaccb5711bd1295f409abbbdfe647c84aa9b5f057853fb4a70e10e937`; payload
  SHA-256: `c4c7118d13bc83d44bb814e78e9120854254e1294b63a4fabf765609f7209c38`.
  Official source SHA-256 is
  `73cfb8571aec0c01177687db87163d46aa20e9779672772891aa17654d9a6099`; official
  Linux/AMD64 host toolchain SHA-256 is
  `7226736c2339719cda28fbf3a54d71aa63bcefe376e98cef00034268dab24840`.
- Host regression passed unit tests, loopback `/healthz` and `/version`, POST
  rejection, file logging, and graceful SIGTERM. `:app:compileQaAndroidTestKotlin`
  passed. These are separate from Android execution; no device assertions ran.
- Android emulator, physical device, filesystem/lifecycle/resource behavior,
  package discovery, Core execution/trust and API 35+ remain untested. Keep Go
  release scheduling disabled until complete validation.
- Live Go release-monitor `--mode manual --dry-run` returned `status=current` for
  1.27.4 in supported series 1.27, verified official source and Linux/AMD64
  toolchain digests, reported the 2026-11-10 security release notes, and changed
  no manifest files.

## OpenJDK

- Status: PARTIAL. The existing independent Binder runtime module and its
  package identity `top.linkora.runtime.openjdk` are preserved. Candidate source
  is OpenJDK 17.0.21.1, pinned to commit/tree and archive SHA-256 in
  `runtime-build-config.json`; the community Android recipe and Temurin boot JDK
  are also digest-pinned. The upstream GA tag is unsigned, so no tag signature is
  claimed.
- The shared candidate runner, APK module, JAR lifecycle, persistent private JAR
  store, QA APK and Android integration test already exist. No Core allowlist,
  module contract, Marketplace/UI or production signing change is in scope.
- Configure exposed that the recipe classifies Android as Linux and requests
  Linux ALSA. A host ALSA package is not an Android solution. The new post-recipe
  compatibility patch identifies the Android target triplet, disables only the
  Linux ALSA hardware/MIDI backend, retains the `libjsound` JNI layer and Java
  Sound APIs, and keeps standard Linux ALSA settings unchanged. Device audio is
  not claimed; hardware audio/MIDI providers are intentionally unavailable until
  an Android-native backend exists.
- Candidate build and regression gates now require the Java Sound JNI library and
  API classes to remain in the image, reject unresolved ALSA symbols or
  `libasound.so`, and verify compatibility patch digests. The complete shared
  candidate pipeline passed: native image build, production and isolated QA APK
  packaging, APK verification and OpenJDK host regression (4 tests).
- First TECNO LG7n Android 12/API 31 device run installed the isolated runtime and
  exercised the real Binder module. Discovery/handshake, execute/status, lifecycle
  rebind and private-filesystem isolation passed; resource sampling collected two
  process samples (90,067-93,608 KiB PSS). Capability-inapplicable SQLite,
  snapshot-persistence and network tests were skipped. The instrumentation run
  failed because the cached QA AndroidTest APK was stale and lacked
  `OpenJdkRuntimeDeviceTest`, despite the class being present in source and fresh
  Gradle intermediates. `scripts/run_runtime_device_tests.py` now inspects every
  configured test class in the APK DEX files before any device package is changed;
  its 37 device-runner unit tests verify both missing-class rejection and multidex
  acceptance. The rebuilt `:app:assembleQaAndroidTest` task passed, as did all 11
  runtime-build-config tests, and the rebuilt APK passes this class preflight; the
  physical run has not yet been repeated.
- Automatic restoration of the pre-existing isolated QA host APK was blocked by
  Google Play Protect. A persistent backup is at
  `/mnt/linkora-emulator/runtime-build-cache/qa-host-backups/top.linkora.mobile.pccontrolqa.apk`
  (SHA-256 `c53e5455ae7a773c00ba07018cf40ec7c6cc524271c55bb9ca642d9f17ed4a44`);
  the runner's original temp backup is also retained at
  `/tmp/linkora-runtime-device-backup-tc628xk9/top.linkora.mobile.pccontrolqa.apk`.
  the QA candidate is currently installed and the report records the cleanup
  failure at `reports/runtime-testing/openjdk-tecno-api31-2026-12-07.json`. No
  production package was touched. Do not call physical validation passed until the
  original APK is restored and the rebuilt instrumentation run completes.
- Emulator, other physical devices, low-memory behavior and API 35+ remain
  untested. The pinned OpenJDK source tag is unsigned; integrity is based on
  commit/tree checks plus the verified archive digest. No candidate has been
  promoted or published.

## Bun

- Status: PARTIAL. Architecture is a code-free runtime pack using the existing
  executable adapter; package identity is `top.linkora.runtime.bun`. No module
  contract, Core, Marketplace/UI, or production signing changes were made. Do not
  substitute Node.js.
- Upstream release: Bun 1.4.5, tag commit
  `a7733435cf40429e3b35c36072769df2052b80f1`. The official upstream artifact's
  signature and checksum were verified against the pinned Robobun key fingerprint
  `F3DCC08A8572C0749B3E18888EAB4D40A7B22B59`. This verifies artifact provenance;
  Linkora did not compile Bun from source. The selected artifact supports Android
  API 28+ and ARM64 through Android's native bridge.
- The official source build configuration defines `abi=android`, maps it to
  `aarch64-linux-android`, and documents an NDK cross-build path (NDK r27c/API 28).
  That upstream capability is not a Linkora source-build result or an upstream
  Android support commitment. The verified prebuilt artifact was packaged and
  exercised without claiming a source build.
- Official references: [Bun 1.4.5 release](https://github.com/oven-sh/bun/releases/tag/bun-v1.4.5),
  [tagged build configuration](https://github.com/oven-sh/bun/blob/bun-v1.4.5/scripts/build/config.ts),
  [build image/toolchain pins](https://github.com/oven-sh/bun/blob/bun-v1.4.5/scripts/build/ci-images/spec.ts).
  A 2026 upstream Android-support request was closed as not planned; source-level
  Android targeting is not an upstream support commitment.
- Shared candidate pipeline: PASS. Config validation and APK packaging/verification
  passed; the verifier checked identity, native payload digest, license data, ABI
  and package structure. Candidate APK:
  `runtime-bun/build/outputs/apk/debug/LinkoraBunRuntime-debug.apk`, 55,084,469
  bytes, SHA-256
  `29d1f7ad519ef1b376bd94a9c9775033954f9196eaf0c70295ff618348cbc689`. Embedded
  Bun payload SHA-256:
  `1a0f8ebfc8c348bc3b9b00b515fd2247f9974dcf21b4337fbcd214fef595864e`.
  Native source compilation is `not_performed`, not passed.
- Host tests: PASS, 105 runtime-script unit tests (one skipped) and the Bun pack
  regression. QA instrumentation Kotlin sources compiled successfully.
- API 31 emulator report:
  `reports/runtime-testing/bun-emulator-api31-focused-2026-12-07.json`. Seven
  focused AndroidJUnit tests passed: pack integrity, version/execution, process
  stop/restart, host-private filesystem read/write, persistence across child
  process restart, IPv4 loopback serving, and JavaScript plus TypeScript execution.
  Instrumentation reported `OK (7 tests)`. Resource sampling completed (peak
  sampled PSS 134,636 KiB; CPU delta 3,360 process ticks across observed
  instrumentation intervals, not operation-only CPU). The overall device status is
  intentionally `partial`: `officialPackTrust` was not run and actual Core pack
  discovery/launch (`coreExecution`) is untested. This is emulator-only validation;
  physical-device and API 35+ results are untested. Cleanup restored the original
  isolated QA-host APK by hash and removed the temporary test-host install; the Bun
  runtime APK remains in the read-only AVD overlay.
- Remains open: validate Core's official catalog trust/install/launch path under
  separate authorization; determine licensing obligations for the prebuilt artifact
  before any release; test API 35+ and physical Android devices. No release or
  publication occurred. Do not describe this candidate as source-compiled or
  production-ready.

## Deno

- Status: IN_PROGRESS, feasibility gate only. No Deno package, build configuration,
  compatibility patch or candidate artifact has been added. Proposed model is a
  code-free runtime pack; Core, module contract and Marketplace/UI changes remain
  out of scope.
- Backlog version is Deno 2.9.8. The signed upstream commit
  `fe7ed012d92c642fd8e5607ac5a45d517538b5c5` and tree
  `ad29daf52a8c383f8f6d564979d2056c760471a5` were locally verified with GPG
  against GitHub web-flow primary fingerprint
  `968479A1AFF927E37D1A566BB5690EEEBB952194`; fetched key SHA-256 is
  `6e8af687f60cf3f403151c8fb1b26e95e6f9e424ca60cc8f3787bd4466a3ef84`.
  `Cargo.lock` SHA-256 is
  `36aab78913808a9fb2e5a3a3a27a74a1a1045011133f28beaac6eabf57fc9895`.
  The pinned `rust-toolchain.toml` selects Rust 1.95.0; Cargo.lock pins V8 crate
  150.4.0 (V8 15.0.245.2). Rust 1.95.0 and the `aarch64-linux-android` Rust
  standard library are installed without changing the user's default toolchain.
- Upstream supports Rust's `aarch64-linux-android` target and rusty_v8 150.4.0
  documents cross-building Android ARM64 with `V8_FROM_SOURCE=1`; its signed
  official release assets contain no Android prebuilt V8 archive. Deno release
  installation targets do not list Android, so a complete Deno CLI build and
  runtime behavior are not upstream-supported claims. The Deno source archive
  lists Linux/macOS/Windows builds only. The Deno tag also pins gitlinks for test
  suites and `tools/lzld`; these must remain pinned if included in a build.
- Constraints on this host: 4 CPU cores, 13 GiB physical RAM (8.6 GiB available at
  inspection). `/mnt/Storage` had 31 GiB free before it became unavailable; the
  system filesystem now has only about 6.2 GiB free. The pinned Rust toolchain is
  installed and the accessible Android NDK is 27.1.12297006. The upstream
  `rusty_v8` Android build path provisions NDK r26c and builds V8 from source.
  Deno's contributor guidance recommends at least 16 GiB for WSL builds. No Deno or
  V8 compile has been started; avoid risking disk exhaustion or displacing existing
  runtime caches.
- Key unproven points: Deno CLI cross-compilation/snapshot generation, API 26
  compatibility, Bionic dependencies, V8 JIT execution under app sandbox rules,
  permission semantics, network/filesystem behavior, and a full license/notice
  inventory. Determine whether a bounded rusty_v8-only source-build probe is safe
  before attempting the full CLI. Do not use community prebuilt Termux artifacts or
  introduce a Termux dependency.
- Upstream references: [Deno 2.9.8 release](https://github.com/denoland/deno/releases/tag/v2.9.8),
  [pinned Deno Rust toolchain](https://github.com/denoland/deno/blob/v2.9.8/rust-toolchain.toml),
  [Deno source build requirements](https://github.com/denoland/deno/blob/v2.9.8/.github/CONTRIBUTING.md),
  [rusty_v8 Android source-build instructions](https://github.com/denoland/rusty_v8/tree/v150.4.0),
  [rusty_v8 v150.4.0 release assets](https://github.com/denoland/rusty_v8/releases/tag/v150.4.0),
  and [Rust Android targets](https://doc.rust-lang.org/nightly/rustc/platform-support/android.html).
  The read-only research subagent made no file changes.
- Next: restore a healthy read/write mount at `/mnt/Storage` before any large Deno
  source build; do not place V8/Cargo build output on the nearly-full system disk.
  Then estimate the bounded V8-source footprint, attempt an ARM64/API 26 V8 smoke
  build if storage and memory permit, and continue to the Deno CLI/package/regression
  stages through the shared pipeline. Until then, keep Deno unvalidated.

## Change Log

- Updated goal read completely on 2026-12-07; the ordered source is
  `/home/xinq/Downloads/Instruction for codex/LINKORA_RUNTIME_GOAL (2).md`.
- SSD state as confirmed by the user: `/dev/sdc2` NTFS metadata repaired, stale
  `dirty` flag cleared, mounted read/write at `/mnt/Storage`, existing files intact.
  SDK and read-only AVD are on this mount.
- PostgreSQL API 31 AndroidJUnit remains unvalidated; TCG booted, but ActivityManager
  could not attach the QA package process. No KVM/VMX/SVM is exposed by this host.
- Current QA is emulator-only at the user's direction because the TECNO is
  unavailable. Do not touch the phone or change its sleep/power settings.
- OpenJDK 17.0.21.1 passed native image, production/QA APK packaging and verification,
  and four host regression tests. TECNO instrumentation validated Binder discovery,
  execution, lifecycle rebind, filesystem isolation and resource sampling, but one
  configured test class was absent from a stale cached test APK. Added a pre-install
  DEX class check, rebuilt the test APK and verified the configured classes; rerun is
  pending manual Play Protect approval to restore the original QA host APK. The first
  attempt's report is retained and accurately records the failed instrumentation and
  incomplete cleanup.
- Valkey 9.2.1 passed the shared ARM64/API26 candidate pipeline, APK verification,
  host regression and AndroidTest source compilation. Device tests and Core release
  trust remain unvalidated; candidate remains PARTIAL and unpublished.
- Go was the most recently completed P1 candidate before OpenJDK. Initial audit found a standalone candidate but no
  central manifest entry, shared-runner support, CI choice, or Android test profile.
  Those integrations are now in place. The fixed sample is not an on-device
  development toolchain; device execution, package discovery, Core trust, API 35+
  and low-memory behavior remain unvalidated. The stock Go linker has no
  `-androidversion` option; API 26 describes the APK minimum and build target, not
  a linker flag. OpenJDK is now in candidate implementation; its build stages are
  still pending.
- Preserved all unrelated dirty and untracked files; no reset/clean/checkout was used.
- No production signing, release, push, merge or deployment performed.
- Bun 1.4.5: signed/checksummed upstream artifact verification, code-free APK package,
  host tests and 7 focused API 31 emulator checks passed. Source compilation was
  not performed; the framework report remains partial because official Core trust
  and actual Core launch were not tested. Machine report:
  `reports/runtime-testing/bun-emulator-api31-focused-2026-12-07.json`.
- Deno 2.9.8 is the active final backlog item. Its tag signature is verified, but
  source compilation has not started: there is no Android binary, its pinned V8
  dependency has no Android release archive, and the SSD needed for a bounded
  source build is currently unmounted with NTFS metadata errors. No Deno runtime
  validation has been attempted.
- The no-write NTFS check confirmed `$MFTMirr` mismatches (records 0 and 3) and
  could not remount. No metadata repair was attempted. The API 31 emulator was
  shut down cleanly after Bun QA; ADB currently lists only the TECNO, which was not
  operated. Local validation after the latest progress-doc edits passed:
  runtime-build-config validation and 105 script unit tests (one skipped).
- Deno 2.9.8 release commit/tree and Cargo.lock were pinned locally; the GitHub
  web-flow signature verified. Rust 1.95.0 Android target was installed. No Deno or
  V8 source compile has started while storage/memory footprint is assessed.
- 2026-12-08 SQLite3 lead-engineer QA & CI closeout (`/home/xinq/Projects/linkora-runtime-qa`,
  branch `codex/runtime-qa-2026-12-07`): fixed `verify-sqlite-runtime.sh` default APK path
  and strengthened ELF/APK hardening checks; expanded host & Android SQLite CLI tests
  (WAL/CRUD/DELETE/COMMIT/ROLLBACK, FTS5/R\*Tree/math/dbstat, disabled `load_extension`,
  interactive stdin SQL, `-safe` `.shell` refusal); fixed the resource-sampling phase-alignment
  window in `CodeFreeRuntimePackDeviceTest.kt` (11.5s lifecycle hold); completed TECNO LG7n
  (Android 12/API 31, ARM64) physical-device QA against exact APK SHA-256 `49e57663efca...`
  (`reports/runtime-testing/sqlite-tecno-api31-2026-12-08.json`) and in-place upgrade safety
  + DB preservation + downgrade-guard QA (`reports/runtime-testing/sqlite-tecno-api31-upgrade-2026-12-08.json`)
  with zero failures, deterministic multi-sample PSS + CPU delta, and clean teardown.
  Integrated SQLite3 upstream-update automation with GitHub workflows (`runtime-candidate.yml`,
  `runtime-release-monitor.yml`, `CODEOWNERS`), fixed `runtime_ci_report.py` SHA3-256 support
  and `runtime_ci_select.py` per-runtime script + scheduled-monitor matrix selection, and
  verified 110 Python unit tests (1 skipped). Preserved all unrelated dirty files; no Core,
  Marketplace/UI, signing, commit, push, merge, or publish actions performed. Observed SQLite
  `3.55.0` published on `sqlite.org` (`2026-12-07`), blocked by `supportedSeries: "3.54"`.
  Stopped after SQLite3 pending user approval before Python.
- 2026-12-08 Optional Database Management Experience — Increment 1 (SQLite + existing MariaDB):
  - **Mobile Database Hub & Navigation:** Added passive top-level `Databases` entry via
    `CleanAppBar` (`Icons.Rounded.Storage`) and compact `CleanDatabaseEntryCard` on
    `CleanProjectsScreen` -> `CleanRoute.DatabaseHub` (`DatabaseHubScreen.kt`,
    `DatabaseProviderHub.kt`), keeping `CleanBottomNavigation` at 4 uncluttered tabs on
    small screens. Opening the Database Hub never auto-starts a database server, worker,
    listener, or remote endpoint, and never auto-installs a module. Shows provider controls
    only for installed, verified, ready providers (`SQLite`, `MariaDB`), shows `Invalid` /
    `Incompatible` packs only as diagnostics, explains all distinct database models
    (`SQLite` project file, `MariaDB`/`PostgreSQL` relational servers, `Valkey` key-value
    server, and why PHP/Node client libraries are separate), and recommends only `Official` /
    `Reviewed` published compatible Marketplace database modules (filtering out unstable
    `Community` QA candidates such as `PostgreSQL Runtime (QA)`).
  - **SQLite Consistent Online Backup/Restore & Binary `.db` Import:** Added SQLite native
    `.backup` / `.restore` + `-safe -readonly PRAGMA integrity_check` in `SqliteCliExecutor.kt`
    and `SqliteRepository.kt` (no raw active `.db` file copying, no manual `-wal`/`-shm`
    deletion). Supported verified `.db`/`.sqlite`/`.sqlite3` binary imports (up to 32 MB) and
    `.sql` dump imports (up to 16 MB) on both mobile (`SqliteExplorerViewModel.kt`,
    `SqliteExplorerScreen.kt`) and remote panel (`PcControlSqliteImporter.kt`,
    `PcControlSqliteHandler.kt`, `PANEL_SQLITE_BACKUPS` / `/api/sqlite/backups`, `app.js`).
    Overwriting an existing SQLite database requires explicit confirmation, saves and
    verifies a recoverable backup inside `<projectRoot>/.linkora/sqlite-backups` first, and
    restores cleanly via `.restore`.
  - **MariaDB Additive-Only Import:** Added mobile SAF `.sql` import to
    `DatabaseExplorerViewModel.kt` + `DatabaseExplorerScreen.kt` (with edge-to-edge system
    bar insets) and disabled MariaDB `replace = true` across `PcControlDatabaseImporter.kt`,
    `PcControlTransportController.kt` (fail-fast `400 panel_database_import_replace_disabled`),
    and remote panel `app.js` until a complete verified MariaDB backup/restore workflow exists.
  - **Remote Panel Security & Auth Audit:** Verified all new/updated endpoints
    (`/api/sqlite/backups`, `/api/sqlite/import`, `/api/database/import`) enforce `POST`-only
    + `X-Linkora-Panel: 1` (CSRF/origin check in `PcControlLanListener`), Binder caller
    signature + package + `PC_CONTROL_PERMISSION` enforcement (`PcControlBrokerService` /
    `PcControlCallerInspector`), and server-side `sessionEnabled()` (`403 panel_disabled`),
    plus read-only query defaults and explicit write/overwrite/restore confirmation flags.
    Documented platform limitation: `X-Linkora-Panel: 1` alone is not client authentication;
    while Server Management is enabled on the phone, any browser on the same private LAN
    reaching the phone's dashboard port can invoke panel routes without a separate browser
    login/HMAC session.
  - **Host & Compile Verification (PASS):**
    - `node --check pc-control/src/main/assets/panel/app.js`: PASS
    - `python3 scripts/runtime_build_config.py validate` & `unittest discover -s scripts/tests`:
      PASS (`110` tests, 1 skipped)
    - `./gradlew --no-daemon :pc-control-contract:testDebugUnitTest :pc-control:testQaUnitTest :app:testQaUnitTest :app:assembleQa :app:assembleQaAndroidTest :pc-control:assembleQa :app:compileReleaseKotlin :pc-control:compileReleaseKotlin`:
      PASS (`90` contract + `44` pc-control + `98` app = `232` JVM tests, 0 failures, 0 skipped;
      release Kotlin compilation PASS).
  - **Final QA APK Hashes:**
    - `app/build/outputs/apk/qa/app-qa.apk`:
      `2a3d8add79d4bb8ba109980d8eda954552295f48819c20464683cc61384e2d57`
    - `pc-control/build/outputs/apk/qa/pc-control-qa.apk`:
      `739f0bc8c82d8d88f4fd664e016f23aa0a40ce51a0502984033a4b2c6a95e660`
    - `app/build/outputs/apk/androidTest/qa/app-qa-androidTest.apk`:
      `b9ecdc98a593c9b6a72436c578d0eeab19960dc9887e7a415ed6c3638ef2025a`
    - `runtime-sqlite/build/outputs/apk/debug/runtime-sqlite-debug.apk`:
      `ade2f57750b7000e14ab1076b1c5eb6aa7200dfec90d96a733a27e8f4179ab41`
  - **Physical-Device QA — TECNO LG7n (Android 12 / API 31, ARM64, serial `adb-0899237324000471-YlFOjM._adb-tls-connect._tcp`) (PASS):**
    - `SqliteCoreWorkflowDeviceTest`: PASS (`OK (2 tests)`, `5.089s`), covering verified Core
      pack launch, WAL `.backup` -> binary `.db` overwrite -> `integrity_check` -> `.restore`
      via `PANEL_SQLITE_BACKUPS` restoring original WAL rows, MariaDB `replace=true` `400`
      rejection, session disable `403`, and path traversal `400`.
    - Live mobile UI (`uiautomator` + `logcat`): PASS — verified 4-tab bottom navigation,
      `Databases` card & app-bar icon, `DatabaseHubScreen` (SQLite + MariaDB ready cards,
      no unstable Community QA PostgreSQL suggestion, `Database types in Linkora`), and
      `SqliteExplorerScreen` with zero crashes.
    - Live LAN HTTP E2E (`http://192.168.100.70:47824`): PASS — verified updated `/app.js`,
      `/api/sqlite/backups` `GET -> 405` & missing header `-> 403`, `/api/database/import`
      `replace=true -> 400`, full live binary `.db` overwrite + verified WAL backup +
      restore returning original WAL rows, and full cleanup of disposable files/backups.
    - Production `top.linkora.mobile` and all stable runtime packages remained untouched.
  - **Emulator QA:** UNTESTED for this increment (no emulator was booted or tested).
  - **Git / Release State:** No `git commit`, `push`, `merge`, Marketplace registration, or
    production release performed. Next action: user review & approval before committing or
    starting any browser-session LAN auth hardening / next database provider increment.
- 2026-12-08 Pre-commit security & recovery hardening fixes:
  - **Finding 1 — Per-client LAN Panel Pairing & Session Auth:**
    - Added pure-JVM pairing & bearer session engine (`PcControlPanelAuth.kt`), contract routes
      (`PANEL_AUTH_STATUS`, `PANEL_AUTH_PAIR`, `PANEL_AUTH_LOGOUT`), relay bearer forwarding
      (`PcControlLanListener.kt`), hashed-token durable session storage & revocation
      (`PcControlTransportStore.kt`), mandatory session enforcement on every non-auth panel API
      route in `PcControlTransportController.handlePanel(...)`, phone-side pairing code generator
      & per-session revocation UI (`PcControlSettingsScreen`, `PcControlSettingsViewModel.kt`),
      and browser pairing gate + `Authorization: Bearer` header + Sign Out (`panel/app.js`).
    - Listener remains strictly private RFC1918 LAN IPv4 only (`192.168.100.70:47824`), preserving
      phone-side enable/disable (`403 panel_disabled`), signed Binder IPC checks, and `POST` +
      `X-Linkora-Panel: 1` guards.
  - **Finding 2 — `SqliteRepository.importDatabaseFile()` Verified Recovery & Dual-Error Preservation:**
    - Added `SqliteImportRecoveryException` (preserving `importError`, `recoveryError`, `backupName`,
      `recoveredAndVerified`, and `addSuppressed(recoveryError)`).
    - Rollback now runs BOTH SQLite `.restore` from the verified backup AND `-safe -readonly PRAGMA integrity_check`;
      if either fails, both the import error and recovery error are preserved and reported without
      claiming the original database is intact.
  - **Host & Compile Verification (PASS):**
    - `node --check pc-control/src/main/assets/panel/app.js`: PASS
    - `./gradlew --no-daemon :pc-control-contract:testDebugUnitTest :pc-control:testQaUnitTest :app:testQaUnitTest :app:assembleQa :app:assembleQaAndroidTest :pc-control:assembleQa :app:compileReleaseKotlin :pc-control:compileReleaseKotlin`:
      PASS (`93` contract + `45` pc-control + `100` app = `238` JVM tests, 0 failures, 0 skipped;
      release Kotlin compilation PASS).
  - **Final QA APK Hashes:**
    - `app/build/outputs/apk/qa/app-qa.apk`:
      `4dd0378fb4bc85c3e6faeb0324354594cdd173a4fd6251a16adc8d2617529b4c`
    - `pc-control/build/outputs/apk/qa/pc-control-qa.apk`:
      `ca45925e46ca71a030ccfd1ea133ee0531ddc456f5fcd019cc57a6c9d6509610`
    - `app/build/outputs/apk/androidTest/qa/app-qa-androidTest.apk`:
      `e568a2ff617c1d79b5e84fa3be4b88c28a64b6b96149698516de9ffe90ee90de`
  - **Physical-Device QA — TECNO LG7n (Android 12 / API 31, ARM64, serial `adb-0899237324000471-YlFOjM._adb-tls-connect._tcp`) (PASS):**
    - `SqliteCoreWorkflowDeviceTest`: PASS (`OK (2 tests)`, `6.089s`), covering disabled session `403`,
      missing/invalid/expired/revoked sessions `401`, single-use pairing code exchange, authenticated
      SQLite WAL backup/overwrite/restore, and MariaDB `replace=true` `400`.
    - Direct `curl` + Phone UI E2E against `http://192.168.100.70:47824` (bound private LAN IP only):
      PASS — missing token (`X-Linkora-Panel: 1` only) → `401 panel_auth_required` on all 6 database
      routes; invalid token → `401 panel_session_invalid`; phone UI generated one-time code `DHDP-H6UF`;
      wrong code → `403 panel_pairing_invalid`; real code → `200` + `sessionToken`; replay → `403 panel_pairing_closed`;
      authenticated `curl` succeeded on SQLite create/write/read/backups; `/api/auth/logout` revoked
      session and immediate subsequent `curl` returned `401 panel_session_revoked` on all database routes;
      disposable DB cleaned up; zero crashes in `logcat`; production `top.linkora.mobile` untouched.
  - **Emulator QA:** UNTESTED (no emulator was booted or tested).
  - **Git / Release State:** No `git commit`, `push`, `merge`, or publish performed.
- 2026-12-08 Remaining LAN Panel Security Findings (TLS in transit + Atomic Pairing Redemption):
  - **Finding 1 — Encrypted HTTPS/TLS 1.2/1.3 Transport + User-Verifiable Identity + Revocation on Identity Change:**
    - Added platform JCA/JSSE ECDSA P-256 (`secp256r1`) + `SHA256withECDSA` RFC 5280 X.509 v3
      certificate generator with IPv4 SAN matching the bound LAN IP, PKCS#12 persistence helpers,
      SHA-256 fingerprint formatting (`AA:BB:CC:...`), and pinned client verifier (`PcControlTls.kt`).
    - Persisted the extension's TLS identity in app-private storage (`panel-tls.p12`) protected by
      an AndroidKeyStore AES-GCM sealed passphrase (`PcControlTlsIdentityStore.kt`).
    - Updated `PcControlHttpServer.kt` to bind `SSLServerSocket` restricted strictly to `TLSv1.3`
      and `TLSv1.2`, run `SSLSocket.startHandshake()` before reading any HTTP bytes (immediately
      rejecting plaintext HTTP), and send `Strict-Transport-Security: max-age=31536000`.
    - Updated `PcControlLanListener.kt` and `PcControlLanService.kt` to require TLS material (fail
      closed without HTTP fallback), report `tlsFingerprint` in `PcControlRelay.ListenerState`,
      support `ACTION_ROTATE_TLS` (via signature-protected `PcControlActivationActivity`), and
      carry the active TLS fingerprint + bearer token in every `PanelAuthHeader.encodeRelayEnvelope(...)`.
    - Updated `PcControlTransportStore.kt` and `PcControlTransportController.kt` to bind every
      `PcControlPanelSession` to `tlsFingerprint`, reject any panel request lacking a valid TLS
      fingerprint (`403 panel_tls_required`) or mismatched fingerprint (`403 panel_tls_mismatch`),
      and immediately revoke all panel sessions, rotate `transportId`, and close any pairing window
      when a new TLS identity is observed (`handleListenerState` / `rotateTlsIdentity`).
    - Updated phone UI (`PcControlSettingsViewModel.kt`, `MainActivity.kt`, `LinkoraApp.kt`) to
      display the `https://` dashboard URL, full SHA-256 TLS certificate fingerprint, verification
      instructions, and a `"Rotate TLS certificate"` control. Updated browser pairing gate
      (`pc-control/src/main/assets/panel/app.js`) to refuse non-HTTPS origins and require explicit
      user confirmation that the browser's certificate SHA-256 fingerprint matches the phone screen
      before enabling pairing.
    - **Trust model note:** Public WebPKI CAs cannot issue certificates for private RFC1918 LAN
      IPs (`192.168.x.x`). Security relies on platform TLS 1.2/1.3 encryption plus out-of-band
      SHA-256 certificate fingerprint verification against the phone screen before pairing (TOFU
      with explicit fingerprint verification + automatic session revocation if the certificate
      changes).
  - **Finding 2 — Atomic Synchronized Pairing-Code Redemption:**
    - Replaced multi-step `PcControlPanelSessionAuthenticator.pair(...)` with
      `PcControlPanelSessionAuthenticator.redeemAtomically(...)` + `PanelPairingTransaction`,
      implemented inside a single `synchronized(lock)` block in
      `PcControlTransportStore.redeemPanelPairingCode(...)` that validates the window, accounts for
      failed attempts, performs constant-time comparison (`PcControlCrypto.constantTimeEquals`),
      hashes the new 256-bit bearer token with SHA-256, and commits BOTH the new session and removal
      of all `KEY_PAIRING_*` keys in one `SharedPreferences.Editor.commit()`.
  - **Host & Compile Verification (PASS):**
    - `node --check pc-control/src/main/assets/panel/app.js`: PASS
    - `./gradlew :pc-control-contract:testDebugUnitTest :pc-control:testQaUnitTest :app:testQaUnitTest :pc-control-contract:compileReleaseKotlin :pc-control:compileReleaseKotlin :app:compileReleaseKotlin --console=plain`:
      PASS (`97` contract + `47` pc-control + `100` app = `244` JVM tests, 0 failures, 0 skipped;
      including 24-thread concurrent redemption test, real RFC1918 TLS 1.2/1.3 socket tests in
      `PcControlTlsTest` and `PcControlLanListenerTest`, wrong-pin rejection, plain-HTTP handshake
      rejection with zero broker invocations, and TLS rotation session revocation; Release Kotlin
      compilation PASS).
    - `./gradlew :app:assembleQa :app:assembleQaAndroidTest :pc-control:assembleQa --console=plain`: PASS.
  - **Built QA APK Hashes:**
    - `app/build/outputs/apk/qa/app-qa.apk`:
      `dcad8f20960dc5a7c69e7c4dfe633a9c5e2efc077fea2093c57276109bf5e4a2`
    - `pc-control/build/outputs/apk/qa/pc-control-qa.apk`:
      `31e9198ec4ab46f611107138d8890552ebfb21d8aed871ff09290d423c59606f`
    - `app/build/outputs/apk/androidTest/qa/app-qa-androidTest.apk`:
      `ace1cca8854930b1ab88f0f2cc4f0b6b4c392bbcc8874c0ec98e555a7911ac98`
  - **Physical-Device QA — TECNO LG7n (Android 12 / API 31, ARM64, serial `adb-0899237324000471-YlFOjM._adb-tls-connect._tcp`, LAN IP `192.168.100.69:47824`) (PASS):**
    - `SqliteCoreWorkflowDeviceTest`: PASS (`OK (2 tests)`, `8.509s`) — verified plain-HTTP/missing-TLS
      rejection (`403 panel_tls_required`) across auth + all database routes, 8-thread concurrent
      pairing redemption on real Android `PcControlTransportStore` (exact 1 `200`, 7 `403 panel_pairing_closed`),
      TLS identity rotation immediately revoking active sessions (`401 panel_session_revoked`,
      `403 panel_tls_mismatch`, `panelSessions().isEmpty()`), SQLite WAL `.backup`/`.restore` +
      `integrity_check`, MariaDB `replace=true` `400`, path traversal `400`, and expired/revoked
      sessions `401`.
    - Live HTTPS / Plain-HTTP / Fingerprint Verification / Rotation E2E on `https://192.168.100.69:47824`: PASS
      - `/proc/net/tcp6` confirmed listener bound strictly to private LAN IPv4 `192.168.100.69:47824`
        (`FFFF00004564A8C0:BAD0`, never wildcard `0.0.0.0`).
      - Plain HTTP `curl http://192.168.100.69:47824/api/auth/pair` and `/api/sqlite/databases`
        both failed at the TLS handshake layer (`curl` exit `52: Empty reply from server`).
      - `openssl s_client` negotiated `TLSv1.3` (`TLS_AES_256_GCM_SHA384`) with X.509 IPv4 SAN
        `IP Address:192.168.100.69` and SHA-256 fingerprint
        `4B:A9:E9:7F:59:F8:D5:2B:9D:03:2A:FE:14:AD:93:FF:86:05:5C:B4:B5:0B:C7:EE:C8:F9:7C:C9:A6:C0:DD:D2`
        matching the phone UI (`PcControlSettingsScreen`) character-for-character.
      - Pinned `curl --cacert` (no `-k`/`--insecure`) verified `Strict-Transport-Security: max-age=31536000`,
        missing token `401 panel_auth_required`, invalid token `401 panel_session_invalid`, wrong
        code `403 panel_pairing_invalid`, **6 concurrent `curl` requests** racing phone-generated
        code `MH48-MJ6R` yielding **1 `200`** + **5 `403 panel_pairing_closed`**, and authenticated
        SQLite create/write/read (`qa_tls_live.db`, `[["1","https-ok"]]`).
      - Tapping **Rotate TLS certificate** on phone UI generated a new certificate with SHA-256
        fingerprint `9A:F7:8A:D4:72:A6:1F:D6:79:A8:47:69:1D:3D:CE:62:B3:8D:2D:39:40:63:F7:F1:F1:1B:3B:E6:81:99:97:FA`
        matching the updated phone UI (`Active panel sessions (0)`), caused old `--cacert` pin to
        fail TLS verification (`curl` exit `60`), and caused the pre-rotation bearer token to return
        `401 panel_session_revoked` immediately on `/api/sqlite/databases` and `/api/sqlite/query`.
      - Cleaned up disposable `qa_tls_live.db`, confirmed zero crashes in `logcat`, and confirmed
        production `top.linkora.mobile` and all stable runtime packages remained untouched.
  - **Emulator QA:** **UNTESTED** (no Android Emulator AVDs configured on host).
  - **Git / Release State:** No `git commit`, `push`, `merge`, or publish performed.
- 2026-12-08 Configurable Server Management Security Controls (Require browser pairing + Use HTTPS):
  - **Controls & Defaults:** Added separate **Require browser pairing** and **Use HTTPS** switches
    in `PcControlSettingsScreen` (both enabled by default, persisted in `PcControlTransportStore`
    and synchronized to the extension via `ACTION_APPLY_TRANSPORT_MODE` + `PcControlRelay.TransportPolicy`
    reply on `transportState`). Neither setting is ever silently downgraded after an error.
  - **Confirmation Warnings & Persistent Banners:**
    - Disabling **Require browser pairing** requires confirming a dedicated dialog explaining that
      any device on the same LAN can access the panel without a paired session and that existing
      sessions/pairing codes will be revoked.
    - Disabling **Use HTTPS** requires confirming a separate dialog explaining that panel traffic
      (including pairing codes and session tokens when pairing is enabled) can be observed or
      altered on the network, that the listener restarts on `http://`, and that active sessions and
      pairing codes will be revoked.
    - Persistent warning cards/banners stay visible in both the phone settings screen and at the
      top of every browser panel view (before database or project controls) while either protection
      is off. Plain HTTP is never labeled secure and never displays a TLS fingerprint or Rotate TLS
      button.
  - **Session Binding & Revocation:** Changing either setting atomically revokes all active panel
    sessions, rotates `transportId`, and closes open pairing codes. Sessions are bound to
    `transportScheme` (`https` vs `http`), so HTTP-paired sessions cannot authenticate on HTTPS and
    vice versa. All per-route checks (`sessionEnabled`, `POST` + `X-Linkora-Panel: 1`, explicit
    create/write/import/overwrite/restore confirmations, path traversal rejection, and LAN-only
    binding) remain enforced in all four mode combinations.
  - **Host & Compile Verification (PASS):**
    - `node --check pc-control/src/main/assets/panel/app.js`: PASS
    - `./gradlew :pc-control-contract:testDebugUnitTest :pc-control:testQaUnitTest :app:testQaUnitTest :pc-control-contract:compileReleaseKotlin :pc-control:compileReleaseKotlin :app:compileReleaseKotlin :app:assembleQa :app:assembleQaAndroidTest :pc-control:assembleQa --console=plain`:
      PASS (`99` contract + `48` pc-control + `100` app = `247` JVM tests, 0 failures, 0 skipped;
      release Kotlin compilation PASS).
  - **Built QA APK Hashes:**
    - `app/build/outputs/apk/qa/app-qa.apk`:
      `b14dfca5141a7228fa39facaef9b0b24dbb52aabc1c3ee3e52504215486c726a`
    - `pc-control/build/outputs/apk/qa/pc-control-qa.apk`:
      `4cab2a533285faafbabae0e6c384a8407471f228626389aaa86d95895c7c64c9`
    - `app/build/outputs/apk/androidTest/qa/app-qa-androidTest.apk`:
      `94c7566a9310ccdca18856dd8e03869aec1ecf68992fa3b984fbb474fc259743`
  - **Physical-Device QA — TECNO LG7n (Android 12 / API 31, ARM64, serial `adb-0899237324000471-YlFOjM._adb-tls-connect._tcp`, LAN IP `192.168.100.69:47824`) (PASS):**
    - `SqliteCoreWorkflowDeviceTest`: PASS (`OK (3 tests)`, `9.894s`), including
      `panelSecurityModesCoverAllFourCombinationsWarningsPersistenceAndRevocation` covering all 4
      combinations, persistence across fresh stores, warning payloads, session revocation across
      mode switches, and preserved per-route authorization & confirmation checks.
    - Live UI + Network E2E across all 4 modes on `192.168.100.69:47824`: PASS
      - Verified **Disable browser pairing?** confirmation dialog, **Combo 2 (`HTTPS ON + Pairing OFF`)**
        rejecting plain HTTP (`curl` exit `52`) while allowing pinned HTTPS unpaired reads (`200`)
        with explicit confirmation still enforced (`403 panel_sqlite_policy`) and persistent LAN warning.
      - Verified **Disable HTTPS encryption?** confirmation dialog, listener restart onto `http://`,
        persistent dual warnings on phone UI with no TLS fingerprint shown, and **Combo 4 (`HTTPS OFF + Pairing OFF`)**
        serving `/api/auth/status` (`httpsEnabled=false`, `pairingRequired=false`, `tlsFingerprint=""`,
        2 explicit warnings) and `/api/sqlite/databases` (`200`) while path traversal returned `400`.
      - Verified **Combo 3 (`HTTPS OFF + Pairing ON`)** returning explicit session-token HTTP warning
        and `401 panel_auth_required` without token.
      - Restored default **Combo 1 (`HTTPS ON + Pairing ON`)**, verified listener restarted on TLS 1.3
        (`https://192.168.100.69:47824`), plain HTTP immediately failed again (`curl` exit `52`),
        warnings cleared, disposable `qa_tls_live.db` removed, zero crashes in `logcat`, and
        production `top.linkora.mobile` untouched.
  - **Emulator QA:** **UNTESTED** (no Android Emulator AVDs configured on host).
  - **Git / Release State:** No `git commit`, `push`, `merge`, or publish performed.
- 2026-12-08 Crash-Safe Security-Mode Persistence Fix (`PcControlTransportStore`):
  - **Root Cause Fixed:** Previously `PcControlTransportStore.setRequireBrowserPairing()` and
    `setUseHttps()` persisted the boolean setting in one `SharedPreferences.Editor.commit()`, then
    performed separate commits to revoke panel sessions, rotate `transportId`, and clear pairing
    window keys (ignoring commit failures). A process crash between writes could allow toggling
    back to re-validate an old session or pairing code.
  - **Crash-Safe Single-Commit Implementation:**
    - `PcControlTransportStore.setRequireBrowserPairing()` and `setUseHttps()` now seal a fresh
      `transportId` before mutating preferences (failing closed with `false` and zero commits if
      sealing fails) and apply the new setting, stale `KEY_LISTENER_TLS_FINGERPRINT = ""` clearing
      (when `!useHttps`), revocation of all stored panel sessions, new sealed `transportId` + IV,
      and removal of all 5 `KEY_PAIRING_*` keys in **one** durable `SharedPreferences.Editor.commit()`.
    - `revokePanelSessionsAndRotateTransport()` and `updateListenerStateAndDetectTlsChange()`
      likewise commit invalidation atomically and return `false` if sealing or durable persistence fails.
    - `PcControlTransportController.rotateTlsIdentity()` and `PcControlSettingsViewModel.setUseHttps()`
      now check durable commit success before emitting audit events or dispatching
      `ACTION_APPLY_TRANSPORT_MODE`, and `PcControlSettingsViewModel.refresh()` keeps UI state accurate
      on failure.
  - **Host & Compile Verification (PASS):**
    - Focused tests: `./gradlew :app:testQaUnitTest --tests "top.linkora.mobile.pccontrol.PcControlTransportStoreTest" --console=plain` -> PASS (`5/5` tests).
    - Full host suites + release compile + QA APKs:
      `./gradlew :pc-control-contract:testDebugUnitTest :pc-control:testQaUnitTest :app:testQaUnitTest :pc-control-contract:compileReleaseKotlin :pc-control:compileReleaseKotlin :app:compileReleaseKotlin :app:assembleQa :app:assembleQaAndroidTest :pc-control:assembleQa --console=plain` ->
      PASS (`99` contract + `48` pc-control + `105` app = `252` JVM tests, 0 failures, 0 errors, 0 skipped;
      Release Kotlin compilation PASS).
  - **Built QA APK Hashes:**
    - `app/build/outputs/apk/qa/app-qa.apk`:
      `f94c2ba489ec54c163517979fcb60302adf95ccb18da69ed96a86861b9f72aeb`
    - `pc-control/build/outputs/apk/qa/pc-control-qa.apk`:
      `4cab2a533285faafbabae0e6c384a8407471f228626389aaa86d95895c7c64c9`
    - `app/build/outputs/apk/androidTest/qa/app-qa-androidTest.apk`:
      `b7dc6c70a42806db8e83638ab264d6ef9a9e4bca441644f12c79d6d17beff5d8`
  - **Physical-Device QA — TECNO LG7n (Android 12 / API 31, ARM64, serial `adb-0899237324000471-YlFOjM._adb-tls-connect._tcp`, isolated `top.linkora.mobile.pccontrolqa`) (PASS):**
    - `SqliteCoreWorkflowDeviceTest`: PASS (`OK (4 tests)`, `10.45s`), including new
      `securityModeToggleOffAndBackOnAcrossRestartNeverRevalidatesOldSessionOrPairingCode` verifying
      both `requirePairing` and `useHttps` toggle off -> fresh `PcControlTransportController` -> back on
      against real Android `SharedPreferences` + `AndroidKeyStore`, confirming old sessions return
      `401 panel_session_revoked`, old pairing codes return `403 panel_pairing_closed`, and stale TLS
      fingerprint is cleared.
    - Confirmed zero fatal crashes in `logcat` and production `top.linkora.mobile` (`versionCode=11`,
      `versionName=0.7.0`, `lastUpdateTime=2026-11-25 22:11:07`) completely untouched.
  - **Emulator QA:** **UNTESTED** (no Android Emulator AVDs configured on host).
  - **Git / Release State:** No `git commit`, `push`, `merge`, or publish performed.
- 2026-12-08 SQLite Device-Test Adapter `coreExecution` Fix & TECNO LG7n QA Recheck:
  - Fixed narrow framework/config/report gap in `scripts/runtime-device-test-config.json`,
    `scripts/run_runtime_device_tests.py`, and `scripts/tests/test_runtime_device_tests.py`
    to include `SqliteCoreWorkflowDeviceTest#coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable`
    in the `sqlite` profile only, map it to `coreExecution` without allowing
    `corePhpServiceStartsApprovedRuntimePack`'s `not_applicable` skip to overwrite a
    higher-priority `passed`/`failed` result, and fail `checks["instrumentation"]` on any
    unmapped failing instrumentation test. Preserved all baseline dirty edits; no Core,
    Marketplace/UI, contract, `runtime-build-config.json`, or signing edits.
  - Host validation & unit tests: `python3 scripts/runtime_build_config.py validate` PASS;
    `scripts/tests/test_runtime_device_tests.py` PASS (`42/42`); full `scripts/tests`
    suite PASS (`113` tests, `1` skipped, `0` failures).
  - Executed existing backup/restore harness on TECNO LG7n (`adb-0899237324000471-YlFOjM._adb-tls-connect._tcp`,
    Android 12 / API 31, `arm64-v8a`), producing new report
    `reports/runtime-testing/sqlite-tecno-api31-core-execution-2026-12-08.json`
    (SHA-256 `350e1e4bdf2e4426e350061990a264b9b3b6b4989f1bc1f7fb7a9a09d77b4186`):
    - Device status (TECNO LG7n, `code_free_runtime_pack`): **PASS** (`14/14` instrumentation
      tests including QA-pinned `officialPackTrust` and `coreExecution`, 2 live child
      samples for PID `8725`, PSS `1,873–1,882 KiB`, CPU ticks delta `0`).
    - Aggregate matrix status: **PARTIAL** (`overall: "partial"`, `deviceValidation: "performed"`,
      `passedDevices: 1`, `untestedDevices: 2`: `emulator-api31` and `android-api35+` untested).
    - Post-run verification confirmed `top.linkora.mobile.pccontrolqa` restored to original
      APK SHA-256 `f94c2ba4...` with app data intact, `top.linkora.runtime.sqlite` (`ade2f577...`)
      and test APK (`b7dc6c70...`) unchanged, and production `top.linkora.mobile` (`649d7e91...`,
      `lastUpdateTime=2026-11-25 22:11:07`) untouched.
    - Production release signing, production `RuntimePackCatalog` pins, Marketplace catalog
      listing, emulator coverage, and Android API 35+ coverage remain open blockers; SQLite
      remains **PARTIAL**, unpublished, and not marked stable.
- 2026-12-08 SQLite & Python Marketplace Release-Readiness Audit (`docs/marketplace-release-readiness-sqlite-python.md`):
  - Audited `MarketplaceCatalog.kt`, `MarketplaceViewModel.kt`, `MarketplacePackageVerifier.kt`,
    `MarketplaceScreen.kt`, `DatabaseProviderHub.kt`, `LinkoraApp.kt`, `RuntimePacks.kt`,
    `RuntimePackCatalog.kt`, `build.gradle.kts`, `scripts/build-signed-release.sh`, and
    `scripts/verify-release-artifacts.sh`.
  - Identified concrete pre-publication code/script gaps for SQLite: `LinkoraApp.kt#marketplaceRuntimeId()`
    omits `runtimePackState.sqlite` (which would disable Marketplace install once listed), and
    `scripts/build-signed-release.sh` / `scripts/verify-release-artifacts.sh` omit `sqlite` (and `python`).
  - Identified Python's remaining gates: physical-device QA on TECNO LG7n (blocked in this session
    by explicit tool-permission denials on Python APK verification, wheelhouse staging, and SDK/cache
    commands — respected without bypass), Core runtime-pack & Marketplace registration (missing
    `RuntimePacks.Python`, `RuntimePackCatalog.Python`, `app/src/main/AndroidManifest.xml` `<queries>`,
    and `LinkoraApp.kt` wiring), plus production signing (`30938a07...`) and GitHub Release hosting.
  - Neither SQLite nor Python is listed in `app/src/main/assets/marketplace/catalog-v1.json` or marked stable.
- 2026-12-08 SQLite Marketplace Runtime-Bridge Fix & Python Binder Architecture Boundary:
  - Fixed SQLite Marketplace runtime-id/state bridge in `app/src/main/java/top/linkora/mobile/marketplace/MarketplaceRuntimeBridge.kt`,
    delegated `marketplaceInstalledItems`, `marketplaceInstallableIds`, and `marketplaceRuntimeId`
    in `app/src/main/java/top/linkora/mobile/ui/LinkoraApp.kt`, and added `"sqlite"` icon matching
    in `app/src/main/java/top/linkora/mobile/ui/marketplace/MarketplaceScreen.kt`. Added focused
    unit tests in `app/src/test/java/top/linkora/mobile/marketplace/MarketplaceRuntimeBridgeTest.kt`
    and host contract tests in `scripts/tests/test_runtime_device_tests.py`.
  - Kept Python strictly out of Core `RuntimePacks`, `RuntimePackCatalog`, `RuntimePackViewModel`,
    and `app/src/main/AndroidManifest.xml` `<queries>`; documented the exact v2 Binder discovery
    mismatch (`runtime-python/src/main/AndroidManifest.xml` currently has `hasCode="false"` and no
    `top.linkora.runtime.v2.BIND` service) and left Python clearly unavailable / not listed.
  - Permitted host checks passed (`python3 scripts/runtime_build_config.py validate` PASS;
    `104` permitted host unit tests in `scripts/tests/` PASS, `1` skipped, `0` failures). Gradle
    Kotlin compilation / JVM unit tests were not executed because Android SDK paths were denied
    in this session. Neither SQLite nor Python is listed in `catalog-v1.json` or marked stable.
- 2026-12-08 `runtime-python` Independent v2 Binder Module Implementation:
  - Implemented `runtime-python` using the established v2 Binder contract (`ILinkoraRuntime`,
    `top.linkora.runtime.v2.BIND`, `top.linkora.provider.*` metadata, `qa` buildType with
    `BIND_MODULE_QA`) in `build.gradle.kts`, `runtime-python/build.gradle.kts`,
    `runtime-python/src/main/AndroidManifest.xml`, `PythonProcessManager.kt`,
    `PythonRuntimeService.kt`, and `PythonRuntimeActivity.kt`.
  - Added host contract test `test_runtime_python_implements_v2_binder_contract_and_preserves_identity`
    in `scripts/tests/test_runtime_device_tests.py`. Permitted host checks passed
    (`python3 scripts/runtime_build_config.py validate` PASS; `105` permitted host unit tests
    PASS, `1` skipped, `0` failures).
  - Blocked/deferred in this session due to prior tool-permission denials: Gradle compilation /
    APK rebuild (`:runtime-python:assembleQa`, `:app:testQaUnitTest`), updating
    `scripts/verify-python-runtime.sh` / `scripts/test-python-runtime.sh`, and TECNO LG7n
    physical-device QA. Neither SQLite nor Python is listed in `catalog-v1.json` or marked stable.
- 2026-12-08 Marketplace QA APK rebuild and Python release-gate completion:
  - Freshly executed `./gradlew --no-daemon --rerun-tasks :app:testRuntimeQaUnitTest`: **109 tests,
    0 failures, 0 errors, 0 skipped**.
  - Freshly built `:app:assembleRuntimeQa`, `:app:assembleRuntimeQaAndroidTest`, and
    `:runtime-python:assembleRuntimeQa`: **BUILD SUCCESSFUL**. Inspected the packaged catalog in
    `app-runtimeQa.apk`; both SQLite 3.54.1 (Core code-free pack, contract 1) and Python 3.14.10-1
    (independent Binder module, contract 2) are published QA entries with the expected prerelease
    URLs and pinned APK hashes. This is a local QA app artifact, not a shipped Linkora app update.
  - Added `scripts/verify-python-release-artifact.sh` and wired it into
    `scripts/verify-release-artifacts.sh`. It checks the Python APK's exact Marketplace hash and
    size, production signer, version/package/ABI and Binder contract, then validates the embedded
    launcher, stdlib, native libraries and notices through the existing Python verifier.
    `scripts/verify-python-release-artifact.sh` **PASS** against the `runtime-packs-v0.7.1` APK:
    12,995,079 bytes, SHA-256 `7f476094...d52e56`, signer
    `30938a07...40c222d`, 60 native libraries, API 26+.
  - Updated `scripts/build-signed-release.sh` to source-verify/build CPython into an isolated
    temporary payload and separately assemble `:runtime-python:assembleRelease`; other runtime
    payload-root behavior is unchanged. The production signing build was **not run** and no
    artifact was published by this change.
  - `python3 scripts/runtime_build_config.py validate` **PASS**; full `scripts/tests/` suite
    **124 tests, 1 skipped, 0 failures**; the new release-artifact pin/wiring guard has 3 tests;
    `bash -n` on the touched release scripts **PASS**.
  - Open GitHub candidate run `48063765450` remains in progress: selector, Bun, Go and Nginx pass;
    Node is building; Python and SQLite CI candidate jobs have not run yet. Android API 35+ and
    emulator remain untested. PR #1 is open and the release-monitor schedule is inactive until
    its workflow is merged into the default branch.
  - Latest `/home/xinq/Android/Sdk/platform-tools/adb devices -l` found no attached device. The
    rebuilt app APK therefore has host build/catalog evidence only; its Marketplace screen has
    not been installed or visually checked on the TECNO in this continuation. Earlier TECNO
    Python/SQLite runtime suites are separate evidence and remain recorded as such.
- 2026-12-08 latest Marketplace QA build and TECNO Python revalidation:
  - Re-ran `./gradlew --no-daemon --rerun-tasks :app:testRuntimeQaUnitTest`: **110 tests passed,
    0 failures, 0 errors, 0 skipped**. Rebuilt `:app:assembleRuntimeQa` and
    `:app:assembleRuntimeQaAndroidTest`: **BUILD SUCCESSFUL**. App QA APK SHA-256
    `4e896e006a673b90c7cb65ef5dcd65e7c76683f7844156dae6cb94219e437190`; instrumentation APK
    SHA-256 `fa7dc784c68daf40810c4d3a55c3e701b5b168565c1389138466201db270c2c5`. The embedded APK
    catalog contains both pinned QA prereleases and keeps SQLite as a Core pack and Python as a
    separate Binder module. This is not a shipped Linkora app update.
  - Initial `--no-build` Python device attempt exposed a stale/incomplete local `runtimeQa` APK:
    Binder tests passed but three Python functional tests failed because the launcher and payload
    were absent. Report: `reports/runtime-testing/python-tecno-api31-marketplace-qa-2026-12-08.json`.
    The APK was not accepted as validation.
  - Re-ran with the full candidate builder, verified CPython cache on `/mnt/Storage`, fresh QA
    APK packaging and regression checks. Native candidate build, debug/QA/device-QA APK packaging,
    verifier and host regressions all passed. TECNO LG7n / Android 12 / API 31 then passed **7/7**
    Python Binder tests (discovery, handshake, execution, filesystem isolation, process lifecycle,
    standard library/user scripts, loopback HTTP, persistence and resource sampling). Report:
    `reports/runtime-testing/python-tecno-api31-full-build-qa-2026-12-08.json`. The temporary
    `.runtimeqa` host/module/test packages were removed by the runner; production app and the
    existing SQLite package were untouched.
  - The existing `top.linkora.runtime.sqlite` install is the debug QA artifact
    (`ade2f57750b7000e14ab1076b1c5eb6aa7200dfec90d96a733a27e8f4179ab41`), not the published
    production-signed APK. It was preserved because replacing across signers risks its private
    data. The latest app APK was exercised for Python integration but its SQLite Marketplace/Core
    install flow was not revalidated on device. Emulator and API 35+ remain untested.
  - Runtime-update automation remains in open PR #1 and is not active on `main`. Candidate run
    `48063765450` has passed selector, Bun, Go and Nginx; Node is still running, and SQLite/Python
    jobs have not yet run. No automatic merge or production publication occurred.
  - Added `requiredApkEntries` preflight to `scripts/run_runtime_device_tests.py` and configured
    Python to require a non-empty Android launcher and stdlib ZIP. This prevents `--no-build` from
    installing a stale/incomplete APK and only discovering the missing payload during tests.
    Focused device-runner tests: **51 passed**; full `scripts/tests/` suite after the change:
    **126 tests, 1 skipped, 0 failures**. Runtime build config validation and whitespace checks
    passed.
- 2026-12-08 latest SQLite Marketplace/Core device validation:
  - Updated the SQLite instrumentation profile to select only the ten applicable pack/Core
    methods, avoiding unrelated Bun/Python/network assumptions that previously inflated the
    skipped-test count. Corrected an obsolete assertion that required SQLite to be non-installable
    even though the pinned hosted artifact is now present in the QA Marketplace catalog.
  - Rebuilt `:app:assembleRuntimeQaAndroidTest` successfully. TECNO LG7n / Android 12 / API 31
    completed **10/10 applicable tests, 0 skipped, 0 failed**. This includes the `starter-php`
    sample project workflow, catalog parsing, Marketplace bridge installability, Core pack
    integrity/launch, SQL operations, filesystem access, persistence and lifecycle. Machine
    report: `reports/runtime-testing/sqlite-tecno-api31-marketplace-runtimeqa-filtered-2026-12-08.json`.
  - Host `:app:testRuntimeQaUnitTest`: **110 tests passed**. Full `scripts/tests/`: **126 tests,
    1 skipped, 0 failures**. The production-signed SQLite release APK was not installed on the
    phone; the QA run used the pre-existing debug-signed APK, whose SHA-256 stayed
    `ade2f57750b7000e14ab1076b1c5eb6aa7200dfec90d96a733a27e8f4179ab41`. The verified release
    APK retains its distinct pinned production hash/signer evidence; do not conflate that offline
    artifact verification with device installation.
  - Both fresh device-runner sessions removed their temporary `.runtimeqa` host and instrumentation
    packages. Production `top.linkora.mobile` and the existing SQLite APK/data were left intact.
    Emulator and Android API 35+ remain untested.
  - Marketplace catalog/runtime integration is still only in the local worktree and has not been
    pushed or shipped in a Linkora app update. Runtime update automation remains in open PR #1;
    run `48063765450` is still waiting on Node, with Python/SQLite CI jobs not yet reached. No
    production merge or publish action was taken.
- 2026-12-08 SQLite and Python official stable runtime release:
  - Promoted the existing signed APK assets in GitHub release `runtime-packs-v0.7.1` from QA
    prerelease to the official stable release and marked it Latest. The artifact bytes and module
    package identities were preserved. Release: `https://github.com/x1n-Q/linkora-runtime-packs/releases/tag/runtime-packs-v0.7.1`.
  - SQLite 3.54.1-1 (`top.linkora.runtime.sqlite`, code-free Core pack): 932,409 bytes,
    SHA-256 `57bdbf512fb3554d69fab6afe9f570e854c7d4441553cee234ce7be3f9a98c85`.
    Release artifact verifier passed; TECNO focused suite 14/14; sample-project/catalog profile
    10 passed, 5 unrelated tests skipped, 0 failed.
  - Python 3.14.10-1 (`top.linkora.runtime.python`, independent v2 Binder module): 12,995,079
    bytes, SHA-256 `7f4760945b6b90565aaaed047ab410ea0a3345c50c5534c0ca9f0b73c6d52e56`.
    Release artifact verifier passed, including APK identity, signer, 60 native libraries,
    launcher and stdlib; TECNO full device suite 7/7.
  - Both physical-device results are TECNO LG7n / Android 12 / API 31 only. Emulator and Android
    API 35+ remain untested. The release notes explicitly request user bug reports and do not
    claim broader device coverage.
  - Implemented and pushed the Linkora app-side listing/install integration as stacked PR #2:
    `https://github.com/x1n-Q/linkora-android/pull/2`, based on runtime/CI PR #1. It includes
    official Marketplace catalog entries, SQLite Core-pack registration, Python Binder listing,
    package visibility, and focused catalog/runtime tests. It is not merged or shipped; existing
    Linkora app users will see the entries only after the PR stack is merged and a signed app
    update is distributed. `:app:testQaUnitTest --rerun-tasks`, `:app:assembleQa`,
    `:app:assembleRelease`, and `git diff --check` passed. The generated app release artifact is
    unsigned and was not published.
  - PR #1 CI run `48063765450`: selector, Bun, Go and Nginx passed; Node remains in progress at
    this snapshot, and Python/SQLite CI candidate jobs have not yet run. Runtime-update automation
    is not active on `main` until PR #1 is merged. PR #2 has no GitHub checks reported yet.
  - Updated `reports/runtime-status.html`; the local dashboard is served at
    `http://localhost:8766/reports/runtime-status.html`.
- 2026-12-08 Python Marketplace install smoke test on TECNO:
  - Enabled Android's per-source install setting for the Linkora QA app after explicit user
    approval. Installed Python 3.14.10-1 from its Marketplace detail screen; package identity
    `top.linkora.runtime.python`, version and official release signer SHA-256 all matched the
    published APK. The detail screen changed from Install to Open extension.
  - Open extension launched `top.linkora.runtime.python/.PythonRuntimeActivity`. The runtime UI
    displayed a caller-authorization error. This is not recorded as a successful Binder
    handshake: the QA app requests `BIND_MODULE_QA`, while the stable module enforces the
    signature permission `BIND_MODULE`; additionally, the installed `top.linkora.mobile` app is
    debug-signed, not signed with the stable runtime's Linkora Release certificate. Android's
    denial is consistent with the signing boundary. A matching release-signed Linkora host must
    be exercised before production host/module interoperability can be marked verified.
  - The official Python runtime remains installed on the TECNO for QA. The production Linkora
    package and existing SQLite runtime were not modified. The QA-only per-source install
    permission is enabled. Emulator/API 35+ remain untested.
  - Machine report: `reports/runtime-testing/python-tecno-api31-marketplace-install-2026-12-08.json`;
    dashboard: `reports/runtime-status.html`.
  - PR #2 remains open with no checks reported. PR #1 remains open/unstable: selector, Bun, Go,
    and Nginx checks pass; Node build is still in progress. No app merge or signed app rollout
    has occurred.
  - The QA host/module error on the phone is explained by build signing: QA declares
    `BIND_MODULE_QA`, the stable module enforces `BIND_MODULE`, and the installed app package is
    debug-signed. This is not recorded as a successful production Binder handshake.
- 2026-12-08 signed Linkora Marketplace app candidate:
  - The phone has installed versionCode 11 / 0.7.0. The initial signed app candidate also used
    code 11, so bumped the app release to versionCode 12 / 0.7.1 while preserving package
    `top.linkora.mobile`.
  - `:app:testQaUnitTest`, `:app:assembleQaAndroidTest`, and `:app:assembleQa` passed; JUnit XML
    confirms **70 tests, zero failures/errors/skips**. The existing
    `scripts/build-signed-release.sh` completed successfully for app, Node, PHP, MariaDB and
    connector release variants.
  - Signed app APK: `app/build/outputs/apk/release/app-release.apk`, 2,375,164 bytes,
    SHA-256 `c2564e7ac6e58f3b082fa6c406b6400bd05df6529eaf2a24965890e567bbf59d`. Package is
    `top.linkora.mobile`, version 0.7.1 / code 12. Its Linkora Release certificate
    `30938a07ba42ca042033a78ac75f1730a5463d780e3d9a9119a762fa540c222d` matches the Python
    runtime signer. APK inspection confirms it declares and requests
    `top.linkora.permission.BIND_MODULE`, and its embedded catalog includes SQLite and Python
    from `runtime-packs-v0.7.1`.
  - The signed APK has **not** been installed or published. The installed app using the
    production package name is debug-signed; Android will reject a release-signer in-place
    update. Uninstalling could erase app data, so it was not attempted. Production host-to-Python
    Binder handshake remains untested; emulator/API 35+ are also untested.
  - Bumped and pushed only `app/build.gradle.kts` to PR #2 (`378ae40`). PR #2 is open with no
    checks reported. PR #1 selector/Bun/Go/Nginx jobs pass; Node is still running in
    `48063765450`. Nothing was merged or published.
  - Machine report: `reports/runtime-testing/linkora-app-0.7.1-signed-candidate-2026-12-08.json`.


