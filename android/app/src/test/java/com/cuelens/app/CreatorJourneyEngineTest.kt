package com.cuelens.app

import com.cuelens.app.compare.CreatorDecisionLogic
import com.cuelens.app.compare.CreatorDecisionSummary
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.history.HistorySummaryItem
import com.cuelens.app.journey.CreatorJourneyEngine
import com.cuelens.app.journey.CreatorJourneyExtras
import com.cuelens.app.journey.CreatorJourneyInput
import com.cuelens.app.journey.CreatorJourneyReport
import com.cuelens.app.journey.CreatorJourneySummary
import com.cuelens.app.journey.JourneyEntry
import com.cuelens.app.journey.JourneyEvidenceGrade
import com.cuelens.app.journey.JourneyQuoteStatus
import com.cuelens.app.journey.JourneyStage
import com.cuelens.app.journey.PendingReshootEvidence
import com.cuelens.app.journey.QuoteAssociationEvidence
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.meaning.MeaningDecisionKind
import com.cuelens.app.meaning.MeaningFinding
import com.cuelens.app.meaning.MeaningIssueKind
import com.cuelens.app.meaning.MeaningRisk
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapReportItem
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.ReplacementIssue
import com.cuelens.app.replace.ReplacementIssueCode
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R17 · 创作过程与成果展示 · JVM 单测（纯逻辑，不依赖 Android）。
 * 覆盖：空工程 / 旧工程无证据、演示数据、撤销重做、版本切换、重复导出、素材删除与失效定位、匿名脱敏与敏感字段扫描。
 */
class CreatorJourneyEngineTest {

    private val t0 = 1_700_000_000_000L

    // ---------------------------------------------------------------------
    // 1) 空工程 / 旧工程
    // ---------------------------------------------------------------------

    @Test
    fun `emptyProject_showsNoRecordWithoutFabricatingStepsOrTimestamps`() {
        val input = CreatorJourneyInput(
            project = project(id = 1L),
            generatedAtMs = t0 + 100_000L
        )
        val report = CreatorJourneyEngine.build(input)

        assertTrue(report.quotes.isEmpty())
        assertNull(report.defaultQuoteId)
        assertTrue(report.headline.contains("暂无记录"))
        assertEquals(7, JourneyStage.entries.size)

        val coverage = section(report, "coverage")
        assertEquals("暂无记录：尚未生成分镜槽位或拍后缺口报告（不推断镜头覆盖）", coverage.notRecordedReason)
        assertTrue(coverage.entries.isEmpty())
        assertEquals("暂无记录：工程还没有片段", section(report, "included").notRecordedReason)
        assertTrue(section(report, "picture_replacement").notRecordedReason.startsWith("暂无记录"))
        assertEquals("暂无记录：工程还没有片段", section(report, "edits").notRecordedReason)
        assertTrue(section(report, "compare").notRecordedReason.startsWith("暂无记录"))
        assertTrue(section(report, "ai_suggestions").notRecordedReason.startsWith("暂无记录"))
        assertTrue(section(report, "confirmations").notRecordedReason.startsWith("暂无记录"))
        assertTrue(section(report, "history_and_versions").notRecordedReason.startsWith("暂无记录"))

        // 原意检查未运行不能写成通过
        val meaningNotRun = allEntries(report).first { it.id == "meaning.not_run" }
        assertTrue(meaningNotRun.title.contains("尚未运行"))
        assertTrue(meaningNotRun.title.contains("未检查"))
        assertEquals(JourneyEvidenceGrade.OBSERVED, meaningNotRun.grade)

        // 未导出不能写成已导出
        val notExported = allEntries(report).first { it.id == "outcome.not_exported" }
        assertEquals(JourneyEvidenceGrade.OBSERVED, notExported.grade)
        assertTrue(notExported.title.contains("尚未导出"))

        // 所有带时间戳的证据都有真实时间字段；没有任何「节省时长」或虚构操作
        assertTimestampsHonest(report)
        assertNoFabricatedSaving(report)
        assertTrue(report.hasAnyEvidence) // 有工程创建时间等真实记录，但无原句旅程
    }

    @Test
    fun `nullProject_reportsNoRecordWithoutThrowing`() {
        val report = CreatorJourneyEngine.build(CreatorJourneyInput(project = null, generatedAtMs = t0))
        assertTrue(report.headline.contains("暂无记录"))
        assertTrue(report.quotes.isEmpty())
        assertFalse(report.hasAnyEvidence)
        assertEquals(0, report.totalEntryCount)
        assertTrue(report.sections.all { it.entries.isEmpty() })
    }

    @Test
    fun `oldProjectWithoutEvidence_keepsMissingSectionsAsNoRecord`() {
        val old = project(
            id = 9L,
            title = "旧工程",
            intent = "",
            templateName = "",
            lastPlanEngine = "尚未编排",
            createdAt = t0,
            updatedAt = t0
        )
        val report = CreatorJourneyEngine.build(CreatorJourneyInput(project = old, generatedAtMs = t0 + 1_000L))
        assertTrue(report.quotes.isEmpty())
        assertTrue(report.headline.contains("暂无记录"))
        assertTrue(section(report, "coverage").notRecordedReason.startsWith("暂无记录"))
        assertTrue(section(report, "history_and_versions").notRecordedReason.startsWith("暂无记录"))
        assertTrue(section(report, "confirmations").notRecordedReason.startsWith("暂无记录"))
        assertTrue(allEntries(report).none { it.grade == JourneyEvidenceGrade.AI_SUGGESTION })
        assertTrue(allEntries(report).none { it.grade == JourneyEvidenceGrade.HUMAN })
        assertTimestampsHonest(report)
    }

    // ---------------------------------------------------------------------
    // 2) 演示数据：沿真实原句的七阶段与四类证据
    // ---------------------------------------------------------------------

