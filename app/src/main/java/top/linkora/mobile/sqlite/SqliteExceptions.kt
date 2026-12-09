package top.linkora.mobile.sqlite

import top.linkora.mobile.runtime.RuntimePackInspection

sealed class SqliteException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

class SqlitePackUnavailableException(
    val inspection: RuntimePackInspection,
) : SqliteException(inspection.message)

class SqlitePathException(message: String) : SqliteException(message)

class SqlitePolicyException(message: String) : SqliteException(message)

class SqliteBusyException(message: String) : SqliteException(message)

class SqliteTimeoutException(message: String) : SqliteException(message)

open class SqliteQueryException(
    message: String,
    cause: Throwable? = null,
) : SqliteException(message, cause)

class SqliteImportRecoveryException(
    message: String,
    val importError: Throwable,
    val recoveryError: Throwable?,
    val backupName: String,
) : SqliteQueryException(message, importError) {
    val recoveredAndVerified: Boolean
        get() = recoveryError == null

    init {
        if (recoveryError != null && recoveryError !== importError) {
            addSuppressed(recoveryError)
        }
    }
}
