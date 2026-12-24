package com.cuelens.app.movement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraMovementEngineTest {

    @Test
    fun classifyStaticWhenLowMotion() {
        val type = CameraMovementEngine.classifyMovement(
            yawAbs = 0.02f,
            pitchAbs = 0.01f,
            rollAbs = 0.01f,
            linearAccelG = 0.01f,
            accelOnly = false
        )
        assertEquals(MovementType.STATIC, type)
    }

    @Test
    fun classifyPanWhenYawDominates() {
        val type = CameraMovementEngine.classifyMovement(
            yawAbs = 0.35f,
            pitchAbs = 0.05f,
            rollAbs = 0.02f,
            linearAccelG = 0.03f,
            accelOnly = false
        )
        assertEquals(MovementType.PAN, type)
    }

    @Test
    fun classifyTiltWhenPitchDominates() {
        val type = CameraMovementEngine.classifyMovement(
            yawAbs = 0.06f,
            pitchAbs = 0.28f,
            rollAbs = 0.01f,
            linearAccelG = 0.02f,
            accelOnly = false
        )
        assertEquals(MovementType.TILT, type)
    }

    @Test
    fun classifyOrbitWhenYawAndAccelBothPresent() {
        val type = CameraMovementEngine.classifyMovement(
            yawAbs = 0.32f,
            pitchAbs = 0.04f,
            rollAbs = 0.02f,
            linearAccelG = 0.14f,
            accelOnly = false
        )
        assertEquals(MovementType.ORBIT, type)
    }

    @Test
    fun classifyDollyWhenAccelDominates() {
        val type = CameraMovementEngine.classifyMovement(
            yawAbs = 0.04f,
            pitchAbs = 0.03f,
            rollAbs = 0.02f,
            linearAccelG = 0.18f,
            accelOnly = false
        )
        assertEquals(MovementType.DOLLY_WALK, type)
    }

    @Test
    fun smoothPanStaysInCorridorAndScoresHigh() {
        val engine = CameraMovementEngine()
        var last: MovementCoachState? = null
        for (i in 0 until 15) {
            last = engine.pushSample(
                MovementSample(
                    timeMs = 1000L + i * 100L,
                    yawRate = 0.33f,
                    pitchRate = 0.02f,
                    rollRate = 0.01f,
                    linearAccelG = 0.02f
                )
            )
        }
        assertNotNull(last)
        assertEquals(MovementType.PAN, last!!.detectedType)
        assertEquals(CorridorStatus.SMOOTH_IN_CORRIDOR, last.status)
        assertTrue("Expected high smoothness score, got ${last.smoothnessScore}", last.smoothnessScore >= 80)

        val summary = engine.buildSummary()
        assertNotNull(summary)
        assertEquals(MovementType.PAN, summary!!.dominantType)
        assertTrue(summary.summaryTag.contains("横摇"))
    }

    @Test
    fun jerkySpikeDetectedAndPenalized() {
        val engine = CameraMovementEngine()
        engine.pushSample(MovementSample(1000L, 0.05f, 0f, 0f, 0.01f))
        engine.pushSample(MovementSample(1100L, 0.05f, 0f, 0f, 0.01f))
        val spike = engine.pushSample(MovementSample(1180L, 1.25f, 0.2f, 0f, 0.35f))
        assertTrue(spike.isJerkySpike)
        assertEquals(CorridorStatus.JERKY, spike.status)
    }

    @Test
    fun tooFastMovementFlagsWarning() {
        val engine = CameraMovementEngine()
        var last: MovementCoachState? = null
        for (i in 0 until 12) {
            last = engine.pushSample(MovementSample(1000L + i * 100L, 0.85f, 0.02f, 0f, 0.02f))
        }
        assertEquals(CorridorStatus.TOO_FAST, last!!.status)
    }

    @Test
    fun accelFallbackSetsHonestFlag() {
        val engine = CameraMovementEngine()
        val state = engine.pushSample(
            MovementSample(1000L, 0f, 0f, 0f, 0.08f, estimatedFromAccelOnly = true)
        )
        assertTrue(state.estimatedFromAccelOnly)
        assertTrue(state.hintText.contains("加速度估算"))
    }

    @Test
    fun summaryNullWhenTooFewSamples() {
        val engine = CameraMovementEngine()
        for (i in 0 until 4) {
            engine.pushSample(MovementSample(1000L + i * 100L, 0.3f, 0f, 0f, 0.02f))
        }
        assertNull(engine.buildSummary())
    }

    @Test
    fun appendSummaryTagReplacesOldTagSafely() {
        val summary = MovementClipSummary(
            dominantType = MovementType.PAN,
            smoothnessScore = 88,
            inCorridorRatio = 0.9f,
            sampleCount = 12,
            summaryTag = "[运镜·横摇·丝滑88]"
        )
        val merged = CameraMovementEngine.appendSummaryTag("门口推镜 [运镜·静止·丝滑50]", summary)
        assertEquals("门口推镜 [运镜·横摇·丝滑88]", merged)
    }
}
