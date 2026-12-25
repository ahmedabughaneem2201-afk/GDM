package com.abdallahaler.admglass.downloads

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.util.Calendar
import java.util.TimeZone

/** Quick speed-cap presets in KiB/s (0 = unlimited). */
internal val SPEED_CAP_PRESETS_KIB = listOf(0, 2048, 512, 200)

/** User-configurable queue scheduling policy (zero Room schema change). */
data class QueueSchedulePolicy(
    val enabled: Boolean = false,
    val chargingOnly: Boolean = false,
    val startHour: Int = 23,
    val endHour: Int = 7,
)

/**
 * Pure-JVM scheduler policy evaluator (ADM-030-C31 / ADM-031-C32):
 * Supports both overnight windows (e.g. 23:00 → 07:00) and daytime windows (e.g. 09:00 → 17:00),
 * plus computing exact millisecond delay until the next window start for real JobScheduler wake-up.
 */
internal object QueueSchedulePolicyEvaluator {
    fun isWithinWindow(hourOfDay: Int, startHour: Int, endHour: Int): Boolean {
        val h = hourOfDay.coerceIn(0, 23)
        val s = startHour.coerceIn(0, 23)
        val e = endHour.coerceIn(0, 23)
        if (s == e) return true
        return if (s < e) h in s until e else (h >= s || h < e)
    }

    fun canDispatchNow(policy: QueueSchedulePolicy, hourOfDay: Int, isCharging: Boolean): Boolean {
        if (!policy.enabled) return true
        if (policy.chargingOnly && !isCharging) return false
        return isWithinWindow(hourOfDay, policy.startHour, policy.endHour)
    }

    /**
     * Returns milliseconds until the scheduler should wake up to run queued tasks:
     * - `0L` when disabled or already inside the active window (so charging-constraint jobs run immediately when plugged in).
     * - Positive ms delay to the next `startHour:00:00.000` when outside the window.
     */
    fun millisUntilNextWindowStart(
        policy: QueueSchedulePolicy,
        nowMillis: Long,
        zone: TimeZone = TimeZone.getDefault(),
    ): Long {
        if (!policy.enabled) return 0L
        val cal = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        if (isWithinWindow(hour, policy.startHour, policy.endHour)) return 0L
        val target = Calendar.getInstance(zone).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, policy.startHour.coerceIn(0, 23))
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMillis) add(Calendar.DAY_OF_YEAR, 1)
        }
        return (target.timeInMillis - nowMillis).coerceAtLeast(1_000L)
    }
}

/** SharedPreferences-backed queue schedule store + charging status check + real JobScheduler sync. */
object QueueScheduleStore {
    private const val PREFS = "queue_schedule"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_CHARGING = "charging_only"
    private const val KEY_START = "start_hour"
    private const val KEY_END = "end_hour"

    const val SCHEDULE_JOB_ID = 8242
    const val BOOT_RESUME_JOB_ID = 8243

    fun load(context: Context): QueueSchedulePolicy {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return QueueSchedulePolicy(
            enabled = p.getBoolean(KEY_ENABLED, false),
            chargingOnly = p.getBoolean(KEY_CHARGING, false),
            startHour = p.getInt(KEY_START, 23).coerceIn(0, 23),
            endHour = p.getInt(KEY_END, 7).coerceIn(0, 23),
        )
    }

    fun save(context: Context, policy: QueueSchedulePolicy) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, policy.enabled)
            .putBoolean(KEY_CHARGING, policy.chargingOnly)
            .putInt(KEY_START, policy.startHour.coerceIn(0, 23))
            .putInt(KEY_END, policy.endHour.coerceIn(0, 23))
            .apply()
        syncSystemJob(context, policy)
    }

    fun isCharging(context: Context): Boolean = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }.getOrDefault(false)

    fun canDispatchNow(context: Context): Boolean {
        val policy = load(context)
        if (!policy.enabled) return true
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return QueueSchedulePolicyEvaluator.canDispatchNow(policy, hour, isCharging(context))
    }

    /** Schedules or cancels the persisted JobScheduler wake-up job matching [policy]. */
    fun syncSystemJob(context: Context, policy: QueueSchedulePolicy = load(context)) {
        runCatching {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!policy.enabled) {
                scheduler.cancel(SCHEDULE_JOB_ID)
                return
            }
            val delayMs = QueueSchedulePolicyEvaluator.millisUntilNextWindowStart(policy, System.currentTimeMillis())
            val builder = JobInfo.Builder(SCHEDULE_JOB_ID, ComponentName(context, QueueWakeService::class.java))
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresCharging(policy.chargingOnly)
            if (delayMs > 0L) {
                builder.setMinimumLatency(delayMs)
            }
            scheduler.schedule(builder.build())
        }
    }

    /** Safe Android 12-15 immediate wake-up after device reboot or app update. */
    fun scheduleImmediateResumeJob(context: Context) {
        runCatching {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val job = JobInfo.Builder(BOOT_RESUME_JOB_ID, ComponentName(context, QueueWakeService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(15_000L)
                .build()
            scheduler.schedule(job)
        }
    }
}
