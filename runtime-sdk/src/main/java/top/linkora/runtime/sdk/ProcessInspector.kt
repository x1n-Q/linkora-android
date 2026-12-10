package top.linkora.runtime.sdk

import android.os.Process as AndroidProcess
import java.io.File

/**
 * Inspects Linux /proc entries owned by this runtime APK's own UID and safely
 * reclaims stale orphaned child processes left behind after app updates.
 */
object ProcessInspector {

    fun extractPid(process: Process): Int? {
        runCatching {
            val method = process.javaClass.getMethod("pid")
            val value = method.invoke(process) as? Number
            if (value != null && value.toInt() > 0) return value.toInt()
        }
        runCatching {
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            val value = field.get(process) as? Number
            if (value != null && value.toInt() > 0) return value.toInt()
        }
        return null
    }

    fun readRssKb(pid: Int): Long? {
        if (pid <= 0) return null
        val file = File("/proc/$pid/status")
        if (!file.isFile) return null
        return runCatching {
            parseVmRssKb(file.readText())
        }.getOrNull()
    }

    fun parseVmRssKb(procStatusText: String): Long? {
        procStatusText.lineSequence().forEach { line ->
            if (line.startsWith("VmRSS:")) {
                val parts = line.substringAfter("VmRSS:").trim().split(Regex("\\s+"))
                return parts.firstOrNull()?.toLongOrNull()
            }
        }
        return null
    }

    fun readCmdline(pid: Int): String? {
        if (pid <= 0) return null
        val file = File("/proc/$pid/cmdline")
        if (!file.isFile) return null
        return runCatching {
            file.readBytes()
                .toString(Charsets.UTF_8)
                .replace('\u0000', ' ')
                .trim()
        }.getOrNull()
    }

    fun isAlive(pid: Int): Boolean = pid > 0 && File("/proc/$pid").isDirectory

    /**
     * Safely terminates a stale child process recorded in [pidFile] only if:
     * 1) It is alive and not our own PID, and
     * 2) Its /proc/<pid>/cmdline contains [expectedMarker] (e.g. our binary name or workDir).
     */
    fun reclaimStaleProcess(pidFile: File, expectedMarker: String, graceMs: Long = 1_500L): Boolean {
        if (!pidFile.isFile) return false
        val pid = runCatching { pidFile.readText().trim().toInt() }.getOrNull()
        if (pid == null || pid <= 0 || pid == AndroidProcess.myPid()) {
            pidFile.delete()
            return false
        }
        if (!isAlive(pid)) {
            pidFile.delete()
            return false
        }
        val cmdline = readCmdline(pid).orEmpty()
        if (expectedMarker.isBlank() || !cmdline.contains(expectedMarker)) {
            pidFile.delete()
            return false
        }
        runCatching { android.system.Os.kill(pid, android.system.OsConstants.SIGTERM) }
        val deadline = System.currentTimeMillis() + graceMs.coerceIn(200L, 5_000L)
        while (System.currentTimeMillis() < deadline && isAlive(pid)) {
            Thread.sleep(50L)
        }
        if (isAlive(pid)) {
            runCatching { android.system.Os.kill(pid, android.system.OsConstants.SIGKILL) }
            Thread.sleep(100L)
        }
        pidFile.delete()
        return true
    }
}
