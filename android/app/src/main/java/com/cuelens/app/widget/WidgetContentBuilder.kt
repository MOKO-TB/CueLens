package com.cuelens.app.widget

/** 语义色调（与 CueStatus 对应，渲染层映射到 WidgetPalette 的具体颜色）。 */
enum class WidgetTone { NEUTRAL, INFO, SUCCESS, WARNING, DANGER }

/** 指标小卡：遥测 / 快速概览 / 大号布局复用。 */
data class WidgetMetric(
    val caption: String,
    val value: String,
    val tone: WidgetTone = WidgetTone.NEUTRAL
)

data class QuickWidgetContent(
    val title: String,
    val badge: String,
    val badgeTone: WidgetTone,
    val subtitle: String,
    val metrics: List<WidgetMetric>,
    val tip: String
)

data class ProgressWidgetContent(
    val title: String,
    val badge: String,
    val badgeTone: WidgetTone,
    val percent: Int,
    val percentLabel: String,
    val summary: String,
    val nextLine: String,
    val gapLines: List<String>,
    val hasGaps: Boolean,
    val primaryLabel: String,
    val primaryAction: WidgetAction,
    val secondaryLabel: String,
    val secondaryAction: WidgetAction
)

data class ChecklistWidgetContent(
    val title: String,
    /** 2×2 紧凑布局专用短标题（与短角标配合，避免窄卡片里标题被截断）。 */
    val compactTitle: String,
    val badge: String,
    val badgeTone: WidgetTone,
    /** 2×2 紧凑布局专用短角标：避免「补拍 + 事实」组合角标在窄卡片里挤压标题。 */
    val compactBadge: String,
    val showGaps: Boolean,
    val showFacts: Boolean,
    val gapLine: String,
    val topGapLine: String,
    val factsLine: String,
    val conflictLine: String,
    val gapCount: Int,
    val factsNeedsReview: Int,
    val gapCountLabel: String,
    val factsCountLabel: String,
    val gapBreakdownLine: String,
    val topGapShortLine: String,
    val factsBreakdownLine: String,
    val conflictShortLine: String,
    val primaryLabel: String,
    val primaryAction: WidgetAction,
    val secondaryLabel: String,
    val secondaryAction: WidgetAction
)

data class StoryWidgetContent(
    val title: String,
    val badge: String,
    val badgeTone: WidgetTone,
    val quote: String,
    val quoteSource: String,
    val chapterHeadline: String,
    val chapterMeta: String,
    val chapterLines: List<String>,
    val sourceLine: String,
    val recentExportMeta: String,
    val recentExportLine: String,
    val primaryLabel: String,
    val primaryAction: WidgetAction,
    val secondaryLabel: String,
    val secondaryAction: WidgetAction
)

data class InsightsWidgetContent(
    val title: String,
    val badge: String,
    val badgeTone: WidgetTone,
    val metrics: List<WidgetMetric>,
    val footnote: String,
    val primaryLabel: String,
    val primaryAction: WidgetAction,
    val secondaryLabel: String,
    val secondaryAction: WidgetAction
)

/**
 * 纯 Kotlin 的小组件文案与动作生成器：RemoteViews 渲染层只负责把这里的结果放进布局，
 * 所有空状态 / 演示工程提示 / 截断逻辑都可在 JVM 单测中直接断言。
 */
object WidgetContentBuilder {

