package com.cuelens.app.edge

import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SensitiveCategory
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * 手动脱敏区域的纯 Kotlin 逻辑层（无 Android 依赖，支持 JVM 单测）：
 *
 * - [encode] / [decode]：片段上的 JSON 持久化编解码（容错：非法条目跳过，不抛异常）；
 * - [normalize]：矩形归一化夹取（0..1、翻转修正、最小尺寸、时间区间修正）；
 * - [layoutFor] + [toView*] / [toNorm*]：预览画面「原片归一化坐标 ↔ 视图像素」映射，
 *   同时支持等比适配（黑边 letterbox）与铺满裁切（center-crop）两种显示模式；
 * - [rectFromDrag]：拖拽绘制 → 归一化矩形（过小忽略）；
 * - [activeAt] / [hitTest]：按原片时间筛选生效区域与点选命中；
 * - [mergeOverlapping]：同效果、时间重叠且矩形相交的区域合并为最小外接矩形。
 */
object ManualRedactionCodec {

    /** 归一化最小边长：小于该值的拖拽视为误触。 */
    const val MIN_REGION_NORM = 0.03f

    /** 像素最小拖拽距离：低于该值视为点击（用于删除已有框）。 */
    const val MIN_DRAG_PX = 18f

    private const val DEFAULT_ASPECT = 16f / 9f
    private const val INTERSECT_EPSILON = 0.01f
    private const val MAX_NOTE_LENGTH = 120

    private var idCounter = 0

    /** 生成稳定且不依赖数据库的区域 ID。 */
    @Synchronized
    fun newRegionId(): String {
        idCounter = (idCounter + 1) % 100_000
        return "mr_${System.currentTimeMillis()}_${idCounter}"
    }

    // ---------------------------------------------------------------------
    // 归一化 / 构造
    // ---------------------------------------------------------------------

    /**
     * 把任意矩形修正为合法的归一化区域：夹取到 0..1、翻转负宽高、保证最小尺寸、修正时间区间
     * （结束 ≤ 开始 → 视为整段；负值归零）。
     */
    fun normalize(region: ManualRedactionRegion): ManualRedactionRegion {
        val l = finite(region.leftNorm, 0f).coerceIn(0f, 1f)
        val t = finite(region.topNorm, 0f).coerceIn(0f, 1f)
        val r = finite(region.rightNorm, 0f).coerceIn(0f, 1f)
        val b = finite(region.bottomNorm, 0f).coerceIn(0f, 1f)
        var left = min(l, r)
        var right = max(l, r)
        var top = min(t, b)
        var bottom = max(t, b)
        if (right - left < MIN_REGION_NORM) {
            val cx = ((left + right) / 2f).coerceIn(MIN_REGION_NORM / 2f, 1f - MIN_REGION_NORM / 2f)
            left = cx - MIN_REGION_NORM / 2f
            right = cx + MIN_REGION_NORM / 2f
        }
        if (bottom - top < MIN_REGION_NORM) {
            val cy = ((top + bottom) / 2f).coerceIn(MIN_REGION_NORM / 2f, 1f - MIN_REGION_NORM / 2f)
            top = cy - MIN_REGION_NORM / 2f
            bottom = cy + MIN_REGION_NORM / 2f
        }
        var startMs = region.startMs.coerceAtLeast(0L)
        var endMs = region.endMs
        if (endMs <= 0L || endMs <= startMs) {
            if (startMs <= 0L) {
                startMs = 0L
                endMs = 0L
            } else {
                // 只有起点没有终点：视为从起点到片段结束，用终点 = Long.MAX_VALUE 不合适，故回退整段
                startMs = 0L
                endMs = 0L
            }
        }
        return region.copy(
            leftNorm = left,
            topNorm = top,
            rightNorm = right,
            bottomNorm = bottom,
            startMs = startMs,
            endMs = endMs,
            confidence = finite(region.confidence, 1f).coerceIn(0f, 1f),
            note = region.note.take(MAX_NOTE_LENGTH)
        )
    }

