package com.cuelens.app.animatic

import com.cuelens.app.remedy.LeaveRemedyPlan
import com.cuelens.app.remedy.RemedyEntry

/**
 * S04 · 收工倒计时（拍完一镜再算剩余时间）纯 Kotlin 规则与文案。
 *
 * 边界：
 * - 默认不开启：未点「开始计时」时静态 15 / 30 / 60 秒方案、固定项、补拍返回逻辑保持原样；
 * - 只在自愿开启后，按注入的单调时钟累计真实经过时间（暂停不计时），把「可拍秒数 − 已用秒数」
 *   向下取整为剩余秒数，再用同一个 [AnimaticPreviewEngine.planBudget] 重算建议；
 * - 只在事件结算（开始 / 暂停 / 继续 / 补拍返回 / 跳过 / 恢复 / 点击重算 / 到达 0 秒 / 回到预演）时
 *   改写 settled* 字段；两次结算之间实时剩余可以继续走，但建议与下一镜保持不变，不每秒改推荐；
 * - 不写数据库 / 偏好 / 文件，不改录制生命周期、不新增后台服务，也不改写原顺序、固定项与已确认项；
 * - 拍摄素材时长不等于实际花费：经过时间只来自单调时钟，不读片段时长。
 */
object AnimaticCountdownCopy {
    const val OPTIONAL_TITLE = "收工倒计时（可选）"
    const val START_BUTTON = "开始计时"
    const val PAUSE_BUTTON = "暂停计时"
    const val RESUME_BUTTON = "继续计时"
    const val RESET_BUTTON = "重置计时"
    const val RECALC_BUTTON = "点击重算"
    const val MINIMAL_TITLE = "剩余不足时的最小选择（由你决定，系统不会自动替你选）"
    const val TIMED_PLAN_TITLE_PREFIX = "按剩余"
    const val START_NOTE =
        "静态模式：不按实际耗时更新，15 / 30 / 60 秒建议保持原样。开始计时后按单调时钟累计真实经过时间（暂停不计时），" +
            "只在补拍返回、跳过、恢复、点击重算、继续 / 暂停、回到预演与到达 0 秒时结算并重算；不会每秒换推荐，不改写原顺序，也不打断录制或把拍摄时长当成实际花费。"
    const val PROCESS_NOTE =
        "计时只保存在本次运行内（纯内存，不写入工程 / 数据库 / 偏好）：切工程或进程重建后不会恢复（已停止），需要时请重新开始计时。"
    const val STOPPED_PROJECT_SWITCHED = "计时已停止：已切换工程，原倒计时不会带入或恢复。可重新「开始计时」。"
    const val LIVE_TICKER_NOTE =
        "实时剩余只作视觉跳动，不进入读屏树；剩余时间、下一镜与估算依据的结算文案只在事件结算时更新，读屏可按焦点读取，不会每秒朗读。"
}

/** 倒计时阶段：未开始 / 运行中 / 已暂停 / 已停止（切工程后不可恢复）。 */
enum class AnimaticCountdownPhase(val label: String) {
    IDLE("计时未开始"),
    RUNNING("计时中"),
    PAUSED("已暂停"),
    STOPPED("已停止")
}

enum class AnimaticCountdownStopReason(val label: String) {
    PROJECT_SWITCHED("已切换工程")
}

/** 触发结算并重算建议的事件（不是每秒定时器）。 */
enum class AnimaticCountdownSettleReason(val label: String) {
    START("开始计时"),
    PAUSE("暂停"),
    RESUME("继续计时"),
    RESULT_RETURN("补拍返回"),
    SKIP("跳过一镜"),
    RESTORE("恢复一镜"),
    RECALC("点击重算"),
    OVERTIME("到达 0 秒"),
    OPEN_PREVIEW("回到预演")
}

/** 下一镜 / 最小选择的种类：去补拍、沿用已有素材、沿用原画、结束补拍。 */
enum class AnimaticNextStepKind { SHOOT, USE_EXISTING, KEEP_ORIGINAL, END }

/**
 * 倒计时快照（纯内存，不落盘）。时间只用调用方注入的单调毫秒值：
 * - [accumulatedActiveMs] + 当前 RUNNING 段（now - [runningSinceMonoMs]）为实时已用；
 * - [settledElapsedMs] / [settledRemainingMs] 只在结算事件时改写，供建议与读屏文案使用；
 * - 时钟回退（now < runningSince）按 0 计，不额外扣时也不加时。
 */
