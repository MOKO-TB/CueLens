package com.cuelens.app.quote

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.meaning.MeaningCheckEngine
import com.cuelens.app.meaning.MeaningClipInput
import com.cuelens.app.meaning.MeaningCueInput
import com.cuelens.app.meaning.MeaningFingerprint
import com.cuelens.app.meaning.MeaningInput
import com.cuelens.app.meaning.MeaningIssueKind
import com.cuelens.app.meaning.MeaningOrigin
import com.cuelens.app.meaning.MeaningPictureInput
import com.cuelens.app.meaning.MeaningRisk
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.meaning.MeaningText
import com.cuelens.app.meaning.MeaningTextAnalyzer
import com.cuelens.app.meaning.MeaningUnitKind
import com.cuelens.app.meaning.TranscriptionConfidence
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement
import java.util.Locale

/**
 * S03 · 保留原话做短版的端侧确定性约束规划器（纯 Kotlin，无 Android 依赖，可 JVM 单测）。
 *
 * 规划顺序（与界面说明一致，**不是模型推理**）：
 * 1. 绑定原句：工程 / 源片引用 / 字幕 ID / 源区间 / 文本快照；重复句按位置区分，不按文本匹配。
 *    只有片段级记录、低可信或已剪掉时要求手动选范围 / 听原声确认，绝不猜测词级时间。
 * 2. 先给完整原句留位置（原声 + 同步字幕 + 用户锁定内容），按变速后的**播放时长**计预算；
 *    同一源片上的重叠区间合并只计一次；保护内容超预算、主轨静音时给出具体原因与可行选择，不自动截句 / 解锁 / 加速。
 * 3. 再从其余现有镜头按原顺序选可用片段：优先复用已有候选计划；不改变片段速度；放不下就取前缀，不为凑时长强行加速。
 * 4. 对同一组素材生成普通短版与保护版内存草稿：标出变化、预计时长、需复核的转折；普通版若也完整保留原意照实显示；
 *    沿用 [MeaningCheckEngine] 规则比较（旧人工确认绑定旧剪辑指纹，不会迁移到草稿）。
 * 5. 确认 / 保存前由 [recheck] 复核当前时间线、锁定、原句与脱敏状态；任何变化都要求重新生成，不沿用旧确认。
 */
object QuoteKeepShortPlanner {

    const val RULE_LABEL: String = "端侧确定性规则规划（非模型推理）"
    const val BASIS_PREFIX: String = "【保留原话做短版 · 端侧确定性规则（非模型推理）】"
    const val MIN_SPAN_MS: Long = 500L
    const val MIN_PLAY_MS: Long = 300L
    const val MIN_SPEED: Float = 0.5f
    const val MAX_SPEED: Float = 2.0f
    const val SILENT_GAIN: Float = 0.001f

    // ------------------------------------------------------------------
    // 选句：绑定 / 低可信判断 / 重复句位置
    // ------------------------------------------------------------------

    fun bindLine(
        projectId: Long,
        line: QuoteLine,
        sourceKey: String,
        lowConfidence: Boolean = false,
        occurrenceLabel: String = "",
        confidenceLabel: String = ""
    ): KeepShortQuoteBinding = KeepShortQuoteBinding(
        projectId = projectId,
        key = line.key,
        kind = line.kind,
        clipId = line.clipId,
        cueId = line.cueId,
        sourceKey = sourceKey.trim().ifBlank { "clip:${line.clipId}" },
        sourceStartMs = line.sourceStartMs,
        sourceEndMs = line.sourceEndMs,
        textZh = line.textZh.trim(),
        textEn = line.textEn.trim(),
        textSnapshot = line.displayText.trim(),
        timelineClipIndex = line.timelineClipIndex,
        timelineStartMs = line.timelineStartMs,
        timelineEndMs = line.timelineEndMs,
        clipEffectiveStartMs = line.clipEffectiveStartMs,
        clipEffectiveEndMs = line.clipEffectiveEndMs,
        quoteState = line.state,
        lowConfidence = lowConfidence,
        occurrenceLabel = occurrenceLabel,
        confidenceLabel = confidenceLabel.ifBlank {
            if (line.isClipLevel) "片段级记录（无逐句时间码）" else "逐句字幕（句级时间码）"
        }
    )

    /** 已有原意检查记录中该句是否低可信（未确认 / 未修正）；无记录时按默认中等，不擅自标低。 */
    fun isLowConfidence(projectId: Long, line: QuoteLine, storedSources: List<MeaningSourceRecord>): Boolean {
        val mine = storedSources.filter { it.projectId == projectId && it.clipId == line.clipId }
        val hit = if (line.isClipLevel) {
            mine.firstOrNull { it.kind == MeaningSourceKind.CLIP_LEVEL }
        } else {
            val s = line.sourceStartMs ?: return false
            val e = line.sourceEndMs ?: return false
            mine.filter {
                it.kind == MeaningSourceKind.TIMED_CUE && it.sourceStartMs != null && it.sourceEndMs != null &&
                    overlaps(it.sourceStartMs, it.sourceEndMs, s, e)
            }.minByOrNull { kotlin.math.abs((it.sourceStartMs ?: 0L) - s) }
        }
        return hit?.effectiveConfidence == TranscriptionConfidence.LOW
    }

    private fun isLowConfidenceRange(
        projectId: Long,
        clipId: Long,
        startMs: Long,
        endMs: Long,
        storedSources: List<MeaningSourceRecord>
    ): Boolean {
        val hit = storedSources.filter {
            it.projectId == projectId && it.clipId == clipId && it.kind == MeaningSourceKind.TIMED_CUE &&
                it.sourceStartMs != null && it.sourceEndMs != null &&
                overlaps(it.sourceStartMs, it.sourceEndMs, startMs, endMs)
        }.minByOrNull { kotlin.math.abs((it.sourceStartMs ?: 0L) - startMs) }
        return hit?.effectiveConfidence == TranscriptionConfidence.LOW
    }

    /** 同文本的重复句按位置标「第 k 处 / 共 n 处」，绑定仍以 key / 字幕 ID / 源区间为准。 */
    fun occurrenceLabels(lines: List<QuoteLine>): Map<String, String> {
        val groups = lines.groupBy { normalizeText(it.displayText) }
        val out = mutableMapOf<String, String>()
        lines.forEach { line ->
            val group = groups[normalizeText(line.displayText)].orEmpty()
            if (group.size > 1) {
                val idx = group.indexOfFirst { it.key == line.key } + 1
                out[line.key] = "第 $idx 处 / 共 ${group.size} 处"
            }
        }
        return out
    }

    /** 选句列表：复用 [QuotePictureEngine.buildLines]，补充低可信、已剪掉、片段级与重复位置说明。 */
    fun buildOptions(
        projectId: Long,
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        storedSources: List<MeaningSourceRecord> = emptyList(),
        fileExists: (String) -> Boolean = { true }
    ): List<KeepShortQuoteOption> {
        val lines = QuotePictureEngine.buildLines(clips, cues)
        val occ = occurrenceLabels(lines)
        val clipById = clips.associateBy { it.id }
        return lines.map { line ->
            val clip = clipById[line.clipId]
            val low = isLowConfidence(projectId, line, storedSources)
            val cutAway = line.isCutAway || clip == null || !clip.includeInEdit
            val clipLevel = line.isClipLevel
            val needsManual = clipLevel || cutAway
            val needsListen = low && !needsManual
            val stateLabel = when {
                clip == null -> "源片段已不存在"
                clipLevel -> "片段级记录：需手动选范围并确认"
                cutAway -> "已剪掉：需手动选范围并确认"
                low -> "低可信转写：需先听原声确认"
                else -> "可保护（带句级时间码）"
            }
            val eff = clip?.let { QuotePictureEngine.effectiveWindow(it) }
            KeepShortQuoteOption(
                key = line.key,
                displayText = line.displayText,
                locationLabel = QuotePictureEngine.lineLocationLabel(line),
                occurrenceLabel = occ[line.key].orEmpty(),
                isClipLevel = clipLevel,
                isCutAway = cutAway,
                lowConfidence = low,
                stateLabel = stateLabel,
                needsManualRange = needsManual,
                needsListenConfirm = needsListen,
                sourceStartMs = line.sourceStartMs,
                sourceEndMs = line.sourceEndMs,
                clipId = line.clipId,
                cueId = line.cueId,
                timelineStartMs = line.timelineStartMs,
                timelineEndMs = line.timelineEndMs,
                sourceKey = clip?.let { QuotePictureEngine.sourceKeyOf(it) } ?: "",
                audioClipId = line.clipId,
                audioStartMs = line.sourceStartMs ?: eff?.startMs ?: line.clipEffectiveStartMs,
                audioEndMs = line.sourceEndMs ?: eff?.endMs ?: line.clipEffectiveEndMs,
                clipFileReadable = clip != null && fileExists(clip.filePath)
            )
        }
    }

    // ------------------------------------------------------------------
    // 指纹（确认 / 保存前复核：时间线、锁定、原句、脱敏）
    // ------------------------------------------------------------------

