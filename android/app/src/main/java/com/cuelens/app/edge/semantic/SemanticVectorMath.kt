package com.cuelens.app.edge.semantic

import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 端侧语义检索的纯 Kotlin 向量工具（不依赖 Android，可在 JVM 单测中直接验证）：
 * L2 归一化、余弦相似度、关键帧多向量平均池化、CSV 编解码与可用性校验。
 *
 * 约定：MobileCLIP-S0 原始输出未归一化且余弦量级偏小（桌面实测匹配对约 0.26、错误类约 0.11–0.17），
 * 进入索引与缓存前统一做 L2 归一化；零向量 / 含 NaN 或 Inf / 维度不符的向量一律视为不可用，不写入缓存。
 */
object SemanticVectorMath {

    const val DEFAULT_EPS = 1e-8f
    const val USABLE_MIN_NORM = 1e-6f

    fun l2Norm(v: FloatArray): Float {
        var sum = 0.0
        for (x in v) sum += x.toDouble() * x.toDouble()
        return sqrt(sum).toFloat()
    }

    /** L2 归一化；全零或含非法值时返回全零数组（由调用方用 [isUsable] 判定）。 */
    fun l2Normalize(v: FloatArray, eps: Float = DEFAULT_EPS): FloatArray {
        if (v.isEmpty()) return FloatArray(0)
        var sum = 0.0
        for (x in v) {
            if (!x.isFinite()) return FloatArray(v.size)
            sum += x.toDouble() * x.toDouble()
        }
        val norm = sqrt(sum)
        if (norm < eps) return FloatArray(v.size)
        val inv = (1.0 / norm).toFloat()
        return FloatArray(v.size) { i -> (v[i] * inv) }
    }

    /** 向量是否可用于检索/缓存：长度等于 [expectedDim]（<0 表示不限）、全部有限、范数大于阈值。 */
    fun isUsable(v: FloatArray?, expectedDim: Int = -1): Boolean {
        if (v == null || v.isEmpty()) return false
        if (expectedDim >= 0 && v.size != expectedDim) return false
        var sum = 0.0
        for (x in v) {
            if (!x.isFinite()) return false
            sum += x.toDouble() * x.toDouble()
        }
        return sqrt(sum) >= USABLE_MIN_NORM
    }

    fun dot(a: FloatArray, b: FloatArray): Float {
        val len = min(a.size, b.size)
        var s = 0.0
        for (i in 0 until len) s += a[i].toDouble() * b[i].toDouble()
        return s.toFloat()
    }

    /** 余弦相似度（-1..1）；任一向量为空或范数过小时返回 0，与现有 EdgeVisualSemanticEngine 语义一致。 */
    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        val len = min(a.size, b.size)
        if (len == 0) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in 0 until len) {
            val x = a[i]
            val y = b[i]
            if (!x.isFinite() || !y.isFinite()) return 0f
            dot += x.toDouble() * y.toDouble()
            na += x.toDouble() * x.toDouble()
            nb += y.toDouble() * y.toDouble()
        }
        val denom = sqrt(na) * sqrt(nb)
        if (denom <= 1e-6) return 0f
        return (dot / denom).coerceIn(-1.0, 1.0).toFloat()
    }

    /**
     * 多关键帧聚合：对每个可用帧先 L2 归一化，再逐维求平均后重新 L2 归一化（维度不同/非法的帧被忽略）。
     * 没有任何可用帧时返回 null。
     */
    fun meanNormalized(vectors: List<FloatArray>): FloatArray? {
        val usable = vectors.filter { isUsable(it) }
        if (usable.isEmpty()) return null
        val dim = usable.first().size
        val sameDim = usable.filter { it.size == dim }
        if (sameDim.isEmpty()) return null
        val acc = FloatArray(dim)
        for (v in sameDim) {
            val n = l2Normalize(v)
            for (i in 0 until dim) acc[i] += n[i]
        }
        val inv = 1f / sameDim.size
        for (i in 0 until dim) acc[i] *= inv
        val out = l2Normalize(acc)
        return if (isUsable(out, dim)) out else null
    }

    /** 逗号分隔向量编码（默认 5 位小数、Locale.US 小数点，便于跨设备缓存文件解析）。 */
    fun encodeCsv(v: FloatArray, decimals: Int = 5): String {
        val fmt = "%." + decimals.coerceIn(1, 9) + "f"
        return v.joinToString(",") { String.format(Locale.US, fmt, it) }
    }

    /** 解码 CSV 向量；空白、格式非法、含非有限值或维度不符（[expectedDim] >= 0 时）返回空数组。 */
    fun decodeCsv(csv: String, expectedDim: Int = -1): FloatArray {
        if (csv.isBlank()) return FloatArray(0)
        val parts = csv.split(',')
        if (expectedDim >= 0 && parts.size != expectedDim) return FloatArray(0)
        val out = FloatArray(parts.size) { i ->
            val v = parts[i].trim().toFloatOrNull() ?: return FloatArray(0)
            if (!v.isFinite()) return FloatArray(0)
            v
        }
        return out
    }

    /** 校验并返回 L2 归一化向量；不可用时返回 null。 */
    fun normalizeUsable(v: FloatArray?, expectedDim: Int = -1): FloatArray? {
        if (!isUsable(v, expectedDim)) return null
        val n = l2Normalize(v!!)
        return if (isUsable(n, expectedDim)) n else null
    }

    internal fun maxAbs(v: FloatArray): Float = v.fold(0f) { acc, x -> max(acc, kotlin.math.abs(x)) }
}
