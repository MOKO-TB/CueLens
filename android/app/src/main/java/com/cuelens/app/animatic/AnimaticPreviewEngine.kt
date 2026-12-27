package com.cuelens.app.animatic

import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.model.ShotGoal
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.remedy.GapAfterLeave
import com.cuelens.app.remedy.LeaveRemedyCopy
import com.cuelens.app.remedy.LeaveRemedyEngine
import com.cuelens.app.remedy.LeaveRemedyPlan
import com.cuelens.app.remedy.MaterialWindow
import com.cuelens.app.remedy.RemedyEntry
import com.cuelens.app.remedy.RemedyEntryState
import com.cuelens.app.remedy.RemedyMediaKind
import com.cuelens.app.remedy.RemedyResolved
import com.cuelens.app.remedy.RemedySubstitute
import java.util.Locale

/**
 * 任务卡 09 · 用已拍素材试看，还剩 30 秒该拍什么（纯 Kotlin 规则引擎，可 JVM 单测，离线、确定性、不采集定位）。
 *
 * 单一事实来源：
 * - 分镜状态 / 缺口 / 排序 / 估计拍摄秒数全部来自任务卡 06 的 [LeaveRemedyPlan]；
 * - 有效区间 / 有效时长来自任务卡 05（[LeaveRemedyEngine.effectiveMaterialWindowMs]，已写入 06 的 resolve / substitute 字段）；
 * - 试看序列只是把 [LeaveRemedyPlan] 按分镜顺序映射为「已确认真实素材 / 待选候选 / 临时文字占位」，
 *   不修改任何片段、时间线、事实或完成率；
 * - 预算建议只读 [LeaveRemedyPlan.openEntries] 与每条已计算好的 estimatedShootSeconds，不另算一套优先级；
 * - 生成草稿只收 [AnimaticItemKind.REAL] 且未被试看跳过的项；占位 / 候选 / 等待确认项永远不会进入草稿。
 */
object AnimaticPreviewEngine {

    internal data class Input(
        val projectId: Long,
        val projectTitle: String,
        val isDemoData: Boolean,
        val plan: LeaveRemedyPlan,
        val slots: List<ShotSlotEntity>,
        val clips: List<ClipEntity>,
        val session: AnimaticSession = AnimaticSession(projectId),
        val stableRecords: Map<String, StableRangeRecord> = emptyMap(),
        val subtitleCues: List<SubtitleCueEntity> = emptyList(),
        /** S04：收工倒计时快照（纯内存、单调时钟注入；默认未开始，静态模式完全不变）。 */
        val countdown: AnimaticCountdownSnapshot = AnimaticCountdownSnapshot(projectId = 0L),
        /** 本次构建时注入的单调时钟毫秒值，仅用于实时剩余显示；建议只读快照里的结算值。 */
        val nowMonoMs: Long = 0L
    )

    // ------------------------------------------------------------------
    // 入口：一次构建试看序列 + 现有剪辑稿比较 + 预算建议 + 草稿计划
    // ------------------------------------------------------------------

