package com.cuelens.app.edge

import com.cuelens.app.model.CoachAction
import com.cuelens.app.model.CoachHintKind
import com.cuelens.app.model.CoachTone
import com.cuelens.app.model.CompositionObservation
import com.cuelens.app.model.FrameEdge
import com.cuelens.app.model.FramingCoachInput
import com.cuelens.app.model.FramingCoachState
import com.cuelens.app.model.FramingHint
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.ThirdsPoint
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 端侧构图采样器（纯 Kotlin，无 Android 依赖）。
 *
 * 直接复用 [EdgeFrameAnalyzer] 每 250ms 采样一次的 32×24 亮度网格：
 * 1. 用后向一阶差分 `|c - 左| + |c - 上|` 求每个内部采样格的梯度（避免周期纹理在中心差分下相消）；
 * 2. 以 `min(峰值, max(峰值 × 0.35, 均值 × 1.1))` 作为显著阈值，筛选「主体核心格」——
 *    全屏均匀纹理（如百叶窗、棋盘格）会保留满屏核心格，随后被 [CompositionObservation.fillsFrame] 排除；
 * 3. 统计加权质心、外接框、贴边、覆盖率、能量离散度与峰值占比得到置信度：
 *    纹理强度 × 能量集中度（离散度或峰值占比），宽扁 / 细长的线性结构（地平线、栏杆）置信度再乘 0.35 衰减。
 *
 * 计算量约 2 × (32-2) × (24-2) ≈ 1300 次基础运算，无排序、无额外像素读取，单帧耗时可忽略。
 * 这是启发式估计而非目标检测：只回答「显著纹理大致在哪、占多大、是否贴边」，不识别具体物体或人脸。
 */
object CompositionSampler {

    /** 平均梯度达到该值（0..510 标度）时纹理水平记满 1。 */
    const val TEXTURE_FULL_SCALE = 40f
    private const val CORE_RELATIVE_THRESHOLD = 0.35f
    private const val CORE_MEAN_FACTOR = 1.1f
    private const val PEAK_SHARE_FLOOR = 0.002f
    private const val PEAK_SHARE_FULL = 0.05f
    private const val TEXTURE_FULL_GRAD = 12f
    private const val COHERENCE_SPAN = 0.45f
    private const val COHERENCE_WEIGHT = 0.9f
    /** 均匀分布下单个归一化坐标的标准差（1/√12）。 */
    private const val UNIFORM_STD = 0.2887f
    private const val BAND_WIDTH = 0.85f
    private const val BAND_THICKNESS = 0.36f
    private const val VERTICAL_BAND_WIDTH = 0.25f
    private const val BAND_CONFIDENCE_DAMP = 0.35f

