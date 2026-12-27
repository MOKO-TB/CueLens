package com.cuelens.app

import com.cuelens.app.camera.ManualRangeLock
import com.cuelens.app.camera.MotionIntent
import com.cuelens.app.camera.SpokenSpan
import com.cuelens.app.camera.StableBasis
import com.cuelens.app.camera.StableRangeCandidate
import com.cuelens.app.camera.StableRangeContexts
import com.cuelens.app.camera.StableRangeEvidence
import com.cuelens.app.camera.StableRangeInput
import com.cuelens.app.camera.StableRangeInsufficient
import com.cuelens.app.camera.StableRangeMode
import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.camera.StableRangeSelector
import com.cuelens.app.camera.StableRangeSource
import com.cuelens.app.camera.StableRangeTimeMath
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 任务卡 05 · 推荐区间选择器单测（纯 JVM）：
 * 「晃动 1s / 稳定 4s / 晃动 1s」推荐核心居中 + 留白单列、源毫秒与播放器 / 时间线速度裁剪换算、
 * 完整口述保护（两侧约 0.5s，必要时在有效范围内延伸）、手动高光、手动锁定优先、刻意运镜、证据不足手调回退。
 */
class StableRangeSelectorTest {

    private fun candidate(
        start: Long,
        end: Long,
        quality: Int = 85,
        basis: StableBasis = StableBasis.STEADY,
        motion: MotionIntent = MotionIntent.STATIC,
        validSamples: Int = ((end - start) / 250L).toInt().coerceAtLeast(2)
    ): StableRangeCandidate {
        val steady = if (basis == StableBasis.STEADY) validSamples else 0
        val moving = validSamples - steady
        return StableRangeCandidate(
            startMs = start,
            endMs = end,
            validSamples = validSamples,
            steadySamples = steady,
            motionSamples = moving,
            basis = basis,
            dominantMotion = motion,
            representativeFrameMs = (start + end) / 2L,
            avgSharpness = 80,
            avgExposure = 82,
            avgStability = if (basis == StableBasis.STEADY) 88 else 30,
            qualityScore = quality
        )
    }

    private fun evidence(
        durationMs: Long = 6_000L,
        candidates: List<StableRangeCandidate> = listOf(candidate(1_250L, 5_000L, quality = 90, validSamples = 16)),
        insufficient: StableRangeInsufficient = if (candidates.isEmpty()) StableRangeInsufficient.LOW_QUALITY else StableRangeInsufficient.NONE,
        source: StableRangeSource = StableRangeSource.RECORDING
    ): StableRangeEvidence = StableRangeEvidence(
        durationMs = durationMs,
        activeRecordingMs = durationMs,
        startDelayMs = 0L,
        calibrationScale = 1f,
        sampledFrames = 24,
        validSamples = candidates.sumOf { it.validSamples },
        lowQualitySamples = 0,
        duplicateSamplesIgnored = 0,
        longGapsIgnored = 0,
        shotSwitches = 0,
        pauseCount = 0,
        candidates = candidates,
        representativeFrameMs = candidates.firstOrNull()?.representativeFrameMs,
        insufficient = insufficient,
        source = source,
        capturedAtMs = 1_000L
    )

    private fun clip(
        id: Long = 1L,
        durationMs: Long = 6_000L,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1f,
        userLocked: Boolean = false,
        voiceNote: String = "",
        subtitleDraft: String = "",
        bookmarksJson: String = "",
        audioHighlightsJson: String = ""
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/stable_clip_$id.mp4",
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "selector-test",
        voiceNote = voiceNote,
        subtitleDraft = subtitleDraft,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed,
        userLocked = userLocked,
        bookmarksJson = bookmarksJson,
        audioHighlightsJson = audioHighlightsJson
    )

