package com.cuelens.app.camera

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.quote.QuotePictureEngine
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToLong

/**
 * 任务卡 05 · 源媒体毫秒与播放器 / 时间线边界的统一换算（纯 Kotlin，可 JVM 单测）。
 *
 * 时间单位与任务卡 04 协商一致：源媒体毫秒半开区间 `[startMs, endMs)`；
 * 播放时长直接复用 [QuotePictureEngine.playDurationMs]，与 `buildTimelineSegmentWindows` / 导出器公式一致：
 * `playDurationMs = max(300, max(500, end - start) / clamp(speed, 0.5, 2.0)).toLong()`。
 * 任何源区间换算前都先与片段当前有效裁剪窗口求交，区间不得越界。
 */
object StableRangeTimeMath {
    data class SourceWindow(val startMs: Long, val endMs: Long) {
        val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    }

    fun clampSpeed(speed: Float): Float =
        if (speed.isFinite()) speed.coerceIn(0.5f, 2.0f) else 1.0f

    /**
     * 片段当前有效裁剪窗口 `[startMs, endMs)`：与 [QuotePictureEngine.effectiveWindow] 同一公式；
     * 唯一差别是真实文件不足 0.5 秒时仍夹在 `[0, durationMs]` 内（推荐区间不得越界，播放器另有 500ms 兜底）。
     */
    fun effectiveWindow(durationMs: Long, trimStartMs: Long, trimEndMs: Long): SourceWindow {
        if (durationMs <= 0L) return SourceWindow(0L, 0L)
        if (durationMs < StableRangeSemantics.MIN_RANGE_MS) {
            val start = trimStartMs.coerceIn(0L, durationMs)
            val rawEnd = if (trimEndMs > 0L) trimEndMs else durationMs
            val end = rawEnd.coerceIn(start, durationMs)
            return SourceWindow(start, end)
        }
        val safeDur = durationMs.coerceAtLeast(StableRangeSemantics.MIN_RANGE_MS)
        val rawEnd = if (trimEndMs > 0L) trimEndMs else safeDur
        val start = trimStartMs.coerceIn(0L, (safeDur - StableRangeSemantics.MIN_RANGE_MS).coerceAtLeast(0L))
        val end = rawEnd.coerceIn((start + StableRangeSemantics.MIN_RANGE_MS).coerceAtMost(safeDur), safeDur)
        return SourceWindow(start, end)
    }

    fun playDurationMs(sourceStartMs: Long, sourceEndMs: Long, speed: Float): Long =
        QuotePictureEngine.playDurationMs(sourceStartMs, sourceEndMs, clampSpeed(speed))

    /** 源媒体时刻 → 片段内成片播放时间（相对片段起点，毫秒）；越界时夹在有效窗口内。 */
    fun sourceToClipPlayMs(sourceMs: Long, window: SourceWindow, speed: Float): Long {
        val s = clampSpeed(speed)
        val clamped = sourceMs.coerceIn(window.startMs, window.endMs)
        return ((clamped - window.startMs) / s).toLong().coerceAtLeast(0L)
    }

    /** 源媒体区间 `[startMs, endMs)` → 片段内成片区间 `[startPlayMs, endPlayMs)`；先夹在当前有效窗口内。 */
    fun sourceRangeToClipPlayRange(startMs: Long, endMs: Long, window: SourceWindow, speed: Float): Pair<Long, Long> {
        val s = clampSpeed(speed)
        val a = startMs.coerceIn(window.startMs, window.endMs)
        val b = endMs.coerceIn(a, window.endMs)
        val startPlay = ((a - window.startMs) / s).toLong().coerceAtLeast(0L)
        val endPlay = ((b - window.startMs) / s).toLong().coerceAtLeast(startPlay)
        return startPlay to endPlay
    }

    /** 片段内成片相对时间 → 源媒体时刻（按当前速度反算并夹在有效窗口内）。 */
    fun clipPlayToSourceMs(clipPlayMs: Long, window: SourceWindow, speed: Float): Long {
        val s = clampSpeed(speed)
        val raw = window.startMs + (clipPlayMs.coerceAtLeast(0L) * s.toDouble()).roundToLong()
        return raw.coerceIn(window.startMs, window.endMs)
    }

    /** 时间线全局位置 → 源媒体时刻（clipGlobalStartMs 来自 buildTimelineSegmentWindows 的 globalStartMs）。 */
    fun timelineToSourceMs(globalMs: Long, clipGlobalStartMs: Long, window: SourceWindow, speed: Float): Long {
        val s = clampSpeed(speed)
        val raw = window.startMs + ((globalMs - clipGlobalStartMs).coerceAtLeast(0L) * s.toDouble()).roundToLong()
        return raw.coerceIn(window.startMs, window.endMs)
    }

