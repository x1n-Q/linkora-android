# Linkora Modular Platform Foundation

Status: Proposed architecture with an isolated QA proof of concept. No production migration is authorized by this document.

## Purpose

Linkora should be a lightweight Android hosting platform. Core owns shared infrastructure and policy. Independently installed runtime packages execute projects. Independently installed extensions add optional capabilities. A compatible package must not require a Linkora core release.

This proposal is based on the current `0.7.0` source and Android's application sandbox, package visibility, storage, Binder, native execution, and foreground-service constraints.

## Current source baseline

The current implementation is functional but not yet a modular platform:

- Core targets Android API 36 with a minimum of API 26.
- Node.js, PHP, MariaDB, and Connector are explicitly listed in `RuntimePacks.kt`, `RuntimePackCatalog.kt`, the manifest, UI state, and project lifecycle code.
- Runtime APKs are code-free payload containers. Core locates their packaged native libraries and starts those binaries with `ProcessBuilder` from core-owned foreground services. Runtime code therefore executes with Linkora core's UID and access, not the runtime APK's UID.
- Canonical and staged project files currently live in Linkora core storage. User-selected folders are imported through the Storage Access Framework.
- `top.linkora.module.BIND` discovers module services, but the contract combines runtimes, extensions, connectors, and panels into one enum. Generic modules are displayed, while Server Management is integrated through dedicated package names, permissions, contracts, and UI paths.
- The current module bind permission is signature-level. That is suitable for same-signer official packages, but it cannot be the interoperability gate for independently signed community packages.
- Project kinds and launch commands are compiled around Static, Node.js, and PHP.

These paths must remain operational during migration. They are compatibility implementations, not the target plugin API.

## 1. Core responsibilities and boundaries

Linkora Core owns:

- Project identity, metadata, storage-provider selection, import/export policy, and quotas. Core owns project bytes only for projects that select core-owned storage.
- Runtime and extension discovery, compatibility checks, trust presentation, user approvals, and grant revocation.
- Catalog synchronization and install/update handoff to Android.
- Session orchestration, local endpoint allocation, process status aggregation, logs, and audit history.
- A capability broker that authorizes every cross-package operation.
- The mobile UI shell and generic management surfaces.
- Legacy adapters that preserve existing functionality during migration.

Core does not own:

- Language-specific launch parsing, dependency installation, executable selection, or runtime environment construction.
- Extension feature implementations such as Minecraft management, clustering, remote management, monitoring, panels, DNS, tunnels, backups, or AI control.
- Third-party executable or DEX code loaded into the core process.
- A fixed list of runtime languages, extension categories, providers, package names, or repositories.

The only stable concepts in core are `runtime`, `extension`, `project`, `session`, `capability`, `grant`, `catalog`, and `trust`. Feature names remain package-provided data.

## 2. Runtime SDK and lifecycle

Each v2 runtime is an independently signed Android package with its own UID and a bound `RuntimeService`. Its native executable and libraries are embedded in its installed APK. The runtime service, not Linkora Core, launches and supervises them.

The runtime descriptor contains data rather than a core enum:

- Stable runtime ID, package name, publisher identity, display metadata, and version.
- Runtime protocol minimum and maximum versions.
- Supported Android APIs, ABIs, and declared execution capabilities.
- Opaque provided capability IDs and versions, such as a Java-compatible execution capability. Linkora does not enumerate language names.
- Required Android permissions and optional runtime dependencies.
- Supported project input format and lifecycle operations.

Lifecycle:

1. Android installs or updates the runtime package.
2. Core discovers its service and reads static metadata without starting it.
3. Core validates package identity, signer, protocol range, catalog record, and user trust decision.
4. Core explicitly binds only when the runtime is inspected or used.
5. Core creates a session and passes a bounded launch request plus the handle or stream required by the project's selected storage mode.
6. The runtime opens its approved storage, starts execution after a user-visible action when Android requires it, and reports structured state and logs.
7. Stop, crash, Binder death, timeout, update, or revocation closes the session and releases grants.

The v2 SDK should provide only the contract types and validation helpers proven necessary by the POC. Android AIDL is a transport adapter, not the ecosystem's universal API. It must not include a runtime implementation.

