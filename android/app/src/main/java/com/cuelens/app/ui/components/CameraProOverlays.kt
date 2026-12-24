package com.cuelens.app.ui.components

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.camera.CheckSeverity
import com.cuelens.app.camera.ExposureMonitorEngine
import com.cuelens.app.camera.FalseColorZone
import com.cuelens.app.camera.LightPhase
import com.cuelens.app.camera.LightRadarReport
import com.cuelens.app.camera.PreRollCheckReport
import com.cuelens.app.camera.SocialSafeZone
import com.cuelens.app.timelapse.CaptureTimelapseMode
import com.cuelens.app.timelapse.TimelapseSessionState
import com.cuelens.app.ui.theme.CueColors

/**
 * 迷你实时亮度直方图 HUD（直接消费 liveMetrics.lumaHistogram）。
 */
@Composable
fun MiniLumaHistogramHud(
    bins: List<Float>,
    falseColorEnabled: Boolean,
    onToggleFalseColor: () -> Unit,
    modifier: Modifier = Modifier
) {
    val stats = androidx.compose.runtime.remember(bins) { ExposureMonitorEngine.analyzeHistogram(bins) }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xBB0F172A))
            .border(0.8.dp, if (falseColorEnabled) Color(0xFFF59E0B) else Color(0x44FFFFFF), RoundedCornerShape(10.dp))
            .clickable { onToggleFalseColor() }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (falseColorEnabled) "伪色开" else "直方图",
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = if (falseColorEnabled) Color(0xFFFBBF24) else Color.White
            )
            Text(
                text = "高${ExposureMonitorEngine.formatPercent(stats.highlightClipRatio)}",
                fontSize = 8.sp,
                color = if (stats.highlightClipRatio > 0.14f) Color(0xFFFB7185) else Color(0xFFCBD5E1)
            )
        }
        Canvas(
            modifier = Modifier
                .width(78.dp)
                .height(26.dp)
        ) {
            val maxV = (bins.maxOrNull() ?: 1f).coerceAtLeast(0.01f)
            if (bins.isEmpty()) return@Canvas
            val barW = size.width / bins.size
            bins.forEachIndexed { idx, v ->
                val h = ((v / maxV) * size.height).coerceIn(1f, size.height)
                val norm = (idx + 0.5f) / bins.size
                val color = when {
                    norm < 0.12f -> Color(0xFF60A5FA)
                    norm > 0.90f -> Color(0xFFFB7185)
                    norm in 0.48f..0.72f -> Color(0xFF34D399)
                    else -> Color.White.copy(alpha = 0.85f)
                }
                drawRect(
                    color = color,
                    topLeft = Offset(idx * barW, size.height - h),
                    size = Size((barW - 0.8f).coerceAtLeast(1f), h)
                )
            }
        }
    }
}

/**
 * 伪色曝光图例条（开启伪色监看时显示）。
 */
@Composable
fun FalseColorLegendBar(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xC00F172A))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(
            FalseColorZone.CRUSHED_BLACK to "黑",
            FalseColorZone.SKIN_SAFE to "肤色",
            FalseColorZone.HIGHLIGHT to "亮",
            FalseColorZone.CLIPPED_WHITE to "爆"
        ).forEach { (zone, short) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(Color(zone.argb)))
                Text(short, fontSize = 9.sp, color = Color.White)
            }
        }
    }
}

/**
 * 社媒 9:16 竖屏 UI 遮挡安全区叠加层（极简半透明虚线框，不拦截点击事件）。
 */
@Composable
fun SocialSafeZoneOverlay(
    zone: SocialSafeZone,
    modifier: Modifier = Modifier
) {
    if (zone == SocialSafeZone.OFF) return
    val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val maskColor = Color(0x400F172A)
        val lineColor = Color(0xCCFFFFFF)

        // 顶部状态栏区
        val topH = h * zone.topReservedFrac
        drawRect(color = maskColor, topLeft = Offset.Zero, size = Size(w, topH))
        drawLine(lineColor, Offset(0f, topH), Offset(w, topH), strokeWidth = 1.6f, pathEffect = dash)

        // 底部文案与导航区
        val botH = h * zone.bottomReservedFrac
        val botY = h - botH
        drawRect(color = maskColor, topLeft = Offset(0f, botY), size = Size(w, botH))
        drawLine(lineColor, Offset(0f, botY), Offset(w, botY), strokeWidth = 1.6f, pathEffect = dash)

        // 右侧点赞 / 评论 / 收藏图标栏
        val railW = w * zone.rightRailWidthFrac
        val railX = w - railW
        val railTop = h * zone.rightRailTopFrac
        val railBot = h * zone.rightRailBottomFrac
        drawRect(color = maskColor, topLeft = Offset(railX, railTop), size = Size(railW, railBot - railTop))
        drawRect(
            color = lineColor,
            topLeft = Offset(railX, railTop),
            size = Size(railW, railBot - railTop),
            style = Stroke(width = 1.6f, pathEffect = dash)
        )
    }
}

