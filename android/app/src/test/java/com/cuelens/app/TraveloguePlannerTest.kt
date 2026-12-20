package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.travelogue.TravelogueEngineInfo
import com.cuelens.app.travelogue.TraveloguePlanner
import com.cuelens.app.travelogue.TravelogueTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TraveloguePlannerTest {

    private fun project(
        id: Long = 1L,
        title: String = "城市漫游",
        chaptersJson: String = "",
        isDemo: Boolean = false
    ) = ProjectEntity(
        id = id,
        title = title,
        templateName = "城市旅行",
        userIntent = "记录街角探店",
        chaptersJson = chaptersJson,
        isDemoData = isDemo
    )

    private fun clip(
        id: Long,
        order: Int,
        durationMs: Long = 4000L,
        voiceNote: String = "",
        locationHint: String = "",
        included: Boolean = true,
        sourceType: String = "CAMERA_VIDEO"
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "clip_$id.mp4",
        durationMs = durationMs,
        trimStartMs = 0L,
        trimEndMs = durationMs,
        shotType = "WIDE",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "EdgeCV",
        voiceNote = voiceNote,
        locationHint = locationHint,
        timelineOrder = order,
        includeInEdit = included,
        mediaSourceType = sourceType
    )

    private fun fact(
        id: Long,
        value: String,
        verified: Boolean,
        state: FactConflictState = FactConflictState.NONE,
        category: FactCategory = FactCategory.PLACE,
        sourceClipId: Long? = null
    ) = FactCheckEntity(
        id = id,
        projectId = 1L,
        category = category.name,
        label = category.label,
        valueText = value,
        verified = verified,
        sourceClipId = sourceClipId,
        conflictState = state.name
    )

    @Test
    fun `empty clips returns empty plan with clear message`() {
        val plan = TraveloguePlanner.buildPlan(project(), emptyList(), emptyList())
        assertTrue(plan.stops.isEmpty())
        assertTrue(plan.summaryNote.contains("没有可用主素材"))
    }

    @Test
    fun `existing interstitial clips are excluded from planning`() {
        val clips = listOf(
            clip(1L, 0, sourceType = TravelogueEngineInfo.MEDIA_SOURCE_TYPE),
            clip(2L, 1, sourceType = TravelogueEngineInfo.MEDIA_SOURCE_TYPE)
        )
        val plan = TraveloguePlanner.buildPlan(project(), clips, emptyList())
        assertTrue(plan.stops.isEmpty())
    }

    @Test
    fun `chapters drive route stops in order`() {
        val chapters = listOf(
            StoryChapter("c1", "咖啡开场", 0L, 4000L, listOf(10L), ChapterSource.EDGE_RULE),
            StoryChapter("c2", "旧书店", 4000L, 8000L, listOf(20L), ChapterSource.EDGE_RULE),
            StoryChapter("c3", "江边落日", 8000L, 12000L, listOf(30L), ChapterSource.EDGE_RULE)
        )
        val proj = project(chaptersJson = ChapterCodec.encode(chapters))
        val clips = listOf(
            clip(10L, 0, voiceNote = "拿铁香气很舒服"),
            clip(20L, 1, voiceNote = "二楼窗边超安静"),
            clip(30L, 2, voiceNote = "风吹过来很治愈")
        )
        val plan = TraveloguePlanner.buildPlan(proj, clips, emptyList(), TravelogueTheme.COMIC_TRAVEL)
        assertEquals(3, plan.stops.size)
        assertEquals("咖啡开场", plan.stops[0].chapterTitle)
        assertEquals("旧书店", plan.stops[1].chapterTitle)
        assertEquals("江边落日", plan.stops[2].chapterTitle)
        assertEquals("拿铁香气很舒服", plan.stops[0].quoteSnippet)
        assertEquals(TravelogueTheme.COMIC_TRAVEL, plan.theme)
    }

    @Test
    fun `without chapters planner distributes up to max stops`() {
        val clips = (1L..6L).map { clip(it, (it - 1).toInt(), locationHint = "站点$it") }
        val plan = TraveloguePlanner.buildPlan(project(), clips, emptyList())
        assertTrue(plan.stops.size in 2..TravelogueEngineInfo.MAX_STOPS)
        assertTrue(plan.summaryNote.contains("尚未生成章节"))
    }

    @Test
    fun `unverified and pending conflict place facts are strictly ignored`() {
        val clips = listOf(clip(1L, 0, locationHint = "街头咖啡"))
        val facts = listOf(
            fact(1L, "未核对店名", verified = false),
            fact(2L, "冲突待裁决店名", verified = true, state = FactConflictState.PENDING),
            fact(3L, "无法判断店名", verified = true, state = FactConflictState.UNDETERMINED),
            fact(4L, "28元", verified = true, category = FactCategory.PRICE, sourceClipId = 1L)
        )
        val plan = TraveloguePlanner.buildPlan(project(), clips, facts)
        assertEquals(1, plan.stops.size)
        assertEquals("街头咖啡", plan.stops[0].placeLabel)
        assertFalse(plan.stops[0].verifiedFactUsed)
    }

    @Test
    fun `effectively verified place fact is adopted`() {
        val clips = listOf(clip(1L, 0, locationHint = "原始备注"))
        val facts = listOf(
            fact(1L, "街角青柠咖啡", verified = true, state = FactConflictState.CONSISTENT, sourceClipId = 1L)
        )
        val plan = TraveloguePlanner.buildPlan(project(), clips, facts)
        assertEquals("街角青柠咖啡", plan.stops[0].placeLabel)
        assertTrue(plan.stops[0].verifiedFactUsed)
        assertTrue(plan.summaryNote.contains("引用已核对地点 1 处"))
    }

    @Test
    fun `adjudicated adopted voice fact is treated as verified`() {
        val clips = listOf(clip(1L, 0, locationHint = "原始备注"))
        val facts = listOf(
            fact(1L, "旧书店二楼", verified = true, state = FactConflictState.ADOPTED_VOICE, sourceClipId = 1L)
        )
        val plan = TraveloguePlanner.buildPlan(project(), clips, facts)
        assertEquals("旧书店二楼", plan.stops[0].placeLabel)
        assertTrue(plan.stops[0].verifiedFactUsed)
    }

    @Test
    fun `custom editable title overrides display title and unknown theme falls back`() {
        val clips = listOf(clip(1L, 0, locationHint = "默认地点"))
        val plan = TraveloguePlanner.buildPlan(project(), clips, emptyList())
        val edited = plan.stops[0].copy(customEditableTitle = "午后咖啡角")
        assertEquals("午后咖啡角", edited.displayTitle)
        assertEquals("默认地点", edited.copy(customEditableTitle = "   ").displayTitle)
        assertEquals(TravelogueTheme.WATERCOLOR_JOURNAL, TravelogueTheme.fromNameSafe("UNKNOWN"))
    }

    @Test
    fun `empty voice note produces empty quote without fabrication`() {
        val clips = listOf(clip(1L, 0, voiceNote = "   "))
        val plan = TraveloguePlanner.buildPlan(project(), clips, emptyList())
        assertEquals("", plan.stops[0].quoteSnippet)
    }

    @Test
    fun `long voice note is trimmed cleanly with ellipsis`() {
        val longText = "这家店真的太好拍了而且二楼靠窗位采光非常棒推荐下午三点来"
        val clips = listOf(clip(1L, 0, voiceNote = longText))
        val plan = TraveloguePlanner.buildPlan(project(), clips, emptyList())
        assertTrue(plan.stops[0].quoteSnippet.length <= TravelogueEngineInfo.MAX_QUOTE_CHARS)
        assertTrue(plan.stops[0].quoteSnippet.endsWith("…"))
    }

    @Test
    fun `demo project flag propagates honestly`() {
        val plan = TraveloguePlanner.buildPlan(project(isDemo = true), listOf(clip(1L, 0)), emptyList())
        assertTrue(plan.isDemoData)
        assertTrue(plan.summaryNote.contains("演示数据已显式标注"))
    }

    @Test
    fun `duration is clamped to valid range`() {
        val shortPlan = TraveloguePlanner.buildPlan(project(), listOf(clip(1L, 0)), emptyList(), interstitialDurationMs = 200L)
        val longPlan = TraveloguePlanner.buildPlan(project(), listOf(clip(1L, 0)), emptyList(), interstitialDurationMs = 99999L)
        assertEquals(TravelogueEngineInfo.MIN_DURATION_MS, shortPlan.interstitialDurationMs)
        assertEquals(TravelogueEngineInfo.MAX_DURATION_MS, longPlan.interstitialDurationMs)
    }

    @Test
    fun `animation curve is bounded and monotonically advances trail`() {
        val frames = TraveloguePlanner.KEYFRAME_PROGRESSES.map { TraveloguePlanner.computeAnimFrame(it) }
        assertEquals(8, frames.size)
        assertEquals(0f, frames.first().trailFraction, 0.001f)
        assertEquals(1f, frames.last().trailFraction, 0.001f)
        for (i in 1 until frames.size) {
            assertTrue(frames[i].trailFraction >= frames[i - 1].trailFraction)
            assertTrue(frames[i].stampAlpha >= frames[i - 1].stampAlpha)
        }
        assertTrue(frames.last().pinScale in 0.99f..1.05f)
    }

    @Test
    fun `insertion orders place interstitials before target clips and remove old ones`() {
        val existing = listOf(
            clip(100L, 0, sourceType = TravelogueEngineInfo.MEDIA_SOURCE_TYPE),
            clip(1L, 1),
            clip(2L, 2),
            clip(3L, 3)
        )
        val plan = TraveloguePlanner.buildPlan(project(), existing, emptyList())
        val insertion = TraveloguePlanner.computeInsertionOrders(existing, plan.stops)
        assertEquals(listOf(100L), insertion.obsoleteInterstitialIds)
        assertEquals(true, insertion.orderedSlots.first().first)
        assertEquals(0L, insertion.orderedSlots.first().second)
        assertEquals(false to 1L, insertion.orderedSlots[1])
    }

    @Test
    fun `single stop insertion handles unreferenced target clip gracefully`() {
        val existing = listOf(clip(1L, 0))
        val plan = TraveloguePlanner.buildPlan(project(), existing, emptyList())
        val detached = plan.stops.map { it.copy(targetClipId = 999L) }
        val insertion = TraveloguePlanner.computeInsertionOrders(existing, detached)
        assertEquals(listOf(false to 1L, true to 0L), insertion.orderedSlots)
    }

    @Test
    fun `transparency builder recognizes travelogue reason prefix and honest label`() {
        val matched = AiTransparencyBuilder.REASON_PREFIX_SOURCES.firstOrNull {
            it.first == TravelogueEngineInfo.REASON_PREFIX
        }
        assertTrue(matched != null)
        assertTrue(matched!!.second.contains("非生成式模型"))
        assertTrue(TravelogueEngineInfo.ENGINE_LABEL.contains("非生成式模型"))
    }
}
