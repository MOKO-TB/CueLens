package com.cuelens.app.audioquality

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * P05 收音质量提示 · 纯 Kotlin 分析器（无 Android / 文件 / 网络 / 数据库依赖）。
 *
 * 输入：有限长度的 16-bit 交错 PCM（由 [CaptureAudioPcmSource] 读取，默认最多 30 秒）。
 * 处理：按 [DEFAULT_WINDOW_MS] = 200ms 的**连续不重叠窗口**逐窗统计：
 * - 每窗 RMS（dBFS）、峰值（dBFS）、接近满幅采样占比（|s| ≥ 0.98 满幅，即 32113/32768）；
 * - 低电平窗口占比：RMS < [LOW_LEVEL_DBFS]（-45 dBFS，含静音窗口）；
 * - 静音窗口占比：RMS < [SILENCE_DBFS]（-55 dBFS），连续静音窗口 ≥ [LONG_SILENCE_MS]（1.5 秒）记为长静音；
 * - 接近满幅采样占比：全样本比例 ≥ [CLIP_OVERALL_NEAR_FULL_RATIO]（0.5%）或 ≥ [CLIP_MIN_WINDOWS]（2）个
 *   窗口内接近满幅采样占比 ≥ [CLIP_WINDOW_NEAR_FULL_RATIO]（2%）时提示削波风险；
 * - 片段可读时长 < [MIN_ANALYZABLE_MS]（1 秒）时只返回「片段过短」，不做静音/削波判断。
 *
 * 阈值已用本地合成的非音乐测试信号校准（对话式谐波脉冲串、滤波噪声环境声、数字静音、硬削波信号），
 * 见 `CaptureAudioQualityTest` 与 `deliverables/P05` 报告；不代表真机实录准确率。
 *
 * 结论只用于「提示」：安静空镜不会被判成拍摄失败，且任何状态都不会触发删片、自动增益或上传。
 */
object CaptureAudioQualityAnalyzer {

    /** 单次读取/分析的 PCM 上限（有限长度）。 */
    const val DEFAULT_MAX_ANALYZED_MS = 30_000L

    const val DEFAULT_WINDOW_MS = 200
    const val LOW_LEVEL_DBFS = -45.0
    const val SILENCE_DBFS = -55.0

    /** 接近满幅阈值：0.98 × 32768 = 32112.64 → 32113。 */
    const val NEAR_FULL_ABS = 32_113

    const val LOW_LEVEL_WINDOW_RATIO = 0.60
    const val SILENCE_DOMINANT_RATIO = 0.80
    const val LONG_SILENCE_MS = 1_500L
    const val LOW_LEVEL_RUN_MIN_MS = 400L
    const val CLIP_WINDOW_NEAR_FULL_RATIO = 0.02
    const val CLIP_OVERALL_NEAR_FULL_RATIO = 0.005
    const val CLIP_MIN_WINDOWS = 2
    const val MIN_ANALYZABLE_MS = 1_000L
    const val MAX_REVIEW_RANGES = 4

    private const val SILENCE_DBFS_FLOOR = -120.0

    private data class WindowStat(
        val startMs: Long,
        val endMs: Long,
        val rmsDbfs: Double,
        val peakDbfs: Double,
        val nearFullRatio: Double
    ) {
        val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    }

    private data class TimeRange(val startMs: Long, val endMs: Long) {
        val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    }

