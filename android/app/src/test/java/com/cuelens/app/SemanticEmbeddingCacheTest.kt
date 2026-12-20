package com.cuelens.app

import com.cuelens.app.edge.semantic.SemanticEmbeddingCache
import com.cuelens.app.edge.semantic.SemanticVectorMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 纯 Kotlin 本地语义向量缓存（TSV + 原子写 + 指纹/模型版本校验 + 损坏容忍 + 容量淘汰）的 JVM 单测。
 */
class SemanticEmbeddingCacheTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    private fun assertVecEquals(expected: FloatArray, actual: FloatArray?, eps: Float = 2e-5f) {
        assertNotNull("向量不应为 null", actual)
        assertEquals(expected.size, actual!!.size)
        for (i in expected.indices) {
            assertTrue("第 $i 维：期望 ${expected[i]}，实际 ${actual[i]}", kotlin.math.abs(expected[i] - actual[i]) <= eps)
        }
    }

    @Test
    fun `put get flush and reload persists records across instances`() {
        val dir = tempDir("semcache_persist")
        val file = File(dir, "semantic_embeddings.tsv")
        val cache = SemanticEmbeddingCache(file)
        val v1 = floatArrayOf(0.6f, 0.8f, 0f)
        val v2 = floatArrayOf(0f, 0f, -1f)
        assertTrue(cache.put(1L, "fp_a", "m1", v1, updatedAt = 100L))
        assertTrue(cache.put(2L, "fp_b", "m1", v2, updatedAt = 200L))
        assertTrue(cache.isDirty)
        assertTrue(cache.flush())
        assertFalse(cache.isDirty)
        assertFalse("无改动时 flush 返回 false", cache.flush())
        assertTrue(file.isFile)
        assertFalse("原子写不应残留 .tmp", File(dir, "semantic_embeddings.tsv.tmp").exists())

        // 新实例（模拟应用重启）从磁盘恢复
        val reloaded = SemanticEmbeddingCache(file)
        assertEquals(2, reloaded.size())
        assertVecEquals(v1, reloaded.get(1L, "fp_a", "m1"))
        assertVecEquals(v2, reloaded.get(2L, "fp_b", "m1"))
        assertEquals(0, reloaded.skippedMalformedLines)
        // 返回副本：外部修改不影响缓存
        val got = reloaded.get(1L, "fp_a", "m1")!!
        got[0] = 99f
        assertVecEquals(v1, reloaded.get(1L, "fp_a", "m1"))
    }

    @Test
    fun `get requires matching source fingerprint and model id`() {
        val dir = tempDir("semcache_keys")
        val cache = SemanticEmbeddingCache(File(dir, "c.tsv"))
        val v = floatArrayOf(0.3f, 0.4f)
        assertTrue(cache.put(7L, "fp_old", "model_v1", v))
        assertNotNull(cache.get(7L, "fp_old", "model_v1"))
        assertNull("原片指纹变化后旧向量失效", cache.get(7L, "fp_new", "model_v1"))
        assertNull("模型版本变化后旧向量失效", cache.get(7L, "fp_old", "model_v2"))
        assertNull(cache.get(999L, "fp_old", "model_v1"))
        // 同 clipId 覆盖更新
        val v2 = floatArrayOf(0.8f, 0.6f)
        assertTrue(cache.put(7L, "fp_new", "model_v2", v2, updatedAt = 5L))
        assertEquals(1, cache.size())
        assertVecEquals(v2, cache.get(7L, "fp_new", "model_v2"))
        assertNull(cache.get(7L, "fp_old", "model_v1"))
        val rec = cache.getRecord(7L)!!
        assertEquals("fp_new", rec.sourceKey)
        assertEquals("model_v2", rec.modelId)
        assertEquals(2, rec.embedding.size)
        assertEquals(5L, rec.updatedAt)
    }

    @Test
    fun `put rejects unusable vectors and malformed keys`() {
        val dir = tempDir("semcache_reject")
        val cache = SemanticEmbeddingCache(File(dir, "c.tsv"))
        assertFalse(cache.put(1L, "fp", "m", FloatArray(0)))
        assertFalse(cache.put(1L, "fp", "m", floatArrayOf(0f, 0f)))
        assertFalse(cache.put(1L, "fp", "m", floatArrayOf(1f, Float.NaN)))
        assertFalse(cache.put(1L, "fp", "m", floatArrayOf(1f, Float.POSITIVE_INFINITY)))
        assertFalse(cache.put(1L, "", "m", floatArrayOf(1f)))
        assertFalse(cache.put(1L, "fp", "mo\tdel", floatArrayOf(1f)))
        assertFalse(cache.put(1L, "fp\nx", "m", floatArrayOf(1f)))
        assertEquals(0, cache.size())
        assertFalse(cache.isDirty)
    }

    @Test
    fun `corrupt and unknown version files are tolerated without throwing`() {
        val dir = tempDir("semcache_corrupt")
        val file = File(dir, "c.tsv")
        file.writeText(
            buildString {
                appendLine("#cuelens-semantic-cache\tv1")
                appendLine("1\tfp1\tm1\t3\t0.60000,0.80000,0.00000\t10")
                appendLine("this is not a valid line")
                appendLine("2\tfp2\tm1\t3\t0.1,0.2\t11") // 维度不符
                appendLine("3\tfp3\tm1\t2\tNaN,1.0\t12") // 非有限值
                appendLine("4\tfp4\tm1\t2\t0.00000,0.00000\t13") // 零向量
                appendLine("5\tfp5\tm1\t2\t1.0,0.0,0.0\t14") // 多于声明维度
                appendLine("6\t\tm1\t2\t1.0,0.0\t15") // 空 sourceKey
                appendLine("7\tfp7\tm1\t2\t0.0,1.00000\t16")
                appendLine("8\tfp8\tm1\t2\t0.70711,0.70711\tnotanumber")
            }
        )
        val cache = SemanticEmbeddingCache(file)
        assertEquals(2, cache.size())
        assertNotNull(cache.get(1L, "fp1", "m1"))
        assertNotNull(cache.get(7L, "fp7", "m1"))
        assertNull(cache.get(2L, "fp2", "m1"))
        assertEquals(7, cache.skippedMalformedLines)

        // 未知版本头：全部行忽略，不抛异常、不覆盖原文件
        val other = File(dir, "v99.tsv")
        other.writeText("#cuelens-semantic-cache\tv99\n1\tfp1\tm1\t2\t0.6,0.8\t1\n")
        val c99 = SemanticEmbeddingCache(other)
        assertEquals(0, c99.size())
        assertEquals(1, c99.skippedMalformedLines)
        assertFalse(c99.isDirty)
        assertEquals("#cuelens-semantic-cache\tv99\n1\tfp1\tm1\t2\t0.6,0.8\t1\n", other.readText())
    }

    @Test
    fun `prune evicts oldest entries beyond max capacity`() {
        val dir = tempDir("semcache_prune")
        val cache = SemanticEmbeddingCache(File(dir, "c.tsv"), maxEntries = 3)
        cache.put(1L, "fp", "m", floatArrayOf(1f, 0f), updatedAt = 10L)
        cache.put(2L, "fp", "m", floatArrayOf(0f, 1f), updatedAt = 30L)
        cache.put(3L, "fp", "m", floatArrayOf(1f, 1f), updatedAt = 20L)
        cache.put(4L, "fp", "m", floatArrayOf(2f, 1f), updatedAt = 40L)
        assertEquals(3, cache.size())
        assertNull("最旧的 clipId=1 应被淘汰", cache.getRecord(1L))
        assertNotNull(cache.getRecord(2L))
        assertNotNull(cache.getRecord(3L))
        assertNotNull(cache.getRecord(4L))
        // 更新已有条目时间戳后，再插入时淘汰时间戳最旧者
        cache.put(3L, "fp2", "m", floatArrayOf(1f, 2f), updatedAt = 50L)
        cache.put(5L, "fp", "m", floatArrayOf(1f, 3f), updatedAt = 60L)
        assertEquals(3, cache.size())
        assertNotNull(cache.getRecord(3L))
        assertNull("clipId=2 时间戳 30 最旧，应被淘汰", cache.getRecord(2L))
        assertNotNull(cache.getRecord(5L))
    }

    @Test
    fun `remove clear and reload behave consistently`() {
        val dir = tempDir("semcache_ops")
        val file = File(dir, "c.tsv")
        val cache = SemanticEmbeddingCache(file)
        cache.put(1L, "fp", "m", floatArrayOf(1f, 0f), updatedAt = 1L)
        cache.put(2L, "fp", "m", floatArrayOf(0f, 1f), updatedAt = 2L)
        cache.put(3L, "fp", "m", floatArrayOf(1f, 1f), updatedAt = 3L)
        assertTrue(cache.flush())
        // 未落盘的删除在 reload 后恢复
        assertTrue(cache.remove(2L))
        assertEquals(2, cache.size())
        assertEquals(3, cache.reload())
        assertNotNull(cache.getRecord(2L))
        // clear + flush 后文件只剩表头
        cache.clear()
        assertEquals(0, cache.size())
        assertTrue(cache.flush())
        val after = SemanticEmbeddingCache(file)
        assertEquals(0, after.size())
        assertEquals(1, file.readLines().count { it.isNotBlank() })
        assertTrue(file.readText().startsWith(SemanticEmbeddingCache.HEADER))
        // 删除不存在的条目不置脏
        assertFalse(cache.remove(404L))
        assertFalse(cache.isDirty)
    }

    @Test
    fun `flush creates missing parent directories and handles 512 dimensional vectors`() {
        val dir = tempDir("semcache_mkdir")
        val nested = File(File(dir, "edge_semantic"), "semantic_embeddings.tsv")
        assertFalse(nested.exists())
        val cache = SemanticEmbeddingCache(nested)
        val vec = SemanticVectorMath.l2Normalize(FloatArray(512) { i -> ((i * 37) % 101 - 50).toFloat() })
        assertTrue(cache.put(42L, "fp_512", "mobileclip_s0_visionfp32_textint8_v1", vec, updatedAt = 123L))
        assertTrue(cache.flush())
        assertTrue(nested.isFile)
        val reloaded = SemanticEmbeddingCache(nested)
        assertEquals(1, reloaded.size())
        val back = reloaded.get(42L, "fp_512", "mobileclip_s0_visionfp32_textint8_v1")
        assertNotNull(back)
        assertEquals(512, back!!.size)
        for (i in vec.indices) assertTrue(kotlin.math.abs(vec[i] - back[i]) <= 2e-5f)
    }
}
