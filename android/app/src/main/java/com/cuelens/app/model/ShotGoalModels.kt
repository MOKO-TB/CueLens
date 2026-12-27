package com.cuelens.app.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * 任务卡 02 · 分镜目标与素材匹配的统一模型（纯 Kotlin，可 JVM 单测）。
 *
 * v0.17.0 只用六类 [ShotType] 同时表达「实际景别」与「叙事用途」：
 * - 景别：远景 WIDE / 中景 MEDIUM / 特写 CLOSE_UP；
 * - 叙事用途：人物互动 INTERACTION / 转场 TRANSITION / 现场口述 TALKING。
 *
 * 任务卡 02 把三者分开表达，同时保留六类枚举的兼容读取：
 * - 实际景别 [ShotSize]：画面呈现的远近，来自自动观测或用户纠正；
 * - 叙事用途 [NarrativePurpose]：镜头在故事里承担的功能，可与景别叠加（例如「环境中景 + 现场口述」）；
 * - 分镜目标 [ShotGoal]：槽位要拍什么，可只要求景别、只要求用途，或两者同时要求（复合目标）。
 */
enum class ShotSize(val label: String, val shortLabel: String, val legacyType: ShotType) {
    WIDE("远景/环境", "远景", ShotType.WIDE),
    MEDIUM("中景/主体", "中景", ShotType.MEDIUM),
    CLOSE_UP("特写/细节", "特写", ShotType.CLOSE_UP);

    companion object {
        fun fromNameSafe(raw: String?): ShotSize? = entries.firstOrNull { it.name == raw }

        /** 六类旧枚举中属于「景别」的三类；用途类（互动/转场/口述）返回 null。 */
        fun fromLegacy(type: ShotType?): ShotSize? = when (type) {
            ShotType.WIDE -> WIDE
            ShotType.MEDIUM -> MEDIUM
            ShotType.CLOSE_UP -> CLOSE_UP
            else -> null
        }
    }
}

enum class NarrativePurpose(val label: String, val shortLabel: String, val legacyType: ShotType) {
    INTERACTION("人物互动", "互动", ShotType.INTERACTION),
    TRANSITION("转场镜头", "转场", ShotType.TRANSITION),
    TALKING("现场口述", "口述", ShotType.TALKING);

    companion object {
        fun fromNameSafe(raw: String?): NarrativePurpose? = entries.firstOrNull { it.name == raw }

        /** 六类旧枚举中属于「叙事用途」的三类；景别类（远/中/特）返回 null。 */
        fun fromLegacy(type: ShotType?): NarrativePurpose? = when (type) {
            ShotType.INTERACTION -> INTERACTION
            ShotType.TRANSITION -> TRANSITION
            ShotType.TALKING -> TALKING
            else -> null
        }
    }
}

/** 景别 / 用途判断的来源；用户确认优先于自动观测与旧版六类枚举兼容读取。 */
enum class ShotClaimSource(val label: String, val isUserConfirmed: Boolean) {
    AUTO_OBSERVED("自动观测", false),
    LEGACY_ENUM("旧版六类标签（来源不清晰，可纠正）", false),
    USER_CORRECTED("用户纠正", true),
    USER_CONFIRMED("用户确认", true);

    companion object {
        fun fromNameSafe(raw: String?): ShotClaimSource =
            entries.firstOrNull { it.name == raw } ?: AUTO_OBSERVED
    }
}

/** 一段素材的叙事用途声明（自动推断或用户确认）。 */
data class ClipPurposeClaim(
    val purpose: NarrativePurpose,
    val source: ShotClaimSource
) {
    val isUserConfirmed: Boolean get() = source.isUserConfirmed
}

/**
 * 素材的观测与确认结果：实际景别与叙事用途分开保存。
 * - [observedSize] 为 null 表示旧数据只记录了用途（如 TALKING），实际景别来源不清晰，等待用户纠正；
 * - [purposes] 可同时包含自动推断（如场记非空 → 口述）与用户确认的用途。
 */
