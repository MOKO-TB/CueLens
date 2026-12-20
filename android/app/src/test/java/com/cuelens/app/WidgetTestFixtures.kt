package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.feedback.AnonymousContext
import com.cuelens.app.feedback.ComparisonArm
import com.cuelens.app.feedback.ComparisonRecord
import com.cuelens.app.feedback.FeedbackPanelSnapshot
import com.cuelens.app.feedback.TrialFeedback
import com.cuelens.app.feedback.TrialFeedbackInput
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.model.ThemeMode
import com.cuelens.app.widget.WidgetHomeSnapshot
import com.cuelens.app.widget.WidgetSnapshotFactory
import com.cuelens.app.widget.WidgetSnapshotInput

/** 桌面小组件 JVM 单测共用的纯数据夹具（不依赖 Android / Room 运行时）。 */
object WidgetTestFixtures {
    const val NOW = 1_700_000_000_000L
    const val ACTIVE_EXPORT_PATH = "/storage/emulated/0/Movies/CueLens/xihu_final.mp4"

    fun project(
        id: Long = 1L,
        title: String = "西湖周末日记",
        lastExportPath: String? = ACTIVE_EXPORT_PATH,
        updatedAt: Long = NOW - 1_000L,
        isDemoData: Boolean = false
    ) = ProjectEntity(
        id = id,
        title = title,
        templateName = SceneTemplate.CITY_TRAVEL.name,
        userIntent = "记录和朋友一起看日落的瞬间",
        createdAt = NOW - 100_000L,
        updatedAt = updatedAt,
        lastExportPath = lastExportPath,
        isDemoData = isDemoData
    )

    fun slot(
        id: Long,
        projectId: Long = 1L,
        order: Int,
        title: String,
        shotType: ShotType,
        isCompleted: Boolean = false
    ) = ShotSlotEntity(
        id = id,
        projectId = projectId,
        orderIndex = order,
        title = title,
        shotType = shotType.name,
        guidance = "保持稳定 3 秒",
        isCompleted = isCompleted
    )

    fun clip(
        id: Long,
        projectId: Long = 1L,
        slotId: Long? = null,
        filePath: String = "/tmp/clip$id.mp4",
        durationMs: Long = 5_000L,
        shotType: ShotType = ShotType.WIDE,
        sharpnessScore: Int = 88,
        exposureScore: Int = 85,
        stabilityScore: Int = 87,
        includeInEdit: Boolean = true,
        voiceNote: String = "",
        subtitleDraft: String = "",
        timelineOrder: Int = 0,
        capturedAt: Long = NOW - 5_000L
    ) = ClipEntity(
        id = id,
        projectId = projectId,
        slotId = slotId,
        filePath = filePath,
        durationMs = durationMs,
        shotType = shotType.name,
        sharpnessScore = sharpnessScore,
        exposureScore = exposureScore,
        stabilityScore = stabilityScore,
        engineTag = "test",
        includeInEdit = includeInEdit,
        voiceNote = voiceNote,
        subtitleDraft = subtitleDraft,
        timelineOrder = timelineOrder,
        capturedAt = capturedAt
    )

    fun fact(
        id: Long,
        projectId: Long = 1L,
        label: String,
        valueText: String,
        verified: Boolean,
        conflictState: FactConflictState = FactConflictState.NONE
    ) = FactCheckEntity(
        id = id,
        projectId = projectId,
        category = "OTHER",
        label = label,
        valueText = valueText,
        verified = verified,
        conflictState = conflictState.name
    )

    fun subtitle(
        id: Long,
        projectId: Long = 1L,
        clipId: Long = 201L,
        startMs: Long = 0L,
        endMs: Long = 3_000L,
        textZh: String
    ) = SubtitleCueEntity(
        id = id,
        projectId = projectId,
        clipId = clipId,
        startMs = startMs,
        endMs = endMs,
        textZh = textZh
    )

    fun telemetry(
        id: Long,
        rawVideoBytes: Long,
        cloudPayloadBytes: Long,
        edgeLatencyMs: Long,
        projectId: Long = 1L,
        taskType: String = "TEST",
        timestampMs: Long = NOW - 10_000L + id
    ) = TelemetryRecordEntity(
        id = id,
        projectId = projectId,
        timestampMs = timestampMs,
        taskType = taskType,
        engineLabel = "test",
        rawVideoBytes = rawVideoBytes,
        cloudPayloadBytes = cloudPayloadBytes,
        edgeLatencyMs = edgeLatencyMs,
        cloudLatencyMs = 0L,
        toolStepsCount = 1,
        note = ""
    )

    private fun anonymousContext() = AnonymousContext(
        deviceModel = "test-device",
        androidVersion = "15",
        appVersionName = "0.11.0-test",
        hasApiKey = false,
        exportSuccessCount = 0,
        exportFailCount = 0,
        exportDurationP50Ms = 0L,
        exportDurationP95Ms = 0L,
        liveDirectorCallCount = 0,
        telemetryRecordCount = 0
    )