    internal fun build(input: Input): AnimaticPreview {
        val plan = input.plan
        val clips = input.clips
        val clipById = clips.associateBy { it.id }
        val slotById = input.slots.associateBy { it.id }
        val sortedSlots = input.slots.sortedWith(compareBy({ it.orderIndex }, { it.id }))
        val session = input.session.normalizedFor(input.projectId).let { s ->
            s.copy(budgetSeconds = if (s.budgetSeconds > 0) s.budgetSeconds else AnimaticCopy.DEFAULT_BUDGET_SECONDS)
        }
        val resolvedBySlot = plan.resolved.associateBy { it.slotId }
        val offerBySlot = plan.candidateOffers.associateBy { it.slotId }
        val entryBySlot = (plan.openEntries + plan.pendingEntries + plan.deferredEntries).associateBy { it.slotId }

        val resolvedClipIds = plan.resolved.mapNotNull { it.clipId }.toSet()
        val offerClipIds = plan.candidateOffers.flatMap { offer -> offer.substitutes.map { it.clipId } }.toSet()
        val pendingClipIds = plan.pendingEntries.mapNotNull { it.pendingClipId }.toSet()
        val editUnlinkedClipIds = clips.filter { it.includeInEdit && it.id !in resolvedClipIds && LeaveRemedyEngine.realKindOf(it) != null }
            .map { it.id }
            .toSet()
        fun swapPickedByOther(slotId: Long): Set<Long> =
            session.swapPreview.filterKeys { it != slotId }.values.toSet()

        val claimedClipTitles = HashMap<Long, String>()
        var duplicateGuardCount = 0

        fun swapOptionOf(sub: RemedySubstitute): AnimaticSwapOption {
            val window = if (sub.effectiveEndMs > sub.effectiveStartMs) {
                MaterialWindow(sub.effectiveStartMs, sub.effectiveEndMs, LeaveRemedyEngine.RANGE_SOURCE_CURRENT_TRIM)
            } else {
                LeaveRemedyEngine.effectiveMaterialWindowMs(
                    clip = sub.clip,
                    record = input.stableRecords[sub.clip.filePath],
                    cues = input.subtitleCues
                )
            }
            return AnimaticSwapOption(
                clipId = sub.clipId,
                clip = clipById[sub.clipId] ?: sub.clip,
                kind = sub.kind,
                kindLabel = sub.kindLabel,
                relationLabel = sub.relationLabel,
                sourceLabel = sub.sourceLabel,
                effectiveStartMs = window.startMs,
                effectiveEndMs = window.endMs,
                effectiveDurationMs = window.durationMs,
                ownMaterial = sub.ownMaterial
            )
        }

        fun swapOptionsOf(slotId: Long, subs: List<RemedySubstitute>): List<AnimaticSwapOption> {
            val pickedByOther = swapPickedByOther(slotId)
            return subs.filter { it.clipId !in pickedByOther }.map(::swapOptionOf)
        }

        /** 为已确认 / 兜底分镜计算可选换片（只列本项目真实、可用、符合 06 替代规则且未被其它分镜占用的素材）。 */
        fun realSwapOptionsFor(slotId: Long, goal: ShotGoal, currentClipId: Long?): List<AnimaticSwapOption> {
            val excluded = resolvedClipIds + offerClipIds + pendingClipIds + editUnlinkedClipIds + swapPickedByOther(slotId)
            data class Scored(val score: Int, val option: AnimaticSwapOption, val capturedAt: Long)
            val scored = ArrayList<Scored>()
            for (clip in clips) {
                if (clip.id == currentClipId || clip.id in excluded) continue
                val kind = LeaveRemedyEngine.realKindOf(clip) ?: continue
                if (!ShotGoalEngine.isUsable(clip)) continue
                if (clip.slotId != null && clip.slotId != slotId) continue
                if (!LeaveRemedyEngine.eligibleSubstitute(kind, goal, clip)) continue
                val window = LeaveRemedyEngine.effectiveMaterialWindowMs(clip, input.stableRecords[clip.filePath], input.subtitleCues)
                if (window.isEmpty) continue
                val matchesTarget = runCatching { goal.matches(ShotGoalEngine.profileOf(clip)) }.getOrDefault(false)
                var score = 0
                if (matchesTarget) score += 30
                if (kind == RemedyMediaKind.VIDEO) score += 12
                if (kind == RemedyMediaKind.PHOTO && goal.size == com.cuelens.app.model.ShotSize.WIDE) score += 20
                val relation = when (kind) {
                    RemedyMediaKind.PHOTO -> LeaveRemedyCopy.PHOTO_REPLACES_VIDEO
                    RemedyMediaKind.VIDEO -> "本项目真实视频（换片预览，需你确认）"
                    RemedyMediaKind.AUDIO -> "本项目真实录音（换片预览，需你确认）"
                    RemedyMediaKind.ORAL -> "原话 / 口述（非画面证据）"
                }
                val source = when {
                    clip.mediaSourceType == "PHOTO_MOTION" -> "本项目真实照片（相册导入）"
                    clip.mediaSourceType == "GALLERY_VIDEO" -> "本项目真实视频（相册导入）"
                    clip.mediaSourceType == "CAMERA_VIDEO" -> "本项目相机实拍视频"
                    kind == RemedyMediaKind.AUDIO -> "本项目真实录音"
                    else -> "本机素材"
                }
                scored += Scored(
                    score = score,
                    capturedAt = clip.capturedAt,
                    option = AnimaticSwapOption(
                        clipId = clip.id,
                        clip = clip,
                        kind = kind,
                        kindLabel = mediaKindLabel(kind, window.durationMs),
                        relationLabel = relation,
                        sourceLabel = source,
                        effectiveStartMs = window.startMs,
                        effectiveEndMs = window.endMs,
                        effectiveDurationMs = window.durationMs,
                        ownMaterial = clip.id in resolvedClipIds
                    )
                )
            }
            return scored.sortedWith(
                compareByDescending<Scored> { it.score }
                    .thenByDescending { it.option.effectiveDurationMs }
                    .thenByDescending { it.capturedAt }
                    .thenByDescending { it.option.clipId }
            ).map { it.option }
        }

        /** 由会话里的换片预览生成临时 SwapPreview；素材不存在 / AI 素材时返回 null（忽略该预览，不报错）。 */
        fun resolveSwapPreview(
            slotId: Long,
            pickedClipId: Long?,
            replacesConfirmed: Boolean,
            options: List<AnimaticSwapOption>
        ): AnimaticSwapPreview? {
            if (pickedClipId == null) return null
            val clip = clipById[pickedClipId] ?: return null
            val kind = LeaveRemedyEngine.realKindOf(clip) ?: return null
            if (clip.isAiStylized || clip.mediaSourceType == "AI_STYLIZED" || clip.mediaSourceType == "ROUTE_INTERSTITIAL") return null
            val option = options.firstOrNull { it.clipId == pickedClipId }
            val window = if (option != null && option.effectiveEndMs > option.effectiveStartMs) {
                MaterialWindow(option.effectiveStartMs, option.effectiveEndMs, LeaveRemedyEngine.RANGE_SOURCE_CURRENT_TRIM)
            } else {
                LeaveRemedyEngine.effectiveMaterialWindowMs(clip, input.stableRecords[clip.filePath], input.subtitleCues)
            }
            val relation = option?.relationLabel ?: when (kind) {
                RemedyMediaKind.PHOTO -> LeaveRemedyCopy.PHOTO_REPLACES_VIDEO
                RemedyMediaKind.VIDEO -> "本项目真实视频（换片预览，需你确认）"
                RemedyMediaKind.AUDIO -> "本项目真实录音（换片预览，需你确认）"
                RemedyMediaKind.ORAL -> "原话 / 口述（非画面证据）"
            }
            val source = option?.sourceLabel ?: when {
                clip.mediaSourceType == "PHOTO_MOTION" -> "本项目真实照片（相册导入）"
                clip.mediaSourceType == "GALLERY_VIDEO" -> "本项目真实视频（相册导入）"
                clip.mediaSourceType == "CAMERA_VIDEO" -> "本项目相机实拍视频"
                kind == RemedyMediaKind.AUDIO -> "本项目真实录音"
                else -> "本机素材"
            }
            return AnimaticSwapPreview(
                slotId = slotId,
                clipId = clip.id,
                clip = clip,
                startMs = window.startMs,
                endMs = window.endMs,
                durationMs = window.durationMs,
                relationLabel = relation,
                sourceLabel = source,
                kindLabel = if (replacesConfirmed) "换片预览（确认后替换当前已确认真实素材）" else "待选 · 换片预览（未确认，不写入草稿）",
                replacesConfirmed = replacesConfirmed
            )
        }

        fun buildResolvedItem(slot: ShotSlotEntity, resolved: RemedyResolved, sequenceIndex: Int): AnimaticPreviewItem? {
            val clipId = resolved.clipId ?: return null
            val clip = clipById[clipId] ?: return null
            val reused = resolved.reused
            val otherTitle = claimedClipTitles[clipId]
            if (otherTitle != null && !reused) {
                // 防御：同一段素材未被明确复用时不自动重复填满第二个分镜。
                duplicateGuardCount += 1
                val goal = resolved.goal
                val estimate = LeaveRemedyEngine.estimatedShootSeconds(goal)
                val goalLabel = goal.shortLabel
                return AnimaticPreviewItem(
                    slotId = slot.id,
                    orderIndex = slot.orderIndex,
                    sequenceIndex = sequenceIndex,
                    title = slot.title,
                    shotType = resolved.goal.legacy.name,
                    goalLabel = goalLabel,
                    kind = AnimaticItemKind.PLACEHOLDER,
                    kindLabel = AnimaticCopy.GAP_LABEL,
                    gapSlot = true,
                    placeholderText = AnimaticCopy.placeholderDuplicateText(slot.title, otherTitle, clipId),
                    gapStateLabel = "需明确复用",
                    estimatedShootSeconds = estimate,
                    estimatedTimeLabel = LeaveRemedyEngine.estimatedTimeLabel(goal, estimate),
                    canShoot = !plan.leftScene,
                    swapOptions = realSwapOptionsFor(slot.id, goal, null)
                )
            }
            if (otherTitle == null) claimedClipTitles[clipId] = slot.title
            val start = resolved.effectiveStartMs
            val end = resolved.effectiveEndMs
            val duration = if (end > start) end - start else 0L
            val swapOptions = realSwapOptionsFor(slot.id, resolved.goal, clipId)
            // 换片预览已经在确认后成为该分镜的真实素材时，不再显示「待确认换片」横幅（会话里可能残留旧选择）。
            val pickedId = session.swapPreview[slot.id]?.takeIf { it != clipId }
            val swapPreview = resolveSwapPreview(slot.id, pickedId, replacesConfirmed = true, options = swapOptions)
            val mediaNote = when {
                resolved.mediaKind == RemedyMediaKind.PHOTO -> LeaveRemedyCopy.PHOTO_REPLACES_VIDEO
                resolved.reused -> "用户明确复用的真实素材"
                else -> ""
            }
            return AnimaticPreviewItem(
                slotId = slot.id,
                orderIndex = slot.orderIndex,
                sequenceIndex = sequenceIndex,
                title = slot.title,
                shotType = resolved.goal.legacy.name,
                goalLabel = resolved.goal.shortLabel,
                kind = AnimaticItemKind.REAL,
                kindLabel = AnimaticCopy.REAL_LABEL,
                gapSlot = false,
                clipId = clipId,
                clip = clip,
                effectiveStartMs = start,
                effectiveEndMs = end,
                realDurationMs = duration,
                rangeSourceLabel = resolved.rangeSourceLabel,
                inEdit = resolved.inEdit,
                mediaNote = mediaNote,
                swapOptions = swapOptions,
                swapPreview = swapPreview
            )
        }

        fun buildOfferItem(slot: ShotSlotEntity, offer: com.cuelens.app.remedy.RemedyCandidateOffer, sequenceIndex: Int): AnimaticPreviewItem {
            val allOptions = swapOptionsOf(slot.id, offer.substitutes)
            val pickedId = session.swapPreview[slot.id]
            val defaultOption = allOptions.firstOrNull()
            val swapPreview = if (pickedId != null) resolveSwapPreview(slot.id, pickedId, replacesConfirmed = false, options = allOptions) else null
            val chosen: AnimaticSwapOption? = when {
                swapPreview != null -> allOptions.firstOrNull { it.clipId == swapPreview.clipId } ?: AnimaticSwapOption(
                    clipId = swapPreview.clipId,
                    clip = swapPreview.clip,
                    kind = swapPreview.clip?.let { LeaveRemedyEngine.realKindOf(it) },
                    kindLabel = mediaKindLabel(swapPreview.clip?.let { LeaveRemedyEngine.realKindOf(it) } ?: RemedyMediaKind.VIDEO, swapPreview.durationMs),
                    relationLabel = swapPreview.relationLabel,
                    sourceLabel = swapPreview.sourceLabel,
                    effectiveStartMs = swapPreview.startMs,
                    effectiveEndMs = swapPreview.endMs,
                    effectiveDurationMs = swapPreview.durationMs
                )
                pickedId != null -> null // 会话里的换片素材失效：退回默认候选
                else -> defaultOption
            }
            val candidateClip = chosen?.clip ?: chosen?.clipId?.let(clipById::get)
            val start = chosen?.effectiveStartMs ?: 0L
            val end = chosen?.effectiveEndMs ?: 0L
            val duration = if (end > start) end - start else 0L
            val goal = ShotGoalEngine.goalOf(slot)
            val estimate = LeaveRemedyEngine.estimatedShootSeconds(goal)
            return AnimaticPreviewItem(
                slotId = slot.id,
                orderIndex = slot.orderIndex,
                sequenceIndex = sequenceIndex,
                title = slot.title,
                shotType = goal.legacy.name,
                goalLabel = goal.shortLabel,
                kind = AnimaticItemKind.CANDIDATE,
                kindLabel = if (swapPreview != null) "待选 · 换片预览（未确认，不写入草稿）" else AnimaticCopy.CANDIDATE_LABEL,
                gapSlot = false,
                candidateClipId = chosen?.clipId,
                candidateClip = candidateClip,
                candidateStartMs = start,
                candidateEndMs = end,
                candidateDurationMs = duration,
                candidateRelation = chosen?.relationLabel?.takeIf { it.isNotBlank() }
                    ?: "已有候选素材待确认（不算缺口、不要求重拍）",
                candidateSourceLabel = chosen?.sourceLabel.orEmpty(),
                swappedByUser = swapPreview != null,
                entry = null,
                estimatedShootSeconds = estimate,
                estimatedTimeLabel = LeaveRemedyEngine.estimatedTimeLabel(goal, estimate),
                afterLeaveHint = "",
                swapOptions = allOptions,
                swapPreview = swapPreview,
                canShoot = false,
                canConfirmCandidate = chosen?.clipId != null
            )
        }

        fun buildEntryItem(slot: ShotSlotEntity, entry: RemedyEntry, sequenceIndex: Int): AnimaticPreviewItem {
            val goal = entry.goal
            val pendingConfirm = entry.state == RemedyEntryState.PENDING_CONFIRM
            val pendingClip = entry.pendingClipId?.let(clipById::get) ?: entry.pendingClip
            val swapOptions = swapOptionsOf(slot.id, entry.substitutes)
            val pickedId = session.swapPreview[slot.id]
            val swapPreview = if (pickedId != null) resolveSwapPreview(slot.id, pickedId, replacesConfirmed = false, options = swapOptions) else null
            val canShoot = entry.state == RemedyEntryState.OPEN && !plan.leftScene

            if (swapPreview != null) {
                // 临时换片预览：缺口仍算缺口（gapSlot = true），但在试看里以「待选」试看所选素材；未确认不写入草稿。
                val option = swapOptions.firstOrNull { it.clipId == swapPreview.clipId }
                val clip = swapPreview.clip ?: clipById[swapPreview.clipId]
                return AnimaticPreviewItem(
                    slotId = slot.id,
                    orderIndex = slot.orderIndex,
                    sequenceIndex = sequenceIndex,
                    title = slot.title,
                    shotType = goal.legacy.name,
                    goalLabel = goal.shortLabel,
                    kind = AnimaticItemKind.CANDIDATE,
                    kindLabel = "待选 · 换片预览（未确认，不写入草稿）",
                    gapSlot = true,
                    candidateClipId = swapPreview.clipId,
                    candidateClip = clip,
                    candidateStartMs = swapPreview.startMs,
                    candidateEndMs = swapPreview.endMs,
                    candidateDurationMs = swapPreview.durationMs,
                    candidateRelation = option?.relationLabel ?: swapPreview.relationLabel,
                    candidateSourceLabel = option?.sourceLabel ?: swapPreview.sourceLabel,
                    swappedByUser = true,
                    placeholderText = "",
                    gapStateLabel = entry.stateLabel,
                    pendingConfirm = pendingConfirm,
                    entry = entry,
                    pendingClipId = entry.pendingClipId,
                    pendingClip = pendingClip,
                    estimatedShootSeconds = entry.estimatedShootSeconds,
                    estimatedTimeLabel = entry.estimatedTimeLabel,
                    necessityLabel = entry.necessity.label,
                    afterLeaveLabel = entry.afterLeave.label,
                    substituteKindLabel = entry.substituteKind.label,
                    afterLeaveHint = entry.afterLeaveHint,
                    reasonLine = entry.reasonLine,
                    swapOptions = swapOptions,
                    swapPreview = swapPreview,
                    canShoot = canShoot,
                    canConfirmCandidate = true
                )
            }

            val placeholderText = when {
                pendingConfirm -> AnimaticCopy.placeholderPendingText(slot.title)
                entry.state == RemedyEntryState.OPEN -> AnimaticCopy.placeholderGapText(
                    title = slot.title,
                    detail = if (entry.engineStatus == SlotGapStatus.LOW_QUALITY) "已有素材但画质偏低，待改善" else null
                )
                else -> AnimaticCopy.placeholderDeferredText(slot.title, entry.stateLabel)
            }
            val pendingStart = if (pendingConfirm) entry.pendingEffectiveStartMs else 0L
            val pendingEnd = if (pendingConfirm) entry.pendingEffectiveEndMs else 0L
            return AnimaticPreviewItem(
                slotId = slot.id,
                orderIndex = slot.orderIndex,
                sequenceIndex = sequenceIndex,
                title = slot.title,
                shotType = goal.legacy.name,
                goalLabel = goal.shortLabel,
                kind = AnimaticItemKind.PLACEHOLDER,
                kindLabel = if (pendingConfirm) "占位 · 已录待确认（确认前仍算缺口）" else AnimaticCopy.GAP_LABEL,
                gapSlot = true,
                // 待确认候选的有效区间放在 effectiveStart/End，仅供播放器临时裁剪；realDurationMs 仍为 0（不算实拍）。
                effectiveStartMs = pendingStart,
                effectiveEndMs = pendingEnd,
                candidateClipId = entry.pendingClipId,
                candidateClip = pendingClip,
                candidateStartMs = pendingStart,
                candidateEndMs = pendingEnd,
                candidateDurationMs = if (pendingEnd > pendingStart) pendingEnd - pendingStart else 0L,
                candidateRelation = if (pendingConfirm) "已录补拍候选（待确认）" else "",
                candidateSourceLabel = if (pendingConfirm) "补拍候选已入库，尚未确认" else "",
                placeholderText = placeholderText,
                gapStateLabel = entry.stateLabel,
                pendingConfirm = pendingConfirm,
                entry = entry,
                pendingClipId = entry.pendingClipId,
                pendingClip = pendingClip,
                estimatedShootSeconds = entry.estimatedShootSeconds,
                estimatedTimeLabel = entry.estimatedTimeLabel,
                necessityLabel = entry.necessity.label,
                afterLeaveLabel = entry.afterLeave.label,
                substituteKindLabel = entry.substituteKind.label,
                afterLeaveHint = entry.afterLeaveHint,
                reasonLine = entry.reasonLine,
                swapOptions = swapOptions,
                canShoot = canShoot,
                canConfirmCandidate = pendingConfirm && entry.pendingClipId != null && pendingClip != null
            )
        }

        fun buildFallbackItem(slot: ShotSlotEntity, sequenceIndex: Int): AnimaticPreviewItem {
            val goal = ShotGoalEngine.goalOf(slot)
            val estimate = LeaveRemedyEngine.estimatedShootSeconds(goal)
            return AnimaticPreviewItem(
                slotId = slot.id,
                orderIndex = slot.orderIndex,
                sequenceIndex = sequenceIndex,
                title = slot.title,
                shotType = goal.legacy.name,
                goalLabel = goal.shortLabel,
                kind = AnimaticItemKind.PLACEHOLDER,
                kindLabel = AnimaticCopy.GAP_LABEL,
                gapSlot = true,
                placeholderText = AnimaticCopy.placeholderFallbackText(slot.title),
                gapStateLabel = "尚未确认",
                estimatedShootSeconds = estimate,
                estimatedTimeLabel = LeaveRemedyEngine.estimatedTimeLabel(goal, estimate),
                necessityLabel = "必需（完全缺失）",
                afterLeaveLabel = if (goal.purpose == com.cuelens.app.model.NarrativePurpose.TALKING && goal.size == null) {
                    GapAfterLeave.CAN_RECORD_LATER.label
                } else GapAfterLeave.CANNOT_RESHOOT.label,
                substituteKindLabel = "无可用替代",
                swapOptions = realSwapOptionsFor(slot.id, goal, null),
                canShoot = !plan.leftScene
            )
        }

        // ----- 1) 分镜顺序生成试看项（先按分镜顺序决定素材归属 / 防重复，再按会话重排） -----
        val baseItems = sortedSlots.mapIndexed { idx, slot ->
            val resolved = resolvedBySlot[slot.id]
            val offer = offerBySlot[slot.id]
            val entry = entryBySlot[slot.id]
            when {
                resolved != null -> buildResolvedItem(slot, resolved, idx + 1)
                    ?: buildEntryItem(slot, entry ?: fallbackEntry(slot, plan), idx + 1)
                offer != null -> buildOfferItem(slot, offer, idx + 1)
                entry != null -> buildEntryItem(slot, entry, idx + 1)
                else -> buildFallbackItem(slot, idx + 1)
            }
        }

        val manualRank = session.manualOrder.withIndex().associate { (rank, slotId) -> slotId to rank }
        val orderedBase = baseItems.sortedWith(
            compareBy<AnimaticPreviewItem>(
                { manualRank[it.slotId] ?: Int.MAX_VALUE },
                { it.orderIndex },
                { it.slotId }
            )
        )
        val items = orderedBase.mapIndexed { idx, item ->
            item.copy(
                sequenceIndex = idx + 1,
                skipped = item.slotId in session.skippedSlotIds,
                pinned = item.slotId == session.pinnedSlotId
            )
        }
        val activeSlotId = session.activeSlotId?.takeIf { id -> items.any { it.slotId == id } }
            ?: items.firstOrNull()?.slotId

        // ----- 2) 统计：实拍时长 / 缺口数 / 估计补拍时间 -----
        val realItems = items.filter { it.kind == AnimaticItemKind.REAL }
        val realDurationMs = realItems.sumOf { it.realDurationMs }
        val gapCount = items.count { it.gapSlot }
        val placeholderCount = items.count { it.kind == AnimaticItemKind.PLACEHOLDER }
        val candidateCount = items.count { it.kind == AnimaticItemKind.CANDIDATE }
        val openItems = items.filter { it.gapSlot && (it.entry == null || it.entry.state == RemedyEntryState.OPEN) }
        val openGapCount = openItems.size
        val pendingConfirmCount = items.count { it.pendingConfirm }
        val deferredCount = items.count { it.gapSlot && it.entry?.state?.let { it != RemedyEntryState.OPEN && it != RemedyEntryState.PENDING_CONFIRM } == true }
        val estimatedReshootSeconds = openItems.sumOf { it.estimatedShootSeconds }
        val skippedCount = items.count { it.skipped }
        val estimatedReshootLabel = when {
            estimatedReshootSeconds > 0 ->
                "预计补拍约 $estimatedReshootSeconds 秒（$openGapCount 项）" +
                    if (plan.leftScene) " · 已离场不推荐现场补拍" else ""
            plan.leftScene -> "已离开现场，不推荐现场补拍"
            pendingConfirmCount > 0 -> "有待确认补拍候选 $pendingConfirmCount 项，确认即可无需重拍"
            else -> "无需补拍"
        }
        val summaryLine = if (items.isEmpty()) {
            "尚未生成分镜槽位，暂无可试看序列。"
        } else {
            buildString {
                append("试看序列 ${items.size} 镜：实拍 ${formatSeconds(realDurationMs)} 秒（${realItems.size} 镜）")
                append(" · 待选 $candidateCount")
                append(" · 缺口 $gapCount 处")
                if (placeholderCount != gapCount) append("（其中文字占位 $placeholderCount 处）")
                append(" · $estimatedReshootLabel")
                if (skippedCount > 0) append(" · 试看跳过 $skippedCount 镜")
            }
        }
        val stats = AnimaticStats(
            totalSlots = items.size,
            realCount = realItems.size,
            realDurationMs = realDurationMs,
            candidateCount = candidateCount,
            gapCount = gapCount,
            placeholderCount = placeholderCount,
            openGapCount = openGapCount,
            pendingConfirmCount = pendingConfirmCount,
            deferredCount = deferredCount,
            estimatedReshootSeconds = estimatedReshootSeconds,
            skippedCount = skippedCount,
            pinnedSlotId = session.pinnedSlotId?.takeIf { id -> items.any { it.slotId == id } },
            noConfirmedMaterial = realItems.isEmpty(),
            allComplete = plan.allComplete && items.isNotEmpty() && gapCount == 0,
            summaryLine = summaryLine,
            estimatedReshootLabel = estimatedReshootLabel
        )

        // ----- 3) 现有剪辑稿（实际时间线 includeInEdit，按 timelineOrder）用于比较 -----
        val resolvedByClipId = plan.resolved.mapNotNull { r -> r.clipId?.let { it to r } }.toMap()
        val realKindById = clips.associate { it.id to LeaveRemedyEngine.realKindOf(it) }
        val includedClips = clips.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val editItems = includedClips.mapIndexed { idx, clip ->
            val range = ShotGoalEngine.effectiveRange(clip)
            val start = range.first.coerceAtLeast(0L)
            val end = (range.last + 1).coerceAtLeast(start)
            val resolved = resolvedByClipId[clip.id]
            val legacySlot = clip.slotId?.let(slotById::get)
            val linkedSlot = resolved?.let { slotById[it.slotId] } ?: legacySlot
            val isConfirmed = resolved != null
            val realKind = realKindById[clip.id]
            val note = when {
                clip.userLocked -> "已锁定（生成草稿会保护锁定剪辑）"
                !isConfirmed && realKind == null -> "AI / 过场素材（非真实拍摄）"
                isConfirmed -> "已确认目标 · 已入剪"
                legacySlot != null -> "旧版关联素材（未确认目标）"
                else -> "未确认为分镜目标"
            }
            AnimaticEditItem(
                index = idx + 1,
                clipId = clip.id,
                title = linkedSlot?.title ?: clip.voiceNote.trim().take(12).ifBlank { "片段 #${clip.id}" },
                shotType = clip.shotType,
                startMs = start,
                endMs = end,
                durationMs = (end - start).coerceAtLeast(0L),
                slotId = linkedSlot?.id,
                slotTitle = linkedSlot?.title,
                confirmedForSlot = isConfirmed,
                userLocked = clip.userLocked,
                mediaSourceType = clip.mediaSourceType,
                note = note,
                clip = clip
            )
        }
        val editConfirmedCount = editItems.count { it.confirmedForSlot }
        val editUnconfirmedReal = editItems.filter { !it.confirmedForSlot && realKindById[it.clipId] != null }
        val editLockedCount = editItems.count { it.userLocked }
        val editTotalDurationMs = editItems.sumOf { it.durationMs }
        val editStats = AnimaticEditStats(
            count = editItems.size,
            totalDurationMs = editTotalDurationMs,
            confirmedCount = editConfirmedCount,
            lockedCount = editLockedCount,
            unconfirmedCount = editUnconfirmedReal.size,
            summaryLine = if (editItems.isEmpty()) {
                "现有剪辑稿为空（0 段）。"
            } else {
                "现有剪辑稿 ${editItems.size} 段 · ${formatSeconds(editTotalDurationMs)} 秒 · 已确认目标 $editConfirmedCount 段 · 未确认真实素材 ${editUnconfirmedReal.size} 段 · 锁定 $editLockedCount 段"
            }
        )
        val realNotInEdit = realItems.filter { !it.inEdit }
        val compareLines = if (items.isEmpty()) {
            listOf("尚未生成分镜槽位，暂无可试看序列。")
        } else buildList {
            add("试看序列 ${items.size} 镜：实拍 ${formatSeconds(realDurationMs)} 秒（${realItems.size} 镜）· 待选 $candidateCount · 缺口 $gapCount 处 · $estimatedReshootLabel")
            add("现有剪辑稿 ${editItems.size} 段 · ${formatSeconds(editTotalDurationMs)} 秒 · 已确认目标 $editConfirmedCount 段 · 未确认真实素材 ${editUnconfirmedReal.size} 段 · 锁定 $editLockedCount 段")
            val diff = buildString {
                if (realNotInEdit.isNotEmpty()) {
                    append("已确认真实素材未入剪 ${realNotInEdit.size} 镜（${realNotInEdit.joinToString("、") { it.title }}）")
                }
                if (editUnconfirmedReal.isNotEmpty()) {
                    if (isNotEmpty()) append("；")
                    append("剪辑稿含未确认真实素材 ${editUnconfirmedReal.size} 段（${editUnconfirmedReal.joinToString("、") { it.title }}）")
                }
                if (isEmpty()) append("试看序列与剪辑稿的已确认真实素材一致")
            }
            add("差异：$diff。")
            if (realItems.isEmpty()) {
                add("零素材：试看序列全部为临时文字占位；" + if (editItems.isEmpty()) "现有剪辑稿为空。" else "现有剪辑稿 ${editItems.size} 段。")
            }
            add(AnimaticCopy.PLACEHOLDER_ISOLATION_NOTE)
        }

        val budgetPlan = planBudget(plan, session.budgetSeconds, session.pinnedSlotId)
        val draftPlan = buildDraft(plan, items, clips, input.slots, session)
        // S04：收工倒计时只在用户自愿开始后按结算剩余秒数重算建议；静态 budgetPlan 保持原样。
        val countdownView = AnimaticCountdownEngine.buildView(
            plan = plan,
            session = session,
            items = items,
            editCount = editItems.size,
            countdown = input.countdown,
            nowMonoMs = input.nowMonoMs
        )

        return AnimaticPreview(
            projectId = input.projectId,
            projectTitle = input.projectTitle,
            isDemoData = input.isDemoData,
            leftScene = plan.leftScene,
            session = session,
            activeSlotId = activeSlotId,
            items = items,
            editItems = editItems,
            stats = stats,
            editStats = editStats,
            compareLines = compareLines,
            budgetPlan = budgetPlan,
            draftPlan = draftPlan,
            countdown = countdownView
        )
    }

