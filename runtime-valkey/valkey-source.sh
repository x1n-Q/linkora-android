#!/usr/bin/env bash
set -euo pipefail

valkey_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/runtime_build_common.sh
source "$valkey_root/scripts/runtime_build_common.sh"
VALKEY_VERSION="$(runtime_config_get valkey version)"
VALKEY_COMMIT="$(runtime_config_get valkey source commit)"
VALKEY_TREE="$(runtime_config_get valkey source tree)"
VALKEY_SOURCE_SHA256="$(runtime_config_get valkey source sha256)"
VALKEY_REPO_URL="$(runtime_config_get valkey releaseVerification repositoryUrl)"
VALKEY_RELEASE_API="$(runtime_config_get valkey releaseVerification releaseApiUrl)"
VALKEY_RELEASE_API="${VALKEY_RELEASE_API//\{version\}/$VALKEY_VERSION}"
VALKEY_COMMIT_API="$(runtime_config_get valkey releaseVerification commitApiUrl)"
VALKEY_COMMIT_API="${VALKEY_COMMIT_API//\{commit\}/$VALKEY_COMMIT}"
VALKEY_GITHUB_SIGNING_KEY_URL="$(runtime_config_get valkey releaseVerification signingKeyUrl)"
VALKEY_GITHUB_SIGNING_KEY_ID="$(runtime_config_get valkey releaseVerification signingKeyId)"
VALKEY_GITHUB_PRIMARY_FINGERPRINT="$(runtime_config_get valkey releaseVerification trustedPrimaryFingerprint)"
valkey_cache="${LINKORA_RUNTIME_BUILD_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/linkora-runtime-builds}"
valkey_work="$valkey_cache/valkey-$VALKEY_VERSION-$VALKEY_COMMIT"
valkey_repo="$valkey_work/upstream"

valkey_verify_upstream() {
  local release_json="$valkey_work/release.json"
  local commit_json="$valkey_work/commit.json"
  local key_file="$valkey_work/github-signing-keys.gpg"
  local payload="$valkey_work/commit-payload.txt"
  local signature="$valkey_work/commit-signature.asc"
  mkdir -p "$valkey_work"
  local auth=()
  if [[ -n "${GITHUB_TOKEN:-}" ]]; then
    auth=(-H "Authorization: Bearer $GITHUB_TOKEN")
  fi
  curl --proto '=https' --tlsv1.2 --fail --location --silent --show-error \
    -H 'Accept: application/vnd.github+json' -H 'User-Agent: Linkora-Valkey-Candidate' \
    "${auth[@]}" "$VALKEY_RELEASE_API" --output "$release_json"
  curl --proto '=https' --tlsv1.2 --fail --location --silent --show-error \
    -H 'Accept: application/vnd.github+json' -H 'User-Agent: Linkora-Valkey-Candidate' \
    "${auth[@]}" "$VALKEY_COMMIT_API" --output "$commit_json"
  curl --proto '=https' --tlsv1.2 --fail --location --silent --show-error \
    "$VALKEY_GITHUB_SIGNING_KEY_URL" --output "$key_file"
  python3 - "$release_json" "$commit_json" "$payload" "$signature" \
    "$VALKEY_VERSION" "$VALKEY_COMMIT" "$VALKEY_GITHUB_SIGNING_KEY_ID" <<'PY'
import json
import sys

release = json.load(open(sys.argv[1], encoding="utf-8"))
commit = json.load(open(sys.argv[2], encoding="utf-8"))
verification = commit["commit"]["verification"]
expected_version, expected_commit, expected_key = sys.argv[5:8]
if release.get("tag_name") != expected_version or release.get("draft") or release.get("prerelease"):
    raise SystemExit("Pinned Valkey release is missing, a draft, or a prerelease")
if commit.get("sha") != expected_commit:
    raise SystemExit("GitHub returned a different Valkey release commit")
if not verification.get("verified") or verification.get("reason") != "valid":
    raise SystemExit("GitHub did not validate the pinned Valkey commit signature")
signature = verification.get("signature") or ""
payload = verification.get("payload") or ""
if "BEGIN PGP SIGNATURE" not in signature or "END PGP SIGNATURE" not in signature:
    raise SystemExit("GitHub commit response does not contain the validated signature")
if not payload or not commit.get("sha"):
    raise SystemExit("GitHub commit response is missing its signed payload")
open(sys.argv[3], "w", encoding="utf-8").write(payload)
open(sys.argv[4], "w", encoding="ascii").write(signature)
print("Valkey release and signed commit verified by GitHub API")
print("version=" + expected_version)
print("commit=" + expected_commit)
print("key_id=" + expected_key)
print("published=" + str(release.get("published_at", "unknown")))
print("release_url=" + str(release.get("html_url", "unknown")))
PY
  local gnupg_home="$valkey_work/gnupg" signature_status primary_fingerprint signing_fingerprint
  mkdir -p "$gnupg_home"
  chmod 700 "$gnupg_home"
  GNUPGHOME="$gnupg_home" gpg --batch --import "$key_file" >/dev/null 2>&1
  signature_status="$(GNUPGHOME="$gnupg_home" gpg --batch --status-fd=1 \
    --verify "$signature" "$payload" 2>&1)" || {
    printf '%s\n' "$signature_status" >&2
    echo "Valkey release commit signature failed local verification." >&2
    return 1
  }
  primary_fingerprint="$(awk '$2 == "VALIDSIG" { print toupper($12) }' <<<"$signature_status")"
  signing_fingerprint="$(awk '$2 == "VALIDSIG" { print toupper($3) }' <<<"$signature_status")"
  [[ "$primary_fingerprint" == "$VALKEY_GITHUB_PRIMARY_FINGERPRINT" &&
     "${signing_fingerprint: -16}" == "$VALKEY_GITHUB_SIGNING_KEY_ID" ]] || {
    printf '%s\n' "$signature_status" >&2
    echo "Valkey release commit was not signed by the pinned GitHub web-flow key." >&2
    return 1
  }
  echo "Valkey commit signature cryptographically verified against primary fingerprint $primary_fingerprint"
}

