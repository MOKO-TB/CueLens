package com.cuelens.app.pacing

import com.cuelens.app.data.ClipEntity
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 全片「节奏 × 情绪」心电图引擎（纯 Kotlin 确定性波形与规则计算，非 AI 模型）。
 *
 * 3 条并行归一化曲线：
 * - 切镜频率（cutRateNorm）：滑窗 ±3.5s 内的剪辑边界密度
 * - 音频能量（audioEnergyNorm）：优先解码 clip.waveformJson 真实波形峰值，缺失时以 volumeGain/口播标记做保守估计
 * - 画面动势（visualMotionNorm）：基于倍速、运镜（Ken Burns）、稳定性逆值、转场与景别动感的启发式代理
 */
object PacingCurveEngine {
    private const val MIN_BUCKETS = 24
    private const val MAX_BUCKETS = 64
    private const val CUT_WINDOW_MS = 3500L
    private const val VALLEY_COMPOSITE_THRESHOLD = 0.34f
    private const val PEAK_COMPOSITE_THRESHOLD = 0.64f
    private const val MIN_VALLEY_CLIP_MS = 2800L

    private data class TimelineClipSpan(
        val clip: ClipEntity,
        val startMs: Long,
        val endMs: Long,
        val effectiveDurationMs: Long,
        val waveform: FloatArray
    )

