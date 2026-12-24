package com.cuelens.app.camera

import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LightRadarEngineTest {

    private fun metrics(hist: List<Float>) = FrameMetrics(
        sharpnessScore = 80,
        exposureScore = 70,
        stabilityScore = 85,
        inferredShotType = ShotType.MEDIUM,
        inferenceTimeMs = 1f,
        engineTag = "test",
        lumaHistogram = hist
    )

    @Test
    fun detectsGoldenHourWithBalancedHistogram() {
        val balanced = List(16) { if (it in 5..10) 0.14f else 0.02f }
        val r = LightRadarEngine.evaluate(hourOfDay = 17, metrics = metrics(balanced))
        assertEquals(LightPhase.GOLDEN_HOUR, r.phase)
        assertFalse(r.backlitRisk)
        assertTrue(r.standingAdvice.contains("暖光"))
    }

    @Test
    fun detectsBacklitRiskOnHighContrastHistogram() {
        val harsh = List(16) { idx ->
            when (idx) {
                0 -> 0.40f
                15 -> 0.35f
                else -> 0.02f
            }
        }
        val r = LightRadarEngine.evaluate(hourOfDay = 12, metrics = metrics(harsh))
        assertEquals(LightPhase.MIDDAY_HARSH, r.phase)
        assertTrue(r.backlitRisk)
        assertTrue(r.standingAdvice.contains("逆光"))
    }

    @Test
    fun detectsBlueHourAndNightLow() {
        val balanced = List(16) { 0.0625f }
        assertEquals(LightPhase.BLUE_HOUR, LightRadarEngine.evaluate(19, metrics(balanced)).phase)
        assertEquals(LightPhase.NIGHT_LOW, LightRadarEngine.evaluate(23, metrics(balanced)).phase)
    }
}
