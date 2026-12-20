package com.cuelens.app.stance

import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.NarrativeStyle
import java.util.Locale

/**
 * 口述立场驱动的多版本自动衍生 · 纯 Kotlin 数据模型（无 Android / Room / 网络依赖，可直接 JVM 单测）。
 *
 * 口径：
 * - 评价词只从「口述场记 / 字幕 / 事实核对」真实文本中按确定性词表抽取，不臆测语气、不编造评价；
 * - 事实是否「已核对」沿用 [com.cuelens.app.fact.FactConflictEngine.isEffectivelyVerified]
 *   （待裁决 / 无法判断不计为已核对）；
 * - 版本规划只改片段入选 / 顺序 / 裁剪 / 变速 / 转场与版本级叙事风格 / 配乐 / 调色 / 目标时长，
 *   不改写口述、字幕、配音文案，不改动原片，不伪造价格 / 店名 / 事实。
 */

/** 评价词来源。 */
enum class StanceSource(val label: String) {
    VOICE("口述场记"),
    SUBTITLE("字幕"),
    FACT("事实核对")
}

/** 评价维度（覆盖好吃 / 踩雷 / 性价比 / 氛围 / 避坑等）。 */
enum class EvaluationCategory(val label: String, val shortLabel: String) {
    TASTE("口味 / 好吃", "口味"),
    VALUE("性价比 / 价格", "性价比"),
    ATMOSPHERE("氛围 / 环境", "氛围"),
    SERVICE("服务 / 排队", "服务"),
    APPEARANCE("颜值 / 出片", "颜值"),
    PITFALL("踩雷 / 避坑", "避坑"),
    GENERAL("综合感受", "综合")
}

/** 评价极性（已考虑否定翻转）。 */
enum class EvaluationPolarity(val label: String) {
    POSITIVE("正向"),
    NEGATIVE("负向");

    fun inverted(): EvaluationPolarity = if (this == POSITIVE) NEGATIVE else POSITIVE
}

/** 一条评价词证据（来自某个片段的口述 / 字幕，或某条事实核对文本）。 */
data class StanceEvidenceItem(
    val clipId: Long?,
    val factId: Long? = null,
    val source: StanceSource,
    val category: EvaluationCategory,
    val polarity: EvaluationPolarity,
    /** 词表中的规范词（长词优先，如「太好吃」不会重复计入「好吃」）。 */
    val term: String,
    /** 命中词所在分句（≤ 22 字）；事实来源时为「label value」并自带书名式引号。 */
    val snippet: String,
    val weight: Float,
    /** 是否被前缀否定词翻转（如「不算好吃」→ 负向、「没有难吃」→ 正向）。 */
    val negated: Boolean = false
) {
    /** 例如：口述场记「这家真的很好吃」→ 好吃（口味·正向）。 */
    fun display(): String {
        val prefix = when (source) {
            StanceSource.VOICE -> "口述场记「$snippet」"
            StanceSource.SUBTITLE -> "字幕「$snippet」"
            StanceSource.FACT -> "事实核对$snippet"
        }
        val negNote = if (negated) "（否定）" else ""
        return "$prefix→ $term$negNote（${category.shortLabel}·${polarity.label}）"
    }

    /** 简短展示：好吃（口味·正向）。 */
    fun termLabel(): String = "$term${
        if (negated) "（否定）" else ""
    }（${category.shortLabel}·${polarity.label}）"
}

/** 事实核对条目的信息类型（用于攻略版的信息编排与依据摘要）。 */
enum class FactKind(val label: String) {
    PRICE("价格"),
    LOCATION("地点"),
    NAME("店名 / 名称"),
    RECOMMEND("推荐 / 招牌"),
    TIME("时间 / 营业"),
    OTHER("其他")
}

