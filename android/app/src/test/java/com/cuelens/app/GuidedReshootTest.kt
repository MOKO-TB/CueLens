package com.cuelens.app

import com.cuelens.app.camera.RecordingQualityTracker
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import com.cuelens.app.reshoot.GuidedReshoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuidedReshootTest {
    private val task = GuidedReshoot(
        projectId = 1, slotId = 2, title = "窗边", shotType = ShotType.MEDIUM,
        guidance = "窗边座位", previousId = 10, nextId = 11, replaceId = 11, candidateId = 20
    )

    private fun clip(id: Long, included: Boolean = true, locked: Boolean = false) = ClipEntity(
        id = id, projectId = 1, filePath = "clip-$id.mp4", durationMs = 3000,
        shotType = ShotType.MEDIUM.name, engineTag = "test", sharpnessScore = 80,
        exposureScore = 80, stabilityScore = 80, includeInEdit = included, userLocked = locked
    )

    @Test
    fun insertionAndReplacementUseDifferentNeighborPreviews() {
        val clips = listOf(clip(10), clip(11), clip(12), clip(20, included = false))
        assertEquals(listOf(10L, 20L, 11L), task.preview(clips, false).map { it.id })
        assertEquals(listOf(10L, 20L, 12L), task.preview(clips, true).map { it.id })
        assertEquals(1, task.position(clips, false))
        assertEquals(1, task.position(clips, true))
    }

    @Test
    fun staleInsertionAndLockedReplacementDoNotChangeTimeline() {
        val clips = listOf(clip(10), clip(12), clip(11, locked = true), clip(20, included = false))
        assertNull(task.position(clips, false))
        assertNull(task.position(clips, true))
        assertEquals(listOf(20L), task.preview(clips, false).map { it.id })
    }

    @Test
    fun aLateShakeDoesNotEraseEarlierStableFramesOrExtendThroughAStaleFrame() {
        val tracker = RecordingQualityTracker()
        val stable = FrameMetrics(70, 80, 90, ShotType.MEDIUM, 4f)
        for (index in 0..12) tracker.sample(index * 250L, stable.copy())
        tracker.sample(3_250L, stable.copy(stabilityScore = 10))
        val recovered = stable.copy()
        tracker.sample(3_500L, recovered)
        tracker.sample(8_000L, recovered)
        assertEquals(3_000L, tracker.longestStableMs)
        assertEquals(90, tracker.representativeFrame()?.stabilityScore)
    }
}
