package com.cuelens.app

import com.cuelens.app.cloud.CloudVersionCopy
import com.cuelens.app.cloud.StanceVersionCloudClient
import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.privacy.CloudDataFlowCatalog
import com.cuelens.app.privacy.CloudFlowStatus
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import com.cuelens.app.stance.ClipStanceImpression
import com.cuelens.app.stance.EvaluationCategory
import com.cuelens.app.stance.EvaluationPolarity
import com.cuelens.app.stance.FactKind
import com.cuelens.app.stance.PlannedClipEdit
import com.cuelens.app.stance.StanceClipInput
import com.cuelens.app.stance.StanceEvidenceItem
import com.cuelens.app.stance.StanceExtractor
import com.cuelens.app.stance.StanceFactInput
import com.cuelens.app.stance.StanceInput
import com.cuelens.app.stance.StanceInputMapper
import com.cuelens.app.stance.StancePlannerInput
import com.cuelens.app.stance.StanceReport
import com.cuelens.app.stance.StanceSource
import com.cuelens.app.stance.StanceVersionPlan
import com.cuelens.app.stance.StanceVersionPlanner
import com.cuelens.app.stance.StanceVersionRole
import com.cuelens.app.stance.UserStance
import com.cuelens.app.stance.VersionBasisSource
import com.cuelens.app.stance.VersionBasisState
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.transparency.DataFlowStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 口述立场驱动的多版本自动衍生（种草 / 吐槽 / 日记）JVM 单测：
 * 覆盖评价词抽取（长词优先 / 否定 / 程度 / 去重）、事实核对口径、立场推断阈值、3 个角色版本规划、
 * 版本名按数据调整、锁定片段保护、重新生成 seed、依据摘要、云端优化解析 / 来源 / 回退标注与隐私透明目录。
 */
class StanceVersionEngineTest {

    // ---------------------------------------------------------------------
    // 夹具
    // ---------------------------------------------------------------------

    private fun clip(
        id: Long,
        order: Int,
        durationMs: Long = 6000L,
        shotType: String = "CLOSE_UP",
        voice: String = "",
        subtitle: String = "",
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        include: Boolean = true,
        locked: Boolean = false,
        usable: Boolean = true,
        sharpness: Int = 75,
        exposure: Int = 75,
        stability: Int = 75,
        speed: Float = 1f,
        transition: String = "NONE",
        selectionReason: String = ""
    ) = StanceClipInput(
        clipId = id,
        orderIndex = order,
        durationMs = durationMs,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        shotType = shotType,
        includeInEdit = include,
        userLocked = locked,
        qualityUsable = usable,
        sharpnessScore = sharpness,
        exposureScore = exposure,
        stabilityScore = stability,
        voiceNote = voice,
        subtitleText = subtitle,
        speed = speed,
        transitionType = transition,
        selectionReason = selectionReason
    )

    private fun fact(
        id: Long,
        clipId: Long?,
        category: String = "OTHER",
        label: String = "",
        value: String = "",
        verified: Boolean = false,
        conflictState: String = "NONE"
    ) = StanceFactInput(
        factId = id,
        clipId = clipId,
        category = category,
        label = label,
        valueText = value,
        verified = verified,
        conflictState = conflictState
    )

    /** 强正向探店：4 段，正向评价 11+，无负向评价。 */
    private fun positiveClips(): List<StanceClipInput> = listOf(
        clip(1, 0, 8000, "WIDE", voice = "环境很有氛围感，很舒服"),
        clip(2, 1, 9000, "CLOSE_UP", voice = "这个招牌牛肉面真的太好吃了，汤头很浓郁，性价比超高！"),
        clip(3, 2, 5000, "MEDIUM", voice = "服务很好，上菜快，不用排队"),
        clip(4, 3, 4000, "TALKING", voice = "下次还会再来，强烈推荐！")
    )

    private fun positiveFacts(): List<StanceFactInput> = listOf(
        fact(201, 2, "PRICE", "人均", "38 元", verified = true),
        fact(202, 2, "OTHER", "招牌菜", "牛肉面", verified = true)
    )

    /** 强负向踩雷：4 段，含 1 条正向「出片」片段与 1 条已核对 / 1 条待裁决 / 1 条未核对事实。 */
    private fun negativeClips(): List<StanceClipInput> = listOf(
        clip(11, 0, 6000, "WIDE", voice = "环境一般，太吵了"),
        clip(12, 1, 8000, "CLOSE_UP", voice = "这个面太难吃了，太咸了，还很油腻"),
        clip(13, 2, 5000, "TALKING", voice = "服务态度很差，不会再来了，大家避雷"),
        clip(14, 3, 6000, "MEDIUM", voice = "拍照倒是挺出片的，门头好看")
    )

    private fun negativeFacts(): List<StanceFactInput> = listOf(
        fact(101, 13, "PRICE", "人均", "68 元", verified = true),
        fact(102, 13, "PRICE", "人均", "45 元（画面菜单）", verified = false, conflictState = "PENDING"),
        fact(103, 13, "TIME", "营业时间", "11:00-22:00", verified = false)
    )

    /** 褒贬不一：正负并存（21 兼有好吃与排队久），含 1 段纯画面 B-roll 与 1 段负向为主片段。 */
    private fun mixedClips(): List<StanceClipInput> = listOf(
        clip(21, 0, 8000, "CLOSE_UP", voice = "这家店真的好吃，强烈推荐，但是排队太久"),
        clip(22, 1, 5000, "WIDE"),
        clip(23, 2, 7000, "TALKING", voice = "但是踩雷了，太贵了，不会再来了"),
        clip(24, 3, 6000, "TALKING", voice = "不过甜品很惊艳，服务也不错")
    )

    private fun plan(input: StancePlannerInput) = StanceVersionPlanner.plan(input)

    private fun planOf(plan: StanceVersionPlan, clipId: Long): PlannedClipEdit =
        plan.clips.first { it.clipId == clipId }

    // ---------------------------------------------------------------------
    // 1. 评价词抽取：词表 / 长词优先 / 否定 / 程度 / 片段截取
    // ---------------------------------------------------------------------

    @Test
    fun lexiconIsUniqueSortedByLengthAndCoversRequiredCategories() {
        val terms = StanceExtractor.EVALUATION_LEXICON.map { it.term }
        assertEquals("词表不应有重复词", terms.size, terms.toSet().size)
        val lengths = StanceExtractor.EVALUATION_LEXICON.map { it.term.length }
        assertEquals("词表按长度降序（长词优先）", lengths.sortedDescending(), lengths)
        val categories = StanceExtractor.EVALUATION_LEXICON.map { it.category }.toSet()
        assertTrue(categories.containsAll(EvaluationCategory.entries.toSet()))
        assertTrue(terms.containsAll(listOf("好吃", "踩雷", "性价比高", "性价比低", "氛围感", "避雷", "不推荐")))
    }

    @Test
    fun extractsLongestMatchWithoutDoubleCounting() {
        val evs = StanceExtractor.extractFromText("这个真的太好吃了吧", StanceSource.VOICE, 2L)
        assertEquals(1, evs.size)
        val ev = evs.first()
        assertEquals("好吃", ev.term)
        assertEquals(EvaluationCategory.TASTE, ev.category)
        assertEquals(EvaluationPolarity.POSITIVE, ev.polarity)
        assertEquals(1.3f, ev.weight, 0.001f)
        assertFalse(ev.negated)
        assertEquals("这个真的太好吃了吧", ev.snippet)
        assertEquals("口述场记「这个真的太好吃了吧」→ 好吃（口味·正向）", ev.display())
    }

    @Test
    fun extractsPositiveAndNegativeTermsAcrossCategories() {
        val pos = StanceExtractor.extractFromText("性价比超高，强烈推荐，好吃不贵", StanceSource.VOICE, 1L)
        assertEquals(listOf("性价比超高", "强烈推荐", "好吃", "不贵"), pos.map { it.term })
        assertTrue(pos.all { it.polarity == EvaluationPolarity.POSITIVE })
        assertEquals(EvaluationCategory.VALUE, pos[0].category)
        assertEquals(EvaluationCategory.GENERAL, pos[1].category)
        assertEquals(EvaluationCategory.TASTE, pos[2].category)
        assertEquals(EvaluationCategory.VALUE, pos[3].category)

        val neg = StanceExtractor.extractFromText("踩雷了，太贵，不会再来了，避雷", StanceSource.VOICE, 1L)
        assertEquals(listOf("踩雷", "太贵", "不会再来了", "避雷"), neg.map { it.term })
        assertTrue(neg.all { it.polarity == EvaluationPolarity.NEGATIVE })
        assertEquals(listOf(1.5f, 1.2f, 1.4f, 1.5f), neg.map { it.weight })

        val atmosphere = StanceExtractor.extractFromText("环境很有氛围感，服务态度很差", StanceSource.VOICE, 1L)
        assertEquals(2, atmosphere.size)
        assertEquals(EvaluationCategory.ATMOSPHERE, atmosphere[0].category)
        assertEquals(EvaluationCategory.SERVICE, atmosphere[1].category)
        assertEquals("态度很差", atmosphere[1].term)
    }

