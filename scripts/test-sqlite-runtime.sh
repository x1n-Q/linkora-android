#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$repo_root/scripts/runtime_build_common.sh"

runtime_id="sqlite"
version="$(runtime_config_get "$runtime_id" version)"
archive_version="$(runtime_config_get "$runtime_id" source.archiveVersion)"
source_url="$(runtime_config_get "$runtime_id" source.url)"
source_sha3="$(runtime_config_get "$runtime_id" source.sha3_256)"
runtime_require_commands cc tar curl python3
runtime_get_work_dir "$runtime_id"
work_dir="$RUNTIME_WORK_DIR"
trap runtime_cleanup EXIT

archive="$work_dir/downloads/sqlite-autoconf-${archive_version}.tar.gz"
runtime_download_verified_sha3 "$source_url" "$archive" "$source_sha3"
test_dir="$(mktemp -d)"
trap 'rm -rf "$test_dir"; runtime_cleanup' EXIT
tar -xzf "$archive" -C "$test_dir"
source_dir="$test_dir/sqlite-autoconf-${archive_version}"
[[ -f "$source_dir/shell.c" && -f "$source_dir/sqlite3.c" && -f "$source_dir/sqlite3.h" ]] || {
  echo "Verified SQLite archive did not contain the expected CLI sources." >&2
  exit 1
}

grep -Eq "^#define SQLITE_VERSION[[:space:]]+\"$version\"$" "$source_dir/sqlite3.h" || {
  echo "SQLite test source version does not match $version." >&2
  exit 1
}

binary="$test_dir/sqlite3"
"${CC:-cc}" -O2 -DSQLITE_THREADSAFE=1 -DSQLITE_ENABLE_FTS5=1 \
  -DSQLITE_ENABLE_RTREE=1 -DSQLITE_ENABLE_DBSTAT_VTAB=1 \
  -DSQLITE_ENABLE_MATH_FUNCTIONS=1 -DSQLITE_OMIT_LOAD_EXTENSION=1 \
  "$source_dir/shell.c" "$source_dir/sqlite3.c" -pthread -ldl -lm -o "$binary"

[[ "$("$binary" -version | awk '{print $1}')" == "$version" ]]
database="$test_dir/persistent.db"
batch_output="$("$binary" -safe -batch -bail -list -noheader "$database" <<'SQL'
PRAGMA journal_mode=WAL;
CREATE TABLE records (id INTEGER PRIMARY KEY, value TEXT NOT NULL);
BEGIN IMMEDIATE;
INSERT INTO records(value) VALUES ('before'), ('ephemeral');
UPDATE records SET value = 'after' WHERE id = 1;
DELETE FROM records WHERE value = 'ephemeral';
COMMIT;
BEGIN IMMEDIATE;
INSERT INTO records(value) VALUES ('rolled-back');
ROLLBACK;
SELECT id || ':' || value FROM records ORDER BY id;
SQL
)"
[[ "${batch_output##*$'\n'}" == "1:after" ]]

persisted_output="$("$binary" -safe -batch -bail -list -noheader "$database" \
  'SELECT COUNT(*) || ":" || COALESCE(GROUP_CONCAT(value, ","), "") FROM records;')"
[[ "$persisted_output" == "1:after" ]]

features_output="$("$binary" -safe -batch -bail -list -noheader :memory: <<'SQL'
CREATE VIRTUAL TABLE docs USING fts5(body);
INSERT INTO docs(body) VALUES ('linkora sqlite runtime');
CREATE VIRTUAL TABLE boxes USING rtree(id, minX, maxX, minY, maxY);
INSERT INTO boxes VALUES (1, 0.0, 10.0, 0.0, 10.0);
SELECT (SELECT COUNT(*) FROM docs WHERE docs MATCH 'sqlite') || ':' ||
       (SELECT COUNT(*) FROM boxes WHERE maxX >= 5.0) || ':' ||
       CAST(sqrt(81) AS INTEGER) || ':' ||
       (SELECT COUNT(*) >= 1 FROM dbstat);
SQL
)"
[[ "$features_output" == "1:1:9:1" ]]

if "$binary" -batch -bail -list -noheader :memory: \
    "SELECT load_extension('nonexistent');" >"$test_dir/loadext.out" 2>"$test_dir/loadext.err"; then
  echo "SQLite unexpectedly permitted load_extension despite SQLITE_OMIT_LOAD_EXTENSION=1." >&2
  exit 1
fi
grep -qi 'no such function: load_extension' "$test_dir/loadext.err"

filesystem_path="$test_dir/sqlite-shell-file.txt"
filesystem_output="$("$binary" -batch -list -noheader :memory: \
  "SELECT writefile('$filesystem_path', CAST('written-by-sqlite' AS BLOB)); SELECT CAST(readfile('$filesystem_path') AS TEXT);")"
[[ "${filesystem_output##*$'\n'}" == "written-by-sqlite" ]]

if "$binary" -safe -batch -bail -list -noheader "$database" \
    'SELECT * FROM table_that_does_not_exist;' >"$test_dir/error.out" 2>"$test_dir/error.err"; then
  echo "SQLite did not fail the batch for invalid SQL." >&2
  exit 1
fi
[[ -s "$test_dir/error.err" ]]

sentinel="$test_dir/safe-mode-command-ran"
printf '.shell touch %s\n' "$sentinel" | "$binary" -safe "$database" \
  >"$test_dir/safe.out" 2>"$test_dir/safe.err" || true
[[ ! -e "$sentinel" ]]
grep -qi 'safe' "$test_dir/safe.err"

interactive_output="$(printf "SELECT 'interactive-ok';\\n.quit\\n" | \
  "$binary" -safe -interactive -list -noheader "$database" 2>"$test_dir/interactive.err")"
[[ "$interactive_output" == *"interactive-ok"* ]]

printf 'SQLite %s host CLI regression passed: version, WAL/CRUD/commit/rollback, persistence, FTS5/R*Tree/math/dbstat, disabled load_extension, shell filesystem functions, error handling, safe mode and interactive input.\n' "$version"
