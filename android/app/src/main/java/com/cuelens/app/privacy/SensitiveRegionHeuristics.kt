package com.cuelens.app.privacy

import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SensitiveCategory
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 采样后的低分辨率 RGB 帧（ARGB_8888 像素数组，忽略 alpha 通道；纯 Kotlin，无 Android 依赖）。
 */
class RgbFrame(
    val width: Int,
    val height: Int,
    val pixels: IntArray
) {
    init {
        require(width > 0 && height > 0) { "RgbFrame 尺寸必须为正数" }
        require(pixels.size >= width * height) { "RgbFrame 像素数不足" }
    }

    fun pixel(x: Int, y: Int): Int = pixels[y * width + x]
}

/** 单帧内检测到的一个疑似敏感区域（归一化坐标 0..1，按画面原宽高）。 */
data class FrameObservation(
    val category: SensitiveCategory,
    val leftNorm: Float,
    val topNorm: Float,
    val rightNorm: Float,
    val bottomNorm: Float,
    val confidence: Float,
    val reason: String
) {
    val widthNorm: Float get() = (rightNorm - leftNorm).coerceAtLeast(0f)
    val heightNorm: Float get() = (bottomNorm - topNorm).coerceAtLeast(0f)
    val centerXNorm: Float get() = (leftNorm + rightNorm) / 2f
    val centerYNorm: Float get() = (topNorm + bottomNorm) / 2f
}

/** 带原片时间戳的单帧观测（供跨帧聚合）。 */
data class TimedObservation(
    val frameTimeMs: Long,
    val observation: FrameObservation
)

/**
 * 端侧敏感信息启发式候选检测（纯 Kotlin，无 OCR / 文本检测模型，无 Android 依赖，可 JVM 单测）。
 *
 * 只依据像素级特征给出「疑似区域」，不读取文字内容：
 * 1) 车牌：蓝 / 绿（新能源）/ 黄色高饱和色块连通域 + 横向矩形（宽高比 2.0~7.0）+ 内部高低亮度字符列（≥2 列）；
 * 2) 手机屏幕通知 / 聊天界面 & 证件：亮色低饱和矩形连通域 + 行投影文本行分析（行数、行距规律、行覆盖、跨度），
 *    竖向（0.36~0.68）或横向（1.12~2.45）面板；证件对 1.58:1（身份证 / 银行卡）/ 1.41:1（A4）宽高比与肤色人像色块加权；
 * 3) 门牌 / 地址文本：边缘密度网格 → 横向文本带连通域 + 高对比度文本行 + 每行笔画跳变次数 + 彩色底牌加权。
 *
 * 已知局限（见 [SensitiveCapabilityProbe]）：暗色模式屏幕、全屏录屏、倾斜 / 反光 / 过小目标、艺术字 / 竖排文字、
 * 白底白墙边界不清的证件等不在可靠检测范围；墙面纹理、表格、海报可能误报，需人工核对。
 */
object SensitiveRegionHeuristics {

    /** 端侧抽帧分析的目标帧宽（像素）；高度按原片画幅等比缩放。 */
    const val SAMPLE_FRAME_WIDTH: Int = 320

    /** 每段原片最多等间隔抽取的分析帧数。 */
    const val MAX_SAMPLE_FRAMES: Int = 10

    /** 单帧最多保留的候选数。 */
    const val MAX_OBSERVATIONS_PER_FRAME: Int = 6

    /** 单帧单类别最多保留的候选数。 */
    const val MAX_PER_CATEGORY_PER_FRAME: Int = 2

    /** 候选最低置信度（低于该值直接丢弃）。 */
    const val MIN_OBSERVATION_CONFIDENCE: Float = 0.32f

    /** 跨帧聚合时同一目标的最小 IoU。 */
    const val TRACK_MATCH_IOU: Float = 0.20f

    /** 自动候选跨类别去重 IoU 阈值。 */
    const val CROSS_CATEGORY_NMS_IOU: Float = 0.40f

    // ---------------------------------------------------------------------
    // 单帧检测入口
    // ---------------------------------------------------------------------

    /** 对一帧做四类敏感区域启发式检测，返回去重后的候选（按类别顺序、从左到右排序）。 */
    fun detect(frame: RgbFrame): List<FrameObservation> {
        val w = frame.width
        val h = frame.height
        val luma = computeLuma(frame)
        val plates = detectPlates(frame, luma)
        val panels = detectPanels(frame, luma)
        val texts = detectAddressText(frame, luma, plates + panels)
        return finalizeObservations(plates + panels + texts)
    }

    // ---------------------------------------------------------------------
    // 1) 车牌：颜色连通域 + 字符列
    // ---------------------------------------------------------------------

    private enum class PlateTone(val label: String, val weight: Float) {
        BLUE("蓝色", 1.00f),
        GREEN("绿色", 0.90f),
        YELLOW("黄色", 0.82f)
    }

