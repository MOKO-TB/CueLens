package com.cuelens.app

import com.cuelens.app.camera.MotionIntent
import com.cuelens.app.camera.RecordingQualityTracker
import com.cuelens.app.camera.StableBasis
import com.cuelens.app.camera.StableRangeInsufficient
import com.cuelens.app.camera.StableRangeSource
import com.cuelens.app.camera.planOnDemandSampling
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 任务卡 05 · 采样候选单测（纯 JVM）：
 * 「晃动 1 秒、稳定 4 秒、晃动 1 秒」、开始延迟 / 文件时长校准、暂停恢复、长空档、重复采样 / 重复帧、
 * 极短片、全晃、刻意运镜、切镜头（含单帧景别抖动）、最后一帧、只留少数候选、按需采样计划。
 */
class StableRangeTrackerTest {

    private fun frame(
        sharpness: Int = 78,
        exposure: Int = 82,
        stability: Int = 88,
        shot: ShotType = ShotType.MEDIUM,
        inferenceTimeMs: Float = 4f
    ): FrameMetrics = FrameMetrics(
        sharpnessScore = sharpness,
        exposureScore = exposure,
        stabilityScore = stability,
        inferredShotType = shot,
        inferenceTimeMs = inferenceTimeMs,
        engineTag = "tracker-test"
    )

    private fun shaky(shot: ShotType = ShotType.MEDIUM): FrameMetrics = frame(stability = 20, shot = shot)

    @Test
    fun acceptance_shake1sSteady4sShake1s_centeredCoreWithinOneSamplePeriod() {
        val tracker = RecordingQualityTracker()
        tracker.markStart(0L, 0L)
        for (t in 0L..6_000L step 250L) {
            val f = if (t in 1_250L..5_000L) frame() else shaky()
            tracker.sample(t, f)
        }
        val evidence = tracker.finalize(stopTimeMs = 6_000L, actualDurationMs = 6_000L, capturedAtMs = 1_000L)

        assertEquals(StableRangeSource.RECORDING, evidence.source)
        assertEquals(1, evidence.candidates.size)
        val c = evidence.candidates.single()
        // 抖动区间 0–1.0s / 5.0–6.0s，稳定区间 1.0–5.0s（中点 3.0s）；允许一个采样周期（250ms）误差。
        assertTrue("核心起点 ${c.startMs} 应接近 1.0s", abs(c.startMs - 1_000L) <= 250L)
        assertTrue("核心终点 ${c.endMs} 应接近 5.0s", abs(c.endMs - 5_000L) <= 250L)
        assertTrue("推荐核心应位于中间（中点 ${c.centerMs}）", abs(c.centerMs - 3_000L) <= 250L)
        assertEquals(1_250L, c.startMs)
        assertEquals(5_000L, c.endMs)
        assertEquals(3_125L, c.centerMs)
        assertEquals(16, c.validSamples)
        assertEquals(16, c.steadySamples)
        assertEquals(0, c.motionSamples)
        assertEquals(StableBasis.STEADY, c.basis)
        assertEquals(9, evidence.lowQualitySamples)
        assertEquals(0, evidence.duplicateSamplesIgnored)
        assertEquals(0, evidence.longGapsIgnored)
        assertTrue("代表帧位置应落在核心内", c.representativeFrameMs in c.startMs..c.endMs)
        assertTrue("证据级代表帧位置应在核心内", evidence.representativeFrameMs!! in c.startMs..c.endMs)
        assertEquals(StableRangeInsufficient.NONE, evidence.insufficient)
        assertEquals(6_000L, evidence.durationMs)
        assertEquals(6_000L, evidence.activeRecordingMs)
        assertEquals(1f, evidence.calibrationScale, 1e-4f)
        // 最终证据幂等
        assertEquals(evidence, tracker.finalize(6_000L, 6_000L, 1_000L))
    }

