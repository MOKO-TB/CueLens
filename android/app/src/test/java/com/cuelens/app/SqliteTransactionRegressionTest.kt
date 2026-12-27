package com.cuelens.app

import com.cuelens.app.capture.CaptureJournalStore
import com.cuelens.app.capture.CaptureSessionEngine
import com.cuelens.app.capture.CaptureStage
import com.cuelens.app.data.EditCommitOrchestrator
import com.cuelens.app.data.EditCommitOrchestrator.CaptureProbeResult
import com.cuelens.app.data.EditCommitOrchestrator.CaptureSaveOutcome
import com.cuelens.app.data.EditCommitOrchestrator.CaptureSaveRequest
import com.cuelens.app.data.EditCommitOrchestrator.ReshootApplyOutcome
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.edit.PendingSuggestionStore
import com.cuelens.app.edit.TranscriptionSuggestionCue
import com.cuelens.app.edit.UserEditFenceStore
import com.cuelens.app.fact.FactManualGuardStore
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.ShotType
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.PendingReshootStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 01 · 数据库级失败回滚验证（真实 SQLite，sqlite-jdbc 仅用于 JVM 单测）。
 *
 * 用真实 SQLite 表（clips / subtitle_cues / fact_checks / shot_slots / projects）实现生产
 * [com.cuelens.app.data.EditCommitStore]，直接驱动 [EditCommitOrchestrator] 的同一份编排代码，
 * 在事务中途注入异常并核对：
 * - 自动听写提交失败：场记 / 字幕 / 事实 / 分镜 / 账本整体回滚，无半成品，重试只产生一份数据；
 * - 录制保存失败：分镜完成 + 片段入库整体回滚，票据日志停留在「文件已生成」，重试不重复；
 * - 补拍放置失败：时间线更新整体回滚，待预览待办保留，重试一次确认只改一次时间线；
 * - 按列更新在 SQL 层只改目标列并校验 projectId 归属。
 */
class SqliteTransactionRegressionTest {

    @Test
    fun autoTranscriptionFailureInSqliteRollsBackClipCuesAndFacts() = runBlocking {
        val failPoints = listOf("replaceSubtitleCuesForClip", "replaceFactChecks", "updateProjectLedgerAndTouch")
        failPoints.forEach { failPoint ->
            SqliteEditCommitStore().use { store ->
                store.seedProject(testProject(1L).copy(updatedAt = 111L), lastPlanEngine = "测试引擎")
                store.seedClip(testClip(10L, 1L, filePath = "/tmp/sqlite_10.mp4", shotType = ShotType.TALKING, timelineOrder = 1))
                store.seedClip(testClip(11L, 1L, filePath = "/tmp/sqlite_11.mp4", voiceNote = "30元", timelineOrder = 0))
                store.seedSlot(testSlot(2L, 1L, orderIndex = 1, shotType = ShotType.TALKING))
                store.seedFact(
                    FactCheckEntity(
                        id = 1L,
                        projectId = 1L,
                        category = FactCategory.PRICE.name,
                        label = "口述提及价格",
                        valueText = "30元",
                        verified = true,
                        sourceClipId = 11L,
                        sourceType = FactSourceTypes.VOICE
                    )
                )
                val kv = InMemoryKeyValueStore()
                val fence = UserEditFenceStore(kv)
                val suggestions = PendingSuggestionStore(kv)
                val guards = FactManualGuardStore(kv)
                val token = fence.beginAnalysisTask(1L, 10L)
                val payload = EditCommitOrchestrator.AutoTranscriptionPayload(
                    voiceText = "拿铁18元，就在老街咖啡馆",
                    cues = listOf(
                        TranscriptionSuggestionCue(0L, 1_500L, "拿铁18元"),
                        TranscriptionSuggestionCue(1_600L, 3_000L, "就在老街咖啡馆")
                    )
                )

                store.failOn = failPoint
                val failed = EditCommitOrchestrator.commitAutoTranscription(
                    store = store,
                    fence = fence,
                    suggestions = suggestions,
                    guardStore = guards,
                    token = token,
                    payload = payload,
                    nowMs = 5_000L
                )
                assertTrue("失败点 $failPoint 应返回 Failed: $failed", failed is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Failed)
                assertEquals(1, store.transactionCount)

                // SQLite 行级核对：事务回滚后没有任何半成品
                val clipAfterFailure = store.getClip(10L)!!
                assertEquals("失败点 $failPoint：场记应回滚为空", "", clipAfterFailure.voiceNote)
                assertEquals("", clipAfterFailure.subtitleDraft)
                assertEquals("失败点 $failPoint：字幕表应回滚为空", 0, store.countRows("subtitle_cues"))
                val factsAfterFailure = store.getFactChecks(1L)
                assertEquals("失败点 $failPoint：事实表只保留原行", listOf(1L), factsAfterFailure.map { it.id })
                assertEquals("30元", factsAfterFailure.single().valueText)
                assertTrue(factsAfterFailure.single().verified)
                assertFalse("失败点 $failPoint：分镜完成状态应回滚", store.slotCompleted(2L))
                assertEquals("失败点 $failPoint：项目 updatedAt 应回滚", 111L, store.getProject(1L)!!.updatedAt)
                assertTrue("失败点 $failPoint：不产生建议", PendingSuggestionStore(kv.reopen()).list(1L).isEmpty())

                // 重试同一令牌：整个事务一次提交，数据完整且只有一份
                val retried = EditCommitOrchestrator.commitAutoTranscription(
                    store = store,
                    fence = fence,
                    suggestions = suggestions,
                    guardStore = guards,
                    token = token,
                    payload = payload,
                    nowMs = 6_000L
                )
                assertTrue("失败点 $failPoint 重试应成功: $retried", retried is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied)
                val clipAfterRetry = store.getClip(10L)!!
                assertEquals("拿铁18元，就在老街咖啡馆", clipAfterRetry.voiceNote)
                assertEquals("拿铁18元", clipAfterRetry.subtitleDraft)
                assertEquals(2, store.countRows("subtitle_cues"))
                val factsAfterRetry = store.getFactChecks(1L)
                assertEquals(3, factsAfterRetry.size)
                assertEquals(1, factsAfterRetry.count { it.id == 1L && it.verified })
                assertEquals(1, factsAfterRetry.count { it.sourceClipId == 10L && it.category == FactCategory.PRICE.name && it.valueText == "18元" && !it.verified })
                assertEquals(1, factsAfterRetry.count { it.sourceClipId == 10L && it.category == FactCategory.PLACE.name && it.valueText == "老街咖啡馆" })
                assertTrue(store.slotCompleted(2L))
                assertEquals(6_000L, store.getProject(1L)!!.updatedAt)
            }
        }
    }

