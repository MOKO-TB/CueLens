package com.cuelens.app.animatic

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.remedy.RemedyEntry
import com.cuelens.app.remedy.RemedyMediaKind

/**
 * 任务卡 09 · 用已拍素材试看，还剩 30 秒该拍什么（纯 Kotlin 模型，可 JVM 单测，不依赖 Android / 网络 / 定位）。
 *
 * 口径与任务卡 02 / 05 / 06 保持同源：
 * - 序列直接由任务卡 06 的 [com.cuelens.app.remedy.LeaveRemedyPlan] 派生，不新建另一套分镜匹配 / 缺口状态；
 * - 已确认目标使用真实素材的有效范围（任务卡 05：手动锁定 → 已确认应用 → 稳定推荐 → 当前裁剪）；
 * - 未确认候选只标「待选」，缺口用明确的文字占位（[AnimaticCopy.PLACEHOLDER_PREFIX] 开头）；
 * - 试看序列、占位文字、跳过 / 恢复 / 重排 / 换片预览 / 固定项都只存在于临时会话 [AnimaticSession]；
 *   只有用户主动「生成草稿」时，才只用已确认真实素材写时间线版本，并保留旧版本。
 */
object AnimaticCopy {
    const val TITLE = "用已拍素材试看 · 还剩 30 秒该拍什么"
    const val ENGINE_LABEL = "分镜试看序列 v1（端侧确定性规则，离线可用；占位文字仅临时试看，不写入时间线 / 素材库 / 事实账本 / 完成率）"
    /** 临时文字占位的统一前缀：只在试看序列出现，永远不会进入正式导出、素材库、事实账本或完成率。 */
    const val PLACEHOLDER_PREFIX = "【临时占位"
    const val PREVIEW_MODE_LABEL = "试看序列（分镜顺序）"
    const val EDIT_MODE_LABEL = "现有剪辑稿（比较）"
    const val REAL_LABEL = "已确认真实素材"
    const val CANDIDATE_LABEL = "待选 · 未确认候选（不写入草稿）"
    const val GAP_LABEL = "缺口占位（未拍）"
    const val DRAFT_OLD_VERSION_NAME = "草稿前旧版"
    const val DRAFT_NEW_VERSION_NAME = "试看草稿"
    const val DRAFT_BUTTON = "生成草稿"
    const val DRAFT_NOTE =
        "生成草稿只用已确认真实素材，按当前试看顺序排列；未确认候选、缺口占位与试看跳过都不写入；旧时间线保存为版本「草稿前旧版」，可随时切回。"
    const val PLACEHOLDER_ISOLATION_NOTE =
        "临时占位仅用于试看：不写入实际时间线、正式导出、素材库、事实账本或完成率；只有你确认关系 / 补拍后才消除缺口。"

    val BUDGET_OPTIONS: List<Int> = listOf(15, 30, 60)
    const val DEFAULT_BUDGET_SECONDS = 30
    const val BUDGET_BASIS_NOTE =
        "估算口径：每条镜头 = 目标有效时长 + 5 秒准备（对焦 / 走位 / 开关机）；单条预计秒数沿用收工补救方案；已有替代项按 0 秒、不占拍摄预算（仍需试看确认）；同一素材只用于一个分镜，不自动重复覆盖。"
    const val DIRECT_EDIT_FALLBACK = "没有合适镜头时建议直接剪辑；缺口会保留在收工检查，稍后处理。"

    fun placeholderGapText(title: String, detail: String? = null): String =
        "$PLACEHOLDER_PREFIX · 缺口】$title：${detail ?: "尚未拍到可用素材"}（非真实画面，仅文字占位，不写入草稿）。"

    fun placeholderPendingText(title: String): String =
        "$PLACEHOLDER_PREFIX · 待确认】$title：已录候选待你确认（确认前仍算缺口，不写入草稿；非真实画面，仅文字占位）。"

    fun placeholderDeferredText(title: String, stateLabel: String): String =
        "$PLACEHOLDER_PREFIX · 未拍】$title：$stateLabel（非真实画面，仅文字占位，不写入草稿）。"

    fun placeholderFallbackText(title: String): String =
        "$PLACEHOLDER_PREFIX · 缺口】$title：尚无已确认素材（非真实画面，仅文字占位，不写入草稿）。"

    fun placeholderDuplicateText(title: String, otherTitle: String, clipId: Long): String =
        "$PLACEHOLDER_PREFIX · 不重复】$title：素材 #$clipId 已用于「$otherTitle」，不会自动重复填满本镜（非真实画面，仅文字占位）。"
}

/** 试看序列的两种显示模式：分镜顺序的临时试看序列 / 现有剪辑稿比较。 */
enum class AnimaticMode(val label: String) {
    PREVIEW(AnimaticCopy.PREVIEW_MODE_LABEL),
    EDIT_DRAFT(AnimaticCopy.EDIT_MODE_LABEL)
}

