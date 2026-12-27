package com.cuelens.app

import com.cuelens.app.compare.CreatorDecisionLogic
import com.cuelens.app.compare.CreatorDecisionLogic.ClipSource
import com.cuelens.app.compare.CreatorDecisionLogic.DecisionCategory
import com.cuelens.app.compare.CreatorDecisionLogic.DecisionSeverity
import com.cuelens.app.compare.CreatorDecisionLogic.DecisionSide
import com.cuelens.app.compare.CreatorDecisionLogic.PictureEvidence
import com.cuelens.app.compare.CreatorDecisionSummary
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.ClipEditSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P06 · 版本差异与创作者决定（[CreatorDecisionLogic] / [CreatorDecisionSummary]）JVM 单元测试。
 *
 * 覆盖：普通版 vs 保护版的删减 / 顺序 / 保留原声 / 换画面 / 字幕修改 / 被保留的转折；
 * 同源重复片段、无变化、缺旧媒体、删字幕、仅画面变更、转折配对与覆盖、脱敏摘要与可追溯性。
 */
class CreatorDecisionTest {

    // ---------------------------------------------------------------------
    // 构造
    // ---------------------------------------------------------------------

    private fun snap(
        id: Long,
        order: Int = id.toInt(),
        include: Boolean = true,
        start: Long = 0L,
        end: Long = 6_000L,
        subtitle: String = "",
        subtitleEn: String = "",
        volume: Float = 1f,
        speed: Float = 1f,
        transition: String = "NONE",
        voiceoverText: String = "",
        voiceoverPath: String = "",
        reason: String = ""
    ): ClipEditSnapshot = ClipEditSnapshot(
        clipId = id,
        timelineOrder = order,
        includeInEdit = include,
        trimStartMs = start,
        trimEndMs = end,
        selectionReason = reason,
        subtitleDraft = subtitle,
        subtitleEn = subtitleEn,
        voiceoverText = voiceoverText,
        voiceoverPath = voiceoverPath,
        speed = speed,
        transitionType = transition,
        volumeGain = volume
    )

    private fun src(
        clipId: Long,
        key: String,
        durationMs: Long = 6_000L,
        fileExists: Boolean = true
    ): Pair<Long, ClipSource> = clipId to ClipSource(
        clipId = clipId,
        sourceKey = key,
        filePath = key,
        durationMs = durationMs,
        fileExists = fileExists
    )

    private fun cue(clipId: Long, startMs: Long, endMs: Long, text: String): SubtitleCueEntity =
        SubtitleCueEntity(projectId = 1L, clipId = clipId, startMs = startMs, endMs = endMs, textZh = text)

    private fun side(
        name: String,
        snapshots: List<ClipEditSnapshot>,
        cues: List<SubtitleCueEntity> = emptyList(),
        isCurrent: Boolean = false,
        recorded: Boolean = false,
        pictures: List<PictureEvidence> = emptyList()
    ): DecisionSide = DecisionSide(
        name = name,
        isCurrent = isCurrent,
        snapshots = snapshots,
        cues = cues,
        pictureRecorded = recorded,
        pictures = pictures
    )

    private fun sources(vararg items: Pair<Long, ClipSource>): Map<Long, ClipSource> = items.toMap()

    // ---------------------------------------------------------------------
    // 1. 同一素材做普通版与保护版：六类决定
    // ---------------------------------------------------------------------

    private fun ordinarySnapshots(): List<ClipEditSnapshot> = listOf(
        snap(1, order = 0, start = 0, end = 4_000, subtitle = "虽然环境不错，但是位置很少。"),
        snap(2, order = 1, start = 0, end = 6_000, subtitle = "但是插座只有靠窗这一桌有。", volume = 0f),
        snap(3, order = 2, include = false, start = 0, end = 4_000, subtitle = "我坐的这桌没看到插座。"),
        snap(4, order = 3, start = 0, end = 4_000, subtitle = "我坐的这桌没看到插座。"),
        snap(5, order = 4, include = false, start = 0, end = 6_000, subtitle = "不过周末要排队，最好早点来。"),
        snap(6, order = 5, start = 0, end = 6_000, subtitle = "另外提醒：这里只收现金。"),
        snap(7, order = 6, start = 0, end = 3_000, subtitle = "旧素材里还有一句关键的话。"),
        snap(8, order = 7, start = 0, end = 6_000, subtitle = "旧素材的第二句。")
    )

    private fun protectedSnapshots(): List<ClipEditSnapshot> = listOf(
        snap(2, order = 0, start = 0, end = 6_000, subtitle = "但是插座只有靠窗这一桌有。", volume = 1f),
        snap(1, order = 1, start = 0, end = 6_000, subtitle = "我先说结论：这家店环境不错。"),
        snap(3, order = 2, start = 0, end = 4_000, subtitle = "我坐的这桌没看到插座。"),
        snap(4, order = 3, include = false, start = 0, end = 4_000, subtitle = "我坐的这桌没看到插座。"),
        snap(5, order = 4, start = 0, end = 6_000, subtitle = "不过周末要排队，最好早点来。"),
        snap(6, order = 5, start = 0, end = 6_000, subtitle = ""),
        snap(7, order = 6, include = false, start = 0, end = 3_000, subtitle = "旧素材里还有一句关键的话。"),
        snap(8, order = 7, start = 0, end = 4_000, subtitle = "旧素材的第二句。")
    )

