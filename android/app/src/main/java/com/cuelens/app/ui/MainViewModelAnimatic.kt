package com.cuelens.app.ui

import androidx.lifecycle.viewModelScope
import com.cuelens.app.data.confirmRemedyExisting
import com.cuelens.app.data.stableRangeRecordsByFilePath
import com.cuelens.app.animatic.AnimaticCopy
import com.cuelens.app.animatic.AnimaticCountdown
import com.cuelens.app.animatic.AnimaticCountdownPhase
import com.cuelens.app.animatic.AnimaticCountdownSettleReason
import com.cuelens.app.animatic.AnimaticDraftApplyResult
import com.cuelens.app.animatic.AnimaticItemKind
import com.cuelens.app.animatic.AnimaticMode
import com.cuelens.app.animatic.AnimaticPreview
import com.cuelens.app.animatic.AnimaticPreviewEngine
import com.cuelens.app.animatic.AnimaticReturnEvent
import com.cuelens.app.animatic.AnimaticSession
import com.cuelens.app.model.ShotGoalActionOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 任务卡 09 · 「用已拍素材试看，还剩 30 秒该拍什么」的 ViewModel 扩展。
 *
 * - 试看序列直接由任务卡 06 的 [MainViewModel.remedyPlan] 派生（不另算缺口 / 排序 / 有效时长）；
 * - 预算（15 / 30 / 60 秒）、固定项、换片、跳过 / 恢复、重排、当前位置都只存在内存会话 [_animaticSession]；
 * - 点击缺口去补拍复用任务卡 06 的 [MainViewModel.startRemedyShoot]（取景器沿用原有「补拍 · 标题」与「下一镜」）；
 * - 补拍确认 / 仅存素材 / 确认已有关系后，通过 [requestAnimaticReturnIfWaiting] 回到同一位置回看变化；
 * - 「生成草稿」只在用户主动点击时调用仓库，只用已确认真实素材并保留旧版本；
 * - S04 收工倒计时：仅在用户主动开始后，由进程内 [AnimaticCountdown] 内存控制器按单调时钟累计经过时间；
 *   补拍返回 / 跳过 / 恢复 / 打开预演时结算，切工程时明确停止（不可恢复），关闭试看时清零；不写数据库 / 偏好。
 */

