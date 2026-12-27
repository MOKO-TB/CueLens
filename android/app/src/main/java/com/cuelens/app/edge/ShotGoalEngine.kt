package com.cuelens.app.edge

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.ClipPurposeClaim
import com.cuelens.app.model.ClipShotProfile
import com.cuelens.app.model.ConfirmedPurpose
import com.cuelens.app.model.ConfirmedTarget
import com.cuelens.app.model.DismissedCandidate
import com.cuelens.app.model.FeedbackCalibrationStore
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.NextShotBasis
import com.cuelens.app.model.NextShotDecision
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ResolvedTarget
import com.cuelens.app.model.ShotClaimSource
import com.cuelens.app.model.ShotGoal
import com.cuelens.app.model.ShotGoalActionOutcome
import com.cuelens.app.model.ShotGoalPlan
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotGoalRejectReason
import com.cuelens.app.model.ShotSize
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGoalState
import com.cuelens.app.model.SlotGoalStatus

/** 统一引擎输入（纯数据，无 Android 依赖）。 */
data class ShotGoalInput(
    val projectId: Long? = null,
    val slots: List<ShotSlotEntity>,
    val clips: List<ClipEntity>,
    val state: ShotGoalProjectState = ShotGoalProjectState(),
    val lockedSlotId: Long? = null,
    val calibration: FeedbackCalibrationStore = FeedbackCalibrationStore(),
    val preferredRetakeShotType: ShotType? = null,
    val liveMetrics: FrameMetrics? = null
)

/** 一次确认 / 移除 / 用途变更的纯逻辑结果：结果 + 新状态 + 需要同步到片段行的字段。 */
data class ShotGoalMutation(
    val outcome: ShotGoalActionOutcome,
    val state: ShotGoalProjectState,
    val clipSlotIdUpdate: Pair<Long, Long?>? = null,
    val clipUserShotTypeUpdate: Pair<Long, String?>? = null
)

/**
 * 任务卡 02 · 统一下一镜判断引擎。
 *
 * 所有入口（手机、平板、耳机锁下一镜、语音、局域网遥控、自动归位、首页、收工检查、桌面小组件）
 * 都只读取 [evaluate] 的输出 [ShotGoalPlan]，不再各自检查 `ShotSlotEntity.isCompleted` 或重复匹配：
 * - 景别 / 叙事用途 / 分镜目标分开表达，六类旧枚举兼容读取；
 * - 只有用户明确确认（或明确锁定槽位后拍摄自动归位）的关联才计入「目标已确认」；
 *   仅靠景别/用途自动匹配的旧素材只作为「候选」（有素材）；
 * - 用户确认的目标关联按「来源文件 + 有效时间段」保存，复制 / 分割 / 移出时间线 / 撤销后按当前片段重新计算；
 * - 重叠时间段默认只支持一个目标，用户明确复用（explicitReuse）时才允许并标明「复用」；
 * - 未入剪但已确认的镜头仍保留进度；
 * - 用户明确锁定优先；已锁定时「下一镜」取下一个未完成目标；无缺口时明确进入可选补拍。
 */
object ShotGoalEngine {

    // ------------------------------------------------------------------
    // 1) 来源与有效时间段
    // ------------------------------------------------------------------

    /** 来源标识：优先使用源媒体文件路径；无路径时退回片段标识（兼容单测 / 异常数据）。 */
    fun sourceKey(clip: ClipEntity): String =
        clip.filePath.trim().ifBlank { "clip:${clip.id}" }

    /** 片段在源媒体上的有效时间段 [start, end)（与时间线裁剪口径一致，未设置 trimEnd 时取整段时长）。 */
    fun effectiveRange(clip: ClipEntity): LongRange {
        val duration = clip.durationMs.coerceAtLeast(0L)
        if (duration <= 0L) return 0L until 0L
        val start = clip.trimStartMs.coerceIn(0L, duration)
        val rawEnd = if (clip.trimEndMs > 0L) clip.trimEndMs else duration
        val end = rawEnd.coerceIn(start, duration)
        return if (end > start) start until end else start until duration
    }

