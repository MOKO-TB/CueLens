package com.cuelens.app

import com.cuelens.app.WidgetTestFixtures.emptySnapshot
import com.cuelens.app.WidgetTestFixtures.fullSnapshot
import com.cuelens.app.widget.WidgetAction
import com.cuelens.app.widget.WidgetChecklistFocus
import com.cuelens.app.widget.WidgetContentBuilder
import com.cuelens.app.widget.WidgetDestination
import com.cuelens.app.widget.WidgetTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetContentBuilderTest {

    @Test
    fun `quick content summarizes full project with conflict priority tip`() {
        val content = WidgetContentBuilder.quick(fullSnapshot())
        assertEquals("西湖周末日记", content.title)
        assertEquals("分镜 1/3", content.badge)
        assertEquals(WidgetTone.INFO, content.badgeTone)
        assertEquals("已录 2 段 · 分镜 1/3 · 成片 9 秒 · 本地隐私保护", content.subtitle)
        assertEquals(listOf("片段", "待补拍", "事实核对"), content.metrics.map { it.caption })
        assertEquals(listOf("2 段", "2 项", "2/4"), content.metrics.map { it.value })
        assertEquals(listOf(WidgetTone.INFO, WidgetTone.WARNING, WidgetTone.WARNING), content.metrics.map { it.tone })
        assertEquals("有 1 项事实冲突待裁决", content.tip)
    }

    @Test
    fun `quick content marks demo project and shows next gap when facts are settled`() {
        val content = WidgetContentBuilder.quick(
            fullSnapshot().copy(
                isDemoData = true,
                factsVerified = 4,
                factsNeedsReview = 0,
                factsPendingConflict = 0
            )
        )
        assertTrue(content.subtitle.startsWith("演示工程 · 已录 2 段 · 分镜 1/3"))
        assertEquals("4/4", content.metrics[2].value)
        assertEquals(WidgetTone.SUCCESS, content.metrics[2].tone)
        assertEquals("下一镜：现场口述感受（现场口述 · 缺失）", content.tip)
    }

    @Test
    fun `quick content reports success when all slots are covered`() {
        val content = WidgetContentBuilder.quick(
            fullSnapshot().copy(
                coveredSlots = 3,
                completionPercent = 100,
                missingSlotCount = 0,
                lowQualitySlotCount = 0,
                gaps = emptyList(),
                factsTotal = 0,
                factsVerified = 0,
                factsNeedsReview = 0,
                factsPendingConflict = 0
            )
        )
        assertEquals("分镜 3/3", content.badge)
        assertEquals(WidgetTone.SUCCESS, content.badgeTone)
        assertEquals("0 项", content.metrics[1].value)
        assertEquals(WidgetTone.SUCCESS, content.metrics[1].tone)
        assertEquals("—", content.metrics[2].value)
        assertEquals(WidgetTone.NEUTRAL, content.metrics[2].tone)
        assertEquals("分镜骨架已齐备，可进入剪辑台", content.tip)
    }

    @Test
    fun `quick content empty state stays honest`() {
        val content = WidgetContentBuilder.quick(emptySnapshot())
        assertEquals("CueLens 随拍场记", content.title)
        assertEquals("随时开拍", content.badge)
        assertEquals("点击一键直达专业拍摄、AI 剪辑或语义相册", content.subtitle)
        assertEquals(listOf("0 段", "—", "—"), content.metrics.map { it.value })
        assertEquals(listOf(WidgetTone.NEUTRAL, WidgetTone.NEUTRAL, WidgetTone.NEUTRAL), content.metrics.map { it.tone })
        assertTrue(content.tip.contains("打开应用创建拍摄意图"))
    }

    @Test
    fun `progress content exposes ring gap list and slot-locking shoot action`() {
        val content = WidgetContentBuilder.progress(fullSnapshot())
        assertEquals("西湖周末日记", content.title)
        assertEquals("1/3 镜", content.badge)
        assertEquals(WidgetTone.WARNING, content.badgeTone)
        assertEquals(33, content.percent)
        assertEquals("33%", content.percentLabel)
        assertEquals("已录 2 段 · 覆盖 1/3 个槽位 · 成片 9 秒", content.summary)
        assertEquals("下一镜：现场口述感受（现场口述 · 缺失）", content.nextLine)
        assertEquals(
            listOf(
                "1. 现场口述感受 · 现场口述 · 缺失",
                "2. 咖啡特写 · 特写/细节 · 画质偏低"
            ),
            content.gapLines
        )
        assertTrue(content.hasGaps)
        assertEquals("补拍下一镜", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.CAMERA_SLOT, 103L), content.primaryAction)
        assertEquals("缺口报告", content.secondaryLabel)
        assertEquals(WidgetAction(WidgetDestination.GAP_REPORT), content.secondaryAction)
    }

    @Test
    fun `progress content empty state routes to project creation flow`() {
        val content = WidgetContentBuilder.progress(emptySnapshot())
        assertEquals("待创建", content.badge)
        assertEquals("—", content.percentLabel)
        assertEquals(0, content.percent)
        assertEquals("打开应用创建拍摄意图，自动统计分镜进度", content.summary)
        assertEquals("创建工程后即可开始记录镜头", content.nextLine)
        assertEquals(listOf("暂无待补拍项"), content.gapLines)
        assertFalse(content.hasGaps)
        assertEquals("开始拍摄", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.CAMERA_PRO), content.primaryAction)
        assertEquals("打开项目", content.secondaryLabel)
        assertEquals(WidgetAction(WidgetDestination.PROJECTS), content.secondaryAction)
    }

    @Test
    fun `progress content all covered switches to success and plain camera`() {
        val content = WidgetContentBuilder.progress(
            fullSnapshot().copy(
                coveredSlots = 3,
                completionPercent = 100,
                missingSlotCount = 0,
                lowQualitySlotCount = 0,
                gaps = emptyList()
            )
        )
        assertEquals("3/3 镜", content.badge)
        assertEquals(WidgetTone.SUCCESS, content.badgeTone)
        assertEquals("100%", content.percentLabel)
        assertEquals("核心镜头已齐备，可进入剪辑台", content.nextLine)
        assertEquals(listOf("全部槽位已覆盖，暂无待补拍"), content.gapLines)
        assertFalse(content.hasGaps)
        assertEquals("继续拍摄", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.CAMERA), content.primaryAction)
    }

    @Test
    fun `progress content without slots reports free recording mode`() {
        val content = WidgetContentBuilder.progress(
            fullSnapshot().copy(
                totalSlots = 0,
                coveredSlots = 0,
                completionPercent = 0,
                missingSlotCount = 0,
                lowQualitySlotCount = 0,
                gaps = emptyList()
            )
        )
        assertEquals("自由记录", content.badge)
        assertEquals("—", content.percentLabel)
        assertEquals("已录 2 段 · 尚未生成分镜槽位", content.summary)
        assertEquals("可在项目页生成镜头槽位，自动拆解下一镜", content.nextLine)
        assertEquals(listOf("尚未生成镜头槽位"), content.gapLines)
        assertEquals("继续拍摄", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.CAMERA), content.primaryAction)
    }

    @Test
    fun `checklist all focus shows combined gaps and facts`() {
        val content = WidgetContentBuilder.checklist(fullSnapshot(), WidgetChecklistFocus.ALL)
        assertEquals("待补拍 · 事实核对", content.title)
        assertEquals("待补拍 · 事实", content.compactTitle)
        assertEquals("2 补拍 · 2 核对", content.badge)
        assertEquals("4 项待办", content.compactBadge)
        assertEquals(WidgetTone.WARNING, content.badgeTone)
        assertTrue(content.showGaps)
        assertTrue(content.showFacts)
        assertEquals(2, content.gapCount)
        assertEquals(2, content.factsNeedsReview)
        assertEquals("待补拍 2 项：缺失 1 · 画质偏低 1", content.gapLine)
        assertEquals("下一项：现场口述感受（现场口述 · 缺失）", content.topGapLine)
        assertEquals("已核对 2/4 · 待核对 2 · 冲突待裁决 1", content.factsLine)
        assertEquals("有 1 项口述与画面冲突待裁决", content.conflictLine)
        assertEquals("2", content.gapCountLabel)
        assertEquals("2/4", content.factsCountLabel)
        assertEquals("缺失 1 · 画质偏低 1", content.gapBreakdownLine)
        assertEquals("下一项 现场口述感受（现场口述）", content.topGapShortLine)
        assertEquals("待核对 2 · 待裁决 1", content.factsBreakdownLine)
        assertEquals("有 1 项口述/画面冲突", content.conflictShortLine)
        assertEquals("补拍下一镜", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.CAMERA_SLOT, 103L), content.primaryAction)
        assertEquals("核对事实", content.secondaryLabel)
        assertEquals(WidgetAction(WidgetDestination.EDIT), content.secondaryAction)
    }

    @Test
    fun `checklist gaps only focus hides facts and keeps gap actions`() {
        val content = WidgetContentBuilder.checklist(fullSnapshot(), WidgetChecklistFocus.GAPS_ONLY)
        assertTrue(content.showGaps)
        assertFalse(content.showFacts)
        assertEquals("2 项待补拍", content.badge)
        assertEquals("2 项待补拍", content.compactBadge)
        assertEquals(WidgetTone.WARNING, content.badgeTone)
        assertEquals("下一项：现场口述感受（现场口述 · 缺失）", content.topGapLine)
        assertEquals("", content.conflictLine)
        assertEquals("", content.conflictShortLine)
        assertEquals("下一项 现场口述感受（现场口述）", content.topGapShortLine)
        assertEquals("补拍下一镜", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.CAMERA_SLOT, 103L), content.primaryAction)
        assertEquals("缺口报告", content.secondaryLabel)
        assertEquals(WidgetAction(WidgetDestination.GAP_REPORT), content.secondaryAction)
    }

    @Test
    fun `checklist facts only focus hides gaps and routes primary to editor`() {
        val content = WidgetContentBuilder.checklist(fullSnapshot(), WidgetChecklistFocus.FACTS_ONLY)
        assertFalse(content.showGaps)
        assertTrue(content.showFacts)
        assertEquals("2 项待核对", content.badge)
        assertEquals("2 项待核对", content.compactBadge)
        assertEquals(WidgetTone.WARNING, content.badgeTone)
        assertEquals("", content.topGapLine)
        assertEquals("", content.topGapShortLine)
        assertEquals("已核对 2/4 · 待核对 2 · 冲突待裁决 1", content.factsLine)
        assertEquals("核对事实", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.EDIT), content.primaryAction)
        assertEquals("缺口报告", content.secondaryLabel)
    }

    @Test
    fun `checklist reports all-ready and no-todo states accurately`() {
        val allVerified = fullSnapshot().copy(
            coveredSlots = 3,
            completionPercent = 100,
            missingSlotCount = 0,
            lowQualitySlotCount = 0,
            gaps = emptyList(),
            factsVerified = 4,
            factsNeedsReview = 0,
            factsPendingConflict = 0
        )
        val ready = WidgetContentBuilder.checklist(allVerified, WidgetChecklistFocus.ALL)
        assertEquals("全部就绪", ready.badge)
        assertEquals("全部就绪", ready.compactBadge)
        assertEquals(WidgetTone.SUCCESS, ready.badgeTone)
        assertEquals("镜头槽位已全部覆盖", ready.gapLine)
        assertEquals("全部槽位已覆盖", ready.topGapLine)
        assertEquals("已核对 4/4", ready.factsLine)
        assertEquals("事实项均已核对，可放心导出", ready.conflictLine)
        assertEquals("核对事实", ready.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.EDIT), ready.primaryAction)
        assertEquals("缺口报告", ready.secondaryLabel)

        val noFacts = allVerified.copy(factsTotal = 0, factsVerified = 0)
        val noTodo = WidgetContentBuilder.checklist(noFacts, WidgetChecklistFocus.ALL)
        assertEquals("暂无待办", noTodo.badge)
        assertEquals("暂无待办", noTodo.compactBadge)
        assertEquals(WidgetTone.SUCCESS, noTodo.badgeTone)
        assertEquals("暂无事实项：完成一次编排后自动抽取", noTodo.factsLine)
        assertEquals("继续拍摄", noTodo.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.CAMERA), noTodo.primaryAction)
    }

    @Test
    fun `checklist unverified fact without conflict gives actionable conflict line`() {
        val content = WidgetContentBuilder.checklist(
            fullSnapshot().copy(factsVerified = 3, factsNeedsReview = 1, factsPendingConflict = 0),
            WidgetChecklistFocus.ALL
        )
        assertEquals("2 补拍 · 1 核对", content.badge)
        assertEquals("已核对 3/4 · 待核对 1", content.factsLine)
        assertEquals("还有 1 项事实待核对（导出前处理更稳妥）", content.conflictLine)
        assertEquals("待核对 1 项", content.factsBreakdownLine)
        assertEquals("还有 1 项待核对", content.conflictShortLine)
    }

    @Test
    fun `checklist empty state routes to project creation`() {
        val content = WidgetContentBuilder.checklist(emptySnapshot(), WidgetChecklistFocus.ALL)
        assertEquals("待办清单", content.badge)
        assertEquals("待办清单", content.compactBadge)
        assertEquals(WidgetTone.INFO, content.badgeTone)
        assertEquals("打开应用创建拍摄意图与事实清单", content.gapLine)
        assertEquals("创建工程后自动汇总待补拍清单", content.topGapLine)
        assertEquals("打开应用创建工程后可核对事实", content.factsLine)
        assertEquals("—", content.gapCountLabel)
        assertEquals("—", content.factsCountLabel)
        assertEquals("开始拍摄", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.CAMERA_PRO), content.primaryAction)
        assertEquals("打开项目", content.secondaryLabel)
        assertEquals(WidgetAction(WidgetDestination.PROJECTS), content.secondaryAction)
    }

    @Test
    fun `story content combines highlight chapters and recent export`() {
        val content = WidgetContentBuilder.story(fullSnapshot())
        assertEquals("章节金句", content.title)
        assertEquals("2 章", content.badge)
        assertEquals(WidgetTone.SUCCESS, content.badgeTone)
        assertEquals("傍晚的西湖边，风很轻", content.quote)
        assertEquals("摘录 · 字幕", content.quoteSource)
        assertEquals("湖边开场与第一印象", content.chapterHeadline)
        assertEquals("0:00–0:18 · 共 2 章", content.chapterMeta)
        assertEquals(
            listOf(
                "湖边开场与第一印象  0:00–0:18",
                "咖啡店里的慢时光  0:18–0:41"
            ),
            content.chapterLines
        )
        assertEquals("章节来源：端侧规则（离线）", content.sourceLine)
        assertEquals("西湖周末日记 · xihu_final.mp4", content.recentExportLine)
        assertEquals("最近成片 · 刚刚", content.recentExportMeta)
        assertEquals("查看章节", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.EDIT), content.primaryAction)
        assertEquals("成片回执", content.secondaryLabel)
        assertEquals(WidgetAction(WidgetDestination.CREATION_RECEIPT), content.secondaryAction)
    }

    @Test
    fun `story content warns when chapters are stale`() {
        val content = WidgetContentBuilder.story(fullSnapshot().copy(chaptersStale = true))
        assertEquals("建议重生成", content.badge)
        assertEquals(WidgetTone.WARNING, content.badgeTone)
        assertEquals("时间线已变化，建议重新生成章节", content.sourceLine)
        assertEquals("成片回执", content.secondaryLabel)
        assertEquals(WidgetAction(WidgetDestination.CREATION_RECEIPT), content.secondaryAction)
    }

    @Test
    fun `story content project without chapters or export offers generation path`() {
        val content = WidgetContentBuilder.story(
            fullSnapshot().copy(
                chapters = emptyList(),
                chaptersStale = false,
                highlight = null,
                recentExportProjectTitle = null,
                recentExportFileName = null,
                recentExportAtMs = 0L
            )
        )
        assertEquals("待生成章节", content.badge)
        assertEquals(WidgetTone.INFO, content.badgeTone)
        assertEquals("添加口述、字幕或核对事实后，自动摘录到这里", content.quote)
        assertEquals("金句摘录", content.quoteSource)
        assertEquals("尚未生成自动章节", content.chapterHeadline)
        assertEquals("在剪辑台点击「自动章节」即可离线切分 3–6 章", content.chapterMeta)
        assertEquals(listOf("尚未生成章节"), content.chapterLines)
        assertEquals("端侧规则可离线切分章节，不编造内容", content.sourceLine)
        assertEquals("尚未导出成片，导出后在此显示", content.recentExportLine)
        assertEquals("最近成片", content.recentExportMeta)
        assertEquals("去生成章节", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.EDIT), content.primaryAction)
        assertEquals("素材相册", content.secondaryLabel)
        assertEquals(WidgetAction(WidgetDestination.ALBUM), content.secondaryAction)
    }

    @Test
    fun `story content empty state stays honest`() {
        val content = WidgetContentBuilder.story(emptySnapshot())
        assertEquals("待创建", content.badge)
        assertEquals(WidgetTone.INFO, content.badgeTone)
        assertEquals("打开应用，记录第一段口述或字幕", content.quote)
        assertEquals("尚未创建工程", content.chapterHeadline)
        assertEquals("创建工程后可生成 3–6 章", content.chapterMeta)
        assertEquals(listOf("暂无章节"), content.chapterLines)
        assertEquals("章节与摘录仅取真实数据，离线生成", content.sourceLine)
        assertEquals("尚未导出成片，导出后在此显示", content.recentExportLine)
        assertEquals("打开项目", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.PROJECTS), content.primaryAction)
        assertEquals("素材相册", content.secondaryLabel)
        assertEquals(WidgetAction(WidgetDestination.ALBUM), content.secondaryAction)
    }

    @Test
    fun `insights content summarizes telemetry and evaluation samples`() {
        val content = WidgetContentBuilder.insights(fullSnapshot())
        assertEquals("遥测评测", content.title)
        assertEquals("本机摘要", content.badge)
        assertEquals(WidgetTone.SUCCESS, content.badgeTone)
        assertEquals(listOf("遥测记录", "带宽节省", "时延 P50", "评测样本"), content.metrics.map { it.caption })
        assertEquals(listOf("3 条", "95%", "80 ms", "2 条"), content.metrics.map { it.value })
        assertEquals(
            listOf(WidgetTone.INFO, WidgetTone.SUCCESS, WidgetTone.INFO, WidgetTone.SUCCESS),
            content.metrics.map { it.tone }
        )
        assertEquals("满意度均分 4.5/5 · 对照记录 1 条 · 仅本机统计", content.footnote)
        assertEquals("遥测面板", content.primaryLabel)
        assertEquals(WidgetAction(WidgetDestination.TELEMETRY), content.primaryAction)
        assertEquals("评测面板", content.secondaryLabel)
        assertEquals(WidgetAction(WidgetDestination.FEEDBACK), content.secondaryAction)
    }

    @Test
    fun `insights content distinguishes telemetry-only and empty states`() {
        val empty = WidgetContentBuilder.insights(emptySnapshot())
        assertEquals("暂无样本", empty.badge)
        assertEquals(WidgetTone.INFO, empty.badgeTone)
        assertEquals(listOf("0 条", "—", "—", "0 条"), empty.metrics.map { it.value })
        assertTrue(empty.metrics.all { it.tone == WidgetTone.NEUTRAL })
        assertEquals("暂无遥测与评测样本；导出成片或提交反馈后在此汇总（仅本机）", empty.footnote)

        val telemetryOnly = WidgetContentBuilder.insights(
            fullSnapshot().copy(feedbackCount = 0, comparisonCount = 0, avgSatisfaction = null)
        )
        assertEquals("仅遥测", telemetryOnly.badge)
        assertEquals("0 条", telemetryOnly.metrics[3].value)
        assertEquals(WidgetTone.NEUTRAL, telemetryOnly.metrics[3].tone)
        assertEquals("满意度均分 — · 对照记录 0 条 · 仅本机统计", telemetryOnly.footnote)
    }
}
