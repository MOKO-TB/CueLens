package com.cuelens.app

import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.cloud.RightsReceiptBuilder
import com.cuelens.app.cloud.TelemetryCsvExporter
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.CueRepository
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.edge.MemoryClusterEngine
import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.SharingScope
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CueLensV08FeaturesTest {

    @Test
    fun `memory cluster engine discovers clusters and locates matched subtitle moment`() {
        val clips = listOf(
            ClipEntity(
                id = 1L, projectId = 1L, filePath = "/tmp/1.mp4", durationMs = 6000L,
                shotType = ShotType.CLOSE_UP.name, sharpnessScore = 88, exposureScore = 86, stabilityScore = 90,
                engineTag = "test", voiceNote = "这家咖啡馆拿铁32元", visualTags = "暖调美食"
            ),
            ClipEntity(
                id = 2L, projectId = 1L, filePath = "/tmp/2.mp4", durationMs = 5000L,
                shotType = ShotType.MEDIUM.name, sharpnessScore = 84, exposureScore = 80, stabilityScore = 82,
                engineTag = "test", voiceNote = "蛋糕口感也不错", visualTags = "暖调美食"
            ),
            ClipEntity(
                id = 3L, projectId = 1L, filePath = "/tmp/3.mp4", durationMs = 7000L,
                shotType = ShotType.WIDE.name, sharpnessScore = 90, exposureScore = 85, stabilityScore = 88,
                engineTag = "test", voiceNote = "第一次登台演出好紧张", visualTags = "夜景霓虹"
            )
        )
        val clusters = MemoryClusterEngine.discoverMemoryClusters(clips)
        assertTrue(clusters.isNotEmpty())

        val diary = MemoryClusterEngine.buildCustomThemeDiary("第一次登台", clips)
        assertNotNull(diary)
        assertTrue(3L in diary!!.clipIds)

        val cues = listOf(
            SubtitleCueEntity(id = 1L, projectId = 1L, clipId = 3L, startMs = 2400L, endMs = 4200L, textZh = "这是我第一次登台演出")
        )
        val matchedMs = MemoryClusterEngine.estimateMatchedMomentMs("第一次登台", clips[2], cues)
        assertEquals(2400L, matchedMs)
    }

    @Test
    fun `rights receipt tracks media sources, bgm copyright and stylized AI disclosure`() {
        val project = ProjectEntity(
            id = 1L,
            title = "周末探店",
            templateName = "FOOD_EXPLORE",
            userIntent = "记录体验",
            bgmTrack = BgmTrack.CAFE_LOFI.name,
            sharingScope = SharingScope.PUBLIC.name,
            blurPasserbyFaces = true
        )
        val clips = listOf(
            ClipEntity(
                id = 1L, projectId = 1L, filePath = "/tmp/a.mp4", durationMs = 4000L,
                shotType = ShotType.WIDE.name, sharpnessScore = 80, exposureScore = 80, stabilityScore = 80,
                engineTag = "test", mediaSourceType = "CAMERA_VIDEO", isAiStylized = false
            ),
            ClipEntity(
                id = 2L, projectId = 1L, filePath = "/tmp/b.mp4", durationMs = 3500L,
                shotType = ShotType.CLOSE_UP.name, sharpnessScore = 90, exposureScore = 88, stabilityScore = 95,
                engineTag = "test", mediaSourceType = "PHOTO_MOTION", isAiStylized = false
            ),
            ClipEntity(
                id = 3L, projectId = 1L, filePath = "/tmp/c.mp4", durationMs = 3200L,
                shotType = ShotType.TRANSITION.name, sharpnessScore = 90, exposureScore = 88, stabilityScore = 96,
                engineTag = "test", mediaSourceType = "AI_STYLIZED", isAiStylized = true
            )
        )
        val facts = listOf(
            FactCheckEntity(id = 1L, projectId = 1L, category = "PRICE", label = "菜单", valueText = "38元", verified = true)
        )
        val receipt = RightsReceiptBuilder.buildReceipt(
            project = project, clips = clips, facts = facts,
            motions = emptyList(), sfx = emptyList(), cues = emptyList(), aiDisclosureEnabled = true
        )
        assertEquals(1, receipt.originalClipCount)
        assertEquals(1, receipt.photoMotionCount)
        assertEquals(1, receipt.aiStylizedCount)
        assertTrue(receipt.bgmLicenseNote.contains("无版权"))
        assertTrue(receipt.aiModifications.any { it.contains("风格化") })

        val text = RightsReceiptBuilder.formatShareableDisclosureText(receipt)
        assertTrue(text.contains("公开发布"))
        assertTrue(text.contains("1/1"))
    }

    @Test
    fun `telemetry evaluation summary computes waste interception and voice retention`() {
        val projects = listOf(
            ProjectEntity(id = 1L, title = "P1", templateName = "CUSTOM", userIntent = "T", createdAt = 1000L, firstExportedAt = 46_000L)
        )
        val clips = listOf(
            ClipEntity(id = 1L, projectId = 1L, filePath = "/tmp/1.mp4", durationMs = 3000L, shotType = "TALKING", sharpnessScore = 85, exposureScore = 80, stabilityScore = 88, engineTag = "t", voiceNote = "口感很赞", includeInEdit = true),
            ClipEntity(id = 2L, projectId = 1L, filePath = "/tmp/2.mp4", durationMs = 3000L, shotType = "WIDE", sharpnessScore = 25, exposureScore = 80, stabilityScore = 30, engineTag = "t", includeInEdit = false)
        )
        val records = listOf(
            TelemetryRecordEntity(id = 1L, projectId = 1L, taskType = "AGENT", engineLabel = "t", rawVideoBytes = 10_000_000L, cloudPayloadBytes = 40_000L, edgeLatencyMs = 120L, cloudLatencyMs = 800L, toolStepsCount = 4)
        )
        val summary = TelemetryCsvExporter.computeEvaluationSummary(projects, clips, records)
        assertEquals(45L, summary.totalCreationSec)
        assertEquals(1, summary.interceptedLowQualityCount)
        assertEquals(50f, summary.wasteRatePercent, 0.1f)
        assertEquals(100f, summary.voiceRetainedPercent, 0.1f)
        assertTrue(summary.avgBandwidthSavedPercent > 99f)
    }

    @Test
    fun `telemetry evaluation summary does not fabricate savings when no records exist`() {
        // 回归：旧实现对空遥测记录返回 99.9% 的「带宽节省」，与数据诚实口径冲突；无记录时应为 0 且不输出虚构 CSV 行。
        val summary = TelemetryCsvExporter.computeEvaluationSummary(
            projects = emptyList(),
            allClips = emptyList(),
            records = emptyList()
        )
        assertEquals(0f, summary.avgBandwidthSavedPercent, 0.0001f)
        assertEquals(0L, summary.p50EdgeMs)
        assertEquals(0L, summary.p95EdgeMs)
        assertEquals(1, TelemetryCsvExporter.buildCsv(emptyList()).trim().lines().size)
    }

    @Test
    fun `visual OCR fact parser extracts storefront and menu facts with VISUAL_OCR source`() {
        val raw = """
            ```json
            [
              {"clipId": 5, "category": "PLACE", "label": "门头招牌", "value": "南山手冲咖啡"},
              {"clipId": 5, "category": "PRICE", "label": "菜单标价", "value": "¥36"}
            ]
            ```
        """.trimIndent()
        val parsed = NarrativePlannerClient.parseVisualOcrFactsJson(raw)
        assertEquals(2, parsed.size)
        assertEquals(FactCategory.PLACE, parsed[0].category)
        assertEquals("VISUAL_OCR", parsed[0].sourceType)
        assertEquals("¥36", parsed[1].extractedValue)
    }

    @Test
    fun `sharing scope and snapshot round trip behave deterministically`() {
        assertTrue(SharingScope.PUBLIC.forceBlurPasserby)
        assertTrue(SharingScope.PUBLIC.forceAiDisclosure)
        assertTrue(SharingScope.PUBLIC.requireFactGate)
        assertFalse(SharingScope.PRIVATE.forceBlurPasserby)
        assertFalse(SharingScope.PRIVATE.requireFactGate)
        assertEquals(4, AudiencePreset.entries.size)

        val snaps = listOf(
            ClipEditSnapshot(
                clipId = 12L, timelineOrder = 1, includeInEdit = true,
                trimStartMs = 200L, trimEndMs = 3400L, selectionReason = "高光",
                subtitleDraft = "很好喝", subtitleEn = "Delicious",
                speed = 1.5f, transitionType = "FLASH_WHITE", volumeGain = 0.7f
            )
        )
        val encoded = CueRepository.encodeSnapshotsJson(snaps)
        val decoded = CueRepository.decodeSnapshotsJson(encoded)
        assertEquals(1, decoded.size)
        assertEquals(1.5f, decoded[0].speed, 0.01f)
        assertEquals("FLASH_WHITE", decoded[0].transitionType)
        assertEquals(0.7f, decoded[0].volumeGain, 0.01f)
    }
}