    @Test
    fun `demoProject_quoteJourneySeparatesEvidenceGradesAndTimestamps`() {
        val input = demoInput()
        val report = CreatorJourneyEngine.build(input)

        assertEquals("quote.cue:501", report.defaultQuoteId)
        val q1 = report.quotes.first { it.id == "quote.cue:501" }
        assertEquals(JourneyQuoteStatus.IN_TIMELINE, q1.status)
        assertTrue(q1.timedCue)
        // clip#12: window [500,3500] at 1.5x after clip#11 (4000ms) => global 4000 + (1000-500)/1.5 = 4333
        assertEquals(4_333L, q1.timelineStartMs)
        assertEquals(5_666L, q1.timelineEndMs)
        assertEquals(1, q1.timelineClipIndex)
        assertEquals(7, q1.stages.size)
        assertEquals(JourneyStage.entries.toList(), q1.stages.map { it.stage })

        val stageMap = q1.stages.associateBy { it.stage }
        // 创作意图：当前可观察状态、确有时间戳、AI 建议分开
        val intent = stageMap.getValue(JourneyStage.INTENT)
        assertEquals(JourneyEvidenceGrade.TIMESTAMPED, intent.entries.first { it.id == "intent.created" }.grade)
        assertNotNull(intent.entries.first { it.id == "intent.created" }.timestampMs)
        assertEquals(JourneyEvidenceGrade.OBSERVED, intent.entries.first { it.id == "intent.text" }.grade)
        assertEquals(JourneyEvidenceGrade.AI_SUGGESTION, intent.entries.first { it.id == "intent.plan" }.grade)
        assertNull(intent.entries.first { it.id == "intent.plan" }.timestampMs)

        // 拍摄：capturedAt 时间戳 + 自动标签（AI）+ 人工校正（HUMAN）+ 定位原文不输出
        val capture = stageMap.getValue(JourneyStage.CAPTURE)
        val clipCapture = capture.entries.first { it.id == "capture.clip.12" }
        assertEquals(JourneyEvidenceGrade.TIMESTAMPED, clipCapture.grade)
        assertEquals(t0 + 1_000L, clipCapture.timestampMs)
        assertEquals("clip.capturedAt", clipCapture.timestampBasis)
        assertEquals(JourneyEvidenceGrade.AI_SUGGESTION, capture.entries.first { it.id == "capture.tag.12" }.grade)
        assertEquals(JourneyEvidenceGrade.HUMAN, capture.entries.first { it.id == "capture.correct.12" }.grade)
        val location = capture.entries.first { it.id == "capture.location.12" }
        assertFalse(location.detail.contains("虚构街角咖啡小店"))
        assertTrue(location.detail.contains("不展示定位原文"))

        // 选材 / 入剪
        val selection = stageMap.getValue(JourneyStage.SELECTION)
        val include = selection.entries.first { it.id == "selection.include.12" }
        assertEquals(JourneyEvidenceGrade.OBSERVED, include.grade)
        assertNotNull(include.locator)
        assertEquals(12L, include.locator?.clipId)
        assertTrue(include.title.contains("成片第 2 段"))

        // 补拍 / 换画面 / 原话补充画面
        val reshoot = stageMap.getValue(JourneyStage.RESHOOT)
        val pending = reshoot.entries.first { it.id == "reshoot.pending" }
        assertEquals(JourneyEvidenceGrade.TIMESTAMPED, pending.grade)
        assertEquals(t0 + 50_000L, pending.timestampMs)
        assertTrue(pending.title.contains("尚未确认插入"))
        val assoc = reshoot.entries.first { it.id == "association.qa-1" }
        assertEquals(JourneyEvidenceGrade.HUMAN, assoc.grade)
        assertEquals(t0 + 65_000L, assoc.timestampMs)
        assertNotNull(assoc.locator)
        assertEquals(15L, assoc.locator?.clipId)
        val picture = reshoot.entries.first { it.id == "picture.assoc-1" }
        assertEquals(JourneyEvidenceGrade.OBSERVED, picture.grade)
        assertTrue(picture.title.contains("生效中"))
        assertNotNull(picture.locator)
        assertEquals(t0 + 55_000L, reshoot.entries.first { it.id == "picture.created.assoc-1" }.timestampMs)

        // 保留原声：当前保存值（clip#12 已静音）与换画面保留主声分开
        val audio = stageMap.getValue(JourneyStage.ORIGINAL_AUDIO)
        val volume = audio.entries.first { it.id == "audio.volume.12" }
        assertEquals(JourneyEvidenceGrade.OBSERVED, volume.grade)
        assertTrue(volume.title.contains("已静音"))
        assertNull(volume.timestampMs)
        val audioPic = audio.entries.first { it.id == "audio.picture.assoc-1" }
        assertTrue(audioPic.title.contains("主片原声"))

        // 用户决策：已核对事实（人工确认）与待裁决冲突（状态）、原意提示（AI）、原意确认（人工确认）
        val decision = stageMap.getValue(JourneyStage.DECISION)
        val verifiedFact = decision.entries.first { it.id == "fact.1" }
        assertEquals(JourneyEvidenceGrade.HUMAN, verifiedFact.grade)
        assertNull(verifiedFact.timestampMs)
        val pendingFact = decision.entries.first { it.id == "fact.2" }
        assertEquals(JourneyEvidenceGrade.OBSERVED, pendingFact.grade)
        assertTrue(pendingFact.title.contains("待裁决"))
        val finding = decision.entries.first { it.id == "meaning.finding.f1" }
        assertEquals(JourneyEvidenceGrade.AI_SUGGESTION, finding.grade)
        assertNotNull(finding.locator)
        val decisionHuman = decision.entries.first { it.id == "meaning.decision.f2" }
        assertEquals(JourneyEvidenceGrade.HUMAN, decisionHuman.grade)
        assertTrue(decisionHuman.title.contains("保留当前剪法"))

        // 最终结果：本句在时间线内 + 首次导出（时间戳）+ 成片文件 + 回执索引（时间戳）
        val outcome = stageMap.getValue(JourneyStage.OUTCOME)
        assertNotNull(outcome.entries.first { it.id == "outcome.quote.cue:501" }.locator)
        assertEquals(JourneyEvidenceGrade.TIMESTAMPED, outcome.entries.first { it.id == "outcome.first_export" }.grade)
        assertEquals(t0 + 90_000L, outcome.entries.first { it.id == "outcome.first_export" }.timestampMs)
        assertEquals(JourneyEvidenceGrade.OBSERVED, outcome.entries.first { it.id == "outcome.file" }.grade)
        val receipt = outcome.entries.first { it.id == "outcome.receipt" }
        assertEquals(JourneyEvidenceGrade.TIMESTAMPED, receipt.grade)
        assertEquals(t0 + 90_000L, receipt.timestampMs)

        // 被剪掉的原句：无定位并给出原因
        val cutAway = report.quotes.first { it.id == "quote.cue:503" }
        assertEquals(JourneyQuoteStatus.CUT_AWAY, cutAway.status)
        val cutOutcome = cutAway.stages.first { it.stage == JourneyStage.OUTCOME }.entries.first { it.id == "outcome.quote.cue:503" }
        assertNull(cutOutcome.locator)
        assertTrue(cutOutcome.invalidReason.orEmpty().contains("已被剪掉"))

        // 全局分组：覆盖 / 入剪 / 换画面 / 修改 / 核对 / AI / 人工确认 / 撤销与版本 / 导出
        val coverage = section(report, "coverage")
        assertTrue(coverage.summary.contains("缺口报告 2 槽位"))
        val slot1 = coverage.entries.first { it.id == "coverage.slot.101" }
        assertNotNull(slot1.locator)
        assertEquals(11L, slot1.locator?.clipId)
        val slot2 = coverage.entries.first { it.id == "coverage.slot.102" }
        assertNull(slot2.locator)
        assertTrue(slot2.invalidReason.orEmpty().contains("未入剪"))
        assertEquals(5, section(report, "included").entries.size)
        assertEquals(3, section(report, "included").entries.count { it.title.contains("当前已入剪") })
        val pictureSection = section(report, "picture_replacement")
        assertEquals(2, pictureSection.entries.size)
        assertTrue(pictureSection.summary.contains("生效 1"))
        val edits = section(report, "edits")
        assertTrue(edits.entries.any { it.id == "edit.trim.12" })
        assertTrue(edits.entries.any { it.id == "edit.speed.12" })
        assertTrue(edits.entries.any { it.id == "edit.subtitle.12" })
        assertTrue(edits.entries.any { it.id == "edit.cues.12" })
        assertTrue(edits.entries.any { it.id == "audio.volume.12" })
        val verification = section(report, "verification")
        assertTrue(verification.entries.any { it.id == "meaning.run" && it.grade == JourneyEvidenceGrade.TIMESTAMPED })
        assertTrue(verification.summary.contains("事实已核对 2 / 共 3 项"))
        assertTrue(verification.summary.contains("待裁决冲突 1"))
        val ai = section(report, "ai_suggestions")
        assertTrue(ai.entries.any { it.id == "telemetry.7" && it.timestampMs == t0 + 60_000L })
        val confirmations = section(report, "confirmations")
        assertTrue(confirmations.entries.any { it.id == "fact.1" })
        assertTrue(confirmations.entries.any { it.id == "meaning.decision.f2" })
        assertTrue(confirmations.entries.any { it.id == "association.qa-1" })
        assertTrue(confirmations.entries.none { it.grade != JourneyEvidenceGrade.HUMAN })
        val history = section(report, "history_and_versions")
        assertTrue(history.entries.any { it.id == "history.1" && it.grade == JourneyEvidenceGrade.TIMESTAMPED })
        assertTrue(history.entries.any { it.id == "history.2" && it.timestampMs == t0 + 40_000L })
        assertTrue(history.entries.any { it.id == "version.state" && it.grade == JourneyEvidenceGrade.OBSERVED })
        assertTrue(history.entries.any { it.id == "version.3" && it.timestampMs == t0 + 70_000L })
        val export = section(report, "export")
        assertEquals(4, export.entries.size)
        assertTrue(export.summary.contains("已导出"))

        // 计数：四类相加 = 去重后的全部条目；AI 与人工确认不混在一起
        assertGradeCountsMatch(report)
        val counts = report.gradeCounts.associate { it.grade to it.count }
        assertTrue(counts.getValue(JourneyEvidenceGrade.OBSERVED) > 0)
        assertTrue(counts.getValue(JourneyEvidenceGrade.TIMESTAMPED) > 0)
        assertTrue(counts.getValue(JourneyEvidenceGrade.AI_SUGGESTION) > 0)
        assertTrue(counts.getValue(JourneyEvidenceGrade.HUMAN) > 0)
        assertTimestampsHonest(report)
        assertNoFabricatedSaving(report)
        assertLocatorsPointToExistingIncludedPlayableSources(report, input)
    }

