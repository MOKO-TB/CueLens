package com.cuelens.app.receipt

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.model.StoryChapter

/**
 * 可验证创作回执 / 成片数据护照 · 纯 Kotlin 数据模型（无 Android 依赖，可 JVM 单测）。
 *
 * 设计口径：
 * - 回执是「成片数据护照」：项目与成片摘要、实际使用源素材（文件名 / 时长 / SHA-256）、
 *   沿用「AI 决策说明」透明度面板真实引擎标签的 AI 参与环节与声明、已核对 / 未核对事实、
 *   章节时间戳、配乐与素材来源、生成时间与工具版本；
 * - 所有哈希均为 SHA-256；不输出本机绝对路径、账号、密钥或设备标识；
 * - 无法获取的文件、未导出的成片、未写入 MP4 的元数据都会如实标注状态，不填充假哈希。
 */

/** 文件摘要状态（缺失 / 不可读 / 尚未导出均不伪造哈希）。 */
enum class ReceiptDigestStatus(val label: String) {
    HASHED("已计算"),
    MISSING("文件缺失"),
    UNREADABLE("无法读取"),
    NOT_EXPORTED("尚未导出")
}

/** 单个本机文件的整文件摘要（只记录文件名，不记录本机目录）。 */
data class ReceiptFileDigest(
    val fileName: String,
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
    val status: ReceiptDigestStatus = ReceiptDigestStatus.HASHED,
    val detail: String = ""
) {
    val hasHash: Boolean get() = status == ReceiptDigestStatus.HASHED && !sha256.isNullOrBlank()
    val isExported: Boolean get() = status != ReceiptDigestStatus.NOT_EXPORTED
}

/** 工具版本信息（Android 层从 PackageManager 读取真实 versionName / versionCode）。 */
data class ReceiptToolVersion(
    val appName: String = "CueLens 随拍场记",
    val platform: String = "Android",
    val versionName: String,
    val versionCode: Int,
    val receiptSchema: String = CreationReceiptBuilder.RECEIPT_SCHEMA_ID
) {
    val versionLabel: String get() = "$appName $platform $versionName（versionCode $versionCode）"
}

/** 写入 / 声明于 MP4 元数据中的一项文本键值（mdta key-value）。 */
data class Mp4MetadataEntry(
    val key: String,
    val value: String
)

/**
 * 某次导出时写入 MP4 metadata 的回执信息（由 ViewModel 在导出开始前生成，
 * 导出成功后按成片路径持久化到 [com.cuelens.app.data.ExportReceiptStore]）。
 */
data class LinkedExportInfo(
    val receiptNo: String,
    val issuedAtMs: Long,
    val metadataEntries: List<Mp4MetadataEntry>
)

/**
 * 回执构建的纯数据输入。Android 层只需把真实数据库字段、本地文件路径与工具版本传入。
 */
data class CreationReceiptRequest(
    val project: ProjectEntity,
    val clips: List<ClipEntity>,
    val facts: List<FactCheckEntity> = emptyList(),
    val motions: List<MotionOverlayEntity> = emptyList(),
    val sfx: List<SfxEventEntity> = emptyList(),
    val cues: List<SubtitleCueEntity> = emptyList(),
    val telemetry: List<TelemetryRecordEntity> = emptyList(),
    val hasValidKey: Boolean,
    val cloudModel: String = "",
    val aiDisclosureEnabled: Boolean,
    val chapters: List<StoryChapter> = emptyList(),
    val chapterEngineLabel: String = "",
    val chapterIsCloudRefined: Boolean = false,
    val tool: ReceiptToolVersion,
    val generatedAtMs: Long = System.currentTimeMillis(),
    /** 目标成片本机路径（用于计算成片整文件 SHA-256）；为空表示尚未导出成片。 */
    val exportedVideoPath: String? = null,
    /** 该成片导出时写入 MP4 metadata 的回执信息；为空表示没有可核验的写入记录。 */
    val linkedExport: LinkedExportInfo? = null,
    val voiceEnhanceDspEnabled: Boolean = false
)

