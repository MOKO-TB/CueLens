package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.cuelens.app.model.DirectorNote
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.model.SlotGapReportItem
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.DirectorNotesGapSection
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 项目页/剪辑台共用的拍后缺口报告，可逐槽位跳转取景器。
 * 传入 [directorNotes] 时在清单顶部展示「导演笔记 · 叙事结构诊断」区块（评分 + 四幕 + 优先建议）：
 * 点击建议可定位到剪辑台对应片段，或打开补拍 / 替换建议（不会自动改动时间线）。
 */
@Composable
fun PostShootGapReportDialog(
    report: PostShootGapReport,
    feedbackMessage: String? = null,
    onShootSlot: (Long) -> Unit,
    onCalibrateHint: (ShotType, Boolean) -> Unit,
    onDismiss: () -> Unit,
    directorNotes: StoryArcReport? = null,
    onLocateStoryArcClip: (clipId: Long, globalStartMs: Long) -> Unit = { _, _ -> },
    onStartStoryArcReshoot: (DirectorNote) -> Unit = {}
) {
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "素材缺口报告 + 补拍清单",
                subtitle = "${report.projectTitle} · ${report.coveredSlots}/${report.totalSlots} 槽位可用",
                icon = Icons.Outlined.Assignment,
                iconTint = if (report.isDemoData) CueColors.AccentCoral else CueColors.AccentBlue
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (report.isDemoData) {
                    CueStatusBanner(
                        message = "演示数据：以下为程序生成素材的示例报告，不代表真实拍摄。",
                        status = CueStatus.DEMO
                    )
                }
                Text(
                    text = report.summary,
                    fontSize = CueTypography.bodySize,
                    lineHeight = CueTypography.bodyLine,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = report.calibrationNote,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                feedbackMessage?.let {
                    CueStatusBanner(message = it, status = CueStatus.SUCCESS)
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (directorNotes != null) {
                        item(key = "director_notes_section") {
                            DirectorNotesGapSection(
                                report = directorNotes,
                                onLocateClip = onLocateStoryArcClip,
                                onStartReshoot = onStartStoryArcReshoot
                            )
                        }
                    }
                    items(report.items, key = { it.slotId }) { item ->
                        GapReportItemCard(
                            item = item,
                            onShootSlot = { onShootSlot(item.slotId) },
                            onCalibrateHint = { onCalibrateHint(item.shotType, it) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(text = "完成", onClick = onDismiss)
        },
        dismissButton = {
            CueTextAction(text = "稍后再看", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

/** 单个槽位清单项：浅底描边卡 + 右上状态标签 + 底部操作区。 */
@Composable
private fun GapReportItemCard(
    item: SlotGapReportItem,
    onShootSlot: () -> Unit,
    onCalibrateHint: (Boolean) -> Unit
) {
    val status = when (item.status) {
        SlotGapStatus.COVERED -> CueStatus.SUCCESS
        SlotGapStatus.LOW_QUALITY -> CueStatus.ERROR
        SlotGapStatus.MISSING -> CueStatus.INFO
    }
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.SurfaceSubtle)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
            .padding(CueDimens.spaceMd),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${item.orderIndex + 1}. ${item.title} · ${item.shotType.label}",
                fontSize = CueTypography.bodySize,
                lineHeight = CueTypography.bodyLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            CueTag(text = item.status.displayName, status = status)
        }
        Text(
            text = "已有 ${item.clipCount} 段 / 可用 ${item.usableClipCount} 段",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = item.advice,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkPrimary
        )
        Spacer(modifier = Modifier.height(4.dp))
        // 操作区分两行，保证窄屏弹窗内文字不折行、不截断：
        // 第一行：补拍（浅色调主操作）；第二行：这类提示有用 / 没用（反馈文字操作成对出现）
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            CueTonalButton(
                text = "去取景页补拍",
                onClick = onShootSlot,
                status = CueStatus.INFO,
                icon = Icons.Outlined.Videocam
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                CueTextAction(
                    text = "这类提示有用",
                    onClick = { onCalibrateHint(true) },
                    status = CueStatus.SUCCESS
                )
                CueTextAction(
                    text = "没用",
                    onClick = { onCalibrateHint(false) },
                    status = CueStatus.ERROR
                )
            }
        }
    }
}
