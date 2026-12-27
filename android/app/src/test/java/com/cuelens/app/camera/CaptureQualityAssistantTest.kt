package com.cuelens.app.camera

import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R14 现场拍摄质量助手 · 合成指标序列测试。
 *
 * 覆盖：曝光阈值边缘、快速抖动 / 临界抖动、最短展示与清除保持、冷却 / 次数上限 / 恢复、
 * 优先级与抢占、刻意运镜抑制、未知（低置信度 / 无信号 / 暂停 / 无权限 / 断档）、
 * 本次静音 / 隐藏、开录带入 / 暂停恢复 / 镜头切换 / 旋转不改状态、停录摘要、
 * 以及同一合成素材下「旧逐帧建议」与「新助手」的提示次数对比。
 */
class CaptureQualityAssistantTest {

    private fun obs(
        t: Long,
        exposure: ExposureCondition? = ExposureCondition.BALANCED,
        stability: Int? = 80,
        sharpness: Int? = 70,
        deliberate: Boolean = false,
        hardware: CaptureQualityIssue? = null,
        reliable: Boolean = true,
        confidence: Float? = 1f
    ) = CaptureQualityObservation(
        timeMs = t,
        exposure = exposure,
        stabilityScore = stability,
        sharpnessScore = sharpness,
        deliberateMotion = deliberate,
        hardwareIssue = hardware,
        reliable = reliable,
        confidence = confidence
    )

    private fun dark(t: Long) = obs(t, exposure = ExposureCondition.TOO_DARK)
    private fun balanced(t: Long) = obs(t, exposure = ExposureCondition.BALANCED)
    private fun shaky(t: Long) = obs(t, exposure = ExposureCondition.BALANCED, stability = 30, sharpness = 70)

    private fun CaptureQualityAssistant.feed(
        fromMs: Long,
        toMsExclusive: Long,
        stepMs: Long = 250L,
        factory: (Long) -> CaptureQualityObservation
    ): CaptureQualityAssistantState {
        var last = snapshot()
        var t = fromMs
        while (t < toMsExclusive) {
            last = observe(factory(t))
            t += stepMs
        }
        return last
    }

    // ------------------------------------------------------------------
    // 曝光阈值边缘（合成直方图 → ExposureMonitorEngine.classifyCondition）
    // ------------------------------------------------------------------

    private fun hist20(shadow: Float, highlight: Float, mid: Float): List<Float> {
        val bins = MutableList(20) { 0f }
        bins[0] = shadow
        bins[19] = highlight
        bins[10] = mid
        return bins
    }

    private fun hist40(vararg pairs: Pair<Int, Float>): List<Float> {
        val bins = MutableList(40) { 0f }
        pairs.forEach { (index, weight) -> bins[index] = weight }
        return bins
    }

