package com.cuelens.app.cloud

import com.cuelens.app.data.ClipEntity
import kotlin.math.min

/**
 * P01 · 导出时间线换算（纯 Kotlin，可 JVM 单测）。
 *
 * 导出器（[LocalTimelineExporter] / [PictureReplacementExporter]）与字幕外挂（[SubtitleExporter] /
 * [readingTimeline]）必须使用同一套片段有效窗口与输出时长口径，否则：
 * - 无音轨片段的静音补位若按数据库名义时长生成，而画面按源媒体实际时长播放，音频序列会比画面长，
 *   成片尾部只剩静音（旧 S06 A 组尾差来源之一）；
 * - 数据库 durationMs 小于源媒体实际时长时，若不裁剪会多播源尾部（旧 S06 15 秒保护版重复导出 +97.3 ms）；
 * - 同一批片段的全局起点若在导出器与 SRT/ASS 之间口径不同，变速/裁剪后的字幕会错位。
 *
 * 规则与 [com.cuelens.app.quote.QuotePictureEngine.timelineWindows] 保持一致：
 * - 有效源窗口 [start, end) 由 trimStartMs / trimEndMs / durationMs 夹取（最短 500 ms）；
 * - 源媒体实际时长（由设备探测）只用于收窄窗口：不会超过名义终点，也不会超过真实媒体终点；
 * - 输出时长 = max(500 ms, end - start) / speed（speed 夹取到 0.5–2.0），向下取整到毫秒且至少 300 ms。
 */
object ExportTimeline {

    const val MIN_SPAN_MS = 500L
    const val MIN_CLIP_PLAY_MS = 300L

    data class SourceSpan(
        val startMs: Long,
        val endMs: Long,
        /** 设备探测到的源媒体实际时长；未知为 null。 */
        val actualSourceDurationMs: Long? = null
    ) {
        val spanMs: Long get() = (endMs - startMs).coerceAtLeast(0L)

        /**
         * 是否需要对 Media3 条目设置 ClippingConfiguration。
         * 只要有效窗口不是「从 0 播到源媒体真实末尾」就需要裁剪：
         * - 起点 > 0；
         * - 终点 < 实际媒体时长（含名义终点小于实际媒体，防多播尾部）；
         * - 实际时长未知时退化为旧口径：终点 < 数据库 durationMs。
         */
        fun needsMediaClip(clip: ClipEntity): Boolean {
            if (startMs > 0L) return true
            return if (actualSourceDurationMs != null && actualSourceDurationMs > 0L) {
                endMs < actualSourceDurationMs
            } else {
                endMs < clip.durationMs
            }
        }
    }

    data class ClipSlot(
        val clip: ClipEntity,
        val source: SourceSpan,
        val speed: Float,
        val playDurationMs: Long,
        val globalStartMs: Long,
        val globalEndMs: Long
    ) {
        /** 本片段输出区间内的源时间换算（与 [OverlayTimebase.sourceTimeMs] 同口径）。 */
        fun sourceToGlobalMs(sourceMs: Long): Long {
            val offset = (sourceMs - source.startMs).coerceIn(0L, source.spanMs)
            return globalStartMs + (offset.toDouble() / speed).toLong()
        }
    }

    data class SilentPaddingPlan(
        /** 生成本次唯一静音 WAV 需要的最大时长（毫秒）。 */
        val maxSilentClipMs: Long,
        /** clipId -> 该无音轨片段应补的静音输出时长（毫秒）。 */
        val paddingMsByClipId: Map<Long, Long>
    )

    fun speedOf(clip: ClipEntity): Float = clip.speed.coerceIn(0.5f, 2.0f)

    /** 有效源窗口，口径与 QuotePictureEngine.effectiveWindow 相同，并受真实媒体时长收窄。 */
    fun sourceSpan(clip: ClipEntity, actualSourceDurationMs: Long? = null): SourceSpan {
        val nominalDur = clip.durationMs.coerceAtLeast(MIN_SPAN_MS)
        val rawEnd = if (clip.trimEndMs > 0L) clip.trimEndMs else nominalDur
        var start = clip.trimStartMs.coerceIn(0L, (nominalDur - MIN_SPAN_MS).coerceAtLeast(0L))
        var end = rawEnd.coerceIn((start + MIN_SPAN_MS).coerceAtMost(nominalDur), nominalDur)
        if (actualSourceDurationMs != null && actualSourceDurationMs > 0L) {
            // 真实媒体比名义窗口短时收窄；比名义窗口长时不放大（严格尊重数据库/裁剪定义的时间线终点）。
            val cappedEnd = clampEndToActual(end, actualSourceDurationMs)
            if (cappedEnd > start) {
                end = cappedEnd
            } else {
                // 极端：起点已超出真实媒体末尾，退到媒体最后一毫秒，避免生成负区间。
                end = actualSourceDurationMs
                start = (end - 1L).coerceAtLeast(0L)
            }
        }
        return SourceSpan(start, end, actualSourceDurationMs)
    }

    fun playDurationMs(span: SourceSpan, speed: Float): Long {
        val s = (span.endMs - span.startMs).coerceAtLeast(MIN_SPAN_MS)
        return (s / speed.coerceIn(0.5f, 2.0f)).toLong().coerceAtLeast(MIN_CLIP_PLAY_MS)
    }

    /** 按传入顺序（已筛选、已排序的入剪片段）计算每段源窗口、输出时长与全局起止。 */
    fun timeline(clips: List<ClipEntity>, actualDurationByClipId: Map<Long, Long> = emptyMap()): List<ClipSlot> {
        var cursor = 0L
        return clips.map { clip ->
            val speed = speedOf(clip)
            val span = sourceSpan(clip, actualDurationByClipId[clip.id])
            val play = playDurationMs(span, speed)
            ClipSlot(clip, span, speed, play, cursor, cursor + play).also { cursor += play }
        }
    }

    fun totalPlayDurationMs(slots: List<ClipSlot>): Long =
        slots.lastOrNull()?.globalEndMs ?: 0L

    /**
     * 无音轨片段的静音补位计划：补位时长必须与该片段的视频输出时长一致（同一有效窗口 + 同一速度），
     * 不能使用数据库名义时长，否则音频序列会多出静音尾部。
     */
    fun silentPaddingPlan(
        clips: List<ClipEntity>,
        actualDurationByClipId: Map<Long, Long> = emptyMap(),
        hasAudio: (ClipEntity) -> Boolean
    ): SilentPaddingPlan {
        val slots = timeline(clips, actualDurationByClipId)
        val padding = LinkedHashMap<Long, Long>()
        var maxMs = 0L
        for (slot in slots) {
            if (hasAudio(slot.clip)) continue
            padding[slot.clip.id] = slot.playDurationMs
            if (slot.playDurationMs > maxMs) maxMs = slot.playDurationMs
        }
        return SilentPaddingPlan(maxMs, padding)
    }

    /** 供导出器只计算一次「有效源终点」：不超过名义终点，也不超过实际媒体终点。 */
    internal fun clampEndToActual(nominalEndMs: Long, actualSourceDurationMs: Long?): Long {
        if (actualSourceDurationMs == null || actualSourceDurationMs <= 0L) return nominalEndMs
        return min(nominalEndMs, actualSourceDurationMs)
    }
}
