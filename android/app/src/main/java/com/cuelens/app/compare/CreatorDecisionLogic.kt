package com.cuelens.app.compare

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.meaning.MeaningText
import com.cuelens.app.meaning.MeaningTextAnalyzer
import com.cuelens.app.meaning.MeaningUnitKind
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement
import java.util.Locale
import kotlin.math.abs

/**
 * P06 · 版本差异与创作者决定（纯 Kotlin，无 Android 依赖，可直接在 JVM 单元测试中验证）。
 *
 * 口径与边界：
 * - 只读取版本快照实际保存的字段（[ClipEditSnapshot]：入剪 / 排序 / 裁剪 / 字幕稿 / 配音 / 变速 / 转场 / 音量），
 *   以及当前工程中仍能查到的片段来源（素材路径 / 时长 / 文件是否存在）与「当前编辑中」的换画面关联；
 * - 已保存版本快照**没有**保存：换画面关联、逐句字幕时间轴、调色参数、动效 / 音效 / 脱敏 / 锁定状态、操作来源；
 *   这些一律不臆造，界面与导出摘要标「无法还原」；
 * - 同一条内容按「素材 + 源区间 + 片段 id」对齐：先按 clipId 配对；clipId 不同但素材与源区间完全一致的片段
 *   按同一条配对；同源重复片段（同素材、同区间、同文案）不会只靠文案被合并；
 * - 转折从 meaning 包同一套词法分析器 [MeaningTextAnalyzer] 取值（转折 / 让步），按素材 + 源区间 + 同素材内序号配对；
 * - 快照没有记录每项改动是手动还是自动流程完成，因此任何条目都不归因给 AI。
 */
object CreatorDecisionLogic {

    /** 创作者决定类别（与任务卡列出的六项一一对应）。 */
    enum class DecisionCategory(val label: String) {
        REMOVED("删减"),
        ORDER("顺序"),
        ORIGINAL_AUDIO("保留原声"),
        PICTURE("换画面"),
        SUBTITLE("字幕修改"),
        TURN("被保留的转折")
    }

    /** 条目的核对优先级（仅影响展示排序与配色，不代表对错判断）。 */
    enum class DecisionSeverity(val label: String, val rank: Int) {
        CRITICAL("需重点核对", 0),
        WARNING("建议核对", 1),
        NOTICE("提示", 2),
        INFO("记录", 3)
    }

    /** 当前工程中可查到的片段来源（快照本身不保存路径 / 素材原名）。 */
    data class ClipSource(
        val clipId: Long,
        /** 素材标识：当前工程片段 filePath；空串表示旧素材记录已不在工程中。 */
        val sourceKey: String = "",
        val filePath: String = "",
        val durationMs: Long = 0L,
        val fileExists: Boolean = true
    )

    /** 当前编辑中生效 / 失效的换画面关联（只有「当前编辑中」这一侧能读取）。 */
    data class PictureEvidence(
        val mainClipId: Long,
        val targetStartMs: Long,
        val targetEndMs: Long,
        val statusLabel: String = "生效中",
        val globalStartMs: Long? = null,
        val globalEndMs: Long? = null,
        val key: String = ""
    )

    /** 对比的一侧：A 或 B。 */
    data class DecisionSide(
        val name: String,
        val isCurrent: Boolean = false,
        val snapshots: List<ClipEditSnapshot> = emptyList(),
        val cues: List<SubtitleCueEntity> = emptyList(),
        /**
         * 该侧是否保存了换画面关联。只有「当前编辑中」为 true（实时读取当前工程）；
         * 已保存版本快照不保存换画面，传 false 表示无法还原。
         */
        val pictureRecorded: Boolean = false,
        val pictures: List<PictureEvidence> = emptyList()
    )

    /** 一条创作者决定：可点击定位 / 回听，并可单独追溯到版本快照中的一个具体字段变化。 */
    data class DecisionItem(
        val id: String,
        val category: DecisionCategory,
        val severity: DecisionSeverity,
        val title: String,
        val detail: String,
        /** 具体字段级依据（导出摘要逐项保留）。 */
        val evidence: String,
        /** 唯一追踪键，如 `clip#5.includeInEdit` / `turn#...`。 */
        val traceKey: String,
        /** 点击定位 / 回听的主侧："A" 或 "B"。 */
        val primarySide: String,
        val clipId: Long? = null,
        /** 匿名素材标签：素材 1 / 素材 2 …；无法还原时为空。 */
        val materialLabel: String = "",
        val sameSourceCount: Int = 0,
        /** 旧素材记录已不在工程中，素材无法还原（快照字段本身仍可读）。 */
        val unrestorable: Boolean = false,
        /** 素材记录在、但媒体文件缺失：无法回听。 */
        val mediaMissing: Boolean = false,
        val sourceStartMs: Long? = null,
        val sourceEndMs: Long? = null,
        val focusSourceMs: Long? = null,
        val globalStartMs: Long? = null,
        val globalEndMs: Long? = null,
        val replayClipId: Long? = null,
        val replayable: Boolean = false
    ) {
        val materialDisplay: String
            get() = when {
                unrestorable -> "无法还原"
                sameSourceCount > 1 && mediaMissing -> "$materialLabel（同源 $sameSourceCount 段，媒体文件缺失）"
                sameSourceCount > 1 -> "$materialLabel（同源 $sameSourceCount 段）"
                mediaMissing -> "$materialLabel（媒体文件缺失）"
                else -> materialLabel
            }
    }

    data class CreatorDecisionReport(
        val leftName: String,
        val rightName: String,
        val items: List<DecisionItem>,
        /** 口径说明与「无法还原 / 未记录」项（不含任何本机路径或素材原名）。 */
        val notes: List<String>,
        val summaryLine: String,
        val unchanged: Boolean,
        val onlyPictureChange: Boolean,
        val leftIncludedCount: Int,
        val rightIncludedCount: Int,
        val leftOriginalAudioKeptCount: Int,
        val rightOriginalAudioKeptCount: Int,
        val leftMutedCount: Int,
        val rightMutedCount: Int
    ) {
        fun countOf(category: DecisionCategory): Int = items.count { it.category == category }
        /** 是否存在实际差异（「被保留的转折」是保留项，不计为差异）。 */
        val hasDifferences: Boolean get() = !unchanged
        val changeCount: Int get() = items.count { !it.traceKey.endsWith(".preserved") }
        val unrestorableCount: Int get() = items.count { it.unrestorable || it.mediaMissing }
    }

    private const val FLOAT_EPS = 0.005f
    private const val AUDIBLE_GAIN = 0.005f
    private const val REPLAY_CONTEXT_MS = 3_000L
    private const val EXCERPT_MAX = 36

    // ---------------------------------------------------------------------
    // 入口
    // ---------------------------------------------------------------------

    /** 从当前工程片段构建来源表（纯 JVM 调用方自行传入文件存在性判断）。 */
    fun clipSourcesFrom(
        clips: List<ClipEntity>,
        fileExists: (String) -> Boolean = { true }
    ): Map<Long, ClipSource> = clips.associate { c ->
        val path = c.filePath.trim()
        c.id to ClipSource(
            clipId = c.id,
            sourceKey = path,
            filePath = path,
            durationMs = c.durationMs,
            fileExists = path.isNotEmpty() && fileExists(path)
        )
    }

    /** 把当前编辑中的换画面解析结果转成只读证据（只读，不改工程）。 */
    fun pictureEvidenceFrom(resolved: List<ResolvedPictureReplacement>): List<PictureEvidence> =
        resolved.map { r ->
            PictureEvidence(
                mainClipId = r.mainClipId,
                targetStartMs = r.targetStartMs,
                targetEndMs = r.targetEndMs,
                statusLabel = when {
                    r.status != ReplacementStatus.VALID -> "已失效"
                    !r.redactionVerified -> "待补脱敏扫描"
                    else -> "生效中"
                },
                globalStartMs = r.globalOutputStartMs,
                globalEndMs = r.globalOutputEndMs,
                key = r.associationId
            )
        }

    /** 由版本对比选项构建一侧输入；只有「当前编辑中」附带换画面证据。 */
    fun decisionSideOf(
        option: VersionCompareLogic.VersionCompareOption,
        currentPictures: List<PictureEvidence>
    ): DecisionSide = DecisionSide(
        name = option.name,
        isCurrent = option.isCurrent,
        snapshots = option.snapshots,
        cues = option.subtitleCues,
        pictureRecorded = option.isCurrent,
        pictures = if (option.isCurrent) currentPictures else emptyList()
    )

