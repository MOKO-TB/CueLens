package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.filterQuoteLines
import com.cuelens.app.quote.replacementPreview
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementDraft
import org.junit.Assert.*
import org.junit.Test

class QuoteFocusTest {
    private val main = ClipEntity(
        id = 1, projectId = 8, filePath = "main.mp4", durationMs = 10_000,
        includeInEdit = true, timelineOrder = 3, shotType = "MEDIUM",
        sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "test"
    )
    private val supplement = main.copy(id = 2, filePath = "other.mp4", timelineOrder = 0)
    private val draft = PictureReplacementDraft(
        projectId = 8, mainClipId = 1, supplementClipId = 2,
        targetStartMs = 3000, targetEndMs = 5000, sourceStartMs = 500, sourceEndMs = 4000,
        fitMode = PictureFitMode.CROP
    )
    private val lines = QuotePictureEngine.buildLines(listOf(main), listOf(
        SubtitleCueEntity(10, 8, 1, 300, 1500, "窗边可以自习", "Window seat"),
        SubtitleCueEntity(11, 8, 1, 1600, 2500, "没有插座", "No outlet"),
        SubtitleCueEntity(12, 8, 1, 2600, 3600, "窗边可以自习", "Window seat")
    ))

    @Test fun bilingualSearchKeepsDuplicateLocationsInOrder() {
        assertEquals(listOf(10L, 12L), filterQuoteLines(lines, "  自习  WINDOW  ").map { it.cueId })
        assertEquals(listOf(11L), filterQuoteLines(lines, "插座").map { it.cueId })
        assertTrue(filterQuoteLines(lines, "窗边 插座").isEmpty())
        assertSame(lines, filterQuoteLines(lines, "  "))
    }

    @Test fun previewUsesOneMainTrackAndKeepsSourceUntouched() {
        val result = requireNotNull(replacementPreview(main, supplement, draft))
        assertEquals(2000L, result.mainClip!!.trimStartMs)
        assertEquals(6000L, result.mainClip!!.trimEndMs)
        assertEquals(1000L, result.globalOutputStartMs)
        assertEquals(3000L, result.globalOutputEndMs)
        assertEquals(500L, result.effectiveSourceStartMs)
        assertEquals(2500L, result.effectiveSourceEndMs)
        assertEquals(PictureFitMode.CROP, result.supplementFitMode)
        assertFalse(result.supplementClip!!.includeInEdit)
        assertTrue(supplement.includeInEdit)
        assertEquals(0L, main.trimStartMs)
        assertFalse(result.isExportable)
    }

    @Test fun fastMainUsesPlaybackSecondsAndUnscaledSupplement() {
        val result = requireNotNull(replacementPreview(main.copy(speed = 2f), supplement, draft))
        assertEquals(1000L, result.mainClip!!.trimStartMs)
        assertEquals(7000L, result.mainClip!!.trimEndMs)
        assertEquals(1000L, result.globalOutputStartMs)
        assertEquals(2000L, result.globalOutputEndMs)
        assertEquals(1500L, result.effectiveSourceEndMs)
    }

    @Test fun contextIsBoundedByCurrentTrim() {
        val result = requireNotNull(replacementPreview(
            main.copy(trimStartMs = 2900, trimEndMs = 5000), supplement, draft
        ))
        assertEquals(100L, result.globalOutputStartMs)
        assertEquals(2100L, result.globalOutputEndMs)
        assertEquals(5000L, result.mainClip!!.trimEndMs)
    }

    @Test fun clippedSeekAndRedactionUseDifferentOrigins() {
        val result = requireNotNull(replacementPreview(main, supplement, draft))
        assertEquals(0L, result.playbackOffsetMs(1000))
        assertEquals(500L, result.supplementSourceMs(1000))
        assertEquals(900L, result.playbackOffsetMs(1900))
        assertEquals(1400L, result.supplementSourceMs(1900))
        assertEquals(1999L, result.playbackOffsetMs(3000))
        assertEquals(2499L, result.supplementSourceMs(3000))
    }

    @Test fun invalidMappingNeverFallsBackToShowingUnchangedFootage() {
        assertNull(replacementPreview(main.copy(userLocked = true), supplement, draft))
        assertNull(replacementPreview(main.copy(trimStartMs = 3100), supplement, draft))
        assertNull(replacementPreview(main, supplement.copy(projectId = 9), draft))
        assertNull(replacementPreview(main, supplement.copy(filePath = main.filePath), draft))
        assertNull(replacementPreview(main, supplement, draft.copy(sourceEndMs = 1000)))
    }
}
