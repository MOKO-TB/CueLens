package com.cuelens.app

import com.cuelens.app.command.VoiceCommandAction
import com.cuelens.app.command.VoiceCommandConfig
import com.cuelens.app.command.VoiceCommandKeywords
import com.cuelens.app.command.VoiceCommandMatchKind
import com.cuelens.app.command.VoiceCommandMatcher
import com.cuelens.app.command.VoiceCommandMicInputs
import com.cuelens.app.command.VoiceCommandMicMode
import com.cuelens.app.command.VoiceCommandMicPolicy
import com.cuelens.app.command.VoiceCommandOutcome
import com.cuelens.app.command.VoiceCommandRuntime
import com.cuelens.app.command.VoiceCommandSegmenter
import com.cuelens.app.command.VoiceCommandSource
import com.cuelens.app.command.VoiceCommandTargetResolver
import com.cuelens.app.command.VoiceSlotOption
import com.cuelens.app.command.VoiceUtterance
import com.cuelens.app.model.VlmConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 语音口令免触打点 / 锁定槽位 JVM 单测（纯 Kotlin 逻辑，无 Android / 模型依赖）：
 * - 关键词归一化、整句 / 短句包含 / 单字近音 / 多口令竞争与规则置信度；
 * - 状态机：置信度阈值、同口令防抖、全局冷却、未录像仅提示、自定义关键词与配置夹取；
 * - 麦克风仲裁：关闭 / 后台 / 无权限 / 说场记优先 / 录像切换暂停 / 录像共享 / 不支持的 ROM / 待机；
 * - 槽位解析：已锁 / AI 导演匹配 / 缺口雷达建议 / 兜底首个未完成 / 空槽位；
 * - 端点切分：静音与底噪不触发、单句切分与预卷尾音、分块一致性、短促杂音丢弃、连续语音封顶切句、
 *   会话起始与中途稳态强噪声不误触发（提高底噪后丢弃）、自适应底噪与 reset。
 *
 * 说明：切分测试信号均为数学合成（正弦 / 白噪声 / 音节突发），仅用于验证纯逻辑实现与设计一致，
 * 不代表真实环境下的语音识别准确率；端侧 ASR 模型推理在真机 / 模拟器上由 [com.cuelens.app.audio.EdgeOfflineAsrEngine] 完成。
 */
class VoiceCommandEngineTest {

    // ------------------------------------------------------------------
    // 一、关键词匹配与配置
    // ------------------------------------------------------------------

    @Test
    fun defaultKeywordsMatchExactAndReportRuleConfidence() {
        val highlight = VoiceCommandMatcher.match("高光")!!
        assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, highlight.action)
        assertEquals("高光", highlight.keyword)
        assertEquals(VoiceCommandMatchKind.EXACT, highlight.kind)
        assertEquals(VoiceCommandMatcher.EXACT_SCORE, highlight.confidence, 1e-6f)
        assertTrue(highlight.passedThreshold)