    /**
     * 对比 A（[left]）与 B（[right]），返回创作者决定清单。
     *
     * @param sources 当前工程可查到的片段来源；缺失的 clipId 视为旧素材记录已不在工程中（标「无法还原」）。
     */
    fun compare(
        left: DecisionSide,
        right: DecisionSide,
        sources: Map<Long, ClipSource> = emptyMap()
    ): CreatorDecisionReport {
        val materials = buildMaterials(left, right, sources)
        val leftRefs = buildRefs(left, "A", materials)
        val rightRefs = buildRefs(right, "B", materials)
        val pairs = pairRefs(leftRefs, rightRefs)

        val drafts = mutableListOf<ItemDraft>()

        // 1) 片段配对：入剪 / 裁剪 / 字幕 / 原声 / 顺序
        val leftIncludedOrder = leftRefs.filter { it.included }
            .sortedWith(compareBy({ it.snap.timelineOrder }, { it.snap.clipId })).map { it.snap.clipId }
        val rightIncludedOrder = rightRefs.filter { it.included }
            .sortedWith(compareBy({ it.snap.timelineOrder }, { it.snap.clipId })).map { it.snap.clipId }

        for (pair in pairs) {
            val a = pair.a
            val b = pair.b
            val relinked = pair.relinked
            val traceBase = if (relinked) "clip#${a.snap.clipId}→#${b.snap.clipId}" else "clip#${a.snap.clipId}"

            // 1.1 入剪状态变化（整段删减 / 恢复入剪）
            if (a.included != b.included) {
                val gone = a.included && !b.included
                val ref = if (gone) a else b
                val mat = ref.material
                val sub = excerpt(MeaningText.clean(ref.snap.subtitleDraft.ifBlank { ref.snap.subtitleEn }))
                val audio = audioNote(ref.snap.volumeGain)
                val title = if (gone) {
                    "删减整段：${materialShort(mat)}在 B 未入剪"
                } else {
                    "恢复入剪：${materialShort(mat)}在 B 重新入剪（相对 A 的删减）"
                }
                val detail = buildString {
                    if (gone) {
                        append("A 入剪的片段 #${a.snap.clipId} 在 B 被排除；源 ${intervalText(ref)}；$audio")
                    } else {
                        append("A 未入剪的片段 #${b.snap.clipId} 在 B 入剪；源 ${intervalText(ref)}；$audio")
                    }
                    if (sub.isNotBlank()) append("；字幕「$sub」")
                    if (mat.key == null) append("；素材无法还原（旧素材记录缺失）")
                    if (relinked) append("；按素材与源区间配对为同一条（片段 #${a.snap.clipId} ↔ #${b.snap.clipId}）")
                }
                drafts += ItemDraft(
                    category = DecisionCategory.REMOVED,
                    severity = if (gone) DecisionSeverity.WARNING else DecisionSeverity.NOTICE,
                    title = title,
                    detail = detail,
                    evidence = "版本快照字段 includeInEdit：${a.included} → ${b.included}" +
                        if (relinked) "（按素材与源区间配对：片段 #${a.snap.clipId} ↔ #${b.snap.clipId}）" else "",
                    traceKey = "$traceBase.includeInEdit",
                    primarySide = if (gone) "A" else "B",
                    ref = ref,
                    sourceStart = ref.startMs,
                    sourceEnd = ref.endMs,
                    focus = focusStart(ref),
                    unrestorable = mat.key == null
                )
                // 整段被删 / 恢复时，裁剪与字幕字段变化随入剪变化一并说明，不重复拆成多条。
                continue
            }

            if (!a.included && !b.included) {
                // 两版均未入剪：不影响成片；若快照字段有差异只做一条汇总提示（不逐项展开）。
                if (!sameEditableFields(a.snap, b.snap)) {
                    drafts += ItemDraft(
                        category = DecisionCategory.REMOVED,
                        severity = DecisionSeverity.INFO,
                        title = "未入剪片段的快照字段有变化（不影响成片）",
                        detail = "片段 #${a.snap.clipId} 在 A / B 均未入剪；源 ${intervalText(a)}；差异字段不进入成片，未逐项展开。",
                        evidence = "版本快照字段（裁剪 / 字幕 / 音量等）在未入剪片段上不同；includeInEdit 两版均为 false",
                        traceKey = "$traceBase.excludedFields",
                        primarySide = "A",
                        ref = a,
                        sourceStart = a.startMs,
                        sourceEnd = a.endMs,
                        focus = focusStart(a),
                        unrestorable = a.material.key == null
                    )
                }
                continue
            }

            // 1.2 顺序变化：只看两版均入剪片段的相对先后是否互换；其他片段的新增 / 删减造成的下标平移不算顺序变化。
            val posA = leftIncludedOrder.indexOf(a.snap.clipId)
            val posB = rightIncludedOrder.indexOf(b.snap.clipId)
            val orderChanged = if (posA < 0 || posB < 0) {
                false
            } else {
                pairs.any { other ->
                    if (other === pair || !other.a.included || !other.b.included) return@any false
                    val oa = leftIncludedOrder.indexOf(other.a.snap.clipId)
                    val ob = rightIncludedOrder.indexOf(other.b.snap.clipId)
                    oa >= 0 && ob >= 0 && ((posA < oa) != (posB < ob))
                }
            }
            if (orderChanged) {
                drafts += ItemDraft(
                    category = DecisionCategory.ORDER,
                    severity = DecisionSeverity.NOTICE,
                    title = "顺序变化：${materialShort(b.material)} 从 A 第 ${posA + 1} 位 → B 第 ${posB + 1} 位",
                    detail = "源 ${intervalText(b)}；A 入选 ${leftIncludedOrder.size} 段 / B 入选 ${rightIncludedOrder.size} 段；" +
                        "按两版均入剪片段的相对先后比较（新增 / 删减造成的下标平移不算顺序变化）。",
                    evidence = "入选相对顺序变化：A 第 ${posA + 1} 位 → B 第 ${posB + 1} 位（timelineOrder ${a.snap.timelineOrder} → ${b.snap.timelineOrder}）" +
                        relinkNote(a, b, relinked),
                    traceKey = "$traceBase.order",
                    primarySide = "B",
                    ref = b,
                    sourceStart = b.startMs,
                    sourceEnd = b.endMs,
                    focus = focusStart(b),
                    unrestorable = b.material.key == null
                )
            }

            // 1.3 取用区间变化（裁剪变短 / 加长 / 平移）
            if (a.hasInterval && b.hasInterval && (a.startMs != b.startMs || a.endMs != b.endMs)) {
                val aDur = (a.endMs - a.startMs).coerceAtLeast(0L)
                val bDur = (b.endMs - b.startMs).coerceAtLeast(0L)
                val delta = bDur - aDur
                val shortened = delta < 0L
                val lengthened = delta > 0L
                val title = when {
                    shortened -> "删减区间：${materialShort(a.material)} 源 ${intervalText(a)} → ${intervalText(b)}（B 少 ${fmtDelta(-delta)}）"
                    lengthened -> "加长取用区间：${materialShort(b.material)} 源 ${intervalText(a)} → ${intervalText(b)}（B 多 ${fmtDelta(delta)}）"
                    else -> "取用区间平移：${materialShort(b.material)} 源 ${intervalText(a)} → ${intervalText(b)}（长度不变）"
                }
                val removedParts = buildList {
                    if (b.startMs > a.startMs) add("前段 ${fmtDelta(b.startMs - a.startMs)}")
                    if (b.endMs < a.endMs) add("后段 ${fmtDelta(a.endMs - b.endMs)}")
                }
                val addedParts = buildList {
                    if (b.startMs < a.startMs) add("前段 ${fmtDelta(a.startMs - b.startMs)}")
                    if (b.endMs > a.endMs) add("后段 ${fmtDelta(b.endMs - a.endMs)}")
                }
                val detail = buildString {
                    append("A 取用源 ${fmtMs(a.startMs)}–${fmtMs(a.endMs)}（${fmtDelta(aDur)}）；")
                    append("B 取用源 ${fmtMs(b.startMs)}–${fmtMs(b.endMs)}（${fmtDelta(bDur)}）")
                    if (removedParts.isNotEmpty()) append("；B 少掉：${removedParts.joinToString("、")}")
                    if (addedParts.isNotEmpty()) append("；B 多出：${addedParts.joinToString("、")}")
                    append("；${audioNote(if (shortened) a.snap.volumeGain else b.snap.volumeGain)}")
                }
                val primary = if (shortened) "A" else "B"
                val ref = if (shortened) a else b
                val focus = when {
                    shortened && b.startMs > a.startMs -> b.startMs
                    shortened -> b.endMs
                    lengthened && b.startMs < a.startMs -> a.startMs
                    lengthened -> a.endMs
                    else -> b.startMs
                }.coerceIn(a.startMs, a.endMs.coerceAtLeast(b.endMs))
                drafts += ItemDraft(
                    category = DecisionCategory.REMOVED,
                    severity = if (shortened) DecisionSeverity.WARNING else DecisionSeverity.NOTICE,
                    title = title,
                    detail = detail,
                    evidence = "版本快照字段 trimStartMs/trimEndMs：${a.startMs}–${a.endMs} → ${b.startMs}–${b.endMs}" +
                        relinkNote(a, b, relinked),
                    traceKey = "$traceBase.trim",
                    primarySide = primary,
                    ref = ref,
                    sourceStart = if (shortened) a.startMs else b.startMs,
                    sourceEnd = if (shortened) a.endMs else b.endMs,
                    focus = focus,
                    unrestorable = ref.material.key == null
                )
            }

            // 1.4 字幕修改 / 删除 / 新增（片段级字幕稿；逐句时间轴不在快照中）
            subtitleDraftIfChanged(
                field = "subtitleDraft",
                label = "中文字幕稿",
                oldRaw = a.snap.subtitleDraft,
                newRaw = b.snap.subtitleDraft,
                a = a,
                b = b,
                traceBase = traceBase,
                relinked = relinked
            )?.let { drafts += it }
            subtitleDraftIfChanged(
                field = "subtitleEn",
                label = "英文双语字幕稿",
                oldRaw = a.snap.subtitleEn,
                newRaw = b.snap.subtitleEn,
                a = a,
                b = b,
                traceBase = traceBase,
                relinked = relinked
            )?.let { drafts += it }

            // 1.5 保留原声（音量变化：静音 / 恢复原声 / 音量调整）
            val av = a.snap.volumeGain
            val bv = b.snap.volumeGain
            if (abs(av - bv) > FLOAT_EPS) {
                val aAudible = av > AUDIBLE_GAIN
                val bAudible = bv > AUDIBLE_GAIN
                val title: String
                val severity: DecisionSeverity
                val primary: String
                val detail: String
                when {
                    aAudible && !bAudible -> {
                        title = "原声被静音：${materialShort(b.material)} 在 B 不保留原声"
                        severity = DecisionSeverity.WARNING
                        primary = "A"
                        detail = "音量 ${fmtGain(av)} → ${fmtGain(bv)}；源 ${intervalText(b)}；B 即使仍有字幕，也听不到这段原声。"
                    }
                    !aAudible && bAudible -> {
                        title = "保留原声：${materialShort(b.material)} 在 B 恢复原声"
                        severity = DecisionSeverity.INFO
                        primary = "B"
                        detail = "音量 ${fmtGain(av)} → ${fmtGain(bv)}；源 ${intervalText(b)}；B 重新保留这段原声。"
                    }
                    aAudible && bAudible -> {
                        title = "原声音量调整：${materialShort(b.material)} ${fmtGain(av)} → ${fmtGain(bv)}"
                        severity = DecisionSeverity.NOTICE
                        primary = "B"
                        detail = "源 ${intervalText(b)}；两版都保留原声，仅音量不同。"
                    }
                    else -> {
                        title = "静音音量微调：${materialShort(b.material)} ${fmtGain(av)} → ${fmtGain(bv)}（两版均不保留原声）"
                        severity = DecisionSeverity.INFO
                        primary = "B"
                        detail = "源 ${intervalText(b)}；两版均接近静音。"
                    }
                }
                drafts += ItemDraft(
                    category = DecisionCategory.ORIGINAL_AUDIO,
                    severity = severity,
                    title = title,
                    detail = detail,
                    evidence = "版本快照字段 volumeGain：${fmtGain(av)} → ${fmtGain(bv)}" + relinkNote(a, b, relinked),
                    traceKey = "$traceBase.volumeGain",
                    primarySide = primary,
                    ref = if (primary == "A") a else b,
                    sourceStart = (if (primary == "A") a else b).startMs,
                    sourceEnd = (if (primary == "A") a else b).endMs,
                    focus = focusStart(if (primary == "A") a else b),
                    unrestorable = (if (primary == "A") a else b).material.key == null
                )
            }
        }

        // 2) 只在单侧出现的片段（快照中无对应 clipId，且未找到同素材同区间的配对）
        leftRefs.filter { r -> pairs.none { it.a.snap.clipId == r.snap.clipId } }.forEach { r ->
            val gone = r.included
            drafts += ItemDraft(
                category = DecisionCategory.REMOVED,
                severity = if (gone) DecisionSeverity.WARNING else DecisionSeverity.INFO,
                title = if (gone) "删减整段：${materialShort(r.material)}仅存在于 A（B 快照无此片段）"
                else "仅 A 保存的未入剪片段（不影响成片）",
                detail = "片段 #${r.snap.clipId}；源 ${intervalText(r)}；${audioNote(r.snap.volumeGain)}" +
                    (excerpt(MeaningText.clean(r.snap.subtitleDraft)).takeIf { it.isNotBlank() }?.let { "；字幕「$it」" } ?: "") +
                    "；B 中没有相同 clipId，也没有同素材同区间的片段。",
                evidence = "版本快照中无对应片段：片段 #${r.snap.clipId} 仅出现在 A（includeInEdit=${r.snap.includeInEdit}）",
                traceKey = "clip#${r.snap.clipId}.presence",
                primarySide = "A",
                ref = r,
                sourceStart = r.startMs,
                sourceEnd = r.endMs,
                focus = focusStart(r),
                unrestorable = r.material.key == null
            )
        }
        rightRefs.filter { r -> pairs.none { it.b.snap.clipId == r.snap.clipId } }.forEach { r ->
            val added = r.included
            drafts += ItemDraft(
                category = DecisionCategory.REMOVED,
                severity = if (added) DecisionSeverity.NOTICE else DecisionSeverity.INFO,
                title = if (added) "B 新增片段：${materialShort(r.material)}仅存在于 B"
                else "仅 B 保存的未入剪片段（不影响成片）",
                detail = "片段 #${r.snap.clipId}；源 ${intervalText(r)}；${audioNote(r.snap.volumeGain)}" +
                    (excerpt(MeaningText.clean(r.snap.subtitleDraft)).takeIf { it.isNotBlank() }?.let { "；字幕「$it」" } ?: "") +
                    "；A 中没有相同 clipId，也没有同素材同区间的片段。",
                evidence = "版本快照中无对应片段：片段 #${r.snap.clipId} 仅出现在 B（includeInEdit=${r.snap.includeInEdit}）",
                traceKey = "clip#${r.snap.clipId}.presence",
                primarySide = "B",
                ref = r,
                sourceStart = r.startMs,
                sourceEnd = r.endMs,
                focus = focusStart(r),
                unrestorable = r.material.key == null
            )
        }

        // 3) 换画面：快照未保存；只有当前编辑中可读取
        val pictureNotes = mutableListOf<String>()
        val pictureDrafts = mutableListOf<ItemDraft>()
        when {
            left.pictureRecorded && right.pictureRecorded -> {
                pictureDrafts += diffRecordedPictures(leftRefs, rightRefs, left.pictures, right.pictures)
            }
            left.pictureRecorded || right.pictureRecorded -> {
                val recordedSide = if (left.pictureRecorded) "A" else "B"
                val savedSide = if (recordedSide == "A") "B" else "A"
                val savedName = if (savedSide == "A") left.name else right.name
                val recordedName = if (recordedSide == "A") left.name else right.name
                val pics = if (recordedSide == "A") left.pictures else right.pictures
                val recordedRefs = if (recordedSide == "A") leftRefs else rightRefs
                if (pics.isEmpty()) {
                    pictureNotes += "换画面：$recordedSide 侧「$recordedName」当前没有生效换画面；" +
                        "$savedSide 侧「$savedName」是已保存版本，快照未保存换画面关联，无法还原其当时的换画面。"
                } else {
                    pictureNotes += "换画面：$savedSide 侧「$savedName」是已保存版本，快照未保存换画面关联，无法还原其当时的换画面；" +
                        "$recordedSide 侧「$recordedName」当前生效 ${pics.size} 处（以当前工程为准）。"
                    pics.forEachIndexed { idx, p ->
                        val mainRef = recordedRefs.firstOrNull { it.snap.clipId == p.mainClipId }
                        val mat = mainRef?.material ?: MaterialInfo(null, "", 0, false, 0L)
                        val focus = p.targetStartMs.coerceAtLeast(0L)
                        val globalStart = p.globalStartMs ?: mainRef?.let { globalAt(it, focus) }
                        val globalEnd = p.globalEndMs ?: mainRef?.let { globalAt(it, p.targetEndMs) }
                        pictureDrafts += ItemDraft(
                            category = DecisionCategory.PICTURE,
                            severity = DecisionSeverity.NOTICE,
                            title = "换画面（$recordedSide 侧当前）：${materialShort(mat)} 源 ${fmtMs(p.targetStartMs)}–${fmtMs(p.targetEndMs)} 的画面被替换（${p.statusLabel}）",
                            detail = "只覆盖画面、保留主片原声与字幕，补充画面静音；" +
                                "$savedSide 侧「$savedName」快照未保存换画面关联，无法还原该版本当时是否有换画面。",
                            evidence = "当前工程换画面关联（${p.key.ifBlank { "#${idx + 1}" }}）：主片 #${p.mainClipId} 目标源区间 ${p.targetStartMs}–${p.targetEndMs}；" +
                                "版本快照未保存该字段（无法还原另一侧）",
                            traceKey = "picture#${p.key.ifBlank { idx.toString() }}",
                            primarySide = recordedSide,
                            ref = mainRef,
                            sourceStart = p.targetStartMs,
                            sourceEnd = p.targetEndMs,
                            focus = focus,
                            overrideGlobalStart = globalStart,
                            overrideGlobalEnd = globalEnd,
                            overrideReplayClipId = p.mainClipId,
                            unrestorable = false
                        )
                    }
                }
            }
            else -> {
                pictureNotes += "换画面：两版都是已保存版本，快照未保存换画面关联，无法还原两版当时的换画面差异（不据此判定为无变化）。"
            }
        }

        // 4) 转折（被保留 / 丢失 / 新增 / 待确认）：从 meaning 词法分析器取值
        val leftTurns = collectTurns(left, "A", leftRefs)
        val rightTurns = collectTurns(right, "B", rightRefs)
        val turnDrafts = compareTurns(leftTurns, rightTurns, pairs, leftRefs, rightRefs)

        // 5) 汇总、排序、编号
        //    「被保留的转折」是保留项而不是差异：只有在确实存在其他差异 / 转折丢失或新增时才逐条列出，
        //    两版完全一致时不把保留项当成「差异」；仅有画面变更时也不把它算作快照差异。
        fun isPreservedTurnDraft(d: ItemDraft): Boolean =
            d.category == DecisionCategory.TURN && d.traceKey.endsWith(".preserved")
        val baseDrafts = drafts + pictureDrafts + turnDrafts.filterNot(::isPreservedTurnDraft)
        val preservedTurnDrafts = turnDrafts.filter(::isPreservedTurnDraft)
        val allDrafts = baseDrafts + if (baseDrafts.isNotEmpty()) preservedTurnDrafts else emptyList()
        val sorted = allDrafts.sortedWith(
            compareBy<ItemDraft> { it.category.ordinal }
                .thenBy { it.overrideGlobalStart ?: Long.MAX_VALUE }
                .thenBy { it.ref?.snap?.timelineOrder ?: Int.MAX_VALUE }
                .thenBy { it.ref?.snap?.clipId ?: Long.MAX_VALUE }
                .thenBy { it.traceKey }
        )
        val items = sorted.mapIndexed { idx, d -> buildItem(d, idx + 1) }
        val preservedTurns = items.filter { it.category == DecisionCategory.TURN && it.traceKey.endsWith(".preserved") }
        val changeItems = items.filterNot { it.traceKey.endsWith(".preserved") }
        val pictureItems = changeItems.filter { it.category == DecisionCategory.PICTURE }
        val snapshotChangeCount = changeItems.count { it.category != DecisionCategory.PICTURE }
        val onlyPictureChange = snapshotChangeCount == 0 && pictureItems.isNotEmpty()
        val unchanged = changeItems.isEmpty()

        // 6) 口径说明与无法还原项
        val notes = mutableListOf<String>()
        notes += "素材标签按当前工程中仍存在的片段来源匿名分组（素材 1、素材 2…），不显示本机路径或素材原名；" +
            "旧素材记录不在工程中时标「无法还原」。"
        notes += "版本快照只保存片段级字幕稿（subtitleDraft / subtitleEn），不保存逐句字幕时间轴；" +
            "逐句时间码与句内具体位置无法还原，转折只能定位到片段级源区间或当前编辑中的逐句字幕。"
        if (pictureNotes.isNotEmpty()) notes += pictureNotes
        notes += "片段调色参数、动效、音效、脱敏框与锁定状态不随版本快照保存，无法还原。"
        notes += "版本快照未记录每项改动由手动还是自动流程完成，不能据此把任何改动归因给 AI。"
        if (items.any { it.unrestorable }) {
            notes += "存在无法还原项：旧素材记录已不在工程中；快照中记录的入剪 / 裁剪 / 字幕 / 音量字段本身仍可读取；该片段不参与回听与定位。"
        }
        if (items.any { it.mediaMissing }) {
            notes += "部分素材记录仍在工程中但媒体文件缺失：差异字段可读取，但无法回听原声；预览与定位按实际存在文件的片段计算。"
        }
        if (leftTurns.isEmpty() && rightTurns.isEmpty() && !hasAnyIncludedSubtitle(leftRefs, rightRefs)) {
            notes += "两版入选片段的字幕稿均为空，无法检查转折（无法还原）。"
        }
        if (preservedTurnDrafts.isNotEmpty() && baseDrafts.isEmpty()) {
            notes += "两版字幕均保留 ${preservedTurnDrafts.size} 处转折；因无其他差异，未逐条列为决定条目。"
        }

        // 7) 结论行
        val summaryLine = when {
            changeItems.isEmpty() -> "未发现版本快照记录的差异；换画面、逐句字幕时间轴等未保存字段无法还原，不能据此断言两版成片完全相同。"
            onlyPictureChange -> "仅画面变更：当前编辑中生效换画面 ${pictureItems.size} 处；" +
                "另一侧为已保存版本，快照未保存换画面关联，无法还原其当时的换画面。" +
                if (preservedTurns.isNotEmpty()) "另有 ${preservedTurns.size} 处被保留的转折。" else ""
            else -> {
                val parts = DecisionCategory.entries.mapNotNull { cat ->
                    val n = changeItems.count { it.category == cat }
                    if (n > 0) "${cat.label} $n" else null
                }
                "共 ${changeItems.size} 项差异：${parts.joinToString(" · ")}" +
                    (if (preservedTurns.isNotEmpty()) "；被保留的转折 ${preservedTurns.size} 处" else "") +
                    if (changeItems.any { it.unrestorable || it.mediaMissing }) {
                        "（含 ${changeItems.count { it.unrestorable || it.mediaMissing }} 项无法还原 / 媒体缺失）"
                    } else ""
            }
        }

        return CreatorDecisionReport(
            leftName = left.name,
            rightName = right.name,
            items = items,
            notes = notes,
            summaryLine = summaryLine,
            unchanged = unchanged,
            onlyPictureChange = onlyPictureChange,
            leftIncludedCount = leftIncludedOrder.size,
            rightIncludedCount = rightIncludedOrder.size,
            leftOriginalAudioKeptCount = leftRefs.count { it.included && it.snap.volumeGain > AUDIBLE_GAIN },
            rightOriginalAudioKeptCount = rightRefs.count { it.included && it.snap.volumeGain > AUDIBLE_GAIN },
            leftMutedCount = leftRefs.count { it.included && it.snap.volumeGain <= AUDIBLE_GAIN },
            rightMutedCount = rightRefs.count { it.included && it.snap.volumeGain <= AUDIBLE_GAIN }
        )
    }