/** 一条试看项的类型：已确认真实素材 / 待选未确认候选 / 缺口文字占位。 */
enum class AnimaticItemKind(val label: String) {
    REAL(AnimaticCopy.REAL_LABEL),
    CANDIDATE(AnimaticCopy.CANDIDATE_LABEL),
    PLACEHOLDER(AnimaticCopy.GAP_LABEL)
}

/** 缺口 / 待选可换片的已有真实素材（来自任务卡 06 的替代候选 / 候选列表，或已确认分镜的可选换片）。 */
data class AnimaticSwapOption(
    val clipId: Long,
    val clip: ClipEntity?,
    val kind: RemedyMediaKind?,
    val kindLabel: String,
    val relationLabel: String,
    val sourceLabel: String,
    val effectiveStartMs: Long,
    val effectiveEndMs: Long,
    val effectiveDurationMs: Long,
    val ownMaterial: Boolean = false
)

/** 换片预览（仅临时会话，未确认前不改变真实时间线 / 草稿 / 完成率）。 */
data class AnimaticSwapPreview(
    val slotId: Long,
    val clipId: Long,
    val clip: ClipEntity?,
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long,
    val relationLabel: String,
    val sourceLabel: String,
    val kindLabel: String,
    /** true 表示该分镜原本已确认真实素材，确认换片会替换原已确认目标；false 表示原本是缺口 / 待选。 */
    val replacesConfirmed: Boolean
)

/** 试看序列中的一项（按分镜顺序，可被临时重排 / 跳过 / 换片预览）。 */
data class AnimaticPreviewItem(
    val slotId: Long,
    val orderIndex: Int,
    val sequenceIndex: Int,
    val title: String,
    val shotType: String,
    val goalLabel: String,
    val kind: AnimaticItemKind,
    val kindLabel: String,
    /** 该分镜在 06 口径下是否仍未解决（缺口 / 待确认 / 已暂缓 / 未确认候选不算缺口）。 */
    val gapSlot: Boolean,
    val clipId: Long? = null,
    val clip: ClipEntity? = null,
    val effectiveStartMs: Long = 0L,
    val effectiveEndMs: Long = 0L,
    val realDurationMs: Long = 0L,
    val rangeSourceLabel: String = "",
    val inEdit: Boolean = false,
    val mediaNote: String = "",
    val candidateClipId: Long? = null,
    val candidateClip: ClipEntity? = null,
    val candidateStartMs: Long = 0L,
    val candidateEndMs: Long = 0L,
    val candidateDurationMs: Long = 0L,
    val candidateRelation: String = "",
    val candidateSourceLabel: String = "",
    val swappedByUser: Boolean = false,
    val placeholderText: String = "",
    val gapStateLabel: String = "",
    val pendingConfirm: Boolean = false,
    val entry: RemedyEntry? = null,
    val pendingClipId: Long? = null,
    val pendingClip: ClipEntity? = null,
    val estimatedShootSeconds: Int = 0,
    val estimatedTimeLabel: String = "",
    val necessityLabel: String = "",
    val afterLeaveLabel: String = "",
    val substituteKindLabel: String = "",
    val afterLeaveHint: String = "",
    val reasonLine: String = "",
    val swapOptions: List<AnimaticSwapOption> = emptyList(),
    val swapPreview: AnimaticSwapPreview? = null,
    val skipped: Boolean = false,
    val pinned: Boolean = false,
    /** 可在预算内点「去补拍」（仅未处理且未离场的缺口）。 */
    val canShoot: Boolean = false,
    /** 可直接确认已有候选 / 待确认候选 / 换片预览。 */
    val canConfirmCandidate: Boolean = false
) {
    val hasRealMaterial: Boolean get() = kind == AnimaticItemKind.REAL && clipId != null
    val isPlaceholder: Boolean get() = kind == AnimaticItemKind.PLACEHOLDER
    val isCandidate: Boolean get() = kind == AnimaticItemKind.CANDIDATE

    /** 供试看播放器使用的临时片段副本（只改有效区间裁剪，不写数据库）；非真实 / 候选返回 null。 */
    val playbackClip: ClipEntity?
        get() = when (kind) {
            AnimaticItemKind.REAL -> clip?.let { c ->
                if (effectiveEndMs > effectiveStartMs) {
                    c.copy(trimStartMs = effectiveStartMs, trimEndMs = effectiveEndMs)
                } else c
            }
            AnimaticItemKind.CANDIDATE -> candidateClip?.let { c ->
                if (candidateEndMs > candidateStartMs) {
                    c.copy(trimStartMs = candidateStartMs, trimEndMs = candidateEndMs)
                } else c
            }
            AnimaticItemKind.PLACEHOLDER -> pendingClip?.let { c ->
                if (effectiveEndMs > effectiveStartMs) c.copy(trimStartMs = effectiveStartMs, trimEndMs = effectiveEndMs) else c
            }
        }

    /** 占位 / 候选的有效预览时长（毫秒）：用于临时序列自动切换节奏，不改时间线。 */
    val previewHoldMs: Long
        get() = when (kind) {
            AnimaticItemKind.REAL -> realDurationMs.coerceAtLeast(800L)
            AnimaticItemKind.CANDIDATE -> candidateDurationMs.coerceAtLeast(800L)
            AnimaticItemKind.PLACEHOLDER -> 1_800L
        }
}

