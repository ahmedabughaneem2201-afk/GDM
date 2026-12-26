package com.abdallahaler.admglass.update

import android.app.*
import android.app.job.*
import android.content.*
import com.abdallahaler.admglass.MainActivity
import com.abdallahaler.admglass.settings.appearancePrefsFlow
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class ReleaseWatch : JobService() {
    companion object {
        const val FEED = "14_1ayVKEmtk41D6MytA6Un1sKLSUmofj"
        const val OPEN = "adm.open.updates"
        private const val JOB = 8242
        fun enabled(ctx: Context) = ctx.getSystemService(JobScheduler::class.java)?.getPendingJob(JOB) != null
        fun schedule(ctx: Context, enable: Boolean): Boolean = runCatching {
            val scheduler = requireNotNull(ctx.getSystemService(JobScheduler::class.java))
            if (!enable) {
                scheduler.cancel(JOB)
                true
            } else scheduler.schedule(JobInfo.Builder(JOB, ComponentName(ctx, ReleaseWatch::class.java))
                .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(12 * 3600000L).build()) == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)
    }

    private var job: Job? = null
    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return false
    }

    override fun onStartJob(params: JobParameters): Boolean {
        job = CoroutineScope(Dispatchers.Main).launch {
            try {
                val manager = getSystemService(NotificationManager::class.java) ?: return@launch
                if (!manager.areNotificationsEnabled()) return@launch
                val result = AppUpdater.check(this@ReleaseWatch, FEED) as? UpdateCheckResult.Available ?: return@launch
                val manifest = result.manifest
                if (!manifest.channel.equals(appearancePrefsFlow().first().updateChannel, true)) return@launch
                val prefs = getSharedPreferences("release-watch", MODE_PRIVATE)
                if (prefs.getLong(manifest.channel, 0L) >= manifest.versionCode) return@launch
                val ar = java.util.Locale.getDefault().language == "ar"
                val channel = "adm-releases"
                manager.createNotificationChannel(NotificationChannel(channel,
                    if (ar) "تحديثات التطبيق" else "App updates", NotificationManager.IMPORTANCE_DEFAULT))
                if (manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return@launch
                val intent = Intent(this@ReleaseWatch, MainActivity::class.java).setAction(OPEN)
                val tap = PendingIntent.getActivity(this@ReleaseWatch, JOB, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                ensureActive()
                manager.notify(JOB, Notification.Builder(this@ReleaseWatch, channel)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("ADM Glass " + manifest.versionName)
                    .setContentText(if (ar) "تحديث متاح · اضغط لمراجعة الإصدار" else "Update available · Tap to review")
                    .setAutoCancel(true).setContentIntent(tap).build())
                prefs.edit().putLong(manifest.channel, manifest.versionCode).apply()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A later scheduled run can retry without logging the request.
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }
}
