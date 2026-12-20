package com.cuelens.app.edge

import com.cuelens.app.model.ChapterClipInput
import com.cuelens.app.model.ChapterPlan
import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryChapter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 自动章节与小标题 · 端侧确定性切分引擎（纯 Kotlin，无 Android 依赖，可 JVM 单测）。
 *
 * 规则（全部基于时间线片段顺序、镜头槽位 / 景别、口述场记、字幕与事实核对项，不编造任何信息）：
 * 1. 章节数按成片总时长与片段数共同决定，夹在 [MIN_CHAPTERS, MAX_CHAPTERS]（3–6 章）；
 * 2. 片段数足够时，章节边界只落在片段起点：为每个候选边界打分——远景建立镜头 / 转场镜头开启新场景、
 *    口述开始或收尾、景别变化、入场转场效果、以及与「等分位置」的接近程度；再按分数贪心选择，
 *    并保证每章不短于最短章节时长；
 * 3. 片段数不足 3 段时，按时间等分切分（边界可落在片段内部），章节仍为 3 章；
 * 4. 小标题由章节主导景别 + 镜头槽位标题 / 口述原话首句 / 字幕首句 / 已核对事实拼接，并按叙事风格调整语气词；
 *    每章附带「切分依据」说明，用于界面与导出说明中的来源标注。
 */
object ChapterPlannerEngine {

    const val MIN_CHAPTERS = 3
    const val MAX_CHAPTERS = 6
    const val ENGINE_LABEL = "[端侧章节规则 v1]"
    const val MAX_TITLE_LENGTH = 18

    /** 目标章节数：由总时长（<45s→3，<90s→4，<180s→5，否则 6）与片段数（约每 3 段 1 章）取较大者，夹在 3–6。 */
    fun desiredChapterCount(totalMs: Long, clipCount: Int): Int {
        val totalSec = totalMs.coerceAtLeast(0L) / 1000f
        val byDuration = when {
            totalSec < 45f -> 3
            totalSec < 90f -> 4
            totalSec < 180f -> 5
            else -> 6
        }
        val byClips = if (clipCount <= 0) MIN_CHAPTERS else ceil(clipCount / 3.0).roundToInt()
        return maxOf(byDuration, byClips).coerceIn(MIN_CHAPTERS, MAX_CHAPTERS)
    }

    /** 最短章节时长：总时长的 1/8，夹在 [总时长/3 与 1.2s 的较小者, 4s]，保证 3 章总能切出。 */
    fun minChapterDurationMs(totalMs: Long): Long {
        val total = totalMs.coerceAtLeast(0L)
        val floor = minOf(1_200L, (total / 3L).coerceAtLeast(300L))
        return (total / 8L).coerceIn(floor, maxOf(floor, 4_000L))
    }

    /**
     * 生成章节计划。[clips] 需按时间线顺序给出（含成片全局起止时间），可以为空（返回空计划）。
     */
    fun plan(
        clips: List<ChapterClipInput>,
        style: NarrativeStyle = NarrativeStyle.GUIDE,
        isDemoData: Boolean = false
    ): ChapterPlan {
        val ordered = clips.sortedBy { it.startMs }
        if (ordered.isEmpty()) {
            return ChapterPlan(
                chapters = emptyList(),
                engineLabel = ENGINE_LABEL,
                isCloudRefined = false,
                summaryNote = "当前时间线没有启用的片段，无法切分章节"
            )
        }
        val totalMs = ordered.last().endMs.coerceAtLeast(1L)
        val desired = desiredChapterCount(totalMs, ordered.size)
        val timeSplit = ordered.size < desired
        val boundaries: List<Long> = if (timeSplit) {
            selectTimeBoundaries(totalMs, desired)
        } else {
            topUpWithTimeBoundaries(
                accepted = selectClipBoundaries(ordered, desired, totalMs),
                totalMs = totalMs,
                chapterCount = desired
            )
        }
        val ranges = buildRanges(boundaries, totalMs)
        val chapters = ranges.mapIndexed { index, (startMs, endMs) ->
            val members = ordered.filter { it.startMs < endMs && it.endMs > startMs }
                .ifEmpty { listOf(ordered.last { it.startMs <= startMs }) }
            val position = when (index) {
                0 -> ChapterPosition.FIRST
                ranges.lastIndex -> ChapterPosition.LAST
                else -> ChapterPosition.MIDDLE
            }
            val boundaryReason = if (index == 0) {
                "开场"
            } else {
                boundaryReason(ordered, startMs) ?: "按均衡时长切分"
            }
            StoryChapter(
                id = "ch_${index + 1}_${startMs}_${endMs}",
                title = titleFor(members, style, position, timeSplit),
                startMs = startMs,
                endMs = endMs,
                clipIds = members.map { it.clipId },
                source = ChapterSource.EDGE_RULE,
                reason = buildReason(members, boundaryReason)
            )
        }
        val note = buildString {
            append("已按片段顺序、景别、口述场记与字幕切分为 ${chapters.size} 章（风格：${style.displayName}）")
            if (timeSplit) append("；片段数少于章节数，边界按时间等分")
            append("；端侧离线规则，未上传任何数据")
            if (isDemoData) append("；演示数据")
        }
        return ChapterPlan(
            chapters = chapters,
            engineLabel = ENGINE_LABEL,
            isCloudRefined = false,
            summaryNote = note
        )
    }