    // ---------------------------------------------------------------------
    // 素材 / 片段引用 / 配对
    // ---------------------------------------------------------------------

    private data class MaterialInfo(
        val key: String?,
        val label: String,
        val sameSourceCount: Int,
        val fileExists: Boolean,
        val durationMs: Long,
        /** 脱敏追踪标识（m1、m2…），不暴露素材路径 / 原名。 */
        val traceId: String = ""
    )

    private data class Ref(
        val side: String,
        val snap: ClipEditSnapshot,
        val material: MaterialInfo,
        val startMs: Long,
        val endMs: Long,
        val included: Boolean,
        val globalStartMs: Long?,
        val globalEndMs: Long?
    ) {
        val hasInterval: Boolean get() = endMs > startMs
    }

    private data class PairRef(val a: Ref, val b: Ref, val relinked: Boolean)

    private fun buildMaterials(
        left: DecisionSide,
        right: DecisionSide,
        sources: Map<Long, ClipSource>
    ): Map<Long, MaterialInfo> {
        val orderedIds = (left.snapshots.sortedWith(orderCmp) + right.snapshots.sortedWith(orderCmp))
            .map { it.clipId }.distinct()
        val groups = LinkedHashMap<String, MutableList<Long>>()
        orderedIds.forEach { cid ->
            val key = sources[cid]?.sourceKey?.trim().orEmpty()
            if (key.isNotEmpty()) groups.getOrPut(key) { mutableListOf() }.add(cid)
        }
        val labelByKey = groups.keys.mapIndexed { idx, key -> key to "素材 ${idx + 1}" }.toMap()
        val traceByKey = groups.keys.mapIndexed { idx, key -> key to "m${idx + 1}" }.toMap()
        val out = HashMap<Long, MaterialInfo>()
        orderedIds.forEach { cid ->
            val src = sources[cid]
            val key = src?.sourceKey?.trim().orEmpty()
            out[cid] = if (key.isEmpty()) {
                MaterialInfo(null, "", 0, false, 0L)
            } else {
                MaterialInfo(
                    key = key,
                    label = labelByKey.getValue(key),
                    sameSourceCount = groups.getValue(key).size,
                    fileExists = src?.fileExists ?: true,
                    durationMs = src?.durationMs ?: 0L,
                    traceId = traceByKey.getValue(key)
                )
            }
        }
        return out
    }

