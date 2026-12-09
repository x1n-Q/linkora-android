package top.linkora.mobile.sqlite

import android.content.Context
import java.io.File
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks

object SqliteBinary {
    val VERSION: String = RuntimePacks.Sqlite.runtimeVersion

    fun inspect(context: Context): RuntimePackInspection =
        RuntimePacks.inspectSqlite(context)

    fun requireExecutable(context: Context): File {
        val inspection = inspect(context)
        val executable = inspection.installation?.executable
        if (inspection.state != RuntimePackState.Ready || executable == null) {
            throw SqlitePackUnavailableException(inspection)
        }
        return executable
    }
}
