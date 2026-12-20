package com.cuelens.app.edge

import com.cuelens.app.model.AiAdviceItem
import com.cuelens.app.model.AiCameraAdvice
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.LightingZone
import com.cuelens.app.model.MotionZone
import com.cuelens.app.model.ProCameraSettings
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 设备 Camera2 能力快照（纯 Kotlin，便于 JVM 单测）。
 *
 * 所有推荐值在 [AiCameraAdviceEngine] 中都会夹取到这些范围内；默认值与历史版本的手动档位一致。
 */
data class CameraCapabilities(
    val isoRange: IntRange = IntRange(50, 6400),
    /** 快门分母范围（由 SENSOR_INFO_EXPOSURE_TIME_RANGE 换算）。 */
    val shutterDenomRange: IntRange = IntRange(24, 2000),
    /** EV 补偿索引范围（由 CONTROL_AE_COMPENSATION_RANGE 读取）。 */
    val evIndexRange: IntRange = IntRange(-4, 4),
    /** 设备支持的固定帧率（来自 CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES）。 */
    val supportedFps: List<Int> = listOf(24, 30, 60),
    val kelvinRange: IntRange = IntRange(2800, 8000),
    val manualExposureSupported: Boolean = true,
    val manualWhiteBalanceSupported: Boolean = true,
    val videoStabilizationSupported: Boolean = true,
    val opticalStabilizationSupported: Boolean = true,
    val aeLockAvailable: Boolean = true,
    val awbLockAvailable: Boolean = true
) {
    companion object {
        val DEFAULT = CameraCapabilities()
    }

    val anyStabilizationSupported: Boolean
        get() = videoStabilizationSupported || opticalStabilizationSupported

    /** 夹到标准 ISO 档位（与专业相机面板一致），并限制在设备范围内。 */
    fun nearestIso(iso: Int): Int {
        val candidates = AiCameraAdviceEngine.STANDARD_ISO_STEPS.filter { it in isoRange }
        return if (candidates.isEmpty()) {
            iso.coerceIn(isoRange.first, isoRange.last)
        } else {
            candidates.minByOrNull { abs(it - iso) } ?: iso.coerceIn(isoRange.first, isoRange.last)
        }
    }

    /** 夹到标准快门分母档位，并限制在设备范围内。 */
    fun nearestShutterDenom(denom: Int): Int {
        val clamped = denom.coerceIn(shutterDenomRange.first, shutterDenomRange.last)
        val candidates = AiCameraAdviceEngine.STANDARD_SHUTTER_STEPS.filter { it in shutterDenomRange }
        return if (candidates.isEmpty()) {
            clamped
        } else {
            candidates.minByOrNull { abs(it - clamped) } ?: clamped
        }
    }

    /** 夹到设备支持的帧率；优先精确命中，否则取最近的支持值。 */
    fun nearestFps(fps: Int): Int {
        if (supportedFps.isEmpty()) return fps.coerceIn(24, 60)
        if (fps in supportedFps) return fps
        return supportedFps.minByOrNull { abs(it - fps) } ?: fps.coerceIn(24, 60)
    }

    fun clampKelvin(kelvin: Int): Int {
        val clamped = kelvin.coerceIn(kelvinRange.first, kelvinRange.last)
        return AiCameraAdviceEngine.STANDARD_KELVIN_STEPS
            .filter { it in kelvinRange }
            .minByOrNull { abs(it - clamped) } ?: clamped
    }

    fun clampEvIndex(ev: Int): Int = ev.coerceIn(evIndexRange.first, evIndexRange.last)
}

/**
 * 时间窗聚合后的稳定指标（中位数 + 离散度），作为配参决策的唯一画面依据。
 */
