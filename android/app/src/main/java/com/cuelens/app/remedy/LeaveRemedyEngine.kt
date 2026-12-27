package com.cuelens.app.remedy

import com.cuelens.app.camera.StableRangeContexts
import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.camera.StableRangeSelector
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.ShotGoal
import com.cuelens.app.model.ShotSize
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.model.SlotGapReportItem
import com.cuelens.app.reshoot.PendingReshootRecord
import java.util.Locale
import kotlin.math.max

/**
 * 任务卡 06 · 收工补救方案引擎（纯 Kotlin，确定性规则，离线可用，不采集定位）。
 *
 * 与 02 的 [PostShootGapReport] / [ShotGoalEngine] 同源读取槽位缺口，不另起一套匹配：
 * 1. 排序四项依次为：必需程度 → 离场后能否重拍 → 有无可用替代 → 素材有效时长；同分按分镜顺序 / id；
 * 2. 首屏最多 [LeaveRemedyPlan.FIRST_SCREEN_LIMIT] 条，其余放 [LeaveRemedyPlan.moreOpen] 由界面展开；
 * 3. 每条给出一句可核对的 [RemedyEntry.reasonLine] 与预计拍摄秒数 [RemedyEntry.estimatedShootSeconds]；
 * 4. 「已确认但暂未入剪」的素材不算缺口、不要求重拍；仅候选（旧素材靠景别匹配）单列待确认；
 * 5. 「已离开现场」后优先列本项目真实照片 / 视频 / 录音（照片替代视频明确类型），并可改口述说明 /
 *    删掉无法支撑的断言；缺证据内容保留「待核对」，跳过 / 稍后 / 口述 / 删断言都不算已拍；
 * 6. 实质性缺口指纹 [LeaveRemedyPlan.fingerprint] 供按项目去重，避免往返反复弹窗（供 09 直接复用排序与状态）。
 */
object LeaveRemedyEngine {

    private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp", "ts")
    private val AUDIO_EXTENSIONS = setOf("wav", "mp3", "m4a", "aac", "amr", "ogg", "flac")
    private val STOP_BIGRAMS = setOf(
        "我们", "你们", "他们", "这个", "那个", "什么", "怎么", "可以", "以及", "或者",
        "但是", "因为", "所以", "如果", "就是", "还是", "没有", "已经", "需要", "一个"
    )
    /** 单条镜头预计拍摄秒数中的固定准备时间（对焦 / 走位 / 开关机）。任务卡 09 的预算估算直接复用。 */
    const val PREP_SECONDS = 5

    const val RANGE_SOURCE_MANUAL_LOCK = "手动锁定区间"
    const val RANGE_SOURCE_APPLIED = "已确认应用区间"
    const val RANGE_SOURCE_STABLE_RECOMMENDED = "稳定推荐区间"
    const val RANGE_SOURCE_CURRENT_TRIM = "当前裁剪区间"

    internal data class Input(
        val projectId: Long,
        val projectTitle: String,
        val report: PostShootGapReport,
        val slots: List<ShotSlotEntity>,
        val clips: List<ClipEntity>,
        val facts: List<FactCheckEntity> = emptyList(),
        val state: LeaveRemedyState = LeaveRemedyState(projectId),
        val pendingReshoot: PendingReshootRecord? = null,
        val stableRecords: Map<String, StableRangeRecord> = emptyMap(),
        val subtitleCues: List<SubtitleCueEntity> = emptyList()
    )

