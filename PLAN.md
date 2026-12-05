# Linkora PC Control extension

> Current architecture (2026-12-03): the optional Android extension runs the
> LAN web server on the phone. A PC or laptop opens the phone's URL in a normal
> browser; it does not install or run a companion service. Enabling Server
> Management in Linkora is the authorization boundary, and the visible PC
> pairing flow has been retired. Earlier phase notes below are historical.

## Goal and users

Linkora on Android is the authority for a user's projects, runtimes, logs,
databases and tunnels. Some users also want to work from a PC. The optional
PC Control extension will eventually let a PC reach that local Linkora state
through a separately installed, signature-bound Android component.

Phase 1 builds the foundation only: a versioned Binder contract, a
signature-protected broker in the main app, and a headless extension client that
performs and reports a handshake. "Working" means both APKs install, the
extension has no launcher entry, the broker answers the extension and refuses
every other caller, and all module tests and debug builds pass.

## Scope

In scope for this phase:

- `:pc-control-contract` library module (AIDL, wire codec, negotiation,
  caller policy, certificate normalization).
- `:pc-control` headless application module, application ID
  `top.linkora.extension.pccontrol`, no launcher activity or icon.
- Broker service in the main app (`top.linkora.mobile.pccontrol`) protected by a
  custom `signature` permission with UID, package and certificate checks before
  caller payloads are parsed.
- Extension client state: connected, incompatible, unauthorized, unavailable,
  disconnected.
- Unit tests, adb verification procedure, debug assembly and lint.

Out of scope and deliberately not built now: networking, cloud relay, pairing,
dashboards, remote commands, access to projects, files, logs, secrets, runtime
control or databases, third-party plugin APIs, release signing or publishing.

## Architecture

- **Contract module** `:pc-control-contract`, namespace
  `top.linkora.pccontrol.contract`, minSdk 26. Holds the AIDL interface
  `IPcControlBroker` (`protocolVersion()`, `hello(String)`,
  `capabilities()`), a deterministic line-based wire codec (`pcc/1` header,
  `key=value` lines with escaping and a payload size cap), message types with
  unknown-field retention, protocol negotiation, signer-digest normalization
  and the pure caller-authorization policy. Pure Kotlin so JVM unit tests cover
  the protocol without Android.
- **Broker** in `:app`, package `top.linkora.mobile.pccontrol`, service
  `PcControlBrokerService`. Exported, protected by
  `top.linkora.permission.PC_CONTROL_BROKER` (`protectionLevel="signature"`).
  `PcControlBroker.onTransact` verifies calling UID, package list, permission
  and SHA-256 signing-certificate set before `super.onTransact` touches the
  caller's parcel. `PcControlBrokerProtocol` stays pure and testable.
- **Extension client** in `:pc-control`, package
  `top.linkora.extension.pccontrol`: explicit `bindService` to
  `top.linkora.mobile/.pccontrol.PcControlBrokerService`, broker package and
  signer verification, handshake over the contract, and a five-state model in
  `PcControlConnectionTracker`. No Android UI, networking or commands.
- **Data flow:** PC software (later phases) -> extension -> Binder transaction
  -> broker authorization -> protocol handler -> serialized response. Nothing
  but protocol metadata crosses the boundary in this phase.
- **Auth:** manifest permission is the first gate; the broker re-checks from the
  binder thread because the permission alone does not prove the caller is the
  expected package or signer. Both apps must be signed with the same
  certificate (debug builds share the debug keystore).
- **Hosting:** ordinary APKs; `./gradlew :app:assembleDebug :pc-control:assembleDebug`.
  No Vault variables, no credentials, no network access.

## Risks and assumptions

- Assumption: both APKs are signed with the same key in every distribution
  channel, as runtime packs are today. A different-signer extension is rejected
  by design.
- Assumption: protocol versions are cumulative; a newer client may speak an
  older broker's version, and unknown response fields are ignored and retained.
- Risk: `onBind` does not reliably expose the calling UID, so authorization
  lives in `onTransact`; the service's manifest permission blocks binding first.
- Historical Phase 1 risk: physical-device execution was initially unavailable.
  The later QA hardware pass is recorded in `docs/pc-control-verification.md`
  sections 8-9.
- Risk: lint treats a missing application icon as a warning; the headless
  extension intentionally has no icon.

