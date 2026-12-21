package com.cuelens.app

import com.cuelens.app.audio.AmbienceBedSynth
import com.cuelens.app.audio.AmbienceBedType
import com.cuelens.app.branding.ExportBrandingBuilder
import com.cuelens.app.cover.CoverAspectPreset
import com.cuelens.app.cover.CoverLayoutStyle
import com.cuelens.app.cover.CoverSpecPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Wave2FeaturesTest {

    @Test
    fun coverSpecPlanner_normalizesBlankTitle() {
        val spec = CoverSpecPlanner.normalize("   ", "小巷咖啡", "", CoverLayoutStyle.MAGAZINE, CoverAspectPreset.PORTRAIT_3_4)
        assertEquals("未命名随拍", spec.title)
        assertEquals("CUELENS", spec.tagText)
    }

    @Test
    fun coverSpecPlanner_centerCropRectFitsTargetAspect() {
        val rect = CoverSpecPlanner.computeCenterCropRect(1920, 1080, 1080, 1440)
        assertTrue(rect[0] > 0 && rect[2] < 1920)
        assertEquals(0, rect[1])
        assertEquals(1080, rect[3])
    }

    @Test
    fun exportBrandingBuilder_buildsVerifiedSummary() {
        val s = ExportBrandingBuilder.buildSummary(
            projectTitle = "周末老街",
            verifiedLocation = "南门",
            dateLabel = "2026-12-21",
            includedClipCount = 6,
            totalDurationMs = 32_500L
        )
        assertEquals("周末老街", s.introTitle)
        assertTrue(s.introMeta.contains("南门"))
        assertTrue(s.outroStatsLine.contains("6 镜"))
        assertTrue(s.outroStatsLine.contains("32.5s"))
    }

    @Test
    fun ambienceBed_recommendsByTemplate() {
        assertEquals(AmbienceBedType.WARM_CAFE, AmbienceBedSynth.recommendForTemplate("FOOD_EXPLORE"))
        assertEquals(AmbienceBedType.CITY_AMBIENCE, AmbienceBedSynth.recommendForTemplate("CITY_TRAVEL"))
        assertEquals(AmbienceBedType.SOFT_WIND, AmbienceBedSynth.recommendForTemplate("CAMPUS_EVENT"))
    }

    @Test
    fun ambienceBed_offReturnsEmpty() {
        assertEquals(0, AmbienceBedSynth.synthesizePcm(6_000L, AmbienceBedType.OFF).size)
    }

    @Test
    fun ambienceBed_writeWavCreatesValidFile() {
        val tmp = File.createTempFile("ambience_test_", ".wav")
        try {
            AmbienceBedSynth.writeWavFile(tmp, 6_000L, AmbienceBedType.LIGHT_RAIN)
            val bytes = tmp.readBytes()
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
            assertTrue(bytes.size > 44 + 100_000)
        } finally {
            tmp.delete()
        }
    }
}
