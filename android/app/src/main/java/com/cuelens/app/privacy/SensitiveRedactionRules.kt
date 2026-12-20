package com.cuelens.app.privacy

import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SensitiveCategory
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * 单个片段的敏感信息启发式扫描记录（持久化到 `ClipEntity.sensitiveScanJson`）。
 *
 * - [scannedAtMs] > 0 表示该片段已扫描过，自动分析不会重复触发（用户删除的误报框不会在重新进入剪辑台时被重新加回）；
 * - [noFrame] = true 表示未能从原片抽取到任何画面帧（文件缺失 / 解码失败），此时不产生候选框。
 */
data class SensitiveScanInfo(
    val scannedAtMs: Long = 0L,
    val engineLabel: String = "",
    val sampledFrames: Int = 0,
    val candidatesFound: Int = 0,
    val autoRegions: Int = 0,
    val elapsedMs: Long = 0L,
    val noFrame: Boolean = false
) {
    val isScanned: Boolean get() = scannedAtMs > 0L
}

/**
 * 敏感信息脱敏的纯 Kotlin 规则 / 几何层（无 Android 依赖，支持 JVM 单测）：
 *
 * - 手动框模板几何：[templateRegion] 按类别宽高比与当前画幅计算归一化矩形（点按画面任意位置居中放置）；
 * - 总开关过滤：[regionsForRender] 在开关关闭时剔除 `SENSITIVE_AUTO` 自动框，手动 / 模板框始终保留；
 * - 重扫合并：[mergeAutoScan] 用新一轮检测结果替换旧自动框、保留手动 / 模板框、跳过与手动框高度重叠的候选、
 *   对候选做非极大值抑制并限制数量；
 * - 统计与编解码：[countByCategory] / [summaryLine] 与 [encodeScanInfo] / [decodeScanInfo]。
 */
object SensitiveRedactionRules {

    /** 模板框与画面边缘的最小留白。 */
    const val TEMPLATE_EDGE_MARGIN = 0.015f

    /** 模板最大高度（占画面高度），避免竖屏下模板溢出画面。 */
    const val TEMPLATE_MAX_HEIGHT_NORM = 0.86f

    /** 模板最大宽度（占画面宽度）。 */
    const val TEMPLATE_MAX_WIDTH_NORM = 0.90f

    /** 自动候选与已有手动 / 模板框的 IoU 达到该值时视为已被人工覆盖，不再重复添加。 */
    const val MANUAL_DUPLICATE_IOU = 0.5f

    /** 同一类别自动候选之间的 NMS IoU 阈值。 */
    const val CANDIDATE_NMS_SAME_CATEGORY_IOU = 0.35f

    /** 不同类别自动候选之间的 NMS IoU 阈值。 */
    const val CANDIDATE_NMS_CROSS_CATEGORY_IOU = 0.45f

    /** 单个片段最多保留的自动敏感脱敏框数量。 */
    const val MAX_AUTO_REGIONS_PER_CLIP = 6

    /** 交集占较小矩形面积达到该值时视为“小框被大框包含”的重复区域（与 IoU 一起用于去重）。 */
    const val CONTAINMENT_SUPPRESS = 0.65f

    private const val DEFAULT_ASPECT = 16f / 9f

    // ---------------------------------------------------------------------
    // 几何
    // ---------------------------------------------------------------------

    /** 两个归一化矩形的交并比（IoU）；任一矩形无面积时为 0。 */
    fun iou(a: ManualRedactionRegion, b: ManualRedactionRegion): Float {
        val interW = min(a.rightNorm, b.rightNorm) - max(a.leftNorm, b.leftNorm)
        val interH = min(a.bottomNorm, b.bottomNorm) - max(a.topNorm, b.topNorm)
        if (interW <= 0f || interH <= 0f) return 0f
        val inter = interW * interH
        val areaA = a.widthNorm * a.heightNorm
        val areaB = b.widthNorm * b.heightNorm
        val union = areaA + areaB - inter
        return if (union <= 1e-6f) 0f else (inter / union).coerceIn(0f, 1f)
    }