    fun timelineFingerprint(clips: List<ClipEntity>, cues: List<SubtitleCueEntity>): String {
        val clipPart = clips.sortedBy { it.id }.joinToString("|") { c ->
            "${c.id},${c.timelineOrder},${c.includeInEdit},${c.trimStartMs},${c.trimEndMs},${c.durationMs},${c.speed},${c.filePath},${c.volumeGain}"
        }
        val cuePart = cues.sortedBy { it.id }.joinToString("|") { q ->
            "${q.id},${q.clipId},${q.startMs},${q.endMs},${q.textZh},${q.textEn}"
        }
        return MeaningFingerprint.of("keep-short-timeline-v1", clipPart, cuePart)
    }

    fun lockFingerprint(clips: List<ClipEntity>): String =
        MeaningFingerprint.of(
            "keep-short-lock-v1",
            clips.sortedBy { it.id }.joinToString("|") { "${it.id},${it.userLocked}" }
        )

    fun redactionFingerprint(
        clips: List<ClipEntity>,
        blurPasserbyFaces: Boolean,
        sensitiveRedactionEnabled: Boolean
    ): String = MeaningFingerprint.of(
        "keep-short-redaction-v1",
        blurPasserbyFaces.toString(),
        sensitiveRedactionEnabled.toString(),
        clips.sortedBy { it.id }.joinToString("|") { "${it.id},${it.manualRedactRegionsJson}" }
    )

    fun quoteFingerprint(
        binding: KeepShortQuoteBinding,
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>
    ): String {
        val clip = clips.firstOrNull { it.id == binding.clipId }
        val cue = binding.cueId?.let { id -> cues.firstOrNull { it.id == id && it.clipId == binding.clipId } }
        return MeaningFingerprint.of(
            "keep-short-quote-v1",
            binding.projectId.toString(),
            binding.key,
            binding.kind.name,
            binding.clipId.toString(),
            binding.cueId?.toString() ?: "-",
            binding.sourceKey,
            binding.sourceStartMs?.toString() ?: "-",
            binding.sourceEndMs?.toString() ?: "-",
            binding.textZh,
            binding.textEn,
            binding.textSnapshot,
            clip?.filePath ?: "missing",
            clip?.let { QuotePictureEngine.sourceKeyOf(it) } ?: "missing",
            cue?.let { "${it.startMs},${it.endMs},${it.textZh},${it.textEn}" } ?: "no-cue"
        )
    }

    /** 复核草稿生成后当前状态是否仍一致；返回空列表表示可继续采用 / 保存。 */
    fun recheck(draftSet: KeepShortDraftSet, current: KeepShortRecheckInput): List<KeepShortIssue> {
        val out = mutableListOf<KeepShortIssue>()
        if (draftSet.projectId != current.projectId) {
            out += KeepShortIssue(
                KeepShortIssueCode.PROJECT_MISMATCH,
                KeepShortIssueSeverity.BLOCKING,
                "当前工程已切换，旧草稿作废：请重新选择原句并生成草稿（不会改动任何时间线）。"
            )
            return out
        }
        if (timelineFingerprint(current.clips, current.cues) != draftSet.timelineFingerprint) {
            out += KeepShortIssue(
                KeepShortIssueCode.TIMELINE_CHANGED,
                KeepShortIssueSeverity.BLOCKING,
                "时间线、片段裁剪 / 变速或字幕在草稿生成后已变化：请重新生成两版草稿后再采用，旧草稿不会沿用。"
            )
        }
        if (lockFingerprint(current.clips) != draftSet.lockFingerprint) {
            out += KeepShortIssue(
                KeepShortIssueCode.LOCK_CHANGED,
                KeepShortIssueSeverity.BLOCKING,
                "片段锁定状态在草稿生成后已变化：请重新生成草稿，保护版会按最新锁定内容重新规划。"
            )
        }
        if (quoteFingerprint(draftSet.quote, current.clips, current.cues) != draftSet.quoteFingerprint) {
            out += KeepShortIssue(
                KeepShortIssueCode.QUOTE_SNAPSHOT_CHANGED,
                KeepShortIssueSeverity.BLOCKING,
                "原句文本、时间码或所在片段在草稿生成后已变化：请重新选择原句，不沿用旧确认。"
            )
        }
        if (redactionFingerprint(current.clips, current.blurPasserbyFaces, current.sensitiveRedactionEnabled) != draftSet.redactionFingerprint) {
            out += KeepShortIssue(
                KeepShortIssueCode.REDACTION_CHANGED,
                KeepShortIssueSeverity.BLOCKING,
                "脱敏区域或脱敏设置（手动脱敏框 / 路人模糊 / 敏感信息脱敏）在草稿生成后已变化：请重新生成草稿后再采用。"
            )
        }
        return out
    }

    // ------------------------------------------------------------------
    // 规划入口
    // ------------------------------------------------------------------

    fun plan(input: KeepShortPlannerInput): KeepShortDraftSet {
        val ordered = input.clips.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val issues = mutableListOf<KeepShortIssue>()
        val now = input.nowMs
        val timelineFp = timelineFingerprint(input.clips, input.cues)
        val lockFp = lockFingerprint(input.clips)
        val redactionFp = redactionFingerprint(input.clips, input.blurPasserbyFaces, input.sensitiveRedactionEnabled)
        val quoteFp = quoteFingerprint(input.quote, input.clips, input.cues)
        val baselines = ensureBaselines(input)

        val resolved = resolveQuote(input, ordered, issues)
        val quoteOk = resolved != null && issues.none { it.isBlocking }

        val ordinary = buildOrdinaryDraft(input, ordered, issues, baselines, timelineFp, lockFp, redactionFp, quoteFp, resolved, now)
        val protected = if (quoteOk) {
            buildProtectedDraft(input, ordered, resolved!!, issues, baselines, timelineFp, lockFp, redactionFp, quoteFp, now)
        } else null

        val finalIssues = issues.distinctBy { "${it.code.name}|${it.clipId}|${it.associationId}|${it.message}" }
        val blocking = finalIssues.filter { it.isBlocking }
        val status = if (protected != null && blocking.isEmpty()) KeepShortPlanStatus.OK else KeepShortPlanStatus.BLOCKED
        val summary = when {
            protected != null && ordinary != null ->
                "已生成内存草稿：普通短版 ${sec(ordinary.totalPlayMs)} 秒 / 保护版 ${sec(protected.totalPlayMs)} 秒（目标 ${input.target.seconds} 秒）；时间线未改动。"
            protected != null ->
                "已生成保护版内存草稿 ${sec(protected.totalPlayMs)} 秒（目标 ${input.target.seconds} 秒）；普通短版未生成（见原因）。"
            else ->
                "未能生成保护版草稿：" + blocking.joinToString("；") { it.message }.ifBlank { "当前时间线没有可用片段。" }
        }
        return KeepShortDraftSet(
            projectId = input.projectId,
            target = input.target,
            quote = input.quote,
            quoteRange = resolved?.range,
            ordinary = ordinary,
            protected = protected,
            issues = finalIssues,
            status = status,
            summary = summary,
            timelineFingerprint = timelineFp,
            lockFingerprint = lockFp,
            redactionFingerprint = redactionFp,
            quoteFingerprint = quoteFp,
            generatedAtMs = now,
            ruleLabel = RULE_LABEL
        )
    }

    // ------------------------------------------------------------------
    // 原句解析
    // ------------------------------------------------------------------

    private data class ResolvedQuote(
        val clip: ClipEntity,
        val range: SourceWindow,
        val binding: KeepShortQuoteBinding,
        val lockedExpanded: Boolean
    )

