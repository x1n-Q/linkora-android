#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
apk="${1:-$repo_root/runtime-python/build/outputs/apk/debug/runtime-python-debug.apk}"
python3 "$repo_root/scripts/runtime_build_config.py" validate
python3 "$repo_root/scripts/tests/test_python_runtime_build.py"
python3 "$repo_root/scripts/tests/test_python_runtime_test_dependencies.py"
"$repo_root/scripts/verify-python-runtime.sh" "$apk"
echo "Python host packaging regressions passed. Android execution remains a separate device-test stage."
