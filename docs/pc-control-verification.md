# PC Control extension: device verification

Phase 1 ships no UI and no network surface. The QA build installs beside the
production Linkora app, uses separate package and permission names, and is the
safe way to exercise the real Binder path on a phone.

QA identities:

- Broker app: `top.linkora.mobile.pccontrolqa`
- Headless extension: `top.linkora.extension.pccontrol.qa`
- Probe: `top.linkora.extension.pccontrol.qa.test`
- Signature permission: `top.linkora.permission.PC_CONTROL_BROKER_QA`

## 1. Build the QA artifacts

```sh
ANDROID_USER_HOME=/tmp/linkora-android-home ./gradlew \
  :app:assembleQa \
  :pc-control:assembleQa \
  :pc-control:assembleQaAndroidTest
```

Artifacts:

- `app/build/outputs/apk/qa/app-qa.apk`
- `pc-control/build/outputs/apk/qa/pc-control-qa.apk`
- `pc-control/build/outputs/apk/androidTest/qa/pc-control-qa-androidTest.apk`

All three must carry the same signing certificate. The production Linkora APK
does not need to be removed or replaced.

## 2. Install beside production

```sh
adb install -r app/build/outputs/apk/qa/app-qa.apk
adb install -r pc-control/build/outputs/apk/qa/pc-control-qa.apk
adb install -r pc-control/build/outputs/apk/androidTest/qa/pc-control-qa-androidTest.apk
```

Android keeps newly installed apps stopped until their first launch. Launch the
QA broker once, then return to the previous screen:

```sh
adb shell am start -W \
  -n top.linkora.mobile.pccontrolqa/top.linkora.mobile.MainActivity
adb shell input keyevent KEYCODE_BACK
```

## 3. Verify isolation and the headless extension

```sh
adb shell pm list packages | grep -E \
  'top.linkora.mobile.pccontrolqa|top.linkora.extension.pccontrol.qa'
adb shell cmd package resolve-activity --brief \
  top.linkora.extension.pccontrol.qa
```

Expected: all three QA packages are listed and extension activity resolution
reports `No activity found`.

## 4. Verify the permission boundary

The shell is not signed with the QA certificate and must be rejected:

```sh
adb shell am startservice \
  -a top.linkora.pccontrol.BROKER_QA \
  -n top.linkora.mobile.pccontrolqa/top.linkora.mobile.pccontrol.PcControlBrokerService
```

Expected:

```text
Error: Requires permission top.linkora.permission.PC_CONTROL_BROKER_QA
```

## 5. Run the signed handshake

```sh
adb shell am instrument -w \
  top.linkora.extension.pccontrol.qa.test/top.linkora.extension.pccontrol.probe.PcControlHandshakeInstrumentation
```

Expected:

```text
INSTRUMENTATION_RESULT: state=connected protocol=1 broker=0.7.0-pc-control-qa capabilities=0
INSTRUMENTATION_CODE: 0
```

Run the command repeatedly to exercise reconnection. Phase 1 intentionally
reports zero capabilities; runtime management is not exposed yet.

## 6. Negative states

- **Unavailable:** uninstall only `top.linkora.mobile.pccontrolqa`, then rerun
  the probe. It must report `state=unavailable` without affecting production.
- **Unauthorized:** step 4 proves that Android blocks an unsigned caller at the
  service boundary. The JVM authorization tests additionally cover package,
  permission, shared-UID and certificate mismatches before payload parsing.
- **Incompatible:** the JVM compatibility tests cover unsupported protocol
  versions. A temporary version-skew build can exercise this on hardware.

## 7. Remove only the QA packages

```sh
adb uninstall top.linkora.extension.pccontrol.qa.test
adb uninstall top.linkora.extension.pccontrol.qa
adb uninstall top.linkora.mobile.pccontrolqa
```

Do not uninstall `top.linkora.mobile`; that is the production app.

## 8. Phase 2 device results (QA build, 2026-12-03)

Device: TECNO-LG7n, Android, ADB `192.168.100.69:40785`. Only QA packages
(`top.linkora.mobile.pccontrolqa`, `top.linkora.extension.pccontrol.qa` and its
test APK) were installed; production `top.linkora.mobile` was not touched.

