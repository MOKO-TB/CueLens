package com.cuelens.app.journey

import com.cuelens.app.compare.CreatorDecisionLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.history.HistorySummaryItem
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.replace.ResolvedPictureReplacement

/**
 * R17 · 创作过程与成果展示 · 纯 Kotlin 数据模型（无 Android 依赖，可 JVM 单测）。
 *
 * 口径（对应任务卡）：
 * - 沿一条真实原句（口述 / 字幕）把「创作意图 → 拍摄 → 选材 → 补拍 → 保留原声 → 用户决策 → 最终结果」串起来；
 * - 证据严格分为四类：[JourneyEvidenceGrade.OBSERVED]（当前可观察状态）、[JourneyEvidenceGrade.TIMESTAMPED]
 *   （确有时间戳的操作）、[JourneyEvidenceGrade.AI_SUGGESTION]（AI / 规则引擎建议）、[JourneyEvidenceGrade.HUMAN]
 *   （人工确认）；旧工程或缺失环节显示「暂无记录」，不倒推缺失操作、不伪造节省时长、不把改动归因给 AI；
 * - 每条可定位证据带 [JourneyLocator]；片段已删除 / 媒体缺失 / 未入剪等失效来源给出 [JourneyEntry.invalidReason]，
 *   不跳转到错误位置；
 * - 不修改任何现有数据、不改变签名回执格式；匿名展示样例由 [CreatorJourneySummary] 单独生成，不冒充签名原件。
 */

/** 证据类型（四类分开展示；「暂无记录」由空分组 / notRecordedReason 表达，不单列为证据）。 */
enum class JourneyEvidenceGrade(val label: String, val shortLabel: String, val rank: Int) {
    OBSERVED("当前可观察状态", "状态", 0),
    TIMESTAMPED("确有时间戳的操作", "时间", 1),
    AI_SUGGESTION("AI / 规则引擎建议", "AI", 2),
    HUMAN("人工确认", "人工", 3)
}

/** 沿原句展开的七个阶段。 */
enum class JourneyStage(val label: String) {
    INTENT("创作意图"),
    CAPTURE("拍摄"),
    SELECTION("选材"),
    RESHOOT("补拍"),
    ORIGINAL_AUDIO("保留原声"),
    DECISION("用户决策"),
    OUTCOME("最终结果")
}

/** 原句当前状态（只按当前工程数据判断，不推断历史）。 */
enum class JourneyQuoteStatus(val label: String, val shortLabel: String) {
    IN_TIMELINE("当前在成片时间线内", "在时间线内"),
    CUT_AWAY("当前被剪掉（时间码落在取景窗口外）", "已被剪掉"),
    CLIP_EXCLUDED("所在片段当前未入剪", "片段未入剪"),
    MEDIA_MISSING("所在片段媒体文件缺失", "媒体缺失")
}

/** 点击有效条目的定位目标（clipId + 成片全局毫秒；sideHint 供版本对比页选择 A/B 侧预览）。 */
data class JourneyLocator(
    val clipId: Long,
    val sourceStartMs: Long? = null,
    val sourceEndMs: Long? = null,
    val globalStartMs: Long? = null,
    val globalEndMs: Long? = null,
    val sideHint: String = "A",
    val label: String = ""
)

/**
 * 一条可追溯证据。
 *
 * [title] / [detail] 供应用内视图展示（可能包含创作者自己的原句、事实值或槽位标题）；
 * 匿名展示样例优先使用 [anonTitle] / [anonDetail] / [anonEvidence]（为 null 表示原文本身已不含自由文本，
 * 可直接输出），[evidence] 只允许出现字段名、枚举名与数值，不得包含路径、原文或自由文本。
 */
data class JourneyEntry(
    val id: String,
    val stage: JourneyStage,
    val grade: JourneyEvidenceGrade,
    val title: String,
    val detail: String,
    val evidence: String,
    val clipRef: Long? = null,
    val timestampMs: Long? = null,
    val timestampBasis: String = "",
    val locator: JourneyLocator? = null,
    val invalidReason: String? = null,
    val anonTitle: String? = null,
    val anonDetail: String? = null,
    val anonEvidence: String? = null
) {
    /** 是否可点击定位（来源仍有效且当前可定位到成片 / 片段）。 */
    val locatable: Boolean get() = locator != null

    /** 是否带失效 / 不可定位提示（仍可点击查看原因）。 */
    val hasInvalidHint: Boolean get() = !locatable && !invalidReason.isNullOrBlank()
}

/** 一个阶段下的证据块；没有任何记录时 [notRecordedReason] 写明「暂无记录」的原因。 */
data class JourneyStageBlock(
    val stage: JourneyStage,
    val entries: List<JourneyEntry>,
    val notRecordedReason: String = ""
) {
    val recorded: Boolean get() = entries.isNotEmpty()
}

/** 一条可追溯原句及其七阶段旅程。 */
data class JourneyQuote(
    val id: String,
    val quoteKey: String,
    val index: Int,
    val clipId: Long,
    val cueId: Long? = null,
    val timedCue: Boolean,
    /** 原句原文（应用内展示；匿名样例不输出）。 */
    val text: String,
    /** 来源标签：逐句字幕时间码 / 片段级场记或字幕草稿。 */
    val sourceLabel: String,
    val sourceStartMs: Long? = null,
    val sourceEndMs: Long? = null,
    val timelineClipIndex: Int = -1,
    val timelineStartMs: Long? = null,
    val timelineEndMs: Long? = null,
    val status: JourneyQuoteStatus,
    val mediaExists: Boolean,
    val stages: List<JourneyStageBlock>
)