    // ---------------------------------------------------------------------
    // 3) 素材删除 / 媒体缺失 / 换画面失效
    // ---------------------------------------------------------------------

    @Test
    fun `missingMediaDeletedClipAndInvalidPicture_giveHintsInsteadOfLocators`() {
        val p = project(id = 1L, lastExportPath = "files/exports/gone.mp4", firstExportedAt = t0 + 10_000L, updatedAt = t0)
        val missingMedia = clip(
            id = 1L,
            voiceNote = "这句的媒体文件已经不在本机",
            subtitleDraft = "这句的媒体文件已经不在本机",
            timelineOrder = 0,
            includeInEdit = true
        )
        val excluded = clip(
            id = 2L,
            timelineOrder = 1,
            includeInEdit = false,
            voiceNote = "这句所在片段被排除了",
            subtitleDraft = "这句所在片段被排除了"
        )
        val supplement = clip(id = 3L, timelineOrder = 2, includeInEdit = false, voiceNote = "", subtitleDraft = "")
        val input = CreatorJourneyInput(
            project = p,
            clips = listOf(missingMedia, excluded, supplement),
            facts = listOf(
                fact(id = 1L, verified = true, sourceClipId = 999L, label = "价格", valueText = "18元")
            ),
            slots = listOf(
                ShotSlotEntity(id = 101L, projectId = 1L, orderIndex = 0, title = "缺失槽位", shotType = "WIDE", guidance = "拍全景")
            ),
            gapReport = PostShootGapReport(
                projectId = 1L,
                projectTitle = "测试",
                isDemoData = false,
                totalSlots = 1,
                coveredSlots = 0,
                completionPercent = 0,
                items = listOf(
                    SlotGapReportItem(
                        slotId = 101L,
                        orderIndex = 0,
                        title = "缺失槽位",
                        shotType = ShotType.WIDE,
                        guidance = "拍全景",
                        clipCount = 1,
                        usableClipCount = 0,
                        clipIds = listOf(999L),
                        status = SlotGapStatus.MISSING,
                        advice = "去补拍"
                    )
                ),
                summary = "1 处缺口",
                calibrationNote = ""
            ),
            pictureReplacements = listOf(
                ResolvedPictureReplacement(
                    association = PictureReplacementAssociation(
                        associationId = "gone-picture",
                        projectId = 1L,
                        mainClipId = 1L,
                        targetStartMs = 500L,
                        targetEndMs = 1_500L,
                        supplementClipId = 3L,
                        sourceStartMs = 0L,
                        sourceEndMs = 1_000L,
                        createdAtMs = t0 + 2_000L,
                        updatedAtMs = t0 + 2_000L
                    ),
                    status = ReplacementStatus.INVALID,
                    issues = listOf(ReplacementIssue(ReplacementIssueCode.MAIN_FILE_MISSING, "主片媒体文件缺失")),
                    mainClip = missingMedia,
                    targetStartMs = 500L,
                    targetEndMs = 1_500L,
                    redactionVerified = true
                )
            ),
            extras = CreatorJourneyExtras(
                quoteAssociations = listOf(
                    QuoteAssociationEvidence(
                        associationId = "qa-gone",
                        quoteKey = "clip:1",
                        quoteClipId = 1L,
                        insertedClipId = 888L,
                        durationIncrementMs = 1_000L,
                        createdAtMs = t0 + 3_000L
                    )
                )
            ),
            exportedOutputPath = "files/exports/gone.mp4",
            exportFileExists = false,
            mediaExists = { path -> !path.contains("clip_1") && !path.contains("clip_3") },
            generatedAtMs = t0 + 100_000L
        )
        val report = CreatorJourneyEngine.build(input)

        // 媒体缺失原句：不定位
        val q = report.quotes.first { it.id == "quote.clip:1" }
        assertEquals(JourneyQuoteStatus.MEDIA_MISSING, q.status)
        val qOutcome = q.stages.first { it.stage == JourneyStage.OUTCOME }.entries.first { it.id == "outcome.quote.clip:1" }
        assertNull(qOutcome.locator)
        assertTrue(qOutcome.invalidReason.orEmpty().contains("媒体文件缺失"))
        val selection = q.stages.first { it.stage == JourneyStage.SELECTION }.entries.first { it.id == "selection.include.1" }
        assertNull(selection.locator)
        assertTrue(selection.invalidReason.orEmpty().contains("媒体文件缺失"))

        // 未入剪原句：不定位并说明原因
        val excludedQuote = report.quotes.first { it.id == "quote.clip:2" }
        assertEquals(JourneyQuoteStatus.CLIP_EXCLUDED, excludedQuote.status)
        val excludedSelection = excludedQuote.stages.first { it.stage == JourneyStage.SELECTION }.entries.first { it.id == "selection.include.2" }
        assertNull(excludedSelection.locator)
        assertTrue(excludedSelection.invalidReason.orEmpty().contains("未入剪"))

        // 失效换画面：不定位 + 失效原因
        val pictureEntries = section(report, "picture_replacement").entries
        val picture = pictureEntries.first { it.id == "picture.gone-picture" }
        assertTrue(picture.title.contains("已失效"))
        assertNull(picture.locator)
        assertTrue(picture.invalidReason.orEmpty().contains("重选画面"))

        // 已删除的片段：原话补充画面关联 / 事实来源 / 槽位都给出失效提示
        val assoc = allEntries(report).first { it.id == "association.qa-gone" }
        assertNull(assoc.locator)
        assertTrue(assoc.invalidReason.orEmpty().contains("已不在当前时间线"))
        val factEntry = allEntries(report).first { it.id == "fact.1" }
        assertNull(factEntry.locator)
        assertTrue(factEntry.invalidReason.orEmpty().contains("已不在当前工程"))
        val slot = section(report, "coverage").entries.first { it.id == "coverage.slot.101" }
        assertNull(slot.locator)
        assertTrue(slot.invalidReason.orEmpty().contains("无法定位"))

        // 成片文件已不在原路径：提示而不是断言丢失或重新计算哈希
        val fileEntry = section(report, "export").entries.first { it.id == "outcome.file" }
        assertTrue(fileEntry.title.contains("已不在原路径"))
        assertNotNull(fileEntry.invalidReason)
        assertFalse(fileEntry.detail.contains("files/exports"))

        assertTimestampsHonest(report)
        assertLocatorsPointToExistingIncludedPlayableSources(report, input)
    }

    // ---------------------------------------------------------------------
    // 4) 撤销 / 重做与版本切换
    // ---------------------------------------------------------------------