    fun quick(home: WidgetHomeSnapshot): QuickWidgetContent {
        val hasProject = home.hasProject
        val title = home.projectTitle.ifBlank { WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE }
        val badge = when {
            !hasProject -> "随时开拍"
            home.totalSlots > 0 -> "分镜 ${home.coveredSlots}/${home.totalSlots}"
            else -> "自由记录"
        }
        val badgeTone = when {
            !hasProject -> WidgetTone.INFO
            home.totalSlots > 0 && home.coveredSlots >= home.totalSlots -> WidgetTone.SUCCESS
            home.totalSlots > 0 -> WidgetTone.INFO
            else -> WidgetTone.INFO
        }
        val subtitle = if (!hasProject) {
            "点击一键直达专业拍摄、AI 剪辑或语义相册"
        } else {
            buildString {
                if (home.isDemoData) append("演示工程 · ")
                append("已录 ${home.clipCount} 段")
                if (home.totalSlots > 0) append(" · 分镜 ${home.coveredSlots}/${home.totalSlots}")
                if (home.timelineDurationMs > 0) append(" · 成片 ${WidgetTextFormatter.formatDuration(home.timelineDurationMs)}")
                append(" · 本地隐私保护")
            }
        }
        val metrics = listOf(
            WidgetMetric("片段", "${home.clipCount} 段", if (home.clipCount > 0) WidgetTone.INFO else WidgetTone.NEUTRAL),
            WidgetMetric(
                caption = "待补拍",
                value = if (hasProject) "${home.actionableGapCount} 项" else "—",
                tone = when {
                    !hasProject -> WidgetTone.NEUTRAL
                    home.actionableGapCount > 0 -> WidgetTone.WARNING
                    else -> WidgetTone.SUCCESS
                }
            ),
            WidgetMetric(
                caption = "事实核对",
                value = if (home.factsTotal > 0) "${home.factsVerified}/${home.factsTotal}" else "—",
                tone = when {
                    home.factsPendingConflict > 0 -> WidgetTone.WARNING
                    home.factsTotal > 0 && home.factsNeedsReview == 0 -> WidgetTone.SUCCESS
                    home.factsTotal > 0 -> WidgetTone.INFO
                    else -> WidgetTone.NEUTRAL
                }
            )
        )
        val tip = when {
            !hasProject -> "打开应用创建拍摄意图后，这里会同步进度与待办"
            home.factsPendingConflict > 0 -> "有 ${home.factsPendingConflict} 项事实冲突待裁决"
            home.actionableGapCount > 0 -> {
                val first = home.gaps.firstOrNull()
                if (first != null) "下一镜：${first.title}（${first.shotTypeLabel} · ${first.statusLabel}）"
                else "还有 ${home.actionableGapCount} 项待补拍"
            }
            home.totalSlots > 0 && home.coveredSlots >= home.totalSlots -> "分镜骨架已齐备，可进入剪辑台"
            home.factsTotal > 0 && home.factsNeedsReview > 0 -> "还有 ${home.factsNeedsReview} 项事实待核对"
            else -> "已录 ${home.clipCount} 段素材，随时可以开始编排"
        }
        return QuickWidgetContent(title, badge, badgeTone, subtitle, metrics, tip)
    }

    fun progress(home: WidgetHomeSnapshot): ProgressWidgetContent {
        val hasProject = home.hasProject
        val firstGap = home.gaps.firstOrNull()
        val title = home.projectTitle.ifBlank { WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE }
        val badge = when {
            !hasProject -> "待创建"
            home.totalSlots > 0 -> "${home.coveredSlots}/${home.totalSlots} 镜"
            else -> "自由记录"
        }
        val badgeTone = when {
            !hasProject -> WidgetTone.INFO
            home.totalSlots > 0 && home.coveredSlots >= home.totalSlots -> WidgetTone.SUCCESS
            home.actionableGapCount > 0 -> WidgetTone.WARNING
            else -> WidgetTone.INFO
        }
        val percent = if (hasProject) home.completionPercent.coerceIn(0, 100) else 0
        val percentLabel = if (hasProject && home.totalSlots > 0) "$percent%" else "—"
        val summary = when {
            !hasProject -> "打开应用创建拍摄意图，自动统计分镜进度"
            home.totalSlots == 0 -> (if (home.isDemoData) "演示工程 · " else "") + "已录 ${home.clipCount} 段 · 尚未生成分镜槽位"
            else -> buildString {
                if (home.isDemoData) append("演示工程 · ")
                append("已录 ${home.clipCount} 段 · 覆盖 ${home.coveredSlots}/${home.totalSlots} 个槽位")
                if (home.timelineDurationMs > 0) append(" · 成片 ${WidgetTextFormatter.formatDuration(home.timelineDurationMs)}")
            }
        }
        val nextLine = when {
            !hasProject -> "创建工程后即可开始记录镜头"
            home.totalSlots == 0 -> "可在项目页生成镜头槽位，自动拆解下一镜"
            firstGap != null -> "下一镜：${firstGap.title}（${firstGap.shotTypeLabel} · ${firstGap.statusLabel}）"
            else -> "核心镜头已齐备，可进入剪辑台"
        }
        val gapLines = when {
            !hasProject -> listOf("暂无待补拍项")
            home.totalSlots == 0 -> listOf("尚未生成镜头槽位")
            home.gaps.isEmpty() -> listOf("全部槽位已覆盖，暂无待补拍")
            else -> home.gaps.take(3).mapIndexed { index, gap ->
                "${index + 1}. ${gap.title} · ${gap.shotTypeLabel} · ${gap.statusLabel}"
            }
        }
        val (primaryAction, primaryLabel) = when {
            firstGap != null -> WidgetAction.camera(firstGap.slotId) to "补拍下一镜"
            hasProject -> WidgetAction(WidgetDestination.CAMERA) to "继续拍摄"
            else -> WidgetAction(WidgetDestination.CAMERA_PRO) to "开始拍摄"
        }
        val (secondaryAction, secondaryLabel) = if (hasProject) {
            WidgetAction(WidgetDestination.GAP_REPORT) to "缺口报告"
        } else {
            WidgetAction(WidgetDestination.PROJECTS) to "打开项目"
        }
        return ProgressWidgetContent(
            title = title,
            badge = badge,
            badgeTone = badgeTone,
            percent = percent,
            percentLabel = percentLabel,
            summary = summary,
            nextLine = nextLine,
            gapLines = gapLines,
            hasGaps = firstGap != null,
            primaryLabel = primaryLabel,
            primaryAction = primaryAction,
            secondaryLabel = secondaryLabel,
            secondaryAction = secondaryAction
        )
    }