    private fun resolveQuote(
        input: KeepShortPlannerInput,
        ordered: List<ClipEntity>,
        issues: MutableList<KeepShortIssue>
    ): ResolvedQuote? {
        val b = input.quote
        if (b.projectId != input.projectId) {
            issues += KeepShortIssue(
                KeepShortIssueCode.PROJECT_MISMATCH, KeepShortIssueSeverity.BLOCKING,
                "原句绑定的工程与当前工程不一致：请重新选择原句。"
            )
            return null
        }
        val clip = ordered.firstOrNull { it.id == b.clipId }
        if (clip == null) {
            issues += KeepShortIssue(
                KeepShortIssueCode.SOURCE_CLIP_MISSING, KeepShortIssueSeverity.BLOCKING,
                "原句所在片段（#${b.clipId}）已不存在：请重新选择原句或先恢复素材。",
                options = listOf("另选一句原句", "恢复 / 重新导入该素材后再生成"), clipId = b.clipId
            )
            return null
        }
        if (!input.fileExists(clip.filePath)) {
            issues += KeepShortIssue(
                KeepShortIssueCode.SOURCE_FILE_MISSING, KeepShortIssueSeverity.BLOCKING,
                "原句所在片段的源文件不可读或已丢失：无法保留原声，请恢复文件或另选原句。",
                options = listOf("恢复源文件后再生成", "另选一句可读的原句"), clipId = clip.id
            )
            return null
        }
        val sourceDur = clip.durationMs
        if (sourceDur < MIN_SPAN_MS) {
            issues += KeepShortIssue(
                KeepShortIssueCode.SOURCE_TOO_SHORT, KeepShortIssueSeverity.BLOCKING,
                "原句所在片段太短（${fmt(sourceDur)}），无法保留完整原声：请另选原句。",
                options = listOf("另选一句原句"), clipId = clip.id
            )
            return null
        }
        val eff = QuotePictureEngine.effectiveWindow(clip)

        var range: SourceWindow? = null
        var low = b.lowConfidence

        if (b.isTimed) {
            val cue = input.cues.firstOrNull { it.id == b.cueId && it.clipId == b.clipId }
            if (cue == null) {
                issues += KeepShortIssue(
                    KeepShortIssueCode.QUOTE_CHANGED, KeepShortIssueSeverity.BLOCKING,
                    "原句字幕（#${b.cueId}）已不存在或已变化：请重新选择原句，不沿用旧快照。",
                    options = listOf("重新选择原句"), clipId = clip.id
                )
                return null
            }
            if (MeaningText.clean(cue.textZh) != MeaningText.clean(b.textZh) ||
                MeaningText.clean(cue.textEn) != MeaningText.clean(b.textEn)
            ) {
                issues += KeepShortIssue(
                    KeepShortIssueCode.QUOTE_CHANGED, KeepShortIssueSeverity.BLOCKING,
                    "原句字幕文本已变化（快照「${b.textSnapshot.take(18)}」与当前不一致）：请重新选择原句并确认新快照。",
                    options = listOf("重新选择原句"), clipId = clip.id
                )
                return null
            }
            if (cue.startMs != b.sourceStartMs || cue.endMs != b.sourceEndMs) {
                issues += KeepShortIssue(
                    KeepShortIssueCode.QUOTE_CHANGED, KeepShortIssueSeverity.BLOCKING,
                    "原句时间码已变化（快照 ${fmt(b.sourceStartMs ?: 0L)}–${fmt(b.sourceEndMs ?: 0L)}，当前 ${fmt(cue.startMs)}–${fmt(cue.endMs)}）：请重新选择原句。",
                    options = listOf("重新选择原句"), clipId = clip.id
                )
                return null
            }
            if (cue.endMs <= cue.startMs || cue.startMs < 0L || cue.endMs > sourceDur) {
                issues += KeepShortIssue(
                    KeepShortIssueCode.QUOTE_CHANGED, KeepShortIssueSeverity.BLOCKING,
                    "原句时间码无效（超出片段时长 ${fmt(sourceDur)}）：请重新选择原句。",
                    options = listOf("重新选择原句"), clipId = clip.id
                )
                return null
            }
            low = low || isLowConfidenceRange(input.projectId, clip.id, cue.startMs, cue.endMs, input.storedSources)
            val cutAway = !clip.includeInEdit || eff == null ||
                !overlaps(cue.startMs, cue.endMs, eff.startMs, eff.endMs)
            if (cutAway) {
                val manual = input.manualRange
                if (manual == null || !input.manualRangeConfirmed) {
                    issues += KeepShortIssue(
                        KeepShortIssueCode.QUOTE_CUT_AWAY, KeepShortIssueSeverity.BLOCKING,
                        "这句原话已被剪掉或所在片段未入剪（字幕源 ${fmt(cue.startMs)}–${fmt(cue.endMs)}，" +
                            "当前有效范围 ${eff?.let { "${fmt(it.startMs)}–${fmt(it.endMs)}" } ?: "无"}）：" +
                            "请手动选择源范围并听原声确认后再保护，不会自动猜测词级时间。",
                        options = listOf(
                            "手动选择源范围并确认（将把该范围恢复入剪）",
                            "听原声确认后重试",
                            "另选一句原句，或先回时间线恢复片段范围"
                        ),
                        clipId = clip.id
                    )
                    return null
                }
                val v = validateManualRange(manual, sourceDur)
                if (v != null) {
                    issues += v.copy(clipId = clip.id)
                    return null
                }
                range = ensureMinSpan(manual.startMs, manual.endMs, sourceDur)
            } else {
                if (low && !input.listenConfirmed) {
                    issues += KeepShortIssue(
                        KeepShortIssueCode.LOW_CONFIDENCE_NEEDS_LISTEN, KeepShortIssueSeverity.BLOCKING,
                        "这句原话的转写可信度低：请先听原声确认这句文本与时间码后再保护（不会自动改写原句）。",
                        options = listOf("听原声并确认", "另选一句可信度高的原句"),
                        clipId = clip.id
                    )
                    return null
                }
                // 片段被拆：同一句字幕被拆分点夹成左右两段（同源片、文本相同、时间相邻）时合并为完整原句范围；
                // 保护版会在原片段（durationMs 为完整源片时长）上重新扩回完整范围，不把半句当整句保护。
                var qStart = cue.startMs
                var qEnd = cue.endMs
                val clipById = ordered.associateBy { it.id }
                val siblings = input.cues
                    .filter { c ->
                        c.id != cue.id && c.clipId != cue.clipId && c.endMs > c.startMs &&
                            MeaningText.clean(c.textZh) == MeaningText.clean(cue.textZh) &&
                            MeaningText.clean(c.textEn) == MeaningText.clean(cue.textEn)
                    }
                    .mapNotNull { c -> clipById[c.clipId]?.let { c to it } }
                    .filter { (_, sc) ->
                        sc.includeInEdit && sc.filePath.trim().isNotBlank() &&
                            sc.filePath.trim() == clip.filePath.trim() && sc.durationMs >= sourceDur
                    }
                var merged = true
                while (merged) {
                    merged = false
                    for ((sc, _) in siblings) {
                        if (sc.startMs <= qEnd && sc.endMs >= qStart) {
                            val ns = minOf(qStart, sc.startMs).coerceAtLeast(0L)
                            val ne = maxOf(qEnd, sc.endMs).coerceAtMost(sourceDur)
                            if (ns != qStart || ne != qEnd) {
                                qStart = ns
                                qEnd = ne
                                merged = true
                            }
                        }
                    }
                }
                range = ensureMinSpan(qStart, qEnd, sourceDur)
            }
        } else {
            val manual = input.manualRange
            if (manual == null) {
                issues += KeepShortIssue(
                    KeepShortIssueCode.CLIP_LEVEL_NO_TIMECODE, KeepShortIssueSeverity.BLOCKING,
                    "这条只有片段级记录、没有逐句时间码：请手动选择源范围并确认，或听原声确认后填写范围；不会猜测词级时间。",
                    options = listOf("手动选择源范围并确认", "听原声确认", "另选一句带时间码的原句"),
                    clipId = clip.id
                )
                return null
            }
            val v = validateManualRange(manual, sourceDur)
            if (v != null) {
                issues += v.copy(clipId = clip.id)
                return null
            }
            if (!input.manualRangeConfirmed) {
                issues += KeepShortIssue(
                    KeepShortIssueCode.MANUAL_RANGE_CONFIRM_REQUIRED, KeepShortIssueSeverity.BLOCKING,
                    "请先听原声或核对画面，确认手动范围 ${fmt(manual.startMs)}–${fmt(manual.endMs)} 后再保护。",
                    options = listOf("听原声并确认手动范围", "重新填写源范围"),
                    clipId = clip.id
                )
                return null
            }
            if (low && !input.listenConfirmed) {
                issues += KeepShortIssue(
                    KeepShortIssueCode.LOW_CONFIDENCE_NEEDS_LISTEN, KeepShortIssueSeverity.BLOCKING,
                    "这句原话的转写可信度低：请先听原声确认这句文本与手动范围后再保护。",
                    options = listOf("听原声并确认", "另选一句可信度高的原句"),
                    clipId = clip.id
                )
                return null
            }
            range = ensureMinSpan(manual.startMs, manual.endMs, sourceDur)
        }

        val finalRange = range ?: return null
        if (clip.volumeGain <= SILENT_GAIN) {
            issues += KeepShortIssue(
                KeepShortIssueCode.MAIN_TRACK_MUTED, KeepShortIssueSeverity.BLOCKING,
                "原句所在片段的主轨已静音（音量 ${fmtGain(clip.volumeGain)}）：保护版无法保留原声。请先恢复该片段音量，或另选一句。",
                options = listOf(
                    "回时间线把该片段音量恢复到可听范围后再生成",
                    "另选一句未静音的原句"
                ),
                clipId = clip.id
            )
            return null
        }
        val lockedExpanded = clip.userLocked && clip.includeInEdit && eff != null &&
            (finalRange.startMs < eff.startMs || finalRange.endMs > eff.endMs)
        return ResolvedQuote(clip = clip, range = finalRange, binding = b, lockedExpanded = lockedExpanded)
    }

