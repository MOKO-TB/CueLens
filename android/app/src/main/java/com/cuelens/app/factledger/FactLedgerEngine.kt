package com.cuelens.app.factledger

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.fact.FactCompareStatus
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactInput
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.model.FactCategory
import java.util.Locale

/**
 * 「跨片段事实一致性账本」纯 Kotlin 聚合与检测引擎（无 Android / 网络依赖，可 JVM 单测）。
 *
 * 口径说明（与既有事实核对链路保持一致，不改变原 [FactConflictEngine] 行为）：
 * - 聚合：项目内全部事实行（口述/字幕 + 画面 OCR）按类别分组、按时间线顺序排列为事实账本 / 时间轴；
 *   每条事实展示值、来源片段与裁剪区间、来源类型（口述/字幕 vs 画面 OCR）与核对状态；
 * - 检测：仅对价格（[FactCategory.PRICE]）与店名/地点（[FactCategory.PLACE]）做跨片段自动比对，
 *   归一化与冲突判定完全复用 [FactConflictEngine.compareOne]（价格数值交集 / 名称主体与经营类型）；
 *   时间 / 其他类事实只列入账本，不做跨片段自动冲突判定（与引擎“描述性事实不自动判冲突”一致）；
 * - 去重：口述 vs 画面的矛盾若已被事实行的冲突状态机覆盖（PENDING / 已裁决，且画面证据指向同一片段同一原文），
 *   不再重复生成跨片段条目，避免同一矛盾在门禁中被重复计数；
 * - 裁决：用户对跨片段条目指定采信值或标为无法判断；裁决只写入项目级账本 JSON（[FactLedgerCodec]），
 *   不改写事实核对行；未裁决条目计入公开/发布导出门禁待核对（沿用 [FactConflictEngine.needsReview] 的
 *   “待裁决恒需处理、无法判断不阻塞”口径），并接入合规总检预留的跨片段一致性项。
 */
object FactLedgerEngine {

    /** 参与跨片段自动冲突检测的类别（价格、店名/地点）。 */
    val DETECTED_CATEGORIES: Set<FactCategory> = setOf(FactCategory.PRICE, FactCategory.PLACE)

    /** 账本分组展示顺序：价格、店名/地点、时间、其他。 */
    private val CATEGORY_ORDER = listOf(FactCategory.PRICE, FactCategory.PLACE, FactCategory.TIME, FactCategory.OTHER)

    /**
     * 聚合事实账本并检测跨片段疑似不一致。
     *
     * @param facts 项目内全部事实核对行（口述/字幕 + 画面 OCR）。
     * @param clips 项目内全部片段（用于来源定位与时间线排序）。
     * @param adjudications 既有裁决（按 [issueKey] 关联；事实行重建后 id 变化不影响回挂）。
     */
    fun build(
        facts: List<FactCheckEntity>,
        clips: List<ClipEntity>,
        adjudications: Map<String, CrossFactAdjudication> = emptyMap()
    ): FactLedger {
        val orderedClips = clips.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val refs = facts.map { toRef(it, orderedClips) }
        val groups = CATEGORY_ORDER.mapNotNull { category ->
            val entries = refs.filter { it.category == category }
                .sortedWith(compareBy({ it.clipOrder ?: Int.MAX_VALUE }, { it.factId }))
            if (entries.isEmpty()) null else FactLedgerGroup(category, entries)
        }
        val issues = detectIssues(facts, orderedClips, adjudications)
        return FactLedger(
            groups = groups,
            issues = issues,
            totalFacts = facts.size,
            effectivelyVerifiedCount = refs.count { it.effectivelyVerified },
            rowNeedsReviewCount = refs.count { it.needsReview },
            pendingIssueCount = issues.count { it.isPending },
            resolvedIssueCount = issues.count { !it.isPending }
        )
    }

    /** 便捷入口：直接从项目持久化 JSON 解码裁决后构建账本。 */
    fun buildFromProject(
        project: com.cuelens.app.data.ProjectEntity?,
        facts: List<FactCheckEntity>,
        clips: List<ClipEntity>
    ): FactLedger = build(facts, clips, FactLedgerCodec.decode(project?.factLedgerJson))

    // ---------------------------------------------------------------------
    // 账本条目
    // ---------------------------------------------------------------------

