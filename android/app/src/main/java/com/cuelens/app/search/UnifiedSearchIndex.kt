package com.cuelens.app.search

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.highlight.SoundHighlightEvent
import com.cuelens.app.model.StoryChapter

/**
 * 多模态统一检索索引（纯 Kotlin，可 JVM 单测）。
 *
 * 一次性把分散数据按「片段 + 时间点」组织：
 * - 画面：24 维特征向量（[ClipEntity.visualEmbedding]）、视觉标签、景别；
 * - 口播：已持久化的逐句字幕时间戳（[SubtitleCueEntity]）与字幕草稿；
 * - 口述：片段口述场记文本（[ClipEntity.voiceNote]，无时间戳）；
 * - 声音：端侧声音高光点（[ClipEntity.audioHighlightsJson] 解码，规则分非准确率）；
 * - 事实：已核对 / 待核对事实（[FactCheckEntity]，含来源片段）；
 * - 章节：章节标题与成片全局区间（[StoryChapter]），并换算到「首个覆盖片段 + 片段内时间」。
 *
 * 词级听写（WordToken）当前不持久化，索引不伪造其时间戳；未转写片段仅有字幕草稿 / 口述文本。
 *
 * @param timelineClips 当前项目时间线片段（用于章节全局时间 → 片段内时间换算）；
 *   缺省时用 [clips] 中启用片段按 timelineOrder 排序。
 * @param soundHighlightEnabled 声音高光总开关；关闭时不索引声音事件（与剪辑台口径一致）。
 */
class UnifiedSearchIndex(
    val clips: List<ClipEntity>,
    subtitleCues: List<SubtitleCueEntity>,
    val facts: List<FactCheckEntity>,
    val chapters: List<StoryChapter>,
    timelineClips: List<ClipEntity> = emptyList(),
    val soundHighlightEnabled: Boolean = true
) {
    val clipById: Map<Long, ClipEntity> = clips.associateBy { it.id }

    val cuesByClip: Map<Long, List<SubtitleCueEntity>> =
        subtitleCues.groupBy { it.clipId }.mapValues { (_, v) -> v.sortedBy { it.startMs } }

    val eventsByClip: Map<Long, List<SoundHighlightEvent>> =
        if (!soundHighlightEnabled) emptyMap()
        else clips.associate { it.id to SoundHighlightCodec.decode(it.audioHighlightsJson).events }

    val embeddings: Map<Long, FloatArray> =
        clips.associate { it.id to EdgeVisualSemanticEngine.decodeEmbeddingCsv(it.visualEmbedding) }

    val tagsByClip: Map<Long, List<String>> =
        clips.associate { it.id to EdgeVisualSemanticEngine.normalizedVisualTags(it.visualTags) }

    /** 章节起点定位：章节 id → (片段 id, 片段内毫秒)；无法换算时为 null。 */
    val chapterLocations: Map<String, ChapterLocation> = run {
        val ordered = (if (timelineClips.isNotEmpty()) timelineClips else clips)
            .filter { it.includeInEdit }
            .sortedBy { it.timelineOrder }
        val windows = buildWindows(ordered)
        chapters.mapNotNull { ch -> locateChapter(ch, windows)?.let { ch.id to it } }.toMap()
    }

    val isEmpty: Boolean get() = clips.isEmpty()

    data class ChapterLocation(val clipId: Long, val localMs: Long)

    private data class SegmentWindow(
        val clip: ClipEntity,
        val sourceStartMs: Long,
        val sourceEndMs: Long,
        val speed: Float,
        val globalStartMs: Long,
        val globalEndMs: Long
    )

    /** 与 buildTimelineSegmentWindows / 导出器同口径的裁剪 + 变速窗口（本地实现，避免依赖 Compose 文件）。 */
    private fun buildWindows(ordered: List<ClipEntity>): List<SegmentWindow> {
        var cursor = 0L
        return ordered.map { clip ->
            val safeDur = clip.durationMs.coerceAtLeast(500L)
            val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else safeDur
            val safeStart = clip.trimStartMs.coerceIn(0L, (safeDur - 500L).coerceAtLeast(0L))
            val safeEnd = endMs.coerceIn((safeStart + 500L).coerceAtMost(safeDur), safeDur)
            val srcDur = (safeEnd - safeStart).coerceAtLeast(500L)
            val speed = clip.speed.coerceIn(0.5f, 2.0f)
            val playDur = (srcDur / speed).toLong().coerceAtLeast(300L)
            SegmentWindow(clip, safeStart, safeEnd, speed, cursor, cursor + playDur).also { cursor += playDur }
        }
    }

    private fun locateChapter(ch: StoryChapter, windows: List<SegmentWindow>): ChapterLocation? {
        if (windows.isNotEmpty()) {
            val w = windows.firstOrNull { ch.startMs >= it.globalStartMs && ch.startMs < it.globalEndMs }
                ?: windows.last()
            val offsetGlobal = (ch.startMs - w.globalStartMs).coerceAtLeast(0L)
            val local = (w.sourceStartMs + (offsetGlobal * w.speed).toLong())
                .coerceIn(w.sourceStartMs, w.sourceEndMs)
            return ChapterLocation(w.clip.id, local)
        }
        val firstClipId = ch.clipIds.firstOrNull { clipById.containsKey(it) } ?: return null
        val clip = clipById.getValue(firstClipId)
        return ChapterLocation(firstClipId, clip.trimStartMs.coerceAtLeast(0L))
    }
}