data class StableFrameMetrics(
    val sampleCount: Int,
    val windowMs: Long,
    val sharpnessMedian: Int,
    val exposureMedian: Int,
    val stabilityMedian: Int,
    val overexposedMedian: Float,
    /** 平均亮度中位数（0..255），-1 表示窗口内无有效样本。 */
    val meanLumaMedian: Int,
    /** 色偏倾向中位数（-1..1），null 表示窗口内无色度样本。 */
    val colorCastBiasMedian: Float?,
    val dominantShotType: ShotType,
    /** 主导景别占窗口样本的比例 0..1。 */
    val shotTypeAgreement: Float,
    val sharpnessSpread: Int,
    val exposureSpread: Int,
    val stabilitySpread: Int,
    val meanHistogram: List<Float>,
    /** 证据一致性 0..100：指标离散越小、景别越统一、样本越多越高。 */
    val consistency: Int
) {
    companion object {
        fun empty(): StableFrameMetrics = StableFrameMetrics(
            sampleCount = 0,
            windowMs = 0L,
            sharpnessMedian = 0,
            exposureMedian = 0,
            stabilityMedian = 0,
            overexposedMedian = 0f,
            meanLumaMedian = -1,
            colorCastBiasMedian = null,
            dominantShotType = ShotType.MEDIUM,
            shotTypeAgreement = 0f,
            sharpnessSpread = 0,
            exposureSpread = 0,
            stabilitySpread = 0,
            meanHistogram = emptyList(),
            consistency = 0
        )

        /** 单帧兼容入口：供旧接口与单测直接构造。 */
        fun fromSingle(metrics: FrameMetrics): StableFrameMetrics = StableFrameMetrics(
            sampleCount = 1,
            windowMs = 0L,
            sharpnessMedian = metrics.sharpnessScore,
            exposureMedian = metrics.exposureScore,
            stabilityMedian = metrics.stabilityScore,
            overexposedMedian = metrics.overexposedRatio,
            meanLumaMedian = metrics.meanLuma,
            colorCastBiasMedian = metrics.colorCastBias,
            dominantShotType = metrics.inferredShotType,
            shotTypeAgreement = 1f,
            sharpnessSpread = 0,
            exposureSpread = 0,
            stabilitySpread = 0,
            meanHistogram = metrics.lumaHistogram,
            consistency = 40
        )
    }
}

/**
 * 滚动时间窗：缓存最近 1~2 秒的 [FrameMetrics]，产出 [StableFrameMetrics]。
 * 纯 Kotlin，无 Android 依赖；重复的空帧会被忽略。
 */
class AiCameraMetricsWindow(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val maxSamples: Int = 16
) {
    private val samples = ArrayList<Pair<Long, FrameMetrics>>(maxSamples)

    val size: Int
        get() = samples.size

    fun add(timestampMs: Long, metrics: FrameMetrics) {
        if (isEmptyFrame(metrics)) return
        samples.add(timestampMs to metrics)
        trim(timestampMs)
    }

    fun clear() = samples.clear()

    /** 当前窗口内样本的时间跨度（毫秒）。 */
    fun spanMs(nowMs: Long): Long {
        val fresh = freshSamples(nowMs)
        if (fresh.size < 2) return 0L
        return fresh.last().first - fresh.first().first
    }

    fun snapshot(nowMs: Long): StableFrameMetrics {
        val fresh = freshSamples(nowMs)
        if (fresh.isEmpty()) return StableFrameMetrics.empty()

        val sharp = fresh.map { it.second.sharpnessScore }
        val expo = fresh.map { it.second.exposureScore }
        val stab = fresh.map { it.second.stabilityScore }
        val over = fresh.map { it.second.overexposedRatio }
        val lumas = fresh.mapNotNull { m -> m.second.meanLuma.takeIf { it >= 0 } }
        val casts = fresh.mapNotNull { it.second.colorCastBias }

        val shotCounts = fresh.groupingBy { it.second.inferredShotType }.eachCount()
        val dominant = shotCounts.entries.maxByOrNull { it.value }?.key ?: ShotType.MEDIUM
        val agreement = (shotCounts[dominant] ?: 0).toFloat() / fresh.size

        val histogram = averageHistogram(fresh.map { it.second.lumaHistogram })

        val stabilitySpread = (stab.maxOrNull() ?: 0) - (stab.minOrNull() ?: 0)
        val exposureSpread = (expo.maxOrNull() ?: 0) - (expo.minOrNull() ?: 0)
        val sharpnessSpread = (sharp.maxOrNull() ?: 0) - (sharp.minOrNull() ?: 0)
        val spreadPenalty = (stabilitySpread * 0.5f + exposureSpread * 0.5f + sharpnessSpread * 0.25f)
            .coerceIn(0f, 40f)
        val shotPenalty = (1f - agreement) * 30f
        val countPenalty = when (fresh.size) {
            0 -> 30f
            1 -> 20f
            2 -> 10f
            else -> 0f
        }
        val consistency = (100f - spreadPenalty - shotPenalty - countPenalty).roundToInt().coerceIn(0, 100)

        return StableFrameMetrics(
            sampleCount = fresh.size,
            windowMs = if (fresh.size >= 2) fresh.last().first - fresh.first().first else 0L,
            sharpnessMedian = medianInt(sharp),
            exposureMedian = medianInt(expo),
            stabilityMedian = medianInt(stab),
            overexposedMedian = medianFloat(over),
            meanLumaMedian = if (lumas.isEmpty()) -1 else medianInt(lumas),
            colorCastBiasMedian = if (casts.isEmpty()) null else medianFloat(casts),
            dominantShotType = dominant,
            shotTypeAgreement = agreement,
            sharpnessSpread = sharpnessSpread,
            exposureSpread = exposureSpread,
            stabilitySpread = stabilitySpread,
            meanHistogram = histogram,
            consistency = consistency
        )
    }

    private fun freshSamples(nowMs: Long): List<Pair<Long, FrameMetrics>> {
        val cutoff = nowMs - windowMs
        return samples.filter { it.first >= cutoff }
    }

    private fun trim(nowMs: Long) {
        val cutoff = nowMs - windowMs
        while (samples.isNotEmpty() && (samples.size > maxSamples || samples.first().first < cutoff)) {
            samples.removeAt(0)
        }
    }

    private fun isEmptyFrame(metrics: FrameMetrics): Boolean {
        return metrics.sharpnessScore == 0 && metrics.exposureScore == 0 &&
            metrics.stabilityScore == 0 && metrics.lumaHistogram.isEmpty()
    }

    private fun medianInt(values: List<Int>): Int {
        if (values.isEmpty()) return 0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else ((sorted[mid - 1] + sorted[mid]) / 2f).roundToInt()
    }

    private fun medianFloat(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2f
    }

    private fun averageHistogram(histograms: List<List<Float>>): List<Float> {
        val nonEmpty = histograms.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()
        val bins = nonEmpty.minOf { it.size }
        return List(bins) { i -> nonEmpty.sumOf { it[i].toDouble() }.toFloat() / nonEmpty.size }
    }

    companion object {
        /** 约 1.5 秒时间窗：分析器每 250ms 一帧，窗口内通常 5~6 帧。 */
        const val DEFAULT_WINDOW_MS = 1500L
    }
}

