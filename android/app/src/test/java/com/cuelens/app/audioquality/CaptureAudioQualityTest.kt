package com.cuelens.app.audioquality

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * P05 收音质量提示 · 纯 JVM 验收测试。
 *
 * 覆盖：
 * - 合成非音乐测试信号（对话式谐波脉冲串 / 低通噪声环境声 / 数字静音 / 硬削波 / 纯音）校准阈值；
 * - 正常对话、环境声、静音、长静音、低电平、短片、削波、截断、无轨、解析失败、取消；
 * - 静音意图（空镜）分别处理、结果卡动作（试听 / 保留 / 重拍 / 跳过 / 按空镜保留）；
 * - 任务生命周期：重复任务取消旧任务、切项目终止旧分析、取消、迟到结果丢弃、片段移除；
 * - 静态护栏：新代码不删片、不增益、不上传、不写数据库、不碰麦克风 / 口令监听；
 * - 耗时与分配测量方法（JVM 分析逻辑，不代表真机）。
 */
class CaptureAudioQualityTest {

    // ------------------------------------------------------------------
    // 1) 合成信号校准：正常对话 / 环境声 / 阈值两侧
    // ------------------------------------------------------------------

    @Test
    fun normalDialogueIsOkAndReportsTrackInfo() {
        val pcm = Signals.speech(durationMs = 12_000, sampleRate = 48_000, channels = 2, rmsDbfs = -18.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2)

        assertEquals(CaptureAudioQualityStatus.OK, result.status)
        assertTrue(result.issues.isEmpty())
        assertTrue(result.reviewRanges.isEmpty())
        assertFalse("正常对话不弹结果卡", result.shouldShowCard)
        assertFalse(result.isFailure)
        assertNotNull(result.track)
        val track = result.track!!
        assertEquals(48_000, track.sampleRateHz)
        assertEquals(2, track.channelCount)
        assertEquals(12_000L, track.readableDurationMs)
        assertEquals(0L, track.sourceDurationMs)
        assertFalse(track.truncated)
        assertEquals("双声道 · 48 kHz · 可读取 12.0 秒", track.summaryText())

        val m = result.metrics!!
        assertEquals(12_000L, m.analyzedDurationMs)
        assertEquals(200, m.windowMs)
        assertEquals(60, m.windowCount)
        assertEquals(1_152_000L, m.totalSampleCount)
        // 目标 RMS -18 dBFS 按发声段校准；含约 1/3 自然停顿与右声道 0.94 系数后，整段平均约 -20 dBFS。
        assertTrue("整段平均 RMS 应在合理范围：${m.meanRmsDbfs}", abs(m.meanRmsDbfs - (-20.0)) < 2.0)
        assertTrue("详情不应出现重复百分号：${result.detail}", result.detail.contains("低电平窗口 0%"))
        assertTrue("峰值不应接近满幅：${m.peakDbfs}", m.peakDbfs < -0.5)
        assertEquals(0.0, m.lowLevelWindowRatio, 1e-9)
        assertEquals(0.0, m.silenceWindowRatio, 1e-9)
        assertEquals(0.0, m.nearFullSampleRatio, 1e-9)
        assertEquals(0L, m.longestSilenceMs)
        assertEquals(0, m.clippedWindowCount)
        assertEquals(0L, m.clippedSampleCount)
    }

    @Test
    fun mono16kNormalDialogueIsOk() {
        val pcm = Signals.speech(durationMs = 6_000, sampleRate = 16_000, channels = 1, rmsDbfs = -20.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 16_000, 1)
        assertEquals(CaptureAudioQualityStatus.OK, result.status)
        val track = result.track!!
        assertEquals(16_000, track.sampleRateHz)
        assertEquals(1, track.channelCount)
        assertEquals(6_000L, track.readableDurationMs)
        assertEquals("单声道 · 16 kHz · 可读取 6.0 秒", track.summaryText())
        assertEquals(30, result.metrics!!.windowCount)
    }

    @Test
    fun ambientNoiseIsOkAtNormalRoomLevel() {
        val pcm = Signals.ambient(durationMs = 10_000, sampleRate = 48_000, channels = 2, rmsDbfs = -34.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2)

        assertEquals(CaptureAudioQualityStatus.OK, result.status)
        assertTrue(result.issues.isEmpty())
        assertFalse(result.shouldShowCard)
        val m = result.metrics!!
        assertTrue(abs(m.meanRmsDbfs - (-34.0)) < 1.5)
        assertTrue("连续环境声不应有长静音：${m.longestSilenceMs}", m.longestSilenceMs < 1_500L)
        assertEquals(0.0, m.nearFullSampleRatio, 1e-9)
    }

    @Test
    fun quietAmbientIsNoticedButNeverTreatedAsFailure() {
        // 安静室内底噪（约 -50 dBFS）只提示「电平偏低」，可当空镜保留，不判拍摄失败。
        val pcm = Signals.ambient(durationMs = 8_000, sampleRate = 48_000, channels = 2, rmsDbfs = -50.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2)

        assertEquals(CaptureAudioQualityStatus.REVIEW, result.status)
        assertEquals(listOf(CaptureAudioQualityIssue.LOW_LEVEL), result.issues)
        assertTrue(result.shouldShowCard)
        assertFalse(result.isFailure)
        assertTrue(result.headline.contains("声音偏小"))
        assertTrue(result.suggestion.contains("空镜"))
        assertTrue(result.suggestion.contains("不会自动删片"))
        val m = result.metrics!!
        assertTrue("低电平窗口占比应很高：${m.lowLevelWindowRatio}", m.lowLevelWindowRatio > 0.9)
        assertTrue(result.reviewRanges.isNotEmpty())
        assertTrue(result.reviewRanges.all { it.issue == CaptureAudioQualityIssue.LOW_LEVEL })
        assertTrue(result.canMarkSilenceIntent)
    }

    @Test
    fun lowLevelThresholdCalibratedBetween40And50Dbfs() {
        val audible = Signals.speech(durationMs = 6_000, rmsDbfs = -40.0)
        val audibleResult = CaptureAudioQualityAnalyzer.evaluateSuccess(audible, 48_000, 2)
        assertEquals(CaptureAudioQualityStatus.OK, audibleResult.status)

        val quiet = Signals.speech(durationMs = 6_000, rmsDbfs = -50.0)
        val quietResult = CaptureAudioQualityAnalyzer.evaluateSuccess(quiet, 48_000, 2)
        assertEquals(CaptureAudioQualityStatus.REVIEW, quietResult.status)
        assertEquals(listOf(CaptureAudioQualityIssue.LOW_LEVEL), quietResult.issues)
        assertTrue(quietResult.metrics!!.lowLevelWindowRatio > 0.9)
    }

