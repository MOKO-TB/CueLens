package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.quote.QuoteAnchorOption
import com.cuelens.app.quote.QuoteInsertAnchor
import com.cuelens.app.quote.QuoteInsertDraft
import com.cuelens.app.quote.QuoteInsertPlan
import com.cuelens.app.quote.QuoteLine
import com.cuelens.app.quote.QuoteLineKind
import com.cuelens.app.quote.QuoteLineState
import com.cuelens.app.quote.QuoteMatchSource
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuotePreviewMode
import com.cuelens.app.quote.QuoteRejection
import com.cuelens.app.quote.QuoteSearchSession
import com.cuelens.app.quote.QuoteSemantics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 04 · 纯逻辑引擎回归（JVM，无 Android 依赖）。
 * 覆盖：原话列表（ID / 范围 / 时间线位置 / 中英文 / 重复句 / 片段级 / 修剪变速移动 / 剪掉）、
 * 关键词提取、候选检索（来源 / 排除当前来源 / 最多 3 项 / 空结果 / 手选）、插入点与校验、
 * 首版语义（句尾分割 + 新增裁剪引用）的验收场景与时长一致性。
 */
class QuotePictureEngineTest {

    private fun qClip(
        id: Long,
        projectId: Long = 1L,
        filePath: String = "/tmp/q_clip_$id.mp4",
        durationMs: Long = 4_000L,
        trimStartMs: Long = 0L,
        trimEndMs: Long = durationMs,
        timelineOrder: Int = (id - 1L).toInt(),
        includeInEdit: Boolean = true,
        speed: Float = 1f,
        userLocked: Boolean = false,
        voiceNote: String = "",
        subtitleDraft: String = "",
        subtitleEn: String = "",
        visualTags: String = "",
        visualEmbedding: String = "",
        shotType: ShotType = ShotType.MEDIUM,
        slotId: Long? = null,
        manualRedactRegionsJson: String = "",
        thumbnailPath: String = ""
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = projectId,
        slotId = slotId,
        filePath = filePath,
        durationMs = durationMs,
        shotType = shotType.name,
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test-engine",
        voiceNote = voiceNote,
        capturedAt = 1_000L + id,
        timelineOrder = timelineOrder,
        includeInEdit = includeInEdit,
        selectionReason = "测试片段",
        subtitleDraft = subtitleDraft,
        subtitleEn = subtitleEn,
        thumbnailPath = thumbnailPath,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed,
        visualTags = visualTags,
        visualEmbedding = visualEmbedding,
        userLocked = userLocked,
        manualRedactRegionsJson = manualRedactRegionsJson
    )

    private fun qCue(
        id: Long,
        clipId: Long,
        startMs: Long,
        endMs: Long,
        zh: String,
        en: String = "",
        projectId: Long = 1L
    ): SubtitleCueEntity = SubtitleCueEntity(
        id = id,
        projectId = projectId,
        clipId = clipId,
        startMs = startMs,
        endMs = endMs,
        textZh = zh,
        textEn = en
    )

    private fun project(id: Long = 1L, title: String = "校园咖啡店（构造测试数据）"): ProjectEntity = ProjectEntity(
        id = id,
        title = title,
        templateName = "CUSTOM",
        userIntent = "任务卡 04 测试",
        updatedAt = 10_000L + id
    )

    // ------------------------------------------------------------------
    // 1) 原话列表
    // ------------------------------------------------------------------

    @Test
    fun linesKeepIdsRangesTimelinePositionsChineseEnglishAndDuplicateSentences() {
        val clips = listOf(
            qClip(1, durationMs = 4_000, timelineOrder = 0, voiceNote = "窗边挺适合自习"),
            qClip(2, durationMs = 6_000, timelineOrder = 1, voiceNote = "窗边挺适合自习"),
            qClip(3, durationMs = 4_000, timelineOrder = 2, voiceNote = "只有场记的片段"),
            qClip(4, durationMs = 4_000, timelineOrder = 3, subtitleDraft = "English draft only", subtitleEn = "English draft only"),
            qClip(5, durationMs = 3_000, timelineOrder = 4)
        )
        val cues = listOf(
            qCue(11, 1, 0, 1_500, "窗边挺适合自习", "Window seat is good for studying"),
            qCue(12, 2, 1_000, 2_500, "窗边挺适合自习", "Window seat is good for studying"),
            qCue(15, 5, 500, 2_000, "", "The latte is great")
        )
        val lines = QuotePictureEngine.buildLines(clips, cues)

        // 重复句逐条保留，不按文字去重
        assertEquals(listOf("cue:11", "cue:12", "clip:3", "clip:4", "cue:15"), lines.map { it.key })
        assertEquals(2, lines.count { it.displayText == "窗边挺适合自习" })
        assertEquals(QuoteLineKind.CLIP_LEVEL, lines[2].kind)
        assertEquals(QuoteLineKind.CLIP_LEVEL, lines[3].kind)
        assertEquals(QuoteLineKind.TIMED_CUE, lines[4].kind)

        // 保留字幕 ID / 片段 ID / 源媒体时间范围 / 当前时间线位置
        val first = lines[0]
        assertEquals(11L, first.cueId)
        assertEquals(1L, first.clipId)
        assertEquals(0L, first.sourceStartMs)
        assertEquals(1_500L, first.sourceEndMs)
        assertEquals(0, first.timelineClipIndex)
        assertEquals(0L, first.timelineStartMs)
        assertEquals(1_500L, first.timelineEndMs)
        assertEquals("Window seat is good for studying", first.textEn)

        val second = lines[1]
        assertEquals(12L, second.cueId)
        assertEquals(2L, second.clipId)
        assertEquals(1_000L, second.sourceStartMs)
        assertEquals(2_500L, second.sourceEndMs)
        assertEquals(1, second.timelineClipIndex)
        assertEquals(5_000L, second.timelineStartMs)
        assertEquals(6_500L, second.timelineEndMs)

        // 片段级：没有时间码，来源时间范围为 null
        val clipLevel = lines[2]
        assertEquals(3L, clipLevel.clipId)
        assertNull(clipLevel.cueId)
        assertNull(clipLevel.sourceStartMs)
        assertNull(clipLevel.sourceEndMs)
        assertEquals("只有场记的片段", clipLevel.displayText)
        assertEquals(10_000L, clipLevel.timelineStartMs)
        assertEquals(14_000L, clipLevel.timelineEndMs)

        // 英文字幕 / 英文草稿都能选
        assertEquals("English draft only", lines[3].displayText)
        assertEquals("The latte is great", lines[4].displayText)
        assertEquals(5L, lines[4].clipId)
        assertEquals(18_500L, lines[4].timelineStartMs)
        assertEquals(20_000L, lines[4].timelineEndMs)

        // 位置标签含 ID、源范围、时间线位置
        val label = QuotePictureEngine.lineLocationLabel(first)
        assertTrue(label, label.startsWith("字幕 #11 · 片段 #1 · 源 0:00.0–0:01.5 · 时间线 0:00.0–0:01.5（第 1 段）"))
        val clipLabel = QuotePictureEngine.lineLocationLabel(clipLevel)
        assertTrue(clipLabel, clipLabel.startsWith("片段级 · 片段 #3 · 源 无时间码（整段 0:00.0–0:04.0） · 时间线 0:10.0–0:14.0（第 3 段）"))
    }

