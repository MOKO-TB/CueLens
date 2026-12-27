package com.cuelens.app.benchmark

import com.cuelens.app.data.ClipEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BenchmarkLabEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `computeLatencyStats computes exact avg p50 p95 max`() {
        val samples = (1..20).map { it.toDouble() }
        val stats = BenchmarkLabEngine.computeLatencyStats(samples)
        assertEquals(10.5, stats.avgMs, 0.001)
        assertEquals(10.0, stats.p50Ms, 0.001)
        assertEquals(19.0, stats.p95Ms, 0.001)
        assertEquals(20.0, stats.maxMs, 0.001)
    }

    @Test
    fun `measureBlock runs warmup and iterations and checks sla`() {
        var count = 0
        val row = BenchmarkLabEngine.measureBlock(
            caseId = "BM-T1",
            name = "空循环测试",
            engineLabel = "JVM",
            warmup = 3,
            iterations = 10,
            targetMaxAvgMs = 50.0,
            targetSlaText = "≤ 50.00ms"
        ) {
            count++
        }
        assertEquals(13, count)
        assertEquals(10, row.iterations)
        assertTrue(row.passed)
        assertTrue(row.avgMs >= 0.0)
    }

    @Test
    fun `bandwidth comparison marks synthetic baseline honestly when no local files exist`() {
        val summary = BenchmarkLabEngine.computeBandwidthComparison(emptyList())
        assertTrue(summary.isSyntheticBaseline)
        assertTrue(summary.savedPercent > 95.0)
        assertTrue(summary.basisNote.contains("参考基线"))
    }

    @Test
    fun `bandwidth comparison uses real file bytes when clips exist`() {
        val fakeVideo = tempFolder.newFile("sample.mp4")
        fakeVideo.writeBytes(ByteArray(2 * 1024 * 1024)) // 2 MB
        val clip = ClipEntity(
            id = 1,
            projectId = 1,
            filePath = fakeVideo.absolutePath,
            durationMs = 5000L,
            shotType = "MEDIUM",
            sharpnessScore = 80,
            exposureScore = 80,
            stabilityScore = 80,
            engineTag = "test"
        )
        val summary = BenchmarkLabEngine.computeBandwidthComparison(listOf(clip))
        assertFalse(summary.isSyntheticBaseline)
        assertEquals(2L * 1024L * 1024L, summary.rawVideoBytes)
        assertEquals(1, summary.clipCount)
        assertTrue(summary.savedPercent > 90.0)
    }

    @Test
    fun `markdown and csv exports align with test document 4_1 schema`() {
        val report = BenchmarkReport(
            generatedAtMs = 1700000000000L,
            appVersion = "0.13.0",
            hardware = DeviceHardwareProfile("TestMaker", "ModelX", "SoC-1", "15", 35, "arm64-v8a", 8, 8192, 4096),
            rows = listOf(
                BenchmarkMetricRow("BM-01", "视觉,推理", "EdgeONNX", 60, 4.2, 4.0, 6.1, 7.5, "≤ 33.00ms", true, "理论吞吐 238.1 FPS")
            ),
            bandwidth = BenchmarkLabEngine.computeBandwidthComparison(emptyList())
        )
        val md = BenchmarkLabEngine.formatMarkdownReport(report)
        assertTrue(md.contains("## 4.1 模型与端侧算法性能测试"))
        assertTrue(md.contains("TestMaker ModelX"))
        assertTrue(md.contains("BM-01"))
        assertTrue(md.contains("PASS"))

        val csv = BenchmarkLabEngine.formatCsv(report)
        assertTrue(csv.startsWith("case_id,name,engine_label"))
        assertTrue(csv.contains("\"视觉,推理\""))
    }
}