    internal fun build(input: Input): LeaveRemedyPlan {
        val report = input.report
        val clips = input.clips
        val clipById = clips.associateBy { it.id }
        val slotById = input.slots.associateBy { it.id }
        val state = input.state.takeIf { it.projectId == input.projectId } ?: LeaveRemedyState(input.projectId)
        val pendingReshoot = input.pendingReshoot?.takeIf { it.projectId == input.projectId }
        val pendingShoot = state.pendingShoot

        // ----- 补拍待确认候选（任务标识、候选片段）-----
        val pendingReshootForRemedy = pendingReshoot?.takeIf {
            pendingShoot == null || it.taskId == pendingShoot.taskId
        }
        val pendingTaskId: String? = pendingShoot?.taskId ?: pendingReshootForRemedy?.taskId
        val pendingSlotId: Long? = pendingShoot?.slotId ?: pendingReshootForRemedy?.slotId
        val pendingCandidateId: Long? = when {
            pendingShoot != null && pendingReshootForRemedy != null && pendingReshootForRemedy.taskId == pendingShoot.taskId ->
                pendingReshootForRemedy.candidateClipId
            pendingShoot != null -> pendingShoot.candidateClipId
            pendingReshootForRemedy != null -> pendingReshootForRemedy.candidateClipId
            else -> null
        }
        val pendingCandidate: ClipEntity? = pendingCandidateId?.let { clipById[it] }

        val pendingFacts = input.facts.filter { !it.verified }
        val allFactNotes = pendingFacts.map { RemedyFactNote(it.id, it.label.ifBlank { "待核对信息" }, it.valueText) }
        val titleKeywordsCache = HashMap<String, List<String>>()
        fun keywordsOf(title: String): List<String> =
            titleKeywordsCache.getOrPut(title) { titleKeywords(title) }

        // 其它分镜已占用的素材（已确认 / 已入剪 / 旧候选 / 旧关联）：不再作为本缺口的替代候选。
        val itemBySlot = report.items.associateBy { it.slotId }
        val claimedByOtherSlots: Map<Long, Set<Long>> = report.items.associate { item ->
            item.slotId to report.items.asSequence()
                .filter { it.slotId != item.slotId }
                .flatMap { other ->
                    (other.confirmedClipIds + other.inEditClipIds + other.candidateClipIds + other.legacyLinkedClipIds).asSequence()
                }
                .toSet()
        }

        fun effectiveWindow(clip: ClipEntity): MaterialWindow = effectiveMaterialWindowMs(
            clip = clip,
            record = input.stableRecords[clip.filePath],
            cues = input.subtitleCues
        )

        fun effectiveDuration(clip: ClipEntity): Long = effectiveWindow(clip).durationMs

        fun ownMaterialIds(item: SlotGapReportItem?): Set<Long> =
            (item?.candidateClipIds.orEmpty() + item?.lowQualityClipIds.orEmpty() + item?.mismatchGoodClipIds.orEmpty()).toSet()

        fun findSubstitutes(item: SlotGapReportItem?, goal: ShotGoal, title: String): List<RemedySubstitute> {
            val slotId = item?.slotId
            val claimedByOther = if (slotId != null) claimedByOtherSlots[slotId].orEmpty() else emptySet()
            val ownIds = ownMaterialIds(item)
            val titleKeys = keywordsOf(title)
            val out = ArrayList<RemedySubstitute>()
            for (clip in clips) {
                val kind = realKindOf(clip) ?: continue
                val own = clip.id in ownIds
                val linkedOtherSlotId = clip.slotId?.takeIf { slotId != null && it != slotId }
                if (!own && (clip.id in claimedByOther || linkedOtherSlotId != null)) continue
                if (!ShotGoalEngine.isUsable(clip)) continue
                if (!own && !eligibleSubstitute(kind, goal, clip)) continue
                val profile = ShotGoalEngine.profileOf(clip)
                val text = listOf(clip.voiceNote, clip.subtitleDraft, clip.locationHint, clip.visualTags)
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                val keywordHits = titleKeys.count { text.contains(it) }
                var score = 0
                if (own) score += 60
                if (goal.matches(profile)) score += 30
                if (kind == RemedyMediaKind.VIDEO) score += 12
                if (kind == RemedyMediaKind.PHOTO && goal.size == ShotSize.WIDE) score += 20
                if (goal.purpose == NarrativePurpose.TALKING && clip.voiceNote.isNotBlank()) score += 20
                score += minOf(30, keywordHits * 10)
                if (linkedOtherSlotId != null) score -= 15
                val linkedTitle = linkedOtherSlotId?.let { slotById[it]?.title }
                val window = effectiveWindow(clip)
                val duration = window.durationMs
                val relationLabel = when (kind) {
                    RemedyMediaKind.PHOTO -> LeaveRemedyCopy.PHOTO_REPLACES_VIDEO
                    RemedyMediaKind.VIDEO -> if (own) "该分镜已有素材（视频，待确认关系）" else "本项目真实视频（真实动态画面）"
                    RemedyMediaKind.AUDIO -> "本项目真实录音（可用于口述分镜）"
                    RemedyMediaKind.ORAL -> "原话 / 口述（非画面证据，保留待核对）"
                }
                val source = when {
                    own -> "该分镜已有素材（待确认关系）"
                    clip.mediaSourceType == "PHOTO_MOTION" -> "本项目真实照片（相册导入）"
                    clip.mediaSourceType == "GALLERY_VIDEO" -> "本项目真实视频（相册导入）"
                    clip.mediaSourceType == "CAMERA_VIDEO" -> "本项目相机实拍视频"
                    kind == RemedyMediaKind.AUDIO -> "本项目真实录音"
                    else -> "本机素材"
                } + (if (linkedTitle != null) " · 原属分镜「$linkedTitle」" else "") +
                    (if (keywordHits > 0) " · 文字相关（可能相关，需你确认）" else "")
                out += RemedySubstitute(
                    clip = clip,
                    kind = kind,
                    kindLabel = kindLabel(kind, duration),
                    ownMaterial = own,
                    relationLabel = relationLabel,
                    sourceLabel = source,
                    effectiveDurationMs = duration,
                    effectiveStartMs = window.startMs,
                    effectiveEndMs = window.endMs,
                    score = score,
                    linkedOtherSlotTitle = linkedTitle
                )
            }
            return out.sortedWith(
                compareByDescending<RemedySubstitute> { it.score }
                    .thenByDescending { it.effectiveDurationMs }
                    .thenByDescending { it.clip.capturedAt }
                    .thenByDescending { it.clip.id }
            )
        }

        fun relatedSentences(title: String): List<String> {
            val keys = keywordsOf(title)
            if (keys.isEmpty()) return emptyList()
            val out = LinkedHashSet<String>()
            for (clip in clips) {
                listOf(clip.voiceNote, clip.subtitleDraft).forEach { text ->
                    sentencesOf(text).forEach { sentence ->
                        if (keys.any { sentence.contains(it) } && out.size < 5) out += sentence
                    }
                }
            }
            return out.toList()
        }

        fun relatedFacts(title: String, ownIds: Set<Long>): List<RemedyFactNote> {
            val keys = keywordsOf(title)
            return pendingFacts.filter { fact ->
                val text = fact.label + " " + fact.valueText
                keys.any { text.contains(it) } || (fact.sourceClipId != null && fact.sourceClipId in ownIds)
            }.take(5).map { RemedyFactNote(it.id, it.label.ifBlank { "待核对信息" }, it.valueText) }
        }

        fun baseEntry(item: SlotGapReportItem, slot: ShotSlotEntity?): RemedyEntry {
            val goal = item.goal
            val status = item.status
            val necessity = if (status == SlotGapStatus.LOW_QUALITY) {
                GapNecessity.LOW_QUALITY_IMPROVE
            } else {
                GapNecessity.MISSING_ESSENTIAL
            }
            val afterLeave = if (goal.purpose == NarrativePurpose.TALKING && goal.size == null) {
                GapAfterLeave.CAN_RECORD_LATER
            } else {
                GapAfterLeave.CANNOT_RESHOOT
            }
            val substitutes = findSubstitutes(item, goal, item.title)
            val substituteKind = classifySubstituteKind(goal, substitutes)
            val ownIds = ownMaterialIds(item)
            val ownMaterialDurations = clips.filter { it.id in ownIds }.map { effectiveDuration(it) }
            val substituteDurations = substitutes.map { it.effectiveDurationMs }
            val usableDurationMs = max(
                ownMaterialDurations.maxOrNull() ?: 0L,
                substituteDurations.maxOrNull() ?: 0L
            )
            val estimated = estimatedShootSeconds(goal)
            val leftScene = state.leftScene
            val reasonLine = reasonLine(
                necessity = necessity,
                afterLeave = afterLeave,
                substituteKind = substituteKind,
                usableDurationMs = usableDurationMs,
                goal = goal,
                leftScene = leftScene
            )
            val afterLeaveHint = afterLeaveHint(
                leftScene = leftScene,
                goal = goal,
                substituteKind = substituteKind,
                substitutes = substitutes
            )
            return RemedyEntry(
                slotId = item.slotId,
                orderIndex = slot?.orderIndex ?: item.orderIndex,
                title = item.title,
                goal = goal,
                guidance = slot?.guidance ?: item.guidance,
                engineStatus = status,
                state = RemedyEntryState.OPEN,
                stateLabel = RemedyEntryState.OPEN.label,
                necessity = necessity,
                afterLeave = afterLeave,
                substituteKind = substituteKind,
                usableDurationMs = usableDurationMs,
                estimatedShootSeconds = estimated,
                estimatedTimeLabel = estimatedTimeLabel(goal, estimated),
                reasonLine = reasonLine,
                afterLeaveHint = afterLeaveHint,
                substitutes = substitutes,
                relatedFactNotes = relatedFacts(item.title, ownIds),
                relatedAssertions = relatedSentences(item.title)
            )
        }

        val openEntries = ArrayList<RemedyEntry>()
        val pendingEntries = ArrayList<RemedyEntry>()
        val deferredEntries = ArrayList<RemedyEntry>()
        val resolved = ArrayList<RemedyResolved>()
        val candidateOffers = ArrayList<RemedyCandidateOffer>()
        val handledSlots = HashSet<Long>()

        // ----- 待确认补拍：即使引擎已自动归位，也保留「待你确认」直到显式确认 -----
        if (pendingCandidate != null && pendingSlotId != null) {
            val reportItem = itemBySlot[pendingSlotId]
            val slot = slotById[pendingSlotId]
            if (reportItem != null || slot != null) {
                val entry = if (reportItem != null) {
                    baseEntry(reportItem, slot)
                } else {
                    // 可选补拍等已覆盖槽位：没有缺口报告项时用槽位信息构造待确认项。
                    val phantom = SlotGapReportItem(
                        slotId = pendingSlotId,
                        orderIndex = slot?.orderIndex ?: 0,
                        title = slot?.title ?: pendingShoot?.title.orEmpty().ifBlank { "分镜 #$pendingSlotId" },
                        shotType = slot?.let { com.cuelens.app.model.ShotType.fromNameSafe(it.shotType) } ?: com.cuelens.app.model.ShotType.MEDIUM,
                        guidance = slot?.guidance.orEmpty(),
                        clipCount = 0,
                        usableClipCount = 0,
                        clipIds = emptyList(),
                        status = SlotGapStatus.MISSING,
                        advice = ""
                    )
                    baseEntry(phantom, slot)
                }
                val pendingWindow = effectiveWindow(pendingCandidate)
                pendingEntries += entry.copy(
                    state = RemedyEntryState.PENDING_CONFIRM,
                    stateLabel = LeaveRemedyCopy.PENDING_CONFIRM_LABEL,
                    note = pendingConfirmNote(pendingCandidate, pendingTaskId),
                    pendingTaskId = pendingTaskId,
                    pendingClipId = pendingCandidate.id,
                    pendingClip = pendingCandidate,
                    pendingEffectiveStartMs = pendingWindow.startMs,
                    pendingEffectiveEndMs = pendingWindow.endMs,
                    pendingEffectiveRangeSource = pendingWindow.sourceLabel
                )
                handledSlots += pendingSlotId
            }
        }

        // ----- 引擎缺口（MISSING / LOW_QUALITY）-----
        for (item in report.items) {
            if (item.status == SlotGapStatus.COVERED || item.slotId in handledSlots) continue
            val slot = slotById[item.slotId]
            val base = baseEntry(item, slot)
            val pendingForSlot = pendingShoot?.takeIf { it.slotId == item.slotId }
            if (pendingForSlot != null && pendingCandidate == null) {
                // 已有待办任务但尚未录到候选：仍是待处理，仅提示上次任务标识未完成。
                openEntries += base.copy(note = "上次补拍任务（${pendingForSlot.taskId}）尚未录到候选，可重新补拍。")
                continue
            }
            val record = state.recordFor(item.slotId)
            when {
                record != null && record.action.isDeferred -> {
                    val entry = when (record.action) {
                        RemedyAction.LATER -> base.copy(
                            state = RemedyEntryState.LATER,
                            stateLabel = LeaveRemedyCopy.LATER_NOT_SHOT,
                            note = record.note.ifBlank { "已记为稍后处理：仍算缺口，不算已拍。" }
                        )
                        RemedyAction.SKIP -> base.copy(
                            state = RemedyEntryState.SKIPPED,
                            stateLabel = LeaveRemedyCopy.SKIP_NOT_SHOT,
                            note = record.note.ifBlank { "本次跳过：仍算缺口，不算已拍。" }
                        )
                        RemedyAction.ORAL_NOTE -> base.copy(
                            state = RemedyEntryState.ORAL_PENDING,
                            stateLabel = LeaveRemedyCopy.ORAL_PENDING_LABEL,
                            note = record.note.ifBlank { "口述说明（非画面证据），保留待核对标识。" }
                        )
                        RemedyAction.DROP_ASSERTION -> base.copy(
                            state = RemedyEntryState.ASSERTION_DROPPED,
                            stateLabel = LeaveRemedyCopy.ASSERTION_DROPPED_LABEL,
                            note = record.note.ifBlank { "已删去无法支撑的断言；仍缺画面，不算已拍。" }
                        )
                        else -> base
                    }
                    deferredEntries += entry
                }
                record != null && record.isConfirmed -> {
                    // 用户曾确认过，但当前引擎仍是缺口（素材被移除 / 裁剪变化）：回到待处理并提示确认失效。
                    openEntries += base.copy(note = "此前的确认已失效（素材或有效时间段已变化），请重新确认或补拍。")
                }
                else -> openEntries += base
            }
        }

        val comparator = compareBy<RemedyEntry> { -(it.necessity.rank) }
            .thenBy { it.afterLeave.rank }
            .thenBy { it.substituteKind.rank }
            .thenBy { it.usableDurationMs }
            .thenBy { it.orderIndex }
            .thenBy { it.slotId }
        openEntries.sortWith(comparator)
        deferredEntries.sortWith(comparator)
        pendingEntries.sortWith(comparator)

        // ----- 已覆盖（COVERED）：已确认 / 已入剪 / 未入剪 / 仅候选待确认 -----
        for (item in report.items) {
            if (item.status != SlotGapStatus.COVERED) continue
            if (item.slotId in handledSlots) continue
            if (item.goalConfirmed) {
                val primaryClip = item.confirmedClipIds.firstNotNullOfOrNull { clipById[it] }
                    ?: item.inEditClipIds.firstNotNullOfOrNull { clipById[it] }
                val kind = primaryClip?.let { resolvedKindOf(it) }
                val clipId = primaryClip?.id ?: item.confirmedClipIds.firstOrNull()
                val inEdit = item.inEdit || item.inEditClipIds.isNotEmpty()
                val viaRemedy = state.recordFor(item.slotId)?.isConfirmed == true
                val window = primaryClip?.let { effectiveWindow(it) } ?: MaterialWindow.EMPTY
                resolved += RemedyResolved(
                    slotId = item.slotId,
                    title = item.title,
                    goal = item.goal,
                    mediaKind = kind,
                    clipId = clipId,
                    inEdit = inEdit,
                    confirmedViaRemedy = viaRemedy,
                    summary = resolvedSummary(kind, inEdit, viaRemedy),
                    effectiveStartMs = window.startMs,
                    effectiveEndMs = window.endMs,
                    rangeSourceLabel = window.sourceLabel,
                    reused = item.reuseClipIds.isNotEmpty()
                )
            } else if (item.candidateOnly) {
                val substitutes = findSubstitutes(item, item.goal, item.title)
                candidateOffers += RemedyCandidateOffer(
                    slotId = item.slotId,
                    title = item.title,
                    goalLabel = item.goal.shortLabel,
                    summary = "已有候选素材待确认（不算缺口、不要求重拍）；试看后确认与目标的关系即可。",
                    substitutes = substitutes
                )
            }
        }
        resolved.sortBy { item -> item.slotId }
        candidateOffers.sortBy { it.slotId }

        val firstScreen = openEntries.take(LeaveRemedyPlan.FIRST_SCREEN_LIMIT)
        val moreOpen = openEntries.drop(LeaveRemedyPlan.FIRST_SCREEN_LIMIT)
        val fingerprint = fingerprint(report, openEntries, pendingEntries, deferredEntries)
        val allComplete = report.items.isNotEmpty() && report.items.all { it.status == SlotGapStatus.COVERED && it.goalConfirmed }
        val needsAttention = openEntries.isNotEmpty() || pendingEntries.isNotEmpty()
        val summaryLine = summaryLine(report, openEntries.size, pendingEntries.size, deferredEntries.size, candidateOffers.size, allComplete)

        return LeaveRemedyPlan(
            projectId = input.projectId,
            projectTitle = input.projectTitle,
            isDemoData = report.isDemoData,
            leftScene = state.leftScene,
            cameraVideoPresent = clips.any { it.mediaSourceType == "CAMERA_VIDEO" },
            engineLabel = LeaveRemedyCopy.ENGINE_LABEL,
            orderingNote = LeaveRemedyCopy.ORDERING_NOTE,
            summaryLine = summaryLine,
            totalSlots = report.totalSlots,
            engineGapCount = report.missingItems.size,
            coveredSlots = report.coveredSlots,
            confirmedSlots = report.confirmedSlots,
            inEditSlots = report.inEditSlots,
            openEntries = openEntries,
            firstScreen = firstScreen,
            moreOpen = moreOpen,
            pendingEntries = pendingEntries,
            deferredEntries = deferredEntries,
            candidateOffers = candidateOffers,
            resolved = resolved,
            unverifiedFacts = allFactNotes,
            optionalRetakeSlotId = report.optionalRetakeSlotId,
            optionalRetakeTitle = report.optionalRetakeTitle,
            fingerprint = fingerprint,
            needsAttention = needsAttention,
            allComplete = allComplete,
            leftSceneAtMs = state.leftSceneAtMs
        )
    }

