package com.cuelens.app

import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.EditCommitStore
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.QuoteHistoryRestoreOutcome
import com.cuelens.app.data.QuoteInsertOrchestrator
import com.cuelens.app.data.QuoteInsertOutcome
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.quote.QuoteAssociationStore
import com.cuelens.app.quote.QuoteCandidate
import com.cuelens.app.quote.QuoteInsertAnchor
import com.cuelens.app.quote.QuoteInsertDraft
import com.cuelens.app.quote.QuoteLine
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteRejection
import com.cuelens.app.quote.QuoteSemantics
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 任务卡 04 · 原子提交 / 提交前复核 / 一次撤销与重做 / 共享源文件保护（JVM，内存与真实 SQLite 存储双跑）。
 */
class QuoteInsertOrchestratorTest {

    private data class Fixture(
        val project: ProjectEntity,
        val clips: List<ClipEntity>,
        val cues: List<SubtitleCueEntity>,
        val head: ClipEntity,
        val source: ClipEntity,
        val tail: ClipEntity,
        val line: QuoteLine,
        val candidate: QuoteCandidate,
        val draft: QuoteInsertDraft,
        val readable: Set<String>,
        val windowFile: File,
        val talkFile: File
    )

    private fun clip(
        id: Long,
        projectId: Long = 1L,
        filePath: String,
        durationMs: Long,
        timelineOrder: Int,
        trimStartMs: Long = 0L,
        trimEndMs: Long = durationMs,
        speed: Float = 1f,
        includeInEdit: Boolean = true,
        voiceNote: String = "",
        subtitleDraft: String = "",
        visualTags: String = "",
        manualRedactRegionsJson: String = "",
        thumbnailPath: String = ""
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = projectId,
        filePath = filePath,
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test-engine",
        voiceNote = voiceNote,
        capturedAt = 1_000L + id,
        timelineOrder = timelineOrder,
        includeInEdit = includeInEdit,
        selectionReason = "测试片段",
        subtitleDraft = subtitleDraft,
        thumbnailPath = thumbnailPath,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed,
        visualTags = visualTags,
        manualRedactRegionsJson = manualRedactRegionsJson
    )

    private fun cue(id: Long, clipId: Long, startMs: Long, endMs: Long, zh: String, en: String = ""): SubtitleCueEntity =
        SubtitleCueEntity(id = id, projectId = 1L, clipId = clipId, startMs = startMs, endMs = endMs, textZh = zh, textEn = en)