    /**
     * 从亮度网格估计单帧构图观察。非法输入返回 null；纯色画面返回置信度 0 的观察。
     *
     * @param frameAspectRatio 该画面摆正后的显示宽高比（宽/高）；<=0 时退化为网格宽高比
     */
    fun observe(
        lumaData: ByteArray,
        width: Int,
        height: Int,
        frameAspectRatio: Float = -1f
    ): CompositionObservation? {
        if (width < 4 || height < 4 || lumaData.size < width * height) return null
        val aspect = if (frameAspectRatio.isFinite() && frameAspectRatio > 0.01f) {
            frameAspectRatio
        } else {
            width.toFloat() / height.toFloat()
        }
        val total = width * height
        var minLuma = 255
        var maxLuma = 0
        for (i in 0 until total) {
            val v = lumaData[i].toInt() and 0xFF
            if (v < minLuma) minLuma = v
            if (v > maxLuma) maxLuma = v
        }
        val contrastSpan = ((maxLuma - minLuma) / 255f).coerceIn(0f, 1f)

        val gw = width - 2
        val gh = height - 2
        val grads = FloatArray(gw * gh)
        var sum = 0.0
        var top = 0f
        for (y in 1 until height - 1) {
            val row = y * width
            val upRow = (y - 1) * width
            for (x in 1 until width - 1) {
                val c = lumaData[row + x].toInt() and 0xFF
                val left = lumaData[row + x - 1].toInt() and 0xFF
                val up = lumaData[upRow + x].toInt() and 0xFF
                val g = (abs(c - left) + abs(c - up)).toFloat()
                grads[(y - 1) * gw + (x - 1)] = g
                sum += g
                if (g > top) top = g
            }
        }
        val cellCount = gw * gh
        val meanGrad = (sum / cellCount).toFloat()
        val textureLevel = (meanGrad / TEXTURE_FULL_SCALE).coerceIn(0f, 1f)
        if (sum < 1.0 || top <= 0f) {
            return CompositionObservation(
                textureLevel = textureLevel,
                contrastSpan = contrastSpan,
                frameAspectRatio = aspect
            )
        }

        val threshold = minOf(top, maxOf(top * CORE_RELATIVE_THRESHOLD, meanGrad * CORE_MEAN_FACTOR))
        var minX = gw
        var maxX = -1
        var minY = gh
        var maxY = -1
        var wSum = 0.0
        var wxSum = 0.0
        var wySum = 0.0
        var coreCount = 0
        for (idx in grads.indices) {
            val g = grads[idx]
            if (g < threshold || g <= 0f) continue
            val x = idx % gw + 1
            val y = idx / gw + 1
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            wSum += g
            wxSum += g * ((x + 0.5f) / width)
            wySum += g * ((y + 0.5f) / height)
            coreCount++
        }
        if (coreCount == 0 || wSum <= 0.0) {
            return CompositionObservation(
                textureLevel = textureLevel,
                contrastSpan = contrastSpan,
                frameAspectRatio = aspect
            )
        }
        val centerX = (wxSum / wSum).toFloat().coerceIn(0f, 1f)
        val centerY = (wySum / wSum).toFloat().coerceIn(0f, 1f)

        // 能量离散度：核心格越分散（铺满全帧的噪声 / 均匀纹理），置信度越低
        var varX = 0.0
        var varY = 0.0
        for (idx in grads.indices) {
            val g = grads[idx]
            if (g < threshold || g <= 0f) continue
            val x = idx % gw + 1
            val y = idx / gw + 1
            val dx = (x + 0.5f) / width - centerX
            val dy = (y + 0.5f) / height - centerY
            varX += g * dx * dx
            varY += g * dy * dy
        }
        val stdX = sqrt((varX / wSum).coerceAtLeast(0.0)).toFloat()
        val stdY = sqrt((varY / wSum).coerceAtLeast(0.0)).toFloat()
        val dxNorm = stdX / UNIFORM_STD
        val dyNorm = stdY / UNIFORM_STD
        val dispersion = (sqrt(dxNorm * dxNorm + dyNorm * dyNorm) / 1.4142f).coerceIn(0f, 1.5f)
        val coherence = ((1f - dispersion) / COHERENCE_SPAN).coerceIn(0f, 1f)
        val peakShare = (top / sum).toFloat()
        val peakFactor = ((peakShare - PEAK_SHARE_FLOOR) / (PEAK_SHARE_FULL - PEAK_SHARE_FLOOR)).coerceIn(0f, 1f)
        val textureFactor = (meanGrad / TEXTURE_FULL_GRAD).coerceIn(0f, 1f)
        var confidence = textureFactor * maxOf(coherence * COHERENCE_WEIGHT, peakFactor)

        val left = minX / width.toFloat()
        val right = (maxX + 1) / width.toFloat()
        val bboxTop = minY / height.toFloat()
        val bottom = (maxY + 1) / height.toFloat()
        val bboxWidth = right - left
        val bboxHeight = bottom - bboxTop
        // 宽而扁（地平线 / 百叶窗）或极细竖条更像线性结构而非主体，衰减主体置信度
        val bandLike = (bboxWidth >= BAND_WIDTH && bboxHeight <= BAND_THICKNESS) ||
            (bboxHeight >= BAND_WIDTH && bboxWidth <= VERTICAL_BAND_WIDTH)
        if (bandLike) confidence *= BAND_CONFIDENCE_DAMP

        return CompositionObservation(
            subjectCenterX = centerX,
            subjectCenterY = centerY,
            subjectLeft = left,
            subjectTop = bboxTop,
            subjectRight = right,
            subjectBottom = bottom,
            subjectCoverage = (coreCount.toFloat() / cellCount).coerceIn(0f, 1f),
            confidence = confidence.coerceIn(0f, 1f),
            touchesLeft = minX <= 1,
            touchesRight = maxX >= width - 2,
            touchesTop = minY <= 1,
            touchesBottom = maxY >= height - 2,
            textureLevel = textureLevel,
            contrastSpan = contrastSpan,
            frameAspectRatio = aspect
        )
    }
}

/**
 * 「AI 取景教练 2.0」纯规则诊断引擎（端侧离线启发式，无模型、无网络、无随机）：
 *
 * - 构图：主体重心是否落在三分线交点 / 居中；给出目标三分线交点与移动方向；
 * - 边缘截断：主体是否贴近左 / 右边缘（特写、口述的左右裁肩属正常景别，不提醒）；
 * - 水平倾斜：带方向的地平线纠正文案（正角 = 画面地平线右上翘 → 逆时针微转手机）；
 * - 景别建议：结合当前锁定槽位意图与端侧推断景别，给出「走近一点 / 退后半步 / 拍特写 / 保持」；
 * - 头脚空间：顶部 / 下方空间过紧或上方留白偏多；
 * - 画面过空：近乎纯色（可能遮挡）或低纹理低对比且无明确主体。
 *
 * 同一输入必得同一输出；最多输出 [MAX_HINTS] 条，按优先级排序。观测坐标先按取景视图可见区域
 * （居中裁切）与前置镜像换算，保证文案方向、三分线位置与叠加层都对应「用户看到的画面」。
 */
object FramingCoachEngine {

    const val MAX_HINTS = 3