    private fun buildRefs(
        side: DecisionSide,
        sideLabel: String,
        materials: Map<Long, MaterialInfo>
    ): List<Ref> {
        val preliminary = side.snapshots.map { snap ->
            val material = materials[snap.clipId] ?: MaterialInfo(null, "", 0, false, 0L)
            val rawStart = snap.trimStartMs.coerceAtLeast(0L)
            val rawEnd = snap.trimEndMs
            val end = when {
                rawEnd > rawStart -> rawEnd
                material.durationMs > rawStart -> material.durationMs
                else -> rawEnd.coerceAtLeast(0L)
            }
            Ref(
                side = sideLabel,
                snap = snap,
                material = material,
                startMs = rawStart,
                endMs = end,
                included = snap.includeInEdit,
                globalStartMs = null,
                globalEndMs = null
            )
        }.sortedWith(compareBy({ it.snap.timelineOrder }, { it.snap.clipId }))
        // 预览播放器只播放「入剪且媒体文件存在」的片段（见 VideoClipPreviewPlayer.validPlaylist）；
        // 缺旧媒体的片段不参与预览时间线，因此定位 / 回听时间也按可播放片段累计，避免跳到错误位置。
        val playable = preliminary.filter { it.included && it.material.key != null && it.material.fileExists }
        val windows = globalWindows(playable)
        return preliminary.map { r ->
            val win = if (r.included) windows[r.snap.clipId] else null
            if (win == null) r else r.copy(globalStartMs = win.first, globalEndMs = win.second)
        }
    }

