package com.cuelens.app.feedback

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 匿名导出：试用反馈 CSV、对照评测 CSV 与 Markdown 汇总报告（纯字符串构建，无 Android 依赖）。
 * 所有自由文本在写入前都会经过 [FeedbackSanitizer] 脱敏；文件落盘见
 * [com.cuelens.app.data.FeedbackPanelFileExporter]。
 */
object FeedbackPanelExporter {
    const val FEEDBACK_CSV_HEADER =
        "id,created_at,overall_satisfaction,shooting_guidance_useful,edit_meets_expectation,ai_hints_disturbing," +
            "would_use_again,scene_template,suggestion,device_model,android_version,app_version,has_api_key," +
            "export_success_count,export_fail_count,export_duration_p50_ms,export_duration_p95_ms," +
            "live_director_call_count,telemetry_record_count"
    const val COMPARISON_CSV_HEADER =
        "id,created_at,scene,cuelens_material_count,cuelens_waste_count,cuelens_total_minutes,cuelens_finished," +
            "cuelens_score,baseline_material_count,baseline_waste_count,baseline_total_minutes,baseline_finished,baseline_score"

    fun formatDateTime(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    /** 毫秒 → 人类可读时长（如 `12.3 s` / `2 m 05 s`）。 */
    fun formatDurationMs(ms: Long): String {
        if (ms < 60_000L) return String.format(Locale.US, "%.1f s", ms / 1000f)
        val minutes = ms / 60_000L
        val seconds = (ms % 60_000L) / 1000L
        return String.format(Locale.US, "%d m %02d s", minutes, seconds)
    }

    fun percent(value: Float?): String =
        if (value == null) "—" else String.format(Locale.US, "%.1f%%", value)

    private fun signed(value: Float?, suffix: String = "", decimals: Int = 1): String {
        if (value == null) return "—"
        val fmt = "%+." + decimals + "f"
        return String.format(Locale.US, fmt, value) + suffix
    }

    fun buildFeedbackCsv(feedbacks: List<TrialFeedback>): String {
        val sb = StringBuilder()
        sb.appendLine(FEEDBACK_CSV_HEADER)
        feedbacks.forEach { f ->
            val c = f.context
            val fields = listOf(
                f.id.toString(),
                formatDateTime(f.createdAtMs),
                f.input.overallSatisfaction.toString(),
                FeedbackLabels.guidanceUseful(f.input.shootingGuidanceUseful),
                FeedbackLabels.meetsExpectation(f.input.editResultMeetsExpectation),
                FeedbackLabels.aiHintsDisturbing(f.input.aiHintsDisturbing),
                FeedbackLabels.yesNo(f.input.wouldUseAgain),
                FeedbackSanitizer.sanitize(f.input.sceneTemplate),
                FeedbackSanitizer.sanitize(f.input.suggestion),
                FeedbackSanitizer.sanitize(c.deviceModel),
                FeedbackSanitizer.sanitize(c.androidVersion),
                FeedbackSanitizer.sanitize(c.appVersionName),
                if (c.hasApiKey) "yes" else "no",
                c.exportSuccessCount.toString(),
                c.exportFailCount.toString(),
                c.exportDurationP50Ms.toString(),
                c.exportDurationP95Ms.toString(),
                c.liveDirectorCallCount.toString(),
                c.telemetryRecordCount.toString()
            )
            sb.appendLine(fields.joinToString(",") { csvEscape(it) })
        }
        return sb.toString()
    }

    fun buildComparisonCsv(records: List<ComparisonRecord>): String {
        val sb = StringBuilder()
        sb.appendLine(COMPARISON_CSV_HEADER)
        records.forEach { r ->
            val fields = listOf(
                r.id.toString(),
                formatDateTime(r.createdAtMs),
                FeedbackSanitizer.sanitize(r.scene),
                r.cueLens.materialCount.toString(),
                r.cueLens.wasteCount.toString(),
                r.cueLens.totalMinutes.toString(),
                if (r.cueLens.finished) "yes" else "no",
                r.cueLens.score.toString(),
                r.baseline.materialCount.toString(),
                r.baseline.wasteCount.toString(),
                r.baseline.totalMinutes.toString(),
                if (r.baseline.finished) "yes" else "no",
                r.baseline.score.toString()
            )
            sb.appendLine(fields.joinToString(",") { csvEscape(it) })
        }
        return sb.toString()
    }

    /** Markdown 汇总报告：样本数、均分、NPS、分项占比、对照评测（P50 / P95、成功率）与数据说明。 */
    fun buildMarkdownReport(snapshot: FeedbackPanelSnapshot, generatedAtMs: Long): String {
        val s = FeedbackPanelAggregator.aggregate(snapshot)
        val sb = StringBuilder()
        sb.appendLine("# CueLens 体验反馈与对照评测汇总报告（匿名）")
        sb.appendLine()
        sb.appendLine("> 生成时间：${formatDateTime(generatedAtMs)} · 数据仅保存在本机，导出内容已脱敏（不含姓名、账号、本机路径）。")
        sb.appendLine()

        sb.appendLine("## 1. 样本概况")
        sb.appendLine()
        sb.appendLine("| 指标 | 数值 |")
        sb.appendLine("| --- | --- |")
        sb.appendLine("| 试用反馈样本数 | ${s.feedbackCount} |")
        sb.appendLine("| 对照评测记录数 | ${s.comparisonCount} |")
        sb.appendLine("| 已配置 AI Key 占比 | ${percent(s.apiKeyConfiguredPercent)} |")
        sb.appendLine("| 设备型号分布 | ${distribution(s.deviceCounts)} |")
        sb.appendLine("| 场景模板分布 | ${distribution(s.sceneCounts)} |")
        sb.appendLine()

        sb.appendLine("## 2. 整体满意度与 NPS")
        sb.appendLine()
        sb.appendLine("| 指标 | 数值 |")
        sb.appendLine("| --- | --- |")
        sb.appendLine("| 满意度均分（1–5） | ${if (s.feedbackCount > 0) String.format(Locale.US, "%.2f", s.avgSatisfaction) else "—"} |")
        sb.appendLine(
            "| 星级分布（1★ / 2★ / 3★ / 4★ / 5★） | " +
                (1..5).joinToString(" / ") { s.satisfactionCounts[it].toString() } + " |"
        )
        sb.appendLine(
            "| NPS（5 分=推荐者，4 分=中立，≤3 分=贬损者） | " +
                (s.nps?.let { signed(it.toFloat(), "", 0) } ?: "—") + " |"
        )
        sb.appendLine("| 推荐者 / 中立 / 贬损者 | ${s.promoterCount} / ${s.passiveCount} / ${s.detractorCount} |")
        sb.appendLine()

        sb.appendLine("## 3. 分项反馈")
        sb.appendLine()
        sb.appendLine("| 问题 | 占比 | 作答数 |")
        sb.appendLine("| --- | --- | --- |")
        sb.appendLine("| 拍摄引导是否有用（正向占比） | ${percent(s.guidanceUsefulPercent)} | ${s.guidanceAnsweredCount} |")
        sb.appendLine("| 剪辑结果是否符合预期（正向占比） | ${percent(s.editMeetsExpectationPercent)} | ${s.editAnsweredCount} |")
        sb.appendLine("| AI 提示是否打扰（「经常打扰」占比，越低越好） | ${percent(s.aiHintDisturbingPercent)} | ${s.aiHintAnsweredCount} |")
        sb.appendLine("| 是否愿意再用（「是」占比） | ${percent(s.wouldReusePercent)} | ${s.wouldReuseAnsweredCount} |")
        sb.appendLine()

        sb.appendLine("## 4. 对照评测：CueLens vs 系统相机 + 通用剪辑")
        sb.appendLine()
        sb.appendLine("| 指标 | CueLens | 系统相机 + 通用剪辑 | 差值（CueLens − 基线） |")
        sb.appendLine("| --- | --- | --- | --- |")
        sb.appendLine("| 样本数 | ${s.cueLens.sampleCount} | ${s.baseline.sampleCount} | — |")
        sb.appendLine("| 平均素材数 | ${avg(s.cueLens.avgMaterialCount, s.cueLens.sampleCount)} | ${avg(s.baseline.avgMaterialCount, s.baseline.sampleCount)} | ${signed(delta(s.cueLens.avgMaterialCount, s.baseline.avgMaterialCount))} |")
        sb.appendLine("| 废片率 | ${percent(s.cueLens.wasteRatePercent)} | ${percent(s.baseline.wasteRatePercent)} | ${signed(s.wasteRateDeltaPoints, " pt")} |")
        sb.appendLine("| 总耗时 P50 / P95（分钟） | ${s.cueLens.totalTimeP50Min} / ${s.cueLens.totalTimeP95Min} | ${s.baseline.totalTimeP50Min} / ${s.baseline.totalTimeP95Min} | 耗时节省 ${percent(s.totalTimeSavedPercent)} |")
        sb.appendLine("| 成片率 | ${percent(s.cueLens.finishRatePercent)} | ${percent(s.baseline.finishRatePercent)} | ${signed(s.finishRateDeltaPoints, " pt")} |")
        sb.appendLine("| 主观评分均分（1–5） | ${avg(s.cueLens.avgScore, s.cueLens.sampleCount)} | ${avg(s.baseline.avgScore, s.baseline.sampleCount)} | ${signed(s.scoreDelta)} |")
        sb.appendLine()

        sb.appendLine("## 5. 数据说明与已知限制")
        sb.appendLine()
        sb.appendLine("- 所有记录仅保存在本机应用私有存储，用户同意后才会记录；导出文件由用户主动触发，不会自动上传。")
        sb.appendLine("- 自动附带的匿名信息只有：设备型号、Android 版本、应用版本、是否配置 AI Key、本机导出成功 / 失败次数与耗时 P50 / P95、实时看图导演调用次数。")
        sb.appendLine("- 自由文本导出前已自动脱敏（本机路径、链接、邮箱、手机号、疑似校名会被替换为占位符），但无法可靠识别人名，请导出前自行复核。")
        sb.appendLine("- 对照评测数据为用户自报，面板只做聚合，不做真伪判断；样本量较小（< 10）时 NPS 与 P95 波动较大，仅供参考。")
        sb.appendLine()

        if (snapshot.comparisons.isNotEmpty()) {
            sb.appendLine("## 附录 A. 对照评测明细")
            sb.appendLine()
            sb.appendLine("| 时间 | 场景 | CueLens（素材/废片/耗时/成片/评分） | 基线（素材/废片/耗时/成片/评分） |")
            sb.appendLine("| --- | --- | --- | --- |")
            snapshot.comparisons.forEach { r ->
                sb.appendLine(
                    "| ${formatDateTime(r.createdAtMs)} | ${FeedbackSanitizer.sanitize(r.scene)} | ${armCell(r.cueLens)} | ${armCell(r.baseline)} |"
                )
            }
            sb.appendLine()
        }

        if (snapshot.feedbacks.isNotEmpty()) {
            sb.appendLine("## 附录 B. 试用反馈明细")
            sb.appendLine()
            sb.appendLine("| 时间 | 满意度 | 场景模板 | 设备 | Android | AI Key | 导出成功/失败 | 建议（已脱敏） |")
            sb.appendLine("| --- | --- | --- | --- | --- | --- | --- | --- |")
            snapshot.feedbacks.forEach { f ->
                sb.appendLine(
                    "| ${formatDateTime(f.createdAtMs)} | ${f.input.overallSatisfaction}★ | " +
                        "${mdCell(f.input.sceneTemplate)} | ${mdCell(f.context.deviceModel)} | " +
                        "${mdCell(f.context.androidVersion)} | ${if (f.context.hasApiKey) "已配置" else "未配置"} | " +
                        "${f.context.exportSuccessCount}/${f.context.exportFailCount} | ${mdCell(f.input.suggestion)} |"
                )
            }
            sb.appendLine()
        }

        return sb.toString()
    }

    private fun armCell(a: ComparisonArm): String =
        "${a.materialCount}/${a.wasteCount}/${a.totalMinutes} min/${if (a.finished) "成片" else "未成片"}/${a.score}★"

    private fun avg(value: Float, sampleCount: Int): String =
        if (sampleCount <= 0) "—" else String.format(Locale.US, "%.2f", value)

    private fun delta(a: Float, b: Float): Float? = if (a == 0f && b == 0f) null else a - b

    private fun distribution(counts: Map<String, Int>): String =
        if (counts.isEmpty()) "—" else counts.entries.joinToString("、") { "${FeedbackSanitizer.sanitize(it.key)} ×${it.value}" }

    /** Markdown 表格单元格：脱敏 + 折叠换行 + 转义竖线；空文本显示为「—」。 */
    fun mdCell(raw: String): String =
        FeedbackSanitizer.sanitize(raw)
            .replace("\r", " ")
            .replace("\n", " ")
            .replace("|", "\\|")
            .ifBlank { "—" }

    /** 与现有遥测导出一致的 CSV 转义。 */
    fun csvEscape(raw: String): String {
        val needsQuote = raw.contains(',') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')
        if (!needsQuote) return raw
        return "\"${raw.replace("\"", "\"\"")}\""
    }
}
