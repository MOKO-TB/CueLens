package com.cuelens.app

import com.cuelens.app.teleprompter.TeleprompterController
import com.cuelens.app.teleprompter.TeleprompterEngine
import com.cuelens.app.teleprompter.TeleprompterPaceState
import com.cuelens.app.teleprompter.TeleprompterPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeleprompterEngineTest {

    @Test
    fun splitScriptToLines_emptyReturnsEmpty() {
        assertTrue(TeleprompterEngine.splitScriptToLines("   ").isEmpty())
    }

    @Test
    fun splitScriptToLines_splitsAtChinesePunctuation() {
        val lines = TeleprompterEngine.splitScriptToLines("大家好，今天带你看老街。光线特别好！")
        assertEquals(3, lines.size)
        assertEquals("大家好，", lines[0].text)
        assertEquals("今天带你看老街。", lines[1].text)
        assertEquals("光线特别好！", lines[2].text)
    }

    @Test
    fun splitScriptToLines_wrapsLongSentenceWithinWidth() {
        val lines = TeleprompterEngine.splitScriptToLines("一二三四五六七八九十一二三四五六七八九十", maxCharsPerLine = 10)
        assertEquals(2, lines.size)
        assertTrue(lines.all { it.text.length <= 10 })
    }

    @Test
    fun splitScriptToLines_minimumDurationAtLeast1200ms() {
        val lines = TeleprompterEngine.splitScriptToLines("嗨！走。")
        assertTrue(lines.all { it.estimatedDurationMs >= 1_200L })
    }

    @Test
    fun controller_adaptiveStartsSpeakingOnHighRms() {
        val c = TeleprompterController("第一句在这里，第二句在后面。")
        assertEquals(TeleprompterPaceState.READY, c.state.paceState)
        c.onAudioRms(0.08f, nowMs = 1_000L)
        assertEquals(TeleprompterPaceState.SPEAKING, c.state.paceState)
    }

    @Test
    fun controller_adaptivePausesAfterSilenceTimeout() {
        val c = TeleprompterController("第一句在这里，第二句在后面。")
        c.onAudioRms(0.08f, nowMs = 1_000L)
        c.onAudioRms(0.01f, nowMs = 1_300L)
        assertEquals(TeleprompterPaceState.SPEAKING, c.state.paceState)
        c.onAudioRms(0.01f, nowMs = 1_500L)
        assertEquals(TeleprompterPaceState.PAUSED, c.state.paceState)
    }

    @Test
    fun controller_adaptiveDoesNotAdvanceWhilePaused() {
        val c = TeleprompterController("第一句在这里，第二句在后面。")
        c.onAudioRms(0.08f, nowMs = 1_000L)
        c.tick(deltaMs = 300L, nowMs = 1_100L)
        val p1 = c.state.lineProgress
        assertTrue(p1 > 0f)
        c.onAudioRms(0.0f, nowMs = 2_000L)
        c.tick(deltaMs = 500L, nowMs = 2_500L)
        assertEquals(p1, c.state.lineProgress, 0.0001f)
    }

    @Test
    fun controller_advancesAcrossLinesAndFinishes() {
        val c = TeleprompterController("甲。乙。")
        c.setAdaptiveEnabled(false)
        c.tick(deltaMs = 1_300L, nowMs = 1_300L)
        assertEquals(1, c.state.activeIndex)
        c.tick(deltaMs = 1_300L, nowMs = 2_600L)
        assertEquals(TeleprompterPaceState.FINISHED, c.state.paceState)
        assertEquals(1f, c.state.lineProgress, 0.001f)
    }

    @Test
    fun controller_stepBackAndForwardClampToBounds() {
        val c = TeleprompterController("一，二，三。")
        c.stepBackLine()
        assertEquals(0, c.state.activeIndex)
        c.stepForwardLine()
        assertEquals(1, c.state.activeIndex)
        c.stepForwardLine()
        c.stepForwardLine()
        assertEquals(2, c.state.activeIndex)
        c.stepBackLine()
        assertEquals(1, c.state.activeIndex)
    }

    @Test
    fun controller_resetRestoresStart() {
        val c = TeleprompterController("一，二，三。")
        c.setAdaptiveEnabled(false)
        c.tick(deltaMs = 2_000L, nowMs = 2_000L)
        c.reset()
        assertEquals(0, c.state.activeIndex)
        assertEquals(0f, c.state.lineProgress, 0.0001f)
        assertEquals(TeleprompterPaceState.READY, c.state.paceState)
    }

    @Test
    fun controller_speedChangeRecalculatesDurations() {
        val c = TeleprompterController("今天我们来拍一条非常有趣的街头咖啡记录视频。")
        val slow = c.state.lines.first().estimatedDurationMs
        c.setSpeed(7.5f)
        val fast = c.state.lines.first().estimatedDurationMs
        assertTrue(fast <= slow)
    }

    @Test
    fun controller_steadyFallbackAllowsAdvanceWithoutMic() {
        val c = TeleprompterController("第一句在这里，第二句在后面。")
        c.setSteadyFallback(true, "录像共享占用中")
        assertTrue(c.state.usingSteadyFallback)
        c.tick(deltaMs = 400L, nowMs = 400L)
        assertTrue(c.state.lineProgress > 0f)
        c.setSteadyFallback(false)
        assertFalse(c.state.usingSteadyFallback)
    }

    @Test
    fun controller_placementToggleUpdatesState() {
        val c = TeleprompterController("测试")
        assertEquals(TeleprompterPlacement.EYE_LINE_TOP, c.state.placement)
        c.setPlacement(TeleprompterPlacement.FLOATING_COMPACT)
        assertEquals(TeleprompterPlacement.FLOATING_COMPACT, c.state.placement)
    }

    @Test
    fun controller_loadNewScriptResetsProgress() {
        val c = TeleprompterController("旧句子。")
        c.setAdaptiveEnabled(false)
        c.tick(deltaMs = 500L, nowMs = 500L)
        c.loadScript("新第一句，新第二句。")
        assertEquals(0, c.state.activeIndex)
        assertEquals(2, c.state.lines.size)
        assertEquals(0f, c.state.lineProgress, 0.0001f)
    }
}
