package com.cuelens.app

import com.cuelens.app.edge.CompositionSampler
import com.cuelens.app.edge.EdgeFrameAnalyzer
import com.cuelens.app.edge.FramingCoachEngine
import com.cuelens.app.edge.FramingCoachTracker
import com.cuelens.app.model.CoachAction
import com.cuelens.app.model.CoachHintKind
import com.cuelens.app.model.CoachTone
import com.cuelens.app.model.CompositionObservation
import com.cuelens.app.model.FrameEdge
import com.cuelens.app.model.FramingCoachInput
import com.cuelens.app.model.FramingCoachState
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.ThirdsPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 「AI 取景教练 2.0」JVM 单测（纯 Kotlin，无需设备）：
 * 构图采样器 → 规则引擎（水平 / 景别 / 三分线 / 边缘截断 / 头脚空间 / 画面过空 / 可见区域换算 / 镜像）
 * → 节流去抖状态机 → 与 EdgeFrameAnalyzer 的端到端衔接。
 */
class FramingCoachEngineTest {

    // ------------------------------------------------------------------
    // 测试夹具
    // ------------------------------------------------------------------

    private val w = EdgeFrameAnalyzer.SAMPLE_W
    private val h = EdgeFrameAnalyzer.SAMPLE_H

    private fun flatLuma(value: Int = 125): ByteArray = ByteArray(w * h) { value.toByte() }

    private fun lumaGrid(block: (x: Int, y: Int) -> Int): ByteArray =
        ByteArray(w * h) { idx -> block(idx % w, idx / w).coerceIn(0, 255).toByte() }

