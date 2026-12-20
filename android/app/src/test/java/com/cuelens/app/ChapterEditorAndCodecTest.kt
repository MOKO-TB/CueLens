package com.cuelens.app

import com.cuelens.app.cloud.ChapterTitleClient
import com.cuelens.app.cloud.OtioProjectExporter
import com.cuelens.app.cloud.PublishPackGenerator
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.ChapterDecodeResult
import com.cuelens.app.edge.ChapterEditor
import com.cuelens.app.model.ChapterClipInput
import com.cuelens.app.model.ChapterPlan
import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.PublishCopyPack
import com.cuelens.app.model.PublishPlatform
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryChapter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 章节编辑（重命名 / 合并 / 拆分 / 调边界 / 规范化）、编解码、云端解析与输出接入的 JVM 单测。 */
class ChapterEditorAndCodecTest {

    private fun chapters(): List<StoryChapter> = listOf(
        StoryChapter("ch_1_0_4000", "开场", 0L, 4000L, listOf(1L), ChapterSource.EDGE_RULE, "开场"),
        StoryChapter("ch_2_4000_12000", "中段", 4000L, 12_000L, listOf(2L, 3L), ChapterSource.EDGE_RULE, "转场"),
        StoryChapter("ch_3_12000_20000", "收尾", 12_000L, 20_000L, listOf(4L), ChapterSource.CLOUD_REFINED, "云端优化标题（m）· 边界由端侧规则决定")
    )

    // ---------------- 编辑操作 ----------------

    @Test
    fun renameMarksManualAndRejectsBlank() {
        val renamed = ChapterEditor.rename(chapters(), "ch_2_4000_12000", "  推门入座  ")
        assertEquals("推门入座", renamed[1].title)
        assertEquals(ChapterSource.MANUAL, renamed[1].source)
        assertEquals("手动重命名", renamed[1].reason)
        assertEquals(ChapterSource.EDGE_RULE, renamed[0].source)
        assertEquals(chapters(), ChapterEditor.rename(chapters(), "ch_2_4000_12000", "   "))
    }

    @Test
    fun mergeWithNextUnionsRangeAndClipsAndKeepsEarlierTitle() {
        val merged = ChapterEditor.merge(chapters(), "ch_2_4000_12000", withNext = true)
        assertEquals(2, merged.size)
        val m = merged[1]
        assertEquals(4000L, m.startMs)
        assertEquals(20_000L, m.endMs)
        assertEquals(listOf(2L, 3L, 4L), m.clipIds)
        assertEquals("中段", m.title)
        assertEquals(ChapterSource.MANUAL, m.source)
        assertTrue(m.reason.contains("手动合并"))
        // 首章没有上一章、末章没有下一章 → 原样返回
        assertEquals(chapters(), ChapterEditor.merge(chapters(), "ch_1_0_4000", withNext = false))
        assertEquals(chapters(), ChapterEditor.merge(chapters(), "ch_3_12000_20000", withNext = true))
        // 与上一章合并时保留上一章标题
        val withPrev = ChapterEditor.merge(chapters(), "ch_2_4000_12000", withNext = false)
        assertEquals("开场", withPrev[0].title)
        assertEquals(0L, withPrev[0].startMs)
        assertEquals(12_000L, withPrev[0].endMs)
    }

    @Test
    fun splitInsertsBoundaryAndKeepsClipsOnBothHalves() {
        val split = ChapterEditor.split(chapters(), "ch_2_4000_12000", 8_000L)
        assertEquals(4, split.size)
        assertEquals(4000L, split[1].startMs)
        assertEquals(8_000L, split[1].endMs)
        assertEquals(8_000L, split[2].startMs)
        assertEquals(12_000L, split[2].endMs)
        assertEquals(listOf(2L, 3L), split[1].clipIds)
        assertEquals(listOf(2L, 3L), split[2].clipIds)
        assertTrue(split[1].source == ChapterSource.MANUAL && split[2].source == ChapterSource.MANUAL)
        assertTrue(split[1].id != split[2].id)
        // 距两端不足 MIN_CHAPTER_MS → 不拆分
        val tooClose = 4000L + ChapterEditor.MIN_CHAPTER_MS - 100L
        assertEquals(chapters(), ChapterEditor.split(chapters(), "ch_2_4000_12000", tooClose))
    }

