package com.cuelens.app.edge

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.vision.EdgeVisionModelRouter
import com.cuelens.app.edge.vision.RgbTensorPreprocessor
import com.cuelens.app.model.VisualSemanticProfile
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 端侧 24 维视觉语义嵌入与“无声空镜以文搜画”引擎（纯 Kotlin 离线运行）。
 *
 * 24 维嵌入向量结构：
 * - [0..5]  HSV 6 区间色调分布（红/橙暖食、金黄、草绿自然、青蓝晴空、深蓝夜色）
 * - [6..9]  明暗分位特征（暗部占比、均值亮度、高光占比、夜景指数）
 * - [10..13] 饱和度与色彩冷暖（高饱和占比、均值饱和、暖冷差、色彩丰富度）
 * - [14..17] 空间构图与纹理（中心/边缘梯度比、水平/垂直纹理比、三分法构图能量、景深反差）
 * - [18..21] 语义先验响应（人像肤色占比、顶部蓝天占比、中心暖食诱人度、局部高反差）
 * - [22..23] 极暗夜拍比率 & 霓虹/反光高光点比率
 */
object EdgeVisualSemanticEngine {

    const val EMBEDDING_DIM = 24

    /**
     * 从单帧 Bitmap 提取 24 维语义嵌入、标签与美学分。
     *
     * @param aestheticsRouter 可插拔视觉模型路由器；自研 ONNX 美学模型可用时以其 0..100 输出作为
     *   `aestheticScore`，并在 `aestheticEngineTag` 标注模型来源与版本；未传入或不可用时保持现有启发式公式。
     */
    fun extractVisualProfileFromBitmap(bitmap: Bitmap, aestheticsRouter: EdgeVisionModelRouter? = null): VisualSemanticProfile {
        val onnxAesthetic = predictAestheticWithOnnx(bitmap, aestheticsRouter)
        val targetW = 64
        val targetH = ((bitmap.height * targetW) / bitmap.width.coerceAtLeast(1)).coerceIn(36, 96)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        val pixels = IntArray(targetW * targetH)
        scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
        if (scaled !== bitmap) scaled.recycle()

        val hueBins = FloatArray(6)
        var darkCount = 0
        var brightCount = 0
        var highSatCount = 0
        var lumaSum = 0f
        var satSum = 0f
        var warmPixels = 0
        var coolPixels = 0
        var skinPixels = 0
        var skyTopPixels = 0
        var topPixels = 0
        var foodCenterWarmPixels = 0
        var centerPixels = 0
        var sparklePixels = 0

        val lumaGrid = FloatArray(targetW * targetH)
        val hsv = FloatArray(3)

        for (y in 0 until targetH) {
            for (x in 0 until targetW) {
                val c = pixels[y * targetW + x]
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                Color.RGBToHSV(r, g, b, hsv)
                val h = hsv[0] // 0..360
                val s = hsv[1] // 0..1
                val v = hsv[2] // 0..1

                val luma = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                lumaGrid[y * targetW + x] = luma
                lumaSum += luma
                satSum += s

                if (luma < 0.22f) darkCount++
                if (luma > 0.75f) brightCount++
                if (s > 0.48f) highSatCount++
                if (luma > 0.88f && s > 0.35f) sparklePixels++

                if (s > 0.16f && v > 0.15f) {
                    val bin = ((h / 60f).toInt()).coerceIn(0, 5)
                    hueBins[bin] += 1f
                }

                if (r > b + 24 && r > 90) warmPixels++
                if (b > r + 18 && b > 80) coolPixels++

                // YCbCr 皮肤色先验
                val cb = 128 - 0.168736f * r - 0.331264f * g + 0.5f * b
                val cr = 128 + 0.5f * r - 0.418688f * g - 0.081312f * b
                if (r > 75 && cb in 78f..126f && cr in 134f..172f) {
                    skinPixels++
                }

                if (y < targetH / 3) {
                    topPixels++
                    if (h in 185f..245f && s > 0.22f && v > 0.42f) {
                        skyTopPixels++
                    }
                }
                if (x in (targetW / 4)..(targetW * 3 / 4) && y in (targetH / 4)..(targetH * 3 / 4)) {
                    centerPixels++
                    if ((h <= 50f || h >= 335f) && s > 0.30f && v > 0.35f) {
                        foodCenterWarmPixels++
                    }
                }
            }
        }

        val total = (targetW * targetH).coerceAtLeast(1).toFloat()
        val meanLuma = lumaSum / total
        val meanSat = satSum / total
        val darkRatio = darkCount / total
        val brightRatio = brightCount / total
        val highSatRatio = highSatCount / total
        val nightIndex = (darkRatio * 1.4f + (1f - meanLuma) * 0.6f).coerceIn(0f, 1f)
        val warmCoolBalance = ((warmPixels - coolPixels) / total + 0.5f).coerceIn(0f, 1f)
        val colorfulness = (meanSat * 0.6f + highSatRatio * 0.4f).coerceIn(0f, 1f)

        var centerGrad = 0f
        var borderGrad = 0f
        var centerGradCount = 0
        var borderGradCount = 0
        var hGrad = 0f
        var vGrad = 0f
        var thirdsGrad = 0f
        var thirdsCount = 0
        val tx1 = targetW / 3
        val tx2 = targetW * 2 / 3
        val ty1 = targetH / 3
        val ty2 = targetH * 2 / 3

        for (y in 1 until targetH - 1) {
            for (x in 1 until targetW - 1) {
                val gx = abs(lumaGrid[y * targetW + x + 1] - lumaGrid[y * targetW + x - 1])
                val gy = abs(lumaGrid[(y + 1) * targetW + x] - lumaGrid[(y - 1) * targetW + x])
                val g = gx + gy
                hGrad += gx
                vGrad += gy
                if (abs(x - tx1) <= 2 || abs(x - tx2) <= 2 || abs(y - ty1) <= 2 || abs(y - ty2) <= 2) {
                    thirdsGrad += g
                    thirdsCount++
                }
                if (x in (targetW / 4)..(targetW * 3 / 4) && y in (targetH / 4)..(targetH * 3 / 4)) {
                    centerGrad += g
                    centerGradCount++
                } else {
                    borderGrad += g
                    borderGradCount++
                }
            }
        }

        val avgCenterG = centerGrad / centerGradCount.coerceAtLeast(1)
        val avgBorderG = borderGrad / borderGradCount.coerceAtLeast(1)
        val centerBorderRatio = (avgCenterG / avgBorderG.coerceAtLeast(0.01f) / 2.2f).coerceIn(0f, 1f)
        val hvRatio = (hGrad / vGrad.coerceAtLeast(0.01f) / 2f).coerceIn(0f, 1f)
        val thirdsNorm = (thirdsGrad / thirdsCount.coerceAtLeast(1) * 4.5f).coerceIn(0f, 1f)
        val bokehScore = ((avgCenterG - avgBorderG) * 4f + 0.3f).coerceIn(0f, 1f)

        val skinRatio = (skinPixels / total * 3.2f).coerceIn(0f, 1f)
        val skyRatio = (skyTopPixels / topPixels.coerceAtLeast(1).toFloat() * 2.2f).coerceIn(0f, 1f)
        val foodWarmRatio = (foodCenterWarmPixels / centerPixels.coerceAtLeast(1).toFloat() * 1.8f).coerceIn(0f, 1f)
        val sparkleRatio = (sparklePixels / total * 8f).coerceIn(0f, 1f)

        val rawVec = floatArrayOf(
            hueBins[0] / total * 3f,
            hueBins[1] / total * 3f,
            hueBins[2] / total * 3f,
            hueBins[3] / total * 3f,
            hueBins[4] / total * 3f,
            hueBins[5] / total * 3f,
            darkRatio,
            meanLuma,
            brightRatio,
            nightIndex,
            highSatRatio,
            meanSat,
            warmCoolBalance,
            colorfulness,
            centerBorderRatio,
            hvRatio,
            thirdsNorm,
            bokehScore,
            skinRatio,
            skyRatio,
            foodWarmRatio,
            (avgCenterG * 4f).coerceIn(0f, 1f),
            darkRatio,
            sparkleRatio
        )
        val normalized = l2Normalize(rawVec)

        val tags = buildList {
            if (foodWarmRatio > 0.35f || (hueBins[0] + hueBins[1]) / total > 0.25f) add("暖色画面")
            if (darkRatio > 0.42f && sparkleRatio > 0.16f) add("暗部点状高光")
            else if (darkRatio > 0.50f) add("暗调画面")
            if (skyRatio > 0.32f) add("上方偏蓝")
            if (hueBins[2] / total > 0.16f) add("绿色占比较高")
            if (skinRatio > 0.22f) add("暖色区域较多")
            if (centerBorderRatio > 0.58f) add("中心纹理突出")
            if (brightRatio > 0.28f && meanLuma > 0.58f) add("明亮画面")
            if (hueBins[0] / total > 0.14f && hueBins[1] / total > 0.14f && meanLuma < 0.65f) add("低亮度暖调")
        }.distinct().take(4)

        val aesthetic = (
            (1f - abs(meanLuma - 0.52f) * 1.3f).coerceIn(0.2f, 1f) * 35f +
                thirdsNorm * 28f +
                colorfulness * 20f +
                (avgCenterG * 3.5f).coerceIn(0.15f, 1f) * 17f
            ).roundToInt().coerceIn(25, 98)

        return VisualSemanticProfile(
            tags = tags,
            embedding = normalized,
            aestheticScore = onnxAesthetic?.first ?: aesthetic,
            aestheticEngineTag = onnxAesthetic?.second
        )
    }