    /** 水平容差（度）：|tilt| ≤ 2.5° 视为水平。 */
    const val TILT_LEVEL_DEG = 2.5f
    /** 主体观察最低置信度（低于此值不给构图 / 贴边 / 头脚空间提示，只保留水平、景别与画面过空）。 */
    const val MIN_SUBJECT_CONFIDENCE = 0.28f
    /** 主体外接框进入画面边缘该比例以内即视为贴边。 */
    const val EDGE_TOUCH_MARGIN = 0.045f
    /** 顶部 / 下方空间小于该比例视为过紧。 */
    const val HEADROOM_TIGHT = 0.05f
    const val FOOTROOM_TIGHT = 0.05f
    /** 顶部留白超过该比例且为人物向景别时视为偏多。 */
    const val HEADROOM_LOOSE = 0.42f
    /** 重心距画面中心两轴均 ≤ 0.08 视为居中。 */
    const val CENTER_TOLERANCE = 0.08f
    /** 重心距最近三分线交点两轴均 ≤ 0.11 视为落在三分线附近。 */
    const val THIRDS_TOLERANCE = 0.11f
    /** 画面过空阈值：低纹理且低对比、且主体置信度低于 [EMPTY_CONFIDENCE_LIMIT]。 */
    const val EMPTY_TEXTURE_LEVEL = 0.16f
    const val EMPTY_CONTRAST_SPAN = 0.40f
    const val EMPTY_CONFIDENCE_LIMIT = 0.22f
    /** 近乎纯色阈值（可能镜头被遮挡）。 */
    const val NEARLY_BLANK_TEXTURE = 0.03f
    const val NEARLY_BLANK_CONTRAST = 0.06f

    private val CENTER_FRIENDLY_SHOTS = setOf(ShotType.TALKING, ShotType.CLOSE_UP)
    private val PERSON_SHOTS = setOf(ShotType.TALKING, ShotType.INTERACTION)

    // 优先级：数值越小越靠前
    private const val PRIORITY_EDGE = 10
    private const val PRIORITY_HEADROOM_TIGHT = 12
    private const val PRIORITY_FOOTROOM_TIGHT = 13
    private const val PRIORITY_EMPTY_WARN = 15
    private const val PRIORITY_TILT_WARN = 18
    private const val PRIORITY_SHOT_TIP = 20
    private const val PRIORITY_COMPOSITION_TIP = 30
    private const val PRIORITY_HEADROOM_LOOSE = 35
    private const val PRIORITY_EMPTY_TIP = 36
    private const val PRIORITY_SHOT_SUGGEST = 42
    private const val PRIORITY_SHOT_GOOD = 50
    private const val PRIORITY_COMPOSITION_GOOD = 52
    private const val PRIORITY_TILT_GOOD = 60

    /**
     * 把分析帧坐标系里的观察换算到取景视图可见区域（居中裁切）并处理前置镜像。
     * 返回的观察坐标 0..1 即对应取景视图全屏；贴边标记按换算后的可见边缘重新计算。
     */
    fun normalizeObservation(
        observation: CompositionObservation,
        viewAspectRatio: Float,
        mirrorHorizontally: Boolean
    ): CompositionObservation {
        var o = observation
        if (mirrorHorizontally) {
            o = o.copy(
                subjectCenterX = 1f - o.subjectCenterX,
                subjectLeft = 1f - o.subjectRight,
                subjectRight = 1f - o.subjectLeft,
                touchesLeft = o.touchesRight,
                touchesRight = o.touchesLeft
            )
        }
        val frameAspect = o.frameAspectRatio.takeIf { it.isFinite() && it > 0.01f }
            ?: CompositionObservation.DEFAULT_FRAME_ASPECT
        if (!viewAspectRatio.isFinite() || viewAspectRatio <= 0.01f) {
            return if (o.frameAspectRatio == frameAspect) o else o.copy(frameAspectRatio = frameAspect)
        }
        if (abs(frameAspect - viewAspectRatio) <= 0.005f) {
            return o.copy(
                touchesLeft = o.subjectLeft <= EDGE_TOUCH_MARGIN,
                touchesRight = o.subjectRight >= 1f - EDGE_TOUCH_MARGIN,
                touchesTop = o.subjectTop <= EDGE_TOUCH_MARGIN,
                touchesBottom = o.subjectBottom >= 1f - EDGE_TOUCH_MARGIN,
                frameAspectRatio = viewAspectRatio
            )
        }
        val vx0: Float
        val vx1: Float
        val vy0: Float
        val vy1: Float
        if (frameAspect > viewAspectRatio) {
            // 分析帧比取景视图更宽：按高度铺满，左右被裁切
            val keep = viewAspectRatio / frameAspect
            vx0 = (1f - keep) / 2f
            vx1 = 1f - vx0
            vy0 = 0f
            vy1 = 1f
        } else {
            // 分析帧比取景视图更窄：按宽度铺满，上下被裁切
            val keep = frameAspect / viewAspectRatio
            vy0 = (1f - keep) / 2f
            vy1 = 1f - vy0
            vx0 = 0f
            vx1 = 1f
        }
        val spanX = (vx1 - vx0).coerceAtLeast(0.01f)
        val spanY = (vy1 - vy0).coerceAtLeast(0.01f)
        fun mapX(nx: Float): Float = ((nx - vx0) / spanX).coerceIn(0f, 1f)
        fun mapY(ny: Float): Float = ((ny - vy0) / spanY).coerceIn(0f, 1f)
        // 裁切前的可见坐标用于判断是否贴到用户真正看到的画面边缘
        val rawLeft = (o.subjectLeft - vx0) / spanX
        val rawRight = (o.subjectRight - vx0) / spanX
        val rawTop = (o.subjectTop - vy0) / spanY
        val rawBottom = (o.subjectBottom - vy0) / spanY
        return o.copy(
            subjectCenterX = mapX(o.subjectCenterX),
            subjectCenterY = mapY(o.subjectCenterY),
            subjectLeft = mapX(o.subjectLeft),
            subjectTop = mapY(o.subjectTop),
            subjectRight = mapX(o.subjectRight),
            subjectBottom = mapY(o.subjectBottom),
            touchesLeft = rawLeft <= EDGE_TOUCH_MARGIN,
            touchesRight = rawRight >= 1f - EDGE_TOUCH_MARGIN,
            touchesTop = rawTop <= EDGE_TOUCH_MARGIN,
            touchesBottom = rawBottom >= 1f - EDGE_TOUCH_MARGIN,
            frameAspectRatio = viewAspectRatio
        )
    }