    /** 2×2 交替的轻纹理矩形，模拟有内部细节的主体。 */
    private fun texturedRect(img: ByteArray, x0: Int, y0: Int, x1: Int, y1: Int, a: Int, b: Int) {
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                if (x in 0 until w && y in 0 until h) {
                    img[y * w + x] = (if (((x / 2) + (y / 2)) % 2 == 0) a else b).toByte()
                }
            }
        }
    }

    private fun thirdBlockLuma(): ByteArray {
        val img = flatLuma(40)
        texturedRect(img, 6, 5, 13, 13, 190, 235)
        return img
    }

    private fun clippedLeftTopLuma(): ByteArray {
        val img = flatLuma(40)
        texturedRect(img, 0, 0, 9, 12, 190, 235)
        return img
    }

    private fun obs(
        cx: Float = 0.5f,
        cy: Float = 0.5f,
        left: Float = 0.36f,
        top: Float = 0.24f,
        right: Float = 0.64f,
        bottom: Float = 0.76f,
        confidence: Float = 0.85f,
        touchesLeft: Boolean = false,
        touchesRight: Boolean = false,
        touchesTop: Boolean = false,
        touchesBottom: Boolean = false,
        texture: Float = 0.55f,
        contrast: Float = 0.60f,
        aspect: Float = CompositionObservation.DEFAULT_FRAME_ASPECT
    ): CompositionObservation = CompositionObservation(
        subjectCenterX = cx,
        subjectCenterY = cy,
        subjectLeft = left,
        subjectTop = top,
        subjectRight = right,
        subjectBottom = bottom,
        subjectCoverage = 0.1f,
        confidence = confidence,
        touchesLeft = touchesLeft,
        touchesRight = touchesRight,
        touchesTop = touchesTop,
        touchesBottom = touchesBottom,
        textureLevel = texture,
        contrastSpan = contrast,
        frameAspectRatio = aspect
    )

    private fun input(
        observation: CompositionObservation? = null,
        inferred: ShotType = ShotType.MEDIUM,
        slot: ShotType? = null,
        tilt: Float = 0f,
        viewAspect: Float = 0f,
        mirror: Boolean = false
    ): FramingCoachInput = FramingCoachInput(
        observation = observation,
        inferredShotType = inferred,
        slotShotType = slot,
        horizonTiltDeg = tilt,
        viewAspectRatio = viewAspect,
        mirrorHorizontally = mirror
    )

    private fun hintsOf(state: FramingCoachState, kind: CoachHintKind) = state.hints.filter { it.kind == kind }

    private fun hintByKey(state: FramingCoachState, key: String) = state.hints.firstOrNull { it.key == key }

    private fun assertNear(expected: Float, actual: Float, delta: Float = 0.01f, message: String = "") {
        assertTrue("$message expected=$expected actual=$actual", abs(expected - actual) <= delta)
    }

    // ------------------------------------------------------------------
    // 1. 构图采样器（32×24 亮度网格，纯启发式）
    // ------------------------------------------------------------------

    @Test
    fun sampler_flatFrameReturnsZeroConfidenceObservation() {
        val observation = CompositionSampler.observe(flatLuma(125), w, h)
        assertNotNull(observation)
        observation!!
        assertEquals(0f, observation.confidence)
        assertEquals(0f, observation.textureLevel)
        assertEquals(0f, observation.contrastSpan)
        assertFalse(observation.fillsFrame)
        assertFalse(observation.touchesLeft || observation.touchesRight || observation.touchesTop || observation.touchesBottom)
        assertEquals(CompositionObservation.DEFAULT_FRAME_ASPECT, observation.frameAspectRatio)

        // EdgeFrameAnalyzer 的指标入口同样携带构图观察（旧字段保持不变）
        val metrics = EdgeFrameAnalyzer.extractMetricsFromLuma(flatLuma(125), w, h)
        assertNotNull(metrics.composition)
        assertEquals(0f, metrics.composition!!.confidence)
        assertEquals(125, metrics.meanLuma)
    }

    @Test
    fun sampler_rejectsInvalidInput() {
        assertNull(CompositionSampler.observe(ByteArray(10), 3, 3))
        assertNull(CompositionSampler.observe(ByteArray(20), w, h))
        assertNull(CompositionSampler.observe(ByteArray(w * h), 4, 3))
    }

    @Test
    fun sampler_locatesSubjectAtLeftThird() {
        val observation = CompositionSampler.observe(thirdBlockLuma(), w, h)
        assertNotNull(observation)
        observation!!
        assertTrue("左三分线附近的主体应有足够置信度", observation.confidence >= FramingCoachEngine.MIN_SUBJECT_CONFIDENCE)
        assertNear(0.30f, observation.subjectCenterX, 0.05f, "重心 X")
        assertTrue("重心 Y 应在上半部: ${observation.subjectCenterY}", observation.subjectCenterY in 0.30f..0.45f)
        assertTrue("外接框左沿: ${observation.subjectLeft}", observation.subjectLeft in 0.15f..0.25f)
        assertTrue("外接框右沿: ${observation.subjectRight}", observation.subjectRight in 0.40f..0.47f)
        assertFalse(observation.touchesLeft || observation.touchesRight || observation.touchesTop || observation.touchesBottom)
        assertFalse(observation.fillsFrame)
        assertTrue("纹理水平: ${observation.textureLevel}", observation.textureLevel in 0.20f..0.40f)
        assertTrue("动态范围: ${observation.contrastSpan}", observation.contrastSpan > 0.70f)
        assertTrue(observation.subjectCoverage > 0.01f)
    }

    @Test
    fun sampler_detectsClippedEdges() {
        val leftTop = CompositionSampler.observe(clippedLeftTopLuma(), w, h)!!
        assertTrue(leftTop.touchesLeft)
        assertTrue(leftTop.touchesTop)
        assertFalse(leftTop.touchesRight)
        assertFalse(leftTop.touchesBottom)
        assertTrue(leftTop.confidence >= FramingCoachEngine.MIN_SUBJECT_CONFIDENCE)
        assertTrue(leftTop.subjectLeft <= FramingCoachEngine.EDGE_TOUCH_MARGIN)
        assertTrue(leftTop.subjectTop <= FramingCoachEngine.EDGE_TOUCH_MARGIN)

        val rightImg = flatLuma(40)
        texturedRect(rightImg, 24, 6, 32, 17, 190, 235)
        val right = CompositionSampler.observe(rightImg, w, h)!!
        assertTrue(right.touchesRight)
        assertFalse(right.touchesLeft)
        assertTrue(right.subjectRight >= 1f - FramingCoachEngine.EDGE_TOUCH_MARGIN)
        assertTrue(right.confidence >= FramingCoachEngine.MIN_SUBJECT_CONFIDENCE)

        val bottomImg = flatLuma(40)
        texturedRect(bottomImg, 11, 20, 20, 24, 190, 235)
        val bottom = CompositionSampler.observe(bottomImg, w, h)!!
        assertTrue(bottom.touchesBottom)
        assertFalse(bottom.touchesTop)
        assertFalse(bottom.touchesLeft || bottom.touchesRight)
        assertTrue(bottom.confidence >= FramingCoachEngine.MIN_SUBJECT_CONFIDENCE)
    }

    @Test
    fun sampler_fullFramePatternIsTreatedAsFillingFrame() {
        val checker = lumaGrid { x, y -> if ((x + y) % 2 == 0) 210 else 40 }
        val observation = CompositionSampler.observe(checker, w, h)!!
        assertTrue("满屏周期纹理的外接框应铺满", observation.fillsFrame)
        assertTrue(observation.touchesLeft && observation.touchesRight && observation.touchesTop && observation.touchesBottom)
        assertTrue(
            "均匀纹理能量分散，置信度应低于主体阈值: ${observation.confidence}",
            observation.confidence < FramingCoachEngine.MIN_SUBJECT_CONFIDENCE
        )
    }

    @Test
    fun sampler_sparseLowContrastFrameReportsLowTexture() {
        val ramp = lumaGrid { _, y -> 60 + y * 4 }
        val observation = CompositionSampler.observe(ramp, w, h)!!
        assertTrue("纹理水平: ${observation.textureLevel}", observation.textureLevel in 0.05f..0.16f)
        assertTrue("动态范围: ${observation.contrastSpan}", observation.contrastSpan in 0.25f..0.40f)
        assertTrue(observation.confidence < FramingCoachEngine.EMPTY_CONFIDENCE_LIMIT)
        // 采样器 → 引擎：低纹理低对比且无明确主体 → 画面有点空的友好建议
        val state = FramingCoachEngine.evaluate(input(observation = observation, inferred = ShotType.MEDIUM))
        assertNotNull(hintByKey(state, "empty_sparse"))
        assertNull(hintsOf(state, CoachHintKind.COMPOSITION).firstOrNull())
    }

    @Test
    fun sampler_honorsFrameAspectRatioAndArbitraryGridSizes() {
        val portrait = CompositionSampler.observe(thirdBlockLuma(), w, h, frameAspectRatio = 9f / 16f)!!
        assertNear(9f / 16f, portrait.frameAspectRatio, 1e-4f)

        // 11×7 的非标准网格同样可用
        val small = ByteArray(11 * 7) { 50 }
        for (y in 2 until 5) for (x in 2 until 5) small[y * 11 + x] = if (((x / 2) + (y / 2)) % 2 == 0) 200.toByte() else 120.toByte()
        val observation = CompositionSampler.observe(small, 11, 7)
        assertNotNull(observation)
        assertTrue(observation!!.confidence > 0f)
        assertTrue(observation.subjectCenterX in 0.2f..0.8f)
    }

    // ------------------------------------------------------------------
    // 2. 方向映射（把采样网格摆正到显示方向）
    // ------------------------------------------------------------------

    @Test
    fun analyzer_rotationHelpersNormalizeAndComputeDisplaySize() {
        assertEquals(0, EdgeFrameAnalyzer.normalizeRotationDegrees(0))
        assertEquals(0, EdgeFrameAnalyzer.normalizeRotationDegrees(360))
        assertEquals(90, EdgeFrameAnalyzer.normalizeRotationDegrees(90))
        assertEquals(180, EdgeFrameAnalyzer.normalizeRotationDegrees(-180))
        assertEquals(270, EdgeFrameAnalyzer.normalizeRotationDegrees(-90))
        assertEquals(90, EdgeFrameAnalyzer.normalizeRotationDegrees(450))
        assertEquals(0, EdgeFrameAnalyzer.normalizeRotationDegrees(44))
        assertEquals(90, EdgeFrameAnalyzer.normalizeRotationDegrees(46))

        assertEquals(1920 to 1080, EdgeFrameAnalyzer.displaySizeForRotation(1920, 1080, 0))
        assertEquals(1080 to 1920, EdgeFrameAnalyzer.displaySizeForRotation(1920, 1080, 90))
        assertEquals(1920 to 1080, EdgeFrameAnalyzer.displaySizeForRotation(1920, 1080, 180))
        assertEquals(1080 to 1920, EdgeFrameAnalyzer.displaySizeForRotation(1920, 1080, 270))
    }

    @Test
    fun analyzer_rotationHelpersMapDisplayGridOntoSourcePixels() {
        val out = IntArray(2)
        // 源图 4×2（横），顺时针摆正 90° 后显示为 2×4（竖）
        val (dw, dh) = EdgeFrameAnalyzer.displaySizeForRotation(4, 2, 90)
        assertEquals(2, dw)
        assertEquals(4, dh)
        val seen = mutableSetOf<Pair<Int, Int>>()
        for (y in 0 until dh) {
            for (x in 0 until dw) {
                EdgeFrameAnalyzer.mapDisplayToSource((x + 0.5f) / dw, (y + 0.5f) / dh, 4, 2, 90, out)
                seen += out[0] to out[1]
            }
        }
        val allSource = (0 until 4).flatMap { sx -> (0 until 2).map { sy -> sx to sy } }.toSet()
        assertEquals("90° 旋转映射应为源像素的一一对应", allSource, seen)

        EdgeFrameAnalyzer.mapDisplayToSource(0.1f, 0.1f, 4, 2, 0, out)
        assertEquals(0, out[0]); assertEquals(0, out[1])
        EdgeFrameAnalyzer.mapDisplayToSource(0.9f, 0.9f, 4, 2, 0, out)
        assertEquals(3, out[0]); assertEquals(1, out[1])

        // 180°：显示左上来自源右下
        EdgeFrameAnalyzer.mapDisplayToSource(0.1f, 0.1f, 4, 2, 180, out)
        assertEquals(3, out[0]); assertEquals(1, out[1])
        // 90°：显示左上来自源左下 (sx=0, sy=1)
        EdgeFrameAnalyzer.mapDisplayToSource(0.1f, 0.1f, 4, 2, 90, out)
        assertEquals(0, out[0]); assertEquals(1, out[1])
        // 270°：显示左上来自源右上 (sx=3, sy=0)
        EdgeFrameAnalyzer.mapDisplayToSource(0.1f, 0.1f, 4, 2, 270, out)
        assertEquals(3, out[0]); assertEquals(0, out[1])
    }

    @Test
    fun analyzer_metricsCarryCompositionWithoutChangingLegacyScores() {
        val flat = flatLuma(125)
        val dark = flatLuma(6)
        val checker = lumaGrid { x, y -> if ((x + y) % 2 == 0) 210 else 40 }

        val flatMetrics = EdgeFrameAnalyzer.extractMetricsFromLuma(flat, w, h)
        val darkMetrics = EdgeFrameAnalyzer.extractMetricsFromLuma(dark, w, h)
        val sharpMetrics = EdgeFrameAnalyzer.extractMetricsFromLuma(checker, w, h)

        // 旧指标关系保持不变
        assertTrue(sharpMetrics.sharpnessScore > flatMetrics.sharpnessScore + 30)
        assertTrue(flatMetrics.exposureScore > darkMetrics.exposureScore + 40)

        // 新字段：构图观察随指标一并返回
        assertNotNull(flatMetrics.composition)
        assertNotNull(sharpMetrics.composition)
        assertEquals(0f, flatMetrics.composition!!.confidence)
        assertTrue(sharpMetrics.composition!!.fillsFrame)

        // 可指定显示宽高比（竖屏 9:16）与色偏
        val portrait = EdgeFrameAnalyzer.extractMetricsFromLuma(
            lumaData = thirdBlockLuma(), width = w, height = h, colorCastBias = 0.2f,
            frameAspectRatio = 9f / 16f
        )
        assertEquals(0.2f, portrait.colorCastBias)
        assertNear(9f / 16f, portrait.composition!!.frameAspectRatio, 1e-4f)
        assertTrue(portrait.composition!!.confidence >= FramingCoachEngine.MIN_SUBJECT_CONFIDENCE)
    }

    // ------------------------------------------------------------------
    // 3. 水平倾斜纠正方向
    // ------------------------------------------------------------------

    @Test
    fun engine_levelTiltReportsGoodHorizonHint() {
        val state = FramingCoachEngine.evaluate(input(tilt = 0f))
        val horizon = hintsOf(state, CoachHintKind.HORIZON).single()
        assertEquals("horizon_level", horizon.key)
        assertEquals(CoachTone.GOOD, horizon.tone)
        assertEquals(CoachAction.HOLD, horizon.action)
        assertEquals(0, horizon.tiltDeg)
        assertTrue(state.level)
        assertEquals(0f, state.tiltDeg)
    }

    @Test
    fun engine_positiveTiltAsksToRotateCounterClockwise() {
        // 正角：画面地平线右上翘（手机顺时针歪）→ 逆时针微转手机回正
        val state = FramingCoachEngine.evaluate(input(tilt = 4.2f))
        val horizon = hintsOf(state, CoachHintKind.HORIZON).single()
        assertEquals("horizon_tilt_right_up", horizon.key)
        assertEquals(CoachTone.WARN, horizon.tone)
        assertEquals(CoachAction.ROTATE_CCW, horizon.action)
        assertEquals(4, horizon.tiltDeg)
        assertTrue(horizon.headline.contains("右上翘"))
        assertTrue(horizon.headline.contains("4°"))
        assertTrue(horizon.headline.contains("逆时针"))
        assertFalse(state.level)
        assertEquals(4.2f, state.tiltDeg)
    }

    @Test
    fun engine_negativeTiltAsksToRotateClockwise() {
        val state = FramingCoachEngine.evaluate(input(tilt = -6.2f))
        val horizon = hintsOf(state, CoachHintKind.HORIZON).single()
        assertEquals("horizon_tilt_left_up", horizon.key)
        assertEquals(CoachTone.WARN, horizon.tone)
        assertEquals(CoachAction.ROTATE_CW, horizon.action)
        assertEquals(6, horizon.tiltDeg)
        assertTrue(horizon.headline.contains("左上翘"))
        assertTrue(horizon.headline.contains("顺时针"))
        assertFalse(state.level)
    }

    @Test
    fun engine_tiltDeadzoneBoundaryIsLevel() {
        assertTrue(FramingCoachEngine.evaluate(input(tilt = 2.5f)).level)
        assertTrue(FramingCoachEngine.evaluate(input(tilt = -2.5f)).level)
        val justOver = FramingCoachEngine.evaluate(input(tilt = 2.6f))
        assertFalse(justOver.level)
        assertEquals("horizon_tilt_right_up", hintsOf(justOver, CoachHintKind.HORIZON).single().key)
        assertEquals(3, hintsOf(justOver, CoachHintKind.HORIZON).single().tiltDeg)
    }

    @Test
    fun engine_tiltDegreeChangeKeepsStructuralKey() {
        val three = FramingCoachEngine.evaluate(input(tilt = 3.0f))
        val seven = FramingCoachEngine.evaluate(input(tilt = 7.0f))
        assertEquals("仅角度数值变化不应改变结构签名", three.structuralKey, seven.structuralKey)
        assertNotEquals(three.primary!!.headline, seven.primary!!.headline)
        assertNotEquals(three.structuralKey, FramingCoachEngine.evaluate(input(tilt = 0f)).structuralKey)
    }

    // ------------------------------------------------------------------
    // 4. 景别建议：槽位意图 × 推断景别
    // ------------------------------------------------------------------

    @Test
    fun engine_closeUpSlotSuggestsWalkingCloser() {
        for (inferred in listOf(ShotType.WIDE, ShotType.MEDIUM, ShotType.TALKING)) {
            val state = FramingCoachEngine.evaluate(input(inferred = inferred, slot = ShotType.CLOSE_UP))
            val shot = hintsOf(state, CoachHintKind.SHOT_SIZE).single()
            assertEquals("shot_closeup_step_closer", shot.key)
            assertEquals(CoachTone.TIP, shot.tone)
            assertEquals(CoachAction.STEP_CLOSER, shot.action)
            assertEquals(ShotType.CLOSE_UP, shot.suggestedShotType)
            assertTrue(shot.headline.contains("走近一点"))
            assertTrue(shot.headline.contains("特写"))
            assertEquals(shot, state.primary)
        }
        val matched = hintsOf(
            FramingCoachEngine.evaluate(input(inferred = ShotType.CLOSE_UP, slot = ShotType.CLOSE_UP)),
            CoachHintKind.SHOT_SIZE
        ).single()
        assertEquals("shot_closeup_ok", matched.key)
        assertEquals(CoachTone.GOOD, matched.tone)
        assertEquals(CoachAction.HOLD, matched.action)
    }

    @Test
    fun engine_wideSlotSuggestsSteppingBackWhenTooClose() {
        val tooClose = hintsOf(
            FramingCoachEngine.evaluate(input(inferred = ShotType.CLOSE_UP, slot = ShotType.WIDE)),
            CoachHintKind.SHOT_SIZE
        ).single()
        assertEquals("shot_wide_step_back", tooClose.key)
        assertEquals(CoachTone.TIP, tooClose.tone)
        assertEquals(CoachAction.STEP_BACK, tooClose.action)
        assertEquals(ShotType.WIDE, tooClose.suggestedShotType)
        assertTrue(tooClose.headline.contains("退后半步"))

        val medium = hintsOf(
            FramingCoachEngine.evaluate(input(inferred = ShotType.MEDIUM, slot = ShotType.WIDE)),
            CoachHintKind.SHOT_SIZE
        ).single()
        assertEquals("shot_wide_step_back_half", medium.key)
        assertEquals(CoachAction.STEP_BACK, medium.action)
        assertTrue(medium.headline.contains("再退后半步"))

        val matched = hintsOf(
            FramingCoachEngine.evaluate(input(inferred = ShotType.WIDE, slot = ShotType.WIDE)),
            CoachHintKind.SHOT_SIZE
        ).single()
        assertEquals("shot_wide_ok", matched.key)
        assertEquals(CoachTone.GOOD, matched.tone)
        assertEquals(CoachAction.HOLD, matched.action)
    }

    @Test
    fun engine_mediumSlotMatchesAndAdjusts() {
        fun shotOf(inferred: ShotType) = hintsOf(
            FramingCoachEngine.evaluate(input(inferred = inferred, slot = ShotType.MEDIUM)),
            CoachHintKind.SHOT_SIZE
        ).single()

        assertEquals("shot_medium_ok", shotOf(ShotType.MEDIUM).key)
        assertEquals(CoachTone.GOOD, shotOf(ShotType.MEDIUM).tone)
        assertEquals(CoachTone.GOOD, shotOf(ShotType.TALKING).tone)
        assertEquals(CoachTone.GOOD, shotOf(ShotType.INTERACTION).tone)

        val tooClose = shotOf(ShotType.CLOSE_UP)
        assertEquals("shot_medium_step_back", tooClose.key)
        assertEquals(CoachAction.STEP_BACK, tooClose.action)
        assertTrue(tooClose.headline.contains("退后半步"))
        assertEquals(ShotType.MEDIUM, tooClose.suggestedShotType)

        val tooFar = shotOf(ShotType.WIDE)
        assertEquals("shot_medium_step_closer", tooFar.key)
        assertEquals(CoachAction.STEP_CLOSER, tooFar.action)
        assertTrue(tooFar.headline.contains("走近一点"))
        assertEquals(ShotType.MEDIUM, tooFar.suggestedShotType)
    }

    @Test
    fun engine_talkingSlotAdvice() {
        fun shotOf(inferred: ShotType) = hintsOf(
            FramingCoachEngine.evaluate(input(inferred = inferred, slot = ShotType.TALKING)),
            CoachHintKind.SHOT_SIZE
        ).single()

        val matched = shotOf(ShotType.TALKING)
        assertEquals("shot_talking_ok", matched.key)
        assertEquals(CoachTone.GOOD, matched.tone)
        assertTrue(matched.headline.contains("看镜头"))

        val tooClose = shotOf(ShotType.CLOSE_UP)
        assertEquals("shot_talking_step_back", tooClose.key)
        assertEquals(CoachAction.STEP_BACK, tooClose.action)
        assertTrue(tooClose.headline.contains("退后半步"))

        for (inferred in listOf(ShotType.WIDE, ShotType.MEDIUM)) {
            val closer = shotOf(inferred)
            assertEquals("shot_talking_step_closer", closer.key)
            assertEquals(CoachAction.STEP_CLOSER, closer.action)
            assertTrue(closer.headline.contains("走近一点"))
        }
        // 自然互动中口述：不要求后退
        assertEquals(CoachTone.GOOD, shotOf(ShotType.INTERACTION).tone)
    }

    @Test
    fun engine_interactionSlotAdvice() {
        fun shotOf(inferred: ShotType) = hintsOf(
            FramingCoachEngine.evaluate(input(inferred = inferred, slot = ShotType.INTERACTION)),
            CoachHintKind.SHOT_SIZE
        ).single()

        assertEquals(CoachTone.GOOD, shotOf(ShotType.INTERACTION).tone)
        assertEquals(CoachTone.GOOD, shotOf(ShotType.MEDIUM).tone)

        val fromWide = shotOf(ShotType.WIDE)
        assertEquals("shot_interaction_step_closer", fromWide.key)
        assertEquals(CoachAction.STEP_CLOSER, fromWide.action)
        assertTrue(fromWide.headline.contains("走近一点"))

        val fromClose = shotOf(ShotType.CLOSE_UP)
        assertEquals("shot_interaction_step_back", fromClose.key)
        assertEquals(CoachAction.STEP_BACK, fromClose.action)
        assertTrue(fromClose.headline.contains("退后半步"))
        assertEquals(ShotType.INTERACTION, fromClose.suggestedShotType)

        val fromTalking = shotOf(ShotType.TALKING)
        assertEquals(CoachAction.STEP_BACK, fromTalking.action)
        assertTrue(fromTalking.headline.contains("退后半步"))
    }

    @Test
    fun engine_transitionSlotAndMovingFrameAdvice() {
        val matched = hintsOf(
            FramingCoachEngine.evaluate(input(inferred = ShotType.TRANSITION, slot = ShotType.TRANSITION)),
            CoachHintKind.SHOT_SIZE
        ).single()
        assertEquals("shot_transition_ok", matched.key)
        assertEquals(CoachTone.GOOD, matched.tone)

        val waiting = hintsOf(
            FramingCoachEngine.evaluate(input(inferred = ShotType.MEDIUM, slot = ShotType.TRANSITION)),
            CoachHintKind.SHOT_SIZE
        ).single()
        assertEquals("shot_transition_move", waiting.key)
        assertEquals(CoachTone.TIP, waiting.tone)
        assertEquals(CoachAction.HOLD, waiting.action)
        assertTrue(waiting.headline.contains("转场"))

        // 槽位要求稳定景别但画面正在移动：先稳住再拍，不误报景别偏差
        for (slot in listOf(ShotType.WIDE, ShotType.MEDIUM, ShotType.CLOSE_UP, ShotType.TALKING, ShotType.INTERACTION)) {
            val steady = hintsOf(
                FramingCoachEngine.evaluate(input(inferred = ShotType.TRANSITION, slot = slot)),
                CoachHintKind.SHOT_SIZE
            ).single()
            assertEquals("shot_hold_steady", steady.key)
            assertEquals(CoachTone.TIP, steady.tone)
            assertEquals(CoachAction.HOLD, steady.action)
            assertTrue(steady.headline.contains("先稳住"))
            assertEquals(slot, steady.suggestedShotType)
        }
    }

    @Test
    fun engine_freeModeUsesInferredShot() {
        val wide = hintsOf(
            FramingCoachEngine.evaluate(input(inferred = ShotType.WIDE, slot = null)),
            CoachHintKind.SHOT_SIZE
        ).single()
        assertEquals("shot_free_wide", wide.key)
        assertEquals(CoachTone.TIP, wide.tone)
        assertEquals(CoachAction.STEP_CLOSER, wide.action)
        assertEquals(ShotType.CLOSE_UP, wide.suggestedShotType)
        assertTrue(wide.headline.contains("走近一点"))

        val expectedKeys = mapOf(
            ShotType.MEDIUM to "shot_free_medium",
            ShotType.CLOSE_UP to "shot_free_closeup",
            ShotType.INTERACTION to "shot_free_interaction",
            ShotType.TALKING to "shot_free_talking",
            ShotType.TRANSITION to "shot_free_transition"
        )
        expectedKeys.forEach { (inferred, key) ->
            val shot = hintsOf(
                FramingCoachEngine.evaluate(input(inferred = inferred, slot = null)),
                CoachHintKind.SHOT_SIZE
            ).single()
            assertEquals(key, shot.key)
            assertEquals(CoachTone.GOOD, shot.tone)
            assertEquals(CoachAction.HOLD, shot.action)
        }
    }

    // ------------------------------------------------------------------
    // 5. 构图 / 三分线
    // ------------------------------------------------------------------

    @Test
    fun engine_thirdsCompositionIsGood() {
        val observation = obs(cx = 0.34f, cy = 0.34f, left = 0.24f, right = 0.50f, top = 0.24f, bottom = 0.46f)
        val state = FramingCoachEngine.evaluate(input(observation = observation, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM))
        val composition = hintsOf(state, CoachHintKind.COMPOSITION).single()
        assertEquals("composition_thirds_ok", composition.key)
        assertEquals(CoachTone.GOOD, composition.tone)
        assertEquals(CoachAction.HOLD, composition.action)
        assertEquals(ThirdsPoint.LEFT_TOP, composition.ruleOfThirds)
        assertTrue(composition.headline.contains("三分线"))
        assertTrue(state.subjectBoxVisible)
        assertNotNull(state.observation)
    }

    @Test
    fun engine_centeredCompositionDependsOnShotIntent() {
        val centered = obs(cx = 0.50f, cy = 0.50f, left = 0.36f, right = 0.64f, top = 0.30f, bottom = 0.70f)

        val talking = FramingCoachEngine.evaluate(input(observation = centered, inferred = ShotType.TALKING, slot = ShotType.TALKING))
        val talkingComp = hintsOf(talking, CoachHintKind.COMPOSITION).single()
        assertEquals("composition_center_ok", talkingComp.key)
        assertEquals(CoachTone.GOOD, talkingComp.tone)
        assertTrue(talkingComp.headline.contains("口述"))

        val closeUp = FramingCoachEngine.evaluate(input(observation = centered, inferred = ShotType.CLOSE_UP, slot = ShotType.CLOSE_UP))
        val closeComp = hintsOf(closeUp, CoachHintKind.COMPOSITION).single()
        assertEquals("composition_center_ok", closeComp.key)
        assertEquals(CoachTone.GOOD, closeComp.tone)

        // 中景 / 远景的居中主体：肯定稳定，同时温和建议可移到三分线交点
        val medium = FramingCoachEngine.evaluate(input(observation = centered, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM))
        val centerTip = hintsOf(medium, CoachHintKind.COMPOSITION).single()
        assertEquals("composition_center_tip", centerTip.key)
        assertEquals(CoachTone.TIP, centerTip.tone)
        assertEquals(CoachAction.MOVE_TO_THIRDS, centerTip.action)
        assertEquals(ThirdsPoint.LEFT_TOP, centerTip.ruleOfThirds)
        assertTrue(centerTip.headline.contains("居中"))
        assertTrue(centerTip.headline.contains("三分线"))

        val slightlyRight = FramingCoachEngine.evaluate(
            input(observation = centered.copy(subjectCenterX = 0.56f, subjectCenterY = 0.46f), inferred = ShotType.WIDE)
        )
        assertEquals(ThirdsPoint.RIGHT_TOP, hintsOf(slightlyRight, CoachHintKind.COMPOSITION).single().ruleOfThirds)
    }

    @Test
    fun engine_offsetSubjectSuggestsMovingToNearestThirds() {
        // (0.48, 0.72)：既不在居中区，也不在三分线容差内 → 最近交点为左下 (1/3, 2/3)
        val observation = obs(cx = 0.48f, cy = 0.72f, left = 0.34f, right = 0.62f, top = 0.52f, bottom = 0.86f)
        val state = FramingCoachEngine.evaluate(input(observation = observation, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM))
        val composition = hintsOf(state, CoachHintKind.COMPOSITION).single()
        assertEquals("composition_move_thirds", composition.key)
        assertEquals(CoachTone.TIP, composition.tone)
        assertEquals(CoachAction.MOVE_TO_THIRDS, composition.action)
        assertEquals(ThirdsPoint.LEFT_BOTTOM, composition.ruleOfThirds)
        assertTrue(composition.headline.contains("三分线"))
    }

    @Test
    fun engine_lowConfidenceOrFillingSubjectSkipsCompositionHints() {
        val lowConfidence = obs(confidence = 0.10f)
        val lowState = FramingCoachEngine.evaluate(input(observation = lowConfidence, inferred = ShotType.MEDIUM))
        assertTrue(hintsOf(lowState, CoachHintKind.COMPOSITION).isEmpty())
        assertFalse(lowState.subjectBoxVisible)

        // 主体外接框几乎铺满画面：大特写 / 满屏纹理，不做三分线、贴边、头脚空间提示
        val filling = obs(
            cx = 0.5f, cy = 0.5f, left = 0.04f, top = 0.04f, right = 0.96f, bottom = 0.96f,
            confidence = 0.9f, touchesLeft = true, touchesRight = true, touchesTop = true, touchesBottom = true
        )
        val fillState = FramingCoachEngine.evaluate(input(observation = filling, inferred = ShotType.WIDE, slot = ShotType.MEDIUM))
        assertTrue(hintsOf(fillState, CoachHintKind.COMPOSITION).isEmpty())
        assertTrue(hintsOf(fillState, CoachHintKind.EDGE_TRUNCATION).isEmpty())
        assertTrue(hintsOf(fillState, CoachHintKind.HEADROOM).isEmpty())
        assertFalse(fillState.subjectBoxVisible)
    }

    @Test
    fun engine_nearestThirdsPointTieBreaksDeterministically() {
        assertEquals(ThirdsPoint.LEFT_TOP, FramingCoachEngine.nearestThirdsPoint(0.5f, 0.5f))
        assertEquals(ThirdsPoint.RIGHT_TOP, FramingCoachEngine.nearestThirdsPoint(0.51f, 0.5f))
        assertEquals(ThirdsPoint.LEFT_TOP, FramingCoachEngine.nearestThirdsPoint(0.20f, 0.50f))
        assertEquals(ThirdsPoint.RIGHT_TOP, FramingCoachEngine.nearestThirdsPoint(0.80f, 0.50f))
        assertEquals(ThirdsPoint.LEFT_BOTTOM, FramingCoachEngine.nearestThirdsPoint(0.50f, 0.80f))
        assertEquals(ThirdsPoint.RIGHT_BOTTOM, FramingCoachEngine.nearestThirdsPoint(0.80f, 0.80f))
    }

    // ------------------------------------------------------------------
    // 6. 边缘截断
    // ------------------------------------------------------------------

    @Test
    fun engine_leftEdgeSubjectTriggersTruncationWarning() {
        val observation = obs(
            cx = 0.15f, cy = 0.50f, left = 0.03f, top = 0.26f, right = 0.30f, bottom = 0.74f,
            touchesLeft = true
        )
        val state = FramingCoachEngine.evaluate(input(observation = observation, inferred = ShotType.WIDE, slot = null))
        val edge = hintsOf(state, CoachHintKind.EDGE_TRUNCATION).single()
        assertEquals("edge_left", edge.key)
        assertEquals(CoachTone.WARN, edge.tone)
        assertEquals(CoachAction.PAN_LEFT, edge.action)
        assertEquals(setOf(FrameEdge.LEFT), edge.edges)
        assertTrue(edge.headline.contains("左缘"))
        assertTrue(edge.headline.contains("向左轻移"))
        assertEquals("贴边提醒应优先成为主提示", edge, state.primary)
        assertTrue(state.subjectBoxVisible)
    }

    @Test
    fun engine_mirrorFlipsGeometryAndEdgeDirection() {
        val observation = obs(
            cx = 0.15f, cy = 0.50f, left = 0.03f, top = 0.26f, right = 0.30f, bottom = 0.74f,
            touchesLeft = true
        )
        val mirrored = FramingCoachEngine.evaluate(
            input(observation = observation, inferred = ShotType.WIDE, slot = null, mirror = true)
        )
        val normalized = mirrored.observation!!
        assertNear(0.85f, normalized.subjectCenterX, 1e-4f, "镜像后重心")
        assertNear(0.70f, normalized.subjectLeft, 1e-4f, "镜像后左沿")
        assertNear(0.97f, normalized.subjectRight, 1e-4f, "镜像后右沿")
        assertTrue(normalized.touchesRight)
        assertFalse(normalized.touchesLeft)
        val edge = hintsOf(mirrored, CoachHintKind.EDGE_TRUNCATION).single()
        assertEquals("edge_right", edge.key)
        assertEquals(CoachAction.PAN_RIGHT, edge.action)
        assertEquals(setOf(FrameEdge.RIGHT), edge.edges)
        assertTrue(edge.headline.contains("右缘"))
        assertTrue(edge.headline.contains("向右轻移"))
    }

    @Test
    fun engine_rightEdgeAndBothEdgesRules() {
        val rightObs = obs(cx = 0.85f, cy = 0.5f, left = 0.70f, right = 0.97f, top = 0.26f, bottom = 0.74f, touchesRight = true)
        val rightState = FramingCoachEngine.evaluate(input(observation = rightObs, inferred = ShotType.MEDIUM))
        val rightEdge = hintsOf(rightState, CoachHintKind.EDGE_TRUNCATION).single()
        assertEquals("edge_right", rightEdge.key)
        assertEquals(CoachAction.PAN_RIGHT, rightEdge.action)
        assertEquals(setOf(FrameEdge.RIGHT), rightEdge.edges)

        val bothObs = obs(
            cx = 0.5f, cy = 0.5f, left = 0.02f, right = 0.98f, top = 0.25f, bottom = 0.75f,
            touchesLeft = true, touchesRight = true
        )
        val bothState = FramingCoachEngine.evaluate(input(observation = bothObs, inferred = ShotType.MEDIUM))
        val bothEdge = hintsOf(bothState, CoachHintKind.EDGE_TRUNCATION).single()
        assertEquals("edge_both_sides", bothEdge.key)
        assertEquals(CoachAction.STEP_BACK, bothEdge.action)
        assertEquals(setOf(FrameEdge.LEFT, FrameEdge.RIGHT), bothEdge.edges)
        assertTrue(bothEdge.headline.contains("退后半步"))
    }

    @Test
    fun engine_edgeWarningSkippedForCloseUpTalkingTransitionAndLowConfidence() {
        val leftObs = obs(cx = 0.15f, cy = 0.5f, left = 0.03f, right = 0.30f, top = 0.26f, bottom = 0.74f, touchesLeft = true)
        for (inferred in listOf(ShotType.CLOSE_UP, ShotType.TALKING, ShotType.TRANSITION)) {
            val state = FramingCoachEngine.evaluate(input(observation = leftObs, inferred = inferred, slot = null))
            assertTrue("$inferred 不应触发左右截断提醒", hintsOf(state, CoachHintKind.EDGE_TRUNCATION).isEmpty())
        }
        // 中景 / 互动 / 远景仍会提醒
        for (inferred in listOf(ShotType.WIDE, ShotType.MEDIUM, ShotType.INTERACTION)) {
            val state = FramingCoachEngine.evaluate(input(observation = leftObs, inferred = inferred, slot = null))
            assertEquals("edge_left", hintsOf(state, CoachHintKind.EDGE_TRUNCATION).single().key)
        }
        val lowConfidence = leftObs.copy(confidence = 0.1f)
        val lowState = FramingCoachEngine.evaluate(input(observation = lowConfidence, inferred = ShotType.MEDIUM))
        assertTrue(hintsOf(lowState, CoachHintKind.EDGE_TRUNCATION).isEmpty())
    }

    // ------------------------------------------------------------------
    // 7. 头脚空间
    // ------------------------------------------------------------------

    @Test
    fun engine_tightTopHeadroomWarnsToTiltUp() {
        val topTouching = obs(cx = 0.5f, cy = 0.42f, left = 0.34f, right = 0.66f, top = 0.041f, bottom = 0.72f, touchesTop = true)
        val state = FramingCoachEngine.evaluate(input(observation = topTouching, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM))
        val spacing = hintsOf(state, CoachHintKind.HEADROOM).single()
        assertEquals("headroom_tight_top", spacing.key)
        assertEquals(CoachTone.WARN, spacing.tone)
        assertEquals(CoachAction.TILT_UP, spacing.action)
        assertEquals(setOf(FrameEdge.TOP), spacing.edges)
        assertTrue(spacing.headline.contains("顶部空间"))
        assertTrue(spacing.headline.contains("上抬"))
        assertEquals("顶部过紧应先于景别 / 构图提示", spacing, state.primary)

        // 未贴边标记但留白已 ≤ 0.05 同样视为过紧
        val tightNoFlag = obs(cx = 0.5f, cy = 0.42f, left = 0.34f, right = 0.66f, top = 0.045f, bottom = 0.72f)
        val tightState = FramingCoachEngine.evaluate(input(observation = tightNoFlag, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM))
        assertEquals("headroom_tight_top", hintsOf(tightState, CoachHintKind.HEADROOM).single().key)
    }

    @Test
    fun engine_looseTopHeadroomOnlyForPersonContexts() {
        val highSky = obs(
            cx = 0.42f, cy = 0.68f, left = 0.30f, right = 0.56f, top = 0.50f, bottom = 0.86f,
            confidence = 0.85f, texture = 0.5f, contrast = 0.6f
        )
        val talking = FramingCoachEngine.evaluate(input(observation = highSky, inferred = ShotType.TALKING, slot = ShotType.TALKING))
        val loose = hintByKey(talking, "headroom_loose_top")
        assertNotNull(loose)
        assertEquals(CoachTone.TIP, loose!!.tone)
        assertEquals(CoachAction.TILT_DOWN, loose.action)
        assertEquals(setOf(FrameEdge.TOP), loose.edges)
        assertTrue(loose.headline.contains("上方留白"))

        // 口述槽位 + 画面推断为中景（人物向）也算人物语境
        val talkingSlot = FramingCoachEngine.evaluate(input(observation = highSky, inferred = ShotType.MEDIUM, slot = ShotType.TALKING))
        assertNotNull(hintByKey(talkingSlot, "headroom_loose_top"))

        // 远景 / 特写 / 纯中景不提示「上方留白偏多」
        val wideState = FramingCoachEngine.evaluate(input(observation = highSky, inferred = ShotType.WIDE, slot = ShotType.WIDE))
        assertNull(hintByKey(wideState, "headroom_loose_top"))
        val closeUpState = FramingCoachEngine.evaluate(input(observation = highSky, inferred = ShotType.CLOSE_UP, slot = ShotType.CLOSE_UP))
        assertNull(hintByKey(closeUpState, "headroom_loose_top"))
        val mediumWide = FramingCoachEngine.evaluate(input(observation = highSky, inferred = ShotType.WIDE, slot = ShotType.MEDIUM))
        assertNull(hintByKey(mediumWide, "headroom_loose_top"))
        val mediumTalking = FramingCoachEngine.evaluate(input(observation = highSky, inferred = ShotType.TALKING, slot = ShotType.MEDIUM))
        assertNotNull(hintByKey(mediumTalking, "headroom_loose_top"))
    }

    @Test
    fun engine_tightFootroomWarnsUnlessCloseUp() {
        val bottomCut = obs(cx = 0.5f, cy = 0.62f, left = 0.34f, right = 0.66f, top = 0.30f, bottom = 0.96f, touchesBottom = true)
        val medium = FramingCoachEngine.evaluate(input(observation = bottomCut, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM))
        val foot = hintByKey(medium, "footroom_tight")
        assertNotNull(foot)
        assertEquals(CoachTone.WARN, foot!!.tone)
        assertEquals(CoachAction.STEP_BACK, foot.action)
        assertEquals(setOf(FrameEdge.BOTTOM), foot.edges)
        assertTrue(foot.headline.contains("下方空间"))
        assertTrue(foot.headline.contains("退后半步"))

        // 特写画面底部裁切属正常景别
        val closeUp = FramingCoachEngine.evaluate(input(observation = bottomCut, inferred = ShotType.CLOSE_UP, slot = ShotType.CLOSE_UP))
        assertNull(hintByKey(closeUp, "footroom_tight"))
        val mediumSlotCloseFrame = FramingCoachEngine.evaluate(input(observation = bottomCut, inferred = ShotType.CLOSE_UP, slot = ShotType.MEDIUM))
        assertNull(hintByKey(mediumSlotCloseFrame, "footroom_tight"))
    }

    @Test
    fun engine_headroomSkippedForLowConfidenceAndFillsFrame() {
        val low = obs(top = 0.02f, bottom = 0.5f, touchesTop = true, confidence = 0.1f)
        val lowState = FramingCoachEngine.evaluate(input(observation = low, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM))
        assertTrue(hintsOf(lowState, CoachHintKind.HEADROOM).isEmpty())
    }

    // ------------------------------------------------------------------
    // 8. 画面过空 / 近乎纯色
    // ------------------------------------------------------------------

    @Test
    fun engine_nearlyBlankFrameWarnsAboutOcclusion() {
        val blank = CompositionObservation(textureLevel = 0.02f, contrastSpan = 0.04f, confidence = 0f)
        val state = FramingCoachEngine.evaluate(input(observation = blank, inferred = ShotType.MEDIUM))
        val empty = hintsOf(state, CoachHintKind.EMPTY_FRAME).single()
        assertEquals("empty_nearly_blank", empty.key)
        assertEquals(CoachTone.WARN, empty.tone)
        assertEquals(CoachAction.NONE, empty.action)
        assertTrue(empty.headline.contains("遮挡"))
        assertEquals("近乎纯色应先于景别 / 水平提示", empty, state.primary)
        assertFalse(state.subjectBoxVisible)

        // 真实纯色采样帧同样触发
        val flatObs = CompositionSampler.observe(flatLuma(90), w, h)!!
        val flatState = FramingCoachEngine.evaluate(input(observation = flatObs, inferred = ShotType.MEDIUM))
        assertEquals("empty_nearly_blank", hintsOf(flatState, CoachHintKind.EMPTY_FRAME).single().key)
    }

    @Test
    fun engine_sparseFrameSuggestsCloserOrForeground() {
        val sparse = CompositionObservation(textureLevel = 0.10f, contrastSpan = 0.30f, confidence = 0.10f)
        val state = FramingCoachEngine.evaluate(input(observation = sparse, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM))
        val empty = hintsOf(state, CoachHintKind.EMPTY_FRAME).single()
        assertEquals("empty_sparse", empty.key)
        assertEquals(CoachTone.TIP, empty.tone)
        assertEquals(CoachAction.STEP_CLOSER, empty.action)
        assertTrue(empty.headline.contains("空"))
        assertTrue(empty.headline.contains("走近一点"))

        // 边界：纹理足够 / 对比足够 / 已有一定主体置信度 → 不提示过空
        val textured = sparse.copy(textureLevel = 0.17f)
        assertNull(hintsOf(FramingCoachEngine.evaluate(input(observation = textured)), CoachHintKind.EMPTY_FRAME).firstOrNull())
        val contrasted = sparse.copy(contrastSpan = 0.41f)
        assertNull(hintsOf(FramingCoachEngine.evaluate(input(observation = contrasted)), CoachHintKind.EMPTY_FRAME).firstOrNull())
        val subjectish = sparse.copy(confidence = 0.25f)
        assertNull(hintsOf(FramingCoachEngine.evaluate(input(observation = subjectish)), CoachHintKind.EMPTY_FRAME).firstOrNull())
    }

    // ------------------------------------------------------------------
    // 9. 优先级 / 条数上限 / 确定性
    // ------------------------------------------------------------------

    @Test
    fun engine_returnsAtMostThreeHintsOrderedByPriority() {
        val crowded = obs(
            cx = 0.15f, cy = 0.45f, left = 0.03f, top = 0.04f, right = 0.30f, bottom = 0.80f,
            touchesLeft = true, touchesTop = true, confidence = 0.9f
        )
        val state = FramingCoachEngine.evaluate(
            input(observation = crowded, inferred = ShotType.WIDE, slot = ShotType.CLOSE_UP, tilt = 5f)
        )
        assertEquals(FramingCoachEngine.MAX_HINTS, state.hints.size)
        assertEquals(listOf("edge_left", "headroom_tight_top", "horizon_tilt_right_up"), state.hints.map { it.key })
        assertTrue("提示应按优先级升序", state.hints.zipWithNext().all { (a, b) -> a.priority <= b.priority })
        assertEquals("edge_left", state.primary!!.key)
        // 被挤出前 3 的景别 / 构图建议不应出现在输出中
        assertTrue(hintsOf(state, CoachHintKind.SHOT_SIZE).isEmpty())
        assertTrue(hintsOf(state, CoachHintKind.COMPOSITION).isEmpty())
    }

    @Test
    fun engine_allGoodStateShowsPositiveFeedback() {
        val observation = obs(cx = 0.34f, cy = 0.34f, left = 0.24f, right = 0.50f, top = 0.24f, bottom = 0.46f)
        val state = FramingCoachEngine.evaluate(
            input(observation = observation, inferred = ShotType.CLOSE_UP, slot = ShotType.CLOSE_UP, tilt = 0f)
        )
        assertEquals(3, state.hints.size)
        assertTrue(state.hints.all { it.tone == CoachTone.GOOD })
        assertEquals(listOf("shot_closeup_ok", "composition_thirds_ok", "horizon_level"), state.hints.map { it.key })
        assertEquals(CoachHintKind.SHOT_SIZE, state.primary!!.kind)
        assertTrue(state.hints.all { it.headline.isNotBlank() })
    }

    @Test
    fun engine_isDeterministicAndHintsWellFormed() {
        val fixtures = listOf(
            input(observation = thirdBlockObservation(), inferred = ShotType.WIDE, slot = ShotType.CLOSE_UP, tilt = 4f),
            input(observation = obs(cx = 0.34f, cy = 0.34f), inferred = ShotType.TALKING, slot = ShotType.TALKING, tilt = 0f),
            input(observation = obs(cx = 0.85f, cy = 0.5f, left = 0.7f, right = 0.97f, touchesRight = true), inferred = ShotType.MEDIUM, tilt = -3f),
            input(observation = CompositionObservation(textureLevel = 0.01f, contrastSpan = 0.01f), inferred = ShotType.WIDE, tilt = 0f),
            input(observation = null, inferred = ShotType.TRANSITION, slot = ShotType.TRANSITION, tilt = 0.5f)
        )
        fixtures.forEach { fixture ->
            val a = FramingCoachEngine.evaluate(fixture)
            val b = FramingCoachEngine.evaluate(fixture)
            assertEquals(a, b)
            assertTrue(a.hints.size in 1..FramingCoachEngine.MAX_HINTS)
            assertEquals("提示 key 不应重复", a.hints.size, a.hints.map { it.key }.toSet().size)
            a.hints.forEach { hint ->
                assertTrue("短文案不能为空", hint.headline.isNotBlank())
                assertTrue("短文案应保持简短: ${hint.headline}", hint.headline.length <= 28)
                if (hint.tone == CoachTone.WARN) assertTrue(hint.key != "horizon_level")
            }
        }
    }

    // ------------------------------------------------------------------
    // 10. 分析帧 → 取景视图可见区域换算（居中裁切）
    // ------------------------------------------------------------------

    @Test
    fun engine_mapsAnalysisFrameIntoVisiblePreviewCrop() {
        // 竖屏手机：分析帧显示比例 3:4（0.75），取景视图 9:16（0.5625）→ 左右各裁掉 12.5%
        val source = obs(
            cx = 0.50f, cy = 0.50f, left = 0.20f, top = 0.20f, right = 0.55f, bottom = 0.70f,
            confidence = 0.85f, aspect = 0.75f
        )
        val state = FramingCoachEngine.evaluate(
            input(observation = source, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM, viewAspect = 0.5625f)
        )
        val normalized = state.observation!!
        assertNear(0.10f, normalized.subjectLeft, 1e-3f, "左沿")
        assertNear(0.5667f, normalized.subjectRight, 1e-3f, "右沿")
        assertNear(0.20f, normalized.subjectTop, 1e-3f, "上沿")
        assertNear(0.70f, normalized.subjectBottom, 1e-3f, "下沿")
        assertNear(0.50f, normalized.subjectCenterX, 1e-3f, "重心 X")
        assertFalse(normalized.touchesLeft || normalized.touchesRight || normalized.touchesTop || normalized.touchesBottom)
        assertNear(0.5625f, normalized.frameAspectRatio, 1e-5f)
        assertTrue(state.subjectBoxVisible)
    }

    @Test
    fun engine_analysisEdgeOutsidePreviewCropCountsAsVisibleEdgeTruncation() {
        // 主体贴着分析帧左缘（x=0.03），在 9:16 可见区域里左沿为负 → 裁切后即贴可见画面左缘
        val source = obs(
            cx = 0.16f, cy = 0.50f, left = 0.03f, top = 0.25f, right = 0.30f, bottom = 0.75f,
            confidence = 0.85f, aspect = 0.75f
        )
        val state = FramingCoachEngine.evaluate(
            input(observation = source, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM, viewAspect = 0.5625f)
        )
        val normalized = state.observation!!
        assertTrue(normalized.touchesLeft)
        assertFalse(normalized.touchesRight)
        assertEquals(0f, normalized.subjectLeft)
        assertNear(0.0467f, normalized.subjectCenterX, 1e-3f)
        assertNear(0.2333f, normalized.subjectRight, 1e-3f)
        val edge = hintsOf(state, CoachHintKind.EDGE_TRUNCATION).single()
        assertEquals("edge_left", edge.key)
        assertEquals(CoachAction.PAN_LEFT, edge.action)
    }

    @Test
    fun engine_wideLandscapeViewCropsTopAndBottomAndNormalizesThirds() {
        // 平板横屏：分析帧 4:3（1.3333），取景视图 16:10（1.6）→ 上下各裁掉约 8.33%
        val source = obs(
            cx = 0.40f, cy = 0.40f, left = 0.30f, top = 0.06f, right = 0.60f, bottom = 0.80f,
            confidence = 0.85f, aspect = 4f / 3f
        )
        val state = FramingCoachEngine.evaluate(
            input(observation = source, inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM, viewAspect = 1.6f)
        )
        val normalized = state.observation!!
        assertNear(0f, normalized.subjectTop, 1e-3f, "上沿应被夹到 0")
        assertNear(0.86f, normalized.subjectBottom, 1e-2f, "下沿")
        assertNear(0.38f, normalized.subjectCenterY, 1e-2f, "重心 Y")
        assertTrue("顶部超出可见区域应视为贴顶", normalized.touchesTop)
        assertFalse(normalized.touchesBottom)
        // 三分线按换算后的可见坐标判定：重心 (0.40, 0.38) 在左上三分线容差内
        val composition = hintsOf(state, CoachHintKind.COMPOSITION).single()
        assertEquals("composition_thirds_ok", composition.key)
        assertEquals(ThirdsPoint.LEFT_TOP, composition.ruleOfThirds)
        // 顶部过紧提示同时出现并排在最前
        assertEquals("headroom_tight_top", state.primary!!.key)
    }

    @Test
    fun engine_equalOrInvalidViewAspectLeavesGeometryUnchanged() {
        val source = obs(cx = 0.34f, cy = 0.34f, left = 0.24f, top = 0.24f, right = 0.50f, bottom = 0.46f)
        val same = FramingCoachEngine.evaluate(
            input(observation = source, inferred = ShotType.MEDIUM, viewAspect = 4f / 3f)
        ).observation!!
        assertNear(0.34f, same.subjectCenterX, 1e-5f)
        assertNear(0.24f, same.subjectTop, 1e-5f)

        val invalid = FramingCoachEngine.evaluate(
            input(observation = source, inferred = ShotType.MEDIUM, viewAspect = -1f)
        ).observation!!
        assertEquals(source, invalid)
    }

    private fun thirdBlockObservation(): CompositionObservation {
        val sampled = CompositionSampler.observe(thirdBlockLuma(), w, h)!!
        return sampled
    }

    // ------------------------------------------------------------------
    // 11. 节流 / 平滑 / 去抖状态机
    // ------------------------------------------------------------------

    private fun thirdsObs(cx: Float, cy: Float = 0.34f): CompositionObservation = obs(
        cx = cx, cy = cy,
        left = cx - 0.14f, top = 0.24f, right = cx + 0.14f, bottom = 0.62f,
        confidence = 0.90f, texture = 0.50f, contrast = 0.60f
    )

    @Test
    fun tracker_emitsFirstStateAndStaysSilentForStaticScene() {
        val tracker = FramingCoachTracker()
        val scene = input(observation = thirdsObs(0.32f), inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM)
        val first = tracker.process(1_000L, scene)
        assertNotNull(first)
        assertEquals(first, tracker.current)
        assertEquals("composition_thirds_ok", hintsOf(first!!, CoachHintKind.COMPOSITION).single().key)

        var emissions = 0
        var t = 1_000L
        repeat(8) {
            t += 250L
            if (tracker.process(t, scene) != null) emissions++
        }
        assertEquals("静态画面 2 秒内不应产生额外状态刷新", 0, emissions)
        assertTrue("平滑窗口最多保留 3 个样本", tracker.sampleCount <= 3)
    }

    @Test
    fun tracker_throttlesBurstSamplesAndEvalCadence() {
        val tracker = FramingCoachTracker()
        val calm = input(inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM, tilt = 0f)
        val tilted = calm.copy(horizonTiltDeg = 5f)
        assertNotNull(tracker.process(0L, calm))
        assertNull("小于 180ms 的突发输入直接忽略", tracker.process(50L, tilted))
        assertNull("距上次评估不足 450ms，只入窗不评估", tracker.process(250L, tilted))
        assertNull("首次出现倾斜：待确认，不立即闪烁", tracker.process(500L, tilted))
        assertNull("未到下一次评估间隔", tracker.process(750L, tilted))
        val committed = tracker.process(1_000L, tilted)
        assertNotNull("连续两次评估一致后提交", committed)
        val horizon = hintsOf(committed!!, CoachHintKind.HORIZON).single()
        assertEquals("horizon_tilt_right_up", horizon.key)
        assertEquals(CoachTone.WARN, horizon.tone)
        assertEquals(CoachAction.ROTATE_CCW, horizon.action)
    }

    @Test
    fun tracker_outlierDoesNotFlipCommittedHints() {
        val tracker = FramingCoachTracker()
        val calm = input(inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM, tilt = 0f)
        val outlier = calm.copy(horizonTiltDeg = 6f)
        assertNotNull(tracker.process(0L, calm))
        assertNull(tracker.process(500L, outlier))
        assertNull("异常单帧后回到原状态，不提交待确认变化", tracker.process(1_000L, calm))
        assertEquals("horizon_level", hintsOf(tracker.current!!, CoachHintKind.HORIZON).single().key)
        assertNull(tracker.process(1_500L, calm))
    }

    @Test
    fun tracker_smoothsObservationAcrossWindowAndRefreshesNumerically() {
        val tracker = FramingCoachTracker()
        fun scene(cx: Float) = input(observation = thirdsObs(cx), inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM)

        val first = tracker.process(0L, scene(0.26f))!!
        assertNear(0.26f, first.observation!!.subjectCenterX, 1e-3f, "首帧不平滑")
        assertEquals("composition_thirds_ok", hintsOf(first, CoachHintKind.COMPOSITION).single().key)

        // 500ms：窗口 [0.26, 0.32] 均值 0.29；结构未变但未到 900ms 数值刷新间隔 → 返回 null
        assertNull(tracker.process(500L, scene(0.32f)))

        // 1000ms：窗口 [0.26, 0.32, 0.38] 均值 0.32；距上次提交 1000ms ≥ 900ms → 刷新
        val second = tracker.process(1_000L, scene(0.38f))
        assertNotNull(second)
        assertNear(0.32f, second!!.observation!!.subjectCenterX, 1e-3f, "三帧平滑均值")
        assertEquals(first.structuralKey, second.structuralKey)

        // 1500ms：窗口 [0.32, 0.38, 0.44] 均值 0.38，但距上次提交仅 500ms → 节流不刷新
        assertNull(tracker.process(1_500L, scene(0.44f)))

        // 2000ms：最旧样本 0.32 被滑出，窗口 [0.38, 0.44, 0.38] 均值 0.40 → 刷新
        val third = tracker.process(2_000L, scene(0.38f))
        assertNotNull(third)
        assertNear(0.40f, third!!.observation!!.subjectCenterX, 1e-3f, "滑窗均值")
        assertEquals(3, tracker.sampleCount)
    }

    @Test
    fun tracker_majorityVotesInferredShotType() {
        val tracker = FramingCoachTracker()
        fun scene(inferred: ShotType) = input(inferred = inferred, slot = null)
        val first = tracker.process(0L, scene(ShotType.WIDE))!!
        assertEquals("shot_free_wide", hintsOf(first, CoachHintKind.SHOT_SIZE).single().key)

        assertNull(tracker.process(500L, scene(ShotType.WIDE)))
        assertNull("窗口 WIDE×2 + CLOSE_UP×1 → 多数仍为 WIDE", tracker.process(1_000L, scene(ShotType.CLOSE_UP)))
        assertEquals("shot_free_wide", hintsOf(tracker.current!!, CoachHintKind.SHOT_SIZE).single().key)

        assertNull("窗口变为 WIDE×1 + CLOSE_UP×2 → 待确认", tracker.process(1_500L, scene(ShotType.CLOSE_UP)))
        val switched = tracker.process(2_000L, scene(ShotType.CLOSE_UP))
        assertNotNull(switched)
        assertEquals("shot_free_closeup", hintsOf(switched!!, CoachHintKind.SHOT_SIZE).single().key)
        assertEquals(CoachTone.GOOD, hintsOf(switched, CoachHintKind.SHOT_SIZE).single().tone)
    }

    @Test
    fun tracker_tieBreaksToLatestInferredShot() {
        val tracker = FramingCoachTracker()
        fun scene(inferred: ShotType) = input(inferred = inferred, slot = null)
        assertEquals("shot_free_wide", hintsOf(tracker.process(0L, scene(ShotType.WIDE))!!, CoachHintKind.SHOT_SIZE).single().key)
        // 500ms：窗口 [WIDE, CLOSE_UP] 平局 → 取最新 CLOSE_UP（待确认）
        assertNull(tracker.process(500L, scene(ShotType.CLOSE_UP)))
        // 1000ms：窗口 [WIDE, CLOSE_UP, MEDIUM] 三方平局 → 取最新 MEDIUM（待确认候选被替换）
        assertNull(tracker.process(1_000L, scene(ShotType.MEDIUM)))
        // 1500ms：窗口 [CLOSE_UP, MEDIUM, MEDIUM] → MEDIUM 占多数，确认提交
        val state = tracker.process(1_500L, scene(ShotType.MEDIUM))
        assertNotNull(state)
        assertEquals("shot_free_medium", hintsOf(state!!, CoachHintKind.SHOT_SIZE).single().key)
    }

    @Test
    fun tracker_windowDropsStaleSamples() {
        val tracker = FramingCoachTracker()
        val scene = { cx: Float -> input(observation = thirdsObs(cx), inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM) }
        val first = tracker.process(0L, scene(0.26f))!!
        assertNear(0.26f, first.observation!!.subjectCenterX, 1e-3f)
        // 1.6 秒后：t=0 的样本超出 1.5 秒平滑窗口被丢弃，只用最新样本 0.32（若误平均则为 0.29）
        val later = tracker.process(1_600L, scene(0.32f))
        assertNotNull(later)
        assertNear(0.32f, later!!.observation!!.subjectCenterX, 1e-3f, "过期样本不应参与平滑")
        assertEquals(1, tracker.sampleCount)
    }

    @Test
    fun tracker_resetClearsStatePendingAndThrottle() {
        val tracker = FramingCoachTracker()
        val calm = input(inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM, tilt = 0f)
        val tilted = calm.copy(horizonTiltDeg = 6f)
        assertNotNull(tracker.process(0L, calm))
        assertNull(tracker.process(500L, tilted))
        tracker.reset()
        assertNull(tracker.current)
        assertEquals(0, tracker.sampleCount)

        // 重置后首个样本立即提交（无需等待确认，也不受旧的 450ms 评估节流影响）
        val fresh = tracker.process(600L, tilted)
        assertNotNull(fresh)
        assertEquals("horizon_tilt_right_up", hintsOf(fresh!!, CoachHintKind.HORIZON).single().key)
    }

    @Test
    fun tracker_degreeTextRefreshesWithoutReconfirmingStructure() {
        val tracker = FramingCoachTracker()
        val base = input(inferred = ShotType.MEDIUM, slot = ShotType.MEDIUM)
        assertNotNull(tracker.process(0L, base))
        assertNull(tracker.process(500L, base.copy(horizonTiltDeg = 3.0f)))
        val three = tracker.process(1_000L, base.copy(horizonTiltDeg = 3.0f))
        assertNotNull(three)
        assertEquals(3, hintsOf(three!!, CoachHintKind.HORIZON).single().tiltDeg)

        // 角度 3° → 7.2°：结构签名不变，只按数值刷新间隔更新文案（不必再等两次确认）
        assertNull(tracker.process(1_500L, base.copy(horizonTiltDeg = 7.2f)))
        val seven = tracker.process(2_000L, base.copy(horizonTiltDeg = 7.2f))
        assertNotNull(seven)
        val horizon = hintsOf(seven!!, CoachHintKind.HORIZON).single()
        assertEquals("horizon_tilt_right_up", horizon.key)
        assertEquals(7, horizon.tiltDeg)
        assertTrue(horizon.headline.contains("7°"))
        assertEquals(three.structuralKey, seven.structuralKey)
    }

    // ------------------------------------------------------------------
    // 12. 端到端纯逻辑链路：采样器 → 引擎 / 节流器
    // ------------------------------------------------------------------

    @Test
    fun endToEnd_sampledThirdSubjectProducesCompositionAndShotAdvice() {
        val metrics = EdgeFrameAnalyzer.extractMetricsFromLuma(thirdBlockLuma(), w, h)
        val observation = metrics.composition
        assertNotNull(observation)
        val state = FramingCoachEngine.evaluate(
            FramingCoachInput(
                observation = observation,
                inferredShotType = ShotType.MEDIUM,
                slotShotType = ShotType.CLOSE_UP,
                horizonTiltDeg = 0f,
                viewAspectRatio = 4f / 3f
            )
        )
        assertEquals(3, state.hints.size)
        val shot = hintsOf(state, CoachHintKind.SHOT_SIZE).single()
        assertEquals("shot_closeup_step_closer", shot.key)
        assertEquals(CoachAction.STEP_CLOSER, shot.action)
        assertTrue(shot.headline.contains("走近一点"))
        assertEquals(shot, state.primary)
        val composition = hintsOf(state, CoachHintKind.COMPOSITION).single()
        assertEquals("composition_thirds_ok", composition.key)
        assertEquals(ThirdsPoint.LEFT_TOP, composition.ruleOfThirds)
        assertEquals("horizon_level", hintsOf(state, CoachHintKind.HORIZON).single().key)
        assertTrue(state.subjectBoxVisible)

        // 前置镜像：主体在预览里出现在右侧三分线，同一画面给出右侧三分线结论
        val mirrored = FramingCoachEngine.evaluate(
            FramingCoachInput(
                observation = observation,
                inferredShotType = ShotType.MEDIUM,
                slotShotType = ShotType.CLOSE_UP,
                horizonTiltDeg = 0f,
                viewAspectRatio = 4f / 3f,
                mirrorHorizontally = true
            )
        )
        val mirroredComp = hintsOf(mirrored, CoachHintKind.COMPOSITION).single()
        assertEquals("composition_thirds_ok", mirroredComp.key)
        assertEquals(ThirdsPoint.RIGHT_TOP, mirroredComp.ruleOfThirds)
        assertTrue("镜像后重心应大于 0.5", mirrored.observation!!.subjectCenterX > 0.5f)
    }

    @Test
    fun endToEnd_clippedSampledSubjectTriggersEdgeAndHeadroomAlertsAndThrottledFlow() {
        val metrics = EdgeFrameAnalyzer.extractMetricsFromLuma(clippedLeftTopLuma(), w, h)
        val observation = metrics.composition
        assertNotNull(observation)
        val tracker = FramingCoachTracker()
        val scene = FramingCoachInput(
            observation = observation,
            inferredShotType = ShotType.MEDIUM,
            slotShotType = ShotType.MEDIUM,
            horizonTiltDeg = 0f,
            viewAspectRatio = 4f / 3f
        )
        val state = tracker.process(10_000L, scene)
        assertNotNull(state)
        assertNotNull(hintByKey(state!!, "edge_left"))
        assertNotNull(hintByKey(state, "headroom_tight_top"))
        assertEquals(CoachTone.WARN, hintByKey(state, "edge_left")!!.tone)
        assertEquals(CoachTone.WARN, hintByKey(state, "headroom_tight_top")!!.tone)
        // 同一画面继续到达的 ImageAnalysis 帧不会触发重复刷新
        assertNull(tracker.process(10_250L, scene))
        assertNull(tracker.process(10_500L, scene))
        assertNull(tracker.process(10_750L, scene))
    }

    @Test
    fun endToEnd_observerWithoutSubjectStillGivesTiltAndShotAdvice() {
        // 旧入口 / 合成帧没有构图观察（composition = null）时仍可工作
        val state = FramingCoachEngine.evaluate(
            FramingCoachInput(
                observation = null,
                inferredShotType = ShotType.WIDE,
                slotShotType = ShotType.WIDE,
                horizonTiltDeg = -4f
            )
        )
        assertEquals(2, state.hints.size)
        assertEquals("horizon_tilt_left_up", state.hints[0].key)
        assertEquals("shot_wide_ok", state.hints[1].key)
        assertFalse(state.subjectBoxVisible)
        assertNull(state.observation)
    }
}
