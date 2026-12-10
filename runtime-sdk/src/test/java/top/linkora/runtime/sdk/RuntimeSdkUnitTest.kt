package top.linkora.runtime.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class RuntimeSdkUnitTest {

    @Test
    fun logBufferSupportsCursorPaginationEvictionAndLiveStream() {
        val buf = RuntimeLogBuffer(maxLines = 5)
        for (i in 1..7) {
            buf.append("line-$i")
        }
        // Only last 5 retained (seq 2..6 -> line-3..line-7)
        val page1 = buf.read(cursor = 0L, limit = 3)
        assertEquals(listOf("line-3", "line-4", "line-5"), page1.lines)
        assertEquals(5L, page1.nextCursor)

        val page2 = buf.read(cursor = page1.nextCursor, limit = 10)
        assertEquals(listOf("line-6", "line-7"), page2.lines)
        assertEquals(7L, page2.nextCursor)

        val streamOut = ByteArrayOutputStream()
        buf.attachSubscriber(streamOut, replayLines = 2)
        buf.append("live-8")
        val streamed = streamOut.toString(Charsets.UTF_8.name())
        assertTrue(streamed.contains("line-6\nline-7\nlive-8\n"))
    }

    @Test
    fun processInspectorParsesVmRssKb() {
        val status = """
            Name:   libbun_runtime.so
            State:  S (sleeping)
            Pid:    12345
            VmSize:   42000 kB
            VmRSS:     9216 kB
            Threads:        4
        """.trimIndent()
        assertEquals(9216L, ProcessInspector.parseVmRssKb(status))
    }

    @Test
    fun projectSyncHelperRejectsPathTraversalAndParsesManifest() {
        val manifest = """
            {
              "projectId": "demo",
              "revision": "rev-1",
              "files": [
                { "path": "index.ts", "sha256": "abc123", "sizeBytes": 42 },
                { "path": "src/server.ts", "sha256": "def456", "sizeBytes": 128 }
              ]
            }
        """.trimIndent()
        val entries = ProjectSyncHelper.parseManifest(manifest)
        assertEquals(2, entries.size)
        assertEquals("src/server.ts", entries[1].path)

        val root = java.nio.file.Files.createTempDirectory("linkora-sync-test").toFile()
        try {
            val safe = ProjectSyncHelper.resolveSafeFile(root, "src/server.ts")
            assertTrue(safe.path.startsWith(root.canonicalPath + File.separator))

            var rejected = false
            try {
                ProjectSyncHelper.resolveSafeFile(root, "../escape.txt")
            } catch (_: IllegalArgumentException) {
                rejected = true
            }
            assertTrue("Expected path traversal to be rejected", rejected)
        } finally {
            root.deleteRecursively()
        }
    }
}
