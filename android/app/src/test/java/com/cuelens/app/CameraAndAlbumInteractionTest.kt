package com.cuelens.app

import com.cuelens.app.camera.CaptureSaveFeedbackLogic
import com.cuelens.app.camera.ViewfinderCleanModeLogic
import com.cuelens.app.ui.screens.AlbumSilentPreviewLogic
import com.cuelens.app.ui.screens.AlbumSilentPreviewState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 03 取景与相册交互纯逻辑回归（无 Android / Compose 运行时依赖，可 JVM 直接执行）：
 * 1) 取景器纯净模式：可收起构图箭头 / 网格 / 引导条，录制状态、停止按钮与重要错误始终可见，可一键退出；
 * 2) 连续保存简短反馈：约 1.8 秒自动消失，连续保存合并计数并替换上一条，不写入常驻场记横幅；
 * 3) 相册缩略图长按无声预览：松开即停、点击保留详情、无障碍替代操作「无声预览 3 秒」。
 */
class CameraAndAlbumInteractionTest {

    // ---------- 1. 取景器纯净模式 ----------

    @Test
    fun cleanModeHidesGridCoachAndGuideOverlays() {
        // 纯净模式开启：网格、水平仪、取景教练箭头与叠影引导全部收起
        assertFalse(ViewfinderCleanModeLogic.gridVisible(cleanMode = true, showGridAndLevel = true))
        assertFalse(ViewfinderCleanModeLogic.framingCoachVisible(cleanMode = true, showFramingCoach = true))
        assertFalse(ViewfinderCleanModeLogic.guidesVisible(cleanMode = true, guideEnabled = true))
        assertFalse(ViewfinderCleanModeLogic.overlayVisible(cleanMode = true, overlayEnabled = true))
        // 关闭纯净模式后按原开关恢复（可恢复）
        assertTrue(ViewfinderCleanModeLogic.gridVisible(cleanMode = false, showGridAndLevel = true))
        assertTrue(ViewfinderCleanModeLogic.framingCoachVisible(cleanMode = false, showFramingCoach = true))
        assertTrue(ViewfinderCleanModeLogic.guidesVisible(cleanMode = false, guideEnabled = true))
        assertTrue(ViewfinderCleanModeLogic.overlayVisible(cleanMode = false, overlayEnabled = true))
        // 原本就关闭的引导保持关闭
        assertFalse(ViewfinderCleanModeLogic.gridVisible(cleanMode = false, showGridAndLevel = false))
        assertFalse(ViewfinderCleanModeLogic.framingCoachVisible(cleanMode = false, showFramingCoach = false))
        assertFalse(ViewfinderCleanModeLogic.overlayVisible(cleanMode = false, overlayEnabled = false))
        assertFalse(ViewfinderCleanModeLogic.guidesVisible(cleanMode = true, guideEnabled = false))
    }

    @Test
    fun cleanModeKeepsImportantErrorsAndRecordingStatusVisible() {
        // 重要错误（cameraHudNote）始终可见，且优先于保存 / 稳定秒数提示
        assertEquals(
            "录制失败 (code=3)",
            ViewfinderCleanModeLogic.cleanModeCaption("录制失败 (code=3)", isSavingGuidedClip = true, isRecording = true, stableTargetMs = 3000L, stableTakeMs = 3000L)
        )
        assertEquals(
            "请先选择项目后再录制",
            ViewfinderCleanModeLogic.cleanModeCaption("请先选择项目后再录制", false, false, null, 0L)
        )
        // 保存中 / 补拍稳定秒数达标仍可见
        assertEquals(
            "正在保存补拍…",
            ViewfinderCleanModeLogic.cleanModeCaption(null, isSavingGuidedClip = true, isRecording = false, stableTargetMs = null, stableTakeMs = 0L)
        )
        assertEquals(
            "已拍到 3 秒稳定画面",
            ViewfinderCleanModeLogic.cleanModeCaption(null, false, isRecording = true, stableTargetMs = 3000L, stableTakeMs = 3000L)
        )
        // 普通引导（下一镜 / 参考构图 / 取景教练）在纯净模式下不显示
        assertNull(ViewfinderCleanModeLogic.cleanModeCaption(null, false, isRecording = false, stableTargetMs = 3000L, stableTakeMs = 0L))
        assertNull(ViewfinderCleanModeLogic.cleanModeCaption(null, false, isRecording = true, stableTargetMs = 3000L, stableTakeMs = 2999L))
        assertNull(ViewfinderCleanModeLogic.cleanModeCaption("   ", false, false, null, 0L))
        assertNull(ViewfinderCleanModeLogic.cleanModeCaption(null, false, false, null, 0L))
    }

