package com.cuelens.app

import com.cuelens.app.edge.AdviceZone
import com.cuelens.app.edge.AiCameraAdviceEngine
import com.cuelens.app.edge.AiCameraMetricsWindow
import com.cuelens.app.edge.CameraCapabilities
import com.cuelens.app.edge.ProCameraController
import com.cuelens.app.edge.StableFrameMetrics
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.LightingZone
import com.cuelens.app.model.MotionZone
import com.cuelens.app.model.ProCameraSettings
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 「✨ AI 配参」纯规则引擎单测：同画面一致、场景变化合理变化、锁定项不覆盖、参数限定在设备能力范围内。
 */
class AiCameraAdviceEngineTest {

    private fun frame(
        luma: Int,
        stability: Int = 86,
        sharpness: Int = 72,
        over: Float = 0.02f,
        shot: ShotType = ShotType.MEDIUM,
        cast: Float? = 0.02f
    ): FrameMetrics {
        val exposure = (100 - abs(luma - 125) * 0.65f).roundToInt().coerceIn(5, 100)
        return FrameMetrics(
            sharpnessScore = sharpness,
            exposureScore = exposure,
            stabilityScore = stability,
            inferredShotType = shot,
            inferenceTimeMs = 6f,
            lumaHistogram = List(16) { 0.5f },
            overexposedRatio = over,
            meanLuma = luma,
            colorCastBias = cast
        )
    }

    private fun stableOf(
        frames: List<FrameMetrics>,
        startMs: Long = 10_000L,
        stepMs: Long = 250L
    ): StableFrameMetrics {
        val window = AiCameraMetricsWindow()
        frames.forEachIndexed { index, f -> window.add(startMs + index * stepMs, f) }
        return window.snapshot(startMs + stepMs * (frames.size - 1))
    }

    private fun normalScene(jitter: Int = 0): List<FrameMetrics> = List(6) { i ->
        frame(luma = 120 + ((i % 3) - 1) * jitter, stability = 86 + ((i % 2) * jitter), cast = 0.02f * (i % 2))
    }

    private val defaultSettings = ProCameraSettings(enabled = true)

    // ------------------------------------------------------------------
    // 1. 同画面 / 同模板 / 同设备能力 → 结果一致
    // ------------------------------------------------------------------

    @Test
    fun `same stable scene template and capabilities produce identical advice`() {
        val caps = CameraCapabilities.DEFAULT
        val a = AiCameraAdviceEngine.computeAdvice(stableOf(normalScene(jitter = 0)), SceneTemplate.CITY_TRAVEL, defaultSettings, caps)
        val b = AiCameraAdviceEngine.computeAdvice(stableOf(normalScene(jitter = 0)), SceneTemplate.CITY_TRAVEL, defaultSettings, caps)
        assertEquals(a, b)

        // 带轻微噪声（±3）的同一画面：中位数聚合后参数仍然一致
        val jittered = AiCameraAdviceEngine.computeAdvice(stableOf(normalScene(jitter = 3)), SceneTemplate.CITY_TRAVEL, defaultSettings, caps)
        assertEquals(a.recommendedIso, jittered.recommendedIso)
        assertEquals(a.recommendedShutterDenom, jittered.recommendedShutterDenom)
        assertEquals(a.recommendedKelvin, jittered.recommendedKelvin)
        assertEquals(a.recommendedEvIndex, jittered.recommendedEvIndex)
        assertEquals(a.recommendedFps, jittered.recommendedFps)
        assertEquals(a.recommendedLut, jittered.recommendedLut)
        assertEquals(a.recommended180Lock, jittered.recommended180Lock)
        assertEquals(a.lightingZone, jittered.lightingZone)
        assertEquals(a.motionZone, jittered.motionZone)
        assertTrue(a.sampleCount >= 5)
        assertTrue(a.consistency >= 70)
    }

