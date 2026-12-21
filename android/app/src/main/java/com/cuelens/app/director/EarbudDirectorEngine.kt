package com.cuelens.app.director

/**
 * 蓝牙耳机耳语导演与盲操映射引擎（纯 Kotlin 规则引擎，零外部依赖）。
 */
object EarbudDirectorEngine {
    const val KEYCODE_VOLUME_UP = 24
    const val KEYCODE_VOLUME_DOWN = 25
    const val KEYCODE_HEADSETHOOK = 79
    const val KEYCODE_MEDIA_PLAY_PAUSE = 85
    const val KEYCODE_MEDIA_NEXT = 87
    const val KEYCODE_MEDIA_PREVIOUS = 88

    private const val SAME_TEXT_REPEAT_COOLDOWN_MS = 20_000L
    private const val MAX_IDLE_CHARS = 36
    private const val MAX_RECORDING_CHARS = 22

    /**
     * 基于端侧帧稳定度与运动幅度判断当前拍摄姿态。
     */
    fun classifyPosture(stabilityScore: Int, motionScore: Int): ShootingPosture {
        return if (motionScore >= 55 || stabilityScore < 58) {
            ShootingPosture.WALKING
        } else {
            ShootingPosture.STEADY
        }
    }

    /**
     * 耳语播报门禁：强制防社死耳机校验 + 姿态冷却 + 语音场记避让 + 录像精简字数。
     */
    fun decideWhisper(
        message: String,
        route: AudioOutputRoute,
        posture: ShootingPosture,
        enabled: Boolean,
        earbudOnlyGuard: Boolean = true,
        voiceCueActive: Boolean = false,
        isRecording: Boolean = false,
        nowMs: Long,
        lastSpokenAtMs: Long,
        lastSpokenText: String
    ): WhisperDecision {
        val cleaned = message.trim()
        if (!enabled) {
            return WhisperDecision(false, reason = "耳语导演未开启")
        }
        if (cleaned.isEmpty()) {
            return WhisperDecision(false, reason = "提示文本为空")
        }
        if (earbudOnlyGuard && !route.isPrivateEarbud) {
            return WhisperDecision(false, reason = "防外放保护：请先连接蓝牙/有线耳机")
        }
        if (voiceCueActive) {
            return WhisperDecision(false, reason = "语音场记监听中，暂缓耳语")
        }
        val elapsed = nowMs - lastSpokenAtMs
        if (lastSpokenAtMs > 0L && cleaned == lastSpokenText && elapsed < SAME_TEXT_REPEAT_COOLDOWN_MS) {
            return WhisperDecision(false, reason = "相同提示冷却中")
        }
        if (lastSpokenAtMs > 0L && elapsed < posture.cooldownMs) {
            return WhisperDecision(false, reason = "${posture.label}冷却中（${posture.cooldownMs / 1000}s）")
        }
        val limit = if (isRecording) MAX_RECORDING_CHARS else MAX_IDLE_CHARS
        val compact = if (cleaned.length > limit) cleaned.take(limit) else cleaned
        return WhisperDecision(shouldSpeak = true, text = compact, reason = "允许耳语播报")
    }

    /**
     * 映射蓝牙耳机媒体键 / 音量键到拍摄现场盲操动作。
     */
    fun mapBlindKey(keyCode: Int, isRecording: Boolean): EarbudBlindAction? = when (keyCode) {
        KEYCODE_VOLUME_UP -> if (isRecording) EarbudBlindAction.MARK_HIGHLIGHT else EarbudBlindAction.TOGGLE_RECORDING
        KEYCODE_VOLUME_DOWN -> if (isRecording) EarbudBlindAction.TOGGLE_RECORDING else EarbudBlindAction.SPEAK_NEXT_GAP
        KEYCODE_HEADSETHOOK, KEYCODE_MEDIA_PLAY_PAUSE -> EarbudBlindAction.TOGGLE_RECORDING
        KEYCODE_MEDIA_NEXT -> EarbudBlindAction.LOCK_NEXT_SLOT
        KEYCODE_MEDIA_PREVIOUS -> EarbudBlindAction.SPEAK_NEXT_GAP
        else -> null
    }

    /**
     * 生成简明盲操快捷键说明文案。
     */
    fun keyHintSummary(isRecording: Boolean): String = if (isRecording) {
        "音量+ 标高光 · 音量-/播放键 停录 · 下一曲 锁槽"
    } else {
        "音量+/播放键 开拍 · 音量- 听缺口 · 下一曲 锁槽"
    }
}
