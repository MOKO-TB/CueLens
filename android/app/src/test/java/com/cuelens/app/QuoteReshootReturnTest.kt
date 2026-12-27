package com.cuelens.app

import com.cuelens.app.capture.CaptureJournalStore
import com.cuelens.app.capture.CaptureSessionEngine
import com.cuelens.app.capture.CaptureStage
import com.cuelens.app.cloud.ReadingLine
import com.cuelens.app.cloud.readingTimeline
import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.EditCommitOrchestrator
import com.cuelens.app.data.EditCommitOrchestrator.CaptureProbeResult
import com.cuelens.app.data.EditCommitOrchestrator.CaptureSaveOutcome
import com.cuelens.app.data.EditCommitOrchestrator.CaptureSaveRequest
import com.cuelens.app.data.EditCommitOrchestrator.ReshootApplyOutcome
import com.cuelens.app.data.EditCommitOrchestrator.ReshootRejection
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.QuoteHistoryRestoreOutcome
import com.cuelens.app.data.QuoteInsertOrchestrator
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.model.ShotType
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.privacy.SensitiveScanInfo
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteReshootContext
import com.cuelens.app.quote.QuoteReshootEngine
import com.cuelens.app.quote.QuoteReshootEngine.ReturnReason
import com.cuelens.app.quote.QuoteReshootEngine.ReturnStatus
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.PendingReshootStore
import com.cuelens.app.reshoot.ReshootRecoveryEngine
import com.cuelens.app.reshoot.ReshootRecoveryResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P03 · 从一句话发起定向补拍并回到原句（纯 JVM 回归）。
 *
 * 覆盖：入口预填（工程 / 主片 / 字幕 ID / 文本快照 / 源区间；相同文字不同位置按字幕 ID 绑定）、
 * 已有待补办不覆盖、返回核对（成功 / 错项目 / 字幕重新生成 / 相同文字不同位置 / 原区间失效 / 锁定段 /
 * 脱敏未核实 / 候选缺失或已入剪 / 进程重建）、确认前零自动替换、确认后只新增一次且补片静音、
 * 取消 / 仅存素材保留新拍素材、撤销恢复原时间线。
 */
class QuoteReshootReturnTest {

    private val sentence = "我坐的这桌没看到插座"

    private fun clip(
        id: Long,
        projectId: Long = 1L,
        filePath: String = "/tmp/p03_clip_$id.mp4",
        durationMs: Long = 8_000L,
        timelineOrder: Int = (id - 1L).toInt(),
        includeInEdit: Boolean = true,
        userLocked: Boolean = false,
        trimStartMs: Long = 0L,
        trimEndMs: Long = durationMs,
        subtitleDraft: String = "",
        sensitiveScanJson: String = ""
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = projectId,
        filePath = filePath,
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        timelineOrder = timelineOrder,
        includeInEdit = includeInEdit,
        userLocked = userLocked,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        subtitleDraft = subtitleDraft,
        sensitiveScanJson = sensitiveScanJson
    )

    private fun cue(
        id: Long,
        clipId: Long,
        startMs: Long,
        endMs: Long,
        zh: String,
        projectId: Long = 1L
    ): SubtitleCueEntity = SubtitleCueEntity(
        id = id, projectId = projectId, clipId = clipId, startMs = startMs, endMs = endMs, textZh = zh
    )

    private data class Fixture(
        val project: ProjectEntity,
        val clips: List<ClipEntity>,
        val cues: List<SubtitleCueEntity>
    )

    private fun fixture(): Fixture {
        val project = ProjectEntity(
            id = 1L, title = "校园咖啡店（构造测试数据）", templateName = "CUSTOM",
            userIntent = "P03 定向补拍", updatedAt = 10_001L
        )
        // 片段 2 为原句所在「主片」，8 秒；两句相同文字位于不同位置（0–2 秒与 3–5 秒）。
        val clips = listOf(
            clip(1L, durationMs = 4_000L, timelineOrder = 0),
            clip(2L, durationMs = 8_000L, timelineOrder = 1),
            clip(3L, durationMs = 4_000L, timelineOrder = 2)
        )
        val cues = listOf(
            cue(21L, 2L, 0L, 2_000L, sentence),
            cue(22L, 2L, 3_000L, 5_000L, sentence),
            cue(31L, 1L, 0L, 2_000L, "片头空镜")
        )
        return Fixture(project, clips, cues)
    }

