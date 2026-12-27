package com.cuelens.app.remedy

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ShotGoal
import com.cuelens.app.model.SlotGapStatus
import org.json.JSONArray
import org.json.JSONObject

/**
 * 任务卡 06 · 收工前可执行的补救方案（纯 Kotlin 模型，可 JVM 单测，不依赖 Android / 网络 / 定位）。
 *
 * 设计口径：
 * - 同一缺口提供四选一：[RemedyAction.SHOOT_NOW] 现在补拍、[RemedyAction.USE_EXISTING] 用已有素材、
 *   [RemedyAction.LATER] 稍后处理、[RemedyAction.SKIP] 本次跳过；用户主动点了「已离开现场」后追加
 *   [RemedyAction.ORAL_NOTE] 口述说明与 [RemedyAction.DROP_ASSERTION] 删掉无法支撑的断言。
 * - 只有「用户确认」（确认目标关系 / 确认补拍候选）才会消除缺口；稍后处理、跳过、口述说明、删断言都不算已拍。
 * - 排序四项依次为：必需程度 → 离场后能否补拍 → 有无可用替代 → 素材有效时长（见 [GapNecessity] /
 *   [GapAfterLeave] / [GapSubstituteKind]）；首屏最多 [LeaveRemedyPlan.FIRST_SCREEN_LIMIT] 条，其余可展开。
 * - 全部状态以 JSON 落在既有 `cuelens_settings`（键 `shot_remedy_project_<id>_v1`），不改 Room schema。
 */
object LeaveRemedyCopy {
    const val TITLE = "收工前检查 · 补救方案"
    const val ORDERING_NOTE = "排序：必需程度 → 离场后能否补拍 → 有无可用替代 → 素材有效时长"
    const val ENGINE_LABEL = "收工补救规则 v1（端侧确定性排序，离线可用，不采集定位）"
    const val AFTER_LEAVE_BANNER =
        "已离开现场：不能现场补拍；优先找本项目真实照片 / 视频 / 录音，或改口述说明、删掉无法支撑的断言。缺少证据的内容保留「待核对」，单纯跳过不算已拍。"
    const val PHOTO_REPLACES_VIDEO = "照片替代视频（静态照片动态运镜，非实拍视频）"
    const val SKIP_NOT_SHOT = "本次跳过（不算已拍）"
    const val LATER_NOT_SHOT = "稍后处理（未拍）"
    const val ORAL_PENDING_LABEL = "口述说明（非画面证据 · 待核对）"
    const val ASSERTION_DROPPED_LABEL = "已删无法支撑的断言（未拍 · 待核对）"
    const val PENDING_CONFIRM_LABEL = "已录 / 已选 · 待你确认"
    const val CLOSE_BUTTON = "关闭"
    const val GO_EDIT_BUTTON = "直接剪辑"
    const val SHOOT_BUTTON = "现在补拍"
    const val USE_EXISTING_BUTTON = "用已有素材"
    const val LATER_BUTTON = "稍后处理"
    const val SKIP_BUTTON = "本次跳过"
    const val ORAL_BUTTON = "口述说明"
    const val DROP_ASSERTION_BUTTON = "删掉无法支撑的断言"
    const val LEFT_SCENE_BUTTON = "我已离开现场"
    const val UNDO_LEFT_SCENE_BUTTON = "撤销已离开现场"
    const val RESET_BUTTON = "重新处理"
    const val CONFIRM_CANDIDATE_BUTTON = "确认用于该分镜"
}

/** 同一缺口的可选处置（四选一 + 离场后的两种替代）。 */
enum class RemedyAction(val label: String) {
    SHOOT_NOW("现在补拍"),
    USE_EXISTING("用已有素材"),
    LATER("稍后处理"),
    SKIP("本次跳过"),
    ORAL_NOTE("口述说明"),
    DROP_ASSERTION("删掉无法支撑的断言");

    val isDeferred: Boolean
        get() = this == LATER || this == SKIP || this == ORAL_NOTE || this == DROP_ASSERTION
}

/** 本项目真实素材类型：照片（静态照片动态运镜）/ 视频 / 录音 / 原话（非画面证据）。 */
enum class RemedyMediaKind(val label: String) {
    PHOTO("照片"),
    VIDEO("视频"),
    AUDIO("录音"),
    ORAL("原话/口述")
}

