package com.abdallahaler.admglass.downloads

import com.abdallahaler.admglass.engine.*

internal fun ceiling(global:Int, local:Int) = listOf(global,local).filter{it>0}.minOrNull()?:0

/** Equal initial shares, then redistribute unused capacity from capped lanes. */
internal fun allocate(global:Int, limits:List<Int>):LongArray {
    val rates=LongArray(limits.size)
    var left=global*1024L
    limits.indices.sortedBy { if(limits[it]==0) Int.MAX_VALUE else limits[it] }.forEachIndexed { n,i ->
        val limit=limits[i]*1024L
        val share=left/(limits.size-n)
        rates[i]=when {
            global==0 -> limit
            limit>0 -> minOf(limit,share)
            else -> share
        }
        left-=rates[i]
    }
    return rates
}

/** The native rate bucket belongs to a Downloads instance. Keep ordinary runs on the
 * original shared instance. Reuse dedicated instances only after a terminal event. */
internal class TransferLanes(private val main:DownloadEngine,private val factory:()->DownloadEngine){
    private val idle=ArrayDeque<DownloadEngine>()
    private val active=linkedMapOf<Long,Pair<DownloadEngine,Int>>()
    private var global=0
    @Synchronized fun limit(value:Int){global=value; balance()}
    @Synchronized fun acquire(run:Long,cap:Int):DownloadEngine {
        val lane=if(cap==0) main else idle.removeFirstOrNull()?:factory()
        active[run]=lane to cap
        balance()
        return lane
    }
    @Synchronized fun pause(run:Long){(active[run]?.first?:main).pause(run)}
    @Synchronized fun release(run:Long){
        val lane=active.remove(run)?.first?:return
        if(lane!==main && idle.size<6) idle.addLast(lane)
        balance()
    }
    private fun balance(){
        val rates=allocate(global,active.values.map{it.second})
        var shared=0L
        active.values.forEachIndexed { i,(lane,_) ->
            if(lane===main) shared+=rates[i] else lane.setSpeedLimit(rates[i].takeIf{it>0})
        }
        main.setSpeedLimit(shared.takeIf{it>0})
    }
}
