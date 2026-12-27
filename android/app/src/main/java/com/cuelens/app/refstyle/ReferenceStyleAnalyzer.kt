package com.cuelens.app.refstyle

import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.SubtitleStylePreset
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * 参考片风格临摹：纯 Kotlin 分析与映射引擎（零 Android 依赖，可 JVM 单测）。
 *
 * 输入为 Android 侧抽取的低层统计（帧亮度 / 色度 / 直方图 / 音轨节拍），
 * 输出为可编辑的风格配方与逐条依据；全部为确定性启发式规则，非 AI 模型。
 */
object ReferenceStyleAnalyzer {

    const val ENGINE_EDGE = "端侧启发式（纯 Kotlin 统计）"
    const val TAG_SOURCE_EDGE = "端侧启发式"
    const val HIST_BINS = 16

    /** 硬切阈值：相邻采样帧亮度直方图 L1 距离（0..1）。 */
    const val HARD_CUT_THRESHOLD = 0.32f

    /** 叠化阈值：连续多帧中等幅度变化的单帧下限。 */
    const val DISSOLVE_STEP_THRESHOLD = 0.10f

    /** 两个切点之间的最小镜头时长（毫秒），低于则合并。 */
    const val MIN_SHOT_MS = 400L

    // ------------------------------------------------------------------
    // 帧统计（供 Android 抽帧侧调用；输入为缩放后的 ARGB 像素）
    // ------------------------------------------------------------------

