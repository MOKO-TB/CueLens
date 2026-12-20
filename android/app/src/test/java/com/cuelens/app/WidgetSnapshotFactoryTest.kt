package com.cuelens.app

import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.feedback.FeedbackPanelSnapshot
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.widget.WidgetHighlight
import com.cuelens.app.widget.WidgetHighlightSelector
import com.cuelens.app.widget.WidgetHomeSnapshot
import com.cuelens.app.widget.WidgetSnapshotFactory
import com.cuelens.app.WidgetTestFixtures.NOW
import com.cuelens.app.WidgetTestFixtures.clip
import com.cuelens.app.WidgetTestFixtures.emptySnapshot
import com.cuelens.app.WidgetTestFixtures.fact
import com.cuelens.app.WidgetTestFixtures.fullInput
import com.cuelens.app.WidgetTestFixtures.fullSnapshot
import com.cuelens.app.WidgetTestFixtures.project
import com.cuelens.app.WidgetTestFixtures.slot
import com.cuelens.app.WidgetTestFixtures.subtitle
import com.cuelens.app.WidgetTestFixtures.telemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSnapshotFactoryTest {

    @Test
    fun `full input builds complete honest snapshot`() {
        val snap = fullSnapshot()

        assertEquals(1L, snap.projectId)
        assertEquals("西湖周末日记", snap.projectTitle)
        assertFalse(snap.isDemoData)
        assertEquals(2, snap.clipCount)
        assertEquals(2, snap.includedClipCount)
        assertEquals(9_000L, snap.timelineDurationMs)
        assertEquals(1, snap.coveredSlots)
        assertEquals(3, snap.totalSlots)
        assertEquals(33, snap.completionPercent)
        assertEquals(1, snap.missingSlotCount)
        assertEquals(1, snap.lowQualitySlotCount)
        assertEquals(2, snap.actionableGapCount)
        assertEquals(listOf(103L, 102L), snap.gaps.map { it.slotId })
        assertEquals(listOf("MISSING", "LOW_QUALITY"), snap.gaps.map { it.statusKey })
        assertEquals(listOf("缺失", "画质偏低"), snap.gaps.map { it.statusLabel })
        assertEquals("现场口述", snap.gaps[0].shotTypeLabel)
        assertEquals("特写/细节", snap.gaps[1].shotTypeLabel)

        assertEquals(4, snap.factsTotal)
        assertEquals(2, snap.factsVerified)
        assertEquals(2, snap.factsNeedsReview)
        assertEquals(1, snap.factsPendingConflict)

        assertEquals(listOf("湖边开场与第一印象", "咖啡店里的慢时光"), snap.chapters.map { it.title })
        assertFalse(snap.chaptersStale)
        assertEquals("端侧规则（离线）", snap.chapterSourceLabel)

        assertEquals("傍晚的西湖边，风很轻", snap.highlight?.text)
        assertEquals("字幕", snap.highlight?.sourceLabel)

        assertEquals("西湖周末日记", snap.recentExportProjectTitle)
        assertEquals("xihu_final.mp4", snap.recentExportFileName)
        assertEquals(3, snap.projectCount)
        assertEquals(2, snap.exportedProjectCount)

        assertEquals(3, snap.telemetryCount)
        assertEquals(80L, snap.telemetryP50EdgeMs)
        assertEquals(95f, snap.telemetryBandwidthSavedPercent ?: -1f, 0.001f)
        assertEquals(2, snap.feedbackCount)
        assertEquals(1, snap.comparisonCount)
        assertEquals(4.5f, snap.avgSatisfaction ?: -1f, 0.001f)
        assertEquals("SYSTEM", snap.appThemeMode)
        assertEquals(NOW, snap.updatedAtMs)
    }

    @Test
    fun `snapshot json round trip keeps every field`() {
        val snap = fullSnapshot()
        val restored = WidgetHomeSnapshot.fromJson(snap.toJson())
        assertEquals(snap, restored)
        assertNotNull(restored)
        assertEquals("傍晚的西湖边，风很轻", restored!!.highlight?.text)
        assertEquals(95f, restored.telemetryBandwidthSavedPercent ?: -1f, 0.001f)
        assertEquals(2, restored.gaps.size)
        assertEquals(2, restored.chapters.size)
    }

    @Test
    fun `empty snapshot round trips and corrupt json is rejected`() {
        val empty = emptySnapshot()
        assertEquals(empty, WidgetHomeSnapshot.fromJson(empty.toJson()))
        assertNull(empty.projectId)
        assertFalse(empty.hasProject)
        assertEquals(0, empty.actionableGapCount)
        assertEquals(WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE, empty.projectTitle)

        assertNull(WidgetHomeSnapshot.fromJson(null))
        assertNull(WidgetHomeSnapshot.fromJson("  "))
        assertNull(WidgetHomeSnapshot.fromJson("not-a-json"))
        val defaults = WidgetHomeSnapshot.fromJson("{}")
        assertNotNull(defaults)
        assertNull(defaults!!.projectId)
        assertEquals(WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE, defaults.projectTitle)
        assertEquals("SYSTEM", defaults.appThemeMode)
    }

    @Test
    fun `legacy scalar snapshot fallback preserves title clips and slot progress`() {
        val legacy = WidgetHomeSnapshot.fromLegacy("旧版工程", 4, "已录 4 段 · 分镜 2/5 · 本地隐私保护中", 123L)
        assertEquals("旧版工程", legacy.projectTitle)
        assertEquals(4, legacy.clipCount)
        assertEquals(4, legacy.includedClipCount)
        assertEquals(2, legacy.coveredSlots)
        assertEquals(5, legacy.totalSlots)
        assertEquals(40, legacy.completionPercent)
        assertEquals(123L, legacy.updatedAtMs)
        assertNull(legacy.projectId)

        val blank = WidgetHomeSnapshot.fromLegacy("   ", -3, "自由记录")
        assertEquals(WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE, blank.projectTitle)
        assertEquals(0, blank.clipCount)
        assertEquals(0, blank.coveredSlots)
        assertEquals(0, blank.totalSlots)
        assertEquals(0, blank.completionPercent)
    }

    @Test
    fun `gaps are capped at six while counts stay complete`() {
        val slots = (1..9).map { index ->
            slot(100L + index, order = index, title = "镜头 $index", shotType = ShotType.MEDIUM)
        }
        val snap = WidgetSnapshotFactory.build(
            fullInput(project = project(lastExportPath = null), slots = slots, clips = emptyList(), facts = emptyList(), subtitles = emptyList(), chapters = emptyList(), allProjects = emptyList(), telemetry = emptyList(), feedback = FeedbackPanelSnapshot())
        )
        assertEquals(WidgetSnapshotFactory.MAX_GAPS, snap.gaps.size)
        assertEquals(9, snap.missingSlotCount)
        assertEquals(0, snap.lowQualitySlotCount)
        assertEquals(9, snap.actionableGapCount)
        assertEquals(9, snap.totalSlots)
        assertEquals(0, snap.coveredSlots)
        assertEquals(0, snap.completionPercent)
        assertTrue(snap.gaps.all { it.statusKey == "MISSING" })
        assertEquals(emptyList<Long>(), snap.gaps.map { it.slotId }.filter { it !in 101L..106L })
        assertNull(snap.highlight)
        assertNull(snap.recentExportFileName)
        assertNull(snap.avgSatisfaction)
        assertNull(snap.telemetryBandwidthSavedPercent)
        assertEquals(0L, snap.telemetryP50EdgeMs)
    }

    @Test
    fun `recent export falls back to latest exported project and ignores blank paths`() {
        val activeWithoutExport = project(id = 1L, title = "当前工程", lastExportPath = null)
        val snap = WidgetSnapshotFactory.build(
            fullInput(
                project = activeWithoutExport,
                allProjects = listOf(
                    activeWithoutExport,
                    project(id = 2L, title = "上周成片", lastExportPath = "/tmp/exports/older_final.mp4", updatedAt = 200L),
                    project(id = 3L, title = "最新成片", lastExportPath = "C:\\exports\\newest_final.mp4", updatedAt = 900L),
                    project(id = 4L, title = "空路径", lastExportPath = "   ", updatedAt = 5_000L)
                )
            )
        )
        assertEquals("最新成片", snap.recentExportProjectTitle)
        assertEquals("newest_final.mp4", snap.recentExportFileName)
        assertEquals(900L, snap.recentExportAtMs)
        assertEquals(4, snap.projectCount)
        assertEquals(2, snap.exportedProjectCount)
    }

    @Test
    fun `telemetry matches dashboard p50 and bandwidth semantics`() {
        val records = listOf(
            telemetry(1L, rawVideoBytes = 0L, cloudPayloadBytes = 0L, edgeLatencyMs = 0L, taskType = "MEDIA3_EXPORT"),
            telemetry(2L, rawVideoBytes = 0L, cloudPayloadBytes = 0L, edgeLatencyMs = 50L, taskType = "MEDIA3_EXPORT"),
            telemetry(3L, rawVideoBytes = 500L, cloudPayloadBytes = 100L, edgeLatencyMs = 0L),
            telemetry(4L, rawVideoBytes = 500L, cloudPayloadBytes = 0L, edgeLatencyMs = 300L)
        )
        val snap = WidgetSnapshotFactory.build(fullInput(telemetry = records))
        assertEquals(4, snap.telemetryCount)
        // 带宽节省 = (原始总字节 1000 - 上传总字节 100) / 1000 = 90%（与遥测仪表盘一致）
        assertEquals(90f, snap.telemetryBandwidthSavedPercent ?: -1f, 0.001f)
        // P50 与 TelemetryCsvExporter.computeEvaluationSummary 同口径：全部记录排序 [0, 0, 50, 300]，取下标 2 = 50
        assertEquals(50L, snap.telemetryP50EdgeMs)

        val emptyTelemetry = WidgetSnapshotFactory.build(fullInput(telemetry = emptyList()))
        assertNull(emptyTelemetry.telemetryBandwidthSavedPercent)
        assertEquals(0L, emptyTelemetry.telemetryP50EdgeMs)
        assertEquals(0, emptyTelemetry.telemetryCount)
    }

    @Test
    fun `highlight picks earliest valid subtitle and ignores too short cues`() {
        val subtitles = listOf(
            subtitle(1L, startMs = 0L, textZh = "嗯"),
            subtitle(2L, startMs = 3_000L, textZh = "较晚出现的一句完整字幕"),
            subtitle(3L, startMs = 1_000L, textZh = "更早出现的一句完整字幕")
        )
        val highlight = WidgetHighlightSelector.select(
            clips = listOf(clip(201L, voiceNote = "口述优先级低于字幕")),
            subtitles = subtitles,
            facts = emptyList()
        )
        assertEquals(WidgetHighlight("更早出现的一句完整字幕", "字幕"), highlight)
    }

    @Test
    fun `highlight falls back to voice note then subtitle draft in timeline order`() {
        val clips = listOf(
            clip(3L, timelineOrder = 2, voiceNote = "第三段的口述场记内容"),
            clip(1L, timelineOrder = 0, voiceNote = "", subtitleDraft = "第一段只有字幕草稿"),
            clip(2L, timelineOrder = 1, voiceNote = "第二段的口述场记内容"),
            clip(4L, timelineOrder = -1, includeInEdit = false, voiceNote = "未启用片段的口述不应入选")
        )
        val fromVoice = WidgetHighlightSelector.select(clips = clips, subtitles = emptyList(), facts = emptyList())
        assertEquals(WidgetHighlight("第二段的口述场记内容", "口述场记"), fromVoice)

        val noVoice = clips.map { if (it.id == 2L || it.id == 3L) it.copy(voiceNote = "") else it }
        val fromDraft = WidgetHighlightSelector.select(clips = noVoice, subtitles = emptyList(), facts = emptyList())
        assertEquals(WidgetHighlight("第一段只有字幕草稿", "字幕草稿"), fromDraft)
    }

    @Test
    fun `highlight uses only effectively verified facts as last resort`() {
        val facts = listOf(
            fact(1L, label = "价格", valueText = "25元", verified = false, conflictState = FactConflictState.PENDING),
            fact(2L, label = "时间", valueText = "傍晚", verified = true, conflictState = FactConflictState.UNDETERMINED),
            fact(3L, label = "时间", valueText = "傍晚", verified = true, conflictState = FactConflictState.NONE),
            fact(4L, label = "价格", valueText = "18元", verified = true, conflictState = FactConflictState.ADOPTED_VOICE)
        )
        val highlight = WidgetHighlightSelector.select(clips = emptyList(), subtitles = emptyList(), facts = facts)
        assertEquals(WidgetHighlight("时间：傍晚", "已核对事实"), highlight)

        val verifiedWithoutLabel = listOf(fact(5L, label = "", valueText = "18元", verified = true))
        assertEquals(
            WidgetHighlight("18元", "已核对事实"),
            WidgetHighlightSelector.select(emptyList(), emptyList(), verifiedWithoutLabel)
        )
    }

    @Test
    fun `highlight normalizes whitespace and truncates long text`() {
        val longText = "第一行\n第二行\t" + "很长的真实口述内容".repeat(8)
        val highlight = WidgetHighlightSelector.select(
            clips = listOf(clip(1L, voiceNote = longText)),
            subtitles = emptyList(),
            facts = emptyList()
        )
        assertNotNull(highlight)
        assertEquals(WidgetHighlightSelector.MAX_LENGTH, highlight!!.text.length)
        assertTrue(highlight.text.endsWith("…"))
        assertFalse(highlight.text.contains('\n'))
        assertFalse(highlight.text.contains('\t'))
        assertTrue(highlight.text.startsWith("第一行 第二行 很长的真实口述内容"))
    }

    @Test
    fun `highlight returns null when there is no eligible material`() {
        assertNull(WidgetHighlightSelector.select(emptyList(), emptyList(), emptyList()))
        assertNull(
            WidgetHighlightSelector.select(
                clips = listOf(clip(1L, voiceNote = "短", subtitleDraft = "也短")),
                subtitles = listOf(subtitle(1L, textZh = "  ")),
                facts = listOf(fact(1L, label = "店名", valueText = "店", verified = false))
            )
        )
        assertNull(
            WidgetHighlightSelector.select(
                emptyList(), emptyList(),
                listOf(fact(1L, label = "价格", valueText = "18元", verified = true, conflictState = FactConflictState.PENDING))
            )
        )
    }

    @Test
    fun `empty project yields explicit empty state instead of fabricated data`() {
        val snap = WidgetSnapshotFactory.build(
            fullInput(
                project = null,
                slots = emptyList(),
                clips = emptyList(),
                facts = emptyList(),
                subtitles = emptyList(),
                chapters = emptyList(),
                allProjects = emptyList(),
                telemetry = emptyList(),
                feedback = FeedbackPanelSnapshot()
            )
        )
        assertNull(snap.projectId)
        assertEquals(WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE, snap.projectTitle)
        assertFalse(snap.hasProject)
        assertEquals(0, snap.totalSlots)
        assertEquals(0, snap.factsTotal)
        assertEquals(0, snap.chapters.size)
        assertNull(snap.highlight)
        assertNull(snap.recentExportFileName)
        assertEquals(0, snap.telemetryCount)
        assertEquals(0, snap.feedbackCount)
        assertNull(snap.avgSatisfaction)
    }

    @Test
    fun `snapshot carries demo flag and app appearance inputs`() {
        val snap = WidgetSnapshotFactory.build(
            fullInput(
                project = project(isDemoData = true),
                chaptersStale = true,
                appThemeMode = com.cuelens.app.model.ThemeMode.DARK,
                hasApiKey = true
            )
        )
        assertTrue(snap.isDemoData)
        assertTrue(snap.chaptersStale)
        assertEquals("DARK", snap.appThemeMode)
        assertTrue(snap.hasApiKey)
        assertEquals("端侧规则（离线）", snap.chapterSourceLabel)
    }
}
