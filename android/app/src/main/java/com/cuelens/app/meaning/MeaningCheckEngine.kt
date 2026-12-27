package com.cuelens.app.meaning

import java.util.Locale

/**
 * 任务卡 08 · 「剪完后检查是否改变了本意」只读编排引擎（纯 Kotlin，无 Android 依赖，可 JVM 单测）。
 *
 * 输入全部来自当前工程真实字段（片段裁剪 / 入剪 / 变速 / 口述场记 / 字幕稿 / 逐句字幕 / 换画面映射 / 既有事实）
 * 与 [MeaningStore] 中保存的原句记录和人工确认；输出 [MeaningCheckReport]。
 *
 * 引擎**不写任何存储、不改任何时间线、不触发导出**：
 * - 缺失基线的原句快照通过 [MeaningCheckReport.newSourceRecords] 交给调用方持久化；
 * - 恢复计划只是建议（[MeaningRestoreSpec]），必须由界面预览、用户确认后才由 ViewModel 执行，且可撤销；
 * - 人工确认（保留当前剪法 / 授权改写 / 已核对新画面）只在「本次原句 + 本次剪辑版本指纹」一致时生效。
 */
internal object MeaningCheckEngine {

    /** 单句 / 分组比较单元（内部结构）。 */
    private data class SourceUtterance(
        val key: String,
        val clipId: Long,
        val kind: MeaningSourceKind,
        val startMs: Long?,
        val endMs: Long?,
        val referenceText: String,
        val rawTranscript: String,
        val referenceLabel: String,
        val confidence: TranscriptionConfidence,
        val hasWordTimestamps: Boolean,
        val fromStore: Boolean
    ) {
        val isUserConfirmedLike: Boolean get() = referenceLabel == "用户确认原句" || referenceLabel == "用户修正转写"
    }

    private data class EvalItem(
        val sources: List<SourceUtterance>,
        val clipId: Long,
        val clip: MeaningClipInput?,
        val sourceKind: MeaningSourceKind,
        val startMs: Long?,
        val endMs: Long?,
        val referenceText: String,
        val rawTranscript: String,
        val referenceLabel: String,
        val editedText: String,
        val matchedCueIds: List<Long>,
        val singleCueMapping: Boolean,
        val cueMissing: Boolean,
        val clipMissing: Boolean,
        val sourceRangeValid: Boolean,
        val utteranceKey: String
    )

    private data class EvalResult(
        val finding: MeaningFinding?,
        val priceDelegated: Int
    )

    private data class ClipTimeline(
        val globalStartMs: Long,
        val playMs: Long,
        val speed: Float,
        val effStartMs: Long,
        val effEndMs: Long
    )

    private val CAVEATS_BASE: List<String> = listOf(
        "原意检查只做确定性规则提示，不判断客观真伪；复杂反讽、方言、词表外改写可能漏报。",
        "提示不会自动改写成片；恢复原片段必须由你预览并确认，且可撤销一次。",
        "新画面与原话是否对应只提示核对，不自动判断，也不自动恢复画面。",
        "人工跳过 / 授权改写只对本次原句与当前剪辑版本生效，改动相关内容后会重新检查。",
        "无逐字 / 逐句时间戳时按片段级判断原声是否保留，不提供按句自动恢复；片段级字幕稿可恢复。"
    )

