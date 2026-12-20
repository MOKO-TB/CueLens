package com.cuelens.app.edge.narrative

import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.model.FactCheckDraft
import com.cuelens.app.model.NarrativePlanResult
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType
import kotlinx.coroutines.CancellationException

/**
 * 端侧小模型离线叙事规划编排器（纯 Kotlin）：
 * 1) 把项目/片段/口述/事实组装为 [EdgeNarrativeRequest]（最多 8 段，避免超出小模型上下文与校验上限）；
 * 2) 调用可插拔 [EdgeNarrativeProvider]；不可用 / 异常 / 输出未通过协议校验 / 与规则底稿冲突时
 *    回退 [EdgeNarrativeRuleComposer]（现有端侧规则），并保留可读的回退原因；
 * 3) 成功时用现有离线规则底稿的裁剪窗口回填分镜（小模型只决定叙事顺序/角色/取舍/文案，不做毫秒算术），
 *    并遵守规则底稿对低质镜头的剔除结论。
 */
object EdgeNarrativePlanner {

    /** 单次送入端侧小模型的最大片段数（与云端精剪一致，也受协议 maxItems=8 约束）。 */
    const val MAX_INPUT_CLIPS = 8

    /** 未注入提供器时的默认占位：如实报告当前构建无端侧推理运行时。 */
    val defaultProvider: EdgeNarrativeProvider = EdgeSlmNarrativeProvider(
        runner = UnavailableEdgeNarrativeRunner(EdgeNarrativeCapabilityProbe.RUNTIME_UNAVAILABLE_REASON),
        model = null,
        enabled = true,
        providerId = "edge-slm-default-unavailable"
    )

