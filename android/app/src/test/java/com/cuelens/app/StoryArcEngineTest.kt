package com.cuelens.app

import com.cuelens.app.edge.StoryArcEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.model.ActScorecard
import com.cuelens.app.model.ArcGrade
import com.cuelens.app.model.DirectorNote
import com.cuelens.app.model.DirectorNoteCategory
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.NoteSeverity
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryArcAct
import com.cuelens.app.model.StoryArcClipInput
import com.cuelens.app.model.StoryArcFactInput
import com.cuelens.app.model.StoryArcInput
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.model.StoryArcSlotInput
import com.cuelens.app.model.StoryChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导演笔记 · 叙事结构（故事弧）诊断引擎的 JVM 单测（纯 Kotlin，无 Android / 网络依赖）。
 */
class StoryArcEngineTest {

    // ---------------------------------------------------------------------
    // 测试夹具
    // ---------------------------------------------------------------------

    private fun clip(
        id: Long,
        startMs: Long,
        endMs: Long,
        type: ShotType,
        voice: String = "",
        subtitle: String = "",
        slotId: Long? = null,
        transition: Boolean = false,
        usable: Boolean = true,
        order: Int = (id - 1).toInt()
    ) = StoryArcClipInput(
        clipId = id,
        orderIndex = order,
        shotType = type,
        slotId = slotId,
        startMs = startMs,
        endMs = endMs,
        voiceNote = voice,
        subtitleText = subtitle,
        entersWithTransition = transition,
        usable = usable
    )

    private fun chapter(index: Int, startMs: Long, endMs: Long, title: String = "第${index + 1}章") =
        StoryChapter(id = "ch_${index + 1}", title = title, startMs = startMs, endMs = endMs)

    private fun fact(
        value: String,
        clipId: Long? = null,
        category: FactCategory = FactCategory.PRICE,
        verified: Boolean = false,
        state: FactConflictState = FactConflictState.NONE,
        visualClipId: Long? = null,
        sourceType: String = FactSourceTypes.VOICE,
        label: String = "测试事实"
    ) = StoryArcFactInput(
        category = category,
        label = label,
        valueText = value,
        sourceClipId = clipId,
        visualClipId = visualClipId,
        sourceType = sourceType,
        verified = verified,
        conflictState = state
    )

    private fun slot(id: Long, order: Int, type: ShotType, title: String = "槽位$id") =
        StoryArcSlotInput(slotId = id, orderIndex = order, title = title, shotType = type)

    /** 与演示工程同构的 5 段 20 秒时间线（3 章、3 项未核对事实、内置配乐、无音效 / 动效）。 */
    private fun demoInput(): StoryArcInput {
        val clips = listOf(
            clip(1, 0, 4000, ShotType.WIDE),
            clip(2, 4000, 8000, ShotType.TRANSITION),
            clip(
                3, 8000, 12000, ShotType.MEDIUM,
                voice = "[演示数据] 桌面是暖色灯光，座位很安静。",
                subtitle = "桌面是暖色灯光，座位很安静。"
            ),
            clip(
                4, 12000, 16000, ShotType.CLOSE_UP,
                voice = "[演示数据] 咖啡拉花轮廓清楚，杯垫是米白色。",
                subtitle = "咖啡拉花轮廓清楚，杯垫是米白色。"
            ),
            clip(
                5, 16000, 20000, ShotType.TALKING,
                voice = "[演示数据] 这杯拿铁18元，奶泡比较细，窗边光线很舒服。",
                subtitle = "这杯拿铁18元，奶泡比较细，窗边光线很舒服。"
            )
        )
        val chapters = listOf(chapter(0, 0, 4000), chapter(1, 4000, 16000), chapter(2, 16000, 20000))
        val facts = listOf(
            fact("18元", clipId = 5, label = "口述价格"),
            fact("虚构街角咖啡小店", clipId = 1, category = FactCategory.PLACE, label = "拍摄地点"),
            fact("奶泡细腻、窗边光线舒适", clipId = 5, category = FactCategory.OTHER, label = "体验描述")
        )
        return StoryArcInput(
            clips = clips,
            chapters = chapters,
            facts = facts,
            style = NarrativeStyle.GUIDE,
            hasBgm = true,
            bgmLabel = "探店 Lo-Fi",
            isDemoData = true
        )
    }

    /** 四章各 3 秒的标准四幕夹具（开场 / 铺垫 / 高潮 / 收尾各 1 段）。 */
    private fun fourActInput(
        opening: StoryArcClipInput = clip(1, 0, 3000, ShotType.WIDE),
        build: StoryArcClipInput = clip(2, 3000, 6000, ShotType.MEDIUM),
        climax: StoryArcClipInput = clip(3, 6000, 9000, ShotType.CLOSE_UP),
        ending: StoryArcClipInput = clip(4, 9000, 12000, ShotType.TALKING),
        facts: List<StoryArcFactInput> = emptyList(),
        hasBgm: Boolean = true,
        sfxCount: Int = 0,
        motionCount: Int = 0,
        style: NarrativeStyle = NarrativeStyle.GUIDE
    ) = StoryArcInput(
        clips = listOf(opening, build, climax, ending),
        chapters = listOf(chapter(0, 0, 3000), chapter(1, 3000, 6000), chapter(2, 6000, 9000), chapter(3, 9000, 12000)),
        facts = facts,
        style = style,
        hasBgm = hasBgm,
        bgmLabel = if (hasBgm) "测试配乐" else "",
        sfxCount = sfxCount,
        motionCount = motionCount
    )

    private fun StoryArcReport.requireNote(id: String): DirectorNote =
        notes.firstOrNull { it.id == id } ?: error("未找到建议 $id，实际：${notes.map { it.id }}")

    private fun StoryArcReport.scoreItem(key: String) = scoreItems.first { it.key == key }

    private fun StoryArcReport.actIndex(clipId: Long): Int =
        acts.first { clipId in it.clipIds }.act.ordinal

    /** 构造一段满分（100 分）的四幕时间线：18 秒、4 章、5 种景别、含互动 / 特写 / 转场 / 配乐 / 音效与 2 项已核对事实。 */
    private fun perfectInput(): StoryArcInput = StoryArcInput(
        clips = listOf(
            clip(1, 0, 3000, ShotType.CLOSE_UP, voice = "哇！这家店太好看了"),
            clip(2, 3000, 6000, ShotType.WIDE),
            clip(3, 6000, 9000, ShotType.MEDIUM, voice = "先看看环境，座位很舒服。"),
            clip(4, 9000, 11000, ShotType.INTERACTION, voice = "干杯！真的太开心了！", transition = true),
            clip(5, 11000, 14000, ShotType.CLOSE_UP, voice = "拉花很细腻。"),
            clip(6, 14000, 18000, ShotType.TALKING, voice = "这家店我一定会再来，推荐！", subtitle = "推荐！", transition = true)
        ),
        chapters = listOf(
            chapter(0, 0, 3000), chapter(1, 3000, 9000), chapter(2, 9000, 14000), chapter(3, 14000, 18000)
        ),
        facts = listOf(
            fact("街角咖啡", clipId = 1, category = FactCategory.PLACE, verified = true),
            fact("18元", clipId = 5, verified = true)
        ),
        style = NarrativeStyle.GUIDE,
        hasBgm = true,
        bgmLabel = "探店 Lo-Fi",
        sfxCount = 1
    )

    // ---------------------------------------------------------------------
    // 文本工具
    // ---------------------------------------------------------------------