    private fun detectPlates(frame: RgbFrame, luma: IntArray): List<FrameObservation> {
        val w = frame.width
        val h = frame.height
        val n = w * h
        val blue = BooleanArray(n)
        val green = BooleanArray(n)
        val yellow = BooleanArray(n)
        for (i in 0 until n) {
            val c = frame.pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val delta = mx - mn
            if (delta < 30) continue
            val sat = delta.toFloat() / mx
            val hue = hueDegrees(r, g, b, mx, delta)
            // 蓝色车牌（蓝底白字）
            if (mx >= 60 && sat >= 0.36f && b == mx && hue in 204f..252f) blue[i] = true
            // 新能源车牌（绿底黑字，含黄绿渐变）
            if (mx >= 82 && sat >= 0.34f && g == mx && hue in 82f..176f) green[i] = true
            // 黄牌（大车 / 教练车等，黄底黑字）
            if (mx >= 150 && sat >= 0.45f && r == mx && g >= b + 25 && hue in 38f..64f) yellow[i] = true
        }

        val out = mutableListOf<FrameObservation>()
        val minArea = max(24, n / 4000)
        listOf(
            Triple(PlateTone.BLUE, blue, 0.46f),
            Triple(PlateTone.GREEN, green, 0.46f),
            Triple(PlateTone.YELLOW, yellow, 0.40f)
        ).forEach { (tone, mask, minConf) ->
            val comps = connectedComponents(mask, w, h, minArea)
            for (comp in comps) {
                val obs = evaluatePlate(frame, luma, mask, comp, tone, minConf) ?: continue
                out.add(obs)
            }
        }
        return out
    }

    private fun evaluatePlate(
        frame: RgbFrame,
        luma: IntArray,
        mask: BooleanArray,
        comp: Component,
        tone: PlateTone,
        minConfidence: Float
    ): FrameObservation? {
        val w = frame.width
        val h = frame.height
        val bw = comp.right - comp.left + 1
        val bh = comp.bottom - comp.top + 1
        if (bh < 6 || bw < 18) return null
        val normW = bw.toFloat() / w
        if (normW < 0.05f || normW > 0.80f) return null
        // 国标车牌约 3.14:1（新能源 3.43:1），放宽到 2.2~4.4:1 以容忍透视；更长的蓝底白字横牌多为路牌 / 门牌地址牌
        val aspect = bw.toFloat() / bh
        if (aspect < 2.2f || aspect > 4.4f) return null
        val boxArea = bw * bh
        val fill = comp.area.toFloat() / boxArea
        if (fill < 0.36f) return null

        // 色块在 bbox 内的占比 & 中位亮度（作为车牌底色）
        val bgValues = IntArray(comp.area)
        var bgCount = 0
        for (y in comp.top..comp.bottom) {
            val row = y * w
            for (x in comp.left..comp.right) {
                val idx = row + x
                if (mask[idx]) bgValues[bgCount++] = luma[idx]
            }
        }
        if (bgCount <= 0) return null
        val colorRatio = bgCount.toFloat() / boxArea
        if (colorRatio < 0.30f) return null
        val plateLuma = kthSorted(bgValues, bgCount, bgCount / 2)

        // 字符列：与底色亮度差 ≥ 48 的像素视为字符 / 高光；忽略最外 1 列（边界抗锯齿）
        val glyphCols = BooleanArray(bw)
        var glyphPixels = 0
        for (x in (comp.left + 1) until comp.right) {
            var colGlyph = 0
            for (y in comp.top..comp.bottom) {
                val idx = y * w + x
                if (abs(luma[idx] - plateLuma) >= 48) {
                    colGlyph++
                    glyphPixels++
                }
            }
            if (colGlyph.toFloat() / bh >= 0.16f) glyphCols[x - comp.left] = true
        }
        val glyphRatio = glyphPixels.toFloat() / boxArea
        if (glyphRatio < 0.04f || glyphRatio > 0.62f) return null

        var runs = 0
        var firstGlyphCol = -1
        var lastGlyphCol = -1
        var prev = false
        for (i in 1 until bw - 1) {
            val cur = glyphCols[i]
            if (cur && !prev) runs++
            if (cur) {
                if (firstGlyphCol < 0) firstGlyphCol = i
                lastGlyphCol = i
            }
            prev = cur
        }
        if (runs < 2 || runs > 12) return null
        val glyphSpan = (lastGlyphCol - firstGlyphCol + 1).toFloat() / bw
        if (glyphSpan < 0.45f) return null

        val aspectScore = (1f - abs(aspect - 3.1f) / 1.5f).coerceIn(0f, 1f)
        val fillScore = ((fill - 0.36f) / 0.5f).coerceIn(0f, 1f)
        val runsScore = when (runs) {
            in 4..8 -> 1f
            in 2..3, in 9..12 -> 0.65f
            else -> 0f
        }
        val sizeScore = (normW / 0.35f).coerceIn(0f, 1f)
        val confidence = (
            0.36f * tone.weight +
                0.22f * aspectScore +
                0.14f * fillScore +
                0.18f * runsScore +
                0.10f * sizeScore
            ).coerceIn(0f, 0.92f)
        if (confidence < max(minConfidence, 0.45f)) return null

        val pad = 0.004f
        val left = (comp.left.toFloat() / w - pad).coerceIn(0f, 1f)
        val top = (comp.top.toFloat() / h - pad).coerceIn(0f, 1f)
        val right = ((comp.right + 1).toFloat() / w + pad).coerceIn(0f, 1f)
        val bottom = ((comp.bottom + 1).toFloat() / h + pad).coerceIn(0f, 1f)
        val reason = String.format(
            Locale.US,
            "%s车牌色块 · 宽高比 %.1f · 字符列 %d · 填充 %d%%",
            tone.label, aspect, runs, (fill * 100f).roundToInt()
        )
        return FrameObservation(SensitiveCategory.LICENSE_PLATE, left, top, right, bottom, confidence, reason)
    }

