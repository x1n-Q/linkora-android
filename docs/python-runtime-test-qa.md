# Python Runtime Test QA

The Python runtime's test-only dependency set is separate from `runtime-python`.
It is downloaded on the host, checked against exact PyPI SHA-256 pins and wheel
metadata, staged under Android instrumentation assets, and embedded only in the
Android test APK. Instrumentation has no dependency on internet access.

## Run

Connect an emulator or a dedicated test device, then run:

```sh
scripts/run_python_runtime_device_tests.sh --serial emulator-5554
```

The wrapper stages the pinned wheelhouse before the existing ADB runtime-test
runner builds the QA host, test APK, and Python pack. It removes only the
wheelhouse it generated after the run. To prepare assets without starting QA:

```sh
python3 scripts/prepare_python_runtime_test_dependencies.py
python3 scripts/prepare_python_runtime_test_dependencies.py --clean
```

The source lock and framework smoke-app versions are in
[`app/src/androidTest/assets/python-runtime-test-dependencies.json`](../app/src/androidTest/assets/python-runtime-test-dependencies.json).
The lock pins direct and transitive requirements, exact wheel filenames, HTTPS
artifact URLs, SHA-256 hashes, and wheel tags. MarkupSafe is pinned to its
official CPython 3.14 Android ARM64 wheel; the other artifacts are pure-Python
universal wheels. The host helper refuses unpinned hosts, hashes, package
metadata, tags, unsafe archive members, or unexpected artifacts.

The FastAPI smoke fixture is pinned to 0.123.0 with Pydantic 1.10.26. This is a
test compatibility set, not a recommendation for application dependencies: it
keeps the fixture on FastAPI's Pydantic-v1-compatible API and avoids adding
Pydantic Core's native extension to the test APK. Flask/FastAPI versions are
reported by the apps, and the adapter compares all installed distributions to
the checked-in lock before starting either server.

## Device Checks

The adapter runs CPython's bundled `ensurepip` through a disposable pip-enabled
virtual environment, then installs the locked wheel set with `--no-index`,
`--only-binary=:all:`, and `--require-hashes`. It checks installed package
versions and starts real Flask and FastAPI applications on `127.0.0.1` using
the venv interpreter. Each app must pass a JSON health request and a JSON POST
echo round-trip. FastAPI's request model and Uvicorn ASGI server are exercised;
Flask's Werkzeug server and JSON request handling are exercised.

Wheelhouse, venv, extracted stdlib and smoke scripts are stored in disposable
app cache and removed after instrumentation. The runtime APK and its payload
are not changed. These are adapter-level child-process tests, not a claim that
Linkora Core currently trusts or launches Python from a project.

Device results are produced by the existing
[`runtime-device-testing.md`](runtime-device-testing.md) JSON report. A missing
or offline emulator/device remains `untested`; host-side wheel verification and
APK packaging cannot turn it into a device pass. Emulator execution is left to
the lead agent.
