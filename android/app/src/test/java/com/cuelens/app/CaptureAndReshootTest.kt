package com.cuelens.app

import com.cuelens.app.capture.CaptureJournalStore
import com.cuelens.app.capture.CaptureSessionEngine
import com.cuelens.app.capture.CaptureStage
import com.cuelens.app.capture.CaptureTicket
import com.cuelens.app.data.EditCommitOrchestrator
import com.cuelens.app.data.EditCommitOrchestrator.CaptureProbeResult
import com.cuelens.app.data.EditCommitOrchestrator.CaptureSaveOutcome
import com.cuelens.app.data.EditCommitOrchestrator.CaptureSaveRequest
import com.cuelens.app.data.EditCommitOrchestrator.ReshootApplyOutcome
import com.cuelens.app.data.EditCommitOrchestrator.ReshootRejection
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.PendingReshootStore
import com.cuelens.app.reshoot.ReshootInsertSlot
import com.cuelens.app.reshoot.ReshootRecoveryEngine
import com.cuelens.app.reshoot.ReshootRecoveryResult
import com.cuelens.app.reshoot.ReshootRecoveryStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 01 · 录制保存与待预览补拍恢复回归测试（纯 JVM）。
 *
 * 覆盖：录制开始票据记录项目/分镜/任务标识、媒体探测在事务外、入库 + 分镜 + 待预览待办同事务、
 * 连续点按 / 重复回调 / 保存失败 / 切项目不产生重复片段或错误归属、断开重进恢复、重新选位置 / 仅存素材、
 * 二次确认幂等、A/B 两项目隔离。
 */
class CaptureAndReshootTest {

    private class Fixture {
        val store = InMemoryEditCommitStore()
        var kv = InMemoryKeyValueStore()
        var journal = CaptureJournalStore(kv)
        var pending = PendingReshootStore(kv)

        /** 模拟杀进程后重进：用同一份已落盘 KV 重建待办 / 票据日志读取器（数据库仍由 store 模拟）。 */
        fun reopenKeyValueStores() {
            val next = kv.reopen()
            kv = next
            journal = CaptureJournalStore(next)
            pending = PendingReshootStore(next)
        }
    }

    private fun beginTicket(
        f: Fixture,
        projectId: Long,
        slotId: Long?,
        reshootTaskId: String? = null,
        nowMs: Long = 1_000L,
        seq: Long = 1L
    ): CaptureTicket {
        val ticket = CaptureSessionEngine.createTicket(projectId, slotId, reshootTaskId, nowMs, seq)
        f.journal.recordTicket(ticket, nowMs)
        return ticket
    }

    private suspend fun save(
        f: Fixture,
        ticket: CaptureTicket,
        filePath: String = "/tmp/capture_${ticket.ticketId}.mp4",
        durationMs: Long = 5_000L,
        metrics: FrameMetrics = testMetrics(ShotType.WIDE),
        voiceNote: String = "",
        pendingTask: GuidedReshoot? = null,
        activeProjectId: Long? = ticket.projectId,
        nowMs: Long = 2_000L,
        probe: suspend () -> CaptureProbeResult = { CaptureProbeResult(fileExists = true, thumbnailPath = "/tmp/thumb.jpg") }
    ): CaptureSaveOutcome = EditCommitOrchestrator.saveCaptureAtomically(
        store = f.store,
        journal = f.journal,
        pendingReshoots = f.pending,
        request = CaptureSaveRequest(
            ticket = ticket,
            filePath = filePath,
            durationMs = durationMs,
            voiceNote = voiceNote,
            metrics = metrics,
            pendingReshootTask = pendingTask
        ),
        activeProjectIdAtSave = activeProjectId,
        nowMs = nowMs,
        probe = probe
    )

    private fun reshootTask(
        projectId: Long = 1L,
        previousId: Long? = 10L,
        nextId: Long? = null,
        replaceId: Long? = null,
        taskId: String = "task-A",
        candidateId: Long? = 20L,
        insertSlot: ReshootInsertSlot? = null
    ): GuidedReshoot = GuidedReshoot(
        projectId = projectId,
        slotId = 2L,
        title = "窗边",
        shotType = ShotType.MEDIUM,
        guidance = "拍窗边座位",
        previousId = previousId,
        nextId = nextId,
        replaceId = replaceId,
        candidateId = candidateId,
        taskId = taskId,
        insertSlot = insertSlot
    )

    private suspend fun capturePendingReshoot(
        f: Fixture,
        task: GuidedReshoot = reshootTask(),
        projectId: Long = 1L,
        candidatePath: String = "/tmp/reshoot_candidate.mp4",
        ticketSeq: Long = 9L,
        nowMs: Long = 2_000L
    ): Long {
        val ticket = beginTicket(f, projectId, slotId = task.slotId, reshootTaskId = task.taskId, nowMs = 1_000L, seq = ticketSeq)
        val outcome = save(f, ticket, filePath = candidatePath, pendingTask = task, nowMs = nowMs)
        assertTrue("补拍候选入库应成功: $outcome", outcome is CaptureSaveOutcome.Saved)
        return (outcome as CaptureSaveOutcome.Saved).clipId
    }

