package com.cuelens.app.quote

import com.cuelens.app.cloud.ReadingLine
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.reshoot.GuidedReshoot
import com.cuelens.app.reshoot.PendingReshootRecord

/**
 * P03 · 从一句话发起定向补拍并回到原句（纯 Kotlin，无 Android 依赖，可 JVM 单测）。
 *
 * 复用既有能力：
 * - [QuotePictureEngine]：原句条目（字幕 ID / 片段 / 源区间 / 当前时间线位置）、关键词、[QuoteReshootContext]；
 * - [com.cuelens.app.reshoot.ReshootRecoveryEngine] / [PendingReshootRecord]：候选只存素材库、待办持久化与恢复；
 * - [com.cuelens.app.replace.PictureReplacementEngine.redactionVerified]：新拍素材脱敏是否已核实。
 *
 * 本引擎只做纯规则：入口预填（目标 / 范围 / 风险）、已有待办冲突、补拍返回核对（同一工程、素材存在、
 * 字幕未被重新生成、原区间仍有效、锁定 / 脱敏 / 已入剪）与只读定位。任何写入都必须由用户在确认弹窗中显式触发。
 */
object QuoteReshootEngine {

    /** 原句范围：仅本人桌面 / 未限定。用于区分「示意」「仅本人桌面」与「扩大范围风险」。 */
    enum class Scope(val label: String) {
        LOCAL("仅本人桌面"),
        GENERAL("未限定范围")
    }

    data class ScopeAnalysis(
        val scope: Scope,
        val scopeLabel: String,
        /** 新拍画面的定位：仅作示意，不证明原句内容。 */
        val illustrativeNote: String,
        /** 扩大范围风险提示：不得把局部画面说成全部。 */
        val rangeRisk: String,
        val guidance: String
    )

    /** 入口预填：工程、主片、字幕 ID、文本快照与源区间都记录在 [context] 中，不新增持久化字段。 */
    data class Prefill(
        val projectId: Long,
        val context: QuoteReshootContext,
        val goal: String,
        val guidance: String,
        val scope: ScopeAnalysis,
        val line: QuoteLine
    )

    enum class ReturnStatus {
        /** 校验通过：可展示新旧画面对照并等待用户确认（确认前不改时间线）。 */
        READY,
        /** 原句字幕 / 时间码 / 原区间已变化：引导重新选句，不按相似文字强行绑定。 */
        NEEDS_RESELECT,
        /** 不能可靠恢复（错工程 / 锁定 / 脱敏未核实 / 原片段缺失）：只交只读定位与保留素材。 */
        READ_ONLY,
        /** 候选缺失 / 已入剪 / 文件丢失：清理待办，不改时间线。 */
        CLEANUP
    }

    enum class ReturnReason {
        OK,
        WRONG_PROJECT,
        PROJECT_MISSING,
        CANDIDATE_MISSING,
        CANDIDATE_FILE_MISSING,
        CANDIDATE_LOCKED,
        CANDIDATE_ALREADY_INCLUDED,
        SOURCE_CLIP_MISSING,
        SOURCE_CUT_AWAY,
        SOURCE_LOCKED,
        SUBTITLE_REGENERATED,
        SAME_TEXT_ELSEWHERE,
        RANGE_INVALID,
        REDACTION_UNVERIFIED
    }

    /** 只读定位目标：当前工程内原句（或原片段）的成片起点，仅用于跳转查看，不改任何数据。 */
    data class LocateTarget(
        val projectId: Long,
        val clipId: Long,
        val cueId: Long?,
        val globalStartMs: Long,
        val text: String
    )

    data class ReturnDecision(
        val projectId: Long,
        val status: ReturnStatus,
        val reason: ReturnReason,
        val message: String,
        val locate: LocateTarget? = null,
        /** 原锚点不再相邻：需要用户重新选择插入位置或仅存素材（复用既有补拍预览弹窗）。 */
        val needsReposition: Boolean = false,
        val notices: List<String> = emptyList(),
        val quoteLine: QuoteLine? = null,
        val quoteClip: ClipEntity? = null,
        val candidate: ClipEntity? = null,
        val redactionVerified: Boolean = true
    ) {
        val isReady: Boolean get() = status == ReturnStatus.READY
    }

    // ------------------------------------------------------------------
    // 1) 范围 / 示意 / 扩大范围风险
    // ------------------------------------------------------------------

    private val LOCAL_MARKERS = listOf(
        "我坐的这桌", "我坐的", "我这张桌", "我这桌", "我面前", "我旁边", "我的桌面", "本人桌面", "本桌", "这桌"
    )

