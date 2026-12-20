package com.cuelens.app.model

/**
 * 「AI 取景教练 2.0」纯 Kotlin 数据模型（无 Android 依赖，便于 JVM 单测）。
 *
 * 端侧启发式：所有观察都来自 32×24 亮度采样网格上的梯度分布估计，
 * 不是目标检测 / 人脸识别模型，坐标均为取景画面归一化值（0..1）。
 */

/**
 * 单帧构图观察（归一化坐标 0..1）。
 *
 * 由 [com.cuelens.app.edge.CompositionSampler] 根据显著梯度筛选出的「主体核心格」估计：
 * 加权重心、外接框、贴边情况、纹理强度与置信度。仅在亮度网格上做 O(采样格数) 的轻量统计。
 */
data class CompositionObservation(
    /** 主体视觉重心（显著梯度加权质心）横向位置 0..1。 */
    val subjectCenterX: Float = 0.5f,
    /** 主体视觉重心纵向位置 0..1。 */
    val subjectCenterY: Float = 0.5f,
    /** 主体核心区外接框（左 / 上 / 右 / 下，0..1）。 */
    val subjectLeft: Float = 0.5f,
    val subjectTop: Float = 0.5f,
    val subjectRight: Float = 0.5f,
    val subjectBottom: Float = 0.5f,
    /** 主体核心格占全部内部采样格的比例 0..1。 */
    val subjectCoverage: Float = 0f,
    /** 主体估计置信度 0..1（纹理强度 × 能量集中度；线性结构会衰减）。 */
    val confidence: Float = 0f,
    /** 主体核心区是否贴到分析帧的左 / 右 / 上 / 下边缘（距边缘 1 格以内）。 */
    val touchesLeft: Boolean = false,
    val touchesRight: Boolean = false,
    val touchesTop: Boolean = false,
    val touchesBottom: Boolean = false,
    /** 整体细节 / 纹理水平 0..1（0 为纯色，约 0.4 以上为较丰富纹理）。 */
    val textureLevel: Float = 0f,
    /** 亮度动态范围 0..1。 */
    val contrastSpan: Float = 0f,
    /** 该观察所属画面的显示宽高比（宽 / 高），用于换算到取景视图可见区域。 */
    val frameAspectRatio: Float = DEFAULT_FRAME_ASPECT
) {
    val bboxWidth: Float
        get() = (subjectRight - subjectLeft).coerceAtLeast(0f)
    val bboxHeight: Float
        get() = (subjectBottom - subjectTop).coerceAtLeast(0f)

    /** 主体上方留白（顶部到主体外接框上沿）0..1。 */
    val headroom: Float
        get() = subjectTop.coerceIn(0f, 1f)

    /** 主体下方留白（主体外接框下沿到底部）0..1。 */
    val footroom: Float
        get() = (1f - subjectBottom).coerceIn(0f, 1f)

    /** 主体外接框在两个方向都几乎铺满画面（大特写 / 满屏纹理），不再给三分线 / 贴边 / 留白提示。 */
    val fillsFrame: Boolean
        get() = bboxWidth >= 0.80f && bboxHeight >= 0.80f

    companion object {
        const val DEFAULT_FRAME_ASPECT = 4f / 3f
    }
}

/** 引导类型（用于短文案前缀、次级提示与单测断言）。 */
enum class CoachHintKind(val label: String) {
    HORIZON("水平"),
    SHOT_SIZE("景别"),
    COMPOSITION("构图"),
    EDGE_TRUNCATION("边缘"),
    HEADROOM("头脚空间"),
    EMPTY_FRAME("画面留白")
}

/** 状态色语义：GOOD = 状态良好（绿），TIP = 友好建议（蓝），WARN = 需要留意（琥珀）。 */
enum class CoachTone {
    GOOD, TIP, WARN
}

/** 三分线四个交点（归一化坐标）。 */
enum class ThirdsPoint(val xNorm: Float, val yNorm: Float) {
    LEFT_TOP(1f / 3f, 1f / 3f),
    RIGHT_TOP(2f / 3f, 1f / 3f),
    LEFT_BOTTOM(1f / 3f, 2f / 3f),
    RIGHT_BOTTOM(2f / 3f, 2f / 3f)
}

/** 画面四边（用于边缘截断 / 头脚空间提醒的叠加括角）。 */
enum class FrameEdge {
    LEFT, RIGHT, TOP, BOTTOM
}