/** 事实核对条目在立场 / 版本规划中的只读投影。 */
data class FactSupportItem(
    val factId: Long,
    val clipId: Long?,
    val kind: FactKind,
    val label: String,
    val valueText: String,
    /** 有效已核对（verified 且非待裁决 / 无法判断）。 */
    val verified: Boolean,
    val pendingConflict: Boolean,
    val conflictState: String,
    val sourceType: String = "VOICE"
) {
    /**
     * 精简事实文本：优先展示「值」；仅当标签有意义（非空、非通用分类名、非「事实 / 演示数据」占位）且值未以标签开头时
     * 才加「标签：」前缀，避免演示数据或空标签造成冗长片段。
     */
    fun shortText(): String {
        val labelClean = label.trim()
        val valueClean = valueText.trim()
        val genericLabel = labelClean.isEmpty() || labelClean == kind.label ||
            labelClean.startsWith("事实") || labelClean.startsWith("演示数据")
        return when {
            valueClean.isEmpty() -> labelClean
            genericLabel -> valueClean
            valueClean.startsWith(labelClean) -> valueClean
            else -> "$labelClean：$valueClean"
        }
    }

    /** 依据摘要里的事实展示文本。 */
    fun displayText(): String {
        val status = if (verified) "已核对" else if (pendingConflict) "待裁决" else "未核对"
        return "「${shortText().take(28)}」（${kind.label}·$status）"
    }
}

/** 评价词聚合（用于摘要与界面 chips）。 */
data class TermSummary(
    val term: String,
    val category: EvaluationCategory,
    val polarity: EvaluationPolarity,
    val count: Int,
    val weight: Float
) {
    fun chipLabel(): String = "$term×$count"
}

/** 单个评价维度的正负权重。 */
data class CategoryStanceScore(
    val category: EvaluationCategory,
    val positiveWeight: Float,
    val negativeWeight: Float
) {
    val netWeight: Float get() = positiveWeight - negativeWeight
    val totalWeight: Float get() = positiveWeight + negativeWeight
    val dominantPolarity: EvaluationPolarity?
        get() = when {
            positiveWeight > negativeWeight -> EvaluationPolarity.POSITIVE
            negativeWeight > positiveWeight -> EvaluationPolarity.NEGATIVE
            else -> null
        }
}

/** 用户真实立场（由正 / 负向评价权重确定性推断）。 */
enum class UserStance(val label: String, val shortLabel: String) {
    RECOMMEND("总体推荐 · 适合种草", "推荐"),
    LEAN_RECOMMEND("略偏推荐 · 可种草", "略偏推荐"),
    MIXED("褒贬不一 · 又爱又恨", "褒贬不一"),
    NEUTRAL("中性记录 · 无明显评价", "中性"),
    LEAN_AVOID("略偏劝退 · 谨慎参考", "略偏劝退"),
    AVOID("总体劝退 · 建议避坑", "劝退");

    val isPositiveLeaning: Boolean get() = this == RECOMMEND || this == LEAN_RECOMMEND
    val isNegativeLeaning: Boolean get() = this == AVOID || this == LEAN_AVOID
}

/** 单个片段的口述 / 字幕 / 事实评价投影。 */
data class ClipStanceImpression(
    val clipId: Long,
    val orderIndex: Int,
    val positiveWeight: Float,
    val negativeWeight: Float,
    val evidences: List<StanceEvidenceItem>,
    val verifiedFactCount: Int,
    val factCount: Int,
    val pendingConflictCount: Int,
    val isUsableShot: Boolean,
    val hasSpeech: Boolean
) {
    val netWeight: Float get() = positiveWeight - negativeWeight
    val evidenceCount: Int get() = evidences.size
    val negativeDominant: Boolean get() = negativeWeight > positiveWeight && negativeWeight > 0f
    val positiveDominant: Boolean get() = positiveWeight > negativeWeight && positiveWeight > 0f
    val hasBothPolarities: Boolean get() = positiveWeight > 0f && negativeWeight > 0f
    val hasEvidence: Boolean get() = evidences.isNotEmpty()
}

