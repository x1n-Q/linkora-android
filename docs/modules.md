# Linkora modules

Linkora Core is the Android host. Runtimes and extensions are independently
installed APKs with their own Android UIDs, storage, permissions, release
cadence, and user-visible trust state.

## Repositories

- `linkora-android` contains the host app and the public `module-contract`.
- `linkora-runtime-packs` contains the official PHP, Node.js, MariaDB, and
  connector packages.
- Each independent extension or community runtime is maintained in its own
  source repository.
- `linkora-module-registry` is the Marketplace catalog. A registry entry points
  to a publisher-controlled source repository and signed APK release.

The canonical contributor instructions are in the registry repository:

[Developing Linkora modules](https://github.com/x1n-Q/linkora-module-registry/blob/main/DEVELOPING_MODULES.md)

## Public contract

The `module-contract` module contains the bounded v2 AIDL transport and wire
types. Providers export one of these intent actions:

- `top.linkora.runtime.v2.BIND`
- `top.linkora.extension.v2.BIND`

The host discovers services through intent visibility, reads bounded manifest
metadata, and binds only after compatibility and trust checks. It does not load
third-party DEX, native libraries, Compose code, or provider UI into the host
process.

The contract is transport only. A provider owns its implementation, private
data, lifecycle, permissions, and UI. Large files, archives, logs, and query
results must use bounded streams or paging rather than oversized Binder
transactions.

## Marketplace lifecycle

1. A publisher releases a signed runtime or extension APK.
2. The publisher submits its manifest to the module registry.
3. Registry automation validates the metadata and regenerates the catalog.
4. Marketplace shows the merged entry as **Community** or an appropriate
   Linkora trust tier.
5. The user reviews the listing and Android installation approval.
6. Linkora verifies package ID, version, APK digest, signer, protocol, ABI, and
   requested capabilities before activation.

Catalog availability is not required for an already installed provider to keep
working. A provider update that changes its signer or requested capabilities
requires revalidation.

## Security boundary

Every exported provider service must use the host contract permission and must
validate the Linkora caller inside every Binder transaction. Linkora records
approvals against module ID, package name, signing certificate, version, and
capability set. Android package permissions remain the provider's responsibility
and are shown during review.

Native runtime binaries execute under the runtime package UID. Community native
code must never be copied into or executed by the Linkora Core process.

## Current catalog policy

The bundled catalog contains only installable, released modules with pinned
distribution metadata. The current bundled entries are the official runtime
packs and the published Community Tailscale extension. Installed providers may
also appear in the Installed view through local intent discovery even when they
have no catalog entry.

Placeholder, illustrative, and preview provider listings are intentionally not
shipped.