    @Test
    fun acceptance_shake1sSteady4sShake1s_coreCenteredAndPaddingListedSeparately() {
        val ev = evidence()
        val d = StableRangeSelector.evaluate(StableRangeInput(durationMs = 6_000L), ev)

        assertTrue(d.available)
        val opt = d.selected!!
        assertEquals(1_250L, opt.coreStartMs)
        assertEquals(5_000L, opt.coreEndMs)
        assertTrue("推荐核心中点应位于片段中点附近（允许一个采样周期 250ms）", abs(opt.coreCenterMs - 3_000L) <= 250L)
        assertEquals(3_125L, opt.coreCenterMs)
        // 留白单独列出：核心两侧各约 0.5 秒，夹在 [0, 6000) 内
        assertEquals(500L, opt.padBeforeMs)
        assertEquals(500L, opt.padAfterMs)
        assertEquals(750L, opt.startMs)
        assertEquals(5_500L, opt.endMs)
        assertEquals(4_750L, opt.durationMs)
        assertEquals(4_750L, d.recommendedPlayMs)
        assertEquals(6_000L, d.wholePlayMs)
        assertEquals(1_250L, d.savedPlayMs)
        assertEquals(0L, d.wholeStartMs)
        assertEquals(6_000L, d.wholeEndMs)
        assertFalse(d.manualLockApplied)
        assertFalse(d.evidenceInsufficient)

        val delta = d.deltaLabel(opt)
        assertTrue(delta, delta.contains("整段 6.0 秒") && delta.contains("推荐 4.8 秒") && delta.contains("少"))
        val reasons = opt.reasons.joinToString("\n")
        assertTrue(reasons.contains("稳定核心：源 0:01.3–0:05.0"))
        assertTrue(reasons.contains("两侧留白：前 0.5 秒、后 0.5 秒"))
        assertTrue(reasons.contains("代表帧位置"))
        assertTrue(d.evidenceSummary.contains("有效样本 16 个"))
        assertEquals(16, opt.validSamples)
    }

    @Test
    fun speedAndTrimConversionsMatchQuoteEngineAndTimelineWindowsAndNeverExceedWindow() {
        val trimmed = clip(id = 11L, durationMs = 6_000L, trimStartMs = 1_000L, trimEndMs = 5_000L, speed = 1.5f)
        val quoteWindow = QuotePictureEngine.effectiveWindow(trimmed)!!
        val window = StableRangeTimeMath.effectiveWindow(trimmed.durationMs, trimmed.trimStartMs, trimmed.trimEndMs)
        assertEquals(quoteWindow.startMs, window.startMs)
        assertEquals(quoteWindow.endMs, window.endMs)
        assertEquals(1_000L, window.startMs)
        assertEquals(5_000L, window.endMs)
        assertEquals(
            QuotePictureEngine.playDurationMs(1_000L, 5_000L, 1.5f),
            StableRangeTimeMath.playDurationMs(window.startMs, window.endMs, 1.5f)
        )
        val leader = clip(id = 10L, durationMs = 4_000L)
        val segments = buildTimelineSegmentWindows(listOf(leader, trimmed))
        val seg = segments[1]
        assertEquals(4_000L, seg.globalStartMs)
        assertEquals(4_000L + 2_666L, seg.globalEndMs)
        assertEquals(seg.sourceStartMs, window.startMs)
        assertEquals(seg.sourceEndMs, window.endMs)

        val ev = evidence()
        val record = StableRangeRecord(trimmed.filePath, trimmed.durationMs, ev)
        val d = StableRangeSelector.evaluate(StableRangeContexts.buildInput(trimmed, emptyList(), record), ev)
        val opt = d.selected!!
        // 核心 [1250, 5000] 与有效范围 [1000, 5000) 求交；留白被有效范围夹住：前 250ms、后 0ms
        assertEquals(1_250L, opt.coreStartMs)
        assertEquals(5_000L, opt.coreEndMs)
        assertEquals(1_000L, opt.startMs)
        assertEquals(5_000L, opt.endMs)
        assertEquals(250L, opt.padBeforeMs)
        assertEquals(0L, opt.padAfterMs)
        assertTrue(opt.startMs >= window.startMs && opt.endMs <= window.endMs)
        assertEquals(2_666L, d.recommendedPlayMs)
        assertEquals(2_666L, d.wholePlayMs)
        assertEquals(0L, d.savedPlayMs)

        // 源媒体 ↔ 片段内成片时间 ↔ 时间线全局位置（按速度 1.5× 与裁剪起点换算）
        val (gs, ge) = StableRangeTimeMath.sourceRangeToTimelineRange(1_250L, 5_000L, seg.globalStartMs, window, 1.5f)
        assertEquals(4_000L + 166L, gs) // (1250-1000)/1.5 = 166.67 → 166
        assertEquals(4_000L + 2_666L, ge)
        assertEquals(166L, StableRangeTimeMath.sourceToClipPlayMs(1_250L, window, 1.5f))
        assertEquals(2_666L, StableRangeTimeMath.sourceToClipPlayMs(9_999L, window, 1.5f)) // 越界夹到窗口末尾
        assertEquals(1_249L, StableRangeTimeMath.timelineToSourceMs(gs, 4_000L, window, 1.5f))
        assertEquals(1_000L, StableRangeTimeMath.timelineToSourceMs(-5_000L, 4_000L, window, 1.5f))
        assertEquals(5_000L, StableRangeTimeMath.clipPlayToSourceMs(99_999L, window, 1.5f))
        val (clampStart, clampEnd) = StableRangeTimeMath.clampRange(-999L, 99_999L, window.startMs, window.endMs)!!
        assertEquals(1_000L, clampStart)
        assertEquals(5_000L, clampEnd)

        // 完整源范围 + 2.0× 变速：整段 3.0s → 推荐 2.4s（少 0.6s），推荐区间不得越过完整源 [0, 6000)
        val fast = clip(id = 12L, durationMs = 6_000L, speed = 2.0f)
        val dFast = StableRangeSelector.evaluate(
            StableRangeContexts.buildInput(fast, emptyList(), StableRangeRecord(fast.filePath, fast.durationMs, evidence())),
            evidence()
        )
        val optFast = dFast.selected!!
        assertEquals(750L, optFast.startMs)
        assertEquals(5_500L, optFast.endMs)
        assertEquals(3_000L, dFast.wholePlayMs)
        assertEquals(2_375L, dFast.recommendedPlayMs)
        assertEquals(625L, dFast.savedPlayMs)
        assertTrue(dFast.notes.any { it.contains("变速 2.0×") })
    }