    private val orderCmp = compareBy<ClipEditSnapshot>({ it.timelineOrder }, { it.clipId })

    private fun globalWindows(playable: List<Ref>): Map<Long, Pair<Long, Long>> {
        var cursor = 0L
        val out = LinkedHashMap<Long, Pair<Long, Long>>()
        playable.forEach { r ->
            val dur = VersionCompareLogic.snapshotPlayDurationMs(r.snap)
            out[r.snap.clipId] = cursor to (cursor + dur)
            cursor += dur
        }
        return out
    }

    /**
     * 片段配对：先按 clipId；其余按「同素材 + 同源区间」精确配对（重新建立片段的情况）。
     * 同素材同区间的重复片段若 clipId 不同且两侧各有多个，按时间线顺序一一配对，多出的保持未配对，不按文案合并。
     */
    private fun pairRefs(leftRefs: List<Ref>, rightRefs: List<Ref>): List<PairRef> {
        val pairs = mutableListOf<PairRef>()
        val usedLeft = mutableSetOf<Long>()
        val usedRight = mutableSetOf<Long>()
        val leftById = leftRefs.associateBy { it.snap.clipId }
        val rightById = rightRefs.associateBy { it.snap.clipId }
        leftRefs.forEach { a ->
            val b = rightById[a.snap.clipId] ?: return@forEach
            pairs += PairRef(a, b, false)
            usedLeft += a.snap.clipId
            usedRight += b.snap.clipId
        }
        leftRefs.filter { it.snap.clipId !in usedLeft }.forEach { a ->
            val key = a.material.key ?: return@forEach
            val b = rightRefs.firstOrNull { r ->
                r.snap.clipId !in usedRight && r.material.key == key &&
                    r.hasInterval && a.hasInterval && r.startMs == a.startMs && r.endMs == a.endMs
            } ?: return@forEach
            pairs += PairRef(a, b, true)
            usedLeft += a.snap.clipId
            usedRight += b.snap.clipId
        }
        return pairs
    }

    // ---------------------------------------------------------------------
    // 字幕 / 原声 / 换画面
    // ---------------------------------------------------------------------

    private fun subtitleDraftIfChanged(
        field: String,
        label: String,
        oldRaw: String,
        newRaw: String,
        a: Ref,
        b: Ref,
        traceBase: String,
        relinked: Boolean
    ): ItemDraft? {
        val oldText = MeaningText.clean(oldRaw)
        val newText = MeaningText.clean(newRaw)
        if (oldText == newText) return null
        val removed = oldText.isNotBlank() && newText.isBlank()
        val added = oldText.isBlank() && newText.isNotBlank()
        val title = when {
            removed -> "删字幕：${materialShort(b.material)} 的${label}被清空"
            added -> "新增字幕：${materialShort(b.material)} 新增${label}"
            else -> "字幕修改：${materialShort(b.material)} 的${label}有改动"
        }
        val detail = when {
            removed -> "A：「${excerpt(oldText, 44)}」→ B：（空）；源 ${intervalText(b)}；${audioNote(b.snap.volumeGain)}"
            added -> "A：（空）→ B：「${excerpt(newText, 44)}」；源 ${intervalText(b)}"
            else -> "A：「${excerpt(oldText, 44)}」→ B：「${excerpt(newText, 44)}」；源 ${intervalText(b)}"
        }
        val evidence = "版本快照字段 $field：「${excerpt(oldText, 44)}」→「${excerpt(newText, 44)}」" +
            relinkNote(a, b, relinked)
        return ItemDraft(
            category = DecisionCategory.SUBTITLE,
            severity = when {
                removed -> DecisionSeverity.CRITICAL
                added -> DecisionSeverity.NOTICE
                else -> DecisionSeverity.WARNING
            },
            title = title,
            detail = detail,
            evidence = evidence,
            traceKey = "$traceBase.$field",
            primarySide = "B",
            ref = b,
            sourceStart = b.startMs,
            sourceEnd = b.endMs,
            focus = focusStart(b),
            unrestorable = b.material.key == null
        )
    }