/** 立场抽取与推断结果。 */
data class StanceReport(
    val stance: UserStance,
    val confidence: Int,
    val positiveWeight: Float,
    val negativeWeight: Float,
    val positiveShare: Float,
    val evidences: List<StanceEvidenceItem>,
    val clipImpressions: List<ClipStanceImpression>,
    val categoryScores: List<CategoryStanceScore>,
    val factSupports: List<FactSupportItem>,
    val topPositiveTerms: List<TermSummary>,
    val topNegativeTerms: List<TermSummary>,
    val summaryLine: String,
    val stanceLine: String,
    val gaps: List<String>
) {
    val totalWeight: Float get() = positiveWeight + negativeWeight
    val hasEvidence: Boolean get() = evidences.isNotEmpty()
    val verifiedFactCount: Int get() = factSupports.count { it.verified }
    val pendingConflictCount: Int get() = factSupports.count { it.pendingConflict }
    val unverifiedFactCount: Int get() = factSupports.count { !it.verified && !it.pendingConflict }

    fun impressionOf(clipId: Long): ClipStanceImpression? = clipImpressions.firstOrNull { it.clipId == clipId }
}

/** 版本依据文案的来源标注（端侧规则 / 云端优化）。 */
object VersionBasisSource {
    const val LOCAL: String = "LOCAL_RULES"
    const val CLOUD_PREFIX: String = "CLOUD:"

    fun cloud(model: String): String = CLOUD_PREFIX + model.trim().ifBlank { "云端模型" }

    fun isCloud(source: String): Boolean = source.startsWith(CLOUD_PREFIX)

    fun modelOf(source: String): String = if (isCloud(source)) source.removePrefix(CLOUD_PREFIX).trim() else ""

    fun label(source: String): String =
        if (isCloud(source)) "云端优化（${modelOf(source).ifBlank { "未知模型" }}）" else "端侧规则（离线）"
}

/**
 * 版本依据文案的三元状态（当前文案 / 来源标注 / 端侧基线）：
 * 云端优化只改写「当前文案 + 来源」并保留端侧基线；回退只恢复端侧基线文案与离线来源。
 * 纯值对象，仓库层直接用它完成落库前的状态转换，JVM 单测可验证「优化 → 可回退 → 回退」全过程。
 */
data class VersionBasisState(
    val basisSummary: String,
    val basisSource: String = VersionBasisSource.LOCAL,
    val localBasisSummary: String = ""
) {
    /** 写入本次云端优化结果并标注来源；首次优化时把当前端侧文案记为基线（或使用调用方提供的基线）。 */
    fun applyCloud(cloudSummary: String, cloudSource: String, baseline: String? = null): VersionBasisState {
        val resolvedBaseline = baseline?.takeIf { it.isNotBlank() }
            ?: localBasisSummary.takeIf { it.isNotBlank() }
            ?: basisSummary
        return VersionBasisState(
            basisSummary = cloudSummary,
            basisSource = if (VersionBasisSource.isCloud(cloudSource)) cloudSource else VersionBasisSource.cloud(cloudSource),
            localBasisSummary = resolvedBaseline
        )
    }

    /** 回退为端侧规则文案与离线来源；没有端侧基线时返回 null（调用方如实提示无法回退）。 */
    fun rollbackToLocal(): VersionBasisState? {
        if (localBasisSummary.isBlank()) return null
        return VersionBasisState(
            basisSummary = localBasisSummary,
            basisSource = VersionBasisSource.LOCAL,
            localBasisSummary = localBasisSummary
        )
    }
}

