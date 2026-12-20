package com.cuelens.app.perspective

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.multicam.MulticamCodec
import com.cuelens.app.travelogue.TravelogueEngineInfo
import kotlin.math.max
import kotlin.math.min

/**
 * 一旅多剪 · 同行多视角共创 —— 纯 Kotlin 确定性编排器。
 *
 * 能力：
 * 1) `summarizeContributors`：排除 `ROUTE_INTERSTITIAL` 过场片段，按成员标签汇总真实统计；
 * 2) `planForProject`：成员 ≥ 2 时为前 3 位成员生成「主视角版」（主线 + 伙伴 B-Roll 穿插）
 *    以及 1 套「全员双视角反差版」（优先使用 `multicamAlignJson` 对齐时刻，否则按拍摄/时间线顺序交替）；
 * 3) `planFocusToolAdjustment`：供 AI 剪辑师 `timeline_focus_contributor` 工具确定性调用；
 * 4) 始终保护 `userLocked == true` 片段不被移出，且绝不伪造口述或未核对事实。
 */
object PerspectivePlanner {

    fun summarizeContributors(clips: List<ClipEntity>): List<ContributorSummary> {
        val mainClips = clips.filter { it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
        if (mainClips.isEmpty()) return emptyList()
        return mainClips
            .groupBy { PerspectiveEngineInfo.normalizeTag(it.contributorTag) }
            .entries
            .map { (tag, group) ->
                val totalDur = group.sumOf { effectiveSpanMs(it) }
                val avgQ = group.map { qualityScoreOf(it) }.average().toInt()
                val quote = group
                    .mapNotNull { it.voiceNote.trim().takeIf { s -> s.isNotBlank() } }
                    .firstOrNull()
                    ?.take(20)
                    .orEmpty()
                ContributorSummary(
                    tag = tag,
                    clipCount = group.size,
                    includedCount = group.count { it.includeInEdit },
                    totalDurationMs = totalDur,
                    voiceNoteCount = group.count { it.voiceNote.isNotBlank() },
                    avgQualityScore = avgQ,
                    sampleQuote = quote
                )
            }
            .sortedWith(compareByDescending<ContributorSummary> { it.clipCount }.thenByDescending { it.voiceNoteCount }.thenBy { it.tag })
    }

    fun planForProject(
        projectTitle: String,
        clips: List<ClipEntity>,
        facts: List<FactCheckEntity>,
        multicamAlignJson: String = ""
    ): PerspectivePlanSet {
        val mainClips = clips
            .filter { it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedWith(compareBy({ it.timelineOrder }, { it.capturedAt }, { it.id }))
        val contributors = summarizeContributors(mainClips)

        if (contributors.size < 2) {
            return PerspectivePlanSet(
                contributors = contributors,
                plans = emptyList(),
                recommendedRoleKey = null,
                message = "当前仅识别到 ${contributors.size} 位拍摄成员，需要至少 2 位成员标签才能衍生同行多视角版本。可先在下方为片段分配成员或一键分双机位组。"
            )
        }

        val verifiedFacts = facts.filter {
            val st = FactConflictState.fromNameSafe(it.conflictState)
            FactConflictEngine.isEffectivelyVerified(it.verified, st)
        }
        val focusMembers = contributors.take(PerspectiveEngineInfo.MAX_FOCUS_MEMBERS)
        val plans = mutableListOf<PerspectiveVersionPlan>()

        focusMembers.forEachIndexed { idx, summary ->
            val primary = mainClips.filter { PerspectiveEngineInfo.normalizeTag(it.contributorTag) == summary.tag }
            val others = mainClips.filter { PerspectiveEngineInfo.normalizeTag(it.contributorTag) != summary.tag }
            val maxBroll = max(1, primary.size / 2)
            val brollPicked = others
                .sortedWith(compareByDescending<ClipEntity> { qualityScoreOf(it) }.thenByDescending { it.voiceNote.isBlank() })
                .take(maxBroll)
            val brollIds = brollPicked.map { it.id }.toSet()

            // 把主线与补位 B-Roll 自然交错排布
            val sequence = mutableListOf<Pair<ClipEntity, Boolean>>()
            var brollIdx = 0
            primary.forEachIndexed { pIdx, pClip ->
                sequence.add(pClip to true)
                if (brollIdx < brollPicked.size && (pIdx % 2 == 0 || pIdx == primary.lastIndex)) {
                    sequence.add(brollPicked[brollIdx] to false)
                    brollIdx++
                }
            }
            while (brollIdx < brollPicked.size) {
                sequence.add(brollPicked[brollIdx] to false)
                brollIdx++
            }
            val selectedIds = sequence.map { it.first.id }.toSet()

            val decisions = mutableListOf<PerspectiveClipDecision>()
            var order = 0
            var totalMs = 0L
            sequence.forEach { (clip, isPrimary) ->
                val range = if (isPrimary) {
                    fullEffectiveRange(clip)
                } else {
                    brollTrimRange(clip)
                }
                val partnerTag = PerspectiveEngineInfo.normalizeTag(clip.contributorTag)
                val reason = if (isPrimary) {
                    "${PerspectiveEngineInfo.REASON_PREFIX} ${summary.tag}主视角主线"
                } else {
                    "${PerspectiveEngineInfo.REASON_PREFIX} $partnerTag 空镜/反应补位"
                }
                decisions.add(
                    PerspectiveClipDecision(
                        clipId = clip.id,
                        included = true,
                        timelineOrder = order++,
                        trimStartMs = range.first,
                        trimEndMs = range.second,
                        speed = 1.0f,
                        transition = if (isPrimary) ClipTransition.NONE.name else ClipTransition.CROSS_DISSOLVE.name,
                        selectionReason = reason
                    )
                )
                totalMs += (range.second - range.first).coerceAtLeast(400L)
            }
            // 未选中片段：如 userLocked 则强制保留并放在末尾
            mainClips.filter { it.id !in selectedIds }.forEach { clip ->
                val range = fullEffectiveRange(clip)
                val keep = clip.userLocked
                decisions.add(
                    PerspectiveClipDecision(
                        clipId = clip.id,
                        included = keep,
                        timelineOrder = order++,
                        trimStartMs = range.first,
                        trimEndMs = range.second,
                        speed = clip.speed,
                        transition = clip.transitionType,
                        selectionReason = if (keep) {
                            "${PerspectiveEngineInfo.REASON_PREFIX} 保留用户锁定片段"
                        } else {
                            "${PerspectiveEngineInfo.REASON_PREFIX} 非当前主视角，暂留库中"
                        }
                    )
                )
                if (keep) totalMs += (range.second - range.first).coerceAtLeast(400L)
            }

            val bullets = buildList {
                add("主视角：${summary.tag}（主线 ${primary.size} 段，穿插伙伴补位 ${brollPicked.size} 段）")
                if (summary.sampleQuote.isNotBlank()) add("代表口述：“${summary.sampleQuote}”")
                if (verifiedFacts.isNotEmpty()) {
                    add("仅引用已核对事实：${verifiedFacts.take(2).joinToString("、") { it.valueText }}")
                } else {
                    add("当前无已核对事实，依据文案不编造店名或价格")
                }
                val lockedCount = mainClips.count { it.userLocked && it.id !in selectedIds }
                if (lockedCount > 0) add("已保护用户锁定片段 $lockedCount 段不被移出")
            }

            val style = when (idx % 3) {
                0 -> NarrativeStyle.GUIDE
                1 -> NarrativeStyle.HUMOR
                else -> NarrativeStyle.DIARY
            }
            val lut = when (idx % 3) {
                0 -> ColorLutPreset.CAFE_WARM
                1 -> ColorLutPreset.FILM_DAILY
                else -> ColorLutPreset.CLEAN_PORTRAIT
            }
            val bgm = when (idx % 3) {
                0 -> BgmTrack.CAFE_LOFI
                1 -> BgmTrack.CAMPUS_UPBEAT
                else -> BgmTrack.CITY_CHILL
            }
            plans.add(
                PerspectiveVersionPlan(
                    roleKey = PerspectiveEngineInfo.focusRoleKey(summary.tag),
                    versionName = "${summary.tag}视角版".take(16),
                    mode = PerspectiveMode.FOCUS_MEMBER,
                    focusContributor = summary.tag,
                    narrativeStyle = style,
                    bgmTrack = bgm,
                    colorLut = lut,
                    totalDurationMs = totalMs,
                    decisions = decisions,
                    basisSummary = buildString {
                        append("【${PerspectiveEngineInfo.ENGINE_LABEL}】")
                        if (projectTitle.isNotBlank()) append("「$projectTitle」")
                        append("\n")
                        bullets.forEach { append("• ").append(it).append("\n") }
                    }.trim(),
                    evidenceBullets = bullets
                )
            )
        }

        // 双视角反差版（优先按 multicamAlignJson 对齐偏移排序，否则按时间/顺序交替）
        val contrastPlan = buildContrastPlan(projectTitle, mainClips, contributors, verifiedFacts, multicamAlignJson)
        plans.add(contrastPlan)

        val recommended = plans.firstOrNull()?.roleKey
        return PerspectivePlanSet(
            contributors = contributors,
            plans = plans,
            recommendedRoleKey = recommended,
            message = "已按 ${contributors.size} 位成员规划 ${plans.size} 个视角版本（含「双视角反差版」），可在 A/B 对比中并排预览"
        )
    }

    /** 供 AI 剪辑师工具 `timeline_focus_contributor` 调用的确定性重排与权重方案。 */
    fun planFocusToolAdjustment(
        clips: List<ClipEntity>,
        targetContributor: String,
        includeCompanionBroll: Boolean = true
    ): List<PerspectiveClipDecision> {
        val target = PerspectiveEngineInfo.normalizeTag(targetContributor)
        val mainClips = clips
            .filter { it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedWith(compareBy({ it.timelineOrder }, { it.capturedAt }, { it.id }))
        val primary = mainClips.filter { PerspectiveEngineInfo.normalizeTag(it.contributorTag) == target }
        val others = mainClips.filter { PerspectiveEngineInfo.normalizeTag(it.contributorTag) != target }
        val broll = if (includeCompanionBroll) {
            others.sortedByDescending { qualityScoreOf(it) }.take(max(1, primary.size / 2))
        } else {
            emptyList()
        }
        val brollIds = broll.map { it.id }.toSet()

        val result = mutableListOf<PerspectiveClipDecision>()
        var order = 0
        primary.forEach { clip ->
            val r = fullEffectiveRange(clip)
            result.add(
                PerspectiveClipDecision(
                    clipId = clip.id,
                    included = true,
                    timelineOrder = order++,
                    trimStartMs = r.first,
                    trimEndMs = r.second,
                    speed = clip.speed,
                    transition = clip.transitionType,
                    selectionReason = "${PerspectiveEngineInfo.REASON_PREFIX} 工具调权保留 $target 主视角"
                )
            )
        }
        broll.forEach { clip ->
            val r = brollTrimRange(clip)
            result.add(
                PerspectiveClipDecision(
                    clipId = clip.id,
                    included = true,
                    timelineOrder = order++,
                    trimStartMs = r.first,
                    trimEndMs = r.second,
                    speed = clip.speed,
                    transition = ClipTransition.CROSS_DISSOLVE.name,
                    selectionReason = "${PerspectiveEngineInfo.REASON_PREFIX} 工具调权补位 ${PerspectiveEngineInfo.normalizeTag(clip.contributorTag)}"
                )
            )
        }
        others.filter { it.id !in brollIds }.forEach { clip ->
            val r = fullEffectiveRange(clip)
            result.add(
                PerspectiveClipDecision(
                    clipId = clip.id,
                    included = clip.userLocked,
                    timelineOrder = order++,
                    trimStartMs = r.first,
                    trimEndMs = r.second,
                    speed = clip.speed,
                    transition = clip.transitionType,
                    selectionReason = if (clip.userLocked) {
                        "${PerspectiveEngineInfo.REASON_PREFIX} 保留用户锁定片段"
                    } else {
                        "${PerspectiveEngineInfo.REASON_PREFIX} 调权后暂移出"
                    }
                )
            )
        }
        return result
    }

    private fun buildContrastPlan(
        projectTitle: String,
        mainClips: List<ClipEntity>,
        contributors: List<ContributorSummary>,
        verifiedFacts: List<FactCheckEntity>,
        multicamAlignJson: String
    ): PerspectiveVersionPlan {
        val multicamOffsets = runCatching {
            MulticamCodec.decode(multicamAlignJson).cameras.associate { it.clipId to it.offsetMs }
        }.getOrDefault(emptyMap())
        val usedMulticam = multicamOffsets.size >= 2

        val orderedForContrast: List<ClipEntity> = if (usedMulticam) {
            mainClips.sortedWith(compareBy<ClipEntity> { multicamOffsets[it.id] ?: Long.MAX_VALUE }.thenBy { it.timelineOrder })
        } else {
            val buckets = mainClips
                .groupBy { PerspectiveEngineInfo.normalizeTag(it.contributorTag) }
                .values
                .map { it.toMutableList() }
            val interleaved = mutableListOf<ClipEntity>()
            while (buckets.any { it.isNotEmpty() }) {
                buckets.forEach { bucket ->
                    if (bucket.isNotEmpty()) interleaved.add(bucket.removeAt(0))
                }
            }
            interleaved
        }

        val decisions = mutableListOf<PerspectiveClipDecision>()
        var totalMs = 0L
        orderedForContrast.forEachIndexed { idx, clip ->
            val tag = PerspectiveEngineInfo.normalizeTag(clip.contributorTag)
            val range = fullEffectiveRange(clip)
            val otherTag = contributors.firstOrNull { it.tag != tag }?.tag ?: "伙伴"
            decisions.add(
                PerspectiveClipDecision(
                    clipId = clip.id,
                    included = true,
                    timelineOrder = idx,
                    trimStartMs = range.first,
                    trimEndMs = range.second,
                    speed = 1.0f,
                    transition = if (idx > 0) ClipTransition.CROSS_DISSOLVE.name else ClipTransition.NONE.name,
                    selectionReason = "${PerspectiveEngineInfo.CONTRAST_REASON_PREFIX} $tag 与 $otherTag 交替对照"
                )
            )
            totalMs += (range.second - range.first).coerceAtLeast(400L)
        }

        val bullets = buildList {
            add("参与成员：${contributors.joinToString(" / ") { "${it.tag}(${it.clipCount}段)" }}")
            add(
                if (usedMulticam) {
                    "排序依据：复用多机位音频对齐偏移（${multicamOffsets.size} 段已对齐）交替呈现"
                } else {
                    "排序依据：按成员分桶交替穿插（未启用多机位音频对齐）"
                }
            )
            if (verifiedFacts.isNotEmpty()) {
                add("已核对事实：${verifiedFacts.take(2).joinToString("、") { it.valueText }}")
            }
        }

        return PerspectiveVersionPlan(
            roleKey = PerspectiveEngineInfo.CONTRAST_ROLE_KEY,
            versionName = "双视角反差版",
            mode = PerspectiveMode.DUAL_CONTRAST,
            focusContributor = contributors.take(2).joinToString("+") { it.tag },
            narrativeStyle = NarrativeStyle.HUMOR,
            bgmTrack = BgmTrack.CAMPUS_UPBEAT,
            colorLut = ColorLutPreset.FILM_DAILY,
            totalDurationMs = totalMs,
            decisions = decisions,
            basisSummary = buildString {
                append("【${PerspectiveEngineInfo.ENGINE_LABEL}】")
                if (projectTitle.isNotBlank()) append("「$projectTitle」")
                append("\n")
                bullets.forEach { append("• ").append(it).append("\n") }
            }.trim(),
            evidenceBullets = bullets
        )
    }

    private fun qualityScoreOf(clip: ClipEntity): Int =
        (clip.sharpnessScore + clip.exposureScore + clip.stabilityScore) / 3

    private fun effectiveSpanMs(clip: ClipEntity): Long {
        val (s, e) = fullEffectiveRange(clip)
        return (e - s).coerceAtLeast(400L)
    }

    private fun fullEffectiveRange(clip: ClipEntity): Pair<Long, Long> {
        val start = clip.trimStartMs.coerceIn(0L, clip.durationMs.coerceAtLeast(0L))
        val end = (if (clip.trimEndMs > start) clip.trimEndMs else clip.durationMs).coerceAtLeast(start + 400L)
            .coerceAtMost(max(clip.durationMs, start + 400L))
        return start to end
    }

    private fun brollTrimRange(clip: ClipEntity): Pair<Long, Long> {
        val (start, end) = fullEffectiveRange(clip)
        val span = end - start
        val target = min(span, 3_200L).coerceAtLeast(min(span, 2_200L))
        return start to (start + target).coerceAtMost(end)
    }
}
