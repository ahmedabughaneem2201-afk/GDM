package com.abdallahaler.admglass.downloads

import java.io.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Supply only a 1% prefix, followed by real bytes arriving at requested offsets. */
fun videoTest(dir:File) {
    val original=File(dir,"original.mp4").readBytes()
    val total=original.size.toLong()
    val first=original.size/100
    val sparse=File(dir,"partial.mp4")
    val restored=File(dir,"restored.mp4")
    val request=LinkedBlockingQueue<Long>()
    val filled=AtomicBoolean()
    RandomAccessFile(sparse,"rw").use { f ->
        f.setLength(total)
        f.write(original,0,first)
        val r=VerifiedRead(f.channel,total,{true},{position->
            when {
                filled.get()->total-position
                position<first->first-position
                else->{request.offer(position);0L}
            }
        },2000)
        val out=ByteArray(original.size)
        check(r.read(0,first,out)==first)
        File(dir,"prefix.mp4").writeBytes(out.copyOf(first))
        val worker=thread {
            check(request.poll(3,TimeUnit.SECONDS)==first.toLong())
            Thread.sleep(120)
            f.seek(first.toLong())
            f.write(original,first,original.size-first)
            filled.set(true)
        }
        check(r.read(0,out.size,out)==out.size)
        worker.join()
        check(out.contentEquals(original))
        restored.writeBytes(out)
    }
    println("PASS 1% read, exact offset requested, delayed write, byte-identical video")
}
