package com.abdallahaler.admglass.downloads
import java.io.*
import java.util.concurrent.atomic.*
import kotlin.concurrent.thread

fun main(args:Array<String>){
    if(args.size>1) return videoTest(File(args[0]))
    val f=File(args[0],"sparse.bin")
    RandomAccessFile(f,"rw").use { disk ->
        val total=5L*1024*1024*1024
        disk.setLength(total)
        val bytes=ByteArray(8192){(it%251).toByte()}
        disk.write(bytes,0,4096)
        disk.seek(total-4096)
        disk.write(bytes,4096,4096)
        val valid=AtomicBoolean(true)
        val mid=AtomicBoolean(false)
        val requested=java.util.concurrent.CountDownLatch(1)
        val reader=VerifiedRead(disk.channel,total,valid::get,{p->
            when {
                p<4096 -> 4096-p
                p>=total-4096 -> total-p
                p<8192 && mid.get()->8192-p
                else->{requested.countDown();0L}
            }
        },500)
        val dst=ByteArray(8192)
        check(reader.read(total,10,dst)==0)
        check(reader.read(total-4096,8192,dst)==4096)
        check(dst.take(4096)==bytes.drop(4096))
        check(reader.read(0,4096,dst)==4096)
        val writer=thread {
            check(requested.await(3,java.util.concurrent.TimeUnit.SECONDS))
            Thread.sleep(80)
            disk.seek(4096);disk.write(bytes,4096,4096)
            mid.set(true)
        }
        check(reader.read(0,8192,dst)==8192)
        writer.join();check(dst.contentEquals(bytes))
        check(runCatching{reader.read(8190,8,dst)}.exceptionOrNull() is java.net.SocketTimeoutException)
        check(runCatching{reader.read(-1,8,dst)}.exceptionOrNull() is IllegalArgumentException)
        valid.set(false)
        check(runCatching{reader.read(0,1,dst)}.exceptionOrNull() is IOException)
        check(runCatching{VerifiedRead(disk.channel,total,{true},{-1L}).read(0,1,dst)}.exceptionOrNull() is IOException)
        println("PASS EOF, >4 GiB, prefix, blocked boundary, resumed bytes, timeout, bounds, cancelled, missing map")
    }
}
