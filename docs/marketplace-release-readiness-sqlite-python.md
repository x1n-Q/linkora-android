# Marketplace Release Readiness: SQLite & Python

**As of:** 2026-12-08  
**Current Marketplace catalog state (`app/src/main/assets/marketplace/catalog-v1.json`):** SQLite (`3.54.1`) and Python (`3.14.10-1`) are now present as published community-QA pre-release entries. The GitHub runtime release `runtime-packs-v0.7.1` is a prerelease and contains both artifacts. Neither runtime is declared stable. The app catalog is still in the local `codex/runtime-qa-2026-12-07` branch; app users need the app changes merged and a new Linkora app build before the bundled catalog reaches them.

**Current evidence:** SQLite candidate: TECNO LG7n / Android 12 / API 31 focused runtime suite 14/14 passed; sample-project/catalog rerun 10 passed, 5 unrelated profile skips, 0 failures. Python candidate: CPython 3.14.10 source Sigstore identity and source dependencies verified; signed Binder APK verifies against package/manifest/payload hashes; TECNO LG7n/API 31 device suite 7/7 passed. Emulator and API 35+ remain untested for both. Automation workflows are implemented in PR #1 but are not active on the default branch until merged; they open reviewable candidate update PRs and never auto-merge or publish.

The historical audit and release notes below record findings as of their dated entries. Later status in this section supersedes earlier statements that these artifacts or listings did not exist.

This document records the exact code-verified invariants, discovered integration gaps, and release/approval blockers required to publish **SQLite (`top.linkora.runtime.sqlite`)** and **Python (`top.linkora.runtime.python`)** as official Linkora Marketplace runtime packs without weakening signing, verification, or sandbox guarantees.

---

## Hard Marketplace & Runtime-Pack Invariants (Code-Verified)

1. **Official catalog ownership (`MarketplaceViewModel.mergeCatalogs`):**
   - Official and reviewed entries live in `app/src/main/assets/marketplace/catalog-v1.json` inside the signed host build (`top.linkora.mobile`). Only `community`/`unverified` listings are refreshed from `COMMUNITY_CATALOG_URL`.
2. **Published distribution requirements (`MarketplaceCatalogParser.parseListing` & `parseDistribution`):**
   - Every `published: true` entry must provide `distribution` with `format: "apk"`, a live `https://` `url`, exact 64-hex `sha256`, exact 64-hex `signerSha256`, and `sizeBytes`.
   - `MarketplaceViewModel.downloadArchive()` enforces HTTP `200`, exact `sizeBytes`, and exact archive `sha256`.
   - `MarketplacePackageVerifier.verify()` enforces exact `packageName`, `versionCode`, `versionName == listing.version`, and `signerSha256`.
3. **Core runtime-pack trust (`RuntimePackManager.inspect` & `validateArchive`):**
   - Production release builds (`BuildConfig.DEBUG == false`) trust only `RELEASE_SIGNER_SHA256 = 30938a07ba42ca042033a78ac75f1730a5463d780e3d9a9119a762fa540c222d`.
   - Every official runtime pack must have `android:hasCode="false"`, zero Android components, exact metadata (`ID`, `PROTOCOL`, `VERSION`, `ABI`, `EXECUTABLE`), exact `archiveSha256` in `RuntimePackCatalog`, exact `nativeLibraryHashes`, exact `assetHashes` (where applicable), and exact `dexHashes` matching any DEX entries present in the release APK.
4. **Release signing mechanism (`build.gradle.kts` & `scripts/build-signed-release.sh`):**
   - Root `build.gradle.kts` automatically configures the `production` signingConfig for every Android application subproject when `LINKORA_KEYSTORE_PATH`, `LINKORA_STORE_PASSWORD`, `LINKORA_KEY_ALIAS`, and `LINKORA_KEY_PASSWORD` are supplied from the external signing environment outside the repository.
   - No signing key, keystore, or secret may be created, accessed, or committed by autonomous QA agents.

---

## 1. SQLite (`top.linkora.runtime.sqlite`, `3.54.1`)