    /** 距主体重心最近的三分线交点（平局时优先靠左 / 靠上，保证确定性）。 */
    fun nearestThirdsPoint(centerX: Float, centerY: Float): ThirdsPoint {
        val left = 1f / 3f
        val right = 2f / 3f
        val useLeft = abs(centerX - left) <= abs(centerX - right)
        val useTop = abs(centerY - left) <= abs(centerY - right)
        return when {
            useLeft && useTop -> ThirdsPoint.LEFT_TOP
            !useLeft && useTop -> ThirdsPoint.RIGHT_TOP
            useLeft -> ThirdsPoint.LEFT_BOTTOM
            else -> ThirdsPoint.RIGHT_BOTTOM
        }
    }

    /** 规则评估入口：纯函数，同一输入必得同一输出。 */
    fun evaluate(input: FramingCoachInput): FramingCoachState {
        val obs = input.observation?.let {
            normalizeObservation(it, input.viewAspectRatio, input.mirrorHorizontally)
        }
        val tilt = input.horizonTiltDeg
        val level = abs(tilt) <= TILT_LEVEL_DEG

        val candidates = ArrayList<FramingHint>(8)
        candidates += horizonHint(tilt)
        candidates += shotHint(input.inferredShotType, input.slotShotType)
        if (obs != null) {
            compositionHint(obs, input.inferredShotType, input.slotShotType)?.let { candidates += it }
            edgeHint(obs, input.inferredShotType)?.let { candidates += it }
            candidates += spacingHints(obs, input.inferredShotType, input.slotShotType)
            emptyHint(obs)?.let { candidates += it }
        }
        val hints = candidates
            .sortedWith(compareBy<FramingHint> { it.priority }.thenBy { it.key })
            .take(MAX_HINTS)
        val subjectBoxVisible = obs != null &&
            obs.confidence >= MIN_SUBJECT_CONFIDENCE &&
            !obs.fillsFrame &&
            obs.bboxWidth >= 0.02f &&
            obs.bboxHeight >= 0.02f
        return FramingCoachState(
            hints = hints,
            observation = obs,
            subjectBoxVisible = subjectBoxVisible,
            tiltDeg = tilt,
            level = level
        )
    }

    // ------------------------------------------------------------------
    // 水平倾斜
    // ------------------------------------------------------------------

    private fun horizonHint(tilt: Float): FramingHint {
        if (abs(tilt) <= TILT_LEVEL_DEG) {
            return FramingHint(
                key = "horizon_level",
                kind = CoachHintKind.HORIZON,
                tone = CoachTone.GOOD,
                headline = "画面水平，保持",
                action = CoachAction.HOLD,
                tiltDeg = 0,
                priority = PRIORITY_TILT_GOOD
            )
        }
        val deg = abs(tilt).roundToInt().coerceAtLeast(1)
        return if (tilt > 0f) {
            FramingHint(
                key = "horizon_tilt_right_up",
                kind = CoachHintKind.HORIZON,
                tone = CoachTone.WARN,
                headline = "地平线右上翘${deg}°：逆时针微转手机回正",
                action = CoachAction.ROTATE_CCW,
                tiltDeg = deg,
                priority = PRIORITY_TILT_WARN
            )
        } else {
            FramingHint(
                key = "horizon_tilt_left_up",
                kind = CoachHintKind.HORIZON,
                tone = CoachTone.WARN,
                headline = "地平线左上翘${deg}°：顺时针微转手机回正",
                action = CoachAction.ROTATE_CW,
                tiltDeg = deg,
                priority = PRIORITY_TILT_WARN
            )
        }
    }

    // ------------------------------------------------------------------
    // 景别建议（槽位意图 × 端侧推断景别）
    // ------------------------------------------------------------------

    private fun shotGood(key: String, headline: String, shot: ShotType): FramingHint = FramingHint(
        key = key,
        kind = CoachHintKind.SHOT_SIZE,
        tone = CoachTone.GOOD,
        headline = headline,
        action = CoachAction.HOLD,
        suggestedShotType = shot,
        priority = PRIORITY_SHOT_GOOD
    )

    private fun shotTip(key: String, headline: String, action: CoachAction, shot: ShotType): FramingHint = FramingHint(
        key = key,
        kind = CoachHintKind.SHOT_SIZE,
        tone = CoachTone.TIP,
        headline = headline,
        action = action,
        suggestedShotType = shot,
        priority = PRIORITY_SHOT_TIP
    )

