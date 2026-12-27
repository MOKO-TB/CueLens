package com.cuelens.app

import com.cuelens.app.edge.ChapterEditor
import com.cuelens.app.edge.ChapterPlannerEngine
import com.cuelens.app.model.ChapterClipInput
import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自动章节切分与标题规则的 JVM 单测（纯 Kotlin，无 Android 依赖）。
 */
class ChapterPlannerEngineTest {

    /** 演示工程同构的 5 段输入：远景 / 转场 / 中景 / 特写 / 口述，各 4 秒。 */
    private fun demoClips(): List<ChapterClipInput> {
        val specs = listOf(
            ShotType.WIDE to "演示 · 街角环境全景",
            ShotType.TRANSITION to "演示 · 推门入座转场",
            ShotType.MEDIUM to "演示 · 桌面与座位中景",
            ShotType.CLOSE_UP to "演示 · 咖啡拉花特写",
            ShotType.TALKING to "演示 · 现场感受口述"
        )
        val notes = listOf("", "", "[演示数据] 桌面是暖色灯光，座位很安静。", "[演示数据] 咖啡拉花轮廓清楚", "[演示数据] 这杯拿铁18元，奶泡比较细，窗边光线很舒服。")
        return specs.mapIndexed { i, (type, slot) ->
            ChapterClipInput(
                clipId = (i + 1).toLong(),
                orderIndex = i,
                shotType = type,
                slotTitle = slot,
                startMs = i * 4000L,
                endMs = (i + 1) * 4000L,
                voiceNote = notes[i],
                verifiedFactValues = if (i == 4) listOf("18元") else emptyList()
            )
        }
    }

    private fun uniformClips(count: Int, durationMs: Long, type: ShotType = ShotType.MEDIUM): List<ChapterClipInput> =
        (0 until count).map {
            ChapterClipInput(
                clipId = (it + 1).toLong(),
                orderIndex = it,
                shotType = type,
                startMs = it * durationMs,
                endMs = (it + 1) * durationMs
            )
        }

    @Test
    fun demoTimelineSplitsIntoThreeChaptersAtShotBoundaries() {
        val plan = ChapterPlannerEngine.plan(demoClips(), NarrativeStyle.GUIDE, isDemoData = true)
        assertEquals(3, plan.chapters.size)
        assertEquals(ChapterPlannerEngine.ENGINE_LABEL, plan.engineLabel)
        assertFalse(plan.isCloudRefined)
        // 边界落在转场镜头与口述镜头的起点
        assertEquals(0L, plan.chapters[0].startMs)
        assertEquals(4000L, plan.chapters[0].endMs)
        assertEquals(16000L, plan.chapters[1].endMs)
        assertEquals(20000L, plan.chapters[2].endMs)
        // 首尾相接、无重叠
        plan.chapters.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
        // 片段归属
        assertEquals(listOf(1L), plan.chapters[0].clipIds)
        assertEquals(listOf(2L, 3L, 4L), plan.chapters[1].clipIds)
        assertEquals(listOf(5L), plan.chapters[2].clipIds)
        // 标题来自槽位标题与口述原话，不编造
        assertEquals("初到：演示 · 街角环境全景", plan.chapters[0].title)
        assertEquals("必看细节：演示 · 咖啡拉花特写", plan.chapters[1].title)
        assertEquals("真实体验：这杯拿铁18元", plan.chapters[2].title)
        // 来源与切分依据标注
        plan.chapters.forEach { assertEquals(ChapterSource.EDGE_RULE, it.source) }
        assertTrue(plan.chapters[0].reason.contains("开场"))
        assertTrue(plan.chapters[1].reason.contains("转场镜头"))
        assertTrue(plan.chapters[2].reason.contains("现场口述开始"))
        assertTrue(plan.chapters[2].reason.contains("已核对事实：18元"))
        assertTrue(plan.summaryNote.contains("3 章"))
        assertTrue(plan.summaryNote.contains("未上传任何数据"))
        assertTrue(plan.summaryNote.contains("演示数据"))
    }

    @Test
    fun desiredChapterCountFollowsDurationAndClipCountWithinThreeToSix() {
        assertEquals(3, ChapterPlannerEngine.desiredChapterCount(20_000L, 5))
        assertEquals(3, ChapterPlannerEngine.desiredChapterCount(10_000L, 1))
        assertEquals(4, ChapterPlannerEngine.desiredChapterCount(70_000L, 10))
        assertEquals(4, ChapterPlannerEngine.desiredChapterCount(30_000L, 10))
        assertEquals(5, ChapterPlannerEngine.desiredChapterCount(120_000L, 12))
        assertEquals(6, ChapterPlannerEngine.desiredChapterCount(200_000L, 20))
        assertEquals(6, ChapterPlannerEngine.desiredChapterCount(400_000L, 100))
    }

