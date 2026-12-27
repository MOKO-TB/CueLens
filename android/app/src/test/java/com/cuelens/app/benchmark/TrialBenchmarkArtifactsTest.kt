package com.cuelens.app.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 生成可复现的空白模板与内部试跑样例（仅写入构建目录 `build/trial-benchmark-artifacts/`）。
 * 内部样本是开发者在同一套存储/聚合/导出链路上录入的演练数据，**不是真人效果证据**；
 * 真实用户栏目在导出报告中必须保持「待实测」。
 */
class TrialBenchmarkArtifactsTest {

    private val dir: File = File("build", "trial-benchmark-artifacts").also { it.mkdirs() }
    private val baselineVersion = "0.17.1"
    private val currentVersion = "0.17.1-t10"

    private fun record(
        session: String,
        participant: String,
        source: TrialSampleSource,
        arm: TrialArm,
        scenario: TrialScenario,
        order: TrialOrder,
        task: TrialTaskType,
        ordinal: Int,
        durationMs: Long,
        appVersion: String = if (arm == TrialArm.BASELINE) baselineVersion else currentVersion,
        completed: Boolean = true,
        helpCount: Int = 0,
        undoCount: Int = 0,
        abandon: AbandonReason = if (completed) AbandonReason.NONE else AbandonReason.OTHER,
        primaryError: TrialErrorCategory = TrialErrorCategory.NONE,
        wrongSelection: Int = 0,
        falseAlert: Int = 0,
        finalFile: FinalFileStatus = FinalFileStatus.NOT_APPLICABLE,
        requiredGoalCount: Int? = null,
        missingGoalAfterLeaveCount: Int? = null,
        queriesWithUsableClip: Int? = null,
        top3HitCount: Int? = null,
        noMatchQueryCount: Int? = null,
        noMatchFalseRecommendationCount: Int? = null,
        noMatchExitFailureCount: Int? = null,
        recommendedClipCount: Int? = null,
        retainedRecommendationCount: Int? = null,
        manualAdjustedRecommendationCount: Int? = null
    ) = TrialBenchmarkRecord(
        id = 0L,
        sessionCode = session,
        participantCode = participant,
        sampleSource = source,
        arm = arm,
        appVersion = appVersion,
        scenario = scenario,
        order = order,
        taskType = task,
        editingExperience = EditingExperience.SOME,
        attemptOrdinal = ordinal,
        startedAtMs = 10_000L,
        durationMs = durationMs,
        completed = completed,
        helpCount = helpCount,
        undoCount = undoCount,
        abandonReason = abandon,
        primaryError = primaryError,
        wrongSelectionCount = wrongSelection,
        falseAlertCount = falseAlert,
        finalFileStatus = finalFile,
        requiredGoalCount = requiredGoalCount,
        missingGoalAfterLeaveCount = missingGoalAfterLeaveCount,
        queriesWithUsableClip = queriesWithUsableClip,
        top3HitCount = top3HitCount,
        noMatchQueryCount = noMatchQueryCount,
        noMatchFalseRecommendationCount = noMatchFalseRecommendationCount,
        noMatchExitFailureCount = noMatchExitFailureCount,
        recommendedClipCount = recommendedClipCount,
        retainedRecommendationCount = retainedRecommendationCount,
        manualAdjustedRecommendationCount = manualAdjustedRecommendationCount,
        annotatedRiskCount = null,
        promptedRiskCount = null,
        correctPromptCount = null,
        totalPromptCount = null
    )