    @Test
    fun adjustBoundarySlidesNeighboursAndKeepsPartition() {
        val adjusted = ChapterEditor.adjustBoundary(chapters(), "ch_2_4000_12000", 5_000L, 14_000L, 20_000L)
        assertEquals(3, adjusted.size)
        assertEquals(5_000L, adjusted[1].startMs)
        assertEquals(14_000L, adjusted[1].endMs)
        // 相邻章节同步衔接
        assertEquals(5_000L, adjusted[0].endMs)
        assertEquals(14_000L, adjusted[2].startMs)
        assertEquals(0L, adjusted[0].startMs)
        assertEquals(20_000L, adjusted[2].endMs)
        assertTrue(adjusted.all { it.source == ChapterSource.MANUAL })
        // 夹取：不能越过上一章起点 + MIN，也不能让下一章短于 MIN
        val clamped = ChapterEditor.adjustBoundary(chapters(), "ch_2_4000_12000", 100L, 19_900L, 20_000L)
        assertTrue(clamped[1].startMs >= ChapterEditor.MIN_CHAPTER_MS)
        assertTrue(clamped[2].durationMs >= ChapterEditor.MIN_CHAPTER_MS)
        // 无变化 → 原样返回
        assertEquals(chapters(), ChapterEditor.adjustBoundary(chapters(), "ch_2_4000_12000", 4000L, 12_000L, 20_000L))
    }

    @Test
    fun normalizeSortsClosesGapsAndAlignsEnds() {
        val messy = listOf(
            StoryChapter("b", "B", 5_000L, 9_000L),
            StoryChapter("a", "A", 0L, 4_000L),
            StoryChapter("c", "C", 12_000L, 30_000L),
            StoryChapter("z", "Z", 40_000L, 50_000L)
        )
        val normalized = ChapterEditor.normalize(messy, 20_000L)
        assertEquals(listOf("a", "b", "c"), normalized.map { it.id })
        assertEquals(0L, normalized[0].startMs)
        assertEquals(4_000L, normalized[1].startMs)
        assertEquals(9_000L, normalized[2].startMs)
        assertEquals(20_000L, normalized[2].endMs)
        assertTrue(ChapterEditor.normalize(messy, 0L).isEmpty())
    }

    @Test
    fun reassignClipsAndStaleDetection() {
        val clips = listOf(
            ChapterClipInput(1L, 0, ShotType.WIDE, startMs = 0L, endMs = 4_000L),
            ChapterClipInput(2L, 1, ShotType.MEDIUM, startMs = 4_000L, endMs = 12_000L)
        )
        val reassigned = ChapterEditor.reassignClips(chapters(), clips)
        assertEquals(listOf(1L), reassigned[0].clipIds)
        assertEquals(listOf(2L), reassigned[1].clipIds)
        assertEquals(emptyList<Long>(), reassigned[2].clipIds)
        assertTrue(ChapterEditor.isStale(chapters(), setOf(1L, 2L)))
        assertFalse(ChapterEditor.isStale(chapters(), setOf(1L, 2L, 3L, 4L)))
        assertFalse(ChapterEditor.isStale(emptyList(), emptySet()))
    }

    // ---------------- 编解码 ----------------

    @Test
    fun codecRoundTripsAndToleratesCorruptInput() {
        val json = ChapterCodec.encode(chapters(), "[端侧章节规则 v1]", isCloudRefined = true)
        val decoded = ChapterCodec.decode(json)
        assertEquals(chapters(), decoded.chapters)
        assertEquals("[端侧章节规则 v1]", decoded.engineLabel)
        assertTrue(decoded.isCloudRefined)
        assertTrue(decoded.updatedAtMs > 0L)
        assertEquals(ChapterDecodeResult.EMPTY, ChapterCodec.decode(""))
        assertEquals(ChapterDecodeResult.EMPTY, ChapterCodec.decode("not json"))
        assertEquals(ChapterDecodeResult.EMPTY, ChapterCodec.decode(null))
        // 单条非法跳过：缺起止 / 起止倒置 / 缺 id
        val root = JSONObject(json)
        val arr = root.getJSONArray("chapters")
        arr.put(JSONObject().put("id", "x").put("title", "bad").put("startMs", 5000).put("endMs", 1000))
        arr.put(JSONObject().put("id", "").put("title", "noid").put("startMs", 0).put("endMs", 1000))
        assertEquals(3, ChapterCodec.decode(root.toString()).chapters.size)
    }

