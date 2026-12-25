package com.abdallahaler.admglass.downloads

import org.junit.Test
import org.junit.Assert.*
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest

class ChunkRepairTest {
    private fun checkRepair(mode:String,changes:Int,requests:List<String>){
        val block=1048576
        val data=ByteArray(2*block+7){(it%251).toByte()}
        val hash=MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(it)}
        val dir=Files.createTempDirectory("adm-index").toFile()
        val index=dir.resolve("idx")
        val output=dir.resolve("out")
        val chunks=ChunkIndex()
        data.inputStream().use {
            val buf=ByteArray(35411)
            while(true){val n=it.read(buf);if(n<0)break;chunks.add(buf,n)}
        }
        chunks.save(index)
        val ranges=java.util.concurrent.CopyOnWriteArrayList<String>()
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/file"){ x ->
            val range=x.requestHeaders.getFirst("Range")
            ranges.add(range)
            val (a,b)=range.removePrefix("bytes=").split("-").map{it.toInt()}
            val body=data.copyOfRange(a,b+1)
            if(mode=="changed") body[0]=33
            x.responseHeaders.set("Content-Range","bytes $a-$b/"+(if(mode=="wrong")1 else data.size))
            x.sendResponseHeaders(if(mode=="ignored")200 else 206,body.size.toLong())
            x.responseBody.use{it.write(body)}
        }
        server.start()
        try{
            val local=when(mode){
                "intact","root"->data
                "short"->data.copyOf(block*2)
                else ->data.copyOf().also{it[block+11]=77}
            }
            val result=runCatching {ChunkRepair.rebuild(index,local.inputStream(),output,
                "http://127.0.0.1:${server.address.port}/file",data.size.toLong(),if(mode=="root") "bad" else hash)}
            if(changes<0) assertTrue(result.exceptionOrNull() is IllegalArgumentException)
            else {
                assertEquals(changes,result.getOrThrow())
                assertArrayEquals(data,output.readBytes())
            }
            assertEquals(requests,ranges)
        }finally{server.stop(0);dir.deleteRecursively()}
    }
    private val one=listOf("bytes=1048576-2097151")
    @Test fun intact()=checkRepair("intact",0,emptyList())
    @Test fun single()=checkRepair("single",1,one)
    @Test fun short()=checkRepair("short",1,listOf("bytes=2097152-2097158"))
    @Test fun wrongRange()=checkRepair("wrong",-1,one)
    @Test fun wrongData()=checkRepair("changed",-1,one)
    @Test fun ignored()=checkRepair("ignored",-1,one)
    @Test fun wrongRoot()=checkRepair("root",-1,emptyList())
}