    // ---------------------------------------------------------------------
    // 2) 手机屏幕通知 / 聊天界面 & 证件：亮色面板 + 行投影文本行
    // ---------------------------------------------------------------------

    private class PanelAnalysis(
        val bands: Int,
        val regularRatio: Float,
        val inkCoverage: Float,
        val spanRatio: Float,
        val inkRatio: Float,
        val hasPortrait: Boolean,
        val skinRatio: Float,
        val fill: Float
    )

    private fun detectPanels(frame: RgbFrame, luma: IntArray): List<FrameObservation> {
        val w = frame.width
        val h = frame.height
        val n = w * h
        val mask = BooleanArray(n)
        for (i in 0 until n) {
            val c = frame.pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            // 亮色低饱和面板（白 / 浅灰 / 浅蓝证件底、亮色模式手机屏幕）
            if (mx >= 168 && (mx - mn) <= 44) mask[i] = true
        }
        val comps = connectedComponents(mask, w, h, minArea = max(48, (n * 0.018f).toInt()))
        val out = mutableListOf<FrameObservation>()
        for (comp in comps) {
            val bw = comp.right - comp.left + 1
            val bh = comp.bottom - comp.top + 1
            if (bw < 18 || bh < 18) continue
            val fill = comp.area.toFloat() / (bw * bh)
            if (fill < 0.58f) continue
            val nw = bw.toFloat() / w
            val nh = bh.toFloat() / h
            val areaNorm = nw * nh
            if (areaNorm < 0.02f || areaNorm > 0.86f) continue
            // 全屏画面（如整段屏幕录制）不自动整体打码，避免误把整段视频盖住
            if (nw > 0.92f && nh > 0.92f) continue
            // 竖向 0.36~0.68 覆盖常见手机屏幕（9:16≈0.56、9:19.5≈0.46），刻意排除竖版 A4（≈0.71）避免误标为屏幕
            val aspect = bw.toFloat() / bh
            val portrait = aspect in 0.36f..0.68f
            val landscape = aspect in 1.12f..2.45f
            if (!portrait && !landscape) continue

            val analysis = analyzePanel(frame, luma, mask, comp, bw, bh) ?: continue
            val bands = analysis.bands
            val docAspectScore = max(
                1f - abs(aspect - 1.585f) / 0.35f,
                1f - abs(aspect - 1.414f) / 0.25f
            ).coerceIn(0f, 1f)

            val screenRowsOk = bands >= 6 && analysis.inkCoverage >= 0.22f &&
                analysis.regularRatio >= 0.50f && analysis.spanRatio >= 0.42f
            val screenScore = if (!screenRowsOk) 0f else {
                0.30f + 0.22f * analysis.regularRatio + 0.18f * min(1f, bands / 10f) +
                    0.14f * (analysis.inkCoverage.coerceAtMost(0.6f) / 0.6f) +
                    0.10f * (if (portrait) 1f else 0.55f) + 0.06f * analysis.spanRatio
            }

            val docRowsOk = bands in 3..28 && analysis.inkCoverage >= 0.10f &&
                analysis.inkRatio in 0.02f..0.55f && landscape
            val docScore = if (!docRowsOk) 0f else {
                0.28f + 0.31f * docAspectScore + 0.16f * (if (analysis.hasPortrait) 1f else 0.30f) +
                    0.12f * min(1f, bands / 8f) + 0.10f * min(1f, analysis.inkCoverage / 0.25f) +
                    0.08f * (if (!analysis.hasPortrait && bands in 3..9) 1f else 0.4f)
            }

            val screenOk = screenScore >= 0.62f
            val docOk = docScore >= 0.64f
            val category: SensitiveCategory
            val confidence: Float
            val reason: String
            when {
                screenOk && (!docOk || screenScore >= docScore) -> {
                    category = SensitiveCategory.SCREEN_NOTIFICATION
                    confidence = screenScore.coerceAtMost(0.88f)
                    reason = String.format(
                        Locale.US,
                        "%s亮屏矩形 · 宽高比 %.2f · 文本行 %d 行 · 行距规律 %d%% · 行覆盖 %d%%",
                        if (portrait) "竖向" else "横向", aspect, bands,
                        (analysis.regularRatio * 100f).roundToInt(),
                        (analysis.inkCoverage * 100f).roundToInt()
                    )
                }
                docOk -> {
                    category = SensitiveCategory.ID_DOCUMENT
                    confidence = docScore.coerceAtMost(0.88f)
                    reason = String.format(
                        Locale.US,
                        "浅色卡片矩形 · 宽高比 %.2f · 文本行 %d 行 · 人像色块 %s",
                        aspect, bands, if (analysis.hasPortrait) "有" else "无"
                    )
                }
                else -> continue
            }
            if (confidence < MIN_OBSERVATION_CONFIDENCE) continue
            val pad = 0.005f
            val left = (comp.left.toFloat() / w - pad).coerceIn(0f, 1f)
            val top = (comp.top.toFloat() / h - pad).coerceIn(0f, 1f)
            val right = ((comp.right + 1).toFloat() / w + pad).coerceIn(0f, 1f)
            val bottom = ((comp.bottom + 1).toFloat() / h + pad).coerceIn(0f, 1f)
            out.add(FrameObservation(category, left, top, right, bottom, confidence, reason))
        }
        return out.sortedByDescending { it.confidence }.take(2)
    }