    /**
     * 正常音轨（已解码出 PCM）的评估。
     *
     * @param pcm 16-bit 交错 PCM，多声道按帧交错
     * @param sampleRateHz 音轨采样率（> 0）
     * @param channelCount 声道数（≥ 1）
     * @param sourceDurationMs 容器/源时长（未知传 0）
     * @param truncated 是否因单次读取上限而截取（仅分析前 [DEFAULT_MAX_ANALYZED_MS] 毫秒）
     * @param silenceIntent 是否已知/已声明为静音意图（如安静空镜）
     */
    fun evaluateSuccess(
        pcm: ShortArray,
        sampleRateHz: Int,
        channelCount: Int,
        sourceDurationMs: Long = 0L,
        truncated: Boolean = false,
        silenceIntent: Boolean = false,
        windowMs: Int = DEFAULT_WINDOW_MS
    ): CaptureAudioQualityAssessment {
        val safeChannels = channelCount.coerceAtLeast(1)
        val safeRate = sampleRateHz.coerceAtLeast(0)
        val frames = if (safeRate > 0) pcm.size / safeChannels else 0
        val readableMs = if (safeRate > 0) frames.toLong() * 1000L / safeRate else 0L
        val track = CaptureAudioTrackInfo(
            sampleRateHz = safeRate,
            channelCount = safeChannels,
            readableDurationMs = readableMs,
            sourceDurationMs = sourceDurationMs.coerceAtLeast(0L),
            truncated = truncated
        )
        if (frames <= 0) {
            return readFailed("音轨没有可读取的采样", silenceIntent, track)
        }
        if (readableMs < MIN_ANALYZABLE_MS) {
            return buildShortClip(track, silenceIntent)
        }

        val safeWindowMs = windowMs.coerceIn(20, 1_000)
        val windowFrames = ((safeWindowMs.toLong() * safeRate) / 1000L).coerceAtLeast(1L).toInt()
        val stats = ArrayList<WindowStat>(max(1, (readableMs / safeWindowMs).toInt() + 1))
        var totalSq = 0.0
        var totalSamples = 0L
        var totalNearFull = 0L
        var peakAbs = 0

        var cursorFrame = 0
        while (cursorFrame < frames) {
            val endFrame = min(frames, cursorFrame + windowFrames)
            var windowSq = 0.0
            var windowPeak = 0
            var windowNearFull = 0
            var windowSamples = 0
            var idx = cursorFrame * safeChannels
            val endIdx = endFrame * safeChannels
            while (idx < endIdx) {
                val v = pcm[idx].toInt()
                val a = abs(v)
                windowSq += v.toDouble() * v.toDouble()
                if (a > windowPeak) windowPeak = a
                if (a >= NEAR_FULL_ABS) windowNearFull++
                windowSamples++
                idx++
            }
            if (windowSamples > 0) {
                val startMs = cursorFrame.toLong() * 1000L / safeRate
                val endMs = endFrame.toLong() * 1000L / safeRate
                stats += WindowStat(
                    startMs = startMs,
                    endMs = endMs.coerceAtLeast(startMs),
                    rmsDbfs = rmsToDbfs(windowSq / windowSamples),
                    peakDbfs = peakToDbfs(windowPeak),
                    nearFullRatio = windowNearFull.toDouble() / windowSamples
                )
                totalSq += windowSq
                totalSamples += windowSamples
                totalNearFull += windowNearFull
                if (windowPeak > peakAbs) peakAbs = windowPeak
            }
            cursorFrame = endFrame
        }
        if (stats.isEmpty() || totalSamples <= 0L) {
            return readFailed("音轨没有可读取的采样", silenceIntent, track)
        }

        val analyzedMs = stats.last().endMs
        val totalWindowMs = stats.sumOf { it.durationMs.toDouble() }.coerceAtLeast(1.0)

        // ---- 连续窗口统计 ----
        val lowWindows = stats.filter { it.rmsDbfs < LOW_LEVEL_DBFS }
        val silenceWindows = stats.filter { it.rmsDbfs < SILENCE_DBFS }
        val clippedWindows = stats.filter { it.nearFullRatio >= CLIP_WINDOW_NEAR_FULL_RATIO }
        val lowLevelRatio = (lowWindows.sumOf { it.durationMs.toDouble() } / totalWindowMs).coerceIn(0.0, 1.0)
        val silenceRatio = (silenceWindows.sumOf { it.durationMs.toDouble() } / totalWindowMs).coerceIn(0.0, 1.0)
        val nearFullRatio = (totalNearFull.toDouble() / totalSamples.toDouble()).coerceIn(0.0, 1.0)
        val silenceRuns = runs(stats) { it.rmsDbfs < SILENCE_DBFS }
        val longSilenceRuns = silenceRuns.filter { it.durationMs >= LONG_SILENCE_MS }
        val longestSilenceMs = silenceRuns.maxOfOrNull { it.durationMs } ?: 0L

        val metrics = CaptureAudioQualityMetrics(
            analyzedDurationMs = analyzedMs,
            windowMs = safeWindowMs,
            windowCount = stats.size,
            meanRmsDbfs = rmsToDbfs(totalSq / totalSamples),
            peakDbfs = peakToDbfs(peakAbs),
            lowLevelWindowRatio = lowLevelRatio,
            silenceWindowRatio = silenceRatio,
            nearFullSampleRatio = nearFullRatio,
            longestSilenceMs = longestSilenceMs,
            clippedWindowCount = clippedWindows.size,
            clippedSampleCount = totalNearFull,
            totalSampleCount = totalSamples
        )

        // ---- 原因判定（按连续窗口口径） ----
        val silenceDominant = silenceRatio >= SILENCE_DOMINANT_RATIO
        val lowLevelIssue = !silenceDominant && lowLevelRatio >= LOW_LEVEL_WINDOW_RATIO
        val clippingIssue = nearFullRatio >= CLIP_OVERALL_NEAR_FULL_RATIO || clippedWindows.size >= CLIP_MIN_WINDOWS

        val issues = ArrayList<CaptureAudioQualityIssue>()
        val rangeCandidates = ArrayList<CaptureAudioReviewRange>()

        if (silenceDominant) {
            issues += CaptureAudioQualityIssue.LONG_SILENCE
            rangeCandidates += CaptureAudioReviewRange(
                startMs = 0L,
                endMs = readableMs,
                issue = CaptureAudioQualityIssue.LONG_SILENCE,
                label = "0.0–${formatSeconds(readableMs)} 秒：几乎全程静音"
            )
        } else {
            if (longSilenceRuns.isNotEmpty()) {
                issues += CaptureAudioQualityIssue.LONG_SILENCE
                longSilenceRuns.forEach { run ->
                    rangeCandidates += CaptureAudioReviewRange(
                        startMs = run.startMs,
                        endMs = run.endMs,
                        issue = CaptureAudioQualityIssue.LONG_SILENCE,
                        label = "${formatSeconds(run.startMs)}–${formatSeconds(run.endMs)} 秒：长静音"
                    )
                }
            }
            if (lowLevelIssue) {
                issues += CaptureAudioQualityIssue.LOW_LEVEL
                // 低电平复听区间只标「有声但偏小」的窗口；纯静音区间已由长静音原因覆盖。
                val quietAudibleRuns = runs(stats) {
                    it.rmsDbfs >= SILENCE_DBFS && it.rmsDbfs < LOW_LEVEL_DBFS
                }.filter { it.durationMs >= LOW_LEVEL_RUN_MIN_MS }
                if (quietAudibleRuns.isEmpty()) {
                    rangeCandidates += CaptureAudioReviewRange(
                        startMs = 0L,
                        endMs = readableMs,
                        issue = CaptureAudioQualityIssue.LOW_LEVEL,
                        label = "0.0–${formatSeconds(readableMs)} 秒：整体电平偏低"
                    )
                } else {
                    quietAudibleRuns.forEach { run ->
                        rangeCandidates += CaptureAudioReviewRange(
                            startMs = run.startMs,
                            endMs = run.endMs,
                            issue = CaptureAudioQualityIssue.LOW_LEVEL,
                            label = "${formatSeconds(run.startMs)}–${formatSeconds(run.endMs)} 秒：电平偏低"
                        )
                    }
                }
            }
        }
        if (clippingIssue) {
            issues += CaptureAudioQualityIssue.NEAR_FULL_SCALE
            runs(stats) { it.nearFullRatio >= CLIP_WINDOW_NEAR_FULL_RATIO }.forEach { run ->
                rangeCandidates += CaptureAudioReviewRange(
                    startMs = run.startMs,
                    endMs = run.endMs,
                    issue = CaptureAudioQualityIssue.NEAR_FULL_SCALE,
                    label = "${formatSeconds(run.startMs)}–${formatSeconds(run.endMs)} 秒：接近满幅"
                )
            }
        }

        // ---- 静音意图：静音/低电平不作为问题；削波仍保留提示 ----
        if (silenceIntent) {
            if (!clippingIssue) {
                if (issues.isNotEmpty()) {
                    return buildSilentIntended(track, metrics, baseDetail = "背景安静或近似静音，已按静音意图（如空镜）处理，不作为收音问题。")
                }
                return buildOk(track, metrics, silenceIntent = true)
            }
            val clipOnlyIssues = listOf(CaptureAudioQualityIssue.NEAR_FULL_SCALE)
            val clipOnlyRanges = selectReviewRanges(rangeCandidates.filter { it.issue == CaptureAudioQualityIssue.NEAR_FULL_SCALE })
            return buildReview(clipOnlyIssues, track, metrics, clipOnlyRanges, silenceIntent = true)
        }

        if (issues.isEmpty()) {
            return buildOk(track, metrics, silenceIntent = false)
        }
        return buildReview(issues, track, metrics, selectReviewRanges(rangeCandidates), silenceIntent = false)
    }

