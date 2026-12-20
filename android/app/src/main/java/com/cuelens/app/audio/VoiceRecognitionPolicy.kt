package com.cuelens.app.audio

/** 语音场记识别来源，UI 必须明确展示，避免把端侧结果误认为系统或云端结果。 */
enum class VoiceRecognitionEngine(val displayName: String) {
    SYSTEM("系统识别"),
    EDGE_OFFLINE("端侧离线")
}

/** 纯 Kotlin 回退策略：系统不可用、报错、超时或空结果时，仅回退一次端侧离线识别。 */
object VoiceRecognitionPolicy {
    data class Decision(
        val useEdgeOffline: Boolean,
        val engine: VoiceRecognitionEngine,
        val reason: String
    )

    fun decide(
        systemAvailable: Boolean,
        systemText: String? = null,
        systemError: Int? = null,
        timedOut: Boolean = false
    ): Decision = when {
        !systemAvailable -> edge("系统识别不可用")
        systemError != null -> edge("系统识别失败（$systemError）")
        timedOut -> edge("系统识别超时")
        systemText.isNullOrBlank() -> edge("系统识别无结果")
        else -> Decision(
            useEdgeOffline = false,
            engine = VoiceRecognitionEngine.SYSTEM,
            reason = "系统识别完成"
        )
    }

    private fun edge(reason: String) = Decision(
        useEdgeOffline = true,
        engine = VoiceRecognitionEngine.EDGE_OFFLINE,
        reason = reason
    )
}
