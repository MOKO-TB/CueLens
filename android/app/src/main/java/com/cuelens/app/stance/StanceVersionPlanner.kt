package com.cuelens.app.stance

import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ShotType
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * 口述立场驱动的多版本自动衍生规划器 —— 纯 Kotlin、离线、确定性（同一输入 + 同一 seed 必得同一输出）。
 *
 * 在现有 [com.cuelens.app.model.NarrativeStyle]（GUIDE / DIARY / HUMOR）与一材多剪
 * [com.cuelens.app.model.AudiencePreset] 预设之上，一次规划 3 个叙事版本草稿：
 * - GUIDE_SEED（种草攻略版 / 实测攻略版 / 实用攻略版 / 避坑攻略版）：正向评价与已核对事实前置，负向为主且无事实的片段不采用；
 * - HONEST_ROAST（真实吐槽版 / 轻松吐槽版）：负向评价与反转片段前置，正向片段作「期望反差」；无负向证据时不编造槽点；
 * - HEALING_DIARY（治愈日记版 / 随拍日记版 / 真实日记版）：按原始时间线顺序完整保留可用片段，不改速、不强裁。
 *
 * 规划只产出「绝对编辑指令」（入选 / 顺序 / 裁剪 / 变速 / 转场 / 选段依据），不改写口述、字幕、配音文案；
 * 用户锁定片段保持原裁剪 / 变速 / 转场；每个版本附依据摘要（引用了哪些口述评价与已核对事实、剪掉原因、口径提示）。
 */
object StanceVersionPlanner {

    const val ENGINE_LABEL = "[端侧立场衍生规则 v1]"
    const val SOURCE_LOCAL_LABEL = "端侧规则（离线）"
    const val REASON_PREFIX = "[立场衍生]"
    const val MAX_EVALUATIONS_IN_BASIS = 6
    const val MAX_FACTS_IN_BASIS = 5
    const val MAX_SELECTION_NOTES = 6

    const val GUIDE_TRIM_TRIGGER_MS = 4500L
    const val GUIDE_TRIM_TARGET_MS = 4000L
    const val GUIDE_SPEED_SPAN_MS = 2500L
    const val GUIDE_SPEED = 1.15f

    const val ROAST_TRIM_TRIGGER_MS = 3500L
    const val ROAST_TRIM_TARGET_MS = 3000L
    const val ROAST_SPEED_SPAN_MS = 1500L
    const val ROAST_SPEED = 1.25f

    const val DIARY_SPEED = 1.0f

    // ---------------------------------------------------------------------
    // 入口
    // ---------------------------------------------------------------------

    /** 一键规划 3 个叙事版本草稿。空素材时返回 plans 为空的结果（不抛异常）。 */
    fun plan(input: StancePlannerInput): StanceVersionPlanSet {
        val clips = input.clips
            .filter { it.durationMs > 0L }
            .sortedWith(compareBy({ it.orderIndex }, { it.clipId }))
        val report = StanceExtractor.extract(StanceInput(clips = clips, facts = input.facts))
        if (clips.isEmpty()) {
            return StanceVersionPlanSet(
                report = report,
                plans = emptyList(),
                recommendedRole = StanceVersionRole.HEALING_DIARY,
                recommendedReason = "当前时间线没有可用片段，无法衍生版本",
                seed = input.seed.coerceAtLeast(0)
            )
        }
        val seed = input.seed.coerceAtLeast(0)
        val indexOf = clips.withIndex().associate { (i, c) -> c.clipId to (i + 1) }
        val guide = planGuide(clips, report, indexOf, seed)
        val roast = planRoast(clips, report, indexOf, seed)
        val diary = planDiary(clips, report, indexOf, seed)
        val (recommended, reason) = recommend(report.stance)
        return StanceVersionPlanSet(
            report = report,
            plans = listOf(guide, roast, diary),
            recommendedRole = recommended,
            recommendedReason = reason,
            seed = seed
        )
    }

    /** 版本名按数据调整（诚实命名，避免在负向数据上硬叫「种草」或在正向数据上硬叫「吐槽」）。 */
    fun nameFor(role: StanceVersionRole, stance: UserStance): String = when (role) {
        StanceVersionRole.GUIDE_SEED -> when (stance) {
            UserStance.RECOMMEND, UserStance.LEAN_RECOMMEND -> "种草攻略版"
            UserStance.MIXED -> "实测攻略版"
            UserStance.NEUTRAL -> "实用攻略版"
            UserStance.LEAN_AVOID, UserStance.AVOID -> "避坑攻略版"
        }
        StanceVersionRole.HONEST_ROAST -> when (stance) {
            UserStance.MIXED, UserStance.LEAN_AVOID, UserStance.AVOID -> "真实吐槽版"
            UserStance.RECOMMEND, UserStance.LEAN_RECOMMEND, UserStance.NEUTRAL -> "轻松吐槽版"
        }
        StanceVersionRole.HEALING_DIARY -> when (stance) {
            UserStance.RECOMMEND, UserStance.LEAN_RECOMMEND -> "治愈日记版"
            UserStance.MIXED, UserStance.NEUTRAL -> "随拍日记版"
            UserStance.LEAN_AVOID, UserStance.AVOID -> "真实日记版"
        }
    }

