package com.cuelens.app.widget

import com.cuelens.app.cloud.TelemetryCsvExporter
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.feedback.FeedbackPanelSnapshot
import com.cuelens.app.model.FeedbackCalibrationStore
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.model.ThemeMode

/**
 * 构建小组件快照所需的全部输入（由 MainViewModel 从真实 Room / StateFlow 映射，不含 Android 依赖）。
 */
data class WidgetSnapshotInput(
    val project: ProjectEntity?,
    val slots: List<ShotSlotEntity> = emptyList(),
    val clips: List<ClipEntity> = emptyList(),
    val facts: List<FactCheckEntity> = emptyList(),
    val subtitles: List<SubtitleCueEntity> = emptyList(),
    val chapters: List<StoryChapter> = emptyList(),
    val chaptersStale: Boolean = false,
    val chapterSourceLabel: String = "",
    val timelineDurationMs: Long = 0L,
    val allProjects: List<ProjectEntity> = emptyList(),
    val telemetry: List<TelemetryRecordEntity> = emptyList(),
    val feedback: FeedbackPanelSnapshot = FeedbackPanelSnapshot(),
    val appThemeMode: ThemeMode = ThemeMode.SYSTEM,
    val hasApiKey: Boolean = false,
    val calibration: FeedbackCalibrationStore = FeedbackCalibrationStore(),
    val nowMs: Long = System.currentTimeMillis(),
    /** 任务卡 02：用户确认的目标关联 / 用途确认 / 已移除候选（与首页、相机、收工检查同一份统一引擎结果）。 */
    val targets: List<com.cuelens.app.model.ConfirmedTarget> = emptyList(),
    val purposes: List<com.cuelens.app.model.ConfirmedPurpose> = emptyList(),
    val dismissed: List<com.cuelens.app.model.DismissedCandidate> = emptyList()
)

/**
 * 小组件快照工厂：所有内容均来自真实数据与既有端侧规则（复用 PostShootGapReportBuilder / FactConflictEngine /
 * TelemetryCsvExporter 口径），不调用云端、不编造数据；空工程输出明确的空状态而非假数据。
 */
object WidgetSnapshotFactory {

    const val MAX_GAPS = 6
    const val MAX_CHAPTERS = 4

    fun build(input: WidgetSnapshotInput): WidgetHomeSnapshot {
        val project = input.project
        val now = input.nowMs

        val gapReport = project?.let { p ->
            PostShootGapReportBuilder.build(
                projectId = p.id,
                projectTitle = p.title,
                slots = input.slots,
                clips = input.clips,
                calibration = input.calibration,
                isDemoData = p.isDemoData,
                targets = input.targets,
                purposes = input.purposes,
                dismissed = input.dismissed
            )
        }
        val actionableItems = gapReport?.items?.filter { it.status != SlotGapStatus.COVERED }.orEmpty()
        val gaps = actionableItems.take(MAX_GAPS).map { item ->
            WidgetGapItem(
                slotId = item.slotId,
                title = item.title,
                shotTypeLabel = item.shotType.label,
                statusKey = item.status.name,
                statusLabel = if (item.status == SlotGapStatus.LOW_QUALITY) "画质偏低" else "缺失"
            )
        }

        val factStates = input.facts.associate { fact ->
            fact.id to FactConflictState.fromNameSafe(fact.conflictState)
        }
        val factsVerified = input.facts.count { fact ->
            FactConflictEngine.isEffectivelyVerified(fact.verified, factStates[fact.id] ?: FactConflictState.NONE)
        }
        val factsNeedsReview = input.facts.count { fact ->
            FactConflictEngine.needsReview(fact.verified, factStates[fact.id] ?: FactConflictState.NONE)
        }
        val factsPendingConflict = input.facts.count { fact ->
            factStates[fact.id] == FactConflictState.PENDING
        }

        val chapters = input.chapters
            .filter { it.title.isNotBlank() }
            .sortedBy { it.startMs }
            .take(MAX_CHAPTERS)
            .map { WidgetChapterItem(title = it.title.trim(), startMs = it.startMs.coerceAtLeast(0L), endMs = it.endMs.coerceAtLeast(0L)) }

        val highlight = WidgetHighlightSelector.select(
            clips = input.clips,
            subtitles = input.subtitles,
            facts = input.facts,
            factStates = factStates
        )

        val exportedProjects = input.allProjects.filter { !it.lastExportPath.isNullOrBlank() }
        val recentExportProject = project?.takeIf { !it.lastExportPath.isNullOrBlank() }
            ?: exportedProjects.maxByOrNull { it.updatedAt }
        val recentExportFileName = recentExportProject?.let { WidgetTextFormatter.fileNameOnly(it.lastExportPath) }

        // 与遥测仪表盘 / TelemetryCsvExporter.computeEvaluationSummary 保持同一口径：
        // 带宽节省按全部遥测记录的总字节计算（无记录时为 null，不伪造 99.9%）；P50 取排序后下标 size/2。
        val bandwidthSavedPercent: Float? = if (input.telemetry.isEmpty()) {
            null
        } else {
            val totalRaw = input.telemetry.sumOf { it.rawVideoBytes.coerceAtLeast(0L) }
            val totalCloud = input.telemetry.sumOf { it.cloudPayloadBytes.coerceAtLeast(0L) }
            TelemetryCsvExporter.computeBandwidthSavedPercent(totalRaw, totalCloud)
        }
        val edgeLatencies = input.telemetry.map { it.edgeLatencyMs.coerceAtLeast(0L) }.sorted()
        val p50EdgeMs = if (edgeLatencies.isEmpty()) 0L else edgeLatencies[edgeLatencies.size / 2]

        val feedback = input.feedback
        val avgSatisfaction = if (feedback.feedbacks.isEmpty()) {
            null
        } else {
            feedback.feedbacks.map { it.input.overallSatisfaction.toFloat() }.average().toFloat()
        }

        return WidgetHomeSnapshot(
            updatedAtMs = now,
            projectId = project?.id,
            projectTitle = project?.title?.trim().orEmpty().ifBlank { WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE },
            isDemoData = project?.isDemoData == true,
            clipCount = input.clips.size,
            includedClipCount = input.clips.count { it.includeInEdit },
            timelineDurationMs = input.timelineDurationMs.coerceAtLeast(0L),
            coveredSlots = gapReport?.coveredSlots ?: 0,
            totalSlots = gapReport?.totalSlots ?: 0,
            completionPercent = gapReport?.completionPercent ?: 0,
            missingSlotCount = actionableItems.count { it.status == SlotGapStatus.MISSING },
            lowQualitySlotCount = actionableItems.count { it.status == SlotGapStatus.LOW_QUALITY },
            gaps = gaps,
            factsTotal = input.facts.size,
            factsVerified = factsVerified,
            factsNeedsReview = factsNeedsReview,
            factsPendingConflict = factsPendingConflict,
            chapters = chapters,
            chaptersStale = input.chaptersStale && chapters.isNotEmpty(),
            chapterSourceLabel = if (chapters.isNotEmpty()) input.chapterSourceLabel.trim() else "",
            highlight = highlight,
            recentExportProjectTitle = recentExportProject?.title?.trim()?.ifBlank { null },
            recentExportFileName = recentExportFileName,
            recentExportAtMs = recentExportProject?.updatedAt ?: 0L,
            projectCount = input.allProjects.size,
            exportedProjectCount = exportedProjects.size,
            telemetryCount = input.telemetry.size,
            telemetryP50EdgeMs = p50EdgeMs,
            telemetryBandwidthSavedPercent = bandwidthSavedPercent,
            feedbackCount = feedback.feedbacks.size,
            comparisonCount = feedback.comparisons.size,
            avgSatisfaction = avgSatisfaction,
            appThemeMode = input.appThemeMode.name,
            hasApiKey = input.hasApiKey
        )
    }
}