    /** 交集面积占较小矩形面积的比例（0..1）：用于识别「小框完全落在大框内」的重复候选（此时 IoU 可能很低）。 */
    fun containmentRatio(a: ManualRedactionRegion, b: ManualRedactionRegion): Float {
        val interW = min(a.rightNorm, b.rightNorm) - max(a.leftNorm, b.leftNorm)
        val interH = min(a.bottomNorm, b.bottomNorm) - max(a.topNorm, b.topNorm)
        if (interW <= 0f || interH <= 0f) return 0f
        val minArea = min(a.widthNorm * a.heightNorm, b.widthNorm * b.heightNorm)
        if (minArea <= 1e-6f) return 0f
        return ((interW * interH) / minArea).coerceIn(0f, 1f)
    }

    /** 强重叠判定：IoU ≥ [iouThreshold] 或交集占较小矩形 ≥ [CONTAINMENT_SUPPRESS]。 */
    fun strongOverlap(a: ManualRedactionRegion, b: ManualRedactionRegion, iouThreshold: Float): Boolean =
        iou(a, b) >= iouThreshold || containmentRatio(a, b) >= CONTAINMENT_SUPPRESS

    /**
     * 生成某一敏感类别的模板框：保持真实像素宽高比（相对原片画面 [frameAspect] = 宽/高），
     * 以 ([centerXNorm], [centerYNorm]) 为模板中心并夹取在画面内。
     *
     * 模板较长边的物理长度 = [SensitiveCategory.templateLongSideFrac] × 画面短边；
     * 若计算结果超出画面（例如竖屏视频里的竖向屏幕模板），等比缩小到最大宽 / 高以内。
     */
    fun templateRegion(
        category: SensitiveCategory,
        frameAspect: Float,
        centerXNorm: Float = 0.5f,
        centerYNorm: Float = 0.5f,
        effect: RedactionEffect = RedactionEffect.MOSAIC,
        startMs: Long = 0L,
        endMs: Long = 0L,
        id: String = ManualRedactionCodec.newRegionId()
    ): ManualRedactionRegion {
        val aspect = if (frameAspect.isFinite() && frameAspect > 0.05f) frameAspect else DEFAULT_ASPECT
        // 以画面短边为 1 个单位描述画面：宽 w、高 h
        val frameW = if (aspect >= 1f) aspect else 1f
        val frameH = if (aspect >= 1f) 1f else 1f / aspect
        val templateAspect = category.templateAspect.coerceAtLeast(0.1f)
        val frac = category.templateLongSideFrac.coerceIn(0.05f, 0.95f)
        val widthPx: Float
        val heightPx: Float
        if (templateAspect >= 1f) {
            widthPx = frac
            heightPx = widthPx / templateAspect
        } else {
            heightPx = frac
            widthPx = heightPx * templateAspect
        }
        var widthNorm = widthPx / frameW
        var heightNorm = heightPx / frameH
        val scale = minOf(
            1f,
            TEMPLATE_MAX_WIDTH_NORM / widthNorm.coerceAtLeast(1e-6f),
            TEMPLATE_MAX_HEIGHT_NORM / heightNorm.coerceAtLeast(1e-6f)
        )
        widthNorm = (widthNorm * scale).coerceIn(ManualRedactionCodec.MIN_REGION_NORM, 0.96f)
        heightNorm = (heightNorm * scale).coerceIn(ManualRedactionCodec.MIN_REGION_NORM, 0.96f)

        val cx = finite(centerXNorm, 0.5f).coerceIn(widthNorm / 2f + TEMPLATE_EDGE_MARGIN, 1f - widthNorm / 2f - TEMPLATE_EDGE_MARGIN)
        val cy = finite(centerYNorm, 0.5f).coerceIn(heightNorm / 2f + TEMPLATE_EDGE_MARGIN, 1f - heightNorm / 2f - TEMPLATE_EDGE_MARGIN)
        return ManualRedactionCodec.normalize(
            ManualRedactionRegion(
                id = id,
                leftNorm = cx - widthNorm / 2f,
                topNorm = cy - heightNorm / 2f,
                rightNorm = cx + widthNorm / 2f,
                bottomNorm = cy + heightNorm / 2f,
                effect = effect,
                startMs = startMs,
                endMs = endMs,
                source = RedactionSource.TEMPLATE,
                category = category,
                confidence = 1f,
                note = "模板补框：${category.shortLabel}（像素宽高比≈${formatAspect(templateAspect)}:1）"
            )
        )
    }