internal fun MainViewModel.buildAnimaticPreviewFlow(): StateFlow<AnimaticPreview?> {
    val base = combine(remedyPlan, activeSlots, activeClips) { plan, slots, clips -> Triple(plan, slots, clips) }
    val context = combine(activeSubtitleCues, _animaticSession, AnimaticCountdown.controller.state) { cues, session, countdown ->
        Triple(cues, session, countdown)
    }
    return combine(base, context) { b, c ->
        val plan = b.first
        val slots = b.second
        val clips = b.third
        val cues = c.first
        val session = c.second
        val countdownState = c.third
        if (plan == null || session.projectId != plan.projectId) {
            // S04：切工程后旧工程的倒计时不能带入；若旧计时仍在活动，归一为「已停止（切换工程）」。只在状态变化时写回。
            if (session.projectId > 0L && countdownState.projectId != session.projectId) {
                AnimaticCountdown.controller.syncProject(session.projectId)
            }
            null
        } else {
            // S04：只读内存倒计时快照 + 注入的单调时钟；非活动态 / 已停止态不参与预算建议，静态方案保持原样。
            val countdown = if (countdownState.projectId != plan.projectId) {
                AnimaticCountdown.controller.syncProject(plan.projectId)
            } else {
                countdownState
            }
            AnimaticPreviewEngine.build(
                AnimaticPreviewEngine.Input(
                    projectId = plan.projectId,
                    projectTitle = plan.projectTitle,
                    isDemoData = plan.isDemoData,
                    plan = plan,
                    slots = slots,
                    clips = clips,
                    session = session,
                    stableRecords = repository.stableRangeRecordsByFilePath(),
                    subtitleCues = cues,
                    countdown = countdown,
                    nowMonoMs = AnimaticCountdown.controller.now()
                )
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
}

/** 打开试看（从分镜预演 / 收工检查进入）：新建本次试看的临时会话（默认还可拍 30 秒、分镜顺序、无固定项）。 */
fun MainViewModel.openAnimaticPreview() {
    val projectId = _activeProjectId.value ?: return
    _animaticSession.value = AnimaticSession(projectId = projectId)
    _animaticFeedback.value = null
    _remedyFeedback.value = null
    _pendingReusePrompt.value = null
    // S04：同一工程重新进入预演（含横竖屏后重开 / 补拍放弃后再进入）继续原计时并按实际经过时间结算；
    // 切换工程则明确停止且不可恢复（保留 STOPPED 提示，直到用户重新开始计时或重置）。
    val countdown = AnimaticCountdown.controller.state.value
    if (countdown.projectId != projectId) {
        AnimaticCountdown.controller.syncProject(projectId)
    } else if (countdown.isActive) {
        AnimaticCountdown.controller.settle(projectId, AnimaticCountdownSettleReason.OPEN_PREVIEW)
    }
}

/** 关闭试看：丢弃本次临时会话（跳过 / 重排 / 换片预览 / 固定项 / 预算选择），不改动时间线与任何已确认状态。 */
fun MainViewModel.closeAnimaticPreview() {
    val projectId = _activeProjectId.value
    _animaticSession.value = AnimaticSession(projectId = projectId ?: 0L)
    _animaticFeedback.value = null
    _remedyFeedback.value = null
    _pendingReusePrompt.value = null
    // S04：用户明确关闭 / 直接剪辑 / 结束补拍 → 本次倒计时结束并清零；再次进入为静态模式（不恢复旧计时）。
    AnimaticCountdown.controller.clear(projectId ?: 0L)
}

private fun MainViewModel.animaticSessionFor(projectId: Long): AnimaticSession =
    _animaticSession.value.normalizedFor(projectId)

/** 在「分镜试看序列 / 现有剪辑稿比较」之间切换；不改任何时间线数据。 */
fun MainViewModel.setAnimaticMode(mode: AnimaticMode) {
    val projectId = _activeProjectId.value ?: return
    val session = animaticSessionFor(projectId)
    _animaticSession.value = session.copy(mode = mode)
}

/** 更改还可拍时间（15 / 30 / 60 秒）：立即重算预算内建议。 */
fun MainViewModel.setAnimaticBudget(seconds: Int) {
    val projectId = _activeProjectId.value ?: return
    if (seconds <= 0) return
    // S04：计时进行中锁定开始时的可拍秒数；先重置回静态模式才能改 15 / 30 / 60 秒，避免计时锚点与静态选择不一致。
    val countdown = AnimaticCountdown.controller.state.value
    if (countdown.projectId == projectId && countdown.isActive) {
        _animaticFeedback.value = "计时进行中：已按开始时的可拍 ${countdown.budgetSeconds} 秒计时；请先「重置计时」回到静态模式，再改还可拍时间。"
        return
    }
    // 切工程后的「已停止」提示：用户改可拍时间重新进入静态方案时清除（不会续跑旧计时）。
    if (countdown.projectId == projectId && countdown.phase == AnimaticCountdownPhase.STOPPED) {
        AnimaticCountdown.controller.reset(projectId)
    }
    val session = animaticSessionFor(projectId)
    if (session.budgetSeconds == seconds) return
    _animaticSession.value = session.copy(budgetSeconds = seconds)
    _animaticFeedback.value = null
}

/** 固定 / 取消固定一项：固定后预算建议必须包含该分镜（不推荐超时组合）。 */
fun MainViewModel.toggleAnimaticPin(slotId: Long) {
    val projectId = _activeProjectId.value ?: return
    val session = animaticSessionFor(projectId)
    val preview = animaticPreview.value
    val item = preview?.items?.firstOrNull { it.slotId == slotId }
    if (session.pinnedSlotId == slotId) {
        _animaticSession.value = session.copy(pinnedSlotId = null)
        _animaticFeedback.value = "已取消固定「${item?.title ?: "该分镜"}」：恢复按收工补救方案排序自动推荐。"
    } else {
        _animaticSession.value = session.copy(pinnedSlotId = slotId)
        _animaticFeedback.value = "已固定「${item?.title ?: "该分镜"}」：预算建议会优先纳入它；若它超出当前可拍时间，会提示预算不足并建议直接剪辑。"
    }
}

/** 选中 / 定位某一分镜（关闭补拍回来后保持同一位置）。 */
fun MainViewModel.selectAnimaticItem(slotId: Long) {
    val projectId = _activeProjectId.value ?: return
    val session = animaticSessionFor(projectId)
    if (session.activeSlotId == slotId) return
    _animaticSession.value = session.copy(activeSlotId = slotId)
}

/** 试看跳过：只在本次试看序列中不播放、不写入草稿；不等于收工检查里的「本次跳过」，不改变缺口 / 完成率。 */
fun MainViewModel.skipAnimaticItem(slotId: Long) {
    val projectId = _activeProjectId.value ?: return
    val session = animaticSessionFor(projectId)
    if (slotId in session.skippedSlotIds) return
    // S04：跳过是结算事件之一 —— 按当前实际经过时间结算剩余时间后再展示新建议（只结算，不暂停计时）。
    AnimaticCountdown.controller.settle(projectId, AnimaticCountdownSettleReason.SKIP)
    _animaticSession.value = session.copy(
        skippedSlotIds = session.skippedSlotIds + slotId,
        swapPreview = session.swapPreview - slotId
    )
    _animaticFeedback.value = "已在试看序列中跳过该镜（仅本次试看不展示、不写入草稿；不算已拍，也不改变缺口）。"
}

/** 恢复试看跳过的分镜。 */
fun MainViewModel.restoreAnimaticItem(slotId: Long) {
    val projectId = _activeProjectId.value ?: return
    val session = animaticSessionFor(projectId)
    if (slotId !in session.skippedSlotIds) return
    // S04：恢复是结算事件之一 —— 先按实际经过时间结算再展示新建议。
    AnimaticCountdown.controller.settle(projectId, AnimaticCountdownSettleReason.RESTORE)
    _animaticSession.value = session.copy(skippedSlotIds = session.skippedSlotIds - slotId)
    _animaticFeedback.value = "已恢复该镜到试看序列。"
}

/** 重新排序（上移 -1 / 下移 +1）：只改临时试看顺序与草稿顺序，不改实际时间线。 */
fun MainViewModel.moveAnimaticItem(slotId: Long, delta: Int) {
    val projectId = _activeProjectId.value ?: return
    if (delta == 0) return
    val preview = animaticPreview.value ?: return
    val currentOrder = preview.items.map { it.slotId }
    val nextOrder = AnimaticPreviewEngine.moveSlot(currentOrder, slotId, delta)
    if (nextOrder == currentOrder) return
    val session = animaticSessionFor(projectId)
    _animaticSession.value = session.copy(manualOrder = nextOrder, activeSlotId = slotId)
    _animaticFeedback.value = "已调整试看顺序（仅临时试看与草稿顺序；实际时间线未改变）。"
}

/** 换片：先在试看序列里预览另一段本项目已有真实素材（未确认，不写入草稿、不消除缺口）。 */
fun MainViewModel.previewAnimaticSwap(slotId: Long, clipId: Long) {
    val projectId = _activeProjectId.value ?: return
    val session = animaticSessionFor(projectId)
    _animaticSession.value = session.copy(
        swapPreview = session.swapPreview + (slotId to clipId),
        activeSlotId = slotId,
        skippedSlotIds = session.skippedSlotIds - slotId
    )
    _animaticFeedback.value = null
}

/** 取消换片预览。 */
fun MainViewModel.cancelAnimaticSwap(slotId: Long) {
    val projectId = _activeProjectId.value ?: return
    val session = animaticSessionFor(projectId)
    if (slotId !in session.swapPreview) return
    _animaticSession.value = session.copy(swapPreview = session.swapPreview - slotId)
    _animaticFeedback.value = "已取消换片预览。"
}

/**
 * 确认换片：
 * - 原本是已确认真实素材：走统一引擎替换该分镜目标（[com.cuelens.app.edge.ShotGoalEngine.planReplaceConfirmedForSlot]），
 *   成功后补记补救确认并清除换片预览；
 * - 原本是缺口 / 待确认 / 待选：复用任务卡 06 的 [MainViewModel.confirmRemedyUseExisting]（先试看再确认关系，只有确认才消除缺口）。
 */
fun MainViewModel.confirmAnimaticSwap(slotId: Long, clipId: Long) {
    val projectId = _activeProjectId.value ?: return
    val preview = animaticPreview.value ?: return
    val item = preview.items.firstOrNull { it.slotId == slotId } ?: return
    val session = animaticSessionFor(projectId)
    if (item.kind == AnimaticItemKind.REAL && item.clipId != null && item.clipId != clipId) {
        viewModelScope.launch {
            val outcome = repository.replaceConfirmedClipForSlot(projectId, slotId, clipId)
            when (outcome) {
                is ShotGoalActionOutcome.Confirmed -> {
                    val nowMs = outcome.target.confirmedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                    repository.confirmRemedyExisting(
                        projectId = projectId,
                        slotId = slotId,
                        clipId = clipId,
                        nowMs = nowMs,
                        force = true
                    )
                    _pendingReusePrompt.value = null
                    val latest = _animaticSession.value
                    if (latest.projectId == projectId) {
                        _animaticSession.value = latest.copy(
                            swapPreview = latest.swapPreview - slotId,
                            activeSlotId = slotId
                        )
                    }
                    _animaticFeedback.value = "已换片：「${item.title}」改用素材 #$clipId。${outcome.message}"
                    bumpShotGoals()
                    _previewRevision.value = _previewRevision.value + 1
                }
                is ShotGoalActionOutcome.NeedsExplicitReuse -> {
                    _animaticFeedback.value = outcome.message
                }
                is ShotGoalActionOutcome.Rejected -> {
                    _animaticFeedback.value = outcome.message
                }
                else -> Unit
            }
        }
    } else {
        _animaticFeedback.value = null
        confirmRemedyUseExisting(slotId, clipId)
    }
}

/** 待确认补拍候选直接在试看里确认（复用 06 的确认口径：只有确认才消除缺口）。 */
fun MainViewModel.confirmAnimaticPending(slotId: Long, clipId: Long) {
    confirmAnimaticSwap(slotId, clipId)
}

/**
 * 点击缺口 / 建议镜头跳定向补拍：记录试看会话的当前位置与「补拍返回」标记，再复用 06 的
 * [MainViewModel.startRemedyShoot] 进入取景器（原有底部「补拍 · 标题」与「下一镜」，不新增相机卡片）。
 */
fun MainViewModel.startAnimaticShoot(slotId: Long) {
    val projectId = _activeProjectId.value ?: return
    val preview = animaticPreview.value ?: return
    val item = preview.items.firstOrNull { it.slotId == slotId } ?: return
    if (!item.canShoot) {
        _animaticFeedback.value = "该分镜当前不满足现场补拍条件（已离开现场或已暂缓）；可在收工检查重新处理，或直接剪辑。"
        return
    }
    if (isPlacingReshoot.value) return
    // S04：去补拍不暂停、不重置倒计时 —— 拍摄与切换界面期间继续计时，补拍返回时按实际经过时间结算。
    val session = animaticSessionFor(projectId)
    _animaticSession.value = session.copy(
        activeSlotId = slotId,
        returnSlotId = slotId,
        awaitingReturn = true
    )
    _animaticFeedback.value = null
    _remedyFeedback.value = null
    startRemedyShoot(slotId)
}

/** 试看会话在等待补拍返回时，被确认（预览插入 / 替换 / 确认已有关系 / 仅存素材）后触发回到同一位置。 */
internal fun MainViewModel.requestAnimaticReturnIfWaiting(projectId: Long, slotId: Long? = null) {
    val session = _animaticSession.value
    if (session.projectId != projectId || !session.awaitingReturn) return
    val targetSlotId = session.returnSlotId ?: slotId ?: session.activeSlotId
    // S04：补拍返回是结算事件 —— 按实际经过时间结算（素材时长不等于实际花费），再结合更新后的补救计划重算建议；
    // awaitingReturn 在首次返回后清除，重复的返回回调不会再次结算。
    AnimaticCountdown.controller.settle(projectId, AnimaticCountdownSettleReason.RESULT_RETURN)
    _animaticSession.value = session.copy(
        awaitingReturn = false,
        activeSlotId = targetSlotId,
        skippedSlotIds = if (targetSlotId != null) session.skippedSlotIds - targetSlotId else session.skippedSlotIds
    )
    _animaticReturn.value = AnimaticReturnEvent(
        projectId = projectId,
        slotId = targetSlotId ?: 0L,
        nonce = System.nanoTime()
    )
}

/** 用户在取景器放弃了补拍（未录到候选）：清除等待返回标记，不自动弹出试看。 */
internal fun MainViewModel.clearAnimaticAwaitingReturn(projectId: Long) {
    val session = _animaticSession.value
    if (session.projectId != projectId || !session.awaitingReturn) return
    // S04：补拍被取消 / 放弃：只清等待返回标记，不撤销缺口、不算完成，也不暂停倒计时（继续走时，回预演时按实际经过时间结算）。
    _animaticSession.value = session.copy(awaitingReturn = false)
}

/** MainActivity 消费返回事件后调用，避免重复自动打开弹窗。 */
fun MainViewModel.consumeAnimaticReturn() {
    _animaticReturn.value = null
}

fun MainViewModel.dismissAnimaticFeedback() {
    _animaticFeedback.value = null
    if (_remedyFeedback.value != null) _remedyFeedback.value = null
}

/**
 * 用户主动「生成草稿」：只把当前试看序列中的已确认真实素材（按试看顺序 + 05 有效区间）写入时间线，
 * 旧时间线先保存为版本「草稿前旧版」，新草稿保存为「试看草稿」；临时文字占位 / 未确认候选 / 待确认补拍永不写入。
 */
fun MainViewModel.generateAnimaticDraft() {
    val projectId = _activeProjectId.value ?: return
    if (_isGeneratingAnimaticDraft.value) return
    val preview = animaticPreview.value ?: return
    if (preview.projectId != projectId) return
    val draft = preview.draftPlan
    if (!draft.canGenerate) {
        _animaticFeedback.value = draft.blockedReason ?: "没有已确认的真实素材：未生成草稿（原剪辑稿与版本保持不变）。"
        return
    }
    _isGeneratingAnimaticDraft.value = true
    _animaticFeedback.value = null
    viewModelScope.launch {
        try {
            when (val result = repository.generateAnimaticDraft(projectId, draft)) {
                is AnimaticDraftApplyResult.Generated -> {
                    _animaticFeedback.value = result.message
                    _planSummaryNote.value = "已生成试看草稿「${result.newVersionName}」：只用 ${result.includedCount} 条已确认真实素材；旧版「${result.oldVersionName}」已保留。"
                    _previewRevision.value = _previewRevision.value + 1
                    val latest = _animaticSession.value
                    if (latest.projectId == projectId) {
                        _animaticSession.value = latest.copy(swapPreview = emptyMap())
                    }
                }
                is AnimaticDraftApplyResult.Rejected -> {
                    _animaticFeedback.value = result.message
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _animaticFeedback.value = "生成草稿失败：原剪辑稿与版本保持不变（${e.message ?: "请稍后重试"}）。"
        } finally {
            _isGeneratingAnimaticDraft.value = false
        }
    }
}

/** 供界面显示的预算提示：当前「固定项」标题（仅在开放缺口上有效）。 */
fun AnimaticPreview.pinnedTitle(): String? =
    session.pinnedSlotId?.let { id -> items.firstOrNull { it.slotId == id && it.canShoot }?.title }

/** 当前试看预算文案（统一由 AnimaticCopy.BUDGET_OPTIONS 提供三档）。 */
fun AnimaticPreview.budgetChoices(): List<Int> = AnimaticCopy.BUDGET_OPTIONS
