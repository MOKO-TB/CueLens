package com.cuelens.app

import com.cuelens.app.reframe.ReframeFocusSample
import com.cuelens.app.reframe.ReframeMode
import com.cuelens.app.reframe.SmartReframeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartReframeEngineTest {

    @Test
    fun smoothFocusTrack_emptyReturnsEmpty() {
        assertTrue(SmartReframeEngine.smoothFocusTrack(emptyList()).isEmpty())
    }

    @Test
    fun smoothFocusTrack_ignoresTinyJitterWithinDeadband() {
        val samples = listOf(
            ReframeFocusSample(0L, 0.50f),
            ReframeFocusSample(200L, 0.515f),
            ReframeFocusSample(400L, 0.49f)
        )
        val out = SmartReframeEngine.smoothFocusTrack(samples, deadband = 0.03f)
        assertTrue(out.all { it.centerXNorm == 0.50f })
    }

    @Test
    fun smoothFocusTrack_dampsLargeJumpSmoothly() {
        val samples = listOf(
            ReframeFocusSample(0L, 0.2f),
            ReframeFocusSample(200L, 0.8f)
        )
        val out = SmartReframeEngine.smoothFocusTrack(samples, alpha = 0.25f)
        assertTrue(out[1].centerXNorm > 0.2f && out[1].centerXNorm < 0.8f)
    }

    @Test
    fun smoothFocusTrack_ignoresLowConfidenceSamples() {
        val samples = listOf(
            ReframeFocusSample(0L, 0.4f, 1.0f),
            ReframeFocusSample(200L, 0.9f, 0.1f)
        )
        val out = SmartReframeEngine.smoothFocusTrack(samples)
        assertEquals(0.4f, out[1].centerXNorm, 0.001f)
    }

    @Test
    fun computeMaxHorizontalPan_zeroWhenTargetWiderOrEqual() {
        assertEquals(0f, SmartReframeEngine.computeMaxHorizontalPan(9f / 16f, 16f / 9f), 0.001f)
        assertEquals(0f, SmartReframeEngine.computeMaxHorizontalPan(1f, 1f), 0.001f)
    }

    @Test
    fun computeTranslateXForCenter_leftSubjectShiftsPositive() {
        val tx = SmartReframeEngine.computeTranslateXForCenter(0.25f, 16f / 9f, 9f / 16f)
        assertTrue(tx > 0f)
    }

    @Test
    fun computeTranslateXForCenter_rightSubjectShiftsNegative() {
        val tx = SmartReframeEngine.computeTranslateXForCenter(0.75f, 16f / 9f, 9f / 16f)
        assertTrue(tx < 0f)
    }

    @Test
    fun computeTranslateXForCenter_centerGivesZero() {
        val tx = SmartReframeEngine.computeTranslateXForCenter(0.5f, 16f / 9f, 9f / 16f)
        assertEquals(0f, tx, 0.001f)
    }

    @Test
    fun buildClipPlan_respectsManualModes() {
        val samples = listOf(ReframeFocusSample(0L, 0.2f))
        val c = SmartReframeEngine.buildClipPlan(1L, samples, ReframeMode.CENTER)
        val l = SmartReframeEngine.buildClipPlan(1L, samples, ReframeMode.LEFT_THIRD)
        val r = SmartReframeEngine.buildClipPlan(1L, samples, ReframeMode.RIGHT_THIRD)
        assertEquals(0.5f, c.averageCenterX, 0.001f)
        assertEquals(0.33f, l.averageCenterX, 0.001f)
        assertEquals(0.67f, r.averageCenterX, 0.001f)
    }

    @Test
    fun buildClipPlan_autoSubjectUsesSmoothedSamples() {
        val samples = listOf(
            ReframeFocusSample(0L, 0.72f),
            ReframeFocusSample(300L, 0.74f)
        )
        val plan = SmartReframeEngine.buildClipPlan(5L, samples, ReframeMode.AUTO_SUBJECT)
        assertTrue(plan.averageCenterX > 0.65f)
        assertTrue(plan.summary.contains("偏右"))
    }

    @Test
    fun computeSubjectCenterXFromLuma_detectsRightSideSubjectAndFlatFallback() {
        val w = 24
        val h = 16
        val flat = IntArray(w * h) { 100 }
        assertEquals(0.5f, SmartReframeEngine.computeSubjectCenterXFromLuma(flat, w, h), 0.001f)

        val rightBox = IntArray(w * h) { 20 }
        for (y in 4 until 12) {
            for (x in 15 until 22) {
                rightBox[y * w + x] = 240
            }
        }
        val cx = SmartReframeEngine.computeSubjectCenterXFromLuma(rightBox, w, h)
        assertTrue(cx > 0.62f)
    }
}
