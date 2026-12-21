package com.cuelens.app.director

/**
 * 当前音频输出路由分类。仅当检测到蓝牙/有线耳机时才允许私密耳语播报。
 */
enum class AudioOutputRoute(
    val label: String,
    val isPrivateEarbud: Boolean
) {
    BLUETOOTH_EARBUD("蓝牙耳机", true),
    WIRED_HEADSET("有线耳机", true),
    SPEAKER("外放扬声器", false),
    UNKNOWN("未检测到耳机", false)
}

/**
 * 根据实时防抖与画面运动推断的拍摄姿态，决定耳语冷却节奏。
 */
enum class ShootingPosture(
    val label: String,
    val cooldownMs: Long
) {
    STEADY("稳定手持", 6_500L),
    WALKING("边走边拍", 12_000L)
}

/**
 * 耳机线控 / 音量键盲操动作。
 */
enum class EarbudBlindAction(val label: String) {
    TOGGLE_RECORDING("启停录制"),
    MARK_HIGHLIGHT("标记高光"),
    LOCK_NEXT_SLOT("锁定下一槽位"),
    SPEAK_NEXT_GAP("播报下一缺口")
}

data class WhisperDecision(
    val shouldSpeak: Boolean,
    val text: String = "",
    val reason: String
)

data class EarbudDirectorState(
    val enabled: Boolean = false,
    val blindControlEnabled: Boolean = false,
    val route: AudioOutputRoute = AudioOutputRoute.UNKNOWN,
    val posture: ShootingPosture = ShootingPosture.STEADY,
    val lastWhisperText: String = "",
    val lastBlockedReason: String = "",
    val lastBlindActionLabel: String = "",
    val ttsReady: Boolean = false
)