    // ---------------------------------------------------------------------
    // 边界选择
    // ---------------------------------------------------------------------

    /** 候选边界的分值（越大越适合作为章节起点）。 */
    fun boundaryScore(clips: List<ChapterClipInput>, index: Int, totalMs: Long, chapterCount: Int): Float {
        if (index <= 0 || index >= clips.size) return 0f
        val prev = clips[index - 1]
        val cur = clips[index]
        var score = 0f
        if (cur.shotType == ShotType.WIDE) score += 3.0f
        if (cur.shotType == ShotType.TRANSITION) score += 2.5f
        if (cur.shotType == ShotType.TALKING && prev.shotType != ShotType.TALKING) score += 2.0f
        if (prev.shotType == ShotType.TALKING && cur.shotType != ShotType.TALKING) score += 2.0f
        if (cur.voiceNote.isNotBlank() && prev.voiceNote.isBlank()) score += 1.0f
        if (cur.shotType != prev.shotType) score += 1.0f
        if (cur.entersWithTransition) score += 0.5f
        // 均衡项：越接近理想等分位置越高（0..1）
        val ratio = (cur.startMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
        val nearestIdeal = (ratio * chapterCount).roundToInt() / chapterCount.toFloat()
        score += (1f - abs(ratio - nearestIdeal) * chapterCount) * 1.0f
        return score
    }

    /**
     * 在片段起点中选择 chapterCount-1 个边界：按分值降序贪心，保证相邻边界及首尾之间不短于最短章节时长；
     * 若约束导致数量不足，则返回能选出的全部边界（章节数相应减少，但不低于 3 章所需的最少边界数——除非总时长本身不允许）。
     */
    fun selectClipBoundaries(
        clips: List<ChapterClipInput>,
        chapterCount: Int,
        totalMs: Long
    ): List<Long> {
        val wanted = (chapterCount - 1).coerceAtLeast(0)
        if (wanted == 0 || clips.size < 2) return emptyList()
        val minMs = minChapterDurationMs(totalMs)
        val candidates = (1 until clips.size)
            .map { idx -> idx to boundaryScore(clips, idx, totalMs, chapterCount) }
            .sortedWith(compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first })
        val accepted = mutableListOf<Long>() // 保持升序
        for ((idx, _) in candidates) {
            if (accepted.size >= wanted) break
            val t = clips[idx].startMs
            if (t < minMs || totalMs - t < minMs) continue
            val insertPos = accepted.indexOfFirst { it > t }
            val at = if (insertPos < 0) accepted.size else insertPos
            val prevEnd = if (at == 0) 0L else accepted[at - 1]
            val nextStart = if (at == accepted.size) totalMs else accepted[at]
            if (t - prevEnd < minMs || nextStart - t < minMs) continue
            accepted.add(at, t)
        }
        return accepted
    }

    /** 片段数不足时按时间等分（边界 j*total/count）。 */
    fun selectTimeBoundaries(totalMs: Long, chapterCount: Int): List<Long> {
        if (chapterCount <= 1 || totalMs <= 0L) return emptyList()
        return (1 until chapterCount).map { j -> totalMs * j / chapterCount }
    }

