package com.cuelens.app

import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningOrigin
import com.cuelens.app.meaning.MeaningProjectState
import com.cuelens.app.meaning.MeaningSemantics
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.meaning.MeaningStore
import com.cuelens.app.meaning.TranscriptionConfidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 08 · 原句记录与人工确认持久化（cuelens_settings → meaning_check_v1，零 Room 迁移）回归。
 */
class MeaningStoreTest {

    private fun source(
        key: String = "cue:1:1000-4000",
        clipId: Long = 1L,
        raw: String = "不推荐加糖",
        confidence: TranscriptionConfidence = TranscriptionConfidence.MEDIUM,
        projectId: Long = 5L,
        kind: MeaningSourceKind = MeaningSourceKind.TIMED_CUE,
        start: Long? = 1000L,
        end: Long? = 4000L
    ) = MeaningSourceRecord(
        projectId = projectId, utteranceKey = key, clipId = clipId, kind = kind,
        sourceStartMs = start, sourceEndMs = end, rawText = raw,
        origin = MeaningOrigin.AUTO_ASR, confidence = confidence,
        createdAtMs = 10L, updatedAtMs = 10L
    )

    private fun decision(
        id: String = "dec-1",
        key: String = "cue:1:1000-4000",
        kind: MeaningDecisionKind = MeaningDecisionKind.KEEP_CURRENT,
        projectId: Long = 5L,
        fingerprint: String = "fp-1",
        sourceText: String = "不推荐加糖"
    ) = MeaningDecision(
        decisionId = id, projectId = projectId, utteranceKey = key, kind = kind,
        boundSourceText = sourceText, boundEditFingerprint = fingerprint, createdAtMs = 20L
    )

    @Test
    fun `baselines persist across reopen and never overwrite confirmed or corrected original`() {
        val kv = InMemoryKeyValueStore()
        val store = MeaningStore(kv)
        val rec = source()
        assertEquals(1, store.saveBaselines(listOf(rec)))
        // 同 key 再次登记基线：跳过，不覆盖原始记录
        val again = rec.copy(rawText = "推荐加糖")
        assertEquals(0, store.saveBaselines(listOf(again)))
        assertEquals("不推荐加糖", store.findSource(5L, rec.utteranceKey)?.rawText)

        // 用户听原声后确认并修正原句
        val confirmed = store.confirmSource(
            projectId = 5L, utteranceKey = rec.utteranceKey, confirmedText = "推荐加糖不要加冰",
            clipId = 1L, kind = MeaningSourceKind.TIMED_CUE, sourceStartMs = 1000L, sourceEndMs = 4000L, nowMs = 30L
        )
        assertNotNull(confirmed)
        assertEquals("推荐加糖不要加冰", confirmed!!.correctedText)
        assertEquals("推荐加糖不要加冰", confirmed.confirmedText)
        assertEquals("用户确认原句", confirmed.referenceLabel)
        assertEquals(TranscriptionConfidence.HIGH, confirmed.effectiveConfidence)
        assertEquals("推荐加糖不要加冰", confirmed.referenceText)

        // 杀进程后重进：新 store 读到同一份已落盘内容（原始转写仍保留可追溯）
        val reopened = MeaningStore(kv.reopen())
        val loaded = reopened.findSource(5L, rec.utteranceKey)!!
        assertEquals("不推荐加糖", loaded.rawText)
        assertEquals("推荐加糖不要加冰", loaded.correctedText)
        assertEquals("推荐加糖不要加冰", loaded.confirmedText)
        assertEquals(30L, loaded.confirmedAtMs)
        assertEquals(TranscriptionConfidence.HIGH, loaded.confidence)
        // 重进后再登记基线不会覆盖用户确认
        assertEquals(0, reopened.saveBaselines(listOf(rec.copy(projectId = 5L, rawText = "别的文本"))))
        assertEquals("推荐加糖不要加冰", reopened.findSource(5L, rec.utteranceKey)!!.confirmedText)
    }

    @Test
    fun `confirming without correction keeps corrected text empty and marks confirmed`() {
        val store = MeaningStore(InMemoryKeyValueStore())
        store.saveSource(source(raw = "窗边挺适合自习"))
        val confirmed = store.confirmSource(5L, "cue:1:1000-4000", "窗边挺适合自习", clipId = 1L, nowMs = 40L)!!
        assertEquals("", confirmed.correctedText)
        assertEquals("窗边挺适合自习", confirmed.confirmedText)
        assertEquals("用户确认原句", confirmed.referenceLabel)
        assertEquals(TranscriptionConfidence.HIGH, confirmed.effectiveConfidence)
        // 仅修正转写但尚未确认的语义（直接保存 correctedText 的记录）
        val corrected = source(raw = "插坐没看到").copy(correctedText = "插座没看到", confidence = TranscriptionConfidence.HIGH)
        assertEquals("用户修正转写", corrected.referenceLabel)
        assertEquals("插座没看到", corrected.referenceText)
    }

