# Linkora Runtime Community QA Bundle

Status: unstable prerelease for community testing. These builds are not stable,
production supported, or fully validated on an Android device.

## Candidate APKs

All APKs target ARM64 (`arm64-v8a`) and Android API 26 or newer. The APK SHA-256
and signer digest below identify the exact files attached to this prerelease.
Every APK is debug-signed with the local Android debug certificate
`a892cfeaaf6c5e2cdf1f80d4d522af3364fb23985d5bf456400ad9aa1a2c8ea2`. They are
not signed with a production key. Uninstall a QA APK before switching to a
future build signed with a different certificate; back up disposable test data
first.

| Runtime | Version | Package | APK | Bytes | APK SHA-256 | Build and host regression |
| --- | --- | --- | --- | ---: | --- | --- |
| SQLite CLI | 3.54.1-1 | `top.linkora.runtime.sqlite` | `linkora-runtime-sqlite-3.54.1-arm64-v8a-qa.apk` | 1,013,528 | `2fad290811b1d2d5b42541e00249ac6dbebe6ee4af90469c0f6ef6c72efe7692` | PASS |
| Python | 3.14.10-1 | `top.linkora.runtime.python` | `linkora-runtime-python-3.14.10-arm64-v8a-qa.apk` | 13,016,567 | `228d26e4e8f9be783711dbebb1dabb2f4c04ef633335bfc52ca8f4642da5d17e` | PASS |
| PostgreSQL | 18.7-1807001 | `top.linkora.runtime.postgresql` | `linkora-runtime-postgresql-18.7-arm64-v8a-qa.apk` | 14,618,106 | `604e7753a2d1596ad7409d5ff71b26be0888f5c1423208a019a9cb18ec24e7f1` | PASS |
| NGINX | 1.30.8-1030008 | `top.linkora.runtime.nginx` | `linkora-runtime-nginx-1.30.8-arm64-v8a-qa.apk` | 329,318 | `9fb16871ccbbcb5af5e5429c4dd14015627a09d2d93d608dfe3fb607e823aa6f` | PASS |
| Valkey | 9.2.1-90201 | `top.linkora.runtime.valkey` | `linkora-runtime-valkey-9.2.1-arm64-v8a-qa.apk` | 1,527,065 | `f748e7f7df5e59b9ad280d06046ae697ea7fd1297b7912203cd6101499568415` | PASS |
| Go HTTP sample | 1.27.4-100 | `top.linkora.runtime.go` | `linkora-runtime-go-http-sample-1.27.4-arm64-v8a-qa.apk` | 3,740,620 | `a2529fc8a3b7170b11607b11ceeeefb9b67f865872909bf49383bb09367e1a7e` | PASS |
| OpenJDK | 17.0.21.1-17002101 | `top.linkora.runtime.openjdk` | `linkora-runtime-openjdk-17.0.21.1-arm64-v8a-qa.apk` | 49,027,101 | `5a1ccdafecb8ff82684c129318f2f991679fe09eba193b45af4d7e125b105424` | PASS |

## What Passed

- Upstream source or release-artifact integrity checks passed using the pinned
  verification method recorded in `runtime-build-config.json`.
- ARM64/API 26 payloads were compiled or reused from a verified build cache;
  APK package identity, ABI, payload contents, and debug signer were checked.
- Candidate-specific host regressions passed. PostgreSQL passed nine checks;
  OpenJDK passed four checks. Python's pack suite and dependency suite passed.
- Runtime build configuration validation, patch-digest validation, and the
  Python build-framework suite passed: 105 tests, 1 skipped.
- PostgreSQL and OpenJDK compile/package issues found while rebuilding from the
  clean release branch were fixed without changing the Binder contract. Their
  unsupported snapshot stubs were removed. Android packaging now preserves the
  executable bytes required by the existing integrity verifier.

## What Is Not Validated

- No exact APK in this release has a complete passing emulator or physical-device
  test run. Android instrumentation did not produce a completed result for the
  previous emulator attempt; software TCG stalls and system-service ANRs are
  environmental blockers, not passing tests.
- Android execution, install/upgrade behavior on real devices, Core discovery,
  handshake, runtime execution, process lifecycle, filesystem isolation,
  networking, persistence, and resource limits remain unverified for these exact
  APK hashes. Do not use important projects or data.
- SQLite, Python, NGINX, Valkey, and Go are code-free runtime packs. Current
  Linkora Core does not yet register these new IDs in its trusted runtime-pack
  catalog. Their Marketplace entries permit package-delivery QA only; they will
  not become runnable project runtimes in the current production app.
- PostgreSQL and OpenJDK are independent Binder modules and retain their own
  package identities. Their APKs compiled and passed host tests, but Android
  discovery and execution have not been validated for these release artifacts.
- Only ARM64 is included. x86/x86_64 devices require working ARM64 translation;
  this is not verified. API 35+ and low-memory device coverage are untested.
- The Go entry is a fixed Go HTTP-server sample, not a Go compiler or general
  Go toolchain.
- Bun is withheld from APK distribution pending LGPL relinking compliance
  materials. Deno has no built candidate. Existing stable PHP, Node.js, and
  MariaDB listings are unchanged and are not replaced by this prerelease.

## Tester Feedback

Report bugs at
`https://github.com/x1n-Q/linkora-android/issues/new/choose` using the Runtime
Candidate QA report. Include the runtime version, APK version code, Linkora build,
device or emulator/API/ABI, exact reproduction steps, and relevant redacted logs.
Never attach project data, credentials, private signing material, or secrets.