    @Test
    fun captureFailureInSqliteRollsBackSlotAndClipAndRetryDoesNotDuplicate() = runBlocking {
        listOf("insertClip", "touchProject").forEach { failPoint ->
            SqliteEditCommitStore().use { store ->
                store.seedProject(testProject(1L))
                store.seedSlot(testSlot(1L, 1L, orderIndex = 0, shotType = ShotType.WIDE))
                val kv = InMemoryKeyValueStore()
                val journal = CaptureJournalStore(kv)
                val pending = PendingReshootStore(kv)
                val ticket = CaptureSessionEngine.createTicket(1L, 1L, null, nowMs = 1_000L, sequence = 1L)
                journal.recordTicket(ticket, 1_000L)
                val request = CaptureSaveRequest(
                    ticket = ticket,
                    filePath = "/tmp/sqlite_capture.mp4",
                    durationMs = 5_000L,
                    voiceNote = "",
                    metrics = testMetrics(ShotType.WIDE)
                )
                val probe: suspend () -> CaptureProbeResult = {
                    CaptureProbeResult(fileExists = true, thumbnailPath = "/tmp/thumb.jpg")
                }

                store.failOn = failPoint
                val failed = EditCommitOrchestrator.saveCaptureAtomically(
                    store = store,
                    journal = journal,
                    pendingReshoots = pending,
                    request = request,
                    activeProjectIdAtSave = 1L,
                    nowMs = 2_000L,
                    probe = probe
                )
                assertTrue("失败点 $failPoint 应返回 Failed: $failed", failed is CaptureSaveOutcome.Failed)
                assertEquals("db_write_failed", (failed as CaptureSaveOutcome.Failed).reason)
                assertEquals("失败点 $failPoint：clips 表应回滚为空", 0, store.countRows("clips"))
                assertFalse("失败点 $failPoint：分镜完成状态应回滚", store.slotCompleted(1L))
                assertEquals(CaptureStage.FILE_GENERATED, CaptureJournalStore(kv.reopen()).get(ticket.ticketId)!!.stage)
                assertNull(CaptureJournalStore(kv.reopen()).get(ticket.ticketId)!!.clipId)

                // 重试成功；随后重复回调 / 同文件新票据都不会重复入库
                val retried = EditCommitOrchestrator.saveCaptureAtomically(
                    store = store,
                    journal = journal,
                    pendingReshoots = pending,
                    request = request,
                    activeProjectIdAtSave = 1L,
                    nowMs = 3_000L,
                    probe = probe
                ) as CaptureSaveOutcome.Saved
                assertFalse(retried.duplicate)
                assertEquals(1, store.countRows("clips"))
                assertTrue(store.slotCompleted(1L))
                assertEquals(CaptureStage.PERSISTED, CaptureJournalStore(kv.reopen()).get(ticket.ticketId)!!.stage)

                val duplicate = EditCommitOrchestrator.saveCaptureAtomically(
                    store = store,
                    journal = journal,
                    pendingReshoots = pending,
                    request = request,
                    activeProjectIdAtSave = 1L,
                    nowMs = 3_100L,
                    probe = probe
                ) as CaptureSaveOutcome.Saved
                assertTrue(duplicate.duplicate)
                assertEquals(retried.clipId, duplicate.clipId)
                assertEquals(1, store.countRows("clips"))

                val ticket2 = CaptureSessionEngine.createTicket(1L, 1L, null, nowMs = 4_000L, sequence = 2L)
                CaptureJournalStore(kv).recordTicket(ticket2, 4_000L)
                val late = EditCommitOrchestrator.saveCaptureAtomically(
                    store = store,
                    journal = CaptureJournalStore(kv),
                    pendingReshoots = pending,
                    request = request.copy(ticket = ticket2),
                    activeProjectIdAtSave = 1L,
                    nowMs = 4_100L,
                    probe = probe
                ) as CaptureSaveOutcome.Saved
                assertTrue("同项目同文件的新票据由数据库路径查重", late.duplicate)
                assertEquals(1, store.countRows("clips"))
            }
        }
    }

