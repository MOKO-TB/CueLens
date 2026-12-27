package com.cuelens.app

import com.cuelens.app.bundle.BundleEditState
import com.cuelens.app.bundle.BundleEditStateCodec
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.quote.QuoteAssociationStore
import com.cuelens.app.quote.QuoteInsertAnchor
import com.cuelens.app.quote.QuotePictureAssociation
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuoteReshootContext
import com.cuelens.app.quote.QuoteSemantics
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.PendingReshootStore
import com.cuelens.app.reshoot.ReshootInsertSlot
import com.cuelens.app.reshoot.ReshootRecoveryEngine
import com.cuelens.app.reshoot.ReshootRecoveryResult
import com.cuelens.app.bundle.toBundlePendingReshoot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 04 · 交给 07 复用的「原话 ↔ 候选」关联、句子定位信息进入补拍恢复流程、工程包兼容。
 */
class QuoteAssociationAndReshootTest {

    private fun clip(
        id: Long,
        filePath: String = "/tmp/q_$id.mp4",
        durationMs: Long = 4_000L,
        timelineOrder: Int = (id - 1L).toInt(),
        includeInEdit: Boolean = true,
        userLocked: Boolean = false
    ): ClipEntity = ClipEntity(
        id = id, projectId = 1L, filePath = filePath, durationMs = durationMs, shotType = "MEDIUM",
        sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "test",
        timelineOrder = timelineOrder, includeInEdit = includeInEdit, userLocked = userLocked
    )

    private fun cue(id: Long, clipId: Long, startMs: Long, endMs: Long, zh: String): SubtitleCueEntity =
        SubtitleCueEntity(id = id, projectId = 1L, clipId = clipId, startMs = startMs, endMs = endMs, textZh = zh)

    private fun sampleAssociation(
        id: String = "quote-1-10",
        projectId: Long = 1L,
        insertedClipId: Long = 10L,
        quoteClipId: Long = 2L
    ): QuotePictureAssociation = QuotePictureAssociation(
        associationId = id,
        projectId = projectId,
        insertedClipId = insertedClipId,
        insertedRangeStartMs = 500L,
        insertedRangeEndMs = 3_500L,
        insertedSpeed = 1.25f,
        durationIncrementMs = 2_400L,
        quoteKey = "cue:22",
        quoteCueId = 22L,
        quoteClipId = quoteClipId,
        quoteKind = "TIMED_CUE",
        quoteSourceStartMs = 3_000L,
        quoteSourceEndMs = 5_000L,
        quoteTextZh = "窗边挺适合自习",
        quoteTextEn = "The window seat is good for studying",
        quoteDisplayText = "窗边挺适合自习",
        quoteTimelineStartMs = 7_000L,
        quoteTimelineEndMs = 9_000L,
        anchorKind = "SENTENCE_END",
        anchorClipId = quoteClipId,
        splitSourceMs = 5_000L,
        candidateSourceClipId = 1L,
        candidateFilePath = "/tmp/window.mp4",
        candidateRangeStartMs = 500L,
        candidateRangeEndMs = 3_500L,
        candidateSpeed = 1.25f,
        matchSources = "SUBTITLE,TAG",
        queryKeywords = "窗边 自习",
        createdAtMs = 1_700_000_000_000L
    )