## 3. Extension SDK and lifecycle

An extension is any independently installed optional Linkora capability. It is not assigned a feature category by core.

An extension descriptor declares:

- Stable extension ID, package and publisher identity, version, and protocol range.
- Opaque capabilities it provides.
- Host capabilities it requests.
- Runtime or extension capabilities it requires, with compatibility ranges.
- Optional Android activity entry points for full UI and optional schema-based settings for simple configuration.

Lifecycle:

1. Core discovers and validates the package.
2. The user reviews trust, Android permissions, requested Linkora capabilities, and dependencies.
3. Core records approval against the exact package and signing identity.
4. Core binds explicitly and performs a versioned handshake.
5. The extension uses only granted host APIs. Core can revoke grants or disable the extension without uninstalling it.
6. Binder death, package update, signature change, or compatibility failure suspends active sessions until revalidated.

Extension UI code must remain in the extension APK. Core may launch an explicit extension activity or render a bounded data-driven settings schema, but it must not load third-party Compose, DEX, or native UI code into core.

## 4. Runtime and extension discovery

Use separate stable intent actions and separate contracts, for example:

- `top.linkora.runtime.v2.BIND`
- `top.linkora.extension.v2.BIND`

Core declares those intent signatures in `<queries>`, then uses `PackageManager.queryIntentServices()` and explicit component binding. It does not compile package allowlists. Android 11+ package visibility supports intent-based queries, so `QUERY_ALL_PACKAGES` is unnecessary.

Static manifest metadata provides enough information for an inexpensive list. Binding provides the authoritative descriptor and protocol handshake. Core compares both and rejects disagreement.

Discovery means installed and compatible, not trusted or enabled. Trust and enablement are separate state.

## 5. Dependency and compatibility management

Use a small capability resolver, not a hardcoded language table or a general-purpose package solver.

- `provides`: capability ID plus integer API version.
- `requires`: capability ID plus accepted version range and optional/required flag.
- `conflicts`: explicit package or capability conflicts only when unavoidable.
- Runtime and extension protocol versions are independent from package versions.
- Multiple installed providers may satisfy one requirement; the user or project selects a provider and core stores that binding.
- Missing dependencies produce an install/choose action, never a core update requirement.
- Dependency cycles and ambiguous providers fail closed with a clear explanation.

A Minecraft extension can require a Java execution capability and remain independent of any particular OpenJDK package. An advanced extension may choose an exact runtime ID only when it genuinely depends on that implementation.

## 6. Android IPC and security boundaries

A separate Android package normally receives a separate Linux UID and SELinux sandbox. A separate `android:process` inside one package does not create a separate UID or filesystem boundary. `android:isolatedProcess="true"` is stronger but has no permissions of its own and is unsuitable as the universal model for networked, persistent runtimes.

Default boundary:

- Runtime and extension packages run under their own package UIDs.
- Do not use deprecated shared UIDs.
- Do not execute community native binaries in core's process.
- Do not dynamically load third-party DEX or libraries into core.
- Every exported service uses explicit binding and validates `Binder.getCallingUid()` inside each AIDL transaction.
- Core pins the approved package name and signing certificate for each grant. Packages verify the Linkora host signer before honoring host calls.
- User grants are capability-specific, revocable, and bound to package identity, signer, and compatible version.
- Binder messages remain small and bounded. Files, archives, logs, and large query results use `ParcelFileDescriptor` pipes or paged providers because Binder's process-wide transaction buffer is limited.
- Timeouts, cancellation, Binder death recipients, rate limits, storage quotas, path validation, and output limits are mandatory SDK behavior.

An extension can still exercise permissions granted directly to its Android package outside Linkora. Core cannot turn a third-party APK into a complete sandbox. Trust labels, Android permission review, signed identities, and minimal grants must communicate that boundary accurately.

Native executables must remain embedded in the runtime APK. Android 10+ blocks `execve()` from writable app home directories for modern targets. A runtime may execute its own packaged native binary under its UID; downloading an arbitrary executable into writable storage is not the runtime model.

