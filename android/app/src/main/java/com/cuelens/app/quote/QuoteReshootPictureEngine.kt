package com.cuelens.app.quote

import com.cuelens.app.capture.CaptureJournalStore
import com.cuelens.app.capture.CaptureStage
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementDraft
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.PictureReplacementValidation
import com.cuelens.app.replace.PictureReplacementStore
import com.cuelens.app.replace.ReplacementIssue
import com.cuelens.app.replace.ReplacementIssueCode
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.PendingReshootStore
import java.util.Locale

/**
 * R12 · 「定向补拍 · 只换画面（保留原声）」（纯 Kotlin，无 Android 依赖，可 JVM 单测）。
 *
 * 位置：沿用 P03「原句试听页（预览补拍）」的返回流程，在既有「插入片段」与「仅存素材」之外提供**独立的第三个选项**
 * 「只换画面 · 保留原声」。不修改 P03 的插入路径，也不让旧的 `replace` 布尔值承担第三种语义。
 *
 * 语义（复用 07「只换画面，保留原声」的同一套校验、映射与持久化）：
 * - 原句所在主片 = [QuoteReshootContext.quoteClipId]（主片保留原声、字幕与全部叠层；原声音量与成片总时长不变）；
 * - 目标时段 = 原句的源媒体区间 `[quoteSourceStartMs, quoteSourceEndMs)`（片段级原句取主片当前有效窗口整段）；
 * - 补充画面 = 本卡补拍候选（`includeInEdit = false`，确认后仍保持未入剪，只在换画面区间内静音提供画面）；
 * - 补片源范围 = 补片预览里当前选中的「整段 / 推荐区间 / 手动」范围；实际使用前 [ResolvedPictureReplacement.targetPlayMs]；
 * - 写入 = 只在 `picture_replacements_v1` 写入**一条**关联（确定性关联 ID，重复确认不重复写），清理待办；
 *   **不触碰**片段、字幕、原声音量、脱敏框、媒体文件；撤销 / 重做通过 [com.cuelens.app.history.TimelineStepExtras] 恢复整组关联。
 *
 * 拦截与退路（复用 [PictureReplacementEngine.validateDraft] 与 [PictureReplacementEngine.resolveAll]，与播放器 / 导出器 /
 * 发布前检查读取同一份 [ResolvedPictureReplacement]）：
 * - 补片过短、已有重叠、主片裁剪 / 变速 / 拆分导致目标无法映射、补片范围越界、脱敏未核实、同源、缺文件等，一律给出中文原因与退路；
 * - 校验不通过时不写关联、不改时间线、不清待办；**绝不暗中改成插入**——「插入片段」只能由用户另行主动点选；
 * - 原句返回核对（工程 / 主片 / 字幕 ID / 文本快照 / 源区间 / 脱敏）在确认时再次执行，任何变化都返回重选 / 只读定位。
 */
internal object QuoteReshootPictureEngine {

    const val ACTION_LABEL = "只换画面 · 保留原声"
    const val INSERT_LABEL = "插入片段"
    const val ASSOCIATION_PREFIX = "quote-reshoot-replace"

    /** 确定性关联 ID：同一工程 + 同一补拍候选只对应一条换画面关联（双击 / 进程重建后重复确认也只写一次）。 */
    fun associationIdFor(projectId: Long, candidateClipId: Long): String =
        "$ASSOCIATION_PREFIX-$projectId-$candidateClipId"

    /** 补拍候选对应的换画面关联（兼容旧 / 手工关联：同主片 + 同补片 + 同目标时段也视为已生效）。 */
    fun findAppliedAssociation(
        task: GuidedReshoot,
        existing: List<PictureReplacementAssociation>
    ): PictureReplacementAssociation? {
        val quote = task.quote ?: return null
        val candidateId = task.candidateId ?: return null
        val deterministic = associationIdFor(task.projectId, candidateId)
        return existing.firstOrNull { assoc ->
            assoc.projectId == task.projectId && (
                assoc.associationId == deterministic ||
                    (assoc.mainClipId == quote.quoteClipId && assoc.supplementClipId == candidateId &&
                        (quote.quoteSourceStartMs == null ||
                            (assoc.targetStartMs == quote.quoteSourceStartMs && assoc.targetEndMs == quote.quoteSourceEndMs)))
                )
        }
    }