    fun checklist(home: WidgetHomeSnapshot, focus: WidgetChecklistFocus = WidgetChecklistFocus.ALL): ChecklistWidgetContent {
        val hasProject = home.hasProject
        val firstGap = home.gaps.firstOrNull()
        val showGaps = focus != WidgetChecklistFocus.FACTS_ONLY
        val showFacts = focus != WidgetChecklistFocus.GAPS_ONLY
        val gapCount = home.actionableGapCount

        val gapLine = when {
            !hasProject -> "打开应用创建拍摄意图与事实清单"
            home.totalSlots == 0 -> "尚未生成分镜槽位"
            gapCount == 0 -> "镜头槽位已全部覆盖"
            home.missingSlotCount > 0 && home.lowQualitySlotCount > 0 ->
                "待补拍 $gapCount 项：缺失 ${home.missingSlotCount} · 画质偏低 ${home.lowQualitySlotCount}"
            home.missingSlotCount > 0 -> "待补拍 ${home.missingSlotCount} 项：镜头缺失"
            else -> "待补拍 ${home.lowQualitySlotCount} 项：画质偏低，建议重拍"
        }
        val topGapLine = when {
            !showGaps -> ""
            !hasProject -> "创建工程后自动汇总待补拍清单"
            home.gaps.isEmpty() -> if (home.totalSlots == 0) "尚未生成分镜槽位" else "全部槽位已覆盖"
            else -> "下一项：${firstGap!!.title}（${firstGap.shotTypeLabel} · ${firstGap.statusLabel}）"
        }
        val factsLine = when {
            !hasProject -> "打开应用创建工程后可核对事实"
            home.factsTotal == 0 -> "暂无事实项：完成一次编排后自动抽取"
            else -> buildString {
                append("已核对 ${home.factsVerified}/${home.factsTotal}")
                if (home.factsNeedsReview > 0) append(" · 待核对 ${home.factsNeedsReview}")
                if (home.factsPendingConflict > 0) append(" · 冲突待裁决 ${home.factsPendingConflict}")
            }
        }
        val conflictLine = when {
            !showFacts -> ""
            home.factsPendingConflict > 0 -> "有 ${home.factsPendingConflict} 项口述与画面冲突待裁决"
            home.factsTotal > 0 && home.factsNeedsReview == 0 -> "事实项均已核对，可放心导出"
            home.factsTotal > 0 -> "还有 ${home.factsNeedsReview} 项事实待核对（导出前处理更稳妥）"
            else -> "事实核对会随时间线编排自动出现"
        }
        val gapCountLabel = when {
            !hasProject || home.totalSlots == 0 -> "—"
            else -> "$gapCount"
        }
        val factsCountLabel = if (hasProject && home.factsTotal > 0) "${home.factsVerified}/${home.factsTotal}" else "—"
        val gapBreakdownLine = when {
            !hasProject -> "创建工程后汇总待补拍"
            home.totalSlots == 0 -> "尚未生成分镜槽位"
            gapCount == 0 -> "全部槽位已覆盖"
            home.missingSlotCount > 0 && home.lowQualitySlotCount > 0 ->
                "缺失 ${home.missingSlotCount} · 画质偏低 ${home.lowQualitySlotCount}"
            home.missingSlotCount > 0 -> "缺失 ${home.missingSlotCount} 项"
            else -> "画质偏低 ${home.lowQualitySlotCount} 项"
        }
        val topGapShortLine = when {
            !showGaps -> ""
            firstGap != null -> "下一项 ${firstGap.title}（${firstGap.shotTypeLabel}）"
            !hasProject -> "创建工程后自动汇总"
            home.totalSlots == 0 -> "尚未生成分镜槽位"
            else -> "暂无待补拍项"
        }
        val factsBreakdownLine = when {
            !hasProject -> "创建工程后可核对事实"
            home.factsTotal == 0 -> "暂无事实项"
            home.factsPendingConflict > 0 && home.factsNeedsReview > 0 ->
                "待核对 ${home.factsNeedsReview} · 待裁决 ${home.factsPendingConflict}"
            home.factsPendingConflict > 0 -> "冲突待裁决 ${home.factsPendingConflict}"
            home.factsNeedsReview > 0 -> "待核对 ${home.factsNeedsReview} 项"
            else -> "全部已核对，可导出"
        }
        val conflictShortLine = when {
            !showFacts -> ""
            home.factsPendingConflict > 0 -> "有 ${home.factsPendingConflict} 项口述/画面冲突"
            home.factsTotal > 0 && home.factsNeedsReview == 0 -> "事实项均已核对"
            home.factsTotal > 0 -> "还有 ${home.factsNeedsReview} 项待核对"
            else -> "编排后自动抽取事实"
        }
        val badge = when (focus) {
            WidgetChecklistFocus.GAPS_ONLY -> when {
                !hasProject || home.totalSlots == 0 -> "待生成"
                gapCount == 0 -> "无待补拍"
                else -> "$gapCount 项待补拍"
            }
            WidgetChecklistFocus.FACTS_ONLY -> when {
                !hasProject || home.factsTotal == 0 -> "暂无事实"
                home.factsNeedsReview == 0 -> "核对完成"
                else -> "${home.factsNeedsReview} 项待核对"
            }
            WidgetChecklistFocus.ALL -> when {
                !hasProject -> "待办清单"
                // 全部就绪：槽位已全覆盖且存在事实项并全部核对；无事实项时只展示「暂无待办」。
                gapCount == 0 && home.factsNeedsReview == 0 && home.factsPendingConflict == 0 && home.factsTotal > 0 -> "全部就绪"
                gapCount == 0 && home.factsNeedsReview == 0 && home.factsPendingConflict == 0 && home.totalSlots > 0 -> "暂无待办"
                gapCount > 0 && (home.factsNeedsReview > 0 || home.factsPendingConflict > 0) ->
                    "$gapCount 补拍 · ${maxOf(home.factsNeedsReview, home.factsPendingConflict)} 核对"
                gapCount > 0 -> "$gapCount 项待补拍"
                home.factsNeedsReview > 0 || home.factsPendingConflict > 0 -> "${home.factsNeedsReview} 项待核对"
                else -> "待生成"
            }
        }
        val compactBadge = when (focus) {
            WidgetChecklistFocus.ALL -> {
                val pending = gapCount + home.factsNeedsReview
                when {
                    !hasProject -> "待办清单"
                    home.totalSlots == 0 && home.factsTotal == 0 -> "待生成"
                    pending > 0 -> "$pending 项待办"
                    home.factsTotal > 0 -> "全部就绪"
                    else -> "暂无待办"
                }
            }
            else -> badge
        }
        val badgeTone = when {
            !hasProject -> WidgetTone.INFO
            focus == WidgetChecklistFocus.GAPS_ONLY -> when {
                gapCount > 0 -> WidgetTone.WARNING
                home.totalSlots > 0 -> WidgetTone.SUCCESS
                else -> WidgetTone.INFO
            }
            focus == WidgetChecklistFocus.FACTS_ONLY -> when {
                home.factsPendingConflict > 0 || home.factsNeedsReview > 0 -> WidgetTone.WARNING
                home.factsTotal > 0 -> WidgetTone.SUCCESS
                else -> WidgetTone.INFO
            }
            else -> when {
                home.factsPendingConflict > 0 || home.actionableGapCount > 0 || home.factsNeedsReview > 0 -> WidgetTone.WARNING
                home.totalSlots > 0 || home.factsTotal > 0 -> WidgetTone.SUCCESS
                else -> WidgetTone.INFO
            }
        }
        val (primaryAction, primaryLabel) = when (focus) {
            WidgetChecklistFocus.FACTS_ONLY -> WidgetAction(WidgetDestination.EDIT) to "核对事实"
            WidgetChecklistFocus.GAPS_ONLY -> when {
                firstGap != null -> WidgetAction.camera(firstGap.slotId) to "补拍下一镜"
                hasProject -> WidgetAction(WidgetDestination.CAMERA) to "去取景"
                else -> WidgetAction(WidgetDestination.CAMERA_PRO) to "开始拍摄"
            }
            WidgetChecklistFocus.ALL -> when {
                firstGap != null -> WidgetAction.camera(firstGap.slotId) to "补拍下一镜"
                hasProject && (home.factsTotal > 0 || home.factsNeedsReview > 0) ->
                    WidgetAction(WidgetDestination.EDIT) to "核对事实"
                hasProject -> WidgetAction(WidgetDestination.CAMERA) to "继续拍摄"
                else -> WidgetAction(WidgetDestination.CAMERA_PRO) to "开始拍摄"
            }
        }
        val (secondaryAction, secondaryLabel) = when {
            !hasProject -> WidgetAction(WidgetDestination.PROJECTS) to "打开项目"
            focus == WidgetChecklistFocus.ALL && firstGap != null -> WidgetAction(WidgetDestination.EDIT) to "核对事实"
            else -> WidgetAction(WidgetDestination.GAP_REPORT) to "缺口报告"
        }
        return ChecklistWidgetContent(
            title = "待补拍 · 事实核对",
            compactTitle = "待补拍 · 事实",
            badge = badge,
            badgeTone = badgeTone,
            compactBadge = compactBadge,
            showGaps = showGaps,
            showFacts = showFacts,
            gapLine = gapLine,
            topGapLine = topGapLine,
            factsLine = factsLine,
            conflictLine = conflictLine,
            gapCount = gapCount,
            factsNeedsReview = maxOf(home.factsNeedsReview, home.factsPendingConflict),
            gapCountLabel = gapCountLabel,
            factsCountLabel = factsCountLabel,
            gapBreakdownLine = gapBreakdownLine,
            topGapShortLine = topGapShortLine,
            factsBreakdownLine = factsBreakdownLine,
            conflictShortLine = conflictShortLine,
            primaryLabel = primaryLabel,
            primaryAction = primaryAction,
            secondaryLabel = secondaryLabel,
            secondaryAction = secondaryAction
        )
    }