/** 当前决策分区，用于下一次配参的滞回判定。 */
data class AdviceZone(
    val lighting: LightingZone,
    val motion: MotionZone
)

/**
 * 「✨ AI 配参」纯规则引擎（端侧离线、无 Key、不含训练模型）：
 *
 * 1. 输入是 [AiCameraMetricsWindow] 聚合出的 [StableFrameMetrics]（中位数 + 离散度），而不是单帧瞬时值；
 * 2. 光线 / 运动分区带滞回：指标在阈值附近抖动时不会来回切换；
 * 3. 帧率、快门角、ISO、EV、色温、LUT、防抖均由「分区 + 景别 + 模板 + 槽位 + 色偏」按固定规则推导，
 *    同一稳定画面多次配参结果完全一致；
 * 4. 所有数值夹到 [CameraCapabilities] 与标准档位，尊重用户锁定项（AE-L / WB-L / 180° 快门角锁），
 *    并保持 180° 快门角规则（快门分母 = 帧率 × 2）。
 */
object AiCameraAdviceEngine {

    /** 标准 ISO 档位（与专业相机面板一致）。 */
    val STANDARD_ISO_STEPS = listOf(50, 100, 200, 400, 800, 1600, 3200, 6400)

    /** 标准快门分母档位（与专业相机面板一致）。 */
    val STANDARD_SHUTTER_STEPS = listOf(24, 48, 50, 60, 120, 250, 500, 1000, 2000)

    /** 标准色温档位（与专业相机面板一致）。 */
    val STANDARD_KELVIN_STEPS = listOf(2800, 3200, 4000, 4800, 5500, 6500, 7500, 8000)

    /** 标准帧率档位（与专业相机面板一致）。 */
    val DEFAULT_FPS_STEPS = listOf(24, 30, 60)

    const val KEY_ISO = "ISO"
    const val KEY_SHUTTER = "SHUTTER"
    const val KEY_WB = "WB"
    const val KEY_EV = "EV"
    const val KEY_FPS = "FPS"
    const val KEY_LUT = "LUT"
    const val KEY_LOCK180 = "LOCK180"
    const val KEY_STAB = "STAB"