/**
 * 素材有效区间（任务卡 05 统一口径：源媒体毫秒半开区间 `[startMs, endMs)`）。
 * 任务卡 06 的「素材有效时长 / 有效区间」与任务卡 09 的试看序列、草稿裁剪共用这一份结果，不各算一遍。
 */
data class MaterialWindow(
    val startMs: Long,
    val endMs: Long,
    val sourceLabel: String
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    val isEmpty: Boolean get() = endMs <= startMs

    companion object {
        val EMPTY = MaterialWindow(0L, 0L, LeaveRemedyEngine.RANGE_SOURCE_CURRENT_TRIM)
    }
}

/** 排序第 1 项：必需程度（高 → 低）。 */
enum class GapNecessity(val rank: Int, val label: String) {
    MISSING_ESSENTIAL(2, "必需（完全缺失）"),
    LOW_QUALITY_IMPROVE(1, "必需（画质偏低待改善）")
}

/** 排序第 2 项：离场后能否补拍（不能 → 能后录）。 */
enum class GapAfterLeave(val rank: Int, val label: String) {
    CANNOT_RESHOOT(0, "离场后无法补拍"),
    CAN_RECORD_LATER(1, "离场后可后录口述")
}

/** 排序第 3 项：有无可用替代（无 → 口述兜底 → 照片 → 录音 → 视频）。 */
enum class GapSubstituteKind(val rank: Int, val label: String) {
    NONE(0, "无可用替代"),
    ORAL_FALLBACK(1, "可改口述说明或保留原话"),
    PROJECT_PHOTO(2, "本项目有照片可替代"),
    PROJECT_AUDIO(3, "本项目有录音可替代"),
    PROJECT_VIDEO(4, "本项目有视频可替代");

    val hasProjectAsset: Boolean
        get() = this == PROJECT_PHOTO || this == PROJECT_AUDIO || this == PROJECT_VIDEO
}

/** 一条待处理 / 暂缓 / 待确认的补救项状态。 */
enum class RemedyEntryState(val label: String) {
    OPEN("待处理"),
    PENDING_CONFIRM("已录/已选，待确认"),
    LATER("稍后处理（未拍）"),
    SKIPPED("本次跳过（不算已拍）"),
    ORAL_PENDING("口述说明（非画面证据 · 待核对）"),
    ASSERTION_DROPPED("已删无法支撑的断言（未拍 · 待核对）")
}

/** 用户在某条缺口上的一次处置记录（按槽位只保留最新一条）。 */
data class GapRemedyRecord(
    val slotId: Long,
    val action: RemedyAction,
    val clipId: Long? = null,
    val taskId: String? = null,
    val note: String = "",
    /** 仅当用户确认了关系（确认目标 / 确认补拍候选）时非空；未确认为空。 */
    val confirmedAtMs: Long? = null,
    val updatedAtMs: Long = 0L
) {
    val isConfirmed: Boolean get() = confirmedAtMs != null

    fun toJson(): JSONObject = JSONObject()
        .put("slotId", slotId)
        .put("action", action.name)
        .put("clipId", clipId ?: JSONObject.NULL)
        .put("taskId", taskId ?: JSONObject.NULL)
        .put("note", note)
        .put("confirmedAtMs", confirmedAtMs ?: JSONObject.NULL)
        .put("updatedAtMs", updatedAtMs)

    companion object {
        fun fromJson(o: JSONObject): GapRemedyRecord? {
            val slotId = o.optLong("slotId", -1L)
            if (slotId <= 0L) return null
            val action = RemedyAction.entries.firstOrNull { it.name == o.optString("action", "") } ?: return null
            return GapRemedyRecord(
                slotId = slotId,
                action = action,
                clipId = if (o.isNull("clipId")) null else o.optLong("clipId", 0L).takeIf { it > 0L },
                taskId = if (o.isNull("taskId")) null else o.optString("taskId", "").ifBlank { null },
                note = o.optString("note", ""),
                confirmedAtMs = if (o.isNull("confirmedAtMs")) null else o.optLong("confirmedAtMs", 0L).takeIf { it > 0L },
                updatedAtMs = o.optLong("updatedAtMs", 0L)
            )
        }
    }
}

