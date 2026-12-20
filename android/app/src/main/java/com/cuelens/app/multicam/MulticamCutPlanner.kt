package com.cuelens.app.multicam

import com.cuelens.app.data.ClipEntity
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** 机位建议规划输入（对齐结果 + 片段元数据，纯 Kotlin 数据类）。 */
data class MulticamPlannerCamera(
    val clipId: Long,
    val label: String,
    val contributorTag: String,
    /** 1-based 机位序号（对齐列表顺序）。 */
    val cameraIndex: Int,
    val offsetMs: Long,
    val clipDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val confidence: Float = 0f,
    val status: MulticamAlignmentStatus = MulticamAlignmentStatus.ALIGNED,
    val source: MulticamAlignmentSource = MulticamAlignmentSource.AUTO,
    val preference: MulticamCameraPreference = MulticamCameraPreference.AUTO,
    val qualityScore: Float = 0f,
    val userLocked: Boolean = false,
    /** 该机位是否有可用于机位建议的音轨（无音轨且未手动指定偏移的机位不参与建议）。 */
    val audioAvailable: Boolean = true
) {
    val trimWindowStartMs: Long get() = trimStartMs.coerceIn(0L, clipDurationMs.coerceAtLeast(0L))
    val trimWindowEndMs: Long
        get() {
            val start = trimWindowStartMs
            val rawEnd = if (trimEndMs > start) trimEndMs else clipDurationMs
            return rawEnd.coerceIn(start, clipDurationMs.coerceAtLeast(start))
        }

    /** 本机位在全局时间轴（基准时间轴，1.0x）上的覆盖范围 = 偏移 + 当前裁剪窗口。 */
    val coverageStartMs: Long get() = offsetMs + trimWindowStartMs
    val coverageEndMs: Long get() = offsetMs + trimWindowEndMs

    /** 是否可参与建议：自动对齐成功 / 置信度偏低 / 用户手动微调过偏移。 */
    val isUsable: Boolean
        get() = source == MulticamAlignmentSource.MANUAL ||
            status == MulticamAlignmentStatus.ALIGNED ||
            status == MulticamAlignmentStatus.LOW_CONFIDENCE
}

/** 机位建议启发式规则参数（阈值均为规则常量，不是训练所得）。 */
data class MulticamPlannerConfig(
    /** 自动切换的最短停留时长（手动指定 / 优先机位不受此限制）。 */
    val minSegmentMs: Long = 2_500L,
    /** 挑战机位综合分须超过当前机位至少该值才自动切换（滞回，避免来回跳切）。 */
    val switchMargin: Float = 8f,
    /** 基准机位（主机位）综合分加成，默认优先保留主机位。 */
    val anchorBonus: Float = 5f
)

/** 待插入时间线的分段片段（[clip] 的 id 为 0，由仓库插入后回填真实 id）。 */
data class MulticamRewriteInsert(
    val sourceClipId: Long,
    val segmentIndex: Int,
    val clip: ClipEntity
)

/** 同步切换对时间线的纯逻辑改写结果（仓库只负责落库与撤销快照）。 */
data class MulticamTimelineRewrite(
    val updatedExisting: List<ClipEntity>,
    val inserts: List<MulticamRewriteInsert>,
    val deactivatedCount: Int,
    val preservedOtherCount: Int
)

/**
 * 多机位机位建议规划器（纯 Kotlin，JVM 可单测）：
 *
 * 规则（全部透明可解释）：
 * 1. 节目时间轴范围 = 基准机位当前覆盖窗口（避免为其他机位多出的零碎尾巴强行切镜）；基准不可用时退化为启用机位覆盖并集；
 *    机位覆盖范围 = 对齐偏移 + 片段当前裁剪窗口（1.0x 原速口径）；只采用可参与机位（已对齐 / 置信度偏低 / 手动微调过偏移）且未被设为「不参与」的机位；
 * 2. 手动指定（[MulticamSegmentPin]）优先于一切自动规则：在指定区间内采用用户选择的机位（仅在该机位实际覆盖的范围内生效）；
 * 3. 「优先」机位只要覆盖当前时段就优先采用（多个优先机位时取综合分最高者，且保持当前优先机位不频繁切换）；
 * 4. 其余时段按「综合分 = 0.45×清晰度 + 0.20×曝光 + 0.35×稳定性 + 基准机位加成 5」选机：
 *    仅当挑战机位综合分超过当前机位 + 滞回 8 分（或当前机位不再覆盖）时才自动切换；
 * 5. 自动切换的分段若短于 2.5s 会被并入相邻机位（手动选择 / 优先机位 / 被迫切换除外），减少碎切；
 * 6. 结果只生成「建议」与「同步切换改写方案」，不改动任何原始片段；被用户锁定（userLocked）的机位会在结果中标注，应用同步切换前需先解锁。
 */