    /**
     * 拖拽起止点（视图像素）→ 归一化区域。拖拽距离过小（[MIN_DRAG_PX]）或区域过小时返回 null。
     */
    fun rectFromDrag(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        layout: ContentLayout,
        effect: RedactionEffect,
        startMs: Long = 0L,
        endMs: Long = 0L
    ): ManualRedactionRegion? {
        if (kotlin.math.abs(endX - startX) < MIN_DRAG_PX || kotlin.math.abs(endY - startY) < MIN_DRAG_PX) {
            return null
        }
        val raw = ManualRedactionRegion(
            id = newRegionId(),
            leftNorm = toNormX(layout, startX),
            topNorm = toNormY(layout, startY),
            rightNorm = toNormX(layout, endX),
            bottomNorm = toNormY(layout, endY),
            effect = effect,
            startMs = startMs,
            endMs = endMs
        )
        val normalized = normalize(raw)
        if (normalized.widthNorm < MIN_REGION_NORM || normalized.heightNorm < MIN_REGION_NORM) return null
        return normalized
    }

    // ---------------------------------------------------------------------
    // 编解码
    // ---------------------------------------------------------------------

    fun encode(regions: List<ManualRedactionRegion>): String {
        val arr = JSONArray()
        regions.forEach { region ->
            val obj = JSONObject()
                .put("id", region.id)
                .put("l", region.leftNorm.toDouble())
                .put("t", region.topNorm.toDouble())
                .put("r", region.rightNorm.toDouble())
                .put("b", region.bottomNorm.toDouble())
                .put("e", region.effect.name)
                .put("s", region.startMs)
                .put("en", region.endMs)
            // 新增字段按需写入：普通手绘框保持精简 JSON，旧版本读取时忽略未知键
            if (region.source != RedactionSource.MANUAL) obj.put("src", region.source.name)
            region.category?.let { obj.put("cat", it.name) }
            if (region.confidence != 1f || region.isAutoSensitive) obj.put("conf", region.confidence.toDouble())
            if (region.note.isNotBlank()) obj.put("note", region.note)
            arr.put(obj)
        }
        return arr.toString()
    }

