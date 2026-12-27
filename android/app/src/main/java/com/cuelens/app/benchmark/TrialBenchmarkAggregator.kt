package com.cuelens.app.benchmark

import kotlin.math.roundToInt

/** 指标口径与失败定义。报告里的每项指标都从这里取定义，避免正文与计算口径漂移。 */
data class TrialMetricDefinition(
    val key: String,
    val label: String,
    val formula: String,
    val failureDefinition: String
)

data class TrialRateMetric(
    val numerator: Int?,
    val denominator: Int?,
    /** 为该指标提供了分子/分母数据的记录条数（不是分母；分母是查询数或目标数等合计）。 */
    val contributingRecordCount: Int
) {
    val hasData: Boolean get() = numerator != null && denominator != null && denominator > 0
    val percent: Double? get() = if (hasData) numerator!! * 100.0 / denominator!! else null

    fun numeratorText(): String = numerator?.toString() ?: "待实测"
    fun denominatorText(): String = denominator?.toString() ?: "待实测"

    fun percentText(): String =
        percent?.let { String.format(java.util.Locale.US, "%.1f%%", it) } ?: "待实测"

    fun fractionText(): String = if (hasData) "$numerator/$denominator" else "待实测"
}

data class TrialMetricRow(
    val metricKey: String,
    val source: TrialSampleSource,
    val arm: TrialArm,
    val result: TrialRateMetric
)

data class TrialTaskStat(
    val attempts: Int,
    val completed: Int,
    val completionRatePercent: Double?,
    val medianDurationMs: Double?,
    val minDurationMs: Long?,
    val maxDurationMs: Long?,
    val medianHelpCount: Double?,
    val totalHelpCount: Int?,
    val medianUndoCount: Double?,
    val totalUndoCount: Int?
)

data class TrialTaskStatRow(
    val source: TrialSampleSource,
    val arm: TrialArm,
    val taskType: TrialTaskType,
    val stat: TrialTaskStat
)

data class TrialFailureRow(
    val source: TrialSampleSource,
    val arm: TrialArm,
    val attempts: Int,
    val notCompleted: Int,
    val abandonCounts: Map<AbandonReason, Int>,
    val primaryErrorCounts: Map<TrialErrorCategory, Int>,
    val totalWrongSelection: Int,
    val totalFalseAlert: Int
)

data class TrialPairedAttempt(
    val source: TrialSampleSource,
    val participantCode: String,
    val order: TrialOrder,
    val taskType: TrialTaskType,
    val baselineScenario: TrialScenario,
    val currentScenario: TrialScenario,
    val baselineDurationMs: Long,
    val currentDurationMs: Long,
    /** 当前版耗时 − 旧版耗时；负数表示当前版更快。 */
    val diffMs: Long,
    val baselineCompleted: Boolean,
    val currentCompleted: Boolean
) {
    val bothCompleted: Boolean get() = baselineCompleted && currentCompleted
}

data class TrialPairedStat(
    val source: TrialSampleSource,
    /** null 表示该来源的“全部正式任务”汇总。 */
    val taskType: TrialTaskType?,
    val pairCount: Int,
    val baselineMedianMs: Double?,
    val currentMedianMs: Double?,
    val diffMedianMs: Double?,
    val diffMinMs: Long?,
    val diffMaxMs: Long?,
    val bothCompletedCount: Int,
    val bothCompletedDiffMedianMs: Double?,
    val bothCompletedDiffMinMs: Long?,
    val bothCompletedDiffMaxMs: Long?
)

data class TrialSourceOverview(
    val source: TrialSampleSource,
    val totalRecords: Int,
    val formalAttempts: Int,
    val toolSmokeRecords: Int,
    val participantCount: Int,
    val sessionCount: Int,
    val baselineAttempts: Int,
    val currentAttempts: Int,
    val versionLabels: List<String>,
    val scenarioCounts: Map<TrialScenario, Int>,
    val orderCounts: Map<TrialOrder, Int>,
    val taskCounts: Map<TrialTaskType, Int>,
    val editingCounts: Map<EditingExperience, Int>
)

