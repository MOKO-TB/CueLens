package com.cuelens.app.compare

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.NarrativeStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 成片版本对比 / A/B 预览的纯逻辑层（无 Android 依赖，可直接在 JVM 单元测试中验证）。
 *
 * 口径说明：
 * - 版本摘要与总时长沿用 `CueRepository.saveTimelineVersion` 的既有快照口径，
 *   由 [ClipEditSnapshot] 重新计算，不直接信任 `TimelineVersionEntity.totalDurationMs` 的旧值；
 * - 现有快照字段只包含排序 / 入选 / 裁剪 / 字幕草稿 / 配音 / 变速 / 转场 / 音量，以及版本级 BGM / LUT / 画幅 / 叙事风格；
 *   片段调色参数、逐句字幕时间轴、动效 / 音效 / 脱敏不随快照保存，本逻辑层不臆造这些数据；
 * - 时间映射优先按「同一片段」对齐素材时间，片段缺失时退回按总时长比例映射。
 */
object VersionCompareLogic {

    /** 「当前编辑中（未保存）」的伪版本 id；与 Room 自增 id 不冲突。 */
    const val CURRENT_VERSION_ID: Long = 0L
    const val CURRENT_VERSION_NAME: String = "当前编辑中"

    /**
     * 版本切换前的完整检查点：片段快照 + 项目级版本字段（叙事风格 / BGM / LUT / 画幅 / 当前版本名）。
     * 由 [com.cuelens.app.ui.MainViewModel.switchTimelineVersion] 记录，用于对比视图「一键回滚」。
     */
    data class VersionSwitchCheckpoint(
        val snapshots: List<ClipEditSnapshot>,
        val narrativeStyle: String,
        val bgmTrack: String,
        val colorLut: String,
        val aspectRatio: String,
        val activeVersionName: String
    )

    const val SPEED_MIN: Float = 0.5f
    const val SPEED_MAX: Float = 2.0f
    const val MIN_SOURCE_SPAN_MS: Long = 500L
    const val MIN_CLIP_PLAY_MS: Long = 300L
    private const val FLOAT_EPS: Float = 0.005f

    // ---------------------------------------------------------------------
    // 基础口径
    // ---------------------------------------------------------------------

    fun clampSpeed(speed: Float): Float = speed.coerceIn(SPEED_MIN, SPEED_MAX)

    /**
     * 单段快照在成片时间线上的播放时长（毫秒），与 `CueRepository.saveTimelineVersion` 公式一致：
     * `max(300, (max(500, trimEnd - trimStart) / clamp(speed, 0.5, 2.0)).toLong())`。
     */
    fun snapshotPlayDurationMs(snapshot: ClipEditSnapshot): Long {
        val start = snapshot.trimStartMs.coerceAtLeast(0L)
        val end = snapshot.trimEndMs.coerceAtLeast(0L)
        val span = (end - start).coerceAtLeast(MIN_SOURCE_SPAN_MS)
        return (span / clampSpeed(snapshot.speed)).toLong().coerceAtLeast(MIN_CLIP_PLAY_MS)
    }

    /** 单段实体片段的成片播放时长（毫秒），与保存版本时的总时长口径一致。 */
    fun clipPlayDurationMs(clip: ClipEntity): Long = snapshotPlayDurationMs(clipToSnapshot(clip))

    /** 把当前片段实体映射为与 `saveTimelineVersion` 相同口径的快照。 */
    fun clipToSnapshot(clip: ClipEntity): ClipEditSnapshot = ClipEditSnapshot(
        clipId = clip.id,
        timelineOrder = clip.timelineOrder,
        includeInEdit = clip.includeInEdit,
        trimStartMs = clip.trimStartMs,
        trimEndMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs,
        selectionReason = clip.selectionReason,
        subtitleDraft = clip.subtitleDraft,
        subtitleEn = clip.subtitleEn,
        voiceoverText = clip.voiceoverText,
        voiceoverPath = clip.voiceoverPath,
        speed = clip.speed,
        transitionType = clip.transitionType,
        volumeGain = clip.volumeGain
    )