### Verified Complete
- **Runtime model:** `code_free_runtime_pack` (`protocolVersion = 1`, `arm64-v8a`, `minSdk = 26`, `libsqlite3_runtime.so`).
- **Native build & packaging:** Reproducible ARM64/API 26 NDK `28.2.13676358` build (`libsqlite3_runtime.so` SHA-256 `6b2ba67d0e9ea8171ceefecab2a894c712a4954781cc7a53f0a6bb0b80254c5e`); debug candidate APK (`ade2f57750b7000e14ab1076b1c5eb6aa7200dfec90d96a733a27e8f4179ab41`).
- **Host regressions:** SQLite CLI host tests, 113 Python script unit tests (1 skipped), 252 Android JVM tests, and release Kotlin compilation passed.
- **Physical-device QA (TECNO LG7n, Android 12 / API 31):**
  - Latest framework report: `reports/runtime-testing/sqlite-tecno-api31-core-execution-2026-12-08.json` (SHA-256 `350e1e4bdf2e4426e350061990a264b9b3b6b4989f1bc1f7fb7a9a09d77b4186`): TECNO LG7n **PASS** (`14/14` instrumentation tests including QA-pinned `officialPackTrust` and `coreExecution`, 2 live child PSS/CPU samples for PID `8725`, isolated QA host restored to `f94c2ba4...`, production `top.linkora.mobile` untouched).
  - Prior TECNO upgrade/downgrade-guard QA (`sqlite-tecno-api31-upgrade-2026-12-08.json`), live Compose UI, and LAN panel E2E passed.
- **Core integration already present:** `RuntimePacks.Sqlite`, `RuntimePackCatalog.Sqlite` (QA pins in `buildTypes.qa`; empty in `release`), `RuntimePackViewModel.sqlite`, `app/src/main/AndroidManifest.xml` `<queries>`, `SqliteRepository`, `SqliteCliExecutor`, `SqliteExplorerScreen`, `DatabaseHubScreen`, and `PcControlSqliteHandler`.

### Concrete Code & Release Status (Updated After Bridge Fix)
1. **Marketplace installer bridge defect — FIXED in worktree:**
   - Added `app/src/main/java/top/linkora/mobile/marketplace/MarketplaceRuntimeBridge.kt` (covering all 5 existing Core code-free packs including `runtimePackState.sqlite`, adding an explicit `if (artifact.downloadUrl.isBlank()) return null` fail-closed guard, and preserving independent v2 Binder module installability via `published && packageName != null && distribution != null`).
   - Wired `LinkoraApp.kt` (`marketplaceInstalledItems`, `marketplaceInstallableIds`, `marketplaceRuntimeId`) to `MarketplaceRuntimeBridge` and updated `MarketplaceScreen.kt` (`ModuleIcon`) so `"sqlite"` renders `Icons.Rounded.Inventory2`.
   - Added focused Kotlin unit tests in `app/src/test/java/top/linkora/mobile/marketplace/MarketplaceRuntimeBridgeTest.kt` and host contract tests in `scripts/tests/test_runtime_device_tests.py` (`104/104` permitted host tests passing, `1` skipped; Gradle JVM compilation/unit test execution deferred because Android SDK paths were denied in this session).
2. **Release build & verification script gaps (still open):**
   - `scripts/build-signed-release.sh` does not yet invoke `:runtime-sqlite:assembleRelease`.
   - `scripts/verify-release-artifacts.sh` does not yet verify `runtime-sqlite-release.apk` (signer `30938a07...`, pinned archive hash, `hasCode="false"`, no components, `scripts/verify-sqlite-runtime.sh`).
3. **Production catalog & trust pins (blocked on release signing + hosting):**
   - `RuntimePackCatalog.Sqlite` currently yields `emptyList()` in `release` (`BuildConfig.DEBUG == false`) and has no hosted HTTPS release URL.
   - `RuntimePacks.Sqlite` currently uses `dexHashes = emptyMap()`; confirm whether `runtime-sqlite-release.apk` contains zero DEX entries or a generated `classes.dex` and pin `dexHashes` accordingly before release verification.
   - `app/src/main/assets/marketplace/catalog-v1.json` has no `top.linkora.runtime.sqlite` entry yet. Once release-signed and hosted, adding `"capabilities": ["database.sqlite"]` with `"trust": "official"` and `"published": true` will automatically surface SQLite as a `DatabaseModelKind.ProjectFile` suggestion in `DatabaseProviderHub` and enable install via `MarketplaceRuntimeBridge`.
4. **Remaining non-signing gates:**
   - **Device matrix:** Emulator (`emulator-api31`) and Android API 35+ devices remain **UNTESTED**.
   - **Upstream series policy:** SQLite `3.55.0` is live on `sqlite.org` while `runtime-build-config.json` pins `supportedSeries: "3.54"`.

### Required User / Maintainer Actions to Publish SQLite
1. Approve the `LinkoraApp.kt` (`marketplaceRuntimeId`), `RuntimePackCatalog.Sqlite`, `catalog-v1.json`, and release-script changes.
2. Decide whether to release `3.54.1` as-is or bump `supportedSeries` to `3.55.0` first.
3. Run signed release build with external release credentials (`scripts/build-signed-release.sh` including `:runtime-sqlite:assembleRelease`) so the APK is signed by `30938a07...`.
4. Publish `linkora-runtime-sqlite-arm64-v8a.apk` to `x1n-Q/linkora-runtime-packs` GitHub Releases.
5. Pin the real release `url`, `sha256`, `sizeBytes`, and any `dexHashes` in `RuntimePackCatalog.Sqlite`, `RuntimePacks.Sqlite`, `app/src/main/assets/marketplace/catalog-v1.json`, and `scripts/verify-release-artifacts.sh`, then re-verify on device.

