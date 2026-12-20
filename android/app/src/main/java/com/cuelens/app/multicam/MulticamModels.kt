package com.cuelens.app.multicam

import java.util.Locale

/**
 * 多机位自动对齐 · 引擎标注与诚实说明（界面、导出与说明文档共用）。
 *
 * 本功能只做纯 Kotlin 信号处理（音频包络互相关 + 拍板声瞬态配对 + 局部波形互相关微调），
 * 不含任何 AI / 神经网络模型；音频只在本机内存中解码，不上传、不写入新文件。
 */
object MulticamEngineInfo {
    const val DISPLAY_NAME = "多机位自动对齐"
    const val SHORT_NAME = "端侧音频对齐（启发式）"
    const val ENGINE_LABEL = "端侧音频对齐（启发式·纯 Kotlin 互相关，非 AI 模型）"
    const val CARD_SUBTITLE = "端侧音频对齐（启发式）· 包络互相关 + 拍板声匹配 · 离线 · 非 AI 模型"
    const val ALGORITHM_NOTE =
        "纯 Kotlin 信号处理：16kHz 单声道音轨 → 10ms 帧能量 / 高频能量包络（起音包络 + 慢包络）→ FFT 归一化互相关估计偏移 → " +
            "拍板声瞬态配对交叉校验 → 局部波形互相关微调；不含 AI / 神经网络模型，音频仅在本机内存中处理，不上传、不新增落盘文件。"
    const val CONFIDENCE_NOTE =
        "置信度为启发式规则分（0..1）：基础分由包络互相关峰值、次峰间隔、峰值旁瓣比、重叠时长加权后乘以区分度门控（无尖峰的偶然对齐会被压低），" +
            "再结合拍板声配对一致性与波形微调调整；仅表示音频特征匹配强度，不是概率，也不代表准确率。"
    const val LIMITS_NOTE =
        "限制：两机位须录到同一场景的同一段声音且有效重叠 ≥ 约 1.5 秒；无音轨、静音、纯稳态噪声、风噪过大、设备自动增益 / 时钟漂移过大时可能对齐失败或偏移数帧；" +
            "单片段最多分析前 180 秒；偏移按原片 1.0x 时间轴估算，同步切换会以 1.0x 原速重建分段。低置信度或失败时请用 ±10ms / 精确输入手动微调，最终偏移以人工确认为准。"
    const val SCORE_NOTE = "置信度为启发式规则分，不是准确率"
    const val NO_AUDIO_NOTE = "未检测到可解码音轨或音轨过短，无法用音频对齐；可手动输入偏移后再参与机位建议"
    const val EMPTY_HINT =
        "多机位对齐需要同一场景的至少 2 段「已启用」片段（推荐 1 段主机位 + 至少 1 段通过「接力」传回的同行伙伴机位）。" +
            "可先用现有局域网接力把伙伴机位原片传回本机，再回到这里一键对齐。"
    const val DEMO_NOTE =
        "内置演示工程的演示片段是程序生成的无声视频（无音轨），自动对齐会如实显示「无可用音轨」，不会伪造偏移或置信度；请导入含音轨的真实多机位素材验证。"

    /** 随机抽帧/音频处理上限（毫秒），与声音高光分析口径一致。 */
    const val MAX_ANALYZE_DURATION_MS = 180_000L
    /** 音频对齐要求的最短有效重叠（毫秒）。 */
    const val MIN_OVERLAP_MS = 1_500L
    /** 手动微调步进（毫秒）。 */
    val MANUAL_STEP_MS: List<Long> = listOf(10L, 100L, 500L)

    /** 置信度分档：高 ≥ 0.70；中 ≥ 0.50；低 < 0.50。 */
    const val HIGH_CONFIDENCE = 0.70f
    const val MEDIUM_CONFIDENCE = 0.50f
    const val LOW_CONFIDENCE = 0.30f

    const val TELEMETRY_TASK_ALIGN = "MULTICAM_ALIGN"
    const val TELEMETRY_TASK_SYNC = "MULTICAM_SYNC"
    const val TELEMETRY_ENGINE = "Edge Audio XCorr + Clap Match (Kotlin)"

    const val MAIN_CAMERA_TAG = "主机位"
    const val PEER_CAMERA_TAG = "同行伙伴机位"

    /** 置信度等级文字（启发式把握度，不是准确率）。 */
    fun confidenceLevel(score: Float): String = when {
        score >= HIGH_CONFIDENCE -> "高"
        score >= MEDIUM_CONFIDENCE -> "中"
        else -> "低"
    }