    private fun shotHint(inferred: ShotType, slot: ShotType?): FramingHint {
        if (slot == null) {
            // 未锁定槽位 / 随拍：只按当前推断景别给出温和建议
            return when (inferred) {
                ShotType.WIDE -> FramingHint(
                    key = "shot_free_wide",
                    kind = CoachHintKind.SHOT_SIZE,
                    tone = CoachTone.TIP,
                    headline = "远景交代环境；想突出主体，可以走近一点",
                    action = CoachAction.STEP_CLOSER,
                    suggestedShotType = ShotType.CLOSE_UP,
                    priority = PRIORITY_SHOT_SUGGEST
                )
                ShotType.MEDIUM -> shotGood("shot_free_medium", "中景均衡，保持即可；想讲细节可再走近一点", ShotType.MEDIUM)
                ShotType.CLOSE_UP -> shotGood("shot_free_closeup", "特写细节突出，保持这个距离", ShotType.CLOSE_UP)
                ShotType.INTERACTION -> shotGood("shot_free_interaction", "互动瞬间，保持距离别打断", ShotType.INTERACTION)
                ShotType.TALKING -> shotGood("shot_free_talking", "口述画面，保持上半身入镜", ShotType.TALKING)
                ShotType.TRANSITION -> shotGood("shot_free_transition", "转场运镜，保持平稳移动", ShotType.TRANSITION)
            }
        }
        val slotName = slot.label.substringBefore("/")
        if (slot != ShotType.TRANSITION && inferred == ShotType.TRANSITION) {
            return FramingHint(
                key = "shot_hold_steady",
                kind = CoachHintKind.SHOT_SIZE,
                tone = CoachTone.TIP,
                headline = "画面在移动：先稳住，再拍${slotName}",
                action = CoachAction.HOLD,
                suggestedShotType = slot,
                priority = PRIORITY_SHOT_TIP
            )
        }
        return when (slot) {
            ShotType.CLOSE_UP -> when (inferred) {
                ShotType.CLOSE_UP -> shotGood("shot_closeup_ok", "特写到位，细节很突出", ShotType.CLOSE_UP)
                else -> shotTip("shot_closeup_step_closer", "走近一点，拍特写细节", CoachAction.STEP_CLOSER, ShotType.CLOSE_UP)
            }
            ShotType.WIDE -> when (inferred) {
                ShotType.WIDE -> shotGood("shot_wide_ok", "远景到位，环境交代清楚", ShotType.WIDE)
                ShotType.MEDIUM -> shotTip("shot_wide_step_back_half", "再退后半步，把环境带进画面", CoachAction.STEP_BACK, ShotType.WIDE)
                else -> shotTip("shot_wide_step_back", "退后半步，把环境也拍进去", CoachAction.STEP_BACK, ShotType.WIDE)
            }
            ShotType.MEDIUM -> when (inferred) {
                ShotType.MEDIUM -> shotGood("shot_medium_ok", "中景到位，主体动作清楚", ShotType.MEDIUM)
                ShotType.TALKING, ShotType.INTERACTION -> shotGood("shot_medium_ok", "中景合适，保持这个距离", ShotType.MEDIUM)
                ShotType.CLOSE_UP -> shotTip("shot_medium_step_back", "退后半步，给动作留点空间", CoachAction.STEP_BACK, ShotType.MEDIUM)
                else -> shotTip("shot_medium_step_closer", "走近一点，让主体更突出", CoachAction.STEP_CLOSER, ShotType.MEDIUM)
            }
            ShotType.TALKING -> when (inferred) {
                ShotType.TALKING -> shotGood("shot_talking_ok", "口述景别合适，保持看镜头", ShotType.TALKING)
                ShotType.CLOSE_UP -> shotTip("shot_talking_step_back", "退后半步，留出肩颈和手势", CoachAction.STEP_BACK, ShotType.TALKING)
                ShotType.INTERACTION -> shotGood("shot_talking_ok", "边互动边说也行，记得看向镜头", ShotType.TALKING)
                else -> shotTip("shot_talking_step_closer", "走近一点，让上半身更突出", CoachAction.STEP_CLOSER, ShotType.TALKING)
            }
            ShotType.INTERACTION -> when (inferred) {
                ShotType.INTERACTION -> shotGood("shot_interaction_ok", "互动景别合适，保持自然", ShotType.INTERACTION)
                ShotType.MEDIUM -> shotGood("shot_interaction_ok", "中景正好，互动双方都在画面里", ShotType.INTERACTION)
                ShotType.WIDE -> shotTip("shot_interaction_step_closer", "走近一点，让互动更清楚", CoachAction.STEP_CLOSER, ShotType.INTERACTION)
                ShotType.CLOSE_UP -> shotTip("shot_interaction_step_back", "退后半步，把互动双方都拍进来", CoachAction.STEP_BACK, ShotType.INTERACTION)
                else -> shotTip("shot_interaction_step_back_pair", "退后半步，把对方的反应也带进来", CoachAction.STEP_BACK, ShotType.INTERACTION)
            }
            ShotType.TRANSITION -> if (inferred == ShotType.TRANSITION) {
                shotGood("shot_transition_ok", "转场运镜到位，保持平稳", ShotType.TRANSITION)
            } else {
                shotTip("shot_transition_move", "转场镜头：慢慢推拉或遮挡，别停太久", CoachAction.HOLD, ShotType.TRANSITION)
            }
        }
    }

