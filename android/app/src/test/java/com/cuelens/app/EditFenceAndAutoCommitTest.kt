package com.cuelens.app

import com.cuelens.app.data.EditCommitOrchestrator
import com.cuelens.app.data.EditCommitStore
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edit.BackgroundAnalysisToken
import com.cuelens.app.edit.LateWriteReason
import com.cuelens.app.edit.PendingSuggestionStore
import com.cuelens.app.edit.TranscriptionSuggestionCue
import com.cuelens.app.edit.UserEditFenceStore
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactManualGuardStore
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.factledger.CrossFactResolution
import com.cuelens.app.factledger.FactLedgerCodec
import com.cuelens.app.factledger.FactLedgerEngine
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.ShotType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 01 · 后台分析围栏 + 自动听写提交回归测试（纯 JVM）。
 *
 * 覆盖：延迟回写只作为可选建议、人工编辑第二句字幕/主动清空、任务代次与项目/素材校验、
 * 波形与视觉标签按列更新与编辑交错、字幕 + 事实 + 账本同事务失败回滚与重试。
 */
class EditFenceAndAutoCommitTest {

    private val projectId = 1L
    private val clipId = 10L
    private val cue1 = TranscriptionSuggestionCue(0L, 1_500L, "拿铁18元")
    private val cue2 = TranscriptionSuggestionCue(1_600L, 3_000L, "就在老街咖啡馆")
    private val voiceText = "拿铁18元，就在老街咖啡馆"

    private class Fixture {
        val store = InMemoryEditCommitStore()
        val kv = InMemoryKeyValueStore()
        val fence = UserEditFenceStore(kv)
        val suggestions = PendingSuggestionStore(kv)
        val guards = FactManualGuardStore(kv)
    }

    private fun seededFixture(): Fixture {
        val f = Fixture()
        f.store.seedProject(testProject(projectId))
        f.store.seedSlot(testSlot(1L, projectId, orderIndex = 0, shotType = ShotType.WIDE))
        f.store.seedSlot(testSlot(2L, projectId, orderIndex = 1, shotType = ShotType.TALKING))
        f.store.seedClip(
            testClip(
                id = clipId,
                projectId = projectId,
                filePath = "/tmp/asr_10.mp4",
                shotType = ShotType.TALKING,
                timelineOrder = 0
            )
        )
        return f
    }

    private suspend fun commit(
        f: Fixture,
        token: BackgroundAnalysisToken,
        voice: String = voiceText,
        cues: List<TranscriptionSuggestionCue> = listOf(cue1, cue2),
        nowMs: Long = 5_000L
    ) = EditCommitOrchestrator.commitAutoTranscription(
        store = f.store,
        fence = f.fence,
        suggestions = f.suggestions,
        guardStore = f.guards,
        token = token,
        payload = EditCommitOrchestrator.AutoTranscriptionPayload(voice, cues),
        nowMs = nowMs
    )

    private suspend fun EditCommitStore.cuesFor(project: Long, clip: Long): List<SubtitleCueEntity> =
        getSubtitleCues(project).filter { it.clipId == clip }

    // ------------------------------------------------------------------
    // 1) 正常提交：场记 + 字幕 + 事实 + 分镜在同一事务
    // ------------------------------------------------------------------

    @Test
    fun autoTranscriptionAppliesAtomicallyWhenUserDidNotEdit() = runBlocking {
        val f = seededFixture()
        val token = f.fence.beginAnalysisTask(projectId, clipId)
        val outcome = commit(f, token)

        assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied)
        val applied = outcome as EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied
        assertEquals(clipId, applied.clipId)
        assertEquals(2, applied.cueCount)
        assertEquals(2, applied.factRowCount)
        assertEquals("一次提交只开一个事务", 1, f.store.transactionCount)

        val clip = f.store.getClip(clipId)!!
        assertEquals(voiceText, clip.voiceNote)
        assertEquals("拿铁18元", clip.subtitleDraft)
        val cues = f.store.cuesFor(projectId, clipId)
        assertEquals(listOf("拿铁18元", "就在老街咖啡馆"), cues.map { it.textZh })
        assertEquals(listOf(0L, 1_600L), cues.map { it.startMs })
        assertTrue("口述分镜应标记完成", f.store.getSlots(projectId).first { it.id == 2L }.isCompleted)