    private fun analyzePanel(
        frame: RgbFrame,
        luma: IntArray,
        mask: BooleanArray,
        comp: Component,
        bw: Int,
        bh: Int
    ): PanelAnalysis? {
        val w = frame.width
        val l = comp.left
        val t = comp.top
        val r = comp.right
        val b = comp.bottom

        // 面板底色中位亮度
        val bgValues = IntArray(comp.area)
        var bgCount = 0
        for (y in t..b) {
            val row = y * w
            for (x in l..r) {
                val idx = row + x
                if (mask[idx]) bgValues[bgCount++] = luma[idx]
            }
        }
        if (bgCount <= 0) return null
        val bgLuma = kthSorted(bgValues, bgCount, bgCount / 2)

        // 行投影：每行与底色亮度差 ≥ 46 的像素数
        val rowInk = IntArray(bh)
        var inkTotal = 0
        for (y in t..b) {
            val row = y * w
            var cnt = 0
            for (x in l..r) {
                if (abs(luma[row + x] - bgLuma) >= 46) cnt++
            }
            rowInk[y - t] = cnt
            inkTotal += cnt
        }
        val minRowInk = max(2, (bw * 0.04f).toInt())
        val maxRowInk = (bw * 0.90f).toInt()
        val maxBandHeight = (bh * 0.30f).toInt().coerceAtLeast(2)
        val bands = ArrayList<IntArray>()
        var runStart = -1
        for (ry in 0..bh) {
            val active = ry < bh && rowInk[ry] in minRowInk..maxRowInk
            if (active && runStart < 0) runStart = ry
            if (!active && runStart >= 0) {
                val runEnd = ry - 1
                if (runEnd - runStart + 1 <= maxBandHeight) bands.add(intArrayOf(runStart, runEnd))
                runStart = -1
            }
        }
        if (bands.size < 3) return null
        val rowsInBands = bands.sumOf { it[1] - it[0] + 1 }
        val inkCoverage = rowsInBands.toFloat() / bh
        val inkRatio = inkTotal.toFloat() / (bw.toFloat() * bh.toFloat())
        val heights = bands.map { it[1] - it[0] + 1 }.sorted()
        val medianH = heights[heights.size / 2].coerceAtLeast(2)
        val gapLimit = max(3, (medianH * 1.6f).roundToInt())
        var tightGaps = 0
        for (i in 1 until bands.size) {
            val gap = bands[i][0] - bands[i - 1][1] - 1
            if (gap in 1..gapLimit) tightGaps++
        }
        val regularRatio = tightGaps.toFloat() / (bands.size - 1)
        val spanRatio = (bands.last()[1] - bands.first()[0] + 1).toFloat() / bh

        // 肤色 / 人像色块（证件头像）抽样检测
        var skin = 0
        var sampled = 0
        var y = t
        while (y <= b) {
            var x = l
            while (x <= r) {
                val c = frame.pixel(x, y)
                val cr = (c shr 16) and 0xFF
                val cg = (c shr 8) and 0xFF
                val cb = c and 0xFF
                if (cr > 95 && cr > cg && cg > cb && cr - cb >= 28) {
                    val ycc = 128f - 0.168736f * cr - 0.331264f * cg + 0.5f * cb
                    val crc = 128f + 0.5f * cr - 0.418688f * cg - 0.081312f * cb
                    if (ycc in 77f..127f && crc in 133f..173f) skin++
                }
                sampled++
                x += 2
            }
            y += 2
        }
        val skinRatio = if (sampled > 0) skin.toFloat() / sampled else 0f
        val hasPortrait = skinRatio in 0.03f..0.55f
        return PanelAnalysis(
            bands = bands.size,
            regularRatio = regularRatio,
            inkCoverage = inkCoverage,
            spanRatio = spanRatio,
            inkRatio = inkRatio,
            hasPortrait = hasPortrait,
            skinRatio = skinRatio,
            fill = comp.area.toFloat() / (bw.toFloat() * bh.toFloat())
        )
    }

    // ---------------------------------------------------------------------
    // 3) 门牌 / 地址文本：边缘网格 → 文本带连通域 + 笔画跳变
    // ---------------------------------------------------------------------

