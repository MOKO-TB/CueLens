package com.cuelens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cuelens.app.capsule.TimeCapsuleEngine
import com.cuelens.app.model.CapsuleKind
import com.cuelens.app.model.TimeCapsuleDraft
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 「时间胶囊 · 回忆重温」统一入口卡：项目页与语义相册共用。
 *
 * - 展示端侧自动聚合出的回忆胶囊数量与最近一条应用内本地提醒（有「去年今日」时高亮为琥珀底）；
 * - 只要包含演示片段就显示「演示数据」标签；
 * - 整卡可点击（≥48dp 触控热区），无任何联网 / 系统通知 / 后台任务依赖。
 */
@Composable
fun TimeCapsuleEntryCard(
    capsules: List<TimeCapsuleDraft>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val reminder = remember(capsules) { TimeCapsuleEngine.buildReminder(capsules) }
    val includesDemo = remember(capsules) { capsules.any { it.isDemo } }
    val hasOnThisDay = remember(capsules) { capsules.any { it.kind == CapsuleKind.ON_THIS_DAY } }
    val container = if (hasOnThisDay) CueColors.AccentAmberSoft else CueColors.SurfaceSubtle
    val border = if (hasOnThisDay) CueColors.AccentAmber.copy(alpha = 0.38f) else CueColors.BorderHairline
    val reminderLine = reminder?.body?.removePrefix("本地提醒（应用内）：")
        ?: "拍摄或导入素材后，自动按去年今日 / 本学期回顾 / 同店二刷 / 旅行重温聚合"
    val badgeLabel = when {
        hasOnThisDay -> "去重温"
        capsules.isNotEmpty() -> "打开"
        else -> "了解"
    }

    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusXl,
        containerColor = container,
        borderColor = border,
        contentPadding = if (compact) 12.dp else CueDimens.spaceLg,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CueDimens.touchTarget),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 36.dp else 40.dp)
                    .clip(CircleShape)
                    .background(CueColors.TintLavenderSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = CueColors.AccentViolet,
                    modifier = Modifier.size(CueDimens.iconSizeMd)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "时间胶囊 · 回忆重温",
                        fontSize = if (compact) CueTypography.cardTitleSize else CueTypography.sectionTitleSize,
                        lineHeight = if (compact) CueTypography.cardTitleLine else CueTypography.sectionTitleLine,
                        fontWeight = CueTypography.titleWeight,
                        color = CueColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (includesDemo) {
                        Spacer(modifier = Modifier.width(6.dp))
                        CueTag(text = "演示数据", status = CueStatus.DEMO)
                    }
                }
                Text(
                    text = reminderLine,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary,
                    maxLines = if (compact) 2 else 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!compact) {
                    Text(
                        text = "应用内提醒 · 端侧离线聚合 · 无 Key 可用",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(CueDimens.radiusMd))
                    .background(CueColors.InkPrimary)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeLabel,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.OnInkPrimary
                )
            }
        }
    }
}
