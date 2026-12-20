package com.cuelens.app

import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SensitiveCategory
import com.cuelens.app.privacy.FrameObservation
import com.cuelens.app.privacy.RgbFrame
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.privacy.SensitiveRegionHeuristics
import com.cuelens.app.privacy.TimedObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveRegionHeuristicsTest {

    // -----------------------------------------------------------------
    // 合成帧工具
    // -----------------------------------------------------------------

    private class Canvas(val w: Int, val h: Int, val bg: Int) {
        val pixels = IntArray(w * h) { bg }

        fun rect(x0: Int, y0: Int, x1: Int, y1: Int, color: Int) {
            for (y in maxOf(0, y0)..minOf(h - 1, y1)) {
                for (x in maxOf(0, x0)..minOf(w - 1, x1)) {
                    pixels[y * w + x] = color
                }
            }
        }

        fun frame(): RgbFrame = RgbFrame(w, h, pixels)
    }

    private fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /** 画一块车牌：底色 + [glyphs] 个亮/暗字符竖条。 */
    private fun Canvas.drawPlate(
        x0: Int, y0: Int, x1: Int, y1: Int,
        plateColor: Int, glyphColor: Int, glyphs: Int = 6
    ) {
        rect(x0, y0, x1, y1, plateColor)
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        val marginX = (w * 0.10f).toInt().coerceAtLeast(3)
        val innerW = w - marginX * 2
        val glyphW = (innerW / (glyphs * 1.7f)).toInt().coerceAtLeast(2)
        val step = innerW / glyphs
        val gy0 = y0 + (h * 0.20f).toInt()
        val gy1 = y1 - (h * 0.20f).toInt()
        for (i in 0 until glyphs) {
            val gx = x0 + marginX + i * step
            rect(gx, gy0, gx + glyphW - 1, gy1, glyphColor)
        }
    }

    /** 画一块亮色面板（手机屏幕 / 证件卡），并在其上画 [rows] 行深色文本条。 */
    private fun Canvas.drawPanelWithRows(
        x0: Int, y0: Int, x1: Int, y1: Int,
        panelColor: Int, inkColor: Int,
        rows: Int, rowHeight: Int = 5, gap: Int = 7, leftPad: Int = 8, rightPad: Int = 12
    ) {
        rect(x0, y0, x1, y1, panelColor)
        val usableH = (y1 - y0) - 14
        val stride = rowHeight + gap
        val startY = y0 + 8
        for (r in 0 until rows) {
            val ry = startY + r * stride
            if (ry + rowHeight - 1 > y1 - 6) break
            // 行宽按行号变化，贴近聊天气泡 / 证件字段
            val endX = if (r % 3 == 2) x1 - rightPad - ((x1 - x0) * 0.18f).toInt() else x1 - rightPad
            rect(x0 + leftPad, ry, endX, ry + rowHeight - 1, inkColor)
        }
        // 保证面板底部留白不足时不超出
        if (usableH < 0) return
    }

    /** 画一条蓝底白字的门牌 / 地址文本带（多个“字符”，每个字符含 3 条竖笔画 + 1 条横笔画）。 */
    private fun Canvas.drawSignText(x0: Int, y0: Int, x1: Int, y1: Int, signColor: Int, inkColor: Int, chars: Int = 6) {
        rect(x0, y0, x1, y1, signColor)
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        val pad = ((w * 0.08f).toInt()).coerceAtLeast(3)
        val charStep = (w - pad * 2) / chars
        val gy0 = y0 + (h * 0.22f).toInt()
        val gy1 = y1 - (h * 0.22f).toInt()
        val midY = (gy0 + gy1) / 2
        for (i in 0 until chars) {
            val cx = x0 + pad + i * charStep
            val cw = (charStep * 0.62f).toInt().coerceAtLeast(7)
            val stroke = 2
            rect(cx, gy0, cx + stroke - 1, gy1, inkColor)
            rect(cx + cw - stroke, gy0, cx + cw - 1, gy1, inkColor)
            rect(cx + cw / 2 - stroke / 2, gy0, cx + cw / 2 + stroke / 2, gy1, inkColor)
            rect(cx, midY, cx + cw - 1, midY + 1, inkColor)
            rect(cx + cw / 4, gy0 + (gy1 - gy0) / 4, cx + cw * 3 / 4, gy0 + (gy1 - gy0) / 4 + 1, inkColor)
        }
    }

    private fun debug(observations: List<FrameObservation>): String =
        observations.joinToString(separator = "\n") { "${it.category} conf=${"%.2f".format(it.confidence)} rect=[${"%.3f".format(it.leftNorm)},${"%.3f".format(it.topNorm)},${"%.3f".format(it.rightNorm)},${"%.3f".format(it.bottomNorm)}] ${it.reason}" }

    private fun overlapsCenter(obs: FrameObservation, l: Float, t: Float, r: Float, b: Float): Boolean =
        obs.centerXNorm in l..r && obs.centerYNorm in t..b

    // -----------------------------------------------------------------
    // 车牌
    // -----------------------------------------------------------------

    @Test
    fun detectsBluePlateWithGlyphColumns() {
        val c = Canvas(320, 180, rgb(82, 88, 98))
        c.drawPlate(100, 132, 196, 158, rgb(35, 88, 200), rgb(245, 247, 250), glyphs = 6)
        val obs = SensitiveRegionHeuristics.detect(c.frame())
        val plate = obs.firstOrNull { it.category == SensitiveCategory.LICENSE_PLATE }
        assertNotNull("应检出蓝色车牌候选：\n${debug(obs)}", plate)
        plate!!
        assertTrue(overlapsCenter(plate, 100f / 320f, 132f / 180f, 197f / 320f, 159f / 180f))
        assertTrue("置信度应 > 0.6，实际 ${plate.confidence}", plate.confidence > 0.6f)
        assertTrue(plate.reason, plate.reason.contains("蓝色车牌"))
        assertTrue(plate.reason, plate.reason.contains("字符列 6"))
        // 归一化矩形应大致贴合 100..196 × 132..158
        assertEquals(100f / 320f, plate.leftNorm, 0.02f)
        assertEquals(197f / 320f, plate.rightNorm, 0.02f)
    }

    @Test
    fun detectsGreenAndYellowPlates() {
        val green = Canvas(320, 180, rgb(70, 74, 82))
        green.drawPlate(96, 60, 214, 96, rgb(24, 186, 104), rgb(20, 22, 24), glyphs = 6)
        val greenObs = SensitiveRegionHeuristics.detect(green.frame())
        val greenPlate = greenObs.firstOrNull { it.category == SensitiveCategory.LICENSE_PLATE }
        assertNotNull("应检出绿色新能源车牌：\n${debug(greenObs)}", greenPlate)
        assertTrue(greenPlate!!.reason, greenPlate.reason.contains("绿色车牌"))

        val yellow = Canvas(320, 180, rgb(66, 70, 78))
        yellow.drawPlate(80, 110, 216, 152, rgb(242, 200, 30), rgb(22, 22, 22), glyphs = 6)
        val yellowObs = SensitiveRegionHeuristics.detect(yellow.frame())
        val yellowPlate = yellowObs.firstOrNull { it.category == SensitiveCategory.LICENSE_PLATE }
        assertNotNull("应检出黄色车牌：\n${debug(yellowObs)}", yellowPlate)
        assertTrue(yellowPlate!!.reason, yellowPlate.reason.contains("黄色车牌"))
    }

    @Test
    fun solidBlueRectangleWithoutGlyphsIsNotAPlate() {
        val c = Canvas(320, 180, rgb(86, 92, 100))
        c.rect(100, 128, 200, 160, rgb(32, 84, 198)) // 纯蓝色块（如蓝色衣物 / 招牌），无字符列
        val obs = SensitiveRegionHeuristics.detect(c.frame())
        assertFalse("纯蓝色矩形不应判为车牌：\n${debug(obs)}", obs.any { it.category == SensitiveCategory.LICENSE_PLATE })
    }

    @Test
    fun uniformFrameYieldsNoCandidates() {
        val obs = SensitiveRegionHeuristics.detect(RgbFrame(320, 180, IntArray(320 * 180) { rgb(96, 100, 108) }))
        assertTrue("纯色画面不应有候选：\n${debug(obs)}", obs.isEmpty())
    }

    // -----------------------------------------------------------------
    // 手机屏幕通知 / 聊天界面
    // -----------------------------------------------------------------

    @Test
    fun detectsPortraitPhoneScreenWithRegularChatRows() {
        val c = Canvas(320, 180, rgb(34, 37, 44))
        // 竖向手机屏幕：x 112..175（64px 宽），y 16..164（149px 高），宽高比≈0.43
        c.drawPanelWithRows(112, 16, 175, 164, rgb(244, 246, 249), rgb(44, 48, 56), rows = 9, rowHeight = 5, gap = 8)
        val obs = SensitiveRegionHeuristics.detect(c.frame())
        val screen = obs.firstOrNull { it.category == SensitiveCategory.SCREEN_NOTIFICATION }
        assertNotNull("应检出竖向手机屏幕通知 / 聊天界面候选：\n${debug(obs)}", screen)
        screen!!
        assertTrue(overlapsCenter(screen, 112f / 320f, 16f / 180f, 176f / 320f, 165f / 180f))
        assertTrue(screen.confidence > 0.65f)
        assertTrue(screen.reason, screen.reason.contains("竖向亮屏矩形"))
        assertTrue(screen.reason, screen.reason.contains("文本行"))
    }

    @Test
    fun plainBrightRectangleWithoutTextRowsIsNotScreenOrDocument() {
        val c = Canvas(320, 180, rgb(40, 44, 52))
        c.rect(112, 16, 175, 164, rgb(242, 244, 247)) // 纯白亮块，无文本行
        val obs = SensitiveRegionHeuristics.detect(c.frame())
        assertTrue("无文本行的纯亮块不应判为屏幕或证件：\n${debug(obs)}", obs.isEmpty())
    }

    // -----------------------------------------------------------------
    // 证件（身份证 / 证件卡）
    // -----------------------------------------------------------------

    @Test
    fun detectsIdCardWithPortraitPatchAndRows() {
        val c = Canvas(320, 180, rgb(74, 80, 90))
        // 身份证比例约 1.58: x 80..236（157px 宽），y 48..147（100px 高）
        c.rect(80, 48, 236, 147, rgb(238, 241, 245))
        c.rect(90, 62, 130, 118, rgb(217, 160, 122)) // 肤色人像块
        c.rect(142, 53, 202, 57, rgb(40, 44, 52))    // 标题行（照片上方）
        c.rect(142, 124, 224, 128, rgb(40, 44, 52))  // 照片下方文字行 1
        c.rect(142, 133, 214, 137, rgb(40, 44, 52))  // 照片下方文字行 2
        val obs = SensitiveRegionHeuristics.detect(c.frame())
        val doc = obs.firstOrNull { it.category == SensitiveCategory.ID_DOCUMENT }
        assertNotNull("应检出证件候选：\n${debug(obs)}", doc)
        doc!!
        assertTrue(overlapsCenter(doc, 80f / 320f, 48f / 180f, 237f / 320f, 148f / 180f))
        assertTrue(doc.confidence > 0.65f)
        assertTrue(doc.reason, doc.reason.contains("人像色块 有"))
        assertTrue(doc.reason, doc.reason.contains("浅色卡片矩形"))
        assertFalse("证件不应被判为手机屏幕：\n${debug(obs)}", obs.any { it.category == SensitiveCategory.SCREEN_NOTIFICATION })
    }

    // -----------------------------------------------------------------
    // 门牌 / 地址文本
    // -----------------------------------------------------------------

    @Test
    fun detectsBlueSignboardAddressTextBand() {
        val c = Canvas(320, 180, rgb(110, 116, 128))
        // 蓝底白字门牌 / 路牌：x 70..250（181px 宽），y 92..130（39px 高），宽高比≈4.6
        c.drawSignText(70, 92, 250, 130, rgb(29, 85, 176), rgb(246, 248, 250), chars = 6)
        val obs = SensitiveRegionHeuristics.detect(c.frame())
        val text = obs.firstOrNull { it.category == SensitiveCategory.ADDRESS_TEXT }
        assertNotNull("应检出蓝底白字门牌 / 地址文本带：\n${debug(obs)}", text)
        text!!
        assertTrue(overlapsCenter(text, 70f / 320f, 92f / 180f, 251f / 320f, 131f / 180f))
        assertTrue(text.confidence > 0.5f)
        assertTrue(text.reason, text.reason.contains("边缘密集文本带"))
        assertTrue(text.reason, text.reason.contains("彩色底牌"))
    }

    // -----------------------------------------------------------------
    // 多类别共存 / 单帧上限
    // -----------------------------------------------------------------

    @Test
    fun detectsMultipleCategoriesInOneFrame() {
        val c = Canvas(640, 360, rgb(58, 62, 70))
        c.drawPlate(40, 280, 170, 320, rgb(35, 88, 200), rgb(245, 247, 250), glyphs = 6)
        c.drawPanelWithRows(235, 30, 345, 300, rgb(244, 246, 249), rgb(44, 48, 56), rows = 10, rowHeight = 8, gap = 12)
        c.rect(400, 40, 580, 154, rgb(238, 241, 245))
        c.rect(410, 56, 458, 122, rgb(217, 160, 122))
        c.rect(470, 46, 560, 53, rgb(40, 44, 52))
        c.rect(470, 130, 566, 137, rgb(40, 44, 52))
        c.rect(470, 142, 550, 149, rgb(40, 44, 52))
        c.drawSignText(380, 250, 600, 304, rgb(180, 40, 40), rgb(250, 248, 244), chars = 6)
        val obs = SensitiveRegionHeuristics.detect(c.frame())
        val cats = obs.map { it.category }.toSet()
        assertTrue("应同时覆盖四类：\n${debug(obs)}", cats.containsAll(SensitiveCategory.entries.toSet()))
        assertTrue(obs.size <= SensitiveRegionHeuristics.MAX_OBSERVATIONS_PER_FRAME)
        // 输出按类别顺序稳定排序
        assertEquals(obs.map { it.category.ordinal }.sorted(), obs.map { it.category.ordinal })
    }

    // -----------------------------------------------------------------
    // 跨帧聚合
    // -----------------------------------------------------------------

    private fun obs(
        category: SensitiveCategory,
        l: Float, t: Float, r: Float, b: Float,
        confidence: Float = 0.7f,
        reason: String = "测试依据"
    ) = FrameObservation(category, l, t, r, b, confidence, reason)

    @Test
    fun aggregateMergesPersistentTargetAcrossWholeClip() {
        val plate = obs(SensitiveCategory.LICENSE_PLATE, 0.30f, 0.70f, 0.55f, 0.80f, 0.70f, "蓝色车牌色块")
        val regions = SensitiveRegionHeuristics.aggregate(
            observations = listOf(
                TimedObservation(500L, plate),
                TimedObservation(1500L, plate.copy(leftNorm = 0.32f, rightNorm = 0.57f)),
                TimedObservation(2500L, plate)
            ),
            clipStartMs = 0L,
            clipEndMs = 3000L,
            sampleStepMs = 1000L
        )
        assertEquals(1, regions.size)
        val region = regions.single()
        assertEquals(RedactionSource.SENSITIVE_AUTO, region.source)
        assertEquals(SensitiveCategory.LICENSE_PLATE, region.category)
        assertEquals(RedactionEffect.MOSAIC, region.effect)
        assertTrue("覆盖整段时应记为整段：${region.startMs}..${region.endMs}", region.isWholeClip)
        // 矩形取并集并外扩 1.5%：0.32-0.015 .. 0.57+0.015
        assertEquals(0.285f, region.leftNorm, 0.002f)
        assertEquals(0.585f, region.rightNorm, 0.002f)
        assertEquals(0.685f, region.topNorm, 0.002f)
        assertEquals(0.815f, region.bottomNorm, 0.002f)
        // 置信度 = 0.70 + 0.025 × (3 - 1) = 0.75
        assertEquals(0.75f, region.confidence, 1e-4f)
        assertTrue(region.note, region.note.contains("连续3帧"))
        assertTrue(region.isAutoSensitive)
        assertTrue(region.id.isNotBlank())
    }

    @Test
    fun aggregateKeepsTimeRangeForTransientTarget() {
        val plate = obs(SensitiveCategory.LICENSE_PLATE, 0.30f, 0.70f, 0.55f, 0.80f)
        val regions = SensitiveRegionHeuristics.aggregate(
            observations = listOf(
                TimedObservation(500L, plate),
                TimedObservation(1500L, plate)
            ),
            clipStartMs = 0L,
            clipEndMs = 5000L,
            sampleStepMs = 1000L
        )
        val r = regions.single()
        assertFalse(r.isWholeClip)
        // 首帧 500 - 500 = 0；末帧 1500 + 500 = 2000
        assertEquals(0L, r.startMs)
        assertEquals(2000L, r.endMs)
        assertTrue(SensitiveRegionHeuristics.aggregate(emptyList(), 0L, 5000L, 1000L).isEmpty())
    }

    @Test
    fun aggregateSeparatesFarApartOrDifferentCategoryTargetsAndAppliesNms() {
        val a = obs(SensitiveCategory.LICENSE_PLATE, 0.05f, 0.70f, 0.25f, 0.78f, 0.8f)
        val b = obs(SensitiveCategory.LICENSE_PLATE, 0.65f, 0.70f, 0.85f, 0.78f, 0.8f)
        val screen = obs(SensitiveCategory.SCREEN_NOTIFICATION, 0.60f, 0.60f, 0.90f, 0.95f, 0.86f)
        val regions = SensitiveRegionHeuristics.aggregate(
            observations = listOf(
                TimedObservation(500L, a),
                TimedObservation(500L, b),
                TimedObservation(500L, screen)
            ),
            clipStartMs = 0L,
            clipEndMs = 1000L,
            sampleStepMs = 1000L
        )
        // a 与 b 相距很远 → 两个车牌框；screen 与 b 高度重叠（IoU≥0.40）→ 丢弃低分的 b
        assertEquals(2, regions.size)
        assertTrue(regions.any { it.category == SensitiveCategory.LICENSE_PLATE && it.leftNorm < 0.1f })
        assertTrue(regions.any { it.category == SensitiveCategory.SCREEN_NOTIFICATION })
        assertFalse(regions.any { it.category == SensitiveCategory.LICENSE_PLATE && it.leftNorm > 0.6f })
        assertEquals(
            listOf(SensitiveCategory.LICENSE_PLATE, SensitiveCategory.SCREEN_NOTIFICATION),
            regions.map { it.category }
        )
    }

    @Test
    fun aggregateRespectsMaxRegionsAndIgnoresLowConfidence() {
        val many = (0 until 8).map { i ->
            TimedObservation(
                500L,
                obs(SensitiveCategory.ADDRESS_TEXT, 0.01f + i * 0.11f, 0.10f + (i % 2) * 0.12f, 0.09f + i * 0.11f, 0.16f + (i % 2) * 0.12f, 0.6f + i * 0.01f)
            )
        }
        val regions = SensitiveRegionHeuristics.aggregate(many, 0L, 1000L, 1000L, maxRegions = 3)
        assertEquals(3, regions.size)
        val low = TimedObservation(500L, obs(SensitiveCategory.ID_DOCUMENT, 0.2f, 0.2f, 0.6f, 0.7f, 0.10f))
        assertTrue(SensitiveRegionHeuristics.aggregate(listOf(low), 0L, 1000L, 1000L).isEmpty())
        // 单帧观测：时间范围为首末半个采样间隔（此处覆盖整段 0..1000）
        val single = SensitiveRegionHeuristics.aggregate(
            listOf(TimedObservation(500L, obs(SensitiveCategory.ID_DOCUMENT, 0.2f, 0.2f, 0.6f, 0.7f))),
            clipStartMs = 0L, clipEndMs = 1000L, sampleStepMs = 1000L
        ).single()
        assertTrue(single.isWholeClip)
        assertEquals("整段", single.timeLabel())
    }

    @Test
    fun detectIsDeterministicAndRespectsFrameContract() {
        val c = Canvas(320, 180, rgb(82, 88, 98))
        c.drawPlate(100, 132, 196, 158, rgb(35, 88, 200), rgb(245, 247, 250), glyphs = 6)
        val f = c.frame()
        val first = SensitiveRegionHeuristics.detect(f)
        val second = SensitiveRegionHeuristics.detect(f)
        assertEquals(first, second)
        assertTrue(SensitiveRedactionRules.iou(
            com.cuelens.app.model.ManualRedactionRegion("x", first[0].leftNorm, first[0].topNorm, first[0].rightNorm, first[0].bottomNorm),
            com.cuelens.app.model.ManualRedactionRegion("y", first[0].leftNorm, first[0].topNorm, first[0].rightNorm, first[0].bottomNorm)
        ) > 0.99f)
    }
}