    @Test
    fun completeSpokenSentenceIsPreservedAndAdjacentSentencesExtendWithinValidWindow() {
        val ev = evidence()
        val cues = listOf(
            SpokenSpan(700L, 1_800L, "但我坐的那排"),
            SpokenSpan(3_000L, 4_200L, "窗边挺适合自习"),
            SpokenSpan(5_350L, 5_800L, "没看到插座")
        )
        val d = StableRangeSelector.evaluate(StableRangeInput(durationMs = 6_000L, spokenCues = cues), ev)
        val opt = d.selected!!
        // 默认留白 [750, 5500)：左侧口述 700 起、右侧口述 5800 止，均在有效范围内延伸以保留整句
        assertEquals(700L, opt.startMs)
        assertEquals(5_800L, opt.endMs)
        assertEquals(550L, opt.padBeforeMs)
        assertEquals(800L, opt.padAfterMs)
        assertEquals(3, opt.preservedSpoken.size)
        assertTrue(opt.preservedSpoken.any { it.text == "窗边挺适合自习" })
        val reasons = opt.reasons.joinToString("\n")
        assertTrue(reasons.contains("完整口述已保留"))
        assertTrue(reasons.contains("窗边挺适合自习"))
        assertTrue(reasons.contains("前 0.6 秒、后 0.8 秒"))
        assertTrue(reasons.contains("为保留完整口述在有效范围内延伸"))

        // 口述超出当前有效范围时不能越界，只提示无法完整保留
        val trimmedInput = StableRangeInput(
            durationMs = 6_000L,
            trimStartMs = 1_000L,
            trimEndMs = 5_000L,
            spokenCues = listOf(SpokenSpan(4_500L, 5_500L, "超出有效范围的口述"))
        )
        val dTrim = StableRangeSelector.evaluate(trimmedInput, ev)
        val optTrim = dTrim.selected!!
        assertEquals(5_000L, optTrim.endMs)
        assertTrue(optTrim.endMs <= dTrim.validEndMs)
        assertTrue(optTrim.preservedSpoken.isEmpty())
        assertTrue(optTrim.speechNotes.any { it.contains("超出当前有效范围") })
        assertTrue(optTrim.reasons.joinToString("\n").contains("超出当前有效范围"))
    }