/** 用户选择删掉的「无法支撑的断言」（文字 + 关联的待核对事实行 id）。 */
data class DroppedAssertion(
    val slotId: Long,
    val text: String,
    val factIds: List<Long> = emptyList(),
    val droppedAtMs: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject()
        .put("slotId", slotId)
        .put("text", text)
        .put("factIds", JSONArray().apply { factIds.forEach { put(it) } })
        .put("droppedAtMs", droppedAtMs)

    companion object {
        fun fromJson(o: JSONObject): DroppedAssertion? {
            val slotId = o.optLong("slotId", -1L)
            if (slotId <= 0L) return null
            val arr = o.optJSONArray("factIds")
            val ids = if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
                arr.optLong(i, 0L).takeIf { it > 0L }
            }
            return DroppedAssertion(
                slotId = slotId,
                text = o.optString("text", ""),
                factIds = ids,
                droppedAtMs = o.optLong("droppedAtMs", 0L)
            )
        }
    }
}

/**
 * 一次「现在补拍」任务：带分镜 [slotId] 与任务标识 [taskId] 进入取景器；录制候选入库后记录 [candidateClipId]，
 * 只有用户确认（预览插入 / 确认关系）后才清除本待办并消除缺口。
 */
data class PendingRemedyShoot(
    val taskId: String,
    val slotId: Long,
    val title: String,
    val startedAtMs: Long,
    val candidateClipId: Long? = null
) {
    fun toJson(): JSONObject = JSONObject()
        .put("taskId", taskId)
        .put("slotId", slotId)
        .put("title", title)
        .put("startedAtMs", startedAtMs)
        .put("candidateClipId", candidateClipId ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject?): PendingRemedyShoot? {
            if (o == null) return null
            val taskId = o.optString("taskId", "")
            val slotId = o.optLong("slotId", -1L)
            if (taskId.isBlank() || slotId <= 0L) return null
            return PendingRemedyShoot(
                taskId = taskId,
                slotId = slotId,
                title = o.optString("title", ""),
                startedAtMs = o.optLong("startedAtMs", 0L),
                candidateClipId = if (o.isNull("candidateClipId")) null else o.optLong("candidateClipId", 0L).takeIf { it > 0L }
            )
        }
    }
}

/** 项目级补救状态（键 `shot_remedy_project_<projectId>_v1`，按项目隔离，重启保留）。 */
data class LeaveRemedyState(
    val projectId: Long,
    /** 用户主动点击「我已离开现场」的时刻；null 表示尚未离场（仍可现场补拍）。 */
    val leftSceneAtMs: Long? = null,
    val pendingShoot: PendingRemedyShoot? = null,
    val records: List<GapRemedyRecord> = emptyList(),
    val droppedAssertions: List<DroppedAssertion> = emptyList(),
    /** 上次已提示（或关闭）时的实质性缺口指纹：同项目同指纹不反复弹窗。 */
    val promptFingerprint: String? = null
) {
    val leftScene: Boolean get() = leftSceneAtMs != null

    fun recordFor(slotId: Long): GapRemedyRecord? = records.lastOrNull { it.slotId == slotId }

    fun droppedFor(slotId: Long): DroppedAssertion? = droppedAssertions.lastOrNull { it.slotId == slotId }

    fun isEmpty(): Boolean =
        leftSceneAtMs == null && pendingShoot == null && records.isEmpty() && droppedAssertions.isEmpty() && promptFingerprint == null
}

/** JSON 编解码（容错：损坏内容降级为空状态；旧版本 / 未知字段忽略）。 */
object LeaveRemedyCodec {
    fun encode(state: LeaveRemedyState): String = JSONObject()
        .put("v", 1)
        .put("projectId", state.projectId)
        .put("leftSceneAtMs", state.leftSceneAtMs ?: JSONObject.NULL)
        .put("pendingShoot", state.pendingShoot?.toJson() ?: JSONObject.NULL)
        .put("records", JSONArray().apply { state.records.forEach { put(it.toJson()) } })
        .put("droppedAssertions", JSONArray().apply { state.droppedAssertions.forEach { put(it.toJson()) } })
        .put("promptFingerprint", state.promptFingerprint ?: JSONObject.NULL)
        .toString()

