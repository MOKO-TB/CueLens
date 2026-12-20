package com.cuelens.app

import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.compare.VersionCompareLogic.PlayheadMappingMode
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.CueRepository
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.NarrativeStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 成片版本对比纯逻辑（[VersionCompareLogic]）的 JVM 单元测试：
 * 覆盖版本摘要口径、版本差异 / 快照级差异、时间映射、快照物化预览与默认对比对选择。
 */
class VersionCompareLogicTest {

    // ---------------------------------------------------------------------
    // 测试数据构造
    // ---------------------------------------------------------------------

    private fun snap(
        id: Long,
        order: Int = id.toInt(),
        include: Boolean = true,
        trimStart: Long = 0L,
        trimEnd: Long = 4000L,
        subtitle: String = "",
        subtitleEn: String = "",
        voiceoverText: String = "",
        voiceoverPath: String = "",
        speed: Float = 1f,
        transition: String = "NONE",
        volume: Float = 1f,
        reason: String = ""
    ): ClipEditSnapshot = ClipEditSnapshot(
        clipId = id,
        timelineOrder = order,
        includeInEdit = include,
        trimStartMs = trimStart,
        trimEndMs = trimEnd,
        selectionReason = reason,
        subtitleDraft = subtitle,
        subtitleEn = subtitleEn,
        voiceoverText = voiceoverText,
        voiceoverPath = voiceoverPath,
        speed = speed,
        transitionType = transition,
        volumeGain = volume
    )

    private fun clip(
        id: Long,
        order: Int = id.toInt(),
        durationMs: Long = 4000L,
        trimStart: Long = 0L,
        trimEnd: Long = 0L,
        speed: Float = 1f,
        include: Boolean = true,
        subtitle: String = "",
        subtitleEn: String = "",
        transition: String = "NONE",
        volume: Float = 1f,
        brightness: Float = 0f,
        contrast: Float = 1f,
        saturation: Float = 1f,
        vignette: Float = 0f
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/cuelens_test_$id.mp4",
        durationMs = durationMs,
        shotType = "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 85,
        engineTag = "TEST",
        timelineOrder = order,
        includeInEdit = include,
        subtitleDraft = subtitle,
        subtitleEn = subtitleEn,
        trimStartMs = trimStart,
        trimEndMs = trimEnd,
        speed = speed,
        transitionType = transition,
        volumeGain = volume,
        brightness = brightness,
        contrast = contrast,
        saturation = saturation,
        vignette = vignette
    )

    private fun cue(
        clipId: Long,
        startMs: Long,
        endMs: Long,
        zh: String = "字幕",
        en: String = ""
    ): SubtitleCueEntity = SubtitleCueEntity(
        projectId = 1L,
        clipId = clipId,
        startMs = startMs,
        endMs = endMs,
        textZh = zh,
        textEn = en
    )

    private fun project(
        bgmTrack: String = "CAFE_LOFI",
        colorLut: String = "ORIGINAL",
        aspectRatio: String = "ORIGINAL",
        narrativeStyle: String = "GUIDE",
        customBgmPath: String = "",
        customBgmName: String = "",
        updatedAt: Long = 1_700_000_000_000L
    ): ProjectEntity = ProjectEntity(
        id = 1L,
        title = "测试项目",
        templateName = "CUSTOM",
        userIntent = "测试版本对比",
        bgmTrack = bgmTrack,
        colorLut = colorLut,
        aspectRatio = aspectRatio,
        narrativeStyle = narrativeStyle,
        customBgmPath = customBgmPath,
        customBgmName = customBgmName,
        updatedAt = updatedAt
    )

    private fun version(
        id: Long,
        name: String,
        snapshotsJson: String = "[]",
        createdAt: Long = 1_699_000_000_000L,
        bgmTrack: String = "CAFE_LOFI",
        colorLut: String = "ORIGINAL",
        aspectRatio: String = "ORIGINAL",
        narrativeStyle: String = "GUIDE",
        audiencePreset: String = "PUBLIC_GUIDE"
    ): TimelineVersionEntity = TimelineVersionEntity(
        id = id,
        projectId = 1L,
        name = name,
        audiencePreset = audiencePreset,
        narrativeStyle = narrativeStyle,
        bgmTrack = bgmTrack,
        colorLut = colorLut,
        aspectRatio = aspectRatio,
        snapshotsJson = snapshotsJson,
        createdAt = createdAt
    )

    // ---------------------------------------------------------------------
    // 时长口径
    // ---------------------------------------------------------------------

    @Test
    fun snapshotPlayDurationMs_matchesSaveFormulaAndClamps() {
        // (3000 - 1000) / 2.0 = 1000
        assertEquals(1000L, VersionCompareLogic.snapshotPlayDurationMs(snap(1, trimStart = 1000, trimEnd = 3000, speed = 2f)))
        // 源时长不足 500ms 时按 500ms 计
        assertEquals(500L, VersionCompareLogic.snapshotPlayDurationMs(snap(1, trimStart = 0, trimEnd = 100, speed = 1f)))
        // 速度上限 2.0：1000 / 2.0 = 500
        assertEquals(500L, VersionCompareLogic.snapshotPlayDurationMs(snap(1, trimStart = 0, trimEnd = 1000, speed = 5f)))
        // 速度下限 0.5：1000 / 0.5 = 2000
        assertEquals(2000L, VersionCompareLogic.snapshotPlayDurationMs(snap(1, trimStart = 0, trimEnd = 1000, speed = 0.1f)))
        // 500 / 2.0 = 250，但成片片段最短 300ms
        assertEquals(300L, VersionCompareLogic.snapshotPlayDurationMs(snap(1, trimStart = 0, trimEnd = 500, speed = 2f)))
        assertEquals(300L, VersionCompareLogic.snapshotPlayDurationMs(snap(1, trimStart = 0, trimEnd = 600, speed = 2f)))
    }