    @Test
    fun manualHighlightPrefersCoveringCandidateAndFallsBackToHighlightAnchoredRange() {
        val c1 = candidate(0L, 2_500L, quality = 95, validSamples = 10)
        val c2 = candidate(3_000L, 4_500L, quality = 80, validSamples = 6)
        val evTwo = evidence(candidates = listOf(c1, c2))

        // 没有手动高光时按时长 × 质量优先 c1
        val plain = StableRangeSelector.evaluate(StableRangeInput(durationMs = 6_000L), evTwo)
        assertEquals(0L, plain.selected!!.coreStartMs)
        assertFalse(plain.selected!!.anchoredByHighlight)

        // 手动高光在 3500ms：只有 c2 的推荐范围覆盖高光点，优先选 c2
        val withHighlight = StableRangeSelector.evaluate(
            StableRangeInput(durationMs = 6_000L, userHighlightsMs = listOf(3_500L)),
            evTwo
        )
        val opt = withHighlight.selected!!
        assertEquals(3_000L, opt.coreStartMs)
        assertEquals(4_500L, opt.coreEndMs)
        assertTrue(opt.anchoredByHighlight)
        assertTrue(opt.reasons.joinToString("\n").contains("覆盖手动高光点：0:03.5"))
        assertTrue(opt.anchoredByHighlight && !opt.lockedByUser)

        // 高光点在 3000ms：c1 留白 [0, 3000) 半开不包含 3000；没有候选覆盖时围绕高光点前后各留约 0.5 秒
        val evOne = evidence(candidates = listOf(c1))
        val uncovered = StableRangeSelector.evaluate(
            StableRangeInput(durationMs = 6_000L, userHighlightsMs = listOf(3_000L)),
            evOne
        )
        val hiOpt = uncovered.selected!!
        assertTrue(hiOpt.highlightOnly)
        assertTrue(hiOpt.anchoredByHighlight)
        assertEquals(2_500L, hiOpt.startMs)
        assertEquals(3_501L, hiOpt.endMs)
        assertTrue(3_000L >= hiOpt.startMs && 3_000L < hiOpt.endMs)
        assertTrue(hiOpt.reasons.joinToString("\n").contains("手动高光点"))

        // 没有采样证据但有手动高光：仍给出可调范围，并如实标注证据不足
        val noEvidence = StableRangeSelector.evaluate(
            StableRangeInput(durationMs = 6_000L, userHighlightsMs = listOf(3_000L)),
            null
        )
        assertTrue(noEvidence.available)
        assertTrue(noEvidence.evidenceInsufficient)
        val hiOnly = noEvidence.selected!!
        assertTrue(hiOnly.highlightOnly)
        assertEquals(2_500L, hiOnly.startMs)
        assertEquals(3_501L, hiOnly.endMs)
        assertTrue(noEvidence.insufficientReason.contains("尚无稳定区间证据"))
        assertTrue(hiOnly.reasons.joinToString("\n").contains("画面采样证据不足"))
    }