/** 建议动作：同时驱动短文案标签、叠加层箭头方向与单测断言。 */
enum class CoachAction(val label: String) {
    NONE(""),
    HOLD("保持"),
    STEP_CLOSER("走近一点"),
    STEP_BACK("退后半步"),
    MOVE_TO_THIRDS("移到三分线交点"),
    PAN_LEFT("镜头向左轻移一点"),
    PAN_RIGHT("镜头向右轻移一点"),
    TILT_UP("镜头稍微上抬一点"),
    TILT_DOWN("镜头稍微下压一点"),
    ROTATE_CCW("逆时针微转手机"),
    ROTATE_CW("顺时针微转手机")
}

/**
 * 单条取景引导提示。
 *
 * [key] 为稳定规则标识（不含具体角度等数值）；[signature] 不含动态数值，供 [FramingCoachState.structuralKey]
 * 做状态去抖，避免角度逐度变化导致提示闪烁。
 */
data class FramingHint(
    val key: String,
    val kind: CoachHintKind,
    val tone: CoachTone,
    /** 面向用户的友好短文案（建议不超过 24 个汉字，叠加条最多显示 2 行）。 */
    val headline: String,
    val action: CoachAction = CoachAction.NONE,
    /** 构图提示对应的三分线交点（叠加层画目标圈与移动方向箭头）。 */
    val ruleOfThirds: ThirdsPoint? = null,
    /** 需要在叠加层标出的画面边缘（贴边 / 顶部 / 底部提醒）。 */
    val edges: Set<FrameEdge> = emptySet(),
    /** 水平提醒时的倾斜角绝对值（整数度，0 表示水平）。 */
    val tiltDeg: Int? = null,
    /** 景别建议指向的目标景别。 */
    val suggestedShotType: ShotType? = null,
    /** 排序优先级：数值越小越靠前（同类中先展示更紧急的提醒）。 */
    val priority: Int = 0
) {
    val signature: String
        get() = buildString {
            append(key).append(':').append(tone.name).append(':').append(action.name)
            append(':').append(ruleOfThirds?.name ?: "-")
            append(':').append(edges.sortedBy { it.ordinal }.joinToString(",") { it.name })
            append(':').append(suggestedShotType?.name ?: "-")
        }
}

/**
 * 取景教练当前输出（已按优先级排序、最多 [com.cuelens.app.edge.FramingCoachEngine.MAX_HINTS] 条）。
 */
data class FramingCoachState(
    val hints: List<FramingHint> = emptyList(),
    /** 换算到取景视图可见区域后的平滑观察（供叠加层画主体框 / 贴边 / 留白）。 */
    val observation: CompositionObservation? = null,
    /** 是否绘制主体角框（置信度足够且主体未铺满整屏）。 */
    val subjectBoxVisible: Boolean = false,
    /** 当前水平仪倾斜角（原始连续值，用于叠加层与状态判断）。 */
    val tiltDeg: Float = 0f,
    /** 是否处于水平容差内。 */
    val level: Boolean = true
) {
    val primary: FramingHint?
        get() = hints.firstOrNull()

    /** 结构签名：只包含规则 / 状态 / 动作 / 几何标记，不含角度等数值，用于节流与去抖。 */
    val structuralKey: String
        get() = buildString {
            append(if (level) "L" else "T")
            append('|').append(if (subjectBoxVisible) "box" else "nobox")
            hints.forEach { append('|').append(it.signature) }
        }
}

/**
 * 取景教练单次输入（随 ImageAnalysis 的 250ms 节流帧更新）。
 *
 * @param observation     当前帧构图观察（分析帧坐标系）
 * @param inferredShotType 端侧景别推断结果
 * @param slotShotType    当前锁定槽位的景别意图（未锁定时为 null）
 * @param horizonTiltDeg  水平仪倾斜角（度；正值表示画面地平线右上翘）
 * @param viewAspectRatio 取景视图可见区域宽高比（宽/高）；<=0 表示未知，按分析帧原比例处理
 * @param mirrorHorizontally 前置摄像头预览左右镜像；规则与叠加统一换算为用户看到的左右
 */
data class FramingCoachInput(
    val observation: CompositionObservation?,
    val inferredShotType: ShotType,
    val slotShotType: ShotType? = null,
    val horizonTiltDeg: Float = 0f,
    val viewAspectRatio: Float = 0f,
    val mirrorHorizontally: Boolean = false
)