    /** 原句 → 主片源目标时段：逐句取字幕源区间；片段级（无逐句时间码）取主片当前有效窗口整段。 */
    fun targetRangeFor(quote: QuoteReshootContext, mainClip: ClipEntity): Pair<Long, Long>? {
        val start = quote.quoteSourceStartMs
        val end = quote.quoteSourceEndMs
        if (start != null && end != null) return start to end
        if (quote.quoteKind != QuoteLineKind.CLIP_LEVEL.name) return null
        val win = PictureReplacementEngine.effectiveWindow(mainClip) ?: return null
        return win.startMs to win.endMs
    }

    /** 只换画面计划：校验 + 与播放器 / 导出器一致的时间映射 + 展示文案 + 原因与退路。纯只读，不写任何数据。 */
    data class Plan(
        val projectId: Long,
        val mainClipId: Long,
        val candidateClipId: Long?,
        val cueId: Long?,
        val quoteText: String,
        val targetStartMs: Long?,
        val targetEndMs: Long?,
        val sourceStartMs: Long?,
        val sourceEndMs: Long?,
        val targetPlayMs: Long = 0L,
        val draft: PictureReplacementDraft? = null,
        val validation: PictureReplacementValidation? = null,
        val resolved: ResolvedPictureReplacement? = null,
        val issues: List<ReplacementIssue> = emptyList(),
        val fallbacks: List<String> = emptyList(),
        val summaryLines: List<String> = emptyList(),
        val alreadyApplied: Boolean = false,
        val existingAssociationId: String? = null,
        val reason: String? = null,
        val canApply: Boolean = false
    ) {
        val isReady: Boolean get() = canApply

        fun hasIssue(code: ReplacementIssueCode): Boolean = issues.any { it.code == code }

        fun issueCode(code: ReplacementIssueCode): Boolean = hasIssue(code)
    }

    private val SUPERSEDED_WHEN_MAPPING_INVALID = setOf(
        ReplacementIssueCode.TARGET_OUTSIDE_CLIP,
        ReplacementIssueCode.TARGET_TOO_SHORT,
        ReplacementIssueCode.SUPPLEMENT_TOO_SHORT,
        ReplacementIssueCode.SUPPLEMENT_RANGE_INVALID
    )