/**
 * 金句 / 摘录选择器：只从真实字幕、口述场记、字幕草稿与已核对事实中选取，不由模型生成或改写；
 * 优先级：字幕（按时间线）→ 口述场记 → 字幕草稿 → 已核对事实。过短（<4 字）跳过，过长截断到 48 字。
 */
object WidgetHighlightSelector {

    const val MAX_LENGTH = 48
    const val MIN_LENGTH = 4
    const val MIN_FACT_LENGTH = 2

    fun select(
        clips: List<ClipEntity>,
        subtitles: List<SubtitleCueEntity>,
        facts: List<FactCheckEntity>,
        factStates: Map<Long, FactConflictState> = emptyMap()
    ): WidgetHighlight? {
        subtitles
            .sortedWith(compareBy<SubtitleCueEntity> { it.startMs }.thenBy { it.id })
            .forEach { cue ->
                candidate(cue.textZh, "字幕")?.let { return it }
            }

        val orderedClips = clips.filter { it.includeInEdit }
            .sortedWith(compareBy<ClipEntity> { it.timelineOrder }.thenBy { it.capturedAt }.thenBy { it.id })
        orderedClips.forEach { clip ->
            candidate(clip.voiceNote, "口述场记")?.let { return it }
        }
        orderedClips.forEach { clip ->
            candidate(clip.subtitleDraft, "字幕草稿")?.let { return it }
        }
        facts.forEach { fact ->
            val state = factStates[fact.id] ?: FactConflictState.fromNameSafe(fact.conflictState)
            if (FactConflictEngine.isEffectivelyVerified(fact.verified, state)) {
                val label = fact.label.trim()
                val value = fact.valueText.trim()
                val text = if (label.isNotEmpty() && value.isNotEmpty()) "$label：$value" else label.ifEmpty { value }
                // 已核对事实允许更短的值（如「18元」「3人」），但仍过滤空串与单字噪声。
                candidate(text, "已核对事实", minLength = MIN_FACT_LENGTH)?.let { return it }
            }
        }
        return null
    }

    private fun candidate(raw: String?, sourceLabel: String, minLength: Int = MIN_LENGTH): WidgetHighlight? {
        val normalized = raw?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (normalized.length < minLength) return null
        return WidgetHighlight(
            text = WidgetTextFormatter.truncate(normalized, MAX_LENGTH),
            sourceLabel = sourceLabel
        )
    }
}
