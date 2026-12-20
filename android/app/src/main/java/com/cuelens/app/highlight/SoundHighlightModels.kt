package com.cuelens.app.highlight

/**
 * 端侧声音高光事件类型（启发式标签）。
 *
 * 说明：所有类型均由纯 Kotlin 规则 DSP 特征（能量包络、频谱平坦度、过零率、周期性脉冲、谐波自相关、
 * 频带能量与频谱峰值集中度）推导，用于给剪辑时间线提供可解释的声音高光参考；
 * 不是 AI 声音事件分类模型，不输出「准确率」，置信度为规则匹配得分（0..1）。
 */
enum class SoundEventType(
    val displayName: String,
    /** 片段卡 / 时间线轨上的短标签。 */
    val shortLabel: String,
    /** 一句话解释该类声音的启发式判据。 */
    val heuristicHint: String
) {
    LAUGHTER("笑声", "笑", "脉冲式笑腔：3–9Hz 能量脉冲 + 谐波自相关 + 带呼吸噪声的频谱"),
    APPLAUSE("掌声", "掌", "周期拍手：3.2–12.5Hz 密集宽频脉冲 + 高平坦度 + 高过零率"),
    CHEER("欢呼", "呼", "持续人群声：高能量持续 + 多声部谐波 + 中高频宽频成分"),
    CLINK("碰杯/碗筷", "响", "高频共鸣短响：能量突升 + 频谱峰值集中 + 快速衰减（可连续多响）"),
    AMBIENCE_SHIFT("环境突变", "变", "背景噪声底骤升或骤降（持续 ≥0.8s，非语音、非掌声）"),
    OTHER("其他高光", "记", "手动打点的其他声音高光（不参与自动识别）");

    val isAutoDetectable: Boolean get() = this != OTHER

    companion object {
        fun fromNameSafe(raw: String?): SoundEventType =
            entries.firstOrNull { it.name == raw } ?: OTHER
    }
}

/** 高光点来源：端侧自动识别（启发式规则）或用户手动打点。 */
enum class SoundEventSource(val displayName: String) {
    AUTO("自动·启发式"),
    MANUAL("手动");

    companion object {
        fun fromNameSafe(raw: String?): SoundEventSource =
            entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

/**
 * 单个声音高光点（时间相对片段原片时间轴，单位毫秒，与 clip.trimStartMs / trimEndMs 同一口径）。
 *
 * @param confidence 规则匹配得分 0..1（启发式把握度，非准确率 / 非概率）；手动打点固定为 1。
 * @param tags 可解释短标签（如「周期拍手」「约 8.1Hz×18」）。
 * @param evidence 可解释依据全文（特征数值摘要，供界面与说明展示）。
 * @param note 用户备注（手动打点可填）。
 */
data class SoundHighlightEvent(
    val id: String,
    val type: SoundEventType,
    val startMs: Long,
    val endMs: Long,
    val confidence: Float,
    val source: SoundEventSource = SoundEventSource.AUTO,
    val tags: List<String> = emptyList(),
    val evidence: String = "",
    val note: String = ""
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    val midpointMs: Long get() = startMs + durationMs / 2L
    val isAuto: Boolean get() = source == SoundEventSource.AUTO
    val isManual: Boolean get() = source == SoundEventSource.MANUAL

    /** 一行可读标签：「笑声 · 0:01.2–0:02.6（自动·启发式 0.86）」。 */
    fun displayLine(): String {
        val score = if (isManual) "手动" else String.format(java.util.Locale.US, "%.2f", confidence)
        return "${type.displayName} · ${formatEventTime(startMs)}–${formatEventTime(endMs)}（${source.displayName} $score）"
    }
}

/** 单段片段的端侧声音高光解码状态（持久化于 ClipEntity.audioHighlightsJson）。 */
data class ClipSoundHighlightState(
    val events: List<SoundHighlightEvent> = emptyList(),
    val engineLabel: String = "",
    val analyzedAtMs: Long = 0L,
    /** 是否已执行过端侧分析（未分析过或音轨不可解码时为 false）。 */
    val isAnalyzed: Boolean = false,
    /** 是否成功解码到音轨；false 表示无音轨 / 解码失败，此时仅保留手动打点。 */
    val audioAvailable: Boolean = true
) {
    val autoEvents: List<SoundHighlightEvent> get() = events.filter { it.isAuto }
    val manualEvents: List<SoundHighlightEvent> get() = events.filter { it.isManual }
    val isEmpty: Boolean get() = events.isEmpty()
}

/** 映射到成片全局时间线的高光点（供 NleTimelineEditor 高光轨与列表跳转使用）。 */
data class TimelineSoundHighlight(
    /** 当前时间线启用片段中的 1-based 序号。 */
    val clipIndex: Int,
    val clipId: Long,
    val event: SoundHighlightEvent,
    /** 换算到成片全局时间（考虑裁剪与倍速）；片段裁剪范围外的事件取最近的边界。 */
    val globalStartMs: Long,
    val globalEndMs: Long,
    /** 事件是否与当前片段裁剪窗口有交集（false 表示完全落在裁剪范围外，不在时间线上绘制标记）。 */
    val withinTrim: Boolean
) {
    val key: String get() = "${clipId}:${event.id}"
}

/** 引擎名称与诚实标注常量（界面、说明与 AI 提示词共用）。 */
object SoundHighlightEngineInfo {
    const val DISPLAY_NAME = "端侧声音高光打点"
    const val SHORT_NAME = "端侧声音启发式"
    const val ENGINE_LABEL = "端侧声音启发式（DSP 规则·非 AI 模型）"
    const val NO_AUDIO_ENGINE_LABEL = "未检测到可解码音轨"
    const val SCORE_NOTE = "规则分仅表示特征匹配强度，不代表准确率"
    const val ALGORITHM_NOTE =
        "纯 Kotlin 规则 DSP（能量包络、频谱平坦度、过零率、周期性脉冲、谐波自相关、频带能量、频谱峰值集中度），" +
            "不含 AI / 神经网络模型，离线运行，不上传任何音频；结果为端侧声音启发式估计，可能误判或漏检，可手动增删。"

    /** 离线可用模型 / 依赖探测结论（随说明文档一并披露，避免「假称使用了 AI 模型」）。 */
    const val MODEL_PROBE_NOTE =
        "离线探测结论：工程内仅内置 Sherpa-ONNX 2.0.4（Apache-2.0）与 Paraformer-zh-small INT8 语音识别模型（Apache-2.0，仅语音转写，不含声音事件标签）；" +
            "离线 Gradle 缓存无 TFLite Runtime / ONNX Runtime 音频事件模型（如 YAMNet / AST / PANNs）权重，故本次不引入任何新模型或联网依赖，采用纯 Kotlin DSP 启发式并如实标注。"

    val ORDERED_TYPES: List<SoundEventType> = listOf(
        SoundEventType.LAUGHTER,
        SoundEventType.APPLAUSE,
        SoundEventType.CHEER,
        SoundEventType.CLINK,
        SoundEventType.AMBIENCE_SHIFT,
        SoundEventType.OTHER
    )
}

/** 「mm:ss.s」或「h:mm:ss.s」片段内时间格式（10ms 精度足够展示高光点）。 */
fun formatEventTime(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val tenths = (safe + 50L) / 100L
    val totalSec = tenths / 10L
    val tenth = tenths % 10L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(java.util.Locale.US, "%d:%02d:%02d.%d", h, m, s, tenth)
    } else {
        String.format(java.util.Locale.US, "%d:%02d.%d", m, s, tenth)
    }
}
