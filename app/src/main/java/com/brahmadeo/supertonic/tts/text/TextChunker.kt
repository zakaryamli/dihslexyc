package com.brahmadeo.supertonic.tts.text

import kotlin.math.max

data class ChunkDraft(
    val displayText: String,
    val ttsText: String,
    val paragraphBreakAfter: Boolean,
    val estimatedDurationMs: Long
)

/**
 * Splits text into natural, speakable chunks (~120–240 chars, roughly 7–15 s of speech):
 * paragraphs first, then sentence terminators, and only then commas/spaces for run-ons.
 * Fragments under [MIN_CHARS] ("Yes.", "Part 1") are merged into a neighbour because small
 * neural TTS models glitch on very short utterances.
 *
 * Streaming: feed paragraphs with [addParagraph]; chunks are emitted to [sink] as soon as they
 * are final, so a 500-page PDF never sits in memory as one string.
 */
class ChunkBuilder(private val sink: (ChunkDraft) -> Unit) {
    private var pending: Pair<String, Boolean>? = null // last chunk held back so a tiny next one can merge
    private var tinyCarry: String? = null               // tiny paragraph (heading) waiting to prefix the next
    var emittedChunks = 0; private set
    var emittedChars = 0L; private set
    var emittedDurationMs = 0L; private set

    fun addParagraph(raw: String) {
        val paragraph = TextChunker.cleanDisplay(raw)
        if (paragraph.none { it.isLetterOrDigit() }) return
        val carry = tinyCarry
        tinyCarry = null
        if (paragraph.length < TextChunker.MIN_CHARS) {
            // Keep collecting consecutive tiny paragraphs ("Part 1", "Yes.") until they reach a real sentence.
            val combined = if (carry == null) paragraph else carry + "\n" + paragraph
            if (combined.length < TextChunker.MIN_CHARS) {
                tinyCarry = combined
                return
            }
            push(combined, paragraphEnd = true)
            return
        }
        val pieces = TextChunker.splitParagraph(paragraph).toMutableList()
        if (carry != null) {
            // Heading + first sentence, displayed on separate lines but spoken with a pause.
            pieces[0] = carry + "\n" + pieces[0]
        }
        for ((i, piece) in pieces.withIndex()) push(piece, paragraphEnd = i == pieces.lastIndex)
    }

    private fun push(text: String, paragraphEnd: Boolean) {
        val prev = pending
        if (prev != null && text.length < TextChunker.MIN_CHARS && !prev.second &&
            prev.first.length + text.length < TextChunker.MAX_CHARS + 40
        ) {
            pending = (prev.first + " " + text) to paragraphEnd
            return
        }
        prev?.let { emit(it.first, it.second) }
        pending = text to paragraphEnd
    }

    fun finish() {
        tinyCarry?.let { carry ->
            tinyCarry = null
            val prev = pending
            if (prev != null) pending = (prev.first + "\n" + carry) to true else pending = carry to true
        }
        pending?.let { emit(it.first, it.second) }
        pending = null
    }

    private fun emit(display: String, paragraphEnd: Boolean) {
        val tts = TextChunker.normalizeForTts(display)
        if (tts.none { it.isLetterOrDigit() }) return
        val est = TextChunker.estimateDurationMs(tts)
        sink(ChunkDraft(display, tts, paragraphEnd, est))
        emittedChunks++
        emittedChars += display.length
        emittedDurationMs += est
    }
}

object TextChunker {
    const val MIN_CHARS = 20
    const val TARGET_CHARS = 120
    const val MAX_CHARS = 240
    private const val CJK_MAX_CHARS = 120