    /** 默认应用哪个版本（由立场决定）。 */
    fun recommend(stance: UserStance): Pair<StanceVersionRole, String> = when (stance) {
        UserStance.RECOMMEND, UserStance.LEAN_RECOMMEND ->
            StanceVersionRole.GUIDE_SEED to "立场推断为「${stance.label}」：优先应用种草 / 攻略视角"
        UserStance.MIXED ->
            StanceVersionRole.HONEST_ROAST to "立场推断为「${stance.label}」：优先应用真实吐槽视角，同时保留实测攻略版呈现正向亮点"
        UserStance.NEUTRAL ->
            StanceVersionRole.HEALING_DIARY to "立场推断为「${stance.label}」：优先应用按时间顺序完整保留的日记视角，不做推荐或劝退包装"
        UserStance.LEAN_AVOID, UserStance.AVOID ->
            StanceVersionRole.HONEST_ROAST to "立场推断为「${stance.label}」：优先应用真实吐槽视角呈现槽点，攻略版同时以避坑信息呈现"
    }

    // ---------------------------------------------------------------------
    // 角色 1：攻略 / 种草（GUIDE）
    // ---------------------------------------------------------------------

    private fun planGuide(
        clips: List<StanceClipInput>,
        report: StanceReport,
        indexOf: Map<Long, Int>,
        seed: Int
    ): StanceVersionPlan {
        val role = StanceVersionRole.GUIDE_SEED
        val stance = report.stance
        val avoidMode = stance.isNegativeLeaning
        val versionName = nameFor(role, stance)
        val imp = { c: StanceClipInput -> impressionOf(c, report) }

        val eligible = clips.filter { c ->
            val i = imp(c)
            when {
                c.userLocked -> c.includeInEdit
                avoidMode -> hasAnyValue(c, i)
                else -> {
                    val negativeOnly = i.negativeWeight > i.positiveWeight && i.negativeWeight > 0f && i.verifiedFactCount == 0
                    hasAnyValue(c, i) && !negativeOnly
                }
            }
        }.ifEmpty { fallbackEligible(clips, 1) }

        val hookPool = if (avoidMode) {
            eligible.filter { imp(it).negativeWeight > 0f }
                .sortedWith(
                    compareByDescending<StanceClipInput> { guideHookNegScore(it, imp(it)) }
                        .thenBy { it.orderIndex }.thenBy { it.clipId }
                )
        } else {
            eligible.filter { imp(it).positiveWeight > 0f && imp(it).negativeWeight <= imp(it).positiveWeight }
                .sortedWith(
                    compareByDescending<StanceClipInput> { guideHookPosScore(it, imp(it)) }
                        .thenBy { it.orderIndex }.thenBy { it.clipId }
                )
        }
        val hook: StanceClipInput? = when {
            hookPool.isNotEmpty() -> hookPool[if (hookPool.size > 1) seed % 2 else 0]
            else -> eligible.sortedWith(
                compareByDescending<StanceClipInput> { guideInfoScore(it, imp(it)) }
                    .thenBy { it.orderIndex }.thenBy { it.clipId }
            ).firstOrNull()
        }
        val included = listOfNotNull(hook) + eligible
            .filter { it.clipId != hook?.clipId }
            .sortedWith(
                compareByDescending<StanceClipInput> { guideRestScore(it, imp(it), avoidMode) }
                    .thenBy { it.orderIndex }.thenBy { it.clipId }
            )
        val excluded = clips.filter { c -> included.none { it.clipId == c.clipId } }

        val edits = mutableListOf<PlannedClipEdit>()
        val excludeReasons = LinkedHashMap<Long, String>()
        var order = 0
        var hookTag = ""
        included.forEachIndexed { idx, c ->
            val i = imp(c)
            val isHook = c.clipId == hook?.clipId && idx == 0
            if (c.userLocked) {
                if (isHook) hookTag = "用户锁定开场"
                edits += lockedIncludedEdit(c, order++)
                return@forEachIndexed
            }
            val rawStart = baseStart(c)
            val rawEnd = baseEnd(c)
            val (s, e) = if (isVisual(c)) {
                centeredTrim(rawStart, rawEnd, GUIDE_TRIM_TRIGGER_MS, GUIDE_TRIM_TARGET_MS)
            } else {
                rawStart to rawEnd
            }
            val newSpan = e - s
            val speed = if (isVisual(c) && newSpan > GUIDE_SPEED_SPAN_MS) GUIDE_SPEED else 1.0f
            val transition = when {
                idx == 0 -> ClipTransition.NONE.name
                seed % 2 == 1 -> ClipTransition.FADE_BLACK.name
                else -> ClipTransition.NONE.name
            }
            val tag = guideTag(i, isHook, avoidMode)
            if (isHook) hookTag = tag
            val detail = evidenceDetail(i, c, preferNegative = avoidMode)
            edits += PlannedClipEdit(
                clipId = c.clipId,
                timelineOrder = order++,
                includeInEdit = true,
                trimStartMs = s,
                trimEndMs = e,
                speed = speed,
                transitionType = transition,
                volumeGain = c.volumeGain,
                selectionReason = reasonText(tag, detail),
                roleTag = tag
            )
        }
        excluded.forEach { c ->
            val i = imp(c)
            val reason = when {
                c.userLocked -> "用户锁定且原本未参与成片，保持原样"
                avoidMode -> "画质不达标且无口述评价 / 事实"
                i.negativeWeight > i.positiveWeight && i.negativeWeight > 0f && i.verifiedFactCount == 0 ->
                    "以负向评价为主（${topTermOf(i, EvaluationPolarity.NEGATIVE)}）且无已核对事实，种草 / 实测版不采用"
                else -> "画质不达标且无口述评价 / 事实"
            }
            excludeReasons[c.clipId] = reason
            edits += if (c.userLocked) lockedExcludedEdit(c, order++, reason) else excludedEdit(c, order++, reason)
        }

        val includedImpressions = included.map { imp(it) }
        val includedPos = includedImpressions.sumOf { it.positiveWeight.toDouble() }.toFloat()
        val roleCaveats = mutableListOf<String>()
        if (avoidMode) {
            roleCaveats += "立场偏劝退（${stance.label}）：本版以避坑信息为主，优先保留负向评价与已核对事实"
        }
        if (versionName != role.displayName) {
            roleCaveats += when (stance) {
                UserStance.MIXED -> "检测到正负评价并存：版本名按数据调整为「实测攻略版」，同时呈现亮点与槽点"
                UserStance.NEUTRAL -> "未检测到明显评价倾向：版本名按数据调整为「实用攻略版」，以画面与已核对事实为主"
                else -> "版本名按数据调整为「$versionName」"
            }
        }
        if (!avoidMode && includedPos == 0f) {
            roleCaveats += "纳入片段中未检测到正向评价：本版按画面质量与已核对事实编排，不编造推荐语"
        }

        val targetSec = role.preset.targetSec
        return buildPlan(
            role = role,
            versionName = versionName,
            clips = clips,
            report = report,
            included = included,
            excluded = excluded,
            edits = edits,
            hook = hook,
            hookTag = hookTag,
            indexOf = indexOf,
            seed = seed,
            excludeReasons = excludeReasons,
            roleCaveats = roleCaveats,
            targetSec = targetSec,
            orderNote = "按「开场钩子 → 正向 / 信息亮点 → 画面补充」重排，不保留原时间线顺序",
            negExists = report.negativeWeight > 0f
        )
    }