object MulticamCutPlanner {

    const val MIN_SEGMENT_MS = 200L

    fun qualityScore(sharpness: Int, exposure: Int, stability: Int): Float =
        0.45f * sharpness.coerceIn(0, 100) +
            0.20f * exposure.coerceIn(0, 100) +
            0.35f * stability.coerceIn(0, 100)

    /**
     * 从项目对齐状态与当前片段构建规划输入：只包含仍在当前时间线启用、且具有可用音轨（或用户手动指定过偏移）的机位。
     * 无音轨且未手动指定偏移的机位（如演示数据无声视频）不进入机位建议。
     */
    fun plannerCameras(state: MulticamProjectState, clips: List<ClipEntity>): List<MulticamPlannerCamera> {
        if (state.cameras.isEmpty()) return emptyList()
        val byId = clips.associateBy { it.id }
        val labels = buildCameraLabels(state.cameras)
        return state.cameras.mapIndexedNotNull { index, cam ->
            val clip = byId[cam.clipId] ?: return@mapIndexedNotNull null
            if (!clip.includeInEdit) return@mapIndexedNotNull null
            val hasAudio = cam.audioAvailable || cam.source == MulticamAlignmentSource.MANUAL
            if (!hasAudio) return@mapIndexedNotNull null
            MulticamPlannerCamera(
                clipId = clip.id,
                label = labels[clip.id] ?: cam.contributorTag,
                contributorTag = cam.contributorTag,
                cameraIndex = index + 1,
                offsetMs = cam.offsetMs,
                clipDurationMs = clip.durationMs,
                trimStartMs = clip.trimStartMs,
                trimEndMs = clip.trimEndMs,
                confidence = cam.confidence,
                status = cam.status,
                source = cam.source,
                preference = cam.preference,
                qualityScore = qualityScore(clip.sharpnessScore, clip.exposureScore, clip.stabilityScore),
                userLocked = clip.userLocked,
                audioAvailable = hasAudio
            )
        }
    }

