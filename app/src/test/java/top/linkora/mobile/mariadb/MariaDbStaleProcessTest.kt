package top.linkora.mobile.mariadb

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MariaDbStaleProcessTest {
    private val dataDir = File("/data/user/0/top.linkora.mobile.pccontrolqa/files/mariadb/data")
    private val pidFile = File("/data/user/0/top.linkora.mobile.pccontrolqa/files/mariadb/mariadb.pid")

    @Test
    fun matchesExactOwnedMariaDbProcess() {
        val args = listOf(
            "/data/app/~~abc/top.linkora.runtime.mariadb/lib/arm64/libmariadbd.so",
            "--no-defaults",
            "--datadir=${dataDir.absolutePath}",
            "--pid-file=${pidFile.absolutePath}",
            "--port=3307",
        )
        assertTrue(MariaDbRuntimeService.isOwnedMariaDbCommandLine(args, dataDir, pidFile))
    }

    @Test
    fun rejectsOtherPackageMariaDbProcess() {
        val prodArgs = listOf(
            "/data/app/~~abc/top.linkora.runtime.mariadb/lib/arm64/libmariadbd.so",
            "--datadir=/data/user/0/top.linkora.mobile/files/mariadb/data",
            "--pid-file=/data/user/0/top.linkora.mobile/files/mariadb/mariadb.pid",
        )
        assertFalse(MariaDbRuntimeService.isOwnedMariaDbCommandLine(prodArgs, dataDir, pidFile))
    }

    @Test
    fun rejectsUnrelatedProcessReusingPid() {
        val unrelated = listOf("/system/bin/app_process64", "top.linkora.mobile.pccontrolqa")
        assertFalse(MariaDbRuntimeService.isOwnedMariaDbCommandLine(unrelated, dataDir, pidFile))
        assertFalse(MariaDbRuntimeService.isOwnedMariaDbCommandLine(emptyList(), dataDir, pidFile))
    }
}