## Phase 1: Foundation handshake

Goal: a headless extension that performs a versioned, signature-verified
handshake with the main app and reports its state.

- [x] Add `:pc-control-contract` library with `IPcControlBroker.aidl`.
- [x] Add wire codec, message types, negotiation, caller policy and signer normalization.
- [x] Add `:pc-control` headless application with no launcher component.
- [x] Add signature-protected `PcControlBrokerService` with pre-parse caller verification.
- [x] Add extension client with connected/incompatible/unauthorized/unavailable/disconnected states.
- [x] Add focused unit tests for compatibility, serialization, unknown fields, versions, authorization, certificates and disconnect.
- [x] Add adb verification procedure and instrumentation probe; pass lint and debug assembly.

Acceptance: `./gradlew :pc-control-contract:test :app:testDebugUnitTest
:pc-control:testDebugUnitTest :app:lintDebug :pc-control:lintDebug
:pc-control-contract:lintDebug :app:assembleDebug :pc-control:assembleDebug` passes,
the built extension APK declares no launcher activity, and on a device the
instrumentation probe reports a connected handshake while the shell UID is
refused.

## Phase 2: User-approved local sessions

Goal: the user explicitly enables PC Control on the phone and the extension gets
a short-lived local session.

- [x] Settings surface in the main app to enable/disable PC Control per device.
- [x] Session tokens with expiry and revocation, stored encrypted on device.
- [x] Capability grants negotiated through the existing `capabilities()` method.
- [x] Extension activation flow that survives reboots without a launcher icon.
      Device-verified through enable, disable, revoke and package replacement;
      the delivery fix is `PendingIntent`-based because this ROM drops an
      explicit cross-app broadcast. Reboot recovery is device-verified: after
      Android completed boot, activation and encrypted session state remained
      present and persisted job 7201 was registered. See
      `docs/pc-control-verification.md`.
- [x] Rotation and removal handling for paired PCs (removal in Phase 3; the
      Phase 2 approval itself is still revoked only through disable/revoke).

Acceptance: a user can turn PC Control on, see the connected extension state,
revoke it, and no data is reachable before approval.

## Phase 3: Local PC transport

Goal: a PC can read project and runtime status over the local network after the
Phase 2 approval.

- [x] Local-only transport (no cloud relay) with mutual authentication.
      The extension binds one site-local IPv4 address; the PC proves possession
      of its pairing secret on every request and the phone's reply is sealed
      with a key only that PC can derive.
- [x] Read-only project, runtime, log and database status endpoints.
      `/v1/status`, `/v1/projects`, `/v1/runtime`, `/v1/logs`, `/v1/database`
      are a pinned allow-list served from the main app's own repositories.
- [x] Audit log of PC actions in the main app.
      Bounded ring of 200 redacted events in the app's private preferences.
- [x] End-to-end tests with the PC companion's handshake implementation.
      Fixed Java-to-Node golden vectors plus a fake-phone harness that speaks
      the real pairing and sealed-request protocol over sockets.

Host and physical-device verification are complete (see
`docs/pc-control-verification.md` §9). A PC on the same network paired with the
TECNO Android 12 phone, read live project/runtime/log/database status, and the
phone showed every action in its audit list. Revocation changed the phone to
Off and closed the LAN listener. UDP discovery and the loopback-only companion
UI also passed on the real network.

## Phase 4: PC server management

Goal: the paired PC can do the few operational things a developer actually wants
from a desk — start, stop and restart the active project server, start and stop
the bundled MariaDB, and read fresh logs — without any shell, file or process
surface.

- [x] Fixed, typed management protocol.
      `/v1/server/start`, `/v1/server/stop`, `/v1/server/restart`,
      `/v1/database/start`, `/v1/database/stop`. The path is the whole request:
      no id, path, command or argument travels from the PC, and the broker maps
      each path to one existing app call (`ProjectServerService`,
      `MariaDbRuntimeService`). Every management call requires the
      `servers.manage` capability, the same sealed request proof, the replay
      window and a live unexpired session.
- [x] Management results are structured and sealed.
      `200` with `{action, accepted, runtime, message, at}` or `409` with a code
      and human-readable reason (for example an Android 12 background-start
      refusal), never a stack trace; every attempt is audited.
