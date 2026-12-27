package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.ui.components.NleLane
import com.cuelens.app.ui.components.NleTimelineFormat
import com.cuelens.app.ui.components.NleToolbarLayout
import com.cuelens.app.ui.components.NleTrackEmphasis
import com.cuelens.app.ui.components.NleTrackPresentation
import com.cuelens.app.ui.components.NleZoomMath
import com.cuelens.app.ui.components.TimelineFollowLogic
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import com.cuelens.app.ui.screens.EditPanelFlags
import com.cuelens.app.ui.screens.EditPanelLayer
import com.cuelens.app.ui.screens.EditStudioBackLogic
import com.cuelens.app.ui.screens.EditStudioBackLogic.SystemBackAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 03 手机剪辑交互纯逻辑回归（无 Android / Compose 运行时依赖，可 JVM 直接执行）：
 * 1) 预览与标尺统一时长 / 四舍五入规则（含 0 / 1 / 5 / 30 段素材与空工程）；
 * 2) 双指缩放以手指中点对应时间为锚、加减按钮同规则、单指拖动暂停跟随；
 * 3) 仅选中轨道（主视频轨选中片段）突出描边、音轨标题与波形分层、空字幕轨轻量添加入口；
 * 4) 短屏 / 窄屏主工具条一行 + 更多菜单、返回键先关当前面板、精剪收起全局导航。
 */
class EditPhoneInteractionTest {

    // ---------- 1. 时长与舍入规则 ----------

    @Test
    fun previewLabelAndClockUseSameRoundedTenthsRule() {
        // 4349ms → 4.3s（舍去）；4350ms → 4.4s（进位）；59.95s → 60.0s（跨分钟进位）
        assertEquals("4.3s", NleTimelineFormat.formatSeconds(4349L))
        assertEquals("4.4s", NleTimelineFormat.formatSeconds(4350L))
        assertEquals("00:04.3", NleTimelineFormat.formatClock(4349L))
        assertEquals("00:04.4", NleTimelineFormat.formatClock(4350L))
        assertEquals("60.0s", NleTimelineFormat.formatSeconds(59_950L))
        assertEquals("01:00.0", NleTimelineFormat.formatClock(59_950L))
        assertEquals("0.0s", NleTimelineFormat.formatSeconds(-120L))
        assertEquals("00:00.0", NleTimelineFormat.formatClock(-1L))

        // 预览「整片 X.Xs」与标尺末端 / 时间码对任意毫秒值都必须给出同一小数
        var ms = 0L
        while (ms <= 180_000L) {
            val secondsLabel = NleTimelineFormat.formatSeconds(ms)
            val clock = NleTimelineFormat.formatClock(ms)
            val labelTenths = secondsLabel.removeSuffix("s").substringAfter(".")
            val clockTenths = clock.substringAfterLast(".")
            assertEquals("ms=$ms preview=$secondsLabel clock=$clock", labelTenths, clockTenths)
            ms += 37L
        }
    }

    @Test
    fun clockLineAndCompactTwoLineTimecodeShareTheRule() {
        assertEquals("00:00.0 / 00:04.4", NleTimelineFormat.formatClockLine(0L, 4350L))
        assertEquals("00:03.7 / 00:20.2", NleTimelineFormat.formatClockLine(3749L, 20_245L))
        assertEquals(NleTimelineFormat.formatClock(12_345L), NleTimelineFormat.formatCompactCurrent(12_345L))
        assertEquals("/ ${NleTimelineFormat.formatClock(20_245L)}", NleTimelineFormat.formatCompactTotal(20_245L))
        assertEquals(0L, NleTimelineFormat.sequenceTotalMs(null))
        assertEquals(20_245L, NleTimelineFormat.sequenceTotalMs(20_245L))
        assertEquals(1L, NleTimelineFormat.layoutTotalMs(0L))
    }