data class AnimaticCountdownSnapshot(
    val projectId: Long,
    val phase: AnimaticCountdownPhase = AnimaticCountdownPhase.IDLE,
    val budgetSeconds: Int = 0,
    val accumulatedActiveMs: Long = 0L,
    val runningSinceMonoMs: Long? = null,
    val settledElapsedMs: Long = 0L,
    val settledRemainingMs: Long = 0L,
    val settledAtMonoMs: Long = 0L,
    val lastSettleReason: AnimaticCountdownSettleReason? = null,
    val settleSequence: Int = 0,
    val stopReason: AnimaticCountdownStopReason? = null
) {
    val isActive: Boolean get() = phase == AnimaticCountdownPhase.RUNNING || phase == AnimaticCountdownPhase.PAUSED
    val budgetMs: Long get() = budgetSeconds.coerceAtLeast(0) * 1000L
    val settledRemainingSeconds: Int get() = (settledRemainingMs.coerceAtLeast(0L) / 1000L).toInt()
    val settledOvertimeMs: Long get() = (settledElapsedMs - budgetMs).coerceAtLeast(0L)

    fun activeElapsedMsAt(nowMonoMs: Long): Long = when (phase) {
        AnimaticCountdownPhase.RUNNING -> {
            val anchor = runningSinceMonoMs ?: nowMonoMs
            accumulatedActiveMs + (nowMonoMs - anchor).coerceAtLeast(0L)
        }
        AnimaticCountdownPhase.PAUSED -> accumulatedActiveMs
        else -> settledElapsedMs
    }

    fun liveRemainingMsAt(nowMonoMs: Long): Long = (budgetMs - activeElapsedMsAt(nowMonoMs)).coerceAtLeast(0L)

    fun overtimeMsAt(nowMonoMs: Long): Long = (activeElapsedMsAt(nowMonoMs) - budgetMs).coerceAtLeast(0L)
}

/** 结算后的下一镜（首个建议镜头或首个 0 秒沿用素材）。 */
data class AnimaticCountdownNextStep(
    val kind: AnimaticNextStepKind,
    val slotId: Long?,
    val clipId: Long?,
    val title: String,
    val costSeconds: Int,
    val label: String,
    val detail: String
)

/** 剩余不足时的最小可选动作（由用户点击，系统不自动决定）。 */
data class AnimaticCountdownMinimalChoice(
    val kind: AnimaticNextStepKind,
    val title: String,
    val detail: String,
    val slotId: Long? = null,
    val clipId: Long? = null
)

/** 倒计时面板的一次完整视图：静态 [AnimaticPreview.budgetPlan] 始终保留，[timedPlan] 只在计时活动时按结算剩余秒数重算。 */
data class AnimaticCountdownView(
    val snapshot: AnimaticCountdownSnapshot,
    val phase: AnimaticCountdownPhase,
    val active: Boolean,
    val budgetSeconds: Int,
    val settledElapsedMs: Long,
    val settledRemainingMs: Long,
    val settledRemainingSeconds: Int,
    val settledOvertimeMs: Long,
    val liveElapsedMs: Long,
    val liveRemainingMs: Long,
    val liveOvertimeMs: Long,
    val lastSettledAtMonoMs: Long,
    val settleReasonLabel: String,
    val statusLine: String,
    val basisLine: String,
    val noteLine: String,
    val startNote: String,
    val nextStep: AnimaticCountdownNextStep?,
    val nextStepSummary: String,
    val minimalChoices: List<AnimaticCountdownMinimalChoice>,
    val timedPlan: AnimaticBudgetPlan?,
    val pinnedKept: Boolean,
    val pinnedOverBudget: Boolean,
    val confirmedKeptCount: Int,
    val stoppedNotice: String?
)

object AnimaticCountdownEngine {

    fun idle(projectId: Long): AnimaticCountdownSnapshot = AnimaticCountdownSnapshot(projectId = projectId)

