package com.cuelens.app.search

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.highlight.formatEventTime
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.ShotType
import java.util.Locale

/**
 * 多模态统一素材检索引擎（纯 Kotlin 确定性规则打分，离线可用，可 JVM 单测）。
 *
 * 跨模态打分口径（规则加权，仅用于排序，不是概率 / 准确率）：
 * - 声音高光：类型意图命中 1.15 ×（0.5 + 0.5 × 规则分），关键词命中 0.85 × 同系数；手动打点规则分按 1；
 * - 口播字幕：关键词 / 事实表述命中带时间戳字幕 0.95（口播意图 +0.15，事实表述 +0.10）；字幕草稿 0.70（无时间戳）；
 * - 口述场记：关键词 / 价格表述命中 0.90 / 0.85（无时间戳）；
 * - 事实：已核对 1.10 / 待核对 0.55（类别 + 关键词双命中 +0.10），如实标注核对状态；
 * - 画面：景别命中 0.80、标签命中 0.85、24 维原型余弦 × 0.75（与旧相册引擎同权重），
 *   MobileCLIP 启用时另加校准语义分（[VisualQueryScorer]，可插拔，失败回退不混算）；
 * - 章节：标题关键词 0.95；「高潮」按章节内声音高光参考分密度排序（0.50 + min(0.80, Σ × 0.12)）。
 *
 * 时间范围约束作用于片段原片时间码；无时间戳命中（整段 / 项目级）仅在不限时间时保留。
 */
