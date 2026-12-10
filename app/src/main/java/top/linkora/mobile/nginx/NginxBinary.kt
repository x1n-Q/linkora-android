package top.linkora.mobile.nginx

import android.content.Context
import java.io.File
import top.linkora.mobile.runtime.RuntimePacks

internal data class NginxInstallation(
    val executable: File,
    val version: String,
)

internal object NginxBinary {
    const val VERSION = "1.30.8"

    fun resolve(context: Context): NginxInstallation {
        val inspection = RuntimePacks.inspectNginx(context)
        val executable = inspection.installation?.executable
        check(executable != null && executable.isFile) { inspection.message }
        return NginxInstallation(
            executable = executable,
            version = inspection.spec.runtimeVersion,
        )
    }
}