    @Test
    fun `speech cleaning strips demo marker and merges voice with subtitle without double counting`() {
        assertEquals("这杯拿铁18元 窗边很舒服", StoryArcEngine.cleanSpeech("[演示数据] 这杯拿铁18元   窗边很舒服 "))
        val same = clip(1, 0, 4000, ShotType.TALKING, voice = "[演示数据] 汤头很浓郁，真的绝了！", subtitle = "汤头很浓郁，真的绝了！")
        assertEquals("汤头很浓郁，真的绝了！", StoryArcEngine.mergedSpeech(same))
        assertEquals(listOf("浓郁", "真的", "绝了"), StoryArcEngine.emotionWords("汤头很浓郁，真的绝了！"))
        assertEquals(listOf("浓郁", "真的", "绝了"), StoryArcEngine.emotionWords(StoryArcEngine.mergedSpeech(same)))
        assertEquals(1, StoryArcEngine.exclamationCount(StoryArcEngine.mergedSpeech(same)))

        // 字幕包含口述时取字幕（不重复拼接），口述与字幕互不包含时用逗号拼接
        val contained = clip(2, 0, 4000, ShotType.TALKING, voice = "很舒服", subtitle = "很舒服，推荐")
        assertEquals("很舒服，推荐", StoryArcEngine.mergedSpeech(contained))
        assertEquals(listOf("舒服", "推荐"), StoryArcEngine.emotionWords(StoryArcEngine.mergedSpeech(contained)))
        val different = clip(3, 0, 4000, ShotType.TALKING, voice = "好吃", subtitle = "有点贵")
        assertEquals("好吃，有点贵", StoryArcEngine.mergedSpeech(different))
    }

    @Test
    fun `emotion words prefer longer phrases and count exclamations in both widths`() {
        assertEquals(listOf("太好吃"), StoryArcEngine.emotionWords("太好吃"))
        assertEquals(listOf("哇塞"), StoryArcEngine.emotionWords("哇塞"))
        assertEquals(listOf("不推荐"), StoryArcEngine.emotionWords("不推荐"))
        assertEquals(listOf("哇", "惊艳"), StoryArcEngine.emotionWords("哇！太惊艳了！"))
        assertEquals(listOf("真的", "不错", "推荐"), StoryArcEngine.emotionWords("真的不错，推荐！"))
        assertEquals(listOf("舒服"), StoryArcEngine.emotionWords("[演示数据] 这杯拿铁18元，奶泡比较细，窗边光线很舒服。"))
        assertTrue(StoryArcEngine.emotionWords("桌面是暖色灯光，座位很安静。").isEmpty())
        assertEquals(3, StoryArcEngine.exclamationCount("太好喝了!!太棒了！"))
        assertEquals(0, StoryArcEngine.exclamationCount("平平淡淡。"))
    }

    @Test
    fun `clip energy combines shot base emotion exclamation verified facts and transition`() {
        assertEquals(2.0f, StoryArcEngine.clipEnergy(clip(1, 0, 1000, ShotType.CLOSE_UP), 0), 0.0001f)
        assertEquals(2.0f, StoryArcEngine.clipEnergy(clip(2, 0, 1000, ShotType.INTERACTION), 0), 0.0001f)
        assertEquals(0.0f, StoryArcEngine.clipEnergy(clip(3, 0, 1000, ShotType.TRANSITION), 0), 0.0001f)
        val talking = clip(4, 0, 1000, ShotType.TALKING, voice = "哇！太好喝了！")
        // 口述 1 + 情绪词 2（哇、太好喝了）+ 感叹 2（两个感叹号）
        assertEquals(1.0f + 2.0f + 2.0f, StoryArcEngine.clipEnergy(talking, 0), 0.0001f)
        // 已核对事实最多计入 2 条（每条 0.75）
        assertEquals(1.0f + 1.5f, StoryArcEngine.clipEnergy(clip(5, 0, 1000, ShotType.TALKING), 5), 0.0001f)
        assertEquals(0.5f + 0.25f, StoryArcEngine.clipEnergy(clip(6, 0, 1000, ShotType.MEDIUM, transition = true), 0), 0.0001f)
        // 情绪词最多 3 个、感叹最多 2 个
        val loud = clip(7, 0, 1000, ShotType.TALKING, voice = "哇！天哪！太好吃了！惊艳，喜欢，推荐")
        assertEquals(1.0f + 3.0f + 2.0f, StoryArcEngine.clipEnergy(loud, 0), 0.0001f)
    }

    @Test
    fun `clock formatting matches chapter timestamps`() {
        assertEquals("00:00", StoryArcEngine.clock(0))
        assertEquals("00:12", StoryArcEngine.clock(12_000))
        assertEquals("01:05", StoryArcEngine.clock(64_600))
        assertEquals("1:00:00", StoryArcEngine.clock(3_600_000))
    }

    // ---------------------------------------------------------------------
    // 四幕划分与评分
    // ---------------------------------------------------------------------

    @Test
    fun `empty timeline returns zero score report with four empty acts`() {
        val report = StoryArcEngine.analyze(StoryArcInput())
        assertEquals(0, report.clipCount)
        assertEquals(0, report.score)
        assertEquals(ArcGrade.LOOSE, report.grade)
        assertEquals(StoryArcAct.ORDER, report.acts.map { it.act })
        assertTrue(report.acts.all { it.clipCount == 0 && it.sharePercent == 0 })
        assertTrue(report.notes.isEmpty())
        assertTrue(report.highlights.isEmpty())
        assertEquals(StoryArcEngine.ENGINE_LABEL, report.engineLabel)
        assertTrue(report.isHeuristic)
        assertTrue(report.headline.contains("没有启用的片段"))
        assertEquals("无可用片段", report.inferenceNote)
    }

    @Test
    fun `demo timeline is anchored by three chapters and produces deterministic score and notes`() {
        val report = StoryArcEngine.analyze(demoInput())
        assertEquals(5, report.clipCount)
        assertEquals(20_000L, report.totalDurationMs)
        assertTrue(report.chaptersAnchored)
        assertEquals(3, report.chapterCount)
        // 第 1 章 → 开场；第 2 章（转场 + 中景 + 特写）按能量拆为铺垫 / 高潮；第 3 章 → 收尾
        assertEquals(StoryArcAct.OPENING.ordinal, report.actIndex(1))
        assertEquals(StoryArcAct.BUILD.ordinal, report.actIndex(2))
        assertEquals(StoryArcAct.BUILD.ordinal, report.actIndex(3))
        assertEquals(StoryArcAct.CLIMAX.ordinal, report.actIndex(4))
        assertEquals(StoryArcAct.ENDING.ordinal, report.actIndex(5))
        assertEquals(listOf(20, 40, 20, 20), report.acts.map { it.sharePercent })

        assertEquals(100, report.scoreItems.sumOf { it.max })
        assertEquals(report.score, report.scoreItems.sumOf { it.earned })
        assertEquals(73, report.score)
        assertEquals(ArcGrade.GOOD, report.grade)
        assertEquals(20, report.scoreItem("structure").earned)
        assertEquals(20, report.scoreItem("rhythm").earned)
        assertEquals(2, report.scoreItem("opening").earned)
        assertEquals(12, report.scoreItem("climax").earned)
        assertEquals(9, report.scoreItem("shot").earned)
        assertEquals(10, report.scoreItem("ending").earned)

        assertEquals(
            listOf("opening_weak", "missing_interaction", "climax_no_burst", "facts_unverified"),
            report.notes.map { it.id }
        )
        assertEquals(2, report.highPriorityCount)
        assertEquals(
            listOf(NoteSeverity.HIGH, NoteSeverity.HIGH, NoteSeverity.MEDIUM, NoteSeverity.MEDIUM),
            report.notes.map { it.severity }
        )
        val openingWeak = report.requireNote("opening_weak")
        assertEquals("开场缺少钩子", openingWeak.title)
        assertEquals(4L, openingWeak.targetClipId)
        assertEquals(ShotType.TALKING, openingWeak.reshootShotType)
        assertNull(openingWeak.slotId)

        val interaction = report.requireNote("missing_interaction")
        assertEquals(ShotType.INTERACTION, interaction.reshootShotType)
        assertEquals(4L, interaction.targetClipId)
        assertTrue(interaction.replaceHint.contains("第 2 段"))

        val noBurst = report.requireNote("climax_no_burst")
        assertEquals(4L, noBurst.targetClipId)
        assertTrue(noBurst.replaceHint.contains("第 5 段"))

        val facts = report.requireNote("facts_unverified")
        assertEquals(5L, facts.targetClipId)
        assertTrue(facts.evidence.contains("已核对 0 项，未核对 3 项"))

        assertTrue(report.headline.startsWith("基本成型（73 分）：开场缺少钩子；缺少人物互动镜头"))
        assertTrue(report.headline.endsWith("另有 2 项建议"))
        assertTrue(report.highlights.any { it.contains("四幕完整") })
        assertTrue(report.highlights.any { it.contains("已按 3 个章节锚定四幕") })
        assertTrue(report.highlights.any { it.contains("收尾有情绪落点") })
        assertTrue(report.isDemoData)
        assertTrue(report.inferenceNote.contains("中间章「第2章」按片段能量拆分为铺垫与高潮"))
        assertTrue(report.inferenceNote.contains("高潮起于第 4 段"))

        // 确定性：同一输入重复分析，结果完全一致
        assertEquals(report, StoryArcEngine.analyze(demoInput()))
    }