| Step | Result |
| --- | --- |
| Settings lists PC Control under Extensions, default `Off` | Verified on screen |
| Probe with PC Control Off | `state=approval_required` |
| Enable toggle | Toggle on, `Local session: Active`, status `Connecting` |
| Probe after enable | `state=connected protocol=1 broker=0.7.0-pc-control-qa capabilities=1` |
| Reconnect button | Status changes to `Ready` |
| Revoke PC access | Toggle off, `Local session: None`, probe returns `approval_required` |

Fixed during this verification: the main app declared the signature permission
but did not request it, so its activation broadcast was rejected by the
extension receiver (`Permission Denial ... requires
top.linkora.permission.PC_CONTROL_BROKER_QA`). `app/src/main/AndroidManifest.xml`
now requests `${pcControlPermission}`; the permission shows `granted=true` on
the device.

Still to confirm on hardware: that the activation broadcast is delivered from
the app process and persists `activated=true` in the extension, the JobScheduler
entry (`7201` periodic, persisted), and reconnect after reboot.


## Phase 2 status (2026-12-03, TECNO LG7n, Android 12)

All checks below ran on device `192.168.100.69:40785` against the QA packages
only. Production `top.linkora.mobile` (versionCode 11, last updated
2026-11-25 22:11:07) was never installed, uninstalled or modified.

### Cause of the activation failure

`sendBroadcast` from the main app was accepted (`receivers=1` from
`PackageManager.queryBroadcastReceivers`, the app held
`top.linkora.permission.PC_CONTROL_BROKER_QA` with `granted=true`) but the
system produced no broadcast record at all and the extension never ran. Moving
the extension out of the stopped state and out of the restricted standby
bucket changed nothing, so this ROM drops an explicit cross-app broadcast
originated by a background-restricted app before enqueue.

Fix: the same intent is now delivered through
`PendingIntent.getBroadcast(...).send()`, which makes the system the sender.
Signature-level protection is unchanged - the receiver still declares
`android:permission="top.linkora.permission.PC_CONTROL_BROKER_QA"` and the
broker still verifies UID, package and signing certificate.

### Evidence

| Check | Result |
| --- | --- |
| Settings lists PC Control, default Off | `Status Off`, `PC access is disabled on this phone.` |
| Enable issues a session | main prefs: `enabled=true`, `iv`, `token`, `expires_at` |
| Extension activated | extension prefs: `activated=true` |
| Session ciphertext only | both prefs files hold `iv` + base64 `token`; no plaintext session value anywhere |
| Handshake recorded | main prefs `last_handshake`, `client_version=0.1.0-qa` |
| JobScheduler 7201 | `JOB #u0a442/7201 ... PcControlSyncJobService`, `RUNNABLE` |
| Reconnect | `Reconnect extension` -> `Status Ready`, session unchanged |
| Revoke | main prefs -> `<boolean name="enabled" value="false"/>`; extension -> `activated=false`; job 7201 gone; no session keys left |
| Disable then enable again | fresh `iv`/`token`/`expires_at` on both sides, job 7201 back |
| Package replacement | `adb install -r` of the extension: `activated=true` and job 7201 survived |
| Boot receiver ran | `PcControlExtension: Activation broadcast ... Activate` logged by the new process |

Receiver truth for the record: `PcControlActivationReceiver` does execute - it
logs `Activation broadcast action=... decision=Activate|Deactivate` and only
then persists and schedules.

### Unit tests

`./gradlew :pc-control-contract:testDebugUnitTest :app:testDebugUnitTest
:pc-control:testQaUnitTest` - 39 / 27 / 21, 0 failures.
`PcControlActivationTest` pins the receiver's decision table: activation only
for the contract action, deactivation on the same action with `enabled=false`,
and ignore for a foreign or missing action.

Debug and QA assembles and lint pass for `:app` and `:pc-control`.

### Reboot recovery: verified

`adb reboot` was issued while the extension held `activated=true` and job 7201
was scheduled. Wireless debugging temporarily disappeared during boot and then
returned through mDNS at `192.168.100.69:40859`. With
`sys.boot_completed=1`, the extension preferences still contained
`activated=true`, `expires_at`, and encrypted `iv` and `token` values. No
plaintext session token was present.

