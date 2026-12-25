package com.abdallahaler.admglass.downloads

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Publishes a verified private file to shared storage and hashes it in the same pass.
 * The private copy is deleted only after the public copy is complete and its size matches.
 */
class Publisher(private val context: Context) {
    data class Result(val uri: Uri, val sha256: String?)

    fun mime(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

    data class StorageSpaceReport(
        val tempFreeBytes: Long,
        val destinationFreeBytes: Long?,
        val safRevoked: Boolean,
    )

    fun availableBytesForStorage(): Long = runCatching {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        android.os.StatFs(dir.absolutePath).availableBytes
    }.getOrDefault(-1L)

    fun inspectStorage(tree: String?): StorageSpaceReport {
        val tempFree = runCatching { android.os.StatFs(context.filesDir.absolutePath).availableBytes }.getOrDefault(-1L)
        val destFree = runCatching {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            android.os.StatFs(dir.absolutePath).availableBytes
        }.getOrNull()
        val safRevoked = if (!tree.isNullOrBlank()) {
            runCatching {
                val treeUri = Uri.parse(tree)
                val persisted = context.contentResolver.persistedUriPermissions.any {
                    it.uri == treeUri && it.isWritePermission
                }
                if (!persisted) return@runCatching true
                val docId = DocumentsContract.getTreeDocumentId(treeUri)
                val rootDoc = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                context.contentResolver.query(rootDoc, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { c ->
                    !c.moveToFirst()
                } ?: true
            }.getOrDefault(true)
        } else false
        return StorageSpaceReport(tempFreeBytes = tempFree, destinationFreeBytes = destFree, safRevoked = safRevoked)
    }

    @Throws(IOException::class)
    fun publish(source: File, name: String, tree: String?, hash: Boolean, relativeSubPath: String? = null, index: File? = null): Result {
        val resolver = context.contentResolver
        val type = mime(name)
        val cleanSub = com.abdallahaler.admglass.engine.batch.SecureLinkPolicy.sanitizeRelativeSubPath(relativeSubPath)
        val target: Uri
        var pending = false
        if (tree != null) {
            val treeUri = Uri.parse(tree)
            var parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            if (cleanSub != null) {
                for (segment in cleanSub.split('/')) {
                    parent = findOrCreateSafSubdir(resolver, treeUri, parent, segment)
                }
            }
            target = DocumentsContract.createDocument(resolver, parent, type, name)
                ?: throw IOException("SAF folder refused the file")
        } else if (Build.VERSION.SDK_INT >= 29) {
            val relPath = buildString {
                append(Environment.DIRECTORY_DOWNLOADS).append("/ADM Glass")
                if (cleanSub != null) append('/').append(cleanSub)
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, type)
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("MediaStore refused the file")
            pending = true
        } else {
            // API 26-28 without storage permission: app-specific external folder.
            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("No external storage")
            val dir = if (cleanSub != null) File(baseDir, cleanSub).apply { mkdirs() } else baseDir
            val out = uniqueFile(dir, name)
            val digest = copyAndHash(source, out.outputStream(), hash,index)
            if (out.length() != source.length()) throw IOException("Size mismatch after copy")
            source.delete()
            return Result(Uri.fromFile(out), digest)
        }
        try {
            val stream = resolver.openOutputStream(target, "w") ?: throw IOException("Cannot open output")
            val digest = copyAndHash(source, stream, hash,index)
            if (pending) resolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            source.delete()
            return Result(target, digest)
        } catch (e: Exception) {
            runCatching { if (tree != null) DocumentsContract.deleteDocument(resolver, target) else resolver.delete(target, null, null) }
            throw if (e is IOException) e else IOException(e)
        }
    }

    private fun findOrCreateSafSubdir(
        resolver: android.content.ContentResolver,
        treeUri: Uri,
        parentDocUri: Uri,
        folderName: String,
    ): Uri {
        val parentDocId = DocumentsContract.getDocumentId(parentDocUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        runCatching {
            resolver.query(childrenUri, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val docId = c.getString(0)
                    val disp = c.getString(1)
                    val mime = c.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR && disp.equals(folderName, ignoreCase = true)) {
                        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    }
                }
            }
        }
        return DocumentsContract.createDocument(resolver, parentDocUri, DocumentsContract.Document.MIME_TYPE_DIR, folderName)
            ?: parentDocUri
    }

    private fun copyAndHash(source: File, output: java.io.OutputStream, hash: Boolean,index:File?): String? {
        val chunks=if(hash && index!=null && source.length() in 1..(256L shl 30)) ChunkIndex() else null
        val md = if (hash) MessageDigest.getInstance("SHA-256") else null
        var copied = 0L
        source.inputStream().use { input ->
            output.use { out ->
                val buffer = ByteArray(1 shl 20)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    md?.update(buffer, 0, n)
                    chunks?.add(buffer,n)
                    out.write(buffer, 0, n)
                    copied += n
                }
                out.flush()
            }
        }
        if (copied != source.length()) throw IOException("Copied $copied of ${source.length()} bytes")
        if(index!=null && chunks!=null) runCatching { chunks.save(index) }.onFailure { index.delete() }
        return md?.digest()?.joinToString("") { "%02x".format(it) }
    }