    private fun validateManualRange(range: SourceWindow, sourceDur: Long): KeepShortIssue? {
        if (range.startMs < 0L || range.endMs <= range.startMs || range.endMs > sourceDur) {
            return KeepShortIssue(
                KeepShortIssueCode.MANUAL_RANGE_INVALID, KeepShortIssueSeverity.BLOCKING,
                "手动范围无效（${fmt(range.startMs)}–${fmt(range.endMs)}）：需落在源片 0–${fmt(sourceDur)} 内且结束大于开始。",
                options = listOf("重新填写源范围（单位：秒）")
            )
        }
        if (range.endMs - range.startMs < MIN_SPAN_MS) {
            return KeepShortIssue(
                KeepShortIssueCode.MANUAL_RANGE_INVALID, KeepShortIssueSeverity.BLOCKING,
                "手动范围太短（${fmt(range.endMs - range.startMs)}）：至少保留 ${fmt(MIN_SPAN_MS)}，避免只留半个字。",
                options = listOf("重新填写源范围（单位：秒）")
            )
        }
        return null
    }

    // ------------------------------------------------------------------
    // 保护版
    // ------------------------------------------------------------------

    private data class Seg(
        val clip: ClipEntity,
        val sourceStartMs: Long,
        val sourceEndMs: Long,
        val speed: Float,
        val role: KeepShortSegmentRole,
        val note: String,
        val mergedClipIds: List<Long> = emptyList()
    )

    private fun buildProtectedDraft(
        input: KeepShortPlannerInput,
        ordered: List<ClipEntity>,
        rq: ResolvedQuote,
        issues: MutableList<KeepShortIssue>,
        baselines: List<MeaningSourceRecord>,
        timelineFp: String,
        lockFp: String,
        redactionFp: String,
        quoteFp: String,
        now: Long
    ): KeepShortDraft? {
        val budget = input.target.budgetMs
        val qClip = rq.clip
        val qSpeed = clampSpeed(qClip.speed)
        val qEff = QuotePictureEngine.effectiveWindow(qClip)
        val mandatory = mutableListOf<Seg>()

        // 1) 原句优先占位：保留完整原句（原声 + 同步字幕）；锁定片段一并保留，重叠区间只计一次
        val qStart: Long
        val qEnd: Long
        if (qClip.userLocked && qClip.includeInEdit && qEff != null) {
            qStart = minOf(rq.range.startMs, qEff.startMs)
            qEnd = maxOf(rq.range.endMs, qEff.endMs)
        } else {
            qStart = rq.range.startMs
            qEnd = rq.range.endMs
        }
        val qNote = buildString {
            append("保护原句（源 ${fmt(rq.range.startMs)}–${fmt(rq.range.endMs)}，${fmtSpeed(qSpeed)}× → ${sec(playRange(rq.range.startMs, rq.range.endMs, qSpeed))} 秒）")
            if (rq.binding.isTimed && (rq.range.startMs != rq.binding.sourceStartMs || rq.range.endMs != rq.binding.sourceEndMs)) {
                append("；片段被拆后按同源相邻字幕合并为完整原句范围")
            }
            if (qClip.userLocked && (qStart != rq.range.startMs || qEnd != rq.range.endMs)) {
                append("；锁定片段一并保留（合并后 ${fmt(qStart)}–${fmt(qEnd)}，重叠只计一次）")
            } else if (qClip.userLocked) {
                append("；该片段已锁定，整段保留")
            }
            if (rq.lockedExpanded) append("；锁定片段原裁剪未覆盖完整原句，保护版扩展到完整原句范围")
        }
        mandatory += Seg(qClip, qStart, qEnd, qSpeed, KeepShortSegmentRole.QUOTE, qNote)

        ordered.filter { it.id != qClip.id && it.includeInEdit && it.userLocked }.forEach { c ->
            val eff = QuotePictureEngine.effectiveWindow(c) ?: return@forEach
            val speed = clampSpeed(c.speed)
            val hitIdx = mandatory.indexOfFirst {
                sameSource(it.clip, c) && overlaps(it.sourceStartMs, it.sourceEndMs, eff.startMs, eff.endMs)
            }
            if (hitIdx >= 0) {
                val hit = mandatory[hitIdx]
                mandatory[hitIdx] = hit.copy(
                    sourceStartMs = minOf(hit.sourceStartMs, eff.startMs),
                    sourceEndMs = maxOf(hit.sourceEndMs, eff.endMs),
                    note = hit.note + "；与锁定片段 #${c.id} 重叠区间合并，只计一次",
                    mergedClipIds = hit.mergedClipIds + c.id
                )
            } else {
                mandatory += Seg(
                    c, eff.startMs, eff.endMs, speed, KeepShortSegmentRole.LOCKED,
                    "保留用户锁定片段（源 ${fmt(eff.startMs)}–${fmt(eff.endMs)}，${fmtSpeed(speed)}× → ${sec(playRange(eff.startMs, eff.endMs, speed))} 秒）"
                )
            }
        }

        val protectedPlay = mandatory.sumOf { playOf(it) }
        if (protectedPlay > budget) {
            val shortfall = protectedPlay - budget
            val fits30 = input.target == KeepShortTarget.S15 && protectedPlay <= KeepShortTarget.S30.budgetMs
            val options = buildList {
                if (fits30) add("改用 30 秒档（保护内容 ${sec(protectedPlay)} 秒 ≤ 30 秒）")
                add("返回另选一句更短的原句")
                add("回到时间线手动解除部分片段锁定或缩短锁定范围后再生成（不会自动截句或解锁）")
            }
            issues += KeepShortIssue(
                KeepShortIssueCode.PROTECTED_OVER_BUDGET, KeepShortIssueSeverity.BLOCKING,
                "保护内容（原句 + 锁定片段）按变速后播放时长合并计 ${sec(protectedPlay)} 秒，超出 ${input.target.seconds} 秒预算 ${sec(shortfall)} 秒；不会自动截句或解锁。",
                options = options, clipId = qClip.id
            )
            return null
        }

        val reservedClipIds = mandatory.map { it.clip.id }.toSet() + mandatory.flatMap { it.mergedClipIds }.toSet()
        val fills = fillSegments(input, ordered, mandatory, reservedClipIds, budget - protectedPlay)

        val quoteSeg = mandatory.first()
        val rest = (mandatory.drop(1) + fills).sortedWith(
            compareBy({ it.clip.timelineOrder }, { it.clip.id }, { it.sourceStartMs })
        )
        val orderedSegs = listOf(quoteSeg) + rest
        val draft = finalizeDraft(
            kind = KeepShortDraftKind.PROTECTED,
            input = input,
            ordered = ordered,
            segs = orderedSegs,
            baselines = baselines,
            timelineFp = timelineFp,
            lockFp = lockFp,
            redactionFp = redactionFp,
            quoteFp = quoteFp,
            resolved = rq,
            now = now
        )
        // 保护版的换画面失效同时提升为全局原因 / 可行选择
        draft.droppedPictureReplacements.forEach { r ->
            issues += r.copy(message = "保护版：" + r.message)
        }
        return draft
    }

    // ------------------------------------------------------------------
    // 普通短版（不保护原句，只按原顺序在预算内选取；锁定片段同样必留）
    // ------------------------------------------------------------------

    private fun buildOrdinaryDraft(
        input: KeepShortPlannerInput,
        ordered: List<ClipEntity>,
        issues: MutableList<KeepShortIssue>,
        baselines: List<MeaningSourceRecord>,
        timelineFp: String,
        lockFp: String,
        redactionFp: String,
        quoteFp: String,
        resolved: ResolvedQuote?,
        now: Long
    ): KeepShortDraft? {
        if (ordered.none { it.includeInEdit }) {
            issues += KeepShortIssue(
                KeepShortIssueCode.NO_CLIPS, KeepShortIssueSeverity.WARNING,
                "当前时间线没有入剪片段：无法生成普通短版。"
            )
            return null
        }
        val budget = input.target.budgetMs
        val lockedSegs = mutableListOf<Seg>()
        ordered.filter { it.includeInEdit && it.userLocked }.forEach { c ->
            val eff = QuotePictureEngine.effectiveWindow(c) ?: return@forEach
            val speed = clampSpeed(c.speed)
            val hitIdx = lockedSegs.indexOfFirst {
                sameSource(it.clip, c) && overlaps(it.sourceStartMs, it.sourceEndMs, eff.startMs, eff.endMs)
            }
            if (hitIdx >= 0) {
                val hit = lockedSegs[hitIdx]
                lockedSegs[hitIdx] = hit.copy(
                    sourceStartMs = minOf(hit.sourceStartMs, eff.startMs),
                    sourceEndMs = maxOf(hit.sourceEndMs, eff.endMs),
                    note = hit.note + "；与锁定片段 #${c.id} 重叠区间合并，只计一次",
                    mergedClipIds = hit.mergedClipIds + c.id
                )
            } else {
                lockedSegs += Seg(
                    c, eff.startMs, eff.endMs, speed, KeepShortSegmentRole.LOCKED,
                    "保留用户锁定片段（源 ${fmt(eff.startMs)}–${fmt(eff.endMs)}，${fmtSpeed(speed)}× → ${sec(playRange(eff.startMs, eff.endMs, speed))} 秒）"
                )
            }
        }
        val lockedPlay = lockedSegs.sumOf { playOf(it) }
        if (lockedPlay > budget) {
            val fits30 = input.target == KeepShortTarget.S15 && lockedPlay <= KeepShortTarget.S30.budgetMs
            issues += KeepShortIssue(
                KeepShortIssueCode.ORDINARY_OVER_BUDGET, KeepShortIssueSeverity.WARNING,
                "普通短版：锁定片段按变速后播放时长合计 ${sec(lockedPlay)} 秒，超出 ${input.target.seconds} 秒预算 ${sec(lockedPlay - budget)} 秒；不会自动解锁或截断锁定片段。",
                options = buildList {
                    if (fits30) add("改用 30 秒档")
                    add("回到时间线手动调整锁定片段后再生成")
                }
            )
            return null
        }
        val lockedIds = lockedSegs.map { it.clip.id }.toSet() + lockedSegs.flatMap { it.mergedClipIds }.toSet()
        val fills = fillSegments(input, ordered, lockedSegs, lockedIds, budget - lockedPlay)
        val orderedSegs = (lockedSegs + fills).sortedWith(
            compareBy({ it.clip.timelineOrder }, { it.clip.id }, { it.sourceStartMs })
        )
        if (orderedSegs.isEmpty()) return null
        return finalizeDraft(
            kind = KeepShortDraftKind.ORDINARY,
            input = input,
            ordered = ordered,
            segs = orderedSegs,
            baselines = baselines,
            timelineFp = timelineFp,
            lockFp = lockFp,
            redactionFp = redactionFp,
            quoteFp = quoteFp,
            resolved = resolved,
            now = now
        )
    }

