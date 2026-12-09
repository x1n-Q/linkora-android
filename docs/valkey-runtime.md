# Valkey Runtime Candidate

This directory contains an isolated, code-free Android runtime pack candidate for the Valkey server. It follows the native executable metadata and APK layout used by the SQLite and NGINX code-free packs. Its upstream pins and candidate build are integrated with `runtime-build-config.json` and `scripts/build-runtime-candidate.sh`; it is still not registered as a production/Core-trusted runtime.

## Pinned upstream

- Release: Valkey 9.2.1, GitHub release published 2026-11-26.
- Repository: `https://github.com/valkey-io/valkey.git`.
- Commit: `d1a551720f5feb1a2ff5b9a7b5e22520ae77eeef`.
- Tree: `8c2c66205ac30e6ae7beb012276d1a4c89b6a0fc`.
- Commit signer key ID: `B5690EEEBB952194`.
- Pinned GitHub primary-key fingerprint: `968479A1AFF927E37D1A566BB5690EEEBB952194`.

`runtime-valkey/valkey-source.sh` reads release, commit, tree, archive digest, repository, signer and key pins from `runtime-build-config.json`. It requires a non-draft, non-prerelease release, checks the exact commit/tree, requires GitHub's signature API result to be valid, and locally verifies the signed commit with GPG against the pinned primary fingerprint and signing-key ID. It extracts the exact commit with `git archive`, verifies the generated archive digest, `src/version.h` and license before compiling. The release policy remains `scheduled: false` and `validationStatus: unvalidated` until Android execution and production trust criteria are met.

## Build

Requirements: Linux, Git, GPG, Python 3, GNU Make, curl, an Android SDK with API 37 and build tools installed, Android NDK 28.2.13676358, and the repository Gradle wrapper. No Termux, PRoot, or root is used.

```sh
ANDROID_HOME="$HOME/Android/Sdk" \
ANDROID_NDK_HOME="$HOME/Android/Sdk/ndk/28.2.13676358" \
LINKORA_RUNTIME_BUILD_CACHE="/path/to/cache" \
bash scripts/build-valkey-runtime.sh
```

The build targets ARM64/API 26, uses the NDK toolchain and 16 KiB ELF segment alignment, disables TLS/RDMA/systemd and Valkey's Linux-default jemalloc in favor of libc allocation, and builds a standalone `valkey-server` executable. Its digest-pinned Android compatibility patch provides cooperative IO-worker shutdown because Bionic has no `pthread_cancel`, disables Valkey's crash-time concurrent fast-memory scan on Android with an explicit warning, and avoids glibc-only process-title symbols on Bionic while retaining the upstream glibc and Apple paths. The Android link set is explicitly `libm`, `libdl`, and pthread; it excludes Linux's `librt`, which is not part of Bionic. The standalone command stages to `runtime-valkey/build/generated/valkey/jniLibs/arm64-v8a/`; the reusable candidate runner stages under its isolated payload root. The runtime APK is built from the independent `runtime-valkey` Gradle project using `-p`, without adding it to the app's root Gradle settings.

Use `bash scripts/build-runtime-candidate.sh valkey` to run the shared source verification, native compile, APK packaging/verification and configured host regression stages. The candidate runner marks these stages independently; none is physical-device validation.

The APK uses the local Gradle debug signer and is a build candidate only. Linkora Core accepts only a runtime pack signed with its trusted Linkora signer and a package/version/executable/hash registration. This task does not possess or use production signing credentials and does not modify that registration.

## Host regression

```sh
LINKORA_RUNTIME_BUILD_CACHE="/path/to/cache" \
VALKEY_HOST_TEST_JOBS=2 \
bash scripts/test-valkey-runtime.sh
```

The regression builds the pinned source for the disposable host, generates a random password in a mode-0600 temporary configuration, and starts a separate loopback-only server on an ephemeral port. It checks that unauthenticated requests receive `NOAUTH`, authenticated requests work, the listener is exactly `127.0.0.1`, string and hash CRUD behave, expiry occurs, AOF survives a clean restart, and `maxmemory 32mb` with `noeviction` rejects writes above the configured memory budget. It also samples host RSS and stops the disposable process on exit. Its scratch data and build logs are kept under the configured runtime build cache for diagnosis; they are not production data.

The host regression validates upstream server behavior on the host architecture. It does not execute the ARM64 binary and must not be read as Android or device validation.

## Pack verification and scope

The verifier checks the APK signature, application ID `top.linkora.runtime.valkey`, version `9.2.1`, `arm64-v8a`, absence of Android components, `hasCode=false`, runtime metadata, the license entry, and that the packaged executable hash exactly matches the native candidate. ELF checks require AArch64, PIE, and Android's `/system/bin/linker64`.

This candidate currently supplies the server executable, not a service wrapper or a production server configuration. A consumer must generate a private configuration and password, bind only to loopback unless an explicit network policy is separately reviewed, enable persistence deliberately, and choose an appropriate memory limit. No password is baked into the APK. TLS is disabled in this candidate build. Do not expose the port to a LAN or public interface by default.

The shared ADB framework has a Valkey profile that installs and verifies the code-free APK and exercises generated-password authentication, loopback-only CRUD/expiry, AOF persistence across restart, clean lifecycle, private data-directory writes and `noeviction` memory behavior. Run it with `python3 scripts/run_runtime_device_tests.py --profile valkey --serial <adb-serial> --replace-and-restore`. These Android assertions remain unvalidated until an actual device run completes and original package cleanup is verified. Host tests and APK packaging do not establish Android behavior. API 35+, low-memory-device coverage, and Core trust/registry launch remain outstanding.
