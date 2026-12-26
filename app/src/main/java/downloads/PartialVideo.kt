package com.abdallahaler.admglass.downloads

import android.content.*
import com.abdallahaler.admglass.engine.OkHttpDirectEngine
import android.database.MatrixCursor
import android.media.MediaExtractor
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.system.Os
import com.abdallahaler.admglass.db.Task
import java.io.File
import java.util.UUID

internal fun previewMime(b:ByteArray):String? = when {
    b.size<377 -> null
    String(b,4,4,Charsets.US_ASCII) in listOf("ftyp","styp","moov") -> "video/mp4"
    b[0]==0x47.toByte() && b[188]==b[0] && b[376]==b[0] -> "video/mp2t"
    b.take(4)==listOf<Byte>(26,69,-33,-93) -> "video/x-matroska"
    else -> null
}

internal fun scopedVideo(root:File,file:File):Boolean =
    file.canonicalFile==file.absoluteFile && file.toPath().startsWith(root.canonicalFile.toPath()) &&
        file.isFile && file.length()>=4096 && !file.name.endsWith(".state")

/** Only the chosen local inode is shared. No URL, cookies, directory grants or copies. */
class PartialVideo : ContentProvider() {
    private data class Ticket(val file:File,val inode:Long,val mime:String,val name:String,val expiry:Long,
        val source:OkHttpDirectEngine.PreviewRanges?,val total:Long,val external:Boolean,val direct:Boolean)
    companion object {
        private val tickets=linkedMapOf<Uri,Ticket>()
        fun ranges(uri:Uri):OkHttpDirectEngine.PreviewRanges? =
            synchronized(tickets){tickets[uri]}?.takeIf{it.expiry>SystemClock.elapsedRealtime()}?.source
        fun prepare(ctx:Context,t:Task,internal:Boolean=false):Intent? {
            val base=File(ctx.filesDir,"downloads/${t.id}")
            if(base.canonicalFile!=base.absoluteFile) return null
            val candidates=if(t.formatSelector==null) listOfNotNull(t.file?.let(::File))
                else base.listFiles().orEmpty().filter { it.name.endsWith(".part") && !it.name.contains("-Frag") }
            for(f in candidates) {
                if(!scopedVideo(base,f)) continue
                val inode=Os.stat(f.path).st_ino
                val source=if(t.formatSelector==null) OkHttpDirectEngine.previewRanges(f.path)
                    ?: OkHttpDirectEngine.pausedPreview(f) else null
                val total=source?.coverage()?.total ?: f.length()
                val guarded=source!=null && total>0 && total>=f.length()
                // A preallocated file must never escape unguarded to an external reader.
                if(!internal && t.formatSelector==null && !guarded) continue
                if(guarded && source.available(0)<377) continue
                val head=ByteArray(377)
                java.io.DataInputStream(f.inputStream()).use { it.readFully(head) }
                val mime=previewMime(head)?:continue
                if(!guarded && !internal) {
                    val ex=MediaExtractor()
                    val playable=try {
                        ex.setDataSource(f.path)
                        (0 until ex.trackCount).any { i ->
                            if(ex.getTrackFormat(i).getString("mime")?.startsWith("video/")!=true) false
                            else { ex.selectTrack(i); ex.sampleTrackIndex==i && ex.sampleTime>=0 && ex.readSampleData(java.nio.ByteBuffer.allocate(4194304),0)>0 }
                        }
                    } catch(_:Exception){ false } finally { ex.release() }
                    if(!playable) continue
                }
                if(Os.stat(f.path).st_ino!=inode) continue
                val ext=when(mime){"video/mp4"->"mp4";"video/mp2t"->"ts";else->"mkv"}
                val uri=Uri.parse("content://${ctx.packageName}.partial/${UUID.randomUUID()}/preview.$ext")
                synchronized(tickets) {
                    while(tickets.size>=16) tickets.remove(tickets.keys.first())
                    tickets[uri]=Ticket(f,inode,mime,t.name.substringBeforeLast('.').substringAfterLast('/')+".$ext",SystemClock.elapsedRealtime()+1800000,source,total,!internal,t.formatSelector==null)
                }
                return Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            return null
        }
    }
    private fun find(uri:Uri)=synchronized(tickets){tickets[uri]?.takeIf{it.expiry>SystemClock.elapsedRealtime()}}
    override fun onCreate()=true
    override fun getType(uri:Uri)=find(uri)?.mime
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        val t=find(uri)?.takeIf{mode=="r"}?:throw java.io.FileNotFoundException()
        val source=t.source
        if(t.direct && (t.external || Binder.getCallingUid()!=android.os.Process.myUid())){
            if(source==null || t.total<=0 || t.total<t.file.length()) throw java.io.FileNotFoundException()
            val snapshot=!source.active && !source.finished
            return PreviewDescriptor.open(requireNotNull(context),t.file,t.inode,t.total,
                {source.finished || (source.active && OkHttpDirectEngine.previewRanges(t.file.path)===source) ||
                    (snapshot && OkHttpDirectEngine.previewRanges(t.file.path)==null && File(t.file.path+OkHttpDirectEngine.STATE_SUFFIX).isFile)},
                {offset->source.available(offset).let { if(it==0L && !source.active) -1L else it }})
        }
        val fd=ParcelFileDescriptor.open(t.file,ParcelFileDescriptor.MODE_READ_ONLY)
        if(runCatching{Os.fstat(fd.fileDescriptor).st_ino}.getOrNull()!=t.inode){fd.close();throw java.io.FileNotFoundException()}
        return fd
    }
    override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor? {
        val t=find(uri)?:return null
        val values=mapOf(OpenableColumns.DISPLAY_NAME to t.name, OpenableColumns.SIZE to (if(t.external && t.source!=null)t.total else t.file.length()))
        val cols=p?.filter{it in values}?:values.keys.toList()
        return MatrixCursor(cols.toTypedArray()).apply{addRow(cols.map{values[it]})}
    }
    override fun insert(u:Uri,v:ContentValues?):Uri?=null
    override fun delete(u:Uri,s:String?,a:Array<out String>?)=0
    override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?)=0
}