    @Test
    fun `repeated taps on the same scene do not flip zones thanks to hysteresis`() {
        val boundaryScene = stableOf(List(6) { frame(luma = 80, stability = 76) })
        // 亮度 80 处于 DARK(70/84) 与 NORMAL 的滞回带内，稳定度 76 处于 MOVING(72/80) 的滞回带内
        assertEquals(LightingZone.DARK, AiCameraAdviceEngine.resolveLightingZone(boundaryScene, LightingZone.DARK))
        assertEquals(LightingZone.NORMAL, AiCameraAdviceEngine.resolveLightingZone(boundaryScene, LightingZone.NORMAL))
        assertEquals(MotionZone.MOVING, AiCameraAdviceEngine.resolveMotionZone(boundaryScene, MotionZone.MOVING))
        assertEquals(MotionZone.STEADY, AiCameraAdviceEngine.resolveMotionZone(boundaryScene, MotionZone.STEADY))

        // 越过滞回带才会切换
        val clearlyNormal = stableOf(List(6) { frame(luma = 95, stability = 90) })
        assertEquals(LightingZone.NORMAL, AiCameraAdviceEngine.resolveLightingZone(clearlyNormal, LightingZone.DARK))
        assertEquals(MotionZone.STEADY, AiCameraAdviceEngine.resolveMotionZone(clearlyNormal, MotionZone.MOVING))
        val clearlyDark = stableOf(List(6) { frame(luma = 60, stability = 60) })
        assertEquals(LightingZone.DARK, AiCameraAdviceEngine.resolveLightingZone(clearlyDark, LightingZone.NORMAL))
        assertEquals(MotionZone.MOVING, AiCameraAdviceEngine.resolveMotionZone(clearlyDark, MotionZone.STEADY))

        // 过曝比例优先判定为高光
        val blown = stableOf(List(6) { frame(luma = 240, over = 0.4f) })
        assertEquals(LightingZone.BRIGHT, AiCameraAdviceEngine.resolveLightingZone(blown, LightingZone.DARK))
    }

    // ------------------------------------------------------------------
    // 2. 场景明显变化 → 结果有依据地变化，且限定在标准档位
    // ------------------------------------------------------------------

    @Test
    fun `scene change produces explained and bounded parameter changes`() {
        val caps = CameraCapabilities.DEFAULT
        val dark = AiCameraAdviceEngine.computeAdvice(
            stableOf(List(6) { frame(luma = 45, stability = 88) }), SceneTemplate.CITY_TRAVEL, defaultSettings, caps
        )
        val bright = AiCameraAdviceEngine.computeAdvice(
            stableOf(List(6) { frame(luma = 150, over = 0.3f) }), SceneTemplate.CITY_TRAVEL, defaultSettings, caps
        )
        val moving = AiCameraAdviceEngine.computeAdvice(
            stableOf(List(6) { frame(luma = 120, stability = 60, shot = ShotType.TRANSITION) }), SceneTemplate.CITY_TRAVEL, defaultSettings, caps
        )

        assertEquals(LightingZone.DARK, dark.lightingZone)
        assertEquals(800, dark.recommendedIso)
        assertEquals(50, dark.recommendedShutterDenom)
        assertFalse(dark.recommended180Lock)
        assertEquals(1, dark.recommendedEvIndex)
        assertEquals(ColorLutPreset.CYBER_NIGHT, dark.recommendedLut)
        assertTrue("弱光应放宽快门角", dark.shutterAngleLabel.contains("弱光"))

        assertEquals(LightingZone.BRIGHT, bright.lightingZone)
        assertEquals(-1, bright.recommendedEvIndex)
        assertTrue("高光应压快门", bright.recommendedShutterDenom >= 250)
        assertTrue(bright.recommendedIso <= 100)
        assertFalse(bright.recommended180Lock)

        assertEquals(MotionZone.MOVING, moving.motionZone)
        assertEquals(60, moving.recommendedFps)
        assertEquals(120, moving.recommendedShutterDenom)
        assertTrue(moving.recommended180Lock)
        assertTrue("60fps 需提升 ISO 补偿进光", moving.recommendedIso >= 400)
        assertTrue(moving.recommendedStabilization)

        // 弱光优先保进光量：即使晃动也不提高帧率
        val darkMoving = AiCameraAdviceEngine.computeAdvice(
            stableOf(List(6) { frame(luma = 45, stability = 55) }), SceneTemplate.CITY_TRAVEL, defaultSettings, caps
        )
        assertEquals(30, darkMoving.recommendedFps)
        assertEquals(50, darkMoving.recommendedShutterDenom)
        assertTrue(darkMoving.recommendedStabilization)

        // 所有结果都在标准档位内
        listOf(dark, bright, moving, darkMoving).forEach { advice ->
            assertTrue(advice.recommendedIso in AiCameraAdviceEngine.STANDARD_ISO_STEPS)
            assertTrue(advice.recommendedShutterDenom in AiCameraAdviceEngine.STANDARD_SHUTTER_STEPS)
            assertTrue(advice.recommendedKelvin in AiCameraAdviceEngine.STANDARD_KELVIN_STEPS)
            assertTrue(advice.recommendedFps in AiCameraAdviceEngine.DEFAULT_FPS_STEPS)
            assertTrue(advice.items.size == 8)
            assertTrue(advice.evidenceSummary.contains("测光"))
            assertTrue(advice.evidenceSummary.contains("偏色"))
        }
    }