/** 过程 / 成果分组（键名尽量与 R13 诊断的规范 key 对齐，便于集成时共用一个问题口径）。 */
data class JourneySection(
    val key: String,
    val title: String,
    val entries: List<JourneyEntry>,
    val summary: String = "",
    val notRecordedReason: String = ""
) {
    val recorded: Boolean get() = entries.isNotEmpty()
}

data class JourneyGradeCount(
    val grade: JourneyEvidenceGrade,
    val count: Int
)

data class CreatorJourneyReport(
    val projectId: Long,
    val generatedAtMs: Long,
    val isDemoData: Boolean,
    val headline: String,
    val quotes: List<JourneyQuote>,
    val defaultQuoteId: String?,
    val sections: List<JourneySection>,
    val gradeCounts: List<JourneyGradeCount>,
    val notes: List<String>,
    val hasAnyEvidence: Boolean
) {
    val recordedStageCount: Int
        get() = quotes.firstOrNull { it.id == defaultQuoteId }?.stages?.count { it.recorded } ?: 0

    val totalEntryCount: Int get() = gradeCounts.sumOf { it.count }
}

/** 待确认补拍任务的只读证据（由持久化待办映射，避免引擎直接依赖存储层）。 */
data class PendingReshootEvidence(
    val taskId: String = "",
    val title: String = "",
    val slotId: Long? = null,
    val replaceClipId: Long? = null,
    val candidateClipId: Long? = null,
    val previousClipId: Long? = null,
    val nextClipId: Long? = null,
    val anchorKind: String? = null,
    val anchorClipId: Long? = null,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val quoteKey: String? = null,
    val quoteClipId: Long? = null,
    val quoteCueId: Long? = null,
    val quoteSourceStartMs: Long? = null,
    val quoteSourceEndMs: Long? = null,
    val quoteText: String = ""
)

/** 原话 → 已采用补充画面的关联证据（任务卡 04/07 的共享关联，带确认时间戳）。 */
data class QuoteAssociationEvidence(
    val associationId: String = "",
    val quoteKey: String = "",
    val quoteClipId: Long = 0L,
    val quoteCueId: Long? = null,
    val quoteSourceStartMs: Long? = null,
    val quoteSourceEndMs: Long? = null,
    val quoteText: String = "",
    val insertedClipId: Long = 0L,
    val candidateClipId: Long = 0L,
    val insertedRangeStartMs: Long = 0L,
    val insertedRangeEndMs: Long = 0L,
    val durationIncrementMs: Long = 0L,
    val createdAtMs: Long = 0L
)

/** 不落 Room 的只读补充证据（待预览补拍待办、原话↔补充画面关联）。 */
data class CreatorJourneyExtras(
    val pendingReshoot: PendingReshootEvidence? = null,
    val quoteAssociations: List<QuoteAssociationEvidence> = emptyList()
)

/**
 * 引擎输入：全部来自现有只读数据与由界面传入的文件存在性判断（纯 JVM 可构造）。
 * 缺失的字段保持 null / 空列表，引擎会显示「暂无记录」而不是推断。
 */
data class CreatorJourneyInput(
    val project: ProjectEntity?,
    val clips: List<ClipEntity> = emptyList(),
    val cues: List<SubtitleCueEntity> = emptyList(),
    val facts: List<FactCheckEntity> = emptyList(),
    val telemetry: List<TelemetryRecordEntity> = emptyList(),
    val slots: List<ShotSlotEntity> = emptyList(),
    val gapReport: PostShootGapReport? = null,
    val versions: List<TimelineVersionEntity> = emptyList(),
    val pictureReplacements: List<ResolvedPictureReplacement> = emptyList(),
    val meaningReport: MeaningCheckReport? = null,
    val historySummaries: List<HistorySummaryItem> = emptyList(),
    val undoCount: Int = 0,
    val redoCount: Int = 0,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val canRollbackVersionSwitch: Boolean = false,
    val extras: CreatorJourneyExtras = CreatorJourneyExtras(),
    /** 最近一次成片候选路径（仅用于存在性 / 大小 / 修改时间判断，不进入任何输出文本）。 */
    val exportedOutputPath: String? = null,
    /** null 表示未检查；false 表示路径已不在本机（移动 / 删除 / 被清理）。 */
    val exportFileExists: Boolean? = null,
    val exportFileSizeBytes: Long? = null,
    val exportFileModifiedAtMs: Long? = null,
    val linkedReceiptNo: String? = null,
    val linkedReceiptIssuedAtMs: Long? = null,
    /** 版本对比页当前所选 A/B 的创作者决定报告（只读；从回执进入时为 null）。 */
    val decisionReport: CreatorDecisionLogic.CreatorDecisionReport? = null,
    /** 片段媒体文件是否存在；默认 true（测试 / 纯逻辑调用方可注入缺失场景）。 */
    val mediaExists: (String) -> Boolean = { true },
    val generatedAtMs: Long = 0L
)