    private fun readingLineFor(f: Fixture, cueId: Long): ReadingLine =
        readingTimeline(f.clips, f.cues).first { line ->
            line.cueIndex != null && f.cues.filter {
                it.clipId == line.clipId && (it.textZh.isNotBlank() || it.textEn.isNotBlank())
            }.sortedBy { it.startMs }.getOrNull(line.cueIndex)?.id == cueId
        }

    private fun prefillFor(f: Fixture, cueId: Long = 22L): QuoteReshootEngine.Prefill {
        val prefill = QuoteReshootEngine.buildPrefill(1L, f.clips, f.cues, readingLineFor(f, cueId))
        assertNotNull(prefill)
        return prefill!!
    }

    private fun taskFor(
        prefill: QuoteReshootEngine.Prefill,
        candidateId: Long? = 20L,
        taskId: String = "reshoot-1-100"
    ): GuidedReshoot = GuidedReshoot(
        projectId = prefill.projectId,
        slotId = null,
        title = prefill.goal,
        shotType = null,
        guidance = prefill.guidance,
        previousId = 2L,
        nextId = 3L,
        replaceId = null,
        candidateId = candidateId,
        taskId = taskId,
        quote = prefill.context
    )

    private fun candidateClip(
        id: Long = 20L,
        includeInEdit: Boolean = false,
        userLocked: Boolean = false,
        filePath: String = "/tmp/p03_reshoot_20.mp4",
        sensitiveScanJson: String = validScanJson()
    ): ClipEntity = clip(
        id = id, filePath = filePath, durationMs = 4_000L, timelineOrder = 3,
        includeInEdit = includeInEdit, userLocked = userLocked, sensitiveScanJson = sensitiveScanJson
    )

    private fun validScanJson(): String = SensitiveRedactionRules.encodeScanInfo(
        SensitiveScanInfo(scannedAtMs = 1_700_000_000_000L, engineLabel = "test", sampledFrames = 4, candidatesFound = 0, autoRegions = 0)
    )

    private fun evaluate(
        task: GuidedReshoot,
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        activeProjectId: Long? = task.projectId,
        projectExists: Boolean = true,
        candidateFileExists: (String) -> Boolean = { true },
        sensitiveRedactionEnabled: Boolean = true
    ): QuoteReshootEngine.ReturnDecision = QuoteReshootEngine.evaluateReturn(
        task = task,
        activeProjectId = activeProjectId,
        projectExists = projectExists,
        clips = clips,
        cues = cues,
        candidateFileExists = candidateFileExists,
        sensitiveRedactionEnabled = sensitiveRedactionEnabled
    )

    // ------------------------------------------------------------------
    // 1) 入口预填 / 范围区分 / 冲突不覆盖
    // ------------------------------------------------------------------

