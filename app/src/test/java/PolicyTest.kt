package com.abdallahaler.admglass.downloads
import org.junit.Assert.*
import org.junit.Test

class PolicyTest {
    @Test fun noGlobal(){ assertArrayEquals(longArrayOf(0,102400),allocate(0,listOf(0,100))) }
    @Test fun redistribute(){assertArrayEquals(longArrayOf(460800,102400,460800),allocate(1000,listOf(0,100,600)))}
    @Test fun bounded(){
        for(total in 1..300){
            val rates=allocate(total,listOf(50,0,10,500,0,0))
            assertEquals(total*1024L,rates.sum())
            assertTrue(rates.all{it>0} && rates[2]<=10240)
        }
    }
    @Test fun media(){assertEquals(12,ceiling(12,100));assertEquals(10,ceiling(0,10));assertEquals(0,ceiling(0,0))}
}

class LaneTest {
    private class Lane:com.abdallahaler.admglass.engine.DownloadEngine {
        var rate:Long?=null
        var paused=0L
        override fun setSpeedLimit(bytesPerSecond:Long?){rate=bytesPerSecond}
        override fun pause(run:Long){paused=run}
        override fun isRunning(run:Long)=false
        override fun probe(url:String,tune:com.abdallahaler.admglass.engine.Tune)=error("Unused")
        override fun refreshLink(stateFile:String,url:String)=Unit
        override fun setListener(listener:(com.abdallahaler.admglass.engine.EngineEvent)->Unit)=Unit
        override fun start(run:Long,url:String,dir:String,tune:com.abdallahaler.admglass.engine.Tune)=Unit
        override fun resume(run:Long,stateFile:String,tune:com.abdallahaler.admglass.engine.Tune)=Unit
    }
    @Test fun isolation(){
        val main=Lane()
        val pool=TransferLanes(main){Lane()}
        assertSame(main,pool.acquire(1,0))
        val a=pool.acquire(2,50) as Lane
        val b=pool.acquire(3,100) as Lane
        assertNotSame(a,b)
        assertNull(main.rate)
        pool.limit(500)
        assertEquals(350*1024L,main.rate)
        pool.pause(2)
        assertEquals(2L,a.paused)
        assertEquals(0L,b.paused)
        pool.release(2)
        assertEquals(400*1024L,main.rate)
        assertSame(a,pool.acquire(4,10))
        assertEquals(10240L,a.rate)
    }
}
