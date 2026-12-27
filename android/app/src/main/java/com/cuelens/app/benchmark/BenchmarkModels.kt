package com.cuelens.app.benchmark

/**
 * 当前运行设备的硬件画像（用于《测试文档 4.1》与《评分标准·程序性能》）。
 */
data class DeviceHardwareProfile(
    val manufacturer: String,
    val model: String,
    val socModel: String,
    val androidRelease: String,
    val sdkInt: Int,
    val supportedAbis: String,
    val cpuCores: Int,
    val totalRamMb: Long,
    val availRamMb: Long
)

/**
 * 单项真实端侧基准测试指标行。
 */
data class BenchmarkMetricRow(
    val caseId: String,
    val name: String,
    val engineLabel: String,
    val iterations: Int,
    val avgMs: Double,
    val p50Ms: Double,
    val p95Ms: Double,
    val maxMs: Double,
    val targetSlaText: String,
    val passed: Boolean,
    val extraSummary: String
)

/**
 * 端云流量压缩对比汇总（诚实区分真实本地视频字节 vs 无实片时的理论对照基线）。
 */
data class BandwidthBenchmarkSummary(
    val rawVideoBytes: Long,
    val estimatedCloudPayloadBytes: Long,
    val savedPercent: Double,
    val clipCount: Int,
    val isSyntheticBaseline: Boolean,
    val basisNote: String
)

/**
 * 完整真机基准测试报告。
 */
data class BenchmarkReport(
    val generatedAtMs: Long,
    val appVersion: String,
    val hardware: DeviceHardwareProfile,
    val rows: List<BenchmarkMetricRow>,
    val bandwidth: BandwidthBenchmarkSummary,
    val notes: String = "所有延迟均为本机当前运行环境下实测值（System.nanoTime 计时），非离线估算。"
)
