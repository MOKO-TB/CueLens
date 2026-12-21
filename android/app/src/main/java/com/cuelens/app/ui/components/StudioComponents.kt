package com.cuelens.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens

/**
 * Pure Studio Light 极简纯白卡片：纯白底色 + 1dp 极细描边 + 微弹簧按压反馈。
 */
@Composable
fun StudioCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    containerColor: Color = CueColors.CardSurface,
    borderColor: Color = CueColors.BorderHairline,
    borderWidth: Dp = 1.dp,
    contentPadding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 450f),
        label = "studioCardScale"
    )

    val clickMod = if (onClick != null) {
        Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick)
    } else {
        Modifier
    }

    Surface(
        modifier = modifier
            .scale(scale)
            .clip(RoundedCornerShape(cornerRadius))
            .then(clickMod),
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = BorderStroke(borderWidth, borderColor),
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

/**
 * Pure Studio Light 极简胶囊按钮/筛选标签。
 *
 * @param minHeight 胶囊视觉最小高度（0 表示随内容）
 * @param minTouchTarget 为 true 时在视觉尺寸之外保留 ≥48dp 的触控热区（Material 3 推荐做法：
 *            布局占位扩大到 48dp，胶囊本身仍按视觉尺寸居中绘制）。页面级按钮、顶栏入口、
 *            卡片内紧凑按钮应开启；NLE 时间轴等高密度工具条可按需关闭。
 */
@Composable
fun StudioPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = CueColors.SurfaceMuted,
    borderColor: Color? = null,
    horizontalPadding: Dp = 14.dp,
    verticalPadding: Dp = 8.dp,
    cornerRadius: Dp? = null,
    minHeight: Dp = 0.dp,
    minTouchTarget: Boolean = false,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 450f),
        label = "studioPillScale"
    )
    val pillShape = cornerRadius?.let { RoundedCornerShape(it) } ?: RoundedCornerShape(50)

    val visual: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .scale(scale)
                .alpha(if (enabled) 1f else 0.45f)
                .heightIn(min = minHeight)
                .clip(pillShape)
                .background(containerColor)
                .let { mod ->
                    if (borderColor != null) {
                        mod.border(1.dp, borderColor, pillShape)
                    } else mod
                }
                .padding(horizontal = horizontalPadding, vertical = verticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            content()
        }
    }

    val touchModifier = if (minTouchTarget) {
        Modifier.sizeIn(minWidth = CueDimens.touchTarget, minHeight = CueDimens.touchTarget)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(touchModifier)
            .clip(pillShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        visual()
    }
}

data class StudioNavItem<T>(
    val key: T,
    val label: String,
    val icon: ImageVector
)

/**
 * Pure Studio Light 纯白底栏：顶部 1dp 极细分割线 + 墨黑选中态小圆点。
 */
@Composable
fun <T> StudioBottomBar(
    items: List<StudioNavItem<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(CueColors.CardSurface)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(thickness = 1.dp, color = CueColors.BorderHairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val active = item.key == selected
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelect(item.key) }
                        .heightIn(min = 56.dp)
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = item.label,
                        modifier = Modifier.size(22.dp),
                        tint = if (active) CueColors.InkPrimary else CueColors.InkSecondary
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = item.label,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) CueColors.InkPrimary else CueColors.InkSecondary,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(if (active) CueColors.InkPrimary else Color.Transparent)
                    )
                }
            }
        }
    }
}

/**
 * Pure Studio Light 平板端左侧导航栏：84dp 纯白侧栏 + 极简取景框标识 + 1dp 右侧分割线。
 */
@Composable
fun <T> StudioNavigationRail(
    items: List<StudioNavItem<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxHeight()
            .background(CueColors.CardSurface)
    ) {
        Column(
            modifier = Modifier
                .width(84.dp)
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 顶部极简取景框品牌标
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(CueColors.SurfaceMuted)
                    .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .border(1.6.dp, CueColors.InkPrimary, RoundedCornerShape(6.dp))
                )
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(CueColors.AccentCoral)
                )
            }
            Text(
                text = "CUE",
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.4.sp,
                color = CueColors.InkMuted
            )
            Spacer(modifier = Modifier.height(6.dp))

            items.forEach { item ->
                val active = item.key == selected
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (active) CueColors.SurfaceMuted else Color.Transparent)
                        .clickable { onSelect(item.key) }
                        .padding(vertical = 11.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = item.label,
                        modifier = Modifier.size(22.dp),
                        tint = if (active) CueColors.InkPrimary else CueColors.InkSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = item.label,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) CueColors.InkPrimary else CueColors.InkSecondary,
                        maxLines = 1
                    )
                }
            }
        }
        VerticalDivider(thickness = 1.dp, color = CueColors.BorderHairline)
    }
}