- [x] Companion dashboard with working controls.
      Start/Stop/Restart for the active project server and MariaDB start/stop,
      disabled unless the phone advertised `servers.manage` and the session is
      connected; refreshable recent logs and database status.
- [x] Discovery with a manual fallback.
      `/api/discover` finds phones that answer the LAN probe, preselects one and
      keeps a typed address available; no stale default address is prefilled.
- [x] Six-state connection model, now fail-closed.
      `Connected`, `Incompatible`, `Unauthorized`, `ApprovalRequired`,
      `Unavailable`, `Disconnected`. A state that means the phone does not
      approve this extension (`ApprovalRequired`, `Unauthorized`) ends the
      local session, cancels the periodic job and stops the LAN listener.
- [x] Removal of the last paired PC is a revocation.
      Device pass 2026-12-03 found that "Remove" on the only paired PC kept the
      session enabled, so the next screen refresh re-armed the listener and
      `47824` came back. Removing the last paired PC now clears the session,
      disables PC Control and tells the extension to stop.
- [x] Only an explicit start can open the listener.
      A redelivered intent or a process restart with no action may keep an
      already-activated listener alive but can never create one; the broker
      handshake still retires activation when no session is approved.

Host verification is complete (contract 86, app 46, extension 31 unit tests;
companion 35; QA assemble and lint green). The physical-device pass on
2026-12-03 verified enable → `47824` listening → disable → listener closed, no
LAN service and no scheduled job, and a relaunch left it closed. Pairing and the
five management actions were exercised on the host harness only; re-running them
on the phone needs a pairing code typed on both sides (see §10.6 of
`docs/pc-control-verification.md`).

## Architecture Correction & Linkora Panel (current pass)

Product invariant: the Android phone is always the server hosting all Linkora
projects, runtimes, and databases. `:pc-control` is an optional runtime-like
extension whose absence or disablement never affects core workloads, and
`pc-companion` ("Linkora Panel") is only a remote dashboard/controller for
Linkora-owned phone workloads (no PC hardware metrics or arbitrary shell APIs).

- [x] Pre-auth DoS, capability, revocation, and backup hardening.
      HMAC proof is verified before session ID mismatch or expiry checks so
      unauthenticated LAN requests return `401` and never emit `SESSION_EXPIRED`
      or kill the listener; pairing closes on first success; malformed pairing
      bodies do not burn attempts; `lastSeen` updates only post-proof; per-client
      `servers.manage` capability is enforced; `setEnabled(false)` revokes
      clients and rotates `transportId`; `PcControlSessionStore.access()` no
      longer silently mints expired sessions; Android backup XML excludes
      `pc_control.xml` and `pc_control_transport.xml`.
- [x] Truthful non-root phone telemetry across 12 read-only endpoints.
      Added `/v1/overview`, `/v1/processes`, `/v1/storage`, `/v1/network`,
      `/v1/events`, `/v1/devices`, `/v1/settings` alongside updated `/v1/status`,
      `/v1/projects`, `/v1/runtime`, `/v1/logs`, and `/v1/database` (all gated by
      `status.readonly` + HMAC/AES-GCM). Reports phone identity, RAM, StatFs
      storage + Linkora folders, battery/thermal, app uptime, non-mutating
      project inspections, signed `RuntimePacks` install/integrity state,
      Linkora-owned `/proc` child tree, `NetworkInterface` + Linkora-owned
      listening ports, and redacted logs/events. Unavailable non-root fields stay
      `null`.
- [x] Linkora Panel branding and strict loopback security.
      Reworked `pc-companion` into the Linkora-branded (cream/grid/oxblood)
      Linkora Panel with responsive desktop/mobile navigation across 9 views
      (Overview, Projects, Runtimes, Processes, Storage, Network & Ports,
      Logs & Events, Device & Connection, Settings), strict `script-src 'self'`
      and `style-src 'self'` CSP, and JSON/`Origin` CSRF checks on all state-
      changing loopback POST routes (`/api/pair`, `/api/action`,
      `/api/refresh`, `/api/disconnect`).
- [x] Core project decoupling from PC Control.
      Removed `PcControlProjectStatus` coupling from `ProjectWorkspaceViewModel`;
      `PcControlReadOnlySource` inspects project workspaces read-only, and
      reactivation refuses to trigger when the extension is absent or untrusted.