    @Test
    fun clipToSnapshot_mapsTrimEndZeroToDurationMs() {
        val c = clip(7, durationMs = 5000, trimStart = 500, trimEnd = 0, speed = 1f)
        val s = VersionCompareLogic.clipToSnapshot(c)
        assertEquals(7L, s.clipId)
        assertEquals(500L, s.trimStartMs)
        assertEquals(5000L, s.trimEndMs)
        assertEquals((5000L - 500L), VersionCompareLogic.clipPlayDurationMs(c))

        val trimmed = clip(8, durationMs = 6000, trimStart = 1000, trimEnd = 3000, speed = 2f)
        assertEquals(3000L, VersionCompareLogic.clipToSnapshot(trimmed).trimEndMs)
        assertEquals(1000L, VersionCompareLogic.clipPlayDurationMs(trimmed))
    }

    // ---------------------------------------------------------------------
    // 版本摘要
    // ---------------------------------------------------------------------

    @Test
    fun summarizeVersion_countsIncludedClipsAndDuration() {
        // 乱序输入，验证内部按 timelineOrder 排序
        val snapshots = listOf(
            snap(13, order = 3, trimStart = 500, trimEnd = 2500, subtitleEn = "Hi", voiceoverText = "配音文案", transition = "CROSS_DISSOLVE", volume = 1.2f),
            snap(12, order = 2, include = false, trimEnd = 5000, speed = 1.5f, subtitle = "被排除", voiceoverPath = "/v/3.wav", transition = "FLASH_WHITE", volume = 0.2f),
            snap(11, order = 1, trimStart = 1000, trimEnd = 3000, speed = 2f, volume = 0.5f),
            snap(10, order = 0, trimEnd = 4000, subtitle = "你好", voiceoverPath = "/v/1.wav", transition = "FADE_BLACK")
        )
        val v = version(
            id = 31,
            name = "攻略版",
            createdAt = 1_690_000_000_000L,
            bgmTrack = "UNKNOWN_BGM",
            colorLut = "FILM_DAILY",
            aspectRatio = "PORTRAIT_9_16",
            narrativeStyle = "DIARY",
            audiencePreset = "FRIENDS_FUN"
        )
        val s = VersionCompareLogic.summarizeVersion(v, snapshots)

        assertEquals(31L, s.versionId)
        assertEquals("攻略版", s.name)
        assertEquals(1_690_000_000_000L, s.createdAtMs)
        assertFalse(s.isCurrent)
        assertFalse(s.isEmpty)
        // 未知 BGM 字符串回退到既有 fromNameSafe 默认值
        assertEquals(BgmTrack.CAFE_LOFI, s.bgmTrack)
        assertEquals(ColorLutPreset.FILM_DAILY, s.colorLut)
        assertEquals(ExportAspectRatio.PORTRAIT_9_16, s.aspectRatio)
        assertEquals(NarrativeStyle.DIARY, s.narrativeStyle)
        assertEquals(AudiencePreset.FRIENDS_FUN, s.audiencePreset)

        assertEquals(4, s.totalClipCount)
        assertEquals(3, s.includedClipCount)
        // 4000 + 1000 + 2000
        assertEquals(7000L, s.totalDurationMs)
        assertEquals(2, s.subtitleCount)
        assertFalse(s.subtitleCountIsCueBased)
        assertEquals(2, s.subtitleClipCount)
        assertEquals(2, s.voiceoverCount)
        assertEquals(1, s.spedClipCount)
        assertEquals(2, s.trimmedClipCount)
        assertEquals(2, s.transitionCount)
        assertEquals(2, s.volumeAdjustedClipCount)
    }

    @Test
    fun summarizeVersion_emptySnapshotsAndUnknownEnumsAreSafe() {
        val v = version(
            id = 5,
            name = "空版本",
            snapshotsJson = "[]",
            bgmTrack = "??",
            colorLut = "??",
            aspectRatio = "??",
            narrativeStyle = "??",
            audiencePreset = "??"
        )
        val s = VersionCompareLogic.summarizeVersion(v, emptyList())
        assertTrue(s.isEmpty)
        assertEquals(0, s.totalClipCount)
        assertEquals(0, s.includedClipCount)
        assertEquals(0L, s.totalDurationMs)
        assertEquals(0, s.subtitleCount)
        assertEquals(0, s.voiceoverCount)
        assertEquals(BgmTrack.CAFE_LOFI, s.bgmTrack)
        assertEquals(ColorLutPreset.ORIGINAL, s.colorLut)
        assertEquals(ExportAspectRatio.ORIGINAL, s.aspectRatio)
        assertEquals(NarrativeStyle.GUIDE, s.narrativeStyle)
        assertNull(s.audiencePreset)
        assertEquals("探店 Lo-Fi", s.bgmLabel)
    }

