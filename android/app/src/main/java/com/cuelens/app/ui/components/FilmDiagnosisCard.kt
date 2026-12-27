package com.cuelens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.diagnosis.DiagnosisActionKind
import com.cuelens.app.diagnosis.DiagnosisGroup
import com.cuelens.app.diagnosis.DiagnosisItem
import com.cuelens.app.diagnosis.FilmDiagnosisFormat
import com.cuelens.app.diagnosis.FilmDiagnosisReport
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/** 诊断三组 → 语义状态色：阻断=错误、建议=警告、未检查=信息。 */
internal fun DiagnosisGroup.cueStatus(): CueStatus = when (this) {
    DiagnosisGroup.BLOCKING -> CueStatus.ERROR
    DiagnosisGroup.ADVISORY -> CueStatus.WARNING
    DiagnosisGroup.UNCHECKED -> CueStatus.INFO
}

/**
 * R13 ·「成片诊断」剪辑台入口卡：
 * - 只读展示 [FilmDiagnosisReport] 的三组计数与结论句（不编造综合分）；
 * - 默认展开阻断项，每条阻断可直接点动作（1 次点击到定位 / 打开对应面板）；
 * - 无阻断时优先展示第一条未检查 / 建议项，提醒用户「未检查不代表通过」；
 * - 「查看全部」打开统一诊断弹窗（含三组完整清单、原始依据与全部规则明细）。
 *
 * 卡片本身不发起扫描、上传、云端分析，也不改变任何导出 / 分享门禁。
 */
@Composable
fun FilmDiagnosisCard(
    report: FilmDiagnosisReport,
    onAction: (DiagnosisItem) -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    var blockingExpanded by remember(report.projectId) { mutableStateOf(true) }
    val overallStatus = when (report.overallGroup) {
        DiagnosisGroup.BLOCKING -> CueStatus.ERROR
        DiagnosisGroup.UNCHECKED -> CueStatus.INFO
        DiagnosisGroup.ADVISORY -> CueStatus.WARNING
        null -> CueStatus.SUCCESS
    }
    val bannerTitle = when (report.overallGroup) {
        DiagnosisGroup.BLOCKING -> "有 ${report.blockingCount} 项会挡住导出"
        DiagnosisGroup.UNCHECKED -> "还没检查完"
        DiagnosisGroup.ADVISORY -> "未发现阻断项"
        null -> "已检查项未发现问题"
    }

    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        containerColor = CueColors.CardSurface,
        borderColor = CueColors.BorderHairline,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = CueLineIcons.QaCheck,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "成片诊断",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "阻断 ${report.blockingCount} · 建议 ${report.advisoryCount} · 未检查 ${report.uncheckedCount}",
                    fontSize = 10.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            CueTextAction(
                text = "查看全部",
                onClick = onOpenAll,
                status = CueStatus.INFO
            )
        }

        Spacer(Modifier.height(6.dp))
        CueStatusBanner(
            title = bannerTitle,
            message = report.headline,
            status = overallStatus
        )

        if (report.blockingItems.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { blockingExpanded = !blockingExpanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CueTag(text = "阻断 ${report.blockingCount}", status = CueStatus.ERROR)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (blockingExpanded) "已默认展开 · 点此收起" else "已收起 · 点此展开阻断项",
                    fontSize = 11.sp,
                    color = CueColors.InkSecondary,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (blockingExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (blockingExpanded) "收起阻断项" else "展开阻断项",
                    tint = CueColors.InkSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (blockingExpanded) {
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    report.blockingItems.take(2).forEach { item ->
                        DiagnosisCompactRow(item = item, onAction = onAction)
                    }
                }
                if (report.blockingItems.size > 2) {
                    CueTextAction(
                        text = "还有 ${report.blockingItems.size - 2} 项阻断 · 查看全部",
                        onClick = onOpenAll,
                        status = CueStatus.ERROR
                    )
                }
            }
        } else {
            // 无阻断时优先展示「有可执行动作」的第一项（未检查优先于建议），纯说明项（如云端建议未运行）不占卡片焦点。
            val focus = report.uncheckedItems.firstOrNull { it.action != null && it.action.kind != DiagnosisActionKind.NONE }
                ?: report.advisoryItems.firstOrNull { it.action != null && it.action.kind != DiagnosisActionKind.NONE }
                ?: report.uncheckedItems.firstOrNull()
                ?: report.advisoryItems.firstOrNull()
            if (focus != null) {
                Spacer(Modifier.height(8.dp))
                DiagnosisCompactRow(item = focus, onAction = onAction)
                val rest = report.uncheckedCount + report.advisoryCount - 1
                if (rest > 0) {
                    CueTextAction(
                        text = "查看全部 $rest 项",
                        onClick = onOpenAll,
                        status = CueStatus.INFO
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "仅展示已有结果，不因打开本卡片上传媒体；折叠诊断不会绕过发布前检查。",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
    }
}

/** 卡片内紧凑行：长文案最多 3 行省略，完整内容与原始依据在诊断弹窗查看。 */
@Composable
internal fun DiagnosisCompactRow(
    item: DiagnosisItem,
    onAction: (DiagnosisItem) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CueColors.SurfaceSubtle)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            CueTag(text = item.group.label, status = item.group.cueStatus(), showDot = true)
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "来源：${FilmDiagnosisFormat.sourceKindAndLabels(item)}",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = item.reason,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = CueColors.InkSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        val location = FilmDiagnosisFormat.locationLabel(item)
        val note = if (item.locationNote.isNotBlank()) {
            "定位：$location\n说明：${item.locationNote}"
        } else {
            "定位：$location"
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = note,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        val action = item.action
        if (action != null && action.kind != DiagnosisActionKind.NONE) {
            Spacer(Modifier.height(4.dp))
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