    fun analyze(clips: List<ClipEntity>): PacingCurveReport {
        val active = clips
            .filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.capturedAt }))

        if (active.isEmpty()) {
            return PacingCurveReport(
                points = emptyList(),
                valleys = emptyList(),
                peaks = emptyList(),
                totalDurationMs = 0L,
                rhythmScore = 0,
                summaryText = "当前时间线暂无入剪片段，拍完或勾选片段后生成节奏心电图。"
            )
        }

        // 计算每段在时间线上的有效区间
        val spans = mutableListOf<TimelineClipSpan>()
        val cutTimes = mutableListOf<Long>()
        var cursorMs = 0L
        active.forEachIndexed { idx, clip ->
            val rawEnd = if (clip.trimEndMs > clip.trimStartMs) clip.trimEndMs else clip.durationMs
            val trimmed = (rawEnd - clip.trimStartMs).coerceAtLeast(300L)
            val spd = clip.speed.coerceIn(0.25f, 4.0f)
            val effDur = (trimmed / spd).roundToInt().toLong().coerceAtLeast(300L)
            val start = cursorMs
            val end = cursorMs + effDur
            if (idx > 0) cutTimes.add(start)
            spans.add(
                TimelineClipSpan(
                    clip = clip,
                    startMs = start,
                    endMs = end,
                    effectiveDurationMs = effDur,
                    waveform = parseWaveform(clip.waveformJson)
                )
            )
            cursorMs = end
        }

        val totalMs = cursorMs.coerceAtLeast(1000L)
        val bucketCount = (totalMs / 1000L).toInt().coerceIn(MIN_BUCKETS, MAX_BUCKETS)
        val points = ArrayList<PacingPoint>(bucketCount)

        for (i in 0 until bucketCount) {
            val tMs = if (bucketCount == 1) totalMs / 2 else (i.toLong() * totalMs) / (bucketCount - 1)
            val span = spans.firstOrNull { tMs in it.startMs..it.endMs } ?: spans.last()
            val localProgress = if (span.effectiveDurationMs > 0) {
                ((tMs - span.startMs).toFloat() / span.effectiveDurationMs).coerceIn(0f, 1f)
            } else {
                0.5f
            }

            // 1) 切镜频率归一化（滑窗 ±3.5s 内边界数，3 刀以上视为高节奏 1.0）
            val nearbyCuts = cutTimes.count { abs(it - tMs) <= CUT_WINDOW_MS }
            val cutNorm = (nearbyCuts / 3.0f).coerceIn(0f, 1f)

            // 2) 音频能量归一化
            val audioNorm = sampleAudioEnergy(span, localProgress)

            // 3) 画面动势归一化（规则代理，非 AI 视觉光流）
            val motionNorm = sampleVisualMotion(span.clip)

            val composite = (cutNorm * 0.34f + audioNorm * 0.36f + motionNorm * 0.30f).coerceIn(0f, 1f)
            points.add(
                PacingPoint(
                    timeMs = tMs,
                    cutRateNorm = cutNorm,
                    audioEnergyNorm = audioNorm,
                    visualMotionNorm = motionNorm,
                    compositeScore = composite
                )
            )
        }

        val valleys = detectValleys(spans, points)
        val peaks = detectPeaks(spans, points)
        val score = computeRhythmScore(points, valleys.size, peaks.size, spans.size)
        val summary = buildSummary(score, valleys.size, peaks.size, totalMs)

        return PacingCurveReport(
            points = points,
            valleys = valleys,
            peaks = peaks,
            totalDurationMs = totalMs,
            rhythmScore = score,
            summaryText = summary
        )
    }

    /** 简单安全的 JSON 浮点数组解析（不依赖 org.json，便于纯 JVM 单元测试）。 */
    fun parseWaveform(waveformJson: String): FloatArray {
        val trimmed = waveformJson.trim()
        if (!trimmed.startsWith("[") || !trimmed.endsWith("]") || trimmed.length <= 2) {
            return FloatArray(0)
        }
        val body = trimmed.substring(1, trimmed.length - 1).trim()
        if (body.isEmpty()) return FloatArray(0)
        val list = body.split(',').mapNotNull { token ->
            token.trim().toFloatOrNull()?.coerceIn(0f, 1f)
        }
        return list.toFloatArray()
    }

    private fun sampleAudioEnergy(span: TimelineClipSpan, localProgress: Float): Float {
        val wf = span.waveform
        val gain = span.clip.volumeGain.coerceIn(0f, 2f)
        if (wf.isNotEmpty()) {
            val idx = ((wf.size - 1) * localProgress).roundToInt().coerceIn(0, wf.size - 1)
            return (wf[idx] * gain).coerceIn(0f, 1f)
        }
        // 无波形时保守估计（如实受音量增益与口播备注影响）
        val hasVoice = span.clip.voiceNote.isNotBlank() || span.clip.subtitleDraft.isNotBlank()
        val base = if (hasVoice) 0.44f else 0.24f
        return (base * gain).coerceIn(0f, 1f)
    }

    private fun sampleVisualMotion(clip: ClipEntity): Float {
        var score = 0.28f
        // 倍速越快动势越高
        score += ((clip.speed - 1.0f) * 0.45f).coerceIn(-0.14f, 0.35f)
        // Ken Burns 静态图缩放动画
        if (clip.kenBurnsMode != "NONE" && clip.kenBurnsMode.isNotBlank()) score += 0.14f
        // 转场赋予节奏波动
        if (clip.transitionType != "NONE" && clip.transitionType.isNotBlank()) score += 0.10f
        // 画面稳定性较弱通常伴随手持运镜位移（适度折算）
        val motionFromStability = ((100 - clip.stabilityScore).coerceIn(0, 60) / 100f) * 0.35f
        score += motionFromStability
        // 景别动感微调
        when (clip.shotType.uppercase()) {
            "WIDE", "ESTABLISHING" -> score += 0.08f
            "TRACKING", "ACTION", "TRANSITION" -> score += 0.16f
            "CLOSE_UP", "DETAIL" -> score -= 0.04f
        }
        return score.coerceIn(0.08f, 1f)
    }

    private fun detectValleys(
        spans: List<TimelineClipSpan>,
        points: List<PacingPoint>
    ): List<PacingValley> {
        if (spans.size <= 1) return emptyList()
        val result = mutableListOf<PacingValley>()
        var nextId = 1

        spans.forEach { span ->
            if (span.effectiveDurationMs < MIN_VALLEY_CLIP_MS) return@forEach
            val slice = points.filter { it.timeMs in span.startMs..span.endMs }
            if (slice.isEmpty()) return@forEach
            val avgComposite = slice.map { it.compositeScore }.average().toFloat()
            val avgAudio = slice.map { it.audioEnergyNorm }.average().toFloat()

            // 低能量且偏长的镜头，或非常拖沓的长镜头（>= 6.5s 且能量 < 0.44）
            val isSluggish = avgComposite < VALLEY_COMPOSITE_THRESHOLD ||
                (span.effectiveDurationMs >= 6500L && avgComposite < 0.44f)
            if (!isSluggish) return@forEach

            val action = when {
                span.clip.userLocked -> PacingFixAction.JUMP_TO_CLIP
                span.clip.speed < 1.15f && span.effectiveDurationMs >= 4200L -> PacingFixAction.SPEED_UP_125
                span.effectiveDurationMs >= 3200L -> PacingFixAction.TRIM_TAIL
                else -> PacingFixAction.JUMP_TO_CLIP
            }
            val reason = when {
                span.clip.userLocked -> "已锁定保护 · 能量偏低，建议人工微调"
                avgAudio < 0.25f -> "静音/低能量拖沓（${"%.1f".format(span.effectiveDurationMs / 1000.0)}s）"
                else -> "切镜偏稀、节奏放缓（${"%.1f".format(span.effectiveDurationMs / 1000.0)}s）"
            }
            val title = span.clip.voiceNote
                .replace(Regex("\\[[^\\]]+\\]"), "")
                .trim()
                .take(12)
                .ifBlank { "镜头 #${span.clip.timelineOrder + 1}" }

            result.add(
                PacingValley(
                    id = nextId++,
                    clipId = span.clip.id,
                    clipTitle = title,
                    startMs = span.startMs,
                    endMs = span.endMs,
                    avgEnergy = avgComposite,
                    suggestedAction = action,
                    reason = reason,
                    isUserLocked = span.clip.userLocked
                )
            )
        }
        return result.sortedBy { it.avgEnergy }.take(4)
    }

    private fun detectPeaks(
        spans: List<TimelineClipSpan>,
        points: List<PacingPoint>
    ): List<PacingPeak> {
        if (points.size < 3) return emptyList()
        val candidates = mutableListOf<PacingPeak>()
        for (i in 1 until points.size - 1) {
            val prev = points[i - 1].compositeScore
            val cur = points[i].compositeScore
            val next = points[i + 1].compositeScore
            if (cur >= PEAK_COMPOSITE_THRESHOLD && cur >= prev && cur > next) {
                val span = spans.firstOrNull { points[i].timeMs in it.startMs..it.endMs } ?: continue
                candidates.add(
                    PacingPeak(
                        clipId = span.clip.id,
                        atMs = points[i].timeMs,
                        peakScore = cur,
                        label = "高点 #${span.clip.timelineOrder + 1}"
                    )
                )
            }
        }
        return candidates.sortedByDescending { it.peakScore }.take(3)
    }

    private fun computeRhythmScore(
        points: List<PacingPoint>,
        valleyCount: Int,
        peakCount: Int,
        clipCount: Int
    ): Int {
        if (points.isEmpty()) return 0
        val avg = points.map { it.compositeScore }.average().toFloat()
        val minV = points.minOf { it.compositeScore }
        val maxV = points.maxOf { it.compositeScore }
        val dynamicRange = (maxV - minV).coerceIn(0f, 1f)
        val raw = 52f + avg * 30f + dynamicRange * 20f + (peakCount.coerceAtMost(3) * 3f) - (valleyCount * 7f) +
            if (clipCount >= 3) 4f else 0f
        return raw.roundToInt().coerceIn(0, 100)
    }

    private fun buildSummary(score: Int, valleyCount: Int, peakCount: Int, totalMs: Long): String {
        val sec = "%.1f".format(totalMs / 1000.0)
        return when {
            valleyCount == 0 && peakCount > 0 ->
                "全片 ${sec}s · 节奏分 $score：起伏明快，含 $peakCount 处高潮点，暂无明显拖沓低谷。"
            valleyCount > 0 ->
                "全片 ${sec}s · 节奏分 $score：发现 $valleyCount 处低能量波谷，点击波谷可跳转或一键提速/裁短。"
            else ->
                "全片 ${sec}s · 节奏分 $score：整体平稳，可适当加入短景别切镜或提升关键段音量。"
        }
    }
}
