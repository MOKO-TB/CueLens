package com.cuelens.app.model

/**
 * 手动脱敏框的遮盖样式。
 *
 * 导出链路通过 Media3 `BitmapOverlay` 在画面上叠加不透明纹理：马赛克 = 像素网格块，模糊 = 磨砂玻璃。
 * 两者均为「叠加遮盖」而非对原帧重新采样像素，与既有自动路人脱敏叠层保持一致口径。
 */
enum class RedactionEffect(val displayName: String, val description: String) {
    MOSAIC("马赛克", "像素网格块，完全遮盖"),
    BLUR("模糊", "磨砂玻璃质感，完全遮盖");

    companion object {
        fun fromNameSafe(raw: String?): RedactionEffect {
            return entries.firstOrNull { it.name == raw } ?: MOSAIC
        }
    }
}

/**
 * 脱敏框来源：
 * - [MANUAL]：用户在画面上手动拖拽绘制；
 * - [TEMPLATE]：按敏感类别模板（车牌 / 门牌地址 / 证件 / 屏幕通知）点按放置，仍属用户手动补框；
 * - [SENSITIVE_AUTO]：端侧敏感信息启发式扫描自动生成，受「敏感信息脱敏」总开关控制（关闭后不参与预览与导出）。
 */
enum class RedactionSource(val displayName: String) {
    MANUAL("手动绘制"),
    TEMPLATE("模板补框"),
    SENSITIVE_AUTO("敏感自动");

    companion object {
        fun fromNameSafe(raw: String?): RedactionSource {
            return entries.firstOrNull { it.name == raw } ?: MANUAL
        }
    }
}

/**
 * 矩形脱敏区域（归一化坐标 0f..1f，相对原片画面，不含黑边与画幅裁切）。
 *
 * 时间区间以「原片时间」表示（与 `ClipEntity.trimStartMs / trimEndMs` 同一口径）：
 * - [startMs] = 0 且 [endMs] = 0 → 作用于整段片段；
 * - 否则仅当原片时间落在 `[startMs, endMs]` 内时显示。
 * 由于片段分割 / 复用后仍引用同一原片，区间语义天然保持正确。
 *
 * 手动框、模板框与端侧敏感信息启发式自动框共用同一模型与同一条预览 / 导出脱敏链路：
 * 自动框额外携带 [category] / [confidence] / [note] 以便界面如实标注与人工核对，
 * 并可通过 [source] 在总开关关闭时整体过滤（手动 / 模板框不受开关影响）。
 *
 * @param id 稳定标识，用于删除与撤销（使用时间戳 + 序号生成，不依赖数据库自增）。
 */
data class ManualRedactionRegion(
    val id: String,
    val leftNorm: Float,
    val topNorm: Float,
    val rightNorm: Float,
    val bottomNorm: Float,
    val effect: RedactionEffect = RedactionEffect.MOSAIC,
    val startMs: Long = 0L,
    val endMs: Long = 0L,
    /** 来源：手动绘制 / 模板补框 / 端侧敏感信息启发式自动检测。 */
    val source: RedactionSource = RedactionSource.MANUAL,
    /** 敏感类别（自动检测框与模板框携带；普通手绘框为 null）。 */
    val category: SensitiveCategory? = null,
    /** 启发式置信度 0f..1f（自动检测框使用；手动 / 模板框恒为 1）。 */
    val confidence: Float = 1f,
    /** 可解释依据（自动检测框的特征摘要，如「蓝色车牌色块 · 宽高比 3.1 · 字符列 6」）。 */
    val note: String = ""
) {
    /** 是否为端侧敏感信息启发式自动生成的脱敏框（受总开关控制）。 */
    val isAutoSensitive: Boolean get() = source == RedactionSource.SENSITIVE_AUTO

    /** 展示用来源 / 类别标签，如「敏感自动 · 车牌」「模板补框 · 证件」「手动」。 */
    fun originLabel(): String {
        val cat = category?.shortLabel
        return when (source) {
            RedactionSource.SENSITIVE_AUTO -> if (cat != null) "敏感自动 · $cat" else "敏感自动"
            RedactionSource.TEMPLATE -> if (cat != null) "模板补框 · $cat" else "模板补框"
            RedactionSource.MANUAL -> if (cat != null) "手动 · $cat" else "手动"
        }
    }

    val widthNorm: Float get() = (rightNorm - leftNorm).coerceAtLeast(0f)
    val heightNorm: Float get() = (bottomNorm - topNorm).coerceAtLeast(0f)

    /** 是否作用于整段片段（无时间限制）。 */
    val isWholeClip: Boolean get() = endMs <= 0L || (startMs <= 0L && endMs <= 0L)

    /** 原片时间 [sourceMs] 时是否生效（整段区域恒生效；区间含两端点）。 */
    fun isActiveAt(sourceMs: Long): Boolean {
        if (isWholeClip) return true
        return sourceMs in startMs..endMs
    }

    /** 时间范围说明文字（整段 / 秒级区间）。 */
    fun timeLabel(): String {
        if (isWholeClip) return "整段"
        return String.format(java.util.Locale.US, "%.1fs~%.1fs", startMs / 1000f, endMs / 1000f)
    }
}