    @Test
    fun associationJsonRoundTripAndStoreLifecycleFor07() {
        val a = sampleAssociation()
        assertEquals(a, QuotePictureAssociation.fromJson(a.toJson()))
        assertNull(QuotePictureAssociation.fromJson(null))
        assertNull(QuotePictureAssociation.fromJson(JSONObject("{}")))
        assertEquals(QuoteSemantics.INSERT_AFTER_QUOTE, a.semantics)
        assertEquals(1, a.semanticsVersion)

        val kv = InMemoryKeyValueStore()
        val store = QuoteAssociationStore(kv)
        val a2 = sampleAssociation(id = "quote-1-11", insertedClipId = 11L)
        val b = sampleAssociation(id = "quote-2-20", projectId = 2L, insertedClipId = 20L, quoteClipId = 5L)
        store.save(a)
        store.save(a2)
        store.save(b)
        assertEquals(listOf(a, a2), store.list(1L))
        assertEquals(listOf(b), store.list(2L))
        assertEquals(a2, store.findForInsertedClip(11L))
        assertEquals(listOf(a, a2), store.findByQuote(1L, "cue:22"))

        // 同一关联重复保存是覆盖而非追加
        val updated = a.copy(durationIncrementMs = 2_401L)
        store.save(updated)
        assertEquals(2, store.list(1L).size)
        assertEquals(updated, store.findForInsertedClip(10L))

        // 模拟杀进程重进：同一底层磁盘的新实例可读出（07 可复用）
        val reopened = QuoteAssociationStore(kv.reopen())
        assertEquals(listOf(updated, a2), reopened.list(1L))

        // 删除补充画面引用 → 关联移除；删除候选来源不影响关联；删除原话来源 → 关联移除
        val withCandidate = sampleAssociation(id = "quote-1-12", insertedClipId = 12L, quoteClipId = 3L)
        reopened.save(withCandidate)
        assertEquals(0, reopened.removeForClip(1L, 1L)) // 候选来源（1L）不是关联主键：保留
        assertNotNull(reopened.findForInsertedClip(12L))
        assertEquals(1, reopened.removeForClip(1L, 10L)) // 被删的是补充画面引用
        assertNull(reopened.findForInsertedClip(10L))
        assertEquals(1, reopened.removeForClip(1L, 3L)) // 被删的是原话来源片段
        assertNull(reopened.findForInsertedClip(12L))
        assertEquals(listOf(a2), reopened.list(1L))

        reopened.removeByIds(listOf("quote-1-11"))
        assertTrue(reopened.list(1L).isEmpty())
        reopened.clearProject(2L)
        assertTrue(reopened.list(2L).isEmpty())
        assertTrue(reopened.all().isEmpty())
    }