    private fun scenarioSources(): Map<Long, ClipSource> = sources(
        src(1, "mat_alpha.mp4"),
        src(2, "mat_beta.mp4"),
        src(3, "mat_gamma.mp4"),
        src(4, "mat_gamma.mp4"),
        src(5, "mat_alpha.mp4"),
        src(6, "mat_beta.mp4"),
        src(8, "mat_delta.mp4", fileExists = false)
        // clip 7 的旧素材记录已不在工程中
    )

    @Test
    fun `ordinary vs protected lists removals order audio subtitles turns by material and interval`() {
        val report = CreatorDecisionLogic.compare(
            left = side("普通短版 · 15 秒", ordinarySnapshots()),
            right = side("保护版 · 30 秒", protectedSnapshots()),
            sources = scenarioSources()
        )

        assertEquals(DecisionCategory.REMOVED, DecisionCategory.entries[0])
        assertEquals(6, report.countOf(DecisionCategory.REMOVED))
        assertEquals(2, report.countOf(DecisionCategory.ORDER))
        assertEquals(1, report.countOf(DecisionCategory.ORIGINAL_AUDIO))
        assertEquals(2, report.countOf(DecisionCategory.SUBTITLE))
        assertEquals(4, report.countOf(DecisionCategory.TURN))
        assertEquals(0, report.countOf(DecisionCategory.PICTURE))
        assertEquals(15, report.items.size)
        assertTrue(report.hasDifferences)
        assertFalse(report.unchanged)
        assertFalse(report.onlyPictureChange)
        assertEquals(14, report.changeCount)
        assertTrue(report.summaryLine.contains("共 14 项差异"))
        assertTrue(report.summaryLine.contains("删减 6"))
        assertTrue(report.summaryLine.contains("顺序 2"))
        assertTrue(report.summaryLine.contains("保留原声 1"))
        assertTrue(report.summaryLine.contains("字幕修改 2"))
        assertTrue(report.summaryLine.contains("被保留的转折 3"))
        assertTrue(report.summaryLine.contains("被保留的转折 1 处"))
        assertEquals(6, report.leftIncludedCount)
        assertEquals(6, report.rightIncludedCount)
        assertEquals(5, report.leftOriginalAudioKeptCount)
        assertEquals(1, report.leftMutedCount)
        assertEquals(6, report.rightOriginalAudioKeptCount)
        assertEquals(0, report.rightMutedCount)

        // 同源重复片段：A 保留 #4、B 保留 #3，素材 / 区间 / 文案相同也必须按片段分别列出
        val removed4 = report.items.single { it.traceKey == "clip#4.includeInEdit" }
        assertEquals(DecisionCategory.REMOVED, removed4.category)
        assertTrue(removed4.title.contains("删减整段"))
        assertTrue(removed4.title.contains("素材 3（同源 2 段）"))
        assertTrue(removed4.evidence.contains("includeInEdit：true → false"))
        assertEquals("A", removed4.primarySide)
        assertEquals(4L, removed4.clipId)
        val restored3 = report.items.single { it.traceKey == "clip#3.includeInEdit" }
        assertTrue(restored3.title.contains("恢复入剪"))
        assertTrue(restored3.evidence.contains("includeInEdit：false → true"))
        assertEquals("B", restored3.primarySide)
        assertEquals(3L, restored3.clipId)

        // 删减整段（旧素材记录缺失）
        val removed7 = report.items.single { it.traceKey == "clip#7.includeInEdit" }
        assertTrue(removed7.unrestorable)
        assertEquals("无法还原", removed7.materialDisplay)
        assertFalse(removed7.replayable)
        assertFalse(removed7.mediaMissing)
        assertTrue(removed7.detail.contains("素材无法还原"))

        // 裁剪：加长 / 缩短，按源区间与具体字段
        val trimmed1 = report.items.single { it.traceKey == "clip#1.trim" }
        assertTrue(trimmed1.title.contains("加长取用区间"))
        assertTrue(trimmed1.evidence.contains("trimStartMs/trimEndMs：0–4000 → 0–6000"))
        assertEquals("B", trimmed1.primarySide)
        assertEquals(4_000L, trimmed1.focusSourceMs)
        val trimmed8 = report.items.single { it.traceKey == "clip#8.trim" }
        assertTrue(trimmed8.title.contains("删减区间"))
        assertTrue(trimmed8.title.contains("B 少 2.0s"))
        assertEquals("A", trimmed8.primarySide)
        assertTrue(trimmed8.mediaMissing)
        assertFalse(trimmed8.replayable)
        assertTrue(trimmed8.materialDisplay.contains("媒体文件缺失"))
        assertTrue(trimmed8.evidence.contains("trimStartMs/trimEndMs：0–6000 → 0–4000"))

        // 顺序：按入选顺序，位置与 traceKey 可追溯
        val order1 = report.items.single { it.traceKey == "clip#1.order" }
        assertTrue(order1.title.contains("从 A 第 1 位 → B 第 2 位"))
        assertTrue(order1.evidence.contains("timelineOrder 0 → 1"))
        val order2 = report.items.single { it.traceKey == "clip#2.order" }
        assertTrue(order2.title.contains("从 A 第 2 位 → B 第 1 位"))
        // 仅由新增 / 删减造成的下标平移不算顺序变化（clip 6 / clip 8 两版相对先后不变）
        assertFalse(report.items.any { it.traceKey == "clip#6.order" })
        assertFalse(report.items.any { it.traceKey == "clip#8.order" })

        // 保留原声：A 静音 → B 恢复原声
        val audio2 = report.items.single { it.traceKey == "clip#2.volumeGain" }
        assertEquals(DecisionCategory.ORIGINAL_AUDIO, audio2.category)
        assertTrue(audio2.title.contains("保留原声"))
        assertTrue(audio2.evidence.contains("volumeGain：0.00x → 1.00x"))
        assertEquals("B", audio2.primarySide)

        // 字幕修改 / 删字幕
        val sub1 = report.items.single { it.traceKey == "clip#1.subtitleDraft" }
        assertEquals(DecisionCategory.SUBTITLE, sub1.category)
        assertTrue(sub1.title.contains("字幕修改"))
        assertEquals(DecisionSeverity.WARNING, sub1.severity)
        assertTrue(sub1.evidence.contains("subtitleDraft"))
        assertTrue(sub1.detail.contains("虽然环境不错，但是位置很少。"))
        val sub6 = report.items.single { it.traceKey == "clip#6.subtitleDraft" }
        assertTrue(sub6.title.contains("删字幕"))
        assertEquals(DecisionSeverity.CRITICAL, sub6.severity)
        assertTrue(sub6.evidence.contains("另外提醒：这里只收现金。"))
        assertTrue(sub6.evidence.contains("（空）") || sub6.evidence.contains("「」"))
        assertTrue(sub6.detail.contains("（空）"))

        // 被保留的转折 / 丢失 / 新增（转折来自 meaning 词法分析器）
        val preserved = report.items.single { it.traceKey == "turn#m2#但是#1.preserved" }
        assertEquals(DecisionCategory.TURN, preserved.category)
        assertTrue(preserved.title.contains("被保留的转折"))
        assertTrue(preserved.title.contains("但是"))
        assertTrue(preserved.evidence.contains("不按文案判同一条"))
        assertEquals("B", preserved.primarySide)
        val lostBut = report.items.single { it.traceKey == "turn#m1#但是#1.lost" }
        assertTrue(lostBut.title.contains("转折丢失"))
        assertEquals(DecisionSeverity.CRITICAL, lostBut.severity)
        assertEquals("A", lostBut.primarySide)
        val lostAlthough = report.items.single { it.traceKey == "turn#m1#虽然#1.lost" }
        assertTrue(lostAlthough.title.contains("让步"))
        val added = report.items.single { it.traceKey == "turn#m1#不过#1.added" }
        assertTrue(added.title.contains("新增转折"))
        assertEquals("B", added.primarySide)
        // 追踪键使用脱敏素材编号（m1/m2），不把素材路径带进界面或导出摘要
        assertTrue(report.items.none { it.traceKey.contains("mat_") || it.traceKey.contains(".mp4") })

        // 编号唯一、每条都有字段级依据
        assertEquals(report.items.size, report.items.map { it.id }.distinct().size)
        assertEquals(report.items.size, report.items.map { it.traceKey }.distinct().size)
        assertTrue(report.items.all { it.evidence.isNotBlank() })
    }