    @Test
    fun prefillForMyTableSentenceRecordsContextAndDistinguishesScope() {
        val f = fixture()
        val prefill = prefillFor(f, 22L)
        val context = prefill.context
        assertEquals(1L, prefill.projectId)
        assertEquals("cue:22", context.quoteKey)
        assertEquals(2L, context.quoteClipId)
        assertEquals(22L, context.quoteCueId)
        assertEquals("TIMED_CUE", context.quoteKind)
        assertEquals(3_000L, context.quoteSourceStartMs)
        assertEquals(5_000L, context.quoteSourceEndMs)
        assertEquals(sentence, context.quoteText)
        assertEquals(7_000L, context.quoteTimelineStartMs) // 片段 1 占 4 秒，片段 2 的 3 秒处
        assertEquals(9_000L, context.quoteTimelineEndMs)
        assertEquals("SENTENCE_END", context.anchorKind)
        assertTrue("关键词应包含插座，实际=${context.keywords}", context.keywords.contains("插座"))
        assertEquals(prefill.goal, context.subject)

        // 预填目标 + 示意 / 仅本人桌面 / 扩大范围风险
        assertTrue(prefill.goal.contains(sentence.take(12)))
        assertTrue(prefill.goal.contains("示意"))
        assertTrue(prefill.goal.contains("仅本人桌面"))
        assertEquals(QuoteReshootEngine.Scope.LOCAL, prefill.scope.scope)
        assertEquals("仅本人桌面", prefill.scope.scopeLabel)
        assertTrue(prefill.scope.illustrativeNote.contains("示意"))
        assertTrue(prefill.scope.rangeRisk.contains("扩大范围风险"))
        assertTrue(prefill.scope.rangeRisk.contains("全店"))
        assertTrue(prefill.guidance.contains("仅作示意"))

        // 相同文字不同位置：按字幕 ID 绑定，不按文字猜
        val first = prefillFor(f, 21L)
        assertEquals(21L, first.context.quoteCueId)
        assertEquals(0L, first.context.quoteSourceStartMs)
        assertEquals(2_000L, first.context.quoteSourceEndMs)
        assertEquals(22L, prefill.context.quoteCueId)

        // 未限定范围 / 提到全店：给出对应范围与扩大范围风险
        val broad = QuoteReshootEngine.analyzeScope("全店都没有插座")
        assertEquals(QuoteReshootEngine.Scope.GENERAL, broad.scope)
        assertTrue(broad.rangeRisk.contains("扩大范围风险"))
        val mixed = QuoteReshootEngine.analyzeScope("我坐的这桌没看到插座，全店都没有")
        assertEquals(QuoteReshootEngine.Scope.LOCAL, mixed.scope)
        assertTrue(mixed.rangeRisk.contains("扩大范围风险"))
        assertTrue(mixed.rangeRisk.contains("局部"))

        // 阅读页行与当前字幕快照不一致（时间线已变化）：不生成预填
        val stale = readingLineFor(f, 22L).copy(zh = "已经改过的句子")
        assertNull(QuoteReshootEngine.buildPrefill(1L, f.clips, f.cues, stale))
    }

    @Test
    fun clipLevelSentencePrefillsAndDetectsLaterTimedSubtitles() {
        val f = fixture()
        val clips = f.clips.map { if (it.id == 2L) it.copy(subtitleDraft = sentence) else it }
        val cues = f.cues.filter { it.clipId != 2L }
        val line = readingTimeline(clips, cues).first { it.clipId == 2L && it.cueIndex == null }
        val prefill = QuoteReshootEngine.buildPrefill(1L, clips, cues, line)!!
        assertEquals("clip:2", prefill.context.quoteKey)
        assertNull(prefill.context.quoteCueId)
        assertEquals("CLIP_LEVEL", prefill.context.quoteKind)
        assertNull(prefill.context.quoteSourceStartMs)

        val task = taskFor(prefill)
        val candidate = candidateClip()
        val ready = evaluate(task, clips + candidate, cues)
        assertEquals(ReturnStatus.READY, ready.status)

        // 原片段之后生成了逐句字幕：片段级快照失效，引导重选
        val timed = cues + cue(23L, 2L, 1_000L, 2_000L, "新生成的一句")
        val regenerated = evaluate(task, clips + candidate, timed)
        assertEquals(ReturnStatus.NEEDS_RESELECT, regenerated.status)
        assertEquals(ReturnReason.SUBTITLE_REGENERATED, regenerated.reason)
    }

    @Test
    fun existingPendingTaskIsReportedAndNeverOverwritten() {
        val f = fixture()
        val prefill = prefillFor(f)
        val activeNoCandidate = taskFor(prefill, candidateId = null, taskId = "task-active")
        val conflict = QuoteReshootEngine.pendingConflict(activeNoCandidate, null, 1L)
        assertNotNull(conflict)
        assertTrue(conflict!!.contains("不会覆盖"))
        assertTrue(conflict.contains("尚未完成拍摄"))

        val activeWithCandidate = taskFor(prefill, candidateId = 20L, taskId = "task-preview")
        val conflict2 = QuoteReshootEngine.pendingConflict(activeWithCandidate, null, 1L)
        assertNotNull(conflict2)
        assertTrue(conflict2!!.contains("不会覆盖"))

        // 仅落盘待办（内存任务为空）也算已有待办
        val record = PendingReshootRecord.from(activeWithCandidate, 20L, "/tmp/p03_reshoot_20.mp4", 100L)!!
        val persistedConflict = QuoteReshootEngine.pendingConflict(null, record, 1L)
        assertNotNull(persistedConflict)
        assertTrue(persistedConflict!!.contains("不会覆盖"))

        // 其它工程的待办不影响当前工程
        assertNull(QuoteReshootEngine.pendingConflict(activeWithCandidate, record, 2L))
        assertNull(QuoteReshootEngine.pendingConflict(null, null, 1L))
    }

