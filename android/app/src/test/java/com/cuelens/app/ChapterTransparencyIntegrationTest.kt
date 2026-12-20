package com.cuelens.app

import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.privacy.CloudDataFlowCatalog
import com.cuelens.app.privacy.CloudFlowStatus
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.transparency.DataFlowStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 章节「导出说明」（AI 决策说明）与隐私数据流目录的接入验证。 */
class ChapterTransparencyIntegrationTest {

    private val chapters = listOf(
        StoryChapter("ch_1_0_4000", "开场", 0L, 4_000L, listOf(1L), ChapterSource.EDGE_RULE, "开场"),
        StoryChapter("ch_2_4000_12000", "中段", 4_000L, 12_000L, listOf(2L), ChapterSource.CLOUD_REFINED, "云端优化标题（m）")
    )

    private fun project(chaptersJson: String) = ProjectEntity(
        id = 7L, title = "周末探店", templateName = "FOOD_EXPLORE", userIntent = "记录", chaptersJson = chaptersJson
    )

    private fun report(project: ProjectEntity, hasKey: Boolean, telemetry: List<TelemetryRecordEntity>) = AiTransparencyBuilder.build(
        project = project,
        clips = emptyList(),
        facts = emptyList(),
        motions = emptyList(),
        sfx = emptyList(),
        cues = emptyList(),
        telemetry = telemetry,
        hasValidKey = hasKey,
        cloudModel = "glm-4v-flash",
        aiDisclosureEnabled = true
    )

    private fun chapterTelemetry(bytes: Long) = TelemetryRecordEntity(
        projectId = 7L, taskType = CloudDataFlowCatalog.TASK_CHAPTER_TITLE_CLOUD, engineLabel = "云端章节标题优化 (m)",
        rawVideoBytes = 0L, cloudPayloadBytes = bytes, edgeLatencyMs = 0L, cloudLatencyMs = 300L, toolStepsCount = 2
    )

    @Test
    fun reportListsChaptersWithSourceAndRange() {
        val r = report(project(ChapterCodec.encode(chapters, "[端侧章节规则 v1]", true)), hasKey = true, telemetry = emptyList())
        assertEquals(2, r.chapterItems.size)
        assertEquals("00:00–00:04", r.chapterItems[0].rangeLabel)
        assertEquals("端侧规则（离线）", r.chapterItems[0].sourceLabel)
        assertEquals("云端优化标题", r.chapterItems[1].sourceLabel)
        assertTrue(r.chapterSourceLabel.contains("[端侧章节规则 v1]"))
        // 无章节 → 如实显示「尚未生成章节」
        val empty = report(project(""), hasKey = false, telemetry = emptyList())
        assertTrue(empty.chapterItems.isEmpty())
        assertEquals("尚未生成章节", empty.chapterSourceLabel)
    }

    @Test
    fun chapterCloudPathIsReportedHonestly() {
        val sent = report(project(ChapterCodec.encode(chapters)), hasKey = true, telemetry = listOf(chapterTelemetry(1_024L)))
        val sentItem = sent.dataFlowItems.first { it.kind.contains("章节云端优化") }
        assertEquals(DataFlowStatus.SENT, sentItem.status)
        assertTrue(sentItem.evidence.contains("1.0 KB"))
        assertTrue(sent.anyCloudUpload)
        // 已配置 Key 但无遥测 → 无上传记录；未配置 Key → 未上传
        val noRecord = report(project(ChapterCodec.encode(chapters)), hasKey = true, telemetry = emptyList())
        assertEquals(DataFlowStatus.NO_RECORD, noRecord.dataFlowItems.first { it.kind.contains("章节云端优化") }.status)
        val offline = report(project(ChapterCodec.encode(chapters)), hasKey = false, telemetry = emptyList())
        val offlineItem = offline.dataFlowItems.first { it.kind.contains("章节云端优化") }
        assertEquals(DataFlowStatus.NOT_SENT, offlineItem.status)
        assertFalse(offline.anyCloudUpload)
        // 来源标注为云端优化但无字节记录 → 按来源标注推断
        val inferred = report(project(ChapterCodec.encode(chapters, "", true)), hasKey = true, telemetry = emptyList())
        assertEquals(DataFlowStatus.INFERRED, inferred.dataFlowItems.first { it.kind.contains("章节云端优化") }.status)
    }

    @Test
    fun plainTextAndMarkdownExportsIncludeChapterSection() {
        val r = report(project(ChapterCodec.encode(chapters, "[端侧章节规则 v1]", false)), hasKey = false, telemetry = emptyList())
        val text = AiTransparencyBuilder.formatPlainText(r, generatedAtMs = 0L)
        val md = AiTransparencyBuilder.formatMarkdown(r, generatedAtMs = 0L)
        assertTrue(text.contains("五、自动章节与小标题（[端侧章节规则 v1] · 端侧规则（离线） ×1、云端优化标题 ×1）"))
        assertTrue(text.contains("1. 00:00–00:04 开场［端侧规则（离线）·1 段］"))
        assertTrue(text.contains("六、口径与已知限制"))
        assertTrue(text.contains("自动章节：边界与小标题由端侧确定性规则生成"))
        assertTrue(md.contains("## 5. 自动章节与小标题"))
        assertTrue(md.contains("| 2 | 00:04–00:12 | 中段 | 云端优化标题 | 1 | 云端优化标题（m） |"))
        assertTrue(md.contains("## 6. 口径与已知限制"))
        assertFalse(text.contains("五、口径与已知限制"))
    }

    @Test
    fun privacyCatalogCoversChapterCloudPathWithOfflineFallback() {
        val item = CloudDataFlowCatalog.items.first { it.operation.contains("章节小标题云端优化") }
        assertEquals(CloudFlowStatus.ON_USER_ACTION_WITH_KEY, item.status)
        assertTrue(item.recordedByTelemetry)
        assertTrue(item.localFallback.contains("无 Key"))
        assertTrue(item.payload.contains("不含任何画面"))
        assertEquals("章节标题云端优化", CloudDataFlowCatalog.telemetryUploadLabels[CloudDataFlowCatalog.TASK_CHAPTER_TITLE_CLOUD])
        val evidence = PrivacyDataFlowBuilder.uploadEvidence(listOf(chapterTelemetry(600L), chapterTelemetry(400L)))
        val chapter = evidence.first { it.taskType == CloudDataFlowCatalog.TASK_CHAPTER_TITLE_CLOUD }
        assertEquals(2, chapter.callCount)
        assertEquals(1_000L, chapter.payloadBytes)
        assertNull(PrivacyDataFlowBuilder.uploadEvidence(listOf(chapterTelemetry(0L))).firstOrNull { it.taskType == CloudDataFlowCatalog.TASK_CHAPTER_TITLE_CLOUD })
    }
}