    // ------------------------------------------------------------------
    // 其余镜头按原顺序补充（复用候选计划、不加速、放不下取前缀）
    // ------------------------------------------------------------------

    private fun fillSegments(
        input: KeepShortPlannerInput,
        ordered: List<ClipEntity>,
        reserved: List<Seg>,
        reservedClipIds: Set<Long>,
        remainingStart: Long
    ): List<Seg> {
        val fills = mutableListOf<Seg>()
        var remaining = remainingStart
        if (remaining < MIN_PLAY_MS) return fills
        for (c in ordered) {
            if (remaining < MIN_PLAY_MS) break
            if (!c.includeInEdit || c.id in reservedClipIds) continue
            val eff = QuotePictureEngine.effectiveWindow(c) ?: continue
            val blocked = reserved.filter { sameSource(it.clip, c) }
                .map { it.sourceStartMs to it.sourceEndMs }
            val available = subtractRanges(eff.startMs, eff.endMs, blocked)
            if (available.isEmpty()) continue
            val speed = clampSpeed(c.speed)
            val plan = firstCandidatePlan(input.candidatePlans, c.id, available)
            val chosen = plan?.second ?: available.first()
            val usedPlan = plan != null
            val wholePlay = playRange(chosen.first, chosen.second, speed)
            if (wholePlay in MIN_PLAY_MS..remaining) {
                fills += Seg(
                    c, chosen.first, chosen.second, speed,
                    if (usedPlan) KeepShortSegmentRole.REUSED_PLAN else KeepShortSegmentRole.FILL,
                    segNote(usedPlan, plan?.first, chosen, speed)
                )
                remaining -= wholePlay
            } else {
                val fit = fitPrefix(chosen.first, chosen.second, speed, remaining)
                if (fit != null) {
                    fills += Seg(
                        c, chosen.first, fit.first, speed,
                        if (usedPlan) KeepShortSegmentRole.REUSED_PLAN else KeepShortSegmentRole.FILL,
                        segNote(usedPlan, plan?.first, chosen.first to fit.first, speed) + "；预算内取前缀，保持 ${fmtSpeed(speed)}× 不加速"
                    )
                    remaining -= fit.second
                }
            }
        }
        return fills
    }

    private fun firstCandidatePlan(
        plans: List<KeepShortCandidatePlan>,
        clipId: Long,
        available: List<Pair<Long, Long>>
    ): Pair<String, Pair<Long, Long>>? {
        for (p in plans) {
            if (p.clipId != clipId) continue
            val s = p.sourceStartMs.coerceAtLeast(0L)
            val e = p.sourceEndMs.coerceAtLeast(s)
            if (e - s < MIN_SPAN_MS) continue
            for (a in available) {
                val is0 = maxOf(a.first, s)
                val ie0 = minOf(a.second, e)
                if (ie0 - is0 >= MIN_SPAN_MS) return p.sourceLabel to (is0 to ie0)
            }
        }
        return null
    }

    private fun segNote(usedPlan: Boolean, planLabel: String?, chosen: Pair<Long, Long>, speed: Float): String {
        val head = if (usedPlan && !planLabel.isNullOrBlank()) "复用已有候选计划「$planLabel」" else "按原顺序补充"
        return "$head（源 ${fmt(chosen.first)}–${fmt(chosen.second)}，${fmtSpeed(speed)}× → ${sec(playRange(chosen.first, chosen.second, speed))} 秒）"
    }

    /** 在剩余预算内取前缀（保持原速，不改 speed）。 */
    private fun fitPrefix(start: Long, end: Long, speed: Float, remaining: Long): Pair<Long, Long>? {
        if (remaining < MIN_PLAY_MS) return null
        val availSpan = end - start
        if (availSpan < MIN_SPAN_MS) return null
        val maxSpan = ((remaining.toDouble() * speed).toLong() + 2L).coerceAtMost(availSpan)
        if (maxSpan < MIN_SPAN_MS) return null
        var segEnd = start + maxSpan
        var play = playRange(start, segEnd, speed)
        while (play > remaining && segEnd - start > MIN_SPAN_MS) {
            segEnd -= 1L
            play = playRange(start, segEnd, speed)
        }
        if (play > remaining || play < MIN_PLAY_MS) return null
        return segEnd to play
    }

    // ------------------------------------------------------------------
    // 草稿收尾：片段副本、字幕、变化、复核项、原意规则、换画面
    // ------------------------------------------------------------------