    @Test
    fun summarizeCurrent_prefersTimedCueCountWhenPresent() {
        val clips = listOf(
            clip(1, order = 0, durationMs = 6000, subtitle = "第一句"),
            clip(2, order = 1, durationMs = 4000, trimStart = 1000, trimEnd = 0, speed = 1.5f)
        )
        val cues = listOf(
            cue(1, 0L, 1000L, "第一句"),
            cue(1, 1000L, 2000L, "第二句"),
            cue(1, 2000L, 3000L, "第三句"),
            cue(2, 0L, 800L, "   ") // 空白字幕不计
        )
        val p = project(bgmTrack = "CAFE_LOFI", updatedAt = 1_710_000_000_000L)
        val s = VersionCompareLogic.summarizeCurrent(p, clips, cues)

        assertTrue(s.isCurrent)
        assertEquals(VersionCompareLogic.CURRENT_VERSION_ID, s.versionId)
        assertEquals(VersionCompareLogic.CURRENT_VERSION_NAME, s.name)
        assertEquals(1_710_000_000_000L, s.createdAtMs)
        assertEquals(2, s.totalClipCount)
        assertEquals(2, s.includedClipCount)
        // 6000 + (4000 - 1000) / 1.5 = 6000 + 2000
        assertEquals(8000L, s.totalDurationMs)
        assertEquals(3, s.subtitleCount)
        assertTrue(s.subtitleCountIsCueBased)
        assertEquals(1, s.subtitleClipCount)
        assertEquals(1, s.spedClipCount)
        assertEquals(1, s.trimmedClipCount)
        assertEquals("探店 Lo-Fi", s.bgmLabel)
    }

    @Test
    fun summarizeCurrent_fallsBackToDraftWhenNoValidCues() {
        val clips = listOf(
            clip(1, order = 0, subtitle = "甲"),
            clip(2, order = 1, subtitleEn = "En"),
            clip(3, order = 2, include = false, subtitle = "被排除"),
            clip(4, order = 3)
        )
        // 仅有被排除片段的字幕 / 空字幕 → 回退到入选片段字幕草稿
        val cues = listOf(
            cue(3, 0L, 1000L, "排除片段字幕"),
            cue(1, 0L, 500L, "  ")
        )
        val s = VersionCompareLogic.summarizeCurrent(project(), clips, cues)
        assertFalse(s.subtitleCountIsCueBased)
        assertEquals(2, s.subtitleCount)
        assertEquals(2, s.subtitleClipCount)
        assertEquals(4, s.totalClipCount)
        assertEquals(3, s.includedClipCount)
        assertEquals(12000L, s.totalDurationMs)
    }

    @Test
    fun summarizeCurrent_customBgmLabelAndBlankCuesIgnored() {
        val p = project(
            bgmTrack = "NONE",
            customBgmPath = "/tmp/custom_bgm.wav",
            customBgmName = "我的配乐.wav"
        )
        val clips = listOf(clip(1, order = 0, subtitle = "草稿"))
        val s = VersionCompareLogic.summarizeCurrent(
            p,
            clips,
            listOf(cue(1, 0L, 500L, ""), cue(1, 500L, 1000L, "  ", ""))
        )
        assertEquals("自定义配乐（我的配乐.wav）", s.bgmLabel)
        assertFalse("空白字幕句不触发逐句口径", s.subtitleCountIsCueBased)
        assertEquals(1, s.subtitleCount)

        val noName = VersionCompareLogic.summarizeCurrent(p.copy(customBgmName = ""), clips, emptyList())
        assertEquals("自定义配乐", noName.bgmLabel)
    }

    // ---------------------------------------------------------------------
    // 版本差异
    // ---------------------------------------------------------------------

    @Test
    fun diff_identicalSummariesAndSnapshots_reportNoDifferences() {
        val snaps = listOf(
            snap(1, order = 0, trimEnd = 3000, subtitle = "你好", transition = "FADE_BLACK"),
            snap(2, order = 1, trimEnd = 4000, speed = 2f, volume = 0.8f)
        )
        fun summaryOf(id: Long, name: String) = VersionCompareLogic.summarizeSnapshots(
            versionId = id,
            name = name,
            createdAtMs = 100L,
            bgmTrack = BgmTrack.CITY_CHILL,
            colorLut = ColorLutPreset.CYBER_NIGHT,
            aspectRatio = ExportAspectRatio.SOCIAL_3_4,
            narrativeStyle = NarrativeStyle.HUMOR,
            audiencePreset = AudiencePreset.FRIENDS_FUN,
            snapshots = snaps
        )

        val left = summaryOf(1L, "A")
        val right = summaryOf(2L, "B")
        val diff = VersionCompareLogic.diff(left, right, snaps, snaps)

        assertFalse(diff.hasDifferences)
        assertEquals(0, diff.changedRowCount)
        assertEquals("两版本内容一致，无差异", diff.summaryLine)
        assertFalse(diff.snapshotDiff.hasChanges)
        val editRow = diff.rows.single { it.key == "clipEdits" }
        assertFalse(editRow.changed)
        assertEquals("无片段级改动", editRow.rightText)
        // 行顺序与字段完整性
        assertEquals(
            listOf(
                "clips", "duration", "bgm", "lut", "aspect", "style",
                "subtitles", "subtitleClips", "voiceover", "speed", "trim",
                "transition", "volume", "clipEdits"
            ),
            diff.rows.map { it.key }
        )
    }

