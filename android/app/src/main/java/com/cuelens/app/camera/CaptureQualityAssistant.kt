package com.cuelens.app.camera

import com.cuelens.app.model.FrameMetrics
import kotlin.math.max
import kotlin.math.min

/**
 * R14 现场拍摄质量助手 · 建议类别与优先级。
 *
 * 一次只显示一条：priority 越大越重要。硬件类（存储 / 温控 / 电量）来自既有 [PreRollCheckEngine] 体检结果，
 * 画面类来自相机已有的分析帧（[FrameMetrics] 的亮度直方图 / 稳定性 / 清晰度），不新增任何相机或麦克风采集。
 */
enum class CaptureQualityIssue(
    val priority: Int,
    val label: String,
    val tipText: String,
    val isHardware: Boolean = false
) {
    STORAGE_FULL(100, "存储将满", "存储将满，先导出再拍", isHardware = true),
    OVERHEAT(95, "机身过热", "机身过热，先停拍降温", isHardware = true),
    BATTERY_EMPTY(90, "电量不足", "电量不足，先充电再拍", isHardware = true),
    BACKLIT(80, "逆光", "逆光：侧一步或让光在身后"),
    TOO_DARK(75, "光线偏暗", "光线偏暗，试试靠近窗边"),
    OVEREXPOSED(70, "高光过曝", "高光过曝，下拉 EV 或换个角度"),
    SHAKY(60, "画面抖动", "画面在抖，夹紧双臂或靠稳支撑"),
    BLURRY(50, "画面偏糊", "画面偏糊，擦擦镜头或点按对焦"),
    STORAGE_LOW(40, "存储偏少", "存储偏少，预留空间或先导出", isHardware = true),
    WARM(38, "机身偏热", "机身偏热，可适当休息降温", isHardware = true),
    BATTERY_LOW(35, "电量偏低", "电量偏低，备好充电宝", isHardware = true)
}

/**
 * 质量助手的可调参数（纯数据，便于单测覆盖阈值 / 防抖 / 冷却 / 恢复）。
 */
data class CaptureQualityConfig(
    /** 同一问题需连续出现多久才显示（防抖，避免快速抖动 / 瞬时误报）。 */
    val sustainMs: Long = 750L,
    /** 提示显示后，问题需连续消失多久才收起（避免临界值抖动导致闪烁）。 */
    val clearHoldMs: Long = 750L,
    /** 一条提示的最短展示时长。 */
    val minDisplayMs: Long = 3_000L,
    /** 同一类问题收起后的首次冷却时长；每次重复后翻倍，直到 [cooldownMaxMs]。 */
    val cooldownStartMs: Long = 15_000L,
    val cooldownMaxMs: Long = 60_000L,
    /** 问题连续消失多久后重置该类问题的展示次数与冷却（恢复）。 */
    val recoveryResetMs: Long = 6_000L,
    /** 两次观测间隔超过该值视为信号断档（未知）。 */
    val staleAfterMs: Long = 900L,
    /** 每次拍摄同一类问题最多提示次数（恢复后重新计数）。 */
    val maxShowsPerTake: Int = 3,
    /** 观测置信度低于该值时整帧按未知处理。 */
    val minConfidence: Float = 0.5f
)

/**
 * 单帧观测（由 [CaptureQualitySignals.fromFrame] 从既有分析帧 / 体检结果转换，纯数据可合成）。
 *
 * 各通道为 `null` 表示该通道未知（例如直方图为空）；全部通道未知时整帧按未知处理，不产生提示。
 */
data class CaptureQualityObservation(
    val timeMs: Long,
    /** 曝光分级；null 表示没有可用亮度样本。 */
    val exposure: ExposureCondition? = null,
    /** 稳定性 0..100；null 未知。 */
    val stabilityScore: Int? = null,
    /** 清晰度 0..100；null 未知。 */
    val sharpnessScore: Int? = null,
    /** 刻意运镜（横摇 / 俯仰 / 环绕 / 推拉 / 转场）时抑制抖动提示，尊重创作选择。 */
    val deliberateMotion: Boolean = false,
    /** 来自开拍前体检的硬件提醒；null 表示无提醒。 */
    val hardwareIssue: CaptureQualityIssue? = null,
    /** 本帧信号是否可信；false 时按未知处理。 */
    val reliable: Boolean = true,
    /** 信号置信度 0..1；null 表示未知。低于 [CaptureQualityConfig.minConfidence] 时按未知处理。 */
    val confidence: Float? = null
)

