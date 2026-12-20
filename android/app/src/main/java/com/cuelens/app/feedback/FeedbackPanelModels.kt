package com.cuelens.app.feedback

/**
 * 「体验反馈与评测」模块的纯 Kotlin 数据模型与本机存储（无 Android 依赖，便于 JVM 单测）。
 *
 * 数据诚实与匿名约束：
 * - 所有记录仅保存在本机应用私有存储，用户同意后才会记录；
 * - 自动附带的环境信息只有设备型号、Android 版本、是否配置 Key 与本机遥测汇总，
 *   绝不包含姓名、账号、本机路径等可识别信息；
 * - 自由文本在导出前统一经过 [FeedbackSanitizer] 脱敏。
 */

/** 三态主观评价（正向 / 中立 / 负向）。各问题的中文标签见 [FeedbackLabels]。 */
enum class TriState { POSITIVE, NEUTRAL, NEGATIVE }

/** 用户在面板里填写的结构化试用反馈（不含自动附带的匿名环境）。 */
data class TrialFeedbackInput(
    /** 整体满意度 1–5（必填）。 */
    val overallSatisfaction: Int,
    /** 拍摄引导（缺口雷达 / 镜头清单 / 实时看图导演）是否有用。 */
    val shootingGuidanceUseful: TriState? = null,
    /** 剪辑结果是否符合预期。 */
    val editResultMeetsExpectation: TriState? = null,
    /** AI 提示是否打扰：POSITIVE = 不打扰，NEUTRAL = 偶尔打扰，NEGATIVE = 经常打扰。 */
    val aiHintsDisturbing: TriState? = null,
    /** 是否愿意再用。 */
    val wouldUseAgain: Boolean? = null,
    /** 使用的场景模板（显示名，如「美食探店」）。 */
    val sceneTemplate: String = "",
    /** 补充建议（自由文本，导出前脱敏）。 */
    val suggestion: String = ""
) {
    val isValid: Boolean get() = overallSatisfaction in 1..5
}

/**
 * 自动附带的匿名环境信息：设备型号、Android 版本、应用版本、是否配置 Key，
 * 以及本机遥测/导出统计（成功 / 失败次数、耗时 P50 / P95、实时看图导演调用次数）。
 * 不含姓名、账号、IMEI、本机路径等任何可识别信息。
 */
data class AnonymousContext(
    val deviceModel: String,
    val androidVersion: String,
    val appVersionName: String,
    val hasApiKey: Boolean,
    val exportSuccessCount: Int,
    val exportFailCount: Int,
    val exportDurationP50Ms: Long,
    val exportDurationP95Ms: Long,
    val liveDirectorCallCount: Int,
    val telemetryRecordCount: Int
)

/** 一条已收录的试用反馈 = 用户填写内容 + 提交时的匿名环境快照。 */
data class TrialFeedback(
    val id: Long,
    val createdAtMs: Long,
    val input: TrialFeedbackInput,
    val context: AnonymousContext
)

/** 对照评测的单臂数据：CueLens 或「系统相机 + 通用剪辑 App」。 */
data class ComparisonArm(
    /** 素材数（拍摄/导入的片段总数）。 */
    val materialCount: Int,
    /** 废片数（拍废 / 不可用 / 被弃用的片段数）。 */
    val wasteCount: Int,
    /** 完成这条视频的总耗时（分钟，含拍摄 + 剪辑 + 导出）。 */
    val totalMinutes: Int,
    /** 是否最终成片。 */
    val finished: Boolean,
    /** 主观评分 1–5。 */
    val score: Int
) {
    val isValid: Boolean
        get() = materialCount >= 0 && wasteCount in 0..materialCount && totalMinutes >= 0 && score in 1..5

    /** 废片率（百分比），无素材时为 0。 */
    val wasteRatePercent: Float
        get() = if (materialCount > 0) (wasteCount * 100f) / materialCount else 0f
}

/** 一次「CueLens vs 系统相机 + 通用剪辑」对照体验记录。 */
data class ComparisonRecord(
    /** 0 表示尚未入库（新建草稿）。 */
    val id: Long = 0L,
    val createdAtMs: Long = 0L,
    /** 场景（如「城市旅行」）。 */
    val scene: String,
    val cueLens: ComparisonArm,
    val baseline: ComparisonArm
) {
    val isValid: Boolean get() = scene.isNotBlank() && cueLens.isValid && baseline.isValid
}

/** 面板在某一时刻的完整快照（用于 StateFlow 发布与 JSON 持久化）。 */
data class FeedbackPanelSnapshot(
    val feedbacks: List<TrialFeedback> = emptyList(),
    val comparisons: List<ComparisonRecord> = emptyList(),
    val exportSuccessCount: Int = 0,
    val exportFailCount: Int = 0,
    /** 最近若干次成功导出的耗时样本（毫秒），用于计算 P50 / P95。 */
    val exportDurationSamplesMs: List<Long> = emptyList(),
    /** 用户明确选择「不再提示」后为 true，导出完成后不再弹邀请。 */
    val inviteMuted: Boolean = false,
    /** 用户点外部/返回关闭邀请的次数，超过上限后自动静默（不打扰）。 */
    val inviteSoftDismissCount: Int = 0,
    val nextId: Long = 1L
)

