package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import com.cuelens.app.edge.semantic.SemanticEmbeddingCache
import com.cuelens.app.edge.semantic.SemanticEngineBackend
import com.cuelens.app.edge.semantic.SemanticEngineInfo
import com.cuelens.app.edge.semantic.SemanticImageInput
import com.cuelens.app.edge.semantic.SemanticRetrievalService
import com.cuelens.app.highlight.SoundEventSource
import com.cuelens.app.highlight.SoundEventType
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.highlight.SoundHighlightEvent
import com.cuelens.app.highlight.ClipSoundHighlightState
import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.search.LegacyVisualQueryScorer
import com.cuelens.app.search.MobileClipVisualQueryScorer
import com.cuelens.app.search.NaturalQueryParser
import com.cuelens.app.search.SearchModality
import com.cuelens.app.search.SearchTimeConstraint
import com.cuelens.app.search.UnifiedSearchEngine
import com.cuelens.app.search.UnifiedSearchHit
import com.cuelens.app.search.UnifiedSearchIndex
import com.cuelens.app.search.VisualQueryScorer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 多模态统一素材检索（自然语言定位片段）JVM 单测：
 * 查询解析（事件词 / 景别词 / 事实类别 / 口播 / 章节 / 时间范围）、
 * 统一索引（视觉 / 字幕时间戳 / 口述 / 声音高光 / 事实 / 章节）、
 * 跨模态打分与可解释依据、时间约束、MobileCLIP 可插拔与离线回退、
 * 定位窗口 / 素材引用文本。全部纯 Kotlin 规则，不依赖 Android 运行时。
 */
class UnifiedSearchTest {

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun clip(
        id: Long,
        durationMs: Long = 10_000L,
        shotType: ShotType = ShotType.MEDIUM,
        tags: String = "",
        embedding: String = "",
        voiceNote: String = "",
        subtitleDraft: String = "",
        locationHint: String = "",
        highlightsJson: String = "",
        timelineOrder: Int = 0,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1f
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/sdcard/c$id.mp4",
        durationMs = durationMs,
        shotType = shotType.name,
        sharpnessScore = 70,
        exposureScore = 70,
        stabilityScore = 70,
        engineTag = "test",
        voiceNote = voiceNote,
        subtitleDraft = subtitleDraft,
        locationHint = locationHint,
        visualTags = tags,
        visualEmbedding = embedding,
        audioHighlightsJson = highlightsJson,
        timelineOrder = timelineOrder,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed
    )

    private fun laughterJson(startMs: Long, endMs: Long, confidence: Float = 0.86f): String =
        SoundHighlightCodec.encode(
            ClipSoundHighlightState(
                events = listOf(
                    SoundHighlightEvent(
                        id = "e-$startMs",
                        type = SoundEventType.LAUGHTER,
                        startMs = startMs,
                        endMs = endMs,
                        confidence = confidence,
                        source = SoundEventSource.AUTO,
                        tags = listOf("周期笑腔"),
                        evidence = "3–9Hz 能量脉冲 + 谐波自相关"
                    )
                ),
                engineLabel = "test",
                isAnalyzed = true
            )
        )

    private fun cue(clipId: Long, startMs: Long, endMs: Long, text: String): SubtitleCueEntity =
        SubtitleCueEntity(projectId = 1L, clipId = clipId, startMs = startMs, endMs = endMs, textZh = text)

    private fun fact(
        category: FactCategory,
        label: String,
        value: String,
        verified: Boolean,
        sourceClipId: Long?
    ): FactCheckEntity = FactCheckEntity(
        projectId = 1L,
        category = category.name,
        label = label,
        valueText = value,
        verified = verified,
        sourceClipId = sourceClipId
    )

    // ------------------------------------------------------------------
    // 查询解析
    // ------------------------------------------------------------------

    @Test
    fun `parse laughter intent without residual keywords`() {
        val q = NaturalQueryParser.parse("找大家笑的时候")
        assertTrue(SoundEventType.LAUGHTER in q.soundTypes)
        assertTrue(q.keywords.isEmpty())
        assertTrue(q.hasStructuredIntent)
    }

    @Test
    fun `parse multiple sound event words`() {
        val q = NaturalQueryParser.parse("找掌声和欢呼")
        assertTrue(SoundEventType.APPLAUSE in q.soundTypes)
        assertTrue(SoundEventType.CHEER in q.soundTypes)
    }