    @Test
    fun diff_detectsSummaryLevelChangesAndFormatsDelta() {
        val leftSnaps = listOf(
            snap(1, order = 0, trimEnd = 4000, subtitle = "你好", voiceoverPath = "/v/1.wav"),
            snap(2, order = 1, trimEnd = 4000)
        )
        val rightSnaps = listOf(
            snap(1, order = 0, trimEnd = 3000, subtitle = "你好"),
            snap(2, order = 1, include = false, trimEnd = 4000)
        )
        val left = VersionCompareLogic.summarizeSnapshots(
            versionId = 1L, name = "攻略版", createdAtMs = 1L,
            bgmTrack = BgmTrack.CAFE_LOFI, colorLut = ColorLutPreset.ORIGINAL,
            aspectRatio = ExportAspectRatio.ORIGINAL, narrativeStyle = NarrativeStyle.GUIDE,
            audiencePreset = AudiencePreset.PUBLIC_GUIDE, snapshots = leftSnaps
        )
        val right = VersionCompareLogic.summarizeSnapshots(
            versionId = 2L, name = "好友版", createdAtMs = 2L,
            bgmTrack = BgmTrack.CITY_CHILL, colorLut = ColorLutPreset.CYBER_NIGHT,
            aspectRatio = ExportAspectRatio.PORTRAIT_9_16, narrativeStyle = NarrativeStyle.HUMOR,
            audiencePreset = AudiencePreset.FRIENDS_FUN, snapshots = rightSnaps
        )
        // 不传快照：仅比较版本摘要，不含 clipEdits 行
        val diff = VersionCompareLogic.diff(left, right)

        assertTrue(diff.hasDifferences)
        assertEquals(
            listOf("clips", "duration", "bgm", "lut", "aspect", "style", "voiceover"),
            diff.changedRows.map { it.key }
        )
        assertEquals(7, diff.changedRowCount)
        assertTrue(diff.rows.none { it.key == "clipEdits" })

        val byKey = diff.rows.associateBy { it.key }
        assertEquals("入选 2 / 共 2 段", byKey.getValue("clips").leftText)
        assertEquals("入选 1 / 共 2 段", byKey.getValue("clips").rightText)
        assertEquals("8.0s", byKey.getValue("duration").leftText)
        assertEquals("3.0s", byKey.getValue("duration").rightText)
        assertEquals("B 比 A -5.0s", byKey.getValue("duration").note)
        assertEquals("探店 Lo-Fi", byKey.getValue("bgm").leftText)
        assertEquals("城市 Chill", byKey.getValue("bgm").rightText)
        assertEquals("原片自然", byKey.getValue("lut").leftText)
        assertEquals("赛博夜景", byKey.getValue("lut").rightText)
        assertEquals("原画幅", byKey.getValue("aspect").leftText)
        assertEquals("竖屏 9:16", byKey.getValue("aspect").rightText)
        assertEquals("种草攻略", byKey.getValue("style").leftText)
        assertEquals("搞笑吐槽", byKey.getValue("style").rightText)
        assertEquals("1 条（草稿）", byKey.getValue("subtitles").leftText)
        assertEquals("1 条（草稿）", byKey.getValue("subtitles").rightText)
        assertFalse(byKey.getValue("subtitles").changed)
        assertEquals("1 段", byKey.getValue("voiceover").leftText)
        assertEquals("0 段", byKey.getValue("voiceover").rightText)
        assertEquals("", byKey.getValue("bgm").note)
        assertTrue(diff.summaryLine.startsWith("B 相对 A 共 7 项差异："))
        assertTrue(diff.summaryLine.endsWith("（时长 -5.0s）"))
    }

    @Test
    fun diff_subtitleCountBasisCountsAsChanged() {
        val clips = listOf(clip(1, order = 0, subtitle = "第一句"))
        val current = VersionCompareLogic.summarizeCurrent(
            project(), clips, listOf(cue(1, 0L, 1000L, "第一句"))
        )
        val saved = VersionCompareLogic.summarizeSnapshots(
            versionId = 9L, name = "攻略版", createdAtMs = 1L,
            bgmTrack = BgmTrack.CAFE_LOFI, colorLut = ColorLutPreset.ORIGINAL,
            aspectRatio = ExportAspectRatio.ORIGINAL, narrativeStyle = NarrativeStyle.GUIDE,
            audiencePreset = AudiencePreset.PUBLIC_GUIDE,
            snapshots = listOf(snap(1, order = 0, trimEnd = 4000, subtitle = "第一句"))
        )
        val diff = VersionCompareLogic.diff(current, saved)
        val row = diff.rows.single { it.key == "subtitles" }
        assertEquals("1 条", row.leftText)
        assertEquals("1 条（草稿）", row.rightText)
        assertTrue("同为 1 条但口径不同（逐句 vs 草稿）应标记为差异", row.changed)
    }