    @Test
    fun `no manual edit is attributed to ai`() {
        val report = CreatorDecisionLogic.compare(
            left = side("普通版", ordinarySnapshots()),
            right = side("保护版", protectedSnapshots()),
            sources = scenarioSources()
        )
        report.items.forEach { item ->
            val text = item.title + item.detail + item.evidence
            assertFalse("条目不得把改动归因给 AI：$text", text.contains("AI"))
            assertFalse(text.contains("自动剪辑"))
            assertFalse(text.contains("模型"))
        }
        assertTrue(report.notes.any { it.contains("不能据此把任何改动归因给 AI") })
        assertTrue(report.notes.any { it.contains("版本快照未记录每项改动由手动还是自动流程完成") })
    }

    // ---------------------------------------------------------------------
    // 2. 同源重复片段 / 重建立片段：按素材与区间配对，不靠文案判同一条
    // ---------------------------------------------------------------------

    @Test
    fun `same source duplicate clips are not merged by identical text`() {
        val a = listOf(
            snap(10, order = 0, start = 0, end = 4_000, subtitle = "我坐的这桌没看到插座。"),
            snap(11, order = 1, start = 0, end = 4_000, subtitle = "我坐的这桌没看到插座。")
        )
        val b = listOf(
            snap(10, order = 0, include = false, start = 0, end = 4_000, subtitle = "我坐的这桌没看到插座。"),
            snap(11, order = 1, start = 0, end = 4_000, subtitle = "我坐的这桌没看到插座。")
        )
        val report = CreatorDecisionLogic.compare(
            left = side("A", a),
            right = side("B", b),
            sources = sources(src(10, "same.mp4"), src(11, "same.mp4"))
        )
        assertEquals(1, report.items.size)
        val item = report.items.single()
        assertEquals("clip#10.includeInEdit", item.traceKey)
        assertEquals(10L, item.clipId)
        assertTrue(item.title.contains("删减整段"))
        assertTrue(item.materialDisplay.contains("同源 2 段"))
        assertFalse(report.items.any { it.clipId == 11L })
    }