    /** 一条已知构造记录：与单测手算口径一致（真实用户数为 0）。 */
    private fun constructedKnownRecord() = TrialBenchmarkRecord(
        id = 1L,
        sessionCode = "S900",
        participantCode = "P90",
        sampleSource = TrialSampleSource.CONSTRUCTED,
        arm = TrialArm.CURRENT,
        appVersion = currentVersion,
        scenario = TrialScenario.SCENE_A,
        order = TrialOrder.AB,
        taskType = TrialTaskType.CONFIRM_AND_EXPORT,
        editingExperience = EditingExperience.SOME,
        attemptOrdinal = 2,
        startedAtMs = 1_700_000_000_000L,
        durationMs = 12_500L,
        completed = true,
        helpCount = 0,
        undoCount = 0,
        abandonReason = AbandonReason.NONE,
        primaryError = TrialErrorCategory.NONE,
        wrongSelectionCount = 0,
        falseAlertCount = 0,
        finalFileStatus = FinalFileStatus.CREATED_PLAYABLE,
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

    /**
     * 内部工具回环演练数据：2 名内部参与者、AB/BA 各一、两个场景、四个正式任务两臂各一次 + 1 条工具试跑。
     * 所有记录来源均为 INTERNAL（非真实用户），数值仅用于验证工具链路与统计口径。
     */
    private fun internalRecords(): List<TrialBenchmarkRecord> = listOf(
        // P01，先旧后新（AB）：旧版场景 A → 当前版场景 B
        record("S101", "P01", TrialSampleSource.INTERNAL, TrialArm.BASELINE, TrialScenario.SCENE_A, TrialOrder.AB, TrialTaskType.COMPLETE_FIVE_SHOTS, 1, 250_000L, undoCount = 2, requiredGoalCount = 5, missingGoalAfterLeaveCount = 2),
        record("S101", "P01", TrialSampleSource.INTERNAL, TrialArm.CURRENT, TrialScenario.SCENE_B, TrialOrder.AB, TrialTaskType.COMPLETE_FIVE_SHOTS, 2, 200_000L, undoCount = 3, requiredGoalCount = 5, missingGoalAfterLeaveCount = 1),
        record("S101", "P01", TrialSampleSource.INTERNAL, TrialArm.BASELINE, TrialScenario.SCENE_A, TrialOrder.AB, TrialTaskType.FIND_QUOTE_PICTURE, 1, 95_000L, helpCount = 1),
        record("S101", "P01", TrialSampleSource.INTERNAL, TrialArm.CURRENT, TrialScenario.SCENE_B, TrialOrder.AB, TrialTaskType.FIND_QUOTE_PICTURE, 2, 26_000L, undoCount = 1, queriesWithUsableClip = 3, top3HitCount = 2, noMatchQueryCount = 1, noMatchFalseRecommendationCount = 0, noMatchExitFailureCount = 0),
        record("S101", "P01", TrialSampleSource.INTERNAL, TrialArm.BASELINE, TrialScenario.SCENE_A, TrialOrder.AB, TrialTaskType.HANDLE_GAP, 1, 80_000L, helpCount = 1, requiredGoalCount = 1, missingGoalAfterLeaveCount = 1),
        record("S101", "P01", TrialSampleSource.INTERNAL, TrialArm.CURRENT, TrialScenario.SCENE_B, TrialOrder.AB, TrialTaskType.HANDLE_GAP, 2, 35_000L, undoCount = 1, requiredGoalCount = 1, missingGoalAfterLeaveCount = 0),
        record("S101", "P01", TrialSampleSource.INTERNAL, TrialArm.BASELINE, TrialScenario.SCENE_A, TrialOrder.AB, TrialTaskType.CONFIRM_AND_EXPORT, 1, 180_000L, undoCount = 1, finalFile = FinalFileStatus.CREATED_PLAYABLE),
        record("S101", "P01", TrialSampleSource.INTERNAL, TrialArm.CURRENT, TrialScenario.SCENE_B, TrialOrder.AB, TrialTaskType.CONFIRM_AND_EXPORT, 2, 75_000L, finalFile = FinalFileStatus.CREATED_PLAYABLE, recommendedClipCount = 2, retainedRecommendationCount = 1, manualAdjustedRecommendationCount = 1),
        // P02，先新后旧（BA）：当前版场景 A → 旧版场景 B
        record("S102", "P02", TrialSampleSource.INTERNAL, TrialArm.CURRENT, TrialScenario.SCENE_A, TrialOrder.BA, TrialTaskType.COMPLETE_FIVE_SHOTS, 1, 185_000L, helpCount = 1, undoCount = 2, wrongSelection = 1, requiredGoalCount = 5, missingGoalAfterLeaveCount = 0),
        record("S102", "P02", TrialSampleSource.INTERNAL, TrialArm.BASELINE, TrialScenario.SCENE_B, TrialOrder.BA, TrialTaskType.COMPLETE_FIVE_SHOTS, 2, 280_000L, helpCount = 2, undoCount = 1, requiredGoalCount = 5, missingGoalAfterLeaveCount = 2),
        record("S102", "P02", TrialSampleSource.INTERNAL, TrialArm.CURRENT, TrialScenario.SCENE_A, TrialOrder.BA, TrialTaskType.FIND_QUOTE_PICTURE, 1, 31_000L, completed = false, abandon = AbandonReason.CONFUSED, primaryError = TrialErrorCategory.FALSE_RECOMMENDATION, helpCount = 1, queriesWithUsableClip = 2, top3HitCount = 1, noMatchQueryCount = 1, noMatchFalseRecommendationCount = 1, noMatchExitFailureCount = 1),
        record("S102", "P02", TrialSampleSource.INTERNAL, TrialArm.BASELINE, TrialScenario.SCENE_B, TrialOrder.BA, TrialTaskType.FIND_QUOTE_PICTURE, 2, 120_000L),
        record("S102", "P02", TrialSampleSource.INTERNAL, TrialArm.CURRENT, TrialScenario.SCENE_A, TrialOrder.BA, TrialTaskType.HANDLE_GAP, 1, 28_000L, requiredGoalCount = 1, missingGoalAfterLeaveCount = 0),
        record("S102", "P02", TrialSampleSource.INTERNAL, TrialArm.BASELINE, TrialScenario.SCENE_B, TrialOrder.BA, TrialTaskType.HANDLE_GAP, 2, 75_000L, completed = false, abandon = AbandonReason.TIME_LIMIT, primaryError = TrialErrorCategory.NAVIGATION_LOST, helpCount = 1, requiredGoalCount = 1, missingGoalAfterLeaveCount = 1),
        record("S102", "P02", TrialSampleSource.INTERNAL, TrialArm.CURRENT, TrialScenario.SCENE_A, TrialOrder.BA, TrialTaskType.CONFIRM_AND_EXPORT, 1, 68_000L, finalFile = FinalFileStatus.CREATED_PLAYABLE, recommendedClipCount = 2, retainedRecommendationCount = 2, manualAdjustedRecommendationCount = 0),
        record("S102", "P02", TrialSampleSource.INTERNAL, TrialArm.BASELINE, TrialScenario.SCENE_B, TrialOrder.BA, TrialTaskType.CONFIRM_AND_EXPORT, 2, 210_000L, completed = false, abandon = AbandonReason.EXPORT_FAILED, primaryError = TrialErrorCategory.EXPORT_FAILED, helpCount = 1, finalFile = FinalFileStatus.NOT_CREATED),
        // 工具内部试跑：只进 CSV 与样本概况，不计入正式指标
        record("S103", "P01", TrialSampleSource.INTERNAL, TrialArm.CURRENT, TrialScenario.SCENE_A, TrialOrder.AB, TrialTaskType.TOOL_SMOKE, 1, 3_000L, falseAlert = 1)
    )

    private fun writeArtifacts(baseName: String, snapshot: TrialBenchmarkSnapshot, generatedAtMs: Long = System.currentTimeMillis()) {
        File(dir, "${baseName}_records.csv").writeText(TrialBenchmarkExporter.buildRecordsCsv(snapshot), Charsets.UTF_8)
        File(dir, "${baseName}_report.md").writeText(
            TrialBenchmarkExporter.buildMarkdownReport(snapshot, generatedAtMs),
            Charsets.UTF_8
        )
    }

    @Test
    fun `generate blank templates known record and internal dry run artifacts`() {
        // 1) 空白模板：两个同意开关均关闭、无记录；CSV 仅表头，Markdown 全部「待实测」
        val blank = TrialBenchmarkSnapshot()
        writeArtifacts("blank_template", blank)
        val blankCsv = File(dir, "blank_template_records.csv").readText()
        assertEquals(TrialBenchmarkExporter.CSV_HEADER + "\n", blankCsv.replace("\r\n", "\n"))
        val blankMd = File(dir, "blank_template_report.md").readText()
        assertTrue(blankMd.contains("真实用户栏目为「待实测」"))

        // 2) 已知构造记录（手算核对样例，来源标为 CONSTRUCTED，不冒充真实用户）
        val knownStore = TrialBenchmarkStore()
        knownStore.setRecordingConsent(true)
        assertTrue(knownStore.addRecord(constructedKnownRecord()) != null)
        val knownSnapshot = knownStore.snapshot()
        writeArtifacts("known_constructed_record", knownSnapshot)
        val knownMd = File(dir, "known_constructed_record_report.md").readText()
        assertTrue(knownMd.contains("| 无帮助导出率 | 构造样本 | 当前版 | 1 | 1 | 1 | 100.0% |"))
        assertTrue(knownMd.contains("| 原意检查风险提示率 | 构造样本 | 当前版 | 1 | 5 | 4 | 125.0% |"))
        assertTrue(knownMd.contains("真实用户记录数：0"))

        // 3) 内部试跑（来源标为 INTERNAL；记录只经存储层在同意后入库）
        val internalStore = TrialBenchmarkStore()
        internalStore.setRecordingConsent(true)
        internalRecords().forEach { r -> assertTrue("内部演练记录应通过校验：$r", internalStore.addRecord(r) != null) }
        // 拒绝参与路径：未同意时不能新增，且存储快照不变化
        val refusedStore = TrialBenchmarkStore()
        assertNull(refusedStore.addRecord(internalRecords().first()))
        assertTrue(refusedStore.snapshot().records.isEmpty())
        val internalSnapshot = internalStore.snapshot()
        assertEquals(17, internalSnapshot.records.size)
        writeArtifacts("internal_dry_run", internalSnapshot)

        // 内部试跑统计口径核对（来源 INTERNAL、真实用户保持 0）：
        val summary = TrialBenchmarkAggregator.aggregate(internalSnapshot)
        assertEquals(17, summary.totalRecords)
        assertEquals(16, summary.formalTaskRecords)
        assertEquals(0, summary.realUserRecords)
        val internalOverview = summary.sourceOverviews.first { it.source == TrialSampleSource.INTERNAL }
        assertEquals(2, internalOverview.participantCount)
        assertEquals(3, internalOverview.sessionCount)
        assertEquals(1, internalOverview.toolSmokeRecords)
        assertEquals(8, internalOverview.baselineAttempts)
        assertEquals(8, internalOverview.currentAttempts)

        // 无帮助导出率：当前版 2/2=100.0%；旧版 1/2=50.0%（P02 旧版导出失败保留在分母）
        val exportCurrent = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_EXPORT_UNASSISTED, TrialSampleSource.INTERNAL, TrialArm.CURRENT).result
        assertEquals(2, exportCurrent.numerator)
        assertEquals(2, exportCurrent.denominator)
        assertEquals("100.0%", exportCurrent.percentText())
        val exportBaseline = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_EXPORT_UNASSISTED, TrialSampleSource.INTERNAL, TrialArm.BASELINE).result
        assertEquals(1, exportBaseline.numerator)
        assertEquals(2, exportBaseline.denominator)
        assertEquals("50.0%", exportBaseline.percentText())

