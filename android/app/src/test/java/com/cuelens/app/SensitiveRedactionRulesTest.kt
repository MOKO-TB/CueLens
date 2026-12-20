package com.cuelens.app

import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SensitiveCategory
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.privacy.SensitiveScanInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SensitiveRedactionRulesTest {

    private fun region(
        id: String,
        l: Float, t: Float, r: Float, b: Float,
        source: RedactionSource = RedactionSource.MANUAL,
        category: SensitiveCategory? = null,
        confidence: Float = 1f,
        note: String = "",
        effect: RedactionEffect = RedactionEffect.MOSAIC,
        startMs: Long = 0L,
        endMs: Long = 0L
    ) = ManualRedactionRegion(id, l, t, r, b, effect, startMs, endMs, source, category, confidence, note)

    private fun auto(
        id: String, cat: SensitiveCategory, l: Float, t: Float, r: Float, b: Float, conf: Float = 0.75f
    ) = region(id, l, t, r, b, RedactionSource.SENSITIVE_AUTO, cat, conf, "自动依据", RedactionEffect.MOSAIC)

    // -----------------------------------------------------------------
    // 模板框几何
    // -----------------------------------------------------------------

    @Test
    fun templateRegionPreservesPhysicalAspectAcrossOrientations() {
        val aspects = listOf(16f / 9f, 9f / 16f, 1f, 4f / 3f, 3f / 4f)
        for (frameAspect in aspects) {
            for (cat in SensitiveCategory.entries) {
                val r = SensitiveRedactionRules.templateRegion(cat, frameAspect)
                assertEquals(RedactionSource.TEMPLATE, r.source)
                assertEquals(cat, r.category)
                assertEquals(1f, r.confidence, 1e-6f)
                assertEquals(RedactionEffect.MOSAIC, r.effect)
                assertTrue(r.id.isNotBlank())
                assertTrue("模板应带类别引导说明", r.note.contains(cat.shortLabel))
                assertTrue("应完全落在画面内：$r", r.leftNorm >= 0f && r.topNorm >= 0f && r.rightNorm <= 1f && r.bottomNorm <= 1f)
                assertTrue(r.widthNorm >= ManualRedactionCodec.MIN_REGION_NORM - 1e-6f)
                assertTrue(r.heightNorm >= ManualRedactionCodec.MIN_REGION_NORM - 1e-6f)
                // 物理像素宽高比 = (widthNorm × 画面宽/高) / heightNorm 应等于模板宽高比
                val physicalAspect = r.widthNorm * frameAspect / r.heightNorm
                assertTrue(
                    "类别 $cat 画幅 $frameAspect 物理宽高比 $physicalAspect 应≈${cat.templateAspect}",
                    abs(physicalAspect - cat.templateAspect) < 0.08f
                )
                // 默认居中
                assertEquals(0.5f, (r.leftNorm + r.rightNorm) / 2f, 0.02f)
                assertEquals(0.5f, (r.topNorm + r.bottomNorm) / 2f, 0.02f)
                assertFalse(r.isAutoSensitive)
            }
        }
    }

    @Test
    fun templateRegionPlacesAtTapCenterAndClampsToFrame() {
        val cat = SensitiveCategory.LICENSE_PLATE
        val aspect = 16f / 9f
        val atPoint = SensitiveRedactionRules.templateRegion(cat, aspect, centerXNorm = 0.3f, centerYNorm = 0.7f, id = "t1")
        assertEquals("t1", atPoint.id)
        assertEquals(0.3f, (atPoint.leftNorm + atPoint.rightNorm) / 2f, 1e-4f)
        assertEquals(0.7f, (atPoint.topNorm + atPoint.bottomNorm) / 2f, 1e-4f)
        val corner = SensitiveRedactionRules.templateRegion(cat, aspect, centerXNorm = 0.999f, centerYNorm = 0.001f)
        assertTrue(corner.leftNorm >= SensitiveRedactionRules.TEMPLATE_EDGE_MARGIN - 1e-6f)
        assertTrue(corner.topNorm >= SensitiveRedactionRules.TEMPLATE_EDGE_MARGIN - 1e-6f)
        assertTrue(corner.rightNorm <= 1f - SensitiveRedactionRules.TEMPLATE_EDGE_MARGIN + 1e-6f)
        // 非法画幅 / 中心值回退默认值而不是抛异常
        val fallback = SensitiveRedactionRules.templateRegion(cat, frameAspect = 0f, centerXNorm = Float.NaN, centerYNorm = Float.POSITIVE_INFINITY)
        assertTrue(fallback.leftNorm >= 0f && fallback.rightNorm <= 1f && fallback.topNorm >= 0f && fallback.bottomNorm <= 1f)
        val physicalAspect = fallback.widthNorm * (16f / 9f) / fallback.heightNorm
        assertEquals(cat.templateAspect, physicalAspect, 0.1f)
    }

    @Test
    fun templateRegionHonoursEffectAndTimeRange() {
        val r = SensitiveRedactionRules.templateRegion(
            category = SensitiveCategory.SCREEN_NOTIFICATION,
            frameAspect = 16f / 9f,
            effect = RedactionEffect.BLUR,
            startMs = 1200L,
            endMs = 3400L
        )
        assertEquals(RedactionEffect.BLUR, r.effect)
        assertEquals(1200L, r.startMs)
        assertEquals(3400L, r.endMs)
        assertEquals("1.2s~3.4s", r.timeLabel())
        // 横屏画面里竖向屏幕模板应落在画面中部且不超高
        assertTrue(r.heightNorm <= SensitiveRedactionRules.TEMPLATE_MAX_HEIGHT_NORM + 1e-4f)
    }

    // -----------------------------------------------------------------
    // 总开关过滤
    // -----------------------------------------------------------------

    @Test
    fun regionsForRenderFiltersOnlyAutoSensitiveWhenDisabled() {
        val manual = region("m", 0.1f, 0.1f, 0.2f, 0.2f)
        val template = region("t", 0.3f, 0.1f, 0.5f, 0.2f, source = RedactionSource.TEMPLATE, category = SensitiveCategory.ID_DOCUMENT)
        val autoPlate = auto("a1", SensitiveCategory.LICENSE_PLATE, 0.6f, 0.6f, 0.8f, 0.7f)
        val autoScreen = auto("a2", SensitiveCategory.SCREEN_NOTIFICATION, 0.7f, 0.1f, 0.85f, 0.5f)
        val all = listOf(manual, template, autoPlate, autoScreen)

        val enabled = SensitiveRedactionRules.regionsForRender(all, autoSensitiveEnabled = true)
        assertEquals(all, enabled)
        val disabled = SensitiveRedactionRules.regionsForRender(all, autoSensitiveEnabled = false)
        assertEquals(listOf("m", "t"), disabled.map { it.id })
        // 纯函数：不修改入参
        assertEquals(4, all.size)
        assertEquals(2, SensitiveRedactionRules.autoSensitiveRegions(all).size)
        assertEquals(listOf("m", "t"), SensitiveRedactionRules.manualRegions(all).map { it.id })
    }

    // -----------------------------------------------------------------
    // 重扫合并 / 去重
    // -----------------------------------------------------------------

    @Test
    fun mergeAutoScanReplacesOldAutoKeepsManualAndSkipsManualDuplicates() {
        val manual = region("m1", 0.10f, 0.10f, 0.30f, 0.30f)
        val template = region("t1", 0.60f, 0.60f, 0.75f, 0.75f, source = RedactionSource.TEMPLATE, category = SensitiveCategory.LICENSE_PLATE)
        val oldAuto = auto("old", SensitiveCategory.SCREEN_NOTIFICATION, 0.70f, 0.05f, 0.85f, 0.50f)
        val existing = listOf(manual, oldAuto, template)
        val detected = listOf(
            // 与手动框几乎完全重叠 → 视为已被人工覆盖，跳过
            auto("dupManual", SensitiveCategory.LICENSE_PLATE, 0.11f, 0.11f, 0.29f, 0.29f, 0.90f),
            // 旧自动框位置的新检测（即使 raw 来源写成 MANUAL 也应规范为 SENSITIVE_AUTO）
            region("newScreen", 0.69f, 0.06f, 0.86f, 0.49f, RedactionSource.MANUAL, SensitiveCategory.SCREEN_NOTIFICATION, 0.72f, "新依据", RedactionEffect.BLUR),
            // 另一处新车牌候选
            auto("newPlate", SensitiveCategory.LICENSE_PLATE, 0.05f, 0.70f, 0.25f, 0.78f, 0.80f),
            // 缺少类别 → 跳过
            region("noCat", 0.4f, 0.4f, 0.5f, 0.5f, RedactionSource.SENSITIVE_AUTO, null, 0.9f)
        )
        val merged = SensitiveRedactionRules.mergeAutoScan(existing, detected)
        assertEquals(listOf("m1", "t1", "newPlate", "newScreen"), merged.map { it.id })
        // 手动 / 模板框原样保留在前
        assertEquals(manual, merged[0])
        assertEquals(template, merged[1])
        val screen = merged.first { it.id == "newScreen" }
        assertEquals(RedactionSource.SENSITIVE_AUTO, screen.source)
        assertEquals(SensitiveCategory.SCREEN_NOTIFICATION, screen.category)
        assertEquals("保留候选自带效果", RedactionEffect.BLUR, screen.effect)
        assertTrue(screen.isAutoSensitive)
        assertFalse(merged.any { it.id == "old" })
        assertFalse(merged.any { it.id == "dupManual" })
        // 自动框按类别顺序输出：车牌在屏幕通知之前
        assertEquals(
            listOf(SensitiveCategory.LICENSE_PLATE, SensitiveCategory.SCREEN_NOTIFICATION),
            merged.filter { it.isAutoSensitive }.map { it.category }
        )
    }

    @Test
    fun mergeAutoScanRemovesAllAutoWhenNothingDetected() {
        val manual = region("m", 0.1f, 0.1f, 0.2f, 0.2f)
        val auto1 = auto("a", SensitiveCategory.ADDRESS_TEXT, 0.4f, 0.4f, 0.6f, 0.5f)
        val merged = SensitiveRedactionRules.mergeAutoScan(listOf(manual, auto1), emptyList())
        assertEquals(listOf("m"), merged.map { it.id })
    }

    @Test
    fun mergeAutoScanAppliesNmsContainmentAndMaxCap() {
        // 5 个互不重叠的候选 + 1 个高分大框包含低分小框 + 同类重复
        val outside = region("m", 0.01f, 0.01f, 0.05f, 0.05f) // 远离候选的手动框（必须保留）
        val detected = listOf(
            auto("c1", SensitiveCategory.LICENSE_PLATE, 0.10f, 0.10f, 0.22f, 0.16f, 0.80f),
            auto("c1dup", SensitiveCategory.LICENSE_PLATE, 0.11f, 0.105f, 0.23f, 0.165f, 0.60f), // 与 c1 IoU>0.35 被丢弃
            auto("c2", SensitiveCategory.ADDRESS_TEXT, 0.30f, 0.10f, 0.50f, 0.18f, 0.70f),
            auto("c3", SensitiveCategory.ID_DOCUMENT, 0.60f, 0.10f, 0.70f, 0.85f, 0.90f),        // 大框：竖向屏幕高置信
            auto("c4", SensitiveCategory.LICENSE_PLATE, 0.62f, 0.12f, 0.68f, 0.17f, 0.55f),      // 完全落在大框内（IoU 低）→ 被包含去重
            auto("c5", SensitiveCategory.SCREEN_NOTIFICATION, 0.05f, 0.80f, 0.30f, 0.95f, 0.65f),
            auto("c6", SensitiveCategory.ADDRESS_TEXT, 0.75f, 0.80f, 0.95f, 0.90f, 0.78f)
        )
        val merged = SensitiveRedactionRules.mergeAutoScan(listOf(outside), detected, maxAuto = 4)
        val autos = merged.filter { it.isAutoSensitive }
        assertEquals(4, autos.size)
        assertEquals(setOf("c3", "c1", "c6", "c2"), autos.map { it.id }.toSet())
        assertFalse(merged.any { it.id == "c1dup" || it.id == "c4" || it.id == "c5" })
        // maxAuto = 0 → 仅保留手动框
        assertEquals(listOf("m"), SensitiveRedactionRules.mergeAutoScan(listOf(outside), detected, maxAuto = 0).map { it.id })
    }

    @Test
    fun mergeAutoScanNormalizesOutOfBoundsCandidates() {
        val bad = region("oob", -0.5f, 2f, 0.4f, 0.6f, RedactionSource.SENSITIVE_AUTO, SensitiveCategory.ID_DOCUMENT, 9f, "x".repeat(300))
        val merged = SensitiveRedactionRules.mergeAutoScan(emptyList(), listOf(bad))
        val r = merged.single()
        assertTrue(r.leftNorm >= 0f && r.topNorm >= 0f && r.rightNorm <= 1f && r.bottomNorm <= 1f)
        assertEquals(1f, r.confidence, 1e-6f)
        assertTrue(r.note.length <= 120)
        assertTrue(r.widthNorm >= ManualRedactionCodec.MIN_REGION_NORM)
    }

    // -----------------------------------------------------------------
    // 统计与摘要
    // -----------------------------------------------------------------

    @Test
    fun countsAndSummaryReflectCategoriesAndSwitch() {
        val regions = listOf(
            auto("a1", SensitiveCategory.LICENSE_PLATE, 0.1f, 0.1f, 0.2f, 0.2f),
            auto("a2", SensitiveCategory.LICENSE_PLATE, 0.3f, 0.1f, 0.4f, 0.2f),
            auto("a3", SensitiveCategory.ID_DOCUMENT, 0.5f, 0.1f, 0.7f, 0.3f),
            region("t1", 0.1f, 0.5f, 0.3f, 0.6f, RedactionSource.TEMPLATE, SensitiveCategory.ADDRESS_TEXT)
        )
        val counts = SensitiveRedactionRules.countByCategory(regions)
        assertEquals(2, counts[SensitiveCategory.LICENSE_PLATE])
        assertEquals(1, counts[SensitiveCategory.ADDRESS_TEXT]) // 通用统计：带类别的模板框也计入
        assertEquals(1, counts[SensitiveCategory.ID_DOCUMENT])
        assertEquals(0, counts[SensitiveCategory.SCREEN_NOTIFICATION])
        assertEquals(SensitiveCategory.entries.toList(), counts.keys.toList())
        assertEquals("车牌 2 · 门牌地址 1 · 证件 1 · 屏幕通知 0", SensitiveRedactionRules.formatCounts(counts))
        // 自动框摘要只统计自动框（模板框不计入）
        val autoCounts = SensitiveRedactionRules.countByCategory(SensitiveRedactionRules.autoSensitiveRegions(regions))
        assertEquals("车牌 2 · 门牌地址 0 · 证件 1 · 屏幕通知 0", SensitiveRedactionRules.formatCounts(autoCounts))

        val onLine = SensitiveRedactionRules.autoSummaryLine(regions, enabled = true)
        assertTrue(onLine.contains("自动敏感脱敏框 3 个"))
        assertTrue(onLine.contains("车牌 2"))
        assertTrue(onLine.contains("证件 1"))
        val offLine = SensitiveRedactionRules.autoSummaryLine(regions, enabled = false)
        assertTrue(offLine.contains("已关闭"))
        assertTrue(offLine.contains("3 个自动敏感框"))
    }

    @Test
    fun originLabelsDescribeSourceAndCategory() {
        val autoPlate = auto("a", SensitiveCategory.LICENSE_PLATE, 0.1f, 0.1f, 0.2f, 0.2f)
        assertEquals("敏感自动 · 车牌", autoPlate.originLabel())
        val tpl = region("t", 0.1f, 0.1f, 0.2f, 0.2f, RedactionSource.TEMPLATE, SensitiveCategory.ID_DOCUMENT)
        assertEquals("模板补框 · 证件", tpl.originLabel())
        val manual = region("m", 0.1f, 0.1f, 0.2f, 0.2f)
        assertEquals("手动", manual.originLabel())
        val manualCat = region("mc", 0.1f, 0.1f, 0.2f, 0.2f, category = SensitiveCategory.ADDRESS_TEXT)
        assertEquals("手动 · 门牌地址", manualCat.originLabel())
        assertFalse(manual.isAutoSensitive)
        assertTrue(autoPlate.isAutoSensitive)
    }

    // -----------------------------------------------------------------
    // 几何辅助
    // -----------------------------------------------------------------

    @Test
    fun iouContainmentAndStrongOverlapGeometry() {
        val big = region("big", 0.0f, 0.0f, 1.0f, 1.0f)
        val small = region("small", 0.2f, 0.2f, 0.4f, 0.4f)
        val same = region("same", 0.2f, 0.2f, 0.4f, 0.4f)
        val disjoint = region("disjoint", 0.6f, 0.6f, 0.8f, 0.8f)
        assertEquals(1f, SensitiveRedactionRules.iou(same, small), 1e-6f)
        assertEquals(0f, SensitiveRedactionRules.iou(small, disjoint), 1e-6f)
        assertEquals(0.04f, SensitiveRedactionRules.iou(small, big), 1e-6f)
        assertEquals(1f, SensitiveRedactionRules.containmentRatio(small, big), 1e-6f)
        assertTrue(SensitiveRedactionRules.strongOverlap(big, small, iouThreshold = 0.40f))
        assertFalse(SensitiveRedactionRules.strongOverlap(small, disjoint, iouThreshold = 0.10f))
        // 半重叠：a=[0,0.5]，b=[0.25,0.75] → 交 0.25×1，并 0.75 → 1/3
        val a = region("a", 0f, 0f, 0.5f, 1f)
        val b = region("b", 0.25f, 0f, 0.75f, 1f)
        assertEquals(1f / 3f, SensitiveRedactionRules.iou(a, b), 1e-4f)
        assertEquals(0.5f, SensitiveRedactionRules.containmentRatio(a, b), 1e-4f)
        assertFalse(SensitiveRedactionRules.strongOverlap(a, b, iouThreshold = 0.4f))
        // 退化矩形
        val zero = region("z", 0.3f, 0.3f, 0.3f, 0.3f)
        assertEquals(0f, SensitiveRedactionRules.iou(zero, big), 0f)
        assertEquals(0f, SensitiveRedactionRules.containmentRatio(zero, big), 0f)
    }

    // -----------------------------------------------------------------
    // 扫描记录编解码
    // -----------------------------------------------------------------

    @Test
    fun scanInfoEncodeDecodeRoundTripAndTolerance() {
        val info = SensitiveScanInfo(
            scannedAtMs = 1_765_000_000_000L,
            engineLabel = "端侧像素启发式 v1",
            sampledFrames = 8,
            candidatesFound = 5,
            autoRegions = 3,
            elapsedMs = 412L,
            noFrame = false
        )
        val json = SensitiveRedactionRules.encodeScanInfo(info)
        val decoded = SensitiveRedactionRules.decodeScanInfo(json)
        assertEquals(info, decoded)
        assertTrue(decoded!!.isScanned)
        assertEquals("端侧像素启发式 v1", decoded.engineLabel)

        val noFrame = SensitiveScanInfo(scannedAtMs = 1L, engineLabel = "x", sampledFrames = 0, noFrame = true)
        assertEquals(noFrame, SensitiveRedactionRules.decodeScanInfo(SensitiveRedactionRules.encodeScanInfo(noFrame)))

        assertNull(SensitiveRedactionRules.decodeScanInfo(null))
        assertNull(SensitiveRedactionRules.decodeScanInfo(""))
        assertNull(SensitiveRedactionRules.decodeScanInfo("   "))
        assertNull(SensitiveRedactionRules.decodeScanInfo("not json"))
        assertNull(SensitiveRedactionRules.decodeScanInfo("{\"engine\":\"x\"}"))
        assertNull(SensitiveRedactionRules.decodeScanInfo("{\"ts\":0}"))
        assertNull(SensitiveRedactionRules.decodeScanInfo("{\"ts\":-5}"))
        val partial = SensitiveRedactionRules.decodeScanInfo("{\"ts\":123,\"frames\":-3,\"auto\":-1}")
        assertNotNull(partial)
        assertEquals(123L, partial!!.scannedAtMs)
        assertEquals(0, partial.sampledFrames)
        assertEquals(0, partial.autoRegions)
    }
}
