package com.cuelens.app.benchmark

import com.cuelens.app.data.ClipEntity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/**
 * 真机性能与端云流量基准统计引擎（纯 Kotlin，零 Android 依赖，JVM 可直接单测）。
 *
 * 导出格式直接对齐《第二十届全国大学生软件创新大赛-项目测试文档模版》第 4.1 节。
 */
object BenchmarkLabEngine {
    /** 2×3 关键帧拼图条单段上界（约 40KB）+ 文本摘要元数据（约 1.2KB）。 */
    const val KEYFRAME_STRIP_BUDGET_BYTES = 40L * 1024L
    const val CLIP_METADATA_BUDGET_BYTES = 1_200L
    /** 无本地真实视频文件时用于对照说明的 1080p30 10Mbps 参考码率（明确标注为参考基线）。 */
    const val REF_1080P_BYTES_PER_SEC = 1_250_000L

    data class LatencyStats(
        val avgMs: Double,
        val p50Ms: Double,
        val p95Ms: Double,
        val maxMs: Double
    )

    fun computeLatencyStats(samplesMs: List<Double>): LatencyStats {
        if (samplesMs.isEmpty()) return LatencyStats(0.0, 0.0, 0.0, 0.0)
        val sorted = samplesMs.sorted()
        val avg = sorted.average()
        val p50 = percentile(sorted, 0.50)
        val p95 = percentile(sorted, 0.95)
        val max = sorted.last()
        return LatencyStats(avgMs = avg, p50Ms = p50, p95Ms = p95, maxMs = max)
    }

