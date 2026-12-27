package com.cuelens.app.quote

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningFactInput
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.ResolvedPictureReplacement

/**
 * S03 · 「这句话别剪反」保留原话做短版：纯 Kotlin 数据模型（无 Android 依赖，可 JVM 单测）。
 *
 * 定位与边界：
 * - 把剪后原意检查提前到生成草稿阶段：用户选一句必须保留的带时间码原话，先试听普通短版与保护版，再决定是否采用；
 * - 首版只保护一条用户确认的原话，15 秒 / 30 秒两档，以当前会话为限（临时选择不持久化）；
 * - 全部为端侧确定性规则（选句、时间窗、预算、换画面校验、原意规则），**不是模型推理**；
 * - 草稿只存在于内存，不写库、不改时间线；只有用户明确「采用」时才由 ViewModel 走既有版本事务保存，可撤销。
 */
enum class KeepShortTarget(val seconds: Int) {
    S15(15),
    S30(30);

    val budgetMs: Long get() = seconds * 1000L
    val label: String get() = "$seconds 秒"

    companion object {
        fun fromSeconds(seconds: Int): KeepShortTarget = if (seconds >= 30) S30 else S15
    }
}

enum class KeepShortDraftKind(val label: String) {
    ORDINARY("普通短版"),
    PROTECTED("保护版")
}

enum class KeepShortSegmentRole(val label: String) {
    QUOTE("保护原句"),
    LOCKED("用户锁定"),
    FILL("按原顺序补充"),
    REUSED_PLAN("复用已有候选计划")
}

enum class KeepShortIssueSeverity { BLOCKING, WARNING, INFO }

enum class KeepShortIssueCode {
    PROJECT_MISMATCH,
    NO_CLIPS,
    SOURCE_CLIP_MISSING,
    SOURCE_FILE_MISSING,
    SOURCE_TOO_SHORT,
    QUOTE_CHANGED,
    QUOTE_CUT_AWAY,
    CLIP_LEVEL_NO_TIMECODE,
    LOW_CONFIDENCE_NEEDS_LISTEN,
    MANUAL_RANGE_REQUIRED,
    MANUAL_RANGE_INVALID,
    MANUAL_RANGE_CONFIRM_REQUIRED,
    MAIN_TRACK_MUTED,
    PROTECTED_OVER_BUDGET,
    ORDINARY_OVER_BUDGET,
    PICTURE_REPLACEMENT_INVALID,
    TIMELINE_CHANGED,
    LOCK_CHANGED,
    QUOTE_SNAPSHOT_CHANGED,
    REDACTION_CHANGED
}

/** 具体原因 + 可行选择（界面必读，不静默替用户截句 / 解锁 / 加速）。 */
data class KeepShortIssue(
    val code: KeepShortIssueCode,
    val severity: KeepShortIssueSeverity,
    val message: String,
    val options: List<String> = emptyList(),
    val clipId: Long? = null,
    val associationId: String? = null
) {
    val isBlocking: Boolean get() = severity == KeepShortIssueSeverity.BLOCKING
}

/**
 * 保护对象绑定：工程 + 源片引用 + 字幕 ID + 源区间 + 文本快照。
 * 重复句按位置区分（[key] / [cueId] / [clipId] / [sourceStartMs]–[sourceEndMs]），不按文本匹配替换。
 */
data class KeepShortQuoteBinding(
    val projectId: Long,
    val key: String,
    val kind: QuoteLineKind,
    val clipId: Long,
    val cueId: Long?,
    /** 源片引用（片段文件路径；拆分后的同源片段共享同一值）。 */
    val sourceKey: String,
    val sourceStartMs: Long?,
    val sourceEndMs: Long?,
    val textZh: String,
    val textEn: String,
    val textSnapshot: String,
    val timelineClipIndex: Int,
    val timelineStartMs: Long,
    val timelineEndMs: Long,
    val clipEffectiveStartMs: Long,
    val clipEffectiveEndMs: Long,
    val quoteState: QuoteLineState,
    val lowConfidence: Boolean = false,
    val occurrenceLabel: String = "",
    val confidenceLabel: String = "逐句字幕（句级时间码）"
) {
    val isClipLevel: Boolean get() = kind == QuoteLineKind.CLIP_LEVEL
    val isTimed: Boolean get() = kind == QuoteLineKind.TIMED_CUE && cueId != null && sourceStartMs != null && sourceEndMs != null
}

