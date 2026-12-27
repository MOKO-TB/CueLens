package com.cuelens.app.camera

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

/**
 * 任务卡 05 · 把稳定秒数变成可用片段（目标批次 v0.18.0）的纯 Kotlin 数据模型（无 Android 依赖，可 JVM 单测）。
 *
 * 统一时间口径（与任务卡 04 协商一致）：**源媒体毫秒半开区间 `[startMs, endMs)`**。
 * - 采样时间先按录制起止 / 暂停恢复校准到源媒体时间轴，再存为候选核心区间；
 * - 可选留白（约 0.5 秒）与完整口述保护都只在当前有效范围内向两侧延伸，绝不越界；
 * - 推荐区间只是「建议」，源文件永远只读；用户确认后才写入片段裁剪字段（trimStartMs / trimEndMs）。
 */
object StableRangeSemantics {
    const val VERSION: Int = 1
    const val SOURCE_MS_HALF_OPEN: String = "SOURCE_MS_HALF_OPEN_RANGE"

    /** 沿用相机分析约 250ms 一帧的采样节拍。 */
    const val SAMPLE_PERIOD_MS: Long = 250L
    /** 沿用长间断判定：相邻两次有效采样间隔超过 600ms，不计入稳定时间并断开候选。 */
    const val LONG_GAP_MS: Long = 600L
    /** 候选核心最短时长（与既有代表帧 750ms 阈值一致）。 */
    const val MIN_CANDIDATE_MS: Long = 750L
    /** 候选与当前有效范围求交后，核心至少保留的时长。 */
    const val MIN_CORE_OVERLAP_MS: Long = 250L
    /** 只保留少数有效候选。 */
    const val MAX_CANDIDATES: Int = 3
    /** 推荐区间默认向两侧各留约 0.5 秒。 */
    const val PAD_MS: Long = 500L
    /** 任何采用区间 / 手动锁定至少 0.5 秒（与任务卡 04 MIN_SPAN_MS 一致）。 */
    const val MIN_RANGE_MS: Long = 500L
    /** 轻量元数据最多保留的记录数（按更新时间淘汰最旧）。 */
    const val MAX_STORED_RECORDS: Int = 160
    /** 沿用 cuelens_settings SharedPreferences，不新增存储文件、不改 Room schema。 */
    const val STORE_KEY: String = "stable_ranges_v1"
    /** 历史素材按需分析最多抽样帧数（约 50 秒以内保持 250ms 节拍，更长素材自适应放大步长）。 */
    const val MAX_ON_DEMAND_SAMPLES: Int = 200
}

enum class StableRangeSource(val label: String) {
    RECORDING("录制采样"),
    ON_DEMAND("历史按需分析");

    companion object {
        fun fromNameSafe(raw: String?): StableRangeSource =
            entries.firstOrNull { it.name == raw } ?: RECORDING
    }
}

/** 预览页「整段 / 推荐区间」二选一。 */
enum class StableRangeMode(val label: String) {
    WHOLE("整段"),
    RECOMMENDED("推荐区间")
}

/** 证据不足的原因（面向用户的中文文案；NONE 表示有可用推荐）。 */
enum class StableRangeInsufficient(val label: String) {
    NONE(""),
    NO_SAMPLES("没有可用的画面采样帧，无法判断稳定区间"),
    TOO_SHORT("片段过短（不足约 0.75 秒），无法确认稳定区间"),
    LOW_QUALITY("画面持续晃动或曝光 / 清晰度不足，没有稳定画面"),
    NO_STABLE_RUN("没有连续 0.75 秒以上的稳定画面");

    companion object {
        fun fromNameSafe(raw: String?): StableRangeInsufficient =
            entries.firstOrNull { it.name == raw } ?: NONE
    }
}

/**
 * 运动意图（来自传感器运镜教练 / 转场镜头推断，非 AI 模型）。
 * [deliberate] 为 true 表示刻意运镜：画面移动本身不应把该帧直接降为废片。
 */
enum class MotionIntent(val label: String, val deliberate: Boolean) {
    NONE("未检测", false),
    STATIC("静止", false),
    PAN("横摇", true),
    TILT("俯仰", true),
    ORBIT("环绕", true),
    DOLLY_WALK("推拉/跟拍", true);

    companion object {
        fun fromNameSafe(raw: String?): MotionIntent =
            entries.firstOrNull { it.name == raw } ?: NONE
    }
}

/** 候选的稳定依据。 */
enum class StableBasis(val label: String) {
    STEADY("稳定画面"),
    INTENTIONAL_MOTION("刻意运镜"),
    MIXED("稳定 + 运镜")
}