enum class CaptureQualityStatus {
    /** 无权限 / 无信号 / 暂停 / 低置信度：保持未知，不推断、不提示。 */
    UNKNOWN,

    /** 信号可信，当前没有需要显示的建议（或用户已静音 / 隐藏）。 */
    OK,

    /** 正在显示一条最重要的建议。 */
    TIP
}

/** 当前显示的单条建议。 */
data class CaptureQualityTip(
    val issue: CaptureQualityIssue,
    val text: String,
    val priority: Int,
    val shownAtMs: Long,
    /** 当前恢复周期内第几次显示（从 1 开始）。 */
    val repeatIndex: Int,
    /** 同一问题是否重复提示（repeatIndex > 1）。 */
    val isRepeat: Boolean
)

/** 助手对外状态（Compose 只订阅该状态，不接触内部计时器）。 */
data class CaptureQualityAssistantState(
    val status: CaptureQualityStatus = CaptureQualityStatus.UNKNOWN,
    val tip: CaptureQualityTip? = null,
    /** 用户已选择「本次静音」（当前拍摄或即将开始的拍摄内不再提示）。 */
    val mutedForTake: Boolean = false,
    /** 在取景预览（未开录）时选择「本次静音」，对即将开始的一次拍摄生效。 */
    val mutedPendingNextTake: Boolean = false,
    val paused: Boolean = false
) {
    val isMuted: Boolean get() = mutedForTake || mutedPendingNextTake
}

/** 一段拍摄结束后的画面质量摘要（只保留计数与结论，不保留帧）。 */
data class TakeQualitySummary(
    val durationMs: Long,
    val sampledFrames: Int,
    val tipCount: Int,
    val tipCounts: Map<CaptureQualityIssue, Int>,
    val confirmedIssues: Set<CaptureQualityIssue>,
    /** 用户本次选择了「本次静音」（整段不再提示）。 */
    val muted: Boolean,
    /** 用户在本次拍摄中「隐藏」过的类别（已从 [confirmedIssues] 移除，停录后不再追问）。 */
    val hiddenKinds: Set<CaptureQualityIssue>,
    val deliberateMotionSamples: Int
) {
    /** 用户本次是否对质量助手做过静音 / 隐藏。 */
    val mutedOrHidden: Boolean get() = muted || hiddenKinds.isNotEmpty()

    /** 画面类（曝光 / 稳定 / 清晰度）确认过的问题；硬件类不计入本段画面结论。 */
    val visualConfirmedIssues: Set<CaptureQualityIssue>
        get() = confirmedIssues.filter { !it.isHardware }.toSet()

    val topConfirmedIssue: CaptureQualityIssue?
        get() = confirmedIssues.maxByOrNull { it.priority }
}

/**
 * R14 现场拍摄质量助手决策引擎（纯 Kotlin，无 Android / 相机 / 麦克风依赖）。
 *
 * 规则：
 * 1. **一次只显示最重要一条**：按 [CaptureQualityIssue.priority] 选最高优先级；更高优先级确认后可抢占，
 *    更低优先级不会抢占当前提示。
 * 2. **防抖**：同一问题需连续出现 [CaptureQualityConfig.sustainMs] 才显示；显示后问题需连续消失
 *    [CaptureQualityConfig.clearHoldMs] 且已展示 [CaptureQualityConfig.minDisplayMs] 才收起。
 * 3. **冷却与次数上限**：同一类问题收起后进入冷却（15s 起，逐次翻倍至 60s），每次拍摄最多提示
 *    [CaptureQualityConfig.maxShowsPerTake] 次；问题连续消失 [CaptureQualityConfig.recoveryResetMs] 后重置。
 * 4. **未知优先**：无权限、无新分析帧、暂停、低置信度、观测断档时保持 [CaptureQualityStatus.UNKNOWN]，
 *    不推断、不提示；短暂单帧低置信度不会让正在显示的建议闪烁（持续超过 clearHoldMs 才收起）。
 * 5. **尊重选择**：「本次静音」= 当前（或即将开始的）拍摄内不再提示，下一次拍摄自动恢复；「隐藏」= 本次拍摄内
 *    不再提示这一类；刻意运镜时抑制抖动提示；切换镜头 / 暂停恢复后重新计时，不把旧场景结论带入新场景。
 *
 * 线程约定：只在主线程（Compose 采样协程）调用，内部无锁、无后台线程、无 IO。
 */