    private fun guideTag(i: ClipStanceImpression, isHook: Boolean, avoidMode: Boolean): String = when {
        isHook -> if (avoidMode) "避坑开场" else "开场钩子"
        i.negativeDominant -> "避坑重点"
        i.verifiedFactCount > 0 -> "实用信息"
        i.hasBothPolarities -> "正反看点"
        i.positiveWeight > 0f -> if (avoidMode) "真实口碑" else "正向主推"
        else -> "画面亮点"
    }

    private fun guideHookPosScore(c: StanceClipInput, i: ClipStanceImpression): Float =
        i.positiveWeight * 2.0f +
            (if (i.evidences.any { it.polarity == EvaluationPolarity.POSITIVE && (it.category == EvaluationCategory.TASTE || it.category == EvaluationCategory.APPEARANCE) }) 0.8f else 0f) +
            (if (isTalkingOrCloseUp(c)) 0.5f else 0f) +
            i.verifiedFactCount * 0.3f + qualityNorm(c) * 0.3f

    private fun guideHookNegScore(c: StanceClipInput, i: ClipStanceImpression): Float =
        i.negativeWeight * 2.2f +
            (if (i.evidences.any { it.polarity == EvaluationPolarity.NEGATIVE && (it.category == EvaluationCategory.PITFALL || it.category == EvaluationCategory.SERVICE || it.category == EvaluationCategory.VALUE) }) 1.0f else 0f) +
            (if (i.hasBothPolarities) 0.5f else 0f) +
            i.verifiedFactCount * 0.3f + qualityNorm(c) * 0.3f

    private fun guideInfoScore(c: StanceClipInput, i: ClipStanceImpression): Float =
        i.verifiedFactCount * 1.0f +
            (if (isTalkingOrCloseUp(c)) 0.4f else 0f) +
            qualityNorm(c) * 0.5f +
            (if (i.negativeDominant) -0.3f else 0f) +
            i.positiveWeight * 0.6f

    private fun guideRestScore(c: StanceClipInput, i: ClipStanceImpression, avoidMode: Boolean): Float =
        if (avoidMode) {
            i.negativeWeight * 2.0f + i.verifiedFactCount * 0.9f + i.positiveWeight * 0.4f +
                qualityNorm(c) * 0.5f + guideShotBonus(c)
        } else {
            i.positiveWeight * 2.0f + (i.positiveWeight - i.negativeWeight) * 0.5f + i.verifiedFactCount * 0.9f +
                qualityNorm(c) * 0.5f + guideShotBonus(c) + (if (i.hasBothPolarities) 0.2f else 0f)
        }

    private fun guideShotBonus(c: StanceClipInput): Float = when (shotOf(c)) {
        ShotType.CLOSE_UP -> 0.6f
        ShotType.MEDIUM -> 0.4f
        ShotType.INTERACTION -> 0.35f
        ShotType.TALKING -> 0.3f
        ShotType.WIDE -> 0.3f
        ShotType.TRANSITION -> 0.1f
    }

    // ---------------------------------------------------------------------
    // 角色 2：吐槽（HUMOR）
    // ---------------------------------------------------------------------