    @Test
    fun trimSpeedAndMoveRecomputePositionsAndMarkCutAwaySentences() {
        // 移动 + 变速 + 裁剪：c2 移到第 1 段（2×），c1 第 2 段（0.5×，裁剪后段）
        val movedClips = listOf(
            qClip(1, durationMs = 4_000, timelineOrder = 1, speed = 0.5f, trimStartMs = 2_000, trimEndMs = 4_000),
            qClip(2, durationMs = 8_000, timelineOrder = 0, trimStartMs = 2_000, trimEndMs = 8_000, speed = 2f)
        )
        val cues = listOf(
            qCue(21, 1, 0, 1_500, "第一句"),
            qCue(22, 2, 3_000, 5_000, "第二句")
        )
        val lines = QuotePictureEngine.buildLines(movedClips, cues)
        assertEquals(listOf("cue:22", "cue:21"), lines.map { it.key })

        // c2：窗口 2000–8000（2×，播放 3.0s，全局 0–3000）；字幕 3000–5000 → 偏移 500–1500
        val second = lines[0]
        assertEquals(QuoteLineState.IN_TIMELINE, second.state)
        assertEquals(0, second.timelineClipIndex)
        assertEquals(500L, second.timelineStartMs)
        assertEquals(1_500L, second.timelineEndMs)
        assertTrue(second.splitPossible)

        // c1：窗口 2000–4000（0.5×，播放 4.0s，全局 3000–7000）；字幕 0–1500 已被剪掉
        val first = lines[1]
        assertEquals(QuoteLineState.CUT_AWAY, first.state)
        assertEquals(1, first.timelineClipIndex)
        assertFalse(first.splitPossible)
        assertNull(first.defaultSentenceEndAnchor)
        assertEquals(QuoteLineState.CUT_AWAY, QuotePictureEngine.projectTimeline(movedClips, cues)[1].state)
        assertTrue(QuotePictureEngine.unavailableAnchorReason(first)!!.contains("已被剪掉"))

        // 变速换算：c1 恢复 0–4000、0.5× 时，字幕 0–1500 映射到全局 3000–6000
        val speedChanged = listOf(
            qClip(1, durationMs = 4_000, timelineOrder = 1, speed = 0.5f),
            qClip(2, durationMs = 8_000, timelineOrder = 0, trimStartMs = 2_000, trimEndMs = 8_000, speed = 2f)
        )
        val speedLines = QuotePictureEngine.buildLines(speedChanged, cues)
        val firstAtHalfSpeed = speedLines.first { it.key == "cue:21" }
        assertEquals(QuoteLineState.IN_TIMELINE, firstAtHalfSpeed.state)
        assertEquals(3_000L, firstAtHalfSpeed.timelineStartMs)
        assertEquals(6_000L, firstAtHalfSpeed.timelineEndMs)
    }

    @Test
    fun sentenceEndNearCutIsNotReliableAndRequiresUserChoice() {
        val clips = listOf(qClip(1, durationMs = 4_000, timelineOrder = 0, trimStartMs = 1_000, trimEndMs = 4_000))
        val cues = listOf(
            qCue(31, 1, 1_200, 3_500, "刚好可安全分割"), // 句尾 = 起点+1s..终点-0.5s 的上界
            qCue(32, 1, 1_200, 3_700, "句尾离末尾太近"),
            qCue(33, 1, 0, 900, "已经被剪掉")
        )
        val lines = QuotePictureEngine.buildLines(clips, cues)
        val safe = lines.first { it.key == "cue:31" }
        assertTrue(safe.splitPossible)
        assertEquals(QuoteInsertAnchor.SentenceEnd(1L, 3_500L), safe.defaultSentenceEndAnchor)

        val nearEnd = lines.first { it.key == "cue:32" }
        assertFalse(nearEnd.splitPossible)
        assertNull(nearEnd.defaultAnchor())
        val reason = QuotePictureEngine.unavailableAnchorReason(nearEnd)!!
        assertTrue(reason, reason.contains("不足 0.5 秒"))
        assertTrue(reason, reason.contains("最近剪切点"))
        val nearChoices = QuotePictureEngine.anchorChoices(nearEnd, clips)
        assertTrue(nearChoices.none { it.isSentenceEnd })
        assertTrue(nearChoices.first().isNearestCut)
        assertEquals(QuoteInsertAnchor.AfterClip(1L), nearChoices.first().anchor)
        assertEquals("本段末尾（最近剪切点）", nearChoices.first().label)
        assertTrue(nearChoices.any { it.anchor == QuoteInsertAnchor.TimelineStart })
        assertTrue(nearChoices.any { it.anchor == QuoteInsertAnchor.TimelineEnd })

        val cutAway = lines.first { it.key == "cue:33" }
        assertEquals(QuoteLineState.CUT_AWAY, cutAway.state)
        assertNull(cutAway.defaultAnchor())
        assertTrue(QuotePictureEngine.anchorChoices(cutAway, clips).none { it.isSentenceEnd })
        assertTrue(QuotePictureEngine.unavailableAnchorReason(cutAway)!!.contains("已被剪掉"))

        // 可靠句尾：选项第一项是句尾安全分割，另有最近剪切点 / 片头 / 其它段后 / 片尾
        val twoClips = listOf(
            qClip(10, durationMs = 4_000, timelineOrder = 0, subtitleDraft = "片头片段"),
            qClip(11, durationMs = 6_000, timelineOrder = 1)
        )
        val cue = qCue(35, 11, 500, 2_000, "可靠句尾")
        val line = QuotePictureEngine.buildLines(twoClips, listOf(cue)).first { it.key == "cue:35" }
        val choices = QuotePictureEngine.anchorChoices(line, twoClips)
        assertTrue(choices.first().isSentenceEnd)
        assertEquals(QuoteInsertAnchor.SentenceEnd(11L, 2_000L), choices.first().anchor)
        assertTrue(choices.any { it.isNearestCut && it.anchor == QuoteInsertAnchor.AfterClip(11L) })
        assertTrue(choices.any { it.anchor == QuoteInsertAnchor.AfterClip(10L) && it.label.contains("第 1 段后") })
        assertEquals("本段末尾（最近剪切点）", QuotePictureEngine.anchorLabel(QuoteInsertAnchor.AfterClip(11L), line, twoClips))
    }

    // ------------------------------------------------------------------
    // 2) 关键词提取
    // ------------------------------------------------------------------

