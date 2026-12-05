# PC Control Phase 3: security findings report

Scope: the local PC transport added in Phase 3 (extension LAN listener, app
authority/pairing/audit, `pc-companion`). Method: STRIDE walk of every entry
point plus targeted source review of authn, authz, crypto, parsing and lifecycle.
Architecture and control detail: `docs/pc-control-verification.md` §9.

## Findings

| # | Severity | Finding | Evidence | Status |
| --- | --- | --- | --- | --- |
| 1 | High (functional, security-relevant) | Extension created an AF_INET `ServerSocket` and `DatagramSocket` with no `INTERNET` permission, so the LAN-only listener could not bind on a real phone; the intended "no fallback bind" control would have failed open into a dead feature instead of a clear error | `PcControlHttpServer.kt:55-75`, `pc-control/src/main/AndroidManifest.xml` | Fixed; merged QA manifest lists the permission; `assembleQa` + `lintQa` pass |
| 2 | Low (DoS) | A stranger's denial (401/404/rate-limit) could have been mapped to listener shutdown, letting any LAN peer kill the service | `PcControlLanListener.kt` | Fixed and pinned: only `transport_disabled` / `transport_session_expired` are terminal (`PcControlLanListenerTest`, 2 tests) |
| 3 | Low (info leak, accepted) | UDP discovery answers `LINKORA-PC-DISCOVER/1` unauthenticated, revealing port, protocol and label | `PcControlDiscoveryResponder` | Accepted: no secret, id or address in the reply; documented |
| 4 | Low (accepted) | Listener stops when the phone moves to a network with no site-local address; restart waits for job 7201 or next activation | `PcControlLanService.kt:115-148` | Accepted: preferring "down" over "bind something else" is the conservative control |
| 5 | Medium (future platform) | Android 15+ restricts `dataSync` services started from `BOOT_COMPLETED` | `PcControlLanService` | Open for API 35 targeting; tested device is Android 12 |
| 6 | Info | Companion has no automatic discovery in older builds; `/api/discover` with a manual fallback now covers it | `pc-companion/lib/discovery.js`, `pc-companion/lib/ui.js` | Mitigated in Phase 4 |
| 7 | High (lifecycle) | Removing the last paired PC left PC Control enabled with a live session, so the screen's reactivation re-armed the listener (`47824`) after the user removed their only paired PC | `PcControlRevocation` in `app/.../pccontrol/PcControlReactivation.kt`, `PcControlSettingsViewModel.removePc` | Fixed; pinned by `PcControlReactivationTest` (2 cases) and re-verified on the phone |
| 8 | Medium (lifecycle) | The extension treated any service start, including a redelivered intent or process restart, as activation, so a revoked phone could come back without a new approval | `PcControlLanResume.kt`, `PcControlLanService.onStartCommand` | Fixed; pinned by `PcControlLanListenerTest` (4 cases) |
| 9 | Medium (lifecycle) | `ApprovalRequired`/`Unauthorized` cleared the stored session but left activation and the periodic job in place, so the next sync could retry and restart the listener | `PcControlSyncJobService`, `PcControlLanService.retire` | Fixed; activation, job and service now end together |

Phase 4 management surface review: five fixed POST paths, each mapped to one
typed app call, gated on a live session plus `servers.manage`; the request body
carries no argument that could name a command, file, project path or
environment; failures return a bounded `409` with a code, never a stack trace.
No shell, arbitrary process, file read/write, credential or environment surface
was added.


No auth bypass, plaintext secret, public/loopback bind, injection sink, or
unbounded input path was found in the reviewed code.

## Follow-up Hardening Pass

