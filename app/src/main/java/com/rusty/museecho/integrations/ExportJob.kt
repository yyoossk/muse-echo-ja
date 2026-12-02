package com.rusty.museecho.integrations

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.rusty.museecho.gadget.AppExecutors

/**
 * The scheduled settings export on the OS job scheduler (round-4
 * lightweighting). The export used to ride the gadget service's
 * housekeeping loop: it only ever ran while the service happened to
 * be alive and awake, and the loop's wakeups were the app's own. As
 * a periodic JobScheduler job it batches with the system's other
 * wakeups and runs even when the service process was reclaimed —
 * [AutoExport.runIfDue] still decides whether an export is actually
 * due (the user's chosen frequency), so the job's period only needs
 * to be comfortably shorter than the shortest frequency.
 *
 * What deliberately did NOT move here: timers, alarms, the
 * keep-alive restart and the update checks. A timer the user feels
 * must fire exactly, and the rest are bound to the running service's
 * own state; the export is the one periodic job whose timing nobody
 * can feel.
 */
object ExportJob {
    const val JOB_ID = 4201

    /** Job period: well under the shortest export frequency (daily). */
    const val PERIOD_MS = 6 * 3600_000L

    /** Ask the system to run [ExportJobService] periodically; true when the job is on the books. */
    fun schedule(context: Context): Boolean {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            ?: return false
        if (scheduler.getPendingJob(JOB_ID) != null) return true
        val info = JobInfo.Builder(JOB_ID, ComponentName(context, ExportJobService::class.java))
            .setPeriodic(PERIOD_MS)
            .setPersisted(true)
            .build()
        return runCatching { scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
    }

    /** Whether the export job is currently scheduled (the housekeeping fallback checks this). */
    fun isScheduled(context: Context): Boolean {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            ?: return false
        return runCatching { scheduler.getPendingJob(JOB_ID) != null }.getOrDefault(false)
    }
}

/** Runs one due check of the scheduled export, on the shared background pool. */
class ExportJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        AppExecutors.scheduler.execute {
            runCatching { AutoExport.runIfDue(applicationContext) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