    // ------------------------------------------------------------------
    // 排序与文案规则（公开给 09 复用，避免两处各算一遍）
    // ------------------------------------------------------------------

    /** 预计拍摄秒数：目标有效时长 + 5 秒准备（对焦 / 切换 / 开机）；纯口述按 5 秒 + 5 秒准备。 */
    fun estimatedShootSeconds(goal: ShotGoal): Int = targetSeconds(goal) + PREP_SECONDS

    fun targetSeconds(goal: ShotGoal): Int = when {
        goal.purpose == NarrativePurpose.TALKING -> 5
        goal.purpose == NarrativePurpose.INTERACTION -> 4
        goal.size == ShotSize.WIDE -> 4
        goal.size == ShotSize.MEDIUM -> 3
        goal.size == ShotSize.CLOSE_UP -> 3
        goal.purpose == NarrativePurpose.TRANSITION -> 3
        else -> 3
    }

    fun estimatedTimeLabel(goal: ShotGoal, seconds: Int): String =
        if (goal.purpose == NarrativePurpose.TALKING) "预计后录约 $seconds 秒" else "预计拍摄约 $seconds 秒"

    fun reasonLine(
        necessity: GapNecessity,
        afterLeave: GapAfterLeave,
        substituteKind: GapSubstituteKind,
        usableDurationMs: Long,
        goal: ShotGoal,
        leftScene: Boolean
    ): String {
        val advice = when {
            substituteKind.hasProjectAsset -> {
                val kindLabel = when (substituteKind) {
                    GapSubstituteKind.PROJECT_PHOTO -> "照片"
                    GapSubstituteKind.PROJECT_AUDIO -> "录音"
                    else -> "视频"
                }
                if (leftScene) "已离开现场，优先用已有$kindLabel 替代" else "优先用已有$kindLabel，也可现在补拍"
            }
            afterLeave == GapAfterLeave.CAN_RECORD_LATER -> {
                if (leftScene) "已离开现场，可后录口述或改口述说明" else "可后录口述，或现在补录"
            }
            leftScene -> "已离开现场，可口述说明或删掉无法支撑的断言，或稍后处理"
            goal.purpose == NarrativePurpose.TALKING -> "建议现在补录口述"
            else -> "建议现在补拍"
        }
        return "${necessity.label}；${afterLeave.label}；${substituteKind.label}；" +
            "已有素材有效时长最长 ${formatSeconds(usableDurationMs)} 秒 → $advice。"
    }

