package com.cuelens.app.contextdirector

import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType

/**
 * 现场拍摄五幕剧情阶段（情境感知状态机输出，纯 Kotlin 规则融合，非 AI 模型）。
 */
enum class StoryPhase(
    val shortLabel: String,
    val title: String,
    val preferredShot: ShotType,
    val defaultActionHint: String
) {
    ARRIVAL_APPROACH("入场", "入场接近", ShotType.WIDE, "先交代门头/地标与进入动线"),
    SPACE_TOUR("环境", "空间建立", ShotType.WIDE, "稳住横移或定格拍整体氛围"),
    HIGHLIGHT_FOCUS("高光", "核心高光", ShotType.CLOSE_UP, "拉近特写关键细节与招牌动作"),
    INTERACTION_VOICE("口述", "体验点评", ShotType.TALKING, "顺手说一句当下真实感受或价格"),
    WRAP_OUTRO("收尾", "收尾转场", ShotType.TRANSITION, "拍一段离开/挥手/空镜做片尾落点")
}

/**
 * 情境感知引擎推荐的一键动作。
 */
enum class ContextActionType(val buttonLabel: String) {
    SWITCH_SLOT("切推荐槽"),
    LOCK_WB_WARM("锁暖光"),
    MARK_HIGHLIGHT("打高光"),
    SHOOT_ESTABLISHING("补空镜"),
    SHOOT_DETAIL("拍特写"),
    NONE("知道了")
}

/**
 * 单次多传感融合输入快照。
 */
data class ContextSensorSnapshot(
    val template: SceneTemplate,
    val stabilityScore: Int,
    val exposureScore: Int,
    val colorCastBias: Float?,
    val lumaMean: Float,
    val motionIntensity: Float,
    val audioEnergyRms: Float,
    val completedSlotCount: Int,
    val totalSlotCount: Int,
    val currentShotType: ShotType,
    val timestampMs: Long
)

/**
 * 情境感知状态机输出的当前现场判断。
 */
data class ContextDirectorState(
    val phase: StoryPhase,
    val phaseDisplayLabel: String,
    val phaseProgressIndex: Int,
    val totalPhases: Int = 5,
    /** 规则融合置信分 0..100（不代表 AI 概率） */
    val confidence: Int,
    val evidenceChips: List<String>,
    val suggestionText: String,
    val actionType: ContextActionType,
    val recommendedSlotId: Long?,
    val recommendedSlotTitle: String?,
    val transitionJustOccurred: Boolean = false,
    val engineTag: String = ENGINE_TAG
) {
    companion object {
        const val ENGINE_TAG = "端侧多传感情境状态机（规则融合）"
    }
}
