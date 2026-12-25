package com.abdallahaler.admglass.settings

import java.io.*
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.*
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.*
import org.json.JSONObject

/**
 * V2 keeps the C17 metadata codec, but streams large files in bounded records.
 * A fresh archive key and per-record nonce bind file identity and position.
 * The final authenticated index prevents accepting a truncated set of files.
 */
internal object StreamingBackup {
    private const val BLOCK = 512 * 1024
    private const val LIMIT = 16 * 1024 * 1024
    private const val HEADER = 0x41444d32
    private val allowed = Regex("partials/task_[0-9]+_(file|state)")

    private class Records(salt: ByteArray, pass: String?) {
        private val key = pass?.let {
            val spec = PBEKeySpec(it.toCharArray(), salt, 120000, 256)
            SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        }
        private var sequence = 0L
        fun transform(mode: Int, name: String, input: ByteArray, size: Int): ByteArray {
            if (key == null) return input.copyOf(size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val nonce = ByteBuffer.allocate(12).putInt(HEADER).putLong(sequence++).array()
            cipher.init(mode, key, GCMParameterSpec(128, nonce))
            cipher.updateAAD(name.toByteArray())
            return cipher.doFinal(input, 0, size)
        }
    }

    private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }

    fun write(snapshot: BackupSnapshot, files: Map<String, File>, output: OutputStream,
              options: FullBackupOptions): FullBackupSummary {
        val meta = ByteArrayOutputStream()
        val summary = FullBackupArchive.writeArchive(snapshot, meta, options.copy(passphrase = null, includePartialFiles = false))
        require(meta.size() <= LIMIT)
        val counted = object : OutputStream() {
            var count = 0L
            override fun write(b: Int) { output.write(b); count++ }
            override fun write(b: ByteArray, off: Int, len: Int) { output.write(b, off, len); count += len }
            override fun flush() = output.flush()
        }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val pass = options.passphrase?.takeIf { it.isNotEmpty() }
        val records = Records(salt, pass)
        val index = JSONObject()
        val head = DataOutputStream(counted)
        head.writeInt(HEADER)
        head.writeBoolean(pass != null)
        head.write(salt)
        ZipOutputStream(BufferedOutputStream(head)).use { zip ->
            zip.setLevel(0)
            val data = DataOutputStream(zip)
            val buffer = ByteArray(BLOCK)
            fun entry(name: String, source: InputStream, expected: Long) {
                zip.putNextEntry(ZipEntry(name))
                val hash = MessageDigest.getInstance("SHA-256")
                var copied = 0L
                while (true) {
                    val n = source.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    hash.update(buffer, 0, n)
                    val record = records.transform(Cipher.ENCRYPT_MODE, name, buffer, n)
                    data.writeInt(record.size)
                    data.write(record)
                    copied += n
                }
                check(copied == expected) { "File changed during backup" }
                data.writeInt(0)
                zip.closeEntry()
                index.put(name, hash.hex())
            }
            entry("metadata", meta.toByteArray().inputStream(), meta.size().toLong())
            for ((name, file) in files) {
                require(allowed.matches(name) && !options.redactSensitiveTokens)
                val modified = file.lastModified()
                file.inputStream().use { entry(name, it, file.length()) }
                check(modified == file.lastModified()) { "Pause tasks before backup" }
            }
            val footer = index.toString().toByteArray()
            require(footer.size <= LIMIT)
            entry("index", footer.inputStream(), footer.size.toLong())
        }
        return summary.copy(formatVersion = 2, encrypted = pass != null, partialFileCount = files.size,
            totalArchiveBytes = counted.count)
    }

    fun read(input: InputStream, pass: String?, staging: File): Pair<DecodedBackup, Map<String, File>> {
        val stream = input.buffered()
        stream.mark(8)
        val head = DataInputStream(stream)
        if (head.readInt() != HEADER) {
            stream.reset()
            return FullBackupArchive.readAndVerifyArchive(stream, pass) to emptyMap()
        }
        val encrypted = head.readBoolean()
        require(!encrypted || !pass.isNullOrBlank()) { "Backup requires a passphrase" }
        val records = Records(ByteArray(16).also { head.readFully(it) }, if (encrypted) pass else null)
        val hashes = mutableMapOf<String, String>()
        val files = mutableMapOf<String, File>()
        var decoded: DecodedBackup? = null
        var complete = false
        ZipInputStream(stream).use { zip ->
            val data = DataInputStream(zip)
            val buffer = ByteArray(BLOCK + 16)
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                require(!complete && name !in hashes && hashes.size < 100000)
                val output = when (name) {
                    "metadata", "index" -> ByteArrayOutputStream()
                    else -> {
                        require(allowed.matches(name) && decoded != null)
                        val f = File.createTempFile("part-", ".tmp", staging)
                        files[name] = f
                        f.outputStream().buffered()
                    }
                }
                val hash = MessageDigest.getInstance("SHA-256")
                output.use {
                    while (true) {
                        val n = data.readInt()
                        if (n == 0) break
                        require(n in 1..buffer.size)
                        data.readFully(buffer, 0, n)
                        val bytes = records.transform(Cipher.DECRYPT_MODE, name, buffer, n)
                        if (output is ByteArrayOutputStream) require(output.size() + bytes.size <= LIMIT)
                        else check(staging.usableSpace > bytes.size + 8L * 1024 * 1024) { "Insufficient space" }
                        it.write(bytes)
                        hash.update(bytes)
                    }
                    require(zip.read() == -1)
                }
                when (name) {
                    "metadata" -> {
                        val meta = (output as ByteArrayOutputStream).toByteArray()
                        decoded = FullBackupArchive.readAndVerifyArchive(meta.inputStream())
                        require(decoded!!.snapshot.partialPayloads.isEmpty())
                    }
                    "index" -> {
                        val expected = JSONObject((output as ByteArrayOutputStream).toString("UTF-8"))
                        check(expected.length() == hashes.size && hashes.all { expected.getString(it.key) == it.value }) {
                            "SHA-256 mismatch"
                        }
                        complete = true
                    }
                }
                hashes[name] = hash.hex()
            }
        }
        check(complete && decoded != null) { "Incomplete archive" }
        val result = requireNotNull(decoded)
        return result.copy(summary = result.summary.copy(formatVersion = 2, encrypted = encrypted,
            partialFileCount = files.size)) to files
    }
}
