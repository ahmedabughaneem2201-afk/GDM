package com.abdallahaler.admglass.downloads

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.abdallahaler.admglass.AdmApp
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded dataSync foreground service keeping active downloads alive in the background.
 * Supports per-task Pause/Cancel/Retry notification actions, async thumbnail prefetching,
 * and one-shot Completed/Failed notifications.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var lastNotifyAt = 0L
    private val seenActiveIds = ConcurrentHashMap.newKeySet<Long>()
    private val fetchingThumbs = ConcurrentHashMap.newKeySet<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val coord = AdmApp.from(this).coordinator
        Notifications.createChannels(this)
        if (!enterForeground(emptyList(), emptyMap())) {
            coord.pauseAll()
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        val taskId = intent?.getLongExtra(EXTRA_TASK_ID, -1L) ?: -1L
        when (intent?.action) {
            ACTION_PAUSE_ALL -> coord.pauseAll()
            ACTION_RESUME_ALL -> coord.resumeAll()
            ACTION_PAUSE_TASK -> if (taskId > 0L) coord.pause(taskId)
            ACTION_CANCEL_TASK -> if (taskId > 0L) coord.cancel(taskId)
            ACTION_RETRY_TASK -> if (taskId > 0L) coord.startOrResume(taskId)
            else -> {}
        }
        if (watcher == null) {
            watcher = scope.launch {
                combine(coord.tasksFlow, coord.metrics) { tasks, metrics -> tasks to metrics }
                    .collect { (tasks, metrics) -> update(coord, tasks, metrics) }
            }
        }
        return START_NOT_STICKY
    }

    private fun enterForeground(tasks: List<Task>, metrics: Map<Long, LiveMetrics>): Boolean = try {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, Notifications.PROGRESS_ID, Notifications.progress(this, tasks, metrics), type)
        true
    } catch (e: Exception) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) false
        else throw e
    }

    private fun update(coord: DownloadCoordinator, tasks: List<Task>, metrics: Map<Long, LiveMetrics>) {
        // Post one-shot completed/failed notifications for tasks we observed active
        val nm = NotificationManagerCompat.from(this)
        for (t in tasks) {
            if (t.state == State.DOWNLOADING || t.state == State.VERIFYING || t.state == State.MERGING) {
                seenActiveIds.add(t.id)
                val thumb = t.thumbnail
                if (!thumb.isNullOrBlank() && !Notifications.isThumbnailCached(thumb) && fetchingThumbs.add(thumb)) {
                    scope.launch(Dispatchers.IO) {
                        Notifications.prefetchThumbnail(thumb)
                        fetchingThumbs.remove(thumb)
                    }
                }
            } else if (seenActiveIds.remove(t.id)) {
                runCatching {
                    when (t.state) {
                        State.COMPLETED -> nm.notify((50000 + (t.id % 10000)).toInt(), Notifications.completed(this, t))
                        State.FAILED -> nm.notify((60000 + (t.id % 10000)).toInt(), Notifications.failed(this, t))
                        else -> {}
                    }
                }
            }
        }

        if (!coord.hasActiveWork(tasks)) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            running = false
            stopSelf()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotifyAt < 500) return
        lastNotifyAt = now
        runCatching {
            nm.notify(
                Notifications.PROGRESS_ID,
                Notifications.progress(this, tasks, metrics),
            )
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        AdmApp.from(this).coordinator.pauseAll()
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SHOW = "com.abdallahaler.admglass.SHOW"
        const val ACTION_PAUSE_ALL = "com.abdallahaler.admglass.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.abdallahaler.admglass.RESUME_ALL"
        const val ACTION_PAUSE_TASK = "com.abdallahaler.admglass.PAUSE_TASK"
        const val ACTION_CANCEL_TASK = "com.abdallahaler.admglass.CANCEL_TASK"
        const val ACTION_RETRY_TASK = "com.abdallahaler.admglass.RETRY_TASK"
        const val EXTRA_TASK_ID = "task_id"

        @Volatile private var running = false

        fun ensure(context: Context): Boolean {
            if (running) return true
            return try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, DownloadService::class.java).setAction(ACTION_SHOW),
                )
                true
            } catch (_: IllegalStateException) {
                false
            }
        }
    }
}
