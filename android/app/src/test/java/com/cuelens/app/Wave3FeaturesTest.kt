package com.cuelens.app

import com.cuelens.app.camera.CheckSeverity
import com.cuelens.app.camera.ExposureMonitorEngine
import com.cuelens.app.camera.FalseColorZone
import com.cuelens.app.camera.PreRollCheckEngine
import com.cuelens.app.timelapse.CaptureTimelapseMode
import com.cuelens.app.timelapse.TimelapseCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave3FeaturesTest {

    @Test
    fun exposureMonitor_classifiesZonesAccurately() {
        assertEquals(FalseColorZone.CRUSHED_BLACK, ExposureMonitorEngine.classifyLuma(10))
        assertEquals(FalseColorZone.SKIN_SAFE, ExposureMonitorEngine.classifyLuma(150))
        assertEquals(FalseColorZone.CLIPPED_WHITE, ExposureMonitorEngine.classifyLuma(248))
    }

    @Test
    fun exposureMonitor_detectsOverexposedHistogram() {
        val bins = List(16) { i -> if (i >= 14) 50f else 1f }
        val stats = ExposureMonitorEngine.analyzeHistogram(bins)
        assertTrue(stats.highlightClipRatio > 0.5f)
        assertTrue(stats.advice.contains("高光"))
    }

    @Test
    fun preRollCheck_healthyDevicePasses() {
        val r = PreRollCheckEngine.evaluate(80, 0, 12.0f, 65, 85)
        assertEquals(CheckSeverity.PASS, r.overallSeverity)
    }

    @Test
    fun preRollCheck_lowBatteryOrHotTriggersCritical() {
        assertEquals(CheckSeverity.CRITICAL, PreRollCheckEngine.evaluate(8, 0, 10f, 60, 80).overallSeverity)
        assertEquals(CheckSeverity.CRITICAL, PreRollCheckEngine.evaluate(80, 3, 10f, 60, 80).overallSeverity)
        assertEquals(CheckSeverity.CRITICAL, PreRollCheckEngine.evaluate(80, 0, 0.4f, 60, 80).overallSeverity)
    }

    @Test
    fun timelapseCalculator_estimatesAndGatesInterval() {
        assertEquals(1_000L, TimelapseCalculator.estimateOutputDurationMs(24, 24))
        assertFalse(TimelapseCalculator.shouldCaptureNextFrame(CaptureTimelapseMode.STOP_MOTION, 0L, 5_000L))
        assertTrue(TimelapseCalculator.shouldCaptureNextFrame(CaptureTimelapseMode.HYPERLAPSE_1S, 1_000L, 2_100L))
        assertFalse(TimelapseCalculator.shouldCaptureNextFrame(CaptureTimelapseMode.HYPERLAPSE_3S, 1_000L, 2_500L))
    }
}