    /** 容器内没有音轨时的结论（音轨缺失单独处理，不与静音/解析失败混用）。 */
    fun evaluateNoTrack(
        sourceDurationMs: Long = 0L,
        silenceIntent: Boolean = false
    ): CaptureAudioQualityAssessment {
        if (silenceIntent) {
            return CaptureAudioQualityAssessment(
                status = CaptureAudioQualityStatus.SILENT_INTENDED,
                issues = listOf(CaptureAudioQualityIssue.SILENCE_INTENDED),
                track = null,
                metrics = null,
                reviewRanges = emptyList(),
                headline = "无声素材：已按静音意图保留",
                detail = "未检测到音轨，已按静音意图（如空镜）处理，不作为收音问题。",
                suggestion = "原片已保留，可正常试听确认；不会自动删片、增益或上传。",
                silenceIntent = true
            )
        }
        return CaptureAudioQualityAssessment(
            status = CaptureAudioQualityStatus.NO_TRACK,
            issues = listOf(CaptureAudioQualityIssue.NO_AUDIO_TRACK),
            track = null,
            metrics = null,
            reviewRanges = emptyList(),
            headline = "未检测到音轨",
            detail = "读取到 0 条音轨；可能是未授予麦克风权限、录制前设备静音，或素材本身为无声画面（如延时/静音空镜）。画面已保存。",
            suggestion = "可先试听确认；若本来想要声音，可重拍一条。原片不会自动删除，也不会被自动增益或上传。",
            silenceIntent = false
        )
    }

