package com.cuelens.app.edge.narrative

import com.cuelens.app.model.NarrativePlanResult
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.ShotType

/**
 * 端侧规则回退组合器（纯 Kotlin，确定性、无随机）：
 * 当端侧小模型未启用 / 不可用 / 输出未通过协议校验时，把现有离线规则底稿 [NarrativePlanResult]
 * 原样作为分镜与剪辑依据，并补充：
 * - 分镜：每段叙事角色（开场 / 环境 / 细节 / 口播 / 过渡 / 互动 / 铺垫 / 收尾 / 备用）+ 现有规则原因 + 字幕草稿；
 * - 口播要点：只从真实口述/字幕草稿中抽取短句，不足 2 条时补充不含数字的风格/补录提示（绝不编造事实）；
 * - 字幕文案：只收录已保留镜头中真实存在的口述/字幕草稿，无口述镜头不生成字幕文案。
 */
object EdgeNarrativeRuleComposer {

    fun compose(
        request: EdgeNarrativeRequest,
        ruleBaseline: NarrativePlanResult,
        fallbackCode: String,
        fallbackReason: String
    ): EdgeNarrativeDraft {
        val clipMap = request.clipById
        val orderedBeats = ruleBaseline.beats
        val includedIds = orderedBeats.filter { it.included }.map { it.clipId }
        val firstIncluded = includedIds.firstOrNull()
        val lastIncluded = if (includedIds.size > 1) includedIds.lastOrNull() else null

        val storyboard = orderedBeats.mapIndexed { idx, beat ->
            val clip = clipMap[beat.clipId]
            val shotType = ShotType.fromNameSafe(clip?.shotType)
            val subtitle = beat.subtitleDraft.trim()
            EdgeStoryboardItem(
                clipId = beat.clipId,
                orderIndex = idx,
                included = beat.included,
                role = deriveRole(shotType, beat.included, beat.clipId == firstIncluded, beat.clipId == lastIncluded),
                shotType = shotType,
                purpose = beat.reason.trim().ifEmpty { "端侧规则保留镜头" },
                subtitle = subtitle,
                trimStartMs = beat.trimStartMs,
                trimEndMs = beat.trimEndMs,
                durationMs = clip?.durationMs?.coerceAtLeast(0L) ?: beat.trimEndMs.coerceAtLeast(0L),
                source = "RULE"
            )
        }

        val subtitleCopy = storyboard.filter { it.included && it.subtitle.isNotEmpty() }.map { item ->
            val clip = clipMap[item.clipId]
            val source = when {
                clip == null -> "SUBTITLE_DRAFT"
                clip.voiceNote.isNotBlank() && clip.voiceNote.trim() == item.subtitle -> "VOICE_NOTE"
                else -> "SUBTITLE_DRAFT"
            }
            EdgeSubtitleCopy(item.clipId, item.subtitle, source)
        }

        val voiceoverPoints = deriveVoiceoverPoints(request, storyboard)
        val plan = EdgeNarrativePlan(
            summary = ruleBaseline.summaryNote.trim().ifEmpty { "端侧规则（离线）编排" },
            storyboard = storyboard,
            voiceoverPoints = voiceoverPoints,
            subtitleCopy = subtitleCopy
        )
        return EdgeNarrativeDraft(
            plan = plan,
            engineSource = EdgeNarrativeEngineSource.EDGE_RULE_FALLBACK,
            engineLabel = ruleBaseline.engineLabel,
            usedEdgeModel = false,
            modelId = "",
            modelDisplayName = "",
            fallbackReason = fallbackReason.ifBlank { "端侧小模型未就绪" },
            fallbackCode = fallbackCode.ifBlank { "UNAVAILABLE" },
            latencyMs = 0L,
            ruleEngineLabel = ruleBaseline.engineLabel,
            ruleSummaryNote = ruleBaseline.summaryNote,
            facts = ruleBaseline.facts
        )
    }

    fun deriveRole(shotType: ShotType, included: Boolean, isFirstIncluded: Boolean, isLastIncluded: Boolean): String = when {
        !included -> "备用"
        isFirstIncluded -> "开场"
        isLastIncluded -> "收尾"
        shotType == ShotType.TALKING -> "口播"
        shotType == ShotType.CLOSE_UP -> "细节"
        shotType == ShotType.WIDE -> "环境"
        shotType == ShotType.TRANSITION -> "过渡"
        shotType == ShotType.INTERACTION -> "互动"
        else -> "铺垫"
    }

    /** 从真实口述/字幕草稿抽取口播要点；不足 2 条时补充不含任何数字的风格与补录提示。 */
    fun deriveVoiceoverPoints(request: EdgeNarrativeRequest, storyboard: List<EdgeStoryboardItem>): List<String> {
        val points = ArrayList<String>()
        storyboard.filter { it.included }.forEach { item ->
            if (points.size >= 4) return@forEach
            val clause = firstClause(item.subtitle)
            if (clause.length in 4..24 && clause !in points) points += clause
        }
        if (points.size < 2) {
            val stylePoint = when (request.style) {
                NarrativeStyle.GUIDE -> "种草攻略：突出门头、细节与真实信息"
                NarrativeStyle.DIARY -> "情绪日记：保留稳定画面与真实感受"
                NarrativeStyle.HUMOR -> "搞笑吐槽：前置真实吐槽与反转对比"
            }
            if (stylePoint !in points) points += stylePoint
        }
        if (points.size < 2) {
            val hasSilentIncluded = storyboard.any { it.included && it.subtitle.isBlank() }
            val contentPoint = if (hasSilentIncluded) "无口述镜头建议补录一句真实感受" else "按分镜顺序串联环境、细节与口述"
            if (contentPoint !in points) points += contentPoint
        }
        return points.distinct().take(5)
    }

    private fun firstClause(text: String): String {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return ""
        val clause = cleaned.split(Regex("[，。！？；,!?;：:]")).asSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
        return if (clause.length > 24) clause.take(24) else clause
    }
}