    private fun detectAddressText(
        frame: RgbFrame,
        luma: IntArray,
        occupied: List<FrameObservation>
    ): List<FrameObservation> {
        val w = frame.width
        val h = frame.height
        if (w < 48 || h < 32) return emptyList()
        val edges = BooleanArray(w * h)
        for (y in 0 until h - 1) {
            val row = y * w
            val next = (y + 1) * w
            for (x in 0 until w - 1) {
                val c = luma[row + x]
                val gx = abs(luma[row + x + 1] - c)
                val gy = abs(luma[next + x] - c)
                if (gx + gy >= 44) edges[row + x] = true
            }
        }
        val cell = max(4, min(w, h) / 28)
        val cols = w / cell
        val rows = h / cell
        if (cols < 6 || rows < 4) return emptyList()
        val textCell = BooleanArray(cols * rows)
        val cellArea = (cell * cell).toFloat()
        for (gy in 0 until rows) {
            for (gx in 0 until cols) {
                var cnt = 0
                for (yy in 0 until cell) {
                    val row = (gy * cell + yy) * w + gx * cell
                    for (xx in 0 until cell) {
                        if (edges[row + xx]) cnt++
                    }
                }
                val density = cnt / cellArea
                if (density in 0.06f..0.62f) textCell[gy * cols + gx] = true
            }
        }
        // 水平膨胀 1 格，把同一行字符连成文本带
        val dilated = BooleanArray(cols * rows)
        for (gy in 0 until rows) {
            for (gx in 0 until cols) {
                val on = textCell[gy * cols + gx] ||
                    (gx > 0 && textCell[gy * cols + gx - 1]) ||
                    (gx < cols - 1 && textCell[gy * cols + gx + 1])
                dilated[gy * cols + gx] = on
            }
        }
        val gridComps = connectedComponents(dilated, cols, rows, minArea = 4)
        val out = mutableListOf<FrameObservation>()
        for (gc in gridComps) {
            val left = (gc.left * cell).coerceAtMost(w - 2)
            val top = (gc.top * cell).coerceAtMost(h - 2)
            val right = min(w - 1, (gc.right + 1) * cell - 1)
            val bottom = min(h - 1, (gc.bottom + 1) * cell - 1)
            val bw = right - left + 1
            val bh = bottom - top + 1
            if (bw < 8 || bh < 4) continue
            val normW = bw.toFloat() / w
            val normH = bh.toFloat() / h
            if (normW < 0.07f || normW > 0.80f) continue
            if (normH < 0.022f || normH > 0.32f) continue
            val aspect = bw.toFloat() / bh
            if (aspect < 1.15f || aspect > 11f) continue

            // 原始文本格占比
            var rawTextCells = 0
            var totalCells = 0
            for (cy in gc.top..gc.bottom) {
                for (cx in gc.left..gc.right) {
                    if (cx in 0 until cols && cy in 0 until rows) {
                        totalCells++
                        if (textCell[cy * cols + cx]) rawTextCells++
                    }
                }
            }
            if (totalCells <= 0) continue
            val cellFill = rawTextCells.toFloat() / totalCells
            if (cellFill < 0.22f) continue

            // bbox 内亮度中位数作为背景亮度
            val vals = IntArray(bw * bh)
            var k = 0
            for (yy in 0 until bh) {
                val row = (top + yy) * w + left
                for (xx in 0 until bw) vals[k++] = luma[row + xx]
            }
            val bgLuma = kthSorted(vals, k, k / 2)

            // 墨迹行投影 + 笔画跳变
            val ink = BooleanArray(bw * bh)
            var inkCount = 0
            for (yy in 0 until bh) {
                val row = (top + yy) * w + left
                for (xx in 0 until bw) {
                    if (abs(luma[row + xx] - bgLuma) >= 44) {
                        ink[yy * bw + xx] = true
                        inkCount++
                    }
                }
            }
            val inkRatio = inkCount.toFloat() / (bw * bh)
            if (inkRatio < 0.05f || inkRatio > 0.55f) continue
            val minRowInk = max(2, (bw * 0.035f).toInt())
            val maxRowInk = (bw * 0.90f).toInt()
            var bandCount = 0
            var activeRows = 0
            var inBand = false
            var bandHeight = 0
            var transSum = 0
            var transRows = 0
            for (yy in 0 until bh) {
                var rowInk = 0
                var flips = 0
                var prev = false
                val base = yy * bw
                for (xx in 0 until bw) {
                    val cur = ink[base + xx]
                    if (cur) rowInk++
                    if (xx == 0) {
                        if (cur) flips++
                    } else if (cur != prev) {
                        flips++
                    }
                    prev = cur
                }
                val active = rowInk in minRowInk..maxRowInk
                if (active) {
                    activeRows++
                    transSum += flips
                    transRows++
                }
                if (active && !inBand) {
                    inBand = true
                    bandHeight = 1
                } else if (active && inBand) {
                    bandHeight++
                } else if (!active && inBand) {
                    inBand = false
                    bandCount++
                    bandHeight = 0
                }
            }
            if (inBand) bandCount++
            if (bandCount !in 1..4) continue
            // 文本带在网格里可能贴合得很紧（行覆盖接近 100%），只要求不过分稀疏；纯色条由下方笔画跳变过滤
            val coverage = activeRows.toFloat() / bh
            if (coverage < 0.10f) continue
            if (transRows <= 0) continue
            val avgTransitions = transSum.toFloat() / transRows
            // 文字笔画频繁进出墨迹；纯色块 / 直线边框每行仅 1~2 次跳变
            if (avgTransitions < 2.6f) continue

            val rect = floatArrayOf(
                (left.toFloat() / w - 0.004f).coerceIn(0f, 1f),
                (top.toFloat() / h - 0.004f).coerceIn(0f, 1f),
                ((right + 1).toFloat() / w + 0.004f).coerceIn(0f, 1f),
                ((bottom + 1).toFloat() / h + 0.004f).coerceIn(0f, 1f)
            )
            val probe = FrameObservation(
                SensitiveCategory.ADDRESS_TEXT, rect[0], rect[1], rect[2], rect[3], 0f, ""
            )
            if (occupied.any { overlapsForText(probe, it) }) continue

            // 非墨迹像素的平均饱和度（蓝底白字 / 红底白字等彩色底牌加权）
            var satSum = 0f
            var nonInk = 0
            for (yy in 0 until bh) {
                val row = (top + yy) * w + left
                for (xx in 0 until bw) {
                    if (ink[yy * bw + xx]) continue
                    val c = frame.pixels[row + xx]
                    val cr = (c shr 16) and 0xFF
                    val cg = (c shr 8) and 0xFF
                    val cb = c and 0xFF
                    val mx = max(cr, max(cg, cb))
                    val mn = min(cr, min(cg, cb))
                    if (mx > 0) satSum += (mx - mn).toFloat() / mx
                    nonInk++
                }
            }
            val bgSat = if (nonInk > 0) satSum / nonInk else 0f
            val coloredSign = bgSat >= 0.28f && bgLuma in 30..235

            val transScore = ((avgTransitions - 2.5f) / 3.5f).coerceIn(0f, 1f)
            val rowScore = when (bandCount) {
                1, 2 -> 1f
                else -> 0.65f
            }
            val fillScore = ((cellFill - 0.22f) / 0.33f).coerceIn(0f, 1f)
            val sizeScore = (normW / 0.25f).coerceIn(0f, 1f)
            val confidence = (
                0.27f + 0.16f * transScore + 0.13f * rowScore + 0.12f * fillScore +
                    0.10f * sizeScore + 0.12f * (if (coloredSign) 1f else 0f)
                ).coerceAtMost(0.78f)
            if (confidence < 0.36f) continue
            val reason = String.format(
                Locale.US,
                "边缘密集文本带 · 宽高比 %.1f · 文本行 %d 行 · 笔画跳变 %.1f 次/行%s",
                aspect, bandCount, avgTransitions, if (coloredSign) " · 彩色底牌" else ""
            )
            out.add(FrameObservation(SensitiveCategory.ADDRESS_TEXT, rect[0], rect[1], rect[2], rect[3], confidence, reason))
        }
        return out.sortedByDescending { it.confidence }.take(2)
    }

