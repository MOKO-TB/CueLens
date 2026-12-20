package com.cuelens.app

import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.feedback.AnonymousContextBuilder
import com.cuelens.app.feedback.ComparisonArm
import com.cuelens.app.feedback.ComparisonFormParser
import com.cuelens.app.feedback.ComparisonRecord
import com.cuelens.app.feedback.FeedbackInvitePolicy
import com.cuelens.app.feedback.FeedbackPanelAggregator
import com.cuelens.app.feedback.FeedbackPanelCodec
import com.cuelens.app.feedback.FeedbackPanelExporter
import com.cuelens.app.feedback.FeedbackPanelSnapshot
import com.cuelens.app.feedback.FeedbackPanelStore
import com.cuelens.app.feedback.FeedbackSanitizer
import com.cuelens.app.feedback.TrialFeedbackInput
import com.cuelens.app.feedback.TriState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackPanelTest {

    private fun context(apiKey: Boolean = true, p50: Long = 10_000L) = AnonymousContextBuilder.build(
        deviceModel = "Pixel 7",
        androidVersion = "14",
        appVersionName = "0.11.0",
        hasApiKey = apiKey,
        exportSuccessCount = 3,
        exportFailCount = 1,
        exportDurationSamplesMs = listOf(8_000L, 10_000L, 12_000L),
        telemetryRecords = listOf(
            telemetry("LIVE_DIRECTOR_VLM"),
            telemetry("MEDIA3_EXPORT")
        )
    )

    private fun telemetry(taskType: String) = TelemetryRecordEntity(
        projectId = 1L,
        taskType = taskType,
        engineLabel = "test",
        rawVideoBytes = 100L,
        cloudPayloadBytes = 1L,
        edgeLatencyMs = 5L,
        cloudLatencyMs = 0L,
        toolStepsCount = 1
    )

    private fun input(stars: Int, scene: String = "城市旅行", suggestion: String = "") = TrialFeedbackInput(
        overallSatisfaction = stars,
        shootingGuidanceUseful = TriState.POSITIVE,
        editResultMeetsExpectation = TriState.POSITIVE,
        aiHintsDisturbing = TriState.POSITIVE,
        wouldUseAgain = true,
        sceneTemplate = scene,
        suggestion = suggestion
    )

    private fun arm(material: Int = 6, waste: Int = 1, minutes: Int = 20, finished: Boolean = true, score: Int = 4) =
        ComparisonArm(material, waste, minutes, finished, score)

    // ------------------------------------------------------------------ store

    @Test
    fun `store adds updates deletes and clears records while keeping invite flags`() {
        val store = FeedbackPanelStore()
        val added = store.addFeedback(input(5), context())
        requireNotNull(added)
        assertNull("满意度 0 不合法，应拒绝", store.addFeedback(input(0), context()))
        assertEquals(1, store.snapshot().feedbacks.size)

        val cmp = store.addComparison("美食探店", arm(), arm(material = 8, waste = 3, minutes = 35, score = 3))
        requireNotNull(cmp)
        assertEquals("反馈与对照共用自增 id", 2L, cmp.id)
        assertTrue(store.updateComparison(cmp.copy(scene = "城市旅行", cueLens = arm(score = 5))))
        assertFalse("废片数超过素材数应拒绝", store.updateComparison(cmp.copy(cueLens = arm(material = 2, waste = 5))))
        assertEquals("城市旅行", store.snapshot().comparisons.single().scene)

        assertTrue(store.deleteFeedback(added.id))
        assertTrue(store.deleteComparison(cmp.id))
        assertTrue(store.snapshot().feedbacks.isEmpty())
        assertTrue(store.snapshot().comparisons.isEmpty())

        store.muteInvite()
        store.recordExportOutcome(success = true, elapsedMs = 1_000L)
        store.recordExportOutcome(success = false, elapsedMs = 0L)
        store.clearAllData()
        val snap = store.snapshot()
        assertEquals(0, snap.exportSuccessCount)
        assertEquals(0, snap.exportFailCount)
        assertTrue(snap.exportDurationSamplesMs.isEmpty())
        assertTrue("一键清除保留「不再提示」偏好", snap.inviteMuted)
    }

    @Test
    fun `export outcome counters and duration samples are capped and persisted through snapshot`() {
        val store = FeedbackPanelStore()
        repeat(FeedbackPanelStore.MAX_EXPORT_DURATION_SAMPLES + 5) { i ->
            store.recordExportOutcome(success = true, elapsedMs = (i + 1) * 1_000L)
        }
        store.recordExportOutcome(success = false, elapsedMs = 0L)
        val snap = store.snapshot()
        assertEquals(FeedbackPanelStore.MAX_EXPORT_DURATION_SAMPLES + 5, snap.exportSuccessCount)
        assertEquals(1, snap.exportFailCount)
        assertEquals(FeedbackPanelStore.MAX_EXPORT_DURATION_SAMPLES, snap.exportDurationSamplesMs.size)
        assertEquals("淘汰最旧样本，保留最近 50 个", 6_000L, snap.exportDurationSamplesMs.first())

        val restored = FeedbackPanelStore()
        restored.restore(snap)
        assertEquals(snap, restored.snapshot())
    }

    @Test
    fun `soft dismiss auto mutes after max dismissals and reset restores invite`() {
        val store = FeedbackPanelStore()
        assertFalse(store.snapshot().inviteMuted)
        store.softDismissInvite()
        assertFalse("第一次稍后不静默", store.snapshot().inviteMuted)
        store.softDismissInvite()
        assertTrue("第二次稍后自动静默，不再打扰", store.snapshot().inviteMuted)
        store.resetInviteFlags()
        assertFalse(store.snapshot().inviteMuted)
        assertEquals(0, store.snapshot().inviteSoftDismissCount)
    }

    // ------------------------------------------------------------------ codec

    @Test
    fun `codec round trips snapshot and tolerates corrupt entries`() {
        val store = FeedbackPanelStore()
        store.addFeedback(input(4, suggestion = "建议增加更多模板"), context(apiKey = false))
        store.addComparison("日常记录", arm(), arm(finished = false, score = 2))
        store.recordExportOutcome(success = true, elapsedMs = 4_500L)
        store.muteInvite()
        val json = FeedbackPanelCodec.encode(store.snapshot())
        assertFalse("JSON 中不应出现绝对路径", json.contains("/storage/"))
        val decoded = FeedbackPanelCodec.decode(json)
        assertEquals(store.snapshot(), decoded)

        val tolerant = FeedbackPanelCodec.decode(
            """{"feedbacks":[{"id":1,"overallSatisfaction":9},{"id":2,"createdAtMs":5,"overallSatisfaction":3,"sceneTemplate":"其他","context":{"deviceModel":"X"}}],
                "comparisons":[{"id":3,"scene":"","cueLens":{"materialCount":1,"wasteCount":0,"totalMinutes":1,"score":1},"baseline":{"materialCount":1,"wasteCount":0,"totalMinutes":1,"score":1}},
                               {"id":4,"scene":"其他","cueLens":{"materialCount":3,"wasteCount":1,"totalMinutes":10,"finished":true,"score":4},"baseline":{"materialCount":5,"wasteCount":2,"totalMinutes":30,"finished":false,"score":2}}],
                "exportSuccessCount":2,"nextId":9}"""
        )
        assertEquals("跳过满意度非法的记录", 1, tolerant.feedbacks.size)
        assertEquals(3, tolerant.feedbacks.single().input.overallSatisfaction)
        assertEquals("跳过场景为空的对照记录", 1, tolerant.comparisons.size)
        assertEquals(2, tolerant.exportSuccessCount)
        assertEquals(9L, tolerant.nextId)

        assertEquals(FeedbackPanelSnapshot(), FeedbackPanelCodec.decode("not json"))
        assertEquals(FeedbackPanelSnapshot(), FeedbackPanelCodec.decode(null))
    }

    // ------------------------------------------------------------------ aggregator

    @Test
    fun `aggregator computes mean nps percentages and arm deltas`() {
        val store = FeedbackPanelStore()
        // 满意度 5,5,4,3,1 → 推荐者 2 / 中立 1 / 贬损者 2 → NPS = 0
        val ctx = context()
        store.addFeedback(input(5, scene = "美食探店"), ctx)
        store.addFeedback(input(5, scene = "美食探店").copy(aiHintsDisturbing = TriState.NEGATIVE, wouldUseAgain = false), ctx)
        store.addFeedback(input(4, scene = "城市旅行").copy(shootingGuidanceUseful = null), ctx)
        store.addFeedback(input(3, scene = "城市旅行"), ctx)
        store.addFeedback(input(1, scene = "城市旅行").copy(editResultMeetsExpectation = TriState.NEGATIVE), ctx)
        // 对照：CueLens 20/10 分钟、废片率 1/6 与 0/4；基线 40/30 分钟、废片率 3/8 与 2/4
        store.addComparison("美食探店", arm(material = 6, waste = 1, minutes = 20), arm(material = 8, waste = 3, minutes = 40, finished = false, score = 3))
        store.addComparison("城市旅行", arm(material = 4, waste = 0, minutes = 10, finished = false, score = 5), arm(material = 4, waste = 2, minutes = 30, finished = false, score = 2))

        val s = FeedbackPanelAggregator.aggregate(store.snapshot())
        assertEquals(5, s.feedbackCount)
        assertEquals(3.6f, s.avgSatisfaction, 0.001f)
        assertEquals(2, s.promoterCount)
        assertEquals(1, s.passiveCount)
        assertEquals(2, s.detractorCount)
        assertEquals(0, s.nps)
        assertEquals(mapOf(1 to 1, 2 to 0, 3 to 1, 4 to 1, 5 to 2), s.satisfactionCounts)
        assertEquals(100f, s.guidanceUsefulPercent!!, 0.001f)     // 4/4 正向（1 条未答不计入）
        assertEquals(4, s.guidanceAnsweredCount)
        assertEquals(80f, s.editMeetsExpectationPercent!!, 0.001f)
        assertEquals(20f, s.aiHintDisturbingPercent!!, 0.001f)    // 1/5 经常打扰
        assertEquals(80f, s.wouldReusePercent!!, 0.001f)
        assertEquals(100f, s.apiKeyConfiguredPercent!!, 0.001f)
        assertEquals(mapOf("城市旅行" to 3, "美食探店" to 2), s.sceneCounts)
        assertEquals(mapOf("Pixel 7" to 5), s.deviceCounts)

        assertEquals(2, s.cueLens.sampleCount)
        assertEquals(5f, s.cueLens.avgMaterialCount, 0.001f)
        assertEquals(10f, s.cueLens.wasteRatePercent, 0.001f)       // 1 / 10
        assertEquals(5f / 12f * 100f, s.baseline.wasteRatePercent, 0.001f) // 5 / 12
        // 最近秩分位数（n = 2）：P50 与 P95 均取 sorted[0]
        assertEquals(10, s.cueLens.totalTimeP50Min)
        assertEquals(10, s.cueLens.totalTimeP95Min)
        assertEquals(30, s.baseline.totalTimeP50Min)
        assertEquals(50f, s.cueLens.finishRatePercent, 0.001f)
        assertEquals(0f, s.baseline.finishRatePercent, 0.001f)
        assertEquals(4.5f, s.cueLens.avgScore, 0.001f)
        assertEquals(2f / 3f * 100f, s.totalTimeSavedPercent!!, 0.001f) // (30 - 10) / 30
        assertEquals(10f - 5f / 12f * 100f, s.wasteRateDeltaPoints!!, 0.001f)
        assertEquals(50f, s.finishRateDeltaPoints!!, 0.001f)
        assertEquals(2f, s.scoreDelta!!, 0.001f)
    }

    @Test
    fun `aggregator returns null metrics for empty samples and percentile follows nearest rank`() {
        val empty = FeedbackPanelAggregator.aggregate(FeedbackPanelSnapshot())
        assertEquals(0, empty.feedbackCount)
        assertNull(empty.nps)
        assertNull(empty.guidanceUsefulPercent)
        assertNull(empty.totalTimeSavedPercent)
        assertEquals(0, empty.cueLens.sampleCount)

        val values = (1..10).map { it * 10L }
        assertEquals(50L, FeedbackPanelAggregator.percentile(values, 50))
        assertEquals(90L, FeedbackPanelAggregator.percentile(values, 95))
        assertEquals(10L, FeedbackPanelAggregator.percentile(values.reversed(), 0))
        assertEquals(0L, FeedbackPanelAggregator.percentile(emptyList(), 95))
    }

    // ------------------------------------------------------------------ sanitizer

    @Test
    fun `sanitizer strips paths links contacts school names and blocked terms`() {
        assertEquals(
            "素材在<路径> 请忽略",
            FeedbackSanitizer.sanitize("素材在/storage/emulated/0/DCIM/clip.mp4 请忽略")
        )
        assertEquals("工程在<路径>", FeedbackSanitizer.sanitize("工程在C:\\Users\\someone\\Videos\\a.mp4"))
        assertEquals("相册 <路径>", FeedbackSanitizer.sanitize("相册 /data/user/0/app/files/clip.mp4"))
        assertEquals("看<链接>", FeedbackSanitizer.sanitize("看https://example.com/x?a=1"))
        assertEquals("导入<链接>", FeedbackSanitizer.sanitize("导入content://media/external/video/media/12"))
        assertEquals("联系<邮箱>", FeedbackSanitizer.sanitize("联系someone@example.com"))
        assertEquals("电话<手机号>", FeedbackSanitizer.sanitize("电话13812345678"))
        assertEquals("座机<手机号>", FeedbackSanitizer.sanitize("座机010-12345678"))
        // 校名特征会连同前置词一并替换为占位符（宁多勿漏）
        assertEquals("<校名>读书", FeedbackSanitizer.sanitize("我在某某科技大学读书"))
        assertEquals("和***一起拍", FeedbackSanitizer.sanitize("和张三一起拍", extraBlockedTerms = listOf("张三")))
        assertEquals("普通文本不受影响 12345", FeedbackSanitizer.sanitize("普通文本不受影响 12345"))

        assertTrue(FeedbackSanitizer.containsSensitivePattern("路径 /sdcard/x.mp4"))
        assertFalse(FeedbackSanitizer.containsSensitivePattern("希望增加更多转场"))
        assertTrue(FeedbackSanitizer.looksLikePath("/storage/emulated/0/x.mp4"))
        assertFalse(FeedbackSanitizer.looksLikePath("<路径>"))
    }

    // ------------------------------------------------------------------ exporter

    @Test
    fun `csv export is escaped sanitized and keeps anonymous columns`() {
        val store = FeedbackPanelStore()
        store.addFeedback(
            input(5, scene = "城市旅行", suggestion = "很好, \"建议\"增加模板；素材在 /storage/emulated/0/DCIM/a.mp4，联系 a.b@c.com"),
            context()
        )
        store.addComparison("日常记录", arm(), arm(material = 9, waste = 2, minutes = 45, finished = false, score = 3))

        val csv = FeedbackPanelExporter.buildFeedbackCsv(store.snapshot().feedbacks)
        val lines = csv.trim().lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].startsWith("id,created_at,overall_satisfaction,shooting_guidance_useful"))
        assertTrue(lines[1].contains("\"很好, \"\"建议\"\"增加模板"))
        assertFalse("导出内容不得包含原始本机路径", csv.contains("/storage/emulated/0"))
        assertFalse("导出内容不得包含邮箱", csv.contains("a.b@c.com"))
        assertTrue(csv.contains("<路径>"))
        // Pixel 7,14,0.11.0,yes,成功 3,失败 1,P50 10000,P95 10000(n=3 最近秩),实时导演 1,遥测 2
        assertTrue(csv.contains("Pixel 7,14,0.11.0,yes,3,1,10000,10000,1,2"))
        assertTrue(csv.contains("有用,符合,不打扰,是"))

        val cmpCsv = FeedbackPanelExporter.buildComparisonCsv(store.snapshot().comparisons)
        assertEquals(2, cmpCsv.trim().lines().size)
        assertTrue(cmpCsv.contains("日常记录,6,1,20,yes,4,9,2,45,no,3"))
    }

    @Test
    fun `markdown report contains key metrics sections and no raw sensitive data`() {
        val store = FeedbackPanelStore()
        store.addFeedback(input(5, scene = "美食探店", suggestion = "门头在 C:\\Users\\someone\\shop.jpg 拍的"), context(apiKey = false))
        store.addFeedback(input(3, scene = "城市旅行"), context(apiKey = false))
        store.addComparison("美食探店", arm(), arm(material = 8, waste = 4, minutes = 40, score = 2))

        val md = FeedbackPanelExporter.buildMarkdownReport(store.snapshot(), generatedAtMs = 0L)
        assertTrue(md.contains("# CueLens 体验反馈与对照评测汇总报告"))
        assertTrue(md.contains("| 试用反馈样本数 | 2 |"))
        assertTrue(md.contains("| 满意度均分（1–5） | 4.00 |"))
        assertTrue(md.contains("| NPS（5 分=推荐者，4 分=中立，≤3 分=贬损者） | +0 |"))
        assertTrue(md.contains("| 拍摄引导是否有用（正向占比） | 100.0% | 2 |"))
        assertTrue(md.contains("| 废片率 | 16.7% | 50.0% | -33.3 pt |"))
        assertTrue(md.contains("总耗时 P50 / P95（分钟） | 20 / 20 | 40 / 40 | 耗时节省 50.0%"))
        assertTrue(md.contains("## 5. 数据说明与已知限制"))
        assertFalse("Markdown 不得包含 Windows 原始路径", md.contains("C:\\Users"))
        assertTrue(md.contains("<路径>"))

        val emptyReport = FeedbackPanelExporter.buildMarkdownReport(FeedbackPanelSnapshot(), 0L)
        assertTrue(emptyReport.contains("| 试用反馈样本数 | 0 |"))
        assertTrue(emptyReport.contains("样本不足") || emptyReport.contains("| — |"))
    }

    @Test
    fun `exporter helpers format durations percent and markdown cells`() {
        assertEquals("12.3 s", FeedbackPanelExporter.formatDurationMs(12_340L))
        assertEquals("2 m 05 s", FeedbackPanelExporter.formatDurationMs(125_000L))
        assertEquals("—", FeedbackPanelExporter.percent(null))
        assertEquals("50.0%", FeedbackPanelExporter.percent(50f))
        assertEquals("a \\| b", FeedbackPanelExporter.mdCell("a | b"))
        assertEquals("—", FeedbackPanelExporter.mdCell("   "))
        assertEquals("\"a,\"\"b\"\"c\"", FeedbackPanelExporter.csvEscape("a,\"b\"c"))
        assertEquals("plain", FeedbackPanelExporter.csvEscape("plain"))
    }

    // ------------------------------------------------------------------ invite policy / parser / context

    @Test
    fun `invite policy respects consent muted feedback count and soft dismiss limit`() {
        assertTrue(FeedbackInvitePolicy.shouldInviteAfterExport(false, false, 0, 0))
        assertFalse("已同意不再邀请", FeedbackInvitePolicy.shouldInviteAfterExport(true, false, 0, 0))
        assertFalse("已提交过反馈不再邀请", FeedbackInvitePolicy.shouldInviteAfterExport(false, false, 1, 0))
        assertFalse("不再提示", FeedbackInvitePolicy.shouldInviteAfterExport(false, true, 0, 0))
        assertFalse("稍后次数达上限", FeedbackInvitePolicy.shouldInviteAfterExport(false, false, 0, 2))
        assertTrue(FeedbackInvitePolicy.shouldInviteAfterExport(false, false, 0, 1))
    }

    @Test
    fun `comparison form parser validates ranges`() {
        assertNull(ComparisonFormParser.parseArm("", "", "", true, 4))
        assertNull("废片数 > 素材数", ComparisonFormParser.parseArm("3", "4", "10", true, 4))
        assertNull("评分缺失", ComparisonFormParser.parseArm("3", "1", "10", true, null))
        assertNull("评分越界", ComparisonFormParser.parseArm("3", "1", "10", true, 6))
        assertNull("非数字", ComparisonFormParser.parseArm("abc", "1", "10", true, 4))
        val arm = ComparisonFormParser.parseArm("5", "", "0", false, 3)
        requireNotNull(arm)
        assertEquals(0, arm.wasteCount)
        assertEquals(0, arm.totalMinutes)
        assertFalse(arm.finished)
    }

    @Test
    fun `anonymous context builder summarises telemetry without identifying fields`() {
        val ctx = AnonymousContextBuilder.build(
            deviceModel = " Pixel 7 ",
            androidVersion = "14",
            appVersionName = "0.11.0",
            hasApiKey = true,
            exportSuccessCount = 2,
            exportFailCount = -1,
            exportDurationSamplesMs = listOf(30_000L, 10_000L, 20_000L),
            telemetryRecords = listOf(telemetry("LIVE_DIRECTOR_VLM"), telemetry("LIVE_DIRECTOR_VLM"), telemetry("MEDIA3_EXPORT"))
        )
        assertEquals("Pixel 7", ctx.deviceModel)
        assertEquals(2, ctx.exportSuccessCount)
        assertEquals("负数夹取为 0", 0, ctx.exportFailCount)
        assertEquals(20_000L, ctx.exportDurationP50Ms)
        assertEquals("n = 3 时最近秩 P95 取 sorted[1]", 20_000L, ctx.exportDurationP95Ms)
        assertEquals(2, ctx.liveDirectorCallCount)
        assertEquals(3, ctx.telemetryRecordCount)
        // 匿名环境对象不得出现路径 / 账号 / IMEI 等可识别字段
        val fields = ctx.javaClass.declaredFields.map { it.name.lowercase() }
        assertFalse(fields.any { it.contains("path") || it.contains("user") || it.contains("account") || it.contains("imei") || it.contains("email") })
        assertTrue(FeedbackPanelExporter.formatDateTime(0L).matches(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}")))
    }
}