    // ---- 光线分区阈值（进入 / 退出，带滞回） ----
    const val DARK_ENTER_MEAN_LUMA = 70
    const val DARK_EXIT_MEAN_LUMA = 84
    const val BRIGHT_ENTER_MEAN_LUMA = 178
    const val BRIGHT_EXIT_MEAN_LUMA = 162
    const val OVEREXPOSED_ENTER = 0.10f
    const val OVEREXPOSED_EXIT = 0.05f
    const val DARK_EXPOSURE_SCORE_ENTER = 55
    const val DARK_EXPOSURE_SCORE_EXIT = 62

    // ---- 运动分区阈值 ----
    const val MOVING_ENTER_STABILITY = 72
    const val MOVING_EXIT_STABILITY = 80

    // ---- 色偏阈值 ----
    const val COLOR_CAST_NEUTRAL = 0.06f
    const val COLOR_CAST_STRONG = 0.14f
    private const val COLOR_CAST_KELVIN_SCALE = 3000f

    private val PORTRAIT_SHOTS = setOf(ShotType.CLOSE_UP, ShotType.TALKING, ShotType.INTERACTION)

    /**
     * 光线分区：过曝比例优先（过曝即高光），其次平均亮度；无平均亮度时退化为曝光分。
     * 带滞回：处于 DARK / BRIGHT 时，需要越过退出阈值才会回到 NORMAL。
     */
    fun resolveLightingZone(stable: StableFrameMetrics, previous: LightingZone?): LightingZone {
        val over = stable.overexposedMedian
        if (over >= OVEREXPOSED_ENTER) return LightingZone.BRIGHT
        if (previous == LightingZone.BRIGHT && over >= OVEREXPOSED_EXIT) return LightingZone.BRIGHT

        val luma = stable.meanLumaMedian
        if (luma >= 0) {
            if (luma <= DARK_ENTER_MEAN_LUMA) return LightingZone.DARK
            if (luma >= BRIGHT_ENTER_MEAN_LUMA) return LightingZone.BRIGHT
            if (previous == LightingZone.DARK && luma <= DARK_EXIT_MEAN_LUMA) return LightingZone.DARK
            if (previous == LightingZone.BRIGHT && luma >= BRIGHT_EXIT_MEAN_LUMA) return LightingZone.BRIGHT
            return LightingZone.NORMAL
        }
        if (stable.exposureMedian <= DARK_EXPOSURE_SCORE_ENTER) return LightingZone.DARK
        if (previous == LightingZone.DARK && stable.exposureMedian <= DARK_EXPOSURE_SCORE_EXIT) {
            return LightingZone.DARK
        }
        return LightingZone.NORMAL
    }

    /** 运动分区：转场景别或稳定度低于阈值即为动态；带滞回。 */
    fun resolveMotionZone(stable: StableFrameMetrics, previous: MotionZone?): MotionZone {
        val stability = stable.stabilityMedian
        val isTransition = stable.dominantShotType == ShotType.TRANSITION
        if (isTransition || stability < MOVING_ENTER_STABILITY) return MotionZone.MOVING
        if (previous == MotionZone.MOVING && stability < MOVING_EXIT_STABILITY) return MotionZone.MOVING
        return MotionZone.STEADY
    }

