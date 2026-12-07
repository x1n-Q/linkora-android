#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
prepare="$repo_root/scripts/prepare_python_runtime_test_dependencies.py"

for argument in "$@"; do
  if [[ "$argument" == "--no-build" ]]; then
    printf '%s\n' "Python QA must rebuild the Android test APK after staging its wheelhouse; --no-build is unsupported." >&2
    exit 2
  fi
done

cleanup_wheelhouse() {
  python3 "$prepare" --clean || printf '%s\n' "Warning: generated Python test wheelhouse was not removed." >&2
}
trap cleanup_wheelhouse EXIT

python3 "$prepare"
python3 "$repo_root/scripts/run_runtime_device_tests.py" --profile python "$@"
