package com.cuelens.app

import com.cuelens.app.capsule.TimeCapsuleEngine
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import com.cuelens.app.stats.ShootingStatsEngine
import com.cuelens.app.widget.WidgetSnapshotFactory
import com.cuelens.app.widget.WidgetSnapshotInput
import org.junit.Test

/**
 * R19 纯逻辑微基准（不依赖 Android，只打印耗时，不做严格时间断言以免受机器负载影响）：
 * 用于证明首页 / 小组件链路的纯 Kotlin 计算（小组件快照构建 + JSON、时间胶囊聚合、创作统计）
 * 不是启动与长列表瓶颈（实测均在 0.1–3.3ms 量级）；瓶颈在 Room 观察者、主线程偏好写入 / 小组件 IPC 与首帧 Compose。
 * 输出以 `R19PROBE` 前缀写入测试标准输出（Gradle 测试 XML 的 system-out）。
 */
class R19PerfProbeTest {
    private val now = 1_700_000_000_000L

    private fun timeIt(label: String, warmup: Int, iters: Int, block: () -> Unit) {
        repeat(warmup) { block() }
        val samples = ArrayList<Double>(iters)
        repeat(iters) {
            val t0 = System.nanoTime()
            block()
            samples += (System.nanoTime() - t0) / 1_000_000.0
        }
        val sorted = samples.sorted()
        val avg = samples.average()
        val p50 = sorted[sorted.size / 2]
        val p95 = sorted[(sorted.size * 95 / 100).coerceAtMost(sorted.lastIndex)]
        val max = sorted.last()
        println(String.format(java.util.Locale.US, "R19PROBE %-42s avg=%.3fms p50=%.3fms p95=%.3fms max=%.3fms", label, avg, p50, p95, max))
    }

    private fun demoInput(clipCount: Int = 5, projectCount: Int = 1): WidgetSnapshotInput {
        val slots = (0 until 5).map { i ->
            WidgetTestFixtures.slot(100L + i, order = i, title = "镜头${i + 1}", shotType = ShotType.entries[i % ShotType.entries.size], isCompleted = i < 3)
        }
        val clips = (0 until clipCount).map { i ->
            WidgetTestFixtures.clip(
                200L + i,
                slotId = if (i < 5) 100L + i else null,
                filePath = "/data/user/0/com.cuelens.app/files/demo_clips/demo_${i % 5 + 1}.mp4",
                durationMs = 4_000L,
                shotType = ShotType.entries[i % ShotType.entries.size],
                timelineOrder = i,
                capturedAt = now - (clipCount - i) * 1_000L,
                voiceNote = if (i % 2 == 0) "这是一段口述内容，用来模拟真实素材的场记文本长度" else "",
                subtitleDraft = if (i % 3 == 0) "这是一句字幕草稿文本" else ""
            )
        }
        val subtitles = (0 until 7).map { i ->
            WidgetTestFixtures.subtitle(400L + i, clipId = 200L + (i % 5), startMs = i * 2_000L, endMs = i * 2_000L + 1_500L, textZh = "字幕第${i + 1}句内容")
        }
        val facts = (0 until 6).map { i ->
            WidgetTestFixtures.fact(300L + i, label = "事实$i", valueText = "值$i", verified = i % 2 == 0)
        }
        val projects = (0 until projectCount).map { p ->
            WidgetTestFixtures.project(id = 1L + p, title = "项目$p", lastExportPath = if (p % 3 == 0) "/storage/emulated/0/Movies/CueLens/p$p.mp4" else null, updatedAt = now - p * 1_000L)
        }
        val telemetry = (1..20).map { i ->
            WidgetTestFixtures.telemetry(i.toLong(), rawVideoBytes = 1_000_000L, cloudPayloadBytes = 50_000L, edgeLatencyMs = 80L + i)
        }
        return WidgetSnapshotInput(
            project = projects.first(),
            slots = slots,
            clips = clips,
            facts = facts,
            subtitles = subtitles,
            chapters = emptyList(),
            allProjects = projects,
            telemetry = telemetry,
            feedback = WidgetTestFixtures.feedbackSnapshot((1..10).map { 3 + it % 3 }, comparisons = 4),
            nowMs = now
        )
    }

    @Test
    fun probeWidgetSnapshotAndCapsuleCosts() {
        val small = demoInput(clipCount = 5, projectCount = 1)
        timeIt("widget.build+json demo(1p/5c)", 20, 200) {
            WidgetSnapshotFactory.build(small).toJson()
        }
        val longList = demoInput(clipCount = 200, projectCount = 60)
        timeIt("widget.build+json long(60p/200c)", 5, 50) {
            WidgetSnapshotFactory.build(longList).toJson()
        }
        val allProjects = (0 until 60).map { p ->
            ProjectEntity(
                id = 1L + p,
                title = "长列表项目$p",
                templateName = SceneTemplate.FOOD_EXPLORE.name,
                userIntent = "测试长列表",
                createdAt = now - 500_000L - p * 1_000L,
                updatedAt = now - p * 1_000L,
                lastExportPath = if (p % 3 == 0) "/storage/emulated/0/Movies/CueLens/p$p.mp4" else null,
                isDemoData = false
            )
        }
        val allClips: List<ClipEntity> = (0 until 300).map { i ->
            WidgetTestFixtures.clip(
                10_000L + i,
                projectId = 1L + (i % 60),
                filePath = "/data/user/0/com.cuelens.app/files/demo_clips/demo_${i % 5 + 1}.mp4",
                durationMs = 4_000L,
                shotType = ShotType.entries[i % ShotType.entries.size],
                timelineOrder = i,
                capturedAt = now - (i + 1) * 3_600_000L
            )
        }
        timeIt("TimeCapsule.generateCapsules(60p/300c)", 2, 20) {
            TimeCapsuleEngine.generateCapsules(allClips = allClips, nowMs = now, demoProjectIds = emptySet())
        }
        timeIt("ShootingStats.compute(60p/300c)", 10, 100) {
            ShootingStatsEngine.compute(allProjects, allClips)
        }
    }
}