    /**
     * 推导配参建议。
     *
     * @param stable       时间窗聚合指标
     * @param template     场景模板
     * @param current      用户当前专业相机设置（用于 before 值与锁定项判断）
     * @param capabilities 设备能力
     * @param slotShotType 当前锁定槽位的景别（拍摄意图），null 时用画面推断景别
     * @param previousZone 上一次配参的分区（滞回），null 表示首次
     */
    fun computeAdvice(
        stable: StableFrameMetrics,
        template: SceneTemplate,
        current: ProCameraSettings,
        capabilities: CameraCapabilities = CameraCapabilities.DEFAULT,
        slotShotType: ShotType? = null,
        previousZone: AdviceZone? = null
    ): AiCameraAdvice {
        val lighting = resolveLightingZone(stable, previousZone?.lighting)
        val motion = resolveMotionZone(stable, previousZone?.motion)
        val shot = slotShotType ?: stable.dominantShotType
        val luma = stable.meanLumaMedian
        val over = stable.overexposedMedian

        val exposureLocked = current.aeLocked
        val manualExposure = capabilities.manualExposureSupported
        val wbLocked = current.awbLocked || !capabilities.manualWhiteBalanceSupported

        // ---- 帧率：动态运镜 60fps 便于升格；弱光优先保进光量不提高帧率 ----
        val desiredFps = if (motion == MotionZone.MOVING && lighting != LightingZone.DARK) 60 else 30
        val fps = capabilities.nearestFps(desiredFps)

        // ---- 快门角 / 快门：180° 规则 = 分母为帧率 × 2；高光压快门、弱光放宽进光 ----
        val userLocks180 = current.shutterAngle180Lock
        val lock180: Boolean
        val shutterDenom: Int
        val angleLabel: String
        when {
            userLocks180 -> {
                lock180 = true
                shutterDenom = resolveShutterFor180(fps, capabilities)
                angleLabel = "180°（已锁定）"
            }
            lighting == LightingZone.BRIGHT -> {
                lock180 = false
                val target = when {
                    over >= 0.5f || (luma >= 0 && luma >= 235) -> 1000
                    over >= 0.2f || (luma >= 0 && luma >= 205) -> 500
                    else -> 250
                }
                shutterDenom = capabilities.nearestShutterDenom(maxOf(target, fps))
                angleLabel = "${shutterAngleDeg(fps, shutterDenom)}°（高光压快门）"
            }
            lighting == LightingZone.DARK -> {
                lock180 = false
                shutterDenom = capabilities.nearestShutterDenom(maxOf(50, fps))
                angleLabel = "${shutterAngleDeg(fps, shutterDenom)}°（弱光放宽进光）"
            }
            else -> {
                lock180 = true
                shutterDenom = resolveShutterFor180(fps, capabilities)
                angleLabel = "180°"
            }
        }
        val effectiveLock180 = lock180 && manualExposure

        // ---- ISO ----
        val isoTarget = when (lighting) {
            LightingZone.DARK -> if (luma in 0..40) 1600 else 800
            LightingZone.BRIGHT -> if (over >= 0.3f) 50 else 100
            LightingZone.NORMAL -> if (motion == MotionZone.MOVING && lighting != LightingZone.DARK) 400 else 200
        }
        val iso = capabilities.nearestIso(isoTarget)

        // ---- EV（手动曝光下作为恢复自动曝光时的参考） ----
        val evTarget = when (lighting) {
            LightingZone.DARK -> 1
            LightingZone.BRIGHT -> -1
            LightingZone.NORMAL -> 0
        }
        val ev = capabilities.clampEvIndex(evTarget)

        // ---- 色温：模板影调基线 + 弱光偏冷 + 依据画面色偏反向中和 ----
        val baseKelvin = templateKelvinBase(template)
        val darkAdjust = if (lighting == LightingZone.DARK) {
            if (template == SceneTemplate.FOOD_EXPLORE) -400 else -600
        } else {
            0
        }
        val castBias = stable.colorCastBiasMedian
        val castAdjust = when {
            castBias == null -> 0
            abs(castBias) < COLOR_CAST_NEUTRAL -> 0
            else -> -(castBias * COLOR_CAST_KELVIN_SCALE / 100f).roundToInt() * 100
        }
        val kelvin = capabilities.clampKelvin(baseKelvin + darkAdjust + castAdjust)

        // ---- LUT：模板 + 光线 + 槽位景别 ----
        val lut = resolveLut(template, lighting, shot)

        // ---- 防抖：动态时开启；设备不支持则保持现状 ----
        val stabSupported = capabilities.anyStabilizationSupported
        val stabilization = if (stabSupported) {
            motion == MotionZone.MOVING || current.stabilizationEnabled
        } else {
            current.stabilizationEnabled
        }

        val lightingRationale = lightingRationale(lighting, luma, over, stable.exposureMedian)
        val motionRationale = "稳定度中位 ${stable.stabilityMedian}" +
            if (stable.dominantShotType == ShotType.TRANSITION) " · 转场景别" else ""

        val currentEffShutter = if (current.shutterAngle180Lock) current.fps * 2 else current.shutterDenominator
        val lutRationale = buildString {
            append(template.displayName)
            if (lighting == LightingZone.DARK) append(" · 弱光夜景")
            if (shot in PORTRAIT_SHOTS) append(" · ").append(shot.label)
        }
        val items = listOf(
            AiAdviceItem(
                key = KEY_ISO,
                label = "感光度",
                before = current.isoManual?.toString() ?: "AUTO",
                after = if (exposureLocked || !manualExposure) (current.isoManual?.toString() ?: "AUTO") else iso.toString(),
                rationale = when {
                    exposureLocked -> "AE-L 已锁定，保留当前曝光"
                    !manualExposure -> "设备不支持手动曝光，保留自动曝光"
                    else -> "$lightingRationale → ISO $iso"
                },
                locked = exposureLocked || !manualExposure,
                changed = !exposureLocked && manualExposure && current.isoManual != iso
            ),
            AiAdviceItem(
                key = KEY_SHUTTER,
                label = "快门",
                before = currentEffShutter?.let { "1/$it" } ?: "AUTO",
                after = if (exposureLocked || !manualExposure) {
                    (currentEffShutter?.let { "1/$it" } ?: "AUTO")
                } else {
                    "1/$shutterDenom"
                },
                rationale = when {
                    exposureLocked -> "AE-L 已锁定，保留当前快门"
                    !manualExposure -> "设备不支持手动快门，保留自动"
                    else -> "$angleLabel · ${fps}fps" + if (lock180) " · 分母 = 帧率 × 2" else ""
                },
                locked = exposureLocked || !manualExposure,
                changed = !exposureLocked && manualExposure && currentEffShutter != shutterDenom
            ),
            AiAdviceItem(
                key = KEY_WB,
                label = "白平衡",
                before = current.wbKelvin?.let { "${it}K" } ?: "AWB",
                after = if (wbLocked) (current.wbKelvin?.let { "${it}K" } ?: "AWB") else "${kelvin}K",
                rationale = when {
                    current.awbLocked -> "WB-L 已锁定，保留当前白平衡"
                    !capabilities.manualWhiteBalanceSupported -> "设备不支持手动白平衡，保留 AWB"
                    else -> colorCastRationale(castBias, template, lighting, kelvin)
                },
                locked = wbLocked,
                changed = !wbLocked && current.wbKelvin != kelvin
            ),
            AiAdviceItem(
                key = KEY_EV,
                label = "曝光补偿",
                before = formatEv(current.evIndex),
                after = if (exposureLocked) formatEv(current.evIndex) else formatEv(ev),
                rationale = when {
                    exposureLocked -> "AE-L 已锁定，保留当前 EV"
                    manualExposure -> "$lightingRationale → ${formatEv(ev)}（恢复自动曝光时直接生效）"
                    else -> "$lightingRationale → ${formatEv(ev)}（自动曝光下生效）"
                },
                locked = exposureLocked,
                changed = !exposureLocked && current.evIndex != ev
            ),
            AiAdviceItem(
                key = KEY_FPS,
                label = "帧率",
                before = "${current.fps}fps",
                after = if (exposureLocked) "${current.fps}fps" else "${fps}fps",
                rationale = when {
                    exposureLocked -> "AE-L 已锁定，帧率随曝光三角保留"
                    motion == MotionZone.MOVING -> "$motionRationale → 60fps 便于升格慢放"
                    lighting == LightingZone.DARK -> "弱光优先进光量，保持 ${fps}fps"
                    else -> "$motionRationale → ${fps}fps 电影感"
                },
                locked = exposureLocked,
                changed = !exposureLocked && current.fps != fps
            ),
            AiAdviceItem(
                key = KEY_LUT,
                label = "影调",
                before = current.previewLut.displayName,
                after = lut.displayName,
                rationale = lutRationale,
                locked = false,
                changed = current.previewLut != lut
            ),
            AiAdviceItem(
                key = KEY_LOCK180,
                label = "快门角",
                before = if (current.shutterAngle180Lock) "180°锁" else "自由",
                after = when {
                    exposureLocked -> if (current.shutterAngle180Lock) "180°锁" else "自由"
                    !manualExposure -> "自由"
                    else -> if (effectiveLock180) "180°锁" else "自由"
                },
                rationale = when {
                    exposureLocked -> "AE-L 已锁定，快门角规则保留"
                    !manualExposure -> "设备不支持手动快门，无法锁定快门角"
                    userLocks180 -> "沿用你锁定的 180° 规则：1/${fps * 2}s"
                    effectiveLock180 -> "180° 快门角：分母 = ${fps} × 2"
                    else -> "$angleLabel，暂不锁定"
                },
                locked = exposureLocked || !manualExposure,
                changed = !exposureLocked && manualExposure && current.shutterAngle180Lock != effectiveLock180
            ),
            AiAdviceItem(
                key = KEY_STAB,
                label = "防抖",
                before = if (current.stabilizationEnabled) "开" else "关",
                after = if (stabilization) "开" else "关",
                rationale = when {
                    !stabSupported -> "设备未报告防抖能力，保持现状"
                    motion == MotionZone.MOVING -> "$motionRationale → 开启防抖"
                    else -> "画面平稳，保持防抖${if (stabilization) "开启" else "关闭"}"
                },
                locked = !stabSupported,
                changed = stabilization != current.stabilizationEnabled
            )
        )

        val reason = "${lighting.label}·${motion.label} · ${fps}fps · ISO $iso + 1/${shutterDenom}s · ${kelvin}K · ${lut.displayName}"

        return AiCameraAdvice(
            recommendedIso = iso,
            recommendedShutterDenom = shutterDenom,
            recommendedKelvin = kelvin,
            recommendedEvIndex = ev,
            recommendedLut = lut,
            reason = reason,
            recommendedFps = fps,
            recommended180Lock = effectiveLock180,
            recommendedStabilization = stabilization,
            lightingZone = lighting,
            motionZone = motion,
            evidenceSummary = buildEvidenceSummary(stable, template, slotShotType, shot),
            consistency = stable.consistency,
            sampleCount = stable.sampleCount,
            windowMs = stable.windowMs,
            items = items,
            manualExposureRecommended = manualExposure,
            manualWhiteBalanceRecommended = capabilities.manualWhiteBalanceSupported,
            shutterAngleLabel = angleLabel
        )
    }