/**
 * 纯 Kotlin 内存存储：负责新增 / 编辑 / 删除反馈与对照记录、统计导出结果、维护邀请状态。
 * 线程安全（所有方法同步），由 [com.cuelens.app.data.FeedbackPanelPreferences] 负责持久化。
 */
class FeedbackPanelStore {
    private val feedbacks = LinkedHashMap<Long, TrialFeedback>()
    private val comparisons = LinkedHashMap<Long, ComparisonRecord>()
    private val exportDurationSamplesMs = ArrayDeque<Long>()
    private var nextId = 1L

    var exportSuccessCount: Int = 0
        private set
    var exportFailCount: Int = 0
        private set
    var inviteMuted: Boolean = false
        private set
    var inviteSoftDismissCount: Int = 0
        private set

    @Synchronized
    fun addFeedback(input: TrialFeedbackInput, context: AnonymousContext): TrialFeedback? {
        if (!input.isValid) return null
        val id = nextId++
        val record = TrialFeedback(
            id = id,
            createdAtMs = System.currentTimeMillis(),
            input = input,
            context = context
        )
        feedbacks[id] = record
        return record
    }

    @Synchronized
    fun deleteFeedback(id: Long): Boolean = feedbacks.remove(id) != null

    @Synchronized
    fun addComparison(scene: String, cueLens: ComparisonArm, baseline: ComparisonArm): ComparisonRecord? {
        val record = ComparisonRecord(
            id = nextId,
            createdAtMs = System.currentTimeMillis(),
            scene = scene.trim(),
            cueLens = cueLens,
            baseline = baseline
        )
        if (!record.isValid) return null
        nextId++
        comparisons[record.id] = record
        return record
    }

    @Synchronized
    fun updateComparison(record: ComparisonRecord): Boolean {
        if (!record.isValid || !comparisons.containsKey(record.id)) return false
        val existing = comparisons.getValue(record.id)
        comparisons[record.id] = record.copy(
            createdAtMs = if (record.createdAtMs > 0L) record.createdAtMs else existing.createdAtMs
        )
        return true
    }

    @Synchronized
    fun deleteComparison(id: Long): Boolean = comparisons.remove(id) != null

    /** 记录一次导出结果（仅在用户同意后调用）；成功时保留最近 [MAX_EXPORT_DURATION_SAMPLES] 个耗时样本。 */
    @Synchronized
    fun recordExportOutcome(success: Boolean, elapsedMs: Long) {
        if (success) {
            exportSuccessCount++
            exportDurationSamplesMs.addLast(elapsedMs.coerceAtLeast(0L))
            while (exportDurationSamplesMs.size > MAX_EXPORT_DURATION_SAMPLES) {
                exportDurationSamplesMs.removeFirst()
            }
        } else {
            exportFailCount++
        }
    }

    /** 用户明确「不再提示」。 */
    @Synchronized
    fun muteInvite() {
        inviteMuted = true
    }

    /** 用户点外部 / 返回关闭邀请：计数，超过上限自动静默。 */
    @Synchronized
    fun softDismissInvite() {
        inviteSoftDismissCount++
        if (inviteSoftDismissCount >= MAX_SOFT_DISMISSALS) inviteMuted = true
    }

    /** 恢复邀请（设置页「重置弹窗」时调用）。 */
    @Synchronized
    fun resetInviteFlags() {
        inviteMuted = false
        inviteSoftDismissCount = 0
    }

    /** 一键清除：删除全部反馈、对照记录与导出统计；保留「不再提示」等邀请偏好。 */
    @Synchronized
    fun clearAllData() {
        feedbacks.clear()
        comparisons.clear()
        exportDurationSamplesMs.clear()
        exportSuccessCount = 0
        exportFailCount = 0
    }

    @Synchronized
    fun snapshot(): FeedbackPanelSnapshot = FeedbackPanelSnapshot(
        feedbacks = feedbacks.values.toList(),
        comparisons = comparisons.values.toList(),
        exportSuccessCount = exportSuccessCount,
        exportFailCount = exportFailCount,
        exportDurationSamplesMs = exportDurationSamplesMs.toList(),
        inviteMuted = inviteMuted,
        inviteSoftDismissCount = inviteSoftDismissCount,
        nextId = nextId
    )

    @Synchronized
    fun restore(snapshot: FeedbackPanelSnapshot) {
        feedbacks.clear()
        snapshot.feedbacks.forEach { feedbacks[it.id] = it }
        comparisons.clear()
        snapshot.comparisons.forEach { comparisons[it.id] = it }
        exportDurationSamplesMs.clear()
        exportDurationSamplesMs.addAll(snapshot.exportDurationSamplesMs.takeLast(MAX_EXPORT_DURATION_SAMPLES))
        exportSuccessCount = snapshot.exportSuccessCount.coerceAtLeast(0)
        exportFailCount = snapshot.exportFailCount.coerceAtLeast(0)
        inviteMuted = snapshot.inviteMuted
        inviteSoftDismissCount = snapshot.inviteSoftDismissCount.coerceAtLeast(0)
        nextId = maxOf(
            snapshot.nextId,
            (snapshot.feedbacks.map { it.id } + snapshot.comparisons.map { it.id }).maxOrNull()?.plus(1L) ?: 1L,
            1L
        )
    }

    companion object {
        const val MAX_EXPORT_DURATION_SAMPLES = 50
        const val MAX_SOFT_DISMISSALS = 2
    }
}