    @Test
    fun `relinked clip with same material and interval is paired not removed plus added`() {
        val report = CreatorDecisionLogic.compare(
            left = side("A", listOf(snap(10, order = 0, start = 0, end = 4_000, subtitle = "旧字幕"))),
            right = side("B", listOf(snap(20, order = 0, start = 0, end = 4_000, subtitle = "新字幕"))),
            sources = sources(src(10, "same.mp4"), src(20, "same.mp4"))
        )
        assertEquals(1, report.items.size)
        val item = report.items.single()
        assertEquals(DecisionCategory.SUBTITLE, item.category)
        assertEquals("clip#10→#20.subtitleDraft", item.traceKey)
        assertTrue(item.evidence.contains("片段 #10 ↔ #20"))
        assertFalse(report.items.any { it.traceKey.endsWith(".presence") })
    }

    @Test
    fun `same text on different material is not treated as the same item`() {
        val report = CreatorDecisionLogic.compare(
            left = side("A", listOf(snap(1, order = 0, start = 0, end = 4_000, subtitle = "同一句话"))),
            right = side("B", listOf(snap(2, order = 0, start = 0, end = 4_000, subtitle = "同一句话"))),
            sources = sources(src(1, "mat_one.mp4"), src(2, "mat_two.mp4"))
        )
        assertEquals(2, report.items.size)
        val onlyA = report.items.single { it.traceKey == "clip#1.presence" }
        assertTrue(onlyA.title.contains("仅存在于 A"))
        assertEquals("A", onlyA.primarySide)
        val onlyB = report.items.single { it.traceKey == "clip#2.presence" }
        assertTrue(onlyB.title.contains("仅存在于 B"))
        assertEquals("B", onlyB.primarySide)
        assertEquals("素材 1", onlyA.materialDisplay)
        assertEquals("素材 2", onlyB.materialDisplay)
    }

    // ---------------------------------------------------------------------
    // 3. 无变化 / 仅画面变更 / 换画面无法还原
    // ---------------------------------------------------------------------

    @Test
    fun `no change reports no items and honest caveats about unsaved fields`() {
        val snaps = listOf(
            snap(1, order = 0, subtitle = "第一句"),
            snap(2, order = 1, subtitle = "第二句", volume = 1f)
        )
        val report = CreatorDecisionLogic.compare(
            left = side("基准版 A", snaps),
            right = side("基准版 B", snaps),
            sources = sources(src(1, "a.mp4"), src(2, "b.mp4"))
        )
        assertTrue(report.items.isEmpty())
        assertTrue(report.unchanged)
        assertFalse(report.hasDifferences)
        assertFalse(report.onlyPictureChange)
        assertTrue(report.summaryLine.contains("未发现版本快照记录的差异"))
        assertTrue(report.summaryLine.contains("无法还原"))
        assertTrue(report.notes.any { it.contains("换画面") && it.contains("无法还原") })
        assertTrue(report.notes.any { it.contains("逐句字幕时间轴") })
        assertTrue(report.notes.any { it.contains("AI") })
    }

    @Test
    fun `picture only change is reported against saved version and never invented as snapshot diff`() {
        val snaps = listOf(
            snap(1, order = 0, subtitle = "第一句"),
            snap(2, order = 1, subtitle = "第二句")
        )
        val pictures = listOf(
            PictureEvidence(
                mainClipId = 2,
                targetStartMs = 1_000,
                targetEndMs = 3_000,
                statusLabel = "生效中",
                globalStartMs = 4_000,
                globalEndMs = 6_000,
                key = "assoc-1"
            )
        )
        val report = CreatorDecisionLogic.compare(
            left = side("基准版", snaps, recorded = false),
            right = side("当前编辑中", snaps, isCurrent = true, recorded = true, pictures = pictures),
            sources = sources(src(1, "a.mp4"), src(2, "b.mp4"))
        )
        assertEquals(1, report.items.size)
        val item = report.items.single()
        assertEquals(DecisionCategory.PICTURE, item.category)
        assertEquals("picture#assoc-1", item.traceKey)
        assertEquals("B", item.primarySide)
        assertTrue(item.title.contains("换画面（B 侧当前）"))
        assertTrue(item.title.contains("1:00.0–3:00.0") || item.title.contains("0:01.0–0:03.0"))
        assertTrue(item.detail.contains("无法还原"))
        assertTrue(item.detail.contains("保留主片原声与字幕"))
        assertTrue(item.evidence.contains("版本快照未保存该字段"))
        assertTrue(item.replayable)
        assertTrue(report.onlyPictureChange)
        assertFalse(report.unchanged)
        assertTrue(report.summaryLine.startsWith("仅画面变更"))
        assertTrue(report.notes.any { it.contains("基准版") && it.contains("无法还原") })

        // 反向：当前编辑中在 A 侧
        val reversed = CreatorDecisionLogic.compare(
            left = side("当前编辑中", snaps, isCurrent = true, recorded = true, pictures = pictures),
            right = side("基准版", snaps),
            sources = sources(src(1, "a.mp4"), src(2, "b.mp4"))
        )
        assertEquals("A", reversed.items.single().primarySide)
        assertTrue(reversed.onlyPictureChange)
    }

