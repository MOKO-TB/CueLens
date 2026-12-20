package com.cuelens.app.perspective

import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.NarrativeStyle

/**
 * 一旅多剪 · 同行多视角共创 —— 纯 Kotlin 模型与诚实口径常量。
 *
 * 边界说明：
 * - 纯 Kotlin 确定性编排规则，非 AI / 神经网络模型；
 * - 零 Room 迁移：完全复用既有 `ClipEntity.contributorTag` 与 `TimelineVersionEntity`（以 `PERSPECTIVE_` 前缀区分）；
 * - 仅引用真实口述与有效已核对事实，成员不足 2 人时如实提示引导，绝不伪造伙伴或台词。
 */
object PerspectiveEngineInfo {
    const val DISPLAY_NAME = "同行多视角共创"
    const val ENGINE_LABEL = "端侧同行多视角编排（纯 Kotlin 规则，非 AI 模型）"
    const val SHORT_NOTE = "纯规则编排 · 非 AI 模型 · 复用接力成员标签与 A/B 版本对比"
    const val STANCE_ROLE_PREFIX = "PERSPECTIVE_"
    const val CONTRAST_ROLE_KEY = "PERSPECTIVE_CONTRAST"
    const val REASON_PREFIX = "[同行视角]"
    const val CONTRAST_REASON_PREFIX = "[同行视角·反差]"
    const val MAX_FOCUS_MEMBERS = 3
    val DEFAULT_PRESET_TAGS: List<String> = listOf("主机位", "同行伙伴", "摄影师视角", "第二机位")

    fun normalizeTag(raw: String?): String =
        raw?.trim()?.take(16)?.ifBlank { "主机位" } ?: "主机位"

    fun focusRoleKey(contributorTag: String): String =
        STANCE_ROLE_PREFIX + normalizeTag(contributorTag)
}

/** 单个拍摄成员的真实素材统计。 */
data class ContributorSummary(
    val tag: String,
    val clipCount: Int,
    val includedCount: Int,
    val totalDurationMs: Long,
    val voiceNoteCount: Int,
    val avgQualityScore: Int,
    val sampleQuote: String = ""
)

enum class PerspectiveMode(val displayName: String) {
    FOCUS_MEMBER("主视角"),
    DUAL_CONTRAST("双视角反差")
}

/** 视角编排中的单片段决策。 */
data class PerspectiveClipDecision(
    val clipId: Long,
    val included: Boolean,
    val timelineOrder: Int,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val speed: Float,
    val transition: String,
    val selectionReason: String
)

/** 单个可保存为 TimelineVersionEntity 的同行视角版本规划。 */
data class PerspectiveVersionPlan(
    val roleKey: String,
    val versionName: String,
    val mode: PerspectiveMode,
    val focusContributor: String,
    val narrativeStyle: NarrativeStyle,
    val bgmTrack: BgmTrack,
    val colorLut: ColorLutPreset,
    val totalDurationMs: Long,
    val decisions: List<PerspectiveClipDecision>,
    val basisSummary: String,
    val evidenceBullets: List<String>
)

/** 同行多视角整体规划结果。 */
data class PerspectivePlanSet(
    val contributors: List<ContributorSummary>,
    val plans: List<PerspectiveVersionPlan>,
    val recommendedRoleKey: String?,
    val message: String
)
