package com.cuelens.app.camera

import com.cuelens.app.audioquality.CaptureAudioQualityAssessment
import com.cuelens.app.audioquality.CaptureAudioQualityIssue
import com.cuelens.app.audioquality.CaptureAudioQualityStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R14 停录后回顾决策测试：画面摘要 + P05 收音评估 → 两行短结论与「试听 / 保留 / 重拍」。
 * 重点覆盖：正常不打扰、静音意图 / 刻意静音不被当成问题、削波不被静音掩盖、助手静音后不追问画面。
 */
class TakeReviewAdvisorTest {

    private fun assessment(
        status: CaptureAudioQualityStatus,
        issues: List<CaptureAudioQualityIssue> = emptyList(),
        silenceIntent: Boolean = false,
        detail: String = "可读取 5.0 秒；平均 -30.0 dBFS"
    ) = CaptureAudioQualityAssessment(
        status = status,
        issues = issues,
        track = null,
        metrics = null,
        reviewRanges = emptyList(),
        headline = "结论",
        detail = detail,
        suggestion = "建议",
        silenceIntent = silenceIntent
    )

    private fun live(
        confirmed: Set<CaptureQualityIssue> = emptySet(),
        tips: Map<CaptureQualityIssue, Int> = emptyMap(),
        muted: Boolean = false,
        hiddenKinds: Set<CaptureQualityIssue> = emptySet(),
        sampledFrames: Int = 20
    ) = TakeQualitySummary(
        durationMs = 5_000L,
        sampledFrames = sampledFrames,
        tipCount = tips.values.sum(),
        tipCounts = tips,
        confirmedIssues = confirmed,
        muted = muted,
        hiddenKinds = hiddenKinds,
        deliberateMotionSamples = 0
    )