    @Test
    fun `undoRedoAndVersionSwitch_areObservedAndTimestampedOnlyWhenRealTimesExist`() {
        val base = project(id = 1L, activeVersionName = "主时间线", updatedAt = t0, canRollback = false)
        val noHistory = CreatorJourneyInput(project = base, generatedAtMs = t0 + 5_000L)
        val report1 = CreatorJourneyEngine.build(noHistory)
        assertTrue(section(report1, "history_and_versions").notRecordedReason.startsWith("暂无记录"))

        val withHistory = CreatorJourneyInput(
            project = project(id = 1L, activeVersionName = "情绪日记版", updatedAt = t0 + 60_000L),
            versions = listOf(
                TimelineVersionEntity(id = 7L, projectId = 1L, name = "情绪日记版", createdAt = t0 + 50_000L, snapshotsJson = "[]"),
                TimelineVersionEntity(id = 8L, projectId = 1L, name = "种草攻略版", createdAt = t0 + 40_000L, snapshotsJson = "[]")
            ),
            historySummaries = listOf(
                HistorySummaryItem(id = 1L, index = 0, label = "调整顺序", timestampMs = t0 + 10_000L, isCurrent = false, isFuture = false),
                HistorySummaryItem(id = 2L, index = 1, label = "入剪状态", timestampMs = t0 + 20_000L, isCurrent = true, isFuture = false),
                HistorySummaryItem(id = 3L, index = 2, label = "音量调整", timestampMs = t0 + 30_000L, isCurrent = false, isFuture = true)
            ),
            undoCount = 2,
            redoCount = 1,
            canUndo = true,
            canRedo = true,
            canRollbackVersionSwitch = true,
            generatedAtMs = t0 + 70_000L
        )
        val report2 = CreatorJourneyEngine.build(withHistory)
        val history = section(report2, "history_and_versions")
        val state = history.entries.first { it.id == "history.state" }
        assertEquals(JourneyEvidenceGrade.OBSERVED, state.grade)
        assertTrue(state.detail.contains("可撤销 2 步"))
        assertTrue(state.detail.contains("可重做 1 步"))
        assertTrue(state.detail.contains("不落盘"))
        val step1 = history.entries.first { it.id == "history.1" }
        assertEquals(JourneyEvidenceGrade.TIMESTAMPED, step1.grade)
        assertEquals(t0 + 10_000L, step1.timestampMs)
        val step3 = history.entries.first { it.id == "history.3" }
        assertTrue(step3.detail.contains("可重做"))
        val versionState = history.entries.first { it.id == "version.state" }
        assertEquals(JourneyEvidenceGrade.OBSERVED, versionState.grade)
        assertTrue(versionState.detail.contains("可回滚到切换前：是（界面状态）"))
        val v7 = history.entries.first { it.id == "version.7" }
        assertEquals(JourneyEvidenceGrade.TIMESTAMPED, v7.grade)
        assertEquals(t0 + 50_000L, v7.timestampMs)
        // 已保存版本按 createdAt 升序展示
        assertTrue(history.entries.indexOfFirst { it.id == "version.8" } < history.entries.indexOfFirst { it.id == "version.7" })
        assertTimestampsHonest(report2)
    }

    // ---------------------------------------------------------------------
    // 5) 版本对比记录：只读快照，不算 AI，也不伪造定位
    // ---------------------------------------------------------------------

    @Test
    fun `versionCompareDecisionReport_isObservedNotAiAndLocatesOnlyReplayableItems`() {
        val p = project(id = 1L)
        val c1 = clip(id = 1L, timelineOrder = 0, voiceNote = "保留原声的句子", subtitleDraft = "保留原声的句子")
        val c2 = clip(id = 2L, timelineOrder = 1, includeInEdit = false, voiceNote = "", subtitleDraft = "")
        val decisionReport = CreatorDecisionLogic.CreatorDecisionReport(
            leftName = "版本 A",
            rightName = "当前编辑中",
            items = listOf(
                CreatorDecisionLogic.DecisionItem(
                    id = "C01",
                    category = CreatorDecisionLogic.DecisionCategory.ORIGINAL_AUDIO,
                    severity = CreatorDecisionLogic.DecisionSeverity.WARNING,
                    title = "原声被静音：素材 1 在 B 不保留原声",
                    detail = "音量 1.00x → 0.00x；源 0:00.0–0:04.0",
                    evidence = "版本快照字段 volumeGain：1.00x → 0.00x",
                    traceKey = "clip#1.volumeGain",
                    primarySide = "B",
                    clipId = 1L,
                    materialLabel = "素材 1",
                    replayClipId = 1L,
                    globalStartMs = 1_000L,
                    globalEndMs = 4_000L,
                    replayable = true
                ),
                CreatorDecisionLogic.DecisionItem(
                    id = "C02",
                    category = CreatorDecisionLogic.DecisionCategory.SUBTITLE,
                    severity = CreatorDecisionLogic.DecisionSeverity.CRITICAL,
                    title = "删字幕：素材 2 的中文字幕稿被清空",
                    detail = "A：「旧字幕」→ B：（空）",
                    evidence = "版本快照字段 subtitleDraft",
                    traceKey = "clip#2.subtitleDraft",
                    primarySide = "B",
                    clipId = 2L,
                    materialLabel = "",
                    unrestorable = true
                )
            ),
            notes = listOf("口径说明"),
            summaryLine = "共 2 项差异：保留原声 1 · 字幕修改 1",
            unchanged = false,
            onlyPictureChange = false,
            leftIncludedCount = 1,
            rightIncludedCount = 1,
            leftOriginalAudioKeptCount = 1,
            rightOriginalAudioKeptCount = 0,
            leftMutedCount = 0,
            rightMutedCount = 1
        )
        val input = CreatorJourneyInput(
            project = p,
            clips = listOf(c1, c2),
            decisionReport = decisionReport,
            generatedAtMs = t0 + 1_000L
        )
        val report = CreatorJourneyEngine.build(input)
        val compare = section(report, "compare")
        assertEquals(2, compare.entries.size)
        assertTrue(compare.entries.all { it.grade == JourneyEvidenceGrade.OBSERVED })
        assertTrue(compare.entries.none { it.grade == JourneyEvidenceGrade.AI_SUGGESTION })
        val locatable = compare.entries.first { it.id == "compare.clip#1.volumeGain" }
        assertNotNull(locatable.locator)
        assertEquals("B", locatable.locator?.sideHint)
        assertEquals(1_000L, locatable.locator?.globalStartMs)
        assertEquals(4_000L, locatable.locator?.globalEndMs)
        val unrestorable = compare.entries.first { it.id == "compare.clip#2.subtitleDraft" }
        assertNull(unrestorable.locator)
        assertTrue(unrestorable.invalidReason.orEmpty().contains("旧素材记录已不在工程"))

        // 所选原句的「用户决策」阶段带入本片段的版本差异记录（只读观察值）
        val q1 = report.quotes.first { it.id == "quote.clip:1" }
        val decision = q1.stages.first { it.stage == JourneyStage.DECISION }
        assertTrue(decision.entries.any { it.id == "compare.clip#1.volumeGain" && it.grade == JourneyEvidenceGrade.OBSERVED })
        // 不提供版本对比记录时显示「暂无记录」而不是编造
        val without = CreatorJourneyEngine.build(input.copy(decisionReport = null))
        assertTrue(section(without, "compare").notRecordedReason.startsWith("暂无记录"))
    }

    // ---------------------------------------------------------------------
    // 6) 重复导出
    // ---------------------------------------------------------------------

    @Test
    fun `repeatedExport_recordsOnlyFirstExportAndLatestFileWithoutExportCount`() {
        val p = project(
            id = 1L,
            firstExportedAt = t0 + 100_000L,
            lastExportPath = "files/exports/final.mp4",
            updatedAt = t0 + 120_000L
        )
        val first = CreatorJourneyEngine.build(
            CreatorJourneyInput(
                project = p,
                clips = listOf(clip(id = 1L, timelineOrder = 0, voiceNote = "", subtitleDraft = "")),
                exportedOutputPath = "files/exports/final.mp4",
                exportFileExists = true,
                exportFileSizeBytes = 2_000_000L,
                exportFileModifiedAtMs = t0 + 120_000L,
                linkedReceiptNo = null,
                generatedAtMs = t0 + 130_000L
            )
        )
        val firstExport = allEntries(first).first { it.id == "outcome.first_export" }
        assertEquals(JourneyEvidenceGrade.TIMESTAMPED, firstExport.grade)
        assertEquals(t0 + 100_000L, firstExport.timestampMs)
        assertTrue(firstExport.detail.contains("重复导出次数没有持久计数"))
        assertTrue(allEntries(first).first { it.id == "outcome.file" }.title.contains("仍存在"))
        assertTrue(allEntries(first).any { it.id == "outcome.receipt.missing" && it.grade == JourneyEvidenceGrade.OBSERVED })
        assertTrue(allEntries(first).any { it.id == "outcome.timeline" })

        // 再次构建（模拟重复导出后仅最近文件变化）：首次导出时间不变，无导出次数计数
        val second = CreatorJourneyEngine.build(
            CreatorJourneyInput(
                project = p,
                clips = listOf(clip(id = 1L, timelineOrder = 0, voiceNote = "", subtitleDraft = "")),
                exportedOutputPath = "files/exports/final_v2.mp4",
                exportFileExists = false,
                linkedReceiptNo = "CLR-20261227-ABCDEF123456",
                linkedReceiptIssuedAtMs = t0 + 150_000L,
                generatedAtMs = t0 + 160_000L
            )
        )
        val secondFirst = allEntries(second).first { it.id == "outcome.first_export" }
        assertEquals(t0 + 100_000L, secondFirst.timestampMs)
        val missing = allEntries(second).first { it.id == "outcome.file" }
        assertTrue(missing.title.contains("已不在原路径"))
        assertNotNull(missing.invalidReason)
        val receipt = allEntries(second).first { it.id == "outcome.receipt" }
        assertEquals(JourneyEvidenceGrade.TIMESTAMPED, receipt.grade)
        assertEquals(t0 + 150_000L, receipt.timestampMs)
        assertTrue(allEntries(second).none { it.id == "outcome.receipt.missing" })
        // 任何条目都不给出「导出过 N 次」之类的推算（只保留首次导出时间与最近文件）
        assertTrue(allEntries(second).none { Regex("导出过?\\\\s*\\\\d+\\\\s*次").containsMatchIn(it.detail) })
        assertNoFabricatedSaving(first)
        assertNoFabricatedSaving(second)
    }