/** 一个候选核心区间（源媒体毫秒 `[startMs, endMs)`）：只含轻量元数据，不持有任何帧对象。 */
data class StableRangeCandidate(
    val startMs: Long,
    val endMs: Long,
    val validSamples: Int,
    val steadySamples: Int,
    val motionSamples: Int,
    val basis: StableBasis,
    val dominantMotion: MotionIntent,
    val representativeFrameMs: Long,
    val avgSharpness: Int,
    val avgExposure: Int,
    val avgStability: Int,
    val qualityScore: Int
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    val centerMs: Long get() = (startMs + endMs) / 2L

    fun toJson(): JSONObject = JSONObject()
        .put("startMs", startMs)
        .put("endMs", endMs)
        .put("validSamples", validSamples)
        .put("steadySamples", steadySamples)
        .put("motionSamples", motionSamples)
        .put("basis", basis.name)
        .put("dominantMotion", dominantMotion.name)
        .put("representativeFrameMs", representativeFrameMs)
        .put("avgSharpness", avgSharpness)
        .put("avgExposure", avgExposure)
        .put("avgStability", avgStability)
        .put("qualityScore", qualityScore)

    companion object {
        fun fromJson(obj: JSONObject?): StableRangeCandidate? {
            if (obj == null) return null
            val start = obj.optLong("startMs", -1L)
            val end = obj.optLong("endMs", -1L)
            if (start < 0L || end <= start) return null
            val basis = StableBasis.entries.firstOrNull { it.name == obj.optString("basis", "") } ?: StableBasis.STEADY
            return StableRangeCandidate(
                startMs = start,
                endMs = end,
                validSamples = obj.optInt("validSamples", 0).coerceAtLeast(0),
                steadySamples = obj.optInt("steadySamples", 0).coerceAtLeast(0),
                motionSamples = obj.optInt("motionSamples", 0).coerceAtLeast(0),
                basis = basis,
                dominantMotion = MotionIntent.fromNameSafe(obj.optString("dominantMotion", "")),
                representativeFrameMs = obj.optLong("representativeFrameMs", start).coerceIn(start, end),
                avgSharpness = obj.optInt("avgSharpness", 0).coerceIn(0, 100),
                avgExposure = obj.optInt("avgExposure", 0).coerceIn(0, 100),
                avgStability = obj.optInt("avgStability", 0).coerceIn(0, 100),
                qualityScore = obj.optInt("qualityScore", 0).coerceIn(0, 100)
            )
        }
    }
}

/**
 * 一次录制（或历史按需分析）得到的稳定区间证据。
 *
 * 只记录候选核心区间、有效样本数、稳定依据、代表帧位置和校准参数；不保存帧对象或整帧位图。
 */
