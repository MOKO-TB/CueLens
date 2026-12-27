package com.cuelens.app.model

/**
 * 拍后缺口报告中的单个槽位：已有素材、缺失原因、补拍或替代建议。
 *
 * 任务卡 02 起三态分开显示（[hasMaterial] 有素材 / [goalConfirmed] 目标已确认 / [inEdit] 已入剪）：
 * - 仅靠景别 / 用途自动匹配的旧素材只算候选（[candidateOnly]），不计为「目标已确认」；
 * - 景别不符但画质良好（[mismatchGoodClipIds] 非空）提示检查目标，与低画质 [lowQualityClipIds] 使用不同文案；
 * - [status] 保留旧口径（COVERED = 有可用素材，含候选），兼容既有展示与小组件。
 */
data class SlotGapReportItem(
    val slotId: Long,
    val orderIndex: Int,
    val title: String,
    val shotType: ShotType,
    val guidance: String,
    val clipCount: Int,
    val usableClipCount: Int,
    val clipIds: List<Long>,
    val status: SlotGapStatus,
    val advice: String,
    val goal: ShotGoal = ShotGoal.fromLegacy(shotType),
    val hasMaterial: Boolean = clipIds.isNotEmpty(),
    val goalConfirmed: Boolean = false,
    val inEdit: Boolean = false,
    val candidateOnly: Boolean = false,
    val confirmedClipIds: List<Long> = emptyList(),
    val inEditClipIds: List<Long> = emptyList(),
    val candidateClipIds: List<Long> = emptyList(),
    val legacyLinkedClipIds: List<Long> = emptyList(),
    val mismatchGoodClipIds: List<Long> = emptyList(),
    val lowQualityClipIds: List<Long> = emptyList(),
    val reuseClipIds: List<Long> = emptyList()
) {
    /** 三态是否达成，供 UI 用同一个组件渲染。 */
    val hasMaterialState: Boolean get() = hasMaterial
    val confirmedState: Boolean get() = goalConfirmed
    val inEditState: Boolean get() = inEdit

    /** 景别 / 用途不符但画质良好：提示检查目标，与低画质区分。 */
    val mismatchGood: Boolean get() = mismatchGoodClipIds.isNotEmpty()
}

enum class SlotGapStatus(val displayName: String) {
    COVERED("已有可用镜头"),
    LOW_QUALITY("已有镜头但画质偏低"),
    MISSING("缺失")
}

data class PostShootGapReport(
    val projectId: Long,
    val projectTitle: String,
    val isDemoData: Boolean,
    val totalSlots: Int,
    val coveredSlots: Int,
    val completionPercent: Int,
    val items: List<SlotGapReportItem>,
    val summary: String,
    val calibrationNote: String,
    val confirmedSlots: Int = 0,
    val inEditSlots: Int = 0,
    val candidateSlots: Int = 0,
    val optionalRetakeSlotId: Long? = null,
    val optionalRetakeTitle: String? = null
) {
    val missingItems: List<SlotGapReportItem>
        get() = items.filter { it.status != SlotGapStatus.COVERED }

    /** 有可用素材但目标尚未确认的候选槽位（旧素材仅靠景别/用途匹配）。 */
    val candidateItems: List<SlotGapReportItem>
        get() = items.filter { it.candidateOnly }

    val hasAnyGap: Boolean
        get() = missingItems.isNotEmpty()
}

/**
 * 纯 Kotlin 本地反馈校准：用户纠正标签后，降低同类型自动标签置信度；
 * 缺口提示“没用”则降低对应景别/槽位建议权重。统计仅保存在本机。
 */
class FeedbackCalibrationStore {
    private val shotCorrections = mutableMapOf<String, Int>()
    private val qualityCorrections = mutableMapOf<String, Int>()
    private val rejectedHintKeys = mutableSetOf<String>()
    private val usefulHintKeys = mutableSetOf<String>()

    @Synchronized
    fun correctShotType(inferred: ShotType, corrected: ShotType) {
        if (inferred == corrected) return
        shotCorrections["$inferred->$corrected"] =
            (shotCorrections["$inferred->$corrected"] ?: 0) + 1
    }

    @Synchronized
    fun correctQuality(inferred: QualityLabel, corrected: QualityLabel) {
        if (inferred == corrected) return
        qualityCorrections["$inferred->$corrected"] =
            (qualityCorrections["$inferred->$corrected"] ?: 0) + 1
    }

    @Synchronized
    fun markHint(shotType: ShotType, useful: Boolean) {
        val key = shotType.name
        if (useful) {
            rejectedHintKeys.remove(key)
            usefulHintKeys.add(key)
        } else {
            usefulHintKeys.remove(key)
            rejectedHintKeys.add(key)
        }
    }

    @Synchronized
    fun correctionPenalty(inferred: ShotType): Int =
        shotCorrections.entries.filter { it.key.startsWith("${inferred.name}->") }.sumOf { it.value }

    @Synchronized
    fun qualityCorrectionCount(inferred: QualityLabel): Int =
        qualityCorrections.entries.filter { it.key.startsWith("${inferred.name}->") }.sumOf { it.value }

    @Synchronized
    fun hintWeight(shotType: ShotType): Int = when {
        shotType.name in rejectedHintKeys -> 0
        shotType.name in usefulHintKeys -> 2
        else -> 1
    }

    @Synchronized
    fun snapshot(): CalibrationSnapshot = CalibrationSnapshot(
        shotCorrections = shotCorrections.toMap(),
        qualityCorrections = qualityCorrections.toMap(),
        rejectedHintTypes = rejectedHintKeys.toSet(),
        usefulHintTypes = usefulHintKeys.toSet()
    )

    @Synchronized
    fun restore(snapshot: CalibrationSnapshot) {
        shotCorrections.clear()
        shotCorrections.putAll(snapshot.shotCorrections)
        qualityCorrections.clear()
        qualityCorrections.putAll(snapshot.qualityCorrections)
        rejectedHintKeys.clear()
        rejectedHintKeys.addAll(snapshot.rejectedHintTypes)
        usefulHintKeys.clear()
        usefulHintKeys.addAll(snapshot.usefulHintTypes)
    }

    @Synchronized
    fun clear() {
        shotCorrections.clear()
        qualityCorrections.clear()
        rejectedHintKeys.clear()
        usefulHintKeys.clear()
    }

    data class CalibrationSnapshot(
        val shotCorrections: Map<String, Int> = emptyMap(),
        val qualityCorrections: Map<String, Int> = emptyMap(),
        val rejectedHintTypes: Set<String> = emptySet(),
        val usefulHintTypes: Set<String> = emptySet()
    )
}

enum class QualityLabel(val displayName: String) {
    GOOD("画质可用"),
    NEEDS_RETAKE("建议补拍/谨慎使用")
}