    /**
     * 应用建议到当前设置：锁定项不覆盖；设备不支持手动曝光时回退为自动曝光 + EV。
     */
    fun applyAdvice(current: ProCameraSettings, advice: AiCameraAdvice): ProCameraAdviceApplyResult {
        val exposureLocked = current.aeLocked
        val applyManualExposure = advice.manualExposureRecommended && !exposureLocked
        val applyManualWb = advice.manualWhiteBalanceRecommended && !current.awbLocked

        val next = current.copy(
            enabled = true,
            isoManual = when {
                exposureLocked -> current.isoManual
                applyManualExposure -> advice.recommendedIso
                else -> null
            },
            shutterDenominator = when {
                exposureLocked -> current.shutterDenominator
                applyManualExposure -> advice.recommendedShutterDenom
                else -> null
            },
            evIndex = if (exposureLocked) current.evIndex else advice.recommendedEvIndex,
            wbKelvin = if (applyManualWb) advice.recommendedKelvin else current.wbKelvin,
            previewLut = advice.recommendedLut,
            fps = if (exposureLocked) current.fps else advice.recommendedFps,
            shutterAngle180Lock = if (exposureLocked) current.shutterAngle180Lock else advice.recommended180Lock,
            stabilizationEnabled = advice.recommendedStabilization
        )
        return ProCameraAdviceApplyResult(
            settings = next,
            appliedManualExposure = applyManualExposure,
            appliedManualWhiteBalance = applyManualWb,
            exposureLocked = exposureLocked,
            whiteBalanceLocked = current.awbLocked
        )
    }

