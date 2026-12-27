package com.cuelens.app.audioquality

/**
 * P05 收音质量提示 · 任务生命周期与结果卡状态机（纯 Kotlin，无 Android / 数据库 / 文件依赖）。
 *
 * 职责：
 * - 同一时刻只保留一个收音检查任务；新任务（含重复任务）开始时取消旧任务并作废旧 token；
 * - 切项目（[onProjectChanged]）、片段被移除（[onClipDeleted]）、显式取消（[cancel]）都会终止旧分析并收起旧卡；
 * - 迟到的旧结果因 token 不匹配被丢弃，不会覆盖新项目 / 新任务的状态；
 * - 结果卡只提供「试听 / 保留 / 重拍 / 跳过 / 按空镜保留」，状态机本身不碰文件、数据库、网络：
 *   绝不自动删片、自动增益或上传。
 *
 * 线程约定：公开方法均加锁，结果可从后台线程回到 [complete]；界面订阅 [onStateChanged] 更新状态。
 */
data class CaptureAudioQualityRequest(
    val projectId: Long,
    val clipId: Long,
    val filePath: String,
    val sourceDurationMs: Long = 0L,
    val silenceIntent: Boolean = false
)

enum class CaptureAudioQualityCancelReason {
    /** 同一时刻又开始了新的检查任务（含重复提交同一片段）。 */
    NEW_TASK,
    /** 用户切换 / 打开了另一个项目。 */
    PROJECT_SWITCH,
    /** 用户或上层显式取消。 */
    USER_CANCELLED,
    /** 所属片段被移入回收站或删除。 */
    CLIP_DELETED,
    /** 页面 / ViewModel 结束。 */
    VIEW_MODEL_CLEARED
}

data class CaptureAudioQualityCancelRecord(
    val token: Long,
    val clipId: Long,
    val projectId: Long,
    val reason: CaptureAudioQualityCancelReason
)

sealed class CaptureAudioQualityCardState {
    /** 无任务、无卡片。 */
    object Hidden : CaptureAudioQualityCardState()

    /** 后台读取 / 分析中（不阻塞界面，不弹卡）。 */
    data class Analyzing(
        val request: CaptureAudioQualityRequest,
        val token: Long
    ) : CaptureAudioQualityCardState()

    /** 分析完成，显示非阻塞结果卡（是否需要展示由 [CaptureAudioQualityAssessment.shouldShowCard] 决定）。 */
    data class Result(
        val request: CaptureAudioQualityRequest,
        val token: Long,
        val assessment: CaptureAudioQualityAssessment
    ) : CaptureAudioQualityCardState()
}

enum class CaptureAudioQualityAction {
    /** 试听素材原声（只播放，不改动任何数据）。 */
    AUDITION,
    /** 保留原片并收起卡片。 */
    KEEP,
    /** 收起卡片并引导重新拍摄；原片保留，不自动删除 / 替换。 */
    RETAKE,
    /** 跳过本次提示，不改变素材。 */
    SKIP,
    /** 用户声明「这是静音空镜」：把静音/低电平/无轨重解释为静音意图。 */
    MARK_SILENCE_INTENT
}

data class CaptureAudioQualityActionOutcome(
    val action: CaptureAudioQualityAction,
    val request: CaptureAudioQualityRequest?,
    val assessment: CaptureAudioQualityAssessment?,
    val closeCard: Boolean,
    val requestCameraForRetake: Boolean = false,
    val auditionFilePath: String? = null,
    val message: String? = null
)

