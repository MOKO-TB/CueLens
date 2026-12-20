package com.cuelens.app.edge

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.RggbChannelVector
import android.os.StatFs
import android.util.Range
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import com.cuelens.app.model.AiCameraAdvice
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ProCameraSettings
import com.cuelens.app.model.SceneTemplate
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 电影级专业相机硬件控制与 AI 智能配参引擎（Blackmagic Cam / 飓风相机风格）：
 * 1. 基于 Camera2CameraControl + CaptureRequestOptions 实现真实 ISO / 快门速度 / 白平衡 K 值 / EV / 手动对焦控制；
 * 2. 提供剩余存储空间与可录时长估算（StatFs）；
 * 3. 提供一键「✨ AI 配参」：由 [AiCameraAdviceEngine] 基于时间窗聚合的真实画面证据推演电影曝光组合与 3D LUT 影调，
 *    本类只负责读取设备 Camera2 能力并下发参数。
 */
object ProCameraController {

    val isoPresets = listOf<Int?>(null) + AiCameraAdviceEngine.STANDARD_ISO_STEPS
    val shutterPresets = listOf<Int?>(null) + AiCameraAdviceEngine.STANDARD_SHUTTER_STEPS
    val kelvinPresets = listOf<Int?>(null) + AiCameraAdviceEngine.STANDARD_KELVIN_STEPS
    val evPresets = listOf(-4, -3, -2, -1, 0, 1, 2, 3, 4)
    val fpsPresets = AiCameraAdviceEngine.DEFAULT_FPS_STEPS
    val resolutionPresets = listOf("720P", "1080P", "4K")

