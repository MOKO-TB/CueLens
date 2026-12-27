package com.cuelens.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.diagnosis.DiagnosisActionKind
import com.cuelens.app.diagnosis.DiagnosisGroup
import com.cuelens.app.diagnosis.DiagnosisItem
import com.cuelens.app.diagnosis.FilmDiagnosisEngine
import com.cuelens.app.diagnosis.FilmDiagnosisFormat
import com.cuelens.app.diagnosis.FilmDiagnosisInput
import com.cuelens.app.diagnosis.FilmDiagnosisReport
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.prepublish.PrePublishCheckEngine
import com.cuelens.app.prepublish.PrePublishCheckItem
import com.cuelens.app.prepublish.PrePublishCheckReport
import com.cuelens.app.prepublish.PrePublishPlatform
import com.cuelens.app.prepublish.PrePublishStatus
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.cueStatus
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * R13 ·「成片诊断 · 发布前检查」统一弹窗：
 * - 顶部三组汇总（阻断 / 建议 / 未检查），默认展开阻断；复用发布前规则总检、导出前质检、原意检查、导演笔记、
 *   素材文件检查与敏感扫描记录的真实结果，同一问题合并显示并保留原始依据；不编造综合分；
 * - 规则检测与云端建议分开标识；未运行 / 未扫描项进入「未检查」，不写成通过；
 * - 每条问题展示工程、稳定 ID、片段 / 时间范围、严重度、原因、定位说明与可执行动作；
 *   无法可靠定位时动作降级为对应面板并说明原因；
 * - 折叠只影响展示，不改变任何导出 / 分享门禁，也不会因打开本页自动上传媒体或发起云端分析；
 * - 保留平台预设、全部规则明细（通过 / 提醒 / 不通过）与体检报告（TXT + Markdown）导出。
 */
