package com.cuelens.app.qa

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrePublishQaEngineTest {

    private fun project(ratio: String = "ORIGINAL") = ProjectEntity(
        id = 1L,
        title = "测试工程",
        templateName = "CUSTOM",
        userIntent = "测试",
        aspectRatio = ratio
    )

    private fun clip(
        id: Long,
        durationMs: Long = 3000L,
        volumeGain: Float = 1.0f,
        sensitiveScanJson: String = "{\"ok\":true}",
        shotType: String = "MEDIUM",
        isAiStylized: Boolean = false
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/c$id.mp4",
        durationMs = durationMs,
        shotType = shotType,
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        volumeGain = volumeGain,
        sensitiveScanJson = sensitiveScanJson,
        isAiStylized = isAiStylized
    )

    @Test
    fun allGreenWhenTimelineCleanAndVerified() {
        val report = PrePublishQaEngine.evaluate(
            project = project("ORIGINAL"),
            clips = listOf(clip(1), clip(2)),
            facts = listOf(FactCheckEntity(id = 1, projectId = 1, category = "店名", label = "名称", valueText = "老街咖啡", verified = true)),
            sensitiveRedactionEnabled = true,
            aiDisclosureEnabled = true,
            reframeModeName = "AUTO_SUBJECT"
        )
        assertEquals(QaStatus.PASS, report.overallStatus)
        assertEquals(6, report.passCount)
        assertEquals(0, report.blockCount)
    }

    @Test
    fun blocksOnEmptyTimelineOrUnresolvedFactConflict() {
        val empty = PrePublishQaEngine.evaluate(project(), emptyList(), emptyList(), true, true)
        assertEquals(QaStatus.BLOCK, empty.overallStatus)

        val conflict = PrePublishQaEngine.evaluate(
            project = project(),
            clips = listOf(clip(1)),
            facts = listOf(
                FactCheckEntity(
                    id = 1,
                    projectId = 1,
                    category = "价格",
                    label = "人均",
                    valueText = "58元",
                    conflictState = "CONFLICT",
                    sourceClipId = 1L
                )
            ),
            sensitiveRedactionEnabled = true,
            aiDisclosureEnabled = true
        )
        assertEquals(QaStatus.BLOCK, conflict.overallStatus)
        val factItem = conflict.items.first { it.id == "fact_conflict" }
        assertEquals(1L, factItem.targetClipId)
    }

    @Test
    fun warnsOnShortClipLoudGainUnscannedAndPortraitCenterCrop() {
        val report = PrePublishQaEngine.evaluate(
            project = project("RATIO_9_16"),
            clips = listOf(clip(1, durationMs = 500L, volumeGain = 1.9f, sensitiveScanJson = "", shotType = "WIDE", isAiStylized = true)),
            facts = emptyList(),
            sensitiveRedactionEnabled = true,
            aiDisclosureEnabled = false,
            reframeModeName = "CENTER"
        )
        assertEquals(QaStatus.WARN, report.overallStatus)
        assertTrue(report.warnCount >= 4)
    }
}
