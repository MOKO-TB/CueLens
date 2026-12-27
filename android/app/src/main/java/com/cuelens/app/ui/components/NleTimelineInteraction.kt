package com.cuelens.app.ui.components

import kotlin.math.roundToInt

/**
 * 时间线手势与轨道呈现纯逻辑（任务卡 03，纯 Kotlin，可 JVM 单测）。
 * 坐标约定：内容坐标系 = 滚动偏移 + 可视区坐标；播放头 / 缩放锚点都以「时间(ms)」为唯一真值。
 */
object NleZoomMath {

    const val MIN_SCALE: Float = 0.6f
    const val MAX_SCALE: Float = 2.4f
    const val STEP: Float = 0.25f
    const val BASE_DP_PER_SECOND: Float = 52f

    fun clampScale(scale: Float): Float {
        if (!scale.isFinite()) return MIN_SCALE
        return scale.coerceIn(MIN_SCALE, MAX_SCALE)
    }

    /** 加减按钮：每次 ±[STEP] 并夹在 [MIN_SCALE, MAX_SCALE]。 */
    fun stepScale(current: Float, delta: Float): Float {
        if (!current.isFinite()) return MIN_SCALE
        return clampScale(current + delta)
    }

    /** 双指缩放：在当前倍率上乘以手势缩放因子。 */
    fun pinchScale(current: Float, zoomChange: Float): Float {
        if (!zoomChange.isFinite() || zoomChange <= 0f) return clampScale(current)
        val base = if (current.isFinite()) current else MIN_SCALE
        return clampScale(base * zoomChange)
    }

    /** 内容总宽（dp）= max(可视最小宽度, 每秒基准 dp × 倍率 × 秒数)；空工程退回最小宽度。 */
    fun contentWidthDp(minWidthDp: Float, scale: Float, totalDurationMs: Long): Float {
        if (totalDurationMs <= 0L) return minWidthDp
        val perSec = BASE_DP_PER_SECOND * clampScale(scale)
        return maxOf(minWidthDp, perSec * (totalDurationMs / 1000f))
    }

    fun contentWidthPx(minWidthPx: Float, density: Float, scale: Float, totalDurationMs: Long): Float =
        contentWidthDp(minWidthPx / density.coerceAtLeast(0.01f), scale, totalDurationMs) * density

    /** 可视区横坐标 → 对应时间(ms)。 */
    fun timeAtViewportX(viewportX: Float, scrollX: Int, contentWidthPx: Float, totalDurationMs: Long): Long {
        if (totalDurationMs <= 0L || contentWidthPx <= 0f) return 0L
        val contentX = (scrollX + viewportX).coerceIn(0f, contentWidthPx)
        return ((contentX / contentWidthPx) * totalDurationMs).toLong().coerceIn(0L, totalDurationMs)
    }

    /**
     * 缩放后保持「锚点时间仍落在同一可视横坐标」所需的滚动偏移：
     * `scrollX = 锚点时间 / 总时长 × 新内容宽 - 锚点可视横坐标`，夹在 `[0, 新内容宽 - 视口宽]`。
     */
    fun anchoredScrollX(
        anchorTimeMs: Long,
        totalDurationMs: Long,
        newContentWidthPx: Float,
        anchorViewportX: Float,
        viewportWidthPx: Int
    ): Int {
        if (totalDurationMs <= 0L || newContentWidthPx <= 0f) return 0
        val maxScroll = (newContentWidthPx - viewportWidthPx).coerceAtLeast(0f)
        val anchorContentX = (anchorTimeMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f) * newContentWidthPx
        return (anchorContentX - anchorViewportX).roundToInt().coerceIn(0, maxScroll.roundToInt())
    }

    /** 缩放倍率文案（例如 125%）。 */
    fun zoomPercentLabel(scale: Float): String = "${(clampScale(scale) * 100f).roundToInt()}%"

    /** 缩放菜单项文案。 */
    fun zoomActionLabel(delta: Float): String = if (delta < 0f) "缩小时间线" else "放大时间线"
}

/** 轨道格强调级别：只有 [SELECTED] 才绘制醒目描边；播放中仅作轻量提示。 */
enum class NleTrackEmphasis { SELECTED, PLAYING, IDLE }

enum class NleLane { VIDEO, SUBTITLE, AUDIO, MOTION }