    fun decode(projectId: Long, raw: String?): LeaveRemedyState {
        if (raw.isNullOrBlank()) return LeaveRemedyState(projectId)
        return runCatching {
            val root = JSONObject(raw)
            val records = root.optJSONArray("records")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(GapRemedyRecord::fromJson) }
            }.orEmpty()
            val dropped = root.optJSONArray("droppedAssertions")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(DroppedAssertion::fromJson) }
            }.orEmpty()
            LeaveRemedyState(
                projectId = projectId,
                leftSceneAtMs = if (root.isNull("leftSceneAtMs")) null else root.optLong("leftSceneAtMs", 0L).takeIf { it > 0L },
                pendingShoot = if (root.isNull("pendingShoot")) null else PendingRemedyShoot.fromJson(root.optJSONObject("pendingShoot")),
                records = records,
                droppedAssertions = dropped,
                promptFingerprint = if (root.isNull("promptFingerprint")) null else root.optString("promptFingerprint", "").ifBlank { null }
            )
        }.getOrDefault(LeaveRemedyState(projectId))
    }
}

/**
 * 纯状态迁移（不读写存储）：仓库层 / ViewModel 与 JVM 单测共用同一套规则。
 * 关键不变量：只有 [confirmShoot] / [confirmUseExisting] 会写入 `confirmedAtMs`；其余处置都不消除缺口。
 */
object RemedyTransitions {

    fun markPromptSeen(state: LeaveRemedyState, fingerprint: String): LeaveRemedyState =
        if (state.promptFingerprint == fingerprint) state else state.copy(promptFingerprint = fingerprint)

    fun setLeftScene(state: LeaveRemedyState, left: Boolean, nowMs: Long): LeaveRemedyState =
        state.copy(leftSceneAtMs = if (left) (state.leftSceneAtMs ?: nowMs) else null)

    /** 开始（或重新开始）某个分镜的现场补拍：写入待办任务标识；清除该槽位旧的暂缓 / 跳过 / 口述 / 删断言处置。 */
    fun startShoot(
        state: LeaveRemedyState,
        taskId: String,
        slotId: Long,
        title: String,
        nowMs: Long
    ): LeaveRemedyState = state.copy(
        pendingShoot = PendingRemedyShoot(
            taskId = taskId,
            slotId = slotId,
            title = title,
            startedAtMs = nowMs,
            candidateClipId = null
        ),
        records = state.records.filterNot { it.slotId == slotId && it.action.isDeferred },
        droppedAssertions = state.droppedAssertions.filterNot { it.slotId == slotId }
    )

    /** 补拍候选入库：仅当待办任务标识一致时记录候选片段（未确认，不消除缺口）。 */
    fun noteCandidate(state: LeaveRemedyState, taskId: String, clipId: Long): LeaveRemedyState {
        val pending = state.pendingShoot?.takeIf { it.taskId == taskId } ?: return state
        if (pending.candidateClipId == clipId) return state
        return state.copy(pendingShoot = pending.copy(candidateClipId = clipId))
    }

    /** 用户点「重新拍摄」：旧候选仍留素材库，但不再作为本待办的待确认候选。 */
    fun clearCandidate(state: LeaveRemedyState, taskId: String): LeaveRemedyState {
        val pending = state.pendingShoot?.takeIf { it.taskId == taskId } ?: return state
        if (pending.candidateClipId == null) return state
        return state.copy(pendingShoot = pending.copy(candidateClipId = null))
    }

    /** 用户确认补拍候选（预览插入 / 替换成功）：记录确认并清除待办，缺口才真正消除。 */
    fun confirmShoot(state: LeaveRemedyState, taskId: String, clipId: Long, nowMs: Long): LeaveRemedyState {
        val pending = state.pendingShoot?.takeIf { it.taskId == taskId } ?: return state
        val record = GapRemedyRecord(
            slotId = pending.slotId,
            action = RemedyAction.SHOOT_NOW,
            clipId = clipId.takeIf { it > 0L },
            taskId = taskId,
            confirmedAtMs = nowMs,
            updatedAtMs = nowMs
        )
        return state.copy(
            pendingShoot = null,
            records = state.records.filterNot { it.slotId == pending.slotId } + record,
            droppedAssertions = state.droppedAssertions.filterNot { it.slotId == pending.slotId }
        )
    }