    fun evaluate(input: MeaningInput): MeaningCheckReport {
        val now = input.nowMs
        val projectId = input.projectId
        val clips = input.clips.associateBy { it.clipId }
        val cuesByClip = input.cues
            .filter { it.textZh.isNotBlank() && clips.containsKey(it.clipId) }
            .groupBy { it.clipId }
        val storedByClip = input.storedSources
            .filter { it.projectId == projectId }
            .groupBy { it.clipId }

        // 成片时间线窗口（与 VersionCompareLogic.clipPlayDurationMs 同口径）
        val timelines = mutableMapOf<Long, ClipTimeline>()
        var cursor = 0L
        input.clips.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.clipId }))
            .forEach { clip ->
                val play = playDurationMs(clip)
                timelines[clip.clipId] = ClipTimeline(cursor, play, clampSpeed(clip.speed), clip.effectiveStartMs, clip.effectiveEndMs)
                cursor += play
            }

        val items = mutableListOf<EvalItem>()
        val newRecords = LinkedHashMap<String, MeaningSourceRecord>()
        val allSourcesByClip = mutableMapOf<Long, List<SourceUtterance>>()

        // 1) 原片段已不存在（源片段被删除）：仍按保存过的原句提示
        input.storedSources.filter { it.projectId == projectId && !clips.containsKey(it.clipId) }.forEach { rec ->
            val src = toUtterance(rec)
            items += EvalItem(
                sources = listOf(src), clipId = rec.clipId, clip = null, sourceKind = src.kind,
                startMs = src.startMs, endMs = src.endMs, referenceText = src.referenceText,
                rawTranscript = src.rawTranscript, referenceLabel = src.referenceLabel,
                editedText = "", matchedCueIds = emptyList(), singleCueMapping = false,
                cueMissing = true, clipMissing = true, sourceRangeValid = isRangeValid(src.startMs, src.endMs, 0L),
                utteranceKey = src.key
            )
        }

        // 2) 逐片段建立原句单元
        input.clips.sortedWith(compareBy({ it.timelineOrder }, { it.clipId })).forEach { clip ->
            val cues = cuesByClip[clip.clipId].orEmpty()
                .sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.cueId }))
            val stored = storedByClip[clip.clipId].orEmpty()
            val confOverride = input.transcriptionConfidenceByClip[clip.clipId]

            val sources = mutableListOf<SourceUtterance>()
            val storedUtterances = stored.map { toUtterance(it) }
            val hasStoredTimed = storedUtterances.any { it.kind == MeaningSourceKind.TIMED_CUE }

            if (storedUtterances.isNotEmpty()) {
                sources += storedUtterances
                if (hasStoredTimed) {
                    // 已有逐句原句基线：仅为「没有任何原句覆盖的新字幕句」补基线，不覆盖已有原句
                    val seen = storedUtterances.map { it.key }.toMutableSet()
                    cues.forEach { cue ->
                        val overlapsStored = storedUtterances.any { s ->
                            s.startMs != null && s.endMs != null &&
                                overlap(cue.startMs, cue.endMs, s.startMs, s.endMs)
                        }
                        if (!overlapsStored) {
                            val key = uniqueKey("cue:${clip.clipId}:${cue.startMs}-${cue.endMs}", seen)
                            seen += key
                            val rec = baselineRecord(
                                input = input, clip = clip, key = key, kind = MeaningSourceKind.TIMED_CUE,
                                startMs = cue.startMs, endMs = cue.endMs, rawText = MeaningText.clean(cue.textZh),
                                origin = if (clip.asrEngineLabel.isNotBlank()) MeaningOrigin.AUTO_ASR else MeaningOrigin.SUBTITLE_CUE,
                                confidence = confidenceFor(clip, cue.textZh, confOverride), now = now, note = ""
                            )
                            newRecords[key] = rec
                            sources += toUtterance(rec)
                        }
                    }
                }
            } else if (cues.isNotEmpty()) {
                val seen = mutableSetOf<String>()
                cues.forEach { cue ->
                    val key = uniqueKey("cue:${clip.clipId}:${cue.startMs}-${cue.endMs}", seen)
                    seen += key
                    val rec = baselineRecord(
                        input = input, clip = clip, key = key, kind = MeaningSourceKind.TIMED_CUE,
                        startMs = cue.startMs, endMs = cue.endMs, rawText = MeaningText.clean(cue.textZh),
                        origin = if (clip.asrEngineLabel.isNotBlank()) MeaningOrigin.AUTO_ASR else MeaningOrigin.SUBTITLE_CUE,
                        confidence = confidenceFor(clip, cue.textZh, confOverride), now = now, note = ""
                    )
                    newRecords[key] = rec
                    sources += toUtterance(rec)
                }
            } else {
                val voice = MeaningText.clean(clip.voiceNote)
                val draft = MeaningText.clean(clip.subtitleDraft)
                if (voice.isNotBlank() || draft.isNotBlank()) {
                    val raw = voice.ifBlank { draft }
                    val origin = when {
                        voice.isBlank() -> MeaningOrigin.SUBTITLE_CUE
                        clip.asrEngineLabel.isNotBlank() -> MeaningOrigin.AUTO_ASR
                        else -> MeaningOrigin.USER_DICTATION
                    }
                    val key = uniqueKey("clip:${clip.clipId}", mutableSetOf())
                    val rec = baselineRecord(
                        input = input, clip = clip, key = key, kind = MeaningSourceKind.CLIP_LEVEL,
                        startMs = null, endMs = null, rawText = raw, origin = origin,
                        confidence = confidenceFor(clip, raw, confOverride), now = now,
                        note = "无逐句字幕时间戳：按片段级口述 / 字幕稿建立原句基线"
                    )
                    newRecords[key] = rec
                    sources += toUtterance(rec)
                }
            }

            allSourcesByClip[clip.clipId] = sources
            val timedSources = sources.filter { it.kind == MeaningSourceKind.TIMED_CUE && it.startMs != null && it.endMs != null }
            val clipLevelSources = sources.filter { it.kind == MeaningSourceKind.CLIP_LEVEL }

            // 3) 逐句原句 × 当前字幕句：按时间重叠建连通分量（跨句合并 / 拆分都按整组比较）
            val cueValid = cues.filter { it.endMs > it.startMs && it.startMs >= 0L }
            val ns = timedSources.size
            val nc = cueValid.size
            val parent = IntArray(ns + nc) { it }
            fun find(x: Int): Int {
                var r = x
                while (parent[r] != r) r = parent[r]
                var cur = x
                while (parent[cur] != r) {
                    val p = parent[cur]
                    parent[cur] = r
                    cur = p
                }
                return r
            }
            fun union(a: Int, b: Int) {
                val ra = find(a)
                val rb = find(b)
                if (ra != rb) parent[rb] = ra
            }
            for (si in 0 until ns) {
                val s = timedSources[si]
                val ss = s.startMs ?: continue
                val se = s.endMs ?: continue
                for (ci in 0 until nc) {
                    val c = cueValid[ci]
                    if (overlap(c.startMs, c.endMs, ss, se)) union(si, ns + ci)
                }
            }
            val components = LinkedHashMap<Int, MutableList<Int>>()
            for (i in 0 until ns + nc) {
                components.getOrPut(find(i)) { mutableListOf() }.add(i)
            }
            val uncoveredTimed = mutableListOf<SourceUtterance>()
            components.values.forEach { comp ->
                val sIdx = comp.filter { it < ns }.sortedBy { timedSources[it].startMs ?: 0L }
                val cIdx = comp.filter { it >= ns }.map { it - ns }.sortedBy { cueValid[it].startMs }
                val compSources = sIdx.map { timedSources[it] }
                val compCues = cIdx.map { cueValid[it] }
                if (compSources.isEmpty()) {
                    // 当前新出现、没有原句可比较的字幕句：只记基线，不产生提示
                    compCues.forEach { cue ->
                        val key = uniqueKey("cue:${clip.clipId}:${cue.startMs}-${cue.endMs}", newRecords.keys.toMutableSet())
                        if (newRecords.containsKey(key)) return@forEach
                        val rec = baselineRecord(
                            input = input, clip = clip, key = key, kind = MeaningSourceKind.TIMED_CUE,
                            startMs = cue.startMs, endMs = cue.endMs, rawText = MeaningText.clean(cue.textZh),
                            origin = if (clip.asrEngineLabel.isNotBlank()) MeaningOrigin.AUTO_ASR else MeaningOrigin.SUBTITLE_CUE,
                            confidence = confidenceFor(clip, cue.textZh, confOverride), now = now, note = ""
                        )
                        newRecords[key] = rec
                        allSourcesByClip[clip.clipId] = allSourcesByClip[clip.clipId].orEmpty() + toUtterance(rec)
                    }
                    return@forEach
                }
                if (compCues.isEmpty()) {
                    uncoveredTimed += compSources
                    return@forEach
                }
                val refJoined = compSources.joinToString("，") { it.referenceText }
                val rawJoined = compSources.joinToString("，") { it.rawTranscript }
                val editedJoined = compCues.joinToString("，") { MeaningText.clean(it.textZh) }
                val start = compSources.minOf { it.startMs ?: 0L }
                val end = compSources.maxOf { it.endMs ?: 0L }
                val single = compSources.size == 1 && compCues.size == 1
                val key = compSources.joinToString("+") { it.key }
                items += EvalItem(
                    sources = compSources, clipId = clip.clipId, clip = clip,
                    sourceKind = if (single && compSources.first().kind == MeaningSourceKind.CLIP_LEVEL) MeaningSourceKind.CLIP_LEVEL else if (single) compSources.first().kind else MeaningSourceKind.GROUP,
                    startMs = start, endMs = end,
                    referenceText = if (single) compSources.first().referenceText else refJoined,
                    rawTranscript = if (single) compSources.first().rawTranscript else rawJoined,
                    referenceLabel = if (single) compSources.first().referenceLabel else "合并原句（跨句 / 多句）",
                    editedText = if (single) MeaningText.clean(compCues.first().textZh) else editedJoined,
                    matchedCueIds = compCues.map { it.cueId },
                    singleCueMapping = single,
                    cueMissing = false, clipMissing = false,
                    sourceRangeValid = compSources.all { isRangeValid(it.startMs, it.endMs, clip.durationMs) },
                    utteranceKey = key
                )
            }

            // 4) 无当前字幕句覆盖的原句：口述被剪掉（由 speech 判断）或字幕被删除
            if (uncoveredTimed.isNotEmpty()) {
                if (cues.isEmpty()) {
                    val joinedKey = uncoveredTimed.joinToString("+") { it.key }
                    val single = uncoveredTimed.size == 1
                    items += EvalItem(
                        sources = uncoveredTimed, clipId = clip.clipId, clip = clip,
                        sourceKind = if (single) uncoveredTimed.first().kind else MeaningSourceKind.GROUP,
                        startMs = uncoveredTimed.minOf { it.startMs ?: 0L }, endMs = uncoveredTimed.maxOf { it.endMs ?: 0L },
                        referenceText = if (single) uncoveredTimed.first().referenceText else uncoveredTimed.joinToString("，") { it.referenceText },
                        rawTranscript = if (single) uncoveredTimed.first().rawTranscript else uncoveredTimed.joinToString("，") { it.rawTranscript },
                        referenceLabel = if (single) uncoveredTimed.first().referenceLabel else "合并原句（跨句 / 多句）",
                        editedText = "", matchedCueIds = emptyList(), singleCueMapping = false, cueMissing = true,
                        clipMissing = false,
                        sourceRangeValid = uncoveredTimed.all { isRangeValid(it.startMs, it.endMs, clip.durationMs) },
                        utteranceKey = joinedKey
                    )
                } else {
                    uncoveredTimed.forEach { src ->
                        items += EvalItem(
                            sources = listOf(src), clipId = clip.clipId, clip = clip, sourceKind = src.kind,
                            startMs = src.startMs, endMs = src.endMs, referenceText = src.referenceText,
                            rawTranscript = src.rawTranscript, referenceLabel = src.referenceLabel,
                            editedText = "", matchedCueIds = emptyList(), singleCueMapping = false, cueMissing = true,
                            clipMissing = false,
                            sourceRangeValid = isRangeValid(src.startMs, src.endMs, clip.durationMs),
                            utteranceKey = src.key
                        )
                    }
                }
            }

            // 5) 片段级原句（无逐句时间戳）
            if (clipLevelSources.isNotEmpty()) {
                val voice = MeaningText.clean(clip.voiceNote)
                val draft = MeaningText.clean(clip.subtitleDraft)
                val currentText = if (cues.isNotEmpty()) {
                    cues.joinToString("，") { MeaningText.clean(it.textZh) }
                } else {
                    draft.ifBlank { voice }
                }
                val single = clipLevelSources.size == 1
                val refJoined = if (single) clipLevelSources.first().referenceText else clipLevelSources.joinToString("，") { it.referenceText }
                items += EvalItem(
                    sources = clipLevelSources, clipId = clip.clipId, clip = clip,
                    sourceKind = if (single) MeaningSourceKind.CLIP_LEVEL else MeaningSourceKind.GROUP,
                    startMs = null, endMs = null,
                    referenceText = refJoined,
                    rawTranscript = if (single) clipLevelSources.first().rawTranscript else clipLevelSources.joinToString("，") { it.rawTranscript },
                    referenceLabel = if (single) clipLevelSources.first().referenceLabel else "合并原句（片段级）",
                    editedText = currentText,
                    matchedCueIds = cues.map { it.cueId }, singleCueMapping = false,
                    cueMissing = false, clipMissing = false, sourceRangeValid = true,
                    utteranceKey = clipLevelSources.joinToString("+") { it.key }
                )
            }
        }

        // 6) 逐项评估
        val activeFindings = mutableListOf<MeaningFinding>()
        val skippedFindings = mutableListOf<MeaningFinding>()
        val appliedDecisionIds = mutableSetOf<String>()
        var delegatedPrice = 0
        var lowConfidenceSourceCount = 0

        items.forEach { item ->
            item.sources.forEach { if (it.confidence == TranscriptionConfidence.LOW) lowConfidenceSourceCount += 1 }
            val outcome = evaluateItem(input, item, timelines, allSourcesByClip, appliedDecisionIds)
            delegatedPrice += outcome.priceDelegated
            val finding = outcome.finding ?: return@forEach
            if (finding.skipped) skippedFindings += finding else activeFindings += finding
        }

        val sortedActive = activeFindings.sortedWith(
            compareBy<MeaningFinding> { it.risk.rank }
                .thenBy { it.clipOrderIndex }
                .thenBy { it.sourceStartMs ?: Long.MAX_VALUE }
                .thenBy { it.findingId }
        )
        val sortedSkipped = skippedFindings.sortedWith(
            compareBy<MeaningFinding> { it.risk.rank }
                .thenBy { it.clipOrderIndex }
                .thenBy { it.sourceStartMs ?: Long.MAX_VALUE }
                .thenBy { it.findingId }
        )

        val all = sortedActive + sortedSkipped
        // 过期确认：原句或剪辑内容已变化，导致旧确认不再匹配，而该句当前仍有提示（含同句新的确认）
        val staleDecisions = input.decisions.count { d ->
            d.projectId == projectId && d.decisionId !in appliedDecisionIds &&
                all.any { it.utteranceKey == d.utteranceKey }
        }

        val caveats = CAVEATS_BASE.toMutableList()
        if (delegatedPrice > 0) {
            val hasPriceFact = input.facts.any { f ->
                f.category.equals("PRICE", ignoreCase = true) || f.label.contains("价") ||
                    f.valueText.contains("元") || f.valueText.contains("块") || f.valueText.contains("¥") || f.valueText.contains("￥")
            }
            caveats += if (hasPriceFact) {
                "检测到 $delegatedPrice 处价格数值变化：已交由既有「事实核对」处理，本检查不重复提示。"
            } else {
                "检测到 $delegatedPrice 处价格数值变化：已交由既有「事实核对」处理，本检查不重复提示；当前工程暂无价格事实行，建议到事实核对补充后再发布。"
            }
        }
        if (lowConfidenceSourceCount > 0) {
            caveats += "有 $lowConfidenceSourceCount 句原句的转写可信度低：请先听原声核对或修正 / 确认原句，未确认前不提供自动恢复。"
        }

        return MeaningCheckReport(
            projectId = projectId,
            projectTitle = input.projectTitle,
            generatedAtMs = now,
            evaluatedUtteranceCount = items.size,
            findings = sortedActive,
            skippedFindings = sortedSkipped,
            newSourceRecords = newRecords.values.toList(),
            staleDecisionCount = staleDecisions,
            delegatedPriceChanges = delegatedPrice,
            lowConfidenceSourceCount = lowConfidenceSourceCount,
            caveats = caveats
        )
    }

    // ---------------------------------------------------------------------
    // 单项评估
    // ---------------------------------------------------------------------

    private fun evaluateItem(
        input: MeaningInput,
        item: EvalItem,
        timelines: Map<Long, ClipTimeline>,
        allSourcesByClip: Map<Long, List<SourceUtterance>>,
        appliedDecisionIds: MutableSet<String>
    ): EvalResult {
        val projectId = input.projectId
        val clip = item.clip
        val confidence = item.sources.minByOrNull { it.confidence.score }?.confidence ?: TranscriptionConfidence.MEDIUM
        val lowConf = confidence == TranscriptionConfidence.LOW
        val refAnalysis = MeaningTextAnalyzer.analyze(item.referenceText)
        val hasStance = refAnalysis.units.any { it.isStanceMarker }

        // ---------------- 原声是否还在成片 ----------------
        val speech: SpeechPresence
        val speechNote: String
        if (item.clipMissing || clip == null) {
            speech = SpeechPresence.SOURCE_CLIP_MISSING
            speechNote = "原句所在片段已不在工程中（可能被删除），这句原声已不在成片里。"
        } else if (item.startMs == null || item.endMs == null) {
            val trimmed = clip.trimStartMs > 0L || (clip.trimEndMs > 0L && clip.trimEndMs < clip.durationMs)
            when {
                !clip.includeInEdit -> {
                    speech = SpeechPresence.CLIP_REMOVED
                    speechNote = "所在片段当前未入剪，这句原声不在成片里。"
                }
                trimmed -> {
                    speech = SpeechPresence.UNKNOWN_NO_TIMESTAMP
                    speechNote = "无逐句时间戳：无法确认裁剪后这句原声是否被剪到，仅按片段级文本比对，建议听原声核对。"
                }
                else -> {
                    speech = SpeechPresence.PRESENT
                    speechNote = "片段已入剪且未裁剪（无逐句时间戳，按片段级判断）。"
                }
            }
        } else if (!item.sourceRangeValid) {
            speech = SpeechPresence.UNKNOWN_NO_TIMESTAMP
            speechNote = "原句时间码无效（超出片段时长或起止倒挂）：无法确认原声是否被剪，也不提供按句自动恢复。"
        } else if (!clip.includeInEdit) {
            speech = SpeechPresence.CLIP_REMOVED
            speechNote = "所在片段当前未入剪，这句原声不在成片里。"
        } else {
            val effS = clip.effectiveStartMs
            val effE = clip.effectiveEndMs
            val s = item.startMs
            val e = item.endMs
            when {
                e <= effS || s >= effE -> {
                    speech = SpeechPresence.CUT_AWAY
                    speechNote = "原句位于原片 ${fmt(s)}–${fmt(e)}，当前片段只保留 ${fmt(effS)}–${fmt(effE)}：这句原声被剪掉了。"
                }
                s < effS || e > effE -> {
                    val overlapMs = (minOf(e, effE) - maxOf(s, effS)).coerceAtLeast(0L)
                    val pct = (overlapMs * 100 / (e - s).coerceAtLeast(1L)).toInt()
                    speech = SpeechPresence.PARTIALLY_CUT
                    speechNote = "原句位于原片 ${fmt(s)}–${fmt(e)}，当前片段保留 ${fmt(effS)}–${fmt(effE)}：约 $pct% 的原声仍在，句首 / 句尾可能有字被剪掉。"
                }
                else -> {
                    speech = SpeechPresence.PRESENT
                    speechNote = "原句时间码落在当前裁剪范围内，原声仍在成片中。"
                }
            }
        }

        // ---------------- 自动恢复 / 定位可靠性 ----------------
        // 可靠定位：单句原句 + 有效句级时间码 + 与当前至多一句字幕一一对应（或该字幕被删、可按原时间码补回）。
        // 跨句合并 / 一句拆成多句（singleCueMapping=false）时不可靠，不提供自动恢复。
        val timedReliable = item.startMs != null && item.endMs != null && item.sourceRangeValid &&
            item.sources.size == 1 && item.sources.first().kind == MeaningSourceKind.TIMED_CUE && !item.clipMissing &&
            (item.singleCueMapping || item.cueMissing)
        val clipLevelSingle = item.startMs == null && item.endMs == null && item.sources.size == 1 && item.sources.first().kind == MeaningSourceKind.CLIP_LEVEL
        val reliableLocation = !lowConf && timedReliable
        val locationNote = when {
            lowConf -> "转写可信度低：请先听原声核对或修正 / 确认原句；确认前不提供自动恢复。"
            timedReliable -> "按原句句级时间码定位（无逐字时间戳也可工作）。"
            clipLevelSingle -> "无逐句 / 逐字时间戳：只能定位到片段，不能按句定位原声；片段级字幕稿可恢复。"
            item.sourceKind == MeaningSourceKind.GROUP -> "跨句 / 多句合并：无法可靠定位到单句原声或字幕，不提供自动恢复；请到字幕编辑或时间线手动调整。"
            else -> "没有可靠的句级时间码，不提供按句自动恢复；请听原声核对后在字幕 / 时间线中手动调整。"
        }

        // ---------------- 规则比较 ----------------
        val kinds = LinkedHashSet<MeaningIssueKind>()
        val explanationParts = mutableListOf<String>()
        val origHighlights = mutableListOf<MeaningHighlight>()
        val editHighlights = mutableListOf<MeaningHighlight>()
        var risk: MeaningRisk? = null
        var headline = ""
        var priceDelegated = 0
        var editedForFinding = item.editedText
        var ruleExplanations: List<String> = emptyList()

        val speechCut = speech == SpeechPresence.CUT_AWAY || speech == SpeechPresence.CLIP_REMOVED || speech == SpeechPresence.SOURCE_CLIP_MISSING
        if (speechCut) {
            editedForFinding = ""
            kinds += MeaningIssueKind.SPEECH_CUT
            kinds += removedContentKinds(refAnalysis)
            risk = if (hasStance) MeaningRisk.HIGH else MeaningRisk.MEDIUM
            origHighlights += MeaningRuleEngine.stanceHighlightsForRemoved(item.referenceText)
            headline = when (speech) {
                SpeechPresence.CLIP_REMOVED -> "片段未入剪：这句原声不在成片里"
                SpeechPresence.SOURCE_CLIP_MISSING -> "原片段已不存在：这句原声不在成片里"
                else -> "原声被剪掉：这句原句不在成片里"
            }
            explanationParts += speechNote
            if (hasStance) {
                explanationParts += "被剪掉的原句带有否定 / 转折 / 范围限定 / 数值单位等关键限定（见高亮），剪掉后成片可能只剩单方面说法。"
            } else {
                explanationParts += "如果这句只是冗余口癖或可删的重复，可保留当前剪法；若含你的观点，请确认是否要保留。"
            }
        } else if (MeaningText.clean(item.referenceText).isBlank()) {
            // 原句为空（异常数据）：不产生提示
            return EvalResult(null, 0)
        } else if (MeaningText.clean(item.editedText).isBlank()) {
            // 成片字幕里没有这句原句（原声仍在成片中）
            kinds += MeaningIssueKind.SUBTITLE_REMOVED
            risk = if (hasStance) MeaningRisk.MEDIUM else MeaningRisk.LOW
            origHighlights += MeaningRuleEngine.stanceHighlightsForRemoved(item.referenceText, "原句")
            headline = "成片字幕里没有这句原句（原声仍在成片中）"
            explanationParts += "当前成片字幕里找不到这句原句或它的改写；如果只是关闭字幕 / 删掉字幕，可跳过；如果成片依赖字幕传达信息，请核对。"
            if (speech == SpeechPresence.PARTIALLY_CUT) {
                kinds += MeaningIssueKind.SPEECH_PARTIALLY_CUT
                explanationParts += speechNote
                risk = MeaningRisk.MEDIUM
            }
        } else {
            val rule = MeaningRuleEngine.compare(item.referenceText, item.editedText)
            priceDelegated = rule.priceDelegatedCount
            ruleExplanations = rule.explanations
            if (rule.hasFinding) {
                kinds += rule.kinds
                explanationParts += rule.explanations
                origHighlights += rule.highlightsOriginal
                editHighlights += rule.highlightsEdited
                risk = rule.risk
                headline = headlineFor(rule.kinds, item.referenceText, item.editedText)
            }
            if (speech == SpeechPresence.PARTIALLY_CUT) {
                kinds += MeaningIssueKind.SPEECH_PARTIALLY_CUT
                explanationParts += speechNote
                risk = when {
                    risk == null -> MeaningRisk.MEDIUM
                    risk == MeaningRisk.LOW -> MeaningRisk.MEDIUM
                    else -> risk
                }
                if (!rule.hasFinding) {
                    headline = "原声被部分剪掉：句首 / 句尾可能丢字"
                    origHighlights += MeaningRuleEngine.stanceHighlightsForRemoved(item.referenceText)
                }
            }
        }

        // ---------------- 画面变化（任务卡 07：只换画面、保留原声） ----------------
        val pictures = if (clip == null) emptyList() else input.pictureChanges.filter { pic ->
            pic.valid && pic.mainClipId == clip.clipId && pic.targetEndMs > pic.targetStartMs &&
                if (item.startMs != null && item.endMs != null) {
                    pic.targetStartMs < item.endMs && pic.targetEndMs > item.startMs
                } else {
                    true
                }
        }
        val pictureHint: MeaningPictureHint? = if (pictures.isEmpty()) null else {
            val first = pictures.first()
            MeaningPictureHint(
                associationId = first.associationId,
                supplementClipId = first.supplementClipId,
                targetStartMs = first.targetStartMs,
                targetEndMs = first.targetEndMs,
                label = buildString {
                    append("原片 ${fmt(first.targetStartMs)}–${fmt(first.targetEndMs)} 的画面换成了补充素材")
                    if (first.supplementLabel.isNotBlank()) append("「${first.supplementLabel.take(16)}」")
                    if (pictures.size > 1) append("（另有 ${pictures.size - 1} 处换画面）")
                }
            )
        }

        if (risk == null) {
            // 没有文本 / 剪掉类风险：只在换画面时给一条「仅提示核对」；价格变化计数仍返回
            if (pictureHint == null) return EvalResult(null, priceDelegated)
            val pictureOnlyBase = MeaningFinding(
                findingId = "",
                projectId = projectId,
                utteranceKey = item.utteranceKey,
                clipId = item.clipId,
                clipOrderIndex = clip?.timelineOrder ?: 0,
                sourceKind = item.sourceKind,
                sourceStartMs = item.startMs,
                sourceEndMs = item.endMs,
                originalText = item.referenceText,
                originalLabel = item.referenceLabel,
                rawTranscript = item.rawTranscript,
                editedText = item.editedText.ifBlank { item.referenceText },
                risk = MeaningRisk.INFO,
                kinds = listOf(MeaningIssueKind.PICTURE_CHANGED),
                headline = "画面换成了补充素材：请核对新画面是否仍对应这句原话",
                explanation = "${pictureHint.label}。原句原声仍在成片中，本检查只提示你核对新画面与这句话是否对应，不判断对错，也不自动恢复画面。",
                speech = speech,
                speechNote = speechNote,
                lowConfidence = lowConf,
                lowConfidenceNote = if (lowConf) "转写可信度低：请先听原声确认原句。" else "",
                reliableLocation = reliableLocation,
                locationNote = locationNote,
                timelineGlobalStartMs = timelineStart(clip, item, timelines),
                timelineGlobalEndMs = timelineEnd(clip, item, timelines),
                audioContext = buildAudioContext(clip, item, allSourcesByClip[item.clipId].orEmpty()),
                pictureHint = pictureHint,
                restore = null,
                editFingerprint = fingerprint(input, item, clip, item.editedText.ifBlank { item.referenceText }, speech, pictures)
            )
            val pictureOnly = pictureOnlyBase.copy(findingId = findingId(pictureOnlyBase))
            return applyDecisions(input, pictureOnly, appliedDecisionIds, priceDelegated)
        }
        val resolvedRisk: MeaningRisk = risk

        // ---------------- 组装 finding ----------------
        val sortedKinds = LinkedHashSet(kinds)
        if (pictureHint != null) sortedKinds += MeaningIssueKind.PICTURE_CHANGED
        val finalKinds = sortKinds(sortedKinds)
        val fingerprint = fingerprint(input, item, clip, editedForFinding, speech, pictures)
        val hasTextRisk = finalKinds.any { it != MeaningIssueKind.PICTURE_CHANGED }

        val restoreAndReliability = buildRestore(
            item = item, clip = clip, speech = speech, speechCut = speechCut, timedReliable = timedReliable,
            clipLevelSingle = clipLevelSingle, lowConf = lowConf, hasTextRisk = hasTextRisk
        )

        val explanation = buildString {
            if (lowConf) append("【转写可信度低】请先听原声确认或修正原句，再判断是否属于改意。\n")
            append(explanationParts.filter { it.isNotBlank() }.joinToString("\n"))
            if (pictureHint != null) {
                if (isNotEmpty()) append("\n")
                append("另：${pictureHint.label}。新画面与原话是否对应只提示核对，不自动判断，也不自动恢复画面。")
            }
        }.trim()

        var finding = MeaningFinding(
            findingId = "",
            projectId = projectId,
            utteranceKey = item.utteranceKey,
            clipId = item.clipId,
            clipOrderIndex = clip?.timelineOrder ?: 0,
            sourceKind = item.sourceKind,
            sourceStartMs = item.startMs,
            sourceEndMs = item.endMs,
            originalText = item.referenceText,
            originalLabel = item.referenceLabel,
            rawTranscript = item.rawTranscript,
            editedText = editedForFinding,
            risk = resolvedRisk,
            kinds = finalKinds,
            headline = headline,
            explanation = explanation,
            highlightsOriginal = origHighlights.distinctBy { it.side to (it.start to it.end) }.sortedBy { it.start },
            highlightsEdited = editHighlights.distinctBy { it.side to (it.start to it.end) }.sortedBy { it.start },
            speech = speech,
            speechNote = speechNote,
            lowConfidence = lowConf,
            lowConfidenceNote = if (lowConf) "转写可信度低：先听原声；确认 / 修正原句前不提供自动恢复。" else "",
            reliableLocation = reliableLocation,
            locationNote = locationNote + restoreAndReliability.reliabilityNote,
            timelineGlobalStartMs = timelineStart(clip, item, timelines),
            timelineGlobalEndMs = timelineEnd(clip, item, timelines),
            audioContext = buildAudioContext(clip, item, allSourcesByClip[item.clipId].orEmpty()),
            pictureHint = pictureHint,
            restore = restoreAndReliability.spec,
            editFingerprint = fingerprint
        )

        // 低可信：即使给出了恢复计划也禁止自动恢复，需先确认原句
        if (lowConf && finding.restore != null) {
            finding = finding.copy(restore = finding.restore?.copy(reliable = false, reliabilityNote = "转写可信度低，确认原句前不提供自动恢复"))
        }

        finding = finding.copy(findingId = findingId(finding))
        return applyDecisions(input, finding, appliedDecisionIds, priceDelegated)
    }

    // ---------------------------------------------------------------------
    // 人工确认（绑定本次原句 + 剪辑版本指纹）
    // ---------------------------------------------------------------------

    private fun applyDecisions(
        input: MeaningInput,
        finding: MeaningFinding,
        appliedDecisionIds: MutableSet<String>,
        priceDelegated: Int
    ): EvalResult {
        var current = finding
        var skipped = false
        var decisionKind: MeaningDecisionKind? = null
        val matching = input.decisions.filter { d ->
            d.projectId == finding.projectId && d.utteranceKey == finding.utteranceKey &&
                d.boundSourceText == finding.originalText && d.boundEditFingerprint == finding.editFingerprint
        }.sortedBy { it.createdAtMs }
        for (d in matching) {
            when (d.kind) {
                MeaningDecisionKind.KEEP_CURRENT, MeaningDecisionKind.AUTHORIZED_REWRITE -> {
                    skipped = true
                    decisionKind = d.kind
                    appliedDecisionIds += d.decisionId
                }
                MeaningDecisionKind.ACKNOWLEDGED_PICTURE -> {
                    val onlyPicture = current.kinds.all { it == MeaningIssueKind.PICTURE_CHANGED }
                    appliedDecisionIds += d.decisionId
                    if (onlyPicture) {
                        skipped = true
                        decisionKind = d.kind
                    } else {
                        // 只是确认了画面，文本风险仍保留
                        current = current.copy(
                            kinds = current.kinds.filter { it != MeaningIssueKind.PICTURE_CHANGED },
                            pictureHint = null
                        )
                        val picLine = current.explanation.lines().filterNot { it.contains("新画面与原话是否对应只提示核对") }
                        current = current.copy(explanation = picLine.joinToString("\n").trim())
                    }
                }
            }
        }
        if (current.kinds.isEmpty()) {
            // 文本风险被确认后没有剩余内容：只在原本有画面提示时可能走到这里，直接返回空
            return EvalResult(null, priceDelegated)
        }
        current = if (skipped) current.copy(skipped = true, decisionKind = decisionKind) else current
        return EvalResult(current, priceDelegated)
    }

    // ---------------------------------------------------------------------
    // 恢复计划（仅可靠定位）
    // ---------------------------------------------------------------------

    private data class RestoreResult(val spec: MeaningRestoreSpec?, val reliabilityNote: String)

    private fun buildRestore(
        item: EvalItem,
        clip: MeaningClipInput?,
        speech: SpeechPresence,
        speechCut: Boolean,
        timedReliable: Boolean,
        clipLevelSingle: Boolean,
        lowConf: Boolean,
        hasTextRisk: Boolean
    ): RestoreResult {
        if (clip == null) {
            return RestoreResult(null, " 原片段已不存在，无法自动恢复；可从工程包 / 备份找回或重新拍摄。")
        }
        val autoAllowed = !lowConf && (timedReliable || clipLevelSingle)
        if (!autoAllowed) {
            return RestoreResult(null, if (lowConf) "" else " 当前定位不够可靠，不提供自动恢复。")
        }
        // 1) 片段未入剪 → 重新加入成片
        if (speechCut && !clip.includeInEdit) {
            return RestoreResult(
                MeaningRestoreSpec(
                    action = MeaningRestoreAction.REINCLUDE_CLIP,
                    clipId = clip.clipId,
                    restoreText = item.referenceText,
                    previewNote = "恢复预览：将把片段 #${clip.timelineOrder + 1} 重新加入成片，恢复原声与字幕（成片时长会增加）；确认后仍可撤销一次。",
                    reliable = true,
                    reliabilityNote = "片段仍在工程中，可可靠恢复入剪状态"
                ),
                ""
            )
        }
        // 2) 原声被剪掉 / 部分剪掉 → 恢复裁剪范围
        if (speechCut || speech == SpeechPresence.PARTIALLY_CUT) {
            if (!timedReliable) {
                return RestoreResult(null, " 没有可靠的句级时间码，不提供裁剪自动恢复；请手动调整片段入出点或听原声核对。")
            }
            val start = item.startMs ?: return RestoreResult(null, "")
            val end = item.endMs ?: return RestoreResult(null, "")
            val dur = if (clip.durationMs > 0L) clip.durationMs else (end + MeaningSemantics.TRIM_RESTORE_PADDING_MS)
            val newStart = minOf(clip.effectiveStartMs, (start - MeaningSemantics.TRIM_RESTORE_PADDING_MS).coerceAtLeast(0L))
            val newEnd = maxOf(clip.effectiveEndMs, (end + MeaningSemantics.TRIM_RESTORE_PADDING_MS).coerceAtMost(dur)).coerceAtMost(dur)
            if (newEnd <= newStart) return RestoreResult(null, "")
            val oldStart = clip.effectiveStartMs
            val oldEnd = clip.effectiveEndMs
            if (newStart == oldStart && newEnd == oldEnd) {
                return RestoreResult(null, " 当前裁剪范围已覆盖原句，无需恢复裁剪。")
            }
            return RestoreResult(
                MeaningRestoreSpec(
                    action = MeaningRestoreAction.RESTORE_TRIM,
                    clipId = clip.clipId,
                    cueStartMs = start,
                    cueEndMs = end,
                    newTrimStartMs = newStart,
                    newTrimEndMs = newEnd,
                    restoreText = item.referenceText,
                    previewNote = "恢复预览：将把片段 #${clip.timelineOrder + 1} 的保留区间从原片 ${fmt(oldStart)}–${fmt(oldEnd)} 调整为 ${fmt(newStart)}–${fmt(newEnd)}（含原句前后约 0.3 秒留白），修复后成片时长会增加；确认后仍可撤销一次。",
                    reliable = true,
                    reliabilityNote = "按原句句级时间码可可靠恢复裁剪范围"
                ),
                ""
            )
        }
        if (!hasTextRisk) return RestoreResult(null, "")

        // 3) 逐句映射：恢复被改写的字幕句文本
        if (item.singleCueMapping && item.matchedCueIds.size == 1 && timedReliable) {
            val cueId = item.matchedCueIds.first()
            return RestoreResult(
                MeaningRestoreSpec(
                    action = MeaningRestoreAction.RESTORE_CUE_TEXT,
                    clipId = clip.clipId,
                    cueId = cueId,
                    cueStartMs = item.startMs,
                    cueEndMs = item.endMs,
                    restoreText = item.referenceText,
                    previewNote = "恢复预览：将把字幕句「${item.editedText.take(24)}」恢复为原句「${item.referenceText.take(28)}」（原片 ${fmt(item.startMs ?: 0L)}–${fmt(item.endMs ?: 0L)}）；确认后仍可撤销一次。",
                    reliable = true,
                    reliabilityNote = "按原句对应字幕句可可靠恢复字幕文字"
                ),
                ""
            )
        }
        // 4) 原句字幕已被删除 / 原声仍在：重新插入原句字幕
        if (item.cueMissing && timedReliable) {
            return RestoreResult(
                MeaningRestoreSpec(
                    action = MeaningRestoreAction.REINSERT_CUE,
                    clipId = clip.clipId,
                    cueStartMs = item.startMs,
                    cueEndMs = item.endMs,
                    restoreText = item.referenceText,
                    previewNote = "恢复预览：将按原句时间码在原片 ${fmt(item.startMs ?: 0L)}–${fmt(item.endMs ?: 0L)} 重新插入字幕「${item.referenceText.take(28)}」；确认后仍可撤销一次。",
                    reliable = true,
                    reliabilityNote = "原句时间码有效，可可靠重新插入原句字幕"
                ),
                ""
            )
        }
        // 5) 片段级字幕稿（无逐句时间戳）
        if (clipLevelSingle) {
            return RestoreResult(
                MeaningRestoreSpec(
                    action = MeaningRestoreAction.RESTORE_CLIP_SUBTITLE,
                    clipId = clip.clipId,
                    restoreText = item.referenceText,
                    previewNote = "恢复预览：将把片段 #${clip.timelineOrder + 1} 的字幕稿恢复为原句「${item.referenceText.take(28)}」（无逐句时间戳，按片段级字幕稿定位）；确认后仍可撤销一次。",
                    reliable = true,
                    reliabilityNote = "片段级字幕稿唯一定位，可可靠恢复文字"
                ),
                ""
            )
        }
        return RestoreResult(null, "")
    }

    // ---------------------------------------------------------------------
    // 展示与定位辅助
    // ---------------------------------------------------------------------

    private fun removedContentKinds(analysis: MeaningTextAnalysis): List<MeaningIssueKind> {
        val out = LinkedHashSet<MeaningIssueKind>()
        val units = analysis.units
        if (units.any { it.kind == MeaningUnitKind.CONTRAST || it.kind == MeaningUnitKind.CONCESSION }) {
            out += MeaningIssueKind.CONTRAST_CUT
        }
        if (units.any { it.kind == MeaningUnitKind.NEGATION }) out += MeaningIssueKind.NEGATION_DROPPED
        if (units.any { it.kind == MeaningUnitKind.SCOPE_RESTRICT }) out += MeaningIssueKind.SCOPE_RESTRICT_DROPPED
        if (units.any { it.kind == MeaningUnitKind.SCOPE_UNIVERSAL }) out += MeaningIssueKind.SCOPE_NARROWED
        if (units.any { it.kind == MeaningUnitKind.QUANTITY && it.quantity?.isPrice != true }) {
            out += MeaningIssueKind.NUMBER_CHANGED
        }
        return out.toList()
    }

    private fun headlineFor(kinds: List<MeaningIssueKind>, original: String, edited: String): String {
        val o = original.take(22)
        val e = edited.take(22)
        return when {
            MeaningIssueKind.CONTRAST_CUT in kinds -> "成片只保留了转折前的内容：转折后的部分被剪掉"
            MeaningIssueKind.NEGATION_DROPPED in kinds -> "原句「$o」→成片「$e」：否定词被去掉，可能把态度说反"
            MeaningIssueKind.NEGATION_ADDED in kinds -> "原句「$o」→成片「$e」：新增否定词，可能把态度说反"
            MeaningIssueKind.SCOPE_EXPANDED in kinds ->
                if (MeaningTextAnalyzer.analyze(original).units.any { it.kind == MeaningUnitKind.SCOPE_RESTRICT }) {
                    "原句限定在一处 / 一部分，成片说成了「全店 / 所有」：范围被扩大"
                } else {
                    "成片新增「全店 / 所有 / 都」等全称说法：范围比原句更满"
                }
            MeaningIssueKind.SCOPE_NARROWED in kinds -> "原句是全称说法，成片范围被缩小或改成了局部"
            MeaningIssueKind.SCOPE_RESTRICT_DROPPED in kinds -> "原句的范围限定词被去掉：可能被理解成更大范围"
            MeaningIssueKind.OBSERVATION_TO_EXISTENCE in kinds -> "从「没看到」变成「没有」：个人观察被说成客观不存在"
            MeaningIssueKind.NUMBER_CHANGED in kinds -> "数值 / 单位变了：原句「$o」→成片「$e」"
            MeaningIssueKind.UNIT_CHANGED in kinds -> "单位变了：原句「$o」→成片「$e」"
            MeaningIssueKind.CONTRAST_DROPPED in kinds -> "原句有转折，成片去掉了转折词：两边关系可能被改弱"
            MeaningIssueKind.CONTRAST_ADDED in kinds -> "成片新增了原句没有的转折：多了一层原话没有的关系"
            MeaningIssueKind.SUBTITLE_REMOVED in kinds -> "成片字幕里没有这句原句（原声仍在）"
            MeaningIssueKind.TEXT_CHANGED in kinds -> "成片句与原句有字句出入（未命中否定 / 转折 / 范围 / 数值规则）"
            else -> "原句「$o」→成片「$e」：疑似改变了本意，请复核"
        }
    }

    private fun sortKinds(kinds: Collection<MeaningIssueKind>): List<MeaningIssueKind> {
        val order = listOf(
            MeaningIssueKind.SPEECH_CUT, MeaningIssueKind.SPEECH_PARTIALLY_CUT,
            MeaningIssueKind.CONTRAST_CUT, MeaningIssueKind.NEGATION_DROPPED, MeaningIssueKind.NEGATION_ADDED,
            MeaningIssueKind.SCOPE_EXPANDED, MeaningIssueKind.SCOPE_NARROWED, MeaningIssueKind.SCOPE_RESTRICT_DROPPED,
            MeaningIssueKind.OBSERVATION_TO_EXISTENCE, MeaningIssueKind.NUMBER_CHANGED, MeaningIssueKind.UNIT_CHANGED,
            MeaningIssueKind.CONTRAST_DROPPED, MeaningIssueKind.CONTRAST_ADDED,
            MeaningIssueKind.SUBTITLE_REMOVED, MeaningIssueKind.TEXT_CHANGED, MeaningIssueKind.PICTURE_CHANGED,
            MeaningIssueKind.LOW_CONFIDENCE_TRANSCRIPT
        )
        return kinds.distinct().sortedBy { k -> order.indexOf(k).let { if (it < 0) 999 else it } }
    }

    private fun findingId(f: MeaningFinding): String = MeaningFingerprint.of(
        "finding", f.projectId.toString(), f.utteranceKey, f.originalText, f.editedText,
        f.speech.name, f.kinds.joinToString(",") { it.name }, f.risk.name
    )

    private fun fingerprint(
        input: MeaningInput,
        item: EvalItem,
        clip: MeaningClipInput?,
        editedText: String,
        speech: SpeechPresence,
        pictures: List<MeaningPictureInput>
    ): String = MeaningFingerprint.of(
        "meaning-v1",
        input.projectId.toString(),
        item.utteranceKey,
        item.referenceText,
        editedText,
        speech.name,
        clip?.includeInEdit?.toString() ?: "missing",
        (clip?.effectiveStartMs ?: -1L).toString(),
        (clip?.effectiveEndMs ?: -1L).toString(),
        (clip?.speed ?: 1f).toString(),
        pictures.sortedBy { it.associationId }.joinToString(",") { "${it.associationId}:${it.targetStartMs}-${it.targetEndMs}:${it.supplementClipId}" },
        (item.startMs ?: -1L).toString(),
        (item.endMs ?: -1L).toString()
    )

    private fun timelineStart(clip: MeaningClipInput?, item: EvalItem, timelines: Map<Long, ClipTimeline>): Long? {
        if (clip == null) return null
        val tl = timelines[clip.clipId] ?: return null
        if (item.startMs == null) return tl.globalStartMs
        return tl.globalStartMs + filmOffset(tl, item.startMs)
    }

    private fun timelineEnd(clip: MeaningClipInput?, item: EvalItem, timelines: Map<Long, ClipTimeline>): Long? {
        if (clip == null) return null
        val tl = timelines[clip.clipId] ?: return null
        if (item.endMs == null) return tl.globalStartMs + tl.playMs
        return (tl.globalStartMs + filmOffset(tl, item.endMs)).coerceAtLeast(timelineStart(clip, item, timelines) ?: tl.globalStartMs)
    }

    private fun filmOffset(tl: ClipTimeline, sourceMs: Long): Long {
        val clamped = sourceMs.coerceIn(tl.effStartMs, maxOf(tl.effStartMs, tl.effEndMs))
        return ((clamped - tl.effStartMs).coerceAtLeast(0L) / tl.speed).toLong().coerceAtMost(tl.playMs)
    }

    private fun buildAudioContext(
        clip: MeaningClipInput?,
        item: EvalItem,
        clipSources: List<SourceUtterance>
    ): MeaningAudioContext? {
        if (clip == null) return null
        val dur = clip.durationMs.coerceAtLeast(0L)
        if (item.startMs != null && item.endMs != null && item.startMs >= 0L && item.endMs > item.startMs) {
            val start = item.startMs
            val end = item.endMs
            val upper = dur.coerceAtLeast(end)
            val aStart = (start - MeaningSemantics.AUDIO_CONTEXT_BEFORE_MS).coerceAtLeast(0L)
            val aEnd = (end + MeaningSemantics.AUDIO_CONTEXT_AFTER_MS).coerceAtMost(upper)
            val prev = clipSources.filter { it.key !in item.sources.map { s -> s.key } && it.endMs != null && it.endMs <= start }
                .maxByOrNull { it.endMs ?: 0L }
            val next = clipSources.filter { it.key !in item.sources.map { s -> s.key } && it.startMs != null && it.startMs >= end }
                .minByOrNull { it.startMs ?: 0L }
            return MeaningAudioContext(
                clipId = clip.clipId,
                filePath = clip.filePath,
                audioStartMs = aStart,
                audioEndMs = aEnd,
                beforeText = prev?.referenceText?.take(40).orEmpty(),
                currentText = item.referenceText,
                afterText = next?.referenceText?.take(40).orEmpty(),
                hasTimestamps = true,
                note = "原声前后文：原片 ${fmt(aStart)}–${fmt(aEnd)}（含前约 1.5 秒、后约 1 秒；不受当前裁剪影响）"
            )
        }
        return MeaningAudioContext(
            clipId = clip.clipId,
            filePath = clip.filePath,
            audioStartMs = 0L,
            audioEndMs = dur,
            beforeText = "",
            currentText = item.referenceText,
            afterText = "",
            hasTimestamps = false,
            note = "无逐句时间戳：播放整段原声（原片 00:00–${fmt(dur)}）"
        )
    }

    // ---------------------------------------------------------------------
    // 输入构造辅助
    // ---------------------------------------------------------------------

    private fun toUtterance(rec: MeaningSourceRecord): SourceUtterance = SourceUtterance(
        key = rec.utteranceKey,
        clipId = rec.clipId,
        kind = rec.kind,
        startMs = rec.sourceStartMs,
        endMs = rec.sourceEndMs,
        referenceText = MeaningText.clean(rec.referenceText),
        rawTranscript = MeaningText.clean(rec.rawText),
        referenceLabel = rec.referenceLabel,
        confidence = rec.effectiveConfidence,
        hasWordTimestamps = rec.hasWordTimestamps,
        fromStore = true
    )

    private fun baselineRecord(
        input: MeaningInput,
        clip: MeaningClipInput,
        key: String,
        kind: MeaningSourceKind,
        startMs: Long?,
        endMs: Long?,
        rawText: String,
        origin: MeaningOrigin,
        confidence: TranscriptionConfidence,
        now: Long,
        note: String
    ): MeaningSourceRecord = MeaningSourceRecord(
        projectId = input.projectId,
        utteranceKey = key,
        clipId = clip.clipId,
        kind = kind,
        sourceStartMs = startMs,
        sourceEndMs = endMs,
        rawText = rawText,
        origin = origin,
        confidence = confidence,
        hasWordTimestamps = clip.asrEngineLabel.contains("Word", ignoreCase = true) ||
            clip.asrEngineLabel.contains("逐字", ignoreCase = true),
        note = note,
        createdAtMs = now,
        updatedAtMs = now
    )

    private fun confidenceFor(clip: MeaningClipInput, text: String, override: TranscriptionConfidence?): TranscriptionConfidence {
        override?.let { return it }
        val dirty = MeaningText.clean(text)
        val letters = dirty.count { it.isLetterOrDigit() }
        val looksAsr = clip.asrEngineLabel.isNotBlank()
        if (looksAsr && (letters <= 2 || dirty.contains('?') || dirty.contains('□') || dirty.contains("？"))) {
            return TranscriptionConfidence.LOW
        }
        return TranscriptionConfidence.MEDIUM
    }

    private fun isRangeValid(startMs: Long?, endMs: Long?, durationMs: Long): Boolean {
        if (startMs == null || endMs == null) return false
        if (startMs < 0L || endMs <= startMs) return false
        if (durationMs > 0L && endMs > durationMs + 100L) return false
        return true
    }

    private fun overlap(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Boolean =
        aStart < bEnd && aEnd > bStart

    private fun uniqueKey(base: String, seen: MutableSet<String>): String {
        if (base !in seen) return base
        var i = 2
        while ("$base#$i" in seen) i++
        return "$base#$i"
    }

    private fun playDurationMs(clip: MeaningClipInput): Long {
        val start = clip.effectiveStartMs
        val end = clip.effectiveEndMs
        val span = (end - start).coerceAtLeast(500L)
        return (span / clampSpeed(clip.speed)).toLong().coerceAtLeast(300L)
    }

    private fun clampSpeed(speed: Float): Float = speed.coerceIn(0.5f, 2.0f)

    internal fun fmt(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
    }
}