    // ------------------------------------------------------------------
    // 1) 录制保存：票据归属、探测在事务外、幂等
    // ------------------------------------------------------------------

    @Test
    fun saveWritesClipAndSlotInOneTransactionWithProbeOutside() = runBlocking {
        val f = Fixture()
        f.store.seedProject(testProject(1L))
        f.store.seedSlot(testSlot(1L, 1L, orderIndex = 0, shotType = ShotType.WIDE))
        val ticket = beginTicket(f, 1L, slotId = 1L)
        assertEquals(CaptureStage.RECORDING_STARTED, f.journal.get(ticket.ticketId)!!.stage)

        var probeSawTransaction = true
        val outcome = save(f, ticket, probe = {
            probeSawTransaction = f.store.inTransaction
            assertTrue("媒体探测期间数据库不应已开启写事务", f.store.clips.isEmpty())
            CaptureProbeResult(fileExists = true, thumbnailPath = "/tmp/thumb.jpg")
        })

        assertFalse("媒体探测必须在事务外", probeSawTransaction)
        assertTrue(outcome is CaptureSaveOutcome.Saved)
        val saved = outcome as CaptureSaveOutcome.Saved
        assertEquals(1L, saved.projectId)
        assertEquals(CaptureStage.PERSISTED, saved.stage)
        assertFalse(saved.duplicate)
        assertTrue(saved.belongsToActiveProject)
        assertEquals(1, f.store.transactionCount)
        assertEquals(1, f.store.insertClipCount)

        val clip = f.store.getClip(saved.clipId)!!
        assertEquals(1L, clip.projectId)
        assertEquals(1L, clip.slotId)
        assertTrue(clip.includeInEdit)
        assertEquals("/tmp/thumb.jpg", clip.thumbnailPath)
        assertEquals(2_000L, clip.capturedAt)
        assertEquals(0, clip.timelineOrder)
        assertTrue(f.store.getSlots(1L).first { it.id == 1L }.isCompleted)

        val entry = f.journal.get(ticket.ticketId)!!
        assertEquals(CaptureStage.PERSISTED, entry.stage)
        assertEquals(saved.clipId, entry.clipId)
        assertEquals("/tmp/capture_${ticket.ticketId}.mp4", entry.filePath)
    }

    @Test
    fun duplicateFinalizeCallbacksAndRepeatedFileDoNotCreateDuplicateClips() = runBlocking {
        val f = Fixture()
        f.store.seedProject(testProject(1L))
        f.store.seedSlot(testSlot(1L, 1L, orderIndex = 0, shotType = ShotType.WIDE))
        val ticket = beginTicket(f, 1L, slotId = 1L)
        var probeCalls = 0
        val probe: suspend () -> CaptureProbeResult = {
            probeCalls += 1
            CaptureProbeResult(true, "/tmp/thumb.jpg")
        }
        val first = save(f, ticket, filePath = "/tmp/dup.mp4", probe = probe) as CaptureSaveOutcome.Saved
        val second = save(f, ticket, filePath = "/tmp/dup.mp4", probe = probe) as CaptureSaveOutcome.Saved

        assertFalse(first.duplicate)
        assertTrue("同一票据重复 Finalize 回调应命中幂等", second.duplicate)
        assertEquals(first.clipId, second.clipId)
        assertEquals("重复回调不应再次探测文件", 1, probeCalls)
        assertEquals(1, f.store.clips.size)
        assertEquals(1, f.store.insertClipCount)
        assertEquals(1, f.store.transactionCount)

        // 模拟票据日志已过期/丢失后同一文件再次回调：数据库按 (projectId, filePath) 查重
        val lateTicket = beginTicket(f, 1L, slotId = 1L, nowMs = 3_000L, seq = 2L)
        val late = save(f, lateTicket, filePath = "/tmp/dup.mp4", nowMs = 4_000L) as CaptureSaveOutcome.Saved
        assertTrue(late.duplicate)
        assertEquals(first.clipId, late.clipId)
        assertEquals(1, f.store.clips.size)
        assertEquals(CaptureStage.PERSISTED, f.journal.get(lateTicket.ticketId)!!.stage)
    }