    fun buildRequest(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        editInstruction: String,
        style: NarrativeStyle = NarrativeStyle.fromNameSafe(project.narrativeStyle),
        bgmLabel: String = com.cuelens.app.model.BgmTrack.fromNameSafe(project.bgmTrack).displayName,
        targetDurationSec: Int = project.targetDurationSec,
        facts: List<FactCheckDraft> = emptyList()
    ): EdgeNarrativeRequest {
        val ordered = clips.sortedBy { it.timelineOrder }.take(MAX_INPUT_CLIPS)
        val directive = NarrativePlannerClient.parseDirectorDirective(editInstruction, targetDurationSec)
        val excluded = directive.excludeOrderIndices.mapNotNull { idx -> ordered.getOrNull(idx)?.id }.toSet()
        val inputs = ordered.mapIndexed { idx, clip ->
            val effectiveShot = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType)
            val quality = ((clip.sharpnessScore * 0.4f) + (clip.exposureScore * 0.25f) + (clip.stabilityScore * 0.35f)).toInt()
            val lowQuality = when (QualityLabel.entries.firstOrNull { it.name == clip.userQualityLabel }) {
                QualityLabel.GOOD -> false
                QualityLabel.NEEDS_RETAKE -> true
                null -> clip.sharpnessScore < 38 || clip.stabilityScore < 42 || clip.exposureScore < 35
            }
            EdgeNarrativeClipInput(
                clipId = clip.id,
                order = idx + 1,
                shotType = effectiveShot.name,
                durationMs = clip.durationMs.coerceAtLeast(0L),
                qualityScore = quality,
                lowQuality = lowQuality,
                voiceNote = clip.voiceNote.trim(),
                subtitleDraft = clip.subtitleDraft.trim(),
                locationHint = clip.locationHint.trim()
            )
        }
        val requestFacts = facts
            .distinctBy { "${it.category.name}:${it.extractedValue}" }
            .take(8)
            .map { EdgeNarrativeFact(categoryLabel = it.category.label, value = it.extractedValue.trim(), clipId = it.sourceClipId) }
        return EdgeNarrativeRequest(
            projectTitle = project.title,
            userIntent = project.userIntent,
            style = style,
            targetDurationSec = targetDurationSec,
            bgmLabel = bgmLabel,
            editInstruction = editInstruction.trim(),
            clips = inputs,
            facts = requestFacts,
            excludedByInstruction = excluded
        )
    }

    /**
     * 执行一次「端侧小模型优先、失败回退规则」的叙事规划。
     * [provider] 为 null 时使用 [defaultProvider]（当前构建=不可用占位，必然回退规则）。
     */
    suspend fun planDraft(
        request: EdgeNarrativeRequest,
        ruleBaseline: NarrativePlanResult,
        provider: EdgeNarrativeProvider? = null
    ): EdgeNarrativeDraft {
        val active = provider ?: defaultProvider
        val info = active.info
        if (!info.available) {
            return EdgeNarrativeRuleComposer.compose(
                request = request,
                ruleBaseline = ruleBaseline,
                fallbackCode = info.unavailableCode ?: "UNAVAILABLE",
                fallbackReason = info.unavailableReason ?: info.statusText
            )
        }
        val result = try {
            active.plan(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EdgeNarrativeProviderResult.Failure(
                code = "PROVIDER_EXCEPTION",
                reason = "端侧小模型提供器异常：${e.message ?: e.javaClass.simpleName}"
            )
        }
        return when (result) {
            is EdgeNarrativeProviderResult.Success -> {
                val draft = composeModelDraft(request, ruleBaseline, result.plan, info, result.latencyMs)
                draft ?: EdgeNarrativeRuleComposer.compose(
                    request = request,
                    ruleBaseline = ruleBaseline,
                    fallbackCode = "NO_INCLUDED_BEATS",
                    fallbackReason = "端侧小模型分镜与端侧规则底稿均无可用保留镜头，已回退端侧规则"
                )
            }
            is EdgeNarrativeProviderResult.Failure -> EdgeNarrativeRuleComposer.compose(
                request = request,
                ruleBaseline = ruleBaseline,
                fallbackCode = result.code,
                fallbackReason = result.reason
            )
        }
    }

    /**
     * 把已通过协议校验的模型计划与规则底稿合并：
     * - 叙事顺序 / 角色 / 取舍 / 文案来自模型；
     * - 入出点毫秒窗口来自规则底稿（模型不做毫秒算术）；
     * - 规则底稿判定剔除的低质镜头保持剔除（included = 模型保留 && 规则保留）。
     * 返回 null 表示合并后没有任何保留镜头，由调用方回退规则。
     */
    fun composeModelDraft(
        request: EdgeNarrativeRequest,
        ruleBaseline: NarrativePlanResult,
        modelPlan: EdgeNarrativePlan,
        info: EdgeNarrativeProviderInfo,
        latencyMs: Long
    ): EdgeNarrativeDraft? {
        val clipMap = request.clipById
        val beatMap = ruleBaseline.beats.associateBy { it.clipId }
        val merged = ArrayList<EdgeStoryboardItem>(modelPlan.storyboard.size)
        modelPlan.storyboard.forEach { item ->
            val clip = clipMap[item.clipId] ?: return@forEach
            val beat = beatMap[item.clipId]
            val dur = clip.durationMs.coerceAtLeast(0L)
            val trimStart = (beat?.trimStartMs ?: 0L).coerceIn(0L, dur)
            val trimEnd = (beat?.trimEndMs ?: dur).coerceIn(trimStart, dur)
            merged += item.copy(
                orderIndex = merged.size,
                included = item.included && (beat?.included ?: true),
                trimStartMs = trimStart,
                trimEndMs = trimEnd,
                durationMs = dur,
                source = "MODEL"
            )
        }
        if (merged.isEmpty() || merged.none { it.included }) return null
        val subtitleCopy = merged.filter { it.included && it.subtitle.isNotBlank() }.map {
            EdgeSubtitleCopy(clipId = it.clipId, text = it.subtitle, source = "MODEL_COPY")
        }
        val displayName = info.modelDisplayName.ifBlank { info.modelId.ifBlank { "端侧小模型" } }
        val plan = EdgeNarrativePlan(
            summary = modelPlan.summary,
            storyboard = merged,
            voiceoverPoints = modelPlan.voiceoverPoints,
            subtitleCopy = subtitleCopy
        )
        return EdgeNarrativeDraft(
            plan = plan,
            engineSource = EdgeNarrativeEngineSource.EDGE_SLM,
            engineLabel = "端侧小模型（$displayName）",
            usedEdgeModel = true,
            modelId = info.modelId,
            modelDisplayName = displayName,
            fallbackReason = null,
            fallbackCode = null,
            latencyMs = latencyMs,
            ruleEngineLabel = ruleBaseline.engineLabel,
            ruleSummaryNote = ruleBaseline.summaryNote,
            facts = ruleBaseline.facts
        )
    }
}