    /** 读取 / 解码 / 解析失败时的结论：与「静音」和「无轨」分开，不判定素材有问题。 */
    fun evaluateReadFailure(
        reason: String,
        silenceIntent: Boolean = false,
        track: CaptureAudioTrackInfo? = null
    ): CaptureAudioQualityAssessment =
        readFailed(reason, silenceIntent, track)

    /**
     * 用户声明「这是静音空镜」后在已有结论上重解释（不重新读取 PCM）：
     * - 低电平 / 长静音 / 无轨 → 静音意图（[CaptureAudioQualityStatus.SILENT_INTENDED]）；
     * - 仍存在削波风险时保留削波提示，只忽略静音/低电平；
     * - 读取失败保持失败状态，不因声明而假装成功。
     */
    fun reinterpretAsSilenceIntent(base: CaptureAudioQualityAssessment): CaptureAudioQualityAssessment {
        return when (base.status) {
            CaptureAudioQualityStatus.OK -> base.copy(silenceIntent = true)
            CaptureAudioQualityStatus.SHORT_CLIP,
            CaptureAudioQualityStatus.READ_FAILED,
            CaptureAudioQualityStatus.SILENT_INTENDED -> base
            CaptureAudioQualityStatus.NO_TRACK -> evaluateNoTrack(
                sourceDurationMs = base.track?.sourceDurationMs ?: 0L,
                silenceIntent = true
            )
            CaptureAudioQualityStatus.REVIEW -> {
                val hasClipping = CaptureAudioQualityIssue.NEAR_FULL_SCALE in base.issues
                if (!hasClipping) {
                    buildSilentIntended(
                        track = base.track,
                        metrics = base.metrics,
                        baseDetail = "背景安静或近似静音，已按静音意图（如空镜）处理，不作为收音问题。"
                    )
                } else {
                    val clipOnlyIssues = listOf(CaptureAudioQualityIssue.NEAR_FULL_SCALE)
                    val clipOnlyRanges = selectReviewRanges(
                        base.reviewRanges.filter { it.issue == CaptureAudioQualityIssue.NEAR_FULL_SCALE }
                    )
                    buildReview(clipOnlyIssues, base.track, base.metrics, clipOnlyRanges, silenceIntent = true)
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 结果构造
    // ------------------------------------------------------------------

    private fun readFailed(
        reason: String,
        silenceIntent: Boolean,
        track: CaptureAudioTrackInfo?
    ): CaptureAudioQualityAssessment {
        val safeReason = reason.ifBlank { "未知原因" }
        return CaptureAudioQualityAssessment(
            status = CaptureAudioQualityStatus.READ_FAILED,
            issues = listOf(CaptureAudioQualityIssue.READ_FAILED),
            track = track,
            metrics = null,
            reviewRanges = emptyList(),
            headline = "音轨读取失败",
            detail = "读取或解析音轨时出错：$safeReason。原片已保存且不会被改动；本次未判断静音或削波。",
            suggestion = "可先试听确认或重拍一条；不会自动删片、自动增益或上传。",
            silenceIntent = silenceIntent,
            failureReason = safeReason
        )
    }

    private fun buildShortClip(
        track: CaptureAudioTrackInfo,
        silenceIntent: Boolean
    ): CaptureAudioQualityAssessment = CaptureAudioQualityAssessment(
        status = CaptureAudioQualityStatus.SHORT_CLIP,
        issues = listOf(CaptureAudioQualityIssue.SHORT_CLIP),
        track = track,
        metrics = null,
        reviewRanges = emptyList(),
        headline = "片段较短，未做收音判断",
        detail = "可读取 ${track.readableDurationMs} 毫秒（不足 ${formatSeconds(MIN_ANALYZABLE_MS)} 秒），不判断低电平、长静音或削波。",
        suggestion = "片段较短，可正常试听确认；不会自动删片、自动增益或上传。",
        silenceIntent = silenceIntent
    )

    private fun buildOk(
        track: CaptureAudioTrackInfo,
        metrics: CaptureAudioQualityMetrics,
        silenceIntent: Boolean
    ): CaptureAudioQualityAssessment = CaptureAudioQualityAssessment(
        status = CaptureAudioQualityStatus.OK,
        issues = emptyList(),
        track = track,
        metrics = metrics,
        reviewRanges = emptyList(),
        headline = "收音正常",
        detail = metricsBrief(metrics, track.readableDurationMs) + "；未发现低电平、长静音或接近满幅采样。",
        suggestion = "可正常使用；仅为提示，不会自动删片、自动增益或上传。",
        silenceIntent = silenceIntent
    )

    private fun buildSilentIntended(
        track: CaptureAudioTrackInfo?,
        metrics: CaptureAudioQualityMetrics?,
        baseDetail: String
    ): CaptureAudioQualityAssessment {
        val detailBuilder = StringBuilder(baseDetail)
        val readableMs = track?.readableDurationMs ?: metrics?.analyzedDurationMs ?: 0L
        if (metrics != null && track != null) {
            detailBuilder.append(" 记录：").append(metricsBrief(metrics, readableMs)).append("。")
        }
        return CaptureAudioQualityAssessment(
            status = CaptureAudioQualityStatus.SILENT_INTENDED,
            issues = listOf(CaptureAudioQualityIssue.SILENCE_INTENDED),
            track = track,
            metrics = metrics,
            reviewRanges = emptyList(),
            headline = "静音空镜：已按静音意图保留",
            detail = detailBuilder.toString(),
            suggestion = "原片已保留，可正常试听确认；不会自动删片、自动增益或上传。",
            silenceIntent = true
        )
    }

    private fun buildReview(
        issues: List<CaptureAudioQualityIssue>,
        track: CaptureAudioTrackInfo?,
        metrics: CaptureAudioQualityMetrics?,
        reviewRanges: List<CaptureAudioReviewRange>,
        silenceIntent: Boolean
    ): CaptureAudioQualityAssessment {
        val ordered = issues.distinct()
        val headline = when {
            ordered.size == 1 && ordered.first() == CaptureAudioQualityIssue.NEAR_FULL_SCALE ->
                "接近满幅：可能有削波或破音"
            ordered.size == 1 && ordered.first() == CaptureAudioQualityIssue.LONG_SILENCE ->
                "几乎没有声音：存在较长静音"
            ordered.size == 1 && ordered.first() == CaptureAudioQualityIssue.LOW_LEVEL ->
                "声音偏小：整体电平偏低"
            else -> "收音需要复听：" + ordered.joinToString(" / ") { it.label }
        }
        val readableMs = track?.readableDurationMs ?: metrics?.analyzedDurationMs ?: 0L
        val detail = if (metrics != null) {
            metricsBrief(metrics, readableMs) + "。仅为提示，不判定拍摄失败。"
        } else {
            "存在需要复听的收音情况。仅为提示，不判定拍摄失败。"
        }
        val suggestion = buildString {
            ordered.forEachIndexed { index, issue ->
                if (index > 0) append(" ")
                append(suggestionFor(issue))
            }
            if (isNotEmpty()) append(" ")
            append("不会自动删片、自动增益或上传。")
        }
        return CaptureAudioQualityAssessment(
            status = CaptureAudioQualityStatus.REVIEW,
            issues = ordered,
            track = track,
            metrics = metrics,
            reviewRanges = reviewRanges,
            headline = headline,
            detail = detail,
            suggestion = suggestion,
            silenceIntent = silenceIntent
        )
    }

    private fun metricsBrief(metrics: CaptureAudioQualityMetrics, readableMs: Long): String {
        return buildString {
            append("可读取 ").append(formatSeconds(readableMs)).append(" 秒")
            append("；平均 ").append(formatDbfs(metrics.meanRmsDbfs)).append(" dBFS、峰值 ")
                .append(formatDbfs(metrics.peakDbfs)).append(" dBFS")
            append("；低电平窗口 ").append(formatPercent(metrics.lowLevelWindowRatio)).append("、静音窗口 ")
                .append(formatPercent(metrics.silenceWindowRatio)).append("、最长静音 ")
                .append(formatSeconds(metrics.longestSilenceMs)).append(" 秒")
            append("；接近满幅采样 ").append(formatPercent(metrics.nearFullSampleRatio, 2)).append("（")
                .append(metrics.clippedWindowCount).append(" 个窗口）")
        }
    }

    private fun suggestionFor(issue: CaptureAudioQualityIssue): String = when (issue) {
        CaptureAudioQualityIssue.LOW_LEVEL -> "靠近说话人，或在剪辑台调高片段音量后试听确认；如只是安静空镜，可按原样保留。"
        CaptureAudioQualityIssue.LONG_SILENCE -> "确认麦克风未被遮挡或静音；如只是安静空镜，可按原样保留。"
        CaptureAudioQualityIssue.NEAR_FULL_SCALE -> "说话离麦克风远一些或降低环境音量后重拍，避免破音。"
        CaptureAudioQualityIssue.NO_AUDIO_TRACK -> "可先试听确认；若本来想要声音，可重拍一条。"
        CaptureAudioQualityIssue.READ_FAILED -> "可先试听确认或重拍一条。"
        CaptureAudioQualityIssue.SHORT_CLIP -> "片段较短，可正常试听确认。"
        CaptureAudioQualityIssue.SILENCE_INTENDED -> "原片已保留。"
    }

    // ------------------------------------------------------------------
    // 统计工具
    // ------------------------------------------------------------------

    private fun runs(stats: List<WindowStat>, predicate: (WindowStat) -> Boolean): List<TimeRange> {
        val out = ArrayList<TimeRange>()
        var runStart = -1L
        var runEnd = -1L
        for (w in stats) {
            if (predicate(w)) {
                if (runStart < 0L) {
                    runStart = w.startMs
                    runEnd = w.endMs
                } else if (w.startMs <= runEnd) {
                    runEnd = max(runEnd, w.endMs)
                } else {
                    out += TimeRange(runStart, runEnd)
                    runStart = w.startMs
                    runEnd = w.endMs
                }
            } else if (runStart >= 0L) {
                out += TimeRange(runStart, runEnd)
                runStart = -1L
                runEnd = -1L
            }
        }
        if (runStart >= 0L) out += TimeRange(runStart, runEnd)
        return out
    }

    private fun selectReviewRanges(candidates: List<CaptureAudioReviewRange>): List<CaptureAudioReviewRange> {
        if (candidates.size <= MAX_REVIEW_RANGES) return candidates.sortedBy { it.startMs }
        return candidates
            .sortedWith(
                compareByDescending<CaptureAudioReviewRange> { issuePriority(it.issue) }
                    .thenByDescending { it.endMs - it.startMs }
                    .thenBy { it.startMs }
            )
            .take(MAX_REVIEW_RANGES)
            .sortedBy { it.startMs }
    }

    private fun issuePriority(issue: CaptureAudioQualityIssue): Int = when (issue) {
        CaptureAudioQualityIssue.NEAR_FULL_SCALE -> 3
        CaptureAudioQualityIssue.LONG_SILENCE -> 2
        CaptureAudioQualityIssue.LOW_LEVEL -> 1
        else -> 0
    }

    private fun rmsToDbfs(meanSquare: Double): Double {
        val rms = sqrt(meanSquare.coerceAtLeast(0.0)) / 32768.0
        if (rms <= 1e-9) return SILENCE_DBFS_FLOOR
        return max(SILENCE_DBFS_FLOOR, 20.0 * log10(rms))
    }

    private fun peakToDbfs(peakAbs: Int): Double {
        if (peakAbs <= 0) return SILENCE_DBFS_FLOOR
        val norm = peakAbs.coerceAtMost(32768) / 32768.0
        return max(SILENCE_DBFS_FLOOR, 20.0 * log10(norm))
    }
}