    private val BROAD_MARKERS = listOf(
        "全店", "所有桌", "所有的桌", "整个店", "整个餐厅", "整个咖啡馆", "每家", "全部", "店里都", "这家店", "全场"
    )

    fun analyzeScope(text: String): ScopeAnalysis {
        val t = text.trim()
        val local = LOCAL_MARKERS.any { t.contains(it) }
        val broad = BROAD_MARKERS.any { t.contains(it) }
        val scope = when {
            local -> Scope.LOCAL
            else -> Scope.GENERAL
        }
        val illustrative = "新拍画面仅作示意，不证明原句内容为真。"
        return when {
            scope == Scope.LOCAL -> ScopeAnalysis(
                scope = scope,
                scopeLabel = scope.label,
                illustrativeNote = illustrative,
                rangeRisk = if (broad) {
                    "扩大范围风险：原句既提到「本人这桌」又提到更大范围，补拍只拍本人桌面，不得把局部画面说成全部。"
                } else {
                    "扩大范围风险：原句只说本人所坐的这桌，补拍与说明不得扩大为「全店 / 所有桌都没有」。"
                },
                guidance = "只拍说话人自己坐的这桌桌面及周边，不要扩大到全店或其他桌；新画面仅作示意，不证明原句内容。"
            )
            broad -> ScopeAnalysis(
                scope = scope,
                scopeLabel = scope.label,
                illustrativeNote = illustrative,
                rangeRisk = "扩大范围风险：原句已涉及较大范围，局部画面不能证明整体结论。",
                guidance = "按原句提到的范围取景；局部画面不能证明整体结论，新画面仅作示意。"
            )
            else -> ScopeAnalysis(
                scope = scope,
                scopeLabel = scope.label,
                illustrativeNote = illustrative,
                rangeRisk = "原句未限定范围：不要把局部画面扩大为全部。",
                guidance = "按原句提到的范围取景；不要把局部画面扩大为全部，新画面仅作示意。"
            )
        }
    }

    // ------------------------------------------------------------------
    // 2) 入口预填（只读，不写库）
    // ------------------------------------------------------------------

    /**
     * 把 P02 的 [ReadingLine] 精确映射回当前时间线的 [QuoteLine]：
     * 按字幕 ID（而非相似文字）绑定；阅读页行与当前字幕 / 片段快照不一致时返回 null（时间线已变化，需重选）。
     */
    fun resolveQuoteLine(
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        readingLine: ReadingLine
    ): QuoteLine? {
        val clip = clips.firstOrNull { it.id == readingLine.clipId && it.includeInEdit } ?: return null
        val timed = cues.filter {
            it.clipId == clip.id && it.projectId == clip.projectId && (it.textZh.isNotBlank() || it.textEn.isNotBlank())
        }.sortedBy { it.startMs }
        val key: String
        if (readingLine.cueIndex != null) {
            val cue = timed.getOrNull(readingLine.cueIndex) ?: return null
            if (cue.textZh.trim() != readingLine.zh.trim() || cue.textEn.trim() != readingLine.en.trim()) return null
            key = "cue:${cue.id}"
        } else {
            if (timed.isNotEmpty()) return null
            if (clip.subtitleDraft.trim() != readingLine.zh.trim() || clip.subtitleEn.trim() != readingLine.en.trim()) return null
            key = "clip:${clip.id}"
        }
        val line = QuotePictureEngine.buildLines(clips, cues).firstOrNull { it.key == key } ?: return null
        return line.takeIf { it.isInTimeline }
    }

    fun defaultGoal(text: String, scope: ScopeAnalysis): String {
        val snippet = text.replace(Regex("\\s+"), " ").trim().take(24)
        return "补拍「$snippet」的示意画面（${scope.scopeLabel}）"
    }

    /**
     * 生成入口预填。用户可在确认弹窗中修改目标文本；[goalInput] 为 null 时使用预填目标。
     * 预填只记录当前工程 / 主片 / 字幕 ID / 文本快照 / 源区间，不创建任务、不写任何数据。
     */
    fun buildPrefill(
        projectId: Long,
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        readingLine: ReadingLine,
        goalInput: String? = null
    ): Prefill? {
        val line = resolveQuoteLine(clips, cues, readingLine) ?: return null
        val scope = analyzeScope(line.displayText)
        val goal = goalInput?.trim()?.takeIf { it.isNotBlank() } ?: defaultGoal(line.displayText, scope)
        val keywords = QuotePictureEngine.extractKeywords(line.displayText).joinToString(" ")
        val context = QuotePictureEngine.buildReshootContext(
            line = line,
            anchor = line.defaultSentenceEndAnchor,
            keywordsInput = keywords,
            subject = goal
        )
        val guidance = "目标：$goal。${scope.guidance}${scope.rangeRisk}"
        return Prefill(projectId, context, goal, guidance, scope, line)
    }

