package com.cuelens.app.contextdirector

import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 现场拍摄剧情状态机（纯 Kotlin 多传感规则融合 + 滞回防抖，零外部依赖）。
 *
 * 融合 4 路信号：
 * 1. 光线与色温突变（进入暖光室内 / 强反差 / 亮度骤降）
 * 2. 机身稳定性与运动节奏（行进移动 vs 落座定点）
 * 3. 声景活跃度（现场热闹 / 高光互动）
 * 4. 槽位拍摄进度（自动推进五幕阶段并推荐下一个未完成槽位）
 *
 * 说明：纯确定性规则融合，不含神经网络模型；输出分数为规则分，不代表 AI 预测准确率。
 */
class ContextDirectorEngine(
    private val hysteresisFrames: Int = DEFAULT_HYSTERESIS_FRAMES,
    private val minCooldownMs: Long = DEFAULT_COOLDOWN_MS
) {
    private var currentPhase: StoryPhase = StoryPhase.ARRIVAL_APPROACH
    private var candidatePhase: StoryPhase? = null
    private var candidateCount: Int = 0
    private var lastPhaseSwitchMs: Long = -1L

    private var baselineLuma: Float? = null
    private var baselineColorCast: Float? = null
    private var lastMovementWasMobile: Boolean = false
    private var lastTemplate: SceneTemplate? = null

    fun reset() {
        currentPhase = StoryPhase.ARRIVAL_APPROACH
        candidatePhase = null
        candidateCount = 0
        lastPhaseSwitchMs = -1L
        baselineLuma = null
        baselineColorCast = null
        lastMovementWasMobile = false
        lastTemplate = null
    }

    fun evaluate(
        snapshot: ContextSensorSnapshot,
        slots: List<ShotSlotEntity>
    ): ContextDirectorState {
        if (lastTemplate != null && lastTemplate != snapshot.template) {
            reset()
        }
        lastTemplate = snapshot.template

        val totalSlots = snapshot.totalSlotCount.coerceAtLeast(slots.size)
        val completedSlots = snapshot.completedSlotCount.coerceIn(0, totalSlots.coerceAtLeast(0))
        val progressRatio = if (totalSlots > 0) completedSlots.toFloat() / totalSlots.toFloat() else 0f

        // 缓慢更新环境基线（首帧直接锁定）
        val prevLuma = baselineLuma
        val prevCast = baselineColorCast
        val lumaDrop = if (prevLuma != null) prevLuma - snapshot.lumaMean else 0f
        val warmShift = if (prevCast != null && snapshot.colorCastBias != null) {
            snapshot.colorCastBias - prevCast
        } else {
            0f
        }
        baselineLuma = if (prevLuma == null) snapshot.lumaMean else prevLuma * 0.90f + snapshot.lumaMean * 0.10f
        if (snapshot.colorCastBias != null) {
            baselineColorCast = if (prevCast == null) {
                snapshot.colorCastBias
            } else {
                prevCast * 0.90f + snapshot.colorCastBias * 0.10f
            }
        }

        val isMoving = snapshot.stabilityScore < 58 || snapshot.motionIntensity >= 0.45f
        val settledFromMove = lastMovementWasMobile && snapshot.stabilityScore >= 72 && snapshot.motionIntensity < 0.30f
        val enteredWarmIndoor = (warmShift >= 0.14f) || (lumaDrop >= 34f && (snapshot.colorCastBias ?: 0f) >= 0.08f)
        val audioSpike = snapshot.audioEnergyRms >= 0.36f
        val isWarmScene = (snapshot.colorCastBias ?: 0f) >= 0.18f

        // 推断候选剧情阶段（进度驱动为主，传感突变微调）
        val rawCandidate = when {
            totalSlots > 0 && progressRatio >= 0.80f -> StoryPhase.WRAP_OUTRO
            totalSlots > 0 && progressRatio >= 0.60f -> StoryPhase.INTERACTION_VOICE
            audioSpike && progressRatio >= 0.20f -> StoryPhase.HIGHLIGHT_FOCUS
            enteredWarmIndoor && progressRatio < 0.50f -> StoryPhase.SPACE_TOUR
            settledFromMove && progressRatio in 0.15f..0.70f -> StoryPhase.HIGHLIGHT_FOCUS
            totalSlots > 0 && progressRatio >= 0.40f -> StoryPhase.HIGHLIGHT_FOCUS
            totalSlots > 0 && progressRatio >= 0.20f -> StoryPhase.SPACE_TOUR
            isMoving && completedSlots == 0 -> StoryPhase.ARRIVAL_APPROACH
            else -> currentPhase
        }

        // 滞回防抖 + 冷却窗口
        var transitioned = false
        val cooldownReady = lastPhaseSwitchMs < 0L || (snapshot.timestampMs - lastPhaseSwitchMs) >= minCooldownMs
        if (rawCandidate != currentPhase) {
            if (candidatePhase == rawCandidate) {
                candidateCount++
            } else {
                candidatePhase = rawCandidate
                candidateCount = 1
            }
            if (candidateCount >= hysteresisFrames && cooldownReady) {
                currentPhase = rawCandidate
                candidatePhase = null
                candidateCount = 0
                lastPhaseSwitchMs = snapshot.timestampMs
                transitioned = true
            }
        } else {
            candidatePhase = null
            candidateCount = 0
        }

        lastMovementWasMobile = isMoving

        // 推荐目标槽位（优先未完成且与当前阶段推荐景别匹配的槽位）
        val uncompleted = slots.filter { !it.isCompleted }.sortedBy { it.orderIndex }
        val recommendedSlot = uncompleted.firstOrNull {
            ShotType.fromNameSafe(it.shotType) == currentPhase.preferredShot
        } ?: uncompleted.firstOrNull()

        // 可解释传感证据（最多 3 条）
        val evidence = buildList {
            if (enteredWarmIndoor || (isWarmScene && currentPhase == StoryPhase.SPACE_TOUR)) {
                add("进入暖光室内")
            } else if (lumaDrop >= 30f) {
                add("环境照度骤降")
            } else if (isMoving) {
                add("正在移动行进")
            } else if (settledFromMove) {
                add("机身已稳定落座")
            } else if (snapshot.stabilityScore >= 75) {
                add("机位稳定 ${snapshot.stabilityScore}")
            }

            if (audioSpike) {
                add("声景活跃 · 疑有高光")
            }
            if (totalSlots > 0) {
                add("已拍 $completedSlots/$totalSlots 槽位")
            } else {
                add("自由随拍模式")
            }
        }.take(3)

        // 决定一键动作与建议文案
        val phaseLabel = phaseLabelForTemplate(snapshot.template, currentPhase)
        val (actionType, suggestion) = when {
            audioSpike -> ContextActionType.MARK_HIGHLIGHT to "现场热闹度升高，建议马上打个高光点或抓特写"
            enteredWarmIndoor -> ContextActionType.LOCK_WB_WARM to "刚切入暖光室内，建议锁暖白平衡并补 3s 环境空镜"
            settledFromMove && recommendedSlot != null -> {
                ContextActionType.SHOOT_DETAIL to "已稳住机位，切「${recommendedSlot.title}」拍细节最稳"
            }
            isMoving && currentPhase == StoryPhase.ARRIVAL_APPROACH -> {
                ContextActionType.SHOOT_ESTABLISHING to "边走边拍交代「$phaseLabel」，放慢脚步稳住水平"
            }
            recommendedSlot != null -> {
                ContextActionType.SWITCH_SLOT to "${currentPhase.defaultActionHint} · 推荐槽位：${recommendedSlot.title}"
            }
            else -> {
                ContextActionType.NONE to "${currentPhase.defaultActionHint}（当前阶段：$phaseLabel）"
            }
        }

        // 规则融合分（保守区间 52..95）
        var ruleScore = 58
        if (totalSlots > 0) ruleScore += 12
        if (snapshot.stabilityScore >= 70 || isMoving) ruleScore += 8
        if (snapshot.colorCastBias != null) ruleScore += 7
        if (audioSpike || enteredWarmIndoor || settledFromMove) ruleScore += 8
        if (abs(snapshot.exposureScore - 75) <= 25) ruleScore += 3
        val confidence = ruleScore.coerceIn(50, 95)

        return ContextDirectorState(
            phase = currentPhase,
            phaseDisplayLabel = phaseLabel,
            phaseProgressIndex = currentPhase.ordinal,
            totalPhases = StoryPhase.entries.size,
            confidence = confidence,
            evidenceChips = evidence,
            suggestionText = suggestion,
            actionType = actionType,
            recommendedSlotId = recommendedSlot?.id,
            recommendedSlotTitle = recommendedSlot?.title,
            transitionJustOccurred = transitioned
        )
    }

    companion object {
        const val DEFAULT_HYSTERESIS_FRAMES = 3
        const val DEFAULT_COOLDOWN_MS = 2_500L

        fun phaseLabelForTemplate(template: SceneTemplate, phase: StoryPhase): String = when (template) {
            SceneTemplate.FOOD_EXPLORE -> when (phase) {
                StoryPhase.ARRIVAL_APPROACH -> "到店入场"
                StoryPhase.SPACE_TOUR -> "落座环境"
                StoryPhase.HIGHLIGHT_FOCUS -> "上菜高光"
                StoryPhase.INTERACTION_VOICE -> "试吃点评"
                StoryPhase.WRAP_OUTRO -> "离店收尾"
            }
            SceneTemplate.CITY_TRAVEL -> when (phase) {
                StoryPhase.ARRIVAL_APPROACH -> "出发在路上"
                StoryPhase.SPACE_TOUR -> "地标全景"
                StoryPhase.HIGHLIGHT_FOCUS -> "沿途高光"
                StoryPhase.INTERACTION_VOICE -> "同行感受"
                StoryPhase.WRAP_OUTRO -> "夕阳收尾"
            }
            SceneTemplate.CAMPUS_EVENT -> when (phase) {
                StoryPhase.ARRIVAL_APPROACH -> "开场入场"
                StoryPhase.SPACE_TOUR -> "现场氛围"
                StoryPhase.HIGHLIGHT_FOCUS -> "舞台高光"
                StoryPhase.INTERACTION_VOICE -> "互动感言"
                StoryPhase.WRAP_OUTRO -> "散场合影"
            }
            SceneTemplate.CUSTOM -> phase.title
        }
    }
}