    private fun diffRecordedPictures(
        leftRefs: List<Ref>,
        rightRefs: List<Ref>,
        leftPics: List<PictureEvidence>,
        rightPics: List<PictureEvidence>
    ): List<ItemDraft> {
        val out = mutableListOf<ItemDraft>()
        fun keyOf(p: PictureEvidence): String = "${p.mainClipId}@${p.targetStartMs}-${p.targetEndMs}"
        val leftByKey = leftPics.associateBy { keyOf(it) }
        val rightByKey = rightPics.associateBy { keyOf(it) }
        leftPics.filter { keyOf(it) !in rightByKey }.forEach { p ->
            val ref = leftRefs.firstOrNull { it.snap.clipId == p.mainClipId }
            val mat = ref?.material ?: MaterialInfo(null, "", 0, false, 0L)
            out += ItemDraft(
                category = DecisionCategory.PICTURE,
                severity = DecisionSeverity.WARNING,
                title = "换画面移除：${materialShort(mat)} 源 ${fmtMs(p.targetStartMs)}–${fmtMs(p.targetEndMs)} 在 B 不再换画面",
                detail = "A 有该换画面（${p.statusLabel}），B 无对应记录；源 ${ref?.let { intervalText(it) } ?: "无法还原"}。",
                evidence = "换画面关联 ${p.key.ifBlank { keyOf(p) }}：A 有 → B 无（主片 #${p.mainClipId}，目标源区间 ${p.targetStartMs}–${p.targetEndMs}）",
                traceKey = "picture#${p.key.ifBlank { keyOf(p) }}.removed",
                primarySide = "A",
                ref = ref,
                sourceStart = p.targetStartMs,
                sourceEnd = p.targetEndMs,
                focus = p.targetStartMs,
                overrideGlobalStart = p.globalStartMs,
                overrideGlobalEnd = p.globalEndMs,
                overrideReplayClipId = p.mainClipId,
                unrestorable = mat.key == null
            )
        }
        rightPics.filter { keyOf(it) !in leftByKey }.forEach { p ->
            val ref = rightRefs.firstOrNull { it.snap.clipId == p.mainClipId }
            val mat = ref?.material ?: MaterialInfo(null, "", 0, false, 0L)
            out += ItemDraft(
                category = DecisionCategory.PICTURE,
                severity = DecisionSeverity.NOTICE,
                title = "换画面新增：${materialShort(mat)} 源 ${fmtMs(p.targetStartMs)}–${fmtMs(p.targetEndMs)} 在 B 换画面（${p.statusLabel}）",
                detail = "B 新增该换画面，A 无对应记录；源 ${ref?.let { intervalText(it) } ?: "无法还原"}；只覆盖画面、保留主片原声与字幕。",
                evidence = "换画面关联 ${p.key.ifBlank { keyOf(p) }}：A 无 → B 有（主片 #${p.mainClipId}，目标源区间 ${p.targetStartMs}–${p.targetEndMs}）",
                traceKey = "picture#${p.key.ifBlank { keyOf(p) }}.added",
                primarySide = "B",
                ref = ref,
                sourceStart = p.targetStartMs,
                sourceEnd = p.targetEndMs,
                focus = p.targetStartMs,
                overrideGlobalStart = p.globalStartMs,
                overrideGlobalEnd = p.globalEndMs,
                overrideReplayClipId = p.mainClipId,
                unrestorable = mat.key == null
            )
        }
        return out
    }

    // ---------------------------------------------------------------------
    // 转折（从 meaning 词法分析器取值）
    // ---------------------------------------------------------------------

    private data class TurnOccurrence(
        val side: String,
        val clipId: Long,
        val material: MaterialInfo,
        val surface: String,
        val kindLabel: String,
        val startMs: Long,
        val endMs: Long,
        val clipLevel: Boolean,
        val text: String,
        val globalMs: Long?,
        val ordinal: Int
    )

    private fun collectTurns(side: DecisionSide, sideLabel: String, refs: List<Ref>): List<TurnOccurrence> {
        val out = mutableListOf<TurnOccurrence>()
        val counts = mutableMapOf<String, Int>()
        refs.filter { it.included }.sortedWith(compareBy({ it.snap.timelineOrder }, { it.snap.clipId })).forEach { ref ->
            val cid = ref.snap.clipId
            val cues = if (side.isCurrent) {
                side.cues.filter { it.clipId == cid && (it.textZh.isNotBlank() || it.textEn.isNotBlank()) && it.endMs > it.startMs }
                    .sortedBy { it.startMs }
            } else emptyList()
            if (cues.isNotEmpty()) {
                cues.forEach cueLoop@ { cue ->
                    if (ref.hasInterval && (cue.startMs >= ref.endMs || cue.endMs <= ref.startMs)) return@cueLoop
                    val text = MeaningText.clean(cue.textZh.ifBlank { cue.textEn })
                    turnsIn(text).forEach { (surface, kindLabel) ->
                        val ordinal = bumpTurnCount(counts, ref.material, cid, surface)
                        val global = globalAt(ref, cue.startMs.coerceIn(ref.startMs, ref.endMs.coerceAtLeast(ref.startMs)))
                        out += TurnOccurrence(
                            side = sideLabel,
                            clipId = cid,
                            material = ref.material,
                            surface = surface,
                            kindLabel = kindLabel,
                            startMs = cue.startMs,
                            endMs = cue.endMs,
                            clipLevel = false,
                            text = text,
                            globalMs = global,
                            ordinal = ordinal
                        )
                    }
                }
            } else {
                val text = MeaningText.clean(ref.snap.subtitleDraft.ifBlank { ref.snap.subtitleEn })
                turnsIn(text).forEach { (surface, kindLabel) ->
                    val ordinal = bumpTurnCount(counts, ref.material, cid, surface)
                    out += TurnOccurrence(
                        side = sideLabel,
                        clipId = cid,
                        material = ref.material,
                        surface = surface,
                        kindLabel = kindLabel,
                        startMs = ref.startMs,
                        endMs = ref.endMs,
                        clipLevel = true,
                        text = text,
                        globalMs = ref.globalStartMs,
                        ordinal = ordinal
                    )
                }
            }
        }
        return out
    }

    private fun bumpTurnCount(
        counts: MutableMap<String, Int>,
        material: MaterialInfo,
        clipId: Long,
        surface: String
    ): Int {
        val key = "${material.key ?: "clip#$clipId"}|$surface"
        val next = (counts[key] ?: 0) + 1
        counts[key] = next
        return next
    }

    /** 用 meaning 包同一套词法分析器提取转折 / 让步词（顺序与出现位置一致）。 */
    private fun turnsIn(text: String): List<Pair<String, String>> {
        if (text.isBlank()) return emptyList()
        return MeaningTextAnalyzer.analyze(text).units.mapNotNull { u ->
            when (u.kind) {
                MeaningUnitKind.CONTRAST -> u.surface to "转折"
                MeaningUnitKind.CONCESSION -> u.surface to "让步"
                else -> null
            }
        }
    }