    private fun makeClip(id: Long, durationMs: Long): ClipEntity = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/clip_$id.mp4",
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 85,
        engineTag = "TEST",
        timelineOrder = id.toInt(),
        includeInEdit = true
    )

    @Test
    fun zeroOneFiveAndThirtyClipsKeepPreviewRulerAndTimelineTotalsIdentical() {
        // 空工程：0 段 → 预览 / 时间码 / 标尺都不虚构时长
        val emptySegments = buildTimelineSegmentWindows(emptyList())
        assertEquals(0L, NleTimelineFormat.sequenceTotalMs(emptySegments.lastOrNull()?.globalEndMs))
        assertEquals("0.0s", NleTimelineFormat.formatSeconds(0L))
        assertEquals("00:00.0 / 00:00.0", NleTimelineFormat.formatClockLine(0L, 0L))
        assertTrue(NleTimelineFormat.rulerTicks(0L, 52f).isEmpty())

        val expected = mapOf(
            1 to "4.0s",    // 4049ms → 4.0s
            5 to "20.2s",   // 20245ms → 20.2s
            30 to "121.5s"  // 121470ms → 121.5s
        )
        for ((count, expectedLabel) in expected) {
            val clips = (1..count).map { makeClip(it.toLong(), 4049L) }
            val segments = buildTimelineSegmentWindows(clips)
            val playerTotal = NleTimelineFormat.sequenceTotalMs(segments.lastOrNull()?.globalEndMs)
            assertEquals("count=$count", 4049L * count, playerTotal)
            // 预览「整片 ${formatSeconds(total)}」与时间线 / 标尺末端同源
            assertEquals("count=$count", expectedLabel, NleTimelineFormat.formatSeconds(playerTotal))
            val ticks = NleTimelineFormat.rulerTicks(playerTotal, NleZoomMath.BASE_DP_PER_SECOND)
            assertTrue("count=$count ticks 非空", ticks.isNotEmpty())
            val endTick = ticks.last()
            assertTrue("count=$count 末端刻度在 100%", endTick.isEnd)
            assertEquals(1f, endTick.fraction, 0.0001f)
            assertEquals("count=$count 末端标签 = 预览整片时长", expectedLabel, endTick.label)
            assertEquals("count=$count", NleTimelineFormat.formatClock(playerTotal), NleTimelineFormat.formatCompactCurrent(playerTotal))
            // 刻度严格递增、都在 [0,1]，末端标签不与整秒标签重复
            var previous = -1f
            for (tick in ticks) {
                assertTrue("count=$count fraction=${tick.fraction}", tick.fraction > previous)
                assertTrue(tick.fraction in 0f..1f)
                previous = tick.fraction
            }
            val nonEndLabels = ticks.filterNot { it.isEnd }.map { it.label }
            assertFalse("count=$count 不应出现与末端总时长重叠的整秒标签", nonEndLabels.contains(expectedLabel.removeSuffix("s") + "s"))
        }
    }

    @Test
    fun rulerTicksAvoidOverlapWithEndDurationAndAdaptToScale() {
        // 20.245s：整秒 20s 距末端太近被让位，末端仍显示与预览一致的 20.2s
        val normal = NleTimelineFormat.rulerTicks(20_245L, 52f)
        assertFalse(normal.any { it.label == "20s" })
        assertEquals("20.2s", normal.last().label)
        assertTrue(normal.any { it.label == "18s" })

        // 4.35s：4s 太靠近末端「4.4s」→ 让位；3s 保留
        val short = NleTimelineFormat.rulerTicks(4350L, 52f)
        assertFalse(short.any { it.label == "4s" })
        assertTrue(short.any { it.label == "3s" })
        assertEquals("4.4s", short.last().label)

        // 缩小到 0.6x（31.2dp/s）时整秒标签自动稀疏为 2s 步长，1s 不再显示
        val zoomedOut = NleTimelineFormat.rulerTicks(20_245L, 52f * 0.6f)
        assertFalse(zoomedOut.any { it.label == "1s" })
        assertTrue(zoomedOut.any { it.label == "2s" })
        assertEquals("20.2s", zoomedOut.last().label)

        assertEquals(4, NleTimelineFormat.wholeSecondTickCount(4349L))
        assertEquals(4, NleTimelineFormat.wholeSecondTickCount(4000L))
        assertEquals(20, NleTimelineFormat.wholeSecondTickCount(20_245L))
        assertEquals(121, NleTimelineFormat.wholeSecondTickCount(121_470L))
        assertEquals(0, NleTimelineFormat.wholeSecondTickCount(0L))
    }

    // ---------- 2. 双指缩放与自动跟随 ----------

    @Test
    fun zoomStepAndPinchClampWithinRange() {
        assertEquals(1.25f, NleZoomMath.stepScale(1.0f, NleZoomMath.STEP), 0.0001f)
        assertEquals(0.75f, NleZoomMath.stepScale(1.0f, -NleZoomMath.STEP), 0.0001f)
        assertEquals(NleZoomMath.MAX_SCALE, NleZoomMath.stepScale(2.35f, NleZoomMath.STEP), 0.0001f)
        assertEquals(NleZoomMath.MIN_SCALE, NleZoomMath.stepScale(0.65f, -NleZoomMath.STEP), 0.0001f)
        assertEquals(NleZoomMath.MIN_SCALE, NleZoomMath.stepScale(Float.NaN, NleZoomMath.STEP), 0.0001f)

        assertEquals(1.5f, NleZoomMath.pinchScale(1.0f, 1.5f), 0.0001f)
        assertEquals(NleZoomMath.MAX_SCALE, NleZoomMath.pinchScale(2.0f, 1.5f), 0.0001f)
        assertEquals(NleZoomMath.MIN_SCALE, NleZoomMath.pinchScale(0.7f, 0.5f), 0.0001f)
        // 非法缩放因子不改变倍率
        assertEquals(1.0f, NleZoomMath.pinchScale(1.0f, Float.NaN), 0.0001f)
        assertEquals(1.0f, NleZoomMath.pinchScale(1.0f, 0f), 0.0001f)
        assertEquals(1.0f, NleZoomMath.pinchScale(1.0f, -2f), 0.0001f)
    }

    @Test
    fun contentWidthUsesZoomAndFallsBackToViewportForEmptyProject() {
        // 内容宽 = max(视口最小宽, 52dp/s × 倍率 × 秒数)
        assertEquals(288f, NleZoomMath.contentWidthDp(288f, 1.0f, 4350L), 0.01f)
        assertEquals(52f * 2f * 20.245f, NleZoomMath.contentWidthDp(288f, 2.0f, 20_245L), 0.01f)
        assertEquals(52f * 0.6f * 121.47f, NleZoomMath.contentWidthDp(288f, 0.6f, 121_470L), 0.01f)
        assertEquals(288f, NleZoomMath.contentWidthDp(288f, 1.0f, 0L), 0.01f)
        // 30 段素材放大后内容宽仍与总时长线性一致
        val wide = NleZoomMath.contentWidthDp(288f, 1.5f, 4049L * 30)
        assertEquals(52f * 1.5f * (4049L * 30 / 1000f), wide, 0.5f)
    }

    @Test
    fun pinchAnchorKeepsMidPointTimeUnderSameFingerPosition() {
        val total = 20_000L
        val viewport = 1000
        val oldWidth = 4000f
        val oldScroll = 1000
        val fingerX = 500f
        // 缩放前手指中点对应时间： (1000 + 500) / 4000 × 20000 = 7500ms
        val anchorTime = NleZoomMath.timeAtViewportX(fingerX, oldScroll, oldWidth, total)
        assertEquals(7500L, anchorTime)

        val newWidth = 8000f
        val newScroll = NleZoomMath.anchoredScrollX(anchorTime, total, newWidth, fingerX, viewport)
        assertEquals(2500, newScroll)
        // 缩放后同一手指位置仍对应锚点时间
        assertEquals(anchorTime, NleZoomMath.timeAtViewportX(fingerX, newScroll, newWidth, total))
    }

    @Test
    fun pinchAnchorStaysValidNearEdgesAndClampsScroll() {
        val total = 20_000L
        val viewport = 1000
        val newWidth = 8000f
        // 起点附近：保持锚点会要求负滚动 → 夹到 0，不出现越界滚动
        val startScroll = NleZoomMath.anchoredScrollX(500L, total, newWidth, 400f, viewport)
        assertEquals(0, startScroll)
        assertTrue(NleZoomMath.timeAtViewportX(400f, startScroll, newWidth, total) in 0L..2_000L)
        // 末尾附近：夹到 maxScroll = 7000
        val endScroll = NleZoomMath.anchoredScrollX(19_500L, total, newWidth, 600f, viewport)
        assertEquals(7000, endScroll)
        assertTrue(NleZoomMath.timeAtViewportX(600f, endScroll, newWidth, total) in 18_000L..total)
        // 内容比视口窄时 maxScroll = 0
        assertEquals(0, NleZoomMath.anchoredScrollX(5_000L, total, 600f, 100f, viewport))
        // 空工程 / 非法参数安全返回 0
        assertEquals(0, NleZoomMath.anchoredScrollX(0L, 0L, 8000f, 100f, viewport))
        assertEquals(0L, NleZoomMath.timeAtViewportX(100f, 0, 0f, 20_000L))
        assertEquals(20_000L, NleZoomMath.timeAtViewportX(100_000f, 0, 8000f, total))
    }

    @Test
    fun zoomLabelsFollowClampedScale() {
        assertEquals("100%", NleZoomMath.zoomPercentLabel(1.0f))
        assertEquals("125%", NleZoomMath.zoomPercentLabel(1.25f))
        assertEquals("60%", NleZoomMath.zoomPercentLabel(0.6f))
        assertEquals("240%", NleZoomMath.zoomPercentLabel(99f))
        assertEquals("缩小时间线", NleZoomMath.zoomActionLabel(-NleZoomMath.STEP))
        assertEquals("放大时间线", NleZoomMath.zoomActionLabel(NleZoomMath.STEP))
    }

    @Test
    fun singleFingerDragAndPinchPauseAutoFollow() {
        // 默认参数与既有行为一致
        assertTrue(TimelineFollowLogic.shouldApplyFollow(false, false, false, false))
        // 单指按住 / 拖动时间线：立即暂停自动跟随
        assertFalse(TimelineFollowLogic.shouldApplyFollow(false, false, false, false, userPointerActive = true))
        assertFalse(TimelineFollowLogic.shouldApplyFollow(false, false, true, false, userPointerActive = true))
        // 双指缩放：暂停自动跟随
        assertFalse(TimelineFollowLogic.shouldApplyFollow(false, false, false, false, isPinching = true))
        // 松手后（无惯性）恢复跟随；惯性未结束时仍暂停
        assertTrue(TimelineFollowLogic.shouldApplyFollow(false, false, false, false, isPinching = false, userPointerActive = false))
        assertFalse(TimelineFollowLogic.shouldApplyFollow(false, false, true, false))
        assertTrue(TimelineFollowLogic.shouldApplyFollow(false, false, true, true))
    }

    // ---------- 3. 轨道呈现 ----------

    @Test
    fun onlySelectedVideoCellGetsProminentOutline() {
        assertEquals(NleTrackEmphasis.SELECTED, NleTrackPresentation.emphasis(isSelected = true, isActive = true))
        assertEquals(NleTrackEmphasis.SELECTED, NleTrackPresentation.emphasis(isSelected = true, isActive = false))
        assertEquals(NleTrackEmphasis.PLAYING, NleTrackPresentation.emphasis(isSelected = false, isActive = true))
        assertEquals(NleTrackEmphasis.IDLE, NleTrackPresentation.emphasis(isSelected = false, isActive = false))

        assertTrue(NleTrackPresentation.usesProminentOutline(NleLane.VIDEO, NleTrackEmphasis.SELECTED))
        assertFalse(NleTrackPresentation.usesProminentOutline(NleLane.VIDEO, NleTrackEmphasis.PLAYING))
        assertFalse(NleTrackPresentation.usesProminentOutline(NleLane.VIDEO, NleTrackEmphasis.IDLE))
        // 字幕 / 音轨 / 动效轨即使选中也不用醒目描边（改为浅底）
        for (lane in listOf(NleLane.SUBTITLE, NleLane.AUDIO, NleLane.MOTION)) {
            assertFalse(NleTrackPresentation.usesProminentOutline(lane, NleTrackEmphasis.SELECTED))
            assertTrue(NleTrackPresentation.usesSelectedTint(lane, NleTrackEmphasis.SELECTED))
            assertFalse(NleTrackPresentation.usesSelectedTint(lane, NleTrackEmphasis.PLAYING))
        }
        assertFalse(NleTrackPresentation.usesSelectedTint(NleLane.VIDEO, NleTrackEmphasis.SELECTED))
        assertEquals(2f, NleTrackPresentation.outlineWidthDp(NleLane.VIDEO, NleTrackEmphasis.SELECTED), 0.0001f)
        assertEquals(1f, NleTrackPresentation.outlineWidthDp(NleLane.VIDEO, NleTrackEmphasis.PLAYING), 0.0001f)
        assertEquals(1f, NleTrackPresentation.outlineWidthDp(NleLane.VIDEO, NleTrackEmphasis.IDLE), 0.0001f)
        assertTrue(NleTrackPresentation.usesPlayingTint(NleTrackEmphasis.PLAYING))
        assertFalse(NleTrackPresentation.usesPlayingTint(NleTrackEmphasis.SELECTED))
        assertFalse(NleTrackPresentation.usesPlayingTint(NleTrackEmphasis.IDLE))
    }

    @Test
    fun audioTitleStripAndWaveformAreLayeredVertically() {
        val normal = NleTrackPresentation.audioLaneLayout(34f, expanded = false)
        assertEquals(0f, normal.titleTopDp, 0.0001f)
        assertEquals(14f, normal.titleHeightDp, 0.0001f)
        assertEquals(15f, normal.waveTopDp, 0.0001f)
        assertEquals(19f, normal.waveHeightDp, 0.0001f)
        // 标题条与波形区不重叠，且恰好铺满音轨高度
        assertTrue(normal.waveTopDp >= normal.titleHeightDp)
        assertEquals(34f, normal.waveTopDp + normal.waveHeightDp, 0.0001f)

        val expanded = NleTrackPresentation.audioLaneLayout(38f, expanded = true)
        assertEquals(15f, expanded.titleHeightDp, 0.0001f)
        assertEquals(16f, expanded.waveTopDp, 0.0001f)
        assertEquals(22f, expanded.waveHeightDp, 0.0001f)
        assertEquals(38f, expanded.waveTopDp + expanded.waveHeightDp, 0.0001f)

        // 极矮高度下波形区仍保留至少 8dp，标题不压波形
        val tiny = NleTrackPresentation.audioLaneLayout(10f, expanded = false)
        assertTrue(tiny.waveHeightDp >= 8f)
        assertTrue(tiny.waveTopDp >= tiny.titleHeightDp)
    }

    @Test
    fun emptySubtitleLaneShowsLightweightAddEntry() {
        assertEquals("+ 字幕", NleTrackPresentation.subtitleCellLabel(0, ""))
        assertEquals("+ 字幕", NleTrackPresentation.subtitleCellLabel(0, "   "))
        assertEquals("+ 字幕", NleTrackPresentation.subtitleCellLabel(2, ""))
        // 轨道首格为空时直接展示更醒目的「+ 添加字幕」入口（首屏可见）
        assertEquals("+ 添加字幕", NleTrackPresentation.subtitleCellLabel(0, "", entryCell = true))
        assertEquals("+ 添加字幕", NleTrackPresentation.subtitleCellLabel(2, "  ", entryCell = true))
        // 首格已有字幕文本时不改成添加入口
        assertEquals("你好", NleTrackPresentation.subtitleCellLabel(0, "你好", entryCell = true))
        assertEquals("你好", NleTrackPresentation.subtitleCellLabel(0, "你好"))
        assertEquals("3句 · 窗边适合自习", NleTrackPresentation.subtitleCellLabel(3, "窗边适合自习"))
        assertTrue(NleTrackPresentation.subtitleCellIsEmpty(""))
        assertTrue(NleTrackPresentation.subtitleCellIsEmpty("  "))
        assertFalse(NleTrackPresentation.subtitleCellIsEmpty("窗边适合自习"))
        assertTrue(NleTrackPresentation.showEmptySubtitleEntry(allCellsEmpty = true))
        assertFalse(NleTrackPresentation.showEmptySubtitleEntry(allCellsEmpty = false))
        assertEquals("+ 字幕", NleTrackPresentation.EMPTY_SUBTITLE_LABEL)
        assertEquals("添加字幕", NleTrackPresentation.EMPTY_SUBTITLE_ENTRY_LABEL)
    }

    @Test
    fun toolbarCollapsesSecondaryActionsOnShortAndNarrowScreens() {
        // 320dp 宽、常规高度与 411dp 宽短屏：只保留一行主操作，次要操作进「更多」
        assertTrue(NleToolbarLayout.compact(widthDp = 264f, screenHeightDp = 708f))
        assertTrue(NleToolbarLayout.compact(widthDp = 355f, screenHeightDp = 533f))
        // 常规手机 411dp 宽、914dp 高：第二行直接展示缩放加减 / 画幅 / 自动卡点
        assertFalse(NleToolbarLayout.compact(widthDp = 355f, screenHeightDp = 914f))
        assertTrue(NleToolbarLayout.showSecondaryRow(compact = false))
        assertFalse(NleToolbarLayout.showSecondaryRow(compact = true))
        // 卡片内容宽 < 310dp 时时间码折成两行（当前 / 总时长），窄屏主操作一行排下
        assertTrue(NleToolbarLayout.twoLineTimecode(264f))
        assertTrue(NleToolbarLayout.twoLineTimecode(309.5f))
        assertFalse(NleToolbarLayout.twoLineTimecode(310f))
        assertFalse(NleToolbarLayout.twoLineTimecode(355f))
    }

    // ---------- 4. 返回键与全局导航 ----------

    @Test
    fun backKeyClosesTopPanelFirstThenLeavesEditToProjects() {
        assertNull(EditStudioBackLogic.nextPanel(EditPanelFlags()))
        assertSame(SystemBackAction.LeaveEditToProjects, EditStudioBackLogic.systemBack(EditPanelFlags()))

        // 模板待放置优先级最高
        val all = EditPanelFlags(redactionTemplate = true, redactionEdit = true, nleInspector = true, trimCard = true)
        assertEquals(EditPanelLayer.REDACTION_TEMPLATE, EditStudioBackLogic.nextPanel(all))
        // 关闭模板后 → 手动脱敏编辑
        assertEquals(
            EditPanelLayer.REDACTION_EDIT,
            EditStudioBackLogic.nextPanel(all.copy(redactionTemplate = false))
        )
        // 再关脱敏 → 时间线微调面板
        assertEquals(
            EditPanelLayer.NLE_INSPECTOR,
            EditStudioBackLogic.nextPanel(all.copy(redactionTemplate = false, redactionEdit = false))
        )
        // 最后 → 展开的裁剪卡片
        assertEquals(
            EditPanelLayer.TRIM_CARD,
            EditStudioBackLogic.nextPanel(EditPanelFlags(trimCard = true))
        )
        val action = EditStudioBackLogic.systemBack(EditPanelFlags(nleInspector = true))
        assertTrue(action is SystemBackAction.ClosePanel)
        assertEquals(EditPanelLayer.NLE_INSPECTOR, (action as SystemBackAction.ClosePanel).layer)
    }

    @Test
    fun globalNavCollapsesOnlyInEditFocusMode() {
        assertTrue(EditStudioBackLogic.hidePhoneBottomNav(isEditTab = true, focusNavCollapsed = true))
        assertFalse(EditStudioBackLogic.hidePhoneBottomNav(isEditTab = true, focusNavCollapsed = false))
        assertFalse(EditStudioBackLogic.hidePhoneBottomNav(isEditTab = false, focusNavCollapsed = true))
        assertTrue(EditStudioBackLogic.hideTabletRail(isEditTab = true, focusNavCollapsed = true))
        assertFalse(EditStudioBackLogic.hideTabletRail(isEditTab = false, focusNavCollapsed = true))
        assertFalse(EditStudioBackLogic.hideTabletRail(isEditTab = true, focusNavCollapsed = false))
        assertEquals("展开导航", EditStudioBackLogic.navToggleLabel(focusNavCollapsed = true))
        assertEquals("收起导航", EditStudioBackLogic.navToggleLabel(focusNavCollapsed = false))
        assertNotNull(EditStudioBackLogic.nextPanel(EditPanelFlags(redactionEdit = false, trimCard = true)))
    }
}
