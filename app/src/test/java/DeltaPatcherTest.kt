package com.abdallahaler.admglass.update

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

class DeltaPatcherTest {
    private fun createPatch(
        base: ByteArray,
        target: ByteArray,
        pkg: String = "com.abdallahaler.admglass",
        targetVerCode: Long = 9L,
        tamperTargetSha: Boolean = false,
    ): File {
        val dir = Files.createTempDirectory("adm8test").toFile()
        val baseFile = File(dir, "base.apk").apply { writeBytes(base) }
        val targetFile = File(dir, "target.apk").apply { writeBytes(target) }
        val baseSha = DeltaPatcher.sha256File(baseFile)
        val targetSha = if (tamperTargetSha) "0".repeat(64) else DeltaPatcher.sha256File(targetFile)

        // Build COPY of first half + INSERT of second half
        val half = base.size / 2
        val rawOps = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { dos ->
                dos.writeByte(1) // OP_COPY
                dos.writeLong(0L)
                dos.writeInt(half)
                dos.writeByte(2) // OP_INSERT
                dos.writeInt(target.size - half)
                dos.write(target, half, target.size - half)
                dos.writeByte(0) // OP_EOF
            }
        }.toByteArray()
        val gzPayload = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(rawOps) }
        }.toByteArray()

        val manifestJson = """
            {"schemaVersion":1,"packageName":"$pkg","channel":"alpha","buildId":"ADM-008-C09",
            "baseVersionCode":8,"baseVersionName":"0.7.0-alpha","baseApkSha256":"$baseSha","baseApkSize":${base.size},
            "targetVersionCode":$targetVerCode,"targetVersionName":"0.8.0-alpha","targetApkSha256":"$targetSha","targetApkSize":${target.size},
            "abi":"arm64-v8a","minSdk":26,"signingCertSha256":"195f453e465d87aebfd2978f622a88638041c4bcd1d0d0cd44758c30a2679ff0",
            "algorithm":"adm8-copy-insert-zlib-v1"}
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val patchFile = File(dir, "update.adm8")
        DataOutputStream(patchFile.outputStream()).use { dos ->
            dos.write("ADM8".toByteArray(Charsets.US_ASCII))
            dos.writeShort(1)
            dos.writeInt(manifestJson.size)
            dos.write(manifestJson)
            dos.write(gzPayload)
        }
        return patchFile
    }

    @Test
    fun reconstructsTargetByteIdentical() {
        val base = ByteArray(16_384) { (it % 251).toByte() }
        val target = base.copyOf().apply {
            for (i in 8192 until size) this[i] = ((i * 7) % 251).toByte()
        }
        val patch = createPatch(base, target)
        val baseFile = File(patch.parentFile, "base.apk")
        val outApk = File(patch.parentFile, "rebuilt.apk")

        val res = DeltaPatcher.applyPatch(baseFile, patch, outApk, "com.abdallahaler.admglass", 8L)
        assertTrue("Expected success but got ${res.exceptionOrNull()}", res.isSuccess)
        assertArrayEquals(target, outApk.readBytes())
    }

    @Test
    fun rejectsWrongBaseDowngradeWrongPackageAndTamperedSha() {
        val base = ByteArray(8_192) { (it % 199).toByte() }
        val target = base.copyOf().apply { this[4096] = 99 }
        val patch = createPatch(base, target)
        val wrongBase = File(patch.parentFile, "wrong.apk").apply { writeBytes(ByteArray(8_192) { 42 }) }
        val baseFile = File(patch.parentFile, "base.apk")
        val out = File(patch.parentFile, "out.apk")

        assertTrue(DeltaPatcher.applyPatch(wrongBase, patch, out, "com.abdallahaler.admglass", 8L).isFailure)
        assertTrue(DeltaPatcher.applyPatch(baseFile, patch, out, "com.abdallahaler.admglass", 9L).isFailure)
        assertTrue(DeltaPatcher.applyPatch(baseFile, patch, out, "com.other.app", 8L).isFailure)

        val tampered = createPatch(base, target, tamperTargetSha = true)
        assertTrue(DeltaPatcher.applyPatch(File(tampered.parentFile, "base.apk"), tampered, out, "com.abdallahaler.admglass", 8L).isFailure)
    }
}