    @Test
    fun manualLockTakesPriorityOverHighlightAndSpeechWithoutAutoExtension() {
        val ev = evidence(candidates = listOf(candidate(0L, 2_000L, quality = 90, validSamples = 8)))
        val lock = ManualRangeLock(startMs = 1_500L, endMs = 2_500L, lockedAtMs = 10L)
        val input = StableRangeInput(
            durationMs = 6_000L,
            spokenCues = listOf(SpokenSpan(1_800L, 2_600L, "跨锁定边界的口述")),
            userHighlightsMs = listOf(500L),
            manualLock = lock
        )
        val d = StableRangeSelector.evaluate(input, ev)

        assertTrue(d.available)
        assertTrue(d.manualLockApplied)
        assertEquals(0, d.selectedIndex)
        assertEquals(2, d.options.size) // 手动锁定 + 采样证据候选
        val opt = d.selected!!
        assertTrue(opt.lockedByUser)
        assertEquals(1_500L, opt.startMs)
        assertEquals(2_500L, opt.endMs)
        assertEquals(1_500L, opt.coreStartMs)
        assertEquals(2_000L, opt.coreEndMs)
        assertEquals(0L, opt.padBeforeMs)
        assertEquals(500L, opt.padAfterMs)
        // 手动锁定优先：不会为了口述自动扩展到 2600ms，并明确提示
        assertTrue(opt.speechNotes.any { it.contains("手动锁定优先") && it.contains("被锁定边界截断") })
        val reasons = opt.reasons.joinToString("\n")
        assertTrue(reasons.contains("手动锁定区间优先"))

        // 锁定区间越界时夹到 [0, duration]
        val clamped = StableRangeSelector.evaluate(
            StableRangeInput(durationMs = 6_000L, manualLock = ManualRangeLock(-100L, 99_999L)),
            ev
        ).selected!!
        assertEquals(0L, clamped.startMs)
        assertEquals(6_000L, clamped.endMs)

        // 过短（<0.5s）的锁定被忽略并提示，退回采样证据
        val shortLock = StableRangeSelector.evaluate(
            StableRangeInput(durationMs = 6_000L, manualLock = ManualRangeLock(100L, 300L)),
            ev
        )
        assertFalse(shortLock.manualLockApplied)
        assertEquals(0L, shortLock.selected!!.coreStartMs)
        assertTrue(shortLock.notes.any { it.contains("不兼容") })
    }

    @Test
    fun albumWholeSourceRangeShowsFullDurationDiffAndRecommendationStaysInsideValidWindow() {
        val ev = evidence()
        val clip = clip(id = 21L, durationMs = 6_000L, trimStartMs = 1_000L, trimEndMs = 5_000L, speed = 2.0f)
        val record = StableRangeRecord(clip.filePath, clip.durationMs, ev)

        // 素材详情：整段 = 完整源文件 [0, 6000)，推荐在完整源内计算（不受当前裁剪限制）
        val fullInput = StableRangeContexts.buildInput(clip, emptyList(), record, wholeSource = true, ignoreTrim = true)
        val dFull = StableRangeSelector.evaluate(fullInput, ev)
        val opt = dFull.selected!!
        assertEquals(750L, opt.startMs)
        assertEquals(5_500L, opt.endMs)
        assertEquals(500L, opt.padBeforeMs)
        assertEquals(500L, opt.padAfterMs)
        assertEquals(0L, dFull.wholeStartMs)
        assertEquals(6_000L, dFull.wholeEndMs)
        assertEquals(3_000L, dFull.wholePlayMs)
        assertEquals(2_375L, dFull.recommendedPlayMs)
        assertEquals(625L, dFull.savedPlayMs)

        // 保留当前裁剪窗口（04 候选口径）：推荐仍被限制在有效范围内，不越界；整段可单独指定为完整源
        val keepTrim = StableRangeContexts.buildInput(clip, emptyList(), record, wholeSource = true, ignoreTrim = false)
        val dKeep = StableRangeSelector.evaluate(keepTrim, ev)
        val optKeep = dKeep.selected!!
        assertEquals(1_000L, optKeep.startMs)
        assertEquals(5_000L, optKeep.endMs)
        assertEquals(250L, optKeep.padBeforeMs)
        assertEquals(0L, optKeep.padAfterMs)
        assertEquals(2_000L, dKeep.recommendedPlayMs) // 源 1000–5000（4000ms）÷ 2.0×
        assertEquals(3_000L, dKeep.wholePlayMs) // 整段源 0–6000（6000ms）÷ 2.0×
        assertEquals(1_000L, dKeep.savedPlayMs)
        assertTrue(dKeep.notes.any { it.contains("「整段」按源") && it.contains("当前有效范围") })

        // 片段被手动锁定（时间线锁）：只提示不会自动应用
        val lockedClip = clip.copy(userLocked = true)
        val dLocked = StableRangeSelector.evaluate(StableRangeContexts.buildInput(lockedClip, emptyList(), record), ev)
        assertTrue(dLocked.notes.any { it.contains("片段已手动锁定") && it.contains("不会自动应用") })
    }