@Composable
fun PrePublishCheckDialog(
    diagnosisInput: FilmDiagnosisInput,
    exportFiles: List<String>,
    message: String?,
    onExportFiles: (PrePublishCheckReport) -> Unit,
    onShareFile: (String, String) -> Intent?,
    onAction: (DiagnosisItem) -> Unit,
    onDismissMessage: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var platform by remember { mutableStateOf(diagnosisInput.platform) }
    val openedAtMs = remember(diagnosisInput.project?.id) {
        diagnosisInput.generatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
    }
    val effectiveInput = remember(diagnosisInput, platform, openedAtMs) {
        diagnosisInput.copy(platform = platform, generatedAtMs = openedAtMs)
    }
    val report = remember(effectiveInput) { FilmDiagnosisEngine.build(effectiveInput) }
    val preReport = remember(effectiveInput) {
        PrePublishCheckEngine.evaluate(effectiveInput.toPrePublishCheckInput(platform, openedAtMs))
    }

    // 默认展开阻断；无阻断时展开未检查，避免把「还没检查」藏在折叠里。
    var blockingExpanded by remember(report.projectId) { mutableStateOf(true) }
    var advisoryExpanded by remember(report.projectId) { mutableStateOf(false) }
    var uncheckedExpanded by remember(report.projectId) { mutableStateOf(report.blockingCount == 0) }
    var expandedEvidence by remember(report.projectId) { mutableStateOf(setOf<String>()) }
    var showRuleDetails by remember(report.projectId) { mutableStateOf(false) }

    fun toggleEvidence(id: String) {
        expandedEvidence = if (id in expandedEvidence) expandedEvidence - id else expandedEvidence + id
    }

    val overallStatus = when (report.overallGroup) {
        DiagnosisGroup.BLOCKING -> CueStatus.ERROR
        DiagnosisGroup.UNCHECKED -> CueStatus.INFO
        DiagnosisGroup.ADVISORY -> CueStatus.WARNING
        null -> CueStatus.SUCCESS
    }
    val overallTitle = when (report.overallGroup) {
        DiagnosisGroup.BLOCKING -> "有 ${report.blockingCount} 项会挡住导出"
        DiagnosisGroup.UNCHECKED -> "未发现阻断项，但还没检查完"
        DiagnosisGroup.ADVISORY -> "未发现阻断项，只有建议"
        null -> "已检查项未发现问题"
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "成片诊断 · 发布前检查",
                subtitle = "阻断 / 建议 / 未检查 三组汇总 · 只读展示已有结果",
                icon = Icons.Outlined.HealthAndSafety,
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
                    title = overallTitle,
                    message = "${report.headline}\n阻断 ${report.blockingCount} · 建议 ${report.advisoryCount} · 未检查 ${report.uncheckedCount}（共 ${report.items.size} 项，不含综合分）",
                    status = overallStatus
                )
                Text(
                    text = "工程：${report.projectTitle} · 启用片段 ${report.includedClipCount} 段 · 预计成片时长 ${ChapterCodec.formatTimestamp(report.totalDurationMs)}",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                Text(
                    text = "未检查项不代表通过；规则检测与云端建议分开标识；仅展示已有结果，打开本页不会自动上传媒体或发起云端分析。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                // 平台预设：仅作提示，不阻断导出
                StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, contentPadding = 12.dp) {
                    Text(
                        text = "平台预设（仅作提示，不改变导出门禁）",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = CueTypography.titleWeight,
                        color = CueColors.InkPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    CueChoiceChips(
                        options = PrePublishPlatform.entries,
                        selected = platform,
                        onSelect = { platform = it },
                        label = { it.displayName }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = platform.hint,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                }

                // 三组：阻断 / 建议 / 未检查
                DiagnosisGroupBlock(
                    group = DiagnosisGroup.BLOCKING,
                    items = report.blockingItems,
                    expanded = blockingExpanded,
                    onToggle = { blockingExpanded = !blockingExpanded },
                    onAction = onAction,
                    expandedEvidence = expandedEvidence,
                    onToggleEvidence = ::toggleEvidence
                )
                DiagnosisGroupBlock(
                    group = DiagnosisGroup.ADVISORY,
                    items = report.advisoryItems,
                    expanded = advisoryExpanded,
                    onToggle = { advisoryExpanded = !advisoryExpanded },
                    onAction = onAction,
                    expandedEvidence = expandedEvidence,
                    onToggleEvidence = ::toggleEvidence
                )
                DiagnosisGroupBlock(
                    group = DiagnosisGroup.UNCHECKED,
                    items = report.uncheckedItems,
                    expanded = uncheckedExpanded,
                    onToggle = { uncheckedExpanded = !uncheckedExpanded },
                    onAction = onAction,
                    expandedEvidence = expandedEvidence,
                    onToggleEvidence = ::toggleEvidence
                )

                // 全部规则明细（既有发布前合规总检逐项结论，仅展示，不重复给动作）
                StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showRuleDetails = !showRuleDetails }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "全部规则明细（发布前合规总检）",
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                fontWeight = CueTypography.titleWeight,
                                color = CueColors.InkPrimary
                            )
                            Text(
                                text = "通过 ${preReport.passCount} · 提醒 ${preReport.warnCount} · 不通过 ${preReport.failCount}（共 ${preReport.items.size} 项）",
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = CueColors.InkSecondary
                            )
                        }
                        Icon(
                            imageVector = if (showRuleDetails) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = if (showRuleDetails) "收起全部规则明细" else "展开全部规则明细",
                            tint = CueColors.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (showRuleDetails) {
                        Spacer(modifier = Modifier.height(6.dp))
                        preReport.items.forEach { item ->
                            PrePublishRuleRow(item)
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                }

                // 导出与分享（沿用既有发布前体检报告）
                CueSecondaryButton(
                    text = "导出体检报告（TXT + Markdown）",
                    onClick = { onExportFiles(preReport) },
                    icon = Icons.Outlined.Share,
                    compact = true,
                    modifier = Modifier.fillMaxWidth()
                )
                message?.let { msg ->
                    CueStatusBanner(
                        message = msg,
                        status = if (msg.contains("失败")) CueStatus.ERROR else CueStatus.SUCCESS,
                        actionLabel = "知道了",
                        onAction = onDismissMessage
                    )
                }
                exportFiles.forEach { path ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = path.substringAfterLast('/').substringAfterLast('\\'),
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.AccentBlue,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        CueTextAction(
                            text = "分享",
                            onClick = {
                                val mime = if (path.endsWith(".md")) "text/markdown" else "text/plain"
                                onShareFile(path, mime)?.let { intent ->
                                    runCatching { context.startActivity(Intent.createChooser(intent, "分享发布前体检报告")) }
                                }
                            },
                            status = CueStatus.INFO
                        )
                    }
                }

                Text(
                    text = FilmDiagnosisReport.ADVISORY_NOTE + "\n" + PrePublishCheckReport.ADVISORY_NOTE +
                        if (preReport.isDemoData) "\n演示数据 · 非真实拍摄，仅用于体验产品流程。" else "",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        },
        confirmButton = {
            CueTextAction(text = "完成", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

@Composable
private fun DiagnosisGroupBlock(
    group: DiagnosisGroup,
    items: List<DiagnosisItem>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onAction: (DiagnosisItem) -> Unit,
    expandedEvidence: Set<String>,
    onToggleEvidence: (String) -> Unit
) {
    val status = group.cueStatus()
    val title = when (group) {
        DiagnosisGroup.BLOCKING -> "阻断（会挡住导出）"
        DiagnosisGroup.ADVISORY -> "建议（不阻断导出）"
        DiagnosisGroup.UNCHECKED -> "未检查（不代表通过）"
    }
    val hint = when (group) {
        DiagnosisGroup.BLOCKING -> if (items.isEmpty()) "没有会挡住导出的问题" else "默认展开；建议先处理这些再导出"
        DiagnosisGroup.ADVISORY -> if (items.isEmpty()) "没有额外建议" else "按需处理，不影响直接导出"
        DiagnosisGroup.UNCHECKED -> if (items.isEmpty()) "相关检查都已运行" else "还没运行 / 还没扫描的检查，不能当作通过"
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(status.container)
                .clickable(onClick = onToggle)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CueTag(text = "${group.label} ${items.size}", status = status)
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = hint,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (expanded) "收起${group.label}" else "展开${group.label}",
                tint = CueColors.InkSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
        if (expanded) {
            Spacer(modifier = Modifier.height(6.dp))
            if (items.isEmpty()) {
                Text(
                    text = when (group) {
                        DiagnosisGroup.BLOCKING -> "已检查项没有发现会挡住导出的问题。"
                        DiagnosisGroup.ADVISORY -> "已检查项没有额外建议。"
                        DiagnosisGroup.UNCHECKED -> "当前相关检查均已运行。"
                    },
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = CueColors.InkSecondary
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEach { item ->
                        DiagnosisDetailCard(
                            item = item,
                            evidenceExpanded = item.id in expandedEvidence,
                            onToggleEvidence = { onToggleEvidence(item.id) },
                            onAction = onAction
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosisDetailCard(
    item: DiagnosisItem,
    evidenceExpanded: Boolean,
    onToggleEvidence: () -> Unit,
    onAction: (DiagnosisItem) -> Unit
) {
    StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, contentPadding = 10.dp) {
        Row(verticalAlignment = Alignment.Top) {
            CueTag(text = item.group.label, status = item.group.cueStatus())
            if (!item.riskLabel.isNullOrBlank() && item.riskLabel != item.group.label) {
                Spacer(modifier = Modifier.width(4.dp))
                CueTag(text = item.riskLabel, status = item.group.cueStatus(), showDot = false)
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = item.title,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = item.reason,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = CueColors.InkSecondary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "定位：${FilmDiagnosisFormat.locationLabel(item)}",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        if (item.locationNote.isNotBlank()) {
            Text(
                text = if (item.locationReliable) "定位说明：${item.locationNote}" else "无法可靠定位说明：${item.locationNote}",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = "来源：${FilmDiagnosisFormat.sourceSummary(item)} · 稳定 ID：${item.id}",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )

        val hasMoreEvidence = item.evidence.size > 1 ||
            item.evidence.any { it.detailLines.isNotEmpty() || it.summary != item.reason }
        if (hasMoreEvidence) {
            CueTextAction(
                text = if (evidenceExpanded) "收起原始依据（${item.evidence.size}）" else "展开原始依据（${item.evidence.size}）",
                onClick = onToggleEvidence,
                status = CueStatus.INFO
            )
            if (evidenceExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.evidence.forEach { evidence ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(CueColors.CardSurface)
                                .padding(8.dp)
                        ) {
                            Text(
                                text = FilmDiagnosisFormat.evidenceHeadline(evidence),
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary
                            )
                            if (evidence.summary.isNotBlank() && evidence.summary != item.reason) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = evidence.summary,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                            }
                            evidence.detailLines.forEach { line ->
                                Spacer(modifier = Modifier.height(1.dp))
                                Text(
                                    text = "· $line",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                            }
                        }
                    }
                }
            }
        } else {
            item.evidence.firstOrNull()?.let { evidence ->
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = FilmDiagnosisFormat.evidenceHeadline(evidence),
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary
                )
            }
        }

        val action = item.action
        if (action != null && action.kind != DiagnosisActionKind.NONE) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                CueTonalButton(
                    text = action.label,
                    onClick = { onAction(item) },
                    status = item.group.cueStatus(),
                    compact = true
                )
            }
        }
    }
}

@Composable
private fun PrePublishRuleRow(item: PrePublishCheckItem) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CueTag(text = item.status.label, status = item.status.toCueStatus())
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = item.title,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = item.reason,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        item.details.forEach { detail ->
            Text(
                text = "· $detail",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}

private fun PrePublishStatus.toCueStatus(): CueStatus = when (this) {
    PrePublishStatus.PASS -> CueStatus.SUCCESS
    PrePublishStatus.WARN -> CueStatus.WARNING
    PrePublishStatus.FAIL -> CueStatus.ERROR
}
