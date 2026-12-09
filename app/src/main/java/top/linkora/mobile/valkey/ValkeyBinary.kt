package top.linkora.mobile.valkey

import android.content.Context
import java.io.File
import top.linkora.mobile.runtime.RuntimePacks

internal data class ValkeyInstallation(
    val executable: File,
    val version: String,
)

internal object ValkeyBinary {
    const val VERSION = "9.2.1"

    fun resolve(context: Context): ValkeyInstallation {
        val inspection = RuntimePacks.inspectValkey(context)
        val executable = inspection.installation?.executable
        check(executable != null && executable.isFile) { inspection.message }
        return ValkeyInstallation(
            executable = executable,
            version = inspection.spec.runtimeVersion,
        )
    }
}
