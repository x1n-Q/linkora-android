package top.linkora.mobile.pccontrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTelemetryParserTest {
    @Test
    fun `parses proc status fields including RSS and threads`() {
        val status = """
            Name:	node
            State:	S (sleeping)
            Pid:	4210
            PPid:	4100
            Threads:	11
            VmRSS:	  48120 kB
        """.trimIndent()

        val parsed = PhoneProcParser.parseStatus(status)
        assertEquals(4210, parsed?.pid)
        assertEquals(4100, parsed?.parentPid)
        assertEquals("node", parsed?.name)
        assertEquals("sleeping", parsed?.state)
        assertEquals(11, parsed?.threads)
        assertEquals(48_120L, parsed?.rssKb)
    }

    @Test
    fun `parses starttime ticks safely when comm contains spaces and parentheses`() {
        // Fields after (comm): 3=state(0) .. 22=starttime(19)
        val afterComm = listOf(
            "S", "1", "1", "1", "0", "-1", "4194304",
            "100", "0", "0", "0", "10", "5", "0", "0", "20", "0", "4", "0", "12345", "999",
        ).joinToString(" ")
        val statLine = "9876 (Linkora Worker (IO)) $afterComm"

        val startTicks = PhoneProcParser.parseStatStartTicks(statLine)
        assertEquals(12345L, startTicks)
        assertEquals(377L, PhoneProcParser.uptimeSecondsFromTicks(startTicks, systemUptimeSeconds = 500L, clockTicksPerSecond = 100L))
        assertNull(PhoneProcParser.parseStatStartTicks("broken line"))
    }

    @Test
    fun `redacts sensitive tokens in cmdline and classifies linkora runtime roles`() {
        val raw = "cloudflared\u0000tunnel\u0000run\u0000--token\u0000secret-jwt-value\u0000--url\u0000http://127.0.0.1:8787"
            .toByteArray(Charsets.UTF_8)
        val normalized = PhoneProcParser.normalizeCmdline(raw)
        assertFalse(normalized.contains("secret-jwt-value"))
        assertTrue(normalized.contains("cloudflared"))

        assertEquals("linkora-app", PhoneProcParser.classifyRole(100, 100, "top.linkora.mobile", "top.linkora.mobile"))
        assertEquals("mariadb", PhoneProcParser.classifyRole(101, 100, "mariadbd", "/data/app/mariadbd --port=3307"))
        assertEquals("node-runtime", PhoneProcParser.classifyRole(102, 100, "node", "/data/app/libnode.so server.js"))
        assertEquals("php-runtime", PhoneProcParser.classifyRole(103, 100, "php", "/data/app/php -S 127.0.0.1:8787"))
        assertEquals("tunnel-connector", PhoneProcParser.classifyRole(104, 100, "cloudflared", normalized))
    }

    @Test
    fun `parses children pid list cleanly`() {
        assertEquals(listOf(201, 202, 209), PhoneProcParser.parseChildrenPids(" 201  202\n201 209 -5 "))
    }
}