data class ReceiptProjectSummary(
    val title: String,
    val templateCode: String,
    val templateLabel: String,
    val intent: String,
    val narrativeStyleCode: String,
    val narrativeStyleLabel: String,
    val isDemoData: Boolean,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

data class ReceiptExportedVideo(
    val digest: ReceiptFileDigest,
    val modifiedAtMs: Long?,
    val linkedReceiptNo: String?
) {
    val exported: Boolean get() = digest.isExported
}

data class ReceiptFinalCutSummary(
    val durationMs: Long,
    val includedClipCount: Int,
    val excludedClipCount: Int,
    val aspectRatioCode: String,
    val aspectRatioLabel: String,
    val resolutionLabel: String,
    val colorLutCode: String,
    val colorLutLabel: String,
    val subtitleStyleCode: String,
    val subtitleStyleLabel: String,
    val subtitleCueCount: Int,
    val subtitleClipCount: Int,
    val motionCount: Int,
    val sfxCount: Int,
    val bgmTrackCode: String,
    val bgmDisplayName: String,
    val sharingScopeCode: String,
    val sharingScopeLabel: String,
    val passerbyBlurEnabled: Boolean,
    val manualRedactionClipCount: Int,
    val voiceEnhanceDspEnabled: Boolean,
    val aiBadgeBurned: Boolean,
    val exportedVideo: ReceiptExportedVideo
)

data class ReceiptSourceItem(
    val index: Int,
    val clipId: Long,
    val timelineOrder: Int,
    val shotTypeLabel: String,
    val fileName: String,
    val durationMs: Long,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val timelineDurationMs: Long,
    val speedLabel: String,
    val sizeBytes: Long,
    val sha256: String?,
    val hashStatus: ReceiptDigestStatus,
    val hashDetail: String,
    val materialSource: String,
    val contributor: String,
    val demoSource: Boolean
)

data class ReceiptBgmInfo(
    val trackCode: String,
    val displayName: String,
    val bpm: Int,
    val customImported: Boolean,
    val customName: String,
    val sourceLabel: String,
    val licenseNote: String
)

data class ReceiptAiDeclaration(
    val enabled: Boolean,
    val label: String,
    val mp4Embedded: Boolean
)

data class ReceiptDataFlowItem(
    val kind: String,
    val statusLabel: String,
    val leavesDevice: Boolean,
    val evidence: String
)

data class ReceiptAiCloud(
    val hasCloudKey: Boolean,
    val cloudModelLabel: String,
    val anyCloudUpload: Boolean,
    val summary: String,
    val dataFlows: List<ReceiptDataFlowItem>
)

data class ReceiptAiProcessItem(
    val orderIndex: Int,
    val title: String,
    val engines: List<String>,
    val adaptations: List<String>,
    val reasonSource: String,
    val touchedCloud: Boolean
)

data class ReceiptAiParticipation(
    val declaration: ReceiptAiDeclaration,
    val lastPlanEngine: String,
    val engineLabels: List<String>,
    val adaptationSummary: List<String>,
    val cloud: ReceiptAiCloud,
    val processes: List<ReceiptAiProcessItem>,
    val notes: List<String>
)

data class ReceiptFactItem(
    val id: Long,
    val category: String,
    val label: String,
    val value: String,
    val sourceType: String,
    val sourceTypeLabel: String,
    val conflictState: String,
    val conflictStateLabel: String,
    val statusLabel: String,
    val note: String
)

data class ReceiptFactsSection(
    val totalCount: Int,
    val verifiedCount: Int,
    val unverifiedCount: Int,
    val summary: String,
    val verified: List<ReceiptFactItem>,
    val unverified: List<ReceiptFactItem>
)

data class ReceiptChapterItem(
    val index: Int,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long,
    val rangeLabel: String,
    val sourceLabel: String,
    val clipCount: Int,
    val reason: String
)

data class ReceiptChaptersSection(
    val sourceLabel: String,
    val items: List<ReceiptChapterItem>
)

data class ReceiptMp4Metadata(
    val embedded: Boolean,
    val receiptNo: String,
    val entries: List<Mp4MetadataEntry>,
    val issuedAtMs: Long?,
    val keys: List<String>,
    val note: String
)

/**
 * 完整回执（不含 contentHash 的字段集合参与摘要哈希；[contentHash] 为规范 JSON 的 SHA-256）。
 * [signature] 为信封级数字签名信息（不参与 contentHash，避免自签循环）；未签名时如实标注原因。
 */
data class CreationReceipt(
    val receiptNo: String,
    val contentHash: String,
    val generatedAtMs: Long,
    val generatedAtIso: String,
    val tool: ReceiptToolVersion,
    val project: ReceiptProjectSummary,
    val finalCut: ReceiptFinalCutSummary,
    val sources: List<ReceiptSourceItem>,
    val materialSourceLabel: String,
    val bgm: ReceiptBgmInfo,
    val aiParticipation: ReceiptAiParticipation,
    val facts: ReceiptFactsSection,
    val chapters: ReceiptChaptersSection,
    val mp4Metadata: ReceiptMp4Metadata,
    val limitations: List<String>,
    val signature: ReceiptSignature = ReceiptSignature.unsigned("本次生成未执行数字签名")
)

/** JSON 回执核验结果。 */
data class ReceiptVerificationResult(
    val valid: Boolean,
    val computedHash: String,
    val declaredHash: String,
    val errors: List<String>
)
