package com.cuelens.app.edge.narrative

import com.cuelens.app.model.FactCheckDraft
import com.cuelens.app.model.NarrativeBeat
import com.cuelens.app.model.NarrativePlanResult
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.ShotType

/**
 * 端侧小模型离线叙事规划（可插拔提供器 + 回退）的纯 Kotlin 公共模型，不依赖 Android。
 *
 * 设计要点：
 * - [EdgeNarrativeModelRunner] 是模型前向推理的可插拔边界（输入 system/user 提示词与 JSON Schema，输出原始文本）；
 *   当前构建未集成端侧 GGUF 推理运行时，默认注入 [UnavailableEdgeNarrativeRunner]；
 *   未来接入 llama.cpp JNI / ONNX Runtime GenAI 等只需实现该接口并注入 [EdgeNarrativeProvider]。
 * - [EdgeNarrativeProvider] 负责「构建提示词 → 调 runner → 校验协议」；[EdgeSlmNarrativeProvider] 为默认实现。
 * - [EdgeNarrativePlanner] 把提供器结果与现有离线规则底稿（[NarrativePlanResult]）合并；
 *   任何不可用 / 异常 / 格式校验失败 / 与规则底稿冲突（无保留镜头）都回退到现有端侧规则，
 *   并在 [EdgeNarrativeDraft.fallbackReason] / [EdgeNarrativeDraft.fallbackCode] 如实说明原因。
 * - [EdgeNarrativeDraft.usedEdgeModel] 是界面标注「是否使用了端侧小模型」的唯一事实来源，禁止伪造。
 */

/** 叙事草稿的引擎来源（界面如实标注）。 */
enum class EdgeNarrativeEngineSource(val label: String) {
    /** 真正由端侧小模型生成并通过协议校验（usedEdgeModel = true）。 */
    EDGE_SLM("端侧小模型（离线）"),

    /** 端侧小模型未启用/不可用/输出未通过校验，回退现有端侧规则编排。 */
    EDGE_RULE_FALLBACK("端侧规则（离线）")
}

/** 传给端侧小模型的单段素材输入（只含元数据与真实口述文本，不含视频/音频/图片）。 */
data class EdgeNarrativeClipInput(
    val clipId: Long,
    /** 1 起的拍摄顺序。 */
    val order: Int,
    /** ShotType 枚举名（WIDE / MEDIUM / CLOSE_UP / INTERACTION / TRANSITION / TALKING）。 */
    val shotType: String,
    val durationMs: Long,
    /** 画质综合分（清晰度 0.4 + 曝光 0.25 + 稳定 0.35，与现有离线规则一致）。 */
    val qualityScore: Int,
    val lowQuality: Boolean,
    val voiceNote: String,
    val subtitleDraft: String,
    val locationHint: String
)

/** 已抽取事实（来自真实口述/场记，用于提示词约束与反编造校验语料）。 */
data class EdgeNarrativeFact(
    val categoryLabel: String,
    val value: String,
    val clipId: Long? = null
)

/** 一次离线叙事规划请求（等价于提示词的完整输入）。 */
data class EdgeNarrativeRequest(
    val projectTitle: String,
    val userIntent: String,
    val style: NarrativeStyle,
    /** 0 表示自动。 */
    val targetDurationSec: Int,
    val bgmLabel: String,
    val editInstruction: String,
    val clips: List<EdgeNarrativeClipInput>,
    val facts: List<EdgeNarrativeFact> = emptyList(),
    /** 由本轮剪辑指令明确要求剔除的 clipId（「去掉第 2 段」等）。 */
    val excludedByInstruction: Set<Long> = emptySet()
) {
    val sortedClips: List<EdgeNarrativeClipInput> get() = clips.sortedBy { it.order }
    val clipById: Map<Long, EdgeNarrativeClipInput> get() = clips.associateBy { it.clipId }

    /**
     * 反编造校验的「事实语料」：只包含输入中真实出现过的文本与数字字段。
     * 模型生成的 summary / purpose / subtitle / voiceoverPoints 中出现的任何阿拉伯数字都必须能在语料中找到。
     */
    val sourceCorpus: String by lazy {
        buildString {
            append(projectTitle).append('\n')
            append(userIntent).append('\n')
            append(editInstruction).append('\n')
            append(bgmLabel).append('\n')
            append(style.displayName).append('\n')
            append(style.description).append('\n')
            if (targetDurationSec > 0) append(targetDurationSec).append("秒\n")
            clips.forEach { c ->
                append(c.clipId).append(' ').append(c.order).append(' ')
                append(c.durationMs).append("ms ").append(c.qualityScore).append(' ')
                append(c.shotType).append(' ').append(ShotType.fromNameSafe(c.shotType).label).append('\n')
                append(c.voiceNote).append('\n')
                append(c.subtitleDraft).append('\n')
                append(c.locationHint).append('\n')
            }
            facts.forEach { f ->
                append(f.categoryLabel).append(' ').append(f.value)
                f.clipId?.let { append(' ').append(it) }
                append('\n')
            }
        }
    }
}