    private fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = (ceil(sorted.size * p).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    /**
     * 热身并实测一段代码块 N 轮耗时（毫秒）。
     */
    fun measureBlock(
        caseId: String,
        name: String,
        engineLabel: String,
        warmup: Int,
        iterations: Int,
        targetMaxAvgMs: Double,
        targetSlaText: String,
        extraBuilder: (LatencyStats) -> String = { stats ->
            if (stats.avgMs > 0.0) String.format(Locale.US, "理论吞吐 %.1f FPS", 1000.0 / stats.avgMs) else "—"
        },
        block: () -> Unit
    ): BenchmarkMetricRow {
        val safeWarmup = warmup.coerceAtLeast(0)
        val safeIters = iterations.coerceAtLeast(1)
        repeat(safeWarmup) { block() }
        val samples = ArrayList<Double>(safeIters)
        repeat(safeIters) {
            val t0 = System.nanoTime()
            block()
            val dtMs = (System.nanoTime() - t0) / 1_000_000.0
            samples += dtMs
        }
        val stats = computeLatencyStats(samples)
        return BenchmarkMetricRow(
            caseId = caseId,
            name = name,
            engineLabel = engineLabel,
            iterations = safeIters,
            avgMs = stats.avgMs,
            p50Ms = stats.p50Ms,
            p95Ms = stats.p95Ms,
            maxMs = stats.maxMs,
            targetSlaText = targetSlaText,
            passed = stats.avgMs <= targetMaxAvgMs,
            extraSummary = extraBuilder(stats)
        )
    }

    /**
     * 计算当前项目素材的端云带宽对比。若本机不存在真实视频文件，诚实标注为合成参考基线。
     */
    fun computeBandwidthComparison(clips: List<ClipEntity>): BandwidthBenchmarkSummary {
        var realBytes = 0L
        var realClipCount = 0
        for (clip in clips) {
            if (clip.filePath.isBlank()) continue
            val f = File(clip.filePath)
            if (f.exists() && f.isFile && f.length() > 0L) {
                realBytes += f.length()
                realClipCount++
            }
        }
        if (realClipCount > 0 && realBytes > 0L) {
            val cloudBudget = realClipCount.coerceAtMost(8) * KEYFRAME_STRIP_BUDGET_BYTES +
                realClipCount * CLIP_METADATA_BUDGET_BYTES
            val saved = ((realBytes - cloudBudget).coerceAtLeast(0L).toDouble() / realBytes.toDouble()) * 100.0
            return BandwidthBenchmarkSummary(
                rawVideoBytes = realBytes,
                estimatedCloudPayloadBytes = cloudBudget,
                savedPercent = saved,
                clipCount = realClipCount,
                isSyntheticBaseline = false,
                basisNote = "本地实测 $realClipCount 段视频原片字节 vs 单次最多 8 段 2×3 关键帧拼图条上界（40KB/段）+ JSON 元数据"
            )
        }
        val syntheticClips = 5
        val syntheticRaw = syntheticClips * 10L * REF_1080P_BYTES_PER_SEC // 5段×10秒×10Mbps
        val syntheticCloud = syntheticClips * (KEYFRAME_STRIP_BUDGET_BYTES + CLIP_METADATA_BUDGET_BYTES)
        val saved = ((syntheticRaw - syntheticCloud).toDouble() / syntheticRaw.toDouble()) * 100.0
        return BandwidthBenchmarkSummary(
            rawVideoBytes = syntheticRaw,
            estimatedCloudPayloadBytes = syntheticCloud,
            savedPercent = saved,
            clipCount = syntheticClips,
            isSyntheticBaseline = true,
            basisNote = "当前无本地视频文件，采用参考基线（5段×10s@10Mbps 原片 vs 40KB/段关键帧拼图条+元数据）"
        )
    }

    /**
     * 格式化为直接对齐《项目测试文档模版》第 4.1 节的 Markdown 报告。
     */
    fun formatMarkdownReport(report: BenchmarkReport): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val ts = fmt.format(Date(report.generatedAtMs))
        val hw = report.hardware
        val bw = report.bandwidth
        return buildString {
            appendLine("# CueLens 真机性能与端云流量基准报告")
            appendLine()
            appendLine("- 采集时间：$ts")
            appendLine("- 应用版本：${report.appVersion}")
            appendLine("- 说明：${report.notes}")
            appendLine()
            appendLine("## 测试硬件环境")
            appendLine()
            appendLine("| 项目 | 配置 |")
            appendLine("| --- | --- |")
            appendLine("| 设备型号 | ${hw.manufacturer} ${hw.model} |")
            appendLine("| SoC / 平台 | ${hw.socModel} |")
            appendLine("| 系统版本 | Android ${hw.androidRelease} (API ${hw.sdkInt}) |")
            appendLine("| ABI 架构 | ${hw.supportedAbis} |")
            appendLine("| CPU 核心数 | ${hw.cpuCores} |")
            appendLine("| 内存（总 / 可用） | ${hw.totalRamMb} MB / ${hw.availRamMb} MB |")
            appendLine()
            appendLine("## 4.1 模型与端侧算法性能测试")
            appendLine()
            appendLine("| 用例编号 | 测试项 | 引擎来源 | 轮数 | 期望性能（均值） | 实际均值 | P50 | P95 | 最大值 | 补充指标 | 结果 |")
            appendLine("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |")
            for (r in report.rows) {
                appendLine(
                    "| ${r.caseId} | ${r.name} | ${r.engineLabel} | ${r.iterations} | ${r.targetSlaText} | " +
                        "${String.format(Locale.US, "%.2f", r.avgMs)}ms | " +
                        "${String.format(Locale.US, "%.2f", r.p50Ms)}ms | " +
                        "${String.format(Locale.US, "%.2f", r.p95Ms)}ms | " +
                        "${String.format(Locale.US, "%.2f", r.maxMs)}ms | " +
                        "${r.extraSummary} | ${if (r.passed) "PASS" else "FAIL"} |"
                )
            }
            appendLine()
            appendLine("## 端云流量压缩评估")
            appendLine()
            appendLine("- 口径类型：${if (bw.isSyntheticBaseline) "参考基线（无本地实片）" else "本地实测"}")
            appendLine("- 统计依据：${bw.basisNote}")
            appendLine(
                String.format(
                    Locale.US,
                    "- 原始视频体积：%.2f MB（%d 段）",
                    bw.rawVideoBytes / (1024.0 * 1024.0),
                    bw.clipCount
                )
            )
            appendLine(
                String.format(
                    Locale.US,
                    "- 云端摘要载荷：%.1f KB",
                    bw.estimatedCloudPayloadBytes / 1024.0
                )
            )
            appendLine(String.format(Locale.US, "- 流量节省率：%.2f%%", bw.savedPercent))
        }
    }

    fun formatCsv(report: BenchmarkReport): String = buildString {
        appendLine("case_id,name,engine_label,iterations,avg_ms,p50_ms,p95_ms,max_ms,target_sla,passed,extra_summary")
        for (r in report.rows) {
            appendLine(
                listOf(
                    r.caseId,
                    csvEscape(r.name),
                    csvEscape(r.engineLabel),
                    r.iterations.toString(),
                    String.format(Locale.US, "%.3f", r.avgMs),
                    String.format(Locale.US, "%.3f", r.p50Ms),
                    String.format(Locale.US, "%.3f", r.p95Ms),
                    String.format(Locale.US, "%.3f", r.maxMs),
                    csvEscape(r.targetSlaText),
                    if (r.passed) "PASS" else "FAIL",
                    csvEscape(r.extraSummary)
                ).joinToString(",")
            )
        }
    }

    private fun csvEscape(raw: String): String {
        val escaped = raw.replace("\"", "\"\"")
        return if (escaped.contains(',') || escaped.contains('"') || escaped.contains('\n')) {
            "\"$escaped\""
        } else {
            escaped
        }
    }
}
