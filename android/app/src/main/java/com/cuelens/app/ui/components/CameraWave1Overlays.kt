package com.cuelens.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.director.EarbudDirectorEngine
import com.cuelens.app.director.EarbudDirectorState
import com.cuelens.app.matchcut.MatchCutMode
import com.cuelens.app.matchcut.MatchCutUiState
import com.cuelens.app.teleprompter.TeleprompterPaceState
import com.cuelens.app.teleprompter.TeleprompterPlacement
import com.cuelens.app.teleprompter.TeleprompterState
import com.cuelens.app.ui.theme.CueColors

/**
 * 幽灵叠影接镜预览覆盖层（纯端侧尾帧 Sobel 轮廓 / 半透重影）。
 */
@Composable
fun GhostMatchCutOverlay(
    bitmap: Bitmap?,
    modifier: Modifier = Modifier
) {
    if (bitmap == null || bitmap.isRecycled) return
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = "幽灵叠影接镜参考轮廓",
        contentScale = ContentScale.Crop,
        modifier = modifier.fillMaxSize()
    )
}

/**
 * 幽灵叠影接镜控制条：模式切换 + 对齐进度 + 诚实端侧标注。
 */
@Composable
fun GhostMatchCutControlBar(
    state: MatchCutUiState,
    onSelectMode: (MatchCutMode) -> Unit,
    onRefreshLastClip: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 14.dp,
        containerColor = Color(0xCC0F172A),
        borderColor = if (state.alignment?.isAligned == true) {
            CueColors.AccentEmerald
        } else {
            Color(0x6638BDF8)
        },
        contentPadding = 8.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Layers,
                    contentDescription = null,
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = when {
                        state.isLoading -> "正在提取尾帧轮廓…"
                        state.errorMessage != null -> state.errorMessage
                        state.template == null -> "暂无上一镜尾帧，拍一镜后自动锁定"
                        else -> "接镜叠影 · ${state.alignment?.score ?: 0}%"
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (state.alignment?.isAligned == true) Color(0xFF6EE7B7) else Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "重取",
                    fontSize = 10.sp,
                    color = Color(0xFF93C5FD),
                    modifier = Modifier.clickable { onRefreshLastClip() }
                )
                Text(
                    text = "关闭",
                    fontSize = 10.sp,
                    color = Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.clickable { onClose() }
                )
            }
        }
        if (state.template != null) {
            Spacer(modifier = Modifier.height(5.dp))
            LinearProgressIndicator(
                progress = { ((state.alignment?.score ?: 0) / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = if (state.alignment?.isAligned == true) CueColors.AccentEmerald else Color(0xFF38BDF8),
                trackColor = Color(0x33FFFFFF)
            )
            Spacer(modifier = Modifier.height(5.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MatchCutMode.entries.forEach { mode ->
                        val active = state.mode == mode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) Color(0xFF38BDF8) else Color(0x28FFFFFF))
                                .clickable { onSelectMode(mode) }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = mode.label,
                                fontSize = 10.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) Color(0xFF0F172A) else Color.White
                            )
                        }
                    }
                }
                Text(
                    text = state.alignment?.guidanceText ?: "尾帧Sobel边缘·纯端侧",
                    fontSize = 10.sp,
                    color = if (state.alignment?.isAligned == true) Color(0xFF6EE7B7) else Color(0xFFE2E8F0),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * 蓝牙耳机耳语导演 & 盲操状态条。
 */
@Composable
fun EarbudDirectorStatusBar(
    state: EarbudDirectorState,
    isRecording: Boolean,
    onToggleBlindControl: () -> Unit,
    onTestWhisper: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 12.dp,
        containerColor = Color(0xC8111318),
        borderColor = if (state.route.isPrivateEarbud) Color(0x6634D399) else Color(0x55FBBF24),
        contentPadding = 7.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Outlined.Headphones,
                    contentDescription = null,
                    tint = if (state.route.isPrivateEarbud) Color(0xFF34D399) else Color(0xFFFBBF24),
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "${state.route.label} · ${state.posture.label}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!state.route.isPrivateEarbud) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "防外放已拦截",
                        fontSize = 9.sp,
                        color = Color(0xFFFBBF24),
                        maxLines = 1
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (state.blindControlEnabled) CueColors.AccentBlue else Color(0x28FFFFFF))
                        .clickable { onToggleBlindControl() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (state.blindControlEnabled) "盲操开" else "盲操关",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                Text(
                    text = "试听",
                    fontSize = 9.sp,
                    color = Color(0xFF93C5FD),
                    modifier = Modifier.clickable { onTestWhisper() }
                )
            }
        }
        if (state.blindControlEnabled || state.lastBlockedReason.isNotBlank() || state.lastBlindActionLabel.isNotBlank()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = when {
                    state.lastBlindActionLabel.isNotBlank() -> "盲操已触发：${state.lastBlindActionLabel}"
                    state.lastBlockedReason.isNotBlank() && !state.route.isPrivateEarbud -> state.lastBlockedReason
                    else -> EarbudDirectorEngine.keyHintSummary(isRecording)
                },
                fontSize = 9.sp,
                color = Color(0xFFCBD5E1),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 语速自适应贴镜提词器 2.0 卡片。
 */
@Composable
fun EyeLineTeleprompterCard(
    state: TeleprompterState,
    onToggleAdaptive: () -> Unit,
    onTogglePlacement: () -> Unit,
    onStepBack: () -> Unit,
    onReset: () -> Unit,
    onCycleSpeed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeText = state.activeLine?.text ?: "暂无口播要点"
    val nextText = state.nextLine?.text.orEmpty()
    val paceLabel = when {
        state.usingSteadyFallback -> "匀速回退"
        !state.adaptiveEnabled -> "匀速滚动"
        else -> state.paceState.label
    }
    val paceColor = when {
        state.usingSteadyFallback -> Color(0xFFFBBF24)
        state.paceState == TeleprompterPaceState.SPEAKING -> Color(0xFF34D399)
        state.paceState == TeleprompterPaceState.PAUSED -> Color(0xFFFBBF24)
        else -> Color(0xFF93C5FD)
    }

    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 14.dp,
        containerColor = Color(0xC8111318),
        borderColor = Color(0x44FFFFFF),
        contentPadding = 8.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Outlined.Subtitles,
                    contentDescription = null,
                    tint = Color(0xFF93C5FD),
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "提词 · $paceLabel",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = paceColor,
                    maxLines = 1
                )
                if (state.usingSteadyFallback && state.fallbackReason.isNotBlank()) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "(${state.fallbackReason})",
                        fontSize = 9.sp,
                        color = Color(0xFFCBD5E1),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallControlChip(
                    label = if (state.adaptiveEnabled) "声控" else "匀速",
                    active = state.adaptiveEnabled && !state.usingSteadyFallback,
                    onClick = onToggleAdaptive
                )
                SmallControlChip(
                    label = if (state.placement == TeleprompterPlacement.EYE_LINE_TOP) "贴镜" else "悬浮",
                    active = state.placement == TeleprompterPlacement.EYE_LINE_TOP,
                    onClick = onTogglePlacement
                )
                SmallControlChip(
                    label = "${"%.1f".format(state.charsPerSecond)}字/s",
                    active = false,
                    onClick = onCycleSpeed
                )
                Icon(
                    imageVector = Icons.Outlined.SkipPrevious,
                    contentDescription = "退回上一句",
                    tint = Color.White,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { onStepBack() }
                )
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "重置提词",
                    tint = Color.White,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable { onReset() }
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = activeText,
            fontSize = if (state.placement == TeleprompterPlacement.EYE_LINE_TOP) 13.sp else 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (nextText.isNotBlank()) {
            Text(
                text = nextText,
                fontSize = 10.sp,
                color = Color.White.copy(alpha = 0.56f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { state.lineProgress.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = paceColor,
            trackColor = Color(0x33FFFFFF)
        )
    }
}

@Composable
private fun SmallControlChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .border(
                width = 0.8.dp,
                color = if (active) Color(0xFF34D399) else Color(0x44FFFFFF),
                shape = RoundedCornerShape(6.dp)
            )
            .background(if (active) Color(0x3334D399) else Color(0x22FFFFFF))
            .clickable { onClick() }
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            fontSize = 9.sp,
            color = if (active) Color(0xFF6EE7B7) else Color.White,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1
        )
    }
}