/** 立场抽取与版本规划的纯输入 · 片段（与 Room 实体解耦）。 */
data class StanceClipInput(
    val clipId: Long,
    val orderIndex: Int,
    val durationMs: Long,
    val trimStartMs: Long = 0L,
    /** 0 表示到片段结尾（与 ClipEntity.trimEndMs 口径一致）。 */
    val trimEndMs: Long = 0L,
    val shotType: String = "MEDIUM",
    val includeInEdit: Boolean = true,
    val userLocked: Boolean = false,
    /** 与拍后缺口报告 / 导演笔记一致的口径：用户标 GOOD 可用 / NEEDS_RETRY 不可用，未标时按三项画质分判定。 */
    val qualityUsable: Boolean = true,
    val sharpnessScore: Int = 60,
    val exposureScore: Int = 60,
    val stabilityScore: Int = 60,
    val voiceNote: String = "",
    /** 逐句时间轴字幕（中文）优先；没有时由调用方填字幕草稿。 */
    val subtitleText: String = "",
    val subtitleEn: String = "",
    val speed: Float = 1.0f,
    val transitionType: String = "NONE",
    val volumeGain: Float = 1.0f,
    /** 片段当前的选段依据（用户锁定片段保持原样时原样带回）。 */
    val selectionReason: String = ""
)

/** 立场抽取与版本规划的纯输入 · 事实核对条目。 */
data class StanceFactInput(
    val factId: Long,
    val clipId: Long? = null,
    val category: String = "OTHER",
    val label: String = "",
    val valueText: String = "",
    val verified: Boolean = false,
    val conflictState: String = "NONE",
    val sourceType: String = "VOICE"
)

/** 立场抽取输入。 */
data class StanceInput(
    val clips: List<StanceClipInput>,
    val facts: List<StanceFactInput> = emptyList()
)

/** 版本规划输入。 */
data class StancePlannerInput(
    val projectTitle: String = "",
    val clips: List<StanceClipInput>,
    val facts: List<StanceFactInput> = emptyList(),
    /** 生成序号：0 为首次生成；>0 时按奇偶轮换开场钩子 / 转场，供「重新生成」产生可见变化。 */
    val seed: Int = 0
)

/** 三种叙事版本角色（复用现有 NarrativeStyle 与 AudiencePreset 一材多剪机制）。 */
enum class StanceVersionRole(
    val displayName: String,
    val shortTag: String,
    val style: NarrativeStyle,
    val preset: AudiencePreset,
    val bgmTrack: BgmTrack,
    val colorLut: ColorLutPreset
) {
    GUIDE_SEED(
        "种草攻略版", "种草", NarrativeStyle.GUIDE, AudiencePreset.PUBLIC_GUIDE,
        BgmTrack.CAFE_LOFI, ColorLutPreset.CAFE_WARM
    ),
    HONEST_ROAST(
        "真实吐槽版", "吐槽", NarrativeStyle.HUMOR, AudiencePreset.FRIENDS_FUN,
        BgmTrack.CAMPUS_UPBEAT, ColorLutPreset.ORIGINAL
    ),
    HEALING_DIARY(
        "治愈日记版", "日记", NarrativeStyle.DIARY, AudiencePreset.PERSONAL_DIARY,
        BgmTrack.CITY_CHILL, ColorLutPreset.FILM_DAILY
    );

    companion object {
        /** 非立场衍生版本（手动 / 旧版）返回 null。 */
        fun fromNameSafe(raw: String?): StanceVersionRole? = entries.firstOrNull { it.name == raw }
    }
}

/** 版本规划中的单段编辑指令（绝对取值，可直接写回 ClipEntity）。 */
data class PlannedClipEdit(
    val clipId: Long,
    val timelineOrder: Int,
    val includeInEdit: Boolean,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val speed: Float,
    val transitionType: String,
    val volumeGain: Float,
    val selectionReason: String,
    /** 本版角色标签：开场钩子 / 吐槽爆点 / 氛围记录 / 剪掉 … */
    val roleTag: String
) {
    /** 与 saveTimelineVersion / VersionCompareLogic 相同的成片时长口径。 */
    val playDurationMs: Long
        get() {
            val span = (trimEndMs - trimStartMs).coerceAtLeast(MIN_SOURCE_SPAN_MS)
            return (span / speed.coerceIn(SPEED_MIN, SPEED_MAX)).toLong().coerceAtLeast(MIN_CLIP_PLAY_MS)
        }

    companion object {
        const val SPEED_MIN = 0.5f
        const val SPEED_MAX = 2.0f
        const val MIN_SOURCE_SPAN_MS = 500L
        const val MIN_CLIP_PLAY_MS = 300L
    }
}

