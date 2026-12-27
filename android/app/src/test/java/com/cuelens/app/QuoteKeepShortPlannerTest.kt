package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningOrigin
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.meaning.MeaningText
import com.cuelens.app.meaning.TranscriptionConfidence
import com.cuelens.app.quote.KeepShortDraftKind
import com.cuelens.app.quote.KeepShortIssueCode
import com.cuelens.app.quote.KeepShortPlannerInput
import com.cuelens.app.quote.KeepShortRecheckInput
import com.cuelens.app.quote.KeepShortReviewKind
import com.cuelens.app.quote.KeepShortSegmentRole
import com.cuelens.app.quote.KeepShortTarget
import com.cuelens.app.quote.KeepShortCandidatePlan
import com.cuelens.app.quote.QuoteKeepShortPlanner
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.SourceWindow
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S03 · 「保留原话做短版」规划器回归测试（纯 JVM，构造输入，不代表真人 / 真实素材结论）。
 * 覆盖：重复字幕、否定、转折、范围、数字、合理精简、0.5× / 1.5×、片段被拆、超预算、切换项目、
 * 取消（不保存即不改动）、锁定、撤销相关指纹、只有可保留声音没有可用补充画面、换画面失效、主轨静音、
 * 片段级 / 低可信 / 已剪掉、候选计划复用、旧原意确认不迁移。
 */
class QuoteKeepShortPlannerTest {

    private val project = 7L
    private val mainQuote = "窗边很适合自习，但我坐的这桌没看到插座"

    private fun clip(
        id: Long,
        durationMs: Long,
        order: Int,
        path: String = "clip$id.mp4",
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1f,
        include: Boolean = true,
        locked: Boolean = false,
        volumeGain: Float = 1f,
        redactionJson: String = "",
        subtitleDraft: String = "",
        voiceNote: String = "",
        scanJson: String = ""
    ) = ClipEntity(
        id = id,
        projectId = project,
        filePath = path,
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        timelineOrder = order,
        includeInEdit = include,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed,
        userLocked = locked,
        volumeGain = volumeGain,
        manualRedactRegionsJson = redactionJson,
        subtitleDraft = subtitleDraft,
        voiceNote = voiceNote,
        sensitiveScanJson = scanJson
    )

    private fun cue(id: Long, clipId: Long, start: Long, end: Long, text: String) =
        SubtitleCueEntity(
            id = id,
            projectId = project,
            clipId = clipId,
            startMs = start,
            endMs = end,
            textZh = text
        )

    private fun input(
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        lineKey: String,
        target: KeepShortTarget = KeepShortTarget.S15,
        manual: SourceWindow? = null,
        manualConfirmed: Boolean = false,
        listenConfirmed: Boolean = false,
        replacements: List<PictureReplacementAssociation> = emptyList(),
        plans: List<KeepShortCandidatePlan> = emptyList(),
        stored: List<MeaningSourceRecord> = emptyList(),
        decisions: List<MeaningDecision> = emptyList(),
        sensitiveRedactionEnabled: Boolean = false,
        blurPasserbyFaces: Boolean = false,
        fileExists: (String) -> Boolean = { true },
        projectId: Long = project
    ): KeepShortPlannerInput {
        val lines = QuotePictureEngine.buildLines(clips, cues)
        val line = requireNotNull(lines.firstOrNull { it.key == lineKey }) { "missing line $lineKey in ${lines.map { it.key }}" }
        val clip = clips.first { it.id == line.clipId }
        val low = QuoteKeepShortPlanner.isLowConfidence(project, line, stored)
        val binding = QuoteKeepShortPlanner.bindLine(
            projectId = project,
            line = line,
            sourceKey = clip.filePath,
            lowConfidence = low,
            occurrenceLabel = QuoteKeepShortPlanner.occurrenceLabels(lines)[line.key].orEmpty()
        )
        return KeepShortPlannerInput(
            projectId = projectId,
            projectTitle = "S03 测试工程",
            clips = clips,
            cues = cues,
            quote = binding,
            target = target,
            manualRange = manual,
            manualRangeConfirmed = manualConfirmed,
            listenConfirmed = listenConfirmed,
            pictureReplacements = replacements,
            candidatePlans = plans,
            storedSources = stored,
            decisions = decisions,
            facts = emptyList(),
            sensitiveRedactionEnabled = sensitiveRedactionEnabled,
            blurPasserbyFaces = blurPasserbyFaces,
            fileExists = fileExists,
            nowMs = 1_700_000_000_000L
        )
    }

    // ------------------------------------------------------------------
    // 重复字幕：按位置区分，不按文本匹配
    // ------------------------------------------------------------------