    @Test
    fun `advice card items expose before after rationale for every parameter`() {
        val current = ProCameraSettings(enabled = true, isoManual = 400, shutterDenominator = 250, wbKelvin = 6500, evIndex = 1, fps = 24)
        val advice = AiCameraAdviceEngine.computeAdvice(stableOf(normalScene()), SceneTemplate.FOOD_EXPLORE, current, CameraCapabilities.DEFAULT)
        val byKey = advice.items.associateBy { it.key }
        assertEquals("400", byKey.getValue(AiCameraAdviceEngine.KEY_ISO).before)
        assertEquals("200", byKey.getValue(AiCameraAdviceEngine.KEY_ISO).after)
        assertTrue(byKey.getValue(AiCameraAdviceEngine.KEY_ISO).changed)
        assertEquals("1/250", byKey.getValue(AiCameraAdviceEngine.KEY_SHUTTER).before)
        assertEquals("1/60", byKey.getValue(AiCameraAdviceEngine.KEY_SHUTTER).after)
        assertEquals("6500K", byKey.getValue(AiCameraAdviceEngine.KEY_WB).before)
        assertEquals("+1", byKey.getValue(AiCameraAdviceEngine.KEY_EV).before)
        assertEquals("0", byKey.getValue(AiCameraAdviceEngine.KEY_EV).after)
        assertEquals("24fps", byKey.getValue(AiCameraAdviceEngine.KEY_FPS).before)
        assertEquals("30fps", byKey.getValue(AiCameraAdviceEngine.KEY_FPS).after)
        assertEquals(ColorLutPreset.ORIGINAL.displayName, byKey.getValue(AiCameraAdviceEngine.KEY_LUT).before)
        assertEquals(ColorLutPreset.CAFE_WARM.displayName, byKey.getValue(AiCameraAdviceEngine.KEY_LUT).after)
        assertTrue(byKey.getValue(AiCameraAdviceEngine.KEY_LOCK180).rationale.contains("180°"))
        advice.items.forEach { item ->
            assertTrue("每项都应有依据说明: ${item.key}", item.rationale.isNotBlank())
            assertTrue(item.after.isNotBlank())
        }
    }

    // ------------------------------------------------------------------
    // 3. 锁定项不被覆盖
    // ------------------------------------------------------------------

    @Test
    fun `user locked items ae-l wb-l and 180 lock are never overridden`() {
        val locked = ProCameraSettings(
            enabled = true, isoManual = 400, shutterDenominator = 250, wbKelvin = 6500, evIndex = 2,
            fps = 24, shutterAngle180Lock = true, aeLocked = true, awbLocked = true
        )
        val advice = AiCameraAdviceEngine.computeAdvice(
            stableOf(List(6) { frame(luma = 45, stability = 60, cast = 0.3f) }), SceneTemplate.CITY_TRAVEL, locked, CameraCapabilities.DEFAULT
        )
        val byKey = advice.items.associateBy { it.key }
        listOf(
            AiCameraAdviceEngine.KEY_ISO, AiCameraAdviceEngine.KEY_SHUTTER, AiCameraAdviceEngine.KEY_EV,
            AiCameraAdviceEngine.KEY_FPS, AiCameraAdviceEngine.KEY_LOCK180, AiCameraAdviceEngine.KEY_WB
        ).forEach { key ->
            assertTrue("$key 应标记为锁定", byKey.getValue(key).locked)
            assertEquals("$key 锁定后不应变化", byKey.getValue(key).before, byKey.getValue(key).after)
        }

        val applied = AiCameraAdviceEngine.applyAdvice(locked, advice)
        assertEquals(400, applied.settings.isoManual)
        assertEquals(250, applied.settings.shutterDenominator)
        assertEquals(2, applied.settings.evIndex)
        assertEquals(6500, applied.settings.wbKelvin)
        assertEquals(24, applied.settings.fps)
        assertTrue(applied.settings.shutterAngle180Lock)
        assertTrue(applied.settings.aeLocked)
        assertTrue(applied.settings.awbLocked)
        assertTrue(applied.exposureLocked)
        assertTrue(applied.whiteBalanceLocked)
        // 影调与防抖不属于曝光 / 白平衡锁定，仍可应用
        assertEquals(advice.recommendedLut, applied.settings.previewLut)
    }