    private fun overlapsForText(text: FrameObservation, other: FrameObservation): Boolean {
        if (rectIou(text, other) >= 0.10f) return true
        val cx = text.centerXNorm
        val cy = text.centerYNorm
        return cx in other.leftNorm..other.rightNorm && cy in other.topNorm..other.bottomNorm
    }

    // ---------------------------------------------------------------------
    // 单帧 NMS / 截断
    // ---------------------------------------------------------------------

    private fun finalizeObservations(observations: List<FrameObservation>): List<FrameObservation> {
        if (observations.isEmpty()) return emptyList()
        val sorted = observations.sortedWith(
            compareByDescending<FrameObservation> { it.confidence }
                .thenBy { it.category.ordinal }
                .thenBy { it.leftNorm }
                .thenBy { it.topNorm }
        )
        val kept = mutableListOf<FrameObservation>()
        val perCategory = HashMap<SensitiveCategory, Int>()
        for (obs in sorted) {
            if (obs.confidence < MIN_OBSERVATION_CONFIDENCE) continue
            if ((perCategory[obs.category] ?: 0) >= MAX_PER_CATEGORY_PER_FRAME) continue
            val overlapLimit = if (obs.category == SensitiveCategory.ADDRESS_TEXT) 0.10f else 0.22f
            if (kept.any { rectIou(obs, it) >= overlapLimit }) continue
            kept.add(obs)
            perCategory[obs.category] = (perCategory[obs.category] ?: 0) + 1
            if (kept.size >= MAX_OBSERVATIONS_PER_FRAME) break
        }
        return kept.sortedWith(
            compareBy<FrameObservation> { it.category.ordinal }
                .thenBy { it.leftNorm }
                .thenBy { it.topNorm }
        )
    }

    // ---------------------------------------------------------------------
    // 跨帧聚合：观测 → 时间区间 + 并集矩形 → 自动脱敏框
    // ---------------------------------------------------------------------

