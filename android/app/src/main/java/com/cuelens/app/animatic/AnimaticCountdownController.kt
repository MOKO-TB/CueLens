package com.cuelens.app.animatic

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * S04 · 收工倒计时的内存控制器（进程内单例，不持久化）。
 *
 * - 默认注入 System.nanoTime() / 1_000_000L（单调毫秒，不受系统墙上时间跳变影响）；测试可注入假时钟；
 * - 只保存当前一次倒计时快照；不写数据库 / 偏好 / 文件；
 * - 生命周期由 ViewModel 扩展驱动：打开试看 / 切工程 / 关闭 / 补拍返回 / 跳过 / 恢复 / 手动重算；
 * - 进程重建后全新控制器为未开始静态状态（无法恢复，界面会明确说明已停止 / 不恢复）。
 */
class AnimaticCountdownController(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val _state = MutableStateFlow(AnimaticCountdownEngine.idle(0L))
    val state: StateFlow<AnimaticCountdownSnapshot> = _state.asStateFlow()

    /** 当前单调毫秒（供实时显示 / 视图构建使用，与结算用同一个注入时钟；单位必须是毫秒）。 */
    fun now(): Long = clock()

    @Synchronized
    private fun update(transform: (AnimaticCountdownSnapshot) -> AnimaticCountdownSnapshot): AnimaticCountdownSnapshot {
        val current = _state.value
        val next = transform(current)
        if (next != current) _state.value = next
        return next
    }

    /** 工程归属归一：活动中的旧工程计时会被明确标记为已停止（不可恢复）。 */
    fun syncProject(projectId: Long): AnimaticCountdownSnapshot =
        update { AnimaticCountdownEngine.normalizeForProject(it, projectId, clock()) }

    /** 自愿开始计时：可拍秒数锁定为当前静态预算；总是从 0 开始新一次计时。 */
    fun start(projectId: Long, budgetSeconds: Int): AnimaticCountdownSnapshot =
        update { AnimaticCountdownEngine.start(it, projectId, budgetSeconds, clock()) }

    fun pause(projectId: Long): AnimaticCountdownSnapshot =
        update { if (it.projectId != projectId) it else AnimaticCountdownEngine.pause(it, clock()) }

    fun resume(projectId: Long): AnimaticCountdownSnapshot =
        update { if (it.projectId != projectId) it else AnimaticCountdownEngine.resume(it, clock()) }

    /** 点击重算：按当前实际经过时间结算一次（不改变运行状态）。 */
    fun recalc(projectId: Long): AnimaticCountdownSnapshot =
        settle(projectId, AnimaticCountdownSettleReason.RECALC)

    /** 事件结算（补拍返回 / 跳过 / 恢复 / 到达 0 秒 / 回到预演等）；非本工程或非活动态时忽略。 */
    fun settle(projectId: Long, reason: AnimaticCountdownSettleReason): AnimaticCountdownSnapshot =
        update { if (it.projectId != projectId) it else AnimaticCountdownEngine.settle(it, clock(), reason) }

    /** 重置计时：回到未开始的静态模式（保留工程归属）。 */
    fun reset(projectId: Long): AnimaticCountdownSnapshot =
        update {
            if (it.projectId == projectId) AnimaticCountdownEngine.reset(it)
            else AnimaticCountdownEngine.idle(projectId)
        }

    /** 关闭试看 / 直接剪辑 / 结束补拍：本次会话结束，倒计时清零为静态模式。 */
    fun clear(projectId: Long): AnimaticCountdownSnapshot =
        update { AnimaticCountdownEngine.idle(projectId) }
}

/** 进程内默认控制器（不持久化；不新增后台服务）。 */
object AnimaticCountdown {
    val controller: AnimaticCountdownController = AnimaticCountdownController()
}
