package com.cuelens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.model.CoachAction
import com.cuelens.app.model.CoachHintKind
import com.cuelens.app.model.CoachTone
import com.cuelens.app.model.FrameEdge
import com.cuelens.app.model.FramingCoachState
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueTypography
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * 「AI 取景教练 2.0」取景器叠加层与底部引导条。
 *
 * 视觉沿用 CueDesign：字号 / 间距 / 圆角取 [CueTypography] 与 [CueDimens]，卡片与关闭胶囊复用
 * [StudioCard] / [StudioPill]；取景器叠加在相机画面上，因此沿用相机 HUD 的深色底 + 高对比状态色
 * （绿 = 状态良好，蓝 = 友好建议，琥珀 = 需要留意），并明确标注「端侧启发式 · 不联网」。
 */
object FramingCoachPalette {
    val Good = Color(0xFF34D399)
    val Tip = Color(0xFF93C5FD)
    val Warn = Color(0xFFFBBF24)
    val HudCard = Color(0xE6111318)

    fun forTone(tone: CoachTone): Color = when (tone) {
        CoachTone.GOOD -> Good
        CoachTone.TIP -> Tip
        CoachTone.WARN -> Warn
    }
}

/**
 * 取景教练引导条（锚定在取景框底部控制台上方，不遮挡顶部 HUD 与底部参数台）。
 *
 * 展示：状态色图标 + 「AI 取景教练 · 端侧启发式 · 不联网」+ 主提示短文案（最多 2 行）+ 最多 2 条次级提示；
 * 右侧「关闭」入口（≥48dp 触控）与顶部工具栏的取景教练开关保持同步。
 */
