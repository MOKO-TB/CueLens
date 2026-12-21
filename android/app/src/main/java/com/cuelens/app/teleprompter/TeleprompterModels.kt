package com.cuelens.app.teleprompter

/**
 * 提词器显示位置。贴近镜头有助于保持自然眼神接触。
 */
enum class TeleprompterPlacement(val label: String) {
    EYE_LINE_TOP("贴近镜头"),
    FLOATING_COMPACT("紧凑悬浮")
}

/**
 * 语速自适应跟读状态。
 */
enum class TeleprompterPaceState(val label: String) {
    READY("待命"),
    SPEAKING("跟随播报"),
    PAUSED("停顿暂停"),
    FINISHED("已播完")
}

data class TeleprompterLine(
    val index: Int,
    val text: String,
    val estimatedDurationMs: Long
)

data class TeleprompterState(
    val lines: List<TeleprompterLine> = emptyList(),
    val activeIndex: Int = 0,
    val lineProgress: Float = 0f,
    val paceState: TeleprompterPaceState = TeleprompterPaceState.READY,
    val adaptiveEnabled: Boolean = true,
    val placement: TeleprompterPlacement = TeleprompterPlacement.EYE_LINE_TOP,
    val charsPerSecond: Float = 4.2f,
    val usingSteadyFallback: Boolean = false,
    val fallbackReason: String = ""
) {
    val activeLine: TeleprompterLine?
        get() = lines.getOrNull(activeIndex)

    val nextLine: TeleprompterLine?
        get() = lines.getOrNull(activeIndex + 1)
}
