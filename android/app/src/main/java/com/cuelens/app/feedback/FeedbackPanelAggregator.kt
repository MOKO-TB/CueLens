package com.cuelens.app.feedback

import com.cuelens.app.data.TelemetryRecordEntity
import kotlin.math.roundToInt

/** 问题选项的统一中文标签（UI 与导出共用，保证口径一致）。 */
object FeedbackLabels {
    /** 场景模板可选项（显示名）。 */
    val SCENE_OPTIONS: List<String> = listOf("美食探店", "城市旅行", "校园活动", "日常记录", "其他")

    /** 导出完成后的非强制邀请最多允许「稍后再说」的次数，超过后自动静默。 */
    const val MAX_SOFT_DISMISSALS: Int = FeedbackPanelStore.MAX_SOFT_DISMISSALS

    fun guidanceUseful(state: TriState?): String = when (state) {
        TriState.POSITIVE -> "有用"
        TriState.NEUTRAL -> "一般"
        TriState.NEGATIVE -> "没用"
        null -> ""
    }

    fun meetsExpectation(state: TriState?): String = when (state) {
        TriState.POSITIVE -> "符合"
        TriState.NEUTRAL -> "部分符合"
        TriState.NEGATIVE -> "不符合"
        null -> ""
    }

    fun aiHintsDisturbing(state: TriState?): String = when (state) {
        TriState.POSITIVE -> "不打扰"
        TriState.NEUTRAL -> "偶尔打扰"
        TriState.NEGATIVE -> "经常打扰"
        null -> ""
    }

    fun yesNo(value: Boolean?): String = when (value) {
        true -> "是"
        false -> "否"
        null -> ""
    }

    fun satisfactionStars(value: Int): String = "${value} 星"

    fun finished(value: Boolean): String = if (value) "成片" else "未成片"
}

/** 对照评测表单解析（纯 Kotlin，便于单测）：把输入框文本解析为 [ComparisonArm]。 */
object ComparisonFormParser {
    fun parseArm(
        materialText: String,
        wasteText: String,
        minutesText: String,
        finished: Boolean,
        score: Int?
    ): ComparisonArm? {
        val material = materialText.trim().toIntOrNull() ?: return null
        val waste = wasteText.trim().ifEmpty { "0" }.toIntOrNull() ?: return null
        val minutes = minutesText.trim().ifEmpty { "0" }.toIntOrNull() ?: return null
        val arm = ComparisonArm(
            materialCount = material,
            wasteCount = waste,
            totalMinutes = minutes,
            finished = finished,
            score = score ?: return null
        )
        return if (arm.isValid) arm else null
    }
}

/**
 * 匿名环境信息构造：把设备信息与本机遥测汇总成 [AnonymousContext]。
 * 不读取任何账号、IMEI、位置或文件路径。
 */
object AnonymousContextBuilder {
    /** 已有遥测中「实时看图导演」调用的任务类型。 */
    const val LIVE_DIRECTOR_TASK_TYPE = "LIVE_DIRECTOR_VLM"

    fun build(
        deviceModel: String,
        androidVersion: String,
        appVersionName: String,
        hasApiKey: Boolean,
        exportSuccessCount: Int,
        exportFailCount: Int,
        exportDurationSamplesMs: List<Long>,
        telemetryRecords: List<TelemetryRecordEntity>
    ): AnonymousContext {
        val durations = exportDurationSamplesMs.filter { it >= 0L }.sorted()
        return AnonymousContext(
            deviceModel = deviceModel.trim(),
            androidVersion = androidVersion.trim(),
            appVersionName = appVersionName.trim(),
            hasApiKey = hasApiKey,
            exportSuccessCount = exportSuccessCount.coerceAtLeast(0),
            exportFailCount = exportFailCount.coerceAtLeast(0),
            exportDurationP50Ms = FeedbackPanelAggregator.percentile(durations, 50),
            exportDurationP95Ms = FeedbackPanelAggregator.percentile(durations, 95),
            liveDirectorCallCount = telemetryRecords.count { it.taskType == LIVE_DIRECTOR_TASK_TYPE },
            telemetryRecordCount = telemetryRecords.size
        )
    }
}

