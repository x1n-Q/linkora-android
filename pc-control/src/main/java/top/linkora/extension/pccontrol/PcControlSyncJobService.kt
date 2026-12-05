package top.linkora.extension.pccontrol

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

class PcControlSyncJobService : JobService() {
    private var client: PcControlClient? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val store = PcControlSessionStore(this)
        if (!store.isActivated()) return false

        val nextClient = PcControlClient(this)
        client = nextClient
        nextClient.addStateListener { state ->
            when (state) {
                is PcControlConnectionState.Connected -> state.session?.let(store::save)
                is PcControlConnectionState.ApprovalRequired,
                is PcControlConnectionState.Unauthorized,
                -> {
                    // The phone no longer approves this extension: end the
                    // session, drop the listener and stop the periodic job so
                    // neither a sync nor a reboot can re-arm it.
                    store.clearSession()
                    store.setActivated(false)
                    PcControlSyncJobService.cancel(this)
                    runCatching { PcControlLanService.stop(this) }
                }
                else -> Unit
            }
            if (state !is PcControlConnectionState.Disconnected) {
                nextClient.close()
                if (client === nextClient) client = null
                jobFinished(params, false)
            }
        }
        nextClient.connect()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        client?.close()
        client = null
        return PcControlSessionStore(this).isActivated()
    }

    companion object {
        private const val PERIODIC_JOB_ID = 7201
        private const val IMMEDIATE_JOB_ID = 7202
        private const val PERIOD_MS = 15L * 60L * 1000L

        fun schedule(context: Context, runNow: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val component = ComponentName(context, PcControlSyncJobService::class.java)
            scheduler.schedule(
                JobInfo.Builder(PERIODIC_JOB_ID, component)
                    .setPersisted(true)
                    .setPeriodic(PERIOD_MS)
                    .build(),
            )
            if (runNow) {
                scheduler.schedule(
                    JobInfo.Builder(IMMEDIATE_JOB_ID, component)
                        .setMinimumLatency(0L)
                        .setOverrideDeadline(1_000L)
                        .build(),
                )
            }
        }

        fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java).run {
                cancel(PERIODIC_JOB_ID)
                cancel(IMMEDIATE_JOB_ID)
            }
        }
    }
}
