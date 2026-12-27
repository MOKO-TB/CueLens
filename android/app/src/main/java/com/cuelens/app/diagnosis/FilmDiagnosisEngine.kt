package com.cuelens.app.diagnosis

import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.DirectorNoteCategory
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.prepublish.PrePublishAction
import com.cuelens.app.prepublish.PrePublishCheckEngine
import com.cuelens.app.prepublish.PrePublishCheckItem
import com.cuelens.app.prepublish.PrePublishStatus
import com.cuelens.app.qa.PrePublishQaEngine
import com.cuelens.app.qa.PrePublishQaItem
import com.cuelens.app.qa.QaStatus
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement
import java.io.File

/**
 * R13 ·「成片诊断」汇总引擎（纯 Kotlin，无 Android 依赖，可 JVM 单测）。
 *
 * 复用而非改写既有检测引擎：
 * - 发布前规则总检：[PrePublishCheckEngine.evaluate]（事实 / 跨片段 / AI 声明 / 脱敏 / 字幕 / 时间轴 / 换画面 / 版权 / 回执 / 平台 / 原意）；
 * - 导出前规则质检：[PrePublishQaEngine.evaluate]（废帧 / 音量 / 事实 / 敏感扫描 / 竖屏裁切 / AI 披露）；
 * - 原意检查：[com.cuelens.app.meaning.MeaningCheckReport]（逐句高风险 / 中风险 / 低风险 / 仅提示）；
 * - 导演笔记：[StoryArcReport.notes]（叙事结构启发式建议）；
 * - 素材文件存在性：[MediaFileCheck]（由调用方只读探测后传入）；
 * - 敏感扫描记录：直接读取片段 `sensitiveScanJson`（与导出前质检同一判定：空白 = 未扫描）；
 * - 云端建议：[CloudAdviceState]（未运行就如实放入「未检查」，不与规则检测混写）。
 *
 * 同一问题（同一规范 key）来自多个来源时合并为一条 [DiagnosisItem]，[DiagnosisItem.evidence] 保留全部原始依据；
 * 主展示取最严重组里最具体的来源（阻断 > 未检查 > 建议；同组按 primaryRank / 插入顺序）。
 */
object FilmDiagnosisEngine {

    // 规范 key（稳定 ID）：同一问题无论来自哪个检测都落到同一 key。
    const val KEY_FACTS = "facts"
    const val KEY_CROSS_CLIP = "cross_clip"
    const val KEY_AI_DISCLOSURE = "ai_disclosure"
    const val KEY_SENSITIVE_SCAN = "sensitive_scan"
    const val KEY_SENSITIVE_SWITCH = "sensitive_switch"
    const val KEY_PASSERBY_BLUR = "passerby_blur"
    const val KEY_DEMO = "demo"
    const val KEY_SUBTITLE_TIMELINE = "subtitle_timeline"
    const val KEY_TIMELINE_EMPTY = "timeline_empty"
    const val KEY_TIMELINE_ANOMALY = "timeline_anomaly"
    const val KEY_SHORT_CLIP = "short_clip"
    const val KEY_AUDIO_LEVEL = "audio_level"
    const val KEY_FRAMING_CROP = "framing_crop"
    const val KEY_PICTURE_REPLACEMENT = "picture_replacement"
    const val KEY_RIGHTS = "rights"
    const val KEY_RECEIPT = "receipt"
    const val KEY_PLATFORM = "platform"
    const val KEY_REDACTION_OTHER = "redaction_other"
    const val KEY_MEANING = "meaning"
    const val KEY_MEDIA_CHECK = "media_check"
    const val KEY_DIRECTOR_NOTES = "director_notes"
    const val KEY_CLOUD_ADVICE = "cloud_advice"

    fun mediaMissingKey(clipId: Long): String = "media_missing:$clipId"
    fun meaningFindingKey(findingId: String): String = "meaning:$findingId"
    fun directorNoteKey(noteId: String): String = "director:$noteId"

    fun build(input: FilmDiagnosisInput): FilmDiagnosisReport {
        val project = input.project
        val included = input.clips.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val windows = buildWindows(included)
        val windowByClipId = windows.associateBy { it.clip.id }
        val totalMs = windows.lastOrNull()?.globalEndMs ?: 0L

        val raw = mutableListOf<RawIssue>()
        val preReport = PrePublishCheckEngine.evaluate(
            input.toPrePublishCheckInput(input.platform, input.generatedAtMs)
        )
        val qaReport = PrePublishQaEngine.evaluate(
            project = project,
            clips = input.clips,
            facts = input.facts,
            sensitiveRedactionEnabled = input.sensitiveRedactionEnabled,
            aiDisclosureEnabled = input.aiDisclosureEnabled,
            reframeModeName = input.reframeModeName
        )

        collectPrePublishIssues(input, preReport.items, windowByClipId, raw)
        collectQaIssues(qaReport.items, windowByClipId, raw)
        collectSensitiveScanIssues(input, included, windowByClipId, raw)
        collectMediaFileIssues(input, windowByClipId, raw)
        collectMeaningIssues(input, preReport.items, windowByClipId, raw)
        collectDirectorNotes(input.storyArcReport, windowByClipId, raw)
        collectCloudAdvice(input.cloudAdvice, raw)

        val items = raw.groupBy { it.key }
            .map { (key, group) -> merge(key, group, project?.id) }
            .sortedWith(
                compareBy<DiagnosisItem> { groupOrder(it.group) }
                    .thenBy { it.timelineStartMs ?: Long.MAX_VALUE }
                    .thenBy { it.id }
            )

        return FilmDiagnosisReport(
            projectId = project?.id,
            projectTitle = project?.title?.trim().orEmpty().ifEmpty { "未命名随拍" },
            generatedAtMs = input.generatedAtMs,
            items = items,
            totalDurationMs = totalMs,
            includedClipCount = included.size
        )
    }

    /** 只读探测素材源文件：存在、是文件且长度 > 0（与导出器 LocalTimelineExporter 的判定一致）。 */
    fun isReadableMediaFile(path: String): Boolean {
        if (path.isBlank()) return false
        val file = File(path)
        return file.exists() && file.isFile && file.length() > 0L
    }

    // ---------------------------------------------------------------------
    // 内部数据结构
    // ---------------------------------------------------------------------

    private data class ClipWindow(
        val clip: ClipEntity,
        val number: Int,
        val globalStartMs: Long,
        val globalEndMs: Long
    )

    private data class RawIssue(
        val key: String,
        val group: DiagnosisGroup,
        val source: DiagnosisSource,
        val sourceItemId: String,
        val originalStatus: String,
        val title: String,
        val reason: String,
        val details: List<String>,
        val clipId: Long?,
        val clipNumber: Int?,
        val timelineStartMs: Long?,
        val timelineEndMs: Long?,
        val sourceStartMs: Long?,
        val sourceEndMs: Long?,
        val locationReliable: Boolean,
        val locationNote: String,
        val action: DiagnosisAction?,
        val riskLabel: String?,
        val primaryRank: Int
    )