    @Test
    fun startDelayAndActualFileDurationCalibrateSamplesIntoSourceMs() {
        val tracker = RecordingQualityTracker()
        // 用户点按 4_700ms，CameraX 实际 Start 5_000ms：开始延迟 300ms。
        tracker.markStart(startEventTimeMs = 5_000L, requestedTimeMs = 4_700L)
        for (i in 0..19) {
            val wall = 5_000L + i * 250L
            // 前 4 帧（有效 0–750ms）抖动，第 5 帧起稳定。
            tracker.sample(wall, if (i >= 4) frame() else shaky())
        }
        // 有效录制 6_500ms，但实际文件只有 6_000ms → 线性校准比例 6000/6500。
        val evidence = tracker.finalize(stopTimeMs = 11_500L, actualDurationMs = 6_000L, capturedAtMs = 77L)

        assertEquals(300L, evidence.startDelayMs)
        assertEquals(6_500L, evidence.activeRecordingMs)
        assertEquals(6_000L, evidence.durationMs)
        assertEquals(6_000f / 6_500f, evidence.calibrationScale, 1e-4f)
        val c = evidence.candidates.single()
        assertEquals(923L, c.startMs) // 1000 * 6000 / 6500 = 923.07
        assertEquals(4_615L, c.endMs) // 末帧 4750 + 1 个采样周期 250 = 5000 → 5000 * 6000 / 6500 = 4615.38
        assertTrue(c.endMs <= evidence.durationMs)
        assertTrue(c.startMs >= 0L)
        assertTrue(c.representativeFrameMs in c.startMs..c.endMs)
    }

    @Test
    fun pauseAndResumeExcludePausedTimeAndSplitRuns() {
        val tracker = RecordingQualityTracker()
        tracker.markStart(0L, 0L)
        for (t in 0L..1_000L step 250L) tracker.sample(t, frame())
        tracker.markPause(1_100L)
        // 暂停期间的采样一律忽略
        tracker.sample(1_250L, frame())
        tracker.sample(1_600L, frame())
        assertEquals(2, tracker.ignoredPausedSampleCount())
        tracker.markResume(2_100L) // 暂停 1000ms
        // 恢复后墙钟 2350ms → 有效 1350ms 起算
        for (t in 2_350L..4_100L step 250L) tracker.sample(t, frame())
        val evidence = tracker.finalize(stopTimeMs = 4_100L, actualDurationMs = 3_100L)

        assertEquals(1, evidence.pauseCount)
        assertEquals(3_100L, evidence.activeRecordingMs) // 4100 - 1000ms 暂停
        assertEquals(3_100L, evidence.durationMs)
        assertEquals(2, evidence.candidates.size)
        val first = evidence.candidates[0]
        val second = evidence.candidates[1]
        assertEquals(0L, first.startMs)
        assertEquals(1_000L, first.endMs)
        assertEquals(1_350L, second.startMs) // 恢复后墙钟 2350ms − 暂停 1000ms = 有效 1350ms
        assertEquals(3_100L, second.endMs)
        assertTrue("暂停时间不计入稳定时长（两段合计 1000 + 1750 = 2750ms < 3100ms）", first.durationMs + second.durationMs < evidence.durationMs + 1L)
        assertTrue("候选不得跨越暂停区间", first.endMs <= second.startMs)
    }

    @Test
    fun longGapOver600msBreaksRunAndGapTimeIsNotCounted() {
        val tracker = RecordingQualityTracker()
        tracker.markStart(0L, 0L)
        for (t in 0L..2_000L step 250L) tracker.sample(t, frame())
        // 2_000 → 3_000 间隔 1000ms > 600ms：长空档不计入稳定时间并断开候选
        for (t in 3_000L..6_000L step 250L) tracker.sample(t, frame())
        val evidence = tracker.finalize(6_000L, 6_000L)

        assertEquals(1, evidence.longGapsIgnored)
        assertEquals(2, evidence.candidates.size)
        assertEquals(0L, evidence.candidates[0].startMs)
        assertEquals(2_000L, evidence.candidates[0].endMs)
        assertEquals(3_000L, evidence.candidates[1].startMs)
        assertEquals(6_000L, evidence.candidates[1].endMs)
        assertTrue("没有候选横跨 2.0–3.0s 空档", evidence.candidates.none { it.startMs < 2_000L && it.endMs > 2_000L })
    }

    @Test
    fun duplicateSamplesAndRepeatedFramesDoNotInflateStableTime() {
        val tracker = RecordingQualityTracker()
        tracker.markStart(0L, 0L)
        val same = frame()
        tracker.sample(0L, same)
        // 同一帧对象重复回调（重复采样 / 重复帧）：0.25–1.75s 全部忽略，不推进「上一次有效采样时刻」
        tracker.sample(250L, same)
        tracker.sample(500L, same)
        for (t in 750L..1_750L step 250L) tracker.sample(t, same)
        // 新对象但时间戳未前进（与上次有效采样 0ms 相同或更早）
        tracker.sample(0L, frame())
        // inferenceTimeMs<=0 的未测量帧
        tracker.sample(2_000L, frame(inferenceTimeMs = 0f))
        // 2.5s 才来新的有效帧：距离上次有效采样 0ms 间隔 2.5s > 600ms，只能另起一段，不能把重复帧期间算成稳定时间
        for (t in 2_500L..3_500L step 250L) tracker.sample(t, frame())
        val evidence = tracker.finalize(3_500L, 3_500L)

        assertEquals(1, evidence.longGapsIgnored)
        assertEquals(1, evidence.candidates.size)
        val c = evidence.candidates.single()
        assertEquals(2_500L, c.startMs)
        assertEquals(3_500L, c.endMs)
        assertEquals(5, c.validSamples)
        assertEquals(9, evidence.duplicateSamplesIgnored) // 7 次同帧 + 1 次同时间戳 + 1 次未测量帧
    }