    @Test
    fun keywordExtractionCoversChineseEnglishAndEditableParsing() {
        assertEquals(
            listOf("窗边", "自习", "插座"),
            QuotePictureEngine.extractKeywords("窗边挺适合自习，但我坐的那排没看到插座")
        )
        assertEquals(
            listOf("window", "seat", "studying", "socket"),
            QuotePictureEngine.extractKeywords("The window seat is great for studying, but I didn't see a socket.")
        )
        assertEquals(
            listOf("拿铁", "18", "奶泡"),
            QuotePictureEngine.extractKeywords("拿铁18元，奶泡比较细")
        )
        assertEquals(listOf("咖啡店", "安静"), QuotePictureEngine.extractKeywords("咖啡店很安静"))
        assertTrue(QuotePictureEngine.extractKeywords("了的，。").isEmpty())
        assertEquals(listOf("窗边", "插座"), QuotePictureEngine.parseKeywordInput("窗边 插座，窗边、 "))
        assertEquals("窗边 插座", QuotePictureEngine.keywordQuery(listOf("窗边", "插座")))
        assertEquals(listOf("窗边", "插座"), QuotePictureEngine.extractKeywords("窗边，插座，自习", maxKeywords = 2))
    }

    // ------------------------------------------------------------------
    // 3) 候选检索
    // ------------------------------------------------------------------

    private fun candidateFixture(): Pair<ClipEntity, List<ClipEntity>> {
        val source = qClip(
            1, filePath = "/p/src.mp4", durationMs = 8_000, timelineOrder = 0,
            visualTags = "窗边", subtitleDraft = "窗边挺适合自习，但我坐的那排没看到插座"
        )
        val clips = listOf(
            source,
            qClip(2, filePath = "/p/src.mp4", durationMs = 4_000, timelineOrder = 1, visualTags = "窗边", subtitleDraft = "重复引用窗边"),
            qClip(3, filePath = "/p/seat.mp4", durationMs = 6_000, trimStartMs = 1_000, trimEndMs = 5_000, timelineOrder = 2, visualTags = "窗边,自习", subtitleDraft = "窗边座位"),
            qClip(4, filePath = "/p/voice.mp4", durationMs = 4_000, timelineOrder = 3, includeInEdit = false, voiceNote = "窗边座位，但插座在墙边"),
            qClip(5, filePath = "/p/tag.mp4", durationMs = 4_000, timelineOrder = 4, visualTags = "插座,靠墙"),
            qClip(10, filePath = "/p/seat.mp4", durationMs = 6_000, timelineOrder = 5, includeInEdit = false, visualTags = "窗边,自习", subtitleDraft = "窗边座位"),
            qClip(50, projectId = 2L, filePath = "/p2/window.mp4", durationMs = 4_000, timelineOrder = 0, visualTags = "窗边,插座", voiceNote = "窗边 插座")
        )
        return source to clips
    }

    @Test
    fun candidatesUseLocalIndexExcludeSourceDuplicatesCapThreeAndExplainSources() {
        val (source, clips) = candidateFixture()
        val cues = listOf(qCue(31, 3, 2_000, 3_500, "窗边座位"))
        val index = QuotePictureEngine.buildSearchIndex(clips = clips, cues = cues)
        val readable = setOf("/p/seat.mp4", "/p/src.mp4")
        val candidates = QuotePictureEngine.buildCandidates(index, source, "窗边 插座", readableFiles = readable, limit = 3)

        assertEquals(3, candidates.size)
        assertEquals(listOf(3L, 4L, 5L), candidates.map { it.clipId })
        // 当前来源及其共享源文件的重复引用被排除；同源候选只留一项；跨工程片段不进入
        assertTrue(candidates.none { it.clipId == 1L || it.clipId == 2L || it.clipId == 10L || it.clipId == 50L })
        assertEquals(3, candidates.map { it.sourceKey }.distinct().size)

        val seat = candidates.first { it.clipId == 3L }
        assertTrue(seat.alreadyInEdit)
        assertEquals(2, seat.timelineIndex)
        assertEquals(listOf(QuoteMatchSource.SUBTITLE, QuoteMatchSource.TAG), seat.matchSources)
        assertTrue(seat.matchedKeywords.contains("窗边"))
        assertTrue(seat.basisLines.isNotEmpty())
        assertTrue(seat.relevanceNote.contains("可能相关"))
        assertEquals(1_000L, seat.usableStartMs)
        assertEquals(5_000L, seat.usableEndMs)
        assertEquals(4_000L, seat.usableDurationMs)
        assertEquals(1_000L, seat.defaultRangeStartMs)
        assertEquals(5_000L, seat.defaultRangeEndMs)
        assertTrue(seat.mediaReadable)

        val voice = candidates.first { it.clipId == 4L }
        assertEquals(listOf(QuoteMatchSource.VOICE_NOTE), voice.matchSources)
        assertFalse(voice.alreadyInEdit)
        assertEquals(-1, voice.timelineIndex)
        assertEquals("文字相关，仅说明可能相关，需试放确认", voice.relevanceNote)
        assertFalse(voice.mediaReadable) // voice.mp4 不在可读集合内
        assertEquals(4_000L, voice.usableDurationMs)

        val tag = candidates.first { it.clipId == 5L }
        assertEquals(listOf(QuoteMatchSource.TAG), tag.matchSources)
        assertTrue(tag.alreadyInEdit)
        assertEquals(4_000L, tag.defaultRangeEndMs)

        // 空结果 / 无关键词
        assertTrue(QuotePictureEngine.buildCandidates(index, source, "毫不相关的词xyz").isEmpty())
        assertTrue(QuotePictureEngine.buildCandidates(index, source, "   ").isEmpty())

        // 至多三项：即使更多片段命中，仍只返回 3 项
        val manyClips = clips + (6L..9L).map { id ->
            qClip(id, filePath = "/p/extra_$id.mp4", durationMs = 4_000, timelineOrder = 10 + id.toInt(), visualTags = "窗边,插座")
        }
        val manyIndex = QuotePictureEngine.buildSearchIndex(clips = manyClips, cues = cues)
        assertEquals(3, QuotePictureEngine.buildCandidates(manyIndex, source, "窗边 插座").size)
    }