data class TrialBenchmarkSummary(
    val generatedAtMs: Long,
    val totalRecords: Int,
    val formalTaskRecords: Int,
    val realUserRecords: Int,
    val sourceOverviews: List<TrialSourceOverview>,
    val metrics: List<TrialMetricRow>,
    val taskStats: List<TrialTaskStatRow>,
    val firstUnassistedTaskStats: List<TrialTaskStatRow>,
    val failureRows: List<TrialFailureRow>,
    val pairedDetails: List<TrialPairedAttempt>,
    val pairedStats: List<TrialPairedStat>,
    val unpairedGroupCount: Int
) {
    fun metricRows(metricKey: String, source: TrialSampleSource, arm: TrialArm): TrialMetricRow? =
        metrics.firstOrNull { it.metricKey == metricKey && it.source == source && it.arm == arm }

    fun metricRowsFor(metricKey: String, source: TrialSampleSource, arm: TrialArm): TrialMetricRow {
        return metricRows(metricKey, source, arm)
            ?: TrialMetricRow(metricKey, source, arm, TrialRateMetric(null, null, 0))
    }
}

/**
 * 任务卡 10 的纯 Kotlin 聚合：所有统计都保留失败/放弃样本；无数据返回 null 或 0 分母，
 * 由导出层写「待实测」，绝不估算。小样本只描述趋势，不计算显著性。
 */
object TrialBenchmarkAggregator {
    /** 报告中的来源固定顺序：真实用户优先，其次内部样本，最后构造样本。 */
    val SOURCES: List<TrialSampleSource> = listOf(
        TrialSampleSource.REAL,
        TrialSampleSource.INTERNAL,
        TrialSampleSource.CONSTRUCTED
    )
    val ARMS: List<TrialArm> = listOf(TrialArm.BASELINE, TrialArm.CURRENT)
    /** 四个正式交叉任务；TOOL_SMOKE 只进 CSV 与样本概况，不进入正式指标分母。 */
    val FORMAL_TASKS: List<TrialTaskType> = listOf(
        TrialTaskType.COMPLETE_FIVE_SHOTS,
        TrialTaskType.FIND_QUOTE_PICTURE,
        TrialTaskType.HANDLE_GAP,
        TrialTaskType.CONFIRM_AND_EXPORT
    )

    const val KEY_EXPORT_UNASSISTED = "export.unassisted"
    const val KEY_SEARCH_TOP3 = "search.top3"
    const val KEY_SEARCH_NO_MATCH_FALSE = "search.no_match_false"
    const val KEY_SEARCH_NO_MATCH_EXIT_FAIL = "search.no_match_exit_fail"
    const val KEY_AFTER_LEAVE_MISSED = "after_leave.missed"
    const val KEY_GAP_TRULY_FILLED = "gap.truly_filled"
    const val KEY_RECOMMEND_ADOPTED = "recommend.adopted"
    const val KEY_RECOMMEND_MANUAL = "recommend.manual_adjusted"
    const val KEY_INTENT_CORRECT = "intent.correct_prompt"
    const val KEY_INTENT_RISK = "intent.risk_prompt"
    const val KEY_INTENT_PRECISION = "intent.prompt_precision"