    private fun compareTurns(
        leftTurns: List<TurnOccurrence>,
        rightTurns: List<TurnOccurrence>,
        pairs: List<PairRef>,
        leftRefs: List<Ref>,
        rightRefs: List<Ref>
    ): List<ItemDraft> {
        val out = mutableListOf<ItemDraft>()
        val usedRight = mutableSetOf<Int>()
        val pairByLeftClip = pairs.associateBy { it.a.snap.clipId }

        fun matches(lt: TurnOccurrence, rt: TurnOccurrence): Boolean {
            if (lt.surface != rt.surface || lt.ordinal != rt.ordinal) return false
            val lk = lt.material.key
            val rk = rt.material.key
            return if (lk != null && rk != null) lk == rk else lt.clipId == rt.clipId
        }

        leftTurns.forEach { lt ->
            val candidates = rightTurns.mapIndexedNotNull { idx, rt ->
                if (idx in usedRight || !matches(lt, rt)) null else idx to rt
            }
            val chosen = candidates.firstOrNull { (_, rt) -> rt.clipId == lt.clipId && intervalsOverlap(lt, rt) }
                ?: candidates.firstOrNull { (_, rt) -> intervalsOverlap(lt, rt) }
                ?: candidates.firstOrNull { (_, rt) -> pairByLeftClip[lt.clipId]?.b?.snap?.clipId == rt.clipId }
                ?: candidates.firstOrNull()
            if (chosen != null) {
                usedRight += chosen.first
                val rt = chosen.second
                val coverage = turnCoverage(lt, rt, leftRefs, rightRefs)
                val traceKey = "turn#${lt.material.traceId.ifBlank { "clip#${lt.clipId}" }}#${lt.surface}#${lt.ordinal}.preserved"
                val preserved = coverage == TurnCoverage.FULL
                val detail = buildString {
                    append("A：${materialShort(lt.material)} 源 ${fmtMs(lt.startMs)}–${fmtMs(lt.endMs)}")
                    append(if (lt.clipLevel) "（片段级字幕稿）" else "（逐句字幕）")
                    append("；B：片段 #${rt.clipId} 源 ${fmtMs(rt.startMs)}–${fmtMs(rt.endMs)}")
                    append(if (rt.clipLevel) "（片段级字幕稿，无法定位句内具体位置）" else "（逐句字幕）")
                    append("；B 字幕「${excerpt(rt.text)}」")
                    if (coverage == TurnCoverage.PARTIAL) append("；B 取用区间已变化，无法确认转折对应的原声是否完整（无法还原逐句时间轴）")
                }
                val evidence = "A/B 字幕文本均含${lt.kindLabel}「${lt.surface}」；按素材 + 源区间 + 同素材序号配对（不按文案判同一条）；" +
                    "B 片段 #${rt.clipId} 入剪" +
                    if (preserved) "且取用区间覆盖该转折" else "但取用区间已变化，覆盖情况无法还原"
                out += ItemDraft(
                    category = DecisionCategory.TURN,
                    severity = if (preserved) DecisionSeverity.INFO else DecisionSeverity.NOTICE,
                    title = if (preserved) "被保留的转折：${lt.kindLabel}「${lt.surface}」仍保留在 B 的字幕中"
                    else "转折待确认：${lt.kindLabel}「${lt.surface}」在 B 的字幕中，但取用区间已变化",
                    detail = detail,
                    evidence = evidence,
                    traceKey = traceKey,
                    primarySide = "B",
                    ref = rightRefs.firstOrNull { it.snap.clipId == rt.clipId },
                    sourceStart = rt.startMs,
                    sourceEnd = rt.endMs,
                    focus = rt.startMs,
                    overrideGlobalStart = rt.globalMs?.let { (it - REPLAY_CONTEXT_MS).coerceAtLeast(0L) },
                    overrideGlobalEnd = rt.globalMs?.let { it + REPLAY_CONTEXT_MS },
                    overrideReplayClipId = rt.clipId,
                    unrestorable = rt.material.key == null
                )
            } else {
                // 同源重复片段：该处副本被删，但 B 的同素材字幕里仍有同一转折词 → 转折内容并未丢失，
                // 由对应的删减 / 裁剪条目说明；这里不重复报「转折丢失」。
                val surfaceStillInB = rightTurns.any { rt ->
                    lt.material.key != null && rt.material.key == lt.material.key && rt.surface == lt.surface
                }
                if (surfaceStillInB) return@forEach
                // 在 B 中找不到同一素材 + 同一转折 + 同一序号的保留项：区分丢失原因
                val pair = pairByLeftClip[lt.clipId]
                val sameMaterialIncluded = rightRefs.any { it.included && lt.material.key != null && it.material.key == lt.material.key }
                val bTextHasSurface = pair?.b?.let { b ->
                    val text = MeaningText.clean(b.snap.subtitleDraft.ifBlank { b.snap.subtitleEn })
                    text.contains(lt.surface)
                } ?: false
                val lostTitle: String
                val lostDetail: String
                val severity: DecisionSeverity
                val unrestorable: Boolean
                when {
                    pair?.b?.included == false -> {
                        lostTitle = "转折丢失：B 未入剪该片段，${lt.kindLabel}「${lt.surface}」不在 B"
                        lostDetail = "A：${materialShort(lt.material)} 片段 #${lt.clipId} 源 ${fmtMs(lt.startMs)}–${fmtMs(lt.endMs)} 含${lt.kindLabel}「${lt.surface}」；" +
                            "B 中对应片段 #${pair.b.snap.clipId} 未入剪。"
                        severity = DecisionSeverity.CRITICAL
                        unrestorable = lt.material.key == null
                    }
                    pair?.b?.included == true -> {
                        when {
                            pair.b.material.key != lt.material.key -> {
                                lostTitle = "转折无法核对：B 中同一片段已改用其他素材，${lt.kindLabel}「${lt.surface}」是否保留无法还原"
                                lostDetail = "A：源 ${fmtMs(lt.startMs)}–${fmtMs(lt.endMs)}；B：同一片段 #${pair.b.snap.clipId} 的素材来源已变化，" +
                                    "无法按素材与区间确认转折是否保留（无法还原）。"
                                severity = DecisionSeverity.NOTICE
                                unrestorable = true
                            }
                            bTextHasSurface -> {
                                lostTitle = "转折待确认：${lt.kindLabel}「${lt.surface}」在 B 字幕中，但源区间不重叠，无法确认是否同一处"
                                lostDetail = "A：源 ${fmtMs(lt.startMs)}–${fmtMs(lt.endMs)}；B：源 ${fmtMs(pair.b.startMs)}–${fmtMs(pair.b.endMs)}；" +
                                    "版本快照未保存逐句字幕时间轴，无法确认对应关系（无法还原）。"
                                severity = DecisionSeverity.NOTICE
                                unrestorable = true
                            }
                            else -> {
                                lostTitle = "转折丢失：B 字幕修改后不再含${lt.kindLabel}「${lt.surface}」"
                                lostDetail = "A：片段 #${lt.clipId} 字幕含「${lt.surface}」；B：片段 #${pair.b.snap.clipId} 字幕为「" +
                                    "${excerpt(MeaningText.clean(pair.b.snap.subtitleDraft.ifBlank { pair.b.snap.subtitleEn }))}」。"
                                severity = DecisionSeverity.CRITICAL
                                unrestorable = false
                            }
                        }
                    }
                    lt.material.key == null -> {
                        lostTitle = "转折无法核对：${lt.kindLabel}「${lt.surface}」所在旧素材记录缺失（无法还原）"
                        lostDetail = "A：片段 #${lt.clipId} 源 ${fmtMs(lt.startMs)}–${fmtMs(lt.endMs)} 含${lt.kindLabel}「${lt.surface}」；" +
                            "旧素材记录已不在工程中，B 中无法按素材核对是否保留。"
                        severity = DecisionSeverity.NOTICE
                        unrestorable = true
                    }
                    sameMaterialIncluded -> {
                        lostTitle = "转折待确认：${lt.kindLabel}「${lt.surface}」在 B 的同源片段中未匹配到（取用区间不同）"
                        lostDetail = "A：源 ${fmtMs(lt.startMs)}–${fmtMs(lt.endMs)}；B 有同源入剪片段但源区间未覆盖该转折；" +
                            "版本快照未保存逐句字幕时间轴，无法还原具体位置。"
                        severity = DecisionSeverity.NOTICE
                        unrestorable = true
                    }
                    else -> {
                        lostTitle = "转折丢失：B 未保留同源片段，${lt.kindLabel}「${lt.surface}」不在 B"
                        lostDetail = "A：${materialShort(lt.material)} 片段 #${lt.clipId} 源 ${fmtMs(lt.startMs)}–${fmtMs(lt.endMs)} 含${lt.kindLabel}「${lt.surface}」；" +
                            "B 中没有同素材的入剪片段。"
                        severity = DecisionSeverity.CRITICAL
                        unrestorable = false
                    }
                }
                out += ItemDraft(
                    category = DecisionCategory.TURN,
                    severity = severity,
                    title = lostTitle,
                    detail = lostDetail,
                    evidence = "A 字幕含${lt.kindLabel}「${lt.surface}」（源 ${fmtMs(lt.startMs)}–${fmtMs(lt.endMs)}）；B 无同素材 + 同序号 + 源区间覆盖的保留项",
                    traceKey = "turn#${lt.material.traceId.ifBlank { "clip#${lt.clipId}" }}#${lt.surface}#${lt.ordinal}.lost",
                    primarySide = "A",
                    ref = leftRefs.firstOrNull { it.snap.clipId == lt.clipId },
                    sourceStart = lt.startMs,
                    sourceEnd = lt.endMs,
                    focus = lt.startMs,
                    overrideGlobalStart = lt.globalMs?.let { (it - REPLAY_CONTEXT_MS).coerceAtLeast(0L) },
                    overrideGlobalEnd = lt.globalMs?.let { it + REPLAY_CONTEXT_MS },
                    overrideReplayClipId = lt.clipId,
                    unrestorable = unrestorable
                )
            }
        }

        // B 新增的转折（A 没有匹配项）
        rightTurns.forEachIndexed { idx, rt ->
            if (idx in usedRight) return@forEachIndexed
            val existsInLeft = leftTurns.any { lt ->
                lt.surface == rt.surface && lt.ordinal == rt.ordinal &&
                    ((lt.material.key != null && lt.material.key == rt.material.key) || lt.clipId == rt.clipId)
            }
            if (existsInLeft) return@forEachIndexed
            out += ItemDraft(
                category = DecisionCategory.TURN,
                severity = DecisionSeverity.NOTICE,
                title = "新增转折：${rt.kindLabel}「${rt.surface}」出现在 B 的字幕中",
                detail = "B：${materialShort(rt.material)} 片段 #${rt.clipId} 源 ${fmtMs(rt.startMs)}–${fmtMs(rt.endMs)}；字幕「${excerpt(rt.text)}」；" +
                    "A 中对应片段未入剪或字幕不含该转折。",
                evidence = "B 字幕含${rt.kindLabel}「${rt.surface}」（源 ${fmtMs(rt.startMs)}–${fmtMs(rt.endMs)}）；A 无同素材 + 同序号的对应项",
                traceKey = "turn#${rt.material.traceId.ifBlank { "clip#${rt.clipId}" }}#${rt.surface}#${rt.ordinal}.added",
                primarySide = "B",
                ref = rightRefs.firstOrNull { it.snap.clipId == rt.clipId },
                sourceStart = rt.startMs,
                sourceEnd = rt.endMs,
                focus = rt.startMs,
                overrideGlobalStart = rt.globalMs?.let { (it - REPLAY_CONTEXT_MS).coerceAtLeast(0L) },
                overrideGlobalEnd = rt.globalMs?.let { it + REPLAY_CONTEXT_MS },
                overrideReplayClipId = rt.clipId,
                unrestorable = rt.material.key == null
            )
        }
        return out
    }

