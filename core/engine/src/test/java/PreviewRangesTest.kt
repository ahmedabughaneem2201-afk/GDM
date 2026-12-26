package com.abdallahaler.admglass.engine

import org.junit.Assert.*
import org.junit.Test

class PreviewRangesTest {
    @Test fun seekSplitsAtBlockBoundaryAndPreservesWrittenBytes() {
        val parts = mutableListOf(OkHttpDirectEngine.Seg(0, 8_000_000, 100_000))
        val reader = OkHttpDirectEngine.PreviewRanges(parts)
        assertEquals(0L, reader.available(6_000_000))
        assertTrue(reader.coverage().waiting)
        val tail = reader.splitForSeek(parts)!!
        assertEquals(5_963_776L, tail.start)
        assertEquals(parts.first().endExclusive, tail.start)
        assertEquals(8_000_000L, tail.endExclusive)
        assertNull(reader.splitForSeek(parts))
        tail.done = 65536
        assertFalse(reader.coverage().waiting)
        assertEquals(listOf(0L..99999L, tail.start until tail.start+65536), reader.coverage().written)
        assertEquals(0L, reader.available(300000))
        assertNull(reader.splitForSeek(parts))
    }

    @Test fun resumeUsesOnlyWrittenPrefixOfMatchingFile() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val file = java.io.File(dir,"video.mp4").apply { writeBytes(ByteArray(8192)) }
            val state = java.io.File(dir,"state")
            val cp = OkHttpDirectEngine.Checkpoint("https://example.org/a", file.path, state.path,
                8192, "\"v1\"", null, true, mutableListOf(OkHttpDirectEngine.Seg(0,8192,200)))
            state.writeText(cp.toJson())
            val engine = OkHttpDirectEngine()
            assertEquals(200L, engine.resumeIdentity(state, file)?.prefix)
            assertNull(engine.resumeIdentity(state, java.io.File(dir,"other")))
            state.writeText(cp.copy(etag = null).toJson())
            assertNull(engine.resumeIdentity(state, file))
        } finally { dir.deleteRecursively() }
    }

    @Test fun checkpointLimitPreventsFurtherSplits() {
        val parts = MutableList(32) { OkHttpDirectEngine.Seg(it*1000000L,(it+1)*1000000L,0) }
        val reader = OkHttpDirectEngine.PreviewRanges(parts)
        reader.available(900000)
        assertNull(reader.splitForSeek(parts))
        assertEquals(32, parts.size)
    }

    @Test fun seekPromotesMissingRangeWithoutReadingHoles() {
        val parts = (0..3).map { OkHttpDirectEngine.Seg(it*100L, it*100L + 100, 0) }
        val reader = OkHttpDirectEngine.PreviewRanges(parts)
        val queue = parts.toMutableList()
        assertSame(parts[0], reader.claim(queue))
        parts[0].done = 60
        assertEquals(10L, reader.available(50))
        assertEquals(0L, reader.available(60))
        assertEquals(0L, reader.available(330))
        assertSame(parts[3], reader.claim(queue))
        assertSame(parts[1], reader.claim(queue))
        parts[3].done = 100
        assertEquals(70L, reader.available(330))
        assertEquals(-1L, reader.available(400))
    }
}
