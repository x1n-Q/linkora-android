package top.linkora.mobile.valkey

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValkeyClientAndRecoveryTest {
    @Test
    fun parsesQuotedCommandTokens() {
        val tokens = ValkeyClient.parseCommandTokens("SET greeting \"hello valkey\" EX 60")
        assertEquals(listOf("SET", "greeting", "hello valkey", "EX", "60"), tokens)
    }

    @Test
    fun blocksDangerousAdminCommands() {
        assertTrue(ValkeyClient.isAllowedCommand("GET"))
        assertTrue(ValkeyClient.isAllowedCommand("set"))
        assertTrue(ValkeyClient.isAllowedCommand("HGETALL"))
        assertFalse(ValkeyClient.isAllowedCommand("SHUTDOWN"))
        assertFalse(ValkeyClient.isAllowedCommand("CONFIG"))
        assertFalse(ValkeyClient.isAllowedCommand("DEBUG"))
        assertFalse(ValkeyClient.isAllowedCommand("FLUSHALL"))
        assertFalse(ValkeyClient.isAllowedCommand("EVAL"))
        assertFalse(ValkeyClient.isAllowedCommand("MODULE"))
    }

    @Test
    fun encodesAndDecodesResp2Replies() {
        val encoded = ValkeyClient.encodeRespCommand(listOf("SET", "k", "v")).toString(Charsets.UTF_8)
        assertEquals("*3\r\n$3\r\nSET\r\n$1\r\nk\r\n$1\r\nv\r\n", encoded)

        val stream = BufferedInputStream(
            ByteArrayInputStream("*2\r\n$3\r\nfoo\r\n:42\r\n".toByteArray(Charsets.UTF_8)),
        )
        val parsed = ValkeyClient.readRespValue(stream) as RespValue.Array
        assertEquals(2, parsed.items?.size)
        assertEquals("foo", (parsed.items?.get(0) as RespValue.BulkString).value)
        assertEquals(42L, (parsed.items?.get(1) as RespValue.Integer).value)
    }

    @Test
    fun strictlyMatchesOnlyOwnedValkeyDaemon() {
        val dataDir = File("/data/user/0/top.linkora.mobile.pccontrolqa/files/valkey/data")
        val pidFile = File("/data/user/0/top.linkora.mobile.pccontrolqa/files/valkey/valkey.pid")
        val owned = listOf(
            "/data/app/~~abc/top.linkora.runtime.valkey/lib/arm64/libvalkey_runtime.so",
            "--bind", "127.0.0.1",
            "--dir", dataDir.absolutePath,
            "--pidfile", pidFile.absolutePath,
        )
        assertTrue(ValkeyRuntimeService.isOwnedValkeyCommandLine(owned, dataDir, pidFile))

        val otherPkg = listOf(
            "/data/app/~~abc/top.linkora.runtime.valkey/lib/arm64/libvalkey_runtime.so",
            "--dir", "/data/user/0/top.linkora.mobile/files/valkey/data",
            "--pidfile", "/data/user/0/top.linkora.mobile/files/valkey/valkey.pid",
        )
        assertFalse(ValkeyRuntimeService.isOwnedValkeyCommandLine(otherPkg, dataDir, pidFile))
        assertFalse(ValkeyRuntimeService.isOwnedValkeyCommandLine(listOf("/system/bin/sh"), dataDir, pidFile))
    }
}