    @Test
    fun duplicateSubtitleBindsByPositionNotText() {
        val c1 = clip(1, 30_000, order = 0)
        val cues = listOf(
            cue(11, 1, 2_000, 5_000, "窗边很适合自习"),
            cue(12, 1, 20_000, 24_000, "窗边很适合自习")
        )
        val lines = QuotePictureEngine.buildLines(listOf(c1), cues)
        assertEquals(listOf("cue:11", "cue:12"), lines.map { it.key })
        val labels = QuoteKeepShortPlanner.occurrenceLabels(lines)
        assertEquals("第 1 处 / 共 2 处", labels["cue:11"])
        assertEquals("第 2 处 / 共 2 处", labels["cue:12"])
        val options = QuoteKeepShortPlanner.buildOptions(project, listOf(c1), cues)
        assertEquals("第 2 处 / 共 2 处", options.first { it.key == "cue:12" }.occurrenceLabel)
        assertEquals(12L, options.first { it.key == "cue:12" }.cueId)

        // 绑定第二处：保护版只取 20–24 秒，不会误取第一处 2–5 秒
        val second = QuoteKeepShortPlanner.plan(input(listOf(c1), cues, "cue:12"))
        val p2 = requireNotNull(second.protected)
        assertEquals(1, p2.segments.size)
        assertEquals(KeepShortSegmentRole.QUOTE, p2.segments[0].role)
        assertEquals(20_000L, p2.segments[0].sourceStartMs)
        assertEquals(24_000L, p2.segments[0].sourceEndMs)
        assertEquals(12L, p2.quoteBinding.cueId)
        assertTrue(p2.quotePreserved)
        // 已按位置保留第二处：第一处同文重复句被剪掉不再误报为保护版丢原句
        assertTrue(p2.meaningItems.isEmpty())
        assertTrue(p2.quoteMeaningNote.contains("未发现这句的改意提示"))
        // 普通版 15 秒取 0–15 秒：只包含第一处，不包含第二处 → 照实显示未保留
        val o2 = requireNotNull(second.ordinary)
        assertEquals(15_000L, o2.totalPlayMs)
        assertFalse(o2.quotePreserved)
        assertTrue(o2.quotePreservedNote.contains("未完整包含"))

        // 绑定第一处：普通版 0–15 秒完整包含第一处 → 照实显示普通版也保留
        val first = QuoteKeepShortPlanner.plan(input(listOf(c1), cues, "cue:11"))
        val o1 = requireNotNull(first.ordinary)
        assertTrue(o1.quotePreserved)
        assertTrue(o1.quotePreservedNote.contains("普通版也完整保留了这句原话"))
        val p1 = requireNotNull(first.protected)
        assertEquals(2_000L, p1.segments[0].sourceStartMs)
        assertEquals(5_000L, p1.segments[0].sourceEndMs)
    }

    // ------------------------------------------------------------------
    // 主例：转折 + 否定 + 范围；普通版丢原意，保护版完整保留
    // ------------------------------------------------------------------

    @Test
    fun mainExampleProtectedKeepsWholeSentenceWhileOrdinaryLosesIt() {
        val c1 = clip(1, 10_000, order = 0)
        val c2 = clip(2, 20_000, order = 1)
        val cues = listOf(
            cue(1, 1, 1_000, 9_000, "今天来图书馆看看"),
            cue(2, 2, 8_000, 14_000, mainQuote)
        )
        val set = QuoteKeepShortPlanner.plan(input(listOf(c1, c2), cues, "cue:2"))
        assertTrue(set.issues.none { it.isBlocking })
        assertEquals(KeepShortTarget.S15, set.target)

        val ordinary = requireNotNull(set.ordinary)
        val protected = requireNotNull(set.protected)
        // 普通版：第 1 段 10 秒 + 第 2 段前 5 秒 → 只到源 5 秒，原句 8–14 秒被剪掉
        assertEquals(15_000L, ordinary.totalPlayMs)
        assertFalse(ordinary.quotePreserved)
        assertTrue(ordinary.quotePreservedNote.contains("未完整包含"))
        assertTrue(ordinary.meaningItems.any { item -> item.kinds.any { it.contains("转折后的内容被剪掉") } })
        assertTrue(ordinary.meaningItems.any { item -> item.kinds.any { it.contains("否定词被去掉") } })
        val ordinaryKinds = ordinary.reviewItems.map { it.kind }.toSet()
        assertTrue(KeepShortReviewKind.CONTRAST in ordinaryKinds)
        assertTrue(KeepShortReviewKind.NEGATION in ordinaryKinds)
        assertTrue(KeepShortReviewKind.SCOPE in ordinaryKinds)
        assertTrue(ordinary.reviewItems.any { it.kind == KeepShortReviewKind.SCOPE && it.title.contains("这桌") })

        // 保护版：原句前置 8–14 秒（6 秒）+ 第 1 段前 9 秒 = 15 秒；原声、同步字幕与锁定字段不变
        assertEquals(15_000L, protected.totalPlayMs)
        assertTrue(protected.quotePreserved)
        assertTrue(protected.quotePreservedNote.contains("原声 + 同步字幕"))
        assertEquals(2, protected.segments.size)
        assertEquals(KeepShortSegmentRole.QUOTE, protected.segments[0].role)
        assertEquals(2L, protected.segments[0].clipId)
        assertEquals(8_000L, protected.segments[0].sourceStartMs)
        assertEquals(14_000L, protected.segments[0].sourceEndMs)
        assertEquals(1L, protected.segments[1].clipId)
        assertEquals(0L, protected.segments[1].sourceStartMs)
        assertEquals(9_000L, protected.segments[1].sourceEndMs)
        // 保护版没有丢原句：原意规则检查对这句无提示；转折 / 否定 / 范围仍列为需复核
        assertTrue(protected.meaningItems.none { item ->
            item.kinds.any { it.contains("转折后的内容被剪掉") || it.contains("否定词被去掉") || it.contains("范围限定被去掉") }
        })
        assertTrue(protected.quoteMeaningNote.contains("未发现这句的改意提示"))
        val protectedKinds = protected.reviewItems.map { it.kind }.toSet()
        assertTrue(KeepShortReviewKind.CONTRAST in protectedKinds)
        assertTrue(KeepShortReviewKind.NEGATION in protectedKinds)
        assertTrue(KeepShortReviewKind.SCOPE in protectedKinds)
        // 原声与同步字幕都保留：草稿字幕仍含原句完整文本；音量与速度未改
        assertTrue(protected.cues.any { it.clipId == 2L && it.textZh == mainQuote })
        assertEquals(1f, protected.includedClips.first { it.id == 2L }.volumeGain)
        assertEquals(1f, protected.includedClips.first { it.id == 2L }.speed)
        assertEquals(1f, protected.includedClips.first { it.id == 1L }.speed)
        // 预算口径如实写入变化清单：按变速后播放时长、重叠只计一次、未改动速度
        assertTrue(protected.changes.any { it.contains("按变速后的播放时长计") })
        assertTrue(protected.changes.any { it.contains("未改动任何片段速度") })
    }

    // ------------------------------------------------------------------
    // 合理精简：普通版若也完整保留原意，照实显示
    // ------------------------------------------------------------------

