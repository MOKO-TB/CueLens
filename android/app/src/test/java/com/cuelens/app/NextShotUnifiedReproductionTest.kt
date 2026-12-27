package com.cuelens.app

import com.cuelens.app.capture.CaptureJournalStore
import com.cuelens.app.capture.CaptureSessionEngine
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.EditCommitOrchestrator
import com.cuelens.app.data.EditCommitOrchestrator.CaptureProbeResult
import com.cuelens.app.data.EditCommitOrchestrator.CaptureSaveOutcome
import com.cuelens.app.data.EditCommitOrchestrator.CaptureSaveRequest
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edit.PendingSuggestionStore
import com.cuelens.app.edit.TranscriptionSuggestionCue
import com.cuelens.app.edit.UserEditFenceStore
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.edge.ShotGapEngine
import com.cuelens.app.fact.FactManualGuardStore
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType
import com.cuelens.app.reshoot.PendingReshootStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 02 · 统一下一镜判断的「修复前复现」用例（先红后绿）。
 *
 * 这些用例只调用 v0.17.0 + 任务卡 01 已存在的公开入口，用于证明以下问题在修复前真实存在：
 * 1) 中景素材加上口述（自动听写 / 录制保存）会被改写成 TALKING，实际景别丢失；
 * 2) 中景 + 口述的素材无法作为口述目标的候选；
 * 3) 旧版仅靠景别自动关联的素材在报告里被当成「已有可用镜头」，没有候选/待确认语义；
 * 4) 「景别不符但画质良好」与「画质偏低」共用同一句文案，用户无法区分该检查目标还是该补拍；
 * 5) 全部目标已有素材时没有明确进入「可选补拍」。
 */
class NextShotUnifiedReproductionTest {

    private fun slot(
        id: Long,
        order: Int,
        type: ShotType,
        title: String = "槽位$id"
    ) = ShotSlotEntity(
        id = id,
        projectId = 1L,
        orderIndex = order,
        title = title,
        shotType = type.name,
        guidance = "引导$id"
    )

    private fun clip(
        id: Long,
        type: ShotType,
        slotId: Long? = null,
        sharpness: Int = 88,
        stability: Int = 86,
        exposure: Int = 85,
        voiceNote: String = "",
        userShotType: String? = null,
        userQualityLabel: String? = null,
        includeInEdit: Boolean = true
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        slotId = slotId,
        filePath = "/tmp/repro_$id.mp4",
        durationMs = 4_000L,
        shotType = type.name,
        sharpnessScore = sharpness,
        exposureScore = exposure,
        stabilityScore = stability,
        engineTag = "test",
        voiceNote = voiceNote,
        capturedAt = 1_000L + id,
        timelineOrder = id.toInt(),
        includeInEdit = includeInEdit,
        trimStartMs = 0L,
        trimEndMs = 4_000L,
        userShotType = userShotType,
        userQualityLabel = userQualityLabel
    )

    // 1) 中景 + 自动听写：实际景别必须保留为中景，口述只作为叙事用途。

