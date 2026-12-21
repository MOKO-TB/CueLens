package com.cuelens.app.matchcut

/**
 * 幽灵叠影接镜模式（纯端侧像素边缘轮廓 + 半透明重影，无生成式模型）。
 */
enum class MatchCutMode(
    val label: String,
    val overlayAlpha: Float,
    val edgeColorArgb: Long
) {
    SILHOUETTE_ONLY("线稿叠影", 0.78f, 0xFF38BDF8),
    SOFT_GHOST("半透重影", 0.42f, 0xFFFFFFFF),
    CROSS_FADE("双帧校准", 0.62f, 0xFF34D399)
}

/**
 * 上一镜尾帧的端侧边缘模板。
 * 尺寸已下采样到 maxSide=160，仅保留在内存中用于实时叠影与重心对齐计算。
 */
data class MatchCutTemplate(
    val clipId: Long,
    val width: Int,
    val height: Int,
    val edgeMask: FloatArray,
    val centroidX: Float,
    val centroidY: Float,
    val coverageRatio: Float,
    val label: String = "上一镜尾帧"
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MatchCutTemplate) return false
        return clipId == other.clipId &&
            width == other.width &&
            height == other.height &&
            edgeMask.contentEquals(other.edgeMask) &&
            centroidX == other.centroidX &&
            centroidY == other.centroidY &&
            coverageRatio == other.coverageRatio &&
            label == other.label
    }

    override fun hashCode(): Int {
        var result = clipId.hashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + edgeMask.contentHashCode()
        result = 31 * result + centroidX.hashCode()
        result = 31 * result + centroidY.hashCode()
        result = 31 * result + coverageRatio.hashCode()
        result = 31 * result + label.hashCode()
        return result
    }
}

/**
 * 当前取景画面与尾帧模板的对齐评估结果。
 */
data class MatchCutAlignment(
    val score: Int,
    val dxNorm: Float,
    val dyNorm: Float,
    val isAligned: Boolean,
    val guidanceText: String
)

data class MatchCutUiState(
    val enabled: Boolean = false,
    val mode: MatchCutMode = MatchCutMode.SILHOUETTE_ONLY,
    val template: MatchCutTemplate? = null,
    val alignment: MatchCutAlignment? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)
