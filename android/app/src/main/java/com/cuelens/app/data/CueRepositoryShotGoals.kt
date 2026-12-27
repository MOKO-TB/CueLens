package com.cuelens.app.data

import androidx.room.withTransaction
import com.cuelens.app.edge.ShotGoalCopy
import com.cuelens.app.edge.ShotGoalEngine
import com.cuelens.app.edge.ShotGoalMutation
import com.cuelens.app.model.ConfirmedPurpose
import com.cuelens.app.model.NarrativePurpose
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotGoalActionOutcome
import com.cuelens.app.model.ShotGoalRejectReason
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.model.ShotSize
import kotlinx.coroutines.sync.withLock

/**
 * 任务卡 02 · 仓库层的分镜目标操作：确认目标、换目标、移除关联、确认叙事用途，以及保存录制时的自动归位。
 *
 * 纯逻辑判定全部在 [ShotGoalEngine] 中完成（可 JVM 单测）；这里只负责加锁、读取当前片段/槽位与状态、
 * 把结果落盘（既有 SharedPreferences 键 `shot_goal_project_<id>_v1`）并同步片段行上的兼容字段
 * （`slotId` / `userShotType`）。
 */
internal fun CueRepository.getShotGoalState(projectId: Long): ShotGoalProjectState =
    shotGoalStore.get(projectId)

/** 确认素材用于某个分镜目标（默认仅支持一个目标；重叠时间段需显式 allowReuse）。 */
internal suspend fun CueRepository.confirmClipTarget(
    clipId: Long,
    slotId: Long,
    allowReuse: Boolean = false,
    acceptMismatch: Boolean = false,
    nowMs: Long = System.currentTimeMillis()
): ShotGoalActionOutcome = applyShotGoalMutation(clipId) { clips, slots, _, state ->
    ShotGoalEngine.planConfirmTarget(
        clips = clips,
        slots = slots,
        state = state,
        clipId = clipId,
        slotId = slotId,
        allowReuse = allowReuse,
        acceptMismatch = acceptMismatch,
        replaceExistingForClip = false,
        nowMs = nowMs
    )
}

/** 换目标：把素材从原目标迁移到新目标。 */
internal suspend fun CueRepository.changeClipTarget(
    clipId: Long,
    newSlotId: Long,
    allowReuse: Boolean = false,
    acceptMismatch: Boolean = false,
    nowMs: Long = System.currentTimeMillis()
): ShotGoalActionOutcome = applyShotGoalMutation(clipId) { clips, slots, _, state ->
    ShotGoalEngine.planChangeTarget(
        clips = clips,
        slots = slots,
        state = state,
        clipId = clipId,
        newSlotId = newSlotId,
        allowReuse = allowReuse,
        acceptMismatch = acceptMismatch,
        nowMs = nowMs
    )
}

/** 移除素材与目标的关联（含旧版自动关联 / 自动候选的抑制）。 */
internal suspend fun CueRepository.removeClipAssociation(
    clipId: Long,
    slotId: Long
): ShotGoalActionOutcome = applyShotGoalMutation(clipId) { clips, slots, _, state ->
    ShotGoalEngine.planRemoveAssociation(
        clips = clips,
        slots = slots,
        state = state,
        clipId = clipId,
        slotId = slotId
    )
}

/**
 * 任务卡 09 · 试看序列「换片」：把某分镜已确认的旧素材替换为新素材（先移除旧目标，再按统一引擎确认新目标）。
 * 纯逻辑先判定（[ShotGoalEngine.planReplaceConfirmedForSlot]），被拒时不改动任何状态；只有成功才在同一事务里
 * 更新确认状态、旧片段 slotId 清空与新片段 slotId 绑定。只改目标关联，不改原片、场记、字幕、事实与时间线裁剪。
 */
internal suspend fun CueRepository.replaceConfirmedClipForSlotImpl(
    projectId: Long,
    slotId: Long,
    newClipId: Long,
    nowMs: Long = System.currentTimeMillis()
): ShotGoalActionOutcome = editFenceMutex.withLock {
    val newClip = dao.getClip(newClipId)
        ?: return@withLock ShotGoalActionOutcome.Rejected(ShotGoalRejectReason.CLIP_MISSING, ShotGoalCopy.clipMissing)
    if (newClip.projectId != projectId) {
        return@withLock ShotGoalActionOutcome.Rejected(ShotGoalRejectReason.CLIP_MISSING, ShotGoalCopy.clipMissing)
    }
    val clips = dao.getClipsForProject(projectId)
    val slots = dao.getSlots(projectId)
    val state = shotGoalStore.get(projectId)
    val mutation = ShotGoalEngine.planReplaceConfirmedForSlot(
        clips = clips,
        slots = slots,
        state = state,
        slotId = slotId,
        newClipId = newClipId,
        allowReuse = false,
        acceptMismatch = true,
        nowMs = nowMs
    )
    val outcome = mutation.outcome
    if (outcome !is ShotGoalActionOutcome.Confirmed) return@withLock outcome
    CueDatabase.getInstance(appContext).withTransaction {
        shotGoalStore.save(projectId, mutation.state)
        clips.filter { it.slotId == slotId && it.id != newClipId }.forEach { old ->
            dao.updateClip(old.copy(slotId = null))
        }
        val fresh = dao.getClip(newClipId)
        if (fresh != null) dao.updateClip(fresh.copy(slotId = slotId))
        touchProject(projectId)
    }
    outcome
}