    /** 开始计时（自愿）：可拍秒数在开始时锁定；再次开始会从 0 重新计时。 */
    fun start(
        state: AnimaticCountdownSnapshot,
        projectId: Long,
        budgetSeconds: Int,
        nowMonoMs: Long
    ): AnimaticCountdownSnapshot {
        val budget = budgetSeconds.coerceAtLeast(1)
        val now = nowMonoMs.coerceAtLeast(0L)
        val sequence = if (state.projectId == projectId) state.settleSequence + 1 else 1
        return AnimaticCountdownSnapshot(
            projectId = projectId,
            phase = AnimaticCountdownPhase.RUNNING,
            budgetSeconds = budget,
            accumulatedActiveMs = 0L,
            runningSinceMonoMs = now,
            settledElapsedMs = 0L,
            settledRemainingMs = budget * 1000L,
            settledAtMonoMs = now,
            lastSettleReason = AnimaticCountdownSettleReason.START,
            settleSequence = sequence,
            stopReason = null
        )
    }

    /** 暂停：把当前 RUNNING 段并入累计已用，暂停期间不再累计；不改变剩余。 */
    fun pause(state: AnimaticCountdownSnapshot, nowMonoMs: Long): AnimaticCountdownSnapshot {
        if (state.phase != AnimaticCountdownPhase.RUNNING) return state
        val now = nowMonoMs.coerceAtLeast(0L)
        val paused = state.copy(
            phase = AnimaticCountdownPhase.PAUSED,
            accumulatedActiveMs = state.activeElapsedMsAt(now),
            runningSinceMonoMs = null
        )
        return settle(paused, now, AnimaticCountdownSettleReason.PAUSE)
    }

    /** 继续：从当前时刻重新起算 RUNNING 段；暂停期间的时间不扣。 */
    fun resume(state: AnimaticCountdownSnapshot, nowMonoMs: Long): AnimaticCountdownSnapshot {
        if (state.phase != AnimaticCountdownPhase.PAUSED) return state
        val now = nowMonoMs.coerceAtLeast(0L)
        val elapsed = state.accumulatedActiveMs
        return state.copy(
            phase = AnimaticCountdownPhase.RUNNING,
            runningSinceMonoMs = now,
            settledElapsedMs = elapsed,
            settledRemainingMs = (state.budgetMs - elapsed).coerceAtLeast(0L),
            settledAtMonoMs = now,
            lastSettleReason = AnimaticCountdownSettleReason.RESUME,
            settleSequence = state.settleSequence + 1
        )
    }

    /** 重置：回到未开始的静态模式（保留工程归属）。 */
    fun reset(state: AnimaticCountdownSnapshot): AnimaticCountdownSnapshot = idle(state.projectId)

    /** 事件结算：只在活动态改写 settled 值；未开始 / 已停止态原样返回。 */
    fun settle(
        state: AnimaticCountdownSnapshot,
        nowMonoMs: Long,
        reason: AnimaticCountdownSettleReason
    ): AnimaticCountdownSnapshot {
        if (!state.isActive) return state
        val now = nowMonoMs.coerceAtLeast(0L)
        val elapsed = state.activeElapsedMsAt(now)
        return state.copy(
            settledElapsedMs = elapsed,
            settledRemainingMs = (state.budgetMs - elapsed).coerceAtLeast(0L),
            settledAtMonoMs = now,
            lastSettleReason = reason,
            settleSequence = state.settleSequence + 1
        )
    }

    /**
     * 工程归属归一：
     * - 同工程原样返回（STOPPED 幂等，不会因为切回来而恢复）；
     * - 活动中的计时切到别的工程 → STOPPED（保留已用 / 剩余秒数供说明，但不可恢复）；
     * - 未开始 / 已停止的计时切工程 → 新工程的未开始静态状态。
     */
    fun normalizeForProject(
        state: AnimaticCountdownSnapshot,
        projectId: Long,
        nowMonoMs: Long
    ): AnimaticCountdownSnapshot {
        if (state.projectId == projectId) return state
        if (!state.isActive) return idle(projectId)
        val now = nowMonoMs.coerceAtLeast(0L)
        val elapsed = state.activeElapsedMsAt(now)
        return AnimaticCountdownSnapshot(
            projectId = projectId,
            phase = AnimaticCountdownPhase.STOPPED,
            budgetSeconds = state.budgetSeconds,
            accumulatedActiveMs = elapsed,
            runningSinceMonoMs = null,
            settledElapsedMs = elapsed,
            settledRemainingMs = (state.budgetMs - elapsed).coerceAtLeast(0L),
            settledAtMonoMs = now,
            lastSettleReason = state.lastSettleReason,
            settleSequence = state.settleSequence,
            stopReason = AnimaticCountdownStopReason.PROJECT_SWITCHED
        )
    }