    /** 用户确认「用已有素材」（先试看、再确认关系）：记录确认；若该分镜有待确认补拍则一并结束。 */
    fun confirmUseExisting(
        state: LeaveRemedyState,
        slotId: Long,
        clipId: Long,
        taskId: String? = state.pendingShoot?.takeIf { it.slotId == slotId }?.taskId,
        nowMs: Long
    ): LeaveRemedyState {
        val pending = state.pendingShoot?.takeIf { it.slotId == slotId }
        val record = GapRemedyRecord(
            slotId = slotId,
            action = RemedyAction.USE_EXISTING,
            clipId = clipId.takeIf { it > 0L },
            taskId = taskId ?: pending?.taskId,
            confirmedAtMs = nowMs,
            updatedAtMs = nowMs
        )
        return state.copy(
            pendingShoot = if (pending != null) null else state.pendingShoot,
            records = state.records.filterNot { it.slotId == slotId } + record,
            droppedAssertions = state.droppedAssertions.filterNot { it.slotId == slotId }
        )
    }

    /** 非确认类处置：稍后处理 / 本次跳过 / 口述说明 / 删掉无法支撑的断言（都不写 confirmedAtMs，不算已拍）。 */
    fun defer(
        state: LeaveRemedyState,
        slotId: Long,
        action: RemedyAction,
        note: String = "",
        nowMs: Long,
        factIds: List<Long> = emptyList()
    ): LeaveRemedyState {
        require(action.isDeferred) { "defer 只接受稍后 / 跳过 / 口述 / 删断言" }
        val pending = state.pendingShoot?.takeIf { it.slotId == slotId }
        val record = GapRemedyRecord(
            slotId = slotId,
            action = action,
            note = note.trim(),
            taskId = pending?.taskId,
            confirmedAtMs = null,
            updatedAtMs = nowMs
        )
        val dropped = if (action == RemedyAction.DROP_ASSERTION) {
            state.droppedAssertions.filterNot { it.slotId == slotId } +
                DroppedAssertion(slotId = slotId, text = note.trim(), factIds = factIds.distinct(), droppedAtMs = nowMs)
        } else {
            state.droppedAssertions.filterNot { it.slotId == slotId }
        }
        return state.copy(
            pendingShoot = if (pending != null) null else state.pendingShoot,
            records = state.records.filterNot { it.slotId == slotId } + record,
            droppedAssertions = dropped
        )
    }

    /** 撤销某槽位的暂缓 / 跳过 / 口述 / 删断言记录，回到「待处理」（引擎仍缺该分镜时重新进入建议）。 */
    fun resetDisposition(state: LeaveRemedyState, slotId: Long): LeaveRemedyState {
        val remaining = state.records.filterNot { it.slotId == slotId && it.action.isDeferred }
        if (remaining.size == state.records.size) return state
        return state.copy(
            records = remaining,
            droppedAssertions = state.droppedAssertions.filterNot { it.slotId == slotId }
        )
    }
}

/** 一条可试看、可确认的「已有素材」候选（本项目真实照片 / 视频 / 录音或该分镜自有候选）。 */
data class RemedySubstitute(
    val clip: ClipEntity,
    val kind: RemedyMediaKind,
    val kindLabel: String,
    /** 来自身的候选 / 低画质素材，还是本项目其它真实素材。 */
    val ownMaterial: Boolean,
    val relationLabel: String,
    val sourceLabel: String,
    val effectiveDurationMs: Long,
    val effectiveStartMs: Long = 0L,
    /** 半开区间终点（源媒体毫秒）；<= effectiveStartMs 时表示未提供区间。 */
    val effectiveEndMs: Long = 0L,
    val score: Int,
    val linkedOtherSlotTitle: String? = null
) {
    val clipId: Long get() = clip.id
}

data class RemedyFactNote(
    val id: Long,
    val label: String,
    val value: String
)

