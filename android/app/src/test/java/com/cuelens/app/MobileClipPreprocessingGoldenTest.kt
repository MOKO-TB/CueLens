package com.cuelens.app

import com.cuelens.app.edge.semantic.MobileClipPreprocessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * MobileCLIP-S0 预处理（纯 Kotlin）与 Python 参考实现 `tools/mobileclip/preprocessing.py` 的逐字节对拍单测：
 * - 6 组合成 ARGB 像素图（含 1×1、横图、竖图、大宽高比）：NCHW uint8 的 SHA-256 与抽样像素完全一致；
 * - 10 张真实 Imagenette 图片（无损原始 RGB 字节）+ 2 个「中心裁切 88% + 水平翻转」增强视图：像素 SHA-256 与
 *   预处理 CHW SHA-256 均与桌面端黄金数据一致（这些 CHW 再送入 GoldenLookupRunner 得到真实 MobileCLIP 嵌入）。
 */
class MobileClipPreprocessingGoldenTest {

    private fun lcgArgb(w: Int, h: Int, seed: Int): IntArray {
        var state = seed
        if (state == 0) state = 0x9E3779B9.toInt()
        val out = IntArray(w * h)
        for (i in 0 until w * h) {
            state = state xor (state shl 13)
            state = state xor (state ushr 17)
            state = state xor (state shl 5)
            out[i] = (0xFF shl 24) or (state and 0x00FFFFFF)
        }
        return out
    }

    @Test
    fun `synthetic argb grids match python chw hashes byte for byte`() {
        val samples = MobileClipTestData.golden.getJSONArray("preprocessSamples")
        assertTrue("应有至少 6 组合成预处理用例", samples.length() >= 6)
        for (i in 0 until samples.length()) {
            val c = samples.getJSONObject(i)
            val w = c.getInt("w")
            val h = c.getInt("h")
            val seed = c.getInt("seed")
            val pixels = lcgArgb(w, h, seed)
            val u8 = MobileClipPreprocessor.toUint8Chw(pixels, w, h)
            assertEquals(3 * 256 * 256, u8.size)
            assertEquals("用例 ${c.getString("name")} 的 CHW SHA-256 不一致", c.getString("chwSha256"), MobileClipTestData.sha256Hex(u8))
            val chw = MobileClipPreprocessor.toChw(pixels, w, h)
            assertEquals(chw.size, u8.size)
            // 抽样像素核对（便于失败时定位）
            val arr = c.getJSONArray("samples")
            for (j in 0 until arr.length()) {
                val s = arr.getJSONObject(j)
                val x = s.getInt("x")
                val y = s.getInt("y")
                val idx = y * 256 + x
                assertEquals("R@($x,$y)", s.getInt("r"), u8[idx].toInt() and 0xFF)
                assertEquals("G@($x,$y)", s.getInt("g"), u8[256 * 256 + idx].toInt() and 0xFF)
                assertEquals("B@($x,$y)", s.getInt("b"), u8[2 * 256 * 256 + idx].toInt() and 0xFF)
                assertEquals("float R@($x,$y)", s.getInt("r") / 255f, chw[idx], 1e-7f)
            }
        }
    }

    @Test
    fun `real png images match python pixel and chw hashes`() {
        val golden = MobileClipTestData.golden
        val images = MobileClipTestData.images(golden)
        var checkedBase = 0
        var checkedAug = 0
        val byId = images.associateBy { it.getString("id") }
        for (img in images) {
            val id = img.getString("id")
            val (pixels, w, h) = if (!img.isNull("file")) {
                val iw = img.getInt("width")
                val ih = img.getInt("height")
                Triple(MobileClipTestData.decodeRgb(img.getString("file"), iw, ih), iw, ih)
            } else {
                val base = byId[img.getString("baseId")] ?: error("缺少基础图 ${img.getString("baseId")}")
                val bp = MobileClipTestData.decodeRgb(base.getString("file"), base.getInt("width"), base.getInt("height"))
                MobileClipTestData.augmentCenterCropFlip88(bp, base.getInt("width"), base.getInt("height"))
            }
            assertEquals("$id 宽", img.getInt("width"), w)
            assertEquals("$id 高", img.getInt("height"), h)
            assertEquals("$id 像素 SHA-256 与 Python(PIL) 解码不一致", img.getString("pixelSha256"), MobileClipTestData.sha256Hex(MobileClipTestData.rgbBytes(pixels)))
            val chw = MobileClipPreprocessor.toChw(pixels, w, h)
            assertEquals("$id 预处理 CHW SHA-256 与 Python 参考实现不一致", img.getString("preprocessSha256"), MobileClipTestData.sha256Hex(MobileClipTestData.chwU8(chw)))
            if (img.isNull("file")) checkedAug++ else checkedBase++
        }
        assertEquals(10, checkedBase)
        assertEquals(2, checkedAug)
    }

    @Test
    fun `resize dims and invalid inputs follow contract`() {
        assertArrayEquals(intArrayOf(256, 256), MobileClipPreprocessor.resizedDims(224, 224))
        assertArrayEquals(intArrayOf(512, 256), MobileClipPreprocessor.resizedDims(400, 200))
        assertArrayEquals(intArrayOf(256, 640), MobileClipPreprocessor.resizedDims(120, 300))
        assertArrayEquals(intArrayOf(256, 256), MobileClipPreprocessor.resizedDims(10, 10))
        try {
            MobileClipPreprocessor.toUint8Chw(IntArray(10), 4, 4)
            fail("像素数组不足应抛异常")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("像素数组长度"))
        }
        try {
            MobileClipPreprocessor.toChw(IntArray(0), 0, 5)
            fail("非法尺寸应抛异常")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }
}
