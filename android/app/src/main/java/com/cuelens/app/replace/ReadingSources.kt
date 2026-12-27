package com.cuelens.app.replace

import com.cuelens.app.cloud.ReadingLine
import com.cuelens.app.quote.QuoteTimelineWindow

/** All times are milliseconds. Both the global and the source range are half-open. */
internal data class ReadingSource(
    val startMs: Long,
    val endMs: Long,
    val clipId: Long,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val supplement: Boolean
)

internal data class ReadingSources(
    val spans: List<ReadingSource>,
    val warning: String? = null
)

internal fun ReadingLine.pictureSources(
    window: QuoteTimelineWindow,
    replacements: List<ResolvedPictureReplacement>,
    burn: Boolean
): ReadingSources {
    val clip = window.clip
    if (clip.id != clipId || startMs < window.globalStartMs || endMs > window.globalEndMs) {
        return ReadingSources(emptyList(), "时间线已变化，请重新选择。")
    }
    val from = startMs + if (burn) hiddenMs else 0L
    if (from >= endMs) return ReadingSources(emptyList(), "此句没有独立的可见时段。")
    val related = replacements.filter { it.association.projectId == clip.projectId && it.mainClipId == clipId }
    val matches = related.filter { it.status == ReplacementStatus.VALID &&
        it.globalOutputStartMs < endMs && it.globalOutputEndMs > from
    }.sortedBy { it.globalOutputStartMs }
    if (matches.any { !it.isExportable }) {
        return ReadingSources(emptyList(), "补充片脱敏待核对，请先展开换画面明细。")
    }
    val spans = mutableListOf<ReadingSource>()
    var cursor = from
    fun original(until: Long) {
        if (until <= cursor) return
        fun source(ms: Long) = (window.window.startMs +
            ((ms - window.globalStartMs) * window.speed.toDouble()).toLong()).coerceAtMost(window.window.endMs)
        spans += ReadingSource(cursor, until, clipId, source(cursor), source(until), false)
    }
    for (replacement in matches) {
        val left = maxOf(from, replacement.globalOutputStartMs)
        val right = minOf(endMs, replacement.globalOutputEndMs)
        if (left < cursor || left >= right || replacement.mainGlobalStartMs != window.globalStartMs ||
            replacement.mainGlobalEndMs != window.globalEndMs || replacement.mainSpeed != window.speed ||
            replacement.effectiveSourceEndMs - replacement.effectiveSourceStartMs < right - replacement.globalOutputStartMs
        ) return ReadingSources(emptyList(), "换画面区间冲突或已变化，请回到时间线复核。")
        original(left)
        val sourceStart = replacement.supplementSourceMs(left)
        spans += ReadingSource(left, right, replacement.supplementClipId, sourceStart, sourceStart + right - left, true)
        cursor = right
    }
    original(endMs)
    val warning = if (related.any { it.status == ReplacementStatus.INVALID })
        "此镜头有失效的换画面，以下仅列当前有效映射。" else null
    return ReadingSources(spans, warning)
}
