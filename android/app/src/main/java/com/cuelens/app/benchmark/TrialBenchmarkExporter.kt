package com.cuelens.app.benchmark

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 真人试用与效果记录的匿名导出：原始记录 CSV 与 Markdown 汇总报告。
 * 不含原话、原片、路径、地点或设备标识；无数据一律写「待实测」。
 */
object TrialBenchmarkExporter {
    const val PENDING = "待实测"

    val CSV_HEADER_COLUMNS: List<String> = listOf(
        "id", "session_code", "participant_code", "sample_source", "arm", "app_version",
        "scenario", "order", "task_type", "editing_experience", "attempt_ordinal",
        "started_at_ms", "ended_at_ms", "duration_ms", "completed", "help_count", "undo_count",
        "abandon_reason", "primary_error", "wrong_selection_count", "false_alert_count",
        "final_file_status",
        "queries_with_usable_clip", "top3_hit_count",
        "no_match_query_count", "no_match_false_recommendation_count", "no_match_exit_failure_count",
        "required_goal_count", "missing_goal_after_leave_count",
        "recommended_clip_count", "retained_recommendation_count", "manual_adjusted_recommendation_count",
        "annotated_risk_count", "prompted_risk_count", "correct_prompt_count", "total_prompt_count"
    )
    val CSV_HEADER: String = CSV_HEADER_COLUMNS.joinToString(",")

