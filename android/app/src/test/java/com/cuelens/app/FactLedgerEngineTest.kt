package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.factledger.CrossFactAdjudication
import com.cuelens.app.factledger.CrossFactResolution
import com.cuelens.app.factledger.FactLedgerCodec
import com.cuelens.app.factledger.FactLedgerEngine
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.SharingScope
import com.cuelens.app.prepublish.PrePublishCheckEngine
import com.cuelens.app.prepublish.PrePublishCheckInput
import com.cuelens.app.prepublish.PrePublishStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「跨片段事实一致性账本」纯 Kotlin 聚合 / 检测 / 裁决（[FactLedgerEngine] / [FactLedgerCodec]）的 JVM 单元测试：
 * 覆盖多片段价格/店名/地点冲突、无冲突、口述-画面去重、裁决状态与门禁计数、稳定键回挂、
 * 编解码宽容性，以及合规总检预留项接入（不改变既有 FactConflictEngine 行为）。
 */
class FactLedgerEngineTest {

    // ---------------------------------------------------------------------
    // 测试数据构造
    // ---------------------------------------------------------------------

    private fun clip(
        id: Long,
        order: Int = id.toInt(),
        durationMs: Long = 6_000L,
        trimStart: Long = 0L,
        trimEnd: Long = 0L
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/cuelens_ledger_test_$id.mp4",
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 88,
        exposureScore = 86,
        stabilityScore = 90,
        engineTag = "TEST",
        timelineOrder = order,
        trimStartMs = trimStart,
        trimEndMs = trimEnd
    )

    private fun fact(
        id: Long,
        category: FactCategory = FactCategory.PRICE,
        value: String = "18元",
        clipId: Long? = 1L,
        sourceType: String = FactSourceTypes.VOICE,
        verified: Boolean = false,
        conflictState: FactConflictState = FactConflictState.NONE,
        conflictVisualValue: String = "",
        conflictVisualClipId: Long? = null,
        label: String = "口述价格"
    ): FactCheckEntity = FactCheckEntity(
        id = id,
        projectId = 1L,
        category = category.name,
        label = label,
        valueText = value,
        verified = verified,
        sourceClipId = clipId,
        sourceType = sourceType,
        conflictState = conflictState.name,
        conflictVoiceValue = if (conflictState.isConflict) value else "",
        conflictVisualValue = conflictVisualValue,
        conflictVisualClipId = conflictVisualClipId
    )

    private fun project(scope: SharingScope = SharingScope.PUBLIC, ledgerJson: String = ""): ProjectEntity =
        ProjectEntity(
            id = 1L,
            title = "测试随拍",
            templateName = "FOOD_EXPLORE",
            userIntent = "记录探店",
            sharingScope = scope.name,
            factLedgerJson = ledgerJson
        )

    // ---------------------------------------------------------------------
    // 账本聚合 / 时间轴
    // ---------------------------------------------------------------------

    @Test
    fun `empty project produces empty ledger`() {
        val ledger = FactLedgerEngine.build(emptyList(), emptyList())
        assertEquals(0, ledger.totalFacts)
        assertEquals(0, ledger.gatePendingCount)
        assertTrue(ledger.groups.isEmpty())
        assertTrue(ledger.issues.isEmpty())
    }

    @Test
    fun `groups ordered price place time other and entries by timeline order`() {
        val clips = listOf(clip(1L, order = 0), clip(2L, order = 1), clip(3L, order = 2))
        val facts = listOf(
            fact(11L, FactCategory.OTHER, "奶泡细腻", clipId = 3L),
            fact(12L, FactCategory.PLACE, "老街咖啡馆", clipId = 2L),
            fact(13L, FactCategory.PRICE, "28元", clipId = 3L),
            fact(14L, FactCategory.PRICE, "18元", clipId = 1L),
            fact(15L, FactCategory.TIME, "9:00-22:00", clipId = 2L)
        )
        val ledger = FactLedgerEngine.build(facts, clips)
        assertEquals(
            listOf(FactCategory.PRICE, FactCategory.PLACE, FactCategory.TIME, FactCategory.OTHER),
            ledger.groups.map { it.category }
        )
        val priceEntries = ledger.groups.first { it.category == FactCategory.PRICE }.entries
        assertEquals(listOf(14L, 13L), priceEntries.map { it.factId })
        assertEquals(listOf(1, 3), priceEntries.map { it.clipOrder })
        assertEquals(5, ledger.totalFacts)
    }