    private fun newTempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "cuelens_quote_test_${System.nanoTime()}").apply { mkdirs() }

    private fun baseCues(): List<SubtitleCueEntity> = listOf(
        cue(31L, 1L, 0L, 4_000L, "片头窗边空镜", "Window corner at the opening"),
        cue(21L, 2L, 0L, 2_000L, "窗边挺适合自习", "The window seat is good for studying"),
        cue(22L, 2L, 3_000L, 5_000L, "窗边挺适合自习", "The window seat is good for studying"),
        // 转折句跨过第二句句尾 5000ms：分割后左半 4200–5000、右半 5000–5600；撤销必须恢复为 4200–5600
        cue(24L, 2L, 4_200L, 5_600L, "门口那排也没看到插座"),
        cue(23L, 3L, 0L, 2_000L, "下一段")
    )

    private fun fixture(baseDir: File, sourceTrimEnd: Long = 8_000L): Fixture {
        val windowFile = File(baseDir, "window.mp4").apply { writeBytes(ByteArray(64) { 7 }) }
        val talkFile = File(baseDir, "talk.mp4").apply { writeBytes(ByteArray(64) { 9 }) }
        val nextFile = File(baseDir, "next.mp4").apply { writeBytes(ByteArray(64) { 11 }) }
        val project = ProjectEntity(
            id = 1L, title = "校园咖啡店（构造测试数据）", templateName = "CUSTOM", userIntent = "任务卡 04", updatedAt = 10_001L
        )
        val head = clip(
            1L, filePath = windowFile.absolutePath, durationMs = 4_000L, timelineOrder = 0,
            voiceNote = "片头窗边空镜", visualTags = "窗边,座位",
            manualRedactRegionsJson = "{\"regions\":[{\"id\":\"r1\"}]}", thumbnailPath = "${baseDir.absolutePath}/window_thumb.jpg"
        )
        val source = clip(
            2L, filePath = talkFile.absolutePath, durationMs = 8_000L, timelineOrder = 1, trimEndMs = sourceTrimEnd,
            voiceNote = "窗边挺适合自习，但我坐的那排没看到插座"
        )
        val tail = clip(3L, filePath = nextFile.absolutePath, durationMs = 4_000L, timelineOrder = 2, voiceNote = "下一段：走到靠墙那排")
        val clips = listOf(head, source, tail)
        val cues = baseCues()
        val readable = setOf(windowFile.absolutePath, talkFile.absolutePath, nextFile.absolutePath)
        val draft = draftFor(clips, cues, readable, sourceTrimEnd)
        val line = QuotePictureEngine.buildLines(clips, cues).first { it.key == "cue:22" }
        val candidate = QuotePictureEngine.buildCandidates(
            QuotePictureEngine.buildSearchIndex(clips = clips, cues = cues), source, "窗边 自习 插座", readable
        ).first { it.clipId == 1L }
        return Fixture(project, clips, cues, head, source, tail, line, candidate, draft, readable, windowFile, talkFile)
    }

    /** 依据给定片段 / 字幕（可以是 SQLite 自增后的真实字幕 id）重建「选第二句 + 片头候选」的草稿。 */
    private fun draftFor(clips: List<ClipEntity>, cues: List<SubtitleCueEntity>, readable: Set<String>, sourceTrimEnd: Long): QuoteInsertDraft {
        val lines = QuotePictureEngine.buildLines(clips, cues)
        val second = lines.first { it.kind.name == "TIMED_CUE" && it.clipId == 2L && it.textZh == "窗边挺适合自习" && it.sourceEndMs == 5_000L }
        val source = clips.first { it.id == 2L }
        val candidate = QuotePictureEngine.buildCandidates(
            QuotePictureEngine.buildSearchIndex(clips = clips, cues = cues), source, "窗边 自习 插座", readable
        ).first { it.clipId == 1L }
        return QuotePictureEngine.buildDraft(
            projectId = 1L, clips = clips, line = second, anchor = second.defaultSentenceEndAnchor,
            candidate = candidate, rangeStartMs = candidate.defaultRangeStartMs, rangeEndMs = candidate.defaultRangeEndMs,
            keywordsInput = "窗边 自习 插座"
        )
    }

    private fun draftFromSqlite(store: EditCommitStore, f: Fixture): QuoteInsertDraft = runBlocking {
        draftFor(store.getClips(1L), store.getSubtitleCues(1L), f.readable, 8_000L)
    }

    private fun seed(store: EditCommitStore, f: Fixture) {
        when (store) {
            is InMemoryEditCommitStore -> {
                store.seedProject(f.project); f.clips.forEach { store.seedClip(it) }; store.seedCues(f.cues)
            }
            is SqliteEditCommitStore -> {
                store.seedProject(f.project); f.clips.forEach { store.seedClip(it) }; store.seedCues(f.cues)
            }
            else -> error("unsupported store in tests")
        }
    }

    private fun apply(store: EditCommitStore, draft: QuoteInsertDraft, readable: Set<String>): QuoteInsertOutcome = runBlocking {
        QuoteInsertOrchestrator.applyQuoteInsertAtomically(store, draft, nowMs = 222_000L) { it in readable }
    }

    private fun restore(
        store: EditCommitStore,
        snapshots: List<ClipEditSnapshot>,
        applied: List<TimelineStepExtras>,
        reverted: List<TimelineStepExtras>
    ): QuoteHistoryRestoreOutcome = runBlocking {
        QuoteInsertOrchestrator.restoreHistoryState(store, projectId = 1L, snapshots = snapshots, appliedExtras = applied, revertedExtras = reverted, nowMs = 333_000L)
    }

    private fun snapshots(clips: List<ClipEntity>): List<ClipEditSnapshot> = VersionCompareLogic.snapshotsFromClips(clips)

    /** 与界面一致：改选插入点时按当前时间线重算相邻片段字段。 */
    private fun reanchor(draft: QuoteInsertDraft, clips: List<ClipEntity>, anchor: QuoteInsertAnchor?): QuoteInsertDraft {
        val neighbors = anchor?.let { QuotePictureEngine.neighborIds(clips, it) }
        return draft.copy(
            anchor = anchor,
            previousIncludedClipId = neighbors?.first,
            nextIncludedClipId = neighbors?.second
        )
    }

    private fun cuesOf(store: EditCommitStore, clipId: Long): List<SubtitleCueEntity> = runBlocking {
        store.getSubtitleCues(1L).filter { it.clipId == clipId }.sortedWith(compareBy({ it.startMs }, { it.endMs }))
    }

    private fun cueContent(cue: SubtitleCueEntity): List<Any> = listOf(cue.clipId, cue.startMs, cue.endMs, cue.textZh, cue.textEn)

    private fun clipShape(c: ClipEntity): List<Any?> = listOf(
        c.id, c.projectId, c.slotId, c.filePath, c.durationMs, c.timelineOrder, c.includeInEdit,
        c.trimStartMs, c.trimEndMs, c.speed, c.userLocked, c.subtitleDraft, c.subtitleEn,
        c.selectionReason, c.transitionType, c.voiceoverText, c.voiceoverPath, c.manualRedactRegionsJson,
        c.audioFadeInMs, c.audioFadeOutMs
    )

    private fun clipById(store: EditCommitStore, id: Long): ClipEntity? = runBlocking { store.getClip(id) }

    private fun clipsOf(store: EditCommitStore): List<ClipEntity> = runBlocking { store.getClips(1L) }

    private fun extrasOf(outcome: QuoteInsertOutcome.Applied): TimelineStepExtras = TimelineStepExtras(
        createdClips = outcome.createdClips,
        createdClipCues = outcome.createdClipCues,
        cueRewrites = listOfNotNull(outcome.cueRewrite),
        quoteAssociations = listOf(outcome.association)
    )

    // ------------------------------------------------------------------

    @Test
    fun acceptanceApplyOnceUndoOnceRedoOnceKeepsHeadAndSourceFile() {
        val dir = newTempDir()
        val f = fixture(dir)
        val store = InMemoryEditCommitStore()
        seed(store, f)
        val assocStore = QuoteAssociationStore(InMemoryKeyValueStore())
        val beforeSnapshots = snapshots(f.clips)

        // 1) 确认一次
        val outcome = apply(store, f.draft, f.readable)
        assertTrue("expected Applied but was $outcome", outcome is QuoteInsertOutcome.Applied)
        val applied = outcome as QuoteInsertOutcome.Applied
        val after = applied.after
        assertEquals(5, after.size)
        assertEquals(2, applied.createdClips.size)
        val refClip = applied.createdClips.first { it.filePath == f.windowFile.absolutePath }
        val rightClip = applied.createdClips.first { it.filePath == f.talkFile.absolutePath }
        assertEquals(listOf(1L, 2L, refClip.id, rightClip.id, 3L), after.map { it.id })
        assertEquals(listOf(0, 1, 2, 3, 4), after.map { it.timelineOrder })

        // 片头位置和原文件不变（候选原引用整行不变）；新增引用只在第二句之后
        assertEquals(f.head, after.first { it.id == 1L })
        val left = after.first { it.id == 2L }
        assertEquals(5_000L, left.trimEndMs)
        assertEquals("窗边挺适合自习", left.subtitleDraft)
        assertEquals(5_000L, rightClip.trimStartMs)
        assertEquals(8_000L, rightClip.trimEndMs)
        assertEquals("门口那排也没看到插座", rightClip.subtitleDraft)
        val afterTail = after.first { it.id == 3L }
        assertEquals(4, afterTail.timelineOrder)
        assertEquals(f.tail.copy(timelineOrder = 4), afterTail)
        // 新增引用：来自片头文件、裁剪 0–4s、时间线顺序 2（第二句句尾之后）、脱敏随源复制
        assertEquals(f.windowFile.absolutePath, refClip.filePath)
        assertEquals(0L, refClip.trimStartMs)
        assertEquals(4_000L, refClip.trimEndMs)
        assertEquals(2, refClip.timelineOrder)
        assertTrue(refClip.includeInEdit)
        assertNull(refClip.slotId)
        assertEquals("NONE", refClip.transitionType)
        assertEquals(f.head.manualRedactRegionsJson, refClip.manualRedactRegionsJson)
        assertEquals("片头窗边空镜", refClip.subtitleDraft)
        // 时间线全局位置：片头 0–4s，第二句句尾 9s 处开始新增引用
        val windows = QuotePictureEngine.timelineWindows(after)
        assertEquals(0L, windows.first { it.clip.id == 1L }.globalStartMs)
        assertEquals(9_000L, windows.first { it.clip.id == refClip.id }.globalStartMs)
        assertEquals(13_000L, windows.first { it.clip.id == refClip.id }.globalEndMs)

        // 字幕：原话片段按分割点重排（跨句尾的转折句被拆到前后两段）；候选原引用与后续片段字幕未改动
        val leftCues = cuesOf(store, 2L)
        assertEquals(
            listOf(0L to 2_000L, 3_000L to 5_000L, 4_200L to 5_000L),
            leftCues.map { it.startMs to it.endMs }
        )
        assertEquals(listOf("窗边挺适合自习", "窗边挺适合自习", "门口那排也没看到插座"), leftCues.map { it.textZh })
        assertEquals(listOf(0L to 4_000L), cuesOf(store, 1L).map { it.startMs to it.endMs })
        assertEquals("片头窗边空镜", cuesOf(store, 1L).first().textZh)
        assertEquals(listOf(0L to 4_000L), cuesOf(store, refClip.id).map { it.startMs to it.endMs })
        assertEquals(listOf(5_000L to 5_600L), cuesOf(store, rightClip.id).map { it.startMs to it.endMs })
        assertEquals("门口那排也没看到插座", cuesOf(store, rightClip.id).first().textZh)
        assertEquals(listOf(0L to 2_000L), cuesOf(store, 3L).map { it.startMs to it.endMs })

        // 一次动作、一次撤销载荷、一次 07 关联
        val extras = extrasOf(applied)
        assertEquals(setOf(rightClip.id, refClip.id), extras.createdClips.map { it.id }.toSet())
        val rewrite = applied.cueRewrite!!
        assertEquals(2L, rewrite.clipId)
        assertEquals(listOf(21L, 22L, 24L), rewrite.before.map { it.id })
        assertEquals(3, rewrite.after.size)
        val assoc = applied.association
        assertEquals(refClip.id, assoc.insertedClipId)
        assertEquals(1L, assoc.projectId)
        assertEquals("cue:22", assoc.quoteKey)
        assertEquals(22L, assoc.quoteCueId)
        assertEquals(2L, assoc.quoteClipId)
        assertEquals("TIMED_CUE", assoc.quoteKind)
        assertEquals("SENTENCE_END", assoc.anchorKind)
        assertEquals(2L, assoc.anchorClipId)
        assertEquals(5_000L, assoc.splitSourceMs)
        assertEquals(0L, assoc.insertedRangeStartMs)
        assertEquals(4_000L, assoc.insertedRangeEndMs)
        assertEquals(1L, assoc.candidateSourceClipId)
        assertEquals(f.windowFile.absolutePath, assoc.candidateFilePath)
        assertEquals(QuoteSemantics.INSERT_AFTER_QUOTE, assoc.semantics)
        assertEquals(1, assoc.semanticsVersion)
        assertEquals("窗边 自习 插座", assoc.queryKeywords)
        assertTrue(assoc.matchSources.contains("SUBTITLE"))

        // 时长增加量与实际试放一致
        val beforeTotal = QuotePictureEngine.totalPlayDurationMs(applied.before)
        val afterTotal = QuotePictureEngine.totalPlayDurationMs(after)
        assertEquals(16_000L, beforeTotal)
        assertEquals(20_000L, afterTotal)
        assertEquals(4_000L, applied.incrementMs)
        assertEquals(4_000L, afterTotal - beforeTotal)
        assertEquals(assoc.durationIncrementMs, afterTotal - beforeTotal)
        val preview = QuotePictureEngine.buildPreviewPlan(
            clips = f.clips, cues = f.cues, candidate = f.head, quoteText = f.line.displayText,
            anchor = QuoteInsertAnchor.SentenceEnd(2L, 5_000L), rangeStartMs = 0L, rangeEndMs = 4_000L, readableFiles = f.readable
        )
        assertEquals(applied.incrementMs, preview.selectedPlayMs)

        // 07 关联写入后可被复用
        assocStore.save(assoc)
        assertEquals(assoc, assocStore.findForInsertedClip(refClip.id))
        assertEquals(listOf(assoc), assocStore.list(1L))

        // 2) 确认一次：同一个草稿再次确认不会重复插入
        val again = apply(store, f.draft, f.readable)
        assertTrue(again is QuoteInsertOutcome.Rejected)
        assertEquals(QuoteRejection.QUOTE_CHANGED, (again as QuoteInsertOutcome.Rejected).rejection)
        assertEquals(5, clipsOf(store).size)
        assertEquals(7, runBlocking { store.getSubtitleCues(1L).size })

        // 3) 撤销一次恢复：新建引用与后半段被移除，原话裁剪 / 字幕 / 顺序恢复，关联移除，文件仍在
        val afterSnapshots = snapshots(after)
        val undo = restore(store, beforeSnapshots, applied = emptyList(), reverted = listOf(extras))
        assertTrue("expected Restored but was $undo", undo is QuoteHistoryRestoreOutcome.Restored)
        val undone = undo as QuoteHistoryRestoreOutcome.Restored
        assertEquals(setOf(rightClip.id, refClip.id), undone.deletedClipIds.toSet())
        assertTrue(undone.recreatedClipIds.isEmpty())
        assertEquals(listOf(2L), undone.cueClipIds)
        assertEquals(listOf(assoc.associationId), undone.removedAssociationIds)
        assocStore.removeByIds(undone.removedAssociationIds)
        assertNull(assocStore.findForInsertedClip(refClip.id))
        val afterUndo = clipsOf(store)
        assertEquals(listOf(1L, 2L, 3L), afterUndo.map { it.id })
        assertEquals(listOf(0, 1, 2), afterUndo.map { it.timelineOrder })
        assertEquals(f.head, afterUndo.first { it.id == 1L })
        assertEquals(f.source, afterUndo.first { it.id == 2L })
        assertEquals(f.tail, afterUndo.first { it.id == 3L })
        // 撤销后字幕按改前内容恢复：跨句尾的转折句恢复为 4200–5600，右半段字幕随新建片段删除
        val undoLeftCues = cuesOf(store, 2L)
        assertEquals(
            listOf(0L to 2_000L, 3_000L to 5_000L, 4_200L to 5_600L),
            undoLeftCues.map { it.startMs to it.endMs }
        )
        assertEquals("门口那排也没看到插座", undoLeftCues.last().textZh)
        assertTrue(cuesOf(store, rightClip.id).isEmpty())
        assertTrue(cuesOf(store, refClip.id).isEmpty())
        assertEquals(1, cuesOf(store, 1L).size)
        assertEquals(1, cuesOf(store, 3L).size)
        assertEquals(5, runBlocking { store.getSubtitleCues(1L).size })
        // 源文件未被删除 / 修改；共享引用仍在时间线中（片头 + 原话前半等）
        assertTrue(f.windowFile.exists() && f.windowFile.length() == 64L)
        assertTrue(f.talkFile.exists() && f.talkFile.length() == 64L)
        assertTrue(QuotePictureEngine.isSharedByOtherReference(after, refClip))
        assertTrue(QuotePictureEngine.isSharedByOtherReference(after, rightClip))

        // 4) 重做一次：按原 id 重建新建片段、字幕与关联，恢复采用后的完整状态
        val redo = restore(store, afterSnapshots, applied = listOf(extras), reverted = emptyList())
        assertTrue("expected Restored but was $redo", redo is QuoteHistoryRestoreOutcome.Restored)
        val redone = redo as QuoteHistoryRestoreOutcome.Restored
        assertTrue(redone.deletedClipIds.isEmpty())
        assertEquals(setOf(rightClip.id, refClip.id), redone.recreatedClipIds.toSet())
        assertEquals(listOf(2L), redone.cueClipIds)
        assertEquals(listOf(assoc), redone.savedAssociations)
        val afterRedo = clipsOf(store)
        assertEquals(after.map { clipShape(it) }, afterRedo.map { clipShape(it) })
        val redoLeftCues = cuesOf(store, 2L)
        assertEquals(
            listOf(0L to 2_000L, 3_000L to 5_000L, 4_200L to 5_000L),
            redoLeftCues.map { it.startMs to it.endMs }
        )
        assertEquals(leftCues.map { cueContent(it) }, redoLeftCues.map { cueContent(it) })
        assertEquals(1, cuesOf(store, refClip.id).size)
        assertEquals(listOf(5_000L to 5_600L), cuesOf(store, rightClip.id).map { it.startMs to it.endMs })
        assertEquals(7, runBlocking { store.getSubtitleCues(1L).size })
        redone.savedAssociations.forEach { assocStore.save(it) }
        assertEquals(assoc, assocStore.findForInsertedClip(refClip.id))
        assertTrue(f.windowFile.exists() && f.talkFile.exists())
    }

    @Test
    fun preSubmitChecksRejectWithoutTouchingTimeline() {
        val dir = newTempDir()
        fun fresh(): Pair<Fixture, InMemoryEditCommitStore> {
            val f = fixture(dir)
            return f to InMemoryEditCommitStore().also { seed(it, f) }
        }

        // 未选插入点
        run {
            val (f, store) = fresh()
            val before = clipsOf(store).map { clipShape(it) }
            val outcome = apply(store, f.draft.copy(anchor = null), f.readable)
            assertEquals(QuoteRejection.ANCHOR_REQUIRED, (outcome as QuoteInsertOutcome.Rejected).rejection)
            assertEquals(before, clipsOf(store).map { clipShape(it) })
            assertEquals(3, cuesOf(store, 2L).size)
        }
        // 原话片段锁定
        run {
            val (f, store) = fresh()
            runBlocking { store.updateClip(f.source.copy(userLocked = true)) }
            val before = clipsOf(store).map { clipShape(it) }
            val outcome = apply(store, f.draft, f.readable)
            assertEquals(QuoteRejection.SOURCE_LOCKED, (outcome as QuoteInsertOutcome.Rejected).rejection)
            assertEquals(before, clipsOf(store).map { clipShape(it) })
        }
        // 原话文本被改
        run {
            val (f, store) = fresh()
            runBlocking {
                store.replaceSubtitleCuesForClip(1L, 2L, f.cues.filter { it.clipId == 2L }.map {
                    if (it.id == 22L) it.copy(textZh = "窗边挺适合自习！") else it
                })
            }
            val before = clipsOf(store).map { clipShape(it) }
            val outcome = apply(store, f.draft, f.readable)
            assertEquals(QuoteRejection.QUOTE_CHANGED, (outcome as QuoteInsertOutcome.Rejected).rejection)
            assertEquals(before, clipsOf(store).map { clipShape(it) })
            assertEquals(3, cuesOf(store, 2L).size)
        }
        // 候选文件不可读
        run {
            val (f, store) = fresh()
            val outcome = apply(store, f.draft, f.readable - f.windowFile.absolutePath)
            assertEquals(QuoteRejection.CANDIDATE_UNREADABLE, (outcome as QuoteInsertOutcome.Rejected).rejection)
            assertEquals(3, clipsOf(store).size)
        }
        // 范围过短 / 越界
        run {
            val (f, store) = fresh()
            val outcome = apply(store, f.draft.copy(rangeStartMs = 3_700L, rangeEndMs = 4_000L), f.readable)
            assertEquals(QuoteRejection.RANGE_INVALID, (outcome as QuoteInsertOutcome.Rejected).rejection)
            val outcome2 = apply(store, f.draft.copy(rangeEndMs = 4_001L), f.readable)
            assertEquals(QuoteRejection.RANGE_INVALID, (outcome2 as QuoteInsertOutcome.Rejected).rejection)
            assertEquals(3, clipsOf(store).size)
        }
        // 跨工程 / 工程不存在
        run {
            val (f, store) = fresh()
            val outcome = apply(store, f.draft.copy(projectId = 2L), f.readable)
            assertEquals(QuoteRejection.PROJECT_MISSING, (outcome as QuoteInsertOutcome.Rejected).rejection)
            assertEquals(3, clipsOf(store).size)
        }
        // 相邻片段变化（移动交换）
        run {
            val (f, store) = fresh()
            runBlocking {
                store.updateClip(f.source.copy(timelineOrder = 2))
                store.updateClip(f.tail.copy(timelineOrder = 1))
            }
            val outcome = apply(store, f.draft, f.readable)
            assertEquals(QuoteRejection.NEIGHBORS_CHANGED, (outcome as QuoteInsertOutcome.Rejected).rejection)
        }
        // 工程时间线变化（后续片段裁剪）
        run {
            val (f, store) = fresh()
            runBlocking { store.updateClip(f.tail.copy(trimStartMs = 500L)) }
            val outcome = apply(store, f.draft, f.readable)
            assertEquals(QuoteRejection.PROJECT_CHANGED, (outcome as QuoteInsertOutcome.Rejected).rejection)
            assertEquals(3, clipsOf(store).size)
        }
        // 句子被剪掉
        run {
            val (f, store) = fresh()
            runBlocking { store.updateClip(f.source.copy(trimEndMs = 2_500L)) }
            val outcome = apply(store, f.draft, f.readable)
            assertEquals(QuoteRejection.QUOTE_CUT_AWAY, (outcome as QuoteInsertOutcome.Rejected).rejection)
            assertEquals(3, clipsOf(store).size)
        }
    }

    @Test
    fun failedTransactionRollsBackOnInMemoryAndSqliteStores() {
        val dir = newTempDir()
        // 内存存储：各写入步骤失败都整体回滚
        run {
            val f = fixture(dir)
            val store = InMemoryEditCommitStore().also { seed(it, f) }
            val originalClips = clipsOf(store).map { clipShape(it) }
            val originalCues = runBlocking { store.getSubtitleCues(1L) }.map { cueContent(it) }
            for (op in listOf("updateClips", "insertClip", "replaceSubtitleCuesForClip")) {
                store.failOn = op
                val outcome = apply(store, f.draft, f.readable)
                assertTrue("failOn=$op should fail, got $outcome", outcome is QuoteInsertOutcome.Failed)
                assertEquals("failOn=$op clips changed", originalClips, clipsOf(store).map { clipShape(it) })
                assertEquals("failOn=$op cues changed", originalCues, runBlocking { store.getSubtitleCues(1L) }.map { cueContent(it) })
                assertEquals(10_001L, runBlocking { store.getProject(1L) }!!.updatedAt)
            }
            // 失败后存储仍可正常提交
            assertTrue(apply(store, f.draft, f.readable) is QuoteInsertOutcome.Applied)
            assertEquals(5, clipsOf(store).size)
        }
        // 真实 SQLite：事务回滚 + 撤销 / 重做（按原 id 重建）
        SqliteEditCommitStore().use { store ->
            val f = fixture(dir)
            seed(store, f)
            val draft = draftFromSqlite(store, f)
            val storedClips = clipsOf(store)
            val beforeSnapshots = snapshots(storedClips)
            val beforeCueRows = runBlocking { store.getSubtitleCues(1L) }.map { cueContent(it) }.sortedBy { it.toString() }
            store.failOn = "replaceSubtitleCuesForClip"
            val failed = apply(store, draft, f.readable)
            assertTrue("expected Failed but was $failed", failed is QuoteInsertOutcome.Failed)
            assertEquals(3, clipsOf(store).size)
            assertEquals(beforeCueRows, runBlocking { store.getSubtitleCues(1L) }.map { cueContent(it) }.sortedBy { it.toString() })
            assertEquals(3, store.countRows("clips"))
            assertEquals(5, store.countRows("subtitle_cues"))

            val applied = apply(store, draft, f.readable)
            assertTrue("expected Applied but was $applied", applied is QuoteInsertOutcome.Applied)
            applied as QuoteInsertOutcome.Applied
            assertEquals(5, store.countRows("clips"))
            assertEquals(7, store.countRows("subtitle_cues"))
            val afterSnapshots = snapshots(applied.after)
            val extras = extrasOf(applied)
            val refId = applied.association.insertedClipId
            val rightId = extras.createdClips.first { it.filePath == f.talkFile.absolutePath }.id

            val undo = restore(store, beforeSnapshots, applied = emptyList(), reverted = listOf(extras))
            assertTrue("expected Restored but was $undo", undo is QuoteHistoryRestoreOutcome.Restored)
            undo as QuoteHistoryRestoreOutcome.Restored
            assertEquals(setOf(refId, rightId), undo.deletedClipIds.toSet())
            assertEquals(listOf(2L), undo.cueClipIds)
            assertEquals(3, store.countRows("clips"))
            assertEquals(5, store.countRows("subtitle_cues"))
            assertEquals(listOf(1L, 2L, 3L), clipsOf(store).map { it.id })
            assertEquals(storedClips.first { it.id == 2L }, clipById(store, 2L))
            val undoneCues = runBlocking { store.getSubtitleCues(1L) }.map { cueContent(it) }.sortedBy { it.toString() }
            assertEquals(beforeCueRows, undoneCues)

            val redo = restore(store, afterSnapshots, applied = listOf(extras), reverted = emptyList())
            assertTrue("expected Restored but was $redo", redo is QuoteHistoryRestoreOutcome.Restored)
            redo as QuoteHistoryRestoreOutcome.Restored
            assertEquals(setOf(refId, rightId), redo.recreatedClipIds.toSet())
            assertEquals(listOf(2L), redo.cueClipIds)
            assertEquals(5, store.countRows("clips"))
            assertEquals(7, store.countRows("subtitle_cues"))
            assertEquals(applied.after.map { clipShape(it) }, clipsOf(store).map { clipShape(it) })
            assertEquals(f.windowFile.absolutePath, clipById(store, refId)!!.filePath)
            assertTrue(f.windowFile.exists() && f.talkFile.exists())
        }
    }

    @Test
    fun nearestCutAndChosenAnchorsInsertWithoutSplittingOrTouchingExistingClips() {
        val dir = newTempDir()
        // 句尾距末尾不足 0.5s：没有默认锚点；用户选「本段末尾（最近剪切点）」
        run {
            val f = fixture(dir, sourceTrimEnd = 5_400L)
            val store = InMemoryEditCommitStore().also { seed(it, f) }
            assertNull(f.draft.anchor)
            val chosen = reanchor(f.draft, f.clips, QuoteInsertAnchor.AfterClip(2L))
            val outcome = apply(store, chosen, f.readable)
            assertTrue("expected Applied but was $outcome", outcome is QuoteInsertOutcome.Applied)
            val applied = outcome as QuoteInsertOutcome.Applied
            assertEquals(1, applied.createdClips.size)
            val ref = applied.createdClips.first()
            assertNull(applied.cueRewrite)
            assertEquals(listOf(1L, 2L, ref.id, 3L), applied.after.map { it.id })
            // 任何既有片段都未被改动（仅后续片段顺序 2→3）；原话片段与字幕保持原样
            assertEquals(f.source, applied.after.first { it.id == 2L })
            assertEquals(f.tail.copy(timelineOrder = 3), applied.after.first { it.id == 3L })
            assertEquals(listOf(3L), applied.plan.existingUpdates.map { it.id })
            assertEquals(
                listOf(0L to 2_000L, 3_000L to 5_000L, 4_200L to 5_600L),
                cuesOf(store, 2L).map { it.startMs to it.endMs }
            )
            assertEquals(4_000L, applied.incrementMs)
            val assoc = applied.association
            assertEquals("AFTER_CLIP", assoc.anchorKind)
            assertEquals(2L, assoc.anchorClipId)
            assertNull(assoc.splitSourceMs)
            assertEquals(ref.id, assoc.insertedClipId)
            // 试放前后各 2 秒
            val preview = QuotePictureEngine.buildPreviewPlan(
                f.clips, f.cues, f.head, f.line.displayText, QuoteInsertAnchor.AfterClip(2L), 0L, 4_000L, f.readable
            )
            assertEquals(2_000L, preview.beforePlayMs)
            assertEquals(2_000L, preview.afterPlayMs)
            assertEquals(applied.incrementMs, preview.selectedPlayMs)
        }
        // 用户另选：插在后续片段之后
        run {
            val f = fixture(dir)
            val store = InMemoryEditCommitStore().also { seed(it, f) }
            val outcome = apply(store, reanchor(f.draft, f.clips, QuoteInsertAnchor.AfterClip(3L)), f.readable)
            val applied = outcome as QuoteInsertOutcome.Applied
            assertEquals(listOf(1L, 2L, 3L, applied.createdClips.first().id), applied.after.map { it.id })
            assertEquals(1, applied.createdClips.size)
            assertNull(applied.cueRewrite)
            assertEquals(f.source, applied.after.first { it.id == 2L })
            assertEquals("AFTER_CLIP", applied.association.anchorKind)
            assertEquals(3L, applied.association.anchorClipId)
            assertEquals(4_000L, applied.incrementMs)
        }
    }

    @Test
    fun legacyUndoBehaviorAndHistoryJumpCoexistWithCreatedSteps() {
        val dir = newTempDir()
        val f = fixture(dir)
        val store = InMemoryEditCommitStore().also { seed(it, f) }
        // 先放一段无关素材（素材库片段 9）：旧式撤销（无附加载荷）不会删除快照里没有的片段
        runBlocking { store.seedClip(clip(9L, filePath = "${dir.absolutePath}/library.mp4", durationMs = 3_000L, timelineOrder = 9, includeInEdit = false)) }
        val before = clipsOf(store)
        val outcome = apply(store, f.draft, f.readable)
        val applied = outcome as QuoteInsertOutcome.Applied
        val extras = extrasOf(applied)
        val afterQuote = applied.after
        assertEquals(6, afterQuote.size)
        val legacyBefore = snapshots(afterQuote)

        // 后续普通步骤：改后续片段 trimStart 500ms（旧式快照步骤，无附加载荷）
        runBlocking { store.updateClip(afterQuote.first { it.id == 3L }.copy(trimStartMs = 500L)) }
        val legacyAfterClips = clipsOf(store)
        val legacyAfter = snapshots(legacyAfterClips)

        // 撤销普通步骤：只恢复快照；原话插入的片段与关联保留
        val undoLegacy = restore(store, legacyBefore, applied = listOf(extras), reverted = emptyList()) as QuoteHistoryRestoreOutcome.Restored
        assertTrue(undoLegacy.deletedClipIds.isEmpty())
        assertEquals(0L, clipById(store, 3L)!!.trimStartMs)
        assertEquals(6, clipsOf(store).size)
        assertEquals(listOf(applied.association), undoLegacy.savedAssociations)
        assertEquals(1, cuesOf(store, applied.association.insertedClipId).size)

        // 跳到插入之前：新建片段被移除、快照回到插入前、素材库片段 9 仍保留（旧行为）
        val jumpBack = restore(store, snapshots(before), applied = emptyList(), reverted = listOf(extras)) as QuoteHistoryRestoreOutcome.Restored
        val createdIds = applied.createdClips.map { it.id }.toSet()
        assertEquals(createdIds, jumpBack.deletedClipIds.toSet())
        assertEquals(setOf(1L, 2L, 3L, 9L), clipsOf(store).map { it.id }.toSet())
        assertNull(clipById(store, applied.association.insertedClipId))
        assertEquals(snapshots(before), snapshots(clipsOf(store)))
        assertEquals(8_000L, clipById(store, 2L)!!.trimEndMs)
        assertEquals(3, cuesOf(store, 2L).size)
        assertEquals(5_600L, cuesOf(store, 2L).last().endMs)
        assertEquals(1, cuesOf(store, 1L).size)
        assertTrue(cuesOf(store, applied.association.insertedClipId).isEmpty())

        // 跳到普通步骤之后：按原 id 重建新建片段、快照字段与字幕恢复，后续 trim 500 也恢复
        val jumpForward = restore(store, legacyAfter, applied = listOf(extras), reverted = emptyList()) as QuoteHistoryRestoreOutcome.Restored
        assertEquals(createdIds, jumpForward.recreatedClipIds.toSet())
        assertEquals(6, clipsOf(store).size)
        assertEquals(legacyAfterClips.map { clipShape(it) }, clipsOf(store).map { clipShape(it) })
        assertEquals(500L, clipById(store, 3L)!!.trimStartMs)
        assertEquals(
            listOf(0L to 2_000L, 3_000L to 5_000L, 4_200L to 5_000L),
            cuesOf(store, 2L).map { it.startMs to it.endMs }
        )
        assertEquals(1, cuesOf(store, applied.association.insertedClipId).size)
        val rightId = applied.createdClips.first { it.filePath == f.talkFile.absolutePath }.id
        assertEquals(listOf(5_000L to 5_600L), cuesOf(store, rightId).map { it.startMs to it.endMs })
        assertEquals(listOf(applied.association), jumpForward.savedAssociations)
    }

    @Test
    fun deletingCreatedReferenceNeverDeletesSharedSourceFile() {
        val dir = newTempDir()
        val f = fixture(dir)
        val store = InMemoryEditCommitStore().also { seed(it, f) }
        val applied = apply(store, f.draft, f.readable) as QuoteInsertOutcome.Applied
        val ref = applied.createdClips.first { it.filePath == f.windowFile.absolutePath }
        val right = applied.createdClips.first { it.filePath == f.talkFile.absolutePath }
        val after = applied.after
        // 删除任一引用之前，均存在其它引用共享同一源文件
        assertTrue(QuotePictureEngine.isSharedByOtherReference(after, ref))
        assertTrue(QuotePictureEngine.isSharedByOtherReference(after, after.first { it.id == 1L }))
        assertTrue(QuotePictureEngine.isSharedByOtherReference(after, after.first { it.id == 2L }))
        assertTrue(QuotePictureEngine.isSharedByOtherReference(after, right))

        // 仅删除数据库引用（模拟删除补充画面引用）：只删库记录，不触碰源文件
        runBlocking {
            store.replaceSubtitleCuesForClip(1L, ref.id, emptyList())
            store.deleteClip(ref.id)
        }
        assertTrue(f.windowFile.exists() && f.windowFile.length() == 64L)
        assertTrue(clipsOf(store).none { it.id == ref.id })
        assertNotNull(clipById(store, 1L)) // 片头原引用仍在
        assertTrue(f.talkFile.exists())

        // 撤销插入：其余新建片段被删除，文件同样保持
        val extras = extrasOf(applied)
        val undo = restore(store, snapshots(f.clips), applied = emptyList(), reverted = listOf(extras)) as QuoteHistoryRestoreOutcome.Restored
        assertEquals(listOf(right.id), undo.deletedClipIds)
        assertTrue(f.windowFile.exists() && f.windowFile.length() == 64L)
        assertTrue(f.talkFile.exists() && f.talkFile.length() == 64L)
        assertNull(clipById(store, right.id))
        assertEquals(3, clipsOf(store).size)
    }
}