    @Test
    fun `parse closeup shot and dish keyword`() {
        val q = NaturalQueryParser.parse("找那道菜特写")
        assertTrue(ShotType.CLOSE_UP in q.shotTypes)
        assertTrue("菜" in q.keywords)
    }

    @Test
    fun `parse price speech intent`() {
        val q = NaturalQueryParser.parse("找说到价格那句")
        assertTrue(FactCategory.PRICE in q.factCategories)
        assertTrue(q.speechIntent)
    }

    @Test
    fun `parse place fact intent`() {
        val q = NaturalQueryParser.parse("找店名/地点")
        assertTrue(FactCategory.PLACE in q.factCategories)
    }

    @Test
    fun `parse climax chapter intent`() {
        val q = NaturalQueryParser.parse("找高潮章节")
        assertTrue(q.chapterIntent)
        assertTrue(q.climaxIntent)
    }

    @Test
    fun `gaoxiao is not laughter`() {
        val q = NaturalQueryParser.parse("找搞笑片段")
        assertFalse(SoundEventType.LAUGHTER in q.soundTypes)
    }

    @Test
    fun `ambience shift does not trigger wide shot`() {
        val q = NaturalQueryParser.parse("找环境突变")
        assertTrue(SoundEventType.AMBIENCE_SHIFT in q.soundTypes)
        assertFalse(ShotType.WIDE in q.shotTypes)
    }

    @Test
    fun `parse time ranges`() {
        assertEquals(SearchTimeConstraint.FromStart(30_000L), NaturalQueryParser.parse("找前30秒的笑声").timeConstraint)
        assertEquals(SearchTimeConstraint.FromEnd(10_000L), NaturalQueryParser.parse("最后10秒").timeConstraint)
        assertEquals(SearchTimeConstraint.Window(10_000L, 30_000L), NaturalQueryParser.parse("00:10到00:30").timeConstraint)
        assertEquals(SearchTimeConstraint.Window(60_000L, 120_000L), NaturalQueryParser.parse("第2分钟").timeConstraint)
        assertEquals(SearchTimeConstraint.FromStart(10_000L), NaturalQueryParser.parse("开头的画面").timeConstraint)
        assertEquals(SearchTimeConstraint.None, NaturalQueryParser.parse("找咖啡").timeConstraint)
    }

    @Test
    fun `keyword ngram fallback matches tag`() {
        assertEquals("夜景", NaturalQueryParser.firstKeywordIn("夜景霓虹", listOf("夜景航拍")))
        assertNull(NaturalQueryParser.firstKeywordIn("暖调美食", listOf("夜景航拍")))
        assertEquals("咖啡", NaturalQueryParser.firstKeywordIn("这家咖啡店不错", listOf("咖啡")))
    }

    @Test
    fun `blank query parses to blank`() {
        assertTrue(NaturalQueryParser.parse("   ").isBlank)
    }

    // ------------------------------------------------------------------
    // 声音高光模态
    // ------------------------------------------------------------------