    @Test
    fun `clip label shows order and trim range without file path`() {
        val clips = listOf(clip(1L, order = 0, trimStart = 1_000L, trimEnd = 5_000L))
        val ledger = FactLedgerEngine.build(listOf(fact(1L, clipId = 1L)), clips)
        val entry = ledger.groups.single().entries.single()
        assertEquals("第 1 段（00:01–00:05）", entry.clipLabel)
        assertFalse(entry.clipLabel.contains("/tmp/"))
    }

    @Test
    fun `deleted clip and null clip get honest labels`() {
        val ledger = FactLedgerEngine.build(
            listOf(fact(1L, clipId = 99L), fact(2L, clipId = null)),
            listOf(clip(1L))
        )
        val entries = ledger.groups.single().entries
        val deleted = entries.first { it.factId == 1L }
        assertEquals(null, deleted.clipOrder)
        assertEquals("来源片段已不在时间线（可能已删除）", deleted.clipLabel)
        val noClip = entries.first { it.factId == 2L }
        assertEquals("未记录来源片段", noClip.clipLabel)
    }

    @Test
    fun `source type labels distinguish voice and visual`() {
        val facts = listOf(
            fact(1L, value = "18元", clipId = 1L),
            fact(2L, value = "28元", clipId = 2L, sourceType = FactSourceTypes.VISUAL_OCR, label = "画面招牌识别")
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        val entries = ledger.groups.single().entries
        assertEquals("口述/字幕", entries.first { it.factId == 1L }.sourceLabel)
        assertEquals("画面 OCR", entries.first { it.factId == 2L }.sourceLabel)
        assertTrue(entries.first { it.factId == 2L }.isVisual)
    }

    @Test
    fun `verification status reuses FactConflictEngine semantics`() {
        // 各片段价格归一化后等值（18 元），不产生跨片段冲突，单独验证核对状态口径
        val facts = listOf(
            fact(1L, value = "18元", clipId = 1L, verified = true, conflictState = FactConflictState.PENDING),
            fact(2L, value = "¥18", clipId = 2L, verified = true, conflictState = FactConflictState.UNDETERMINED),
            fact(3L, value = "18块", clipId = 3L, verified = true, conflictState = FactConflictState.CONSISTENT),
            fact(4L, value = "18元/杯", clipId = 4L, verified = false)
        )
        val clips = (1L..4L).map { clip(it) }
        val ledger = FactLedgerEngine.build(facts, clips)
        val entries = ledger.groups.single().entries.associateBy { it.factId }
        // 待裁决 / 无法判断即使 verified=true 也不计为已核对（与引擎完全同口径）
        assertFalse(entries.getValue(1L).effectivelyVerified)
        assertFalse(entries.getValue(2L).effectivelyVerified)
        assertTrue(entries.getValue(3L).effectivelyVerified)
        assertFalse(entries.getValue(4L).effectivelyVerified)
        assertEquals(1, ledger.effectivelyVerifiedCount)
        // 待核对：PENDING 恒需处理；UNDETERMINED 不阻塞；普通未核对需处理
        assertEquals(2, ledger.rowNeedsReviewCount)
        assertTrue(ledger.issues.isEmpty())
        assertEquals(2, ledger.gatePendingCount)
    }

    @Test
    fun `voice row visual evidence is surfaced in ledger`() {
        val facts = listOf(
            fact(
                1L, value = "18元", clipId = 1L,
                conflictState = FactConflictState.CONSISTENT,
                conflictVisualValue = "美式 18元",
                conflictVisualClipId = 2L
            )
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        val entry = ledger.groups.single().entries.single()
        assertEquals("美式 18元", entry.visualEvidence)
        assertEquals("第 2 段（00:00–00:06）", entry.visualEvidenceClipLabel)
    }

    // ---------------------------------------------------------------------
    // 跨片段检测：价格
    // ---------------------------------------------------------------------

    @Test
    fun `multi clip price conflict detected as pending issue`() {
        val facts = listOf(fact(1L, value = "18元", clipId = 1L), fact(2L, value = "28元", clipId = 2L))
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        assertEquals(1, ledger.issues.size)
        val issue = ledger.issues.single()
        assertEquals(CrossFactResolution.PENDING, issue.resolution)
        assertTrue(issue.isPending)
        assertEquals(FactCategory.PRICE, issue.category)
        assertEquals("18元", issue.left.valueText)
        assertEquals("28元", issue.right.valueText)
        assertTrue(issue.reason.contains("价格数值不一致"))
        // 门禁：2 条普通待核对 + 1 条跨片段待确认
        assertEquals(3, ledger.gatePendingCount)
        assertEquals(1, ledger.pendingIssueCount)
    }

    @Test
    fun `price normalization reused - equivalent values do not conflict`() {
        val clips = listOf(clip(1L), clip(2L), clip(3L))
        val facts = listOf(
            fact(1L, value = "¥18", clipId = 1L),
            fact(2L, value = "18元", clipId = 2L),
            fact(3L, value = "18-28元", clipId = 3L)
        )
        val ledger = FactLedgerEngine.build(facts, clips)
        assertTrue(ledger.issues.isEmpty())
        assertEquals(0, ledger.pendingIssueCount)
    }

    @Test
    fun `three clips three prices produce pairwise issues`() {
        val facts = listOf(
            fact(1L, value = "18元", clipId = 1L),
            fact(2L, value = "28元", clipId = 2L),
            fact(3L, value = "30元", clipId = 3L)
        )
        val ledger = FactLedgerEngine.build(facts, (1L..3L).map { clip(it) })
        assertEquals(3, ledger.issues.size)
        assertEquals(3, ledger.pendingIssueCount)
        assertEquals(3, ledger.issues.map { it.issueKey }.distinct().size)
    }

    @Test
    fun `same clip different values not cross clip issue`() {
        val facts = listOf(fact(1L, value = "18元", clipId = 1L), fact(2L, value = "28元", clipId = 1L))
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L)))
        assertTrue(ledger.issues.isEmpty())
    }

    @Test
    fun `voice vs visual cross clip conflict detected when row has no conflict state`() {
        val facts = listOf(
            fact(1L, value = "18元", clipId = 1L),
            fact(2L, value = "28元", clipId = 2L, sourceType = FactSourceTypes.VISUAL_OCR)
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        assertEquals(1, ledger.issues.size)
        assertEquals(FactSourceTypes.VOICE, ledger.issues.single().left.sourceType)
        assertEquals(FactSourceTypes.VISUAL_OCR, ledger.issues.single().right.sourceType)
    }

    @Test
    fun `visual vs visual cross clip conflict detected`() {
        val facts = listOf(
            fact(1L, value = "18元", clipId = 1L, sourceType = FactSourceTypes.VISUAL_OCR),
            fact(2L, value = "28元", clipId = 2L, sourceType = FactSourceTypes.VISUAL_OCR)
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        assertEquals(1, ledger.issues.size)
    }

    @Test
    fun `pending row conflict with same visual evidence not double counted`() {
        val facts = listOf(
            fact(
                1L, value = "18元", clipId = 1L,
                conflictState = FactConflictState.PENDING,
                conflictVisualValue = "28元",
                conflictVisualClipId = 2L
            ),
            fact(2L, value = "28元", clipId = 2L, sourceType = FactSourceTypes.VISUAL_OCR, verified = true)
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        // 行级冲突状态机已覆盖该口述-画面矛盾：不重复生成跨片段条目
        assertTrue(ledger.issues.isEmpty())
        assertEquals(1, ledger.rowNeedsReviewCount)
        assertEquals(1, ledger.gatePendingCount)
    }

    @Test
    fun `adjudicated row conflict with same visual evidence not resurfaced`() {
        val facts = listOf(
            fact(
                1L, value = "28元", clipId = 1L, verified = true,
                conflictState = FactConflictState.ADOPTED_VISUAL,
                conflictVisualValue = "28元",
                conflictVisualClipId = 2L
            ),
            fact(2L, value = "28元", clipId = 2L, sourceType = FactSourceTypes.VISUAL_OCR, verified = true)
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        assertTrue(ledger.issues.isEmpty())
        assertEquals(0, ledger.gatePendingCount)
    }

    @Test
    fun `consistent row does not hide conflicting visual from another clip`() {
        val facts = listOf(
            fact(
                1L, value = "18元", clipId = 1L,
                conflictState = FactConflictState.CONSISTENT,
                conflictVisualValue = "18元",
                conflictVisualClipId = 1L
            ),
            fact(2L, value = "28元", clipId = 2L, sourceType = FactSourceTypes.VISUAL_OCR)
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        // 行级“与画面一致”只覆盖同片段依据；另一片段画面矛盾仍被账本捕获
        assertEquals(1, ledger.issues.size)
        assertEquals(1, ledger.pendingIssueCount)
    }

    @Test
    fun `duplicate fact rows deduped by content key`() {
        val facts = listOf(
            fact(1L, value = "18元", clipId = 1L),
            fact(2L, value = "28元", clipId = 2L),
            fact(3L, value = "18元", clipId = 1L),
            fact(4L, value = "28元", clipId = 2L)
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        assertEquals(1, ledger.issues.size)
    }

    // ---------------------------------------------------------------------
    // 跨片段检测：店名 / 地点
    // ---------------------------------------------------------------------

    @Test
    fun `shop name conflict across clips detected`() {
        val facts = listOf(
            fact(1L, FactCategory.PLACE, "老街咖啡馆", clipId = 1L, label = "店名"),
            fact(2L, FactCategory.PLACE, "星巴克", clipId = 2L, label = "店名")
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        assertEquals(1, ledger.issues.size)
        assertEquals(FactCategory.PLACE, ledger.issues.single().category)
        assertTrue(ledger.issues.single().reason.contains("店名/地点"))
    }

    @Test
    fun `branch suffix and type suffix variants do not conflict`() {
        val facts = listOf(
            fact(1L, FactCategory.PLACE, "星巴克（人民路店）", clipId = 1L),
            fact(2L, FactCategory.PLACE, "星巴克2号店", clipId = 2L),
            fact(3L, FactCategory.PLACE, "星巴克咖啡", clipId = 3L)
        )
        val ledger = FactLedgerEngine.build(facts, (1L..3L).map { clip(it) })
        assertTrue(ledger.issues.isEmpty())
    }

    @Test
    fun `place conflict across clips detected`() {
        val facts = listOf(
            fact(1L, FactCategory.PLACE, "人民公园东门", clipId = 1L, label = "拍摄地点"),
            fact(2L, FactCategory.PLACE, "中山路步行街", clipId = 2L, label = "拍摄地点")
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        assertEquals(1, ledger.issues.size)
    }

    @Test
    fun `voice vs visual shop name conflict across clips detected`() {
        val facts = listOf(
            fact(1L, FactCategory.PLACE, "老街咖啡馆", clipId = 1L),
            fact(2L, FactCategory.PLACE, "星巴克", clipId = 2L, sourceType = FactSourceTypes.VISUAL_OCR)
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        assertEquals(1, ledger.issues.size)
    }

    // ---------------------------------------------------------------------
    // 检测边界：空值 / 无来源 / 非检测类别
    // ---------------------------------------------------------------------

    @Test
    fun `blank values and null clip facts skipped in detection`() {
        val facts = listOf(
            fact(1L, value = "18元", clipId = 1L),
            fact(2L, value = "  ", clipId = 2L),
            fact(3L, value = "28元", clipId = null)
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        assertTrue(ledger.issues.isEmpty())
        // 账本仍如实列出全部事实
        assertEquals(3, ledger.totalFacts)
    }

    @Test
    fun `time and other categories listed but not auto detected`() {
        val facts = listOf(
            fact(1L, FactCategory.TIME, "9:00-22:00", clipId = 1L),
            fact(2L, FactCategory.TIME, "10:00-23:00", clipId = 2L),
            fact(3L, FactCategory.OTHER, "奶泡细腻", clipId = 1L),
            fact(4L, FactCategory.OTHER, "服务冷淡", clipId = 2L)
        )
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L), clip(2L)))
        assertTrue(ledger.issues.isEmpty())
        assertEquals(2, ledger.groups.size)
    }

    @Test
    fun `deleted source clip still allows detection with honest label`() {
        val facts = listOf(fact(1L, value = "18元", clipId = 1L), fact(2L, value = "28元", clipId = 2L))
        val ledger = FactLedgerEngine.build(facts, listOf(clip(1L)))
        assertEquals(1, ledger.issues.size)
        assertEquals("来源片段已不在时间线（可能已删除）", ledger.issues.single().right.clipLabel)
    }

    // ---------------------------------------------------------------------
    // 裁决状态机与门禁计数
    // ---------------------------------------------------------------------

    @Test
    fun `adopt value resolves issue and removes gate count`() {
        val facts = listOf(fact(1L, value = "18元", clipId = 1L), fact(2L, value = "28元", clipId = 2L))
        val clips = listOf(clip(1L), clip(2L))
        val pending = FactLedgerEngine.build(facts, clips)
        val key = pending.issues.single().issueKey
        val json = FactLedgerEngine.adjudicate("", key, CrossFactResolution.ADOPTED, "28元", nowMs = 123L)
        val resolved = FactLedgerEngine.build(facts, clips, FactLedgerCodec.decode(json))
        val issue = resolved.issues.single()
        assertEquals(CrossFactResolution.ADOPTED, issue.resolution)
        assertEquals("28元", issue.adoptedValue)
        assertEquals(0, resolved.pendingIssueCount)
        assertEquals(1, resolved.resolvedIssueCount)
        // 已裁决不再阻塞导出；两条普通待核对事实仍按既有口径计数
        assertEquals(2, resolved.gatePendingCount)
    }

    @Test
    fun `undetermined resolves issue without blocking gate`() {
        val facts = listOf(fact(1L, value = "18元", clipId = 1L), fact(2L, value = "28元", clipId = 2L))
        val clips = listOf(clip(1L), clip(2L))
        val key = FactLedgerEngine.build(facts, clips).issues.single().issueKey
        val json = FactLedgerEngine.adjudicate("", key, CrossFactResolution.UNDETERMINED, nowMs = 1L)
        val ledger = FactLedgerEngine.build(facts, clips, FactLedgerCodec.decode(json))
        assertEquals(CrossFactResolution.UNDETERMINED, ledger.issues.single().resolution)
        assertEquals("", ledger.issues.single().adoptedValue)
        assertEquals(0, ledger.pendingIssueCount)
        assertEquals(2, ledger.gatePendingCount)
    }

    @Test
    fun `reset adjudication returns issue to pending`() {
        val facts = listOf(fact(1L, value = "18元", clipId = 1L), fact(2L, value = "28元", clipId = 2L))
        val clips = listOf(clip(1L), clip(2L))
        val key = FactLedgerEngine.build(facts, clips).issues.single().issueKey
        val adopted = FactLedgerEngine.adjudicate("", key, CrossFactResolution.ADOPTED, "18元")
        val reset = FactLedgerEngine.resetAdjudication(adopted, key)
        val ledger = FactLedgerEngine.build(facts, clips, FactLedgerCodec.decode(reset))
        assertEquals(CrossFactResolution.PENDING, ledger.issues.single().resolution)
        assertEquals(1, ledger.pendingIssueCount)
        assertEquals(3, ledger.gatePendingCount)
    }

    @Test
    fun `adjudicate with pending resolution removes decision`() {
        val key = "PRICE|1:VOICE:18元|2:VOICE:28元"
        val adopted = FactLedgerEngine.adjudicate("", key, CrossFactResolution.ADOPTED, "18元")
        assertTrue(FactLedgerCodec.decode(adopted).containsKey(key))
        val removed = FactLedgerEngine.adjudicate(adopted, key, CrossFactResolution.PENDING)
        assertFalse(FactLedgerCodec.decode(removed).containsKey(key))
    }

    @Test
    fun `adjudication does not modify fact rows`() {
        val facts = listOf(fact(1L, value = "18元", clipId = 1L), fact(2L, value = "28元", clipId = 2L))
        val clips = listOf(clip(1L), clip(2L))
        val key = FactLedgerEngine.build(facts, clips).issues.single().issueKey
        val json = FactLedgerEngine.adjudicate("", key, CrossFactResolution.ADOPTED, "28元")
        val ledger = FactLedgerEngine.build(facts, clips, FactLedgerCodec.decode(json))
        // 裁决只作用于账本：事实行原文 / verified / conflictState 均保持不变
        assertEquals("18元", facts[0].valueText)
        assertEquals("28元", facts[1].valueText)
        assertFalse(facts[0].verified)
        assertEquals(FactConflictState.NONE.name, facts[0].conflictState)
        assertEquals(0, ledger.effectivelyVerifiedCount)
    }

    @Test
    fun `issue key stable across fact id rebuild and order independent`() {
        val a = fact(1L, value = "18元", clipId = 1L)
        val b = fact(2L, value = "28元", clipId = 2L)
        val keyAB = FactLedgerEngine.issueKey(FactCategory.PRICE, a, b)
        val keyBA = FactLedgerEngine.issueKey(FactCategory.PRICE, b, a)
        assertEquals(keyAB, keyBA)
        // 事实行重建（数据库 id 变化）后键不变，裁决可回挂
        val rebuiltA = a.copy(id = 101L)
        val rebuiltB = b.copy(id = 102L)
        assertEquals(keyAB, FactLedgerEngine.issueKey(FactCategory.PRICE, rebuiltA, rebuiltB))
        val json = FactLedgerEngine.adjudicate("", keyAB, CrossFactResolution.ADOPTED, "18元")
        val ledger = FactLedgerEngine.build(listOf(rebuiltA, rebuiltB), listOf(clip(1L), clip(2L)), FactLedgerCodec.decode(json))
        assertEquals(CrossFactResolution.ADOPTED, ledger.issues.single().resolution)
        assertEquals(0, ledger.pendingIssueCount)
    }

    @Test
    fun `different values produce different keys`() {
        val a = fact(1L, value = "18元", clipId = 1L)
        val b = fact(2L, value = "28元", clipId = 2L)
        val c = fact(3L, value = "30元", clipId = 2L)
        assertNotEquals(
            FactLedgerEngine.issueKey(FactCategory.PRICE, a, b),
            FactLedgerEngine.issueKey(FactCategory.PRICE, a, c)
        )
    }

    @Test
    fun `buildFromProject decodes persisted adjudications`() {
        val facts = listOf(fact(1L, value = "18元", clipId = 1L), fact(2L, value = "28元", clipId = 2L))
        val clips = listOf(clip(1L), clip(2L))
        val key = FactLedgerEngine.build(facts, clips).issues.single().issueKey
        val json = FactLedgerEngine.adjudicate("", key, CrossFactResolution.UNDETERMINED)
        val ledger = FactLedgerEngine.buildFromProject(project(ledgerJson = json), facts, clips)
        assertEquals(CrossFactResolution.UNDETERMINED, ledger.issues.single().resolution)
        assertEquals(0, ledger.pendingIssueCount)
    }

    // ---------------------------------------------------------------------
    // 编解码
    // ---------------------------------------------------------------------

    @Test
    fun `codec roundtrip preserves decisions`() {
        val decisions = mapOf(
            "k1" to CrossFactAdjudication(CrossFactResolution.ADOPTED, "28元", 100L),
            "k2" to CrossFactAdjudication(CrossFactResolution.UNDETERMINED, "", 200L)
        )
        val decoded = FactLedgerCodec.decode(FactLedgerCodec.encode(decisions))
        assertEquals(decisions, decoded)
    }

    @Test
    fun `codec empty and malformed inputs degrade safely`() {
        assertTrue(FactLedgerCodec.decode(null).isEmpty())
        assertTrue(FactLedgerCodec.decode("").isEmpty())
        assertTrue(FactLedgerCodec.decode("   ").isEmpty())
        assertTrue(FactLedgerCodec.decode("not json").isEmpty())
        assertTrue(FactLedgerCodec.decode("{\"v\":1}").isEmpty())
        assertEquals("", FactLedgerCodec.encode(emptyMap()))
    }

    @Test
    fun `codec skips unknown and pending resolutions`() {
        val raw = """{"v":1,"decisions":{"k1":{"resolution":"BOGUS"},"k2":{"resolution":"PENDING"},"k3":{"resolution":"ADOPTED","adoptedValue":"18元","decidedAtMs":5}}}"""
        val decoded = FactLedgerCodec.decode(raw)
        assertEquals(setOf("k3"), decoded.keys)
        assertEquals("18元", decoded.getValue("k3").adoptedValue)
        assertEquals(5L, decoded.getValue("k3").decidedAtMs)
    }

    // ---------------------------------------------------------------------
    // 合规总检 / 门禁接入
    // ---------------------------------------------------------------------

    @Test
    fun `pending issue descriptions only include unresolved issues`() {
        val facts = listOf(
            fact(1L, value = "18元", clipId = 1L),
            fact(2L, value = "28元", clipId = 2L),
            fact(3L, FactCategory.PLACE, "老街咖啡馆", clipId = 1L),
            fact(4L, FactCategory.PLACE, "星巴克", clipId = 2L)
        )
        val clips = listOf(clip(1L), clip(2L))
        val pending = FactLedgerEngine.build(facts, clips)
        assertEquals(2, FactLedgerEngine.pendingIssueDescriptions(pending).size)
        val priceKey = pending.issues.first { it.category == FactCategory.PRICE }.issueKey
        val json = FactLedgerEngine.adjudicate("", priceKey, CrossFactResolution.ADOPTED, "18元")
        val resolved = FactLedgerEngine.build(facts, clips, FactLedgerCodec.decode(json))
        val descriptions = FactLedgerEngine.pendingIssueDescriptions(resolved)
        assertEquals(1, descriptions.size)
        assertTrue(descriptions.single().contains("地点/店名"))
        assertTrue(descriptions.single().contains("老街咖啡馆"))
        assertTrue(descriptions.single().contains("第 1 段"))
    }

    @Test
    fun `prepublish cross clip item warns on pending issues and passes when resolved`() {
        val facts = listOf(fact(1L, value = "18元", clipId = 1L), fact(2L, value = "28元", clipId = 2L))
        val clips = listOf(clip(1L), clip(2L))
        val ledger = FactLedgerEngine.build(facts, clips)
        val input = PrePublishCheckInput(
            project = project(),
            clips = clips,
            facts = facts,
            crossClipConflicts = FactLedgerEngine.pendingIssueDescriptions(ledger)
        )
        val report = PrePublishCheckEngine.evaluate(input)
        val crossItem = report.items.first { it.id == PrePublishCheckEngine.RULE_CROSS_CLIP }
        assertEquals(PrePublishStatus.WARN, crossItem.status)
        assertEquals(1, crossItem.details.size)
        // 既有事实门禁口径不变：普通待核对事实仍为提醒
        val factItem = report.items.first { it.id == PrePublishCheckEngine.RULE_FACTS }
        assertEquals(PrePublishStatus.WARN, factItem.status)

        val key = ledger.issues.single().issueKey
        val json = FactLedgerEngine.adjudicate("", key, CrossFactResolution.UNDETERMINED)
        val resolvedLedger = FactLedgerEngine.build(facts, clips, FactLedgerCodec.decode(json))
        val resolvedReport = PrePublishCheckEngine.evaluate(
            input.copy(crossClipConflicts = FactLedgerEngine.pendingIssueDescriptions(resolvedLedger))
        )
        assertEquals(
            PrePublishStatus.PASS,
            resolvedReport.items.first { it.id == PrePublishCheckEngine.RULE_CROSS_CLIP }.status
        )
    }

    @Test
    fun `prepublish fact gate semantics unchanged by ledger`() {
        // 行级 PENDING 冲突在公开发布下仍为不通过（原 FactConflictEngine / 合规总检口径不变）
        val facts = listOf(
            fact(1L, value = "18元", clipId = 1L, conflictState = FactConflictState.PENDING, conflictVisualValue = "28元", conflictVisualClipId = 1L)
        )
        val report = PrePublishCheckEngine.evaluate(
            PrePublishCheckInput(project = project(), clips = listOf(clip(1L)), facts = facts)
        )
        assertEquals(
            PrePublishStatus.FAIL,
            report.items.first { it.id == PrePublishCheckEngine.RULE_FACTS }.status
        )
        // 引擎自身口径未被账本改动
        assertTrue(FactConflictEngine.needsReview(false, FactConflictState.PENDING))
        assertFalse(FactConflictEngine.isEffectivelyVerified(true, FactConflictState.PENDING))
        assertFalse(FactConflictEngine.needsReview(false, FactConflictState.UNDETERMINED))
    }
}