    val METRIC_DEFINITIONS: List<TrialMetricDefinition> = listOf(
        TrialMetricDefinition(
            key = KEY_EXPORT_UNASSISTED,
            label = "无帮助导出率",
            formula = "无提示帮助且导出可播放文件的人次 / 所有「确认并导出」尝试人次",
            failureDefinition = "成功 = helpCount=0 且 completed=true 且 finalFileStatus=CREATED_PLAYABLE；" +
                "中途退出、放弃、需要提示帮助、导出失败或文件不可播放均计失败并保留在分母。"
        ),
        TrialMetricDefinition(
            key = KEY_SEARCH_TOP3,
            label = "前三名命中率",
            formula = "前三项含人工标注可用片段的查询数 / 存在可用片段的查询数（按各记录 queriesWithUsableClip 合计）",
            failureDefinition = "人工标注可用片段未进入前三即计未命中；查询后放弃、误选或再改词仍保留原查询在分母。"
        ),
        TrialMetricDefinition(
            key = KEY_SEARCH_NO_MATCH_FALSE,
            label = "无匹配查询错误推荐率",
            formula = "无匹配查询中系统仍给出错误推荐的查询数 / 无匹配查询数",
            failureDefinition = "无匹配 = 人工标注确认该项目内没有可用于该句的画面；系统仍推荐任一项即计错误推荐。"
        ),
        TrialMetricDefinition(
            key = KEY_SEARCH_NO_MATCH_EXIT_FAIL,
            label = "无匹配查询无法顺利退出率",
            formula = "无匹配查询中不能通过取消/改词/手选/补拍/保留原话顺利离开或放弃的查询数 / 无匹配查询数",
            failureDefinition = "无法顺利退出 = 用户被迫确认错误推荐、卡在弹窗、只能强退应用或需要他人帮助；能退出但耗时较长只记耗时，不计失败。"
        ),
        TrialMetricDefinition(
            key = KEY_AFTER_LEAVE_MISSED,
            label = "收工漏拍率",
            formula = "离场后经独立回看仍缺真实有效素材的必需目标数 / 全部必需目标数（按各记录 requiredGoalCount 合计）",
            failureDefinition = "独立回看：不按系统自己的「已完成/目标已确认」状态计分；目标缺真实有效素材、仅有占位/口述或素材无效即计漏拍。" +
                "自行放弃或超时但已记录必需目标的尝试仍保留在分母。"
        ),
        TrialMetricDefinition(
            key = KEY_GAP_TRULY_FILLED,
            label = "缺口任务真实补齐率",
            formula = "「处理一处缺口」任务中经独立回看真实补齐的目标数 / 此类记录的全部必需缺口目标数",
            failureDefinition = "真实补齐 = 缺口在离场后有真实有效素材支撑且目标状态与素材一致；仅点击跳过、只写口述、素材无效或系统误判完成均计未补齐。"
        ),
        TrialMetricDefinition(
            key = KEY_RECOMMEND_ADOPTED,
            label = "推荐采用率",
            formula = "最终保留的推荐区间数 / 展示过推荐的独立素材数（同一素材多次展示去重；按各记录 recommendedClipCount 合计）",
            failureDefinition = "最终未保留推荐区间（改用整段且不保留推荐范围、删除、放弃或未确认）计未采用；手动改边界后仍保留的按保留计，并另报手动调整率。"
        ),
        TrialMetricDefinition(
            key = KEY_RECOMMEND_MANUAL,
            label = "推荐手动调整率",
            formula = "手动改过推荐边界 / 改用整段的推荐区间数 / 展示过推荐的独立素材数",
            failureDefinition = "只要用户手动改边界或改用整段就计手动调整（不论最终是否保留）；用于说明推荐范围是否可直接使用，不单独等同于失败。"
        ),
        TrialMetricDefinition(
            key = KEY_INTENT_CORRECT,
            label = "原意检查正确提示率",
            formula = "正确提示数 / 总提示数（按各记录 totalPromptCount 合计；正确提示须命中人工标注风险）",
            failureDefinition = "正确提示 = 人工标注为确实改变原意的风险且系统确实提示；把正常/合理精简样本误报为风险不计正确，仍保留在总提示分母。"
        ),
        TrialMetricDefinition(
            key = KEY_INTENT_RISK,
            label = "原意检查风险提示率",
            formula = "已提示风险数 / 已标注风险数（分母为人工标注的风险条数；按各记录 annotatedRiskCount 合计）",
            failureDefinition = "已标注风险中未被提示即漏报；该比值可大于 100%，超出部分来自对未标注为风险的样本的误报，须结合上一条正确提示率解读。"
        ),
        TrialMetricDefinition(
            key = KEY_INTENT_PRECISION,
            label = "原意检查提示精确率（辅助）",
            formula = "正确提示数 / 已提示风险数",
            failureDefinition = "系统每次提示风险中真正命中人工标注风险的比例；无提示时写「待实测」，不写 100%。"
        )
    )