    @Test
    fun cleanModeBarShowsRecordingStateAndExitIsAlwaysAvailable() {
        assertEquals("00:00", ViewfinderCleanModeLogic.formatElapsed(0))
        assertEquals("00:09", ViewfinderCleanModeLogic.formatElapsed(9))
        assertEquals("01:05", ViewfinderCleanModeLogic.formatElapsed(65))
        assertEquals("00:00", ViewfinderCleanModeLogic.formatElapsed(-3))
        // 顶部栏录制中常显录制状态；未录制时只显示纯净模式 + 退出按钮
        assertEquals("纯净模式 · 录制 01:05", ViewfinderCleanModeLogic.cleanBarTitle(65, ViewfinderCleanModeLogic.formatElapsed(65)))
        assertEquals("纯净模式", ViewfinderCleanModeLogic.cleanBarTitle(null, "00:00"))
        assertEquals("退出纯净模式", ViewfinderCleanModeLogic.EXIT_LABEL)
        assertEquals("纯净取景", ViewfinderCleanModeLogic.ENTER_LABEL)
        assertTrue(ViewfinderCleanModeLogic.toolsToggleState(cleanMode = true).startsWith("已开启"))
        assertTrue(ViewfinderCleanModeLogic.toolsToggleState(cleanMode = false).startsWith("已关闭"))
        // 偏好键沿用既有 cuelens_settings，不新增存储文件
        assertEquals("camera_clean_viewfinder", ViewfinderCleanModeLogic.PREF_KEY_CLEAN_VIEWFINDER)
        assertTrue(ViewfinderCleanModeLogic.restorePersisted(true))
        assertFalse(ViewfinderCleanModeLogic.restorePersisted(false))
    }

    // ---------- 2. 连续保存简短反馈 ----------

    @Test
    fun firstSaveShowsBriefFeedbackThenAutoHides() {
        val saved = CaptureSaveFeedbackLogic.afterSave(previous = null, nowMs = 1_000L, durationMs = 4350L, totalClips = 3)
        assertEquals(1, saved.consecutive)
        assertEquals(1, saved.sequence)
        assertEquals(3, saved.totalClips)
        // 与预览 / 标尺同一舍入规则：4350ms → 4.4s
        assertEquals("已保存 · 4.4s", CaptureSaveFeedbackLogic.message(saved))
        // 显示窗口 1.8 秒：1.8 秒内可见，到点自动消失
        assertTrue(CaptureSaveFeedbackLogic.isVisible(saved, 1_000L))
        assertTrue(CaptureSaveFeedbackLogic.isVisible(saved, 2_799L))
        assertFalse(CaptureSaveFeedbackLogic.isVisible(saved, 2_800L))
        assertFalse(CaptureSaveFeedbackLogic.isVisible(saved, 999L))
        assertFalse(CaptureSaveFeedbackLogic.isVisible(null, 1_000L))
        assertEquals(CaptureSaveFeedbackLogic.DISPLAY_MS, 1_800L)
        // 文案保持简短（不含旧版「点「说场记」或继续拍下一镜」长提示）
        assertFalse(CaptureSaveFeedbackLogic.message(saved).contains("说场记"))
        assertEquals("已保存 · 4.3s", CaptureSaveFeedbackLogic.message(
            CaptureSaveFeedbackLogic.afterSave(null, 0L, 4349L, 1)
        ))
        assertTrue(CaptureSaveFeedbackLogic.accessibilityMessage(saved).contains("共 3 段素材"))
    }