    @Test
    fun minChapterDurationKeepsThreeChaptersPossibleOnShortTimelines() {
        assertEquals(2_500L, ChapterPlannerEngine.minChapterDurationMs(20_000L))
        assertEquals(4_000L, ChapterPlannerEngine.minChapterDurationMs(60_000L))
        assertEquals(1_000L, ChapterPlannerEngine.minChapterDurationMs(3_000L))
        assertTrue(ChapterPlannerEngine.minChapterDurationMs(2_000L) <= 666L)
    }

    @Test
    fun singleClipIsSplitByTimeIntoOpeningMiddleEnding() {
        val clips = listOf(
            ChapterClipInput(
                clipId = 9L, orderIndex = 0, shotType = ShotType.WIDE, slotTitle = "街角全景",
                startMs = 0L, endMs = 12_000L, voiceNote = "今天来逛逛这条街，人不多。"
            )
        )
        val plan = ChapterPlannerEngine.plan(clips)
        assertEquals(3, plan.chapters.size)
        assertEquals(listOf(0L, 4000L, 8000L), plan.chapters.map { it.startMs })
        assertEquals(12_000L, plan.chapters.last().endMs)
        assertTrue(plan.chapters[0].title.startsWith("开场："))
        assertTrue(plan.chapters[1].title.startsWith("中段："))
        assertTrue(plan.chapters[2].title.startsWith("收尾："))
        // 口述原话作为标题素材（首个分句），且三段仍引用同一段片段
        assertTrue(plan.chapters[0].title.contains("今天来逛逛这条街"))
        plan.chapters.forEach { assertEquals(listOf(9L), it.clipIds) }
        assertTrue(plan.summaryNote.contains("按时间等分"))
    }

    @Test
    fun twoClipsStillProduceThreeChaptersSpanningClipBoundaries() {
        val clips = uniformClips(2, 5_000L, ShotType.CLOSE_UP).mapIndexed { i, c -> c.copy(slotTitle = "细节$i") }
        val plan = ChapterPlannerEngine.plan(clips)
        assertEquals(3, plan.chapters.size)
        assertEquals(listOf(0L, 3333L, 6666L), plan.chapters.map { it.startMs })
        assertEquals(10_000L, plan.chapters.last().endMs)
        // 中间章节横跨两段片段
        assertEquals(listOf(1L, 2L), plan.chapters[1].clipIds)
    }

    @Test
    fun manyClipsStayWithinSixChaptersAndRespectMinimumDuration() {
        val clips = uniformClips(12, 3_000L).mapIndexed { i, c ->
            c.copy(shotType = if (i % 4 == 0) ShotType.WIDE else c.shotType)
        }
        val plan = ChapterPlannerEngine.plan(clips)
        assertTrue(plan.chapters.size in ChapterPlannerEngine.MIN_CHAPTERS..ChapterPlannerEngine.MAX_CHAPTERS)
        assertEquals(4, plan.chapters.size)
        val minMs = ChapterPlannerEngine.minChapterDurationMs(36_000L)
        plan.chapters.forEach { assertTrue(it.durationMs >= minMs) }
        assertEquals(0L, plan.chapters.first().startMs)
        assertEquals(36_000L, plan.chapters.last().endMs)
        plan.chapters.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
        // 边界优先落在远景建立镜头
        assertTrue(plan.chapters.drop(1).any { it.startMs == 12_000L })
    }

    @Test
    fun emptyInputYieldsEmptyPlanWithoutThrowing() {
        val plan = ChapterPlannerEngine.plan(emptyList())
        assertTrue(plan.chapters.isEmpty())
        assertTrue(plan.summaryNote.contains("没有启用的片段"))
    }

    @Test
    fun titlesFallBackToShotLabelWhenNoSlotVoiceSubtitleOrFact() {
        val clips = uniformClips(3, 4_000L, ShotType.CLOSE_UP)
        val plan = ChapterPlannerEngine.plan(clips)
        plan.chapters.forEach { ch ->
            assertTrue(ch.title, ch.title.startsWith("必看细节："))
            assertTrue(ch.title, ch.title.endsWith("特写"))
        }
    }

    @Test
    fun narrativeStyleChangesToneButStaysGrounded() {
        val clips = demoClips()
        val diary = ChapterPlannerEngine.plan(clips, NarrativeStyle.DIARY)
        val humor = ChapterPlannerEngine.plan(clips, NarrativeStyle.HUMOR)
        assertEquals("初见：演示 · 街角环境全景", diary.chapters[0].title)
        assertEquals("细看：演示 · 咖啡拉花特写", diary.chapters[1].title)
        assertEquals("心里话：这杯拿铁18元", diary.chapters[2].title)
        assertEquals("先看全貌：演示 · 街角环境全景", humor.chapters[0].title)
        assertEquals("放大看：演示 · 咖啡拉花特写", humor.chapters[1].title)
        assertEquals("现场吐槽：这杯拿铁18元", humor.chapters[2].title)
        // 边界不受风格影响
        assertEquals(diary.chapters.map { it.startMs }, humor.chapters.map { it.startMs })
    }