    /** 首屏第一条的「为什么先做它」：直接复用四项排序事实，便于用户核对。 */
    fun topReasonLine(entry: RemedyEntry): String = "「${entry.title}」排第一：${entry.reasonLine}"

    /**
     * 是否应在用户点「去剪辑」时自动弹出收工检查（纯函数，便于单测与 09 复用）：
     * - 仅当项目里有相机实拍视频（纯导入项目不自动弹，改由首页 / 剪辑台主动查看）；
     * - 有实质待处理项（[LeaveRemedyPlan.needsAttention]）；
     * - 同项目同实质性缺口指纹尚未提示过（避免往返反复弹窗）。
     */
    fun shouldAutoPrompt(plan: LeaveRemedyPlan, seenFingerprint: String?): Boolean =
        plan.cameraVideoPresent && plan.needsAttention && plan.fingerprint != seenFingerprint

    fun afterLeaveHint(
        leftScene: Boolean,
        goal: ShotGoal,
        substituteKind: GapSubstituteKind,
        substitutes: List<RemedySubstitute>
    ): String {
        if (!leftScene) return ""
        return when {
            substitutes.isNotEmpty() && substituteKind.hasProjectAsset -> {
                val kinds = substitutes.map { it.kind.label }.distinct().joinToString(" / ")
                "已离开现场 · 优先用本项目真实${kinds}替代" +
                    (if (substitutes.any { it.kind == RemedyMediaKind.PHOTO }) "（照片替代视频会明确标注类型）" else "")
            }
            goal.purpose == NarrativePurpose.TALKING && goal.size == null ->
                "已离开现场 · 可后录口述说明（非画面证据，保留待核对）"
            else ->
                "已离开现场 · 无可用替代：可口述说明或删掉无法支撑的断言（均不算已拍，保留待核对）"
        }
    }

