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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Lock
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
import com.cuelens.app.besttake.BestTakeReport
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus

/**
 * 连拍聚类与「最佳一条」瘦身卡片（纯 Kotlin 规则评分 + 24维向量余弦相似度）。
 */
@Composable
fun BestTakeCard(
    report: BestTakeReport,
    onApplySlimming: () -> Unit,
    onPickTake: (clusterId: Int, clipId: Long) -> Unit,
    modifier: Modifier = Modifier
) {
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
                    imageVector = Icons.Outlined.AutoAwesomeMotion,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "连拍去重 · 最佳一条",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            CueTag(
                text = "规则评分·非AI",
                status = CueStatus.NEUTRAL,
                showDot = false
            )
        }
        Spacer(modifier = Modifier.height(6.dp))

        if (report.clusters.isEmpty()) {
            Text(
                text = "当前 ${report.totalEligibleClips} 条有效素材未检测到连拍重复组。",
                fontSize = 11.sp,
                color = CueColors.InkSecondary
            )
            return@StudioCard
        }

        val savedSec = report.estimatedSavedDurationMs / 1000.0
        Text(
            text = "发现 ${report.duplicateClusterCount} 组同镜连拍，可瘦身 ${report.redundantClipCount} 条（约省 ${"%.1f".format(savedSec)}s）" +
                if (report.lockedProtectedCount > 0) "，已保护 ${report.lockedProtectedCount} 条锁定镜头" else "",
            fontSize = 11.sp,
            color = CueColors.InkSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            report.clusters.take(3).forEach { cluster ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CueColors.SurfaceMuted.copy(alpha = 0.65f))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = cluster.label,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = cluster.matchBasis,
                            fontSize = 10.sp,
                            color = CueColors.AccentBlue,
                            maxLines = 1
                        )
                    }
                    cluster.items.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (item.isRecommended) CueColors.AccentEmeraldSoft else CueColors.CardSurface
                                )
                                .clickable { onPickTake(cluster.clusterId, item.clipId) }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                if (item.isRecommended) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = "推荐保留",
                                        tint = CueColors.AccentEmerald,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                } else if (item.userLocked) {
                                    Icon(
                                        imageVector = Icons.Outlined.Lock,
                                        contentDescription = "已锁定保护",
                                        tint = CueColors.AccentAmber,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                Text(
                                    text = "#${item.clipId} · ${item.score}分 · ${item.summary}",
                                    fontSize = 10.sp,
                                    color = CueColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = when {
                                    item.isRecommended -> "保留"
                                    item.userLocked -> "锁定"
                                    else -> "改选"
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    item.isRecommended -> CueColors.AccentEmerald
                                    item.userLocked -> CueColors.AccentAmber
                                    else -> CueColors.AccentBlue
                                }
                            )
                        }
                    }
                }
            }
        }

        if (report.redundantClipCount > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(CueColors.AccentBlue)
                    .clickable { onApplySlimming() }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "一键保留每组最佳（隐藏 ${report.redundantClipCount} 条，支持撤销）",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
    }
}