    private fun fallbackEntry(slot: ShotSlotEntity, plan: LeaveRemedyPlan): RemedyEntry {
        val goal = ShotGoal.parseType(slot.shotType)
        val estimate = LeaveRemedyEngine.estimatedShootSeconds(goal)
        return RemedyEntry(
            slotId = slot.id,
            orderIndex = slot.orderIndex,
            title = slot.title,
            goal = goal,
            guidance = slot.guidance,
            engineStatus = SlotGapStatus.MISSING,
            state = RemedyEntryState.OPEN,
            stateLabel = RemedyEntryState.OPEN.label,
            necessity = com.cuelens.app.remedy.GapNecessity.MISSING_ESSENTIAL,
            afterLeave = GapAfterLeave.CANNOT_RESHOOT,
            substituteKind = com.cuelens.app.remedy.GapSubstituteKind.NONE,
            usableDurationMs = 0L,
            estimatedShootSeconds = estimate,
            estimatedTimeLabel = LeaveRemedyEngine.estimatedTimeLabel(goal, estimate),
            reasonLine = "",
            afterLeaveHint = ""
        )
    }

    // ------------------------------------------------------------------
    // 预算建议：还可拍 15 / 30 / 60 秒，给 1–2 条预算内建议 + 公开依据
    // ------------------------------------------------------------------