    /**
     * 将 ProCameraSettings 下发给 CameraX boundCamera。
     * 所有硬件参数均带安全降级：不支持某种手动键值的机型会自动忽略该项，不引发崩溃。
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun applyProSettings(camera: Camera?, settings: ProCameraSettings) {
        if (camera == null) return

        runCatching {
            camera.cameraControl.enableTorch(settings.enabled && settings.torchEnabled)
        }

        // 基础 EV 补偿直接走 CameraX 标准接口，保证绝大多数 Android 设备兼容
        runCatching {
            val evState = camera.cameraInfo.exposureState
            if (evState.isExposureCompensationSupported) {
                val range: Range<Int> = evState.exposureCompensationRange
                val clamped = settings.evIndex.coerceIn(range.lower, range.upper)
                camera.cameraControl.setExposureCompensationIndex(clamped)
            }
        }

        val c2Control = runCatching { Camera2CameraControl.from(camera.cameraControl) }.getOrNull() ?: return
        if (!settings.enabled) {
            runCatching { c2Control.clearCaptureRequestOptions() }
            return
        }

        val builder = CaptureRequestOptions.Builder()

        // 0. 帧率 + 防抖 + AE/AWB 曝光/白平衡锁定
        val safeFps = settings.fps.coerceIn(24, 60)
        builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(safeFps, safeFps))
        builder.setCaptureRequestOption(
            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
            if (settings.stabilizationEnabled) {
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
            } else {
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            }
        )
        builder.setCaptureRequestOption(
            CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
            if (settings.stabilizationEnabled) {
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
            } else {
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF
            }
        )

        // 1. 曝光控制：若 180° 快门角锁开启或手动 ISO/快门任一项开启，切换 AE_MODE_OFF
        val effectiveShutterDenom = if (settings.shutterAngle180Lock) {
            safeFps * 2
        } else {
            settings.shutterDenominator
        }
        val manualExposure = settings.isoManual != null || effectiveShutterDenom != null
        if (manualExposure) {
            val iso = (settings.isoManual ?: 200).coerceIn(50, 6400)
            val denom = (effectiveShutterDenom ?: 60).coerceIn(24, 2000)
            val exposureNs = (1_000_000_000L / denom.toLong()).coerceAtLeast(100_000L)
            builder
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
                .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
        } else {
            builder
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, settings.aeLocked)
        }

        // 2. 白平衡色温（Kelvin -> RggbChannelVector）与 AWB-L 锁定
        val kelvin = settings.wbKelvin
        if (kelvin != null) {
            builder
                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                .setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS, kelvinToRggbGains(kelvin))
        } else {
            builder
                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, settings.awbLocked)
        }

        // 3. 手动对焦（diopters：0.0 = 无穷远，8.0~10.0 = 近距离微距）
        val focusDiopters = settings.focusDistance
        if (focusDiopters != null) {
            builder
                .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focusDiopters.coerceIn(0f, 10f))
        } else {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            )
        }

        runCatching { c2Control.setCaptureRequestOptions(builder.build()) }
    }

    /**
     * 色温 Kelvin 近似转换为纯 Kotlin RGB 增益三元组，方便 JVM 单元测试验证。
     */
    fun computeKelvinRgbGains(kelvin: Int): Triple<Float, Float, Float> {
        val temp = (kelvin.coerceIn(2000, 10000)) / 100.0
        val red = if (temp <= 66.0) {
            255.0
        } else {
            (329.698727446 * (temp - 60.0).pow(-0.1332047592)).coerceIn(0.0, 255.0)
        }
        val green = if (temp <= 66.0) {
            (99.4708025861 * kotlin.math.ln(temp) - 161.1195681661).coerceIn(0.0, 255.0)
        } else {
            (288.1221695283 * (temp - 60.0).pow(-0.0755148492)).coerceIn(0.0, 255.0)
        }
        val blue = if (temp >= 66.0) {
            255.0
        } else if (temp <= 19.0) {
            0.0
        } else {
            (138.5177312231 * kotlin.math.ln(temp - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
        }
        val baseG = (green / 255.0).coerceAtLeast(0.25)
        val rGain = ((red / 255.0) / baseG).toFloat().coerceIn(0.6f, 2.8f) * 1.15f
        val bGain = ((blue / 255.0) / baseG).toFloat().coerceIn(0.6f, 2.8f) * 1.15f
        return Triple(rGain, 1.0f, bGain)
    }

    /**
     * 色温 Kelvin 近似转换为 Camera2 RGGB 通道增益。
     */
    fun kelvinToRggbGains(kelvin: Int): RggbChannelVector {
        val (r, g, b) = computeKelvinRgbGains(kelvin)
        return RggbChannelVector(r, g, g, b)
    }

    /**
     * 估算可用存储空间（GB）及按 1080p ~18Mbps 码率估算剩余可录分钟数。
     */
    fun queryStorageSummary(context: Context): Pair<Int, Int> {
        return runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val stat = StatFs(dir.absolutePath)
            val freeBytes = stat.availableBytes
            val freeGb = (freeBytes / (1024L * 1024L * 1024L)).toInt().coerceAtLeast(1)
            // 18 Mbps ≈ 2.25 MB/s ≈ 135 MB/min
            val freeMin = (freeBytes / (135L * 1024L * 1024L)).toInt().coerceIn(1, 999)
            freeMin to freeGb
        }.getOrDefault(60 to 8)
    }

    /**
     * 读取当前 boundCamera 的 Camera2 实际能力（ISO / 曝光时间 / EV / 帧率 / 手动模式 / 防抖 / 锁定支持）。
     * 读取失败时回退到与历史行为一致的默认范围，保证离线可用且不崩溃。
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun readCameraCapabilities(camera: Camera?): CameraCapabilities {
        if (camera == null) return CameraCapabilities.DEFAULT
        return runCatching {
            val chars = Camera2CameraInfo.extractCameraCharacteristics(camera.cameraInfo)
            capabilitiesFromCharacteristics(chars)
        }.getOrDefault(CameraCapabilities.DEFAULT)
    }

    /**
     * 由 CameraCharacteristics 构造能力快照（公开以便真机调试与后续单测复用）。
     */
    fun capabilitiesFromCharacteristics(chars: CameraCharacteristics): CameraCapabilities {
        val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val exposureRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val evRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        val aeModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
        val awbModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
        val videoStabModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
        val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        return CameraCapabilities(
            isoRange = isoRange?.let { IntRange(it.lower, it.upper) } ?: IntRange(50, 6400),
            shutterDenomRange = exposureRange?.let { denominatorRangeFromExposureNs(it.lower, it.upper) }
                ?: IntRange(24, 2000),
            evIndexRange = evRange?.let { IntRange(it.lower, it.upper) } ?: IntRange(-4, 4),
            supportedFps = fpsRanges
                ?.mapNotNull { range -> range?.upper?.takeIf { it > 0 } }
                ?.distinct()
                ?.sorted()
                ?.ifEmpty { listOf(24, 30, 60) }
                ?: listOf(24, 30, 60),
            manualExposureSupported = aeModes?.contains(CaptureRequest.CONTROL_AE_MODE_OFF) ?: true,
            manualWhiteBalanceSupported = awbModes?.contains(CaptureRequest.CONTROL_AWB_MODE_OFF) ?: true,
            videoStabilizationSupported = videoStabModes?.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                ?: true,
            opticalStabilizationSupported = oisModes?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
                ?: true,
            aeLockAvailable = chars.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) ?: true,
            awbLockAvailable = chars.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) ?: true
        )
    }

    /**
     * 曝光时间范围（纳秒）→ 快门分母范围：分母 = 1e9 / 曝光时间。
     * 例：100ns~33ms → 1/10000 ~ 1/30 → 30..10000。
     */
    fun denominatorRangeFromExposureNs(minExposureNs: Long, maxExposureNs: Long): IntRange {
        if (minExposureNs <= 0L || maxExposureNs <= 0L) return IntRange(24, 2000)
        val denomMax = (1_000_000_000.0 / minExposureNs.toDouble()).roundToInt().coerceAtLeast(1)
        val denomMin = (1_000_000_000.0 / maxExposureNs.toDouble()).roundToInt().coerceAtLeast(1)
        return IntRange(minOf(denomMin, denomMax), maxOf(denomMin, denomMax))
    }

    /**
     * 单帧兼容入口：旧调用方与既有单测继续可用。
     * 新流程请使用 [AiCameraAdviceEngine.computeAdvice]（时间窗聚合 + 设备能力 + 用户锁定项）。
     */
    fun computeAiCameraAdvice(
        metrics: FrameMetrics,
        template: SceneTemplate
    ): AiCameraAdvice {
        return AiCameraAdviceEngine.computeAdvice(
            stable = StableFrameMetrics.fromSingle(metrics),
            template = template,
            current = ProCameraSettings(enabled = true),
            capabilities = CameraCapabilities.DEFAULT
        )
    }

    /**
     * 电影专业模式下用于 Compose `graphicsLayer` / 预览蒙层的实时影调预览色彩矩阵微调参数（tint + alpha）。
     */
    fun lutOverlayTint(preset: ColorLutPreset): Pair<Long, Float> {
        return when (preset) {
            ColorLutPreset.ORIGINAL -> 0x00000000L to 0f
            ColorLutPreset.FILM_DAILY -> 0xFF3E4A3DL to 0.14f
            ColorLutPreset.CLEAN_PORTRAIT -> 0xFFEAF2FFL to 0.12f
            ColorLutPreset.CYBER_NIGHT -> 0xFF0E7490L to 0.18f
            ColorLutPreset.CAFE_WARM -> 0xFFD97706L to 0.16f
        }
    }
}