    @Test
    fun `perfect timeline scores 100 with no notes and lists highlights`() {
        val report = StoryArcEngine.analyze(perfectInput())
        assertEquals(100, report.score)
        assertEquals(ArcGrade.SOLID, report.grade)
        assertTrue("unexpected notes: ${report.notes.map { it.id }}", report.notes.isEmpty())
        assertEquals(StoryArcEngine.MAX_STRUCTURE, report.scoreItem("structure").earned)
        assertEquals(StoryArcEngine.MAX_RHYTHM, report.scoreItem("rhythm").earned)
        assertEquals(StoryArcEngine.MAX_OPENING, report.scoreItem("opening").earned)
        assertEquals(StoryArcEngine.MAX_CLIMAX, report.scoreItem("climax").earned)
        assertEquals(StoryArcEngine.MAX_SHOT, report.scoreItem("shot").earned)
        assertEquals(StoryArcEngine.MAX_ENDING, report.scoreItem("ending").earned)
        assertEquals("结构扎实（100 分）：四幕完整、节奏均衡，未发现明显结构问题", report.headline)
        assertTrue(report.highlights.any { it.contains("四幕完整") })
        assertTrue(report.highlights.any { it.contains("含人物互动镜头") })
        assertTrue(report.highlights.any { it.contains("景别层次丰富（5 种") })
        assertEquals(6, report.highlights.size)
    }