/** 分镜/叙事方案中的一项（按叙事顺序）。 */
data class EdgeStoryboardItem(
    val clipId: Long,
    val orderIndex: Int,
    val included: Boolean,
    /** 2-4 字叙事角色：开场 / 环境 / 细节 / 口播 / 亮点 / 过渡 / 收尾 / 备用 等。 */
    val role: String,
    val shotType: ShotType,
    val purpose: String,
    /** 该镜头字幕文案（基于真实口述改写或画面描述，不含编造数字）。 */
    val subtitle: String,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val durationMs: Long,
    /** MODEL 表示由端侧小模型生成；RULE 表示现有离线规则底稿。 */
    val source: String
)

/** 字幕文案条目及其来源。 */
data class EdgeSubtitleCopy(
    val clipId: Long,
    val text: String,
    /** MODEL_COPY / VOICE_NOTE / SUBTITLE_DRAFT。 */
    val source: String
)

/** 端侧叙事方案（分镜/叙事方案 + 口播要点 + 字幕文案）。 */
data class EdgeNarrativePlan(
    val summary: String,
    val storyboard: List<EdgeStoryboardItem>,
    val voiceoverPoints: List<String>,
    val subtitleCopy: List<EdgeSubtitleCopy>
)

/** 带引擎来源与回退说明的叙事草稿（界面展示与测试断言用）。 */
data class EdgeNarrativeDraft(
    val plan: EdgeNarrativePlan,
    val engineSource: EdgeNarrativeEngineSource,
    /** 界面显示的引擎标签；回退时与现有离线规则标签一致。 */
    val engineLabel: String,
    /** 是否真正使用了端侧小模型（唯一事实来源）。 */
    val usedEdgeModel: Boolean,
    val modelId: String = "",
    val modelDisplayName: String = "",
    val promptVersion: String = EdgeNarrativePromptBuilder.PROMPT_VERSION,
    val protocolVersion: String = EdgeNarrativePromptBuilder.PROTOCOL_VERSION,
    /** 未使用端侧模型时的可读原因；使用端侧模型时为 null。 */
    val fallbackReason: String? = null,
    /** 未使用端侧模型时的原因码（RUNTIME_UNAVAILABLE / NO_MODEL / DISABLED / INVALID_JSON / …）。 */
    val fallbackCode: String? = null,
    val latencyMs: Long = 0L,
    val ruleEngineLabel: String = "",
    val ruleSummaryNote: String = "",
    val facts: List<FactCheckDraft> = emptyList()
) {
    val includedCount: Int get() = plan.storyboard.count { it.included }

    /** 界面状态标签：明确区分「已使用端侧小模型」与「未使用端侧模型 · 规则回退」。 */
    val enginePillText: String
        get() = if (usedEdgeModel) "端侧小模型 · 已使用" else "端侧规则（离线）· 未使用端侧模型"

    /** 一句话引擎来源说明（含回退原因），直接展示在 AI 助手卡片与方案面板。 */
    val engineStatusText: String
        get() = if (usedEdgeModel) {
            "引擎来源：$engineLabel · 本机离线生成（$protocolVersion）"
        } else {
            "引擎来源：$engineLabel · 未调用/未采用端侧小模型（${fallbackCode ?: "FALLBACK"}：${fallbackReason ?: "端侧小模型未就绪"}）"
        }

    /**
     * 仅在真正使用端侧小模型时，把草稿转成 [NarrativePlanResult] 供现有编排/透明度面板复用；
     * 回退时原样返回现有离线规则结果，保证行为与原有实现一致。
     */
    fun toNarrativePlanResult(ruleBaseline: NarrativePlanResult): NarrativePlanResult {
        if (!usedEdgeModel) return ruleBaseline
        val beats = plan.storyboard.sortedBy { it.orderIndex }.mapIndexed { idx, item ->
            NarrativeBeat(
                clipId = item.clipId,
                orderIndex = idx,
                reason = "[端侧小模型] ${item.role}：${item.purpose}",
                subtitleDraft = item.subtitle,
                included = item.included,
                trimStartMs = item.trimStartMs,
                trimEndMs = item.trimEndMs
            )
        }
        return NarrativePlanResult(
            beats = beats,
            facts = ruleBaseline.facts,
            engineLabel = engineLabel,
            isOfflineFallback = true,
            summaryNote = "端侧小模型离线叙事规划（$promptVersion）· ${plan.summary}",
            targetDurationSec = ruleBaseline.targetDurationSec,
            beatSynced = ruleBaseline.beatSynced,
            bgmLabel = ruleBaseline.bgmLabel
        )
    }
}