    /**
     * 构建只换画面方案（只读）。
     *
     * @param sourceStartMs / sourceEndMs 补片当前选中的源范围；为 null 时取补片当前有效窗口整段（整段语义）。
     * @param existingAssociations 同一工程已有换画面关联（按仓库最新读取，用于重叠 / 幂等核对）。
     */
    fun plan(
        task: GuidedReshoot,
        clips: List<ClipEntity>,
        existingAssociations: List<PictureReplacementAssociation>,
        sourceStartMs: Long? = null,
        sourceEndMs: Long? = null,
        nowMs: Long = 0L,
        fileExists: (String) -> Boolean = { true },
        sensitiveRedactionEnabled: Boolean = true
    ): Plan {
        val quote = task.quote
        val projectId = task.projectId
        val base = Plan(
            projectId = projectId,
            mainClipId = quote?.quoteClipId ?: 0L,
            candidateClipId = task.candidateId,
            cueId = quote?.quoteCueId,
            quoteText = quote?.quoteText.orEmpty(),
            targetStartMs = null,
            targetEndMs = null,
            sourceStartMs = sourceStartMs,
            sourceEndMs = sourceEndMs
        )
        if (quote == null) {
            return base.copy(
                reason = "只有从原句发起的补拍才能选择「$ACTION_LABEL」；本卡不会把普通补拍改成只换画面。",
                fallbacks = listOf(insertFallback(), keepAssetFallback())
            )
        }
        val projectClips = clips.filter { it.projectId == projectId }
        val main = projectClips.firstOrNull { it.id == quote.quoteClipId }
        val candidate = task.candidateId?.let { id -> projectClips.firstOrNull { it.id == id } }
        if (main == null) {
            return base.copy(
                reason = "原句所在主片 #${quote.quoteClipId} 已不在当前工程，无法只换画面；新拍素材可仅存素材或重新补拍。",
                fallbacks = listOf(keepAssetFallback(), "重新选择原句并发起补拍。")
            )
        }
        if (candidate == null) {
            return base.copy(
                reason = "新拍补片不在当前工程中，无法只换画面；请仅存素材或重新补拍。",
                fallbacks = listOf(keepAssetFallback(), "重新补拍后再回到原句确认。")
            )
        }
        val target = targetRangeFor(quote, main)
        if (target == null) {
            return base.copy(
                mainClipId = main.id,
                candidateClipId = candidate.id,
                reason = "缺少原句源时间码，无法确定只换画面的目标时段；请重新选择句子后再补拍。",
                fallbacks = listOf(insertFallback(), keepAssetFallback())
            )
        }

        val applied = findAppliedAssociation(task, existingAssociations)
        if (applied != null) {
            val summary = summaryLines(
                quote = quote,
                main = main,
                candidate = candidate,
                targetStartMs = applied.targetStartMs,
                targetEndMs = applied.targetEndMs,
                sourceStartMs = applied.sourceStartMs,
                sourceEndMs = applied.sourceEndMs,
                targetPlayMs = PictureReplacementEngine.targetPlayDurationMs(main, applied.targetStartMs, applied.targetEndMs),
                resolved = null,
                scope = QuoteReshootEngine.analyzeScope(quote.quoteText)
            )
            return base.copy(
                mainClipId = main.id,
                candidateClipId = candidate.id,
                targetStartMs = applied.targetStartMs,
                targetEndMs = applied.targetEndMs,
                sourceStartMs = applied.sourceStartMs,
                sourceEndMs = applied.sourceEndMs,
                summaryLines = summary,
                alreadyApplied = true,
                existingAssociationId = applied.associationId,
                reason = "已按「$ACTION_LABEL」生效（关联 ${applied.associationId}），不会重复写入。",
                fallbacks = listOf("无需重复确认：可返回原画面或撤销一次。"),
                canApply = false
            )
        }

        val sWin = PictureReplacementEngine.effectiveWindow(candidate)
        val srcStart = sourceStartMs ?: sWin?.startMs
        val srcEnd = sourceEndMs ?: sWin?.endMs
        if (srcStart == null || srcEnd == null) {
            return base.copy(
                mainClipId = main.id,
                candidateClipId = candidate.id,
                targetStartMs = target.first,
                targetEndMs = target.second,
                reason = "补片没有可用的源画面范围，无法只换画面；请重新拍摄或仅存素材。",
                fallbacks = listOf("重新拍摄更长的画面；或改用「$INSERT_LABEL」/仅存素材。"),
                canApply = false
            )
        }
        val draft = PictureReplacementDraft(
            projectId = projectId,
            mainClipId = main.id,
            targetStartMs = target.first,
            targetEndMs = target.second,
            supplementClipId = candidate.id,
            sourceStartMs = srcStart,
            sourceEndMs = srcEnd,
            fitMode = PictureFitMode.FIT
        )
        val associationId = associationIdFor(projectId, candidate.id)
        // 1) 复用现有只换画面草稿校验（不写库）。
        val validation = PictureReplacementEngine.validateDraft(
            draft = draft,
            clips = clips,
            existing = existingAssociations,
            fileExists = fileExists,
            sensitiveRedactionEnabled = sensitiveRedactionEnabled
        )
        // 2) 用与播放器 / 导出器 / 发布前检查同一份映射解析一次（临时关联只存在内存，不落库）：
        //    覆盖主片变速后的成片时长、拆分边界、已有重叠、补充片自身脱敏门禁等真实映射结果。
        val provisional = PictureReplacementEngine.associationFromDraft(
            draft = draft,
            nowMs = if (nowMs > 0L) nowMs else 1L
        ).copy(associationId = associationId)
        val resolved = PictureReplacementEngine.resolveAll(
            projectId = projectId,
            clips = clips,
            associations = existingAssociations + provisional,
            fileExists = fileExists,
            sensitiveRedactionEnabled = sensitiveRedactionEnabled
        ).firstOrNull { it.associationId == associationId }

        val merged = LinkedHashMap<ReplacementIssueCode, ReplacementIssue>()
        resolved?.issues?.forEach { merged.putIfAbsent(it.code, it) }
        validation.issues.forEach { issue ->
            if (issue.code in merged) return@forEach
            // 映射已整体失效时，以真实主片（含拆分跟随 / 变速）给出的映射原因为主，避免叠加由旧窗口推导出的误导性「过短」。
            if (resolved != null && resolved.status != ReplacementStatus.VALID &&
                issue.code in SUPERSEDED_WHEN_MAPPING_INVALID
            ) return@forEach
            merged[issue.code] = issue
        }
        val issues = merged.values.toList()
        val canonicalDraft = if (resolved != null) draft.copy(
            targetStartMs = resolved.targetStartMs,
            targetEndMs = resolved.targetEndMs
        ) else draft
        val targetPlayMs = resolved?.targetPlayMs ?: validation.targetPlayMs
        val redactionOk = resolved?.redactionVerified
            ?: PictureReplacementEngine.redactionVerified(candidate, sensitiveRedactionEnabled)
        val canApply = validation.valid && resolved != null && resolved.status == ReplacementStatus.VALID &&
            redactionOk && issues.isEmpty()
        val scope = QuoteReshootEngine.analyzeScope(quote.quoteText)
        val reason = when {
            canApply -> null
            issues.isNotEmpty() && issues.all { it.code == ReplacementIssueCode.REDACTION_NOT_VERIFIED } ->
                "补片脱敏未核实：尚未完成敏感信息扫描或未抽到有效帧，不会写入只换画面；请先完成补片敏感扫描或仅存素材。"
            issues.isNotEmpty() -> issues.first().message
            resolved == null -> "无法解析只换画面时间映射，未写入关联；请仅存素材或重新补拍。"
            !redactionOk -> "补片脱敏未核实，不会写入只换画面；请先完成补片敏感扫描或仅存素材。"
            else -> "当前只换画面方案未通过校验，未写入关联。"
        }
        val fallbacks = buildList {
            issues.forEach { issue ->
                fallbackFor(issue.code)?.let { if (it !in this) add(it) }
            }
            if (!redactionOk && none { it.contains("扫描") }) add(fallbackFor(ReplacementIssueCode.REDACTION_NOT_VERIFIED)!!)
            if (canApply) {
                add("确认后只写入一条换画面关联；补片仍保持未入剪，字幕、成片总时长与原声音量不变，可撤销一次。")
            } else {
                add(insertFallback())
                add(keepAssetFallback())
            }
        }
        return Plan(
            projectId = projectId,
            mainClipId = main.id,
            candidateClipId = candidate.id,
            cueId = quote.quoteCueId,
            quoteText = quote.quoteText,
            targetStartMs = canonicalDraft.targetStartMs,
            targetEndMs = canonicalDraft.targetEndMs,
            sourceStartMs = srcStart,
            sourceEndMs = srcEnd,
            targetPlayMs = targetPlayMs,
            draft = canonicalDraft,
            validation = validation,
            resolved = resolved,
            issues = issues,
            fallbacks = fallbacks,
            summaryLines = summaryLines(
                quote = quote,
                main = main,
                candidate = candidate,
                targetStartMs = canonicalDraft.targetStartMs,
                targetEndMs = canonicalDraft.targetEndMs,
                sourceStartMs = srcStart,
                sourceEndMs = srcEnd,
                targetPlayMs = targetPlayMs,
                effectiveSourceStartMs = resolved?.effectiveSourceStartMs ?: validation.effectiveSourceStartMs,
                effectiveSourceEndMs = resolved?.effectiveSourceEndMs ?: validation.effectiveSourceEndMs,
                globalStartMs = resolved?.globalOutputStartMs,
                globalEndMs = resolved?.globalOutputEndMs,
                resolved = resolved,
                scope = scope
            ),
            reason = reason,
            canApply = canApply
        )
    }