    @Test
    fun visualAnalysisHitIsLabelledAsPossiblyRelevantAndManualPickWorks() {
        val (source, clips) = candidateFixture()
        val visualClips = listOf(
            qClip(60, filePath = "/p/src60.mp4", durationMs = 4_000, timelineOrder = 0, shotType = ShotType.WIDE, subtitleDraft = "环境全景"),
            qClip(61, filePath = "/p/close.mp4", durationMs = 5_000, timelineOrder = 1, shotType = ShotType.CLOSE_UP),
            qClip(62, filePath = "/p/wide.mp4", durationMs = 5_000, timelineOrder = 2, shotType = ShotType.WIDE)
        )
        val visualSource = visualClips.first()
        val visualIndex = QuotePictureEngine.buildSearchIndex(clips = visualClips)
        val visualHits = QuotePictureEngine.buildCandidates(visualIndex, visualSource, "特写", readableFiles = setOf("/p/close.mp4"))
        assertEquals(listOf(61L), visualHits.map { it.clipId })
        assertEquals(listOf(QuoteMatchSource.VISUAL_ANALYSIS), visualHits.first().matchSources)
        assertTrue(visualHits.first().relevanceNote.contains("画面特征"))
        assertTrue(visualHits.first().relevanceNote.contains("可能相关"))
        assertEquals("画面特征相近，仅说明可能相关，需试放确认", visualHits.first().relevanceNote)

        // 手选素材：排除当前来源的重复引用；已入剪优先
        val pickable = QuotePictureEngine.manualPickableClips(clips, source)
        assertEquals(listOf(3L, 5L, 4L, 10L), pickable.map { it.id })
        val manual = QuotePictureEngine.buildManualCandidate(clips, source, pickable.first(), readableFiles = setOf("/p/seat.mp4"))
        assertTrue(manual.manual)
        assertTrue(manual.alreadyInEdit)
        assertTrue(manual.matchSources.isEmpty())
        assertTrue(manual.basisLines.first().contains("手动选择素材"))
        assertEquals("手动选择，不涉及文字相关性判断", manual.relevanceNote)
        assertEquals(1_000L, manual.defaultRangeStartMs)
        assertEquals(5_000L, manual.defaultRangeEndMs)
        assertTrue(manual.mediaReadable)
    }

    // ------------------------------------------------------------------
    // 4) 验收场景：两句相同字幕，选第二句，采用片头已出现的素材
    // ------------------------------------------------------------------

    private data class Fixture(
        val project: ProjectEntity,
        val clips: List<ClipEntity>,
        val cues: List<SubtitleCueEntity>,
        val head: ClipEntity,
        val source: ClipEntity,
        val tail: ClipEntity,
        val lines: List<QuoteLine>,
        val candidate: com.cuelens.app.quote.QuoteCandidate,
        val secondLine: QuoteLine,
        val draft: QuoteInsertDraft,
        val readable: Set<String>
    )

    private fun acceptanceFixture(sourceTrimEnd: Long = 8_000L, headLocked: Boolean = false): Fixture {
        val head = qClip(
            1, filePath = "/tmp/window.mp4", durationMs = 4_000, timelineOrder = 0,
            voiceNote = "片头窗边空镜", visualTags = "窗边,座位", manualRedactRegionsJson = "{\"regions\":[{\"id\":\"r1\"}]}",
            thumbnailPath = "/tmp/window_thumb.jpg"
        )
        val source = qClip(
            2, filePath = "/tmp/talk.mp4", durationMs = 8_000, timelineOrder = 1, trimEndMs = sourceTrimEnd,
            voiceNote = "窗边挺适合自习，但我坐的那排没看到插座"
        )
        val tail = qClip(3, filePath = "/tmp/next.mp4", durationMs = 4_000, timelineOrder = 2, voiceNote = "下一段：走到靠墙那排")
        val clips = listOf(head, source, tail).map { if (headLocked && it.id == 1L) it.copy(userLocked = true) else it }
        val cues = listOf(
            qCue(31, 1, 0, 4_000, "片头窗边空镜", "Window corner at the opening"),
            qCue(21, 2, 0, 2_000, "窗边挺适合自习", "The window seat is good for studying"),
            qCue(22, 2, 3_000, 5_000, "窗边挺适合自习", "The window seat is good for studying"),
            // 转折句跨过第二句句尾 5000ms：分割后左半 4200–5000、右半 5000–5600；撤销必须恢复为 4200–5600
            qCue(24, 2, 4_200, 5_600, "门口那排也没看到插座"),
            qCue(23, 3, 0, 2_000, "下一段")
        )
        val lines = QuotePictureEngine.buildLines(clips, cues)
        val secondLine = lines.first { it.key == "cue:22" }
        val index = QuotePictureEngine.buildSearchIndex(clips = clips, cues = cues)
        val readable = setOf("/tmp/window.mp4", "/tmp/talk.mp4", "/tmp/next.mp4")
        val candidates = QuotePictureEngine.buildCandidates(index, source, "窗边 自习 插座", readableFiles = readable, limit = 3)
        val headCandidate = candidates.firstOrNull { it.clipId == head.id }
            ?: error("expected head clip as candidate, got ${candidates.map { it.clipId }}")
        assertEquals(1, candidates.size)
        val draft = QuotePictureEngine.buildDraft(
            projectId = 1L,
            clips = clips,
            line = secondLine,
            anchor = secondLine.defaultSentenceEndAnchor,
            candidate = headCandidate,
            rangeStartMs = headCandidate.defaultRangeStartMs,
            rangeEndMs = headCandidate.defaultRangeEndMs,
            keywordsInput = "窗边 自习 插座"
        )
        return Fixture(project(), clips, cues, head, source, tail, lines, headCandidate, secondLine, draft, readable)
    }

    private fun validate(fixture: Fixture, draft: QuoteInsertDraft = fixture.draft, clips: List<ClipEntity> = fixture.clips, cues: List<SubtitleCueEntity> = fixture.cues, readable: Set<String> = fixture.readable, project: ProjectEntity? = fixture.project, requestedProjectId: Long? = 1L): QuotePictureEngine.QuoteValidation =
        QuotePictureEngine.validateDraft(draft, requestedProjectId, project, clips, cues) { it in readable }

    /** 与界面一致：改选插入点时按当前时间线重算相邻片段字段（界面确认时会重新 buildDraft）。 */
    private fun reanchor(draft: QuoteInsertDraft, clips: List<ClipEntity>, anchor: QuoteInsertAnchor?): QuoteInsertDraft {
        val neighbors = anchor?.let { QuotePictureEngine.neighborIds(clips, it) }
        return draft.copy(
            anchor = anchor,
            previousIncludedClipId = neighbors?.first,
            nextIncludedClipId = neighbors?.second
        )
    }

    private fun validPlan(validation: QuotePictureEngine.QuoteValidation): QuoteInsertPlan {
        assertTrue("expected Valid but was $validation", validation is QuotePictureEngine.QuoteValidation.Valid)
        return (validation as QuotePictureEngine.QuoteValidation.Valid).plan
    }

    private fun rejection(validation: QuotePictureEngine.QuoteValidation): QuoteRejection {
        assertTrue("expected Invalid but was $validation", validation is QuotePictureEngine.QuoteValidation.Invalid)
        return (validation as QuotePictureEngine.QuoteValidation.Invalid).rejection
    }