    @Test
    fun `current editing with no picture replacement does not claim saved version has none`() {
        val snaps = listOf(snap(1, order = 0, subtitle = "第一句"))
        val report = CreatorDecisionLogic.compare(
            left = side("基准版", snaps),
            right = side("当前编辑中", snaps, isCurrent = true, recorded = true, pictures = emptyList()),
            sources = sources(src(1, "a.mp4"))
        )
        assertTrue(report.items.isEmpty())
        assertTrue(report.unchanged)
        assertFalse(report.onlyPictureChange)
        assertTrue(report.notes.any { it.contains("当前没有生效换画面") && it.contains("无法还原") })
    }

    @Test
    fun `both saved versions never invent picture differences`() {
        val snaps = listOf(snap(1, order = 0, subtitle = "第一句"))
        val report = CreatorDecisionLogic.compare(
            left = side("版本 A", snaps),
            right = side("版本 B", snaps),
            sources = sources(src(1, "a.mp4"))
        )
        assertTrue(report.items.none { it.category == DecisionCategory.PICTURE })
        assertTrue(report.notes.any { it.contains("两版都是已保存版本") && it.contains("无法还原") })
    }

    @Test
    fun `recorded picture differences on both sides are listed with trace keys`() {
        val snaps = listOf(snap(1, order = 0, subtitle = "第一句"))
        val aPics = listOf(PictureEvidence(mainClipId = 1, targetStartMs = 1_000, targetEndMs = 2_000, key = "a1"))
        val bPics = listOf(PictureEvidence(mainClipId = 1, targetStartMs = 3_000, targetEndMs = 4_000, key = "b1"))
        val report = CreatorDecisionLogic.compare(
            left = side("A", snaps, recorded = true, pictures = aPics),
            right = side("B", snaps, recorded = true, pictures = bPics),
            sources = sources(src(1, "a.mp4"))
        )
        assertEquals(2, report.items.size)
        assertTrue(report.items.any { it.traceKey == "picture#a1.removed" && it.primarySide == "A" })
        assertTrue(report.items.any { it.traceKey == "picture#b1.added" && it.primarySide == "B" })
        assertTrue(report.onlyPictureChange)
        assertTrue(report.summaryLine.startsWith("仅画面变更"))
    }

    // ---------------------------------------------------------------------
    // 4. 缺旧媒体 / 删字幕 / 原声
    // ---------------------------------------------------------------------

    @Test
    fun `missing old media is marked unrestorable and cannot replay`() {
        val report = CreatorDecisionLogic.compare(
            left = side("A", listOf(
                snap(7, order = 0, start = 0, end = 3_000, subtitle = "旧素材的一句"),
                snap(8, order = 1, start = 0, end = 6_000, subtitle = "文件缺失的一句")
            )),
            right = side("B", listOf(
                snap(7, order = 0, include = false, start = 0, end = 3_000, subtitle = "旧素材的一句"),
                snap(8, order = 1, start = 0, end = 4_000, subtitle = "文件缺失的一句")
            )),
            sources = sources(src(8, "gone.mp4", fileExists = false))
        )
        val item7 = report.items.single { it.traceKey == "clip#7.includeInEdit" }
        assertTrue(item7.unrestorable)
        assertEquals("无法还原", item7.materialDisplay)
        assertFalse(item7.replayable)
        val item8 = report.items.single { it.traceKey == "clip#8.trim" }
        assertTrue(item8.mediaMissing)
        assertFalse(item8.unrestorable)
        assertFalse(item8.replayable)
        assertEquals("素材 1（媒体文件缺失）", item8.materialDisplay)
        assertTrue(report.notes.any { it.contains("旧素材记录已不在工程中") })
        assertTrue(report.notes.any { it.contains("媒体文件缺失") })
        assertTrue(report.summaryLine.contains("无法还原 / 媒体缺失"))
        assertTrue(report.unrestorableCount == 2)
    }

    @Test
    fun `deleted modified and added subtitles are traceable to subtitle fields`() {
        val report = CreatorDecisionLogic.compare(
            left = side("A", listOf(
                snap(1, order = 0, subtitle = "要保留的字幕", subtitleEn = "keep me"),
                snap(2, order = 1, subtitle = "原字幕", subtitleEn = "old"),
                snap(3, order = 2, subtitle = "", subtitleEn = "")
            )),
            right = side("B", listOf(
                snap(1, order = 0, subtitle = "", subtitleEn = ""),
                snap(2, order = 1, subtitle = "改后的字幕", subtitleEn = "new"),
                snap(3, order = 2, subtitle = "新增的字幕", subtitleEn = "added")
            )),
            sources = sources(src(1, "a.mp4"), src(2, "b.mp4"), src(3, "c.mp4"))
        )
        val deletedZh = report.items.single { it.traceKey == "clip#1.subtitleDraft" }
        assertEquals(DecisionSeverity.CRITICAL, deletedZh.severity)
        assertTrue(deletedZh.title.contains("删字幕"))
        assertTrue(deletedZh.evidence.contains("subtitleDraft：「要保留的字幕」→「」"))
        val deletedEn = report.items.single { it.traceKey == "clip#1.subtitleEn" }
        assertEquals(DecisionSeverity.CRITICAL, deletedEn.severity)
        assertTrue(deletedEn.title.contains("英文双语字幕稿"))
        val modifiedZh = report.items.single { it.traceKey == "clip#2.subtitleDraft" }
        assertEquals(DecisionSeverity.WARNING, modifiedZh.severity)
        assertTrue(modifiedZh.evidence.contains("「原字幕」→「改后的字幕」"))
        val modifiedEn = report.items.single { it.traceKey == "clip#2.subtitleEn" }
        assertTrue(modifiedEn.evidence.contains("「old」→「new」"))
        val addedZh = report.items.single { it.traceKey == "clip#3.subtitleDraft" }
        assertEquals(DecisionSeverity.NOTICE, addedZh.severity)
        assertTrue(addedZh.title.contains("新增字幕"))
        val addedEn = report.items.single { it.traceKey == "clip#3.subtitleEn" }
        assertTrue(addedEn.title.contains("新增字幕"))
        assertEquals(6, report.items.size)
    }