/** 确认 / 取消确认叙事用途（转场 / 互动 / 口述）；不改变实际观测景别。 */
internal suspend fun CueRepository.setClipPurposeConfirmed(
    clipId: Long,
    purpose: NarrativePurpose,
    confirmed: Boolean,
    nowMs: Long = System.currentTimeMillis()
): ShotGoalActionOutcome = applyShotGoalMutation(clipId) { clips, _, _, state ->
    ShotGoalEngine.planSetPurpose(
        clips = clips,
        state = state,
        clipId = clipId,
        purpose = purpose,
        confirmed = confirmed,
        nowMs = nowMs
    )
}

/**
 * 片段标签校准（实际景别 + 叙事用途 + 画质）：实际景别写入 userShotType（景别枚举），
 * 叙事用途写入持久化的 ConfirmedPurpose（可与景别叠加，例如「中景 + 口述」），画质写入 userQualityLabel。
 * 用户纠正优先于自动观测与旧六类枚举；size 为 null 表示回到自动景别。
 */
internal suspend fun CueRepository.applyClipProfileCorrection(
    clipId: Long,
    size: ShotSize?,
    purposes: Set<NarrativePurpose>,
    quality: QualityLabel,
    nowMs: Long = System.currentTimeMillis()
): String = editFenceMutex.withLock {
    val clip = dao.getClip(clipId) ?: return@withLock "素材已不存在，未保存校准。"
    val projectId = clip.projectId
    val key = ShotGoalEngine.sourceKey(clip)
    val range = ShotGoalEngine.effectiveRange(clip)
    if (range.first >= range.last) return@withLock "素材有效时间段为空，未保存校准。"
    val start = range.first
    val end = range.last + 1
    val state = shotGoalStore.get(projectId)
    val remaining = state.purposes.filterNot { it.overlapsRange(key, start, end) }
    val newPurposes = remaining + purposes.sortedBy { it.ordinal }.mapIndexed { idx, purpose ->
        ConfirmedPurpose(
            id = "p-$nowMs-${state.purposes.size + idx + 1}",
            projectId = projectId,
            sourceKey = key,
            startMs = start,
            endMs = end,
            purpose = purpose,
            confirmedAtMs = nowMs
        )
    }
    shotGoalStore.save(projectId, state.copy(purposes = newPurposes))
    // 兼容旧展示字段 userShotType：选了景别 → 景别纠正；否则有确认用途 → 取首个用途；都没有 → 清空纠正回到自动。
    val newUserShotType = size?.legacyType?.name
        ?: purposes.sortedBy { it.ordinal }.firstOrNull()?.legacyType?.name
    CueDatabase.getInstance(appContext).withTransaction {
        dao.updateClip(clip.copy(userShotType = newUserShotType, userQualityLabel = quality.name))
        touchProject(projectId)
    }
    val updated = dao.getClip(clipId) ?: clip
    val profile = ShotGoalEngine.profileOf(updated, newPurposes)
    val purposeText = profile.purposes.joinToString("、") { "${it.purpose.label}（${it.source.label}）" }.ifBlank { "无" }
    "已保存校准：实际景别「${profile.observedSize?.label ?: "待确认"}」（${profile.sizeSource.label}），叙事用途「$purposeText」，画质「${quality.displayName}」。"
}

/**
 * 录制保存后自动归位：把「锁定槽位时拍下的可用素材」记录为该目标的用户确认关联
 * （来源 = 文件路径，有效时间段 = 整段时长）。仅当票据带有用户明确锁定的槽位且素材画质可用时调用；
 * 低画质素材仍会被拒绝，只作为素材库候选。
 */