data class StableRangeEvidence(
    /** 实际文件时长（源媒体毫秒），所有候选都限制在 `[0, durationMs)` 内。 */
    val durationMs: Long,
    /** 录制起止（Start→Finalize）扣掉暂停后的有效录制时长；用于与文件时长校准。 */
    val activeRecordingMs: Long,
    /** 从用户点按录制到实际 Start 事件的开始延迟（毫秒）。 */
    val startDelayMs: Long,
    /** 校准比例 = durationMs / activeRecordingMs（历史按需分析为 1）。 */
    val calibrationScale: Float,
    /** 收到的有效测量帧数（已排除重复帧、未推理帧和暂停期间采样）。 */
    val sampledFrames: Int,
    /** 落在所有合格稳定段中的有效样本总数（含不足 0.75 秒未入选的短段）。 */
    val validSamples: Int,
    val lowQualitySamples: Int,
    /** 重复采样 / 重复帧 / 时间戳未前进而被忽略的次数（不计入稳定时间）。 */
    val duplicateSamplesIgnored: Int,
    /** 超过 600ms 的长空档次数（空档时间不计入稳定时间，并断开候选）。 */
    val longGapsIgnored: Int,
    val shotSwitches: Int,
    val pauseCount: Int,
    /** 只保留少数有效候选（≤ [StableRangeSemantics.MAX_CANDIDATES]），按起点排序。 */
    val candidates: List<StableRangeCandidate>,
    /** 代表帧位置（源媒体毫秒）：优先取主候选的代表帧，否则取最后一次有效采样。 */
    val representativeFrameMs: Long?,
    val insufficient: StableRangeInsufficient,
    val source: StableRangeSource = StableRangeSource.RECORDING,
    val capturedAtMs: Long = 0L,
    val version: Int = StableRangeSemantics.VERSION
) {
    val hasCandidates: Boolean get() = candidates.isNotEmpty()
    val longestCandidateMs: Long get() = candidates.maxOfOrNull { it.durationMs } ?: 0L
    val primaryCandidate: StableRangeCandidate?
        get() = candidates.maxByOrNull { it.durationMs.toDouble() * it.qualityScore.coerceAtLeast(1) }

    fun toJson(): JSONObject {
        val arr = JSONArray()
        candidates.forEach { arr.put(it.toJson()) }
        return JSONObject()
            .put("version", version)
            .put("durationMs", durationMs)
            .put("activeRecordingMs", activeRecordingMs)
            .put("startDelayMs", startDelayMs)
            .put("calibrationScale", calibrationScale.toDouble())
            .put("sampledFrames", sampledFrames)
            .put("validSamples", validSamples)
            .put("lowQualitySamples", lowQualitySamples)
            .put("duplicateSamplesIgnored", duplicateSamplesIgnored)
            .put("longGapsIgnored", longGapsIgnored)
            .put("shotSwitches", shotSwitches)
            .put("pauseCount", pauseCount)
            .put("candidates", arr)
            .put("representativeFrameMs", representativeFrameMs ?: JSONObject.NULL)
            .put("insufficient", insufficient.name)
            .put("source", source.name)
            .put("capturedAtMs", capturedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject?): StableRangeEvidence? {
            if (obj == null) return null
            val duration = obj.optLong("durationMs", -1L)
            if (duration <= 0L) return null
            val list = mutableListOf<StableRangeCandidate>()
            obj.optJSONArray("candidates")?.let { arr ->
                for (i in 0 until arr.length()) {
                    StableRangeCandidate.fromJson(arr.optJSONObject(i))?.let { list += it }
                }
            }
            val rep = if (obj.isNull("representativeFrameMs")) null else obj.optLong("representativeFrameMs", -1L).takeIf { it >= 0L }
            return StableRangeEvidence(
                durationMs = duration,
                activeRecordingMs = obj.optLong("activeRecordingMs", duration).coerceAtLeast(0L),
                startDelayMs = obj.optLong("startDelayMs", 0L).coerceAtLeast(0L),
                calibrationScale = obj.optDouble("calibrationScale", 1.0).toFloat().takeIf { it.isFinite() && it > 0f } ?: 1f,
                sampledFrames = obj.optInt("sampledFrames", 0).coerceAtLeast(0),
                validSamples = obj.optInt("validSamples", 0).coerceAtLeast(0),
                lowQualitySamples = obj.optInt("lowQualitySamples", 0).coerceAtLeast(0),
                duplicateSamplesIgnored = obj.optInt("duplicateSamplesIgnored", 0).coerceAtLeast(0),
                longGapsIgnored = obj.optInt("longGapsIgnored", 0).coerceAtLeast(0),
                shotSwitches = obj.optInt("shotSwitches", 0).coerceAtLeast(0),
                pauseCount = obj.optInt("pauseCount", 0).coerceAtLeast(0),
                candidates = list.take(StableRangeSemantics.MAX_CANDIDATES).sortedBy { it.startMs },
                representativeFrameMs = rep,
                insufficient = StableRangeInsufficient.fromNameSafe(obj.optString("insufficient", "")),
                source = StableRangeSource.fromNameSafe(obj.optString("source", "")),
                capturedAtMs = obj.optLong("capturedAtMs", 0L),
                version = obj.optInt("version", StableRangeSemantics.VERSION)
            )
        }
    }
}

/** 用户手动锁定的源媒体区间：优先级高于自动推荐、手动高光与口述保护。 */
data class ManualRangeLock(
    val startMs: Long,
    val endMs: Long,
    val lockedAtMs: Long = 0L,
    val note: String = ""
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)

    fun toJson(): JSONObject = JSONObject()
        .put("startMs", startMs)
        .put("endMs", endMs)
        .put("lockedAtMs", lockedAtMs)
        .put("note", note)

    companion object {
        fun fromJson(obj: JSONObject?): ManualRangeLock? {
            if (obj == null) return null
            val s = obj.optLong("startMs", -1L)
            val e = obj.optLong("endMs", -1L)
            if (s < 0L || e <= s) return null
            return ManualRangeLock(
                startMs = s,
                endMs = e,
                lockedAtMs = obj.optLong("lockedAtMs", 0L),
                note = obj.optString("note", "")
            )
        }
    }
}

/** 用户确认应用后的记录（仅用于回显与审计，不触碰源文件）。 */
data class StableRangeApplied(
    val startMs: Long,
    val endMs: Long,
    val appliedAtMs: Long = 0L,
    val lockedByUser: Boolean = false,
    val source: String = "RECOMMENDED"
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)

    fun toJson(): JSONObject = JSONObject()
        .put("startMs", startMs)
        .put("endMs", endMs)
        .put("appliedAtMs", appliedAtMs)
        .put("lockedByUser", lockedByUser)
        .put("source", source)

    companion object {
        fun fromJson(obj: JSONObject?): StableRangeApplied? {
            if (obj == null) return null
            val s = obj.optLong("startMs", -1L)
            val e = obj.optLong("endMs", -1L)
            if (s < 0L || e <= s) return null
            return StableRangeApplied(
                startMs = s,
                endMs = e,
                appliedAtMs = obj.optLong("appliedAtMs", 0L),
                lockedByUser = obj.optBoolean("lockedByUser", false),
                source = obj.optString("source", "RECOMMENDED")
            )
        }
    }
}