    @Test
    fun `180 shutter angle lock keeps denominator equal to fps times two`() {
        val caps = CameraCapabilities.DEFAULT
        val scenes = listOf(
            stableOf(normalScene()),
            stableOf(List(6) { frame(luma = 120, stability = 60, shot = ShotType.TRANSITION) }),
            stableOf(List(6) { frame(luma = 45) }),
            stableOf(List(6) { frame(luma = 150, over = 0.3f) })
        )
        for (fps in listOf(24, 30, 60)) {
            val locked = ProCameraSettings(enabled = true, fps = fps, shutterAngle180Lock = true, shutterDenominator = fps * 2)
            scenes.forEach { scene ->
                val advice = AiCameraAdviceEngine.computeAdvice(scene, SceneTemplate.CUSTOM, locked, caps)
                assertTrue(advice.recommended180Lock)
                assertEquals("帧率 ${advice.recommendedFps} 下快门分母必须 = 帧率 × 2", advice.recommendedFps * 2, advice.recommendedShutterDenom)
                assertTrue(advice.shutterAngleLabel.startsWith("180°"))
            }
        }
        assertEquals(180, AiCameraAdviceEngine.shutterAngleDeg(30, 60))
        assertEquals(216, AiCameraAdviceEngine.shutterAngleDeg(30, 50))
        assertEquals(43, AiCameraAdviceEngine.shutterAngleDeg(30, 250))
    }

    // ------------------------------------------------------------------
    // 4. 参数夹取在设备能力范围内
    // ------------------------------------------------------------------

    @Test
    fun `parameters are clamped to device capabilities and standard steps`() {
        val limited = CameraCapabilities(
            isoRange = IntRange(100, 3200),
            shutterDenomRange = IntRange(30, 500),
            evIndexRange = IntRange(-2, 2),
            supportedFps = listOf(30),
            kelvinRange = IntRange(3200, 6500)
        )
        val dark = AiCameraAdviceEngine.computeAdvice(
            stableOf(List(6) { frame(luma = 30) }), SceneTemplate.CITY_TRAVEL, defaultSettings, limited
        )
        assertEquals(1600, dark.recommendedIso)
        assertTrue(dark.recommendedIso in limited.isoRange)
        assertEquals(50, dark.recommendedShutterDenom)
        assertTrue(dark.recommendedShutterDenom in limited.shutterDenomRange)
        assertEquals(4800, dark.recommendedKelvin)
        assertTrue(dark.recommendedKelvin in limited.kelvinRange)

        val bright = AiCameraAdviceEngine.computeAdvice(
            stableOf(List(6) { frame(luma = 245, over = 0.6f) }), SceneTemplate.CUSTOM, defaultSettings, limited
        )
        assertEquals(500, bright.recommendedShutterDenom)
        assertEquals(100, bright.recommendedIso)
        assertEquals(-1, bright.recommendedEvIndex)

        // 设备不支持 60fps：帧率回退到 30fps，快门分母随之变为 60，仍满足 180° 规则
        val moving = AiCameraAdviceEngine.computeAdvice(
            stableOf(List(6) { frame(luma = 120, stability = 60, shot = ShotType.TRANSITION) }), SceneTemplate.CUSTOM, defaultSettings, limited
        )
        assertEquals(30, moving.recommendedFps)
        assertEquals(60, moving.recommendedShutterDenom)
        assertTrue(moving.recommended180Lock)

        // EV 超出设备索引范围时夹取
        val narrowEv = CameraCapabilities(evIndexRange = IntRange(0, 2))
        val brightNarrowEv = AiCameraAdviceEngine.computeAdvice(
            stableOf(List(6) { frame(luma = 245, over = 0.6f) }), SceneTemplate.CUSTOM, defaultSettings, narrowEv
        )
        assertEquals(0, brightNarrowEv.recommendedEvIndex)
    }