    // ------------------------------------------------------------------
    // 2) 返回核对：成功 / 错项目 / 锁定 / 缺失 / 脱敏 / 撤销
    // ------------------------------------------------------------------

    @Test
    fun returnReadyLocatesOriginalSentenceWithoutChangingAnything() {
        val f = fixture()
        val prefill = prefillFor(f)
        val task = taskFor(prefill)
        val candidate = candidateClip()
        val clipsBefore = f.clips + candidate
        val cuesBefore = f.cues.toList()

        val decision = evaluate(task, clipsBefore, f.cues)
        assertEquals(ReturnStatus.READY, decision.status)
        assertEquals(ReturnReason.OK, decision.reason)
        assertTrue(decision.isReady)
        assertTrue(decision.redactionVerified)
        assertEquals(22L, decision.quoteLine?.cueId)
        assertEquals(2L, decision.quoteClip?.id)
        assertEquals(20L, decision.candidate?.id)
        assertFalse(decision.needsReposition)
        // 只读定位回到原句起点：片段 1（4 秒）+ 原句源起点 3 秒
        val locate = decision.locate!!
        assertEquals(1L, locate.projectId)
        assertEquals(2L, locate.clipId)
        assertEquals(22L, locate.cueId)
        assertEquals(7_000L, locate.globalStartMs)
        assertEquals(sentence, locate.text)
        assertTrue(decision.notices.any { it.contains("示意") })
        assertTrue(decision.notices.any { it.contains("仅本人桌面") && it.contains("扩大范围风险") })
        assertTrue(decision.notices.any { it.contains("只新增一次") && it.contains("补片静音") })

        // 纯核对：不修改片段 / 字幕，候选仍在素材库
        assertEquals(clipsBefore, f.clips + candidate)
        assertEquals(cuesBefore, f.cues)
        assertFalse(clipsBefore.first { it.id == 20L }.includeInEdit)
        assertEquals(listOf(1L, 2L, 3L), clipsBefore.filter { it.includeInEdit }.map { it.id })
    }

    @Test
    fun wrongProjectAndLockedOrMissingCasesOnlyOfferReadOnlyLocate() {
        val f = fixture()
        val prefill = prefillFor(f)
        val task = taskFor(prefill)
        val candidate = candidateClip()

        // 错项目：当前工程不改动，只在原工程只读定位
        val wrong = evaluate(task, f.clips + candidate, f.cues, activeProjectId = 2L)
        assertEquals(ReturnStatus.READ_ONLY, wrong.status)
        assertEquals(ReturnReason.WRONG_PROJECT, wrong.reason)
        assertEquals(1L, wrong.locate?.projectId)
        assertEquals(22L, wrong.locate?.cueId)
        assertTrue(wrong.message.contains("当前工程不会被改动"))

        // 原句所在片段锁定：不改时间线，只读定位
        val lockedSource = f.clips.map { if (it.id == 2L) it.copy(userLocked = true) else it } + candidate
        val locked = evaluate(task, lockedSource, f.cues)
        assertEquals(ReturnStatus.READ_ONLY, locked.status)
        assertEquals(ReturnReason.SOURCE_LOCKED, locked.reason)
        assertNotNull(locked.locate)

        // 新拍候选锁定 / 已入剪 / 缺失 / 文件丢失
        val lockedCandidate = evaluate(task, f.clips + candidate.copy(userLocked = true), f.cues)
        assertEquals(ReturnStatus.READ_ONLY, lockedCandidate.status)
        assertEquals(ReturnReason.CANDIDATE_LOCKED, lockedCandidate.reason)

        val alreadyIncluded = evaluate(task, f.clips + candidate.copy(includeInEdit = true), f.cues)
        assertEquals(ReturnStatus.CLEANUP, alreadyIncluded.status)
        assertEquals(ReturnReason.CANDIDATE_ALREADY_INCLUDED, alreadyIncluded.reason)

        val missing = evaluate(task, f.clips, f.cues)
        assertEquals(ReturnStatus.CLEANUP, missing.status)
        assertEquals(ReturnReason.CANDIDATE_MISSING, missing.reason)

        val fileGone = evaluate(task, f.clips + candidate, f.cues, candidateFileExists = { false })
        assertEquals(ReturnStatus.CLEANUP, fileGone.status)
        assertEquals(ReturnReason.CANDIDATE_FILE_MISSING, fileGone.reason)

        val projectGone = evaluate(task, f.clips + candidate, f.cues, projectExists = false)
        assertEquals(ReturnStatus.CLEANUP, projectGone.status)
        assertEquals(ReturnReason.PROJECT_MISSING, projectGone.reason)

        // 原句片段被移出时间线 / 被删除：不能可靠回到原句，只保留素材
        val cutAway = evaluate(task, f.clips.map { if (it.id == 2L) it.copy(includeInEdit = false) else it } + candidate, f.cues)
        assertEquals(ReturnStatus.READ_ONLY, cutAway.status)
        assertEquals(ReturnReason.SOURCE_CUT_AWAY, cutAway.reason)
        assertNull(cutAway.locate)

        val sourceGone = evaluate(task, f.clips.filter { it.id != 2L } + candidate, f.cues.filter { it.clipId != 2L })
        assertEquals(ReturnStatus.READ_ONLY, sourceGone.status)
        assertEquals(ReturnReason.SOURCE_CLIP_MISSING, sourceGone.reason)
        assertNull(sourceGone.locate)
    }