    @Test
    fun acceptanceSecondDuplicateSentenceAdoptsHeadMaterialWithoutChangingHeadOrSourceFile() {
        val f = acceptanceFixture()
        // 两句相同字幕：第一句 0–2s，第二句 3–5s；选第二句
        assertEquals("cue:22", f.secondLine.key)
        assertEquals(QuoteInsertAnchor.SentenceEnd(2L, 5_000L), f.secondLine.defaultSentenceEndAnchor)
        assertEquals(1L, f.candidate.clipId)
        assertTrue(f.candidate.alreadyInEdit)
        assertEquals(f.head.copy(timelineOrder = 0), f.clips.first { it.id == 1L })

        val plan = validPlan(validate(f))
        assertEquals(QuoteInsertAnchor.SentenceEnd(2L, 5_000L), plan.anchor)
        assertEquals(5_000L, plan.splitMs)

        // 句尾分割：原话片段 0–5s 留前段、5–8s 为后半段（新 id=0），字幕逐句重排
        assertEquals(5_000L, plan.sourceLeft!!.trimEndMs)
        assertEquals(2L, plan.sourceLeft!!.id)
        assertEquals(0L, plan.sourceRight!!.id)
        assertEquals(5_000L, plan.sourceRight!!.trimStartMs)
        assertEquals(8_000L, plan.sourceRight!!.trimEndMs)
        assertEquals("门口那排也没看到插座", plan.sourceRight!!.subtitleDraft)
        assertEquals(listOf(21L, 22L, 24L), plan.sourceCuesBefore.map { it.id })
        assertEquals(3, plan.sourceCuesAfterLeft.size)
        assertEquals(
            listOf(0L to 2_000L, 3_000L to 5_000L, 4_200L to 5_000L),
            plan.sourceCuesAfterLeft.map { it.startMs to it.endMs }
        )
        assertEquals(1, plan.sourceRightCues.size)
        assertEquals(5_000L, plan.sourceRightCues.first().startMs)
        assertEquals(5_600L, plan.sourceRightCues.first().endMs)
        assertEquals("门口那排也没看到插座", plan.sourceRightCues.first().textZh)

        // 新增裁剪引用：来自片头候选，原片段（0–4000ms、脱敏、速度）只读复制，新 id、不绑定分镜槽位、转场为无
        val ref = plan.newReference
        assertEquals(0L, ref.id)
        assertEquals(1L, ref.projectId)
        assertEquals("/tmp/window.mp4", ref.filePath)
        assertTrue(ref.includeInEdit)
        assertNull(ref.slotId)
        assertEquals(0L, ref.trimStartMs)
        assertEquals(4_000L, ref.trimEndMs)
        assertEquals(1f, ref.speed)
        assertEquals("NONE", ref.transitionType)
        assertEquals(f.head.manualRedactRegionsJson, ref.manualRedactRegionsJson)
        assertEquals("/tmp/window_thumb.jpg", ref.thumbnailPath)
        assertTrue(ref.selectionReason.startsWith("原话补充画面"))
        // 候选已有时间码字幕：选中范围 0–4s 的字幕复制进新引用
        assertEquals(1, plan.newReferenceCues.size)
        assertEquals(0L, plan.newReferenceCues.first().id)
        assertEquals("片头窗边空镜", plan.newReferenceCues.first().textZh)
        assertEquals(4_000L, plan.newReferenceCues.first().endMs)

        // 排序：片头(0) → 原话前半(1) → 新增引用(2) → 原话后半(3) → 后续片段(4)
        val after = QuotePictureEngine.simulatedAfterClips(plan)
        assertEquals(listOf(1L, 2L, -1L, -2L, 3L), after.map { it.id })
        assertEquals(listOf(0, 1, 2, 3, 4), after.map { it.timelineOrder })
        // 片头位置 / 裁剪 / 引用完全不变（不在写回列表里）
        assertTrue(plan.existingUpdates.none { it.id == 1L })
        assertEquals(f.head, after.first { it.id == 1L })
        // 新增引用只在第二句之后（全局起点 = 片头 4s + 第二句句尾 5s = 9s）
        val windows = QuotePictureEngine.timelineWindows(after)
        assertEquals(0L, windows.first { it.clip.id == 1L }.globalStartMs)
        assertEquals(9_000L, windows.first { it.clip.id == -1L }.globalStartMs)
        assertEquals(13_000L, windows.first { it.clip.id == -1L }.globalEndMs)
        // 原引用（候选 head）和源文件位置不变：源文件仍是同一个字符串，片头行仍是 0–4s
        assertEquals(f.head.filePath, after.first { it.id == 1L }.filePath)
        assertEquals(4_000L, after.first { it.id == 1L }.trimEndMs)

        // 时长增量与试放一致
        assertEquals(16_000L, plan.beforeDurationMs)
        assertEquals(20_000L, plan.afterDurationMs)
        assertEquals(4_000L, plan.incrementMs)
        assertEquals(4_000L, plan.newReferencePlayDurationMs)
        val preview = QuotePictureEngine.buildPreviewPlan(
            clips = f.clips, cues = f.cues, candidate = f.head, quoteText = f.secondLine.displayText,
            anchor = QuoteInsertAnchor.SentenceEnd(2L, 5_000L), rangeStartMs = 0L, rangeEndMs = 4_000L,
            readableFiles = f.readable
        )
        assertEquals(2_000L, preview.beforePlayMs)   // 本句收尾 3–5s
        assertEquals(4_000L, preview.selectedPlayMs) // 选中范围 0–4s
        assertEquals(2_000L, preview.afterPlayMs)    // 本句后续 5–7s
        assertEquals(8_000L, preview.totalPlayMs)
        assertEquals(listOf(2L, -1L, 2L), preview.sequence.map { it.id })
        assertEquals(-1L, preview.selectedClip.id)
        assertEquals(plan.incrementMs, preview.selectedPlayMs)
        assertEquals(plan.incrementMs, plan.afterDurationMs - plan.beforeDurationMs)
        // 分割点微调后，分割前后时长之和不变（速度 1.0 时即句尾 5000ms）
        assertEquals(5_000L, plan.splitMs)
    }

