package com.cuelens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.actioncut.ActionCutPair
import com.cuelens.app.actioncut.ActionCutReport
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus

/**
 * 动势顺剪（Match-on-Action）卡片：
 * 展示相邻镜头动势衔接分与顺剪建议，支持一键在动作中段裁掉起止静止缓冲帧（尊重 userLocked）。
 */
@Composable
fun ActionCutCard(
    report: ActionCutReport,
    onJumpToClip: (Long) -> Unit,
    onApplyPairCut: (ActionCutPair) -> Unit,
    onApplyAllCuts: (List<ActionCutPair>) -> Unit,
    modifier: Modifier = Modifier
) {
    val actionablePairs = report.pairs.filter { it.canAutoTrimFrom || it.canAutoTrimTo }

    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        containerColor = CueColors.CardSurface,
        borderColor = CueColors.BorderHairline,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = CueLineIcons.ActionCut,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "动势顺剪（Match-on-Action）",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            CueTag(text = "运镜规则·非AI", status = CueStatus.NEUTRAL, showDot = false)
        }

        Spacer(Modifier.height(5.dp))
        Text(
            text = report.summaryText,
            fontSize = 11.sp,
            color = CueColors.InkSecondary
        )

        if (report.pairs.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                report.pairs.take(4).forEach { pair ->
                    val badgeColor = when {
                        pair.isSmoothMatch -> Color(0xFF059669)
                        pair.continuityScore >= 60 -> CueColors.AccentBlue
                        else -> Color(0xFFD97706)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(CueColors.SurfaceSubtle)
                            .clickable { onJumpToClip(pair.fromClipId) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = "${pair.fromLabel} → ${pair.toLabel}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CueColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Text(
                                    text = "${pair.continuityScore}分",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeColor,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Text(
                                text = pair.note,
                                fontSize = 10.sp,
                                color = CueColors.InkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (pair.canAutoTrimFrom || pair.canAutoTrimTo) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CueColors.AccentBlue)
                                    .clickable { onApplyPairCut(pair) }
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = "顺剪",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }

        if (report.reorderSuggestions.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            report.reorderSuggestions.take(2).forEach { s ->
                Text(
                    text = "重排提示：${s.label} — ${s.reason}",
                    fontSize = 10.sp,
                    color = CueColors.AccentBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (actionablePairs.size >= 2) {
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(CueColors.InkPrimary)
                    .clickable { onApplyAllCuts(actionablePairs) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "一键应用全部 ${actionablePairs.size} 处顺剪建议",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.OnInkPrimary
                )
            }
        }
    }
}
