package com.cuelens.app.command

/**
 * 语音口令的麦克风仲裁结果（纯 Kotlin 状态，可直接 JVM 单测）。
 *
 * 取景页同时存在三类麦克风使用者，按优先级仲裁，任何时刻只让“当前允许的一方”采集：
 * 1) 「说场记」（[PAUSED_VOICE_NOTE]）：优先级最高。开始前先停止口令采集并释放 AudioRecord，
 *    说完（结果 / 出错）后自动按原模式恢复；期间口令完全暂停。
 * 2) 录像（[PAUSED_RECORDING_SWITCH] / [LISTENING_SHARED] / [PAUSED_RECORDING_UNSUPPORTED]）：
 *    - 按下录像到收到 CameraX Start 事件之间、以及停止录像到 Finalize 之间短暂暂停
 *      （[PAUSED_RECORDING_SWITCH]），调用方在起录 / 停录前先同步释放口令 AudioRecord，
 *      保证录像音频链路初始化时不受干扰；
 *    - 录像稳定进行中进入 [LISTENING_SHARED]：与 CameraX 录像同进程同 UID 共享麦克风，
 *      使用独立 16kHz 单声道低采样率短窗采集，不改动录像音源 / 采样率 / 编码 / 音频焦点；
 *    - 若本机 ROM 不支持同应用双路采集（AudioRecord 初始化或读取失败）→
 *      [PAUSED_RECORDING_UNSUPPORTED]，口令自动暂停并如实提示，录像不受影响，录像结束后自动恢复。
 * 3) 待机取景（[LISTENING_STANDBY]）：口令独占麦克风做 16kHz 短窗采集。
 *
 * 其余情况：开关关闭 [OFF_DISABLED]、页面不在前台 [INACTIVE]、无麦克风权限 [NO_PERMISSION]、
 * 端侧离线模型未就绪 [MODEL_NOT_READY]，均不占用麦克风。
 */
enum class VoiceCommandMicMode(val displayName: String) {
    OFF_DISABLED("已关闭"),
    INACTIVE("页面不在前台"),
    NO_PERMISSION("缺少麦克风权限"),
    MODEL_NOT_READY("端侧离线模型未就绪"),
    PAUSED_VOICE_NOTE("说场记中·口令暂停"),
    PAUSED_RECORDING_SWITCH("录像切换中·口令短暂暂停"),
    PAUSED_RECORDING_UNSUPPORTED("录像中·本机不支持共享麦克风，口令已暂停"),
    LISTENING_STANDBY("待机监听中"),
    LISTENING_SHARED("录像中·同应用共享麦克风监听");

    /** 是否应当采集麦克风。 */
    val isListening: Boolean
        get() = this == LISTENING_STANDBY || this == LISTENING_SHARED

    /** 映射到监听器采集模式；不监听时为 null。 */
    fun toCaptureMode(): VoiceCommandCaptureMode? = when (this) {
        LISTENING_STANDBY -> VoiceCommandCaptureMode.STANDBY
        LISTENING_SHARED -> VoiceCommandCaptureMode.SHARED_RECORDING
        else -> null
    }

    /** 简短的状态说明，供 HUD 状态胶囊展示（如实说明当前为何监听 / 暂停）。 */
    val shortStatus: String
        get() = when (this) {
            OFF_DISABLED -> "已关闭，点按开启"
            INACTIVE -> "后台已暂停"
            NO_PERMISSION -> "缺少麦克风权限"
            MODEL_NOT_READY -> "离线模型未就绪"
            PAUSED_VOICE_NOTE -> "说场记中，口令已暂停"
            PAUSED_RECORDING_SWITCH -> "录像切换中，短暂暂停"
            PAUSED_RECORDING_UNSUPPORTED -> "本机不支持录像共享，已暂停"
            LISTENING_STANDBY -> "监听中·端侧离线"
            LISTENING_SHARED -> "录像监听中·共享麦克风"
        }
}

/** 监听器实际采集模式。 */
enum class VoiceCommandCaptureMode(val displayName: String) {
    STANDBY("待机独占麦克风"),
    SHARED_RECORDING("录像中·同应用共享麦克风")
}

/** 仲裁输入快照：由取景页根据真实状态组装。 */
data class VoiceCommandMicInputs(
    val switchEnabled: Boolean,
    val lifecycleStarted: Boolean,
    val hasAudioPermission: Boolean,
    val modelReady: Boolean,
    /** 录像已收到 CameraX Start 事件且尚未停止。 */
    val recordingActive: Boolean,
    /** 录像启动中（已按快门未收到 Start）或停止收尾中（已按停止未收到 Finalize）。 */
    val recordingPending: Boolean,
    val voiceNoteListening: Boolean,
    /** 本机录像时同应用共享麦克风是否可用；共享采集失败后置 false，录像结束自动恢复待机监听。 */
    val sharedCaptureSupported: Boolean
)

/** 纯函数仲裁策略：给定输入快照返回唯一麦克风模式。 */
object VoiceCommandMicPolicy {
    fun resolve(inputs: VoiceCommandMicInputs): VoiceCommandMicMode {
        if (!inputs.switchEnabled) return VoiceCommandMicMode.OFF_DISABLED
        if (!inputs.lifecycleStarted) return VoiceCommandMicMode.INACTIVE
        if (!inputs.hasAudioPermission) return VoiceCommandMicMode.NO_PERMISSION
        if (inputs.voiceNoteListening) return VoiceCommandMicMode.PAUSED_VOICE_NOTE
        if (inputs.recordingPending) return VoiceCommandMicMode.PAUSED_RECORDING_SWITCH
        if (inputs.recordingActive) {
            if (!inputs.sharedCaptureSupported) return VoiceCommandMicMode.PAUSED_RECORDING_UNSUPPORTED
            if (!inputs.modelReady) return VoiceCommandMicMode.MODEL_NOT_READY
            return VoiceCommandMicMode.LISTENING_SHARED
        }
        if (!inputs.modelReady) return VoiceCommandMicMode.MODEL_NOT_READY
        return VoiceCommandMicMode.LISTENING_STANDBY
    }
}
