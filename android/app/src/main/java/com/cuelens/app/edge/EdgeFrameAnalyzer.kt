package com.cuelens.app.edge

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.cuelens.app.edge.vision.EdgeVisionModelRouter
import com.cuelens.app.edge.vision.RgbTensorPreprocessor
import com.cuelens.app.edge.vision.ShotPrediction
import com.cuelens.app.edge.vision.VisionPrediction
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 端侧实时图像质量与景别分析器。
 *
 * 直接对 CameraX YUV_420_888 的 Y（亮度）平面进行步长下采样，
 * 计算拉普拉斯梯度方差（清晰度）、直方图暴露（曝光）、帧间网格 SAD（稳定性）
 * 以及中心/边缘高频比，单帧耗时通常在 2~10ms 内。
 *
 * 景别 / 美学推断采用可插拔后端：
 *  - 传入 [visionRouter] 且其自研 ONNX INT8 模型可用时，额外从 YUV 三平面采样 3×48×48 RGB
 *    运行自研 CNN（景别 3 类 + 美学 0..100），`engineTag` 如实标注模型来源与版本；
 *  - 未传入或 ONNX 不可用 / 单帧推理异常时，自动回退到现有 EdgeINT8-MLP 手工权重网络 + 启发式规则，
 *    `engineTag` 如实标注回退标签，其余指标计算路径完全不变。
 */