    fun formatDateTime(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    fun formatSeconds(ms: Double?): String =
        if (ms == null) PENDING else String.format(Locale.US, "%.1f s", ms / 1000.0)

    fun formatSignedSeconds(ms: Double?): String =
        if (ms == null) PENDING else String.format(Locale.US, "%+.1f s", ms / 1000.0)

    fun formatMillisSeconds(ms: Long?): String =
        if (ms == null) PENDING else String.format(Locale.US, "%.1f s", ms / 1000.0)

    private fun formatMilliseconds(ms: Long?): String = if (ms == null) PENDING else "$ms ms"

    private fun cell(raw: String): String = raw.replace("|", "\\|").replace("\r", " ").replace("\n", " ")

    private fun csvEscape(raw: String): String {
        val needsQuote = raw.contains(',') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')
        return if (!needsQuote) raw else "\"${raw.replace("\"", "\"\"")}\""
    }

    /** 原始记录 CSV（无自由文本列；空数据时仅输出表头）。 */
    fun buildRecordsCsv(snapshot: TrialBenchmarkSnapshot): String {
        val sb = StringBuilder()
        sb.appendLine(CSV_HEADER)
        snapshot.records.filter { it.isValid }.forEach { r ->
            val fields = listOf(
                r.id.toString(),
                r.sessionCode,
                r.participantCode,
                r.sampleSource.name,
                r.arm.name,
                r.appVersion,
                r.scenario.name,
                r.order.name,
                r.taskType.name,
                r.editingExperience.name,
                r.attemptOrdinal.toString(),
                r.startedAtMs.toString(),
                r.endedAtMs.toString(),
                r.durationMs.toString(),
                if (r.completed) "true" else "false",
                r.helpCount.toString(),
                r.undoCount.toString(),
                r.abandonReason.name,
                r.primaryError.name,
                r.wrongSelectionCount.toString(),
                r.falseAlertCount.toString(),
                r.finalFileStatus.name,
                r.queriesWithUsableClip?.toString() ?: "",
                r.top3HitCount?.toString() ?: "",
                r.noMatchQueryCount?.toString() ?: "",
                r.noMatchFalseRecommendationCount?.toString() ?: "",
                r.noMatchExitFailureCount?.toString() ?: "",
                r.requiredGoalCount?.toString() ?: "",
                r.missingGoalAfterLeaveCount?.toString() ?: "",
                r.recommendedClipCount?.toString() ?: "",
                r.retainedRecommendationCount?.toString() ?: "",
                r.manualAdjustedRecommendationCount?.toString() ?: "",
                r.annotatedRiskCount?.toString() ?: "",
                r.promptedRiskCount?.toString() ?: "",
                r.correctPromptCount?.toString() ?: "",
                r.totalPromptCount?.toString() ?: ""
            )
            sb.appendLine(fields.joinToString(",") { csvEscape(it) })
        }
        return sb.toString()
    }

    fun buildMarkdownReport(snapshot: TrialBenchmarkSnapshot, generatedAtMs: Long): String {
        val summary = TrialBenchmarkAggregator.aggregate(snapshot, generatedAtMs)
        val sb = StringBuilder()
        sb.appendLine("# CueLens 真人试用与效果记录汇总报告（匿名）")
        sb.appendLine()
        sb.appendLine("> 生成时间：${formatDateTime(generatedAtMs)} · 数据仅保存在本机，由用户主动导出；不含原话、原片、文件路径、地点、设备标识或可识别个人的信息。")
        sb.appendLine("> 来源标识：真实用户、内部样本、构造样本分开统计，互不混算。小样本仅描述趋势，不计算显著性，不承诺得分。")
        sb.appendLine()
        appendReadingNotes(sb, snapshot, summary)
        appendOverview(sb, summary)
        appendDefinitions(sb)
        appendMetrics(sb, summary)
        appendTaskStats(sb, summary)
        appendFirstUnassisted(sb, summary)
        appendFailures(sb, summary)
        appendPaired(sb, summary)
        appendBoundary(sb, snapshot, summary)
        return sb.toString()
    }

    private fun appendReadingNotes(sb: StringBuilder, snapshot: TrialBenchmarkSnapshot, summary: TrialBenchmarkSummary) {
        sb.appendLine("## 1. 数据来源与读法")
        sb.appendLine()
        sb.appendLine("- 记录总数：${summary.totalRecords}；其中正式任务尝试 ${summary.formalTaskRecords} 条、工具内部试跑 ${summary.totalRecords - summary.formalTaskRecords} 条（工具试跑只进 CSV 与样本概况，不进入正式指标分母）。")
        sb.appendLine("- 真实用户记录数：${summary.realUserRecords}。" + if (summary.realUserRecords == 0) "真实用户栏目为「$PENDING」，内部样本与构造样本不得替代真实用户结论。" else "仅代表已录入的本机记录，不外推到未参与者。")
        sb.appendLine("- 记录同意开关（导出时快照）：${if (snapshot.recordingConsent) "已同意记录匿名试用数据" else "未同意记录匿名试用数据"}；原片/截图分享单独同意：${if (snapshot.mediaSharingConsent) "已同意" else "未同意（本报告不包含也不自动分享原片/截图）"}。")
        sb.appendLine("- 指标口径、分母与失败定义见第 3 节；没有记录或分母为 0 的栏目一律写「$PENDING」，不估算、不用失败剔除后的均值代替成功率。")
        sb.appendLine("- 约定：旧版/手工基线在 CSV 中编码为 `BASELINE`，当前版为 `CURRENT`；其余枚举编码与中文标签的对照见《试用记录工具与操作说明》，完整字段以同批次导出的 CSV 为准。")
        sb.appendLine()
    }

    private fun appendOverview(sb: StringBuilder, summary: TrialBenchmarkSummary) {
        sb.appendLine("## 2. 样本概况（按来源）")
        sb.appendLine()
        sb.appendLine("| 来源 | 全部记录 | 正式任务尝试 | 工具试跑记录（不计指标） | 参与者数 | 会话数 | 旧版/手工基线尝试 | 当前版尝试 | 版本标签 |")
        sb.appendLine("| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |")
        for (o in summary.sourceOverviews) {
            sb.appendLine(
                "| ${o.source.label} | ${o.totalRecords} | ${o.formalAttempts} | ${o.toolSmokeRecords} | " +
                    "${o.participantCount} | ${o.sessionCount} | ${o.baselineAttempts} | ${o.currentAttempts} | " +
                    "${if (o.versionLabels.isEmpty()) PENDING else cell(o.versionLabels.joinToString("、"))} |"
            )
        }
        sb.appendLine()
        sb.appendLine("| 来源 | 场景分布（全部记录） | 顺序分布（AB/BA） | 任务分布 | 剪辑熟练度 |")
        sb.appendLine("| --- | --- | --- | --- | --- |")
        for (o in summary.sourceOverviews) {
            sb.appendLine(
                "| ${o.source.label} | ${distribution(o.scenarioCounts, TrialScenario.entries)} | " +
                    "${distribution(o.orderCounts, TrialOrder.entries)} | " +
                    "${distribution(o.taskCounts, TrialTaskType.entries)} | " +
                    "${distribution(o.editingCounts, EditingExperience.entries)} |"
            )
        }
        sb.appendLine()
        sb.appendLine("> 设计目标：6–10 名真实学生，AB（先旧后新）与 BA（先新后旧）两组人数尽量相等，两个授权场景在两个顺序组中尽量均衡。实际平衡情况以本表为准；样本不足时只描述趋势。")
        sb.appendLine()
    }

    private fun appendDefinitions(sb: StringBuilder) {
        sb.appendLine("## 3. 指标定义（计算方式、分母与失败定义）")
        sb.appendLine()
        sb.appendLine("| 指标 | 计算方式 | 失败定义 |")
        sb.appendLine("| --- | --- | --- |")
        for (d in TrialBenchmarkAggregator.METRIC_DEFINITIONS) {
            sb.appendLine("| ${cell(d.label)} | ${cell(d.formula)} | ${cell(d.failureDefinition)} |")
        }
        sb.appendLine()
    }

    private fun appendMetrics(sb: StringBuilder, summary: TrialBenchmarkSummary) {
        sb.appendLine("## 4. 指标结果（区分来源与臂）")
        sb.appendLine()
        sb.appendLine("> 「贡献记录数」= 为该指标提供了分子/分母的记录条数；「分母」= 合计查询数 / 目标数 / 独立素材数 / 提示数，不是记录条数。分母为 0 或没有数据时指标值为「$PENDING」。")
        sb.appendLine()
        sb.appendLine("| 指标 | 来源 | 臂 | 贡献记录数 | 分子 | 分母 | 指标值 |")
        sb.appendLine("| --- | --- | --- | ---: | ---: | ---: | ---: |")
        for (d in TrialBenchmarkAggregator.METRIC_DEFINITIONS) {
            for (source in TrialBenchmarkAggregator.SOURCES) {
                for (arm in TrialBenchmarkAggregator.ARMS) {
                    val result = summary.metricRowsFor(d.key, source, arm).result
                    sb.appendLine(
                        "| ${cell(d.label)} | ${source.label} | ${arm.label} | ${result.contributingRecordCount} | " +
                            "${result.numeratorText()} | ${result.denominatorText()} | ${result.percentText()} |"
                    )
                }
            }
        }
        sb.appendLine()
    }

    private fun appendTaskStats(sb: StringBuilder, summary: TrialBenchmarkSummary) {
        sb.appendLine("## 5. 分任务结果（含失败与放弃样本）")
        sb.appendLine()
        sb.appendLine("> 完成率分母 = 该来源 × 臂 × 任务的**全部尝试**（含未完成、放弃、超时、导出失败）；失败定义：未达到该任务目标或中途放弃。耗时范围包含失败样本。")
        sb.appendLine("> 仅「确认并导出」任务的“无帮助且可播放导出”另见第 4 节无帮助导出率；本表完成率不等于无帮助导出率。")
        sb.appendLine()
        sb.appendLine("| 来源 | 任务 | 臂 | 尝试数 | 完成数 | 完成率 | 中位耗时 | 耗时范围（最小～最大） | 帮助次数中位数 | 帮助合计 | 撤销中位数 | 撤销合计 |")
        sb.appendLine("| --- | --- | --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | ---: | ---: |")
        for (row in summary.taskStats) {
            val s = row.stat
            sb.appendLine(
                "| ${row.source.label} | ${row.taskType.label} | ${row.arm.label} | ${s.attempts} | " +
                    "${if (s.attempts == 0) PENDING else s.completed.toString()} | " +
                    "${percent(s.completionRatePercent)} | ${formatSeconds(s.medianDurationMs)} | " +
                    "${rangeSeconds(s.minDurationMs, s.maxDurationMs)} | ${formatNumber(s.medianHelpCount)} | " +
                    "${s.totalHelpCount?.toString() ?: PENDING} | ${formatNumber(s.medianUndoCount)} | " +
                    "${s.totalUndoCount?.toString() ?: PENDING} |"
            )
        }
        sb.appendLine()
    }

    private fun appendFirstUnassisted(sb: StringBuilder, summary: TrialBenchmarkSummary) {
        sb.appendLine("## 6. 第一次无帮助操作（单列）")
        sb.appendLine()
        sb.appendLine("> 口径：仅纳入每位参与者第一次尝试（attemptOrdinal=1）且该次无提示帮助（helpCount=0）的记录；完成率分母仍为该过滤条件下的全部尝试，未完成/放弃保留在分母。无数据写「$PENDING」。")
        sb.appendLine()
        sb.appendLine("| 来源 | 任务 | 臂 | 符合条件的尝试数 | 完成数 | 完成率 | 中位耗时 | 耗时范围（最小～最大） |")
        sb.appendLine("| --- | --- | --- | ---: | ---: | ---: | ---: | --- |")
        for (row in summary.firstUnassistedTaskStats) {
            val s = row.stat
            sb.appendLine(
                "| ${row.source.label} | ${row.taskType.label} | ${row.arm.label} | ${s.attempts} | " +
                    "${if (s.attempts == 0) PENDING else s.completed.toString()} | ${percent(s.completionRatePercent)} | " +
                    "${formatSeconds(s.medianDurationMs)} | ${rangeSeconds(s.minDurationMs, s.maxDurationMs)} |"
            )
        }
        sb.appendLine()
    }

    private fun appendFailures(sb: StringBuilder, summary: TrialBenchmarkSummary) {
        sb.appendLine("## 7. 失败、放弃与错误类别（保留失败样本）")
        sb.appendLine()
        sb.appendLine("> 全部正式任务尝试按来源与臂汇总；不剔除失败、放弃或误操作样本。分布只写枚举类别，不记录用户原话。")
        sb.appendLine()
        sb.appendLine("| 来源 | 臂 | 正式尝试数 | 未完成数 | 放弃原因分布 | 主要错误类别分布 | 误选合计 | 误报/错误推荐合计 |")
        sb.appendLine("| --- | --- | ---: | ---: | --- | --- | ---: | ---: |")
        for (row in summary.failureRows) {
            val has = row.attempts > 0
            sb.appendLine(
                "| ${row.source.label} | ${row.arm.label} | ${row.attempts} | ${if (has) row.notCompleted.toString() else PENDING} | " +
                    "${if (!has) PENDING else distributionOrNone(row.abandonCounts, AbandonReason.entries)} | " +
                    "${if (!has) PENDING else distributionOrNone(row.primaryErrorCounts, TrialErrorCategory.entries)} | " +
                    "${if (has) row.totalWrongSelection.toString() else PENDING} | ${if (has) row.totalFalseAlert.toString() else PENDING} |"
            )
        }
        sb.appendLine()
    }

    private fun appendPaired(sb: StringBuilder, summary: TrialBenchmarkSummary) {
        sb.appendLine("## 8. 配对耗时差（按参与者 × 任务）")
        sb.appendLine()
        sb.appendLine("- 配对键 = 来源 + 参与者编号 + 任务类型；同一键下必须恰好各有 1 条旧版/手工基线与 1 条当前版记录，否则不进入配对并计入“未形成唯一配对组”。未形成唯一配对的组数：**${summary.unpairedGroupCount}**。")
        sb.appendLine("- 配对差 = 当前版耗时 − 旧版耗时（负数表示当前版更快）；包含未完成/放弃记录并按实际尝试耗时计（ITT 口径），另报两臂均完成子集。中位数：奇数取中间值、偶数取中间两数平均；范围为最小值～最大值。")
        sb.appendLine("- 不计算显著性检验；小样本仅描述趋势，不外推总体。")
        sb.appendLine()
        sb.appendLine("| 来源 | 范围 | 配对数 | 旧版中位耗时 | 当前版中位耗时 | 配对差中位数 | 配对差范围 | 两臂均完成配对数 | 均完成子集中位差 | 均完成差值范围 |")
        sb.appendLine("| --- | --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- |")
        for (stat in summary.pairedStats) {
            val scope = stat.taskType?.label ?: "全部正式任务"
            val hasBoth = stat.bothCompletedCount > 0
            sb.appendLine(
                "| ${stat.source.label} | ${cell(scope)} | ${stat.pairCount} | " +
                    "${formatSeconds(stat.baselineMedianMs)} | ${formatSeconds(stat.currentMedianMs)} | " +
                    "${formatSignedSeconds(stat.diffMedianMs)} | " +
                    "${rangeSignedSeconds(stat.diffMinMs, stat.diffMaxMs)} | ${stat.bothCompletedCount} | " +
                    "${if (hasBoth) formatSignedSeconds(stat.bothCompletedDiffMedianMs) else PENDING} | " +
                    "${if (hasBoth) rangeSignedSeconds(stat.bothCompletedDiffMinMs, stat.bothCompletedDiffMaxMs) else PENDING} |"
            )
        }
        sb.appendLine()
        if (summary.pairedDetails.isEmpty()) {
            sb.appendLine("暂无配对明细（$PENDING）。")
            sb.appendLine()
        } else {
            sb.appendLine("### 配对明细")
            sb.appendLine()
            sb.appendLine("| 来源 | 参与者 | 顺序 | 任务 | 旧版场景 | 当前版场景 | 旧版耗时 | 当前版耗时 | 配对差 | 旧版完成 | 当前版完成 | 两臂均完成 |")
            sb.appendLine("| --- | --- | --- | --- | --- | --- | ---: | ---: | ---: | --- | --- | --- |")
            for (p in summary.pairedDetails) {
                sb.appendLine(
                    "| ${p.source.label} | ${p.participantCode} | ${p.order.label} | ${p.taskType.label} | " +
                        "${p.baselineScenario.label} | ${p.currentScenario.label} | ${formatMillisSeconds(p.baselineDurationMs)} | " +
                        "${formatMillisSeconds(p.currentDurationMs)} | ${formatMillisSeconds(p.diffMs)} | " +
                        "${yesNo(p.baselineCompleted)} | ${yesNo(p.currentCompleted)} | ${yesNo(p.bothCompleted)} |"
                )
            }
            sb.appendLine()
        }
    }

    private fun appendBoundary(sb: StringBuilder, snapshot: TrialBenchmarkSnapshot, summary: TrialBenchmarkSummary) {
        sb.appendLine("## 9. 数据边界与未采集项")
        sb.appendLine()
        sb.appendLine("- 真实用户：${if (summary.realUserRecords > 0) "本机已录入 ${summary.realUserRecords} 条来源为真实用户的记录。" else "**$PENDING**（尚未录入真实参与者记录；内部样本、构造样本不替代真实用户结论）。"}")
        sb.appendLine("- 本报告不包含原话、原片、文件路径、地点、设备标识（含设备型号）或可识别个人的信息；不采集、不上传，仅由用户主动导出。")
        sb.appendLine("- 分享原片和截图需单独确认授权；与匿名统计导出互不绑定，本导出不包含任何原片或截图。")
        sb.appendLine("- 拒绝或撤回记录同意不影响拍摄、剪辑和导出；已记录数据可在应用内查看、逐条删除或一键清除。")
        sb.appendLine("- 版本标签只用于区分基线/当前构建，不改应用全局版本号；测试环境、设备条件与场景授权应另存于测试台账，不写入本匿名记录。")
        sb.appendLine("- 原意检查数据需按来源分别报告：构造样本用于规则回归，真实样本用于效果判断；本报告按来源分列，不合并计算。")
        sb.appendLine()
    }

    // ------------------------------------------------------------------ formatting helpers

    private fun percent(value: Double?): String =
        if (value == null) PENDING else String.format(Locale.US, "%.1f%%", value)

    private fun formatNumber(value: Double?): String =
        if (value == null) PENDING else String.format(Locale.US, "%.1f", value)

    private fun rangeSeconds(minMs: Long?, maxMs: Long?): String =
        if (minMs == null || maxMs == null) PENDING
        else "${formatMillisSeconds(minMs)} ～ ${formatMillisSeconds(maxMs)}"

    private fun rangeSignedSeconds(minMs: Long?, maxMs: Long?): String =
        if (minMs == null || maxMs == null) PENDING
        else "${formatSignedSeconds(minMs.toDouble())} ～ ${formatSignedSeconds(maxMs.toDouble())}"

    private fun yesNo(value: Boolean): String = if (value) "是" else "否"

    private fun <T : Any> distribution(counts: Map<T, Int>, order: List<T>): String {
        if (counts.isEmpty()) return PENDING
        return order.filter { counts.containsKey(it) }.joinToString("、") { labelOf(it) + " ×" + counts.getValue(it) }
    }

    private fun <T : Any> distributionOrNone(counts: Map<T, Int>, order: List<T>): String {
        if (counts.isEmpty()) return "无"
        return distribution(counts, order)
    }

    private fun labelOf(value: Any): String = when (value) {
        is TrialScenario -> value.label
        is TrialOrder -> value.label
        is TrialTaskType -> value.label
        is EditingExperience -> value.label
        is AbandonReason -> value.label
        is TrialErrorCategory -> value.label
        is TrialSampleSource -> value.label
        is TrialArm -> value.label
        else -> value.toString()
    }
}
