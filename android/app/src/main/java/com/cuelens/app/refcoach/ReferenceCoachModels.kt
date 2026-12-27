package com.cuelens.app.refcoach

import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ShotType

/**
 * 参考大片 / 手绘草图来源类型。
 */
enum class ReferenceSourceKind(val label: String) {
    GALLERY_PHOTO("参考图"),
    HAND_SKETCH("手绘草图")
}

/**
 * 从参考图像提取的色彩统计与仿色推荐（纯端侧 CV 统计，非生成式模型）。
 */
data class ReferenceColorProfile(
    val meanLuma: Float,
    val contrastSpread: Float,
    /** 暖冷偏置：`(R - B) / 255`，正值偏暖，负值偏冷 */
    val warmthBias: Float,
    val saturationIndex: Float,
    val paletteArgb: List<Int>,
    val matchedLut: ColorLutPreset,
    val evHint: String
)

/**
 * 参考取景蓝图：边缘线稿掩膜 + 主体重心/包围盒 + 推断景别 + 推荐仿色。
 */
data class ReferenceShotBlueprint(
    val sourceKind: ReferenceSourceKind,
    val title: String,
    val width: Int,
    val height: Int,
    val edgeMask: FloatArray,
    val centroidX: Float,
    val centroidY: Float,
    /** `[left, top, right, bottom]` 归一化 0..1 */
    val subjectBoundsNorm: FloatArray,
    val estimatedShotType: ShotType,
    val thirdsAnchorLabel: String,
    val colorProfile: ReferenceColorProfile,
    val engineTag: String = ENGINE_TAG
) {
    companion object {
        const val ENGINE_TAG = "端侧构图骨架与色彩统计（纯端侧CV）"
    }
}

/**
 * 实时取景与参考蓝图的贴合度评估。
 */
data class ReferenceAlignmentResult(
    val matchScore: Int,
    val dxNorm: Float,
    val dyNorm: Float,
    val shotTypeMatched: Boolean,
    val guidanceText: String,
    val isAligned: Boolean
)