    @Test
    fun ordinaryAlsoPreservesQuoteShownTruthfully() {
        val c1 = clip(1, 20_000, order = 0)
        val cues = listOf(cue(5, 1, 2_000, 8_000, mainQuote))
        val set = QuoteKeepShortPlanner.plan(input(listOf(c1), cues, "cue:5"))
        val ordinary = requireNotNull(set.ordinary)
        val protected = requireNotNull(set.protected)
        // 普通版 0–15 秒完整覆盖 2–8 秒原句
        assertTrue(ordinary.quotePreserved)
        assertTrue(ordinary.quotePreservedNote.contains("普通版也完整保留了这句原话"))
        assertTrue(ordinary.quoteMeaningNote.contains("未发现这句的改意提示"))
        assertTrue(ordinary.meaningItems.isEmpty())
        // 保护版只有原句 2–8 秒（6 秒），无其他镜头可补：不强行加速、不截句
        assertEquals(6_000L, protected.totalPlayMs)
        assertEquals(1, protected.segments.size)
        assertEquals(2_000L, protected.segments[0].sourceStartMs)
        assertEquals(8_000L, protected.segments[0].sourceEndMs)
        assertTrue(protected.changes.any { it.contains("可用素材不足") })
        assertEquals(1f, protected.includedClips.first().speed)
    }

    // ------------------------------------------------------------------
    // 范围 + 数字：完整保留原句文本，普通版丢句时规则提示范围 / 数值
    // ------------------------------------------------------------------

    @Test
    fun scopeAndNumbersKeptVerbatimAndReportedWhenLost() {
        val quoteText = "这桌只有2个插座，全店一共15分钟免费自习"
        val c1 = clip(1, 15_000, order = 0)
        val c2 = clip(2, 20_000, order = 1)
        val cues = listOf(
            cue(1, 1, 1_000, 4_000, "开场白"),
            cue(2, 2, 4_000, 10_000, quoteText)
        )
        val set = QuoteKeepShortPlanner.plan(input(listOf(c1, c2), cues, "cue:2"))
        val ordinary = requireNotNull(set.ordinary)
        val protected = requireNotNull(set.protected)
        // 普通版 15 秒 = 第 1 段整段，原句所在第 2 段未入剪
        assertFalse(ordinary.quotePreserved)
        assertTrue(ordinary.meaningItems.any { item -> item.kinds.any { it.contains("范围限定被去掉") } })
        assertTrue(ordinary.meaningItems.any { item -> item.kinds.any { it.contains("数值变化") } })
        // 保护版：原句 4–10 秒（6 秒）+ 第 1 段前 9 秒 = 15 秒；原句文本逐字保留
        assertEquals(15_000L, protected.totalPlayMs)
        assertTrue(protected.quotePreserved)
        val quoteClip = protected.includedClips.first { it.id == 2L }
        assertEquals(4_000L, quoteClip.trimStartMs)
        assertEquals(10_000L, quoteClip.trimEndMs)
        assertEquals(quoteText, protected.cues.first { it.id == 2L }.textZh)
        val reviewTitles = protected.reviewItems.map { it.title }
        assertTrue(reviewTitles.any { it.contains("范围「这桌」") })
        assertTrue(reviewTitles.any { it.contains("数字「2个」") })
        assertTrue(reviewTitles.any { it.contains("数字「15分钟」") })
        // 普通版与保护版都没有把「这桌」扩大成「全店」
        assertFalse(protected.cues.any { it.textZh.contains("全店所有") })
    }

    // ------------------------------------------------------------------
    // 变速：按变速后的播放时长计预算（1.5× / 0.5×），不为凑时长强行加速
    // ------------------------------------------------------------------

