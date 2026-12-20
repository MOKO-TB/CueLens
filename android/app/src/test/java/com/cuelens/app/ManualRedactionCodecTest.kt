package com.cuelens.app

import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.RedactionEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualRedactionCodecTest {

    private fun region(
        l: Float = 0.1f, t: Float = 0.2f, r: Float = 0.5f, b: Float = 0.6f,
        effect: RedactionEffect = RedactionEffect.MOSAIC,
        startMs: Long = 0L, endMs: Long = 0L, id: String = "a"
    ) = ManualRedactionRegion(id, l, t, r, b, effect, startMs, endMs)

    // -----------------------------------------------------------------
    // 编解码
    // -----------------------------------------------------------------

    @Test
    fun encodeDecodeRoundTripPreservesEveryField() {
        val regions = listOf(
            region(id = "r1"),
            region(id = "r2", effect = RedactionEffect.BLUR, startMs = 1200L, endMs = 3400L, l = 0f, t = 0f, r = 1f, b = 1f)
        )
        val json = ManualRedactionCodec.encode(regions)
        val decoded = ManualRedactionCodec.decode(json)
        assertEquals(2, decoded.size)
        assertEquals(regions[0], decoded[0])
        assertEquals(regions[1], decoded[1])
        assertEquals(RedactionEffect.BLUR, decoded[1].effect)
        assertEquals(1200L, decoded[1].startMs)
        assertEquals(3400L, decoded[1].endMs)
    }

    @Test
    fun encodeEmptyListGivesEmptyArrayAndDecodeBlankGivesEmpty() {
        assertEquals("[]", ManualRedactionCodec.encode(emptyList()))
        assertTrue(ManualRedactionCodec.decode("").isEmpty())
        assertTrue(ManualRedactionCodec.decode(null).isEmpty())
        assertTrue(ManualRedactionCodec.decode("not json").isEmpty())
        assertTrue(ManualRedactionCodec.decode("{\"l\":1}").isEmpty())
    }

    @Test
    fun decodeSkipsCorruptEntriesButKeepsValidOnesAndClampsOutliers() {
        val json = """
            [
              {"id":"ok","l":0.2,"t":0.2,"r":0.4,"b":0.5,"e":"BLUR","s":100,"en":900},
              {"id":"bad","l":"x","t":0.1,"r":0.3,"b":0.4},
              {"id":"oob","l":-0.5,"t":1.4,"r":0.3,"b":2.0,"e":"UNKNOWN"},
              "plain string"
            ]
        """.trimIndent()
        val decoded = ManualRedactionCodec.decode(json)
        assertEquals(2, decoded.size)
        val ok = decoded.first { it.id == "ok" }
        assertEquals(RedactionEffect.BLUR, ok.effect)
        val oob = decoded.first { it.id == "oob" }
        // 越界坐标被夹取到 0..1，未知效果回退马赛克
        assertEquals(0f, oob.leftNorm, 1e-6f)
        assertEquals(1f, oob.bottomNorm, 1e-6f)
        assertEquals(RedactionEffect.MOSAIC, oob.effect)
        // 夹取后若无面积，归一化会以最小尺寸向下贴边补齐
        assertTrue(oob.heightNorm >= ManualRedactionCodec.MIN_REGION_NORM - 1e-6f)
        assertTrue(oob.topNorm >= 1f - ManualRedactionCodec.MIN_REGION_NORM - 1e-6f)
    }

    // -----------------------------------------------------------------
    // 归一化 / 拖拽构造
    // -----------------------------------------------------------------

    @Test
    fun normalizeSwapsInvertedRectAndFixesTimeRange() {
        val n = ManualRedactionCodec.normalize(region(l = 0.8f, t = 0.9f, r = 0.2f, b = 0.3f, startMs = 500L, endMs = 100L))
        assertEquals(0.2f, n.leftNorm, 1e-6f)
        assertEquals(0.3f, n.topNorm, 1e-6f)
        assertEquals(0.8f, n.rightNorm, 1e-6f)
        assertEquals(0.9f, n.bottomNorm, 1e-6f)
        // 结束 ≤ 开始 → 视为整段
        assertTrue(n.isWholeClip)
        assertEquals(0L, n.startMs)
        assertEquals(0L, n.endMs)
    }

    @Test
    fun normalizeEnforcesMinimumSizeForTinyRect() {
        val n = ManualRedactionCodec.normalize(region(l = 0.5f, t = 0.5f, r = 0.501f, b = 0.501f))
        assertTrue(n.widthNorm >= ManualRedactionCodec.MIN_REGION_NORM - 1e-6f)
        assertTrue(n.heightNorm >= ManualRedactionCodec.MIN_REGION_NORM - 1e-6f)
        assertTrue(n.leftNorm >= 0f && n.rightNorm <= 1f && n.topNorm >= 0f && n.bottomNorm <= 1f)
    }

    @Test
    fun rectFromDragIgnoresTinyDragsButAcceptsRealOnes() {
        val layout = ManualRedactionCodec.layoutFor(16f / 9f, 1600f, 900f, cropToFill = false)
        assertNull(ManualRedactionCodec.rectFromDrag(100f, 100f, 108f, 104f, layout, RedactionEffect.MOSAIC))
        val created = ManualRedactionCodec.rectFromDrag(160f, 90f, 640f, 450f, layout, RedactionEffect.BLUR, 0L, 0L)
        assertNotNull(created)
        created!!
        assertEquals(0.1f, created.leftNorm, 0.01f)
        assertEquals(0.1f, created.topNorm, 0.01f)
        assertEquals(0.4f, created.rightNorm, 0.01f)
        assertEquals(0.5f, created.bottomNorm, 0.01f)
        assertEquals(RedactionEffect.BLUR, created.effect)
        assertTrue(created.isWholeClip)
        assertTrue(created.id.isNotBlank())
    }

    @Test
    fun rectFromDragHonoursTimeRangeForNewRegion() {
        val layout = ManualRedactionCodec.layoutFor(16f / 9f, 1600f, 900f, cropToFill = false)
        val created = ManualRedactionCodec.rectFromDrag(0f, 0f, 400f, 300f, layout, RedactionEffect.MOSAIC, 1000L, 2500L)!!
        assertFalse(created.isWholeClip)
        assertEquals(1000L, created.startMs)
        assertEquals(2500L, created.endMs)
        assertEquals("1.0s~2.5s", created.timeLabel())
        assertEquals("整段", region().timeLabel())
    }

    @Test
    fun newRegionIdsAreUnique() {
        val ids = (1..200).map { ManualRedactionCodec.newRegionId() }.toSet()
        assertEquals(200, ids.size)
    }

    // -----------------------------------------------------------------
    // 时间筛选 / 命中
    // -----------------------------------------------------------------

    @Test
    fun activeAtFiltersTimeLimitedRegionsButKeepsWholeClipOnes() {
        val regions = listOf(
            region(id = "whole"),
            region(id = "mid", startMs = 1000L, endMs = 2000L)
        )
        assertEquals(listOf("whole"), ManualRedactionCodec.activeAt(regions, 500L).map { it.id })
        assertEquals(listOf("whole", "mid"), ManualRedactionCodec.activeAt(regions, 1500L).map { it.id })
        // 区间含端点
        assertEquals(2, ManualRedactionCodec.activeAt(regions, 2000L).size)
        assertEquals(listOf("whole"), ManualRedactionCodec.activeAt(regions, -1L).map { it.id })
    }

    @Test
    fun hitTestPrefersSmallestActiveRegionAndHitTestAnyIgnoresTime() {
        val regions = listOf(
            region(id = "big", l = 0f, t = 0f, r = 1f, b = 1f),
            region(id = "small", l = 0.2f, t = 0.2f, r = 0.4f, b = 0.4f),
            region(id = "timed", l = 0.6f, t = 0.6f, r = 0.8f, b = 0.8f, startMs = 3000L, endMs = 4000L)
        )
        assertEquals("small", ManualRedactionCodec.hitTest(regions, 0.3f, 0.3f, 0L)?.id)
        assertEquals("big", ManualRedactionCodec.hitTest(regions, 0.5f, 0.5f, 0L)?.id)
        // 时间限定框在区间外不参与命中：只剩覆盖全画面的 big；区间内优先命中面积更小的 timed
        assertEquals("big", ManualRedactionCodec.hitTest(regions, 0.7f, 0.7f, 0L)?.id)
        assertEquals("timed", ManualRedactionCodec.hitTest(regions, 0.7f, 0.7f, 3500L)?.id)
        assertEquals("timed", ManualRedactionCodec.hitTestAny(regions, 0.7f, 0.7f)?.id)
        assertEquals("big", ManualRedactionCodec.hitTestAny(regions, 0.95f, 0.95f)?.id)
        assertNull(ManualRedactionCodec.hitTestAny(listOf(region(id = "small", l = 0.2f, t = 0.2f, r = 0.4f, b = 0.4f)), 0.95f, 0.95f))
    }

    // -----------------------------------------------------------------
    // 合并
    // -----------------------------------------------------------------

    @Test
    fun mergeOverlappingUnionsSameEffectOverlappingRegions() {
        val merged = ManualRedactionCodec.mergeOverlapping(
            listOf(
                region(id = "a", l = 0.1f, t = 0.1f, r = 0.5f, b = 0.5f),
                region(id = "b", l = 0.4f, t = 0.4f, r = 0.8f, b = 0.7f)
            )
        )
        assertEquals(1, merged.size)
        val m = merged.single()
        assertEquals("a", m.id)
        assertEquals(0.1f, m.leftNorm, 1e-6f)
        assertEquals(0.1f, m.topNorm, 1e-6f)
        assertEquals(0.8f, m.rightNorm, 1e-6f)
        assertEquals(0.7f, m.bottomNorm, 1e-6f)
    }

    @Test
    fun mergeOverlappingKeepsDifferentEffectsAndDisjointTimeRangesApart() {
        val regions = listOf(
            region(id = "mosaic", effect = RedactionEffect.MOSAIC),
            region(id = "blur", effect = RedactionEffect.BLUR),
            region(id = "t1", l = 0.6f, t = 0.6f, r = 0.9f, b = 0.9f, startMs = 0L, endMs = 1000L),
            region(id = "t2", l = 0.6f, t = 0.6f, r = 0.9f, b = 0.9f, startMs = 5000L, endMs = 6000L)
        )
        val merged = ManualRedactionCodec.mergeOverlapping(regions)
        assertEquals(4, merged.size)
        assertEquals(regions.map { it.id }.toSet(), merged.map { it.id }.toSet())
    }

    @Test
    fun mergeOverlappingUnionsTimeRangesAndWholeClipAbsorbs() {
        val merged = ManualRedactionCodec.mergeOverlapping(
            listOf(
                region(id = "x", startMs = 1000L, endMs = 3000L),
                region(id = "y", startMs = 2000L, endMs = 5000L)
            )
        )
        val m = merged.single()
        assertEquals(1000L, m.startMs)
        assertEquals(5000L, m.endMs)

        val absorbed = ManualRedactionCodec.mergeOverlapping(
            listOf(region(id = "whole"), region(id = "timed", startMs = 1000L, endMs = 2000L))
        ).single()
        assertTrue(absorbed.isWholeClip)
        assertEquals("whole", absorbed.id)
    }

    @Test
    fun mergeOverlappingDoesNotMergeTouchingCornersBeyondEpsilon() {
        val merged = ManualRedactionCodec.mergeOverlapping(
            listOf(
                region(id = "left", l = 0.0f, t = 0.0f, r = 0.3f, b = 0.3f),
                region(id = "right", l = 0.5f, t = 0.5f, r = 0.8f, b = 0.8f)
            )
        )
        assertEquals(2, merged.size)
        assertNotEquals(merged[0].id, merged[1].id)
    }

    // -----------------------------------------------------------------
    // 预览映射
    // -----------------------------------------------------------------

    @Test
    fun layoutForFitLetterboxesWideVideoInSquareView() {
        val layout = ManualRedactionCodec.layoutFor(16f / 9f, 1000f, 1000f, cropToFill = false)
        assertFalse(layout.isCropped)
        assertEquals(1000f, layout.contentWidth, 0.5f)
        assertEquals(562.5f, layout.contentHeight, 0.5f)
        assertEquals(0f, layout.contentLeft, 1e-4f)
        assertEquals(218.75f, layout.contentTop, 0.5f)
        assertEquals(0f, layout.srcLeft, 0f)
        assertEquals(1f, layout.srcRight, 0f)
        // 黑边区域点击被夹取到 0..1
        assertEquals(0f, ManualRedactionCodec.toNormY(layout, 0f), 1e-6f)
        assertEquals(1f, ManualRedactionCodec.toNormY(layout, 1000f), 1e-6f)
        // 内容区内往返一致
        assertEquals(0.25f, ManualRedactionCodec.toNormX(layout, ManualRedactionCodec.toViewX(layout, 0.25f)), 1e-5f)
        assertEquals(0.75f, ManualRedactionCodec.toNormY(layout, ManualRedactionCodec.toViewY(layout, 0.75f)), 1e-5f)
    }

    @Test
    fun layoutForZoomCropsSourceToFillView() {
        val layout = ManualRedactionCodec.layoutFor(9f / 16f, 1600f, 900f, cropToFill = true)
        assertTrue(layout.isCropped)
        assertEquals(1600f, layout.contentWidth, 1e-4f)
        assertEquals(900f, layout.contentHeight, 1e-4f)
        // 竖屏原片铺满横屏视图：上下裁切，可见归一化高度 = 原片宽高比 / 视图宽高比
        val visibleH = (9f / 16f) / (1600f / 900f)
        assertEquals(0f, layout.srcLeft, 0f)
        assertEquals(1f, layout.srcRight, 0f)
        assertEquals((1f - visibleH) / 2f, layout.srcTop, 1e-5f)
        assertEquals((1f + visibleH) / 2f, layout.srcBottom, 1e-5f)
        assertEquals(0.5f, ManualRedactionCodec.toNormX(layout, 800f), 1e-5f)
        assertEquals(layout.srcTop, ManualRedactionCodec.toNormY(layout, 0f), 1e-5f)
        assertEquals(0.5f, ManualRedactionCodec.toNormY(layout, 450f), 1e-5f)
        // 反向映射一致
        assertEquals(900f, ManualRedactionCodec.toViewY(layout, layout.srcBottom), 0.01f)
    }

    @Test
    fun layoutForZoomCropsWideSourceInPortraitView() {
        val layout = ManualRedactionCodec.layoutFor(16f / 9f, 900f, 1600f, cropToFill = true)
        assertTrue(layout.isCropped)
        val visibleW = (900f / 1600f) / (16f / 9f)
        assertEquals((1f - visibleW) / 2f, layout.srcLeft, 1e-5f)
        assertEquals((1f + visibleW) / 2f, layout.srcRight, 1e-5f)
        assertEquals(0f, layout.srcTop, 0f)
        assertEquals(1f, layout.srcBottom, 0f)
    }

    @Test
    fun layoutFallsBackToSixteenNineForDegenerateInput() {
        val layout = ManualRedactionCodec.layoutFor(0f, 0f, 0f, cropToFill = false)
        assertEquals(1f, layout.contentWidth, 1e-4f)
        assertEquals(9f / 16f, layout.contentHeight, 1e-4f)
    }

    @Test
    fun regionViewRectIsClippedToVisibleContent() {
        val layout = ManualRedactionCodec.layoutFor(9f / 16f, 1600f, 900f, cropToFill = true)
        val r = ManualRedactionCodec.regionViewRect(layout, region(l = 0f, t = 0f, r = 1f, b = 1f))
        assertEquals(0f, r[0], 0.5f)
        assertEquals(1600f, r[2], 0.5f)
        assertEquals(0f, r[1], 0.5f)
        assertEquals(900f, r[3], 0.5f)
    }
}
