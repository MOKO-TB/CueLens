package com.cuelens.app.benchmark

/**
 * 任务卡 10 的匿名真人试用模型。
 *
 * 隐私边界：这里只允许匿名编号、版本标签、枚举与计数，不提供原话、原片、文件路径、地点、
 * 设备标识、姓名、学号或自由文本字段。记录默认关闭，必须由 [TrialBenchmarkStore] 收到明确同意。
 */
enum class TrialSampleSource(val label: String) {
    CONSTRUCTED("构造样本"),
    INTERNAL("内部样本"),
    REAL("真实用户")
}

enum class TrialArm(val label: String) {
    BASELINE("旧版/手工基线"),
    CURRENT("当前版")
}

/** 两个难度相近的授权场景；授权状态由研究者另存，不在匿名记录中填写地点或权利人。 */
enum class TrialScenario(val label: String) {
    SCENE_A("场景A"),
    SCENE_B("场景B")
}

enum class TrialTaskType(val label: String) {
    COMPLETE_FIVE_SHOTS("完成五镜"),
    FIND_QUOTE_PICTURE("找一句话的画面"),
    HANDLE_GAP("处理一处缺口"),
    CONFIRM_AND_EXPORT("确认并导出"),
    TOOL_SMOKE("工具内部试跑")
}

enum class TrialOrder(val label: String) {
    AB("先旧后新"),
    BA("先新后旧")
}

enum class EditingExperience(val label: String) {
    NONE("未剪过"),
    SOME("偶尔剪"),
    EXPERIENCED("经常剪")
}

enum class FinalFileStatus(val label: String) {
    NOT_APPLICABLE("本任务不要求"),
    NOT_CREATED("未生成"),
    CREATED_PLAYABLE("已生成且可播放"),
    CREATED_UNPLAYABLE("已生成但不可播放")
}

enum class AbandonReason(val label: String) {
    NONE("未放弃"),
    TIME_LIMIT("达到时限"),
    CONFUSED("不知如何继续"),
    FEATURE_NOT_FOUND("找不到入口"),
    MEDIA_MISSING("素材缺失"),
    EXPORT_FAILED("导出失败"),
    OTHER("其它（不填细节）")
}

enum class TrialErrorCategory(val label: String) {
    NONE("无"),
    WRONG_SELECTION("误选素材"),
    FALSE_RECOMMENDATION("错误推荐/误报"),
    MISSING_MEDIA("素材缺失"),
    EXPORT_FAILED("导出失败"),
    NAVIGATION_LOST("迷失入口"),
    OTHER("其它（不填细节）")
}

/**
 * 一条匿名任务尝试。计数字段使用 null 表示“本任务不适用/未采集”，0 表示“确实为零”。
 * 同一素材多次推荐时，recommendedClipCount 必须按独立素材去重；retainedRecommendationCount
 * 只统计最终保留的推荐区间数。所有分子分母都必须保留失败尝试，不得事后剔除。
 */