    @Test
    fun `device without manual exposure falls back to auto exposure with ev`() {
        val caps = CameraCapabilities(manualExposureSupported = false, manualWhiteBalanceSupported = false)
        val advice = AiCameraAdviceEngine.computeAdvice(stableOf(normalScene()), SceneTemplate.CITY_TRAVEL, defaultSettings, caps)
        assertFalse(advice.manualExposureRecommended)
        assertFalse(advice.manualWhiteBalanceRecommended)
        val byKey = advice.items.associateBy { it.key }
        assertTrue(byKey.getValue(AiCameraAdviceEngine.KEY_ISO).locked)
        assertTrue(byKey.getValue(AiCameraAdviceEngine.KEY_SHUTTER).locked)
        assertTrue(byKey.getValue(AiCameraAdviceEngine.KEY_WB).locked)
        assertEquals("AUTO", byKey.getValue(AiCameraAdviceEngine.KEY_ISO).after)

        val applied = AiCameraAdviceEngine.applyAdvice(ProCameraSettings(enabled = true, isoManual = 800, shutterDenominator = 50), advice)
        assertNull(applied.settings.isoManual)
        assertNull(applied.settings.shutterDenominator)
        assertNull(applied.settings.wbKelvin)
        assertFalse(applied.settings.shutterAngle180Lock)
        assertEquals(advice.recommendedEvIndex, applied.settings.evIndex)
        assertFalse(applied.appliedManualExposure)
    }

    @Test
    fun `denominator range is derived from camera2 exposure time range`() {
        // 最短曝光 100µs → 1/10000，最长 33ms → 1/30
        assertEquals(IntRange(30, 10000), ProCameraController.denominatorRangeFromExposureNs(100_000L, 33_000_000L))
        assertEquals(IntRange(30, 10000000), ProCameraController.denominatorRangeFromExposureNs(100L, 33_000_000L))
        assertEquals(IntRange(24, 2000), ProCameraController.denominatorRangeFromExposureNs(0L, 0L))
        assertEquals(IntRange(60, 8000), ProCameraController.denominatorRangeFromExposureNs(125_000L, 16_666_667L))
    }

    // ------------------------------------------------------------------
    // 5. 色偏 / 模板 / 槽位影响色温与影调
    // ------------------------------------------------------------------

    @Test
    fun `color cast drives kelvin in the neutralizing direction within standard steps`() {
        val neutral = AiCameraAdviceEngine.computeAdvice(stableOf(List(6) { frame(luma = 120, cast = 0.02f) }), SceneTemplate.CITY_TRAVEL, defaultSettings)
        val warm = AiCameraAdviceEngine.computeAdvice(stableOf(List(6) { frame(luma = 120, cast = 0.25f) }), SceneTemplate.CITY_TRAVEL, defaultSettings)
        val cool = AiCameraAdviceEngine.computeAdvice(stableOf(List(6) { frame(luma = 120, cast = -0.25f) }), SceneTemplate.CITY_TRAVEL, defaultSettings)
        assertEquals(5500, neutral.recommendedKelvin)
        assertTrue("画面偏暖应降低色温中和", warm.recommendedKelvin < neutral.recommendedKelvin)
        assertTrue("画面偏冷应提高色温中和", cool.recommendedKelvin > neutral.recommendedKelvin)
        assertTrue(warm.recommendedKelvin in AiCameraAdviceEngine.STANDARD_KELVIN_STEPS)
        assertTrue(cool.recommendedKelvin in AiCameraAdviceEngine.STANDARD_KELVIN_STEPS)
        assertTrue(warm.items.first { it.key == AiCameraAdviceEngine.KEY_WB }.rationale.contains("偏暖"))
        assertTrue(cool.items.first { it.key == AiCameraAdviceEngine.KEY_WB }.rationale.contains("偏冷"))
    }