    @Test
    fun shortNaturalPausesAreFineButLongSilenceIsFlagged() {
        val natural = Signals.speech(durationMs = 6_000, pauseMs = listOf(2_300 until 3_500))
        val naturalResult = CaptureAudioQualityAnalyzer.evaluateSuccess(natural, 48_000, 2)
        assertEquals("1.2 秒停顿属于自然停顿，不应提示长静音", CaptureAudioQualityStatus.OK, naturalResult.status)
        assertEquals(1_200L, naturalResult.metrics!!.longestSilenceMs)

        val withGap = Signals.speech(durationMs = 10_400, pauseMs = listOf(4_000 until 6_400))
        val gapResult = CaptureAudioQualityAnalyzer.evaluateSuccess(withGap, 48_000, 2)
        assertEquals(CaptureAudioQualityStatus.REVIEW, gapResult.status)
        assertEquals(listOf(CaptureAudioQualityIssue.LONG_SILENCE), gapResult.issues)
        assertEquals(2_400L, gapResult.metrics!!.longestSilenceMs)
        assertEquals(1, gapResult.reviewRanges.size)
        val range = gapResult.reviewRanges.single()
        assertEquals(4_000L, range.startMs)
        assertEquals(6_400L, range.endMs)
        assertEquals(CaptureAudioQualityIssue.LONG_SILENCE, range.issue)
        assertEquals("4.0–6.4 秒：长静音", range.label)
        assertTrue(gapResult.headline.contains("几乎没有声音"))
        assertFalse(gapResult.isFailure)
    }

    // ------------------------------------------------------------------
    // 2) 静音 / 静音意图
    // ------------------------------------------------------------------

    @Test
    fun digitalSilenceIsLongSilenceNoticeNotFailure() {
        val pcm = Signals.silence(durationMs = 8_000, sampleRate = 48_000, channels = 2)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2)

