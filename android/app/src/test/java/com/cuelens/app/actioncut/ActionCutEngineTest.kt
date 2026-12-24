package com.cuelens.app.actioncut

import com.cuelens.app.data.ClipEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionCutEngineTest {

    private fun clip(
        id: Long,
        order: Int,
        durationMs: Long = 3500L,
        voiceNote: String = "",
        shotType: String = "MEDIUM",
        stabilityScore: Int = 80,
        userLocked: Boolean = false,
        includeInEdit: Boolean = true,
        speed: Float = 1.0f
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/c$id.mp4",
        durationMs = durationMs,
        shotType = shotType,
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = stabilityScore,
        engineTag = "test",
        timelineOrder = order,
        voiceNote = voiceNote,
        userLocked = userLocked,
        includeInEdit = includeInEdit,
        speed = speed
    )

    @Test
    fun matchesConsecutiveSameDirectionPansAndSuggestsTrim() {
        val clips = listOf(
            clip(1, 0, voiceNote = "进门 [运镜·横摇·丝滑86]", stabilityScore = 76),
            clip(2, 1, voiceNote = "过道 [运镜·横摇·丝滑82]", stabilityScore = 74)
        )
        val report = ActionCutEngine.analyze(clips)
        assertEquals(1, report.pairs.size)
        val p = report.pairs.first()
        assertTrue(p.isSmoothMatch)
        assertEquals(MotionDirection.PAN_HORIZONTAL, p.fromDirection)
        assertEquals(MotionDirection.PAN_HORIZONTAL, p.toDirection)
        assertTrue(p.canAutoTrimFrom)
        assertTrue(p.canAutoTrimTo)
        assertNotNull(p.suggestedFromTrimEndMs)
        assertNotNull(p.suggestedToTrimStartMs)
    }

    @Test
    fun protectsUserLockedClipFromAutoTrim() {
        val clips = listOf(
            clip(1, 0, voiceNote = "[运镜·横摇·丝滑85]", userLocked = true),
            clip(2, 1, voiceNote = "[运镜·横摇·丝滑85]", userLocked = false)
        )
        val report = ActionCutEngine.analyze(clips)
        val p = report.pairs.first()
        assertFalse(p.canAutoTrimFrom)
        assertTrue(p.canAutoTrimTo)
    }

    @Test
    fun suggestsReorderWhenSameMotionDirectionSeparated() {
        val clips = listOf(
            clip(1, 0, voiceNote = "[运镜·横摇·丝滑85]"),
            clip(2, 1, voiceNote = "[运镜·静止·丝滑95]", stabilityScore = 96),
            clip(3, 2, voiceNote = "[运镜·横摇·丝滑84]")
        )
        val report = ActionCutEngine.analyze(clips)
        assertTrue(report.reorderSuggestions.isNotEmpty())
        assertEquals(3L, report.reorderSuggestions.first().clipId)
    }

    @Test
    fun computeSadEnergyReturnsZeroForIdenticalFramesAndPositiveForDifference() {
        val a = ByteArray(16) { 100 }
        val b = ByteArray(16) { 100 }
        val c = ByteArray(16) { 148.toByte() }
        assertEquals(0f, ActionCutEngine.computeSadEnergy(a, b), 0.001f)
        assertTrue(ActionCutEngine.computeSadEnergy(a, c) > 0.9f)
    }

    @Test
    fun needsAtLeastTwoIncludedClips() {
        val report = ActionCutEngine.analyze(listOf(clip(1, 0), clip(2, 1, includeInEdit = false)))
        assertTrue(report.pairs.isEmpty())
    }
}