    @Test
    fun extremeShortClipHasNoCandidateAndReportsTooShort() {
        val tracker = RecordingQualityTracker()
        tracker.markStart(0L, 0L)
        tracker.sample(0L, frame())
        tracker.sample(250L, frame())
        tracker.sample(400L, frame())
        val evidence = tracker.finalize(stopTimeMs = 400L, actualDurationMs = 400L)

        assertTrue(evidence.candidates.isEmpty())
        assertEquals(StableRangeInsufficient.TOO_SHORT, evidence.insufficient)
        assertEquals(400L, evidence.durationMs)
        assertEquals(3, evidence.validSamples)
    }

    @Test
    fun allShakyClipHasNoCandidateAndReportsLowQuality() {
        val tracker = RecordingQualityTracker()
        tracker.markStart(0L, 0L)
        for (t in 0L..5_000L step 250L) tracker.sample(t, shaky())
        val evidence = tracker.finalize(stopTimeMs = 5_000L, actualDurationMs = 5_000L)

        assertTrue(evidence.candidates.isEmpty())
        assertEquals(StableRangeInsufficient.LOW_QUALITY, evidence.insufficient)
        assertEquals(21, evidence.lowQualitySamples)
        assertEquals(0, evidence.validSamples)
        assertEquals(0L, tracker.longestStableMs)
        // 兼容旧行为：没有稳定段时代表帧退回最后一次有效测量帧
        assertEquals(20, tracker.representativeFrame()?.stabilityScore)
    }

    @Test
    fun intentionalPanIsNotDiscardedAsWasteButSameFramesWithoutIntentAre() {
        val panFrames = Array(13) { frame(stability = 30, shot = ShotType.TRANSITION) }
        val pan = RecordingQualityTracker()
        pan.markStart(0L, 0L)
        panFrames.forEachIndexed { i, f -> pan.sample(i * 250L, f, MotionIntent.PAN) }
        val panEvidence = pan.finalize(3_000L, 3_000L)
        val c = panEvidence.candidates.single()
        assertEquals(0L, c.startMs)
        assertEquals(3_000L, c.endMs)
        assertEquals(13, c.validSamples)
        assertEquals(13, c.motionSamples)
        assertEquals(0, c.steadySamples)
        assertEquals(StableBasis.INTENTIONAL_MOTION, c.basis)
        assertEquals(MotionIntent.PAN, c.dominantMotion)
        assertTrue(panEvidence.lowQualitySamples == 0)

        val plain = RecordingQualityTracker()
        plain.markStart(0L, 0L)
        panFrames.forEachIndexed { i, f -> plain.sample(i * 250L, f) }
        val plainEvidence = plain.finalize(3_000L, 3_000L)
        assertTrue("没有运动意图时稳定分过低应判为低质量", plainEvidence.candidates.isEmpty())
        assertEquals(StableRangeInsufficient.LOW_QUALITY, plainEvidence.insufficient)
    }

    @Test
    fun shotSwitchSplitsCandidatesAndSingleFrameFlickerDoesNot() {
        val tracker = RecordingQualityTracker()
        tracker.markStart(0L, 0L)
        for (t in 0L..2_000L step 250L) tracker.sample(t, frame(shot = ShotType.MEDIUM))
        // 单帧景别抖动（WIDE 只出现 1 帧）不拆段
        tracker.sample(2_250L, frame(shot = ShotType.WIDE))
        for (t in 2_500L..4_000L step 250L) tracker.sample(t, frame(shot = ShotType.MEDIUM))
        // 连续两帧 WIDE → 确认切镜头，拆成前后两个候选
        for (t in 4_250L..6_000L step 250L) tracker.sample(t, frame(shot = ShotType.WIDE))
        val evidence = tracker.finalize(6_000L, 6_000L)

        assertEquals(1, evidence.shotSwitches)
        assertEquals(2, evidence.candidates.size)
        assertEquals(0L, evidence.candidates[0].startMs)
        assertEquals(4_000L, evidence.candidates[0].endMs)
        assertEquals(4_250L, evidence.candidates[1].startMs)
        assertEquals(6_000L, evidence.candidates[1].endMs)
    }