class EdgeFrameAnalyzer(
    private val onMetricsUpdated: (FrameMetrics) -> Unit,
    private val visionRouter: EdgeVisionModelRouter? = null
) : ImageAnalysis.Analyzer, EdgeVisionBackend {

    override val backendTag: String
        get() = visionRouter?.engineTag ?: FrameMetrics.ENGINE_INT8_V2

    private var previousSample: ByteArray? = null
    private var lastEmitTimeMs: Long = 0L

    override fun analyze(image: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            // 每 250ms 采样一次，兼顾流畅度与手机端省电
            if (now - lastEmitTimeMs < 250L) {
                return
            }
            lastEmitTimeMs = now

            val yPlane = image.planes.firstOrNull() ?: return
            val buffer = yPlane.buffer
            val rowStride = yPlane.rowStride
            val width = image.width
            val height = image.height
            if (width <= 8 || height <= 8) return

            // 按固定 32x24 网格从 Y 平面安全采样，避免复制整帧百万字节；
            // 按 ImageInfo.rotationDegrees 把采样网格摆正到显示方向，使构图观察的上下左右与取景预览一致
            val rotation = normalizeRotationDegrees(image.imageInfo.rotationDegrees)
            val displaySize = displaySizeForRotation(width, height, rotation)
            val sampleW = SAMPLE_W
            val sampleH = SAMPLE_H
            val sampled = ByteArray(sampleW * sampleH)
            val srcCoord = IntArray(2)
            val bufferLimit = buffer.limit()

            for (sy in 0 until sampleH) {
                val v = (sy + 0.5f) / sampleH
                for (sx in 0 until sampleW) {
                    val u = (sx + 0.5f) / sampleW
                    mapDisplayToSource(u, v, width, height, rotation, srcCoord)
                    val rowOffset = srcCoord[1] * rowStride
                    val idx = rowOffset + srcCoord[0]
                    sampled[sy * sampleW + sx] = if (idx in 0 until bufferLimit) buffer.get(idx) else 0
                }
            }

            val displayAspect = displaySize.first.toFloat() / displaySize.second.coerceAtLeast(1).toFloat()
            val onnxPrediction = predictWithOnnx(image, width, height, rotation)
            val output = analyzeLumaWithAspect(sampled, sampleW, sampleH, previousSample, displayAspect, onnxPrediction)
            previousSample = output.currentSample
            // 色偏倾向来自 YUV 色度平面（亮度平面不含色度信息），与分析结果合并后上报
            val colorCast = sampleColorCastBias(image)
            onMetricsUpdated(if (colorCast == null) output.metrics else output.metrics.copy(colorCastBias = colorCast))
        } finally {
            image.close()
        }
    }

    /**
     * 自研 ONNX 后端推理：从 YUV 三平面采样 3×48×48 RGB 张量并运行景别 + 美学模型。
     * 未启用 / 采样失败 / 推理异常时返回 null（推理异常会由路由器自动降级为回退标签），不影响主链路。
     */
    private fun predictWithOnnx(image: ImageProxy, width: Int, height: Int, rotation: Int): VisionPrediction? {
        val router = visionRouter ?: return null
        if (!router.isOnnxActive || image.planes.size < 3) return null
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val chw = runCatching {
            RgbTensorPreprocessor.sampleYuv420ToChw(
                y = yPlane.buffer,
                u = uPlane.buffer,
                v = vPlane.buffer,
                yRowStride = yPlane.rowStride,
                yPixelStride = yPlane.pixelStride,
                uRowStride = uPlane.rowStride,
                uPixelStride = uPlane.pixelStride,
                vRowStride = vPlane.rowStride,
                vPixelStride = vPlane.pixelStride,
                width = width,
                height = height,
                rotationDegrees = rotation
            )
        }.getOrNull() ?: return null
        return router.predict(chw)
    }

    /**
     * 对 YUV_420_888 的 Cb / Cr 平面做稀疏采样，估计画面整体色偏：
     * 正值偏暖（Cr 高 / Cb 低，典型钨丝灯），负值偏冷（Cb 高 / Cr 低，典型阴天 / 荧光）。
     * 采样尊重 rowStride / pixelStride，半平面（NV21）交错布局亦可正确读取；失败返回 null。
     */
    fun sampleColorCastBias(image: ImageProxy): Float? {
        return runCatching {
            if (image.planes.size < 3) return null
            val cbPlane = image.planes[1]
            val crPlane = image.planes[2]
            val chromaW = (image.width / 2).coerceAtLeast(1)
            val chromaH = (image.height / 2).coerceAtLeast(1)
            var cbSum = 0L
            var crSum = 0L
            var count = 0
            var cy = 0
            while (cy < chromaH) {
                var cx = 0
                while (cx < chromaW) {
                    val cb = readChromaSample(cbPlane, cx, cy)
                    val cr = readChromaSample(crPlane, cx, cy)
                    if (cb != null && cr != null) {
                        cbSum += cb
                        crSum += cr
                        count++
                    }
                    cx += CHROMA_STEP
                }
                cy += CHROMA_STEP
            }
            if (count < 8) {
                null
            } else {
                val cbAvg = cbSum.toFloat() / count
                val crAvg = crSum.toFloat() / count
                // BT.601 中性值为 128；分别归一化后取 (暖 - 冷) / 2，约落在 -1..1
                ((((crAvg - 128f) / 112f) - ((cbAvg - 128f) / 112f)) / 2f).coerceIn(-1f, 1f)
            }
        }.getOrNull()
    }

    private fun readChromaSample(plane: ImageProxy.PlaneProxy, x: Int, y: Int): Int? {
        val buffer = plane.buffer
        val index = y * plane.rowStride + x * plane.pixelStride
        if (index < 0 || index >= buffer.remaining()) return null
        return buffer.get(index).toInt() and 0xFF
    }

    override fun analyzeLuma(
        lumaData: ByteArray,
        width: Int,
        height: Int,
        previousSample: ByteArray?
    ): EdgeAnalysisOutput = analyzeLumaWithAspect(
        lumaData = lumaData,
        width = width,
        height = height,
        previousSample = previousSample,
        frameAspectRatio = width.toFloat() / height.coerceAtLeast(1).toFloat()
    )

    private fun analyzeLumaWithAspect(
        lumaData: ByteArray,
        width: Int,
        height: Int,
        previousSample: ByteArray?,
        frameAspectRatio: Float,
        onnxPrediction: VisionPrediction? = null
    ): EdgeAnalysisOutput {
        val startNs = System.nanoTime()
        val metrics = extractMetricsFromLuma(
            lumaData = lumaData,
            width = width,
            height = height,
            previousLuma = previousSample,
            engineTag = backendTag,
            frameAspectRatio = frameAspectRatio,
            onnxShot = onnxPrediction?.shot,
            onnxAestheticScore = onnxPrediction?.aesthetic?.score,
            onnxModelTag = onnxPrediction?.modelTag
        )
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000f)
        return EdgeAnalysisOutput(
            metrics = metrics.copy(inferenceTimeMs = (elapsedMs * 10f).roundToInt() / 10f),
            currentSample = lumaData.copyOf()
        )
    }

    companion object {
        const val SAMPLE_W = 32
        const val SAMPLE_H = 24
        /** 色度平面采样步长（像素）：1080p 色度平面 960x540，步长 12 约 80 个采样点，耗时 <1ms。 */
        const val CHROMA_STEP = 12

        /** 把旋转角归一化到 0 / 90 / 180 / 270（45° 就近取整，CameraX 实际只会返回 0/90/180/270）。 */
        fun normalizeRotationDegrees(rotationDegrees: Int): Int {
            val r = ((rotationDegrees % 360) + 360) % 360
            return when {
                r < 45 || r >= 315 -> 0
                r < 135 -> 90
                r < 225 -> 180
                else -> 270
            }
        }

        /** 按顺时针摆正旋转角换算显示方向尺寸：旋转 90 / 270 时宽高互换。 */
        fun displaySizeForRotation(width: Int, height: Int, rotationDegrees: Int): Pair<Int, Int> {
            val rot = normalizeRotationDegrees(rotationDegrees)
            return if (rot == 90 || rot == 270) height to width else width to height
        }

        /**
         * 把摆正后的显示归一化坐标 (u, v) 映射回源 Y 平面像素坐标，写入 out[0] = sx、out[1] = sy。
         * rotationDegrees 为把源画面顺时针旋转到显示方向所需的角度（与 CameraX ImageInfo.rotationDegrees 一致）。
         */
        fun mapDisplayToSource(
            u: Float,
            v: Float,
            srcW: Int,
            srcH: Int,
            rotationDegrees: Int,
            out: IntArray
        ) {
            val rot = normalizeRotationDegrees(rotationDegrees)
            val sx: Int
            val sy: Int
            when (rot) {
                90 -> {
                    // 源顺时针转 90°：显示 (X, Y) 来自源 (Y, srcH - 1 - X)
                    sx = (v * srcW).toInt().coerceIn(0, srcW - 1)
                    sy = (srcH - 1 - (u * srcH).toInt().coerceIn(0, srcH - 1)).coerceIn(0, srcH - 1)
                }
                180 -> {
                    sx = (srcW - 1 - (u * srcW).toInt().coerceIn(0, srcW - 1)).coerceIn(0, srcW - 1)
                    sy = (srcH - 1 - (v * srcH).toInt().coerceIn(0, srcH - 1)).coerceIn(0, srcH - 1)
                }
                270 -> {
                    // 源顺时针转 270°（逆时针 90°）：显示 (X, Y) 来自源 (srcW - 1 - Y, X)
                    sx = (srcW - 1 - (v * srcW).toInt().coerceIn(0, srcW - 1)).coerceIn(0, srcW - 1)
                    sy = (u * srcH).toInt().coerceIn(0, srcH - 1)
                }
                else -> {
                    sx = (u * srcW).toInt().coerceIn(0, srcW - 1)
                    sy = (v * srcH).toInt().coerceIn(0, srcH - 1)
                }
            }
            out[0] = sx
            out[1] = sy
        }

        /**
         * 纯 Kotlin 实现的端侧亮度矩阵指标提取函数，可直接用于 JVM 单元测试。
         *
         * @param frameAspectRatio 画面摆正后的显示宽高比（宽/高），仅用于构图观察；<=0 时退化为网格宽高比
         * @param onnxShot 自研 ONNX 景别模型的预测（null 时走现有手工权重 INT8 MLP + 启发式规则）；
         *                 无论是否传入，帧间 SAD 触发的转场判定（meanSadFlow >= 0.92）仍然优先生效。
         * @param onnxAestheticScore 自研 ONNX 美学模型给出的 0..100 美观分（null 表示本帧无美学模型结果）
         * @param onnxModelTag 自研 ONNX 模型来源与版本标签（同时写入 engineTag 以便 UI / 透明度面板如实标注）
         */
        fun extractMetricsFromLuma(
            lumaData: ByteArray,
            width: Int,
            height: Int,
            previousLuma: ByteArray? = null,
            engineTag: String = FrameMetrics.ENGINE_INT8_V2,
            colorCastBias: Float? = null,
            frameAspectRatio: Float = -1f,
            onnxShot: ShotPrediction? = null,
            onnxAestheticScore: Int? = null,
            onnxModelTag: String? = null
        ): FrameMetrics {
            if (width < 4 || height < 4 || lumaData.size < width * height) {
                return FrameMetrics.empty()
            }

            val total = width * height
            var sumLuma = 0L
            var clippedCount = 0
            var overexposedCount = 0
            val histBins = IntArray(16)

            for (i in 0 until total) {
                val v = lumaData[i].toInt() and 0xFF
                sumLuma += v
                histBins[(v shr 4).coerceIn(0, 15)]++
                if (v >= 240) overexposedCount++
                if (v < 18 || v > 242) {
                    clippedCount++
                }
            }

            val maxBin = (histBins.maxOrNull() ?: 1).coerceAtLeast(1)
            val normHistogram = histBins.map { (it.toFloat() / maxBin.toFloat()).coerceIn(0f, 1f) }
            val overexposedRatio = (overexposedCount.toFloat() / total).coerceIn(0f, 1f)

            val meanLuma = sumLuma.toFloat() / total
            val clippedRatio = clippedCount.toFloat() / total
            // 理想平均亮度约在 115~135，偏离越远或极端过/欠曝越多则曝光得分越低
            val brightnessPenalty = abs(meanLuma - 125f) * 0.65f
            val clipPenalty = clippedRatio * 85f
            val exposureScore = (100f - brightnessPenalty - clipPenalty).roundToInt().coerceIn(5, 100)

            // 离散拉普拉斯算子能量与中心/周边对比（供 INT8 MLP 特征输入）
            var lapSum = 0.0
            var lapSqSum = 0.0
            var centerGradSum = 0.0
            var borderGradSum = 0.0
            var centerLumaSum = 0L
            var borderLumaSum = 0L
            var innerCount = 0
            var centerCount = 0
            var borderCount = 0

            val cLeft = width / 4
            val cRight = (width * 3) / 4
            val cTop = height / 4
            val cBottom = (height * 3) / 4
            val tX1 = width / 3
            val tX2 = (width * 2) / 3
            val tY1 = height / 3
            val tY2 = (height * 2) / 3
            var thirdsGradSum = 0.0
            var thirdsCount = 0
            var horizGradSum = 0.0
            var vertGradSum = 0.0
            var minLuma = 255
            var maxLuma = 0

            for (y in 1 until height - 1) {
                val row = y * width
                for (x in 1 until width - 1) {
                    val c = lumaData[row + x].toInt() and 0xFF
                    if (c < minLuma) minLuma = c
                    if (c > maxLuma) maxLuma = c
                    val up = lumaData[(y - 1) * width + x].toInt() and 0xFF
                    val down = lumaData[(y + 1) * width + x].toInt() and 0xFF
                    val left = lumaData[row + x - 1].toInt() and 0xFF
                    val right = lumaData[row + x + 1].toInt() and 0xFF

                    val lap = abs(4 * c - up - down - left - right).toDouble()
                    lapSum += lap
                    lapSqSum += lap * lap
                    innerCount++

                    val gx = abs(right - left)
                    val gy = abs(down - up)
                    val grad = (gx + gy).toDouble()
                    horizGradSum += gx
                    vertGradSum += gy
                    if (abs(x - tX1) <= 2 || abs(x - tX2) <= 2 || abs(y - tY1) <= 2 || abs(y - tY2) <= 2) {
                        thirdsGradSum += grad
                        thirdsCount++
                    }
                    if (x in cLeft..cRight && y in cTop..cBottom) {
                        centerGradSum += grad
                        centerLumaSum += c
                        centerCount++
                    } else {
                        borderGradSum += grad
                        borderLumaSum += c
                        borderCount++
                    }
                }
            }

            val meanLap = if (innerCount > 0) lapSum / innerCount else 0.0
            val lapVar = if (innerCount > 0) (lapSqSum / innerCount) - (meanLap * meanLap) else 0.0
            val lapStd = kotlin.math.sqrt(lapVar.coerceAtLeast(0.0))
            // 经验归一化：平滑低噪画面拉普拉斯标准差较低，纹理丰富画面较高
            val sharpnessScore = ((meanLap * 1.45) + (lapStd * 0.7))
                .roundToInt()
                .coerceIn(5, 100)

            // 帧间 SAD 评估运镜稳定性与运动强度
            var meanSadFlow = 0f
            val stabilityScore = if (previousLuma != null && previousLuma.size >= total) {
                var sad = 0L
                for (i in 0 until total) {
                    val a = lumaData[i].toInt() and 0xFF
                    val b = previousLuma[i].toInt() and 0xFF
                    sad += abs(a - b)
                }
                val meanSad = sad.toFloat() / total
                meanSadFlow = (meanSad / 24f).coerceIn(0f, 1.8f)
                (100f - meanSad * 2.2f).roundToInt().coerceIn(5, 100)
            } else {
                86
            }

            // 端侧 INT8 量化 6 类景别 MLP 推理
            val avgCenterGrad = if (centerCount > 0) centerGradSum / centerCount else 0.0
            val avgBorderGrad = if (borderCount > 0) borderGradSum / borderCount else 0.0
            val avgCenterLuma = if (centerCount > 0) centerLumaSum.toFloat() / centerCount else meanLuma
            val avgBorderLuma = if (borderCount > 0) borderLumaSum.toFloat() / borderCount else meanLuma
            val ratio = if (avgBorderGrad > 1.0) avgCenterGrad / avgBorderGrad else 1.5
            val avgThirdsGrad = if (thirdsCount > 0) thirdsGradSum / thirdsCount else avgCenterGrad
            val hvRatio = if (vertGradSum > 1.0) horizGradSum / vertGradSum else 1.0
            val contrastSpan = (maxLuma - minLuma).coerceAtLeast(0) / 255f

            val (mlpShotType, _) = Int8EdgeShotNet.classifyShot6(
                Int8EdgeShotNet.ShotFeaturesV2(
                    meanLumaNorm = meanLuma / 255f,
                    clippedRatio = clippedRatio,
                    meanLapNorm = (meanLap / 36.0).toFloat(),
                    lapStdNorm = (lapStd / 28.0).toFloat(),
                    centerGradNorm = (avgCenterGrad / 36.0).toFloat(),
                    borderGradNorm = (avgBorderGrad / 36.0).toFloat(),
                    centerBorderRatioNorm = (ratio / 1.8).toFloat(),
                    centerEdgeDiffNorm = abs(avgCenterLuma - avgBorderLuma) / 128f,
                    thirdsEnergyNorm = (avgThirdsGrad / 34.0).toFloat(),
                    motionFlowNorm = meanSadFlow,
                    horizVertRatioNorm = hvRatio.toFloat().coerceIn(0.2f, 2.0f),
                    contrastSpanNorm = contrastSpan
                )
            )
            // 景别判定优先级：时间维转场（帧间 SAD）> 自研 ONNX 模型 > 极端高对比场景边界约束 > 手工权重 MLP
            val inferredShotType = when {
                meanSadFlow >= 0.92f -> ShotType.TRANSITION
                onnxShot != null -> onnxShot.shotType
                ratio >= 1.85 -> ShotType.CLOSE_UP
                ratio <= 0.92 && meanLap >= 16.0 -> ShotType.WIDE
                else -> mlpShotType
            }

            return FrameMetrics(
                sharpnessScore = sharpnessScore,
                exposureScore = exposureScore,
                stabilityScore = stabilityScore,
                inferredShotType = inferredShotType,
                inferenceTimeMs = 0f,
                engineTag = if (onnxShot != null && onnxModelTag != null) onnxModelTag else engineTag,
                lumaHistogram = normHistogram,
                overexposedRatio = overexposedRatio,
                meanLuma = meanLuma.roundToInt(),
                colorCastBias = colorCastBias,
                // 复用同一亮度采样网格的轻量构图观察（O(采样格数)，无排序 / 无额外像素读取）
                composition = CompositionSampler.observe(
                    lumaData = lumaData,
                    width = width,
                    height = height,
                    frameAspectRatio = frameAspectRatio
                ),
                aestheticScore = onnxAestheticScore,
                shotConfidence = onnxShot?.confidence
            )
        }
    }
}