        val remember = VoiceCommandMatcher.match("记住这个")!!
        assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, remember.action)
        assertEquals(VoiceCommandMatchKind.EXACT, remember.kind)
        assertEquals(0.97f, remember.confidence, 1e-6f)

        val ka = VoiceCommandMatcher.match("咔")!!
        assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, ka.action)
        assertEquals(VoiceCommandMatchKind.EXACT, ka.kind)

        val lock = VoiceCommandMatcher.match("锁定槽位")!!
        assertEquals(VoiceCommandAction.LOCK_SLOT, lock.action)
        assertEquals(VoiceCommandMatchKind.EXACT, lock.kind)
        assertEquals(0.97f, lock.confidence, 1e-6f)

        val lockCurrent = VoiceCommandMatcher.match("锁定当前槽位")!!
        assertEquals(VoiceCommandAction.LOCK_SLOT, lockCurrent.action)
        assertEquals("锁定当前槽位", lockCurrent.keyword)
        assertEquals(VoiceCommandMatchKind.EXACT, lockCurrent.kind)

        val lockThis = VoiceCommandMatcher.match("锁定这个槽位")!!
        assertEquals(VoiceCommandAction.LOCK_SLOT, lockThis.action)
        assertEquals(VoiceCommandMatchKind.EXACT, lockThis.kind)
    }

    @Test
    fun normalizationIgnoresSpacesPunctuationAndWidth() {
        assertEquals("记住这个", VoiceCommandMatcher.normalize(" 记住 这个！！ "))
        assertEquals("锁定槽位", VoiceCommandMatcher.normalize("锁定，槽位。"))
        assertEquals("high光", VoiceCommandMatcher.normalize("HIGH-光！"))
        assertEquals("", VoiceCommandMatcher.normalize("，。！？ \n\t"))

        val m = VoiceCommandMatcher.match(" 记住 这个！")!!
        assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, m.action)
        assertEquals(VoiceCommandMatchKind.EXACT, m.kind)
        assertEquals("记住这个", m.normalizedText)

        assertEquals(VoiceCommandMatchKind.EXACT, VoiceCommandMatcher.match("“锁定槽位”。")!!.kind)
    }

    @Test
    fun singleCharKeywordOnlyMatchesWholeUtteranceOrHomophoneVariants() {
        // 单字口令“咔”：整句近音写法可命中（规则分 0.78，过默认阈值 0.70）
        for (variant in listOf("卡", "咔嚓", "咔擦", "卡擦", "卡卡", "咔咔", "咖")) {
            val m = VoiceCommandMatcher.match(variant)
            assertNotNull("「$variant」应命中单字口令近音", m)
            assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, m!!.action)
            assertEquals(VoiceCommandMatchKind.HOMOPHONE, m.kind)
            assertEquals(0.78f, m.confidence, 1e-6f)
            assertTrue(m.passedThreshold)
        }
        // 绝不做句内包含：日常语句里的“卡”不触发
        assertNull(VoiceCommandMatcher.match("卡住了"))
        assertNull(VoiceCommandMatcher.match("卡点"))
        assertNull(VoiceCommandMatcher.match("我的卡呢"))
        assertNull(VoiceCommandMatcher.match("咔嚓一下"))
    }

    @Test
    fun containsMatchingScoresShortAndLongKeywordsWithDecay() {
        // 4 字关键词在短句中被包含：extra=2 → 0.90-0.08=0.82
        val lock = VoiceCommandMatcher.match("帮我锁定槽位")!!
        assertEquals(VoiceCommandAction.LOCK_SLOT, lock.action)
        assertEquals(VoiceCommandMatchKind.CONTAINS, lock.kind)
        assertEquals(0.82f, lock.confidence, 1e-6f)

        val lock2 = VoiceCommandMatcher.match("请锁定当前槽位一下")!!
        // 6 字关键词，extra=3 → ceil(3/2)=2 步 → 0.90-0.16=0.74
        assertEquals("锁定当前槽位", lock2.keyword)
        assertEquals(VoiceCommandMatchKind.CONTAINS, lock2.kind)
        assertEquals(0.74f, lock2.confidence, 1e-6f)

        // 2 字关键词“高光”：extra=1 → 0.84-0.10=0.74（可过阈值）
        val highlightLight = VoiceCommandMatcher.match("高光点")!!
        assertEquals(VoiceCommandMatchKind.CONTAINS, highlightLight.kind)
        assertEquals(0.74f, highlightLight.confidence, 1e-6f)
        assertTrue(highlightLight.passedThreshold)

        // 2 字关键词“高光”：extra=2 → 0.84-0.20=0.64（低于默认阈值 0.70，抑制日常语句）
        val remark = VoiceCommandMatcher.match("高光太强")!!
        assertEquals(VoiceCommandMatchKind.CONTAINS, remark.kind)
        assertEquals(0.64f, remark.confidence, 1e-6f)
        assertFalse(remark.passedThreshold)

        // 2 字关键词：extra≥3 时衰减封顶 0.30
        val longRemark = VoiceCommandMatcher.match("这里高光有点过曝")!!
        assertEquals(0.54f, longRemark.confidence, 1e-6f)
        assertFalse(longRemark.passedThreshold)

        // 长关键词在过长语句里同样衰减
        val longSentence = VoiceCommandMatcher.match("我刚才好像没有说记住这个口令吧")!!
        assertTrue(longSentence.confidence < 0.70f)
    }

    @Test
    fun competingKeywordsPickHighestScoreThenLongerThenLockFirst() {
        // “高光锁定槽位”：锁定槽位 0.82 > 高光 0.54
        val both = VoiceCommandMatcher.match("高光锁定槽位")!!
        assertEquals(VoiceCommandAction.LOCK_SLOT, both.action)
        assertEquals("锁定槽位", both.keyword)
        assertEquals(0.82f, both.confidence, 1e-6f)

        // “记住这个高光”：记住这个 0.82 > 高光 0.54
        val remember = VoiceCommandMatcher.match("记住这个高光")!!
        assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, remember.action)
        assertEquals("记住这个", remember.keyword)
        assertEquals(0.82f, remember.confidence, 1e-6f)

        // 人工构造两关键词同分：锁定优先
        val cfg = VoiceCommandConfig(
            highlightKeywords = listOf("咔哒"),
            lockSlotKeywords = listOf("咔哒")
        )
        val tie = VoiceCommandMatcher.match("咔哒", cfg)!!
        assertEquals(VoiceCommandAction.LOCK_SLOT, tie.action)
    }

    @Test
    fun unrelatedSpeechDoesNotMatch() {
        for (text in listOf("今天天气不错", "大家好", "好", "录制", "这个画面很好看", "卡布奇诺", "高", "")) {
            assertNull("「$text」不应命中默认口令", VoiceCommandMatcher.match(text))
        }
    }

    @Test
    fun customKeywordsReplaceDefaultsAndEmptyListDisablesAction() {
        val cfg = VoiceCommandConfig(
            highlightKeywords = listOf("记一下", "拍这里"),
            lockSlotKeywords = listOf("切镜头")
        )
        assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, VoiceCommandMatcher.match("记一下", cfg)!!.action)
        assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, VoiceCommandMatcher.match("快拍这里", cfg)!!.action)
        assertEquals(VoiceCommandAction.LOCK_SLOT, VoiceCommandMatcher.match("切镜头", cfg)!!.action)
        // 默认词不再生效
        assertNull(VoiceCommandMatcher.match("高光", cfg))
        assertNull(VoiceCommandMatcher.match("锁定槽位", cfg))

        val onlyLock = VoiceCommandConfig(highlightKeywords = emptyList(), lockSlotKeywords = listOf("锁定"))
        assertNull(VoiceCommandMatcher.match("高光", onlyLock))
        assertNull(VoiceCommandMatcher.match("咔", onlyLock))
        assertEquals(VoiceCommandAction.LOCK_SLOT, VoiceCommandMatcher.match("锁定", onlyLock)!!.action)
    }

    @Test
    fun keywordParsingSanitizesDedupesAndLimits() {
        assertEquals(
            listOf("记住这个", "高光", "咔"),
            VoiceCommandKeywords.parse("记住这个，高光、 咔; 记住这个")
        )
        assertEquals(emptyList<String>(), VoiceCommandKeywords.parse("   "))
        assertEquals(emptyList<String>(), VoiceCommandKeywords.parse("，，，、、"))
        assertEquals(listOf("记住这个", "highlight", "高光123"), VoiceCommandKeywords.parse("记住这个, Highlight!!, 高光123"))
        // 空白分隔
        assertEquals(listOf("记住这个", "高光"), VoiceCommandKeywords.parse("记住这个 高光"))
        // 超过 10 个截断
        val many = (1..15).joinToString(",") { "词$it" }
        assertEquals(10, VoiceCommandKeywords.parse(many).size)
        // 单个关键词最长 16 字
        val longKw = "一二三四五六七八九十一二三四五六七八九十"
        assertEquals(16, VoiceCommandKeywords.parse(longKw).single().length)
        // format ↔ parse 往返
        assertEquals("记住这个,高光,咔", VoiceCommandKeywords.format(listOf(" 记住这个 ", "高光！", "咔", "高光")))
        assertEquals(
            VoiceCommandConfig.DEFAULT_HIGHLIGHT_KEYWORDS,
            VoiceCommandKeywords.parse(VoiceCommandConfig.DEFAULT_HIGHLIGHT_KEYWORDS_TEXT)
        )
        assertEquals(
            VoiceCommandConfig.DEFAULT_LOCK_KEYWORDS,
            VoiceCommandKeywords.parse(VoiceCommandConfig.DEFAULT_LOCK_KEYWORDS_TEXT)
        )
    }

    @Test
    fun configSanitizedClampsThresholdsAndTimes() {
        val dirty = VoiceCommandConfig(
            highlightKeywords = listOf(" 记住 这个", "记住这个", ""),
            lockSlotKeywords = listOf("锁定槽位！"),
            confidenceThreshold = 2f,
            debounceMs = -100L,
            globalCooldownMs = 99_999L
        ).sanitized()
        assertEquals(listOf("记住这个"), dirty.highlightKeywords)
        assertEquals(listOf("锁定槽位"), dirty.lockSlotKeywords)
        assertEquals(0.99f, dirty.confidenceThreshold, 1e-6f)
        assertEquals(0L, dirty.debounceMs)
        assertEquals(30_000L, dirty.globalCooldownMs)

        val low = VoiceCommandConfig(confidenceThreshold = 1.5f).sanitized()
        assertEquals(0.99f, low.confidenceThreshold, 1e-6f)
        val lower = VoiceCommandConfig(confidenceThreshold = 0.01f).sanitized()
        assertEquals(0.30f, lower.confidenceThreshold, 1e-6f)
    }

    @Test
    fun sourceAndConfigDefaultsAreHonestAndStable() {
        val source = VoiceCommandSource.EDGE_ASR_SHORT_WINDOW
        assertTrue(source.shortLabel.contains("端侧离线"))
        assertTrue(source.shortLabel.contains("关键词"))
        assertTrue(source.description.contains("离线"))
        assertTrue(source.description.contains("不上传"))
        assertTrue(source.description.contains("规则分"))
        assertTrue(source.description.contains("非模型概率"))

        val defaults = VoiceCommandConfig()
        assertEquals(0.70f, defaults.confidenceThreshold, 1e-6f)
        assertEquals(2_500L, defaults.debounceMs)
        assertEquals(700L, defaults.globalCooldownMs)
        assertEquals(listOf("记住这个", "高光", "咔"), defaults.highlightKeywords)
        assertEquals(listOf("锁定槽位", "锁定当前槽位", "锁定这个槽位"), defaults.lockSlotKeywords)

        // VlmConfig 总开关默认开启且可关闭（与设置页 / 取景页共用）
        assertTrue(VlmConfig().voiceCommandEnabled)
        assertFalse(VlmConfig(voiceCommandEnabled = false).voiceCommandEnabled)
        assertFalse(VlmConfig().copy(voiceCommandEnabled = false).voiceCommandEnabled)
    }

    // ------------------------------------------------------------------
    // 二、状态机：阈值 / 防抖 / 冷却 / 场景
    // ------------------------------------------------------------------

    @Test
    fun runtimeAcceptsHighlightOnlyWhileRecording() {
        val runtime = VoiceCommandRuntime()
        // 未录像：只提示，不执行、不占用防抖 / 冷却
        val ignored = runtime.onRecognized("记住这个", nowMs = 1_000L, isRecording = false)
        assertEquals(VoiceCommandOutcome.IGNORED_NOT_RECORDING, ignored.outcome)
        assertFalse(ignored.accepted)
        assertNull(ignored.action)
        assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, ignored.match?.action)
        assertEquals(0, runtime.acceptedCount)
        assertEquals(1, runtime.rejectedCount)

        // 立刻开录再说：不受上一次“未录像提示”影响
        val ok = runtime.onRecognized("记住这个", nowMs = 1_100L, isRecording = true)
        assertEquals(VoiceCommandOutcome.ACCEPTED, ok.outcome)
        assertTrue(ok.accepted)
        assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, ok.action)
        assertEquals(1, runtime.acceptedCount)
        assertTrue(ok.reason.contains("记住这个"))
    }

    @Test
    fun runtimeAcceptsLockSlotInStandbyAndWhileRecording() {
        val runtime = VoiceCommandRuntime()
        val standby = runtime.onRecognized("锁定槽位", nowMs = 10L, isRecording = false)
        assertEquals(VoiceCommandOutcome.ACCEPTED, standby.outcome)
        assertEquals(VoiceCommandAction.LOCK_SLOT, standby.action)

        val recording = runtime.onRecognized("锁定当前槽位", nowMs = 3_000L, isRecording = true)
        assertEquals(VoiceCommandOutcome.ACCEPTED, recording.outcome)
        assertEquals(VoiceCommandAction.LOCK_SLOT, recording.action)
        assertEquals(2, runtime.acceptedCount)
    }

    @Test
    fun runtimeSuppressesBelowThresholdWithoutConsumingCooldown() {
        val runtime = VoiceCommandRuntime()
        val weak = runtime.onRecognized("高光太强", nowMs = 500L, isRecording = true)
        assertEquals(VoiceCommandOutcome.BELOW_THRESHOLD, weak.outcome)
        assertFalse(weak.accepted)
        assertEquals(VoiceCommandMatchKind.CONTAINS, weak.match?.kind)
        assertTrue(weak.reason.contains("低于阈值"))
        assertEquals(0, runtime.acceptedCount)

        // 被阈值抑制的尝试不消耗防抖 / 冷却
        val strong = runtime.onRecognized("高光", nowMs = 520L, isRecording = true)
        assertEquals(VoiceCommandOutcome.ACCEPTED, strong.outcome)

        // 阈值可配置：0.80 时“高光点”(0.74) 被抑制，0.70 时可通过
        runtime.updateConfig(VoiceCommandConfig(confidenceThreshold = 0.80f))
        val strict = runtime.onRecognized("高光点", nowMs = 4_000L, isRecording = true)
        assertEquals(VoiceCommandOutcome.BELOW_THRESHOLD, strict.outcome)
        runtime.updateConfig(VoiceCommandConfig(confidenceThreshold = 0.70f))
        val normal = runtime.onRecognized("高光点", nowMs = 4_100L, isRecording = true)
        assertEquals(VoiceCommandOutcome.ACCEPTED, normal.outcome)
    }

    @Test
    fun runtimeDebouncesSameActionAndCoolsDownDifferentActions() {
        val runtime = VoiceCommandRuntime()
        val first = runtime.onRecognized("高光", nowMs = 10_000L, isRecording = true)
        assertEquals(VoiceCommandOutcome.ACCEPTED, first.outcome)

        // 同口令 2.5 秒内重复 → 防抖（含边界 2499ms）
        val dup = runtime.onRecognized("记住这个", nowMs = 12_499L, isRecording = true)
        assertEquals(VoiceCommandOutcome.SUPPRESSED_DEBOUNCE, dup.outcome)
        assertFalse(dup.accepted)
        assertTrue(dup.reason.contains("防抖"))

        // 不同口令但处于 0.7 秒全局冷却内 → 冷却
        val cooled = runtime.onRecognized("锁定槽位", nowMs = 10_699L, isRecording = true)
        assertEquals(VoiceCommandOutcome.SUPPRESSED_COOLDOWN, cooled.outcome)
        assertFalse(cooled.accepted)
        assertTrue(cooled.reason.contains("全局冷却"))

        // 恰好到 0.7 秒：不同口令放行
        val allowed = runtime.onRecognized("锁定槽位", nowMs = 10_700L, isRecording = true)
        assertEquals(VoiceCommandOutcome.ACCEPTED, allowed.outcome)

        // 同口令恰好到 2.5 秒：放行（以该口令上次被接受的时刻 10_000 计）
        val debouncePassed = runtime.onRecognized("高光", nowMs = 12_500L, isRecording = true)
        assertEquals(VoiceCommandOutcome.ACCEPTED, debouncePassed.outcome)
        assertEquals(3, runtime.acceptedCount)
        assertEquals(2, runtime.rejectedCount)
    }

    @Test
    fun runtimeSuppressedAttemptsDoNotSlideTheWindow() {
        val runtime = VoiceCommandRuntime()
        assertEquals(VoiceCommandOutcome.ACCEPTED, runtime.onRecognized("高光", 0L, isRecording = true).outcome)
        // 在窗口内多次重复被抑制，但不应把防抖窗口顺延
        assertEquals(VoiceCommandOutcome.SUPPRESSED_DEBOUNCE, runtime.onRecognized("高光", 1_500L, isRecording = true).outcome)
        assertEquals(VoiceCommandOutcome.SUPPRESSED_DEBOUNCE, runtime.onRecognized("高光", 2_000L, isRecording = true).outcome)
        assertEquals(VoiceCommandOutcome.ACCEPTED, runtime.onRecognized("高光", 2_500L, isRecording = true).outcome)
        assertEquals(2, runtime.acceptedCount)
    }

    @Test
    fun runtimeHandlesNoMatchAndEmptyText() {
        val runtime = VoiceCommandRuntime()
        val none = runtime.onRecognized("今天天气不错", 0L, isRecording = true)
        assertEquals(VoiceCommandOutcome.NO_MATCH, none.outcome)
        assertNull(none.match)
        val blank = runtime.onRecognized("  ，。 ", 10L, isRecording = true)
        assertEquals(VoiceCommandOutcome.NO_MATCH, blank.outcome)
        assertEquals(0, runtime.acceptedCount)
        assertEquals(2, runtime.rejectedCount)
    }

    @Test
    fun runtimeAcceptsCustomKeywordsAndHandlesClockGoingBackwards() {
        val runtime = VoiceCommandRuntime(
            VoiceCommandConfig(
                highlightKeywords = listOf("开拍"),
                lockSlotKeywords = listOf("切镜头"),
                confidenceThreshold = 0.70f,
                debounceMs = 1_000L,
                globalCooldownMs = 300L
            )
        )
        assertEquals(VoiceCommandAction.MARK_HIGHLIGHT, runtime.onRecognized("开拍", 5_000L, true).action)
        assertEquals(VoiceCommandOutcome.SUPPRESSED_DEBOUNCE, runtime.onRecognized("开拍", 5_500L, true).outcome)
        // 时钟回拨：不按负数差值误抑制，允许触发（调用方正常应使用单调时钟）
        val lock = runtime.onRecognized("切镜头", 1_000L, false)
        assertEquals(VoiceCommandOutcome.ACCEPTED, lock.outcome)
        assertEquals(VoiceCommandAction.LOCK_SLOT, lock.action)
        // 默认关键词已不在配置中
        assertEquals(VoiceCommandOutcome.NO_MATCH, runtime.onRecognized("高光", 9_000L, true).outcome)
    }

    // ------------------------------------------------------------------
    // 三、麦克风仲裁
    // ------------------------------------------------------------------

    private fun inputs(
        switchEnabled: Boolean = true,
        lifecycleStarted: Boolean = true,
        hasAudioPermission: Boolean = true,
        modelReady: Boolean = true,
        recordingActive: Boolean = false,
        recordingPending: Boolean = false,
        voiceNoteListening: Boolean = false,
        sharedCaptureSupported: Boolean = true
    ) = VoiceCommandMicInputs(
        switchEnabled = switchEnabled,
        lifecycleStarted = lifecycleStarted,
        hasAudioPermission = hasAudioPermission,
        modelReady = modelReady,
        recordingActive = recordingActive,
        recordingPending = recordingPending,
        voiceNoteListening = voiceNoteListening,
        sharedCaptureSupported = sharedCaptureSupported
    )

    @Test
    fun micPolicyStandbyAndGating() {
        assertEquals(VoiceCommandMicMode.OFF_DISABLED, VoiceCommandMicPolicy.resolve(inputs(switchEnabled = false)))
        assertEquals(VoiceCommandMicMode.INACTIVE, VoiceCommandMicPolicy.resolve(inputs(lifecycleStarted = false)))
        assertEquals(VoiceCommandMicMode.NO_PERMISSION, VoiceCommandMicPolicy.resolve(inputs(hasAudioPermission = false)))
        assertEquals(VoiceCommandMicMode.MODEL_NOT_READY, VoiceCommandMicPolicy.resolve(inputs(modelReady = false)))
        assertEquals(VoiceCommandMicMode.LISTENING_STANDBY, VoiceCommandMicPolicy.resolve(inputs()))
        assertTrue(VoiceCommandMicMode.LISTENING_STANDBY.isListening)
        assertEquals(
            com.cuelens.app.command.VoiceCommandCaptureMode.STANDBY,
            VoiceCommandMicMode.LISTENING_STANDBY.toCaptureMode()
        )
        // 关闭开关优先级最高（即使同时无权限 / 在录像）
        assertEquals(
            VoiceCommandMicMode.OFF_DISABLED,
            VoiceCommandMicPolicy.resolve(
                inputs(switchEnabled = false, lifecycleStarted = false, hasAudioPermission = false, recordingActive = true)
            )
        )
    }

    @Test
    fun micPolicyVoiceNotePausesEverythingAndHasHighestMicPriority() {
        assertEquals(
            VoiceCommandMicMode.PAUSED_VOICE_NOTE,
            VoiceCommandMicPolicy.resolve(inputs(voiceNoteListening = true))
        )
        // 说场记优先于录像共享监听
        assertEquals(
            VoiceCommandMicMode.PAUSED_VOICE_NOTE,
            VoiceCommandMicPolicy.resolve(inputs(voiceNoteListening = true, recordingActive = true))
        )
        assertEquals(
            VoiceCommandMicMode.PAUSED_VOICE_NOTE,
            VoiceCommandMicPolicy.resolve(inputs(voiceNoteListening = true, recordingPending = true))
        )
        assertFalse(VoiceCommandMicMode.PAUSED_VOICE_NOTE.isListening)
        assertNull(VoiceCommandMicMode.PAUSED_VOICE_NOTE.toCaptureMode())
        // 但开关关闭仍优先显示“已关闭”
        assertEquals(
            VoiceCommandMicMode.OFF_DISABLED,
            VoiceCommandMicPolicy.resolve(inputs(switchEnabled = false, voiceNoteListening = true))
        )
    }

    @Test
    fun micPolicyRecordingSwitchPauseSharedAndUnsupportedFallback() {
        // 录像启动中 / 停止收尾中：短暂暂停，不占用麦克风
        assertEquals(
            VoiceCommandMicMode.PAUSED_RECORDING_SWITCH,
            VoiceCommandMicPolicy.resolve(inputs(recordingPending = true))
        )
        // 即使本机不支持共享采集，切换瞬间仍显示“切换中”
        assertEquals(
            VoiceCommandMicMode.PAUSED_RECORDING_SWITCH,
            VoiceCommandMicPolicy.resolve(inputs(recordingPending = true, sharedCaptureSupported = false))
        )
        // 录像稳定进行：同应用共享麦克风
        val shared = VoiceCommandMicPolicy.resolve(inputs(recordingActive = true))
        assertEquals(VoiceCommandMicMode.LISTENING_SHARED, shared)
        assertTrue(shared.isListening)
        assertEquals(
            com.cuelens.app.command.VoiceCommandCaptureMode.SHARED_RECORDING,
            shared.toCaptureMode()
        )
        // 录像中模型未就绪：不采集
        assertEquals(
            VoiceCommandMicMode.MODEL_NOT_READY,
            VoiceCommandMicPolicy.resolve(inputs(recordingActive = true, modelReady = false))
        )
        // 本机共享采集失败：录像中暂停，录像结束后自动回到待机监听
        assertEquals(
            VoiceCommandMicMode.PAUSED_RECORDING_UNSUPPORTED,
            VoiceCommandMicPolicy.resolve(inputs(recordingActive = true, sharedCaptureSupported = false))
        )
        assertEquals(
            VoiceCommandMicMode.LISTENING_STANDBY,
            VoiceCommandMicPolicy.resolve(inputs(recordingActive = false, sharedCaptureSupported = false))
        )
        // 状态短文案非空且如实描述
        for (mode in VoiceCommandMicMode.entries) {
            assertTrue(mode.shortStatus.isNotBlank())
            assertTrue(mode.displayName.isNotBlank())
        }
        assertTrue(VoiceCommandMicMode.LISTENING_SHARED.shortStatus.contains("共享"))
        assertTrue(VoiceCommandMicMode.PAUSED_VOICE_NOTE.shortStatus.contains("说场记"))
    }

    // ------------------------------------------------------------------
    // 四、槽位目标解析
    // ------------------------------------------------------------------

    private val slots = listOf(
        VoiceSlotOption(id = 11L, title = "门头环境远景", orderIndex = 0, isCompleted = true),
        VoiceSlotOption(id = 12L, title = "招牌特写", orderIndex = 1, isCompleted = false),
        VoiceSlotOption(id = 13L, title = "现场口述", orderIndex = 2, isCompleted = false)
    )

    @Test
    fun targetResolverPrefersLockedSlotThenDirectorThenGapRadarThenFirstIncomplete() {
        // 1) 已锁定槽位 → 再说一次解锁
        val locked = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots,
            lockedSlotId = 12L,
            liveDirectorMatchedTitle = "现场口述",
            gapRadarSuggestedTitle = "现场口述"
        )!!
        assertEquals(12L, locked.slotId)
        assertTrue(locked.willUnlock)
        assertTrue(locked.basis.contains("解锁"))

        // 2) AI 导演匹配
        val director = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots,
            lockedSlotId = null,
            liveDirectorMatchedTitle = " 现场口述 ",
            gapRadarSuggestedTitle = "招牌特写"
        )!!
        assertEquals(13L, director.slotId)
        assertEquals("现场口述", director.title)
        assertFalse(director.willUnlock)
        assertTrue(director.basis.contains("AI"))

        // 3) 缺口雷达建议
        val radar = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots,
            lockedSlotId = null,
            liveDirectorMatchedTitle = null,
            gapRadarSuggestedTitle = "招牌特写"
        )!!
        assertEquals(12L, radar.slotId)
        assertTrue(radar.basis.contains("缺口雷达"))

        // 4) 兜底：按 orderIndex 的第一个未完成槽位
        val fallback = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots.reversed(),
            lockedSlotId = null,
            liveDirectorMatchedTitle = null,
            gapRadarSuggestedTitle = "自由补充高光镜头"
        )!!
        assertEquals(12L, fallback.slotId)
        assertTrue(fallback.basis.contains("未完成"))
    }

    @Test
    fun targetResolverFallsBackWhenLockedIdMissingOrAllCompletedOrEmpty() {
        // 已锁定 id 不在列表里（例如项目已切换）→ 跳过并走后续解析
        val missingLock = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots,
            lockedSlotId = 999L,
            liveDirectorMatchedTitle = null,
            gapRadarSuggestedTitle = null
        )!!
        assertEquals(12L, missingLock.slotId)
        assertFalse(missingLock.willUnlock)

        // 全部完成 → 取排序后的第一个槽位
        val completed = slots.map { it.copy(isCompleted = true) }.reversed()
        val allDone = VoiceCommandTargetResolver.resolveLockTarget(slots = completed)!!
        assertEquals(11L, allDone.slotId)
        assertEquals("门头环境远景", allDone.title)
        assertTrue(allDone.basis.contains("全部已完成"))

        // 空槽位 → null（UI 只提示不锁定）
        assertNull(VoiceCommandTargetResolver.resolveLockTarget(slots = emptyList()))
        // 空标题 / 空白标题不作为匹配依据
        val blankTitle = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots,
            liveDirectorMatchedTitle = "   ",
            gapRadarSuggestedTitle = ""
        )!!
        assertEquals(12L, blankTitle.slotId)
    }

    // ------------------------------------------------------------------
    // 四之二、任务卡 02：语音选镜读取统一引擎结果（与手机 / 平板 / 耳机 / 遥控 / 首页 / 收工检查同源）
    // ------------------------------------------------------------------

    @Test
    fun targetResolverUsesUnifiedNextSlotAndMarksOptionalRetake() {
        // 统一引擎给出的下一镜（缺口）：优先于旧标题匹配，并带上引擎依据。
        val gap = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots,
            lockedSlotId = null,
            liveDirectorMatchedTitle = null,
            gapRadarSuggestedTitle = "现场口述",
            unifiedNextSlotId = 12L,
            unifiedNextIsOptionalRetake = false,
            unifiedNextBasisLabel = "缺口推荐：分镜计划中还缺少这个目标"
        )!!
        assertEquals(12L, gap.slotId)
        assertFalse(gap.willUnlock)
        assertTrue(gap.basis.contains("缺口推荐"))

        // 已锁定槽位优先：再说一次即解锁，不会被统一「下一镜」覆盖。
        val locked = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots,
            lockedSlotId = 13L,
            unifiedNextSlotId = 12L,
            unifiedNextIsOptionalRetake = false
        )!!
        assertEquals(13L, locked.slotId)
        assertTrue(locked.willUnlock)

        // 无缺口：统一引擎指向可选补拍槽位，依据明确写「可选补拍」。
        val optional = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots,
            lockedSlotId = null,
            unifiedNextSlotId = 13L,
            unifiedNextIsOptionalRetake = true,
            unifiedNextBasisLabel = "无必需缺口，进入可选补拍"
        )!!
        assertEquals(13L, optional.slotId)
        assertFalse(optional.willUnlock)
        assertTrue("可选补拍依据：${optional.basis}", optional.basis.contains("可选补拍"))
        // 只给标记不给文案时也会补上「可选补拍」说明。
        val optionalNoLabel = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots,
            unifiedNextSlotId = 12L,
            unifiedNextIsOptionalRetake = true
        )!!
        assertEquals(12L, optionalNoLabel.slotId)
        assertTrue(optionalNoLabel.basis.contains("可选补拍"))

        // 统一槽位 id 不在列表里（例如槽位刚被重建）→ 安全跳过并走旧口径。
        val staleUnified = VoiceCommandTargetResolver.resolveLockTarget(
            slots = slots,
            unifiedNextSlotId = 999L,
            gapRadarSuggestedTitle = "招牌特写"
        )!!
        assertEquals(12L, staleUnified.slotId)
        assertTrue(staleUnified.basis.contains("缺口雷达"))
    }

    @Test
    fun targetResolverUsesUnifiedCoveredFlagInsteadOfStaleCompletion() {
        // 旧 isCompleted 过期：11 标为已完成但实际没有可用素材；12 标为未完成但已有可用素材（仅候选）。
        // 统一 covered / confirmed 口径下，第一个「未覆盖」槽位是 11，而不是旧口径里的 12。
        val unifiedOptions = listOf(
            VoiceSlotOption(id = 11L, title = "门头环境远景", orderIndex = 0, isCompleted = false, covered = false, confirmed = false),
            VoiceSlotOption(id = 12L, title = "招牌特写", orderIndex = 1, isCompleted = true, covered = true, confirmed = false),
            VoiceSlotOption(id = 13L, title = "现场口述", orderIndex = 2, isCompleted = false, covered = false, confirmed = false)
        )
        val fallback = VoiceCommandTargetResolver.resolveLockTarget(slots = unifiedOptions)!!
        assertEquals(11L, fallback.slotId)
        assertFalse(fallback.willUnlock)
        assertTrue(fallback.basis.contains("未完成"))

        // 全部覆盖但都只是候选（confirmed=false）：没有可确认的进度，但兜底仍返回第一个槽位。
        val allCandidate = unifiedOptions.map { it.copy(covered = true, confirmed = false, isCompleted = false) }
        val allCovered = VoiceCommandTargetResolver.resolveLockTarget(
            slots = allCandidate,
            unifiedNextSlotId = 12L,
            unifiedNextIsOptionalRetake = true,
            unifiedNextBasisLabel = "无必需缺口，进入可选补拍"
        )!!
        assertEquals(12L, allCovered.slotId)
        assertTrue(allCovered.basis.contains("可选补拍"))
    }

    // ------------------------------------------------------------------
    // 五、纯 Kotlin 端点切分器（合成信号）
    // ------------------------------------------------------------------

    private val sr = 16_000

    private fun silencePcm(ms: Int): ShortArray = ShortArray(sr * ms / 1000)

    private fun toPcm(raw: DoubleArray, targetRms: Double): ShortArray {
        var sum = 0.0
        for (v in raw) sum += v * v
        val cur = sqrt(sum / raw.size.coerceAtLeast(1))
        val k = if (cur > 1e-12) targetRms / cur else 0.0
        return ShortArray(raw.size) { i -> (raw[i] * k).coerceIn(-32767.0, 32767.0).toInt().toShort() }
    }

    private fun whiteNoisePcm(ms: Int, rms: Double, seed: Long): ShortArray {
        val rnd = Random(seed)
        val n = sr * ms / 1000
        return toPcm(DoubleArray(n) { rnd.nextGaussian() }, rms)
    }

    private fun sinePcm(ms: Int, freq: Double, rms: Double): ShortArray {
        val n = sr * ms / 1000
        return toPcm(DoubleArray(n) { sin(2.0 * PI * freq * it / sr) }, rms)
    }

    /** 音节突发“类语音”信号：110ms 静音 + 110ms 多谐波突发循环（只用于单测连续语音封顶切句）。 */
    private fun syllabicPcm(ms: Int, burstRms: Double): ShortArray {
        val n = sr * ms / 1000
        val out = DoubleArray(n)
        val burstLen = sr * 110 / 1000
        val cycle = burstLen * 2
        for (i in 0 until n) {
            if (i % cycle < burstLen) {
                val t = i.toDouble() / sr
                out[i] = sin(2.0 * PI * 220.0 * t) + 0.5 * sin(2.0 * PI * 440.0 * t) + 0.25 * sin(2.0 * PI * 880.0 * t)
            }
        }
        // 只按突发段能量归一化，使突发段 RMS 约等于 burstRms
        var sum = 0.0
        var count = 0
        for (i in 0 until n) {
            if (i % cycle < burstLen) {
                sum += out[i] * out[i]
                count++
            }
        }
        val cur = sqrt(sum / count.coerceAtLeast(1))
        val k = if (cur > 1e-12) burstRms / cur else 0.0
        return ShortArray(n) { i -> (out[i] * k).coerceIn(-32767.0, 32767.0).toInt().toShort() }
    }

    private fun concat(vararg parts: ShortArray): ShortArray {
        val out = ShortArray(parts.sumOf { it.size })
        var pos = 0
        for (part in parts) {
            System.arraycopy(part, 0, out, pos, part.size)
            pos += part.size
        }
        return out
    }

    private fun rmsOf(samples: ShortArray, from: Int = 0, to: Int = samples.size): Double {
        val s = from.coerceAtLeast(0)
        val e = to.coerceAtMost(samples.size)
        if (e <= s) return 0.0
        var sum = 0.0
        for (i in s until e) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / (e - s))
    }

    @Test
    fun segmenterIgnoresSilenceAndQuietNoise() {
        val seg = VoiceCommandSegmenter()
        val silent = seg.feed(silencePcm(2_000))
        assertTrue(silent.isEmpty())
        assertEquals(60f, seg.currentNoiseFloor, 0.5f)

        val quietNoise = seg.feed(whiteNoisePcm(3_000, 120.0, seed = 1L))
        assertTrue(quietNoise.isEmpty())
        // 底噪自适应到安静背景附近，门限随之抬高
        assertTrue(seg.currentNoiseFloor in 90f..140f)
        assertEquals(seg.currentThreshold, maxOf(320f, seg.currentNoiseFloor * 3.0f), 1e-3f)
        assertFalse(seg.isInSpeech)
    }

    @Test
    fun segmenterCutsSingleUtteranceWithPreRollAndPostRollTrim() {
        val seg = VoiceCommandSegmenter()
        val pcm = concat(
            silencePcm(600),
            sinePcm(500, 300.0, 2_500.0),
            silencePcm(800)
        )
        val out = ArrayList<VoiceUtterance>()
        // 逐 20ms 帧喂入，模拟 AudioRecord 帧读取
        var pos = 0
        while (pos < pcm.size) {
            val end = minOf(pos + 320, pcm.size)
            out += seg.feed(pcm, pos, end - pos)
            pos = end
        }
        assertEquals(1, out.size)
        val u = out[0]
        assertEquals(500, u.speechMs)
        // 预卷 240ms（其中 40ms 为起始候选帧）+ 剩余 460ms 语音 + 尾音 120ms = 820ms
        assertEquals(820, u.durationMs)
        assertEquals(41 * 320, u.sampleCount)
        assertTrue(u.peakRms >= 2_300f)
        // 句首 200ms 为预卷静音，随后是完整语音
        assertTrue(rmsOf(u.pcm16k, 0, 3_200) < 5.0)
        assertTrue(rmsOf(u.pcm16k, 3_200, 11_200) > 2_000.0)
        // 句尾只保留 120ms 保护余量
        assertTrue(rmsOf(u.pcm16k, 11_200, u.sampleCount) < 5.0)
        assertFalse(seg.isInSpeech)
    }

    @Test
    fun segmenterOutputIsIndependentOfFeedChunkSize() {
        val pcm = concat(
            silencePcm(400),
            sinePcm(400, 250.0, 2_200.0),
            silencePcm(1_600),
            sinePcm(300, 400.0, 2_600.0),
            silencePcm(900)
        )
        val whole = VoiceCommandSegmenter().feed(pcm)
        assertEquals(2, whole.size)
        assertEquals(listOf(400, 300), whole.map { it.speechMs })

        for (chunk in listOf(1, 7, 160, 319, 320, 321, 640, 1_000, 4_096)) {
            val seg = VoiceCommandSegmenter()
            val collected = ArrayList<VoiceUtterance>()
            var pos = 0
            while (pos < pcm.size) {
                val end = minOf(pos + chunk, pcm.size)
                collected += seg.feed(pcm, pos, end - pos)
                pos = end
            }
            assertEquals("chunk=$chunk 句数不一致", whole.size, collected.size)
            for (i in whole.indices) {
                assertEquals("chunk=$chunk speechMs", whole[i].speechMs, collected[i].speechMs)
                assertEquals("chunk=$chunk samples", whole[i].sampleCount, collected[i].sampleCount)
                assertTrue("chunk=$chunk pcm 内容不一致", whole[i].pcm16k.contentEquals(collected[i].pcm16k))
            }
        }
    }

    @Test
    fun segmenterDropsShortClicksAndTooShortBursts() {
        val seg = VoiceCommandSegmenter()
        // 单帧（20ms）满幅脉冲
        val singleFrameBurst = concat(silencePcm(300), ShortArray(320) { 20_000 }, silencePcm(600))
        assertTrue(seg.feed(singleFrameBurst).isEmpty())

        // 3 帧（60ms）突发：进入说话但有效语音不足 140ms → 丢弃
        val seg2 = VoiceCommandSegmenter()
        val shortBurst = concat(silencePcm(300), sinePcm(60, 500.0, 3_000.0), silencePcm(700))
        assertTrue(seg2.feed(shortBurst).isEmpty())

        // 同一会话后续正常语音仍可被检出（丢弃后正确进入不应期并恢复；先喂 40ms 静音渡过残余不应期）
        val normal = concat(silencePcm(40), sinePcm(300, 300.0, 2_500.0), silencePcm(800))
        val out = seg2.feed(normal)
        assertEquals(1, out.size)
        assertEquals(300, out[0].speechMs)
    }

    @Test
    fun segmenterCapsContinuousSpeechAtMaxUtteranceAndKeepsVaryingSpeech() {
        val seg = VoiceCommandSegmenter()
        val pcm = concat(silencePcm(400), syllabicPcm(8_000, 2_600.0))
        val out = seg.feed(pcm)
        assertTrue("连续语音应被切出多句，实际 ${out.size}", out.size in 2..3)
        val maxSamples = 16_000 * 2_400 / 1000
        for (u in out) {
            assertEquals(maxSamples, u.sampleCount)
            assertEquals(2_400, u.durationMs)
            assertTrue("每句都应有足够语音帧: ${u.speechMs}", u.speechMs >= 800)
        }
        // 连续语音（能量起伏明显）不应被当成稳态噪声丢弃
        assertEquals(0, seg.steadyNoiseRejects)
    }

    @Test
    fun segmenterTreatsSessionStartSteadyLoudNoiseAsNoiseNotSpeech() {
        // 会话一开始就是平稳强噪声（如风扇）：起始校准直接抬高底噪，不触发 ASR
        val seg = VoiceCommandSegmenter()
        val out = seg.feed(whiteNoisePcm(5_000, 1_500.0, seed = 7L))
        assertTrue(out.isEmpty())
        assertEquals(1_200f, seg.currentNoiseFloor, 1f)
        assertEquals(3_600f, seg.currentThreshold, 1f)
        assertEquals(0, seg.steadyNoiseRejects)
    }

    @Test
    fun segmenterDiscardsMidSessionSteadyLoudNoiseAndRaisesNoiseFloor() {
        val seg = VoiceCommandSegmenter()
        val quiet = whiteNoisePcm(1_000, 100.0, seed = 11L)
        // 安静背景：底噪 ≈100，门限 320
        assertTrue(seg.feed(quiet).isEmpty())
        assertTrue(seg.currentNoiseFloor in 80f..120f)

        // 中途突发平稳强噪声（6 秒，RMS 1500）：满 2.4 秒时因能量起伏极小判为稳态噪声 → 丢弃并抬高底噪
        val loudSteady = whiteNoisePcm(6_000, 1_500.0, seed = 12L)
        val out = seg.feed(loudSteady)
        assertTrue("稳态强噪声不应上送 ASR", out.isEmpty())
        assertEquals(1, seg.steadyNoiseRejects)
        assertTrue("底噪应被抬高到 900 以上，实际 ${seg.currentNoiseFloor}", seg.currentNoiseFloor >= 895f)

        // 底噪抬高后：同样 1500 RMS 的稳态噪声不再触发；但明显更响的语音（RMS 5000）仍能切出
        val moreSteady = whiteNoisePcm(3_000, 1_500.0, seed = 13L)
        assertTrue(seg.feed(moreSteady).isEmpty())
        val veryLoudSpeech = concat(sinePcm(400, 300.0, 5_000.0), silencePcm(800))
        val detected = seg.feed(veryLoudSpeech)
        assertEquals(1, detected.size)
        assertEquals(400, detected[0].speechMs)
    }

    @Test
    fun segmenterAdaptsNoiseFloorAndDetectsSpeechAboveAdaptedThreshold() {
        val seg = VoiceCommandSegmenter()
        // 1.5 秒环境噪声 RMS 150 → 底噪约 150，门限 = max(320, 450) = 450
        assertTrue(seg.feed(whiteNoisePcm(1_500, 150.0, seed = 21L)).isEmpty())
        assertTrue(seg.currentNoiseFloor in 130f..170f)
        assertTrue(seg.currentThreshold >= 440f)

        // 500ms 语音（RMS 1800）远高于自适应门限 → 检出
        val out = seg.feed(concat(sinePcm(500, 320.0, 1_800.0), whiteNoisePcm(800, 150.0, seed = 22L)))
        assertEquals(1, out.size)
        assertEquals(500, out[0].speechMs)
        assertTrue(out[0].peakRms > 1_500f)
    }

    @Test
    fun segmenterResetClearsInFlightUtteranceAndNoiseEstimate() {
        val seg = VoiceCommandSegmenter()
        // 先制造一次高层底噪与“说话中”状态
        seg.feed(whiteNoisePcm(1_000, 900.0, seed = 31L))
        assertTrue(seg.currentNoiseFloor >= 700f)
        seg.feed(sinePcm(300, 300.0, 6_000.0))
        assertTrue(seg.isInSpeech)

        seg.reset()
        assertFalse(seg.isInSpeech)
        assertEquals(80f, seg.currentNoiseFloor, 0.5f)

        // reset 后旧的在途语音不会输出，新语音可正常切出
        assertTrue(seg.feed(silencePcm(600)).isEmpty())
        val out = seg.feed(concat(sinePcm(260, 300.0, 2_400.0), silencePcm(700)))
        assertEquals(1, out.size)
        assertEquals(260, out[0].speechMs)
    }

    @Test
    fun segmenterHandlesOffsetAndEmptyInputGracefully() {
        val seg = VoiceCommandSegmenter()
        assertTrue(seg.feed(ShortArray(0)).isEmpty())
        assertTrue(seg.feed(silencePcm(100), offset = 50, length = 0).isEmpty())
        val pcm = concat(silencePcm(200), sinePcm(300, 300.0, 2_500.0), silencePcm(700))
        // 使用 offset 只喂入「100ms 静音 + 300ms 语音 + 700ms 静音」的切片
        val out = seg.feed(pcm, offset = 100 * sr / 1000, length = pcm.size - 100 * sr / 1000)
        assertEquals(1, out.size)
        assertEquals(300, out[0].speechMs)
    }
}
