package com.cuelens.app

import com.cuelens.app.edge.semantic.SemanticScoring
import com.cuelens.app.edge.semantic.SemanticVectorMath
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 纯 Kotlin 向量工具（L2 归一化 / 余弦 / 关键帧池化 / CSV 编解码 / 打分校准）的 JVM 单测。
 */
class SemanticVectorMathTest {

    private fun assertClose(expected: Float, actual: Float, eps: Float = 1e-5f) {
        assertTrue("期望 $expected，实际 $actual", abs(expected - actual) <= eps)
    }

    @Test
    fun `l2 normalize produces unit vector and keeps direction`() {
        val v = floatArrayOf(3f, 4f)
        val n = SemanticVectorMath.l2Normalize(v)
        assertClose(0.6f, n[0])
        assertClose(0.8f, n[1])
        assertClose(1f, SemanticVectorMath.l2Norm(n), 1e-6f)
        assertTrue(SemanticVectorMath.isUsable(n, 2))
    }

    @Test
    fun `l2 normalize handles zero non finite and empty vectors`() {
        val zero = SemanticVectorMath.l2Normalize(floatArrayOf(0f, 0f, 0f))
        assertFalse(SemanticVectorMath.isUsable(zero))
        val nan = SemanticVectorMath.l2Normalize(floatArrayOf(1f, Float.NaN, 2f))
        assertFalse(SemanticVectorMath.isUsable(nan))
        assertTrue(SemanticVectorMath.l2Normalize(FloatArray(0)).isEmpty())
        assertFalse(SemanticVectorMath.isUsable(null))
        assertFalse(SemanticVectorMath.isUsable(floatArrayOf(1f, 2f), expectedDim = 3))
        assertTrue(SemanticVectorMath.isUsable(floatArrayOf(1f, 2f), expectedDim = 2))
    }

    @Test
    fun `cosine similarity matches known geometry and clamps range`() {
        val a = floatArrayOf(1f, 0f)
        val b = floatArrayOf(0f, 1f)
        assertClose(0f, SemanticVectorMath.cosineSimilarity(a, b))
        assertClose(1f, SemanticVectorMath.cosineSimilarity(a, a))
        assertClose(-1f, SemanticVectorMath.cosineSimilarity(a, floatArrayOf(-2f, 0f)))
        assertClose(0f, SemanticVectorMath.cosineSimilarity(FloatArray(0), a))
        assertClose(0f, SemanticVectorMath.cosineSimilarity(floatArrayOf(Float.NaN, 1f), a))
        // 长度不同取较短长度（与现有 24 维引擎实现一致）
        assertClose(1f, SemanticVectorMath.cosineSimilarity(floatArrayOf(3f, 4f), floatArrayOf(3f, 4f, 99f)))
    }

    @Test
    fun `mean normalized pools keyframes and ignores unusable frames`() {
        val pooled = SemanticVectorMath.meanNormalized(
            listOf(
                floatArrayOf(10f, 0f),
                floatArrayOf(8f, 0f),
                floatArrayOf(0f, 0f),
                floatArrayOf(1f, Float.NaN)
            )
        )
        assertNotNull(pooled)
        assertClose(1f, pooled!![0], 1e-5f)
        assertClose(0f, pooled[1], 1e-5f)
        assertNull(SemanticVectorMath.meanNormalized(listOf(floatArrayOf(0f, 0f), floatArrayOf(Float.POSITIVE_INFINITY, 1f))))
        assertNull(SemanticVectorMath.meanNormalized(emptyList()))

        val mixed = SemanticVectorMath.meanNormalized(listOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f)))
        assertNotNull(mixed)
        assertClose(0.70710677f, mixed!![0], 1e-4f)
        assertClose(0.70710677f, mixed[1], 1e-4f)
        assertClose(0f, mixed[2], 1e-6f)
    }

    @Test
    fun `csv encode and decode round trips within precision`() {
        val v = floatArrayOf(0.25f, -0.5f, 0.125f, 1f)
        val csv = SemanticVectorMath.encodeCsv(v, decimals = 5)
        assertEquals("0.25000,-0.50000,0.12500,1.00000", csv)
        val back = SemanticVectorMath.decodeCsv(csv, expectedDim = 4)
        assertEquals(4, back.size)
        for (i in v.indices) assertClose(v[i], back[i], 1e-5f)
        // 非法输入
        assertTrue(SemanticVectorMath.decodeCsv("").isEmpty())
        assertTrue(SemanticVectorMath.decodeCsv("1,2,3", expectedDim = 4).isEmpty())
        assertTrue(SemanticVectorMath.decodeCsv("1,abc,3").isEmpty())
        assertTrue(SemanticVectorMath.decodeCsv("1,NaN,3").isEmpty())
    }

    @Test
    fun `normalize usable returns normalized copy or null`() {
        val ok = SemanticVectorMath.normalizeUsable(floatArrayOf(3f, 4f), 2)
        assertNotNull(ok)
        assertArrayEquals(floatArrayOf(0.6f, 0.8f), ok!!, 1e-6f)
        assertNull(SemanticVectorMath.normalizeUsable(floatArrayOf(3f, 4f), 3))
        assertNull(SemanticVectorMath.normalizeUsable(floatArrayOf(0f, 0f), 2))
        assertNull(SemanticVectorMath.normalizeUsable(null, 2))
    }

    @Test
    fun `scoring calibration maps cosine interval and clamps`() {
        assertEquals(0.12f, SemanticScoring().cosFloor, 0f)
        assertEquals(0.34f, SemanticScoring().cosCeil, 0f)
        assertEquals(0.85f, SemanticScoring().semanticWeight, 0f)
        val s = SemanticScoring(cosFloor = 0.12f, cosCeil = 0.34f, semanticWeight = 0.85f)
        assertClose(0f, s.calibrate(0.05f))
        assertClose(0f, s.calibrate(0.12f))
        // 中点 0.23 → 0.5
        assertClose(0.5f, s.calibrate(0.23f), 1e-4f)
        assertClose(1f, s.calibrate(0.34f))
        assertClose(1f, s.calibrate(0.99f))
        // 桌面 100 张评测典型值：匹配对 0.257 → ~0.623；错误类均值 0.148 → ~0.127；错误类最大值 0.201 → ~0.368
        assertClose(0.6227f, s.calibrate(0.257f), 2e-3f)
        assertClose(0.1273f, s.calibrate(0.148f), 2e-3f)
        assertTrue(s.calibrate(0.201f) < 0.38f)
        // 纯语义得分 ≥ 0.28 的余弦门槛约 0.1925
        assertTrue(s.calibrate(0.1925f) * s.semanticWeight >= 0.28f)
        assertTrue(s.calibrate(0.192f) * s.semanticWeight < 0.28f)
        // 退化区间不除零
        val flat = SemanticScoring(cosFloor = 0.2f, cosCeil = 0.2f, semanticWeight = 0.85f)
        assertEquals(0f, flat.calibrate(0.1f))
        assertEquals(1f, flat.calibrate(0.3f))
    }
}