class CaptureQualityAssistant(
    private val config: CaptureQualityConfig = CaptureQualityConfig()
) {
    private class IssueTrack(initialCooldownMs: Long) {
        /** 连续出现起点；raw 为 false 即清零（严格连续才确认）。 */
        var pendingSinceMs: Long? = null
        /** 最近一次观测中该问题是否为真（已排除用户隐藏 / 静音）。 */
        var rawTrue: Boolean = false
        /** 连续消失起点；raw 为 true 即清零。 */
        var absentSinceMs: Long? = null
        var cooldownUntilMs: Long = Long.MIN_VALUE
        var nextCooldownMs: Long = initialCooldownMs
        /** 当前恢复周期内已显示次数。 */
        var showCount: Int = 0
    }

    private val tracks = HashMap<CaptureQualityIssue, IssueTrack>()
    private val suppressedForTake = HashSet<CaptureQualityIssue>()
    private val suppressedPendingNextTake = HashSet<CaptureQualityIssue>()

    private var currentTip: CaptureQualityTip? = null
    private var currentIssue: CaptureQualityIssue? = null
    private var currentShownAtMs: Long = 0L

    private var inTake: Boolean = false
    private var takeStartedAtMs: Long = 0L
    private var takeSampledFrames: Int = 0
    private var takeDeliberateMotionSamples: Int = 0
    private var takeTipCount: Int = 0
    private val takeTipCounts = HashMap<CaptureQualityIssue, Int>()
    private val takeConfirmed = HashSet<CaptureQualityIssue>()

    private var mutedForTake: Boolean = false
    private var mutedPendingNextTake: Boolean = false
    private var paused: Boolean = false
    private var available: Boolean = true
    private var uiSuppressed: Boolean = false
    private var lastObservationAtMs: Long? = null
    private var unknownSinceMs: Long? = null

    init {
        for (issue in CaptureQualityIssue.entries) {
            track(issue).nextCooldownMs = config.cooldownStartMs
        }
    }

    fun isMuted(): Boolean = mutedForTake || mutedPendingNextTake

    fun isInTake(): Boolean = inTake

    /** 无副作用快照，供界面在静音 / 隐藏 / 暂停后立即刷新。 */
    fun snapshot(): CaptureQualityAssistantState {
        val tip = currentTip
        val status = when {
            tip != null -> CaptureQualityStatus.TIP
            !available || paused || uiSuppressed || unknownSinceMs != null -> CaptureQualityStatus.UNKNOWN
            else -> CaptureQualityStatus.OK
        }
        return CaptureQualityAssistantState(
            status = status,
            tip = tip,
            mutedForTake = mutedForTake,
            mutedPendingNextTake = mutedPendingNextTake,
            paused = paused
        )
    }

    /**
     * 提交一帧观测。仅在相机已有分析帧更新时调用；不要为提醒额外打开相机或麦克风。
     */
    fun observe(observation: CaptureQualityObservation): CaptureQualityAssistantState {
        val now = observation.timeMs
        if (!available || paused || uiSuppressed) return snapshot()

        // 观测断档（例如分析线程被系统暂停）按信号丢失处理，不把空档算作持续信号。
        val previousAt = lastObservationAtMs
        if (previousAt != null && now - previousAt > config.staleAfterMs) {
            loseSignal(now)
        }
        lastObservationAtMs = now

        val lowConfidence = observation.confidence != null && observation.confidence < config.minConfidence
        if (!observation.reliable || lowConfidence) {
            return handleUnreliableFrame(now)
        }

        val present = BooleanArray(CaptureQualityIssue.entries.size)
        observation.exposure?.let { condition ->
            when (condition) {
                ExposureCondition.BACKLIT -> present[CaptureQualityIssue.BACKLIT.ordinal] = true
                ExposureCondition.TOO_DARK -> present[CaptureQualityIssue.TOO_DARK.ordinal] = true
                ExposureCondition.OVEREXPOSED -> present[CaptureQualityIssue.OVEREXPOSED.ordinal] = true
                ExposureCondition.BALANCED, ExposureCondition.UNKNOWN -> Unit
            }
        }
        observation.stabilityScore?.let { score ->
            if (score < SHAKY_STABILITY_THRESHOLD && !observation.deliberateMotion) {
                present[CaptureQualityIssue.SHAKY.ordinal] = true
            }
        }
        observation.sharpnessScore?.let { score ->
            if (score < BLURRY_SHARPNESS_THRESHOLD) {
                present[CaptureQualityIssue.BLURRY.ordinal] = true
            }
        }
        observation.hardwareIssue?.let { issue ->
            if (issue.isHardware) present[issue.ordinal] = true
        }
        val anyKnownChannel = observation.exposure != null || observation.stabilityScore != null ||
            observation.sharpnessScore != null || observation.hardwareIssue?.isHardware == true
        if (!anyKnownChannel) return handleUnreliableFrame(now)

        unknownSinceMs = null
        if (inTake) {
            takeSampledFrames += 1
            if (observation.deliberateMotion) takeDeliberateMotionSamples += 1
        }

        val suppressedNow = activeSuppressedKinds()
        for (issue in CaptureQualityIssue.entries) {
            val t = track(issue)
            val raw = present[issue.ordinal] && issue !in suppressedNow
            if (raw) {
                t.rawTrue = true
                t.absentSinceMs = null
                if (t.pendingSinceMs == null) t.pendingSinceMs = now
                val since = t.pendingSinceMs
                if (inTake && since != null && now - since >= config.sustainMs) {
                    takeConfirmed += issue
                }
            } else {
                t.rawTrue = false
                t.pendingSinceMs = null
                val absentSince = t.absentSinceMs ?: now.also { t.absentSinceMs = it }
                if (issue != currentIssue && now - absentSince >= config.recoveryResetMs) {
                    t.showCount = 0
                    t.nextCooldownMs = config.cooldownStartMs
                    t.cooldownUntilMs = Long.MIN_VALUE
                }
            }
        }

        val active = currentTip
        if (active != null) {
            val issue = active.issue
            val t = track(issue)
            val rawNow = present[issue.ordinal] && issue !in suppressedNow
            val absentFor = if (rawNow) 0L else (t.absentSinceMs?.let { now - it } ?: 0L)
            val shownFor = now - currentShownAtMs
            if (shownFor >= config.minDisplayMs && absentFor >= config.clearHoldMs) {
                endCurrentTip(now, startCooldown = true)
            } else {
                // 更高优先级确认后抢占；同级或更低优先级不会打断当前提示。
                val better = pickCandidate(now, minPriorityExclusive = issue.priority)
                if (better != null) {
                    endCurrentTip(now, startCooldown = true)
                    showTip(better, now)
                }
            }
        }
        if (currentTip == null) {
            val candidate = pickCandidate(now, minPriorityExclusive = Int.MIN_VALUE)
            if (candidate != null) showTip(candidate, now)
        }
        return snapshot()
    }

    /**
     * 开始一次新的拍摄（CameraX Start 事件）：重置本次拍摄统计与待确认计时，应用预览阶段选择的
     * 「本次静音 / 隐藏」。预览中正在显示的同一类提示会直接带入本次拍摄，不重复弹出。
     */
    fun onTakeStarted(nowMs: Long): CaptureQualityAssistantState {
        inTake = true
        takeStartedAtMs = nowMs
        takeSampledFrames = 0
        takeDeliberateMotionSamples = 0
        takeTipCount = 0
        takeTipCounts.clear()
        takeConfirmed.clear()
        paused = false
        mutedForTake = mutedPendingNextTake
        mutedPendingNextTake = false
        suppressedForTake.clear()
        suppressedForTake.addAll(suppressedPendingNextTake)
        suppressedPendingNextTake.clear()
        for (issue in CaptureQualityIssue.entries) {
            val t = track(issue)
            t.pendingSinceMs = null
            t.rawTrue = false
            t.absentSinceMs = null
            t.showCount = 0
            t.nextCooldownMs = config.cooldownStartMs
            // 保留 cooldownUntilMs：预览里刚收起 / 被抢占的同类提示不会在开录瞬间重复。
        }
        val active = currentTip
        if (active != null) {
            val suppressed = isMuted() || active.issue in suppressedForTake
            if (suppressed) {
                endCurrentTip(nowMs, startCooldown = false)
            } else {
                track(active.issue).showCount = 1
                takeTipCount = 1
                takeTipCounts[active.issue] = 1
                takeConfirmed += active.issue
                currentTip = active.copy(repeatIndex = 1, isRepeat = false, shownAtMs = nowMs)
                currentShownAtMs = nowMs
            }
        }
        unknownSinceMs = null
        return snapshot()
    }

    /** 录制暂停：立即收起提示并停止计时，保持未知直到恢复后重新累计持续时间。 */
    fun onRecordingPaused(nowMs: Long): CaptureQualityAssistantState {
        if (paused) return snapshot()
        paused = true
        loseSignal(nowMs)
        return snapshot()
    }

    /** 录制恢复：保留冷却 / 静音 / 本次拍摄统计，提示需重新连续确认后才显示。 */
    fun onRecordingResumed(nowMs: Long): CaptureQualityAssistantState {
        if (!paused) return snapshot()
        paused = false
        resetPending(nowMs)
        return snapshot()
    }

    /**
     * 结束本次拍摄（CameraX Finalize 或错误结束）：收起提示并返回本段画面质量摘要。
     * 未处于拍摄中时返回 null，不产生副作用。
     */
    fun onTakeFinished(nowMs: Long): TakeQualitySummary? {
        if (!inTake) return null
        endCurrentTip(nowMs, startCooldown = true)
        inTake = false
        resetPending(nowMs)
        return TakeQualitySummary(
            durationMs = (nowMs - takeStartedAtMs).coerceAtLeast(0L),
            sampledFrames = takeSampledFrames,
            tipCount = takeTipCount,
            tipCounts = takeTipCounts.toMap(),
            confirmedIssues = takeConfirmed.toSet(),
            muted = isMuted(),
            hiddenKinds = suppressedForTake.toSet(),
            deliberateMotionSamples = takeDeliberateMotionSamples
        )
    }

    /**
     * 前后摄像头切换：新场景重新计时并清空冷却 / 次数（避免旧镜头结论带到新镜头），
     * 保留用户的静音 / 隐藏选择，保持未知直到新镜头的分析帧到达。
     */
    fun onCameraSwitch(nowMs: Long): CaptureQualityAssistantState {
        endCurrentTip(nowMs, startCooldown = false)
        for (issue in CaptureQualityIssue.entries) {
            val t = track(issue)
            t.pendingSinceMs = null
            t.rawTrue = false
            t.absentSinceMs = null
            t.cooldownUntilMs = Long.MIN_VALUE
            t.nextCooldownMs = config.cooldownStartMs
            t.showCount = 0
        }
        unknownSinceMs = nowMs
        lastObservationAtMs = null
        return snapshot()
    }

    /** 无权限：立即收起提示并保持未知，不产生任何推断。 */
    fun onPermissionDenied(nowMs: Long): CaptureQualityAssistantState {
        available = false
        loseSignal(nowMs)
        return snapshot()
    }

    /** 权限恢复：保持未知，等待新的分析帧重新累计。 */
    fun onPermissionGranted(nowMs: Long): CaptureQualityAssistantState {
        available = true
        resetPending(nowMs)
        return snapshot()
    }

    /** 无新分析帧（相机解绑 / 降级 / 退后台）：保持未知，不消耗冷却。 */
    fun onSignalLost(nowMs: Long): CaptureQualityAssistantState {
        loseSignal(nowMs)
        return snapshot()
    }

    /** 纯净取景 / 现场提示关闭 / 退后台：界面暂时不显示建议，不消耗冷却。 */
    fun setUiSuppressed(suppressed: Boolean, nowMs: Long): CaptureQualityAssistantState {
        if (uiSuppressed == suppressed) return snapshot()
        uiSuppressed = suppressed
        if (suppressed) {
            loseSignal(nowMs)
        } else {
            resetPending(nowMs)
        }
        return snapshot()
    }

    /**
     * 「本次静音」：拍摄中 → 本次拍摄内不再提示（下一次开录恢复）；预览中 → 即将开始的这次拍摄不提示。
     * 不改变任何素材，也不关闭收音结果卡。
     */
    fun muteForTake(nowMs: Long): CaptureQualityAssistantState {
        if (inTake) mutedForTake = true else mutedPendingNextTake = true
        endCurrentTip(nowMs, startCooldown = false)
        resetPending(nowMs)
        return snapshot()
    }

    /**
     * 「隐藏」：收起当前提示，并在本次拍摄内不再提示这一类问题（下一次开录恢复）。
     * 不写偏好、不产生冷却，其他更高优先级问题仍可在之后出现。
     */
    fun hideCurrentTip(nowMs: Long): CaptureQualityAssistantState {
        val issue = currentIssue ?: return snapshot()
        if (inTake) {
            suppressedForTake += issue
            // 隐藏的类别不再作为本次拍摄的画面结论，停录后也不追问；其他类别照常。
            takeConfirmed -= issue
        } else {
            suppressedPendingNextTake += issue
        }
        endCurrentTip(nowMs, startCooldown = false)
        resetPending(nowMs)
        return snapshot()
    }

    // ------------------------------------------------------------------
    // 内部状态维护
    // ------------------------------------------------------------------

    private fun track(issue: CaptureQualityIssue): IssueTrack =
        tracks.getOrPut(issue) { IssueTrack(config.cooldownStartMs) }

    private fun activeSuppressedKinds(): Set<CaptureQualityIssue> {
        if (isMuted()) return CaptureQualityIssue.entries.toSet()
        if (suppressedPendingNextTake.isEmpty()) return suppressedForTake
        if (suppressedForTake.isEmpty()) return suppressedPendingNextTake
        return suppressedForTake + suppressedPendingNextTake
    }

    private fun pickCandidate(nowMs: Long, minPriorityExclusive: Int): CaptureQualityIssue? {
        if (!available || paused || uiSuppressed || isMuted()) return null
        val suppressedNow = activeSuppressedKinds()
        var best: CaptureQualityIssue? = null
        for (issue in CaptureQualityIssue.entries) {
            if (issue.priority <= minPriorityExclusive) continue
            if (issue in suppressedNow) continue
            val t = tracks[issue] ?: continue
            if (!t.rawTrue) continue
            val since = t.pendingSinceMs ?: continue
            if (nowMs - since < config.sustainMs) continue
            if (nowMs < t.cooldownUntilMs) continue
            if (t.showCount >= config.maxShowsPerTake) continue
            if (best == null || issue.priority > best.priority) best = issue
        }
        return best
    }

    private fun showTip(issue: CaptureQualityIssue, nowMs: Long) {
        val t = track(issue)
        t.pendingSinceMs = null
        t.showCount += 1
        currentIssue = issue
        currentShownAtMs = nowMs
        currentTip = CaptureQualityTip(
            issue = issue,
            text = issue.tipText,
            priority = issue.priority,
            shownAtMs = nowMs,
            repeatIndex = t.showCount,
            isRepeat = t.showCount > 1
        )
        if (inTake) {
            takeTipCount += 1
            takeTipCounts[issue] = (takeTipCounts[issue] ?: 0) + 1
            takeConfirmed += issue
        }
    }

    private fun endCurrentTip(nowMs: Long, startCooldown: Boolean) {
        val issue = currentIssue ?: return
        val t = track(issue)
        currentTip = null
        currentIssue = null
        t.pendingSinceMs = null
        if (startCooldown) {
            t.cooldownUntilMs = nowMs + t.nextCooldownMs
            t.nextCooldownMs = min(config.cooldownMaxMs, max(config.cooldownStartMs, t.nextCooldownMs * 2L))
        }
    }

    /** 低置信度 / 不可信帧：不产生新提示；正在显示的建议持续未知超过 clearHoldMs 才收起。 */
    private fun handleUnreliableFrame(nowMs: Long): CaptureQualityAssistantState {
        for (t in tracks.values) {
            t.rawTrue = false
            t.pendingSinceMs = null
        }
        val since = unknownSinceMs ?: nowMs.also { unknownSinceMs = it }
        if (currentTip != null) {
            val shownFor = nowMs - currentShownAtMs
            if (nowMs - since >= config.clearHoldMs && shownFor >= config.minDisplayMs) {
                endCurrentTip(nowMs, startCooldown = false)
            }
        }
        return snapshot()
    }

    /** 立即视为未知：收起提示但不消耗冷却 / 次数，保留静音与历史冷却。 */
    private fun loseSignal(nowMs: Long) {
        endCurrentTip(nowMs, startCooldown = false)
        resetPending(nowMs)
        unknownSinceMs = nowMs
    }

    private fun resetPending(nowMs: Long) {
        for (t in tracks.values) {
            t.rawTrue = false
            t.pendingSinceMs = null
            t.absentSinceMs = null
        }
        unknownSinceMs = nowMs
    }

    companion object {
        /** 与 FrameMetrics.isLowQuality / RecordingQualityTracker 的稳定性阈值一致。 */
        const val SHAKY_STABILITY_THRESHOLD = 42

        /** 与 FrameMetrics.isLowQuality / RecordingQualityTracker 的清晰度阈值一致。 */
        const val BLURRY_SHARPNESS_THRESHOLD = 38

        /** 分析帧间隔约 250ms；超过约 3 帧未更新视为无信号。 */
        const val STALE_AFTER_MS = 900L
    }
}