    @Test
    fun `template lighting and slot shot type influence lut choice`() {
        val caps = CameraCapabilities.DEFAULT
        fun lutFor(template: SceneTemplate, scene: StableFrameMetrics, slot: ShotType? = null) =
            AiCameraAdviceEngine.computeAdvice(scene, template, defaultSettings, caps, slotShotType = slot).recommendedLut

        val normal = stableOf(normalScene())
        val dark = stableOf(List(6) { frame(luma = 45) })
        assertEquals(ColorLutPreset.CAFE_WARM, lutFor(SceneTemplate.FOOD_EXPLORE, normal))
        assertEquals(ColorLutPreset.FILM_DAILY, lutFor(SceneTemplate.CITY_TRAVEL, normal))
        assertEquals(ColorLutPreset.CYBER_NIGHT, lutFor(SceneTemplate.CITY_TRAVEL, dark))
        assertEquals(ColorLutPreset.FILM_DAILY, lutFor(SceneTemplate.CAMPUS_EVENT, normal, slot = ShotType.WIDE))
        assertEquals(ColorLutPreset.CLEAN_PORTRAIT, lutFor(SceneTemplate.CAMPUS_EVENT, normal, slot = ShotType.TALKING))
        assertEquals(ColorLutPreset.CLEAN_PORTRAIT, lutFor(SceneTemplate.CUSTOM, normal, slot = ShotType.CLOSE_UP))
        assertEquals(ColorLutPreset.FILM_DAILY, lutFor(SceneTemplate.CUSTOM, normal, slot = ShotType.WIDE))
        // 无槽位时退化为画面推断景别
        assertEquals(
            ColorLutPreset.CLEAN_PORTRAIT,
            lutFor(SceneTemplate.CUSTOM, stableOf(List(6) { frame(luma = 120, shot = ShotType.CLOSE_UP) }))
        )
    }

    // ------------------------------------------------------------------
    // 6. 时间窗聚合与恢复自动
    // ------------------------------------------------------------------

    @Test
    fun `metrics window aggregates medians and drops stale samples`() {
        val window = AiCameraMetricsWindow(windowMs = 1500L)
        val sharpness = listOf(40, 60, 80, 100)
        sharpness.forEachIndexed { i, s -> window.add(10_000L + i * 250L, frame(luma = 120, sharpness = s)) }
        val stable = window.snapshot(10_000L + 250L * 3)
        assertEquals(4, stable.sampleCount)
        assertEquals(70, stable.sharpnessMedian)
        assertEquals(750L, stable.windowMs)
        assertTrue(stable.shotTypeAgreement == 1f)
        assertTrue(stable.consistency >= 60)

        // 过期样本被剔除，空帧被忽略
        window.add(20_000L, frame(luma = 60, sharpness = 90))
        window.add(20_100L, FrameMetrics.empty())
        val refreshed = window.snapshot(20_100L)
        assertEquals(1, refreshed.sampleCount)
        assertEquals(60, refreshed.meanLumaMedian)
        assertEquals(90, refreshed.sharpnessMedian)
        assertTrue(refreshed.consistency < stable.consistency)

        // 抖动大的窗口一致性更低
        val steady = stableOf(List(8) { frame(luma = 120, stability = 90) })
        val shaky = stableOf(List(8) { i -> frame(luma = 120, stability = if (i % 2 == 0) 60 else 95) })
        assertTrue(shaky.consistency < steady.consistency)
        assertEquals(90, steady.stabilityMedian)
    }

    @Test
    fun `reset to auto clears manual exposure white balance and locks but keeps fps`() {
        val current = ProCameraSettings(
            enabled = true, isoManual = 800, shutterDenominator = 50, wbKelvin = 4400, evIndex = 1,
            shutterAngle180Lock = true, aeLocked = true, awbLocked = true, fps = 60,
            previewLut = ColorLutPreset.CYBER_NIGHT, stabilizationEnabled = false, resolutionLabel = "4K"
        )
        val reset = AiCameraAdviceEngine.resetToAuto(current)
        assertNull(reset.isoManual)
        assertNull(reset.shutterDenominator)
        assertNull(reset.wbKelvin)
        assertEquals(0, reset.evIndex)
        assertFalse(reset.shutterAngle180Lock)
        assertFalse(reset.aeLocked)
        assertFalse(reset.awbLocked)
        assertEquals(ColorLutPreset.ORIGINAL, reset.previewLut)
        assertEquals(60, reset.fps)
        assertEquals("4K", reset.resolutionLabel)
        assertFalse(reset.stabilizationEnabled)
    }

    @Test
    fun `legacy single frame entry still adapts to lighting and template`() {
        val dark = ProCameraController.computeAiCameraAdvice(
            FrameMetrics(sharpnessScore = 82, exposureScore = 40, stabilityScore = 85, inferredShotType = ShotType.WIDE, inferenceTimeMs = 12f),
            SceneTemplate.CITY_TRAVEL
        )
        assertEquals(800, dark.recommendedIso)
        assertEquals(50, dark.recommendedShutterDenom)
        assertEquals(ColorLutPreset.CYBER_NIGHT, dark.recommendedLut)
        assertEquals(LightingZone.DARK, dark.lightingZone)
        assertNotNull(dark.items.firstOrNull { it.key == AiCameraAdviceEngine.KEY_ISO })
    }
}
