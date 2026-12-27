package com.cuelens.app.benchmark

import kotlin.math.roundToLong

/**
 * 应用内「真人试用」录入表单的纯 Kotlin 草稿与校验。
 * 只接受枚举、匿名编号与数字计数，不提供自由文本框，从结构上避免录入原话、路径或人名。
 */
data class TrialBenchmarkFormDraft(
    val sessionCode: String = "",
    val participantCode: String = "",
    val sampleSource: TrialSampleSource? = null,
    val arm: TrialArm? = null,
    val appVersion: String = "",
    val scenario: TrialScenario? = null,
    val order: TrialOrder? = null,
    val taskType: TrialTaskType? = null,
    val editingExperience: EditingExperience? = null,
    val attemptOrdinal: Int? = null,
    val durationSeconds: String = "",
    val completed: Boolean = false,
    val helpCount: String = "0",
    val undoCount: String = "0",
    val abandonReason: AbandonReason? = null,
    val primaryError: TrialErrorCategory? = null,
    val wrongSelectionCount: String = "0",
    val falseAlertCount: String = "0",
    val finalFileStatus: FinalFileStatus? = null,
    /** 可选组：存在可用片段的查询数 / 前三名命中数。 */
    val queriesWithUsableClip: String = "",
    val top3HitCount: String = "",
    /** 可选组：无匹配查询数 / 错误推荐数 / 无法顺利退出数。 */
    val noMatchQueryCount: String = "",
    val noMatchFalseRecommendationCount: String = "",
    val noMatchExitFailureCount: String = "",
    /** 可选组：必需目标数 / 离场后仍缺失的目标数。 */
    val requiredGoalCount: String = "",
    val missingGoalAfterLeaveCount: String = "",
    /** 可选组：展示过推荐的独立素材数 / 最终保留数 / 手动调整数。 */
    val recommendedClipCount: String = "",
    val retainedRecommendationCount: String = "",
    val manualAdjustedRecommendationCount: String = "",
    /** 可选组：人工标注风险数 / 已提示风险数 / 正确提示数 / 总提示数。 */
    val annotatedRiskCount: String = "",
    val promptedRiskCount: String = "",
    val correctPromptCount: String = "",
    val totalPromptCount: String = ""
)

data class TrialBenchmarkFormResult(
    val record: TrialBenchmarkRecord?,
    val error: String?
) {
    val ok: Boolean get() = record != null
}

/**
 * 真人试用表单默认值。
 *
 * 版本标签默认取当前安装包的 `versionName`（当前开发候选版本，例如 `0.23.0`），避免研究者忘记覆盖时把
 * 新旧构建的记录混在旧标签 `0.17.1-t10` 下；取不到或格式非法时回退到当前候选版本 [FALLBACK_VERSION_TAG]。
 * 版本标签仍可手动改写（1–32 位字母/数字/点/下划线/连字符），用于区分内部试用或自定义构建。
 */
object TrialBenchmarkDefaults {
    const val FALLBACK_VERSION_TAG = "0.23.0"

    fun defaultVersionTag(versionName: String?): String {
        val v = versionName?.trim().orEmpty()
        return if (TrialBenchmarkRecord.VERSION_LABEL.matches(v)) v else FALLBACK_VERSION_TAG
    }
}

object TrialBenchmarkFormParser {
    private val DECIMAL_SECONDS = Regex("^[0-9]+(\\.[0-9]{1,3})?$")
    private val NON_NEGATIVE_INT = Regex("^[0-9]{1,6}$")