    fun planBudget(
        plan: LeaveRemedyPlan,
        budgetSeconds: Int,
        pinnedSlotId: Long? = null
    ): AnimaticBudgetPlan {
        val budget = budgetSeconds.coerceAtLeast(0)
        val options = AnimaticCopy.BUDGET_OPTIONS
        val open = plan.openEntries
        val pendingNote = buildString {
            if (plan.pendingEntries.isNotEmpty()) {
                append("另有 ${plan.pendingEntries.size} 项已录 / 已选待你确认：确认即可，无需重拍（确认前仍算缺口）")
            }
            if (plan.candidateOffers.isNotEmpty()) {
                if (isNotEmpty()) append("；")
                append("有 ${plan.candidateOffers.size} 个候选素材待确认：试看确认关系即可，无需重拍")
            }
        }
        val deferredNote = if (plan.deferredEntries.isNotEmpty()) {
            "已暂缓 / 跳过 / 口述 ${plan.deferredEntries.size} 项（不算已拍，不计入本次补拍建议）"
        } else ""
        val budgetLabel = "还可拍 $budget 秒"
        val minCost = open.minOfOrNull { it.estimatedShootSeconds } ?: 0

        fun emptyPlan(
            reason: String,
            advice: String,
            pinNote: String? = null,
            insufficient: Boolean = false
        ) = AnimaticBudgetPlan(
            budgetSeconds = budget,
            budgetLabel = budgetLabel,
            budgetOptions = options,
            pinnedSlotId = if (pinNote == null) pinnedSlotId?.takeIf { id -> open.any { it.slotId == id } } else null,
            pinNote = pinNote,
            suggestions = emptyList(),
            noSuggestionReason = reason,
            budgetInsufficient = insufficient,
            directEditAdvice = advice,
            pendingNote = pendingNote,
            deferredNote = deferredNote,
            summaryLine = "$budgetLabel：$reason"
        )

        // 1) 已离开现场：不推荐现场补拍（离场成本由用户主动触发，保持离线）。
        if (plan.leftScene) {
            return emptyPlan(
                reason = "已离开现场：不推荐现场补拍；请直接剪辑，并用已有素材 / 口述说明兜底。",
                advice = "已离开现场：没有可现场补拍的镜头，建议直接剪辑。"
            )
        }
        // 2) 没有槽位 / 没有待处理的必填补拍缺口（全完成 / 仅待确认 / 仅暂缓）。
        if (open.isEmpty()) {
            val reason = when {
                plan.totalSlots <= 0 ->
                    "尚未生成分镜槽位，无法给出补拍建议；可直接剪辑或先创建分镜。"
                plan.allComplete -> "全部 ${plan.totalSlots} 个分镜目标已确认，无必需缺口，建议直接剪辑。" +
                    (plan.optionalRetakeTitle?.let { "（可选补拍：$it，不消除必需缺口）" } ?: "")
                else -> "当前没有待处理的必填补拍缺口（待确认 / 已暂缓项不计入现场补拍），建议直接剪辑。"
            }
            return emptyPlan(
                reason = reason,
                advice = "没有合适镜头，建议直接剪辑。"
            )
        }

        val pinEntry = pinnedSlotId?.let { id -> open.firstOrNull { it.slotId == id } }
        val ignoredPinNote = if (pinnedSlotId != null && pinEntry == null) {
            "固定项不在待补拍缺口中（可能已确认 / 已暂缓 / 已换片），已忽略固定。"
        } else null
        val effectivePin = pinEntry?.slotId

        // 固定项本身就超出预算：不推荐超时组合，直接建议改时间或直接剪辑。
        if (pinEntry != null && pinEntry.estimatedShootSeconds > budget) {
            val reason = "预算不足：固定项「${pinEntry.title}」${pinEntry.estimatedTimeLabel}，超过$budgetLabel；请增加可拍时间或取消固定，建议直接剪辑。"
            return AnimaticBudgetPlan(
                budgetSeconds = budget,
                budgetLabel = budgetLabel,
                budgetOptions = options,
                pinnedSlotId = pinEntry.slotId,
                pinNote = null,
                suggestions = emptyList(),
                noSuggestionReason = reason,
                budgetInsufficient = true,
                directEditAdvice = "预算不足：固定项超出预算，没有合适镜头，建议直接剪辑。",
                pendingNote = pendingNote,
                deferredNote = deferredNote,
                summaryLine = "$budgetLabel：$reason"
            )
        }

        fun shotOf(entry: RemedyEntry, priorityIndex: Int, pinned: Boolean = false, usingRealInsteadOfSubstitute: RemedyMediaKind? = null): AnimaticPlannedShot {
            val cost = entry.estimatedShootSeconds
            val target = LeaveRemedyEngine.targetSeconds(entry.goal)
            val prep = (cost - target).coerceAtLeast(0)
            val leaveCostLabel = if (entry.afterLeave == GapAfterLeave.CANNOT_RESHOOT) "离场成本高" else "离场成本低"
            val basis = buildString {
                append("「${entry.title}」：目标有效时长 $target 秒 + 准备 $prep 秒 = $cost 秒")
                if (usingRealInsteadOfSubstitute != null) append("（改用实拍，不用已有${usingRealInsteadOfSubstitute.label}替代）")
                append("；${entry.necessity.label}；${entry.afterLeave.label}（$leaveCostLabel）；${entry.substituteKind.label}。")
            }
            return AnimaticPlannedShot(
                slotId = entry.slotId,
                title = entry.title,
                orderIndex = entry.orderIndex,
                priorityIndex = priorityIndex,
                targetSeconds = target,
                prepSeconds = prep,
                estimatedShootSeconds = cost,
                necessityLabel = entry.necessity.label,
                afterLeaveLabel = entry.afterLeave.label,
                leaveCostLabel = leaveCostLabel,
                substituteKindLabel = entry.substituteKind.label,
                basisLine = basis,
                pinned = pinned
            )
        }

        fun substituteOf(entry: RemedyEntry, sub: RemedySubstitute): AnimaticSubstituteUse {
            val clipTitle = sub.clip.voiceNote.trim().take(10).ifBlank { "素材 #${sub.clipId}" }
            val kindLabel = when (sub.kind) {
                RemedyMediaKind.PHOTO -> "照片"
                RemedyMediaKind.VIDEO -> "视频"
                RemedyMediaKind.AUDIO -> "录音"
                RemedyMediaKind.ORAL -> "原话 / 口述"
            }
            return AnimaticSubstituteUse(
                slotId = entry.slotId,
                title = entry.title,
                clipId = sub.clipId,
                clipTitle = clipTitle,
                kind = sub.kind,
                kindLabel = kindLabel,
                relationLabel = sub.relationLabel,
                sourceLabel = sub.sourceLabel,
                effectiveDurationMs = sub.effectiveDurationMs,
                basisLine = "「${entry.title}」：已有本项目真实${kindLabel}替代（${sub.kindLabel} · ${sub.relationLabel}），0 秒不占补拍预算，需试看确认。"
            )
        }

        // 替代项去重：同一段真实素材只自动分配给一个分镜，不重复填满多镜。
        val subAssignment = HashMap<Long, RemedySubstitute>()
        val usedSubClipIds = HashSet<Long>()
        for (entry in open) {
            if (entry.slotId == effectivePin) continue
            val sub = entry.substitutes.firstOrNull { it.clipId !in usedSubClipIds } ?: continue
            subAssignment[entry.slotId] = sub
            usedSubClipIds += sub.clipId
        }

        fun buildSuggestion(
            id: String,
            title: String,
            shotsInput: List<AnimaticPlannedShot>,
            subsInput: List<AnimaticSubstituteUse>,
            unfit: List<AnimaticUnfitShot>,
            pinnedIncluded: Boolean
        ): AnimaticShootSuggestion {
            val shots = shotsInput.sortedWith(compareBy({ it.priorityIndex }, { it.slotId }))
            val total = shots.sumOf { it.estimatedShootSeconds }
            val remaining = (budget - total).coerceAtLeast(0)
            val fits = total <= budget
            val insufficient = shots.isEmpty() && unfit.isNotEmpty() && unfit.all { it.estimatedShootSeconds > budget }
            val summary = when {
                shots.isEmpty() && subsInput.isNotEmpty() ->
                    "本次无需补拍：${subsInput.size} 项可用已有素材替代（0 秒）· 预算 $budget 秒 · 建议直接剪辑或先确认替代素材" +
                        (if (unfit.isNotEmpty()) " · 未排入 ${unfit.size} 项" else "")
                shots.isEmpty() -> "预算内没有能完成的镜头 · 建议直接剪辑"
                else -> "合计拍摄 $total 秒 ≤ 预算 $budget 秒 · 余 $remaining 秒 · 拍 ${shots.size} 镜" +
                    (if (subsInput.isNotEmpty()) " · 替代 ${subsInput.size} 项（0 秒）" else "") +
                    (if (unfit.isNotEmpty()) " · 未排入 ${unfit.size} 项" else "")
            }
            val basis = ArrayList<String>()
            if (pinnedIncluded) {
                shots.firstOrNull { it.pinned }?.let { basis += "已固定「${it.title}」：无论优先级 / 替代如何都纳入本条建议。" }
            }
            shots.forEach { basis += it.basisLine }
            subsInput.forEach { basis += it.basisLine }
            unfit.forEach { basis += "未排入「${it.title}」：${it.reason}。" }
            basis += "合计拍摄 $total 秒 ≤ 预算 $budget 秒，余 $remaining 秒。"
            return AnimaticShootSuggestion(
                id = id,
                title = title,
                shots = shots,
                substituteUses = subsInput.toList(),
                unfit = unfit,
                totalShootSeconds = total,
                remainingSeconds = remaining,
                fitsBudget = fits,
                recommendDirectEdit = shots.isEmpty(),
                budgetInsufficient = insufficient,
                summaryLine = summary,
                basisLines = basis
            )
        }

        // ----- 建议 1：按 06 排序，优先补必需且无替代的镜头；有替代的先用已有素材（0 秒） -----
        val primaryShots = ArrayList<AnimaticPlannedShot>()
        val primarySubs = ArrayList<AnimaticSubstituteUse>()
        val unfit = ArrayList<AnimaticUnfitShot>()
        var remaining = budget
        if (pinEntry != null) {
            primaryShots += shotOf(pinEntry, open.indexOf(pinEntry), pinned = true)
            remaining -= pinEntry.estimatedShootSeconds
        }
        for ((idx, entry) in open.withIndex()) {
            if (entry.slotId == effectivePin) continue
            val assignedSub = subAssignment[entry.slotId]
            if (assignedSub != null) {
                primarySubs += substituteOf(entry, assignedSub)
                continue
            }
            val cost = entry.estimatedShootSeconds
            if (cost <= remaining) {
                primaryShots += shotOf(entry, idx)
                remaining -= cost
            } else {
                val hadSubstitute = entry.substitutes.isNotEmpty()
                val reason = when {
                    hadSubstitute -> "替代素材已被更高优先级分镜占用，不重复覆盖；${entry.estimatedTimeLabel}，超过剩余 $remaining 秒"
                    entry.afterLeave == GapAfterLeave.CAN_RECORD_LATER ->
                        "${entry.estimatedTimeLabel}，超过剩余 $remaining 秒，本次预算放不下（可离开现场后补录）"
                    else -> "${entry.estimatedTimeLabel}，超过剩余 $remaining 秒，本次预算放不下"
                }
                unfit += AnimaticUnfitShot(entry.slotId, entry.title, cost, reason)
            }
        }

        val suggestions = ArrayList<AnimaticShootSuggestion>()
        if (primaryShots.isEmpty() && primarySubs.isEmpty()) {
            val reason = "预算不足：$budgetLabel，最少一项补拍约 $minCost 秒，预算内没有能完成的镜头；建议直接剪辑或增加可拍时间。"
            return AnimaticBudgetPlan(
                budgetSeconds = budget,
                budgetLabel = budgetLabel,
                budgetOptions = options,
                pinnedSlotId = effectivePin,
                pinNote = ignoredPinNote,
                suggestions = emptyList(),
                noSuggestionReason = reason,
                budgetInsufficient = true,
                directEditAdvice = "预算不足：没有合适镜头，建议直接剪辑。",
                pendingNote = pendingNote,
                deferredNote = deferredNote,
                summaryLine = "$budgetLabel：$reason"
            )
        }
        val primaryTitle = when {
            primaryShots.isEmpty() -> "建议 1 · 先用已有素材替代（0 秒），无需补拍"
            primaryShots.size == 1 && primaryShots.first().pinned -> "建议 1 · 先拍你固定的「${primaryShots.first().title}」"
            else -> "建议 1 · 优先补必需且无替代的镜头"
        }
        val primary = buildSuggestion(
            id = "primary",
            title = primaryTitle,
            shotsInput = primaryShots,
            subsInput = primarySubs,
            unfit = unfit,
            pinnedIncluded = pinEntry != null
        )
        suggestions += primary

        // ----- 建议 2（最多两条）：预算有余时，把有已有替代的镜头也补拍成实拍 -----
        if (primarySubs.isNotEmpty()) {
            val upgradeShots = ArrayList(primaryShots)
            val upgradeSubs = ArrayList(primarySubs)
            var upgradeRemaining = remaining
            var converted = 0
            for (subUse in primarySubs) {
                val entry = open.firstOrNull { it.slotId == subUse.slotId } ?: continue
                val cost = entry.estimatedShootSeconds
                if (cost <= upgradeRemaining) {
                    val priority = open.indexOf(entry)
                    upgradeShots += shotOf(entry, priority, usingRealInsteadOfSubstitute = subUse.kind)
                    upgradeSubs.remove(subUse)
                    upgradeRemaining -= cost
                    converted += 1
                }
            }
            if (converted > 0) {
                suggestions += buildSuggestion(
                    id = "upgrade",
                    title = "建议 2 · 预算有余：把有已有替代的镜头也补拍成实拍",
                    shotsInput = upgradeShots,
                    subsInput = upgradeSubs,
                    unfit = unfit,
                    pinnedIncluded = pinEntry != null
                )
            }
        }

        val budgetInsufficient = suggestions.any { it.budgetInsufficient }
        val directAdvice = when {
            suggestions.all { it.shots.isEmpty() } ->
                if (budgetInsufficient) "预算不足：没有合适镜头，建议直接剪辑（或先确认已有素材替代）。" else "本次无需补拍，建议直接剪辑或先确认已有素材替代。"
            else -> AnimaticCopy.DIRECT_EDIT_FALLBACK
        }
        val summaryLine = buildString {
            append("$budgetLabel：给出 ${suggestions.size} 条预算内建议（最多 2 条）")
            if (budgetInsufficient) append(" · 预算不足：部分镜头放不下")
            ignoredPinNote?.let { append(" · $it") }
        }
        return AnimaticBudgetPlan(
            budgetSeconds = budget,
            budgetLabel = budgetLabel,
            budgetOptions = options,
            pinnedSlotId = effectivePin,
            pinNote = ignoredPinNote,
            suggestions = suggestions,
            noSuggestionReason = null,
            budgetInsufficient = budgetInsufficient,
            directEditAdvice = directAdvice,
            pendingNote = pendingNote,
            deferredNote = deferredNote,
            summaryLine = summaryLine
        )
    }

