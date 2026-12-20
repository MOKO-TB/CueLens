package com.cuelens.app

import com.cuelens.app.ui.components.TimelineFollowLogic
import com.cuelens.app.ui.components.TimelineFollowLogic.FollowWindow
import com.cuelens.app.ui.components.TimelineFollowLogic.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class TimelineFollowLogicTest {

    private val viewport = 1000
    private val content = 4000
    private val window = FollowWindow()

    @Test
    fun playheadX_mapsPositionToContentPixelsAndClamps() {
        assertEquals(0f, TimelineFollowLogic.playheadX(0L, 10_000L, 2000f), 0.01f)
        assertEquals(1000f, TimelineFollowLogic.playheadX(5000L, 10_000L, 2000f), 0.01f)
        assertEquals(2000f, TimelineFollowLogic.playheadX(20_000L, 10_000L, 2000f), 0.01f)
        assertEquals(0f, TimelineFollowLogic.playheadX(5000L, 0L, 2000f), 0.01f)
        assertEquals(0f, TimelineFollowLogic.playheadX(-100L, 10_000L, 2000f), 0.01f)
    }

    @Test
    fun noScrollWhenContentFitsInsideViewport() {
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(1500f, 0, 1000, 1000, Mode.KEEP_IN_WINDOW))
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(1500f, 0, 1000, 500, Mode.KEEP_VISIBLE))
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(1500f, 0, 0, 4000, Mode.KEEP_VISIBLE))
    }

    @Test
    fun keepInWindow_scrollsToAnchorOncePlayheadLeavesWindow() {
        // 播放头在窗口 [22%, 80%] 内：不滚动
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(220f, 0, viewport, content, Mode.KEEP_IN_WINDOW))
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(700f, 0, viewport, content, Mode.KEEP_IN_WINDOW))
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(800f, 0, viewport, content, Mode.KEEP_IN_WINDOW))

        // 越过右边界 80%：滚动使播放头回到 25% 锚点
        assertEquals(551, TimelineFollowLogic.computeFollowScrollTarget(801f, 0, viewport, content, Mode.KEEP_IN_WINDOW))
        assertEquals(1650, TimelineFollowLogic.computeFollowScrollTarget(1900f, 1000, viewport, content, Mode.KEEP_IN_WINDOW))

        // 向后跳转越过左边界 22%：同样回到锚点（锚点左侧仍保留 25% 的上文画面）
        assertEquals(250, TimelineFollowLogic.computeFollowScrollTarget(500f, 1000, viewport, content, Mode.KEEP_IN_WINDOW))
    }

    @Test
    fun keepInWindow_clampsToScrollRangeAndAvoidsNoOpScrolls() {
        // 末尾：目标被夹到最大滚动量，等于当前值时视为无需滚动
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(3950f, 3000, viewport, content, Mode.KEEP_IN_WINDOW))
        // 开头：负目标夹到 0
        assertEquals(0, TimelineFollowLogic.computeFollowScrollTarget(150f, 400, viewport, content, Mode.KEEP_IN_WINDOW))
        // 播放头在最后一屏右半部分且已滚到底：无需滚动
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(3600f, 3000, viewport, content, Mode.KEEP_IN_WINDOW))
    }

    @Test
    fun keepVisible_onlyScrollsWhenPlayheadIsFullyOutOfViewport() {
        // 可见但位于跟随窗口之外（例如 90% 处）：暂停 / 跳转时不打扰用户
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(900f, 0, viewport, content, Mode.KEEP_VISIBLE))
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(100f, 0, viewport, content, Mode.KEEP_VISIBLE))
        // 完全跑出可视区：回到锚点
        assertEquals(1250, TimelineFollowLogic.computeFollowScrollTarget(1500f, 0, viewport, content, Mode.KEEP_VISIBLE))
        assertEquals(250, TimelineFollowLogic.computeFollowScrollTarget(500f, 1000, viewport, content, Mode.KEEP_VISIBLE))
        // 边距：贴边的播放头视为不可见
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(8f, 0, viewport, content, Mode.KEEP_VISIBLE, edgeMarginPx = 6))
        assertEquals(253, TimelineFollowLogic.computeFollowScrollTarget(503f, 500, viewport, content, Mode.KEEP_VISIBLE, edgeMarginPx = 6))
    }

    @Test
    fun customWindowAndModeHelpers() {
        val w = FollowWindow(leftFraction = 0.1f, rightFraction = 0.9f, anchorFraction = 0.5f)
        assertNull(TimelineFollowLogic.computeFollowScrollTarget(890f, 0, viewport, content, Mode.KEEP_IN_WINDOW, w))
        assertEquals(450, TimelineFollowLogic.computeFollowScrollTarget(950f, 1000, viewport, content, Mode.KEEP_IN_WINDOW, w))

        assertEquals(Mode.KEEP_IN_WINDOW, TimelineFollowLogic.modeFor(isPlaying = true))
        assertEquals(Mode.KEEP_VISIBLE, TimelineFollowLogic.modeFor(isPlaying = false))
    }

    @Test
    fun shouldApplyFollow_pausesDuringUserInteractionAndFling() {
        assertTrue(TimelineFollowLogic.shouldApplyFollow(false, false, false, false))
        // 用户拖动时间线或标尺：暂停跟随
        assertFalse(TimelineFollowLogic.shouldApplyFollow(true, false, true, false))
        assertFalse(TimelineFollowLogic.shouldApplyFollow(false, true, false, false))
        // 松手后的惯性滑动：不抢占，等它结束
        assertFalse(TimelineFollowLogic.shouldApplyFollow(false, false, true, false))
        // 跟随动画自身的滚动不影响判断
        assertTrue(TimelineFollowLogic.shouldApplyFollow(false, false, true, true))
        // 松开（无拖拽、无滑动）：立即恢复
        assertTrue(TimelineFollowLogic.shouldApplyFollow(false, false, false, true))
    }

    @Test
    fun simulatedPlayback_keepsPlayheadInsideViewportAcrossWholeTimeline() {
        val totalMs = 30_000L
        var scroll = 0
        var scrollCount = 0
        var posMs = 0L
        while (posMs <= totalMs) {
            val x = TimelineFollowLogic.playheadX(posMs, totalMs, content.toFloat())
            val target = TimelineFollowLogic.computeFollowScrollTarget(x, scroll, viewport, content, Mode.KEEP_IN_WINDOW)
            if (target != null) {
                assertTrue("target must stay within scroll range", target in 0..(content - viewport))
                assertTrue("must be a real scroll", target != scroll)
                scroll = target
                scrollCount++
            }
            val xAfter = TimelineFollowLogic.playheadX(posMs, totalMs, content.toFloat())
            assertTrue(
                "playhead x=$xAfter must be visible with scroll=$scroll",
                xAfter >= scroll && xAfter <= scroll + viewport
            )
            posMs += 40L
        }
        // 30 秒时间线 / 1000px 视口至少翻页若干次，但远少于进度回调次数
        assertTrue("expected several page scrolls, got $scrollCount", scrollCount in 3..12)
    }

    @Test
    fun simulatedBackwardSeek_anchorsPlayheadWithContextBeforeIt() {
        // 从 20s 处回跳到 5s：视图滚动到让播放头位于锚点，左侧保留 25% 上文
        val x = TimelineFollowLogic.playheadX(5000L, 30_000L, content.toFloat())
        val target = TimelineFollowLogic.computeFollowScrollTarget(x, 2500, viewport, content, Mode.KEEP_VISIBLE)
        assertEquals((x - viewport * 0.25f).roundToInt(), target)
        assertTrue(target!! + viewport * 0.25f >= x - 0.5f)
    }
}
