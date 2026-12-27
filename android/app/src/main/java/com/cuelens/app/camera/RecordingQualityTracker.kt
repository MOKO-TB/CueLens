package com.cuelens.app.camera

import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 录制期间按约 250ms 节拍采样的画面质量跟踪器（任务卡 05 扩展）。
 *
 * 兼容旧行为：
 * - [longestStableMs]：录制过程中最长的连续稳定时长（扣除暂停后的有效毫秒），供「补拍稳定秒数提示」使用；
 * - [representativeFrame]：最长稳定段里画质最好的代表帧（不足 750ms 时退回最后一次有效测量帧）。
 *
 * 新增能力：
 * - 用 [markStart] 记录 CameraX `Start` 事件与用户点按时刻（开始延迟），[markPause]/[markResume] 扣除暂停时间；
 * - 重复采样（同一帧对象 / 未推理帧 / 时间戳未前进）与超过 600ms 的长空档不计入稳定时间，并断开当前稳定段；
 * - 低质量帧（曝光 / 清晰度不足，或非刻意运镜时稳定分过低）结束稳定段；刻意运镜（横摇 / 俯仰 / 环绕 / 推拉 / 转场镜头）
 *   不会仅因画面移动被降为废片；
 * - 单帧景别闪烁不打断稳定段，连续两帧切到新景别才视为切镜头并拆成前后两个候选；
 * - [finalize] 用「实际文件时长 / 有效录制时长」线性校准到源媒体毫秒 `[startMs, endMs)`，最后一帧最多顺延一个采样周期，
 *   只保留少数（≤3）个候选并把全部元数据压缩成轻量 [StableRangeEvidence]（不持有整帧、不在帧循环写数据库）。
 */