    /** 源媒体区间 `[startMs, endMs)` → 时间线全局区间 `[globalStartMs, globalEndMs)`（片段从 clipGlobalStartMs 开始）。 */
    fun sourceRangeToTimelineRange(
        startMs: Long,
        endMs: Long,
        clipGlobalStartMs: Long,
        window: SourceWindow,
        speed: Float
    ): Pair<Long, Long> {
        val s = clampSpeed(speed)
        val a = startMs.coerceIn(window.startMs, window.endMs)
        val b = endMs.coerceIn(a, window.endMs)
        val gs = clipGlobalStartMs + ((a - window.startMs) / s).toLong().coerceAtLeast(0L)
        val ge = clipGlobalStartMs + ((b - window.startMs) / s).toLong().coerceAtLeast(0L)
        return gs to ge.coerceAtLeast(gs)
    }

    /** 把任意区间夹进 `[lo, hi]` 并保证至少 [minSpanMs]；放不下返回 null。 */
    fun clampRange(startMs: Long, endMs: Long, lo: Long, hi: Long, minSpanMs: Long = StableRangeSemantics.MIN_RANGE_MS): Pair<Long, Long>? {
        if (hi - lo < minSpanMs) return null
        var s = startMs.coerceIn(lo, hi)
        var e = endMs.coerceIn(lo, hi)
        if (e < s) {
            val t = s
            s = e
            e = t
        }
        if (e - s < minSpanMs) {
            if (startMs != s || endMs != e) {
                // 拖动一端时优先保持另一端不动
                e = (s + minSpanMs).coerceAtMost(hi)
                if (e - s < minSpanMs) {
                    s = (e - minSpanMs).coerceAtLeast(lo)
                }
            }
            if (e - s < minSpanMs) {
                s = lo
                e = (lo + minSpanMs).coerceAtMost(hi)
            }
        }
        return if (e - s >= minSpanMs) s to e else null
    }

    fun formatSeconds(ms: Long): String = QuotePictureEngine.formatSeconds(ms)
    fun formatSourceMs(ms: Long): String = QuotePictureEngine.formatSourceMs(ms)
    fun formatSpeed(speed: Float): String = String.format(Locale.US, "%.1f", clampSpeed(speed))
}