data class RemedyEntry(
    val slotId: Long,
    val orderIndex: Int,
    val title: String,
    val goal: ShotGoal,
    val guidance: String,
    val engineStatus: SlotGapStatus,
    val state: RemedyEntryState,
    val stateLabel: String,
    val necessity: GapNecessity,
    val afterLeave: GapAfterLeave,
    val substituteKind: GapSubstituteKind,
    val usableDurationMs: Long,
    val estimatedShootSeconds: Int,
    val estimatedTimeLabel: String,
    /** 一句可核对的理由（必需程度 / 离场后能否补拍 / 有无可用替代 / 素材有效时长 + 推荐动作）。 */
    val reasonLine: String,
    /** 离场后的补充提示（未离场为空串）。 */
    val afterLeaveHint: String,
    val note: String = "",
    val pendingTaskId: String? = null,
    val pendingClipId: Long? = null,
    /** 待确认补拍 / 已选素材的候选片段本身（供弹窗内先试看；未入剪也保留，不改动其数据）。 */
    val pendingClip: ClipEntity? = null,
    /** 待确认候选的有效区间（任务卡 05 口径）；供 09 试看 / 草稿分离使用，不改片段数据。 */
    val pendingEffectiveStartMs: Long = 0L,
    val pendingEffectiveEndMs: Long = 0L,
    val pendingEffectiveRangeSource: String = "",
    val substitutes: List<RemedySubstitute> = emptyList(),
    val relatedFactNotes: List<RemedyFactNote> = emptyList(),
    val relatedAssertions: List<String> = emptyList()
) {
    /** 该槽位在引擎口径下仍是缺口（跳过 / 口述 / 删断言 / 待确认都仍是缺口；不算已拍）。 */
    val isGap: Boolean get() = engineStatus != SlotGapStatus.COVERED
}

data class RemedyResolved(
    val slotId: Long,
    val title: String,
    val goal: ShotGoal,
    /** 确认所用素材类型：照片 / 视频 / 录音 / 口述；未找到片段时为 null。 */
    val mediaKind: RemedyMediaKind?,
    val clipId: Long?,
    val inEdit: Boolean,
    val confirmedViaRemedy: Boolean,
    val summary: String,
    /** 已确认真实素材的有效区间（任务卡 05 口径；clip 缺失时为空区间）。 */
    val effectiveStartMs: Long = 0L,
    val effectiveEndMs: Long = 0L,
    val rangeSourceLabel: String = "",
    /** 是否为用户明确复用的同一段素材（只有显式复用才会出现在多个分镜）。 */
    val reused: Boolean = false
)

/** 引擎已判定「有素材 · 候选待确认」的槽位：不算缺口、不要求重拍，但可试看并确认关系。 */
data class RemedyCandidateOffer(
    val slotId: Long,
    val title: String,
    val goalLabel: String,
    val summary: String,
    val substitutes: List<RemedySubstitute>
)

data class LeaveRemedyPlan(
    val projectId: Long,
    val projectTitle: String,
    val isDemoData: Boolean,
    val leftScene: Boolean,
    /** 项目里是否有相机实拍视频（「去剪辑」自动触发收工检查的前提；纯导入项目为 false，可在首页 / 剪辑台主动查看）。 */
    val cameraVideoPresent: Boolean,
    val engineLabel: String,
    val orderingNote: String,
    val summaryLine: String,
    val totalSlots: Int,
    val engineGapCount: Int,
    val coveredSlots: Int,
    val confirmedSlots: Int,
    val inEditSlots: Int,
    val openEntries: List<RemedyEntry>,
    val firstScreen: List<RemedyEntry>,
    val moreOpen: List<RemedyEntry>,
    val pendingEntries: List<RemedyEntry>,
    val deferredEntries: List<RemedyEntry>,
    val candidateOffers: List<RemedyCandidateOffer>,
    val resolved: List<RemedyResolved>,
    val unverifiedFacts: List<RemedyFactNote>,
    val optionalRetakeSlotId: Long?,
    val optionalRetakeTitle: String?,
    /** 实质性缺口指纹：同项目同指纹不反复弹出；缺口完成 / 新增 / 状态变化 / 替代出现 / 候选入库时变化。 */
    val fingerprint: String,
    val needsAttention: Boolean,
    val allComplete: Boolean,
    val leftSceneAtMs: Long? = null
) {
    val moreOpenCount: Int get() = moreOpen.size
    val anyGap: Boolean get() = engineGapCount > 0
    val deferredNotShotCount: Int get() = deferredEntries.size
    val pendingVerificationCount: Int get() = deferredEntries.size + unverifiedFacts.size

    companion object {
        const val FIRST_SCREEN_LIMIT = 2
    }
}