    /**
     * 自研 ONNX 美学模型推理：Bitmap → 48×48 RGB（`Bitmap.createScaledBitmap` 双线性过滤）→ NCHW → 路由器。
     * 路由器未启用或推理失败返回 null（失败时路由器自身会降级并记录原因），调用方沿用启发式美学分。
     */
    private fun predictAestheticWithOnnx(bitmap: Bitmap, router: EdgeVisionModelRouter?): Pair<Int, String>? {
        if (router == null || !router.isOnnxActive) return null
        return runCatching {
            val size = RgbTensorPreprocessor.INPUT_SIZE
            val scaled = Bitmap.createScaledBitmap(bitmap, size, size, true)
            val pixels = IntArray(size * size)
            scaled.getPixels(pixels, 0, size, 0, 0, size, size)
            if (scaled !== bitmap) scaled.recycle()
            val chw = RgbTensorPreprocessor.chwFromArgbPixels(pixels, size, size)
            val prediction = router.predict(chw) ?: return null
            prediction.aesthetic.score to prediction.modelTag
        }.getOrNull()
    }

    fun analyzeClipVisuals(filePath: String, durationMs: Long, aestheticsRouter: EdgeVisionModelRouter? = null): VisualSemanticProfile? {
        val file = File(filePath)
        if (!file.exists() || file.length() == 0L) return null
        val retriever = MediaMetadataRetriever()
        val profiles = mutableListOf<VisualSemanticProfile>()
        try {
            retriever.setDataSource(file.absolutePath)
            val dur = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: durationMs)
                .coerceAtLeast(600L)
            val samplePoints = listOf(dur / 5L, dur / 2L, (dur * 4L) / 5L)
            for (tMs in samplePoints) {
                val bmp = retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                profiles.add(extractVisualProfileFromBitmap(bmp, aestheticsRouter))
                bmp.recycle()
            }
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { retriever.release() }
        }
        if (profiles.isEmpty()) return null