    @Test
    fun unreliableSentenceEndRequiresChosenAnchorAndNearestCutInsertsWithoutSplitting() {
        // 原话片段末尾 5400ms → 第二句句尾 5000ms 距片段末尾不足 0.5s：不可安全分割
        val f = acceptanceFixture(sourceTrimEnd = 5_400L)
        val secondLine = f.lines.first { it.key == "cue:22" }
        assertFalse(secondLine.splitPossible)
        assertNull(secondLine.defaultAnchor())
        val reason = QuotePictureEngine.unavailableAnchorReason(secondLine)!!
        assertTrue(reason, reason.contains("不足 0.5 秒"))

        // 默认没有锚点：确认前的校验必须要求选点，不能静默改用最近剪切点
        val withoutAnchor = f.draft.copy(anchor = null)
        assertEquals(QuoteRejection.ANCHOR_REQUIRED, rejection(validate(f, withoutAnchor)))
        // 仍传句尾锚点：句尾已不可安全分割
        val staleSentenceEnd = f.draft.copy(anchor = QuoteInsertAnchor.SentenceEnd(2L, 5_000L))
        assertEquals(QuoteRejection.SENTENCE_END_UNSAFE, rejection(validate(f, staleSentenceEnd)))

        // 用户点选最近剪切点（本段末尾）：不分割、不改任何既有片段字段，只在原话段后新增裁剪引用
        val nearestDraft = reanchor(f.draft, f.clips, QuoteInsertAnchor.AfterClip(2L))
        val plan = validPlan(validate(f, nearestDraft))
        assertNull(plan.splitMs)
        assertNull(plan.sourceLeft)
        assertNull(plan.sourceRight)
        assertTrue(plan.sourceCuesAfterLeft.map { it.id } == plan.sourceCuesBefore.map { it.id })
        assertTrue(plan.existingUpdates.none { it.id == 2L })
        assertTrue(plan.existingUpdates.none { it.id == 1L })
        assertEquals(listOf(3L), plan.existingUpdates.map { it.id })
        assertEquals(3, plan.existingUpdates.first().timelineOrder)
        val after = QuotePictureEngine.simulatedAfterClips(plan)
        assertEquals(listOf(1L, 2L, -1L, 3L), after.map { it.id })
        assertEquals(f.source, after.first { it.id == 2L })
        assertEquals(4_000L, plan.incrementMs)
        val preview = QuotePictureEngine.buildPreviewPlan(
            clips = f.clips, cues = f.cues, candidate = f.head, quoteText = f.secondLine.displayText,
            anchor = QuoteInsertAnchor.AfterClip(2L), rangeStartMs = 0L, rangeEndMs = 4_000L
        )
        assertEquals(2_000L, preview.beforePlayMs) // 原话片段收尾 3400–5400
        assertEquals(4_000L, preview.selectedPlayMs)
        assertEquals(2_000L, preview.afterPlayMs)  // 后续片段开头 0–2000
        assertEquals(plan.incrementMs, preview.selectedPlayMs)

        // 「另选插入点」：在后续片段之后插入
        val afterTail = validPlan(validate(f, reanchor(f.draft, f.clips, QuoteInsertAnchor.AfterClip(3L))))
        assertEquals(listOf(1L, 2L, 3L, -1L), QuotePictureEngine.simulatedAfterClips(afterTail).map { it.id })
        assertEquals("片尾", QuotePictureEngine.anchorLabel(QuoteInsertAnchor.TimelineEnd, secondLine, f.clips))
    }

    @Test
    fun clipLevelDraftWithoutTimecodeRequiresChosenAnchor() {
        val head = qClip(1, filePath = "/tmp/window.mp4", durationMs = 4_000, timelineOrder = 0, visualTags = "窗边", subtitleDraft = "片头窗边")
        val source = qClip(2, filePath = "/tmp/talk.mp4", durationMs = 6_000, timelineOrder = 1, voiceNote = "只有场记：我坐的那排没看到插座")
        val clips = listOf(head, source)
        val lines = QuotePictureEngine.buildLines(clips, emptyList())
        val clipLevel = lines.first { it.key == "clip:2" }
        assertEquals(QuoteLineKind.CLIP_LEVEL, clipLevel.kind)
        assertNull(clipLevel.defaultAnchor())
        assertTrue(QuotePictureEngine.unavailableAnchorReason(clipLevel)!!.contains("片段级"))
        val choices = QuotePictureEngine.anchorChoices(clipLevel, clips)
        assertTrue(choices.none { it.isSentenceEnd })
        assertTrue(choices.first().isNearestCut)
        assertEquals("本段末尾（片段级）", choices.first().label)

        val index = QuotePictureEngine.buildSearchIndex(clips = clips)
        val candidate = QuotePictureEngine.buildCandidates(index, source, "窗边").first { it.clipId == 1L }
        val readable = setOf("/tmp/window.mp4", "/tmp/talk.mp4")
        // 未选插入点
        val noAnchor = QuotePictureEngine.buildDraft(1L, clips, clipLevel, null, candidate, 0, 4_000, "窗边")
        assertEquals(
            QuoteRejection.ANCHOR_REQUIRED,
            rejection(QuotePictureEngine.validateDraft(noAnchor, 1L, project(), clips, emptyList()) { it in readable })
        )
        // 片段级不能按句尾分割
        val sentenceEnd = noAnchor.copy(anchor = QuoteInsertAnchor.SentenceEnd(2L, 2_000L))
        assertEquals(
            QuoteRejection.SENTENCE_END_UNSAFE,
            rejection(QuotePictureEngine.validateDraft(sentenceEnd, 1L, project(), clips, emptyList()) { it in readable })
        )
        // 用户选「本段末尾」
        val chosen = reanchor(noAnchor, clips, QuoteInsertAnchor.AfterClip(2L))
        val plan = validPlan(QuotePictureEngine.validateDraft(chosen, 1L, project(), clips, emptyList()) { it in readable })
        assertNull(plan.splitMs)
        assertEquals(listOf(1L, 2L, -1L), QuotePictureEngine.simulatedAfterClips(plan).map { it.id })
        // 片段级候选无时间码草稿：新引用沿用候选字幕草稿
        assertEquals("片头窗边", plan.newReference.subtitleDraft)
        assertEquals(4_000L, plan.incrementMs)
    }

    @Test
    fun variableSpeedSourceKeepsDurationIncrementEqualToPreview() {
        // 原话片段 1.4×（0–7s，播放 5000ms），句尾 4500ms 需要微调到 4501ms 才不丢 1ms；候选 1.5×、选中 3s（播放 2000ms）
        val source = qClip(1, filePath = "/tmp/talk.mp4", durationMs = 7_000, timelineOrder = 0, speed = 1.4f, voiceNote = "窗边自习")
        val candidate = qClip(2, filePath = "/tmp/window.mp4", durationMs = 6_000, timelineOrder = 1, speed = 1.5f, visualTags = "窗边")
        val clips = listOf(source, candidate)
        val cues = listOf(qCue(41, 1, 3_000, 4_500, "窗边自习"))
        val lines = QuotePictureEngine.buildLines(clips, cues)
        val line = lines.first { it.key == "cue:41" }
        assertTrue(line.splitPossible)
        val index = QuotePictureEngine.buildSearchIndex(clips = clips, cues = cues)
        val cand = QuotePictureEngine.buildCandidates(index, source, "窗边").first { it.clipId == 2L }
        val readable = setOf("/tmp/talk.mp4", "/tmp/window.mp4")
        val draft = QuotePictureEngine.buildDraft(1L, clips, line, line.defaultSentenceEndAnchor, cand, 0, 3_000, "窗边")
        val plan = validPlan(QuotePictureEngine.validateDraft(draft, 1L, project(), clips, cues) { it in readable })

        assertEquals(4_501L, plan.splitMs)
        assertEquals(3_000L, plan.newReference.trimEndMs)
        // 原片段播放时长不变：前后两段之和 == 5000ms；采用前总时长 = 5000 + 候选原片段 4000
        assertEquals(9_000L, plan.beforeDurationMs)
        val after = QuotePictureEngine.simulatedAfterClips(plan)
        assertEquals(listOf(1L, -1L, -2L, 2L), after.map { it.id })
        assertEquals(5_000L + 2_000L + 4_000L, plan.afterDurationMs)
        assertEquals(2_000L, plan.incrementMs)
        assertEquals(2_000L, plan.newReferencePlayDurationMs)
        val preview = QuotePictureEngine.buildPreviewPlan(
            clips = clips, cues = cues, candidate = candidate, quoteText = line.displayText,
            anchor = QuoteInsertAnchor.SentenceEnd(1L, 4_500L), rangeStartMs = 0L, rangeEndMs = 3_000L, readableFiles = readable
        )
        assertEquals(2_000L, preview.selectedPlayMs)
        assertEquals(plan.incrementMs, preview.selectedPlayMs)
        assertEquals(4_501L, preview.beforeClip!!.trimEndMs)
        assertEquals(4_501L, preview.afterClip!!.trimStartMs)

        // 纯函数：微调后分割前后播放时长之和等于原片段
        val window = QuotePictureEngine.effectiveWindow(source)!!
        val adjusted = QuotePictureEngine.adjustSplitForDuration(window, 4_500L, 1.4f)
        assertEquals(4_501L, adjusted)
        assertEquals(
            QuotePictureEngine.playDurationMs(window.startMs, window.endMs, 1.4f),
            QuotePictureEngine.playDurationMs(window.startMs, adjusted, 1.4f) +
                QuotePictureEngine.playDurationMs(adjusted, window.endMs, 1.4f)
        )
    }