    private fun finalizeDraft(
        kind: KeepShortDraftKind,
        input: KeepShortPlannerInput,
        ordered: List<ClipEntity>,
        segs: List<Seg>,
        baselines: List<MeaningSourceRecord>,
        timelineFp: String,
        lockFp: String,
        redactionFp: String,
        quoteFp: String,
        resolved: ResolvedQuote?,
        now: Long
    ): KeepShortDraft {
        val includedIds = segs.map { it.clip.id }.toSet()
        val draftClips = mutableListOf<ClipEntity>()
        segs.forEachIndexed { idx, seg ->
            draftClips += seg.clip.copy(
                includeInEdit = true,
                trimStartMs = seg.sourceStartMs,
                trimEndMs = seg.sourceEndMs,
                timelineOrder = idx,
                selectionReason = selectionReasonFor(kind, seg)
            )
        }
        val excluded = ordered.filter { it.id !in includedIds }
        excluded.forEachIndexed { i, c ->
            draftClips += c.copy(includeInEdit = false, timelineOrder = segs.size + i)
        }
        val draftCues = input.cues
        val totalPlay = segs.sumOf { playOf(it) }
        val publicSegs = segs.mapIndexed { idx, s ->
            KeepShortSegment(
                clipId = s.clip.id,
                sourceKey = QuotePictureEngine.sourceKeyOf(s.clip),
                sourceStartMs = s.sourceStartMs,
                sourceEndMs = s.sourceEndMs,
                speed = s.speed,
                playMs = playOf(s),
                role = s.role,
                note = s.note,
                mergedClipIds = s.mergedClipIds
            )
        }

        // 原句是否完整保留（原声 + 同步字幕）
        val quotePreserved: Boolean
        val quotePreservedNote: String
        val range = resolved?.range
        if (resolved == null || range == null) {
            quotePreserved = false
            quotePreservedNote = "原句绑定尚未通过确认，无法核对本版是否保留原句。"
        } else {
            val check = checkQuotePreserved(resolved.binding, range, segs, draftCues)
            quotePreserved = check.first
            quotePreservedNote = if (kind == KeepShortDraftKind.ORDINARY && check.first) {
                "普通版也完整保留了这句原话（原声 + 同步字幕）"
            } else check.second
        }

        // 换画面映射：按草稿裁剪重新解析；失效项给具体原因与可行选择，不带入补充片声音
        val (validPictures, droppedPictures) = resolvePicturesForDraft(input, draftClips)
        val draftIssues = mutableListOf<KeepShortIssue>()
        draftIssues += droppedPictures.map { r ->
            r.copy(message = "${kind.label}：" + r.message)
        }

        // 原意规则检查（沿用剪后检查规则；旧人工确认绑定旧指纹，不会迁移到草稿）
        val rawMeaning = evaluateDraftMeaning(input, draftClips, draftCues, validPictures, baselines, now)
        val quoteTextClean = resolved?.let { MeaningText.clean(it.binding.textZh.ifBlank { it.binding.textEn }) }.orEmpty()
        // 所选那一处原句的规则提示：同一片段且源区间与保护范围重叠（片段级记录按同片段）
        fun isSelectedOccurrence(f: com.cuelens.app.meaning.MeaningFinding): Boolean {
            if (resolved == null) return false
            if (f.clipId != resolved.clip.id) return false
            val fs = f.sourceStartMs
            val fe = f.sourceEndMs
            return if (fs != null && fe != null) overlaps(fs, fe, resolved.range.startMs, resolved.range.endMs) else resolved.binding.isClipLevel
        }
        // 同一句重复出现且已按位置保护了所选那一处时，别处同文重复句被剪掉不算改意：
        // 仅当本版已完整保留所选原句时，过滤掉「非所选位置」的同文重复句提示（避免把保护版误报成丢了原句）。
        val filteredFindings = if (quotePreserved && resolved != null && quoteTextClean.isNotBlank()) {
            rawMeaning.findings.filterNot { f ->
                MeaningText.clean(f.originalText) == quoteTextClean && !isSelectedOccurrence(f)
            }
        } else rawMeaning.findings
        val meaning = if (filteredFindings.size == rawMeaning.findings.size) rawMeaning else rawMeaning.copy(findings = filteredFindings)
        // 只把「所选那一处原句」上的规则提示当作这句的检查结论
        val quoteFindings = if (resolved != null && quoteTextClean.isNotBlank()) {
            meaning.findings.filter { f ->
                isSelectedOccurrence(f) && MeaningText.clean(f.originalText).let { ot ->
                    ot == quoteTextClean || ot.contains(quoteTextClean) || quoteTextClean.contains(ot)
                }
            }
        } else emptyList()
        val quoteMeaningNote = when {
            resolved == null -> "原句绑定未确认，未做这句的原意规则核对。"
            quoteFindings.isNotEmpty() -> "原意规则检查提示：${quoteFindings.first().headline}"
            quotePreserved -> "原意规则检查未发现这句的改意提示（沿用否定 / 转折 / 范围 / 数值 / 原声保留规则）。"
            else -> "本版未完整保留这句原话（${quotePreservedNote}）；原意规则检查未单独命中该句文本变化。"
        }

        // 变化清单
        val changes = mutableListOf<String>()
        changes += if (kind == KeepShortDraftKind.PROTECTED) {
            "顺序：保护原句前置，其余镜头（含锁定片段）按原时间线顺序排列"
        } else {
            "顺序：按原时间线顺序选取（锁定片段必留）"
        }
        segs.forEachIndexed { idx, s ->
            changes += "${idx + 1}. [${s.role.label}] 片段 #${s.clip.id} · ${s.note}"
        }
        if (excluded.isNotEmpty()) {
            changes += "未纳入本版：${excluded.size} 段（${excluded.joinToString("、") { "#${it.id}" }}）"
        }
        if (totalPlay < input.target.budgetMs) {
            changes += "可用素材不足：预计 ${sec(totalPlay)} 秒 < 目标 ${input.target.seconds} 秒（不会为凑时长强行加速）"
        }
        if (kind == KeepShortDraftKind.PROTECTED) {
            changes += "预算口径：按变速后的播放时长计；同一源片重叠区间合并只计一次；未改动任何片段速度"
        }

        // 需复核的转折 / 否定 / 范围 / 数字 / 截断 / 原意规则提示
        val review = mutableListOf<KeepShortReviewItem>()
        if (resolved != null) {
            review += quoteReviewItems(resolved.binding, kind, quotePreserved)
        }
        review += transitionReviewItems(segs, ordered, draftCues, input.cues)
        review += meaningReviewItems(meaning)
        if (validPictures.isNotEmpty()) {
            review += KeepShortReviewItem(
                KeepShortReviewKind.PICTURE,
                "换画面 ${validPictures.size} 处保留",
                "换画面只覆盖主轨画面，主轨原声与同步字幕继续；补充片保持静音，不带入补充片声音。请核对新画面是否仍对应这句原话。",
                critical = true
            )
        }

        val meaningItems = meaning.sortedFindings().take(6).map { f ->
            KeepShortMeaningItem(
                riskLabel = f.risk.label,
                headline = f.headline,
                kinds = f.kinds.map { it.label },
                detail = f.explanation.lineSequence().firstOrNull()?.trim().orEmpty()
            )
        }
        val fingerprint = MeaningFingerprint.of(
            "keep-short-draft-v1",
            kind.name,
            input.projectId.toString(),
            input.target.name,
            timelineFp,
            lockFp,
            redactionFp,
            quoteFp,
            segs.joinToString(";") { "${it.clip.id}:${it.sourceStartMs}-${it.sourceEndMs}@${it.speed}:${it.role.name}" }
        )

        return KeepShortDraft(
            kind = kind,
            projectId = input.projectId,
            target = input.target,
            budgetMs = input.target.budgetMs,
            clips = draftClips,
            cues = draftCues,
            segments = publicSegs,
            totalPlayMs = totalPlay,
            quotePreserved = quotePreserved,
            quotePreservedNote = quotePreservedNote,
            quoteMeaningNote = quoteMeaningNote,
            changes = changes,
            reviewItems = review.distinctBy { "${it.kind.name}|${it.title}" },
            meaningHeadline = meaning.headline,
            meaningItems = meaningItems,
            issues = draftIssues,
            validPictureReplacements = validPictures,
            droppedPictureReplacements = droppedPictures,
            quoteBinding = input.quote,
            quoteRange = range,
            fingerprint = fingerprint,
            timelineFingerprint = timelineFp,
            lockFingerprint = lockFp,
            redactionFingerprint = redactionFp,
            quoteFingerprint = quoteFp
        )
    }

    private fun selectionReasonFor(kind: KeepShortDraftKind, seg: Seg): String = when (seg.role) {
        KeepShortSegmentRole.QUOTE -> "保留原话短版：保护原句（源 ${fmt(seg.sourceStartMs)}–${fmt(seg.sourceEndMs)}）"
        KeepShortSegmentRole.LOCKED -> "保留原话短版：保留用户锁定片段"
        KeepShortSegmentRole.REUSED_PLAN -> "保留原话短版：复用已有候选计划"
        KeepShortSegmentRole.FILL -> "保留原话短版：按原顺序补充"
    }.let { if (kind == KeepShortDraftKind.ORDINARY) it.replace("保留原话短版", "普通短版") else it }

    private fun checkQuotePreserved(
        binding: KeepShortQuoteBinding,
        range: SourceWindow,
        segs: List<Seg>,
        cues: List<SubtitleCueEntity>
    ): Pair<Boolean, String> {
        val seg = segs.firstOrNull {
            QuotePictureEngine.sourceKeyOf(it.clip) == binding.sourceKey &&
                it.sourceStartMs <= range.startMs && it.sourceEndMs >= range.endMs
        } ?: return false to "未完整包含这句原话（源 ${fmt(range.startMs)}–${fmt(range.endMs)} 被剪掉或被裁开）"
        if (seg.clip.volumeGain <= SILENT_GAIN) return false to "原声所在片段已静音"
        if (binding.isClipLevel) {
            // 片段级记录没有逐句字幕：播放器 / 导出按片段字幕稿（或口述场记）显示，保留即视为同步保留
            val clipText = MeaningText.clean(seg.clip.subtitleDraft).ifBlank { MeaningText.clean(seg.clip.voiceNote) }
            val want = MeaningText.clean(binding.textZh.ifBlank { binding.textSnapshot })
            return if (clipText.isNotBlank() && clipText == want) {
                true to "完整保留原句（原声 + 片段级字幕稿）"
            } else {
                false to "原声已包含，但片段级字幕稿与快照不一致"
            }
        }
        val textMatch = { c: SubtitleCueEntity ->
            val zh = MeaningText.clean(c.textZh)
            val en = MeaningText.clean(c.textEn)
            (binding.textZh.isNotBlank() && zh == MeaningText.clean(binding.textZh)) ||
                (binding.textZh.isBlank() && binding.textEn.isNotBlank() && en == MeaningText.clean(binding.textEn)) ||
                (binding.textZh.isNotBlank() && binding.textEn.isNotBlank() && zh == MeaningText.clean(binding.textZh) && en == MeaningText.clean(binding.textEn))
        }
        val cue = cues.filter { it.clipId == seg.clip.id }.firstOrNull { c ->
            textMatch(c) && c.startMs <= range.startMs && c.endMs >= range.endMs
        } ?: cues.filter { it.clipId == seg.clip.id }.firstOrNull { c ->
            textMatch(c) && overlaps(c.startMs, c.endMs, range.startMs, range.endMs)
        }
        return if (cue != null) {
            true to "完整保留原句（原声 + 同步字幕）"
        } else {
            false to "原声已包含，但同步字幕文本与快照不一致（字幕被改写或删除）"
        }
    }

