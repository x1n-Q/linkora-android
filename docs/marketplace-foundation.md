# Linkora Marketplace Foundation

Status: Bundled real-release catalog plus independently updateable Community catalog. Generic Community APK installation is implemented as a user-approved, fail-closed device path.

## Boundary

Marketplace distributes and describes modules. Runtime and extension providers execute independently through Linkora's modular contracts. An installed provider remains discoverable and usable without Marketplace availability or registration.

The first slice deliberately adds no backend, resident service, package allowlist, or provider execution path. It consists of:

- A schema-v1 catalog parser and compatibility policy.
- A bundled catalog authenticated as part of the signed Linkora APK.
- A bounded HTTPS fetch of the public Community catalog, merged on refresh and
  ignored when unavailable or malformed. Official and reviewed bundled entries
  remain host-owned; real Community entries can be refreshed from the registry.
- A native Discover, Runtimes, Extensions, Installed, search, and details UI.
- Intent-based discovery of installed v2 providers without binding or starting them.
- A fail-closed bridge to the existing official runtime-pack installer.
- A generic Community APK installer that bounds the download and verifies its
  catalog digest, package ID, version, version code, and signing certificate
  before handing the APK to Android for user approval.
- Provider-owned extension entry points. An `openAction` in catalog metadata or
  `top.linkora.provider.OPEN_ACTION` in service metadata lets Core open an
  installed extension without a package allowlist.
- Installed extensions are also shown below the active project on the Projects
  home screen. Providers can customize the row subtitle with the catalog
  `summary` or the optional `top.linkora.provider.SUMMARY` service metadata;
  the provider's declared open action controls whether the row is clickable.

The bridge is temporary compatibility code. An entry reaches the existing installer only when package ID, runtime version, protocol, ABI, release URL, APK SHA-256, and signer SHA-256 all match the already trusted runtime release. Published Community entries with a package name and APK distribution can use the generic installer; Android still presents the final installation approval screen and Linkora never silently installs or enables a provider.

The Community feed is currently published at:

`https://raw.githubusercontent.com/x1n-Q/linkora-module-registry/main/catalog/catalog-v1.json`

The registry workflow generates that file from approved manifests. A merged
manifest becomes visible after the registry workflow commits the generated
catalog and the next Marketplace refresh. The feed controls discoverability,
not trust: every entry remains `Community` and receives the unverified warning.

## Distribution manifest v1

Published entries require:

- `schemaVersion`, stable `id`, `name`, `type`, `publisher`, and `trust`.
- Published entries must declare the Android `packageName`; an optional
  `openAction` identifies the provider-owned activity that Marketplace may
  launch after installation.
- Package `version`, positive `versionCode`, `contractVersion`, and `minSdk`.
- One or more `architectures`; opaque `capabilities` and `dependencies`.
- An APK `distribution` with HTTPS URL, byte size when known, APK SHA-256, and signer-certificate SHA-256.
- HTTPS source repository and license identifier.

Catalog trust is not runtime authorization. Core must cross-check downloaded and installed package identity, signer, version, descriptor, Android permissions, and requested Linkora capabilities. New sensitive grants require explicit user approval.

`Official`, `Reviewed`, `Community`, and `Unverified` describe publisher evidence only. They do not define module type and do not grant capabilities.

## Installed providers

The Installed view merges three compatibility sources:

1. Existing signed runtime packs.
2. Existing v1 optional modules.
3. Independently installed v2 runtimes and extensions discovered through their stable intent actions.

Discovery reads manifest metadata only. It does not require a catalog record and does not start provider processes.

## Remaining validation gate

Before treating external catalogs as a production trust root:

1. Define and test signed index envelopes, sequence numbers, expiry, rollback prevention, and key rotation for installable external catalogs.
2. Extend device testing for bounded download and APK verification on low-storage and API 35+ devices.
3. Add dependency resolution and explicit activation/authorization states.
4. Revalidate installed metadata after Android confirms installation or update.
5. Device-test activation on the TECNO Android 12 device and an API 35+ device without interrupting existing workloads.

## Community submission path

Developers keep their source and APK releases in their own repositories. The
approval pull request belongs in the public
[Linkora Module Registry](https://github.com/x1n-Q/linkora-module-registry),
not in the runtime or extension starter repository. The starter repositories
provide build templates; the registry is the independently updateable
Marketplace index. Approving and merging a registry manifest is enough to make
the module appear as Community; changing Linkora Mobile source is not required.

Already installed providers must continue working when repository refresh, signature validation, or the marketplace UI is unavailable.

The bundled catalog contains only released modules with a package, distribution
hash, signer pin, and source repository. Placeholder, illustrative, and preview
providers are not shipped. The current bundled Community entry is the published
Tailscale extension; the official entries are the released PHP, Node.js, and
MariaDB runtime packs.