    fun feedbackSnapshot(satisfactions: List<Int> = listOf(5, 4), comparisons: Int = 1): FeedbackPanelSnapshot {
        val feedbacks = satisfactions.mapIndexed { index, score ->
            TrialFeedback(
                id = index + 1L,
                createdAtMs = NOW - 50_000L + index,
                input = TrialFeedbackInput(overallSatisfaction = score),
                context = anonymousContext()
            )
        }
        val comparisonRecords = (0 until comparisons).map { index ->
            ComparisonRecord(
                id = 100L + index,
                createdAtMs = NOW - 40_000L,
                scene = "西湖",
                cueLens = ComparisonArm(materialCount = 3, wasteCount = 0, totalMinutes = 20, finished = true, score = 5),
                baseline = ComparisonArm(materialCount = 5, wasteCount = 2, totalMinutes = 35, finished = false, score = 3)
            )
        }
        return FeedbackPanelSnapshot(feedbacks = feedbacks, comparisons = comparisonRecords)
    }

    /** 完整样本：1 个已覆盖槽位 + 1 个画质偏低槽位 + 1 个缺失槽位；4 条事实（2 已核对 / 2 待处理 / 1 待裁决冲突）。 */
    fun fullInput(
        project: ProjectEntity? = project(),
        slots: List<ShotSlotEntity> = listOf(
            slot(101L, order = 0, title = "湖边全景开场", shotType = ShotType.WIDE, isCompleted = true),
            slot(102L, order = 1, title = "咖啡特写", shotType = ShotType.CLOSE_UP),
            slot(103L, order = 2, title = "现场口述感受", shotType = ShotType.TALKING)
        ),
        clips: List<ClipEntity> = listOf(
            clip(
                201L,
                slotId = 101L,
                shotType = ShotType.WIDE,
                durationMs = 5_000L,
                timelineOrder = 0,
                voiceNote = "傍晚的西湖边，风把一天的疲惫都吹散了",
                capturedAt = NOW - 9_000L
            ),
            clip(
                202L,
                slotId = 102L,
                shotType = ShotType.CLOSE_UP,
                sharpnessScore = 20,
                exposureScore = 20,
                stabilityScore = 20,
                durationMs = 4_000L,
                timelineOrder = 1,
                capturedAt = NOW - 8_000L
            )
        ),
        facts: List<FactCheckEntity> = listOf(
            fact(301L, label = "价格", valueText = "18元", verified = true),
            fact(302L, label = "店名", valueText = "楼外楼", verified = false),
            fact(303L, label = "人数", valueText = "3人", verified = false, conflictState = FactConflictState.PENDING),
            fact(304L, label = "时间", valueText = "傍晚", verified = true, conflictState = FactConflictState.ADOPTED_VOICE)
        ),
        subtitles: List<SubtitleCueEntity> = listOf(
            subtitle(401L, startMs = 2_000L, textZh = "第二句较晚的字幕"),
            subtitle(402L, startMs = 500L, textZh = "傍晚的西湖边，风很轻")
        ),
        chapters: List<StoryChapter> = listOf(
            StoryChapter(id = "c1", title = "湖边开场与第一印象", startMs = 0L, endMs = 18_000L),
            StoryChapter(id = "c2", title = "咖啡店里的慢时光", startMs = 18_000L, endMs = 41_000L)
        ),
        chaptersStale: Boolean = false,
        allProjects: List<ProjectEntity> = listOf(
            project(),
            project(id = 2L, title = "校园日记", lastExportPath = null, updatedAt = NOW - 5_000L),
            project(id = 3L, title = "古镇探店", lastExportPath = "/storage/emulated/0/Movies/CueLens/guzhen.mp4", updatedAt = NOW - 9_000L)
        ),
        telemetry: List<TelemetryRecordEntity> = listOf(
            telemetry(1L, rawVideoBytes = 1_000L, cloudPayloadBytes = 100L, edgeLatencyMs = 120L),
            telemetry(2L, rawVideoBytes = 1_000L, cloudPayloadBytes = 0L, edgeLatencyMs = 80L),
            telemetry(3L, rawVideoBytes = 0L, cloudPayloadBytes = 0L, edgeLatencyMs = 40L, taskType = "MEDIA3_EXPORT")
        ),
        feedback: FeedbackPanelSnapshot = feedbackSnapshot(),
        appThemeMode: ThemeMode = ThemeMode.SYSTEM,
        hasApiKey: Boolean = false
    ) = WidgetSnapshotInput(
        project = project,
        slots = slots,
        clips = clips,
        facts = facts,
        subtitles = subtitles,
        chapters = chapters,
        chaptersStale = chaptersStale,
        chapterSourceLabel = "端侧规则（离线）",
        timelineDurationMs = 9_000L,
        allProjects = allProjects,
        telemetry = telemetry,
        feedback = feedback,
        appThemeMode = appThemeMode,
        hasApiKey = hasApiKey,
        nowMs = NOW
    )

    fun fullSnapshot(): WidgetHomeSnapshot = WidgetSnapshotFactory.build(fullInput())

    fun emptySnapshot(): WidgetHomeSnapshot = WidgetHomeSnapshot.empty(NOW)
}