    fun classifySubstituteKind(goal: ShotGoal, substitutes: List<RemedySubstitute>): GapSubstituteKind {
        val kinds = substitutes.map { it.kind }.toSet()
        return when {
            RemedyMediaKind.VIDEO in kinds -> GapSubstituteKind.PROJECT_VIDEO
            RemedyMediaKind.AUDIO in kinds && goal.purpose == NarrativePurpose.TALKING -> GapSubstituteKind.PROJECT_AUDIO
            RemedyMediaKind.PHOTO in kinds -> GapSubstituteKind.PROJECT_PHOTO
            goal.purpose == NarrativePurpose.TALKING && goal.size == null -> GapSubstituteKind.ORAL_FALLBACK
            else -> GapSubstituteKind.NONE
        }
    }

    /** 本项目真实素材类型：AI 风格化 / 路线插页不算真实素材；照片为 PHOTO_MOTION（静态照片动态运镜）。 */
    fun realKindOf(clip: ClipEntity): RemedyMediaKind? {
        if (clip.isAiStylized || clip.mediaSourceType == "AI_STYLIZED" || clip.mediaSourceType == "ROUTE_INTERSTITIAL") {
            return null
        }
        val ext = clip.filePath.substringAfterLast('.', "").lowercase(Locale.US)
        return when {
            clip.mediaSourceType == "PHOTO_MOTION" -> RemedyMediaKind.PHOTO
            ext in AUDIO_EXTENSIONS -> RemedyMediaKind.AUDIO
            clip.mediaSourceType == "CAMERA_VIDEO" || clip.mediaSourceType == "GALLERY_VIDEO" || ext in VIDEO_EXTENSIONS ->
                RemedyMediaKind.VIDEO
            clip.voiceNote.isNotBlank() -> RemedyMediaKind.ORAL
            else -> null
        }
    }