    // ------------------------------------------------------------------
    // 生成草稿计划：只收已确认真实素材；占位 / 候选 / 待确认永不写入；锁定剪辑受保护
    // ------------------------------------------------------------------

    fun buildDraft(
        plan: LeaveRemedyPlan,
        items: List<AnimaticPreviewItem>,
        clips: List<ClipEntity>,
        slots: List<ShotSlotEntity>,
        session: AnimaticSession = AnimaticSession(plan.projectId)
    ): AnimaticDraftPlan {
        val clipById = clips.associateBy { it.id }
        val slotById = slots.associateBy { it.id }
        val draftItems = items
            .filter { it.kind == AnimaticItemKind.REAL && !it.skipped }
            .mapNotNull { item ->
                val clipId = item.clipId ?: return@mapNotNull null
                val clip = clipById[clipId] ?: return@mapNotNull null
                if (item.effectiveEndMs <= item.effectiveStartMs) return@mapNotNull null
                AnimaticDraftClip(
                    clipId = clipId,
                    slotId = item.slotId,
                    title = item.title,
                    orderIndex = 0,
                    startMs = item.effectiveStartMs,
                    endMs = item.effectiveEndMs,
                    durationMs = item.effectiveEndMs - item.effectiveStartMs,
                    rangeSourceLabel = item.rangeSourceLabel,
                    mediaNote = item.mediaNote
                )
            }
            .mapIndexed { idx, c -> c.copy(orderIndex = idx) }
        val draftIds = draftItems.map { it.clipId }.toSet()
        val excludedClipIds = clips.map { it.id }.filter { it !in draftIds }
        val skippedRealTitles = items.filter { it.kind == AnimaticItemKind.REAL && it.skipped }.map { it.title }
        val lockedClips = clips.filter { it.userLocked }
        val lockedTitles = lockedClips.map { clip ->
            clip.slotId?.let { slotById[it]?.title } ?: clip.voiceNote.trim().take(12).ifBlank { "片段 #${clip.id}" }
        }
        val candidateCount = items.count { it.kind == AnimaticItemKind.CANDIDATE }
        val placeholderCount = items.count { it.kind == AnimaticItemKind.PLACEHOLDER }
        val gapCount = items.count { it.gapSlot }
        val realDurationMs = draftItems.sumOf { it.durationMs }
        val blockedReason = when {
            lockedTitles.isNotEmpty() ->
                "检测到 ${lockedTitles.size} 个已锁定片段（${lockedTitles.take(3).joinToString("、")}）：为避免改动你锁定的剪辑，未生成草稿；请先在剪辑台解锁后再试。原剪辑稿与版本保持不变。"
            draftItems.isEmpty() ->
                "没有已确认的真实素材：未生成草稿（原剪辑稿与版本保持不变）。请先补拍 / 确认已有素材，或直接使用现有剪辑稿。"
            else -> null
        }
        val oldName = AnimaticCopy.DRAFT_OLD_VERSION_NAME
        val newName = AnimaticCopy.DRAFT_NEW_VERSION_NAME
        val existingExcluded = clips.count { it.id in excludedClipIds }
        val summaryLine = if (blockedReason != null) {
            blockedReason
        } else buildString {
            append("将生成草稿：${draftItems.size} 条已确认真实素材（有效合计 ${formatSeconds(realDurationMs)} 秒），按当前试看顺序排列；")
            append("待选候选 $candidateCount 项、缺口占位 $placeholderCount 处")
            if (skippedRealTitles.isNotEmpty()) append("、试看跳过 ${skippedRealTitles.size} 镜（${skippedRealTitles.joinToString("、")}）")
            append("不写入；旧时间线保存为版本「$oldName」")
            if (existingExcluded > 0) append("；现有剪辑稿中 $existingExcluded 段非本次已确认真实素材不进入草稿（旧版本完整保留，可随时切回）。")
            else append("。")
        }
        return AnimaticDraftPlan(
            projectId = plan.projectId,
            clips = draftItems,
            excludedClipIds = excludedClipIds,
            skippedConfirmedTitles = skippedRealTitles,
            lockedClipTitles = lockedTitles,
            blockedReason = blockedReason,
            candidateCount = candidateCount,
            placeholderCount = placeholderCount,
            gapCount = gapCount,
            realDurationMs = realDurationMs,
            oldVersionName = oldName,
            newVersionName = newName,
            summaryLine = summaryLine
        )
    }

    // ------------------------------------------------------------------
    // 文案 / 格式工具
    // ------------------------------------------------------------------

    fun formatSeconds(ms: Long): String = String.format(Locale.US, "%.1f", ms.coerceAtLeast(0L) / 1000.0)

    fun mediaKindLabel(kind: RemedyMediaKind, durationMs: Long): String = when (kind) {
        RemedyMediaKind.PHOTO -> "照片 · 动态运镜（${formatSeconds(durationMs)} 秒）"
        RemedyMediaKind.VIDEO -> "视频（${formatSeconds(durationMs)} 秒）"
        RemedyMediaKind.AUDIO -> "录音（${formatSeconds(durationMs)} 秒）"
        RemedyMediaKind.ORAL -> "原话 / 口述"
    }

    /** 当前分镜顺序（含会话重排）；VM 移动一项时用它计算下一份 manualOrder。 */
    fun moveSlot(order: List<Long>, slotId: Long, delta: Int): List<Long> {
        val idx = order.indexOf(slotId)
        if (idx < 0 || delta == 0) return order
        val target = (idx + delta).coerceIn(0, order.lastIndex)
        if (target == idx) return order
        val next = order.toMutableList()
        next.removeAt(idx)
        next.add(target, slotId)
        return next
    }
}