    fun story(home: WidgetHomeSnapshot): StoryWidgetContent {
        val hasProject = home.hasProject
        val chapters = home.chapters
        val badge = when {
            !hasProject -> "待创建"
            home.chaptersStale -> "建议重生成"
            chapters.isEmpty() -> "待生成章节"
            else -> "${chapters.size} 章"
        }
        val badgeTone = when {
            !hasProject -> WidgetTone.INFO
            home.chaptersStale -> WidgetTone.WARNING
            chapters.isEmpty() -> WidgetTone.INFO
            else -> WidgetTone.SUCCESS
        }
        val quote = home.highlight?.text ?: when {
            !hasProject -> "打开应用，记录第一段口述或字幕"
            else -> "添加口述、字幕或核对事实后，自动摘录到这里"
        }
        val quoteSource = home.highlight?.let { "摘录 · ${it.sourceLabel}" } ?: "金句摘录"
        val chapterHeadline = when {
            !hasProject -> "尚未创建工程"
            chapters.isEmpty() -> "尚未生成自动章节"
            else -> chapters.first().title
        }
        val chapterMeta = when {
            chapters.isNotEmpty() -> {
                val first = chapters.first()
                "${WidgetTextFormatter.formatClock(first.startMs)}–${WidgetTextFormatter.formatClock(first.endMs)} · 共 ${chapters.size} 章"
            }
            hasProject -> "在剪辑台点击「自动章节」即可离线切分 3–6 章"
            else -> "创建工程后可生成 3–6 章"
        }
        val chapterLines = if (chapters.isEmpty()) {
            listOf(if (hasProject) "尚未生成章节" else "暂无章节")
        } else {
            chapters.take(3).map { chapter ->
                "${chapter.title}  ${WidgetTextFormatter.formatClock(chapter.startMs)}–${WidgetTextFormatter.formatClock(chapter.endMs)}"
            }
        }
        val sourceLine = when {
            !hasProject -> "章节与摘录仅取真实数据，离线生成"
            home.chaptersStale && chapters.isNotEmpty() -> "时间线已变化，建议重新生成章节"
            chapters.isEmpty() -> "端侧规则可离线切分章节，不编造内容"
            home.chapterSourceLabel.isNotBlank() && home.chapterSourceLabel != "无章节" ->
                "章节来源：${home.chapterSourceLabel}"
            else -> "章节来源以剪辑台标注为准"
        }
        val recentExportLine = if (home.recentExportFileName != null) {
            "${home.recentExportProjectTitle ?: "当前工程"} · ${home.recentExportFileName}"
        } else {
            "尚未导出成片，导出后在此显示"
        }
        val recentExportMeta = if (home.recentExportFileName != null) {
            val now = home.updatedAtMs.coerceAtLeast(home.recentExportAtMs)
            "最近成片 · ${WidgetTextFormatter.formatRelativeTime(home.recentExportAtMs, now)}"
        } else {
            "最近成片"
        }
        val (primaryAction, primaryLabel) = if (!hasProject) {
            WidgetAction(WidgetDestination.PROJECTS) to "打开项目"
        } else {
            WidgetAction(WidgetDestination.EDIT) to if (chapters.isEmpty()) "去生成章节" else "查看章节"
        }
        val (secondaryAction, secondaryLabel) = if (hasProject && home.recentExportFileName != null) {
            WidgetAction(WidgetDestination.CREATION_RECEIPT) to "成片回执"
        } else {
            WidgetAction(WidgetDestination.ALBUM) to "素材相册"
        }
        return StoryWidgetContent(
            title = "章节金句",
            badge = badge,
            badgeTone = badgeTone,
            quote = quote,
            quoteSource = quoteSource,
            chapterHeadline = chapterHeadline,
            chapterMeta = chapterMeta,
            chapterLines = chapterLines,
            sourceLine = sourceLine,
            recentExportMeta = recentExportMeta,
            recentExportLine = recentExportLine,
            primaryLabel = primaryLabel,
            primaryAction = primaryAction,
            secondaryLabel = secondaryLabel,
            secondaryAction = secondaryAction
        )
    }