    @Test
    fun `decisions are upserted removed and scoped to project`() {
        val kv = InMemoryKeyValueStore()
        val store = MeaningStore(kv)
        store.saveDecision(decision())
        store.saveDecision(decision(id = "dec-2", kind = MeaningDecisionKind.AUTHORIZED_REWRITE, fingerprint = "fp-2"))
        store.saveDecision(decision(projectId = 6L, id = "dec-other"))
        assertEquals(2, store.decisions(5L).size)
        assertEquals(1, store.decisions(6L).size)

        // 同 decisionId 覆盖更新，不产生重复
        store.saveDecision(decision(fingerprint = "fp-updated"))
        val updated = store.decisions(5L).first { it.decisionId == "dec-1" }
        assertEquals("fp-updated", updated.boundEditFingerprint)
        assertEquals(2, store.decisions(5L).size)

        // 重启后可读
        val reopened = MeaningStore(kv.reopen())
        assertEquals(2, reopened.decisions(5L).size)
        assertTrue(reopened.removeDecision("dec-1"))
        assertFalse(reopened.removeDecision("dec-1"))
        assertEquals(listOf("dec-2"), reopened.decisions(5L).map { it.decisionId })

        // 按 utteranceKey 清理（撤销某句跳过时使用）
        reopened.saveDecision(decision(id = "dec-2b", key = "cue:1:1000-4000"))
        reopened.saveDecision(decision(id = "dec-3", key = "cue:1:5000-8000"))
        assertEquals(2, reopened.removeDecisionsForUtterance(5L, "cue:1:1000-4000"))
        assertEquals(listOf("dec-3"), reopened.decisions(5L).map { it.decisionId })
    }

    @Test
    fun `remove for clip keeps other clips and clear project removes everything`() {
        val store = MeaningStore(InMemoryKeyValueStore())
        store.saveSource(source(key = "cue:1:1000-4000", clipId = 1L))
        store.saveSource(source(key = "cue:2:1000-4000", clipId = 2L, raw = "窗边光线很舒服"))
        store.saveSource(source(key = "cue:2:1000-4000", clipId = 2L, projectId = 6L))
        store.saveDecision(decision(key = "cue:1:1000-4000"))
        store.saveDecision(decision(id = "dec-2", key = "cue:2:1000-4000"))
        store.saveDecision(decision(id = "dec-multi", key = "cue:2:1000-4000+cue:2:4000-5000"))
        store.saveDecision(decision(id = "dec-other", projectId = 6L))

        assertEquals(1, store.removeForClip(5L, 1L))
        assertEquals(listOf("cue:2:1000-4000"), store.sources(5L).map { it.utteranceKey })
        assertEquals(setOf("dec-2", "dec-multi"), store.decisions(5L).map { it.decisionId }.toSet())

        // 删除 clip 2：该片段原句与其关联确认（含跨句组合键）一并清理；其他项目不受影响
        assertEquals(1, store.removeForClip(5L, 2L))
        assertTrue(store.sources(5L).isEmpty())
        assertTrue(store.decisions(5L).isEmpty())
        assertEquals(1, store.sources(6L).size)
        assertEquals(1, store.decisions(6L).size)

        // 手动 clearProject：只清本项目，其他项目保留
        store.saveSource(source(key = "cue:1:1000-4000", clipId = 1L))
        store.saveDecision(decision())
        store.clearProject(5L)
        assertTrue(store.sources(5L).isEmpty())
        assertTrue(store.decisions(5L).isEmpty())
        assertEquals(1, store.sources(6L).size)
        assertEquals(1, store.decisions(6L).size)
    }

    @Test
    fun `corrupted json degrades safely and export import round trips for task 11`() {
        val corrupt = MeaningStore(InMemoryKeyValueStore(mapOf(MeaningSemantics.KEY to "{broken-json")))
        assertTrue(corrupt.sources(5L).isEmpty())
        assertTrue(corrupt.decisions(5L).isEmpty())

        val store = MeaningStore(InMemoryKeyValueStore())
        store.saveSource(source())
        store.saveDecision(decision())
        val exported = store.exportProjectState(5L)
        assertEquals(5L, exported.projectId)
        assertEquals(1, exported.sources.size)
        assertEquals(1, exported.decisions.size)
        // 纯 JSON 往返（任务 11 工程包 / 迁移接口）
        val jsonText = exported.toJson().toString()
        val decoded = MeaningProjectState.fromJson(org.json.JSONObject(jsonText), fallbackProjectId = 0L)!!
        assertEquals(exported, decoded)

        // 导入到新项目 id：整体替换该项目的状态
        val target = MeaningStore(InMemoryKeyValueStore())
        target.importProjectState(MeaningProjectState(projectId = 9L, sources = decoded.sources, decisions = decoded.decisions))
        assertEquals(1, target.sources(9L).size)
        assertEquals(1, target.decisions(9L).size)
        assertEquals(9L, target.sources(9L).single().projectId)
        assertEquals(9L, target.decisions(9L).single().projectId)
        // 空状态导入 = 清空该项目
        target.importProjectState(MeaningProjectState(projectId = 9L))
        assertTrue(target.sources(9L).isEmpty())
        assertTrue(target.decisions(9L).isEmpty())

        // 非法 JSON 记录被安全跳过
        val partial = MeaningStore(InMemoryKeyValueStore(mapOf(MeaningSemantics.KEY to """{"sources":{"5":[{"utteranceKey":"x"}]},"decisions":{"5":[{"decisionId":"d"}]}}""")))
        assertTrue(partial.sources(5L).isEmpty())
        assertTrue(partial.decisions(5L).isEmpty())
        assertNull(partial.findSource(5L, "x"))
    }
}
