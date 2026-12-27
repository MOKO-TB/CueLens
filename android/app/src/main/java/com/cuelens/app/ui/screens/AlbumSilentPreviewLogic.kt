package com.cuelens.app.ui.screens

/** 相册无声预览状态：按住预览（timed=false）与无障碍替代操作触发的 3 秒定时预览（timed=true）。 */
data class AlbumSilentPreviewState(
    val clipId: Long? = null,
    val timed: Boolean = false
) {
    val active: Boolean get() = clipId != null
}

/**
 * 相册缩略图长按无声预览纯逻辑（任务卡 03，纯 Kotlin，可 JVM 单测）。
 *
 * - 长按缩略图：按下达到长按阈值后进入无声预览，松开 / 取消立即停止（[onHoldStart] / [onHoldEnd]）；
 * - 轻点仍打开素材详情（由界面层处理，预览状态不改变详情数据）；
 * - 无障碍替代操作：缩略图暴露自定义无障碍操作「无声预览 3 秒」，定时自动停止（[onAccessibilityPreview] /
 *   [onTimedExpired]），不需要持续按住；
 * - 按住另一条缩略图直接切换预览目标；定时预览期间松开别处不会误停当前定时预览。
 */
object AlbumSilentPreviewLogic {

    const val A11Y_DURATION_MS: Long = 3000L
    /** 缩略图较窄（约 100dp）：状态条配静音图标显示短文案「松开停止」，读屏说明补全「正在无声预览，松开停止」。 */
    const val HOLD_LABEL: String = "松开停止"
    const val HOLD_A11Y_LABEL: String = "正在无声预览，松开停止"
    const val TIMED_LABEL: String = "无声预览 3 秒"
    const val A11Y_ACTION_LABEL: String = "无声预览 3 秒"

    fun badgeLabel(state: AlbumSilentPreviewState): String = if (state.timed) TIMED_LABEL else HOLD_LABEL

    fun badgeAccessibilityLabel(state: AlbumSilentPreviewState): String =
        if (state.timed) "正在无声预览，3 秒后自动停止" else HOLD_A11Y_LABEL

    fun isPreviewing(state: AlbumSilentPreviewState, clipId: Long): Boolean = state.clipId == clipId && state.active

    fun onHoldStart(previous: AlbumSilentPreviewState, clipId: Long): AlbumSilentPreviewState =
        AlbumSilentPreviewState(clipId = clipId, timed = false)

    /** 松开 / 取消按住：只停止本次按住预览；若同一素材正在定时预览则保留。 */
    fun onHoldEnd(previous: AlbumSilentPreviewState, clipId: Long): AlbumSilentPreviewState =
        if (previous.clipId == clipId && !previous.timed) AlbumSilentPreviewState() else previous

    fun onAccessibilityPreview(previous: AlbumSilentPreviewState, clipId: Long): AlbumSilentPreviewState =
        AlbumSilentPreviewState(clipId = clipId, timed = true)

    /** 定时预览到期：仅当仍是同一条定时预览时停止。 */
    fun onTimedExpired(previous: AlbumSilentPreviewState, clipId: Long): AlbumSilentPreviewState =
        if (previous.clipId == clipId && previous.timed) AlbumSilentPreviewState() else previous

    /** 返回键 / 打开详情：停止任何预览。 */
    fun stop(previous: AlbumSilentPreviewState): AlbumSilentPreviewState = AlbumSilentPreviewState()

    /** 只有本地存在且为视频容器格式的文件才启动 ExoPlayer 无声预览（照片 / 缺失文件仍保留缩略图与详情）。 */
    fun canSilentlyPreview(fileExists: Boolean, fileName: String): Boolean {
        if (!fileExists) return false
        val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        return ext in setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp", "ts")
    }

    fun accessibilityDescription(label: String, canPreview: Boolean): String =
        if (canPreview) {
            "$label，点按查看详情，长按可无声预览；读屏用户可使用自定义操作「$A11Y_ACTION_LABEL」"
        } else {
            "$label，点按查看详情"
        }
}