    @Test
    fun lastFrameExtendsRunAtMostOneSamplePeriodAndNeverExceedsFileDuration() {
        fun runUntil5s(): RecordingQualityTracker {
            val t = RecordingQualityTracker()
            t.markStart(0L, 0L)
            for (ts in 0L..5_000L step 250L) t.sample(ts, frame())
            return t
        }
        // 停止比最后采样晚 150ms：顺延到实际停止时刻
        val a = runUntil5s().finalize(stopTimeMs = 5_150L, actualDurationMs = 5_150L)
        assertEquals(5_150L, a.candidates.single().endMs)
        // 停止比最后采样晚 900ms：最多顺延一个采样周期 250ms，不把空档算进去
        val b = runUntil5s().finalize(stopTimeMs = 5_900L, actualDurationMs = 5_900L)
        assertEquals(5_250L, b.candidates.single().endMs)
        // 实际文件时长更短：候选不得越界
        val c = runUntil5s().finalize(stopTimeMs = 5_900L, actualDurationMs = 4_900L)
        assertTrue(c.candidates.single().endMs <= 4_900L)
    }

    @Test
    fun onlyFewCandidatesAreKeptByDurationTimesQuality() {
        val tracker = RecordingQualityTracker()
        tracker.markStart(0L, 0L)
        var t = 0L
        val starts = mutableListOf<Long>()
        repeat(5) { idx ->
            starts += t
            // 每段 1.0 秒稳定（5 帧），质量分递增；段间 2 帧抖动隔开
            for (k in 0..4) {
                tracker.sample(t, frame(stability = 80 + idx * 2))
                t += 250L
            }
            repeat(2) {
                tracker.sample(t, shaky())
                t += 250L
            }
        }
        val evidence = tracker.finalize(t, t)

        assertEquals(3, evidence.candidates.size)
        // 质量更高的后 3 段（idx 2/3/4）入选，按起点排序
        assertEquals(listOf(starts[2], starts[3], starts[4]), evidence.candidates.map { it.startMs })
        assertTrue(evidence.candidates.all { it.durationMs == 1_000L })
    }

    @Test
    fun onDemandSamplingPlanKeeps250msAndAdaptsForLongClips() {
        val normal = planOnDemandSampling(6_000L)
        assertEquals(24, normal.timesMs.size)
        assertEquals(250L, normal.stepMs)
        assertEquals(600L, normal.gapThresholdMs)
        assertEquals(0L, normal.timesMs.first())
        assertEquals(5_750L, normal.timesMs.last())
        assertTrue(normal.timesMs.all { it < 6_000L })

        val edge = planOnDemandSampling(400L)
        assertEquals(listOf(0L, 250L), edge.timesMs)
        assertEquals(600L, edge.gapThresholdMs)

        val maxShort = planOnDemandSampling(50_000L)
        assertEquals(200, maxShort.timesMs.size)
        assertEquals(250L, maxShort.stepMs)
        assertEquals(600L, maxShort.gapThresholdMs)

        val long = planOnDemandSampling(120_000L)
        assertEquals(200, long.timesMs.size)
        assertEquals(600L, long.stepMs)
        assertEquals(1_200L, long.gapThresholdMs)
        assertTrue(long.timesMs.all { it < 120_000L })
        assertTrue(long.timesMs.last() >= 120_000L - long.stepMs)

        assertTrue(planOnDemandSampling(0L).timesMs.isEmpty())
        assertEquals(listOf(0L), planOnDemandSampling(250L).timesMs)

        // 历史按需分析使用同一跟踪器：6 秒稳定素材采样计划末帧 5750 + 一个周期 250 = 6000，与文件时长对齐。
        val tracker = RecordingQualityTracker(
            gapThresholdMs = normal.gapThresholdMs,
            samplePeriodMs = normal.stepMs,
            source = StableRangeSource.ON_DEMAND
        )
        tracker.markStart(0L, 0L)
        normal.timesMs.forEach { tracker.sample(it, frame()) }
        val evidence = tracker.finalize(stopTimeMs = 6_000L, actualDurationMs = 6_000L)
        assertEquals(StableRangeSource.ON_DEMAND, evidence.source)
        val c = evidence.candidates.single()
        assertEquals(0L, c.startMs)
        assertEquals(6_000L, c.endMs)
        assertNotNull(evidence.representativeFrameMs)
        assertFalse(evidence.candidates.isEmpty())
    }
}
