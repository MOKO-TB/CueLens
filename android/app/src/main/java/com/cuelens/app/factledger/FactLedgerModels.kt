package com.cuelens.app.factledger

import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.model.FactCategory

/**
 * 「跨片段事实一致性账本」纯 Kotlin 数据模型（无 Android / Room / 网络依赖，可 JVM 单测）。
 *
 * 定位：把项目内全部口述/字幕事实与画面 OCR 事实聚合为按类别分组的事实账本 / 事实时间轴，
 * 并对同一类别事实跨片段（含口述 vs 画面）做确定性一致性比对：
 * - 归一化与比对完全复用 [FactConflictEngine]（价格数值交集 / 名称主体与经营类型），不做语义纠错；
 * - 「已核对 / 待核对」口径复用 [FactConflictEngine.isEffectivelyVerified] / [FactConflictEngine.needsReview]；
 * - 跨片段矛盾只标「疑似不一致 · 待确认」，由用户裁决（采信某一方原文 / 标为无法判断），
 *   裁决只作用于账本条目本身，不改写事实核对行，也不改变原 FactConflictEngine 的任何行为。
 */

/** 跨片段疑似不一致的裁决状态（沿用既有门禁口径：待确认恒需处理；无法判断不阻塞导出也不计为已核对）。 */
enum class CrossFactResolution(val label: String) {
    /** 未裁决：公开/发布导出门禁计入待核对，合规总检持续提示。 */
    PENDING("疑似不一致 · 待确认"),

    /** 用户已指定采信值（采信某一方原文）：不再阻塞导出。 */
    ADOPTED("已裁决 · 采信"),

    /** 用户标为无法判断：不阻塞导出，也不计为已核对。 */
    UNDETERMINED("已裁决 · 无法判断");

    val isResolved: Boolean get() = this != PENDING

    companion object {
        fun fromNameSafe(raw: String?): CrossFactResolution =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

/** 一条跨片段裁决记录（持久化于 ProjectEntity.factLedgerJson，按 issueKey 关联）。 */
data class CrossFactAdjudication(
    val resolution: CrossFactResolution,
    /** 采信值（resolution == ADOPTED 时为被采信一方原文；无法判断时为空）。 */
    val adoptedValue: String = "",
    val decidedAtMs: Long = 0L
)

/** 账本中的一条事实（口述/字幕行或画面 OCR 行），含来源片段定位与核对状态。 */
data class LedgerFactRef(
    val factId: Long,
    val category: FactCategory,
    val label: String,
    val valueText: String,
    val sourceClipId: Long?,
    val sourceType: String,
    val verified: Boolean,
    val conflictState: FactConflictState,
    /** 1-based 时间线序号；来源片段已删除时为 null。 */
    val clipOrder: Int?,
    /** 来源片段展示标签（第 N 段 + 裁剪区间；不暴露本机文件路径）。 */
    val clipLabel: String,
    /** 口述行已并入的画面 OCR 依据原文（无依据时为空）。 */
    val visualEvidence: String = "",
    val visualEvidenceClipId: Long? = null,
    val visualEvidenceClipLabel: String = ""
) {
    val isVisual: Boolean get() = sourceType == FactSourceTypes.VISUAL_OCR

    val isManual: Boolean get() = sourceType == FactSourceTypes.MANUAL

    /** 来源类型展示标签：口述/字幕、人工修正/录入 vs 画面 OCR。 */
    val sourceLabel: String get() = when {
        isVisual -> "画面 OCR"
        isManual -> "人工修正/录入"
        else -> "口述/字幕"
    }

    /** 有效「已核对」：与 FactConflictEngine 完全同口径（待裁决 / 无法判断不计为已核对）。 */
    val effectivelyVerified: Boolean
        get() = FactConflictEngine.isEffectivelyVerified(verified, conflictState)

    /** 待核对：与 FactConflictEngine 完全同口径（待裁决冲突恒需处理）。 */
    val needsReview: Boolean
        get() = FactConflictEngine.needsReview(verified, conflictState)
}

/** 账本按类别分组（价格/花费、地点/店名、时间/营业、其他事实），组内按时间线顺序排列。 */
data class FactLedgerGroup(
    val category: FactCategory,
    val entries: List<LedgerFactRef>
)

/**
 * 一条跨片段疑似不一致：双方原文 + 来源片段定位 + 规则可读原因 + 裁决状态。
 * [issueKey] 为内容派生的稳定键（类别 + 双方片段/来源类型/原文），事实行重建（id 变化）后仍可回挂裁决。
 */
data class CrossFactIssue(
    val issueKey: String,
    val category: FactCategory,
    val left: LedgerFactRef,
    val right: LedgerFactRef,
    val reason: String,
    val resolution: CrossFactResolution = CrossFactResolution.PENDING,
    val adoptedValue: String = ""
) {
    val isPending: Boolean get() = resolution == CrossFactResolution.PENDING
}

/** 完整事实账本：分组时间轴 + 跨片段疑似不一致清单 + 门禁计数。 */
data class FactLedger(
    val groups: List<FactLedgerGroup>,
    val issues: List<CrossFactIssue>,
    val totalFacts: Int,
    val effectivelyVerifiedCount: Int,
    /** 事实行待核对数（FactConflictEngine.needsReview 口径，与既有导出门禁一致）。 */
    val rowNeedsReviewCount: Int,
    /** 未裁决的跨片段疑似不一致数。 */
    val pendingIssueCount: Int,
    /** 已裁决（采信 / 无法判断）的跨片段疑似不一致数。 */
    val resolvedIssueCount: Int
) {
    /**
     * 公开/发布导出门禁的待核对总数 = 既有事实行待核对 + 未裁决跨片段疑似不一致。
     * 沿用既有门禁口径：待确认恒需处理；已裁决（含无法判断）不再阻塞导出。
     */
    val gatePendingCount: Int get() = rowNeedsReviewCount + pendingIssueCount

    companion object {
        val EMPTY: FactLedger = FactLedger(
            groups = emptyList(),
            issues = emptyList(),
            totalFacts = 0,
            effectivelyVerifiedCount = 0,
            rowNeedsReviewCount = 0,
            pendingIssueCount = 0,
            resolvedIssueCount = 0
        )

        /** 界面如实标注：确定性规则比对，不做语义纠错。 */
        const val RULE_NOTE: String =
            "账本由确定性规则聚合与比对（复用事实核对的价格/名称归一化口径），不做语义纠错；" +
                "「疑似不一致」仅为规则提示，需人工回看原片后确认或裁决。"
    }
}