    private fun quoteReviewItems(
        binding: KeepShortQuoteBinding,
        kind: KeepShortDraftKind,
        preserved: Boolean
    ): List<KeepShortReviewItem> {
        val text = MeaningText.clean(
            binding.textSnapshot.ifBlank { binding.textZh.ifBlank { binding.textEn } }
        )
        if (text.isBlank()) return emptyList()
        val analysis = MeaningTextAnalyzer.analyze(text)
        val out = mutableListOf<KeepShortReviewItem>()
        val keepPrefix = when {
            kind == KeepShortDraftKind.PROTECTED -> "保护版已完整保留原句"
            preserved -> "普通版也完整保留了原句"
            else -> "普通版未完整保留原句"
        }
        analysis.units.forEach { u ->
            val kindOf = when (u.kind) {
                MeaningUnitKind.CONTRAST, MeaningUnitKind.CONCESSION -> KeepShortReviewKind.CONTRAST
                MeaningUnitKind.NEGATION -> KeepShortReviewKind.NEGATION
                MeaningUnitKind.SCOPE_RESTRICT, MeaningUnitKind.SCOPE_UNIVERSAL -> KeepShortReviewKind.SCOPE
                MeaningUnitKind.QUANTITY -> KeepShortReviewKind.NUMBER
                else -> null
            } ?: return@forEach
            val why = when (kindOf) {
                KeepShortReviewKind.CONTRAST -> "转折「${u.surface}」前后都要在成片里，不能只留前半句。"
                KeepShortReviewKind.NEGATION -> "否定「${u.surface}」不能丢，否则可能把意思说反。"
                KeepShortReviewKind.SCOPE -> "范围限定「${u.surface}」不能扩大成「全店 / 所有」。"
                KeepShortReviewKind.NUMBER -> "数字 / 单位「${u.surface}」不能改值或去掉单位。"
                else -> ""
            }
            val detail = if (kind == KeepShortDraftKind.ORDINARY && !preserved) {
                "普通版未完整保留原句；原句含$why"
            } else {
                "$keepPrefix；$why"
            }
            out += KeepShortReviewItem(
                kind = kindOf,
                title = "${kindOf.label}「${u.surface}」",
                detail = detail,
                critical = true,
                unitSurface = u.surface,
                unitStart = u.start,
                unitEnd = u.end
            )
        }
        // 补充：指示 / 限定范围（如主例「我坐的这桌」）不在原意检查词表内时，由 S03 复核项显式标出，
        // 提醒不能把「这桌」扩大成「全店 / 所有」；这属于 S03 的规则复核项，不冒充原意检查命中。
        val existingScope = analysis.units
            .filter { it.kind == MeaningUnitKind.SCOPE_RESTRICT || it.kind == MeaningUnitKind.SCOPE_UNIVERSAL }
            .map { it.surface }
        val scopeRegex = Regex("(?:这|那)(?:一)?[桌家间排边里个杯份位层栋条座台张本只碗盘]")
        scopeRegex.findAll(text).forEach { m ->
            val surface = m.value
            if (existingScope.none { it == surface || it.contains(surface) || surface.contains(it) } &&
                out.none { it.kind == KeepShortReviewKind.SCOPE && it.unitSurface == surface }
            ) {
                val why = "范围限定「$surface」不能扩大成「全店 / 所有」。"
                val detail = if (kind == KeepShortDraftKind.ORDINARY && !preserved) {
                    "普通版未完整保留原句；原句含$why"
                } else {
                    "$keepPrefix；$why"
                }
                out += KeepShortReviewItem(
                    kind = KeepShortReviewKind.SCOPE,
                    title = "范围「$surface」",
                    detail = detail,
                    critical = true,
                    unitSurface = surface,
                    unitStart = m.range.first,
                    unitEnd = m.range.last + 1
                )
            }
        }
        return out.distinctBy { "${it.kind.name}|${it.unitSurface}" }
    }

    private fun transitionReviewItems(
        segs: List<Seg>,
        ordered: List<ClipEntity>,
        draftCues: List<SubtitleCueEntity>,
        originalCues: List<SubtitleCueEntity>
    ): List<KeepShortReviewItem> {
        val out = mutableListOf<KeepShortReviewItem>()
        segs.forEachIndexed { idx, s ->
            if (s.role == KeepShortSegmentRole.QUOTE) return@forEachIndexed
            val eff = QuotePictureEngine.effectiveWindow(s.clip) ?: return@forEachIndexed
            if (s.sourceEndMs >= eff.endMs) return@forEachIndexed
            val cut = s.sourceEndMs
            val hit = draftCues.filter { it.clipId == s.clip.id }.firstOrNull { c ->
                c.startMs < cut && c.endMs > cut && MeaningText.clean(c.textZh).isNotBlank()
            } ?: return@forEachIndexed
            out += KeepShortReviewItem(
                kind = KeepShortReviewKind.TRANSITION,
                title = "第 ${idx + 1} 段在字幕句中截断",
                detail = "片段 #${s.clip.id} 在源 ${fmt(cut)} 处截断；原句「${MeaningText.clean(hit.textZh).take(16)}」可能只保留前半句，请听一遍确认是否改变意思。",
                critical = true
            )
        }
        return out
    }

    private fun meaningReviewItems(report: com.cuelens.app.meaning.MeaningCheckReport): List<KeepShortReviewItem> =
        report.sortedFindings().take(5).map { f ->
            val kind = when {
                f.kinds.any { it == MeaningIssueKind.CONTRAST_CUT || it == MeaningIssueKind.CONTRAST_DROPPED || it == MeaningIssueKind.CONTRAST_ADDED } -> KeepShortReviewKind.CONTRAST
                f.kinds.any { it == MeaningIssueKind.NEGATION_DROPPED || it == MeaningIssueKind.NEGATION_ADDED } -> KeepShortReviewKind.NEGATION
                f.kinds.any {
                    it == MeaningIssueKind.SCOPE_EXPANDED || it == MeaningIssueKind.SCOPE_NARROWED ||
                        it == MeaningIssueKind.SCOPE_RESTRICT_DROPPED || it == MeaningIssueKind.OBSERVATION_TO_EXISTENCE
                } -> KeepShortReviewKind.SCOPE
                f.kinds.any { it == MeaningIssueKind.NUMBER_CHANGED || it == MeaningIssueKind.UNIT_CHANGED } -> KeepShortReviewKind.NUMBER
                else -> KeepShortReviewKind.MEANING
            }
            KeepShortReviewItem(
                kind = kind,
                title = "${f.risk.label} · ${f.headline}",
                detail = f.explanation.lineSequence().firstOrNull()?.trim().orEmpty(),
                critical = f.risk == MeaningRisk.HIGH || f.risk == MeaningRisk.MEDIUM
            )
        }

    // ------------------------------------------------------------------
    // 换画面映射
    // ------------------------------------------------------------------

    private fun resolvePicturesForDraft(
        input: KeepShortPlannerInput,
        draftClips: List<ClipEntity>
    ): Pair<List<ResolvedPictureReplacement>, List<KeepShortIssue>> {
        if (input.pictureReplacements.isEmpty()) return emptyList<ResolvedPictureReplacement>() to emptyList()
        val resolved = PictureReplacementEngine.resolveAll(
            projectId = input.projectId,
            clips = draftClips,
            associations = input.pictureReplacements,
            fileExists = input.fileExists,
            sensitiveRedactionEnabled = input.sensitiveRedactionEnabled
        )
        val valid = resolved.filter { it.status == ReplacementStatus.VALID && it.redactionVerified }
        val invalid = resolved.filterNot { it.status == ReplacementStatus.VALID && it.redactionVerified }
        val dropped = invalid.map { r ->
            val reason = r.issues.joinToString("；") { it.message }.ifBlank {
                if (!r.redactionVerified) "补充画面脱敏未核验：请先核验补充片脱敏框。" else "换画面映射已失效。"
            }
            KeepShortIssue(
                code = KeepShortIssueCode.PICTURE_REPLACEMENT_INVALID,
                severity = KeepShortIssueSeverity.WARNING,
                message = "换画面映射失效（关联 ${r.associationId}）：$reason",
                options = listOf(
                    "本版不使用该换画面，保留主轨原画面与原声",
                    "回到时间线调整该片段保留范围后再生成",
                    "在「只换画面」里重选目标时段或移除该关联"
                ),
                clipId = r.association.mainClipId,
                associationId = r.associationId
            )
        }
        return valid to dropped
    }

    // ------------------------------------------------------------------
    // 原意规则检查（草稿内存输入，不落库、不改写、不迁移旧确认）
    // ------------------------------------------------------------------