        // 前三名命中：当前版 3/5=60.0%；无匹配错误推荐 1/2=50.0%；无法顺利退出 1/2=50.0%
        val top3 = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_SEARCH_TOP3, TrialSampleSource.INTERNAL, TrialArm.CURRENT).result
        assertEquals(3, top3.numerator)
        assertEquals(5, top3.denominator)
        assertEquals("60.0%", top3.percentText())
        assertEquals("50.0%", summary.metricRowsFor(TrialBenchmarkAggregator.KEY_SEARCH_NO_MATCH_FALSE, TrialSampleSource.INTERNAL, TrialArm.CURRENT).result.percentText())
        assertEquals("50.0%", summary.metricRowsFor(TrialBenchmarkAggregator.KEY_SEARCH_NO_MATCH_EXIT_FAIL, TrialSampleSource.INTERNAL, TrialArm.CURRENT).result.percentText())

        // 收工漏拍：当前版 1/12=8.3%；旧版 6/12=50.0%；缺口任务真实补齐：当前版 2/2=100.0%，旧版 0/2=0.0%
        val missedCurrent = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_AFTER_LEAVE_MISSED, TrialSampleSource.INTERNAL, TrialArm.CURRENT).result
        assertEquals(1, missedCurrent.numerator)
        assertEquals(12, missedCurrent.denominator)
        assertEquals("8.3%", missedCurrent.percentText())
        val missedBaseline = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_AFTER_LEAVE_MISSED, TrialSampleSource.INTERNAL, TrialArm.BASELINE).result
        assertEquals(6, missedBaseline.numerator)
        assertEquals(12, missedBaseline.denominator)
        assertEquals("50.0%", missedBaseline.percentText())
        assertEquals("100.0%", summary.metricRowsFor(TrialBenchmarkAggregator.KEY_GAP_TRULY_FILLED, TrialSampleSource.INTERNAL, TrialArm.CURRENT).result.percentText())
        assertEquals("0.0%", summary.metricRowsFor(TrialBenchmarkAggregator.KEY_GAP_TRULY_FILLED, TrialSampleSource.INTERNAL, TrialArm.BASELINE).result.percentText())

        // 推荐采用：当前版 3/4=75.0%；手动调整 1/4=25.0%；旧版未展示推荐 → 待实测
        val adopted = summary.metricRowsFor(TrialBenchmarkAggregator.KEY_RECOMMEND_ADOPTED, TrialSampleSource.INTERNAL, TrialArm.CURRENT).result
        assertEquals(3, adopted.numerator)
        assertEquals(4, adopted.denominator)
        assertEquals("75.0%", adopted.percentText())
        assertEquals("25.0%", summary.metricRowsFor(TrialBenchmarkAggregator.KEY_RECOMMEND_MANUAL, TrialSampleSource.INTERNAL, TrialArm.CURRENT).result.percentText())
        assertEquals("待实测", summary.metricRowsFor(TrialBenchmarkAggregator.KEY_RECOMMEND_ADOPTED, TrialSampleSource.INTERNAL, TrialArm.BASELINE).result.percentText())
        // 原意检查字段已交付但内部试跑未产生提示数据 → 待实测，不写 0.0%
        assertEquals("待实测", summary.metricRowsFor(TrialBenchmarkAggregator.KEY_INTENT_CORRECT, TrialSampleSource.INTERNAL, TrialArm.CURRENT).result.percentText())

        // 配对耗时差（4 任务 × 2 参与者 = 8 对）：
        // 旧版中位 (120+180)/2=150.0s；当前版中位 (35+68)/2=51.5s；
        // 差值中位 (-89-69)/2=-79.0s；范围 -142.0s～-45.0s；两臂均完成 5 对，中位 -69.0s，范围 -105.0s～-45.0s
        val paired = summary.pairedStats.first { it.source == TrialSampleSource.INTERNAL && it.taskType == null }
        assertEquals(8, paired.pairCount)
        assertEquals(150_000.0, paired.baselineMedianMs!!, 0.001)
        assertEquals(51_500.0, paired.currentMedianMs!!, 0.001)
        assertEquals(-79_000.0, paired.diffMedianMs!!, 0.001)
        assertEquals(-142_000L, paired.diffMinMs)
        assertEquals(-45_000L, paired.diffMaxMs)
        assertEquals(5, paired.bothCompletedCount)
        assertEquals(-69_000.0, paired.bothCompletedDiffMedianMs!!, 0.001)
        assertEquals(-105_000L, paired.bothCompletedDiffMinMs)
        assertEquals(-45_000L, paired.bothCompletedDiffMaxMs)
        assertEquals(0, summary.unpairedGroupCount)

        // 原生导出文本：真实用户全部「待实测」，内部样本行有数据，且来源分列
        val internalMd = File(dir, "internal_dry_run_report.md").readText()
        assertTrue(internalMd.contains("真实用户记录数：0"))
        assertTrue(internalMd.contains("真实用户栏目为「待实测」"))
        assertTrue(internalMd.contains("| 无帮助导出率 | 真实用户 | 当前版 | 0 | 0 | 0 | 待实测 |"))
        assertTrue(internalMd.contains("| 无帮助导出率 | 内部样本 | 当前版 | 2 | 2 | 2 | 100.0% |"))
        assertTrue(internalMd.contains("| 无帮助导出率 | 内部样本 | 旧版/手工基线 | 2 | 1 | 2 | 50.0% |"))
        assertTrue(internalMd.contains("| 内部样本 | 全部正式任务 | 8 | 150.0 s | 51.5 s | -79.0 s | -142.0 s ～ -45.0 s | 5 | -69.0 s | -105.0 s ～ -45.0 s |"))
        assertTrue(internalMd.contains("| 内部样本 | 确认并导出 | 当前版 | 2 | 2 | 100.0% | 71.5 s | 68.0 s ～ 75.0 s |"))
        // 失败样本保留：当前版 8 次尝试 1 次未完成（不知如何继续），误选 1 次；旧版 8 次尝试 2 次未完成
        assertTrue(internalMd.contains("| 内部样本 | 当前版 | 8 | 1 | 不知如何继续 ×1 | 错误推荐/误报 ×1 | 1 | 0 |"))
        assertTrue(internalMd.contains("| 内部样本 | 旧版/手工基线 | 8 | 2 | 达到时限 ×1、导出失败 ×1 | 导出失败 ×1、迷失入口 ×1 | 0 | 0 |"))
        // 构造样本保持无数据（该次导出未混入构造记录）
        assertTrue(internalMd.contains("| 无帮助导出率 | 构造样本 | 当前版 | 0 | 0 | 0 | 待实测 |"))
    }
}
