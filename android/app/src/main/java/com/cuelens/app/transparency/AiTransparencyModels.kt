package com.cuelens.app.transparency

/**
 * AI 决策说明（透明度面板）的纯 Kotlin 数据模型。
 *
 * 所有字段均由 [AiTransparencyBuilder] 从项目 / 片段 / 事实核对 / 遥测等真实持久化字段推导，
 * 不含任何推断性“编造”内容；无法确认的来源会显式标注「未标注」或「无记录」。
 */

/**
 * 参与决策或处理的引擎种类。名称沿用工程中真实出现的引擎标签，[leavesDevice] 表示该引擎是否会把数据发往云端。
 */
enum class AiEngineKind(val displayName: String, val leavesDevice: Boolean) {
    /** `FrameMetrics.ENGINE_CV_V1`：拉普拉斯清晰度 / 直方图曝光 / 帧间 SAD 等启发式分析。 */
    EDGE_CV_HEURISTIC("端侧启发式 CV", false),

    /** `FrameMetrics.ENGINE_INT8_V2`：EdgeINT8-MLP + FaceGuard。 */
    EDGE_INT8_MODEL("端侧 INT8 轻量模型 + 人脸守卫", false),

    /** `FrameMetrics.ENGINE_ONNX_CNN_PREFIX`：自研端侧 ONNX INT8 CNN（景别 / 美学，权重由本工程脚本训练并量化）。 */
    EDGE_ONNX_MODEL("端侧自研 ONNX INT8 模型（景别/美学）", false),

    /** Sherpa-ONNX 离线 Paraformer（EdgeOfflineAsrEngine）。 */
    EDGE_OFFLINE_ASR("端侧离线 ASR（开源 Paraformer）", false),

    /** 端侧小模型离线叙事规划（Qwen2.5 GGUF，通过 edge-narrative-v1 协议校验；未通过/不可用时回退离线规则编排）。 */
    EDGE_NARRATIVE_SLM("端侧小模型（离线叙事规划）", false),

    /** `[端侧高光曲线+节拍引擎]` / `[端侧曲线]` / `[节拍卡点]` / `[对话指令]` 等离线规则编排。 */
    OFFLINE_RULE_ORCHESTRATION("离线规则编排", false),

    /** `[端侧本地工具链]`、Media3 Ken Burns / StylizedCard 等本地处理。 */
    LOCAL_TOOLCHAIN("本地工具链（Media3 / 端侧规则）", false),

    /** 用户自带 Key 的云端多模态模型（云端 VLM 精剪 / Tool-Calling / 看图精剪 / Whisper 等）。 */
    CLOUD_VLM("云端 VLM（BYO Key）", true),

    /** 局域网 NSD + HTTP 直传，仅在受邀本地网络传递。 */
    LAN_RELAY("局域网接力", false),

    /** `DemoProjectFactory.DEMO_ENGINE_TAG`：程序生成的演示素材，非真实拍摄。 */
    DEMO_SYNTHETIC("演示数据（程序生成）", false),

    /** 用户在剪辑台手动执行的操作（复制 / 调序 / 分割 / 恢复默认等）。 */
    USER_MANUAL("用户手动操作", false),

    /** 字段为空或「尚未编排」，没有任何引擎记录。 */
    UNLABELED("未标注引擎", false);

    val isCloud: Boolean get() = leavesDevice
}

/**
 * 某类数据在本项目中的上传状态。只描述「有记录 / 可确定」的事实，不用猜测填补空白。
 */
enum class DataFlowStatus(val displayName: String) {
    /** 可确定未上传（例如未配置云端 Key，或代码路径本身不上传）。 */
    NOT_SENT("未上传云端"),

    /** 已配置云端 Key，但本项目没有任何该路径的调用记录。 */
    NO_RECORD("本项目无上传记录"),

    /** 有遥测记录（字节数已知）证明已上传。 */
    SENT("已上传"),

    /** 最近一次编排引擎标签证明该路径已执行，但该路径不记录字节数。 */
    INFERRED("已上传（按编排引擎记录）"),

    /** 发起过云端请求但失败，已回退端侧。 */
    FAILED("已尝试上传但失败");

    val leavesDevice: Boolean
        get() = this == SENT || this == INFERRED || this == FAILED
}

/**
 * 时间线片段级决策依据。
 */