    private fun summaryLines(
        quote: QuoteReshootContext,
        main: ClipEntity,
        candidate: ClipEntity,
        targetStartMs: Long,
        targetEndMs: Long,
        sourceStartMs: Long,
        sourceEndMs: Long,
        targetPlayMs: Long,
        effectiveSourceStartMs: Long = sourceStartMs,
        effectiveSourceEndMs: Long = (sourceStartMs + targetPlayMs).coerceAtMost(sourceEndMs.coerceAtLeast(sourceStartMs)),
        globalStartMs: Long? = null,
        globalEndMs: Long? = null,
        resolved: ResolvedPictureReplacement? = null,
        scope: QuoteReshootEngine.ScopeAnalysis
    ): List<String> {
        val fmt = PictureReplacementEngine::fmt
        val cueLabel = if (quote.quoteCueId != null) "字幕 #${quote.quoteCueId}" else "片段级（无逐句时间码）"
        val mainWin = PictureReplacementEngine.effectiveWindow(main)
        val mainWinText = if (mainWin == null) "—" else "${fmt(mainWin.startMs)}–${fmt(mainWin.endMs)}"
        val suppWin = PictureReplacementEngine.effectiveWindow(candidate)
        val suppWinText = if (suppWin == null) "—" else "${fmt(suppWin.startMs)}–${fmt(suppWin.endMs)}"
        val speed = String.format(Locale.US, "%.1f", resolved?.mainSpeed ?: main.speed.coerceIn(0.5f, 2.0f))
        val usedSrc = if (effectiveSourceEndMs > effectiveSourceStartMs) {
            "${fmt(effectiveSourceStartMs)}–${fmt(effectiveSourceEndMs)}（${fmt(effectiveSourceEndMs - effectiveSourceStartMs)} 秒）"
        } else {
            "—"
        }
        val globalText = if (globalStartMs != null && globalEndMs != null) {
            "成片 ${fmt(globalStartMs)}–${fmt(globalEndMs)}（${fmt(targetPlayMs)} 秒画面）"
        } else {
            "成片时长 ${fmt(targetPlayMs)} 秒（映射未成立）"
        }
        return listOf(
            "原句：「${quote.quoteText}」（$cueLabel · 主片 #${main.id} · 源目标 ${fmt(targetStartMs)}–${fmt(targetEndMs)}）",
            "原声：保留主片原声、字幕与全部叠层，原声音量不变；成片总时长不变。",
            "静音补片：素材 #${candidate.id}（确认后仍保持未入剪，只在换画面区间静音提供画面）；" +
                "补片可用源 $suppWinText，采用源 ${fmt(sourceStartMs)}–${fmt(sourceEndMs)}，实际使用 $usedSrc。",
            "目标时段：主片 #${main.id} 有效源 $mainWinText；源 ${fmt(targetStartMs)}–${fmt(targetEndMs)} → $globalText；" +
                "主片速度 ${speed}×。",
            "素材适用范围：${scope.scopeLabel}。${scope.illustrativeNote}${scope.rangeRisk}"
        )
    }

