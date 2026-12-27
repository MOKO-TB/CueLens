package com.cuelens.app.camera

/**
 * 取景器「纯净模式」纯逻辑（任务卡 03，纯 Kotlin，可 JVM 单测）。
 *
 * 规则：
 * - 开启后收起构图引导：九宫格 / 水平仪、取景教练箭头与引导条、参考线稿、社媒安全框、幽灵叠影与提词器；
 * - 录制状态（顶部「录制 mm:ss」/ 纯净栏记录）、停止按钮（底部快门，始终在取景器外固定显示）与
 *   重要错误（`cameraHudNote`，例如「录制失败 (code=...)」「无法开始录制」「请先选择项目后再录制」）始终可见；
 * - 纯净模式可一键退出（顶部常显「退出纯净模式」按钮，系统返回键先退出纯净模式再离开取景页），状态写入既有
 *   `cuelens_settings`（键 [PREF_KEY_CLEAN_VIEWFINDER]），随「全部本地数据清除」一并清除。
 */
object ViewfinderCleanModeLogic {

    const val PREF_KEY_CLEAN_VIEWFINDER = "camera_clean_viewfinder"
    const val ENTER_LABEL = "纯净取景"
    const val EXIT_LABEL = "退出纯净模式"
    const val CLEAN_BADGE = "纯净模式"

    fun guidesVisible(cleanMode: Boolean, guideEnabled: Boolean): Boolean = guideEnabled && !cleanMode

    fun gridVisible(cleanMode: Boolean, showGridAndLevel: Boolean): Boolean = showGridAndLevel && !cleanMode

    fun framingCoachVisible(cleanMode: Boolean, showFramingCoach: Boolean): Boolean = showFramingCoach && !cleanMode

    fun overlayVisible(cleanMode: Boolean, overlayEnabled: Boolean): Boolean = overlayEnabled && !cleanMode

    fun toolsToggleState(cleanMode: Boolean): String = if (cleanMode) "已开启 · 点按退出" else "已关闭 · 仅保留录制与错误提示"

    /** 纯净模式下取景提示只保留：重要错误 > 正在保存补拍 > 补拍稳定秒数达成；普通引导 / 建议一律隐藏。 */
    fun cleanModeCaption(
        note: String?,
        isSavingGuidedClip: Boolean,
        isRecording: Boolean,
        stableTargetMs: Long?,
        stableTakeMs: Long
    ): String? = when {
        !note.isNullOrBlank() -> note
        isSavingGuidedClip -> "正在保存补拍…"
        isRecording && stableTargetMs != null && stableTakeMs >= stableTargetMs ->
            "已拍到 ${stableTargetMs / 1000} 秒稳定画面"
        else -> null
    }

    /** 纯净模式顶部栏标题：录制中始终展示录制状态。 */
    fun cleanBarTitle(elapsedSeconds: Int?, formattedElapsed: String): String =
        if (elapsedSeconds != null) "$CLEAN_BADGE · 录制 $formattedElapsed" else CLEAN_BADGE

    fun formatElapsed(elapsedSeconds: Int): String {
        val safe = elapsedSeconds.coerceAtLeast(0)
        return String.format(java.util.Locale.ROOT, "%02d:%02d", safe / 60, safe % 60)
    }

    /** 进入 / 退出取景页时是否保留上次的纯净模式偏好。 */
    fun restorePersisted(saved: Boolean): Boolean = saved
}
