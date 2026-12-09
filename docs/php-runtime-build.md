# Android PHP runtime build

Linkora packages PHP as Android-signed ARM64 executable code in the separate,
headless `top.linkora.runtime.php` application. The main app owns project files,
the foreground service, logs, and process lifecycle.

## Inputs

- PHP `8.4.27`
- SQLite `3.47.2`
- Android NDK `28.2.13676358`
- minimum Android API `26`
- target ABI `arm64-v8a`

The pack includes PHP CLI, the built-in development server, PDO SQLite,
SQLite3, mysqlnd, mysqli, PDO MySQL, sessions, sockets, fileinfo, tokenizer,
filter, ctype, bcmath, calendar, and EXIF. OpenSSL, cURL, and XML are not
included in this build and must not be presented as supported.

## Project lifecycle

The main app enables PHP only after the installed pack passes its metadata,
ABI, executable, and SHA-256 checks. A PHP project must contain `index.php` at
its root. Linkora copies source files from Android Files into an isolated app
workspace whenever the user starts or restarts PHP. Runtime-created files are
preserved between synchronizations.

`PhpRuntimeService` launches the built-in server on `127.0.0.1:8787`, exposes
logs and memory use in the app, and remains active as an Android foreground
service with a persistent notification. The notification provides a direct
Stop action. Starting another Linkora runtime stops PHP before reusing the
local port.

## Build

Use the candidate pipeline to verify the pinned upstream source and patches,
cross-compile into an isolated payload directory, assemble the standalone APK,
and run pack verification:

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
./scripts/build-runtime-candidate.sh php
```

The candidate is an unsigned debug APK at
`runtime-php/build/outputs/apk/debug/runtime-php-debug.apk`. This does not
change the checked-in runtime payload or publish a release. See
[`runtime-build-infrastructure.md`](runtime-build-infrastructure.md) for
manifest updates, cache behavior, and the full validation sequence.

For native-only development, the lower-level script can still be run directly.
It writes to the checked-in payload path unless `LINKORA_RUNTIME_PAYLOAD_ROOT`
is set, so use a temporary output root when experimenting:

```sh
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
export LINKORA_RUNTIME_PAYLOAD_ROOT="$HOME/.cache/linkora-runtime-payload/php"
./scripts/build-php-runtime.sh
```

The candidate wrapper uses `LINKORA_RUNTIME_BUILD_CACHE` for its persistent
source/build cache. A direct native build uses a temporary cache by default;
`PHP_BUILD_WORK_DIR` selects a persistent PHP-specific cache for that path.

The Android patch uses `sysconf(_SC_OPEN_MAX)` instead of Bionic's missing
`getdtablesize()` and only registers full DNS record functions when Bionic
provides the required parser functions. It does not alter PHP language
behavior.

The resulting executable is stripped, linked only to Android system libraries,
and aligned for Android devices using 16 KB memory pages. Test the generated
pack on a physical ARM64 device before changing the trusted hash in the main
application.