/** 选句列表条目（界面复用现有选句 / 位置说明，并标出需要手动选范围或听原声确认的情况）。 */
data class KeepShortQuoteOption(
    val key: String,
    val displayText: String,
    val locationLabel: String,
    val occurrenceLabel: String,
    val isClipLevel: Boolean,
    val isCutAway: Boolean,
    val lowConfidence: Boolean,
    val stateLabel: String,
    val needsManualRange: Boolean,
    val needsListenConfirm: Boolean,
    val sourceStartMs: Long?,
    val sourceEndMs: Long?,
    val clipId: Long,
    val cueId: Long?,
    val timelineStartMs: Long,
    val timelineEndMs: Long,
    val sourceKey: String,
    val audioClipId: Long,
    val audioStartMs: Long,
    val audioEndMs: Long,
    val clipFileReadable: Boolean
)

/** 已有候选计划（如既有时间线版本快照里某片段的采用范围）：补充镜头时优先复用。 */
data class KeepShortCandidatePlan(
    val sourceLabel: String,
    val clipId: Long,
    val sourceStartMs: Long,
    val sourceEndMs: Long
)

data class KeepShortPlannerInput(
    val projectId: Long,
    val projectTitle: String = "",
    val clips: List<ClipEntity>,
    val cues: List<SubtitleCueEntity>,
    val quote: KeepShortQuoteBinding,
    val target: KeepShortTarget,
    /** 片段级记录 / 已剪掉时用户手动选择并确认的源范围（毫秒）。 */
    val manualRange: SourceWindow? = null,
    val manualRangeConfirmed: Boolean = false,
    /** 低可信转写：用户是否已听原声确认。 */
    val listenConfirmed: Boolean = false,
    val pictureReplacements: List<PictureReplacementAssociation> = emptyList(),
    val candidatePlans: List<KeepShortCandidatePlan> = emptyList(),
    val storedSources: List<MeaningSourceRecord> = emptyList(),
    val decisions: List<MeaningDecision> = emptyList(),
    val facts: List<MeaningFactInput> = emptyList(),
    val sensitiveRedactionEnabled: Boolean = true,
    val blurPasserbyFaces: Boolean = false,
    val fileExists: (String) -> Boolean = { true },
    val nowMs: Long = 0L
)

data class KeepShortSegment(
    val clipId: Long,
    val sourceKey: String,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val speed: Float,
    val playMs: Long,
    val role: KeepShortSegmentRole,
    val note: String,
    /** 与当前片段重叠合并（只计一次）的其他锁定片段 id。 */
    val mergedClipIds: List<Long> = emptyList()
)

enum class KeepShortReviewKind(val label: String) {
    CONTRAST("转折"),
    NEGATION("否定"),
    SCOPE("范围"),
    NUMBER("数字"),
    TRANSITION("镜头截断"),
    PICTURE("换画面"),
    MEANING("原意规则提示")
}

data class KeepShortReviewItem(
    val kind: KeepShortReviewKind,
    val title: String,
    val detail: String,
    val critical: Boolean = true,
    val unitSurface: String = "",
    val unitStart: Int = -1,
    val unitEnd: Int = -1
)

data class KeepShortMeaningItem(
    val riskLabel: String,
    val headline: String,
    val kinds: List<String>,
    val detail: String
)

/** 一份内存草稿（普通短版或保护版）：只含片段副本与字幕引用，不改数据库 / 原稿。 */
data class KeepShortDraft(
    val kind: KeepShortDraftKind,
    val projectId: Long,
    val target: KeepShortTarget,
    val budgetMs: Long,
    /** 全部片段副本（按输出顺序：入剪在前，未入剪在后；同 id 同源，可预览，也可按快照落库）。 */
    val clips: List<ClipEntity>,
    /** 字幕（沿用原字幕记录；预览按片段 id 与裁剪窗口显示）。 */
    val cues: List<SubtitleCueEntity>,
    val segments: List<KeepShortSegment>,
    val totalPlayMs: Long,
    val quotePreserved: Boolean,
    val quotePreservedNote: String,
    val quoteMeaningNote: String,
    val changes: List<String>,
    val reviewItems: List<KeepShortReviewItem>,
    val meaningHeadline: String,
    val meaningItems: List<KeepShortMeaningItem>,
    val issues: List<KeepShortIssue>,
    val validPictureReplacements: List<ResolvedPictureReplacement>,
    val droppedPictureReplacements: List<KeepShortIssue>,
    val quoteBinding: KeepShortQuoteBinding,
    val quoteRange: SourceWindow?,
    val fingerprint: String,
    val timelineFingerprint: String,
    val lockFingerprint: String,
    val redactionFingerprint: String,
    val quoteFingerprint: String
) {
    val includedClips: List<ClipEntity>
        get() = clips.filter { it.includeInEdit }.sortedWith(compareBy({ it.timelineOrder }, { it.id }))

    val excludedClips: List<ClipEntity>
        get() = clips.filter { !it.includeInEdit }

    val blockingIssues: List<KeepShortIssue> get() = issues.filter { it.isBlocking }

    /** 采用前再次核对：不允许带阻断问题保存。 */
    val canSave: Boolean get() = blockingIssues.isEmpty() && segments.isNotEmpty()
}