internal fun CueRepository.recordAutoConfirmedTargetForLockedSlot(
    projectId: Long,
    slotId: Long,
    filePath: String,
    durationMs: Long,
    nowMs: Long = System.currentTimeMillis()
): ShotGoalActionOutcome {
    val state = shotGoalStore.get(projectId)
    val mutation = ShotGoalEngine.planAutoConfirmLockedSlot(
        state = state,
        projectId = projectId,
        slotId = slotId,
        filePath = filePath,
        durationMs = durationMs,
        nowMs = nowMs
    )
    if (mutation.outcome is ShotGoalActionOutcome.Confirmed && mutation.state != state) {
        shotGoalStore.save(projectId, mutation.state)
    }
    return mutation.outcome
}

/** 删除片段后按来源清理：某来源已无任何片段时，移除对应目标关联 / 用途确认 / 已移除候选。 */
internal fun CueRepository.pruneShotGoalStateAfterDelete(projectId: Long, remainingClips: List<ClipEntity>) {
    val state = shotGoalStore.get(projectId)
    if (state.targets.isEmpty() && state.purposes.isEmpty() && state.dismissed.isEmpty()) return
    val sources = remainingClips.map { ShotGoalEngine.sourceKey(it) }.toSet()
    val next = state.copy(
        targets = state.targets.filter { it.sourceKey in sources },
        purposes = state.purposes.filter { it.sourceKey in sources },
        dismissed = state.dismissed.filter { it.sourceKey in sources }
    )
    if (next != state) shotGoalStore.save(projectId, next)
}

/** 槽位重建后按「原顺序 + 目标类型」把已确认目标关联与已移除候选迁移到新槽位 id。 */
internal fun CueRepository.remapShotGoalStateAfterSlotReplace(
    projectId: Long,
    oldSlots: List<ShotSlotEntity>,
    newSlots: List<ShotSlotEntity>
) {
    val state = shotGoalStore.get(projectId)
    if (state.targets.isEmpty() && state.dismissed.isEmpty()) return
    val oldById = oldSlots.associateBy { it.id }
    fun mapSlot(oldSlotId: Long): Long? {
        val old = oldById[oldSlotId] ?: return null
        return (newSlots.firstOrNull { it.orderIndex == old.orderIndex && it.shotType == old.shotType }
            ?: newSlots.firstOrNull { it.orderIndex == old.orderIndex }
            ?: newSlots.firstOrNull { it.shotType == old.shotType })?.id
    }
    val next = state.copy(
        targets = state.targets.mapNotNull { t -> mapSlot(t.slotId)?.let { t.copy(slotId = it) } },
        dismissed = state.dismissed.mapNotNull { d -> mapSlot(d.slotId)?.let { d.copy(slotId = it) } }
    )
    if (next != state) shotGoalStore.save(projectId, next)
}

private suspend fun CueRepository.applyShotGoalMutation(
    clipId: Long,
    plan: (clips: List<ClipEntity>, slots: List<ShotSlotEntity>, projectId: Long, state: ShotGoalProjectState) -> ShotGoalMutation
): ShotGoalActionOutcome = editFenceMutex.withLock {
    val clip = dao.getClip(clipId)
    if (clip == null) {
        // 片段不存在：仍走纯逻辑给出统一拒绝文案（不落盘）。
        return@withLock plan(emptyList(), emptyList(), 0L, ShotGoalProjectState()).outcome
    }
    val projectId = clip.projectId
    val clips = dao.getClipsForProject(projectId)
    val slots = dao.getSlots(projectId)
    val state = shotGoalStore.get(projectId)
    val mutation = plan(clips, slots, projectId, state)
    persistShotGoalMutation(projectId, mutation)
    mutation.outcome
}

private suspend fun CueRepository.persistShotGoalMutation(
    projectId: Long,
    mutation: ShotGoalMutation
) {
    val outcome = mutation.outcome
    val shouldPersist = outcome is ShotGoalActionOutcome.Confirmed ||
        outcome is ShotGoalActionOutcome.Removed ||
        outcome is ShotGoalActionOutcome.PurposeUpdated
    if (shouldPersist) {
        shotGoalStore.save(projectId, mutation.state)
    }
    val slotUpdate = mutation.clipSlotIdUpdate
    val userTypeUpdate = mutation.clipUserShotTypeUpdate
    if (slotUpdate != null || userTypeUpdate != null) {
        CueDatabase.getInstance(appContext).withTransaction {
            if (slotUpdate != null) {
                val target = dao.getClip(slotUpdate.first)
                if (target != null && target.projectId == projectId) {
                    dao.updateClip(target.copy(slotId = slotUpdate.second))
                }
            }
            if (userTypeUpdate != null) {
                val target = dao.getClip(userTypeUpdate.first)
                if (target != null && target.projectId == projectId) {
                    dao.updateClip(target.copy(userShotType = userTypeUpdate.second))
                }
            }
            touchProject(projectId)
        }
    }
}