    private fun planRoast(
        clips: List<StanceClipInput>,
        report: StanceReport,
        indexOf: Map<Long, Int>,
        seed: Int
    ): StanceVersionPlan {
        val role = StanceVersionRole.HONEST_ROAST
        val stance = report.stance
        val versionName = nameFor(role, stance)
        val imp = { c: StanceClipInput -> impressionOf(c, report) }

        // 吐槽版优先保留「有口述 / 有评价 / 有事实」的片段；无口述的纯画面 B-roll 让位给真实反应与槽点
        val eligible = clips.filter { c ->
            val i = imp(c)
            when {
                c.userLocked -> c.includeInEdit
                else -> i.hasSpeech || i.hasEvidence || i.factCount > 0
            }
        }.ifEmpty { fallbackEligible(clips, 2) }

        val negExists = eligible.any { imp(it).negativeWeight > 0f }
        val hookPool = if (negExists) {
            eligible.filter { imp(it).negativeWeight > 0f }
                .sortedWith(
                    compareByDescending<StanceClipInput> { roastHookNegScore(it, imp(it)) }
                        .thenBy { it.orderIndex }.thenBy { it.clipId }
                )
        } else {
            eligible.filter { imp(it).hasSpeech || imp(it).positiveWeight > 0f }
                .sortedWith(
                    compareByDescending<StanceClipInput> { roastHookLightScore(it, imp(it)) }
                        .thenBy { it.orderIndex }.thenBy { it.clipId }
                )
                .ifEmpty {
                    eligible.sortedWith(
                        compareByDescending<StanceClipInput> { qualityScore(it) }.thenBy { it.orderIndex }
                    )
                }
        }
        val hook: StanceClipInput? = if (hookPool.isNotEmpty()) {
            hookPool[if (hookPool.size > 1) seed % 2 else 0]
        } else {
            null
        }
        val included = listOfNotNull(hook) + eligible
            .filter { it.clipId != hook?.clipId }
            .sortedWith(
                compareByDescending<StanceClipInput> { roastRestScore(it, imp(it), negExists) }
                    .thenBy { it.orderIndex }.thenBy { it.clipId }
            )
        val excluded = clips.filter { c -> included.none { it.clipId == c.clipId } }

        val edits = mutableListOf<PlannedClipEdit>()
        val excludeReasons = LinkedHashMap<Long, String>()
        var order = 0
        var hookTag = ""
        included.forEachIndexed { idx, c ->
            val i = imp(c)
            val isHook = c.clipId == hook?.clipId && idx == 0
            if (c.userLocked) {
                if (isHook) hookTag = "用户锁定开场"
                edits += lockedIncludedEdit(c, order++)
                return@forEachIndexed
            }
            val rawStart = baseStart(c)
            val rawEnd = baseEnd(c)
            val (s, e) = if (isVisual(c)) {
                centeredTrim(rawStart, rawEnd, ROAST_TRIM_TRIGGER_MS, ROAST_TRIM_TARGET_MS)
            } else {
                rawStart to rawEnd
            }
            val newSpan = e - s
            val speed = if (isVisual(c) && newSpan > ROAST_SPEED_SPAN_MS) ROAST_SPEED else 1.0f
            val transition = if (idx == 0) ClipTransition.NONE.name else ClipTransition.FLASH_WHITE.name
            val tag = roastTag(i, isHook, negExists)
            if (isHook) hookTag = tag
            val detail = evidenceDetail(i, c, preferNegative = negExists)
            edits += PlannedClipEdit(
                clipId = c.clipId,
                timelineOrder = order++,
                includeInEdit = true,
                trimStartMs = s,
                trimEndMs = e,
                speed = speed,
                transitionType = transition,
                volumeGain = c.volumeGain,
                selectionReason = reasonText(tag, detail),
                roleTag = tag
            )
        }
        excluded.forEach { c ->
            val reason = if (c.userLocked) {
                "用户锁定且原本未参与成片，保持原样"
            } else {
                "无口述、评价或事实的纯画面片段，吐槽版节奏不需要"
            }
            excludeReasons[c.clipId] = reason
            edits += if (c.userLocked) lockedExcludedEdit(c, order++, reason) else excludedEdit(c, order++, reason)
        }

        val roleCaveats = mutableListOf<String>()
        if (!negExists) {
            roleCaveats += if (versionName != role.displayName) {
                "未检测到负向评价：版本名按数据调整为「轻松吐槽版」，只调整节奏、转场与真实反应镜头，不编造槽点"
            } else {
                "未检测到负向评价：本版只调整节奏、转场与真实反应镜头，不编造槽点"
            }
        }
        if (versionName != role.displayName && negExists) {
            roleCaveats += "版本名按数据调整为「$versionName」"
        }

        return buildPlan(
            role = role,
            versionName = versionName,
            clips = clips,
            report = report,
            included = included,
            excluded = excluded,
            edits = edits,
            hook = hook,
            hookTag = hookTag,
            indexOf = indexOf,
            seed = seed,
            excludeReasons = excludeReasons,
            roleCaveats = roleCaveats,
            targetSec = role.preset.targetSec,
            orderNote = if (negExists) {
                "按「吐槽爆点 → 反转 / 反差 → 真实反应」重排，不保留原时间线顺序"
            } else {
                "按「真实反应开场 → 高互动 / 口述片段」重排，不保留原时间线顺序"
            },
            negExists = negExists
        )
    }

    private fun roastTag(i: ClipStanceImpression, isHook: Boolean, negExists: Boolean): String = when {
        isHook -> if (negExists) "吐槽开场" else "轻松开场"
        i.hasBothPolarities -> "反转看点"
        i.negativeDominant -> "吐槽爆点"
        i.positiveWeight > 0f && negExists -> "期望反差"
        i.verifiedFactCount > 0 -> "信息对照"
        else -> "真实反应"
    }