data class TrialBenchmarkRecord(
    val id: Long = 0L,
    val sessionCode: String,
    val participantCode: String,
    val sampleSource: TrialSampleSource,
    val arm: TrialArm,
    val appVersion: String,
    val scenario: TrialScenario,
    val order: TrialOrder,
    val taskType: TrialTaskType,
    val editingExperience: EditingExperience,
    /** 1 = 该参与者第一次无帮助操作；2 = 交叉后的第二次。 */
    val attemptOrdinal: Int,
    val startedAtMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    val helpCount: Int,
    val undoCount: Int,
    val abandonReason: AbandonReason,
    val primaryError: TrialErrorCategory,
    val wrongSelectionCount: Int = 0,
    val falseAlertCount: Int = 0,
    val finalFileStatus: FinalFileStatus = FinalFileStatus.NOT_APPLICABLE,
    val queriesWithUsableClip: Int? = null,
    val top3HitCount: Int? = null,
    val noMatchQueryCount: Int? = null,
    val noMatchFalseRecommendationCount: Int? = null,
    val noMatchExitFailureCount: Int? = null,
    val requiredGoalCount: Int? = null,
    val missingGoalAfterLeaveCount: Int? = null,
    val recommendedClipCount: Int? = null,
    val retainedRecommendationCount: Int? = null,
    /** 手动改过推荐边界 / 改用整段的推荐区间数（不论最终是否保留，用于说明“手动修改”）。 */
    val manualAdjustedRecommendationCount: Int? = null,
    val annotatedRiskCount: Int? = null,
    val promptedRiskCount: Int? = null,
    val correctPromptCount: Int? = null,
    val totalPromptCount: Int? = null
) {
    val endedAtMs: Long get() = startedAtMs + durationMs

    val isValid: Boolean
        get() {
            if (!SESSION_CODE.matches(sessionCode) || !PARTICIPANT_CODE.matches(participantCode)) return false
            if (!VERSION_LABEL.matches(appVersion)) return false
            if (attemptOrdinal !in 1..2 || startedAtMs < 0L || durationMs < 0L) return false
            if (helpCount < 0 || undoCount < 0 || wrongSelectionCount < 0 || falseAlertCount < 0) return false
            if (completed && abandonReason != AbandonReason.NONE) return false
            if (!completed && abandonReason == AbandonReason.NONE) return false
            if (finalFileStatus == FinalFileStatus.CREATED_PLAYABLE && !completed) return false
            if (taskType == TrialTaskType.CONFIRM_AND_EXPORT &&
                finalFileStatus !in setOf(FinalFileStatus.NOT_CREATED, FinalFileStatus.CREATED_PLAYABLE, FinalFileStatus.CREATED_UNPLAYABLE)
            ) return false
            return countsAreValid()
        }

    /**
     * 指标计数按组采集：每组要么全部留空（本次未采集），要么全部填写，避免只录分子不录分母。
     * 所有计数必须非负，分子不得超过对应分母；失败与放弃样本保留在分母中。
     */
    private fun countsAreValid(): Boolean {
        if (!nonNegativeCounts(
                queriesWithUsableClip, top3HitCount, noMatchQueryCount,
                noMatchFalseRecommendationCount, noMatchExitFailureCount,
                requiredGoalCount, missingGoalAfterLeaveCount,
                recommendedClipCount, retainedRecommendationCount, manualAdjustedRecommendationCount,
                annotatedRiskCount, promptedRiskCount, correctPromptCount, totalPromptCount
            )
        ) return false
        if (!samePresence(queriesWithUsableClip, top3HitCount)) return false
        if (!samePresence(noMatchQueryCount, noMatchFalseRecommendationCount, noMatchExitFailureCount)) return false
        if (!samePresence(requiredGoalCount, missingGoalAfterLeaveCount)) return false
        if (!samePresence(recommendedClipCount, retainedRecommendationCount, manualAdjustedRecommendationCount)) return false
        if (!samePresence(annotatedRiskCount, promptedRiskCount, correctPromptCount, totalPromptCount)) return false

        if (top3HitCount != null && queriesWithUsableClip != null && top3HitCount > queriesWithUsableClip) return false
        if (noMatchFalseRecommendationCount != null && noMatchQueryCount != null &&
            noMatchFalseRecommendationCount > noMatchQueryCount
        ) return false
        if (noMatchExitFailureCount != null && noMatchQueryCount != null && noMatchExitFailureCount > noMatchQueryCount) return false
        if (missingGoalAfterLeaveCount != null && requiredGoalCount != null &&
            missingGoalAfterLeaveCount > requiredGoalCount
        ) return false
        if (retainedRecommendationCount != null && recommendedClipCount != null &&
            retainedRecommendationCount > recommendedClipCount
        ) return false
        if (manualAdjustedRecommendationCount != null && recommendedClipCount != null &&
            manualAdjustedRecommendationCount > recommendedClipCount
        ) return false
        if (promptedRiskCount != null && totalPromptCount != null && promptedRiskCount > totalPromptCount) return false
        if (correctPromptCount != null && totalPromptCount != null && correctPromptCount > totalPromptCount) return false
        if (correctPromptCount != null && promptedRiskCount != null && correctPromptCount > promptedRiskCount) return false
        // 正确提示必须是人工标注过的风险；误报可以超过已标注风险数，此时“已提示风险数 / 已标注风险数”可大于 100%。
        if (correctPromptCount != null && annotatedRiskCount != null && correctPromptCount > annotatedRiskCount) return false
        return true
    }

    private fun samePresence(vararg values: Int?): Boolean =
        values.all { it != null } || values.all { it == null }

    private fun nonNegativeCounts(vararg values: Int?): Boolean = values.all { it == null || it >= 0 }

    companion object {
        val SESSION_CODE = Regex("^S[0-9]{3,6}$")
        val PARTICIPANT_CODE = Regex("^P[0-9]{2}$")
        val VERSION_LABEL = Regex("^[A-Za-z0-9._-]{1,32}$")
    }
}

/** 本机快照：两个同意开关都默认关闭；撤回同意只阻止新增，不暗中删除已有记录。 */
data class TrialBenchmarkSnapshot(
    val recordingConsent: Boolean = false,
    val mediaSharingConsent: Boolean = false,
    val records: List<TrialBenchmarkRecord> = emptyList(),
    val nextId: Long = 1L
)