/** 一句带时间码的口述（源媒体毫秒 `[startMs, endMs)`）。 */
data class SpokenSpan(
    val startMs: Long,
    val endMs: Long,
    val text: String = "",
    val cueId: Long? = null
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/** 选择器输入：片段有效范围、速度、口述、手动高光、手动锁定与可选「整段」对比范围。 */
data class StableRangeInput(
    val durationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val speed: Float = 1f,
    val spokenCues: List<SpokenSpan> = emptyList(),
    /** 已换算到源媒体毫秒的手动高光点（录制书签 / 手动声音高光点）。 */
    val userHighlightsMs: List<Long> = emptyList(),
    /** 片段只有片段级口述 / 字幕草稿（无时间码）。 */
    val clipLevelSpeech: Boolean = false,
    val manualLock: ManualRangeLock? = null,
    val clipUserLocked: Boolean = false,
    /** 「整段」对比 / 试看范围（默认 = 当前有效范围）；推荐区间始终限制在当前有效范围内。 */
    val wholeStartMs: Long? = null,
    val wholeEndMs: Long? = null
)

/** 一个可选推荐：核心区间（稳定 / 运镜 / 手动高光 / 手动锁定）+ 两侧留白后的推荐区间，均为源媒体毫秒 `[start, end)`。 */
data class StableRangeOption(
    val index: Int,
    val coreStartMs: Long,
    val coreEndMs: Long,
    val startMs: Long,
    val endMs: Long,
    val padBeforeMs: Long,
    val padAfterMs: Long,
    val basis: StableBasis,
    val dominantMotion: MotionIntent,
    val validSamples: Int,
    val steadySamples: Int,
    val motionSamples: Int,
    val qualityScore: Int,
    val representativeFrameMs: Long,
    val anchoredByHighlight: Boolean,
    val highlightOnly: Boolean,
    val lockedByUser: Boolean,
    val preservedSpoken: List<SpokenSpan>,
    val speechNotes: List<String>,
    val reasons: List<String>
) {
    val coreDurationMs: Long get() = (coreEndMs - coreStartMs).coerceAtLeast(0L)
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    val centerMs: Long get() = (startMs + endMs) / 2L
    val coreCenterMs: Long get() = (coreStartMs + coreEndMs) / 2L
}

/** 选择结果：推荐候选列表 + 当前选中项 + 整段 / 推荐时长差 + 原因与证据说明。 */
data class StableRangeDecision(
    val available: Boolean,
    val options: List<StableRangeOption>,
    val selectedIndex: Int,
    val wholeStartMs: Long,
    val wholeEndMs: Long,
    val validStartMs: Long,
    val validEndMs: Long,
    val speed: Float,
    val sourceDurationMs: Long,
    val wholePlayMs: Long,
    val recommendedPlayMs: Long,
    val savedPlayMs: Long,
    val manualLockApplied: Boolean,
    val evidencePresent: Boolean,
    val evidenceSource: StableRangeSource?,
    val evidenceInsufficient: Boolean,
    val insufficientReason: String,
    val evidenceSummary: String,
    val notes: List<String>
) {
    val selected: StableRangeOption? get() = options.getOrNull(selectedIndex)
    val recommendedStartMs: Long? get() = selected?.startMs
    val recommendedEndMs: Long? get() = selected?.endMs
    val hasMultipleOptions: Boolean get() = options.size > 1

    fun playMsOf(startMs: Long, endMs: Long): Long =
        StableRangeTimeMath.playDurationMs(startMs, endMs, speed)

    /** 时长差文案：整段 → 推荐（按当前速度换算成片时长）。 */
    fun deltaLabel(option: StableRangeOption? = selected): String {
        val opt = option ?: return ""
        val play = playMsOf(opt.startMs, opt.endMs)
        val saved = wholePlayMs - play
        val wholeLabel = StableRangeTimeMath.formatSeconds(wholePlayMs)
        val playLabel = StableRangeTimeMath.formatSeconds(play)
        return when {
            saved > 0L -> "整段 ${wholeLabel} 秒 → 推荐 ${playLabel} 秒（少 ${StableRangeTimeMath.formatSeconds(saved)} 秒）"
            saved < 0L -> "整段 ${wholeLabel} 秒 → 推荐 ${playLabel} 秒（多 ${StableRangeTimeMath.formatSeconds(-saved)} 秒）"
            else -> "整段与推荐均为 ${playLabel} 秒（等长）"
        }
    }

    fun speedNote(): String =
        if (speed != 1.0f) "片段变速 ${StableRangeTimeMath.formatSpeed(speed)}×：已按源时长 ÷ 速度换算成片时长。" else ""
}

/**
 * 任务卡 05 · 推荐区间选择器（纯 Kotlin 规则引擎，可 JVM 单测）。
 *
 * 选择依据与优先级：
 * 1. 用户手动锁定区间（[StableRangeInput.manualLock]）最高优先，且不会再被口述保护自动扩展；
 * 2. 用户手动高光点：优先选覆盖高光点的候选；没有候选覆盖时围绕高光点前后各留约 0.5 秒；
 * 3. 完整口述：优先保留完整句子；与核心 / 默认留白重叠且在有效范围内的整句会向两侧延伸到完整句首句尾；
 * 4. 运动意图 / 曝光 / 清晰度：由采样证据中的稳定依据、画质分与时长共同排序；刻意运镜不因移动降为废片；
 * 5. 证据不足（全晃、极短片、未分析的历史素材）：不虚构推荐，返回 available=false 与原因，由预览页提供手调 / 整段。
 */
object StableRangeSelector {
    private const val MIN_HIGHLIGHT_RANGE_MS = StableRangeSemantics.MIN_RANGE_MS

    fun evaluate(
        input: StableRangeInput,
        evidence: StableRangeEvidence?,
        preferredOptionIndex: Int? = null
    ): StableRangeDecision {
        val speed = StableRangeTimeMath.clampSpeed(input.speed)
        val duration = input.durationMs.coerceAtLeast(0L)
        val valid = StableRangeTimeMath.effectiveWindow(duration, input.trimStartMs, input.trimEndMs)
        val notes = mutableListOf<String>()

        if (duration <= 0L || valid.durationMs < StableRangeSemantics.MIN_RANGE_MS) {
            return StableRangeDecision(
                available = false,
                options = emptyList(),
                selectedIndex = -1,
                wholeStartMs = valid.startMs,
                wholeEndMs = valid.endMs,
                validStartMs = valid.startMs,
                validEndMs = valid.endMs,
                speed = speed,
                sourceDurationMs = duration,
                wholePlayMs = if (valid.durationMs > 0L) StableRangeTimeMath.playDurationMs(valid.startMs, valid.endMs, speed) else 0L,
                recommendedPlayMs = 0L,
                savedPlayMs = 0L,
                manualLockApplied = false,
                evidencePresent = evidence != null,
                evidenceSource = evidence?.source,
                evidenceInsufficient = true,
                insufficientReason = "片段有效时长不足 0.5 秒，无法生成推荐区间，请保留整段或手动调整。",
                evidenceSummary = evidenceSummary(evidence),
                notes = notes
            )
        }

        val whole = resolveWholeWindow(input, valid, duration)
        val wholePlay = StableRangeTimeMath.playDurationMs(whole.startMs, whole.endMs, speed)
        if (whole.startMs != valid.startMs || whole.endMs != valid.endMs) {
            notes += "「整段」按源 ${StableRangeTimeMath.formatSourceMs(whole.startMs)}–${StableRangeTimeMath.formatSourceMs(whole.endMs)} 试看与对比；" +
                "推荐区间仍限制在当前有效范围 ${StableRangeTimeMath.formatSourceMs(valid.startMs)}–${StableRangeTimeMath.formatSourceMs(valid.endMs)} 内。"
        }
        if (speed != 1.0f) notes += "片段变速 ${StableRangeTimeMath.formatSpeed(speed)}×：已按源时长 ÷ 速度换算成片时长。"
        if (input.clipUserLocked) notes += "片段已手动锁定：推荐不会自动应用，只有你确认后才会修改片段裁剪。"
        if (input.clipLevelSpeech) notes += "该片段只有片段级口述（无时间码），无法自动对齐完整口述；可在预览时手动调整或锁定区间。"

        val cues = input.spokenCues
            .mapNotNull { cue ->
                val s = cue.startMs.coerceAtLeast(0L)
                val e = cue.endMs.coerceAtMost(duration)
                if (e > s && cue.text.isNotBlank()) cue.copy(startMs = s, endMs = e, text = cue.text.trim().take(40)) else null
            }
            .sortedBy { it.startMs }
        val highlightsAll = input.userHighlightsMs.filter { it >= 0L && it < duration }
        val highlights = highlightsAll.filter { it >= valid.startMs && it < valid.endMs }.distinct().sorted()
        val ignoredHighlights = highlightsAll.size - highlights.size
        if (ignoredHighlights > 0) notes += "有效范围外的手动高光点已忽略 $ignoredHighlights 个。"

        val lockRange = input.manualLock?.let { lock ->
            val s = lock.startMs.coerceIn(valid.startMs, valid.endMs)
            val e = lock.endMs.coerceIn(valid.startMs, valid.endMs)
            if (e - s >= StableRangeSemantics.MIN_RANGE_MS) s to e else null
        }
        if (input.manualLock != null && lockRange == null) {
            notes += "已保存的手动锁定区间与当前有效范围不兼容（不足 0.5 秒），已忽略；请重新锁定。"
        }

        val drafts = mutableListOf<DraftOption>()
        if (lockRange != null) {
            drafts += buildLockOption(lockRange.first, lockRange.second, valid, cues, highlights, evidence)
        }

        val evidenceCandidates = evidence?.candidates.orEmpty()
        val draftsBeforeHighlight = drafts.size
        evidenceCandidates.forEach { candidate ->
            buildCandidateOption(candidate, valid, cues, highlights, evidence)?.let { drafts += it }
        }
        // 没有任何候选覆盖手动高光点时：围绕高光点单独生成一个可调选项（证据不足时也如实标注）。
        val uncoveredHighlights = highlights.filter { h -> drafts.none { h >= it.startMs && h < it.endMs } }
        if (uncoveredHighlights.isNotEmpty()) {
            buildHighlightOption(uncoveredHighlights, valid, cues, evidence)?.let { drafts += it }
        }

        val hasEvidenceOptions = evidenceCandidates.isNotEmpty() && drafts.size > draftsBeforeHighlight
        val evidenceReason = when {
            evidence == null -> "尚无稳定区间证据：历史素材可按需分析，或直接手动调整 / 使用整段。"
            evidence.candidates.isEmpty() -> evidence.insufficient.label.ifBlank { StableRangeInsufficient.NO_STABLE_RUN.label }
            evidenceCandidates.isNotEmpty() && !hasEvidenceOptions ->
                "当前有效范围内没有稳定候选（核心与有效范围重叠不足 ${StableRangeSemantics.MIN_CORE_OVERLAP_MS}ms），可恢复整段或手动调整。"
            else -> ""
        }

        // 排序：手动锁定（已固定在最前）→ 覆盖手动高光 → 保留完整口述句数 → 画质 × 核心时长 → 起点。
        val lockDrafts = drafts.filter { it.lockedByUser }
        val ranked = drafts.filterNot { it.lockedByUser }.sortedWith(
            compareByDescending<DraftOption> { it.anchoredByHighlight }
                .thenByDescending { it.preservedSpoken.size }
                .thenByDescending { it.qualityScore.toLong() * it.coreDurationMs }
                .thenBy { it.coreStartMs }
        )
        val ordered = lockDrafts + ranked
        val options = ordered.mapIndexed { idx, d ->
            d.toOption(
                index = idx,
                valid = valid,
                speed = speed,
                evidence = evidence,
                highlighted = highlights,
            )
        }
        val available = options.isNotEmpty()
        val selectedIndex = when {
            !available -> -1
            preferredOptionIndex != null && preferredOptionIndex in options.indices -> preferredOptionIndex
            else -> 0
        }
        val selected = options.getOrNull(selectedIndex)
        val recommendedPlay = selected?.let { StableRangeTimeMath.playDurationMs(it.startMs, it.endMs, speed) } ?: 0L
        val saved = (wholePlay - recommendedPlay).coerceAtLeast(0L)
        val evidenceInsufficient = evidence == null || evidence.candidates.isEmpty()

        return StableRangeDecision(
            available = available,
            options = options,
            selectedIndex = selectedIndex,
            wholeStartMs = whole.startMs,
            wholeEndMs = whole.endMs,
            validStartMs = valid.startMs,
            validEndMs = valid.endMs,
            speed = speed,
            sourceDurationMs = duration,
            wholePlayMs = wholePlay,
            recommendedPlayMs = recommendedPlay,
            savedPlayMs = saved,
            manualLockApplied = lockDrafts.isNotEmpty(),
            evidencePresent = evidence != null,
            evidenceSource = evidence?.source,
            evidenceInsufficient = evidenceInsufficient,
            insufficientReason = evidenceReason,
            evidenceSummary = evidenceSummary(evidence),
            notes = notes
        )
    }

    private data class DraftOption(
        val coreStartMs: Long,
        val coreEndMs: Long,
        val startMs: Long,
        val endMs: Long,
        val basis: StableBasis,
        val dominantMotion: MotionIntent,
        val validSamples: Int,
        val steadySamples: Int,
        val motionSamples: Int,
        val qualityScore: Int,
        val representativeFrameMs: Long,
        val anchoredByHighlight: Boolean,
        val highlightOnly: Boolean,
        val lockedByUser: Boolean,
        val preservedSpoken: List<SpokenSpan>,
        val speechNotes: List<String>,
        val reasons: List<String>,
        val coveredHighlights: List<Long>
    ) {
        val coreDurationMs: Long get() = (coreEndMs - coreStartMs).coerceAtLeast(0L)
        val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
        val padBeforeMs: Long get() = (coreStartMs - startMs).coerceAtLeast(0L)
        val padAfterMs: Long get() = (endMs - coreEndMs).coerceAtLeast(0L)

        fun toOption(index: Int, valid: StableRangeTimeMath.SourceWindow, speed: Float, evidence: StableRangeEvidence?, highlighted: List<Long>): StableRangeOption {
            val extraReasons = mutableListOf<String>()
            val defaultPad = StableRangeSemantics.PAD_MS
            val padText = when {
                lockedByUser -> "保留手动锁定范围，不自动扩展"
                highlightOnly -> "围绕手动高光点两侧各留约 ${StableRangeTimeMath.formatSeconds(defaultPad)} 秒（夹在当前有效范围内）"
                padBeforeMs > defaultPad + 1L || padAfterMs > defaultPad + 1L ->
                    "两侧留白：前 ${StableRangeTimeMath.formatSeconds(padBeforeMs)} 秒、后 ${StableRangeTimeMath.formatSeconds(padAfterMs)} 秒（默认约 0.5 秒，为保留完整口述在有效范围内延伸）"
                else -> "两侧留白：前 ${StableRangeTimeMath.formatSeconds(padBeforeMs)} 秒、后 ${StableRangeTimeMath.formatSeconds(padAfterMs)} 秒（默认各约 0.5 秒）"
            }
            extraReasons += "$padText；有效范围 ${StableRangeTimeMath.formatSourceMs(valid.startMs)}–${StableRangeTimeMath.formatSourceMs(valid.endMs)}"
            if (preservedSpoken.isNotEmpty()) {
                val names = preservedSpoken.take(2).joinToString("、") { "「${it.text}」" }
                val more = if (preservedSpoken.size > 2) " 等 ${preservedSpoken.size} 句" else ""
                extraReasons += "完整口述已保留：$names$more"
            }
            speechNotes.forEach { extraReasons += it }
            if (coveredHighlights.isNotEmpty()) {
                extraReasons += "覆盖手动高光点：${coveredHighlights.joinToString("、") { StableRangeTimeMath.formatSourceMs(it) }}（用户打点，优先保留）"
            }
            return StableRangeOption(
                index = index,
                coreStartMs = coreStartMs,
                coreEndMs = coreEndMs,
                startMs = startMs,
                endMs = endMs,
                padBeforeMs = padBeforeMs,
                padAfterMs = padAfterMs,
                basis = basis,
                dominantMotion = dominantMotion,
                validSamples = validSamples,
                steadySamples = steadySamples,
                motionSamples = motionSamples,
                qualityScore = qualityScore,
                representativeFrameMs = representativeFrameMs,
                anchoredByHighlight = anchoredByHighlight,
                highlightOnly = highlightOnly,
                lockedByUser = lockedByUser,
                preservedSpoken = preservedSpoken,
                speechNotes = speechNotes,
                reasons = reasons + extraReasons
            )
        }
    }

    private fun resolveWholeWindow(input: StableRangeInput, valid: StableRangeTimeMath.SourceWindow, duration: Long): StableRangeTimeMath.SourceWindow {
        val ws = input.wholeStartMs
        val we = input.wholeEndMs
        if (ws != null && we != null && we > ws) {
            val s = ws.coerceIn(0L, duration)
            val e = we.coerceIn(s, duration)
            if (e - s >= StableRangeSemantics.MIN_RANGE_MS) return StableRangeTimeMath.SourceWindow(s, e)
        }
        return valid
    }

    private fun buildLockOption(
        lockStart: Long,
        lockEnd: Long,
        valid: StableRangeTimeMath.SourceWindow,
        cues: List<SpokenSpan>,
        highlights: List<Long>,
        evidence: StableRangeEvidence?
    ): DraftOption {
        val overlapping = evidence?.candidates.orEmpty()
            .map { c ->
                val cs = maxOf(c.startMs, lockStart)
                val ce = minOf(c.endMs, lockEnd)
                Triple(c, cs, ce)
            }
            .filter { it.third > it.second }
            .maxByOrNull { (it.third - it.second) }
        val coreStart: Long
        val coreEnd: Long
        val basis: StableBasis
        val motion: MotionIntent
        val samples: Int
        val steady: Int
        val motionSamples: Int
        val quality: Int
        val rep: Long
        val reasons = mutableListOf<String>()
        reasons += "手动锁定区间优先：源 ${StableRangeTimeMath.formatSourceMs(lockStart)}–${StableRangeTimeMath.formatSourceMs(lockEnd)}" +
            "（${StableRangeTimeMath.formatSeconds(lockEnd - lockStart)} 秒，不自动扩展）"
        if (overlapping != null) {
            val (c, cs, ce) = overlapping
            coreStart = cs
            coreEnd = ce
            basis = c.basis
            motion = c.dominantMotion
            samples = c.validSamples
            steady = c.steadySamples
            motionSamples = c.motionSamples
            quality = c.qualityScore
            rep = c.representativeFrameMs.coerceIn(lockStart, lockEnd)
            reasons += "锁定区间内含稳定候选（${c.basis.label}，有效样本 ${c.validSamples} 个，画质 ${c.qualityScore} 分）"
            if (c.basis != StableBasis.STEADY) reasons += "候选识别为刻意运镜（${c.dominantMotion.label}），不因画面移动降为废片"
        } else {
            coreStart = lockStart
            coreEnd = lockEnd
            basis = StableBasis.STEADY
            motion = MotionIntent.NONE
            samples = 0
            steady = 0
            motionSamples = 0
            quality = 0
            rep = lockStart
            reasons += "锁定区间内没有采样证据覆盖（按用户手动锁定保留）"
        }
        val speechNotes = mutableListOf<String>()
        for (cue in cues) {
            if (cue.startMs < lockEnd && cue.endMs > lockStart && !(cue.startMs >= lockStart && cue.endMs <= lockEnd)) {
                speechNotes += "手动锁定优先：口述「${cue.text}」被锁定边界截断，未自动扩展"
            }
        }
        val preserved = cues.filter { it.startMs >= lockStart && it.endMs <= lockEnd }
        val covered = highlights.filter { it >= lockStart && it < lockEnd }
        return DraftOption(
            coreStartMs = coreStart,
            coreEndMs = coreEnd,
            startMs = lockStart,
            endMs = lockEnd,
            basis = basis,
            dominantMotion = motion,
            validSamples = samples,
            steadySamples = steady,
            motionSamples = motionSamples,
            qualityScore = quality,
            representativeFrameMs = rep,
            anchoredByHighlight = covered.isNotEmpty(),
            highlightOnly = false,
            lockedByUser = true,
            preservedSpoken = preserved,
            speechNotes = speechNotes,
            reasons = reasons,
            coveredHighlights = covered
        )
    }

    private fun buildCandidateOption(
        candidate: StableRangeCandidate,
        valid: StableRangeTimeMath.SourceWindow,
        cues: List<SpokenSpan>,
        highlights: List<Long>,
        evidence: StableRangeEvidence?
    ): DraftOption? {
        val coreStart = maxOf(candidate.startMs, valid.startMs)
        val coreEnd = minOf(candidate.endMs, valid.endMs)
        if (coreEnd <= coreStart || coreEnd - coreStart < StableRangeSemantics.MIN_CORE_OVERLAP_MS) return null

        val baseStart = (coreStart - StableRangeSemantics.PAD_MS).coerceAtLeast(valid.startMs)
        val baseEnd = (coreEnd + StableRangeSemantics.PAD_MS).coerceAtMost(valid.endMs)
        var start = baseStart
        var end = baseEnd
        val speechNotes = mutableListOf<String>()
        // 口述保护：与「核心 + 默认 0.5 秒留白」重叠且在有效范围内的整句，向两侧延伸到完整句首 / 句尾（不超过有效范围）。
        for (cue in cues) {
            val overlapsBase = cue.startMs < baseEnd && cue.endMs > baseStart
            if (!overlapsBase) continue
            val insideWindow = cue.startMs >= valid.startMs && cue.endMs <= valid.endMs
            if (insideWindow) {
                start = minOf(start, cue.startMs)
                end = maxOf(end, cue.endMs)
            } else {
                speechNotes += "口述「${cue.text}」超出当前有效范围，无法完整保留（仅保留范围内部分）"
            }
        }
        val preserved = cues.filter { it.startMs >= start && it.endMs <= end }
        val covered = highlights.filter { it >= start && it < end }
        val anchored = covered.isNotEmpty()

        val reasons = mutableListOf<String>()
        val coreLabel = if (candidate.motionSamples > 0) {
            "${candidate.basis.label}（${candidate.dominantMotion.label}）"
        } else {
            candidate.basis.label
        }
        reasons += "稳定核心：源 ${StableRangeTimeMath.formatSourceMs(coreStart)}–${StableRangeTimeMath.formatSourceMs(coreEnd)}" +
            "（${StableRangeTimeMath.formatSeconds(coreEnd - coreStart)} 秒，有效样本 ${candidate.validSamples} 个，$coreLabel，画质 ${candidate.qualityScore} 分）"
        if (coreStart > candidate.startMs || coreEnd < candidate.endMs) {
            reasons += "核心原为 源 ${StableRangeTimeMath.formatSourceMs(candidate.startMs)}–${StableRangeTimeMath.formatSourceMs(candidate.endMs)}，已按当前有效范围截取"
        }
        if (candidate.basis != StableBasis.STEADY) {
            reasons += "识别为刻意运镜（${candidate.dominantMotion.label}）：按运镜保留，不因画面移动直接降为废片"
        }
        reasons += "代表帧位置：源 ${StableRangeTimeMath.formatSourceMs(candidate.representativeFrameMs)}"
        evidence?.let { ev ->
            if (ev.source == StableRangeSource.RECORDING && ev.startDelayMs > 0L) {
                reasons += "已按录制起点与实际文件时长校准（开始延迟 ${ev.startDelayMs}ms，比例 ${String.format(Locale.US, "%.3f", ev.calibrationScale)}）"
            }
        }
        return DraftOption(
            coreStartMs = coreStart,
            coreEndMs = coreEnd,
            startMs = start,
            endMs = end,
            basis = candidate.basis,
            dominantMotion = candidate.dominantMotion,
            validSamples = candidate.validSamples,
            steadySamples = candidate.steadySamples,
            motionSamples = candidate.motionSamples,
            qualityScore = candidate.qualityScore,
            representativeFrameMs = candidate.representativeFrameMs.coerceIn(coreStart, coreEnd),
            anchoredByHighlight = anchored,
            highlightOnly = false,
            lockedByUser = false,
            preservedSpoken = preserved,
            speechNotes = speechNotes,
            reasons = reasons,
            coveredHighlights = covered
        )
    }

    private fun buildHighlightOption(
        highlights: List<Long>,
        valid: StableRangeTimeMath.SourceWindow,
        cues: List<SpokenSpan>,
        evidence: StableRangeEvidence?
    ): DraftOption? {
        val first = highlights.min()
        val last = highlights.max()
        val coreStart = first.coerceIn(valid.startMs, valid.endMs)
        val coreEnd = last.coerceIn(coreStart, valid.endMs)
        var start = (coreStart - StableRangeSemantics.PAD_MS).coerceAtLeast(valid.startMs)
        // 半开区间要包含高光点本身：单点时右侧至少多 1ms。
        var end = (coreEnd + StableRangeSemantics.PAD_MS + if (coreEnd == coreStart) 1L else 0L).coerceAtMost(valid.endMs)
        if (end - start < MIN_HIGHLIGHT_RANGE_MS) {
            val fixed = StableRangeTimeMath.clampRange(start, start + MIN_HIGHLIGHT_RANGE_MS, valid.startMs, valid.endMs) ?: return null
            start = fixed.first
            end = fixed.second
        }
        val baseStart = start
        val baseEnd = end
        val speechNotes = mutableListOf<String>()
        for (cue in cues) {
            val overlapsBase = cue.startMs < baseEnd && cue.endMs > baseStart
            if (!overlapsBase) continue
            val insideWindow = cue.startMs >= valid.startMs && cue.endMs <= valid.endMs
            if (insideWindow) {
                start = minOf(start, cue.startMs)
                end = maxOf(end, cue.endMs)
            } else {
                speechNotes += "口述「${cue.text}」超出当前有效范围，无法完整保留（仅保留范围内部分）"
            }
        }
        val preserved = cues.filter { it.startMs >= start && it.endMs <= end }
        val covered = highlights.filter { it >= start && it < end }
        val reasons = mutableListOf<String>()
        reasons += "手动高光点：${highlights.joinToString("、") { StableRangeTimeMath.formatSourceMs(it) }}（用户打点，优先围绕高光点保留）"
        reasons += if (evidence == null || evidence.candidates.isEmpty()) {
            "画面采样证据不足：该范围仅依据手动高光点给出，可在预览页手动调整或锁定"
        } else {
            "周围没有完整稳定候选覆盖该高光点：按手动高光给出可调范围，画面稳定性待确认"
        }
        return DraftOption(
            coreStartMs = coreStart,
            coreEndMs = coreEnd,
            startMs = start,
            endMs = end,
            basis = StableBasis.STEADY,
            dominantMotion = MotionIntent.NONE,
            validSamples = 0,
            steadySamples = 0,
            motionSamples = 0,
            qualityScore = 0,
            representativeFrameMs = coreStart,
            anchoredByHighlight = true,
            highlightOnly = true,
            lockedByUser = false,
            preservedSpoken = preserved,
            speechNotes = speechNotes,
            reasons = reasons,
            coveredHighlights = covered
        )
    }

    private fun evidenceSummary(evidence: StableRangeEvidence?): String {
        if (evidence == null) return ""
        val base = "${evidence.source.label}：采样有效帧 ${evidence.sampledFrames} 个 · 有效样本 ${evidence.validSamples} 个 · " +
            "重复忽略 ${evidence.duplicateSamplesIgnored} 次 · 长空档忽略 ${evidence.longGapsIgnored} 次 · 切镜头 ${evidence.shotSwitches} 次"
        val calib = if (evidence.source == StableRangeSource.RECORDING) {
            " · 开始延迟 ${evidence.startDelayMs}ms · 校准比例 ${String.format(Locale.US, "%.3f", evidence.calibrationScale)}"
        } else {
            ""
        }
        val pause = if (evidence.pauseCount > 0) " · 暂停 ${evidence.pauseCount} 次（已扣除）" else ""
        return base + calib + pause
    }
}

/**
 * 把片段 / 字幕 / 录制书签 / 手动声音高光 / 已存证据整理成 [StableRangeInput]。
 * 所有时间统一为源媒体毫秒：录制书签先扣开始延迟再按校准比例映射，手动声音高光点本身即源媒体时间。
 */
object StableRangeContexts {
    fun buildInput(
        clip: ClipEntity,
        cues: List<SubtitleCueEntity>,
        record: StableRangeRecord?,
        wholeSource: Boolean = false,
        ignoreTrim: Boolean = false
    ): StableRangeInput {
        val duration = clip.durationMs.coerceAtLeast(0L)
        val evidence = record?.evidence
        val spoken = cues.asSequence()
            .filter { it.clipId == clip.id && it.endMs > it.startMs && it.startMs >= 0L }
            .mapNotNull { cue ->
                val text = cue.textZh.trim().ifBlank { cue.textEn.trim() }
                if (text.isBlank()) null else SpokenSpan(cue.startMs, cue.endMs, text.take(40), cue.id)
            }
            .sortedBy { it.startMs }
            .toList()
        val bookmarks = decodeLongArray(clip.bookmarksJson).map { raw ->
            if (evidence != null) {
                calibrateMarkToSourceMs(raw, evidence.startDelayMs, evidence.activeRecordingMs, duration, evidence.calibrationScale)
            } else {
                raw.coerceIn(0L, duration)
            }
        }
        val manualSoundMarks = decodeManualSoundHighlightMidpoints(clip.audioHighlightsJson).map { it.coerceIn(0L, duration) }
        val highlights = (bookmarks + manualSoundMarks).distinct().sorted()
        val clipLevelSpeech = spoken.isEmpty() && (clip.voiceNote.isNotBlank() || clip.subtitleDraft.isNotBlank() || clip.subtitleEn.isNotBlank())
        val lock = record?.manualLock?.let { l ->
            val s = l.startMs.coerceIn(0L, duration)
            val e = l.endMs.coerceIn(0L, duration)
            if (e > s) l.copy(startMs = s, endMs = e) else null
        }
        return StableRangeInput(
            durationMs = duration,
            trimStartMs = if (ignoreTrim) 0L else clip.trimStartMs,
            trimEndMs = if (ignoreTrim) 0L else clip.trimEndMs,
            speed = clip.speed,
            spokenCues = spoken,
            userHighlightsMs = highlights,
            clipLevelSpeech = clipLevelSpeech,
            manualLock = lock,
            clipUserLocked = clip.userLocked,
            wholeStartMs = if (wholeSource) 0L else null,
            wholeEndMs = if (wholeSource) duration else null
        )
    }

    private fun decodeLongArray(raw: String): List<Long> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.optLong(i, 0L) }
        }.getOrDefault(emptyList())
    }

    private fun decodeManualSoundHighlightMidpoints(raw: String): List<Long> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(raw)
            val events = root.optJSONArray("events") ?: return@runCatching emptyList()
            val out = mutableListOf<Long>()
            for (i in 0 until events.length()) {
                val item = events.optJSONObject(i) ?: continue
                if (item.optString("source", "") != "MANUAL") continue
                val start = item.optLong("startMs", -1L)
                val end = item.optLong("endMs", -1L)
                if (start >= 0L && end > start) out += start + (end - start) / 2L
            }
            out
        }.getOrDefault(emptyList())
    }
}
