package com.cuelens.app

import com.cuelens.app.cloud.*
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import org.junit.Assert.*
import org.junit.Test

class SubtitleReadingTest {
    private val clip = ClipEntity(
        id = 7, projectId = 1, filePath = "clip.mp4", durationMs = 6000,
        shotType = "", sharpnessScore = 0, exposureScore = 0, stabilityScore = 0, engineTag = ""
    )
    private fun cue(start: Long, end: Long, text: String = "原句") =
        SubtitleCueEntity(projectId = 1, clipId = 7, startMs = start, endMs = end, textZh = text)

    @Test fun trimmedFastClipAndFollowingDraftShareGlobalTime() {
        val clips = listOf(
            clip.copy(id = 9, timelineOrder = 3, speed = .5f, subtitleDraft = "下一段"),
            clip.copy(id = 8, timelineOrder = 2, includeInEdit = false, subtitleDraft = "不应出现"),
            clip.copy(trimStartMs = 1000, trimEndMs = 5500, speed = 1.5f)
        )
        val cues = listOf(cue(2500, 6500))
        val srt = SubtitleExporter.generateSrt(clips, cues)
        assertTrue(srt.contains("00:00:01,000 --> 00:00:03,000"))
        assertTrue(srt.contains("00:00:03,000 --> 00:00:15,000"))
        assertFalse(srt.contains("不应出现"))
        val ass = SubtitleExporter.generateAss(clips, subtitleCues = cues)
        assertTrue(ass.contains("0:00:01.00,0:00:03.00"))
        assertTrue(ass.contains("0:00:03.00,0:00:15.00"))
    }

    @Test fun emptyClipAdvancesClockWithoutBlankSubtitle() {
        val clips = listOf(clip.copy(speed = 2f), clip.copy(id = 8, subtitleEn = "Next"))
        val lines = readingTimeline(clips, emptyList())
        assertEquals(listOf(ReadingRisk.EMPTY), lines.first().checkReading(true, 6, 15).risks)
        assertTrue(SubtitleExporter.generateSrt(clips).startsWith("1\n00:00:03,000 --> 00:00:09,000\nNext"))
    }

    @Test fun allTimedCuesOutsideTrimDoNotReviveDraft() {
        val clips = listOf(clip.copy(trimStartMs = 2000, trimEndMs = 5000, subtitleDraft = "旧草稿"))
        val cues = listOf(cue(50, 2000), cue(5000, 6000))
        assertTrue(readingTimeline(clips, cues).single().empty)
        assertTrue(SubtitleExporter.generateSrt(clips, cues).isBlank())
    }

    @Test fun nestedOverlapsUseEarliestVisibleCueAndSortedEditorIndex() {
        val lines = readingTimeline(listOf(clip), listOf(cue(3000, 5000), cue(0, 4000),
            cue(1000, 2000), cue(0, 500, " ")))
        assertEquals(listOf(0, 2, 3), lines.map { it.cueIndex })
        assertEquals(0L, lines[1].checkReading(true, 6, 15).visibleMs)
        assertEquals(1000L, lines[2].checkReading(true, 6, 15).visibleMs)
        assertEquals(2000L, lines[2].checkReading(false, 6, 15).visibleMs)
        assertTrue(ReadingRisk.OVERLAP in lines[2].checkReading(true, 6, 15).risks)
    }

    @Test fun noTruncationWarningForExternalFilesAndFullTextPreserved() {
        val en = "W".repeat(45)
        val zh = "字".repeat(24) + "不含运费"
        val clips = listOf(clip.copy(subtitleDraft = zh, subtitleEn = en))
        val line = readingTimeline(clips, emptyList()).single()
        assertTrue(ReadingRisk.SHORTENED in line.checkReading(true, 6, 15).risks)
        assertFalse(ReadingRisk.SHORTENED in line.checkReading(false, 6, 15).risks)
        assertTrue(SubtitleExporter.generateSrt(clips).contains(zh))
        assertTrue(SubtitleExporter.generateAss(clips).contains(en))
    }