    @Test
    fun probeFailureWritesNothingAndAllowsLaterRetry() = runBlocking {
        val f = Fixture()
        f.store.seedProject(testProject(1L))
        f.store.seedSlot(testSlot(1L, 1L, orderIndex = 0, shotType = ShotType.WIDE))
        val ticket = beginTicket(f, 1L, slotId = 1L)

        val failed = save(f, ticket, probe = { CaptureProbeResult(fileExists = false) })
        assertTrue(failed is CaptureSaveOutcome.Failed)
        assertEquals("file_missing", (failed as CaptureSaveOutcome.Failed).reason)
        assertEquals(0, f.store.transactionCount)
        assertTrue(f.store.clips.isEmpty())
        assertFalse(f.store.getSlots(1L).first { it.id == 1L }.isCompleted)
        val journalAfterFail = f.journal.get(ticket.ticketId)!!
        assertEquals(CaptureStage.FILE_GENERATED, journalAfterFail.stage)
        assertNull(journalAfterFail.clipId)

        val throwing = save(f, ticket, probe = { throw IllegalStateException("probe boom") })
        assertTrue(throwing is CaptureSaveOutcome.Failed)
        assertEquals("probe_failed", (throwing as CaptureSaveOutcome.Failed).reason)
        assertEquals(0, f.store.transactionCount)

        val retried = save(f, ticket) as CaptureSaveOutcome.Saved
        assertFalse(retried.duplicate)
        assertEquals(1, f.store.clips.size)
        assertTrue(f.store.getSlots(1L).first { it.id == 1L }.isCompleted)
        assertEquals(CaptureStage.PERSISTED, f.journal.get(ticket.ticketId)!!.stage)
    }

    @Test
    fun databaseFailureRollsBackSlotAndClipAndRetriesWithoutDuplicates() = runBlocking {
        listOf("insertClip", "touchProject").forEach { failPoint ->
            val f = Fixture()
            f.store.seedProject(testProject(1L))
            f.store.seedSlot(testSlot(1L, 1L, orderIndex = 0, shotType = ShotType.WIDE))
            val ticket = beginTicket(f, 1L, slotId = 1L)
            f.store.failOn = failPoint

            val failed = save(f, ticket, filePath = "/tmp/fail_$failPoint.mp4", nowMs = 2_000L)
            assertTrue("失败点 $failPoint 应返回 Failed", failed is CaptureSaveOutcome.Failed)
            assertEquals("db_write_failed", (failed as CaptureSaveOutcome.Failed).reason)
            assertEquals("失败点 $failPoint 应回滚", 1, f.store.rollbackCount)
            assertTrue("失败点 $failPoint 回滚后无片段", f.store.clips.isEmpty())
            assertFalse("失败点 $failPoint 回滚后分镜未完成", f.store.getSlots(1L).first { it.id == 1L }.isCompleted)
            assertEquals("失败点 $failPoint 票据日志未标记入库", CaptureStage.FILE_GENERATED, f.journal.get(ticket.ticketId)!!.stage)
            assertNull(f.journal.get(ticket.ticketId)!!.clipId)

            // 重试同一票据：只入库一次
            val retried = save(f, ticket, filePath = "/tmp/fail_$failPoint.mp4", nowMs = 3_000L) as CaptureSaveOutcome.Saved
            assertEquals(1, f.store.clips.size)
            assertEquals(1, f.store.insertClipCount)
            assertTrue(f.store.getSlots(1L).first { it.id == 1L }.isCompleted)
            assertEquals(retried.clipId, f.journal.get(ticket.ticketId)!!.clipId)
            assertEquals(CaptureStage.PERSISTED, f.journal.get(ticket.ticketId)!!.stage)
        }
    }

    @Test
    fun switchingProjectDuringRecordingKeepsOwnershipInTicketProject() = runBlocking {
        val f = Fixture()
        f.store.seedProject(testProject(1L, "项目A"))
        f.store.seedProject(testProject(2L, "项目B"))
        f.store.seedSlot(testSlot(1L, 1L, orderIndex = 0, shotType = ShotType.WIDE))
        f.store.seedClip(testClip(100L, 2L, filePath = "/tmp/b_only.mp4", timelineOrder = 0))

        // 在项目 A 起录（票据记录 projectId=1）
        val ticket = beginTicket(f, 1L, slotId = 1L)
        // 录制过程中用户切到项目 B；Finalize 回调迟到时当前项目为 B
        val outcome = save(f, ticket, filePath = "/tmp/a_clip.mp4", activeProjectId = 2L, nowMs = 2_500L) as CaptureSaveOutcome.Saved

        assertEquals(1L, outcome.projectId)
        assertFalse("当前打开的是项目 B，不应把选中态算到 B", outcome.belongsToActiveProject)
        val inA = f.store.getClips(1L)
        assertEquals(1, inA.size)
        assertEquals("/tmp/a_clip.mp4", inA.single().filePath)
        assertTrue("项目 B 不应被写入录制于 A 的素材", f.store.getClips(2L).none { it.filePath == "/tmp/a_clip.mp4" })
        assertEquals(listOf(100L), f.store.getClips(2L).map { it.id })
        assertEquals(CaptureStage.PERSISTED, f.journal.get(ticket.ticketId)!!.stage)
    }

    // ------------------------------------------------------------------
    // 2) 待预览补拍：候选只存素材库、待办落盘、重进恢复、二次确认
    // ------------------------------------------------------------------