    @Test
    fun diffSnapshots_separatesFieldEditsFromReorder() {
        val left = listOf(
            snap(1, order = 0, trimEnd = 4000),
            snap(2, order = 1, trimEnd = 4000),
            snap(3, order = 2, trimEnd = 4000)
        )
        val right = listOf(
            snap(2, order = 0, trimEnd = 4000),
            snap(1, order = 1, trimEnd = 3000, speed = 2f),
            snap(3, order = 2, trimEnd = 4000)
        )
        val snapshotDiff = VersionCompareLogic.diffSnapshots(left, right)
        assertEquals(emptyList<Long>(), snapshotDiff.onlyInLeftClipIds)
        assertEquals(emptyList<Long>(), snapshotDiff.onlyInRightClipIds)
        assertEquals(listOf(1L, 2L), snapshotDiff.orderChangedClipIds)
        assertEquals(listOf(1L), snapshotDiff.changedClipIds)
        assertTrue(snapshotDiff.hasChanges)

        val leftSummary = VersionCompareLogic.summarizeSnapshots(
            versionId = 1L, name = "A", createdAtMs = 1L,
            bgmTrack = BgmTrack.CAFE_LOFI, colorLut = ColorLutPreset.ORIGINAL,
            aspectRatio = ExportAspectRatio.ORIGINAL, narrativeStyle = NarrativeStyle.GUIDE,
            audiencePreset = null, snapshots = left
        )
        val rightSummary = VersionCompareLogic.summarizeSnapshots(
            versionId = 2L, name = "B", createdAtMs = 2L,
            bgmTrack = BgmTrack.CAFE_LOFI, colorLut = ColorLutPreset.ORIGINAL,
            aspectRatio = ExportAspectRatio.ORIGINAL, narrativeStyle = NarrativeStyle.GUIDE,
            audiencePreset = null, snapshots = right
        )
        assertEquals(12000L, leftSummary.totalDurationMs)
        assertEquals(9500L, rightSummary.totalDurationMs)

        val diff = VersionCompareLogic.diff(leftSummary, rightSummary, left, right)
        val editRow = diff.rows.single { it.key == "clipEdits" }
        assertTrue(editRow.changed)
        assertEquals("3 段快照", editRow.leftText)
        assertEquals("参数不同 1 段 · 顺序变化 2 段", editRow.rightText)
        assertTrue(diff.changedRows.any { it.key == "speed" })
        assertTrue(diff.changedRows.any { it.key == "duration" })
    }

    @Test
    fun diffSnapshots_addedRemovedAndExcludeFlag() {
        val left = listOf(
            snap(1, order = 0),
            snap(2, order = 1),
            snap(3, order = 2)
        )
        val right = listOf(
            snap(1, order = 0),
            snap(3, order = 1, include = false),
            snap(4, order = 2)
        )
        val snapshotDiff = VersionCompareLogic.diffSnapshots(left, right)
        assertEquals(listOf(2L), snapshotDiff.onlyInLeftClipIds)
        assertEquals(listOf(4L), snapshotDiff.onlyInRightClipIds)
        // 排除片段 3 后，共有入选片段 [1] 的顺序未变
        assertEquals(emptyList<Long>(), snapshotDiff.orderChangedClipIds)
        assertEquals(listOf(3L), snapshotDiff.changedClipIds)
        assertTrue(snapshotDiff.hasChanges)

        val leftSummary = VersionCompareLogic.summarizeSnapshots(
            versionId = 1L, name = "A", createdAtMs = 1L,
            bgmTrack = BgmTrack.CAFE_LOFI, colorLut = ColorLutPreset.ORIGINAL,
            aspectRatio = ExportAspectRatio.ORIGINAL, narrativeStyle = NarrativeStyle.GUIDE,
            audiencePreset = null, snapshots = left
        )
        val rightSummary = VersionCompareLogic.summarizeSnapshots(
            versionId = 2L, name = "B", createdAtMs = 2L,
            bgmTrack = BgmTrack.CAFE_LOFI, colorLut = ColorLutPreset.ORIGINAL,
            aspectRatio = ExportAspectRatio.ORIGINAL, narrativeStyle = NarrativeStyle.GUIDE,
            audiencePreset = null, snapshots = right
        )
        val diff = VersionCompareLogic.diff(leftSummary, rightSummary, left, right)
        val editRow = diff.rows.single { it.key == "clipEdits" }
        assertTrue(editRow.changed)
        assertEquals("参数不同 1 段 · B 新增 1 段 · B 缺失 1 段", editRow.rightText)
    }

    @Test
    fun diffSnapshots_speedAndVolumeWithinEpsilonAreNotChanges() {
        val left = listOf(snap(1, order = 0, speed = 1.0f, volume = 1.0f, transition = "NONE"))
        val right = listOf(snap(1, order = 0, speed = 1.002f, volume = 0.998f, transition = "NONE"))
        val snapshotDiff = VersionCompareLogic.diffSnapshots(left, right)
        assertFalse(snapshotDiff.hasChanges)

        val realChange = VersionCompareLogic.diffSnapshots(
            left,
            listOf(snap(1, order = 0, speed = 1.5f))
        )
        assertEquals(listOf(1L), realChange.changedClipIds)
    }

    // ---------------------------------------------------------------------
    // 时间映射
    // ---------------------------------------------------------------------

    @Test
    fun mapGlobalTime_scalesProportionallyAndClamps() {
        assertEquals(5000L, VersionCompareLogic.mapGlobalTime(2500L, 5000L, 10000L))
        assertEquals(1000L, VersionCompareLogic.mapGlobalTime(2500L, 10000L, 4000L))
        assertEquals(0L, VersionCompareLogic.mapGlobalTime(0L, 5000L, 10000L))
        assertEquals(0L, VersionCompareLogic.mapGlobalTime(-100L, 5000L, 10000L))
        assertEquals(10000L, VersionCompareLogic.mapGlobalTime(5000L, 5000L, 10000L))
        assertEquals(10000L, VersionCompareLogic.mapGlobalTime(9999L, 5000L, 10000L))
        assertEquals(0L, VersionCompareLogic.mapGlobalTime(1000L, 0L, 10000L))
        assertEquals(0L, VersionCompareLogic.mapGlobalTime(1000L, 5000L, 0L))
        assertEquals(3L, VersionCompareLogic.mapGlobalTime(1L, 3L, 10L))
        assertEquals(7L, VersionCompareLogic.mapGlobalTime(2L, 3L, 10L))
    }

