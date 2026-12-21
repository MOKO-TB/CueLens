package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.jumpcut.JumpCutConfig
import com.cuelens.app.jumpcut.JumpCutEngine
import com.cuelens.app.model.PauseInterval
import com.cuelens.app.travelogue.TravelogueEngineInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JumpCutEngineTest {

    private fun clip(id: Long, dur: Long = 10_000L, locked: Boolean = false, src: String = "CAMERA_VIDEO") = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "c_$id.mp4",
        durationMs = dur,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "TEST",
        userLocked = locked,
        mediaSourceType = src
    )

    @Test
    fun computeKeepSegments_noPausesKeepsWholeRange() {
        val segs = JumpCutEngine.computeKeepSegments(0L, 8_000L, emptyList())
        assertEquals(1, segs.size)
        assertEquals(0L, segs[0].startMs)
        assertEquals(8_000L, segs[0].endMs)
    }

    @Test
    fun computeKeepSegments_ignoresShortPausesBelowThreshold() {
        val pauses = listOf(PauseInterval(2_000L, 2_400L, 400L))
        val segs = JumpCutEngine.computeKeepSegments(0L, 8_000L, pauses, JumpCutConfig(minSilenceMs = 600L))
        assertEquals(1, segs.size)
    }

    @Test
    fun computeKeepSegments_splitsAroundLongSilenceWithPadding() {
        val pauses = listOf(PauseInterval(3_000L, 5_000L, 2_000L))
        val segs = JumpCutEngine.computeKeepSegments(0L, 8_000L, pauses, JumpCutConfig(minSilenceMs = 600L, paddingMs = 120L))
        assertEquals(2, segs.size)
        assertEquals(3_120L, segs[0].endMs)
        assertEquals(4_880L, segs[1].startMs)
    }

    @Test
    fun planForClip_protectsUserLockedClip() {
        val c = clip(1, locked = true)
        val pauses = listOf(PauseInterval(2_000L, 5_000L, 3_000L))
        val plan = JumpCutEngine.planForClip(c, pauses)
        assertTrue(plan.skippedLocked)
        assertFalse(plan.hasChanges)
        assertEquals(0L, plan.estimatedSavedMs)
    }

    @Test
    fun planForClip_skipsRouteInterstitial() {
        val c = clip(1, src = TravelogueEngineInfo.MEDIA_SOURCE_TYPE)
        val pauses = listOf(PauseInterval(1_000L, 4_000L, 3_000L))
        val plan = JumpCutEngine.planForClip(c, pauses)
        assertFalse(plan.hasChanges)
    }

    @Test
    fun planForClip_reportsSavedDurationForLongPause() {
        val c = clip(1, dur = 10_000L)
        val pauses = listOf(PauseInterval(3_000L, 5_000L, 2_000L))
        val plan = JumpCutEngine.planForClip(c, pauses)
        assertTrue(plan.hasChanges)
        assertEquals(1, plan.removedPauseCount)
        assertTrue(plan.estimatedSavedMs >= 1_700L)
    }

    @Test
    fun summarize_countsAffectedAndLocked() {
        val p1 = JumpCutEngine.planForClip(clip(1), listOf(PauseInterval(2_000L, 4_000L, 2_000L)))
        val p2 = JumpCutEngine.planForClip(clip(2, locked = true), listOf(PauseInterval(2_000L, 4_000L, 2_000L)))
        val summary = JumpCutEngine.summarize(listOf(p1, p2))
        assertEquals(1, summary.affectedClipCount)
        assertEquals(1, summary.lockedSkippedCount)
        assertTrue(summary.totalSavedMs > 0L)
    }

    @Test
    fun buildAppliedClips_splitsInternalSilenceIntoUpdateAndInsert() {
        val c = clip(10, dur = 10_000L)
        val plan = JumpCutEngine.planForClip(c, listOf(PauseInterval(3_000L, 5_000L, 2_000L)))
        val (updates, inserts) = JumpCutEngine.buildAppliedClips(listOf(c), mapOf(10L to plan))
        assertEquals(1, updates.size)
        assertEquals(1, inserts.size)
        assertEquals(0L, inserts[0].id)
        assertTrue(updates[0].selectionReason.startsWith(JumpCutEngine.REASON_PREFIX))
        assertTrue(inserts[0].selectionReason.startsWith(JumpCutEngine.REASON_PREFIX))
    }

    @Test
    fun buildAppliedClips_preservesOrderForUntouchedClips() {
        val c1 = clip(1).copy(timelineOrder = 0)
        val c2 = clip(2).copy(timelineOrder = 1)
        val (updates, inserts) = JumpCutEngine.buildAppliedClips(listOf(c1, c2), emptyMap())
        assertEquals(2, updates.size)
        assertTrue(inserts.isEmpty())
        assertEquals(listOf(0, 1), updates.map { it.timelineOrder })
    }

    @Test
    fun computeKeepSegments_tinyDurationReturnsSingleSegment() {
        val segs = JumpCutEngine.computeKeepSegments(0L, 300L, listOf(PauseInterval(0L, 300L, 300L)))
        assertEquals(1, segs.size)
    }
}