/** 轻量元数据记录：按源文件（filePath）聚合证据、手动锁定与最近一次确认应用。 */
data class StableRangeRecord(
    val filePath: String,
    val durationMs: Long,
    val evidence: StableRangeEvidence? = null,
    val manualLock: ManualRangeLock? = null,
    val applied: StableRangeApplied? = null,
    val updatedAtMs: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject()
        .put("filePath", filePath)
        .put("durationMs", durationMs)
        .put("evidence", evidence?.toJson() ?: JSONObject.NULL)
        .put("manualLock", manualLock?.toJson() ?: JSONObject.NULL)
        .put("applied", applied?.toJson() ?: JSONObject.NULL)
        .put("updatedAtMs", updatedAtMs)

    companion object {
        fun fromJson(obj: JSONObject?): StableRangeRecord? {
            if (obj == null) return null
            val path = obj.optString("filePath", "")
            val duration = obj.optLong("durationMs", -1L)
            if (path.isBlank() || duration <= 0L) return null
            return StableRangeRecord(
                filePath = path,
                durationMs = duration,
                evidence = if (obj.isNull("evidence")) null else StableRangeEvidence.fromJson(obj.optJSONObject("evidence")),
                manualLock = if (obj.isNull("manualLock")) null else ManualRangeLock.fromJson(obj.optJSONObject("manualLock")),
                applied = if (obj.isNull("applied")) null else StableRangeApplied.fromJson(obj.optJSONObject("applied")),
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
            )
        }
    }
}

/** 历史素材按需分析采样计划（纯函数，可 JVM 单测）。 */
data class OnDemandSamplingPlan(
    val timesMs: List<Long>,
    val stepMs: Long,
    val gapThresholdMs: Long
)

/**
 * 生成历史素材按需分析的采样时刻：
 * - 时长 ≤ 50 秒：严格按约 250ms 采样，长间断阈值沿用 600ms；
 * - 更长素材：自适应放大步长（最多 [StableRangeSemantics.MAX_ON_DEMAND_SAMPLES] 帧），长间断阈值同步放大，
 *   不会把正常步长误判为空档，也不会无限占用内存 / 时间。
 */
fun planOnDemandSampling(
    durationMs: Long,
    maxSamples: Int = StableRangeSemantics.MAX_ON_DEMAND_SAMPLES,
    periodMs: Long = StableRangeSemantics.SAMPLE_PERIOD_MS,
    minGapMs: Long = StableRangeSemantics.LONG_GAP_MS
): OnDemandSamplingPlan {
    if (durationMs <= 0L || maxSamples <= 0 || periodMs <= 0L) {
        return OnDemandSamplingPlan(emptyList(), periodMs.coerceAtLeast(1L), minGapMs)
    }
    val fullCount = ((durationMs - 1L) / periodMs + 1L).toInt().coerceAtLeast(1)
    if (fullCount <= maxSamples) {
        val times = (0 until fullCount).map { it * periodMs }
        return OnDemandSamplingPlan(times, periodMs, maxOf(minGapMs, periodMs * 2L))
    }
    val step = ((durationMs + maxSamples - 1L) / maxSamples).coerceAtLeast(periodMs)
    val times = mutableListOf<Long>()
    var t = 0L
    while (t < durationMs && times.size < maxSamples) {
        times += t
        t += step
    }
    return OnDemandSamplingPlan(times, step, maxOf(minGapMs, step * 2L))
}

/**
 * 把「从点按录制起算的毫秒」（相机书签 / 用户高光点的既有口径）换算到源媒体毫秒：
 * 先扣掉开始延迟（点按 → CameraX Start），再按 文件时长 / 有效录制时长 校准，并夹在 `[0, durationMs]`。
 */
fun calibrateMarkToSourceMs(
    rawMs: Long,
    startDelayMs: Long,
    activeRecordingMs: Long,
    durationMs: Long,
    calibrationScale: Float = 1f
): Long {
    if (durationMs <= 0L) return 0L
    val active = (rawMs - startDelayMs.coerceAtLeast(0L)).coerceAtLeast(0L)
    val mapped = if (activeRecordingMs > 0L) {
        (active.toDouble() * durationMs.toDouble() / activeRecordingMs.toDouble()).roundToLong()
    } else {
        (active * (calibrationScale.takeIf { it.isFinite() && it > 0f } ?: 1f)).roundToLong()
    }
    return mapped.coerceIn(0L, durationMs)
}
