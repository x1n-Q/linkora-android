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