    fun snapshotsFromClips(clips: List<ClipEntity>): List<ClipEditSnapshot> =
        clips.sortedWith(compareBy({ it.timelineOrder }, { it.id })).map { clipToSnapshot(it) }

    private fun snapHasDraftSubtitle(snapshot: ClipEditSnapshot): Boolean =
        snapshot.subtitleDraft.isNotBlank() || snapshot.subtitleEn.isNotBlank()

    private fun snapHasTransition(snapshot: ClipEditSnapshot): Boolean =
        ClipTransition.fromNameSafe(snapshot.transitionType) != ClipTransition.NONE

    // ---------------------------------------------------------------------
    // 版本摘要
    // ---------------------------------------------------------------------

    /**
     * 时间线版本的只读摘要（从快照或当前编辑中时间线推导）。
     *
     * @param subtitleCount 字幕条数：当前编辑中时间线优先取逐句时间轴字幕条数，否则与快照一样按含字幕草稿的入选片段计
     * @param subtitleCountIsCueBased 字幕条数是否来自逐句时间轴字幕（false 表示按快照字幕草稿计）
     */
    data class VersionSummary(
        val versionId: Long,
        val name: String,
        val createdAtMs: Long,
        val bgmTrack: BgmTrack,
        val colorLut: ColorLutPreset,
        val aspectRatio: ExportAspectRatio,
        val narrativeStyle: NarrativeStyle,
        val audiencePreset: AudiencePreset?,
        val totalClipCount: Int,
        val includedClipCount: Int,
        val totalDurationMs: Long,
        val subtitleCount: Int,
        val subtitleCountIsCueBased: Boolean,
        val subtitleClipCount: Int,
        val voiceoverCount: Int,
        val spedClipCount: Int,
        val trimmedClipCount: Int,
        val transitionCount: Int,
        val volumeAdjustedClipCount: Int,
        val customBgmPath: String = "",
        val customBgmName: String = ""
    ) {
        val isCurrent: Boolean get() = versionId == CURRENT_VERSION_ID
        val isEmpty: Boolean get() = totalClipCount == 0

        /** BGM 展示标签：存在自定义配乐文件时如实标注，否则使用内置曲目名。 */
        val bgmLabel: String
            get() = if (customBgmPath.isNotBlank()) {
                "自定义配乐" + if (customBgmName.isNotBlank()) "（$customBgmName）" else ""
            } else {
                bgmTrack.displayName
            }
    }

    /**
     * 从快照推导版本摘要；[snapshots] 应是已解码的 `ClipEditSnapshot` 列表（包含未入选片段）。
     */
    fun summarizeSnapshots(
        versionId: Long,
        name: String,
        createdAtMs: Long,
        bgmTrack: BgmTrack,
        colorLut: ColorLutPreset,
        aspectRatio: ExportAspectRatio,
        narrativeStyle: NarrativeStyle,
        audiencePreset: AudiencePreset?,
        snapshots: List<ClipEditSnapshot>,
        customBgmPath: String = "",
        customBgmName: String = ""
    ): VersionSummary {
        val ordered = snapshots.sortedWith(compareBy({ it.timelineOrder }, { it.clipId }))
        val included = ordered.filter { it.includeInEdit }
        val subtitleClips = included.count { snapHasDraftSubtitle(it) }
        return VersionSummary(
            versionId = versionId,
            name = name,
            createdAtMs = createdAtMs,
            bgmTrack = bgmTrack,
            colorLut = colorLut,
            aspectRatio = aspectRatio,
            narrativeStyle = narrativeStyle,
            audiencePreset = audiencePreset,
            totalClipCount = ordered.size,
            includedClipCount = included.size,
            totalDurationMs = included.sumOf { snapshotPlayDurationMs(it) },
            subtitleCount = subtitleClips,
            subtitleCountIsCueBased = false,
            subtitleClipCount = subtitleClips,
            voiceoverCount = included.count { it.voiceoverPath.isNotBlank() || it.voiceoverText.isNotBlank() },
            spedClipCount = included.count { abs(clampSpeed(it.speed) - 1f) > FLOAT_EPS },
            trimmedClipCount = included.count { it.trimStartMs > 0L },
            transitionCount = included.count { snapHasTransition(it) },
            volumeAdjustedClipCount = included.count { abs(it.volumeGain - 1f) > FLOAT_EPS },
            customBgmPath = customBgmPath,
            customBgmName = customBgmName
        )
    }