    data class PublishedFileInfo(
        val exists: Boolean,
        val sizeBytes: Long?,
        val displayName: String?,
        val mimeType: String?,
        val providerLabel: String,
        val permissionError: String? = null,
    )

    /** Inspects an already-published MediaStore/SAF/file URI without mutating it or hashing large files. */
    fun inspectPublishedFile(uriString: String?): PublishedFileInfo {
        if (uriString.isNullOrBlank()) {
            return PublishedFileInfo(false, null, null, null, "Not published")
        }
        val uri = runCatching { Uri.parse(uriString) }.getOrNull()
            ?: return PublishedFileInfo(false, null, null, null, "Invalid URI")
        if (uri.scheme == "file") {
            val f = File(uri.path ?: return PublishedFileInfo(false, null, null, null, "App Storage"))
            return PublishedFileInfo(
                exists = f.exists(),
                sizeBytes = if (f.exists()) f.length() else null,
                displayName = f.name,
                mimeType = mime(f.name),
                providerLabel = "App External Downloads",
            )
        }
        val providerLabel = when {
            uri.authority?.contains("media") == true -> "MediaStore (Downloads/ADM Glass)"
            DocumentsContract.isDocumentUri(context, uri) -> "SAF Document Provider (${uri.authority ?: "Storage"})"
            else -> uri.authority ?: "ContentResolver"
        }
        return try {
            val resolver = context.contentResolver
            var size: Long? = null
            var name: String? = null
            val mimeType = resolver.getType(uri)
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
            val exists = size != null || name != null || runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
            }.getOrDefault(false)
            PublishedFileInfo(exists, size, name, mimeType, providerLabel)
        } catch (se: SecurityException) {
            PublishedFileInfo(false, null, null, null, providerLabel, "Storage permission lost or revoked")
        } catch (e: Exception) {
            PublishedFileInfo(false, null, null, null, providerLabel, e.message ?: "Unable to query URI")
        }
    }

    /** On-demand streaming SHA-256 verification of a published URI (never called automatically on UI open). */
    fun computeUriSha256(uriString: String): kotlin.Result<String> = runCatching {
        val uri = Uri.parse(uriString)
        val input = if (uri.scheme == "file") {
            File(requireNotNull(uri.path)).inputStream()
        } else {
            context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open published URI for verification")
        }
        val md = MessageDigest.getInstance("SHA-256")
        input.use { stream ->
            val buf = ByteArray(1 shl 18)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Explicitly deletes a published MediaStore/SAF/file URI ONLY when requested by user confirmation. */
    fun deletePublishedUri(uriString: String?): kotlin.Result<Boolean> = runCatching {
        if (uriString.isNullOrBlank()) return@runCatching false
        val uri = Uri.parse(uriString)
        when {
            uri.scheme == "file" -> File(uri.path ?: return@runCatching false).delete()
            DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.deleteDocument(context.contentResolver, uri)
            else -> context.contentResolver.delete(uri, null, null) > 0
        }
    }

    /** Non-destructive copy of a published file into a user-picked SAF tree folder (never overwrites or deletes source). */
    fun copyPublishedUriToTree(sourceUriString: String, targetTreeUri: Uri, targetName: String): kotlin.Result<Uri> = runCatching {
        val resolver = context.contentResolver
        val sourceUri = Uri.parse(sourceUriString)
        val parent = DocumentsContract.buildDocumentUriUsingTree(targetTreeUri, DocumentsContract.getTreeDocumentId(targetTreeUri))
        val target = DocumentsContract.createDocument(resolver, parent, mime(targetName), targetName)
            ?: throw IOException("Target folder refused creating '$targetName'")
        try {
            val input = if (sourceUri.scheme == "file") File(requireNotNull(sourceUri.path)).inputStream()
            else resolver.openInputStream(sourceUri) ?: throw IOException("Cannot read source file")
            val output = resolver.openOutputStream(target, "w") ?: throw IOException("Cannot write target file")
            input.use { inp ->
                output.use { out ->
                    val buf = ByteArray(1 shl 18)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }
            target
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw e
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        var i = 1
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        while (f.exists()) f = File(dir, "$base ($i)$ext").also { i++ }
        return f
    }
}