    private fun roastHookNegScore(c: StanceClipInput, i: ClipStanceImpression): Float =
        i.negativeWeight * 2.0f +
            (if (i.evidences.any { it.polarity == EvaluationPolarity.NEGATIVE && (it.category == EvaluationCategory.PITFALL || it.category == EvaluationCategory.SERVICE || it.category == EvaluationCategory.VALUE) }) 1.0f else 0f) +
            (if (i.hasBothPolarities) 0.5f else 0f) +
            qualityNorm(c) * 0.3f + interactionBonus(c) + talkingBonus(c)

    private fun roastHookLightScore(c: StanceClipInput, i: ClipStanceImpression): Float =
        i.positiveWeight * 2.0f + interactionBonus(c) + talkingBonus(c) +
            i.verifiedFactCount * 0.5f + qualityNorm(c) * 0.3f

    private fun roastRestScore(c: StanceClipInput, i: ClipStanceImpression, negExists: Boolean): Float =
        if (negExists) {
            i.negativeWeight * 2.5f - i.positiveWeight * 0.5f +
                (if (i.hasBothPolarities) 1.2f else 0f) +
                (if (i.evidences.any { it.polarity == EvaluationPolarity.NEGATIVE && (it.category == EvaluationCategory.PITFALL || it.category == EvaluationCategory.SERVICE || it.category == EvaluationCategory.VALUE) }) 0.8f else 0f) +
                interactionBonus(c) + talkingBonus(c) + qualityNorm(c) * 0.5f
        } else {
            i.positiveWeight * 1.5f + interactionBonus(c) + talkingBonus(c) +
                qualityNorm(c) * 0.5f + i.verifiedFactCount * 0.4f
        }

    // ---------------------------------------------------------------------
    // 角色 3：日记（DIARY）
    // ---------------------------------------------------------------------

    private fun planDiary(
        clips: List<StanceClipInput>,
        report: StanceReport,
        indexOf: Map<Long, Int>,
        seed: Int
    ): StanceVersionPlan {
        val role = StanceVersionRole.HEALING_DIARY
        val stance = report.stance
        val versionName = nameFor(role, stance)
        val imp = { c: StanceClipInput -> impressionOf(c, report) }

        val included = clips.filter { c ->
            val i = imp(c)
            when {
                c.userLocked -> c.includeInEdit
                else -> c.qualityUsable || i.hasSpeech || i.hasEvidence || i.factCount > 0
            }
        }.ifEmpty { fallbackEligible(clips, 1) }
            .sortedWith(compareBy({ it.orderIndex }, { it.clipId }))
        val excluded = clips.filter { c -> included.none { it.clipId == c.clipId } }

        val edits = mutableListOf<PlannedClipEdit>()
        val excludeReasons = LinkedHashMap<Long, String>()
        var order = 0
        var hookTag = ""
        included.forEachIndexed { idx, c ->
            val i = imp(c)
            if (c.userLocked) {
                if (idx == 0) hookTag = "用户锁定开篇"
                edits += lockedIncludedEdit(c, order++)
                return@forEachIndexed
            }
            val rawStart = baseStart(c)
            val rawEnd = baseEnd(c)
            val transition = when {
                idx == 0 -> ClipTransition.NONE.name
                seed % 2 == 1 -> ClipTransition.FADE_BLACK.name
                else -> ClipTransition.CROSS_DISSOLVE.name
            }
            val tag = diaryTag(i, idx)
            if (idx == 0) hookTag = tag
            val detail = evidenceDetail(i, c, preferNegative = stance.isNegativeLeaning)
            edits += PlannedClipEdit(
                clipId = c.clipId,
                timelineOrder = order++,
                includeInEdit = true,
                trimStartMs = rawStart,
                trimEndMs = rawEnd,
                speed = DIARY_SPEED,
                transitionType = transition,
                volumeGain = c.volumeGain,
                selectionReason = reasonText(tag, detail),
                roleTag = tag
            )
        }
        excluded.forEach { c ->
            val reason = if (c.userLocked) {
                "用户锁定且原本未参与成片，保持原样"
            } else {
                "低画质且无口述评价 / 事实，日记版不纳入"
            }
            excludeReasons[c.clipId] = reason
            edits += if (c.userLocked) lockedExcludedEdit(c, order++, reason) else excludedEdit(c, order++, reason)
        }

        val roleCaveats = mutableListOf<String>()
        if (versionName != role.displayName) {
            roleCaveats += when (stance) {
                UserStance.LEAN_AVOID, UserStance.AVOID ->
                    "立场偏劝退（${stance.label}）：版本名按数据调整为「真实日记版」，完整保留真实感受，不包装成治愈向"
                else -> "版本名按数据调整为「$versionName」：按时间顺序记录，不做情绪化包装"
            }
        }

        return buildPlan(
            role = role,
            versionName = versionName,
            clips = clips,
            report = report,
            included = included,
            excluded = excluded,
            edits = edits,
            hook = included.firstOrNull(),
            hookTag = hookTag,
            indexOf = indexOf,
            seed = seed,
            excludeReasons = excludeReasons,
            roleCaveats = roleCaveats,
            targetSec = role.preset.targetSec,
            orderNote = "按原始拍摄 / 时间线顺序完整保留可用片段，不改速、不强裁",
            negExists = report.negativeWeight > 0f
        )
    }

    private fun diaryTag(i: ClipStanceImpression, idx: Int): String = when {
        idx == 0 -> "开篇"
        i.hasEvidence -> "真实感受"
        i.verifiedFactCount > 0 -> "事实留存"
        else -> "氛围记录"
    }

    // ---------------------------------------------------------------------
    // 公共：编辑构造 / 依据摘要
    // ---------------------------------------------------------------------

