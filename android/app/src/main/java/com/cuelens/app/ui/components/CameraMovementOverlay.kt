package com.cuelens.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.movement.CameraMovementEngine
import com.cuelens.app.movement.CorridorStatus
import com.cuelens.app.movement.MovementCoachState

/**
 * 运镜手感教练 & 恒速走廊 HUD：
 * 极简速度曲线 + 绿色恒速走廊带 + 当前运镜类型与丝滑分（纯传感器信号处理，非 AI 模型）。
 */
@Composable
fun CameraMovementCoachHud(
    state: MovementCoachState,
    modifier: Modifier = Modifier
) {
    val statusColor = when (state.status) {
        CorridorStatus.SMOOTH_IN_CORRIDOR -> Color(0xFF34D399)
        CorridorStatus.TOO_SLOW -> Color(0xFF60A5FA)
        CorridorStatus.TOO_FAST -> Color(0xFFFBBF24)
        CorridorStatus.JERKY -> Color(0xFFFB7185)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xC80F172A))
            .border(0.8.dp, statusColor.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = CueLineIcons.MovementCoach,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "运镜教练 · ${state.detectedType.label}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(statusColor.copy(alpha = 0.22f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = state.status.label,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            Text(
                text = "丝滑 ${state.smoothnessScore}",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = if (state.smoothnessScore >= 75) Color(0xFF34D399) else Color(0xFFFBBF24),
                maxLines = 1,
                softWrap = false
            )
        }

        // 恒速走廊 + 实时速度曲线
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
        ) {
            val w = size.width
            val h = size.height
            val cMinNorm = CameraMovementEngine.normalizeForChart(state.corridorMin)
            val cMaxNorm = CameraMovementEngine.normalizeForChart(state.corridorMax).coerceAtLeast(cMinNorm + 0.12f)
            val bandTop = h * (1f - cMaxNorm)
            val bandBottom = h * (1f - cMinNorm)

            // 绿色恒速走廊带
            drawRect(
                color = Color(0xFF10B981).copy(alpha = 0.20f),
                topLeft = Offset(0f, bandTop),
                size = Size(w, (bandBottom - bandTop).coerceAtLeast(4f))
            )
            // 走廊上下边界细线
            drawLine(
                color = Color(0xFF34D399).copy(alpha = 0.55f),
                start = Offset(0f, bandTop),
                end = Offset(w, bandTop),
                strokeWidth = 1f
            )
            drawLine(
                color = Color(0xFF34D399).copy(alpha = 0.55f),
                start = Offset(0f, bandBottom),
                end = Offset(w, bandBottom),
                strokeWidth = 1f
            )

            // 速度曲线
            val pts = state.speedCurve
            if (pts.size >= 2) {
                val path = Path()
                val stepX = w / (CameraMovementEngine.MAX_CURVE_SAMPLES - 1).coerceAtLeast(1)
                val offsetX = w - (pts.size - 1) * stepX
                pts.forEachIndexed { idx, value ->
                    val x = offsetX + idx * stepX
                    val y = h * (1f - CameraMovementEngine.normalizeForChart(value))
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = statusColor,
                    style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                val lastY = h * (1f - CameraMovementEngine.normalizeForChart(pts.last()))
                drawCircle(color = statusColor, radius = 4f, center = Offset(w, lastY))
            }
        }

        Text(
            text = state.hintText,
            fontSize = 9.sp,
            color = Color(0xFFE2E8F0),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