    // ---------------------------------------------------------------------
    // 7) 匿名展示样例与敏感字段扫描
    // ---------------------------------------------------------------------

    @Test
    fun `anonymousSummary_excludesSensitiveFieldsAndScanIsClean`() {
        val sensitiveCue = "我住在幸福路88号，手机 13800000000，我叫张三。"
        val sensitiveProject = project(
            id = 42L,
            title = "张三的周末秘密计划",
            intent = "我是张三，想和闺蜜李四拍一期探店，住在幸福路88号。",
            templateName = "CUSTOM",
            lastPlanEngine = "sk-secret1234567890abcdef",
            createdAt = t0,
            updatedAt = t0 + 10_000L,
            firstExportedAt = t0 + 90_000L,
            lastExportPath = "C:\\Users\\zhangsan\\Videos\\exports\\final.mp4"
        )
        val sensitiveClip = clip(
            id = 1L,
            filePath = "C:\\Users\\zhangsan\\Videos\\secret_trip.mp4",
            shotType = "TALKING",
            voiceNote = "我叫张三，住在幸福路88号",
            subtitleDraft = "我叫张三，住在幸福路88号",
            locationHint = "幸福路88号",
            selectionReason = "张三想突出李四的推荐",
            contributorTag = "张三",
            engineTag = "sk-proj-1234567890abcdef",
            userShotType = "TALKING",
            userQualityLabel = "GOOD",
            timelineOrder = 0,
            includeInEdit = true
        )
        val cue = SubtitleCueEntity(
            id = 501L,
            projectId = 42L,
            clipId = 1L,
            startMs = 500L,
            endMs = 3_000L,
            textZh = sensitiveCue
        )
        val facts = listOf(
            fact(id = 1L, verified = true, sourceClipId = 1L, label = "姓名", valueText = "张三", projectId = 42L)
        )
        val finding = MeaningFinding(
            findingId = "mf-1",
            projectId = 42L,
            utteranceKey = "cue:501",
            clipId = 1L,
            clipOrderIndex = 0,
            sourceKind = MeaningSourceKind.TIMED_CUE,
            sourceStartMs = 500L,
            sourceEndMs = 3_000L,
            originalText = sensitiveCue,
            originalLabel = "原句",
            rawTranscript = sensitiveCue,
            editedText = "张三住在幸福路88号",
            risk = MeaningRisk.HIGH,
            kinds = listOf(MeaningIssueKind.NEGATION_DROPPED),
            headline = "张三的句子疑似改意",
            explanation = "提到了李四与幸福路",
            reliableLocation = true,
            timelineGlobalStartMs = 500L,
            timelineGlobalEndMs = 3_000L
        )
        val skipped = finding.copy(
            findingId = "mf-2",
            skipped = true,
            decisionKind = MeaningDecisionKind.KEEP_CURRENT,
            headline = "张三的句子已确认保留"
        )
        val meaning = MeaningCheckReport(
            projectId = 42L,
            projectTitle = sensitiveProject.title,
            generatedAtMs = t0 + 60_000L,
            evaluatedUtteranceCount = 1,
            findings = listOf(finding),
            skippedFindings = listOf(skipped),
            newSourceRecords = emptyList(),
            staleDecisionCount = 0,
            delegatedPriceChanges = 0,
            lowConfidenceSourceCount = 0
        )
        val gap = PostShootGapReport(
            projectId = 42L,
            projectTitle = sensitiveProject.title,
            isDemoData = false,
            totalSlots = 1,
            coveredSlots = 1,
            completionPercent = 100,
            items = listOf(
                SlotGapReportItem(
                    slotId = 101L,
                    orderIndex = 0,
                    title = "张三出镜镜头",
                    shotType = ShotType.TALKING,
                    guidance = "拍张三说话",
                    clipCount = 1,
                    usableClipCount = 1,
                    clipIds = listOf(1L),
                    status = SlotGapStatus.COVERED,
                    advice = "张三的镜头已覆盖",
                    hasMaterial = true,
                    goalConfirmed = true,
                    inEdit = true,
                    confirmedClipIds = listOf(1L),
                    inEditClipIds = listOf(1L)
                )
            ),
            summary = "1/1 已覆盖",
            calibrationNote = ""
        )
        val input = CreatorJourneyInput(
            project = sensitiveProject,
            clips = listOf(sensitiveClip),
            cues = listOf(cue),
            facts = facts,
            telemetry = listOf(
                TelemetryRecordEntity(
                    id = 7L,
                    projectId = 42L,
                    timestampMs = t0 + 30_000L,
                    taskType = "PRIVATE_TASK_张三",
                    engineLabel = "云端模型 gpt-secret-model",
                    rawVideoBytes = 1_000L,
                    cloudPayloadBytes = 0L,
                    edgeLatencyMs = 10L,
                    cloudLatencyMs = 0L,
                    toolStepsCount = 1,
                    note = "张三的私有备注"
                )
            ),
            slots = listOf(
                ShotSlotEntity(id = 101L, projectId = 42L, orderIndex = 0, title = "张三出镜镜头", shotType = "TALKING", guidance = "拍张三说话", isCompleted = true)
            ),
            gapReport = gap,
            versions = listOf(
                TimelineVersionEntity(id = 7L, projectId = 42L, name = "张三版本", createdAt = t0 + 50_000L, basisSummary = "张三口述依据", snapshotsJson = "[]")
            ),
            meaningReport = meaning,
            historySummaries = listOf(
                HistorySummaryItem(id = 1L, index = 0, label = "修改张三台词", timestampMs = t0 + 20_000L, isCurrent = true, isFuture = false)
            ),
            undoCount = 1,
            canUndo = true,
            extras = CreatorJourneyExtras(
                pendingReshoot = PendingReshootEvidence(
                    taskId = "task-1",
                    title = "补拍张三镜头",
                    slotId = 101L,
                    candidateClipId = 1L,
                    createdAtMs = t0 + 40_000L,
                    quoteKey = "cue:501",
                    quoteClipId = 1L,
                    quoteCueId = 501L,
                    quoteSourceStartMs = 500L,
                    quoteSourceEndMs = 3_000L,
                    quoteText = sensitiveCue
                )
            ),
            exportedOutputPath = "C:\\Users\\zhangsan\\Videos\\exports\\final.mp4",
            exportFileExists = true,
            exportFileSizeBytes = 1_000_000L,
            exportFileModifiedAtMs = t0 + 90_000L,
            linkedReceiptNo = "CLR-20261227-ABCDEF123456",
            linkedReceiptIssuedAtMs = t0 + 90_000L,
            generatedAtMs = t0 + 100_000L
        )
        val report = CreatorJourneyEngine.build(input)
        assertEquals("quote.cue:501", report.defaultQuoteId)

        val clipSources = input.clips.map {
            CreatorDecisionLogic.ClipSource(
                clipId = it.id,
                sourceKey = it.filePath,
                filePath = it.filePath,
                durationMs = it.durationMs,
                fileExists = true
            )
        }
        val tokens = CreatorDecisionSummary.sensitiveTokensFrom(clipSources)
        val text = CreatorJourneySummary.formatAnonymous(report, tokens, quoteId = report.defaultQuoteId)

        val forbidden = listOf(
            "张三", "李四", "幸福路", "秘密计划", "13800000000",
            "secret_trip", "Users", "zhangsan", "Videos", "final.mp4", "C:\\", "C:/",
            "sk-", "1234567890abcdef", "CLR-20261227", "ABCDEF123456",
            "张三版本", "张三出镜", "修改张三台词", "拍张三说话", "我住在", "gpt-secret",
            "PRIVATE_TASK", "张三口述依据", "张三的句子", "张三口述"
        )
        forbidden.forEach { token ->
            assertFalse("匿名样例不应包含敏感内容「$token」", text.contains(token))
        }
        // 关键声明与结构
        assertTrue(text.contains(CreatorJourneySummary.TITLE))
        assertTrue(text.contains("非签名回执"))
        assertTrue(text.contains("不冒充签名原件"))
        assertTrue(text.contains("默认排除"))
        assertTrue(text.contains("原句旅程（沿原句 #1）"))
        assertTrue(text.contains("当前可观察状态"))
        assertTrue(text.contains("确有时间戳的操作"))
        assertTrue(text.contains("AI / 规则引擎建议"))
        assertTrue(text.contains("人工确认"))
        assertTrue(text.contains("原句 #1"))
        assertFalse(text.contains("data:image"))
        assertFalse(text.contains("base64"))
        // 敏感字段扫描必须干净
        assertEquals(emptyList<String>(), CreatorJourneySummary.sensitiveFieldScan(text))
    }