    private class Track(val category: SensitiveCategory) {
        var firstTimeMs: Long = 0L
        var lastTimeMs: Long = 0L
        var lastLeft: Float = 0f
        var lastTop: Float = 0f
        var lastRight: Float = 0f
        var lastBottom: Float = 0f
        var unionLeft: Float = 1f
        var unionTop: Float = 1f
        var unionRight: Float = 0f
        var unionBottom: Float = 0f
        var maxConfidence: Float = 0f
        var sumConfidence: Float = 0f
        var count: Int = 0
        var bestReason: String = ""
    }

    /**
     * 把带时间的单帧观测聚合成片段级自动脱敏框（`SENSITIVE_AUTO`）：
     * - 同类别、帧间隔 ≤ max(400ms, 2×[sampleStepMs]) 且与上一帧矩形 IoU ≥ [TRACK_MATCH_IOU] 的观测归为同一目标；
     * - 矩形取并集并外扩 1.5%，时间范围覆盖首末帧各半个采样间隔；若覆盖整段裁剪窗口则记为整段（0..0）；
     * - 置信度 = 单帧最高置信度 + 0.025 × (持续帧数 - 1)（上限 0.95，多帧持续出现加权）；
     * - 聚合后做跨类别 NMS（IoU ≥ [CROSS_CATEGORY_NMS_IOU] 丢弃低分者），最多保留 [maxRegions] 个。
     */
    fun aggregate(
        observations: List<TimedObservation>,
        clipStartMs: Long,
        clipEndMs: Long,
        sampleStepMs: Long,
        maxRegions: Int = SensitiveRedactionRules.MAX_AUTO_REGIONS_PER_CLIP
    ): List<ManualRedactionRegion> {
        if (observations.isEmpty() || maxRegions <= 0) return emptyList()
        val safeEnd = max(clipEndMs, clipStartMs)
        val step = sampleStepMs.coerceAtLeast(0L)
        val gapLimit = max(400L, step * 2L)
        val sorted = observations.sortedBy { it.frameTimeMs }
        val tracks = mutableListOf<Track>()
        for (timed in sorted) {
            val obs = timed.observation
            if (obs.confidence < MIN_OBSERVATION_CONFIDENCE) continue
            if (obs.widthNorm <= 0f || obs.heightNorm <= 0f) continue
            var best: Track? = null
            var bestIou = 0f
            for (track in tracks) {
                if (track.category != obs.category) continue
                val dt = timed.frameTimeMs - track.lastTimeMs
                if (dt < 0L || dt > gapLimit) continue
                val iou = rectIou(
                    obs.leftNorm, obs.topNorm, obs.rightNorm, obs.bottomNorm,
                    track.lastLeft, track.lastTop, track.lastRight, track.lastBottom
                )
                if (iou >= TRACK_MATCH_IOU && iou > bestIou) {
                    best = track
                    bestIou = iou
                }
            }
            if (best == null) {
                val created = Track(obs.category)
                created.firstTimeMs = timed.frameTimeMs
                created.lastTimeMs = timed.frameTimeMs
                created.lastLeft = obs.leftNorm
                created.lastTop = obs.topNorm
                created.lastRight = obs.rightNorm
                created.lastBottom = obs.bottomNorm
                created.unionLeft = obs.leftNorm
                created.unionTop = obs.topNorm
                created.unionRight = obs.rightNorm
                created.unionBottom = obs.bottomNorm
                created.maxConfidence = obs.confidence
                created.sumConfidence = obs.confidence
                created.count = 1
                created.bestReason = obs.reason
                tracks.add(created)
            } else {
                best.lastTimeMs = timed.frameTimeMs
                best.lastLeft = obs.leftNorm
                best.lastTop = obs.topNorm
                best.lastRight = obs.rightNorm
                best.lastBottom = obs.bottomNorm
                best.unionLeft = min(best.unionLeft, obs.leftNorm)
                best.unionTop = min(best.unionTop, obs.topNorm)
                best.unionRight = max(best.unionRight, obs.rightNorm)
                best.unionBottom = max(best.unionBottom, obs.bottomNorm)
                if (obs.confidence > best.maxConfidence) {
                    best.maxConfidence = obs.confidence
                    best.bestReason = obs.reason
                }
                best.sumConfidence += obs.confidence
                best.count++
            }
        }
        if (tracks.isEmpty()) return emptyList()

        val half = max(200L, step / 2L)
        val margin = 0.015f
        val built = tracks.map { track ->
            val confidence = (track.maxConfidence + 0.025f * (track.count - 1)).coerceIn(MIN_OBSERVATION_CONFIDENCE, 0.95f)
            val start = (track.firstTimeMs - half).coerceAtLeast(clipStartMs)
            val end = (track.lastTimeMs + half).coerceAtMost(safeEnd)
            val coversWhole = safeEnd <= clipStartMs ||
                (start <= clipStartMs + 120L && end >= safeEnd - 120L)
            val regionStart = if (coversWhole) 0L else start.coerceAtLeast(0L)
            val regionEnd = if (coversWhole) 0L else end.coerceAtLeast(regionStart)
            val note = if (track.count >= 2) "${track.bestReason} · 连续${track.count}帧" else track.bestReason
            ManualRedactionCodec.normalize(
                ManualRedactionRegion(
                    id = ManualRedactionCodec.newRegionId(),
                    leftNorm = (track.unionLeft - margin).coerceIn(0f, 1f),
                    topNorm = (track.unionTop - margin).coerceIn(0f, 1f),
                    rightNorm = (track.unionRight + margin).coerceIn(0f, 1f),
                    bottomNorm = (track.unionBottom + margin).coerceIn(0f, 1f),
                    effect = RedactionEffect.MOSAIC,
                    startMs = regionStart,
                    endMs = regionEnd,
                    source = RedactionSource.SENSITIVE_AUTO,
                    category = track.category,
                    confidence = confidence,
                    note = note
                )
            )
        }
        val sortedBuilt = built.sortedWith(
            compareByDescending<ManualRedactionRegion> { it.confidence }
                .thenBy { it.category?.ordinal ?: Int.MAX_VALUE }
                .thenBy { it.leftNorm }
                .thenBy { it.topNorm }
        )
        val kept = mutableListOf<ManualRedactionRegion>()
        for (candidate in sortedBuilt) {
            if (kept.size >= maxRegions) break
            if (kept.any { SensitiveRedactionRules.strongOverlap(it, candidate, CROSS_CATEGORY_NMS_IOU) }) continue
            kept.add(candidate)
        }
        return kept.sortedWith(
            compareBy<ManualRedactionRegion> { it.category?.ordinal ?: Int.MAX_VALUE }
                .thenBy { it.leftNorm }
                .thenBy { it.topNorm }
                .thenBy { it.startMs }
        )
    }