    /**
     * 生成多机位机位建议（不修改任何数据）。返回按全局时间升序、互不重叠的分段与空档 / 提示。
     */
    fun suggest(
        cameras: List<MulticamPlannerCamera>,
        anchorClipId: Long,
        pins: List<MulticamSegmentPin> = emptyList(),
        config: MulticamPlannerConfig = MulticamPlannerConfig(),
        maxSegments: Int = 32
    ): MulticamSuggestionResult {
        val warnings = ArrayList<String>()
        val usable = cameras.filter { it.isUsable && it.audioAvailable && it.coverageEndMs > it.coverageStartMs }
            .sortedBy { it.cameraIndex }
        val unusableCount = cameras.size - usable.size
        val enabled = usable.filter { it.preference != MulticamCameraPreference.DISABLED }
        val disabledCount = usable.size - enabled.size
        val hasLocked = usable.any { it.userLocked }

        if (usable.isEmpty()) {
            warnings.add("没有可用的对齐机位：请先执行「一键对齐」，或对无音轨 / 未对齐的机位手动输入偏移")
            return MulticamSuggestionResult(
                warnings = warnings,
                excludedCameraCount = cameras.size
            )
        }
        val byId = usable.associateBy { it.clipId }
        // 节目时间轴范围：以基准机位当前覆盖窗口为界（基准定义成片区间，避免为另一机位多出的零点几秒尾巴强行切一刀）；
        // 基准机位不在可用机位中时退化为启用机位覆盖并集。
        val anchorCam = usable.firstOrNull { it.clipId == anchorClipId }
        val programStartMs: Long
        val programEndMs: Long
        if (anchorCam != null && anchorCam.coverageEndMs > anchorCam.coverageStartMs) {
            programStartMs = anchorCam.coverageStartMs
            programEndMs = anchorCam.coverageEndMs
        } else {
            val enabledStarts = enabled.map { it.coverageStartMs }
            val enabledEnds = enabled.map { it.coverageEndMs }
            if (enabledStarts.isEmpty()) {
                warnings.add("基准机位不在可用机位中且没有启用的机位，无法生成机位建议")
                return MulticamSuggestionResult(
                    warnings = warnings,
                    usableCameraCount = 0,
                    excludedCameraCount = cameras.size,
                    hasLockedCameras = hasLocked
                )
            }
            programStartMs = enabledStarts.min()
            programEndMs = enabledEnds.max()
            warnings.add("基准机位不在可用机位中：机位建议时间轴已退化为启用机位的覆盖并集，建议重新对齐或更换基准")
        }
        val effectivePins = normalizePins(pins, byId, programStartMs, programEndMs, warnings)
        if (disabledCount > 0) {
            warnings.add("$disabledCount 个机位已设为「不参与」自动建议（手动指定这些机位的时间段仍会保留）")
        }
        if (unusableCount > 0) {
            warnings.add("$unusableCount 个机位因无可用音轨或未找到可靠对齐且未手动指定偏移，未参与机位建议")
        }
        val lowConf = usable.filter { it.status == MulticamAlignmentStatus.LOW_CONFIDENCE && it.source != MulticamAlignmentSource.MANUAL }
        if (lowConf.isNotEmpty()) {
            warnings.add(
                "机位「${lowConf.joinToString("、") { it.label }}」置信度偏低：已纳入建议，请先试听或手动微调偏移"
            )
        }
        if (hasLocked) {
            warnings.add("存在用户锁定（已锁定）的机位片段：仅生成参考建议；「同步切换到时间线」前需先解锁，避免覆盖手动选择")
        }
        if (enabled.isEmpty() && effectivePins.isEmpty()) {
            warnings.add("所有可用机位均已设为「不参与」，无法生成机位建议；可在机位列表中改回「自动 / 优先」")
            return MulticamSuggestionResult(
                warnings = warnings,
                usableCameraCount = 0,
                excludedCameraCount = cameras.size,
                hasLockedCameras = hasLocked,
                programStartMs = programStartMs,
                programEndMs = programEndMs
            )
        }

        // 1) 时间轴边界：基准窗口起止 + 启用机位覆盖起止（窗口内）+ 有效手动指定区间起止
        val boundaries = sortedSetOf(programStartMs, programEndMs)
        enabled.forEach {
            if (it.coverageStartMs > programStartMs && it.coverageStartMs < programEndMs) boundaries.add(it.coverageStartMs)
            if (it.coverageEndMs > programStartMs && it.coverageEndMs < programEndMs) boundaries.add(it.coverageEndMs)
        }
        effectivePins.forEach { boundaries.add(it.startMs); boundaries.add(it.endMs) }
        val sortedBounds = boundaries.filter { it in programStartMs..programEndMs }.sorted()
        val anchorCamera = anchorCam

        // 2) 逐区间选机（动作滞回 + 手动指定 + 优先机位）
        data class RawPiece(
            val startMs: Long,
            val endMs: Long,
            val camera: MulticamPlannerCamera,
            val manual: Boolean,
            val preferred: Boolean,
            val reason: String
        )

        val pieces = ArrayList<RawPiece>()
        val rawGaps = ArrayList<MulticamTimelineGap>()
        var currentCamera: MulticamPlannerCamera? = null
        for (i in 0 until sortedBounds.size - 1) {
            val s = sortedBounds[i]
            val e = sortedBounds[i + 1]
            if (e <= s) continue
            val available = enabled.filter { it.coverageStartMs <= s && it.coverageEndMs >= e }
            val pinCam = effectivePins.lastOrNull { it.startMs <= s && it.endMs >= e }?.let { byId[it.clipId] }
            if (pinCam != null) {
                pieces.add(RawPiece(s, e, pinCam, manual = true, preferred = pinCam.preference == MulticamCameraPreference.PREFERRED, reason = "手动选择机位"))
                currentCamera = pinCam
                continue
            }
            if (available.isEmpty()) {
                if (rawGaps.isNotEmpty() && rawGaps.last().endMs == s) {
                    val last = rawGaps.removeAt(rawGaps.size - 1)
                    rawGaps.add(last.copy(endMs = e))
                } else {
                    rawGaps.add(MulticamTimelineGap(s, e, "该时段没有启用且已对齐的机位覆盖（机位可能被设为「不参与」或未对齐）"))
                }
                currentCamera = null
                continue
            }
            val current = currentCamera?.takeIf { c -> available.any { it.clipId == c.clipId } }
            val preferred = available.filter { it.preference == MulticamCameraPreference.PREFERRED }
            val chosen: MulticamPlannerCamera
            val isPreferred: Boolean
            val reason: String
            if (preferred.isNotEmpty()) {
                chosen = if (current != null && current.preference == MulticamCameraPreference.PREFERRED) {
                    current
                } else {
                    bestByScore(preferred, anchorClipId, config)
                }
                isPreferred = true
                reason = if (current != null && current.clipId == chosen.clipId) {
                    "延续用户优先机位"
                } else {
                    "用户优先机位（${chosen.label}）"
                }
            } else {
                isPreferred = false
                val best = bestByScore(available, anchorClipId, config)
                if (current == null) {
                    chosen = best
                    reason = when {
                        currentCamera != null -> "上一机位已不再覆盖，自动续接「${best.label}」"
                        best.clipId == anchorClipId -> "开场默认基准机位"
                        else -> "开场综合分最高机位（${fmtScore(scoreOf(best, anchorClipId, config))}）"
                    }
                } else if (scoreOf(best, anchorClipId, config) > scoreOf(current, anchorClipId, config) + config.switchMargin) {
                    chosen = best
                    reason = String.format(
                        Locale.US,
                        "综合分更高：%s %.1f > %s %.1f + 滞回 %.0f",
                        best.label,
                        scoreOf(best, anchorClipId, config),
                        current.label,
                        scoreOf(current, anchorClipId, config),
                        config.switchMargin
                    )
                } else {
                    chosen = current
                    reason = if (current.clipId == anchorClipId) "延续基准机位（挑战机位优势未超过切换滞回）" else "延续当前机位（挑战机位优势未超过切换滞回）"
                }
            }
            pieces.add(RawPiece(s, e, chosen, manual = false, preferred = isPreferred, reason = reason))
            currentCamera = chosen
        }

        // 3) 合并同机位相邻段 + 短段吸收（手动 / 优先机位不被吸收）
        data class SegData(
            var startMs: Long,
            var endMs: Long,
            val camera: MulticamPlannerCamera,
            var manual: Boolean,
            var preferred: Boolean,
            var reason: String
        )

        val segs = ArrayList<SegData>()
        for (p in pieces) {
            val last = segs.lastOrNull()
            if (last != null && last.camera.clipId == p.camera.clipId) {
                last.endMs = p.endMs
                if (p.manual) {
                    last.manual = true
                    last.reason = p.reason
                }
                if (p.preferred) last.preferred = true
                continue
            }
            if (last != null && !p.manual && !p.preferred && p.endMs - p.startMs < config.minSegmentMs) {
                // 新段太短且不是手动 / 优先机位：若上一机位仍覆盖本时段，则并入上一机位
                val lastCam = last.camera
                if (lastCam.coverageStartMs <= p.startMs && lastCam.coverageEndMs >= p.endMs) {
                    last.endMs = p.endMs
                    continue
                }
            }
            segs.add(SegData(p.startMs, p.endMs, p.camera, p.manual, p.preferred, p.reason))
        }
        // A-B-A：中间短段（非手动 / 非优先）并入两侧相同的机位
        var mergedAny = true
        while (mergedAny) {
            mergedAny = false
            var i = 1
            while (i < segs.size - 1) {
                val mid = segs[i]
                val prev = segs[i - 1]
                val next = segs[i + 1]
                if (!mid.manual && !mid.preferred &&
                    mid.endMs - mid.startMs < config.minSegmentMs &&
                    prev.camera.clipId == next.camera.clipId &&
                    prev.camera.coverageStartMs <= mid.startMs && prev.camera.coverageEndMs >= mid.endMs
                ) {
                    prev.endMs = next.endMs
                    prev.manual = prev.manual || next.manual
                    prev.preferred = prev.preferred || next.preferred
                    segs.removeAt(i + 1)
                    segs.removeAt(i)
                    mergedAny = true
                    break
                }
                i++
            }
        }
        // 相邻同机位再次合并
        run {
            var i = 1
            while (i < segs.size) {
                if (segs[i].camera.clipId == segs[i - 1].camera.clipId) {
                    segs[i - 1].endMs = segs[i].endMs
                    segs[i - 1].manual = segs[i - 1].manual || segs[i].manual
                    segs[i - 1].preferred = segs[i - 1].preferred || segs[i].preferred
                    segs.removeAt(i)
                } else {
                    i++
                }
            }
        }
        // 段落数上限：优先合并最短的非手动 / 非优先段
        while (segs.size > maxSegments.coerceAtLeast(1)) {
            var victim = -1
            var victimDur = Long.MAX_VALUE
            for (i in segs.indices) {
                val s = segs[i]
                if (s.manual || s.preferred) continue
                val d = s.endMs - s.startMs
                if (d < victimDur) {
                    victimDur = d
                    victim = i
                }
            }
            if (victim < 0) break
            val target = segs[victim]
            if (victim > 0 && segs[victim - 1].camera.coverageStartMs <= target.startMs && segs[victim - 1].camera.coverageEndMs >= target.endMs) {
                segs[victim - 1].endMs = target.endMs
                segs.removeAt(victim)
            } else if (victim < segs.size - 1 && segs[victim + 1].camera.coverageStartMs <= target.startMs && segs[victim + 1].camera.coverageEndMs >= target.endMs) {
                segs[victim + 1].startMs = target.startMs
                segs.removeAt(victim)
            } else {
                break
            }
        }

        // 4) 输出建议分段（原片源时间范围 = 全局时间 - 偏移，夹取到裁剪窗口内）
        val out = ArrayList<MulticamCutSegment>(segs.size)
        for (s in segs) {
            val cam = s.camera
            val srcStart = (s.startMs - cam.offsetMs).coerceIn(cam.trimWindowStartMs, cam.trimWindowEndMs)
            val srcEnd = (s.endMs - cam.offsetMs).coerceIn(cam.trimWindowStartMs, cam.trimWindowEndMs)
            if (srcEnd - srcStart < MIN_SEGMENT_MS) continue
            val lowConf = cam.source != MulticamAlignmentSource.MANUAL && cam.status == MulticamAlignmentStatus.LOW_CONFIDENCE
            val reasonText = buildString {
                append(s.reason)
                if (lowConf) append("；置信度偏低 ${String.format(Locale.US, "%.2f", cam.confidence)}，仅作参考")
            }
            out.add(
                MulticamCutSegment(
                    startMs = s.startMs,
                    endMs = s.endMs,
                    clipId = cam.clipId,
                    cameraIndex = cam.cameraIndex,
                    cameraLabel = cam.label,
                    sourceStartMs = srcStart,
                    sourceEndMs = srcEnd,
                    reason = reasonText,
                    isManualChoice = s.manual,
                    isLowConfidence = lowConf,
                    isPreferred = s.preferred,
                    confidence = cam.confidence
                )
            )
        }
        if (out.isEmpty()) {
            warnings.add("可用机位覆盖时长不足 200ms，未生成有效机位建议")
        }

        // 5) 空档整理（合并相邻空档，并汇总提示）
        val gaps = ArrayList<MulticamTimelineGap>()
        for (g in rawGaps) {
            if (g.endMs <= g.startMs) continue
            val last = gaps.lastOrNull()
            if (last != null && last.endMs == g.startMs) {
                gaps[gaps.size - 1] = last.copy(endMs = g.endMs)
            } else {
                gaps.add(g)
            }
        }
        if (gaps.isNotEmpty()) {
            val gapMs = gaps.sumOf { it.durationMs }
            warnings.add(
                String.format(
                    Locale.US,
                    "存在 %d 处空档（共 %.1fs）：该时段没有启用且已对齐的机位覆盖，同步切换会跳过空档",
                    gaps.size,
                    gapMs / 1000.0
                )
            )
        }
        if (effectivePins.isNotEmpty()) {
            warnings.add("已按 ${effectivePins.size} 处手动指定机位覆盖自动建议（手动选择优先）")
        }
        val coveredMs = out.sumOf { it.durationMs }
        if (anchorCamera == null && anchorClipId != 0L) {
            warnings.add("基准机位不在当前可用机位中，建议检查对齐结果是否已过期")
        }
        return MulticamSuggestionResult(
            segments = out,
            gaps = gaps,
            warnings = warnings,
            usableCameraCount = enabled.size,
            excludedCameraCount = cameras.size - enabled.size,
            hasLockedCameras = hasLocked,
            coveredMs = coveredMs,
            programStartMs = programStartMs,
            programEndMs = programEndMs
        )
    }