    @Test
    fun `auto transcription on medium clip keeps observed shot size`() = runBlocking {
        val store = InMemoryEditCommitStore()
        store.seedProject(testProject(1L))
        store.seedSlot(testSlot(2L, 1L, orderIndex = 1, shotType = ShotType.TALKING))
        store.seedClip(testClip(11L, 1L, filePath = "/tmp/repro_11.mp4", shotType = ShotType.MEDIUM, timelineOrder = 0))
        val kv = InMemoryKeyValueStore()
        val fence = UserEditFenceStore(kv)
        val token = fence.beginAnalysisTask(1L, 11L)
        val outcome = EditCommitOrchestrator.commitAutoTranscription(
            store = store,
            fence = fence,
            suggestions = PendingSuggestionStore(kv),
            guardStore = FactManualGuardStore(kv),
            token = token,
            payload = EditCommitOrchestrator.AutoTranscriptionPayload(
                voiceText = "环境很舒服，窗边有插座",
                cues = listOf(TranscriptionSuggestionCue(0L, 2_000L, "环境很舒服"))
            ),
            nowMs = 5_000L
        )
        assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied)
        val clip = store.getClip(11L)!!
        assertEquals("中景素材加上口述后，观测景别仍应保留为 MEDIUM", ShotType.MEDIUM.name, clip.shotType)
        assertEquals("环境很舒服，窗边有插座", clip.voiceNote)
    }

    // 2) 录制保存：中景 + 现场场记不再被改写成 TALKING。

    @Test
    fun `saving medium clip with voice note keeps observed shot size`() = runBlocking {
        val store = InMemoryEditCommitStore()
        store.seedProject(testProject(1L))
        store.seedSlot(testSlot(1L, 1L, orderIndex = 0, shotType = ShotType.MEDIUM))
        val kv = InMemoryKeyValueStore()
        val journal = CaptureJournalStore(kv)
        val ticket = CaptureSessionEngine.createTicket(1L, 1L, null, nowMs = 1_000L, sequence = 1L)
        journal.recordTicket(ticket, 1_000L)
        val outcome = EditCommitOrchestrator.saveCaptureAtomically(
            store = store,
            journal = journal,
            pendingReshoots = PendingReshootStore(kv),
            request = CaptureSaveRequest(
                ticket = ticket,
                filePath = "/tmp/repro_save.mp4",
                durationMs = 5_000L,
                voiceNote = "这排座位没看到插座",
                metrics = testMetrics(ShotType.MEDIUM)
            ),
            activeProjectIdAtSave = 1L,
            nowMs = 2_000L,
            probe = { CaptureProbeResult(fileExists = true, thumbnailPath = "/tmp/thumb.jpg") }
        ) as CaptureSaveOutcome.Saved
        val saved = store.getClip(outcome.clipId)!!
        assertEquals("录制时是中景，场记不应把观测景别改成 TALKING", ShotType.MEDIUM.name, saved.shotType)
        assertEquals(1L, saved.slotId)
    }

    // 3) 中景 + 口述的素材应能作为口述目标的候选。

    @Test
    fun `medium clip with voice note can serve talking goal as candidate`() {
        val slots = listOf(
            slot(10L, 0, ShotType.TALKING, "现场评价"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写")
        )
        val clips = listOf(clip(100L, ShotType.MEDIUM, voiceNote = "这杯拿铁很顺口，18元值"))
        val radar = ShotGapEngine.evaluate(slots, clips)
        assertTrue("中景 + 口述应可作为口述目标的候选", 10L in radar.coveredSlotIds)
        assertFalse("同一段素材不应同时完成拉花特写", 11L in radar.coveredSlotIds)
        assertTrue("下一镜缺口应是拉花特写", radar.radarMessage.contains("拉花特写"))
    }

    // 4) 旧版仅靠景别自动关联的素材：报告应标为候选、提示确认，而不是直接当作已完成。

    @Test
    fun `legacy linked clip is reported as candidate needing confirmation`() {
        val slots = listOf(slot(10L, 0, ShotType.CLOSE_UP, "菜单特写"))
        val clips = listOf(clip(100L, ShotType.CLOSE_UP, slotId = 10L))
        val report = PostShootGapReportBuilder.build(1L, "咖啡店", slots, clips)
        val advice = report.items.single().advice
        assertTrue("旧版自动关联只靠景别匹配，应提示为候选并请用户确认：$advice", advice.contains("候选") && advice.contains("确认"))
    }

    // 5) 景别不符但画质良好 → 提示检查目标；画质偏低 → 建议补拍：两种文案必须不同。

    @Test
    fun `mismatch good quality and low quality get different advice`() {
        val slots = listOf(
            slot(10L, 0, ShotType.CLOSE_UP, "菜单特写"),
            slot(11L, 1, ShotType.CLOSE_UP, "拉花特写")
        )
        val clips = listOf(
            // 关联到菜单特写但实际是环境中景，画质良好 → 错配但画质良好
            clip(100L, ShotType.WIDE, slotId = 10L, sharpness = 95, stability = 92, exposure = 90),
            // 关联到拉花特写且景别正确，但画质低 → 低画质
            clip(101L, ShotType.CLOSE_UP, slotId = 11L, sharpness = 20, stability = 30, exposure = 25)
        )
        val report = PostShootGapReportBuilder.build(1L, "咖啡店", slots, clips)
        val mismatchAdvice = report.items.first { it.slotId == 10L }.advice
        val lowQualityAdvice = report.items.first { it.slotId == 11L }.advice
        assertTrue("错配但画质良好应提示检查目标：$mismatchAdvice", mismatchAdvice.contains("检查目标"))
        assertFalse("错配但画质良好不应被说成画质偏低：$mismatchAdvice", mismatchAdvice.contains("画质偏低"))
        assertTrue("低画质应提示画质偏低：$lowQualityAdvice", lowQualityAdvice.contains("画质偏低"))
        assertTrue("两种拒绝文案必须不同", mismatchAdvice != lowQualityAdvice)
    }

    // 6) 全部目标已有素材时，雷达必须明确进入可选补拍。

    @Test
    fun `all covered radar explicitly enters optional retake`() {
        val slots = listOf(slot(10L, 0, ShotType.WIDE), slot(11L, 1, ShotType.CLOSE_UP))
        val clips = listOf(
            clip(100L, ShotType.WIDE, slotId = 10L),
            clip(101L, ShotType.CLOSE_UP, slotId = 11L)
        )
        val radar = ShotGapEngine.evaluate(slots, clips)
        assertEquals(100, radar.completionPercent)
        assertTrue("无缺口时应明确提示可选补拍：${radar.radarMessage}", radar.radarMessage.contains("可选补拍"))
    }
}