/** 模型推理运行时（可插拔边界）。 */
interface EdgeNarrativeModelRunner {
    val runnerId: String
    val available: Boolean
    val unavailableReason: String?
    /** 执行一次对话补全；返回 [EdgeNarrativeGenerationResult.text] 为模型原始文本，失败时 text=null 且 error 非空。 */
    suspend fun generate(request: EdgeNarrativeGenerationRequest): EdgeNarrativeGenerationResult
}

/** 发给推理运行时的一次生成请求（提示词协议 v1）。 */
data class EdgeNarrativeGenerationRequest(
    val systemPrompt: String,
    val userPrompt: String,
    /** 推荐用 JSON Schema 约束解码（llama.cpp `-jf` / GBNF 等）；运行时可不支持则忽略。 */
    val jsonSchema: String?,
    val maxTokens: Int,
    val temperature: Float,
    /** ChatML 终止符等（由具体运行时决定是否使用）。 */
    val stop: List<String> = listOf("<|im_end|>")
)

data class EdgeNarrativeGenerationResult(
    val text: String?,
    val latencyMs: Long,
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val error: String? = null
)

/** 默认占位运行时：当前构建未集成端侧 GGUF 推理运行时，如实报告不可用原因。 */
class UnavailableEdgeNarrativeRunner(private val reason: String) : EdgeNarrativeModelRunner {
    override val runnerId: String = "unavailable"
    override val available: Boolean = false
    override val unavailableReason: String = reason
    override suspend fun generate(request: EdgeNarrativeGenerationRequest): EdgeNarrativeGenerationResult =
        EdgeNarrativeGenerationResult(text = null, latencyMs = 0L, error = reason)
}

/** 提供器对外如实报告的状态（设置页 / AI 助手 / 单测共用）。 */
data class EdgeNarrativeProviderInfo(
    val providerId: String,
    val displayName: String,
    val enabled: Boolean,
    val modelInstalled: Boolean,
    val runtimeAvailable: Boolean,
    val available: Boolean,
    val modelId: String = "",
    val modelDisplayName: String = "",
    val statusText: String,
    val unavailableReason: String? = null,
    val unavailableCode: String? = null,
    val runtimeReason: String? = null
)

sealed class EdgeNarrativeProviderResult {
    abstract val latencyMs: Long

    data class Success(
        val plan: EdgeNarrativePlan,
        override val latencyMs: Long,
        val promptTokens: Int? = null,
        val completionTokens: Int? = null,
        val rawExcerpt: String? = null
    ) : EdgeNarrativeProviderResult()

    data class Failure(
        val code: String,
        val reason: String,
        override val latencyMs: Long = 0L,
        val rawExcerpt: String? = null
    ) : EdgeNarrativeProviderResult()
}

/** 可插拔的端侧叙事规划提供器。 */
interface EdgeNarrativeProvider {
    val info: EdgeNarrativeProviderInfo
    suspend fun plan(request: EdgeNarrativeRequest): EdgeNarrativeProviderResult
}
