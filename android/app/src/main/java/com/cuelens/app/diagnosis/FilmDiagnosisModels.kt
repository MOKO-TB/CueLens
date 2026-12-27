package com.cuelens.app.diagnosis

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.prepublish.PrePublishCheckInput
import com.cuelens.app.prepublish.PrePublishPlatform
import com.cuelens.app.receipt.LinkedExportInfo
import com.cuelens.app.replace.ResolvedPictureReplacement

/**
 * R13 ·「成片诊断」独立汇总模型（纯 Kotlin，无 Android / Compose 依赖，可 JVM 单测）。
 *
 * 定位：把散落在发布前规则总检、导出前规则质检、原意检查、导演笔记、素材文件检查与敏感扫描记录里的
 * 提示，汇总成一份「阻断 / 建议 / 未检查」三组清单，并把同一问题的多个来源合并显示、保留原始依据。
 *
 * 边界：
 * - 只读取已有检查结果与本地真实字段，不调用模型、不联网、不上传媒体；
 * - 不编造综合分，也不把「尚未运行 / 尚未扫描」写成通过；
 * - 规则检测与云端建议分开标识；本模型不改变既有导出 / 分享门禁与检测引擎口径；
 * - 每条问题带稳定 ID、工程、片段、时间范围、严重度、原因与可执行动作，动作优先复用剪辑台已有回调。
 */

/** 三组严重度：会挡住导出 / 建议处理 / 还没检查。 */
enum class DiagnosisGroup(val label: String) {
    BLOCKING("阻断"),
    ADVISORY("建议"),
    UNCHECKED("未检查")
}

/** 诊断来源：规则检测与云端建议分开标识（[isCloud]）。 */
enum class DiagnosisSource(val label: String, val isCloud: Boolean = false) {
    PREPUBLISH_RULE("发布前规则总检"),
    EXPORT_QA_RULE("导出前规则质检"),
    SENSITIVE_SCAN_RULE("敏感扫描记录"),
    MEDIA_FILE_RULE("素材文件检查"),
    MEANING_RULE("原意检查（规则）"),
    DIRECTOR_NOTES("导演笔记（规则启发式）"),
    CLOUD_ADVICE("云端建议", isCloud = true);

    val kindLabel: String get() = if (isCloud) "云端建议" else "规则检测"
}

/**
 * 可执行动作类型：优先对应剪辑台已有定位 / 打开面板回调。
 * 无法可靠定位到片段或原句时，引擎会把动作直接降级为对应面板，并在 [DiagnosisItem.locationNote] 说明原因。
 */
enum class DiagnosisActionKind(val label: String) {
    LOCATE_CLIP("定位片段"),
    LOCATE_ORIGINAL_SENTENCE("到原句"),
    OPEN_MEANING("打开原意检查"),
    OPEN_FACT_LEDGER("打开事实账本"),
    OPEN_FACT_PANEL("去核对事实"),
    OPEN_AI_DISCLOSURE("去 AI 声明设置"),
    OPEN_REDACTION("去脱敏"),
    OPEN_SUBTITLE("去字幕编辑"),
    OPEN_TIMELINE("去时间轴"),
    OPEN_BGM("去配乐设置"),
    OPEN_RIGHTS_RECEIPT("去权益回执"),
    OPEN_CREATION_RECEIPT("去创作回执"),
    OPEN_PUBLISH_CONDITIONS("查看发布条件"),
    SCAN_MEDIA("扫描素材"),
    RESELECT_PICTURE("重选画面"),
    OPEN_DIRECTOR_PANEL("查看导演笔记"),
    NONE("")
}

/** 可执行动作：目标片段 / 成片全局时间 / 换画面关联；不改变任何数据，只做导航或打开既有面板。 */
data class DiagnosisAction(
    val kind: DiagnosisActionKind,
    val label: String,
    val clipId: Long? = null,
    /** 成片全局时间（毫秒）；用于预览播放器跳转。 */
    val timelineGlobalMs: Long? = null,
    /** 换画面关联 ID（仅 [DiagnosisActionKind.RESELECT_PICTURE] 使用）。 */
    val associationId: String? = null
)