/**
 * 轨道呈现规则：
 * - 仅「选中片段」所在格突出描边（主视频轨 2dp 主题蓝；其余轨道用同色浅底，不描边）；
 * - 「正在播放」不再绘制珊瑚色描边，只在非选中格加轻量底色 / 底部游标，避免整屏红框；
 * - 音轨分两层：顶部标题条 + 下方波形区，两者垂直不重叠；
 * - 空字幕格显示「+ 字幕」入口，整条字幕轨为空时叠加「添加字幕」轻量入口提示。
 */
object NleTrackPresentation {

    fun emphasis(isSelected: Boolean, isActive: Boolean): NleTrackEmphasis = when {
        isSelected -> NleTrackEmphasis.SELECTED
        isActive -> NleTrackEmphasis.PLAYING
        else -> NleTrackEmphasis.IDLE
    }

    /** 是否绘制醒目描边：仅主视频轨的选中片段。 */
    fun usesProminentOutline(lane: NleLane, emphasis: NleTrackEmphasis): Boolean =
        lane == NleLane.VIDEO && emphasis == NleTrackEmphasis.SELECTED

    /** 描边宽度（dp）：选中的主视频轨 2dp，其余 1dp 细线（非强调）。 */
    fun outlineWidthDp(lane: NleLane, emphasis: NleTrackEmphasis): Float =
        if (usesProminentOutline(lane, emphasis)) 2f else 1f

    /** 非主轨格是否使用选中浅底（不描边）。 */
    fun usesSelectedTint(lane: NleLane, emphasis: NleTrackEmphasis): Boolean =
        lane != NleLane.VIDEO && emphasis == NleTrackEmphasis.SELECTED

    /** 非选中但正在播放的格是否使用轻量播放底色。 */
    fun usesPlayingTint(emphasis: NleTrackEmphasis): Boolean = emphasis == NleTrackEmphasis.PLAYING

    data class AudioLaneLayout(val titleTopDp: Float, val titleHeightDp: Float, val waveTopDp: Float, val waveHeightDp: Float)

    /** 音轨分层布局：标题条在最上方（14dp，保证 8sp 标题文字在 1.3 倍字体下不被裁切），波形区紧接其下。 */
    fun audioLaneLayout(trackHeightDp: Float, expanded: Boolean = false): AudioLaneLayout {
        val titleHeight = if (expanded) 15f else 14f
        // 波形区至少保留 8dp，标题条与波形区之间留 1dp 分隔
        val h = trackHeightDp.coerceAtLeast(titleHeight + 9f)
        return AudioLaneLayout(
            titleTopDp = 0f,
            titleHeightDp = titleHeight,
            waveTopDp = titleHeight + 1f,
            waveHeightDp = h - titleHeight - 1f
        )
    }

    const val EMPTY_SUBTITLE_LABEL = "+ 字幕"
    const val EMPTY_SUBTITLE_ENTRY_LABEL = "添加字幕"

    /**
     * 字幕格文案：有字幕内容时显示「N句 · 文本 / 文本」，为空时显示轻量添加入口；
     * 轨道首格为空时直接展示更醒目的「+ 添加字幕」入口（首屏可见、不需要横向滚动寻找）。
     */
    fun subtitleCellLabel(cueCount: Int, previewText: String, entryCell: Boolean = false): String {
        val text = previewText.trim()
        if (text.isEmpty()) return if (entryCell) "+ $EMPTY_SUBTITLE_ENTRY_LABEL" else EMPTY_SUBTITLE_LABEL
        return if (cueCount > 1) "${cueCount}句 · $text" else text
    }

    fun subtitleCellIsEmpty(previewText: String): Boolean = previewText.isBlank()

    /** 是否在空的字幕轨上叠加「添加字幕」轻量入口提示。 */
    fun showEmptySubtitleEntry(allCellsEmpty: Boolean): Boolean = allCellsEmpty
}

/** 手机剪辑台顶部主工具栏布局决策：短屏/窄屏只保留一行主操作，次要操作收进「更多」。 */
object NleToolbarLayout {
    /** [widthDp] 为时间线卡片内宽：320dp 手机约 264dp（紧凑），411dp 常规手机约 355dp（完整第二行）。 */
    fun compact(widthDp: Float, screenHeightDp: Float): Boolean = widthDp < 310f || screenHeightDp < 560f

    /** 时间码是否折成两行（当前 / 总时长），以便在 320dp 窄屏主操作一行排下。 */
    fun twoLineTimecode(contentWidthDp: Float): Boolean = contentWidthDp < 310f

    /** 次要操作（缩放加减、画幅、自动卡点）默认是否直接展示在第二行；短屏 / 窄屏收进「更多」菜单。 */
    fun showSecondaryRow(compact: Boolean): Boolean = !compact
}
