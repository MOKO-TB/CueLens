package com.cuelens.app.benchmark

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.cuelens.app.audio.VoiceEnhanceDsp
import com.cuelens.app.contextdirector.ContextDirectorEngine
import com.cuelens.app.contextdirector.ContextSensorSnapshot
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.EdgeFrameAnalyzer
import com.cuelens.app.edge.vision.EdgeVisionAndroidLoader
import com.cuelens.app.highlight.AudioEventDsp
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import com.cuelens.app.refcoach.ReferenceShotAnalyzer
import com.cuelens.app.refcoach.ReferenceSourceKind
import java.io.File
import java.util.Locale
import kotlin.math.sin

/**
 * Android 端侧真机基准测试执行器（请在 Dispatchers.Default 后台调用）。
 */
object BenchmarkAndroidRunner {

    fun collectHardwareProfile(context: Context): DeviceHardwareProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }
        return DeviceHardwareProfile(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            socModel = soc.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS.joinToString("/"),
            cpuCores = Runtime.getRuntime().availableProcessors(),
            totalRamMb = memInfo.totalMem / (1024L * 1024L),
            availRamMb = memInfo.availMem / (1024L * 1024L)
        )
    }

    fun runSuite(
        context: Context,
        appVersion: String,
        clips: List<ClipEntity>,
        onProgress: (step: Int, total: Int, label: String) -> Unit = { _, _, _ -> }
    ): BenchmarkReport {
        val totalSteps = 4
        val rows = ArrayList<BenchmarkMetricRow>(totalSteps)

        // BM-01: 端侧视觉分析 + 自研 ONNX 景别/美学推理
        onProgress(1, totalSteps, "BM-01 端侧视觉分析与 ONNX 推理…")
        val visionRouter = EdgeVisionAndroidLoader.from(context)
        val analyzer = EdgeFrameAnalyzer(onMetricsUpdated = {}, visionRouter = visionRouter)
        val sampleW = EdgeFrameAnalyzer.SAMPLE_W
        val sampleH = EdgeFrameAnalyzer.SAMPLE_H
        val lumaA = ByteArray(sampleW * sampleH) { i -> ((i * 7) % 256).toByte() }
        val lumaB = ByteArray(sampleW * sampleH) { i -> ((i * 7 + 13) % 256).toByte() }
        val rgbChw = FloatArray(3 * 48 * 48) { i -> (i % 255) / 255f }
        var flip = false
        val visionEngineLabel = if (visionRouter.isOnnxActive) {
            visionRouter.engineTag
        } else {
            "EdgeINT8-MLP + 启发式（ONNX 未启用）"
        }
        rows += BenchmarkLabEngine.measureBlock(
            caseId = "BM-01",
            name = "单帧视觉分析与景别/美学推断",
            engineLabel = visionEngineLabel,
            warmup = 10,
            iterations = 60,
            targetMaxAvgMs = 33.0,
            targetSlaText = "≤ 33.00ms"
        ) {
            val frame = if (flip) lumaA else lumaB
            val prev = if (flip) lumaB else lumaA
            flip = !flip
            val pred = if (visionRouter.isOnnxActive) visionRouter.predict(rgbChw) else null
            EdgeFrameAnalyzer.extractMetricsFromLuma(
                lumaData = frame,
                width = sampleW,
                height = sampleH,
                previousLuma = prev,
                engineTag = analyzer.backendTag,
                frameAspectRatio = 4f / 3f,
                onnxShot = pred?.shot,
                onnxAestheticScore = pred?.aesthetic?.score,
                onnxModelTag = pred?.modelTag
            )
        }

        // BM-02: 参考大片构图骨架与色彩统计
        onProgress(2, totalSteps, "BM-02 参考大片 Sobel 骨架与色彩统计…")
        val refW = 128
        val refH = 96
        val refPixels = IntArray(refW * refH) { idx ->
            val x = idx % refW
            val y = idx / refW
            val r = (x * 2).coerceIn(0, 255)
            val g = (y * 2).coerceIn(0, 255)
            val b = if (x in 36..92 && y in 20..76) 220 else 60
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        rows += BenchmarkLabEngine.measureBlock(
            caseId = "BM-02",
            name = "参考图构图线稿与主色板提取",
            engineLabel = "3×3 Sobel + 64 桶色彩统计",
            warmup = 5,
            iterations = 30,
            targetMaxAvgMs = 25.0,
            targetSlaText = "≤ 25.00ms"
        ) {
            ReferenceShotAnalyzer.analyzeRgbPixels(
                argbPixels = refPixels,
                width = refW,
                height = refH,
                sourceKind = ReferenceSourceKind.GALLERY_PHOTO,
                title = "benchmark"
            )
        }

        // BM-03: 5s 16kHz 声音高光 DSP + 基础降噪 DSP 实时率
        onProgress(3, totalSteps, "BM-03 端侧声音高光与降噪 DSP…")
        val audioDurationMs = 5_000.0
        val pcm = FloatArray(16_000 * 5) { i ->
            (0.25 * sin(2.0 * Math.PI * 440.0 * i / 16_000.0) +
                0.08 * sin(2.0 * Math.PI * 1320.0 * i / 16_000.0)).toFloat()
        }
        rows += BenchmarkLabEngine.measureBlock(
            caseId = "BM-03",
            name = "5s 音频高光检测与降噪 DSP",
            engineLabel = "纯 Kotlin DSP（非 AI 模型）",
            warmup = 2,
            iterations = 10,
            targetMaxAvgMs = 1_250.0,
            targetSlaText = "RTF < 0.25x",
            extraBuilder = { stats ->
                String.format(Locale.US, "RTF %.3fx", stats.avgMs / audioDurationMs)
            }
        ) {
            AudioEventDsp.analyze(pcm, 16_000, 5_000L)
            val denoise = VoiceEnhanceDsp.StreamProcessor(16_000)
            for (s in pcm) {
                denoise.processSample(s)
            }
        }

        // BM-04: 情境感知多传感状态机
        onProgress(4, totalSteps, "BM-04 情境感知状态机多传感融合…")
        val ctxEngine = ContextDirectorEngine()
        var tick = 0L
        rows += BenchmarkLabEngine.measureBlock(
            caseId = "BM-04",
            name = "情境感知五幕状态机单步融合",
            engineLabel = "端侧规则融合（非 AI 模型）",
            warmup = 20,
            iterations = 200,
            targetMaxAvgMs = 1.0,
            targetSlaText = "≤ 1.00ms"
        ) {
            tick += 300L
            ctxEngine.evaluate(
                ContextSensorSnapshot(
                    template = SceneTemplate.FOOD_EXPLORE,
                    stabilityScore = 76,
                    exposureScore = 80,
                    colorCastBias = 0.16f,
                    lumaMean = 115f,
                    motionIntensity = 0.18f,
                    audioEnergyRms = 0.22f,
                    completedSlotCount = 2,
                    totalSlotCount = 5,
                    currentShotType = ShotType.MEDIUM,
                    timestampMs = tick
                ),
                emptyList()
            )
        }

        val hardware = collectHardwareProfile(context)
        val bandwidth = BenchmarkLabEngine.computeBandwidthComparison(clips)
        return BenchmarkReport(
            generatedAtMs = System.currentTimeMillis(),
            appVersion = appVersion,
            hardware = hardware,
            rows = rows,
            bandwidth = bandwidth
        )
    }

    fun exportReportFiles(context: Context, report: BenchmarkReport): Pair<File, File> {
        val dir = File(context.filesDir, "exports").apply { if (!exists()) mkdirs() }
        val ts = System.currentTimeMillis()
        val mdFile = File(dir, "cuelens_benchmark_$ts.md")
        val csvFile = File(dir, "cuelens_benchmark_$ts.csv")
        mdFile.writeText(BenchmarkLabEngine.formatMarkdownReport(report), Charsets.UTF_8)
        csvFile.writeText(BenchmarkLabEngine.formatCsv(report), Charsets.UTF_8)
        return mdFile to csvFile
    }
}