    @Test
    fun budgetUsesPlayDurationAtOnePointFiveAndZeroPointFiveSpeed() {
        val fastQuote = clip(1, 20_000, order = 0, speed = 1.5f)
        val other = clip(2, 30_000, order = 1, speed = 1f)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))

        val set15 = QuoteKeepShortPlanner.plan(input(listOf(fastQuote, other), cues, "cue:3"))
        val p15 = requireNotNull(set15.protected)
        // 源 6 秒 ÷ 1.5 = 4 秒；其他镜头最多 11 秒（不是拿源 6 秒直接扣 15 秒）
        assertEquals(4_000L, p15.segments[0].playMs)
        assertEquals(11_000L, p15.segments[1].playMs)
        assertEquals(11_000L, p15.segments[1].sourceEndMs)
        assertEquals(15_000L, p15.totalPlayMs)
        assertEquals(1.5f, p15.includedClips.first { it.id == 1L }.speed)
        assertEquals(1f, p15.includedClips.first { it.id == 2L }.speed)
        assertEquals(15_000L, requireNotNull(set15.ordinary).totalPlayMs)

        // 0.5×：源 6 秒 → 12 秒；剩余预算 3 秒，补充镜头取 3 秒前缀，不加速
        val slowQuote = fastQuote.copy(speed = 0.5f)
        val setSlow = QuoteKeepShortPlanner.plan(input(listOf(slowQuote, other), cues, "cue:3"))
        val pSlow = requireNotNull(setSlow.protected)
        assertEquals(12_000L, pSlow.segments[0].playMs)
        assertEquals(3_000L, pSlow.segments[1].playMs)
        assertEquals(3_000L, pSlow.segments[1].sourceEndMs)
        assertEquals(15_000L, pSlow.totalPlayMs)
        assertEquals(0.5f, pSlow.includedClips.first { it.id == 1L }.speed)
        assertEquals(1f, pSlow.includedClips.first { it.id == 2L }.speed)
    }

    @Test
    fun neverForcesSpeedUpWhenBudgetIsTight() {
        val q = clip(1, 20_000, order = 0, speed = 1f)
        val slowOther = clip(2, 30_000, order = 1, speed = 0.5f)
        val cues = listOf(cue(3, 1, 0, 6_000, mainQuote))
        // 目标 15 秒：原句 6 秒 + 剩余 9 秒；0.5× 片段最多取 4.5 秒源 → 9 秒播放
        val set = QuoteKeepShortPlanner.plan(input(listOf(q, slowOther), cues, "cue:3"))
        val p = requireNotNull(set.protected)
        assertEquals(6_000L, p.segments[0].playMs)
        assertEquals(9_000L, p.segments[1].playMs)
        assertEquals(4_500L, p.segments[1].sourceEndMs)
        assertEquals(0.5f, p.includedClips.first { it.id == 2L }.speed)
        assertTrue(p.segments[1].note.contains("不加速"))
    }

    // ------------------------------------------------------------------
    // 锁定与重叠只计一次；超预算提示还差多少、允许改 30 秒或另选
    // ------------------------------------------------------------------

    @Test
    fun lockedContentPreservedAndOverlapCountedOnce() {
        // 锁定片段与保护原句重叠：合并为 6–14 秒（8 秒），不是 6 + 4 = 10 秒
        val q = clip(1, 20_000, order = 0)
        val lockedSibling = clip(2, 20_000, order = 1, path = "clip1.mp4", trimStartMs = 6_000, trimEndMs = 10_000, locked = true)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val set = QuoteKeepShortPlanner.plan(input(listOf(q, lockedSibling), cues, "cue:3"))
        val p = requireNotNull(set.protected)
        assertEquals(1, p.segments.size)
        assertEquals(KeepShortSegmentRole.QUOTE, p.segments[0].role)
        assertEquals(6_000L, p.segments[0].sourceStartMs)
        assertEquals(14_000L, p.segments[0].sourceEndMs)
        assertEquals(8_000L, p.segments[0].playMs)
        assertEquals(listOf(2L), p.segments[0].mergedClipIds)
        assertEquals(8_000L, p.totalPlayMs)
        assertFalse(p.includedClips.any { it.id == 2L })
        assertTrue(p.quotePreserved)
        assertTrue(p.segments[0].note.contains("重叠区间合并，只计一次"))
    }

    @Test
    fun protectedOverBudgetReportsShortfallAndOffersThirtySeconds() {
        // 原句 6 秒 + 锁定段 11 秒 = 17 秒 > 15 秒 → 还差 2 秒；不自动截句或解锁
        val q = clip(1, 20_000, order = 0)
        val locked = clip(2, 11_000, order = 1, locked = true)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val set15 = QuoteKeepShortPlanner.plan(input(listOf(q, locked), cues, "cue:3"))
        assertNull(set15.protected)
        val issue = set15.issues.first { it.code == KeepShortIssueCode.PROTECTED_OVER_BUDGET }
        assertTrue(issue.isBlocking)
        assertTrue(issue.message.contains("17.0"))
        assertTrue(issue.message.contains("超出 15 秒预算 2.0 秒"))
        assertTrue(issue.message.contains("不会自动截句或解锁"))
        assertTrue(issue.options.any { it.contains("改用 30 秒档") })
        assertTrue(issue.options.any { it.contains("另选") })
        assertTrue(set15.isBlocked)
        // 普通版也必留锁定片段（11 秒），再按原顺序补原句片段前 4 秒 = 15 秒；原句 8–14 秒不在其中，照实显示未保留
        val ordinary15 = requireNotNull(set15.ordinary)
        assertEquals(15_000L, ordinary15.totalPlayMs)
        assertEquals(KeepShortSegmentRole.LOCKED, ordinary15.segments.first { it.clipId == 2L }.role)
        assertFalse(ordinary15.quotePreserved)

        // 锁定片段单独就超过预算（16 秒 > 15 秒）：普通版也不生成，不自动解锁
        val hugeLocked = clip(4, 16_000, order = 2, locked = true)
        val setLockedOver = QuoteKeepShortPlanner.plan(input(listOf(q, hugeLocked), cues, "cue:3"))
        assertNull(setLockedOver.protected)
        assertNull(setLockedOver.ordinary)
        val ordinaryIssue = setLockedOver.issues.first { it.code == KeepShortIssueCode.ORDINARY_OVER_BUDGET }
        assertTrue(ordinaryIssue.options.any { it.contains("改用 30 秒档") })
        assertTrue(setLockedOver.issues.any { it.code == KeepShortIssueCode.PROTECTED_OVER_BUDGET })

        // 改用 30 秒：保护内容 17 秒 ≤ 30 秒 → 可生成；锁定片段仍锁定且原样保留
        val set30 = QuoteKeepShortPlanner.plan(input(listOf(q, locked), cues, "cue:3", target = KeepShortTarget.S30))
        val p30 = requireNotNull(set30.protected)
        assertEquals(17_000L, p30.totalPlayMs)
        assertEquals(2, p30.segments.size)
        assertEquals(KeepShortSegmentRole.QUOTE, p30.segments[0].role)
        assertEquals(KeepShortSegmentRole.LOCKED, p30.segments[1].role)
        assertEquals(2L, p30.segments[1].clipId)
        assertEquals(0L, p30.segments[1].sourceStartMs)
        assertEquals(11_000L, p30.segments[1].sourceEndMs)
        assertTrue(p30.includedClips.first { it.id == 2L }.userLocked)
        assertEquals(0L, p30.includedClips.first { it.id == 2L }.trimStartMs)
        assertEquals(11_000L, p30.includedClips.first { it.id == 2L }.trimEndMs)
    }

    @Test
    fun lockedQuoteClipKeepsWholeLockedWindowWithoutUnlocking() {
        val q = clip(1, 20_000, order = 0, locked = true)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val set15 = QuoteKeepShortPlanner.plan(input(listOf(q), cues, "cue:3"))
        assertNull(set15.protected)
        assertTrue(set15.issues.any { it.code == KeepShortIssueCode.PROTECTED_OVER_BUDGET })
        val set30 = QuoteKeepShortPlanner.plan(input(listOf(q), cues, "cue:3", target = KeepShortTarget.S30))
        val p30 = requireNotNull(set30.protected)
        assertEquals(20_000L, p30.totalPlayMs)
        assertEquals(0L, p30.segments[0].sourceStartMs)
        assertEquals(20_000L, p30.segments[0].sourceEndMs)
        assertTrue(p30.includedClips.first().userLocked)
    }

    // ------------------------------------------------------------------
    // 片段被拆：同源前后两半，保护原句可跨拆分边界重取完整范围
    // ------------------------------------------------------------------

    @Test
    fun splitClipQuoteReExpandsAndSiblingFillAvoidsOverlap() {
        // 原片 20 秒在 8 秒处被拆成两段（同 filePath），字幕句 7–13 秒挂在左半段
        val left = clip(1, 20_000, order = 0, path = "a.mp4", trimStartMs = 0, trimEndMs = 8_000)
        val right = clip(2, 20_000, order = 1, path = "a.mp4", trimStartMs = 8_000, trimEndMs = 20_000)
        val other = clip(3, 10_000, order = 2)
        // 与 splitClipAt 的真实结果一致：左半段字幕 7–8 秒、右半段字幕 8–13 秒，两段保留同一句全文
        val cues = listOf(
            cue(5, 1, 7_000, 8_000, mainQuote),
            cue(6, 2, 8_000, 13_000, mainQuote)
        )
        val set = QuoteKeepShortPlanner.plan(input(listOf(left, right, other), cues, "cue:5"))
        val p = requireNotNull(set.protected)
        // 原句完整范围 7–13 秒（6 秒），从被拆的左半段重新扩回；右半段只补 13–20 秒，不与原句重叠
        assertEquals(3, p.segments.size)
        assertEquals(KeepShortSegmentRole.QUOTE, p.segments[0].role)
        assertEquals(1L, p.segments[0].clipId)
        assertEquals(7_000L, p.segments[0].sourceStartMs)
        assertEquals(13_000L, p.segments[0].sourceEndMs)
        assertEquals(2L, p.segments[1].clipId)
        assertEquals(13_000L, p.segments[1].sourceStartMs)
        assertEquals(20_000L, p.segments[1].sourceEndMs)
        assertEquals(3L, p.segments[2].clipId)
        assertEquals(2_000L, p.segments[2].sourceEndMs)
        assertEquals(15_000L, p.totalPlayMs)
        assertTrue(p.quotePreserved)
        // 左右两半都指向同一源片，但草稿中各自只出现一次，源区间不重叠
        val included = p.includedClips
        assertEquals(3, included.size)
        val ranges = p.segments.filter { it.sourceKey == "a.mp4" }.map { it.sourceStartMs to it.sourceEndMs }
        assertEquals(listOf(7_000L to 13_000L, 13_000L to 20_000L), ranges)
    }

    // ------------------------------------------------------------------
    // 换画面：有效映射保留（只覆盖画面，不增加时长）；失效映射给原因与可行选择
    // ------------------------------------------------------------------

    @Test
    fun pictureReplacementKeptWhenValidAndExplainedWhenInvalid() {
        val q = clip(1, 20_000, order = 0)
        // 补充片不在时间线入剪（只提供画面），保护版不应把补充片当可用镜头补时长
        val supp = clip(2, 10_000, order = 1, path = "supp.mp4", include = false)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val valid = PictureReplacementAssociation(
            associationId = "rep-valid", projectId = project, mainClipId = 1,
            targetStartMs = 9_000, targetEndMs = 12_000, supplementClipId = 2,
            sourceStartMs = 0, sourceEndMs = 3_000, fitMode = PictureFitMode.FIT
        )
        val invalid = PictureReplacementAssociation(
            associationId = "rep-outside", projectId = project, mainClipId = 1,
            targetStartMs = 15_000, targetEndMs = 17_000, supplementClipId = 2,
            sourceStartMs = 0, sourceEndMs = 2_000, fitMode = PictureFitMode.FIT
        )
        val set = QuoteKeepShortPlanner.plan(
            input(listOf(q, supp), cues, "cue:3", replacements = listOf(valid, invalid))
        )
        val p = requireNotNull(set.protected)
        assertEquals(listOf("rep-valid"), p.validPictureReplacements.map { it.associationId })
        val kept = p.validPictureReplacements.single()
        assertEquals(3_000L, kept.targetPlayMs)
        assertEquals(1L, kept.mainClipId)
        // 换画面不占用补充片段时长：保护版只有原句 6 秒
        assertEquals(6_000L, p.totalPlayMs)
        assertFalse(p.includedClips.any { it.id == 2L })
        // 失效映射：具体原因 + 可行选择（本版不使用该换画面，保留原画面与原声）
        val dropped = p.droppedPictureReplacements.single()
        assertEquals(KeepShortIssueCode.PICTURE_REPLACEMENT_INVALID, dropped.code)
        assertTrue(dropped.message.contains("rep-outside"))
        assertTrue(dropped.message.contains("超出主片有效范围"))
        assertTrue(dropped.options.any { it.contains("保留主轨原画面与原声") })
        assertTrue(dropped.options.any { it.contains("移除该关联") })
        assertTrue(set.issues.any { it.code == KeepShortIssueCode.PICTURE_REPLACEMENT_INVALID && it.message.contains("rep-outside") })
    }

    // ------------------------------------------------------------------
    // 主轨静音：保护版阻断并给出原因与选择
    // ------------------------------------------------------------------

    @Test
    fun mutedMainTrackBlocksProtectedWithReasonAndOptions() {
        val q = clip(1, 20_000, order = 0, volumeGain = 0f)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val set = QuoteKeepShortPlanner.plan(input(listOf(q), cues, "cue:3"))
        assertNull(set.protected)
        val issue = set.issues.first { it.code == KeepShortIssueCode.MAIN_TRACK_MUTED }
        assertTrue(issue.isBlocking)
        assertTrue(issue.message.contains("主轨已静音"))
        assertTrue(issue.options.any { it.contains("恢复") })
        assertTrue(issue.options.any { it.contains("另选") })
        assertTrue(set.isBlocked)
    }

    // ------------------------------------------------------------------
    // 片段级 / 低可信 / 已剪掉：要求手动选范围或听原声确认，不猜词级时间
    // ------------------------------------------------------------------

    @Test
    fun clipLevelRecordRequiresConfirmedManualRange() {
        val q = clip(1, 20_000, order = 0, subtitleDraft = mainQuote, voiceNote = mainQuote)
        val noCues = emptyList<SubtitleCueEntity>()
        val options = QuoteKeepShortPlanner.buildOptions(project, listOf(q), noCues)
        val opt = options.single()
        assertTrue(opt.isClipLevel)
        assertTrue(opt.needsManualRange)
        assertEquals("片段级记录：需手动选范围并确认", opt.stateLabel)

        val noRange = QuoteKeepShortPlanner.plan(input(listOf(q), noCues, "clip:1"))
        assertNull(noRange.protected)
        assertTrue(noRange.issues.any { it.code == KeepShortIssueCode.CLIP_LEVEL_NO_TIMECODE })
        assertTrue(noRange.issues.first { it.code == KeepShortIssueCode.CLIP_LEVEL_NO_TIMECODE }.message.contains("不会猜测词级时间"))

        val unconfirmed = QuoteKeepShortPlanner.plan(
            input(listOf(q), noCues, "clip:1", manual = SourceWindow(2_000, 8_000), manualConfirmed = false)
        )
        assertNull(unconfirmed.protected)
        assertTrue(unconfirmed.issues.any { it.code == KeepShortIssueCode.MANUAL_RANGE_CONFIRM_REQUIRED })

        val badRange = QuoteKeepShortPlanner.plan(
            input(listOf(q), noCues, "clip:1", manual = SourceWindow(2_000, 30_000), manualConfirmed = true)
        )
        assertNull(badRange.protected)
        assertTrue(badRange.issues.any { it.code == KeepShortIssueCode.MANUAL_RANGE_INVALID })

        val ok = QuoteKeepShortPlanner.plan(
            input(listOf(q), noCues, "clip:1", manual = SourceWindow(2_000, 8_000), manualConfirmed = true)
        )
        val p = requireNotNull(ok.protected)
        assertEquals(2_000L, p.segments[0].sourceStartMs)
        assertEquals(8_000L, p.segments[0].sourceEndMs)
        assertTrue(p.quotePreserved)
        assertTrue(p.quotePreservedNote.contains("片段级字幕稿"))
    }

    @Test
    fun lowConfidenceTranscriptRequiresListenConfirmation() {
        val q = clip(1, 20_000, order = 0)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val lowRecord = MeaningSourceRecord(
            projectId = project,
            utteranceKey = "cue:1:8000-14000",
            clipId = 1,
            kind = MeaningSourceKind.TIMED_CUE,
            sourceStartMs = 8_000,
            sourceEndMs = 14_000,
            rawText = MeaningText.clean(mainQuote),
            origin = MeaningOrigin.AUTO_ASR,
            confidence = TranscriptionConfidence.LOW,
            createdAtMs = 1L,
            updatedAtMs = 1L
        )
        val options = QuoteKeepShortPlanner.buildOptions(project, listOf(q), cues, listOf(lowRecord))
        assertTrue(options.single().lowConfidence)
        assertTrue(options.single().needsListenConfirm)
        assertEquals("低可信转写：需先听原声确认", options.single().stateLabel)

        val blocked = QuoteKeepShortPlanner.plan(input(listOf(q), cues, "cue:3", stored = listOf(lowRecord)))
        assertNull(blocked.protected)
        val issue = blocked.issues.first { it.code == KeepShortIssueCode.LOW_CONFIDENCE_NEEDS_LISTEN }
        assertTrue(issue.options.any { it.contains("听原声") })

        val ok = QuoteKeepShortPlanner.plan(
            input(listOf(q), cues, "cue:3", stored = listOf(lowRecord), listenConfirmed = true)
        )
        val p = requireNotNull(ok.protected)
        assertTrue(p.quotePreserved)
        assertEquals(8_000L, p.segments[0].sourceStartMs)
        assertEquals(14_000L, p.segments[0].sourceEndMs)

        // 已确认 / 已修正的原句不再按低可信处理
        val confirmed = lowRecord.copy(confirmedText = mainQuote, confidence = TranscriptionConfidence.HIGH)
        assertFalse(QuoteKeepShortPlanner.isLowConfidence(project, QuotePictureEngine.buildLines(listOf(q), cues).single(), listOf(confirmed)))
        val okWithoutListen = QuoteKeepShortPlanner.plan(input(listOf(q), cues, "cue:3", stored = listOf(confirmed)))
        assertNotNull(okWithoutListen.protected)
    }

    @Test
    fun cutAwayQuoteRequiresManualRangeAndReIncludesQuoteRange() {
        val q = clip(1, 20_000, order = 0, trimStartMs = 0, trimEndMs = 6_000)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val options = QuoteKeepShortPlanner.buildOptions(project, listOf(q), cues)
        assertTrue(options.single().isCutAway)
        assertTrue(options.single().needsManualRange)
        assertEquals("已剪掉：需手动选范围并确认", options.single().stateLabel)

        val blocked = QuoteKeepShortPlanner.plan(input(listOf(q), cues, "cue:3"))
        assertNull(blocked.protected)
        val issue = blocked.issues.first { it.code == KeepShortIssueCode.QUOTE_CUT_AWAY }
        assertTrue(issue.message.contains("不会自动猜测词级时间"))
        assertTrue(issue.options.any { it.contains("手动选择源范围并确认") })

        val ok = QuoteKeepShortPlanner.plan(
            input(listOf(q), cues, "cue:3", manual = SourceWindow(8_000, 14_000), manualConfirmed = true)
        )
        val p = requireNotNull(ok.protected)
        assertEquals(8_000L, p.segments[0].sourceStartMs)
        assertEquals(14_000L, p.segments[0].sourceEndMs)
        assertTrue(p.quotePreserved)
        // 普通版仍按当前时间线 0–6 秒 → 不包含原句，照实显示
        assertFalse(requireNotNull(ok.ordinary).quotePreserved)
    }

    @Test
    fun changedOrMissingQuoteSnapshotIsRejected() {
        val q = clip(1, 20_000, order = 0)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val base = input(listOf(q), cues, "cue:3")
        val missingCue = QuoteKeepShortPlanner.plan(base.copy(cues = emptyList()))
        assertNull(missingCue.protected)
        assertTrue(missingCue.issues.any { it.code == KeepShortIssueCode.QUOTE_CHANGED })

        val changedCue = QuoteKeepShortPlanner.plan(
            base.copy(cues = listOf(cue(3, 1, 8_000, 14_000, "窗边很适合自习")))
        )
        assertNull(changedCue.protected)
        assertTrue(changedCue.issues.any { it.code == KeepShortIssueCode.QUOTE_CHANGED })

        val movedCue = QuoteKeepShortPlanner.plan(
            base.copy(cues = listOf(cue(3, 1, 7_000, 13_000, mainQuote)))
        )
        assertNull(movedCue.protected)
        assertTrue(movedCue.issues.any { it.code == KeepShortIssueCode.QUOTE_CHANGED && it.message.contains("时间码") })
    }

    // ------------------------------------------------------------------
    // 只有可保留声音、没有可用补充画面
    // ------------------------------------------------------------------

    @Test
    fun onlyProtectedAudioNoSupplementaryPictureStillValidAndShorter() {
        val q = clip(1, 20_000, order = 0)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val set = QuoteKeepShortPlanner.plan(input(listOf(q), cues, "cue:3"))
        val p = requireNotNull(set.protected)
        assertEquals(6_000L, p.totalPlayMs)
        assertEquals(1, p.segments.size)
        assertEquals(KeepShortSegmentRole.QUOTE, p.segments[0].role)
        assertTrue(p.issues.none { it.isBlocking })
        assertTrue(p.changes.any { it.contains("可用素材不足") })
        assertTrue(p.changes.any { it.contains("不会为凑时长强行加速") })
        // 保护版没有为凑 15 秒把原句拉长或加速：仍为原速、原区间
        assertEquals(1f, p.includedClips.first().speed)
        assertEquals(8_000L, p.includedClips.first().trimStartMs)
        assertEquals(14_000L, p.includedClips.first().trimEndMs)
    }

    // ------------------------------------------------------------------
    // 候选计划复用
    // ------------------------------------------------------------------

    @Test
    fun reusesExistingCandidatePlanForFillsBeforeDefaultWindow() {
        val q = clip(1, 20_000, order = 0)
        val other = clip(2, 30_000, order = 1)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val plans = listOf(KeepShortCandidatePlan("已有版本「种草版」", clipId = 2, sourceStartMs = 5_000, sourceEndMs = 10_000))
        val set = QuoteKeepShortPlanner.plan(input(listOf(q, other), cues, "cue:3", plans = plans))
        val p = requireNotNull(set.protected)
        assertEquals(6_000L, p.segments[0].playMs)
        val fill = p.segments[1]
        assertEquals(KeepShortSegmentRole.REUSED_PLAN, fill.role)
        assertEquals(5_000L, fill.sourceStartMs)
        assertEquals(10_000L, fill.sourceEndMs)
        assertTrue(fill.note.contains("复用已有候选计划「已有版本「种草版」」"))
        // 剩余 4 秒没有别的镜头：不强行加速凑满 15 秒
        assertEquals(11_000L, p.totalPlayMs)
        assertTrue(p.changes.any { it.contains("可用素材不足") })

        // 候选计划比剩余预算长：取候选计划前缀，不加速
        val short = clip(2, 30_000, order = 1, speed = 1f)
        val setTight = QuoteKeepShortPlanner.plan(
            input(listOf(q, short), cues, "cue:3", target = KeepShortTarget.S15, plans = listOf(
                KeepShortCandidatePlan("已有版本「吐槽版」", clipId = 2, sourceStartMs = 5_000, sourceEndMs = 30_000)
            ))
        )
        val fillTight = requireNotNull(setTight.protected).segments[1]
        assertEquals(5_000L, fillTight.sourceStartMs)
        assertEquals(14_000L, fillTight.sourceEndMs)
        assertEquals(9_000L, fillTight.playMs)
        assertEquals(1f, fillTight.speed)
    }

    // ------------------------------------------------------------------
    // 确认 / 保存前复核：时间线、锁定、原句、脱敏；旧原意确认不迁移
    // ------------------------------------------------------------------

    @Test
    fun recheckDetectsTimelineLockQuoteAndRedactionChanges() {
        val q = clip(1, 20_000, order = 0, redactionJson = "[mask-a]")
        val other = clip(2, 10_000, order = 1)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val set = QuoteKeepShortPlanner.plan(input(listOf(q, other), cues, "cue:3"))

        fun recheck(
            clips: List<ClipEntity> = listOf(q, other),
            cueList: List<SubtitleCueEntity> = cues,
            blur: Boolean = false,
            sensitive: Boolean = false,
            projectId: Long = project
        ) = QuoteKeepShortPlanner.recheck(
            set,
            KeepShortRecheckInput(projectId, clips, cueList, blur, sensitive)
        )

        assertTrue(recheck().isEmpty())

        // 时间线变化（其他片段裁剪变化）
        assertEquals(
            listOf(KeepShortIssueCode.TIMELINE_CHANGED),
            recheck(clips = listOf(q, other.copy(trimEndMs = 8_000))).map { it.code }
        )
        // 锁定变化
        assertEquals(
            listOf(KeepShortIssueCode.LOCK_CHANGED),
            recheck(clips = listOf(q.copy(userLocked = true), other)).map { it.code }
        )
        // 原句变化（字幕被改写）
        val quoteChanged = recheck(cueList = listOf(cue(3, 1, 8_000, 14_000, "窗边很适合自习")))
        assertTrue(quoteChanged.any { it.code == KeepShortIssueCode.QUOTE_SNAPSHOT_CHANGED })
        assertTrue(quoteChanged.any { it.code == KeepShortIssueCode.TIMELINE_CHANGED })
        // 原句所在片段源片引用变化
        val sourceChanged = recheck(clips = listOf(q.copy(filePath = "moved.mp4"), other))
        assertTrue(sourceChanged.any { it.code == KeepShortIssueCode.QUOTE_SNAPSHOT_CHANGED })
        // 脱敏变化：手动脱敏框 / 路人模糊 / 敏感信息总开关
        assertEquals(
            listOf(KeepShortIssueCode.REDACTION_CHANGED),
            recheck(clips = listOf(q.copy(manualRedactRegionsJson = "[mask-b]"), other)).map { it.code }
        )
        assertEquals(
            listOf(KeepShortIssueCode.REDACTION_CHANGED),
            recheck(blur = true).map { it.code }
        )
        assertEquals(
            listOf(KeepShortIssueCode.REDACTION_CHANGED),
            recheck(sensitive = true).map { it.code }
        )
        // 切换项目
        assertEquals(
            listOf(KeepShortIssueCode.PROJECT_MISMATCH),
            recheck(projectId = project + 1).map { it.code }
        )
    }

    @Test
    fun oldMeaningDecisionDoesNotMigrateToDrafts() {
        val c1 = clip(1, 15_000, order = 0)
        val c2 = clip(2, 20_000, order = 1)
        val cues = listOf(
            cue(1, 1, 1_000, 4_000, "开场白"),
            cue(2, 2, 8_000, 14_000, mainQuote)
        )
        // 旧确认绑定旧剪辑指纹：普通版剪掉原句后仍应给出提示，不被旧确认跳过
        val oldDecision = MeaningDecision(
            decisionId = "dec:old",
            projectId = project,
            utteranceKey = "cue:2:8000-14000",
            kind = MeaningDecisionKind.KEEP_CURRENT,
            boundSourceText = MeaningText.clean(mainQuote),
            boundEditFingerprint = "old-edit-fingerprint",
            createdAtMs = 1L
        )
        val set = QuoteKeepShortPlanner.plan(input(listOf(c1, c2), cues, "cue:2", decisions = listOf(oldDecision)))
        val ordinary = requireNotNull(set.ordinary)
        assertTrue(ordinary.meaningItems.isNotEmpty())
        assertTrue(ordinary.meaningItems.any { it.kinds.any { k -> k.contains("转折后的内容被剪掉") } })
        assertFalse(ordinary.quotePreserved)
        assertTrue(requireNotNull(set.protected).quotePreserved)
    }

    // ------------------------------------------------------------------
    // 保存说明与版本名：如实写明端侧确定性规则，不冒充模型推理
    // ------------------------------------------------------------------

    @Test
    fun versionNameAndBasisSummaryAreRuleBasedAndHonest() {
        val q = clip(1, 20_000, order = 0)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val set = QuoteKeepShortPlanner.plan(input(listOf(q), cues, "cue:3"))
        val p = requireNotNull(set.protected)
        val name = QuoteKeepShortPlanner.versionName(p.kind, p.target)
        assertEquals("保留原话 · 15秒", name)
        assertTrue(name.length <= 20)
        assertEquals("普通短版 · 30秒", QuoteKeepShortPlanner.versionName(KeepShortDraftKind.ORDINARY, KeepShortTarget.S30))
        val basis = QuoteKeepShortPlanner.basisSummary(p)
        assertTrue(basis.startsWith(QuoteKeepShortPlanner.BASIS_PREFIX))
        assertTrue(basis.contains("端侧确定性规则"))
        assertTrue(basis.contains("非模型推理"))
        assertTrue(basis.contains("原稿未改动"))
        assertTrue(basis.contains("临时保护选择"))
        assertTrue(basis.contains("旧人工确认不迁移"))
        assertTrue(basis.contains("窗边很适合自习，但我坐的这桌没看到插座"))
        assertFalse(basis.contains("大模型"))
    }

    @Test
    fun projectMismatchAndMissingSourceAreBlocked() {
        val q = clip(1, 20_000, order = 0)
        val cues = listOf(cue(3, 1, 8_000, 14_000, mainQuote))
        val wrongProject = QuoteKeepShortPlanner.plan(input(listOf(q), cues, "cue:3", projectId = project + 5))
        assertNull(wrongProject.protected)
        assertTrue(wrongProject.issues.any { it.code == KeepShortIssueCode.PROJECT_MISMATCH })

        val missingFile = QuoteKeepShortPlanner.plan(input(listOf(q), cues, "cue:3", fileExists = { false }))
        assertNull(missingFile.protected)
        assertTrue(missingFile.issues.any { it.code == KeepShortIssueCode.SOURCE_FILE_MISSING })

        // 无入剪片段：普通版不生成并说明，不崩溃（原句绑定仍指向已存在的片段）
        val base = input(listOf(q), cues, "cue:3")
        val noneIncluded = QuoteKeepShortPlanner.plan(base.copy(clips = listOf(q.copy(includeInEdit = false))))
        assertNull(noneIncluded.ordinary)
        assertNull(noneIncluded.protected)
        assertTrue(noneIncluded.issues.any { it.code == KeepShortIssueCode.NO_CLIPS })
        assertTrue(noneIncluded.issues.any { it.code == KeepShortIssueCode.QUOTE_CUT_AWAY })
    }
}
