package com.cuelens.app

import com.cuelens.app.cloud.RightsReceiptBuilder
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.RightsAttributionReceipt
import com.cuelens.app.model.SharingScope
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.share.ReviewTemplate
import com.cuelens.app.share.ShareReviewInput
import com.cuelens.app.share.ShareReviewLogic
import com.cuelens.app.share.ShareReviewQuote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.TimeZone

/**
 * 「分享回顾长图」纯逻辑（[ShareReviewLogic]）的 JVM 单元测试：
 * 覆盖加权文本度量与裁剪、文件命名、真实文本口径（口述 / 字幕）、仅已核对事实、章节与日期时长、
 * AI 声明与权益说明摘要、演示数据标注与版面计划（含各分区溢出 / 截断标记）。
 */
class ShareReviewLogicTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    private val shootAt: Long = Instant.parse("2026-12-19T04:00:00Z").toEpochMilli()

    // ---------------------------------------------------------------------
    // 测试数据构造
    // ---------------------------------------------------------------------

    private fun clip(
        id: Long,
        order: Int = id.toInt(),
        include: Boolean = true,
        durationMs: Long = 4_000L,
        trimStart: Long = 0L,
        trimEnd: Long = 0L,
        speed: Float = 1f,
        subtitleDraft: String = "",
        voiceNote: String = "",
        voiceoverText: String = "",
        selectionReason: String = "待叙事编排",
        locationHint: String = "",
        capturedAt: Long = shootAt + id * 1_000L,
        mediaSourceType: String = "CAMERA_VIDEO"
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/cuelens_share_test_$id.mp4",
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 88,
        exposureScore = 86,
        stabilityScore = 90,
        engineTag = "TEST",
        voiceNote = voiceNote,
        locationHint = locationHint,
        capturedAt = capturedAt,
        timelineOrder = order,
        includeInEdit = include,
        selectionReason = selectionReason,
        subtitleDraft = subtitleDraft,
        voiceoverText = voiceoverText,
        trimStartMs = trimStart,
        trimEndMs = trimEnd,
        speed = speed,
        mediaSourceType = mediaSourceType
    )

    private fun fact(
        label: String,
        value: String,
        verified: Boolean,
        category: String = "OTHER"
    ): FactCheckEntity = FactCheckEntity(
        projectId = 1L,
        category = category,
        label = label,
        valueText = value,
        verified = verified
    )

    private fun cue(
        clipId: Long,
        startMs: Long,
        endMs: Long,
        zh: String
    ): SubtitleCueEntity = SubtitleCueEntity(
        projectId = 1L,
        clipId = clipId,
        startMs = startMs,
        endMs = endMs,
        textZh = zh
    )

    private fun chapter(
        id: String,
        title: String,
        startMs: Long,
        endMs: Long,
        source: ChapterSource = ChapterSource.EDGE_RULE
    ): StoryChapter = StoryChapter(
        id = id,
        title = title,
        startMs = startMs,
        endMs = endMs,
        source = source,
        reason = "测试"
    )

    private fun project(
        title: String = "街角咖啡探店",
        isDemoData: Boolean = false,
        createdAt: Long = shootAt,
        sharingScope: String = "PUBLIC",
        bgmTrack: String = "CAFE_LOFI",
        customBgmPath: String = "",
        customBgmName: String = "",
        blurPasserbyFaces: Boolean = true
    ): ProjectEntity = ProjectEntity(
        id = 1L,
        title = title,
        templateName = "FOOD_EXPLORE",
        userIntent = "记录街角咖啡",
        createdAt = createdAt,
        sharingScope = sharingScope,
        bgmTrack = bgmTrack,
        customBgmPath = customBgmPath,
        customBgmName = customBgmName,
        blurPasserbyFaces = blurPasserbyFaces,
        isDemoData = isDemoData
    )

    private fun receipt(
        p: ProjectEntity = project(),
        clips: List<ClipEntity> = listOf(clip(1), clip(2), clip(3)),
        facts: List<FactCheckEntity> = listOf(
            fact("口述价格", "18元", verified = true, category = "PRICE"),
            fact("拍摄地点", "街角咖啡", verified = true, category = "PLACE"),
            fact("待核对项", "20元", verified = false, category = "PRICE")
        )
    ): RightsAttributionReceipt = RightsReceiptBuilder.buildReceipt(
        project = p,
        clips = clips,
        facts = facts,
        motions = emptyList(),
        sfx = emptyList(),
        cues = emptyList(),
        aiDisclosureEnabled = true
    )

    private fun fullInput(
        title: String = "街角咖啡探店",
        isDemo: Boolean = false,
        clips: List<ClipEntity> = listOf(
            clip(1, order = 0, subtitleDraft = "推门进来，暖色灯光很舒服。"),
            clip(2, order = 1, voiceNote = "这杯拿铁18元，奶泡比较细。"),
            clip(3, order = 2, subtitleDraft = "窗边光线很舒服，适合慢慢坐。")
        ),
        facts: List<FactCheckEntity> = listOf(
            fact("口述价格", "18元", verified = true, category = "PRICE"),
            fact("拍摄地点", "街角咖啡", verified = true, category = "PLACE"),
            fact("体验描述", "奶泡细腻", verified = true, category = "OTHER"),
            fact("待核对项", "20元", verified = false, category = "PRICE")
        ),
        chapters: List<StoryChapter> = listOf(
            chapter("c1", "街角环境全景", 0L, 4_000L),
            chapter("c2", "推门入座", 4_000L, 8_000L),
            chapter("c3", "拿铁与价格", 8_000L, 12_000L)
        ),
        cues: List<SubtitleCueEntity> = emptyList(),
        receipt: RightsAttributionReceipt? = null
    ): ShareReviewInput = ShareReviewInput(
        projectTitle = title,
        isDemoData = isDemo,
        projectCreatedAtMs = shootAt,
        clips = clips,
        facts = facts,
        chapters = chapters,
        subtitleCues = cues,
        receipt = receipt ?: RightsReceiptBuilder.buildReceipt(
            project = project(),
            clips = clips,
            facts = facts,
            motions = emptyList(),
            sfx = emptyList(),
            cues = cues,
            aiDisclosureEnabled = true
        ),
        aiDisclosureEnabled = true,
        hasValidKey = false
    )

    // ---------------------------------------------------------------------
    // 文本度量与裁剪
    // ---------------------------------------------------------------------

    @Test
    fun `weightedUnits counts ascii as one and CJK punctuation emoji as two`() {
        assertEquals(0, ShareReviewLogic.weightedUnits(""))
        assertEquals(7, ShareReviewLogic.weightedUnits("CueLens"))
        assertEquals(8, ShareReviewLogic.weightedUnits("街角咖啡"))
        // emoji 按码点记 2（不按 UTF-16 代理项重复计数）
        assertEquals(8, ShareReviewLogic.weightedUnits("开拍🎬好"))
        assertEquals(9, ShareReviewLogic.weightedUnits("16:9 画幅"))
    }

    @Test
    fun `truncateToUnits normalizes whitespace and keeps text within budget`() {
        assertEquals("街角 咖啡 探店", ShareReviewLogic.truncateToUnits("  街角\n咖啡\t\t探店  ", 40))
        assertEquals("", ShareReviewLogic.truncateToUnits("   ", 10))
        assertEquals("", ShareReviewLogic.truncateToUnits("任何文本", 0))
        assertEquals("", ShareReviewLogic.truncateToUnits("任何文本", -5))
        // 预算只够省略号本身时返回省略号，连省略号都放不下时返回空串
        assertEquals("…", ShareReviewLogic.truncateToUnits("超长文本", 2))
        assertEquals("", ShareReviewLogic.truncateToUnits("超长文本", 1))
    }

    @Test
    fun `truncateToUnits cuts long Chinese text with ellipsis and drops trailing punctuation`() {
        val longText = "这是一段很长的中文标题，用来测试裁剪逻辑。"
        val cut = ShareReviewLogic.truncateToUnits(longText, 12)
        assertEquals("这是一段很…", cut)
        assertEquals(12, ShareReviewLogic.weightedUnits(cut))
        assertTrue(cut.endsWith("…"))

        // 截断点恰好落在逗号后：去掉悬空逗号再补省略号
        val punctCut = ShareReviewLogic.truncateToUnits("你好，世界", 8)
        assertEquals("你好…", punctCut)
        assertEquals(6, ShareReviewLogic.weightedUnits(punctCut))

        // 刚好放得下时不裁剪
        assertEquals("你好，世界", ShareReviewLogic.truncateToUnits("你好，世界", 10))
    }

    @Test
    fun `truncateToUnits respects half width budget and never splits surrogate pairs`() {
        // 预算 6：可放下「开拍」（4）+ 省略号（2）；再放入 emoji 会超预算，因此在 emoji 前截断
        val emojiCut = ShareReviewLogic.truncateToUnits("开拍🎬好", 6)
        assertEquals("开拍…", emojiCut)
        assertEquals(6, ShareReviewLogic.weightedUnits(emojiCut))

        // 预算 4：放下 1 个 emoji（2）+ 省略号（2），不会拆开代理对
        val emojiOnly = ShareReviewLogic.truncateToUnits("🎬🎬🎬", 4)
        assertEquals("🎬…", emojiOnly)
        val codePoints = emojiOnly.codePoints().toArray()
        assertTrue(codePoints.all { Character.isValidCodePoint(it) && it !in 0xD800..0xDFFF })
        assertEquals(4, ShareReviewLogic.weightedUnits(emojiOnly))

        val asciiCut = ShareReviewLogic.truncateToUnits("abcdefghijklmnopqrstuvwxyz", 10)
        assertEquals("abcdefgh…", asciiCut)
        assertEquals(10, ShareReviewLogic.weightedUnits(asciiCut))
    }

    @Test
    fun `cleanRealText strips only leading demo markers`() {
        assertEquals("拿铁18元", ShareReviewLogic.cleanRealText("[演示数据] 拿铁18元"))
        assertEquals("拿铁18元", ShareReviewLogic.cleanRealText("【演示数据】拿铁18元"))
        assertEquals("拿铁18元", ShareReviewLogic.cleanRealText("演示数据 · 拿铁18元"))
        // 正文中自然出现的「演示数据」不被误删
        assertEquals("演示数据很好喝", ShareReviewLogic.cleanRealText("演示数据很好喝"))
        assertEquals("第一行 第二行", ShareReviewLogic.cleanRealText("[演示数据] 第一行\n第二行"))
    }

    // ---------------------------------------------------------------------
    // 文件命名
    // ---------------------------------------------------------------------

    @Test
    fun `safeFileToken keeps Chinese letters digits and normalizes reserved characters`() {
        assertEquals("街角咖啡_探店_2026", ShareReviewLogic.safeFileToken(" 街角咖啡/探店 2026! ", 16))
        assertEquals("a_b_c", ShareReviewLogic.safeFileToken("a//b  c", 16))
        assertEquals("街角咖啡", ShareReviewLogic.safeFileToken("街角咖啡探店记录", 4))
        assertEquals("cuelens", ShareReviewLogic.safeFileToken("  !!!  "))
        assertEquals("cuelens", ShareReviewLogic.safeFileToken(""))
        assertEquals("A1_b2", ShareReviewLogic.safeFileToken("A1_b2", 16))
    }

    @Test
    fun `gallery prefix and share cache names carry title template and timestamp`() {
        val prefix = ShareReviewLogic.buildGalleryImageNamePrefix("街角咖啡探店", ReviewTemplate.FILM)
        assertEquals("CueLens_Review_街角咖啡探店_FILM", prefix)

        val shareName = ShareReviewLogic.buildShareCacheFileName("街角咖啡/探店", ReviewTemplate.NIGHT, 1766_000_000_000L)
        assertEquals("share_review_街角咖啡_探店_NIGHT_1766000000000.jpg", shareName)
        assertTrue(shareName.endsWith(".jpg"))
        assertFalse(shareName.contains("/"))
        assertFalse(shareName.contains(":"))
    }

    @Test
    fun `review template fromNameSafe falls back to magazine`() {
        assertEquals(ReviewTemplate.MAGAZINE, ReviewTemplate.fromNameSafe(null))
        assertEquals(ReviewTemplate.MAGAZINE, ReviewTemplate.fromNameSafe("UNKNOWN"))
        assertEquals(ReviewTemplate.FILM, ReviewTemplate.fromNameSafe("FILM"))
        assertEquals(ReviewTemplate.NIGHT, ReviewTemplate.fromNameSafe("NIGHT"))
        assertEquals(3, ReviewTemplate.entries.size)
    }

    // ---------------------------------------------------------------------
    // 真实文本提取（口述金句 / 字幕摘句）
    // ---------------------------------------------------------------------

    @Test
    fun `extractQuotes uses only real voice note subtitle draft and timed subtitle text`() {
        val clips = listOf(
            clip(
                id = 1L,
                order = 2,
                include = true,
                subtitleDraft = "第二段字幕草稿",
                voiceNote = "[演示数据] 现场口述原话",
                voiceoverText = "AI 配音稿不应出现",
                selectionReason = "选镜理由不应出现",
                locationHint = "定位提示不应出现"
            ),
            clip(
                id = 2L,
                order = 1,
                include = true,
                subtitleDraft = "第一段字幕草稿",
                voiceNote = "第一段口述原话"
            ),
            clip(
                id = 3L,
                order = 0,
                include = false,
                subtitleDraft = "已排除片段字幕",
                voiceNote = "已排除片段口述"
            )
        )
        val cues = listOf(
            cue(clipId = 2L, startMs = 2_000L, endMs = 2_800L, zh = "第二句时间轴字幕"),
            cue(clipId = 2L, startMs = 100L, endMs = 900L, zh = "第一句时间轴字幕"),
            cue(clipId = 3L, startMs = 0L, endMs = 500L, zh = "已排除片段的时间轴字幕")
        )

        val quotes = ShareReviewLogic.extractQuotes(clips, cues, maxCount = 10, maxUnits = 60)
        assertEquals(
            listOf(
                ShareReviewQuote.KIND_SUBTITLE to "第一句时间轴字幕",
                ShareReviewQuote.KIND_SUBTITLE to "第二句时间轴字幕",
                ShareReviewQuote.KIND_SUBTITLE to "第一段字幕草稿",
                ShareReviewQuote.KIND_VOICE to "第一段口述原话",
                ShareReviewQuote.KIND_SUBTITLE to "第二段字幕草稿",
                ShareReviewQuote.KIND_VOICE to "现场口述原话"
            ),
            quotes.map { it.kind to it.text }
        )
        val joined = quotes.joinToString("|") { it.text }
        listOf("AI 配音稿", "选镜理由", "定位提示", "已排除", "[演示数据]").forEach {
            assertFalse("不应出现：$it", joined.contains(it))
        }
    }

    @Test
    fun `extractQuotes dedupes normalized duplicates and prefers subtitle cue over draft`() {
        val clips = listOf(
            clip(
                id = 1L,
                order = 0,
                subtitleDraft = "拿铁18元，奶泡细腻。",
                voiceNote = "[演示数据] 拿铁18元 奶泡细腻"
            )
        )
        val cues = listOf(cue(1L, 0L, 1_000L, "拿铁18元，奶泡细腻。"))
        val quotes = ShareReviewLogic.extractQuotes(clips, cues)
        assertEquals(1, quotes.size)
        assertEquals(ShareReviewQuote.KIND_SUBTITLE, quotes.first().kind)
        assertEquals("拿铁18元，奶泡细腻。", quotes.first().text)
        assertFalse(quotes.first().truncated)
    }

    @Test
    fun `extractQuotes respects maxCount and marks truncated quotes`() {
        val clips = listOf(
            clip(1L, order = 0, subtitleDraft = "第一句真实字幕文本比较长需要被裁剪掉后半部分"),
            clip(2L, order = 1, subtitleDraft = "第二句真实字幕"),
            clip(3L, order = 2, subtitleDraft = "第三句真实字幕"),
            clip(4L, order = 3, subtitleDraft = "第四句真实字幕")
        )
        val quotes = ShareReviewLogic.extractQuotes(clips, emptyList(), maxCount = 3, maxUnits = 20)
        assertEquals(3, quotes.size)
        assertEquals("第一句真实字幕文本…", quotes.first().text)
        assertTrue(quotes.first().truncated)
        assertFalse(quotes[1].truncated)
        assertTrue(quotes.none { it.text == "第四句真实字幕" })
    }

    @Test
    fun `extractQuotes ignores AI voiceover only clips and empty text`() {
        val clips = listOf(
            clip(1L, order = 0, voiceoverText = "AI 生成旁白", selectionReason = "高分镜头"),
            clip(2L, order = 1, subtitleDraft = "   ", voiceNote = "\n\t")
        )
        assertTrue(ShareReviewLogic.extractQuotes(clips).isEmpty())
        assertTrue(ShareReviewLogic.extractQuotes(emptyList()).isEmpty())
    }

    // ---------------------------------------------------------------------
    // 已核对事实
    // ---------------------------------------------------------------------

    @Test
    fun `extractVerifiedFacts keeps only verified non blank facts and dedupes`() {
        val facts = listOf(
            fact("口述价格", "18元", verified = true, category = "PRICE"),
            fact("口述价格", " 18元 ", verified = true, category = "PRICE"),
            fact("待核对价格", "20元", verified = false, category = "PRICE"),
            fact("空白事实", "   ", verified = true, category = "OTHER"),
            fact("拍摄地点", "街角咖啡", verified = true, category = "PLACE")
        )
        val lines = ShareReviewLogic.extractVerifiedFacts(facts)
        assertEquals(listOf("口述价格" to "18元", "拍摄地点" to "街角咖啡"), lines.map { it.label to it.value })
        assertTrue(lines.none { it.value == "20元" })
        assertFalse(lines.any { it.truncated })
    }

    @Test
    fun `extractVerifiedFacts falls back to category label truncates values and caps count`() {
        val facts = listOf(
            fact("", "18元", verified = true, category = "PRICE"),
            fact("拍摄地点", "一个非常非常长的地点名称需要被裁剪掉一部分内容", verified = true),
            fact("体验一", "奶泡细腻", verified = true),
            fact("体验二", "窗边舒适", verified = true),
            fact("体验三", "第五条不应出现", verified = true)
        )
        val lines = ShareReviewLogic.extractVerifiedFacts(facts, maxCount = 4, maxLabelUnits = 10, maxValueUnits = 16)
        assertEquals(4, lines.size)
        assertEquals("价格/花费", lines.first().label)
        assertEquals("18元", lines.first().value)
        assertTrue(lines[1].value.endsWith("…"))
        assertEquals(16, ShareReviewLogic.weightedUnits(lines[1].value))
        assertTrue(lines[1].truncated)
        assertTrue(lines.none { it.value == "第五条不应出现" })
    }

    // ---------------------------------------------------------------------
    // 章节 / 日期 / 时长
    // ---------------------------------------------------------------------

    @Test
    fun `extractChapters sorts by start time and formats timestamps`() {
        val chapters = listOf(
            chapter("c2", "拿铁与价格", 8_000L, 12_000L),
            chapter("c1", "", 0L, 4_000L, source = ChapterSource.MANUAL),
            chapter("c0", "超长章节小标题需要被裁剪到预算内否则会溢出画面", 4_000L, 8_000L)
        )
        val lines = ShareReviewLogic.extractChapters(chapters, maxCount = 5, maxTitleUnits = 16)
        assertEquals(3, lines.size)
        assertEquals(1, lines[0].index)
        assertEquals("00:00–00:04", lines[0].timeRange)
        assertEquals("未命名章节", lines[0].title)
        assertEquals(ChapterSource.MANUAL.label, lines[0].sourceLabel)
        assertEquals("00:04–00:08", lines[1].timeRange)
        assertTrue(lines[1].title.endsWith("…"))
        assertTrue(lines[1].truncated)
        assertEquals("00:08–00:12", lines[2].timeRange)
        assertEquals("拿铁与价格", lines[2].title)
        assertEquals(3, lines[2].index)
    }

    @Test
    fun `resolveShootTimestampMs prefers earliest included clip then project createdAt`() {
        val input = fullInput(
            clips = listOf(
                clip(1L, order = 0, include = true, capturedAt = shootAt + 5_000L),
                clip(2L, order = 1, include = true, capturedAt = shootAt + 1_000L),
                clip(3L, order = 2, include = false, capturedAt = shootAt - 100_000L)
            )
        )
        assertEquals(shootAt + 1_000L, ShareReviewLogic.resolveShootTimestampMs(input))

        val noIncluded = input.copy(clips = emptyList(), projectCreatedAtMs = shootAt - 7_000L)
        assertEquals(shootAt - 7_000L, ShareReviewLogic.resolveShootTimestampMs(noIncluded))
    }

    @Test
    fun `formatShootDate respects time zone and handles unknown timestamp`() {
        assertEquals("2026-12-19", ShareReviewLogic.formatShootDate(shootAt, utc))
        assertEquals(
            "2026-12-20",
            ShareReviewLogic.formatShootDate(
                Instant.parse("2026-12-19T23:30:00Z").toEpochMilli(),
                TimeZone.getTimeZone("Asia/Shanghai")
            )
        )
        assertEquals("2026-12-19", ShareReviewLogic.formatShootDate(Instant.parse("2026-12-19T23:30:00Z").toEpochMilli(), utc))
        assertEquals("日期未知", ShareReviewLogic.formatShootDate(0L, utc))
        assertEquals("日期未知", ShareReviewLogic.formatShootDate(-1L, utc))
    }

    @Test
    fun `buildMetaLine combines date timeline duration and included clip count`() {
        val clips = listOf(
            clip(1L, order = 0, durationMs = 4_000L, capturedAt = shootAt + 2_000L),
            // 裁剪 1s、2 倍速：播放时长 = max(300, 3000 / 2) = 1500ms
            clip(2L, order = 1, durationMs = 4_000L, trimStart = 500L, trimEnd = 3_500L, speed = 2f, capturedAt = shootAt + 3_000L),
            clip(3L, order = 2, include = false, durationMs = 9_000L)
        )
        val input = fullInput(clips = clips)
        assertEquals("拍摄于 2026-12-19 · 时长 00:06 · 2 段镜头", ShareReviewLogic.buildMetaLine(input, utc))
    }

    // ---------------------------------------------------------------------
    // AI 声明 / 权益说明
    // ---------------------------------------------------------------------

    @Test
    fun `buildAiDisclosureText covers key no-key and disclosure toggle without truncation`() {
        val noKey = ShareReviewLogic.buildAiDisclosureText(aiDisclosureEnabled = true, hasValidKey = false)
        assertTrue(noKey.startsWith("AI 辅助声明："))
        assertTrue(noKey.contains("端侧 AI 辅助"))
        assertTrue(noKey.contains("无云端 Key"))
        assertTrue(noKey.contains("原片与文本不上传"))
        assertFalse(noKey.endsWith("…"))
        assertTrue(ShareReviewLogic.weightedUnits(noKey) <= ShareReviewLogic.MAX_AI_UNITS)

        val withKey = ShareReviewLogic.buildAiDisclosureText(aiDisclosureEnabled = true, hasValidKey = true)
        assertTrue(withKey.contains("已配置云端 Key"))
        assertTrue(withKey.contains("原片不离端"))
        assertFalse(withKey.endsWith("…"))

        val noBadge = ShareReviewLogic.buildAiDisclosureText(aiDisclosureEnabled = false, hasValidKey = false)
        assertTrue(noBadge.contains("成片未开启 AI 角标"))
        assertTrue(noBadge.contains("仍如实标注"))
        assertFalse(noBadge.endsWith("…"))

        val noBadgeKey = ShareReviewLogic.buildAiDisclosureText(aiDisclosureEnabled = false, hasValidKey = true)
        assertFalse(noBadgeKey.endsWith("…"))
        assertTrue(ShareReviewLogic.weightedUnits(noBadgeKey) <= ShareReviewLogic.MAX_AI_UNITS)

        // 极小预算时截断并带省略号
        assertTrue(ShareReviewLogic.buildAiDisclosureText(true, false, maxUnits = 30).endsWith("…"))
    }

    @Test
    fun `buildRightsText summarizes assets bgm scope privacy and fact verification`() {
        val text = ShareReviewLogic.buildRightsText(receipt())
        assertTrue(text.startsWith("权益说明："))
        assertTrue(text.contains("现场实拍 3 段"))
        assertTrue(text.contains("内置原创无版权配乐"))
        assertTrue(text.contains("公开发布"))
        assertTrue(text.contains("路人脱敏已开启"))
        assertTrue(text.contains("事实核对 2/3 项"))
        assertFalse(text.endsWith("…"))
        assertTrue(ShareReviewLogic.weightedUnits(text) <= ShareReviewLogic.MAX_RIGHTS_UNITS)

        val p2 = project(
            title = "导入配乐项目",
            sharingScope = "PRIVATE",
            bgmTrack = "NONE",
            customBgmPath = "/tmp/custom_bgm.mp3",
            customBgmName = "自选配乐",
            blurPasserbyFaces = false
        )
        val customText = ShareReviewLogic.buildRightsText(
            receipt(p = p2, clips = listOf(clip(1, mediaSourceType = "GALLERY_VIDEO")), facts = emptyList())
        )
        assertTrue(customText.contains("相册导入 1 段"))
        assertTrue(customText.contains("外部导入配乐（请确认版权）"))
        assertTrue(customText.contains("私密留档"))
        assertTrue(customText.contains("路人脱敏未开启"))
        assertTrue(customText.contains("事实核对 0/0 项"))
        assertFalse(customText.endsWith("…"))

        val noBgm = ShareReviewLogic.buildRightsText(
            receipt(p = p2.copy(customBgmPath = "", bgmTrack = "NONE"), clips = emptyList(), facts = emptyList())
        )
        assertTrue(noBgm.contains("无启用素材"))
        assertTrue(noBgm.contains("无背景音乐"))
        assertTrue(noBgm.contains("事实核对 0/0 项"))
    }

    @Test
    fun `buildRightsText handles missing receipt and tiny budget`() {
        val fallback = ShareReviewLogic.buildRightsText(null)
        assertTrue(fallback.startsWith("权益说明：素材为本人拍摄或已获授权"))
        assertFalse(fallback.endsWith("…"))
        assertTrue(ShareReviewLogic.buildRightsText(receipt(), maxUnits = 24).endsWith("…"))
    }

    // ---------------------------------------------------------------------
    // 版面计划
    // ---------------------------------------------------------------------

    @Test
    fun `buildPlan for real project assembles all sections without demo markings`() {
        val input = fullInput()
        val plan = ShareReviewLogic.buildPlan(input, ReviewTemplate.MAGAZINE, utc)

        assertEquals(ReviewTemplate.MAGAZINE, plan.template)
        assertEquals("街角咖啡探店", plan.title)
        assertFalse(plan.titleTruncated)
        assertFalse(plan.isDemoData)
        assertNull(plan.demoBadge)
        assertNull(plan.demoNotice)
        assertEquals("2026-12-19", plan.shootDateLabel)
        assertEquals("00:12", plan.durationLabel)
        assertEquals("拍摄于 2026-12-19 · 时长 00:12 · 3 段镜头", plan.metaLine)
        assertEquals(3, plan.clipCount)
        assertEquals(listOf("街角环境全景", "推门入座", "拿铁与价格"), plan.chapters.map { it.title })
        assertEquals("共 3 章", plan.chaptersTrailing)
        assertEquals(0, plan.chaptersOverflow)
        assertEquals(
            listOf("推门进来，暖色灯光很舒服。", "这杯拿铁18元，奶泡比较细。", "窗边光线很舒服，适合慢慢坐。"),
            plan.quotes.map { it.text }
        )
        assertEquals(listOf("字幕", "口述", "字幕"), plan.quotes.map { it.kind })
        // 仅 3 条已核对事实，未核对的「20元」不出现
        assertEquals(listOf("18元", "街角咖啡", "奶泡细腻"), plan.verifiedFacts.map { it.value })
        assertEquals("已核对 3 / 4 项", plan.factsSummary)
        assertEquals(0, plan.factsOverflow)
        assertFalse(plan.aiDisclosureText.endsWith("…"))
        assertTrue(plan.rightsText.contains("事实核对 3/4 项"))
        assertEquals("CueLens 随拍场记 · 端侧生成", plan.footerText)
        assertFalse(plan.truncated)
        assertTrue(plan.verifiedFacts.none { it.value == "20元" })
    }

    @Test
    fun `buildPlan for demo project marks demo badge notice and footer explicitly`() {
        val plan = ShareReviewLogic.buildPlan(fullInput(title = "演示数据 · 街角咖啡小店", isDemo = true), ReviewTemplate.FILM, utc)
        assertTrue(plan.isDemoData)
        assertEquals("演示数据", plan.demoBadge)
        assertNotNull(plan.demoNotice)
        assertTrue(plan.demoNotice!!.contains("演示数据"))
        assertTrue(plan.demoNotice!!.contains("非真实拍摄"))
        assertEquals("演示数据 · 非真实拍摄 · CueLens 端侧生成", plan.footerText)
        assertEquals(ReviewTemplate.FILM, plan.template)
    }

    @Test
    fun `buildPlan supports title override and marks long title truncation`() {
        val input = fullInput(title = "原标题")
        val plan = ShareReviewLogic.buildPlan(input, ReviewTemplate.NIGHT, utc, titleOverride = "  我的  咖啡  探店  长标题  ")
        assertEquals("我的 咖啡 探店 长标题", plan.title)

        val longTitle = "这是一个非常非常长的分享回顾标题用来验证超过预算后会被自动截断并标记"
        val longPlan = ShareReviewLogic.buildPlan(input, ReviewTemplate.NIGHT, utc, titleOverride = longTitle)
        assertEquals(ShareReviewLogic.MAX_TITLE_UNITS, ShareReviewLogic.weightedUnits(longPlan.title))
        assertTrue(longPlan.title.endsWith("…"))
        assertTrue(longPlan.titleTruncated)
        assertTrue(longPlan.truncated)

        val blankPlan = ShareReviewLogic.buildPlan(input, ReviewTemplate.MAGAZINE, utc, titleOverride = "   ")
        assertEquals("未命名随拍", blankPlan.title)
    }

    @Test
    fun `buildPlan reports overflow for chapters facts and enforces caps`() {
        val manyChapters = (0 until 7).map { idx ->
            chapter("c$idx", "章节小标题$idx", idx * 2_000L, (idx + 1) * 2_000L)
        }
        val manyFacts = (0 until 6).map { idx -> fact("事实$idx", "值$idx", verified = true) }
        val input = fullInput(chapters = manyChapters, facts = manyFacts)
        val plan = ShareReviewLogic.buildPlan(input, ReviewTemplate.MAGAZINE, utc)

        assertEquals(ShareReviewLogic.MAX_CHAPTERS, plan.chapters.size)
        assertEquals(2, plan.chaptersOverflow)
        assertEquals("共 7 章 · 展示前 5 章", plan.chaptersTrailing)

        assertEquals(ShareReviewLogic.MAX_FACTS, plan.verifiedFacts.size)
        assertEquals(2, plan.factsOverflow)
        assertEquals("已核对 6 / 6 项 · 展示前 4 项", plan.factsSummary)
        assertTrue(plan.truncated)
    }

    @Test
    fun `buildPlan with unverified facts only never leaks them into plan`() {
        val input = fullInput(
            facts = listOf(
                fact("口述价格", "18元", verified = false, category = "PRICE"),
                fact("拍摄地点", "街角咖啡", verified = false, category = "PLACE")
            )
        )
        val plan = ShareReviewLogic.buildPlan(input, ReviewTemplate.MAGAZINE, utc)
        assertTrue(plan.verifiedFacts.isEmpty())
        assertEquals("已核对 0 / 2 项", plan.factsSummary)
        assertTrue(plan.rightsText.contains("事实核对 0/2 项"))
        assertFalse(plan.truncated)
    }

    @Test
    fun `buildPlan handles empty project input honestly`() {
        val input = ShareReviewInput(
            projectTitle = "",
            isDemoData = false,
            projectCreatedAtMs = 0L,
            clips = emptyList(),
            facts = emptyList(),
            chapters = emptyList(),
            subtitleCues = emptyList(),
            receipt = null,
            aiDisclosureEnabled = true,
            hasValidKey = false
        )
        val plan = ShareReviewLogic.buildPlan(input, ReviewTemplate.MAGAZINE, utc)
        assertEquals("未命名随拍", plan.title)
        assertEquals("日期未知", plan.shootDateLabel)
        assertEquals("00:00", plan.durationLabel)
        assertEquals("拍摄于 日期未知 · 时长 00:00 · 0 段镜头", plan.metaLine)
        assertEquals(0, plan.clipCount)
        assertTrue(plan.chapters.isEmpty())
        assertEquals("", plan.chaptersTrailing)
        assertTrue(plan.quotes.isEmpty())
        assertTrue(plan.verifiedFacts.isEmpty())
        assertEquals("暂无事实核对项", plan.factsSummary)
        assertTrue(plan.rightsText.contains("素材为本人拍摄或已获授权"))
        assertFalse(plan.truncated)
        assertNull(plan.demoBadge)
    }

    @Test
    fun `buildPlan extracts timed subtitle cues in timeline order`() {
        val clips = listOf(
            clip(1L, order = 0),
            clip(2L, order = 1)
        )
        val cues = listOf(
            cue(2L, 500L, 1_500L, "第二段的时间轴字幕"),
            cue(1L, 300L, 1_200L, "第一段的时间轴字幕")
        )
        val plan = ShareReviewLogic.buildPlan(fullInput(clips = clips, cues = cues), ReviewTemplate.MAGAZINE, utc)
        assertEquals(listOf("第一段的时间轴字幕", "第二段的时间轴字幕"), plan.quotes.map { it.text })
        assertTrue(plan.quotes.all { it.kind == ShareReviewQuote.KIND_SUBTITLE })
    }
}
