package com.cuelens.app.ui.theme

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * CueLens 统一视觉规范（基于 [CuePalette] 的 Light / Dark 调色板落地）。
 *
 * 字号层级（正文 ≥ 12sp，说明文字 ≥ 11sp，10sp 仅用于标签 / HUD 角标）：
 * - displayTitle 26sp：品牌/首页大标题
 * - pageTitle    22sp：页面标题（相册等）
 * - dialogTitle  17sp：弹窗标题
 * - sectionTitle 15sp：分组标题 / 卡片主标题（强调）
 * - cardTitle    14sp：卡片标题
 * - body         13sp：正文、按钮文字
 * - caption      12sp：说明、次级信息、标签按钮
 * - note         11sp：辅助说明（最小可读字号）
 * - tag          10sp：状态标签、HUD 角标（非正文）
 */
object CueTypography {
    val displayTitleSize = 26.sp
    val displayTitleLine = 32.sp
    val pageTitleSize = 22.sp
    val pageTitleLine = 28.sp
    val dialogTitleSize = 17.sp
    val dialogTitleLine = 22.sp
    val heroTitleSize = 18.sp
    val heroTitleLine = 24.sp
    val sectionTitleSize = 15.sp
    val sectionTitleLine = 20.sp
    val cardTitleSize = 14.sp
    val cardTitleLine = 20.sp
    val bodySize = 13.sp
    val bodyLine = 18.sp
    val captionSize = 12.sp
    val captionLine = 16.sp
    val noteSize = 11.sp
    val noteLine = 15.sp
    val tagSize = 10.sp
    val tagLine = 12.sp

    /** 标题统一字重 */
    val titleWeight = FontWeight.Bold
    val emphasisWeight = FontWeight.SemiBold
}

/** 间距 / 圆角 / 描边 / 触控尺寸。 */
object CueDimens {
    // 间距：4 的倍数
    val spaceXs: Dp = 4.dp
    val spaceSm: Dp = 8.dp
    val spaceMd: Dp = 12.dp
    val spaceLg: Dp = 16.dp
    val spaceXl: Dp = 20.dp
    val spaceXxl: Dp = 24.dp

    // 圆角：小=标签/输入内容，中=按钮/缩略图，大=内嵌卡片，特大=页面卡片，超大=Hero/弹窗
    val radiusSm: Dp = 8.dp
    val radiusMd: Dp = 12.dp
    val radiusLg: Dp = 16.dp
    val radiusXl: Dp = 20.dp
    val radiusXxl: Dp = 24.dp

    // 描边
    val strokeHairline: Dp = 1.dp
    val strokeEmphasis: Dp = 1.5.dp
    val strokeSelection: Dp = 2.dp

    // 触控：所有可点击元素热区 ≥ 48dp
    val touchTarget: Dp = 48.dp
    val buttonHeight: Dp = 48.dp          // 页面级主/次按钮视觉高度
    val buttonHeightCompact: Dp = 40.dp   // 卡片内紧凑按钮视觉高度（触控仍 ≥ 48dp）
    val pillHeight: Dp = 36.dp            // 顶栏 / 筛选胶囊视觉高度（触控仍 ≥ 48dp）
    val iconSizeSm: Dp = 16.dp
    val iconSizeMd: Dp = 20.dp
    val iconSizeLg: Dp = 28.dp

    val pagePaddingPhone: Dp = 18.dp
    val pagePaddingTablet: Dp = 24.dp

    val buttonContentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
}

/**
 * 语义状态色：所有反馈条、标签、提示卡统一使用这 6 种状态，保证深浅色一致。
 *
 * 对比度（WCAG，按 [CuePalette] 实测估算）：
 * - InkPrimary / CardSurface：浅色 16.8:1，深色 15.6:1（正文）
 * - InkSecondary / CardSurface：浅色 4.8:1，深色 6.1:1（说明文字）
 * - InkMuted / CardSurface：浅色 2.5:1，深色 3.6:1 —— 仅用于图标、禁用态与装饰，不用于正文
 * - AccentBlue / AccentBlueSoft：浅色 4.9:1，深色 6.5:1
 * - AccentEmerald / TintMintSoft：浅色仅 2.5:1（只能用于图标/圆点），文字改用 AccentEmeraldInk（≈5.5:1）；
 *   深色 8.3:1，Ink 变体与强调色相同
 * - AccentCoral / AccentCoralSoft：浅色 3.6:1，文字改用 AccentCoralInk（≈6:1）；深色 5.6:1
 * - AccentAmber / AccentAmberSoft：浅色 3.7:1，文字改用 AccentAmberInk（≈5:1）；深色 9.5:1
 * - 强调色实心填充（AccentBlue 等）上的文字统一使用 OnInkPrimary（浅色=白 5.2:1，深色=墨黑 ≈7:1）
 */
enum class CueStatus {
    NEUTRAL, INFO, SUCCESS, WARNING, ERROR, DEMO;

    val container: Color @Composable @ReadOnlyComposable
        get() = when (this) {
            NEUTRAL -> CueColors.SurfaceMuted
            INFO -> CueColors.AccentBlueSoft
            SUCCESS -> CueColors.TintMintSoft
            WARNING -> CueColors.AccentAmberSoft
            ERROR -> CueColors.AccentCoralSoft
            DEMO -> CueColors.TintPeachSoft
        }

    val border: Color @Composable @ReadOnlyComposable
        get() = when (this) {
            NEUTRAL -> CueColors.BorderHairline
            INFO -> CueColors.AccentBlue.copy(alpha = 0.32f)
            SUCCESS -> CueColors.AccentEmerald.copy(alpha = 0.35f)
            WARNING -> CueColors.AccentAmber.copy(alpha = 0.35f)
            ERROR -> CueColors.AccentCoralBorder
            DEMO -> CueColors.AccentCoralBorder
        }

    /** 图标 / 圆点 / 进度条等非正文前景色。 */
    val accent: Color @Composable @ReadOnlyComposable
        get() = when (this) {
            NEUTRAL -> CueColors.InkPrimary
            INFO -> CueColors.AccentBlue
            SUCCESS -> CueColors.AccentEmerald
            WARNING -> CueColors.AccentAmber
            ERROR -> CueColors.AccentCoral
            DEMO -> CueColors.AccentCoral
        }

    /**
     * 可读文字颜色：蓝/紫在浅色软底上对比度足够，直接使用；
     * 绿 / 珊瑚 / 琥珀在浅色模式下改用同色系加深变体（≥4.5:1），深色模式与强调色相同。
     */
    val content: Color @Composable @ReadOnlyComposable
        get() = when (this) {
            NEUTRAL -> CueColors.InkPrimary
            INFO -> CueColors.AccentBlue
            SUCCESS -> CueColors.AccentEmeraldInk
            WARNING -> CueColors.AccentAmberInk
            ERROR, DEMO -> CueColors.AccentCoralInk
        }

    val shape = RoundedCornerShape(CueDimens.radiusMd)
}
