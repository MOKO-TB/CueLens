package com.cuelens.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.factledger.CrossFactIssue
import com.cuelens.app.factledger.CrossFactResolution
import com.cuelens.app.factledger.FactLedger
import com.cuelens.app.factledger.LedgerFactRef
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CueSectionHeader
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 「跨片段事实一致性账本」弹窗：
 * - 全片事实时间轴：按价格/花费、地点/店名、时间/营业、其他事实分组，逐条展示值、来源片段与裁剪区间、
 *   来源类型（口述/字幕 vs 画面 OCR）与核对状态（复用事实核对的有效已核对口径）；
 * - 跨片段疑似不一致：展示双方原文与片段定位、规则可读原因，支持「采信左/右侧值 / 标为无法判断 / 撤销裁决」；
 * - 如实标注：确定性规则比对（复用事实核对归一化口径），不做语义纠错；疑似不一致需人工确认。
 *
 * 裁决只写入项目级账本 JSON，不改写事实核对行；未裁决条目计入公开/发布导出门禁待核对。
 */
@Composable
fun FactLedgerDialog(
    ledger: FactLedger,
    onAdjudicate: (issueKey: String, resolution: CrossFactResolution, adoptedValue: String) -> Unit,
    onResetAdjudication: (issueKey: String) -> Unit,
    onLocateClip: (clipId: Long) -> Unit,
    onDismiss: () -> Unit
) {
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "跨片段事实一致性账本",
                subtitle = "全片事实时间轴 · 前后矛盾提示与裁决",
                icon = Icons.AutoMirrored.Outlined.FactCheck,
                iconTint = CueColors.AccentBlue
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CueStatusBanner(
                    title = if (ledger.pendingIssueCount > 0) {
                        "跨片段疑似不一致：${ledger.pendingIssueCount} 项待确认"
                    } else {
                        "跨片段一致性：无待确认项"
                    },
                    message = "事实 ${ledger.totalFacts} 条 · 已核对 ${ledger.effectivelyVerifiedCount} 条 · " +
                        "跨片段已裁决 ${ledger.resolvedIssueCount} 项" +
                        if (ledger.pendingIssueCount > 0) {
                            "\n未裁决的疑似不一致在公开/发布导出中计入待核对（沿用既有事实门禁口径）。"
                        } else {
                            ""
                        },
                    status = if (ledger.pendingIssueCount > 0) CueStatus.WARNING else CueStatus.SUCCESS
                )
                Text(
                    text = FactLedger.RULE_NOTE,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                if (ledger.totalFacts == 0) {
                    Text(
                        text = "暂无事实核对项：执行「AI 一键剪辑」后，口述/字幕与画面 OCR 事实会自动聚合到账本。",
                        fontSize = CueTypography.bodySize,
                        lineHeight = CueTypography.bodyLine,
                        color = CueColors.InkSecondary
                    )
                }

                // ---------------- 跨片段疑似不一致（待确认优先） ----------------
                if (ledger.issues.isNotEmpty()) {
                    CueSectionHeader(title = "跨片段疑似不一致（${ledger.pendingIssueCount} 项待确认）")
                    ledger.issues.forEach { issue ->
                        CrossFactIssueCard(
                            issue = issue,
                            onAdjudicate = onAdjudicate,
                            onResetAdjudication = onResetAdjudication,
                            onLocateClip = onLocateClip
                        )
                    }
                }

                // ---------------- 事实账本 / 时间轴（按类别分组） ----------------
                ledger.groups.forEach { group ->
                    CueSectionHeader(title = "${group.category.label}（${group.entries.size} 条）")
                    group.entries.forEach { entry ->
                        LedgerFactRow(entry = entry, onLocateClip = onLocateClip)
                    }
                }

                Text(
                    text = "说明：时间/营业与其他事实仅列入账本，不做跨片段自动冲突判定；" +
                        "口述 vs 画面的既有冲突仍在事实核对卡中裁决，账本不重复计数。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        },
        confirmButton = {
            CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

/** 一条跨片段疑似不一致：双方原文 + 片段定位 + 原因 + 裁决操作。 */
@Composable
private fun CrossFactIssueCard(
    issue: CrossFactIssue,
    onAdjudicate: (String, CrossFactResolution, String) -> Unit,
    onResetAdjudication: (String) -> Unit,
    onLocateClip: (Long) -> Unit
) {
    val pending = issue.isPending
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        containerColor = if (pending) CueColors.AccentCoralSoft else CueColors.SurfaceSubtle,
        borderColor = if (pending) CueColors.AccentCoral.copy(alpha = 0.45f) else CueColors.BorderHairline,
        contentPadding = 12.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CueTag(text = issue.category.label, status = CueStatus.NEUTRAL, showDot = false)
            CueTag(
                text = issue.resolution.label,
                status = when (issue.resolution) {
                    CrossFactResolution.PENDING -> CueStatus.ERROR
                    CrossFactResolution.ADOPTED -> CueStatus.SUCCESS
                    CrossFactResolution.UNDETERMINED -> CueStatus.WARNING
                },
                showDot = false
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        IssueSideRow(side = issue.left, label = "左侧", onLocateClip = onLocateClip)
        Spacer(modifier = Modifier.height(4.dp))
        IssueSideRow(side = issue.right, label = "右侧", onLocateClip = onLocateClip)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "判定原因：${issue.reason}",
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = if (pending) CueColors.AccentCoralInk else CueColors.InkSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (pending) {
            Text(
                text = "裁决前该项计入公开/发布导出待核对；请回看双方原片后指定采信值，或标为无法判断。",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                CueTonalButton(
                    text = "采信左侧值",
                    onClick = { onAdjudicate(issue.issueKey, CrossFactResolution.ADOPTED, issue.left.valueText) },
                    status = CueStatus.INFO
                )
                CueTonalButton(
                    text = "采信右侧值",
                    onClick = { onAdjudicate(issue.issueKey, CrossFactResolution.ADOPTED, issue.right.valueText) },
                    status = CueStatus.INFO
                )
                CueTonalButton(
                    text = "无法判断",
                    onClick = { onAdjudicate(issue.issueKey, CrossFactResolution.UNDETERMINED, "") },
                    status = CueStatus.WARNING
                )
            }
        } else {
            Text(
                text = when (issue.resolution) {
                    CrossFactResolution.ADOPTED ->
                        "已采信「${issue.adoptedValue}」：不再阻塞导出；采信值仅记录于账本，不改写事实核对行。"
                    else ->
                        "已标为无法判断：不计为已核对，也不再阻塞导出；可回看原片后重新裁决。"
                },
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = CueColors.InkSecondary
            )
            CueTextAction(
                text = "撤销裁决（回到待确认）",
                onClick = { onResetAdjudication(issue.issueKey) },
                status = CueStatus.NEUTRAL
            )
        }
    }
}

/** 矛盾一方：来源类型 + 原文 + 片段定位。 */
@Composable
private fun IssueSideRow(
    side: LedgerFactRef,
    label: String,
    onLocateClip: (Long) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CueTag(
                text = "$label · ${side.sourceLabel}",
                status = if (side.isVisual) CueStatus.WARNING else CueStatus.INFO,
                showDot = false
            )
            Text(
                text = side.valueText.trim().ifBlank { "（空）" },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = side.clipLabel,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = CueColors.InkSecondary,
                modifier = Modifier.weight(1f)
            )
            val clipId = side.sourceClipId
            if (clipId != null && side.clipOrder != null) {
                CueTextAction(text = "定位片段", onClick = { onLocateClip(clipId) }, status = CueStatus.INFO)
            }
        }
    }
}

/** 账本中的一条事实：值 + 来源类型 + 片段定位 + 核对状态（+ 口述行的画面依据）。 */
@Composable
private fun LedgerFactRow(
    entry: LedgerFactRef,
    onLocateClip: (Long) -> Unit
) {
    val (statusText, status) = factStatusTag(entry)
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 14.dp,
        containerColor = CueColors.CardSurface,
        contentPadding = 10.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CueTag(text = entry.sourceLabel, status = if (entry.isVisual) CueStatus.WARNING else CueStatus.INFO, showDot = false)
            Text(
                text = entry.valueText.trim().ifBlank { "（空）" },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (entry.effectivelyVerified) CueColors.AccentEmeraldInk else CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTag(text = statusText, status = status, showDot = false)
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = entry.label.ifBlank { if (entry.isVisual) "画面识别信息" else "口述事实" },
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = CueColors.InkSecondary
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = entry.clipLabel,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = CueColors.InkSecondary,
                modifier = Modifier.weight(1f)
            )
            val clipId = entry.sourceClipId
            if (clipId != null && entry.clipOrder != null) {
                CueTextAction(text = "定位片段", onClick = { onLocateClip(clipId) }, status = CueStatus.INFO)
            }
        }
        if (entry.visualEvidence.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "画面依据：「${entry.visualEvidence}」· ${entry.visualEvidenceClipLabel}",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = CueColors.AccentEmeraldInk
            )
        }
    }
}

/** 核对状态标签：与 FactConflictEngine 的有效已核对 / 待核对口径一致。 */
private fun factStatusTag(entry: LedgerFactRef): Pair<String, CueStatus> = when {
    entry.effectivelyVerified -> "已核对" to CueStatus.SUCCESS
    entry.conflictState == FactConflictState.PENDING -> "口述与画面待裁决" to CueStatus.ERROR
    entry.conflictState == FactConflictState.UNDETERMINED -> "无法判断" to CueStatus.WARNING
    entry.conflictState == FactConflictState.UNSUPPORTED -> "需人工比对" to CueStatus.WARNING
    else -> "待核对" to CueStatus.WARNING
}