class UnifiedSearchEngine(
    private val index: UnifiedSearchIndex,
    private val visualScorer: VisualQueryScorer = LegacyVisualQueryScorer
) {

    fun search(rawQuery: String, limit: Int = DEFAULT_LIMIT): UnifiedSearchResult {
        val q = NaturalQueryParser.parse(rawQuery)
        val note = capabilityNote()
        if (q.isBlank) return UnifiedSearchResult(q, emptyList(), note, 0)

        val hits = mutableListOf<UnifiedSearchHit>()
        for (clip in index.clips) {
            hits += soundHits(q, clip)
            hits += speechHits(q, clip)
            hits += voiceNoteHits(q, clip)
            hits += locationHits(q, clip)
            visualHit(q, clip)?.let { hits += it }
        }
        hits += factHits(q)
        hits += chapterHits(q)

        val filtered = hits.filter { passesTimeConstraint(it, q.timeConstraint) }
        val ordered = filtered
            .distinctBy { listOf(it.clipId, it.modality, it.startMs, it.endMs, it.matchedText) }
            .sortedWith(
                compareByDescending<UnifiedSearchHit> { it.score }
                    .thenBy { it.clipId ?: Long.MAX_VALUE }
                    .thenBy { it.startMs ?: Long.MAX_VALUE }
                    .thenBy { it.modality.ordinal }
            )
        return UnifiedSearchResult(q, ordered.take(limit.coerceAtLeast(1)), note, ordered.size)
    }

    /** 能力边界如实说明（界面横幅与交付说明共用口径）。 */
    fun capabilityNote(): String = buildString {
        append("离线可用。画面：24 维特征 + 标签 + 景别 + 关键词规则")
        if (visualScorer.isNeural) {
            append(" + MobileCLIP 512 维语义向量（${visualScorer.engineLabel}）")
        } else {
            append("（MobileCLIP 未启用，自动回退）")
        }
        append("；口播：已保存字幕时间戳 + 字幕草稿（词级听写不持久化，未转写片段无词级时间戳）")
        append("；口述：场记文本（无时间戳）")
        append("；声音：端侧启发式规则分（非准确率）")
        append("；事实与章节：当前项目数据。")
        if (!index.soundHighlightEnabled) append("（声音高光总开关已关闭，声音模态不参与检索）")
    }

    // ------------------------------------------------------------------
    // 各模态打分
    // ------------------------------------------------------------------

    private fun soundHits(q: ParsedSearchQuery, clip: ClipEntity): List<UnifiedSearchHit> {
        val events = index.eventsByClip[clip.id].orEmpty()
        if (events.isEmpty()) return emptyList()
        return events.mapNotNull { e ->
            val typeHit = e.type in q.soundTypes
            val kw = NaturalQueryParser.firstKeywordIn(
                (listOf(e.type.displayName, e.note) + e.tags).joinToString(" "), q.keywords
            )
            if (!typeHit && kw == null) return@mapNotNull null
            val conf = if (e.isManual) 1f else e.confidence
            val base = if (typeHit) 1.15f else 0.85f
            val score = base * (0.5f + 0.5f * conf)
            val evidence = buildList {
                add(
                    String.format(
                        Locale.US,
                        "%s %s–%s（%s，规则分 %.2f，非准确率）",
                        e.type.displayName, formatEventTime(e.startMs), formatEventTime(e.endMs),
                        e.source.displayName, conf
                    )
                )
                if (e.evidence.isNotBlank()) add(e.evidence)
                if (e.note.isNotBlank()) add("备注：${e.note}")
                if (kw != null) add("关键词命中「$kw」")
            }
            UnifiedSearchHit(
                clipId = clip.id,
                modality = SearchModality.SOUND_EVENT,
                startMs = e.startMs,
                endMs = e.endMs,
                score = score,
                title = "${e.type.displayName}高光",
                matchedText = e.note.ifBlank { e.type.displayName },
                evidence = evidence
            )
        }
    }

    private fun speechHits(q: ParsedSearchQuery, clip: ClipEntity): List<UnifiedSearchHit> {
        val out = mutableListOf<UnifiedSearchHit>()
        for (cue in index.cuesByClip[clip.id].orEmpty()) {
            val kw = NaturalQueryParser.firstKeywordIn(cue.textZh, q.keywords)
            val factCategory = matchedFactCategory(q, cue.textZh)
            if (kw == null && factCategory == null) continue
            var score = 0.95f
            if (q.speechIntent) score += 0.15f
            if (factCategory != null) score += 0.10f
            val evidence = buildList {
                add("字幕 ${formatEventTime(cue.startMs)}–${formatEventTime(cue.endMs)}：「${cue.textZh}」")
                if (kw != null) add("关键词命中「$kw」")
                if (factCategory != null) add("含${factCategory.label}表述（规则匹配）")
            }
            out += UnifiedSearchHit(
                clipId = clip.id,
                modality = SearchModality.SPEECH,
                startMs = cue.startMs,
                endMs = cue.endMs,
                score = score,
                title = "口播字幕命中",
                matchedText = cue.textZh,
                evidence = evidence
            )
        }
        val draft = clip.subtitleDraft
        if (draft.isNotBlank()) {
            val kw = NaturalQueryParser.firstKeywordIn(draft, q.keywords)
            val factCategory = matchedFactCategory(q, draft)
            if (kw != null || factCategory != null) {
                val score = 0.70f + if (q.speechIntent) 0.10f else 0f
                out += UnifiedSearchHit(
                    clipId = clip.id,
                    modality = SearchModality.SPEECH,
                    startMs = null,
                    endMs = null,
                    score = score,
                    title = "字幕草稿命中（无时间戳）",
                    matchedText = draft,
                    evidence = buildList {
                        add("字幕草稿：「${draft.take(60)}」")
                        if (kw != null) add("关键词命中「$kw」")
                        if (factCategory != null) add("含${factCategory.label}表述（规则匹配）")
                    }
                )
            }
        }
        return out
    }

    private fun voiceNoteHits(q: ParsedSearchQuery, clip: ClipEntity): List<UnifiedSearchHit> {
        val note = clip.voiceNote
        if (note.isBlank()) return emptyList()
        val kw = NaturalQueryParser.firstKeywordIn(note, q.keywords)
        val factCategory = matchedFactCategory(q, note)
        if (kw == null && factCategory == null) return emptyList()
        val score = if (factCategory != null && kw == null) 0.85f else 0.90f
        return listOf(
            UnifiedSearchHit(
                clipId = clip.id,
                modality = SearchModality.VOICE_NOTE,
                startMs = null,
                endMs = null,
                score = score,
                title = "口述场记命中（无时间戳）",
                matchedText = note,
                evidence = buildList {
                    add("口述场记原文：「${note.take(60)}」")
                    if (kw != null) add("关键词命中「$kw」")
                    if (factCategory != null) add("含${factCategory.label}表述（规则匹配）")
                }
            )
        )
    }

    private fun locationHits(q: ParsedSearchQuery, clip: ClipEntity): List<UnifiedSearchHit> {
        val hint = clip.locationHint
        if (hint.isBlank()) return emptyList()
        val kw = NaturalQueryParser.firstKeywordIn(hint, q.keywords)
        val categoryIntent = FactCategory.PLACE in q.factCategories
        if (kw == null && !categoryIntent) return emptyList()
        return listOf(
            UnifiedSearchHit(
                clipId = clip.id,
                modality = SearchModality.FACT,
                startMs = null,
                endMs = null,
                score = if (kw != null) 0.60f else 0.55f,
                title = "地点提示：$hint",
                matchedText = hint,
                evidence = listOf("拍摄地点提示（元数据，未经事实核对）：$hint")
            )
        )
    }

    private fun visualHit(q: ParsedSearchQuery, clip: ClipEntity): UnifiedSearchHit? {
        var score = 0f
        val evidence = mutableListOf<String>()
        val matchedTags = mutableListOf<String>()

        val shot = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType)
        if (shot in q.shotTypes) {
            score += 0.80f
            evidence += "景别 = ${shot.label}（${if (clip.userShotType != null) "用户标注" else "端侧识别"}）"
        }
        for (tag in index.tagsByClip[clip.id].orEmpty()) {
            val kw = NaturalQueryParser.firstKeywordIn(tag, q.keywords)
            if (kw != null) {
                score += 0.85f
                matchedTags += tag
                evidence += "视觉标签「$tag」命中关键词「$kw」"
                break // 每片段标签分只计一次，避免多标签刷分
            }
        }
        val vec = index.embeddings[clip.id]
        val proto = EdgeVisualSemanticEngine.buildQueryPrototypeVector(q.raw)
        if (vec != null && vec.size == EdgeVisualSemanticEngine.EMBEDDING_DIM && proto != null) {
            val sim = EdgeVisualSemanticEngine.cosineSimilarity(vec, proto).coerceAtLeast(0f)
            if (sim > 0.05f) {
                score += sim * 0.75f
                evidence += String.format(Locale.US, "24 维画面特征余弦 %.2f（关键词原型向量）", sim)
            }
        }
        visualScorer.extraScore(q.raw, clip)?.let { (extra, why) ->
            score += extra
            evidence += why
        }
        if (score <= 0f) return null
        return UnifiedSearchHit(
            clipId = clip.id,
            modality = SearchModality.VISUAL,
            startMs = null,
            endMs = null,
            score = score,
            title = "画面匹配 · ${shot.label.substringBefore('/')}",
            matchedText = matchedTags.joinToString("、").ifBlank { q.raw },
            evidence = evidence
        )
    }

    private fun factHits(q: ParsedSearchQuery): List<UnifiedSearchHit> {
        if (q.factCategories.isEmpty() && q.keywords.isEmpty()) return emptyList()
        return index.facts.mapNotNull { fact ->
            val category = FactCategory.fromNameSafe(fact.category)
            val catHit = category in q.factCategories
            val kw = NaturalQueryParser.firstKeywordIn("${fact.label} ${fact.valueText}", q.keywords)
            if (!catHit && kw == null) return@mapNotNull null
            var score = if (fact.verified) 1.10f else 0.55f
            if (catHit && kw != null) score += 0.10f
            val evidence = buildList {
                add("事实「${fact.label}」= ${fact.valueText}（${category.label}）")
                add(if (fact.verified) "状态：已核对" else "状态：待核对（仅供参考，未通过事实门禁）")
                add("来源：${fact.sourceType}" + (fact.sourceClipId?.let { " · 片段#$it" } ?: " · 无来源片段"))
                if (fact.conflictReason.isNotBlank()) add("口述/画面核对：${fact.conflictReason}")
                if (kw != null) add("关键词命中「$kw」")
            }
            UnifiedSearchHit(
                clipId = fact.sourceClipId,
                modality = SearchModality.FACT,
                startMs = null,
                endMs = null,
                score = score,
                title = "${fact.label}：${fact.valueText}",
                matchedText = fact.valueText,
                evidence = evidence
            )
        }
    }

    private fun chapterHits(q: ParsedSearchQuery): List<UnifiedSearchHit> {
        if (index.chapters.isEmpty()) return emptyList()
        return index.chapters.mapNotNull { ch ->
            val kw = NaturalQueryParser.firstKeywordIn(ch.title, q.keywords)
            if (!q.chapterIntent && kw == null) return@mapNotNull null
            val evidence = mutableListOf<String>()
            val score: Float
            if (q.climaxIntent) {
                val events = ch.clipIds.flatMap { index.eventsByClip[it].orEmpty() }
                val sum = events.sumOf { SoundHighlightCodec.referenceScore(it) }
                score = 0.50f + kotlin.math.min(0.80f, (sum * 0.12).toFloat())
                if (events.isEmpty()) {
                    evidence += "暂无声音高光依据，按章节顺序返回（可先在剪辑台执行声音高光分析）"
                } else {
                    evidence += "章节含 ${SoundHighlightCodec.summaryLine(events)}"
                    evidence += String.format(Locale.US, "高光参考分合计 %.2f（端侧启发式，非准确率）", sum)
                }
            } else {
                score = if (kw != null) 0.95f else 0.60f
            }
            if (kw != null) evidence += "章节标题命中关键词「$kw」"
            evidence += "成片 ${ChapterCodec.formatTimestamp(ch.startMs)}–${ChapterCodec.formatTimestamp(ch.endMs)} · ${ch.source.label}"
            if (ch.reason.isNotBlank()) evidence += "切分依据：${ch.reason}"
            val location = index.chapterLocations[ch.id]
            UnifiedSearchHit(
                clipId = location?.clipId ?: ch.clipIds.firstOrNull { index.clipById.containsKey(it) },
                modality = SearchModality.CHAPTER,
                startMs = location?.localMs,
                endMs = null,
                score = score,
                title = "章节「${ch.title}」",
                matchedText = ch.title,
                evidence = evidence,
                chapterId = ch.id,
                globalStartMs = ch.startMs
            )
        }
    }

    // ------------------------------------------------------------------
    // 事实表述规则与时间约束
    // ------------------------------------------------------------------

    /** 文本是否含查询所指事实类别的表述（仅当该类别在查询意图中时启用）。 */
    private fun matchedFactCategory(q: ParsedSearchQuery, text: String): FactCategory? {
        if (FactCategory.PRICE in q.factCategories && PRICE_REGEX.containsMatchIn(text)) return FactCategory.PRICE
        if (FactCategory.PLACE in q.factCategories && PLACE_REGEX.containsMatchIn(text)) return FactCategory.PLACE
        if (FactCategory.TIME in q.factCategories && TIME_REGEX.containsMatchIn(text)) return FactCategory.TIME
        return null
    }

    private fun passesTimeConstraint(hit: UnifiedSearchHit, constraint: SearchTimeConstraint): Boolean {
        if (constraint is SearchTimeConstraint.None) return true
        val start = hit.startMs ?: return false
        return when (constraint) {
            is SearchTimeConstraint.FromStart -> start <= constraint.maxMs
            is SearchTimeConstraint.FromEnd -> {
                val dur = hit.clipId?.let { index.clipById[it]?.durationMs } ?: return false
                start >= (dur - constraint.maxMs).coerceAtLeast(0L)
            }
            is SearchTimeConstraint.Window ->
                start < constraint.endMs && (hit.endMs ?: (start + 1L)) > constraint.startMs
            SearchTimeConstraint.None -> true
        }
    }

    companion object {
        const val DEFAULT_LIMIT = 30

        private val PRICE_REGEX = Regex("""\d+(?:\.\d+)?\s*(?:元|块钱|块)|价格|多少钱|人均|价钱|¥|￥""")
        private val PLACE_REGEX = Regex("""店|路|街|地址|广场|中心|位于|门口""")
        private val TIME_REGEX = Regex("""\d+\s*点|\d{1,2}:\d{2}|营业|开门|关门""")

        /**
         * 「加入当前时间线」的片段裁剪窗口：命中点前 2s / 后 3s（夹取到原片时长，至少 500ms）；
         * 无时间戳命中返回 null（整段加入）。
         */
        fun timelineWindowForHit(hit: UnifiedSearchHit, clip: ClipEntity): LongRange? {
            val start = hit.startMs ?: return null
            val dur = clip.durationMs.coerceAtLeast(500L)
            val s = (start - 2000L).coerceIn(0L, (dur - 500L).coerceAtLeast(0L))
            val e = ((hit.endMs ?: start) + 3000L).coerceIn(s + 500L, dur)
            return s..e
        }

        /** 「作为素材引用」的可粘贴文本（项目 / 片段 / 时间码 / 命中模态 / 依据）。 */
        fun buildReferenceText(hit: UnifiedSearchHit, clip: ClipEntity?, projectTitle: String): String = buildString {
            append("【素材引用】")
            if (projectTitle.isNotBlank()) append("项目「$projectTitle」· ")
            if (clip != null) {
                val shot = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType)
                append("片段#${clip.id}（${shot.label.substringBefore('/')} · ${clip.durationMs / 1000}s）")
            } else {
                append("项目级事实（无来源片段）")
            }
            append(" · 时间码 ${hit.timecodeLabel}")
            append(" · 命中模态：${hit.modality.displayName}")
            append(" · ${hit.title}")
            if (hit.evidence.isNotEmpty()) append(" · 依据：${hit.evidence.first()}")
        }
    }
}