    @Test
    fun timestampsAndExportTextCarryTitlesRangesAndSource() {
        assertEquals("00:00", ChapterCodec.formatTimestamp(0L))
        assertEquals("00:07", ChapterCodec.formatTimestamp(7_400L))
        assertEquals("01:05", ChapterCodec.formatTimestamp(65_000L))
        assertEquals("1:02:03", ChapterCodec.formatTimestamp(3_723_000L))
        assertEquals("01 00:00–00:04 开场", ChapterCodec.timestampLine(chapters()[0], 0))
        assertEquals("00:00–00:04 开场", ChapterCodec.timestampLine(chapters()[0]))
        val lines = ChapterCodec.timestampLines(chapters())
        assertEquals(3, lines.size)
        assertTrue(lines[2].endsWith("收尾"))
        val summary = ChapterCodec.sourceSummary(chapters(), "[端侧章节规则 v1]")
        assertTrue(summary.contains("[端侧章节规则 v1]"))
        assertTrue(summary.contains("端侧规则（离线） ×2"))
        assertTrue(summary.contains("云端优化标题"))
        assertEquals("无章节", ChapterCodec.sourceSummary(emptyList(), ""))
        val text = ChapterCodec.buildTimestampText("演示数据 · 街角咖啡小店", chapters(), "[端侧章节规则 v1]", isDemoData = true)
        assertTrue(text.contains("【CueLens 随拍场记 · 章节时间戳】"))
        assertTrue(text.contains("演示数据，非真实拍摄"))
        assertTrue(text.contains("01 00:00–00:04 开场"))
        assertTrue(text.contains("03 00:12–00:20 收尾"))
        assertTrue(text.contains("切分依据"))
        assertTrue(text.contains("不编造信息"))
    }

    // ---------------- 云端标题优化：解析与应用 ----------------

    @Test
    fun cloudTitleParsingRequiresMatchingCountAndNonBlankTitles() {
        val ok = ChapterTitleClient.parseTitlesResponse("""{"titles":["推门进店","拉花细节","18元的真实体验"]}""", 3)
        assertEquals(listOf("推门进店", "拉花细节", "18元的真实体验"), ok)
        assertNull(ChapterTitleClient.parseTitlesResponse("""{"titles":["只有一条"]}""", 3))
        assertNull(ChapterTitleClient.parseTitlesResponse("""{"titles":["a"," ","c"]}""", 3))
        assertNull(ChapterTitleClient.parseTitlesResponse("抱歉，我无法完成", 3))
        assertNull(ChapterTitleClient.parseTitlesResponse("""{"titles":[]}""", 0))
        // 容忍前后缀废话、序号与引号
        val noisy = ChapterTitleClient.parseTitlesResponse(
            "好的，结果如下：\n{\"titles\":[\"1. 推门进店\",\"“拉花细节”\",\"（3）18元的真实体验\"]} 以上。",
            3
        )
        assertEquals(listOf("推门进店", "拉花细节", "18元的真实体验"), noisy)
    }

    @Test
    fun applyCloudTitlesKeepsBoundariesAndLabelsSource() {
        val plan = ChapterPlan(chapters(), "[端侧章节规则 v1]", false, "端侧")
        val titles = listOf("街角一眼", "进门坐下", "真实价格")
        val refined = ChapterTitleClient.applyCloudTitles(plan, titles, "glm-4v-flash")
        assertEquals(plan.chapters.map { it.startMs }, refined.chapters.map { it.startMs })
        assertEquals(plan.chapters.map { it.endMs }, refined.chapters.map { it.endMs })
        assertEquals(titles, refined.chapters.map { it.title })
        assertTrue(refined.chapters.all { it.source == ChapterSource.CLOUD_REFINED })
        assertTrue(refined.isCloudRefined)
        assertTrue(refined.engineLabel.contains("glm-4v-flash"))
        assertTrue(refined.engineLabel.contains("[端侧章节规则 v1]"))
        // 数量不一致 → 原样返回
        assertEquals(plan, ChapterTitleClient.applyCloudTitles(plan, listOf("只有一条"), "m"))
    }