        assertEquals(CaptureAudioQualityStatus.REVIEW, result.status)
        assertEquals(listOf(CaptureAudioQualityIssue.LONG_SILENCE), result.issues)
        assertTrue(result.shouldShowCard)
        assertFalse(result.isFailure)
        assertTrue(result.headline.contains("几乎没有声音"))
        val m = result.metrics!!
        assertEquals(1.0, m.silenceWindowRatio, 1e-9)
        assertEquals(1.0, m.lowLevelWindowRatio, 1e-9)
        assertEquals(8_000L, m.longestSilenceMs)
        assertEquals(-120.0, m.meanRmsDbfs, 1e-9)
        val range = result.reviewRanges.single()
        assertEquals(0L, range.startMs)
        assertEquals(8_000L, range.endMs)
        assertTrue(range.label.contains("几乎全程静音"))
        assertTrue(result.canMarkSilenceIntent)
    }

    @Test
    fun silenceIntentIsHandledSeparatelyFromPlainSilence() {
        val pcm = Signals.silence(durationMs = 8_000, sampleRate = 48_000, channels = 2)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2, silenceIntent = true)

        assertEquals(CaptureAudioQualityStatus.SILENT_INTENDED, result.status)
        assertEquals(listOf(CaptureAudioQualityIssue.SILENCE_INTENDED), result.issues)
        assertTrue(result.silenceIntent)
        assertTrue(result.reviewRanges.isEmpty())
        assertFalse(result.isFailure)
        assertTrue(result.shouldShowCard)
        assertFalse(result.canMarkSilenceIntent)
        assertTrue(result.headline.contains("静音"))
        assertTrue(result.suggestion.contains("原片已保留"))
        assertNotNull("静音意图仍保留音轨/统计记录", result.track)
        assertNotNull(result.metrics)
    }

    @Test
    fun silenceIntentOnNormalSignalStaysOk() {
        val pcm = Signals.speech(durationMs = 6_000, rmsDbfs = -18.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2, silenceIntent = true)
        assertEquals(CaptureAudioQualityStatus.OK, result.status)
        assertTrue(result.issues.isEmpty())
        assertTrue(result.silenceIntent)
        assertFalse(result.shouldShowCard)
    }

    @Test
    fun quietSignalWithSilenceIntentBecomesSilentIntended() {
        val pcm = Signals.ambient(durationMs = 8_000, rmsDbfs = -50.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2, silenceIntent = true)
        assertEquals(CaptureAudioQualityStatus.SILENT_INTENDED, result.status)
        assertEquals(listOf(CaptureAudioQualityIssue.SILENCE_INTENDED), result.issues)
        assertTrue(result.reviewRanges.isEmpty())
        assertNotNull(result.metrics)
    }

    @Test
    fun silenceIntentCannotHideClippingRisk() {
        val pcm = Signals.speech(durationMs = 4_000, rmsDbfs = -18.0, gain = 8.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2, silenceIntent = true)
        assertEquals(CaptureAudioQualityStatus.REVIEW, result.status)
        assertEquals(listOf(CaptureAudioQualityIssue.NEAR_FULL_SCALE), result.issues)
        assertTrue(result.silenceIntent)
        assertTrue(result.reviewRanges.isNotEmpty())
        assertTrue(result.reviewRanges.all { it.issue == CaptureAudioQualityIssue.NEAR_FULL_SCALE })
        assertFalse(result.canMarkSilenceIntent)
    }

    // ------------------------------------------------------------------
    // 3) 短片 / 削波 / 截断 / 音轨边界
    // ------------------------------------------------------------------

    @Test
    fun shortClipIsNotJudgedAndNotShown() {
        val pcm = Signals.speech(durationMs = 400, rmsDbfs = -18.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2)

        assertEquals(CaptureAudioQualityStatus.SHORT_CLIP, result.status)
        assertEquals(listOf(CaptureAudioQualityIssue.SHORT_CLIP), result.issues)
        assertNull(result.metrics)
        assertTrue(result.reviewRanges.isEmpty())
        assertFalse(result.shouldShowCard)
        assertFalse(result.isFailure)
        assertEquals(400L, result.track!!.readableDurationMs)
        assertTrue(result.headline.contains("片段较短"))
    }

    @Test
    fun oneSecondBoundaryAndShortNaturalClip() {
        val justBelow = Signals.speech(durationMs = 999, rmsDbfs = -18.0)
        assertEquals(CaptureAudioQualityStatus.SHORT_CLIP, CaptureAudioQualityAnalyzer.evaluateSuccess(justBelow, 48_000, 2).status)

        val atBoundary = Signals.speech(durationMs = 1_000, rmsDbfs = -18.0)
        val atResult = CaptureAudioQualityAnalyzer.evaluateSuccess(atBoundary, 48_000, 2)
        assertEquals(CaptureAudioQualityStatus.OK, atResult.status)
        assertEquals(5, atResult.metrics!!.windowCount)

        val twoSecondDialogue = Signals.speech(durationMs = 2_000, rmsDbfs = -18.0)
        val twoResult = CaptureAudioQualityAnalyzer.evaluateSuccess(twoSecondDialogue, 48_000, 2)
        assertEquals("2 秒正常对话应判为 OK，不因短而打扰", CaptureAudioQualityStatus.OK, twoResult.status)
    }

    @Test
    fun clippedSpeechIsFlaggedWithReviewRanges() {
        val pcm = Signals.speech(durationMs = 4_000, rmsDbfs = -18.0, gain = 8.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2)

        assertEquals(CaptureAudioQualityStatus.REVIEW, result.status)
        assertTrue(CaptureAudioQualityIssue.NEAR_FULL_SCALE in result.issues)
        assertFalse(result.isFailure)
        assertTrue(result.headline.contains("接近满幅"))
        val m = result.metrics!!
        assertTrue("接近满幅采样占比应超过 0.5%：${m.nearFullSampleRatio}", m.nearFullSampleRatio > 0.005)
        assertTrue("削波窗口应至少 2 个：${m.clippedWindowCount}", m.clippedWindowCount >= 2)
        assertTrue(m.clippedSampleCount > 10_000L)
        assertTrue(result.reviewRanges.isNotEmpty())
        assertTrue(result.reviewRanges.all { it.issue == CaptureAudioQualityIssue.NEAR_FULL_SCALE })
        assertTrue(result.reviewRanges.all { it.label.contains("接近满幅") })
        assertTrue(result.suggestion.contains("重拍"))
        assertTrue(result.suggestion.contains("不会自动删片"))
        assertFalse("削波不能用空镜声明掩盖", result.canMarkSilenceIntent)
    }

    @Test
    fun loudButUnclippedSineDoesNotTriggerClippingNotice() {
        val pcm = Signals.sine(durationMs = 2_000, amplitude = 0.90)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 1)
        assertEquals(CaptureAudioQualityStatus.OK, result.status)
        assertTrue(result.metrics!!.nearFullSampleRatio == 0.0)
        assertEquals(0, result.metrics!!.clippedWindowCount)
    }

    @Test
    fun fullScaleSineTriggersNearFullCalibration() {
        // 满幅纯音的 |s| 约 12.7% 落在 0.98 满幅以上；用于校核「接近满幅」阈值确实在 0.98 满幅附近。
        val pcm = Signals.sine(durationMs = 2_000, amplitude = 1.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 1)
        assertEquals(CaptureAudioQualityStatus.REVIEW, result.status)
        assertEquals(listOf(CaptureAudioQualityIssue.NEAR_FULL_SCALE), result.issues)
        assertEquals(10, result.metrics!!.clippedWindowCount)
    }

    @Test
    fun truncatedPcmRecordsChannelsRateReadableDurationAndCap() {
        val pcm = Signals.speech(durationMs = 30_000, sampleRate = 48_000, channels = 2, rmsDbfs = -18.0)
        val result = CaptureAudioQualityAnalyzer.evaluateSuccess(
            pcm, 48_000, 2, sourceDurationMs = 45_000L, truncated = true
        )
        assertEquals(CaptureAudioQualityStatus.OK, result.status)
        val track = result.track!!
        assertEquals(30_000L, track.readableDurationMs)
        assertEquals(45_000L, track.sourceDurationMs)
        assertTrue(track.truncated)
        val summary = track.summaryText()
        assertTrue(summary.contains("双声道 · 48 kHz · 可读取 30.0 秒"))
        assertTrue(summary.contains("源 45.0 秒"))
        assertTrue(summary.contains("仅分析前 30.0 秒上限"))
        assertEquals(150, result.metrics!!.windowCount)
    }

    @Test
    fun oddTrailingSampleAndEmptyPcmAreHandledSafely() {
        val mono = Signals.speech(durationMs = 2_000, sampleRate = 16_000, channels = 1, rmsDbfs = -20.0)
        // 末尾多 1 个半帧样本：按整帧丢弃，不应越界。
        val withExtra = mono + shortArrayOf(1234)
        val ok = CaptureAudioQualityAnalyzer.evaluateSuccess(withExtra, 16_000, 1)
        assertEquals(CaptureAudioQualityStatus.OK, ok.status)
        assertEquals(2_000L, ok.track!!.readableDurationMs)

        val empty = CaptureAudioQualityAnalyzer.evaluateSuccess(ShortArray(0), 48_000, 2)
        assertEquals(CaptureAudioQualityStatus.READ_FAILED, empty.status)
        assertNotNull(empty.failureReason)
        assertEquals(listOf(CaptureAudioQualityIssue.READ_FAILED), empty.issues)
    }

    // ------------------------------------------------------------------
    // 4) 读取管线：有限长度 / 无轨 / 解析失败 / 取消
    // ------------------------------------------------------------------

    @Test
    fun pipelineReadsBoundedLengthAndMapsSuccess() {
        val pcm = Signals.speech(durationMs = 12_000, rmsDbfs = -18.0)
        val source = FakePcmSource(
            AudioPcmReadResult.Success(
                samples = pcm,
                sampleRateHz = 48_000,
                channelCount = 2,
                sourceDurationMs = 12_000L,
                maxAnalyzedMs = 30_000L,
                truncated = false
            )
        )
        val request = CaptureAudioQualityRequest(projectId = 1L, clipId = 7L, filePath = "/tmp/clip_7.mp4")
        val result = CaptureAudioQualityPipeline.analyze(source, request)
        assertNotNull(result)
        assertEquals(CaptureAudioQualityStatus.OK, result!!.status)
        assertEquals(1, source.calls)
        assertEquals(30_000L, source.lastMaxDurationMs)
        assertEquals("/tmp/clip_7.mp4", source.lastPath)
        assertEquals(12_000L, result.track!!.readableDurationMs)
        assertEquals(2, result.track!!.channelCount)
        assertEquals(48_000, result.track!!.sampleRateHz)
    }

    @Test
    fun pipelineRejectsOrTruncatesWithCap() {
        // 30 秒上限：即使读取器返回更长的 PCM 也只按上限分析？这里验证读取器收到的上限是 30 秒。
        val source = FakePcmSource(
            AudioPcmReadResult.Success(
                samples = Signals.silence(durationMs = 4_000),
                sampleRateHz = 48_000,
                channelCount = 2,
                sourceDurationMs = 4_000L,
                maxAnalyzedMs = 30_000L,
                truncated = false
            )
        )
        val request = CaptureAudioQualityRequest(1L, 2L, "/tmp/a.mp4")
        CaptureAudioQualityPipeline.analyze(source, request, maxAnalyzedMs = 5_000L)
        assertEquals(5_000L, source.lastMaxDurationMs)
    }

    @Test
    fun pipelineNoTrackIsSeparateFromSilenceAndReadFailure() {
        val source = FakePcmSource(AudioPcmReadResult.NoAudioTrack(sourceDurationMs = 9_000L))
        val request = CaptureAudioQualityRequest(1L, 3L, "/tmp/no_track.mp4")
        val result = CaptureAudioQualityPipeline.analyze(source, request)
        assertNotNull(result)
        assertEquals(CaptureAudioQualityStatus.NO_TRACK, result!!.status)
        assertEquals(listOf(CaptureAudioQualityIssue.NO_AUDIO_TRACK), result.issues)
        assertNull(result.track)
        assertNull(result.metrics)
        assertTrue(result.reviewRanges.isEmpty())
        assertTrue(result.shouldShowCard)
        assertTrue(result.headline.contains("未检测到音轨"))
        assertFalse(result.isFailure)
        assertTrue(result.suggestion.contains("试听"))
        assertTrue(result.suggestion.contains("重拍"))
        assertTrue(result.suggestion.contains("不会自动删除"))
        assertTrue(result.canMarkSilenceIntent)

        // 静音意图下的无轨：单独归为静音意图，不按缺音轨提示。
        val intendedRequest = request.copy(silenceIntent = true)
        val intended = CaptureAudioQualityPipeline.analyze(source, intendedRequest)
        assertEquals(CaptureAudioQualityStatus.SILENT_INTENDED, intended!!.status)
        assertEquals(listOf(CaptureAudioQualityIssue.SILENCE_INTENDED), intended.issues)
        assertTrue(intended.silenceIntent)
        assertTrue(intended.headline.contains("静音意图"))
        assertTrue(intended.shouldShowCard)
    }

    @Test
    fun pipelineReadFailureIsReportedSeparatelyAndSilenceIntentDoesNotHideIt() {
        val source = FakePcmSource(AudioPcmReadResult.Failed("容器损坏"))
        val request = CaptureAudioQualityRequest(1L, 4L, "/tmp/broken.mp4")
        val result = CaptureAudioQualityPipeline.analyze(source, request)!!
        assertEquals(CaptureAudioQualityStatus.READ_FAILED, result.status)
        assertEquals(listOf(CaptureAudioQualityIssue.READ_FAILED), result.issues)
        assertEquals("容器损坏", result.failureReason)
        assertNull(result.track)
        assertNull(result.metrics)
        assertTrue(result.reviewRanges.isEmpty())
        assertTrue(result.shouldShowCard)
        assertFalse(result.isFailure)
        assertTrue(result.detail.contains("容器损坏"))
        assertTrue(result.detail.contains("原片已保存且不会被改动"))
        assertTrue(result.suggestion.contains("试听"))
        assertTrue(result.suggestion.contains("重拍"))
        assertFalse(result.canMarkSilenceIntent)

        val intended = CaptureAudioQualityPipeline.analyze(source, request.copy(silenceIntent = true))!!
        assertEquals("解析失败不应被静音意图掩盖", CaptureAudioQualityStatus.READ_FAILED, intended.status)
        assertTrue(intended.silenceIntent)

        // 读取器抛出异常时也归为解析失败，不向上抛出。
        val throwing = CaptureAudioPcmSource { _, _, _ -> throw IllegalStateException("decoder boom") }
        val thrownResult = CaptureAudioQualityPipeline.analyze(throwing, request)!!
        assertEquals(CaptureAudioQualityStatus.READ_FAILED, thrownResult.status)
        assertNotNull(thrownResult.failureReason)
    }

    @Test
    fun pipelineReturnsNullWhenCancelledBeforeDuringOrAfterRead() {
        val request = CaptureAudioQualityRequest(1L, 5L, "/tmp/cancel.mp4")
        val source = FakePcmSource(
            AudioPcmReadResult.Success(
                samples = Signals.speech(durationMs = 2_000),
                sampleRateHz = 48_000,
                channelCount = 2
            )
        )

        // 1) 读取前已取消
        var cancelled = true
        assertNull(CaptureAudioQualityPipeline.analyze(source, request) { cancelled })
        assertEquals(0, source.calls)

        // 2) 读取途中被取消（读取器返回 Cancelled）
        cancelled = false
        val returningCancelled = FakePcmSource(AudioPcmReadResult.Cancelled)
        assertNull(CaptureAudioQualityPipeline.analyze(returningCancelled, request) { cancelled })

        // 3) 读取返回后、分析前被取消（例如切项目）
        var cancelledAfterRead = false
        val cancellingOnRead = FakePcmSource(
            AudioPcmReadResult.Success(
                samples = Signals.speech(durationMs = 2_000),
                sampleRateHz = 48_000,
                channelCount = 2
            ),
            onRead = { _, _ -> cancelledAfterRead = true }
        )
        assertNull(CaptureAudioQualityPipeline.analyze(cancellingOnRead, request) { cancelledAfterRead })
    }

    // ------------------------------------------------------------------
    // 5) 控制器：重复任务 / 切项目 / 取消 / 迟到结果 / 片段移除
    // ------------------------------------------------------------------

    private fun request(
        projectId: Long = 1L,
        clipId: Long = 100L,
        filePath: String = "/tmp/clip_$clipId.mp4",
        silenceIntent: Boolean = false
    ) = CaptureAudioQualityRequest(projectId, clipId, filePath, sourceDurationMs = 6_000L, silenceIntent = silenceIntent)

    private fun okAssessment() = CaptureAudioQualityAnalyzer.evaluateSuccess(
        Signals.speech(durationMs = 2_000), 48_000, 2
    )

    private fun reviewAssessment() = CaptureAudioQualityAnalyzer.evaluateSuccess(
        Signals.silence(durationMs = 4_000), 48_000, 2
    )

    @Test
    fun duplicateTaskCancelsOldAnalysisAndDropsLateResult() {
        val states = ArrayList<CaptureAudioQualityCardState>()
        val controller = CaptureAudioQualityController { states += it }
        var oldCancelled = 0
        var newCancelled = 0

        val firstToken = controller.begin(request(clipId = 100L))
        assertTrue(controller.attachCancel(firstToken) { oldCancelled++ })
        assertTrue(controller.state is CaptureAudioQualityCardState.Analyzing)
        assertFalse(states.any { it is CaptureAudioQualityCardState.Result })

        // 重复提交同一片段 / 新任务：必须终止旧分析
        val secondToken = controller.begin(request(clipId = 100L))
        assertEquals(1, oldCancelled)
        assertEquals(CaptureAudioQualityCancelReason.NEW_TASK, controller.lastCancel!!.reason)
        assertEquals(firstToken, controller.lastCancel!!.token)
        assertTrue(secondToken > firstToken)
        val secondState = controller.state as CaptureAudioQualityCardState.Analyzing
        assertEquals(secondToken, secondState.token)

        assertFalse("旧 token 的迟到结果必须丢弃", controller.complete(firstToken, okAssessment()))
        assertTrue(controller.state is CaptureAudioQualityCardState.Analyzing)

        assertTrue(controller.attachCancel(secondToken) { newCancelled++ })
        assertTrue(controller.complete(secondToken, reviewAssessment()))
        val result = controller.state as CaptureAudioQualityCardState.Result
        assertEquals(secondToken, result.token)
        assertEquals(100L, result.request.clipId)
        assertEquals(CaptureAudioQualityStatus.REVIEW, result.assessment.status)
        assertEquals(0, newCancelled)
        assertTrue(states.first() is CaptureAudioQualityCardState.Analyzing)
        assertEquals(firstToken, (states.first() as CaptureAudioQualityCardState.Analyzing).token)
        assertTrue(states.any { it is CaptureAudioQualityCardState.Analyzing && it.token == firstToken })
        assertTrue(states.any { it is CaptureAudioQualityCardState.Analyzing && it.token == secondToken })
        assertTrue(states.last() is CaptureAudioQualityCardState.Result)
        assertFalse(states.any { it is CaptureAudioQualityCardState.Result && it.token == firstToken })
    }

    @Test
    fun projectSwitchCancelsOldAnalysisAndHidesOtherProjectCard() {
        val controller = CaptureAudioQualityController()
        var cancelled = 0
        val token = controller.begin(request(projectId = 1L, clipId = 11L))
        controller.attachCancel(token) { cancelled++ }

        // 同一项目刷新不取消
        assertFalse(controller.onProjectChanged(1L))
        assertEquals(0, cancelled)
        assertTrue(controller.state is CaptureAudioQualityCardState.Analyzing)

        // 切到项目 2：终止旧分析
        assertTrue(controller.onProjectChanged(2L))
        assertEquals(1, cancelled)
        assertEquals(CaptureAudioQualityCancelReason.PROJECT_SWITCH, controller.lastCancel!!.reason)
        assertEquals(CaptureAudioQualityCardState.Hidden, controller.state)

        // 迟到的旧结果被丢弃
        assertFalse(controller.complete(token, okAssessment()))
        assertEquals(CaptureAudioQualityCardState.Hidden, controller.state)

        // 结果卡属于项目 2 时，切项目 3 收起；回到项目 2 仍显示
        val token2 = controller.begin(request(projectId = 2L, clipId = 22L))
        assertTrue(controller.complete(token2, reviewAssessment()))
        assertTrue(controller.state is CaptureAudioQualityCardState.Result)
        assertFalse(controller.onProjectChanged(2L))
        assertTrue(controller.state is CaptureAudioQualityCardState.Result)
        assertTrue(controller.onProjectChanged(3L))
        assertEquals(CaptureAudioQualityCardState.Hidden, controller.state)
    }

    @Test
    fun explicitCancelStopsAnalysisAndStaleAttachCancelIsImmediate() {
        val controller = CaptureAudioQualityController()
        var cancelled = 0
        val token = controller.begin(request())
        controller.attachCancel(token) { cancelled++ }

        assertTrue(controller.cancel())
        assertEquals(1, cancelled)
        assertEquals(CaptureAudioQualityCancelReason.USER_CANCELLED, controller.lastCancel!!.reason)
        assertEquals(CaptureAudioQualityCardState.Hidden, controller.state)
        assertFalse(controller.complete(token, okAssessment()))
        assertFalse("已经收起后再取消无副作用", controller.cancel())
        assertEquals(1, cancelled)

        // 绑定取消句柄时 token 已过期：立即执行取消，不留下占用解码器的任务
        controller.begin(request(clipId = 101L))
        controller.cancel(CaptureAudioQualityCancelReason.USER_CANCELLED)
        var staleCancelled = 0
        assertFalse(controller.attachCancel(token) { staleCancelled++ })
        assertEquals(1, staleCancelled)
        assertEquals(2, controller.cancelHistory.size)
    }

    @Test
    fun failedBackgroundTaskBecomesReadFailureCard() {
        val controller = CaptureAudioQualityController()
        val token = controller.begin(request(clipId = 33L))
        assertTrue(controller.fail(token, "解码器异常（-10000）"))
        val result = controller.state as CaptureAudioQualityCardState.Result
        assertEquals(CaptureAudioQualityStatus.READ_FAILED, result.assessment.status)
        assertEquals("解码器异常（-10000）", result.assessment.failureReason)
        assertTrue(result.assessment.shouldShowCard)
        assertFalse(controller.complete(token, okAssessment()))
        assertFalse(controller.fail(token, "late"))
    }

    @Test
    fun deletingClipCancelsMatchingAnalysisOnly() {
        val controller = CaptureAudioQualityController()
        var cancelled = 0
        val token = controller.begin(request(clipId = 55L))
        controller.attachCancel(token) { cancelled++ }

        assertFalse(controller.onClipDeleted(56L))
        assertEquals(0, cancelled)
        assertTrue(controller.state is CaptureAudioQualityCardState.Analyzing)

        assertTrue(controller.onClipDeleted(55L))
        assertEquals(1, cancelled)
        assertEquals(CaptureAudioQualityCancelReason.CLIP_DELETED, controller.lastCancel!!.reason)
        assertEquals(CaptureAudioQualityCardState.Hidden, controller.state)

        // 结果卡同样按片段收起
        val token2 = controller.begin(request(clipId = 66L))
        assertTrue(controller.complete(token2, reviewAssessment()))
        assertFalse(controller.onClipDeleted(55L))
        assertTrue(controller.state is CaptureAudioQualityCardState.Result)
        assertTrue(controller.onClipDeleted(66L))
        assertEquals(CaptureAudioQualityCardState.Hidden, controller.state)
    }

    // ------------------------------------------------------------------
    // 6) 结果卡动作：试听 / 保留 / 重拍 / 跳过 / 按空镜保留
    // ------------------------------------------------------------------

    @Test
    fun auditionKeepSkipActionsNeverChangeTheClipData() {
        val controller = CaptureAudioQualityController()
        val req = request(projectId = 7L, clipId = 70L, filePath = "/tmp/keep_me.mp4")
        val token = controller.begin(req)
        controller.complete(token, reviewAssessment())

        // 试听：只返回文件路径，卡片与分析结果不变
        val audition = controller.userAction(CaptureAudioQualityAction.AUDITION, clipId = 70L, projectId = 7L)!!
        assertFalse(audition.closeCard)
        assertEquals("/tmp/keep_me.mp4", audition.auditionFilePath)
        assertFalse(audition.requestCameraForRetake)
        assertTrue(controller.state is CaptureAudioQualityCardState.Result)
        assertFalse(audition.toString().contains("delete"))

        // 保留：收起卡片并提示已保留
        val kept = controller.userAction(CaptureAudioQualityAction.KEEP, clipId = 70L, projectId = 7L)!!
        assertTrue(kept.closeCard)
        assertFalse(kept.requestCameraForRetake)
        assertEquals("已保留原片。", kept.message)
        assertEquals(CaptureAudioQualityCardState.Hidden, controller.state)

        // 跳过：同样只收卡，没有任何副作用
        val token2 = controller.begin(req)
        controller.complete(token2, reviewAssessment())
        val skipped = controller.userAction(CaptureAudioQualityAction.SKIP, clipId = 70L, projectId = 7L)!!
        assertTrue(skipped.closeCard)
        assertFalse(skipped.requestCameraForRetake)
        assertNull(skipped.message)
        assertEquals(CaptureAudioQualityCardState.Hidden, controller.state)

        // 卡片已收起后动作不再生效
        assertNull(controller.userAction(CaptureAudioQualityAction.KEEP, clipId = 70L, projectId = 7L))
    }

    @Test
    fun retakeClosesCardKeepsOriginalAndRequestsCamera() {
        val controller = CaptureAudioQualityController()
        val req = request(projectId = 1L, clipId = 71L, filePath = "/tmp/retake_me.mp4")
        val token = controller.begin(req)
        controller.complete(token, reviewAssessment())

        val outcome = controller.userAction(CaptureAudioQualityAction.RETAKE, clipId = 71L, projectId = 1L)!!
        assertTrue(outcome.closeCard)
        assertTrue(outcome.requestCameraForRetake)
        assertTrue(outcome.message!!.contains("已保留原片"))
        assertTrue(outcome.message!!.contains("不会自动删除"))
        assertEquals(CaptureAudioQualityCardState.Hidden, controller.state)
        assertEquals("/tmp/retake_me.mp4", outcome.request!!.filePath)
        assertNull(controller.userAction(CaptureAudioQualityAction.RETAKE, clipId = 71L, projectId = 1L))
    }

    @Test
    fun staleClipOrProjectActionsAreIgnored() {
        val controller = CaptureAudioQualityController()
        val req = request(projectId = 1L, clipId = 80L)
        val token = controller.begin(req)
        controller.complete(token, reviewAssessment())

        assertNull(controller.userAction(CaptureAudioQualityAction.KEEP, clipId = 81L, projectId = 1L))
        assertNull(controller.userAction(CaptureAudioQualityAction.KEEP, clipId = 80L, projectId = 2L))
        assertTrue(controller.state is CaptureAudioQualityCardState.Result)
        // 仅指定 clipId（projectId 未指定）且匹配时允许执行，避免界面被迫传全量标识。
        assertNotNull(controller.userAction(CaptureAudioQualityAction.KEEP, clipId = 80L))
        assertEquals(CaptureAudioQualityCardState.Hidden, controller.state)
    }

    @Test
    fun markSilenceIntentReinterpretsQuietAndNoTrackWithoutRereading() {
        // 1) 长静音结果 → 用户声明是空镜 → 静音意图，音轨/统计仍记录
        val controller = CaptureAudioQualityController()
        val token = controller.begin(request(clipId = 90L))
        controller.complete(token, reviewAssessment())
        val marked = controller.userAction(CaptureAudioQualityAction.MARK_SILENCE_INTENT, clipId = 90L, projectId = 1L)!!
        assertFalse(marked.closeCard)
        assertTrue(marked.request!!.silenceIntent)
        val state = controller.state as CaptureAudioQualityCardState.Result
        assertEquals(CaptureAudioQualityStatus.SILENT_INTENDED, state.assessment.status)
        assertEquals(listOf(CaptureAudioQualityIssue.SILENCE_INTENDED), state.assessment.issues)
        assertTrue(state.assessment.reviewRanges.isEmpty())
        assertNotNull(state.assessment.metrics)
        assertFalse(state.assessment.canMarkSilenceIntent)

        // 2) 无轨 → 用户声明是无声空镜
        val controller2 = CaptureAudioQualityController()
        val token2 = controller2.begin(request(clipId = 91L))
        controller2.complete(token2, CaptureAudioQualityAnalyzer.evaluateNoTrack(sourceDurationMs = 6_000L))
        val marked2 = controller2.userAction(CaptureAudioQualityAction.MARK_SILENCE_INTENT, clipId = 91L, projectId = 1L)!!
        assertEquals(CaptureAudioQualityStatus.SILENT_INTENDED, (controller2.state as CaptureAudioQualityCardState.Result).assessment.status)
        assertTrue(marked2.message!!.contains("静音"))
        assertTrue(marked2.request!!.silenceIntent)

        // 3) 削波 / 解析失败不允许用空镜声明掩盖
        val controller3 = CaptureAudioQualityController()
        val token3 = controller3.begin(request(clipId = 92L))
        controller3.complete(token3, CaptureAudioQualityAnalyzer.evaluateSuccess(Signals.speech(4_000, gain = 8.0), 48_000, 2))
        assertNull(controller3.userAction(CaptureAudioQualityAction.MARK_SILENCE_INTENT, clipId = 92L, projectId = 1L))

        val controller4 = CaptureAudioQualityController()
        val token4 = controller4.begin(request(clipId = 93L))
        controller4.complete(token4, CaptureAudioQualityAnalyzer.evaluateReadFailure("容器损坏"))
        assertNull(controller4.userAction(CaptureAudioQualityAction.MARK_SILENCE_INTENT, clipId = 93L, projectId = 1L))
    }

    @Test
    fun silenceIntentHintOnlyMatchesExplicitWording() {
        assertTrue(CaptureAudioQualitySignals.hasSilenceIntentHint("窗边空镜 3 秒"))
        assertTrue(CaptureAudioQualitySignals.hasSilenceIntentHint("门口 [打标·转场] 不要声音"))
        assertTrue(CaptureAudioQualitySignals.hasSilenceIntentHint("无声素材"))
        assertFalse(CaptureAudioQualitySignals.hasSilenceIntentHint(""))
        assertFalse(CaptureAudioQualitySignals.hasSilenceIntentHint("店里很安静，和朋友聊天"))
        assertFalse(CaptureAudioQualitySignals.hasSilenceIntentHint("正常对话"))
    }

    // ------------------------------------------------------------------
    // 7) 静态护栏与测量
    // ------------------------------------------------------------------

    @Test
    fun featureSourcesNeverDeleteGainUploadOrTouchMicrophone() {
        val pure = listOf(
            "audioquality/CaptureAudioQualityModels.kt",
            "audioquality/CaptureAudioQualityAnalyzer.kt",
            "audioquality/CaptureAudioQualityPcm.kt",
            "audioquality/CaptureAudioQualitySession.kt"
        )
        pure.forEach { rel ->
            val text = mainSource(rel)
            forbiddenTokens("纯逻辑 $rel", text, listOf(
                "java.io.File", "FileOutputStream", "delete(", "File.delete",
                "http://", "https://", "HttpURLConnection", "java.net", "Socket(",
                "MediaRecorder", "AudioRecord", "MediaPlayer", "setVolume", "AudioGainProcessor",
                "CueDatabase", "SharedPreferences", "repository.", "upload("
            ))
        }
        val reader = mainSource("audioquality/AndroidCaptureAudioPcmReader.kt")
        forbiddenTokens("读取器", reader, listOf(
            "FileOutputStream", "delete(", "deleteRecursively", "renameTo", "MediaRecorder", "AudioRecord",
            "http://", "https://", "HttpURLConnection", "java.net", "Socket(", "upload(",
            "CueDatabase", "SharedPreferences"
        ))
        val vm = mainSource("ui/MainViewModelCaptureAudioQuality.kt")
        forbiddenTokens("ViewModel 接线", vm, listOf(
            "repository.", "CueDatabase", "deleteClip(", "delete(", "File.delete", "FileOutputStream",
            "MediaRecorder", "AudioRecord", "AudioGainProcessor", "setVolume", "setDataSource",
            "http://", "https://", "HttpURLConnection", "java.net", "Socket(", "upload(", "voiceCommandListener"
        ))
        val card = mainSource("ui/components/CaptureAudioQualityCard.kt")
        forbiddenTokens("结果卡", card, listOf(
            "delete(", "File.delete", "FileOutputStream", "MediaRecorder", "AudioRecord",
            "AudioGainProcessor", "setVolume(", "http://", "https://", "HttpURLConnection", "java.net", "Socket(", "upload(",
            "CueDatabase", "repository."
        ))

        // 接线位置：录制完成回调在入库成功且非重复之后再启动分析；切项目 / 删除片段 / onCleared 均有终止钩子。
        val mainVm = mainSource("ui/MainViewModel.kt")
        assertTrue(mainVm.contains("enqueueCaptureAudioQualityCheck(projectId, outcome.clipId, filePath, durationMs, voiceNote)"))
        assertTrue(mainVm.contains("onCaptureAudioQualityProjectChanged(projectId)"))
        assertTrue(mainVm.contains("onCaptureAudioQualityProjectChanged(newId)"))
        assertTrue(mainVm.contains("onCaptureAudioQualityClipDeleted(clipId)"))
        assertTrue(mainVm.contains("cancelCaptureAudioQualityOnCleared()"))
        // 发布版本随 P08 候选集成统一升为 30 / 0.22.0（原 P05 分支为 29 / 0.21.1）；
        // P08-r2 集成（FIX1 + FIX2）统一升为 31 / 0.22.1；R 系列集成（R11–R15 + R17 + R18 + R19）统一升为 32 / 0.23.0；
        // Room 版本与工程格式不变
        val gradle = moduleFile("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(gradle.contains("versionCode = 32"))
        assertTrue(gradle.contains("versionName = \"0.23.0\""))
        assertFalse(gradle.contains("versionCode = 31"))
        assertFalse(gradle.contains("versionCode = 30"))
        assertFalse(gradle.contains("versionCode = 29"))
        assertFalse(gradle.contains("versionName = \"0.22.1\""))
        assertFalse(gradle.contains("versionName = \"0.22.0\""))
        assertFalse(gradle.contains("versionName = \"0.21.1\""))
        val schema = moduleFile("schemas/com.cuelens.app.data.CueDatabase/19.json").readText(Charsets.UTF_8)
        assertTrue(schema.contains("\"version\": 19"))
    }

    @Test
    fun analyzerPerformanceAndAllocationMeasurementOnJvm() {
        // 测量方法（仅 JVM 分析逻辑，不代表真机性能）：
        // - 输入：30 秒 / 48 kHz / 双声道 16-bit 交错 PCM（5.76 MB），在计时前预分配；
        // - 预热 3 次后测 5 次，取中位数；
        // - 耗时：System.nanoTime()；
        // - 分配：JBR 21 支持 com.sun.management.ThreadMXBean.getThreadAllocatedBytes，统计单次 analyze 的线程累计分配字节数。
        // 说明：分析器输出只保留窗口聚合（150 个窗口统计）与短字符串，不保留 PCM 副本。
        val pcm = Signals.ambient(durationMs = 30_000, sampleRate = 48_000, channels = 2, rmsDbfs = -34.0)
        repeat(3) { CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2) }

        // 反射访问 JBR 的 com.sun.management.ThreadMXBean（单测编译 classpath 为 android.jar，不能直接 import）。
        val allocationSupported = threadAllocatedBytes() >= 0L

        val timingsNs = ArrayList<Long>(5)
        val allocations = ArrayList<Long>(5)
        var lastResult: CaptureAudioQualityAssessment? = null
        repeat(5) {
            val beforeAlloc = if (allocationSupported) threadAllocatedBytes() else -1L
            val t0 = System.nanoTime()
            lastResult = CaptureAudioQualityAnalyzer.evaluateSuccess(pcm, 48_000, 2)
            timingsNs += System.nanoTime() - t0
            val afterAlloc = if (allocationSupported) threadAllocatedBytes() else -1L
            if (beforeAlloc >= 0L && afterAlloc >= beforeAlloc) allocations += afterAlloc - beforeAlloc
        }
        val result = lastResult!!
        assertEquals(CaptureAudioQualityStatus.OK, result.status)
        assertEquals(150, result.metrics!!.windowCount)
        assertEquals(30_000L, result.track!!.readableDurationMs)

        val sortedNs = timingsNs.sorted()
        val medianMs = sortedNs[sortedNs.size / 2] / 1_000_000.0
        val medianAllocBytes = if (allocations.isNotEmpty()) allocations.sorted()[allocations.size / 2] else -1L
        val inputBytes = pcm.size.toLong() * 2L
        val line = "P05_MEASURE jvm_analyzer " +
            "input=${inputBytes}B inputSeconds=30 rate=48000 channels=2 " +
            "runs=${timingsNs.size} medianMs=${String.format(java.util.Locale.US, "%.3f", medianMs)} " +
            "minMs=${String.format(java.util.Locale.US, "%.3f", sortedNs.first() / 1_000_000.0)} " +
            "maxMs=${String.format(java.util.Locale.US, "%.3f", sortedNs.last() / 1_000_000.0)} " +
            "allocationSupported=$allocationSupported medianAllocatedBytes=$medianAllocBytes"
        println(line)

        // 护栏：分析器单次分配不应接近输入 PCM 体积（只保留汇总），避免内存风险。
        if (medianAllocBytes > 0L) {
            assertTrue(
                "单次分析分配 $medianAllocBytes 字节不应超过输入 PCM 的 1/2（$inputBytes）",
                medianAllocBytes < inputBytes / 2
            )
        }
    }

    // ------------------------------------------------------------------
    // 测试工具
    // ------------------------------------------------------------------

    private class FakePcmSource(
        private val result: AudioPcmReadResult,
        private val onRead: ((String, Long) -> Unit)? = null
    ) : CaptureAudioPcmSource {
        var calls = 0
        var lastMaxDurationMs = -1L
        var lastPath = ""
        override fun readBounded(filePath: String, maxDurationMs: Long, isCancelled: () -> Boolean): AudioPcmReadResult {
            calls++
            lastPath = filePath
            lastMaxDurationMs = maxDurationMs
            onRead?.invoke(filePath, maxDurationMs)
            return if (isCancelled()) AudioPcmReadResult.Cancelled else result
        }
    }

    /** 返回当前线程累计分配字节数；不支持时返回 -1（反射调用，避免编译期依赖 JDK 管理接口）。 */
    private fun threadAllocatedBytes(): Long {
        return runCatching {
            val factory = Class.forName("java.lang.management.ManagementFactory")
            val bean = factory.getMethod("getThreadMXBean").invoke(null) ?: return -1L
            val sunBean = Class.forName("com.sun.management.ThreadMXBean")
            if (!sunBean.isInstance(bean)) return -1L
            val supported = sunBean.getMethod("isThreadAllocatedMemorySupported").invoke(bean) as? Boolean ?: false
            if (!supported) return -1L
            runCatching { sunBean.getMethod("setThreadAllocatedMemoryEnabled", Boolean::class.javaPrimitiveType).invoke(bean, true) }
            val id = Thread.currentThread().id
            (sunBean.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType).invoke(bean, id) as? Long) ?: -1L
        }.getOrDefault(-1L)
    }

    private fun forbiddenTokens(label: String, text: String, tokens: List<String>) {
        tokens.forEach { token ->
            assertFalse("$label 不应包含 $token", text.contains(token))
        }
    }

    private fun mainSource(relative: String): String = sourceFile("src/main/java/com/cuelens/app/$relative").readText(Charsets.UTF_8)

    private fun moduleFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("android/app/$relative")
        )
        candidates.firstOrNull { it.isFile }?.let { return it }
        return generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "android/app/$relative") }
            .firstOrNull { it.isFile }
            ?: error("找不到模块文件：$relative")
    }

    private fun sourceFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("android/app/$relative")
        )
        candidates.firstOrNull { it.isFile }?.let { return it }
        return generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "android/app/$relative") }
            .firstOrNull { it.isFile }
            ?: error("找不到源码文件：$relative")
    }

    /**
     * 本地合成的非音乐测试信号（固定种子，不依赖随机数实现）：
     * - speech：谐波脉冲串 + 带通噪声 + 音节包络，可按目标 RMS / 增益 / 静音段生成；
     * - ambient：低通噪声 + 缓慢幅度起伏；
     * - silence：数字零；
     * - sine：纯音，用于校核接近满幅阈值。
     */
    private object Signals {
        private class Lcg(seed: Long) {
            private var state = seed
            fun nextFloat(): Float {
                state = state * 6_364_136_223_846_793_005L + 1_442_695_040_888_963_407L
                return (((state ushr 40) and 0xFFFFFFL).toFloat() / 8_388_608.0f) - 1.0f
            }
        }

        fun speech(
            durationMs: Int,
            sampleRate: Int = 48_000,
            channels: Int = 2,
            rmsDbfs: Double = -18.0,
            gain: Double = 1.0,
            pauseMs: List<IntRange> = emptyList()
        ): ShortArray {
            val totalFrames = durationMs * sampleRate / 1000
            val mono = DoubleArray(totalFrames)
            val lcg = Lcg(0x51A7E5L)
            val syllablePeriodSec = 0.30
            val duty = 0.66
            val fadeSec = 0.012
            var phase = 0.0
            var filteredNoise = 0.0
            for (i in 0 until totalFrames) {
                val ms = i * 1000 / sampleRate
                if (pauseMs.any { ms in it }) {
                    mono[i] = 0.0
                    continue
                }
                val t = i.toDouble() / sampleRate
                val cyc = (t / syllablePeriodSec) - floor(t / syllablePeriodSec)
                val env = when {
                    cyc < fadeSec / syllablePeriodSec -> 0.5 - 0.5 * cos(PI * cyc / (fadeSec / syllablePeriodSec))
                    cyc < duty - fadeSec / syllablePeriodSec -> 1.0
                    cyc < duty -> 0.5 - 0.5 * cos(PI * (duty - cyc) / (fadeSec / syllablePeriodSec))
                    else -> 0.0
                }
                if (env <= 0.0) {
                    mono[i] = 0.0
                    continue
                }
                val f0 = 135.0 + 18.0 * sin(2.0 * PI * 0.6 * t)
                phase += 2.0 * PI * f0 / sampleRate
                var voice = 0.0
                var amp = 1.0
                for (h in 1..6) {
                    voice += amp * sin(h * phase + 0.35 * h)
                    amp *= 0.62
                }
                filteredNoise = 0.985 * filteredNoise + 0.06 * lcg.nextFloat()
                mono[i] = env * (voice + 0.35 * filteredNoise)
            }
            var sumSq = 0.0
            var active = 0
            for (i in 0 until totalFrames) {
                if (mono[i] != 0.0) {
                    sumSq += mono[i] * mono[i]
                    active++
                }
            }
            val currentRms = sqrt(sumSq / max(1, active)).coerceAtLeast(1e-9)
            val targetRms = 10.0.pow(rmsDbfs / 20.0)
            val scale = targetRms / currentRms * gain
            return toInterleaved(mono, channels, scale)
        }

        fun ambient(
            durationMs: Int,
            sampleRate: Int = 48_000,
            channels: Int = 2,
            rmsDbfs: Double = -34.0
        ): ShortArray {
            val totalFrames = durationMs * sampleRate / 1000
            val mono = DoubleArray(totalFrames)
            val lcg = Lcg(0xA11B1EL)
            var lp1 = 0.0
            var lp2 = 0.0
            var sumSq = 0.0
            for (i in 0 until totalFrames) {
                val white = lcg.nextFloat()
                lp1 = 0.992 * lp1 + 0.08 * white
                lp2 = 0.95 * lp2 + 0.15 * lp1
                val t = i.toDouble() / sampleRate
                val mod = 1.0 + 0.12 * sin(2.0 * PI * 0.23 * t)
                val value = lp2 * mod
                mono[i] = value
                sumSq += value * value
            }
            val currentRms = sqrt(sumSq / max(1, totalFrames)).coerceAtLeast(1e-9)
            val targetRms = 10.0.pow(rmsDbfs / 20.0)
            return toInterleaved(mono, channels, targetRms / currentRms)
        }

        fun silence(durationMs: Int, sampleRate: Int = 48_000, channels: Int = 2): ShortArray =
            ShortArray(durationMs * sampleRate / 1000 * channels)

        fun sine(durationMs: Int, sampleRate: Int = 48_000, amplitude: Double, freqHz: Double = 440.0): ShortArray {
            val frames = durationMs * sampleRate / 1000
            return ShortArray(frames) { i ->
                (amplitude * sin(2.0 * PI * freqHz * i / sampleRate) * 32767.0)
                    .roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }

        private fun toInterleaved(mono: DoubleArray, channels: Int, scale: Double): ShortArray {
            val safeChannels = channels.coerceAtLeast(1)
            val out = ShortArray(mono.size * safeChannels)
            for (i in mono.indices) {
                val v = mono[i] * scale * 32768.0
                val clamped = v.coerceIn(-32768.0, 32767.0)
                val left = clamped.roundToInt().coerceIn(-32768, 32767)
                for (ch in 0 until safeChannels) {
                    val sample = if (ch == 0) left else (left * 0.94).roundToInt().coerceIn(-32768, 32767)
                    out[i * safeChannels + ch] = sample.toShort()
                }
            }
            return out
        }
    }
}