data class ClipShotProfile(
    val clipId: Long,
    val observedSize: ShotSize?,
    val sizeSource: ShotClaimSource,
    val purposes: List<ClipPurposeClaim>,
    val legacyType: ShotType
) {
    fun hasPurpose(purpose: NarrativePurpose): Boolean = purposes.any { it.purpose == purpose }

    fun confirmedPurposes(): Set<NarrativePurpose> =
        purposes.filter { it.isUserConfirmed }.map { it.purpose }.toSet()

    val sizeConfirmed: Boolean get() = sizeSource.isUserConfirmed

    /** 兼容六类枚举的展示标签：用户确认过的用途优先，其次实际景别，最后旧值。 */
    val legacyLabel: String
        get() = ShotType.fromNameSafe(
            when {
                sizeConfirmed && observedSize != null -> observedSize.legacyType.name
                else -> confirmedPurposes().firstOrNull()?.legacyType?.name
                    ?: observedSize?.legacyType?.name
                    ?: legacyType.name
            }
        ).label

    val label: String
        get() = buildString {
            append(observedSize?.label ?: "景别待确认")
            val extra = confirmedPurposes().ifEmpty { purposes.map { it.purpose }.toSet() }
            if (extra.isNotEmpty()) {
                append(" · ")
                append(extra.joinToString("、") { it.label })
            }
        }
}

/**
 * 分镜目标：可只要求景别、只要求叙事用途，或同时要求两者（例如「中景 + 现场口述」）。
 * [legacyType] 保留槽位原始六类枚举值，用于兼容读取与旧展示。
 */
data class ShotGoal(
    val size: ShotSize? = null,
    val purpose: NarrativePurpose? = null,
    val legacyType: ShotType? = null
) {
    val isPurposeOnly: Boolean get() = size == null && purpose != null
    val isSizeOnly: Boolean get() = size != null && purpose == null
    val isComposite: Boolean get() = size != null && purpose != null

    /** 兼容旧接口（反馈校准、旧展示）使用的六类枚举：有景别取景别，否则取用途。 */
    val legacy: ShotType
        get() = legacyType ?: size?.legacyType ?: purpose?.legacyType ?: ShotType.MEDIUM

    val label: String
        get() = when {
            size != null && purpose != null -> "${size.label} + ${purpose.label}"
            size != null -> size.label
            purpose != null -> purpose.label
            else -> legacy.label
        }

    val shortLabel: String
        get() = when {
            size != null && purpose != null -> "${size.shortLabel}+${purpose.shortLabel}"
            size != null -> size.shortLabel
            purpose != null -> purpose.shortLabel
            else -> legacy.label.substringBefore('/')
        }

    /** 一段素材是否满足该目标：目标要求景别时观测景别必须一致，要求用途时必须具备该用途。 */
    fun matches(profile: ClipShotProfile): Boolean {
        if (size != null && profile.observedSize != size) return false
        if (purpose != null && !profile.hasPurpose(purpose)) return false
        return size != null || purpose != null
    }

    companion object {
        fun fromLegacy(type: ShotType): ShotGoal = ShotGoal(
            size = ShotSize.fromLegacy(type),
            purpose = NarrativePurpose.fromLegacy(type),
            legacyType = type
        )

        fun parseType(raw: String?): ShotGoal = fromLegacy(ShotType.fromNameSafe(raw))

        fun of(size: ShotSize? = null, purpose: NarrativePurpose? = null): ShotGoal =
            ShotGoal(size = size, purpose = purpose, legacyType = size?.legacyType ?: purpose?.legacyType)
    }
}

/**
 * 用户明确确认的「某段来源 + 有效时间段 → 某个分镜目标」关联。
 *
 * 关联按来源文件与有效时间段（源媒体毫秒区间 [startMs, endMs)）保存，而不是绑定到某一条片段行：
 * 片段被复制、分割、移出时间线或撤销时，引擎都按当前片段列表与有效时间段重新计算归属与「已入剪」状态。
 * [explicitReuse] 表示用户明确同意把与其它目标重叠的时间段复用到另一个目标。
 */