    fun aggregate(snapshot: TrialBenchmarkSnapshot, generatedAtMs: Long = 0L): TrialBenchmarkSummary {
        val all = snapshot.records.filter { it.isValid }
        val formal = all.filter { it.taskType != TrialTaskType.TOOL_SMOKE }
        val overviews = SOURCES.map { sourceOverview(all, it) }
        val metrics = buildMetrics(formal)
        val taskStats = buildTaskStats(formal)
        val firstUnassisted = buildTaskStats(
            formal.filter { it.attemptOrdinal == 1 && it.helpCount == 0 }
        )
        val failures = buildFailureRows(formal)
        val (pairedDetails, unpairedGroups) = buildPairedAttempts(formal)
        val pairedStats = buildPairedStats(pairedDetails)
        return TrialBenchmarkSummary(
            generatedAtMs = generatedAtMs,
            totalRecords = all.size,
            formalTaskRecords = formal.size,
            realUserRecords = all.count { it.sampleSource == TrialSampleSource.REAL },
            sourceOverviews = overviews,
            metrics = metrics,
            taskStats = taskStats,
            firstUnassistedTaskStats = firstUnassisted,
            failureRows = failures,
            pairedDetails = pairedDetails,
            pairedStats = pairedStats,
            unpairedGroupCount = unpairedGroups
        )
    }

    // ------------------------------------------------------------------ overview

    private fun sourceOverview(all: List<TrialBenchmarkRecord>, source: TrialSampleSource): TrialSourceOverview {
        val rows = all.filter { it.sampleSource == source }
        val formal = rows.filter { it.taskType != TrialTaskType.TOOL_SMOKE }
        return TrialSourceOverview(
            source = source,
            totalRecords = rows.size,
            formalAttempts = formal.size,
            toolSmokeRecords = rows.size - formal.size,
            participantCount = rows.map { it.participantCode }.distinct().size,
            sessionCount = rows.map { it.sessionCode }.distinct().size,
            baselineAttempts = formal.count { it.arm == TrialArm.BASELINE },
            currentAttempts = formal.count { it.arm == TrialArm.CURRENT },
            versionLabels = rows.map { it.appVersion }.distinct().sorted(),
            scenarioCounts = countBy(rows.map { it.scenario }),
            orderCounts = countBy(rows.map { it.order }),
            taskCounts = countBy(rows.map { it.taskType }),
            editingCounts = countBy(rows.map { it.editingExperience })
        )
    }