    @Test
    fun mapPlayhead_sameClipKeepsMaterialOffsetAligned() {
        val source = listOf(
            snap(1, order = 0, trimStart = 0, trimEnd = 4000),
            snap(2, order = 1, trimStart = 1000, trimEnd = 5000)
        )
        val target = listOf(
            snap(1, order = 0, trimStart = 0, trimEnd = 4000),
            snap(2, order = 1, trimStart = 2000, trimEnd = 5000, speed = 1f),
            snap(3, order = 2, trimStart = 0, trimEnd = 2000)
        )
        val mapping = VersionCompareLogic.mapPlayhead(source, target, 5500L)
        assertEquals(PlayheadMappingMode.SAME_CLIP, mapping.mode)
        assertEquals(2L, mapping.sourceClipId)
        assertEquals(2L, mapping.targetClipId)
        assertEquals(5500L, mapping.sourceGlobalMs)
        // 目标版本中片段 2 从全局 4000ms 开始，偏移 1500ms
        assertEquals(5500L, mapping.targetGlobalMs)
        // 目标版本片段 2 的素材起点为 2000ms
        assertEquals(3500L, mapping.targetClipSourceMs)
    }

    @Test
    fun mapPlayhead_sameClipConvertsOffsetByTargetSpeedAndClamps() {
        val source = listOf(snap(1, order = 0, trimStart = 1000, trimEnd = 3000, speed = 1f))
        val target = listOf(snap(1, order = 0, trimStart = 500, trimEnd = 3500, speed = 2f))
        // 源偏移 1000ms（播放时间）→ 目标播放时间 1000ms（上限 1500ms）→ 素材偏移 2000ms
        val mid = VersionCompareLogic.mapPlayhead(source, target, 1000L)
        assertEquals(PlayheadMappingMode.SAME_CLIP, mid.mode)
        assertEquals(1000L, mid.targetGlobalMs)
        assertEquals(2500L, mid.targetClipSourceMs)

        // 源偏移 1800ms 超过目标片段播放时长 1500ms → 夹取到目标片段末尾
        val tail = VersionCompareLogic.mapPlayhead(source, target, 1800L)
        assertEquals(PlayheadMappingMode.SAME_CLIP, tail.mode)
        assertEquals(1500L, tail.targetGlobalMs)
        assertEquals(3500L, tail.targetClipSourceMs)
        assertEquals(1L, tail.targetClipId)
    }

    @Test
    fun mapPlayhead_fallsBackToProportionalWhenClipMissing() {
        val source = listOf(
            snap(1, order = 0, trimStart = 0, trimEnd = 4000),
            snap(2, order = 1, trimStart = 0, trimEnd = 4000)
        )
        val target = listOf(
            snap(1, order = 0, trimStart = 0, trimEnd = 2000),
            snap(3, order = 1, trimStart = 0, trimEnd = 4000)
        )
        val mapping = VersionCompareLogic.mapPlayhead(source, target, 6000L)
        assertEquals(PlayheadMappingMode.PROPORTIONAL, mapping.mode)
        assertEquals(2L, mapping.sourceClipId)
        assertEquals(3L, mapping.targetClipId)
        assertEquals(6000L, mapping.sourceGlobalMs)
        // 6000 / 8000 * 6000 = 4500
        assertEquals(4500L, mapping.targetGlobalMs)
        // 目标片段 3 从 2000ms 开始，局部偏移 2500ms，速度 1.0
        assertEquals(2500L, mapping.targetClipSourceMs)
    }

    @Test
    fun mapPlayhead_clampsOutOfRangeAndHandlesEmptySides() {
        val source = listOf(snap(1, order = 0, trimStart = 0, trimEnd = 4000))
        val target = listOf(snap(1, order = 0, trimStart = 500, trimEnd = 4500))

        val negative = VersionCompareLogic.mapPlayhead(source, target, -50L)
        assertEquals(PlayheadMappingMode.SAME_CLIP, negative.mode)
        assertEquals(0L, negative.sourceGlobalMs)
        assertEquals(0L, negative.targetGlobalMs)
        assertEquals(500L, negative.targetClipSourceMs)

        val beyond = VersionCompareLogic.mapPlayhead(source, target, 99999L)
        assertEquals(PlayheadMappingMode.SAME_CLIP, beyond.mode)
        assertEquals(4000L, beyond.sourceGlobalMs)
        assertEquals(4000L, beyond.targetGlobalMs)
        assertEquals(4500L, beyond.targetClipSourceMs)

        val emptySource = VersionCompareLogic.mapPlayhead(emptyList(), target, 1000L)
        assertEquals(PlayheadMappingMode.EMPTY, emptySource.mode)
        assertNull(emptySource.sourceClipId)
        assertNull(emptySource.targetClipId)
        assertEquals(0L, emptySource.targetGlobalMs)

        val emptyTarget = VersionCompareLogic.mapPlayhead(source, emptyList(), 1000L)
        assertEquals(PlayheadMappingMode.EMPTY, emptyTarget.mode)
        assertEquals(0L, emptyTarget.targetClipSourceMs)

        val allExcluded = VersionCompareLogic.mapPlayhead(
            listOf(snap(1, order = 0, include = false)),
            target,
            1000L
        )
        assertEquals(PlayheadMappingMode.EMPTY, allExcluded.mode)
    }