    fun insights(home: WidgetHomeSnapshot): InsightsWidgetContent {
        val hasSamples = home.telemetryCount > 0 || home.feedbackCount > 0
        val badge = when {
            !hasSamples -> "暂无样本"
            home.feedbackCount == 0 -> "仅遥测"
            else -> "本机摘要"
        }
        val badgeTone = when {
            home.feedbackCount > 0 -> WidgetTone.SUCCESS
            home.telemetryCount > 0 -> WidgetTone.INFO
            else -> WidgetTone.INFO
        }
        val bandwidthValue = home.telemetryBandwidthSavedPercent?.let { WidgetTextFormatter.formatPercent(it) } ?: "—"
        // 与遥测仪表盘一致：有遥测记录时显示 P50（即使为 0 ms），没有样本时才显示「—」。
        val p50Value = if (home.telemetryCount > 0) WidgetTextFormatter.formatLatency(home.telemetryP50EdgeMs) else "—"
        val metrics = listOf(
            WidgetMetric("遥测记录", "${home.telemetryCount} 条", if (home.telemetryCount > 0) WidgetTone.INFO else WidgetTone.NEUTRAL),
            WidgetMetric(
                "带宽节省",
                bandwidthValue,
                if (home.telemetryBandwidthSavedPercent != null) WidgetTone.SUCCESS else WidgetTone.NEUTRAL
            ),
            WidgetMetric("时延 P50", p50Value, if (home.telemetryCount > 0) WidgetTone.INFO else WidgetTone.NEUTRAL),
            WidgetMetric("评测样本", "${home.feedbackCount} 条", if (home.feedbackCount > 0) WidgetTone.SUCCESS else WidgetTone.NEUTRAL)
        )
        val footnote = if (!hasSamples) {
            "暂无遥测与评测样本；导出成片或提交反馈后在此汇总（仅本机）"
        } else {
            "满意度均分 ${WidgetTextFormatter.formatSatisfaction(home.avgSatisfaction)} · 对照记录 ${home.comparisonCount} 条 · 仅本机统计"
        }
        return InsightsWidgetContent(
            title = "遥测评测",
            badge = badge,
            badgeTone = badgeTone,
            metrics = metrics,
            footnote = footnote,
            primaryLabel = "遥测面板",
            primaryAction = WidgetAction(WidgetDestination.TELEMETRY),
            secondaryLabel = "评测面板",
            secondaryAction = WidgetAction(WidgetDestination.FEEDBACK)
        )
    }
}