/** 原始依据：保留某个检测源对同一问题的原始条目、原状态与原文，便于追溯（不因合并而丢失）。 */
data class DiagnosisEvidence(
    val source: DiagnosisSource,
    val sourceItemId: String,
    val originalStatus: String,
    val summary: String,
    val detailLines: List<String> = emptyList()
)

/** 一条成片诊断问题（不同来源报同一问题时合并为一条，[evidence] 保留全部原始依据）。 */
data class DiagnosisItem(
    /** 稳定 ID：由问题类别（必要时含片段 ID / 原句 findingId / 笔记 ID）确定性生成。 */
    val id: String,
    val projectId: Long?,
    val group: DiagnosisGroup,
    val title: String,
    val reason: String,
    val evidence: List<DiagnosisEvidence>,
    val action: DiagnosisAction? = null,
    val clipId: Long? = null,
    /** 片段在启用时间线中的序号（从 1 开始）；无片段定位时为 null。 */
    val clipNumber: Int? = null,
    /** 成片全局时间范围（毫秒）。 */
    val timelineStartMs: Long? = null,
    val timelineEndMs: Long? = null,
    /** 原片 / 原句时间范围（毫秒）；与成片时间不同口径时用于说明。 */
    val sourceStartMs: Long? = null,
    val sourceEndMs: Long? = null,
    /** 是否已可靠定位到具体片段 / 原句；false 时动作已降级为对应面板。 */
    val locationReliable: Boolean = true,
    /** 定位说明：可靠时为定位口径，不可靠时说明原因与将打开的面板。 */
    val locationNote: String = "",
    /** 原始风险 / 优先级标签（如原意「高风险」、导演笔记「优先处理」）；无则 null。 */
    val riskLabel: String? = null
) {
    val sources: List<DiagnosisSource> get() = evidence.map { it.source }.distinct()
    val sourceLabels: List<String> get() = sources.map { it.label }
    val hasCloudSource: Boolean get() = evidence.any { it.source.isCloud }
    val hasRuleSource: Boolean get() = evidence.any { !it.source.isCloud }
    /** 规则检测 / 云端建议分开标识。 */
    val sourceKindLabel: String get() = if (hasCloudSource && !hasRuleSource) "云端建议" else "规则检测"
    val severityLabel: String get() = group.label
}

/** 成片诊断汇总报告（不含综合分，只给三组计数与结论句）。 */
data class FilmDiagnosisReport(
    val projectId: Long?,
    val projectTitle: String,
    val generatedAtMs: Long,
    val items: List<DiagnosisItem>,
    val totalDurationMs: Long,
    val includedClipCount: Int
) {
    val blockingItems: List<DiagnosisItem> get() = items.filter { it.group == DiagnosisGroup.BLOCKING }
    val advisoryItems: List<DiagnosisItem> get() = items.filter { it.group == DiagnosisGroup.ADVISORY }
    val uncheckedItems: List<DiagnosisItem> get() = items.filter { it.group == DiagnosisGroup.UNCHECKED }
    val blockingCount: Int get() = blockingItems.size
    val advisoryCount: Int get() = advisoryItems.size
    val uncheckedCount: Int get() = uncheckedItems.size

    /** 三组中优先展示的组：阻断 > 未检查 > 建议；全部为空时 null。 */
    val overallGroup: DiagnosisGroup?
        get() = when {
            blockingCount > 0 -> DiagnosisGroup.BLOCKING
            uncheckedCount > 0 -> DiagnosisGroup.UNCHECKED
            advisoryCount > 0 -> DiagnosisGroup.ADVISORY
            else -> null
        }

    val headline: String
        get() = when {
            blockingCount > 0 -> buildString {
                append("有 $blockingCount 项会挡住导出")
                val rest = buildList {
                    if (advisoryCount > 0) add("$advisoryCount 条建议")
                    if (uncheckedCount > 0) add("$uncheckedCount 项还没检查")
                }
                if (rest.isNotEmpty()) append("；另有 ${rest.joinToString("、")}")
            }
            uncheckedCount > 0 -> buildString {
                append("未发现阻断项；有 $uncheckedCount 项还没检查（未检查不代表通过）")
                if (advisoryCount > 0) append("，另有 $advisoryCount 条建议")
            }
            advisoryCount > 0 -> "未发现阻断项；有 $advisoryCount 条建议，可按需处理"
            else -> "已检查项未发现问题"
        }

    fun itemsOf(group: DiagnosisGroup): List<DiagnosisItem> = items.filter { it.group == group }

    companion object {
        const val ADVISORY_NOTE: String =
            "本页只汇总已有检查结果，仅作提示与定位，不改变既有导出门禁；未检查项不代表通过；不会因打开本页自动上传媒体或发起云端分析。"
    }
}