    // ------------------------------------------------------------------
    // 5) 提交前重新核对
    // ------------------------------------------------------------------

    @Test
    fun validateRejectsStaleProjectQuoteLockNeighborsRangeAndMedia() {
        val f = acceptanceFixture()
        validPlan(validate(f)) // 基线有效

        // 工程 / 跨工程
        assertEquals(QuoteRejection.PROJECT_MISSING, rejection(validate(f, project = null)))
        assertEquals(QuoteRejection.PROJECT_SWITCHED, rejection(validate(f, requestedProjectId = 9L)))
        // 原话被编辑
        val editedCues = f.cues.map { if (it.id == 22L) it.copy(textZh = "窗边挺适合自习！") else it }
        assertEquals(QuoteRejection.QUOTE_CHANGED, rejection(validate(f, cues = editedCues)))
        val editedRange = f.cues.map { if (it.id == 22L) it.copy(endMs = 5_200L) else it }
        assertEquals(QuoteRejection.QUOTE_CHANGED, rejection(validate(f, cues = editedRange)))
        val deletedCue = f.cues.filter { it.id != 22L }
        assertEquals(QuoteRejection.QUOTE_CHANGED, rejection(validate(f, cues = deletedCue)))
        // 锁定状态：原话片段锁定
        val lockedClips = f.clips.map { if (it.id == 2L) it.copy(userLocked = true) else it }
        assertEquals(QuoteRejection.SOURCE_LOCKED, rejection(validate(f, clips = lockedClips)))
        // 句子被剪掉
        val cutAwayClips = f.clips.map { if (it.id == 2L) it.copy(trimEndMs = 2_500L) else it }
        assertEquals(QuoteRejection.QUOTE_CUT_AWAY, rejection(validate(f, clips = cutAwayClips)))
        // 相邻片段变化：源片段后插入了一段
        val inserted = f.clips.first { it.id == 2L }.copy(id = 4L, filePath = "/tmp/extra.mp4", timelineOrder = 2, voiceNote = "新插入")
        val neighborClips = listOf(f.head, f.source, inserted, f.tail.copy(timelineOrder = 3))
        assertEquals(QuoteRejection.NEIGHBORS_CHANGED, rejection(validate(f, clips = neighborClips)))
        // 移动片段（源片段移到最后）：前邻变了
        val moved = listOf(
            f.head,
            f.tail.copy(timelineOrder = 1),
            f.source.copy(timelineOrder = 2)
        )
        assertEquals(QuoteRejection.NEIGHBORS_CHANGED, rejection(validate(f, clips = moved)))
        // 工程时间线指纹变化（相邻片段与句尾都不变）：后续片段裁剪被改
        val otherTrim = f.clips.map { if (it.id == 3L) it.copy(trimStartMs = 500L) else it }
        assertEquals(QuoteRejection.PROJECT_CHANGED, rejection(validate(f, clips = otherTrim)))
        // 变速（与句尾无关的后续片段变速）→ 工程时间线已变化
        val otherSpeed = f.clips.map { if (it.id == 3L) it.copy(speed = 1.5f) else it }
        assertEquals(QuoteRejection.PROJECT_CHANGED, rejection(validate(f, clips = otherSpeed)))

        // 插入点
        assertEquals(QuoteRejection.ANCHOR_REQUIRED, rejection(validate(f, f.draft.copy(anchor = null))))
        val unsafeClips = f.clips.map { if (it.id == 2L) it.copy(trimEndMs = 5_400L) else it }
        assertEquals(
            QuoteRejection.SENTENCE_END_UNSAFE,
            rejection(validate(f, f.draft, clips = unsafeClips))
        )
        val wrongSplit = f.draft.copy(anchor = QuoteInsertAnchor.SentenceEnd(2L, 4_999L))
        assertEquals(QuoteRejection.SENTENCE_END_UNSAFE, rejection(validate(f, wrongSplit)))
        val tailRemoved = f.clips.filter { it.id != 3L }
        val anchorAtRemoved = f.draft.copy(anchor = QuoteInsertAnchor.AfterClip(3L))
        assertEquals(QuoteRejection.ANCHOR_CHANGED, rejection(validate(f, anchorAtRemoved, clips = tailRemoved)))

        // 候选
        assertEquals(QuoteRejection.CANDIDATE_MISSING, rejection(validate(f, f.draft.copy(candidateClipId = 999L))))
        val crossProjectClips = f.clips + qClip(50, projectId = 2L, filePath = "/other/window.mp4", visualTags = "窗边")
        assertEquals(
            QuoteRejection.CANDIDATE_MISSING,
            rejection(validate(f, f.draft.copy(candidateClipId = 50L), clips = crossProjectClips))
        )
        assertEquals(
            QuoteRejection.CANDIDATE_IS_SOURCE,
            rejection(validate(f, f.draft.copy(candidateClipId = 2L)))
        )
        assertEquals(
            QuoteRejection.CANDIDATE_UNREADABLE,
            rejection(validate(f, readable = setOf("/tmp/talk.mp4", "/tmp/next.mp4")))
        )
        // 有效范围
        assertEquals(QuoteRejection.RANGE_INVALID, rejection(validate(f, f.draft.copy(rangeStartMs = 3_700L, rangeEndMs = 4_000L))))
        assertEquals(QuoteRejection.RANGE_INVALID, rejection(validate(f, f.draft.copy(rangeEndMs = 4_001L))))
        assertEquals(QuoteRejection.RANGE_INVALID, rejection(validate(f, f.draft.copy(rangeStartMs = -1L))))
        // 原话源文件不可读
        assertEquals(
            QuoteRejection.SOURCE_UNREADABLE,
            rejection(validate(f, readable = setOf("/tmp/window.mp4", "/tmp/next.mp4")))
        )

        // 英文原话 + 英文关键词候选可正常校验
        val enHead = qClip(1, filePath = "/tmp/window_en.mp4", durationMs = 4_000, timelineOrder = 0, visualTags = "window socket", subtitleDraft = "Window corner")
        val enSource = qClip(2, filePath = "/tmp/talk_en.mp4", durationMs = 6_000, timelineOrder = 1)
        val enCues = listOf(qCue(61, 2, 500, 2_500, "", "The window seat is good for studying"))
        val enLines = QuotePictureEngine.buildLines(listOf(enHead, enSource), enCues)
        val enLine = enLines.first { it.key == "cue:61" }
        assertEquals("The window seat is good for studying", enLine.displayText)
        assertTrue(enLine.splitPossible)
        val enIndex = QuotePictureEngine.buildSearchIndex(clips = listOf(enHead, enSource), cues = enCues)
        val enCand = QuotePictureEngine.buildCandidates(enIndex, enSource, "window studying", setOf("/tmp/window_en.mp4", "/tmp/talk_en.mp4")).first()
        assertEquals(1L, enCand.clipId)
        assertEquals(QuoteMatchSource.TAG, enCand.matchSources.first { it == QuoteMatchSource.TAG })
        val enDraft = QuotePictureEngine.buildDraft(1L, listOf(enHead, enSource), enLine, enLine.defaultSentenceEndAnchor, enCand, 0, 4_000, "window studying")
        val enPlan = validPlan(
            QuotePictureEngine.validateDraft(enDraft, 1L, project(), listOf(enHead, enSource), enCues) { it in setOf("/tmp/window_en.mp4", "/tmp/talk_en.mp4") }
        )
        assertEquals("The window seat is good for studying", enPlan.draft.quoteDisplayText)
        assertEquals(QuoteInsertAnchor.SentenceEnd(2L, 2_500L), enPlan.anchor)
        // 英文候选有新引用；分割后半段时间 2500–6000
        assertEquals(2_500L, enPlan.sourceRight!!.trimStartMs)
        assertEquals(6_000L, enPlan.sourceRight!!.trimEndMs)
    }