    /**
     * 把「同步切换」建议改写为时间线操作（纯逻辑，不落库）：
     * - 参与机位（[participatingClipIds] + 建议引用到的机位）原片段全部停用（includeInEdit=false，保留数据供撤销）；
     * - 建议序列按顺序生成新的分段片段（id=0，每段沿用来源机位的文件与编辑字段，但按 1.0x 原速、无转场、无配音重建裁剪区间）；
     * - 原时间线上位于最早参与机位之前 / 之后的其它片段保持相对顺序（之前的前置，之后的顺延到多机位序列之后）。
     *
     * 返回 null 表示没有可应用的分段。
     */
    fun buildTimelineRewrite(
        allClips: List<ClipEntity>,
        segments: List<MulticamCutSegment>,
        participatingClipIds: Set<Long>,
        anchorClipId: Long
    ): MulticamTimelineRewrite? {
        if (allClips.isEmpty() || segments.isEmpty()) return null
        val byId = allClips.associateBy { it.id }
        val validSegments = segments.sortedBy { it.startMs }.filter { seg ->
            byId[seg.clipId] != null && seg.endMs > seg.startMs && seg.sourceEndMs - seg.sourceStartMs >= MIN_SEGMENT_MS
        }
        if (validSegments.isEmpty()) return null
        val effectiveParticipating = participatingClipIds + validSegments.map { it.clipId }
        val participating = allClips.filter { it.id in effectiveParticipating }.sortedBy { it.timelineOrder }
        val others = allClips.filter { it.id !in effectiveParticipating }.sortedBy { it.timelineOrder }
        val baseOrder = participating.minOfOrNull { it.timelineOrder } ?: Int.MAX_VALUE
        val before = others.filter { it.timelineOrder < baseOrder }
        val after = others.filter { it.timelineOrder >= baseOrder }
        val preservedOtherCount = others.count { it.includeInEdit }

        val updated = ArrayList<ClipEntity>(allClips.size)
        var order = 0
        before.forEach { c ->
            updated.add(if (c.timelineOrder != order) c.copy(timelineOrder = order) else c)
            order++
        }
        val inserts = ArrayList<MulticamRewriteInsert>(validSegments.size)
        validSegments.forEachIndexed { index, seg ->
            val src = byId.getValue(seg.clipId)
            val safeStart = seg.sourceStartMs.coerceIn(0L, (src.durationMs - MIN_SEGMENT_MS).coerceAtLeast(0L))
            val safeEnd = seg.sourceEndMs.coerceIn((safeStart + MIN_SEGMENT_MS).coerceAtMost(src.durationMs), src.durationMs)
            val newClip = src.copy(
                id = 0L,
                timelineOrder = order,
                trimStartMs = safeStart,
                trimEndMs = safeEnd,
                speed = 1.0f,
                transitionType = "NONE",
                voiceoverText = "",
                voiceoverPath = "",
                includeInEdit = true,
                userLocked = false,
                selectionReason = "多机位同步切换 · 第${index + 1}段 · ${seg.cameraLabel} · ${seg.reason}"
            )
            inserts.add(MulticamRewriteInsert(sourceClipId = src.id, segmentIndex = index, clip = newClip))
            order++
        }
        participating.forEach { c ->
            updated.add(
                c.copy(
                    timelineOrder = order,
                    includeInEdit = false,
                    selectionReason = "多机位同步切换：已由分段机位替代（可撤销）"
                )
            )
            order++
        }
        after.forEach { c ->
            updated.add(if (c.timelineOrder != order) c.copy(timelineOrder = order) else c)
            order++
        }
        return MulticamTimelineRewrite(
            updatedExisting = updated,
            inserts = inserts,
            deactivatedCount = participating.count { it.includeInEdit },
            preservedOtherCount = preservedOtherCount
        )
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    private fun scoreOf(cam: MulticamPlannerCamera, anchorClipId: Long, config: MulticamPlannerConfig): Float =
        cam.qualityScore + if (cam.clipId == anchorClipId) config.anchorBonus else 0f

    private fun bestByScore(
        list: List<MulticamPlannerCamera>,
        anchorClipId: Long,
        config: MulticamPlannerConfig
    ): MulticamPlannerCamera = list.sortedWith(
        compareByDescending<MulticamPlannerCamera> { scoreOf(it, anchorClipId, config) }
            .thenBy { it.cameraIndex }
            .thenBy { it.clipId }
    ).first()

    private fun fmtScore(v: Float): String = String.format(Locale.US, "%.1f", v)

    /**
     * 归一化手动指定区间：引用不存在的机位则丢弃；夹取到该机位实际覆盖范围与基准节目窗口 [programStartMs, programEndMs] 的交集；
     * 按开始时间排序并保证互不重叠（后者覆盖前者）。
     */
    private fun normalizePins(
        pins: List<MulticamSegmentPin>,
        byId: Map<Long, MulticamPlannerCamera>,
        programStartMs: Long,
        programEndMs: Long,
        warnings: MutableList<String>
    ): List<MulticamSegmentPin> {
        if (pins.isEmpty()) return emptyList()
        val clipped = ArrayList<MulticamSegmentPin>()
        var dropped = 0
        pins.forEach { pin ->
            val cam = byId[pin.clipId]
            if (cam == null || pin.endMs <= pin.startMs) {
                dropped++
                return@forEach
            }
            val s = max(max(pin.startMs, cam.coverageStartMs), programStartMs)
            val e = min(min(pin.endMs, cam.coverageEndMs), programEndMs)
            if (e <= s) {
                dropped++
            } else {
                clipped.add(MulticamSegmentPin(s, e, pin.clipId))
            }
        }
        if (dropped > 0) {
            warnings.add("$dropped 处手动指定机位区间已失效（机位不在当前可用范围或区间被裁剪为空），已忽略")
        }
        if (clipped.isEmpty()) return emptyList()
        // 后加入的优先：按原顺序逐个应用，重叠部分以较晚者为准
        val result = ArrayList<MulticamSegmentPin>()
        for (pin in clipped) {
            val next = ArrayList<MulticamSegmentPin>()
            for (existing in result) {
                if (existing.endMs <= pin.startMs || existing.startMs >= pin.endMs) {
                    next.add(existing)
                } else {
                    if (existing.startMs < pin.startMs) next.add(existing.copy(endMs = pin.startMs))
                    if (existing.endMs > pin.endMs) next.add(existing.copy(startMs = pin.endMs))
                }
            }
            next.add(pin)
            result.clear()
            result.addAll(next.sortedBy { it.startMs })
        }
        return result
    }
}
