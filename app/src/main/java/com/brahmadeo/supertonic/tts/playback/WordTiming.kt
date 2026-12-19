package com.brahmadeo.supertonic.tts.playback

import com.brahmadeo.supertonic.tts.engine.WordTimestamp
import com.brahmadeo.supertonic.tts.text.TextChunker

/**
 * Supertonic returns audio without alignment, so word windows are estimated: each word gets time
 * proportional to its length plus a pause weight for trailing punctuation. Engines that emit real
 * [WordTimestamp]s can bypass this.
 */
object WordTiming {
    data class Span(val start: Int, val end: Int, val startMs: Long, val endMs: Long)

    private val TOKEN = Regex("\\S+")

    fun estimate(text: String, durationMs: Long): List<Span> {
        if (text.isEmpty() || durationMs <= 0) return emptyList()
        val tokens = ArrayList<IntRange>()
        for (m in TOKEN.findAll(text)) {
            val r = m.range
            // CJK runs have no spaces: highlight per character.
            if (r.last - r.first > 3 && text.substring(r.first, r.last + 1).count { TextChunker.isCjk(it) } > (r.last - r.first) / 2) {
                for (i in r) tokens += i..i
            } else {
                tokens += r
            }
        }
        if (tokens.isEmpty()) return emptyList()
        val weights = tokens.map { r ->
            val word = text.substring(r.first, r.last + 1)
            val letters = word.count { it.isLetterOrDigit() }.coerceAtLeast(1)
            val pause = when (word.last()) {
                '.', '!', '?', '。', '！', '？', '…' -> 6.0
                ',', ';', ':', '、', '—', '–' -> 3.0
                else -> 0.0
            }
            letters + 1.0 + pause
        }
        val total = weights.sum()
        // Leave a little head/tail room for the silence models put around an utterance.
        val lead = (durationMs * 0.03).toLong()
        val usable = durationMs * 0.94
        var t = lead.toDouble()
        return tokens.mapIndexed { i, r ->
            val start = t
            t += usable * weights[i] / total
            Span(r.first, r.last + 1, start.toLong(), t.toLong())
        }
    }

    fun fromTimestamps(ts: List<WordTimestamp>) = ts.map { Span(it.wordStartIdx, it.wordEndIdx, it.startMs, it.endMs) }

    /** Index of the word being spoken at [positionMs], or -1. */
    fun activeIndex(spans: List<Span>, positionMs: Long): Int {
        if (spans.isEmpty()) return -1
        var lo = 0
        var hi = spans.lastIndex
        if (positionMs < spans[0].startMs) return 0
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (spans[mid].startMs <= positionMs) lo = mid else hi = mid - 1
        }
        return lo
    }
}