data class ConfirmedTarget(
    val id: String,
    val projectId: Long,
    val sourceKey: String,
    val startMs: Long,
    val endMs: Long,
    val slotId: Long,
    val explicitReuse: Boolean = false,
    val acceptedMismatch: Boolean = false,
    val confirmedAtMs: Long = 0L
) {
    fun overlaps(other: ConfirmedTarget): Boolean =
        sourceKey == other.sourceKey && startMs < other.endMs && other.startMs < endMs

    fun overlapsRange(key: String, start: Long, end: Long): Boolean =
        sourceKey == key && startMs < end && start < endMs

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("projectId", projectId)
        .put("sourceKey", sourceKey)
        .put("startMs", startMs)
        .put("endMs", endMs)
        .put("slotId", slotId)
        .put("explicitReuse", explicitReuse)
        .put("acceptedMismatch", acceptedMismatch)
        .put("confirmedAtMs", confirmedAtMs)

    companion object {
        fun fromJson(o: JSONObject): ConfirmedTarget? {
            val id = o.optString("id", "")
            val sourceKey = o.optString("sourceKey", "")
            val slotId = o.optLong("slotId", -1L)
            if (id.isBlank() || sourceKey.isBlank() || slotId <= 0L) return null
            val start = o.optLong("startMs", 0L)
            val end = o.optLong("endMs", 0L)
            if (end <= start) return null
            return ConfirmedTarget(
                id = id,
                projectId = o.optLong("projectId", 0L),
                sourceKey = sourceKey,
                startMs = start,
                endMs = end,
                slotId = slotId,
                explicitReuse = o.optBoolean("explicitReuse", false),
                acceptedMismatch = o.optBoolean("acceptedMismatch", false),
                confirmedAtMs = o.optLong("confirmedAtMs", 0L)
            )
        }
    }
}

/** 用户确认的叙事用途（按来源 + 有效时间段保存，随复制 / 分割 / 撤销重算）。 */
data class ConfirmedPurpose(
    val id: String,
    val projectId: Long,
    val sourceKey: String,
    val startMs: Long,
    val endMs: Long,
    val purpose: NarrativePurpose,
    val confirmedAtMs: Long = 0L
) {
    fun overlapsRange(key: String, start: Long, end: Long): Boolean =
        sourceKey == key && startMs < end && start < endMs

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("projectId", projectId)
        .put("sourceKey", sourceKey)
        .put("startMs", startMs)
        .put("endMs", endMs)
        .put("purpose", purpose.name)
        .put("confirmedAtMs", confirmedAtMs)

    companion object {
        fun fromJson(o: JSONObject): ConfirmedPurpose? {
            val id = o.optString("id", "")
            val sourceKey = o.optString("sourceKey", "")
            val purpose = NarrativePurpose.fromNameSafe(o.optString("purpose", "")) ?: return null
            if (id.isBlank() || sourceKey.isBlank()) return null
            val start = o.optLong("startMs", 0L)
            val end = o.optLong("endMs", 0L)
            if (end <= start) return null
            return ConfirmedPurpose(
                id = id,
                projectId = o.optLong("projectId", 0L),
                sourceKey = sourceKey,
                startMs = start,
                endMs = end,
                purpose = purpose,
                confirmedAtMs = o.optLong("confirmedAtMs", 0L)
            )
        }
    }
}

/** 用户移除的自动候选关联（按来源 + 有效时间段 + 槽位保存，避免旧素材被重新推断为候选）。 */
data class DismissedCandidate(
    val sourceKey: String,
    val startMs: Long,
    val endMs: Long,
    val slotId: Long
) {
    fun overlapsRange(key: String, start: Long, end: Long): Boolean =
        sourceKey == key && startMs < end && start < endMs

    fun toJson(): JSONObject = JSONObject()
        .put("sourceKey", sourceKey)
        .put("startMs", startMs)
        .put("endMs", endMs)
        .put("slotId", slotId)

    companion object {
        fun fromJson(o: JSONObject): DismissedCandidate? {
            val sourceKey = o.optString("sourceKey", "")
            val slotId = o.optLong("slotId", -1L)
            if (sourceKey.isBlank() || slotId <= 0L) return null
            val start = o.optLong("startMs", 0L)
            val end = o.optLong("endMs", 0L)
            if (end <= start) return null
            return DismissedCandidate(sourceKey = sourceKey, startMs = start, endMs = end, slotId = slotId)
        }
    }
}

