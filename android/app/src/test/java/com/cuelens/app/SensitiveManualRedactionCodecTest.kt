package com.cuelens.app

import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SensitiveCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 既有手动脱敏编解码新增「来源 / 敏感类别 / 置信度 / 依据」字段后的兼容性测试：
 * 旧 JSON（只有 id/l/t/r/b/e/s/en）必须原样解码为手动框，新字段往返不丢，合并规则保持来源语义。
 */
class SensitiveManualRedactionCodecTest {

    @Test
    fun encodeDecodeRoundTripPreservesSensitiveMetadata() {
        val autoPlate = ManualRedactionRegion(
            id = "a1", leftNorm = 0.1f, topNorm = 0.2f, rightNorm = 0.4f, bottomNorm = 0.3f,
            effect = RedactionEffect.MOSAIC, startMs = 1000L, endMs = 2200L,
            source = RedactionSource.SENSITIVE_AUTO, category = SensitiveCategory.LICENSE_PLATE,
            confidence = 0.73f, note = "蓝色车牌色块 · 宽高比 3.1 · 字符列 6"
        )
        val template = ManualRedactionRegion(
            id = "t1", leftNorm = 0.2f, topNorm = 0.2f, rightNorm = 0.6f, bottomNorm = 0.45f,
            effect = RedactionEffect.BLUR, startMs = 0L, endMs = 0L,
            source = RedactionSource.TEMPLATE, category = SensitiveCategory.ID_DOCUMENT,
            confidence = 1f, note = "模板补框：证件"
        )
        val manual = ManualRedactionRegion("m1", 0.5f, 0.5f, 0.7f, 0.6f, RedactionEffect.MOSAIC, 0L, 0L)
        val json = ManualRedactionCodec.encode(listOf(autoPlate, template, manual))
        val decoded = ManualRedactionCodec.decode(json)
        assertEquals(3, decoded.size)
        assertEquals(autoPlate, decoded[0])
        assertEquals(template, decoded[1])
        assertEquals(manual, decoded[2])
        assertEquals(RedactionSource.SENSITIVE_AUTO, decoded[0].source)
        assertEquals(SensitiveCategory.LICENSE_PLATE, decoded[0].category)
        assertEquals(0.73f, decoded[0].confidence, 1e-6f)
        assertEquals("蓝色车牌色块 · 宽高比 3.1 · 字符列 6", decoded[0].note)
        assertTrue(decoded[0].isAutoSensitive)
        assertFalse(decoded[1].isAutoSensitive)
        assertFalse(decoded[2].isAutoSensitive)
        assertNull(decoded[2].category)
    }

    @Test
    fun legacyJsonWithoutSensitiveFieldsDecodesAsManualDefaults() {
        val legacy = """[{"id":"old1","l":0.1,"t":0.2,"r":0.5,"b":0.6,"e":"BLUR","s":0,"en":0}]"""
        val decoded = ManualRedactionCodec.decode(legacy).single()
        assertEquals("old1", decoded.id)
        assertEquals(RedactionSource.MANUAL, decoded.source)
        assertNull(decoded.category)
        assertEquals(1f, decoded.confidence, 1e-6f)
        assertEquals("", decoded.note)
        assertFalse(decoded.isAutoSensitive)
        assertEquals(RedactionEffect.BLUR, decoded.effect)
    }

    @Test
    fun decodeToleratesUnknownSourceCategoryAndClampsConfidence() {
        val json = """
            [
              {"id":"x","l":0.1,"t":0.1,"r":0.4,"b":0.4,"src":"ALIEN","cat":"FACE","conf":9.5,"note":"${"n".repeat(300)}"},
              {"id":"y","l":0.1,"t":0.1,"r":0.4,"b":0.4,"src":"SENSITIVE_AUTO","cat":"LICENSE_PLATE","conf":-3}
            ]
        """.trimIndent()
        val decoded = ManualRedactionCodec.decode(json)
        assertEquals(2, decoded.size)
        val x = decoded[0]
        assertEquals(RedactionSource.MANUAL, x.source)
        assertNull(x.category)
        assertEquals(1f, x.confidence, 1e-6f)
        assertTrue("note 应被截断到 120 字以内，实际 ${x.note.length}", x.note.length <= 120)
        val y = decoded[1]
        assertEquals(RedactionSource.SENSITIVE_AUTO, y.source)
        assertEquals(SensitiveCategory.LICENSE_PLATE, y.category)
        assertEquals(0f, y.confidence, 1e-6f)
        assertTrue(y.isAutoSensitive)
    }