    /** 从已保存的版本实体 + 解码后的快照推导摘要。 */
    fun summarizeVersion(version: TimelineVersionEntity, snapshots: List<ClipEditSnapshot>): VersionSummary =
        summarizeSnapshots(
            versionId = version.id,
            name = version.name,
            createdAtMs = version.createdAt,
            bgmTrack = BgmTrack.fromNameSafe(version.bgmTrack),
            colorLut = ColorLutPreset.fromNameSafe(version.colorLut),
            aspectRatio = ExportAspectRatio.fromNameSafe(version.aspectRatio),
            narrativeStyle = NarrativeStyle.fromNameSafe(version.narrativeStyle),
            audiencePreset = AudiencePreset.entries.firstOrNull { it.name == version.audiencePreset },
            snapshots = snapshots
        )

    /**
     * 从当前编辑中时间线推导摘要：片段字段与保存版本时同口径；字幕条数在存在逐句时间轴字幕时按字幕句数计。
     */
    fun summarizeCurrent(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        subtitleCues: List<SubtitleCueEntity>
    ): VersionSummary {
        val snapshots = snapshotsFromClips(clips)
        val included = snapshots.filter { it.includeInEdit }
        val includedIds = included.map { it.clipId }.toSet()
        val validCues = subtitleCues.filter { cue ->
            cue.clipId in includedIds && (cue.textZh.isNotBlank() || cue.textEn.isNotBlank())
        }
        val cueClipIds = validCues.map { it.clipId }.toSet()
        val base = summarizeSnapshots(
            versionId = CURRENT_VERSION_ID,
            name = CURRENT_VERSION_NAME,
            createdAtMs = project.updatedAt,
            bgmTrack = BgmTrack.fromNameSafe(project.bgmTrack),
            colorLut = ColorLutPreset.fromNameSafe(project.colorLut),
            aspectRatio = ExportAspectRatio.fromNameSafe(project.aspectRatio),
            narrativeStyle = NarrativeStyle.fromNameSafe(project.narrativeStyle),
            audiencePreset = null,
            snapshots = snapshots,
            customBgmPath = project.customBgmPath,
            customBgmName = project.customBgmName
        )
        val cueBased = validCues.isNotEmpty()
        val subtitleClipCount = included.count { it.clipId in cueClipIds || snapHasDraftSubtitle(it) }
        return base.copy(
            subtitleCount = if (cueBased) validCues.size else base.subtitleCount,
            subtitleCountIsCueBased = cueBased,
            subtitleClipCount = subtitleClipCount
        )
    }

    // ---------------------------------------------------------------------
    // 版本差异
    // ---------------------------------------------------------------------

    /** 快照级差异：片段增删、顺序变化与同片段字段改动（不包含调色 / 动效等未入快照的字段）。 */
    data class SnapshotDiff(
        val onlyInLeftClipIds: List<Long>,
        val onlyInRightClipIds: List<Long>,
        val orderChangedClipIds: List<Long>,
        val changedClipIds: List<Long>
    ) {
        val hasChanges: Boolean
            get() = onlyInLeftClipIds.isNotEmpty() || onlyInRightClipIds.isNotEmpty() ||
                orderChangedClipIds.isNotEmpty() || changedClipIds.isNotEmpty()
    }

    /** 差异表中的一行：左（A）值、右（B）值、是否变化与补充说明。 */
    data class VersionDiffRow(
        val key: String,
        val label: String,
        val leftText: String,
        val rightText: String,
        val changed: Boolean,
        val note: String = ""
    )

    /** 两版本差异摘要：逐行对比 + 快照级差异 + 一句话总结。 */
    data class VersionDiff(
        val rows: List<VersionDiffRow>,
        val snapshotDiff: SnapshotDiff,
        val changedRowCount: Int,
        val hasDifferences: Boolean,
        val summaryLine: String
    ) {
        val changedRows: List<VersionDiffRow> get() = rows.filter { it.changed }
    }

