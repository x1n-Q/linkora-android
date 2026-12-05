# Modular Platform Proof of Concept

Status: Archived QA evidence. The proof-only runtime and extension APK projects
were removed from the product repository after physical-device validation. They
are not Marketplace listings and are not part of the supported build.

## Scope

This proof answers seven narrow questions:

1. Can Linkora discover independently installed runtimes without package names?
2. Can it discover independently installed extensions the same way?
3. Can a generic runtime contract execute a project?
4. Can an extension request a runtime capability without depending on a runtime implementation?
5. Do core, runtime, and extension execute under different Android UIDs with private storage isolation?
6. What are the measured RAM, CPU, storage, startup, and IPC costs on a physical device?
7. Do existing Linkora builds and tests continue to pass without using the POC?

It deliberately excludes catalogs, updates, dependency solving, production UI, long-running foreground execution, database migration, and replacement of existing runtimes.

The synchronous string calls are intentionally acceptable only for this small bounded experiment. Production execution and logs require cancellation-aware asynchronous calls and file descriptors or paging for large data; the POC interfaces must not be published as a stable SDK.

## Historical components

- `module-contract`: adds two small AIDL interfaces and separate v2 discovery actions. The existing v1 contract remains intact.
- `modular-poc-runtime`: temporary independently installed APK providing
  `runtime.http.execute.v1`.
- `modular-poc-extension`: temporary independently installed APK requiring
  `runtime.http.execute.v1`.
- `app` QA instrumentation: temporary host-side proof runner.

Those fixtures were deliberately removed after validation. The current app uses
the real installed provider path and the Marketplace catalog contains only real
released modules.

No package name is used to select either provider. Static manifest metadata is used for inexpensive discovery; the bound descriptor is checked before execution.

## Storage result under test

The sample project exists only in the runtime APK's private data directory. Core stores no duplicate. The probe verifies that its own UID cannot read the runtime's project file. This validates runtime-owned canonical storage for one small case; it does not decide how SAF projects, database imports, or cross-runtime project moves should work.

Runtime private data survives process death and normal APK updates. Android removes it on uninstall, so a production design needs export/backup and explicit uninstall warnings for persistent worlds and databases.

## Security boundary under test

Android assigns each APK a different UID. Exported runtime and extension services require the QA host's signature permission. The host test verifies three distinct UIDs and a failed read of runtime-private project storage. The runtime and extension do not receive access to Linkora's private storage.

This proves an Android UID boundary, not complete sandboxing of arbitrary code. Android permissions held by a provider remain usable outside Linkora, and production grants still require signer pinning, user approval, revocation, quotas, and auditing.

## Reproducing the evidence

The fixture APKs and instrumentation are no longer built from this repository.
The passing TECNO run is retained as a report for historical reference. New
device validation must use a real released runtime or extension, the current
host build, and a dedicated test harness outside the product APK.

## Required device matrix

- One API 26-28 physical low-memory device representative of older hardware.
- The current TECNO Android 12 test phone.
- One API 35+ device for modern background-execution behavior.

Record cold and warm runs. The POC is not validated until the report contains real device values and existing Linkora smoke tests still pass.

The TECNO LG7n Android 12 run passed the user-activated cold flow and warm rebind
using the proof providers. It also identified an OEM cold-start restriction after
provider process death. See
[`reports/modular-platform-poc-tecno-lg7n-android12-2026-12-05.md`](../reports/modular-platform-poc-tecno-lg7n-android12-2026-12-05.md).
The low-memory and API 35+ rows remain outstanding.

## Foreground-service finding

The POC does not start a long-running foreground service. This is intentional: Android 12+ restricts background starts, Android 14+ requires declared service types, Android 15 applies six-hour background limits to `dataSync` and `mediaProcessing`, and `specialUse` requires a defensible Play declaration. A later, separate experiment must test a user-started visible server session, user stop behavior, reboot behavior, low-memory process death, and OEM battery controls before persistence policy is frozen.