        val avgVec = FloatArray(EMBEDDING_DIM)
        profiles.forEach { p ->
            for (i in 0 until EMBEDDING_DIM) {
                avgVec[i] += p.embedding.getOrElse(i) { 0f }
            }
        }
        val mergedTags = profiles.flatMap { it.tags }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(4)
        val avgAesthetic = profiles.map { it.aestheticScore }.average().roundToInt()
        val tagsOfAesthetic = profiles.map { it.aestheticEngineTag }
        // 只有全部抽帧样本都来自同一自研 ONNX 模型时才标注模型标签，混合来源不冒充
        val aestheticTag = tagsOfAesthetic.firstOrNull()?.takeIf { it.isNotBlank() && tagsOfAesthetic.all { t -> t == it } }
        return VisualSemanticProfile(
            tags = mergedTags,
            embedding = l2Normalize(avgVec),
            aestheticScore = avgAesthetic,
            aestheticEngineTag = aestheticTag
        )
    }

    private val legacyTags = mapOf(
        "暖调美食" to "暖色画面",
        "夜景霓虹" to "暗部点状高光",
        "户外晴空" to "上方偏蓝",
        "自然绿植" to "绿色占比较高",
        "人像画面" to "暖色区域较多",
        "微距特写" to "中心纹理突出",
        "日落黄昏" to "低亮度暖调",
        "日常记录" to "",
        "暗调氛围" to "暗调画面",
        "明亮通透" to "明亮画面",
    )

    fun normalizedVisualTags(csv: String): List<String> = csv.split(',')
        .map { it.trim() }
        .map { legacyTags[it] ?: it }
        .filter { it.isNotEmpty() }
        .distinct()

    /**
     * 语义搜索打分（0..1+）：融合关键词文本匹配 + 标签匹配 + 24 维视觉向量余弦相似度。
     */
    fun scoreQueryMatch(query: String, clip: ClipEntity): Float {
        val q = query.trim().lowercase(Locale.getDefault())
        if (q.isEmpty()) return 1f

        var score = 0f
        if (clip.voiceNote.lowercase(Locale.getDefault()).contains(q)) score += 0.90f
        if (clip.subtitleDraft.lowercase(Locale.getDefault()).contains(q)) score += 0.75f
        if (normalizedVisualTags(clip.visualTags).any { it.lowercase(Locale.getDefault()).contains(q) }) score += 0.80f
        if (clip.locationHint.lowercase(Locale.getDefault()).contains(q)) score += 0.55f

        val clipVec = decodeEmbeddingCsv(clip.visualEmbedding)
        val protoVec = buildQueryPrototypeVector(q)
        if (clipVec.size == EMBEDDING_DIM && protoVec != null) {
            val sim = cosineSimilarity(clipVec, protoVec).coerceAtLeast(0f)
            score += sim * 0.75f
        }
        return score
    }

    fun buildQueryPrototypeVector(query: String): FloatArray? {
        val q = query.lowercase(Locale.getDefault())
        val v = FloatArray(EMBEDDING_DIM)
        var hit = false
        if (q.contains("咖啡") || q.contains("美食") || q.contains("吃") || q.contains("探店") || q.contains("甜品") || q.contains("奶茶")) {
            v[0] = 0.6f; v[1] = 0.7f; v[12] = 0.7f; v[14] = 0.6f; v[20] = 0.9f
            hit = true
        }
        if (q.contains("夜") || q.contains("霓虹") || q.contains("灯") || q.contains("酒吧") || q.contains("晚")) {
            v[4] = 0.4f; v[5] = 0.6f; v[6] = 0.9f; v[9] = 0.95f; v[22] = 0.8f; v[23] = 0.85f
            hit = true
        }
        if (q.contains("日落") || q.contains("黄昏") || q.contains("夕阳") || q.contains("橘")) {
            v[0] = 0.7f; v[1] = 0.9f; v[12] = 0.8f; v[19] = 0.4f
            hit = true
        }
        if (q.contains("天") || q.contains("海") || q.contains("户外") || q.contains("街") || q.contains("旅行")) {
            v[3] = 0.5f; v[4] = 0.7f; v[7] = 0.6f; v[8] = 0.6f; v[19] = 0.9f
            hit = true
        }
        if (q.contains("树") || q.contains("草") || q.contains("公园") || q.contains("校园") || q.contains("绿")) {
            v[2] = 0.9f; v[7] = 0.6f; v[11] = 0.6f
            hit = true
        }
        if (q.contains("人") || q.contains("笑") || q.contains("朋友") || q.contains("自拍") || q.contains("互动")) {
            v[14] = 0.5f; v[18] = 0.95f
            hit = true
        }
        if (q.contains("特写") || q.contains("细节") || q.contains("近景")) {
            v[14] = 0.9f; v[17] = 0.85f
            hit = true
        }
        return if (hit) l2Normalize(v) else null
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        val len = min(a.size, b.size)
        if (len == 0) return 0f
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in 0 until len) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na) * sqrt(nb)
        return if (denom > 1e-6f) (dot / denom).coerceIn(-1f, 1f) else 0f
    }

    fun encodeEmbeddingCsv(vec: FloatArray): String {
        return vec.joinToString(",") { String.format(Locale.US, "%.4f", it) }
    }

    fun decodeEmbeddingCsv(csv: String): FloatArray {
        if (csv.isBlank()) return FloatArray(0)
        val parts = csv.split(',')
        if (parts.size != EMBEDDING_DIM) return FloatArray(0)
        return FloatArray(EMBEDDING_DIM) { idx ->
            parts[idx].toFloatOrNull() ?: 0f
        }
    }

    private fun l2Normalize(v: FloatArray): FloatArray {
        var sq = 0f
        for (x in v) sq += x * x
        val norm = sqrt(sq).coerceAtLeast(1e-6f)
        return FloatArray(v.size) { i -> max(0f, v[i] / norm) }
    }
}