    // ------------------------------------------------------------------
    // 构图 / 三分线
    // ------------------------------------------------------------------

    private fun compositionHint(obs: CompositionObservation, inferred: ShotType, slot: ShotType?): FramingHint? {
        if (obs.confidence < MIN_SUBJECT_CONFIDENCE || obs.fillsFrame) return null
        if (obs.bboxWidth < 0.02f || obs.bboxHeight < 0.02f) return null
        val cx = obs.subjectCenterX
        val cy = obs.subjectCenterY
        val nearest = nearestThirdsPoint(cx, cy)
        val onThirds = abs(cx - nearest.xNorm) <= THIRDS_TOLERANCE &&
            abs(cy - nearest.yNorm) <= THIRDS_TOLERANCE
        val centered = abs(cx - 0.5f) <= CENTER_TOLERANCE && abs(cy - 0.5f) <= CENTER_TOLERANCE
        val intent = slot ?: inferred
        return when {
            onThirds -> FramingHint(
                key = "composition_thirds_ok",
                kind = CoachHintKind.COMPOSITION,
                tone = CoachTone.GOOD,
                headline = "主体落在三分线附近，构图舒服",
                action = CoachAction.HOLD,
                ruleOfThirds = nearest,
                priority = PRIORITY_COMPOSITION_GOOD
            )
            centered && intent in CENTER_FRIENDLY_SHOTS -> FramingHint(
                key = "composition_center_ok",
                kind = CoachHintKind.COMPOSITION,
                tone = CoachTone.GOOD,
                headline = if (intent == ShotType.TALKING) "主体居中，口述画面很稳" else "主体居中，画面稳定",
                action = CoachAction.HOLD,
                priority = PRIORITY_COMPOSITION_GOOD
            )
            centered -> FramingHint(
                key = "composition_center_tip",
                kind = CoachHintKind.COMPOSITION,
                tone = CoachTone.TIP,
                headline = "主体居中很稳；想更灵动，可轻移到三分线交点",
                action = CoachAction.MOVE_TO_THIRDS,
                ruleOfThirds = nearest,
                priority = PRIORITY_COMPOSITION_TIP
            )
            else -> FramingHint(
                key = "composition_move_thirds",
                kind = CoachHintKind.COMPOSITION,
                tone = CoachTone.TIP,
                headline = "主体稍偏，轻移到三分线交点更舒服",
                action = CoachAction.MOVE_TO_THIRDS,
                ruleOfThirds = nearest,
                priority = PRIORITY_COMPOSITION_TIP
            )
        }
    }

    // ------------------------------------------------------------------
    // 边缘截断 / 头脚空间 / 画面过空
    // ------------------------------------------------------------------

    private fun edgeHint(obs: CompositionObservation, inferred: ShotType): FramingHint? {
        if (obs.confidence < MIN_SUBJECT_CONFIDENCE || obs.fillsFrame) return null
        if (obs.bboxWidth < 0.02f || obs.bboxHeight < 0.02f) return null
        // 特写 / 口述 / 转场的左右裁肩属正常景别，不做截断提醒
        if (inferred == ShotType.CLOSE_UP || inferred == ShotType.TALKING || inferred == ShotType.TRANSITION) return null
        return when {
            obs.touchesLeft && obs.touchesRight -> FramingHint(
                key = "edge_both_sides",
                kind = CoachHintKind.EDGE_TRUNCATION,
                tone = CoachTone.WARN,
                headline = "主体横向占得较满：退后半步更稳妥",
                action = CoachAction.STEP_BACK,
                edges = setOf(FrameEdge.LEFT, FrameEdge.RIGHT),
                priority = PRIORITY_EDGE
            )
            obs.touchesLeft -> FramingHint(
                key = "edge_left",
                kind = CoachHintKind.EDGE_TRUNCATION,
                tone = CoachTone.WARN,
                headline = "主体贴近左缘，可能被截断：镜头向左轻移一点",
                action = CoachAction.PAN_LEFT,
                edges = setOf(FrameEdge.LEFT),
                priority = PRIORITY_EDGE
            )
            obs.touchesRight -> FramingHint(
                key = "edge_right",
                kind = CoachHintKind.EDGE_TRUNCATION,
                tone = CoachTone.WARN,
                headline = "主体贴近右缘，可能被截断：镜头向右轻移一点",
                action = CoachAction.PAN_RIGHT,
                edges = setOf(FrameEdge.RIGHT),
                priority = PRIORITY_EDGE
            )
            else -> null
        }
    }