---

## 2. Python (`top.linkora.runtime.python`, `3.14.10`)

### Verified Complete
- **Runtime model (updated to independent v2 Binder module in `runtime-python/`):** Independent Android package `top.linkora.runtime.python` (QA suffix `.qa`), exporting `PythonRuntimeService` (`ILinkoraRuntime`, `top.linkora.runtime.v2.BIND`, `android:permission="${linkoraModulePermission}"`, `top.linkora.provider.*` metadata), `PythonProcessManager` (real CPython `libpython_runtime.so` + `assets/python-runtime.zip` extraction/SHA-256 verification/bounded script execution in private storage), and standalone mobile `PythonRuntimeActivity` (`top.linkora.runtime.python.OPEN`, no remote server required). Zero changes to Core `RuntimePacks` or Core package allowlists.
- **Source provenance & native payload recipe:** CPython `3.14.10` Sigstore-verified upstream archive (`de414a57...`) + 6 hash-pinned Android cross-dependencies in `runtime-build-config.json`; `scripts/build-python-runtime.sh` stages `libpython_runtime.so`, shared libraries, `assets/python-runtime.zip`, and 4 license files.
- **Host static/contract tests:** `python3 scripts/runtime_build_config.py validate` PASS; `105` permitted host unit tests in `scripts/tests/` PASS (`1` skipped, `0` failures), including `test_runtime_python_implements_v2_binder_contract_and_preserves_identity` verifying manifest metadata, `top.linkora.runtime.v2.BIND` discovery, `ILinkoraRuntime` caller permission checks, real CPython execution wiring, and Gradle `qa` build config.

### Remaining Concrete Blockers & Gates Before Marketplace Listing
1. **Gradle compilation, APK packaging & verification script update — BLOCKED in this session:**
   - `:runtime-python:assembleDebug` / `:runtime-python:assembleQa` and `:app:testQaUnitTest` were not executed because Android SDK paths (`/home/xinq/Android/Sdk`) and Python APK/cache targets were denied in this session.
   - `scripts/verify-python-runtime.sh` and `scripts/test-python-runtime.sh` (denied in this session, therefore untouched) still check the older code-free `hasCode="false"` manifest and will need an authorized update to verify the v2 Binder manifest + QA APK (matching `scripts/verify-openjdk-runtime.sh`), along with updating `scripts/runtime-device-test-config.json` (`profiles.python`) to `model: "binder_module"` and `runtime-build-config.json` (`qaGradleTask`/`qaApkPath`).
2. **Android physical-device QA (`TECNO LG7n`, API 31) — UNTESTED / BLOCKED in this session:**
   - Python has not yet executed on Android (`TECNO LG7n`, emulator, and API 35+ are all **UNTESTED**). Running `RuntimeModuleDeviceTest` against `top.linkora.runtime.python.qa` on TECNO LG7n requires building the updated v2 Binder QA APK and authorizing SDK/ADB execution.
3. **Production release signing, hosting, and Marketplace catalog publication:**
   - `scripts/build-signed-release.sh` and `scripts/verify-release-artifacts.sh` do not yet include `:runtime-python:assembleRelease` / `python`.
   - `runtime-build-config.json` keeps `python.releasePolicy.scheduled = false` and `validationStatus = "unvalidated"` until Android device QA passes.
   - Requires external production signing (`RELEASE_SIGNER_SHA256 = 30938a07...`), GitHub Release hosting (`x1n-Q/linkora-runtime-packs`), and adding the verified `contractVersion: 2`, `packageName: "top.linkora.runtime.python"`, `published: true` entry to `app/src/main/assets/marketplace/catalog-v1.json`.

### Next Concrete Steps for Python
1. Authorize Android SDK/Gradle compilation and update `scripts/verify-python-runtime.sh` + `scripts/runtime-device-test-config.json` (`profiles.python`) for the v2 Binder APK + QA buildType.
2. Build `:runtime-python:assembleQa` with staged CPython native/stdlib payloads and execute TECNO LG7n physical-device QA (`RuntimeModuleDeviceTest` + Python script execution) through the existing backup/restore harness.
3. Sign `:runtime-python:assembleRelease` with external production release credentials (`30938a07...`), publish `linkora-runtime-python-arm64-v8a.apk` to `x1n-Q/linkora-runtime-packs` GitHub Releases, and register its verified `contractVersion: 2` listing in `app/src/main/assets/marketplace/catalog-v1.json`.