internal class RecordingQualityTracker(
    private val gapThresholdMs: Long = StableRangeSemantics.LONG_GAP_MS,
    private val samplePeriodMs: Long = StableRangeSemantics.SAMPLE_PERIOD_MS,
    private val source: StableRangeSource = StableRangeSource.RECORDING
) {
    private data class RunBuilder(
        val startActiveMs: Long,
        val shotType: ShotType,
        var endActiveMs: Long,
        var validSamples: Int = 0,
        var steadySamples: Int = 0,
        var motionSamples: Int = 0,
        var sumSharpness: Long = 0L,
        var sumExposure: Long = 0L,
        var sumStability: Long = 0L,
        var sumOverall: Long = 0L,
        var bestFrameScore: Int = -1,
        var bestFrameActiveMs: Long = 0L,
        var bestFrame: FrameMetrics? = null,
        val motionCounts: MutableMap<MotionIntent, Int> = mutableMapOf()
    )

    private data class RawRun(
        val startActiveMs: Long,
        val endActiveMs: Long,
        val shotType: ShotType,
        val validSamples: Int,
        val steadySamples: Int,
        val motionSamples: Int,
        val sumSharpness: Long,
        val sumExposure: Long,
        val sumStability: Long,
        val sumOverall: Long,
        val bestFrameScore: Int,
        val bestFrameActiveMs: Long,
        val bestFrame: FrameMetrics?,
        val dominantMotion: MotionIntent
    ) {
        val durationMs: Long get() = (endActiveMs - startActiveMs).coerceAtLeast(0L)
    }

    private var originTimeMs: Long? = null
    private var startDelayMs: Long = 0L

    private var paused: Boolean = false
    private var pauseStartMs: Long? = null
    private var pausedAccumMs: Long = 0L
    private var pauseCount: Int = 0
    private var ignoredWhilePaused: Int = 0

    private var lastFrameRef: FrameMetrics? = null
    private var lastMeasuredFrame: FrameMetrics? = null
    private var lastAcceptedTimeMs: Long? = null
    private var lastAcceptedActiveMs: Long? = null
    private var lastGoodActiveMs: Long? = null

    private var activeRun: RunBuilder? = null
    private var pendingSwitchType: ShotType? = null
    private var pendingSwitchStartActiveMs: Long? = null
    private var pendingSwitchPrevGoodActiveMs: Long? = null
    private var pendingSwitchFrame: FrameMetrics? = null
    private var pendingSwitchMotion: MotionIntent = MotionIntent.NONE

    private val completedRuns = mutableListOf<RawRun>()
    private var acceptedSamples: Int = 0
    private var totalGoodSamples: Int = 0
    private var lowQualitySamples: Int = 0
    private var duplicateSamplesIgnored: Int = 0
    private var longGapsIgnored: Int = 0
    private var shotSwitches: Int = 0

    private var bestFrame: FrameMetrics? = null
    private var finalizedEvidence: StableRangeEvidence? = null

    /** 录制过程中的最长稳定时长（有效毫秒，已扣除暂停；未做文件时长校准，供实时提示）。 */
    var longestStableMs: Long = 0L
        private set

    /**
     * 记录 CameraX `Start` 事件时刻（与用户点按录制的时刻），用于计算开始延迟。
     * 必须在有效采样之前调用；不调用时以第一次有效采样时刻作为起点。
     */
    fun markStart(startEventTimeMs: Long, requestedTimeMs: Long = startEventTimeMs) {
        if (finalizedEvidence != null) return
        if (originTimeMs == null) originTimeMs = startEventTimeMs
        startDelayMs = (startEventTimeMs - requestedTimeMs).coerceAtLeast(0L)
    }

    /** CameraX `Pause` 事件：结束当前稳定段，暂停期间不计入稳定时间，也不接收采样。 */
    fun markPause(timeMs: Long) {
        if (finalizedEvidence != null || paused) return
        paused = true
        pauseStartMs = timeMs
        pauseCount += 1
        discardPendingSwitch()
        closeActiveRun(null)
        lastAcceptedTimeMs = null
        lastAcceptedActiveMs = null
        lastGoodActiveMs = null
    }

    /** CameraX `Resume` 事件：暂停时长从有效录制时间中扣除，恢复后从下一帧重新开始候选。 */
    fun markResume(timeMs: Long) {
        if (finalizedEvidence != null || !paused) return
        val ps = pauseStartMs
        if (ps != null && timeMs > ps) pausedAccumMs += timeMs - ps
        paused = false
        pauseStartMs = null
        lastAcceptedTimeMs = null
        lastAcceptedActiveMs = null
        lastGoodActiveMs = null
    }

    /**
     * 提交一次采样。
     *
     * @param timeMs 单调时钟（录制中为 `SystemClock.elapsedRealtime()`；历史按需分析为源媒体毫秒）
     * @param frame 当前分析帧指标（同一对象重复提交会被忽略）
     * @param motion 该帧对应的运动意图；刻意运镜（[MotionIntent.deliberate]）不会仅因稳定分低被丢弃
     */
    fun sample(timeMs: Long, frame: FrameMetrics, motion: MotionIntent = MotionIntent.NONE) {
        if (finalizedEvidence != null) return
        if (paused) {
            ignoredWhilePaused += 1
            return
        }
        // 重复采样 / 重复帧 / 未完成推理的帧：不计入稳定时间，也不推进「上一次有效采样时刻」，
        // 这样长时间重复同一帧后再来的新帧会被长空档判定隔开，不会把空档算成稳定时间。
        if (frame === lastFrameRef || frame.inferenceTimeMs <= 0f) {
            duplicateSamplesIgnored += 1
            return
        }
        val previousTime = lastAcceptedTimeMs
        if (previousTime != null && timeMs <= previousTime) {
            duplicateSamplesIgnored += 1
            return
        }
        if (originTimeMs == null) originTimeMs = timeMs
        lastFrameRef = frame
        lastMeasuredFrame = frame
        lastAcceptedTimeMs = timeMs
        acceptedSamples += 1

        val active = activeTimeAt(timeMs)
        val previousActive = lastAcceptedActiveMs
        lastAcceptedActiveMs = active

        if (previousActive != null && active - previousActive > gapThresholdMs) {
            longGapsIgnored += 1
            discardPendingSwitch()
            closeActiveRun(null)
            lastGoodActiveMs = null
        }

        if (!isGoodFrame(frame, motion)) {
            lowQualitySamples += 1
            discardPendingSwitch()
            closeActiveRun(null)
            lastGoodActiveMs = null
            return
        }
        totalGoodSamples += 1

        val run = activeRun
        if (run == null) {
            discardPendingSwitch()
            startRun(active, frame, motion)
            lastGoodActiveMs = active
            updateLongestFromActive()
            return
        }

        if (frame.inferredShotType != run.shotType) {
            // 切镜头判定加一帧确认：单帧景别抖动不拆段，连续两帧同为新景别才拆成前后两个候选。
            if (pendingSwitchFrame != null && pendingSwitchType == frame.inferredShotType) {
                val firstFrame = pendingSwitchFrame!!
                val firstMotion = pendingSwitchMotion
                val firstStart = pendingSwitchStartActiveMs ?: active
                val previousEnd = pendingSwitchPrevGoodActiveMs ?: run.endActiveMs
                shotSwitches += 1
                clearPendingSwitch()
                closeActiveRun(previousEnd)
                lastGoodActiveMs = null
                startRun(firstStart, firstFrame, firstMotion)
                lastGoodActiveMs = firstStart
                appendToActiveRun(active, frame, motion)
                lastGoodActiveMs = active
                updateLongestFromActive()
            } else {
                pendingSwitchType = frame.inferredShotType
                pendingSwitchStartActiveMs = active
                pendingSwitchPrevGoodActiveMs = run.endActiveMs
                pendingSwitchFrame = frame
                pendingSwitchMotion = motion
            }
            return
        }
        clearPendingSwitch()
        appendToActiveRun(active, frame, motion)
        lastGoodActiveMs = active
        updateLongestFromActive()
    }

    fun representativeFrame(): FrameMetrics? =
        bestFrame?.takeIf { longestStableMs >= 750L } ?: lastMeasuredFrame

    /**
     * 录制结束（或历史按需分析完成）时调用：把原始有效时间校准到源媒体毫秒并生成轻量证据。
     *
     * @param stopTimeMs 停止时刻的单调时钟（与 [sample] 同一时钟）
     * @param actualDurationMs 实际文件时长（CameraX `recordedDurationNanos` / 媒体探测时长）；<=0 时退回有效录制时长
     * @param capturedAtMs 生成时刻（墙上时钟，仅用于元数据）
     */
    fun finalize(
        stopTimeMs: Long,
        actualDurationMs: Long,
        capturedAtMs: Long = 0L
    ): StableRangeEvidence {
        finalizedEvidence?.let { return it }
        if (paused) {
            pauseStartMs?.let { ps ->
                if (stopTimeMs > ps) pausedAccumMs += stopTimeMs - ps
            }
            paused = false
            pauseStartMs = null
        }
        discardPendingSwitch()

        val origin = originTimeMs
        val activeStop = if (origin != null) activeTimeAt(stopTimeMs) else 0L
        val lastAcceptedActive = lastAcceptedTimeMs?.let { activeTimeAt(it) }
        // 最后一帧：若停止时仍有开放稳定段，最多顺延一个采样周期（不把停止后的长空档算进去）。
        activeRun?.let { run ->
            val extendedEnd = if (lastAcceptedActive != null) {
                minOf(activeStop, lastAcceptedActive + samplePeriodMs)
            } else {
                run.endActiveMs
            }
            closeActiveRun(maxOf(run.endActiveMs, extendedEnd))
        }

        val clockSpan = maxOf(activeStop, lastAcceptedActive ?: 0L, lastGoodActiveMs ?: 0L)
        val effectiveActual = when {
            actualDurationMs > 0L -> actualDurationMs
            clockSpan > 0L -> clockSpan
            else -> 0L
        }
        val scaleSpan = if (clockSpan > 0L) clockSpan else effectiveActual
        val scale = if (scaleSpan > 0L && effectiveActual > 0L) {
            effectiveActual.toDouble() / scaleSpan.toDouble()
        } else {
            1.0
        }
        fun mapActive(activeMs: Long): Long {
            if (effectiveActual <= 0L || scaleSpan <= 0L) return 0L
            val mapped = (activeMs.coerceAtLeast(0L).toDouble() * scale).roundToLong()
            return mapped.coerceIn(0L, effectiveActual)
        }

        val mapped = completedRuns.mapNotNull { raw ->
            val start = mapActive(raw.startActiveMs)
            val end = mapActive(raw.endActiveMs).coerceAtLeast(start)
            if (end - start < StableRangeSemantics.MIN_CANDIDATE_MS || raw.validSamples < 2 || raw.bestFrame == null) {
                null
            } else {
                val samples = raw.validSamples.coerceAtLeast(1)
                val basis = when {
                    raw.motionSamples <= 0 -> StableBasis.STEADY
                    raw.motionSamples * 2 >= samples -> StableBasis.INTENTIONAL_MOTION
                    else -> StableBasis.MIXED
                }
                StableRangeCandidate(
                    startMs = start,
                    endMs = end,
                    validSamples = raw.validSamples,
                    steadySamples = raw.steadySamples,
                    motionSamples = raw.motionSamples,
                    basis = basis,
                    dominantMotion = raw.dominantMotion,
                    representativeFrameMs = mapActive(raw.bestFrameActiveMs).coerceIn(start, end),
                    avgSharpness = (raw.sumSharpness / samples).toInt().coerceIn(0, 100),
                    avgExposure = (raw.sumExposure / samples).toInt().coerceIn(0, 100),
                    avgStability = (raw.sumStability / samples).toInt().coerceIn(0, 100),
                    qualityScore = (raw.sumOverall / samples).toInt().coerceIn(0, 100)
                )
            }
        }

        // 只留少数有效候选：按时长 × 质量取前 3，再按起点排序便于展示。
        val candidates = mapped
            .sortedWith(compareByDescending<StableRangeCandidate> { it.durationMs.toDouble() * it.qualityScore.coerceAtLeast(1) }
                .thenBy { it.startMs })
            .take(StableRangeSemantics.MAX_CANDIDATES)
            .sortedBy { it.startMs }

        val primary = candidates.maxByOrNull { it.durationMs.toDouble() * it.qualityScore.coerceAtLeast(1) }
        val representativeFrameMs = primary?.representativeFrameMs
            ?: lastAcceptedActive?.let { mapActive(it) }
            ?: if (effectiveActual > 0L) 0L else null

        val insufficient = when {
            candidates.isNotEmpty() -> StableRangeInsufficient.NONE
            acceptedSamples == 0 -> StableRangeInsufficient.NO_SAMPLES
            totalGoodSamples == 0 -> StableRangeInsufficient.LOW_QUALITY
            effectiveActual < StableRangeSemantics.MIN_CANDIDATE_MS -> StableRangeInsufficient.TOO_SHORT
            else -> StableRangeInsufficient.NO_STABLE_RUN
        }

        val evidence = StableRangeEvidence(
            durationMs = effectiveActual,
            activeRecordingMs = clockSpan,
            startDelayMs = startDelayMs,
            calibrationScale = scale.toFloat(),
            sampledFrames = acceptedSamples,
            validSamples = totalGoodSamples,
            lowQualitySamples = lowQualitySamples,
            duplicateSamplesIgnored = duplicateSamplesIgnored,
            longGapsIgnored = longGapsIgnored,
            shotSwitches = shotSwitches,
            pauseCount = pauseCount,
            candidates = candidates,
            representativeFrameMs = representativeFrameMs,
            insufficient = insufficient,
            source = source,
            capturedAtMs = capturedAtMs
        )
        finalizedEvidence = evidence
        return evidence
    }

    fun ignoredPausedSampleCount(): Int = ignoredWhilePaused

    private fun isGoodFrame(frame: FrameMetrics, motion: MotionIntent): Boolean {
        if (frame.sharpnessScore < 38 || frame.exposureScore < 35) return false
        if (frame.stabilityScore < 42 && !motion.deliberate) return false
        return true
    }

    private fun startRun(activeMs: Long, frame: FrameMetrics, motion: MotionIntent) {
        activeRun = RunBuilder(startActiveMs = activeMs, shotType = frame.inferredShotType, endActiveMs = activeMs)
        appendToActiveRun(activeMs, frame, motion)
    }

    private fun appendToActiveRun(activeMs: Long, frame: FrameMetrics, motion: MotionIntent) {
        val run = activeRun ?: return
        run.endActiveMs = activeMs
        run.validSamples += 1
        if (motion.deliberate) {
            run.motionSamples += 1
            run.motionCounts[motion] = (run.motionCounts[motion] ?: 0) + 1
        } else {
            run.steadySamples += 1
        }
        run.sumSharpness += frame.sharpnessScore
        run.sumExposure += frame.exposureScore
        run.sumStability += frame.stabilityScore
        val overall = frame.overallScore
        run.sumOverall += overall
        // 代表帧：优先画质最高；同分时取更靠近当前段中点的一帧（保证代表帧位置居中且稳定）。
        val centerTwice = run.startActiveMs + activeMs
        val bestDist = abs(2L * run.bestFrameActiveMs - centerTwice)
        val newDist = abs(2L * activeMs - centerTwice)
        if (overall > run.bestFrameScore || (overall == run.bestFrameScore && (run.bestFrame == null || newDist <= bestDist))) {
            run.bestFrameScore = overall
            run.bestFrameActiveMs = activeMs
            run.bestFrame = frame
        }
    }

    private fun closeActiveRun(endOverrideMs: Long?) {
        val run = activeRun ?: return
        activeRun = null
        val end = maxOf(run.endActiveMs, (endOverrideMs ?: run.endActiveMs).coerceAtLeast(run.startActiveMs))
        val dominant = if (run.motionSamples <= 0) {
            MotionIntent.STATIC
        } else {
            run.motionCounts.maxByOrNull { it.value }?.key ?: MotionIntent.STATIC
        }
        val raw = RawRun(
            startActiveMs = run.startActiveMs,
            endActiveMs = end,
            shotType = run.shotType,
            validSamples = run.validSamples,
            steadySamples = run.steadySamples,
            motionSamples = run.motionSamples,
            sumSharpness = run.sumSharpness,
            sumExposure = run.sumExposure,
            sumStability = run.sumStability,
            sumOverall = run.sumOverall,
            bestFrameScore = run.bestFrameScore,
            bestFrameActiveMs = run.bestFrameActiveMs,
            bestFrame = run.bestFrame,
            dominantMotion = dominant
        )
        completedRuns += raw
        val duration = end - run.startActiveMs
        if (duration > longestStableMs) {
            longestStableMs = duration
            bestFrame = run.bestFrame
        }
    }

    private fun updateLongestFromActive() {
        val run = activeRun ?: return
        val duration = (run.endActiveMs - run.startActiveMs).coerceAtLeast(0L)
        if (duration > longestStableMs) {
            longestStableMs = duration
            bestFrame = run.bestFrame
        } else if (duration == longestStableMs && bestFrame == null) {
            bestFrame = run.bestFrame
        }
    }

    private fun discardPendingSwitch() {
        pendingSwitchType = null
        pendingSwitchStartActiveMs = null
        pendingSwitchPrevGoodActiveMs = null
        pendingSwitchFrame = null
        pendingSwitchMotion = MotionIntent.NONE
    }

    private fun clearPendingSwitch() {
        discardPendingSwitch()
    }

    private fun activeTimeAt(timeMs: Long): Long {
        val origin = originTimeMs ?: return 0L
        val pauseNow = if (paused) {
            pauseStartMs?.let { (timeMs - it).coerceAtLeast(0L) } ?: 0L
        } else {
            0L
        }
        return (timeMs - origin - pausedAccumMs - pauseNow).coerceAtLeast(0L)
    }
}