    /**
     * 从缩放帧像素计算单帧统计；返回 (样本, 本帧亮度数组)。
     * [prevLuma] 为上一采样帧亮度数组（尺寸一致）时计算运动能量，否则为 0。
     */
    fun frameSampleFromPixels(
        timeMs: Long,
        pixels: IntArray,
        width: Int,
        height: Int,
        prevLuma: FloatArray?
    ): Pair<RefFrameSample, FloatArray> {
        val count = width * height
        require(pixels.size >= count && count > 0) { "像素数组与宽高不匹配" }
        val luma = FloatArray(count)
        val hist = FloatArray(HIST_BINS)
        var lumaSum = 0.0
        var warmSum = 0.0
        var satSum = 0.0
        var weightedX = 0.0
        for (i in 0 until count) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val y = 0.299f * r + 0.587f * g + 0.114f * b
            luma[i] = y
            lumaSum += y
            warmSum += (r - b) / 255.0
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            satSum += if (max > 0) (max - min).toDouble() / max else 0.0
            hist[((y / 16f).toInt()).coerceIn(0, HIST_BINS - 1)] += 1f
            weightedX += y * (i % width)
        }
        val meanLuma = (lumaSum / count).toFloat()
        val centroidX = if (lumaSum > 1e-6) (weightedX / lumaSum / width).toFloat().coerceIn(0f, 1f) else 0.5f
        var motion = 0f
        if (prevLuma != null && prevLuma.size == count) {
            var diff = 0.0
            for (i in 0 until count) diff += abs(luma[i] - prevLuma[i])
            motion = (diff / count / 255.0).toFloat().coerceIn(0f, 1f)
        }
        val normalizedHist = hist.map { it / count }
        return RefFrameSample(
            timeMs = timeMs,
            meanLuma = meanLuma,
            warmBias = (warmSum / count).toFloat().coerceIn(-1f, 1f),
            saturation = (satSum / count).toFloat().coerceIn(0f, 1f),
            lumaHistogram = normalizedHist,
            motionEnergy = motion,
            centroidX = centroidX
        ) to luma
    }

    /** 两个归一化直方图的 L1 距离 / 2（0..1：0 完全一致，1 完全不重叠）。 */
    fun histogramDistance(a: List<Float>, b: List<Float>): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var sum = 0f
        for (i in a.indices) sum += abs(a[i] - b[i])
        return (sum / 2f).coerceIn(0f, 1f)
    }

    // ------------------------------------------------------------------
    // 镜头切分
    // ------------------------------------------------------------------

    /**
     * 镜头切点检测（确定性启发式）：
     * - 相邻帧直方图距离 ≥ [HARD_CUT_THRESHOLD] → 硬切；
     * - 连续 ≥ 2 帧中等幅度变化（≥ [DISSOLVE_STEP_THRESHOLD]）且累计 ≥ 硬切阈值 → 叠化 / 渐变（取中间时刻）；
     * - 间距 < [MIN_SHOT_MS] 的切点合并（保留前者）。
     */
    fun detectCuts(samples: List<RefFrameSample>, minShotMs: Long = MIN_SHOT_MS): List<RefShotCut> {
        if (samples.size < 2) return emptyList()
        val cuts = mutableListOf<RefShotCut>()
        var runStart = -1
        var runSum = 0f
        fun flushDissolve(endIdxExclusive: Int) {
            val runLen = endIdxExclusive - runStart
            if (runStart >= 0 && runLen >= 2 && runSum >= HARD_CUT_THRESHOLD) {
                val midIdx = runStart + runLen / 2
                cuts.add(RefShotCut(samples[midIdx].timeMs, isDissolve = true))
            }
            runStart = -1
            runSum = 0f
        }
        for (i in 1 until samples.size) {
            val d = histogramDistance(samples[i - 1].lumaHistogram, samples[i].lumaHistogram)
            when {
                d >= HARD_CUT_THRESHOLD -> {
                    flushDissolve(i)
                    cuts.add(RefShotCut(samples[i].timeMs, isDissolve = false))
                }
                d >= DISSOLVE_STEP_THRESHOLD -> {
                    if (runStart < 0) runStart = i
                    runSum += d
                }
                else -> flushDissolve(i)
            }
        }
        flushDissolve(samples.size)
        // 合并过近切点
        val merged = mutableListOf<RefShotCut>()
        cuts.forEach { c ->
            val last = merged.lastOrNull()
            if (last == null || c.timeMs - last.timeMs >= minShotMs) merged.add(c)
        }
        return merged
    }

    /** 节奏统计：平均镜头时长 / 切点频率 / 转场（叠化）占比。 */
    fun summarizeRhythm(durationMs: Long, cuts: List<RefShotCut>): ReferenceRhythmStats {
        val safeDur = durationMs.coerceAtLeast(1L)
        val shotCount = cuts.size + 1
        val dissolve = cuts.count { it.isDissolve }
        return ReferenceRhythmStats(
            durationMs = safeDur,
            shotCount = shotCount,
            avgShotMs = safeDur / shotCount,
            cutsPerMinute = cuts.size * 60_000f / safeDur,
            hardCutCount = cuts.size - dissolve,
            dissolveCount = dissolve,
            transitionRatio = if (cuts.isEmpty()) 0f else dissolve.toFloat() / cuts.size
        )
    }

    // ------------------------------------------------------------------
    // 颜色 / 运动统计
    // ------------------------------------------------------------------

    /** 主色与色温 / 明暗统计。 */
    fun summarizeColor(samples: List<RefFrameSample>): ReferenceColorStats {
        if (samples.isEmpty()) {
            return ReferenceColorStats(128f, 0f, 0.2f, 0f, "中性 · 中等")
        }
        val meanLuma = samples.map { it.meanLuma }.average().toFloat()
        val warm = samples.map { it.warmBias }.average().toFloat()
        val sat = samples.map { it.saturation }.average().toFloat()
        val variance = samples.map { (it.meanLuma - meanLuma) * (it.meanLuma - meanLuma) }.average()
        val contrast = (sqrt(variance) / 80.0).toFloat().coerceIn(0f, 1f)
        val tone = when {
            warm >= 0.05f -> "暖调"
            warm <= -0.05f -> "冷调"
            else -> "中性"
        }
        val bright = when {
            meanLuma >= 150f -> "明亮"
            meanLuma <= 85f -> "偏暗"
            else -> "中等"
        }
        return ReferenceColorStats(meanLuma, warm, sat, contrast, "$tone · $bright")
    }

    /** 运动 / 运镜倾向（帧间能量 + 质心平移，启发式；切点邻接帧不计入平移）。 */
    fun summarizeMotion(samples: List<RefFrameSample>, cuts: List<RefShotCut>): ReferenceMotionStats {
        if (samples.size < 2) {
            return ReferenceMotionStats(0f, 0f, "平稳固定")
        }
        val meanMotion = samples.map { it.motionEnergy }.average().toFloat()
        val cutTimes = cuts.map { it.timeMs }.toSet()
        val deltas = mutableListOf<Float>()
        for (i in 1 until samples.size) {
            if (samples[i].timeMs in cutTimes || samples[i - 1].timeMs in cutTimes) continue
            deltas.add(samples[i].centroidX - samples[i - 1].centroidX)
        }
        val panBias = if (deltas.isEmpty()) 0f else (deltas.average().toFloat() * 10f).coerceIn(-1f, 1f)
        val label = when {
            meanMotion >= 0.10f -> "手持动感"
            abs(panBias) >= 0.15f -> if (panBias > 0) "缓慢右移" else "缓慢左移"
            else -> "平稳固定"
        }
        return ReferenceMotionStats(meanMotion, panBias, label)
    }

    // ------------------------------------------------------------------
    // 特征 → 配方映射（每条附依据）
    // ------------------------------------------------------------------

    /** 颜色统计 → 最近 LUT 预设（返回预设名 + 依据）。 */
    fun mapColorLut(color: ReferenceColorStats): Pair<String, String> = when {
        color.meanLuma <= 85f && color.warmBias <= 0f ->
            ColorLutPreset.CYBER_NIGHT.name to
                "平均亮度 ${color.meanLuma.roundToInt()}（偏暗）且色温偏冷 → 赛博夜景"
        color.warmBias >= 0.06f ->
            ColorLutPreset.CAFE_WARM.name to
                "色温偏暖（暖偏 ${"%.2f".format(color.warmBias)}）→ 探店暖调"
        color.saturation <= 0.16f && color.meanLuma >= 145f ->
            ColorLutPreset.CLEAN_PORTRAIT.name to
                "低饱和 ${"%.2f".format(color.saturation)} 且明亮 → 清透人像"
        color.contrast >= 0.20f || color.warmBias >= 0.02f ->
            ColorLutPreset.FILM_DAILY.name to
                "明暗起伏 ${"%.2f".format(color.contrast)} / 微暖 → 胶片日常"
        else ->
            ColorLutPreset.ORIGINAL.name to
                "色彩中性、明暗适中 → 保留原片自然"
    }

    /** 节奏 / 转场频率 → 转场倾向（返回 ClipTransition 名 + 依据）。 */
    fun mapTransition(rhythm: ReferenceRhythmStats): Pair<String, String> = when {
        rhythm.hardCutCount + rhythm.dissolveCount == 0 ->
            ClipTransition.NONE.name to "未检测到切点（单镜头或采样不足）→ 保持硬切"
        rhythm.transitionRatio >= 0.34f ->
            ClipTransition.CROSS_DISSOLVE.name to
                "叠化切点占比 ${(rhythm.transitionRatio * 100).roundToInt()}% ≥ 34% → 柔光叠化"
        rhythm.avgShotMs >= 6000L ->
            ClipTransition.FADE_BLACK.name to
                "平均镜头 ${"%.1f".format(rhythm.avgShotMs / 1000f)}s 偏长 → 黑场渐显"
        else ->
            ClipTransition.NONE.name to
                "以硬切为主（叠化占比 ${(rhythm.transitionRatio * 100).roundToInt()}%）→ 硬切"
    }

    /** BPM / 节奏 → 最近 BGM 预设（返回 BgmTrack 名 + 依据）。 */
    fun mapBgmTrack(audio: ReferenceAudioStats, rhythm: ReferenceRhythmStats): Pair<String, String> {
        val candidates = listOf(BgmTrack.CITY_CHILL, BgmTrack.CAFE_LOFI, BgmTrack.CAMPUS_UPBEAT)
        if (audio.hasAudio && audio.bpm > 0) {
            val best = candidates.minByOrNull { abs(it.bpm - audio.bpm) } ?: BgmTrack.CAFE_LOFI
            return best.name to "参考片 BPM ${audio.bpm} → 最近节拍曲目「${best.displayName}」(${best.bpm} BPM)"
        }
        val byRhythm = when {
            rhythm.avgShotMs <= 2500L -> BgmTrack.CAMPUS_UPBEAT
            rhythm.avgShotMs <= 5000L -> BgmTrack.CAFE_LOFI
            else -> BgmTrack.CITY_CHILL
        }
        return byRhythm.name to
            "参考片无音轨，按平均镜头 ${"%.1f".format(rhythm.avgShotMs / 1000f)}s 推断 →「${byRhythm.displayName}」(${byRhythm.bpm} BPM)"
    }

    /** 颜色 / 节奏 → 字幕风格（返回 SubtitleStylePreset 名 + 依据）。 */
    fun mapSubtitleStyle(color: ReferenceColorStats, rhythm: ReferenceRhythmStats): Pair<String, String> = when {
        color.meanLuma <= 85f ->
            SubtitleStylePreset.CINEMA_YELLOW.name to "画面偏暗 → 电影黄字更醒目"
        rhythm.avgShotMs <= 2000L && color.saturation >= 0.30f ->
            SubtitleStylePreset.VARIETY_STROKE.name to "快节奏 + 高饱和 → 综艺描边"
        color.meanLuma >= 150f && color.saturation <= 0.20f ->
            SubtitleStylePreset.MINIMAL_WHITE.name to "明亮低饱和 → 极简纯白"
        else ->
            SubtitleStylePreset.CLASSIC_DARK.name to "通用画面 → 经典黑底"
    }

    /** 平均镜头时长 → 建议单镜头时长（有音轨时按半拍吸附）。 */
    fun suggestShotMs(rhythm: ReferenceRhythmStats, audio: ReferenceAudioStats): Long {
        val avg = rhythm.avgShotMs.coerceAtLeast(300L)
        if (audio.hasAudio && audio.bpm in 40..200) {
            val halfBeatMs = 30_000.0 / audio.bpm
            val units = (avg / halfBeatMs).roundToLong().coerceIn(1L, 16L)
            return (units * halfBeatMs).roundToLong().coerceIn(600L, 15_000L)
        }
        return ((avg / 100.0).roundToLong() * 100L).coerceIn(800L, 15_000L)
    }

    // ------------------------------------------------------------------
    // 报告组装 / 云端标签合并
    // ------------------------------------------------------------------

    /** 由采样统计组装完整报告（端侧路径；云端标签可后续通过 [applyCloudTags] 合并）。 */
    fun buildReport(
        durationMs: Long,
        samples: List<RefFrameSample>,
        audio: ReferenceAudioStats
    ): ReferenceStyleReport {
        val cuts = detectCuts(samples)
        val rhythm = summarizeRhythm(durationMs, cuts)
        val color = summarizeColor(samples)
        val motion = summarizeMotion(samples, cuts)
        val (lut, lutBasis) = mapColorLut(color)
        val (transition, transitionBasis) = mapTransition(rhythm)
        val (bgm, bgmBasis) = mapBgmTrack(audio, rhythm)
        val (subtitle, subtitleBasis) = mapSubtitleStyle(color, rhythm)
        val shotMs = suggestShotMs(rhythm, audio)
        val shotBasis = if (audio.hasAudio && audio.bpm > 0) {
            "平均镜头 ${"%.1f".format(rhythm.avgShotMs / 1000f)}s 按 BPM ${audio.bpm} 半拍吸附 → ${"%.1f".format(shotMs / 1000f)}s"
        } else {
            "平均镜头 ${"%.1f".format(rhythm.avgShotMs / 1000f)}s（无音轨，取整百毫秒）→ ${"%.1f".format(shotMs / 1000f)}s"
        }
        val tags = buildList {
            add(color.toneLabel)
            add(motion.tendencyLabel)
            add(if (rhythm.avgShotMs <= 2500L) "快节奏" else if (rhythm.avgShotMs >= 6000L) "慢节奏" else "中节奏")
        }
        val basis = listOf(
            "镜头切分：${samples.size} 帧采样检测到 ${cuts.size} 个切点（硬切 ${rhythm.hardCutCount} / 叠化 ${rhythm.dissolveCount}），平均镜头 ${"%.1f".format(rhythm.avgShotMs / 1000f)}s · 切点 ${"%.1f".format(rhythm.cutsPerMinute)}/分钟",
            "镜头时长：$shotBasis",
            "调色：$lutBasis",
            "转场：$transitionBasis",
            "配乐：$bgmBasis",
            "字幕：$subtitleBasis",
            "运镜：帧间能量 ${"%.2f".format(motion.meanMotion)} · 平移倾向 ${"%.2f".format(motion.panBias)} → ${motion.tendencyLabel}"
        )
        return ReferenceStyleReport(
            analyzedAtMs = System.currentTimeMillis(),
            durationMs = durationMs.coerceAtLeast(1L),
            frameSampleCount = samples.size,
            rhythm = rhythm,
            color = color,
            motion = motion,
            audio = audio,
            recipe = ReferenceStyleRecipe(
                suggestedShotMs = shotMs,
                colorLut = lut,
                transition = transition,
                bgmTrack = bgm,
                subtitleStyle = subtitle,
                styleTags = tags,
                tagSource = TAG_SOURCE_EDGE
            ),
            basisLines = basis,
            engineLabel = ENGINE_EDGE
        )
    }

    /** 云端 VLM 标签成功：合并标签并如实标注来源（端侧统计 + 云端标签）。 */
    fun applyCloudTags(report: ReferenceStyleReport, tags: List<String>, modelLabel: String): ReferenceStyleReport {
        val clean = tags.map { it.trim() }.filter { it.isNotEmpty() }.take(6)
        if (clean.isEmpty()) return report
        val source = "云端 VLM ($modelLabel)"
        return report.copy(
            recipe = report.recipe.copy(
                styleTags = (report.recipe.styleTags + clean).distinct().take(10),
                tagSource = source
            ),
            basisLines = report.basisLines + "云端 VLM 关键帧风格标签：${clean.joinToString("、")}（仅补充标签，数值映射仍为端侧统计）",
            engineLabel = "$ENGINE_EDGE + $source",
            cloudFallbackNote = null
        )
    }

    /** 云端失败 / 无 Key：保持端侧结果并如实标注回退原因。 */
    fun noteCloudFallback(report: ReferenceStyleReport, reason: String): ReferenceStyleReport =
        report.copy(cloudFallbackNote = "云端分析未生效（$reason），已回退端侧启发式结果")

    /** 解析云端 VLM 返回的 JSON 风格标签（严格校验，格式不符返回空）。 */
    fun parseCloudTags(rawContent: String): List<String> {
        var clean = rawContent.trim()
        if (clean.startsWith("```json")) clean = clean.removePrefix("```json")
        else if (clean.startsWith("```")) clean = clean.removePrefix("```")
        if (clean.endsWith("```")) clean = clean.removeSuffix("```")
        clean = clean.trim()
        val start = clean.indexOf('{')
        val end = clean.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyList()
        return runCatching {
            val obj = JSONObject(clean.substring(start, end + 1))
            val arr = obj.optJSONArray("styleTags") ?: JSONArray()
            (0 until arr.length())
                .mapNotNull { i -> arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.take(10) }
                .distinct()
                .take(6)
        }.getOrDefault(emptyList())
    }
}