    /**
     * 片段起点边界不足以凑足目标章节数时（例如中间有多个极短片段），用等分时间点补足；
     * 补足的边界可能落在片段内部，同样需满足最短章节时长且不与已有边界过近。
     */
    fun topUpWithTimeBoundaries(accepted: List<Long>, totalMs: Long, chapterCount: Int): List<Long> {
        val wanted = (chapterCount - 1).coerceAtLeast(0)
        if (accepted.size >= wanted) return accepted
        val minMs = minChapterDurationMs(totalMs)
        val result = accepted.toMutableList()
        for (t in selectTimeBoundaries(totalMs, chapterCount)) {
            if (result.size >= wanted) break
            val at = result.indexOfFirst { it > t }.let { if (it < 0) result.size else it }
            val prevEnd = if (at == 0) 0L else result[at - 1]
            val nextStart = if (at == result.size) totalMs else result[at]
            if (t - prevEnd < minMs || nextStart - t < minMs) continue
            result.add(at, t)
        }
        return result
    }

    private fun buildRanges(boundaries: List<Long>, totalMs: Long): List<Pair<Long, Long>> {
        val sorted = boundaries.filter { it > 0L && it < totalMs }.distinct().sorted()
        val result = mutableListOf<Pair<Long, Long>>()
        var cursor = 0L
        for (b in sorted) {
            result += cursor to b
            cursor = b
        }
        result += cursor to totalMs
        return result
    }

    /** 边界落在哪个片段起点；返回该片段相对前一片段的切分理由（无明确信号时返回 null）。 */
    private fun boundaryReason(clips: List<ChapterClipInput>, boundaryMs: Long): String? {
        val idx = clips.indexOfFirst { it.startMs == boundaryMs }
        if (idx <= 0) return null
        val prev = clips[idx - 1]
        val cur = clips[idx]
        return when {
            cur.shotType == ShotType.WIDE -> "远景建立镜头开启新场景"
            cur.shotType == ShotType.TRANSITION -> "转场镜头开启新段落"
            cur.shotType == ShotType.TALKING && prev.shotType != ShotType.TALKING -> "现场口述开始"
            prev.shotType == ShotType.TALKING && cur.shotType != ShotType.TALKING -> "现场口述收尾"
            cur.voiceNote.isNotBlank() && prev.voiceNote.isBlank() -> "口述场记开始"
            cur.shotType != prev.shotType -> "景别由${prev.shotType.label}切换为${cur.shotType.label}"
            cur.entersWithTransition -> "片段入场转场"
            else -> null
        }
    }

    // ---------------------------------------------------------------------
    // 标题
    // ---------------------------------------------------------------------

    enum class ChapterPosition { FIRST, MIDDLE, LAST }

    /** 标题取景别优先级：带场记的口述 > 特写 > 互动 > 中景 > 远景 > 转场（转场只描述衔接，不适合代表整章）。 */
    private val titleShotPriority = listOf(
        ShotType.TALKING, ShotType.CLOSE_UP, ShotType.INTERACTION, ShotType.MEDIUM, ShotType.WIDE, ShotType.TRANSITION
    )

    /**
     * 章节代表片段：带口述场记的口述片段优先，否则按 [titleShotPriority] 取首个出现的景别；
     * 用于决定小标题的语气模板与槽位标题来源。
     */
    fun representativeClip(clips: List<ChapterClipInput>): ChapterClipInput? {
        if (clips.isEmpty()) return null
        clips.firstOrNull { it.shotType == ShotType.TALKING && it.voiceNote.isNotBlank() }?.let { return it }
        for (type in titleShotPriority) {
            clips.firstOrNull { it.shotType == type }?.let { return it }
        }
        return clips.first()
    }

    /** 章节主导景别（即代表片段的景别）。 */
    fun dominantShotType(clips: List<ChapterClipInput>): ShotType = representativeClip(clips)?.shotType ?: ShotType.MEDIUM

    /** 取口述 / 字幕的首个分句（按中英文标点切分），限制长度；空白返回空串。 */
    fun leadClause(text: String, maxLength: Int = 12): String {
        val cleaned = text.trim()
            .replace(Regex("\\s+"), " ")
            .removePrefix("[演示数据]")
            .trim()
        if (cleaned.isEmpty()) return ""
        val clause = cleaned.split('，', '。', '！', '？', '；', ',', '.', '!', '?', ';', '\n')
            .firstOrNull { it.trim().isNotEmpty() }?.trim() ?: cleaned
        return clause.take(maxLength)
    }