Long-running execution requires a user-visible foreground service owned by the runtime or extension that performs the work. Android can still kill processes, and background foreground-service starts are restricted. Linkora must describe persistence as restartable and best-effort, never guaranteed always-on hosting.

## 7. Project execution and storage access

There is no mandatory snapshot-and-copy model. Core owns project identity and policy, but the selected provider may own canonical project bytes. Each project declares one storage mode:

- **Runtime-owned canonical storage:** preferred for databases, Minecraft worlds, package caches, and other large mutable projects. The runtime keeps data in its private storage across process restarts and APK updates. Core stores metadata and invokes explicit import, export, backup, and delete operations. Uninstalling the runtime removes this data, so the UI must require export or an acknowledged data-loss warning.
- **User-owned document tree:** suitable when a runtime can operate through file descriptors or a provider-specific document adapter. The runtime must obtain and retain its own URI grant; core must not pretend that its grant transfers to another UID. POSIX-path-dependent tools may still need a declared working cache.
- **Core-owned streamed snapshot:** useful for small, immutable, reproducible, or temporary executions. Copying is opt-in per provider and project, not the platform default.
- **Provider working cache:** allowed only when declared with a quota, invalidation policy, and visible storage accounting. A cache is never the sole copy of persistent application data.

The contract passes project handles and bounded streams, not assumptions about Android paths. An Android adapter may use `ParcelFileDescriptor`; a future Linkora Local adapter may use local IPC file handles or streams while preserving the same project/session semantics.

Runtime network ports are not security boundaries. Core allocates ports and tracks ownership, but local control APIs require authentication. Database runtimes issue per-project or per-session credentials and keep database files in persistent runtime-owned storage unless the user explicitly chooses another storage provider.

## 8. Repository and package distribution

Catalogs are independent signed documents, not lists compiled into core. Each record includes:

- Stable ID, package name, package version/code, protocol compatibility, and ABI artifacts.
- APK URL, size, cryptographic digest, signer certificate digest, and source repository.
- Declared capabilities, dependencies, Android permissions, changelog, and trust evidence.
- Catalog sequence, expiry, and signatures to prevent rollback or stale metadata.

Recommended sources:

- Linkora Official catalog, signed and maintained by Linkora.
- Linkora Verified catalog, containing reviewed third-party identities and versions.
- User-added Community catalogs or direct APK installation, clearly marked unverified.

Trust is attached to a package identity and version evidence, not to a runtime/extension type. Catalog approval never changes a third-party package into an official Linkora package.

Android remains the installer and update authority. Package updates must preserve the Android signing identity. `PackageInstaller` commonly requires user intervention, and unknown-source permission is user-controlled. Distribution must be abstracted because Google Play restricts `REQUEST_INSTALL_PACKAGES`; a Play build may need store/browser handoff while a direct-distribution build can provide an in-app catalog installer.

## 9. Migration of existing functionality

Migration must be additive and test-gated:

1. Freeze feature expansion. Capture end-to-end tests for Static Web, Node.js, PHP, MariaDB, publishing, project import, persistence behavior, and Server Management.
2. Introduce v2 runtime and extension contracts in separate SDK modules without removing v1 behavior.
3. Add provider-neutral core registries, grants, session orchestration, and interfaces. Wrap each current implementation in an internal legacy adapter.
4. Replace the fixed `ProjectKind` execution switch with project descriptors that reference selected runtime capabilities. Preserve existing project records through a migration adapter.
5. Migrate Server Management to the extension v2 contract. Remove its hardcoded package, build fields, and dedicated core navigation only after parity tests pass.
6. Migrate Static Web, Node.js, PHP, MariaDB, and Connector one at a time into official v2 service packages. Keep legacy execution selectable until each package passes device tests.
7. Enable external catalogs and community packages only after grants, signature pinning, update revalidation, quotas, and audit logs are complete.
8. Replace the current DNS-specific and generic-module sample repositories with a neutral Extension SDK sample and a real Runtime SDK sample.
9. Remove v1 hardcodes only after one stable deprecation cycle and verified data migration.

## 10. Resource overhead and backward compatibility

Resource policy:

- Discovery reads manifest metadata only. Do not start or bind every installed package.
- Bind on demand and unbind idle packages.
- Only active execution packages own foreground services and notifications.
- Limit concurrent sessions by device resources and user configuration, not a compiled runtime list.
- Apply per-session CPU-observable metrics, memory reporting, storage quotas, log rotation, and restart backoff.
- Do not duplicate project data unless the selected storage mode requires it. Report canonical data and cache usage separately.
- Keep SDK dependencies limited to Android Binder/Parcelable APIs and a small contract library.

An installed provider consumes APK storage but should consume no runtime RAM or CPU until discovered and bound. Discovery reads manifest metadata only. Device validation must measure idle installation, first bind, active execution, IPC latency, and post-unbind process reclamation on both a low-memory device and a current device.

Foreground execution is an Android transport concern, not part of the provider-neutral runtime contract. Android 12+ restricts background foreground-service starts; Android 14+ requires a declared service type; Android 15 limits `dataSync` and `mediaProcessing` foreground services to six hours per 24 hours while backgrounded. `specialUse` has Play review requirements and is not a guarantee against user stops, OEM task killers, or low-memory termination. Persistent workloads must be user-started, visible, restartable, and crash-consistent. The initial POC intentionally uses a bound short-lived workload and does not claim always-on behavior.

Backward compatibility:

- Existing projects retain their IDs, names, files, launch commands, and public-hostname associations.
- Legacy Node.js, PHP, MariaDB, Connector, Static Web, and PC Control implementations remain behind adapters while v2 packages are introduced.
- Protocol negotiation rejects incompatible packages without crashing core.
- Catalog failure never disables already installed, previously approved packages unless their local identity or integrity check fails.
- Core updates cannot silently expand an existing package's grants. New requested capabilities require new user approval.

## Decisions required before implementation

The architecture establishes the security direction, but these product decisions should be recorded before contract code is frozen:

1. Default storage-mode policy, export guarantees, uninstall warnings, and whether mutable core-owned projects require explicit write-back.
2. Whether a Linkora release distributed through Google Play will omit direct APK installation and use external installer/store handoff.
3. Initial concurrency and storage quota defaults. These are policy values, not protocol limitations.
4. Governance and key-rotation procedures for Official and Verified catalogs.

## Minimal proof of concept

The first implementation is confined to QA and sample APKs. It does not replace any existing execution path.

- Core discovers one runtime and one extension through separate intent actions without package allowlists.
- The extension requests an opaque capability; the QA host resolves a provider and brokers the call.
- The runtime owns a persistent sample project in its private storage and serves it from its own UID.
- A signature permission limits control calls to the QA host while descriptor discovery remains intent-based.
- Device instrumentation verifies distinct UIDs, inability to read runtime-private files, successful HTTP execution, and extension receipt of the runtime result.
- The probe records PSS, CPU time, APK bytes, provider data bytes, Binder latency, startup latency, and request/response sizes.
- Existing Static, Node.js, PHP, MariaDB, Connector, publishing, and Server Management code is not redirected through the POC.

The POC must pass on physical Android hardware before any production registry, catalog, migration, or SDK freeze begins. See `docs/modular-platform-poc.md`.

## Android platform references

- [Android Application Sandbox](https://source.android.com/docs/security/app-sandbox)
- [Service manifest and isolated processes](https://developer.android.com/guide/topics/manifest/service-element)
- [AIDL](https://developer.android.com/develop/background-work/services/aidl)
- [Binder caller identity](https://developer.android.com/reference/android/os/Binder)
- [Binder transaction size](https://developer.android.com/reference/android/os/TransactionTooLargeException)
- [Package visibility](https://developer.android.com/training/package-visibility)
- [App-specific storage](https://developer.android.com/training/data-storage/app-specific)
- [Android 10 native execution restrictions](https://developer.android.com/about/versions/10/behavior-changes-10)
- [Foreground-service start restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- [Foreground-service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout)
- [Service lifecycle](https://developer.android.com/reference/android/app/Service)
- [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files)
- [PackageInstaller](https://developer.android.com/reference/android/content/pm/PackageInstaller)
- [Google Play REQUEST_INSTALL_PACKAGES policy](https://support.google.com/googleplay/android-developer/answer/12085295)
