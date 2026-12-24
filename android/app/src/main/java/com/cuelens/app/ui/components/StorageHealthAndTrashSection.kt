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
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import com.cuelens.app.storage.RecycledClipItem
import com.cuelens.app.storage.StorageHealthReport
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 档案页紧凑入口卡片：展示存储体检状态与 30 天回收站待恢复数，点击打开「隐私与数据管理」。
 */
@Composable
fun StorageHealthEntryCard(
    reclaimableBytes: Long,
    orphanCount: Int,
    trashCount: Int,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onOpen() },
        cornerRadius = 16.dp,
        containerColor = CueColors.CardSurface,
        borderColor = CueColors.BorderHairline,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = CueLineIcons.StorageTrash,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "存储体检与回收站",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = CueColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            if (orphanCount > 0) {
                                append("可释放 ${PrivacyDataFlowBuilder.formatBytes(reclaimableBytes)}（$orphanCount 个孤儿文件）")
                            } else {
                                append("存储整洁，无残留孤儿缓存")
                            }
                            if (trashCount > 0) append(" · 回收站 $trashCount 项")
                        },
                        fontSize = 11.sp,
                        color = CueColors.InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            CueTag(
                text = if (orphanCount > 0 || trashCount > 0) "查看处理" else "健康",
                status = if (orphanCount > 0) CueStatus.WARNING else CueStatus.SUCCESS,
                showDot = false
            )
        }
    }
}

/**
 * 嵌入「隐私与数据管理」弹窗内的存储体检（孤儿文件一键清理）与 30 天安全回收站分区。
 */
@Composable
fun StorageHealthAndTrashSection(
    report: StorageHealthReport?,
    recycledItems: List<RecycledClipItem>,
    isBusy: Boolean,
    onRescanHealth: () -> Unit,
    onCleanOrphans: () -> Unit,
    onRestoreClip: (RecycledClipItem) -> Unit,
    onDeleteRecycledPermanently: (RecycledClipItem) -> Unit,
    onEmptyTrash: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(CueDimens.spaceSm)
    ) {
        // 1) 存储体检（孤儿文件精准清理）
        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = CueDimens.radiusLg,
            containerColor = CueColors.SurfaceSubtle,
            contentPadding = 12.dp
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = CueLineIcons.StorageTrash,
                            contentDescription = null,
                            tint = CueColors.AccentBlue,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "存储体检 · 孤儿文件清理",
                            fontSize = CueTypography.cardTitleSize,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    CueTag(
                        text = report?.healthLabel ?: "待扫描",
                        status = if ((report?.orphans?.size ?: 0) > 0) CueStatus.WARNING else CueStatus.SUCCESS,
                        showDot = false
                    )
                }

                Text(
                    text = when {
                        report == null -> "点击扫描无引用的缩略图、旧配音、残留延时帧与过期临时缓存（不触碰活跃原片与系统相册）。"
                        report.orphans.isEmpty() -> "已扫描 ${report.scannedFilesCount} 个私有文件，未发现无引用的孤儿缓存。"
                        else -> "已扫描 ${report.scannedFilesCount} 个文件，发现 ${report.orphans.size} 个孤儿文件，可安全释放 ${PrivacyDataFlowBuilder.formatBytes(report.totalReclaimableBytes)}。"
                    },
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                if (report != null && report.orphans.isNotEmpty()) {
                    val grouped = report.orphans.groupBy { it.category }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        grouped.forEach { (cat, list) ->
                            val bytes = list.sumOf { it.sizeBytes }
                            Text(
                                text = "· ${cat.label}：${list.size} 个（${PrivacyDataFlowBuilder.formatBytes(bytes)}）",
                                fontSize = 11.sp,
                                color = CueColors.InkPrimary
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CueTextAction(text = "重新体检", onClick = onRescanHealth, status = CueStatus.INFO)
                    Spacer(Modifier.weight(1f))
                    if (report != null && report.orphans.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (isBusy) CueColors.SurfaceMuted else CueColors.AccentBlue)
                                .clickable(enabled = !isBusy) { onCleanOrphans() }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (isBusy) "清理中…" else "一键清理",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isBusy) CueColors.InkSecondary else Color.White,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        // 2) 30 天安全回收站
        StudioCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = CueDimens.radiusLg,
            containerColor = CueColors.SurfaceSubtle,
            contentPadding = 12.dp
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "安全回收站（30 天后悔药）",
                        fontSize = CueTypography.cardTitleSize,
                        fontWeight = CueTypography.titleWeight,
                        color = CueColors.InkPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (recycledItems.isNotEmpty()) {
                        CueTextAction(text = "清空", onClick = onEmptyTrash, status = CueStatus.ERROR)
                    } else {
                        CueTag(text = "空", status = CueStatus.NEUTRAL, showDot = false)
                    }
                }

                if (recycledItems.isEmpty()) {
                    Text(
                        text = "删除的片段会先移入本地回收站保留 30 天，误删可随时连同裁剪、字幕、标签与原片一键恢复。",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        recycledItems.take(12).forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(CueColors.CardSurface)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.displayLabel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CueColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${item.projectTitle} · ${"%.1f".format(item.durationMs / 1000.0)}s · 剩 ${item.daysRemaining()} 天",
                                        fontSize = 10.sp,
                                        color = CueColors.InkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    CueTextAction(text = "恢复", onClick = { onRestoreClip(item) }, status = CueStatus.INFO)
                                    CueTextAction(text = "销毁", onClick = { onDeleteRecycledPermanently(item) }, status = CueStatus.ERROR)
                                }
                            }
                        }
                        if (recycledItems.size > 12) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "仅展示最近 12 条，共 ${recycledItems.size} 条待恢复片段。",
                                fontSize = 10.sp,
                                color = CueColors.InkSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}
