package top.linkora.mobile.pccontrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PcControlDatabaseBrowserTest {
    @Test
    fun largeSchemasExposeUpToOneThousandTables() {
        assertEquals(1_000, PcControlDatabaseBrowser.MAX_TABLES)
    }

    @Test
    fun tableNamesAreTrimmedButOtherwisePreserved() {
        assertEquals(
            "Guest Book Entries",
            PcControlDatabaseBrowser.validateTableName("  Guest Book Entries  "),
        )
    }

    @Test
    fun emptyOversizedAndNullTableNamesAreRejected() {
        listOf("", "   ", "a".repeat(65), "users\u0000archive").forEach { value ->
            assertThrows(IllegalArgumentException::class.java) {
                PcControlDatabaseBrowser.validateTableName(value)
            }
        }
    }
}
