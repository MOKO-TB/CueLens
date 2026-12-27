package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Restore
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.compare.CreatorDecisionLogic
import com.cuelens.app.compare.CreatorDecisionLogic.DecisionCategory
import com.cuelens.app.compare.CreatorDecisionLogic.DecisionItem
import com.cuelens.app.compare.CreatorDecisionLogic.DecisionSeverity
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus

/**
 * P06 · 创作者决定面板：列出删减、顺序、保留原声、换画面、字幕修改与被保留的转折。
 * - 每条都可点击定位并回听前后 3 秒（回听条上有「返回」）；
 * - 缺失项明确标「无法还原 / 媒体缺失」；
 * - 脱敏摘要只在用户主动点「导出脱敏摘要」时生成，面板不预生成。
 */
@Composable
internal fun CreatorDecisionPanel(
    report: CreatorDecisionLogic.CreatorDecisionReport,
    selectedTraceKey: String?,
    onSelect: (DecisionItem) -> Unit,
    exportText: String?,
    exportCopied: Boolean,
    onExport: () -> Unit,
    onDismissExport: () -> Unit,
    onCopyExport: () -> Unit,
    onShareExport: () -> Unit,
    modifier: Modifier = Modifier,
    listMaxHeight: Dp = 280.dp
) {
    var notesExpanded by remember { mutableStateOf(false) }
    StudioCard(modifier = modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.Compare,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "创作者决定 · 两版差异清单",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = "A「${report.leftName}」→ B「${report.rightName}」",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            StudioPill(
                onClick = onExport,
                containerColor = CueColors.AccentBlueSoft,
                borderColor = CueColors.AccentBlue.copy(alpha = 0.35f),
                horizontalPadding = 9.dp,
                verticalPadding = 5.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = "导出脱敏摘要",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.AccentBlue,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = report.summaryLine,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (report.hasDifferences) CueColors.InkPrimary else CueColors.InkSecondary
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DecisionCategory.entries.forEach { cat ->
                val n = report.countOf(cat)
                CueTag(
                    text = "${cat.label} $n",
                    status = if (n > 0) categoryStatus(cat) else CueStatus.NEUTRAL,
                    showDot = n > 0
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = "保留原声：A 入剪 ${report.leftIncludedCount} 段中 ${report.leftOriginalAudioKeptCount} 段有声（静音 ${report.leftMutedCount}）" +
                " · B 入剪 ${report.rightIncludedCount} 段中 ${report.rightOriginalAudioKeptCount} 段有声（静音 ${report.rightMutedCount}）",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )

        if (exportText != null) {
            Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusSm))
                    .background(CueColors.SurfaceSubtle)
                    .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(CueDimens.radiusSm))
                    .padding(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "脱敏摘要（仅本次主动导出生成）",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CueColors.InkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    StudioPill(
                        onClick = onCopyExport,
                        containerColor = CueColors.CardSurface,
                        borderColor = CueColors.BorderHairline,
                        horizontalPadding = 8.dp,
                        verticalPadding = 4.dp,
                        minTouchTarget = true
                    ) {
                        Text("复制", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary, maxLines = 1)
                    }
                    StudioPill(
                        onClick = onShareExport,
                        containerColor = CueColors.AccentBlueSoft,
                        borderColor = CueColors.AccentBlue.copy(alpha = 0.35f),
                        horizontalPadding = 8.dp,
                        verticalPadding = 4.dp,
                        minTouchTarget = true
                    ) {
                        Text("分享", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = CueColors.AccentBlue, maxLines = 1)
                    }
                    StudioPill(
                        onClick = onDismissExport,
                        containerColor = CueColors.SurfaceMuted,
                        horizontalPadding = 8.dp,
                        verticalPadding = 4.dp,
                        minTouchTarget = true
                    ) {
                        Text("收起", fontSize = 10.sp, color = CueColors.InkSecondary, maxLines = 1)
                    }
                }
                if (exportCopied) {
                    Text(
                        text = "已复制到剪贴板",
                        fontSize = 10.sp,
                        color = CueStatus.SUCCESS.content
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = exportText,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    fontFamily = FontFamily.Monospace,
                    color = CueColors.InkPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 190.dp)
                        .verticalScroll(rememberScrollState())
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        if (report.items.isEmpty()) {
            Text(
                text = "未发现版本快照记录的差异。未保存的字段见下方「口径与无法还原项」，不据此断言两版成片完全相同。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        } else {
            Text(
                text = "点任一变化可定位并回听前后 3 秒；回听条上的「返回」可停止并回到原位置。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
            Spacer(Modifier.height(3.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = listMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                report.items.forEach { item ->
                    CreatorDecisionRow(
                        item = item,
                        selected = item.traceKey == selectedTraceKey,
                        onClick = { onSelect(item) }
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "口径：快照未保存的字段（换画面、逐句字幕时间轴等）标「无法还原」；不把任何改动归因给 AI。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(4.dp))
            StudioPill(
                onClick = { notesExpanded = !notesExpanded },
                containerColor = CueColors.SurfaceMuted,
                horizontalPadding = 8.dp,
                verticalPadding = 4.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = if (notesExpanded) "收起口径" else "展开口径（${report.notes.size}）",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        if (notesExpanded) {
            Spacer(Modifier.height(3.dp))
            report.notes.forEach { note ->
                Text(
                    text = "· $note",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary
                )
            }
        }
    }
}

@Composable
private fun CreatorDecisionRow(
    item: DecisionItem,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusSm)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) CueColors.AccentBlueSoft else CueColors.SurfaceSubtle)
            .border(
                width = 1.dp,
                color = if (selected) CueColors.AccentBlue.copy(alpha = 0.55f) else CueColors.BorderHairline,
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = item.id,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.AccentBlue,
                maxLines = 1
            )
            CueTag(text = item.category.label, status = categoryStatus(item.category), showDot = false)
            CueTag(
                text = severityStatusLabel(item.severity),
                status = severityStatus(item.severity),
                showDot = false
            )
            if (item.unrestorable) CueTag(text = "无法还原", status = CueStatus.WARNING, showDot = false)
            if (item.mediaMissing) CueTag(text = "媒体缺失", status = CueStatus.WARNING, showDot = false)
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = Icons.Outlined.PlayArrow,
                contentDescription = null,
                tint = if (item.replayable) CueColors.AccentBlue else CueColors.InkMuted,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = if (item.replayable) "${item.primarySide} 侧 · 可回听" else "${item.primarySide} 侧 · 不可回听",
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (item.replayable) CueColors.AccentBlue else CueColors.InkMuted,
                maxLines = 1,
                softWrap = false
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = item.title,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        Text(
            text = item.detail,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        Text(
            text = "依据：${item.evidence}",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        Text(
            text = buildString {
                append("追踪：${item.traceKey} · ${item.materialDisplay}")
                val s = item.sourceStartMs
                val e = item.sourceEndMs
                if (s != null && e != null && e > s) {
                    append(" · 源 ${CreatorDecisionLogic.fmtMs(s)}–${CreatorDecisionLogic.fmtMs(e)}")
                }
            },
            fontSize = 9.sp,
            lineHeight = 13.sp,
            color = CueColors.InkMuted
        )
    }
}

/** 回听条：点击差异后显示在统一控制条下方；「返回」停止回听并回到原位置。 */
@Composable
internal fun CreatorReplayBar(
    item: DecisionItem,
    playing: Boolean,
    statusText: String,
    onReplay: () -> Unit,
    onStopReplay: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        contentPadding = 8.dp,
        containerColor = CueColors.AccentBlueSoft,
        borderColor = CueColors.AccentBlue.copy(alpha = 0.35f)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (playing) Icons.Outlined.PlayArrow else Icons.Outlined.Restore,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "回听差异 ${item.id} · ${item.category.label} · ${item.title}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusText.ifBlank {
                        if (item.replayable) {
                            "可回听前后 3 秒（${item.materialDisplay}）"
                        } else if (item.unrestorable) {
                            "旧素材记录缺失，无法还原与回听；可查看差异或返回"
                        } else {
                            "旧媒体缺失，无法回听；可查看差异或返回"
                        }
                    },
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            if (item.replayable) {
                StudioPill(
                    onClick = if (playing) onStopReplay else onReplay,
                    containerColor = CueColors.CardSurface,
                    borderColor = CueColors.AccentBlue.copy(alpha = 0.35f),
                    horizontalPadding = 9.dp,
                    verticalPadding = 5.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = if (playing) "停止" else "回听",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.AccentBlue,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Spacer(Modifier.width(4.dp))
            }
            StudioPill(
                onClick = onBack,
                containerColor = CueColors.InkPrimary,
                horizontalPadding = 9.dp,
                verticalPadding = 5.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = "返回",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.OnInkPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

private fun categoryStatus(category: DecisionCategory): CueStatus = when (category) {
    DecisionCategory.REMOVED -> CueStatus.ERROR
    DecisionCategory.ORDER -> CueStatus.INFO
    DecisionCategory.ORIGINAL_AUDIO -> CueStatus.INFO
    DecisionCategory.PICTURE -> CueStatus.WARNING
    DecisionCategory.SUBTITLE -> CueStatus.WARNING
    DecisionCategory.TURN -> CueStatus.SUCCESS
}

private fun severityStatus(severity: DecisionSeverity): CueStatus = when (severity) {
    DecisionSeverity.CRITICAL -> CueStatus.ERROR
    DecisionSeverity.WARNING -> CueStatus.WARNING
    DecisionSeverity.NOTICE -> CueStatus.INFO
    DecisionSeverity.INFO -> CueStatus.NEUTRAL
}

private fun severityStatusLabel(severity: DecisionSeverity): String = severity.label