    @Test
    fun `muted and restored original audio are traceable to volume gain`() {
        val report = CreatorDecisionLogic.compare(
            left = side("A", listOf(
                snap(1, order = 0, volume = 1f, subtitle = "一"),
                snap(2, order = 1, volume = 0f, subtitle = "二"),
                snap(3, order = 2, volume = 1f, subtitle = "三")
            )),
            right = side("B", listOf(
                snap(1, order = 0, volume = 0f, subtitle = "一"),
                snap(2, order = 1, volume = 1f, subtitle = "二"),
                snap(3, order = 2, volume = 0.5f, subtitle = "三")
            )),
            sources = sources(src(1, "a.mp4"), src(2, "b.mp4"), src(3, "c.mp4"))
        )
        val muted = report.items.single { it.traceKey == "clip#1.volumeGain" }
        assertEquals(DecisionCategory.ORIGINAL_AUDIO, muted.category)
        assertTrue(muted.title.contains("原声被静音"))
        assertEquals("A", muted.primarySide)
        assertEquals(DecisionSeverity.WARNING, muted.severity)
        val restored = report.items.single { it.traceKey == "clip#2.volumeGain" }
        assertTrue(restored.title.contains("保留原声"))
        assertEquals("B", restored.primarySide)
        val adjusted = report.items.single { it.traceKey == "clip#3.volumeGain" }
        assertTrue(adjusted.title.contains("原声音量调整"))
        assertEquals(3, report.items.size)
        assertEquals(2, report.leftOriginalAudioKeptCount)
        assertEquals(1, report.leftMutedCount)
        assertEquals(2, report.rightOriginalAudioKeptCount)
        assertEquals(1, report.rightMutedCount)
    }

    // ---------------------------------------------------------------------
    // 5. 转折：按素材 + 区间 + 序号配对
    // ---------------------------------------------------------------------

    @Test
    fun `same turn text on different material is lost plus added not preserved`() {
        val report = CreatorDecisionLogic.compare(
            left = side("A", listOf(snap(1, order = 0, start = 0, end = 6_000, subtitle = "但是这里不行"))),
            right = side("B", listOf(snap(2, order = 0, start = 0, end = 6_000, subtitle = "但是这里不行"))),
            sources = sources(src(1, "mat_x.mp4"), src(2, "mat_y.mp4"))
        )
        assertTrue(report.items.none { it.category == DecisionCategory.TURN && it.title.contains("被保留") })
        val lost = report.items.single { it.category == DecisionCategory.TURN && it.title.contains("转折丢失") }
        assertEquals("A", lost.primarySide)
        assertEquals("turn#m1#但是#1.lost", lost.traceKey)
        val added = report.items.single { it.category == DecisionCategory.TURN && it.title.contains("新增转折") }
        assertEquals("B", added.primarySide)
        assertEquals("turn#m2#但是#1.added", added.traceKey)
    }

    @Test
    fun `same source duplicate clips report one preserved turn and deletion instead of a second lost turn`() {
        val a = listOf(
            snap(10, order = 0, start = 0, end = 4_000, subtitle = "但是只有这一桌有插座"),
            snap(11, order = 1, start = 0, end = 4_000, subtitle = "但是只有这一桌有插座")
        )
        val b = listOf(
            snap(10, order = 0, include = false, start = 0, end = 4_000, subtitle = "但是只有这一桌有插座"),
            snap(11, order = 1, start = 0, end = 4_000, subtitle = "但是只有这一桌有插座")
        )
        val report = CreatorDecisionLogic.compare(
            left = side("A", a),
            right = side("B", b),
            sources = sources(src(10, "same.mp4"), src(11, "same.mp4"))
        )
        val turns = report.items.filter { it.category == DecisionCategory.TURN }
        assertEquals(1, turns.size)
        assertTrue(turns.single().title.contains("被保留的转折"))
        assertEquals("turn#m1#但是#1.preserved", turns.single().traceKey)
        assertTrue(report.items.any { it.traceKey == "clip#10.includeInEdit" })
    }