/** 单个槽位的目标达成状态（三态分开：有素材 / 目标已确认 / 已入剪）。 */
enum class SlotGoalStatus(val label: String) {
    CONFIRMED("目标已确认"),
    CANDIDATE("有素材 · 待确认"),
    LOW_QUALITY("有素材 · 待检查"),
    MISSING("缺失")
}

/** 已确认关联按当前片段重新计算后的结果。 */
data class ResolvedTarget(
    val target: ConfirmedTarget,
    val activeClipIds: List<Long>,
    val ownerClipId: Long?,
    val inEdit: Boolean,
    val reused: Boolean,
    val conflict: Boolean
)

/** 统一后的槽位状态：所有入口（手机 / 平板 / 耳机 / 语音 / 遥控 / 自动归位 / 首页 / 收工检查）都读这一份。 */
data class SlotGoalState(
    val slotId: Long,
    val orderIndex: Int,
    val title: String,
    val guidance: String,
    val goal: ShotGoal,
    val status: SlotGoalStatus,
    val hasMaterial: Boolean,
    val goalConfirmed: Boolean,
    val inEdit: Boolean,
    val usableMaterial: Boolean,
    val candidateOnly: Boolean,
    val mismatchGood: Boolean,
    val lowQualityOnly: Boolean,
    val confirmedClipIds: List<Long> = emptyList(),
    val inEditClipIds: List<Long> = emptyList(),
    val candidateClipIds: List<Long> = emptyList(),
    val legacyLinkedClipIds: List<Long> = emptyList(),
    val mismatchGoodClipIds: List<Long> = emptyList(),
    val lowQualityClipIds: List<Long> = emptyList(),
    val reuseClipIds: List<Long> = emptyList(),
    val targetIds: List<String> = emptyList()
) {
    /** 兼容旧口径：有可用素材（已确认或可用候选）即视为覆盖。 */
    val covered: Boolean
        get() = status == SlotGoalStatus.CONFIRMED || status == SlotGoalStatus.CANDIDATE

    val materialClipIds: List<Long>
        get() = (confirmedClipIds + candidateClipIds + mismatchGoodClipIds + lowQualityClipIds).distinct()
}

/** 「下一镜」决策依据（用于文案与测试断言）。 */
enum class NextShotBasis(val label: String) {
    NO_SLOTS("当前项目暂无分镜目标"),
    LOCKED_CURRENT("用户明确锁定优先"),
    GAP("缺口推荐：分镜计划中还缺少这个目标"),
    NEXT_UNFINISHED_AFTER_LOCK("已锁定当前目标，下一镜选择下一个未完成目标"),
    OPTIONAL_RETAKE("无必需缺口，进入可选补拍");
}

/**
 * 统一下一镜结果：
 * - [slotId] 是「下一镜」动作（耳机、遥控、语音、工具面板）应锁定的槽位；
 * - 用户已锁定时取下一个未完成目标；没有未完成目标时 [isOptionalRetake] 为 true，进入可选补拍；
 * - 没有任何槽位时 [slotId] 为 null。
 */
data class NextShotDecision(
    val slotId: Long?,
    val title: String,
    val type: ShotType,
    val isOptionalRetake: Boolean,
    val basis: NextShotBasis,
    val basisLabel: String
)