    private fun resolvedKindOf(clip: ClipEntity): RemedyMediaKind =
        realKindOf(clip) ?: RemedyMediaKind.ORAL

    /** 照片只用于远景 / 环境类分镜（且必须由用户试看确认）；视频用于画面类分镜；录音只用于口述类分镜。 */
    fun eligibleSubstitute(kind: RemedyMediaKind, goal: ShotGoal, clip: ClipEntity): Boolean = when (kind) {
        RemedyMediaKind.PHOTO -> goal.size == ShotSize.WIDE
        RemedyMediaKind.VIDEO -> goal.size != null || goal.purpose == NarrativePurpose.TRANSITION ||
            goal.purpose == NarrativePurpose.INTERACTION ||
            (goal.purpose == NarrativePurpose.TALKING && clip.voiceNote.isNotBlank())
        RemedyMediaKind.AUDIO -> goal.purpose == NarrativePurpose.TALKING && goal.size == null
        RemedyMediaKind.ORAL -> false
    }

    /**
     * 素材有效区间（毫秒半开 [startMs, endMs) + 区间来源）：优先使用任务卡 05 的有效区间
     * （手动锁定 → 已确认应用 → 有证据时的稳定推荐区间），否则取片段当前有效裁剪窗口。
     * 不越界、不修改任何文件或记录。任务卡 09 直接复用本函数取得试看 / 草稿裁剪区间。
     */
    fun effectiveMaterialWindowMs(
        clip: ClipEntity,
        record: StableRangeRecord?,
        cues: List<SubtitleCueEntity>
    ): MaterialWindow {
        val range = ShotGoalEngine.effectiveRange(clip)
        val rawStart = range.first
        val rawEnd = (range.last + 1).coerceAtLeast(rawStart)
        if (record == null) return MaterialWindow(rawStart, rawEnd, RANGE_SOURCE_CURRENT_TRIM)
        val duration = clip.durationMs.coerceAtLeast(0L)
        record.manualLock?.let { lock ->
            val s = lock.startMs.coerceIn(0L, duration)
            val e = lock.endMs.coerceIn(s, duration)
            if (e - s >= 500L) return MaterialWindow(s, e, RANGE_SOURCE_MANUAL_LOCK)
        }
        record.applied?.let { applied ->
            val s = applied.startMs.coerceIn(0L, duration)
            val e = applied.endMs.coerceIn(s, duration)
            if (e - s >= 500L) return MaterialWindow(s, e, RANGE_SOURCE_APPLIED)
        }
        if (record.evidence != null) {
            runCatching {
                val decision = StableRangeSelector.evaluate(
                    StableRangeContexts.buildInput(clip, cues, record, wholeSource = true, ignoreTrim = true),
                    record.evidence
                )
                decision.selected?.takeIf { decision.available }?.let { selected ->
                    val s = selected.startMs.coerceIn(0L, duration)
                    val e = selected.endMs.coerceIn(s, duration)
                    if (e > s) return MaterialWindow(s, e, RANGE_SOURCE_STABLE_RECOMMENDED)
                }
            }
        }
        return MaterialWindow(rawStart, rawEnd, RANGE_SOURCE_CURRENT_TRIM)
    }