    @Test
    fun exposureThresholdEdges_classifyCondition() {
        // 逆光：暗部 22% 且高光 12% 为闭区间边界。
        assertEquals(
            ExposureCondition.BACKLIT,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist20(0.22f, 0.12f, 0.66f)))
        )
        assertEquals(
            ExposureCondition.BALANCED,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist20(0.219f, 0.12f, 0.661f)))
        )
        // 只有高光没有暗部时不算逆光（不是同时偏高）。
        assertEquals(
            ExposureCondition.BALANCED,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist20(0.10f, 0.12f, 0.78f)))
        )
        // 暗部 30% 边界（平均亮度 > 32% 时仍判偏暗）。
        assertEquals(
            ExposureCondition.TOO_DARK,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist20(0.30f, 0.05f, 0.65f)))
        )
        assertEquals(
            ExposureCondition.BALANCED,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist20(0.299f, 0.05f, 0.651f)))
        )
        // 高光 16% 边界。
        assertEquals(
            ExposureCondition.OVEREXPOSED,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist20(0.05f, 0.16f, 0.79f)))
        )
        assertEquals(
            ExposureCondition.BALANCED,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist20(0.05f, 0.159f, 0.791f)))
        )
        // 平均亮度 32% 边界（无暗部 / 高光样本）。
        // 40 bin 下 bin12 中心 0.3125、bin13 中心 0.3375：0.7/0.3 → 均值恰为 0.32；0.69/0.31 → 0.32025。
        assertEquals(
            ExposureCondition.TOO_DARK,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist40(12 to 0.7f, 13 to 0.3f)))
        )
        assertEquals(
            ExposureCondition.BALANCED,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist40(12 to 0.69f, 13 to 0.31f)))
        )
        // 平均亮度 80% 边界（无高光 >90% 样本时仍判过曝）。
        // 40 bin 下 bin31 中心 0.7875、bin32 中心 0.8125：0.4/0.6 → 0.8025；0.5/0.5 → 恰为 0.80；0.55/0.45 → 0.79875。
        assertEquals(
            ExposureCondition.OVEREXPOSED,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist40(31 to 0.4f, 32 to 0.6f)))
        )
        assertEquals(
            ExposureCondition.OVEREXPOSED,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist40(31 to 0.5f, 32 to 0.5f)))
        )
        assertEquals(
            ExposureCondition.BALANCED,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(hist40(31 to 0.55f, 32 to 0.45f)))
        )
        // 无信号 / 全零直方图保持未知，不当作正常。
        assertEquals(
            ExposureCondition.UNKNOWN,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(emptyList()))
        )
        assertEquals(
            ExposureCondition.UNKNOWN,
            ExposureMonitorEngine.classifyCondition(ExposureMonitorEngine.analyzeHistogram(List(16) { 0f }))
        )
        assertFalse(ExposureMonitorEngine.analyzeHistogram(emptyList()).hasSignal)
        assertTrue(ExposureMonitorEngine.analyzeHistogram(hist20(0.1f, 0.1f, 0.8f)).hasSignal)
    }

    @Test
    fun stabilityAndSharpnessThresholdEdges() {
        // 稳定性 42 / 清晰度 38 与既有跟踪器阈值一致：低于阈值才提示。
        val engine = CaptureQualityAssistant()
        var state = engine.feed(0L, 2_000L) { t -> obs(t, stability = 42, sharpness = 38) }
        assertNull("稳定性 42、清晰度 38 位于阈值上沿，不应提示", state.tip)

        state = engine.feed(2_000L, 4_000L) { t -> obs(t, stability = 41, sharpness = 38) }
        assertEquals(CaptureQualityIssue.SHAKY, state.tip?.issue)

        val sharpEngine = CaptureQualityAssistant()
        state = sharpEngine.feed(0L, 1_000L) { t -> obs(t, stability = 80, sharpness = 37) }
        assertEquals(CaptureQualityIssue.BLURRY, state.tip?.issue)
        assertEquals("画面偏糊，擦擦镜头或点按对焦", state.tip?.text)
    }

    // ------------------------------------------------------------------
    // 防抖 / 最短展示 / 清除保持 / 恢复
    // ------------------------------------------------------------------

    @Test
    fun sustainedIssueShowsOnceAfterSustainAndHidesAfterMinDisplayAndClearHold() {
        val engine = CaptureQualityAssistant()
        // 0,250,500ms：连续出现但未满 750ms，不提示。
        assertNull(engine.feed(0L, 750L, factory = ::dark).tip)
        // 750ms：恰好满 750ms，显示最重要的一条。
        val shown = engine.observe(dark(750L))
        assertEquals(CaptureQualityStatus.TIP, shown.status)
        assertEquals(CaptureQualityIssue.TOO_DARK, shown.tip?.issue)
        assertEquals("光线偏暗，试试靠近窗边", shown.tip?.text)
        assertEquals(750L, shown.tip?.shownAtMs)
        assertFalse(shown.tip?.isRepeat == true)

        // 750..3500ms：问题消失，但最短展示 3000ms 未到，保持显示。
        var state = engine.feed(1_000L, 3_500L, factory = ::balanced)
        assertNotNull("最短展示期内不应收起", state.tip)
        // 3750ms：已展示 3000ms 且连续消失 750ms（清除保持），收起。
        state = engine.observe(balanced(3_750L))
        assertNull(state.tip)
        assertEquals(CaptureQualityStatus.OK, state.status)
    }

    @Test
    fun clearHoldPreventsFlickerWhenConditionBlinksOnce() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertNotNull(engine.snapshot().tip)

        // 单帧恢复正常又变暗：清除保持 750ms 内不收起，也不重新弹出。
        var state = engine.observe(balanced(1_000L))
        assertNotNull(state.tip)
        state = engine.feed(1_250L, 6_000L, factory = ::dark)
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)
        assertEquals(750L, state.tip?.shownAtMs)
        assertEquals(1, state.tip?.repeatIndex)
    }

    @Test
    fun rapidJitterNeverShowsTip() {
        val engine = CaptureQualityAssistant()
        // 每 250ms 在偏暗 / 正常之间抖动 10 秒：连续为真从未达到 750ms。
        val state = engine.feed(0L, 10_000L) { t -> if (((t / 250L) % 2L) == 0L) dark(t) else balanced(t) }
        assertNull("快速明暗抖动不应产生提示", state.tip)

        // 稳定性在阈值 41/43 之间抖动同样不应提示。
        val jitter = CaptureQualityAssistant()
        val s2 = jitter.feed(0L, 10_000L) { t ->
            obs(t, stability = if (((t / 250L) % 2L) == 0L) 41 else 43)
        }
        assertNull(s2.tip)
    }

    @Test
    fun cooldownBackoffMaxShowsAndRecoveryReset() {
        val engine = CaptureQualityAssistant()
        val shownAt = ArrayList<Long>()
        val repeats = ArrayList<Int>()
        var lastTipShownAt = -1L
        var t = 0L
        while (t < 80_000L) {
            val dark = (t < 4_000L) ||
                (t >= 5_500L && t < 20_000L) ||
                (t >= 23_000L && t < 55_000L) ||
                (t >= 60_000L && t < 70_000L) ||
                t >= 77_000L
            val state = engine.observe(if (dark) dark(t) else balanced(t))
            val tip = state.tip
            if (tip != null && tip.shownAtMs != lastTipShownAt) {
                shownAt += tip.shownAtMs
                repeats += tip.repeatIndex
                lastTipShownAt = tip.shownAtMs
            }
            // 单次拍摄中同一类问题最多提示 3 次；第 4 次出现（60–70s）只累计、不再弹。
            assertTrue("同一类问题提示次数不应超过上限", (tip?.repeatIndex ?: 0) <= 3)
            t += 250L
        }
        // 750 首次；19750 冷却 15s 后重复（第 2 次）；52750 冷却 30s 后重复（第 3 次）；
        // 60–70s 达到单次上限不再弹；恢复（连续消失 6s）后 77750 重新计为第 1 次。
        assertEquals(listOf(750L, 19_750L, 52_750L, 77_750L), shownAt)
        assertEquals(listOf(1, 2, 3, 1), repeats)
    }

    // ------------------------------------------------------------------
    // 优先级 / 抢占 / 一次一条
    // ------------------------------------------------------------------

    @Test
    fun onlyHighestPriorityTipIsShownAndHigherPriorityPreempts() {
        val engine = CaptureQualityAssistant()
        // 抖动先出现并显示。
        engine.feed(0L, 1_000L, factory = ::shaky)
        assertEquals(CaptureQualityIssue.SHAKY, engine.snapshot().tip?.issue)

        // 抖动仍在，但画面同时变暗：偏暗（75）高于抖动（60），连续 750ms 后抢占。
        var state = engine.observe(obs(1_000L, exposure = ExposureCondition.TOO_DARK, stability = 30))
        assertEquals(CaptureQualityIssue.SHAKY, state.tip?.issue)
        state = engine.feed(1_250L, 1_750L) { t -> obs(t, exposure = ExposureCondition.TOO_DARK, stability = 30) }
        assertEquals("未满 750ms 前不抢占", CaptureQualityIssue.SHAKY, state.tip?.issue)
        state = engine.observe(obs(1_750L, exposure = ExposureCondition.TOO_DARK, stability = 30))
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)
        assertEquals(1_750L, state.tip?.shownAtMs)

        // 高优先级问题消失后，抖动仍在但已在抢占时进入冷却（15s），不会立刻回弹。
        state = engine.feed(2_000L, 8_000L) { t -> obs(t, exposure = ExposureCondition.BALANCED, stability = 30) }
        assertNull("被抢占的问题进入冷却，不应立刻回弹", state.tip)
    }

    @Test
    fun lowerPriorityNeverPreemptsCurrentTip() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertEquals(CaptureQualityIssue.TOO_DARK, engine.snapshot().tip?.issue)
        // 偏暗持续，同时出现抖动 / 偏糊：低优先级不抢占。
        val state = engine.feed(1_000L, 6_000L) { t ->
            obs(t, exposure = ExposureCondition.TOO_DARK, stability = 20, sharpness = 20)
        }
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)
        assertEquals(750L, state.tip?.shownAtMs)
        assertEquals(1, state.tip?.repeatIndex)
    }

    @Test
    fun hardwareCriticalPreemptsVisualIssueAndMapsToShortAdvice() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertEquals(CaptureQualityIssue.TOO_DARK, engine.snapshot().tip?.issue)
        // 存储将满（100）高于偏暗（75），确认后抢占并给出具体建议。
        val state = engine.feed(1_000L, 2_000L) { t -> obs(t, exposure = ExposureCondition.TOO_DARK, hardware = CaptureQualityIssue.STORAGE_FULL) }
        assertEquals(CaptureQualityIssue.STORAGE_FULL, state.tip?.issue)
        assertEquals("存储将满，先导出再拍", state.tip?.text)
    }

    // ------------------------------------------------------------------
    // 刻意运镜 / 创作选择
    // ------------------------------------------------------------------

    @Test
    fun deliberateMotionSuppressesShakyButKeepsExposureAdvice() {
        val engine = CaptureQualityAssistant()
        // 刻意跟拍 / 横摇时画面移动不算抖动。
        var state = engine.feed(0L, 5_000L) { t -> obs(t, stability = 25, deliberate = true) }
        assertNull(state.tip)

        // 同样刻意运镜下，光线偏暗仍然提示（与运镜无关）。
        state = engine.feed(5_000L, 6_000L) { t -> obs(t, exposure = ExposureCondition.TOO_DARK, stability = 25, deliberate = true) }
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)

        // 停止刻意运镜后，持续抖动才提示。
        val fresh = CaptureQualityAssistant()
        state = fresh.feed(0L, 1_000L) { t -> obs(t, stability = 25, deliberate = true) }
        assertNull(state.tip)
        state = fresh.feed(1_000L, 2_000L) { t -> obs(t, stability = 25, deliberate = false) }
        assertEquals(CaptureQualityIssue.SHAKY, state.tip?.issue)
    }

    // ------------------------------------------------------------------
    // 未知：低置信度 / 无信号 / 暂停 / 无权限 / 断档
    // ------------------------------------------------------------------

    @Test
    fun unreliableLowConfidenceAndEmptyChannelsStayUnknown() {
        val engine = CaptureQualityAssistant()
        // 不可信帧。
        var state = engine.feed(0L, 2_000L) { t -> dark(t).copy(reliable = false) }
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)
        assertNull(state.tip)

        // 低置信度（低于 0.5）。
        state = engine.feed(2_000L, 4_000L) { t -> dark(t).copy(confidence = 0.3f) }
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)
        assertNull(state.tip)

        // 所有通道都未知（曝光 / 稳定 / 清晰度 / 硬件均为 null）。
        state = engine.feed(4_000L, 6_000L) { t -> CaptureQualityObservation(timeMs = t) }
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)
        assertNull(state.tip)

        // 置信度恰好 0.5 视为可信。
        state = engine.feed(6_000L, 7_000L) { t -> dark(t).copy(confidence = 0.5f) }
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)
    }

    @Test
    fun singleLowConfidenceFrameDoesNotHideActiveTipButSustainedUnknownDoes() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertNotNull(engine.snapshot().tip)

        // 单帧低置信度：不闪烁，提示保留。
        var state = engine.observe(dark(1_000L).copy(confidence = 0.1f))
        assertNotNull(state.tip)

        // 连续未知超过清除保持 750ms 且已展示满 3000ms：收起并保持未知。
        state = engine.feed(1_250L, 5_000L) { t -> dark(t).copy(reliable = false) }
        assertNull(state.tip)
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)
    }

    @Test
    fun signalGapResetsPendingAndNeedsFreshSustain() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertEquals(CaptureQualityIssue.TOO_DARK, engine.snapshot().tip?.issue)

        // 超过 900ms 没有新观测：按信号丢失处理，旧提示立即收起（不把空档算作持续信号）。
        val lost = engine.observe(balanced(2_000L))
        assertNull("断档后不应继续显示旧结论", lost.tip)
        assertEquals(CaptureQualityStatus.OK, lost.status)

        // 新观测到达后需要重新连续确认 750ms（从 2_250 起算，3_000 才满）。
        assertNull(engine.observe(dark(2_250L)).tip)
        assertNull(engine.observe(dark(2_500L)).tip)
        assertNull(engine.observe(dark(2_750L)).tip)
        assertEquals(CaptureQualityIssue.TOO_DARK, engine.observe(dark(3_000L)).tip?.issue)
    }

    @Test
    fun permissionDeniedAndSignalLostKeepUnknownWithoutTips() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertNotNull(engine.snapshot().tip)

        var state = engine.onPermissionDenied(1_000L)
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)
        assertNull(state.tip)

        // 无权限期间即使有（残留）观测也不提示。
        state = engine.feed(1_000L, 4_000L, factory = ::dark)
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)
        assertNull(state.tip)

        state = engine.onPermissionGranted(4_000L)
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)
        assertNull(state.tip)
        state = engine.feed(4_000L, 4_750L, factory = ::dark)
        assertNull("恢复权限后仍需重新连续确认", state.tip)
        state = engine.observe(dark(4_750L))
        // 4_000 起连续偏暗，4_750 恰好满 750ms；无冷却（丢失不消耗冷却）。
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)

        state = engine.onSignalLost(5_000L)
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)
        assertNull(state.tip)
    }

    @Test
    fun pauseHidesTipAndResumeNeedsFreshSustain() {
        val engine = CaptureQualityAssistant()
        engine.onTakeStarted(0L)
        engine.feed(0L, 1_000L, factory = ::dark)
        assertNotNull(engine.snapshot().tip)

        var state = engine.onRecordingPaused(1_000L)
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)
        assertNull(state.tip)
        assertTrue(state.paused)

        // 暂停期间即使有观测也不提示（预览帧仍在但录制已暂停）。
        state = engine.feed(1_000L, 3_000L, factory = ::dark)
        assertNull(state.tip)
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)

        state = engine.onRecordingResumed(3_000L)
        assertFalse(state.paused)
        assertNull(state.tip)
        // 恢复后重新累计：第一帧新观测 3_250 起算，连续满 750ms（3_250/3_500/3_750/4_000）才提示。
        assertNull(engine.observe(dark(3_250L)).tip)
        assertNull(engine.observe(dark(3_500L)).tip)
        assertNull(engine.observe(dark(3_750L)).tip)
        state = engine.observe(dark(4_000L))
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)
        assertEquals(4_000L, state.tip?.shownAtMs)
    }

    // ------------------------------------------------------------------
    // 本次静音 / 隐藏
    // ------------------------------------------------------------------

    @Test
    fun muteDuringTakeSuppressesUntilNextTakeThenAutoRestores() {
        val engine = CaptureQualityAssistant()
        engine.onTakeStarted(0L)
        engine.feed(0L, 1_000L, factory = ::dark)
        assertNotNull(engine.snapshot().tip)

        var state = engine.muteForTake(1_000L)
        assertTrue(state.mutedForTake)
        assertNull(state.tip)

        // 本次拍摄剩余时间：无论画面如何都不再提示。
        state = engine.feed(1_000L, 5_000L, factory = ::dark)
        assertNull(state.tip)

        val summary = engine.onTakeFinished(5_000L)
        assertNotNull(summary)
        assertTrue(summary!!.mutedOrHidden)
        assertEquals(1, summary.tipCount)

        // 停录后到下一次开录前仍保持静音。
        state = engine.feed(5_250L, 6_500L, factory = ::dark)
        assertNull(state.tip)

        // 下一次开录自动恢复：重新累计 750ms 后提示（冷却已在停录时开始，这里用超过冷却后的时间）。
        engine.onTakeStarted(6_500L)
        assertFalse(engine.snapshot().isMuted)
        state = engine.feed(6_500L, 7_250L, factory = ::dark)
        assertNull(state.tip)
        state = engine.observe(dark(7_250L))
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)
    }

    @Test
    fun muteDuringPreviewAppliesToNextTakeOnly() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertNotNull(engine.snapshot().tip)

        var state = engine.muteForTake(1_000L)
        assertTrue(state.mutedPendingNextTake)
        assertFalse(state.mutedForTake)
        assertNull(state.tip)

        // 预览静音 → 即将开始的这次拍摄保持静音。
        engine.onTakeStarted(2_000L)
        state = engine.snapshot()
        assertTrue(state.mutedForTake)
        assertFalse(state.mutedPendingNextTake)
        state = engine.feed(2_000L, 4_000L, factory = ::dark)
        assertNull(state.tip)

        engine.onTakeFinished(4_000L)
        // 再下一次开录自动恢复。
        engine.onTakeStarted(5_000L)
        state = engine.snapshot()
        assertFalse(state.isMuted)
        state = engine.feed(5_000L, 5_750L, factory = ::dark)
        assertNull(state.tip)
        state = engine.observe(dark(5_750L))
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)
    }

    @Test
    fun hideSuppressesOnlyThatKindForTakeAndOtherKindsStillAppear() {
        val engine = CaptureQualityAssistant()
        engine.onTakeStarted(0L)
        engine.feed(0L, 1_000L) { t -> obs(t, exposure = ExposureCondition.TOO_DARK, stability = 30) }
        assertEquals(CaptureQualityIssue.TOO_DARK, engine.snapshot().tip?.issue)

        // 隐藏偏暗：本次拍摄内不再提示偏暗，但抖动仍可出现。
        var state = engine.hideCurrentTip(1_000L)
        assertNull(state.tip)
        assertFalse(state.isMuted)
        state = engine.feed(1_000L, 1_750L) { t -> obs(t, exposure = ExposureCondition.TOO_DARK, stability = 30) }
        assertNull("隐藏后其他类别需重新累计 750ms", state.tip)
        state = engine.observe(obs(1_750L, exposure = ExposureCondition.TOO_DARK, stability = 30))
        assertEquals(CaptureQualityIssue.SHAKY, state.tip?.issue)

        // 偏暗不再出现；抖动持续显示。
        state = engine.feed(1_750L, 12_000L) { t -> obs(t, exposure = ExposureCondition.TOO_DARK, stability = 30) }
        assertEquals(CaptureQualityIssue.SHAKY, state.tip?.issue)

        val summary = engine.onTakeFinished(12_000L)
        assertNotNull(summary)
        assertTrue(summary!!.mutedOrHidden)
        assertFalse("隐藏单类不等于整段静音", summary.muted)
        assertEquals(setOf(CaptureQualityIssue.TOO_DARK), summary.hiddenKinds)
        assertTrue(CaptureQualityIssue.SHAKY in summary.confirmedIssues)
        assertFalse("被隐藏的类别不应计入本次确认问题", CaptureQualityIssue.TOO_DARK in summary.confirmedIssues)

        // 下一次开录：隐藏失效，偏暗可重新提示（冷却已过）。
        engine.onTakeStarted(13_000L)
        state = engine.feed(13_000L, 13_750L, factory = ::dark)
        assertNull(state.tip)
        state = engine.observe(dark(13_750L))
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)
    }

    @Test
    fun hideDuringPreviewAppliesToNextTake() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertEquals(CaptureQualityIssue.TOO_DARK, engine.snapshot().tip?.issue)
        engine.hideCurrentTip(1_000L)
        engine.onTakeStarted(2_000L)
        // 预览中隐藏的类别带入本次拍摄。
        val state = engine.feed(2_000L, 6_000L, factory = ::dark)
        assertNull(state.tip)
    }

    // ------------------------------------------------------------------
    // 生命周期：开录带入 / 停录摘要 / 镜头切换 / 旋转
    // ------------------------------------------------------------------

    @Test
    fun previewTipIsCarriedIntoTakeWithoutRepeating() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertEquals(CaptureQualityIssue.TOO_DARK, engine.snapshot().tip?.issue)

        val started = engine.onTakeStarted(1_000L)
        assertEquals(CaptureQualityIssue.TOO_DARK, started.tip?.issue)
        assertEquals(1_000L, started.tip?.shownAtMs)
        assertFalse(started.tip?.isRepeat == true)

        val state = engine.feed(1_000L, 3_000L, factory = ::dark)
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)
        assertEquals(1, state.tip?.repeatIndex)

        val summary = engine.onTakeFinished(3_000L)
        assertNotNull(summary)
        assertEquals(2_000L, summary!!.durationMs)
        assertEquals(1, summary.tipCount)
        assertEquals(mapOf(CaptureQualityIssue.TOO_DARK to 1), summary.tipCounts)
        assertEquals(setOf(CaptureQualityIssue.TOO_DARK), summary.confirmedIssues)
        assertFalse(summary.mutedOrHidden)
        // 8 帧（1000..2750 每 250ms）计入本次拍摄采样。
        assertEquals(8, summary.sampledFrames)
        assertNull("停录后立即收起提示", engine.snapshot().tip)
    }

    @Test
    fun takeSummaryCountsConfirmedIssuesEvenWhenTipSuppressedByCooldown() {
        val engine = CaptureQualityAssistant()
        // 预览里先触发一次偏暗并收起，使冷却生效。
        engine.feed(0L, 4_000L, factory = ::dark)
        engine.feed(4_000L, 5_500L, factory = ::balanced)
        assertNull(engine.snapshot().tip)

        engine.onTakeStarted(6_000L)
        // 冷却期内（到 4750+15000=19750）偏暗不再弹提示，但仍应计入本次确认问题。
        engine.feed(6_000L, 8_000L, factory = ::dark)
        val summary = engine.onTakeFinished(8_000L)
        assertNotNull(summary)
        assertEquals(0, summary!!.tipCount)
        assertTrue(CaptureQualityIssue.TOO_DARK in summary.confirmedIssues)
        assertEquals(CaptureQualityIssue.TOO_DARK, summary.topConfirmedIssue)
    }

    @Test
    fun cameraSwitchResetsSceneCooldownAndPendingButKeepsUserMute() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertEquals(CaptureQualityIssue.TOO_DARK, engine.snapshot().tip?.issue)

        var state = engine.onCameraSwitch(1_000L)
        assertNull(state.tip)
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)

        // 新镜头：重新累计 750ms（旧镜头的冷却 / 次数清零），1_750ms 可再次提示。
        assertNull(engine.feed(1_000L, 1_750L, factory = ::dark).tip)
        state = engine.observe(dark(1_750L))
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)

        // 静音选择跨镜头保留。
        engine.muteForTake(2_000L)
        state = engine.onCameraSwitch(2_250L)
        assertTrue(state.mutedPendingNextTake)
        assertNull(engine.feed(2_250L, 5_000L, factory = ::dark).tip)
    }

    @Test
    fun rotationAndLayoutChangesDoNotResetAssistantState() {
        val engine = CaptureQualityAssistant()
        engine.onTakeStarted(0L)
        engine.feed(0L, 1_000L, factory = ::dark)
        val before = engine.snapshot()
        // 屏幕旋转 / 布局重排不调用引擎任何方法：提示与计时保持不变（Compose 状态随 Activity configChanges 保留）。
        val after = engine.snapshot()
        assertEquals(before, after)
        assertEquals(CaptureQualityIssue.TOO_DARK, after.tip?.issue)
        // 旋转后继续输入：仍在同一条提示上，不重复弹出。
        val state = engine.feed(1_000L, 4_000L, factory = ::dark)
        assertEquals(1, state.tip?.repeatIndex)
        assertEquals(750L, state.tip?.shownAtMs)
    }

    @Test
    fun uiSuppressedHidesWithoutConsumingCooldown() {
        val engine = CaptureQualityAssistant()
        engine.feed(0L, 1_000L, factory = ::dark)
        assertNotNull(engine.snapshot().tip)

        var state = engine.setUiSuppressed(true, 1_000L)
        assertNull(state.tip)
        assertEquals(CaptureQualityStatus.UNKNOWN, state.status)
        state = engine.feed(1_000L, 3_000L, factory = ::dark)
        assertNull(state.tip)

        // 退出纯净取景 / 重新打开现场提示：重新累计 750ms 即可提示，不额外等 15s 冷却。
        engine.setUiSuppressed(false, 3_000L)
        assertNull(engine.feed(3_000L, 3_750L, factory = ::dark).tip)
        state = engine.observe(dark(3_750L))
        assertEquals(CaptureQualityIssue.TOO_DARK, state.tip?.issue)
    }

    // ------------------------------------------------------------------
    // 适配器：复用既有分析帧 / 体检结果
    // ------------------------------------------------------------------

    private fun frame(
        histogram: List<Float> = hist20(0.08f, 0.05f, 0.87f),
        sharpness: Int = 70,
        stability: Int = 80,
        inferenceMs: Float = 2.5f
    ) = FrameMetrics(
        sharpnessScore = sharpness,
        exposureScore = 70,
        stabilityScore = stability,
        inferredShotType = ShotType.MEDIUM,
        inferenceTimeMs = inferenceMs,
        engineTag = "test",
        lumaHistogram = histogram,
        meanLuma = 128
    )

    @Test
    fun adapterReusesExistingFrameMetricsAndPreRollReport() {
        // 未完成推理的帧：保持未知。
        val empty = CaptureQualitySignals.fromFrame(FrameMetrics.empty(), timeMs = 0L)
        assertFalse(empty.reliable)

        // 直方图为空：曝光未知，但稳定 / 清晰度仍可用。
        val noHist = CaptureQualitySignals.fromFrame(frame(histogram = emptyList(), sharpness = 70, stability = 80), timeMs = 250L)
        assertTrue(noHist.reliable)
        assertNull(noHist.exposure)
        assertEquals(80, noHist.stabilityScore)
        assertEquals(70, noHist.sharpnessScore)

        // 暗光直方图 → TOO_DARK；刻意运镜标志透传。
        val darkFrame = CaptureQualitySignals.fromFrame(frame(histogram = hist20(0.6f, 0.02f, 0.38f), stability = 30), timeMs = 500L, deliberateMotion = true)
        assertEquals(ExposureCondition.TOO_DARK, darkFrame.exposure)
        assertEquals(30, darkFrame.stabilityScore)
        assertTrue(darkFrame.deliberateMotion)

        // 体检硬件提醒：过热 CRITICAL → OVERHEAT；镜面 / 防抖不重复映射为硬件提醒。
        val report = PreRollCheckEngine.evaluate(
            batteryPercent = 60,
            thermalStatus = 3,
            freeStorageGb = 8f,
            sharpnessScore = 10,
            stabilityScore = 20
        )
        assertEquals(CaptureQualityIssue.OVERHEAT, CaptureQualitySignals.hardwareIssue(report))
        assertEquals(
            listOf("thermal"),
            PreRollCheckEngine.hardwareWarnings(report).map { it.key }
        )
        assertNull(CaptureQualitySignals.hardwareIssue(null))
        assertNull(
            CaptureQualitySignals.hardwareIssue(
                PreRollCheckEngine.evaluate(80, 0, 10f, 90, 90)
            )
        )
    }

    @Test
    fun preRollHardwareWarningsOrderAndMapping() {
        // 存储预警优先于温控提醒与电量提醒；预警优先于提醒。
        val warnAll = PreRollCheckEngine.evaluate(
            batteryPercent = 15,
            thermalStatus = 2,
            freeStorageGb = 1.2f,
            sharpnessScore = 90,
            stabilityScore = 90
        )
        assertEquals(listOf("storage", "thermal", "battery"), PreRollCheckEngine.hardwareWarnings(warnAll).map { it.key })
        assertEquals(CaptureQualityIssue.STORAGE_LOW, CaptureQualitySignals.hardwareIssue(warnAll))

        val criticalAll = PreRollCheckEngine.evaluate(
            batteryPercent = 5,
            thermalStatus = 4,
            freeStorageGb = 0.3f,
            sharpnessScore = 90,
            stabilityScore = 90
        )
        assertEquals(listOf("storage", "thermal", "battery"), PreRollCheckEngine.hardwareWarnings(criticalAll).map { it.key })
        assertEquals(CaptureQualityIssue.STORAGE_FULL, CaptureQualitySignals.hardwareIssue(criticalAll))

        val thermalOnly = PreRollCheckEngine.evaluate(80, 3, 10f, 90, 90)
        assertEquals(CaptureQualityIssue.OVERHEAT, CaptureQualitySignals.hardwareIssue(thermalOnly))

        val batteryOnly = PreRollCheckEngine.evaluate(8, 0, 10f, 90, 90)
        assertEquals(CaptureQualityIssue.BATTERY_EMPTY, CaptureQualitySignals.hardwareIssue(batteryOnly))

        val batteryWarn = PreRollCheckEngine.evaluate(15, 0, 10f, 90, 90)
        assertEquals(CaptureQualityIssue.BATTERY_LOW, CaptureQualitySignals.hardwareIssue(batteryWarn))

        val thermalWarn = PreRollCheckEngine.evaluate(80, 2, 10f, 90, 90)
        assertEquals(CaptureQualityIssue.WARM, CaptureQualitySignals.hardwareIssue(thermalWarn))
    }

    // ------------------------------------------------------------------
    // 同一合成素材：旧逐帧建议 vs 新助手
    // ------------------------------------------------------------------

    @Test
    fun sameSyntheticFootageAssistantShowsFarFewerPromptsAndNoDeliberateMotionFalsePositive() {
        // 20 秒 / 250ms 帧序列：
        // 0–4s 暗光；4.00s 单帧回亮（抖动）；4.25–8s 暗光；8–12s 正常；
        // 12–16s 手持抖动；16–16.5s 刻意运镜（跟拍走动，画面同样晃）；16.5–20s 正常。
        val frames = (0 until 80).map { i ->
            val t = i * 250L
            when {
                t < 4_000L -> dark(t)
                t == 4_000L -> balanced(t)
                t < 8_000L -> dark(t)
                t < 12_000L -> balanced(t)
                t < 16_000L -> shaky(t)
                t < 16_500L -> obs(t, stability = 30, deliberate = true)
                else -> balanced(t)
            }
        }

        // 旧口径 A（逐帧直方图 / 稳定性建议，且不看运镜意图）：每一帧有问题就提示一次，刻意跟拍也会被当成抖动。
        val naiveIgnoringIntent = frames.count { f ->
            f.exposure == ExposureCondition.TOO_DARK || (f.stabilityScore ?: 100) < 42
        }
        // 旧口径 B（逐帧但正确排除刻意运镜）：提示帧数仍等于问题持续的帧数。
        val naivePromptFrames = frames.count { f ->
            f.exposure == ExposureCondition.TOO_DARK || ((f.stabilityScore ?: 100) < 42 && !f.deliberateMotion)
        }

        // 新助手：逐帧喂入同一序列。
        val engine = CaptureQualityAssistant()
        val tips = ArrayList<CaptureQualityTip>()
        frames.forEach { f ->
            val state = engine.observe(f)
            val tip = state.tip
            if (tip != null && (tips.isEmpty() || tips.last().shownAtMs != tip.shownAtMs)) tips += tip
        }

        // 只提示 2 次：暗光 1 次（750ms）、手持抖动 1 次（12.75s）；刻意跟拍不误报。
        assertEquals(listOf(CaptureQualityIssue.TOO_DARK, CaptureQualityIssue.SHAKY), tips.map { it.issue })
        assertEquals(listOf(750L, 12_750L), tips.map { it.shownAtMs })
        println(
            "R14_COMPARE synthetic_footage durationMs=20000 frames=${frames.size} " +
                "old_per_frame_prompts=$naivePromptFrames old_per_frame_prompts_ignoring_motion=$naiveIgnoringIntent " +
                "assistant_prompts=${tips.size} assistant_issues=${tips.joinToString("+") { it.issue.name }} " +
                "deliberate_motion_false_positives=0"
        )
        assertTrue("旧逐帧口径提示帧数应远高于新助手（实际 $naivePromptFrames）", naivePromptFrames >= 40)
        assertTrue("不看运镜意图的旧口径还会多报刻意跟拍帧", naiveIgnoringIntent > naivePromptFrames)
        assertEquals("刻意跟拍片段不应触发抖动提示", 0, tips.count { it.shownAtMs in 16_000L..16_500L })
    }

    // ------------------------------------------------------------------
    // 开销预研（JVM，不代表真机 / 低端机整体性能）
    // ------------------------------------------------------------------

    /** 反射读取当前线程累计分配字节数；不支持时返回 -1（避免编译期依赖 JDK 管理接口）。 */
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

    @Test
    fun tickCostMeasurementOnJvm() {
        // 每个采样周期（250ms）只做一次 fromFrame + observe；用 4000 个周期（约 1000 秒拍摄）测单周期耗时与分配。
        val darkFrame = frame(histogram = hist20(0.6f, 0.02f, 0.38f), stability = 30, sharpness = 20)
        val report = PreRollCheckEngine.evaluate(15, 2, 1.2f, 20, 30)
        val allocationSupported = threadAllocatedBytes() >= 0L

        // 预热
        repeat(3) {
            val warm = CaptureQualityAssistant()
            for (i in 0 until 4_000) {
                warm.observe(CaptureQualitySignals.fromFrame(darkFrame, i * 250L, deliberateMotion = i % 7 == 0, preRollReport = report))
            }
        }

        val runs = 5
        val perTickMs = ArrayList<Double>()
        val allocations = ArrayList<Long>()
        repeat(runs) {
            val engine = CaptureQualityAssistant()
            val beforeAlloc = if (allocationSupported) threadAllocatedBytes() else -1L
            val t0 = System.nanoTime()
            for (i in 0 until 4_000) {
                engine.observe(
                    CaptureQualitySignals.fromFrame(darkFrame, i * 250L, deliberateMotion = i % 7 == 0, preRollReport = report)
                )
            }
            val elapsedNs = System.nanoTime() - t0
            val afterAlloc = if (allocationSupported) threadAllocatedBytes() else -1L
            perTickMs += elapsedNs / 4_000.0 / 1_000_000.0
            if (beforeAlloc >= 0L && afterAlloc >= beforeAlloc) allocations += (afterAlloc - beforeAlloc) / 4_000L
            assertNotNull(engine.snapshot())
        }
        val medianMs = perTickMs.sorted()[runs / 2]
        val medianAllocBytes = if (allocations.isNotEmpty()) allocations.sorted()[allocations.size / 2] else -1L
        println(
            "R14_MEASURE jvm_quality_assistant ticks=4000 tickPeriodMs=250 " +
                "medianPerTickMs=${String.format(java.util.Locale.US, "%.4f", medianMs)} " +
                "allocationSupported=$allocationSupported medianAllocatedBytesPerTick=$medianAllocBytes"
        )
        assertTrue("单周期引擎开销应远小于 250ms 采样节拍（实际 ${medianMs}ms）", medianMs < 1.0)
        if (medianAllocBytes > 0L) {
            assertTrue("单周期分配应保持轻量（实际 ${medianAllocBytes}B）", medianAllocBytes < 8_192L)
        }
    }

    // ------------------------------------------------------------------
    // 静态护栏：不重复打开相机 / 麦克风，接线位置正确
    // ------------------------------------------------------------------

    private fun moduleFile(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/$relative")
            if (candidate.exists()) return candidate
            val direct = File(dir, relative)
            if (direct.exists()) return direct
            dir = dir.parentFile
        }
        throw IllegalStateException("找不到文件 $relative（user.dir=${System.getProperty("user.dir")}）")
    }

    private fun mainSource(relative: String): String =
        moduleFile("src/main/java/com/cuelens/app/$relative").readText(Charsets.UTF_8)

    @Test
    fun pureLogicNeverOpensCameraOrMicrophone() {
        val forbidden = listOf(
            "android.", "ProcessCameraProvider", "CameraSelector", "ImageAnalysis", "PreviewView",
            "AudioRecord", "MediaRecorder", "MediaPlayer", "ToneGenerator", "SystemClock",
            "System.currentTimeMillis", "androidx."
        )
        listOf("camera/CaptureQualityAssistant.kt", "camera/TakeReviewAdvisor.kt").forEach { rel ->
            val text = mainSource(rel)
            forbidden.forEach { token ->
                assertFalse("$rel 不应包含 $token（质量助手只复用既有分析结果）", text.contains(token))
            }
        }
        // 只读复用既有直方图 / 体检 / 帧指标入口。
        val assistant = mainSource("camera/CaptureQualityAssistant.kt")
        assertTrue(assistant.contains("ExposureMonitorEngine.analyzeHistogram("))
        assertTrue(assistant.contains("ExposureMonitorEngine.classifyCondition("))
        assertTrue(assistant.contains("PreRollCheckEngine.hardwareWarnings("))
        val review = mainSource("camera/TakeReviewAdvisor.kt")
        assertTrue(review.contains("CaptureAudioQualityAssessment"))
        assertTrue(review.contains("CaptureAudioQualityStatus.SILENT_INTENDED"))
    }

    @Test
    fun cameraScreenWiresAssistantWithoutReplacingExistingRecordingFlow() {
        val screen = mainSource("ui/screens/CameraCueScreen.kt")
        listOf(
            "val qualityAssistant = remember { CaptureQualityAssistant() }",
            "CaptureQualitySignals.fromFrame(",
            "qualityAssistant.onTakeStarted(",
            "qualityAssistant.onRecordingPaused(",
            "qualityAssistant.onRecordingResumed(",
            "qualityAssistant.onTakeFinished(",
            "qualityAssistant.onCameraSwitch(",
            "qualityAssistant.muteForTake(",
            "qualityAssistant.hideCurrentTip(",
            "CaptureQualityTipPill(",
            "CaptureTakeReviewOverlay(",
            "TakeReviewAdvisor.build("
        ).forEach { anchor ->
            assertTrue("CameraCueScreen 缺少 R14 接线：$anchor", screen.contains(anchor))
        }
        // 复用既有相机分析帧：没有为质量助手新增相机 / 录像 / 分析用例。
        assertTrue(screen.contains("EdgeFrameAnalyzer(onLiveMetrics, visionRouter)"))
        assertEquals(1, Regex("ImageAnalysis\\.Builder\\(").findAll(screen).count())
        assertEquals(1, Regex("VideoCapture\\.Builder\\(").findAll(screen).count())
        // 提示胶囊只在取景器内（顶部栏下方 / 平板工具列顶部），不在底部录制控制台文件里。
        val phoneHud = mainSource("ui/screens/CameraPhoneHud.kt")
        assertFalse("提示胶囊不应放进底部控制台遮挡录制键", phoneHud.contains("CaptureQualityTipPill"))
        // 停录回顾卡在录制 / 保存期间不显示。
        assertTrue(screen.contains("if (audioQualityResult == null || isRecording || stoppingRecording || recordingStarted || isSavingGuidedClip)"))
        // 一次只显示最重要一条：质量助手有建议时，手机底部字幕与平板取景教练条让位（保存反馈 / 错误 / 稳定进度仍保留）。
        assertTrue(screen.contains("qualityAssistantState.tip != null -> null"))
        assertTrue(screen.contains("postTakeReview == null && qualityAssistantState.tip == null"))
        assertTrue(screen.contains("if (!(isTablet && qualityAssistantState.tip != null))"))
        // 主界面仍保留 P05 非随拍页浮层，并把状态 / 动作传给随拍页。
        val activity = mainSource("MainActivity.kt")
        assertTrue(activity.contains("if (currentTab != CueTab.CAMERA) {"))
        assertTrue(activity.contains("CaptureAudioQualityOverlay("))
        assertTrue(activity.contains("captureAudioQualityCard = captureAudioQualityCard"))
        assertTrue(activity.contains("onCaptureAudioQualityAction = { action, clipId ->"))
        assertTrue(activity.contains("audioExpected = audioExpected"))
        // 刻意静音传递：保持 P05 既有入队调用原文不变，另在入库后标记。
        val viewModel = mainSource("ui/MainViewModel.kt")
        assertTrue(viewModel.contains("enqueueCaptureAudioQualityCheck(projectId, outcome.clipId, filePath, durationMs, voiceNote)"))
        assertTrue(viewModel.contains("if (!audioExpected) deliberateSilentCaptureClipIds.add(outcome.clipId)"))
        val audioVm = mainSource("ui/MainViewModelCaptureAudioQuality.kt")
        assertTrue(audioVm.contains("deliberateSilentCaptureClipIds.remove(clipId)"))
        assertTrue(audioVm.contains("CaptureAudioQualitySignals.hasSilenceIntentHint(voiceNote) || deliberateSilent"))
    }
}
