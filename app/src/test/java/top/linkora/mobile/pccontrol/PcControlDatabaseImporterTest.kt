package top.linkora.mobile.pccontrol

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PcControlDatabaseImporterTest {
    @Test
    fun statementsRespectQuotedSemicolonsAndComments() {
        val statements = mutableListOf<String>()
        PcControlDatabaseImporter.readStatements(
            StringReader(
                """
                -- schema comment
                CREATE TABLE notes (body VARCHAR(80));
                INSERT INTO notes VALUES ('hello; world'), ("second; value");
                # another comment
                INSERT INTO notes VALUES ('it\'s ready');
                """.trimIndent(),
            ),
            statements::add,
        )

        assertEquals(3, statements.size)
        assertEquals("CREATE TABLE notes (body VARCHAR(80))", statements[0])
        assertEquals("INSERT INTO notes VALUES ('hello; world'), (\"second; value\")", statements[1])
    }

    @Test
    fun unterminatedQuotedValueIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            PcControlDatabaseImporter.readStatements(StringReader("INSERT INTO notes VALUES ('open);")) {}
        }
    }

    @Test
    fun mariaDbReplaceIsDisabledUntilVerifiedBackupWorkflowExists() {
        PcControlDatabaseImporter.requireAdditiveImport(replace = false)
        val error = assertThrows(IllegalArgumentException::class.java) {
            PcControlDatabaseImporter.requireAdditiveImport(replace = true)
        }
        org.junit.Assert.assertTrue(
            error.message.orEmpty().contains("disabled", ignoreCase = true),
        )
    }
}