    /**
     * 素材有效时长（毫秒）：[effectiveMaterialWindowMs] 的时长部分，保持任务卡 06 判定口径不变。
     */
    fun effectiveMaterialDurationMs(
        clip: ClipEntity,
        record: StableRangeRecord?,
        cues: List<SubtitleCueEntity>
    ): Long = effectiveMaterialWindowMs(clip, record, cues).durationMs

    fun formatSeconds(ms: Long): String = String.format(Locale.US, "%.1f", ms.coerceAtLeast(0L) / 1000.0)

    private fun kindLabel(kind: RemedyMediaKind, durationMs: Long): String = when (kind) {
        RemedyMediaKind.PHOTO -> "照片 · 动态运镜（${formatSeconds(durationMs)} 秒）"
        RemedyMediaKind.VIDEO -> "视频（${formatSeconds(durationMs)} 秒）"
        RemedyMediaKind.AUDIO -> "录音（${formatSeconds(durationMs)} 秒）"
        RemedyMediaKind.ORAL -> "原话 / 口述"
    }

    private fun pendingConfirmNote(candidate: ClipEntity, taskId: String?): String {
        val kind = realKindOf(candidate)
        val kindText = when (kind) {
            RemedyMediaKind.PHOTO -> "照片（动态运镜，照片替代视频，非实拍视频）"
            RemedyMediaKind.VIDEO -> "视频"
            RemedyMediaKind.AUDIO -> "录音"
            else -> "素材"
        }
        val taskText = taskId?.takeIf { it.isNotBlank() }?.let { " · 任务标识 $it" } ?: ""
        return "补拍 / 已选${kindText}已入库（片段 #${candidate.id}$taskText）；仅在你确认关系后才消除缺口，未确认前仍算缺口。"
    }

