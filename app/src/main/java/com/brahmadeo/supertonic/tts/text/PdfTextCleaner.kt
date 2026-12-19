package com.brahmadeo.supertonic.tts.text

/**
 * Heuristics that turn PDFTextStripper output into flowing paragraphs:
 * running headers/footers and page numbers are dropped, hyphenated line breaks are re-joined and
 * soft-wrapped lines are merged while real paragraph breaks are kept.
 */
object PdfTextCleaner {
    private const val EDGE_LINES = 2
    private val DIGITS = Regex("\\d+")
    private val PAGE_NUMBER = Regex(
        "^\\s*(?:page\\s*)?[-–—]?\\s*(?:\\d{1,4}|[ivxlcdm]{1,6})\\s*[-–—]?(?:\\s*(?:of|/)\\s*\\d{1,4})?\\s*$",
        RegexOption.IGNORE_CASE
    )
    private val HYPHEN_BREAK = Regex("(\\p{L})[-\\u00AD]\\n(\\p{Ll})")
    private val TERMINAL = setOf('.', '!', '?', ':', '"', '”', '’', ')', '。', '！', '？', '»')

    fun signature(line: String): String = line.trim().lowercase().replace(DIGITS, "#").replace(Regex("\\s+"), " ")

    /** Candidate header/footer lines of a page (first and last couple of non-blank lines). */
    fun edgeSignatures(pageText: String): List<String> {
        val lines = pageText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()
        return (lines.take(EDGE_LINES) + lines.takeLast(EDGE_LINES)).map(::signature).distinct()
    }

    /** Signatures appearing on more than 60% of pages are treated as running headers/footers. */
    fun repeatedSignatures(counts: Map<String, Int>, pageCount: Int): Set<String> {
        if (pageCount < 3) return emptySet()
        val threshold = pageCount * 0.6
        return counts.filter { (sig, n) -> n > threshold && sig.length < 120 }.keys
    }

    fun cleanPage(pageText: String, repeated: Set<String>): String {
        val lines = pageText.replace("\r\n", "\n").lines()
        val nonBlank = lines.indices.filter { lines[it].isNotBlank() }
        val edges = (nonBlank.take(EDGE_LINES) + nonBlank.takeLast(EDGE_LINES)).toSet()
        val kept = lines.filterIndexed { i, line ->
            val t = line.trim()
            when {
                t.isEmpty() -> true
                PAGE_NUMBER.matches(t) -> false
                i in edges && signature(t) in repeated -> false
                else -> true
            }
        }
        return kept.joinToString("\n")
    }

    /** Joins soft-wrapped lines; blank lines (and short lines ending a sentence) end paragraphs. */
    fun toParagraphs(text: String): List<String> {
        val dehyphenated = HYPHEN_BREAK.replace(text) { it.groupValues[1] + it.groupValues[2] }
        val lines = dehyphenated.lines()
        val typicalWidth = lines.map { it.trim().length }.filter { it > 0 }.sorted()
            .let { if (it.isEmpty()) 0 else it[(it.size * 0.8).toInt().coerceAtMost(it.lastIndex)] }
        val paragraphs = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() { if (cur.isNotBlank()) paragraphs += cur.toString().trim(); cur.setLength(0) }
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) { flush(); continue }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(line)
            val shortLine = typicalWidth > 0 && line.length < typicalWidth * 0.7
            if (shortLine && line.last() in TERMINAL) flush()
        }
        flush()
        return paragraphs
    }

    /** True if the last paragraph of a page probably continues on the next page. */
    fun continuesOnNextPage(paragraph: String): Boolean = paragraph.isNotEmpty() && paragraph.last() !in TERMINAL
}