    private fun toRef(fact: FactCheckEntity, orderedClips: List<ClipEntity>): LedgerFactRef {
        val state = FactConflictState.fromNameSafe(fact.conflictState)
        val idx = fact.sourceClipId?.let { id -> orderedClips.indexOfFirst { it.id == id } } ?: -1
        val hasEvidence = state.hasVisualBasis && fact.conflictVisualValue.isNotBlank()
        return LedgerFactRef(
            factId = fact.id,
            category = FactCategory.fromNameSafe(fact.category),
            label = fact.label,
            valueText = fact.valueText,
            sourceClipId = fact.sourceClipId,
            sourceType = fact.sourceType,
            verified = fact.verified,
            conflictState = state,
            clipOrder = if (idx >= 0) idx + 1 else null,
            clipLabel = clipSourceLabel(fact.sourceClipId, orderedClips),
            visualEvidence = if (hasEvidence) fact.conflictVisualValue else "",
            visualEvidenceClipId = if (hasEvidence) fact.conflictVisualClipId else null,
            visualEvidenceClipLabel = if (hasEvidence) clipSourceLabel(fact.conflictVisualClipId, orderedClips) else ""
        )
    }

    /** 事实来源片段的展示标签：第 N 段 + 裁剪区间；不暴露本机文件路径（与事实核对卡同一文案口径）。 */
    fun clipSourceLabel(clipId: Long?, orderedClips: List<ClipEntity>): String {
        if (clipId == null) return "未记录来源片段"
        val idx = orderedClips.indexOfFirst { it.id == clipId }
        if (idx < 0) return "来源片段已不在时间线（可能已删除）"
        val clip = orderedClips[idx]
        val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
        return "第 ${idx + 1} 段（${formatClock(clip.trimStartMs)}–${formatClock(endMs)}）"
    }

    private fun formatClock(ms: Long): String {
        val totalSec = ms.coerceAtLeast(0L) / 1000L
        return String.format(Locale.US, "%02d:%02d", totalSec / 60, totalSec % 60)
    }

    // ---------------------------------------------------------------------
    // 跨片段检测
    // ---------------------------------------------------------------------

    private fun detectIssues(
        facts: List<FactCheckEntity>,
        orderedClips: List<ClipEntity>,
        adjudications: Map<String, CrossFactAdjudication>
    ): List<CrossFactIssue> {
        val candidates = facts.filter {
            FactCategory.fromNameSafe(it.category) in DETECTED_CATEGORIES &&
                it.valueText.isNotBlank() && it.sourceClipId != null
        }
        val byKey = linkedMapOf<String, CrossFactIssue>()
        for (i in candidates.indices) {
            for (j in i + 1 until candidates.size) {
                val a = candidates[i]
                val b = candidates[j]
                if (a.category != b.category) continue
                if (a.sourceClipId == b.sourceClipId) continue
                // 已被事实行冲突状态机覆盖的口述 vs 画面矛盾不重复生成（避免门禁重复计数）
                if (alreadyHandledByRow(a, b) || alreadyHandledByRow(b, a)) continue
                val category = FactCategory.fromNameSafe(a.category)
                val comparison = compareCross(category, a.valueText, b.valueText)
                if (comparison.status != FactCompareStatus.CONFLICT) continue
                val key = issueKey(category, a, b)
                if (key in byKey) continue
                val decision = adjudications[key]
                byKey[key] = CrossFactIssue(
                    issueKey = key,
                    category = category,
                    left = toRef(a, orderedClips),
                    right = toRef(b, orderedClips),
                    reason = conflictReason(category, a, b),
                    resolution = decision?.resolution ?: CrossFactResolution.PENDING,
                    adoptedValue = decision?.adoptedValue.orEmpty()
                )
            }
        }
        return byKey.values.sortedWith(
            compareBy(
                { !it.isPending },
                { CATEGORY_ORDER.indexOf(it.category) },
                { it.left.clipOrder ?: Int.MAX_VALUE },
                { it.issueKey }
            )
        )
    }

    /**
     * 跨片段比对：完全复用 [FactConflictEngine] 的归一化与冲突判定。
     * 引擎以「口述 vs 画面」为比对原型，其判定只依赖类别与文本；这里把两侧事实映射为该原型，
     * 使口述-口述 / 画面-画面 / 口述-画面跨片段比对与既有事实核对使用同一套确定性规则。
     */
    private fun compareCross(category: FactCategory, a: String, b: String) =
        FactConflictEngine.compareOne(
            voice = FactInput(category = category, value = a, sourceType = FactSourceTypes.VOICE),
            visualFacts = listOf(FactInput(category = category, value = b, sourceType = FactSourceTypes.VISUAL_OCR))
        )

    /** 口述 vs 画面矛盾是否已被事实行冲突状态机覆盖（待裁决 / 已裁决，且画面证据指向同一片段同一原文）。 */
    private fun alreadyHandledByRow(voice: FactCheckEntity, visual: FactCheckEntity): Boolean {
        if (voice.sourceType == FactSourceTypes.VISUAL_OCR) return false
        if (visual.sourceType != FactSourceTypes.VISUAL_OCR) return false
        val state = FactConflictState.fromNameSafe(voice.conflictState)
        if (!state.isConflict) return false
        if (voice.conflictVisualClipId != visual.sourceClipId) return false
        val evidences = voice.conflictVisualValue
            .split(FactConflictEngine.VISUAL_VALUE_SEPARATOR)
            .map { it.trim() }
        return visual.valueText.trim() in evidences
    }