    /** 已有待补拍任务时先提示、不覆盖：内存中的任务与已落盘的待办都算。 */
    internal fun pendingConflict(activeTask: GuidedReshoot?, persisted: PendingReshootRecord?, projectId: Long): String? {
        val task = activeTask?.takeIf { it.projectId == projectId }
        if (task != null) {
            val title = task.title.ifBlank { "未命名" }
            return if (task.candidateId == null) {
                "已有待补拍任务「$title」尚未完成拍摄；请先完成或取消它，本卡不会覆盖已有任务。"
            } else {
                "已有待补拍素材「$title」等待回到原句预览确认；请先处理它，本卡不会覆盖。"
            }
        }
        if (persisted != null && persisted.projectId == projectId) {
            val title = persisted.title.ifBlank { "未命名" }
            return "已有待补拍素材「$title」等待回到原句预览确认；请先处理它，本卡不会覆盖。"
        }
        return null
    }

    // ------------------------------------------------------------------
    // 3) 补拍返回核对（只读）
    // ------------------------------------------------------------------

    private fun sameTextExistsElsewhere(
        cues: List<SubtitleCueEntity>,
        projectId: Long,
        text: String,
        excludeCueId: Long
    ): Boolean {
        val target = text.trim()
        if (target.isEmpty()) return false
        return cues.any { cue ->
            cue.projectId == projectId && cue.id != excludeCueId &&
                cue.textZh.trim().ifBlank { cue.textEn.trim() } == target
        }
    }

    /** 只读定位：当前工程内原句（优先按字幕 ID 找到的当前字幕起点；找不到则退回原片段起点）。 */
    fun locateFor(
        projectId: Long,
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        quote: QuoteReshootContext
    ): LocateTarget? {
        val projectClips = clips.filter { it.projectId == projectId }
        val source = projectClips.firstOrNull { it.id == quote.quoteClipId && it.includeInEdit } ?: return null
        val window = QuotePictureEngine.timelineWindows(projectClips).firstOrNull { it.clip.id == source.id } ?: return null
        val cue = quote.quoteCueId?.let { id ->
            cues.firstOrNull { it.id == id && it.clipId == source.id && it.projectId == projectId }
        }
        val global = if (cue != null) {
            window.sourceToGlobalMs(cue.startMs.coerceIn(window.window.startMs, window.window.endMs))
        } else {
            window.globalStartMs
        }
        val text = cue?.let { it.textZh.trim().ifBlank { it.textEn.trim() } } ?: quote.quoteText
        return LocateTarget(projectId, source.id, cue?.id, global, text)
    }

    private fun cleanup(projectId: Long, reason: ReturnReason, message: String): ReturnDecision =
        ReturnDecision(projectId, ReturnStatus.CLEANUP, reason, message)

    private fun readOnly(
        projectId: Long,
        reason: ReturnReason,
        message: String,
        locate: LocateTarget?,
        quoteLine: QuoteLine? = null,
        quoteClip: ClipEntity? = null,
        candidate: ClipEntity? = null,
        redactionVerified: Boolean = true
    ): ReturnDecision = ReturnDecision(
        projectId = projectId,
        status = ReturnStatus.READ_ONLY,
        reason = reason,
        message = message,
        locate = locate,
        quoteLine = quoteLine,
        quoteClip = quoteClip,
        candidate = candidate,
        redactionVerified = redactionVerified
    )

    private fun reselect(
        projectId: Long,
        reason: ReturnReason,
        message: String,
        locate: LocateTarget?,
        quoteClip: ClipEntity? = null,
        candidate: ClipEntity? = null
    ): ReturnDecision = ReturnDecision(
        projectId = projectId,
        status = ReturnStatus.NEEDS_RESELECT,
        reason = reason,
        message = message,
        locate = locate,
        quoteClip = quoteClip,
        candidate = candidate
    )