/**
 * 导出完成后的非强制邀请策略：
 * - 已同意或已提交过反馈 → 不再邀请；
 * - 用户选择「不再提示」→ 永不邀请；
 * - 「稍后再说」超过 [FeedbackLabels.MAX_SOFT_DISMISSALS] 次 → 自动静默（不打扰）。
 */
object FeedbackInvitePolicy {
    fun shouldInviteAfterExport(
        hasConsented: Boolean,
        inviteMuted: Boolean,
        feedbackCount: Int,
        softDismissCount: Int
    ): Boolean = !hasConsented && !inviteMuted && feedbackCount == 0 &&
        softDismissCount < FeedbackLabels.MAX_SOFT_DISMISSALS
}

/** 单臂（CueLens 或基线）的聚合统计。 */
data class ArmStats(
    val sampleCount: Int,
    val avgMaterialCount: Float,
    val wasteRatePercent: Float,
    val totalTimeP50Min: Int,
    val totalTimeP95Min: Int,
    val finishRatePercent: Float,
    val avgScore: Float
) {
    companion object {
        val EMPTY = ArmStats(0, 0f, 0f, 0, 0, 0f, 0f)
    }
}

/** 面板整体聚合结果，供 UI 展示与 Markdown 报告使用。 */
data class FeedbackPanelSummary(
    val feedbackCount: Int,
    val avgSatisfaction: Float,
    /** 1★..5★ 各档人数。 */
    val satisfactionCounts: Map<Int, Int>,
    val promoterCount: Int,
    val passiveCount: Int,
    val detractorCount: Int,
    /** NPS（-100..100），无样本时为 null。5 分=推荐者，4 分=中立，≤3 分=贬损者。 */
    val nps: Int?,
    val guidanceUsefulPercent: Float?,
    val guidanceAnsweredCount: Int,
    val editMeetsExpectationPercent: Float?,
    val editAnsweredCount: Int,
    /** 「经常打扰」占比（越低越好）。 */
    val aiHintDisturbingPercent: Float?,
    val aiHintAnsweredCount: Int,
    val wouldReusePercent: Float?,
    val wouldReuseAnsweredCount: Int,
    val sceneCounts: Map<String, Int>,
    val deviceCounts: Map<String, Int>,
    val apiKeyConfiguredPercent: Float?,
    val comparisonCount: Int,
    val cueLens: ArmStats,
    val baseline: ArmStats,
    /** 总耗时 P50 相对基线节省的百分比（正数 = CueLens 更快），无对照时为 null。 */
    val totalTimeSavedPercent: Float?,
    /** 废片率差（CueLens − 基线，负数 = CueLens 废片更少）。 */
    val wasteRateDeltaPoints: Float?,
    /** 成片率差（CueLens − 基线，正数 = CueLens 更高）。 */
    val finishRateDeltaPoints: Float?,
    /** 主观评分差（CueLens − 基线）。 */
    val scoreDelta: Float?
)

/** 纯 Kotlin 聚合：样本数、均分、NPS、占比、耗时 P50 / P95、成功率与对照差值。 */
object FeedbackPanelAggregator {

    /** 最近秩分位数（与现有遥测面板口径一致）：percent ∈ [0, 100]，空列表返回 0。 */
    fun percentile(values: List<Long>, percent: Int): Long {
        if (values.isEmpty()) return 0L
        val sorted = values.sorted()
        val p = percent.coerceIn(0, 100)
        val index = ((sorted.size - 1) * p / 100f).toInt().coerceIn(0, sorted.size - 1)
        return sorted[index]
    }

    private fun Int.percentOf(total: Int): Float? = if (total <= 0) null else (this * 100f) / total