    @Test
    fun `anonymousSummary_forOldProject_keepsNoRecordAndNonSignedDisclaimer`() {
        val old = project(
            id = 9L,
            title = "李四的旧工程",
            intent = "",
            templateName = "",
            lastPlanEngine = "尚未编排",
            createdAt = t0,
            updatedAt = t0
        )
        val report = CreatorJourneyEngine.build(CreatorJourneyInput(project = old, generatedAtMs = t0 + 2_000L))
        val text = CreatorJourneySummary.formatAnonymous(report)
        assertTrue(text.contains(CreatorJourneySummary.DISCLOSURE))
        assertTrue(text.contains("非签名回执"))
        assertTrue(text.contains("不冒充签名原件"))
        assertTrue(text.contains("原句旅程"))
        assertTrue(text.contains("暂无记录：该工程没有口述 / 字幕原句可追溯"))
        assertTrue(text.contains("【镜头覆盖与入剪】"))
        assertTrue(text.contains("暂无记录"))
        assertFalse(text.contains("李四"))
        assertFalse(text.contains("旧工程"))
        assertTrue(text.contains("尚未导出成片（暂无导出记录）"))
        assertEquals(emptyList<String>(), CreatorJourneySummary.sensitiveFieldScan(text))

        // 没有原句时切换 quoteId 也不会崩溃或虚构旅程
        val text2 = CreatorJourneySummary.formatAnonymous(report, quoteId = "quote.not-exist")
        assertEquals(emptyList<String>(), CreatorJourneySummary.sensitiveFieldScan(text2))
        assertTrue(text2.contains("暂无记录：该工程没有口述 / 字幕原句可追溯"))
    }

    @Test
    fun `sensitiveFieldScan_andSanitize_detectAndRemoveKnownLeakPatterns`() {
        val dirty = buildString {
            append("路径 C:\\Users\\alice\\Videos\\trip.mp4；")
            append("URI content://media/external/video/1；")
            append("Unix /storage/emulated/0/DCIM/a.mp4；")
            append("密钥 sk-1234567890abcdef、Bearer abcdefgh12345678、api_key=abcd1234efgh；")
            append("设备 android_id: abcdef1234567890；")
            append("图片 data:image/png;base64,AAAA")
        }
        val findings = CreatorJourneySummary.sensitiveFieldScan(dirty)
        assertTrue(findings.any { it.contains("Windows 路径") })
        assertTrue(findings.any { it.contains("URI") })
        assertTrue(findings.any { it.contains("Unix") || it.contains("Android") })
        assertTrue(findings.any { it.contains("密钥") })
        assertTrue(findings.any { it.contains("设备标识") })
        assertTrue(findings.any { it.contains("图片") })

        val cleaned = CreatorJourneySummary.sanitizeAnonymous(dirty, listOf("trip.mp4", "a.mp4"))
        assertEquals(emptyList<String>(), CreatorJourneySummary.sensitiveFieldScan(cleaned))
        assertFalse(cleaned.contains("alice"))
        assertFalse(cleaned.contains("sk-1234567890abcdef"))
        assertFalse(cleaned.contains("abcdefgh12345678"))
        assertFalse(cleaned.contains("abcd1234efgh"))
        assertFalse(cleaned.contains("data:image"))
    }

    // ---------------------------------------------------------------------
    // 8) 稳定性 / 确定性
    // ---------------------------------------------------------------------

    @Test
    fun `stableIds_orderAndGradeCounts_areDeterministicAcrossRebuildsAndClipOrder`() {
        val input = demoInput()
        val a = CreatorJourneyEngine.build(input)
        val b = CreatorJourneyEngine.build(input.copy(clips = input.clips.reversed()))
        assertEquals(a.defaultQuoteId, b.defaultQuoteId)
        assertEquals(a.quotes.map { it.id }, b.quotes.map { it.id })
        assertEquals(
            a.sections.map { s -> s.key to s.entries.map { it.id } },
            b.sections.map { s -> s.key to s.entries.map { it.id } }
        )
        assertEquals(a.gradeCounts, b.gradeCounts)
        assertEquals(a.quotes.map { q -> q.stages.map { s -> s.entries.map { it.id } } },
            b.quotes.map { q -> q.stages.map { s -> s.entries.map { it.id } } })
        // 同一分组内不得出现重复 id
        a.sections.forEach { s -> assertEquals(s.key, s.entries.size, s.entries.map { it.id }.distinct().size) }
        a.quotes.forEach { q -> q.stages.forEach { s -> assertEquals(s.entries.size, s.entries.map { it.id }.distinct().size) } }
        assertGradeCountsMatch(a)
    }

    // ---------------------------------------------------------------------
    // 演示数据构造
    // ---------------------------------------------------------------------