| Area | Fix applied | Evidence | Status |
| --- | --- | --- | --- |
| Pre-auth listener DoS | Verified client HMAC proof before session-ID mismatch or expiry (`401` pre-auth; `SESSION_EXPIRED` / `403` post-proof only) | `PcControlRequestAuth.kt`, `PcControlTransportEngine.kt`, `PcControlTransportEngineTest` | Fixed |
| Pairing & `lastSeen` | Closed pairing window immediately after success; avoided burning attempts on malformed pre-decode envelopes; updated `lastSeen` only after HMAC verification | `PcControlTransportEngine.kt`, `PcControlTransportController.kt`, `PcControlTransportEngineTest` | Fixed |
| Per-client authorization | Enforced `status.readonly` and `servers.manage` in `PcControlTransportEngine`; persisted capabilities in `PcControlTransportStore`; exposed per-PC toggle & pairing scope in `LinkoraApp` | `PcControlTransportEngine.kt`, `PcControlTransportStore.kt`, `PcControlSettingsViewModel.kt`, `LinkoraApp.kt` | Fixed |
| Revoke & expiry guarantees | Disabling PC Control calls `revokeAll()` (revokes paired PCs and rotates `transportId`); `PcControlSessionStore.access()` no longer auto-mints expired sessions; reactivation requires trusted extension | `PcControlSessionStore.kt`, `PcControlSettingsViewModel.kt`, `PcControlReactivationTest` | Fixed |
| Secret backups & redaction | Excluded `pc_control.xml` and `pc_control_transport.xml` from `backup_rules.xml` & `data_extraction_rules.xml`; extended `PcControlRedaction` for JSON fields, `--token`, `jdbc:` URLs, and audit newlines | `backup_rules.xml`, `data_extraction_rules.xml`, `PcControlRedaction.kt`, `PcControlTransportTest` | Fixed |
| Panel CSRF & strict CSP | Enforced `acceptsPost()` JSON/`Origin` checks on `/api/refresh` and `/api/disconnect`; moved Panel assets to `/app.css`, `/app.js`, `/panel-renderer.js` under `script-src 'self'; style-src 'self'` | `pc-companion/lib/ui.js`, `pc-companion/test/ui.test.js`, `pc-companion/test/management.test.js` | Fixed |

## Controls verified by test

- Pairing uses P-256 ECDH + HKDF-SHA256; requests carry an HMAC envelope header,
  replies are AES-256-GCM sealed (`PcControlTransportTest`, `GoldenVectorTest`,
  35 companion tests).
- Replay, stale timestamp, unknown client, revoked, expired and disabled
  requests are refused with distinct codes (`PcControlTransportTest`).
- Management requests are refused without `servers.manage`, without a live
  session, outside the replay window or for any path not in the five-path
  allow-list (`PcControlTransportTest`, companion `command` tests).
- Disable, revoke, expiry, removal of the last paired PC and an unapproved
  extension all end the listener with its activation and job
  (`PcControlLanListenerTest`, `PcControlReactivationTest`), verified on the
  phone as no `47824` listener for a full sync interval.
- Session secrets are AndroidKeyStore AES-GCM at rest; no bearer value appears
  in URLs, logs, intents, notifications or plain preferences.
- Companion UI binds `127.0.0.1` only and refuses a foreign `Host` (403).
- Body caps, connection cap, socket timeout and per-client rate tokens bound
  unauthenticated work.

## Scanner results

`gitleaks`, `semgrep`, `trivy`, `syft`: not installed on this machine and not
installed without approval. Substitute evidence: a regex scan of all new sources
and docs for cloud keys, PEM private keys, GitHub/Slack/OpenAI-style tokens found
nothing. `npm audit` is not applicable: `pc-companion` has zero dependencies and
no lockfile. Gradle dependencies are the project's existing pinned set; no new
dependency was added in Phase 3.

## Release-blocking criteria

Block a release on: any route that reads without a valid client proof; a
non-site-local or `0.0.0.0` bind; a session value in plaintext at rest, logs or
URLs; an unauthenticated peer being able to stop or exhaust the listener; or a
capability outside the read-only allow-list. None is open. Findings 5 and 6 are
tracked, not release-blocking for the Phase 3 target device.