data class KeepShortDraftSet(
    val projectId: Long,
    val target: KeepShortTarget,
    val quote: KeepShortQuoteBinding,
    val quoteRange: SourceWindow?,
    val ordinary: KeepShortDraft?,
    val protected: KeepShortDraft?,
    val issues: List<KeepShortIssue>,
    val status: KeepShortPlanStatus,
    val summary: String,
    val timelineFingerprint: String,
    val lockFingerprint: String,
    val redactionFingerprint: String,
    val quoteFingerprint: String,
    val generatedAtMs: Long,
    val ruleLabel: String = QuoteKeepShortPlanner.RULE_LABEL
) {
    val blockingIssues: List<KeepShortIssue> get() = issues.filter { it.isBlocking }
    val isBlocked: Boolean get() = status == KeepShortPlanStatus.BLOCKED
    val hasAnyDraft: Boolean get() = ordinary != null || protected != null

    fun draftOf(kind: KeepShortDraftKind): KeepShortDraft? = when (kind) {
        KeepShortDraftKind.ORDINARY -> ordinary
        KeepShortDraftKind.PROTECTED -> protected
    }
}

enum class KeepShortPlanStatus { OK, BLOCKED }

/** 确认 / 保存前复核用的当前状态（时间线、锁定、原句、脱敏）。 */
data class KeepShortRecheckInput(
    val projectId: Long,
    val clips: List<ClipEntity>,
    val cues: List<SubtitleCueEntity>,
    val blurPasserbyFaces: Boolean,
    val sensitiveRedactionEnabled: Boolean
)

/** ViewModel 暴露给版本面板与弹窗的会话态（临时保护选择不持久化，切换工程 / 关闭即清空）。 */
data class QuoteKeepShortUiState(
    val projectId: Long? = null,
    val isOpen: Boolean = false,
    val options: List<KeepShortQuoteOption> = emptyList(),
    val selectedKey: String? = null,
    val selected: KeepShortQuoteOption? = null,
    val target: KeepShortTarget = KeepShortTarget.S15,
    val manualRangeStartMs: Long? = null,
    val manualRangeEndMs: Long? = null,
    val manualRangeConfirmed: Boolean = false,
    val listenConfirmed: Boolean = false,
    val draftSet: KeepShortDraftSet? = null,
    val message: String? = null,
    val isGenerating: Boolean = false,
    val isSaving: Boolean = false,
    val previewKind: KeepShortDraftKind? = null,
    val previewNonce: Int = 0,
    val savedVersionName: String? = null,
    val savedKind: KeepShortDraftKind? = null,
    val canRestoreAfterSave: Boolean = false,
    val savedAtMs: Long = 0L
) {
    val hasDrafts: Boolean get() = draftSet != null
    val manualRange: SourceWindow?
        get() {
            val s = manualRangeStartMs ?: return null
            val e = manualRangeEndMs ?: return null
            return SourceWindow(s, e)
        }
    val draftsStale: Boolean
        get() {
            val set = draftSet ?: return false
            return set.target != target || set.quote.key != selectedKey ||
                set.quote.textSnapshot != selected?.displayText
        }
}

/** 草稿状态摘要（版本面板入口处展示，不泄露原文以外的任何内容）。 */
fun KeepShortDraftSet.briefLine(): String {
    val parts = mutableListOf<String>()
    protected?.let { parts += "保护版 ${QuotePictureEngine.formatSeconds(it.totalPlayMs)} 秒" }
    ordinary?.let { parts += "普通版 ${QuotePictureEngine.formatSeconds(it.totalPlayMs)} 秒" }
    if (parts.isEmpty()) return "尚未生成草稿"
    return "内存草稿（未保存）：" + parts.joinToString(" / ") + "（目标 ${target.seconds} 秒）"
}