    // ---------------------------------------------------------------------
    // 快照物化预览
    // ---------------------------------------------------------------------

    @Test
    fun materializeVersionClips_overridesSnapshottedFieldsAndKeepsOthers() {
        val current = listOf(
            clip(1, order = 0, durationMs = 6000, subtitle = "旧字幕", brightness = 0.25f, contrast = 1.2f),
            clip(2, order = 1, durationMs = 5000, subtitle = "当前字幕", brightness = -0.1f, vignette = 0.3f),
            clip(3, order = 2, durationMs = 4000)
        )
        val snapshots = listOf(
            snap(2, order = 0, include = true, trimStart = 500, trimEnd = 3500, speed = 1.5f, transition = "FADE_BLACK", volume = 0.6f, subtitle = "B字幕", voiceoverPath = "/v/2.wav"),
            snap(1, order = 1, include = false, trimStart = 100, trimEnd = 2000, subtitle = "A"),
            snap(99, order = 2, include = true, trimEnd = 3000)
        )
        val result = VersionCompareLogic.materializeVersionClips(current, snapshots)

        assertEquals(listOf(2L, 1L), result.map { it.id })
        val first = result[0]
        assertEquals(0, first.timelineOrder)
        assertTrue(first.includeInEdit)
        assertEquals(500L, first.trimStartMs)
        assertEquals(3500L, first.trimEndMs)
        assertEquals(1.5f, first.speed, 0.001f)
        assertEquals("FADE_BLACK", first.transitionType)
        assertEquals(0.6f, first.volumeGain, 0.001f)
        assertEquals("B字幕", first.subtitleDraft)
        assertEquals("/v/2.wav", first.voiceoverPath)
        // 快照未保存的字段沿用当前片段
        assertEquals(-0.1f, first.brightness, 0.001f)
        assertEquals(0.3f, first.vignette, 0.001f)
        assertEquals("/tmp/cuelens_test_2.mp4", first.filePath)

        val second = result[1]
        assertEquals(1L, second.id)
        assertEquals(1, second.timelineOrder)
        assertFalse(second.includeInEdit)
        assertEquals(100L, second.trimStartMs)
        assertEquals(2000L, second.trimEndMs)
        assertEquals("A", second.subtitleDraft)
        assertEquals(0.25f, second.brightness, 0.001f)
        assertEquals(1.2f, second.contrast, 0.001f)
    }

    @Test
    fun materializeVersionClips_clampsSpeed() {
        val current = listOf(clip(1, order = 0))
        val fast = VersionCompareLogic.materializeVersionClips(current, listOf(snap(1, speed = 9f)))
        assertEquals(2.0f, fast.single().speed, 0.001f)
        val slow = VersionCompareLogic.materializeVersionClips(current, listOf(snap(1, speed = 0.05f)))
        assertEquals(0.5f, slow.single().speed, 0.001f)
    }

    // ---------------------------------------------------------------------
    // 对比选项 / 默认对比对
    // ---------------------------------------------------------------------

    @Test
    fun pickDefaultComparePair_handlesAllCases() {
        fun optionsOf(vararg versions: TimelineVersionEntity): List<VersionCompareLogic.VersionCompareOption> =
            VersionCompareLogic.buildCompareOptions(
                project = project(),
                currentClips = emptyList(),
                currentSubtitleCues = emptyList(),
                versions = versions.toList(),
                decodeSnapshots = { CueRepository.decodeSnapshotsJson(it) }
            )

        assertNull(VersionCompareLogic.pickDefaultComparePair(optionsOf(), "主时间线"))

        val onlyGuide = optionsOf(version(11, "攻略版"))
        // 只有一份版本时：A=该版本快照（基准），B=当前编辑中（无论它是否正是当前应用版本）
        assertEquals(11L to 0L, VersionCompareLogic.pickDefaultComparePair(onlyGuide, "攻略版"))
        assertEquals(11L to 0L, VersionCompareLogic.pickDefaultComparePair(onlyGuide, "原主时间线"))

        val two = optionsOf(version(22, "好友版"), version(11, "攻略版"))
        assertEquals(11L to 22L, VersionCompareLogic.pickDefaultComparePair(two, "攻略版"))
        assertEquals(22L to 11L, VersionCompareLogic.pickDefaultComparePair(two, "好友版"))

        val three = optionsOf(version(33, "回忆版"), version(22, "好友版"), version(11, "攻略版"))
        // 当前版本名不在列表 → A=最新（回忆版），B=次新（好友版）
        assertEquals(33L to 22L, VersionCompareLogic.pickDefaultComparePair(three, "不存在的版本"))
    }