/**
 * 把既有分析结果转换为助手观测（纯函数，便于用合成指标序列测试）：
 * - 曝光：复用 [ExposureMonitorEngine.analyzeHistogram] + [ExposureMonitorEngine.classifyCondition]；
 * - 稳定 / 清晰度：直接复用 [FrameMetrics] 的 stabilityScore / sharpnessScore（阈值与既有跟踪器一致）；
 * - 硬件：复用 [PreRollCheckEngine.hardwareWarnings]（只取电量 / 温控 / 存储，镜面与防抖不重复判定）；
 * - `inferenceTimeMs <= 0`（未完成推理 / 空帧）→ reliable=false，整帧保持未知。
 *
 * 说明：帧指标来自相机已有分析帧的直接像素测量（直方图 / 帧差 / 拉普拉斯），不依赖景别模型置信度；
 * `shotConfidence` 只描述景别分类，不用于质量置信度。置信度入口由 [CaptureQualityObservation.confidence]
 * 保留，低置信度时引擎按未知处理。
 */
object CaptureQualitySignals {
    fun fromFrame(
        frame: FrameMetrics,
        timeMs: Long,
        deliberateMotion: Boolean = false,
        preRollReport: PreRollCheckReport? = null
    ): CaptureQualityObservation {
        if (frame.inferenceTimeMs <= 0f) {
            return CaptureQualityObservation(timeMs = timeMs, reliable = false, confidence = null)
        }
        val exposure = if (frame.lumaHistogram.isNotEmpty()) {
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(frame.lumaHistogram))
                .takeIf { it != ExposureCondition.UNKNOWN }
        } else {
            null
        }
        return CaptureQualityObservation(
            timeMs = timeMs,
            exposure = exposure,
            stabilityScore = frame.stabilityScore,
            sharpnessScore = frame.sharpnessScore,
            deliberateMotion = deliberateMotion,
            hardwareIssue = hardwareIssue(preRollReport),
            reliable = true,
            confidence = 1f
        )
    }

    fun hardwareIssue(report: PreRollCheckReport?): CaptureQualityIssue? {
        val top = report?.let { PreRollCheckEngine.hardwareWarnings(it).firstOrNull() } ?: return null
        return when (top.key) {
            "storage" -> if (top.severity == CheckSeverity.CRITICAL) CaptureQualityIssue.STORAGE_FULL else CaptureQualityIssue.STORAGE_LOW
            "thermal" -> if (top.severity == CheckSeverity.CRITICAL) CaptureQualityIssue.OVERHEAT else CaptureQualityIssue.WARM
            "battery" -> if (top.severity == CheckSeverity.CRITICAL) CaptureQualityIssue.BATTERY_EMPTY else CaptureQualityIssue.BATTERY_LOW
            else -> null
        }
    }
}