    @Test
    fun `turn in trimmed clip is pending confirmation not claimed preserved`() {
        val report = CreatorDecisionLogic.compare(
            left = side("A", listOf(snap(1, order = 0, start = 0, end = 6_000, subtitle = "但是位置很少"))),
            right = side("B", listOf(snap(1, order = 0, start = 0, end = 4_000, subtitle = "但是位置很少"))),
            sources = sources(src(1, "a.mp4"))
        )
        val turn = report.items.single { it.category == DecisionCategory.TURN }
        assertTrue(turn.title.contains("转折待确认"))
        assertFalse(turn.title.contains("被保留的转折"))
        assertTrue(turn.evidence.contains("覆盖情况无法还原"))
        assertEquals(DecisionSeverity.NOTICE, turn.severity)
    }

    @Test
    fun `turn in excluded clip is lost and excluded clips are not counted as preserved`() {
        val report = CreatorDecisionLogic.compare(
            left = side("A", listOf(snap(1, order = 0, include = true, subtitle = "但是这里不行"))),
            right = side("B", listOf(snap(1, order = 0, include = false, subtitle = "但是这里不行"))),
            sources = sources(src(1, "a.mp4"))
        )
        val turn = report.items.single { it.category == DecisionCategory.TURN }
        assertTrue(turn.title.contains("转折丢失"))
        assertEquals(DecisionSeverity.CRITICAL, turn.severity)
        assertTrue(turn.detail.contains("未入剪"))
    }

    @Test
    fun `current editing cues are used for turn position while saved snapshots stay clip level`() {
        val clipSnap = snap(1, order = 0, start = 0, end = 6_000, subtitle = "但是这里不行")
        // A 已保存（片段级）→ B 当前编辑中（逐句字幕 1.0–3.0s）：B 片段仍覆盖整段 → 完整保留。
        // 两侧音量不同以形成一条实际差异；被保留的转折随差异一并列出。
        val preserved = CreatorDecisionLogic.compare(
            left = side("已保存版", listOf(clipSnap)),
            right = side(
                "当前编辑中",
                listOf(clipSnap.copy(volumeGain = 0.5f)),
                cues = listOf(cue(1, 1_000, 3_000, "但是这里不行")),
                isCurrent = true
            ),
            sources = sources(src(1, "a.mp4"))
        )
        val pTurn = preserved.items.single { it.category == DecisionCategory.TURN }
        assertTrue(pTurn.title.contains("被保留的转折"))
        assertEquals(1_000L, pTurn.sourceStartMs)
        assertEquals(3_000L, pTurn.sourceEndMs)
        assertTrue(pTurn.detail.contains("逐句字幕"))

        // A 当前编辑中（逐句 1.0–3.0s）→ B 已保存但片段裁剪到 0–2.0s：未覆盖整句 → 待确认
        val trimmed = CreatorDecisionLogic.compare(
            left = side("当前编辑中", listOf(clipSnap), cues = listOf(cue(1, 1_000, 3_000, "但是这里不行")), isCurrent = true),
            right = side("已保存版", listOf(clipSnap.copy(trimEndMs = 2_000))),
            sources = sources(src(1, "a.mp4"))
        )
        val tTurn = trimmed.items.single { it.category == DecisionCategory.TURN }
        assertTrue(tTurn.title.contains("转折待确认"))
    }

    @Test
    fun `blank subtitles on both sides notes that turns cannot be checked`() {
        val snaps = listOf(snap(1, order = 0, subtitle = "", subtitleEn = ""))
        val report = CreatorDecisionLogic.compare(
            left = side("A", snaps),
            right = side("B", snaps),
            sources = sources(src(1, "a.mp4"))
        )
        assertTrue(report.items.isEmpty())
        assertTrue(report.notes.any { it.contains("无法检查转折") && it.contains("无法还原") })
    }

    // ---------------------------------------------------------------------
    // 6. 脱敏摘要：可追溯 + 不含路径 / 素材原名 / 设备信息 / 人脸
    // ---------------------------------------------------------------------