    private val ZERO_WIDTH = Regex("[\\u200B-\\u200D\\u2060\\uFEFF\\u00AD]")
    private val CONTROL = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")
    private val REF_BRACKETS = Regex("\\[(?:\\d{1,3}(?:[,–-]\\d{1,3})*|citation needed|edit)]", RegexOption.IGNORE_CASE)
    private val MARKDOWN_HEADING = Regex("(?m)^\\s{0,3}#{1,6}\\s+")
    private val MARKDOWN_EMPHASIS = Regex("(\\*\\*|__|~~|`{1,3})")
    private val URL = Regex("https?://\\S+")
    private val SPACES = Regex("[ \\t\\u00A0]+")
    private val SENTENCE_END = Regex(
        "(?<=[.!?;…])[\"'”’»)\\]]*\\s+|(?<=[。！？；])[」』）\"”’]*\\s*|(?<=[؟۔])\\s+"
    )
    private val CLAUSE_BREAK = Regex("(?<=[,،、:—–])\\s*")
    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc", "e.g", "i.e", "no", "fig",
        "vol", "ch", "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
        "u.s", "u.k", "approx", "dept", "inc", "ltd", "co", "mt"
    )

    fun cleanDisplay(s: String): String = s
        .replace(ZERO_WIDTH, "")
        .replace(CONTROL, "")
        .replace("\r\n", "\n")
        .split('\n').joinToString(" ") { it.trim() }
        .replace(SPACES, " ")
        .trim()

    /** Text actually sent to the engine. Kept separate from what is displayed. */
    fun normalizeForTts(s: String): String = s
        .replace(ZERO_WIDTH, "")
        .replace(CONTROL, "")
        .replace(REF_BRACKETS, "")
        .replace(MARKDOWN_HEADING, "")
        .replace(MARKDOWN_EMPHASIS, "")
        .replace(URL, " link ")
        // A merged heading ("Chapter 3\nIt was…") gets a spoken pause.
        .replace(Regex("(?<=[^.!?。！？:;,\\s])[ \\t]*\\n"), ". ")
        .replace('\n', ' ')
        .replace(SPACES, " ")
        .replace(Regex("\\s+([,.!?;:])"), "$1")
        .trim()

    fun estimateDurationMs(text: String): Long {
        val chars = text.length
        val cjk = text.count { isCjk(it) }
        // CJK characters carry roughly a syllable each.
        val effective = chars + cjk * 2
        return max(800L, (effective / 14.5 * 1000).toLong())
    }

    fun isCjk(c: Char): Boolean {
        val code = c.code
        return code in 0x3040..0x30FF || code in 0x4E00..0x9FFF || code in 0xAC00..0xD7A3 || code in 0x3400..0x4DBF
    }

    private fun maxFor(text: String): Int =
        if (text.count { isCjk(it) } > text.length / 3) CJK_MAX_CHARS else MAX_CHARS

    /** Splits a cleaned paragraph into chunks no longer than the max size. */
    fun splitParagraph(paragraph: String): List<String> {
        val maxLen = maxFor(paragraph)
        if (paragraph.length <= maxLen) return listOf(paragraph)

        val sentences = splitSentences(paragraph)
        val out = ArrayList<String>()
        val current = StringBuilder()
        fun flush() { if (current.isNotBlank()) out += current.toString().trim(); current.setLength(0) }

        for (sentence in sentences) {
            if (sentence.length > maxLen) {
                flush()
                out += splitLong(sentence, maxLen)
                continue
            }
            val joined = current.length + 1 + sentence.length
            if (current.isNotEmpty() && joined > maxLen) flush()
            if (current.isNotEmpty() && !isCjk(sentence.first())) current.append(' ')
            current.append(sentence)
            if (current.length >= TARGET_CHARS && current.length >= maxLen * 0.75) flush()
        }
        flush()
        return mergeTiny(out, maxLen)
    }

    private fun splitSentences(p: String): List<String> {
        val raw = SENTENCE_END.split(p).map { it.trim() }.filter { it.isNotEmpty() }
        // Re-join splits caused by abbreviations ("Dr. Smith") and initials ("J. R. R.").
        val out = ArrayList<String>()
        for (s in raw) {
            val prev = out.lastOrNull()
            if (prev != null) {
                val lastWord = prev.substringAfterLast(' ').trimEnd('.').lowercase()
                if (lastWord in ABBREVIATIONS || (lastWord.length == 1 && lastWord[0].isLetter())) {
                    out[out.lastIndex] = "$prev $s"
                    continue
                }
            }
            out += s
        }
        return out
    }

    private fun splitLong(sentence: String, maxLen: Int): List<String> {
        val clauses = CLAUSE_BREAK.split(sentence).filter { it.isNotBlank() }
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (clause in clauses) {
            if (clause.length > maxLen) {
                if (cur.isNotEmpty()) { out += cur.toString().trim(); cur.setLength(0) }
                out += splitBySpaces(clause, maxLen)
                continue
            }
            if (cur.isNotEmpty() && cur.length + clause.length + 1 > maxLen) {
                out += cur.toString().trim(); cur.setLength(0)
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(clause.trim())
        }
        if (cur.isNotBlank()) out += cur.toString().trim()
        return out
    }

    private fun splitBySpaces(text: String, maxLen: Int): List<String> {
        val hasSpaces = text.contains(' ')
        if (!hasSpaces) return text.chunked(maxLen)
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (word in text.split(' ')) {
            if (cur.isNotEmpty() && cur.length + word.length + 1 > maxLen) {
                out += cur.toString(); cur.setLength(0)
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(word)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    private fun mergeTiny(chunks: List<String>, maxLen: Int): List<String> {
        if (chunks.size < 2) return chunks
        val out = ArrayList<String>()
        for (c in chunks) {
            val last = out.lastOrNull()
            if (last != null && (c.length < MIN_CHARS || last.length < MIN_CHARS) &&
                last.length + c.length + 1 <= maxLen + 40
            ) {
                out[out.lastIndex] = "$last $c"
            } else {
                out += c
            }
        }
        return out
    }

    /**
     * Turns free text into paragraphs. If the text uses blank lines between paragraphs, single
     * newlines are treated as soft wraps; otherwise each line is a paragraph.
     */
    fun paragraphsOf(text: String): List<String> {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val hasBlankLines = Regex("\\n[ \\t]*\\n").containsMatchIn(normalized)
        return if (hasBlankLines) {
            normalized.split(Regex("\\n[ \\t]*\\n+")).map { it.replace('\n', ' ').trim() }
        } else {
            normalized.split('\n').map { it.trim() }
        }.filter { it.isNotEmpty() }
    }

    fun chunk(text: String): List<ChunkDraft> {
        val out = ArrayList<ChunkDraft>()
        val builder = ChunkBuilder { out += it }
        paragraphsOf(text).forEach(builder::addParagraph)
        builder.finish()
        return out
    }
}