    @Test
    fun deliberatePanCandidateIsRecommendedAndInsufficientEvidenceFallsBackToManual() {
        val pan = StableRangeCandidate(
            startMs = 0L,
            endMs = 3_000L,
            validSamples = 13,
            steadySamples = 0,
            motionSamples = 13,
            basis = StableBasis.INTENTIONAL_MOTION,
            dominantMotion = MotionIntent.PAN,
            representativeFrameMs = 1_500L,
            avgSharpness = 82,
            avgExposure = 84,
            avgStability = 30,
            qualityScore = 60
        )
        val panEvidence = evidence(durationMs = 3_000L, candidates = listOf(pan))
        val panDecision = StableRangeSelector.evaluate(StableRangeInput(durationMs = 3_000L), panEvidence)
        val panOpt = panDecision.selected!!
        assertEquals(0L, panOpt.coreStartMs)
        assertEquals(3_000L, panOpt.coreEndMs)
        assertEquals(StableBasis.INTENTIONAL_MOTION, panOpt.basis)
        assertEquals(MotionIntent.PAN, panOpt.dominantMotion)
        val panReasons = panOpt.reasons.joinToString("\n")
        assertTrue(panReasons.contains("刻意运镜（横摇）"))
        assertTrue(panReasons.contains("不因画面移动直接降为废片"))

        // 全晃（证据无候选）：不虚构推荐，提示原因并保留整段 / 手调
        val shakyEvidence = evidence(durationMs = 4_000L, candidates = emptyList(), insufficient = StableRangeInsufficient.LOW_QUALITY)
        val speechClip = clip(id = 31L, durationMs = 4_000L, voiceNote = "我坐的那排没看到插座", subtitleDraft = "我坐的那排没看到插座")
        val shakyInput = StableRangeContexts.buildInput(speechClip, emptyList(), StableRangeRecord(speechClip.filePath, 4_000L, shakyEvidence))
        val shakyDecision = StableRangeSelector.evaluate(shakyInput, shakyEvidence)
        assertFalse(shakyDecision.available)
        assertEquals(-1, shakyDecision.selectedIndex)
        assertNull(shakyDecision.selected)
        assertEquals(0L, shakyDecision.recommendedPlayMs)
        assertEquals(4_000L, shakyDecision.wholePlayMs)
        assertEquals(0L, shakyDecision.wholeStartMs)
        assertEquals(4_000L, shakyDecision.wholeEndMs)
        assertTrue(shakyDecision.insufficientReason.contains("晃动"))
        assertTrue(shakyDecision.notes.any { it.contains("片段级口述") && it.contains("无时间码") })

        // 极短片：报告过短
        val shortEvidence = evidence(durationMs = 400L, candidates = emptyList(), insufficient = StableRangeInsufficient.TOO_SHORT)
        val shortDecision = StableRangeSelector.evaluate(StableRangeInput(durationMs = 400L), shortEvidence)
        assertFalse(shortDecision.available)
        assertTrue(shortDecision.insufficientReason.contains("不足 0.5 秒"))
        assertEquals(0L, shortDecision.wholeStartMs)
        assertEquals(400L, shortDecision.wholeEndMs) // 极短片有效范围夹在真实时长内，不越界

        // 未分析的历史素材（无证据）：同样 available=false 且提示可按需分析 / 手调
        val noEvidence = StableRangeSelector.evaluate(StableRangeInput(durationMs = 5_000L), null)
        assertFalse(noEvidence.available)
        assertTrue(noEvidence.evidenceInsufficient)
        assertTrue(noEvidence.insufficientReason.contains("尚无稳定区间证据"))
        assertTrue(noEvidence.insufficientReason.contains("按需分析"))
    }