    private fun spacingHints(obs: CompositionObservation, inferred: ShotType, slot: ShotType?): List<FramingHint> {
        if (obs.confidence < MIN_SUBJECT_CONFIDENCE || obs.fillsFrame) return emptyList()
        if (obs.bboxWidth < 0.02f || obs.bboxHeight < 0.02f) return emptyList()
        val intent = slot ?: inferred
        if (inferred == ShotType.TRANSITION && intent !in PERSON_SHOTS) return emptyList()
        val result = ArrayList<FramingHint>(2)
        if (obs.touchesTop || obs.headroom <= HEADROOM_TIGHT) {
            result += FramingHint(
                key = "headroom_tight_top",
                kind = CoachHintKind.HEADROOM,
                tone = CoachTone.WARN,
                headline = "顶部空间偏紧：镜头稍微上抬一点",
                action = CoachAction.TILT_UP,
                edges = setOf(FrameEdge.TOP),
                priority = PRIORITY_HEADROOM_TIGHT
            )
        } else if (obs.headroom >= HEADROOM_LOOSE && isPersonContext(intent, inferred)) {
            result += FramingHint(
                key = "headroom_loose_top",
                kind = CoachHintKind.HEADROOM,
                tone = CoachTone.TIP,
                headline = "上方留白偏多：镜头稍微下压或走近一点",
                action = CoachAction.TILT_DOWN,
                edges = setOf(FrameEdge.TOP),
                priority = PRIORITY_HEADROOM_LOOSE
            )
        }
        val bottomNatural = inferred == ShotType.CLOSE_UP || intent == ShotType.CLOSE_UP
        if (!bottomNatural && (obs.touchesBottom || obs.footroom <= FOOTROOM_TIGHT)) {
            result += FramingHint(
                key = "footroom_tight",
                kind = CoachHintKind.HEADROOM,
                tone = CoachTone.WARN,
                headline = "下方空间偏紧：退后半步留出余地",
                action = CoachAction.STEP_BACK,
                edges = setOf(FrameEdge.BOTTOM),
                priority = PRIORITY_FOOTROOM_TIGHT
            )
        }
        return result
    }

    private fun isPersonContext(intent: ShotType, inferred: ShotType): Boolean {
        val person = intent in PERSON_SHOTS || inferred in PERSON_SHOTS
        val framed = intent !in setOf(ShotType.WIDE, ShotType.CLOSE_UP, ShotType.TRANSITION) &&
            inferred !in setOf(ShotType.WIDE, ShotType.CLOSE_UP, ShotType.TRANSITION)
        return person && framed
    }

    private fun emptyHint(obs: CompositionObservation): FramingHint? {
        if (obs.textureLevel <= NEARLY_BLANK_TEXTURE && obs.contrastSpan <= NEARLY_BLANK_CONTRAST) {
            return FramingHint(
                key = "empty_nearly_blank",
                kind = CoachHintKind.EMPTY_FRAME,
                tone = CoachTone.WARN,
                headline = "画面几乎是纯色：检查镜头是否被遮挡",
                action = CoachAction.NONE,
                priority = PRIORITY_EMPTY_WARN
            )
        }
        val sparse = obs.textureLevel <= EMPTY_TEXTURE_LEVEL &&
            obs.contrastSpan <= EMPTY_CONTRAST_SPAN &&
            obs.confidence < EMPTY_CONFIDENCE_LIMIT
        return if (sparse) {
            FramingHint(
                key = "empty_sparse",
                kind = CoachHintKind.EMPTY_FRAME,
                tone = CoachTone.TIP,
                headline = "画面有点空：走近一点，或加个前景/细节",
                action = CoachAction.STEP_CLOSER,
                priority = PRIORITY_EMPTY_TIP
            )
        } else {
            null
        }
    }
}

/**
 * 取景教练节流 / 平滑 / 去抖状态机（纯 Kotlin，可注入时钟时间戳做 JVM 单测）。
 *
 * 与 ImageAnalysis 的 250ms 节流帧同步驱动：
 * 1. 采样间隔小于 [minSampleIntervalMs] 的突发输入直接忽略（不重复计算）；
 * 2. 规则评估最多每 [evalIntervalMs] 一次（默认 450ms，约每 2 帧 ImageAnalysis 评估一次）；
 * 3. 平滑窗口保留最近 [smoothingWindow] 个样本（且不超过 [smoothingWindowMs]），对构图观察做加权平均、
 *    对推断景别做多数表决（平局取最新），水平角度与槽位取最新值；
 * 4. 结构变化（提示 key / 状态色 / 动作 / 几何标记变化）需连续 [confirmEvals] 次评估一致才提交，
 *    避免画面抖动导致提示闪烁；仅角度等数值变化时沿用当前结构，按 [refreshIntervalMs] 刷新文案；
 * 5. 无变化时返回 null，调用方无需更新 Compose 状态，静态场景下 UI 不会持续重组 / 重绘。
 */
