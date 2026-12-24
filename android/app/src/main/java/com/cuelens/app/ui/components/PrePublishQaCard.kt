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
import androidx.compose.foundation.shape.CircleShape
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
import com.cuelens.app.qa.PrePublishQaReport
import com.cuelens.app.qa.QaStatus
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus

/**
 * 导出前 6 项智能质检门禁卡片（红黄绿灯状态 + 一键跳转问题片段）。
 */
@Composable
fun PrePublishQaCard(
    report: PrePublishQaReport,
    onJumpToClip: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val headerCueStatus = when (report.overallStatus) {
        QaStatus.PASS -> CueStatus.SUCCESS
        QaStatus.WARN -> CueStatus.WARNING
        QaStatus.BLOCK -> CueStatus.ERROR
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
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = CueLineIcons.QaCheck,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "导出前质检门禁",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            CueTag(
                text = "${report.passCount}/${report.items.size} ${report.overallStatus.label}",
                status = headerCueStatus,
                showDot = false
            )
        }

        Spacer(Modifier.height(5.dp))
        Text(
            text = report.summaryText,
            fontSize = 11.sp,
            color = CueColors.InkSecondary
        )

        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            report.items.forEach { item ->
                val dotColor = when (item.status) {
                    QaStatus.PASS -> Color(0xFF10B981)
                    QaStatus.WARN -> Color(0xFFF59E0B)
                    QaStatus.BLOCK -> Color(0xFFE11D48)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(CueColors.SurfaceSubtle)
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Spacer(Modifier.width(7.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.detail,
                                fontSize = 10.sp,
                                color = CueColors.InkSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (item.targetClipId != null && item.actionLabel != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = item.actionLabel,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.AccentBlue,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.clickable { onJumpToClip(item.targetClipId) }
                        )
                    }
                }
            }
        }
    }
}