    private fun buildWindows(included: List<ClipEntity>): List<ClipWindow> {
        var cursor = 0L
        return included.mapIndexed { index, clip ->
            val duration = VersionCompareLogic.clipPlayDurationMs(clip).coerceAtLeast(0L)
            val window = ClipWindow(
                clip = clip,
                number = index + 1,
                globalStartMs = cursor,
                globalEndMs = cursor + duration
            )
            cursor += duration
            window
        }
    }

    private fun sourceStartMs(clip: ClipEntity): Long = clip.trimStartMs.coerceAtLeast(0L)
    private fun sourceEndMs(clip: ClipEntity): Long =
        if (clip.trimEndMs > clip.trimStartMs) clip.trimEndMs else clip.durationMs

    private fun rawIssue(
        key: String,
        group: DiagnosisGroup,
        source: DiagnosisSource,
        sourceItemId: String,
        originalStatus: String,
        title: String,
        reason: String,
        details: List<String> = emptyList(),
        window: ClipWindow? = null,
        clipId: Long? = window?.clip?.id,
        clipNumber: Int? = window?.number,
        timelineStartMs: Long? = window?.globalStartMs,
        timelineEndMs: Long? = window?.globalEndMs,
        sourceStartMs: Long? = window?.clip?.let { sourceStartMs(it) },
        sourceEndMs: Long? = window?.clip?.let { sourceEndMs(it) },
        locationReliable: Boolean = window != null,
        locationNote: String = "",
        action: DiagnosisAction? = null,
        riskLabel: String? = null,
        primaryRank: Int = 0
    ): RawIssue = RawIssue(
        key = key,
        group = group,
        source = source,
        sourceItemId = sourceItemId,
        originalStatus = originalStatus,
        title = title,
        reason = reason,
        details = details.filter { it.isNotBlank() },
        clipId = clipId,
        clipNumber = clipNumber,
        timelineStartMs = timelineStartMs,
        timelineEndMs = timelineEndMs,
        sourceStartMs = sourceStartMs,
        sourceEndMs = sourceEndMs,
        locationReliable = locationReliable,
        locationNote = locationNote,
        action = action,
        riskLabel = riskLabel,
        primaryRank = primaryRank
    )

    private fun groupOrder(group: DiagnosisGroup): Int = when (group) {
        DiagnosisGroup.BLOCKING -> 0
        DiagnosisGroup.UNCHECKED -> 1
        DiagnosisGroup.ADVISORY -> 2
    }

    private fun merge(key: String, raws: List<RawIssue>, projectId: Long?): DiagnosisItem {
        val ordered = raws.sortedWith(
            compareBy<RawIssue> { groupOrder(it.group) }
                .thenBy { it.primaryRank }
        )
        val primary = ordered.first()
        val evidence = ordered.map {
            DiagnosisEvidence(
                source = it.source,
                sourceItemId = it.sourceItemId,
                originalStatus = it.originalStatus,
                summary = it.reason,
                detailLines = it.details
            )
        }
        // 定位信息：优先主来源；主来源没有片段时，从其它来源里取第一个有片段的定位。
        val located = if (primary.clipId != null) primary else ordered.firstOrNull { it.clipId != null }
        val clipId = located?.clipId
        val reliable = primary.locationReliable ||
            (located != null && located.clipId != primary.clipId && located.locationReliable)
        val note = when {
            primary.clipId != null -> primary.locationNote
            located != null && located.locationReliable -> located.locationNote
            primary.locationNote.isNotBlank() -> primary.locationNote
            else -> "涉及整条时间线或多段素材，无法定位到单一片段；已打开对应面板。"
        }
        // 动作：主来源优先；主来源没有动作时取其它来源第一个非空动作，并尽量补上片段定位。
        val rawAction = ordered.firstOrNull { it.action != null && it.action.kind != DiagnosisActionKind.NONE }?.action
        val action = rawAction?.let { a ->
            val canAttachClip = a.kind == DiagnosisActionKind.LOCATE_CLIP ||
                a.kind == DiagnosisActionKind.LOCATE_ORIGINAL_SENTENCE ||
                a.kind == DiagnosisActionKind.OPEN_TIMELINE ||
                a.kind == DiagnosisActionKind.OPEN_SUBTITLE ||
                a.kind == DiagnosisActionKind.OPEN_REDACTION
            if (a.clipId == null && clipId != null && canAttachClip) {
                a.copy(clipId = clipId, timelineGlobalMs = a.timelineGlobalMs ?: located?.timelineStartMs)
            } else {
                a
            }
        }
        return DiagnosisItem(
            id = key,
            projectId = projectId,
            group = primary.group,
            title = primary.title,
            reason = primary.reason,
            evidence = evidence,
            action = action,
            clipId = clipId,
            clipNumber = located?.clipNumber,
            timelineStartMs = located?.timelineStartMs ?: primary.timelineStartMs,
            timelineEndMs = located?.timelineEndMs ?: primary.timelineEndMs,
            sourceStartMs = located?.sourceStartMs ?: primary.sourceStartMs,
            sourceEndMs = located?.sourceEndMs ?: primary.sourceEndMs,
            locationReliable = reliable,
            locationNote = note,
            riskLabel = primary.riskLabel
        )
    }

    // ---------------------------------------------------------------------
    // 1) 发布前规则总检 → 规范问题
    // ---------------------------------------------------------------------