    @Test
    fun regeneratedOrMovedSubtitleNeverBindsBySimilarText() {
        val f = fixture()
        val prefill = prefillFor(f)
        val task = taskFor(prefill)
        val candidate = candidateClip()

        // 原字幕 ID 消失，别处（同片段另一位置）出现相同文字：不按相似文字绑定
        val movedCues = f.cues.filter { it.id != 22L } + cue(23L, 2L, 5_500L, 7_000L, sentence)
        val moved = evaluate(task, f.clips + candidate, movedCues)
        assertEquals(ReturnStatus.NEEDS_RESELECT, moved.status)
        assertEquals(ReturnReason.SAME_TEXT_ELSEWHERE, moved.reason)
        assertTrue(moved.message.contains("不会按相似文字"))
        // 只读定位只回到原片段起点，不会跳到新的同文句
        assertEquals(2L, moved.locate?.clipId)
        assertNull(moved.locate?.cueId)
        assertEquals(4_000L, moved.locate?.globalStartMs)

        // 同字幕 ID 文本被改写
        val rewritten = f.cues.map { if (it.id == 22L) it.copy(textZh = "我坐的这桌有插座") else it }
        val regenerated = evaluate(task, f.clips + candidate, rewritten)
        assertEquals(ReturnStatus.NEEDS_RESELECT, regenerated.status)
        assertEquals(ReturnReason.SUBTITLE_REGENERATED, regenerated.reason)
        assertTrue(regenerated.message.contains("不会按相似文字"))

        // 同字幕 ID 时间码变化：原区间不再有效
        val retimed = f.cues.map { if (it.id == 22L) it.copy(startMs = 2_500L, endMs = 4_500L) else it }
        val rangeChanged = evaluate(task, f.clips + candidate, retimed)
        assertEquals(ReturnStatus.NEEDS_RESELECT, rangeChanged.status)
        assertEquals(ReturnReason.RANGE_INVALID, rangeChanged.reason)

        // 主片裁剪变化：原句被剪掉 / 部分超出有效窗口 → 引导重选
        val trimmedOut = f.clips.map { if (it.id == 2L) it.copy(trimStartMs = 6_000L, trimEndMs = 8_000L) else it } + candidate
        val cutAway = evaluate(task, trimmedOut, f.cues)
        assertEquals(ReturnStatus.NEEDS_RESELECT, cutAway.status)
        assertEquals(ReturnReason.RANGE_INVALID, cutAway.reason)

        val trimmedPartial = f.clips.map { if (it.id == 2L) it.copy(trimStartMs = 4_000L, trimEndMs = 8_000L) else it } + candidate
        val partial = evaluate(task, trimmedPartial, f.cues)
        assertEquals(ReturnStatus.NEEDS_RESELECT, partial.status)
        assertEquals(ReturnReason.RANGE_INVALID, partial.reason)

        // 原字幕仍在原位置（未被重新生成）→ 正常
        assertEquals(ReturnStatus.READY, evaluate(task, f.clips + candidate, f.cues).status)
    }

