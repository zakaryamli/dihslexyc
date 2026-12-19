package com.brahmadeo.supertonic.tts.text

import com.brahmadeo.supertonic.tts.engine.Wav
import com.brahmadeo.supertonic.tts.playback.WordTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReaderPipelineTest {

    private val longParagraph = (1..40).joinToString(" ") {
        "This is sentence number $it, and it carries a little extra text so it has a realistic length."
    }

    @Test
    fun chunksRespectMaxLengthAndKeepAllWords() {
        val chunks = TextChunker.chunk(longParagraph + "\n\n" + longParagraph)
        assertTrue(chunks.size > 10)
        chunks.forEach { assertTrue("too long: ${it.displayText.length}", it.displayText.length <= TextChunker.MAX_CHARS + 40) }
        val words = { s: String -> s.split(Regex("\\s+")).filter { it.isNotBlank() } }
        assertEquals(words(longParagraph).size * 2, chunks.sumOf { words(it.displayText).size })
        assertTrue(chunks.any { it.paragraphBreakAfter })
    }

    @Test
    fun tinyFragmentsAreMerged() {
        val chunks = TextChunker.chunk("Part 1\n\nYes.\n\nThe story begins on a cold morning when nobody expected anything unusual to happen at all.")
        chunks.forEach { assertTrue("tiny chunk '${it.displayText}'", it.displayText.length >= TextChunker.MIN_CHARS) }
    }

    @Test
    fun runOnSentenceIsSplit() {
        val runOn = (1..60).joinToString(", ") { "clause $it" } + "."
        val chunks = TextChunker.chunk(runOn)
        assertTrue(chunks.size >= 2)
        chunks.forEach { assertTrue(it.displayText.length <= TextChunker.MAX_CHARS + 40) }
    }

    @Test
    fun normalizeStripsReferencesAndZeroWidth() {
        val tts = TextChunker.normalizeForTts("Hello\u200B world [12] and   more")
        assertFalse(tts.contains("[12]"))
        assertFalse(tts.contains('\u200B'))
        assertFalse(tts.contains("  "))
    }

    @Test
    fun durationEstimateHasFloor() {
        assertEquals(800L, TextChunker.estimateDurationMs("Hi."))
        assertTrue(TextChunker.estimateDurationMs("a".repeat(290)) in 19_000L..21_000L)
    }

    @Test
    fun pdfHeadersFootersAndPageNumbersRemoved() {
        val pages = (1..10).map { p ->
            val w = listOf("river", "mountain", "lantern", "harbor", "meadow", "orchard", "canyon", "glacier", "forest", "valley")[p - 1]
            "My Book Title\nOn page $p the $w appeared before us, long and quiet in the light\nand we walked beside the $w until an exam-\nple of its beauty stopped us, $w-bound.\n$p"
        }
        val counts = HashMap<String, Int>()
        pages.forEach { pg -> PdfTextCleaner.edgeSignatures(pg).distinct().forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        val repeated = PdfTextCleaner.repeatedSignatures(counts, pages.size)
        val cleaned = PdfTextCleaner.cleanPage(pages[3], repeated)
        assertFalse(cleaned.contains("My Book Title"))
        assertFalse(cleaned.trim().endsWith("4"))
        assertTrue(cleaned.contains("harbor appeared"))
        val paragraphs = PdfTextCleaner.toParagraphs(cleaned)
        assertEquals(1, paragraphs.size)
        assertTrue(paragraphs[0].contains("example of its beauty"))
    }

    @Test
    fun wordTimingIsMonotonicAndCoversDuration() {
        val text = "The quick brown fox, jumps over the lazy dog."
        val spans = WordTiming.estimate(text, 4000)
        assertEquals(9, spans.size)
        spans.zipWithNext().forEach { (a, b) -> assertTrue(a.endMs <= b.startMs + 1) }
        assertTrue(spans.last().endMs in 3800L..4000L)
        assertEquals(0, WordTiming.activeIndex(spans, 0))
        assertEquals(spans.lastIndex, WordTiming.activeIndex(spans, 3999))
    }

    @Test
    fun wavRoundTrip() {
        val f = File.createTempFile("wav", ".wav")
        try {
            Wav.writePcm16(f, ByteArray(44100 * 2), 44100)
            val info = Wav.read(f)!!
            assertEquals(44100, info.sampleRate)
            assertEquals(1, info.channels)
            assertEquals(88200L, info.dataBytes)
        } finally { f.delete() }
    }
}
