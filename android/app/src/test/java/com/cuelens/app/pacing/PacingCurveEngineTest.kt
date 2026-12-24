package com.cuelens.app.pacing

import com.cuelens.app.data.ClipEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PacingCurveEngineTest {

    private fun makeClip(
        id: Long,
        order: Int,
        durationMs: Long,
        waveformJson: String = "",
        speed: Float = 1.0f,
        shotType: String = "WIDE",
        userLocked: Boolean = false,
        includeInEdit: Boolean = true,
        stabilityScore: Int = 90,
        voiceNote: String = ""
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/clip_$id.mp4",
        durationMs = durationMs,
        shotType = shotType,
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = stabilityScore,
        engineTag = "test",
        timelineOrder = order,
        includeInEdit = includeInEdit,
        waveformJson = waveformJson,
        speed = speed,
        userLocked = userLocked,
        voiceNote = voiceNote
    )

    @Test
    fun emptyClipsReturnsEmptyReport() {
        val report = PacingCurveEngine.analyze(emptyList())
        assertTrue(report.points.isEmpty())
        assertTrue(report.valleys.isEmpty())
        assertEquals(0, report.rhythmScore)
    }

    @Test
    fun parseWaveformHandlesValidAndInvalidJson() {
        val ok = PacingCurveEngine.parseWaveform("[0.1, 0.5, 1.4, -0.2]")
        assertEquals(4, ok.size)
        assertEquals(1.0f, ok[2], 0.001f)
        assertEquals(0.0f, ok[3], 0.001f)

        assertEquals(0, PacingCurveEngine.parseWaveform("").size)
        assertEquals(0, PacingCurveEngine.parseWaveform("not-json").size)
    }

    @Test
    fun detectsSluggishValleyAndSuggestsSpeedUp() {
        val clips = listOf(
            makeClip(1, 0, 2000L, "[0.9,0.85,0.8]", speed = 1.2f, shotType = "TRACKING", stabilityScore = 60, voiceNote = "开场快切"),
            makeClip(2, 1, 8000L, "[0.05,0.04,0.06,0.05]", speed = 1.0f, shotType = "DETAIL", stabilityScore = 98, voiceNote = "安静空镜"),
            makeClip(3, 2, 2000L, "[0.88,0.92]", speed = 1.2f, shotType = "TRACKING", stabilityScore = 65, voiceNote = "结尾爆点")
        )
        val report = PacingCurveEngine.analyze(clips)
        assertTrue("Expected at least 1 valley", report.valleys.isNotEmpty())
        val valley = report.valleys.first()
        assertEquals(2L, valley.clipId)
        assertEquals(PacingFixAction.SPEED_UP_125, valley.suggestedAction)
    }

    @Test
    fun lockedValleyOnlySuggestsJump() {
        val clips = listOf(
            makeClip(1, 0, 2000L, "[0.9,0.9]", shotType = "TRACKING", stabilityScore = 60),
            makeClip(2, 1, 8000L, "[0.05,0.05,0.05]", shotType = "DETAIL", stabilityScore = 98, userLocked = true),
            makeClip(3, 2, 2000L, "[0.9,0.9]", shotType = "TRACKING", stabilityScore = 60)
        )
        val report = PacingCurveEngine.analyze(clips)
        val lockedValley = report.valleys.firstOrNull { it.clipId == 2L }
        assertTrue(lockedValley != null)
        assertEquals(PacingFixAction.JUMP_TO_CLIP, lockedValley!!.suggestedAction)
        assertTrue(lockedValley.isUserLocked)
    }

    @Test
    fun detectsHighEnergyPeakAndExcludesSkippedClips() {
        val clips = listOf(
            makeClip(1, 0, 1500L, "[0.95,0.95]", speed = 1.5f, shotType = "TRACKING", stabilityScore = 50),
            makeClip(2, 1, 1500L, "[0.95,0.95]", speed = 1.5f, shotType = "TRACKING", stabilityScore = 50),
            makeClip(3, 2, 1500L, "[0.95,0.95]", speed = 1.5f, shotType = "TRACKING", stabilityScore = 50),
            makeClip(4, 3, 10000L, "[0.01,0.01]", includeInEdit = false)
        )
        val report = PacingCurveEngine.analyze(clips)
        // Each 1500ms clip plays at 1.5x -> 1000ms effective duration (total 3000ms), clip 4 excluded.
        assertEquals(3000L, report.totalDurationMs)
        assertTrue("Expected rhythm score > 60, got ${report.rhythmScore}", report.rhythmScore > 60)
    }
}