    @Test
    fun `without chapters five equal silent clips fall back to time and energy heuristic`() {
        val clips = listOf(
            clip(1, 0, 4000, ShotType.WIDE),
            clip(2, 4000, 8000, ShotType.MEDIUM),
            clip(3, 8000, 12000, ShotType.MEDIUM),
            clip(4, 12000, 16000, ShotType.MEDIUM),
            clip(5, 16000, 20000, ShotType.MEDIUM)
        )
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips))
        assertFalse(report.chaptersAnchored)
        assertEquals(0, report.chapterCount)
        // 等能量时按「最接近理想高潮位置 65%」打破平局 → 第 4 段为高潮
        assertEquals(StoryArcAct.OPENING.ordinal, report.actIndex(1))
        assertEquals(StoryArcAct.BUILD.ordinal, report.actIndex(2))
        assertEquals(StoryArcAct.BUILD.ordinal, report.actIndex(3))
        assertEquals(StoryArcAct.CLIMAX.ordinal, report.actIndex(4))
        assertEquals(StoryArcAct.ENDING.ordinal, report.actIndex(5))
        assertTrue(report.inferenceNote.contains("尚未生成章节"))
        val inferred = report.requireNote("chapters_inferred")
        assertEquals(NoteSeverity.LOW, inferred.severity)
        assertFalse(inferred.canLocate)
        assertFalse(inferred.canReshoot)
        // 无配乐、无转场、无音效 → 节拍 0 分并给出转场建议
        assertEquals(4L, report.requireNote("missing_interaction").targetClipId)
        val transition = report.requireNote("transition_weak")
        assertTrue(transition.canReshoot)
        assertEquals(ShotType.TRANSITION, transition.reshootShotType)
        assertTrue(transition.evidence.contains("配乐"))
        // 收尾为中景且无口述 / 事实 → 高优先级「结尾缺少情绪与信息落点」
        val endingNote = report.requireNote("ending_no_emotion")
        assertEquals(NoteSeverity.HIGH, endingNote.severity)
        assertEquals("结尾缺少情绪与信息落点", endingNote.title)
        assertEquals(5L, endingNote.targetClipId)
        // 高潮为无爆点的中景，能量不高于铺垫 → 高潮 0 分
        assertEquals(0, report.scoreItem("climax").earned)
        assertNotNull(report.notes.firstOrNull { it.id == "climax_no_burst" })
        assertNotNull(report.notes.firstOrNull { it.id == "climax_weak" })
        // 缺少互动与特写时不再重复报「景别变化偏少」
        assertNull(report.notes.firstOrNull { it.id == "shot_monotone" })
        assertNotNull(report.notes.firstOrNull { it.id == "no_closeup" })
    }

    @Test
    fun `fallback folds trailing middle clips into climax when peak is not early`() {
        val clips = (1..6).map { i -> clip(i.toLong(), (i - 1) * 4000L, i * 4000L, ShotType.MEDIUM) }
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips))
        assertFalse(report.chaptersAnchored)
        // 24 秒 6 段等能量：峰值取最接近 65% 的第 4 段（中点 58%），起点 50% 不早于 45% → 第 5 段并入高潮
        assertEquals(
            listOf(StoryArcAct.OPENING, StoryArcAct.BUILD, StoryArcAct.BUILD, StoryArcAct.CLIMAX, StoryArcAct.CLIMAX, StoryArcAct.ENDING),
            report.acts.flatMap { act -> List(act.clipCount) { act.act } }
        )
        assertEquals(listOf(4L, 8L, 8L, 4L), report.acts.map { it.durationMs / 1000 })
        assertNull(report.notes.firstOrNull { it.id == "ending_long" })
    }

    @Test
    fun `early energy peak turns trailing clips into ending and reports long ending`() {
        val clips = listOf(
            clip(1, 0, 4000, ShotType.WIDE),
            clip(2, 4000, 8000, ShotType.TALKING, voice = "哇！太好吃了！真的太惊艳了！"),
            clip(3, 8000, 12000, ShotType.MEDIUM),
            clip(4, 12000, 16000, ShotType.MEDIUM),
            clip(5, 16000, 20000, ShotType.TALKING, voice = "谢谢观看")
        )
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, hasBgm = true))
        // 峰值在第 2 段（起点 20% < 45%）：高潮仅第 2 段，其后中间段并入收尾 → 收尾占 60%
        assertEquals(StoryArcAct.OPENING.ordinal, report.actIndex(1))
        assertEquals(StoryArcAct.CLIMAX.ordinal, report.actIndex(2))
        assertEquals(StoryArcAct.ENDING.ordinal, report.actIndex(3))
        assertEquals(StoryArcAct.ENDING.ordinal, report.actIndex(4))
        assertEquals(StoryArcAct.ENDING.ordinal, report.actIndex(5))
        assertEquals(listOf(20, 0, 20, 60), report.acts.map { it.sharePercent })
        assertNotNull(report.notes.firstOrNull { it.id == "build_short" })
        val endingLong = report.requireNote("ending_long")
        assertEquals("收尾过长（含高潮后的回落段）", endingLong.title)
        assertTrue(endingLong.evidence.contains("高潮在第 2 段已开始"))
        assertEquals(StoryArcAct.ENDING.ordinal, report.actIndex(endingLong.targetClipId!!))
        assertNull(report.notes.firstOrNull { it.id == "energy_peak_misplaced" })
    }

    @Test
    fun `five chapters pick the highest energy middle chapter as climax`() {
        val clips = listOf(
            clip(1, 0, 3000, ShotType.WIDE),
            clip(2, 3000, 6000, ShotType.MEDIUM),
            clip(3, 6000, 9000, ShotType.MEDIUM),
            clip(4, 9000, 12000, ShotType.CLOSE_UP, voice = "哇！太惊艳了！"),
            clip(5, 12000, 15000, ShotType.TALKING, voice = "这家店很舒服，推荐。")
        )
        val chapters = listOf(
            chapter(0, 0, 3000, "开场"),
            chapter(1, 3000, 6000, "进店"),
            chapter(2, 6000, 9000, "环境"),
            chapter(3, 9000, 12000, "高光"),
            chapter(4, 12000, 15000, "总结")
        )
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, chapters = chapters, hasBgm = true))
        assertTrue(report.chaptersAnchored)
        assertEquals(5, report.chapterCount)
        assertEquals(
            listOf(StoryArcAct.OPENING, StoryArcAct.BUILD, StoryArcAct.BUILD, StoryArcAct.CLIMAX, StoryArcAct.ENDING),
            report.acts.flatMap { act -> List(act.clipCount) { act.act } }
        )
        assertTrue(report.inferenceNote.contains("能量最高的「高光」为高潮"))
        assertEquals(2, report.actCard(StoryArcAct.BUILD)!!.clipCount)
        assertEquals(1, report.actCard(StoryArcAct.CLIMAX)!!.clipCount)
        assertEquals(1, report.actCard(StoryArcAct.ENDING)!!.clipCount)
        assertTrue(report.highlights.any { it.contains("已按 5 个章节锚定四幕") })
    }

    @Test
    fun `three chapters with neutral middle clips split at the clip closest to ideal climax position`() {
        val clips = listOf(
            clip(1, 0, 4000, ShotType.WIDE),
            clip(2, 4000, 8000, ShotType.MEDIUM),
            clip(3, 8000, 12000, ShotType.MEDIUM),
            clip(4, 12000, 16000, ShotType.MEDIUM),
            clip(5, 16000, 20000, ShotType.TALKING)
        )
        val chapters = listOf(chapter(0, 0, 4000), chapter(1, 4000, 16000), chapter(2, 16000, 20000))
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, chapters = chapters))
        assertEquals(
            listOf(StoryArcAct.OPENING, StoryArcAct.BUILD, StoryArcAct.BUILD, StoryArcAct.CLIMAX, StoryArcAct.ENDING),
            report.acts.flatMap { act -> List(act.clipCount) { act.act } }
        )
        assertTrue(report.inferenceNote.contains("高潮起于第 4 段"))
    }

    @Test
    fun `chapter anchoring keeps opening and ending when chapters split clips mid-way`() {
        val clips = listOf(
            clip(1, 0, 5000, ShotType.WIDE),
            clip(2, 5000, 10000, ShotType.TALKING, voice = "还不错")
        )
        val chapters = listOf(chapter(0, 0, 3300), chapter(1, 3300, 6600), chapter(2, 6600, 10000))
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, chapters = chapters))
        assertTrue(report.chaptersAnchored)
        assertEquals(StoryArcAct.OPENING.ordinal, report.actIndex(1))
        assertEquals(StoryArcAct.ENDING.ordinal, report.actIndex(2))
        assertEquals(0, report.actCard(StoryArcAct.BUILD)!!.clipCount)
        assertEquals(0, report.actCard(StoryArcAct.CLIMAX)!!.clipCount)
        assertNotNull(report.notes.firstOrNull { it.id == "climax_missing" })
    }

    @Test
    fun `chapters below three are ignored with inferred note and stale chapters add a warning`() {
        val twoChapters = demoInput().copy(chapters = listOf(chapter(0, 0, 10000), chapter(1, 10000, 20000)))
        val inferred = StoryArcEngine.analyze(twoChapters)
        assertFalse(inferred.chaptersAnchored)
        val note = inferred.requireNote("chapters_inferred")
        assertTrue(note.evidence.contains("有效章节只有 2 章"))
        assertNull(inferred.notes.firstOrNull { it.id == "chapters_stale" })

        val stale = StoryArcEngine.analyze(demoInput().copy(chaptersStale = true))
        assertTrue(stale.chaptersAnchored)
        val staleNote = stale.requireNote("chapters_stale")
        assertEquals(NoteSeverity.LOW, staleNote.severity)
        assertEquals(73, stale.score)
    }

    // ---------------------------------------------------------------------
    // 节奏 / 开场 / 高潮 / 收尾
    // ---------------------------------------------------------------------

    @Test
    fun `opening longer than 30 percent loses rhythm points and suggests trimming the longest clip`() {
        val clips = listOf(
            clip(1, 0, 2000, ShotType.WIDE),
            clip(2, 2000, 4000, ShotType.MEDIUM),
            clip(3, 4000, 6000, ShotType.CLOSE_UP, voice = "哇！好看！"),
            clip(4, 6000, 8000, ShotType.MEDIUM),
            clip(5, 8000, 10000, ShotType.CLOSE_UP),
            clip(6, 10000, 12000, ShotType.TALKING, voice = "很舒服，推荐！")
        )
        val chapters = listOf(chapter(0, 0, 6000), chapter(1, 6000, 8000), chapter(2, 8000, 10000), chapter(3, 10000, 12000))
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, chapters = chapters, hasBgm = true))
        assertEquals(listOf(50, 17, 17, 17), report.acts.map { it.sharePercent })
        val note = report.requireNote("opening_long")
        assertEquals(NoteSeverity.HIGH, note.severity)
        assertEquals(StoryArcAct.OPENING, note.act)
        assertTrue(note.evidence.contains("开场占全片 50%"))
        assertNotNull(note.replaceHint)
        assertEquals(1L, note.targetClipId) // 开场 3 段等长 2 秒，取第一段
        assertTrue(report.scoreItem("rhythm").detail.contains("开场 50%（1/5）"))
    }

    @Test
    fun `build length threshold is style sensitive`() {
        // 58% 铺垫：种草攻略超过 55% 触发「铺垫过长」，情绪日记阈值 65% 不触发
        val longClips = listOf(
            clip(1, 0, 1000, ShotType.WIDE),
            clip(2, 1000, 6800, ShotType.MEDIUM),
            clip(3, 6800, 8000, ShotType.CLOSE_UP, voice = "哇！太惊艳了！"),
            clip(4, 8000, 10000, ShotType.TALKING, voice = "很舒服，推荐！")
        )
        val longChapters = listOf(chapter(0, 0, 1000), chapter(1, 1000, 6800), chapter(2, 6800, 8000), chapter(3, 8000, 10000))
        val guide = StoryArcEngine.analyze(StoryArcInput(clips = longClips, chapters = longChapters, hasBgm = true, style = NarrativeStyle.GUIDE))
        assertEquals(58, guide.actCard(StoryArcAct.BUILD)!!.sharePercent)
        val guideNote = guide.requireNote("build_long")
        assertEquals(NoteSeverity.HIGH, guideNote.severity)
        assertEquals(2L, guideNote.targetClipId)
        assertTrue(guideNote.evidence.contains("超过种草攻略建议上限 55%"))
        assertTrue(guide.scoreItem("rhythm").detail.contains("铺垫 58%（2/10"))

        val diary = StoryArcEngine.analyze(StoryArcInput(clips = longClips, chapters = longChapters, hasBgm = true, style = NarrativeStyle.DIARY))
        assertNull(diary.notes.firstOrNull { it.id == "build_long" })
        assertTrue(diary.scoreItem("rhythm").detail.contains("铺垫 58%（6/10"))
        assertTrue(diary.score > guide.score)

        // 50% 铺垫：种草攻略得 6/10（超过 45% 的理想上限），情绪日记得 10/10
        val midClips = listOf(
            clip(1, 0, 1000, ShotType.WIDE),
            clip(2, 1000, 6000, ShotType.MEDIUM),
            clip(3, 6000, 8000, ShotType.CLOSE_UP, voice = "哇！太惊艳了！"),
            clip(4, 8000, 10000, ShotType.TALKING, voice = "很舒服，推荐！")
        )
        val midChapters = listOf(chapter(0, 0, 1000), chapter(1, 1000, 6000), chapter(2, 6000, 8000), chapter(3, 8000, 10000))
        val midGuide = StoryArcEngine.analyze(StoryArcInput(clips = midClips, chapters = midChapters, hasBgm = true, style = NarrativeStyle.GUIDE))
        val midDiary = StoryArcEngine.analyze(StoryArcInput(clips = midClips, chapters = midChapters, hasBgm = true, style = NarrativeStyle.DIARY))
        assertNull(midGuide.notes.firstOrNull { it.id == "build_long" })
        assertTrue(midGuide.scoreItem("rhythm").detail.contains("铺垫 50%（6/10"))
        assertTrue(midDiary.scoreItem("rhythm").detail.contains("铺垫 50%（10/10"))
    }

    @Test
    fun `build shorter than 10 percent reports short build with medium reshoot suggestion`() {
        val clips = listOf(
            clip(1, 0, 4000, ShotType.WIDE),
            clip(2, 4000, 5000, ShotType.MEDIUM),
            clip(3, 5000, 8000, ShotType.CLOSE_UP, voice = "哇！太惊艳了！"),
            clip(4, 8000, 12000, ShotType.TALKING, voice = "很舒服，推荐！")
        )
        val chapters = listOf(chapter(0, 0, 4000), chapter(1, 4000, 5000), chapter(2, 5000, 8000), chapter(3, 8000, 12000))
        val slots = listOf(slot(50, 0, ShotType.MEDIUM, "补拍 · 进店中景"))
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, chapters = chapters, slots = slots, hasBgm = true))
        val note = report.requireNote("build_short")
        assertEquals(NoteSeverity.MEDIUM, note.severity)
        assertEquals("铺垫过短", note.title)
        assertEquals(3L, note.targetClipId)
        assertTrue(note.canReshoot)
        assertEquals(ShotType.MEDIUM, note.reshootShotType)
        assertEquals(50L, note.slotId)
        assertEquals("补拍 · 进店中景", note.slotTitle)
    }

    @Test
    fun `climax missing on a two clip timeline locates the highest energy clip`() {
        val clips = listOf(
            clip(1, 0, 2000, ShotType.WIDE),
            clip(2, 2000, 4000, ShotType.TALKING, voice = "挺舒服的")
        )
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips))
        assertFalse(report.chaptersAnchored)
        assertEquals(StoryArcAct.OPENING.ordinal, report.actIndex(1))
        assertEquals(StoryArcAct.ENDING.ordinal, report.actIndex(2))
        assertEquals(10, report.scoreItem("structure").earned)
        val note = report.requireNote("climax_missing")
        assertEquals(NoteSeverity.HIGH, note.severity)
        assertEquals(2L, note.targetClipId)
        assertTrue(note.replaceHint!!.contains("全片能量最高的是 第 2 段"))
        assertEquals(ShotType.CLOSE_UP, note.reshootShotType)
        assertNull(report.notes.firstOrNull { it.id == "build_short" })
        assertNotNull(report.notes.firstOrNull { it.id == "missing_interaction" })
        assertNotNull(report.notes.firstOrNull { it.id == "transition_weak" })
    }

    @Test
    fun `single clip timeline gets missing climax and ending notes`() {
        val clips = listOf(clip(1, 0, 3000, ShotType.TALKING, voice = "哇！太惊艳了！"))
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips))
        assertEquals(StoryArcAct.OPENING.ordinal, report.actIndex(1))
        assertEquals(5, report.scoreItem("structure").earned)
        val ending = report.requireNote("ending_missing")
        assertEquals(NoteSeverity.HIGH, ending.severity)
        assertEquals(1L, ending.targetClipId)
        assertTrue(ending.canReshoot)
        assertEquals(ShotType.TALKING, ending.reshootShotType)
        assertEquals(0, report.scoreItem("ending").earned)
        // 单段不提示铺垫 / 转场 / 章节
        assertNull(report.notes.firstOrNull { it.id == "build_short" })
        assertNull(report.notes.firstOrNull { it.id == "transition_weak" })
        assertNull(report.notes.firstOrNull { it.id == "chapters_inferred" })
    }

    @Test
    fun `opening hook points accumulate and low severity notes cover partial hooks`() {
        // 开场有情绪口述 + 已核对事实，但无特写 / 互动画面 → 8/15 分 + LOW「缺少特写或互动画面」
        val talkingReport = StoryArcEngine.analyze(
            fourActInput(
                opening = clip(1, 0, 3000, ShotType.TALKING, voice = "哇！这家店太惊艳了！"),
                build = clip(2, 3000, 6000, ShotType.WIDE),
                climax = clip(3, 6000, 9000, ShotType.MEDIUM, voice = "很舒服，推荐"),
                ending = clip(4, 9000, 12000, ShotType.TALKING, voice = "很舒服，推荐！"),
                facts = listOf(fact("街角咖啡", clipId = 1, category = FactCategory.PLACE, verified = true)),
                hasBgm = true
            )
        )
        assertEquals(8, talkingReport.scoreItem("opening").earned)
        assertNull(talkingReport.notes.firstOrNull { it.id == "opening_weak" })
        val noVisual = talkingReport.requireNote("opening_no_visual")
        assertEquals(NoteSeverity.LOW, noVisual.severity)
        assertEquals(ShotType.CLOSE_UP, noVisual.reshootShotType)
        assertEquals(1L, noVisual.targetClipId)

        // 开场只有特写画面、没有口述 / 事实（占 20%）→ 7/15 分 + LOW「缺少口播或信息钩子」
        val silentCloseUpReport = StoryArcEngine.analyze(
            StoryArcInput(
                clips = listOf(
                    clip(1, 0, 2400, ShotType.CLOSE_UP),
                    clip(2, 2400, 6000, ShotType.MEDIUM, voice = "进店看看"),
                    clip(3, 6000, 9000, ShotType.CLOSE_UP, voice = "哇！太惊艳了！"),
                    clip(4, 9000, 12000, ShotType.TALKING, voice = "很舒服，推荐！")
                ),
                chapters = listOf(chapter(0, 0, 2400), chapter(1, 2400, 6000), chapter(2, 6000, 9000), chapter(3, 9000, 12000)),
                hasBgm = true
            )
        )
        assertEquals(7, silentCloseUpReport.scoreItem("opening").earned)
        assertNull(silentCloseUpReport.notes.firstOrNull { it.id == "opening_weak" })
        val noSpeech = silentCloseUpReport.requireNote("opening_no_speech")
        assertEquals(NoteSeverity.LOW, noSpeech.severity)
        assertEquals(ShotType.TALKING, noSpeech.reshootShotType)
        assertEquals(1L, noSpeech.targetClipId)

        // 开场占 25% 超过 20% → 时长分 0；有互动 + 情绪 + 已核对事实 → 13/15，且无开场类建议
        val richReport = StoryArcEngine.analyze(
            StoryArcInput(
                clips = listOf(
                    clip(1, 0, 3000, ShotType.INTERACTION, voice = "哇！太开心了！"),
                    clip(2, 3000, 6000, ShotType.WIDE),
                    clip(3, 6000, 9000, ShotType.CLOSE_UP, voice = "好细腻"),
                    clip(4, 9000, 12000, ShotType.TALKING, voice = "很舒服，推荐！")
                ),
                chapters = listOf(chapter(0, 0, 3000), chapter(1, 3000, 6000), chapter(2, 6000, 9000), chapter(3, 9000, 12000)),
                facts = listOf(fact("18元", clipId = 1, verified = true)),
                hasBgm = true
            )
        )
        assertEquals(13, richReport.scoreItem("opening").earned)
        assertTrue(richReport.notes.none { it.category == DirectorNoteCategory.OPENING })
    }

    @Test
    fun `climax lacking close up or interaction locates existing impact clip elsewhere`() {
        val clips = listOf(
            clip(1, 0, 4000, ShotType.WIDE, voice = "今天来看看这家店"),
            clip(2, 4000, 8000, ShotType.CLOSE_UP),
            clip(3, 8000, 12000, ShotType.MEDIUM, voice = "哇！真的太惊艳了！"),
            clip(4, 12000, 16000, ShotType.TALKING, voice = "这家店很舒服，推荐。")
        )
        val chapters = listOf(chapter(0, 0, 4000), chapter(1, 4000, 8000), chapter(2, 8000, 12000), chapter(3, 12000, 16000))
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, chapters = chapters, hasBgm = true))
        assertEquals(StoryArcAct.CLIMAX.ordinal, report.actIndex(3))
        val note = report.requireNote("climax_no_impact")
        assertEquals(NoteSeverity.MEDIUM, note.severity)
        assertEquals(2L, note.targetClipId) // 定位到铺垫中的特写镜头
        assertTrue(note.replaceHint.contains("第 2 段"))
        assertEquals(ShotType.INTERACTION, note.reshootShotType)
        assertEquals(14, report.scoreItem("climax").earned)
        assertTrue(report.scoreItem("climax").detail.contains("景别冲击（特写/互动）0/6"))
        assertNull(report.notes.firstOrNull { it.id == "climax_no_burst" })
        // 开场为平铺直叙的口述 → 仍然缺少钩子
        assertNotNull(report.notes.firstOrNull { it.id == "opening_weak" })
        assertNull(report.notes.firstOrNull { it.id == "no_closeup" })
    }

    @Test
    fun `climax weaker than build and energy peak outside climax are reported`() {
        val clips = listOf(
            clip(1, 0, 3000, ShotType.WIDE),
            clip(2, 3000, 6000, ShotType.TALKING, voice = "哇！太好吃了！真的太惊艳了！"),
            clip(3, 6000, 9000, ShotType.MEDIUM),
            clip(4, 9000, 12000, ShotType.MEDIUM, voice = "推荐，很舒服"),
            clip(5, 12000, 15000, ShotType.MEDIUM, voice = "真的不错，喜欢"),
            clip(6, 15000, 18000, ShotType.TALKING, voice = "这家店很舒服，推荐！")
        )
        val chapters = listOf(
            chapter(0, 0, 3000), chapter(1, 3000, 6000), chapter(2, 6000, 9000),
            chapter(3, 9000, 15000), chapter(4, 15000, 18000)
        )
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, chapters = chapters, hasBgm = true))
        // 第 2 章与第 4 章能量并列 6.0，按规则取更靠后的中间章（第 4 章 = 第 4、5 段）为高潮
        assertEquals(StoryArcAct.BUILD.ordinal, report.actIndex(2))
        assertEquals(StoryArcAct.BUILD.ordinal, report.actIndex(3))
        assertEquals(StoryArcAct.CLIMAX.ordinal, report.actIndex(4))
        assertEquals(StoryArcAct.CLIMAX.ordinal, report.actIndex(5))
        assertEquals(StoryArcAct.ENDING.ordinal, report.actIndex(6))
        val weak = report.requireNote("climax_weak")
        assertEquals(2L, weak.targetClipId)
        assertTrue(weak.evidence.contains("高潮平均能量 1.00/秒 ≤ 铺垫 1.08/秒"))
        val peak = report.requireNote("energy_peak_misplaced")
        assertEquals(2L, peak.targetClipId)
        assertEquals(StoryArcAct.BUILD, peak.act)
        assertTrue(peak.evidence.contains("高于高潮段最高"))
        assertEquals(8, report.scoreItem("climax").earned) // 爆点 8 + 冲击 0 + 爬升 0
        assertNull(report.notes.firstOrNull { it.id == "climax_no_burst" })
    }

    @Test
    fun `verified fact on a medium climax still unlocks the burst score`() {
        val report = StoryArcEngine.analyze(
            fourActInput(
                build = clip(2, 3000, 6000, ShotType.MEDIUM, voice = "进店看看"),
                climax = clip(3, 6000, 9000, ShotType.MEDIUM),
                ending = clip(4, 9000, 12000, ShotType.TALKING, voice = "很舒服，推荐！"),
                facts = listOf(fact("18元", clipId = 3, verified = true)),
                hasBgm = true
            )
        )
        // 爆点 8 + 景别冲击 0 + 能量爬升 6 = 14
        assertEquals(14, report.scoreItem("climax").earned)
        assertNull(report.notes.firstOrNull { it.id == "climax_no_burst" })
        assertEquals(1, report.actCard(StoryArcAct.CLIMAX)!!.verifiedFactCount)
        assertTrue(report.highlights.any { it.contains("已核对事实") })
    }

    @Test
    fun `ending without emotion reports medium note and points to the emotional clip elsewhere`() {
        val clips = listOf(
            clip(1, 0, 2000, ShotType.WIDE),
            clip(2, 2000, 5000, ShotType.MEDIUM, voice = "先看看环境"),
            clip(3, 5000, 8000, ShotType.CLOSE_UP, voice = "哇！太惊艳了！"),
            clip(4, 8000, 10000, ShotType.TALKING, voice = "这家店在街角，价格 18 元。")
        )
        val chapters = listOf(chapter(0, 0, 2000), chapter(1, 2000, 5000), chapter(2, 5000, 8000), chapter(3, 8000, 10000))
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, chapters = chapters, hasBgm = true))
        val note = report.requireNote("ending_no_emotion")
        assertEquals(NoteSeverity.MEDIUM, note.severity)
        assertEquals("结尾缺少情绪落点", note.title)
        assertEquals(3L, note.targetClipId)
        assertTrue(note.replaceHint.contains("第 3 段"))
        assertTrue(note.evidence.contains("口述 / 总结"))
        assertEquals(5, report.scoreItem("ending").earned)
        assertEquals(ShotType.TALKING, note.reshootShotType)
        assertNotNull(report.notes.firstOrNull { it.id == "opening_weak" })
    }

    @Test
    fun `silent ending without speech or facts reports high note targeting the ending clip`() {
        val clips = listOf(
            clip(1, 0, 3000, ShotType.WIDE),
            clip(2, 3000, 6000, ShotType.MEDIUM),
            clip(3, 6000, 9000, ShotType.CLOSE_UP),
            clip(4, 9000, 12000, ShotType.WIDE)
        )
        val chapters = listOf(chapter(0, 0, 3000), chapter(1, 3000, 6000), chapter(2, 6000, 9000), chapter(3, 9000, 12000))
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, chapters = chapters, hasBgm = true))
        val note = report.requireNote("ending_no_emotion")
        assertEquals(NoteSeverity.HIGH, note.severity)
        assertEquals("结尾缺少情绪与信息落点", note.title)
        assertEquals(4L, note.targetClipId)
        assertEquals(2, report.scoreItem("ending").earned)
    }

    @Test
    fun `long ending over 30 percent triggers note and short ending under 5 percent gets low note`() {
        val longClips = listOf(
            clip(1, 0, 2000, ShotType.WIDE),
            clip(2, 2000, 4000, ShotType.MEDIUM),
            clip(3, 4000, 6000, ShotType.CLOSE_UP, voice = "哇！太惊艳了！"),
            clip(4, 6000, 9000, ShotType.MEDIUM),
            clip(5, 9000, 12000, ShotType.WIDE),
            clip(6, 12000, 20000, ShotType.TALKING, voice = "很舒服，推荐！")
        )
        val longChapters = listOf(chapter(0, 0, 2000), chapter(1, 2000, 4000), chapter(2, 4000, 6000), chapter(3, 6000, 20000))
        val longReport = StoryArcEngine.analyze(StoryArcInput(clips = longClips, chapters = longChapters, hasBgm = true))
        assertEquals(70, longReport.actCard(StoryArcAct.ENDING)!!.sharePercent)
        val longNote = longReport.requireNote("ending_long")
        assertEquals(NoteSeverity.MEDIUM, longNote.severity)
        assertEquals("收尾过长", longNote.title)
        assertEquals(6L, longNote.targetClipId)
        assertEquals(8, longReport.scoreItem("ending").earned)

        val shortClips = listOf(
            clip(1, 0, 4000, ShotType.WIDE),
            clip(2, 4000, 8000, ShotType.MEDIUM),
            clip(3, 8000, 14000, ShotType.CLOSE_UP, voice = "哇！太惊艳了！"),
            clip(4, 14000, 14500, ShotType.TALKING, voice = "很舒服，推荐！")
        )
        val shortChapters = listOf(chapter(0, 0, 4000), chapter(1, 4000, 8000), chapter(2, 8000, 14000), chapter(3, 14000, 14500))
        val shortReport = StoryArcEngine.analyze(StoryArcInput(clips = shortClips, chapters = shortChapters, hasBgm = true))
        assertEquals(3, shortReport.actCard(StoryArcAct.ENDING)!!.sharePercent)
        val shortNote = shortReport.requireNote("ending_short")
        assertEquals(NoteSeverity.LOW, shortNote.severity)
        assertEquals(4L, shortNote.targetClipId)
        assertEquals(8, shortReport.scoreItem("ending").earned)
        assertNull(shortReport.notes.firstOrNull { it.id == "ending_long" })
    }

    // ---------------------------------------------------------------------
    // 事实核对口径
    // ---------------------------------------------------------------------

    @Test
    fun `pending conflict fact is never counted as verified and yields high priority note`() {
        val facts = listOf(
            fact("18元", clipId = 5, verified = true, state = FactConflictState.PENDING, visualClipId = 4, label = "口述价格"),
            fact("街角咖啡", clipId = 1, category = FactCategory.PLACE, verified = false, label = "拍摄地点")
        )
        val report = StoryArcEngine.analyze(demoInput().copy(facts = facts))
        assertEquals(0, report.actCard(StoryArcAct.ENDING)!!.verifiedFactCount)
        assertEquals(0, report.actCard(StoryArcAct.CLIMAX)!!.verifiedFactCount)
        val pending = report.requireNote("facts_pending")
        assertEquals(NoteSeverity.HIGH, pending.severity)
        assertEquals(5L, pending.targetClipId)
        assertTrue(pending.evidence.contains("有 1 项事实口述与画面矛盾"))
        assertTrue(pending.evidence.contains("口述价格「18元」"))
        val unverified = report.requireNote("facts_unverified")
        assertTrue(unverified.evidence.contains("已核对 0 项，未核对 2 项，其中待裁决 1 项"))
        // 待裁决事实（即使误传 verified=true）不能为高潮解锁爆点分
        assertTrue(report.scoreItem("climax").detail.contains("爆点（情绪/感叹/已核对事实）0/8"))
    }

    @Test
    fun `adjudicated facts are verified while undetermined facts stay unverified`() {
        val facts = listOf(
            fact("18元", clipId = 5, verified = true, state = FactConflictState.ADOPTED_VOICE),
            fact("街角咖啡", clipId = 1, category = FactCategory.PLACE, verified = true, state = FactConflictState.ADOPTED_VISUAL, visualClipId = 4),
            fact("营业时间", clipId = 3, category = FactCategory.TIME, verified = true, state = FactConflictState.UNDETERMINED)
        )
        val report = StoryArcEngine.analyze(demoInput().copy(facts = facts))
        assertNull(report.notes.firstOrNull { it.id == "facts_pending" })
        val note = report.requireNote("facts_unverified")
        assertEquals(NoteSeverity.MEDIUM, note.severity)
        assertTrue(note.evidence.contains("共 3 项事实：已核对 2 项，未核对 1 项，其中无法判断 1 项"))
        // 采用口述：来源片段 5（收尾）；采用画面：来源片段 1（开场）与画面片段 4（高潮）都计入已核对事实
        assertEquals(1, report.actCard(StoryArcAct.OPENING)!!.verifiedFactCount)
        assertEquals(1, report.actCard(StoryArcAct.CLIMAX)!!.verifiedFactCount)
        assertEquals(1, report.actCard(StoryArcAct.ENDING)!!.verifiedFactCount)
        // 高潮段（第 4 段）因画面来源的已核对事实解锁爆点分
        assertTrue(report.scoreItem("climax").detail.contains("爆点（情绪/感叹/已核对事实）8/8"))
    }

    @Test
    fun `all facts verified clears fact notes and fact target falls back to visual clip`() {
        val verifiedFacts = listOf(
            fact("18元", clipId = 5, verified = true),
            fact("街角咖啡", clipId = 1, category = FactCategory.PLACE, verified = true),
            fact("舒适", clipId = 5, category = FactCategory.OTHER, verified = true)
        )
        val clean = StoryArcEngine.analyze(demoInput().copy(facts = verifiedFacts))
        assertNull(clean.notes.firstOrNull { it.id == "facts_unverified" })
        assertNull(clean.notes.firstOrNull { it.id == "facts_pending" })
        assertTrue(clean.highlights.any { it.contains("已有 3 项已核对事实") })

        // sourceClipId 不在时间线、visualClipId 在时间线 → 定位到画面来源片段
        val visualOnly = StoryArcEngine.analyze(
            fourActInput(
                facts = listOf(fact("28元", clipId = 999, verified = true, state = FactConflictState.PENDING, visualClipId = 3)),
                hasBgm = true
            )
        )
        assertEquals(3L, visualOnly.requireNote("facts_pending").targetClipId)
    }

    @Test
    fun `guide style without any facts suggests extracting and verifying facts only for guide`() {
        val base = fourActInput(
            opening = clip(1, 0, 3000, ShotType.CLOSE_UP, voice = "哇！这家店太好看了！"),
            build = clip(2, 3000, 6000, ShotType.WIDE),
            climax = clip(3, 6000, 9000, ShotType.INTERACTION, voice = "干杯！真的太开心了！", transition = true),
            ending = clip(4, 9000, 12000, ShotType.TALKING, voice = "很舒服，推荐！", transition = true),
            sfxCount = 1,
            style = NarrativeStyle.GUIDE
        )
        val guide = StoryArcEngine.analyze(base)
        val note = guide.requireNote("no_facts")
        assertEquals(NoteSeverity.LOW, note.severity)
        assertEquals(1L, note.targetClipId) // 首个含口述的片段是片头特写
        assertTrue(note.canReshoot)
        assertEquals(ShotType.TALKING, note.reshootShotType)

        val diary = StoryArcEngine.analyze(base.copy(style = NarrativeStyle.DIARY))
        assertNull(diary.notes.firstOrNull { it.id == "no_facts" })
    }

    // ---------------------------------------------------------------------
    // 景别 / 互动 / 转场 / 槽位
    // ---------------------------------------------------------------------

    @Test
    fun `reshoot slot matching only uses uncovered slots and skips slots covered by usable clips`() {
        val clips = listOf(
            clip(1, 0, 2000, ShotType.CLOSE_UP, slotId = 10, usable = true),
            clip(2, 2000, 4000, ShotType.MEDIUM, slotId = 11, usable = false),
            clip(3, 4000, 6000, ShotType.TALKING, voice = "很舒服，推荐！", slotId = 17, usable = true)
        )
        val slots = listOf(
            slot(10, 0, ShotType.CLOSE_UP, "已覆盖特写"),
            slot(11, 1, ShotType.MEDIUM, "画质不足的中景槽位"),
            slot(13, 2, ShotType.INTERACTION, "互动槽位 B"),
            slot(12, 3, ShotType.INTERACTION, "互动槽位 A"),
            slot(17, 4, ShotType.TALKING, "已覆盖口播槽位"),
            slot(19, 5, ShotType.TALKING, "备用口播槽位")
        )
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, slots = slots, hasBgm = true))
        // 互动槽位按 orderIndex 优先匹配 orderIndex=2 的 13 号槽位
        val interaction = report.requireNote("missing_interaction")
        assertEquals(13L, interaction.slotId)
        assertEquals("互动槽位 B", interaction.slotTitle)
        // 中景槽位只绑定了不可用片段 → 仍视为未覆盖
        val build = report.requireNote("build_short")
        assertEquals(11L, build.slotId)
        assertEquals("画质不足的中景槽位", build.slotTitle)
        // 口播槽位 17 已被可用片段覆盖 → 跳过，匹配未覆盖的 19 号槽位
        val noBurst = report.requireNote("climax_no_burst")
        assertEquals(ShotType.TALKING, noBurst.reshootShotType)
        assertEquals(19L, noBurst.slotId)
        assertEquals("备用口播槽位", noBurst.slotTitle)
        val noImpact = report.requireNote("climax_no_impact")
        assertEquals(ShotType.INTERACTION, noImpact.reshootShotType)
        assertEquals(13L, noImpact.slotId)
        assertEquals(1L, noImpact.targetClipId) // 定位到片头已有的特写镜头
        // 无未覆盖互动 / 口播槽位时 slotId 为空（覆盖型槽位 10 不会被选中）
        val plain = StoryArcEngine.analyze(
            StoryArcInput(
                clips = clips.map { if (it.slotId == 19L) it.copy(slotId = 17L) else it },
                slots = slots.filter { it.slotId != 19L },
                hasBgm = true
            )
        )
        assertNull(plain.requireNote("climax_no_burst").slotId)
        assertTrue(plain.requireNote("climax_no_burst").canReshoot)
    }

    @Test
    fun `shot monotone note suggests an aspect missing from closeup and talking only timelines`() {
        val clips = listOf(
            clip(1, 0, 3000, ShotType.CLOSE_UP, voice = "哇！太好看了！"),
            clip(2, 3000, 6000, ShotType.TALKING, voice = "先看看环境"),
            clip(3, 6000, 9000, ShotType.TALKING, voice = "真的不错，推荐"),
            clip(4, 9000, 12000, ShotType.CLOSE_UP, voice = "很舒服")
        )
        val chapters = listOf(chapter(0, 0, 3000), chapter(1, 3000, 6000), chapter(2, 6000, 9000), chapter(3, 9000, 12000))
        val report = StoryArcEngine.analyze(StoryArcInput(clips = clips, chapters = chapters, hasBgm = true))
        val note = report.requireNote("shot_monotone")
        assertEquals(NoteSeverity.MEDIUM, note.severity)
        assertEquals(ShotType.WIDE, note.reshootShotType)
        assertTrue(report.scoreItem("shot").detail.contains("景别 2 种 +3/7"))
        // 景别 3 + 互动 0 + 节拍 1（配乐）= 4
        assertEquals(4, report.scoreItem("shot").earned)
    }

    @Test
    fun `transition and beat note fires only when at least two of three beat cues are missing`() {
        val base = fourActInput(
            opening = clip(1, 0, 3000, ShotType.CLOSE_UP, voice = "哇！这家店太好看了！"),
            climax = clip(3, 6000, 9000, ShotType.INTERACTION, voice = "干杯！真的太开心了！"),
            ending = clip(4, 9000, 12000, ShotType.TALKING, voice = "很舒服，推荐！")
        )
        // 无转场、无配乐、无音效 → 0/4，并给出可补拍转场的建议
        val none = StoryArcEngine.analyze(base.copy(hasBgm = false, bgmLabel = "", sfxCount = 0, motionCount = 0))
        val note = none.requireNote("transition_weak")
        assertEquals(NoteSeverity.LOW, note.severity)
        assertTrue(note.canReshoot)
        assertEquals(ShotType.TRANSITION, note.reshootShotType)
        assertTrue(note.evidence.contains("入场转场 / 转场镜头、配乐、音效 / 动效点缀"))
        assertEquals(0, none.scoreItem("shot").earned - 7 - 4) // 景别 7 + 互动 4 + 节拍 0

        // 只有配乐、无转场无音效 → 1/4（仍提醒，可补拍转场）
        val bgmOnly = StoryArcEngine.analyze(base.copy(hasBgm = true, sfxCount = 0, motionCount = 0))
        val note2 = bgmOnly.requireNote("transition_weak")
        assertTrue(note2.canReshoot)
        assertEquals(ShotType.TRANSITION, note2.reshootShotType)
        assertTrue(note2.evidence.contains("全片缺少入场转场 / 转场镜头、音效 / 动效点缀"))
        assertTrue(note2.evidence.contains("配乐「测试配乐」"))

        // 有配乐 + 1 个音效，但无转场 → 2/4，不再提醒
        val bgmAndSfx = StoryArcEngine.analyze(base.copy(hasBgm = true, sfxCount = 1))
        assertNull(bgmAndSfx.notes.firstOrNull { it.id == "transition_weak" })
        assertEquals(2, bgmAndSfx.scoreItem("shot").earned - 7 - 4)

        // 2 处转场信号 + 配乐 + 0 音效 → 3/4，不再提醒
        val withTransitions = StoryArcEngine.analyze(
            StoryArcInput(
                clips = base.clips.map { if (it.clipId == 3L || it.clipId == 4L) it.copy(entersWithTransition = true) else it },
                chapters = base.chapters,
                hasBgm = true,
                sfxCount = 0
            )
        )
        assertNull(withTransitions.notes.firstOrNull { it.id == "transition_weak" })
        // 仅有 1 处转场 + 配乐 → 2/4，不再提醒
        val oneTransition = StoryArcEngine.analyze(
            StoryArcInput(
                clips = base.clips.map { if (it.clipId == 3L) it.copy(entersWithTransition = true) else it },
                chapters = base.chapters,
                hasBgm = true
            )
        )
        assertNull(oneTransition.notes.firstOrNull { it.id == "transition_weak" })
    }

    @Test
    fun `report invariants hold across fixtures`() {
        val inputs = listOf(
            demoInput(),
            perfectInput(),
            fourActInput(),
            StoryArcInput(clips = listOf(clip(1, 0, 3000, ShotType.WIDE)))
        )
        for (input in inputs) {
            val report = StoryArcEngine.analyze(input)
            assertEquals(StoryArcAct.ORDER, report.acts.map { it.act })
            assertEquals(100, report.scoreItems.sumOf { it.max })
            assertEquals(report.score, report.scoreItems.sumOf { it.earned })
            assertEquals(report.grade, ArcGrade.fromScore(report.score))
            assertTrue(report.score in 0..100)
            val ranks = report.notes.map { it.severity.rank }
            assertEquals(ranks.sorted(), ranks)
            if (report.clipCount > 0) {
                assertEquals(100.0, report.acts.sumOf { it.sharePercent }.toDouble(), 1.0)
                assertEquals(report.clipCount, report.acts.sumOf { it.clipCount })
                assertTrue(report.acts.all { it.summaryConsistent() })
                // 四幕首尾相接、互不重叠
                val nonEmpty = report.acts.filter { it.clipCount > 0 }
                for (i in 0 until nonEmpty.lastIndex) {
                    assertEquals(nonEmpty[i].endMs, nonEmpty[i + 1].startMs)
                }
            }
            assertTrue(report.disclaimer.contains("确定性启发式"))
            assertTrue(report.disclaimer.contains("不调用大模型"))
            assertTrue(report.notes.all { it.evidence.isNotBlank() && it.suggestion.isNotBlank() && it.title.isNotBlank() })
            assertTrue(report.notes.all { note -> note.targetClipId == null || report.acts.any { note.targetClipId in it.clipIds } })
            assertTrue(report.notes.all { note -> !note.canReshoot || note.reshootShotType != null })
            assertTrue(report.notes.all { note -> note.targetClipId == null || note.targetClipStartMs != null && note.targetClipLabel.isNotBlank() })
        }
    }

    private fun ActScorecard.summaryConsistent(): Boolean =
        if (clipCount == 0) summary == "无片段" && clipIds.isEmpty()
        else clipIds.size == clipCount && summary.startsWith("$clipCount 段")
}
