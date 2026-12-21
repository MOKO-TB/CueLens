package com.cuelens.app.cover

/**
 * 极简封面排版工坊数据模型（纯端侧 Canvas 渲染，无生成式模型）。
 */
enum class CoverLayoutStyle(val label: String) {
    MAGAZINE("杂志留白"),
    GRADIENT_BOTTOM("底部渐变"),
    MINIMAL_TAG("极简标签")
}

enum class CoverAspectPreset(
    val label: String,
    val widthPx: Int,
    val heightPx: Int
) {
    PORTRAIT_3_4("3:4 竖封", 1080, 1440),
    LANDSCAPE_16_9("16:9 横封", 1920, 1080)
}

data class CoverSpec(
    val title: String,
    val subtitle: String,
    val tagText: String = "CUELENS",
    val style: CoverLayoutStyle = CoverLayoutStyle.GRADIENT_BOTTOM,
    val aspect: CoverAspectPreset = CoverAspectPreset.PORTRAIT_3_4
)

object CoverSpecPlanner {
    /**
     * 规范化封面文案（仅使用真实工程标题/事实/口述，绝不编造虚假信息）。
     */
    fun normalize(
        rawTitle: String,
        rawSubtitle: String,
        rawTag: String,
        style: CoverLayoutStyle,
        aspect: CoverAspectPreset
    ): CoverSpec {
        val title = rawTitle.trim().take(24).ifBlank { "未命名随拍" }
        val subtitle = rawSubtitle.trim().take(42)
        val tag = rawTag.trim().take(12).ifBlank { "CUELENS" }
        return CoverSpec(
            title = title,
            subtitle = subtitle,
            tagText = tag,
            style = style,
            aspect = aspect
        )
    }

    /**
     * 计算居中裁切源图到目标封面画幅的采样矩形 (left, top, right, bottom)。
     */
    fun computeCenterCropRect(srcW: Int, srcH: Int, dstW: Int, dstH: Int): IntArray {
        val safeSw = srcW.coerceAtLeast(1)
        val safeSh = srcH.coerceAtLeast(1)
        val srcAr = safeSw.toFloat() / safeSh
        val dstAr = dstW.coerceAtLeast(1).toFloat() / dstH.coerceAtLeast(1)
        return if (srcAr > dstAr) {
            val cropW = (safeSh * dstAr).toInt().coerceIn(1, safeSw)
            val left = (safeSw - cropW) / 2
            intArrayOf(left, 0, left + cropW, safeSh)
        } else {
            val cropH = (safeSw / dstAr).toInt().coerceIn(1, safeSh)
            val top = (safeSh - cropH) / 2
            intArrayOf(0, top, safeSw, top + cropH)
        }
    }
}