    private fun <T> countBy(values: List<T>): Map<T, Int> =
        values.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }.toMap()

    // ------------------------------------------------------------------ metrics

    private fun buildMetrics(formal: List<TrialBenchmarkRecord>): List<TrialMetricRow> {
        val rows = mutableListOf<TrialMetricRow>()
        for (definition in METRIC_DEFINITIONS) {
            for (source in SOURCES) {
                for (arm in ARMS) {
                    val scoped = formal.filter { it.sampleSource == source && it.arm == arm }
                    val result = when (definition.key) {
                        KEY_EXPORT_UNASSISTED -> exportUnassistedMetric(scoped)
                        KEY_SEARCH_TOP3 -> sumMetric(
                            scoped.filter { it.queriesWithUsableClip != null },
                            denominator = { it.queriesWithUsableClip!! },
                            numerator = { it.top3HitCount!! }
                        )
                        KEY_SEARCH_NO_MATCH_FALSE -> sumMetric(scoped.filter { it.noMatchQueryCount != null },
                            denominator = { it.noMatchQueryCount!! }, numerator = { it.noMatchFalseRecommendationCount!! })
                        KEY_SEARCH_NO_MATCH_EXIT_FAIL -> sumMetric(scoped.filter { it.noMatchQueryCount != null },
                            denominator = { it.noMatchQueryCount!! }, numerator = { it.noMatchExitFailureCount!! })
                        KEY_AFTER_LEAVE_MISSED -> sumMetric(scoped.filter { it.requiredGoalCount != null },
                            denominator = { it.requiredGoalCount!! }, numerator = { it.missingGoalAfterLeaveCount!! })
                        KEY_GAP_TRULY_FILLED -> sumMetric(
                            scoped.filter { it.taskType == TrialTaskType.HANDLE_GAP && it.requiredGoalCount != null },
                            denominator = { it.requiredGoalCount!! },
                            numerator = { it.requiredGoalCount!! - it.missingGoalAfterLeaveCount!! }
                        )
                        KEY_RECOMMEND_ADOPTED -> sumMetric(scoped.filter { it.recommendedClipCount != null },
                            denominator = { it.recommendedClipCount!! }, numerator = { it.retainedRecommendationCount!! })
                        KEY_RECOMMEND_MANUAL -> sumMetric(scoped.filter { it.recommendedClipCount != null },
                            denominator = { it.recommendedClipCount!! }, numerator = { it.manualAdjustedRecommendationCount!! })
                        KEY_INTENT_CORRECT -> sumMetric(scoped.filter { it.totalPromptCount != null },
                            denominator = { it.totalPromptCount!! }, numerator = { it.correctPromptCount!! })
                        KEY_INTENT_RISK -> sumMetric(scoped.filter { it.annotatedRiskCount != null },
                            denominator = { it.annotatedRiskCount!! }, numerator = { it.promptedRiskCount!! })
                        KEY_INTENT_PRECISION -> sumMetric(scoped.filter { it.promptedRiskCount != null },
                            denominator = { it.promptedRiskCount!! }, numerator = { it.correctPromptCount!! })
                        else -> TrialRateMetric(null, null, 0)
                    }
                    rows += TrialMetricRow(definition.key, source, arm, result)
                }
            }
        }
        return rows
    }

    private fun exportUnassistedMetric(scoped: List<TrialBenchmarkRecord>): TrialRateMetric {
        val attempts = scoped.filter { it.taskType == TrialTaskType.CONFIRM_AND_EXPORT }
        val successes = attempts.count {
            it.completed && it.helpCount == 0 && it.finalFileStatus == FinalFileStatus.CREATED_PLAYABLE
        }
        return TrialRateMetric(successes, attempts.size, attempts.size)
    }

    private inline fun sumMetric(
        records: List<TrialBenchmarkRecord>,
        denominator: (TrialBenchmarkRecord) -> Int,
        numerator: (TrialBenchmarkRecord) -> Int
    ): TrialRateMetric {
        if (records.isEmpty()) return TrialRateMetric(null, null, 0)
        val denom = records.sumOf(denominator)
        val num = records.sumOf(numerator)
        return TrialRateMetric(num, denom, records.size)
    }

    // ------------------------------------------------------------------ task stats

    private fun buildTaskStats(records: List<TrialBenchmarkRecord>): List<TrialTaskStatRow> {
        val rows = mutableListOf<TrialTaskStatRow>()
        for (source in SOURCES) {
            for (task in FORMAL_TASKS) {
                for (arm in ARMS) {
                    val scoped = records.filter {
                        it.sampleSource == source && it.taskType == task && it.arm == arm
                    }
                    rows += TrialTaskStatRow(source, arm, task, computeTaskStat(scoped))
                }
            }
        }
        return rows
    }

    fun computeTaskStat(records: List<TrialBenchmarkRecord>): TrialTaskStat {
        if (records.isEmpty()) {
            return TrialTaskStat(0, 0, null, null, null, null, null, null, null, null)
        }
        val durations = records.map { it.durationMs }
        val completed = records.count { it.completed }
        return TrialTaskStat(
            attempts = records.size,
            completed = completed,
            completionRatePercent = completed * 100.0 / records.size,
            medianDurationMs = median(durations.map { it.toDouble() }),
            minDurationMs = durations.min(),
            maxDurationMs = durations.max(),
            medianHelpCount = median(records.map { it.helpCount.toDouble() }),
            totalHelpCount = records.sumOf { it.helpCount },
            medianUndoCount = median(records.map { it.undoCount.toDouble() }),
            totalUndoCount = records.sumOf { it.undoCount }
        )
    }

    // ------------------------------------------------------------------ failures

    private fun buildFailureRows(formal: List<TrialBenchmarkRecord>): List<TrialFailureRow> {
        val rows = mutableListOf<TrialFailureRow>()
        for (source in SOURCES) {
            for (arm in ARMS) {
                val scoped = formal.filter { it.sampleSource == source && it.arm == arm }
                rows += TrialFailureRow(
                    source = source,
                    arm = arm,
                    attempts = scoped.size,
                    notCompleted = scoped.count { !it.completed },
                    abandonCounts = countBy(scoped.map { it.abandonReason }.filter { it != AbandonReason.NONE }),
                    primaryErrorCounts = countBy(scoped.map { it.primaryError }.filter { it != TrialErrorCategory.NONE }),
                    totalWrongSelection = scoped.sumOf { it.wrongSelectionCount },
                    totalFalseAlert = scoped.sumOf { it.falseAlertCount }
                )
            }
        }
        return rows
    }

    // ------------------------------------------------------------------ paired

    private fun buildPairedAttempts(formal: List<TrialBenchmarkRecord>): Pair<List<TrialPairedAttempt>, Int> {
        val groups = formal.groupBy {
            Triple(it.sampleSource, it.participantCode, it.taskType)
        }
        val pairs = mutableListOf<TrialPairedAttempt>()
        var unpaired = 0
        for ((key, group) in groups) {
            val baseline = group.filter { it.arm == TrialArm.BASELINE }
            val current = group.filter { it.arm == TrialArm.CURRENT }
            if (baseline.size != 1 || current.size != 1) {
                unpaired++
                continue
            }
            val b = baseline.single()
            val c = current.single()
            pairs += TrialPairedAttempt(
                source = key.first,
                participantCode = key.second,
                order = b.order,
                taskType = key.third,
                baselineScenario = b.scenario,
                currentScenario = c.scenario,
                baselineDurationMs = b.durationMs,
                currentDurationMs = c.durationMs,
                diffMs = c.durationMs - b.durationMs,
                baselineCompleted = b.completed,
                currentCompleted = c.completed
            )
        }
        pairs.sortWith(compareBy<TrialPairedAttempt> { SOURCES.indexOf(it.source) }
            .thenBy { it.participantCode }.thenBy { FORMAL_TASKS.indexOf(it.taskType) })
        return pairs to unpaired
    }

    private fun buildPairedStats(pairs: List<TrialPairedAttempt>): List<TrialPairedStat> {
        val rows = mutableListOf<TrialPairedStat>()
        for (source in SOURCES) {
            val ofSource = pairs.filter { it.source == source }
            rows += pairedStat(source, null, ofSource)
            for (task in FORMAL_TASKS) {
                val scoped = ofSource.filter { it.taskType == task }
                if (scoped.isNotEmpty()) rows += pairedStat(source, task, scoped)
            }
        }
        return rows
    }

    private fun pairedStat(
        source: TrialSampleSource,
        taskType: TrialTaskType?,
        pairs: List<TrialPairedAttempt>
    ): TrialPairedStat {
        if (pairs.isEmpty()) {
            return TrialPairedStat(source, taskType, 0, null, null, null, null, null, 0, null, null, null)
        }
        val both = pairs.filter { it.bothCompleted }
        return TrialPairedStat(
            source = source,
            taskType = taskType,
            pairCount = pairs.size,
            baselineMedianMs = median(pairs.map { it.baselineDurationMs.toDouble() }),
            currentMedianMs = median(pairs.map { it.currentDurationMs.toDouble() }),
            diffMedianMs = median(pairs.map { it.diffMs.toDouble() }),
            diffMinMs = pairs.minOf { it.diffMs },
            diffMaxMs = pairs.maxOf { it.diffMs },
            bothCompletedCount = both.size,
            bothCompletedDiffMedianMs = if (both.isEmpty()) null else median(both.map { it.diffMs.toDouble() }),
            bothCompletedDiffMinMs = both.minOfOrNull { it.diffMs },
            bothCompletedDiffMaxMs = both.maxOfOrNull { it.diffMs }
        )
    }

    // ------------------------------------------------------------------ math

    /** 中位数：奇数取中间值，偶数取中间两数的平均值；空集返回 null。 */
    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    /** 百分比四舍五入到整数，仅用于需要整数的旧摘要；本卡报告统一显示 1 位小数。 */
    fun roundPercent(percent: Double?): Int? = percent?.let { it.roundToInt() }
}