    fun buildRecord(draft: TrialBenchmarkFormDraft, endedAtMs: Long): TrialBenchmarkFormResult {
        val session = draft.sessionCode.trim().uppercase()
        if (!TrialBenchmarkRecord.SESSION_CODE.matches(session)) {
            return fail("匿名会话编号格式应为 S + 3–6 位数字，例如 S001")
        }
        val participant = draft.participantCode.trim().uppercase()
        if (!TrialBenchmarkRecord.PARTICIPANT_CODE.matches(participant)) {
            return fail("匿名参与者编号格式应为 P + 2 位数字，例如 P01")
        }
        val version = draft.appVersion.trim()
        if (!TrialBenchmarkRecord.VERSION_LABEL.matches(version)) {
            return fail("版本标签只能用 1–32 位字母、数字、点、下划线或连字符（例如 0.23.0 或 0.23.0-internal）")
        }
        val sampleSource = draft.sampleSource ?: return fail("请选择样本来源")
        val arm = draft.arm ?: return fail("请选择实验臂")
        val scenario = draft.scenario ?: return fail("请选择场景")
        val order = draft.order ?: return fail("请选择顺序组")
        val taskType = draft.taskType ?: return fail("请选择任务类型")
        val experience = draft.editingExperience ?: return fail("请选择剪辑熟练度")
        val ordinal = draft.attemptOrdinal ?: return fail("请选择第几次尝试")
        if (ordinal !in 1..2) return fail("尝试序号只能是 1 或 2")
        if (!DECIMAL_SECONDS.matches(draft.durationSeconds.trim())) {
            return fail("耗时请输入非负秒数（最多 3 位小数，例如 42.5）")
        }
        val durationMs = (draft.durationSeconds.trim().toDouble() * 1000.0).roundToLong()

        val help = parseIntOrZero(draft.helpCount) ?: return fail("帮助次数请输入 0–999999 的整数")
        val undo = parseIntOrZero(draft.undoCount) ?: return fail("撤销次数请输入 0–999999 的整数")
        val wrong = parseIntOrZero(draft.wrongSelectionCount) ?: return fail("误选次数请输入 0–999999 的整数")
        val falseAlert = parseIntOrZero(draft.falseAlertCount) ?: return fail("误报/错误推荐次数请输入 0–999999 的整数")

        val abandonReason = draft.abandonReason ?: if (draft.completed) AbandonReason.NONE else {
            return fail("未完成时请选择放弃原因；若未放弃请勾选“已完成”")
        }
        if (draft.completed && abandonReason != AbandonReason.NONE) {
            return fail("已完成时放弃原因应为“未放弃”")
        }
        if (!draft.completed && abandonReason == AbandonReason.NONE) {
            return fail("未完成时必须选择一项放弃原因")
        }
        val finalFileStatus = draft.finalFileStatus ?: if (taskType == TrialTaskType.CONFIRM_AND_EXPORT) {
            return fail("“确认并导出”任务请选择最终文件状态")
        } else {
            FinalFileStatus.NOT_APPLICABLE
        }

        val search = parseGroupOrNone(
            draft.queriesWithUsableClip, draft.top3HitCount
        ) ?: return fail("“前三名命中”需同时填写存在可用片段的查询数与前三名命中数，或同时留空")
        val noMatch = parseGroupOrNone(
            draft.noMatchQueryCount, draft.noMatchFalseRecommendationCount, draft.noMatchExitFailureCount
        ) ?: return fail("“无匹配查询”需同时填写无匹配查询数、错误推荐数与无法顺利退出数，或同时留空")
        val goal = parseGroupOrNone(draft.requiredGoalCount, draft.missingGoalAfterLeaveCount)
            ?: return fail("“必需目标”需同时填写必需目标数与离场后仍缺失数，或同时留空")
        val recommend = parseGroupOrNone(
            draft.recommendedClipCount, draft.retainedRecommendationCount, draft.manualAdjustedRecommendationCount
        ) ?: return fail("“推荐区间”需同时填写独立素材数、最终保留数与手动调整数，或同时留空")
        val intent = parseGroupOrNone(
            draft.annotatedRiskCount, draft.promptedRiskCount, draft.correctPromptCount, draft.totalPromptCount
        ) ?: return fail("“原意检查”需同时填写标注风险数、已提示风险数、正确提示数与总提示数，或同时留空")

        val record = TrialBenchmarkRecord(
            sessionCode = session,
            participantCode = participant,
            sampleSource = sampleSource,
            arm = arm,
            appVersion = version,
            scenario = scenario,
            order = order,
            taskType = taskType,
            editingExperience = experience,
            attemptOrdinal = ordinal,
            startedAtMs = (endedAtMs - durationMs).coerceAtLeast(0L),
            durationMs = durationMs,
            completed = draft.completed,
            helpCount = help,
            undoCount = undo,
            abandonReason = abandonReason,
            primaryError = draft.primaryError ?: TrialErrorCategory.NONE,
            wrongSelectionCount = wrong,
            falseAlertCount = falseAlert,
            finalFileStatus = finalFileStatus,
            queriesWithUsableClip = search?.getOrNull(0),
            top3HitCount = search?.getOrNull(1),
            noMatchQueryCount = noMatch?.getOrNull(0),
            noMatchFalseRecommendationCount = noMatch?.getOrNull(1),
            noMatchExitFailureCount = noMatch?.getOrNull(2),
            requiredGoalCount = goal?.getOrNull(0),
            missingGoalAfterLeaveCount = goal?.getOrNull(1),
            recommendedClipCount = recommend?.getOrNull(0),
            retainedRecommendationCount = recommend?.getOrNull(1),
            manualAdjustedRecommendationCount = recommend?.getOrNull(2),
            annotatedRiskCount = intent?.getOrNull(0),
            promptedRiskCount = intent?.getOrNull(1),
            correctPromptCount = intent?.getOrNull(2),
            totalPromptCount = intent?.getOrNull(3)
        )
        if (!record.isValid) {
            return fail("记录校验失败：请检查分子不超过分母；同组计数需填全；部分提示数不得超过标注风险数")
        }
        return TrialBenchmarkFormResult(record, null)
    }

    private fun parseIntOrZero(raw: String): Int? {
        val trimmed = raw.trim().ifEmpty { "0" }
        if (!NON_NEGATIVE_INT.matches(trimmed)) return null
        return trimmed.toInt()
    }

    /** 全空返回空列表；全填返回整数列表；部分填写或非法数字返回 null。 */
    private fun parseGroupOrNone(vararg raw: String): List<Int>? {
        val trimmed = raw.map { it.trim() }
        if (trimmed.all { it.isEmpty() }) return emptyList()
        if (trimmed.any { it.isEmpty() }) return null
        if (trimmed.any { !NON_NEGATIVE_INT.matches(it) }) return null
        return trimmed.map { it.toInt() }
    }

    private fun fail(message: String) = TrialBenchmarkFormResult(null, message)
}
