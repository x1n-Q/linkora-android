# Community module registry

Linkora Marketplace reads the generated catalog from the public
[Linkora Module Registry](https://github.com/x1n-Q/linkora-module-registry). The
registry lists independently published Android runtimes and extensions. It is
not part of the Linkora Android release cycle.

## How contributors publish a module

1. Create the runtime or extension in a repository you control.
2. Implement the public contract in the `module-contract` module and export the
   correct v2 discovery service.
3. Publish a signed APK release for each supported ABI.
4. Add a manifest under `community/runtimes/` or `community/extensions/` in the
   registry repository.
5. Include the package name, version and version code, supported ABI, contract
   version, capabilities, dependencies, source repository, license, APK SHA-256,
   and signer-certificate SHA-256.
6. Open a pull request in the registry. Automation validates the manifest and
   regenerates the public catalog after approval and merge.

The Marketplace labels a merged third-party entry **Community**. Registry
admission is discoverability, not a Linkora security audit or an Official badge.
The user still reviews the publisher, source, Android permissions, requested
capabilities, and signer before installation or activation.

The full contributor guide, starter layouts, build commands, manifest reference,
testing checklist, icon rules, and publishing workflow are maintained in the
registry repository:

[DEVELOPING_MODULES.md](https://github.com/x1n-Q/linkora-module-registry/blob/main/DEVELOPING_MODULES.md)

## Module identity

Keep these values stable across releases:

- module ID;
- Android package name;
- publisher identity;
- signing certificate, unless the release has an explicit key-rotation path.

The APK's package name and signer must match the registry metadata. A changed
signer or expanded capability set requires a new review and user approval.

## Catalog manifest fields

Published entries use the registry schema-v1 shape:

```json
{
  "id": "community.example.extension.tailscale",
  "name": "Example Extension",
  "type": "extension",
  "packageName": "com.example.linkora.extension",
  "openAction": "com.example.linkora.extension.OPEN",
  "iconUrl": "https://example.com/icon.png",
  "publisher": "Example Developer",
  "trust": "community",
  "version": "1.0.0",
  "versionCode": 1,
  "contractVersion": 2,
  "minSdk": 26,
  "architectures": ["arm64-v8a"],
  "capabilities": ["example.feature.v1"],
  "dependencies": [],
  "summary": "Short Marketplace description",
  "description": "What the module does and what it needs.",
  "featured": false,
  "published": true,
  "distribution": {
    "format": "apk",
    "url": "https://example.com/releases/example.apk",
    "sha256": "<64 lowercase hexadecimal characters>",
    "signerSha256": "<64 lowercase hexadecimal characters>",
    "sizeBytes": 123456
  },
  "source": {
    "repository": "https://github.com/example/example-module",
    "license": "MIT"
  },
  "contributors": [
    {
      "id": "example-developer",
      "name": "Example Developer",
      "profileUrl": "https://github.com/example-developer"
    }
  ]
}
```

`iconUrl` is optional, but a stable square PNG, JPEG, or WebP makes the module
recognizable in Marketplace and the installed-extension shelf. Marketplace
limits icon downloads and falls back to a standard icon if the asset is
unavailable. `contributors` is optional attribution for people or automation
who helped create the module; include only identities the publisher has
permission to list.

## Review checklist

- The APK is built from the submitted source and the release hash matches.
- The package name and signer match the manifest.
- The service uses the v2 runtime or extension action and host permission.
- Requested Android permissions are necessary and documented.
- Capabilities are narrow, named, and versioned.
- Large files and logs use bounded streams or paging rather than Binder-sized
  payloads.
- The module handles incompatible hosts, revocation, process death, and missing
  dependencies without crashing Linkora.
- The module's own UI stays in its APK and is opened through its explicit entry
  point.

There are no placeholder runtime or extension listings in the Linkora Android
catalog. A module appears in Marketplace only after a real release and a valid
registry catalog entry exist.