    @Test
    fun `summary lists every item with unique trace and removes paths material names and device info`() {
        val secretWin = "C:\\Users\\Alice\\Videos\\SECRET_client_face.mp4"
        val secretAndroid = "/storage/emulated/0/DCIM/SECRET_holiday_photo.jpg"
        val report = CreatorDecisionLogic.compare(
            left = side(
                "普通版 · $secretWin",
                listOf(
                    snap(1, order = 0, start = 0, end = 4_000, subtitle = "见 $secretWin"),
                    snap(2, order = 1, start = 0, end = 6_000, subtitle = "但是这里不行")
                )
            ),
            right = side(
                "保护版 · SECRET_holiday_photo",
                listOf(
                    snap(1, order = 0, start = 0, end = 6_000, subtitle = "我先说结论"),
                    snap(2, order = 1, start = 0, end = 4_000, subtitle = "但是这里不行")
                )
            ),
            sources = sources(src(1, secretWin), src(2, secretAndroid))
        )
        assertTrue(report.items.isNotEmpty())
        val tokens = CreatorDecisionSummary.sensitiveTokensFrom(
            listOf(
                ClipSource(1L, secretWin, secretWin, 6_000L, true),
                ClipSource(2L, secretAndroid, secretAndroid, 6_000L, true)
            )
        )
        assertTrue(tokens.any { it == "SECRET_client_face.mp4" })
        assertTrue(tokens.any { it == "SECRET_client_face" })
        assertTrue(tokens.any { it == "SECRET_holiday_photo.jpg" })

        val summary = CreatorDecisionSummary.format(report, tokens)
        for (leak in listOf("SECRET", "Alice", "Users", "C:\\", "storage", "emulated", "DCIM", ".mp4", ".jpg", "file://", "content://")) {
            assertFalse("脱敏摘要不应包含 $leak", summary.contains(leak, ignoreCase = true))
        }
        assertTrue(summary.contains("不含本机路径、素材原名、设备信息与原始画面 / 人脸"))
        assertTrue(summary.contains("素材 1"))
        assertTrue(summary.contains("素材 2"))
        assertFalse(summary.contains("data:image"))
        assertFalse(summary.contains("base64", ignoreCase = true))
        // 每项可追溯到一条具体变化
        report.items.forEach { item ->
            assertTrue("摘要应包含条目 ${item.id}", summary.contains(item.id))
            assertTrue("摘要应包含追踪键 ${item.traceKey}", summary.contains(item.traceKey))
            val sanitizedEvidence = CreatorDecisionSummary.sanitize(item.evidence, tokens)
            assertTrue("摘要应包含脱敏后的字段依据 $sanitizedEvidence", summary.contains(sanitizedEvidence))
        }
        assertEquals(report.items.size, Regex("追踪：").findAll(summary).count())
        assertEquals(report.items.size, Regex("依据：").findAll(summary).count())
        assertEquals(report.items.size, Regex("^C\\d{2} · \\[", RegexOption.MULTILINE).findAll(summary).count())
        // 明确不归因给 AI
        assertTrue(summary.contains("也不把任何改动归因给 AI"))
        assertTrue(summary.contains("无法还原 / 未记录项"))
    }

    @Test
    fun `sanitizer scrubs paths file names and device tokens`() {
        val raw = "路径 C:\\Users\\Alice\\Videos\\SECRET_client_face.mp4 与 /storage/emulated/0/DCIM/SECRET_holiday_photo.jpg 和 file:///tmp/x.mp4\n" +
            "单独出现的素材原名 SECRET_client_face.mp4 与 SECRET_holiday_photo.jpg\n" +
            "Build.MODEL: Pixel 7 Pro, serial:ABC12345\n" +
            "android_id: 1234567890abcdef"
        val out = CreatorDecisionSummary.sanitize(
            raw,
            listOf("C:\\Users\\Alice\\Videos\\SECRET_client_face.mp4", "SECRET_client_face.mp4", "SECRET_client_face", "SECRET_holiday_photo.jpg", "SECRET_holiday_photo")
        )
        for (leak in listOf("Alice", "Users", "SECRET", "storage", "emulated", "DCIM", "file://", "Pixel 7 Pro", "ABC12345", "1234567890abcdef", ".mp4", ".jpg")) {
            assertFalse("二次脱敏后不应包含 $leak", out.contains(leak, ignoreCase = true))
        }
        assertTrue(out.contains("（已脱敏路径）"))
        assertTrue(out.contains("（已脱敏素材）"))
        assertTrue(out.contains("（已脱敏设备信息）"))
    }

    // ---------------------------------------------------------------------
    // 7. 界面接线与「仅主动导出」约束
    // ---------------------------------------------------------------------

    private fun source(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/cuelens/app/$relative"),
            File("app/src/main/java/com/cuelens/app/$relative"),
            File("android/app/src/main/java/com/cuelens/app/$relative")
        )
        return candidates.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到源码：$relative")
    }

    @Test
    fun `version compare dialog wires creator decisions and generates export only on tap`() {
        val dialog = source("ui/screens/VersionCompareDialog.kt")
        val panel = source("ui/screens/VersionCompareCreatorPanel.kt")
        val dialogs = source("ui/screens/EditStudioDialogs.kt")

        assertTrue(dialog.contains("CreatorDecisionLogic.compare("))
        assertTrue(dialog.contains("CreatorDecisionPanel("))
        assertTrue(dialog.contains("CreatorReplayBar("))
        assertTrue(dialog.contains("currentPictureReplacements"))
        assertTrue(dialog.contains("回听"))
        assertTrue(panel.contains("导出脱敏摘要"))
        assertTrue(panel.contains("无法还原"))
        assertTrue(panel.contains("返回"))
        assertTrue(dialogs.contains("currentPictureReplacements = state.pictureReplacements"))

        // 摘要只在用户点按「导出脱敏摘要」的 onExport 回调里生成，不在组合阶段预生成
        val beforeExport = dialog.substringBefore("onExport = {")
        assertFalse(beforeExport.contains("CreatorDecisionSummary.format("))
        val exportBlock = dialog.substringAfter("onExport = {").substringBefore("},")
        assertTrue(exportBlock.contains("CreatorDecisionSummary.format(creatorReport, sensitiveTokens)"))
        assertEquals(1, Regex("CreatorDecisionSummary\\.format\\(").findAll(dialog).count())

        // 旧有对比能力保持不变
        assertTrue(dialog.contains("CompareMeaningEntryCard"))
        assertTrue(dialog.contains("VersionDiffPanel("))
        val applyBlock = dialog.substringAfter("onClick = onApply").substringBefore("} else {")
        assertTrue(applyBlock.contains("Row(verticalAlignment = Alignment.CenterVertically)"))
    }
}