    /** 解码片段上的 JSON；空串 / 非法 JSON / 非法条目均安全回退为空或跳过。 */
    fun decode(json: String?): List<ManualRedactionRegion> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { idx ->
                val o = arr.optJSONObject(idx) ?: return@mapNotNull null
                val l = o.optDouble("l", Double.NaN)
                val t = o.optDouble("t", Double.NaN)
                val r = o.optDouble("r", Double.NaN)
                val b = o.optDouble("b", Double.NaN)
                if (l.isNaN() || t.isNaN() || r.isNaN() || b.isNaN()) return@mapNotNull null
                val raw = ManualRedactionRegion(
                    id = o.optString("id", "").ifBlank { newRegionId() },
                    leftNorm = l.toFloat(),
                    topNorm = t.toFloat(),
                    rightNorm = r.toFloat(),
                    bottomNorm = b.toFloat(),
                    effect = RedactionEffect.fromNameSafe(o.optString("e", null)),
                    startMs = o.optLong("s", 0L),
                    endMs = o.optLong("en", 0L),
                    source = RedactionSource.fromNameSafe(o.optString("src", null)),
                    category = SensitiveCategory.fromNameSafe(o.optString("cat", null)),
                    confidence = o.optDouble("conf", 1.0).let { if (it.isNaN()) 1f else it.toFloat() },
                    note = o.optString("note", "")
                )
                val normalized = normalize(raw)
                // 完全越界（夹取后仍无面积）的条目视为损坏
                if (normalized.widthNorm <= 0f || normalized.heightNorm <= 0f) null else normalized
            }
        }.getOrDefault(emptyList())
    }

    // ---------------------------------------------------------------------
    // 时间筛选 / 命中
    // ---------------------------------------------------------------------

    fun activeAt(regions: List<ManualRedactionRegion>, sourceMs: Long): List<ManualRedactionRegion> {
        if (sourceMs < 0L) return regions.filter { it.isWholeClip }
        return regions.filter { it.isActiveAt(sourceMs) }
    }

    /** 点选命中：返回生效中且包含该点的最小区域（便于选中重叠中的小框）。 */
    fun hitTest(
        regions: List<ManualRedactionRegion>,
        xNorm: Float,
        yNorm: Float,
        sourceMs: Long
    ): ManualRedactionRegion? {
        return activeAt(regions, sourceMs).let { hitTestIn(it, xNorm, yNorm) }
    }

    /** 点选命中（忽略时间区间）：编辑模式下允许选中当前时刻未显示的时间限定框。 */
    fun hitTestAny(
        regions: List<ManualRedactionRegion>,
        xNorm: Float,
        yNorm: Float
    ): ManualRedactionRegion? = hitTestIn(regions, xNorm, yNorm)

    private fun hitTestIn(
        regions: List<ManualRedactionRegion>,
        xNorm: Float,
        yNorm: Float
    ): ManualRedactionRegion? {
        return regions
            .filter { xNorm in it.leftNorm..it.rightNorm && yNorm in it.topNorm..it.bottomNorm }
            .minByOrNull { it.widthNorm * it.heightNorm }
    }

    // ---------------------------------------------------------------------
    // 合并
    // ---------------------------------------------------------------------

    /**
     * 合并重叠区域：同一效果、时间区间相交（整段与任何区间相交）且矩形相交（含 [INTERSECT_EPSILON] 容差）
     * 的区域合并为一个最小外接矩形，时间取并集（任一为整段则结果为整段）。保留列表中靠前区域的 id。
     *
     * 来源元数据：仅当两个区域都是敏感自动框（`SENSITIVE_AUTO`）时结果仍为自动框（受总开关控制）；
     * 只要有一方是手动 / 模板框，结果保留为手动 / 模板框（避免关闭敏感信息开关后丢失用户显式保护的区域）。
     */
    fun mergeOverlapping(regions: List<ManualRedactionRegion>): List<ManualRedactionRegion> {
        if (regions.size < 2) return regions
        val merged = regions.map { normalize(it) }.toMutableList()
        var changed = true
        while (changed) {
            changed = false
            outer@ for (i in merged.indices) {
                for (j in i + 1 until merged.size) {
                    val a = merged[i]
                    val b = merged[j]
                    if (a.effect != b.effect) continue
                    if (!timeOverlaps(a, b)) continue
                    if (!rectsIntersect(a, b)) continue
                    merged[i] = mergePair(a, b)
                    merged.removeAt(j)
                    changed = true
                    break@outer
                }
            }
        }
        return merged
    }

    private fun timeOverlaps(a: ManualRedactionRegion, b: ManualRedactionRegion): Boolean {
        if (a.isWholeClip || b.isWholeClip) return true
        return a.startMs <= b.endMs && b.startMs <= a.endMs
    }

    private fun rectsIntersect(a: ManualRedactionRegion, b: ManualRedactionRegion): Boolean {
        val eps = INTERSECT_EPSILON
        return a.leftNorm <= b.rightNorm + eps && b.leftNorm <= a.rightNorm + eps &&
            a.topNorm <= b.bottomNorm + eps && b.topNorm <= a.bottomNorm + eps
    }

    private fun mergePair(a: ManualRedactionRegion, b: ManualRedactionRegion): ManualRedactionRegion {
        val wholeClip = a.isWholeClip || b.isWholeClip
        // 合并后的来源：仅当两者都是敏感自动框时才仍受总开关控制；
        // 只要有一方是用户手动 / 模板框，合并结果就保留为手动 / 模板（避免关闭开关后失去用户显式保护的区域）。
        val mergedSource = when {
            a.isAutoSensitive && b.isAutoSensitive -> RedactionSource.SENSITIVE_AUTO
            a.source == RedactionSource.TEMPLATE || b.source == RedactionSource.TEMPLATE -> RedactionSource.TEMPLATE
            else -> RedactionSource.MANUAL
        }
        val mergedNote = if (mergedSource == RedactionSource.SENSITIVE_AUTO) {
            listOf(a.note, b.note).filter { it.isNotBlank() }.distinct().joinToString("；").take(MAX_NOTE_LENGTH)
        } else {
            a.note.ifBlank { b.note }
        }
        return normalize(
            ManualRedactionRegion(
                id = a.id,
                leftNorm = min(a.leftNorm, b.leftNorm),
                topNorm = min(a.topNorm, b.topNorm),
                rightNorm = max(a.rightNorm, b.rightNorm),
                bottomNorm = max(a.bottomNorm, b.bottomNorm),
                effect = a.effect,
                startMs = if (wholeClip) 0L else min(a.startMs, b.startMs),
                endMs = if (wholeClip) 0L else max(a.endMs, b.endMs),
                source = mergedSource,
                category = a.category ?: b.category,
                confidence = if (mergedSource == RedactionSource.SENSITIVE_AUTO) max(a.confidence, b.confidence) else 1f,
                note = mergedNote
            )
        )
    }

    // ---------------------------------------------------------------------
    // 预览映射：原片归一化坐标 ↔ 视图像素
    // ---------------------------------------------------------------------

    /**
     * 画面在视图中的布局：
     * - [contentLeft]/[contentTop]/[contentWidth]/[contentHeight]：原片画面（含被裁切部分）在视图中的像素矩形；
     * - [srcLeft]/[srcTop]/[srcRight]/[srcBottom]：视图中实际可见的原片归一化范围（铺满裁切时小于 0..1）。
     */
    data class ContentLayout(
        val contentLeft: Float,
        val contentTop: Float,
        val contentWidth: Float,
        val contentHeight: Float,
        val srcLeft: Float,
        val srcTop: Float,
        val srcRight: Float,
        val srcBottom: Float,
        val isCropped: Boolean
    )

    /**
     * 计算布局。[cropToFill] = false 对应 PlayerView `RESIZE_MODE_FIT`（等比适配，留黑边）；
     * true 对应 `RESIZE_MODE_ZOOM`（等比铺满并居中裁切，与导出 `LAYOUT_SCALE_TO_FIT_WITH_CROP` 一致）。
     */
    fun layoutFor(
        videoAspect: Float,
        viewWidth: Float,
        viewHeight: Float,
        cropToFill: Boolean
    ): ContentLayout {
        val vw = if (viewWidth > 0f) viewWidth else 1f
        val vh = if (viewHeight > 0f) viewHeight else 1f
        val a = if (videoAspect.isFinite() && videoAspect > 0f) videoAspect else DEFAULT_ASPECT
        val viewAspect = vw / vh
        if (!cropToFill) {
            val (cw, ch) = if (a > viewAspect) vw to vw / a else vh * a to vh
            val left = (vw - cw) / 2f
            val top = (vh - ch) / 2f
            return ContentLayout(left, top, cw, ch, 0f, 0f, 1f, 1f, isCropped = false)
        }
        return if (a > viewAspect) {
            val visibleW = (viewAspect / a).coerceIn(0f, 1f)
            val x0 = (1f - visibleW) / 2f
            ContentLayout(0f, 0f, vw, vh, x0, 0f, x0 + visibleW, 1f, isCropped = true)
        } else {
            val visibleH = (a / viewAspect).coerceIn(0f, 1f)
            val y0 = (1f - visibleH) / 2f
            ContentLayout(0f, 0f, vw, vh, 0f, y0, 1f, y0 + visibleH, isCropped = true)
        }
    }

    fun toViewX(layout: ContentLayout, xNorm: Float): Float {
        val span = (layout.srcRight - layout.srcLeft).coerceAtLeast(1e-6f)
        return layout.contentLeft + (xNorm - layout.srcLeft) / span * layout.contentWidth
    }

    fun toViewY(layout: ContentLayout, yNorm: Float): Float {
        val span = (layout.srcBottom - layout.srcTop).coerceAtLeast(1e-6f)
        return layout.contentTop + (yNorm - layout.srcTop) / span * layout.contentHeight
    }

    fun toNormX(layout: ContentLayout, viewX: Float): Float {
        val span = (layout.srcRight - layout.srcLeft).coerceAtLeast(1e-6f)
        val rel = (viewX - layout.contentLeft) / layout.contentWidth.coerceAtLeast(1e-6f)
        return (layout.srcLeft + rel * span).coerceIn(0f, 1f)
    }

    fun toNormY(layout: ContentLayout, viewY: Float): Float {
        val span = (layout.srcBottom - layout.srcTop).coerceAtLeast(1e-6f)
        val rel = (viewY - layout.contentTop) / layout.contentHeight.coerceAtLeast(1e-6f)
        return (layout.srcTop + rel * span).coerceIn(0f, 1f)
    }

    /** 区域在视图中的像素矩形（已按可见范围裁切，便于绘制）。 */
    fun regionViewRect(layout: ContentLayout, region: ManualRedactionRegion): FloatArray {
        val left = toViewX(layout, region.leftNorm)
        val top = toViewY(layout, region.topNorm)
        val right = toViewX(layout, region.rightNorm)
        val bottom = toViewY(layout, region.bottomNorm)
        return floatArrayOf(
            max(left, layout.contentLeft),
            max(top, layout.contentTop),
            min(right, layout.contentLeft + layout.contentWidth),
            min(bottom, layout.contentTop + layout.contentHeight)
        )
    }

    private fun finite(v: Float, fallback: Float): Float = if (v.isFinite()) v else fallback
}