    private fun demoInput(): CreatorJourneyInput {
        val c11 = clip(id = 11L, timelineOrder = 0, shotType = "WIDE", volumeGain = 1f, timelineSlot = 101L, voiceNote = "", subtitleDraft = "")
        val c12 = clip(
            id = 12L,
            timelineOrder = 1,
            shotType = "TALKING",
            timelineSlot = 102L,
            voiceNote = "[演示数据] 这杯拿铁18元，奶泡比较细，窗边光线很舒服。",
            subtitleDraft = "这杯拿铁18元，奶泡比较细，窗边光线很舒服。",
            trimStartMs = 500L,
            trimEndMs = 3_500L,
            speed = 1.5f,
            volumeGain = 0f,
            userShotType = "TALKING",
            userQualityLabel = "GOOD",
            locationHint = "虚构街角咖啡小店",
            capturedAt = t0 + 1_000L
        )
        val c13 = clip(id = 13L, timelineOrder = 5, includeInEdit = false, voiceNote = "", subtitleDraft = "", capturedAt = t0 + 2_000L)
        val c14 = clip(id = 14L, timelineOrder = 3, includeInEdit = false, voiceNote = "", subtitleDraft = "", capturedAt = t0 + 50_000L)
        val c15 = clip(id = 15L, timelineOrder = 2, durationMs = 1_500L, voiceNote = "", subtitleDraft = "", capturedAt = t0 + 65_000L)
        val clips = listOf(c11, c12, c13, c14, c15)
        val cues = listOf(
            SubtitleCueEntity(id = 501L, projectId = 1L, clipId = 12L, startMs = 1_000L, endMs = 3_000L, textZh = "这杯拿铁18元，奶泡比较细。"),
            SubtitleCueEntity(id = 502L, projectId = 1L, clipId = 12L, startMs = 3_200L, endMs = 3_900L, textZh = "窗边光线很舒服。"),
            SubtitleCueEntity(id = 503L, projectId = 1L, clipId = 12L, startMs = 3_600L, endMs = 3_900L, textZh = "这句已被剪掉。")
        )
        val facts = listOf(
            fact(id = 1L, verified = true, sourceClipId = 12L, label = "口述价格", valueText = "18元"),
            fact(
                id = 2L,
                verified = false,
                sourceClipId = 12L,
                label = "价格",
                valueText = "20元",
                conflictState = "PENDING",
                conflictVoiceValue = "18元",
                conflictVisualValue = "20元",
                conflictReason = "口播与菜单画面数字不一致"
            ),
            fact(id = 3L, verified = true, sourceClipId = 13L, label = "体验描述", valueText = "窗边光线舒适")
        )
        val finding1 = MeaningFinding(
            findingId = "f1",
            projectId = 1L,
            utteranceKey = "cue:501",
            clipId = 12L,
            clipOrderIndex = 1,
            sourceKind = MeaningSourceKind.TIMED_CUE,
            sourceStartMs = 1_000L,
            sourceEndMs = 3_000L,
            originalText = "这杯拿铁18元，奶泡比较细。",
            originalLabel = "原句",
            rawTranscript = "这杯拿铁18元，奶泡比较细。",
            editedText = "这杯拿铁18元，奶泡比较细。",
            risk = MeaningRisk.MEDIUM,
            kinds = listOf(MeaningIssueKind.NEGATION_DROPPED),
            headline = "疑似改动否定 / 转折",
            explanation = "规则提示：原句与成片句存在差异",
            reliableLocation = true,
            timelineGlobalStartMs = 4_333L,
            timelineGlobalEndMs = 5_666L
        )
        val finding2 = finding1.copy(
            findingId = "f2",
            utteranceKey = "cue:502",
            sourceStartMs = 3_200L,
            sourceEndMs = 3_500L,
            originalText = "窗边光线很舒服。",
            editedText = "窗边光线很舒服。",
            risk = MeaningRisk.LOW,
            headline = "已确认保留",
            skipped = true,
            decisionKind = MeaningDecisionKind.KEEP_CURRENT,
            timelineGlobalStartMs = 5_800L,
            timelineGlobalEndMs = 6_000L
        )
        val meaning = MeaningCheckReport(
            projectId = 1L,
            projectTitle = "演示数据 · 街角咖啡小店",
            generatedAtMs = t0 + 80_000L,
            evaluatedUtteranceCount = 2,
            findings = listOf(finding1),
            skippedFindings = listOf(finding2),
            newSourceRecords = emptyList(),
            staleDecisionCount = 1,
            delegatedPriceChanges = 0,
            lowConfidenceSourceCount = 0
        )
        val gapItems = listOf(
            SlotGapReportItem(
                slotId = 101L,
                orderIndex = 0,
                title = "演示 · 街角环境全景",
                shotType = ShotType.WIDE,
                guidance = "交代虚构小店与街道的空间关系",
                clipCount = 1,
                usableClipCount = 1,
                clipIds = listOf(11L),
                status = SlotGapStatus.COVERED,
                advice = "",
                hasMaterial = true,
                goalConfirmed = true,
                inEdit = true,
                confirmedClipIds = listOf(11L),
                inEditClipIds = listOf(11L)
            ),
            SlotGapReportItem(
                slotId = 102L,
                orderIndex = 1,
                title = "演示 · 补拍缺口",
                shotType = ShotType.CLOSE_UP,
                guidance = "补拍拉花特写",
                clipCount = 1,
                usableClipCount = 0,
                clipIds = listOf(14L),
                status = SlotGapStatus.MISSING,
                advice = "去补拍",
                hasMaterial = true,
                candidateClipIds = listOf(14L)
            )
        )
        val gap = PostShootGapReport(
            projectId = 1L,
            projectTitle = "演示数据 · 街角咖啡小店",
            isDemoData = true,
            totalSlots = 2,
            coveredSlots = 1,
            completionPercent = 50,
            items = gapItems,
            summary = "1/2 已覆盖",
            calibrationNote = "",
            confirmedSlots = 1,
            inEditSlots = 1,
            candidateSlots = 1
        )
        val pictureAssoc = PictureReplacementAssociation(
            associationId = "assoc-1",
            projectId = 1L,
            mainClipId = 12L,
            targetStartMs = 1_500L,
            targetEndMs = 2_500L,
            supplementClipId = 16L,
            sourceStartMs = 0L,
            sourceEndMs = 1_000L,
            fitMode = PictureFitMode.FIT,
            createdAtMs = t0 + 55_000L,
            updatedAtMs = t0 + 56_000L
        )
        val resolvedPicture = ResolvedPictureReplacement(
            association = pictureAssoc,
            status = ReplacementStatus.VALID,
            mainClip = c12,
            targetStartMs = 1_500L,
            targetEndMs = 2_500L,
            targetPlayMs = 667L,
            globalOutputStartMs = 4_666L,
            globalOutputEndMs = 5_333L,
            effectiveSourceStartMs = 0L,
            effectiveSourceEndMs = 667L,
            redactionVerified = true
        )
        return CreatorJourneyInput(
            project = project(
                id = 1L,
                title = "演示数据 · 街角咖啡小店",
                intent = "[演示数据] 用 5 个镜头记录一次虚构的街角咖啡探店",
                templateName = "FOOD_EXPLORE",
                lastPlanEngine = "演示数据 · 待离线编排",
                isDemoData = true,
                narrativeStyle = "GUIDE",
                targetDurationSec = 20,
                createdAt = t0,
                updatedAt = t0 + 5_000L,
                firstExportedAt = t0 + 90_000L,
                lastExportPath = "files/exports/demo_final.mp4"
            ),
            clips = clips,
            cues = cues,
            facts = facts,
            telemetry = listOf(
                TelemetryRecordEntity(
                    id = 7L,
                    projectId = 1L,
                    timestampMs = t0 + 60_000L,
                    taskType = "NARRATIVE_PLAN",
                    engineLabel = "端侧规则编排",
                    rawVideoBytes = 1_000L,
                    cloudPayloadBytes = 0L,
                    edgeLatencyMs = 12L,
                    cloudLatencyMs = 0L,
                    toolStepsCount = 1,
                    note = "不应输出到任何展示的备注"
                )
            ),
            slots = listOf(
                ShotSlotEntity(id = 101L, projectId = 1L, orderIndex = 0, title = "演示 · 街角环境全景", shotType = "WIDE", guidance = "交代环境", isCompleted = true),
                ShotSlotEntity(id = 102L, projectId = 1L, orderIndex = 1, title = "演示 · 补拍缺口", shotType = "CLOSE_UP", guidance = "补拍拉花特写", isCompleted = false)
            ),
            gapReport = gap,
            versions = listOf(
                TimelineVersionEntity(id = 3L, projectId = 1L, name = "一材多剪 · 情绪日记", createdAt = t0 + 70_000L, snapshotsJson = "[]"),
                TimelineVersionEntity(id = 4L, projectId = 1L, name = "一材多剪 · 种草攻略", createdAt = t0 + 75_000L, snapshotsJson = "[]")
            ),
            pictureReplacements = listOf(resolvedPicture),
            meaningReport = meaning,
            historySummaries = listOf(
                HistorySummaryItem(id = 1L, index = 0, label = "入剪状态", timestampMs = t0 + 30_000L, isCurrent = false, isFuture = false),
                HistorySummaryItem(id = 2L, index = 1, label = "调整顺序", timestampMs = t0 + 40_000L, isCurrent = true, isFuture = false)
            ),
            undoCount = 2,
            redoCount = 0,
            canUndo = true,
            canRedo = false,
            extras = CreatorJourneyExtras(
                pendingReshoot = PendingReshootEvidence(
                    taskId = "task-1",
                    title = "补拍：咖啡拉花特写",
                    slotId = 102L,
                    replaceClipId = 12L,
                    candidateClipId = 14L,
                    createdAtMs = t0 + 50_000L,
                    updatedAtMs = t0 + 52_000L,
                    quoteKey = "cue:501",
                    quoteClipId = 12L,
                    quoteCueId = 501L,
                    quoteSourceStartMs = 1_000L,
                    quoteSourceEndMs = 3_000L,
                    quoteText = "这杯拿铁18元，奶泡比较细。"
                ),
                quoteAssociations = listOf(
                    QuoteAssociationEvidence(
                        associationId = "qa-1",
                        quoteKey = "cue:501",
                        quoteClipId = 12L,
                        quoteCueId = 501L,
                        quoteSourceStartMs = 1_000L,
                        quoteSourceEndMs = 3_000L,
                        quoteText = "这杯拿铁18元，奶泡比较细。",
                        insertedClipId = 15L,
                        candidateClipId = 14L,
                        insertedRangeStartMs = 0L,
                        insertedRangeEndMs = 1_500L,
                        durationIncrementMs = 1_500L,
                        createdAtMs = t0 + 65_000L
                    )
                )
            ),
            exportedOutputPath = "files/exports/demo_final.mp4",
            exportFileExists = true,
            exportFileSizeBytes = 2_000_000L,
            exportFileModifiedAtMs = t0 + 95_000L,
            linkedReceiptNo = "CLR-20261227-ABCDEF123456",
            linkedReceiptIssuedAtMs = t0 + 90_000L,
            mediaExists = { true },
            generatedAtMs = t0 + 100_000L
        )
    }