    /**
     * 为一章生成小标题（确定性、仅使用输入中的真实信息）。
     * [timeSplit] 为 true 表示按时间等分（边界在片段内部），此时使用「开场 / 中段 / 收尾」前缀。
     */
    fun titleFor(
        clips: List<ChapterClipInput>,
        style: NarrativeStyle,
        position: ChapterPosition,
        timeSplit: Boolean = false
    ): String {
        val rep = representativeClip(clips)
        val dominant = rep?.shotType ?: ShotType.MEDIUM
        val slot = rep?.slotTitle?.trim().orEmpty()
        val quote = rep?.voiceNote?.takeIf { it.isNotBlank() }
            ?: rep?.subtitleText?.takeIf { it.isNotBlank() }
            ?: clips.firstOrNull { it.voiceNote.isNotBlank() }?.voiceNote
            ?: clips.firstOrNull { it.subtitleText.isNotBlank() }?.subtitleText
            ?: ""
        val lead = leadClause(quote)
        val facts = clips.flatMap { it.verifiedFactValues }.filter { it.isNotBlank() }.distinct()
        val shotLabel = dominant.label.substringBefore('/')

        val subject = when {
            lead.isNotEmpty() -> lead
            slot.isNotEmpty() -> slot
            facts.isNotEmpty() -> facts.joinToString("、")
            else -> shotLabel
        }
        val slotOrShot = slot.ifBlank { shotLabel }

        if (timeSplit) {
            val prefix = when (position) {
                ChapterPosition.FIRST -> "开场"
                ChapterPosition.LAST -> "收尾"
                else -> "中段"
            }
            return clampTitle("$prefix：$subject")
        }

        val title = when (dominant) {
            ShotType.WIDE -> {
                val prefix = when (style) {
                    NarrativeStyle.DIARY -> if (position == ChapterPosition.FIRST) "初见" else "换个地方"
                    NarrativeStyle.HUMOR -> if (position == ChapterPosition.FIRST) "先看全貌" else "新地图"
                    else -> if (position == ChapterPosition.FIRST) "初到" else "场景切换"
                }
                "$prefix：$slotOrShot"
            }

            ShotType.TRANSITION -> {
                val prefix = when (style) {
                    NarrativeStyle.DIARY -> "缓一缓"
                    NarrativeStyle.HUMOR -> "镜头一转"
                    else -> "转场"
                }
                "$prefix：$slotOrShot"
            }

            ShotType.TALKING -> {
                val prefix = when (style) {
                    NarrativeStyle.DIARY -> "心里话"
                    NarrativeStyle.HUMOR -> "现场吐槽"
                    else -> "真实体验"
                }
                val body = lead.ifBlank { slotOrShot.ifBlank { facts.joinToString("、").ifBlank { shotLabel } } }
                "$prefix：$body"
            }

            ShotType.CLOSE_UP -> {
                val prefix = when (style) {
                    NarrativeStyle.DIARY -> "细看"
                    NarrativeStyle.HUMOR -> "放大看"
                    else -> "必看细节"
                }
                "$prefix：$slotOrShot"
            }

            ShotType.INTERACTION -> {
                val prefix = when (style) {
                    NarrativeStyle.DIARY -> "同行瞬间"
                    NarrativeStyle.HUMOR -> "伙伴互动"
                    else -> "人物互动"
                }
                "$prefix：$slotOrShot"
            }

            ShotType.MEDIUM -> {
                val prefix = when (style) {
                    NarrativeStyle.DIARY -> "环境"
                    NarrativeStyle.HUMOR -> "正片开始"
                    else -> "主体"
                }
                "$prefix：$slotOrShot"
            }
        }
        return clampTitle(title)
    }

    /** 标题清洗：合并空白、去掉演示标记前缀的重复，超过 [MAX_TITLE_LENGTH] 时截断并加省略号。 */
    fun clampTitle(raw: String): String {
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")
        if (cleaned.length <= MAX_TITLE_LENGTH) return cleaned
        return cleaned.take(MAX_TITLE_LENGTH - 1) + "…"
    }

    private fun buildReason(members: List<ChapterClipInput>, boundaryReason: String): String {
        val durations = members.joinToString("+") { String.format(Locale.US, "%.1fs", it.durationMs / 1000f) }
        val types = members.map { it.shotType.label.substringBefore('/') }.distinct()
        val facts = members.flatMap { it.verifiedFactValues }.filter { it.isNotBlank() }.distinct()
        return buildString {
            append("切分依据：").append(boundaryReason)
            append(" · 含 ").append(members.size).append(" 段（").append(durations).append("）")
            if (types.isNotEmpty()) append(" · 景别：").append(types.joinToString("/"))
            if (facts.isNotEmpty()) append(" · 已核对事实：").append(facts.joinToString("、"))
        }
    }
}