    @Test
    fun consecutiveSavesMergeIntoOneReplacingFeedback() {
        val first = CaptureSaveFeedbackLogic.afterSave(null, nowMs = 0L, durationMs = 1_000L, totalClips = 1)
        val second = CaptureSaveFeedbackLogic.afterSave(first, nowMs = 2_000L, durationMs = 2_349L, totalClips = 2)
        assertEquals(2, second.consecutive)
        assertEquals(2, second.sequence)
        assertEquals("已连续保存 2 段 · 最新 2.3s", CaptureSaveFeedbackLogic.message(second))
        // 后一条替换前一条并重新计时（不是排队堆叠）
        assertTrue(CaptureSaveFeedbackLogic.isVisible(second, 3_799L))
        assertFalse(CaptureSaveFeedbackLogic.isVisible(second, 3_800L))

        val third = CaptureSaveFeedbackLogic.afterSave(second, nowMs = 5_000L, durationMs = 6_050L, totalClips = 3)
        assertEquals(3, third.consecutive)
        assertEquals("已连续保存 3 段 · 最新 6.1s", CaptureSaveFeedbackLogic.message(third))

        // 超过连续窗口（10 秒）后重新从 1 计数
        val afterGap = CaptureSaveFeedbackLogic.afterSave(third, nowMs = 15_001L, durationMs = 1_000L, totalClips = 4)
        assertEquals(1, afterGap.consecutive)
        assertEquals("已保存 · 1.0s", CaptureSaveFeedbackLogic.message(afterGap))

        // 恰好位于窗口边界仍算连续；时间倒流（异常）重置为 1
        val boundary = CaptureSaveFeedbackLogic.afterSave(first, nowMs = 10_000L, durationMs = 1_000L, totalClips = 2)
        assertEquals(2, boundary.consecutive)
        val reversed = CaptureSaveFeedbackLogic.afterSave(second, nowMs = 1_000L, durationMs = 1_000L, totalClips = 2)
        assertEquals(1, reversed.consecutive)
    }

    // ---------- 3. 相册长按无声预览 ----------

    @Test
    fun longPressStartsSilentPreviewAndReleaseStopsIt() {
        val idle = AlbumSilentPreviewState()
        assertFalse(idle.active)
        assertFalse(AlbumSilentPreviewLogic.isPreviewing(idle, 7L))

        val holding = AlbumSilentPreviewLogic.onHoldStart(idle, 7L)
        assertTrue(holding.active)
        assertEquals(7L, holding.clipId)
        assertFalse(holding.timed)
        assertEquals(AlbumSilentPreviewLogic.HOLD_LABEL, AlbumSilentPreviewLogic.badgeLabel(holding))
        assertTrue(AlbumSilentPreviewLogic.isPreviewing(holding, 7L))
        assertFalse(AlbumSilentPreviewLogic.isPreviewing(holding, 8L))

        // 松开 / 取消：立即停止
        val released = AlbumSilentPreviewLogic.onHoldEnd(holding, 7L)
        assertFalse(released.active)
        assertNull(released.clipId)
        // 别的缩略图松开不会误停当前按住预览
        assertSame(holding, AlbumSilentPreviewLogic.onHoldEnd(holding, 8L))
        // 换按另一条缩略图：直接切换预览目标
        val switched = AlbumSilentPreviewLogic.onHoldStart(holding, 8L)
        assertEquals(8L, switched.clipId)
        assertFalse(switched.timed)
        // 缩略图较窄：状态条短文案「松开停止」，读屏说明补全「正在无声预览」
        assertEquals("松开停止", AlbumSilentPreviewLogic.HOLD_LABEL)
        assertEquals("松开停止", AlbumSilentPreviewLogic.badgeLabel(switched))
        assertEquals("正在无声预览，松开停止", AlbumSilentPreviewLogic.badgeAccessibilityLabel(holding))
        assertEquals("正在无声预览，3 秒后自动停止", AlbumSilentPreviewLogic.badgeAccessibilityLabel(
            AlbumSilentPreviewLogic.onAccessibilityPreview(AlbumSilentPreviewState(), 8L)
        ))
    }

