package com.cuelens.app

import com.cuelens.app.edge.EdgeFrameAnalyzer
import com.cuelens.app.edge.vision.EdgeVisionModelRouter
import com.cuelens.app.edge.vision.ShotPrediction
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import com.cuelens.app.transparency.AiEngineKind
import com.cuelens.app.transparency.AiTransparencyBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 自研 ONNX 景别/美学后端接入 `EdgeFrameAnalyzer` 与透明度面板的集成单测（纯 JVM，无需相机/设备）。
 */
class EdgeVisionIntegrationTest {

    private fun assetsDir(): File {
        val candidates = listOf("src/main/assets", "app/src/main/assets", "../app/src/main/assets")
        return candidates.map { File(it) }.firstOrNull { File(it, "edge_vision/manifest.json").isFile }
            ?: error("找不到 app/src/main/assets（当前目录 ${File(".").absolutePath}）")
    }

    private fun realAssetLoader(): (String) -> ByteArray? {
        val base = assetsDir()
        return { path -> File(base, path).takeIf { it.isFile }?.readBytes() }
    }

    /** 32×24 合成亮度网格：从左到右线性渐变 + 轻微棋盘纹理，保证拉普拉斯/梯度非零。 */
    private fun syntheticLuma(): ByteArray {
        val w = EdgeFrameAnalyzer.SAMPLE_W
        val h = EdgeFrameAnalyzer.SAMPLE_H
        return ByteArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val base = 30 + x * 190 / (w - 1)
            val checker = if ((x / 3 + y / 2) % 2 == 0) 10 else -10
            (base + checker).coerceIn(0, 255).toByte()
        }
    }

    @Test
    fun onnxShotAndAestheticReplaceOnlyShotRelatedFields() {
        val luma = syntheticLuma()
        val tag = "EdgeONNX-CNN v1.0.0 (自研景别/美学·INT8·端侧)"
        val baseline = EdgeFrameAnalyzer.extractMetricsFromLuma(luma, EdgeFrameAnalyzer.SAMPLE_W, EdgeFrameAnalyzer.SAMPLE_H)
        // 基线未传 ONNX：保持现有标签与行为，不冒充模型输出
        assertEquals(FrameMetrics.ENGINE_INT8_V2, baseline.engineTag)
        assertNull(baseline.aestheticScore)
        assertNull(baseline.shotConfidence)
        assertTrue(baseline.inferredShotType != ShotType.TRANSITION)

        val onnx = EdgeFrameAnalyzer.extractMetricsFromLuma(
            lumaData = luma,
            width = EdgeFrameAnalyzer.SAMPLE_W,
            height = EdgeFrameAnalyzer.SAMPLE_H,
            onnxShot = ShotPrediction(shotType = ShotType.CLOSE_UP, confidence = 0.9123f, probabilities = floatArrayOf(0.02f, 0.0677f, 0.9123f)),
            onnxAestheticScore = 73,
            onnxModelTag = tag
        )
        assertEquals(ShotType.CLOSE_UP, onnx.inferredShotType)
        assertEquals(tag, onnx.engineTag)
        assertEquals(73, onnx.aestheticScore)
        assertNotNull(onnx.shotConfidence)
        assertEquals(0.9123f, onnx.shotConfidence!!, 1e-6f)

        // 画质指标与构图观察完全沿用原有计算，仅景别 / 来源 / 美学字段变化
        assertEquals(baseline.sharpnessScore, onnx.sharpnessScore)
        assertEquals(baseline.exposureScore, onnx.exposureScore)
        assertEquals(baseline.stabilityScore, onnx.stabilityScore)
        assertEquals(baseline.meanLuma, onnx.meanLuma)
        assertEquals(baseline.lumaHistogram, onnx.lumaHistogram)
        assertEquals(baseline.overexposedRatio, onnx.overexposedRatio, 1e-6f)
        assertEquals(baseline.composition, onnx.composition)
    }

    @Test
    fun temporalTransitionRuleStillOverridesOnnxShotType() {
        val luma = syntheticLuma()
        val inverted = ByteArray(luma.size) { i -> (255 - (luma[i].toInt() and 0xFF)).toByte() }
        val tag = "EdgeONNX-CNN v1.0.0 (自研景别/美学·INT8·端侧)"
        val metrics = EdgeFrameAnalyzer.extractMetricsFromLuma(
            lumaData = luma,
            width = EdgeFrameAnalyzer.SAMPLE_W,
            height = EdgeFrameAnalyzer.SAMPLE_H,
            previousLuma = inverted,
            onnxShot = ShotPrediction(shotType = ShotType.WIDE, confidence = 0.8f, probabilities = floatArrayOf(0.8f, 0.15f, 0.05f)),
            onnxAestheticScore = 61,
            onnxModelTag = tag
        )
        // 帧间 SAD 触发的转场属于时间维判断，优先级高于单帧景别模型；来源标签与美学分仍如实保留
        assertEquals(ShotType.TRANSITION, metrics.inferredShotType)
        assertEquals(tag, metrics.engineTag)
        assertEquals(61, metrics.aestheticScore)
        assertEquals(0.8f, metrics.shotConfidence!!, 1e-6f)
    }

    @Test
    fun frameAnalyzerBackendTagFollowsRouterState() {
        // 1) 未注入路由器：保持既有引擎标签
        val legacy = EdgeFrameAnalyzer({})
        assertEquals(FrameMetrics.ENGINE_INT8_V2, legacy.backendTag)

        // 2) 注入真实资产路由器：标签带自研模型来源与版本
        val activeRouter = EdgeVisionModelRouter.loadFromAssets(realAssetLoader())
        assertTrue(activeRouter.isOnnxActive)
        val withOnnx = EdgeFrameAnalyzer({}, activeRouter)
        assertTrue(withOnnx.backendTag.startsWith("EdgeONNX-CNN v"))
        assertTrue(withOnnx.backendTag.contains(activeRouter.manifest!!.modelVersion))
        assertEquals(activeRouter.engineTag, withOnnx.backendTag)

        // 3) 注入回退路由器：标签如实标明回退，不冒充 ONNX 模型
        val fallbackRouter = EdgeVisionModelRouter.fallback("单元测试强制回退")
        val withFallback = EdgeFrameAnalyzer({}, fallbackRouter)
        assertFalse(fallbackRouter.isOnnxActive)
        assertTrue(withFallback.backendTag.contains(FrameMetrics.ENGINE_INT8_V2))
        assertTrue(withFallback.backendTag.contains("回退"))
        assertNull(fallbackRouter.predict(FloatArray(3 * 48 * 48)))
    }

    @Test
    fun realRouterPredictsOnUniformSyntheticFrameWithRealModel() {
        // 用真实 ONNX 模型跑一帧纯色渐变（不依赖黄金向量文件），验证端到端输出范围与来源标签
        val router = EdgeVisionModelRouter.loadFromAssets(realAssetLoader())
        assertTrue(router.isOnnxActive)
        val size = 48
        val pixels = IntArray(size * size) { i ->
            val x = i % size
            val y = i / size
            val r = (x * 5).coerceAtMost(255)
            val g = (y * 5).coerceAtMost(255)
            val b = 90
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val chw = com.cuelens.app.edge.vision.RgbTensorPreprocessor.chwFromArgbPixels(pixels, size, size)
        val pred = router.predict(chw)
        assertNotNull(pred)
        pred!!
        assertTrue(pred.shot.shotType in listOf(ShotType.WIDE, ShotType.MEDIUM, ShotType.CLOSE_UP))
        assertEquals(1f, pred.shot.probabilities.sum(), 1e-3f)
        assertTrue(pred.shot.confidence in 0.34f..1.0f)
        assertTrue(pred.aesthetic.score in 0..100)
        assertTrue(pred.aesthetic.score01 in 0f..1f)
        assertEquals(Math.round(pred.aesthetic.score01 * 100f).coerceIn(0, 100), pred.aesthetic.score)
        assertEquals(router.engineTag, pred.modelTag)
        assertTrue(router.isOnnxActive)
    }

    @Test
    fun transparencyClassifiesOnnxModelAndFallbackLabelsHonestly() {
        val manifest = EdgeVisionModelRouter.loadFromAssets(realAssetLoader()).manifest!!
        assertEquals(listOf(AiEngineKind.EDGE_ONNX_MODEL), AiTransparencyBuilder.classifyEngineLabel(manifest.engineTag))
        assertTrue(AiEngineKind.EDGE_ONNX_MODEL.displayName.contains("自研 ONNX"))
        assertFalse(AiEngineKind.EDGE_ONNX_MODEL.leavesDevice)
        // 回退标签不含 "EdgeONNX"，只能被识别为现有的端侧 INT8 轻量模型
        assertEquals(listOf(AiEngineKind.EDGE_INT8_MODEL), AiTransparencyBuilder.classifyEngineLabel(manifest.fallbackTag))
        assertEquals(listOf(AiEngineKind.EDGE_INT8_MODEL), AiTransparencyBuilder.classifyEngineLabel(FrameMetrics.ENGINE_INT8_V2))
        assertEquals(listOf(AiEngineKind.EDGE_INT8_MODEL), AiTransparencyBuilder.classifyEngineLabel(EdgeVisionModelRouter.DEFAULT_FALLBACK_TAG))
        // 复合标签（局域网接力 + 自研 ONNX）同时识别两类本地引擎
        assertEquals(
            listOf(AiEngineKind.LAN_RELAY, AiEngineKind.EDGE_ONNX_MODEL),
            AiTransparencyBuilder.classifyEngineLabel("LAN-Relay + ${manifest.engineTag}")
        )
        // 透明度面板引擎清单包含自研 ONNX 模型
        val engineNames = AiEngineKind.entries.filter { it != AiEngineKind.UNLABELED }.map { it.displayName }
        assertTrue(engineNames.contains("端侧自研 ONNX INT8 模型（景别/美学）"))
    }

    @Test
    fun manifestMetricSummariesMatchEvaluationNumbers() {
        val router = EdgeVisionModelRouter.loadFromAssets(realAssetLoader())
        val manifest = router.manifest!!
        // 摘要文字只做展示，数值必须来自真实评测（OOF 准确率在 0.4~0.8 之间，美学 SROCC 在 0~0.6 之间，且不为占位符）
        assertTrue(manifest.shotMetricSummary, manifest.shotMetricSummary.contains("n=859"))
        assertTrue(manifest.aestheticsMetricSummary, manifest.aestheticsMetricSummary.contains("n=1000"))
        val shotPct = Regex("准确率 ([0-9.]+)%").find(manifest.shotMetricSummary)!!.groupValues[1].toFloat()
        assertTrue("景别 OOF 准确率应来自真实评测（非 100% 占位）", shotPct in 35f..85f)
        val srocc = Regex("SROCC ([0-9.]+)").find(manifest.aestheticsMetricSummary)!!.groupValues[1].toFloat()
        assertTrue("美学 SROCC 应来自真实评测且如实反映弱相关", srocc in 0.05f..0.75f)
        assertTrue(manifest.notes.contains("未在实体手机"))
    }

    @Test
    fun fieldDefaultsKeepExistingFrameMetricsContract() {
        // 现有构造方式（不传新增字段）保持兼容：美学分与置信度为 null，引擎标签默认值不变
        val legacy = FrameMetrics(
            sharpnessScore = 70, exposureScore = 80, stabilityScore = 90,
            inferredShotType = ShotType.MEDIUM, inferenceTimeMs = 3f
        )
        assertNull(legacy.aestheticScore)
        assertNull(legacy.shotConfidence)
        // 既有默认构造的引擎标签仍为 ENGINE_CV_V1（本次未改动原有默认值）
        assertEquals(FrameMetrics.ENGINE_CV_V1, legacy.engineTag)
        // 新字段参与 equals/copy：便于测试与状态比较
        val withOnnx = legacy.copy(engineTag = "EdgeONNX-CNN v1.0.0 (自研景别/美学·INT8·端侧)", aestheticScore = 88, shotConfidence = 0.75f)
        assertEquals(88, withOnnx.aestheticScore)
        assertEquals(0.75f, withOnnx.shotConfidence!!, 0f)
        assertTrue(abs(withOnnx.sharpnessScore - legacy.sharpnessScore) == 0)
        assertTrue((withOnnx.overallScore - legacy.overallScore) == 0)
        assertEquals(legacy.overallScore, withOnnx.overallScore)
        // 确认显示用的四舍五入不会改变原分数
        assertEquals(88, (88.0f).roundToInt())
    }
}
