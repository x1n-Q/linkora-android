#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:?candidate runner must provide the isolated payload root}"
python3 "$repo_root/scripts/runtime_build_config.py" validate
build_script="$repo_root/scripts/build-openjdk-runtime.sh"
grep -Fq '(cd "$recipe_root" && env -u CFLAGS -u CXXFLAGS -u CPPFLAGS bash ./4_buildlibs.sh)' "$build_script" || {
  echo "FreeType Android cross-build must not inherit host compiler include flags." >&2
  exit 1
}
grep -Fq 'export CFLAGS="-I$ANDROID_INCLUDE"' "$build_script" || {
  echo "OpenJDK configure must use only the staged Android include directory." >&2
  exit 1
}
if grep -Fq 'export CFLAGS="${CFLAGS:+$CFLAGS }-I$ANDROID_INCLUDE -I$x11_include"' "$build_script"; then
  echo "Host X11 headers must not be added to Android compiler flags." >&2
  exit 1
fi
python3 "$repo_root/scripts/tests/test_openjdk_candidate.py"