    @Test
    fun accessibilityTimedPreviewStopsByItselfAndIgnoresOtherReleases() {
        val timed = AlbumSilentPreviewLogic.onAccessibilityPreview(AlbumSilentPreviewState(), 7L)
        assertTrue(timed.active)
        assertTrue(timed.timed)
        assertEquals(7L, timed.clipId)
        assertEquals(AlbumSilentPreviewLogic.TIMED_LABEL, AlbumSilentPreviewLogic.badgeLabel(timed))
        assertEquals("无声预览 3 秒", AlbumSilentPreviewLogic.A11Y_ACTION_LABEL)
        assertEquals(3_000L, AlbumSilentPreviewLogic.A11Y_DURATION_MS)
        assertTrue(AlbumSilentPreviewLogic.isPreviewing(timed, 7L))

        // 定时预览期间：按住结束（同素材或别的素材）都不会提前停止
        assertSame(timed, AlbumSilentPreviewLogic.onHoldEnd(timed, 7L))
        assertSame(timed, AlbumSilentPreviewLogic.onHoldEnd(timed, 8L))
        // 只有到期且仍是同一素材的定时预览才自动停止
        assertSame(timed, AlbumSilentPreviewLogic.onTimedExpired(timed, 8L))
        val expired = AlbumSilentPreviewLogic.onTimedExpired(timed, 7L)
        assertFalse(expired.active)
        // 返回键 / 打开详情：任何预览都立即停止
        assertFalse(AlbumSilentPreviewLogic.stop(timed).active)
        assertFalse(AlbumSilentPreviewLogic.stop(AlbumSilentPreviewLogic.onHoldStart(AlbumSilentPreviewState(), 7L)).active)
    }

    @Test
    fun onlyLocalVideoFilesCanBeSilentlyPreviewed() {
        assertTrue(AlbumSilentPreviewLogic.canSilentlyPreview(true, "clip_1.mp4"))
        assertTrue(AlbumSilentPreviewLogic.canSilentlyPreview(true, "CLIP.MOV"))
        assertTrue(AlbumSilentPreviewLogic.canSilentlyPreview(true, "take.webm"))
        assertTrue(AlbumSilentPreviewLogic.canSilentlyPreview(true, "a.mkv"))
        // 文件缺失或非视频（照片 / 无扩展名）不启动播放器，仅保留缩略图与详情
        assertFalse(AlbumSilentPreviewLogic.canSilentlyPreview(false, "clip_1.mp4"))
        assertFalse(AlbumSilentPreviewLogic.canSilentlyPreview(true, "frame.jpg"))
        assertFalse(AlbumSilentPreviewLogic.canSilentlyPreview(true, "cover.png"))
        assertFalse(AlbumSilentPreviewLogic.canSilentlyPreview(true, "noext"))
    }

    @Test
    fun accessibilityDescriptionOffersAlternativeToHolding() {
        val withPreview = AlbumSilentPreviewLogic.accessibilityDescription("中景，4.4s", canPreview = true)
        assertTrue(withPreview.contains("点按查看详情"))
        assertTrue(withPreview.contains("长按可无声预览"))
        assertTrue(withPreview.contains("无声预览 3 秒"))
        val withoutPreview = AlbumSilentPreviewLogic.accessibilityDescription("中景，4.4s", canPreview = false)
        assertTrue(withoutPreview.contains("点按查看详情"))
        assertFalse(withoutPreview.contains("长按可无声预览"))
        assertFalse(withoutPreview.contains("无声预览 3 秒"))
    }
}