/** 单个版本的依据摘要（用了哪些口述评价 / 事实、选段与编排、口径提示）。 */
data class VersionBasisSummary(
    val stanceLabel: String,
    val positiveWeight: Float,
    val negativeWeight: Float,
    val confidence: Int,
    /** 例如：口述场记「这家真的很好吃」→ 好吃（口味·正向）。 */
    val usedEvaluations: List<String>,
    /** 例如：事实核对「人均：38 元」（价格·已核对）。 */
    val usedFacts: List<String>,
    val selectionNotes: List<String>,
    val caveats: List<String>,
    val highlightClipIds: List<Long> = emptyList(),
    val excludedClipIds: List<Long> = emptyList()
) {
    val headline: String
        get() = "$stanceLabel · 正向 ${fmt(positiveWeight)} / 负向 ${fmt(negativeWeight)} · 置信 $confidence%"

    /** 落库 / 界面展示用的多行纯文本依据摘要。 */
    fun toStorageText(): String = buildString {
        appendLine("【立场】$headline")
        appendLine("【用了哪些口述评价】")
        if (usedEvaluations.isEmpty()) {
            appendLine("· 未引用评价词（口述 / 字幕 / 事实核对中无明确评价）")
        } else {
            usedEvaluations.forEach { appendLine("· $it") }
        }
        appendLine("【用了哪些事实】")
        if (usedFacts.isEmpty()) {
            appendLine("· 无已核对事实可作为依据")
        } else {
            usedFacts.forEach { appendLine("· $it") }
        }
        appendLine("【选段与编排】")
        selectionNotes.forEach { appendLine("· $it") }
        appendLine("【口径与提示】")
        caveats.forEach { appendLine("· $it") }
    }.trim()

    companion object {
        fun fmt(value: Float): String = String.format(Locale.US, "%.1f", value)
    }
}

/** 单个叙事版本草稿的完整规划（纯值，可 JVM 单测）。 */
data class StanceVersionPlan(
    val role: StanceVersionRole,
    /** 按数据调整后的版本名（如「真实吐槽版 / 轻松吐槽版 / 实用攻略版」），≤ 20 字。 */
    val versionName: String,
    val narrativeStyle: NarrativeStyle,
    val preset: AudiencePreset,
    val bgmTrack: BgmTrack,
    val colorLut: ColorLutPreset,
    val targetDurationSec: Int,
    val clips: List<PlannedClipEdit>,
    val basis: VersionBasisSummary,
    val totalDurationMs: Long,
    val includedCount: Int,
    val excludedCount: Int,
    val hookClipId: Long? = null,
    val sourceLabel: String = VersionBasisSource.label(VersionBasisSource.LOCAL)
) {
    val basisText: String get() = basis.toStorageText()
}

/** 一次「一键衍生」的 3 个版本规划结果。 */
data class StanceVersionPlanSet(
    val report: StanceReport,
    val plans: List<StanceVersionPlan>,
    val recommendedRole: StanceVersionRole,
    val recommendedReason: String,
    val seed: Int = 0
) {
    val recommendedPlan: StanceVersionPlan?
        get() = plans.firstOrNull { it.role == recommendedRole } ?: plans.firstOrNull()

    fun planOf(role: StanceVersionRole): StanceVersionPlan? = plans.firstOrNull { it.role == role }

    /** 保存顺序：非推荐版本先、推荐版本最后（最后保存的成为当前时间线）。 */
    fun applyOrder(): List<StanceVersionPlan> = plans.sortedBy { if (it.role == recommendedRole) 1 else 0 }

    fun summaryNote(): String {
        val names = plans.joinToString(" / ") { it.versionName }
        val applied = recommendedPlan?.versionName ?: "—"
        return "已按口述立场「${report.stance.label}」衍生 ${plans.size} 个版本：$names；默认应用「$applied」，可查看依据摘要或 A/B 对比挑版本"
    }
}