    // ---------------------------------------------------------------------
    // 总开关过滤 / 统计
    // ---------------------------------------------------------------------

    /** 预览 / 导出的生效区域：总开关关闭时剔除自动敏感框；手动与模板框不受影响（返回新列表）。 */
    fun regionsForRender(
        regions: List<ManualRedactionRegion>,
        autoSensitiveEnabled: Boolean
    ): List<ManualRedactionRegion> {
        if (autoSensitiveEnabled) return regions
        return regions.filterNot { it.isAutoSensitive }
    }

    /** 自动敏感框（受总开关控制）。 */
    fun autoSensitiveRegions(regions: List<ManualRedactionRegion>): List<ManualRedactionRegion> =
        regions.filter { it.isAutoSensitive }

    /** 手动绘制 / 模板补框（不受总开关控制）。 */
    fun manualRegions(regions: List<ManualRedactionRegion>): List<ManualRedactionRegion> =
        regions.filterNot { it.isAutoSensitive }

    /** 按类别统计数量（按枚举顺序返回全部类别，未命中为 0）。 */
    fun countByCategory(regions: List<ManualRedactionRegion>): Map<SensitiveCategory, Int> {
        val counts = LinkedHashMap<SensitiveCategory, Int>()
        SensitiveCategory.entries.forEach { counts[it] = 0 }
        regions.forEach { region ->
            region.category?.let { cat -> counts[cat] = (counts[cat] ?: 0) + 1 }
        }
        return counts
    }

    /** 形如「车牌 1 · 门牌地址 0 · 证件 1 · 屏幕通知 0」的分类计数文本。 */
    fun formatCounts(counts: Map<SensitiveCategory, Int>): String {
        return SensitiveCategory.entries.joinToString(" · ") { cat -> "${cat.shortLabel} ${counts[cat] ?: 0}" }
    }

    /** 自动敏感框摘要文本（供卡片 / 提示使用）。 */
    fun autoSummaryLine(regions: List<ManualRedactionRegion>, enabled: Boolean): String {
        val auto = autoSensitiveRegions(regions)
        return if (!enabled) {
            "敏感信息脱敏已关闭：已保存的 ${auto.size} 个自动敏感框不参与预览与导出（手动 / 模板框不受影响，重新开启即恢复）"
        } else {
            val counts = countByCategory(auto)
            "自动敏感脱敏框 ${auto.size} 个（${formatCounts(counts)}）"
        }
    }

    // ---------------------------------------------------------------------
    // 重扫合并 / 去重
    // ---------------------------------------------------------------------