    private fun resolvedSummary(kind: RemedyMediaKind?, inEdit: Boolean, viaRemedy: Boolean): String {
        val kindText = when (kind) {
            RemedyMediaKind.PHOTO -> "照片替代视频（静态照片动态运镜，非实拍视频）"
            RemedyMediaKind.VIDEO -> "视频"
            RemedyMediaKind.AUDIO -> "录音"
            RemedyMediaKind.ORAL -> "口述 / 原话（非画面证据，保留待核对）"
            null -> "已确认素材"
        }
        val editText = if (inEdit) "已入剪" else "未入剪，不要求重拍"
        return "已确认 · $kindText · $editText" + if (viaRemedy) " · 本次补救确认" else ""
    }

    private fun summaryLine(
        report: PostShootGapReport,
        open: Int,
        pending: Int,
        deferred: Int,
        candidates: Int,
        allComplete: Boolean
    ): String = when {
        report.items.isEmpty() -> "尚未生成分镜槽位，请先创建拍摄意图。"
        allComplete -> "全部 ${report.totalSlots} 个分镜目标已确认（已入剪 ${report.inEditSlots}），无必需缺口。"
        report.missingItems.isEmpty() -> buildString {
            append("必需目标均已有可用素材")
            if (candidates > 0) append("（其中 $candidates 个旧素材仅作候选，不要求重拍，可试看确认）")
            append("；可直接剪辑。")
        }
        else -> buildString {
            append("必需缺口 ${report.missingItems.size} 项（待处理 $open · 已暂缓 $deferred，均不算已拍）")
            if (pending > 0) append(" · 另有 $pending 项已录 / 已选待你确认（确认前仍算缺口）")
            append(" · 目标已确认 ${report.confirmedSlots}/${report.totalSlots} · 已入剪 ${report.inEditSlots} · 有素材 ${report.coveredSlots}")
        }
    }

    /**
     * 实质性缺口指纹：只随「必需缺口本身」变化——新增 / 消除缺口、缺失↔低画质变化、替代素材出现、
     * 补拍候选入库或确认；跳过 / 稍后 / 口述 / 删断言不改变它（界面在弹窗可见期间同步已读指纹）。
     */
    private fun fingerprint(
        report: PostShootGapReport,
        open: List<RemedyEntry>,
        pending: List<RemedyEntry>,
        deferred: List<RemedyEntry>
    ): String {
        val bySlot = (open + pending + deferred).associateBy { it.slotId }
        val parts = ArrayList<String>()
        report.items.filter { it.status != SlotGapStatus.COVERED }.sortedBy { it.slotId }.forEach { item ->
            val entry = bySlot[item.slotId]
            val substitute = entry?.substituteKind?.name ?: GapSubstituteKind.NONE.name
            val pendingClip = entry?.pendingClipId ?: 0L
            parts += "g:${item.slotId}:${item.status.name}:$substitute:$pendingClip"
        }
        pending.filter { entry -> report.items.none { it.slotId == entry.slotId && it.status != SlotGapStatus.COVERED } }
            .sortedBy { it.slotId }
            .forEach { entry -> parts += "p:${entry.slotId}:${entry.pendingClipId ?: 0L}" }
        return if (parts.isEmpty()) "remedy-v1#none" else "remedy-v1#" + parts.joinToString("|")
    }

    private fun sentencesOf(text: String): List<String> =
        text.split(Regex("[。！？；\\n\\r]+"))
            .map { it.trim().trim('，', ',', '、', ' ', '　') }
            .filter { it.length in 4..80 }

    /** 从分镜标题提取检索词：完整片段 + 2 字滑窗（用于把场记 / 事实中的相关句子与断言找出来）。 */
    fun titleKeywords(title: String): List<String> {
        val clean = title.trim()
        if (clean.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        Regex("[\\p{IsHan}A-Za-z0-9]{2,}").findAll(clean).forEach { match ->
            val seg = match.value
            if (seg.length >= 2) out += seg
            if (seg.length > 2) {
                for (i in 0..seg.length - 2) {
                    val bigram = seg.substring(i, i + 2)
                    if (bigram.length == 2 && bigram !in STOP_BIGRAMS) out += bigram
                }
            }
        }
        return out.filter { it.length >= 2 }.toList()
    }
}
