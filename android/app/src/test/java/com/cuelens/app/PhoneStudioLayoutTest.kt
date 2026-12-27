package com.cuelens.app

import com.cuelens.app.ui.components.MonitorChrome
import com.cuelens.app.ui.components.PreviewMonitorLayout
import com.cuelens.app.ui.screens.EditStudioSessionState
import com.cuelens.app.ui.screens.phonePreviewHeightDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P04 手机剪辑台布局与交互纯逻辑回归（JVM，无 Android / Compose 运行时依赖）：
 * 1) 多轨 / AI / 调色 / 核对 四个标签各自记住滚动位置，回到同一标签时是同一个 LazyListState；
 * 2) 竖屏预览高度随可用高度与字号自适应：短屏给首屏视频轨留空间，大字号加高预览，软键盘弹出时压缩预览；
 * 3) 监视器播放中自动收起次要控件，点击唤回；隐私状态 / 换画面提示 / AI 角标 / 按住看原片 / 播放暂停 / 字幕永不收起；
 * 4) 双语字幕行数在 15 档可用高度 × 5 档字号 × 有无换画面提示下都不压住顶部标识与底部主操作行。
 */
class PhoneStudioLayoutTest {

    @Test
    fun eachToolKeepsItsListWhenSwitchingBack() {
        val session = EditStudioSessionState()
        val lists = (0..3).map { session.phoneBottomTab = it; session.phoneListState }
        assertEquals(4, lists.toSet().size)
        for (index in 3 downTo 0) {
            session.phoneBottomTab = index
            assertSame(lists[index], session.phoneListState)
        }
    }

    @Test
    fun previewHeightAdaptsToShortScreensFontScaleAndKeyboard() {
        // 320×640（可用约 568dp）与 360×780（可用约 708dp）均为基准 180dp：首屏可露出整段 NLE 时间线与工具栏
        // （P02 基线为 144dp / 182dp，且 360×780 顶栏占两行、工具条被挤出首屏）。
        assertEquals(180, phonePreviewHeightDp(568, 1f))
        assertEquals(180, phonePreviewHeightDp(708, 1f))
        // 更高的屏幕才把预览放大到上限 204dp。
        assertEquals(204, phonePreviewHeightDp(800, 1f))
        // 1.3 倍字号：预览加高 +33dp，放大后的双语字幕与顶部标识不互相挤压。
        assertEquals(213, phonePreviewHeightDp(568, 1.3f))
        assertEquals(213, phonePreviewHeightDp(708, 1.3f))
        assertEquals(237, phonePreviewHeightDp(800, 1.3f))
        // 软键盘弹出等超短可用高度：压缩预览，把空间让给可滚动的工具区与底部标签。
        assertEquals(128, phonePreviewHeightDp(408, 1f))
        assertEquals(96, phonePreviewHeightDp(280, 1f))
        // 常规可用高度区间内单调不减，且始终落在 [96, 204]。
        var previous = 0
        for (h in 300..900 step 7) {
            val cur = phonePreviewHeightDp(h, 1f)
            assertTrue("h=$h cur=$cur", cur in 96..204)
            assertTrue("h=$h should not shrink: prev=$previous cur=$cur", cur >= previous)
            previous = cur
        }
        // 字号越大，同一可用高度下预览不会变矮。
        for (h in listOf(480, 520, 568, 620, 708, 780)) {
            val base = phonePreviewHeightDp(h, 1f)
            assertTrue(phonePreviewHeightDp(h, 1.3f) >= base)
            assertTrue(phonePreviewHeightDp(h, 1.5f) >= phonePreviewHeightDp(h, 1.3f))
        }
    }

    @Test
    fun playbackAutoCollapseHidesOnlySecondaryChrome() {
        val mustStayVisible = listOf(
            MonitorChrome.REPLACEMENT_PILL,
            MonitorChrome.PRIVACY_CHIP,
            MonitorChrome.AI_DISCLOSURE,
            MonitorChrome.HOLD_ORIGINAL,
            MonitorChrome.PLAY_PAUSE,
            MonitorChrome.CAPTION
        )
        val secondary = listOf(
            MonitorChrome.SEQUENCE_TOGGLE,
            MonitorChrome.HUD_INFO_CHIPS,
            MonitorChrome.SEQUENCE_BADGE
        )
        for (control in mustStayVisible) {
            assertTrue(control.name, PreviewMonitorLayout.isAlwaysVisible(control))
            for (playing in listOf(true, false)) {
                for (monitor in listOf(true, false)) {
                    for (revealed in listOf(true, false)) {
                        for (holding in listOf(true, false)) {
                            assertTrue(
                                "$control 不得随自动收起隐藏",
                                PreviewMonitorLayout.isVisible(
                                    control, playing, monitor, holding, false, revealed
                                )
                            )
                        }
                    }
                }
            }
        }
        for (control in secondary) {
            assertFalse(control.name, PreviewMonitorLayout.isAlwaysVisible(control))
            // 播放中 + 剪辑监视器 + 未点按唤回 → 收起
            assertFalse(
                control.name,
                PreviewMonitorLayout.isVisible(control, true, true, false, false, false)
            )
            // 点按画面唤回、暂停、按住看原片、脱敏编辑、非监视器小窗 → 保持可见
            assertTrue(PreviewMonitorLayout.isVisible(control, true, true, false, false, true))
            assertTrue(PreviewMonitorLayout.isVisible(control, false, true, false, false, false))
            assertTrue(PreviewMonitorLayout.isVisible(control, true, true, true, false, false))
            assertTrue(PreviewMonitorLayout.isVisible(control, true, true, false, true, false))
            assertTrue(PreviewMonitorLayout.isVisible(control, true, false, false, false, false))
        }
        // 仅当播放中 + 监视器 + 未按住看原片 + 非脱敏编辑 + 未唤回时才允许自动收起。
        assertTrue(PreviewMonitorLayout.autoCollapseApplies(true, true, false, false, false))
        assertFalse(PreviewMonitorLayout.autoCollapseApplies(false, true, false, false, false))
        assertFalse(PreviewMonitorLayout.autoCollapseApplies(true, false, false, false, false))
        assertFalse(PreviewMonitorLayout.autoCollapseApplies(true, true, true, false, false))
        assertFalse(PreviewMonitorLayout.autoCollapseApplies(true, true, false, true, false))
        assertFalse(PreviewMonitorLayout.autoCollapseApplies(true, true, false, false, true))
    }

