package top.linkora.mobile.pccontrol

import android.content.Context
import java.sql.Blob
import java.sql.Clob
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.util.Properties
import top.linkora.mobile.mariadb.MariaDbCredentialStore
import top.linkora.pccontrol.contract.transport.PcControlJson

/** Bounded, read-only MariaDB views for the phone-hosted management panel. */
internal class PcControlDatabaseBrowser(context: Context) {
    private val appContext = context.applicationContext

    fun tables(): String = openConnection().use { connection ->
        val credentials = MariaDbCredentialStore.load(appContext)
        val discoveredTables = connection.prepareStatement(
            """
            SELECT TABLE_NAME, TABLE_ROWS, DATA_LENGTH, INDEX_LENGTH
            FROM information_schema.TABLES
            WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = 'BASE TABLE'
            ORDER BY TABLE_NAME
            LIMIT ${MAX_TABLES + 1}
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, credentials.database)
            statement.executeQuery().use { result ->
                buildList {
                    while (result.next()) {
                        val dataBytes = nullableLong(result, "DATA_LENGTH")
                        val indexBytes = nullableLong(result, "INDEX_LENGTH")
                        add(
                            PcControlJson.obj(
                                "name" to PcControlJson.string(result.getString("TABLE_NAME")),
                                "estimatedRows" to PcControlJson.nullableNum(
                                    nullableLong(result, "TABLE_ROWS"),
                                ),
                                "sizeBytes" to PcControlJson.nullableNum(
                                    if (dataBytes == null && indexBytes == null) {
                                        null
                                    } else {
                                        (dataBytes ?: 0L) + (indexBytes ?: 0L)
                                    },
                                ),
                            ),
                        )
                    }
                }
            }
        }
        val tables = discoveredTables.take(MAX_TABLES)
        PcControlJson.obj(
            "databaseName" to PcControlJson.string(credentials.database),
            "tables" to PcControlJson.array(tables),
            "limited" to PcControlJson.bool(discoveredTables.size > MAX_TABLES),
        )
    }

    fun table(tableName: String): String {
        val name = validateTableName(tableName)
        return openConnection().use { connection ->
            requireTableExists(connection, name)
            val safeName = name.replace("`", "``")
            connection.createStatement().use { statement ->
                statement.maxRows = MAX_ROWS + 1
                statement.executeQuery("SELECT * FROM `$safeName` LIMIT ${MAX_ROWS + 1}").use { result ->
                    renderTable(name, result)
                }
            }
        }
    }

    private fun renderTable(tableName: String, result: ResultSet): String {
        val metadata = result.metaData
        val visibleColumns = minOf(metadata.columnCount, MAX_COLUMNS)
        val columns = (1..visibleColumns).map { index ->
            PcControlJson.obj(
                "name" to PcControlJson.string(metadata.getColumnLabel(index)),
                "type" to PcControlJson.string(metadata.getColumnTypeName(index)),
            )
        }
        val rows = mutableListOf<String>()
        var payloadBytes = columns.sumOf { it.toByteArray(Charsets.UTF_8).size }
        var truncated = metadata.columnCount > visibleColumns
        while (result.next()) {
            if (rows.size >= MAX_ROWS) {
                truncated = true
                break
            }
            val row = PcControlJson.array(
                (1..visibleColumns).map { index ->
                    formatValue(result.getObject(index))?.let(PcControlJson::string) ?: "null"
                },
            )
            val rowBytes = row.toByteArray(Charsets.UTF_8).size
            if (payloadBytes + rowBytes > MAX_ROW_PAYLOAD_BYTES) {
                truncated = true
                break
            }
            rows += row
            payloadBytes += rowBytes
        }
        return PcControlJson.obj(
            "table" to PcControlJson.string(tableName),
            "columns" to PcControlJson.array(columns),
            "rows" to PcControlJson.array(rows),
            "truncated" to PcControlJson.bool(truncated),
            "rowLimit" to PcControlJson.num(MAX_ROWS.toLong()),
            "columnLimit" to PcControlJson.num(MAX_COLUMNS.toLong()),
        )
    }

    private fun requireTableExists(connection: Connection, tableName: String) {
        val credentials = MariaDbCredentialStore.load(appContext)
        val exists = connection.prepareStatement(
            """
            SELECT 1
            FROM information_schema.TABLES
            WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND TABLE_TYPE = 'BASE TABLE'
            LIMIT 1
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, credentials.database)
            statement.setString(2, tableName)
            statement.executeQuery().use(ResultSet::next)
        }
        require(exists) { "That database table is no longer available." }
    }

    private fun openConnection(): Connection {
        val credentials = MariaDbCredentialStore.load(appContext)
        Class.forName("org.mariadb.jdbc.Driver")
        val properties = Properties().apply {
            setProperty("user", credentials.username)
            setProperty("password", credentials.password)
            setProperty("connectTimeout", "2500")
            setProperty("socketTimeout", "3500")
        }
        return DriverManager.getConnection(
            "jdbc:mariadb://${credentials.host}:${credentials.port}/${credentials.database}",
            properties,
        ).also { connection ->
            runCatching { connection.isReadOnly = true }
        }
    }

    private fun formatValue(value: Any?): String? = when (value) {
        null -> null
        is ByteArray -> "[${value.size} binary bytes]"
        is Blob -> "[${value.length()} byte blob]"
        is Clob -> value.getSubString(1, minOf(value.length(), VALUE_LIMIT.toLong()).toInt())
        else -> value.toString().let { text ->
            if (text.length > VALUE_LIMIT) text.take(VALUE_LIMIT) + "..." else text
        }
    }

    private fun nullableLong(result: ResultSet, column: String): Long? =
        result.getLong(column).let { value -> if (result.wasNull()) null else value }

    internal companion object {
        const val MAX_TABLES = 1_000
        const val MAX_ROWS = 100
        const val MAX_COLUMNS = 32
        const val VALUE_LIMIT = 180
        private const val MAX_ROW_PAYLOAD_BYTES = 38_000

        fun validateTableName(value: String): String {
            val name = value.trim()
            require(name.length in 1..64 && '\u0000' !in name) {
                "Choose a valid database table."
            }
            return name
        }
    }
}
