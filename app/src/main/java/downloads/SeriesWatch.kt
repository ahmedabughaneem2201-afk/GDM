package com.abdallahaler.admglass.downloads

import android.app.*
import android.app.job.*
import android.content.*
import android.os.Build
import com.abdallahaler.admglass.AdmApp
import com.abdallahaler.admglass.MainActivity
import com.abdallahaler.admglass.engine.batch.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal const val EXTRA_OPEN_SERIES_GROUP_KEY = "adm_open_series_group_key"
internal fun Context.sources() = getSharedPreferences("series-sources",Context.MODE_PRIVATE)
internal fun Context.watch() = getSharedPreferences("series-watch",Context.MODE_PRIVATE)
internal fun Context.scheduleSeries(key:String, season:Int?) : Boolean {
    val scheduler=getSystemService(JobScheduler::class.java)
    val edit=watch().edit().remove("seen:$key").remove("season:$key")
    if(season!=null){
        val job=JobInfo.Builder(8241, ComponentName(this,SeriesWatch::class.java))
            .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setPeriodic(12*3600000L).build()
        if(scheduler.schedule(job)!=JobScheduler.RESULT_SUCCESS) return false
        edit.putInt("season:$key",season)
    }
    edit.apply()
    if(watch().all.keys.none{it.startsWith("season:")}) scheduler.cancel(8241)
    return true
}

class SeriesWatch: JobService(){
    private var work:Job?=null
    override fun onStopJob(params:JobParameters):Boolean { work?.cancel();return true }
    override fun onStartJob(params:JobParameters):Boolean {
        work=CoroutineScope(Dispatchers.Main).launch {
            try {
                withContext(Dispatchers.IO){ scan() }
                jobFinished(params,false)
            } catch(e:CancellationException){ throw e }
              catch(_:Exception){jobFinished(params,true)}
        }
        return true
    }
    private suspend fun scan(){
        val manager=getSystemService(NotificationManager::class.java)
        if(!manager.areNotificationsEnabled()) return
        val ar=java.util.Locale.getDefault().language=="ar"
        val channel="episodes"
        if(Build.VERSION.SDK_INT>=26){
            manager.createNotificationChannel(NotificationChannel(channel,if(ar)"الحلقات" else "Episodes",3))
            if(manager.getNotificationChannel(channel).importance==0) return
        }
        val tasks=(application as AdmApp).coordinator.tasksFlow.first()
        val groups=QueueSeriesGrouper.group(tasks.map { t ->
            com.abdallahaler.admglass.engine.batch.QueueTaskRecord(
                id = t.id,
                name = t.name,
                originalName = t.originalName,
                displayName = t.displayName,
                url = t.url,
                stateName = t.state.name,
                bytes = t.bytes,
                total = t.total,
                groupKey = t.groupKey,
                groupTitle = t.groupTitle,
                seasonNumber = t.seasonNumber,
                episodeNumber = t.episodeNumber,
                formatLabel = t.formatLabel,
                tracksVerified = t.tracksVerified == 1,
                tracksJson = t.tracksJson,
                problem = t.problem,
                uri = t.uri,
            )

        }).seriesGroups
        for(group in groups){
            currentCoroutineContext().ensureActive()
            val key=group.groupKey
            val season=watch().getInt("season:$key",-1)
            if(season<0) continue
            val url=sources().getString(key,null)?:continue
            if(!url.startsWith("https://") || com.abdallahaler.admglass.browser.journalKey(url,false)==null) continue
            try {
                val rows=SeriesSource.fresh(group,SeriesSource.inspect(url,season,null))
                currentCoroutineContext().ensureActive()
                if(season!=watch().getInt("season:$key",-1)||url!=sources().getString(key,null)) continue
                val codes=rows.map{it.code}.toSet()
                val seen=watch().getStringSet("seen:$key",emptySet()).orEmpty()
                val new=codes-seen
                if(new.isEmpty()) continue
                val intent = Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(EXTRA_OPEN_SERIES_GROUP_KEY, key)
                }
                val open = PendingIntent.getActivity(
                    this,
                    key.hashCode(),
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val msg=if(ar)"حلقات غير مضافة · افتح تحديث المسلسل" else "Missing episodes · open series update"
                val builder = Notification.Builder(this, channel)
                manager.notify(key,8241,builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(group.title).setContentText("$msg · "+new.take(3).joinToString())
                    .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(open).build())
                watch().edit().putStringSet("seen:$key",seen+codes).apply()
            } catch(e:CancellationException){ throw e } catch(_:Exception){ continue }
        }
    }
}
