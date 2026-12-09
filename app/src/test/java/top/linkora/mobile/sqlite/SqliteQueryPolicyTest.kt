package top.linkora.mobile.sqlite

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class SqliteQueryPolicyTest {
    @Test
    fun readOnlyAllowsSafeSelectWithExplainValuesAndAllowListedPragmas() {
        val allowed = listOf(
            "SELECT * FROM users LIMIT 10;",
            "-- leading comment\nSELECT 'INSERT INTO fake' AS note;",
            "WITH cte AS (SELECT 1 AS n) SELECT * FROM cte;",
            "EXPLAIN QUERY PLAN SELECT 1;",
            "VALUES (1, 'a'), (2, 'b');",
            "PRAGMA table_info(\"users\");",
            "PRAGMA integrity_check;",
            "PRAGMA main.foreign_key_list('orders');",
        )
        for (sql in allowed) {
            assertEquals(sql.trim(), SqliteQueryPolicy.validate(sql, SqliteAccessMode.ReadOnly))
        }
    }

    @Test
    fun readOnlyBlocksWritesDdlTransactionsMultiStatementsAndMutatingPragmas() {
        val blocked = listOf(
            "INSERT INTO users(name) VALUES ('a');",
            "UPDATE users SET name = 'b';",
            "DELETE FROM users;",
            "CREATE TABLE t(id INTEGER);",
            "DROP TABLE users;",
            "ALTER TABLE users ADD COLUMN age INTEGER;",
            "BEGIN; SELECT 1; COMMIT;",
            "SELECT 1; SELECT 2;",
            "PRAGMA user_version = 42;",
            "PRAGMA writable_schema;",
            "WITH cte AS (SELECT 1) INSERT INTO t SELECT * FROM cte;",
        )
        for (sql in blocked) {
            assertBlocked(sql, SqliteAccessMode.ReadOnly)
        }
    }

    @Test
    fun bothModesBlockDotCommandsAttachDetachLoadExtensionAndVacuumInto() {
        val alwaysBlocked = listOf(
            ".shell id",
            "SELECT 1;\n.shell id",
            "  .open /data/data/other/db.sqlite",
            ".output /tmp/out.txt",
            "ATTACH DATABASE '/tmp/other.db' AS other;",
            "DETACH DATABASE other;",
            "SELECT load_extension('/tmp/evil.so');",
            "VACUUM INTO '/tmp/exfil.db';",
            "SELECT 'a\u0000b';",
            "SELECT " + "1".repeat(SqliteQueryPolicy.MAX_SQL_CHARS + 1),
        )
        for (sql in alwaysBlocked) {
            assertBlocked(sql, SqliteAccessMode.ReadOnly)
            assertBlocked(sql, SqliteAccessMode.ReadWrite)
        }
    }

    @Test
    fun readWriteAllowsBoundedDdlDmlAndTransactions() {
        val script = """
            BEGIN TRANSACTION;
            CREATE TABLE items(id INTEGER PRIMARY KEY, label TEXT);
            INSERT INTO items(label) VALUES ('alpha'), ('beta');
            UPDATE items SET label = 'alpha2' WHERE id = 1;
            COMMIT;
            SELECT id, label FROM items ORDER BY id;
        """.trimIndent()
        assertEquals(script, SqliteQueryPolicy.validate(script, SqliteAccessMode.ReadWrite))

        val tooManyStatements = (1..25).joinToString(" ") { "SELECT $it;" }
        assertBlocked(tooManyStatements, SqliteAccessMode.ReadWrite)
    }

    private fun assertBlocked(sql: String, mode: SqliteAccessMode) {
        try {
            SqliteQueryPolicy.validate(sql, mode)
            fail("Expected SqlitePolicyException in $mode for: $sql")
        } catch (_: SqlitePolicyException) {
            // expected
        }
    }
}