/** 现有剪辑稿中的一段（来自 clips.filter { includeInEdit }，按 timelineOrder 排序）。 */
data class AnimaticEditItem(
    val index: Int,
    val clipId: Long,
    val title: String,
    val shotType: String,
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long,
    val slotId: Long? = null,
    val slotTitle: String? = null,
    val confirmedForSlot: Boolean = false,
    val userLocked: Boolean = false,
    val mediaSourceType: String = "CAMERA_VIDEO",
    val note: String = "",
    /** 片段本体（只读：供现有剪辑稿比较时试看实际裁剪；不写入任何存储）。 */
    val clip: ClipEntity? = null
)

/** 试看序列统计：实拍时长 / 缺口数 / 估计补拍时间 / 待选与占位数量。 */
data class AnimaticStats(
    val totalSlots: Int,
    val realCount: Int,
    val realDurationMs: Long,
    val candidateCount: Int,
    /** 缺口数：引擎口径下仍未解决的分镜数（待确认仍算缺口；已暂缓 / 跳过不算已拍仍算缺口）。 */
    val gapCount: Int,
    /** 当前以文字占位显示的项数（换片预览成待选时，缺口数不变但占位显示减少）。 */
    val placeholderCount: Int,
    val openGapCount: Int,
    val pendingConfirmCount: Int,
    val deferredCount: Int,
    val estimatedReshootSeconds: Int,
    val skippedCount: Int,
    val pinnedSlotId: Long? = null,
    val noConfirmedMaterial: Boolean,
    val allComplete: Boolean,
    val summaryLine: String,
    val estimatedReshootLabel: String
)

data class AnimaticEditStats(
    val count: Int,
    val totalDurationMs: Long,
    val confirmedCount: Int,
    val lockedCount: Int,
    val unconfirmedCount: Int,
    val summaryLine: String
)

/** 预算建议中的一条补拍镜头。 */
data class AnimaticPlannedShot(
    val slotId: Long,
    val title: String,
    val orderIndex: Int,
    val priorityIndex: Int,
    val targetSeconds: Int,
    val prepSeconds: Int,
    val estimatedShootSeconds: Int,
    val necessityLabel: String,
    val afterLeaveLabel: String,
    val leaveCostLabel: String,
    val substituteKindLabel: String,
    val basisLine: String,
    val pinned: Boolean = false
)

/** 预算建议中用已有真实素材替代（0 秒，不占拍摄预算，仍需试看确认）的一项。 */
data class AnimaticSubstituteUse(
    val slotId: Long,
    val title: String,
    val clipId: Long,
    val clipTitle: String,
    val kind: RemedyMediaKind,
    val kindLabel: String,
    val relationLabel: String,
    val sourceLabel: String,
    val effectiveDurationMs: Long,
    val basisLine: String
)

/** 本次预算没排进的缺口镜头及原因。 */
data class AnimaticUnfitShot(
    val slotId: Long,
    val title: String,
    val estimatedShootSeconds: Int,
    val reason: String
)

data class AnimaticShootSuggestion(
    val id: String,
    val title: String,
    val shots: List<AnimaticPlannedShot>,
    val substituteUses: List<AnimaticSubstituteUse>,
    val unfit: List<AnimaticUnfitShot>,
    val totalShootSeconds: Int,
    val remainingSeconds: Int,
    val fitsBudget: Boolean,
    val recommendDirectEdit: Boolean,
    val budgetInsufficient: Boolean,
    val summaryLine: String,
    /** 公开的估算依据（逐条镜头 / 替代 / 未排入 / 合计）。 */
    val basisLines: List<String>
)

data class AnimaticBudgetPlan(
    val budgetSeconds: Int,
    val budgetLabel: String,
    val budgetOptions: List<Int>,
    val pinnedSlotId: Long? = null,
    val pinNote: String? = null,
    val suggestions: List<AnimaticShootSuggestion>,
    val noSuggestionReason: String? = null,
    val budgetInsufficient: Boolean = false,
    val directEditAdvice: String,
    val baseBasisLine: String = AnimaticCopy.BUDGET_BASIS_NOTE,
    val pendingNote: String = "",
    val deferredNote: String = "",
    val summaryLine: String
) {
    val recommendationCount: Int get() = suggestions.size
    val allSuggestionsWithinBudget: Boolean get() = suggestions.all { it.fitsBudget && it.totalShootSeconds <= budgetSeconds }
}