    private fun ensureBaselines(input: KeepShortPlannerInput): List<MeaningSourceRecord> {
        val stored = input.storedSources.filter { it.projectId == input.projectId }.toMutableList()
        val cuesByClip = input.cues.groupBy { it.clipId }
        input.clips.sortedWith(compareBy({ it.timelineOrder }, { it.id })).forEach { clip ->
            val cues = cuesByClip[clip.id].orEmpty()
                .filter { MeaningText.clean(it.textZh).isNotBlank() || MeaningText.clean(it.textEn).isNotBlank() }
                .sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.id }))
            if (cues.isNotEmpty()) {
                cues.forEach { cue ->
                    val covered = stored.any {
                        it.clipId == clip.id && it.sourceStartMs != null && it.sourceEndMs != null &&
                            overlaps(it.sourceStartMs, it.sourceEndMs, cue.startMs, cue.endMs)
                    }
                    if (!covered) {
                        val key = uniqueKey(stored.map { it.utteranceKey }.toMutableSet(), "cue:${clip.id}:${cue.startMs}-${cue.endMs}")
                        stored += MeaningSourceRecord(
                            projectId = input.projectId,
                            utteranceKey = key,
                            clipId = clip.id,
                            kind = MeaningSourceKind.TIMED_CUE,
                            sourceStartMs = cue.startMs,
                            sourceEndMs = cue.endMs,
                            rawText = MeaningText.clean(cue.textZh),
                            origin = MeaningOrigin.SUBTITLE_CUE,
                            confidence = TranscriptionConfidence.HIGH,
                            note = "S03 草稿对照基线（由当前时间线字幕合成，未写入工程）",
                            createdAtMs = input.nowMs,
                            updatedAtMs = input.nowMs
                        )
                    }
                }
            } else {
                val raw = MeaningText.clean(clip.voiceNote).ifBlank { MeaningText.clean(clip.subtitleDraft) }
                if (raw.isNotBlank() && stored.none { it.clipId == clip.id && it.kind == MeaningSourceKind.CLIP_LEVEL }) {
                    val key = uniqueKey(stored.map { it.utteranceKey }.toMutableSet(), "clip:${clip.id}")
                    stored += MeaningSourceRecord(
                        projectId = input.projectId,
                        utteranceKey = key,
                        clipId = clip.id,
                        kind = MeaningSourceKind.CLIP_LEVEL,
                        rawText = raw,
                        origin = MeaningOrigin.SUBTITLE_CUE,
                        confidence = TranscriptionConfidence.HIGH,
                        note = "S03 草稿对照基线（片段级，未写入工程）",
                        createdAtMs = input.nowMs,
                        updatedAtMs = input.nowMs
                    )
                }
            }
        }
        return stored
    }

    private fun uniqueKey(seen: MutableSet<String>, base: String): String {
        var key = base
        var n = 2
        while (key in seen) {
            key = "$base#$n"
            n++
        }
        seen += key
        return key
    }

    private fun evaluateDraftMeaning(
        input: KeepShortPlannerInput,
        draftClips: List<ClipEntity>,
        draftCues: List<SubtitleCueEntity>,
        pictures: List<ResolvedPictureReplacement>,
        baselines: List<MeaningSourceRecord>,
        now: Long
    ): com.cuelens.app.meaning.MeaningCheckReport {
        val clipInputs = draftClips.map { c ->
            MeaningClipInput(
                clipId = c.id,
                timelineOrder = c.timelineOrder,
                filePath = c.filePath,
                durationMs = c.durationMs,
                trimStartMs = c.trimStartMs,
                trimEndMs = c.trimEndMs,
                speed = c.speed,
                includeInEdit = c.includeInEdit,
                voiceNote = c.voiceNote,
                subtitleDraft = c.subtitleDraft,
                asrEngineLabel = ""
            )
        }
        val cueInputs = draftCues.map { q ->
            MeaningCueInput(cueId = q.id, clipId = q.clipId, startMs = q.startMs, endMs = q.endMs, textZh = q.textZh)
        }
        val pictureInputs = pictures.map { r ->
            val supp = r.supplementClip
            val label = supp?.let { c ->
                MeaningText.clean(c.subtitleDraft).ifBlank { MeaningText.clean(c.voiceNote) }
                    .ifBlank { c.filePath.substringAfterLast('/').substringAfterLast('\\') }
            }.orEmpty()
            MeaningPictureInput(
                associationId = r.associationId,
                mainClipId = r.mainClipId,
                supplementClipId = r.supplementClipId,
                targetStartMs = r.targetStartMs,
                targetEndMs = r.targetEndMs,
                valid = true,
                supplementLabel = label.take(16)
            )
        }
        val meaningInput = MeaningInput(
            projectId = input.projectId,
            projectTitle = input.projectTitle,
            clips = clipInputs,
            cues = cueInputs,
            pictureChanges = pictureInputs,
            storedSources = baselines,
            decisions = input.decisions,
            facts = input.facts,
            nowMs = now
        )
        return MeaningCheckEngine.evaluate(meaningInput)
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------

    private fun clampSpeed(speed: Float): Float = speed.coerceIn(MIN_SPEED, MAX_SPEED)

    private fun playRange(startMs: Long, endMs: Long, speed: Float): Long =
        QuotePictureEngine.playDurationMs(startMs, endMs, clampSpeed(speed))

    private fun playOf(seg: Seg): Long = playRange(seg.sourceStartMs, seg.sourceEndMs, seg.speed)

    private fun sameSource(a: ClipEntity, b: ClipEntity): Boolean =
        a.filePath.trim().isNotBlank() && a.filePath.trim() == b.filePath.trim()

    private fun overlaps(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Boolean =
        aStart < bEnd && bStart < aEnd

    /** 从 [start, end) 中扣除 [blocked]（[s, e) 列表），只保留 >= 0.5 秒的剩余段。 */
    private fun subtractRanges(start: Long, end: Long, blocked: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        if (end <= start) return emptyList()
        val sorted = blocked.filter { it.second > start && it.first < end }.sortedBy { it.first }
        val out = mutableListOf<Pair<Long, Long>>()
        var cursor = start
        for ((bs0, be0) in sorted) {
            val bs = bs0.coerceAtLeast(start)
            val be = be0.coerceAtMost(end)
            if (bs > cursor) out += cursor to bs
            if (be > cursor) cursor = be
        }
        if (cursor < end) out += cursor to end
        return out.filter { it.second - it.first >= MIN_SPAN_MS }
    }

    private fun ensureMinSpan(startMs: Long, endMs: Long, durMs: Long): SourceWindow {
        var s = startMs.coerceIn(0L, (durMs - 1L).coerceAtLeast(0L))
        var e = endMs.coerceIn(s, durMs)
        if (e - s < MIN_SPAN_MS) {
            e = minOf(durMs, s + MIN_SPAN_MS)
            if (e - s < MIN_SPAN_MS) s = maxOf(0L, e - MIN_SPAN_MS)
        }
        return SourceWindow(s, e)
    }

    private fun normalizeText(raw: String): String = MeaningText.clean(raw).replace(Regex("\\s+"), "")

    private fun fmt(ms: Long): String = QuotePictureEngine.formatSourceMs(ms.coerceAtLeast(0L))

    private fun sec(ms: Long): String = String.format(Locale.US, "%.1f", ms.coerceAtLeast(0L) / 1000f)

    private fun fmtSpeed(speed: Float): String {
        val s = String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')
        return if (s.isBlank()) "1" else s
    }

    private fun fmtGain(gain: Float): String = String.format(Locale.US, "%.2f", gain)

    /** 供 ViewModel / 仓库保存说明共用：版本名（≤20 字）。 */
    fun versionName(kind: KeepShortDraftKind, target: KeepShortTarget): String = when (kind) {
        KeepShortDraftKind.PROTECTED -> "保留原话 · ${target.seconds}秒"
        KeepShortDraftKind.ORDINARY -> "普通短版 · ${target.seconds}秒"
    }

    /** 版本依据摘要（如实写明是端侧确定性规则，不是模型推理；不写入临时保护选择）。 */
    fun basisSummary(draft: KeepShortDraft): String = buildString {
        appendLine(BASIS_PREFIX)
        appendLine("版本：${versionName(draft.kind, draft.target)}（${draft.kind.label}）")
        appendLine("目标：${draft.target.seconds} 秒；预计时长：${sec(draft.totalPlayMs)} 秒；预算口径：按变速后播放时长，重叠区间只计一次")
        val b = draft.quoteBinding
        val range = draft.quoteRange
        appendLine("原句快照：「${b.textSnapshot}」")
        appendLine(
            "绑定：片段 #${b.clipId} · 字幕 ${b.cueId?.let { "#$it" } ?: "片段级"} · 源片 ${b.sourceKey.ifBlank { "-" }} · " +
                (range?.let { "源 ${fmt(it.startMs)}–${fmt(it.endMs)}" } ?: "范围未确认") +
                (if (b.occurrenceLabel.isNotBlank()) " · ${b.occurrenceLabel}" else "")
        )
        appendLine("原句保留：${if (draft.quotePreserved) "是（原声 + 同步字幕）" else "否（${draft.quotePreservedNote}）"}")
        appendLine("变化：")
        draft.changes.forEach { appendLine("· $it") }
        if (draft.reviewItems.isNotEmpty()) {
            appendLine("需复核：")
            draft.reviewItems.take(8).forEach { appendLine("· [${it.kind.label}] ${it.title}") }
        }
        appendLine("原意规则检查（沿用剪后规则，旧人工确认不迁移）：${draft.meaningHeadline}")
        if (draft.droppedPictureReplacements.isNotEmpty()) {
            appendLine("换画面失效（本版不使用，保留原画面与原声）：")
            draft.droppedPictureReplacements.forEach { appendLine("· ${it.message}") }
        }
        appendLine("说明：端侧确定性规则规划，非模型推理；原稿未改动；临时保护选择（手动范围 / 听原声确认）仅本次会话有效，未写入工程。")
    }.trim()
}