    private fun lockedIncludedEdit(c: StanceClipInput, order: Int): PlannedClipEdit = PlannedClipEdit(
        clipId = c.clipId,
        timelineOrder = order,
        includeInEdit = true,
        trimStartMs = c.trimStartMs,
        trimEndMs = c.trimEndMs,
        speed = c.speed,
        transitionType = c.transitionType,
        volumeGain = c.volumeGain,
        selectionReason = c.selectionReason.ifBlank {
            "${REASON_PREFIX} 用户锁定保留｜保持原裁剪、变速与转场，不参与本版重排规则"
        },
        roleTag = "用户锁定保留"
    )

    private fun lockedExcludedEdit(c: StanceClipInput, order: Int, reason: String): PlannedClipEdit = PlannedClipEdit(
        clipId = c.clipId,
        timelineOrder = order,
        includeInEdit = false,
        trimStartMs = c.trimStartMs,
        trimEndMs = c.trimEndMs,
        speed = c.speed,
        transitionType = c.transitionType,
        volumeGain = c.volumeGain,
        selectionReason = c.selectionReason.ifBlank { "${REASON_PREFIX} 剪掉｜$reason" },
        roleTag = "剪掉"
    )

    private fun excludedEdit(c: StanceClipInput, order: Int, reason: String): PlannedClipEdit = PlannedClipEdit(
        clipId = c.clipId,
        timelineOrder = order,
        includeInEdit = false,
        trimStartMs = if (c.trimStartMs <= 0L || c.trimStartMs >= c.durationMs) 0L else c.trimStartMs,
        // 完整窗口统一写 0（与 ClipEntity.trimEndMs 的「0 = 到结尾」口径一致），避免「0」与「时长」两种写法造成快照差异
        trimEndMs = if (c.trimEndMs <= 0L || c.trimEndMs >= c.durationMs) 0L else c.trimEndMs,
        speed = c.speed,
        transitionType = c.transitionType,
        volumeGain = c.volumeGain,
        selectionReason = "${REASON_PREFIX} 剪掉｜$reason",
        roleTag = "剪掉"
    )