valkey_checkout_source() {
  local destination="$1"
  mkdir -p "$valkey_work"
  if [[ ! -d "$valkey_repo/.git" ]]; then
    mkdir -p "$valkey_repo"
    git -C "$valkey_repo" init --quiet
    git -C "$valkey_repo" remote add origin "$VALKEY_REPO_URL"
  fi
  [[ "$(git -C "$valkey_repo" remote get-url origin)" == "$VALKEY_REPO_URL" ]] || {
    echo "Cached Valkey source repository has an unexpected origin." >&2
    return 1
  }
  git -C "$valkey_repo" fetch --quiet --depth=1 origin "$VALKEY_COMMIT"
  local actual_commit actual_tree
  actual_commit="$(git -C "$valkey_repo" rev-parse FETCH_HEAD^{commit})"
  actual_tree="$(git -C "$valkey_repo" rev-parse FETCH_HEAD^{tree})"
  [[ "$actual_commit" == "$VALKEY_COMMIT" && "$actual_tree" == "$VALKEY_TREE" ]] || {
    echo "Fetched Valkey source does not match the pinned commit and tree." >&2
    return 1
  }
  mkdir -p "$destination"
  git -C "$valkey_repo" archive --format=tar "$actual_commit" | tar --extract --no-same-owner --directory "$destination"
  grep -Fqx "#define VALKEY_VERSION \"$VALKEY_VERSION\"" "$destination/src/version.h" || {
    echo "Valkey source version does not match the pinned release." >&2
    return 1
  }
  cmp -s "$destination/COPYING" "$valkey_root/runtime-valkey/src/main/assets/licenses/VALKEY-COPYING.txt" || {
    echo "Packaged Valkey license differs from the verified upstream license." >&2
    return 1
  }
  local archive_sha256
  archive_sha256="$(git -C "$valkey_repo" archive --format=tar "$actual_commit" | sha256sum | awk '{print $1}')"
  [[ "$archive_sha256" == "$VALKEY_SOURCE_SHA256" ]] || {
    echo "Generated Valkey source archive digest does not match runtime-build-config.json." >&2
    return 1
  }
  printf 'commit=%s\ntree=%s\narchive_sha256=%s\n' "$actual_commit" "$actual_tree" "$archive_sha256"
}