    @Test
    fun buildCompareOptions_separatesCurrentCuesFromSnapshotDrafts() {
        val p = project(
            bgmTrack = "CAFE_LOFI",
            colorLut = "FILM_DAILY",
            aspectRatio = "PORTRAIT_9_16",
            narrativeStyle = "DIARY",
            customBgmPath = "/tmp/custom_bgm.wav",
            customBgmName = "my_bgm.wav",
            updatedAt = 1_700_000_000_000L
        )
        val clips = listOf(
            clip(2, order = 1, durationMs = 4000, trimStart = 1000, trimEnd = 3000, speed = 2.0f, subtitle = "旧稿", transition = "FADE_BLACK"),
            clip(1, order = 0, durationMs = 6000, subtitle = "第一句")
        )
        val cues = listOf(
            cue(1, 0L, 1000L, "第一句"),
            cue(1, 1000L, 2000L, "第二句"),
            cue(1, 2000L, 3000L, "第三句")
        )
        val snapshotList = listOf(
            snap(2, order = 0, include = true, trimStart = 500, trimEnd = 2500, speed = 1f, subtitle = "快版字幕", transition = "FLASH_WHITE"),
            snap(1, order = 1, include = false, subtitle = "停用")
        )
        val v = version(
            id = 21,
            name = "攻略版",
            createdAt = 1_699_000_000_000L,
            bgmTrack = "CITY_CHILL",
            colorLut = "CYBER_NIGHT",
            aspectRatio = "LANDSCAPE_16_9",
            narrativeStyle = "HUMOR",
            audiencePreset = "FRIENDS_FUN",
            snapshotsJson = CueRepository.encodeSnapshotsJson(snapshotList)
        )

        val options = VersionCompareLogic.buildCompareOptions(
            project = p,
            currentClips = clips,
            currentSubtitleCues = cues,
            versions = listOf(v),
            decodeSnapshots = { CueRepository.decodeSnapshotsJson(it) }
        )
        assertEquals(2, options.size)

        val current = options[0]
        assertTrue(current.isCurrent)
        assertEquals(0L, current.versionId)
        assertEquals(VersionCompareLogic.CURRENT_VERSION_NAME, current.name)
        assertEquals(p.updatedAt, current.createdAtMs)
        assertEquals(listOf(1L, 2L), current.previewClips.map { it.id })
        assertEquals(3, current.subtitleCues.size)
        assertEquals("/tmp/custom_bgm.wav", current.customBgmPath)
        assertEquals("自定义配乐（my_bgm.wav）", current.summary.bgmLabel)
        assertEquals(ColorLutPreset.FILM_DAILY, current.colorLut)
        assertEquals(ExportAspectRatio.PORTRAIT_9_16, current.aspectRatio)
        assertEquals(NarrativeStyle.DIARY, current.summary.narrativeStyle)
        assertEquals(3, current.summary.subtitleCount)
        assertTrue(current.summary.subtitleCountIsCueBased)
        assertEquals(2, current.summary.subtitleClipCount)
        // 6000 + (3000 - 1000) / 2.0 = 7000
        assertEquals(7000L, current.summary.totalDurationMs)
        assertNull(current.entity)

        val saved = options[1]
        assertFalse(saved.isCurrent)
        assertEquals(21L, saved.versionId)
        assertEquals("攻略版", saved.name)
        assertEquals(1_699_000_000_000L, saved.createdAtMs)
        assertEquals(v, saved.entity)
        assertEquals(BgmTrack.CITY_CHILL, saved.bgmTrack)
        assertEquals(ColorLutPreset.CYBER_NIGHT, saved.colorLut)
        assertEquals(ExportAspectRatio.LANDSCAPE_16_9, saved.aspectRatio)
        // 快照不保存自定义 BGM，快照侧预览不沿用当前自定义配乐
        assertEquals("", saved.customBgmPath)
        assertEquals("城市 Chill", saved.summary.bgmLabel)
        // 快照侧不混入当前时间轴逐句字幕，仅使用快照字幕草稿
        assertTrue(saved.subtitleCues.isEmpty())
        assertEquals(1, saved.summary.subtitleCount)
        assertFalse(saved.summary.subtitleCountIsCueBased)
        assertEquals(
            "1 条（草稿）",
            VersionCompareLogic.diff(current.summary, saved.summary).rows.single { it.key == "subtitles" }.rightText
        )
        assertEquals(2000L, saved.summary.totalDurationMs)
        assertEquals(1, saved.summary.includedClipCount)
        assertEquals(2, saved.summary.totalClipCount)
        assertEquals(1, saved.summary.transitionCount)

        assertEquals(listOf(2L, 1L), saved.previewClips.map { it.id })
        val previewClip2 = saved.previewClips[0]
        assertEquals(500L, previewClip2.trimStartMs)
        assertEquals(2500L, previewClip2.trimEndMs)
        assertEquals("快版字幕", previewClip2.subtitleDraft)
        assertEquals("FLASH_WHITE", previewClip2.transitionType)
        assertFalse(saved.previewClips[1].includeInEdit)

        val snapshotsDiff = VersionCompareLogic.diff(
            left = current.summary,
            right = saved.summary,
            leftSnapshots = VersionCompareLogic.snapshotsFromClips(current.previewClips),
            rightSnapshots = snapshotList
        )
        assertTrue(snapshotsDiff.hasDifferences)
        val changedKeys = snapshotsDiff.changedRows.map { it.key }.toSet()
        assertTrue(changedKeys.containsAll(setOf("clips", "duration", "bgm", "lut", "aspect", "style", "subtitles", "subtitleClips", "speed", "clipEdits")))
        assertFalse("两侧均有 1 段转场", changedKeys.contains("transition"))
        assertFalse("两侧均有 1 段裁剪（trimStart > 0）", changedKeys.contains("trim"))
        assertFalse("两侧均无配音片段", changedKeys.contains("voiceover"))
        assertEquals("参数不同 2 段", snapshotsDiff.rows.single { it.key == "clipEdits" }.rightText)
        assertNotNull(VersionCompareLogic.pickDefaultComparePair(options, "攻略版"))
        assertEquals(21L to 0L, VersionCompareLogic.pickDefaultComparePair(options, "攻略版"))
    }
}