`dumpsys jobscheduler` showed persisted periodic job `u0a442/7201` for
`PcControlSyncJobService`, with the expected 15-minute interval and a RUNNABLE
standby entry. The Linkora extension produced no crash-buffer entries. This
verifies recovery after a real device reboot. Package-replacement recovery also
passes: after `adb install -r`, activation remained enabled and job 7201 stayed
registered.

## 9. Phase 3: local PC transport (host and device verified)

### What ships

Modules unchanged in shape: `:pc-control-contract` (protocol, crypto, HTTP server,
address policy), `:pc-control` (headless extension: activation, LAN listener,
discovery responder, broker session), `:app` (authority: session, pairing, read
snapshots, audit, relay over the Phase 1 AIDL), `pc-companion/` (Node 20+ PC
client with a loopback-only management page).

Phone side, when the user has enabled PC Control and a session is valid:

- TCP listener on `PcControlTransport.DEFAULT_PORT` (47824), bound to exactly one
  site-local IPv4 address of an up, non-loopback, non-virtual interface
  (`pc-control-contract/.../PcControlLanAddress.kt:24-58`).
- UDP discovery responder on 47823 that answers only the literal probe
  `LINKORA-PC-DISCOVER/1` with `LINKORA-PC-HERE/1 <port> <protocol> <label>`; no
  code, token or session material in the reply.
- Foreground service, type `dataSync`, with a low-importance notification.

PC side:

```
cd pc-companion && npm start            # UI on http://127.0.0.1:47825
npm start -- --port 47825 --name laptop # explicit port / machine name
npm test                                # 22 protocol + UI tests
```