    private fun rangesOverlap(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Boolean =
        aStart < bEnd && bStart < aEnd

    private fun overlapLength(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Long =
        (minOf(aEnd, bEnd) - maxOf(aStart, bStart)).coerceAtLeast(0L)

    // ------------------------------------------------------------------
    // 2) 素材画像与目标
    // ------------------------------------------------------------------

    fun goalOf(slot: ShotSlotEntity): ShotGoal = ShotGoal.parseType(slot.shotType)

    fun isUsable(clip: ClipEntity): Boolean = when (clip.userQualityLabel) {
        QualityLabel.GOOD.name -> true
        QualityLabel.NEEDS_RETAKE.name -> false
        else -> clip.sharpnessScore >= 38 && clip.stabilityScore >= 42 && clip.exposureScore >= 35
    }

    /** 兼容旧口径的「有效类型」：用户纠正优先，其次自动观测；供旧展示与反馈校准使用。 */
    fun legacyTypeOf(clip: ClipEntity): ShotType =
        ShotType.fromNameSafe(clip.userShotType ?: clip.shotType)

    /**
     * 解析一段素材的观测画像：
     * - 实际景别：用户纠正为景别时取用户值；用户只纠正用途时保留自动观测景别；
     *   旧数据把用途写在景别列（如 TALKING）时实际景别为 null（来源不清晰，等待纠正）；
     * - 叙事用途：用户确认（持久化用途 + 用户纠正的用途）优先；用户纠正为景别时不再沿用旧用途枚举；
     *   场记非空自动推断「口述」，但只是自动推断，不算用户确认。
     */
    fun profileOf(clip: ClipEntity, purposes: List<ConfirmedPurpose> = emptyList()): ClipShotProfile {
        val autoType = ShotType.fromNameSafe(clip.shotType)
        val userType = clip.userShotType?.let { raw -> ShotType.entries.firstOrNull { it.name == raw } }
        val userSize = ShotSize.fromLegacy(userType)
        val userPurpose = NarrativePurpose.fromLegacy(userType)

        val autoSize = ShotSize.fromLegacy(autoType)
        val observedSize: ShotSize?
        val sizeSource: ShotClaimSource
        when {
            userSize != null -> {
                observedSize = userSize
                sizeSource = ShotClaimSource.USER_CORRECTED
            }
            autoSize != null -> {
                observedSize = autoSize
                sizeSource = ShotClaimSource.AUTO_OBSERVED
            }
            else -> {
                // 旧数据：自动类型是用途枚举（互动/转场/口述），没有可靠的实际景别。
                observedSize = null
                sizeSource = ShotClaimSource.LEGACY_ENUM
            }
        }

        val key = sourceKey(clip)
        val range = effectiveRange(clip)
        val confirmedFromStore = purposes
            .filter { it.overlapsRange(key, range.first, range.last + 1) }
            .map { ClipPurposeClaim(it.purpose, ShotClaimSource.USER_CONFIRMED) }
        val claims = LinkedHashMap<NarrativePurpose, ClipPurposeClaim>()
        confirmedFromStore.forEach { claims[it.purpose] = it }
        if (userPurpose != null) {
            // 用户明确纠正的用途（旧六类枚举写入 userShotType）优先于持久化确认。
            claims[userPurpose] = ClipPurposeClaim(userPurpose, ShotClaimSource.USER_CORRECTED)
        }
        val hasAnyUserClaim = userType != null || confirmedFromStore.isNotEmpty()
        if (!hasAnyUserClaim) {
            // 只有完全没有用户纠正时才沿用旧六类枚举里的用途；用户纠正为景别即视为纠正了旧混淆。
            NarrativePurpose.fromLegacy(autoType)?.let { legacy ->
                claims[legacy] = ClipPurposeClaim(legacy, ShotClaimSource.LEGACY_ENUM)
            }
        }
        if (clip.voiceNote.isNotBlank() && !claims.containsKey(NarrativePurpose.TALKING)) {
            claims[NarrativePurpose.TALKING] = ClipPurposeClaim(NarrativePurpose.TALKING, ShotClaimSource.AUTO_OBSERVED)
        }
        return ClipShotProfile(
            clipId = clip.id,
            observedSize = observedSize,
            sizeSource = sizeSource,
            purposes = claims.values.toList(),
            legacyType = autoType
        )
    }

    /** 录制保存时用：按推断景别 + 场记构造新片段画像（尚未入库、无 id）。 */
    fun profileOfNewClip(shotType: ShotType, voiceNote: String): ClipShotProfile {
        val size = ShotSize.fromLegacy(shotType)
        val claims = ArrayList<ClipPurposeClaim>()
        NarrativePurpose.fromLegacy(shotType)?.let { claims.add(ClipPurposeClaim(it, ShotClaimSource.AUTO_OBSERVED)) }
        if (voiceNote.isNotBlank() && claims.none { it.purpose == NarrativePurpose.TALKING }) {
            claims.add(ClipPurposeClaim(NarrativePurpose.TALKING, ShotClaimSource.AUTO_OBSERVED))
        }
        return ClipShotProfile(
            clipId = 0L,
            observedSize = size,
            sizeSource = if (size != null) ShotClaimSource.AUTO_OBSERVED else ShotClaimSource.LEGACY_ENUM,
            purposes = claims,
            legacyType = shotType
        )
    }

    /** 自由拍摄未锁定时，为新素材挑选同目标的最佳候选槽位（只作为旧版候选关联，不计入已确认）。 */
    fun matchFreeClipToSlot(
        slots: List<ShotSlotEntity>,
        clips: List<ClipEntity>,
        newClipProfile: ClipShotProfile,
        state: ShotGoalProjectState = ShotGoalProjectState(),
        calibration: FeedbackCalibrationStore = FeedbackCalibrationStore()
    ): ShotSlotEntity? {
        if (slots.isEmpty()) return null
        val plan = evaluate(
            ShotGoalInput(
                projectId = slots.first().projectId,
                slots = slots,
                clips = clips,
                state = state,
                calibration = calibration
            )
        )
        val ordered = plan.slots.sortedWith(compareBy({ it.orderIndex }, { it.slotId }))
        val matching = ordered.filter { it.goal.matches(newClipProfile) }
        if (matching.isEmpty()) return null
        // 优先补最靠前的缺口（已确认/已有可用素材的槽位不抢候选）。
        val gapMatch = matching.firstOrNull { it.slotId in plan.missingSlotIds }
        val target = gapMatch ?: matching.first()
        return slots.firstOrNull { it.id == target.slotId }
    }

    // ------------------------------------------------------------------
    // 3) 统一评估
    // ------------------------------------------------------------------

    fun evaluate(input: ShotGoalInput): ShotGoalPlan {
        val slots = input.slots.sortedWith(compareBy({ it.orderIndex }, { it.id }))
        val clips = input.clips
        val clipById = clips.associateBy { it.id }
        val profiles = clips.associate { it.id to profileOf(it, input.state.purposes) }
        val keys = clips.associate { it.id to sourceKey(it) }
        val ranges = clips.associate { it.id to effectiveRange(it) }
        val projectId = input.projectId ?: slots.firstOrNull()?.projectId ?: clips.firstOrNull()?.projectId

        // 3.1 解析用户确认的目标关联（按当前片段重新计算归属与「已入剪」）。
        val projectTargets = input.state.targets
            .filter { projectId == null || it.projectId == projectId || it.projectId == 0L }
            .sortedWith(compareBy({ it.confirmedAtMs }, { it.id }))

        fun resolve(target: ConfirmedTarget): ResolvedTarget {
            val overlapping = clips.filter { clip ->
                val key = keys.getValue(clip.id)
                val range = ranges.getValue(clip.id)
                range.first < range.last && target.overlapsRange(key, range.first, range.last + 1)
            }
            val owner = overlapping.maxWithOrNull(
                compareBy<ClipEntity>(
                    { overlapLength(target.startMs, target.endMs, ranges.getValue(it.id).first, ranges.getValue(it.id).last + 1) },
                    { if (it.includeInEdit) 1 else 0 },
                    { -it.timelineOrder },
                    { -it.id }
                )
            )
            val orderedClips = if (owner == null) overlapping else listOf(owner) + overlapping.filter { it.id != owner.id }
            return ResolvedTarget(
                target = target,
                activeClipIds = orderedClips.map { it.id },
                ownerClipId = owner?.id,
                inEdit = overlapping.any { it.includeInEdit },
                reused = false,
                conflict = false
            )
        }

        val accepted = ArrayList<ResolvedTarget>()
        val inactive = ArrayList<ResolvedTarget>()
        for (target in projectTargets) {
            val resolved = resolve(target)
            if (resolved.ownerClipId == null) {
                // 片段已删除 / 有效时间段被裁掉：关联失效，不计数（记录保留，撤销裁剪后可恢复）。
                inactive.add(resolved)
                continue
            }
            val overlapsAccepted = accepted.filter { it.target.slotId != target.slotId && it.target.overlaps(target) }
            when {
                overlapsAccepted.isEmpty() -> accepted.add(resolved)
                target.explicitReuse || overlapsAccepted.any { it.target.explicitReuse } -> {
                    // 用户明确复用：双方都标明复用。
                    for (i in accepted.indices) {
                        val a = accepted[i]
                        if (a.target.slotId != target.slotId && a.target.overlaps(target)) {
                            accepted[i] = a.copy(reused = true)
                        }
                    }
                    accepted.add(resolved.copy(reused = true))
                }
                else -> {
                    // 重叠区间默认只支持一个目标：先确认者生效，后来者视为冲突不计数。
                    inactive.add(resolved.copy(conflict = true))
                }
            }
        }

        val confirmedClipIdsAll = accepted.flatMap { it.activeClipIds }.toSet()
        val usedCandidates = HashSet<Long>()

        // 3.2 逐槽位计算三态。
        val states = ArrayList<SlotGoalState>(slots.size)
        for (slot in slots) {
            val goal = goalOf(slot)
            val slotTargets = accepted.filter { it.target.slotId == slot.id }
            val confirmedIds = slotTargets.flatMap { it.activeClipIds }.distinct()
            val inEditIds = slotTargets
                .flatMap { resolved -> resolved.activeClipIds.filter { id -> clipById[id]?.includeInEdit == true } }
                .distinct()
            val targetClipIds = confirmedIds.toSet()

            val legacyLinked = clips.filter { it.slotId == slot.id && it.id !in targetClipIds }
            val usableLegacy = legacyLinked.filter { isUsable(it) && goal.matches(profiles.getValue(it.id)) }
            val mismatchGoodLinked = legacyLinked.filter { isUsable(it) && !goal.matches(profiles.getValue(it.id)) }
            val lowQualityLinked = legacyLinked.filter { !isUsable(it) }

            // 仅靠景别 / 用途自动匹配的未绑定旧素材：按槽位顺序至多分给一个槽位，且只作为候选。
            var fallbackClip: ClipEntity? = null
            if (slotTargets.isEmpty() && usableLegacy.isEmpty()) {
                fallbackClip = clips.asSequence()
                    .filter { clip ->
                        clip.slotId == null &&
                            clip.id !in confirmedClipIdsAll &&
                            clip.id !in usedCandidates &&
                            isUsable(clip) &&
                            // 任务卡 06：静态照片动态运镜（PHOTO_MOTION）不得仅靠「自动景别」冒充同景别视频候选；
                            // 照片替代视频必须由用户在收工补救方案里试看并明确确认目标关系（见 remedy/LeaveRemedyEngine）。
                            clip.mediaSourceType != "PHOTO_MOTION" &&
                            goal.matches(profiles.getValue(clip.id)) &&
                            input.state.dismissed.none { dismissed ->
                                dismissed.slotId == slot.id &&
                                    dismissed.overlapsRange(keys.getValue(clip.id), ranges.getValue(clip.id).first, ranges.getValue(clip.id).last + 1)
                            }
                    }
                    .sortedWith(compareBy({ it.capturedAt }, { it.id }))
                    .firstOrNull()
                if (fallbackClip != null) usedCandidates.add(fallbackClip.id)
            }

            val candidateIds = (usableLegacy.map { it.id } + listOfNotNull(fallbackClip?.id)).distinct()
            val confirmedLowQuality = confirmedIds.filter { id -> clipById[id]?.let { !isUsable(it) } == true }
            val lowQualityIds = (lowQualityLinked.map { it.id } + confirmedLowQuality).distinct()
            val mismatchGoodIds = mismatchGoodLinked.map { it.id }
            val allMaterialIds = (confirmedIds + candidateIds + mismatchGoodIds + lowQualityIds).distinct()

            val goalConfirmed = slotTargets.isNotEmpty()
            val status = when {
                goalConfirmed -> SlotGoalStatus.CONFIRMED
                candidateIds.isNotEmpty() -> SlotGoalStatus.CANDIDATE
                allMaterialIds.isNotEmpty() -> SlotGoalStatus.LOW_QUALITY
                else -> SlotGoalStatus.MISSING
            }
            val covered = status == SlotGoalStatus.CONFIRMED || status == SlotGoalStatus.CANDIDATE
            states.add(
                SlotGoalState(
                    slotId = slot.id,
                    orderIndex = slot.orderIndex,
                    title = slot.title,
                    guidance = slot.guidance,
                    goal = goal,
                    status = status,
                    hasMaterial = allMaterialIds.isNotEmpty(),
                    goalConfirmed = goalConfirmed,
                    inEdit = inEditIds.isNotEmpty(),
                    usableMaterial = covered,
                    candidateOnly = covered && !goalConfirmed,
                    mismatchGood = mismatchGoodIds.isNotEmpty(),
                    lowQualityOnly = !covered && mismatchGoodIds.isEmpty() && lowQualityIds.isNotEmpty(),
                    confirmedClipIds = confirmedIds,
                    inEditClipIds = inEditIds,
                    candidateClipIds = candidateIds,
                    legacyLinkedClipIds = legacyLinked.map { it.id },
                    mismatchGoodClipIds = mismatchGoodIds,
                    lowQualityClipIds = lowQualityIds,
                    reuseClipIds = slotTargets.filter { it.reused }.flatMap { it.activeClipIds }.distinct(),
                    targetIds = slotTargets.map { it.target.id }
                )
            )
        }

        val stateBySlot = states.associateBy { it.slotId }
        val coveredSlotIds = states.filter { it.covered }.map { it.slotId }.toSet()
        val confirmedSlotIds = states.filter { it.goalConfirmed }.map { it.slotId }.toSet()
        val inEditSlotIds = states.filter { it.inEdit }.map { it.slotId }.toSet()
        val candidateSlotIds = states.filter { it.candidateOnly }.map { it.slotId }.toSet()

        // 3.3 缺口排序（沿用校准口径：有用权重高 → 纠正惩罚高 → 原顺序）。
        val missingStates = states.filter { !it.covered }
            .sortedWith(
                compareByDescending<SlotGoalState> { input.calibration.hintWeight(it.goal.legacy) }
                    .thenByDescending { input.calibration.correctionPenalty(it.goal.legacy) }
                    .thenBy { it.orderIndex }
                    .thenBy { it.slotId }
            )
        val missingSlotIds = missingStates.map { it.slotId }

        // 3.4 锁定优先 + 下一镜决策。
        val lockedState = input.lockedSlotId?.let { id -> stateBySlot[id] }
        val lockedSlotId = lockedState?.slotId
        val gapsExcludingLocked = missingStates.filter { it.slotId != lockedSlotId }

        val recentWideCount = clips.takeLast(3).count { profiles[it.id]?.observedSize == ShotSize.WIDE }
        val hasTalkingMaterial = clips.any { profiles[it.id]?.hasPurpose(NarrativePurpose.TALKING) == true }
        val alternatePivot = if (recentWideCount >= 2) {
            gapsExcludingLocked.firstOrNull { state ->
                state.goal.size == ShotSize.CLOSE_UP ||
                    state.goal.purpose == NarrativePurpose.TRANSITION ||
                    state.goal.legacy == ShotType.TRANSITION
            }
        } else null
        val nextGap = alternatePivot ?: gapsExcludingLocked.firstOrNull()

        // 无缺口（或只剩当前锁定目标）时进入可选补拍：优先取导演建议的景别/用途，否则取第一个（排除当前锁定）。
        val retakePool = if (lockedState != null) {
            states.filter { it.slotId != lockedState.slotId }.ifEmpty { listOf(lockedState) }
        } else states
        val preferred = input.preferredRetakeShotType
        val preferredRetake = preferred?.let { type ->
            val size = ShotSize.fromLegacy(type)
            val purpose = NarrativePurpose.fromLegacy(type)
            retakePool.firstOrNull { state ->
                (size != null && state.goal.size == size) || (purpose != null && state.goal.purpose == purpose)
            }
        }
        val optionalRetakeState = preferredRetake ?: retakePool.firstOrNull()

        val nextShot: NextShotDecision = when {
            slots.isEmpty() -> NextShotDecision(
                slotId = null,
                title = "自由补充高光镜头",
                type = ShotType.CLOSE_UP,
                isOptionalRetake = false,
                basis = NextShotBasis.NO_SLOTS,
                basisLabel = NextShotBasis.NO_SLOTS.label
            )
            nextGap != null -> {
                val basis = if (lockedState != null) NextShotBasis.NEXT_UNFINISHED_AFTER_LOCK else NextShotBasis.GAP
                NextShotDecision(
                    slotId = nextGap.slotId,
                    title = nextGap.title,
                    type = nextGap.goal.legacy,
                    isOptionalRetake = false,
                    basis = basis,
                    basisLabel = if (lockedState != null) {
                        "已锁定「${lockedState.title}」，下一镜取下一个未完成目标"
                    } else basis.label
                )
            }
            else -> NextShotDecision(
                slotId = optionalRetakeState?.slotId,
                title = optionalRetakeState?.title ?: "自由补充高光镜头",
                type = optionalRetakeState?.goal?.legacy ?: ShotType.CLOSE_UP,
                isOptionalRetake = true,
                basis = NextShotBasis.OPTIONAL_RETAKE,
                basisLabel = if (lockedState != null) {
                    "已锁定「${lockedState.title}」且其余目标均已有素材，进入可选补拍"
                } else NextShotBasis.OPTIONAL_RETAKE.label
            )
        }

        val radarMessage = when {
            clips.isEmpty() && nextGap != null ->
                "开拍第一镜：建议先拍「${nextGap.title}」(${nextGap.goal.legacy.label})，${nextGap.guidance}"

            alternatePivot != null ->
                "已连拍多段远景，建议切换「${alternatePivot.title}」丰富故事层次"

            slots.isNotEmpty() && nextGap == null -> buildString {
                append("核心故事骨架已齐备（${clips.size} 段素材），已进入可选补拍")
                optionalRetakeState?.let { append("：可重拍「${it.title}」") }
                if (lockedState != null) append("；当前锁定「${lockedState.title}」")
                append("，也可进入工作台生成粗剪")
            }

            !hasTalkingMaterial && clips.size >= 2 && nextGap?.goal?.purpose == NarrativePurpose.TALKING ->
                "建议拍「${nextGap.title}」，或说一句场记保留真实感受"

            nextGap != null ->
                "下一镜缺口：${nextGap.title}（${nextGap.goal.legacy.label}）— ${nextGap.guidance}"

            else -> "当前项目暂无分镜目标，可自由拍摄或先生成分镜"
        }

        return ShotGoalPlan(
            slots = states,
            coveredSlotIds = coveredSlotIds,
            confirmedSlotIds = confirmedSlotIds,
            inEditSlotIds = inEditSlotIds,
            candidateSlotIds = candidateSlotIds,
            missingSlotIds = missingSlotIds,
            lockedSlotId = lockedSlotId,
            currentSlotId = lockedSlotId ?: nextShot.slotId,
            nextShot = nextShot,
            optionalRetakeSlotId = optionalRetakeState?.slotId,
            radarMessage = radarMessage,
            qualityAlert = qualityAlert(clips, input.liveMetrics),
            resolvedTargets = accepted + inactive,
            clipProfiles = profiles,
            reusedSlotIds = accepted.filter { it.reused }.map { it.target.slotId }.toSet()
        )
    }

    // ------------------------------------------------------------------
    // 4) 画质告警（沿用 v0.17.0 口径）
    // ------------------------------------------------------------------

    fun qualityAlert(clips: List<ClipEntity>, liveMetrics: FrameMetrics?): String? {
        if (liveMetrics != null && liveMetrics.sharpnessScore > 0) {
            if (liveMetrics.stabilityScore < 42) {
                return "当前画面抖动明显（稳定性 ${liveMetrics.stabilityScore}），建议双手稳住手机"
            }
            if (liveMetrics.exposureScore < 35) {
                return "当前逆光或过暗（曝光 ${liveMetrics.exposureScore}），建议调整站位或点按对焦"
            }
            if (liveMetrics.sharpnessScore < 35) {
                return "画面细节偏模糊（清晰度 ${liveMetrics.sharpnessScore}），靠近主体重新对焦"
            }
        }
        val latest = clips.lastOrNull() ?: return null
        when (QualityLabel.entries.firstOrNull { it.name == latest.userQualityLabel }) {
            QualityLabel.GOOD -> return null
            QualityLabel.NEEDS_RETAKE -> return "上一镜被标记为“建议补拍/谨慎使用”，建议顺手重拍一条"
            null -> Unit
        }
        if (latest.sharpnessScore < 38 || latest.stabilityScore < 42) {
            return "上一镜画质偏低（清晰 ${latest.sharpnessScore}/稳定 ${latest.stabilityScore}），建议顺手补拍一条"
        }
        return null
    }

    // ------------------------------------------------------------------
    // 5) 确认目标 / 换目标 / 移除关联 / 确认叙事用途（纯逻辑，供仓库层落盘）
    // ------------------------------------------------------------------

    /**
     * 确认素材用于某目标。
     * - 低画质 → [ShotGoalRejectReason.LOW_QUALITY]（文案建议补拍或先纠正画质标签）；
     * - 景别/用途不符 → [ShotGoalRejectReason.MISMATCH]（文案提示检查目标 / 换目标 / 纠正标签），
     *   仅当 [acceptMismatch] 为 true 时接受；
     * - 与其它目标的已确认时间段重叠 → 需要 [allowReuse] 明确复用，否则返回 [ShotGoalActionOutcome.NeedsExplicitReuse]。
     * [replaceExistingForClip] 为 true 表示「换目标」：把本片段当前拥有的旧目标关联迁移到新目标。
     */
    fun planConfirmTarget(
        clips: List<ClipEntity>,
        slots: List<ShotSlotEntity>,
        state: ShotGoalProjectState,
        clipId: Long,
        slotId: Long,
        allowReuse: Boolean = false,
        acceptMismatch: Boolean = false,
        replaceExistingForClip: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): ShotGoalMutation {
        val clip = clips.firstOrNull { it.id == clipId }
            ?: return ShotGoalMutation(
                ShotGoalActionOutcome.Rejected(ShotGoalRejectReason.CLIP_MISSING, ShotGoalCopy.clipMissing),
                state
            )
        val slot = slots.firstOrNull { it.id == slotId }
            ?: return ShotGoalMutation(
                ShotGoalActionOutcome.Rejected(ShotGoalRejectReason.SLOT_MISSING, ShotGoalCopy.slotMissing),
                state
            )
        val key = sourceKey(clip)
        val range = effectiveRange(clip)
        if (range.first >= range.last) {
            return ShotGoalMutation(
                ShotGoalActionOutcome.Rejected(ShotGoalRejectReason.INVALID_RANGE, ShotGoalCopy.invalidRange),
                state
            )
        }
        val start = range.first
        val end = range.last + 1
        val profile = profileOf(clip, state.purposes)
        val goal = goalOf(slot)
        val matches = goal.matches(profile)

        if (!isUsable(clip)) {
            return ShotGoalMutation(
                ShotGoalActionOutcome.Rejected(
                    ShotGoalRejectReason.LOW_QUALITY,
                    ShotGoalCopy.rejectedLowQuality(clip, slot.title)
                ),
                state
            )
        }
        if (!matches && !acceptMismatch) {
            return ShotGoalMutation(
                ShotGoalActionOutcome.Rejected(
                    ShotGoalRejectReason.MISMATCH,
                    ShotGoalCopy.rejectedMismatch(profile, slot.title, goal)
                ),
                state
            )
        }

        // 解析已有目标，判断哪些是本片段自己的关联（可被「换目标」迁移）。
        fun overlapsClip(target: ConfirmedTarget): Boolean = target.overlapsRange(key, start, end)
        fun ownerClipIdOf(target: ConfirmedTarget): Long? {
            val overlapping = clips.filter { c ->
                val r = effectiveRange(c)
                sourceKey(c) == target.sourceKey && r.first < r.last && target.overlapsRange(target.sourceKey, r.first, r.last + 1)
            }
            return overlapping.maxWithOrNull(
                compareBy<ClipEntity>(
                    { overlapLength(target.startMs, target.endMs, effectiveRange(it).first, effectiveRange(it).last + 1) },
                    { if (it.includeInEdit) 1 else 0 },
                    { -it.timelineOrder },
                    { -it.id }
                )
            )?.id
        }
        fun hasActiveClip(target: ConfirmedTarget): Boolean = clips.any { c ->
            val r = effectiveRange(c)
            sourceKey(c) == target.sourceKey && r.first < r.last && target.overlapsRange(target.sourceKey, r.first, r.last + 1)
        }

        val sameSlotExisting = state.targets.firstOrNull {
            it.slotId == slotId && overlapsClip(it) && hasActiveClip(it)
        }
        if (sameSlotExisting != null) {
            return ShotGoalMutation(
                ShotGoalActionOutcome.Confirmed(
                    target = sameSlotExisting,
                    slotTitle = slot.title,
                    message = ShotGoalCopy.alreadyConfirmed(slot.title),
                    reused = sameSlotExisting.explicitReuse
                ),
                state,
                clipSlotIdUpdate = clipId to slotId
            )
        }

        // 「换目标」只迁移完全落在本片段有效时间段内、且归属本片段的旧关联；
        // 仅部分重叠（例如分割后的半段、复制副本、裁剪后的片段）仍按「重叠时间段需明确复用」处理。
        val ownTargetsToReplace = if (replaceExistingForClip) {
            state.targets.filter { target ->
                target.slotId != slotId &&
                    target.sourceKey == key &&
                    target.startMs >= start &&
                    target.endMs <= end &&
                    ownerClipIdOf(target) == clipId
            }
        } else emptyList()
        val remainingTargets = state.targets.filter { it !in ownTargetsToReplace }
        val conflicts = remainingTargets.filter {
            it.slotId != slotId && overlapsClip(it) && hasActiveClip(it)
        }
        if (conflicts.isNotEmpty() && !allowReuse) {
            val conflicting = conflicts.first()
            val conflictingTitle = slots.firstOrNull { it.id == conflicting.slotId }?.title ?: "其它目标"
            return ShotGoalMutation(
                ShotGoalActionOutcome.NeedsExplicitReuse(
                    target = ConfirmedTarget(
                        id = nextTargetId(state.targets, nowMs),
                        projectId = slot.projectId,
                        sourceKey = key,
                        startMs = start,
                        endMs = end,
                        slotId = slotId,
                        explicitReuse = false,
                        acceptedMismatch = !matches,
                        confirmedAtMs = nowMs
                    ),
                    slotTitle = slot.title,
                    conflictingSlotId = conflicting.slotId,
                    conflictingSlotTitle = conflictingTitle,
                    message = ShotGoalCopy.needsExplicitReuse(conflictingTitle, slot.title)
                ),
                state
            )
        }
        val explicitReuse = allowReuse && conflicts.isNotEmpty()
        val target = ConfirmedTarget(
            id = nextTargetId(remainingTargets, nowMs),
            projectId = slot.projectId,
            sourceKey = key,
            startMs = start,
            endMs = end,
            slotId = slotId,
            explicitReuse = explicitReuse,
            acceptedMismatch = !matches,
            confirmedAtMs = nowMs
        )
        val newState = state.copy(
            targets = remainingTargets + target,
            dismissed = state.dismissed.filterNot { it.slotId == slotId && it.overlapsRange(key, start, end) }
        )
        val reusedTitles = conflicts.mapNotNull { c -> slots.firstOrNull { it.id == c.slotId }?.title }.distinct()
        val message = when {
            explicitReuse -> ShotGoalCopy.confirmedWithReuse(slot.title, reusedTitles)
            !matches -> ShotGoalCopy.confirmedAcceptedMismatch(slot.title, profile, goal)
            replaceExistingForClip -> ShotGoalCopy.retargeted(slot.title)
            else -> ShotGoalCopy.confirmed(slot.title)
        }
        return ShotGoalMutation(
            ShotGoalActionOutcome.Confirmed(target, slot.title, message, explicitReuse),
            newState,
            clipSlotIdUpdate = clipId to slotId
        )
    }

    /** 换目标：把素材从原目标迁移到新目标（原目标关联由本片段拥有时一并移除）。 */
    fun planChangeTarget(
        clips: List<ClipEntity>,
        slots: List<ShotSlotEntity>,
        state: ShotGoalProjectState,
        clipId: Long,
        newSlotId: Long,
        allowReuse: Boolean = false,
        acceptMismatch: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): ShotGoalMutation = planConfirmTarget(
        clips = clips,
        slots = slots,
        state = state,
        clipId = clipId,
        slotId = newSlotId,
        allowReuse = allowReuse,
        acceptMismatch = acceptMismatch,
        replaceExistingForClip = true,
        nowMs = nowMs
    )

    /**
     * 移除素材与目标的关联（含旧版自动关联的候选抑制）：清除已确认目标、清空片段的旧 slotId，
     * 并记录「已移除候选」，旧素材不会立刻被自动匹配重新挂回该槽位。
     */
    fun planRemoveAssociation(
        clips: List<ClipEntity>,
        slots: List<ShotSlotEntity>,
        state: ShotGoalProjectState,
        clipId: Long,
        slotId: Long
    ): ShotGoalMutation {
        val clip = clips.firstOrNull { it.id == clipId }
            ?: return ShotGoalMutation(
                ShotGoalActionOutcome.Rejected(ShotGoalRejectReason.CLIP_MISSING, ShotGoalCopy.clipMissing),
                state
            )
        val key = sourceKey(clip)
        val range = effectiveRange(clip)
        val start = range.first
        val end = if (range.last >= range.first) range.last + 1 else range.first
        val slotTitle = slots.firstOrNull { it.id == slotId }?.title
        val removedTargets = state.targets.filter { it.slotId == slotId && it.overlapsRange(key, start, end) }
        val newDismissed = if (end > start) {
            state.dismissed.filterNot { it.slotId == slotId && it.overlapsRange(key, start, end) } +
                DismissedCandidate(sourceKey = key, startMs = start, endMs = end, slotId = slotId)
        } else state.dismissed
        val newState = state.copy(
            targets = state.targets.filterNot { it in removedTargets },
            dismissed = newDismissed
        )
        val clearSlotId = if (clip.slotId == slotId) clipId to null else null
        val removedConfirmed = removedTargets.isNotEmpty()
        val message = when {
            removedConfirmed -> ShotGoalCopy.removedConfirmed(slotTitle ?: "该目标")
            clip.slotId == slotId -> ShotGoalCopy.removedLegacy(slotTitle ?: "该目标")
            else -> ShotGoalCopy.removedCandidate(slotTitle ?: "该目标")
        }
        return ShotGoalMutation(
            ShotGoalActionOutcome.Removed(message),
            newState,
            clipSlotIdUpdate = clearSlotId
        )
    }

    /**
     * 任务卡 09 · 试看序列「换片」：把某分镜当前已确认的目标替换为新素材（原目标移除后按统一确认规则重新确认）。
     * 纯逻辑：若新素材被统一引擎拒绝（低画质 / 与其它目标时间段重叠需明确复用）则返回拒绝且不改变任何状态；
     * 只有成功时才在返回的状态里移除该分镜旧目标并写入新目标。
     */
    fun planReplaceConfirmedForSlot(
        clips: List<ClipEntity>,
        slots: List<ShotSlotEntity>,
        state: ShotGoalProjectState,
        slotId: Long,
        newClipId: Long,
        allowReuse: Boolean = false,
        acceptMismatch: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ): ShotGoalMutation {
        val stateWithoutSlotTargets = state.copy(targets = state.targets.filterNot { it.slotId == slotId })
        val mutation = planConfirmTarget(
            clips = clips,
            slots = slots,
            state = stateWithoutSlotTargets,
            clipId = newClipId,
            slotId = slotId,
            allowReuse = allowReuse,
            acceptMismatch = acceptMismatch,
            replaceExistingForClip = false,
            nowMs = nowMs
        )
        // 被拒（低画质 / 需明确复用 / 素材或分镜缺失）时返回原状态，旧目标不受影响。
        return if (mutation.outcome is ShotGoalActionOutcome.Confirmed) mutation else mutation.copy(state = state)
    }

    /** 确认 / 取消确认叙事用途（转场 / 互动 / 口述），保留实际观测景别不变。 */
    fun planSetPurpose(
        clips: List<ClipEntity>,
        state: ShotGoalProjectState,
        clipId: Long,
        purpose: NarrativePurpose,
        confirmed: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): ShotGoalMutation {
        val clip = clips.firstOrNull { it.id == clipId }
            ?: return ShotGoalMutation(
                ShotGoalActionOutcome.Rejected(ShotGoalRejectReason.CLIP_MISSING, ShotGoalCopy.clipMissing),
                state
            )
        val key = sourceKey(clip)
        val range = effectiveRange(clip)
        if (range.first >= range.last) {
            return ShotGoalMutation(
                ShotGoalActionOutcome.Rejected(ShotGoalRejectReason.INVALID_RANGE, ShotGoalCopy.invalidRange),
                state
            )
        }
        val start = range.first
        val end = range.last + 1
        val profile = profileOf(clip, state.purposes)
        val observedLabel = profile.observedSize?.label ?: "景别待确认"

        val remaining = state.purposes.filterNot {
            it.purpose == purpose && it.overlapsRange(key, start, end)
        }
        val newPurposes = if (confirmed) {
            remaining + ConfirmedPurpose(
                id = nextPurposeId(state.purposes, nowMs),
                projectId = clip.projectId,
                sourceKey = key,
                startMs = start,
                endMs = end,
                purpose = purpose,
                confirmedAtMs = nowMs
            )
        } else remaining
        val newState = state.copy(purposes = newPurposes)

        // 兼容旧展示字段 userShotType：已有景别纠正时保留景别纠正；否则用用途枚举同步展示。
        val userType = clip.userShotType?.let { raw -> ShotType.entries.firstOrNull { it.name == raw } }
        val userIsSize = ShotSize.fromLegacy(userType) != null
        val otherConfirmed = newPurposes
            .filter { it.purpose != purpose && it.overlapsRange(key, start, end) }
            .map { it.purpose }
        val userUpdate: Pair<Long, String?>? = when {
            confirmed && !userIsSize -> clipId to purpose.legacyType.name
            !confirmed && userType == purpose.legacyType -> {
                val fallback = otherConfirmed.firstOrNull()?.legacyType?.name
                clipId to fallback
            }
            else -> null
        }
        val message = if (confirmed) {
            ShotGoalCopy.purposeConfirmed(purpose, observedLabel)
        } else {
            ShotGoalCopy.purposeUnconfirmed(purpose)
        }
        return ShotGoalMutation(
            ShotGoalActionOutcome.PurposeUpdated(purpose, confirmed, message),
            newState,
            clipUserShotTypeUpdate = userUpdate
        )
    }

    /**
     * 自动归位（录制保存后调用）：用户录制前明确锁定了槽位且素材画质可用时，把该素材（来源 + 整段有效时间）
     * 记为目标的用户确认关联。同一来源与时间段重复调用幂等。
     */
    fun planAutoConfirmLockedSlot(
        state: ShotGoalProjectState,
        projectId: Long,
        slotId: Long,
        filePath: String,
        durationMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): ShotGoalMutation {
        val end = durationMs.coerceAtLeast(0L)
        if (end <= 0L || filePath.isBlank()) {
            return ShotGoalMutation(
                ShotGoalActionOutcome.Rejected(ShotGoalRejectReason.INVALID_RANGE, "素材时长无效，未计入目标进度。"),
                state
            )
        }
        val existing = state.targets.firstOrNull {
            it.slotId == slotId && it.overlapsRange(filePath, 0L, end)
        }
        if (existing != null) {
            return ShotGoalMutation(
                ShotGoalActionOutcome.Confirmed(existing, "", "已确认该素材用于目标分镜。", existing.explicitReuse),
                state
            )
        }
        val target = ConfirmedTarget(
            id = nextTargetId(state.targets, nowMs) + "-auto",
            projectId = projectId,
            sourceKey = filePath,
            startMs = 0L,
            endMs = end,
            slotId = slotId,
            explicitReuse = false,
            acceptedMismatch = false,
            confirmedAtMs = nowMs
        )
        return ShotGoalMutation(
            ShotGoalActionOutcome.Confirmed(target, "", "已自动归位到锁定的目标分镜。", false),
            state.copy(targets = state.targets + target)
        )
    }

    private fun nextTargetId(existing: List<ConfirmedTarget>, nowMs: Long): String {
        val used = existing.map { it.id }.toSet()
        var seq = existing.size + 1
        while (true) {
            val candidate = "t-$nowMs-$seq"
            if (candidate !in used) return candidate
            seq += 1
        }
    }

    private fun nextPurposeId(existing: List<ConfirmedPurpose>, nowMs: Long): String {
        val used = existing.map { it.id }.toSet()
        var seq = existing.size + 1
        while (true) {
            val candidate = "p-$nowMs-$seq"
            if (candidate !in used) return candidate
            seq += 1
        }
    }
}

/** 任务卡 02 统一文案：候选、错配、低画质、复用与用途确认的措辞互不混用。 */
object ShotGoalCopy {
    const val clipMissing = "素材已不存在，未改动关联。"
    const val slotMissing = "目标分镜已不存在，未改动关联。"
    const val invalidRange = "素材有效时间段为空，未计入目标进度。"

    fun alreadyConfirmed(slotTitle: String): String = "「$slotTitle」已确认使用该素材。"

    fun confirmed(slotTitle: String): String = "已确认「$slotTitle」使用该素材，进度已保留（入剪后计入「已入剪」）。"

    fun retargeted(slotTitle: String): String = "已换目标：该素材现在确认用于「$slotTitle」。"

    fun confirmedWithReuse(slotTitle: String, otherTitles: List<String>): String {
        val others = otherTitles.filter { it.isNotBlank() }.joinToString("、")
        return if (others.isBlank()) {
            "已确认「$slotTitle」使用该素材（明确复用同一时间段）。"
        } else {
            "已明确复用同一时间段：同时用于「$others」与「$slotTitle」，复用关系已标明。"
        }
    }

    fun confirmedAcceptedMismatch(slotTitle: String, profile: ClipShotProfile, goal: ShotGoal): String =
        "已确认用于「$slotTitle」：素材实际为「${profile.label}」，与目标「${goal.label}」不符，已按你的确认接受并计入进度。"

    fun rejectedLowQuality(clip: ClipEntity, slotTitle: String): String =
        "已拒绝计入「$slotTitle」：素材画质偏低（清晰 ${clip.sharpnessScore}/稳定 ${clip.stabilityScore}/曝光 ${clip.exposureScore}），未计入目标进度；" +
            "建议补拍，或先在「校准片段标签」把画质改为可用再确认。"

    fun rejectedMismatch(profile: ClipShotProfile, slotTitle: String, goal: ShotGoal): String =
        "已拒绝错配：素材实际为「${profile.label}」，与目标「$slotTitle」（${goal.label}）不符，未计入进度；" +
            "画质良好时可检查目标后换目标，或在「校准片段标签」纠正景别 / 用途。"

    fun needsExplicitReuse(conflictingTitle: String, slotTitle: String): String =
        "该时间段已确认给「$conflictingTitle」；再用作「$slotTitle」需要明确复用（默认一个时间段只支持一个目标）。"

    fun removedConfirmed(slotTitle: String): String = "已移除「$slotTitle」与素材的确认关联，旧素材不会自动重新计入。"
    fun removedLegacy(slotTitle: String): String = "已移除「$slotTitle」的旧版自动关联，并抑制该候选再次自动出现。"
    fun removedCandidate(slotTitle: String): String = "已移除「$slotTitle」的自动候选关联，该素材不会再被自动推荐给此目标。"

    fun purposeConfirmed(purpose: NarrativePurpose, observedLabel: String): String =
        "已确认叙事用途「${purpose.label}」；实际景别保持为「$observedLabel」，不会被改写。"

    fun purposeUnconfirmed(purpose: NarrativePurpose): String = "已取消叙事用途确认「${purpose.label}」。"

    // ---- 报告与提示文案 ----
    fun candidateAdvice(): String =
        "已有同景别/同用途的旧素材仅作为候选：请确认目标、换目标或移除关联（仅靠自动匹配不计为「目标已确认」）。"

    fun mismatchGoodAdvice(goal: ShotGoal, clipLabels: List<String>): String {
        val labels = clipLabels.filter { it.isNotBlank() }.distinct().joinToString("、").ifBlank { "其它景别/用途" }
        return "已有素材与目标「${goal.label}」不符（实际：$labels），但画质良好：请检查目标——换目标、纠正标签或移除关联；未计入完成。"
    }

    fun lowQualityAdvice(guidance: String): String =
        "现有镜头画质偏低（已拒绝计入完成），建议重拍：$guidance；紧急时可截取较稳片段并标注画质限制。"

    fun confirmedInEditAdvice(): String = "目标已确认且已入剪，可进入剪辑台检查构图与叙事位置。"

    fun confirmedNotInEditAdvice(): String = "目标已确认（暂未入剪）：已保留镜头进度，可在剪辑台启用或替换。"

    fun confirmedReuseAdvice(otherTitles: List<String>): String {
        val others = otherTitles.filter { it.isNotBlank() }.joinToString("、")
        return if (others.isBlank()) "目标已确认（明确复用同一时间段）。" else "目标已确认（明确复用同一时间段，同时用于「$others」）。"
    }
}
