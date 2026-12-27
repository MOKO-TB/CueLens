package com.cuelens.app.refcoach

import com.cuelens.app.matchcut.MatchCutEngine
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 参考大片 / 手绘草图纯 Kotlin 分析器（零 Android 依赖，JVM 可直接单测）。
 *
 * 复用 [MatchCutEngine.extractEdgeMask] 提取 3×3 Sobel 边缘线稿，并统计亮度均值/对比度/
 * 暖冷偏置/饱和度/量子化主色板，确定性映射到 CueLens 既有 [ColorLutPreset]。
 */
object ReferenceShotAnalyzer {
    const val ALIGNED_THRESHOLD = 78

    fun analyzeRgbPixels(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        sourceKind: ReferenceSourceKind,
        title: String = sourceKind.label
    ): ReferenceShotBlueprint {
        val total = width * height
        if (width < 3 || height < 3 || argbPixels.size < total) {
            val emptyColor = ReferenceColorProfile(
                meanLuma = 128f,
                contrastSpread = 0f,
                warmthBias = 0f,
                saturationIndex = 0f,
                paletteArgb = listOf(0xFF334155.toInt()),
                matchedLut = ColorLutPreset.ORIGINAL,
                evHint = "画面尺寸不足，保持自动曝光"
            )
            return ReferenceShotBlueprint(
                sourceKind = sourceKind,
                title = title,
                width = width.coerceAtLeast(1),
                height = height.coerceAtLeast(1),
                edgeMask = FloatArray(total.coerceAtLeast(1)),
                centroidX = 0.5f,
                centroidY = 0.5f,
                subjectBoundsNorm = floatArrayOf(0.25f, 0.25f, 0.75f, 0.75f),
                estimatedShotType = ShotType.MEDIUM,
                thirdsAnchorLabel = "画面中心",
                colorProfile = emptyColor
            )
        }

        val gray = IntArray(total)
        var sumLuma = 0.0
        var sumLumaSq = 0.0
        var sumWarmth = 0.0
        var sumSat = 0.0
        // 4×4×4 量化色桶统计主色板
        val buckets = IntArray(64)
        val bucketR = LongArray(64)
        val bucketG = LongArray(64)
        val bucketB = LongArray(64)

        for (i in 0 until total) {
            val p = argbPixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val luma = (0.299f * r + 0.587f * g + 0.114f * b).roundToInt().coerceIn(0, 255)
            gray[i] = luma
            sumLuma += luma
            sumLumaSq += luma.toDouble() * luma.toDouble()
            sumWarmth += (r - b) / 255.0

            val cMax = max(r, max(g, b))
            val cMin = min(r, min(g, b))
            val sat = if (cMax > 0) (cMax - cMin).toFloat() / cMax.toFloat() else 0f
            sumSat += sat

            val bIdx = ((r shr 6) shl 4) or ((g shr 6) shl 2) or (b shr 6)
            buckets[bIdx]++
            bucketR[bIdx] += r
            bucketG[bIdx] += g
            bucketB[bIdx] += b
        }

        val edgeThreshold = if (sourceKind == ReferenceSourceKind.HAND_SKETCH) 0.10f else 0.16f
        val edgeMask = MatchCutEngine.extractEdgeMask(gray, width, height, threshold = edgeThreshold)

        var sumW = 0f
        var sumX = 0f
        var sumY = 0f
        var minX = 1f
        var maxX = 0f
        var minY = 1f
        var maxY = 0f
        var activeCount = 0
        val denomW = (width - 1).coerceAtLeast(1).toFloat()
        val denomH = (height - 1).coerceAtLeast(1).toFloat()

        for (y in 0 until height) {
            val row = y * width
            val yn = y / denomH
            for (x in 0 until width) {
                val w = edgeMask[row + x]
                if (w > 0.08f) {
                    val xn = x / denomW
                    sumW += w
                    sumX += w * xn
                    sumY += w * yn
                    if (w > 0.28f) {
                        if (xn < minX) minX = xn
                        if (xn > maxX) maxX = xn
                        if (yn < minY) minY = yn
                        if (yn > maxY) maxY = yn
                    }
                    activeCount++
                }
            }
        }

        val cx = if (sumW > 0f) (sumX / sumW).coerceIn(0f, 1f) else 0.5f
        val cy = if (sumW > 0f) (sumY / sumW).coerceIn(0f, 1f) else 0.5f
        val bounds = if (maxX > minX && maxY > minY) {
            floatArrayOf(minX, minY, maxX, maxY)
        } else {
            floatArrayOf(0.25f, 0.25f, 0.75f, 0.75f)
        }

        val bboxArea = ((bounds[2] - bounds[0]) * (bounds[3] - bounds[1])).coerceIn(0f, 1f)
        val density = activeCount.toFloat() / total.toFloat()
        val estimatedShotType = when {
            bboxArea >= 0.42f || density >= 0.28f -> ShotType.CLOSE_UP
            bboxArea <= 0.16f && density <= 0.12f -> ShotType.WIDE
            else -> ShotType.MEDIUM
        }

        val meanLuma = (sumLuma / total).toFloat()
        val variance = ((sumLumaSq / total) - (meanLuma * meanLuma)).coerceAtLeast(0.0)
        val contrastSpread = sqrt(variance).toFloat()
        val warmthBias = (sumWarmth / total).toFloat().coerceIn(-1f, 1f)
        val saturationIndex = (sumSat / total).toFloat().coerceIn(0f, 1f)

        val palette = (0 until 64)
            .filter { buckets[it] > 0 }
            .sortedByDescending { buckets[it] }
            .take(5)
            .map { idx ->
                val c = buckets[idx].toLong().coerceAtLeast(1L)
                val r = (bucketR[idx] / c).toInt().coerceIn(0, 255)
                val g = (bucketG[idx] / c).toInt().coerceIn(0, 255)
                val b = (bucketB[idx] / c).toInt().coerceIn(0, 255)
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            .ifEmpty { listOf(0xFF334155.toInt()) }

        val matchedLut = if (sourceKind == ReferenceSourceKind.HAND_SKETCH) {
            ColorLutPreset.ORIGINAL
        } else {
            mapColorProfileToLut(meanLuma, contrastSpread, warmthBias, saturationIndex)
        }
        val evHint = when {
            sourceKind == ReferenceSourceKind.HAND_SKETCH -> "草图模式仅参考构图，曝光保持自动"
            meanLuma < 85f -> "偏暗调氛围，建议 EV -0.3 至 -0.7"
            meanLuma > 180f -> "偏明亮清透，建议 EV +0.3 并守住高光"
            else -> "中间调均衡，保持 EV 0.0 即可"
        }

        return ReferenceShotBlueprint(
            sourceKind = sourceKind,
            title = title,
            width = width,
            height = height,
            edgeMask = edgeMask,
            centroidX = cx,
            centroidY = cy,
            subjectBoundsNorm = bounds,
            estimatedShotType = estimatedShotType,
            thirdsAnchorLabel = nearestThirdsLabel(cx, cy),
            colorProfile = ReferenceColorProfile(
                meanLuma = meanLuma,
                contrastSpread = contrastSpread,
                warmthBias = warmthBias,
                saturationIndex = saturationIndex,
                paletteArgb = palette,
                matchedLut = matchedLut,
                evHint = evHint
            )
        )
    }

    fun mapColorProfileToLut(
        meanLuma: Float,
        contrastSpread: Float,
        warmthBias: Float,
        saturationIndex: Float
    ): ColorLutPreset = when {
        meanLuma < 92f && warmthBias < -0.04f -> ColorLutPreset.CYBER_NIGHT
        warmthBias >= 0.08f && meanLuma >= 85f -> ColorLutPreset.CAFE_WARM
        meanLuma >= 158f && saturationIndex <= 0.36f -> ColorLutPreset.CLEAN_PORTRAIT
        contrastSpread >= 54f -> ColorLutPreset.FILM_DAILY
        else -> ColorLutPreset.ORIGINAL
    }

    fun nearestThirdsLabel(x: Float, y: Float): String {
        val anchors = listOf(
            Triple("左上三分点", 1f / 3f, 1f / 3f),
            Triple("右上三分点", 2f / 3f, 1f / 3f),
            Triple("左下三分点", 1f / 3f, 2f / 3f),
            Triple("右下三分点", 2f / 3f, 2f / 3f),
            Triple("画面中心", 0.5f, 0.5f)
        )
        return anchors.minByOrNull { hypot(x - it.second, y - it.third) }?.first ?: "画面中心"
    }

    /**
     * 计算实时取景指标与参考蓝图的贴合度（质心偏移 75% + 景别一致 25%）。
     */
    fun evaluateLiveAlignment(
        blueprint: ReferenceShotBlueprint,
        liveMetrics: FrameMetrics
    ): ReferenceAlignmentResult {
        val comp = liveMetrics.composition
        val curX = comp?.subjectCenterX ?: 0.5f
        val curY = comp?.subjectCenterY ?: 0.5f
        val dx = blueprint.centroidX - curX
        val dy = blueprint.centroidY - curY
        val dist = hypot(dx, dy)

        val posScore = (1f - dist / 0.45f).coerceIn(0f, 1f) * 100f
        val shotMatched = liveMetrics.inferredShotType == blueprint.estimatedShotType
        val shotScore = when {
            shotMatched -> 100f
            isAdjacentShot(liveMetrics.inferredShotType, blueprint.estimatedShotType) -> 60f
            else -> 25f
        }
        val finalScore = (posScore * 0.75f + shotScore * 0.25f).roundToInt().coerceIn(0, 100)
        val aligned = finalScore >= ALIGNED_THRESHOLD

        val parts = mutableListOf<String>()
        if (abs(dx) >= 0.08f) parts += if (dx > 0f) "主体右移" else "主体左移"
        if (abs(dy) >= 0.08f) parts += if (dy > 0f) "镜头略上抬" else "镜头略下压"
        if (!shotMatched) {
            parts += when (blueprint.estimatedShotType) {
                ShotType.CLOSE_UP -> "靠近一点拍${blueprint.estimatedShotType.label}"
                ShotType.WIDE -> "退后几步拍${blueprint.estimatedShotType.label}"
                else -> "调整至${blueprint.estimatedShotType.label}"
            }
        }
        val guidance = when {
            aligned && parts.isEmpty() -> "构图高度贴合参考，稳住直接开拍"
            parts.isEmpty() -> "接近参考构图，微调即可"
            else -> parts.joinToString(" · ")
        }

        return ReferenceAlignmentResult(
            matchScore = finalScore,
            dxNorm = dx,
            dyNorm = dy,
            shotTypeMatched = shotMatched,
            guidanceText = guidance,
            isAligned = aligned
        )
    }

    private fun isAdjacentShot(a: ShotType, b: ShotType): Boolean {
        val order = mapOf(ShotType.WIDE to 0, ShotType.MEDIUM to 1, ShotType.CLOSE_UP to 2)
        val ia = order[a] ?: return false
        val ib = order[b] ?: return false
        return abs(ia - ib) == 1
    }
}