    @Test
    fun quoteContextFlowsIntoReshootRecoveryAndBundle() {
        val head = clip(1L, filePath = "/tmp/window.mp4", timelineOrder = 0)
        val source = clip(2L, filePath = "/tmp/talk.mp4", durationMs = 8_000L, timelineOrder = 1)
        val tail = clip(3L, filePath = "/tmp/next.mp4", timelineOrder = 2)
        val cues = listOf(
            cue(21L, 2L, 0L, 2_000L, "窗边挺适合自习"),
            cue(22L, 2L, 3_000L, 5_000L, "窗边挺适合自习")
        )
        val lines = QuotePictureEngine.buildLines(listOf(head, source, tail), cues)
        val line = lines.first { it.key == "cue:22" }
        val context = QuotePictureEngine.buildReshootContext(
            line = line,
            anchor = line.defaultSentenceEndAnchor,
            keywordsInput = "插座",
            subject = "插座"
        )
        assertEquals("cue:22", context.quoteKey)
        assertEquals(2L, context.quoteClipId)
        assertEquals(22L, context.quoteCueId)
        assertEquals("TIMED_CUE", context.quoteKind)
        assertEquals(3_000L, context.quoteSourceStartMs)
        assertEquals(5_000L, context.quoteSourceEndMs)
        assertEquals("窗边挺适合自习", context.quoteText)
        assertEquals(7_000L, context.quoteTimelineStartMs)
        assertEquals(9_000L, context.quoteTimelineEndMs)
        assertEquals("SENTENCE_END", context.anchorKind)
        assertEquals(2L, context.anchorClipId)
        assertEquals(5_000L, context.splitSourceMs)
        assertEquals("插座", context.keywords)
        assertEquals("插座", context.subject)
        assertEquals(ReshootInsertSlot.AfterClip(2L), context.toReshootInsertSlot())
        assertEquals(context, QuoteReshootContext.fromJson(context.toJson()))

        // 未选插入点 / 片段级补拍上下文也可序列化
        val noAnchor = QuotePictureEngine.buildReshootContext(line, anchor = null, keywordsInput = "窗边", subject = "窗边")
        assertEquals("SENTENCE_END", noAnchor.anchorKind) // 默认取可靠句尾
        val clipLevelContext = context.copy(quoteKind = "CLIP_LEVEL", quoteCueId = null, anchorKind = null, anchorClipId = null, splitSourceMs = null)
        assertEquals(noAnchor, QuoteReshootContext.fromJson(noAnchor.toJson()))
        assertEquals(clipLevelContext, QuoteReshootContext.fromJson(clipLevelContext.toJson()))

        // 句子定位信息进入待预览补拍待办（持久化 + 重进恢复）
        val task = GuidedReshoot(
            projectId = 1L, slotId = null, title = "插座", shotType = null,
            guidance = "拍摄插座补充画面", previousId = 2L, nextId = 3L, replaceId = null,
            candidateId = 20L, taskId = "reshoot-1-123", quote = context
        )
        val kv = InMemoryKeyValueStore()
        val pendingStore = PendingReshootStore(kv)
        val record = PendingReshootRecord.from(task, candidateClipId = 20L, candidateFilePath = "/data/user/0/com.cuelens.app/files/reshoot.mp4", nowMs = 500L)!!
        pendingStore.save(record)
        val reopened = PendingReshootStore(kv.reopen())
        val loaded = reopened.find(1L)!!
        assertEquals(context, loaded.quote)
        assertEquals(context, loaded.toGuidedReshoot().quote)
        assertEquals("插座", loaded.title)

        // 用户重新选择插入位置后仍保留句子定位信息
        val moved = reopened.updateInsertSlot(1L, "reshoot-1-123", ReshootInsertSlot.TimelineEnd, nowMs = 600L)!!
        assertEquals(context, moved.quote)
        assertEquals(ReshootInsertSlot.TimelineEnd, moved.insertSlot)

        // 恢复引擎：原位置仍有效 + 携带原话上下文
        val candidate = clip(20L, filePath = record.candidateFilePath, includeInEdit = false)
        val recovered = ReshootRecoveryEngine.recover(loaded, projectExists = true, clips = listOf(head, source, candidate, tail)) { it == record.candidateFilePath }
        assertTrue(recovered is ReshootRecoveryResult.Restored)
        recovered as ReshootRecoveryResult.Restored
        assertEquals(context, recovered.task.quote)
        assertEquals(false, recovered.needsReposition)

        // 旧待办（没有 quote 键）兼容读取
        val oldKv = InMemoryKeyValueStore()
        val oldRecord = record.copy(quote = null)
        PendingReshootStore(oldKv).save(oldRecord)
        assertNull(PendingReshootStore(oldKv).find(1L)!!.quote)

        // 工程包 editStateV1：可选 quote 段随包往返（兼容旧包 / 旧客户端）
        val editState = BundleEditState(pendingReshoot = record.toBundlePendingReshoot())
        val encoded = BundleEditStateCodec.encodeNormalized(editState, clips = listOf(candidate))!!
        val encodedPending = encoded.getJSONObject("pendingReshoot")
        assertTrue(encodedPending.getString("candidateFilePath").startsWith("reshoot.mp4"))
        assertTrue(encodedPending.has("quote"))
        val decoded = BundleEditStateCodec.decode(encoded)!!
        assertEquals(context, decoded.pendingReshoot!!.quote)
        assertTrue(encoded.toString().contains("窗边挺适合自习"))

        // 导入重映射：片段 id 改写、字幕 id 置空（新库会重建）、锚点改为 AFTER_CLIP，原句文本保留
        val remapped = ProjectBundleCodec.remapEditStateForImport(
            editState = decoded,
            newProjectId = 7L,
            slotIdMap = emptyMap(),
            clipIdMap = mapOf(2L to 102L, 20L to 120L, 3L to 103L),
            resolvedPathByRelName = mapOf("reshoot.mp4" to "/new/files/reshoot.mp4")
        )!!
        val remappedPending = remapped.pendingReshoot!!
        assertEquals(7L, remappedPending.projectId)
        assertEquals(120L, remappedPending.candidateClipId)
        assertEquals("/new/files/reshoot.mp4", remappedPending.candidateFilePath)
        assertEquals(102L, remappedPending.previousId)
        assertEquals(102L, remappedPending.quote!!.quoteClipId)
        assertNull(remappedPending.quote!!.quoteCueId)
        assertEquals("AFTER_CLIP", remappedPending.quote!!.anchorKind)
        assertEquals(102L, remappedPending.quote!!.anchorClipId)
        assertNull(remappedPending.quote!!.splitSourceMs)
        assertEquals("窗边挺适合自习", remappedPending.quote!!.quoteText)

        // 原话来源片段在包内缺失：待补拍任务保留，但句子定位信息安全丢弃
        val withoutSource = ProjectBundleCodec.remapEditStateForImport(
            editState = decoded,
            newProjectId = 8L,
            slotIdMap = emptyMap(),
            clipIdMap = mapOf(20L to 120L),
            resolvedPathByRelName = mapOf("reshoot.mp4" to "/new/files/reshoot.mp4")
        )!!
        assertNotNull(withoutSource.pendingReshoot)
        assertNull(withoutSource.pendingReshoot!!.quote)

        // 旧格式（无 quote 键）解码：pending 保留、quote 为 null
        val legacyPending = JSONObject(encodedPending.toString()).apply { remove("quote") }
        val legacyState = JSONObject().put("pendingReshoot", legacyPending)
        val decodedLegacy = BundleEditStateCodec.decode(legacyState)!!
        assertNull(decodedLegacy.pendingReshoot!!.quote)
    }

