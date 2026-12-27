package com.cuelens.app

import com.cuelens.app.cloud.ReadingLine
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.replace.*
import org.junit.Assert.*
import org.junit.Test

class ReadingSourcesTest {
    private val clip = ClipEntity(
        id = 7, projectId = 1, filePath = "main.mp4", durationMs = 12000, trimStartMs = 2000, speed = 2f,
        shotType = "", sharpnessScore = 0, exposureScore = 0, stabilityScore = 0, engineTag = ""
    )
    private val window = QuotePictureEngine.timelineWindows(listOf(clip)).single()
    private val line = ReadingLine(7, 1, 0, 500, 4500, "同一句", "")
    private fun swap(start: Long, end: Long, id: Long = 9) = ResolvedPictureReplacement(
        association = PictureReplacementAssociation("s$id", 1, 7, 2000 + start * 2, 2000 + end * 2,
            id, 800, 800 + end - start),
        status = ReplacementStatus.VALID, mainSpeed = 2f,
        mainGlobalStartMs = 0, mainGlobalEndMs = 5000,
        globalOutputStartMs = start, globalOutputEndMs = end,
        effectiveSourceStartMs = 800, effectiveSourceEndMs = 800 + end - start
    )

    @Test fun multipleInsertsInReverseOrderPartitionTheWholeSentence() {
        val spans = line.pictureSources(window, listOf(swap(3000, 4000, 10), swap(1000, 2000)), true).spans
        assertEquals(listOf(7L, 9L, 7L, 10L, 7L), spans.map { it.clipId })
        assertEquals(listOf(3000L, 800L, 6000L, 800L, 10000L), spans.map { it.sourceStartMs })
        assertEquals(4000L, spans.sumOf { it.endMs - it.startMs })
        assertTrue(spans.zipWithNext().all { (a, b) -> a.endMs == b.startMs })
    }

    @Test fun partialSourceStartsAtNonzeroOffset() {
        val span = line.copy(endMs = 1900).pictureSources(window, listOf(swap(200, 2000)), true).spans.single()
        assertEquals(1100L, span.sourceStartMs)
        assertEquals(2500L, span.sourceEndMs)
    }

    @Test fun touchingIntervalsDoNotOverlap() {
        val spans = line.pictureSources(window, listOf(swap(0, 500), swap(4500, 5000)), true).spans
        assertFalse(spans.single().supplement)
    }

    @Test fun sameTextDifferentTimeAndProjectNeverBindsByText() {
        val r = swap(600, 1900)
        val other = r.copy(association = r.association.copy(projectId = 2))
        assertFalse(line.pictureSources(window, listOf(other), true).spans.single().supplement)
        assertFalse(line.copy(startMs = 2000).pictureSources(window, listOf(r), true).spans.single().supplement)
    }

    @Test fun unresolvedPrivacyAndOverlapsBlockJump() {
        val pending = swap(1000, 2000).copy(redactionVerified = false)
        assertTrue(line.pictureSources(window, listOf(pending), true).spans.isEmpty())
        assertTrue(line.pictureSources(window, listOf(swap(500, 1500), swap(1000, 1800)), true).spans.isEmpty())
    }

    @Test fun invalidMappingHasWarningAndDoesNotClaimSupplement() {
        val result = line.pictureSources(window, listOf(swap(500, 3000).copy(status = ReplacementStatus.INVALID)), true)
        assertNotNull(result.warning)
        assertFalse(result.spans.single().supplement)
    }

    @Test fun trimOrSpeedChangeInvalidatesOldMapping() {
        val r = swap(500, 3000)
        assertTrue(line.pictureSources(window, listOf(r.copy(mainSpeed = 1f)), true).spans.isEmpty())
        assertTrue(line.pictureSources(window.copy(globalStartMs = 900), listOf(r), true).spans.isEmpty())
    }

    @Test fun hiddenBurnedPortionExcludedButExternalSubtitleStillHasSource() {
        val hidden = line.copy(hiddenMs = 4000)
        assertTrue(hidden.pictureSources(window, emptyList(), true).spans.isEmpty())
        assertEquals(500L, hidden.pictureSources(window, emptyList(), false).spans.single().startMs)
    }
}
