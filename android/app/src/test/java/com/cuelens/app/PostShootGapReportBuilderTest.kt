package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.edge.ShotGapEngine
import com.cuelens.app.model.FeedbackCalibrationStore
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PostShootGapReportBuilderTest {

    private fun slot(id: Long, order: Int, type: ShotType) = ShotSlotEntity(
        id = id,
        projectId = 1L,
        orderIndex = order,
        title = "槽位$id",
        shotType = type.name,
        guidance = "补拍指引$id"
    )

    private fun clip(
        id: Long,
        slotId: Long?,
        type: ShotType,
        sharpness: Int = 88,
        userShotType: String? = null,
        userQualityLabel: String? = null
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        slotId = slotId,
        filePath = "/tmp/test_$id.mp4",
        durationMs = 4_000L,
        shotType = type.name,
        sharpnessScore = sharpness,
        exposureScore = 85,
        stabilityScore = 86,
        engineTag = "test",
        userShotType = userShotType,
        userQualityLabel = userQualityLabel
    )

    @Test
    fun `report lists covered low quality and missing slots with actionable advice`() {
        val slots = listOf(slot(10L, 0, ShotType.WIDE), slot(11L, 1, ShotType.CLOSE_UP), slot(12L, 2, ShotType.TALKING))
        val clips = listOf(
            clip(100L, 10L, ShotType.WIDE),
            clip(101L, 11L, ShotType.CLOSE_UP, sharpness = 20)
        )
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, clips)

        assertEquals(3, report.totalSlots)
        assertEquals(1, report.coveredSlots)
        assertEquals(33, report.completionPercent)
        assertEquals(
            SlotGapStatus.COVERED,
            report.items.first { it.slotId == 10L }.status
        )
        assertEquals(
            SlotGapStatus.LOW_QUALITY,
            report.items.first { it.slotId == 11L }.status
        )
        val talking = report.items.first { it.slotId == 12L }
        assertEquals(SlotGapStatus.MISSING, talking.status)
        assertTrue(talking.advice.contains("补录"))
        assertTrue(report.missingItems.all { it.slotId != 10L })
    }

    @Test
    fun `calibration reorders suggestions and radar next slot`() {
        val slots = listOf(slot(10L, 0, ShotType.WIDE), slot(11L, 1, ShotType.CLOSE_UP))
        val calibration = FeedbackCalibrationStore().apply {
            markHint(ShotType.WIDE, useful = false)
            markHint(ShotType.CLOSE_UP, useful = true)
        }
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, emptyList(), calibration)
        assertEquals(11L, report.items.first().slotId)
        assertTrue(report.calibrationNote.contains("已按你的标签纠正"))

        val radar = ShotGapEngine.evaluate(slots, emptyList(), null, calibration)
        assertEquals("槽位11", radar.nextSuggestedSlotTitle)
    }

    @Test
    fun `user corrected labels override automatic type and quality`() {
        val slots = listOf(slot(10L, 0, ShotType.WIDE), slot(11L, 1, ShotType.CLOSE_UP))
        val clips = listOf(
            clip(100L, null, ShotType.WIDE, sharpness = 10, userShotType = ShotType.CLOSE_UP.name, userQualityLabel = QualityLabel.GOOD.name),
            clip(101L, 10L, ShotType.WIDE, sharpness = 95, userQualityLabel = QualityLabel.NEEDS_RETAKE.name)
        )
        val report = PostShootGapReportBuilder.build(1L, "测试项目", slots, clips)
        assertEquals(SlotGapStatus.COVERED, report.items.first { it.slotId == 11L }.status)
        assertEquals(SlotGapStatus.LOW_QUALITY, report.items.first { it.slotId == 10L }.status)
    }
}