    @Test
    fun leadClauseTakesFirstSentenceAndStripsDemoMarker() {
        assertEquals("这杯拿铁18元", ChapterPlannerEngine.leadClause("这杯拿铁18元，奶泡比较细。"))
        assertEquals("桌面是暖色灯光", ChapterPlannerEngine.leadClause("[演示数据] 桌面是暖色灯光，座位很安静。"))
        assertEquals("A quick note", ChapterPlannerEngine.leadClause("A quick note. More here."))
        assertEquals("", ChapterPlannerEngine.leadClause("   "))
        assertEquals(12, ChapterPlannerEngine.leadClause("一二三四五六七八九十十一十二十三十四").length)
    }

    @Test
    fun clampTitleTruncatesWithEllipsis() {
        val long = "初到：" + "很".repeat(40)
        val clamped = ChapterPlannerEngine.clampTitle(long)
        assertEquals(ChapterPlannerEngine.MAX_TITLE_LENGTH, clamped.length)
        assertTrue(clamped.endsWith("…"))
        assertEquals("  多 空白  ".let { ChapterPlannerEngine.clampTitle(it) }, "多 空白")
    }

    @Test
    fun boundaryScorePrefersEstablishingShotsOverPlainMediumShots() {
        val clips = uniformClips(4, 4_000L).toMutableList()
        clips[1] = clips[1].copy(shotType = ShotType.WIDE)
        clips[2] = clips[2].copy(shotType = ShotType.MEDIUM)
        val wide = ChapterPlannerEngine.boundaryScore(clips, 1, 16_000L, 3)
        val medium = ChapterPlannerEngine.boundaryScore(clips, 2, 16_000L, 3)
        assertTrue(wide > medium)
        assertEquals(0f, ChapterPlannerEngine.boundaryScore(clips, 0, 16_000L, 3), 0f)
    }

    @Test
    fun timeBoundariesTopUpWhenClipBoundariesAreTooClose() {
        // 中间三段极短（0.3s），片段起点边界无法满足最短章节时长 → 用等分时间点补足
        val clips = listOf(
            ChapterClipInput(1L, 0, ShotType.WIDE, startMs = 0L, endMs = 10_000L),
            ChapterClipInput(2L, 1, ShotType.MEDIUM, startMs = 10_000L, endMs = 10_300L),
            ChapterClipInput(3L, 2, ShotType.CLOSE_UP, startMs = 10_300L, endMs = 10_600L),
            ChapterClipInput(4L, 3, ShotType.TALKING, startMs = 10_600L, endMs = 20_000L, voiceNote = "好喝")
        )
        val plan = ChapterPlannerEngine.plan(clips)
        assertEquals(3, plan.chapters.size)
        plan.chapters.forEach { assertTrue(it.durationMs >= ChapterPlannerEngine.minChapterDurationMs(20_000L)) }
        assertEquals(20_000L, plan.chapters.last().endMs)
    }

    @Test
    fun representativeClipPrefersNarratedTalkingThenCloseUp() {
        val clips = demoClips().subList(0, 4) // 无口述
        assertEquals(ShotType.CLOSE_UP, ChapterPlannerEngine.dominantShotType(clips))
        assertEquals(ShotType.TALKING, ChapterPlannerEngine.dominantShotType(demoClips()))
        assertNull(ChapterPlannerEngine.representativeClip(emptyList()))
        assertNotNull(ChapterPlannerEditorProbe.representative(demoClips()))
    }

    /** 仅用于覆盖 representativeClip 的非空返回（保持断言可读）。 */
    private object ChapterPlannerEditorProbe {
        fun representative(clips: List<ChapterClipInput>) = ChapterPlannerEngine.representativeClip(clips)
    }

    @Test
    fun editorHelpersAreConsistentWithEngineOutput() {
        val plan = ChapterPlannerEngine.plan(demoClips())
        val normalized = ChapterEditor.normalize(plan.chapters, 20_000L)
        assertEquals(plan.chapters, normalized)
        assertFalse(ChapterEditor.isStale(normalized, setOf(1L, 2L, 3L, 4L, 5L)))
    }

    @Test
    fun demoSeedShipsWithEdgeRuleChaptersMarkedAsDemo() {
        val seed = com.cuelens.app.cloud.DemoProjectFactory.buildSeed(42L, now = 1_700_000_000_000L)
        val decoded = com.cuelens.app.edge.ChapterCodec.decode(seed.project.chaptersJson)
        assertEquals(3, decoded.chapters.size)
        assertTrue(decoded.chapters.all { it.source == ChapterSource.EDGE_RULE })
        assertFalse(decoded.isCloudRefined)
        assertEquals(com.cuelens.app.edge.ChapterPlannerEngine.ENGINE_LABEL, decoded.engineLabel)
        // 边界与单独运行引擎的结果一致；片段 id 为演示工程的临时序号，安装后由时间线重算
        assertEquals(listOf(0L, 4000L, 16_000L), decoded.chapters.map { it.startMs })
        assertEquals(20_000L, decoded.chapters.last().endMs)
        assertTrue(decoded.chapters.any { it.reason.contains("已核对事实：${com.cuelens.app.cloud.DemoProjectFactory.SCOPED_FACT_VALUE}") })
    }
}
