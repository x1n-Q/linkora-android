# NGINX Runtime Candidate

This is an independent, code-free Android runtime pack candidate. It packages
the upstream NGINX executable in its own Android package,
`top.linkora.runtime.nginx`, for a compatible Core process adapter to launch
under the Linkora host UID. It does not add a Binder provider or modify
Core/module contracts. It is not selectable or runnable from Linkora because
the Core launcher does not yet have an NGINX process adapter.

## Candidate Scope

- Upstream stable NGINX `1.30.8`, released November 19, 2026.
- ARM64, Android API 26 minimum, built with Android NDK `28.2.13676358`.
- HTTP static-file server with a single worker and no bundled third-party
  libraries. The standard HTTP reverse-proxy module is included for an
  explicitly configured proxy location.
- Default configuration binds only to `127.0.0.1:8080`, serves files relative
  to the runtime prefix, allows only GET/HEAD, denies directory listings, and
  does not attempt a privilege change. Access and error logs are stored below
  the private runtime prefix; access records contain only method and status,
  not query strings or request bodies.
- TLS, PCRE regular expressions/rewrite, gzip, FastCGI, mail, and stream modules
  are not built. This candidate is not a general internet-facing NGINX package
  and does not imply HTTPS support.

The config's relative `logs/nginx.pid` and `html` paths are resolved under the
prefix passed to NGINX. The host must create the private prefix's `logs` and
`html` directories and place the reviewed config at the selected `-c` path.
When running under Linkora, use a host-owned project/work directory and start
the executable with `-p <private-prefix>/ -c <private-prefix>/nginx.conf -g
'daemon off;'`. The configured loopback listener is intentionally not a
LAN listener. Do not use this default for public ingress.

## Optional Reverse Proxy

Proxying is not enabled by the shipped configuration. A project owner may add a
reviewed `location` using the included `proxy_pass` module, for example:

```nginx
location /api/ {
    limit_except GET HEAD { deny all; }
    proxy_pass http://127.0.0.1:9000/;
}
```

Only configure upstreams the project owner trusts. A proxy location can expose
local services and is an SSRF boundary; do not accept arbitrary upstream URLs or
make a loopback service reachable from untrusted clients. Keep the listener
bound to loopback unless the host explicitly provides network authorization.
NGINX reload uses `nginx -p <private-prefix>/ -c <config> -s reload`; graceful
shutdown uses `-s quit`.

## Upstream Integrity

The version, SHA-256, detached-signature URL, trusted OpenPGP key fingerprint,
NDK/API/ABI target, patch digest, APK identity and regression command are in
the root `runtime-build-config.json`. The build checks the configured SHA-256
and detached OpenPGP signature before extraction. The signing key comes from
`https://nginx.org/keys/pluknet.key`; NGINX links it from its [official PGP keys
page](https://nginx.org/en/pgp_keys.html), and its complete fingerprint is
pinned in the manifest.

The APK includes the upstream `LICENSE` unchanged as
`assets/licenses/NGINX-LICENSE.txt`. No PCRE, OpenSSL, zlib, third-party NGINX
modules, or other external source is linked into this candidate.

The pinned patch `runtime-nginx/patches/nginx-1.30.8-android-cross-build.patch`
changes NGINX's configure-time C compiler presence check from compile-and-run
to compile-only, since the Android binary cannot run on the Linux build host.
For the same reason, its `sizeof` probe uses standard AArch64 LP64 sizes
(`int` and `sig_atomic_t` 4; `long`, `long long`, pointers, `size_t`, `off_t`,
and `time_t` 8), fails closed for any unlisted type, and bypasses the
endianness execution probe because ARM64 Android is little endian. It makes the
GCC atomic-operation probe compile-only for AArch64 and adds NGINX's `__sync`
atomic primitives for AArch64, which this upstream release lacks in its Unix
atomic header. Other runtime feature probes retain upstream behavior. The pinned
patch is applied with GNU `patch --fuzz=0`, so source drift fails rather than
applying a compatibility hunk approximately. Bionic
introduced `glob()` and `globfree()` at API 28; the pack uses weak API
references and availability guards so API 26–27 can load. Wildcard `include`
directives are unavailable below API 28; the shipped config uses none. The
anonymous shared-memory probe is compile-only for this cross-target; the NDK
provides `MAP_ANON|MAP_SHARED` for the selected Android API. Patch SHA-256:
`1692fe363cce248041f99477bbf0201e1151e7346b6f1ad790dac6dd5871e7a7`.

## Build

The source, signature, key, and native build products are cached outside the
repository. The script writes its executable to an isolated payload directory
by default and never changes a checked-in runtime binary:

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
export LINKORA_RUNTIME_BUILD_CACHE="$HOME/.cache/linkora-runtime-builds"
scripts/build-runtime-candidate.sh nginx
```

The root candidate runner creates an isolated payload directory, verifies and
cross-compiles NGINX, packages and verifies the APK, then executes the host
regressions configured in the manifest. The APK module reads its version and
version code directly from the root manifest; there is no separate build
system. A debug APK is not a trusted production release.

## Host Regression Test

After building once (which verifies and extracts the pinned source), run:

```sh
scripts/test-nginx-runtime.sh
```

The test independently checks the source hash/signature, compiles the same
upstream release for the build host, validates the packaged default config,
and starts NGINX against private test fixtures. It covers static and proxied
GETs, denied POST, access/error log placement and redaction, graceful SIGHUP
reload, QUIT shutdown, and restart. The proxy route is only in the generated
test configuration; the shipped default remains static-only. This test does
not run the Android ARM64 executable. Release monitoring is available for
manual checks; scheduled monitoring remains disabled while validation is
`unvalidated`.

## Validation Status

Build stages are reported independently: source integrity, Android cross-
compilation, APK packaging, host regression, Core trust/catalog integration,
and device validation. A successful cross-compile or host regression is not
an Android runtime test. Emulator and physical-device behavior remain
untested until the integrated candidate is run by the existing ADB framework.

The module is integrated into the existing root Gradle project and candidate
pipeline. The APK package and host regressions do not establish Core catalog
trust, installation, process launch, lifecycle control or device compatibility.
Core execution and Android ARM64 execution require separate validation. The
shared ADB profile tests installed APK integrity, native execution, process
lifecycle, private-prefix files, loopback HTTP, method policy, proxying, logs,
reload, persistence and resource sampling on a selected device.

## Sources

- [Official stable releases](https://nginx.org/en/download.html)
- [NGINX source build options](https://nginx.org/en/docs/configure.html)
- [NGINX command-line switches](https://nginx.org/en/docs/switches.html)
- [Official NGINX release signing keys](https://nginx.org/en/pgp_keys.html)