    private fun insertFallback(): String =
        "改用「$INSERT_LABEL」：保留原声，把补片作为新片段插入时间线（不会自动切换，需你另行主动点选）。"

    private fun keepAssetFallback(): String =
        "仅存素材：保留新拍素材到素材库，不改时间线、不写换画面关联。"

    private fun fallbackFor(code: ReplacementIssueCode): String? = when (code) {
        ReplacementIssueCode.TARGET_OVERLAP, ReplacementIssueCode.SUPPLEMENT_OVERLAP ->
            "先移除或调整同一主片上重叠的已有换画面（可在剪辑台「换画面」卡点「返回原画面 / 移除」），再回来确认；本卡不会覆盖已有换画面。"
        ReplacementIssueCode.SUPPLEMENT_TOO_SHORT ->
            "在下方把补片范围改为「整段」或拉长源范围；仍不够长时请重新拍摄更长的画面，或改用「$INSERT_LABEL」/仅存素材。"
        ReplacementIssueCode.TARGET_OUTSIDE_CLIP ->
            "原句所在主片已裁剪 / 拆分导致目标时段无法映射：请重新选择原句后再补拍，或仅存素材 / 改用「$INSERT_LABEL」。"
        ReplacementIssueCode.TARGET_TOO_SHORT ->
            "原句时段不足 0.5 秒（或主片变速后不足 0.3 秒），无法只换画面：请仅存素材或改用「$INSERT_LABEL」。"
        ReplacementIssueCode.SUPPLEMENT_RANGE_INVALID ->
            "在下方重新选择补片范围（或「整段」）；或仅存素材 / 改用「$INSERT_LABEL」。"
        ReplacementIssueCode.REDACTION_NOT_VERIFIED ->
            "补片尚未完成敏感信息扫描或未抽到有效帧：开启敏感信息脱敏时请先完成扫描再确认；或仅存素材 / 重新拍摄。"
        ReplacementIssueCode.MAIN_FILE_MISSING, ReplacementIssueCode.SUPPLEMENT_FILE_MISSING ->
            "源文件缺失或为空：请恢复文件；或仅存素材 / 重新拍摄。"
        ReplacementIssueCode.MAIN_CLIP_NOT_INCLUDED ->
            "主片未在时间线上启用：请先启用原片；或仅存素材。"
        ReplacementIssueCode.SUPPLEMENT_SAME_SOURCE ->
            "补片与主片来自同一素材，不能只换画面：请重新拍摄另一段画面，或仅存素材。"
        ReplacementIssueCode.MAIN_CLIP_MISSING, ReplacementIssueCode.SUPPLEMENT_MISSING ->
            "原片段或补片已不在工程中：请仅存素材或重新补拍。"
        ReplacementIssueCode.PROJECT_MISSING ->
            "当前工程已切换：请切回原工程再处理。"
        ReplacementIssueCode.UNREADABLE ->
            "无法读取素材：请恢复文件或重新补拍。"
    }

