package top.linkora.runtime.postgresql

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle

class PostgresqlRuntimeActivationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = Intent(this, PostgresqlRuntimeService::class.java)
            .setAction(PostgresqlRuntimeService.ACTION_START)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