    @Test
    fun negationPrefixFlipsPolarityButImperativeWarningDoesNot() {
        val notTasty = StanceExtractor.extractFromText("不算好吃", StanceSource.VOICE, 1L)
        assertEquals(1, notTasty.size)
        assertEquals("好吃", notTasty[0].term)
        assertEquals(EvaluationPolarity.NEGATIVE, notTasty[0].polarity)
        assertTrue(notTasty[0].negated)
        assertEquals(0.7f, notTasty[0].weight, 0.001f)
        assertEquals("口述场记「不算好吃」→ 好吃（否定）（口味·负向）", notTasty[0].display())

        val notRecommended = StanceExtractor.extractFromText("不太推荐", StanceSource.VOICE, 1L)
        assertEquals(1, notRecommended.size)
        assertEquals("推荐", notRecommended[0].term)
        assertEquals(EvaluationPolarity.NEGATIVE, notRecommended[0].polarity)
        assertEquals(0.84f, notRecommended[0].weight, 0.001f)

        // 「没有踩雷」是词表内的正向表达，直接命中，不重复计入「踩雷」
        val noLandmine = StanceExtractor.extractFromText("这次没有踩雷", StanceSource.VOICE, 1L)
        assertEquals(1, noLandmine.size)
        assertEquals("没有踩雷", noLandmine[0].term)
        assertEquals(EvaluationPolarity.POSITIVE, noLandmine[0].polarity)
        assertFalse(noLandmine[0].negated)

        val noVeryTasty = StanceExtractor.extractFromText("没有很好吃", StanceSource.VOICE, 1L)
        assertEquals(1, noVeryTasty.size)
        assertEquals("好吃", noVeryTasty[0].term)
        assertEquals(EvaluationPolarity.NEGATIVE, noVeryTasty[0].polarity)
        assertTrue(noVeryTasty[0].negated)
        assertEquals(0.91f, noVeryTasty[0].weight, 0.001f)

        // 命令式「别踩雷 / 不要踩雷」是负向提醒，不翻转成正向
        val warning = StanceExtractor.extractFromText("大家别踩雷，不要踩雷", StanceSource.VOICE, 1L)
        assertEquals(2, warning.size)
        assertTrue(warning.all { it.term == "踩雷" && it.polarity == EvaluationPolarity.NEGATIVE && !it.negated })
    }

    @Test
    fun intensifiersSoftenersAndClampsAffectWeight() {
        assertEquals(1.4f, StanceExtractor.extractFromText("超级好吃", StanceSource.VOICE, 1L)[0].weight, 0.001f)
        assertEquals(1.3f, StanceExtractor.extractFromText("很好吃", StanceSource.VOICE, 1L)[0].weight, 0.001f)
        assertEquals(0.8f, StanceExtractor.extractFromText("有点贵", StanceSource.VOICE, 1L)[0].weight, 0.001f)
        assertEquals(0.91f, StanceExtractor.extractFromText("有点难吃", StanceSource.VOICE, 1L)[0].weight, 0.001f)
        val doubleNeg = StanceExtractor.extractFromText("不是不推荐", StanceSource.VOICE, 1L)
        assertEquals(1, doubleNeg.size)
        assertEquals(EvaluationPolarity.POSITIVE, doubleNeg[0].polarity)
        assertTrue(doubleNeg[0].negated)
        assertEquals(0.98f, doubleNeg[0].weight, 0.001f)
    }

