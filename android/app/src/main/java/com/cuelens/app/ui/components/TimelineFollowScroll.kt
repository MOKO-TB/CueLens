package com.cuelens.app.ui.components

import kotlin.math.roundToInt

/**
 * 时间线「播放头跟随滚动」纯逻辑（无 Android / Compose 依赖，可 JVM 单测）。
 *
 * 坐标约定：[scrollX] 为当前横向滚动偏移，可视区为 `[scrollX, scrollX + viewportWidth)`，
 * 内容总宽 [contentWidth]，播放头在内容坐标系中的横向位置为 [playheadX]。
 */
object TimelineFollowLogic {

    /** 跟随窗口：播放头允许在可视区的 [leftFraction, rightFraction] 范围内移动，越界后回到 anchorFraction 处。 */
    data class FollowWindow(
        val leftFraction: Float = 0.22f,
        val rightFraction: Float = 0.80f,
        val anchorFraction: Float = 0.25f
    ) {
        init {
            require(leftFraction in 0f..1f && rightFraction in 0f..1f && anchorFraction in 0f..1f)
        }
    }

    enum class Mode {
        /** 仅当播放头完全跑出可视区时才滚动（暂停 / 拖动标尺跳转时使用，避免打扰用户浏览）。 */
        KEEP_VISIBLE,

        /** 播放中：播放头越出跟随窗口即滚动到锚点，使其始终有向前运行的余地。 */
        KEEP_IN_WINDOW
    }

    fun modeFor(isPlaying: Boolean): Mode = if (isPlaying) Mode.KEEP_IN_WINDOW else Mode.KEEP_VISIBLE

    /**
     * 是否允许执行跟随：用户正在拖动时间线 / 拖动标尺 / 单指按住或双指缩放时间线，或惯性滑动（fling）
     * 尚未结束时暂停跟随；松手（且惯性结束）或再次播放后自动恢复。
     * [isScrollInProgress] 为滚动状态；[isProgrammaticScroll] 用于区分跟随动画自身触发的滚动；
     * [userPointerActive] 为单指按住 / 拖动时间线（含惯性前）；[isPinching] 为双指缩放中。
     */
    fun shouldApplyFollow(
        isUserDragging: Boolean,
        isRulerDragging: Boolean,
        isScrollInProgress: Boolean,
        isProgrammaticScroll: Boolean,
        isPinching: Boolean = false,
        userPointerActive: Boolean = false
    ): Boolean = !isUserDragging && !isRulerDragging && !isPinching && !userPointerActive &&
        (!isScrollInProgress || isProgrammaticScroll)

    /** 播放位置 → 内容坐标系横向像素。 */
    fun playheadX(positionMs: Long, totalDurationMs: Long, contentWidthPx: Float): Float {
        if (totalDurationMs <= 0L || contentWidthPx <= 0f) return 0f
        val fraction = (positionMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
        return fraction * contentWidthPx
    }

    /**
     * 计算让播放头回到可视区（或跟随窗口）所需的滚动目标；无需滚动时返回 null。
     * 返回值已夹在 `[0, contentWidth - viewportWidth]` 内，且保证与当前 [scrollX] 不同。
     */
    fun computeFollowScrollTarget(
        playheadX: Float,
        scrollX: Int,
        viewportWidth: Int,
        contentWidth: Int,
        mode: Mode,
        window: FollowWindow = FollowWindow(),
        edgeMarginPx: Int = 0
    ): Int? {
        if (viewportWidth <= 0 || contentWidth <= viewportWidth) return null
        val maxScroll = contentWidth - viewportWidth
        val lower: Float
        val upper: Float
        when (mode) {
            Mode.KEEP_VISIBLE -> {
                val margin = edgeMarginPx.coerceIn(0, viewportWidth / 2)
                lower = (scrollX + margin).toFloat()
                upper = (scrollX + viewportWidth - margin).toFloat()
            }
            Mode.KEEP_IN_WINDOW -> {
                lower = scrollX + viewportWidth * window.leftFraction
                upper = scrollX + viewportWidth * window.rightFraction
            }
        }
        if (playheadX in lower..upper) return null
        val target = (playheadX - viewportWidth * window.anchorFraction).roundToInt().coerceIn(0, maxScroll)
        return if (target == scrollX) null else target
    }
}