    @Test
    fun `laughter query returns sound hit with timecode and evidence`() {
        val c = clip(1, highlightsJson = laughterJson(3000L, 5000L))
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList()))
            .search("找大家笑的时候")
        val hit = result.hits.first()
        assertEquals(SearchModality.SOUND_EVENT, hit.modality)
        assertEquals(1L, hit.clipId)
        assertEquals(3000L, hit.startMs)
        assertEquals(5000L, hit.endMs)
        assertEquals("0:03.0–0:05.0", hit.timecodeLabel)
        assertTrue(hit.evidence.any { it.contains("规则分") && it.contains("非准确率") })
        assertTrue(hit.score > 0f)
        assertTrue(result.capabilityNote.contains("离线可用"))
    }

    @Test
    fun `sound highlight switch off disables sound modality`() {
        val c = clip(1, highlightsJson = laughterJson(3000L, 5000L))
        val index = UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList(), soundHighlightEnabled = false)
        val result = UnifiedSearchEngine(index).search("找大家笑的时候")
        assertTrue(result.hits.none { it.modality == SearchModality.SOUND_EVENT })
        assertTrue(result.capabilityNote.contains("声音高光总开关已关闭"))
    }

    @Test
    fun `manual highlight confidence treated as one`() {
        val manual = SoundHighlightCodec.encode(
            ClipSoundHighlightState(
                events = listOf(
                    SoundHighlightEvent("m1", SoundEventType.CLINK, 1000L, 1500L, 1f, SoundEventSource.MANUAL)
                ),
                isAnalyzed = true
            )
        )
        val c = clip(1, highlightsJson = manual)
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList()))
            .search("找碰杯")
        val hit = result.hits.first { it.modality == SearchModality.SOUND_EVENT }
        assertEquals(1.15f, hit.score, 1e-4f)
        assertTrue(hit.evidence.any { it.contains("手动") })
    }

    // ------------------------------------------------------------------
    // 口播 / 口述 / 事实模态
    // ------------------------------------------------------------------

    @Test
    fun `price speech query hits subtitle cue with timestamp`() {
        val c = clip(2)
        val cues = listOf(cue(2, 4000L, 6000L, "这道菜只要18元"))
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(c), cues, emptyList(), emptyList()))
            .search("找说到价格那句")
        val hit = result.hits.first { it.modality == SearchModality.SPEECH }
        assertEquals(4000L, hit.startMs)
        assertEquals(6000L, hit.endMs)
        assertTrue(hit.evidence.any { it.contains("价格") })
        assertTrue(hit.score > 1.0f) // 口播意图 + 事实表述加分
    }

    @Test
    fun `verified fact outranks unverified and carries status evidence`() {
        val c = clip(2)
        val facts = listOf(
            fact(FactCategory.PRICE, "人均", "18元", verified = true, sourceClipId = 2L),
            fact(FactCategory.PRICE, "人均", "25元", verified = false, sourceClipId = 2L)
        )
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(c), emptyList(), facts, emptyList()))
            .search("找价格")
        val factHits = result.hits.filter { it.modality == SearchModality.FACT && it.matchedText.endsWith("元") }
        assertEquals(2, factHits.size)
        assertTrue(factHits[0].score > factHits[1].score)
        assertTrue(factHits[0].evidence.any { it.contains("已核对") })
        assertTrue(factHits[1].evidence.any { it.contains("待核对") })
        assertEquals(2L, factHits[0].clipId)
    }

    @Test
    fun `project level fact without source clip is not locatable`() {
        val facts = listOf(fact(FactCategory.PLACE, "店名", "老城咖啡", verified = true, sourceClipId = null))
        val result = UnifiedSearchEngine(UnifiedSearchIndex(emptyList(), emptyList(), facts, emptyList()))
            .search("找店名")
        val hit = result.hits.first()
        assertNull(hit.clipId)
        assertFalse(hit.isLocatable)
        val ref = UnifiedSearchEngine.buildReferenceText(hit, null, "探店")
        assertTrue(ref.contains("项目级事实"))
        assertTrue(ref.contains("老城咖啡"))
    }

    @Test
    fun `location hint hits as unverified metadata`() {
        val c = clip(3, locationHint = "老城区咖啡店")
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList()))
            .search("找店名/地点")
        val hit = result.hits.first { it.modality == SearchModality.FACT }
        assertEquals(3L, hit.clipId)
        assertTrue(hit.evidence.any { it.contains("未经事实核对") })
    }

    @Test
    fun `voice note hits without timestamp`() {
        val c = clip(4, voiceNote = "第一次登台有点紧张")
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList()))
            .search("找第一次登台")
        val hit = result.hits.first { it.modality == SearchModality.VOICE_NOTE }
        assertNull(hit.startMs)
        assertEquals("整段", hit.timecodeLabel)
        assertTrue(hit.evidence.any { it.contains("口述场记原文") })
    }

    @Test
    fun `subtitle draft hits without timestamp`() {
        val c = clip(5, subtitleDraft = "这家店人均18元很划算")
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList()))
            .search("找说到价格那句")
        val hit = result.hits.first { it.modality == SearchModality.SPEECH }
        assertNull(hit.startMs)
        assertTrue(hit.title.contains("无时间戳"))
    }

    // ------------------------------------------------------------------
    // 画面模态与 MobileCLIP 可插拔
    // ------------------------------------------------------------------

    @Test
    fun `closeup query hits shot type with evidence`() {
        val c = clip(6, shotType = ShotType.CLOSE_UP, tags = "暖调美食,咖啡杯")
        val index = UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList())
        // 「找那道菜特写」：景别意图命中（单字关键词「菜」不命中标签，如实不加分）
        val shotOnly = UnifiedSearchEngine(index).search("找那道菜特写")
        val shotHit = shotOnly.hits.first { it.modality == SearchModality.VISUAL }
        assertTrue(shotHit.evidence.any { it.contains("景别") && it.contains("特写") })
        // 旧启发式美食标签不会给对象名加分，明确的标签仍可匹配。
        val misleading = UnifiedSearchEngine(index).search("找美食特写")
        assertTrue(misleading.hits.first { it.modality == SearchModality.VISUAL }.evidence.none { it.contains("视觉标签") })
        val result = UnifiedSearchEngine(index).search("找咖啡杯特写")
        val hit = result.hits.first { it.modality == SearchModality.VISUAL }
        assertTrue(hit.evidence.any { it.contains("视觉标签") })
        assertTrue(hit.score > shotHit.score)
    }

    @Test
    fun `24d prototype cosine ranks matching clip higher`() {
        val nightVec = FloatArray(EdgeVisualSemanticEngine.EMBEDDING_DIM).apply {
            this[6] = 0.9f; this[9] = 0.95f; this[22] = 0.8f; this[23] = 0.85f
        }
        val foodVec = FloatArray(EdgeVisualSemanticEngine.EMBEDDING_DIM).apply {
            this[0] = 0.6f; this[1] = 0.7f; this[20] = 0.9f
        }
        val night = clip(7, embedding = EdgeVisualSemanticEngine.encodeEmbeddingCsv(nightVec))
        val food = clip(8, embedding = EdgeVisualSemanticEngine.encodeEmbeddingCsv(foodVec))
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(food, night), emptyList(), emptyList(), emptyList()))
            .search("夜景")
        val visualHits = result.hits.filter { it.modality == SearchModality.VISUAL }
        assertEquals(7L, visualHits.first().clipId)
        assertTrue(visualHits.first().evidence.any { it.contains("24 维画面特征余弦") })
    }

    @Test
    fun `legacy scorer adds no neural score and notes fallback`() {
        assertNull(LegacyVisualQueryScorer.extraScore("夜景", clip(1)))
        assertFalse(LegacyVisualQueryScorer.isNeural)
        val c = clip(1, shotType = ShotType.CLOSE_UP)
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList()))
            .search("特写")
        assertTrue(result.capabilityNote.contains("MobileCLIP 未启用"))
        assertTrue(result.hits.first().evidence.none { it.contains("MobileCLIP") })
    }

    private class FakeNeuralBackend : SemanticEngineBackend {
        override val info = SemanticEngineInfo(
            engineTag = "MobileCLIP-S0 · fake",
            displayName = "MobileCLIP-S0 假后端（单测）",
            modelId = "fake_v1",
            dimension = 512,
            isNeuralSemantic = true,
            active = true,
            statusText = "已启用",
            fallbackReason = null
        )
        private fun vec(): FloatArray = FloatArray(512) { if (it == 0) 1f else 0f }
        override fun embedText(query: String): FloatArray? = vec()
        override fun embedImage(image: SemanticImageInput): FloatArray = vec()
        override fun embedKeyframes(frames: List<SemanticImageInput>): FloatArray = vec()
    }

    @Test
    fun `mobileclip adapter adds calibrated semantic score when active`() {
        val dir = createTempDir(prefix = "unified_search_clip")
        try {
            val cache = SemanticEmbeddingCache(File(dir, "semantic_embeddings.tsv"))
            val service = SemanticRetrievalService(FakeNeuralBackend(), cache, fingerprintOf = { "fp" })
            val c = clip(9, shotType = ShotType.CLOSE_UP)
            assertTrue(service.indexClip(c, listOf(SemanticImageInput(IntArray(4) { 0xFF7F7F7F.toInt() }, 2, 2))))
            val scorer = MobileClipVisualQueryScorer(service)
            assertTrue(scorer.isNeural)
            val extra = scorer.extraScore("特写", c)
            assertNotNull(extra)
            assertEquals(0.85f, extra!!.first, 1e-3f) // cos=1 → 校准 1 × 权重 0.85
            val result = UnifiedSearchEngine(
                UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList()), scorer
            ).search("特写")
            val hit = result.hits.first { it.modality == SearchModality.VISUAL }
            assertTrue(hit.evidence.any { it.contains("MobileCLIP 语义余弦") })
            assertTrue(result.capabilityNote.contains("MobileCLIP 512 维语义向量"))
            // 基础景别分 0.80 + 语义加分 0.85
            assertEquals(1.65f, hit.score, 1e-3f)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `mobileclip adapter falls back transparently when backend absent`() {
        val service = SemanticRetrievalService(null, null)
        val scorer = MobileClipVisualQueryScorer(service)
        assertFalse(scorer.isNeural)
        assertNull(scorer.extraScore("夜景", clip(1)))
    }

    @Test
    fun `custom pluggable scorer evidence is surfaced`() {
        val custom = object : VisualQueryScorer {
            override val engineLabel = "自定义语义后端"
            override val isNeural = true
            override fun extraScore(query: String, clip: ClipEntity): Pair<Float, String> =
                0.4f to "自定义后端加分 0.40"
        }
        val c = clip(10, shotType = ShotType.WIDE)
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList()), custom)
            .search("远景")
        val hit = result.hits.first { it.modality == SearchModality.VISUAL }
        assertEquals(1.20f, hit.score, 1e-4f)
        assertTrue(hit.evidence.any { it.contains("自定义后端") })
    }

    // ------------------------------------------------------------------
    // 章节模态
    // ------------------------------------------------------------------

    private fun chapterFixture(): Triple<List<ClipEntity>, List<StoryChapter>, UnifiedSearchIndex> {
        val c1 = clip(1, durationMs = 5000L, timelineOrder = 0)
        val c2 = clip(2, durationMs = 7000L, timelineOrder = 1, highlightsJson = laughterJson(1000L, 2500L))
        val chapters = listOf(
            StoryChapter("ch1", "开场环境", 0L, 5000L, listOf(1L), ChapterSource.EDGE_RULE, "远景开场"),
            StoryChapter("ch2", "干杯高潮", 5000L, 12000L, listOf(2L), ChapterSource.EDGE_RULE, "笑声密集")
        )
        val index = UnifiedSearchIndex(listOf(c1, c2), emptyList(), emptyList(), chapters, timelineClips = listOf(c1, c2))
        return Triple(listOf(c1, c2), chapters, index)
    }

    @Test
    fun `climax chapter ranks by sound highlight density`() {
        val (_, _, index) = chapterFixture()
        val result = UnifiedSearchEngine(index).search("找高潮章节")
        val chapterHits = result.hits.filter { it.modality == SearchModality.CHAPTER }
        assertEquals(2, chapterHits.size)
        assertEquals("ch2", chapterHits.first().chapterId)
        assertTrue(chapterHits.first().evidence.any { it.contains("声音高光") || it.contains("高光点") })
        assertTrue(chapterHits.last().evidence.any { it.contains("暂无声音高光依据") })
    }

    @Test
    fun `chapter hit maps global start to clip local time`() {
        val (_, _, index) = chapterFixture()
        val location = index.chapterLocations.getValue("ch2")
        assertEquals(2L, location.clipId)
        assertEquals(0L, location.localMs)
        val result = UnifiedSearchEngine(index).search("找高潮章节")
        val hit = result.hits.first { it.chapterId == "ch2" }
        assertEquals(2L, hit.clipId)
        assertEquals(0L, hit.startMs)
        assertEquals(5000L, hit.globalStartMs)
        assertTrue(hit.evidence.any { it.contains("成片") && it.contains("00:05") })
    }

    @Test
    fun `chapter mapping respects trim and speed`() {
        val c1 = clip(1, durationMs = 5000L, timelineOrder = 0)
        val c2 = clip(2, durationMs = 10000L, timelineOrder = 1, trimStartMs = 1000L, trimEndMs = 5000L, speed = 2f)
        val ch = StoryChapter("ch", "中段", 6000L, 7000L, listOf(2L))
        val index = UnifiedSearchIndex(listOf(c1, c2), emptyList(), emptyList(), listOf(ch), timelineClips = listOf(c1, c2))
        val location = index.chapterLocations.getValue("ch")
        assertEquals(2L, location.clipId)
        // c2 全局窗口 5000–7000（4000ms 源 / 2 倍速）；6000 全局 → 偏移 1000 × 2 + 1000 = 3000 片段内
        assertEquals(3000L, location.localMs)
    }

    @Test
    fun `chapter title keyword hits without climax intent`() {
        val (_, _, index) = chapterFixture()
        val result = UnifiedSearchEngine(index).search("找开场章节")
        val hit = result.hits.first { it.modality == SearchModality.CHAPTER }
        assertEquals("ch1", hit.chapterId)
        assertTrue(hit.evidence.any { it.contains("章节标题命中关键词") })
    }

    // ------------------------------------------------------------------
    // 时间约束 / 排序 / 引用 / 加入时间线窗口
    // ------------------------------------------------------------------

    @Test
    fun `time constraint filters sound hits`() {
        val early = clip(1, highlightsJson = laughterJson(1000L, 2000L))
        val late = clip(2, highlightsJson = laughterJson(8000L, 9000L))
        val index = UnifiedSearchIndex(listOf(early, late), emptyList(), emptyList(), emptyList())
        val engine = UnifiedSearchEngine(index)

        val fromStart = engine.search("找前5秒的笑声").hits.filter { it.modality == SearchModality.SOUND_EVENT }
        assertEquals(listOf(1L), fromStart.map { it.clipId })

        val fromEnd = engine.search("找最后3秒的笑声").hits.filter { it.modality == SearchModality.SOUND_EVENT }
        assertEquals(listOf(2L), fromEnd.map { it.clipId })

        val window = engine.search("00:00到00:03的笑声").hits.filter { it.modality == SearchModality.SOUND_EVENT }
        assertEquals(listOf(1L), window.map { it.clipId })
    }

    @Test
    fun `time constraint drops hits without timestamp`() {
        val c = clip(1, voiceNote = "说到价格了")
        val index = UnifiedSearchIndex(listOf(c), emptyList(), emptyList(), emptyList())
        val result = UnifiedSearchEngine(index).search("前5秒说到价格")
        assertTrue(result.hits.none { it.modality == SearchModality.VOICE_NOTE })
    }

    @Test
    fun `blank query returns no hits with capability note`() {
        val result = UnifiedSearchEngine(UnifiedSearchIndex(listOf(clip(1)), emptyList(), emptyList(), emptyList()))
            .search("  ")
        assertTrue(result.hits.isEmpty())
        assertTrue(result.capabilityNote.contains("词级听写不持久化"))
    }

    @Test
    fun `ranking is deterministic and stable`() {
        val c1 = clip(1, highlightsJson = laughterJson(3000L, 5000L))
        val c2 = clip(2, highlightsJson = laughterJson(1000L, 2000L, confidence = 0.95f))
        val index = UnifiedSearchIndex(listOf(c1, c2), emptyList(), emptyList(), emptyList())
        val a = UnifiedSearchEngine(index).search("找大家笑的时候").hits
        val b = UnifiedSearchEngine(index).search("找大家笑的时候").hits
        assertEquals(a, b)
        assertEquals(2L, a.first().clipId) // 规则分更高者优先
    }

    @Test
    fun `timeline window clamps around hit and null for whole clip`() {
        val c = clip(1, durationMs = 10000L)
        val hit = UnifiedSearchHit(1L, SearchModality.SOUND_EVENT, 3000L, 5000L, 1f, "t", "m", emptyList())
        assertEquals(1000L..8000L, UnifiedSearchEngine.timelineWindowForHit(hit, c))
        val edge = hit.copy(startMs = 0L, endMs = 200L)
        val w = UnifiedSearchEngine.timelineWindowForHit(edge, c)!!
        assertEquals(0L, w.first)
        assertTrue(w.last >= w.first + 500L)
        assertNull(UnifiedSearchEngine.timelineWindowForHit(hit.copy(startMs = null), c))
    }

    @Test
    fun `reference text contains timecode modality and evidence`() {
        val c = clip(3, durationMs = 12000L, shotType = ShotType.CLOSE_UP)
        val hit = UnifiedSearchHit(
            3L, SearchModality.SOUND_EVENT, 3000L, 5000L, 1f, "笑声高光", "笑声",
            listOf("笑声 0:03.0–0:05.0（自动·启发式，规则分 0.86，非准确率）")
        )
        val ref = UnifiedSearchEngine.buildReferenceText(hit, c, "探店日记")
        assertTrue(ref.contains("【素材引用】"))
        assertTrue(ref.contains("探店日记"))
        assertTrue(ref.contains("片段#3"))
        assertTrue(ref.contains("0:03.0–0:05.0"))
        assertTrue(ref.contains("声音高光"))
        assertTrue(ref.contains("规则分"))
    }

    @Test
    fun `index decodes dispersed sources per clip`() {
        val c = clip(1, tags = "暖调美食,微距特写", highlightsJson = laughterJson(1000L, 2000L))
        val index = UnifiedSearchIndex(
            listOf(c),
            listOf(cue(1, 500L, 1500L, "你好")),
            listOf(fact(FactCategory.PRICE, "人均", "18元", true, 1L)),
            listOf(StoryChapter("ch", "开场", 0L, 5000L, listOf(1L)))
        )
        assertEquals(listOf("暖色画面", "中心纹理突出"), index.tagsByClip.getValue(1L))
        assertEquals(1, index.eventsByClip.getValue(1L).size)
        assertEquals(1, index.cuesByClip.getValue(1L).size)
        assertEquals(1, index.facts.size)
        assertEquals(1L, index.chapterLocations.getValue("ch").clipId)
    }
}