    @Test
    fun longClauseSnippetIsWindowedAroundMatchAndTextIsCleaned() {
        val longClause = "今天和朋友一起来到这家在网上看了很久的店结果真的很好吃但是排队的人实在太多了"
        val evs = StanceExtractor.extractFromText("$longClause！", StanceSource.VOICE, 1L)
        assertEquals(1, evs.size)
        val snippet = evs[0].snippet
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.endsWith("…"))
        assertTrue(snippet.contains("好吃"))
        assertTrue(snippet.length <= 24)
        assertEquals("这家真的很好吃", StanceExtractor.cleanText(" 这家真的很好吃 "))
        assertEquals("真的很好吃", StanceExtractor.cleanText("[演示数据] 真的很好吃"))
        assertTrue(StanceExtractor.extractFromText("   ", StanceSource.VOICE, 1L).isEmpty())
    }

    // ---------------------------------------------------------------------
    // 2. 文本源去重 / 事实核对口径 / 输入映射
    // ---------------------------------------------------------------------

    @Test
    fun voiceAndSubtitleDeduplicateWhenContainedButExtractSeparatelyWhenDistinct() {
        val same = StanceExtractor.extract(
            StanceInput(listOf(clip(1, 0, voice = "真的很好吃", subtitle = "真的很好吃")))
        )
        assertEquals(1, same.evidences.size)
        assertEquals(StanceSource.VOICE, same.evidences[0].source)

        val contained = StanceExtractor.extract(
            StanceInput(listOf(clip(1, 0, voice = "好吃", subtitle = "真的很好吃")))
        )
        assertEquals(1, contained.evidences.size)
        assertEquals(StanceSource.SUBTITLE, contained.evidences[0].source)
        assertEquals(1.3f, contained.evidences[0].weight, 0.001f)

        val distinct = StanceExtractor.extract(
            StanceInput(listOf(clip(1, 0, voice = "面很好吃", subtitle = "环境很治愈")))
        )
        assertEquals(2, distinct.evidences.size)
        assertEquals(setOf(StanceSource.VOICE, StanceSource.SUBTITLE), distinct.evidences.map { it.source }.toSet())
        assertEquals(listOf("好吃", "治愈"), distinct.evidences.map { it.term })
    }

    @Test
    fun factsAreProjectedWithEffectiveVerificationAndEvaluationWords() {
        val facts = listOf(
            fact(1, 10, "PRICE", "人均", "38 元", verified = true, conflictState = "CONSISTENT"),
            fact(2, 10, "PRICE", "人均", "45 元", verified = false, conflictState = "PENDING"),
            fact(3, 10, "PLACE", "店名", "山城小馆", verified = true, conflictState = "UNDETERMINED"),
            fact(4, 10, "TIME", "营业时间", "11:00-22:00", verified = false),
            fact(5, 10, "OTHER", "推荐菜", "招牌牛肉面，真的很好吃", verified = true),
            fact(6, 10, "PLACE", "地址", "中山路 18 号", verified = true),
            fact(7, 10, "OTHER", "其他", "排队挺久", verified = false)
        )
        val report = StanceExtractor.extract(StanceInput(listOf(clip(10, 0, voice = "随便说说")), facts))
        val supports = report.factSupports
        assertEquals(FactKind.PRICE, supports[0].kind)
        assertTrue(supports[0].verified)
        assertTrue(supports[1].pendingConflict)
        assertFalse(supports[1].verified)
        // verified=true 但状态为「无法判断」不计为已核对
        assertEquals(FactKind.NAME, supports[2].kind)
        assertFalse(supports[2].verified)
        assertFalse(supports[2].pendingConflict)
        assertEquals(FactKind.TIME, supports[3].kind)
        assertEquals(FactKind.RECOMMEND, supports[4].kind)
        assertEquals(FactKind.LOCATION, supports[5].kind)
        assertEquals(FactKind.OTHER, supports[6].kind)
        assertEquals(3, report.verifiedFactCount)
        assertEquals(1, report.pendingConflictCount)
        assertEquals(3, report.unverifiedFactCount)
        // 事实文本中的评价词也被抽取（来源 = 事实核对）：推荐菜 → 推荐；「真的很好吃」→ 好吃
        val factEvs = report.evidences.filter { it.source == StanceSource.FACT }
        assertEquals(listOf("推荐", "好吃"), factEvs.map { it.term })
        assertTrue(factEvs.all { it.polarity == EvaluationPolarity.POSITIVE && it.factId == 5L })
        val factEv = factEvs.first { it.term == "好吃" }
        assertEquals(1.3f, factEv.weight, 0.001f)
        assertTrue(factEv.snippet.startsWith("「") && factEv.snippet.endsWith("」"))
        assertTrue(factEv.display().startsWith("事实核对「"))
        assertTrue(report.gaps.any { it.contains("1 条口述与画面冲突待裁决") })
        assertTrue(report.gaps.any { it.contains("3 条事实尚未核对") })
    }

    @Test
    fun mapperProjectsEntitiesWithCuePriorityQualityGateAndFactStatus() {
        val clips = listOf(
            ClipEntity(
                id = 1L, projectId = 7L, filePath = "/private/a.mp4", durationMs = 6000L, shotType = "WIDE",
                sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "x",
                timelineOrder = 1, voiceNote = "真的好吃", subtitleDraft = "草稿字幕"
            ),
            ClipEntity(
                id = 2L, projectId = 7L, filePath = "/private/b.mp4", durationMs = 5000L, shotType = "CLOSE_UP",
                sharpnessScore = 20, exposureScore = 20, stabilityScore = 20, engineTag = "x",
                timelineOrder = 0, voiceNote = "", userQualityLabel = "NEEDS_RETAKE"
            )
        )
        val cues = listOf(
            SubtitleCueEntity(projectId = 7L, clipId = 1L, startMs = 2000L, endMs = 3000L, textZh = "性价比很高"),
            SubtitleCueEntity(projectId = 7L, clipId = 1L, startMs = 0L, endMs = 1000L, textZh = "真的好吃")
        )
        val facts = listOf(
            FactCheckEntity(
                id = 9L, projectId = 7L, category = "PRICE", label = "人均", valueText = "38 元",
                verified = true, sourceClipId = 1L, conflictState = "NONE"
            )
        )
        val input = StanceInputMapper.toStanceInput(clips, facts, cues)
        assertEquals(listOf(2L, 1L), input.clips.map { it.clipId })
        assertEquals(listOf(0, 1), input.clips.map { it.orderIndex })
        val c1 = input.clips[1]
        assertEquals("真的好吃，性价比很高", c1.subtitleText)
        assertEquals("真的好吃", c1.voiceNote)
        assertTrue(c1.qualityUsable)
        assertFalse(input.clips[0].qualityUsable)
        assertEquals(1, input.facts.size)
        assertEquals(9L, input.facts[0].factId)
        assertEquals("PRICE", input.facts[0].category)
        assertEquals(1L, input.facts[0].clipId)

        // 用户画质标签优先于三项画质分
        val goodOverride = clips[1].copy(userQualityLabel = "GOOD")
        assertTrue(StanceInputMapper.isClipQualityUsable(goodOverride))
        val retakeOverride = clips[0].copy(userQualityLabel = "NEEDS_RETAKE")
        assertFalse(StanceInputMapper.isClipQualityUsable(retakeOverride))
        // 字幕草稿回退（无逐句字幕时）
        val draftOnly = StanceInputMapper.toStanceInput(listOf(clips[0]), emptyList(), emptyList())
        assertEquals("草稿字幕", draftOnly.clips[0].subtitleText)
    }

    // ---------------------------------------------------------------------
    // 3. 立场推断
    // ---------------------------------------------------------------------

    @Test
    fun stanceInferenceThresholds() {
        assertEquals(UserStance.NEUTRAL, StanceExtractor.inferStance(0f, 0f))
        assertEquals(UserStance.NEUTRAL, StanceExtractor.inferStance(0.5f, 0f))
        assertEquals(UserStance.LEAN_RECOMMEND, StanceExtractor.inferStance(1.0f, 0f))
        assertEquals(UserStance.RECOMMEND, StanceExtractor.inferStance(2.0f, 0f))
        assertEquals(UserStance.RECOMMEND, StanceExtractor.inferStance(3.0f, 1.0f))
        assertEquals(UserStance.LEAN_RECOMMEND, StanceExtractor.inferStance(2.6f, 1.0f))
        assertEquals(UserStance.MIXED, StanceExtractor.inferStance(2.0f, 2.0f))
        assertEquals(UserStance.MIXED, StanceExtractor.inferStance(1.6f, 1.0f))
        assertEquals(UserStance.LEAN_AVOID, StanceExtractor.inferStance(1.0f, 2.0f))
        assertEquals(UserStance.AVOID, StanceExtractor.inferStance(0.5f, 2.5f))
        assertEquals(UserStance.AVOID, StanceExtractor.inferStance(0f, 2.0f))
        assertEquals(UserStance.LEAN_AVOID, StanceExtractor.inferStance(0f, 1.0f))
    }

    @Test
    fun confidenceIsBoundedAndReflectsEvidenceStrength() {
        val empty = StanceExtractor.confidenceOf(UserStance.NEUTRAL, 0f, 0f)
        val weak = StanceExtractor.confidenceOf(UserStance.LEAN_RECOMMEND, 1f, 0f)
        val strong = StanceExtractor.confidenceOf(UserStance.RECOMMEND, 5f, 0f)
        val mixed = StanceExtractor.confidenceOf(UserStance.MIXED, 2f, 2f)
        assertEquals(25, empty)
        assertEquals(70, weak)
        assertTrue(strong in 80..95)
        assertEquals(60, mixed)
        assertTrue(mixed < strong)
        listOf(empty, weak, strong, mixed).forEach { assertTrue(it in 20..95) }
    }

    @Test
    fun reportForStrongPositiveAndStrongNegativeData() {
        val posReport = StanceExtractor.extract(StanceInput(positiveClips(), positiveFacts()))
        assertEquals(UserStance.RECOMMEND, posReport.stance)
        assertEquals(0f, posReport.negativeWeight, 0.0001f)
        assertTrue(posReport.positiveWeight > 9f)
        assertEquals(1f, posReport.positiveShare, 0.0001f)
        assertEquals(2, posReport.verifiedFactCount)
        assertTrue(posReport.topPositiveTerms.any { it.term == "好吃" })
        assertTrue(posReport.stanceLine.contains("总体推荐"))
        assertTrue(posReport.summaryLine.contains("正向"))
        assertTrue(posReport.gaps.isEmpty())
        assertEquals(4, posReport.clipImpressions.size)
        val c2 = posReport.impressionOf(2L)!!
        assertEquals(2, c2.verifiedFactCount)
        assertTrue(c2.positiveDominant)
        assertFalse(c2.negativeDominant)

        val negReport = StanceExtractor.extract(StanceInput(negativeClips(), negativeFacts()))
        assertEquals(UserStance.AVOID, negReport.stance)
        assertTrue(negReport.negativeWeight > negReport.positiveWeight * 4)
        assertEquals("难吃", negReport.topNegativeTerms.first().term)
        assertTrue(negReport.topNegativeTerms.any { it.term == "避雷" })
        assertTrue(negReport.topPositiveTerms.any { it.term == "出片" })
        assertTrue(negReport.stanceLine.contains("总体劝退"))
        assertTrue(negReport.gaps.any { it.contains("待裁决") })
        assertTrue(negReport.gaps.any { it.contains("尚未核对") })
        assertEquals(1, negReport.verifiedFactCount)
        val c14 = negReport.impressionOf(14L)!!
        assertTrue(c14.positiveDominant)
        val c13 = negReport.impressionOf(13L)!!
        assertEquals(1, c13.verifiedFactCount)
        assertEquals(1, c13.pendingConflictCount)
        assertEquals(3, c13.factCount)
        // 无任何评价词 → 中性 + 提示
        val neutral = StanceExtractor.extract(StanceInput(listOf(clip(30, 0, voice = "", subtitle = "随手拍拍"))))
        assertEquals(UserStance.NEUTRAL, neutral.stance)
        assertTrue(neutral.gaps.any { it.contains("未从口述场记 / 字幕 / 事实核对中抽取到明确评价词") })
        assertTrue(neutral.stanceLine.contains("中性记录"))
    }

    // ---------------------------------------------------------------------
    // 4. 版本规划：强正向（种草 / 轻松吐槽 / 治愈日记）
    // ---------------------------------------------------------------------

    @Test
    fun positiveDataPlansThreeRolesWithHonestDataAdjustedNames() {
        val set = plan(StancePlannerInput("周末探店", positiveClips(), positiveFacts(), seed = 0))
        assertEquals(3, set.plans.size)
        assertEquals(UserStance.RECOMMEND, set.report.stance)
        assertEquals(listOf(StanceVersionRole.GUIDE_SEED, StanceVersionRole.HONEST_ROAST, StanceVersionRole.HEALING_DIARY), set.plans.map { it.role })
        assertEquals(StanceVersionRole.GUIDE_SEED, set.recommendedRole)
        assertEquals(listOf("种草攻略版", "轻松吐槽版", "治愈日记版"), set.plans.map { it.versionName })
        assertEquals(
            listOf(StanceVersionRole.HONEST_ROAST, StanceVersionRole.HEALING_DIARY, StanceVersionRole.GUIDE_SEED),
            set.applyOrder().map { it.role }
        )
        assertEquals("种草攻略版", set.recommendedPlan?.versionName)
        assertTrue(set.summaryNote().contains("已按口述立场「总体推荐 · 适合种草」衍生 3 个版本"))
        assertTrue(set.summaryNote().contains("默认应用「种草攻略版」"))
        // 角色与既有叙事风格 / 一材多剪预设对齐
        val guide = set.planOf(StanceVersionRole.GUIDE_SEED)!!
        val roast = set.planOf(StanceVersionRole.HONEST_ROAST)!!
        val diary = set.planOf(StanceVersionRole.HEALING_DIARY)!!
        assertEquals(NarrativeStyle.GUIDE, guide.narrativeStyle)
        assertEquals(AudiencePreset.PUBLIC_GUIDE, guide.preset)
        assertEquals(BgmTrack.CAFE_LOFI, guide.bgmTrack)
        assertEquals(ColorLutPreset.CAFE_WARM, guide.colorLut)
        assertEquals(30, guide.targetDurationSec)
        assertEquals(NarrativeStyle.HUMOR, roast.narrativeStyle)
        assertEquals(AudiencePreset.FRIENDS_FUN, roast.preset)
        assertEquals(BgmTrack.CAMPUS_UPBEAT, roast.bgmTrack)
        assertEquals(ColorLutPreset.ORIGINAL, roast.colorLut)
        assertEquals(25, roast.targetDurationSec)
        assertEquals(NarrativeStyle.DIARY, diary.narrativeStyle)
        assertEquals(AudiencePreset.PERSONAL_DIARY, diary.preset)
        assertEquals(BgmTrack.CITY_CHILL, diary.bgmTrack)
        assertEquals(ColorLutPreset.FILM_DAILY, diary.colorLut)
        assertEquals(0, diary.targetDurationSec)
        set.plans.forEach { assertEquals(StanceVersionPlanner.SOURCE_LOCAL_LABEL, it.sourceLabel) }
    }

    @Test
    fun guidePlanPutsPositiveHookFirstAndAppliesSnappyRhythm() {
        val set = plan(StancePlannerInput("周末探店", positiveClips(), positiveFacts(), seed = 0))
        val guide = set.planOf(StanceVersionRole.GUIDE_SEED)!!
        assertEquals(listOf(2L, 3L, 4L, 1L), guide.clips.sortedBy { it.timelineOrder }.map { it.clipId })
        assertEquals(2L, guide.hookClipId)
        assertEquals(4, guide.includedCount)
        assertEquals(0, guide.excludedCount)
        val hook = planOf(guide, 2L)
        assertEquals("开场钩子", hook.roleTag)
        assertTrue(hook.includeInEdit)
        // 9s 特写居中收紧至 4s（2500..6500），1.15× 提速，首段硬切
        assertEquals(2500L, hook.trimStartMs)
        assertEquals(6500L, hook.trimEndMs)
        assertEquals(1.15f, hook.speed, 0.0001f)
        assertEquals(ClipTransition.NONE.name, hook.transitionType)
        // 5s 中景收紧至 4s（500..4500）
        val c3 = planOf(guide, 3L)
        assertEquals(500L, c3.trimStartMs)
        assertEquals(4500L, c3.trimEndMs)
        assertEquals(1.15f, c3.speed, 0.0001f)
        assertEquals("正向主推", c3.roleTag)
        // 口述片段不裁剪、不提速
        val c4 = planOf(guide, 4L)
        assertEquals(0L, c4.trimStartMs)
        assertEquals(4000L, c4.trimEndMs)
        assertEquals(1.0f, c4.speed, 0.0001f)
        assertEquals("正向主推", c4.roleTag)
        // 8s 远景收紧至 4s（2000..6000）
        val c1 = planOf(guide, 1L)
        assertEquals(2000L, c1.trimStartMs)
        assertEquals(6000L, c1.trimEndMs)
        assertEquals("正向主推", c1.roleTag)
        // 总时长 = 各入选片段成片时长之和
        assertEquals(guide.clips.filter { it.includeInEdit }.sumOf { it.playDurationMs }, guide.totalDurationMs)
        val per = (4000L / 1.15f).toLong()
        assertEquals(per * 3 + 4000L, guide.totalDurationMs)
        // 选段依据写入 [立场衍生] 前缀（供 AI 决策说明识别来源）
        guide.clips.forEach { assertTrue(it.selectionReason.startsWith("[立场衍生]")) }
        assertTrue(hook.selectionReason.contains("性价比超高"))
        assertTrue(hook.selectionReason.contains("已核对事实 2 条"))
        // 依据摘要
        val basis = guide.basisText
        assertTrue(basis.startsWith("【立场】总体推荐 · 适合种草"))
        assertTrue(basis.contains("【用了哪些口述评价】"))
        assertTrue(basis.contains("好吃"))
        assertTrue(basis.contains("强烈推荐"))
        assertTrue(basis.contains("【用了哪些事实】"))
        assertTrue(basis.contains("事实核对「人均：38 元」（价格·已核对）"))
        assertTrue(basis.contains("事实核对「招牌菜：牛肉面」（推荐 / 招牌·已核对）"))
        assertTrue(basis.contains("开场钩子：第 2 段（开场钩子）"))
        assertTrue(basis.contains("收紧至 4.0s（3 段）、1.15× 提速（3 段）"))
        assertTrue(basis.contains("端侧规则（离线）生成"))
        assertFalse(basis.contains("/private/"))
    }

    @Test
    fun roastPlanOnPositiveDataDoesNotFabricateComplaints() {
        val set = plan(StancePlannerInput("周末探店", positiveClips(), positiveFacts(), seed = 0))
        val roast = set.planOf(StanceVersionRole.HONEST_ROAST)!!
        assertEquals("轻松吐槽版", roast.versionName)
        assertEquals(listOf(2L, 3L, 4L, 1L), roast.clips.sortedBy { it.timelineOrder }.map { it.clipId })
        val hook = planOf(roast, 2L)
        assertEquals("轻松开场", hook.roleTag)
        assertEquals(ClipTransition.NONE.name, hook.transitionType)
        assertEquals(1.25f, hook.speed, 0.0001f)
        assertEquals(3000L, hook.trimEndMs - hook.trimStartMs)
        val c3 = planOf(roast, 3L)
        assertEquals(ClipTransition.FLASH_WHITE.name, c3.transitionType)
        val basis = roast.basisText
        assertTrue(basis.contains("未检测到负向评价：版本名按数据调整为「轻松吐槽版」"))
        assertTrue(basis.contains("不编造槽点"))
        // 没有负向评价，不会凭空出现负向评价词
        assertTrue(roast.basis.usedEvaluations.none { it.contains("负向") })
        assertEquals(0, roast.basis.caveats.count { it.contains("冲突待裁决") })
    }

    @Test
    fun diaryPlanKeepsChronologicalOrderWithoutSpeedOrTrimChanges() {
        val set = plan(StancePlannerInput("周末探店", positiveClips(), positiveFacts(), seed = 0))
        val diary = set.planOf(StanceVersionRole.HEALING_DIARY)!!
        assertEquals("治愈日记版", diary.versionName)
        assertEquals(listOf(1L, 2L, 3L, 4L), diary.clips.sortedBy { it.timelineOrder }.map { it.clipId })
        assertEquals(1L, diary.hookClipId)
        val edits = diary.clips.sortedBy { it.timelineOrder }
        edits.forEachIndexed { idx, e ->
            assertTrue(e.includeInEdit)
            assertEquals(1.0f, e.speed, 0.0001f)
            if (idx == 0) {
                assertEquals(ClipTransition.NONE.name, e.transitionType)
            } else {
                assertEquals(ClipTransition.CROSS_DISSOLVE.name, e.transitionType)
            }
        }
        assertEquals(0L, edits[1].trimStartMs)
        assertEquals(9000L, edits[1].trimEndMs)
        assertEquals(listOf("开篇", "真实感受", "真实感受", "真实感受"), edits.map { it.roleTag })
        assertEquals(8000L + 9000L + 5000L + 4000L, diary.totalDurationMs)
        assertTrue(diary.basisText.contains("按原始时间线顺序保留，首段：第 1 段（开篇）"))
        assertTrue(diary.basisText.contains("保持原速与原裁剪，柔光叠化转场 3 处"))
        // 日记依据按片段顺序引用评价
        assertTrue(diary.basis.usedEvaluations.first().contains("氛围感"))
    }

    // ---------------------------------------------------------------------
    // 5. 版本规划：强负向（避坑攻略 / 真实吐槽 / 真实日记）
    // ---------------------------------------------------------------------

    @Test
    fun negativeDataSwitchesGuideToAvoidModeAndRoastToHonestRoast() {
        val set = plan(StancePlannerInput("踩雷记录", negativeClips(), negativeFacts(), seed = 0))
        assertEquals(UserStance.AVOID, set.report.stance)
        assertEquals(listOf("避坑攻略版", "真实吐槽版", "真实日记版"), set.plans.map { it.versionName })
        assertEquals(StanceVersionRole.HONEST_ROAST, set.recommendedRole)
        assertTrue(set.recommendedReason.contains("总体劝退"))

        val guide = set.planOf(StanceVersionRole.GUIDE_SEED)!!
        assertEquals(listOf(13L, 12L, 11L, 14L), guide.clips.sortedBy { it.timelineOrder }.map { it.clipId })
        val gHook = planOf(guide, 13L)
        assertEquals("避坑开场", gHook.roleTag)
        assertTrue(gHook.selectionReason.contains("避雷"))
        assertEquals("避坑重点", planOf(guide, 12L).roleTag)
        assertEquals("避坑重点", planOf(guide, 11L).roleTag)
        assertEquals("真实口碑", planOf(guide, 14L).roleTag)
        val gBasis = guide.basisText
        assertTrue(gBasis.contains("立场偏劝退（总体劝退 · 建议避坑）"))
        assertTrue(gBasis.contains("版本名按数据调整为「避坑攻略版」"))
        // 仅引用已核对事实，不引用待裁决 / 未核对事实
        assertTrue(gBasis.contains("事实核对「人均：68 元」（价格·已核对）"))
        assertFalse(gBasis.contains("45 元"))
        assertFalse(gBasis.contains("11:00-22:00"))
        assertTrue(gBasis.contains("1 条口述与画面冲突待裁决"))
        assertTrue(gBasis.contains("1 条事实尚未核对"))
        // 避坑版依据以负向评价优先
        assertTrue(guide.basis.usedEvaluations.first().contains("负向"))
        assertTrue(guide.basis.usedEvaluations.any { it.contains("避雷") })
        // 待裁决 / 未核对事实不出现在 usedFacts
        assertEquals(listOf("事实核对「人均：68 元」（价格·已核对）"), guide.basis.usedFacts)

        val roast = set.planOf(StanceVersionRole.HONEST_ROAST)!!
        assertEquals("真实吐槽版", roast.versionName)
        assertEquals(listOf(13L, 12L, 11L, 14L), roast.clips.sortedBy { it.timelineOrder }.map { it.clipId })
        val rHook = planOf(roast, 13L)
        assertEquals("吐槽开场", rHook.roleTag)
        assertEquals(ClipTransition.NONE.name, rHook.transitionType)
        assertEquals(1.0f, rHook.speed, 0.0001f)
        assertEquals("吐槽爆点", planOf(roast, 12L).roleTag)
        assertEquals("吐槽爆点", planOf(roast, 11L).roleTag)
        assertEquals("期望反差", planOf(roast, 14L).roleTag)
        assertEquals(ClipTransition.FLASH_WHITE.name, planOf(roast, 14L).transitionType)
        assertEquals(5000L, planOf(roast, 13L).trimEndMs - planOf(roast, 13L).trimStartMs)
        assertEquals(3000L, planOf(roast, 14L).trimEndMs - planOf(roast, 14L).trimStartMs)
        assertTrue(roast.basisText.contains("按「吐槽爆点 → 反转 / 反差 → 真实反应」重排"))
        assertTrue(roast.basis.usedEvaluations.first().contains("负向"))

        val diary = set.planOf(StanceVersionRole.HEALING_DIARY)!!
        assertEquals("真实日记版", diary.versionName)
        assertEquals(listOf(11L, 12L, 13L, 14L), diary.clips.sortedBy { it.timelineOrder }.map { it.clipId })
        assertTrue(diary.basisText.contains("立场偏劝退（总体劝退 · 建议避坑）：版本名按数据调整为「真实日记版」"))
        assertTrue(diary.clips.all { it.includeInEdit && it.speed == 1.0f })
    }

    // ---------------------------------------------------------------------
    // 6. 版本规划：褒贬不一（实测攻略 / 真实吐槽 / 随拍日记）+ 剪辑取舍
    // ---------------------------------------------------------------------

    @Test
    fun mixedDataAdjustsNamesAndExcludesNegativeOnlyClipFromGuide() {
        val set = plan(StancePlannerInput("一半惊喜一半踩雷", mixedClips(), emptyList(), seed = 0))
        assertEquals(UserStance.MIXED, set.report.stance)
        assertEquals(listOf("实测攻略版", "真实吐槽版", "随拍日记版"), set.plans.map { it.versionName })
        assertEquals(StanceVersionRole.HONEST_ROAST, set.recommendedRole)

        val guide = set.planOf(StanceVersionRole.GUIDE_SEED)!!
        assertEquals(listOf(21L, 24L, 22L), guide.clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }.map { it.clipId })
        assertEquals(3, guide.includedCount)
        assertEquals(1, guide.excludedCount)
        val excluded = planOf(guide, 23L)
        assertFalse(excluded.includeInEdit)
        assertEquals("剪掉", excluded.roleTag)
        assertEquals(3, excluded.timelineOrder)
        assertTrue(excluded.selectionReason.contains("以负向评价为主（踩雷）且无已核对事实"))
        assertTrue(guide.basisText.contains("检测到正负评价并存：版本名按数据调整为「实测攻略版」"))
        assertTrue(guide.basisText.contains("第 3 段（以负向评价为主（踩雷）"))
        assertEquals(listOf(23L), guide.basis.excludedClipIds)
        assertEquals(listOf(21L, 24L, 22L), guide.basis.highlightClipIds)
        // 纯画面 B-roll（高画质且未判定低质）在种草 / 实测版作为画面亮点保留
        assertEquals("画面亮点", planOf(guide, 22L).roleTag)

        val roast = set.planOf(StanceVersionRole.HONEST_ROAST)!!
        assertEquals(listOf(23L, 21L, 24L), roast.clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }.map { it.clipId })
        assertEquals(1, roast.excludedCount)
        val excludedBroll = planOf(roast, 22L)
        assertFalse(excludedBroll.includeInEdit)
        assertTrue(excludedBroll.selectionReason.contains("无口述、评价或事实的纯画面片段"))
        assertTrue(roast.basisText.contains("剪掉：第 2 段（无口述、评价或事实的纯画面片段，吐槽版节奏不需要）"))
        assertEquals("反转看点", planOf(roast, 21L).roleTag)
        assertEquals("期望反差", planOf(roast, 24L).roleTag)

        // 同一份数据用 seed=1 重新生成：攻略版改以 24 开场，兼有正负评价的 21 作为「正反看点」保留
        val guideSeed1 = plan(StancePlannerInput("一半惊喜一半踩雷", mixedClips(), emptyList(), seed = 1))
            .planOf(StanceVersionRole.GUIDE_SEED)!!
        assertEquals(24L, guideSeed1.hookClipId)
        assertEquals(listOf(24L, 21L, 22L), guideSeed1.clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }.map { it.clipId })
        assertEquals("正反看点", planOf(guideSeed1, 21L).roleTag)
        assertTrue(guideSeed1.basisText.contains("第 2 次生成"))
    }

    // ---------------------------------------------------------------------
    // 7. 锁定片段 / 低画质片段 / 结构不变量
    // ---------------------------------------------------------------------

    private fun lockedScenarioClips(): List<StanceClipInput> = listOf(
        clip(31, 0, 5000, "CLOSE_UP", usable = false, sharpness = 20, exposure = 20, stability = 20),
        clip(32, 1, 6000, "TALKING", voice = "真的好吃，必须推荐"),
        clip(
            33, 2, 4000, "MEDIUM", voice = "环境很治愈，很舒服", usable = false, sharpness = 20, exposure = 20, stability = 20,
            locked = true, trimStartMs = 1000L, trimEndMs = 3000L, speed = 1.5f, transition = "FADE_BLACK",
            selectionReason = "我的锁定片段"
        ),
        clip(34, 3, 5000, "WIDE")
    )

    @Test
    fun lockedClipsKeepOriginalEditsAndLowQualitySilentClipsAreExcluded() {
        val set = plan(StancePlannerInput("锁定测试", lockedScenarioClips(), emptyList(), seed = 0))
        val guide = set.planOf(StanceVersionRole.GUIDE_SEED)!!
        // 低画质且无口述 / 事实的 31 被剪掉；锁定片段 33 保持原裁剪 / 变速 / 转场 / 依据
        assertEquals(listOf(32L, 33L, 34L), guide.clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }.map { it.clipId })
        assertFalse(planOf(guide, 31L).includeInEdit)
        assertTrue(planOf(guide, 31L).selectionReason.contains("画质不达标且无口述评价 / 事实"))
        val locked = planOf(guide, 33L)
        assertTrue(locked.includeInEdit)
        assertEquals("用户锁定保留", locked.roleTag)
        assertEquals(1000L, locked.trimStartMs)
        assertEquals(3000L, locked.trimEndMs)
        assertEquals(1.5f, locked.speed, 0.0001f)
        assertEquals("FADE_BLACK", locked.transitionType)
        assertEquals("我的锁定片段", locked.selectionReason)
        assertTrue(guide.basisText.contains("用户锁定：1 段保持原裁剪 / 变速 / 转场"))
        // 未锁定的片段仍按规则收紧（TALKING 不裁剪）
        assertEquals(0L, planOf(guide, 32L).trimStartMs)
        assertEquals(6000L, planOf(guide, 32L).trimEndMs)
        assertEquals(1.0f, planOf(guide, 32L).speed, 0.0001f)
        // WIDE 且高画质的 34 收紧至 4s、1.15×
        assertEquals(500L, planOf(guide, 34L).trimStartMs)
        assertEquals(4500L, planOf(guide, 34L).trimEndMs)
        assertEquals(1.15f, planOf(guide, 34L).speed, 0.0001f)

        val diary = set.planOf(StanceVersionRole.HEALING_DIARY)!!
        assertEquals(listOf(32L, 33L, 34L), diary.clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }.map { it.clipId })
        assertEquals("我的锁定片段", planOf(diary, 33L).selectionReason)
        assertEquals(1.5f, planOf(diary, 33L).speed, 0.0001f)
        assertTrue(diary.basisText.contains("低画质且无口述评价 / 事实") || diary.basisText.contains("第 1 段（低画质且无口述评价 / 事实，日记版不纳入）"))
        assertFalse(planOf(diary, 31L).includeInEdit)

        val roast = set.planOf(StanceVersionRole.HONEST_ROAST)!!
        // 吐槽版只保留有口述 / 评价 / 事实的片段（32、33）
        assertEquals(listOf(32L, 33L), roast.clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }.map { it.clipId })
        assertEquals(2, roast.excludedCount)
    }

    @Test
    fun manualTrimOnNonDerivedClipIsRespectedAsBaseWindow() {
        val clips = listOf(
            clip(
                71, 0, 10000, "CLOSE_UP", voice = "真的好吃",
                trimStartMs = 1000L, trimEndMs = 7000L, selectionReason = "手动裁剪保留"
            )
        )
        val guide = plan(StancePlannerInput("手动裁剪", clips, emptyList(), seed = 0)).planOf(StanceVersionRole.GUIDE_SEED)!!
        val edit = planOf(guide, 71L)
        // 非立场衍生片段以用户手动窗口 1000..7000（6000ms > 4500）为基准，居中收紧至 4000ms：2000..6000
        assertEquals(2000L, edit.trimStartMs)
        assertEquals(6000L, edit.trimEndMs)
        assertEquals(1.15f, edit.speed, 0.0001f)
    }

    @Test
    fun regeneratingFromStanceDerivedTimelineDoesNotStackTrimsOrInheritExclusions() {
        fun applied(clips: List<StanceClipInput>, p: StanceVersionPlan): List<StanceClipInput> {
            val byId = p.clips.associateBy { it.clipId }
            return clips.map { c ->
                val e = byId.getValue(c.clipId)
                c.copy(
                    includeInEdit = e.includeInEdit,
                    trimStartMs = e.trimStartMs,
                    trimEndMs = e.trimEndMs,
                    speed = e.speed,
                    transitionType = e.transitionType,
                    selectionReason = e.selectionReason
                )
            }.sortedBy { c -> p.clips.first { it.clipId == c.clipId }.timelineOrder }
                .mapIndexed { i, c -> c.copy(orderIndex = i) }
        }

        val baseSet = plan(StancePlannerInput("叠加测试", mixedClips(), emptyList(), seed = 0))
        val guide0 = baseSet.planOf(StanceVersionRole.GUIDE_SEED)!!
        val afterGuide = applied(mixedClips(), guide0)
        val roast = plan(StancePlannerInput("叠加测试", afterGuide, emptyList(), seed = 0)).planOf(StanceVersionRole.HONEST_ROAST)!!
        // 从攻略版（第 23 段已被剪掉）后的时间线生成吐槽版：23 仍可重新入选并成为吐槽开场
        assertTrue(planOf(roast, 23L).includeInEdit)
        assertEquals(23L, roast.hookClipId)
        val afterRoast = applied(afterGuide, roast)

        // 从吐槽版后的时间线重新生成（seed=2 与 seed=0 同奇偶）：攻略版回到原片完整窗口收紧 / 变速，不叠加裁剪
        val guide2 = plan(StancePlannerInput("叠加测试", afterRoast, emptyList(), seed = 2)).planOf(StanceVersionRole.GUIDE_SEED)!!
        assertEquals(guide0.clips, guide2.clips)
        val visual = planOf(guide2, 22L)
        assertEquals(500L, visual.trimStartMs)
        assertEquals(4500L, visual.trimEndMs)
        assertEquals(1.15f, visual.speed, 0.0001f)
        assertEquals(guide0.totalDurationMs, guide2.totalDurationMs)
    }

    @Test
    fun planStructureInvariantsHoldForAllFixturesAndRoles() {
        val fixtures = listOf(
            Triple("pos", positiveClips(), positiveFacts()),
            Triple("neg", negativeClips(), negativeFacts()),
            Triple("mix", mixedClips(), emptyList()),
            Triple("lock", lockedScenarioClips(), emptyList())
        )
        for ((name, clips, facts) in fixtures) {
            for (seed in 0..1) {
                val set = plan(StancePlannerInput(name, clips, facts, seed))
                assertEquals("每个输入固定 3 个角色", 3, set.plans.size)
                for (p in set.plans) {
                    val ordered = p.clips.sortedBy { it.timelineOrder }
                    assertEquals("$name/${p.role}: 覆盖全部片段", clips.map { it.clipId }.toSet(), p.clips.map { it.clipId }.toSet())
                    assertEquals("每个片段只出现一次", clips.size, p.clips.size)
                    assertEquals("timelineOrder 连续", (0 until clips.size).toList(), ordered.map { it.timelineOrder })
                    val included = ordered.filter { it.includeInEdit }
                    val excluded = ordered.filter { !it.includeInEdit }
                    assertEquals("入选在前", (0 until included.size).toList(), included.map { it.timelineOrder })
                    assertEquals("剪掉在后", (included.size until clips.size).toList(), excluded.map { it.timelineOrder })
                    assertEquals(included.size, p.includedCount)
                    assertEquals(excluded.size, p.excludedCount)
                    assertEquals(included.sumOf { it.playDurationMs }, p.totalDurationMs)
                    assertTrue(p.versionName.isNotBlank() && p.versionName.length <= 20)
                    assertTrue(included.isNotEmpty())
                    assertTrue(included.all { it.selectionReason.isNotBlank() })
                    val basis = p.basisText
                    listOf("【立场】", "【用了哪些口述评价】", "【用了哪些事实】", "【选段与编排】", "【口径与提示】").forEach {
                        assertTrue("$name/${p.role}: 缺少 $it", basis.contains(it))
                    }
                    assertTrue("$name/${p.role}: 缺少离线口径声明", basis.contains("端侧规则（离线）生成"))
                    assertTrue(p.clips.all { it.trimStartMs >= 0L && it.trimEndMs >= it.trimStartMs && it.trimEndMs <= clips.first { c -> c.clipId == it.clipId }.durationMs })
                    assertTrue(included.all { it.trimEndMs > it.trimStartMs })
                    assertTrue(p.clips.all { it.speed in 0.5f..2.0f })
                    // 与版本对比 / 保存口径一致
                    p.clips.forEach { edit ->
                        val snap = ClipEditSnapshot(
                            clipId = edit.clipId, timelineOrder = edit.timelineOrder, includeInEdit = edit.includeInEdit,
                            trimStartMs = edit.trimStartMs, trimEndMs = edit.trimEndMs, selectionReason = edit.selectionReason,
                            subtitleDraft = "", speed = edit.speed, transitionType = edit.transitionType, volumeGain = edit.volumeGain
                        )
                        assertEquals(
                            VersionCompareLogic.snapshotPlayDurationMs(snap),
                            edit.playDurationMs
                        )
                    }
                }
            }
        }
    }

    @Test
    fun seedRegenerationRotatesHookAndDiaryTransitionsDeterministically() {
        val base = plan(StancePlannerInput("周期测试", mixedClips(), emptyList(), seed = 0))
        val same = plan(StancePlannerInput("周期测试", mixedClips(), emptyList(), seed = 0))
        assertEquals(base, same)
        val next = plan(StancePlannerInput("周期测试", mixedClips(), emptyList(), seed = 1))
        val cycle = plan(StancePlannerInput("周期测试", mixedClips(), emptyList(), seed = 2))
        // 种子 0 / 2 同一套钩子与转场；种子 1 轮换到第二候选开场
        assertEquals(base.planOf(StanceVersionRole.GUIDE_SEED)!!.hookClipId, cycle.planOf(StanceVersionRole.GUIDE_SEED)!!.hookClipId)
        assertEquals(21L, base.planOf(StanceVersionRole.GUIDE_SEED)!!.hookClipId)
        assertEquals(24L, next.planOf(StanceVersionRole.GUIDE_SEED)!!.hookClipId)
        assertEquals("开场钩子", planOf(next.planOf(StanceVersionRole.GUIDE_SEED)!!, 24L).roleTag)
        // 日记版：seed 0 柔光叠化 → seed 1 黑场渐显，但仍保持时间线顺序与原速
        val diary0 = base.planOf(StanceVersionRole.HEALING_DIARY)!!
        val diary1 = next.planOf(StanceVersionRole.HEALING_DIARY)!!
        assertEquals(ClipTransition.CROSS_DISSOLVE.name, planOf(diary0, 22L).transitionType)
        assertEquals(ClipTransition.FADE_BLACK.name, planOf(diary1, 22L).transitionType)
        assertEquals(diary0.clips.map { it.clipId }, diary1.clips.map { it.clipId })
        assertTrue(next.planOf(StanceVersionRole.HEALING_DIARY)!!.basisText.contains("第 2 次生成：按生成序号轮换开场钩子 / 转场风格"))
        // 攻略版 seed 1 的转场由硬切改为黑场渐显
        assertEquals(ClipTransition.FADE_BLACK.name, planOf(next.planOf(StanceVersionRole.GUIDE_SEED)!!, 21L).transitionType)
    }

    // ---------------------------------------------------------------------
    // 8. 事实为唯一依据 / 纯画面兜底 / 空素材
    // ---------------------------------------------------------------------

    @Test
    fun factsOnlyDataStillProducesThreePlansWithVerifiedFactsAsBasis() {
        val clips = listOf(clip(41, 0, 6000, "MEDIUM", voice = ""))
        val facts = listOf(
            fact(301, 41, "PLACE", "店名", "山城小馆", verified = true),
            fact(302, 41, "PRICE", "人均", "45 元", verified = true),
            fact(303, 41, "OTHER", "招牌菜", "牛肉面", verified = false)
        )
        val set = plan(StancePlannerInput("无口述", clips, facts, seed = 0))
        assertEquals(UserStance.NEUTRAL, set.report.stance)
        assertEquals(listOf("实用攻略版", "轻松吐槽版", "随拍日记版"), set.plans.map { it.versionName })
        assertEquals(StanceVersionRole.HEALING_DIARY, set.recommendedRole)
        set.plans.forEach { p ->
            assertEquals(1, p.includedCount)
            assertTrue(p.basis.usedEvaluations.isEmpty())
            assertEquals(2, p.basis.usedFacts.size)
            assertEquals("事实核对「人均：45 元」（价格·已核对）", p.basis.usedFacts[0])
            assertEquals("事实核对「店名：山城小馆」（店名 / 名称·已核对）", p.basis.usedFacts[1])
            assertFalse(p.basisText.contains("无已核对事实可作为依据"))
            assertTrue(p.basisText.contains("1 条事实尚未核对"))
            assertTrue(p.basisText.contains("未抽取到明确评价词"))
        }
        val guide = set.planOf(StanceVersionRole.GUIDE_SEED)!!
        assertTrue(guide.basisText.contains("纳入片段中未检测到正向评价：本版按画面质量与已核对事实编排，不编造推荐语"))
        assertEquals("开场钩子", planOf(guide, 41L).roleTag)
        assertTrue(planOf(guide, 41L).selectionReason.contains("已核对事实 2 条"))
        val roast = set.planOf(StanceVersionRole.HONEST_ROAST)!!
        assertTrue(roast.basisText.contains("未检测到负向评价：版本名按数据调整为「轻松吐槽版」"))
    }

    @Test
    fun silentUsableBrollFallsBackToTopQualityClipsForRoast() {
        val clips = listOf(
            clip(51, 0, 4000, "WIDE", sharpness = 60, exposure = 60, stability = 60),
            clip(52, 1, 4000, "MEDIUM", sharpness = 90, exposure = 90, stability = 90),
            clip(53, 2, 4000, "CLOSE_UP", sharpness = 80, exposure = 80, stability = 80)
        )
        val set = plan(StancePlannerInput("纯画面", clips, emptyList(), seed = 0))
        assertEquals(UserStance.NEUTRAL, set.report.stance)
        val roast = set.planOf(StanceVersionRole.HONEST_ROAST)!!
        // 没有任何口述 / 评价 / 事实：吐槽版兜底保留画质最高的 2 段，不编造任何评价
        assertEquals(2, roast.includedCount)
        assertEquals(listOf(52L, 53L), roast.clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }.map { it.clipId })
        assertEquals(1, roast.excludedCount)
        assertTrue(roast.basis.usedEvaluations.isEmpty())
        assertTrue(roast.basis.usedFacts.isEmpty())
        assertTrue(roast.basisText.contains("无已核对事实可作为依据"))
        // 攻略版 / 日记版仍保留全部高画质静默片段
        assertEquals(3, set.planOf(StanceVersionRole.GUIDE_SEED)!!.includedCount)
        assertEquals(3, set.planOf(StanceVersionRole.HEALING_DIARY)!!.includedCount)
        assertEquals(0, set.planOf(StanceVersionRole.GUIDE_SEED)!!.basis.usedEvaluations.size)
        // 三个版本均不包含任何虚构的评价词
        set.plans.forEach { p ->
            assertTrue(p.clips.all { it.selectionReason.contains("按画面质量") || it.selectionReason.contains("剪掉") })
        }
    }

    @Test
    fun emptyClipsReturnsNoPlansAndNeutralReport() {
        val set = plan(StancePlannerInput("空工程", emptyList(), emptyList(), seed = 0))
        assertTrue(set.plans.isEmpty())
        assertNull(set.recommendedPlan)
        assertEquals(UserStance.NEUTRAL, set.report.stance)
        assertEquals(25, set.report.confidence)
        assertTrue(set.summaryNote().contains("衍生 0 个版本"))
        assertTrue(set.summaryNote().contains("默认应用「—」"))
        // 0 时长片段不参与规划
        val zero = plan(StancePlannerInput("零时长", listOf(clip(61, 0, durationMs = 0L, voice = "好吃")), emptyList(), seed = 0))
        assertTrue(zero.plans.isEmpty())
    }

    // ---------------------------------------------------------------------
    // 9. 云端优化（可选）：解析 / 来源标注 / 回退 / 隐私与透明目录
    // ---------------------------------------------------------------------

    @Test
    fun cloudClientParsesResponseClampsFieldsAndFormatsSource() {
        val content = "```json\n{\"headline\":\"真实吐槽版 · 避雷实测\",\"basis\":\"本版先放踩雷口述，再补已核对的人均价格，不编造槽点。\"}\n```"
        val parsed = StanceVersionCloudClient.parseResponse(content)
        assertNotNull(parsed)
        assertEquals("真实吐槽版 · 避雷实测", parsed!!.first)
        assertEquals("本版先放踩雷口述，再补已核对的人均价格，不编造槽点。", parsed.second)

        assertNull(StanceVersionCloudClient.parseResponse("不是 JSON"))
        assertNull(StanceVersionCloudClient.parseResponse("{\"headline\":\"\"}"))
        assertNull(StanceVersionCloudClient.parseResponse("{\"headline\":\"只有标题\"}"))

        val longHeadline = "一".repeat(40)
        val longBasis = "二".repeat(600)
        val clamped = StanceVersionCloudClient.parseResponse("{\"headline\":\"$longHeadline\",\"basis\":\"$longBasis\"}")!!
        assertEquals(StanceVersionCloudClient.MAX_HEADLINE_LENGTH, clamped.first.length)
        assertTrue(clamped.first.endsWith("…"))
        assertEquals(StanceVersionCloudClient.MAX_BASIS_LENGTH, clamped.second.length)
        assertTrue(clamped.second.endsWith("…"))

        val copy = CloudVersionCopy("真实吐槽版 · 避雷实测", "本版先放踩雷口述。", "glm-4v-flash", 512L)
        val stored = StanceVersionCloudClient.toStoredCloudSummary(copy)
        assertTrue(stored.startsWith("【角度】真实吐槽版 · 避雷实测"))
        assertTrue(stored.contains("本版先放踩雷口述。"))
        assertTrue(stored.contains("【来源】云端优化（glm-4v-flash）"))
        assertTrue(stored.contains("可回退端侧版"))
    }

    @Test
    fun cloudPromptOnlyCarriesTextAndForbidsFabrication() {
        val local = "【立场】总体推荐 · 适合种草\n【用了哪些口述评价】\n· 口述场记「真的好吃」→ 好吃（口味·正向）"
        val prompt = StanceVersionCloudClient.buildUserPrompt("周末探店", "种草攻略版", "种草攻略版", local)
        assertTrue(prompt.contains("项目：周末探店"))
        assertTrue(prompt.contains("版本：种草攻略版（种草攻略版）"))
        assertTrue(prompt.contains("端侧规则生成的立场与依据摘要（唯一事实来源）"))
        assertTrue(prompt.contains("口述场记「真的好吃」→ 好吃（口味·正向）"))
        val system = StanceVersionCloudClient.SYSTEM_PROMPT
        assertTrue(system.contains("禁止新增任何未在输入中出现的评价词"))
        assertTrue(system.contains("{\"headline\":\"...\",\"basis\":\"...\"}"))
        // 不包含任何本机路径 / 账号 / 音视频二进制提示
        assertFalse(prompt.contains("/sdcard"))
        assertFalse(prompt.contains("Bearer"))
    }

    @Test
    fun basisSourceLabelsDistinguishLocalAndCloudForRollback() {
        assertEquals("LOCAL_RULES", VersionBasisSource.LOCAL)
        assertEquals("端侧规则（离线）", VersionBasisSource.label(VersionBasisSource.LOCAL))
        assertFalse(VersionBasisSource.isCloud(VersionBasisSource.LOCAL))

        val cloud = VersionBasisSource.cloud("glm-4v-flash")
        assertEquals("CLOUD:glm-4v-flash", cloud)
        assertTrue(VersionBasisSource.isCloud(cloud))
        assertEquals("glm-4v-flash", VersionBasisSource.modelOf(cloud))
        assertEquals("云端优化（glm-4v-flash）", VersionBasisSource.label(cloud))
        assertEquals("CLOUD:云端模型", VersionBasisSource.cloud("  "))
        assertFalse(VersionBasisSource.isCloud("CLOUD_FALLBACK"))
    }

    @Test
    fun versionBasisStateSupportsCloudOptimizeReoptimizeAndRollback() {
        val localText = "【立场】总体推荐 · 适合种草\n【用了哪些口述评价】\n· 口述场记「真的好吃」→ 好吃（口味·正向）"
        val local = VersionBasisState(basisSummary = localText)
        assertEquals(VersionBasisSource.LOCAL, local.basisSource)
        assertNull(local.rollbackToLocal())

        // 首次云端优化：保存云端文案 + 来源，端侧基线保留为原文案
        val cloud = local.applyCloud("【角度】小店必吃\n依据：好吃", VersionBasisSource.cloud("mock-model"))
        assertEquals("【角度】小店必吃\n依据：好吃", cloud.basisSummary)
        assertEquals("CLOUD:mock-model", cloud.basisSource)
        assertEquals("云端优化（mock-model）", VersionBasisSource.label(cloud.basisSource))
        assertEquals(localText, cloud.localBasisSummary)

        // 再次云端优化（换模型）：基线仍是最初的端侧文案，不会被上一次云端文案覆盖
        val cloud2 = cloud.applyCloud("【角度】二改\n依据：好吃", VersionBasisSource.cloud("mock-model-2"))
        assertEquals("CLOUD:mock-model-2", cloud2.basisSource)
        assertEquals(localText, cloud2.localBasisSummary)

        // 回退：恢复端侧文案与离线来源，基线保留以便再次优化后回退
        val rolledBack = cloud2.rollbackToLocal()!!
        assertEquals(localText, rolledBack.basisSummary)
        assertEquals(VersionBasisSource.LOCAL, rolledBack.basisSource)
        assertEquals("端侧规则（离线）", VersionBasisSource.label(rolledBack.basisSource))
        assertEquals(localText, rolledBack.localBasisSummary)

        // 也接受模型名（自动补 CLOUD: 前缀）与显式基线
        val withBaseline = VersionBasisState("旧文案").applyCloud("云端文案", "mock-model", baseline = "端侧基线")
        assertEquals("CLOUD:mock-model", withBaseline.basisSource)
        assertEquals("端侧基线", withBaseline.localBasisSummary)
        assertEquals("端侧基线", withBaseline.rollbackToLocal()!!.basisSummary)
    }

    @Test
    fun privacyCatalogAndTransparencyCoverStanceCloudPathHonestly() {
        val item = CloudDataFlowCatalog.items.first { it.operation.contains("口述立场多版本依据云端优化") }
        assertEquals(CloudFlowStatus.ON_USER_ACTION_WITH_KEY, item.status)
        assertTrue(item.recordedByTelemetry)
        assertTrue(item.payload.contains("纯文本"))
        assertFalse(item.payload.contains("API Key"))
        assertTrue(item.localFallback.contains("无 Key"))
        assertTrue(item.localFallback.contains("回退端侧版"))
        assertEquals("多版本依据云端优化", CloudDataFlowCatalog.telemetryUploadLabels[CloudDataFlowCatalog.TASK_STANCE_VERSION_CLOUD])
        // 目录既有约束仍成立：所有需 Key 路径都有无 Key 回退
        CloudDataFlowCatalog.items.filter { it.status == CloudFlowStatus.ON_USER_ACTION_WITH_KEY }.forEach {
            assertTrue("缺少无 Key 回退说明: ${it.operation}", it.localFallback.contains("无 Key"))
        }

        fun telemetry(bytes: Long, projectId: Long = 7L) = TelemetryRecordEntity(
            projectId = projectId, taskType = CloudDataFlowCatalog.TASK_STANCE_VERSION_CLOUD,
            engineLabel = "多版本依据云端优化 (glm-4v-flash)", rawVideoBytes = 0L, cloudPayloadBytes = bytes,
            edgeLatencyMs = 0L, cloudLatencyMs = 260L, toolStepsCount = 1, note = "仅上传版本名、立场摘要与口述 / 事实文本"
        )
        val evidence = PrivacyDataFlowBuilder.uploadEvidence(listOf(telemetry(600L), telemetry(400L), telemetry(0L)))
        val stance = evidence.first { it.taskType == CloudDataFlowCatalog.TASK_STANCE_VERSION_CLOUD }
        assertEquals(2, stance.callCount)
        assertEquals(1_000L, stance.payloadBytes)
        assertNull(PrivacyDataFlowBuilder.uploadEvidence(listOf(telemetry(0L))).firstOrNull { it.taskType == CloudDataFlowCatalog.TASK_STANCE_VERSION_CLOUD })

        val project = ProjectEntity(id = 7L, title = "周末探店", templateName = "FOOD_EXPLORE", userIntent = "记录")
        fun report(hasKey: Boolean, telemetryList: List<TelemetryRecordEntity>) = AiTransparencyBuilder.build(
            project = project, clips = emptyList(), facts = emptyList(), motions = emptyList(), sfx = emptyList(),
            cues = emptyList(), telemetry = telemetryList, hasValidKey = hasKey, cloudModel = "glm-4v-flash",
            aiDisclosureEnabled = true
        )
        val sent = report(true, listOf(telemetry(1_024L)))
        val sentItem = sent.dataFlowItems.first { it.kind.contains("多版本云端优化") }
        assertEquals(DataFlowStatus.SENT, sentItem.status)
        assertTrue(sentItem.evidence.contains("1.0 KB"))
        assertTrue(sent.anyCloudUpload)
        assertEquals(DataFlowStatus.NO_RECORD, report(true, emptyList()).dataFlowItems.first { it.kind.contains("多版本云端优化") }.status)
        val offline = report(false, emptyList())
        assertEquals(DataFlowStatus.NOT_SENT, offline.dataFlowItems.first { it.kind.contains("多版本云端优化") }.status)
        assertTrue(offline.dataFlowItems.first { it.kind.contains("多版本云端优化") }.evidence.contains("端侧规则生成"))
        // 其他项目的遥测不计入本项目
        assertEquals(
            DataFlowStatus.NO_RECORD,
            report(true, listOf(telemetry(500L, projectId = 8L))).dataFlowItems.first { it.kind.contains("多版本云端优化") }.status
        )
    }

    @Test
    fun transparencyRecognizesStanceDerivedSelectionReasonAsOfflineRuleSource() {
        val reason = "[立场衍生] 开场钩子｜依据：口述场记「真的很好吃」→ 好吃（口味·正向）"
        assertEquals("离线规则编排 · 口述立场多版本衍生（端侧）", AiTransparencyBuilder.reasonSource(reason, ""))
        val kind = ClipStanceImpression(
            clipId = 1L, orderIndex = 0, positiveWeight = 1.3f, negativeWeight = 0f, evidences = emptyList(),
            verifiedFactCount = 0, factCount = 0, pendingConflictCount = 0, isUsableShot = true, hasSpeech = true
        )
        assertTrue(kind.positiveDominant)
        val ev = StanceEvidenceItem(
            clipId = 1L, source = StanceSource.VOICE, category = EvaluationCategory.TASTE,
            polarity = EvaluationPolarity.POSITIVE, term = "好吃", snippet = "真的很好吃", weight = 1.3f
        )
        assertEquals("好吃（口味·正向）", ev.termLabel())
        val report: StanceReport = StanceExtractor.extract(StanceInput(listOf(clip(1, 0, voice = "真的很好吃"))))
        assertEquals(1, report.evidences.size)
        assertTrue(report.topPositiveTerms.first().chipLabel().startsWith("好吃×"))
    }
}