    /** 把毫秒格式化为 m:ss（向下取整），只给视觉实时跳动使用。 */
    fun formatClock(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L).toInt()
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "$minutes:${seconds.toString().padStart(2, '0')}"
    }

    /**
     * 生成一次预览的倒计时视图。
     * [timedPlan] 只在计时活动时由同一个 [AnimaticPreviewEngine.planBudget] 按结算剩余整秒重算；
     * 静态 [AnimaticPreview.budgetPlan] 不受影响（未开始计时 / 已停止 / 重置后仍是原静态方案）。
     */
    internal fun buildView(
        plan: LeaveRemedyPlan,
        session: AnimaticSession,
        items: List<AnimaticPreviewItem>,
        editCount: Int,
        countdown: AnimaticCountdownSnapshot,
        nowMonoMs: Long
    ): AnimaticCountdownView {
        val baseBudget = if (session.budgetSeconds > 0) session.budgetSeconds else AnimaticCopy.DEFAULT_BUDGET_SECONDS
        val cd = normalizeForProject(countdown, plan.projectId, nowMonoMs)
        val active = cd.isActive
        val budgetSeconds = if (active) cd.budgetSeconds else baseBudget
        val settledElapsedMs = if (active) cd.settledElapsedMs else 0L
        val settledRemainingMs = if (active) cd.settledRemainingMs else 0L
        val settledRemainingSeconds = if (active) cd.settledRemainingSeconds else baseBudget
        val settledOvertimeMs = if (active) (cd.settledElapsedMs - cd.budgetMs).coerceAtLeast(0L) else 0L
        val liveElapsedMs = if (active) cd.activeElapsedMsAt(nowMonoMs) else 0L
        val liveRemainingMs = if (active) cd.liveRemainingMsAt(nowMonoMs) else baseBudget * 1000L
        val liveOvertimeMs = if (active) cd.overtimeMsAt(nowMonoMs) else 0L
        val realCount = items.count { it.kind == AnimaticItemKind.REAL }
        val reasonLabel = cd.lastSettleReason?.label.orEmpty()

        val timedPlan: AnimaticBudgetPlan? =
            if (active) AnimaticPreviewEngine.planBudget(plan, cd.settledRemainingSeconds, session.pinnedSlotId) else null
        val scheduledShotIds: Set<Long> = timedPlan
            ?.suggestions
            ?.flatMap { suggestion -> suggestion.shots.map { it.slotId } }
            ?.toSet()
            .orEmpty()
        val uncoveredEntries: List<RemedyEntry> =
            if (timedPlan == null) emptyList() else plan.openEntries.filter { it.slotId !in scheduledShotIds }

        // 剩余不足（有计划内未覆盖的开放缺口）时，只给用户能做的最小选择：沿用已有素材 / 沿用原画 / 结束。
        val minimalChoices = ArrayList<AnimaticCountdownMinimalChoice>()
        if (timedPlan != null && uncoveredEntries.isNotEmpty()) {
            val usedClipIds = HashSet<Long>()
            for (entry in uncoveredEntries) {
                val sub = entry.substitutes.firstOrNull { it.clipId !in usedClipIds } ?: continue
                usedClipIds += sub.clipId
                val pinnedOverBudget = session.pinnedSlotId == entry.slotId &&
                    entry.estimatedShootSeconds > cd.settledRemainingSeconds
                val detail = buildString {
                    if (pinnedOverBudget) {
                        append("该镜已固定，但${entry.estimatedTimeLabel}超出剩余 ${cd.settledRemainingSeconds} 秒：先取消固定，")
                        append("再试看并确认已有素材（0 秒，仍需你确认；未确认前仍算缺口）。")
                    } else {
                        append("无需补拍：先在试看里确认关系（0 秒，不占补拍预算；未确认前仍算缺口、不写入草稿）。")
                    }
                    append("${sub.sourceLabel}（${sub.relationLabel}）")
                }
                minimalChoices += AnimaticCountdownMinimalChoice(
                    kind = AnimaticNextStepKind.USE_EXISTING,
                    title = "沿用已有素材：「${entry.title}」用已有${sub.kindLabel}替代（0 秒，无需补拍）",
                    detail = detail,
                    slotId = entry.slotId,
                    clipId = sub.clipId
                )
            }
            minimalChoices += AnimaticCountdownMinimalChoice(
                kind = AnimaticNextStepKind.KEEP_ORIGINAL,
                title = "沿用原画：保留现有剪辑稿与已确认素材，不补拍",
                detail = "现有剪辑稿 $editCount 段、已确认真实素材 $realCount 镜保留；未排入缺口保持占位与未完成，不写入草稿；原顺序与时间线不变，缺口不会算作已拍。"
            )
            minimalChoices += AnimaticCountdownMinimalChoice(
                kind = AnimaticNextStepKind.END,
                title = "结束补拍：停止计时并收工",
                detail = "关闭本次倒计时与试看；已确认素材与旧版时间线保留，未确认缺口不会算作完成。"
            )
        }

        val primary = timedPlan?.suggestions?.firstOrNull()
        val nextStep: AnimaticCountdownNextStep? = when {
            primary == null -> null
            primary.shots.isNotEmpty() -> {
                val shot = primary.shots.first()
                AnimaticCountdownNextStep(
                    kind = AnimaticNextStepKind.SHOOT,
                    slotId = shot.slotId,
                    clipId = null,
                    title = shot.title,
                    costSeconds = shot.estimatedShootSeconds,
                    label = "下一镜：「${shot.title}」预计拍摄 ${shot.estimatedShootSeconds} 秒（目标 ${shot.targetSeconds} 秒 + 准备 ${shot.prepSeconds} 秒）" +
                        (if (shot.pinned) " · 已固定" else ""),
                    detail = shot.basisLine
                )
            }
            primary.substituteUses.isNotEmpty() -> {
                val sub = primary.substituteUses.first()
                AnimaticCountdownNextStep(
                    kind = AnimaticNextStepKind.USE_EXISTING,
                    slotId = sub.slotId,
                    clipId = sub.clipId,
                    title = sub.title,
                    costSeconds = 0,
                    label = "下一镜：先试看并确认「${sub.title}」的已有${sub.kindLabel}替代（0 秒，无需补拍）",
                    detail = sub.basisLine
                )
            }
            else -> null
        }
        val nextStepSummary = when {
            nextStep != null -> nextStep.label
            timedPlan == null -> when (cd.phase) {
                AnimaticCountdownPhase.STOPPED -> "下一镜：计时已停止，不给出按耗时的下一镜；静态预算方案保留在下方。"
                else -> "下一镜：计时未开始，静态预算方案保持原样（15 / 30 / 60 秒）。"
            }
            plan.openEntries.isEmpty() -> "下一镜：没有待处理缺口，可直接剪辑或结束补拍。"
            else -> "下一镜：剩余 ${cd.settledRemainingSeconds} 秒内没有可补拍的镜头；可沿用原画或结束补拍（见最小选择）。"
        }

        val pinnedKept = active && session.pinnedSlotId != null && timedPlan?.pinnedSlotId == session.pinnedSlotId
        val pinnedOverBudget = pinnedKept && timedPlan != null &&
            session.pinnedSlotId != null &&
            plan.openEntries.any { it.slotId == session.pinnedSlotId && it.estimatedShootSeconds > cd.settledRemainingSeconds } &&
            timedPlan.suggestions.none { suggestion -> suggestion.shots.any { it.slotId == session.pinnedSlotId } }

        val statusLine = when (cd.phase) {
            AnimaticCountdownPhase.IDLE ->
                "计时未开始 · 静态预算（还可拍 $baseBudget 秒，不按实际耗时更新）"
            AnimaticCountdownPhase.STOPPED -> buildString {
                append("计时已停止 · ${(cd.stopReason ?: AnimaticCountdownStopReason.PROJECT_SWITCHED).label}（不恢复）")
                append(" · 原计时可拍 ${cd.budgetSeconds} 秒，已用 ${AnimaticPreviewEngine.formatSeconds(cd.settledElapsedMs)} 秒后停止")
            }
            AnimaticCountdownPhase.RUNNING, AnimaticCountdownPhase.PAUSED -> {
                val head = if (cd.phase == AnimaticCountdownPhase.PAUSED) "已暂停（暂停期间不计时）" else "计时中"
                val tail = if (reasonLabel.isNotBlank()) " · 最近结算：$reasonLabel" else ""
                if (settledOvertimeMs > 0L) {
                    "$head · 可拍 ${cd.budgetSeconds} 秒，已用 ${AnimaticPreviewEngine.formatSeconds(cd.settledElapsedMs)} 秒" +
                        "（超出 ${AnimaticPreviewEngine.formatSeconds(settledOvertimeMs)} 秒）· 剩余 0 秒（可继续，不会打断拍摄）$tail"
                } else {
                    "$head · 可拍 ${cd.budgetSeconds} 秒 − 已用 ${AnimaticPreviewEngine.formatSeconds(cd.settledElapsedMs)} 秒 = 剩余 $settledRemainingSeconds 秒$tail"
                }
            }
        }

        val basisLine = when (cd.phase) {
            AnimaticCountdownPhase.IDLE ->
                "计时估算依据：尚未开始计时，静态方案按还可拍 $baseBudget 秒计算（沿用「目标有效时长 + 5 秒准备」与收工补救方案排序）。"
            AnimaticCountdownPhase.STOPPED ->
                "计时已停止：切工程或进程重建后无法恢复原倒计时；静态方案仍按还可拍 $baseBudget 秒计算。"
            AnimaticCountdownPhase.RUNNING, AnimaticCountdownPhase.PAUSED -> buildString {
                append("计时估算依据：可拍 ${cd.budgetSeconds} 秒 − 已用 ${AnimaticPreviewEngine.formatSeconds(cd.settledElapsedMs)} 秒")
                append("（单调时钟；暂停不计时；按整秒向下取整，避免高估）= 剩余 ${cd.settledRemainingSeconds} 秒")
                if (settledOvertimeMs > 0L) append("；已超出 ${AnimaticPreviewEngine.formatSeconds(settledOvertimeMs)} 秒，剩余按 0 秒计")
                append("；最近结算：$reasonLabel。仅在补拍返回、跳过、恢复、点击重算、继续 / 暂停、回到预演与到达 0 秒时重算，")
                append("不会每秒改推荐；固定项与已确认素材、原顺序保持不变；拍摄时长不等于实际花费（只按单调时钟经过时间计）。")
            }
        }

        val noteLine = when (cd.phase) {
            AnimaticCountdownPhase.IDLE, AnimaticCountdownPhase.STOPPED -> AnimaticCountdownCopy.PROCESS_NOTE
            AnimaticCountdownPhase.RUNNING ->
                if (settledOvertimeMs > 0L) {
                    "已超时：剩余时间按 0 秒计，不会自动停止计时或打断拍摄；可继续补拍 / 继续计时，或沿用原画 / 结束补拍。"
                } else {
                    "两次结算之间实时剩余可能继续减少，但建议保持不变（不会每秒换推荐）；可按「点击重算」按当前实际经过时间重算。超时不会打断拍摄，可继续。"
                }
            AnimaticCountdownPhase.PAUSED -> "已暂停：暂停期间不计时；可继续计时或重置回静态模式。"
        }

        val stoppedNotice = if (cd.phase == AnimaticCountdownPhase.STOPPED) {
            val reason = (cd.stopReason ?: AnimaticCountdownStopReason.PROJECT_SWITCHED).label
            "计时已停止（$reason）：原计时可拍 ${cd.budgetSeconds} 秒、已用 ${AnimaticPreviewEngine.formatSeconds(cd.settledElapsedMs)} 秒；" +
                "切工程 / 进程重建后无法恢复原倒计时，不会带入新工程，也不会在切回旧工程时续跑。可重新「开始计时」。"
        } else null

        return AnimaticCountdownView(
            snapshot = cd,
            phase = cd.phase,
            active = active,
            budgetSeconds = budgetSeconds,
            settledElapsedMs = settledElapsedMs,
            settledRemainingMs = settledRemainingMs,
            settledRemainingSeconds = settledRemainingSeconds,
            settledOvertimeMs = settledOvertimeMs,
            liveElapsedMs = liveElapsedMs,
            liveRemainingMs = liveRemainingMs,
            liveOvertimeMs = liveOvertimeMs,
            lastSettledAtMonoMs = cd.settledAtMonoMs,
            settleReasonLabel = reasonLabel,
            statusLine = statusLine,
            basisLine = basisLine,
            noteLine = noteLine,
            startNote = AnimaticCountdownCopy.START_NOTE,
            nextStep = nextStep,
            nextStepSummary = nextStepSummary,
            minimalChoices = minimalChoices,
            timedPlan = timedPlan,
            pinnedKept = pinnedKept,
            pinnedOverBudget = pinnedOverBudget,
            confirmedKeptCount = realCount,
            stoppedNotice = stoppedNotice
        )
    }
}