    @Test
    fun unverifiedRedactionBlocksInsertUntilScannedOrDisabled() {
        val f = fixture()
        val task = taskFor(prefillFor(f))
        val unscanned = candidateClip(sensitiveScanJson = "")
        val blocked = evaluate(task, f.clips + unscanned, f.cues)
        assertEquals(ReturnStatus.READ_ONLY, blocked.status)
        assertEquals(ReturnReason.REDACTION_UNVERIFIED, blocked.reason)
        assertFalse(blocked.redactionVerified)
        assertTrue(blocked.message.contains("脱敏未核实"))
        assertNotNull(blocked.locate)

        // 扫描完成但未抽到画面帧：仍视为未核实
        val noFrame = SensitiveRedactionRules.encodeScanInfo(
            SensitiveScanInfo(scannedAtMs = 100L, engineLabel = "test", sampledFrames = 0, noFrame = true)
        )
        val stillBlocked = evaluate(task, f.clips + candidateClip(sensitiveScanJson = noFrame), f.cues)
        assertEquals(ReturnReason.REDACTION_UNVERIFIED, stillBlocked.reason)

        // 已扫描且抽到有效帧 → 通过
        val verified = evaluate(task, f.clips + candidateClip(), f.cues)
        assertEquals(ReturnStatus.READY, verified.status)
        assertTrue(verified.redactionVerified)

        // 关闭敏感信息自动脱敏时按既有策略不拦截
        val disabled = evaluate(task, f.clips + unscanned, f.cues, sensitiveRedactionEnabled = false)
        assertEquals(ReturnStatus.READY, disabled.status)
        assertTrue(disabled.redactionVerified)
    }

    // ------------------------------------------------------------------
    // 3) 进程重建 / 确认前零替换 / 确认后只新增一次（补片静音）/ 取消保留 / 撤销
    // ------------------------------------------------------------------

    private class FlowFixture {
        val store = InMemoryEditCommitStore()
        var kv = InMemoryKeyValueStore()
        var journal = CaptureJournalStore(kv)
        var pending = PendingReshootStore(kv)

        fun reopen() {
            val next = kv.reopen()
            kv = next
            journal = CaptureJournalStore(next)
            pending = PendingReshootStore(next)
        }
    }

    private fun seedFlow(flow: FlowFixture, f: Fixture) {
        flow.store.seedProject(f.project)
        f.clips.forEach { flow.store.seedClip(it) }
        flow.store.seedCues(f.cues)
        flow.store.reserveClipIdsUpTo(19L)
    }

    private suspend fun captureCandidate(
        flow: FlowFixture,
        task: GuidedReshoot,
        ticketSeq: Long = 1L,
        filePath: String = "/tmp/p03_reshoot_20.mp4"
    ): CaptureSaveOutcome {
        val ticket = CaptureSessionEngine.createTicket(task.projectId, task.slotId, task.taskId, 1_000L, ticketSeq)
        flow.journal.recordTicket(ticket, 1_000L)
        return EditCommitOrchestrator.saveCaptureAtomically(
            store = flow.store,
            journal = flow.journal,
            pendingReshoots = flow.pending,
            request = CaptureSaveRequest(
                ticket = ticket,
                filePath = filePath,
                durationMs = 4_000L,
                voiceNote = "补拍：$sentence",
                metrics = testMetrics(ShotType.CLOSE_UP),
                pendingReshootTask = task
            ),
            activeProjectIdAtSave = task.projectId,
            nowMs = 2_000L,
            probe = { CaptureProbeResult(fileExists = true, thumbnailPath = "/tmp/p03_thumb.jpg") }
        )
    }

    @Test
    fun captureReturnSurvivesProcessRecreationAndInsertsExactlyOnceMuted() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val prefill = prefillFor(f)
        val task = taskFor(prefill, candidateId = null, taskId = "reshoot-1-100")

        // 确认前：时间线只有原片段
        assertEquals(listOf(1L, 2L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })

        val saved = captureCandidate(flow, task) as CaptureSaveOutcome.Saved
        assertFalse(saved.duplicate)
        assertEquals(20L, saved.clipId)
        // 候选只存素材库，不自动替换 / 插入
        assertFalse(flow.store.getClip(20L)!!.includeInEdit)
        assertEquals(listOf(1L, 2L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        val record = flow.pending.find(1L)!!
        assertEquals(prefill.context, record.quote)
        assertEquals(20L, record.candidateClipId)

        // 模拟杀进程重建：待办 / 票据从同一份落盘 KV 重新读取
        flow.reopen()
        val reloaded = flow.pending.find(1L)!!
        assertEquals(prefill.context, reloaded.quote)
        assertEquals(2L, reloaded.quote!!.quoteClipId)
        assertEquals(22L, reloaded.quote!!.quoteCueId)
        assertEquals(3_000L, reloaded.quote!!.quoteSourceStartMs)
        assertEquals(5_000L, reloaded.quote!!.quoteSourceEndMs)
        assertEquals(sentence, reloaded.quote!!.quoteText)

        val recovered = ReshootRecoveryEngine.recover(
            record = reloaded,
            projectExists = true,
            clips = flow.store.getClips(1L),
            candidateFileExists = { true }
        ) as ReshootRecoveryResult.Restored
        // 新拍候选尚未扫描脱敏：返回核对拦截插入，仅可只读定位 / 保留素材
        val unscanned = evaluate(recovered.task, flow.store.getClips(1L), flow.store.getSubtitleCues(1L))
        assertEquals(ReturnStatus.READ_ONLY, unscanned.status)
        assertEquals(ReturnReason.REDACTION_UNVERIFIED, unscanned.reason)
        assertEquals(22L, unscanned.locate?.cueId)
        // 模拟返回前按既有端侧启发式完成敏感扫描（仅写候选素材记录，不触碰时间线）
        flow.store.updateClip(flow.store.getClip(20L)!!.copy(sensitiveScanJson = validScanJson()))
        assertEquals(listOf(1L, 2L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        val ready = evaluate(recovered.task, flow.store.getClips(1L), flow.store.getSubtitleCues(1L))
        assertEquals(ReturnStatus.READY, ready.status)
        assertEquals(22L, ready.locate?.cueId)

        // 确认一次：只新增一次，补片静音，待办清理
        val applied = EditCommitOrchestrator.applyReshootAtomically(
            store = flow.store,
            pendingReshoots = flow.pending,
            journal = flow.journal,
            task = recovered.task,
            replace = false,
            nowMs = 3_000L,
            muteCandidate = true
        ) as ReshootApplyOutcome.Applied
        assertEquals(listOf(1L, 2L, 3L), applied.before.filter { it.includeInEdit }.map { it.id })
        assertEquals(listOf(1L, 2L, 20L, 3L), applied.after.filter { it.includeInEdit }.map { it.id })
        assertEquals(listOf(1L, 2L, 20L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        val inserted = flow.store.getClip(20L)!!
        assertTrue(inserted.includeInEdit)
        assertEquals("补片静音", 0f, inserted.volumeGain, 0f)
        assertEquals(4, flow.store.clips.size) // 3 原片段 + 1 候选
        assertNull("确认后待办清理", flow.pending.find(1L))
        assertEquals(CaptureStage.USER_CONFIRMED, flow.journal.list().first { it.clipId == 20L }.stage)

        // 再次确认 / 旧回调：幂等拒绝，不重复插入
        val second = EditCommitOrchestrator.applyReshootAtomically(
            store = flow.store,
            pendingReshoots = flow.pending,
            journal = flow.journal,
            task = recovered.task,
            replace = false,
            nowMs = 3_100L,
            muteCandidate = true
        )
        assertEquals(ReshootRejection.ALREADY_INCLUDED, (second as ReshootApplyOutcome.Rejected).rejection)
        assertEquals(listOf(1L, 2L, 20L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        assertEquals(4, flow.store.clips.size)
        assertEquals(1, flow.store.insertClipCount) // 只插入过 1 个候选

        // 已入剪后再次返回核对：不重复插入
        val afterApply = evaluate(recovered.task, flow.store.getClips(1L), flow.store.getSubtitleCues(1L))
        assertEquals(ReturnStatus.CLEANUP, afterApply.status)
        assertEquals(ReturnReason.CANDIDATE_ALREADY_INCLUDED, afterApply.reason)

        // 再次重启：待办已清理
        flow.reopen()
        assertNull(flow.pending.find(1L))
        assertEquals(listOf(1L, 2L, 20L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
    }

    @Test
    fun cancelOrKeepAssetRestoresOriginalProjectAndKeepsNewMaterial() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val prefill = prefillFor(f)
        val task = taskFor(prefill, candidateId = null, taskId = "reshoot-1-200")
        captureCandidate(flow, task, ticketSeq = 2L, filePath = "/tmp/p03_reshoot_20.mp4")

        // 取消 / 仅存素材：清理待办、候选保留在素材库、时间线不变
        val withCandidate = flow.pending.find(1L)!!.toGuidedReshoot()
        EditCommitOrchestrator.keepReshootAsAsset(flow.pending, flow.journal, withCandidate, nowMs = 3_000L)
        assertNull(flow.pending.find(1L))
        assertNotNull("新拍素材保留在素材库", flow.store.getClip(20L))
        assertFalse(flow.store.getClip(20L)!!.includeInEdit)
        assertEquals(listOf(1L, 2L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
        assertEquals(CaptureStage.KEPT_AS_ASSET, flow.journal.list().first { it.clipId == 20L }.stage)

        // 重进项目：待办已清理，不会再次自动弹出
        flow.reopen()
        assertNull(flow.pending.find(1L))
        assertEquals(listOf(1L, 2L, 3L), flow.store.getClips(1L).filter { it.includeInEdit }.map { it.id })
    }

    @Test
    fun undoAfterQuoteReshootRestoresTimelineAndRemovesAssociation() = runBlocking {
        val f = fixture()
        val flow = FlowFixture()
        seedFlow(flow, f)
        val prefill = prefillFor(f)
        val task = taskFor(prefill, candidateId = null, taskId = "reshoot-1-300")
        captureCandidate(flow, task, ticketSeq = 3L)
        val recovered = flow.pending.find(1L)!!.toGuidedReshoot()
        val beforeClips = flow.store.getClips(1L)
        val beforeSnapshots = VersionCompareLogic.snapshotsFromClips(beforeClips)

        val applied = EditCommitOrchestrator.applyReshootAtomically(
            store = flow.store,
            pendingReshoots = flow.pending,
            journal = flow.journal,
            task = recovered,
            replace = false,
            nowMs = 3_000L,
            muteCandidate = true
        ) as ReshootApplyOutcome.Applied
        val candidate = applied.after.first { it.id == 20L }
        val window = QuotePictureEngine.effectiveWindow(candidate)
        val beforeMs = QuotePictureEngine.totalPlayDurationMs(applied.before)
        val afterMs = QuotePictureEngine.totalPlayDurationMs(applied.after)
        val association = QuotePictureEngine.buildReshootAssociation(
            context = prefill.context,
            projectId = 1L,
            candidateClipId = 20L,
            candidateRangeStartMs = window?.startMs ?: 0L,
            candidateRangeEndMs = window?.endMs ?: candidate.durationMs,
            candidateSpeed = candidate.speed,
            durationIncrementMs = (afterMs - beforeMs).coerceAtLeast(0L),
            candidateFilePath = candidate.filePath,
            nowMs = 4_000L
        )
        assertEquals("cue:22", association.quoteKey)
        assertEquals(22L, association.quoteCueId)

        // 撤销一次：恢复原时间线（候选退回素材库、顺序还原、音量还原），并移除原话↔补拍关联
        val restored: QuoteHistoryRestoreOutcome = QuoteInsertOrchestrator.restoreHistoryState(
            store = flow.store,
            projectId = 1L,
            snapshots = beforeSnapshots,
            appliedExtras = emptyList(),
            revertedExtras = listOf(TimelineStepExtras(quoteAssociations = listOf(association))),
            nowMs = 5_000L
        )
        assertTrue(restored is QuoteHistoryRestoreOutcome.Restored)
        assertTrue((restored as QuoteHistoryRestoreOutcome.Restored).removedAssociationIds.contains(association.associationId))
        val afterUndo = flow.store.getClips(1L)
        assertEquals(listOf(1L, 2L, 3L), afterUndo.filter { it.includeInEdit }.map { it.id })
        val backToAsset = afterUndo.first { it.id == 20L }
        assertFalse("撤销后新拍素材保留为素材但不入剪", backToAsset.includeInEdit)
        assertEquals("撤销恢复补片原音量", 1f, backToAsset.volumeGain, 0f)
        assertEquals(4, afterUndo.size)
        // 待办已清理，撤销后不会重新自动插入
        assertNull(flow.pending.find(1L))
    }
}