/** 生成草稿时的一条已确认真实素材（只有真实已确认、且未被试看跳过的项才会出现）。 */
data class AnimaticDraftClip(
    val clipId: Long,
    val slotId: Long,
    val title: String,
    val orderIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long,
    val rangeSourceLabel: String = "",
    val mediaNote: String = ""
)

data class AnimaticDraftPlan(
    val projectId: Long,
    val clips: List<AnimaticDraftClip>,
    val excludedClipIds: List<Long>,
    val skippedConfirmedTitles: List<String>,
    val lockedClipTitles: List<String>,
    val blockedReason: String?,
    val candidateCount: Int,
    val placeholderCount: Int,
    val gapCount: Int,
    val realDurationMs: Long,
    val oldVersionName: String = AnimaticCopy.DRAFT_OLD_VERSION_NAME,
    val newVersionName: String = AnimaticCopy.DRAFT_NEW_VERSION_NAME,
    val summaryLine: String
) {
    val canGenerate: Boolean get() = blockedReason == null && clips.isNotEmpty()
}

/** 试看会话（仅内存临时状态，不落盘）：模式 / 预算 / 固定项 / 跳过 / 重排 / 换片预览 / 当前位置 / 补拍返回标记。 */
data class AnimaticSession(
    val projectId: Long,
    val mode: AnimaticMode = AnimaticMode.PREVIEW,
    val budgetSeconds: Int = AnimaticCopy.DEFAULT_BUDGET_SECONDS,
    val pinnedSlotId: Long? = null,
    val manualOrder: List<Long> = emptyList(),
    val skippedSlotIds: Set<Long> = emptySet(),
    val swapPreview: Map<Long, Long> = emptyMap(),
    val activeSlotId: Long? = null,
    /** 点击缺口去补拍时记录的位置；返回试看后仍在同一分镜。 */
    val returnSlotId: Long? = null,
    val awaitingReturn: Boolean = false
) {
    fun normalizedFor(projectId: Long): AnimaticSession =
        if (this.projectId == projectId) this else AnimaticSession(projectId = projectId)
}

/** 点击缺口去补拍、补拍确认（或仅存素材）后回到试看的事件。 */
data class AnimaticReturnEvent(
    val projectId: Long,
    val slotId: Long,
    val nonce: Long
)

/** 试看引擎一次构建出的完整界面状态。 */
data class AnimaticPreview(
    val projectId: Long,
    val projectTitle: String,
    val isDemoData: Boolean,
    val leftScene: Boolean = false,
    val session: AnimaticSession,
    val activeSlotId: Long?,
    val items: List<AnimaticPreviewItem>,
    val editItems: List<AnimaticEditItem>,
    val stats: AnimaticStats,
    val editStats: AnimaticEditStats,
    val compareLines: List<String>,
    val budgetPlan: AnimaticBudgetPlan,
    val draftPlan: AnimaticDraftPlan,
    /** S04：收工倒计时视图（默认未开始；静态 [budgetPlan] 始终保持原样）。 */
    val countdown: AnimaticCountdownView,
    val engineLabel: String = AnimaticCopy.ENGINE_LABEL
) {
    val activeItem: AnimaticPreviewItem?
        get() = activeSlotId?.let { id -> items.firstOrNull { it.slotId == id } } ?: items.firstOrNull()
    val hasAnyConfirmedRealMaterial: Boolean get() = stats.realCount > 0
    val activeItemIndex: Int
        get() = activeSlotId?.let { id -> items.indexOfFirst { it.slotId == id } }?.takeIf { it >= 0 } ?: 0
}

/** 生成草稿的落盘结果（只有用户主动点「生成草稿」才调用；失败 / 拒绝不改动任何时间线与版本）。 */
sealed class AnimaticDraftApplyResult {
    abstract val message: String

    data class Generated(
        val projectId: Long,
        val oldVersionId: Long,
        val oldVersionName: String,
        val newVersionId: Long,
        val newVersionName: String,
        val includedClipIds: List<Long>,
        val totalPlayDurationMs: Long,
        val includedCount: Int,
        val excludedCount: Int,
        val placeholderCount: Int,
        val candidateCount: Int,
        val skippedCount: Int,
        override val message: String
    ) : AnimaticDraftApplyResult()

    data class Rejected(
        val reason: String,
        override val message: String
    ) : AnimaticDraftApplyResult()
}