    /**
     * 把一轮新检测结果 [detected] 合并进片段已有区域 [existing]：
     * 1) 旧自动框全部移除，手动 / 模板框原样保留（保持原顺序）；
     * 2) 新候选规范化为 `SENSITIVE_AUTO`（缺失类别 / 非法矩形则跳过）；
     * 3) 与任一保留的手动 / 模板框 IoU ≥ [MANUAL_DUPLICATE_IOU] 的候选视为已被人工覆盖，跳过；
     * 4) 候选按置信度降序做 NMS（同类 IoU ≥ [CANDIDATE_NMS_SAME_CATEGORY_IOU]、跨类 IoU ≥ [CANDIDATE_NMS_CROSS_CATEGORY_IOU] 时丢弃低分者）；
     * 5) 最多保留 [maxAuto] 个自动框，按类别顺序输出（便于界面稳定展示）。
     */
    fun mergeAutoScan(
        existing: List<ManualRedactionRegion>,
        detected: List<ManualRedactionRegion>,
        maxAuto: Int = MAX_AUTO_REGIONS_PER_CLIP
    ): List<ManualRedactionRegion> {
        val manual = existing.filterNot { it.isAutoSensitive }
        if (detected.isEmpty() || maxAuto <= 0) return manual
        val normalized = detected.mapNotNull { raw ->
            if (raw.category == null) return@mapNotNull null
            val n = ManualRedactionCodec.normalize(raw)
            if (n.widthNorm <= 0f || n.heightNorm <= 0f) return@mapNotNull null
            n.copy(
                source = RedactionSource.SENSITIVE_AUTO,
                confidence = finite(n.confidence, 0f).coerceIn(0f, 1f)
            )
        }.sortedWith(
            compareByDescending<ManualRedactionRegion> { it.confidence }
                .thenBy { it.category?.ordinal ?: Int.MAX_VALUE }
                .thenBy { it.leftNorm }
                .thenBy { it.topNorm }
                .thenBy { it.id }
        )
        val accepted = mutableListOf<ManualRedactionRegion>()
        for (candidate in normalized) {
            if (accepted.size >= maxAuto) break
            if (manual.any { strongOverlap(it, candidate, MANUAL_DUPLICATE_IOU) }) continue
            val duplicate = accepted.any { kept ->
                val threshold = if (kept.category == candidate.category) {
                    CANDIDATE_NMS_SAME_CATEGORY_IOU
                } else {
                    CANDIDATE_NMS_CROSS_CATEGORY_IOU
                }
                strongOverlap(kept, candidate, threshold)
            }
            if (duplicate) continue
            accepted.add(candidate)
        }
        val orderedAuto = accepted.sortedWith(
            compareBy<ManualRedactionRegion> { it.category?.ordinal ?: Int.MAX_VALUE }
                .thenBy { it.leftNorm }
                .thenBy { it.topNorm }
                .thenBy { it.startMs }
        )
        return manual + orderedAuto
    }

    // ---------------------------------------------------------------------
    // 扫描记录编解码
    // ---------------------------------------------------------------------

    fun encodeScanInfo(info: SensitiveScanInfo): String {
        return JSONObject()
            .put("ts", info.scannedAtMs)
            .put("engine", info.engineLabel)
            .put("frames", info.sampledFrames)
            .put("found", info.candidatesFound)
            .put("auto", info.autoRegions)
            .put("elapsed", info.elapsedMs)
            .put("noFrame", info.noFrame)
            .toString()
    }

    /** 解码扫描记录；空串 / 非法 JSON / 未扫描（ts ≤ 0）返回 null。 */
    fun decodeScanInfo(json: String?): SensitiveScanInfo? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val o = JSONObject(json)
            val ts = o.optLong("ts", 0L)
            if (ts <= 0L) return null
            SensitiveScanInfo(
                scannedAtMs = ts,
                engineLabel = o.optString("engine", ""),
                sampledFrames = o.optInt("frames", 0).coerceAtLeast(0),
                candidatesFound = o.optInt("found", 0).coerceAtLeast(0),
                autoRegions = o.optInt("auto", 0).coerceAtLeast(0),
                elapsedMs = o.optLong("elapsed", 0L).coerceAtLeast(0L),
                noFrame = o.optBoolean("noFrame", false)
            )
        }.getOrNull()
    }

    private fun finite(v: Float, fallback: Float): Float = if (v.isFinite()) v else fallback

    private fun formatAspect(v: Float): String = String.format(java.util.Locale.US, "%.2f", v)
}