    fun confidenceText(score: Float): String =
        String.format(Locale.US, "%.2f（%s）", score.coerceIn(0f, 1f), confidenceLevel(score))
}

/** 偏移来源：自动估算或用户手动微调。 */
enum class MulticamAlignmentSource(val displayName: String) {
    AUTO("自动估算"),
    MANUAL("手动微调");

    companion object {
        fun fromNameSafe(raw: String?): MulticamAlignmentSource =
            entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

/**
 * 单机位自动对齐状态（启发式）：
 * - [ALIGNED]：置信度 ≥ 0.50，正常参与机位建议；
 * - [LOW_CONFIDENCE]：0.30 ≤ 置信度 < 0.50，参与建议但明确标注低置信度；
 * - [FAILED]：置信度 < 0.30，未找到可靠对齐，不参与建议（手动微调后可用）；
 * - [NO_AUDIO]：无音轨 / 静音 / 音轨过短，无法音频对齐（手动输入偏移后可用）。
 */
enum class MulticamAlignmentStatus(val displayName: String) {
    ALIGNED("已对齐"),
    LOW_CONFIDENCE("置信度偏低"),
    FAILED("未找到可靠对齐"),
    NO_AUDIO("无可用音轨");

    companion object {
        fun fromNameSafe(raw: String?): MulticamAlignmentStatus =
            entries.firstOrNull { it.name == raw } ?: FAILED
    }
}

/** 用户对某机位在机位建议中的手动偏好（尊重用户选择）。 */
enum class MulticamCameraPreference(val displayName: String, val hint: String) {
    AUTO("自动", "按画质综合分 + 基准机位优先 + 切换滞回自动建议"),
    PREFERRED("优先", "只要该机位覆盖当前时段，机位建议优先选择它"),
    DISABLED("不参与", "该机位不参与机位建议与同步切换（手动指定该机位的时间段除外）");

    companion object {
        fun fromNameSafe(raw: String?): MulticamCameraPreference =
            entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

/**
 * 单机位对齐结果（相对基准机位时间轴）。
 *
 * [offsetMs] = 本机位原片 t=0 对应基准机位时间轴上的时刻（正数表示本机位晚于基准机位开始录制）。
 * [autoOffsetMs] / [autoConfidence] 始终保留最近一次「一键对齐」的自动估算值；用户手动微调只改 [offsetMs] 与 [source]，
 * 便于界面同时展示「自动估算值」与「当前采用值」并可一键恢复。
 */
data class MulticamCamera(
    val clipId: Long,
    val contributorTag: String = MulticamEngineInfo.MAIN_CAMERA_TAG,
    val offsetMs: Long = 0L,
    val confidence: Float = 0f,
    val status: MulticamAlignmentStatus = MulticamAlignmentStatus.FAILED,
    val source: MulticamAlignmentSource = MulticamAlignmentSource.AUTO,
    val autoOffsetMs: Long = 0L,
    val autoConfidence: Float = 0f,
    val audioAvailable: Boolean = false,
    val clipDurationMs: Long = 0L,
    val overlapMs: Long = 0L,
    val peakScore: Float = 0f,
    val peakMargin: Float = 0f,
    val peakToSidelobe: Float = 0f,
    val clapMatched: Int = 0,
    val clapTotal: Int = 0,
    val waveformRefined: Boolean = false,
    val evidence: String = "",
    val failureReason: String = "",
    val preference: MulticamCameraPreference = MulticamCameraPreference.AUTO
) {
    val isManual: Boolean get() = source == MulticamAlignmentSource.MANUAL

    /** 是否可参与机位建议：已对齐 / 低置信度 / 用户手动指定过偏移（即使自动对齐失败）。 */
    val isUsableForSuggestion: Boolean
        get() = status == MulticamAlignmentStatus.ALIGNED ||
            status == MulticamAlignmentStatus.LOW_CONFIDENCE ||
            (isManual && clipId != 0L)

    val isAutoReliable: Boolean
        get() = status == MulticamAlignmentStatus.ALIGNED || status == MulticamAlignmentStatus.LOW_CONFIDENCE
}

/** 用户在时间轴上手动指定的机位覆盖区间（尊重用户手动选择；优先于自动建议与优先/不参与偏好）。 */
data class MulticamSegmentPin(
    val startMs: Long,
    val endMs: Long,
    val clipId: Long
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/** 项目级多机位对齐状态（持久化于 ProjectEntity.multicamAlignJson）。 */
data class MulticamProjectState(
    val anchorClipId: Long = 0L,
    val alignedAtMs: Long = 0L,
    val engineLabel: String = "",
    val cameras: List<MulticamCamera> = emptyList(),
    val pins: List<MulticamSegmentPin> = emptyList()
) {
    val isAligned: Boolean get() = alignedAtMs > 0L && cameras.isNotEmpty()
    val anchor: MulticamCamera? get() = cameras.firstOrNull { it.clipId == anchorClipId }

    fun camera(clipId: Long): MulticamCamera? = cameras.firstOrNull { it.clipId == clipId }

    fun isAnchor(clipId: Long): Boolean = isAligned && clipId == anchorClipId

    /** 非基准机位中已自动对齐（含置信度偏低）的数量。 */
    val autoAlignedCount: Int
        get() = cameras.count { it.clipId != anchorClipId && it.isAutoReliable }

    /** 手动微调过偏移的非基准机位数量。 */
    val manualAdjustedCount: Int
        get() = cameras.count { it.clipId != anchorClipId && it.isManual }

    val lowConfidenceCount: Int
        get() = cameras.count { it.clipId != anchorClipId && it.status == MulticamAlignmentStatus.LOW_CONFIDENCE }

    /** 自动对齐失败或无声、且尚未手动指定偏移的机位数。 */
    val unavailableCount: Int
        get() = cameras.count {
            it.clipId != anchorClipId && !it.isUsableForSuggestion
        }

    /** 可参与机位建议的机位数（基准机位 + 已对齐 / 低置信度 / 手动指定偏移的其它机位，去重计数）。 */
    val usableCount: Int
        get() = cameras.count { it.clipId == anchorClipId || it.isUsableForSuggestion }

    /** 与当前启用片段列表比对：对齐结果里已不存在的片段数（结果过期提示）。 */
    fun staleCameraCount(currentClipIds: Set<Long>): Int =
        cameras.count { it.clipId !in currentClipIds }

    /** 一句话置信度摘要（界面横幅用）：已对齐 / 手动微调机位逐条列出；同来源的未对齐机位合并计数。 */
    fun summaryLine(): String {
        if (!isAligned) return "尚未对齐"
        val anchorCam = anchor ?: return "尚未对齐"
        val others = cameras.filter { it.clipId != anchorClipId }
        val parts = ArrayList<String>()
        parts.add("基准：${anchorCam.contributorTag.ifBlank { MulticamEngineInfo.MAIN_CAMERA_TAG }}")
        others.forEach { c ->
            val off = formatOffsetSeconds(c.offsetMs)
            if (c.isManual) {
                parts.add("${c.contributorTag} $off（手动微调，自动估算 ${formatOffsetSeconds(c.autoOffsetMs)}）")
            } else when (c.status) {
                MulticamAlignmentStatus.ALIGNED -> parts.add("${c.contributorTag} $off（置信度 ${MulticamEngineInfo.confidenceText(c.confidence)}）")
                MulticamAlignmentStatus.LOW_CONFIDENCE -> parts.add("${c.contributorTag} $off（置信度偏低 ${MulticamEngineInfo.confidenceText(c.confidence)}，建议微调）")
                MulticamAlignmentStatus.FAILED, MulticamAlignmentStatus.NO_AUDIO -> Unit // 下方按来源 + 状态合并展示
            }
        }
        val failed = others.filter { !it.isManual && (it.status == MulticamAlignmentStatus.FAILED || it.status == MulticamAlignmentStatus.NO_AUDIO) }
        failed.groupBy { it.contributorTag.ifBlank { "机位" } to it.status }.forEach { (key, list) ->
            val (tag, status) = key
            val name = if (list.size > 1) "$tag ×${list.size}" else tag
            parts.add(if (status == MulticamAlignmentStatus.NO_AUDIO) "$name 无可用音轨" else "$name 未找到可靠对齐")
        }
        return parts.joinToString("；")
    }
}

/** 机位建议中的一段（全局时间轴 = 基准机位时间轴，单位毫秒，含 1.0x 原速口径）。 */
data class MulticamCutSegment(
    val startMs: Long,
    val endMs: Long,
    val clipId: Long,
    /** 1-based 机位序号（对齐列表顺序，便于界面展示「机位 2」）。 */
    val cameraIndex: Int,
    val cameraLabel: String,
    /** 对应原片时间范围（毫秒，1.0x）。 */
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val reason: String,
    val isManualChoice: Boolean = false,
    val isLowConfidence: Boolean = false,
    val isPreferred: Boolean = false,
    val confidence: Float = 0f
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/** 时间线上无机位可覆盖的空档（例如可用机位已禁用或未对齐）。 */
data class MulticamTimelineGap(
    val startMs: Long,
    val endMs: Long,
    val reason: String
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/** 机位建议生成结果（纯函数 [MulticamCutPlanner.suggest] 输出，不直接改时间线）。 */
data class MulticamSuggestionResult(
    val segments: List<MulticamCutSegment> = emptyList(),
    val gaps: List<MulticamTimelineGap> = emptyList(),
    val warnings: List<String> = emptyList(),
    val usableCameraCount: Int = 0,
    val excludedCameraCount: Int = 0,
    val hasLockedCameras: Boolean = false,
    val coveredMs: Long = 0L,
    /** 机位建议的节目时间轴范围（默认 = 基准机位当前覆盖窗口；基准不可用时退化为启用机位并集）。 */
    val programStartMs: Long = 0L,
    val programEndMs: Long = 0L
) {
    val isUsable: Boolean get() = segments.isNotEmpty()
    val programDurationMs: Long get() = (programEndMs - programStartMs).coerceAtLeast(0L)
    val switchCount: Int get() = (segments.size - 1).coerceAtLeast(0)
    val manualChoiceCount: Int get() = segments.count { it.isManualChoice }
    val preferredChoiceCount: Int get() = segments.count { it.isPreferred && !it.isManualChoice }
    val lowConfidenceSegmentCount: Int get() = segments.count { it.isLowConfidence }
    val hasGaps: Boolean get() = gaps.isNotEmpty()
    val totalGlobalSpanMs: Long
        get() = if (segments.isEmpty()) 0L else segments.last().endMs - segments.first().startMs
}

/** 偏移格式化：带符号秒（毫秒级精度），如 `+2.350s` / `-0.420s`。 */
fun formatOffsetSeconds(ms: Long): String = String.format(Locale.US, "%+.3fs", ms / 1000.0)

/** 短偏移：如 `+2350ms` / `-420ms`。 */
fun formatSignedMs(ms: Long): String = if (ms > 0L) "+${ms}ms" else "${ms}ms"

/** 全局时间轴时间格式（m:ss.s 或 h:mm:ss.s；负数前缀 -）。 */
fun formatTimelineTime(ms: Long): String {
    val negative = ms < 0L
    val safe = if (negative) -ms else ms
    val tenths = (safe + 50L) / 100L
    val totalSec = tenths / 10L
    val tenth = tenths % 10L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    val body = if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d.%d", h, m, s, tenth)
    } else {
        String.format(Locale.US, "%d:%02d.%d", m, s, tenth)
    }
    return if (negative) "-$body" else body
}

/** 是否为主机位来源（空标注按主机位处理）。 */
fun isMainCameraTag(raw: String): Boolean {
    val t = raw.trim()
    return t.isEmpty() || t == MulticamEngineInfo.MAIN_CAMERA_TAG
}

/** 是否为局域网接力入库的同行伙伴机位（演示数据等其他来源不计入）。 */
fun isPeerCameraTag(raw: String): Boolean {
    val t = raw.trim()
    return t.isNotEmpty() && t != MulticamEngineInfo.MAIN_CAMERA_TAG && !t.contains("演示")
}

/** 机位标签：按来源标注分组，同名多机位自动追加 ·A / ·B 后缀；结果按传入对齐列表顺序。 */
fun buildCameraLabels(cameras: List<MulticamCamera>): Map<Long, String> {
    val bases = cameras.map { it.contributorTag.trim().ifBlank { "机位" } }
    val totals = bases.groupingBy { it }.eachCount()
    val seen = HashMap<String, Int>()
    val labels = LinkedHashMap<Long, String>(cameras.size)
    cameras.forEachIndexed { index, cam ->
        val base = bases[index]
        val ordinal = seen.getOrDefault(base, 0)
        seen[base] = ordinal + 1
        val label = if (totals.getOrDefault(base, 0) > 1) {
            val suffix = if (ordinal < 26) ('A' + ordinal).toString() else "#${ordinal + 1}"
            "$base·$suffix"
        } else {
            base
        }
        labels[cam.clipId] = label
    }
    return labels
}