    @Test
    fun reshootFailureInSqliteRollsBackTimelineAndKeepsPendingForRetry() = runBlocking {
        SqliteEditCommitStore().use { store ->
            store.seedProject(testProject(1L))
            store.seedClip(testClip(10L, 1L, filePath = "/tmp/s10.mp4", timelineOrder = 0))
            store.seedClip(testClip(11L, 1L, filePath = "/tmp/s11.mp4", timelineOrder = 1))
            store.seedClip(testClip(20L, 1L, filePath = "/tmp/s20.mp4", timelineOrder = 2, includeInEdit = false))
            val kv = InMemoryKeyValueStore()
            val pending = PendingReshootStore(kv)
            val journal = CaptureJournalStore(kv)
            val task = GuidedReshoot(
                projectId = 1L,
                slotId = null,
                title = "窗边",
                shotType = ShotType.MEDIUM,
                guidance = "拍窗边",
                previousId = 10L,
                nextId = 11L,
                replaceId = 11L,
                candidateId = 20L,
                taskId = "task-sqlite"
            )
            pending.save(PendingReshootRecord.from(task, 20L, "/tmp/s20.mp4", 100L)!!)
            val candidateTicket = CaptureSessionEngine.createTicket(1L, null, "task-sqlite", nowMs = 100L, sequence = 9L)
            journal.markPersisted(candidateTicket, 20L, "/tmp/s20.mp4", CaptureStage.PENDING_PREVIEW, 100L)

            store.failOn = "touchProject"
            val failed = EditCommitOrchestrator.applyReshootAtomically(
                store = store,
                pendingReshoots = pending,
                journal = journal,
                task = task,
                replace = true,
                nowMs = 5_000L
            )
            assertTrue("数据库失败应返回 Failed: $failed", failed is ReshootApplyOutcome.Failed)
            // 时间线整体回滚
            val clipsAfterFailure = store.getClips(1L)
            assertEquals(listOf(10L, 11L, 20L), clipsAfterFailure.map { it.id })
            assertEquals(listOf(10L, 11L), clipsAfterFailure.filter { it.includeInEdit }.map { it.id })
            assertEquals(listOf(0, 1, 2), clipsAfterFailure.map { it.timelineOrder })
            assertEquals("失败时待办保留以便重试", "task-sqlite", PendingReshootStore(kv.reopen()).find(1L)!!.taskId)

            // 重试成功：替换一次，待办清理
            val applied = EditCommitOrchestrator.applyReshootAtomically(
                store = store,
                pendingReshoots = pending,
                journal = journal,
                task = task,
                replace = true,
                nowMs = 5_100L
            )
            assertTrue("重试应成功: $applied", applied is ReshootApplyOutcome.Applied)
            val clipsAfter = store.getClips(1L)
            assertEquals(listOf(10L, 20L, 11L), clipsAfter.map { it.id })
            assertEquals(listOf(10L, 20L), clipsAfter.filter { it.includeInEdit }.map { it.id })
            assertFalse(store.getClip(11L)!!.includeInEdit)
            assertTrue(store.getClip(20L)!!.includeInEdit)
            assertNull(PendingReshootStore(kv.reopen()).find(1L))
            assertEquals(CaptureStage.USER_CONFIRMED, CaptureJournalStore(kv.reopen()).list().first { it.clipId == 20L }.stage)

            // 二次确认幂等：时间线不再变化
            val second = EditCommitOrchestrator.applyReshootAtomically(
                store = store,
                pendingReshoots = pending,
                journal = journal,
                task = task,
                replace = true,
                nowMs = 5_200L
            )
            assertTrue(second is ReshootApplyOutcome.Rejected)
            assertEquals(listOf(10L, 20L, 11L), store.getClips(1L).map { it.id })
            assertEquals(listOf(0, 1, 2), store.getClips(1L).map { it.timelineOrder })
        }
    }

