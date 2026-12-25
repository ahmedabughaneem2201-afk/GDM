package com.abdallahaler.admglass.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.abdallahaler.admglass.MainActivity
import com.abdallahaler.admglass.R
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Pure-JVM notification text formatter with strict Unicode LRI/PDI isolation (`\u2066...\u2069`)
 * so Arabic RTL NEVER flips byte ratios like `66.8 MB / 840 MB` into `840 MB / 66.8 MB`!
 */
internal object NotificationFormatter {
    private const val LRI = "\u2066"
    private const val PDI = "\u2069"

    private fun ltr(text: String): String = "$LRI$text$PDI"

    fun formatSingleSubText(percent: Int?, speedBps: Double, ar: Boolean): String = buildList {
        if (percent != null && percent in 0..100) add(ltr("$percent%"))
        if (speedBps > 0.0) add(Formatters.speed(speedBps))
        if (isEmpty() && ar) add("جاري التحضير")
    }.joinToString(" · ")

    fun formatSingleContentLine(
        done: Long,
        total: Long?,
        speedBps: Double,
        etaSec: Long?,
        ar: Boolean,
    ): String = buildList {
        if (done > 0L || (total != null && total > 0L)) {
            val ratio = if (total != null && total > 0L) {
                Formatters.sizeFraction(done, total)
            } else {
                Formatters.bytes(done)
            }
            add(ratio)
        }
        if (speedBps > 0.0) add(Formatters.speed(speedBps))
        if (etaSec != null && etaSec >= 0L) add(Formatters.eta(etaSec))
        if (isEmpty()) add(if (ar) "جاري التنزيل..." else "Downloading...")
    }.joinToString(" · ")

    fun formatSingleExpandedText(
        taskName: String,
        done: Long,
        total: Long?,
        percent: Int?,
        speedBps: Double,
        etaSec: Long?,
        formatLabel: String?,
        platform: String?,
        ar: Boolean,
    ): String = buildString {
        append(formatSingleContentLine(done, total, speedBps, etaSec, ar))
        val pctPart = percent?.takeIf { it in 0..100 }?.let { ltr("$it%") }
        val meta = listOfNotNull(
            pctPart,
            platform?.takeIf { it.isNotBlank() },
            formatLabel?.takeIf { it.isNotBlank() },
        ).joinToString(" • ")
        if (meta.isNotBlank()) {
            append('\n')
            append(meta)
        }
    }
}

object Notifications {
    const val CHANNEL_PROGRESS = "adm_progress"
    const val CHANNEL_COMPLETED = "adm_completed"
    const val CHANNEL_ALERTS = "adm_alerts"
    const val PROGRESS_ID = 1001
    private const val ACCENT_COLOR = 0xFF6C63FF.toInt()

    private val thumbCache = LruCache<String, Bitmap>(16)
    @Volatile private var cachedFallbackEmblem: Bitmap? = null
    private val thumbClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    fun isThumbnailCached(url: String?): Boolean =
        !url.isNullOrBlank() && thumbCache.get(url) != null

