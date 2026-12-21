package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.preset.RecipePreset
import com.cuelens.app.preset.RecipePresetCodec
import com.cuelens.app.stats.ShootingStatsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave4FeaturesTest {

    @Test
    fun recipePresetCodec_roundTripsList() {
        val src = listOf(
            RecipePreset("p1", "夜景电影", "NIGHT_TEAL", "MINIMAL_WHITE", "NONE", "LANDSCAPE_16_9", "CITY_AMBIENCE", false, 123L)
        )
        val decoded = RecipePresetCodec.decodeList(RecipePresetCodec.encodeList(src))
        assertEquals(1, decoded.size)
        assertEquals("夜景电影", decoded[0].name)
        assertEquals("CITY_AMBIENCE", decoded[0].ambienceType)
        assertEquals(false, decoded[0].progressBarEnabled)
    }

    @Test
    fun recipePresetCodec_handlesEmptyOrInvalidJson() {
        assertTrue(RecipePresetCodec.decodeList("").isEmpty())
        assertTrue(RecipePresetCodec.decodeList("not-json").isEmpty())
    }

    @Test
    fun shootingStats_emptyInputsReturnZeros() {
        val report = ShootingStatsEngine.compute(emptyList(), emptyList())
        assertEquals(0, report.totalProjects)
        assertEquals(0, report.completionRatePercent)
        assertEquals(0, report.keepRatePercent)
        assertTrue(report.topShotTypes.isEmpty())
    }

    @Test
    fun shootingStats_calculatesRatesAndTopShotTypes() {
        val projects = listOf(
            ProjectEntity(id = 1L, title = "A", templateName = "STREET", userIntent = "", lastExportPath = "a.mp4"),
            ProjectEntity(id = 2L, title = "B", templateName = "CAFE", userIntent = "")
        )
        val clips = listOf(
            ClipEntity(id = 1L, projectId = 1L, filePath = "1.mp4", durationMs = 30_000L, shotType = "WIDE", sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "T", includeInEdit = true),
            ClipEntity(id = 2L, projectId = 1L, filePath = "2.mp4", durationMs = 30_000L, shotType = "WIDE", sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "T", includeInEdit = true),
            ClipEntity(id = 3L, projectId = 2L, filePath = "3.mp4", durationMs = 60_000L, shotType = "CLOSE_UP", sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "T", includeInEdit = false)
        )
        val report = ShootingStatsEngine.compute(projects, clips)
        assertEquals(2, report.totalProjects)
        assertEquals(1, report.exportedProjects)
        assertEquals(50, report.completionRatePercent)
        assertEquals(67, report.keepRatePercent)
        assertEquals(2.0f, report.totalFootageMinutes, 0.01f)
        assertEquals("WIDE", report.topShotTypes.first().shotType)
    }
}