The management page listens on `127.0.0.1` only. The user types the phone's LAN
address (shown in the phone's PC Control screen) and the 8-character pairing code,
then reads status, projects, runtime, recent logs and database status.

Pairing is ECDH over P-256 with HMAC proofs; the session key is derived with
HKDF-SHA256 under fixed labels. Requests carry a base64url `pct/1` envelope
header with a per-request HMAC over method, path, query, timestamp and nonce;
replies are AES-256-GCM sealed with a key and IV the phone chooses per reply.
There is no bearer token in any URL, log, intent, notification or preference in
plaintext, and no cloud relay.

### Threat model (STRIDE, ranked)

| Entry point | Threat | Control |
| --- | --- | --- |
| Extension ↔ main app Binder | Spoofed caller | Signature permission `top.linkora.permission.PC_CONTROL_BROKER_QA`, UID + package + signing-certificate check before parsing |
| LAN TCP 47824 | Spoofing a paired PC | Per-request HMAC with the pairing-derived key; unknown client -> 401, never a read |
| LAN TCP 47824 | Tampering / replay | GCM tag on replies; per-client nonce cache (256), ±60 s timestamp window, monotonic rate tokens (20 per 10 s) |
| LAN TCP 47824 | Disclosure | Binds only site-local IPv4, refuses loopback/link-local/0.0.0.0/public at bind time; body caps, 8 concurrent connections, 5 s socket timeout |
| LAN TCP 47824 | DoS by an unpaired peer | Denials for one client are non-terminal; only `transport_disabled` / `transport_session_expired` close the socket, so a stranger cannot shut the listener down (pinned by `PcControlLanListenerTest`) |
| UDP 47823 | Information leak | Fixed reply format, no identifiers beyond port/protocol/label; matches one literal request string |
| PC UI 127.0.0.1:47825 | DNS rebinding / CSRF from a web page | Loopback bind plus `Host` allow-list (`lib/ui.js`); foreign `Host` -> 403 |
| Phone storage | Session theft | Phase 2 AndroidKeyStore AES-GCM at rest; paired-client secrets stored encrypted; audit holds ids and outcomes only |
| Capability surface | Elevation of privilege | Pinned read-only path allow-list (`/v1/status`, `/v1/projects`, `/v1/runtime`, `/v1/logs`, `/v1/database`); any other path 404, non-GET 405; no file, log-write, shell, project or tunnel capability exists |

AuthN/AuthZ decisions: the phone stays the authority. The extension holds no
secret; it relays each request over Binder, the app verifies client id + proof,
applies the capability allow-list, reads its own repositories and returns a
sealed reply. Revoking all PCs disables PC access and deactivates the extension,
which clears the session, cancels job 7201 and stops the listener
(`PcControlSettingsViewModel.revokeAll`, `PcControlActivationReceiver`).
Expiry is enforced twice: the app rejects an expired session
(`transport_session_expired`) and the extension's expiry poll stops the service.

### Fixes made during closeout

- The extension bound a real `ServerSocket` and `DatagramSocket` but did not
  declare `android.permission.INTERNET`. Android gates every AF_INET socket on
  that permission, so the listener would have failed on a real phone. Added to
  `pc-control/src/main/AndroidManifest.xml` with the local-only rationale; the
  merged QA manifest now lists it.
- `PcControlLanListener`'s terminal-reply decision became
  `isTerminalReply(body)`, pinned by `PcControlLanListenerTest`: session-ending
  codes close the listener, a 401/404/rate-limit aimed at one client does not.
- Android 12 rejected the foreground-service start made from the activation
  receiver. The signed main app now opens a no-display, signature-protected
  extension activity, which starts the private listener service from a valid
  foreground state and closes immediately.
- The expiry poll previously ran before the broker handshake saved its new
  session and stopped the listener as `expired`. It now starts only after the
  handshake succeeds.
- The AIDL `transport()` and `transportState()` methods had callback properties
  with the same names, causing recursive `StackOverflowError` crashes on the
  first real device message. The callbacks now have distinct names.

### Merged manifest evidence

`pc-control/build/intermediates/merged_manifest/qa/processQaMainManifest/AndroidManifest.xml`
(package `top.linkora.extension.pccontrol.qa`):

- No launcher activity or icon. The only activity is the no-display activation
  trampoline, exported behind the QA signature permission.
- `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`.
- `PcControlLanService` not exported, `foregroundServiceType="dataSync"`;
  `PcControlActivationReceiver` exported with
  `android:permission="top.linkora.permission.PC_CONTROL_BROKER_QA"`;
  boot/package-update receiver not exported.
- `<queries>` limited to the QA main app package.

`app/build/intermediates/merged_manifest/qa/processQaMainManifest/AndroidManifest.xml`
(package `top.linkora.mobile.pccontrolqa`): declares the QA signature permission,
keeps `PcControlBrokerService` exported only behind it, and queries the QA
extension package. Production IDs and permissions are untouched.

### Listener lifecycle evidence

| State | Evidence |
| --- | --- |
| Disabled / revoked | `PcControlActivationReceiver` deactivation path clears the session, cancels job 7201, stops the listener (`PcControlLanService.kt:202-204`); `revokeAll` also sets `enabled=false` |
| Expired | The expiry poll stops the service when the session is gone or past its TTL (`PcControlLanService.kt:40-55`); the app replies `transport_session_expired`, which `PcControlLanListener.isTerminalReply` treats as terminal |
| Not approved | `PcControlLanService.kt:78` stops on `not activated`; engine tests cover disabled/expired requests |
| Valid session only | listener opens only after the broker session reports connected (`PcControlLanService.kt:91-105`) |
| No LAN address | `openListener` reports `ERROR` and stops rather than binding a fallback address |
| Network change | `registerDefaultNetworkCallback` rebinds on `onAvailable`/`onLost` (`PcControlLanService.kt:163-173`) |
| Process death / reboot | boot and package-replaced receivers plus persisted job 7201 restart activation and the listener |
| Service teardown | `onDestroy` closes the TCP listener and the discovery socket (`PcControlLanService.kt:213-217`) |
| Companion bind | UI server binds `127.0.0.1`; test asserts the listening address and that a foreign `Host` is refused |

### Tests run (host)

After the physical-device fixes, the complete Android gate was run fresh:

`./gradlew :pc-control-contract:testDebugUnitTest :app:testDebugUnitTest
:pc-control:testQaUnitTest :app:assembleQa :pc-control:assembleQa
:pc-control-contract:lintDebug :app:lintQa :pc-control:lintQa`
-> BUILD SUCCESSFUL. Test XML reports contract 77, app 27, and extension 23,
with 0 failures, 0 errors, and 0 skipped. All requested assembles and lint tasks
passed.

`pc-companion`: `npm test` -> 22/22 (pairing, authenticated reads, replay,
revoked/expired/disabled answers, secret-free wire, loopback-only bind, UI
allow-list). `npm run` start was launched once on an ephemeral port, probed,
found listening on `127.0.0.1` only, foreign `Host` -> 403, and stopped cleanly.

### Device verification: passed (TECNO LG7n, Android 12)

The physical pass used wireless ADB serial
`adb-0899237324000471-YlFOjM._adb-tls-connect._tcp`, phone address
`192.168.100.69`, and PC address `192.168.100.42`. Only
`top.linkora.mobile.pccontrolqa` and `top.linkora.extension.pccontrol.qa` were
reinstalled. Production `top.linkora.mobile` remained installed at versionCode
11 and was never cleared, replaced or removed.

| Check | Device evidence |
| --- | --- |
| Signed boundary | App and extension signer SHA-256 digests matched; unsigned shell access to the protected component was denied |
| User activation | Toggle moved `Off` -> `Ready`; service had `isForeground=true`, notification id 7301 and `PROC_STATE_TOP` approval |
| LAN bind | Phone showed `http://192.168.100.69:47824`; `ss` showed one listener bound to that private address |
| UDP discovery | PC received `LINKORA-PC-HERE/1 47824 2 TECNO LG7n` from `192.168.100.69:47823` |
| Pairing | Companion `POST /api/pair` returned HTTP 200, `state=connected`, `paired=true` |
| Read-only report | Companion received project, runtime, recent log and MariaDB status; its HTML showed Linkora Starter, Node.js, PHP and MariaDB |
| Audit | Phone listed `pairing_succeeded` and successful reads for status, projects, runtime, logs and database |
| Revocation | `Revoke all PC access` changed the phone to `Off`, removed TCP 47824, and companion refresh changed to `disconnected`/`transport_unreachable` |
| Stability | No `AndroidRuntime` fatal entries after the callback and expiry fixes |

The TECNO ROM blocks `MY_PACKAGE_REPLACED` auto-start with `AutoStart Limit`.
The screen now reports `Connecting` unless the listener is actually running;
opening PC Control and toggling or using `Reconnect extension` starts it through
the compliant no-display activation path. This OEM recovery limitation does not
leave a listening socket or grant access silently.

### Production untouched, rollback

Only QA application IDs were built and referenced; `top.linkora.mobile` was
never installed over, cleared, uninstalled or modified. Phase 3 is additive:
reverting the Phase 3 files and rebuilding restores Phase 2 behaviour, and
disabling PC Control on the phone removes the listener and session immediately.

### Limitations and remaining risks

- The companion takes the phone address manually; the phone answers UDP
  discovery probes, but the PC UI has no auto-discovery button yet.
- Discovery replies are unauthenticated by design (they carry no secret); a LAN
  attacker can learn that a phone runs Linkora and its port.
- If Wi-Fi moves to a network with no site-local address, the listener stops and
  is restarted by job 7201 (15 min) or the next activation, not instantly on
  reconnect.
- Android 15+ restricts `dataSync` foreground services started from
  `BOOT_COMPLETED`; this build targets the tested Android 12 device and would
  need a review before targeting API 35.
- The companion keeps the session in memory only; restarting it needs the
  pairing code again (by design, no secret at rest on the PC).

## 10. Phase 4: server management, final evidence

### 10.1 What the phone exposes to a paired PC

| Method | Path | Effect | Gate |
| --- | --- | --- | --- |
| POST | `/v1/status` | phone, project, runtime summary | session + `status.readonly` |
| POST | `/v1/projects` | project list and active project | session + `status.readonly` |
| POST | `/v1/runtime` | Node/PHP runtime state | session + `status.readonly` |
| POST | `/v1/logs` | bounded recent log lines | session + `status.readonly` |
| POST | `/v1/database` | MariaDB state, never its contents | session + `status.readonly` |
| POST | `/v1/server/start` | start the active project server | session + `servers.manage` |
| POST | `/v1/server/stop` | stop the active project server | session + `servers.manage` |
| POST | `/v1/server/restart` | restart the active project server | session + `servers.manage` |
| POST | `/v1/database/start` | start bundled MariaDB | session + `servers.manage` |
| POST | `/v1/database/stop` | stop bundled MariaDB | session + `servers.manage` |

The path is the whole request. No id, path, command, environment variable or
argument travels from the PC, and the broker maps each path to one typed call in
the app (`ProjectServerService`, `NodeRuntimeService`, `PhpRuntimeService`,
`MariaDbRuntimeService`). Management replies are sealed and bounded:
`200 {action, accepted, runtime, message, at}` or `409 {code, message}` when the
action is unavailable (for example an Android 12 background-start refusal). Each
attempt is written to the redacted audit ring.

### 10.2 Six-state connection model (corrected)

`Connected`, `Incompatible`, `Unauthorized`, `ApprovalRequired`, `Unavailable`,
`Disconnected` (`PcControlConnectionState.kt`). Correction in this pass: the two
states that mean "the phone does not approve this extension"
(`ApprovalRequired`, `Unauthorized`) now clear the stored session, clear local
activation, cancel the periodic job and stop the LAN listener, so no later sync
or restart can re-arm it.

### 10.3 Regression fixed during the device pass

Observed 2026-12-03 on the QA build then installed: with one PC paired,
"Remove" deleted the pairing (`client_removed · ok` in the audit) but the app
kept PC Control enabled with a live session. Loopback evidence after the tap:
`/proc/net/tcp` still showed `192.168.100.69:47824` in state `0A` and the audit
gained `transport_started · ok` at 19:39 — the screen's own reactivation had
re-armed the listener, and the extension also treated any service start as
activation.

Fixes:

- `PcControlRevocation.removeEndsSession` (app) — removing the **last** paired PC
  now revokes the transport: `revokeAll()`, `sessionStore.setEnabled(false)`,
  extension `STOP`. Removing one of several PCs keeps the session.
- `PcControlLanResume.decide` (extension) — only the explicit
  signature-protected start action may activate; a start with no action can keep
  an activated listener alive but never create one; `STOP` always wins.
- `PcControlLanService.retire` — revoke, expiry, missing session and broker
  refusal now clear activation and cancel the sync job, not just the socket.
- `PcControlSyncJobService` — `ApprovalRequired`/`Unauthorized` clear the
  session, activation and job and stop the LAN service.

Regression tests: `PcControlReactivationTest` (app, 2 new cases) and
`PcControlLanListenerTest` (extension, 4 new cases) pin these decisions.

### 10.4 Test and build evidence (2026-12-03)

```
./gradlew :pc-control-contract:testDebugUnitTest :app:testDebugUnitTest \
  :pc-control:testQaUnitTest :app:assembleQa :pc-control:assembleQa
  -> contract 86, app 46, extension 31 unit tests; 0 failures; build successful

cd pc-companion && npm test
  -> 35 tests, 35 pass, 0 fail
```

Earlier in the same worktree: debug + QA assemblies and five lint tasks green.

### 10.5 Physical-device pass (QA packages only)

TECNO LG7n, Android 12, serial `adb-0899237324000471-YlFOjM._adb-tls-connect._tcp`,
phone `192.168.100.69`. Installed `top.linkora.mobile.pccontrolqa` and
`top.linkora.extension.pccontrol.qa` only. The previously installed QA build was
signed with an older debug key, so both QA packages were uninstalled and
reinstalled (their data was cleared as a result). Production `top.linkora.mobile`
was never installed over, cleared or stopped and still reports `versionCode=11`.

| Check | Result |
| --- | --- |
| Enable PC Control | Passed — `192.168.100.69:47824` listening (`0A`), LAN service running |
| Disable PC Control | Passed — no `47824` listener, 0 LAN services, sync job cancelled (`cmd jobscheduler run -f` → "Could not find job") |
| Relaunch app while disabled | Passed — no listener, no service |
| Closed for a full sync interval | Passed — sampled every 30 s for 16 min (`PERIOD_MS` = 15 min): 0 listeners, 0 services throughout |
| Production untouched | Passed — `versionCode=11` |

### 10.6 Not verified on the device in this pass

Pairing and the five management actions were verified on the host harness
(`PcControlTransportTest`, golden vectors, companion tests) and not re-run on the
phone: pairing needs a fresh code typed into the companion, and the automated
pairing request was declined by the change-review gate on this run. Re-run with:

```
cd pc-companion && node bin/linkora-pc.js --port 47825
curl -sS -X POST http://127.0.0.1:47825/api/pair \
  -H 'Content-Type: application/json' \
  -d '{"phone":"<phone-ip>","port":47824,"code":"<code from PC Control>","name":"<pc-name>"}'
```

### 10.7 Residual risks

- A phone with PC Control enabled and zero paired PCs still listens after the
  first enable (that is the pairing window). Removing the last pair is now a
  revocation, so this only lasts until the user removes a pair or disables.
- Android 15+ `dataSync`-from-boot restriction is unreviewed (device is Android 12).
- On this TECNO ROM, package replacement needs PC Control reopened because
  OEM auto-start blocks `MY_PACKAGE_REPLACED` in some builds.
- Companion keeps the pairing secret in memory; restarting it needs the code again.

---

## 11. Architecture Correction, Phone Telemetry & Linkora Panel Pass

1. **Bridge hardening:** HMAC proof precedes `sessionId`/expiry checks; pairing is single-use per code and rate-limited per remote IP without burning attempts on malformed inputs; `lastSeen` updates post-auth only; `servers.manage` capability is enforced per paired client; disabling PC Control revokes all paired PCs and rotates `transportId`; `PcControlSessionStore.access()` no longer auto-renews expired sessions; `backup_rules.xml` / `data_extraction_rules.xml` exclude PC Control preference XMLs; `PcControlReactivation` requires a trusted signed extension before requesting activation.
2. **Truthful non-root phone telemetry (`PhoneTelemetry.kt`, `PcControlReadOnlySource.kt`):** Added `/v1/overview`, `/v1/processes`, `/v1/storage`, `/v1/network`, `/v1/events`, `/v1/devices`, `/v1/settings` plus source-filtered `/v1/logs`, project readiness (`ProjectWorkspaceManager.inspectAllWorkspaces()`), signed `RuntimePacks.inspect*` states, Linkora-owned `/proc` child tree, non-root `NetworkInterface` + Linkora-owned listening ports, and redacted audit events. Unavailable Android metrics stay `null`.
3. **Linkora Panel (`pc-companion/`):** Linkora-branded desktop/mobile UI with explicit Android phone host identity, 9 views, fixed allowlisted capability-gated controls, loading/empty/error/offline/revoked/expired states, external `/app.css` + `/app.js` + `/panel-renderer.js` under `script-src 'self'; style-src 'self'`, and JSON/`Origin` CSRF enforcement across `/api/pair`, `/api/action`, `/api/refresh`, and `/api/disconnect`.
4. **Core decoupling:** Removed `PcControlProjectStatus` from `ProjectWorkspaceViewModel` so project selection and runtime execution are free of PC Control references.

### 11.1 Host verification results

- `:pc-control-contract:testDebugUnitTest`: 90 tests passed, 0 failures, 0 skipped.
- `:app:testDebugUnitTest`: 52 tests passed, 0 failures, 0 skipped.
- `:pc-control:testQaUnitTest`: 31 tests passed, 0 failures, 0 skipped.
- `:pc-control-contract:lintDebug`, `:app:lintQa`, `:pc-control:lintQa`: passed (0 errors).
- `:app:assembleQa`, `:pc-control:assembleQa`: passed.
- `npm test --prefix pc-companion`: 37 tests passed, 0 fail.

### 11.2 Not physically verified on device in this pass

No Android device was attached to this host environment during this pass. Physical-device re-checks still required before store release: live `/proc/<pid>` telemetry across Static/Node/PHP/MariaDB/Connector processes, `StatFs` + `ActivityManager.MemoryInfo` + `BatteryManager` + thermal readout, LAN discovery/pairing/dashboard round-trip from `linkora-pc`, per-PC `servers.manage` toggle on the phone screen, and Android 12–15 runtime/background-service behavior with `.pccontrolqa` / `.qa` builds.

