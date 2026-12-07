# Runtime Module Device Testing

The reusable device suite has two adapters selected by each profile's `model`:

- `binder_module` exercises an independently installed v2 Binder runtime with
  its own package process and UID.
- `code_free_runtime_pack` exercises a code-free APK and launches its native
  executable as a child of the Linkora host, matching the PHP/Node architecture.

Both run through the same ADB driver, Android instrumentation APK, install
guards, device selection, and JSON report. Neither runtime architecture is
migrated or replaced.

## Run

The default `snapshot` profile builds the QA host, its Android instrumentation
APK, and the QA snapshot runtime APK, then selects a connected ADB target:

```sh
python3 scripts/run_runtime_device_tests.py --profile snapshot
```

The initial code-free runtime adapter is PHP:

```sh
python3 scripts/run_runtime_device_tests.py --profile php-pack
```

When several devices are connected, select them explicitly. Repeating
`--serial` runs the suite across an emulator/physical-device matrix:

```sh
python3 scripts/run_runtime_device_tests.py \
  --profile snapshot \
  --serial emulator-5554 \
  --serial DEVICE_SERIAL \
  --expected-device "low-memory Android 12 device"
```

Code-free profiles that define `candidateBuildRuntime` build the QA host and
instrumentation APK first, then invoke `scripts/build-runtime-candidate.sh` for
the runtime APK. This preserves the native payload and runs the canonical source,
packaging, verification, and host regression pipeline. Do not use plain
`assembleDebug` for those profiles: their ordinary Gradle output is a
metadata-only APK until the candidate pipeline supplies the native payload.
The report records native compilation, APK packaging, APK verification, and
regression-test stages separately. Set `ANDROID_HOME` or `ANDROID_SDK_ROOT`, or
set `ADB` to the ADB executable.
The runner uses SDK `aapt` and `apksigner` for APK package/version/signer
inspection. `--no-build` uses already-built artifacts. `--apk PATH` substitutes
the profile's runtime candidate. The manifest at
[`../scripts/runtime-device-test-config.json`](../scripts/runtime-device-test-config.json)
defines the QA host/test APK paths and per-runtime descriptor, capability,
execution, persistence, and network scenarios. Add a profile to extend the
suite without changing module contracts or adding another device runner.
Instrumentation filters accept a class name or a single `Class#method`; this is
useful for diagnosing Android test-runner startup separately from longer runtime
regression suites. The AndroidTest manifest carries package visibility queries for
the configured runtime profile packages; these queries are confined to the test
APK, not the Linkora production manifest. Resource sampling runs every five seconds
to reduce ADB load.

## Checks

The QA host discovers the runtime through `top.linkora.runtime.v2.BIND`, checks
its service metadata and descriptor, binds across the package boundary, and
performs the configured protocol and execution calls. It also checks private
filesystem isolation and can force-stop, activate, and rebind a runtime using
the service's declared `top.linkora.provider.OPEN_ACTION`.

Profiles may provide an execute request and expected response field, a runtime-
owned HTTP endpoint plus optional start request, and the snapshot persistence
capability. The snapshot profile creates a temporary ZIP fixture, verifies its
bytes after a provider process restart, then deletes the fixture. Networking is
reported as `not_applicable` unless an endpoint scenario is configured; it is
never reported as passed based only on the test host's network access.

The PHP pack adapter checks the installed APK's package identity, code-free
shape, ABI/version metadata, executable path, and configured native-library
SHA-256. It executes the installed PHP binary for its version, Core-private
file read/write and cross-process persistence checks, and starts PHP's real
loopback server for an HTTP probe. The test records the native child PID so ADB
resource samples target that process rather than an unrelated package process.
An exact catalogued release APK also exercises Core's `RuntimePackManager`
signer/archive trust inspection and starts the real `PhpRuntimeService` against
a temporary Core-owned project, then checks its HTTP response and stops it.
That test refuses to overwrite existing project data or interrupt another
runtime. A locally built debug candidate is not a catalogued release artifact;
direct candidate mechanics can pass, but `coreExecution` remains `untested`
until the exact approved APK is installed and exercised through Core.

Code-free packs intentionally do not have a Binder handshake, their own
provider process, or private Android storage while executing. Core launches the
binary under the host UID, so it shares access to host-owned project files. The
report marks Binder handshake and package-isolated filesystem checks as not
applicable and exercises the actual shared-host filesystem behavior instead.

While instrumentation runs, the ADB driver samples runtime PSS and process CPU
ticks. Reports include sample count, peak/minimum PSS, and CPU tick delta; they
do not present a tick delta as operation-only CPU time or impose a made-up
resource threshold. CPU deltas are paired by PID; if the runtime restarts and no
PID has multiple samples, PSS is reported as measured while CPU consumption is
untested and the resource check is partial. Upgrade status records whether a
higher-version APK was installed over a different version. Persistence is
independently exercised across a forced provider process restart.

## Installation Safety

The runner installs a profile runtime only when it is absent. If a different
APK with that package is already installed, it refuses to replace it unless
`--replace-and-restore` is supplied. That option verifies matching APK signer
identity and rejects version downgrades, pulls the original APK, installs the
candidate with Android's update operation, and restores the original APK after
the test. The same guard applies to the QA host APK. Replacing a running QA host
can stop its process and connected extensions; use a dedicated test device or
schedule the run when that QA session can be interrupted. Restoring the APK
preserves app data but does not restore its prior in-memory process state.
Runtime package identity is read from and compared with the profile; the runner
never renames a production module. Packages newly installed by the test are
removed at the end unless `--keep-new-installs` is specified. The test-only
instrumentation APK is installed with Android's `-t` flag. The test archive is
temporary and is removed after the persistence check.

The suite targets the QA app variant so the caller holds the existing QA
signature permission. It does not change production app behavior or module
signing configuration. A release-signed installed package cannot be updated
with a differently signed debug candidate; the runner refuses that operation.

## Reports And Device Matrix

The default machine-readable report is
`build/reports/runtime-device-tests/runtime-device-test-report.json`. Each
device entry records its serial, emulator/physical classification, model,
Android release/API, artifact hashes, install/upgrade result, individual test
statuses, cleanup outcome, and resource samples. The report schema distinguishes
`passed`, `failed`, `partial`, `not_applicable`, `not_run`, and `untested`.

An unattached, offline, or unselected matrix device is `untested`, never
`passed`. The process exits with code 3 when no device is tested and code 4 when
a device run is partial. A successful APK build with no connected device is
therefore not a device validation pass. No physical device is claimed as tested
unless its ADB instrumentation run actually completed.

## Limits

The checked-in profiles exercise the independent `runtime-snapshot` Binder
provider and code-free PHP, SQLite, Python, and Nginx runtime packs. Node remains
unvalidated until its full candidate build succeeds; MariaDB remains manual while
its build depends on Termux packages. No low-memory matrix or API 35+ device
result is implied by a host-side build or a different device's run. Those targets
remain `untested` until selected ADB instrumentation actually completes.