/**
 * 光影黄金时段与现场站位建议微条（时间窗口 + 实时亮度直方图启发式，非 GPS / 非 AI）。
 */
@Composable
fun LightRadarStrip(
    report: LightRadarReport,
    modifier: Modifier = Modifier
) {
    val accent = when {
        report.backlitRisk -> Color(0xFFFB7185)
        report.phase == LightPhase.GOLDEN_HOUR -> Color(0xFFFBBF24)
        report.phase == LightPhase.BLUE_HOUR -> Color(0xFF60A5FA)
        else -> Color(0xFF34D399)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(Color(0xB80F172A))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(accent))
        Text(
            text = report.phase.label,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = accent,
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = report.standingAdvice,
            fontSize = 9.sp,
            color = Color(0xFFE2E8F0),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * 开拍前 1 秒防翻车体检状态灯条。
 */
@Composable
fun PreRollCheckStrip(
    report: PreRollCheckReport,
    modifier: Modifier = Modifier
) {
    val dotColor: (CheckSeverity) -> Color = { sev ->
        when (sev) {
            CheckSeverity.PASS -> Color(0xFF34D399)
            CheckSeverity.WARN -> Color(0xFFFBBF24)
            CheckSeverity.CRITICAL -> Color(0xFFFB7185)
        }
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xB80F172A))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        report.items.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor(item.severity)))
                Text(
                    text = "${item.label}${item.valueText}",
                    fontSize = 9.sp,
                    color = if (item.severity == CheckSeverity.PASS) Color(0xFFE2E8F0) else dotColor(item.severity),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/**
 * 定格动画 / 移动延时拍快捷控制栏。
 */
@Composable
fun TimelapseModeBar(
    state: TimelapseSessionState,
    autoRunning: Boolean = false,
    onSelectMode: (CaptureTimelapseMode) -> Unit,
    onCaptureFrame: () -> Unit,
    onToggleAuto: () -> Unit = {},
    onEncodeToClip: () -> Unit = {},
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xCC0F172A))
            .border(0.8.dp, Color(0x5538BDF8), RoundedCornerShape(12.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = when {
                    state.isEncoding -> "正在合成定格/延时 MP4…"
                    state.statusMessage.isNotBlank() -> state.statusMessage
                    else -> "定格/延时 · 已采 ${state.capturedFrames} 帧（约 ${"%.1f".format(state.estimatedOutputSec)}s）"
                },
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "清零",
                fontSize = 10.sp,
                color = Color(0xFFFBBF24),
                modifier = Modifier.clickable(enabled = !state.isEncoding) { onReset() }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            CaptureTimelapseMode.entries.forEach { m ->
                val active = m == state.mode
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (active) CueColors.AccentBlue else Color(0x28FFFFFF))
                        .clickable(enabled = !state.isEncoding) { onSelectMode(m) }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    Text(m.label, fontSize = 9.sp, color = Color.White, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1, softWrap = false)
                }
            }
            Spacer(Modifier.weight(1f))
            if (state.mode != CaptureTimelapseMode.STOP_MOTION) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (autoRunning) Color(0xFFFB7185) else Color(0xFF38BDF8))
                        .clickable(enabled = !state.isEncoding) { onToggleAuto() }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text(if (autoRunning) "停" else "自动", fontSize = 9.sp, color = Color(0xFF0F172A), fontWeight = FontWeight.Bold)
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color(0xFF34D399))
                    .clickable(enabled = !state.isEncoding) { onCaptureFrame() }
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            ) {
                Text("抓帧", fontSize = 9.sp, color = Color(0xFF0F172A), fontWeight = FontWeight.Bold)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (state.capturedFrames >= 2 && !state.isEncoding) Color.White else Color(0x44FFFFFF))
                    .clickable(enabled = state.capturedFrames >= 2 && !state.isEncoding) { onEncodeToClip() }
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            ) {
                Text("合成", fontSize = 9.sp, color = Color(0xFF0F172A), fontWeight = FontWeight.Bold)
            }
        }
    }
}