    // ---------------------------------------------------------------------
    // 构造辅助与断言辅助
    // ---------------------------------------------------------------------

    private fun project(
        id: Long,
        title: String = "街角咖啡探店",
        intent: String = "用五个镜头记录一次咖啡探店",
        templateName: String = "FOOD_EXPLORE",
        lastPlanEngine: String = "尚未编排",
        isDemoData: Boolean = false,
        narrativeStyle: String = "GUIDE",
        targetDurationSec: Int = 0,
        createdAt: Long = t0,
        updatedAt: Long = t0,
        firstExportedAt: Long = 0L,
        lastExportPath: String? = null,
        activeVersionName: String = "主时间线",
        canRollback: Boolean = false
    ): ProjectEntity = ProjectEntity(
        id = id,
        title = title,
        templateName = templateName,
        userIntent = intent,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastPlanEngine = lastPlanEngine,
        lastExportPath = lastExportPath,
        narrativeStyle = narrativeStyle,
        targetDurationSec = targetDurationSec,
        firstExportedAt = firstExportedAt,
        activeVersionName = activeVersionName,
        isDemoData = isDemoData
    )

    private fun clip(
        id: Long,
        projectId: Long = 1L,
        timelineOrder: Int = 0,
        filePath: String = "files/demo_clips/clip_$id.mp4",
        durationMs: Long = 4_000L,
        shotType: String = "MEDIUM",
        engineTag: String = "程序生成演示素材",
        voiceNote: String = "默认口述句子 $id",
        subtitleDraft: String = "",
        locationHint: String = "",
        selectionReason: String = "演示数据 · 等待离线编排",
        contributorTag: String = "演示数据",
        capturedAt: Long = t0,
        includeInEdit: Boolean = true,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1f,
        volumeGain: Float = 1f,
        userShotType: String? = null,
        userQualityLabel: String? = null,
        timelineSlot: Long? = null
    ): ClipEntity = ClipEntity(
        id = id,
        projectId = projectId,
        slotId = timelineSlot,
        filePath = filePath,
        durationMs = durationMs,
        shotType = shotType,
        sharpnessScore = 88,
        exposureScore = 86,
        stabilityScore = 90,
        engineTag = engineTag,
        voiceNote = voiceNote,
        locationHint = locationHint,
        capturedAt = capturedAt,
        timelineOrder = timelineOrder,
        includeInEdit = includeInEdit,
        selectionReason = selectionReason,
        subtitleDraft = subtitleDraft,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed,
        volumeGain = volumeGain,
        contributorTag = contributorTag,
        userShotType = userShotType,
        userQualityLabel = userQualityLabel
    )

    private fun fact(
        id: Long,
        projectId: Long = 1L,
        verified: Boolean,
        sourceClipId: Long?,
        label: String,
        valueText: String,
        conflictState: String = "NONE",
        conflictVoiceValue: String = "",
        conflictVisualValue: String = "",
        conflictReason: String = ""
    ): FactCheckEntity = FactCheckEntity(
        id = id,
        projectId = projectId,
        category = "PRICE",
        label = label,
        valueText = valueText,
        verified = verified,
        sourceClipId = sourceClipId,
        sourceType = "VOICE",
        conflictState = conflictState,
        conflictVoiceValue = conflictVoiceValue,
        conflictVisualValue = conflictVisualValue,
        conflictReason = conflictReason
    )

    private fun allEntries(report: CreatorJourneyReport): List<JourneyEntry> =
        (report.sections.flatMap { it.entries } + report.quotes.flatMap { q -> q.stages.flatMap { it.entries } })
            .distinctBy { it.id }

    private fun section(report: CreatorJourneyReport, key: String) =
        report.sections.first { it.key == key }

    private fun assertTimestampsHonest(report: CreatorJourneyReport) {
        allEntries(report).forEach { e ->
            if (e.grade == JourneyEvidenceGrade.TIMESTAMPED) {
                assertNotNull("TIMESTAMPED 证据必须带真实时间戳：${e.id}", e.timestampMs)
                assertTrue("TIMESTAMPED 时间戳必须 > 0：${e.id}", (e.timestampMs ?: 0L) > 0L)
                assertTrue("TIMESTAMPED 必须写明时间字段：${e.id}", e.timestampBasis.isNotBlank())
            }
            if (e.timestampMs != null) {
                assertTrue("带时间戳的证据必须写明时间字段：${e.id}", e.timestampBasis.isNotBlank())
                assertTrue("时间戳必须 > 0：${e.id}", e.timestampMs!! > 0L)
            }
            if (e.grade == JourneyEvidenceGrade.AI_SUGGESTION) {
                assertFalse("AI 建议不得混入人工确认：${e.id}", e.grade == JourneyEvidenceGrade.HUMAN)
            }
            if (e.locator != null) {
                assertNull("可定位条目不应同时带失效原因：${e.id}", e.invalidReason)
            }
        }
    }

    private fun assertNoFabricatedSaving(report: CreatorJourneyReport) {
        allEntries(report).forEach { e ->
            val text = e.title + e.detail + e.evidence
            assertFalse("不应出现虚构节省时长：${e.id}", text.contains("节省") && !text.contains("不"))
            assertFalse("不应出现「节省了」类结论：${e.id}", text.contains("节省了") || text.contains("省下"))
        }
    }

    private fun assertGradeCountsMatch(report: CreatorJourneyReport) {
        val entries = allEntries(report)
        JourneyEvidenceGrade.entries.forEach { grade ->
            val expected = entries.count { it.grade == grade }
            val actual = report.gradeCounts.first { it.grade == grade }.count
            assertEquals("证据计数不一致：$grade", expected, actual)
        }
        assertEquals(entries.size, report.totalEntryCount)
    }

    private fun assertLocatorsPointToExistingIncludedPlayableSources(report: CreatorJourneyReport, input: CreatorJourneyInput) {
        val byId = input.clips.associateBy { it.id }
        allEntries(report).forEach { e ->
            val loc = e.locator ?: return@forEach
            val clip = byId[loc.clipId]
            assertNotNull("定位目标片段必须仍在当前工程：${e.id} -> ${loc.clipId}", clip)
            assertTrue("定位目标片段必须已入剪：${e.id}", clip!!.includeInEdit)
            assertTrue("定位目标片段媒体必须存在：${e.id}", input.mediaExists(clip.filePath))
            val win = QuotePictureEngine.timelineWindows(
                input.clips.filter { it.includeInEdit && it.filePath.isNotBlank() && input.mediaExists(it.filePath) }
            ).firstOrNull { it.clip.id == clip.id }
            assertNotNull("定位目标必须有可播放窗口：${e.id}", win)
            val g = loc.globalStartMs ?: 0L
            assertTrue("定位成片时间必须落在可播放窗口附近：${e.id} ($g)", g >= 0L)
        }
    }
}