    /** 恢复自动：曝光 / 白平衡回到 AE / AWB，解除 AE-L / WB-L / 180° 锁与影调。 */
    fun resetToAuto(current: ProCameraSettings): ProCameraSettings {
        return current.copy(
            isoManual = null,
            shutterDenominator = null,
            evIndex = 0,
            wbKelvin = null,
            shutterAngle180Lock = false,
            aeLocked = false,
            awbLocked = false,
            previewLut = ColorLutPreset.ORIGINAL
        )
    }

    /** 选择能保持 180° 规则的帧率：分母 = fps × 2 必须落在设备快门范围内。 */
    fun resolveShutterFor180(fps: Int, capabilities: CameraCapabilities): Int {
        val direct = fps * 2
        if (direct in capabilities.shutterDenomRange) return direct
        val alternative = capabilities.supportedFps
            .filter { it * 2 in capabilities.shutterDenomRange }
            .minByOrNull { abs(it - fps) }
        return (alternative ?: fps) * 2
    }

    fun shutterAngleDeg(fps: Int, shutterDenom: Int): Int {
        if (fps <= 0 || shutterDenom <= 0) return 180
        return (360f * fps / shutterDenom).roundToInt()
    }

    fun formatEv(ev: Int): String = if (ev > 0) "+$ev" else "$ev"

    private fun templateKelvinBase(template: SceneTemplate): Int = when (template) {
        SceneTemplate.FOOD_EXPLORE -> 5600
        SceneTemplate.CITY_TRAVEL -> 5500
        SceneTemplate.CAMPUS_EVENT -> 5200
        SceneTemplate.CUSTOM -> 5500
    }