    @Test
    fun normalTakeDoesNotShowCard() {
        val review = TakeReviewAdvisor.build(
            live = live(),
            audio = assessment(CaptureAudioQualityStatus.OK),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertFalse(review.show)
        assertEquals("画面：未见明显问题", review.visualLine)
        assertEquals("收音：正常", review.audioLine)
        assertFalse(review.audioNeedsAttention)
        assertFalse(review.visualNeedsAttention)
        assertNull(review.audioDetail)
        assertTrue(review.title.contains("5.0 秒"))
    }

    @Test
    fun shortClipAndStillAnalyzingDoNotShowCard() {
        val short = TakeReviewAdvisor.build(
            live = live(),
            audio = assessment(CaptureAudioQualityStatus.SHORT_CLIP),
            durationMs = 600L,
            deliberateSilence = false
        )
        assertFalse(short.show)
        assertEquals("收音：片段较短，未做收音判断", short.audioLine)

        val checking = TakeReviewAdvisor.build(
            live = live(),
            audio = null,
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertFalse(checking.show)
        assertEquals("收音：正在检查…", checking.audioLine)
    }

    @Test
    fun quietAudioReviewShowsAuditionKeepRetakeAndSilenceIntent() {
        val review = TakeReviewAdvisor.build(
            live = live(),
            audio = assessment(CaptureAudioQualityStatus.REVIEW, listOf(CaptureAudioQualityIssue.LOW_LEVEL)),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertTrue(review.show)
        assertEquals("收音：声音偏小，建议试听或靠近说话人重拍", review.audioLine)
        assertTrue(review.audioNeedsAttention)
        assertFalse(review.visualNeedsAttention)
        assertTrue(review.canMarkSilenceIntent)
        assertTrue(review.offersAudition)
        assertTrue(review.offersKeep)
        assertTrue(review.offersRetake)
        assertTrue(review.title.contains("试听 / 保留 / 重拍"))
        assertEquals("可读取 5.0 秒；平均 -30.0 dBFS", review.audioDetail)
    }

    @Test
    fun clippingStaysFlaggedAndCannotBeHiddenBySilenceIntent() {
        val review = TakeReviewAdvisor.build(
            live = live(),
            audio = assessment(
                CaptureAudioQualityStatus.REVIEW,
                listOf(CaptureAudioQualityIssue.LOW_LEVEL, CaptureAudioQualityIssue.NEAR_FULL_SCALE)
            ),
            durationMs = 5_000L,
            deliberateSilence = true
        )
        assertTrue(review.show)
        assertEquals("收音：接近满幅，可能破音，建议重拍", review.audioLine)
        assertTrue(review.audioNeedsAttention)
        assertFalse("存在削波时不允许用静音意图掩盖", review.canMarkSilenceIntent)
        assertTrue(review.deliberateSilence)
    }

    @Test
    fun deliberateSilenceDowngradesNoTrackAndQuietReviewToCreativeChoice() {
        val noTrack = TakeReviewAdvisor.build(
            live = live(),
            audio = assessment(CaptureAudioQualityStatus.NO_TRACK, listOf(CaptureAudioQualityIssue.NO_AUDIO_TRACK)),
            durationMs = 5_000L,
            deliberateSilence = true
        )
        assertFalse("刻意静音录制不应再被当成收音问题打扰", noTrack.show)
        assertEquals("收音：静音录制，已按创作选择保留", noTrack.audioLine)
        assertTrue(noTrack.deliberateSilence)
        assertFalse(noTrack.canMarkSilenceIntent)
        assertNull(noTrack.audioDetail)

        val quiet = TakeReviewAdvisor.build(
            live = live(),
            audio = assessment(CaptureAudioQualityStatus.REVIEW, listOf(CaptureAudioQualityIssue.LONG_SILENCE)),
            durationMs = 5_000L,
            deliberateSilence = true
        )
        assertFalse(quiet.show)
        assertEquals("收音：静音录制，已按创作选择保留", quiet.audioLine)

        // 同素材若并非刻意静音，则正常提示并可一键声明「静音是有意的（空镜）」。
        val notDeliberate = TakeReviewAdvisor.build(
            live = live(),
            audio = assessment(CaptureAudioQualityStatus.REVIEW, listOf(CaptureAudioQualityIssue.LONG_SILENCE)),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertTrue(notDeliberate.show)
        assertEquals("收音：有较长静音，建议试听确认", notDeliberate.audioLine)
        assertTrue(notDeliberate.canMarkSilenceIntent)
    }

    @Test
    fun noTrackWithoutDeliberateSilenceStillAsksForAuditionOrRetake() {
        val review = TakeReviewAdvisor.build(
            live = live(),
            audio = assessment(CaptureAudioQualityStatus.NO_TRACK, listOf(CaptureAudioQualityIssue.NO_AUDIO_TRACK)),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertTrue(review.show)
        assertEquals("收音：未检测到音轨，可试听或重拍", review.audioLine)
        assertTrue(review.canMarkSilenceIntent)
    }

    @Test
    fun silentIntendedAndReadFailedAreReportedHonestly() {
        val silent = TakeReviewAdvisor.build(
            live = live(),
            audio = assessment(
                CaptureAudioQualityStatus.SILENT_INTENDED,
                listOf(CaptureAudioQualityIssue.SILENCE_INTENDED),
                silenceIntent = true
            ),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertTrue(silent.show)
        assertEquals("收音：静音空镜，已按静音意图保留", silent.audioLine)
        assertTrue(silent.deliberateSilence)
        assertFalse(silent.canMarkSilenceIntent)

        val failed = TakeReviewAdvisor.build(
            live = live(),
            audio = assessment(CaptureAudioQualityStatus.READ_FAILED, listOf(CaptureAudioQualityIssue.READ_FAILED)),
            durationMs = 5_000L,
            deliberateSilence = true
        )
        assertTrue("读取失败不因静音意图被掩盖", failed.show)
        assertEquals("收音：读取失败，本次未判断；可试听确认", failed.audioLine)
        assertFalse(failed.canMarkSilenceIntent)
    }

    @Test
    fun liveVisualIssueShowsReviewEvenWhenAudioIsOk() {
        val review = TakeReviewAdvisor.build(
            live = live(
                confirmed = setOf(CaptureQualityIssue.TOO_DARK, CaptureQualityIssue.SHAKY),
                tips = mapOf(CaptureQualityIssue.TOO_DARK to 1)
            ),
            audio = assessment(CaptureAudioQualityStatus.OK),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertTrue(review.show)
        assertTrue(review.visualNeedsAttention)
        assertFalse(review.audioNeedsAttention)
        assertEquals("画面：光线偏暗（提示 1 次）", review.visualLine)
        assertEquals("收音：正常", review.audioLine)
    }

    @Test
    fun confirmedVisualIssueWithoutShownTipStillReportedWithoutCount() {
        val review = TakeReviewAdvisor.build(
            live = live(confirmed = setOf(CaptureQualityIssue.SHAKY), tips = emptyMap()),
            audio = assessment(CaptureAudioQualityStatus.OK),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertTrue(review.show)
        assertEquals("画面：画面抖动", review.visualLine)
    }

    @Test
    fun mutedAssistantDoesNotNagAboutVisualIssues() {
        val review = TakeReviewAdvisor.build(
            live = live(
                confirmed = setOf(CaptureQualityIssue.TOO_DARK),
                tips = mapOf(CaptureQualityIssue.TOO_DARK to 1),
                muted = true
            ),
            audio = assessment(CaptureAudioQualityStatus.OK),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertFalse("用户本次静音 / 隐藏后，画面问题不再追问", review.show)
        assertFalse(review.visualNeedsAttention)
        assertEquals("画面：已按你的选择不再提示", review.visualLine)
    }

    @Test
    fun hiddenSingleKindDoesNotSuppressOtherConfirmedVisualIssue() {
        val review = TakeReviewAdvisor.build(
            live = live(
                confirmed = setOf(CaptureQualityIssue.SHAKY),
                tips = mapOf(CaptureQualityIssue.SHAKY to 1),
                muted = false,
                hiddenKinds = setOf(CaptureQualityIssue.TOO_DARK)
            ),
            audio = assessment(CaptureAudioQualityStatus.OK),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertTrue("隐藏单类后，其他已确认的画面问题仍应在停录回顾中出现", review.show)
        assertTrue(review.visualNeedsAttention)
        assertEquals("画面：画面抖动（提示 1 次）", review.visualLine)
    }

    @Test
    fun mutedAssistantStillShowsAudioIssueBecauseAudioCardIsSeparate() {
        val review = TakeReviewAdvisor.build(
            live = live(confirmed = setOf(CaptureQualityIssue.TOO_DARK), tips = mapOf(CaptureQualityIssue.TOO_DARK to 1), muted = true),
            audio = assessment(CaptureAudioQualityStatus.REVIEW, listOf(CaptureAudioQualityIssue.LOW_LEVEL)),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertTrue(review.show)
        assertTrue(review.audioNeedsAttention)
        assertFalse(review.visualNeedsAttention)
        assertEquals("画面：已按你的选择不再提示", review.visualLine)
        assertEquals("收音：声音偏小，建议试听或靠近说话人重拍", review.audioLine)
    }

    @Test
    fun unknownLiveMetricsStayUnknownAndHardwareAlertsAreNotTakeVisualIssues() {
        val noFrames = TakeReviewAdvisor.build(
            live = live(sampledFrames = 0),
            audio = assessment(CaptureAudioQualityStatus.OK),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertFalse(noFrames.show)
        assertEquals("画面：未采集到足够指标", noFrames.visualLine)

        val noLive = TakeReviewAdvisor.build(
            live = null,
            audio = assessment(CaptureAudioQualityStatus.OK),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertFalse(noLive.show)
        assertEquals("画面：未采集到足够指标", noLive.visualLine)

        val hardwareOnly = TakeReviewAdvisor.build(
            live = live(confirmed = setOf(CaptureQualityIssue.STORAGE_FULL, CaptureQualityIssue.WARM)),
            audio = assessment(CaptureAudioQualityStatus.OK),
            durationMs = 5_000L,
            deliberateSilence = false
        )
        assertFalse("电量 / 存储 / 温控提醒不作为本段画面结论", hardwareOnly.show)
        assertEquals("画面：未见明显问题", hardwareOnly.visualLine)
    }

    @Test
    fun silentCompositeWithoutLiveSummaryIsNotNagged() {
        val review = TakeReviewAdvisor.build(
            live = null,
            audio = assessment(
                CaptureAudioQualityStatus.SILENT_INTENDED,
                listOf(CaptureAudioQualityIssue.SILENCE_INTENDED),
                silenceIntent = true
            ),
            durationMs = 3_000L,
            deliberateSilence = true
        )
        assertFalse("定格 / 延时等静音合成没有实拍画面结论，不再弹卡", review.show)
        assertEquals("收音：静音合成，已按创作选择保留", review.audioLine)
        assertFalse(review.audioNeedsAttention)
    }

    @Test
    fun deliberateSilenceWithVisualIssueStillShowsReview() {
        val review = TakeReviewAdvisor.build(
            live = live(confirmed = setOf(CaptureQualityIssue.TOO_DARK), tips = mapOf(CaptureQualityIssue.TOO_DARK to 1)),
            audio = assessment(CaptureAudioQualityStatus.NO_TRACK, listOf(CaptureAudioQualityIssue.NO_AUDIO_TRACK)),
            durationMs = 5_000L,
            deliberateSilence = true
        )
        assertTrue(review.show)
        assertTrue(review.visualNeedsAttention)
        assertFalse(review.audioNeedsAttention)
        assertEquals("画面：光线偏暗（提示 1 次）", review.visualLine)
        assertEquals("收音：静音录制，已按创作选择保留", review.audioLine)
    }
}
