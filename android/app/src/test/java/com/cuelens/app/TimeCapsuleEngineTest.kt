package com.cuelens.app

import com.cuelens.app.capsule.TimeCapsuleEngine
import com.cuelens.app.capsule.TimeCapsuleNaming
import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.MemoryClusterEngine
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.CapsuleKind
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.SemesterTerm
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.TimeCapsuleDraft
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeCapsuleEngineTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val seq = AtomicLong(1L)

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun clip(
        capturedAt: Long,
        projectId: Long = 100L,
        durationMs: Long = 4_000L,
        voiceNote: String = "",
        locationHint: String = "",
        visualTags: String = "",
        shotType: ShotType = ShotType.MEDIUM,
        sharpness: Int = 84,
        exposure: Int = 84,
        stability: Int = 86,
        engineTag: String = "test",
        contributorTag: String = "主机位"
    ): ClipEntity = ClipEntity(
        id = seq.getAndIncrement(),
        projectId = projectId,
        filePath = "/tmp/capsule_${seq.get()}.mp4",
        durationMs = durationMs,
        shotType = shotType.name,
        sharpnessScore = sharpness,
        exposureScore = exposure,
        stabilityScore = stability,
        engineTag = engineTag,
        voiceNote = voiceNote,
        locationHint = locationHint,
        capturedAt = capturedAt,
        visualTags = visualTags,
        contributorTag = contributorTag
    )

    private fun capsulesOf(
        clips: List<ClipEntity>,
        nowMs: Long,
        kind: CapsuleKind,
        demoProjectIds: Set<Long> = emptySet()
    ): List<TimeCapsuleDraft> =
        TimeCapsuleEngine.generateCapsules(clips, nowMs, zone, demoProjectIds).filter { it.kind == kind }

    // ------------------------------------------------------------------
    // 画质、学期与命名
    // ------------------------------------------------------------------

    @Test
    fun `quality score uses sharpness exposure stability weights and classifies high and low quality`() {
        val sample = clip(at(2026, 10, 1), sharpness = 80, exposure = 60, stability = 70)
        assertEquals(72, TimeCapsuleEngine.qualityScore(sample))
        assertTrue(TimeCapsuleEngine.isHighQuality(sample))
        assertFalse(TimeCapsuleEngine.isLowQuality(sample))

        assertTrue(TimeCapsuleEngine.isHighQuality(clip(at(2026, 10, 1), sharpness = 60, exposure = 50, stability = 60)))
        assertFalse(TimeCapsuleEngine.isHighQuality(clip(at(2026, 10, 1), sharpness = 59, exposure = 80, stability = 80)))
        assertFalse(TimeCapsuleEngine.isHighQuality(clip(at(2026, 10, 1), sharpness = 80, exposure = 49, stability = 80)))
        assertFalse(TimeCapsuleEngine.isHighQuality(clip(at(2026, 10, 1), sharpness = 80, exposure = 80, stability = 59)))

        assertTrue(TimeCapsuleEngine.isLowQuality(clip(at(2026, 10, 1), sharpness = 37, exposure = 80, stability = 80)))
        assertTrue(TimeCapsuleEngine.isLowQuality(clip(at(2026, 10, 1), sharpness = 80, exposure = 34, stability = 80)))
        assertTrue(TimeCapsuleEngine.isLowQuality(clip(at(2026, 10, 1), sharpness = 80, exposure = 80, stability = 41)))
        assertFalse(TimeCapsuleEngine.isLowQuality(clip(at(2026, 10, 1), sharpness = 38, exposure = 35, stability = 42)))
    }

    @Test
    fun `resolve semester covers autumn spring january august and boundary dates`() {
        val autumn = TimeCapsuleEngine.resolveSemester(LocalDate.of(2026, 12, 20))
        assertEquals(SemesterTerm.AUTUMN, autumn.term)
        assertEquals(2026, autumn.academicYearStart)
        assertEquals(LocalDate.of(2026, 9, 1), autumn.startDate)
        assertEquals(LocalDate.of(2027, 1, 31), autumn.endDate)
        assertEquals("2026-2027 学年秋季学期", autumn.fullLabel)
        assertEquals("2026 秋", autumn.shortLabel)
        assertEquals("2026.09.01–2027.01.31", autumn.dateRangeLabel)
        assertTrue(TimeCapsuleEngine.isInSemester(LocalDate.of(2027, 1, 31), autumn))
        assertFalse(TimeCapsuleEngine.isInSemester(LocalDate.of(2027, 2, 1), autumn))

        val january = TimeCapsuleEngine.resolveSemester(LocalDate.of(2027, 1, 10))
        assertEquals(2026, january.academicYearStart)
        assertEquals(SemesterTerm.AUTUMN, january.term)
        assertEquals(LocalDate.of(2026, 9, 1), january.startDate)

        val february = TimeCapsuleEngine.resolveSemester(LocalDate.of(2026, 2, 1))
        assertEquals(SemesterTerm.SPRING, february.term)
        assertEquals(2025, february.academicYearStart)
        assertEquals(LocalDate.of(2026, 2, 1), february.startDate)
        assertEquals(LocalDate.of(2026, 7, 31), february.endDate)
        assertEquals("2025-2026 学年春季学期", february.fullLabel)
        assertEquals("2026 春", february.shortLabel)

        val july = TimeCapsuleEngine.resolveSemester(LocalDate.of(2026, 7, 31))
        assertEquals(SemesterTerm.SPRING, july.term)
        val august = TimeCapsuleEngine.resolveSemester(LocalDate.of(2026, 8, 15))
        assertEquals(SemesterTerm.SPRING, august.term)
        assertEquals(LocalDate.of(2026, 7, 31), august.endDate)

        val september = TimeCapsuleEngine.resolveSemester(LocalDate.of(2026, 9, 1))
        assertEquals(SemesterTerm.AUTUMN, september.term)
        assertEquals(2026, september.academicYearStart)
    }

    @Test
    fun `naming formats on this day semester revisit trip and theme titles`() {
        assertEquals("去年今日 · 12月20日", TimeCapsuleNaming.onThisDayTitle(LocalDate.of(2025, 12, 20), 1))
        assertEquals("那年今日 · 2 年前的今天", TimeCapsuleNaming.onThisDayTitle(LocalDate.of(2024, 12, 20), 2))

        assertEquals(
            "本学期回顾 · 2026 春",
            TimeCapsuleNaming.semesterTitle(TimeCapsuleEngine.resolveSemester(LocalDate.of(2026, 5, 1)))
        )
        assertEquals(
            "本学期回顾 · 2026 秋",
            TimeCapsuleNaming.semesterTitle(TimeCapsuleEngine.resolveSemester(LocalDate.of(2026, 11, 1)))
        )

        assertEquals("同店二刷对比 · 南山咖啡馆", TimeCapsuleNaming.revisitTitle("南山咖啡馆"))
        // 开头的演示数据标记在展示名中被剥离
        assertEquals("同店二刷对比 · 街角咖啡", TimeCapsuleNaming.revisitTitle("演示数据 · 街角咖啡"))
        val longPlace = TimeCapsuleNaming.revisitTitle("这是一个非常非常长的虚构店铺名称")
        assertTrue(longPlace.startsWith("同店二刷对比 · "))
        assertTrue(longPlace.endsWith("…"))

        assertEquals("旅行重温 · 海边小城", TimeCapsuleNaming.tripTitle("海边小城", LocalDate.of(2026, 7, 1)))
        assertEquals(
            "旅行重温 · 虚构海边小城",
            TimeCapsuleNaming.tripTitle("演示数据 · 虚构海边小城", LocalDate.of(2026, 7, 1))
        )
        assertEquals("旅行重温 · 2026年7月", TimeCapsuleNaming.tripTitle("  ", LocalDate.of(2026, 7, 1)))

        assertEquals("城市探店与美食发现", TimeCapsuleNaming.themeClusterTitle("城市探店与美食发现 (3段)"))
        assertEquals("夜色霓虹与氛围时刻", TimeCapsuleNaming.themeClusterTitle("夜色霓虹与氛围时刻（2段）"))
        assertEquals("主题聚类", TimeCapsuleNaming.themeClusterTitle("   (2段)  "))
    }

    @Test
    fun `date range and duration formatting`() {
        val date = LocalDate.of(2026, 12, 20)
        assertEquals("2026.12.20", TimeCapsuleNaming.formatDateRangeLabel(listOf(date)))
        assertEquals(
            "2026.09.01–12.20",
            TimeCapsuleNaming.formatDateRangeLabel(listOf(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 9, 1)))
        )
        assertEquals(
            "2025.12.20–2026.01.05",
            TimeCapsuleNaming.formatDateRangeLabel(listOf(LocalDate.of(2026, 1, 5), LocalDate.of(2025, 12, 20)))
        )
        assertEquals("", TimeCapsuleNaming.formatDateRangeLabel(emptyList()))
        assertEquals("2026.12.20", TimeCapsuleNaming.formatDate(at(2026, 12, 20, 8, 30), zone))

        assertEquals("0秒", TimeCapsuleNaming.formatDuration(0L))
        assertEquals("1秒", TimeCapsuleNaming.formatDuration(400L))
        assertEquals("45秒", TimeCapsuleNaming.formatDuration(45_000L))
        assertEquals("1分", TimeCapsuleNaming.formatDuration(60_000L))
        assertEquals("1分20秒", TimeCapsuleNaming.formatDuration(80_000L))
    }

    @Test
    fun `opening title card defaults carry demo marker and stay within overlay limits`() {
        val title = "去年今日 · 12月20日"
        assertEquals(title, TimeCapsuleNaming.defaultOpeningTitle(CapsuleKind.ON_THIS_DAY, title, isDemo = false))
        assertEquals("演示数据 · 去年今日", TimeCapsuleNaming.defaultOpeningTitle(CapsuleKind.ON_THIS_DAY, title, isDemo = true))

        val longTitle = TimeCapsuleNaming.defaultOpeningTitle(
            CapsuleKind.SAME_PLACE_REVISIT,
            "同店二刷对比 · 这是一个非常非常长的店铺名称",
            isDemo = false
        )
        assertTrue(longTitle.length <= TimeCapsuleNaming.TITLE_CARD_MAX_TITLE)
        assertTrue(longTitle.endsWith("…"))

        val subtitle = TimeCapsuleNaming.defaultOpeningSubtitle(
            CapsuleKind.SAME_PLACE_REVISIT, "2026.10.01–11.05", 4, 16_000L, visitCount = 3
        )
        assertEquals("首访到二刷 · 共 3 次到访", subtitle)
        assertTrue(subtitle.length <= TimeCapsuleNaming.TITLE_CARD_MAX_SUBTITLE)
        val longSubtitle = TimeCapsuleNaming.defaultOpeningSubtitle(
            CapsuleKind.TRIP_REVISIT, "2026.09.01–2026.09.11", 8, 32_000L
        )
        assertTrue(longSubtitle.length <= TimeCapsuleNaming.TITLE_CARD_MAX_SUBTITLE)

        assertEquals("#D97706", TimeCapsuleNaming.accentHex(CapsuleKind.ON_THIS_DAY))
        assertEquals("#2563EB", TimeCapsuleNaming.accentHex(CapsuleKind.SEMESTER_REVIEW))
        assertEquals("#E11D48", TimeCapsuleNaming.accentHex(CapsuleKind.SAME_PLACE_REVISIT))
        assertEquals("#059669", TimeCapsuleNaming.accentHex(CapsuleKind.TRIP_REVISIT))
    }

    @Test
    fun `normalize project title preserves demo prefix and length limit`() {
        assertEquals("我的回忆", TimeCapsuleNaming.normalizeProjectTitle(" 我的回忆 ", "回退", isDemo = false))
        assertEquals("演示数据 · 我的回忆", TimeCapsuleNaming.normalizeProjectTitle("我的回忆", "回退", isDemo = true))
        assertEquals(
            "演示数据 · 旧标题",
            TimeCapsuleNaming.normalizeProjectTitle("演示数据 · 旧标题", "回退", isDemo = true)
        )
        assertEquals("回退标题", TimeCapsuleNaming.normalizeProjectTitle("   ", "回退标题", isDemo = false))

        val longDemo = TimeCapsuleNaming.normalizeProjectTitle("一二三四五六七八九十一二三四五六七八九十一二三四五六七八九十", "回退", isDemo = true)
        assertTrue(longDemo.startsWith("演示数据 · "))
        assertTrue(longDemo.length <= TimeCapsuleNaming.PROJECT_TITLE_MAX)
        val longReal = TimeCapsuleNaming.normalizeProjectTitle("一二三四五六七八九十一二三四五六七八九十一二三四五六七八九十", "回退", isDemo = false)
        assertTrue(longReal.length <= TimeCapsuleNaming.PROJECT_TITLE_MAX)
        assertEquals("时间胶囊回忆", TimeCapsuleNaming.normalizeProjectTitle(" ", " ", isDemo = false))
    }

    @Test
    fun `strip demo markers and clean voice excerpt`() {
        assertEquals("桌面很安静", TimeCapsuleNaming.stripDemoMarkers("[演示数据] 桌面很安静"))
        assertEquals("街角咖啡", TimeCapsuleNaming.stripDemoMarkers("演示数据 · 街角咖啡"))
        assertEquals("街角咖啡", TimeCapsuleNaming.stripDemoMarkers("【演示数据】街角咖啡"))
        assertEquals("这不是演示数据", TimeCapsuleNaming.stripDemoMarkers("这不是演示数据"))
        assertEquals("", TimeCapsuleEngine.cleanLocationHint("相册导入"))
        assertEquals("虚构街角咖啡小店", TimeCapsuleEngine.cleanLocationHint("演示数据 · 虚构街角咖啡小店"))
        val excerpt = TimeCapsuleNaming.cleanVoiceExcerpt("[演示数据] 这杯拿铁18元，奶泡比较细，窗边光线很舒服。", 12)
        assertFalse(excerpt.contains("演示数据"))
        assertTrue(excerpt.length <= 12)
        assertTrue(excerpt.endsWith("…"))
    }

    // ------------------------------------------------------------------
    // 演示数据判定
    // ------------------------------------------------------------------

    @Test
    fun `demo clip detection uses project ids and markers`() {
        val plain = clip(at(2026, 10, 1))
        assertFalse(TimeCapsuleEngine.isDemoClip(plain))
        assertTrue(TimeCapsuleEngine.isDemoClip(plain.copy(projectId = 7L), demoProjectIds = setOf(7L)))
        assertTrue(TimeCapsuleEngine.isDemoClip(plain.copy(engineTag = "程序生成演示素材")))
        assertTrue(TimeCapsuleEngine.isDemoClip(plain.copy(voiceNote = "[演示数据] 虚构探店")))
        assertTrue(TimeCapsuleEngine.isDemoClip(plain.copy(visualTags = "演示数据,程序生成")))
        assertTrue(TimeCapsuleEngine.isDemoClip(plain.copy(contributorTag = "演示数据")))
    }

    // ------------------------------------------------------------------
    // 去年今日
    // ------------------------------------------------------------------

    @Test
    fun `on this day finds last year same date and prioritizes high quality and voice`() {
        val now = at(2026, 12, 20, 10, 0)
        val lowQuality = clip(at(2025, 12, 20, 9, 0), sharpness = 20, exposure = 80, stability = 20)
        val highWithVoice = clip(at(2025, 12, 20, 11, 0), voiceNote = "去年的今天在窗边喝拿铁", sharpness = 88, exposure = 86, stability = 90)
        val medium = clip(at(2025, 12, 20, 12, 0), sharpness = 70, exposure = 70, stability = 72)
        val adjacentDay = clip(at(2025, 12, 19, 12, 0), sharpness = 95, exposure = 95, stability = 95)
        val todaySameDate = clip(at(2026, 12, 20, 8, 0), sharpness = 95, exposure = 95, stability = 95)

        val found = capsulesOf(listOf(lowQuality, highWithVoice, medium, adjacentDay, todaySameDate), now, CapsuleKind.ON_THIS_DAY)
        assertEquals(1, found.size)
        val capsule = found.first()
        assertEquals("去年今日 · 12月20日", capsule.title)
        assertEquals("2025.12.20", capsule.dateRangeLabel)
        assertEquals("去年今日", capsule.periodLabel)
        assertEquals(listOf(highWithVoice.id, medium.id), capsule.clipIds)
        assertEquals(listOf("去年今日", "去年今日"), capsule.clips.map { it.roleLabel })
        assertTrue(capsule.clips.all { it.isHighQuality })
        assertFalse(capsule.isDemo)
        assertTrue(capsule.reasons.any { it.contains("2025年12月20日") })
        assertTrue(capsule.subtitle.contains("去年今天"))
        assertEquals("去年今日 · 12月20日", capsule.openingTitleDefault)
        assertEquals(NarrativeStyle.DIARY, capsule.suggestedStyle)
        assertEquals(BgmTrack.CITY_CHILL, capsule.suggestedBgm)
        assertEquals(ColorLutPreset.FILM_DAILY, capsule.suggestedLut)
        assertEquals(capsule.id, TimeCapsuleEngine.generateCapsules(listOf(lowQuality, highWithVoice, medium, adjacentDay, todaySameDate), now, zone)
            .first { it.kind == CapsuleKind.ON_THIS_DAY }.id)
    }

    @Test
    fun `on this day marks demo data and uses nearest matching year only`() {
        val now = at(2026, 12, 20, 10, 0)
        val lastYear = clip(
            at(2025, 12, 20, 11, 0), projectId = 9L, voiceNote = "[演示数据] 去年今日", visualTags = "演示数据,暖调美食",
            engineTag = "程序生成演示素材"
        )
        val twoYearsAgo = clip(at(2024, 12, 20, 11, 0), sharpness = 95, exposure = 95, stability = 95)
        val found = capsulesOf(listOf(lastYear, twoYearsAgo), now, CapsuleKind.ON_THIS_DAY, demoProjectIds = setOf(9L))
        assertEquals(1, found.size)
        val capsule = found.first()
        assertEquals("去年今日 · 12月20日", capsule.title)
        assertEquals(listOf(lastYear.id), capsule.clipIds)
        assertTrue(capsule.isDemo)
        assertEquals(1, capsule.demoClipCount)
        assertEquals("演示数据 · 去年今日", capsule.openingTitleDefault)
        assertTrue(capsule.reasons.any { it.contains("演示数据") })

        val onlyOlder = capsulesOf(listOf(twoYearsAgo), now, CapsuleKind.ON_THIS_DAY)
        assertEquals(1, onlyOlder.size)
        assertEquals("那年今日 · 2 年前的今天", onlyOlder.first().title)
        assertEquals("2年前", onlyOlder.first().periodLabel)
        assertEquals(listOf(twoYearsAgo.id), onlyOlder.first().clipIds)
    }

    @Test
    fun `on this day caps at eight clips and keeps chronological order`() {
        val now = at(2026, 12, 20, 10, 0)
        val clips = (0 until 10).map { i ->
            clip(
                capturedAt = at(2025, 12, 20, 8 + i, 0),
                sharpness = 60 + i * 4,
                exposure = 80,
                stability = 60 + i * 4
            )
        }
        val capsule = capsulesOf(clips, now, CapsuleKind.ON_THIS_DAY).single()
        assertEquals(8, capsule.clips.size)
        assertEquals(capsule.clips.map { it.capturedAtMs }.sorted(), capsule.clips.map { it.capturedAtMs })
        // 画质最低的两段（i=0,1）被排除
        assertFalse(capsule.clipIds.contains(clips[0].id))
        assertFalse(capsule.clipIds.contains(clips[1].id))
        assertTrue(capsule.clipIds.contains(clips[9].id))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7), capsule.clips.map { it.orderIndex })
    }

    @Test
    fun `capsule copies with same file and captured time are deduplicated`() {
        val now = at(2026, 12, 20, 10, 0)
        val srcA = clip(at(2025, 12, 20, 10, 0), voiceNote = "去年今日的咖啡")
        val srcB = clip(at(2025, 12, 20, 11, 0), voiceNote = "去年今日的拿铁")
        val copies = listOf(
            srcA.copy(id = 9_001L, projectId = 999L, selectionReason = "时间胶囊 · 去年今日（复制）"),
            srcB.copy(id = 9_002L, projectId = 999L, selectionReason = "时间胶囊 · 去年今日（复制）")
        )
        val onThisDay = capsulesOf(listOf(srcA, srcB) + copies, now, CapsuleKind.ON_THIS_DAY).single()
        assertEquals(listOf(srcA.id, srcB.id), onThisDay.clipIds)
        assertEquals(2, onThisDay.clips.size)

        val custom = TimeCapsuleEngine.buildCustomThemeCapsule("去年今日", listOf(srcA, srcB) + copies, now, zone)!!
        assertEquals(listOf(srcA.id, srcB.id), custom.clipIds)
        // 只有复制片段时仍可正常聚合
        val copiesOnly = capsulesOf(copies, now, CapsuleKind.ON_THIS_DAY).single()
        assertEquals(listOf(9_001L, 9_002L), copiesOnly.clipIds)
    }

    @Test
    fun `on this day respects local timezone at day boundary`() {
        // UTC 2025-12-20 23:30 = 上海 2025-12-21 07:30
        val clipMs = LocalDateTime.of(2025, 12, 20, 23, 30).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        val clip = clip(clipMs)
        val nowShanghai = at(2026, 12, 21, 10, 0)
        val inShanghai = TimeCapsuleEngine.generateCapsules(listOf(clip), nowShanghai, zone)
            .filter { it.kind == CapsuleKind.ON_THIS_DAY }
        assertEquals(1, inShanghai.size)
        assertEquals("去年今日 · 12月21日", inShanghai.first().title)
        val utcNow = LocalDateTime.of(2026, 12, 21, 2, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        val inUtc = TimeCapsuleEngine.generateCapsules(listOf(clip), utcNow, ZoneId.of("UTC"))
            .filter { it.kind == CapsuleKind.ON_THIS_DAY }
        assertTrue(inUtc.isEmpty())
    }

    // ------------------------------------------------------------------
    // 本学期回顾
    // ------------------------------------------------------------------

    @Test
    fun `semester review aggregates current semester clips across year boundary and excludes outside`() {
        val now = at(2027, 1, 10, 10, 0)
        val before = clip(at(2026, 8, 31, 23, 0), sharpness = 95, exposure = 95, stability = 95)
        val startDay = clip(at(2026, 9, 1, 9, 0), sharpness = 80, exposure = 80, stability = 82)
        val withVoice = clip(at(2026, 12, 20, 15, 0), voiceNote = "这学期最开心的一次社团活动", sharpness = 84, exposure = 86, stability = 88)
        val endDay = clip(at(2027, 1, 31, 23, 0), sharpness = 70, exposure = 72, stability = 74)
        val after = clip(at(2027, 2, 1, 0, 5), sharpness = 95, exposure = 95, stability = 95)

        val capsule = capsulesOf(listOf(before, startDay, withVoice, endDay, after), now, CapsuleKind.SEMESTER_REVIEW).single()
        assertEquals("本学期回顾 · 2026 秋", capsule.title)
        assertEquals("2026 秋", capsule.periodLabel)
        assertEquals(listOf(startDay.id, withVoice.id, endDay.id), capsule.clipIds)
        assertEquals("2026.09.01–2027.01.31", capsule.dateRangeLabel)
        assertTrue(capsule.subtitle.contains("2026-2027 学年秋季学期"))
        assertTrue(capsule.reasons.any { it.contains("2026-2027 学年秋季学期") })
        assertEquals(35, capsule.suggestedTargetDurationSec)
        assertEquals("本学期回顾 · 2026 秋", capsule.openingTitleDefault)
        assertTrue(capsule.clips.all { it.roleLabel == "本学期" })
    }

    @Test
    fun `semester review requires at least two clips and prefers acceptable clips`() {
        val now = at(2026, 4, 15, 10, 0)
        val onlyOne = clip(at(2026, 3, 1), sharpness = 90, exposure = 90, stability = 90)
        assertTrue(capsulesOf(listOf(onlyOne), now, CapsuleKind.SEMESTER_REVIEW).isEmpty())

        val low = clip(at(2026, 3, 1), sharpness = 20, exposure = 80, stability = 20)
        val goodA = clip(at(2026, 3, 2), sharpness = 80, exposure = 80, stability = 80)
        val goodB = clip(at(2026, 3, 3), sharpness = 82, exposure = 82, stability = 82)
        val singleAcceptable = capsulesOf(listOf(low, goodA), now, CapsuleKind.SEMESTER_REVIEW).single()
        assertEquals(setOf(low.id, goodA.id), singleAcceptable.clipIds.toSet())

        val twoAcceptable = capsulesOf(listOf(low, goodA, goodB), now, CapsuleKind.SEMESTER_REVIEW).single()
        assertEquals(listOf(goodA.id, goodB.id), twoAcceptable.clipIds)
        assertFalse(twoAcceptable.clipIds.contains(low.id))
        assertEquals("本学期回顾 · 2026 春", twoAcceptable.title)
    }

    @Test
    fun `semester review handles first day of semester and caps at eight clips`() {
        val now = at(2026, 9, 1, 9, 0)
        val yesterday = clip(at(2026, 8, 31, 12, 0), sharpness = 95, exposure = 95, stability = 95)
        val todayA = clip(at(2026, 9, 1, 8, 0), sharpness = 80, exposure = 80, stability = 80)
        val todayB = clip(at(2026, 9, 1, 8, 30), sharpness = 85, exposure = 85, stability = 85)
        val singleInWindow = capsulesOf(listOf(yesterday, todayA), now, CapsuleKind.SEMESTER_REVIEW)
        assertTrue(singleInWindow.isEmpty())

        val many = (0 until 10).map { i ->
            clip(at(2026, 9, 1 + i, 12, 0), sharpness = 60 + i * 3, exposure = 80, stability = 60 + i * 3)
        }
        val capsule = capsulesOf(listOf(yesterday, todayA, todayB) + many, now, CapsuleKind.SEMESTER_REVIEW).single()
        assertEquals(8, capsule.clips.size)
        assertEquals(capsule.clips.map { it.capturedAtMs }.sorted(), capsule.clips.map { it.capturedAtMs })
        assertFalse(capsule.clipIds.contains(yesterday.id))
    }

    // ------------------------------------------------------------------
    // 同店二刷
    // ------------------------------------------------------------------

    @Test
    fun `revisit capsule compares same place on different days and canonicalizes suffixes`() {
        val now = at(2026, 12, 20, 10, 0)
        val firstVisit = clip(at(2026, 10, 1, 14, 0), locationHint = "南山咖啡", voiceNote = "首访南山咖啡")
        val secondVisit = clip(at(2026, 11, 5, 16, 0), locationHint = "南山咖啡馆", voiceNote = "二刷还是那杯拿铁", sharpness = 90, exposure = 88, stability = 92)
        val sameDayExtra = clip(at(2026, 11, 5, 17, 0), locationHint = "南山咖啡", sharpness = 70, exposure = 70, stability = 72)

        val capsule = capsulesOf(listOf(firstVisit, secondVisit, sameDayExtra), now, CapsuleKind.SAME_PLACE_REVISIT).single()
        assertEquals("同店二刷对比 · 南山咖啡", capsule.title)
        assertEquals(listOf("首访", "二刷", "二刷"), capsule.clips.map { it.roleLabel })
        assertEquals(listOf(firstVisit.id, secondVisit.id, sameDayExtra.id), capsule.clipIds)
        assertEquals("2026.10.01–11.05", capsule.dateRangeLabel)
        assertEquals("共 2 次到访", capsule.periodLabel)
        assertTrue(capsule.subtitle.contains("首访 2026.10.01 vs 二刷 2026.11.05"))
        assertTrue(capsule.subtitle.contains("相隔 35 天"))
        assertEquals(NarrativeStyle.GUIDE, capsule.suggestedStyle)
        assertEquals(BgmTrack.CAFE_LOFI, capsule.suggestedBgm)
        assertEquals(ColorLutPreset.CAFE_WARM, capsule.suggestedLut)
        assertTrue(capsule.reasons.any { it.contains("地点聚合") })
        assertEquals("同店二刷对比 · 南山咖啡", capsule.openingTitleDefault)
        assertEquals("首访到二刷 · 共 2 次到访", capsule.openingSubtitleDefault)

        // 同一天两段同名地点不能算二刷
        val sameDayOnly = capsulesOf(
            listOf(
                clip(at(2026, 11, 5, 10, 0), locationHint = "南山咖啡"),
                clip(at(2026, 11, 5, 18, 0), locationHint = "南山咖啡馆")
            ),
            now,
            CapsuleKind.SAME_PLACE_REVISIT
        )
        assertTrue(sameDayOnly.isEmpty())
    }

    @Test
    fun `revisit extracts place from voice notes and rejects generic mentions`() {
        val now = at(2026, 12, 20, 10, 0)
        val generic = clip(at(2026, 9, 1, 12, 0), voiceNote = "去年今日第一次来这家咖啡小店，拿铁18元。")
        assertTrue(TimeCapsuleEngine.extractPlaceMentions(generic).isEmpty())
        assertTrue(TimeCapsuleEngine.extractPlaceMentions(clip(at(2026, 9, 1), voiceNote = "这家咖啡馆拿铁32元")).isEmpty())

        val voiceOnlyFirst = clip(at(2026, 10, 1, 12, 0), voiceNote = "今天又去南山咖啡，人还是很多")
        val voiceOnlySecond = clip(at(2026, 10, 20, 15, 0), voiceNote = "昨天去了南山咖啡馆，二刷")
        val mentions = TimeCapsuleEngine.extractPlaceMentions(voiceOnlyFirst)
        assertEquals(1, mentions.size)
        assertEquals("南山", mentions.first().key)
        assertEquals("口述线索", mentions.first().source)

        val capsule = capsulesOf(listOf(voiceOnlyFirst, voiceOnlySecond), now, CapsuleKind.SAME_PLACE_REVISIT).single()
        // 展示名次数相同时取更长、更完整的「南山咖啡馆」
        assertEquals("同店二刷对比 · 南山咖啡馆", capsule.title)
        assertEquals(listOf(voiceOnlyFirst.id, voiceOnlySecond.id), capsule.clipIds)
        assertTrue(capsule.reasons.any { it.contains("口述线索") })
    }

    @Test
    fun `revisit keeps first and latest visits with at most two clips per visit`() {
        val now = at(2026, 12, 20, 10, 0)
        val visits = listOf(
            LocalDate.of(2026, 6, 1),
            LocalDate.of(2026, 7, 1),
            LocalDate.of(2026, 8, 1),
            LocalDate.of(2026, 9, 1),
            LocalDate.of(2026, 10, 1),
            LocalDate.of(2026, 11, 1)
        )
        val clips = visits.flatMapIndexed { dayIdx, date ->
            (0 until 3).map { j ->
                clip(
                    capturedAt = date.atTime(12 + j, 0).atZone(zone).toInstant().toEpochMilli(),
                    locationHint = "时光咖啡馆",
                    sharpness = if (j == 0) 20 else 70 + dayIdx * 3 + j * 2,
                    exposure = 80,
                    stability = if (j == 0) 20 else 72 + dayIdx * 2
                )
            }
        }
        val capsule = capsulesOf(clips, now, CapsuleKind.SAME_PLACE_REVISIT).single()
        assertEquals(8, capsule.clips.size)
        assertEquals(
            listOf("首访", "首访", "第 4 次到访", "第 4 次到访", "第 5 次到访", "第 5 次到访", "第 6 次到访", "第 6 次到访"),
            capsule.clips.map { it.roleLabel }
        )
        assertEquals("共 6 次到访", capsule.periodLabel)
        assertTrue(capsule.subtitle.contains("第 6 次到访"))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7), capsule.clips.map { it.orderIndex })
        // 每个到访日的最差片段（j=0 低画质）被排除
        assertTrue(capsule.clips.none { it.qualityScore < 40 })
        assertTrue(capsule.reasons.any { it.contains("共 6 次到访") })
        assertEquals("首访到二刷 · 共 6 次到访", capsule.openingSubtitleDefault)
    }

    @Test
    fun `revisit assigns each clip to one primary place and avoids duplicate capsules`() {
        val now = at(2026, 12, 20, 10, 0)
        val a = clip(at(2026, 10, 1, 12, 0), locationHint = "演示数据 · 虚构街角咖啡小店", voiceNote = "[演示数据] 第一次来街角咖啡小店")
        val b = clip(at(2026, 11, 1, 12, 0), locationHint = "演示数据 · 虚构街角咖啡小店", voiceNote = "[演示数据] 二刷街角咖啡小店")
        val c = clip(at(2026, 12, 1, 12, 0), locationHint = "虚构街角咖啡小店", voiceNote = "三刷")
        val revisits = capsulesOf(listOf(a, b, c), now, CapsuleKind.SAME_PLACE_REVISIT)
        assertEquals(1, revisits.size)
        val capsule = revisits.single()
        assertEquals("同店二刷对比 · 虚构街角咖啡小店", capsule.title)
        assertEquals(listOf("首访", "二刷", "三刷"), capsule.clips.map { it.roleLabel })
        assertEquals(listOf(a.id, b.id, c.id), capsule.clipIds)
        assertTrue(capsule.isDemo)
        assertEquals("演示数据 · 同店二刷", capsule.openingTitleDefault)
    }

    @Test
    fun `revisit ignores destinations whose clips all carry travel signals`() {
        val now = at(2026, 12, 20, 10, 0)
        val day1 = clip(at(2026, 9, 10, 10, 0), locationHint = "海边小城", visualTags = "晴空", voiceNote = "周末坐高铁去海边小城旅行")
        val day2 = clip(at(2026, 9, 11, 10, 0), locationHint = "海边小城", visualTags = "户外", voiceNote = "第二天继续漫游")
        val result = TimeCapsuleEngine.generateCapsules(listOf(day1, day2), now, zone)
        assertTrue(result.none { it.kind == CapsuleKind.SAME_PLACE_REVISIT })
        assertEquals(1, result.count { it.kind == CapsuleKind.TRIP_REVISIT })
    }

    // ------------------------------------------------------------------
    // 旅行重温
    // ------------------------------------------------------------------

    @Test
    fun `travel capsule groups clips within 72 hours and detects voice and tag signals`() {
        val now = at(2026, 12, 20, 10, 0)
        val tripDay1Morning = clip(
            at(2026, 9, 10, 10, 0), locationHint = "虚构滨海小城", visualTags = "晴空",
            voiceNote = "周末坐高铁去海边小城旅行", shotType = ShotType.WIDE
        )
        val tripDay1Evening = clip(
            at(2026, 9, 10, 15, 20), locationHint = "虚构滨海小城", visualTags = "日落黄昏,户外",
            voiceNote = "海边的日落太治愈了", shotType = ShotType.WIDE
        )
        val tripDay2Signal = clip(
            at(2026, 9, 11, 9, 30), locationHint = "虚构滨海小城", voiceNote = "第二天在老街漫游"
        )
        val tripDay2NoSignal = clip(
            at(2026, 9, 11, 15, 0), locationHint = "虚构滨海小城", voiceNote = "下午随便拍拍", sharpness = 90, exposure = 88, stability = 90
        )
        val laterTripA = clip(at(2026, 9, 20, 10, 0), locationHint = "青石老街", visualTags = "晴空", voiceNote = "去青石老街漫游")
        val laterTripB = clip(at(2026, 9, 21, 11, 0), locationHint = "青石老街", voiceNote = "青石老街的夜市很好吃")

        val trips = capsulesOf(
            listOf(tripDay1Morning, tripDay1Evening, tripDay2Signal, tripDay2NoSignal, laterTripA, laterTripB),
            now,
            CapsuleKind.TRIP_REVISIT
        )
        assertEquals(2, trips.size)
        // 按最近行程倒序
        assertEquals("旅行重温 · 青石老街", trips[0].title)
        assertEquals("旅行重温 · 虚构滨海小城", trips[1].title)
        val seaTrip = trips[1]
        assertEquals(
            listOf(tripDay1Morning.id, tripDay1Evening.id, tripDay2Signal.id, tripDay2NoSignal.id),
            seaTrip.clipIds
        )
        assertEquals("2026.09.10–09.11", seaTrip.dateRangeLabel)
        assertEquals("2 天行程", seaTrip.periodLabel)
        assertTrue(seaTrip.subtitle.contains("2 天行程"))
        assertTrue(seaTrip.reasons.any { it.contains("关键词「旅行」") || it.contains("关键词「高铁」") })
        assertTrue(seaTrip.reasons.any { it.contains("画面标签「晴空」") || it.contains("画面标签「日落」") })
        assertTrue(seaTrip.clips.any { it.reason.contains("行程窗口内补充片段") })
        assertEquals(NarrativeStyle.DIARY, seaTrip.suggestedStyle)
        assertEquals(40, seaTrip.suggestedTargetDurationSec)
        assertEquals("旅行重温 · 虚构滨海小城", seaTrip.openingTitleDefault)
        assertTrue(seaTrip.clips.all { it.roleLabel == "旅途" })
    }

    @Test
    fun `travel sessions split when gap exceeds 72 hours`() {
        val now = at(2026, 12, 20, 10, 0)
        val a = clip(at(2026, 9, 10, 10, 0), locationHint = "古镇", voiceNote = "出发去古镇旅行")
        // 96 小时后：单信号片段各自只能聚合当天 1 段素材，不足以成片
        val b = clip(at(2026, 9, 14, 10, 0), locationHint = "古镇", voiceNote = "古镇旅行第二天")
        assertTrue(capsulesOf(listOf(a, b), now, CapsuleKind.TRIP_REVISIT).isEmpty())

        // 恰好 72 小时且跨 4 个自然日时，跨度仍在 10 天内 → 仍视为同一行程
        val c = clip(at(2026, 9, 10, 10, 0), locationHint = "古镇", voiceNote = "出发去古镇旅行")
        val d = clip(at(2026, 9, 13, 10, 0), locationHint = "古镇", voiceNote = "古镇旅行最后一天")
        val trip = capsulesOf(listOf(c, d), now, CapsuleKind.TRIP_REVISIT).single()
        assertEquals(listOf(c.id, d.id), trip.clipIds)
        assertTrue(trip.subtitle.startsWith("4 天行程"))
    }

    @Test
    fun `travel single signal clip pulls same day companion clips into a trip`() {
        val now = at(2026, 12, 20, 10, 0)
        val signalClip = clip(at(2026, 10, 1, 10, 0), locationHint = "云栖古镇", voiceNote = "国庆去云栖古镇旅行")
        val companion = clip(at(2026, 10, 1, 16, 0), locationHint = "云栖古镇", sharpness = 90, exposure = 88, stability = 92)
        val capsule = capsulesOf(listOf(signalClip, companion), now, CapsuleKind.TRIP_REVISIT).single()
        assertEquals(listOf(signalClip.id, companion.id), capsule.clipIds)
        assertTrue(capsule.subtitle.contains("一日漫游"))
        assertEquals("2026.10.01", capsule.dateRangeLabel)
        assertTrue(capsule.reasons.first().contains("出行时段聚合：2026.10.01（1 天"))
    }

    @Test
    fun `travel title falls back to year month when location hint is absent`() {
        val now = at(2026, 12, 20, 10, 0)
        val a = clip(at(2026, 10, 1, 10, 0), visualTags = "晴空", voiceNote = "出去走走")
        val b = clip(at(2026, 10, 1, 16, 0), visualTags = "绿植", voiceNote = "公园真舒服")
        val capsule = capsulesOf(listOf(a, b), now, CapsuleKind.TRIP_REVISIT).single()
        assertEquals("旅行重温 · 2026年10月", capsule.title)
        assertEquals("2026.10.01", capsule.dateRangeLabel)
        assertEquals("1 天行程", capsule.periodLabel)
    }

    @Test
    fun `travel demo clips are flagged and opening title carries demo marker`() {
        val now = at(2026, 12, 20, 10, 0)
        val a = clip(
            at(2026, 10, 1, 10, 0), locationHint = "虚构海边小城", visualTags = "演示数据,晴空",
            voiceNote = "[演示数据] 去海边旅行", engineTag = "程序生成演示素材"
        )
        val b = clip(
            at(2026, 10, 1, 16, 0), locationHint = "虚构海边小城", visualTags = "演示数据,日落黄昏",
            voiceNote = "[演示数据] 海边的日落", engineTag = "程序生成演示素材"
        )
        val capsule = capsulesOf(listOf(a, b), now, CapsuleKind.TRIP_REVISIT).single()
        assertTrue(capsule.isDemo)
        assertEquals("演示数据 · 旅行重温", capsule.openingTitleDefault)
        assertFalse(capsule.clips.first().voiceExcerpt.contains("演示数据"))
        assertTrue(capsule.reasons.any { it.contains("演示数据") })
    }

    // ------------------------------------------------------------------
    // 主题聚类 / 主题日记 / 高画质拾遗
    // ------------------------------------------------------------------

    @Test
    fun `theme clusters reuse MemoryClusterEngine titles and clip selection`() {
        val now = at(2026, 12, 20, 10, 0)
        val clips = listOf(
            clip(at(2026, 10, 1, 12, 0), voiceNote = "这家咖啡馆拿铁32元", visualTags = "暖调美食", shotType = ShotType.CLOSE_UP),
            clip(at(2026, 10, 2, 12, 0), voiceNote = "蛋糕口感也不错", visualTags = "暖调美食", shotType = ShotType.MEDIUM),
            clip(at(2026, 10, 3, 12, 0), voiceNote = "第一次登台演出好紧张", visualTags = "夜景霓虹", shotType = ShotType.TALKING)
        )
        val engineClusters = MemoryClusterEngine.discoverMemoryClusters(clips)
        assertTrue(engineClusters.isNotEmpty())
        val generated = TimeCapsuleEngine.generateCapsules(clips, now, zone).filter { it.kind == CapsuleKind.THEME_CLUSTER }
        assertEquals(engineClusters.size, generated.size)
        val foodCluster = engineClusters.first { it.id == "cluster_food" }
        val foodCapsule = generated.first { it.id == "theme_cluster_food" }
        assertEquals(TimeCapsuleNaming.themeClusterTitle(foodCluster.title), foodCapsule.title)
        assertEquals("城市探店与美食发现", foodCapsule.title)
        assertEquals(foodCluster.clipIds.sorted(), foodCapsule.clipIds.sorted())
        assertEquals(foodCluster.themePrompt, foodCapsule.themePrompt)
        assertEquals(NarrativeStyle.GUIDE, foodCapsule.suggestedStyle)
        assertEquals(ColorLutPreset.CAFE_WARM, foodCapsule.suggestedLut)
        assertTrue(foodCapsule.reasons.any { it.contains("MemoryClusterEngine.discoverMemoryClusters") })
        assertTrue(foodCapsule.clips.all { it.roleLabel == "主题命中" })
        assertTrue(foodCapsule.clips.all { it.reason.contains("MemoryClusterEngine 主题") })
    }

    @Test
    fun `custom theme capsule reuses theme diary engine`() {
        val now = at(2026, 12, 20, 10, 0)
        val clips = listOf(
            clip(at(2026, 10, 1, 12, 0), voiceNote = "这家咖啡馆拿铁32元", visualTags = "暖调美食"),
            clip(at(2026, 10, 3, 12, 0), voiceNote = "第一次登台演出好紧张", visualTags = "夜景霓虹")
        )
        val custom = TimeCapsuleEngine.buildCustomThemeCapsule("第一次登台", clips, now, zone)
        assertNotNull(custom)
        val capsule = custom!!
        assertEquals(CapsuleKind.THEME_QUERY, capsule.kind)
        assertEquals("主题日记 · 第一次登台", capsule.title)
        assertTrue(capsule.clipIds.contains(clips[1].id))
        assertTrue(capsule.reasons.any { it.contains("buildCustomThemeDiary") })
        assertEquals("主题日记 · 第一次登台", capsule.openingTitleDefault)
        assertEquals("主题日记", capsule.periodLabel)

        assertNull(TimeCapsuleEngine.buildCustomThemeCapsule("   ", clips, now, zone))
        assertNull(TimeCapsuleEngine.buildCustomThemeCapsule("毕业", emptyList(), now, zone))

        val demoClip = clip(
            at(2026, 10, 1, 12, 0), projectId = 5L, voiceNote = "[演示数据] 第一次登台", visualTags = "演示数据,夜景霓虹"
        )
        val demoCustom = TimeCapsuleEngine.buildCustomThemeCapsule("第一次登台", listOf(demoClip), now, zone, setOf(5L))!!
        assertTrue(demoCustom.isDemo)
        assertEquals("演示数据 · 主题日记", demoCustom.openingTitleDefault)
    }

    @Test
    fun `generate capsules returns empty for no clips and highlight fallback for single clip`() {
        val now = at(2026, 12, 20, 10, 0)
        assertTrue(TimeCapsuleEngine.generateCapsules(emptyList(), now, zone).isEmpty())
        assertNull(TimeCapsuleEngine.buildReminder(emptyList()))

        val only = clip(at(2026, 12, 18, 10, 0), voiceNote = "随手记录", sharpness = 90, exposure = 88, stability = 92)
        val capsules = TimeCapsuleEngine.generateCapsules(listOf(only), now, zone)
        assertEquals(1, capsules.size)
        assertEquals(CapsuleKind.HIGHLIGHT_REEL, capsules.first().kind)
        assertEquals("高画质精选 · 最近的生活碎片", capsules.first().title)
        assertEquals(listOf(only.id), capsules.first().clipIds)
        assertEquals(20, capsules.first().suggestedTargetDurationSec)
        assertTrue(capsules.first().reasons.any { it.contains("拾遗") })
    }

    @Test
    fun `generate capsules orders kinds deterministically and keeps ids unique`() {
        val now = at(2026, 12, 20, 10, 0)
        val clips = listOf(
            // 去年今日 + 探店
            clip(at(2025, 12, 20, 11, 0), locationHint = "旧时光咖啡", voiceNote = "去年今日的咖啡"),
            // 本学期 + 同店二刷 + 探店
            clip(at(2026, 10, 1, 12, 0), locationHint = "新叶餐厅", voiceNote = "这学期第一次吃这家餐厅"),
            clip(at(2026, 11, 1, 12, 0), locationHint = "新叶餐厅", voiceNote = "二刷新叶餐厅，蛋糕不错"),
            // 旅行
            clip(at(2026, 9, 10, 10, 0), locationHint = "虚构海边小城", visualTags = "晴空", voiceNote = "坐高铁去海边小城旅行"),
            clip(at(2026, 9, 11, 10, 0), locationHint = "虚构海边小城", visualTags = "日落黄昏", voiceNote = "继续漫游看海")
        )
        val first = TimeCapsuleEngine.generateCapsules(clips, now, zone)
        val second = TimeCapsuleEngine.generateCapsules(clips, now, zone)
        assertEquals(first.map { it.id }, second.map { it.id })
        assertEquals(first.size, first.map { it.id }.toSet().size)
        val kinds = first.map { it.kind }
        val expectedPrefix = listOf(
            CapsuleKind.ON_THIS_DAY,
            CapsuleKind.SEMESTER_REVIEW,
            CapsuleKind.SAME_PLACE_REVISIT,
            CapsuleKind.TRIP_REVISIT
        )
        assertEquals(expectedPrefix, kinds.take(expectedPrefix.size))
        assertTrue(kinds.drop(expectedPrefix.size).all { it == CapsuleKind.THEME_CLUSTER })
        assertTrue(kinds.count { it == CapsuleKind.ON_THIS_DAY } == 1)
        assertTrue(kinds.count { it == CapsuleKind.SEMESTER_REVIEW } == 1)

        val limited = TimeCapsuleEngine.generateCapsules(clips, now, zone, maxThemeClusters = 1)
        assertEquals(1, limited.count { it.kind == CapsuleKind.THEME_CLUSTER })

        // 所有胶囊内的片段顺序均为原始拍摄时间升序
        first.forEach { draft ->
            assertEquals(draft.clips.map { it.capturedAtMs }.sorted(), draft.clips.map { it.capturedAtMs })
            assertEquals(draft.clips.indices.toList(), draft.clips.map { it.orderIndex })
            assertTrue(draft.clips.size <= TimeCapsuleEngine.MAX_CLIPS_PER_CAPSULE)
        }
    }

    @Test
    fun `multiple revisit candidates sort by visit count then recency`() {
        val now = at(2026, 12, 20, 10, 0)
        val clips = listOf(
            // 旧地点：2 次到访（更新）
            clip(at(2026, 11, 1, 12, 0), locationHint = "旧时光咖啡"),
            clip(at(2026, 12, 1, 12, 0), locationHint = "旧时光咖啡馆"),
            // 新地点：3 次到访（稍旧）
            clip(at(2026, 8, 1, 12, 0), locationHint = "巷口面馆"),
            clip(at(2026, 9, 1, 12, 0), locationHint = "巷口面馆"),
            clip(at(2026, 10, 1, 12, 0), locationHint = "巷口面馆")
        )
        val revisits = capsulesOf(clips, now, CapsuleKind.SAME_PLACE_REVISIT)
        assertEquals(2, revisits.size)
        assertEquals("同店二刷对比 · 巷口面馆", revisits[0].title)
        assertEquals("同店二刷对比 · 旧时光咖啡馆", revisits[1].title)

        val limited = TimeCapsuleEngine.generateCapsules(clips, now, zone, maxPerKind = 1)
            .filter { d -> d.kind == CapsuleKind.SAME_PLACE_REVISIT }
        assertEquals(1, limited.size)
        assertEquals("同店二刷对比 · 巷口面馆", limited.first().title)
    }

    @Test
    fun `demo time capsule seed produces all four named kinds and marks every clip as demo`() {
        val now = at(2026, 12, 20, 10, 0)
        val seed = DemoProjectFactory.buildTimeCapsuleDemoSeed(
            projectId = 300L,
            now = now,
            zone = zone
        )
        assertEquals(DemoProjectFactory.TIME_CAPSULE_DEMO_TITLE, seed.project.title)
        assertTrue(seed.project.isDemoData)
        assertEquals(9, seed.clips.size)
        assertEquals(seed.clips.size, seed.sourceSceneIndices.size)
        assertTrue(seed.sourceSceneIndices.all { it in 0..4 })
        assertTrue(seed.clips.all { it.id == 0L && it.filePath.isBlank() })
        assertTrue(seed.clips.all { it.voiceNote.startsWith("[演示数据]") && it.visualTags.contains("演示数据") })
        assertTrue(seed.clips.all { it.engineTag == DemoProjectFactory.DEMO_ENGINE_TAG })

        val withIds = seed.clips.mapIndexed { index, clip -> clip.copy(id = 1_000L + index) }
        val capsules = TimeCapsuleEngine.generateCapsules(
            allClips = withIds,
            nowMs = now,
            zone = zone,
            demoProjectIds = setOf(300L)
        )
        val kinds = capsules.map { it.kind }
        assertTrue(kinds.contains(CapsuleKind.ON_THIS_DAY))
        assertTrue(kinds.contains(CapsuleKind.SEMESTER_REVIEW))
        assertTrue(kinds.contains(CapsuleKind.SAME_PLACE_REVISIT))
        assertTrue(kinds.contains(CapsuleKind.TRIP_REVISIT))
        assertTrue(kinds.contains(CapsuleKind.THEME_CLUSTER))
        assertTrue(capsules.all { it.isDemo })
        assertTrue(capsules.all { it.openingTitleDefault.startsWith("演示数据 · ") })
        assertTrue(capsules.all { it.clips.all { meta -> meta.isDemo } })

        val onThisDay = capsules.first { it.kind == CapsuleKind.ON_THIS_DAY }
        assertEquals("去年今日 · 12月20日", onThisDay.title)
        assertEquals(2, onThisDay.clips.size)
        val semester = capsules.first { it.kind == CapsuleKind.SEMESTER_REVIEW }
        assertEquals("本学期回顾 · 2026 秋", semester.title)
        assertTrue(semester.clips.size >= 2)
        val revisit = capsules.first { it.kind == CapsuleKind.SAME_PLACE_REVISIT }
        assertEquals("同店二刷对比 · 虚构街角咖啡小店", revisit.title)
        assertEquals("共 3 次到访", revisit.periodLabel)
        val trip = capsules.first { it.kind == CapsuleKind.TRIP_REVISIT }
        assertEquals("旅行重温 · 虚构滨海小城", trip.title)
        assertTrue(trip.clips.size >= 3)
        val reminder = TimeCapsuleEngine.buildReminder(capsules)!!
        assertTrue(reminder.hasOnThisDay)
        assertTrue(reminder.includesDemoData)
        assertEquals(onThisDay.id, reminder.highlightCapsuleId)
    }

    // ------------------------------------------------------------------
    // 编辑构建与提醒
    // ------------------------------------------------------------------

    @Test
    fun `buildEdit normalizes edited title and opening title and keeps demo label`() {
        val now = at(2026, 12, 20, 10, 0)
        val demoA = clip(
            at(2026, 10, 1, 12, 0), projectId = 5L, locationHint = "演示数据 · 街角咖啡",
            voiceNote = "[演示数据] 第一次来", visualTags = "演示数据,暖调美食"
        )
        val demoB = clip(
            at(2026, 11, 1, 12, 0), projectId = 5L, locationHint = "演示数据 · 街角咖啡",
            voiceNote = "[演示数据] 二刷", visualTags = "演示数据,暖调美食", durationMs = 6_000L
        )
        val realC = clip(at(2026, 10, 15, 12, 0), locationHint = "街角咖啡", voiceNote = "真实拍摄的探店片段")
        val draft = TimeCapsuleEngine.generateCapsules(listOf(demoA, demoB, realC), now, zone, setOf(5L))
            .first { it.kind == CapsuleKind.SAME_PLACE_REVISIT }
        assertEquals(3, draft.clips.size)
        assertTrue(draft.isDemo)

        val edited = TimeCapsuleEngine.buildEdit(
            draft = draft,
            title = "  我的二刷  ",
            openingTitle = "我的片头",
            openingSubtitle = "  首访与二刷  ",
            orderedClipIds = listOf(demoB.id, demoA.id, demoB.id, 9999L)
        )
        assertEquals("演示数据 · 我的二刷", edited.title)
        assertEquals("演示数据 · 我的片头", edited.openingTitle)
        assertEquals("首访与二刷", edited.openingSubtitle)
        assertEquals(listOf(demoB.id, demoA.id), edited.orderedClipIds)
        assertEquals(listOf(0, 1), edited.orderedClips.map { it.orderIndex })
        assertEquals(10_000L, edited.totalDurationMs)
        assertTrue(edited.isDemo)
        assertEquals("#E11D48", TimeCapsuleNaming.accentHex(edited.kind))
        assertTrue(edited.engineLabel.isNotBlank())

        // 去掉全部演示片段后，不再是演示草稿，标题自动去掉演示前缀
        val realOnly = TimeCapsuleEngine.buildEdit(
            draft = draft,
            title = "演示数据 · 只留真实素材",
            openingTitle = "真实片头",
            openingSubtitle = "",
            orderedClipIds = listOf(realC.id)
        )
        assertFalse(realOnly.isDemo)
        assertEquals("只留真实素材", realOnly.title)
        assertEquals("真实片头", realOnly.openingTitle)
        assertEquals(listOf(realC.id), realOnly.orderedClipIds)
    }

    @Test
    fun `buildEdit handles truncation fallbacks and invalid ordering`() {
        val now = at(2026, 12, 20, 10, 0)
        val a = clip(at(2026, 12, 1, 12, 0), voiceNote = "本学期片段 A")
        val b = clip(at(2026, 12, 2, 12, 0), voiceNote = "本学期片段 B")
        val draft = TimeCapsuleEngine.generateCapsules(listOf(a, b), now, zone)
            .first { it.kind == CapsuleKind.SEMESTER_REVIEW }

        val fallback = TimeCapsuleEngine.buildEdit(draft, "", "", "", emptyList())
        assertEquals("本学期回顾 · 2026 秋", fallback.title)
        assertEquals("本学期回顾 · 2026 秋", fallback.openingTitle)
        assertTrue(fallback.openingSubtitle.isNotBlank())
        assertTrue(fallback.openingSubtitle.length <= TimeCapsuleNaming.TITLE_CARD_MAX_SUBTITLE)
        assertEquals(listOf(a.id, b.id), fallback.orderedClipIds)
        assertFalse(fallback.isDemo)

        val truncated = TimeCapsuleEngine.buildEdit(
            draft = draft,
            title = "这是一个特别特别长的自定义回忆标题用来测试长度限制是否生效",
            openingTitle = "这是一个非常非常长的片头标题卡主标题内容",
            openingSubtitle = "这是一段非常非常长的片头副标题文案用来测试截断逻辑是否生效",
            orderedClipIds = listOf(b.id, a.id)
        )
        assertTrue(truncated.title.length <= TimeCapsuleNaming.PROJECT_TITLE_MAX)
        assertTrue(truncated.openingTitle.length <= TimeCapsuleNaming.TITLE_CARD_MAX_TITLE)
        assertTrue(truncated.openingSubtitle.length <= TimeCapsuleNaming.TITLE_CARD_MAX_SUBTITLE)
        assertTrue(truncated.openingTitle.endsWith("…"))
        assertTrue(truncated.openingSubtitle.endsWith("…"))
        assertEquals(listOf(b.id, a.id), truncated.orderedClipIds)
    }

    @Test
    fun `reminder prioritizes on this day and notes demo data`() {
        val now = at(2026, 12, 20, 10, 0)
        val demoLastYear = clip(
            at(2025, 12, 20, 11, 0), projectId = 3L, voiceNote = "[演示数据] 去年今日",
            visualTags = "演示数据", engineTag = "程序生成演示素材"
        )
        val current = clip(at(2026, 12, 1, 11, 0), voiceNote = "本学期")
        val capsules = TimeCapsuleEngine.generateCapsules(listOf(demoLastYear, current), now, zone, setOf(3L))
        val reminder = TimeCapsuleEngine.buildReminder(capsules)
        assertNotNull(reminder)
        assertEquals(true, reminder!!.hasOnThisDay)
        assertTrue(reminder.title.contains("去年今日"))
        assertTrue(reminder.body.contains("本地提醒（应用内）"))
        assertTrue(reminder.body.contains("含演示数据"))
        assertTrue(reminder.includesDemoData)
        val onThisDay = capsules.first { it.kind == CapsuleKind.ON_THIS_DAY }
        assertEquals(onThisDay.id, reminder.highlightCapsuleId)
        assertEquals(capsules.size, reminder.capsuleCount)

        val noOnThisDay = TimeCapsuleEngine.generateCapsules(listOf(current), now, zone)
        val general = TimeCapsuleEngine.buildReminder(noOnThisDay)!!
        assertFalse(general.hasOnThisDay)
        assertNull(general.highlightCapsuleId)
        assertTrue(general.title.contains("发现"))
        assertFalse(general.body.contains("含演示数据"))
    }
}
