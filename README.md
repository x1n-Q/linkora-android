<!-- markdownlint-disable MD033 MD041 -->

<div align="center">

<img
  src="fastlane/metadata/android/en-US/images/icon.png"
  width="104"
  height="104"
  alt="Linkora Mobile icon"
/>

# Linkora Mobile

**A local-first Android workspace for running, inspecting, and publishing web & backend projects.**

Open a real project folder, run it on your phone with verified modular runtimes and databases, manage it locally or from a PC browser on your LAN, and decide whether it stays private or goes online.

<p>
  <a href="https://github.com/x1n-Q/linkora-android/releases/download/v0.9.0/linkora-mobile-v0.9.0.apk">
    <img
      src="https://img.shields.io/badge/Download-APK-813C42?style=for-the-badge&amp;logo=android&amp;logoColor=white"
      alt="Download Linkora Mobile v0.9.0 APK"
    />
  </a>
  <a href="https://linkora.top/mobile">
    <img
      src="https://img.shields.io/badge/Visit-Website-252821?style=for-the-badge&amp;logo=googlechrome&amp;logoColor=white"
      alt="Visit the Linkora Mobile website"
    />
  </a>
  <a href="https://github.com/x1n-Q/linkora-android/releases/tag/v0.9.0">
    <img
      src="https://img.shields.io/badge/View-Release-4F5350?style=for-the-badge&amp;logo=github&amp;logoColor=white"
      alt="View the Linkora Mobile 0.9.0 release"
    />
  </a>
</p>

<p>
  <img
    src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&amp;logo=android&amp;logoColor=white"
    alt="Android 8.0 or later"
  />
  <img
    src="https://img.shields.io/badge/Kotlin-Jetpack_Compose-7F52FF?style=flat-square&amp;logo=kotlin&amp;logoColor=white"
    alt="Built with Kotlin and Jetpack Compose"
  />
  <img
    src="https://img.shields.io/badge/version-0.9.0-813C42?style=flat-square"
    alt="Version 0.9.0"
  />
  <a href="LICENSE">
    <img
      src="https://img.shields.io/badge/license-MIT-252821?style=flat-square"
      alt="MIT License"
    />
  </a>
</p>

</div>

## Overview

Linkora Mobile turns an Android phone into a modular, local-first project runtime and developer platform. It opens real project folders, runs verified web, scripting, and database runtimes, exposes a zero-core-code **Modular Platform (v3)** so anyone can build custom Runtime APKs (`:runtime-sdk`) and capability-gated Extension APKs (`:extension-sdk`), and manages everything locally or over LAN.

A Linkora account is optional. **Standalone mode works completely offline without `linkora.top` or any cloud dependency.**

## Interface

<table>
  <tr>
    <td width="25%" align="center">
      <a href="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png">
        <img
          src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png"
          width="100%"
          alt="Linkora Mobile Server Home and Services"
        />
      </a>
    </td>
    <td width="25%" align="center">
      <a href="docs/images/modular-bun-control.png">
        <img
          src="docs/images/modular-bun-control.png"
          width="100%"
          alt="Linkora Mobile Modular Bun 1.4.5 Runtime Control"
        />
      </a>
    </td>
    <td width="25%" align="center">
      <a href="docs/images/modular-extension-approval.png">
        <img
          src="docs/images/modular-extension-approval.png"
          width="100%"
          alt="Linkora Mobile Capability Approval Dialog for Extensions"
        />
      </a>
    </td>
    <td width="25%" align="center">
      <a href="docs/images/nginx-control.png">
        <img
          src="docs/images/nginx-control.png"
          width="100%"
          alt="Linkora Mobile Nginx 1.30.8 Reverse Proxy Control"
        />
      </a>
    </td>
  </tr>
  <tr>
    <td align="center"><strong>Server Home</strong></td>
    <td align="center"><strong>Bun 1.4.5 (Modular v3)</strong></td>
    <td align="center"><strong>Extension Capabilities</strong></td>
    <td align="center"><strong>Nginx 1.30.8</strong></td>
  </tr>
</table>

<table>
  <tr>
    <td width="50%" align="center">
      <a href="docs/images/server-management-runtimes.png">
        <img
          src="docs/images/server-management-runtimes.png"
          width="100%"
          alt="Linkora Server Management PC LAN Modular Runtimes"
        />
      </a>
    </td>
    <td width="50%" align="center">
      <a href="docs/images/server-management-network.png">
        <img
          src="docs/images/server-management-network.png"
          width="100%"
          alt="Linkora Server Management PC LAN Network Bindings"
        />
      </a>
    </td>
  </tr>
  <tr>
    <td align="center"><strong>PC Server Management · Modular v3 Runtimes</strong></td>
    <td align="center"><strong>PC Server Management · Network &amp; Ports</strong></td>
  </tr>
