package com.abdallahaler.admglass.downloads

import java.io.*
import java.security.MessageDigest
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

private const val BLOCK=1024*1024
private fun sha()=MessageDigest.getInstance("SHA-256")

/** Sidecar records are private. The trusted root is the original Room digest. */
internal class ChunkIndex {
    private val records=ByteArrayOutputStream()
    private val partial=sha()
    private var count=0
    fun add(bytes:ByteArray,n:Int){
        var pos=0
        while(pos<n){
            val len=minOf(n-pos,BLOCK-count)
            partial.update(bytes,pos,len)
            count+=len
            pos+=len
            if(count==BLOCK){
                records.write(partial.digest())
                count=0
            }
        }
    }
    fun save(file:File){
        if(count>0) records.write(partial.digest())
        file.outputStream().use{records.writeTo(it)}
    }
}

internal object ChunkRepair {
    private val client=OkHttpClient.Builder().followSslRedirects(false)
        .callTimeout(60,TimeUnit.SECONDS).build()

    private fun range(url:String,start:Long,total:Long,buf:ByteArray,len:Int){
        val end=start+len-1
        val request=Request.Builder().url(url).header("Range","bytes=$start-$end")
            .header("Accept-Encoding","identity").build()
        client.newCall(request).execute().use { response ->
            require(response.code==206 && response.header("Content-Range")=="bytes $start-$end/$total")
            require(response.header("Content-Encoding").orEmpty().lowercase() in setOf("","identity"))
            val body=requireNotNull(response.body)
            require(body.contentLength() in listOf(-1L,len.toLong()))
            val stream=DataInputStream(body.byteStream())
            stream.readFully(buf,0,len)
            require(stream.read()==-1)
        }
    }

    fun rebuild(index:File,local:InputStream,output:File,url:String,total:Long,root:String,
                checkActive:()->Unit={}):Int {
        require(total>0 && index.length()==((total-1)/BLOCK+1)*32)
        val block=ByteArray(BLOCK)
        val expected=ByteArray(32)
        val chunk=sha()
        val digest=sha()
        var pos=0L
        var changed=0
        DataInputStream(index.inputStream().buffered()).use { records ->
            output.outputStream().use { out ->
                while(pos<total){
                    checkActive()
                    records.readFully(expected)
                    val len=minOf(BLOCK.toLong(),total-pos).toInt()
                    var n=0
                    while(n<len){
                        val read=local.read(block,n,len-n)
                        if(read<0) break
                        require(read>0)
                        n+=read
                    }
                    chunk.update(block,0,n)
                    if(!chunk.digest().contentEquals(expected) || n!=len){
                        range(url,pos,total,block,len)
                        chunk.update(block,0,len)
                        require(chunk.digest().contentEquals(expected))
                        changed++
                    }
                    digest.update(block,0,len)
                    out.write(block,0,len)
                    pos+=len
                }
                if(local.read()!=-1) changed++
            }
        }
        require(digest.digest().joinToString(""){"%02x".format(it)}==root)
        return changed
    }
}