    @Test
    fun reshootCandidateIsStoredAsAssetOnlyAndRecoveredAfterReopen() = runBlocking {
        val f = Fixture()
        f.store.seedProject(testProject(1L))
        f.store.seedClip(testClip(10L, 1L, filePath = "/tmp/clip10.mp4", timelineOrder = 0))
        f.store.reserveClipIdsUpTo(19L)
        val task = reshootTask(previousId = 10L, nextId = null, taskId = "task-A")

        val candidateId = capturePendingReshoot(f, task)
        assertEquals(20L, candidateId)

        // 候选入库：待预览、不进入主时间线
        val candidate = f.store.getClip(candidateId)!!
        assertFalse("候选在确认前不得进入时间线", candidate.includeInEdit)
        assertEquals(CaptureStage.PENDING_PREVIEW, f.journal.list().first { it.clipId == candidateId }.stage)
        assertEquals(listOf(10L), f.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        val record = f.pending.find(1L)
        assertNotNull(record)
        assertEquals("task-A", record!!.taskId)
        assertEquals(candidateId, record.candidateClipId)
        assertEquals(10L, record.previousId)
        assertEquals("/tmp/reshoot_candidate.mp4", record.candidateFilePath)

        // 断开重进
        f.reopenKeyValueStores()
        assertEquals(candidateId, f.pending.find(1L)!!.candidateClipId)
        val recovery = ReshootRecoveryEngine.recover(
            record = f.pending.find(1L)!!,
            projectExists = true,
            clips = f.store.getClips(1L),
            candidateFileExists = { it == "/tmp/reshoot_candidate.mp4" }
        )
        assertTrue(recovery is ReshootRecoveryResult.Restored)
        val restored = recovery as ReshootRecoveryResult.Restored
        assertEquals(ReshootRecoveryStatus.RESTORED, restored.status)
        assertFalse(restored.needsReposition)
        assertEquals(1, restored.task.position(f.store.getClips(1L), replace = false))
        assertEquals(listOf(10L, candidateId), restored.task.preview(f.store.getClips(1L), replace = false).map { it.id })
        assertEquals("确认前主时间线仍只有原片段", listOf(10L), f.store.getClips(1L).filter { it.includeInEdit }.map { it.id })

        // 第一次确认：插入原位置，清理待办
        val applied = EditCommitOrchestrator.applyReshootAtomically(
            store = f.store,
            pendingReshoots = f.pending,
            journal = f.journal,
            task = restored.task,
            replace = false,
            nowMs = 3_000L
        )
        assertTrue(applied is ReshootApplyOutcome.Applied)
        val appliedOutcome = applied as ReshootApplyOutcome.Applied
        assertEquals(listOf(10L), appliedOutcome.before.filter { it.includeInEdit }.map { it.id })
        assertEquals(listOf(10L, candidateId), appliedOutcome.after.filter { it.includeInEdit }.map { it.id })
        assertEquals(listOf(10L, candidateId), f.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        assertTrue(f.store.getClip(candidateId)!!.includeInEdit)
        assertEquals("候选只保留一份", 2, f.store.clips.size)
        assertEquals(1, f.store.insertClipCount)
        assertNull("确认后待办清理", f.pending.find(1L))
        assertEquals(CaptureStage.USER_CONFIRMED, f.journal.list().first { it.clipId == candidateId }.stage)

        // 二次确认（重复点击 / 旧回调）：幂等拒绝，不重复插入
        val second = EditCommitOrchestrator.applyReshootAtomically(
            store = f.store,
            pendingReshoots = f.pending,
            journal = f.journal,
            task = restored.task,
            replace = false,
            nowMs = 3_100L
        )
        assertTrue(second is ReshootApplyOutcome.Rejected)
        assertEquals(ReshootRejection.ALREADY_INCLUDED, (second as ReshootApplyOutcome.Rejected).rejection)
        assertEquals(listOf(10L, candidateId), f.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        assertEquals(listOf(0, 1), f.store.getClips(1L).sortedBy { it.timelineOrder }.map { it.timelineOrder })
        assertEquals(2, f.store.clips.size)

        // 再次重启：待办已清理，不再重复插入
        f.reopenKeyValueStores()
        assertNull(f.pending.find(1L))
        assertEquals(listOf(10L, candidateId), f.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
    }

    @Test
    fun changedTimelineAllowsReselectPositionOrKeepAssetOnly() = runBlocking {
        val f = Fixture()
        f.store.seedProject(testProject(1L))
        // 原始时间线 [10, 11]（任务锚点 previous=10, next=11）
        f.store.seedClip(testClip(10L, 1L, filePath = "/tmp/clip10.mp4", timelineOrder = 0))
        f.store.seedClip(testClip(11L, 1L, filePath = "/tmp/clip11.mp4", timelineOrder = 1))
        f.store.reserveClipIdsUpTo(19L)
        val task = reshootTask(previousId = 10L, nextId = 11L, replaceId = 11L, taskId = "task-B")
        val candidateId = capturePendingReshoot(f, task, candidatePath = "/tmp/reshoot_b.mp4")
        assertEquals(20L, candidateId)

        // 原时间线变化：插入片段 12 在 10 与 11 之间
        f.store.updateClip(f.store.getClip(11L)!!.copy(timelineOrder = 2))
        f.store.seedClip(testClip(12L, 1L, filePath = "/tmp/clip12.mp4", timelineOrder = 1))

        f.reopenKeyValueStores()
        val recordBefore = f.pending.find(1L)!!
        val recovery = ReshootRecoveryEngine.recover(
            record = recordBefore,
            projectExists = true,
            clips = f.store.getClips(1L),
            candidateFileExists = { true }
        ) as ReshootRecoveryResult.Restored
        assertTrue("原锚点不再相邻，需要用户重新选位或仅存素材", recovery.needsReposition)
        val restoredTask = recovery.task
        assertNull(restoredTask.position(f.store.getClips(1L), replace = false))
        assertEquals(listOf(candidateId), restoredTask.preview(f.store.getClips(1L), replace = false).map { it.id })

        // 未重新选位直接确认：拒绝且待办保留、时间线不变
        val rejected = EditCommitOrchestrator.applyReshootAtomically(
            store = f.store,
            pendingReshoots = f.pending,
            journal = f.journal,
            task = restoredTask,
            replace = false,
            nowMs = 3_000L
        )
        assertTrue(rejected is ReshootApplyOutcome.Rejected)
        assertEquals(ReshootRejection.POSITION_CHANGED, (rejected as ReshootApplyOutcome.Rejected).rejection)
        assertNotNull(f.pending.find(1L))
        assertEquals(listOf(10L, 12L, 11L), f.store.getClips(1L).filter { it.includeInEdit }.map { it.id })

        // 用户重新选择落点：插到片尾；选择立即持久化
        val updated = f.pending.updateInsertSlot(1L, "task-B", ReshootInsertSlot.TimelineEnd, nowMs = 3_100L)
        assertNotNull(updated)
        f.reopenKeyValueStores()
        val recordAfter = f.pending.find(1L)!!
        assertEquals(ReshootInsertSlot.TimelineEnd, recordAfter.insertSlot)
        assertEquals("task-B", recordAfter.taskId)
        val recoveryAfter = ReshootRecoveryEngine.recover(
            record = recordAfter,
            projectExists = true,
            clips = f.store.getClips(1L),
            candidateFileExists = { true }
        ) as ReshootRecoveryResult.Restored
        assertFalse("已重新选位后无需再提示重选", recoveryAfter.needsReposition)
        val taskAtEnd = recoveryAfter.task
        assertEquals(3, taskAtEnd.position(f.store.getClips(1L), replace = false))

        val applied = EditCommitOrchestrator.applyReshootAtomically(
            store = f.store,
            pendingReshoots = f.pending,
            journal = f.journal,
            task = taskAtEnd,
            replace = false,
            nowMs = 3_200L
        )
        assertTrue(applied is ReshootApplyOutcome.Applied)
        assertEquals(listOf(10L, 12L, 11L, candidateId), f.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        assertNull(f.pending.find(1L))

        // 另一路径：原位置失效时选择「仅存素材」
        val f2 = Fixture()
        f2.store.seedProject(testProject(1L))
        f2.store.seedClip(testClip(10L, 1L, filePath = "/tmp/clip10.mp4", timelineOrder = 0))
        f2.store.seedClip(testClip(11L, 1L, filePath = "/tmp/clip11.mp4", timelineOrder = 1))
        f2.store.reserveClipIdsUpTo(19L)
        val taskB = reshootTask(previousId = 10L, nextId = 11L, taskId = "task-C")
        val candidateB = capturePendingReshoot(f2, taskB, candidatePath = "/tmp/reshoot_c.mp4")
        f2.store.updateClip(f2.store.getClip(11L)!!.copy(timelineOrder = 2))
        f2.store.seedClip(testClip(12L, 1L, filePath = "/tmp/clip12.mp4", timelineOrder = 1))
        val recordC = f2.pending.find(1L)!!
        val staleTask = recordC.toGuidedReshoot()
        assertNull(staleTask.position(f2.store.getClips(1L), replace = false))
        EditCommitOrchestrator.keepReshootAsAsset(f2.pending, f2.journal, staleTask, nowMs = 4_000L)
        assertNull(f2.pending.find(1L))
        assertFalse(f2.store.getClip(candidateB)!!.includeInEdit)
        assertEquals(listOf(10L, 12L, 11L), f2.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        assertEquals(CaptureStage.KEPT_AS_ASSET, f2.journal.list().first { it.clipId == candidateB }.stage)
        f2.reopenKeyValueStores()
        assertNull(f2.pending.find(1L))
    }

    @Test
    fun recoveryValidatesCandidateLockStateFileAndProject() {
        val task = reshootTask(previousId = 10L, nextId = null, taskId = "task-A")
        val record = PendingReshootRecord.from(task, 20L, "/tmp/c.mp4", 100L)!!
        val base = testClip(10L, 1L, filePath = "/tmp/c10.mp4", timelineOrder = 0)
        val candidate = testClip(20L, 1L, filePath = "/tmp/c.mp4", timelineOrder = 1, includeInEdit = false)
        val clips = listOf(base, candidate)
        val alwaysExists: (String) -> Boolean = { true }

        fun assertCleanup(result: ReshootRecoveryResult, status: ReshootRecoveryStatus) {
            assertTrue("期望清理结果 $status，实际 $result", result is ReshootRecoveryResult.Cleanup)
            assertEquals(status, (result as ReshootRecoveryResult.Cleanup).status)
            assertTrue(result.message.isNotBlank())
        }

        assertCleanup(ReshootRecoveryEngine.recover(record, false, clips, alwaysExists), ReshootRecoveryStatus.PROJECT_MISSING)
        assertCleanup(ReshootRecoveryEngine.recover(record, true, listOf(base), alwaysExists), ReshootRecoveryStatus.CANDIDATE_MISSING)
        assertCleanup(
            ReshootRecoveryEngine.recover(record, true, listOf(base, candidate.copy(userLocked = true)), alwaysExists),
            ReshootRecoveryStatus.CANDIDATE_LOCKED
        )
        assertCleanup(
            ReshootRecoveryEngine.recover(record, true, listOf(base, candidate.copy(includeInEdit = true)), alwaysExists),
            ReshootRecoveryStatus.CANDIDATE_ALREADY_INCLUDED
        )
        assertCleanup(
            ReshootRecoveryEngine.recover(record, true, clips) { false },
            ReshootRecoveryStatus.CANDIDATE_FILE_MISSING
        )
        val ok = ReshootRecoveryEngine.recover(record, true, clips, alwaysExists)
        assertTrue(ok is ReshootRecoveryResult.Restored)
        assertFalse((ok as ReshootRecoveryResult.Restored).needsReposition)
        assertEquals(1, ok.task.position(clips, replace = false))
    }

    @Test
    fun applyRejectsLockedOrMissingCandidateWithoutTouchingTimeline() = runBlocking {
        val f = Fixture()
        f.store.seedProject(testProject(1L))
        f.store.seedClip(testClip(10L, 1L, filePath = "/tmp/clip10.mp4", timelineOrder = 0))
        f.store.seedClip(testClip(20L, 1L, filePath = "/tmp/cand.mp4", timelineOrder = 1, includeInEdit = false, userLocked = true))
        f.pending.save(PendingReshootRecord.from(reshootTask(previousId = 10L, nextId = null, candidateId = 20L), 20L, "/tmp/cand.mp4", 100L)!!)

        val lockedOutcome = EditCommitOrchestrator.applyReshootAtomically(
            store = f.store,
            pendingReshoots = f.pending,
            journal = f.journal,
            task = f.pending.find(1L)!!.toGuidedReshoot(),
            replace = false,
            nowMs = 2_000L
        )
        assertTrue(lockedOutcome is ReshootApplyOutcome.Rejected)
        assertEquals(ReshootRejection.CANDIDATE_LOCKED, (lockedOutcome as ReshootApplyOutcome.Rejected).rejection)
        assertFalse("锁定候选不得入剪", f.store.getClip(20L)!!.includeInEdit)
        assertEquals(listOf(10L), f.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        assertNull("锁定候选按素材保留并清理待办", f.pending.find(1L))

        // 候选缺失
        f.store.clips.remove(20L)
        f.pending.save(PendingReshootRecord.from(reshootTask(previousId = 10L, nextId = null, candidateId = 20L, taskId = "task-Z"), 20L, "/tmp/cand.mp4", 100L)!!)
        val missingOutcome = EditCommitOrchestrator.applyReshootAtomically(
            store = f.store,
            pendingReshoots = f.pending,
            journal = f.journal,
            task = f.pending.find(1L)!!.toGuidedReshoot(),
            replace = false,
            nowMs = 2_100L
        )
        assertEquals(ReshootRejection.CANDIDATE_MISSING, (missingOutcome as ReshootApplyOutcome.Rejected).rejection)
        assertNull(f.pending.find(1L))
    }

    @Test
    fun replacementHidesTargetAndLockedTargetFallsBackToInsertion() = runBlocking {
        val f = Fixture()
        f.store.seedProject(testProject(1L))
        f.store.seedClip(testClip(10L, 1L, filePath = "/tmp/c10.mp4", timelineOrder = 0))
        f.store.seedClip(testClip(11L, 1L, filePath = "/tmp/c11.mp4", timelineOrder = 1))
        f.store.seedClip(testClip(12L, 1L, filePath = "/tmp/c12.mp4", timelineOrder = 2))
        f.store.seedClip(testClip(20L, 1L, filePath = "/tmp/c20.mp4", timelineOrder = 3, includeInEdit = false))
        val task = reshootTask(previousId = 10L, nextId = 11L, replaceId = 11L, candidateId = 20L, taskId = "task-R")
        f.pending.save(PendingReshootRecord.from(task, 20L, "/tmp/c20.mp4", 100L)!!)

        val replaced = EditCommitOrchestrator.applyReshootAtomically(
            store = f.store,
            pendingReshoots = f.pending,
            journal = f.journal,
            task = task,
            replace = true,
            nowMs = 2_000L
        ) as ReshootApplyOutcome.Applied
        val ordered = f.store.getClips(1L)
        assertEquals(listOf(10L, 20L, 11L, 12L), ordered.map { it.id })
        assertEquals(listOf(10L, 20L, 12L), ordered.filter { it.includeInEdit }.map { it.id })
        assertFalse("被替换的原片段保留为素材但不入剪", f.store.getClip(11L)!!.includeInEdit)
        assertTrue(f.store.getClip(20L)!!.includeInEdit)
        assertEquals(listOf(0, 1, 2, 3), ordered.map { it.timelineOrder })
        assertEquals(replaced.after.map { it.id }, ordered.map { it.id })
        assertNull(f.pending.find(1L))

        // 替换目标被锁定：替换方案不可用，但原位置插入仍可用
        val f2 = Fixture()
        f2.store.seedProject(testProject(1L))
        f2.store.seedClip(testClip(10L, 1L, filePath = "/tmp/c10.mp4", timelineOrder = 0))
        f2.store.seedClip(testClip(11L, 1L, filePath = "/tmp/c11.mp4", timelineOrder = 1, userLocked = true))
        f2.store.seedClip(testClip(20L, 1L, filePath = "/tmp/c20.mp4", timelineOrder = 2, includeInEdit = false))
        val lockedTargetTask = reshootTask(previousId = 10L, nextId = 11L, replaceId = 11L, candidateId = 20L, taskId = "task-L")
        assertNull(lockedTargetTask.position(f2.store.getClips(1L), replace = true))
        assertEquals(1, lockedTargetTask.position(f2.store.getClips(1L), replace = false))
        f2.pending.save(PendingReshootRecord.from(lockedTargetTask, 20L, "/tmp/c20.mp4", 100L)!!)
        val rejected = EditCommitOrchestrator.applyReshootAtomically(
            store = f2.store,
            pendingReshoots = f2.pending,
            journal = f2.journal,
            task = lockedTargetTask,
            replace = true,
            nowMs = 2_000L
        )
        assertTrue(rejected is ReshootApplyOutcome.Rejected)
        assertEquals(ReshootRejection.POSITION_CHANGED, (rejected as ReshootApplyOutcome.Rejected).rejection)
        assertNotNull("位置变化时保留待办", f2.pending.find(1L))
        assertEquals(listOf(10L, 11L), f2.store.getClips(1L).filter { it.includeInEdit }.map { it.id })

        val inserted = EditCommitOrchestrator.applyReshootAtomically(
            store = f2.store,
            pendingReshoots = f2.pending,
            journal = f2.journal,
            task = lockedTargetTask,
            replace = false,
            nowMs = 2_100L
        )
        assertTrue(inserted is ReshootApplyOutcome.Applied)
        assertEquals(listOf(10L, 20L, 11L), f2.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        assertTrue("锁定片段保持入剪", f2.store.getClip(11L)!!.includeInEdit)
    }

    @Test
    fun projectAToBIsolationForPendingReshootAndSave() = runBlocking {
        val f = Fixture()
        f.store.seedProject(testProject(1L, "项目A"))
        f.store.seedProject(testProject(2L, "项目B"))
        f.store.seedClip(testClip(10L, 1L, filePath = "/tmp/a10.mp4", timelineOrder = 0))
        f.store.seedClip(testClip(11L, 2L, filePath = "/tmp/b10.mp4", timelineOrder = 0))
        val taskA = reshootTask(projectId = 1L, previousId = 10L, nextId = null, taskId = "task-A")
        val taskB = reshootTask(projectId = 2L, previousId = 11L, nextId = null, taskId = "task-B", candidateId = 21L)

        val candA = capturePendingReshoot(f, taskA, projectId = 1L, candidatePath = "/tmp/a_cand.mp4", ticketSeq = 11L)
        val candB = capturePendingReshoot(f, taskB, projectId = 2L, candidatePath = "/tmp/b_cand.mp4", ticketSeq = 12L)
        assertEquals(1L, f.store.getClip(candA)!!.projectId)
        assertEquals(2L, f.store.getClip(candB)!!.projectId)

        f.reopenKeyValueStores()
        assertEquals("task-A", f.pending.find(1L)!!.taskId)
        assertEquals(candA, f.pending.find(1L)!!.candidateClipId)
        assertEquals("task-B", f.pending.find(2L)!!.taskId)
        assertEquals(candB, f.pending.find(2L)!!.candidateClipId)
        assertFalse("旧任务号不能误删新任务", f.pending.removeIfMatches(1L, "task-B"))
        assertNotNull(f.pending.find(1L))

        // 只确认项目 A：项目 B 的时间线与待办保持原样
        val recoveredA = ReshootRecoveryEngine.recover(
            record = f.pending.find(1L)!!,
            projectExists = true,
            clips = f.store.getClips(1L),
            candidateFileExists = { true }
        ) as ReshootRecoveryResult.Restored
        val applied = EditCommitOrchestrator.applyReshootAtomically(
            store = f.store,
            pendingReshoots = f.pending,
            journal = f.journal,
            task = recoveredA.task,
            replace = false,
            nowMs = 3_000L
        )
        assertTrue("项目 A 恢复后确认应成功: $applied; pendingA=${f.pending.find(1L)}; clips=${f.store.getClips(1L)}", applied is ReshootApplyOutcome.Applied)
        assertEquals(listOf(10L, candA), f.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        assertNull(f.pending.find(1L))
        assertEquals("项目 B 待办不受影响", "task-B", f.pending.find(2L)!!.taskId)
        assertFalse("项目 B 候选仍未入剪", f.store.getClip(candB)!!.includeInEdit)
        assertEquals(listOf(11L), f.store.getClips(2L).filter { it.includeInEdit }.map { it.id })

        // 在项目 A 活动时保存项目 B 的录制票据：仍写入 B，不污染 A
        val ticketB = beginTicket(f, 2L, slotId = null, nowMs = 4_000L, seq = 13L)
        val savedB = save(f, ticketB, filePath = "/tmp/b_new.mp4", activeProjectId = 1L, nowMs = 4_100L) as CaptureSaveOutcome.Saved
        assertEquals(2L, savedB.projectId)
        assertFalse(savedB.belongsToActiveProject)
        assertTrue(f.store.getClips(1L).none { it.filePath == "/tmp/b_new.mp4" })
        assertTrue(f.store.getClips(2L).any { it.filePath == "/tmp/b_new.mp4" })
    }

    @Test
    fun captureJournalAndPendingStorePruneAndCleanup() = runBlocking {
        val kv = InMemoryKeyValueStore()
        val journal = CaptureJournalStore(kv)
        val pending = PendingReshootStore(kv)
        val oldTicket = CaptureSessionEngine.createTicket(1L, null, null, 1_000L, 1L)
        val recentTicket = CaptureSessionEngine.createTicket(1L, null, null, 1_000L, 2L)
        journal.markPersisted(oldTicket, clipId = 5L, filePath = "/tmp/old.mp4", stage = CaptureStage.PERSISTED, nowMs = 1_000L)
        journal.markPersisted(recentTicket, clipId = 6L, filePath = "/tmp/recent.mp4", stage = CaptureStage.PERSISTED, nowMs = 50_000L)

        // 超过 7 天的日志被清理，近期保留
        val reopened = CaptureJournalStore(kv.reopen())
        reopened.prune(nowMs = 50_000L, maxAgeMs = 10_000L, maxEntries = 10)
        val afterPrune = CaptureJournalStore(kv.reopen())
        assertNull(afterPrune.get(oldTicket.ticketId))
        assertNotNull(afterPrune.get(recentTicket.ticketId))

        journal.markStageForClip(1L, 6L, CaptureStage.USER_CONFIRMED, 60_000L)
        assertEquals(CaptureStage.USER_CONFIRMED, CaptureJournalStore(kv.reopen()).get(recentTicket.ticketId)!!.stage)
        journal.removeProject(1L)
        assertTrue(CaptureJournalStore(kv.reopen()).list().isEmpty())

        // 待办：同项目新任务覆盖旧任务；仅匹配任务号才清理；按项目清理
        val taskOld = reshootTask(projectId = 1L, taskId = "old")
        val taskNew = reshootTask(projectId = 1L, taskId = "new")
        val taskOtherProject = reshootTask(projectId = 2L, taskId = "other")
        pending.save(PendingReshootRecord.from(taskOld, 20L, "/tmp/old.mp4", 100L)!!)
        pending.save(PendingReshootRecord.from(taskNew, 21L, "/tmp/new.mp4", 200L)!!)
        pending.save(PendingReshootRecord.from(taskOtherProject, 31L, "/tmp/other.mp4", 300L)!!)
        val reopenedPending = PendingReshootStore(kv.reopen())
        assertEquals("new", reopenedPending.find(1L)!!.taskId)
        assertEquals("other", reopenedPending.find(2L)!!.taskId)
        assertEquals(2, reopenedPending.all().size)
        assertFalse(reopenedPending.removeIfMatches(1L, "old"))
        reopenedPending.clearProject(2L)
        assertNull(PendingReshootStore(kv.reopen()).find(2L))
        assertNotNull(PendingReshootStore(kv.reopen()).find(1L))
    }
}