@Composable
fun FramingCoachBar(
    state: FramingCoachState,
    onDisable: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = state.primary ?: return
    val primaryColor = FramingCoachPalette.forTone(primary.tone)
    val secondary = state.hints.drop(1)
    StudioCard(
        modifier = modifier.widthIn(max = 460.dp).fillMaxWidth(),
        cornerRadius = CueDimens.radiusLg,
        containerColor = FramingCoachPalette.HudCard,
        borderColor = primaryColor.copy(alpha = 0.55f),
        contentPadding = 10.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(primaryColor.copy(alpha = 0.16f))
                    .border(1.dp, primaryColor.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.CenterFocusStrong,
                    contentDescription = null,
                    tint = primaryColor,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "AI 取景教练",
                        fontSize = CueTypography.tagSize,
                        lineHeight = CueTypography.tagLine,
                        fontWeight = FontWeight.Bold,
                        color = primaryColor,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "端侧启发式 · 不联网",
                        fontSize = CueTypography.tagSize,
                        lineHeight = CueTypography.tagLine,
                        color = Color.White.copy(alpha = 0.62f),
                        maxLines = 1
                    )
                }
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = primary.headline,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            StudioPill(
                onClick = onDisable,
                containerColor = Color.White.copy(alpha = 0.10f),
                borderColor = Color.White.copy(alpha = 0.22f),
                horizontalPadding = 8.dp,
                verticalPadding = 3.dp,
                cornerRadius = CueDimens.radiusSm,
                minTouchTarget = true
            ) {
                Text(
                    text = "关闭",
                    fontSize = CueTypography.tagSize,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.85f),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        if (secondary.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color.White.copy(alpha = 0.10f))
            )
            Spacer(modifier = Modifier.height(5.dp))
            secondary.forEach { hint ->
                val tone = FramingCoachPalette.forTone(hint.tone)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(tone)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "${hint.kind.label} · ${hint.headline}",
                        fontSize = CueTypography.noteSize,
                        lineHeight = 15.sp,
                        color = Color.White.copy(alpha = 0.86f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

/**
 * 在取景器 Canvas 上绘制轻量可视化引导（只画细线 / 角框 / 箭头，不拦截触摸、不遮挡 HUD 控件）：
 * - 主体角框 + 重心圆点（颜色随提示状态：绿 = 构图良好，琥珀 = 贴边 / 顶部过紧，白 = 其他）；
 * - 三分线目标圈 + 十字 + 从重心指向目标交点的细箭头（主体需移动时）；
 * - 贴边 / 头脚空间括角（按提示所在画面边缘）；
 * - 水平倾斜时在水平仪上方画逆时针 / 顺时针旋转弧形箭头。
 *
 * [FramingCoachState.observation] 已由引擎换算到取景视图可见区域，坐标 0..1 直接对应 Canvas 尺寸。
 */
fun DrawScope.drawFramingCoachGuides(state: FramingCoachState) {
    val obs = state.observation
    val warnGeometry = state.hints.any {
        it.tone == CoachTone.WARN && (it.kind == CoachHintKind.EDGE_TRUNCATION || it.kind == CoachHintKind.HEADROOM)
    }
    val goodComposition = state.hints.any { it.kind == CoachHintKind.COMPOSITION && it.tone == CoachTone.GOOD }
    val boxColor = when {
        warnGeometry -> FramingCoachPalette.Warn
        goodComposition -> FramingCoachPalette.Good
        else -> Color.White.copy(alpha = 0.80f)
    }
    val stroke = 2.2.dp.toPx()

    // 1. 主体角框 + 重心圆环
    if (state.subjectBoxVisible && obs != null) {
        val l = obs.subjectLeft * size.width
        val t = obs.subjectTop * size.height
        val r = obs.subjectRight * size.width
        val b = obs.subjectBottom * size.height
        val corner = 18.dp.toPx().coerceAtMost(min(r - l, b - t) * 0.38f).coerceAtLeast(6.dp.toPx())
        drawCornerBrackets(l, t, r, b, corner, boxColor, stroke)
        val center = Offset(obs.subjectCenterX * size.width, obs.subjectCenterY * size.height)
        drawCircle(boxColor, 6.dp.toPx(), center, style = Stroke(1.6.dp.toPx()))
        drawCircle(boxColor, 1.8.dp.toPx(), center)
    }

    // 2. 三分线目标圈 + 移动箭头
    val compositionHint = state.hints.firstOrNull { it.ruleOfThirds != null }
    if (compositionHint != null) {
        val thirds = compositionHint.ruleOfThirds ?: null
        if (thirds != null) {
            val target = Offset(thirds.xNorm * size.width, thirds.yNorm * size.height)
            val toneColor = FramingCoachPalette.forTone(compositionHint.tone)
            val ringRadius = 12.dp.toPx()
            drawCircle(toneColor, ringRadius, target, style = Stroke(2.dp.toPx()))
            val cross = 4.dp.toPx()
            drawLine(
                color = toneColor,
                start = Offset(target.x - cross, target.y),
                end = Offset(target.x + cross, target.y),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = toneColor,
                start = Offset(target.x, target.y - cross),
                end = Offset(target.x, target.y + cross),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            if (compositionHint.action == CoachAction.MOVE_TO_THIRDS && obs != null && state.subjectBoxVisible) {
                val from = Offset(obs.subjectCenterX * size.width, obs.subjectCenterY * size.height)
                drawGuideArrow(from, target, ringRadius + 4.dp.toPx(), toneColor)
            }
        }
    }

    // 3. 贴边 / 头脚空间括角
    val focus = obs?.let { Offset(it.subjectCenterX * size.width, it.subjectCenterY * size.height) }
        ?: Offset(size.width / 2f, size.height / 2f)
    state.hints
        .filter {
            it.edges.isNotEmpty() &&
                (it.kind == CoachHintKind.EDGE_TRUNCATION || it.kind == CoachHintKind.HEADROOM)
        }
        .forEach { hint ->
            val color = FramingCoachPalette.forTone(hint.tone)
            hint.edges.forEach { edge -> drawEdgeBracket(edge, color, focus) }
        }

    // 4. 水平倾斜：旋转方向弧形箭头
    state.hints.firstOrNull { it.kind == CoachHintKind.HORIZON && it.tone == CoachTone.WARN }?.let { hint ->
        drawTiltRotationArrow(hint.action, Offset(size.width / 2f, size.height / 2f), FramingCoachPalette.Warn)
    }
}

private fun DrawScope.drawCornerBrackets(
    l: Float,
    t: Float,
    r: Float,
    b: Float,
    corner: Float,
    color: Color,
    stroke: Float
) {
    if (r - l < 4f || b - t < 4f) return
    val cap = StrokeCap.Round
    // 左上
    drawLine(color, Offset(l, t), Offset(l + corner, t), strokeWidth = stroke, cap = cap)
    drawLine(color, Offset(l, t), Offset(l, t + corner), strokeWidth = stroke, cap = cap)
    // 右上
    drawLine(color, Offset(r, t), Offset(r - corner, t), strokeWidth = stroke, cap = cap)
    drawLine(color, Offset(r, t), Offset(r, t + corner), strokeWidth = stroke, cap = cap)
    // 左下
    drawLine(color, Offset(l, b), Offset(l + corner, b), strokeWidth = stroke, cap = cap)
    drawLine(color, Offset(l, b), Offset(l, b - corner), strokeWidth = stroke, cap = cap)
    // 右下
    drawLine(color, Offset(r, b), Offset(r - corner, b), strokeWidth = stroke, cap = cap)
    drawLine(color, Offset(r, b), Offset(r, b - corner), strokeWidth = stroke, cap = cap)
}

private fun DrawScope.drawGuideArrow(from: Offset, to: Offset, endInset: Float, color: Color) {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val dist = hypot(dx, dy)
    val stroke = 2.dp.toPx()
    val head = 8.dp.toPx()
    if (dist < endInset + head + 8.dp.toPx()) return
    val ux = dx / dist
    val uy = dy / dist
    val end = Offset(to.x - ux * endInset, to.y - uy * endInset)
    drawLine(color, from, end, strokeWidth = stroke, cap = StrokeCap.Round)
    val px = -uy
    val py = ux
    val wing = head * 0.55f
    drawLine(
        color,
        end,
        Offset(end.x - ux * head + px * wing, end.y - uy * head + py * wing),
        strokeWidth = stroke,
        cap = StrokeCap.Round
    )
    drawLine(
        color,
        end,
        Offset(end.x - ux * head - px * wing, end.y - uy * head - py * wing),
        strokeWidth = stroke,
        cap = StrokeCap.Round
    )
}

private fun DrawScope.drawEdgeBracket(edge: FrameEdge, color: Color, focus: Offset) {
    val inset = 12.dp.toPx()
    val stroke = 3.dp.toPx()
    val tick = 10.dp.toPx()
    val cap = StrokeCap.Round
    when (edge) {
        FrameEdge.LEFT, FrameEdge.RIGHT -> {
            val length = (size.height * 0.16f).coerceIn(44.dp.toPx(), 96.dp.toPx())
            val maxCenter = (size.height - length / 2f - inset).coerceAtLeast(length / 2f + inset)
            val cy = focus.y.coerceIn(length / 2f + inset, maxCenter)
            val top = cy - length / 2f
            val bottom = cy + length / 2f
            val x = if (edge == FrameEdge.LEFT) inset else size.width - inset
            val dir = if (edge == FrameEdge.LEFT) 1f else -1f
            drawLine(color, Offset(x, top), Offset(x, bottom), strokeWidth = stroke, cap = cap)
            drawLine(color, Offset(x, top), Offset(x + dir * tick, top), strokeWidth = stroke, cap = cap)
            drawLine(color, Offset(x, bottom), Offset(x + dir * tick, bottom), strokeWidth = stroke, cap = cap)
        }
        FrameEdge.TOP, FrameEdge.BOTTOM -> {
            val length = (size.width * 0.22f).coerceIn(48.dp.toPx(), 112.dp.toPx())
            val maxCenter = (size.width - length / 2f - inset).coerceAtLeast(length / 2f + inset)
            val cx = focus.x.coerceIn(length / 2f + inset, maxCenter)
            val left = cx - length / 2f
            val right = cx + length / 2f
            val y = if (edge == FrameEdge.TOP) inset else size.height - inset
            val dir = if (edge == FrameEdge.TOP) 1f else -1f
            drawLine(color, Offset(left, y), Offset(right, y), strokeWidth = stroke, cap = cap)
            drawLine(color, Offset(left, y), Offset(left, y + dir * tick), strokeWidth = stroke, cap = cap)
            drawLine(color, Offset(right, y), Offset(right, y + dir * tick), strokeWidth = stroke, cap = cap)
        }
    }
}

private fun DrawScope.drawTiltRotationArrow(action: CoachAction, center: Offset, color: Color) {
    val ccw = action == CoachAction.ROTATE_CCW
    val radius = 46.dp.toPx()
    val stroke = 3.dp.toPx()
    val startAngle = if (ccw) 292f else 248f
    val sweep = if (ccw) -44f else 44f
    drawArc(
        color = color,
        startAngle = startAngle,
        sweepAngle = sweep,
        useCenter = false,
        topLeft = Offset(center.x - radius, center.y - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width = stroke, cap = StrokeCap.Round)
    )
    val endRad = Math.toRadians((startAngle + sweep).toDouble())
    val end = Offset(
        center.x + radius * cos(endRad).toFloat(),
        center.y + radius * sin(endRad).toFloat()
    )
    // 逆时针运动在 θ 处切向 = (sinθ, -cosθ)；顺时针 = (-sinθ, cosθ)
    val tx = if (ccw) sin(endRad).toFloat() else -sin(endRad).toFloat()
    val ty = if (ccw) -cos(endRad).toFloat() else cos(endRad).toFloat()
    val head = 9.dp.toPx()
    val wing = head * 0.6f
    val px = -ty
    val py = tx
    drawLine(
        color,
        end,
        Offset(end.x - tx * head + px * wing, end.y - ty * head + py * wing),
        strokeWidth = stroke,
        cap = StrokeCap.Round
    )
    drawLine(
        color,
        end,
        Offset(end.x - tx * head - px * wing, end.y - ty * head - py * wing),
        strokeWidth = stroke,
        cap = StrokeCap.Round
    )
}