class FramingCoachTracker(
    private val evalIntervalMs: Long = DEFAULT_EVAL_INTERVAL_MS,
    private val refreshIntervalMs: Long = DEFAULT_REFRESH_INTERVAL_MS,
    private val smoothingWindow: Int = DEFAULT_SMOOTHING_WINDOW,
    private val smoothingWindowMs: Long = DEFAULT_SMOOTHING_WINDOW_MS,
    private val confirmEvals: Int = DEFAULT_CONFIRM_EVALS,
    private val minSampleIntervalMs: Long = DEFAULT_MIN_SAMPLE_INTERVAL_MS
) {
    private data class Sample(val timestampMs: Long, val input: FramingCoachInput)

    private val samples = ArrayDeque<Sample>()
    private var lastAcceptedMs = Long.MIN_VALUE
    private var lastEvalMs = Long.MIN_VALUE
    private var lastCommitMs = Long.MIN_VALUE
    private var committed: FramingCoachState? = null
    private var pending: FramingCoachState? = null
    private var pendingCount = 0

    val current: FramingCoachState?
        get() = committed

    val sampleCount: Int
        get() = samples.size

    fun reset() {
        samples.clear()
        lastAcceptedMs = Long.MIN_VALUE
        lastEvalMs = Long.MIN_VALUE
        lastCommitMs = Long.MIN_VALUE
        committed = null
        pending = null
        pendingCount = 0
    }

    /**
     * 输入一帧采样；仅当需要刷新界面状态时返回新的 [FramingCoachState]，否则返回 null（节流）。
     */
    fun process(timestampMs: Long, input: FramingCoachInput): FramingCoachState? {
        if (samples.isNotEmpty()) {
            val delta = timestampMs - lastAcceptedMs
            if (delta < 0L || delta < minSampleIntervalMs) return null
        }
        lastAcceptedMs = timestampMs
        samples.addLast(Sample(timestampMs, input))
        val cutoff = timestampMs - smoothingWindowMs
        while (samples.size > 1 && (samples.size > smoothingWindow || samples.first().timestampMs < cutoff)) {
            samples.removeFirst()
        }

        if (lastEvalMs != Long.MIN_VALUE && timestampMs - lastEvalMs < evalIntervalMs) return null
        lastEvalMs = timestampMs

        val raw = FramingCoachEngine.evaluate(smoothInput(samples))
        val current = committed
        if (current == null) {
            committed = raw
            lastCommitMs = timestampMs
            pending = null
            pendingCount = 0
            return raw
        }
        if (raw.structuralKey == current.structuralKey) {
            pending = null
            pendingCount = 0
            if (raw != current && timestampMs - lastCommitMs >= refreshIntervalMs) {
                committed = raw
                lastCommitMs = timestampMs
                return raw
            }
            return null
        }
        val candidate = pending
        if (candidate != null && candidate.structuralKey == raw.structuralKey) {
            pendingCount++
        } else {
            pending = raw
            pendingCount = 1
        }
        if (pendingCount >= confirmEvals.coerceAtLeast(1)) {
            committed = pending ?: raw
            pending = null
            pendingCount = 0
            lastCommitMs = timestampMs
            return committed
        }
        return null
    }

    private fun smoothInput(list: List<Sample>): FramingCoachInput {
        val last = list.last().input
        val observations = list.mapNotNull { it.input.observation }
        val inferredValues = list.map { it.input.inferredShotType }
        return FramingCoachInput(
            observation = averageObservations(observations),
            inferredShotType = majorityShot(inferredValues) ?: last.inferredShotType,
            slotShotType = last.slotShotType,
            horizonTiltDeg = last.horizonTiltDeg,
            viewAspectRatio = last.viewAspectRatio,
            mirrorHorizontally = last.mirrorHorizontally
        )
    }

    private fun majorityShot(values: List<ShotType>): ShotType? {
        if (values.isEmpty()) return null
        val counts = LinkedHashMap<ShotType, Int>()
        values.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        val max = counts.values.maxOrNull() ?: 0
        // 平局时取窗口内最后出现者（更贴近当前画面）
        return values.lastOrNull { counts[it] == max } ?: values.last()
    }

    private fun averageObservations(list: List<CompositionObservation>): CompositionObservation? {
        if (list.isEmpty()) return null
        if (list.size == 1) return list.first()
        // 窗口内样本完全一致时直接复用，避免浮点平均误差在静态画面触发无意义的状态刷新
        if (list.all { it == list.first() }) return list.first()
        val n = list.size.toFloat()
        fun avg(selector: (CompositionObservation) -> Float): Float = list.sumOf { selector(it).toDouble() }.toFloat() / n
        fun majority(selector: (CompositionObservation) -> Boolean): Boolean =
            list.count(selector) * 2 >= list.size
        return CompositionObservation(
            subjectCenterX = avg { it.subjectCenterX }.coerceIn(0f, 1f),
            subjectCenterY = avg { it.subjectCenterY }.coerceIn(0f, 1f),
            subjectLeft = avg { it.subjectLeft }.coerceIn(0f, 1f),
            subjectTop = avg { it.subjectTop }.coerceIn(0f, 1f),
            subjectRight = avg { it.subjectRight }.coerceIn(0f, 1f),
            subjectBottom = avg { it.subjectBottom }.coerceIn(0f, 1f),
            subjectCoverage = avg { it.subjectCoverage }.coerceIn(0f, 1f),
            confidence = avg { it.confidence }.coerceIn(0f, 1f),
            touchesLeft = majority { it.touchesLeft },
            touchesRight = majority { it.touchesRight },
            touchesTop = majority { it.touchesTop },
            touchesBottom = majority { it.touchesBottom },
            textureLevel = avg { it.textureLevel }.coerceIn(0f, 1f),
            contrastSpan = avg { it.contrastSpan }.coerceIn(0f, 1f),
            frameAspectRatio = avg { it.frameAspectRatio }
        )
    }

    companion object {
        const val DEFAULT_EVAL_INTERVAL_MS = 450L
        const val DEFAULT_REFRESH_INTERVAL_MS = 900L
        const val DEFAULT_SMOOTHING_WINDOW = 3
        const val DEFAULT_SMOOTHING_WINDOW_MS = 1500L
        const val DEFAULT_CONFIRM_EVALS = 2
        const val DEFAULT_MIN_SAMPLE_INTERVAL_MS = 180L
    }
}
