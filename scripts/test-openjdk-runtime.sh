#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:?candidate runner must provide the isolated payload root}"
python3 "$repo_root/scripts/runtime_build_config.py" validate
python3 "$repo_root/scripts/tests/test_openjdk_candidate.py"