    private fun armStats(arms: List<ComparisonArm>): ArmStats {
        if (arms.isEmpty()) return ArmStats.EMPTY
        val minutes = arms.map { it.totalMinutes.toLong() }
        val material = arms.sumOf { it.materialCount }
        val waste = arms.sumOf { it.wasteCount }
        return ArmStats(
            sampleCount = arms.size,
            avgMaterialCount = arms.map { it.materialCount }.average().toFloat(),
            wasteRatePercent = if (material > 0) (waste * 100f) / material else 0f,
            totalTimeP50Min = percentile(minutes, 50).toInt(),
            totalTimeP95Min = percentile(minutes, 95).toInt(),
            finishRatePercent = arms.count { it.finished }.percentOf(arms.size) ?: 0f,
            avgScore = arms.map { it.score }.average().toFloat()
        )
    }

    fun aggregate(snapshot: FeedbackPanelSnapshot): FeedbackPanelSummary {
        val feedbacks = snapshot.feedbacks
        val n = feedbacks.size
        val satisfactionCounts = (1..5).associateWith { star -> feedbacks.count { it.input.overallSatisfaction == star } }
        val promoters = satisfactionCounts.getValue(5)
        val passives = satisfactionCounts.getValue(4)
        val detractors = n - promoters - passives

        fun positive(list: List<TriState>) = list.count { it == TriState.POSITIVE }.percentOf(list.size)
        fun negative(list: List<TriState>) = list.count { it == TriState.NEGATIVE }.percentOf(list.size)

        val guidance = feedbacks.mapNotNull { it.input.shootingGuidanceUseful }
        val edit = feedbacks.mapNotNull { it.input.editResultMeetsExpectation }
        val aiHint = feedbacks.mapNotNull { it.input.aiHintsDisturbing }
        val reuse = feedbacks.mapNotNull { it.input.wouldUseAgain }

        val cueArms = snapshot.comparisons.map { it.cueLens }
        val baseArms = snapshot.comparisons.map { it.baseline }
        val cue = armStats(cueArms)
        val base = armStats(baseArms)
        val hasComparison = snapshot.comparisons.isNotEmpty()

        return FeedbackPanelSummary(
            feedbackCount = n,
            avgSatisfaction = if (n > 0) feedbacks.map { it.input.overallSatisfaction }.average().toFloat() else 0f,
            satisfactionCounts = satisfactionCounts,
            promoterCount = promoters,
            passiveCount = passives,
            detractorCount = detractors,
            nps = if (n > 0) (((promoters - detractors) * 100f) / n).roundToInt() else null,
            guidanceUsefulPercent = positive(guidance),
            guidanceAnsweredCount = guidance.size,
            editMeetsExpectationPercent = positive(edit),
            editAnsweredCount = edit.size,
            aiHintDisturbingPercent = negative(aiHint),
            aiHintAnsweredCount = aiHint.size,
            wouldReusePercent = reuse.count { it }.percentOf(reuse.size),
            wouldReuseAnsweredCount = reuse.size,
            sceneCounts = countBy(feedbacks.map { it.input.sceneTemplate }.filter { it.isNotBlank() }),
            deviceCounts = countBy(feedbacks.map { it.context.deviceModel }.filter { it.isNotBlank() }),
            apiKeyConfiguredPercent = feedbacks.count { it.context.hasApiKey }.percentOf(n),
            comparisonCount = snapshot.comparisons.size,
            cueLens = cue,
            baseline = base,
            totalTimeSavedPercent = if (hasComparison && base.totalTimeP50Min > 0) {
                ((base.totalTimeP50Min - cue.totalTimeP50Min) * 100f) / base.totalTimeP50Min
            } else null,
            wasteRateDeltaPoints = if (hasComparison) cue.wasteRatePercent - base.wasteRatePercent else null,
            finishRateDeltaPoints = if (hasComparison) cue.finishRatePercent - base.finishRatePercent else null,
            scoreDelta = if (hasComparison) cue.avgScore - base.avgScore else null
        )
    }

    private fun countBy(values: List<String>): Map<String, Int> =
        values.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.associate { it.key to it.value }
}