    private fun resolveLut(template: SceneTemplate, lighting: LightingZone, shot: ShotType): ColorLutPreset {
        return when (template) {
            SceneTemplate.FOOD_EXPLORE -> ColorLutPreset.CAFE_WARM
            SceneTemplate.CITY_TRAVEL ->
                if (lighting == LightingZone.DARK) ColorLutPreset.CYBER_NIGHT else ColorLutPreset.FILM_DAILY
            SceneTemplate.CAMPUS_EVENT ->
                if (shot == ShotType.WIDE || shot == ShotType.TRANSITION) ColorLutPreset.FILM_DAILY else ColorLutPreset.CLEAN_PORTRAIT
            SceneTemplate.CUSTOM ->
                if (shot in PORTRAIT_SHOTS) ColorLutPreset.CLEAN_PORTRAIT else ColorLutPreset.FILM_DAILY
        }
    }

    private fun lightingRationale(lighting: LightingZone, luma: Int, over: Float, exposureScore: Int): String {
        val lumaText = if (luma >= 0) "亮度中位 $luma" else "曝光分 $exposureScore"
        return when (lighting) {
            LightingZone.DARK -> "弱光（$lumaText）需更多进光"
            LightingZone.BRIGHT -> "高光（$lumaText · 过曝 ${(over * 100f).roundToInt()}%）需压曝光"
            LightingZone.NORMAL -> "曝光正常（$lumaText · 过曝 ${(over * 100f).roundToInt()}%）"
        }
    }

    private fun colorCastRationale(
        castBias: Float?,
        template: SceneTemplate,
        lighting: LightingZone,
        kelvin: Int
    ): String {
        val castText = when {
            castBias == null -> "无色度样本"
            abs(castBias) < COLOR_CAST_NEUTRAL -> "画面色温中性"
            castBias >= COLOR_CAST_STRONG -> "画面明显偏暖 ${signedBiasText(castBias)}"
            castBias <= -COLOR_CAST_STRONG -> "画面明显偏冷 ${signedBiasText(castBias)}"
            castBias > 0f -> "画面轻微偏暖 ${signedBiasText(castBias)}"
            else -> "画面轻微偏冷 ${signedBiasText(castBias)}"
        }
        val darkText = if (lighting == LightingZone.DARK) " · 夜景偏冷" else ""
        return "$castText · ${template.displayName}基线 → ${kelvin}K$darkText"
    }

    /** 色偏指数文本（约 -100..+100），不依赖系统 Locale。 */
    fun signedBiasText(bias: Float): String {
        val pct = (bias * 100f).roundToInt()
        return if (pct >= 0) "+$pct" else "$pct"
    }

    private fun buildEvidenceSummary(
        stable: StableFrameMetrics,
        template: SceneTemplate,
        slotShotType: ShotType?,
        shot: ShotType
    ): String {
        val lumaText = if (stable.meanLumaMedian >= 0) "亮度${stable.meanLumaMedian}" else "曝光分${stable.exposureMedian}"
        val overText = "过曝${(stable.overexposedMedian * 100f).roundToInt()}%"
        val castText = when {
            stable.colorCastBiasMedian == null -> "无色度样本"
            abs(stable.colorCastBiasMedian) < COLOR_CAST_NEUTRAL -> "中性"
            stable.colorCastBiasMedian > 0f -> "偏暖${signedBiasText(stable.colorCastBiasMedian)}"
            else -> "偏冷${signedBiasText(stable.colorCastBiasMedian)}"
        }
        val slotText = if (slotShotType != null) " · 槽位${slotShotType.label}" else ""
        return "测光 $lumaText · $overText | 抖动 稳定${stable.stabilityMedian}" +
            " | 清晰${stable.sharpnessMedian} | 景别 ${shot.label}（${(stable.shotTypeAgreement * 100f).roundToInt()}%）" +
            " | 偏色 $castText | ${template.displayName}$slotText"
    }
}

/** 应用建议后的结果摘要，供 UI 提示哪些项被保留。 */
data class ProCameraAdviceApplyResult(
    val settings: ProCameraSettings,
    val appliedManualExposure: Boolean,
    val appliedManualWhiteBalance: Boolean,
    val exposureLocked: Boolean,
    val whiteBalanceLocked: Boolean
)
