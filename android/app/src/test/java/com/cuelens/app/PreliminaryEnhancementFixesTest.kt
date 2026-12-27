package com.cuelens.app

import com.cuelens.app.audio.VoiceRecognitionEngine
import com.cuelens.app.audio.VoiceRecognitionPolicy
import com.cuelens.app.cloud.DemoMuxerLifecycle
import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.cloud.OtioProjectExporter
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.edge.ShotGapEngine
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreliminaryEnhancementFixesTest {

    private fun slot(
        id: Long,
        order: Int,
        type: ShotType,
        completed: Boolean = false
    ) = ShotSlotEntity(
        id = id,
        projectId = 1L,
        orderIndex = order,
        title = "槽位$id",
        shotType = type.name,
        guidance = "补拍指引$id",
        isCompleted = completed
    )

    private fun clip(
        id: Long,
        slotId: Long? = null,
        type: ShotType,
        sharpness: Int = 88,
        exposure: Int = 86,
        stability: Int = 86,
        userShotType: String? = null,
        userQualityLabel: String? = null
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        slotId = slotId,
        filePath = "/tmp/fix_$id.mp4",
        durationMs = 4_000L,
        shotType = type.name,
        sharpnessScore = sharpness,
        exposureScore = exposure,
        stabilityScore = stability,
        engineTag = "test",
        userShotType = userShotType,
        userQualityLabel = userQualityLabel
    )

    @Test
    fun `voice fallback policy keeps system result and falls back once on error timeout or blank`() {
        val ok = VoiceRecognitionPolicy.decide(
            systemAvailable = true,
            systemText = "这家咖啡很香"
        )
        assertFalse(ok.useEdgeOffline)
        assertEquals(VoiceRecognitionEngine.SYSTEM, ok.engine)
        assertEquals("系统识别", ok.engine.displayName)

        listOf(
            VoiceRecognitionPolicy.decide(systemAvailable = false),
            VoiceRecognitionPolicy.decide(systemAvailable = true, systemError = 7),
            VoiceRecognitionPolicy.decide(systemAvailable = true, timedOut = true),
            VoiceRecognitionPolicy.decide(systemAvailable = true, systemText = "   ")
        ).forEach { decision ->
            assertTrue(decision.useEdgeOffline)
            assertEquals(VoiceRecognitionEngine.EDGE_OFFLINE, decision.engine)
            assertEquals("端侧离线", decision.engine.displayName)
            assertTrue(decision.reason.isNotBlank())
        }
    }

    @Test
    fun `demo muxer lifecycle starts only once even if format callback repeats`() {
        val lifecycle = DemoMuxerLifecycle()
        assertFalse(lifecycle.isStarted)
        assertFalse(lifecycle.attachTrack(-1))
        assertTrue(lifecycle.attachTrack(0))
        assertTrue(lifecycle.isStarted)
        assertEquals(0, lifecycle.currentTrackIndex)
        // 重复的 output format 回调不得再次 start Muxer。
        assertFalse(lifecycle.attachTrack(0))
        assertFalse(lifecycle.attachTrack(1))
        assertEquals(0, lifecycle.currentTrackIndex)
    }

    @Test
    fun `corrected quality label directly changes live gap radar coverage`() {
        val slots = listOf(
            slot(10L, 0, ShotType.WIDE, completed = true),
            slot(11L, 1, ShotType.CLOSE_UP, completed = false)
        )
        val demoted = clip(100L, slotId = 10L, type = ShotType.WIDE, userQualityLabel = QualityLabel.NEEDS_RETAKE.name)
        val promoted = clip(
            101L,
            slotId = 11L,
            type = ShotType.CLOSE_UP,
            sharpness = 12,
            exposure = 10,
            stability = 15,
            userQualityLabel = QualityLabel.GOOD.name
        )
        val state = ShotGapEngine.evaluate(slots, listOf(promoted, demoted), null)
        assertEquals(1, state.completedSlots)
        assertEquals(50, state.completionPercent)
        assertEquals("槽位10", state.nextSuggestedSlotTitle)
        assertEquals(ShotType.WIDE, state.nextSuggestedType)
        assertNotNull(state.qualityAlert)
        assertTrue(state.qualityAlert!!.contains("建议补拍"))
    }

    @Test
    fun `corrected shot type moves coverage and good label suppresses stale quality alert`() {
        val slots = listOf(
            slot(20L, 0, ShotType.MEDIUM, completed = true),
            slot(21L, 1, ShotType.CLOSE_UP, completed = false)
        )
        // 自动判为 MEDIUM 且低分，但用户纠正为 CLOSE_UP 且画质可用：覆盖槽位 21 且不再告警。
        val corrected = clip(
            200L,
            slotId = null,
            type = ShotType.MEDIUM,
            sharpness = 15,
            exposure = 20,
            stability = 18,
            userShotType = ShotType.CLOSE_UP.name,
            userQualityLabel = QualityLabel.GOOD.name
        )
        val state = ShotGapEngine.evaluate(slots, listOf(corrected), null)
        assertEquals(1, state.completedSlots)
        assertEquals(50, state.completionPercent)
        assertEquals("槽位20", state.nextSuggestedSlotTitle)
        assertEquals(ShotType.MEDIUM, state.nextSuggestedType)
        assertEquals(null, state.qualityAlert)
    }

    @Test
    fun `demo seed completes keyless offline plan and clearly marked report`() {
        val seed = DemoProjectFactory.buildSeed(7L, now = 1_700_000_000_000L)
        val plan = NarrativePlannerClient.buildOfflineRulePlan(
            project = seed.project,
            clips = seed.clips,
            editInstruction = "口播精剪+双语字幕+动效音效"
        )
        assertTrue(plan.isOfflineFallback)
        assertTrue(plan.engineLabel.contains("端侧"))
        assertTrue(plan.beats.isNotEmpty())
        assertTrue(plan.facts.isNotEmpty())

        val slots = seed.slots.mapIndexed { idx, s -> s.copy(id = 100L + idx) }
        val clips = seed.clips.mapIndexed { idx, c ->
            c.copy(id = 200L + idx, slotId = 100L + seed.clipSlotIndices[idx])
        }
        val report = PostShootGapReportBuilder.build(
            projectId = 7L,
            projectTitle = seed.project.title,
            slots = slots,
            clips = clips,
            isDemoData = true
        )
        assertTrue(report.isDemoData)
        assertEquals(6, report.totalSlots)
        assertEquals(5, report.coveredSlots)
        assertEquals(83, report.completionPercent)
        assertEquals(1, report.missingItems.size)
        assertTrue(report.missingItems.single().title.contains("插座"))
        assertTrue(report.calibrationNote.contains("本机"))

        val otio = OtioProjectExporter.buildOtioJsonString(
            project = seed.project,
            clips = clips,
            motions = emptyList(),
            subtitleCues = emptyList()
        )
        val root = JSONObject(otio)
        assertTrue(root.getString("name").contains("演示数据"))
        assertTrue(root.getJSONObject("metadata").getBoolean("isDemoData"))
        val tracks = root.getJSONObject("tracks").getJSONArray("children")
        val videoTrack = tracks.getJSONObject(0)
        assertEquals(5, videoTrack.getJSONArray("children").length())
    }
}
