package com.cuelens.app

import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SensitiveCategory
import com.cuelens.app.privacy.RgbFrame
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.privacy.SensitiveRegionHeuristics
import com.cuelens.app.privacy.TimedObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯 Kotlin 端到端链路测试（不依赖 Android 运行时）：
 * 合成帧 → 单帧启发式检测 → 跨帧聚合（自动敏感框）→ JSON 落库往返 → 与手动 / 模板框合并 / 删除 / 合并重叠
 * → 总开关过滤（预览与导出共用 regionsForRender）→ 再编码往返。
 */
class SensitivePipelineIntegrationTest {

    private fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private val w = 320
    private val h = 180

    private fun buildFrame(shiftX: Int): RgbFrame {
        val px = IntArray(w * h) { rgb(52, 56, 64) }
        fun rect(x0: Int, y0: Int, x1: Int, y1: Int, color: Int) {
            for (y in maxOf(0, y0)..minOf(h - 1, y1)) for (x in maxOf(0, x0)..minOf(w - 1, x1)) px[y * w + x] = color
        }
        // 竖向手机屏幕（亮底 + 9 行规律文本条）
        val sx0 = 206 + shiftX
        val sy0 = 12
        val sx1 = sx0 + 70
        val sy1 = 168
        rect(sx0, sy0, sx1, sy1, rgb(244, 246, 249))
        for (r in 0 until 9) {
            val ry = sy0 + 8 + r * 13
            if (ry + 4 > sy1 - 6) break
            val endX = if (r % 3 == 2) sx1 - 22 else sx1 - 12
            rect(sx0 + 8, ry, endX, ry + 4, rgb(44, 48, 56))
        }
        // 蓝色车牌（白字竖条）
        val px0 = 24 + shiftX
        val py0 = 112
        val px1 = px0 + 92
        val py1 = py0 + 28
        rect(px0, py0, px1, py1, rgb(35, 88, 200))
        val marginX = 10
        val step = (px1 - px0 + 1 - marginX * 2) / 6
        for (i in 0 until 6) {
            val gx = px0 + marginX + i * step
            rect(gx, py0 + 6, gx + 3, py1 - 6, rgb(245, 247, 250))
        }
        return RgbFrame(w, h, px)
    }