    private fun conflictReason(category: FactCategory, a: FactCheckEntity, b: FactCheckEntity): String =
        when (category) {
            FactCategory.PRICE -> {
                val va = FactConflictEngine.normalizePriceValues(a.valueText)
                val vb = FactConflictEngine.normalizePriceValues(b.valueText)
                "价格数值不一致：${formatPriceValues(va)} ≠ ${formatPriceValues(vb)}（归一化后无交集）"
            }
            FactCategory.PLACE ->
                "店名/地点归一化比对不一致（名称主体或经营类型矛盾；不做拼音 / 模糊纠错）"
            else -> "跨片段规则比对不一致"
        }

    private fun formatPriceValues(values: List<Double>): String =
        values.joinToString("、") { "${FactConflictEngine.formatPrice(it)} 元" }

    /**
     * 内容派生的稳定键：类别 + 双方（片段 id : 来源类型 : 原文），与双方顺序无关。
     * 事实行重建（数据库 id 变化）后键不变，既有裁决仍可回挂。
     */
    fun issueKey(category: FactCategory, a: FactCheckEntity, b: FactCheckEntity): String {
        val ta = sideToken(a)
        val tb = sideToken(b)
        val (first, second) = if (ta <= tb) ta to tb else tb to ta
        return "${category.name}|$first|$second"
    }

    private fun sideToken(fact: FactCheckEntity): String =
        "${fact.sourceClipId}:${fact.sourceType}:${fact.valueText.trim()}"

    // ---------------------------------------------------------------------
    // 合规总检 / 门禁接入
    // ---------------------------------------------------------------------

    /** 未裁决跨片段疑似不一致的可读描述（接入合规总检预留的 crossClipConflicts 项）。 */
    fun pendingIssueDescriptions(ledger: FactLedger): List<String> =
        ledger.issues.filter { it.isPending }.map { issue ->
            "${issue.category.label}：${issue.left.clipLabel} ${issue.left.sourceLabel}「${issue.left.valueText.trim()}」 ≠ " +
                "${issue.right.clipLabel} ${issue.right.sourceLabel}「${issue.right.valueText.trim()}」" +
                "（${issue.reason}）· 待确认，可在事实账本中裁决"
        }

    // ---------------------------------------------------------------------
    // 裁决写入（纯函数：返回新的项目级账本 JSON，由仓库持久化）
    // ---------------------------------------------------------------------

    /** 用户裁决：指定采信值（ADOPTED）或标为无法判断（UNDETERMINED）；PENDING 请求视为撤销裁决。 */
    fun adjudicate(
        projectJson: String?,
        issueKey: String,
        resolution: CrossFactResolution,
        adoptedValue: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val decisions = FactLedgerCodec.decode(projectJson).toMutableMap()
        if (resolution == CrossFactResolution.PENDING) {
            decisions.remove(issueKey)
        } else {
            decisions[issueKey] = CrossFactAdjudication(
                resolution = resolution,
                adoptedValue = if (resolution == CrossFactResolution.ADOPTED) adoptedValue.trim() else "",
                decidedAtMs = nowMs
            )
        }
        return FactLedgerCodec.encode(decisions)
    }

    /** 撤销某条跨片段裁决（回到「疑似不一致 · 待确认」）。 */
    fun resetAdjudication(projectJson: String?, issueKey: String): String {
        val decisions = FactLedgerCodec.decode(projectJson).toMutableMap()
        decisions.remove(issueKey)
        return FactLedgerCodec.encode(decisions)
    }

    /**
     * 事实行更新后的账本联动（任务卡 01）：只保留仍能对上「现存跨片段疑似不一致」的裁决。
     * - 事实原文不变、来源片段不变：issueKey 不变，原裁决继续生效；
     * - 变价（18→28）或换来源片段：旧 issueKey 失效，旧裁决被清理，新组合重新处于「待确认」；
     * - 删除来源片段：其事实行被清理，相关裁决随之清掉。
     * 返回规范化后的 `factLedgerJson`（无有效裁决时返回空串，与既有空串语义一致）。
     */
    fun retainAdjudicationsFor(
        projectJson: String?,
        rows: List<FactCheckEntity>,
        clips: List<ClipEntity>
    ): String {
        val decisions = FactLedgerCodec.decode(projectJson)
        if (decisions.isEmpty()) return projectJson.orEmpty()
        val currentKeys = build(rows, clips, emptyMap()).issues.map { it.issueKey }.toSet()
        val kept = decisions.filterKeys { it in currentKeys }
        return if (kept.isEmpty()) "" else FactLedgerCodec.encode(kept)
    }
}
