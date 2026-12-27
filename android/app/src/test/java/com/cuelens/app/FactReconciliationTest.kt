package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactManualGuardStore
import com.cuelens.app.fact.FactReconciliationEngine
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.fact.FactValueTokens
import com.cuelens.app.fact.ManualFactGuard
import com.cuelens.app.factledger.CrossFactResolution
import com.cuelens.app.factledger.FactLedgerEngine
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.FactCheckDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 01 · 事实更新协调回归测试（纯 JVM）。
 *
 * 覆盖验收点：相同证据保留确认 / 裁决、18→28 变价重新待核对、换来源不继承确认、
 * 新增冲突重新待核对、同价不同商品区分、人工修正保留且旧草稿不复活、删除来源与跨片段账本联动。
 */
class FactReconciliationTest {

    private val projectId = 1L

    private fun fact(
        id: Long,
        category: FactCategory = FactCategory.PRICE,
        valueText: String,
        verified: Boolean = false,
        clipId: Long? = 1L,
        sourceType: String = FactSourceTypes.VOICE,
        state: FactConflictState = FactConflictState.NONE,
        conflictVoice: String = "",
        conflictVisual: String = "",
        conflictVisualClipId: Long? = null,
        label: String = "口述提及价格",
        project: Long = projectId
    ) = FactCheckEntity(
        id = id,
        projectId = project,
        category = category.name,
        label = label,
        valueText = valueText,
        verified = verified,
        sourceClipId = clipId,
        sourceType = sourceType,
        conflictState = state.name,
        conflictVoiceValue = conflictVoice,
        conflictVisualValue = conflictVisual,
        conflictVisualClipId = conflictVisualClipId,
        conflictReason = if (state == FactConflictState.NONE) "" else "规则判定"
    )

    private fun voice(value: String, clipId: Long? = 1L, category: FactCategory = FactCategory.PRICE, label: String = "口述提及价格") =
        FactCheckDraft(category = category, label = label, extractedValue = value, sourceClipId = clipId, sourceType = FactSourceTypes.VOICE)

    private fun visual(value: String, clipId: Long? = 2L, category: FactCategory = FactCategory.PRICE, label: String = "画面识别信息") =
        FactCheckDraft(category = category, label = label, extractedValue = value, sourceClipId = clipId, sourceType = FactSourceTypes.VISUAL_OCR)

    private fun clip(id: Long, order: Int = 0) = testClip(id = id, projectId = projectId, timelineOrder = order)

    // ------------------------------------------------------------------
    // 1) 相同证据：保留确认 / 裁决
    // ------------------------------------------------------------------