    @Test
    fun columnUpdatesInSqliteOnlyTouchTargetColumnsAndCheckOwnership() = runBlocking {
        SqliteEditCommitStore().use { store ->
            store.seedProject(testProject(1L))
            store.seedProject(testProject(2L))
            store.seedClip(
                testClip(
                    10L, 1L, filePath = "/tmp/c10.mp4", timelineOrder = 0,
                    voiceNote = "用户手改场记", subtitleDraft = "用户手改字幕"
                )
            )
            assertTrue(store.updateClipWaveformIfOwned(1L, 10L, "[0.3,0.6]"))
            assertTrue(store.updateClipVisualSemanticsIfOwned(1L, 10L, "窗边,咖啡", "[0.1,0.2]"))
            assertFalse(store.updateClipWaveformIfOwned(2L, 10L, "[9.9]"))
            assertFalse(store.updateClipVisualSemanticsIfOwned(2L, 10L, "错项目", "[9.9]"))

            val clip = store.getClip(10L)!!
            assertEquals("用户手改场记", clip.voiceNote)
            assertEquals("用户手改字幕", clip.subtitleDraft)
            assertEquals("[0.3,0.6]", clip.waveformJson)
            assertEquals("窗边,咖啡", clip.visualTags)
            assertEquals("[0.1,0.2]", clip.visualEmbedding)
            assertEquals(1, store.countRows("clips"))

            // 迟到听写提交：同一 SQLite 中字幕 + 事实 + 账本一次提交，旧事实确认保留
            store.seedClip(testClip(11L, 1L, filePath = "/tmp/c11.mp4", voiceNote = "30元", timelineOrder = 1))
            store.seedFact(
                FactCheckEntity(
                    id = 1L, projectId = 1L, category = FactCategory.PRICE.name, label = "口述提及价格",
                    valueText = "30元", verified = true, sourceClipId = 11L, sourceType = FactSourceTypes.VOICE
                )
            )
            val kv = InMemoryKeyValueStore()
            val fence = UserEditFenceStore(kv)
            val token = fence.beginAnalysisTask(1L, 10L)
            val outcome = EditCommitOrchestrator.commitAutoTranscription(
                store = store,
                fence = fence,
                suggestions = PendingSuggestionStore(kv),
                guardStore = FactManualGuardStore(kv),
                token = token,
                payload = EditCommitOrchestrator.AutoTranscriptionPayload(
                    voiceText = "拿铁18元，就在老街咖啡馆",
                    cues = listOf(
                        TranscriptionSuggestionCue(0L, 1_500L, "拿铁18元"),
                        TranscriptionSuggestionCue(1_600L, 3_000L, "就在老街咖啡馆")
                    )
                ),
                nowMs = 9_000L
            )
            assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied)
            val clipAfter = store.getClip(10L)!!
            assertEquals("拿铁18元，就在老街咖啡馆", clipAfter.voiceNote)
            assertEquals("拿铁18元", clipAfter.subtitleDraft)
            assertEquals("[0.3,0.6]", clipAfter.waveformJson)
            assertEquals("窗边,咖啡", clipAfter.visualTags)
            assertEquals("30元", store.getClip(11L)!!.voiceNote)
            assertEquals(2, store.countRows("subtitle_cues"))
            val facts = store.getFactChecks(1L)
            assertEquals(3, facts.size)
            assertEquals(1, facts.count { it.id == 1L && it.verified && it.valueText == "30元" })
            assertEquals(1, facts.count { it.sourceClipId == 10L && it.category == FactCategory.PRICE.name && !it.verified })
            assertEquals(1, facts.count { it.sourceClipId == 10L && it.category == FactCategory.PLACE.name && !it.verified })
        }
    }
}