    /** Fetches and caches a rounded 128×128 thumbnail for notification large icon on IO thread. */
    fun prefetchThumbnail(url: String?): Boolean {
        if (url.isNullOrBlank() || (!url.startsWith("http://") && !url.startsWith("https://"))) return false
        if (thumbCache.get(url) != null) return true
        return runCatching {
            val req = Request.Builder().url(url).build()
            thumbClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val bytes = resp.body?.bytes() ?: return false
                if (bytes.size > 2_000_000) return false
                val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
                val rounded = toRoundedSquare(raw, 128, 22f)
                if (raw !== rounded) raw.recycle()
                thumbCache.put(url, rounded)
                true
            }
        }.getOrDefault(false)
    }

    private fun fallbackEmblem(context: Context): Bitmap? {
        cachedFallbackEmblem?.let { if (!it.isRecycled) return it }
        return runCatching {
            val d = ContextCompat.getDrawable(context, R.mipmap.ic_launcher_round) ?: return null
            val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            d.setBounds(0, 0, 128, 128)
            d.draw(c)
            cachedFallbackEmblem = bmp
            bmp
        }.getOrNull()
    }

    private fun toRoundedSquare(src: Bitmap, size: Int, radius: Float): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF(0f, 0f, size.toFloat(), size.toFloat())
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val side = minOf(src.width, src.height)
        val sx = (src.width - side) / 2
        val sy = (src.height - side) / 2
        canvas.drawBitmap(src, Rect(sx, sy, sx + side, sy + side), rect, paint)
        return out
    }

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val ar = Locale.getDefault().language == "ar"
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_PROGRESS,
                    context.getString(R.string.notif_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { setShowBadge(false) },
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_COMPLETED,
                    if (ar) "التنزيلات المكتملة" else "Completed Downloads",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ALERTS,
                    if (ar) "أخطاء التنزيل" else "Download Alerts",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }

    fun isPrivateMode(context: Context): Boolean =
        context.getSharedPreferences("privacy_prefs", Context.MODE_PRIVATE).getBoolean("private_notifications", false)

    fun setPrivateMode(context: Context, enabled: Boolean) {
        context.getSharedPreferences("privacy_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("private_notifications", enabled).apply()
    }

    fun progress(context: Context, tasks: List<Task>, metrics: Map<Long, LiveMetrics>): Notification {
        val ar = Locale.getDefault().language == "ar"
        val privateMode = isPrivateMode(context)
        val active = tasks.filter { it.state == State.DOWNLOADING || it.state == State.VERIFYING || it.state == State.MERGING }
        val openIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseAllIntent = PendingIntent.getService(
            context, 1,
            Intent(context, DownloadService::class.java).setAction(DownloadService.ACTION_PAUSE_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notif_download)
            .setColor(ACCENT_COLOR)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(if (privateMode) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setSilent(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)

        when (active.size) {
            0 -> {
                builder
                    .setContentTitle(context.getString(R.string.notif_preparing))
                    .setLargeIcon(fallbackEmblem(context))
                    .setProgress(0, 0, true)
                    .addAction(0, context.getString(R.string.pause_all), pauseAllIntent)
            }
            1 -> {
                val t = active.first()
                val m = metrics[t.id]
                val pct = m?.percent?.toInt()?.coerceIn(0, 100)
                    ?: t.total?.takeIf { it > 0L }?.let { ((t.bytes * 100L) / it).toInt().coerceIn(0, 100) }
                val speed = m?.bytesPerSecond ?: 0.0
                val displayTitle = if (privateMode) {
                    if (ar) "تنزيل خاص قيد التقدم" else "Private download in progress"
                } else t.name
                val large = if (privateMode) fallbackEmblem(context) else (t.thumbnail?.let { thumbCache.get(it) } ?: fallbackEmblem(context))
                val subText = NotificationFormatter.formatSingleSubText(pct, speed, ar)
                val contentLine = NotificationFormatter.formatSingleContentLine(
                    done = t.bytes,
                    total = t.total,
                    speedBps = speed,
                    etaSec = m?.etaSeconds,
                    ar = ar,
                )
                val expanded = if (privateMode) contentLine else NotificationFormatter.formatSingleExpandedText(
                    taskName = t.name,
                    done = t.bytes,
                    total = t.total,
                    percent = pct,
                    speedBps = speed,
                    etaSec = m?.etaSeconds,
                    formatLabel = t.formatLabel,
                    platform = t.platform,
                    ar = ar,
                )
                val pauseTaskIntent = PendingIntent.getService(
                    context, (10000 + (t.id % 5000)).toInt(),
                    Intent(context, DownloadService::class.java)
                        .setAction(DownloadService.ACTION_PAUSE_TASK)
                        .putExtra(DownloadService.EXTRA_TASK_ID, t.id),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val cancelTaskIntent = PendingIntent.getService(
                    context, (20000 + (t.id % 5000)).toInt(),
                    Intent(context, DownloadService::class.java)
                        .setAction(DownloadService.ACTION_CANCEL_TASK)
                        .putExtra(DownloadService.EXTRA_TASK_ID, t.id),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder
                    .setContentTitle(displayTitle)
                    .setContentText(contentLine)
                    .setSubText(subText.ifBlank { null })
                    .setLargeIcon(large)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(expanded).setSummaryText(subText.ifBlank { null }))
                    .addAction(0, if (ar) "إيقاف مؤقت" else "Pause", pauseTaskIntent)
                    .addAction(0, if (ar) "إلغاء" else "Cancel", cancelTaskIntent)
                if (pct != null) builder.setProgress(100, pct, false) else builder.setProgress(0, 0, true)
            }
            else -> {
                val totalSpeed = active.sumOf { metrics[it.id]?.bytesPerSecond ?: 0.0 }
                val done = active.sumOf { it.bytes }
                val total = if (active.all { it.total != null && it.total!! > 0L }) active.sumOf { it.total!! } else null
                val pct = total?.takeIf { it > 0L }?.let { ((done * 100L) / it).toInt().coerceIn(0, 100) }
                val subText = if (ar) "${active.size} نشط · ${Formatters.speed(totalSpeed)}"
                    else "${active.size} active · ${Formatters.speed(totalSpeed)}"
                val inbox = NotificationCompat.InboxStyle()
                    .setBigContentTitle(context.getString(R.string.notif_multi, active.size))
                active.take(4).forEachIndexed { idx, t ->
                    val m = metrics[t.id]
                    val tp = m?.percent?.toInt()?.coerceIn(0, 100)
                        ?: t.total?.takeIf { it > 0L }?.let { ((t.bytes * 100L) / it).toInt().coerceIn(0, 100) }
                    val sp = m?.bytesPerSecond?.takeIf { it > 0.0 }?.let { " · ${Formatters.speed(it)}" }.orEmpty()
                    val pctTxt = tp?.let { " \u2066$it%\u2069" }.orEmpty()
                    val lineName = if (privateMode) (if (ar) "ملف #${idx + 1}" else "Item #${idx + 1}") else t.name.take(36)
                    inbox.addLine("$lineName$pctTxt$sp")
                }
                if (active.size > 4) {
                    inbox.setSummaryText(if (ar) "+${active.size - 4} ملفات أخرى" else "+${active.size - 4} more")
                }
                builder
                    .setContentTitle(context.getString(R.string.notif_multi, active.size))
                    .setContentText(Formatters.speed(totalSpeed))
                    .setSubText(subText)
                    .setLargeIcon(fallbackEmblem(context))
                    .setStyle(inbox)
                    .addAction(0, context.getString(R.string.pause_all), pauseAllIntent)
                    .addAction(0, if (ar) "فتح" else "Open", openIntent)
                if (pct != null) builder.setProgress(100, pct, false) else builder.setProgress(0, 0, true)
            }
        }
        return builder.build()
    }

    fun completed(context: Context, task: Task): Notification {
        val ar = Locale.getDefault().language == "ar"
        val privateMode = isPrivateMode(context)
        val openApp = PendingIntent.getActivity(
            context, (30000 + (task.id % 5000)).toInt(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val sizeStr = task.total?.takeIf { it > 0L } ?: task.bytes.takeIf { it > 0L }
        val text = if (sizeStr != null) {
            (if (ar) "اكتمل التنزيل · " else "Download complete · ") + Formatters.bytes(sizeStr)
        } else {
            if (ar) "اكتمل التنزيل بنجاح" else "Download complete"
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_COMPLETED)
            .setSmallIcon(R.drawable.ic_notif_download)
            .setColor(0xFF10B981.toInt())
            .setVisibility(if (privateMode) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
            .setContentTitle(if (privateMode) (if (ar) "اكتمل تنزيل خاص" else "Private download completed") else task.name)
            .setContentText(text)
            .setLargeIcon(if (privateMode) fallbackEmblem(context) else (task.thumbnail?.let { thumbCache.get(it) } ?: fallbackEmblem(context)))
            .setAutoCancel(true)
            .setContentIntent(openApp)
        val uri = task.uri?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (!privateMode && uri != null && uri.scheme == "content") {
            val share = Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = task.mimeType ?: "*/*"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                null,
            )
            val sharePi = PendingIntent.getActivity(
                context, (35000 + (task.id % 5000)).toInt(),
                share,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, if (ar) "مشاركة" else "Share", sharePi)
        }
        return builder.build()
    }

    fun failed(context: Context, task: Task): Notification {
        val ar = Locale.getDefault().language == "ar"
        val privateMode = isPrivateMode(context)
        val openApp = PendingIntent.getActivity(
            context, (40000 + (task.id % 5000)).toInt(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val retryPi = PendingIntent.getService(
            context, (45000 + (task.id % 5000)).toInt(),
            Intent(context, DownloadService::class.java)
                .setAction(DownloadService.ACTION_RETRY_TASK)
                .putExtra(DownloadService.EXTRA_TASK_ID, task.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val msg = if (privateMode) {
            if (ar) "افتح التطبيق للتفاصيل" else "Open app for details"
        } else {
            task.problem?.let { ErrorTranslator.translate(it, ar).userMessage }
                ?: if (ar) "فشل التنزيل" else "Download failed"
        }
        return NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notif_download)
            .setColor(0xFFEF4444.toInt())
            .setVisibility(if (privateMode) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
            .setContentTitle(if (privateMode) (if (ar) "تعذّر تنزيل خاص" else "Private download failed") else task.name)
            .setContentText(msg)
            .setLargeIcon(fallbackEmblem(context))
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .addAction(0, if (ar) "إعادة المحاولة" else "Retry", retryPi)
            .build()
    }
}