    /**
     * 补拍返回先核对：同一工程 → 工程 / 候选存在 → 素材文件存在 → 候选未锁定 / 未入剪 →
     * 原句所在片段仍在时间线且未锁定 → 字幕未被重新生成（按字幕 ID + 文本快照 + 原区间，不按相似文字）→
     * 原区间仍有效 → 脱敏已核实。任何一步失败都不改时间线，返回可执行的最小动作（重选 / 只读定位 / 仅存素材）。
     */
    internal fun evaluateReturn(
        task: GuidedReshoot,
        activeProjectId: Long?,
        projectExists: Boolean,
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        candidateFileExists: (String) -> Boolean,
        sensitiveRedactionEnabled: Boolean
    ): ReturnDecision {
        val projectId = task.projectId
        val quote = task.quote
        val projectClips = clips.filter { it.projectId == projectId }
        val projectCues = cues.filter { it.projectId == projectId }
        val locate = quote?.let { locateFor(projectId, clips, cues, it) }

        if (activeProjectId != null && activeProjectId != projectId) {
            return readOnly(
                projectId = projectId,
                reason = ReturnReason.WRONG_PROJECT,
                message = "这段补拍属于工程 #$projectId，当前工程不会被改动；请切回原工程再处理。",
                locate = locate
            )
        }
        if (!projectExists) {
            return cleanup(projectId, ReturnReason.PROJECT_MISSING, "原工程已不存在，待预览补拍任务已清理。")
        }
        val candidate = task.candidateId?.let { id -> projectClips.firstOrNull { it.id == id } }
            ?: return cleanup(projectId, ReturnReason.CANDIDATE_MISSING, "新拍素材已不在工程中，未改动时间线。")
        if (candidate.userLocked) {
            return readOnly(
                projectId = projectId,
                reason = ReturnReason.CANDIDATE_LOCKED,
                message = "新拍素材已锁定，已按素材保留，不改动时间线。",
                locate = locate,
                candidate = candidate
            )
        }
        if (candidate.includeInEdit) {
            return cleanup(projectId, ReturnReason.CANDIDATE_ALREADY_INCLUDED, "新拍素材已在时间线中，不会重复插入。")
        }
        val path = candidate.filePath
        if (path.isBlank() || !candidateFileExists(path)) {
            return cleanup(projectId, ReturnReason.CANDIDATE_FILE_MISSING, "新拍素材文件已无法读取，未改动时间线。")
        }
        if (quote == null) {
            // 非原句补拍（旧流程）：只做候选层核对，沿用既有补拍预览弹窗。
            return ReturnDecision(
                projectId = projectId,
                status = ReturnStatus.READY,
                reason = ReturnReason.OK,
                message = "补拍素材已就绪，等待确认。",
                needsReposition = task.insertSlot == null && !task.originalPositionStillValid(projectClips),
                candidate = candidate
            )
        }

        val sourceClip = projectClips.firstOrNull { it.id == quote.quoteClipId }
            ?: return readOnly(
                projectId = projectId,
                reason = ReturnReason.SOURCE_CLIP_MISSING,
                message = "原句所在片段已不在工程中，无法可靠回到原句；新拍素材已保留，仅可保留素材。",
                locate = null,
                candidate = candidate
            )
        if (!sourceClip.includeInEdit) {
            return readOnly(
                projectId = projectId,
                reason = ReturnReason.SOURCE_CUT_AWAY,
                message = "原句所在片段已移出时间线，无法可靠回到原句；新拍素材已保留，仅可保留素材。",
                locate = null,
                quoteClip = sourceClip,
                candidate = candidate
            )
        }
        if (sourceClip.userLocked) {
            return readOnly(
                projectId = projectId,
                reason = ReturnReason.SOURCE_LOCKED,
                message = "原句所在片段已锁定，未改动时间线；新拍素材已保留，仅可只读定位原句。",
                locate = locate,
                quoteClip = sourceClip,
                candidate = candidate
            )
        }

        val quoteLine: QuoteLine
        if (quote.quoteKind == QuoteLineKind.CLIP_LEVEL.name) {
            val timed = projectCues.filter {
                it.clipId == sourceClip.id && (it.textZh.isNotBlank() || it.textEn.isNotBlank())
            }
            if (timed.isNotEmpty()) {
                return reselect(
                    projectId, ReturnReason.SUBTITLE_REGENERATED,
                    "原片段已生成逐句字幕，原片段级快照已失效；请重新选择句子，不会按相似文字强行绑定。",
                    locate, sourceClip, candidate
                )
            }
            val fresh = QuotePictureEngine.buildLines(projectClips, projectCues)
                .firstOrNull { it.key == quote.quoteKey && it.kind == QuoteLineKind.CLIP_LEVEL && it.clipId == sourceClip.id }
            if (fresh == null || fresh.displayText != quote.quoteText.trim() || fresh.state != QuoteLineState.IN_TIMELINE) {
                return reselect(
                    projectId, ReturnReason.SUBTITLE_REGENERATED,
                    "原句文本已变化，原片段级快照失效；请重新选择句子，不会按相似文字强行绑定。",
                    locate, sourceClip, candidate
                )
            }
            quoteLine = fresh
        } else {
            val cueId = quote.quoteCueId
                ?: return reselect(
                    projectId, ReturnReason.SUBTITLE_REGENERATED,
                    "缺少原句字幕 ID，无法确认原句；请重新选择句子。",
                    locate, sourceClip, candidate
                )
            val cue = projectCues.firstOrNull { it.id == cueId && it.clipId == sourceClip.id }
            if (cue == null) {
                val sameElsewhere = sameTextExistsElsewhere(projectCues, projectId, quote.quoteText, excludeCueId = cueId)
                return reselect(
                    projectId = projectId,
                    reason = if (sameElsewhere) ReturnReason.SAME_TEXT_ELSEWHERE else ReturnReason.SUBTITLE_REGENERATED,
                    message = if (sameElsewhere) {
                        "原句字幕已重新生成或被替换：别处出现相同文字，但不会按相似文字强行绑定；请重新选择句子。"
                    } else {
                        "原句字幕已重新生成或删除，无法确认原位置；请重新选择句子，不会按相似文字强行绑定。"
                    },
                    locate = locate,
                    quoteClip = sourceClip,
                    candidate = candidate
                )
            }
            val display = cue.textZh.trim().ifBlank { cue.textEn.trim() }
            if (display != quote.quoteText.trim()) {
                return reselect(
                    projectId, ReturnReason.SUBTITLE_REGENERATED,
                    "原句文本已变化（当前为「${display.take(24)}」），不会按相似文字强行绑定；请重新选择句子。",
                    locate, sourceClip, candidate
                )
            }
            val cueStart = cue.startMs.coerceAtLeast(0L)
            val cueEnd = cue.endMs.coerceAtLeast(cueStart)
            if (cueStart != quote.quoteSourceStartMs || cueEnd != quote.quoteSourceEndMs) {
                return reselect(
                    projectId, ReturnReason.RANGE_INVALID,
                    "原句时间码已变化，原区间不再有效；请重新选择句子。",
                    locate, sourceClip, candidate
                )
            }
            val fresh = QuotePictureEngine.buildLines(projectClips, projectCues)
                .firstOrNull { it.key == quote.quoteKey && it.cueId == cueId && it.clipId == sourceClip.id }
                ?: return reselect(
                    projectId, ReturnReason.SUBTITLE_REGENERATED,
                    "原句已不在当前时间线中；请重新选择句子，不会按相似文字强行绑定。",
                    locate, sourceClip, candidate
                )
            if (fresh.state != QuoteLineState.IN_TIMELINE) {
                return reselect(
                    projectId, ReturnReason.RANGE_INVALID,
                    "原句已被剪掉（原区间不在当前裁剪范围内）；请重新选择句子或恢复片段范围。",
                    locate, sourceClip, candidate
                )
            }
            val window = QuotePictureEngine.effectiveWindow(sourceClip)
            val start = quote.quoteSourceStartMs ?: -1L
            val end = quote.quoteSourceEndMs ?: -1L
            if (window == null || start < window.startMs || end > window.endMs || end <= start) {
                return reselect(
                    projectId, ReturnReason.RANGE_INVALID,
                    "原区间已超出片段当前有效范围；请重新选择句子。",
                    locate, sourceClip, candidate
                )
            }
            quoteLine = fresh
        }

        val redactionVerified = !sensitiveRedactionEnabled || PictureReplacementEngine.redactionVerified(candidate, true)
        if (!redactionVerified) {
            return readOnly(
                projectId = projectId,
                reason = ReturnReason.REDACTION_UNVERIFIED,
                message = "新拍素材脱敏未核实（尚未完成敏感扫描或未能抽取画面帧），不会自动插入时间线；请仅存素材后在剪辑台核对，或重新拍摄。",
                locate = locate,
                quoteLine = quoteLine,
                quoteClip = sourceClip,
                candidate = candidate,
                redactionVerified = false
            )
        }

        val scope = analyzeScope(quoteLine.displayText)
        return ReturnDecision(
            projectId = projectId,
            status = ReturnStatus.READY,
            reason = ReturnReason.OK,
            message = "已回到原句，可对照新旧画面后确认。",
            locate = locate,
            needsReposition = task.insertSlot == null && !task.originalPositionStillValid(projectClips),
            notices = listOf(
                "示意：${scope.illustrativeNote}",
                "范围：${scope.scopeLabel}。${scope.rangeRisk}",
                "确认前不会改动时间线；确认后只新增一次，补片静音，可撤销。"
            ),
            quoteLine = quoteLine,
            quoteClip = sourceClip,
            candidate = candidate,
            redactionVerified = true
        )
    }
}
