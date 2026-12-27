package com.cuelens.app.ui

import com.cuelens.app.audioquality.CaptureAudioQualityAction
import com.cuelens.app.audioquality.CaptureAudioQualityAnalyzer
import com.cuelens.app.audioquality.CaptureAudioQualityCancelReason
import com.cuelens.app.audioquality.CaptureAudioQualityPipeline
import com.cuelens.app.audioquality.CaptureAudioQualityRequest
import com.cuelens.app.audioquality.CaptureAudioQualitySignals
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * P05 收音质量提示 · ViewModel 接线（只读既有拍摄完成回调，不改麦克风 / 口令监听 / 数据库 / 导出）。
 *
 * 时机：录制结束、CameraX Finalize 回调进入 [MainViewModel.saveRecordedClip]，素材入库成功（文件已关闭）后，
 * 在 IO 线程读取有限长度 PCM（前 [CaptureAudioQualityAnalyzer.DEFAULT_MAX_ANALYZED_MS] 毫秒）并分析；
 * 结果只在主线程回到 [captureAudioQualityController]，迟到 / 被取消的旧结果会被 token 作废。
 *
 * 生命周期：
 * - 切项目（selectProject / createAndOpenProject / deleteProject）→ 取消旧分析并收起旧卡；
 * - 片段移入回收站（deleteClip）→ 取消该片段分析并收起卡片；
 * - 新任务（重复回调被仓库幂等拦住；但若同一时刻又发起新检查）→ begin() 会取消旧任务；
 * - ViewModel 清理（onCleared）→ cancel(VIEW_MODEL_CLEARED)。
 *
 * 结果卡动作只改界面状态：试听只播放原文件；保留 / 跳过只收卡；重拍只切到随拍页并提示「原片保留」，
 * 不删片、不自动增益、不上传。所有业务写入都不在本文件发生。
 */

/** 录制完成并入库后调用：在后台读取有限长度 PCM 并分析；调用方保证只在 active project 匹配时调用一次。 */
internal fun MainViewModel.enqueueCaptureAudioQualityCheck(
    projectId: Long,
    clipId: Long,
    filePath: String,
    durationMs: Long,
    voiceNote: String
) {
    // R14：本次录制若刻意未开启麦克风（或定格 / 延时合成无音轨），按静音意图处理，
    // 不把「无音轨 / 静音 / 低电平」当成收音问题提示；削波风险仍保留。
    val deliberateSilent = deliberateSilentCaptureClipIds.remove(clipId)
    if (projectId <= 0L || clipId <= 0L || filePath.isBlank()) return
    if (_activeProjectId.value != projectId) return
    val request = CaptureAudioQualityRequest(
        projectId = projectId,
        clipId = clipId,
        filePath = filePath,
        sourceDurationMs = durationMs.coerceAtLeast(0L),
        silenceIntent = CaptureAudioQualitySignals.hasSilenceIntentHint(voiceNote) || deliberateSilent
    )
    val token = captureAudioQualityController.begin(request)
    val job = viewModelScope.launch(Dispatchers.IO) {
        val self = coroutineContext[Job]
        val assessment = CaptureAudioQualityPipeline.analyze(
            source = captureAudioQualityPcmSource,
            request = request,
            maxAnalyzedMs = CaptureAudioQualityAnalyzer.DEFAULT_MAX_ANALYZED_MS,
            isCancelled = { self?.isActive == false }
        )
        if (assessment == null) return@launch
        withContext(Dispatchers.Main.immediate) {
            captureAudioQualityController.complete(token, assessment)
        }
    }
    captureAudioQualityController.attachCancel(token) { job.cancel() }
}

/** 切项目 / 打开项目时调用：只保留当前项目的结果；旧项目分析终止。 */
internal fun MainViewModel.onCaptureAudioQualityProjectChanged(projectId: Long?) {
    captureAudioQualityController.onProjectChanged(projectId)
}

/** 片段移入回收站 / 删除时调用。 */
internal fun MainViewModel.onCaptureAudioQualityClipDeleted(clipId: Long) {
    captureAudioQualityController.onClipDeleted(clipId)
}

/** 用户或测试显式取消当前收音检查（终止后台读取并收起卡片）。 */
fun MainViewModel.cancelCaptureAudioQualityCheck() {
    captureAudioQualityController.cancel(CaptureAudioQualityCancelReason.USER_CANCELLED)
}

/**
 * 结果卡动作入口：试听由界面播放器处理，其余动作在这里收卡 / 更新提示。
 * 不触碰数据库与文件；重拍仅切到随拍页并保留原片。
 */
fun MainViewModel.onCaptureAudioQualityAction(action: CaptureAudioQualityAction, clipId: Long? = null) {
    val currentProjectId = _activeProjectId.value
    val outcome = captureAudioQualityController.userAction(
        action = action,
        clipId = clipId,
        projectId = currentProjectId
    ) ?: return
    when (action) {
        CaptureAudioQualityAction.RETAKE -> {
            _feedbackMessage.value = outcome.message ?: "已保留原片，可重新拍摄。"
            if (_currentTab.value != CueTab.CAMERA) {
                _currentTab.value = CueTab.CAMERA
            }
        }
        CaptureAudioQualityAction.KEEP -> {
            _feedbackMessage.value = outcome.message ?: "已保留原片。"
        }
        CaptureAudioQualityAction.SKIP -> Unit
        CaptureAudioQualityAction.MARK_SILENCE_INTENT -> Unit
        CaptureAudioQualityAction.AUDITION -> Unit
    }
}

/** ViewModel 销毁时终止后台收音分析。 */
internal fun MainViewModel.cancelCaptureAudioQualityOnCleared() {
    captureAudioQualityController.cancel(CaptureAudioQualityCancelReason.VIEW_MODEL_CLEARED)
}