    @Test
    fun contextsCalibrateBookmarksAndManualSoundHighlightsIntoSourceMsAndJsonRoundTrips() {
        val scale = 5_900f / 6_000f
        val ev = StableRangeEvidence(
            durationMs = 5_900L,
            activeRecordingMs = 6_000L,
            startDelayMs = 200L,
            calibrationScale = scale,
            sampledFrames = 24,
            validSamples = 16,
            lowQualitySamples = 8,
            duplicateSamplesIgnored = 1,
            longGapsIgnored = 0,
            shotSwitches = 0,
            pauseCount = 0,
            candidates = listOf(candidate(1_250L, 5_000L, quality = 90, validSamples = 16)),
            representativeFrameMs = 3_000L,
            insufficient = StableRangeInsufficient.NONE,
            source = StableRangeSource.RECORDING,
            capturedAtMs = 5L
        )
        val soundJson = JSONObject()
            .put("v", 1)
            .put(
                "events",
                org.json.JSONArray()
                    .put(JSONObject().put("id", "m1").put("type", "OTHER").put("startMs", 3_000L).put("endMs", 3_200L).put("confidence", 1.0).put("source", "MANUAL"))
                    .put(JSONObject().put("id", "a1").put("type", "LAUGHTER").put("startMs", 1_000L).put("endMs", 1_100L).put("confidence", 0.8).put("source", "AUTO"))
            )
            .toString()
        val clip = clip(
            id = 41L,
            durationMs = 5_900L,
            bookmarksJson = "[2000,800]",
            audioHighlightsJson = soundJson
        )
        val cues = listOf(
            SubtitleCueEntity(id = 7L, projectId = 1L, clipId = 41L, startMs = 1_000L, endMs = 2_000L, textZh = "窗边", textEn = "window"),
            SubtitleCueEntity(id = 8L, projectId = 1L, clipId = 99L, startMs = 100L, endMs = 900L, textZh = "别的片段", textEn = ""),
            SubtitleCueEntity(id = 9L, projectId = 1L, clipId = 41L, startMs = 500L, endMs = 800L, textZh = "   ", textEn = "")
        )
        val record = StableRangeRecord(clip.filePath, clip.durationMs, ev, ManualRangeLock(2_000L, 4_000L, 9L))
        val input = StableRangeContexts.buildInput(clip, cues, record)

        // 书签从「点按录制起算」换算到源媒体：先扣 200ms 开始延迟，再 × 5900/6000
        assertEquals(listOf(590L, 1_770L, 3_100L), input.userHighlightsMs) // 800→590, 2000→1770, 手动声音高光中点 3100（自动事件不参与）
        assertEquals(1, input.spokenCues.size)
        assertEquals(7L, input.spokenCues.single().cueId)
        assertEquals("窗边", input.spokenCues.single().text)
        assertFalse(input.clipLevelSpeech)
        assertEquals(2_000L, input.manualLock!!.startMs)
        assertEquals(4_000L, input.manualLock!!.endMs)

        // 片段级口述（无时间码）+ 无字幕：clipLevelSpeech = true
        val clipLevel = StableRangeContexts.buildInput(clip(id = 42L, durationMs = 5_900L, voiceNote = "口述一句"), emptyList(), null)
        assertTrue(clipLevel.clipLevelSpeech)
        assertTrue(clipLevel.spokenCues.isEmpty())

        // 轻量记录 JSON 往返 + 容错
        val decoded = StableRangeRecord.fromJson(record.toJson())!!
        assertEquals(record.filePath, decoded.filePath)
        assertEquals(record.durationMs, decoded.durationMs)
        assertEquals(record.manualLock, decoded.manualLock)
        assertEquals(ev, decoded.evidence)
        assertNull(StableRangeRecord.fromJson(null))
        assertNull(StableRangeRecord.fromJson(JSONObject()))
        assertNull(StableRangeEvidence.fromJson(JSONObject()))
        assertNotNull(StableRangeEvidence.fromJson(ev.toJson()))
    }
}