    @Test
    fun reshootAssociationLinksQuoteToCapturedCandidate() {
        val context = QuoteReshootContext(
            quoteKey = "cue:22", quoteClipId = 2L, quoteCueId = 22L, quoteKind = "TIMED_CUE",
            quoteSourceStartMs = 3_000L, quoteSourceEndMs = 5_000L, quoteText = "窗边挺适合自习",
            quoteTimelineStartMs = 7_000L, quoteTimelineEndMs = 9_000L,
            anchorKind = "SENTENCE_END", anchorClipId = 2L, splitSourceMs = 5_000L,
            keywords = "插座", subject = "插座"
        )
        val assoc = QuotePictureEngine.buildReshootAssociation(
            context = context,
            projectId = 1L,
            candidateClipId = 30L,
            candidateRangeStartMs = 0L,
            candidateRangeEndMs = 3_000L,
            candidateSpeed = 1f,
            durationIncrementMs = 3_000L,
            candidateFilePath = "/tmp/reshoot.mp4",
            nowMs = 999L
        )
        assertEquals("quote-reshoot-1-30", assoc.associationId)
        assertEquals(1L, assoc.projectId)
        assertEquals(30L, assoc.insertedClipId)
        assertEquals("cue:22", assoc.quoteKey)
        assertEquals(22L, assoc.quoteCueId)
        assertEquals(2L, assoc.quoteClipId)
        assertEquals("窗边挺适合自习", assoc.quoteTextZh)
        assertEquals("窗边挺适合自习", assoc.quoteDisplayText)
        assertEquals(7_000L, assoc.quoteTimelineStartMs)
        assertEquals(9_000L, assoc.quoteTimelineEndMs)
        assertEquals("RESHOOT_INSERT", assoc.anchorKind)
        assertEquals(2L, assoc.anchorClipId)
        assertNull(assoc.splitSourceMs)
        assertEquals("RESHOOT", assoc.matchSources)
        assertEquals("插座", assoc.queryKeywords)
        assertEquals(3_000L, assoc.durationIncrementMs)
        assertEquals(QuoteSemantics.INSERT_AFTER_QUOTE, assoc.semantics)

        val store = QuoteAssociationStore(InMemoryKeyValueStore())
        store.save(assoc)
        val found = store.findForInsertedClip(30L)!!
        assertEquals("cue:22", found.quoteKey)
        assertEquals(assoc, QuotePictureAssociation.fromJson(found.toJson()))
    }
}