    // ---------------------------------------------------------------------
    // 像素工具
    // ---------------------------------------------------------------------

    private class Component(val left: Int, val top: Int, val right: Int, val bottom: Int, val area: Int)

    private fun computeLuma(frame: RgbFrame): IntArray {
        val n = frame.width * frame.height
        val luma = IntArray(n)
        for (i in 0 until n) {
            val c = frame.pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            luma[i] = (77 * r + 150 * g + 29 * b) shr 8
        }
        return luma
    }

    private fun hueDegrees(r: Int, g: Int, b: Int, maxC: Int, delta: Int): Float {
        if (delta == 0) return 0f
        val h = when (maxC) {
            r -> 60f * (((g - b).toFloat() / delta) % 6f)
            g -> 60f * (((b - r).toFloat() / delta) + 2f)
            else -> 60f * (((r - g).toFloat() / delta) + 4f)
        }
        return if (h < 0f) h + 360f else h
    }

    /** 4 邻域连通域（mask 会被复制，不修改入参）。 */
    private fun connectedComponents(mask: BooleanArray, w: Int, h: Int, minArea: Int): List<Component> {
        val work = mask.copyOf()
        val queue = IntArray(w * h)
        val out = mutableListOf<Component>()
        for (start in 0 until w * h) {
            if (!work[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            work[start] = false
            var minX = w
            var maxX = -1
            var minY = h
            var maxY = -1
            var area = 0
            while (head < tail) {
                val idx = queue[head++]
                val x = idx % w
                val y = idx / w
                area++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (x > 0) {
                    val nb = idx - 1
                    if (work[nb]) {
                        work[nb] = false
                        queue[tail++] = nb
                    }
                }
                if (x < w - 1) {
                    val nb = idx + 1
                    if (work[nb]) {
                        work[nb] = false
                        queue[tail++] = nb
                    }
                }
                if (y > 0) {
                    val nb = idx - w
                    if (work[nb]) {
                        work[nb] = false
                        queue[tail++] = nb
                    }
                }
                if (y < h - 1) {
                    val nb = idx + w
                    if (work[nb]) {
                        work[nb] = false
                        queue[tail++] = nb
                    }
                }
            }
            if (area >= minArea) {
                out.add(Component(minX, minY, maxX, maxY, area))
            }
        }
        return out
    }

    /** 返回数组前 [count] 个元素中第 [k] 小（0 基）的值；会就地排序前 count 个元素。 */
    private fun kthSorted(values: IntArray, count: Int, k: Int): Int {
        if (count <= 0) return 0
        java.util.Arrays.sort(values, 0, count)
        return values[k.coerceIn(0, count - 1)]
    }

    private fun rectIou(a: FrameObservation, b: FrameObservation): Float =
        rectIou(a.leftNorm, a.topNorm, a.rightNorm, a.bottomNorm, b.leftNorm, b.topNorm, b.rightNorm, b.bottomNorm)

    private fun rectIou(
        al: Float, at: Float, ar: Float, ab: Float,
        bl: Float, bt: Float, br: Float, bb: Float
    ): Float {
        val iw = min(ar, br) - max(al, bl)
        val ih = min(ab, bb) - max(at, bt)
        if (iw <= 0f || ih <= 0f) return 0f
        val inter = iw * ih
        val union = (ar - al) * (ab - at) + (br - bl) * (bb - bt) - inter
        return if (union <= 1e-6f) 0f else (inter / union).coerceIn(0f, 1f)
    }
}