    @Test
    fun syntheticFootageFlowsThroughDetectionAggregationRedactionAndToggle() {
        // 1) 3 帧采样（0..3000ms，步长 1000ms）：第二帧目标略偏移
        val frames = listOf(500L to buildFrame(0), 1500L to buildFrame(2), 2500L to buildFrame(0))
        val observations = frames.flatMap { (t, frame) ->
            SensitiveRegionHeuristics.detect(frame).map { TimedObservation(t, it) }
        }
        val categories = observations.map { it.observation.category }.toSet()
        assertTrue("合成画面应同时检出车牌与手机屏幕：$categories", categories.containsAll(
            listOf(SensitiveCategory.LICENSE_PLATE, SensitiveCategory.SCREEN_NOTIFICATION)
        ))

        // 2) 跨帧聚合 → 自动敏感框（覆盖整段）
        val detected = SensitiveRegionHeuristics.aggregate(
            observations = observations,
            clipStartMs = 0L,
            clipEndMs = 3000L,
            sampleStepMs = 1000L
        )
        assertEquals(2, detected.size)
        assertTrue(detected.all { it.isAutoSensitive && it.category != null && it.effect == RedactionEffect.MOSAIC })
        assertTrue(detected.all { it.isWholeClip })
        assertTrue(detected.all { it.confidence > 0.6f })
        assertTrue(detected.all { it.note.contains("连续3帧") })
        val plateRegion = detected.first { it.category == SensitiveCategory.LICENSE_PLATE }
        val screenRegion = detected.first { it.category == SensitiveCategory.SCREEN_NOTIFICATION }
        // 车牌框应落在左下角区域，屏幕框应落在右侧
        val plateCx = (plateRegion.leftNorm + plateRegion.rightNorm) / 2f
        val plateCy = (plateRegion.topNorm + plateRegion.bottomNorm) / 2f
        val screenCx = (screenRegion.leftNorm + screenRegion.rightNorm) / 2f
        assertTrue(plateCx < 0.45f && plateCy > 0.55f)
        assertTrue(screenCx > 0.6f)

        // 3) 模拟落库往返：JSON 编码 → 解码
        val existing = listOf(
            // 用户既有手动框（远离自动候选，不应被覆盖）
            ManualRedactionRegion("manual_keep", 0.02f, 0.02f, 0.10f, 0.08f, RedactionEffect.BLUR)
        )
        val merged = SensitiveRedactionRules.mergeAutoScan(existing, ManualRedactionCodec.decode(ManualRedactionCodec.encode(detected)))
        assertEquals(3, merged.size)
        assertEquals("manual_keep", merged.first().id)

        // 4) 误报删除：删除屏幕自动框并往返
        val afterDelete = merged.filterNot { it.id == screenRegion.id }
        assertEquals(2, afterDelete.size)
        val afterDeleteRoundTrip = ManualRedactionCodec.decode(ManualRedactionCodec.encode(afterDelete))
        assertEquals(afterDelete, afterDeleteRoundTrip)
        assertFalse(afterDeleteRoundTrip.any { it.category == SensitiveCategory.SCREEN_NOTIFICATION })

        // 5) 模板补框：在右侧补一个屏幕通知模板框（模拟漏检时的手动模板引导）
        val template = SensitiveRedactionRules.templateRegion(
            category = SensitiveCategory.SCREEN_NOTIFICATION,
            frameAspect = 16f / 9f,
            centerXNorm = 0.77f,
            centerYNorm = 0.5f,
            startMs = 0L,
            endMs = 0L,
            id = "tpl_screen"
        )
        // 6) 手动框与自动框重叠合并 → 合并结果保留为手动框（关闭开关后仍生效）
        val manualKeep = afterDeleteRoundTrip.first { !it.isAutoSensitive }
        val plateAuto = afterDeleteRoundTrip.first { it.isAutoSensitive }
        val overlappingManual = ManualRedactionRegion(
            id = "manual_overlap", leftNorm = 0.10f, topNorm = 0.60f, rightNorm = 0.32f, bottomNorm = 0.72f,
            effect = RedactionEffect.MOSAIC
        )
        // 手动框在前、自动车牌框在后、模板框夹在中间（不与两者相交）
        val beforeMerge = listOf(manualKeep, overlappingManual, template, plateAuto)
        val mergedOverlap = ManualRedactionCodec.mergeOverlapping(beforeMerge)
        // plateRegion 与 overlappingManual 重叠（同效果、整段）→ 合并为一个手动框；模板框保留
        assertTrue(mergedOverlap.any { it.id == "manual_overlap" && it.source == RedactionSource.MANUAL && it.category == SensitiveCategory.LICENSE_PLATE })
        assertTrue(mergedOverlap.any { it.id == "tpl_screen" && it.source == RedactionSource.TEMPLATE })
        assertEquals(3, mergedOverlap.size)

        // 7) 总开关：关闭时仅剔除自动框，手动与模板框保留；开启时全部生效
        val renderOn = SensitiveRedactionRules.regionsForRender(mergedOverlap, autoSensitiveEnabled = true)
        val renderOff = SensitiveRedactionRules.regionsForRender(mergedOverlap, autoSensitiveEnabled = false)
        assertEquals(3, renderOn.size)
        assertEquals(setOf("manual_overlap", "tpl_screen", "manual_keep"), renderOff.map { it.id }.toSet())
        assertTrue(renderOff.none { it.isAutoSensitive })

        // 8) 最终落库往返一致（导出与预览读到的就是同一份数据）
        val finalRoundTrip = ManualRedactionCodec.decode(ManualRedactionCodec.encode(renderOff))
        assertEquals(renderOff, finalRoundTrip)
        assertNotNull(finalRoundTrip.firstOrNull { it.id == "tpl_screen" })
    }
}