</table>

## Features

- **Open Modular Platform (v3) — Build Any Runtime or Extension with Zero Core Changes:**
  - **`:runtime-sdk` + `ILinkoraGenericRuntime` (`v3.BIND`):** Anyone can package a new language/server runtime APK with a declarative `assets/linkora-runtime.json` descriptor (`settings[]`, `actions[]`, `healthCheck`) and subclass `LinkoraRuntimeService`. Linkora Core and PC Server Management auto-discover it, render its settings & action controls dynamically, handle OEM AutoStart wake-up (`LinkoraRuntimeActivationActivity`), monitor RSS memory/ports, and stream logs.
  - **`:extension-sdk` + Capability-Gated `ILinkoraHost` (`v2.BIND`):** Community and official extensions can call Linkora Core's Host API (`runtimes.list`, `runtime.status`, `runtime.start/stop/restart`, `runtime.invoke`, log streams, and state events) with per-caller UID + signer SHA-256 verification, least-privilege `CapabilityApprovalDialog` grants, and instant revocation.
  - **Bun 1.4.5 (First v3 Generic Runtime):** Reference official v3 runtime running TypeScript/JavaScript HTTP servers on Android ARM64 (`127.0.0.1:18080`, `--hot` toggle, mode selector, custom env vars, `bunVersion` / `bunInstall` actions) with zero Bun-specific code in Linkora Core.
  - **CLI Validator (`scripts/validate-linkora-module.py`) & `:sample-extension`:** Pre-flight APK validator for external developers and a complete working community extension (`Runtime Monitor`) demonstrating `LinkoraHostClient` and capability security.
- **Real Project Workspaces:** Create starter apps or open existing folders through Android Files for **Static HTML**, **Node.js 24**, **PHP 8.4**, and **Laravel**.
- **Nginx 1.30.8 Reverse Proxy & Static HTTP Server:** Verified ARM64 Protocol 1 pack (`281 KB`) with one-tap **Reverse Proxy** (`127.0.0.1:8080 -> http://127.0.0.1:8787`) or **Static Site** modes, LAN toggle, `nginx -t` preflight & syntax test, custom `nginx.conf` editor (`Validate & Save` / `Reset`), safe orphan process recovery after app updates, and full PC Server Management controls.
- **Databases Hub & Explorers:**
  - **SQLite 3.54:** Project-scoped `.db`/`.sqlite` files, table browser, read/write SQL console, `.sql`/`.db` import, and verified backups.
  - **MariaDB 13.0:** Local loopback relational SQL server (`127.0.0.1:3307`) with table browser, additive `.sql` import, and safe stale-daemon recovery after app updates.
  - **PostgreSQL 18.7:** Standalone v2 Binder relational SQL server (`127.0.0.1:5432`) with private persistent storage and interactive SQL console.
  - **Valkey 9.2.1:** Redis-compatible in-memory key-value server (`127.0.0.1:6379`) with private `0600` `valkey.conf` password auth, key/TTL explorer, safe allowlisted RESP2 console, orphan recovery, and automatic `VALKEY_*` / `REDIS_*` environment injection into Node.js & PHP apps.
- **Modular Language Runtimes (v2 & v3 Binder Modules):**
  - **Bun 1.4.5 (v3):** Generic Modular TypeScript/JS runtime controlled dynamically from Android & PC Server Management.
  - **Python 3.14.10 (v2):** Local & remote script runner with CLI argument support and live stdout/stderr console.
  - **OpenJDK 17.0.21.1 (v2):** Local & remote Java JAR runner with CLI arguments and live process controls.
- **Linkora Server Management (PC LAN Web Dashboard):** Optional official extension exposing a responsive browser dashboard over LAN with optional HTTPS + one-time browser pairing, chunked project uploads, live process/memory/storage/network/log telemetry, remote core + v2 + **dynamic v3 Modular Runtime** controls, database explorers, and offline action guards.
- **Built-in Module Marketplace:** Discover and install verified official runtimes, Server Management, and community extensions (such as Tailscale and HookLab HTTP Inspector) with SHA-256 and signing-certificate verification.
- **Light, Dark, and System Themes:** Consistent Linkora design system across the Android app, runtime modules, and PC Server Management panel.
- **Flexible Publishing:** Keep projects strictly on-device (`127.0.0.1`), share on your local Wi-Fi network, connect your own Cloudflare Tunnel domain, or publish to a managed Linkora address.

