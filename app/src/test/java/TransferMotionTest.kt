package com.abdallahaler.admglass

import org.junit.Assert.*
import org.junit.Test

class TransferMotionTest {
    @Test fun launchReturnsToRest() {
        assertEquals(1f, launchScale(0f), 0f)
        assertEquals(1f, launchScale(1f), 0f)
        for (frame in 0..120) assertTrue(launchScale(frame / 120f) in .8f..1.2f)
    }

    @Test fun boundedWindow() {
        val data = (1..100).fold(emptyList<Double>()) { list, sample -> appendSample(list, sample.toDouble()) }
        assertEquals((77..100).map { it.toDouble() }, data)
    }

    @Test fun stopAndInvalidRatesClearHistory() {
        for (rate in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY))
            assertTrue(appendSample(listOf(500.0), rate).isEmpty())
    }

    @Test fun adv01_noticeQueueDedupesAndKeepsPersistentErrors() {
        val q = AdmNoticeQueue(maxItems = 3, dedupWindowMs = 2_500L)
        assertTrue(q.enqueue(AdmNotice("err1", "Disk full", persistentError = true, timestampMs = 1_000L)))
        assertFalse(q.enqueue(AdmNotice("err1", "Disk full", persistentError = true, timestampMs = 9_999L)))
        assertTrue(q.enqueue(AdmNotice("dup", "Copied", timestampMs = 1_000L)))
        assertFalse(q.enqueue(AdmNotice("dup", "Copied", timestampMs = 2_000L)))
        assertTrue(q.enqueue(AdmNotice("dup", "Copied", timestampMs = 4_000L)))
        assertTrue(q.enqueue(AdmNotice("info3", "Queued", timestampMs = 4_100L)))
        val snap = q.snapshot()
        assertEquals(3, snap.size)
        assertTrue("Persistent error must NOT be evicted by info notices", snap.any { it.key == "err1" })
        q.dismiss("err1")
        assertFalse(q.snapshot().any { it.key == "err1" })
    }

    @Test fun adv02_localArabicAndNumeralSearchThousandItems() {
        val items = (1..1000).map { i -> i.toLong() to "الموسم الثاني الحلقة $i - File_$i.mkv" }
        val start = System.nanoTime()
        val matched = filterTasksLocal(items, "الحلقة ١٢")
        val elapsedMs = (System.nanoTime() - start) / 1_000_000L
        assertTrue("Expected matches for Arabic digits ١٢", matched.contains(12L))
        assertTrue("Expected 1000-item filter < 250ms, was ${elapsedMs}ms", elapsedMs < 250L)
    }
}
