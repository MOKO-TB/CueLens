package com.cuelens.app.sync

import org.json.JSONObject

/**
 * 双机实时「无线导演监视器」遥控指令类型。
 */
enum class DirectorCommandType(val label: String) {
    TOGGLE_RECORD("启停录制"),
    MARK_HIGHLIGHT("同步打高光"),
    NEXT_SLOT("下一槽位"),
    WHISPER_CUE("导演提示");

    companion object {
        fun fromNameSafe(raw: String?): DirectorCommandType =
            entries.firstOrNull { it.name == raw } ?: WHISPER_CUE
    }
}

/**
 * 机位端对外广播的实时遥测快照（仅含状态元数据，不含原始视频文件）。
 */
data class DirectorCameraStatus(
    val deviceName: String = "",
    val projectTitle: String = "",
    val isRecording: Boolean = false,
    val recordingElapsedSec: Int = 0,
    val activeSlotTitle: String = "",
    val sharpnessScore: Int = 0,
    val exposureScore: Int = 0,
    val stabilityScore: Int = 0,
    val shotType: String = "MEDIUM",
    val contextPhaseLabel: String = "",
    val serverTimeMs: Long = System.currentTimeMillis(),
    val highlightCount: Int = 0
) {
    fun toJsonString(): String = JSONObject()
        .put("deviceName", deviceName)
        .put("projectTitle", projectTitle)
        .put("isRecording", isRecording)
        .put("recordingElapsedSec", recordingElapsedSec)
        .put("activeSlotTitle", activeSlotTitle)
        .put("sharpnessScore", sharpnessScore)
        .put("exposureScore", exposureScore)
        .put("stabilityScore", stabilityScore)
        .put("shotType", shotType)
        .put("contextPhaseLabel", contextPhaseLabel)
        .put("serverTimeMs", serverTimeMs)
        .put("highlightCount", highlightCount)
        .toString()

    companion object {
        fun fromJsonString(raw: String): DirectorCameraStatus {
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
            return DirectorCameraStatus(
                deviceName = o.optString("deviceName", "机位"),
                projectTitle = o.optString("projectTitle", ""),
                isRecording = o.optBoolean("isRecording", false),
                recordingElapsedSec = o.optInt("recordingElapsedSec", 0),
                activeSlotTitle = o.optString("activeSlotTitle", ""),
                sharpnessScore = o.optInt("sharpnessScore", 0),
                exposureScore = o.optInt("exposureScore", 0),
                stabilityScore = o.optInt("stabilityScore", 0),
                shotType = o.optString("shotType", "MEDIUM"),
                contextPhaseLabel = o.optString("contextPhaseLabel", ""),
                serverTimeMs = o.optLong("serverTimeMs", 0L),
                highlightCount = o.optInt("highlightCount", 0)
            )
        }
    }
}

/**
 * 导演监看端发出的遥控指令。
 */
data class DirectorCommand(
    val type: DirectorCommandType,
    val payload: String = "",
    val issuedAtMs: Long = System.currentTimeMillis(),
    val senderName: String = "导演端"
) {
    fun toJsonString(): String = JSONObject()
        .put("type", type.name)
        .put("payload", payload)
        .put("issuedAtMs", issuedAtMs)
        .put("senderName", senderName)
        .toString()

    companion object {
        fun fromJsonString(raw: String): DirectorCommand {
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
            return DirectorCommand(
                type = DirectorCommandType.fromNameSafe(o.optString("type", "WHISPER_CUE")),
                payload = o.optString("payload", ""),
                issuedAtMs = o.optLong("issuedAtMs", System.currentTimeMillis()),
                senderName = o.optString("senderName", "导演端")
            )
        }
    }
}

/**
 * 机位端对遥控指令的确认回执。
 */
data class DirectorCommandAck(
    val accepted: Boolean,
    val message: String,
    val serverTimeMs: Long = System.currentTimeMillis()
) {
    fun toJsonString(): String = JSONObject()
        .put("accepted", accepted)
        .put("message", message)
        .put("serverTimeMs", serverTimeMs)
        .toString()

    companion object {
        fun fromJsonString(raw: String): DirectorCommandAck {
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
            return DirectorCommandAck(
                accepted = o.optBoolean("accepted", false),
                message = o.optString("message", ""),
                serverTimeMs = o.optLong("serverTimeMs", 0L)
            )
        }
    }
}

/**
 * 无线导演监视器会话状态（机位端 + 监看端共用状态容器）。
 */
data class DirectorMonitorSessionState(
    val isHosting: Boolean = false,
    val hostAddress: String = "",
    val pairingPin: String = "",
    val lastCommandSummary: String = "",
    val isMonitoring: Boolean = false,
    val targetHost: String = "",
    val targetPort: Int = 0,
    val latestStatus: DirectorCameraStatus? = null,
    val lastWhisperSent: String = "",
    val errorMessage: String = "",
    val syncedHighlights: List<Long> = emptyList()
)