data class ClipDecisionItem(
    val clipId: Long,
    /** 时间线顺序（1 起）。 */
    val orderIndex: Int,
    /** 「第 2 段 · 特写/细节」。 */
    val title: String,
    val shotTypeLabel: String,
    val included: Boolean,
    /** 「入选」/「剪掉」。 */
    val decisionLabel: String,
    /** 原始 `ClipEntity.selectionReason`，不做改写。 */
    val reason: String,
    /** 由 reason 前缀 / 已知文案推导的来源，例如「离线规则编排 · 端侧高光曲线」。 */
    val reasonSource: String,
    /** 参与该片段决策/处理的引擎显示名（去重，按出现顺序）。 */
    val engines: List<String>,
    /** 是否有云端引擎参与该片段的决策或字幕处理。 */
    val touchedCloud: Boolean,
    /** 「清晰度 82 · 曝光 75 · 稳定 88」。 */
    val qualityLabel: String,
    /** 「1.2s–3.4s / 原片 4.0s」。 */
    val trimLabel: String,
    /** AI 或时间线工具做过的改编清单（字幕、配音、风格化、动效、文案等）。 */
    val adaptations: List<String>,
    /** 「事实核对 1/2 已确认」/「有待核对事实 2 条」/「无关联事实」。 */
    val factCheckLabel: String,
    val factVerifiedCount: Int,
    val factTotalCount: Int,
    val isDemoData: Boolean,
    /** 素材来源：「现场实拍」/「相册导入」/「照片运镜」/「AI 风格化定格」/「局域网接力」/「演示素材」。 */
    val materialSource: String
)

/**
 * 项目级数据流条目：某一类数据在什么条件下会离开设备、去了哪里、本项目实际状态与证据。
 */
data class ProjectDataFlowItem(
    /** 数据类别，例如「关键帧拼图条」。 */
    val kind: String,
    /** 具体内容与体量。 */
    val payload: String,
    /** 触发条件。 */
    val trigger: String,
    /** 目的地（云端接口 / 局域网 / 不离端）。 */
    val destination: String,
    val status: DataFlowStatus,
    /** 支持该状态判断的证据来源。 */
    val evidence: String
)

/**
 * 自动章节与小标题的决策条目（来源标注 + 起止时间 + 切分依据）。
 */
data class ChapterDecisionItem(
    /** 时间线顺序（1 起）。 */
    val orderIndex: Int,
    val title: String,
    /** 「00:00–00:07」。 */
    val rangeLabel: String,
    /** 「端侧规则（离线）」/「云端优化标题」/「手动编辑」。 */
    val sourceLabel: String,
    val clipCount: Int,
    /** 切分依据原文（[com.cuelens.app.model.StoryChapter.reason]）。 */
    val reason: String
)

/**
 * 项目级 AI 决策说明汇总。
 */
data class AiTransparencyReport(
    val projectTitle: String,
    val isDemoData: Boolean,
    val hasCloudKey: Boolean,
    /** 设置中的云端模型名；未配置 Key 时为空。 */
    val cloudModelLabel: String,
    /** 项目字段 `lastPlanEngine` 原文。 */
    val lastPlanEngine: String,
    /** 本项目是否存在任何会离开设备的数据（含已尝试但失败）。 */
    val anyCloudUpload: Boolean,
    /** 一句话结论：「未上传云端：…」/「本项目曾有数据上传云端」。 */
    val cloudSummary: String,
    val clipItems: List<ClipDecisionItem>,
    val dataFlowItems: List<ProjectDataFlowItem>,
    val aiDisclosureEnabled: Boolean,
    val aiDisclosureLabel: String,
    /** 项目级 AI 改编汇总（含片段数），例如「中英双语字幕（3 段）」。 */
    val aiAdaptationSummary: List<String>,
    val materialSourceLabel: String,
    val bgmSourceLabel: String,
    val factCheckSummary: String,
    /** 本项目出现过的全部引擎（去重）。 */
    val engineSummary: List<String>,
    /** 已知限制 / 口径说明。 */
    val notes: List<String>,
    /** 自动章节与小标题（未生成时为空）。 */
    val chapterItems: List<ChapterDecisionItem> = emptyList(),
    /** 章节来源汇总，例如「[端侧章节规则 v1] · 端侧规则（离线）」；未生成时为「尚未生成章节」。 */
    val chapterSourceLabel: String = "尚未生成章节"
) {
    val includedCount: Int get() = clipItems.count { it.included }
    val excludedCount: Int get() = clipItems.count { !it.included }
}