    @Test
    fun encodeKeepsManualJsonCompactAndWritesSensitiveFieldsWhenNeeded() {
        val manualJson = ManualRedactionCodec.encode(
            listOf(ManualRedactionRegion("m", 0.1f, 0.1f, 0.3f, 0.3f))
        )
        assertFalse(manualJson.contains("\"src\""))
        assertFalse(manualJson.contains("\"cat\""))
        assertFalse(manualJson.contains("\"conf\""))
        assertFalse(manualJson.contains("\"note\""))

        val autoJson = ManualRedactionCodec.encode(
            listOf(
                ManualRedactionRegion(
                    "a", 0.1f, 0.1f, 0.3f, 0.3f,
                    source = RedactionSource.SENSITIVE_AUTO, category = SensitiveCategory.ADDRESS_TEXT,
                    confidence = 0.6f, note = "文本带"
                )
            )
        )
        assertTrue(autoJson.contains("\"src\":\"SENSITIVE_AUTO\""))
        assertTrue(autoJson.contains("\"cat\":\"ADDRESS_TEXT\""))
        assertTrue(autoJson.contains("\"conf\":0.6"))
        assertTrue(autoJson.contains("\"note\":\"文本带\""))
    }

    @Test
    fun mergeOverlappingKeepsAutoOnlyWhenBothAutoAndPreservesCategory() {
        val autoA = ManualRedactionRegion(
            "a", 0.1f, 0.1f, 0.5f, 0.5f,
            source = RedactionSource.SENSITIVE_AUTO, category = SensitiveCategory.LICENSE_PLATE,
            confidence = 0.70f, note = "依据A"
        )
        val autoB = ManualRedactionRegion(
            "b", 0.4f, 0.4f, 0.8f, 0.7f,
            source = RedactionSource.SENSITIVE_AUTO, category = SensitiveCategory.ADDRESS_TEXT,
            confidence = 0.82f, note = "依据B"
        )
        val mergedAuto = ManualRedactionCodec.mergeOverlapping(listOf(autoA, autoB)).single()
        assertEquals(RedactionSource.SENSITIVE_AUTO, mergedAuto.source)
        assertEquals(SensitiveCategory.LICENSE_PLATE, mergedAuto.category)
        assertEquals(0.82f, mergedAuto.confidence, 1e-6f)
        assertTrue(mergedAuto.note.contains("依据A") && mergedAuto.note.contains("依据B"))
        assertTrue(mergedAuto.isAutoSensitive)

        // 手动框（在前）+ 自动框合并 → 结果保留为手动框，关闭敏感信息开关后仍生效
        val manual = ManualRedactionRegion("m", 0.05f, 0.05f, 0.45f, 0.45f)
        val mergedManualFirst = ManualRedactionCodec.mergeOverlapping(listOf(manual, autoA)).single()
        assertEquals(RedactionSource.MANUAL, mergedManualFirst.source)
        assertFalse(mergedManualFirst.isAutoSensitive)
        assertEquals(1f, mergedManualFirst.confidence, 1e-6f)
        assertEquals(SensitiveCategory.LICENSE_PLATE, mergedManualFirst.category)

        // 自动框（在前）+ 手动框合并 → 同样保留为手动框
        val mergedAutoFirst = ManualRedactionCodec.mergeOverlapping(listOf(autoA, manual)).single()
        assertEquals(RedactionSource.MANUAL, mergedAutoFirst.source)
        assertFalse(mergedAutoFirst.isAutoSensitive)

        // 模板框 + 自动框 → 模板框（不受总开关影响）
        val template = ManualRedactionRegion(
            "t", 0.05f, 0.05f, 0.45f, 0.45f,
            source = RedactionSource.TEMPLATE, category = SensitiveCategory.SCREEN_NOTIFICATION
        )
        val mergedTemplate = ManualRedactionCodec.mergeOverlapping(listOf(template, autoA)).single()
        assertEquals(RedactionSource.TEMPLATE, mergedTemplate.source)
        assertFalse(mergedTemplate.isAutoSensitive)
    }

    @Test
    fun normalizePreservesSourceCategoryAndClampsConfidence() {
        val raw = ManualRedactionRegion(
            "n", 0.9f, 0.9f, 0.2f, 0.1f,
            source = RedactionSource.SENSITIVE_AUTO, category = SensitiveCategory.ID_DOCUMENT,
            confidence = 2.5f, note = "x".repeat(200), startMs = -10L, endMs = -5L
        )
        val n = ManualRedactionCodec.normalize(raw)
        assertEquals(RedactionSource.SENSITIVE_AUTO, n.source)
        assertEquals(SensitiveCategory.ID_DOCUMENT, n.category)
        assertEquals(1f, n.confidence, 1e-6f)
        assertEquals(120, n.note.length)
        assertTrue(n.isWholeClip)
        assertEquals(0.2f, n.leftNorm, 1e-6f)
        assertEquals(0.9f, n.rightNorm, 1e-6f)
        // 原有字段语义保持不变
        assertEquals(RedactionEffect.MOSAIC, n.effect)
    }
}
