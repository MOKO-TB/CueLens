package com.cuelens.app.quote

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.search.SearchModality
import com.cuelens.app.search.UnifiedSearchEngine
import com.cuelens.app.search.UnifiedSearchHit
import com.cuelens.app.search.UnifiedSearchIndex
import java.util.Locale

/** 片段源媒体上的有效窗口（毫秒，[startMs, endMs)），与播放器 / 导出器的裁剪夹取口径一致。 */
data class SourceWindow(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/** 当前时间线的一段播放窗口（只含入选片段；排序、裁剪、变速与 `buildTimelineSegmentWindows` 同口径）。 */
data class QuoteTimelineWindow(
    val clip: ClipEntity,
    val clipIndex: Int,
    val window: SourceWindow,
    val speed: Float,
    val globalStartMs: Long,
    val globalEndMs: Long
) {
    val playDurationMs: Long get() = (globalEndMs - globalStartMs).coerceAtLeast(0L)

    fun sourceToGlobalMs(sourceMs: Long): Long {
        val offset = (sourceMs - window.startMs).coerceIn(0L, window.durationMs)
        return globalStartMs + (offset.toDouble() / speed).toLong()
    }
}

/**
 * 任务卡 04 · 纯 Kotlin 规则引擎（无 Android 依赖，可 JVM 单测）。
 *
 * 负责：
 * 1. 原话列表（逐句字幕 ID / 片段 ID / 源时间范围 / 当前时间线位置 / 中英文 / 重复句 / 片段级）；
 * 2. 关键词提取（中文按停用词与虚词切分、英文去停用词；用户可改）；
 * 3. 用现有 [UnifiedSearchEngine] 检索最多 3 个候选：排除当前来源重复引用、注明来源、只说明可能相关；
 * 4. 草稿校验（工程版本、原话、锁定、相邻片段、媒体可读性、有效范围）与插入计划（句尾安全分割 + 裁剪引用）；
 * 5. 试放衔接（前后约 2 秒 + 选中范围）与时长增量计算；
 * 6. 句子定位信息 → 补拍上下文 / 07 关联。
 */
object QuotePictureEngine {

    private const val TEMP_RIGHT_ID = -2L
    private const val TEMP_REFERENCE_ID = -1L

    // ------------------------------------------------------------------
    // 1) 时间线窗口与时长口径
    // ------------------------------------------------------------------

    fun effectiveWindow(clip: ClipEntity): SourceWindow? {
        if (clip.durationMs <= 0L) return null
        val safeDur = clip.durationMs.coerceAtLeast(QuoteSemantics.MIN_SPAN_MS)
        val rawEnd = if (clip.trimEndMs > 0L) clip.trimEndMs else safeDur
        val start = clip.trimStartMs.coerceIn(0L, (safeDur - QuoteSemantics.MIN_SPAN_MS).coerceAtLeast(0L))
        val end = rawEnd.coerceIn((start + QuoteSemantics.MIN_SPAN_MS).coerceAtMost(safeDur), safeDur)
        return SourceWindow(start, end)
    }

    fun playDurationMs(sourceStartMs: Long, sourceEndMs: Long, speed: Float): Long {
        val span = (sourceEndMs - sourceStartMs).coerceAtLeast(QuoteSemantics.MIN_SPAN_MS)
        val safeSpeed = speed.coerceIn(0.5f, 2.0f)
        return (span / safeSpeed).toLong().coerceAtLeast(QuoteSemantics.MIN_CLIP_PLAY_MS)
    }

    fun timelineWindows(clips: List<ClipEntity>): List<QuoteTimelineWindow> {
        val ordered = clips.filter { it.includeInEdit }.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        var cursor = 0L
        return ordered.mapIndexed { index, clip ->
            val window = effectiveWindow(clip) ?: SourceWindow(0L, 0L)
            val speed = clip.speed.coerceIn(0.5f, 2.0f)
            val play = if (window.durationMs > 0L) {
                (window.durationMs.coerceAtLeast(QuoteSemantics.MIN_SPAN_MS) / speed).toLong()
                    .coerceAtLeast(QuoteSemantics.MIN_CLIP_PLAY_MS)
            } else {
                QuoteSemantics.MIN_CLIP_PLAY_MS
            }
            QuoteTimelineWindow(
                clip = clip,
                clipIndex = index,
                window = window,
                speed = speed,
                globalStartMs = cursor,
                globalEndMs = cursor + play
            ).also { cursor += play }
        }
    }

    fun totalPlayDurationMs(clips: List<ClipEntity>): Long =
        timelineWindows(clips).lastOrNull()?.globalEndMs ?: 0L

    /** 裁剪/变速/排序变化后，按最新状态换算原话的当前时间线位置（同一套窗口口径）。 */
    fun projectTimeline(clips: List<ClipEntity>, cues: List<SubtitleCueEntity>): List<QuoteLine> = buildLines(clips, cues)

    // ------------------------------------------------------------------
    // 2) 原话列表
    // ------------------------------------------------------------------

    private data class QuoteText(val zh: String, val en: String, val display: String)

    private fun clipLevelText(clip: ClipEntity): QuoteText {
        val note = clip.voiceNote.trim()
        val draft = clip.subtitleDraft.trim()
        val en = clip.subtitleEn.trim()
        val display = draft.ifBlank { note }.ifBlank { en }
        return QuoteText(zh = note.ifBlank { draft }, en = en, display = display)
    }

    private fun splitSafe(window: QuoteTimelineWindow, cueEndMs: Long): Long? {
        if (window.window.durationMs < 2 * QuoteSemantics.MIN_SPAN_MS) return null
        val minSplit = window.window.startMs + QuoteSemantics.MIN_SPAN_MS
        val maxSplit = window.window.endMs - QuoteSemantics.MIN_SPAN_MS
        return cueEndMs.takeIf { it in minSplit..maxSplit }
    }

    /**
     * 列出当前时间线的可选原话：
     * - 某片段有带时间码字幕 → 逐句列出（同一句出现多次也不去重）；
     * - 某片段没有带时间码字幕 → 用场记 / 字幕草稿列出一条「片段级」（无时间码）；
     * - 修剪后落在有效范围外的字幕仍列出，但标记 [QuoteLineState.CUT_AWAY]。
     */
    fun buildLines(clips: List<ClipEntity>, cues: List<SubtitleCueEntity>): List<QuoteLine> {
        val windows = timelineWindows(clips)
        val cuesByClip = cues.groupBy { it.clipId }
        val out = mutableListOf<QuoteLine>()
        windows.forEach { window ->
            val clip = window.clip
            val timedCues = cuesByClip[clip.id].orEmpty()
                .filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
                .sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.id }))
            if (timedCues.isNotEmpty()) {
                timedCues.forEach { cue ->
                    val start = cue.startMs.coerceAtLeast(0L)
                    val end = cue.endMs.coerceAtLeast(start)
                    val overlaps = end > window.window.startMs && start < window.window.endMs
                    val state = if (overlaps) QuoteLineState.IN_TIMELINE else QuoteLineState.CUT_AWAY
                    val zh = cue.textZh.trim()
                    val en = cue.textEn.trim()
                    val split = if (overlaps) splitSafe(window, end) else null
                    out += QuoteLine(
                        key = "cue:${cue.id}",
                        kind = QuoteLineKind.TIMED_CUE,
                        cueId = cue.id,
                        clipId = clip.id,
                        sourceStartMs = start,
                        sourceEndMs = end,
                        timelineClipIndex = window.clipIndex,
                        timelineStartMs = window.sourceToGlobalMs(start),
                        timelineEndMs = window.sourceToGlobalMs(end),
                        textZh = zh,
                        textEn = en,
                        displayText = zh.ifBlank { en },
                        state = state,
                        splitPossible = split != null,
                        splitSourceMs = split,
                        clipEffectiveStartMs = window.window.startMs,
                        clipEffectiveEndMs = window.window.endMs
                    )
                }
            } else {
                val text = clipLevelText(clip)
                if (text.display.isNotBlank()) {
                    out += QuoteLine(
                        key = "clip:${clip.id}",
                        kind = QuoteLineKind.CLIP_LEVEL,
                        cueId = null,
                        clipId = clip.id,
                        sourceStartMs = null,
                        sourceEndMs = null,
                        timelineClipIndex = window.clipIndex,
                        timelineStartMs = window.globalStartMs,
                        timelineEndMs = window.globalEndMs,
                        textZh = text.zh,
                        textEn = text.en,
                        displayText = text.display,
                        state = QuoteLineState.IN_TIMELINE,
                        splitPossible = false,
                        splitSourceMs = null,
                        clipEffectiveStartMs = window.window.startMs,
                        clipEffectiveEndMs = window.window.endMs
                    )
                }
            }
        }
        return out
    }

    /** 可靠句尾锚点；片段级 / 被剪掉 / 句尾离切点不足 0.5 秒时返回 null（必须由用户选插入点）。 */
    fun defaultAnchor(line: QuoteLine): QuoteInsertAnchor? = line.defaultSentenceEndAnchor

    /** 没有可靠句尾时的原因文案（界面必读，不静默改用最近剪切点）。 */
    fun unavailableAnchorReason(line: QuoteLine): String? {
        if (line.defaultSentenceEndAnchor != null) return null
        if (line.kind == QuoteLineKind.CLIP_LEVEL) {
            return "仅有场记 / 字幕草稿，属片段级（无逐句时间码）：不能按句尾分割，请选插入点。"
        }
        if (line.isCutAway) {
            return "这句原话已被剪掉（字幕时间码在当前裁剪范围之外），没有可靠句尾：请另选插入点。"
        }
        val start = line.clipEffectiveStartMs
        val end = line.clipEffectiveEndMs
        val cueEnd = line.sourceEndMs ?: return "缺少句尾时间码：请选插入点。"
        return when {
            end - start < 2 * QuoteSemantics.MIN_SPAN_MS -> "本段有效时长不足 1 秒，无法安全分割：请选插入点。"
            cueEnd > end - QuoteSemantics.MIN_SPAN_MS ->
                "句尾距本段末尾不足 0.5 秒，无法安全分割：请改用最近剪切点（本段末尾）或另选插入点。"
            cueEnd < start + QuoteSemantics.MIN_SPAN_MS ->
                "句尾距本段开头不足 0.5 秒，无法安全分割：请另选插入点。"
            else -> "没有可靠句尾：请选插入点。"
        }
    }

    /** 已有剪切点列表（「插在原话后」语义下不自动改选；片段级 / 不可靠句尾时必须由用户点选）。 */
    fun anchorChoices(line: QuoteLine, clips: List<ClipEntity>): List<QuoteAnchorOption> {
        val included = clips.filter { it.includeInEdit }.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val out = mutableListOf<QuoteAnchorOption>()
        line.defaultSentenceEndAnchor?.let { anchor ->
            out += QuoteAnchorOption(
                anchor = anchor,
                label = "句尾安全分割（在「${line.displayText.take(10)}」之后）",
                isSentenceEnd = true
            )
        }
        val nearest = line.nearestCutAnchor()
        if (nearest != null) {
            out += QuoteAnchorOption(
                anchor = nearest,
                label = if (line.kind == QuoteLineKind.TIMED_CUE) "本段末尾（最近剪切点）" else "本段末尾（片段级）",
                isNearestCut = true
            )
        }
        out += QuoteAnchorOption(QuoteInsertAnchor.TimelineStart, "片头")
        included.forEachIndexed { index, clip ->
            if (clip.id == line.clipId) return@forEachIndexed
            val snippet = candidateTextSnippet(clip).take(8).ifBlank { "片段" }
            out += QuoteAnchorOption(
                anchor = QuoteInsertAnchor.AfterClip(clip.id),
                label = "第 ${index + 1} 段后（$snippet）"
            )
        }
        out += QuoteAnchorOption(QuoteInsertAnchor.TimelineEnd, "片尾")
        return out
    }

    fun anchorLabel(anchor: QuoteInsertAnchor, line: QuoteLine?, clips: List<ClipEntity>): String {
        val included = clips.filter { it.includeInEdit }.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        return when (anchor) {
            is QuoteInsertAnchor.SentenceEnd -> "句尾安全分割（原片 ${formatSourceMs(anchor.splitSourceMs)}）"
            is QuoteInsertAnchor.AfterClip -> {
                val idx = included.indexOfFirst { it.id == anchor.clipId }
                val clip = included.getOrNull(idx)
                val label = when {
                    clip == null -> "片段 #${anchor.clipId} 末尾"
                    line != null && anchor.clipId == line.clipId && line.kind == QuoteLineKind.TIMED_CUE -> "本段末尾（最近剪切点）"
                    line != null && anchor.clipId == line.clipId -> "本段末尾（片段级）"
                    else -> "第 ${idx + 1} 段后（${candidateTextSnippet(clip).take(8).ifBlank { "片段" }}）"
                }
                label
            }
            QuoteInsertAnchor.TimelineStart -> "片头"
            QuoteInsertAnchor.TimelineEnd -> "片尾"
        }
    }

    /** 草稿/提交核对用的相邻片段（按当前入选顺序）。 */
    fun neighborIds(clips: List<ClipEntity>, anchor: QuoteInsertAnchor): Pair<Long?, Long?> {
        val included = clips.filter { it.includeInEdit }.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        return when (anchor) {
            is QuoteInsertAnchor.SentenceEnd -> {
                val idx = included.indexOfFirst { it.id == anchor.sourceClipId }
                if (idx < 0) null to null
                else included.getOrNull(idx - 1)?.id to included.getOrNull(idx + 1)?.id
            }
            is QuoteInsertAnchor.AfterClip -> {
                val idx = included.indexOfFirst { it.id == anchor.clipId }
                if (idx < 0) null to null
                else included[idx].id to included.getOrNull(idx + 1)?.id
            }
            QuoteInsertAnchor.TimelineStart -> null to included.firstOrNull()?.id
            QuoteInsertAnchor.TimelineEnd -> included.lastOrNull()?.id to null
        }
    }

    /**
     * 工程时间线指纹（「工程版本」核对用）：当前入选片段的 id、排序、入出点、变速、锁定、时长与源路径。
     * 背景分析只改标签 / 波形 / 场记等列时不会触发误判；任何时间线可见变化都会使草稿失效并要求重新确认。
     */
    fun timelineFingerprint(clips: List<ClipEntity>): String =
        clips.filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
            .joinToString("|") { c ->
                "${c.id}:${c.timelineOrder}:${c.trimStartMs}:${c.trimEndMs}:${c.speed}:${c.userLocked}:${c.durationMs}:${c.filePath}"
            }

    /** 新引用、分割引用的同源判定：同一片段或同一非空源文件路径。 */
    fun sourceKeyOf(clip: ClipEntity): String =
        clip.filePath.trim().ifBlank { "clip:${clip.id}" }

    // ------------------------------------------------------------------
    // 3) 关键词提取（可修改）
    // ------------------------------------------------------------------

    private val HAN_STOP_PHRASES = listOf(
        "的时候", "为什么", "看起来", "看上去", "这个时候",
        "我们", "你们", "他们", "她们", "它们", "大家", "自己", "咱们",
        "这个", "那个", "这些", "那些", "这里", "那里", "这样", "那样", "这种", "那种", "哪个", "哪里", "什么", "怎么",
        "可以", "应该", "可能", "觉得", "看到", "看见", "没有", "不是", "就是", "还是", "只是", "还有", "但是", "不过",
        "因为", "所以", "如果", "虽然", "然后", "而且", "并且", "或者", "以及", "关于", "对于", "适合", "喜欢", "推荐",
        "感觉", "知道", "其实", "当然", "已经", "正在", "准备", "需要", "想要", "打算", "开始", "结束",
        "东西", "时候", "一下", "一些", "一点", "有点", "很多", "许多", "非常", "特别", "比较", "几乎", "大概", "确实", "真的"
    ).sortedByDescending { it.length }

    private const val HAN_STOP_CHARS = "的得地了着过是在有没不也都就又还和与跟或而把被让给对向从到于为以及之其这那哪个人我你他她它但却并很太挺真更最才只再吗呢吧啊呀嘛哦嗯们啦哇哈嘿唉个位些次份杯段排种"

    private val LATIN_STOP_WORDS = setOf(
        "a", "an", "the", "is", "are", "am", "was", "were", "be", "been", "being",
        "to", "of", "and", "or", "but", "in", "on", "at", "for", "with", "from", "by", "as", "into", "over", "about", "after", "before",
        "it", "its", "this", "that", "these", "those", "there", "here",
        "i", "you", "he", "she", "we", "they", "me", "my", "your", "our", "their", "us", "them", "his", "her",
        "not", "no", "so", "if", "then", "than", "too", "very", "just", "also", "any", "some", "all", "up", "down", "out", "off", "again",
        "can", "could", "will", "would", "should", "do", "does", "did", "have", "has", "had",
        "didn", "don", "doesn", "isn", "aren", "wasn", "weren", "won", "can", "couldn", "shouldn", "wouldn",
        "really", "quite", "pretty", "good", "great", "nice", "see", "saw", "get", "got", "one", "two",
        "s", "t", "d", "ll", "re", "ve", "m"
    )

    private val HAN_RUN_REGEX = Regex("""[\p{IsHan}]+|[A-Za-z0-9]+""")

    /**
     * 从原话提取可修改关键词（确定性规则，离线；不调用分词 / 模型）：
     * - 中文：先去掉常见口语停用短语（如「但是」「觉得」「看到」），再按虚词 / 代词 / 量词切分，保留 2 字及以上的片段；
     * - 英文 / 数字：小写后去掉常见英文停用词，保留长度 >= 2 的单词与数字；
     * - 按出现顺序去重，最多 [maxKeywords] 个；提取不到时返回空列表（界面让用户手输）。
     *
     * 例：「窗边挺适合自习，但我坐的那排没看到插座」→ 窗边 / 自习 / 插座。
     */
    fun extractKeywords(text: String, maxKeywords: Int = 6): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || maxKeywords <= 0) return emptyList()
        val out = LinkedHashSet<String>()
        for (match in HAN_RUN_REGEX.findAll(trimmed)) {
            if (out.size >= maxKeywords) break
            val token = match.value
            val isHan = token.any { it.code > 0x2E7F }
            if (isHan) {
                var residual = token
                for (stop in HAN_STOP_PHRASES) residual = residual.replace(stop, " ")
                val filtered = buildString {
                    for (ch in residual) append(if (ch in HAN_STOP_CHARS || ch.isWhitespace()) ' ' else ch)
                }
                for (frag in filtered.split(' ')) {
                    val clean = frag.trim()
                    if (clean.length >= 2 && out.size < maxKeywords) out += clean
                }
            } else {
                val lower = token.lowercase(Locale.ROOT).replace("'", "")
                if (lower.length < 2) continue
                if (lower in LATIN_STOP_WORDS) continue
                if (out.size < maxKeywords) out += lower
            }
        }
        return out.toList()
    }

    fun keywordQuery(keywords: List<String>): String = keywords.joinToString(" ").trim()

    /** 编辑中的关键词文本（空格 / 逗号 / 顿号分隔）→ 关键词列表。 */
    fun parseKeywordInput(input: String): List<String> =
        input.split(' ', '　', ',', '，', '、', ';', '；', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(12)

    // ------------------------------------------------------------------
    // 4) 检索候选（复用现有 UnifiedSearchEngine）
    // ------------------------------------------------------------------

    fun buildSearchIndex(
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity> = emptyList(),
        facts: List<FactCheckEntity> = emptyList(),
        chapters: List<StoryChapter> = emptyList(),
        soundHighlightEnabled: Boolean = false
    ): UnifiedSearchIndex = UnifiedSearchIndex(
        clips = clips,
        subtitleCues = cues,
        facts = facts,
        chapters = chapters,
        soundHighlightEnabled = soundHighlightEnabled
    )

    private val KEYWORD_HIT_REGEX = Regex("""关键词命中「([^」]+)」""")

    private fun toMatchSource(hit: UnifiedSearchHit): QuoteMatchSource? = when (hit.modality) {
        SearchModality.SPEECH -> QuoteMatchSource.SUBTITLE
        SearchModality.VOICE_NOTE -> QuoteMatchSource.VOICE_NOTE
        SearchModality.VISUAL -> if (hit.evidence.any { it.contains("视觉标签") }) QuoteMatchSource.TAG else QuoteMatchSource.VISUAL_ANALYSIS
        else -> null
    }

    private fun relevanceNote(sources: List<QuoteMatchSource>): String {
        val hasText = sources.any { it == QuoteMatchSource.SUBTITLE || it == QuoteMatchSource.VOICE_NOTE || it == QuoteMatchSource.TAG }
        val hasVisual = sources.any { it == QuoteMatchSource.VISUAL_ANALYSIS }
        return when {
            hasText && hasVisual -> "文字与画面特征均可能相关，仅作参考，需试放确认"
            hasVisual -> "画面特征相近，仅说明可能相关，需试放确认"
            else -> "文字相关，仅说明可能相关，需试放确认"
        }
    }

    private fun candidateTextSnippet(clip: ClipEntity, maxChars: Int = 12): String =
        clip.subtitleDraft.trim().ifBlank { clip.voiceNote.trim() }.ifBlank { clip.subtitleEn.trim() }.take(maxChars)

    private fun defaultRangeFor(usable: SourceWindow, timedHit: UnifiedSearchHit?, clip: ClipEntity): SourceWindow {
        if (usable.durationMs < QuoteSemantics.MIN_SPAN_MS) return usable
        if (timedHit != null) {
            val hitWindow = UnifiedSearchEngine.timelineWindowForHit(timedHit, clip)
            if (hitWindow != null) {
                val start = maxOf(usable.startMs, hitWindow.first)
                val end = minOf(usable.endMs, hitWindow.last)
                if (end - start >= QuoteSemantics.MIN_SPAN_MS) return SourceWindow(start, end)
            }
        }
        val cappedEnd = minOf(usable.endMs, usable.startMs + QuoteSemantics.DEFAULT_MAX_RANGE_MS)
        return if (cappedEnd - usable.startMs >= QuoteSemantics.MIN_SPAN_MS) SourceWindow(usable.startMs, cappedEnd) else usable
    }

    private fun candidateFromHits(
        clip: ClipEntity,
        hits: List<UnifiedSearchHit>,
        includedIds: List<Long>,
        readableFiles: Set<String>?
    ): QuoteCandidate {
        val orderedHits = hits.sortedByDescending { it.score }
        val best = orderedHits.first()
        val sources = orderedHits.mapNotNull(::toMatchSource).distinct()
        val matchedKeywords = orderedHits
            .flatMap { hit -> KEYWORD_HIT_REGEX.findAll(hit.evidence.joinToString("\n")).map { it.groupValues[1] } }
            .distinct()
        val basis = orderedHits.flatMap { it.evidence }.distinct().take(3)
        val usable = effectiveWindow(clip) ?: SourceWindow(0L, clip.durationMs.coerceAtLeast(0L))
        val timedHit = orderedHits.firstOrNull { it.startMs != null }
        val range = defaultRangeFor(usable, timedHit, clip)
        val timelineIndex = includedIds.indexOf(clip.id)
        val readable = clip.filePath.isNotBlank() && (readableFiles == null || clip.filePath in readableFiles)
        return QuoteCandidate(
            key = "clip:${clip.id}",
            clipId = clip.id,
            sourceKey = sourceKeyOf(clip),
            manual = false,
            alreadyInEdit = clip.includeInEdit,
            timelineIndex = timelineIndex,
            matchSources = sources,
            matchedKeywords = matchedKeywords,
            basisLines = basis,
            bestHit = best,
            usableStartMs = usable.startMs,
            usableEndMs = usable.endMs,
            defaultRangeStartMs = range.startMs,
            defaultRangeEndMs = range.endMs,
            mediaReadable = readable,
            relevanceNote = relevanceNote(sources)
        )
    }

    /**
     * 用一个已构建好的本地索引检索候选：
     * - 只用字幕 / 场记 / 画面（标签与画面特征）四类来源；事实、声音高光、章节不进入本卡候选；
     * - 排除当前来源片段及与其共享同一源文件路径的重复引用；
     * - 同一源文件的多个引用只保留排序最靠前的一项；按命中得分取前 [limit] 项（默认 3）。
     */
    fun buildCandidates(
        index: UnifiedSearchIndex,
        source: ClipEntity,
        query: String,
        readableFiles: Set<String>? = null,
        limit: Int = QuoteSemantics.MAX_CANDIDATES
    ): List<QuoteCandidate> {
        val q = query.trim()
        if (q.isEmpty() || limit <= 0) return emptyList()
        val sourceKey = sourceKeyOf(source)
        val allowed = setOf(SearchModality.SPEECH, SearchModality.VOICE_NOTE, SearchModality.VISUAL)
        val hits = UnifiedSearchEngine(index).search(q, limit = QuoteSemantics.SEARCH_HIT_LIMIT).hits
        val filtered = hits.filter { hit ->
            val clipId = hit.clipId ?: return@filter false
            val clip = index.clipById[clipId] ?: return@filter false
            hit.modality in allowed &&
                clip.projectId == source.projectId &&
                sourceKeyOf(clip) != sourceKey
        }
        if (filtered.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<Long, MutableList<UnifiedSearchHit>>()
        filtered.forEach { hit ->
            grouped.getOrPut(hit.clipId!!) { mutableListOf() } += hit
        }
        val includedIds = index.clips.filter { it.includeInEdit && it.projectId == source.projectId }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id })).map { it.id }
        val ranked = grouped.mapNotNull { (clipId, clipHits) ->
            val clip = index.clipById[clipId] ?: return@mapNotNull null
            candidateFromHits(clip, clipHits, includedIds, readableFiles) to clipHits.maxOf { it.score }
        }.sortedWith(compareByDescending<Pair<QuoteCandidate, Float>> { it.second }.thenBy { it.first.clipId })

        val seenSources = mutableSetOf<String>()
        val out = mutableListOf<QuoteCandidate>()
        for ((candidate, _) in ranked) {
            if (!seenSources.add(candidate.sourceKey)) continue
            out += candidate
            if (out.size >= limit) break
        }
        return out
    }

    /** 手选素材：不经关键词检索，其余口径（可用窗口、默认范围、是否已入剪、文件可读）与检索候选一致。 */
    fun buildManualCandidate(
        clips: List<ClipEntity>,
        source: ClipEntity,
        clip: ClipEntity,
        readableFiles: Set<String>? = null
    ): QuoteCandidate {
        val included = clips.filter { it.includeInEdit }.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val usable = effectiveWindow(clip) ?: SourceWindow(0L, clip.durationMs.coerceAtLeast(0L))
        val range = defaultRangeFor(usable, null, clip)
        val readable = clip.filePath.isNotBlank() && (readableFiles == null || clip.filePath in readableFiles)
        return QuoteCandidate(
            key = "manual:${clip.id}",
            clipId = clip.id,
            sourceKey = sourceKeyOf(clip),
            manual = true,
            alreadyInEdit = clip.includeInEdit,
            timelineIndex = included.indexOfFirst { it.id == clip.id },
            matchSources = emptyList(),
            matchedKeywords = emptyList(),
            basisLines = listOf("手动选择素材 · 片段 #${clip.id}（未经过关键词检索）"),
            bestHit = null,
            usableStartMs = usable.startMs,
            usableEndMs = usable.endMs,
            defaultRangeStartMs = range.startMs,
            defaultRangeEndMs = range.endMs,
            mediaReadable = readable,
            relevanceNote = "手动选择，不涉及文字相关性判断"
        )
    }

    /** 「手选素材」列表：当前项目内、排除当前来源重复引用后的全部片段（已入剪优先，其次按时间线顺序）。 */
    fun manualPickableClips(clips: List<ClipEntity>, source: ClipEntity): List<ClipEntity> {
        val sourceKey = sourceKeyOf(source)
        return clips.filter { it.projectId == source.projectId && sourceKeyOf(it) != sourceKey }
            .sortedWith(
                compareByDescending<ClipEntity> { it.includeInEdit }
                    .thenBy { it.timelineOrder }
                    .thenBy { it.id }
            )
    }

    /** 判断某个剪裁/补充引用是否仍被其它片段共享同一源文件（删除引用时据此保护共享源文件）。 */
    fun isSharedByOtherReference(allClips: List<ClipEntity>, clip: ClipEntity): Boolean {
        val path = clip.filePath.trim()
        if (path.isEmpty()) return false
        return allClips.any { it.id != clip.id && it.filePath.trim() == path }
    }

    // ------------------------------------------------------------------
    // 5) 草稿构建 / 校验 / 插入计划
    // ------------------------------------------------------------------

    fun buildDraft(
        projectId: Long,
        clips: List<ClipEntity>,
        line: QuoteLine,
        anchor: QuoteInsertAnchor?,
        candidate: QuoteCandidate,
        rangeStartMs: Long,
        rangeEndMs: Long,
        keywordsInput: String,
        basisLines: List<String> = candidate.basisLines
    ): QuoteInsertDraft {
        val neighbors = anchor?.let { neighborIds(clips, it) } ?: (null to null)
        return QuoteInsertDraft(
            projectId = projectId,
            quoteKey = line.key,
            quoteClipId = line.clipId,
            quoteCueId = line.cueId,
            quoteKind = line.kind,
            quoteSourceStartMs = line.sourceStartMs,
            quoteSourceEndMs = line.sourceEndMs,
            quoteTextZh = line.textZh,
            quoteTextEn = line.textEn,
            quoteDisplayText = line.displayText,
            quoteTimelineStartMs = line.timelineStartMs,
            quoteTimelineEndMs = line.timelineEndMs,
            anchor = anchor,
            candidateClipId = candidate.clipId,
            rangeStartMs = rangeStartMs,
            rangeEndMs = rangeEndMs,
            projectFingerprint = timelineFingerprint(clips),
            previousIncludedClipId = neighbors.first,
            nextIncludedClipId = neighbors.second,
            keywords = parseKeywordInput(keywordsInput),
            matchSources = candidate.matchSources,
            basisLines = basisLines,
            manualCandidate = candidate.manual
        )
    }

    sealed interface QuoteValidation {
        data class Valid(val plan: QuoteInsertPlan) : QuoteValidation
        data class Invalid(val rejection: QuoteRejection) : QuoteValidation
    }

    /**
     * 提交前重新核对：
     * 工程（项目 id / 当前工程）、原话（字幕或片段级文本与时间码）、锁定状态、相邻片段、工程时间线指纹（工程版本）、
     * 插入点（无可靠句尾时必须已选点；句尾必须仍可安全分割）、候选存在与源文件可读、候选范围有效、原话源文件可读。
     */
    fun validateDraft(
        draft: QuoteInsertDraft,
        requestedProjectId: Long?,
        project: com.cuelens.app.data.ProjectEntity?,
        allClips: List<ClipEntity>,
        allCues: List<SubtitleCueEntity>,
        fileReadable: (String) -> Boolean
    ): QuoteValidation {
        if (project == null || project.id != draft.projectId) return QuoteValidation.Invalid(QuoteRejection.PROJECT_MISSING)
        if (requestedProjectId != null && requestedProjectId != draft.projectId) {
            return QuoteValidation.Invalid(QuoteRejection.PROJECT_SWITCHED)
        }
        val projectClips = allClips.filter { it.projectId == project.id }
        val projectCues = allCues.filter { it.projectId == project.id }
        val sourceClip = projectClips.firstOrNull { it.id == draft.quoteClipId }
            ?: return QuoteValidation.Invalid(QuoteRejection.QUOTE_CHANGED)

        // 1) 原话文本 / 时间码核对
        if (draft.quoteKind == QuoteLineKind.TIMED_CUE) {
            val cueId = draft.quoteCueId ?: return QuoteValidation.Invalid(QuoteRejection.QUOTE_CHANGED)
            val cue = projectCues.firstOrNull { it.id == cueId && it.clipId == sourceClip.id && it.projectId == project.id }
                ?: return QuoteValidation.Invalid(QuoteRejection.QUOTE_CHANGED)
            val start = cue.startMs.coerceAtLeast(0L)
            val end = cue.endMs.coerceAtLeast(start)
            val zh = cue.textZh.trim()
            val en = cue.textEn.trim()
            if (start != draft.quoteSourceStartMs || end != draft.quoteSourceEndMs ||
                zh != draft.quoteTextZh || en != draft.quoteTextEn ||
                zh.ifBlank { en } != draft.quoteDisplayText
            ) {
                return QuoteValidation.Invalid(QuoteRejection.QUOTE_CHANGED)
            }
        } else {
            val timedCues = projectCues.filter { it.clipId == sourceClip.id && (it.textZh.isNotBlank() || it.textEn.isNotBlank()) }
            if (timedCues.isNotEmpty()) return QuoteValidation.Invalid(QuoteRejection.QUOTE_CHANGED)
            val text = clipLevelText(sourceClip)
            if (text.display.isBlank() || text.zh != draft.quoteTextZh || text.en != draft.quoteTextEn || text.display != draft.quoteDisplayText) {
                return QuoteValidation.Invalid(QuoteRejection.QUOTE_CHANGED)
            }
        }

        // 2) 原话是否仍在时间线 / 锁定状态
        if (!sourceClip.includeInEdit) return QuoteValidation.Invalid(QuoteRejection.QUOTE_CUT_AWAY)
        if (sourceClip.userLocked) return QuoteValidation.Invalid(QuoteRejection.SOURCE_LOCKED)
        val freshLine = buildLines(projectClips, projectCues).firstOrNull { it.key == draft.quoteKey }
            ?: return QuoteValidation.Invalid(QuoteRejection.QUOTE_CHANGED)
        if (freshLine.kind != draft.quoteKind || freshLine.clipId != draft.quoteClipId) {
            return QuoteValidation.Invalid(QuoteRejection.QUOTE_CHANGED)
        }
        if (freshLine.state != QuoteLineState.IN_TIMELINE) {
            return QuoteValidation.Invalid(QuoteRejection.QUOTE_CUT_AWAY)
        }

        // 3) 插入点（无可靠句尾时必须选点）
        val anchor = draft.anchor ?: return QuoteValidation.Invalid(QuoteRejection.ANCHOR_REQUIRED)
        when (anchor) {
            is QuoteInsertAnchor.SentenceEnd -> {
                val safeEnd = freshLine.splitSourceMs
                if (draft.quoteKind != QuoteLineKind.TIMED_CUE ||
                    anchor.sourceClipId != draft.quoteClipId ||
                    !freshLine.splitPossible || safeEnd == null || anchor.splitSourceMs != safeEnd
                ) {
                    return QuoteValidation.Invalid(QuoteRejection.SENTENCE_END_UNSAFE)
                }
            }
            is QuoteInsertAnchor.AfterClip -> {
                val exists = projectClips.any { it.includeInEdit && it.id == anchor.clipId }
                if (!exists) return QuoteValidation.Invalid(QuoteRejection.ANCHOR_CHANGED)
            }
            QuoteInsertAnchor.TimelineStart, QuoteInsertAnchor.TimelineEnd -> Unit
        }

        // 4) 相邻片段 + 工程时间线指纹（工程版本）
        val freshNeighbors = neighborIds(projectClips, anchor)
        if (freshNeighbors.first != draft.previousIncludedClipId || freshNeighbors.second != draft.nextIncludedClipId) {
            return QuoteValidation.Invalid(QuoteRejection.NEIGHBORS_CHANGED)
        }
        if (timelineFingerprint(projectClips) != draft.projectFingerprint) {
            return QuoteValidation.Invalid(QuoteRejection.PROJECT_CHANGED)
        }

        // 5) 候选存在 / 同源排除 / 媒体可读性 / 有效范围
        val candidate = projectClips.firstOrNull { it.id == draft.candidateClipId }
            ?: return QuoteValidation.Invalid(QuoteRejection.CANDIDATE_MISSING)
        if (candidate.id == sourceClip.id ||
            (sourceClip.filePath.isNotBlank() && candidate.filePath.trim() == sourceClip.filePath.trim())
        ) {
            return QuoteValidation.Invalid(QuoteRejection.CANDIDATE_IS_SOURCE)
        }
        if (candidate.filePath.isBlank() || !fileReadable(candidate.filePath)) {
            return QuoteValidation.Invalid(QuoteRejection.CANDIDATE_UNREADABLE)
        }
        if (candidate.durationMs <= 0L ||
            draft.rangeStartMs < 0L || draft.rangeEndMs > candidate.durationMs ||
            draft.rangeStartMs >= draft.rangeEndMs ||
            draft.rangeEndMs - draft.rangeStartMs < QuoteSemantics.MIN_SPAN_MS
        ) {
            return QuoteValidation.Invalid(QuoteRejection.RANGE_INVALID)
        }

        // 6) 原话源文件可读性
        if (sourceClip.filePath.isBlank() || !fileReadable(sourceClip.filePath)) {
            return QuoteValidation.Invalid(QuoteRejection.SOURCE_UNREADABLE)
        }

        val plan = buildPlan(
            projectClips = projectClips,
            projectCues = projectCues,
            draft = draft,
            anchor = anchor,
            freshLine = freshLine,
            sourceClip = sourceClip,
            candidate = candidate
        )
        return QuoteValidation.Valid(plan)
    }

    /**
     * 分割点微调（±数毫秒）：让「前半段播放时长 + 后半段播放时长 == 原片段播放时长」，
     * 保证变速片段的时长增量与实际试放完全一致；找不到时退回句尾本身。
     */
    fun adjustSplitForDuration(window: SourceWindow, splitMs: Long, speed: Float): Long {
        if (window.durationMs < 2 * QuoteSemantics.MIN_SPAN_MS) return splitMs
        val minSplit = window.startMs + QuoteSemantics.MIN_SPAN_MS
        val maxSplit = window.endMs - QuoteSemantics.MIN_SPAN_MS
        val base = splitMs.coerceIn(minSplit, maxSplit)
        val safeSpeed = speed.coerceIn(0.5f, 2.0f)
        val original = playDurationMs(window.startMs, window.endMs, safeSpeed)
        fun fits(candidate: Long): Boolean =
            playDurationMs(window.startMs, candidate, safeSpeed) + playDurationMs(candidate, window.endMs, safeSpeed) == original
        if (fits(base)) return base
        for (delta in 1L..8L) {
            for (candidate in listOf(base - delta, base + delta)) {
                if (candidate in minSplit..maxSplit && fits(candidate)) return candidate
            }
        }
        return base
    }

    private fun sliceCuesForRange(
        candidate: ClipEntity,
        projectCues: List<SubtitleCueEntity>,
        projectId: Long,
        rangeStartMs: Long,
        rangeEndMs: Long,
        clipId: Long
    ): List<SubtitleCueEntity> {
        val cues = projectCues.filter {
            it.clipId == candidate.id && it.projectId == projectId && (it.textZh.isNotBlank() || it.textEn.isNotBlank())
        }
        return cues.filter { it.endMs > rangeStartMs && it.startMs < rangeEndMs }
            .map {
                it.copy(
                    id = 0L,
                    projectId = projectId,
                    clipId = clipId,
                    startMs = maxOf(it.startMs, rangeStartMs),
                    endMs = minOf(it.endMs, rangeEndMs)
                )
            }
            .filter { it.endMs > it.startMs }
            .sortedWith(compareBy({ it.startMs }, { it.endMs }))
    }

    private fun selectionReasonFor(quoteText: String): String =
        "原话补充画面 ·「${quoteText.replace(Regex("\\s+"), " ").trim().take(20)}」"

    /**
     * 新增裁剪引用（不修改候选原片段）：新 id、独立排序、不绑定分镜槽位；沿用候选的速度 / 音量 / 调色 / 缩放等处理，
     * 复制选中范围内的脱敏框与字幕（源媒体毫秒坐标）；无带时间码字幕的片段级候选沿用其字幕草稿；转场重置为无。
     */
    fun buildReferenceClip(
        candidate: ClipEntity,
        projectCues: List<SubtitleCueEntity>,
        projectId: Long,
        rangeStartMs: Long,
        rangeEndMs: Long,
        timelineOrder: Int,
        quoteText: String,
        forcedId: Long = 0L
    ): ClipEntity {
        val candidateHasTimedCues = projectCues.any {
            it.clipId == candidate.id && it.projectId == projectId && (it.textZh.isNotBlank() || it.textEn.isNotBlank())
        }
        val copiedCues = sliceCuesForRange(candidate, projectCues, projectId, rangeStartMs, rangeEndMs, clipId = 0L)
        return candidate.copy(
            id = forcedId,
            projectId = projectId,
            slotId = null,
            timelineOrder = timelineOrder,
            includeInEdit = true,
            selectionReason = selectionReasonFor(quoteText),
            trimStartMs = rangeStartMs,
            trimEndMs = rangeEndMs,
            subtitleDraft = if (candidateHasTimedCues) copiedCues.firstOrNull()?.textZh.orEmpty() else candidate.subtitleDraft,
            subtitleEn = if (candidateHasTimedCues) copiedCues.firstOrNull()?.textEn.orEmpty() else candidate.subtitleEn,
            transitionType = ClipTransition.NONE.name,
            voiceoverText = "",
            voiceoverPath = "",
            userLocked = false,
            audioFadeInMs = 0L,
            audioFadeOutMs = 0L
        )
    }

    private data class PlannerRow(
        val existing: ClipEntity? = null,
        val isReference: Boolean = false,
        val isRightHalf: Boolean = false
    )

    private fun buildPlan(
        projectClips: List<ClipEntity>,
        projectCues: List<SubtitleCueEntity>,
        draft: QuoteInsertDraft,
        anchor: QuoteInsertAnchor,
        freshLine: QuoteLine,
        sourceClip: ClipEntity,
        candidate: ClipEntity
    ): QuoteInsertPlan {
        val validSourceCues = projectCues.filter {
            it.clipId == sourceClip.id && it.projectId == draft.projectId && (it.textZh.isNotBlank() || it.textEn.isNotBlank())
        }.sortedWith(compareBy({ it.startMs }, { it.endMs }, { it.id }))

        var splitMs: Long? = null
        var leftTemplate: ClipEntity? = null
        var rightTemplate: ClipEntity? = null
        var sourceCuesBefore = emptyList<SubtitleCueEntity>()
        var leftCues = emptyList<SubtitleCueEntity>()
        var rightCues = emptyList<SubtitleCueEntity>()

        if (anchor is QuoteInsertAnchor.SentenceEnd) {
            val window = effectiveWindow(sourceClip) ?: SourceWindow(0L, sourceClip.durationMs.coerceAtLeast(0L))
            val safeSpeed = sourceClip.speed.coerceIn(0.5f, 2.0f)
            val rawSplit = anchor.splitSourceMs
            val adjusted = adjustSplitForDuration(window, rawSplit, safeSpeed)
            splitMs = adjusted
            sourceCuesBefore = validSourceCues
            leftCues = validSourceCues.filter { it.startMs < adjusted }
                .map { it.copy(endMs = it.endMs.coerceAtMost(adjusted)) }
                .filter { it.endMs > it.startMs }
            rightCues = validSourceCues.filter { it.endMs > adjusted }
                .map { it.copy(startMs = it.startMs.coerceAtLeast(adjusted)) }
                .filter { it.endMs > it.startMs }
            val highlightState = SoundHighlightCodec.decode(sourceClip.audioHighlightsJson)
            val leftHighlights = if (highlightState.events.isEmpty()) {
                sourceClip.audioHighlightsJson
            } else {
                SoundHighlightCodec.encode(highlightState.copy(events = highlightState.events.filter { it.midpointMs < adjusted }))
            }
            val rightHighlights = if (highlightState.events.isEmpty()) {
                sourceClip.audioHighlightsJson
            } else {
                SoundHighlightCodec.encode(highlightState.copy(events = highlightState.events.filter { it.midpointMs >= adjusted }))
            }
            leftTemplate = sourceClip.copy(
                trimEndMs = adjusted,
                subtitleDraft = leftCues.firstOrNull()?.textZh ?: sourceClip.subtitleDraft,
                subtitleEn = leftCues.firstOrNull()?.textEn ?: sourceClip.subtitleEn,
                audioHighlightsJson = leftHighlights
            )
            rightTemplate = sourceClip.copy(
                id = 0L,
                timelineOrder = 0,
                trimStartMs = adjusted,
                trimEndMs = window.endMs,
                subtitleDraft = rightCues.firstOrNull()?.textZh ?: if (leftCues.isEmpty()) sourceClip.subtitleDraft else "",
                subtitleEn = rightCues.firstOrNull()?.textEn ?: if (leftCues.isEmpty()) sourceClip.subtitleEn else "",
                voiceoverText = "",
                voiceoverPath = "",
                transitionType = ClipTransition.NONE.name,
                selectionReason = "${sourceClip.selectionReason} · 分割后半段（原话句尾插入）",
                audioHighlightsJson = rightHighlights,
                sensitiveScanJson = "",
                userLocked = false
            )
        } else {
            sourceCuesBefore = validSourceCues
            leftCues = validSourceCues
        }

        // 1) 排序：在「原话句尾（源片段行之后：引用 + 后半段）」或所选剪切点之后插入
        val sortedRows = projectClips.sortedWith(compareBy({ it.timelineOrder }, { it.id })).map { PlannerRow(existing = it) }.toMutableList()
        when (anchor) {
            is QuoteInsertAnchor.SentenceEnd -> {
                val idx = sortedRows.indexOfFirst { it.existing?.id == anchor.sourceClipId }
                val insertAt = if (idx >= 0) idx + 1 else sortedRows.size
                sortedRows.add(insertAt, PlannerRow(isReference = true))
                if (rightTemplate != null) sortedRows.add(insertAt + 1, PlannerRow(isRightHalf = true))
            }
            is QuoteInsertAnchor.AfterClip -> {
                val idx = sortedRows.indexOfFirst { it.existing?.id == anchor.clipId }
                sortedRows.add(if (idx >= 0) idx + 1 else sortedRows.size, PlannerRow(isReference = true))
            }
            QuoteInsertAnchor.TimelineStart -> sortedRows.add(0, PlannerRow(isReference = true))
            QuoteInsertAnchor.TimelineEnd -> sortedRows.add(PlannerRow(isReference = true))
        }

        val updates = mutableListOf<ClipEntity>()
        val updatedById = HashMap<Long, ClipEntity>()
        var referenceOrder = 0
        var rightOrder: Int? = null
        sortedRows.forEachIndexed { index, row ->
            val existing = row.existing
            if (existing != null) {
                var updated = existing
                if (splitMs != null && existing.id == sourceClip.id && leftTemplate != null) updated = leftTemplate
                if (updated.timelineOrder != index) updated = updated.copy(timelineOrder = index)
                if (updated != existing) {
                    updates += updated
                    updatedById[existing.id] = updated
                }
            } else if (row.isReference) {
                referenceOrder = index
            } else if (row.isRightHalf) {
                rightOrder = index
            }
        }

        val newReference = buildReferenceClip(
            candidate = candidate,
            projectCues = projectCues,
            projectId = draft.projectId,
            rangeStartMs = draft.rangeStartMs,
            rangeEndMs = draft.rangeEndMs,
            timelineOrder = referenceOrder,
            quoteText = draft.quoteDisplayText
        )
        val newReferenceCues = sliceCuesForRange(
            candidate = candidate,
            projectCues = projectCues,
            projectId = draft.projectId,
            rangeStartMs = draft.rangeStartMs,
            rangeEndMs = draft.rangeEndMs,
            clipId = 0L
        )
        val sourceRight = rightTemplate?.copy(timelineOrder = rightOrder ?: referenceOrder + 1)

        // 2) 时长：与播放器 / 时间线窗口同口径
        val beforeDuration = totalPlayDurationMs(projectClips)
        val simBase = projectClips.map { updatedById[it.id] ?: it }
        val simExtra = buildList {
            if (sourceRight != null) add(sourceRight.copy(id = TEMP_RIGHT_ID))
            add(newReference.copy(id = TEMP_REFERENCE_ID))
        }
        val simulatedAfter = (simBase + simExtra).sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val afterDuration = totalPlayDurationMs(simulatedAfter)
        val newRefPlayMs = playDurationMs(draft.rangeStartMs, draft.rangeEndMs, newReference.speed)

        return QuoteInsertPlan(
            projectId = draft.projectId,
            draft = draft,
            anchor = anchor,
            splitMs = splitMs,
            sourceLeft = if (splitMs != null) leftTemplate else null,
            sourceRight = sourceRight,
            sourceRightCues = rightCues,
            sourceCuesBefore = sourceCuesBefore,
            sourceCuesAfterLeft = leftCues,
            newReference = newReference,
            newReferenceCues = newReferenceCues,
            existingUpdates = updates,
            beforeClips = projectClips.sortedWith(compareBy({ it.timelineOrder }, { it.id })),
            beforeDurationMs = beforeDuration,
            afterDurationMs = afterDuration,
            incrementMs = afterDuration - beforeDuration,
            newReferencePlayDurationMs = newRefPlayMs
        )
    }

    /** 用临时 id 模拟采用后的完整片段列表（-2 = 分割后半段，-1 = 新增引用），供测试与时长核对。 */
    fun simulatedAfterClips(plan: QuoteInsertPlan): List<ClipEntity> {
        val updatedById = plan.existingUpdates.associateBy { it.id }
        val base = plan.beforeClips.map { updatedById[it.id] ?: it }
        val extra = buildList {
            plan.sourceRight?.let { add(it.copy(id = TEMP_RIGHT_ID)) }
            add(plan.newReference.copy(id = TEMP_REFERENCE_ID))
        }
        return (base + extra).sortedWith(compareBy({ it.timelineOrder }, { it.id }))
    }

    /** 采用后预览计划：前后各约 2 秒（按播放时长计，不足则按实际）+ 选中范围；与提交使用同一分割点微调。 */
    fun buildPreviewPlan(
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity>,
        candidate: ClipEntity,
        quoteText: String,
        anchor: QuoteInsertAnchor,
        rangeStartMs: Long,
        rangeEndMs: Long,
        readableFiles: Set<String>? = null
    ): QuotePreviewPlan {
        val windows = timelineWindows(clips)
        val projectCues = cues.filter { it.projectId == candidate.projectId }
        val selected = buildReferenceClip(
            candidate = candidate,
            projectCues = projectCues,
            projectId = candidate.projectId,
            rangeStartMs = rangeStartMs,
            rangeEndMs = rangeEndMs,
            timelineOrder = 0,
            quoteText = quoteText,
            forcedId = TEMP_REFERENCE_ID
        )
        val notes = mutableListOf<String>()
        var before: ClipEntity? = null
        var after: ClipEntity? = null
        var beforeLabel = "前"
        var afterLabel = "后"

        fun headContext(win: QuoteTimelineWindow): ClipEntity {
            val sourceSpan = (QuoteSemantics.PREVIEW_CONTEXT_MS * win.speed).toLong()
            return win.clip.copy(
                trimStartMs = win.window.startMs,
                trimEndMs = minOf(win.window.endMs, win.window.startMs + sourceSpan),
                transitionType = ClipTransition.NONE.name,
                includeInEdit = true
            )
        }
        fun tailContext(win: QuoteTimelineWindow): ClipEntity {
            val sourceSpan = (QuoteSemantics.PREVIEW_CONTEXT_MS * win.speed).toLong()
            return win.clip.copy(
                trimStartMs = maxOf(win.window.startMs, win.window.endMs - sourceSpan),
                trimEndMs = win.window.endMs,
                transitionType = ClipTransition.NONE.name,
                includeInEdit = true
            )
        }

        when (anchor) {
            is QuoteInsertAnchor.SentenceEnd -> {
                val idx = windows.indexOfFirst { it.clip.id == anchor.sourceClipId }
                if (idx >= 0) {
                    val win = windows[idx]
                    val adjusted = adjustSplitForDuration(win.window, anchor.splitSourceMs, win.speed)
                    val sourceSpan = (QuoteSemantics.PREVIEW_CONTEXT_MS * win.speed).toLong()
                    val src = win.clip
                    before = src.copy(
                        trimStartMs = maxOf(win.window.startMs, adjusted - sourceSpan),
                        trimEndMs = adjusted,
                        transitionType = ClipTransition.NONE.name,
                        includeInEdit = true
                    )
                    after = src.copy(
                        trimStartMs = adjusted,
                        trimEndMs = minOf(win.window.endMs, adjusted + sourceSpan),
                        transitionType = ClipTransition.NONE.name,
                        includeInEdit = true
                    )
                    beforeLabel = "本句收尾"
                    afterLabel = "本句后续"
                }
            }
            is QuoteInsertAnchor.AfterClip -> {
                val idx = windows.indexOfFirst { it.clip.id == anchor.clipId }
                if (idx >= 0) {
                    before = tailContext(windows[idx])
                    windows.getOrNull(idx + 1)?.let { after = headContext(it) }
                }
            }
            QuoteInsertAnchor.TimelineStart -> {
                windows.firstOrNull()?.let { after = headContext(it) }
            }
            QuoteInsertAnchor.TimelineEnd -> {
                windows.lastOrNull()?.let { before = tailContext(it) }
            }
        }

        val beforePlay = before?.let { playDurationMs(it.trimStartMs, it.trimEndMs, it.speed) } ?: 0L
        val selectedPlay = playDurationMs(rangeStartMs, rangeEndMs, candidate.speed)
        val afterPlay = after?.let { playDurationMs(it.trimStartMs, it.trimEndMs, it.speed) } ?: 0L

        if (before == null && after == null) {
            notes += "当前时间线没有可用的前后文，仅试放选中范围。"
        } else {
            if (before != null && beforePlay < QuoteSemantics.PREVIEW_CONTEXT_MS) {
                notes += "前文（$beforeLabel）不足 2 秒，按现有 ${formatSeconds(beforePlay)} 秒试放。"
            }
            if (after != null && afterPlay < QuoteSemantics.PREVIEW_CONTEXT_MS) {
                notes += "后文（$afterLabel）不足 2 秒，按现有 ${formatSeconds(afterPlay)} 秒试放。"
            }
        }
        if (readableFiles != null) {
            val missingContext = listOfNotNull(before, after).filter { it.filePath.isBlank() || it.filePath !in readableFiles }
            if (missingContext.isNotEmpty()) notes += "前后文片段源文件不可读，试放会跳过该段；不影响插入后的时间线记录。"
            if (selected.filePath.isBlank() || selected.filePath !in readableFiles) notes += "候选源文件不可读，无法试放；请换一段或现场补拍。"
        }

        val beforeClip = before
        val afterClip = after
        val sequence = listOfNotNull(beforeClip, selected, afterClip)
        return QuotePreviewPlan(
            beforeClip = beforeClip,
            selectedClip = selected,
            afterClip = afterClip,
            sequence = sequence,
            beforePlayMs = beforePlay,
            selectedPlayMs = selectedPlay,
            afterPlayMs = afterPlay,
            totalPlayMs = beforePlay + selectedPlay + afterPlay,
            notes = notes
        )
    }

    /** 句尾分割后原话前半段 / 后半段各自的字幕草稿：供界面核对（纯展示）。 */
    fun describeSplit(line: QuoteLine, splitMs: Long?): String {
        if (splitMs == null) return "不分割原片段"
        return "原片 ${formatSourceMs(line.sourceStartMs ?: 0L)}–${formatSourceMs(splitMs)} 留在原话前段，" +
            "${formatSourceMs(splitMs)}–${formatSourceMs(line.sourceEndMs ?: splitMs)} 随原话后段保留。"
    }

    // ------------------------------------------------------------------
    // 6) 补拍上下文 / 07 关联
    // ------------------------------------------------------------------

    fun buildReshootContext(
        line: QuoteLine,
        anchor: QuoteInsertAnchor?,
        keywordsInput: String,
        subject: String
    ): QuoteReshootContext {
        val effectiveAnchor = anchor ?: line.defaultSentenceEndAnchor
        return QuoteReshootContext(
            quoteKey = line.key,
            quoteClipId = line.clipId,
            quoteCueId = line.cueId,
            quoteKind = line.kind.name,
            quoteSourceStartMs = line.sourceStartMs,
            quoteSourceEndMs = line.sourceEndMs,
            quoteText = line.displayText,
            quoteTimelineStartMs = line.timelineStartMs,
            quoteTimelineEndMs = line.timelineEndMs,
            anchorKind = effectiveAnchor?.kind(),
            anchorClipId = effectiveAnchor?.anchorClipId(),
            splitSourceMs = effectiveAnchor?.splitMs(),
            keywords = parseKeywordInput(keywordsInput).joinToString(" "),
            subject = subject.trim().take(80)
        )
    }

    /** 把插入计划转成交给 07 复用的原话↔候选关联（需在入库拿到新引用 id 后调用）。 */
    fun buildAssociation(plan: QuoteInsertPlan, insertedClipId: Long, nowMs: Long): QuotePictureAssociation {
        val draft = plan.draft
        return QuotePictureAssociation(
            associationId = "quote-${draft.projectId}-$insertedClipId",
            projectId = draft.projectId,
            insertedClipId = insertedClipId,
            insertedRangeStartMs = draft.rangeStartMs,
            insertedRangeEndMs = draft.rangeEndMs,
            insertedSpeed = plan.newReference.speed,
            durationIncrementMs = plan.incrementMs,
            quoteKey = draft.quoteKey,
            quoteCueId = draft.quoteCueId,
            quoteClipId = draft.quoteClipId,
            quoteKind = draft.quoteKind.name,
            quoteSourceStartMs = draft.quoteSourceStartMs,
            quoteSourceEndMs = draft.quoteSourceEndMs,
            quoteTextZh = draft.quoteTextZh,
            quoteTextEn = draft.quoteTextEn,
            quoteDisplayText = draft.quoteDisplayText,
            quoteTimelineStartMs = draft.quoteTimelineStartMs,
            quoteTimelineEndMs = draft.quoteTimelineEndMs,
            anchorKind = plan.anchor.kind(),
            anchorClipId = plan.anchor.anchorClipId(),
            splitSourceMs = plan.splitMs,
            candidateSourceClipId = draft.candidateClipId,
            candidateFilePath = plan.newReference.filePath,
            candidateRangeStartMs = draft.rangeStartMs,
            candidateRangeEndMs = draft.rangeEndMs,
            candidateSpeed = plan.newReference.speed,
            matchSources = draft.matchSources.joinToString(",") { it.name },
            queryKeywords = draft.keywords.joinToString(" "),
            createdAtMs = nowMs
        )
    }

    /** 补拍返回并确认插入后，补记「原话 ↔ 补拍候选」关联（供 07 复用）。 */
    fun buildReshootAssociation(
        context: QuoteReshootContext,
        projectId: Long,
        candidateClipId: Long,
        candidateRangeStartMs: Long,
        candidateRangeEndMs: Long,
        candidateSpeed: Float,
        durationIncrementMs: Long,
        candidateFilePath: String,
        nowMs: Long
    ): QuotePictureAssociation {
        val quoteKind = runCatching { QuoteLineKind.valueOf(context.quoteKind) }.getOrDefault(QuoteLineKind.TIMED_CUE)
        return QuotePictureAssociation(
            associationId = "quote-reshoot-$projectId-$candidateClipId",
            projectId = projectId,
            insertedClipId = candidateClipId,
            insertedRangeStartMs = candidateRangeStartMs,
            insertedRangeEndMs = candidateRangeEndMs,
            insertedSpeed = candidateSpeed.coerceIn(0.5f, 2.0f),
            durationIncrementMs = durationIncrementMs,
            quoteKey = context.quoteKey,
            quoteCueId = context.quoteCueId,
            quoteClipId = context.quoteClipId,
            quoteKind = quoteKind.name,
            quoteSourceStartMs = context.quoteSourceStartMs,
            quoteSourceEndMs = context.quoteSourceEndMs,
            quoteTextZh = context.quoteText,
            quoteTextEn = "",
            quoteDisplayText = context.quoteText,
            quoteTimelineStartMs = context.quoteTimelineStartMs,
            quoteTimelineEndMs = context.quoteTimelineEndMs,
            anchorKind = "RESHOOT_INSERT",
            anchorClipId = context.anchorClipId ?: context.quoteClipId,
            splitSourceMs = null,
            candidateSourceClipId = candidateClipId,
            candidateFilePath = candidateFilePath,
            candidateRangeStartMs = candidateRangeStartMs,
            candidateRangeEndMs = candidateRangeEndMs,
            candidateSpeed = candidateSpeed.coerceIn(0.5f, 2.0f),
            matchSources = "RESHOOT",
            queryKeywords = context.keywords,
            createdAtMs = nowMs
        )
    }

    // ------------------------------------------------------------------
    // 展示格式
    // ------------------------------------------------------------------

    fun formatSeconds(ms: Long): String = String.format(Locale.US, "%.1f", ms.coerceAtLeast(0L) / 1000f)

    fun formatSourceMs(ms: Long): String = com.cuelens.app.highlight.formatEventTime(ms)

    /** 原话条目的位置说明（界面与测试共用）：「字幕 #12 · 片段 #5 · 源 0:01.2–0:03.0 · 时间线 0:05.4–0:08.2（第 2 段）」。 */
    fun lineLocationLabel(line: QuoteLine): String {
        val head = if (line.isClipLevel) "片段级" else "字幕 #${line.cueId ?: "-"}"
        val source = if (line.isClipLevel) {
            "无时间码（整段 ${formatSourceMs(line.clipEffectiveStartMs)}–${formatSourceMs(line.clipEffectiveEndMs)}）"
        } else {
            "${formatSourceMs(line.sourceStartMs ?: 0L)}–${formatSourceMs(line.sourceEndMs ?: 0L)}"
        }
        val timeline = "时间线 ${formatSourceMs(line.timelineStartMs)}–${formatSourceMs(line.timelineEndMs)}（第 ${line.timelineClipIndex + 1} 段）"
        return "$head · 片段 #${line.clipId} · 源 $source · $timeline"
    }
}
