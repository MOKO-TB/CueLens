package com.cuelens.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.pacing.PacingCurveReport
import com.cuelens.app.pacing.PacingFixAction
import com.cuelens.app.pacing.PacingValley
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus

/**
 * 全片「节奏 × 情绪」心电图卡片（Compose Canvas 三线并发图 + 一键修波谷）。
 */
@Composable
fun PacingCurveCard(
    report: PacingCurveReport,
    onJumpToClip: (Long) -> Unit,
    onApplyFix: (PacingValley) -> Unit,
    modifier: Modifier = Modifier
) {
    val cutColor = Color(0xFF2563EB)
    val audioColor = Color(0xFF10B981)
    val motionColor = Color(0xFFF59E0B)
    val valleyColor = Color(0xFFFB7185)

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
                    imageVector = CueLineIcons.PacingPulse,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "节奏 × 情绪心电图",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            CueTag(text = "波形与规则·非AI", status = CueStatus.NEUTRAL, showDot = false)
        }

        Spacer(Modifier.height(5.dp))
        Text(
            text = report.summaryText,
            fontSize = 11.sp,
            color = CueColors.InkSecondary
        )

        if (report.points.size >= 2) {
            Spacer(Modifier.height(8.dp))
            // 图例与节奏总分
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendDot(color = cutColor, label = "切镜")
                    LegendDot(color = audioColor, label = "音量")
                    LegendDot(color = motionColor, label = "动势")
                    if (report.valleys.isNotEmpty()) {
                        LegendDot(color = valleyColor, label = "波谷")
                    }
                }
                Text(
                    text = "节奏 ${report.rhythmScore}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (report.rhythmScore >= 72) Color(0xFF059669) else CueColors.AccentBlue
                )
            }

            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(88.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CueColors.SurfaceSubtle)
                    .padding(horizontal = 6.dp, vertical = 8.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                        .pointerInput(report) {
                            detectTapGestures { offset ->
                                val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                val tapMs = (ratio * report.totalDurationMs).toLong()
                                val hitValley = report.valleys.firstOrNull { tapMs in it.startMs..it.endMs }
                                    ?: report.valleys.minByOrNull { kotlin.math.abs((it.startMs + it.endMs) / 2 - tapMs) }
                                if (hitValley != null) {
                                    onJumpToClip(hitValley.clipId)
                                }
                            }
                        }
                ) {
                    val w = size.width
                    val h = size.height
                    val totalMs = report.totalDurationMs.coerceAtLeast(1L).toFloat()

                    // 背景水平参考线
                    listOf(0.25f, 0.5f, 0.75f).forEach { level ->
                        val y = h * (1f - level)
                        drawLine(
                            color = Color(0x1864748B),
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1f
                        )
                    }

                    // 拖沓低谷半透明带
                    report.valleys.forEach { v ->
                        val x1 = (v.startMs / totalMs) * w
                        val x2 = (v.endMs / totalMs) * w
                        drawRect(
                            color = valleyColor.copy(alpha = 0.16f),
                            topLeft = Offset(x1, 0f),
                            size = Size((x2 - x1).coerceAtLeast(6f), h)
                        )
                    }

                    // 三条曲线
                    fun drawCurve(selector: (Int) -> Float, color: Color, widthPx: Float) {
                        val path = Path()
                        val lastIdx = (report.points.size - 1).coerceAtLeast(1)
                        report.points.indices.forEach { i ->
                            val x = (i.toFloat() / lastIdx) * w
                            val y = h * (1f - selector(i).coerceIn(0f, 1f))
                            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        drawPath(
                            path = path,
                            color = color,
                            style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }

                    drawCurve({ report.points[it].cutRateNorm }, cutColor, 2.2f)
                    drawCurve({ report.points[it].audioEnergyNorm }, audioColor, 2.4f)
                    drawCurve({ report.points[it].visualMotionNorm }, motionColor, 2.0f)

                    // 高潮点圆标
                    report.peaks.forEach { peak ->
                        val x = (peak.atMs / totalMs) * w
                        val y = h * (1f - peak.peakScore.coerceIn(0f, 1f))
                        drawCircle(color = Color.White, radius = 5.5f, center = Offset(x, y))
                        drawCircle(color = cutColor, radius = 3.5f, center = Offset(x, y))
                    }
                }
            }
        }

        if (report.valleys.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                report.valleys.forEach { valley ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(CueColors.SurfaceSubtle)
                            .clickable { onJumpToClip(valley.clipId) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${valley.clipTitle}（${"%.1f".format(valley.startMs / 1000.0)}s–${"%.1f".format(valley.endMs / 1000.0)}s）",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = valley.reason,
                                fontSize = 10.sp,
                                color = CueColors.InkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (valley.suggestedAction == PacingFixAction.JUMP_TO_CLIP) CueColors.SurfaceMuted else CueColors.AccentBlue
                                )
                                .clickable { onApplyFix(valley) }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = valley.suggestedAction.label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (valley.suggestedAction == PacingFixAction.JUMP_TO_CLIP) CueColors.InkPrimary else Color.White,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(text = label, fontSize = 9.sp, color = CueColors.InkSecondary, maxLines = 1, softWrap = false)
    }
}