## Install

Linkora Mobile `0.9.0` supports Android 8.0 (API 26) and later.

1. [Download the signed Linkora Mobile v0.9.0 APK](https://github.com/x1n-Q/linkora-android/releases/download/v0.9.0/linkora-mobile-v0.9.0.apk).
2. Open the downloaded APK and confirm installation when Android prompts.
3. Open **Modules** (Marketplace) or **Runtime Manager** inside Linkora to install optional runtimes, databases, or **Linkora Server Management**.

The base app runs on any supported Android CPU architecture. Official native Runtime Packs and v2/v3 language/database modules target 64-bit ARM (`arm64-v8a`).

### Verify the v0.9.0 release

- **Signing certificate SHA-256 (all official Linkora APKs)**
  `30938a07ba42ca042033a78ac75f1730a5463d780e3d9a9119a762fa540c222d`

| Artifact | Version | Size (bytes) | SHA-256 |
| --- | --- | ---: | --- |
| `linkora-mobile-v0.9.0.apk` | `0.9.0` (`15`) | `2,636,204` | `7a1e6d6c7c87e192b569c0cf2ab710938a5f299b314943fc778213cd0a852f13` |
| `linkora-server-management-v0.9.0.apk` | `0.9.0` (`4`) | `143,710` | `d825d8dd1f8b9dae9f4fa14224e82504c34dd4fc89df854d1a6768de0721ff43` |
| `linkora-runtime-bun-arm64-v8a.apk` | `1.4.5` (`10405`) | `51,451,293` | `79dc8365919ae83d801048fa276b9ac9996a1a5e7e47e12d090672b5b2b28e07` |
| `linkora-sample-extension-v1.0.0.apk` | `1.0.0` (`1`) | `2,479,485` | `b8448db58aaf4476e61db7ec80618505fd21be01ccfecfc5791790ed7b65348d` |
| `linkora-runtime-nginx-arm64-v8a.apk` | `1.30.8` (`100`) | `287,567` | `07a197faa9692339c335ac2b6b86afa440cb5e19ebf66245bf0912fa69f2f7ba` |
| `linkora-runtime-valkey-arm64-v8a.apk` | `9.2.1` (`90201`) | `1,388,566` | `ae9ec8d3a0684ad5948cbcaf8e8499bf28b05ded224598dd6c992deeeab4c578` |
| `linkora-runtime-python-arm64-v8a.apk` | `3.14.10-2` (`2`) | `12,908,193` | `288715e135115657eeb56f8921ed13a302eb65bf012b72d9a0272c2aa8fb3f57` |
| `linkora-runtime-openjdk-arm64-v8a.apk` | `17.0.21.1` (`17002101`) | `48,743,955` | `de95f3da86c98f2bbac0726b1b36c7e4a93d77d96ed5293cf46584f874b5ee2c` |
| `linkora-runtime-postgresql-arm64-v8a.apk` | `18.7` (`1807001`) | `10,325,304` | `aca9c3b14276aae537804e204b2721213dd668388b5c65ab4cdd52ac4739b932` |
| `linkora-runtime-sqlite-arm64-v8a.apk` | `3.54.1` (`1`) | `932,409` | `57bdbf512fb3554d69fab6afe9f570e854c7d4441553cee234ce7be3f9a98c85` |

> **Hardware verification note:** Core, Server Management (including dynamic v3 Modular Runtime controls & offline guard), Bun 1.4.5 (v3 Modular Runtime), `Runtime Monitor` (`ILinkoraHost` capability approval, least-privilege enforcement, and revocation), Nginx 1.30.8 (including live 3-tier `Nginx -> PHP -> Valkey` reverse proxy), SQLite, MariaDB, PostgreSQL, Valkey, Python, and OpenJDK workflows were live-tested on physical **TECNO LG7n (Android 12 / API 31, `arm64-v8a`)**. Android API 35+ physical devices and Android emulators have not been tested yet.

## Supported runtimes & databases

- **Static site:** requires `index.html`; built directly into Linkora Mobile.
- **Bun 1.4.5 (Modular v3):** TypeScript/JavaScript HTTP server runtime built on `:runtime-sdk` with dynamic settings, custom actions, and PC Server Management support.
- **Nginx 1.30.8:** reverse proxy (`127.0.0.1:8080 -> upstream`) and static HTTP server with `nginx -t` validation and custom `nginx.conf` editing.
- **Node.js 24:** requires `package.json` and a JavaScript entry file; uses the Node.js Runtime Pack.
- **PHP 8.4 & Laravel:** requires `index.php` (or `artisan` + `public/index.php`); uses the PHP Runtime Pack.
- **SQLite 3.54:** project-scoped `.db`/`.sqlite` files managed directly in the Databases Hub.
- **MariaDB 13.0:** optional loopback SQL server (`MYSQL_*` & `DB_*` env vars injected automatically).
- **Valkey 9.2.1:** optional loopback Redis-compatible server (`VALKEY_*` & `REDIS_*` env vars injected automatically).
- **PostgreSQL 18.7:** independent v2 Binder SQL server with interactive console and LAN database browser.
- **Python 3.14 & OpenJDK 17:** independent v2 Binder runtimes for scripts and Java JAR execution.

The selected folder remains the source of truth. Static files are served from that folder. Node.js and PHP projects synchronize into an isolated runtime workspace before launch so generated databases, uploads, logs, and packages persist between restarts without overwriting source files.

## Publishing options

- **Device only:** no account required; serves the project strictly on `127.0.0.1`.
- **Local network:** no account required; exposes the project to devices on the same trusted Wi-Fi/LAN.
- **Own domain:** no Linkora account required; connects through a user-supplied Cloudflare Tunnel token.
- **Linkora address:** optional Linkora account using browser-based device authorization (Linkora never asks for your password; tokens are stored with Android Keystore).

## Runtime Packs & Modular Architecture

Linkora splits heavy native toolchains and third-party tools out of the core app into three verified module tiers:

1. **Code-free Protocol 1 Runtime Packs** (`Node.js`, `PHP`, `MariaDB`, `SQLite`, `Valkey`, `Nginx`, `Public Connector`): headless APKs verified by signer certificate, ABI, protocol version, native ELF SHA-256, and DEX SHA-256 before execution.
2. **Protocol 2 Binder Modules** (`Python`, `OpenJDK`, `PostgreSQL`, `Server Management`, and legacy extensions): independent Android APKs communicating over signature-permission-protected Binder contracts.
3. **Protocol 3 Open Modular Platform** (`:module-contract`, `:runtime-sdk`, `:extension-sdk`): open, descriptor-driven Generic Runtime (`ILinkoraGenericRuntime`) and capability-gated Extension Host API (`ILinkoraHost`) allowing any developer to publish new runtimes (like **Bun 1.4.5**) and extensions (like **Runtime Monitor**) with zero changes to Linkora Core.

See [Modular Platform Guide](docs/modular-platform.md) and [Runtime Packs](docs/runtime-packs.md) to build and validate your own runtime or extension APK.

## Node.js compatibility

Pure JavaScript dependencies are the supported baseline. Packages that require native C/C++ addons or install scripts (`sharp`, native `bcrypt`) may not install on Android. Linkora provides built-in compatibility adapters for common `better-sqlite3` and `sqlite3` APIs — see [SQLite compatibility](docs/sqlite-compatibility.md).

Node.js servers should bind to `process.env.HOST` and `process.env.PORT`. Custom commands can use `{HOST}` and `{PORT}` placeholders.

## Build from source

Requirements:

- JDK 17
- Android SDK 37
- Android Build Tools 36.0.0

Run unit tests and build debug/QA variants:

```bash
./gradlew \
  :pc-control-contract:testDebugUnitTest \
  :pc-control:testQaUnitTest \
  :app:testQaUnitTest \
  :app:assembleQa \
  :pc-control:assembleQa
```

Build production-signed releases (requires `~/.config/linkora-android/signing.env` or `LINKORA_KEYSTORE_*` environment variables):

```bash
./scripts/build-signed-release.sh
```

Native runtime build recipes and notices:

- [Node.js runtime build](docs/node-runtime-build.md)
- [PHP runtime build](docs/php-runtime-build.md)
- [MariaDB runtime build](docs/mariadb-runtime-build.md)
- [Connector build](docs/connector-build.md)
- [Third-party notices](THIRD_PARTY_NOTICES.md)

## Contributing

Bug reports and focused pull requests are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) before submitting a change. Report security issues through [SECURITY.md](SECURITY.md), not a public issue.

## License

Linkora Mobile source code is licensed under the [MIT License](LICENSE). Bundled and optional third-party runtimes retain their own licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
