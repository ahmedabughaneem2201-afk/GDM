package com.abdallahaler.admglass.downloads

import android.app.job.JobParameters
import android.app.job.JobService
import com.abdallahaler.admglass.AdmApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Background wake-up JobService for:
 * - Scheduled overnight / charging-only queue windows (JOB_ID = 8242)
 * - Safe Android 12-15 post-boot / post-update queue resume (JOB_ID = 8243)
 */
class QueueWakeService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        activeJob = scope.launch {
            try {
                val app = applicationContext as? AdmApp
                if (app != null) {
                    app.coordinator.pump()
                }
                // Re-arm schedule window job so subsequent nights/charge cycles wake automatically
                val policy = QueueScheduleStore.load(applicationContext)
                if (policy.enabled) {
                    QueueScheduleStore.syncSystemJob(applicationContext, policy)
                }
                jobFinished(params, false)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                jobFinished(params, true)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        return true
    }
}
