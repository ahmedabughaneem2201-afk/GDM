package com.abdallahaler.admglass.engine

import org.junit.Assert.*
import org.junit.Test

class FilenameAndBatchTest {
    @Test fun preservesFullArabicTitleWithTashkeelAndAvoidsDoubleExt() {
        val title = "ازاي تدرب نماذج الذكاء الاصطناعي الخاص بك محليًا وببلاش! (أسهل طريقة)"
        val safe = FilenameSanitizer.sanitize(title, "mp4")
        assertTrue(safe.contains("محليًا"))
        assertTrue(safe.contains("(أسهل طريقة)"))
        assertTrue(safe.endsWith(".mp4"))
        assertFalse(safe.endsWith(".mp4.mp4"))
        assertEquals("clip.mp4", FilenameSanitizer.sanitize("clip.mp4", "mp4"))
    }

    @Test fun truncatesLongArabicUtf8WithoutBreakingBytes() {
        val veryLong = "شرح تفصيلي ".repeat(40)
        val safe = FilenameSanitizer.sanitize(veryLong, "mp4", maxStemBytes = 120)
        assertTrue(safe.toByteArray(Charsets.UTF_8).size <= 130)
        assertTrue(safe.endsWith(".mp4"))
    }

    @Test fun resolvesCollisionsWithNumberedCopies() {
        val existing = setOf("Video.mp4", "Video (2).mp4")
        assertEquals("Video (3).mp4", FilenameSanitizer.nextAvailableName("Video.mp4", existing))
    }

    @Test fun parsesMultiLineArabicMessagesAndPatternRanges() {
        val msg = """
            حمل هذا الملف: https://example.com/a.zip،
            وهذا الفيديو (https://youtu.be/DfmFviMYCUY?si=abc)
            ومكرر: https://example.com/a.zip
            ومتسلسل: https://example.com/lec_[01-03].pdf
        """.trimIndent()
        val parsed = MultiUrlParser.parseText(msg)
        assertEquals(5, parsed.validUrls.size)
        assertEquals(1, parsed.duplicateCount)
        assertTrue(parsed.validUrls.contains("https://example.com/lec_01.pdf"))
        assertTrue(parsed.validUrls.contains("https://example.com/lec_03.pdf"))
        assertTrue(parsed.validUrls.contains("https://youtu.be/DfmFviMYCUY?si=abc"))
    }
}