/** 统一下一镜判断的完整输出。 */
data class ShotGoalPlan(
    val slots: List<SlotGoalState> = emptyList(),
    val coveredSlotIds: Set<Long> = emptySet(),
    val confirmedSlotIds: Set<Long> = emptySet(),
    val inEditSlotIds: Set<Long> = emptySet(),
    val candidateSlotIds: Set<Long> = emptySet(),
    val missingSlotIds: List<Long> = emptyList(),
    val lockedSlotId: Long? = null,
    val currentSlotId: Long? = null,
    val nextShot: NextShotDecision = NextShotDecision(
        slotId = null,
        title = "自由补充高光镜头",
        type = ShotType.CLOSE_UP,
        isOptionalRetake = false,
        basis = NextShotBasis.NO_SLOTS,
        basisLabel = NextShotBasis.NO_SLOTS.label
    ),
    val optionalRetakeSlotId: Long? = null,
    val radarMessage: String = "",
    val qualityAlert: String? = null,
    val resolvedTargets: List<ResolvedTarget> = emptyList(),
    val clipProfiles: Map<Long, ClipShotProfile> = emptyMap(),
    val reusedSlotIds: Set<Long> = emptySet()
) {
    val totalSlots: Int get() = slots.size
    val completedSlots: Int get() = coveredSlotIds.size
    val completionPercent: Int
        get() = if (slots.isEmpty()) 0 else ((coveredSlotIds.size.toFloat() / slots.size) * 100f).toInt().coerceIn(0, 100)
    val nextSuggestedSlotId: Long? get() = nextShot.slotId
    val nextSuggestedSlotTitle: String get() = nextShot.title
    val nextSuggestedType: ShotType get() = nextShot.type
    val nextShotIsOptionalRetake: Boolean get() = nextShot.isOptionalRetake
    val hasGap: Boolean get() = missingSlotIds.isNotEmpty()
    val allCovered: Boolean get() = slots.isNotEmpty() && missingSlotIds.isEmpty()
}

/** 确认 / 换目标 / 移除关联被拒绝的原因（错配与低画质使用不同文案）。 */
enum class ShotGoalRejectReason(val label: String) {
    CLIP_MISSING("素材不存在"),
    SLOT_MISSING("目标不存在"),
    INVALID_RANGE("素材有效时间段为空"),
    LOW_QUALITY("画质偏低"),
    MISMATCH("景别或用途不符")
}

/** 确认 / 换目标 / 移除关联 / 用途确认的结果。 */
sealed interface ShotGoalActionOutcome {
    data class Confirmed(
        val target: ConfirmedTarget,
        val slotTitle: String,
        val message: String,
        val reused: Boolean
    ) : ShotGoalActionOutcome

    data class Removed(val message: String) : ShotGoalActionOutcome

    data class NeedsExplicitReuse(
        val target: ConfirmedTarget,
        val slotTitle: String,
        val conflictingSlotId: Long,
        val conflictingSlotTitle: String,
        val message: String
    ) : ShotGoalActionOutcome

    data class Rejected(
        val reason: ShotGoalRejectReason,
        val message: String
    ) : ShotGoalActionOutcome

    data class PurposeUpdated(
        val purpose: NarrativePurpose,
        val confirmed: Boolean,
        val message: String
    ) : ShotGoalActionOutcome
}

/** 项目级分镜目标状态（用户确认的目标关联、用途确认与已移除候选），JSON 持久化在既有 SharedPreferences。 */
data class ShotGoalProjectState(
    val targets: List<ConfirmedTarget> = emptyList(),
    val purposes: List<ConfirmedPurpose> = emptyList(),
    val dismissed: List<DismissedCandidate> = emptyList()
)

/** JSON 编解码（键前缀 shot_goal_，沿用任务卡 01 的 KeyValueStore，不改 Room schema）。 */
object ShotGoalCodec {
    fun encode(state: ShotGoalProjectState): String = JSONObject()
        .put("v", 1)
        .put("targets", JSONArray().apply { state.targets.forEach { put(it.toJson()) } })
        .put("purposes", JSONArray().apply { state.purposes.forEach { put(it.toJson()) } })
        .put("dismissed", JSONArray().apply { state.dismissed.forEach { put(it.toJson()) } })
        .toString()

    fun decode(raw: String?): ShotGoalProjectState {
        if (raw.isNullOrBlank()) return ShotGoalProjectState()
        return runCatching {
            val root = JSONObject(raw)
            val targets = root.optJSONArray("targets")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(ConfirmedTarget::fromJson) }
            }.orEmpty()
            val purposes = root.optJSONArray("purposes")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(ConfirmedPurpose::fromJson) }
            }.orEmpty()
            val dismissed = root.optJSONArray("dismissed")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(DismissedCandidate::fromJson) }
            }.orEmpty()
            ShotGoalProjectState(targets = targets, purposes = purposes, dismissed = dismissed)
        }.getOrDefault(ShotGoalProjectState())
    }
}
