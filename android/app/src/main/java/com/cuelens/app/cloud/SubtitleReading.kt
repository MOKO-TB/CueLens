package com.cuelens.app.cloud

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.quote.QuotePictureEngine

/** A null cue index means the clip-level draft. Empty rows are review prompts, never exported. */
data class ReadingLine(
    val clipId: Long,
    val clipNumber: Int,
    val cueIndex: Int?,
    val startMs: Long,
    val endMs: Long,
    val zh: String,
    val en: String,
    val hiddenMs: Long = 0L
) {
    val empty get() = zh.isEmpty() && en.isEmpty()
    val durationMs get() = endMs - startMs
}

/** Use the same cut, speed, and global positions as the quote editor. Keep blank clips in the clock. */
internal fun readingTimeline(clips: List<ClipEntity>, cues: List<SubtitleCueEntity>): List<ReadingLine> {
    val grouped = cues.groupBy { it.clipId }
    return buildList {
        for (slot in QuotePictureEngine.timelineWindows(clips)) {
            val clip = slot.clip
            val sorted = grouped[clip.id].orEmpty().sortedBy { it.startMs }
            val timed = sorted.withIndex().filter { (_, c) -> c.textZh.isNotBlank() || c.textEn.isNotBlank() }
            val previousSize = size
            var coveredUntil = slot.globalStartMs
            for ((index, cue) in timed) {
                val start = slot.sourceToGlobalMs(cue.startMs.coerceIn(slot.window.startMs, slot.window.endMs))
                val end = slot.sourceToGlobalMs(cue.endMs.coerceIn(slot.window.startMs, slot.window.endMs))
                if (start >= end) continue
                // OverlayTimebase shows the earliest active cue. Overlap only hides the later line.
                val hidden = (coveredUntil - start).coerceIn(0L, end - start)
                add(ReadingLine(clip.id, slot.clipIndex + 1, index, start, end,
                    cue.textZh.trim(), cue.textEn.trim(), hidden))
                coveredUntil = maxOf(coveredUntil, end)
            }
            if (size == previousSize) {
                // Timed text outside the trim still disables the renderer's clip-level fallback.
                add(ReadingLine(clip.id, slot.clipIndex + 1, null, slot.globalStartMs, slot.globalEndMs,
                    if (timed.isEmpty()) clip.subtitleDraft.trim() else "",
                    if (timed.isEmpty()) clip.subtitleEn.trim() else ""))
            }
        }
    }
}

internal object BurnText {
    const val ZH_LIMIT = 24
    const val EN_LIMIT = 44

    fun displayed(text: String, limit: Int): String {
        if (text.length <= limit) return text
        val cut = if (text[limit - 1].isHighSurrogate()) limit - 1 else limit
        return text.take(cut) + "…"
    }
}

internal enum class ReadingRisk { EMPTY, OVERLAP, SHORTENED, TOO_WIDE, FAST, REPLACEMENT }

internal data class ReadingCheck(
    val line: ReadingLine,
    val visibleMs: Long,
    val suggestedMs: Long,
    val risks: List<ReadingRisk>
)

/** Heuristic for a single language at a time. Never rewrites subtitles or blocks export. */
internal fun ReadingLine.checkReading(
    burn: Boolean,
    zhPerSecond: Int,
    enPerSecond: Int,
    replaced: Boolean = false,
    tooWide: Boolean = false
): ReadingCheck {
    val available = if (burn) durationMs - hiddenMs else durationMs
    fun readingMs(text: String, rate: Int): Long {
        val compact = text.filterNot { it.isWhitespace() }
        return (compact.codePointCount(0, compact.length) * 1000L + rate - 1) / rate
    }
    val suggested = maxOf(readingMs(zh, zhPerSecond), readingMs(en, enPerSecond))
    val risks = buildList {
        if (empty) add(ReadingRisk.EMPTY)
        if (hiddenMs > 0) add(ReadingRisk.OVERLAP)
        if (burn && (zh.length > BurnText.ZH_LIMIT || en.length > BurnText.EN_LIMIT)) add(ReadingRisk.SHORTENED)
        if (burn && tooWide) add(ReadingRisk.TOO_WIDE)
        if (burn && replaced && cueIndex == null && !empty) add(ReadingRisk.REPLACEMENT)
        if (available in 1 until suggested) add(ReadingRisk.FAST)
    }
    return ReadingCheck(this, available, suggested, risks)
}

/** Split both languages in the editable draft. Prefer nearby punctuation and word boundaries. */
internal fun splitReadingCue(cue: SubtitleCueEntity): Pair<SubtitleCueEntity, SubtitleCueEntity>? {
    if (cue.endMs - cue.startMs < 1000L) return null
    fun halves(input: String): Pair<String, String> {
        val text = input.trim()
        if (text.length < 2) return text to ""
        val iterator = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
        iterator.setText(text)
        val cuts = generateSequence(iterator.first()) { iterator.next().takeIf { it != java.text.BreakIterator.DONE } }
            .filter { it in 1 until text.length }.toList()
        val near = cuts.filter { it in text.length / 4..(text.length * 3 / 4) }
        val punctuation = near.filter { pos ->
            val before = text[pos - 1]
            before in "，。、！？；,.;!?" &&
                !(before in ".," && text.getOrNull(pos - 2)?.isDigit() == true && text[pos].isDigit())
        }
        val spaces = cuts.filter { text[it - 1].isWhitespace() }
        val natural = punctuation.ifEmpty { spaces }.ifEmpty { cuts }
        val cut = natural.minByOrNull { kotlin.math.abs(it * 2 - text.length) }
            ?: return text to ""
        return text.take(cut).trimEnd() to text.drop(cut).trimStart()
    }
    val (zh1, zh2) = halves(cue.textZh)
    val (en1, en2) = halves(cue.textEn)
    if (zh2.isBlank() && en2.isBlank()) return null
    val middle = cue.startMs + (cue.endMs - cue.startMs) / 2
    return cue.copy(endMs = middle, textZh = zh1, textEn = en1) to
        cue.copy(id = 0, startMs = middle, textZh = zh2, textEn = en2)
}