    /**
     * 对比两版本快照：以 `clipId` 对齐，返回仅左侧存在 / 仅右侧存在 / 入选顺序变化 / 同片段字段变化的片段 id。
     * 仅比较快照保存的字段；`timelineOrder` 变化单独归入顺序变化，不计入字段改动。
     */
    fun diffSnapshots(
        leftSnapshots: List<ClipEditSnapshot>,
        rightSnapshots: List<ClipEditSnapshot>
    ): SnapshotDiff {
        val leftById = leftSnapshots.associateBy { it.clipId }
        val rightById = rightSnapshots.associateBy { it.clipId }
        val onlyInLeft = leftById.keys.filter { it !in rightById }.sorted()
        val onlyInRight = rightById.keys.filter { it !in leftById }.sorted()

        val leftIncluded = leftSnapshots.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.clipId })).map { it.clipId }
        val rightIncluded = rightSnapshots.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.clipId })).map { it.clipId }
        val leftCommon = leftIncluded.filter { it in rightIncluded }
        val rightCommon = rightIncluded.filter { it in leftIncluded }
        val orderChanged = if (leftCommon == rightCommon) {
            emptyList()
        } else {
            leftCommon.filterIndexed { index, id -> rightCommon.indexOf(id) != index }
        }

        val changed = (leftById.keys intersect rightById.keys)
            .filter { id -> !sameSnapshotFields(leftById.getValue(id), rightById.getValue(id)) }
            .sorted()

        return SnapshotDiff(
            onlyInLeftClipIds = onlyInLeft,
            onlyInRightClipIds = onlyInRight,
            orderChangedClipIds = orderChanged,
            changedClipIds = changed
        )
    }

    private fun sameSnapshotFields(a: ClipEditSnapshot, b: ClipEditSnapshot): Boolean =
        a.includeInEdit == b.includeInEdit &&
            a.trimStartMs == b.trimStartMs &&
            a.trimEndMs == b.trimEndMs &&
            a.selectionReason == b.selectionReason &&
            a.subtitleDraft == b.subtitleDraft &&
            a.subtitleEn == b.subtitleEn &&
            a.voiceoverText == b.voiceoverText &&
            a.voiceoverPath == b.voiceoverPath &&
            abs(clampSpeed(a.speed) - clampSpeed(b.speed)) <= FLOAT_EPS &&
            ClipTransition.fromNameSafe(a.transitionType) == ClipTransition.fromNameSafe(b.transitionType) &&
            abs(a.volumeGain - b.volumeGain) <= FLOAT_EPS

    fun formatDurationMs(ms: Long): String =
        String.format(Locale.US, "%.1fs", ms.coerceAtLeast(0L) / 1000f)

    fun formatDurationDeltaMs(deltaMs: Long): String {
        if (deltaMs == 0L) return "0.0s"
        val sign = if (deltaMs > 0L) "+" else "-"
        return String.format(Locale.US, "%s%.1fs", sign, abs(deltaMs) / 1000f)
    }

    private fun clipCountText(summary: VersionSummary): String =
        "入选 ${summary.includedClipCount} / 共 ${summary.totalClipCount} 段"

    private fun subtitleCountText(summary: VersionSummary): String = when {
        summary.subtitleCount <= 0 -> "0 条"
        summary.subtitleCountIsCueBased -> "${summary.subtitleCount} 条"
        else -> "${summary.subtitleCount} 条（草稿）"
    }

    private fun clipEditsText(diff: SnapshotDiff): String {
        val parts = mutableListOf<String>()
        if (diff.changedClipIds.isNotEmpty()) parts += "参数不同 ${diff.changedClipIds.size} 段"
        if (diff.orderChangedClipIds.isNotEmpty()) parts += "顺序变化 ${diff.orderChangedClipIds.size} 段"
        if (diff.onlyInRightClipIds.isNotEmpty()) parts += "B 新增 ${diff.onlyInRightClipIds.size} 段"
        if (diff.onlyInLeftClipIds.isNotEmpty()) parts += "B 缺失 ${diff.onlyInLeftClipIds.size} 段"
        return if (parts.isEmpty()) "无片段级改动" else parts.joinToString(" · ")
    }

    /**
     * 生成 A（[left]）与 B（[right]）的差异摘要。
     * 传入两侧快照时额外比较片段级改动（参数 / 顺序 / 增删）；不传则仅比较版本摘要。
     */
    fun diff(
        left: VersionSummary,
        right: VersionSummary,
        leftSnapshots: List<ClipEditSnapshot> = emptyList(),
        rightSnapshots: List<ClipEditSnapshot> = emptyList()
    ): VersionDiff {
        val snapshotDiff = diffSnapshots(leftSnapshots, rightSnapshots)
        val rows = mutableListOf<VersionDiffRow>()

        rows += VersionDiffRow(
            key = "clips",
            label = "片段数",
            leftText = clipCountText(left),
            rightText = clipCountText(right),
            changed = left.includedClipCount != right.includedClipCount || left.totalClipCount != right.totalClipCount
        )
        val durationChanged = left.totalDurationMs != right.totalDurationMs
        rows += VersionDiffRow(
            key = "duration",
            label = "总时长",
            leftText = formatDurationMs(left.totalDurationMs),
            rightText = formatDurationMs(right.totalDurationMs),
            changed = durationChanged,
            note = if (durationChanged) "B 比 A ${formatDurationDeltaMs(right.totalDurationMs - left.totalDurationMs)}" else ""
        )
        rows += VersionDiffRow(
            key = "bgm",
            label = "BGM",
            leftText = left.bgmLabel,
            rightText = right.bgmLabel,
            changed = left.bgmLabel != right.bgmLabel
        )
        rows += VersionDiffRow(
            key = "lut",
            label = "调色 LUT",
            leftText = left.colorLut.displayName,
            rightText = right.colorLut.displayName,
            changed = left.colorLut != right.colorLut
        )
        rows += VersionDiffRow(
            key = "aspect",
            label = "画幅",
            leftText = left.aspectRatio.displayName,
            rightText = right.aspectRatio.displayName,
            changed = left.aspectRatio != right.aspectRatio
        )
        rows += VersionDiffRow(
            key = "style",
            label = "叙事风格",
            leftText = left.narrativeStyle.displayName,
            rightText = right.narrativeStyle.displayName,
            changed = left.narrativeStyle != right.narrativeStyle
        )
        rows += VersionDiffRow(
            key = "subtitles",
            label = "字幕条数",
            leftText = subtitleCountText(left),
            rightText = subtitleCountText(right),
            changed = left.subtitleCount != right.subtitleCount ||
                left.subtitleCountIsCueBased != right.subtitleCountIsCueBased
        )
        rows += VersionDiffRow(
            key = "subtitleClips",
            label = "含字幕片段",
            leftText = "${left.subtitleClipCount} 段",
            rightText = "${right.subtitleClipCount} 段",
            changed = left.subtitleClipCount != right.subtitleClipCount
        )
        rows += VersionDiffRow(
            key = "voiceover",
            label = "配音片段",
            leftText = "${left.voiceoverCount} 段",
            rightText = "${right.voiceoverCount} 段",
            changed = left.voiceoverCount != right.voiceoverCount
        )
        rows += VersionDiffRow(
            key = "speed",
            label = "变速片段",
            leftText = "${left.spedClipCount} 段",
            rightText = "${right.spedClipCount} 段",
            changed = left.spedClipCount != right.spedClipCount
        )
        rows += VersionDiffRow(
            key = "trim",
            label = "裁剪片段",
            leftText = "${left.trimmedClipCount} 段",
            rightText = "${right.trimmedClipCount} 段",
            changed = left.trimmedClipCount != right.trimmedClipCount
        )
        rows += VersionDiffRow(
            key = "transition",
            label = "转场",
            leftText = "${left.transitionCount} 段",
            rightText = "${right.transitionCount} 段",
            changed = left.transitionCount != right.transitionCount
        )
        rows += VersionDiffRow(
            key = "volume",
            label = "音量调整",
            leftText = "${left.volumeAdjustedClipCount} 段",
            rightText = "${right.volumeAdjustedClipCount} 段",
            changed = left.volumeAdjustedClipCount != right.volumeAdjustedClipCount
        )
        if (leftSnapshots.isNotEmpty() || rightSnapshots.isNotEmpty()) {
            rows += VersionDiffRow(
                key = "clipEdits",
                label = "片段级改动",
                leftText = "${leftSnapshots.size} 段快照",
                rightText = clipEditsText(snapshotDiff),
                changed = snapshotDiff.hasChanges
            )
        }

        val changedRows = rows.filter { it.changed }
        val durationDelta = right.totalDurationMs - left.totalDurationMs
        val summaryLine = when {
            changedRows.isEmpty() -> "两版本内容一致，无差异"
            durationDelta != 0L -> "B 相对 A 共 ${changedRows.size} 项差异：${changedRows.joinToString("、") { it.label }}" +
                "（时长 ${formatDurationDeltaMs(durationDelta)}）"
            else -> "B 相对 A 共 ${changedRows.size} 项差异：${changedRows.joinToString("、") { it.label }}"
        }
        return VersionDiff(
            rows = rows,
            snapshotDiff = snapshotDiff,
            changedRowCount = changedRows.size,
            hasDifferences = changedRows.isNotEmpty(),
            summaryLine = summaryLine
        )
    }

    // ---------------------------------------------------------------------
    // 时间映射（A/B 同步定位）
    // ---------------------------------------------------------------------

    enum class PlayheadMappingMode { SAME_CLIP, PROPORTIONAL, EMPTY }

    /** 播放头映射结果：源 / 目标全局时间（毫秒）与目标片段内的素材时间（毫秒）。 */
    data class PlayheadMapping(
        val sourceGlobalMs: Long,
        val targetGlobalMs: Long,
        val sourceClipId: Long?,
        val targetClipId: Long?,
        val targetClipSourceMs: Long,
        val mode: PlayheadMappingMode
    )

    /** 按总时长比例映射全局播放时间（结果夹取在 `[0, targetTotalMs]`）。 */
    fun mapGlobalTime(sourceMs: Long, sourceTotalMs: Long, targetTotalMs: Long): Long {
        if (sourceMs <= 0L || sourceTotalMs <= 0L || targetTotalMs <= 0L) return 0L
        if (sourceMs >= sourceTotalMs) return targetTotalMs
        val ratio = sourceMs.toDouble() / sourceTotalMs.toDouble()
        return (ratio * targetTotalMs.toDouble()).roundToLong().coerceIn(0L, targetTotalMs)
    }

    private data class PlaybackSegment(
        val clipId: Long,
        val globalStartMs: Long,
        val globalEndMs: Long,
        val sourceStartMs: Long,
        val sourceSpanMs: Long,
        val speed: Float
    ) {
        val durationMs: Long get() = globalEndMs - globalStartMs
    }

    private fun playbackSegments(snapshots: List<ClipEditSnapshot>): List<PlaybackSegment> {
        var cursor = 0L
        val result = ArrayList<PlaybackSegment>()
        snapshots.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.clipId }))
            .forEach { snap ->
                val start = snap.trimStartMs.coerceAtLeast(0L)
                val span = (snap.trimEndMs.coerceAtLeast(0L) - start).coerceAtLeast(MIN_SOURCE_SPAN_MS)
                val duration = snapshotPlayDurationMs(snap)
                result += PlaybackSegment(
                    clipId = snap.clipId,
                    globalStartMs = cursor,
                    globalEndMs = cursor + duration,
                    sourceStartMs = start,
                    sourceSpanMs = span,
                    speed = clampSpeed(snap.speed)
                )
                cursor += duration
            }
        return result
    }

    private fun segmentAt(segments: List<PlaybackSegment>, globalMs: Long): PlaybackSegment {
        val clamped = globalMs.coerceAtLeast(0L)
        return segments.firstOrNull { clamped >= it.globalStartMs && clamped < it.globalEndMs } ?: segments.last()
    }

    /**
     * 把源时间线全局播放位置映射到目标时间线：
     * 1. 目标时间线存在同一 `clipId`：按片段内播放偏移对齐，换算目标片段内的素材时间；
     * 2. 不存在：按两侧总时长比例映射后落在目标片段上；
     * 3. 任一侧没有入选片段：返回 [PlayheadMappingMode.EMPTY]。
     */
    fun mapPlayhead(
        sourceSnapshots: List<ClipEditSnapshot>,
        targetSnapshots: List<ClipEditSnapshot>,
        sourceGlobalMs: Long
    ): PlayheadMapping {
        val sourceSegments = playbackSegments(sourceSnapshots)
        val targetSegments = playbackSegments(targetSnapshots)
        if (sourceSegments.isEmpty() || targetSegments.isEmpty()) {
            return PlayheadMapping(
                sourceGlobalMs = sourceGlobalMs.coerceAtLeast(0L),
                targetGlobalMs = 0L,
                sourceClipId = null,
                targetClipId = null,
                targetClipSourceMs = 0L,
                mode = PlayheadMappingMode.EMPTY
            )
        }
        val sourceTotal = sourceSegments.last().globalEndMs
        val clampedSource = sourceGlobalMs.coerceIn(0L, sourceTotal)
        val sourceSegment = segmentAt(sourceSegments, clampedSource)
        val offsetInSource = (clampedSource - sourceSegment.globalStartMs).coerceIn(0L, sourceSegment.durationMs)
        val targetTotal = targetSegments.last().globalEndMs

        val sameClip = targetSegments.firstOrNull { it.clipId == sourceSegment.clipId }
        if (sameClip != null) {
            val localPlay = offsetInSource.coerceAtMost(sameClip.durationMs)
            val targetGlobal = (sameClip.globalStartMs + localPlay).coerceIn(0L, targetTotal)
            val mediaOffset = (localPlay * sameClip.speed).toLong().coerceIn(0L, sameClip.sourceSpanMs)
            return PlayheadMapping(
                sourceGlobalMs = clampedSource,
                targetGlobalMs = targetGlobal,
                sourceClipId = sourceSegment.clipId,
                targetClipId = sameClip.clipId,
                targetClipSourceMs = sameClip.sourceStartMs + mediaOffset,
                mode = PlayheadMappingMode.SAME_CLIP
            )
        }

        val targetGlobal = mapGlobalTime(clampedSource, sourceTotal, targetTotal).coerceIn(0L, targetTotal)
        val targetSegment = segmentAt(targetSegments, targetGlobal)
        val offsetInTarget = (targetGlobal - targetSegment.globalStartMs).coerceIn(0L, targetSegment.durationMs)
        val targetMediaOffset = (offsetInTarget * targetSegment.speed).toLong()
            .coerceIn(0L, targetSegment.sourceSpanMs)
        return PlayheadMapping(
            sourceGlobalMs = clampedSource,
            targetGlobalMs = targetGlobal,
            sourceClipId = sourceSegment.clipId,
            targetClipId = targetSegment.clipId,
            targetClipSourceMs = targetSegment.sourceStartMs + targetMediaOffset,
            mode = PlayheadMappingMode.PROPORTIONAL
        )
    }

    // ---------------------------------------------------------------------
    // 版本快照 → 预览片段（只读重建，不写库）
    // ---------------------------------------------------------------------

    /**
     * 把版本快照覆盖到当前片段实体上，得到用于 A/B 预览的只读片段列表（按快照顺序排序）。
     * - 快照中不存在的现项目片段不会出现（该版本保存时没有它）；
     * - 快照中引用的片段若已在项目里被删除则跳过（无法预览，摘要仍按快照计数）；
     * - 快照未保存的字段（亮度 / 对比 / 饱和度 / 暗角 / 旋转 / 运镜 / 手持脱敏框等）沿用当前片段值。
     */
    fun materializeVersionClips(
        currentClips: List<ClipEntity>,
        snapshots: List<ClipEditSnapshot>
    ): List<ClipEntity> {
        val byId = currentClips.associateBy { it.id }
        return snapshots.sortedWith(compareBy({ it.timelineOrder }, { it.clipId })).mapNotNull { snap ->
            val clip = byId[snap.clipId] ?: return@mapNotNull null
            clip.copy(
                timelineOrder = snap.timelineOrder,
                includeInEdit = snap.includeInEdit,
                trimStartMs = snap.trimStartMs,
                trimEndMs = snap.trimEndMs,
                selectionReason = snap.selectionReason,
                subtitleDraft = snap.subtitleDraft,
                subtitleEn = snap.subtitleEn,
                voiceoverText = snap.voiceoverText,
                voiceoverPath = snap.voiceoverPath,
                speed = clampSpeed(snap.speed),
                transitionType = snap.transitionType,
                volumeGain = snap.volumeGain
            )
        }
    }

    // ---------------------------------------------------------------------
    // 对比选项与默认对比对
    // ---------------------------------------------------------------------

    /** 对比视图中的一个可选项：当前编辑中（id=0）或某个已保存版本。 */
    data class VersionCompareOption(
        val versionId: Long,
        val name: String,
        val createdAtMs: Long,
        val summary: VersionSummary,
        /** 该侧的片段快照（当前编辑中由当前片段即时映射；已保存版本为解码后的原始快照）。 */
        val snapshots: List<ClipEditSnapshot>,
        val previewClips: List<ClipEntity>,
        val subtitleCues: List<SubtitleCueEntity>,
        val entity: TimelineVersionEntity?
    ) {
        val isCurrent: Boolean get() = versionId == CURRENT_VERSION_ID
        val bgmTrack: BgmTrack get() = summary.bgmTrack
        val colorLut: ColorLutPreset get() = summary.colorLut
        val aspectRatio: ExportAspectRatio get() = summary.aspectRatio
        val customBgmPath: String get() = if (isCurrent) summary.customBgmPath else ""
    }

    /**
     * 构建对比选项：首项固定为「当前编辑中（未保存）」，随后按传入顺序列出已保存版本。
     * 快照解码通过 [decodeSnapshots] 注入（复用 `CueRepository.decodeSnapshotsJson`）。
     */
    fun buildCompareOptions(
        project: ProjectEntity,
        currentClips: List<ClipEntity>,
        currentSubtitleCues: List<SubtitleCueEntity>,
        versions: List<TimelineVersionEntity>,
        decodeSnapshots: (String) -> List<ClipEditSnapshot>
    ): List<VersionCompareOption> {
        val orderedCurrent = currentClips.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val currentSnapshots = snapshotsFromClips(orderedCurrent)
        val currentOption = VersionCompareOption(
            versionId = CURRENT_VERSION_ID,
            name = CURRENT_VERSION_NAME,
            createdAtMs = project.updatedAt,
            summary = summarizeCurrent(project, orderedCurrent, currentSubtitleCues),
            snapshots = currentSnapshots,
            previewClips = orderedCurrent,
            subtitleCues = currentSubtitleCues,
            entity = null
        )
        val savedOptions = versions.map { version ->
            val snapshots = decodeSnapshots(version.snapshotsJson)
            VersionCompareOption(
                versionId = version.id,
                name = version.name,
                createdAtMs = version.createdAt,
                summary = summarizeVersion(version, snapshots),
                snapshots = snapshots,
                previewClips = materializeVersionClips(orderedCurrent, snapshots),
                // 快照不保存逐句时间轴字幕，快照侧预览只使用快照内的字幕草稿（不混入当前时间轴字幕）
                subtitleCues = emptyList(),
                entity = version
            )
        }
        return listOf(currentOption) + savedOptions
    }

    /**
     * 选择默认对比对（A, B）：
     * - A 优先取当前已应用的版本，否则取最新版本；
     * - B 优先取另一份版本（最新优先），只有一份版本时取「当前编辑中」；
     * - 没有任何已保存版本时返回 null（暂无可对比内容）。
     */
    fun pickDefaultComparePair(
        options: List<VersionCompareOption>,
        activeVersionName: String
    ): Pair<Long, Long>? {
        val versions = options.filter { !it.isCurrent }
        if (versions.isEmpty()) return null
        val current = options.firstOrNull { it.isCurrent }
        val a = versions.firstOrNull { it.name == activeVersionName } ?: versions.first()
        val b = versions.firstOrNull { it.versionId != a.versionId } ?: current
        return if (b == null) null else a.versionId to b.versionId
    }
}
