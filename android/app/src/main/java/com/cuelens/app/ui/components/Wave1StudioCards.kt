package com.cuelens.app.ui.components

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.CropPortrait
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.history.HistorySummaryItem
import com.cuelens.app.jumpcut.JumpCutProjectSummary
import com.cuelens.app.reframe.ReframeMode
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus

/**
 * 自动静音剪除 / 气口压缩卡片（纯 Kotlin RMS 能量检测，非 AI 模型）。
 */
@Composable
fun JumpCutCard(
    summary: JumpCutProjectSummary?,
    isAnalyzing: Boolean,
    onAnalyzeAndApply: (minSilenceMs: Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var thresholdMs by remember { mutableLongStateOf(600L) }
    val thresholds = listOf(450L, 600L, 900L)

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
                    imageVector = Icons.Outlined.ContentCut,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "静音气口压缩",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            CueTag(text = "RMS检测·非AI", status = CueStatus.NEUTRAL, showDot = false)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = summary?.let {
                if (it.affectedClipCount > 0) {
                    "检出 ${it.totalRemovedPauses} 处长停顿（约省 ${"%.1f".format(it.totalSavedMs / 1000.0)}s），已保护 ${it.lockedSkippedCount} 条锁定镜头"
                } else {
                    "当前口播节奏紧凑，未发现可压缩的长停顿。"
                }
            } ?: "自动跳过口播冷场停顿，前后保留 120ms 自然缓冲防吞字，支持多步撤销。",
            fontSize = 11.sp,
            color = CueColors.InkSecondary
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            thresholds.forEach { ms ->
                val active = thresholdMs == ms
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) CueColors.InkPrimary else CueColors.SurfaceMuted)
                        .clickable { thresholdMs = ms }
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = ">${ms}ms",
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (isAnalyzing) CueColors.SurfaceMuted else CueColors.AccentBlue)
                    .clickable(enabled = !isAnalyzing) { onAnalyzeAndApply(thresholdMs) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (isAnalyzing) "分析中…" else "一键压缩",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isAnalyzing) CueColors.InkSecondary else Color.White
                )
            }
        }
    }
}

/**
 * 竖屏智能构图跟随卡片（Smart Reframe 9:16 / 3:4）。
 */
@Composable
fun SmartReframeCard(
    activeMode: ReframeMode,
    summaryText: String,
    onSelectMode: (ReframeMode) -> Unit,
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
                    imageVector = Icons.Outlined.CropPortrait,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "竖屏智能构图",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1
                )
            }
            CueTag(text = "构图跟随·非生成", status = CueStatus.NEUTRAL, showDot = false)
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = summaryText.ifBlank { "导出 9:16 / 3:4 时按主体重心平滑平移裁切窗口，防止切掉人物。" },
            fontSize = 11.sp,
            color = CueColors.InkSecondary
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ReframeMode.entries.forEach { mode ->
                val active = mode == activeMode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) CueColors.InkPrimary else CueColors.SurfaceMuted)
                        .clickable { onSelectMode(mode) }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = mode.label,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

/**
 * 多步撤销 / 重做历史栏（可展开查看最近 20 步并点击跳转）。
 */
@Composable
fun UndoRedoHistoryBar(
    canUndo: Boolean,
    canRedo: Boolean,
    undoCount: Int,
    redoCount: Int,
    entries: List<HistorySummaryItem>,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onJumpToIndex: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 14.dp,
        containerColor = CueColors.CardSurface,
        borderColor = CueColors.BorderHairline,
        contentPadding = 8.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                StudioPill(
                    onClick = onUndo,
                    enabled = canUndo,
                    containerColor = if (canUndo) CueColors.SurfaceMuted else CueColors.SurfaceMuted.copy(alpha = 0.45f),
                    horizontalPadding = 9.dp,
                    verticalPadding = 5.dp
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "撤销", tint = CueColors.InkPrimary, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("撤销($undoCount)", fontSize = 10.sp, color = CueColors.InkPrimary, maxLines = 1, softWrap = false)
                }
                StudioPill(
                    onClick = onRedo,
                    enabled = canRedo,
                    containerColor = if (canRedo) CueColors.SurfaceMuted else CueColors.SurfaceMuted.copy(alpha = 0.45f),
                    horizontalPadding = 9.dp,
                    verticalPadding = 5.dp
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "重做", tint = CueColors.InkPrimary, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("重做($redoCount)", fontSize = 10.sp, color = CueColors.InkPrimary, maxLines = 1, softWrap = false)
                }
            }
            StudioPill(
                onClick = { expanded = !expanded },
                containerColor = CueColors.AccentBlueSoft,
                horizontalPadding = 8.dp,
                verticalPadding = 5.dp
            ) {
                Icon(Icons.Outlined.History, contentDescription = "历史栈", tint = CueColors.AccentBlue, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(3.dp))
                Text(if (expanded) "收起历史" else "历史(${entries.size})", fontSize = 10.sp, color = CueColors.AccentBlue, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (entries.isEmpty()) {
                    Text("暂无剪辑操作记录", fontSize = 10.sp, color = CueColors.InkSecondary)
                } else {
                    entries.take(8).forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (item.isCurrent) CueColors.AccentBlueSoft else CueColors.SurfaceMuted.copy(alpha = 0.55f))
                                .clickable { onJumpToIndex(item.index) }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${item.index + 1}. ${item.label}",
                                fontSize = 10.sp,
                                fontWeight = if (item.isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (item.isFuture) CueColors.InkSecondary else CueColors.InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = when {
                                    item.isCurrent -> "当前"
                                    item.isFuture -> "可重做"
                                    else -> "回退"
                                },
                                fontSize = 9.sp,
                                color = if (item.isCurrent) CueColors.AccentBlue else CueColors.InkSecondary
                            )
                        }
                    }
                    if (entries.isNotEmpty()) {
                        Text(
                            text = "回到最初状态",
                            fontSize = 10.sp,
                            color = CueColors.AccentCoral,
                            modifier = Modifier
                                .clickable { onJumpToIndex(-1) }
                                .padding(top = 2.dp, start = 4.dp)
                        )
                    }
                }
            }
        }
    }
}
