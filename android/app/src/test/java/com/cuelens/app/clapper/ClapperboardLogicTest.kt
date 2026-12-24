package com.cuelens.app.clapper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClapperboardLogicTest {

    @Test
    fun formatsTimecodeAndSlateTagCorrectly() {
        assertEquals("00:01:05.23", ClapperboardLogic.formatTimecode(65_230L))
        assertEquals("S03-T02", ClapperboardLogic.formatSlateCode(3, 2))
        assertEquals("[场记板·S03-T02]", ClapperboardLogic.formatNoteTag(3, 2))
    }

    @Test
    fun clampsOutOfRangeSlateNumbers() {
        assertEquals("S01-T99", ClapperboardLogic.formatSlateCode(0, 150))
    }

    @Test
    fun synthesizesNonSilentDecayingClapPcm() {
        val pcm = ClapperboardLogic.synthesizeClapPcm(120)
        assertTrue(pcm.size >= 4000)
        val peak = pcm.maxOf { kotlin.math.abs(it.toInt()) }
        val tailAvg = pcm.takeLast(500).map { kotlin.math.abs(it.toInt()) }.average()
        assertTrue("Expected audible peak > 8000, got $peak", peak > 8000)
        assertTrue("Expected tail decay < peak/5, tail=$tailAvg, peak=$peak", tailAvg < peak / 5.0)
    }
}