    @Test fun truncationCannotSplitAnEmojiAtTheLimit() {
        val prefix = "字".repeat(23)
        assertEquals(prefix + "…", BurnText.displayed(prefix + "😀好", BurnText.ZH_LIMIT))
        assertEquals(prefix + "好", BurnText.displayed(prefix + "好", BurnText.ZH_LIMIT))
    }

    @Test fun readingSpeedUsesLongerLanguageExcludingWhitespace() {
        val line = readingTimeline(listOf(clip), listOf(cue(0, 1000, "一 二 三 四 五 六")
            .copy(textEn = "123456789012345"))).single()
        assertEquals(1000L, line.checkReading(true, 6, 15).suggestedMs)
        assertTrue(line.checkReading(true, 6, 15).risks.isEmpty())
        assertEquals(listOf(ReadingRisk.FAST), line.checkReading(true, 4, 12).risks)
    }

    @Test fun replacementCautionOnlyForBurnedClipDraft() {
        val line = readingTimeline(listOf(clip.copy(subtitleDraft = "示例")), emptyList()).single()
        assertEquals(listOf(ReadingRisk.REPLACEMENT), line.checkReading(true, 6, 15, true).risks)
        assertTrue(line.checkReading(false, 6, 15, true).risks.isEmpty())
        assertTrue(line.copy(cueIndex = 1).checkReading(true, 6, 15, true).risks.isEmpty())
    }

    @Test fun splitKeepsBothLanguagesAndOriginalBoundary() {
        val original = cue(500, 3500, "窗边安静，但没有插座").copy(id = 42, textEn = "Quiet here but no outlet")
        val (left, right) = requireNotNull(splitReadingCue(original))
        assertEquals("窗边安静，", left.textZh)
        assertEquals("但没有插座", right.textZh)
        assertEquals(original.textEn, left.textEn + " " + right.textEn)
        assertEquals(2000L, right.startMs)
        assertEquals(left.endMs, right.startMs)
        assertEquals(0L, right.id)
        assertEquals(42L, left.id)
    }

    @Test fun splitDoesNotDuplicateASingleCharacterOrBisectEmoji() {
        assertNull(splitReadingCue(cue(0, 3000, "好")))
        assertNull(splitReadingCue(cue(0, 3000, "😀")))
        assertNull(splitReadingCue(cue(0, 900, "很短")))
        val (a, b) = requireNotNull(splitReadingCue(cue(0, 2000, "😀呀")))
        assertEquals("😀", a.textZh)
        assertEquals("呀", b.textZh)
    }

    @Test fun pixelWidthOnlyAffectsBurnedCaptions() {
        val line = readingTimeline(listOf(clip.copy(subtitleEn = "W".repeat(32))), emptyList()).single()
        assertEquals(listOf(ReadingRisk.TOO_WIDE), line.checkReading(true, 6, 15, tooWide = true).risks)
        assertTrue(line.checkReading(false, 6, 15, tooWide = true).risks.isEmpty())
    }

    @Test fun preferPunctuationToSplittingANegationOrDecimal() {
        val cue = cue(0, 2900, "窗边这排座位光线很舒服，安静又适合自习，但我这桌没看到插座。")
            .copy(textEn = "Great light, but no outlet at my table.")
        val (left, right) = requireNotNull(splitReadingCue(cue))
        assertEquals("Great light,", left.textEn)
        assertEquals("but no outlet at my table.", right.textEn)
        val price = requireNotNull(splitReadingCue(cue.copy(textEn = "Price 12.50 today")))
        assertTrue("12.50" in price.first.textEn || "12.50" in price.second.textEn)
    }

    @Test fun excludedClipsProduceNoReviewRows() {
        assertTrue(readingTimeline(listOf(clip.copy(includeInEdit = false)), listOf(cue(0, 1000))).isEmpty())
    }
}