    private enum class TurnCoverage { FULL, PARTIAL }

    private fun turnCoverage(
        lt: TurnOccurrence,
        rt: TurnOccurrence,
        leftRefs: List<Ref>,
        rightRefs: List<Ref>
    ): TurnCoverage {
        val eps = 50L
        fun contains(outerStart: Long, outerEnd: Long, innerStart: Long, innerEnd: Long): Boolean =
            outerEnd > outerStart && outerStart <= innerStart + eps && outerEnd + eps >= innerEnd
        val lClip = leftRefs.firstOrNull { it.snap.clipId == lt.clipId }
        val rClip = rightRefs.firstOrNull { it.snap.clipId == rt.clipId }
        return when {
            // 两侧都是逐句字幕：B 的逐句源区间覆盖 A 的逐句区间才算完整保留
            !lt.clipLevel && !rt.clipLevel ->
                if (contains(rt.startMs, rt.endMs, lt.startMs, lt.endMs)) TurnCoverage.FULL else TurnCoverage.PARTIAL
            // A 只有片段级字幕：B 片段区间覆盖 A 的片段区间才算完整（B 可能另有逐句时间码）
            lt.clipLevel && rClip != null ->
                if (contains(rClip.startMs, rClip.endMs, lClip?.startMs ?: lt.startMs, lClip?.endMs ?: lt.endMs)) {
                    TurnCoverage.FULL
                } else {
                    TurnCoverage.PARTIAL
                }
            // A 逐句、B 只有片段级字幕：B 片段区间覆盖 A 的逐句区间才算完整
            !lt.clipLevel && rt.clipLevel && rClip != null ->
                if (contains(rClip.startMs, rClip.endMs, lt.startMs, lt.endMs)) TurnCoverage.FULL else TurnCoverage.PARTIAL
            // 两侧都只有片段级（片段记录缺失时退回转折自身区间）
            else ->
                if (contains(rt.startMs, rt.endMs, lt.startMs, lt.endMs)) TurnCoverage.FULL else TurnCoverage.PARTIAL
        }
    }

    private fun intervalsOverlap(lt: TurnOccurrence, rt: TurnOccurrence): Boolean {
        if (lt.endMs <= lt.startMs || rt.endMs <= rt.startMs) return lt.clipId == rt.clipId
        return lt.startMs < rt.endMs && rt.startMs < lt.endMs
    }

    // ---------------------------------------------------------------------
    // 草稿 → 条目
    // ---------------------------------------------------------------------

    private class ItemDraft(
        val category: DecisionCategory,
        val severity: DecisionSeverity,
        val title: String,
        val detail: String,
        val evidence: String,
        val traceKey: String,
        val primarySide: String,
        val ref: Ref?,
        val sourceStart: Long?,
        val sourceEnd: Long?,
        val focus: Long?,
        val unrestorable: Boolean = false,
        val overrideGlobalStart: Long? = null,
        val overrideGlobalEnd: Long? = null,
        val overrideReplayClipId: Long? = null
    ) {
    }

    private fun buildItem(d: ItemDraft, index: Int): DecisionItem {
        val material = d.ref?.material
        val replayClipId = d.overrideReplayClipId ?: d.ref?.snap?.clipId
        val mediaMissing = material?.key != null && !material.fileExists
        val replayable = material?.key != null && material.fileExists && replayClipId != null
        val focusMs = d.focus ?: d.sourceStart ?: 0L
        val gStart = d.overrideGlobalStart ?: d.ref?.let { globalAt(it, focusMs - REPLAY_CONTEXT_MS) }
        val gEnd = d.overrideGlobalEnd ?: d.ref?.let { globalAt(it, focusMs + REPLAY_CONTEXT_MS) }
        return DecisionItem(
            id = String.format(Locale.US, "C%02d", index),
            category = d.category,
            severity = d.severity,
            title = d.title,
            detail = d.detail,
            evidence = d.evidence,
            traceKey = d.traceKey,
            primarySide = d.primarySide,
            clipId = replayClipId,
            materialLabel = material?.label.orEmpty(),
            sameSourceCount = material?.sameSourceCount ?: 0,
            unrestorable = d.unrestorable || material?.key == null,
            mediaMissing = mediaMissing,
            sourceStartMs = d.sourceStart,
            sourceEndMs = d.sourceEnd,
            focusSourceMs = focusMs,
            globalStartMs = gStart,
            globalEndMs = gEnd,
            replayClipId = replayClipId,
            replayable = replayable
        )
    }

    // ---------------------------------------------------------------------
    // 小工具
    // ---------------------------------------------------------------------

    private fun sameEditableFields(a: ClipEditSnapshot, b: ClipEditSnapshot): Boolean =
        a.trimStartMs == b.trimStartMs &&
            a.trimEndMs == b.trimEndMs &&
            MeaningText.clean(a.subtitleDraft) == MeaningText.clean(b.subtitleDraft) &&
            MeaningText.clean(a.subtitleEn) == MeaningText.clean(b.subtitleEn) &&
            abs(a.volumeGain - b.volumeGain) <= FLOAT_EPS &&
            a.voiceoverText == b.voiceoverText &&
            a.voiceoverPath == b.voiceoverPath &&
            abs(VersionCompareLogic.clampSpeed(a.speed) - VersionCompareLogic.clampSpeed(b.speed)) <= FLOAT_EPS &&
            a.transitionType == b.transitionType

    private fun relinkNote(a: Ref, b: Ref, relinked: Boolean): String =
        if (relinked) "（按素材与源区间配对：片段 #${a.snap.clipId} ↔ #${b.snap.clipId}）" else ""

    private fun materialShort(m: MaterialInfo): String =
        if (m.key == null) "素材无法还原（旧素材记录缺失）" else
            buildString {
                append(m.label)
                if (m.sameSourceCount > 1) append("（同源 ${m.sameSourceCount} 段）")
                if (!m.fileExists) append("（媒体文件缺失）")
            }

    private fun intervalText(ref: Ref): String =
        if (ref.hasInterval) "${fmtMs(ref.startMs)}–${fmtMs(ref.endMs)}" else "无法还原（缺少源区间）"

    private fun focusStart(ref: Ref): Long =
        if (ref.hasInterval) ref.startMs else 0L

    private fun globalAt(ref: Ref, sourceMs: Long): Long? {
        if (!ref.included) return null
        val start = ref.globalStartMs ?: return null
        val span = (ref.endMs - ref.startMs).coerceAtLeast(1L)
        val offset = (sourceMs - ref.startMs).coerceIn(0L, span)
        val play = (offset / VersionCompareLogic.clampSpeed(ref.snap.speed)).toLong()
        return start + play
    }

    private fun audioNote(gain: Float): String =
        if (gain > AUDIBLE_GAIN) "保留原声（音量 ${fmtGain(gain)}）" else "不保留原声（音量 ${fmtGain(gain)}，已静音）"

    private fun hasAnyIncludedSubtitle(leftRefs: List<Ref>, rightRefs: List<Ref>): Boolean =
        leftRefs.any { it.included && (MeaningText.clean(it.snap.subtitleDraft).isNotBlank() || MeaningText.clean(it.snap.subtitleEn).isNotBlank()) } ||
            rightRefs.any { it.included && (MeaningText.clean(it.snap.subtitleDraft).isNotBlank() || MeaningText.clean(it.snap.subtitleEn).isNotBlank()) }

    fun fmtMs(ms: Long): String {
        val total = ms.coerceAtLeast(0L)
        val sec = total / 1000
        val tenth = (total % 1000) / 100
        return String.format(Locale.US, "%d:%02d.%d", sec / 60, sec % 60, tenth)
    }

    fun fmtDelta(ms: Long): String = String.format(Locale.US, "%.1fs", ms.coerceAtLeast(0L) / 1000f)

    private fun fmtGain(gain: Float): String = String.format(Locale.US, "%.2fx", gain)

    fun excerpt(text: String, max: Int = EXCERPT_MAX): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        return if (flat.length <= max) flat else flat.take(max) + "…"
    }
}
