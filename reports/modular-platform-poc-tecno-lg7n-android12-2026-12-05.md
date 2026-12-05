# Modular Platform POC: TECNO LG7n

Date: 2026-12-05

Device: TECNO LG7n, Android 12, API 31, 7.5 GiB physical RAM

Result: PASS for a user-activated cold run and a warm rebind. This validates one current device only; it does not complete the required low-memory or API 35+ matrix.

## Measured results

| Metric | Cold, user activated | Warm rebind |
| --- | ---: | ---: |
| Runtime PSS | 22,951 KiB | 23,243 KiB |
| Extension PSS | 22,700 KiB | 22,948 KiB |
| Runtime process CPU time | 1,508 ms | 1,583 ms |
| Extension process CPU time | 1,417 ms | 1,475 ms |
| Runtime internal startup | 12.272 ms | 1.293 ms |
| Discovery | 2.555 ms | 5.777 ms |
| Runtime execute transaction | 13.185 ms | 1.942 ms |
| Runtime status transaction | 37.897 ms | 45.926 ms |
| Extension request transaction | 14.221 ms | 1.867 ms |
| Extension result transaction | 45.899 ms | 42.722 ms |

The runtime APK was 966,277 bytes and the extension APK was 954,701 bytes. Runtime-owned canonical project data was 61 bytes with no second project copy in core. The request was 194 characters, the result was 213-214 characters, and the HTTP response was 61 bytes.

The QA host measured about 148.6 MiB PSS. That value includes the existing full Linkora QA application and instrumentation, so it is not modular-provider overhead. CPU values are cumulative process CPU time at measurement, not operation-only deltas. Status and result calls also collect PSS and walk provider storage, so their timings are not raw Binder latency.

## Security and interoperability checks

- Runtime discovered through `top.linkora.runtime.v2.BIND` without a package allowlist.
- Extension discovered through `top.linkora.extension.v2.BIND` without a package allowlist.
- Extension requested `sample.http.execute`; the host selected the runtime by capability.
- Host UID `10454`, runtime UID `10457`, and extension UID `10458` were distinct.
- Runtime and extension verified Binder calls originated from host UID `10454`.
- The host could not read the runtime-private project file.
- The runtime served the project over loopback from its own process.

## Device findings

Fresh ADB-installed headless providers remained in Android's stopped state until a component was opened. Tiny no-display activation activities now model the user enable action and immediately finish without hosting provider logic.

A stricter cold probe also force-stopped, activated, and then killed both provider processes before binding. On this TECNO build, the extension bind returned `false` even though the package remained enabled with `stopped=false` and `notLaunched=false`. A plain background bind therefore cannot be assumed to cold-start a killed provider on this OEM configuration. Production lifecycle work must test a user-started provider service or foreground-service path and document any required OEM auto-start setting; it must not claim guaranteed always-on restart behavior.

The runtime initially used `InetAddress.getLoopbackAddress()` but advertised `127.0.0.1`. This device selected the IPv6 loopback, causing IPv4 connection refusal. The POC now explicitly binds and advertises the same IPv4 loopback address.

Android instrumentation force-stops its target package when a run finishes. Because the POC host
uses the isolated `top.linkora.mobile.pccontrolqa` build, each run temporarily disconnects the
existing QA Server Management extension from its broker. Launching that QA host restored the
listener automatically on the fourth two-second probe. This is test-runner interference, not a
production package replacement or project-data migration.

## Existing functionality smoke test

After the POC runs, the existing Server Management QA pair was restored without reinstalling it.
The panel returned HTTP 200 on `192.168.100.69:47824` with its original 7,241-byte application
shell. Its API reported:

- Host role `android-phone`, device `TECNO LG7n`, and Linkora `0.7.0-pc-control-qa`.
- Three existing projects and five runtimes.
- Active project `php`, with its server still running.
- The original PC Control extension remained a foreground service and rebound to the QA host.

The separate production package `top.linkora.mobile` remained installed and was not replaced,
cleared, or used as the instrumentation target.

## Activation timings

For the passing cold run, the runtime activation activity completed in 185 ms and the extension activation activity completed in 193 ms. These timings are outside the instrumentation metrics above.