    @Test
    fun cloudPromptContainsOnlyTextFactsAndNoMedia() {
        val clips = listOf(
            ChapterClipInput(1L, 0, ShotType.WIDE, slotTitle = "街角全景", startMs = 0L, endMs = 4_000L, voiceNote = "今天来逛逛", verifiedFactValues = listOf("18元")),
            ChapterClipInput(2L, 1, ShotType.MEDIUM, startMs = 4_000L, endMs = 12_000L, subtitleText = "推门进店")
        )
        val prompt = ChapterTitleClient.buildUserPrompt(chapters().take(2), clips)
        assertTrue(prompt.contains("共 2 个章节"))
        assertTrue(prompt.contains("槽位：街角全景"))
        assertTrue(prompt.contains("口述：今天来逛逛"))
        assertTrue(prompt.contains("字幕：推门进店"))
        assertTrue(prompt.contains("已核对事实：18元"))
        assertFalse(prompt.contains(".mp4"))
        assertFalse(prompt.contains("base64"))
    }

    // ---------------- 输出接入：发布文案包 / OTIO ----------------

    @Test
    fun publishPackAppendsChapterTimestampsToBodyAndField() {
        val pack = PublishCopyPack(PublishPlatform.BILIBILI, listOf("标题"), "正文", listOf("#tag"), listOf("价格：18元"))
        val withChapters = PublishPackGenerator.withChapters(pack, chapters())
        assertEquals(pack, PublishPackGenerator.withChapters(pack, emptyList()))
        assertEquals(3, withChapters.chapterTimestamps.size)
        assertTrue(withChapters.body.startsWith("正文"))
        assertTrue(withChapters.body.contains("⏱ 章节："))
        assertTrue(withChapters.body.contains("01 00:00–00:04 开场"))
        assertTrue(withChapters.body.contains("03 00:12–00:20 收尾"))
        assertTrue(withChapters.chapterSourceLabel.contains("端侧规则（离线）"))
    }

    @Test
    fun otioExportWritesChapterMarkersAndMetadata() {
        val project = ProjectEntity(id = 1L, title = "周末探店", templateName = "FOOD_EXPLORE", userIntent = "记录")
        val clips = listOf(
            com.cuelens.app.data.ClipEntity(
                id = 1L, projectId = 1L, filePath = "/tmp/a.mp4", durationMs = 4_000L, shotType = "WIDE",
                sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "t"
            )
        )
        val withChapters = JSONObject(OtioProjectExporter.buildOtioJsonString(project, clips, emptyList(), emptyList(), chapters()))
        val markers = withChapters.getJSONArray("markers")
        assertEquals(3, markers.length())
        assertEquals("01 开场", markers.getJSONObject(0).getString("name"))
        assertEquals("GREEN", markers.getJSONObject(0).getString("color"))
        assertTrue(markers.getJSONObject(2).getJSONObject("metadata").getBoolean("cuelens_chapter"))
        val meta = withChapters.getJSONObject("metadata")
        assertEquals(3, meta.getInt("chapterCount"))
        assertEquals("收尾", meta.getJSONArray("chapters").getJSONObject(2).getString("title"))
        assertEquals(20_000L, meta.getJSONArray("chapters").getJSONObject(2).getLong("endMs"))
        // 不传章节时不写 markers（兼容既有调用）
        val plain = JSONObject(OtioProjectExporter.buildOtioJsonString(project, clips, emptyList(), emptyList()))
        assertFalse(plain.has("markers"))
        assertEquals(0, plain.getJSONObject("metadata").getInt("chapterCount"))
        // 章节仅元数据：不改变视频轨 children 数量
        val tracks = withChapters.getJSONObject("tracks").getJSONArray("children")
        assertEquals(1, tracks.length())
        assertEquals(1, tracks.getJSONObject(0).getJSONArray("children").length())
    }
}
