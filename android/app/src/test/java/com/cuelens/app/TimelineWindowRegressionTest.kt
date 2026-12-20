package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineWindowRegressionTest {

    private fun makeClip(
        id: Long,
        durationMs: Long,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1.0f
    ): ClipEntity {
        return ClipEntity(
            id = id,
            projectId = 1L,
            filePath = "/tmp/clip_$id.mp4",
            durationMs = durationMs,
            shotType = "MEDIUM",
            sharpnessScore = 80,
            exposureScore = 80,
            stabilityScore = 85,
            engineTag = "TEST",
            trimStartMs = trimStartMs,
            trimEndMs = trimEndMs,
            speed = speed
        )
    }

    @Test
    fun buildTimelineSegmentWindows_handlesZeroNegativeAndCorruptTrimsSafely() {
        val clips = listOf(
            makeClip(id = 1L, durationMs = 0L, trimStartMs = 100L, trimEndMs = 0L, speed = 1.0f),
            makeClip(id = 2L, durationMs = -200L, trimStartMs = 900L, trimEndMs = 200L, speed = 0.1f),
            makeClip(id = 3L, durationMs = 4000L, trimStartMs = 3800L, trimEndMs = 1200L, speed = 5.0f),
            makeClip(id = 4L, durationMs = 3000L, trimStartMs = 500L, trimEndMs = 9999L, speed = 1.5f)
        )

        val windows = buildTimelineSegmentWindows(clips)
        assertEquals(4, windows.size)

        var expectedCursor = 0L
        windows.forEachIndexed { idx, w ->
            assertEquals(idx, w.index)
            assertTrue("sourceStartMs=${w.sourceStartMs} should be >= 0", w.sourceStartMs >= 0L)
            assertTrue(
                "sourceEndMs=${w.sourceEndMs} should be >= sourceStartMs=${w.sourceStartMs}",
                w.sourceEndMs >= w.sourceStartMs
            )
            assertTrue("speed=${w.speed} clamped to [0.5, 2.0]", w.speed in 0.5f..2.0f)
            assertEquals(expectedCursor, w.globalStartMs)
            assertTrue("playbackDurationMs should be >= 300ms", w.playbackDurationMs >= 300L)
            assertTrue(w.globalEndMs > w.globalStartMs)
            expectedCursor = w.globalEndMs
        }
    }

    @Test
    fun buildTimelineSegmentWindows_normalClipsAlignAccurately() {
        val clips = listOf(
            makeClip(id = 10L, durationMs = 5000L, trimStartMs = 1000L, trimEndMs = 3000L, speed = 1.0f),
            makeClip(id = 11L, durationMs = 6000L, trimStartMs = 0L, trimEndMs = 4000L, speed = 2.0f)
        )

        val windows = buildTimelineSegmentWindows(clips)
        assertEquals(2, windows.size)
        assertEquals(0L, windows[0].globalStartMs)
        assertEquals(2000L, windows[0].globalEndMs)
        assertEquals(2000L, windows[1].globalStartMs)
        assertEquals(4000L, windows[1].globalEndMs)
    }
}