    @Test
    fun sameEvidenceKeepsVerificationIdAndText() {
        val existing = listOf(fact(5L, valueText = "18元", verified = true))
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元")),
            clipIds = setOf(1L)
        )
        assertEquals(1, outcome.rows.size)
        val row = outcome.rows.single()
        assertEquals(5L, row.id)
        assertEquals("18元", row.valueText)
        assertTrue("同一证据应保留人工确认", row.verified)
        assertEquals(FactConflictState.NONE.name, row.conflictState)
        assertEquals(1, outcome.preservedVerified)
    }

    @Test
    fun equivalentPriceFormattingKeepsConfirmedText() {
        val existing = listOf(fact(5L, valueText = "18元", verified = true))
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("¥18.00")),
            clipIds = setOf(1L)
        )
        val row = outcome.rows.single()
        assertEquals(5L, row.id)
        assertEquals("18元", row.valueText)
        assertTrue(row.verified)
    }

    @Test
    fun sameConflictEvidencePreservesVoiceAdjudication() {
        val existing = listOf(
            fact(
                5L,
                valueText = "18元",
                verified = true,
                state = FactConflictState.ADOPTED_VOICE,
                conflictVoice = "18元",
                conflictVisual = "28元",
                conflictVisualClipId = 2L
            )
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元"), visual("28元", clipId = 2L)),
            clipIds = setOf(1L, 2L)
        )
        val row = outcome.rows.single()
        assertEquals(5L, row.id)
        assertEquals(FactConflictState.ADOPTED_VOICE.name, row.conflictState)
        assertEquals("18元", row.valueText)
        assertTrue(row.verified)
        assertEquals("28元", row.conflictVisualValue)
        assertEquals(2L, row.conflictVisualClipId)
        assertEquals(1, outcome.preservedAdjudicated)
    }

    @Test
    fun sameConflictEvidencePreservesVisualAdjudicationValue() {
        val existing = listOf(
            fact(
                5L,
                valueText = "28元",
                verified = true,
                state = FactConflictState.ADOPTED_VISUAL,
                conflictVoice = "18元",
                conflictVisual = "28元",
                conflictVisualClipId = 2L
            )
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元"), visual("28元", clipId = 2L)),
            clipIds = setOf(1L, 2L)
        )
        val row = outcome.rows.single()
        assertEquals(5L, row.id)
        assertEquals(FactConflictState.ADOPTED_VISUAL.name, row.conflictState)
        assertEquals("28元", row.valueText)
        assertTrue(row.verified)
        assertEquals("18元", row.conflictVoiceValue)
    }

    @Test
    fun sameConflictEvidencePreservesUndeterminedState() {
        val existing = listOf(
            fact(
                5L,
                valueText = "18元",
                verified = false,
                state = FactConflictState.UNDETERMINED,
                conflictVoice = "18元",
                conflictVisual = "28元",
                conflictVisualClipId = 2L
            )
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元"), visual("28元", clipId = 2L)),
            clipIds = setOf(1L, 2L)
        )
        val row = outcome.rows.single()
        assertEquals(5L, row.id)
        assertEquals(FactConflictState.UNDETERMINED.name, row.conflictState)
        assertFalse(row.verified)
    }

    // ------------------------------------------------------------------
    // 2) 变价 / 换来源 / 新增冲突：重新待核对
    // ------------------------------------------------------------------

    @Test
    fun priceChangeFrom18To28ResetsToUnverified() {
        val existing = listOf(fact(5L, valueText = "18元", verified = true))
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("28元")),
            clipIds = setOf(1L)
        )
        assertEquals(1, outcome.rows.size)
        val row = outcome.rows.single()
        assertEquals("28元", row.valueText)
        assertEquals(1L, row.sourceClipId)
        assertFalse("18 元变 28 元属于新证据，不得继承确认", row.verified)
        assertNotEquals(5L, row.id)
        assertEquals(1, outcome.removedAutoRows)
    }

    @Test
    fun sourceChangeDoesNotInheritConfirmation() {
        val existing = listOf(fact(5L, valueText = "18元", verified = true, clipId = 1L))
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元", clipId = 2L)),
            clipIds = setOf(1L, 2L)
        )
        val row = outcome.rows.single()
        assertEquals(2L, row.sourceClipId)
        assertFalse("相同数值换了来源片段，不能继承旧片段的确认", row.verified)
        assertNotEquals(5L, row.id)
    }

    @Test
    fun newVisualConflictRepromptsEvenWhenPreviouslyVerified() {
        val existing = listOf(fact(5L, valueText = "18元", verified = true, clipId = 1L))
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元", clipId = 1L), visual("28元", clipId = 2L)),
            clipIds = setOf(1L, 2L)
        )
        val row = outcome.rows.single()
        assertEquals(5L, row.id)
        assertEquals(FactConflictState.PENDING.name, row.conflictState)
        assertFalse("新增口述 vs 画面冲突需重新待核对", row.verified)
        assertEquals("18元", row.valueText)
        assertEquals("18元", row.conflictVoiceValue)
        assertEquals("28元", row.conflictVisualValue)
        assertEquals(2L, row.conflictVisualClipId)
        assertEquals(1, outcome.resetToPending)
    }

    @Test
    fun changedVisualEvidenceResetsExistingAdjudicationToPending() {
        val existing = listOf(
            fact(
                5L,
                valueText = "18元",
                verified = true,
                state = FactConflictState.ADOPTED_VOICE,
                conflictVoice = "18元",
                conflictVisual = "28元",
                conflictVisualClipId = 2L
            )
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元"), visual("30元", clipId = 2L)),
            clipIds = setOf(1L, 2L)
        )
        val row = outcome.rows.single()
        assertEquals(FactConflictState.PENDING.name, row.conflictState)
        assertFalse("画面证据从 28 元变成 30 元，旧裁决不再适用", row.verified)
        assertEquals("30元", row.conflictVisualValue)
    }

    @Test
    fun visualEvidenceDisappearingResetsAdjudication() {
        val existing = listOf(
            fact(
                5L,
                valueText = "18元",
                verified = true,
                state = FactConflictState.ADOPTED_VOICE,
                conflictVoice = "18元",
                conflictVisual = "28元",
                conflictVisualClipId = 2L
            )
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元")),
            clipIds = setOf(1L, 2L)
        )
        val row = outcome.rows.single()
        assertEquals(FactConflictState.NONE.name, row.conflictState)
        assertFalse("冲突依据消失后需重新核对", row.verified)
    }

    @Test
    fun pendingConflictIsKeptWhenEvidenceUnchanged() {
        val existing = listOf(
            fact(
                5L,
                valueText = "18元",
                verified = false,
                state = FactConflictState.PENDING,
                conflictVoice = "18元",
                conflictVisual = "28元",
                conflictVisualClipId = 2L
            )
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元"), visual("28元", clipId = 2L)),
            clipIds = setOf(1L, 2L)
        )
        val row = outcome.rows.single()
        assertEquals(5L, row.id)
        assertEquals(FactConflictState.PENDING.name, row.conflictState)
        assertFalse(row.verified)
    }

    // ------------------------------------------------------------------
    // 3) 同价不同商品
    // ------------------------------------------------------------------

    @Test
    fun samePriceDifferentProductsAreDistinctEvidence() {
        assertNotEquals(
            FactValueTokens.token(FactCategory.PRICE, "美式18元"),
            FactValueTokens.token(FactCategory.PRICE, "拿铁18元")
        )
        assertEquals(
            FactValueTokens.token(FactCategory.PRICE, "¥18.00"),
            FactValueTokens.token(FactCategory.PRICE, "18 元")
        )
        assertEquals(
            FactValueTokens.token(FactCategory.PRICE, "18元/杯"),
            FactValueTokens.token(FactCategory.PRICE, "18元")
        )
        assertNotEquals(
            FactValueTokens.token(FactCategory.PRICE, "18元"),
            FactValueTokens.token(FactCategory.PRICE, "28元")
        )

        val existing = listOf(fact(5L, valueText = "美式18元", verified = true, clipId = 1L))
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("美式18元", clipId = 1L), voice("拿铁18元", clipId = 1L)),
            clipIds = setOf(1L)
        )
        assertEquals(2, outcome.rows.size)
        val americano = outcome.rows.first { it.valueText == "美式18元" }
        val latte = outcome.rows.first { it.valueText == "拿铁18元" }
        assertEquals(5L, americano.id)
        assertTrue(americano.verified)
        assertFalse("同价不同商品不能继承另一商品的确认", latte.verified)
        assertNotEquals(5L, latte.id)
    }

    @Test
    fun samePriceFromTwoClipsKeepsBothRows() {
        val existing = listOf(fact(5L, valueText = "18元", verified = true, clipId = 1L))
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元", clipId = 1L), voice("18元", clipId = 2L)),
            clipIds = setOf(1L, 2L)
        )
        assertEquals(2, outcome.rows.size)
        val first = outcome.rows.first { it.sourceClipId == 1L }
        val second = outcome.rows.first { it.sourceClipId == 2L }
        assertEquals(5L, first.id)
        assertTrue(first.verified)
        assertFalse(second.verified)
        assertNotEquals(5L, second.id)
    }

    // ------------------------------------------------------------------
    // 4) 人工修正保留 + 旧草稿不复活
    // ------------------------------------------------------------------

    @Test
    fun manualCorrectionSurvivesRebuildAndSuppressesOriginalDraft() {
        val originalToken = FactValueTokens.token(FactCategory.PRICE, "18元")
        val guard = ManualFactGuard(
            factId = 5L,
            projectId = projectId,
            sourceClipId = 1L,
            originalSourceType = FactSourceTypes.VOICE,
            category = FactCategory.PRICE,
            originalValue = "18元",
            originalToken = originalToken
        )
        val existing = listOf(
            fact(
                5L,
                valueText = "拿铁 28元",
                verified = true,
                clipId = 1L,
                sourceType = FactSourceTypes.MANUAL,
                label = "口述提及价格"
            ),
            fact(6L, valueText = "美式 18元", verified = true, clipId = 2L, label = "口述提及价格")
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(
                voice("18元", clipId = 1L),
                voice("美式 18元", clipId = 2L),
                voice("老街咖啡馆", clipId = 2L, category = FactCategory.PLACE, label = "口述提及地点/店名")
            ),
            clipIds = setOf(1L, 2L),
            manualGuards = listOf(guard)
        )
        assertEquals("被人工替换的 18 元旧草稿不得复活", 0, outcome.rows.count { it.sourceClipId == 1L && it.valueText == "18元" })
        val manual = outcome.rows.first { it.sourceClipId == 1L && it.sourceType == FactSourceTypes.MANUAL }
        assertEquals(5L, manual.id)
        assertEquals("拿铁 28元", manual.valueText)
        assertTrue(manual.verified)
        val otherClip = outcome.rows.first { it.sourceClipId == 2L && it.category == FactCategory.PRICE.name }
        assertEquals(6L, otherClip.id)
        assertTrue("其它片段同证据确认保留", otherClip.verified)
        val place = outcome.rows.first { it.category == FactCategory.PLACE.name }
        assertFalse(place.verified)
        assertEquals(2L, place.sourceClipId)
        assertEquals(1, outcome.manualKept)
        assertTrue(outcome.guardsToDrop.isEmpty())
    }

    @Test
    fun manualRowWithoutGuardIsStillKeptWhenDraftsOmitIt() {
        val existing = listOf(
            fact(
                9L,
                category = FactCategory.OTHER,
                valueText = "老板说豆子当天烘焙",
                verified = true,
                clipId = null,
                sourceType = FactSourceTypes.MANUAL,
                label = "人工录入"
            )
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元", clipId = 1L)),
            clipIds = setOf(1L)
        )
        val manual = outcome.rows.first { it.sourceType == FactSourceTypes.MANUAL }
        assertEquals(9L, manual.id)
        assertEquals("老板说豆子当天烘焙", manual.valueText)
        assertTrue(manual.verified)
        val price = outcome.rows.first { it.category == FactCategory.PRICE.name }
        assertFalse(price.verified)
    }

    @Test
    fun manualEditOfVisualOcrFactSuppressesOldOcrDraft() {
        val guard = ManualFactGuard(
            factId = 7L,
            projectId = projectId,
            sourceClipId = 2L,
            originalSourceType = FactSourceTypes.VISUAL_OCR,
            category = FactCategory.PRICE,
            originalValue = "18元",
            originalToken = FactValueTokens.token(FactCategory.PRICE, "18元")
        )
        val existing = listOf(
            fact(
                7L,
                valueText = "拿铁 22元",
                verified = true,
                clipId = 2L,
                sourceType = FactSourceTypes.MANUAL,
                label = "画面识别信息"
            )
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(visual("18元", clipId = 2L), voice("拿铁 22元", clipId = 1L)),
            clipIds = setOf(1L, 2L),
            manualGuards = listOf(guard)
        )
        assertEquals(0, outcome.rows.count { it.sourceType == FactSourceTypes.VISUAL_OCR && it.valueText == "18元" })
        val manual = outcome.rows.first { it.id == 7L }
        assertEquals("拿铁 22元", manual.valueText)
        assertEquals(FactSourceTypes.MANUAL, manual.sourceType)
        assertTrue(manual.verified)
    }

    // ------------------------------------------------------------------
    // 5) 删除来源 / 按范围更新 / 画面沿用
    // ------------------------------------------------------------------

    @Test
    fun deletedSourcePrunesAutoFactsButKeepsManualAndOtherClips() {
        val existing = listOf(
            fact(1L, valueText = "18元", verified = true, clipId = 1L),
            fact(2L, valueText = "30元", verified = true, clipId = 2L, label = "口述提及价格"),
            fact(3L, category = FactCategory.PLACE, valueText = "老街咖啡馆", verified = true, clipId = 1L, sourceType = FactSourceTypes.MANUAL, label = "人工修正"),
            fact(4L, valueText = "18元", verified = true, clipId = 1L, sourceType = FactSourceTypes.VISUAL_OCR, label = "画面识别信息")
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("30元", clipId = 2L)),
            clipIds = setOf(2L), // 片段 1 已被删除
        )
        assertTrue("片段 1 的自动价格事实应清理", outcome.rows.none { it.id == 1L })
        assertTrue("片段 1 的自动画面事实应清理", outcome.rows.none { it.id == 4L })
        assertTrue("人工修正行即使来源片段已删也保留", outcome.rows.any { it.id == 3L && it.valueText == "老街咖啡馆" })
        val other = outcome.rows.first { it.id == 2L }
        assertEquals("30元", other.valueText)
        assertTrue("其它片段事实及确认保留", other.verified)
    }

    @Test
    fun scopedUpdateKeepsOtherClipFacts() {
        val existing = listOf(
            fact(1L, valueText = "18元", verified = true, clipId = 1L),
            fact(2L, valueText = "30元", verified = true, clipId = 2L, label = "口述提及价格")
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("28元", clipId = 1L)),
            clipIds = setOf(1L, 2L),
            scopeClipIds = setOf(1L)
        )
        val updated = outcome.rows.first { it.sourceClipId == 1L }
        assertEquals("28元", updated.valueText)
        assertFalse(updated.verified)
        val other = outcome.rows.first { it.id == 2L }
        assertEquals("30元", other.valueText)
        assertTrue(other.verified)
    }

    @Test
    fun carriedVisualFactsSurviveWhenNoVisualDraftsProvided() {
        val existing = listOf(
            fact(3L, valueText = "28元", verified = true, clipId = 2L, sourceType = FactSourceTypes.VISUAL_OCR, label = "画面识别信息")
        )
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元", clipId = 1L)),
            clipIds = setOf(1L, 2L)
        )
        // 沿用既有画面事实后会与口述 18 元比对：冲突待裁决，画面行并入口述行。
        val row = outcome.rows.single()
        assertEquals(FactConflictState.PENDING.name, row.conflictState)
        assertEquals("28元", row.conflictVisualValue)
        assertEquals(2L, row.conflictVisualClipId)
        assertFalse(row.verified)

        val onlyVisual = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = emptyList(),
            clipIds = setOf(1L, 2L)
        )
        val kept = onlyVisual.rows.single()
        assertEquals(3L, kept.id)
        assertEquals("28元", kept.valueText)
        assertTrue("无新画面草稿时既有画面事实的确认保留", kept.verified)
    }

    @Test
    fun demoProjectPrefixesNewRowsAndKeepsExistingDemoLabel() {
        val existing = listOf(fact(5L, valueText = "18元", verified = true, label = "演示数据 · 口述提及价格"))
        val outcome = FactReconciliationEngine.reconcile(
            projectId = projectId,
            existing = existing,
            drafts = listOf(voice("18元"), voice("28元", clipId = 2L)),
            clipIds = setOf(1L, 2L),
            isDemoProject = true
        )
        val kept = outcome.rows.first { it.id == 5L }
        assertEquals("演示数据 · 口述提及价格", kept.label)
        val added = outcome.rows.first { it.sourceClipId == 2L }
        assertTrue(added.label.startsWith("演示数据 · "))
    }

    // ------------------------------------------------------------------
    // 6) 人工守卫持久化（断开重进）
    // ------------------------------------------------------------------

    @Test
    fun manualGuardPersistsAcrossReopen() {
        val kv = InMemoryKeyValueStore()
        val store = FactManualGuardStore(kv)
        val guard = ManualFactGuard(
            factId = 5L,
            projectId = projectId,
            sourceClipId = 1L,
            originalSourceType = FactSourceTypes.VOICE,
            category = FactCategory.PRICE,
            originalValue = "18元",
            originalToken = FactValueTokens.token(FactCategory.PRICE, "18元")
        )
        store.save(guard)
        val reopened = FactManualGuardStore(kv.reopen())
        assertEquals(listOf(guard), reopened.list(projectId))
        assertTrue(reopened.list(99L).isEmpty())
        reopened.removeIds(projectId, listOf(5L))
        assertTrue(FactManualGuardStore(kv.reopen()).list(projectId).isEmpty())
    }

    // ------------------------------------------------------------------
    // 7) 跨片段账本联动
    // ------------------------------------------------------------------

    private fun row(id: Long, value: String, clipId: Long) = fact(id, valueText = value, clipId = clipId, verified = true)

    @Test
    fun ledgerAdjudicationSurvivesUnchangedEvidenceAndDropsOnPriceOrSourceChange() {
        val clips: List<ClipEntity> = listOf(clip(1L, 0), clip(2L, 1))
        val rows = listOf(row(1L, "18元", 1L), row(2L, "28元", 2L))
        val ledger = FactLedgerEngine.build(rows, clips)
        assertEquals(1, ledger.issues.size)
        val issueKey = ledger.issues.single().issueKey
        val json = FactLedgerEngine.adjudicate(null, issueKey, CrossFactResolution.ADOPTED, "28元", nowMs = 100L)

        // 相同证据：裁决保留
        val retainedSame = FactLedgerEngine.retainAdjudicationsFor(json, rows, clips)
        val decodedSame = FactLedgerCodecTestAccess.decode(retainedSame)
        assertTrue(decodedSame.containsKey(issueKey))
        val rebuiltSame = FactLedgerEngine.build(rows, clips, decodedSame)
        assertEquals(CrossFactResolution.ADOPTED, rebuiltSame.issues.single().resolution)
        assertEquals("28元", rebuiltSame.issues.single().adoptedValue)

        // 变价 18→20：旧 issueKey 失效，裁决被清理，新冲突重新待确认
        val changedPriceRows = listOf(row(1L, "20元", 1L), row(2L, "28元", 2L))
        val retainedAfterPrice = FactLedgerEngine.retainAdjudicationsFor(json, changedPriceRows, clips)
        assertEquals("旧价格的跨片段裁决应失效", "", retainedAfterPrice)
        val rebuiltPrice = FactLedgerEngine.build(changedPriceRows, clips, FactLedgerCodecTestAccess.decode(retainedAfterPrice))
        assertEquals(1, rebuiltPrice.issues.size)
        assertEquals(CrossFactResolution.PENDING, rebuiltPrice.issues.single().resolution)
        assertEquals(1, rebuiltPrice.pendingIssueCount)

        // 换来源：把 18 元事实换到片段 2 的另一条价格，原组合消失 → 旧裁决失效
        val changedSourceRows = listOf(row(1L, "18元", 1L), row(2L, "28元", 2L), row(3L, "9.9元", 2L))
        val retainedAfterSource = FactLedgerEngine.retainAdjudicationsFor(json, changedSourceRows, clips)
        assertTrue(FactLedgerCodecTestAccess.decode(retainedAfterSource).containsKey(issueKey))

        // 删除来源：移除片段 2 的事实后不再存在跨片段冲突 → 裁决清理
        val retainedAfterDelete = FactLedgerEngine.retainAdjudicationsFor(json, listOf(row(1L, "18元", 1L)), clips)
        assertEquals("", retainedAfterDelete)
    }

    @Test
    fun ledgerDetectsSamePriceFromDifferentClipsOnlyOnRealMismatch() {
        val clips = listOf(clip(1L, 0), clip(2L, 1))
        val samePrice = listOf(row(1L, "18元", 1L), row(2L, "18元", 2L))
        assertEquals(0, FactLedgerEngine.build(samePrice, clips).issues.size)
        val differentProducts = listOf(
            row(1L, "美式18元", 1L),
            row(2L, "拿铁28元", 2L)
        )
        val ledger = FactLedgerEngine.build(differentProducts, clips)
        // 价格数值 18 vs 28 无交集 → 跨片段疑似不一致，待用户确认
        assertEquals(1, ledger.issues.size)
        assertEquals(CrossFactResolution.PENDING, ledger.issues.single().resolution)
    }

    private object FactLedgerCodecTestAccess {
        fun decode(json: String?): Map<String, com.cuelens.app.factledger.CrossFactAdjudication> =
            com.cuelens.app.factledger.FactLedgerCodec.decode(json)
    }
}
