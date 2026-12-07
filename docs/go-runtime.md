# Go Android ARM64 Candidate

This is a **code-free runtime-pack candidate** for a small Go-produced Android
ARM64 process. It demonstrates the existing native-executable packaging contract;
it is not a Go compiler or interpreter installed on Android, and it cannot run an
arbitrary `.go` source file or project. The current payload is a fixed, reproducible
`net/http` compatibility sample with `/healthz` and `/version` endpoints.

The candidate is packaged as `top.linkora.runtime.go` with `hasCode=false` and no
Android components. In the established code-free model, Core would execute the
native payload under the host UID. This candidate is not yet registered or trusted
by Core, so it is not discoverable or launchable from production Linkora. No Core,
Marketplace, module-contract, signing-identity, or production package changes were
made for this work.

## Build Configuration

`runtime-build-config.json` is the sole source of version, source and host-toolchain
digests, supported release series, package identity, Android target, Gradle project,
APK path, verifier, and regression command. `runtime-go/version.properties` is
retained as a deprecated note only.

The pinned release is Go 1.27.4, in supported series 1.27. The Go.org downloads
JSON over HTTPS publishes SHA-256 values for both the source archive and the
Linux/AMD64 host compiler archive. The build monitor downloads both and checks
those bytes against the official values before proposing a pin update. The build
pipeline rechecks the central pins, verifies source `VERSION` and license, and
cross-compiles with the pinned host compiler. The source/toolchain hashes are
documented in the central config and are not repeated here.

The target is `GOOS=android GOARCH=arm64 GOARM64=v8.0`, CGO disabled, ARM64/API 26,
using NDK 28.2.13676358 for ELF verification and stripping. The NDK is not the Go
compiler. The Android minimum is declared by the APK manifest; stock Go's linker
does not accept an `-androidversion` flag. No Android compatibility patch is
currently applied. API 26 runtime compatibility still requires device evidence.

## Build And Regression

Run the shared isolated candidate pipeline:

```sh
ANDROID_HOME="$HOME/Android/Sdk" \
ANDROID_NDK_HOME="$HOME/Android/Sdk/ndk/28.2.13676358" \
LINKORA_RUNTIME_BUILD_CACHE="/mnt/linkora-emulator/runtime-build-cache" \
bash scripts/build-runtime-candidate.sh go
```

The pipeline stages the native payload in a per-run temporary directory, packages
the independent APK, verifies identity/manifest/ELF/payload/license bytes, then
runs the host regression command. It does not publish or sign a production
release. The configured candidate APK path is
`runtime-go/build/outputs/apk/debug/LinkoraGoRuntime-debug.apk`.

To run the verifier or host regressions after building:

```sh
bash scripts/verify-go-runtime.sh
bash scripts/test-go-runtime.sh
```

The host regressions run Go unit tests and launch a Linux/AMD64 build of the same
HTTP sample. They check health and version JSON, reject unsupported methods, verify
loopback binding, write a private startup log, and require graceful SIGTERM
shutdown. These host checks do not establish Android execution.

## Device Testing

The existing ADB runtime-test framework has a `go` code-free-pack profile and a
dedicated Go adapter. When run on a selected Android device, it checks installed
package identity and native payload digest, invokes the version probe, runs the
HTTP service on a temporary IPv4 loopback port, rejects non-loopback connections,
stops and restarts the process, and verifies startup-log creation and persistence
under the QA host's private files directory. The process PID marker also enables
the framework's resource sampler. QA-only package visibility is declared in
`app/src/qa/AndroidManifest.xml`; the production manifest is unchanged.

Run only when it is safe to install/restore the QA artifacts on the chosen device:

```sh
python3 scripts/run_runtime_device_tests.py \
  --profile go --serial <adb-serial> \
  --output reports/runtime-testing/go-<device>-api<level>.json
```

No emulator or physical-device execution result should be inferred from native
compilation, APK packaging, APK verification, or host tests. Core execution/trust,
API 35+, low-memory behavior, and additional ABI support remain separate checks.

## Upstream Updates

The release monitor supports manual Go release checks against the official Go
downloads JSON and release history. It stays within the configured 1.27 stable
series, checks the source and host-toolchain archive digests, rejects downgrades
and same-version digest mutations, preserves package identity, and creates only an
isolated update PR. Scheduled Go checks remain disabled while validation status is
`unvalidated`. Candidate builds are not production releases; human approval is
required, and the workflow never auto-merges or publishes.

## Limitations

- The packaged Go executable is a fixed sample, not a general user-project runner.
- The APK does not include `go`, `compile`, or an Android-hosted Go SDK.
- Only ARM64/API 26 is configured; API 26 compatibility and Android resource use
  need actual device evidence.
- No device validation, Core registration/trust, API 35+ result, or low-memory
  result is claimed until recorded in `docs/runtime-goal-progress.md` and the
  machine-readable device report.
- The source archive's upstream Go license is included as
  `runtime-go/src/main/assets/licenses/GO-LICENSE.txt` and compared byte-for-byte
  during candidate builds.
