#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
python3 "$repo_root/scripts/runtime_build_config.py" validate
python3 - "$repo_root" <<'PY'
import pathlib
import sys

root = pathlib.Path(sys.argv[1])
service = (root / "runtime-postgresql/src/main/java/top/linkora/runtime/postgresql/PostgresqlRuntimeService.kt").read_text()
activity = (root / "runtime-postgresql/src/main/java/top/linkora/runtime/postgresql/PostgresqlRuntimeActivity.kt").read_text()
manifest = (root / "runtime-postgresql/src/main/AndroidManifest.xml").read_text()
checks = {
    "host-only listener": '"-h", LOOPBACK' in service and 'const val LOOPBACK = "127.0.0.1"' in service,
    "SCRAM authentication": '"--auth-local=scram-sha-256"' in service and '"--auth-host=scram-sha-256"' in service,
    "app-private persistent data": 'File(service.filesDir, "postgresql")' in service,
    "no automatic major upgrade": "Automatic major upgrades are disabled" in service,
    "bounded command output": "MAX_COMMAND_OUTPUT_BYTES" in service,
    "bounded support extraction": "MAX_UNPACKED_BYTES" in service,
    "same-UID local Binder auth": "Binder.getCallingUid() == AndroidProcess.myUid()" in service,
    "pipe-close IOException guard": "catch (_: IOException)" in service,
    "signature permission": 'android:permission="${linkoraModulePermission}"' in manifest,
    "foreground user activation": 'android:foregroundServiceType="specialUse"' in manifest,
    "interactive open activity": 'android:name=".PostgresqlRuntimeActivity"' in manifest
    and "Theme.NoDisplay" not in manifest
    and "class PostgresqlRuntimeActivity : Activity()" in activity,
}
failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(f"{'PASS' if passed else 'FAIL'} {name}")
if failed:
    raise SystemExit("PostgreSQL source policy checks failed: " + ", ".join(failed))

license_file = root / "runtime-postgresql/src/main/assets/licenses/POSTGRESQL-COPYRIGHT.txt"
if not license_file.is_file() or "PostgreSQL Database Management System" not in license_file.read_text():
    raise SystemExit("PostgreSQL upstream notice is missing or unexpected")
print("PASS PostgreSQL license notice")
PY