    private fun buildPlan(
        role: StanceVersionRole,
        versionName: String,
        clips: List<StanceClipInput>,
        report: StanceReport,
        included: List<StanceClipInput>,
        excluded: List<StanceClipInput>,
        edits: List<PlannedClipEdit>,
        hook: StanceClipInput?,
        hookTag: String,
        indexOf: Map<Long, Int>,
        seed: Int,
        excludeReasons: Map<Long, String>,
        roleCaveats: List<String>,
        targetSec: Int,
        orderNote: String,
        negExists: Boolean
    ): StanceVersionPlan {
        val includedIds = included.map { it.clipId }.toSet()
        val editByClip = edits.associateBy { it.clipId }
        val includedEdits = edits.filter { it.includeInEdit }
        val totalDurationMs = includedEdits.sumOf { it.playDurationMs }

        // 依据摘要：引用了哪些口述评价
        val orderedEvidence = orderedEvidenceForBasis(role, includedIds, report, negExists)
            .distinctBy { listOf(it.clipId, it.factId, it.source.name, it.term, it.polarity.name, it.snippet) }
            .take(MAX_EVALUATIONS_IN_BASIS)
            .map { it.display() }

        // 依据摘要：引用了哪些已核对事实
        val factPriority = listOf(FactKind.PRICE, FactKind.LOCATION, FactKind.NAME, FactKind.RECOMMEND, FactKind.TIME, FactKind.OTHER)
        val usedFacts = report.factSupports
            .filter { it.verified && (it.clipId == null || it.clipId in includedIds) }
            .sortedWith(compareBy({ factPriority.indexOf(it.kind) }, { it.factId }))
            .take(MAX_FACTS_IN_BASIS)
            .map { "事实核对${it.displayText()}" }

        // 选段与编排
        val selectionNotes = mutableListOf<String>()
        val targetLabel = if (targetSec > 0) "${targetSec}s" else "不设上限（保留完整时长）"
        selectionNotes += "共 ${clips.size} 段素材，入选 ${included.size} 段 / 剪掉 ${excluded.size} 段；" +
            "叙事风格「${role.style.displayName}」· 配乐「${role.bgmTrack.displayName}」· 调色「${role.colorLut.displayName}」· 目标时长：$targetLabel"
        if (hook != null) {
            val hookNo = indexOf[hook.clipId] ?: 1
            selectionNotes += if (role == StanceVersionRole.HEALING_DIARY) {
                "按原始时间线顺序保留，首段：第 $hookNo 段（${hookTag.ifBlank { "开篇" }}）"
            } else {
                "开场钩子：第 $hookNo 段（${hookTag.ifBlank { "开场" }}）"
            }
        }
        // 节奏处理统计（仅非锁定入选片段）
        val rawWindows = clips.associate { it.clipId to (baseStart(it) to baseEnd(it)) }
        val nonLockedIncluded = included.filter { !it.userLocked }.mapNotNull { editByClip[it.clipId] }
        val trimmedCount = nonLockedIncluded.count { e ->
            val raw = rawWindows[e.clipId]
            raw != null && (e.trimStartMs != raw.first || e.trimEndMs != raw.second)
        }
        val speedCount = nonLockedIncluded.count { abs(it.speed - 1.0f) > 0.005f }
        val transitionCount = nonLockedIncluded.count { it.transitionType != ClipTransition.NONE.name }
        val paceNote = when (role) {
            StanceVersionRole.GUIDE_SEED -> "节奏：非口述画面居中收紧至 ${secText(GUIDE_TRIM_TARGET_MS)}（$trimmedCount 段）、" +
                "${fmt1(GUIDE_SPEED)}× 提速（$speedCount 段）、转场 $transitionCount 处（${if (seed % 2 == 1) "黑场渐显" else "硬切"}）"
            StanceVersionRole.HONEST_ROAST -> "节奏：非口述画面居中收紧至 ${secText(ROAST_TRIM_TARGET_MS)}（$trimmedCount 段）、" +
                "${fmt1(ROAST_SPEED)}× 提速（$speedCount 段）、闪白转场 $transitionCount 处"
            StanceVersionRole.HEALING_DIARY -> "节奏：保持原速与原裁剪，${if (seed % 2 == 1) "黑场渐显" else "柔光叠化"}转场 $transitionCount 处"
        }
        selectionNotes += paceNote
        selectionNotes += orderNote
        val lockedIncluded = included.count { it.userLocked }
        if (lockedIncluded > 0) {
            selectionNotes += "用户锁定：$lockedIncluded 段保持原裁剪 / 变速 / 转场，不参与本版节奏调整"
        }
        if (excluded.isNotEmpty()) {
            val shown = excluded.take(3).joinToString("、") { c ->
                "第 ${indexOf[c.clipId] ?: 1} 段（${excludeReasons[c.clipId] ?: "不纳入本版"}）"
            }
            val more = if (excluded.size > 3) " 等 ${excluded.size} 段" else ""
            selectionNotes += "剪掉：$shown$more"
        }

        // 口径与提示
        val caveats = mutableListOf<String>()
        caveats += roleCaveats
        if (report.evidences.isEmpty()) {
            caveats += "未抽取到明确评价词：立场按中性处理，不臆测语气、方言或复杂反讽"
        }
        if (report.pendingConflictCount > 0) {
            caveats += "有 ${report.pendingConflictCount} 条口述与画面冲突待裁决：相关事实未计为已核对依据"
        }
        if (report.unverifiedFactCount > 0) {
            caveats += "有 ${report.unverifiedFactCount} 条事实尚未核对：未计入已核对事实依据"
        }
        if (seed > 0) {
            caveats += "第 ${seed + 1} 次生成：按生成序号轮换开场钩子 / 转场风格"
        }
        caveats += "端侧规则（离线）生成：仅依据口述场记 / 字幕 / 事实核对文本，不编造评价、价格或事实"

        val basis = VersionBasisSummary(
            stanceLabel = report.stance.label,
            positiveWeight = report.positiveWeight,
            negativeWeight = report.negativeWeight,
            confidence = report.confidence,
            usedEvaluations = orderedEvidence,
            usedFacts = usedFacts,
            selectionNotes = selectionNotes.take(MAX_SELECTION_NOTES),
            caveats = caveats,
            highlightClipIds = included.map { it.clipId },
            excludedClipIds = excluded.map { it.clipId }
        )

        return StanceVersionPlan(
            role = role,
            versionName = versionName.take(20),
            narrativeStyle = role.style,
            preset = role.preset,
            bgmTrack = role.bgmTrack,
            colorLut = role.colorLut,
            targetDurationSec = targetSec,
            clips = edits,
            basis = basis,
            totalDurationMs = totalDurationMs,
            includedCount = included.size,
            excludedCount = excluded.size,
            hookClipId = hook?.clipId,
            sourceLabel = SOURCE_LOCAL_LABEL
        )
    }

    private fun orderedEvidenceForBasis(
        role: StanceVersionRole,
        includedIds: Set<Long>,
        report: StanceReport,
        negExists: Boolean
    ): List<StanceEvidenceItem> {
        val inClips = report.evidences.filter { it.clipId != null && it.clipId in includedIds }
        val orderIndex = report.clipImpressions.associate { it.clipId to it.orderIndex }
        fun clipOrder(ev: StanceEvidenceItem): Int = orderIndex[ev.clipId] ?: Int.MAX_VALUE
        return when (role) {
            StanceVersionRole.GUIDE_SEED -> {
                val avoidMode = report.stance.isNegativeLeaning
                inClips.sortedWith(
                    compareByDescending<StanceEvidenceItem> {
                        val wanted = if (avoidMode) EvaluationPolarity.NEGATIVE else EvaluationPolarity.POSITIVE
                        (if (it.polarity == wanted) 2f else 1f) * it.weight
                    }.thenBy { clipOrder(it) }
                )
            }
            StanceVersionRole.HONEST_ROAST -> {
                if (negExists) {
                    inClips.sortedWith(
                        compareByDescending<StanceEvidenceItem> {
                            (if (it.polarity == EvaluationPolarity.NEGATIVE) 2f else 1f) * it.weight
                        }.thenBy { clipOrder(it) }
                    )
                } else {
                    inClips.sortedWith(compareByDescending<StanceEvidenceItem> { it.weight }.thenBy { clipOrder(it) })
                }
            }
            StanceVersionRole.HEALING_DIARY -> inClips.sortedWith(
                compareBy<StanceEvidenceItem> { clipOrder(it) }.thenBy { it.clipId ?: 0L }
            )
        }
    }

    // ---------------------------------------------------------------------
    // 公共：小工具
    // ---------------------------------------------------------------------

    private fun hasAnyValue(c: StanceClipInput, i: ClipStanceImpression): Boolean =
        c.qualityUsable || i.hasSpeech || i.hasEvidence || i.factCount > 0