/** 素材文件存在性检查结果（由调用方用真实文件系统探测后传入，保持引擎纯函数、可单测）。 */
data class MediaFileCheck(
    val checked: Boolean = false,
    val missingClipIds: Set<Long> = emptySet(),
    val checkedClipCount: Int = 0
) {
    companion object {
        /**
         * 对启用片段做一次源文件探测（非空、存在、是文件且长度 > 0，与导出器 LocalTimelineExporter 的判定一致）。
         * 只读，不修改任何文件。
         */
        fun inspect(clips: List<ClipEntity>, fileExists: (String) -> Boolean): MediaFileCheck {
            val included = clips.filter { it.includeInEdit }
            val missing = included.filter { clip ->
                val path = clip.filePath.trim()
                path.isEmpty() || !runCatching { fileExists(path) }.getOrDefault(false)
            }.map { it.id }.toSet()
            return MediaFileCheck(checked = true, missingClipIds = missing, checkedClipCount = included.size)
        }
    }
}

/** 云端建议状态：默认未运行；本页不会自动发起云端分析或上传媒体。 */
data class CloudAdviceState(
    val hasValidKey: Boolean = false,
    val checked: Boolean = false,
    val summary: String = ""
)

/**
 * 成片诊断输入：复用各检测引擎的真实输入字段，并补充「哪些检查已运行」的显式状态。
 * [meaningChecked] / [mediaFileCheck] / [storyArcReport] / [cloudAdvice] 用于区分「未运行」与「通过」。
 */
data class FilmDiagnosisInput(
    val project: ProjectEntity?,
    val clips: List<ClipEntity> = emptyList(),
    val facts: List<FactCheckEntity> = emptyList(),
    val cues: List<SubtitleCueEntity> = emptyList(),
    val motions: List<MotionOverlayEntity> = emptyList(),
    val sfx: List<SfxEventEntity> = emptyList(),
    val aiDisclosureEnabled: Boolean = true,
    val sensitiveRedactionEnabled: Boolean = true,
    val hasValidKey: Boolean = false,
    val platform: PrePublishPlatform = PrePublishPlatform.GENERAL,
    val exportedVideoPath: String? = null,
    val linkedExport: LinkedExportInfo? = null,
    val crossClipConflicts: List<String> = emptyList(),
    val pictureReplacements: List<ResolvedPictureReplacement> = emptyList(),
    val meaningReport: MeaningCheckReport? = null,
    val meaningChecked: Boolean = meaningReport != null,
    val storyArcReport: StoryArcReport? = null,
    val reframeModeName: String = "CENTER",
    val mediaFileCheck: MediaFileCheck = MediaFileCheck(checked = false),
    val cloudAdvice: CloudAdviceState = CloudAdviceState(),
    val generatedAtMs: Long = System.currentTimeMillis()
) {
    /** 复用既有「发布前合规总检」输入口径，不改变其规则。 */
    fun toPrePublishCheckInput(
        platform: PrePublishPlatform = this.platform,
        generatedAtMs: Long = this.generatedAtMs
    ): PrePublishCheckInput = PrePublishCheckInput(
        project = project,
        clips = clips,
        facts = facts,
        cues = cues,
        motions = motions,
        sfx = sfx,
        aiDisclosureEnabled = aiDisclosureEnabled,
        sensitiveRedactionEnabled = sensitiveRedactionEnabled,
        hasValidKey = hasValidKey,
        platform = platform,
        exportedVideoPath = exportedVideoPath,
        linkedExport = linkedExport,
        crossClipConflicts = crossClipConflicts,
        pictureReplacements = pictureReplacements,
        meaningReport = if (meaningChecked) meaningReport else null,
        generatedAtMs = generatedAtMs
    )
}