        val facts = f.store.getFactChecks(projectId)
        assertEquals(2, facts.size)
        val price = facts.first { it.category == FactCategory.PRICE.name }
        assertEquals("18元", price.valueText)
        assertEquals(clipId, price.sourceClipId)
        assertEquals(FactSourceTypes.VOICE, price.sourceType)
        assertFalse("新抽取事实仍待用户核对", price.verified)
        val place = facts.first { it.category == FactCategory.PLACE.name }
        assertEquals("老街咖啡馆", place.valueText)
        assertEquals(clipId, place.sourceClipId)
        assertTrue(f.suggestions.list(projectId).isEmpty())
    }

    @Test
    fun mediumClipWithVoiceKeepsObservedSizeAndInfersTalkingPurpose() = runBlocking {
        val f = seededFixture()
        f.store.seedClip(
            testClip(
                id = 11L,
                projectId = projectId,
                filePath = "/tmp/asr_11.mp4",
                shotType = ShotType.MEDIUM,
                timelineOrder = 1
            )
        )
        val token = f.fence.beginAnalysisTask(projectId, 11L)
        val outcome = commit(f, token, voice = "拿铁18元", cues = listOf(cue1))
        assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied)
        val clip = f.store.getClip(11L)!!
        // 任务卡 02：中景可同时有口述——实际观测景别保留为 MEDIUM，口述只作为叙事用途（自动推断，待用户确认）。
        assertEquals("场记不应改写实际观测景别", ShotType.MEDIUM.name, clip.shotType)
        assertEquals("拿铁18元", clip.subtitleDraft)
        val profile = com.cuelens.app.edge.ShotGoalEngine.profileOf(clip)
        assertEquals(com.cuelens.app.model.ShotSize.MEDIUM, profile.observedSize)
        assertTrue(profile.hasPurpose(com.cuelens.app.model.NarrativePurpose.TALKING))
        assertEquals(
            "口述用途来自场记自动推断，未经用户确认",
            emptySet<com.cuelens.app.model.NarrativePurpose>(),
            profile.confirmedPurposes()
        )
        // isCompleted 仅保留为旧口径兼容缓存（所有入口已改为读取统一引擎），因此仍按旧逻辑勾选。
        assertTrue("口述内容应勾选第一个未完成的口述分镜（兼容缓存）", f.store.getSlots(projectId).first { it.id == 2L }.isCompleted)
    }

    // ------------------------------------------------------------------
    // 2) 延迟回写：人工编辑 / 主动清空 → 只能作为可选建议
    // ------------------------------------------------------------------

    @Test
    fun manualEditOfVoiceNoteAndSecondCueTurnsLateResultIntoSuggestion() = runBlocking {
        val f = seededFixture()
        val token = f.fence.beginAnalysisTask(projectId, clipId)

        // 听写进行中：用户手改场记和两句字幕（第二句是用户自己的话）
        val before = f.store.getClip(clipId)!!
        f.store.updateClip(before.copy(voiceNote = "我自己写的场记", subtitleDraft = "第一句手改"))
        f.store.replaceSubtitleCuesForClip(
            projectId, clipId,
            listOf(
                SubtitleCueEntity(projectId = projectId, clipId = clipId, startMs = 0L, endMs = 1_000L, textZh = "第一句手改"),
                SubtitleCueEntity(projectId = projectId, clipId = clipId, startMs = 1_100L, endMs = 2_200L, textZh = "我改写的第二句字幕")
            )
        )
        f.fence.bumpVoiceEdit(projectId, clipId, cleared = false)
        f.fence.bumpSubtitleEdit(projectId, clipId, cleared = false)

        // 旧听写结果迟到
        val outcome = commit(f, token)
        assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Suggested)
        val suggested = outcome as EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Suggested
        assertEquals(LateWriteReason.SUBTITLE_EDITED, suggested.suggestion.reason)
        assertEquals(voiceText, suggested.suggestion.voiceText)
        assertEquals(2, suggested.suggestion.cues.size)

        // 手改文本与第二句字幕原样保留，未被旧结果覆盖
        val after = f.store.getClip(clipId)!!
        assertEquals("我自己写的场记", after.voiceNote)
        assertEquals("第一句手改", after.subtitleDraft)
        val cues = f.store.cuesFor(projectId, clipId)
        assertEquals(listOf("第一句手改", "我改写的第二句字幕"), cues.map { it.textZh })
        assertTrue("迟到结果未写库，不应产生事实行", f.store.getFactChecks(projectId).isEmpty())
        assertEquals(1, f.suggestions.list(projectId).size)

        // 断开重进（同一份落盘 KV 构造新 store）：建议仍在，可显式采用
        val reopenedSuggestions = PendingSuggestionStore(f.kv.reopen())
        assertEquals(1, reopenedSuggestions.list(projectId).size)
        val applyOutcome = EditCommitOrchestrator.applyPendingSuggestion(
            store = f.store,
            fence = f.fence,
            suggestions = reopenedSuggestions,
            guardStore = f.guards,
            projectId = projectId,
            clipId = clipId,
            nowMs = 6_000L
        )
        assertTrue(applyOutcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied)
        val applied = f.store.getClip(clipId)!!
        assertEquals(voiceText, applied.voiceNote)
        assertEquals("拿铁18元", applied.subtitleDraft)
        assertEquals(listOf("拿铁18元", "就在老街咖啡馆"), f.store.cuesFor(projectId, clipId).map { it.textZh })
        assertEquals(2, f.store.getFactChecks(projectId).size)
        assertTrue("采用后建议清理，重启不再弹出", PendingSuggestionStore(f.kv.reopen()).list(projectId).isEmpty())
    }

    @Test
    fun manualEditOfOnlySecondCueBlocksLateTranscription() = runBlocking {
        val f = seededFixture()
        val token = f.fence.beginAnalysisTask(projectId, clipId)
        val before = f.store.getClip(clipId)!!
        f.store.updateClip(before.copy(subtitleDraft = "第一句"))
        f.store.replaceSubtitleCuesForClip(
            projectId, clipId,
            listOf(
                SubtitleCueEntity(projectId = projectId, clipId = clipId, startMs = 0L, endMs = 900L, textZh = "第一句"),
                SubtitleCueEntity(projectId = projectId, clipId = clipId, startMs = 1_000L, endMs = 2_000L, textZh = "用户改写的第二句")
            )
        )
        f.fence.bumpSubtitleEdit(projectId, clipId, cleared = false)

        val outcome = commit(f, token)
        assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Suggested)
        assertEquals(LateWriteReason.SUBTITLE_EDITED, (outcome as EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Suggested).suggestion.reason)
        assertEquals("用户改写的第二句", f.store.cuesFor(projectId, clipId).last().textZh)
        assertEquals("", f.store.getClip(clipId)!!.voiceNote)
    }

    @Test
    fun explicitClearBeforeLateResultKeepsClearedStateAndStoresSuggestion() = runBlocking {
        val f = seededFixture()
        // 先有一段旧场记，用户主动清空
        val old = f.store.getClip(clipId)!!
        f.store.updateClip(old.copy(voiceNote = "旧场记", subtitleDraft = "旧字幕"))
        val token = f.fence.beginAnalysisTask(projectId, clipId)
        f.store.updateClip(f.store.getClip(clipId)!!.copy(voiceNote = "", subtitleDraft = ""))
        f.fence.bumpVoiceEdit(projectId, clipId, cleared = true)

        val outcome = commit(f, token)
        assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Suggested)
        val suggested = outcome as EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Suggested
        assertEquals(LateWriteReason.VOICE_CLEARED, suggested.suggestion.reason)
        assertEquals("场记已被主动清空", suggested.suggestion.reasonLabel)

        val clip = f.store.getClip(clipId)!!
        assertEquals("主动清空后的场记不得被迟到结果填回", "", clip.voiceNote)
        assertEquals("", clip.subtitleDraft)
        assertTrue(f.store.cuesFor(projectId, clipId).isEmpty())
        assertTrue(f.store.getFactChecks(projectId).isEmpty())
        assertEquals(1, f.suggestions.list(projectId).size)

        // 用户忽略建议：清理建议，素材保持清空
        assertTrue(f.suggestions.remove(projectId, clipId))
        assertTrue(f.suggestions.list(projectId).isEmpty())
        assertEquals("", f.store.getClip(clipId)!!.voiceNote)
    }

    @Test
    fun clearOfSubtitleAlsoTurnsLateResultIntoSuggestion() = runBlocking {
        val f = seededFixture()
        val token = f.fence.beginAnalysisTask(projectId, clipId)
        f.fence.bumpSubtitleEdit(projectId, clipId, cleared = true)
        val outcome = commit(f, token)
        val suggested = outcome as EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Suggested
        assertEquals(LateWriteReason.SUBTITLE_CLEARED, suggested.suggestion.reason)
        assertEquals("", f.store.getClip(clipId)!!.subtitleDraft)
    }

    // ------------------------------------------------------------------
    // 3) 任务代次 / 项目 / 素材校验
    // ------------------------------------------------------------------

    @Test
    fun newerTaskSupersedesOlderTaskEvenAsSuggestion() = runBlocking {
        val f = seededFixture()
        val token1 = f.fence.beginAnalysisTask(projectId, clipId)
        val token2 = f.fence.beginAnalysisTask(projectId, clipId)
        assertEquals(1L, token1.taskGeneration)
        assertEquals(2L, token2.taskGeneration)

        val stale = commit(f, token1, voice = "旧任务结果", cues = listOf(TranscriptionSuggestionCue(0, 1000, "旧任务结果")))
        assertTrue(stale is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Dropped)
        assertEquals(LateWriteReason.TASK_SUPERSEDED, (stale as EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Dropped).reason)
        assertTrue("被新任务取代的旧结果连建议都不保留", f.suggestions.list(projectId).isEmpty())
        assertEquals("", f.store.getClip(clipId)!!.voiceNote)

        val fresh = commit(f, token2)
        assertTrue(fresh is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied)
        assertEquals(voiceText, f.store.getClip(clipId)!!.voiceNote)
    }

    @Test
    fun deletedClipDropsLateResult() = runBlocking {
        val f = seededFixture()
        val token = f.fence.beginAnalysisTask(projectId, clipId)
        f.store.clips.remove(clipId)
        val outcome = commit(f, token)
        assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Dropped)
        assertEquals(LateWriteReason.CLIP_MISSING, (outcome as EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Dropped).reason)
        assertTrue(f.suggestions.list(projectId).isEmpty())
        assertTrue(f.store.getFactChecks(projectId).isEmpty())
    }

    @Test
    fun tokenFromAnotherProjectDoesNotWriteIntoClipProject() = runBlocking {
        val f = seededFixture()
        f.store.seedProject(testProject(2L))
        // 项目 2 的任务令牌指向项目 1 的片段：提交时必须校验素材归属并丢弃
        f.fence.beginAnalysisTask(2L, clipId)
        val wrongProjectToken = BackgroundAnalysisToken(
            projectId = 2L,
            clipId = clipId,
            taskGeneration = 1L,
            voiceRevisionAtStart = 0L,
            subtitleRevisionAtStart = 0L
        )
        val outcome = commit(f, wrongProjectToken)
        assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Dropped)
        assertEquals("", f.store.getClip(clipId)!!.voiceNote)
        assertTrue(f.suggestions.list(2L).isEmpty())
        assertTrue(f.suggestions.list(projectId).isEmpty())
    }

    // ------------------------------------------------------------------
    // 4) 波形 / 视觉标签按列更新与用户编辑交错
    // ------------------------------------------------------------------

    @Test
    fun columnUpdatesKeepUserEditsAndAreGuardedByProjectOwnership() = runBlocking {
        val f = seededFixture()
        f.store.seedProject(testProject(2L))
        val original = f.store.getClip(clipId)!!
        assertEquals("TALKING", original.shotType)

        val token = f.fence.beginAnalysisTask(projectId, clipId)
        // 后台波形 / 标签分析期间，用户手改场记与字幕
        f.store.updateClip(original.copy(voiceNote = "用户手改场记", subtitleDraft = "用户手改字幕"))
        f.fence.bumpVoiceEdit(projectId, clipId, cleared = false)
        f.fence.bumpSubtitleEdit(projectId, clipId, cleared = false)

        assertTrue(f.store.updateClipWaveformIfOwned(projectId, clipId, "[0.1,0.5,0.2]"))
        assertTrue(f.store.updateClipVisualSemanticsIfOwned(projectId, clipId, "窗边,咖啡", "[0.1,0.2]"))
        assertFalse("项目不匹配的列更新必须影响 0 行", f.store.updateClipWaveformIfOwned(2L, clipId, "[9.0]"))
        assertFalse(f.store.updateClipVisualSemanticsIfOwned(2L, clipId, "错项目", "[]"))
        assertFalse(f.store.updateClipWaveformIfOwned(projectId, 999L, "[1]"))

        val afterColumns = f.store.getClip(clipId)!!
        assertEquals("用户手改场记", afterColumns.voiceNote)
        assertEquals("用户手改字幕", afterColumns.subtitleDraft)
        assertEquals("[0.1,0.5,0.2]", afterColumns.waveformJson)
        assertEquals("窗边,咖啡", afterColumns.visualTags)
        assertEquals("[0.1,0.2]", afterColumns.visualEmbedding)

        // 迟到听写提交同样不能覆盖用户编辑
        val outcome = commit(f, token)
        assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Suggested)
        val finalClip = f.store.getClip(clipId)!!
        assertEquals("用户手改场记", finalClip.voiceNote)
        assertEquals("用户手改字幕", finalClip.subtitleDraft)
        assertEquals("[0.1,0.5,0.2]", finalClip.waveformJson)
        assertEquals("窗边,咖啡", finalClip.visualTags)
    }

    // ------------------------------------------------------------------
    // 5) 事务失败回滚与重试
    // ------------------------------------------------------------------

    @Test
    fun failureAtEachStepRollsBackClipSubtitlesAndFactsLeavingCleanRetry() = runBlocking {
        val failPoints = listOf(
            "updateClip",
            "replaceSubtitleCuesForClip",
            "replaceFactChecks",
            "updateProjectLedgerAndTouch"
        )
        failPoints.forEach { failPoint ->
            val f = seededFixture()
            // 其它片段已有一条已确认事实（用于验证失败不会清掉它）
            f.store.seedClip(testClip(99L, projectId, filePath = "/tmp/asr_99.mp4", voiceNote = "30元", timelineOrder = 2))
            f.store.seedFacts(
                listOf(
                    FactCheckEntity(
                        id = 1L,
                        projectId = projectId,
                        category = FactCategory.PRICE.name,
                        label = "口述提及价格",
                        valueText = "30元",
                        verified = true,
                        sourceClipId = 99L,
                        sourceType = FactSourceTypes.VOICE
                    )
                )
            )
            val token = f.fence.beginAnalysisTask(projectId, clipId)
            f.store.failOn = failPoint

            val failed = commit(f, token, nowMs = 7_000L)
            assertTrue("失败点 $failPoint 应返回 Failed 而不是抛出", failed is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Failed)
            assertEquals("失败点 $failPoint 应触发数据库回滚", 1, f.store.rollbackCount)
            assertEquals("失败点 $failPoint 回滚后场记仍为空", "", f.store.getClip(clipId)!!.voiceNote)
            assertEquals("", f.store.getClip(clipId)!!.subtitleDraft)
            assertTrue("失败点 $failPoint 回滚后字幕为空", f.store.cuesFor(projectId, clipId).isEmpty())
            val factsAfterFailure = f.store.getFactChecks(projectId)
            assertEquals("失败点 $failPoint 回滚后只保留原事实", listOf(1L), factsAfterFailure.map { it.id })
            assertTrue(factsAfterFailure.single().verified)
            assertFalse("失败点 $failPoint 不标记口述分镜完成", f.store.getSlots(projectId).first { it.id == 2L }.isCompleted)
            assertTrue("失败时不应生成建议（用户可重试）", f.suggestions.list(projectId).isEmpty())

            // 同一令牌重试：事务完整提交，只产生一份字幕与事实
            val retried = commit(f, token, nowMs = 8_000L)
            assertTrue("失败点 $failPoint 重试应成功", retried is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied)
            assertEquals(voiceText, f.store.getClip(clipId)!!.voiceNote)
            assertEquals(2, f.store.cuesFor(projectId, clipId).size)
            val factsAfterRetry = f.store.getFactChecks(projectId)
            assertEquals(3, factsAfterRetry.size)
            assertEquals(1, factsAfterRetry.count { it.id == 1L && it.verified })
            assertTrue(f.store.getSlots(projectId).first { it.id == 2L }.isCompleted)
        }
    }

    @Test
    fun autoCommitPreservesOtherClipFactsAndCrossClipLedgerAdjudication() = runBlocking {
        val f = seededFixture()
        f.store.seedClip(testClip(11L, projectId, filePath = "/tmp/asr_11.mp4", voiceNote = "30元", timelineOrder = 1))
        f.store.seedClip(testClip(12L, projectId, filePath = "/tmp/asr_12.mp4", voiceNote = "35元", timelineOrder = 2))
        val fact11 = FactCheckEntity(
            id = 1L, projectId = projectId, category = FactCategory.PRICE.name, label = "口述提及价格",
            valueText = "30元", verified = true, sourceClipId = 11L, sourceType = FactSourceTypes.VOICE
        )
        val fact12 = FactCheckEntity(
            id = 2L, projectId = projectId, category = FactCategory.PRICE.name, label = "口述提及价格",
            valueText = "35元", verified = true, sourceClipId = 12L, sourceType = FactSourceTypes.VOICE
        )
        // 其它片段上无法由本次自动抽取重新生成的类别（OTHER / 演示数据 / 画面事实）也必须保留
        val fact12Other = FactCheckEntity(
            id = 3L, projectId = projectId, category = FactCategory.OTHER.name, label = "口述提及信息",
            valueText = "老板说豆子当天烘焙", verified = true, sourceClipId = 12L, sourceType = FactSourceTypes.VOICE
        )
        f.store.seedFacts(listOf(fact11, fact12, fact12Other))
        val issueKey = FactLedgerEngine.issueKey(FactCategory.PRICE, fact11, fact12)
        val ledgerJson = FactLedgerEngine.adjudicate(null, issueKey, CrossFactResolution.ADOPTED, "35元", 123L)
        f.store.projects[projectId] = f.store.projects.getValue(projectId).copy(factLedgerJson = ledgerJson)

        val token = f.fence.beginAnalysisTask(projectId, clipId)
        val outcome = commit(f, token)
        assertTrue(outcome is EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Applied)

        val facts = f.store.getFactChecks(projectId)
        val kept11 = facts.first { it.id == 1L }
        val kept12 = facts.first { it.id == 2L }
        assertEquals("30元", kept11.valueText)
        assertTrue("其它片段的已确认事实保留", kept11.verified)
        assertEquals("35元", kept12.valueText)
        assertTrue(kept12.verified)
        val keptOther = facts.first { it.id == 3L }
        assertEquals("老板说豆子当天烘焙", keptOther.valueText)
        assertTrue("其它片段的 OTHER 类事实不得被本次听写重建误删", keptOther.verified)
        val newPrice = facts.first { it.sourceClipId == clipId && it.category == FactCategory.PRICE.name }
        assertEquals("18元", newPrice.valueText)
        assertFalse(newPrice.verified)

        val ledgerAfter = FactLedgerCodec.decode(f.store.getProject(projectId)!!.factLedgerJson)
        assertEquals(1, ledgerAfter.size)
        assertNotNull(ledgerAfter[issueKey])
        assertEquals(CrossFactResolution.ADOPTED, ledgerAfter[issueKey]!!.resolution)
        assertEquals("35元", ledgerAfter[issueKey]!!.adoptedValue)
    }

    @Test
    fun fenceStateAndSuggestionsPersistAcrossReopenAndCleanup() = runBlocking {
        val kv = InMemoryKeyValueStore()
        val fence = UserEditFenceStore(kv)
        val t1 = fence.beginAnalysisTask(projectId, clipId)
        fence.bumpVoiceEdit(projectId, clipId, cleared = false)
        fence.bumpSubtitleEdit(projectId, clipId, cleared = false)

        val reopened = UserEditFenceStore(kv.reopen())
        val state = reopened.state(projectId, clipId)
        assertEquals(1L, state.voiceRevision)
        assertEquals(1L, state.subtitleRevision)
        assertEquals(1L, state.taskGeneration)
        assertEquals(t1.taskGeneration, state.taskGeneration)

        val t2 = reopened.beginAnalysisTask(projectId, clipId)
        assertEquals(2L, t2.taskGeneration)
        assertEquals(1L, t2.voiceRevisionAtStart)
        assertEquals(1L, t2.subtitleRevisionAtStart)

        reopened.clearClip(projectId, clipId)
        assertEquals(0L, UserEditFenceStore(kv.reopen()).state(projectId, clipId).taskGeneration)

        // 项目清理：不同项目的围栏互不影响
        fence.beginAnalysisTask(projectId, 20L)
        fence.beginAnalysisTask(2L, 30L)
        fence.clearProject(projectId)
        val afterClear = UserEditFenceStore(kv.reopen())
        assertEquals(0L, afterClear.state(projectId, 20L).taskGeneration)
        assertEquals(1L, afterClear.state(2L, 30L).taskGeneration)
    }
}