    @Test
    fun sourceLockedOrCutAwayAlsoAppliesWhenQuoteIsClipLevel() {
        val clips = listOf(
            qClip(1, filePath = "/tmp/window.mp4", durationMs = 4_000, timelineOrder = 0, visualTags = "窗边"),
            qClip(2, filePath = "/tmp/voice.mp4", durationMs = 4_000, timelineOrder = 1, voiceNote = "片段级口述")
        )
        val lines = QuotePictureEngine.buildLines(clips, emptyList())
        val line = lines.first { it.key == "clip:2" }
        val candidate = QuotePictureEngine.buildCandidates(QuotePictureEngine.buildSearchIndex(clips = clips), clips[1], "窗边").first()
        val draft = QuotePictureEngine.buildDraft(1L, clips, line, QuoteInsertAnchor.AfterClip(2L), candidate, 0, 4_000, "窗边")
        val readable = setOf("/tmp/window.mp4", "/tmp/voice.mp4")
        validPlan(QuotePictureEngine.validateDraft(draft, 1L, project(), clips, emptyList()) { it in readable })
        // 原话文本被覆盖 → QUOTE_CHANGED
        val edited = clips.map { if (it.id == 2L) it.copy(voiceNote = "被改过的口述") else it }
        assertEquals(QuoteRejection.QUOTE_CHANGED, rejection(QuotePictureEngine.validateDraft(draft, 1L, project(), edited, emptyList()) { it in readable }))
        // 原话片段被排除 → QUOTE_CUT_AWAY
        val excluded = clips.map { if (it.id == 2L) it.copy(includeInEdit = false) else it }
        assertEquals(QuoteRejection.QUOTE_CUT_AWAY, rejection(QuotePictureEngine.validateDraft(draft, 1L, project(), excluded, emptyList()) { it in readable }))
        // 片段新增了带时间码字幕 → 原话条目类型已变化 → QUOTE_CHANGED
        val timed = listOf(qCue(70, 2, 0, 1_000, "新字幕"))
        assertEquals(QuoteRejection.QUOTE_CHANGED, rejection(QuotePictureEngine.validateDraft(draft, 1L, project(), clips, timed) { it in readable }))
    }

    @Test
    fun searchSessionDropsStaleResultsAfterSwitchOrKeywordEdit() {
        val session = QuoteSearchSession()
        val token1 = session.begin("窗边")
        assertTrue(session.isSearching)
        session.cancelAndClear()
        assertFalse(session.isSearching)
        assertEquals("", session.query)
        assertFalse(session.accept(token1, "窗边", "旧结果"))

        val token2 = session.begin("窗边")
        val token3 = session.begin("插座")
        assertFalse(session.accept(token2, "窗边", "旧查询结果"))
        assertFalse(session.accept(token3, "窗边", "查询文本不一致"))
        assertTrue(session.accept(token3, "插座", "新结果"))
        assertFalse(session.isSearching)

        val token4 = session.begin("窗边")
        session.fail(token4)
        assertFalse(session.isSearching)
        val token5 = session.begin("自习")
        session.fail(token4) // 旧令牌失败不清新查询状态
        assertTrue(session.isSearching)
        assertTrue(session.accept(token5, "自习", emptyList<Any>()))
    }

    @Test
    fun sharedSourceFileHelperProtectsSplitAndReferenceClips() {
        val f = acceptanceFixture()
        val plan = validPlan(validate(f))
        val after = QuotePictureEngine.simulatedAfterClips(plan)
        val left = after.first { it.id == 2L }
        val right = after.first { it.id == -2L }
        val reference = after.first { it.id == -1L }
        val head = after.first { it.id == 1L }
        assertTrue(QuotePictureEngine.isSharedByOtherReference(after, left))
        assertTrue(QuotePictureEngine.isSharedByOtherReference(after, right))
        assertTrue(QuotePictureEngine.isSharedByOtherReference(after, reference))
        assertTrue(QuotePictureEngine.isSharedByOtherReference(after, head))
        assertFalse(QuotePictureEngine.isSharedByOtherReference(after, qClip(99, filePath = "/tmp/unique.mp4")))
        assertFalse(QuotePictureEngine.isSharedByOtherReference(after, qClip(98, filePath = "")))
        // 引用关系里至少有两个片段共享同一路径（片头原引用 + 新引用；原话前半 + 后半）
        assertEquals(2, after.count { it.filePath == "/tmp/window.mp4" })
        assertEquals(2, after.count { it.filePath == "/tmp/talk.mp4" })
    }

    @Test
    fun constantsMatchTimelineSemantics() {
        assertEquals("INSERT_AFTER_QUOTE_ADDS_DURATION", QuoteSemantics.INSERT_AFTER_QUOTE)
        assertEquals(1, QuoteSemantics.VERSION)
        assertEquals(3, QuoteSemantics.MAX_CANDIDATES)
        assertEquals(2_000L, QuoteSemantics.PREVIEW_CONTEXT_MS)
        assertEquals(QuotePreviewMode.SEQUENCE, QuotePreviewMode.entries.first())
        assertNotNull(QuoteLineKind.entries.firstOrNull { it.name == "TIMED_CUE" })
    }
}
