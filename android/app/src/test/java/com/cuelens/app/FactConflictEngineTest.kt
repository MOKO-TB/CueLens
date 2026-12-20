package com.cuelens.app

import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.fact.AnnotatedFact
import com.cuelens.app.fact.FactCompareStatus
import com.cuelens.app.fact.FactComparison
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactInput
import com.cuelens.app.fact.FactRecord
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.fact.FactVerdict
import com.cuelens.app.model.FactCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FactConflictEngineTest {

    private fun voice(value: String, category: FactCategory, clipId: Long? = 1L, label: String = "口述事实") =
        FactInput(category = category, value = value, sourceType = FactSourceTypes.VOICE, sourceClipId = clipId, label = label)

    private fun visual(value: String, category: FactCategory, clipId: Long? = 2L, label: String = "招牌/菜单") =
        FactInput(category = category, value = value, sourceType = FactSourceTypes.VISUAL_OCR, sourceClipId = clipId, label = label)

    private fun compareOne(voice: FactInput, vararg visuals: FactInput): FactComparison =
        FactConflictEngine.compareOne(voice, visuals.toList())

    private fun conflictRecord(
        voiceValue: String = "18元",
        visualValue: String = "28元",
        visualClipId: Long? = 2L,
        state: FactConflictState = FactConflictState.PENDING,
        verified: Boolean = false
    ) = FactRecord(
        valueText = voiceValue,
        verified = verified,
        conflictState = state,
        conflictVoiceValue = voiceValue,
        conflictVisualValue = visualValue,
        conflictVisualClipId = visualClipId,
        conflictReason = "价格数值不一致：口述 18 元 ≠ 画面 28 元"
    )

    // ------------------------------------------------------------------
    // 价格格式归一化
    // ------------------------------------------------------------------

    @Test
    fun `price normalization accepts common currency formats`() {
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("¥18"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("￥18.00"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("18元"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("18块"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("18 块钱"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("RMB 18"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("18元/杯"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("人均 18 元"))
        assertEquals(listOf(18.5), FactConflictEngine.normalizePriceValues("18.5元"))
        assertEquals(listOf(18.5), FactConflictEngine.normalizePriceValues("18.50 元"))
        assertEquals(listOf(1280.0), FactConflictEngine.normalizePriceValues("￥1,280.00"))
        assertEquals(listOf(1280.0), FactConflictEngine.normalizePriceValues("1,280元"))
        assertEquals(listOf(0.0), FactConflictEngine.normalizePriceValues("免费"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("18"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("人均18"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("18元起"))
        assertEquals(listOf(18.0, 28.0), FactConflictEngine.normalizePriceValues("18-28元"))
        assertEquals(listOf(18.0, 28.0), FactConflictEngine.normalizePriceValues("¥18~28"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("美式18"))
        // 全角数字与中文语境
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("１８元"))
        assertEquals(listOf(18.0), FactConflictEngine.normalizePriceValues("拿铁 18 元"))
        // 没有货币标记也没有数字的价格描述不应硬猜
        assertTrue(FactConflictEngine.normalizePriceValues("价格待定").isEmpty())
    }

    @Test
    fun `price formatting drops trailing zeros`() {
        assertEquals("18", FactConflictEngine.formatPrice(18.0))
        assertEquals("18.5", FactConflictEngine.formatPrice(18.50))
        assertEquals("0", FactConflictEngine.formatPrice(0.0))
        assertEquals("1280", FactConflictEngine.formatPrice(1280.0))
    }

    @Test
    fun `equivalent price formats are treated as consistent`() {
        val voiceFact = voice("18元", FactCategory.PRICE)
        listOf("¥18", "￥18.0", "18块", "RMB 18", "18元/杯", "菜单价 18.00 元", "拿铁 18 元", "18元起").forEach { visualText ->
            val result = compareOne(voiceFact, visual(visualText, FactCategory.PRICE))
            assertEquals("画面「$visualText」应与口述 18 元一致", FactCompareStatus.CONSISTENT, result.status)
            assertTrue(result.reason.isNotBlank())
        }
        // 价格区间包含口述价格、多菜品菜单包含口述价格：一致
        assertEquals(
            FactCompareStatus.CONSISTENT,
            compareOne(voiceFact, visual("¥18-28", FactCategory.PRICE)).status
        )
        assertEquals(
            FactCompareStatus.CONSISTENT,
            compareOne(voiceFact, visual("拿铁 18 元、美式 22 元", FactCategory.PRICE)).status
        )
        // 免费 ≈ 0 元
        assertEquals(
            FactCompareStatus.CONSISTENT,
            compareOne(voice("免费", FactCategory.PRICE), visual("0元", FactCategory.PRICE)).status
        )
        // 18.5 元与 18.50 元一致
        assertEquals(
            FactCompareStatus.CONSISTENT,
            compareOne(voice("18.5元", FactCategory.PRICE), visual("￥18.50", FactCategory.PRICE)).status
        )
    }

    @Test
    fun `contradictory prices are flagged with both originals and source clips`() {
        val result = compareOne(
            voice("18元", FactCategory.PRICE, clipId = 11L),
            visual("28元", FactCategory.PRICE, clipId = 22L)
        )
        assertEquals(FactCompareStatus.CONFLICT, result.status)
        assertEquals("18元", result.voiceValue)
        assertEquals(11L, result.voiceClipId)
        assertEquals("28元", result.visualValue)
        assertEquals(22L, result.visualClipId)
        assertEquals(listOf(22L), result.visualClipIds)
        assertEquals(listOf(0), result.pairedVisualIndexes)
        assertTrue(result.reason.contains("价格数值不一致"))
        assertTrue(result.reason.contains("18"))
        assertTrue(result.reason.contains("28"))

        // 小数差、整十倍差、区间外价格都必须判为冲突（不做子串匹配）
        listOf(
            "18.5元" to "18元",
            "18元" to "180元",
            "25元" to "拿铁 18 元、美式 22 元"
        ).forEach { (voiceText, visualText) ->
            val conflict = compareOne(
                voice(voiceText, FactCategory.PRICE),
                visual(visualText, FactCategory.PRICE)
            )
            assertEquals("口述 $voiceText vs 画面 $visualText 应冲突", FactCompareStatus.CONFLICT, conflict.status)
            assertEquals(visualText, conflict.visualValue)
        }
        // 区间包含口述价格 → 一致
        assertEquals(
            FactCompareStatus.CONSISTENT,
            compareOne(voice("18元", FactCategory.PRICE), visual("¥18-28元/位", FactCategory.PRICE)).status
        )
    }

    @Test
    fun `unparseable price text is marked unsupported instead of conflict`() {
        val result = compareOne(
            voice("价格待定", FactCategory.PRICE),
            visual("28元", FactCategory.PRICE)
        )
        assertEquals(FactCompareStatus.UNSUPPORTED, result.status)
        assertTrue(result.reason.contains("无法自动解析"))
        assertEquals("28元", result.visualValue)
        // 无法解析但原文一致时仍视为一致
        assertEquals(
            FactCompareStatus.CONSISTENT,
            compareOne(voice("时价", FactCategory.PRICE), visual("时价", FactCategory.PRICE)).status
        )
    }

    // ------------------------------------------------------------------
    // 店名 / 地点归一化与差异
    // ------------------------------------------------------------------

    @Test
    fun `name normalization strips prefixes brackets branch suffixes and business types`() {
        assertEquals("老街咖啡馆", FactConflictEngine.normalizeName(" 老街咖啡馆 "))
        assertEquals("星巴克", FactConflictEngine.normalizeName("星巴克（人民路店）"))
        assertEquals("星巴克", FactConflictEngine.normalizeName("星巴克(人民路店)"))
        assertEquals("星巴克", FactConflictEngine.normalizeName("星巴克2号店"))
        assertEquals("老街", FactConflictEngine.nameCore("老街咖啡馆"))
        assertEquals("老街", FactConflictEngine.nameCore("老街咖啡店"))
        assertEquals("老街", FactConflictEngine.nameCore("老街咖啡厅"))
        assertEquals("星巴克", FactConflictEngine.nameCore("星巴克咖啡"))
        assertEquals("人民", FactConflictEngine.nameCore("人民公园东门"))
        assertEquals("中山路", FactConflictEngine.nameCore("中山路步行街"))
        assertEquals("中山路", FactConflictEngine.nameCore("中山路128号"))
        assertEquals("星巴克", FactConflictEngine.nameCore("位于星巴克"))
        assertEquals("星巴克", FactConflictEngine.nameCore("店名是星巴克咖啡"))
    }

    @Test
    fun `shop and place variants are treated as consistent`() {
        val consistentPairs = listOf(
            "老街咖啡馆" to "老街咖啡",
            "老街咖啡" to "老街咖啡馆",
            "老街咖啡馆" to "老街咖啡店",
            "星巴克" to "星巴克咖啡（人民路店）",
            "星巴克咖啡" to "星巴克",
            "位于星巴克" to "星巴克",
            "人民公园" to "人民公园东门",
            "中山路" to "中山路步行街",
            "中山路128号" to "中山路",
            "万达广场" to "万达",
            "老街咖啡二店" to "老街咖啡",
            "星巴克" to "星巴克咖啡餐厅",
            "咖啡馆" to "老街咖啡馆"
        )
        consistentPairs.forEach { (voiceText, visualText) ->
            val place = compareOne(voice(voiceText, FactCategory.PLACE), visual(visualText, FactCategory.PLACE))
            assertEquals("口述「$voiceText」与画面「$visualText」应一致", FactCompareStatus.CONSISTENT, place.status)
        }
    }

    @Test
    fun `different shop or place names are flagged as conflicts`() {
        val cases = listOf(
            Triple("星巴克", "瑞幸咖啡", "店名/地点名称不一致"),
            Triple("老街咖啡馆", "老街茶馆", "经营类型不一致"),
            Triple("人民公园", "人民广场", "经营类型不一致"),
            Triple("中山路", "人民路", "店名/地点名称不一致"),
            Triple("朝阳区", "星巴克", "店名/地点名称不一致")
        )
        cases.forEach { (voiceText, visualText, expectedReason) ->
            val result = compareOne(
                voice(voiceText, FactCategory.PLACE, clipId = 3L),
                visual(visualText, FactCategory.PLACE, clipId = 4L)
            )
            assertEquals("口述「$voiceText」与画面「$visualText」应冲突", FactCompareStatus.CONFLICT, result.status)
            assertTrue(result.reason, result.reason.contains(expectedReason))
            assertTrue(result.reason.contains(voiceText))
            assertTrue(result.reason.contains(visualText))
            assertEquals(visualText, result.visualValue)
            assertEquals(4L, result.visualClipId)
        }
    }

    // ------------------------------------------------------------------
    // 无冲突 / 无画面依据
    // ------------------------------------------------------------------

    @Test
    fun `no visual facts honestly reports no visual basis`() {
        val voices = listOf(
            voice("18元", FactCategory.PRICE),
            voice("老街咖啡馆", FactCategory.PLACE),
            voice("奶泡细腻", FactCategory.OTHER)
        )
        val results = FactConflictEngine.compareAll(voices, emptyList())
        assertEquals(3, results.size)
        results.forEach { result ->
            assertEquals(FactCompareStatus.NO_VISUAL_BASIS, result.status)
            assertEquals("", result.visualValue)
            assertTrue(result.pairedVisualIndexes.isEmpty())
        }
        assertTrue(results[0].reason.contains("无画面核对依据"))
    }

    @Test
    fun `visual facts of another category or non ocr source do not count as basis`() {
        // 口述价格 vs 画面地点：不同类别，不算有核对依据，更不判冲突
        val crossCategory = compareOne(
            voice("18元", FactCategory.PRICE),
            visual("老街咖啡馆", FactCategory.PLACE)
        )
        assertEquals(FactCompareStatus.NO_VISUAL_BASIS, crossCategory.status)

        // sourceType 不是 VISUAL_OCR 的事实不参与画面比对
        val nonOcr = FactInput(
            category = FactCategory.PRICE,
            value = "28元",
            sourceType = FactSourceTypes.VOICE,
            sourceClipId = 2L
        )
        val ignored = compareOne(voice("18元", FactCategory.PRICE), nonOcr)
        assertEquals(FactCompareStatus.NO_VISUAL_BASIS, ignored.status)
    }

    @Test
    fun `matching facts produce no conflict and fold matched visual evidence`() {
        val voiceFacts = listOf(
            voice("18元", FactCategory.PRICE, clipId = 1L, label = "口述提及价格"),
            voice("老街咖啡馆", FactCategory.PLACE, clipId = 1L, label = "口述提及地点/店名")
        )
        val visualFacts = listOf(
            visual("￥18", FactCategory.PRICE, clipId = 3L, label = "菜单价格"),
            visual("老街咖啡（总店）", FactCategory.PLACE, clipId = 4L, label = "门店招牌"),
            visual("28元", FactCategory.PRICE, clipId = 5L, label = "另一道菜") // 口述未提及 → 单独成行
        )
        val rows = FactConflictEngine.buildRows(voiceFacts, visualFacts)
        assertEquals(3, rows.size)

        val priceRow = rows[0]
        assertEquals("18元", priceRow.valueText)
        assertEquals(FactConflictState.CONSISTENT, priceRow.conflictState)
        assertEquals("18元", priceRow.conflictVoiceValue)
        assertEquals("￥18", priceRow.conflictVisualValue)
        assertEquals(3L, priceRow.conflictVisualClipId)
        assertFalse(priceRow.conflictState.isConflict)

        val placeRow = rows[1]
        assertEquals(FactConflictState.CONSISTENT, placeRow.conflictState)
        assertEquals("老街咖啡（总店）", placeRow.conflictVisualValue)
        assertEquals(4L, placeRow.conflictVisualClipId)

        val visualOnly = rows[2]
        assertEquals(FactSourceTypes.VISUAL_OCR, visualOnly.sourceType)
        assertEquals("28元", visualOnly.valueText)
        assertEquals(FactConflictState.NONE, visualOnly.conflictState)
        assertEquals(5L, visualOnly.sourceClipId)
    }

    @Test
    fun `agreeing visual fact wins over another conflicting visual fact`() {
        // 同一口述价格在画面中有 18 元（一致）与 28 元（另一菜品）：不判冲突，28 元单独成行
        val rows = FactConflictEngine.buildRows(
            voiceFacts = listOf(voice("18元", FactCategory.PRICE)),
            visualFacts = listOf(
                visual("18元", FactCategory.PRICE, clipId = 3L),
                visual("28元", FactCategory.PRICE, clipId = 4L)
            )
        )
        assertEquals(2, rows.size)
        assertEquals(FactConflictState.CONSISTENT, rows[0].conflictState)
        assertEquals("18元", rows[0].conflictVisualValue)
        assertEquals(3L, rows[0].conflictVisualClipId)
        assertEquals(FactSourceTypes.VISUAL_OCR, rows[1].sourceType)
        assertEquals("28元", rows[1].valueText)
        assertEquals(4L, rows[1].sourceClipId)
    }

    @Test
    fun `conflict rows are built pending with both sides and conflicting visuals folded`() {
        val rows = FactConflictEngine.buildRows(
            voiceFacts = listOf(
                voice("18元", FactCategory.PRICE, clipId = 1L, label = "口述提及价格"),
                voice("老街咖啡馆", FactCategory.PLACE, clipId = 1L, label = "口述提及地点/店名")
            ),
            visualFacts = listOf(
                visual("28元", FactCategory.PRICE, clipId = 2L, label = "菜单"),
                visual("30元", FactCategory.PRICE, clipId = 6L, label = "菜单"),
                visual("星巴克", FactCategory.PLACE, clipId = 2L, label = "招牌"),
                visual("营业时间 9:00-22:00", FactCategory.TIME, clipId = 2L, label = "门口告示")
            )
        )
        // 2 条口述冲突行 + 1 条口述未提及的时间画面行
        assertEquals(3, rows.size)
        val price = rows[0]
        assertEquals(FactConflictState.PENDING, price.conflictState)
        assertEquals("18元", price.valueText)
        assertEquals("18元", price.conflictVoiceValue)
        assertEquals("28元 ／ 30元", price.conflictVisualValue)
        assertEquals(2L, price.conflictVisualClipId)
        assertEquals("28元", FactConflictEngine.primaryVisualValue(price.conflictVisualValue))
        assertTrue(price.conflictReason.contains("价格数值不一致"))
        assertTrue(price.conflictReason.contains("另有 1 条不一致画面信息"))

        val place = rows[1]
        assertEquals(FactConflictState.PENDING, place.conflictState)
        assertEquals("老街咖啡馆", place.conflictVoiceValue)
        assertEquals("星巴克", place.conflictVisualValue)
        assertEquals(2L, place.conflictVisualClipId)
        assertTrue(place.conflictReason.contains("店名/地点名称不一致"))

        val timeVisual = rows[2]
        assertEquals(FactSourceTypes.VISUAL_OCR, timeVisual.sourceType)
        assertEquals(FactCategory.TIME, timeVisual.category)
        assertEquals("营业时间 9:00-22:00", timeVisual.valueText)
        assertEquals(2L, timeVisual.sourceClipId)
    }

    @Test
    fun `primary visual value picks the first segment when adopting visual`() {
        assertEquals("28元", FactConflictEngine.primaryVisualValue("28元 ／ 30元"))
        assertEquals("星巴克", FactConflictEngine.primaryVisualValue("星巴克"))
        assertEquals("", FactConflictEngine.primaryVisualValue(""))
    }

    @Test
    fun `unsupported category is marked for manual comparison without auto conflict`() {
        // 描述性事实：文本一致 → CONSISTENT；文本不同 → UNSUPPORTED（不自动判冲突）
        val same = compareOne(voice("奶泡细腻", FactCategory.OTHER), visual("奶泡细腻", FactCategory.OTHER))
        assertEquals(FactCompareStatus.CONSISTENT, same.status)

        val rows = FactConflictEngine.buildRows(
            voiceFacts = listOf(voice("奶泡细腻", FactCategory.OTHER)),
            visualFacts = listOf(visual("招牌拿铁 28 元", FactCategory.OTHER))
        )
        assertEquals(1, rows.size)
        assertEquals(FactConflictState.UNSUPPORTED, rows[0].conflictState)
        assertEquals("奶泡细腻", rows[0].conflictVoiceValue)
        assertEquals("招牌拿铁 28 元", rows[0].conflictVisualValue)
        assertFalse(rows[0].conflictState.isConflict)
        assertTrue(rows[0].conflictState.hasVisualBasis)
    }

    @Test
    fun `time ranges are compared before clock intersections`() {
        val conflict = compareOne(
            voice("营业时间 9:00-22:00", FactCategory.TIME),
            visual("10:00-22:00", FactCategory.TIME)
        )
        assertEquals(FactCompareStatus.CONFLICT, conflict.status)
        assertTrue(conflict.reason.contains("时间范围不一致"))

        val consistent = compareOne(
            voice("9:00-22:00", FactCategory.TIME),
            visual("营业时间 09:00-22:00", FactCategory.TIME)
        )
        assertEquals(FactCompareStatus.CONSISTENT, consistent.status)
    }

    // ------------------------------------------------------------------
    // 用户裁决状态
    // ------------------------------------------------------------------

    @Test
    fun `pending conflict is never counted as verified before adjudication`() {
        val pending = conflictRecord()
        assertFalse(FactConflictState.PENDING.isAdjudicated)
        assertTrue(FactConflictState.PENDING.isConflict)
        assertTrue(FactConflictEngine.needsReview(verified = false, state = FactConflictState.PENDING))
        // 即使调用方误传 verified=true，待裁决项仍视为待核对
        assertTrue(FactConflictEngine.needsReview(verified = true, state = FactConflictState.PENDING))
        assertFalse(FactConflictEngine.isEffectivelyVerified(verified = true, state = FactConflictState.PENDING))

        // 直接勾选 / 改回 NONE 再勾选，均被写回兜底拒绝
        val directCheck = FactConflictEngine.guardUpdate(pending, pending.copy(verified = true))
        assertEquals(FactConflictState.PENDING, directCheck.conflictState)
        assertFalse(directCheck.verified)
        assertEquals("18元", directCheck.valueText)

        val bypass = FactConflictEngine.guardUpdate(
            pending,
            pending.copy(conflictState = FactConflictState.NONE, verified = true, valueText = "乱填的值")
        )
        assertEquals(FactConflictState.PENDING, bypass.conflictState)
        assertFalse(bypass.verified)
        assertEquals("18元", bypass.valueText)
    }

    @Test
    fun `adopting voice restores spoken value and marks verified`() {
        val pending = conflictRecord()
        val adopted = FactConflictEngine.adjudicate(pending, FactVerdict.ADOPT_VOICE)
        assertEquals(FactConflictState.ADOPTED_VOICE, adopted.conflictState)
        assertEquals("18元", adopted.valueText)
        assertTrue(adopted.verified)
        assertEquals("18元", adopted.conflictVoiceValue)
        assertEquals("28元", adopted.conflictVisualValue)
        assertFalse(FactConflictEngine.needsReview(adopted.verified, adopted.conflictState))
        assertTrue(FactConflictEngine.isEffectivelyVerified(adopted.verified, adopted.conflictState))

        // 经过仓库写回兜底后仍保持已采用口述
        val saved = FactConflictEngine.guardUpdate(pending, adopted)
        assertEquals(FactConflictState.ADOPTED_VOICE, saved.conflictState)
        assertEquals("18元", saved.valueText)
        assertTrue(saved.verified)
    }

    @Test
    fun `adopting visual writes visual original as verified fact and can switch back`() {
        val pending = conflictRecord(visualValue = "28元 ／ 30元")
        val adoptedVisual = FactConflictEngine.adjudicate(pending, FactVerdict.ADOPT_VISUAL)
        assertEquals(FactConflictState.ADOPTED_VISUAL, adoptedVisual.conflictState)
        assertEquals("28元", adoptedVisual.valueText)
        assertTrue(adoptedVisual.verified)
        assertEquals("18元", adoptedVisual.conflictVoiceValue)
        assertFalse(FactConflictEngine.needsReview(adoptedVisual.verified, adoptedVisual.conflictState))

        val savedVisual = FactConflictEngine.guardUpdate(pending, adoptedVisual)
        assertEquals(FactConflictState.ADOPTED_VISUAL, savedVisual.conflictState)
        assertEquals("28元", savedVisual.valueText)
        assertTrue(savedVisual.verified)

        // 已裁决后再次切换裁决：采用口述 → 恢复口述原文；标为无法判断 → 取消已核对
        val switchedBack = FactConflictEngine.guardUpdate(
            savedVisual,
            FactConflictEngine.adjudicate(savedVisual, FactVerdict.ADOPT_VOICE)
        )
        assertEquals(FactConflictState.ADOPTED_VOICE, switchedBack.conflictState)
        assertEquals("18元", switchedBack.valueText)
        assertTrue(switchedBack.verified)

        val undetermined = FactConflictEngine.guardUpdate(
            switchedBack,
            FactConflictEngine.adjudicate(switchedBack, FactVerdict.UNDETERMINED)
        )
        assertEquals(FactConflictState.UNDETERMINED, undetermined.conflictState)
        assertEquals("18元", undetermined.valueText)
        assertFalse(undetermined.verified)
    }

    @Test
    fun `undetermined is adjudicated but never verified and does not block export gate`() {
        val pending = conflictRecord()
        val undetermined = FactConflictEngine.adjudicate(pending, FactVerdict.UNDETERMINED)
        assertEquals(FactConflictState.UNDETERMINED, undetermined.conflictState)
        assertFalse(undetermined.verified)
        assertEquals("18元", undetermined.valueText)
        assertTrue(FactConflictState.UNDETERMINED.isAdjudicated)
        assertTrue(FactConflictState.UNDETERMINED.isConflict)
        // 已裁决为无法判断：不再阻塞导出，但绝不计为已核对
        assertFalse(FactConflictEngine.needsReview(undetermined.verified, undetermined.conflictState))
        assertFalse(FactConflictEngine.isEffectivelyVerified(verified = true, state = FactConflictState.UNDETERMINED))

        val saved = FactConflictEngine.guardUpdate(pending, undetermined)
        assertEquals(FactConflictState.UNDETERMINED, saved.conflictState)
        assertFalse(saved.verified)

        // 尝试绕过裁决直接勾选 / 清空冲突态：保持无法判断且未核对
        val bypass = FactConflictEngine.guardUpdate(
            saved,
            saved.copy(conflictState = FactConflictState.NONE, verified = true)
        )
        assertEquals(FactConflictState.UNDETERMINED, bypass.conflictState)
        assertFalse(bypass.verified)

        // 仍可重新裁决为采用画面
        val reAdopted = FactConflictEngine.guardUpdate(
            saved,
            FactConflictEngine.adjudicate(saved, FactVerdict.ADOPT_VISUAL)
        )
        assertEquals(FactConflictState.ADOPTED_VISUAL, reAdopted.conflictState)
        assertEquals("28元", reAdopted.valueText)
        assertTrue(reAdopted.verified)
    }

    @Test
    fun `adjudicated conflict row ignores unrelated edits`() {
        val adopted = FactConflictEngine.adjudicate(conflictRecord(), FactVerdict.ADOPT_VOICE)
        val stray = FactConflictEngine.guardUpdate(
            adopted,
            adopted.copy(conflictState = FactConflictState.NONE, verified = false, valueText = "被改写")
        )
        assertEquals(adopted, stray)
        assertTrue(stray.verified)
        assertEquals("18元", stray.valueText)
    }

    @Test
    fun `ordinary facts keep existing verification toggle behavior`() {
        val plain = FactRecord(valueText = "18元", verified = false, conflictState = FactConflictState.NONE)
        assertTrue(FactConflictEngine.needsReview(false, FactConflictState.NONE))
        val checked = FactConflictEngine.guardUpdate(plain, plain.copy(verified = true))
        assertTrue(checked.verified)
        assertEquals(FactConflictState.NONE, checked.conflictState)
        assertFalse(FactConflictEngine.needsReview(checked.verified, checked.conflictState))
        assertTrue(FactConflictEngine.isEffectivelyVerified(checked.verified, checked.conflictState))

        val unchecked = FactConflictEngine.guardUpdate(checked, checked.copy(verified = false))
        assertFalse(unchecked.verified)

        // 有画面依据但未勾选、需人工比对的项仍计入待核对
        assertTrue(FactConflictEngine.needsReview(false, FactConflictState.CONSISTENT))
        assertTrue(FactConflictEngine.needsReview(false, FactConflictState.UNSUPPORTED))
        assertFalse(FactConflictEngine.needsReview(true, FactConflictState.CONSISTENT))
        // 构建产物默认不可视为已核对，且待裁决行 verified 恒为 false
        val pendingRow: AnnotatedFact = FactConflictEngine.buildRows(
            voiceFacts = listOf(voice("18元", FactCategory.PRICE)),
            visualFacts = listOf(visual("28元", FactCategory.PRICE))
        ).single()
        assertEquals(FactConflictState.PENDING, pendingRow.conflictState)
        assertNotNull(pendingRow.conflictVisualClipId)
        assertFalse(FactConflictEngine.isEffectivelyVerified(true, pendingRow.conflictState))
    }

    // ------------------------------------------------------------------
    // 口述场记 / 字幕事实抽取（复用现有抽取逻辑）
    // ------------------------------------------------------------------

    private fun clip(id: Long, voiceNote: String = "", locationHint: String = "") = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/fact_clip_$id.mp4",
        durationMs = 5_000L,
        shotType = "TALKING",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        voiceNote = voiceNote,
        locationHint = locationHint
    )

    @Test
    fun `facts are extracted from subtitle cues when voice note is empty`() {
        val clip = clip(7L)
        val cues = listOf(
            SubtitleCueEntity(projectId = 1L, clipId = 7L, startMs = 0L, endMs = 1_500L, textZh = "这杯拿铁18元"),
            SubtitleCueEntity(projectId = 1L, clipId = 7L, startMs = 1_600L, endMs = 3_000L, textZh = "就在老街咖啡馆")
        )
        val facts = NarrativePlannerClient.extractFactsFromNotes(listOf(clip), cues)
        assertTrue(facts.any { it.category == FactCategory.PRICE && it.extractedValue == "18元" && it.sourceClipId == 7L })
        assertTrue(facts.any { it.category == FactCategory.PLACE && it.extractedValue == "老街咖啡馆" && it.sourceClipId == 7L })

        // 不传字幕时保持原行为：voiceNote 为空不抽取
        assertTrue(NarrativePlannerClient.extractFactsFromNotes(listOf(clip)).isEmpty())
    }

    @Test
    fun `voice note and subtitle cues are merged without duplicate facts`() {
        val clip = clip(8L, voiceNote = "拿铁18元，奶泡很细")
        val cues = listOf(
            SubtitleCueEntity(projectId = 1L, clipId = 8L, startMs = 0L, endMs = 1_500L, textZh = "拿铁18元"),
            SubtitleCueEntity(projectId = 1L, clipId = 8L, startMs = 1_600L, endMs = 3_000L, textZh = "店名是星巴克咖啡")
        )
        val facts = NarrativePlannerClient.extractFactsFromNotes(listOf(clip), cues)
        assertEquals(1, facts.count { it.category == FactCategory.PRICE && it.extractedValue == "18元" })
        assertTrue(facts.any { it.category == FactCategory.PLACE && it.extractedValue == "星巴克咖啡" })
    }
}