    @Test
    fun captionLineLimitKeepsClearOfTopChromeAndBottomTransport() {
        // 基准 180dp（320×640 / 360×780）：无换画面提示可双行；换画面提示出现时退回单行。
        assertEquals(2, PreviewMonitorLayout.captionMaxLines(180, 1f, false))
        assertEquals(1, PreviewMonitorLayout.captionMaxLines(180, 1f, true))
        // 高屏 204dp：无提示双行；换画面提示出现时退回单行（提示在 62dp 处、可能折成两行）。
        assertEquals(2, PreviewMonitorLayout.captionMaxLines(204, 1f, false))
        assertEquals(1, PreviewMonitorLayout.captionMaxLines(204, 1f, true))
        // 1.3 倍字号：213dp 无提示可双行、有提示退回单行；237dp 无提示双行、有提示两行仍放得下。
        assertEquals(2, PreviewMonitorLayout.captionMaxLines(213, 1.3f, false))
        assertEquals(1, PreviewMonitorLayout.captionMaxLines(213, 1.3f, true))
        assertEquals(2, PreviewMonitorLayout.captionMaxLines(237, 1.3f, false))
        assertEquals(2, PreviewMonitorLayout.captionMaxLines(237, 1.3f, true))
        // 脱敏编辑只留一行，把画面让给打码操作。
        assertEquals(1, PreviewMonitorLayout.captionMaxLines(260, 1f, false, redactionEditMode = true))

        // 对所有手机预览实际会出现的「可用高度 × 字号 × 有无换画面提示」组合做几何校验：
        // 字幕顶边不高于顶部标识 / 换画面提示底边，字幕底边在底部 50dp 主操作行之上。
        for (fontScale in listOf(1f, 1.15f, 1.3f, 1.5f)) {
            for (available in 480..900 step 15) {
                val previewHeight = phonePreviewHeightDp(available, fontScale)
                for (hasPill in listOf(false, true)) {
                    val lines = PreviewMonitorLayout.captionMaxLines(previewHeight, fontScale, hasPill)
                    assertTrue("lines=$lines", lines in 1..2)
                    val captionHeight = (15f + 13f) * lines * fontScale + 1f + 10f
                    val captionTop = previewHeight - 50f - captionHeight
                    val topChromeBottom =
                        PreviewMonitorLayout.topChromeInsetDp(fontScale, hasPill)
                    assertTrue(
                        "preview=$previewHeight fs=$fontScale pill=$hasPill lines=$lines " +
                            "captionTop=$captionTop topChromeBottom=$topChromeBottom",
                        captionTop >= topChromeBottom - 0.01f
                    )
                    assertEquals(previewHeight - 50f, captionTop + captionHeight, 0.01f)
                    // 换画面提示顶部必须落在单段/整片切换行（10dp 外边距 + 48dp 最小触控高度 = 58dp）下方。
                    assertTrue(
                        "换画面提示顶部必须低于单段/整片切换行",
                        PreviewMonitorLayout.replacementPillTopDp(fontScale) >= 58
                    )
                }
            }
        }
    }

    @Test
    fun privacyChipStaysCompactOnNarrowAndLargeFontScreens() {
        assertEquals("脱敏×2·自动1", PreviewMonitorLayout.privacyChipLabel(2, 1, compact = true))
        assertEquals("脱敏 ×2（敏感自动 1）", PreviewMonitorLayout.privacyChipLabel(2, 1, compact = false))
        assertEquals("脱敏×1", PreviewMonitorLayout.privacyChipLabel(1, 0, compact = true))
        assertEquals("手动脱敏 ×1", PreviewMonitorLayout.privacyChipLabel(1, 0, compact = false))
        // 紧凑文案必须比分行长文案短，保证单行不折行压住字幕。
        assertTrue(
            PreviewMonitorLayout.privacyChipLabel(2, 1, true).length <
                PreviewMonitorLayout.privacyChipLabel(2, 1, false).length
        )
    }
}