    private fun fallbackEligible(clips: List<StanceClipInput>, limit: Int): List<StanceClipInput> {
        val unlocked = clips.filter { !it.userLocked }
        val pool = unlocked.ifEmpty { clips }
        return pool.sortedWith(
            compareByDescending<StanceClipInput> { qualityScore(it) }.thenBy { it.orderIndex }.thenBy { it.clipId }
        ).take(limit).sortedWith(compareBy({ it.orderIndex }, { it.clipId }))
    }

    private fun impressionOf(c: StanceClipInput, report: StanceReport): ClipStanceImpression =
        report.impressionOf(c.clipId) ?: ClipStanceImpression(
            clipId = c.clipId,
            orderIndex = c.orderIndex,
            positiveWeight = 0f,
            negativeWeight = 0f,
            evidences = emptyList(),
            verifiedFactCount = 0,
            factCount = 0,
            pendingConflictCount = 0,
            isUsableShot = c.qualityUsable,
            hasSpeech = c.voiceNote.isNotBlank() || c.subtitleText.isNotBlank()
        )

    private fun shotOf(c: StanceClipInput): ShotType = ShotType.fromNameSafe(c.shotType)

    private fun isVisual(c: StanceClipInput): Boolean {
        val shot = shotOf(c)
        return shot != ShotType.TALKING && shot != ShotType.INTERACTION
    }

    private fun isTalkingOrCloseUp(c: StanceClipInput): Boolean {
        val shot = shotOf(c)
        return shot == ShotType.TALKING || shot == ShotType.CLOSE_UP
    }

    private fun interactionBonus(c: StanceClipInput): Float = if (shotOf(c) == ShotType.INTERACTION) 0.8f else 0f

    private fun talkingBonus(c: StanceClipInput): Float = if (shotOf(c) == ShotType.TALKING) 0.6f else 0f

    private fun qualityScore(c: StanceClipInput): Int =
        ((c.sharpnessScore + c.exposureScore + c.stabilityScore) / 3f).toInt().coerceIn(0, 100)

    private fun qualityNorm(c: StanceClipInput): Float = qualityScore(c) / 100f

    /**
     * 该片段当前的裁剪 / 变速 / 转场是否由上一轮立场衍生写入（依据以 [REASON_PREFIX] 开头）。
     * 重新生成（或从另一立场版本切换后再衍生）时，对这类片段回到原片完整窗口再按本版规则收紧 / 变速，
     * 避免多轮衍生叠加裁剪导致片段越来越短；非衍生片段仍以用户当前裁剪区间为基准。
     */
    private fun isStanceDerived(c: StanceClipInput): Boolean = c.selectionReason.trim().startsWith(REASON_PREFIX)

    private fun baseStart(c: StanceClipInput): Long {
        val dur = c.durationMs.coerceAtLeast(1L)
        if (isStanceDerived(c)) return 0L
        return c.trimStartMs.coerceIn(0L, (dur - 1L).coerceAtLeast(0L))
    }

    private fun baseEnd(c: StanceClipInput): Long {
        val dur = c.durationMs.coerceAtLeast(1L)
        if (isStanceDerived(c)) return dur
        val start = baseStart(c)
        val rawEnd = if (c.trimEndMs > 0L) c.trimEndMs else dur
        return rawEnd.coerceIn(start + 1L, dur)
    }

    /** 居中收紧至目标时长；仅在原窗口长于 [triggerMs] 时生效，避免误裁短片段。 */
    private fun centeredTrim(start: Long, end: Long, triggerMs: Long, targetMs: Long): Pair<Long, Long> {
        val span = end - start
        if (span <= triggerMs) return start to end
        val target = min(targetMs, span)
        val newStart = start + (span - target) / 2
        return newStart to (newStart + target)
    }

    private fun topTermOf(i: ClipStanceImpression, polarity: EvaluationPolarity): String =
        i.evidences.filter { it.polarity == polarity }
            .maxByOrNull { it.weight }?.term ?: if (polarity == EvaluationPolarity.NEGATIVE) "负向评价" else "正向评价"

    private fun evidenceDetail(i: ClipStanceImpression, c: StanceClipInput, preferNegative: Boolean): String {
        val top = if (preferNegative) {
            i.evidences.maxByOrNull { (if (it.polarity == EvaluationPolarity.NEGATIVE) 1.5f else 1f) * it.weight }
        } else {
            i.evidences.maxByOrNull { it.weight }
        }
        val evPart = top?.let { e ->
            val more = if (i.evidenceCount > 1) " 等 ${i.evidenceCount} 条" else ""
            "依据：${e.display()}$more"
        }
        val factPart = if (i.verifiedFactCount > 0) "已核对事实 ${i.verifiedFactCount} 条" else ""
        return when {
            evPart != null && factPart.isNotEmpty() -> "$evPart；$factPart"
            evPart != null -> evPart
            factPart.isNotEmpty() -> "依据：$factPart（无口述评价）"
            else -> "依据：按画面质量（${qualityScore(c)} 分）保留，无口述评价或事实"
        }
    }

    private fun reasonText(tag: String, detail: String): String {
        val full = "$REASON_PREFIX $tag｜$detail"
        return if (full.length <= 120) full else full.take(119) + "…"
    }

    private fun secText(ms: Long): String = String.format(Locale.US, "%.1fs", ms / 1000f)

    private fun fmt1(v: Float): String = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
}