    private fun collectPrePublishIssues(
        input: FilmDiagnosisInput,
        items: List<PrePublishCheckItem>,
        windowByClipId: Map<Long, ClipWindow>,
        out: MutableList<RawIssue>
    ) {
        items.forEach { item ->
            if (item.status == PrePublishStatus.PASS) return@forEach
            val window = windowByClipId[item.actionClipId]
            val statusLabel = item.status.label
            when (item.id) {
                PrePublishCheckEngine.RULE_FACTS -> out += rawIssue(
                    key = KEY_FACTS,
                    group = if (item.status == PrePublishStatus.FAIL) DiagnosisGroup.BLOCKING else DiagnosisGroup.ADVISORY,
                    source = DiagnosisSource.PREPUBLISH_RULE,
                    sourceItemId = item.id,
                    originalStatus = statusLabel,
                    title = item.title,
                    reason = item.reason,
                    details = item.details,
                    window = window,
                    locationReliable = window != null,
                    locationNote = if (window != null) "定位到冲突 / 待核对事实的来源片段。" else "未关联到具体片段，无法定位；已打开核对导出页签。",
                    action = DiagnosisAction(
                        kind = DiagnosisActionKind.OPEN_FACT_PANEL,
                        label = "去核对事实",
                        clipId = item.actionClipId,
                        timelineGlobalMs = window?.globalStartMs
                    )
                )
                PrePublishCheckEngine.RULE_CROSS_CLIP -> out += rawIssue(
                    key = KEY_CROSS_CLIP,
                    group = DiagnosisGroup.ADVISORY,
                    source = DiagnosisSource.PREPUBLISH_RULE,
                    sourceItemId = item.id,
                    originalStatus = statusLabel,
                    title = item.title,
                    reason = item.reason,
                    details = item.details,
                    locationReliable = false,
                    locationNote = "跨片段问题需要对照双方原文，无法定位到单一片段；已打开事实账本。",
                    action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_FACT_LEDGER, label = "打开事实账本")
                )
                PrePublishCheckEngine.RULE_AI -> {
                    // 如实区分：AI 声明关闭不符合公开发布策略（发布前总检判定「不通过」），但导出链路不会因此拦截；
                    // 因此归入「建议」并保留原判定依据，不夸大为阻断导出。
                    val policyFail = item.status == PrePublishStatus.FAIL
                    out += rawIssue(
                        key = KEY_AI_DISCLOSURE,
                        group = DiagnosisGroup.ADVISORY,
                        source = DiagnosisSource.PREPUBLISH_RULE,
                        sourceItemId = item.id,
                        originalStatus = statusLabel,
                        title = if (policyFail) "AI 辅助声明未开启（公开发布策略）" else item.title,
                        reason = if (policyFail) {
                            "公开发布策略要求开启 AI 辅助声明，当前声明开关关闭且成片含 AI 改编内容；导出本身不会被拦截，但建议开启后再发布（发布前规则总检原判定：不通过）。"
                        } else {
                            item.reason
                        },
                        details = item.details,
                        locationReliable = false,
                        locationNote = "涉及全片 AI 声明设置，无法定位到单一片段；已打开 AI 声明 / 决策说明面板。",
                        action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_AI_DISCLOSURE, label = "去 AI 声明设置")
                    )
                }
                PrePublishCheckEngine.RULE_REDACTION -> collectRedactionDetails(item, window, out)
                PrePublishCheckEngine.RULE_DEMO -> out += rawIssue(
                    key = KEY_DEMO,
                    group = DiagnosisGroup.ADVISORY,
                    source = DiagnosisSource.PREPUBLISH_RULE,
                    sourceItemId = item.id,
                    originalStatus = statusLabel,
                    title = item.title,
                    reason = item.reason,
                    details = item.details,
                    locationReliable = false,
                    locationNote = "涉及全片分享范围设置，无法定位到单一片段；已打开核对导出页签。",
                    action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_PUBLISH_CONDITIONS, label = "查看发布条件")
                )
                PrePublishCheckEngine.RULE_SUBTITLE -> out += rawIssue(
                    key = KEY_SUBTITLE_TIMELINE,
                    group = DiagnosisGroup.ADVISORY,
                    source = DiagnosisSource.PREPUBLISH_RULE,
                    sourceItemId = item.id,
                    originalStatus = statusLabel,
                    title = item.title,
                    reason = item.reason,
                    details = item.details,
                    window = window,
                    locationReliable = window != null,
                    locationNote = if (window != null) "定位到字幕时间轴异常的首个片段，并打开该片段的字幕编辑。" else "未能确定异常字幕所属片段；已打开剪辑面板。",
                    action = if (window != null) DiagnosisAction(
                        kind = DiagnosisActionKind.OPEN_SUBTITLE,
                        label = "去字幕编辑",
                        clipId = item.actionClipId,
                        timelineGlobalMs = window.globalStartMs
                    ) else DiagnosisAction(kind = DiagnosisActionKind.OPEN_TIMELINE, label = "去时间轴")
                )
                PrePublishCheckEngine.RULE_TIMELINE -> {
                    val isEmpty = input.clips.none { it.includeInEdit }
                    out += if (isEmpty) {
                        rawIssue(
                            key = KEY_TIMELINE_EMPTY,
                            group = DiagnosisGroup.BLOCKING,
                            source = DiagnosisSource.PREPUBLISH_RULE,
                            sourceItemId = item.id,
                            originalStatus = statusLabel,
                            title = "时间轴为空，无法导出",
                            reason = item.reason,
                            details = item.details,
                            timelineStartMs = 0L,
                            timelineEndMs = 0L,
                            locationReliable = false,
                            locationNote = "整条时间线为空，没有可定位的片段；已打开时间线面板。",
                            action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_TIMELINE, label = "去时间轴")
                        )
                    } else {
                        rawIssue(
                            key = KEY_TIMELINE_ANOMALY,
                            group = DiagnosisGroup.ADVISORY,
                            source = DiagnosisSource.PREPUBLISH_RULE,
                            sourceItemId = item.id,
                            originalStatus = statusLabel,
                            title = item.title,
                            reason = item.reason,
                            details = item.details,
                            window = window,
                            locationReliable = window != null,
                            locationNote = if (window != null) "定位到首个入出点 / 变速异常片段。" else "未确定异常片段；已打开时间线面板。",
                            action = DiagnosisAction(
                                kind = DiagnosisActionKind.OPEN_TIMELINE,
                                label = "去时间轴",
                                clipId = item.actionClipId,
                                timelineGlobalMs = window?.globalStartMs
                            )
                        )
                    }
                }
                PrePublishCheckEngine.RULE_PICTURE_REPLACEMENT -> collectPictureReplacement(input, item, windowByClipId, out)
                PrePublishCheckEngine.RULE_RIGHTS -> {
                    val kind = when (item.action) {
                        PrePublishAction.BGM -> DiagnosisActionKind.OPEN_BGM
                        else -> DiagnosisActionKind.OPEN_RIGHTS_RECEIPT
                    }
                    out += rawIssue(
                        key = KEY_RIGHTS,
                        group = DiagnosisGroup.ADVISORY,
                        source = DiagnosisSource.PREPUBLISH_RULE,
                        sourceItemId = item.id,
                        originalStatus = statusLabel,
                        title = item.title,
                        reason = item.reason,
                        details = item.details,
                        locationReliable = false,
                        locationNote = if (kind == DiagnosisActionKind.OPEN_BGM) {
                            "涉及配乐版权确认，无法定位到单一片段；已打开调色配乐页签。"
                        } else {
                            "涉及素材来源 / 授权确认，无法定位到单一片段；已打开权益回执。"
                        },
                        action = DiagnosisAction(kind = kind, label = kind.label)
                    )
                }
                PrePublishCheckEngine.RULE_RECEIPT -> out += rawIssue(
                    key = KEY_RECEIPT,
                    group = DiagnosisGroup.ADVISORY,
                    source = DiagnosisSource.PREPUBLISH_RULE,
                    sourceItemId = item.id,
                    originalStatus = statusLabel,
                    title = item.title,
                    reason = item.reason,
                    details = item.details,
                    locationReliable = false,
                    locationNote = "涉及导出成片的回执记录，无法定位到单一片段；已打开创作回执。",
                    action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_CREATION_RECEIPT, label = "去创作回执")
                )
                PrePublishCheckEngine.RULE_PLATFORM -> out += rawIssue(
                    key = KEY_PLATFORM,
                    group = DiagnosisGroup.ADVISORY,
                    source = DiagnosisSource.PREPUBLISH_RULE,
                    sourceItemId = item.id,
                    originalStatus = statusLabel,
                    title = item.title,
                    reason = item.reason,
                    details = item.details,
                    locationReliable = false,
                    locationNote = "涉及全片画幅 / 时长 / 平台预设，无法定位到单一片段；已打开核对导出页签。",
                    action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_PUBLISH_CONDITIONS, label = "查看发布条件")
                )
                PrePublishCheckEngine.RULE_MEANING -> {
                    // 原意检查有逐条 finding 时，发布前总检的汇总项作为「原始依据」并入首条 finding；
                    // 仅在总检报异常却没有逐条 finding 的异常情况下单独成项。
                    val report = input.meaningReport
                    val hasFindings = input.meaningChecked && report != null && report.findings.isNotEmpty()
                    if (!hasFindings) {
                        out += rawIssue(
                            key = KEY_MEANING,
                            group = DiagnosisGroup.ADVISORY,
                            source = DiagnosisSource.PREPUBLISH_RULE,
                            sourceItemId = item.id,
                            originalStatus = statusLabel,
                            title = item.title,
                            reason = item.reason,
                            details = item.details,
                            locationReliable = false,
                            locationNote = "没有可定位到单句的原意提示；已打开原意检查面板。",
                            action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_MEANING, label = "打开原意检查"),
                            primaryRank = 9
                        )
                    }
                }
                else -> out += rawIssue(
                    key = item.id.ifBlank { "prepublish_${item.title.hashCode()}" },
                    group = if (item.status == PrePublishStatus.FAIL) DiagnosisGroup.BLOCKING else DiagnosisGroup.ADVISORY,
                    source = DiagnosisSource.PREPUBLISH_RULE,
                    sourceItemId = item.id,
                    originalStatus = statusLabel,
                    title = item.title,
                    reason = item.reason,
                    details = item.details,
                    window = window,
                    action = mapPrePublishAction(item, window)
                )
            }
        }
    }

    private fun collectRedactionDetails(item: PrePublishCheckItem, window: ClipWindow?, out: MutableList<RawIssue>) {
        var matched = false
        item.details.forEach { line ->
            when {
                line.contains("尚未扫描") -> {
                    matched = true
                    out += rawIssue(
                        key = KEY_SENSITIVE_SCAN,
                        group = DiagnosisGroup.UNCHECKED,
                        source = DiagnosisSource.PREPUBLISH_RULE,
                        sourceItemId = item.id,
                        originalStatus = "未运行（发布前总检提醒）",
                        title = "敏感信息尚未扫描",
                        reason = line,
                        details = item.details,
                        window = window,
                        locationReliable = window != null,
                        locationNote = if (window != null) "定位到首个启用片段，并可扫描全部启用素材。" else "未确定未扫描片段；请打开剪辑面板扫描素材。",
                        action = DiagnosisAction(
                            kind = DiagnosisActionKind.SCAN_MEDIA,
                            label = "扫描素材",
                            clipId = window?.clip?.id,
                            timelineGlobalMs = window?.globalStartMs
                        ),
                        primaryRank = 5
                    )
                }
                line.contains("总开关关闭") -> {
                    matched = true
                    out += rawIssue(
                        key = KEY_SENSITIVE_SWITCH,
                        group = DiagnosisGroup.ADVISORY,
                        source = DiagnosisSource.PREPUBLISH_RULE,
                        sourceItemId = item.id,
                        originalStatus = item.status.label,
                        title = "敏感信息脱敏总开关关闭",
                        reason = line,
                        details = item.details,
                        window = window,
                        locationReliable = false,
                        locationNote = "涉及全片脱敏总开关，无法定位到单一片段；已打开脱敏面板，请在敏感信息脱敏卡片中开启总开关。",
                        action = DiagnosisAction(
                            kind = DiagnosisActionKind.OPEN_REDACTION,
                            label = "去脱敏设置",
                            clipId = window?.clip?.id,
                            timelineGlobalMs = window?.globalStartMs
                        ),
                        primaryRank = 2
                    )
                }
                line.contains("要求路人脱敏") -> {
                    matched = true
                    out += rawIssue(
                        key = KEY_PASSERBY_BLUR,
                        group = DiagnosisGroup.ADVISORY,
                        source = DiagnosisSource.PREPUBLISH_RULE,
                        sourceItemId = item.id,
                        originalStatus = item.status.label,
                        title = "路人自动脱敏未开启",
                        reason = line,
                        details = item.details,
                        locationReliable = false,
                        locationNote = "涉及全片发布条件（分享范围 / 路人脱敏），无法定位到单一片段；已打开核对导出页签。",
                        action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_PUBLISH_CONDITIONS, label = "查看发布条件")
                    )
                }
            }
        }
        if (!matched) {
            out += rawIssue(
                key = KEY_REDACTION_OTHER,
                group = DiagnosisGroup.ADVISORY,
                source = DiagnosisSource.PREPUBLISH_RULE,
                sourceItemId = item.id,
                originalStatus = item.status.label,
                title = item.title,
                reason = item.reason,
                details = item.details,
                window = window,
                locationReliable = window != null,
                locationNote = if (window != null) "定位到首个启用片段并进入脱敏编辑。" else "未确定片段；已打开脱敏相关面板。",
                action = DiagnosisAction(
                    kind = DiagnosisActionKind.OPEN_REDACTION,
                    label = "去脱敏",
                    clipId = window?.clip?.id,
                    timelineGlobalMs = window?.globalStartMs
                )
            )
        }
    }

    private fun collectPictureReplacement(
        input: FilmDiagnosisInput,
        item: PrePublishCheckItem,
        windowByClipId: Map<Long, ClipWindow>,
        out: MutableList<RawIssue>
    ) {
        val list = input.pictureReplacements.filter { it.association.projectId == (input.project?.id ?: it.association.projectId) }
        val invalid = list.firstOrNull { it.status != ReplacementStatus.VALID }
        val redactionBlocked = list.firstOrNull { it.redactionVerified.not() }
        val mainNotIncluded = list.firstOrNull { r ->
            r.status == ReplacementStatus.VALID &&
                input.clips.none { it.id == r.mainClipId && it.includeInEdit }
        }
        val projectClipIds = input.clips.map { it.id }.toSet()
        val base = rawIssue(
            key = KEY_PICTURE_REPLACEMENT,
            group = if (item.status == PrePublishStatus.FAIL) DiagnosisGroup.BLOCKING else DiagnosisGroup.ADVISORY,
            source = DiagnosisSource.PREPUBLISH_RULE,
            sourceItemId = item.id,
            originalStatus = item.status.label,
            title = item.title,
            reason = item.reason,
            details = item.details,
            locationReliable = false
        )
        val issue: RawIssue = when {
            invalid != null -> {
                val window = windowByClipId[invalid.mainClipId]
                base.copy(
                    clipId = invalid.mainClipId.takeIf { it in projectClipIds } ?: window?.clip?.id,
                    clipNumber = window?.number,
                    timelineStartMs = window?.globalStartMs,
                    timelineEndMs = window?.globalEndMs,
                    sourceStartMs = window?.clip?.let { sourceStartMs(it) },
                    sourceEndMs = window?.clip?.let { sourceEndMs(it) },
                    locationReliable = window != null,
                    locationNote = if (window != null) {
                        "已定位到主片片段；点「重选画面」会先移除失效关联并重新打开试放页。"
                    } else {
                        "失效 / 冲突的换画面关联无法可靠定位到成片片段；已打开对应面板，请在换画面状态卡中重选或移除。"
                    },
                    action = DiagnosisAction(
                        kind = DiagnosisActionKind.RESELECT_PICTURE,
                        label = "重选画面",
                        clipId = invalid.mainClipId.takeIf { it in projectClipIds },
                        timelineGlobalMs = window?.globalStartMs,
                        associationId = invalid.associationId
                    )
                )
            }
            redactionBlocked != null -> {
                val supplementExists = redactionBlocked.supplementClipId in projectClipIds
                val window = windowByClipId[redactionBlocked.supplementClipId]
                base.copy(
                    clipId = redactionBlocked.supplementClipId.takeIf { supplementExists },
                    clipNumber = window?.number,
                    timelineStartMs = window?.globalStartMs,
                    timelineEndMs = window?.globalEndMs,
                    sourceStartMs = window?.clip?.let { sourceStartMs(it) },
                    sourceEndMs = window?.clip?.let { sourceEndMs(it) },
                    locationReliable = supplementExists,
                    locationNote = if (supplementExists) {
                        "已定位到补充画面片段并打开补充素材脱敏核对；请先完成补充素材的敏感扫描，或移除该换画面。"
                    } else {
                        "补充画面片段已不在工程中，无法定位；已打开对应面板，请在换画面状态卡移除或重选。"
                    },
                    action = DiagnosisAction(
                        kind = DiagnosisActionKind.OPEN_REDACTION,
                        label = "去脱敏补充素材",
                        clipId = redactionBlocked.supplementClipId.takeIf { supplementExists },
                        timelineGlobalMs = window?.globalStartMs
                    )
                )
            }
            mainNotIncluded != null -> {
                base.copy(
                    clipId = mainNotIncluded.mainClipId.takeIf { it in projectClipIds },
                    locationReliable = false,
                    locationNote = "主片当前未入剪，无法定位到成片位置；已打开剪辑面板，请启用主片或移除关联。",
                    action = DiagnosisAction(
                        kind = DiagnosisActionKind.OPEN_TIMELINE,
                        label = "去时间轴",
                        clipId = mainNotIncluded.mainClipId.takeIf { it in projectClipIds }
                    )
                )
            }
            else -> base.copy(
                locationNote = "换画面关联状态需在对应面板处理；已打开剪辑面板。",
                action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_TIMELINE, label = "去时间轴")
            )
        }
        out += issue
    }

    private fun mapPrePublishAction(item: PrePublishCheckItem, window: ClipWindow?): DiagnosisAction? {
        val kind = when (item.action) {
            PrePublishAction.FACT_CHECK -> DiagnosisActionKind.OPEN_FACT_PANEL
            PrePublishAction.AI_DISCLOSURE -> DiagnosisActionKind.OPEN_AI_DISCLOSURE
            PrePublishAction.REDACTION -> DiagnosisActionKind.OPEN_REDACTION
            PrePublishAction.SUBTITLE -> DiagnosisActionKind.OPEN_SUBTITLE
            PrePublishAction.TIMELINE -> DiagnosisActionKind.OPEN_TIMELINE
            PrePublishAction.BGM -> DiagnosisActionKind.OPEN_BGM
            PrePublishAction.MATERIAL -> DiagnosisActionKind.OPEN_RIGHTS_RECEIPT
            PrePublishAction.RECEIPT -> DiagnosisActionKind.OPEN_CREATION_RECEIPT
            PrePublishAction.ASPECT -> DiagnosisActionKind.OPEN_PUBLISH_CONDITIONS
            PrePublishAction.MEANING -> DiagnosisActionKind.OPEN_MEANING
            PrePublishAction.NONE -> return null
        }
        return DiagnosisAction(
            kind = kind,
            label = kind.label,
            clipId = item.actionClipId ?: window?.clip?.id,
            timelineGlobalMs = window?.globalStartMs
        )
    }

    // ---------------------------------------------------------------------
    // 2) 导出前规则质检 → 规范问题
    // ---------------------------------------------------------------------

    private fun collectQaIssues(
        items: List<PrePublishQaItem>,
        windowByClipId: Map<Long, ClipWindow>,
        out: MutableList<RawIssue>
    ) {
        items.forEach { item ->
            if (item.status == QaStatus.PASS) return@forEach
            val window = windowByClipId[item.targetClipId]
            val statusLabel = item.status.label
            when (item.id) {
                "short_or_empty" -> {
                    if (item.status == QaStatus.BLOCK) {
                        out += rawIssue(
                            key = KEY_TIMELINE_EMPTY,
                            group = DiagnosisGroup.BLOCKING,
                            source = DiagnosisSource.EXPORT_QA_RULE,
                            sourceItemId = item.id,
                            originalStatus = statusLabel,
                            title = "时间轴为空，无法导出",
                            reason = item.detail,
                            timelineStartMs = 0L,
                            timelineEndMs = 0L,
                            locationReliable = false,
                            locationNote = "整条时间线为空，没有可定位的片段；已打开时间线面板。",
                            action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_TIMELINE, label = "去时间轴")
                        )
                    } else {
                        out += rawIssue(
                            key = KEY_SHORT_CLIP,
                            group = DiagnosisGroup.ADVISORY,
                            source = DiagnosisSource.EXPORT_QA_RULE,
                            sourceItemId = item.id,
                            originalStatus = statusLabel,
                            title = "存在极短片段",
                            reason = item.detail,
                            window = window,
                            locationReliable = window != null,
                            locationNote = if (window != null) "定位到极短片段，可在时间线上裁剪 / 移除。" else "目标片段已不在当前时间线，无法定位；已打开时间线面板。",
                            action = if (window != null) DiagnosisAction(
                                kind = DiagnosisActionKind.LOCATE_CLIP,
                                label = "定位片段",
                                clipId = window.clip.id,
                                timelineGlobalMs = window.globalStartMs
                            ) else DiagnosisAction(kind = DiagnosisActionKind.OPEN_TIMELINE, label = "去时间轴")
                        )
                    }
                }
                "audio_level" -> {
                    if (item.targetClipId == null && item.detail.contains("尚无入剪片段")) {
                        // 时间线为空时由「时间轴为空」阻断项统一说明，不再重复给出无法执行的音量建议。
                        return@forEach
                    }
                    if (window != null) {
                        out += rawIssue(
                            key = KEY_AUDIO_LEVEL,
                            group = DiagnosisGroup.ADVISORY,
                            source = DiagnosisSource.EXPORT_QA_RULE,
                            sourceItemId = item.id,
                            originalStatus = statusLabel,
                            title = "音量与爆音风险",
                            reason = item.detail,
                            window = window,
                            locationReliable = true,
                            locationNote = "定位到音量增益过高的片段。",
                            action = DiagnosisAction(
                                kind = DiagnosisActionKind.LOCATE_CLIP,
                                label = "定位片段",
                                clipId = window.clip.id,
                                timelineGlobalMs = window.globalStartMs
                            )
                        )
                    } else {
                        out += rawIssue(
                            key = KEY_AUDIO_LEVEL,
                            group = DiagnosisGroup.ADVISORY,
                            source = DiagnosisSource.EXPORT_QA_RULE,
                            sourceItemId = item.id,
                            originalStatus = statusLabel,
                            title = "平均音量偏低",
                            reason = item.detail,
                            locationReliable = false,
                            locationNote = "平均音量偏低涉及多段片段，无法定位到单一片段；已打开调色配乐页签。",
                            action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_BGM, label = "查看音量与配乐")
                        )
                    }
                }
                "fact_conflict" -> {
                    out += rawIssue(
                        key = KEY_FACTS,
                        group = if (item.status == QaStatus.BLOCK) DiagnosisGroup.BLOCKING else DiagnosisGroup.ADVISORY,
                        source = DiagnosisSource.EXPORT_QA_RULE,
                        sourceItemId = item.id,
                        originalStatus = statusLabel,
                        title = item.title,
                        reason = item.detail,
                        window = window,
                        locationReliable = window != null,
                        locationNote = if (window != null) "定位到冲突事实的来源片段。" else "未关联到具体片段，无法定位；已打开核对导出页签。",
                        action = DiagnosisAction(
                            kind = DiagnosisActionKind.OPEN_FACT_PANEL,
                            label = "去核对事实",
                            clipId = item.targetClipId,
                            timelineGlobalMs = window?.globalStartMs
                        ),
                        primaryRank = 1
                    )
                }
                "sensitive_scan" -> {
                    if (item.detail.contains("未执行启发式敏感扫描")) {
                        out += rawIssue(
                            key = KEY_SENSITIVE_SCAN,
                            group = DiagnosisGroup.UNCHECKED,
                            source = DiagnosisSource.EXPORT_QA_RULE,
                            sourceItemId = item.id,
                            originalStatus = "未运行（导出前质检提示）",
                            title = "敏感信息尚未扫描",
                            reason = item.detail,
                            window = window,
                            locationReliable = window != null,
                            locationNote = if (window != null) "定位到首个未扫描片段，并可扫描全部启用素材。" else "未确定未扫描片段；已打开剪辑面板扫描素材。",
                            action = DiagnosisAction(
                                kind = DiagnosisActionKind.SCAN_MEDIA,
                                label = "扫描素材",
                                clipId = window?.clip?.id,
                                timelineGlobalMs = window?.globalStartMs
                            ),
                            primaryRank = 3
                        )
                    } else if (item.detail.contains("开关当前已关闭")) {
                        out += rawIssue(
                            key = KEY_SENSITIVE_SWITCH,
                            group = DiagnosisGroup.ADVISORY,
                            source = DiagnosisSource.EXPORT_QA_RULE,
                            sourceItemId = item.id,
                            originalStatus = statusLabel,
                            title = "敏感信息脱敏总开关关闭",
                            reason = item.detail,
                            locationReliable = false,
                            locationNote = "涉及全片脱敏总开关，无法定位到单一片段；已打开脱敏面板，请在敏感信息脱敏卡片中开启总开关。",
                            action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_REDACTION, label = "去脱敏设置"),
                            primaryRank = 3
                        )
                    } else {
                        out += rawIssue(
                            key = KEY_REDACTION_OTHER,
                            group = DiagnosisGroup.ADVISORY,
                            source = DiagnosisSource.EXPORT_QA_RULE,
                            sourceItemId = item.id,
                            originalStatus = statusLabel,
                            title = item.title,
                            reason = item.detail,
                            locationReliable = false,
                            locationNote = "涉及脱敏设置；已打开脱敏相关面板。",
                            action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_REDACTION, label = "去脱敏")
                        )
                    }
                }
                "framing_crop" -> {
                    val wideWindow = windowByClipId.values.firstOrNull { it.clip.shotType.equals("WIDE", ignoreCase = true) }
                    out += rawIssue(
                        key = KEY_FRAMING_CROP,
                        group = DiagnosisGroup.ADVISORY,
                        source = DiagnosisSource.EXPORT_QA_RULE,
                        sourceItemId = item.id,
                        originalStatus = statusLabel,
                        title = item.title,
                        reason = item.detail,
                        window = wideWindow,
                        locationReliable = wideWindow != null,
                        locationNote = if (wideWindow != null) {
                            "已定位到首个远景片段；构图策略在剪辑面板的智能构图卡片中调整。"
                        } else {
                            "构图策略涉及全片，无法定位到单一片段；已打开剪辑面板的智能构图卡片。"
                        },
                        action = DiagnosisAction(
                            kind = DiagnosisActionKind.OPEN_TIMELINE,
                            label = "去调整构图",
                            clipId = wideWindow?.clip?.id,
                            timelineGlobalMs = wideWindow?.globalStartMs
                        )
                    )
                }
                "ai_disclosure" -> {
                    out += rawIssue(
                        key = KEY_AI_DISCLOSURE,
                        group = DiagnosisGroup.ADVISORY,
                        source = DiagnosisSource.EXPORT_QA_RULE,
                        sourceItemId = item.id,
                        originalStatus = statusLabel,
                        title = "AI 辅助透明披露",
                        reason = item.detail,
                        locationReliable = false,
                        locationNote = "涉及全片 AI 声明设置，无法定位到单一片段；已打开 AI 声明 / 决策说明面板。",
                        action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_AI_DISCLOSURE, label = "去 AI 声明设置"),
                        primaryRank = 1
                    )
                }
                else -> out += rawIssue(
                    key = "qa_${item.id}",
                    group = if (item.status == QaStatus.BLOCK) DiagnosisGroup.BLOCKING else DiagnosisGroup.ADVISORY,
                    source = DiagnosisSource.EXPORT_QA_RULE,
                    sourceItemId = item.id,
                    originalStatus = statusLabel,
                    title = item.title,
                    reason = item.detail,
                    window = window,
                    action = if (window != null) DiagnosisAction(
                        kind = DiagnosisActionKind.LOCATE_CLIP,
                        label = "定位片段",
                        clipId = window.clip.id,
                        timelineGlobalMs = window.globalStartMs
                    ) else null
                )
            }
        }
    }

    // ---------------------------------------------------------------------
    // 3) 敏感扫描记录（直接读取片段扫描字段；空白 = 未扫描，不算通过）
    // ---------------------------------------------------------------------

    private fun collectSensitiveScanIssues(
        input: FilmDiagnosisInput,
        included: List<ClipEntity>,
        windowByClipId: Map<Long, ClipWindow>,
        out: MutableList<RawIssue>
    ) {
        val scannable = included.filter { it.mediaSourceType != "ROUTE_INTERSTITIAL" }
        val unscanned = scannable.filter { it.sensitiveScanJson.isBlank() }
        if (unscanned.isEmpty()) return
        val firstWindow = windowByClipId[unscanned.first().id]
        val names = unscanned.take(3).joinToString("、") { clip ->
            val number = windowByClipId[clip.id]?.number ?: clip.id
            "片段 #$number"
        } + if (unscanned.size > 3) " 等" else ""
        val switchOff = !input.sensitiveRedactionEnabled
        val reason = if (switchOff) {
            "敏感信息脱敏总开关已关闭，${unscanned.size} 段启用素材未执行端侧敏感信息扫描（$names）；未扫描不等于通过。请先开启总开关，再扫描素材。"
        } else {
            "${unscanned.size} 段启用素材尚未执行端侧敏感信息扫描（车牌 / 门牌 / 证件 / 屏幕通知）：$names；未扫描不等于通过，扫描完成前不要当作已检查。"
        }
        out += rawIssue(
            key = KEY_SENSITIVE_SCAN,
            group = DiagnosisGroup.UNCHECKED,
            source = DiagnosisSource.SENSITIVE_SCAN_RULE,
            sourceItemId = "sensitive_scan",
            originalStatus = if (switchOff) "未运行（总开关关闭）" else "未运行",
            title = "敏感信息尚未扫描",
            reason = reason,
            details = unscanned.map { clip ->
                val number = windowByClipId[clip.id]?.number ?: clip.id
                "片段 #$number（${clip.filePath.substringAfterLast('/').substringAfterLast('\\').ifBlank { "未命名素材" }}）未扫描"
            },
            window = firstWindow,
            locationReliable = firstWindow != null,
            locationNote = if (firstWindow == null) {
                "未确定未扫描片段；已打开剪辑面板。"
            } else if (switchOff) {
                "定位到首个未扫描片段；敏感信息脱敏总开关已关闭，已打开对应面板，请先开启总开关。"
            } else {
                "定位到首个未扫描片段，可一键扫描全部启用素材（仅端侧像素启发式，不上传）。"
            },
            action = if (switchOff) {
                DiagnosisAction(
                    kind = DiagnosisActionKind.OPEN_REDACTION,
                    label = "去开启脱敏",
                    clipId = firstWindow?.clip?.id,
                    timelineGlobalMs = firstWindow?.globalStartMs
                )
            } else {
                DiagnosisAction(
                    kind = DiagnosisActionKind.SCAN_MEDIA,
                    label = "扫描素材",
                    clipId = firstWindow?.clip?.id,
                    timelineGlobalMs = firstWindow?.globalStartMs
                )
            },
            primaryRank = 0
        )
    }

    // ---------------------------------------------------------------------
    // 4) 素材文件存在性（缺文件 → 阻断；未检查 → 未检查）
    // ---------------------------------------------------------------------

    private fun collectMediaFileIssues(
        input: FilmDiagnosisInput,
        windowByClipId: Map<Long, ClipWindow>,
        out: MutableList<RawIssue>
    ) {
        val check = input.mediaFileCheck
        if (!check.checked) {
            out += rawIssue(
                key = KEY_MEDIA_CHECK,
                group = DiagnosisGroup.UNCHECKED,
                source = DiagnosisSource.MEDIA_FILE_RULE,
                sourceItemId = "media_check",
                originalStatus = "未运行",
                title = "素材文件未检查",
                reason = "尚未检查启用片段的源文件是否存在 / 可读；未检查不等于通过。",
                locationReliable = false,
                locationNote = "未运行文件检查，无法定位缺失片段；已打开时间线面板。",
                action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_TIMELINE, label = "去时间轴")
            )
            return
        }
        val included = input.clips.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val missing = included.filter { it.id in check.missingClipIds }
        missing.forEach { clip ->
            val window = windowByClipId[clip.id]
            val name = clip.filePath.substringAfterLast('/').substringAfterLast('\\')
            val reason = if (clip.filePath.isBlank()) {
                "片段 #${window?.number ?: clip.id} 未记录源文件路径，导出会在合成前失败；请重选 / 补拍素材或移除该片段。"
            } else {
                "片段 #${window?.number ?: clip.id} 的源文件「$name」缺失或为空，导出会在合成前失败；请恢复素材文件，或移除 / 替换该片段。"
            }
            out += rawIssue(
                key = mediaMissingKey(clip.id),
                group = DiagnosisGroup.BLOCKING,
                source = DiagnosisSource.MEDIA_FILE_RULE,
                sourceItemId = "media_missing",
                originalStatus = "阻断",
                title = "素材文件缺失或为空",
                reason = reason,
                details = listOf("检查口径：文件存在、是文件且长度 > 0（与导出器一致）；仅检查启用片段。"),
                window = window,
                locationReliable = window != null,
                locationNote = if (window != null) "定位到缺失源文件的片段；需恢复文件或替换 / 移除片段后才能导出。" else "目标片段已不在当前时间线，无法定位。",
                action = if (window != null) DiagnosisAction(
                    kind = DiagnosisActionKind.LOCATE_CLIP,
                    label = "定位片段",
                    clipId = clip.id,
                    timelineGlobalMs = window.globalStartMs
                ) else DiagnosisAction(kind = DiagnosisActionKind.OPEN_TIMELINE, label = "去时间轴")
            )
        }
    }

    // ---------------------------------------------------------------------
    // 5) 原意检查（逐条 finding；未运行 → 未检查）
    // ---------------------------------------------------------------------

    private fun collectMeaningIssues(
        input: FilmDiagnosisInput,
        preItems: List<PrePublishCheckItem>,
        windowByClipId: Map<Long, ClipWindow>,
        out: MutableList<RawIssue>
    ) {
        val report = input.meaningReport
        if (!input.meaningChecked || report == null) {
            out += rawIssue(
                key = KEY_MEANING,
                group = DiagnosisGroup.UNCHECKED,
                source = DiagnosisSource.MEANING_RULE,
                sourceItemId = "meaning",
                originalStatus = "未运行",
                title = "原意检查尚未运行",
                reason = "尚未运行「剪完后检查是否改变了本意」规则检查（否定 / 转折 / 范围 / 数值单位 / 原声是否被剪掉）；未运行不代表通过。",
                locationReliable = false,
                locationNote = "原意检查尚未运行，无法定位到具体原句；已提供「打开原意检查」入口（端侧规则，不上传）。",
                action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_MEANING, label = "运行原意检查")
            )
            return
        }
        val sorted = report.sortedFindings()
        if (sorted.isEmpty()) return
        val preMeaning = preItems.firstOrNull { it.id == PrePublishCheckEngine.RULE_MEANING && it.status != PrePublishStatus.PASS }

        sorted.forEachIndexed { index, finding ->
            val window = windowByClipId[finding.clipId]
            val reliable = finding.reliableLocation && finding.canJumpToFilm && window != null
            val note = when {
                reliable -> finding.locationNote.ifBlank { "按原句句级时间码定位到成片对应位置。" }
                finding.canJumpToFilm && window != null ->
                    (finding.locationNote.ifBlank { "无法可靠定位到单句原声 / 字幕" }) + "；已打开原意检查面板逐条核对（不自动改动时间线）。"
                finding.clipId != null && window == null ->
                    "原片段已不在当前时间线中，无法定位到成片位置；已打开原意检查面板逐条核对。"
                else -> finding.locationNote.ifBlank { "没有可靠的句级时间码，无法定位到单句原声 / 字幕" } +
                    "；已打开原意检查面板逐条核对（不自动改动时间线）。"
            }
            val timelineStart = finding.timelineGlobalStartMs ?: window?.globalStartMs
            val timelineEnd = finding.timelineGlobalEndMs
                ?: if (timelineStart != null && finding.sourceStartMs != null && finding.sourceEndMs != null && finding.sourceEndMs > finding.sourceStartMs) {
                    timelineStart + (finding.sourceEndMs - finding.sourceStartMs)
                } else {
                    window?.globalEndMs
                }
            val action = if (reliable) {
                DiagnosisAction(
                    kind = DiagnosisActionKind.LOCATE_ORIGINAL_SENTENCE,
                    label = "到原句",
                    clipId = finding.clipId,
                    timelineGlobalMs = finding.timelineGlobalStartMs
                )
            } else {
                DiagnosisAction(kind = DiagnosisActionKind.OPEN_MEANING, label = "打开原意检查")
            }
            out += rawIssue(
                key = meaningFindingKey(finding.findingId),
                group = DiagnosisGroup.ADVISORY,
                source = DiagnosisSource.MEANING_RULE,
                sourceItemId = finding.findingId,
                originalStatus = finding.risk.label,
                title = finding.headline,
                reason = listOf(finding.explanation, finding.speechNote).filter { it.isNotBlank() }.distinct().joinToString(" "),
                details = buildList {
                    add("原句：${finding.originalText.take(60)}")
                    add("成片：${finding.editedText.ifBlank { "（这句原声不在成片中）" }.take(60)}")
                    if (finding.locationNote.isNotBlank()) add("定位口径：${finding.locationNote}")
                },
                window = window,
                clipId = window?.clip?.id,
                timelineStartMs = timelineStart,
                timelineEndMs = timelineEnd,
                sourceStartMs = finding.sourceStartMs ?: window?.clip?.let { sourceStartMs(it) },
                sourceEndMs = finding.sourceEndMs ?: window?.clip?.let { sourceEndMs(it) },
                locationReliable = reliable,
                locationNote = note,
                action = action,
                riskLabel = finding.risk.label,
                primaryRank = 0
            )
            if (index == 0 && preMeaning != null) {
                // 发布前总检的「剪辑后原意检查」汇总项并入首条（最高风险）finding，保留原始依据、不重复展示。
                out += rawIssue(
                    key = meaningFindingKey(finding.findingId),
                    group = DiagnosisGroup.ADVISORY,
                    source = DiagnosisSource.PREPUBLISH_RULE,
                    sourceItemId = preMeaning.id,
                    originalStatus = preMeaning.status.label,
                    title = preMeaning.title,
                    reason = preMeaning.reason,
                    details = preMeaning.details,
                    window = windowByClipId[preMeaning.actionClipId],
                    locationReliable = false,
                    locationNote = "发布前规则总检的汇总项，已并入本句原意提示。",
                    action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_MEANING, label = "打开原意检查"),
                    primaryRank = 9
                )
            }
        }
    }

    // ---------------------------------------------------------------------
    // 6) 导演笔记（叙事结构启发式建议；未生成 → 未检查）
    // ---------------------------------------------------------------------

    private fun collectDirectorNotes(
        report: StoryArcReport?,
        windowByClipId: Map<Long, ClipWindow>,
        out: MutableList<RawIssue>
    ) {
        if (report == null) {
            out += rawIssue(
                key = KEY_DIRECTOR_NOTES,
                group = DiagnosisGroup.UNCHECKED,
                source = DiagnosisSource.DIRECTOR_NOTES,
                sourceItemId = "director_notes",
                originalStatus = "未运行",
                title = "导演笔记尚未生成",
                reason = "叙事结构（四幕 / 节奏 / 景别）启发式建议尚未生成；未运行不代表通过。",
                locationReliable = false,
                locationNote = "导演笔记尚未生成，无法定位；已打开剪辑面板。",
                action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_DIRECTOR_PANEL, label = "查看导演笔记")
            )
            return
        }
        report.notes.forEach { note ->
            if (note.category == DirectorNoteCategory.FACT) {
                // 与事实核对同一问题：并入 facts 规范项，保留导演笔记原始依据。
                out += rawIssue(
                    key = KEY_FACTS,
                    group = DiagnosisGroup.ADVISORY,
                    source = DiagnosisSource.DIRECTOR_NOTES,
                    sourceItemId = note.id,
                    originalStatus = note.severity.label,
                    title = note.title,
                    reason = note.suggestion,
                    details = listOf(note.evidence),
                    locationReliable = false,
                    locationNote = "导演笔记的事实建议，已并入事实核对项。",
                    action = DiagnosisAction(kind = DiagnosisActionKind.OPEN_FACT_PANEL, label = "去核对事实"),
                    primaryRank = 5
                )
                return@forEach
            }
            val window = windowByClipId[note.targetClipId]
            val reliable = note.canLocate && window != null
            val noteText = when {
                reliable -> "定位到导演笔记目标片段（按成片全局时间）。"
                note.canLocate -> "目标片段已不在当前时间线中，无法定位；已返回剪辑面板查看导演笔记卡片。"
                else -> "该建议面向全片结构，没有单一片段可定位；已返回剪辑面板查看导演笔记卡片。"
            }
            out += rawIssue(
                key = directorNoteKey(note.id),
                group = DiagnosisGroup.ADVISORY,
                source = DiagnosisSource.DIRECTOR_NOTES,
                sourceItemId = note.id,
                originalStatus = note.severity.label,
                title = note.title,
                reason = listOf(note.evidence, note.suggestion).filter { it.isNotBlank() }.distinct().joinToString(" "),
                details = buildList {
                    if (note.targetClipLabel.isNotBlank()) add("目标：${note.targetClipLabel}")
                    if (note.replaceHint.isNotBlank()) add("替换 / 调整建议：${note.replaceHint}")
                },
                window = window,
                clipId = window?.clip?.id,
                timelineStartMs = if (window != null) note.targetClipStartMs ?: window.globalStartMs else null,
                timelineEndMs = if (window != null && note.targetClipStartMs != null) {
                    (note.targetClipStartMs + (window.globalEndMs - window.globalStartMs)).coerceAtMost(window.globalEndMs)
                } else {
                    window?.globalEndMs
                },
                locationReliable = reliable,
                locationNote = noteText,
                action = if (reliable) {
                    DiagnosisAction(
                        kind = DiagnosisActionKind.LOCATE_CLIP,
                        label = "定位片段",
                        clipId = note.targetClipId,
                        timelineGlobalMs = note.targetClipStartMs ?: window?.globalStartMs
                    )
                } else {
                    DiagnosisAction(kind = DiagnosisActionKind.OPEN_DIRECTOR_PANEL, label = "查看导演笔记")
                },
                riskLabel = note.severity.label
            )
        }
    }

    // ---------------------------------------------------------------------
    // 7) 云端建议（规则与云端分开；未运行 → 未检查；本页不自动上传）
    // ---------------------------------------------------------------------

    private fun collectCloudAdvice(cloud: CloudAdviceState, out: MutableList<RawIssue>) {
        if (!cloud.checked) {
            out += rawIssue(
                key = KEY_CLOUD_ADVICE,
                group = DiagnosisGroup.UNCHECKED,
                source = DiagnosisSource.CLOUD_ADVICE,
                sourceItemId = "cloud_advice",
                originalStatus = "未运行",
                title = "云端建议尚未运行",
                reason = if (cloud.hasValidKey) {
                    "已配置云端 Key，但本页不会自动发起云端分析或上传媒体；云端建议尚未运行，当前只展示端侧规则检测结果。"
                } else {
                    "未配置云端 Key：云端建议尚未运行；当前只展示端侧规则检测结果，本页不会上传任何媒体。"
                },
                locationReliable = false,
                locationNote = "云端建议未运行，没有可定位结果；规则检测与云端建议分开标识。"
            )
            return
        }
        if (cloud.summary.isNotBlank()) {
            out += rawIssue(
                key = KEY_CLOUD_ADVICE,
                group = DiagnosisGroup.ADVISORY,
                source = DiagnosisSource.CLOUD_ADVICE,
                sourceItemId = "cloud_advice",
                originalStatus = "云端建议",
                title = "云端建议",
                reason = cloud.summary,
                locationReliable = false,
                locationNote = "云端建议仅作参考，无法在端侧可靠定位；请结合端侧规则结果判断。"
            )
        }
    }
}
