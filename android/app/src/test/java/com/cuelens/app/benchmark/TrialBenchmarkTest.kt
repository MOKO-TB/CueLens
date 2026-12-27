package com.cuelens.app.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class TrialBenchmarkTest {

    private val t10 = "0.17.1-t10"

    private fun record(
        session: String = "S001",
        participant: String = "P01",
        source: TrialSampleSource = TrialSampleSource.REAL,
        arm: TrialArm = TrialArm.CURRENT,
        scenario: TrialScenario = TrialScenario.SCENE_A,
        order: TrialOrder = TrialOrder.AB,
        task: TrialTaskType = TrialTaskType.COMPLETE_FIVE_SHOTS,
        experience: EditingExperience = EditingExperience.SOME,
        ordinal: Int = 1,
        startedAtMs: Long = 1_700_000_000_000L,
        durationMs: Long = 10_000L,
        completed: Boolean = true,
        helpCount: Int = 0,
        undoCount: Int = 0,
        abandon: AbandonReason = AbandonReason.NONE,
        primaryError: TrialErrorCategory = TrialErrorCategory.NONE,
        wrongSelection: Int = 0,
        falseAlert: Int = 0,
        finalFile: FinalFileStatus = FinalFileStatus.NOT_APPLICABLE,
        queriesWithUsableClip: Int? = null,
        top3HitCount: Int? = null,
        noMatchQueryCount: Int? = null,
        noMatchFalseRecommendationCount: Int? = null,
        noMatchExitFailureCount: Int? = null,
        requiredGoalCount: Int? = null,
        missingGoalAfterLeaveCount: Int? = null,
        recommendedClipCount: Int? = null,
        retainedRecommendationCount: Int? = null,
        manualAdjustedRecommendationCount: Int? = null,
        annotatedRiskCount: Int? = null,
        promptedRiskCount: Int? = null,
        correctPromptCount: Int? = null,
        totalPromptCount: Int? = null
    ) = TrialBenchmarkRecord(
        id = 0L,
        sessionCode = session,
        participantCode = participant,
        sampleSource = source,
        arm = arm,
        appVersion = t10,
        scenario = scenario,
        order = order,
        taskType = task,
        editingExperience = experience,
        attemptOrdinal = ordinal,
        startedAtMs = startedAtMs,
        durationMs = durationMs,
        completed = completed,
        helpCount = helpCount,
        undoCount = undoCount,
        abandonReason = abandon,
        primaryError = primaryError,
        wrongSelectionCount = wrongSelection,
        falseAlertCount = falseAlert,
        finalFileStatus = finalFile,
        queriesWithUsableClip = queriesWithUsableClip,
        top3HitCount = top3HitCount,
        noMatchQueryCount = noMatchQueryCount,
        noMatchFalseRecommendationCount = noMatchFalseRecommendationCount,
        noMatchExitFailureCount = noMatchExitFailureCount,
        requiredGoalCount = requiredGoalCount,
        missingGoalAfterLeaveCount = missingGoalAfterLeaveCount,
        recommendedClipCount = recommendedClipCount,
        retainedRecommendationCount = retainedRecommendationCount,
        manualAdjustedRecommendationCount = manualAdjustedRecommendationCount,
        annotatedRiskCount = annotatedRiskCount,
        promptedRiskCount = promptedRiskCount,
        correctPromptCount = correctPromptCount,
        totalPromptCount = totalPromptCount
    )

    // ------------------------------------------------------------------ consent / store

    @Test
    fun `store records only after explicit consent and supports view delete clear`() {
        val store = TrialBenchmarkStore()
        assertNull("默认未同意时不得记录", store.addRecord(record()))
        assertTrue(store.snapshot().records.isEmpty())

        store.setRecordingConsent(true)
        assertNull("不合法的会话编号不得入库", store.addRecord(record(session = "bad")))
        val first = store.addRecord(record())
        assertNotNull(first)
        assertEquals(1L, first!!.id)
        assertNull("不合法记录不得入库", store.addRecord(record(participant = "P1")))
        val second = store.addRecord(record(session = "S002", participant = "P02"))
        assertEquals(2L, second!!.id)
        assertEquals(2, store.snapshot().records.size)

        assertTrue(store.updateRecord(first.copy(durationMs = 12_000L)))
        assertEquals(12_000L, store.snapshot().records.first().durationMs)
        assertFalse("更新不存在的记录应失败", store.updateRecord(first.copy(id = 99L)))

        assertTrue(store.deleteRecord(first.id))
        assertEquals(1, store.snapshot().records.size)

        // 撤回同意后停止新增，但已有记录保留，仍可查看/删除
        store.setRecordingConsent(false)
        assertNull(store.addRecord(record(session = "S003")))
        assertEquals(1, store.snapshot().records.size)
        assertTrue(store.deleteRecord(second.id))
        assertTrue(store.snapshot().records.isEmpty())

        store.setRecordingConsent(true)
        store.addRecord(record())
        store.setMediaSharingConsent(true)
        store.clearAll()
        val snap = store.snapshot()
        assertTrue(snap.records.isEmpty())
        assertFalse("一键清除同时撤回记录同意", snap.recordingConsent)
        assertFalse("一键清除同时撤回原片/截图分享同意", snap.mediaSharingConsent)
        assertEquals(1L, snap.nextId)
    }

    @Test
    fun `record validation rejects out of range and partial count groups`() {
        assertTrue(record().isValid)
        assertFalse("会话编号必须 S+数字", record(session = "P01").isValid)
        assertFalse("参与者编号必须 P+两位数字", record(participant = "P001").isValid)
        assertFalse("版本标签不得含空格", record().copy(appVersion = "0.17.1 task10").isValid)
        assertFalse("未完成必须有放弃原因", record(completed = false, abandon = AbandonReason.NONE).isValid)
        assertFalse("已完成不得同时有放弃原因", record(completed = true, abandon = AbandonReason.TIME_LIMIT).isValid)
        assertFalse("未完成不得标记可播放成片", record(completed = false, abandon = AbandonReason.TIME_LIMIT, finalFile = FinalFileStatus.CREATED_PLAYABLE).isValid)
        assertFalse("前三名命中数不得超过分母", record(queriesWithUsableClip = 2, top3HitCount = 3).isValid)
        assertFalse("只填分母不填分子应拒绝", record(queriesWithUsableClip = 2, top3HitCount = null).isValid)
        assertFalse("只填分子不填分母应拒绝", record(queriesWithUsableClip = null, top3HitCount = 2).isValid)
        assertFalse("无匹配计数组需填全", record(noMatchQueryCount = 2, noMatchFalseRecommendationCount = 0, noMatchExitFailureCount = null).isValid)
        assertFalse("无匹配错误推荐不得超过查询数", record(noMatchQueryCount = 1, noMatchFalseRecommendationCount = 2, noMatchExitFailureCount = 0).isValid)
        assertFalse("漏拍数不得超过必需目标数", record(requiredGoalCount = 2, missingGoalAfterLeaveCount = 3).isValid)
        assertFalse("保留推荐数不得超过展示素材数", record(recommendedClipCount = 2, retainedRecommendationCount = 3, manualAdjustedRecommendationCount = 0).isValid)
        assertFalse("手动调整数不得超过展示素材数", record(recommendedClipCount = 2, retainedRecommendationCount = 1, manualAdjustedRecommendationCount = 3).isValid)
        assertFalse("正确提示不得超过总提示数", record(annotatedRiskCount = 5, promptedRiskCount = 5, correctPromptCount = 6, totalPromptCount = 5).isValid)
        assertFalse("正确提示不得超过标注风险数", record(annotatedRiskCount = 2, promptedRiskCount = 3, correctPromptCount = 3, totalPromptCount = 4).isValid)
        // 误报使“已提示风险数 / 已标注风险数”可以大于 100%（5 / 4），只要正确提示仍不超过标注风险
        assertTrue(record(annotatedRiskCount = 4, promptedRiskCount = 5, correctPromptCount = 3, totalPromptCount = 6).isValid)
        assertFalse("负数计数应拒绝", record().copy(helpCount = -1).isValid)
    }

    @Test
    fun `codec round trips snapshot tolerates corrupt entries and exposes no identifying fields`() {
        val store = TrialBenchmarkStore()
        store.setRecordingConsent(true)
        store.setMediaSharingConsent(true)
        store.addRecord(record(
            task = TrialTaskType.CONFIRM_AND_EXPORT,
            finalFile = FinalFileStatus.CREATED_PLAYABLE,
            queriesWithUsableClip = 2,
            top3HitCount = 2
        ))
        val json = TrialBenchmarkCodec.encode(store.snapshot())
        assertTrue(json.contains("S001"))
        assertTrue(json.contains("\"recordingConsent\":true"))
        assertFalse(json.contains("/storage/"))
        assertFalse(json.contains("sample.mp4"))
        assertEquals(store.snapshot(), TrialBenchmarkCodec.decode(json))

        val tolerant = TrialBenchmarkCodec.decode(
            """{"recordingConsent":true,"nextId":9,"records":[
                {"id":1,"sessionCode":"bad","participantCode":"P01","sampleSource":"REAL","arm":"CURRENT","appVersion":"$t10","scenario":"SCENE_A","order":"AB","taskType":"TOOL_SMOKE","editingExperience":"SOME","attemptOrdinal":1,"startedAtMs":1,"durationMs":1000,"completed":true,"helpCount":0,"undoCount":0,"abandonReason":"NONE","primaryError":"NONE","finalFileStatus":"NOT_APPLICABLE"},
                {"id":2,"sessionCode":"S002","participantCode":"P02","sampleSource":"INTERNAL","arm":"CURRENT","appVersion":"$t10","scenario":"SCENE_A","order":"AB","taskType":"TOOL_SMOKE","editingExperience":"NONE","attemptOrdinal":1,"startedAtMs":1,"durationMs":1500,"completed":true,"helpCount":0,"undoCount":0,"abandonReason":"NONE","primaryError":"NONE","finalFileStatus":"NOT_APPLICABLE"}
            ]}"""
        )
        assertEquals(1, tolerant.records.size)
        assertEquals("S002", tolerant.records.single().sessionCode)
        assertTrue(tolerant.recordingConsent)
        assertEquals(9L, tolerant.nextId)
        assertEquals(TrialBenchmarkSnapshot(), TrialBenchmarkCodec.decode("not json"))
        assertEquals(TrialBenchmarkSnapshot(), TrialBenchmarkCodec.decode(null))

        val fields = TrialBenchmarkRecord::class.java.declaredFields.map { it.name.lowercase() }
        listOf("quote", "text", "path", "location", "device", "email", "phone", "name", "imei", "account")
            .forEach { forbidden ->
                assertFalse("匿名记录不应包含字段 $forbidden", fields.any { it.contains(forbidden) })
            }
    }

    // ------------------------------------------------------------------ known record hand check

    @Test
    fun `one known record is hand checked in csv and markdown export`() {
        // 手算基准（仅此一条已知构造记录）：
        // 无帮助导出 1/1=100.0%；前三名 3/4=75.0%；无匹配错误推荐 1/2=50.0%；无匹配无法退出 1/2=50.0%；
        // 收工漏拍 1/5=20.0%；缺口补齐本记录不适用（非“处理一处缺口”任务）→ 待实测；
        // 推荐采用 2/3=66.7%；手动调整 1/3=33.3%；
        // 原意正确提示 3/6=50.0%；风险提示 5/4=125.0%；提示精确 3/5=60.0%。
        val known = record(
            session = "S001",
            participant = "P01",
            source = TrialSampleSource.REAL,
            arm = TrialArm.CURRENT,
            task = TrialTaskType.CONFIRM_AND_EXPORT,
            durationMs = 12_500L,
            completed = true,
            helpCount = 0,
            finalFile = FinalFileStatus.CREATED_PLAYABLE,
            queriesWithUsableClip = 4,
            top3HitCount = 3,
            noMatchQueryCount = 2,
            noMatchFalseRecommendationCount = 1,
            noMatchExitFailureCount = 1,
            requiredGoalCount = 5,
            missingGoalAfterLeaveCount = 1,
            recommendedClipCount = 3,
            retainedRecommendationCount = 2,
            manualAdjustedRecommendationCount = 1,
            annotatedRiskCount = 4,
            promptedRiskCount = 5,
            correctPromptCount = 3,
            totalPromptCount = 6
        )
        assertTrue(known.isValid)
        val snapshot = TrialBenchmarkSnapshot(recordingConsent = true, records = listOf(known.copy(id = 1L)))

        // —— CSV：逐列核对 36 列 ——
        val csv = TrialBenchmarkExporter.buildRecordsCsv(snapshot)
        val lines = csv.trim().lines()
        assertEquals(2, lines.size)
        assertEquals(TrialBenchmarkExporter.CSV_HEADER, lines[0])
        assertEquals(36, lines[0].split(",").size)
        val cells = lines[1].split(",")
        assertEquals(36, cells.size)
        assertEquals(
            listOf(
                "1", "S001", "P01", "REAL", "CURRENT", t10, "SCENE_A", "AB", "CONFIRM_AND_EXPORT",
                "SOME", "1", "1700000000000", "1700000012500", "12500", "true", "0", "0", "NONE", "NONE",
                "0", "0", "CREATED_PLAYABLE", "4", "3", "2", "1", "1", "5", "1", "3", "2", "1", "4", "5", "3", "6"
            ),
            cells
        )

        // —— Markdown：逐项核对指标表与任务表 ——
        val md = TrialBenchmarkExporter.buildMarkdownReport(snapshot, generatedAtMs = 0L)
        assertTrue(md.contains("| 无帮助导出率 | 真实用户 | 当前版 | 1 | 1 | 1 | 100.0% |"))
        assertTrue(md.contains("| 无帮助导出率 | 真实用户 | 旧版/手工基线 | 0 | 0 | 0 | 待实测 |"))
        assertTrue(md.contains("| 前三名命中率 | 真实用户 | 当前版 | 1 | 3 | 4 | 75.0% |"))
        assertTrue(md.contains("| 无匹配查询错误推荐率 | 真实用户 | 当前版 | 1 | 1 | 2 | 50.0% |"))
        assertTrue(md.contains("| 无匹配查询无法顺利退出率 | 真实用户 | 当前版 | 1 | 1 | 2 | 50.0% |"))
        assertTrue(md.contains("| 收工漏拍率 | 真实用户 | 当前版 | 1 | 1 | 5 | 20.0% |"))
        assertTrue(md.contains("| 缺口任务真实补齐率 | 真实用户 | 当前版 | 0 | 待实测 | 待实测 | 待实测 |"))
        assertTrue(md.contains("| 推荐采用率 | 真实用户 | 当前版 | 1 | 2 | 3 | 66.7% |"))
        assertTrue(md.contains("| 推荐手动调整率 | 真实用户 | 当前版 | 1 | 1 | 3 | 33.3% |"))
        assertTrue(md.contains("| 原意检查正确提示率 | 真实用户 | 当前版 | 1 | 3 | 6 | 50.0% |"))
        assertTrue(md.contains("| 原意检查风险提示率 | 真实用户 | 当前版 | 1 | 5 | 4 | 125.0% |"))
        assertTrue(md.contains("| 原意检查提示精确率（辅助） | 真实用户 | 当前版 | 1 | 3 | 5 | 60.0% |"))
        assertTrue(md.contains("| 真实用户 | 确认并导出 | 当前版 | 1 | 1 | 100.0% | 12.5 s | 12.5 s ～ 12.5 s |"))
        assertTrue(md.contains("真实用户记录数：1"))
        assertTrue(md.contains("## 8. 配对耗时差（按参与者 × 任务）"))
        assertTrue(md.contains("| 真实用户 | 全部正式任务 | 0 | 待实测 | 待实测 | 待实测 | 待实测 | 0 | 待实测 | 待实测 |"))
    }

    // ------------------------------------------------------------------ pairing / source separation

    @Test
    fun `paired duration difference task stats and source separation follow hand calculation`() {
        // 真实用户：P01 先旧后新（AB），P02 先新后旧（BA），各任务两臂各一次。
        val real = listOf(
            record(participant = "P01", order = TrialOrder.AB, task = TrialTaskType.COMPLETE_FIVE_SHOTS, scenario = TrialScenario.SCENE_A, arm = TrialArm.BASELINE, ordinal = 1, durationMs = 60_000L),
            record(participant = "P01", order = TrialOrder.AB, task = TrialTaskType.COMPLETE_FIVE_SHOTS, scenario = TrialScenario.SCENE_B, arm = TrialArm.CURRENT, ordinal = 2, durationMs = 45_000L),
            record(participant = "P01", order = TrialOrder.AB, task = TrialTaskType.FIND_QUOTE_PICTURE, scenario = TrialScenario.SCENE_A, arm = TrialArm.BASELINE, ordinal = 1, durationMs = 30_000L),
            record(participant = "P01", order = TrialOrder.AB, task = TrialTaskType.FIND_QUOTE_PICTURE, scenario = TrialScenario.SCENE_B, arm = TrialArm.CURRENT, ordinal = 2, durationMs = 8_000L, queriesWithUsableClip = 2, top3HitCount = 2, noMatchQueryCount = 1, noMatchFalseRecommendationCount = 0, noMatchExitFailureCount = 0),
            record(participant = "P02", order = TrialOrder.BA, task = TrialTaskType.COMPLETE_FIVE_SHOTS, scenario = TrialScenario.SCENE_A, arm = TrialArm.CURRENT, ordinal = 1, durationMs = 52_000L, completed = false, helpCount = 2, abandon = AbandonReason.TIME_LIMIT, primaryError = TrialErrorCategory.NAVIGATION_LOST),
            record(participant = "P02", order = TrialOrder.BA, task = TrialTaskType.COMPLETE_FIVE_SHOTS, scenario = TrialScenario.SCENE_B, arm = TrialArm.BASELINE, ordinal = 2, durationMs = 80_000L, helpCount = 1),
            record(participant = "P02", order = TrialOrder.BA, task = TrialTaskType.HANDLE_GAP, scenario = TrialScenario.SCENE_A, arm = TrialArm.CURRENT, ordinal = 1, durationMs = 12_000L, requiredGoalCount = 1, missingGoalAfterLeaveCount = 0),
            record(participant = "P02", order = TrialOrder.BA, task = TrialTaskType.HANDLE_GAP, scenario = TrialScenario.SCENE_B, arm = TrialArm.BASELINE, ordinal = 2, durationMs = 25_000L, completed = false, helpCount = 1, abandon = AbandonReason.CONFUSED, primaryError = TrialErrorCategory.NAVIGATION_LOST, requiredGoalCount = 1, missingGoalAfterLeaveCount = 1)
        )
        // 内部样本：只有旧版记录（未配对），另有一条工具试跑记录只进概况。
        val internal = listOf(
            record(session = "S002", participant = "P03", source = TrialSampleSource.INTERNAL, order = TrialOrder.AB, arm = TrialArm.BASELINE, ordinal = 1, durationMs = 40_000L),
            record(session = "S002", participant = "P03", source = TrialSampleSource.INTERNAL, task = TrialTaskType.TOOL_SMOKE, arm = TrialArm.CURRENT, ordinal = 1, durationMs = 1_500L)
        )
        val summary = TrialBenchmarkAggregator.aggregate(
            TrialBenchmarkSnapshot(recordingConsent = true, records = real + internal),
            generatedAtMs = 0L
        )

        assertEquals(10, summary.totalRecords)
        assertEquals(9, summary.formalTaskRecords)
        assertEquals(8, summary.realUserRecords)

        val realOverview = summary.sourceOverviews.first { it.source == TrialSampleSource.REAL }
        assertEquals(8, realOverview.totalRecords)
        assertEquals(8, realOverview.formalAttempts)
        assertEquals(2, realOverview.participantCount)
        assertEquals(4, realOverview.baselineAttempts)
        assertEquals(4, realOverview.currentAttempts)
        val internalOverview = summary.sourceOverviews.first { it.source == TrialSampleSource.INTERNAL }
        assertEquals(2, internalOverview.totalRecords)
        assertEquals(1, internalOverview.formalAttempts)
        assertEquals(1, internalOverview.toolSmokeRecords)
        val constructedOverview = summary.sourceOverviews.first { it.source == TrialSampleSource.CONSTRUCTED }
        assertEquals(0, constructedOverview.totalRecords)
        assertTrue(constructedOverview.versionLabels.isEmpty())

        // 前三名命中：真实/当前 2/2=100.0%；真实/旧版无检索计数 → 待实测
        val top3 = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_SEARCH_TOP3, TrialSampleSource.REAL, TrialArm.CURRENT).result
        assertEquals(2, top3.numerator)
        assertEquals(2, top3.denominator)
        assertEquals(100.0, top3.percent!!, 0.0001)
        assertFalse(summary.metricRowsFor(TrialBenchmarkAggregator.KEY_SEARCH_TOP3, TrialSampleSource.REAL, TrialArm.BASELINE).result.hasData)

        // 收工漏拍（按臂）：当前版 0/1=0.0%（P02 缺口任务已真实补齐）；旧版 1/1=100.0%（离场后仍缺）
        val missedCurrent = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_AFTER_LEAVE_MISSED, TrialSampleSource.REAL, TrialArm.CURRENT).result
        assertEquals(0, missedCurrent.numerator)
        assertEquals(1, missedCurrent.denominator)
        assertEquals(0.0, missedCurrent.percent!!, 0.0001)
        val missedBaseline = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_AFTER_LEAVE_MISSED, TrialSampleSource.REAL, TrialArm.BASELINE).result
        assertEquals(1, missedBaseline.numerator)
        assertEquals(1, missedBaseline.denominator)
        assertEquals(100.0, missedBaseline.percent!!, 0.0001)
        val gapCurrent = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_GAP_TRULY_FILLED, TrialSampleSource.REAL, TrialArm.CURRENT).result
        assertEquals(1, gapCurrent.numerator)
        assertEquals(1, gapCurrent.denominator)
        val gapBaseline = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_GAP_TRULY_FILLED, TrialSampleSource.REAL, TrialArm.BASELINE).result
        assertEquals(0, gapBaseline.numerator)
        assertEquals(1, gapBaseline.denominator)
        assertEquals(0.0, gapBaseline.percent!!, 0.0001)
        // 无原意/推荐/导出数据时保持“待实测”，不生成 0.0%
        assertNull(summary.metricRowsFor(TrialBenchmarkAggregator.KEY_INTENT_CORRECT, TrialSampleSource.REAL, TrialArm.CURRENT).result.percent)
        assertFalse(summary.metricRowsFor(TrialBenchmarkAggregator.KEY_RECOMMEND_ADOPTED, TrialSampleSource.REAL, TrialArm.CURRENT).result.hasData)
        assertEquals("待实测", summary.metricRowsFor(TrialBenchmarkAggregator.KEY_EXPORT_UNASSISTED, TrialSampleSource.REAL, TrialArm.CURRENT).result.percentText())

        // 配对：P01/P02 共 4 对（P03 只有旧版 → 1 组未配对）
        assertEquals(4, summary.pairedDetails.size)
        assertEquals(1, summary.unpairedGroupCount)
        assertEquals(
            listOf(-15_000L, -22_000L, -28_000L, -13_000L),
            summary.pairedDetails.map { it.diffMs }
        )
        val realAll = summary.pairedStats.first { it.source == TrialSampleSource.REAL && it.taskType == null }
        assertEquals(4, realAll.pairCount)
        // 旧版中位 (30+60)/2=45.0s；当前版中位 (12+45)/2=28.5s；差值中位 (-22-15)/2=-18.5s；范围 -28.0～-13.0s
        assertEquals(45_000.0, realAll.baselineMedianMs!!, 0.001)
        assertEquals(28_500.0, realAll.currentMedianMs!!, 0.001)
        assertEquals(-18_500.0, realAll.diffMedianMs!!, 0.001)
        assertEquals(-28_000L, realAll.diffMinMs)
        assertEquals(-13_000L, realAll.diffMaxMs)
        // 两臂均完成：P01 的 COMPLETE 与 FIND 两对 → 中位 (-15-22)/2=-18.5s，范围 -22.0～-15.0s
        assertEquals(2, realAll.bothCompletedCount)
        assertEquals(-18_500.0, realAll.bothCompletedDiffMedianMs!!, 0.001)
        assertEquals(-22_000L, realAll.bothCompletedDiffMinMs)
        assertEquals(-15_000L, realAll.bothCompletedDiffMaxMs)

        val completePairs = summary.pairedStats.first { it.source == TrialSampleSource.REAL && it.taskType == TrialTaskType.COMPLETE_FIVE_SHOTS }
        assertEquals(2, completePairs.pairCount)
        // 旧版 (60+80)/2=70.0s；当前版 (45+52)/2=48.5s；差值中位 (-28-15)/2=-21.5s
        assertEquals(70_000.0, completePairs.baselineMedianMs!!, 0.001)
        assertEquals(48_500.0, completePairs.currentMedianMs!!, 0.001)
        assertEquals(-21_500.0, completePairs.diffMedianMs!!, 0.001)
        assertEquals(1, completePairs.bothCompletedCount)
        assertEquals(-15_000.0, completePairs.bothCompletedDiffMedianMs!!, 0.001)

        val internalAll = summary.pairedStats.first { it.source == TrialSampleSource.INTERNAL && it.taskType == null }
        assertEquals(0, internalAll.pairCount)
        assertNull(internalAll.diffMedianMs)

        // 任务统计（保留失败样本）：真实/当前/完成五镜 2 次尝试、1 次完成 = 50.0%，耗时中位 (45+52)/2=48.5s
        val completeCurrent = summary.taskStats.first {
            it.source == TrialSampleSource.REAL && it.taskType == TrialTaskType.COMPLETE_FIVE_SHOTS && it.arm == TrialArm.CURRENT
        }.stat
        assertEquals(2, completeCurrent.attempts)
        assertEquals(1, completeCurrent.completed)
        assertEquals(50.0, completeCurrent.completionRatePercent!!, 0.0001)
        assertEquals(48_500.0, completeCurrent.medianDurationMs!!, 0.001)
        assertEquals(45_000L, completeCurrent.minDurationMs)
        assertEquals(52_000L, completeCurrent.maxDurationMs)

        // 第一次无帮助操作：P01 旧版两次 + P02 当前 HANDLE_GAP 一次（P02 当前完成五镜 help=2 不计）
        val firstCompleteBaseline = summary.firstUnassistedTaskStats.first {
            it.source == TrialSampleSource.REAL && it.taskType == TrialTaskType.COMPLETE_FIVE_SHOTS && it.arm == TrialArm.BASELINE
        }.stat
        assertEquals(1, firstCompleteBaseline.attempts)
        assertEquals(60_000L, firstCompleteBaseline.minDurationMs)
        val firstCompleteCurrent = summary.firstUnassistedTaskStats.first {
            it.source == TrialSampleSource.REAL && it.taskType == TrialTaskType.COMPLETE_FIVE_SHOTS && it.arm == TrialArm.CURRENT
        }.stat
        assertEquals(0, firstCompleteCurrent.attempts)

        // 失败样本：真实/当前 4 次尝试 1 次未完成（TIME_LIMIT / NAVIGATION_LOST）
        val failCurrent = summary.failureRows.first { it.source == TrialSampleSource.REAL && it.arm == TrialArm.CURRENT }
        assertEquals(4, failCurrent.attempts)
        assertEquals(1, failCurrent.notCompleted)
        assertEquals(1, failCurrent.abandonCounts[AbandonReason.TIME_LIMIT])
        assertEquals(1, failCurrent.primaryErrorCounts[TrialErrorCategory.NAVIGATION_LOST])

        // 导出文本：配对表与失败样本均按手算结果呈现
        val md = TrialBenchmarkExporter.buildMarkdownReport(
            TrialBenchmarkSnapshot(recordingConsent = true, records = real + internal), generatedAtMs = 0L
        )
        assertTrue(md.contains("| 真实用户 | 全部正式任务 | 4 | 45.0 s | 28.5 s | -18.5 s | -28.0 s ～ -13.0 s | 2 | -18.5 s | -22.0 s ～ -15.0 s |"))
        assertTrue(md.contains("| 真实用户 | 完成五镜 | 2 | 70.0 s | 48.5 s | -21.5 s | -28.0 s ～ -15.0 s | 1 | -15.0 s | -15.0 s ～ -15.0 s |"))
        assertTrue(md.contains("| 真实用户 | 处理一处缺口 | 1 | 25.0 s | 12.0 s | -13.0 s | -13.0 s ～ -13.0 s | 0 | 待实测 | 待实测 |"))
        assertTrue(md.contains("未形成唯一配对的组数：**1**"))
        assertTrue(md.contains("| 真实用户 | 当前版 | 4 | 1 | 达到时限 ×1 | 迷失入口 ×1 | 0 | 0 |"))
        assertTrue(md.contains("| 真实用户 | 完成五镜 | 当前版 | 2 | 1 | 50.0% | 48.5 s | 45.0 s ～ 52.0 s |"))
        // 真实用户来源与构造样本/内部样本分开；构造样本无数据处保持待实测
        assertTrue(md.contains("| 构造样本 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 待实测 |"))
        assertTrue(md.contains("| 收工漏拍率 | 构造样本 | 当前版 | 0 | 待实测 | 待实测 | 待实测 |"))
        assertFalse("内部样本不能计入真实用户重叠指标", md.contains("| 前三名命中率 | 真实用户 | 旧版/手工基线 | 1 |"))
    }

    // ------------------------------------------------------------------ empty / boundary

    @Test
    fun `empty snapshot exports header only csv and pending markdown without fabricated rates`() {
        val empty = TrialBenchmarkSnapshot()
        val csv = TrialBenchmarkExporter.buildRecordsCsv(empty)
        assertEquals(TrialBenchmarkExporter.CSV_HEADER + "\n", csv.replace("\r\n", "\n"))

        val md = TrialBenchmarkExporter.buildMarkdownReport(empty, generatedAtMs = 0L)
        assertTrue(md.contains("# CueLens 真人试用与效果记录汇总报告（匿名）"))
        assertTrue(md.contains("真实用户记录数：0"))
        assertTrue(md.contains("真实用户栏目为「待实测」"))
        assertTrue(md.contains("| 无帮助导出率 | 真实用户 | 当前版 | 0 | 0 | 0 | 待实测 |"))
        assertTrue(md.contains("| 原意检查正确提示率 | 真实用户 | 当前版 | 0 | 待实测 | 待实测 | 待实测 |"))
        assertTrue(md.contains("| 真实用户 | 全部正式任务 | 0 | 待实测 | 待实测 | 待实测 | 待实测 | 0 | 待实测 | 待实测 |"))
        assertTrue(md.contains("暂无配对明细（待实测）"))
        assertTrue(md.contains("## 9. 数据边界与未采集项"))
        assertFalse("空表不得出现编造的百分比", md.contains("0.0%"))
        assertFalse("空表不得出现编造的百分比", md.contains("100.0%"))
    }

    // ------------------------------------------------------------------ form parser

    @Test
    fun `form parser validates anonymous codes groups and export file status`() {
        val base = TrialBenchmarkFormDraft(
            sessionCode = " s001 ",
            participantCode = " p01 ",
            sampleSource = TrialSampleSource.REAL,
            arm = TrialArm.CURRENT,
            appVersion = t10,
            scenario = TrialScenario.SCENE_A,
            order = TrialOrder.AB,
            taskType = TrialTaskType.CONFIRM_AND_EXPORT,
            editingExperience = EditingExperience.SOME,
            attemptOrdinal = 2,
            durationSeconds = "12.5",
            completed = true,
            helpCount = "0",
            undoCount = "1",
            abandonReason = AbandonReason.NONE,
            primaryError = TrialErrorCategory.NONE,
            finalFileStatus = FinalFileStatus.CREATED_PLAYABLE,
            queriesWithUsableClip = "4",
            top3HitCount = "3",
            noMatchQueryCount = "2",
            noMatchFalseRecommendationCount = "1",
            noMatchExitFailureCount = "1",
            requiredGoalCount = "5",
            missingGoalAfterLeaveCount = "1",
            recommendedClipCount = "3",
            retainedRecommendationCount = "2",
            manualAdjustedRecommendationCount = "1",
            annotatedRiskCount = "4",
            promptedRiskCount = "5",
            correctPromptCount = "3",
            totalPromptCount = "6"
        )
        val endedAt = 1_700_000_000_000L
        val result = TrialBenchmarkFormParser.buildRecord(base, endedAt)
        assertTrue(result.error ?: "", result.ok)
        val r = result.record!!
        assertEquals("S001", r.sessionCode)
        assertEquals("P01", r.participantCode)
        assertEquals(12_500L, r.durationMs)
        assertEquals(endedAt - 12_500L, r.startedAtMs)
        assertEquals(1, r.undoCount)
        assertEquals(4, r.queriesWithUsableClip)
        assertEquals(5, r.promptedRiskCount)
        assertTrue(r.isValid)

        assertTrue(TrialBenchmarkFormParser.buildRecord(base.copy(sessionCode = "X1"), endedAt).error!!.contains("匿名会话编号"))
        assertTrue(TrialBenchmarkFormParser.buildRecord(base.copy(finalFileStatus = null), endedAt).error!!.contains("最终文件状态"))
        assertTrue(TrialBenchmarkFormParser.buildRecord(base.copy(queriesWithUsableClip = "4", top3HitCount = ""), endedAt).error!!.contains("前三名命中"))
        assertTrue(TrialBenchmarkFormParser.buildRecord(base.copy(completed = false, abandonReason = AbandonReason.NONE), endedAt).error!!.contains("放弃原因"))
        assertTrue(TrialBenchmarkFormParser.buildRecord(base.copy(durationSeconds = "-1"), endedAt).error!!.contains("耗时"))
        // 可选组全留空：不适用字段存 null；非导出任务 finalFileStatus 缺省为 NOT_APPLICABLE
        val minimal = base.copy(
            taskType = TrialTaskType.COMPLETE_FIVE_SHOTS,
            finalFileStatus = null,
            queriesWithUsableClip = "", top3HitCount = "",
            noMatchQueryCount = "", noMatchFalseRecommendationCount = "", noMatchExitFailureCount = "",
            requiredGoalCount = "", missingGoalAfterLeaveCount = "",
            recommendedClipCount = "", retainedRecommendationCount = "", manualAdjustedRecommendationCount = "",
            annotatedRiskCount = "", promptedRiskCount = "", correctPromptCount = "", totalPromptCount = ""
        )
        val minimalResult = TrialBenchmarkFormParser.buildRecord(minimal, endedAt)
        assertTrue(minimalResult.error ?: "", minimalResult.ok)
        assertNull(minimalResult.record!!.queriesWithUsableClip)
        assertEquals(FinalFileStatus.NOT_APPLICABLE, minimalResult.record!!.finalFileStatus)
    }
}