class CaptureAudioQualityController(
    private val onStateChanged: (CaptureAudioQualityCardState) -> Unit = {}
) {
    var state: CaptureAudioQualityCardState = CaptureAudioQualityCardState.Hidden
        private set

    private var nextToken: Long = 0L
    private val cancelHandles = HashMap<Long, () -> Unit>()
    private val cancelRecords = ArrayList<CaptureAudioQualityCancelRecord>()

    /** 已发生的取消记录（按时间顺序；用于单测断言与诊断）。 */
    val cancelHistory: List<CaptureAudioQualityCancelRecord> get() = cancelRecords.toList()

    val lastCancel: CaptureAudioQualityCancelRecord? get() = cancelRecords.lastOrNull()

    /**
     * 开始一次新的收音检查任务。若已有分析在运行，会先终止旧任务（原因 [CaptureAudioQualityCancelReason.NEW_TASK]）；
     * 旧结果卡也会被新任务替换。返回本次任务的 token。
     */
    @Synchronized
    fun begin(request: CaptureAudioQualityRequest): Long {
        val current = state
        if (current is CaptureAudioQualityCardState.Analyzing) {
            cancelToken(current.token, CaptureAudioQualityCancelReason.NEW_TASK)
        }
        nextToken += 1
        val token = nextToken
        updateState(CaptureAudioQualityCardState.Analyzing(request, token))
        return token
    }

    /**
     * 把后台 Job 的取消句柄绑定到 token。
     * 若 token 已过期 / 已被取消，立即执行 [cancel] 并返回 false，避免旧任务继续占用解码器。
     */
    @Synchronized
    fun attachCancel(token: Long, cancel: () -> Unit): Boolean {
        val current = state
        if (current is CaptureAudioQualityCardState.Analyzing && current.token == token) {
            cancelHandles[token] = cancel
            return true
        }
        runCatching { cancel() }
        return false
    }

    /** 只有当前有效 token 的结果会被接受；被替换 / 取消 / 切项目的旧结果返回 false 并被丢弃。 */
    @Synchronized
    fun complete(token: Long, assessment: CaptureAudioQualityAssessment): Boolean {
        val current = state as? CaptureAudioQualityCardState.Analyzing ?: return false
        if (current.token != token) return false
        cancelHandles.remove(token)
        updateState(CaptureAudioQualityCardState.Result(current.request, token, assessment))
        return true
    }

    /** 后台任务异常结束时的统一入口：转为「解析失败」提示，不判定素材有问题。 */
    @Synchronized
    fun fail(token: Long, reason: String): Boolean {
        val current = state as? CaptureAudioQualityCardState.Analyzing ?: return false
        if (current.token != token) return false
        cancelHandles.remove(token)
        val assessment = CaptureAudioQualityAnalyzer.evaluateReadFailure(reason, current.request.silenceIntent)
        updateState(CaptureAudioQualityCardState.Result(current.request, token, assessment))
        return true
    }

    /**
     * 终止当前任务并收起卡片。返回操作前是否存在可见状态（分析中或结果卡）。
     * 取消会触发已绑定的后台取消句柄，并作废 token。
     */
    @Synchronized
    fun cancel(reason: CaptureAudioQualityCancelReason = CaptureAudioQualityCancelReason.USER_CANCELLED): Boolean {
        val current = state
        if (current is CaptureAudioQualityCardState.Hidden) return false
        if (current is CaptureAudioQualityCardState.Analyzing) {
            cancelToken(current.token, reason)
        }
        updateState(CaptureAudioQualityCardState.Hidden)
        return true
    }

    /**
     * 项目切换 / 打开项目：旧项目的分析立即终止、旧结果卡收起；同一项目内保持不变。
     * 返回是否有状态被清除。
     */
    @Synchronized
    fun onProjectChanged(projectId: Long?): Boolean {
        return when (val current = state) {
            is CaptureAudioQualityCardState.Analyzing -> {
                if (current.request.projectId == projectId) return false
                cancelToken(current.token, CaptureAudioQualityCancelReason.PROJECT_SWITCH)
                updateState(CaptureAudioQualityCardState.Hidden)
                true
            }
            is CaptureAudioQualityCardState.Result -> {
                if (current.request.projectId == projectId) return false
                updateState(CaptureAudioQualityCardState.Hidden)
                true
            }
            CaptureAudioQualityCardState.Hidden -> false
        }
    }

    /** 片段被删除 / 移入回收站：若正分析或正显示该片段，立即终止并收起。 */
    @Synchronized
    fun onClipDeleted(clipId: Long): Boolean {
        return when (val current = state) {
            is CaptureAudioQualityCardState.Analyzing -> {
                if (current.request.clipId != clipId) return false
                cancelToken(current.token, CaptureAudioQualityCancelReason.CLIP_DELETED)
                updateState(CaptureAudioQualityCardState.Hidden)
                true
            }
            is CaptureAudioQualityCardState.Result -> {
                if (current.request.clipId != clipId) return false
                updateState(CaptureAudioQualityCardState.Hidden)
                true
            }
            CaptureAudioQualityCardState.Hidden -> false
        }
    }

    /**
     * 结果卡上的用户动作。仅当当前存在结果卡且（可选）clipId / projectId 匹配时生效。
     * - 试听：不改变状态，只返回素材路径；
     * - 保留 / 跳过 / 重拍：收起卡片；重拍只返回「请重新拍摄」意图，原片保留；
     * - 按空镜保留：在不重新读取 PCM 的前提下把静音/低电平/无轨重解释为静音意图，削波仍保留提示；
     * - 其他情况返回 null，不产生任何副作用。
     */
    @Synchronized
    fun userAction(
        action: CaptureAudioQualityAction,
        clipId: Long? = null,
        projectId: Long? = null
    ): CaptureAudioQualityActionOutcome? {
        val current = state as? CaptureAudioQualityCardState.Result ?: return null
        if (clipId != null && current.request.clipId != clipId) return null
        if (projectId != null && current.request.projectId != projectId) return null
        return when (action) {
            CaptureAudioQualityAction.AUDITION -> CaptureAudioQualityActionOutcome(
                action = action,
                request = current.request,
                assessment = current.assessment,
                closeCard = false,
                auditionFilePath = current.request.filePath
            )
            CaptureAudioQualityAction.KEEP -> {
                updateState(CaptureAudioQualityCardState.Hidden)
                CaptureAudioQualityActionOutcome(
                    action = action,
                    request = current.request,
                    assessment = current.assessment,
                    closeCard = true,
                    message = "已保留原片。"
                )
            }
            CaptureAudioQualityAction.SKIP -> {
                updateState(CaptureAudioQualityCardState.Hidden)
                CaptureAudioQualityActionOutcome(
                    action = action,
                    request = current.request,
                    assessment = current.assessment,
                    closeCard = true
                )
            }
            CaptureAudioQualityAction.RETAKE -> {
                updateState(CaptureAudioQualityCardState.Hidden)
                CaptureAudioQualityActionOutcome(
                    action = action,
                    request = current.request,
                    assessment = current.assessment,
                    closeCard = true,
                    requestCameraForRetake = true,
                    message = "已保留原片，可重新拍摄；不会自动删除或替换原素材。"
                )
            }
            CaptureAudioQualityAction.MARK_SILENCE_INTENT -> {
                if (!current.assessment.canMarkSilenceIntent) return null
                val updated = CaptureAudioQualityAnalyzer.reinterpretAsSilenceIntent(current.assessment)
                val updatedRequest = current.request.copy(silenceIntent = true)
                updateState(CaptureAudioQualityCardState.Result(updatedRequest, current.token, updated))
                CaptureAudioQualityActionOutcome(
                    action = action,
                    request = updatedRequest,
                    assessment = updated,
                    closeCard = false,
                    message = updated.headline
                )
            }
        }
    }

    private fun cancelToken(token: Long, reason: CaptureAudioQualityCancelReason) {
        val current = state as? CaptureAudioQualityCardState.Analyzing
        if (current != null && current.token == token) {
            cancelRecords += CaptureAudioQualityCancelRecord(
                token = token,
                clipId = current.request.clipId,
                projectId = current.request.projectId,
                reason = reason
            )
        }
        val handle = cancelHandles.remove(token)
        runCatching { handle?.invoke() }
    }

    private fun updateState(next: CaptureAudioQualityCardState) {
        state = next
        runCatching { onStateChanged(next) }
    }
}