    // ------------------------------------------------------------------
    // 确认写入（只写一条关联 + 清理待办；不触碰时间线 / 字幕 / 原声音量）
    // ------------------------------------------------------------------

    sealed interface ConfirmOutcome {
        /** 已写入一条换画面关联，待办已清理；[before]/[after] 供撤销步骤恢复整组关联。 */
        data class Applied(
            val association: PictureReplacementAssociation,
            val before: List<PictureReplacementAssociation>,
            val after: List<PictureReplacementAssociation>,
            val plan: Plan
        ) : ConfirmOutcome

        /** 同一候选的换画面已生效（双击 / 重启 / 旧回调）：不重复写关联，仅清理待办。 */
        data class AlreadyApplied(
            val association: PictureReplacementAssociation,
            val plan: Plan?,
            val message: String
        ) : ConfirmOutcome

        /** 原句返回核对失败（错工程 / 字幕重建 / 区间失效 / 锁定 / 脱敏未核实等）或只换画面校验不通过：零写入。 */
        data class Blocked(
            val plan: Plan?,
            val returnDecision: QuoteReshootEngine.ReturnDecision? = null,
            val message: String
        ) : ConfirmOutcome

        data class Failed(val message: String) : ConfirmOutcome
    }

    /**
     * 用户确认「只换画面 · 保留原声」的纯写入编排（可 JVM 单测，可模拟进程重建）。
     *
     * 顺序：原句返回复核（与 P03 同一口径）→ 只换画面校验（含已有重叠 / 补片过短 / 变速 / 拆分 / 脱敏门禁 / 幂等）→
     * 写 1 条关联 → 清理当前任务待办（仅当仍是同一任务）→ 标记候选仍为素材。任一步失败都不改时间线；校验失败或
     * 原句变化时零写入。
     */
    fun confirm(
        task: GuidedReshoot,
        activeProjectId: Long?,
        projectExists: Boolean,
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        sourceStartMs: Long?,
        sourceEndMs: Long?,
        existing: List<PictureReplacementAssociation>,
        pendingStore: PendingReshootStore,
        pictureStore: PictureReplacementStore,
        journal: CaptureJournalStore?,
        candidateFileExists: (String) -> Boolean,
        sensitiveRedactionEnabled: Boolean,
        nowMs: Long
    ): ConfirmOutcome {
        if (task.quote == null || task.candidateId == null) {
            return ConfirmOutcome.Blocked(
                plan = null,
                message = "只有回到原句且候选已入库的补拍才能选择「$ACTION_LABEL」。"
            )
        }
        // 1) 跨工程：当前工程绝不被改动，也不清理原工程待办。
        if (activeProjectId != null && activeProjectId != task.projectId) {
            return ConfirmOutcome.Blocked(
                plan = null,
                message = "这段补拍属于工程 #${task.projectId}，当前工程不会被改动；请切回原工程再处理。"
            )
        }
        // 2) 再次核对原句：同一工程 / 素材 / 字幕未被重新生成 / 原区间仍有效 / 未锁定 / 脱敏已核实。
        val decision = QuoteReshootEngine.evaluateReturn(
            task = task,
            activeProjectId = activeProjectId,
            projectExists = projectExists,
            clips = clips,
            cues = cues,
            candidateFileExists = candidateFileExists,
            sensitiveRedactionEnabled = sensitiveRedactionEnabled
        )
        if (!decision.isReady) {
            return ConfirmOutcome.Blocked(plan = null, returnDecision = decision, message = decision.message)
        }
        // 3) 只换画面校验（复用 07 校验 + 映射解析）；失败时零写入，也不清理待办（由调用方保留原因供用户调整 / 改选）。
        val plan = plan(
            task = task,
            clips = clips,
            existingAssociations = existing,
            sourceStartMs = sourceStartMs,
            sourceEndMs = sourceEndMs,
            nowMs = nowMs,
            fileExists = candidateFileExists,
            sensitiveRedactionEnabled = sensitiveRedactionEnabled
        )
        if (plan.alreadyApplied) {
            val appliedAssoc = existing.firstOrNull { it.associationId == plan.existingAssociationId }
                ?: return ConfirmOutcome.Blocked(
                    plan = plan,
                    message = "已按「$ACTION_LABEL」生效，但读取关联失败；未重复写入。"
                )
            clearTaskPending(pendingStore, task)
            journal?.let { markKeptAsAsset(it, task, plan.candidateClipId ?: appliedAssoc.supplementClipId, nowMs) }
            return ConfirmOutcome.AlreadyApplied(
                association = appliedAssoc,
                plan = plan,
                message = "已按「$ACTION_LABEL」生效过（关联 ${appliedAssoc.associationId}），本次不重复写入；待办已清理，时间线与原声未改动。"
            )
        }
        if (!plan.canApply) {
            return ConfirmOutcome.Blocked(
                plan = plan,
                message = plan.reason ?: "当前只换画面方案未通过校验，未写入关联。"
            )
        }
        val draft = plan.draft ?: return ConfirmOutcome.Blocked(plan = plan, message = "缺少只换画面草稿，未写入关联。")
        val before = existing
        val provisional = PictureReplacementEngine.associationFromDraft(
            draft = draft,
            nowMs = nowMs,
            existingById = before.associateBy { it.associationId }
        ).copy(associationId = associationIdFor(task.projectId, draft.supplementClipId))
        return try {
            // 4) 只写一条换画面关联（同 ID 幂等覆盖，不产生第二条）；补片 / 片段 / 字幕 / 音量均不写入。
            pictureStore.save(provisional)
            // 5) 清理待办：仅当仍是同一任务，避免旧回调误删新待办。
            clearTaskPending(pendingStore, task)
            // 6) 补片保持未入剪（仅素材），录制票据记为保留素材。
            journal?.let { markKeptAsAsset(it, task, draft.supplementClipId, nowMs) }
            val after = (before.filterNot { it.associationId == provisional.associationId } + provisional)
                .sortedWith(compareBy({ it.createdAtMs }, { it.associationId }))
            ConfirmOutcome.Applied(provisional, before, after, plan)
        } catch (e: Exception) {
            ConfirmOutcome.Failed(e.message ?: "保存换画面关联失败")
        }
    }

    private fun clearTaskPending(pendingStore: PendingReshootStore, task: GuidedReshoot) {
        if (task.taskId.isBlank()) pendingStore.remove(task.projectId)
        else pendingStore.removeIfMatches(task.projectId, task.taskId)
    }

    private fun markKeptAsAsset(journal: CaptureJournalStore, task: GuidedReshoot, clipId: Long, nowMs: Long) {
        runCatching { journal.markStageForClip(task.projectId, clipId, CaptureStage.KEPT_AS_ASSET, nowMs) }
    }
}
