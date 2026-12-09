# SQLite CLI Runtime Candidate

This candidate is an independently installed **code-free runtime pack** containing
the upstream `sqlite3` command-line executable. This matches the existing Node/PHP
pack contract; it is not a Binder provider and does not replace SQLite engine
integrations in PHP, Node, or other runtimes. When Core launches the executable,
the child runs under Core's UID and can access only the storage available to that
UID. This differs from a Binder runtime's isolated UID.

The local candidate tests invoke the packaged executable through the existing
code-free pack device adapter. They do not prove the APK is catalog-trusted or that
Core's production execution path launches it. Do not describe the SQLite CLI as
available to projects until Core trust/registration and an actual on-device Core
launch are validated. This work does not change Core or Marketplace/UI.

## Provenance

- Upstream: SQLite 3.54.1 autoconf source, `sqlite-autoconf-3540100.tar.gz`.
- Source URL: `https://www.sqlite.org/2026/sqlite-autoconf-3540100.tar.gz`.
- Integrity: official download-page SHA3-256, pinned in `runtime-build-config.json`.
- Target: Android API 26, ARM64, NDK 28.2.13676358; one ABI only.
- Native build: upstream `shell.c` plus `sqlite3.c`; FTS5, R*Tree, DBSTAT and math
  functions enabled, loadable extensions disabled, PIE with RELRO/NOW and a 16 KiB
  maximum page size. The executable is packaged as
  `lib/arm64-v8a/libsqlite3_runtime.so` for the existing code-free pack loader.
- Compatibility patches: none.
- License: SQLite source is dedicated to the public domain by its authors. The
  runtime APK carries a notice and the source archive hash is pinned in the build
  manifest.

## Covered CLI Behavior

The configured tests cover `sqlite3 -version`, batch CRUD, transactions, persistence
between separate CLI processes, invalid-SQL exit/error handling, interactive
process stop/restart, and the upstream shell's `readfile()`/`writefile()` access to
a disposable Core-owned fixture. Host tests also exercise safe mode and interactive
input. Network serving does not apply to this database CLI. Android device tests use
disposable databases in the test host's private files directory and clean up the
database, journal, WAL, and shared-memory files afterward.

The filesystem test intentionally omits `-safe` because upstream safe mode disables
the shell's file-I/O functions. Do not pass untrusted SQL to this executable; Core
must retain control of project commands and user authorization before enabling the
pack in a product flow.

## Reproduction

From the Android repository root, with NDK 28.2.13676358 installed:

```sh
python3 scripts/runtime_build_config.py validate
scripts/build-sqlite-runtime.sh
scripts/test-sqlite-runtime.sh
scripts/build-runtime-candidate.sh sqlite
scripts/run_runtime_device_tests.py --profile sqlite --expected-device 'TECNO LG7n Android 12 API 31 ARM64'
```

The candidate runner separately reports native compilation, APK packaging and
verification, and host regression. The ADB profile reports code-free pack metadata,
payload integrity, CLI execution, lifecycle, filesystem access, persistence and
resource observations only when an emulator or physical device is connected. Binder
discovery, handshake, and service isolation are not applicable to this runtime
model. Emulator and physical-device results must not be conflated. No production
release is automatically published.
