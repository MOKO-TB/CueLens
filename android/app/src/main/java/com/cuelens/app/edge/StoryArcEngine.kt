package com.cuelens.app.edge

import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.model.ActScorecard
import com.cuelens.app.model.ArcGrade
import com.cuelens.app.model.ArcScoreItem
import com.cuelens.app.model.DirectorNote
import com.cuelens.app.model.DirectorNoteCategory
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.NoteSeverity
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryArcAct
import com.cuelens.app.model.StoryArcClipInput
import com.cuelens.app.model.StoryArcFactInput
import com.cuelens.app.model.StoryArcInput
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.model.StoryArcSlotInput
import com.cuelens.app.model.StoryChapter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 导演笔记 · 叙事结构（故事弧）诊断引擎 —— 纯 Kotlin、离线、确定性启发式（不调用大模型、不分析画面像素）。
 *
 * 输入为时间线启用片段（顺序 / 时长 / 景别 / 槽位 / 口述与字幕 / 入场转场）、章节、事实核对条目、镜头槽位与
 * 配乐 / 音效 / 动效计数；输出四幕分布（开场—铺垫—高潮—收尾）、可解释评分（6 项合计 100 分）与可执行建议。
 *
 * 规则要点（全部可复算，见 docs 与单测）：
 * 1. 四幕边界：章节 ≥ 3 章时按章节锚定——首章开场、末章收尾，中间章中能量最高者为高潮（仅 1 个中间章时在章内
 *    按片段能量拆分为铺垫 / 高潮）；否则按时间比例（开场约前 15%、收尾约后 15%）与片段能量峰值（理想位置约 65%）
 *    推断，峰值早于 45% 时高潮之后的中间段并入收尾，否则并入高潮；
 * 2. 片段能量 = 景别基础分（特写 / 互动 +2、口述 +1、中景 +0.5）+ 情绪词 + 感叹 + 已核对事实 + 入场转场；
 * 3. 情绪词 / 感叹只认口述场记与字幕文本中的确定性词表；事实只认 [FactConflictEngine.isEffectivelyVerified]
 *    口径（待裁决 / 无法判断不计为已核对）；
 * 4. 建议只给方案与可定位 / 补拍入口，从不改动用户时间线；补拍槽位只在「未覆盖的缺口槽位」中按景别匹配。
 */
object StoryArcEngine {

    const val ENGINE_LABEL = "[端侧故事弧规则 v1]"
    const val DISCLAIMER =
        "确定性启发式：仅依据时间线片段的顺序与时长、景别 / 槽位、口述与字幕关键词、章节边界与事实核对状态离线计算；" +
            "不调用大模型、不分析画面像素，结论仅供剪辑参考。建议不会自动改动你的时间线、片段顺序或素材。"

    // 评分权重（合计 100）
    const val MAX_STRUCTURE = 20
    const val MAX_RHYTHM = 20
    const val MAX_OPENING = 15
    const val MAX_CLIMAX = 20
    const val MAX_SHOT = 15
    const val MAX_ENDING = 10

    // 幕比例阈值
    const val OPENING_MIN_SHARE = 0.05f
    const val OPENING_MAX_SHARE = 0.25f
    const val OPENING_LONG_SHARE = 0.30f
    const val BUILD_MIN_SHARE = 0.10f
    const val BUILD_MAX_SHARE_GUIDE = 0.45f
    const val BUILD_MAX_SHARE_DIARY = 0.55f
    const val BUILD_LONG_MARGIN = 0.10f
    const val ENDING_MIN_SHARE = 0.05f
    const val ENDING_MAX_SHARE = 0.25f
    const val ENDING_LONG_SHARE = 0.30f

    // 无章节时的推断参数
    const val OPENING_PREFIX_SHARE = 0.15f
    const val ENDING_SUFFIX_SHARE = 0.15f
    const val IDEAL_CLIMAX_POSITION = 0.65f
    const val MIN_CLIMAX_SHARE = 0.15f
    const val EARLY_PEAK_SHARE = 0.45f
    private const val EPS = 1e-4f

    private val CIRCLED_MARKER = Regex("\\[演示数据]|【演示数据】")

    /**
     * 口述情绪词 / 评价词词表（确定性匹配，长词优先且命中后占位，避免「太好吃」重复计入「好吃」）。
     * 覆盖正向评价、负向评价与感叹 / 强调词；可在单测与说明文档中直接核对。
     */
    val EMOTION_WORDS: List<String> = listOf(
        // 正向评价 / 惊喜
        "太好看了", "太好吃", "太好喝", "太好吃了", "太好喝了", "好喜欢", "太棒了", "绝绝子", "天花板", "赞不绝口",
        "好吃", "好喝", "好看", "好棒", "好香", "超赞", "超值", "超级", "惊艳", "惊喜", "喜欢", "喜爱", "推荐", "不推荐",
        "必点", "必吃", "必去", "必冲", "宝藏", "安利", "种草", "一绝", "无敌", "完美", "满意", "满足", "值得", "划算",
        "治愈", "舒服", "舒适", "放松", "惬意", "开心", "快乐", "兴奋", "激动", "感动", "温暖", "暖心", "可爱", "漂亮",
        "浓郁", "丝滑", "细腻", "新鲜", "地道", "正宗", "回味", "上头", "真香", "绝了", "不错", "点赞", "爱了",
        // 负向评价（同样是情绪信号）
        "难吃", "难喝", "踩雷", "避雷", "踩坑", "失望", "后悔", "糟糕", "太贵", "不值", "差评", "一般般", "有点腻",
        "太咸", "太淡", "不新鲜",
        // 感叹 / 强调
        "哇塞", "哇", "天哪", "天啊", "我的天", "好家伙", "居然", "竟然", "没想到", "真的", "非常", "特别"
    ).sortedByDescending { it.length }

    // ---------------------------------------------------------------------
    // 公开的纯文本工具
    // ---------------------------------------------------------------------

    /** 清洗口述 / 字幕：去掉演示标记、合并空白并去除首尾空白。 */
    fun cleanSpeech(raw: String): String =
        CIRCLED_MARKER.replace(raw, " ").replace(Regex("\\s+"), " ").trim()

    /** 合并同一片段的口述场记与字幕（互相包含时取较长者，避免同一句话被重复计数）。 */
    fun mergedSpeech(clip: StoryArcClipInput): String {
        val voice = cleanSpeech(clip.voiceNote)
        val subtitle = cleanSpeech(clip.subtitleText)
        return when {
            voice.isEmpty() -> subtitle
            subtitle.isEmpty() -> voice
            voice == subtitle || voice.contains(subtitle) -> voice
            subtitle.contains(voice) -> subtitle
            else -> "$voice，$subtitle"
        }
    }

    private val EMOTION_WORDS_BY_FIRST_CHAR: Map<Char, List<String>> = EMOTION_WORDS.groupBy { it.first() }

    /**
     * 从文本中匹配情绪词：从左到右扫描、同位置长词优先，命中后跳过该词（「太好吃」不会重复计入「好吃」），
     * 结果按在文本中出现的先后顺序去重返回。
     */
    fun emotionWords(text: String): List<String> {
        val cleaned = cleanSpeech(text)
        if (cleaned.isEmpty()) return emptyList()
        val hits = LinkedHashSet<String>()
        var cursor = 0
        while (cursor < cleaned.length) {
            val candidates = EMOTION_WORDS_BY_FIRST_CHAR[cleaned[cursor]]
            val matched = candidates?.firstOrNull { cleaned.startsWith(it, cursor) }
            if (matched != null) {
                hits += matched
                cursor += matched.length
            } else {
                cursor++
            }
        }
        return hits.toList()
    }

    /** 感叹号数量（中英文感叹号均计入）。 */
    fun exclamationCount(text: String): Int {
        val cleaned = cleanSpeech(text)
        return cleaned.count { it == '!' || it == '！' }
    }

    /** 片段能量：景别基础分 + 情绪词 + 感叹 + 已核对事实 + 入场转场，下限 0。 */
    fun clipEnergy(clip: StoryArcClipInput, verifiedFactCount: Int): Float {
        val text = mergedSpeech(clip)
        var energy = when (clip.shotType) {
            ShotType.CLOSE_UP -> 2.0f
            ShotType.INTERACTION -> 2.0f
            ShotType.TALKING -> 1.0f
            ShotType.MEDIUM -> 0.5f
            ShotType.WIDE -> 0.0f
            ShotType.TRANSITION -> 0.0f
        }
        energy += emotionWords(text).size.coerceAtMost(3) * 1.0f
        energy += exclamationCount(text).coerceAtMost(2) * 1.0f
        energy += verifiedFactCount.coerceAtMost(2) * 0.75f
        if (clip.entersWithTransition) energy += 0.25f
        return energy.coerceAtLeast(0f)
    }

    /** 进度时间格式（mm:ss / h:mm:ss，四舍五入到秒），与章节时间戳口径一致。 */
    fun clock(ms: Long): String {
        val total = (ms.coerceAtLeast(0L) + 500L) / 1000L
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    // ---------------------------------------------------------------------
    // 入口
    // ---------------------------------------------------------------------

    /** 分析时间线并生成导演笔记报告（纯函数：同一输入必得同一输出）。 */
    fun analyze(input: StoryArcInput): StoryArcReport {
        val clips = input.clips
            .filter { it.durationMs > 0L }
            .sortedWith(compareBy({ it.startMs }, { it.orderIndex }, { it.clipId }))
        if (clips.isEmpty()) {
            return emptyReport(input)
        }
        val totalMs = clips.last().endMs.coerceAtLeast(1L)
        val totalDurationMs = clips.sumOf { it.durationMs }.coerceAtLeast(1L)

        val verifiedFacts = input.facts.filter { FactConflictEngine.isEffectivelyVerified(it.verified, it.conflictState) }
        val pendingFacts = input.facts.filter { it.conflictState == FactConflictState.PENDING }
        val undeterminedFacts = input.facts.filter { it.conflictState == FactConflictState.UNDETERMINED }
        val plainUnverifiedFacts = input.facts.filter {
            !FactConflictEngine.isEffectivelyVerified(it.verified, it.conflictState) &&
                it.conflictState != FactConflictState.PENDING
        }

        val states = clips.map { clip ->
            val speech = mergedSpeech(clip)
            val emotions = emotionWords(speech)
            val exclamations = exclamationCount(speech)
            val clipVerified = verifiedFacts.filter { it.sourceClipId == clip.clipId || it.visualClipId == clip.clipId }
            ClipState(
                clip = clip,
                speech = speech,
                emotions = emotions,
                exclamations = exclamations,
                energy = clipEnergy(clip, clipVerified.size)
            )
        }

        // 未覆盖的缺口槽位（与拍后缺口报告口径一致：启用且可用、绑定槽位的片段才算覆盖该槽位）
        val slotIds = input.slots.map { it.slotId }.toSet()
        val coveredSlotIds = clips
            .filter { it.usable && it.slotId != null && it.slotId in slotIds }
            .mapNotNull { it.slotId }
            .toSet()
        val uncoveredSlots = input.slots
            .filter { it.slotId !in coveredSlotIds }
            .sortedWith(compareBy({ it.orderIndex }, { it.slotId }))

        val partition = computeActs(input, clips, states, totalMs, totalDurationMs)
        val a = Analysis(
            input = input,
            clips = clips,
            states = states,
            acts = partition.acts,
            actsAnchoredByChapters = partition.anchored,
            endingFoldedFromClimax = partition.endingFoldedFromClimax,
            inferenceNote = partition.note,
            totalMs = totalMs,
            totalDurationMs = totalDurationMs,
            verifiedFacts = verifiedFacts,
            pendingFacts = pendingFacts,
            undeterminedFacts = undeterminedFacts,
            plainUnverifiedFacts = plainUnverifiedFacts,
            uncoveredSlots = uncoveredSlots
        )

        val actCards = buildActCards(a)
        val shares = actCards.associate { it.act to (it.durationMs.toFloat() / totalDurationMs) }
        val scoreItems = buildScoreItems(a, shares)
        val score = scoreItems.sumOf { it.earned }.coerceIn(0, 100)
        val grade = ArcGrade.fromScore(score)
        val notes = buildNotes(a, shares).sortedBy { it.severity.rank }
        val highlights = buildHighlights(a)
        val headline = buildHeadline(a, grade, score, notes)

        return StoryArcReport(
            engineLabel = ENGINE_LABEL,
            disclaimer = DISCLAIMER,
            isHeuristic = true,
            isDemoData = input.isDemoData,
            totalDurationMs = totalDurationMs,
            clipCount = clips.size,
            score = score,
            grade = grade,
            headline = headline,
            acts = actCards,
            scoreItems = scoreItems,
            notes = notes,
            highlights = highlights,
            chaptersAnchored = partition.anchored,
            chapterCount = if (partition.anchored) partition.usedChapterCount else 0,
            inferenceNote = partition.note
        )
    }

    // ---------------------------------------------------------------------
    // 内部数据结构
    // ---------------------------------------------------------------------

    private class ClipState(
        val clip: StoryArcClipInput,
        val speech: String,
        val emotions: List<String>,
        val exclamations: Int,
        val energy: Float
    )

    private class Partition(
        val acts: List<StoryArcAct>,
        val anchored: Boolean,
        val note: String,
        val usedChapterCount: Int = 0,
        /** 高潮之后的段落被并入了收尾（回落段 / 高潮后章节）。 */
        val endingFoldedFromClimax: Boolean = false
    )

    private class Analysis(
        val input: StoryArcInput,
        val clips: List<StoryArcClipInput>,
        val states: List<ClipState>,
        val acts: List<StoryArcAct>,
        val actsAnchoredByChapters: Boolean,
        val endingFoldedFromClimax: Boolean,
        val inferenceNote: String,
        val totalMs: Long,
        val totalDurationMs: Long,
        val verifiedFacts: List<StoryArcFactInput>,
        val pendingFacts: List<StoryArcFactInput>,
        val undeterminedFacts: List<StoryArcFactInput>,
        val plainUnverifiedFacts: List<StoryArcFactInput>,
        val uncoveredSlots: List<StoryArcSlotInput>
    ) {
        val n: Int get() = clips.size

        fun indicesOf(act: StoryArcAct): List<Int> = clips.indices.filter { acts[it] == act }

        fun clipIdsOf(indices: List<Int>): Set<Long> = indices.map { clips[it].clipId }.toSet()

        fun labelOf(idx: Int): String {
            val c = clips[idx]
            return "第 ${idx + 1} 段 · ${c.shotType.label}（${clock(c.startMs)}–${clock(c.endMs)}）"
        }

        fun rangeLabel(indices: List<Int>): String = when {
            indices.isEmpty() -> "无片段"
            indices.size == 1 -> "第 ${indices.first() + 1} 段"
            else -> "第 ${indices.first() + 1}–${indices.last() + 1} 段"
        }

        fun energyRate(indices: List<Int>): Float {
            if (indices.isEmpty()) return 0f
            val seconds = indices.sumOf { clips[it].durationMs } / 1000f
            if (seconds <= 0f) return 0f
            return indices.sumOf { states[it].energy.toDouble() }.toFloat() / seconds
        }

        fun pickPeak(candidates: List<Int>): Int? {
            if (candidates.isEmpty()) return null
            val total = totalMs.coerceAtLeast(1L).toFloat()
            return candidates.maxWithOrNull(
                compareBy<Int> { states[it].energy }
                    .thenBy { -abs(((clips[it].startMs + clips[it].endMs) / 2f) / total - IDEAL_CLIMAX_POSITION) }
                    .thenBy { clips[it].startMs }
            )
        }
    }

    // ---------------------------------------------------------------------
    // 四幕划分
    // ---------------------------------------------------------------------

    private fun computeActs(
        input: StoryArcInput,
        clips: List<StoryArcClipInput>,
        states: List<ClipState>,
        totalMs: Long,
        totalDurationMs: Long
    ): Partition {
        val n = clips.size
        val midpoints = clips.map { (it.startMs + it.endMs) / 2L }
        val chs = input.chapters.filter { it.endMs > it.startMs }.sortedBy { it.startMs }
        if (chs.size >= 3) {
            val openingEnd = chs.first().endMs
            val endingStart = chs.last().startMs
            if (openingEnd < endingStart) {
                val middle = chs.subList(1, chs.size - 1)
                val climaxStart: Long
                val climaxEnd: Long
                val note: String
                var foldedFromClimax = false
                if (middle.size == 1) {
                    val ch = middle.first()
                    val members = clips.indices.filter { midpoints[it] >= ch.startMs && midpoints[it] < ch.endMs }
                    val peak = peakOf(members, clips, states, totalMs)
                    climaxStart = peak?.let { clips[it].startMs } ?: ch.startMs
                    climaxEnd = ch.endMs
                    note = "已按 ${chs.size} 个章节锚定四幕：首章为开场、末章为收尾，中间章「${ch.title}」按片段能量拆分为铺垫与高潮" +
                        (peak?.let { "（高潮起于第 ${it + 1} 段）" } ?: "（章内无片段，按章边界切分）") + "。"
                } else {
                    data class ChapterCandidate(val order: Int, val chapter: StoryChapter, val energy: Float)
                    val candidates = middle.mapIndexed { order, ch ->
                        val members = clips.indices.filter { midpoints[it] >= ch.startMs && midpoints[it] < ch.endMs }
                        ChapterCandidate(order, ch, members.sumOf { states[it].energy.toDouble() }.toFloat())
                    }
                    val peak = candidates.maxWithOrNull(compareBy<ChapterCandidate> { it.energy }.thenBy { it.order })!!
                    climaxStart = peak.chapter.startMs
                    climaxEnd = peak.chapter.endMs
                    foldedFromClimax = peak.order < middle.lastIndex
                    note = "已按 ${chs.size} 个章节锚定四幕：首章为开场、末章为收尾，中间章中能量最高的「${peak.chapter.title}」为高潮，之前为铺垫、之后并入收尾。"
                }
                val acts = clips.indices.map { i ->
                    val mid = midpoints[i]
                    when {
                        mid < openingEnd -> StoryArcAct.OPENING
                        mid >= endingStart -> StoryArcAct.ENDING
                        mid < climaxStart -> StoryArcAct.BUILD
                        mid < climaxEnd -> StoryArcAct.CLIMAX
                        else -> StoryArcAct.ENDING
                    }
                }.toMutableList()
                enforceOpeningAndEnding(acts)
                return Partition(acts, anchored = true, note = note, usedChapterCount = chs.size, endingFoldedFromClimax = foldedFromClimax)
            }
        }

        // 无可用章节（或章节不足 3 章 / 边界异常）：按时间比例与能量峰值推断
        val fallbackNote = fallbackInferenceNote(chs.size)
        val acts = MutableList(n) { StoryArcAct.BUILD }
        if (n == 1) {
            acts[0] = StoryArcAct.OPENING
            return Partition(acts, anchored = false, note = fallbackNote)
        }
        // 开场：首段 + 起点落在前 15% 的后续片段（n ≥ 3 时至少给中段与收尾各留 1 段）
        var openingCount = 1
        val maxOpening = if (n >= 3) n - 2 else n - 1
        while (openingCount < maxOpening && clips[openingCount].startMs < totalMs * OPENING_PREFIX_SHARE) {
            openingCount++
        }
        // 收尾：末段 + 终点落在后 15% 的片段（n ≥ 3 时至少给中段留 1 段）
        var endingStartIdx = n - 1
        val minEndingIdx = if (n >= 3) openingCount + 1 else openingCount
        while (endingStartIdx - 1 >= minEndingIdx && clips[endingStartIdx - 1].endMs > totalMs * (1f - ENDING_SUFFIX_SHARE)) {
            endingStartIdx--
        }
        for (i in 0 until openingCount) acts[i] = StoryArcAct.OPENING
        for (i in endingStartIdx until n) acts[i] = StoryArcAct.ENDING
        val middle = (openingCount until endingStartIdx).toList()
        if (middle.isNotEmpty()) {
            val peakIdx = peakOf(middle, clips, states, totalMs)!!
            acts[peakIdx] = StoryArcAct.CLIMAX
            val peakStartShare = clips[peakIdx].startMs.toFloat() / totalMs.toFloat()
            val climaxLimitMs = (totalDurationMs * MIN_CLIMAX_SHARE).toLong().coerceAtLeast(1L)
            var climaxDuration = clips[peakIdx].durationMs
            var cursor = peakIdx + 1
            while (cursor < endingStartIdx && climaxDuration < climaxLimitMs) {
                acts[cursor] = StoryArcAct.CLIMAX
                climaxDuration += clips[cursor].durationMs
                cursor++
            }
            // 峰值出现早于全片 45%：其后仍未归入高潮的中间段并入收尾（回落段）；否则并入高潮
            val trailingAct = if (peakStartShare < EARLY_PEAK_SHARE) StoryArcAct.ENDING else StoryArcAct.CLIMAX
            for (k in cursor until endingStartIdx) acts[k] = trailingAct
            val folded = trailingAct == StoryArcAct.ENDING && cursor < endingStartIdx
            return Partition(acts, anchored = false, note = fallbackNote, endingFoldedFromClimax = folded)
        }
        return Partition(acts, anchored = false, note = fallbackNote)
    }

    private fun peakOf(
        candidates: List<Int>,
        clips: List<StoryArcClipInput>,
        states: List<ClipState>,
        totalMs: Long
    ): Int? {
        if (candidates.isEmpty()) return null
        val total = totalMs.coerceAtLeast(1L).toFloat()
        return candidates.maxWithOrNull(
            compareBy<Int> { states[it].energy }
                .thenBy { -abs(((clips[it].startMs + clips[it].endMs) / 2f) / total - IDEAL_CLIMAX_POSITION) }
                .thenBy { clips[it].startMs }
        )
    }

    /** 章节锚定时若首 / 末幕没有片段（例如章节边界落在片段内部），把首段 / 末段归入开场 / 收尾，保证四幕首尾成立。 */
    private fun enforceOpeningAndEnding(acts: MutableList<StoryArcAct>) {
        if (acts.isEmpty()) return
        if (StoryArcAct.OPENING !in acts) acts[0] = StoryArcAct.OPENING
        if (StoryArcAct.ENDING !in acts) acts[acts.lastIndex] = StoryArcAct.ENDING
    }

    private fun fallbackInferenceNote(validChapterCount: Int): String {
        val reason = if (validChapterCount == 0) "尚未生成章节" else "有效章节不足 3 章"
        return "${reason}：按时间比例（开场约前 15%、收尾约后 15%）与片段能量峰值（理想高潮位置约 65%）推断四幕。"
    }

    private fun emptyReport(input: StoryArcInput): StoryArcReport {
        val cards = StoryArcAct.ORDER.map { act -> ActScorecard(act = act, startMs = 0L, endMs = 0L, durationMs = 0L, sharePercent = 0, summary = "无片段") }
        return StoryArcReport(
            engineLabel = ENGINE_LABEL,
            disclaimer = DISCLAIMER,
            isHeuristic = true,
            isDemoData = input.isDemoData,
            totalDurationMs = 0L,
            clipCount = 0,
            score = 0,
            grade = ArcGrade.LOOSE,
            headline = "当前时间线没有启用的片段，无法诊断叙事结构：请先在剪辑台启用片段，或到取景页补拍。",
            acts = cards,
            scoreItems = emptyList(),
            notes = emptyList(),
            highlights = emptyList(),
            chaptersAnchored = false,
            chapterCount = 0,
            inferenceNote = "无可用片段"
        )
    }

    // ---------------------------------------------------------------------
    // 幕卡
    // ---------------------------------------------------------------------

    private fun buildActCards(a: Analysis): List<ActScorecard> = StoryArcAct.ORDER.map { act ->
        val idxs = a.indicesOf(act)
        if (idxs.isEmpty()) {
            ActScorecard(act = act, startMs = 0L, endMs = 0L, durationMs = 0L, sharePercent = 0, summary = "无片段")
        } else {
            val members = idxs.map { a.clips[it] }
            val duration = members.sumOf { it.durationMs }
            val shots = members.map { it.shotType }.distinct()
            val emotions = idxs.sumOf { a.states[it].emotions.size }
            val exclamations = idxs.sumOf { a.states[it].exclamations }
            val ids = a.clipIdsOf(idxs)
            val verifiedHere = a.verifiedFacts.count { it.sourceClipId in ids || it.visualClipId in ids }
            val transitions = idxs.count { a.clips[it].entersWithTransition || a.clips[it].shotType == ShotType.TRANSITION }
            val hasSpeech = idxs.any { a.states[it].speech.isNotBlank() }
            val energy = idxs.sumOf { a.states[it].energy.toDouble() }.toFloat()
            val summary = buildString {
                append(members.size).append(" 段 · ")
                append(shots.joinToString("/") { it.label.substringBefore('/') })
                var hasSignal = false
                if (emotions > 0) { append(" · 情绪词 ").append(emotions).append(" 处"); hasSignal = true }
                if (exclamations > 0) { append(" · 感叹 ").append(exclamations).append(" 处"); hasSignal = true }
                if (verifiedHere > 0) { append(" · 已核对事实 ").append(verifiedHere).append(" 项"); hasSignal = true }
                if (transitions > 0) { append(" · 转场/节拍 ").append(transitions).append(" 处"); hasSignal = true }
                if (!hasSignal && !hasSpeech) append(" · 无口述/情绪/事实信号")
            }
            ActScorecard(
                act = act,
                startMs = members.first().startMs,
                endMs = members.last().endMs,
                durationMs = duration,
                sharePercent = (duration * 100f / a.totalDurationMs).roundToInt(),
                clipIds = members.map { it.clipId },
                clipNumbers = idxs.map { it + 1 },
                clipCount = members.size,
                shotTypes = shots,
                energy = energy,
                emotionWordCount = emotions,
                exclamationCount = exclamations,
                verifiedFactCount = verifiedHere,
                transitionCount = transitions,
                hasSpeech = hasSpeech,
                summary = summary
            )
        }
    }

    // ---------------------------------------------------------------------
    // 评分（6 项，合计 100）
    // ---------------------------------------------------------------------

    private fun buildScoreItems(
        a: Analysis,
        shares: Map<StoryArcAct, Float>
    ): List<ArcScoreItem> {
        val openIdx = a.indicesOf(StoryArcAct.OPENING)
        val buildIdx = a.indicesOf(StoryArcAct.BUILD)
        val clxIdx = a.indicesOf(StoryArcAct.CLIMAX)
        val endIdx = a.indicesOf(StoryArcAct.ENDING)
        val style = a.input.style

        // 1) 结构完整（20）：每幕有片段 5 分
        val structureEarned = StoryArcAct.ORDER.count { a.indicesOf(it).isNotEmpty() } * 5
        val structureDetail = StoryArcAct.ORDER.joinToString(" · ") { act ->
            val count = a.indicesOf(act).size
            "${act.label} ${if (count > 0) "✓ $count 段" else "缺失"}"
        }

        // 2) 幕比例与节奏（20）：开场 5 + 铺垫 10 + 收尾 5
        val openShare = shares[StoryArcAct.OPENING] ?: 0f
        val buildShare = shares[StoryArcAct.BUILD] ?: 0f
        val endShare = shares[StoryArcAct.ENDING] ?: 0f
        val openPts = when {
            openIdx.isEmpty() -> 0
            openShare < OPENING_MIN_SHARE - EPS -> 3
            openShare <= OPENING_MAX_SHARE + EPS -> 5
            openShare <= OPENING_LONG_SHARE + EPS -> 3
            else -> 1
        }
        val buildFullMax = if (style == NarrativeStyle.DIARY) BUILD_MAX_SHARE_DIARY else BUILD_MAX_SHARE_GUIDE
        val buildTooLong = buildFullMax + BUILD_LONG_MARGIN
        val buildPts = when {
            buildIdx.isEmpty() -> 0
            buildShare < BUILD_MIN_SHARE - EPS -> 3
            buildShare <= buildFullMax + EPS -> 10
            buildShare <= buildTooLong + EPS -> 6
            else -> 2
        }
        val endPts = when {
            endIdx.isEmpty() -> 0
            endShare < ENDING_MIN_SHARE - EPS -> 3
            endShare <= ENDING_MAX_SHARE + EPS -> 5
            endShare <= ENDING_LONG_SHARE + EPS -> 3
            else -> 1
        }
        val rhythmEarned = openPts + buildPts + endPts
        val rhythmDetail = "开场 ${pct(openShare)}（$openPts/5）· 铺垫 ${pct(buildShare)}（$buildPts/10，建议 ≤ ${pct(buildFullMax)}）· 收尾 ${pct(endShare)}（$endPts/5）"

        // 3) 开场抓力（15）：视觉钩子 5 + 口述钩子 5（普通口述 2）+ 已核对事实 3 + 时长 2
        val openIds = a.clipIdsOf(openIdx)
        val hasVisualHook = openIdx.any { a.clips[it].shotType == ShotType.CLOSE_UP || a.clips[it].shotType == ShotType.INTERACTION }
        val hasEmotionHook = openIdx.any { a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0 }
        val hasPlainSpeech = openIdx.any { a.states[it].speech.isNotBlank() }
        val hasVerifiedFactInOpening = a.verifiedFacts.any { it.sourceClipId in openIds || it.visualClipId in openIds }
        val openVisualPts = if (hasVisualHook) 5 else 0
        val openSpeechPts = when {
            hasEmotionHook -> 5
            hasPlainSpeech -> 2
            else -> 0
        }
        val openFactPts = if (hasVerifiedFactInOpening) 3 else 0
        val openSharePts = if (openIdx.isNotEmpty() && openShare >= OPENING_MIN_SHARE - EPS && openShare <= 0.20f + EPS) 2 else 0
        val openingEarned = (openVisualPts + openSpeechPts + openFactPts + openSharePts).coerceAtMost(MAX_OPENING)
        val openingDetail = "视觉钩子 $openVisualPts/5 · 口述钩子 $openSpeechPts/5 · 已核对事实 $openFactPts/3 · 开场时长 $openSharePts/2"

        // 4) 高潮强度（20）：爆点 8 + 景别冲击 6 + 能量爬升 6（无铺垫可比 3）
        val clxIds = a.clipIdsOf(clxIdx)
        val climaxHasBurst = clxIdx.isNotEmpty() && (
            clxIdx.any { a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0 } ||
                a.verifiedFacts.any { it.sourceClipId in clxIds || it.visualClipId in clxIds }
            )
        val climaxHasImpact = clxIdx.any { a.clips[it].shotType == ShotType.CLOSE_UP || a.clips[it].shotType == ShotType.INTERACTION }
        val climaxRate = a.energyRate(clxIdx)
        val buildRate = a.energyRate(buildIdx)
        val risingPts = when {
            clxIdx.isEmpty() -> 0
            buildIdx.isEmpty() -> 3
            climaxRate > buildRate + 0.02f -> 6
            else -> 0
        }
        val climaxEarned = (if (climaxHasBurst) 8 else 0) + (if (climaxHasImpact) 6 else 0) + risingPts
        val climaxDetail = "爆点（情绪/感叹/已核对事实）${if (climaxHasBurst) 8 else 0}/8 · 景别冲击（特写/互动）${if (climaxHasImpact) 6 else 0}/6 · " +
            "能量爬升 $risingPts/6（高潮 ${fmtRate(climaxRate)} vs 铺垫 ${fmtRate(buildRate)}）"

        // 5) 景别多样与人物互动（15）：景别 7 + 互动 4 + 转场/节拍 4
        val distinctShots = a.clips.map { it.shotType }.distinct()
        val diversityPts = when {
            distinctShots.size >= 4 -> 7
            distinctShots.size == 3 -> 5
            distinctShots.size == 2 -> 3
            else -> 1
        }
        val hasInteraction = ShotType.INTERACTION in distinctShots
        val interactionPts = if (hasInteraction) 4 else 0
        val transitionCues = a.clips.count { it.entersWithTransition || it.shotType == ShotType.TRANSITION }
        val transitionPts = when {
            transitionCues >= 2 -> 2
            transitionCues == 1 -> 1
            else -> 0
        }
        val bgmPts = if (a.input.hasBgm) 1 else 0
        val extrasPts = if (a.input.sfxCount + a.input.motionCount > 0) 1 else 0
        val beatPts = transitionPts + bgmPts + extrasPts
        val shotEarned = diversityPts + interactionPts + beatPts
        val shotDetail = "景别 ${distinctShots.size} 种 +$diversityPts/7 · 人物互动 +$interactionPts/4 · 转场/节拍 +$beatPts/4" +
            "（转场信号 $transitionCues 处、配乐${if (a.input.hasBgm) "有" else "无"}、音效/动效 ${a.input.sfxCount + a.input.motionCount} 个）"

        // 6) 收尾落点（10）：情绪落点 5 + 信息/总结落点 3 + 占比 2
        val endIds = a.clipIdsOf(endIdx)
        val endingHasEmotion = endIdx.any { a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0 }
        val endingHasVerifiedFact = a.verifiedFacts.any { it.sourceClipId in endIds || it.visualClipId in endIds }
        val endingHasSpeech = endIdx.any { a.states[it].speech.isNotBlank() }
        val endingHasAnchor = endingHasVerifiedFact || endingHasSpeech
        val endSharePts = if (endIdx.isNotEmpty() && endShare >= ENDING_MIN_SHARE - EPS && endShare <= ENDING_MAX_SHARE + EPS) 2 else 0
        val endingEarned = (if (endingHasEmotion) 5 else 0) + (if (endingHasAnchor) 3 else 0) + endSharePts
        val endingDetail = "情绪落点 ${if (endingHasEmotion) 5 else 0}/5 · 信息/总结落点 ${if (endingHasAnchor) 3 else 0}/3 · 收尾占比 $endSharePts/2"

        return listOf(
            ArcScoreItem("structure", "结构完整", structureEarned, MAX_STRUCTURE, structureDetail),
            ArcScoreItem("rhythm", "幕比例与节奏", rhythmEarned, MAX_RHYTHM, rhythmDetail),
            ArcScoreItem("opening", "开场抓力", openingEarned, MAX_OPENING, openingDetail),
            ArcScoreItem("climax", "高潮强度", climaxEarned.coerceAtMost(MAX_CLIMAX), MAX_CLIMAX, climaxDetail),
            ArcScoreItem("shot", "景别多样与人物互动", shotEarned, MAX_SHOT, shotDetail),
            ArcScoreItem("ending", "收尾落点", endingEarned, MAX_ENDING, endingDetail)
        )
    }

    // ---------------------------------------------------------------------
    // 建议规则
    // ---------------------------------------------------------------------

    private fun buildNotes(a: Analysis, shares: Map<StoryArcAct, Float>): List<DirectorNote> {
        val notes = ArrayList<DirectorNote>()
        val style = a.input.style
        val openIdx = a.indicesOf(StoryArcAct.OPENING)
        val buildIdx = a.indicesOf(StoryArcAct.BUILD)
        val clxIdx = a.indicesOf(StoryArcAct.CLIMAX)
        val endIdx = a.indicesOf(StoryArcAct.ENDING)
        val openShare = shares[StoryArcAct.OPENING] ?: 0f
        val buildShare = shares[StoryArcAct.BUILD] ?: 0f
        val endShare = shares[StoryArcAct.ENDING] ?: 0f
        val openIds = a.clipIdsOf(openIdx)
        val clxIds = a.clipIdsOf(clxIdx)
        val endIds = a.clipIdsOf(endIdx)
        val allShots = a.clips.map { it.shotType }.distinct()
        val hasInteraction = ShotType.INTERACTION in allShots
        val hasCloseUp = ShotType.CLOSE_UP in allShots

        // 视觉钩子候选：片头之外已有的特写 / 人物互动镜头（优先能量高者）
        val hookCandidates = a.clips.indices.filter {
            it !in openIdx && (a.clips[it].shotType == ShotType.CLOSE_UP || a.clips[it].shotType == ShotType.INTERACTION)
        }
        val hookCandidate = hookCandidates.maxWithOrNull(
            compareBy<Int> { a.states[it].energy }
                .thenBy { if (a.clips[it].shotType == ShotType.CLOSE_UP) 1 else 0 }
                .thenBy { -it }
        )

        // ---------- 节奏 ----------
        if (openIdx.isNotEmpty() && openShare > OPENING_LONG_SHARE + EPS) {
            val target = openIdx.maxByOrNull { a.clips[it].durationMs }!!
            notes += DirectorNote(
                id = "opening_long",
                severity = NoteSeverity.HIGH,
                category = DirectorNoteCategory.RHYTHM,
                act = StoryArcAct.OPENING,
                title = "开场过长",
                evidence = "开场占全片 ${pct(openShare)}（${clock(a.clips[openIdx.first()].startMs)}–${clock(a.clips[openIdx.last()].endMs)}，${openIdx.size} 段），超过 ${pct(OPENING_LONG_SHARE)} 建议上限。",
                suggestion = "把开场压缩到 15% 以内：保留 1 段建立镜头后尽快进入主体，把特写 / 口播钩子提前；开场中信息量低的段落可裁剪或后移。",
                replaceHint = "开场中时长最长的是 ${a.labelOf(target)}，可优先裁剪或后移这一段，只保留必要的环境交代。"
            ).withTarget(a, target)
        }
        val buildFullMax = if (style == NarrativeStyle.DIARY) BUILD_MAX_SHARE_DIARY else BUILD_MAX_SHARE_GUIDE
        val buildTooLong = buildFullMax + BUILD_LONG_MARGIN
        if (buildIdx.isNotEmpty() && buildShare > buildTooLong + EPS) {
            val target = buildIdx.maxByOrNull { a.clips[it].durationMs }!!
            notes += DirectorNote(
                id = "build_long",
                severity = NoteSeverity.HIGH,
                category = DirectorNoteCategory.RHYTHM,
                act = StoryArcAct.BUILD,
                title = "铺垫过长",
                evidence = "铺垫占全片 ${pct(buildShare)}（${clock(a.clips[buildIdx.first()].startMs)}–${clock(a.clips[buildIdx.last()].endMs)}，${buildIdx.size} 段），超过${style.displayName}建议上限 ${pct(buildTooLong)}（理想 ≤ ${pct(buildFullMax)}）。",
                suggestion = "把铺垫压到 ${pct(buildFullMax)} 以内：保留推动信息或情绪升级的 1–2 段，其余精简或后移；让高潮落在全片 55%–85% 处，避免头重脚轻。",
                replaceHint = "铺垫中时长最长的是 ${a.labelOf(target)}，可优先精简这一段（例如只保留最有信息量的一半，用硬切进入下一段）。"
            ).withTarget(a, target)
        }
        if (a.n >= 3 && buildShare < BUILD_MIN_SHARE - EPS) {
            val target = clxIdx.firstOrNull() ?: endIdx.firstOrNull() ?: 0
            val base = DirectorNote(
                id = "build_short",
                severity = NoteSeverity.MEDIUM,
                category = DirectorNoteCategory.RHYTHM,
                act = StoryArcAct.BUILD,
                title = if (buildIdx.isEmpty()) "铺垫缺失" else "铺垫过短",
                evidence = if (buildIdx.isEmpty()) {
                    "四幕中缺少铺垫段：开场之后直接进入${if (clxIdx.isNotEmpty()) "高潮" else "收尾"}，情绪与信息缺少递进。"
                } else {
                    "铺垫仅占全片 ${pct(buildShare)}（${a.rangeLabel(buildIdx)}），低于 10% 建议下限，高潮来得偏突然。"
                },
                suggestion = "在高潮前补 1–2 段铺垫（中景交代人物 / 环境，或一句口播说明来意），让高潮有对比；也可把现有最长的一段拆出前半作为铺垫。",
                replaceHint = "可在 ${a.labelOf(target)} 之前插入铺垫镜头，或把该段前半作为铺垫。"
            ).withTarget(a, target)
            notes += withReshoot(
                base, a, ShotType.MEDIUM, "补拍铺垫中景 / 口播",
                "补拍 3–5 秒中景或口播铺垫：交代人物、地点或接下来要做什么，再进入高潮。"
            )
        }
        if (endIdx.isNotEmpty() && endShare > ENDING_LONG_SHARE + EPS) {
            val target = endIdx.maxByOrNull { a.clips[it].durationMs }!!
            val afterClimax = a.endingFoldedFromClimax
            notes += DirectorNote(
                id = "ending_long",
                severity = NoteSeverity.MEDIUM,
                category = DirectorNoteCategory.RHYTHM,
                act = StoryArcAct.ENDING,
                title = if (afterClimax) "收尾过长（含高潮后的回落段）" else "收尾过长",
                evidence = "收尾占全片 ${pct(endShare)}（${a.rangeLabel(endIdx)}，${clock(a.clips[endIdx.first()].startMs)}–${clock(a.clips[endIdx.last()].endMs)}），超过 ${pct(ENDING_LONG_SHARE)} 建议上限，容易拖慢结尾节奏。" +
                    if (afterClimax) "高潮在第 ${clxIdx.first() + 1} 段已开始，之后的段落都并入了收尾。" else "",
                suggestion = "把收尾压到 25% 以内：保留情绪或信息落点 1 段即可，其余尾部镜头前移或精简；若能量峰值出现较早，可把峰值段落移到全片 55%–85% 的高潮位置。",
                replaceHint = "收尾中时长最长的是 ${a.labelOf(target)}，可优先精简这一段。"
            ).withTarget(a, target)
        }
        if (endIdx.isNotEmpty() && endShare < ENDING_MIN_SHARE - EPS) {
            val target = endIdx.first()
            notes += DirectorNote(
                id = "ending_short",
                severity = NoteSeverity.LOW,
                category = DirectorNoteCategory.RHYTHM,
                act = StoryArcAct.ENDING,
                title = "收尾偏短",
                evidence = "收尾仅占全片 ${pct(endShare)}（${a.rangeLabel(endIdx)}），低于 5% 建议下限，情绪或信息落点来不及展开。",
                suggestion = "给收尾留出 1 段 2 秒以上的余韵：一句真实感受、一个定格或一个回望镜头，让结尾更完整。",
                replaceHint = "可在 ${a.labelOf(target)} 之后延长 1–2 秒定格，或补拍一段收尾镜头。"
            ).withTarget(a, target)
        }

        // ---------- 结构：缺失的幕 ----------
        if (clxIdx.isEmpty()) {
            val peak = a.pickPeak(a.clips.indices.toList())
            val peakHasEnergy = peak != null && a.states[peak].energy > 0f
            val targetIdx = if (peakHasEnergy) peak!! else (endIdx.firstOrNull() ?: a.n - 1)
            val base = DirectorNote(
                id = "climax_missing",
                severity = NoteSeverity.HIGH,
                category = DirectorNoteCategory.STRUCTURE,
                act = StoryArcAct.CLIMAX,
                title = "缺少高潮段落",
                evidence = "四幕中没有高潮段（当前分布：${StoryArcAct.ORDER.joinToString(" / ") { "${it.label} ${a.indicesOf(it).size} 段" }}），全片缺少情绪或信息最高点。",
                suggestion = "从现有素材中挑出情绪最强、景别最近或信息最关键的一段放到高潮位置（全片 55%–85% 处），或补拍一个特写 / 人物互动高光镜头。",
                replaceHint = if (peakHasEnergy) {
                    "全片能量最高的是 ${a.labelOf(targetIdx)}，可考虑把它移到高潮位置（手动拖动片段顺序；本建议不会改动时间线）。"
                } else {
                    "可在 ${a.labelOf(targetIdx)} 之前补拍并插入一个高潮镜头（特写 / 互动 / 带感叹的口播）。"
                }
            ).withTarget(a, targetIdx)
            val type = when {
                !hasCloseUp -> ShotType.CLOSE_UP
                !hasInteraction -> ShotType.INTERACTION
                else -> ShotType.CLOSE_UP
            }
            notes += withReshoot(base, a, type, reshootTitle(type), reshootHintFor(type))
        }
        if (endIdx.isEmpty()) {
            val target = a.n - 1
            val base = DirectorNote(
                id = "ending_missing",
                severity = NoteSeverity.HIGH,
                category = DirectorNoteCategory.STRUCTURE,
                act = StoryArcAct.ENDING,
                title = "缺少收尾段落",
                evidence = "四幕中缺少收尾段，成片在高潮后直接结束，情绪或信息没有落点。",
                suggestion = "在片尾保留 1 段 2–4 秒收尾：一句真实感受口播、已核对事实总结或余韵空镜，让观众有回味。",
                replaceHint = "可在 ${a.labelOf(target)} 之后补拍并插入收尾口播 / 余韵镜头。"
            ).withTarget(a, target)
            notes += withReshoot(base, a, ShotType.TALKING, reshootTitle(ShotType.TALKING), reshootHintFor(ShotType.TALKING))
        }

        // ---------- 开场 ----------
        val hasVisualHook = openIdx.any { a.clips[it].shotType == ShotType.CLOSE_UP || a.clips[it].shotType == ShotType.INTERACTION }
        val hasEmotionHook = openIdx.any { a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0 }
        val hasPlainSpeech = openIdx.any { a.states[it].speech.isNotBlank() }
        val hasVerifiedFactInOpening = a.verifiedFacts.any { it.sourceClipId in openIds || it.visualClipId in openIds }
        if (openIdx.isNotEmpty() && !hasVisualHook && !hasEmotionHook && !hasVerifiedFactInOpening) {
            val targetIdx = hookCandidate ?: openIdx.first()
            val base = DirectorNote(
                id = "opening_weak",
                severity = NoteSeverity.HIGH,
                category = DirectorNoteCategory.OPENING,
                act = StoryArcAct.OPENING,
                title = "开场缺少钩子",
                evidence = "开场（${a.rangeLabel(openIdx)}，占 ${pct(openShare)}）只有${openIdx.map { a.clips[it].shotType.label.substringBefore('/') }.distinct().joinToString("/")}，" +
                    (if (hasPlainSpeech) "口述是平铺直叙的介绍，" else "没有口述，") + "未检测到特写 / 互动、情绪词 / 感叹或已核对事实。",
                suggestion = if (hookCandidate != null) {
                    "把已有的 ${a.clips[hookCandidate].shotType.label} 镜头前置到片头作为视觉钩子，或在开场 3 秒内补一句带情绪 / 利益点的口播（如「这家店我只推荐这一杯」）。"
                } else {
                    "在开场 3 秒内加一个抓点：补拍 2–3 秒特写或口播钩子（亮出主体、价格或一句带情绪的推荐理由），放在第 1 段之前或替换开场空镜。"
                },
                replaceHint = if (hookCandidate != null) {
                    "可把 ${a.labelOf(hookCandidate)} 移到片头作为开场钩子；或在片头补一句 3 秒口播钩子。"
                } else {
                    "可在 ${a.labelOf(openIdx.first())} 之前插入 2–3 秒钩子镜头 / 口播。"
                }
            ).withTarget(a, targetIdx)
            val reshootType = when {
                !hasCloseUp && !hasInteraction -> ShotType.CLOSE_UP
                else -> ShotType.TALKING
            }
            notes += withReshoot(
                base, a, reshootType,
                if (reshootType == ShotType.CLOSE_UP) "补拍开场特写钩子" else "补拍开场口播钩子",
                if (reshootType == ShotType.CLOSE_UP) {
                    "补拍 2–3 秒主体特写（招牌、菜品、拉花或人物动作），点按对焦并保持稳定，放在片头作为视觉钩子。"
                } else {
                    "补拍 2–3 秒开场口播钩子：一句带情绪或利益点的话（如「这家店我只推荐这一杯！」），放在片头或叠在开场画面上。"
                }
            )
        } else if (openIdx.isNotEmpty() && hasVisualHook && !hasEmotionHook && !hasVerifiedFactInOpening) {
            val targetIdx = openIdx.first()
            val base = DirectorNote(
                id = "opening_no_speech",
                severity = NoteSeverity.LOW,
                category = DirectorNoteCategory.OPENING,
                act = StoryArcAct.OPENING,
                title = "开场只有画面钩子，缺少口播或信息钩子",
                evidence = "开场有 ${openIdx.map { a.clips[it].shotType.label.substringBefore('/') }.distinct().joinToString("/")} 景别钩子，但未检测到情绪词 / 感叹或已核对事实，前 3 秒的信息抓手偏弱。",
                suggestion = "在开场补一句 3 秒点题口播（亮出价格、推荐理由或悬念），或把一条已核对事实做成开场字幕，让画面钩子与信息钩子同时到位。",
                replaceHint = "可在 ${a.labelOf(targetIdx)} 上叠加 2–3 秒开场口播或事实字幕（不改动画面）。"
            ).withTarget(a, targetIdx)
            notes += withReshoot(base, a, ShotType.TALKING, "补拍开场口播钩子", reshootHintFor(ShotType.TALKING))
        } else if (openIdx.isNotEmpty() && !hasVisualHook && (hasEmotionHook || hasVerifiedFactInOpening)) {
            val targetIdx = hookCandidate ?: openIdx.first()
            val base = DirectorNote(
                id = "opening_no_visual",
                severity = NoteSeverity.LOW,
                category = DirectorNoteCategory.OPENING,
                act = StoryArcAct.OPENING,
                title = "开场有口播 / 信息钩子，但缺少特写或互动画面",
                evidence = "开场（${a.rangeLabel(openIdx)}）检测到口述 / 信息钩子，但景别为 ${openIdx.map { a.clips[it].shotType.label.substringBefore('/') }.distinct().joinToString("/")}，前 3 秒的视觉抓力不足。",
                suggestion = "在开场口播上叠一个特写或互动画面（B-roll），或把已有的特写镜头前置到片头，让画面与口播同时抓人。",
                replaceHint = if (hookCandidate != null) {
                    "可把 ${a.labelOf(hookCandidate)} 前置到片头，与开场口播叠放。"
                } else {
                    "可在 ${a.labelOf(openIdx.first())} 上叠一个 2–3 秒特写画面（B-roll）。"
                }
            ).withTarget(a, targetIdx)
            notes += withReshoot(base, a, ShotType.CLOSE_UP, "补拍开场特写钩子", reshootHintFor(ShotType.CLOSE_UP))
        }

        // ---------- 高潮 ----------
        if (clxIdx.isNotEmpty()) {
            val climaxHasBurst = clxIdx.any { a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0 } ||
                a.verifiedFacts.any { it.sourceClipId in clxIds || it.visualClipId in clxIds }
            val climaxHasImpact = clxIdx.any { a.clips[it].shotType == ShotType.CLOSE_UP || a.clips[it].shotType == ShotType.INTERACTION }
            val climaxRate = a.energyRate(clxIdx)
            val buildRate = a.energyRate(buildIdx)
            val peakOutside = a.clips.indices.filter { it !in clxIdx }.maxByOrNull { a.states[it].energy }
            val climaxMaxEnergy = clxIdx.maxOfOrNull { a.states[it].energy } ?: 0f

            if (!climaxHasBurst) {
                val targetIdx = clxIdx.first()
                val emotionCand = a.clips.indices.filter { it !in clxIdx && (a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0) }
                    .maxByOrNull { a.states[it].emotions.size + a.states[it].exclamations }
                val base = DirectorNote(
                    id = "climax_no_burst",
                    severity = NoteSeverity.MEDIUM,
                    category = DirectorNoteCategory.CLIMAX,
                    act = StoryArcAct.CLIMAX,
                    title = "高潮缺少情绪或信息爆点",
                    evidence = "高潮段（${a.rangeLabel(clxIdx)}，${a.clips[clxIdx.first()].shotType.label}）未检测到情绪词 / 感叹，也没有已核对事实，只有景别或节奏在推进。",
                    suggestion = "给高潮一个明确爆点：在高潮处补一句带感叹的口播（如「这个细节真的绝了！」），或把已核对的价格 / 地点事实叠成字幕 / 口播；也可把情绪最强的一段口述前置到高潮。",
                    replaceHint = if (emotionCand != null) {
                        "${a.labelOf(emotionCand)} 的情绪 / 感叹信号最强，可考虑把它前置到高潮，或把该段口述 / 字幕叠到 ${a.labelOf(targetIdx)} 上。"
                    } else {
                        "可在 ${a.labelOf(targetIdx)} 上叠加 2–3 秒带感叹的口播或一条已核对事实字幕（不改动画面）。"
                    }
                ).withTarget(a, targetIdx)
                notes += withReshoot(base, a, ShotType.TALKING, "补拍高潮口播 / 反应", "补录 2–3 秒带情绪的感叹口播，或补拍同伴的真实反应，再叠到高潮画面上。")
            }
            if (!climaxHasImpact && (hasCloseUp || hasInteraction)) {
                val candidate = a.clips.indices.filter {
                    it !in clxIdx && (a.clips[it].shotType == ShotType.CLOSE_UP || a.clips[it].shotType == ShotType.INTERACTION)
                }.maxWithOrNull(
                    compareBy<Int> { a.states[it].energy }
                        .thenBy { if (a.clips[it].shotType == ShotType.CLOSE_UP) 1 else 0 }
                        .thenBy { -it }
                ) ?: clxIdx.first()
                val base = DirectorNote(
                    id = "climax_no_impact",
                    severity = NoteSeverity.MEDIUM,
                    category = DirectorNoteCategory.CLIMAX,
                    act = StoryArcAct.CLIMAX,
                    title = "高潮缺少特写或互动冲击",
                    evidence = "高潮段（${a.rangeLabel(clxIdx)}）景别为 ${clxIdx.map { a.clips[it].shotType.label.substringBefore('/') }.distinct().joinToString("/")}，没有特写或人物互动；已有的特写 / 互动镜头在别处。",
                    suggestion = "把已有的特写 / 互动镜头调到高潮位置，或在原高潮前补一个 2–3 秒特写 / 互动反应镜头，形成景别与情绪反差。",
                    replaceHint = "可把 ${a.labelOf(candidate)} 移到高潮段（${a.labelOf(clxIdx.first())} 之前或之中）作为冲击点（手动拖动片段顺序）。"
                ).withTarget(a, candidate)
                val reshootType = if (!clxIdx.any { a.clips[it].shotType == ShotType.INTERACTION }) ShotType.INTERACTION else ShotType.CLOSE_UP
                notes += withReshoot(
                    base, a, reshootType,
                    "补拍高潮${reshootType.label.substringBefore('/')}镜头",
                    "在高潮处补拍 2–3 秒${if (reshootType == ShotType.INTERACTION) "人物互动反应（递杯、碰杯、惊叹表情）" else "主体细节特写"}，形成景别与情绪反差。"
                )
            }
            if (buildIdx.isNotEmpty() && climaxRate <= buildRate + 0.02f) {
                val target = buildIdx.maxByOrNull { a.states[it].energy }!!
                notes += DirectorNote(
                    id = "climax_weak",
                    severity = NoteSeverity.MEDIUM,
                    category = DirectorNoteCategory.CLIMAX,
                    act = StoryArcAct.CLIMAX,
                    title = "高潮能量没有盖过铺垫",
                    evidence = "高潮平均能量 ${fmtRate(climaxRate)}/秒 ≤ 铺垫 ${fmtRate(buildRate)}/秒：铺垫里的情绪词 / 感叹 / 事实或强景别比高潮更密。",
                    suggestion = "二选一：精简铺垫中能量最高的段落，或把更强的高光镜头 / 口播前置到高潮；确保高潮是全片情绪或信息密度最高点。",
                    replaceHint = "${a.labelOf(target)} 是铺垫中能量最高的一段，可考虑后移、与高潮段合并，或精简它的口播 / 字幕密度。"
                ).withTarget(a, target)
            }
            if (peakOutside != null && a.states[peakOutside].energy > climaxMaxEnergy + 0.25f) {
                val peakAct = a.acts[peakOutside]
                notes += DirectorNote(
                    id = "energy_peak_misplaced",
                    severity = NoteSeverity.MEDIUM,
                    category = DirectorNoteCategory.CLIMAX,
                    act = peakAct,
                    title = "全片能量峰值不在高潮段",
                    evidence = "能量最高的是 ${a.labelOf(peakOutside)}（位于「${peakAct.label}」，能量 ${fmtRate(a.states[peakOutside].energy)}），高于高潮段最高 ${fmtRate(climaxMaxEnergy)}。",
                    suggestion = "考虑把 ${a.labelOf(peakOutside)} 调到高潮位置（全片 55%–85% 处），或在高潮段补足同等级的情绪 / 信息信号，避免头重脚轻或结尾抢戏。",
                    replaceHint = "手动拖动 ${a.labelOf(peakOutside)} 到高潮段即可（本建议不会改动你的时间线）。"
                ).withTarget(a, peakOutside)
            }
        }

        // ---------- 景别 / 互动 ----------
        if (!hasInteraction) {
            val target = clxIdx.firstOrNull() ?: endIdx.firstOrNull() ?: 0
            val lowInfoBuild = buildIdx.minByOrNull { a.states[it].energy }
            val base = DirectorNote(
                id = "missing_interaction",
                severity = NoteSeverity.HIGH,
                category = DirectorNoteCategory.SHOT,
                title = "缺少人物互动镜头",
                evidence = "全片 ${a.n} 段素材中没有人物互动景别（只有${allShots.joinToString("/") { it.label.substringBefore('/') }}），人物关系与真实反应缺少画面落点。",
                suggestion = "补拍 1 段 3–5 秒人物互动（递杯、碰杯、同伴交谈、试吃反应等），放在高潮前蓄势或收尾前作情绪落点；也可替换铺垫中信息量最低的一段。",
                replaceHint = if (lowInfoBuild != null && lowInfoBuild != target) {
                    "可补拍后插入 ${a.labelOf(target)} 之前，或替换铺垫中信息量最低的 ${a.labelOf(lowInfoBuild)}。"
                } else {
                    "可补拍后插入到 ${a.labelOf(target)} 之前（或替换该段的空镜）。"
                }
            ).withTarget(a, target)
            notes += withReshoot(base, a, ShotType.INTERACTION, "补拍人物互动镜头", reshootHintFor(ShotType.INTERACTION))
        }
        if (!hasCloseUp) {
            val target = clxIdx.firstOrNull() ?: openIdx.firstOrNull() ?: 0
            val base = DirectorNote(
                id = "no_closeup",
                severity = NoteSeverity.MEDIUM,
                category = DirectorNoteCategory.SHOT,
                title = "全片缺少特写细节",
                evidence = "全片 ${a.n} 段素材中没有特写景别（现有：${allShots.joinToString("/") { it.label.substringBefore('/') }}），细节质感与视觉重点不足。",
                suggestion = "补拍 2–3 秒主体细节特写（纹理、招牌、拉花、菜单价格等），点按对焦并保持稳定；可放在开场作钩子或高潮处强化冲击。",
                replaceHint = "可在 ${a.labelOf(target)} 之前插入特写，或替换其中最长的空镜。"
            ).withTarget(a, target)
            notes += withReshoot(base, a, ShotType.CLOSE_UP, "补拍细节特写", reshootHintFor(ShotType.CLOSE_UP))
        }
        if (a.n >= 3 && allShots.size <= 2 && !(!hasInteraction && !hasCloseUp)) {
            val preferred = listOf(ShotType.WIDE, ShotType.MEDIUM, ShotType.TALKING, ShotType.CLOSE_UP, ShotType.INTERACTION)
                .firstOrNull { it !in allShots && it != ShotType.INTERACTION && it != ShotType.CLOSE_UP }
                ?: listOf(ShotType.CLOSE_UP, ShotType.INTERACTION, ShotType.WIDE, ShotType.MEDIUM, ShotType.TALKING).firstOrNull { it !in allShots }
                ?: ShotType.MEDIUM
            val target = a.clips.indices.maxByOrNull { a.clips[it].durationMs }!!
            val base = DirectorNote(
                id = "shot_monotone",
                severity = NoteSeverity.MEDIUM,
                category = DirectorNoteCategory.SHOT,
                title = "景别变化偏少",
                evidence = "全片 ${a.n} 段只用了 ${allShots.size} 种景别（${allShots.joinToString("/") { it.label.substringBefore('/') }}），节奏容易平。",
                suggestion = "补充对比景别：远景交代空间、中景推进动作、特写强调细节、互动传递反应；至少让相邻段落的景别形成变化。",
                replaceHint = "可把最长的 ${a.labelOf(target)} 拆分为两种景别，或在其前后补拍${preferred.label.substringBefore('/')}。"
            ).withTarget(a, target)
            notes += withReshoot(base, a, preferred, "补拍${preferred.label.substringBefore('/')}镜头", reshootHintFor(preferred))
        }

        // ---------- 收尾 ----------
        if (endIdx.isNotEmpty()) {
            val endingHasEmotion = endIdx.any { a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0 }
            val endingHasVerifiedFact = a.verifiedFacts.any { it.sourceClipId in endIds || it.visualClipId in endIds }
            val endingHasSpeech = endIdx.any { a.states[it].speech.isNotBlank() }
            if (!endingHasEmotion) {
                val emotionCand = a.clips.indices.filter { it !in endIdx && (a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0) }
                    .maxByOrNull { a.states[it].emotions.size + a.states[it].exclamations }
                val targetIdx = emotionCand ?: endIdx.first()
                val hasAnchor = endingHasVerifiedFact || endingHasSpeech
                val base = DirectorNote(
                    id = "ending_no_emotion",
                    severity = if (hasAnchor) NoteSeverity.MEDIUM else NoteSeverity.HIGH,
                    category = DirectorNoteCategory.ENDING,
                    act = StoryArcAct.ENDING,
                    title = if (hasAnchor) "结尾缺少情绪落点" else "结尾缺少情绪与信息落点",
                    evidence = "收尾段（${a.rangeLabel(endIdx)}，占 ${pct(endShare)}）" + when {
                        hasAnchor -> "有${if (endingHasSpeech) "口述 / 总结" else ""}${if (endingHasSpeech && endingHasVerifiedFact) "与" else ""}${if (endingHasVerifiedFact) "已核对事实" else ""}，但没有检测到情绪词或感叹，收束偏平。"
                        endingHasSpeech -> "没有检测到情绪词或感叹，收束偏平。"
                        else -> "没有口述、已核对事实，也没有情绪词或感叹，观众看不到情绪或信息落点。"
                    },
                    suggestion = "在结尾补一句真实感受或带感叹的总结（如「这杯真的值，下次还来！」），或把情绪最强的一段口述后移作收尾；也可补拍 2–3 秒收尾口播。",
                    replaceHint = if (emotionCand != null) {
                        "${a.labelOf(emotionCand)} 的情绪 / 感叹信号最强，可考虑把它后移作收尾（或在结尾补一句类似的感受口播）。"
                    } else {
                        "可在 ${a.labelOf(endIdx.first())} 处补一条 2–3 秒的情绪总结口播，或叠加一句带感叹的字幕。"
                    }
                ).withTarget(a, targetIdx)
                notes += withReshoot(base, a, ShotType.TALKING, "补拍收尾情绪口播", reshootHintFor(ShotType.TALKING))
            }
        }

        // ---------- 转场 / 节拍 ----------
        val transitionCues = a.clips.count { it.entersWithTransition || it.shotType == ShotType.TRANSITION }
        val bgmPts = if (a.input.hasBgm) 1 else 0
        val extrasPts = if (a.input.sfxCount + a.input.motionCount > 0) 1 else 0
        val beatPts = (if (transitionCues >= 2) 2 else if (transitionCues == 1) 1 else 0) + bgmPts + extrasPts
        if (a.n >= 2 && beatPts <= 1) {
            val missing = ArrayList<String>()
            if (transitionCues == 0) missing += "入场转场 / 转场镜头"
            if (!a.input.hasBgm) missing += "配乐"
            if (a.input.sfxCount + a.input.motionCount == 0) missing += "音效 / 动效点缀"
            val target = clxIdx.firstOrNull() ?: (if (openIdx.isNotEmpty() && openIdx.last() < a.n - 1) openIdx.last() + 1 else 0)
            val base = DirectorNote(
                id = "transition_weak",
                severity = NoteSeverity.LOW,
                category = DirectorNoteCategory.TRANSITION,
                title = "转场与节拍点缀偏少",
                evidence = "全片缺少${missing.joinToString("、")}（转场信号 $transitionCues 处" +
                    (if (a.input.hasBgm) "，配乐「${a.input.bgmLabel.ifBlank { "已开启" }}」" else "，未开启配乐") +
                    "，音效/动效 ${a.input.sfxCount + a.input.motionCount} 个）。",
                suggestion = buildString {
                    append("在段落切换或高潮入口加入节拍点缀：")
                    val tips = ArrayList<String>()
                    if (transitionCues == 0) tips += "给片段添加入场转场（叠化 / 闪白 / 黑场）或补拍推门、走步等转场镜头"
                    if (!a.input.hasBgm) tips += "开启内置配乐"
                    if (a.input.sfxCount + a.input.motionCount == 0) tips += "在关键动作加 1–2 个音效或动效卡点"
                    append(tips.joinToString("；"))
                    append("，帮助段落之间换气。")
                },
                replaceHint = if (transitionCues == 0) "可在 ${a.labelOf(target)} 的入场处添加转场效果，或在其前补拍 1–2 秒转场镜头。" else ""
            ).withTarget(a, target)
            notes += if (transitionCues == 0) {
                withReshoot(base, a, ShotType.TRANSITION, "补拍转场镜头", reshootHintFor(ShotType.TRANSITION))
            } else {
                base
            }
        }

        // ---------- 事实核对 ----------
        val pending = a.pendingFacts
        if (pending.isNotEmpty()) {
            val first = pending.first()
            val targetIdx = resolveFactTarget(a, first)
            val anchors = pending.take(2).joinToString("；") { f ->
                "${f.label.ifBlank { f.category.label }}「${f.valueText}」"
            }
            val base = DirectorNote(
                id = "facts_pending",
                severity = NoteSeverity.HIGH,
                category = DirectorNoteCategory.FACT,
                title = "口述与画面不一致待裁决",
                evidence = "有 ${pending.size} 项事实口述与画面矛盾且尚未裁决（$anchors）；裁决前不计为已核对，也不会进入发布文案。",
                suggestion = "在「核对 / 导出 → 事实核对卡」逐项「回看原片」并裁决：采用口述 / 采用画面 / 标为无法判断；裁决后再导出。"
            )
            val withTarget = if (targetIdx != null) {
                base.withTarget(a, targetIdx).copy(replaceHint = "定位到 ${a.labelOf(targetIdx)} 核对口述 / 画面原文。")
            } else base
            notes += withTarget
        }
        val plain = a.plainUnverifiedFacts
        if (plain.isNotEmpty()) {
            val first = plain.first()
            val targetIdx = resolveFactTarget(a, first)
            val unverifiedCount = plain.size + pending.size
            val extras = buildString {
                if (pending.isNotEmpty()) append("，其中待裁决 ${pending.size} 项")
                if (a.undeterminedFacts.isNotEmpty()) append("，其中无法判断 ${a.undeterminedFacts.size} 项")
            }
            val base = DirectorNote(
                id = "facts_unverified",
                severity = NoteSeverity.MEDIUM,
                category = DirectorNoteCategory.FACT,
                title = "部分事实尚未核对",
                evidence = "共 ${a.input.facts.size} 项事实：已核对 ${a.verifiedFacts.size} 项，未核对 $unverifiedCount 项$extras；未核对事实不会被发布文案与分享回顾引用。",
                suggestion = "导出前在事实核对卡确认口播中的价格、地点、时间等信息；含糊或与画面不一致的条目标为无法判断，避免误用。"
            )
            val withTarget = if (targetIdx != null) {
                base.withTarget(a, targetIdx).copy(replaceHint = "定位到 ${a.labelOf(targetIdx)} 核对口播 / 字幕原文。")
            } else base
            notes += withTarget
        }
        if (a.input.facts.isEmpty() && style == NarrativeStyle.GUIDE && (a.n >= 3 || a.states.any { it.speech.isNotBlank() })) {
            val targetIdx = a.clips.indices.firstOrNull { a.states[it].speech.isNotBlank() } ?: 0
            val speechClips = a.clips.indices.filter { a.states[it].speech.isNotBlank() }
            val base = DirectorNote(
                id = "no_facts",
                severity = NoteSeverity.LOW,
                category = DirectorNoteCategory.FACT,
                title = "尚未核对任何事实信息",
                evidence = "当前没有事实核对条目；种草攻略风格通常需要价格、地点、营业时间等可引用信息来增强可信度。",
                suggestion = "若口播 / 字幕包含价格、店名、时间等信息，可先运行离线编排或 AI 一键剪辑抽取事实，再在事实核对卡逐项确认；发布文案只引用已核对事实。",
                replaceHint = "定位到含口述的 ${a.labelOf(speechClips.firstOrNull() ?: targetIdx)} 检查是否包含可提取的价格 / 地点事实。"
            ).withTarget(a, targetIdx)
            notes += if (a.n > 1 && speechClips.isNotEmpty()) {
                withReshoot(base, a, ShotType.TALKING, "补拍口播说明事实", "补拍 3–5 秒口播，说清价格、地点或推荐理由，再抽取并核对事实。")
            } else base
        }

        // ---------- 章节 ----------
        if (!a.actsAnchoredByChapters && a.n >= 3) {
            val validChapters = a.input.chapters.count { it.endMs > it.startMs }
            notes += DirectorNote(
                id = "chapters_inferred",
                severity = NoteSeverity.LOW,
                category = DirectorNoteCategory.CHAPTER,
                title = "尚未用章节锚定四幕（当前为推断结果）",
                evidence = if (validChapters == 0) {
                    "当前尚未生成章节，本次按时间比例（开场约前 15%、收尾约后 15%）与景别能量推断四幕。"
                } else {
                    "当前有效章节只有 $validChapters 章（不足 3 章），本次按时间比例与景别能量推断四幕。"
                },
                suggestion = "在「多轨剪辑 → 自动章节与小标题」点击「生成章节（端侧规则）」后再查看导演笔记，四幕边界会更贴合你的内容段落。"
            )
        }
        if (a.input.chaptersStale && a.n >= 3) {
            notes += DirectorNote(
                id = "chapters_stale",
                severity = NoteSeverity.LOW,
                category = DirectorNoteCategory.CHAPTER,
                title = "章节已过期，四幕边界可能偏移",
                evidence = "当前章节引用的片段与时间线不一致（时间线已变化），基于旧章节锚定的四幕边界可能偏移。",
                suggestion = "重新生成章节后再查看导演笔记；或参考本页的四幕评分与建议，以当前时间线为准。"
            )
        }
        return notes
    }

    private fun resolveFactTarget(a: Analysis, fact: StoryArcFactInput): Int? {
        val ids = a.clips.map { it.clipId }.toSet()
        val clipId = when {
            fact.sourceClipId != null && fact.sourceClipId in ids -> fact.sourceClipId
            fact.visualClipId != null && fact.visualClipId in ids -> fact.visualClipId
            else -> null
        }
        return clipId?.let { id -> a.clips.indexOfFirst { it.clipId == id } }
    }

    private fun DirectorNote.withTarget(a: Analysis, idx: Int): DirectorNote = copy(
        targetClipId = a.clips[idx].clipId,
        targetClipStartMs = a.clips[idx].startMs,
        targetClipLabel = a.labelOf(idx)
    )

    private fun withReshoot(
        note: DirectorNote,
        a: Analysis,
        type: ShotType,
        title: String,
        hint: String
    ): DirectorNote {
        val slot = a.uncoveredSlots.firstOrNull { it.shotType == type }
        return note.copy(
            canReshoot = true,
            reshootShotType = type,
            reshootTitle = title,
            reshootHint = hint,
            slotId = slot?.slotId,
            slotTitle = slot?.title.orEmpty()
        )
    }

    private fun reshootTitle(type: ShotType): String = when (type) {
        ShotType.WIDE -> "补拍环境远景"
        ShotType.MEDIUM -> "补拍主体中景"
        ShotType.CLOSE_UP -> "补拍细节特写"
        ShotType.INTERACTION -> "补拍人物互动镜头"
        ShotType.TRANSITION -> "补拍转场镜头"
        ShotType.TALKING -> "补拍收尾 / 口播镜头"
    }

    private fun reshootHintFor(type: ShotType): String = when (type) {
        ShotType.WIDE -> "补拍 3–5 秒固定或缓慢横移的环境远景，交代地点与空间关系。"
        ShotType.MEDIUM -> "补拍 3–5 秒主体中景，保持稳定 3 秒，呈现人物动作或主体布局。"
        ShotType.CLOSE_UP -> "补拍 2–3 秒细节特写（纹理、招牌、拉花或菜单价格），靠近主体并点按对焦。"
        ShotType.INTERACTION -> "补拍 3–5 秒自然互动（递杯、碰杯、同伴交谈或试吃反应），保持画面稳定并保留现场原声。"
        ShotType.TRANSITION -> "补拍 1–2 秒推门、走步或遮挡移开镜头，作为段落之间的衔接。"
        ShotType.TALKING -> "补拍 2–4 秒对着镜头或画外的真实感受口播，说清情绪或推荐理由，保留现场原声。"
    }

    // ---------------------------------------------------------------------
    // 亮点与一句话结论
    // ---------------------------------------------------------------------

    private fun buildHighlights(a: Analysis): List<String> {
        val out = ArrayList<String>()
        val openIdx = a.indicesOf(StoryArcAct.OPENING)
        val buildIdx = a.indicesOf(StoryArcAct.BUILD)
        val clxIdx = a.indicesOf(StoryArcAct.CLIMAX)
        val endIdx = a.indicesOf(StoryArcAct.ENDING)
        val allShots = a.clips.map { it.shotType }.distinct()

        if (openIdx.isNotEmpty() && buildIdx.isNotEmpty() && clxIdx.isNotEmpty() && endIdx.isNotEmpty()) {
            out += "四幕完整：开场、铺垫、高潮、收尾均有对应片段"
        }
        val openIds = a.clipIdsOf(openIdx)
        val openSignals = ArrayList<String>()
        if (openIdx.any { a.clips[it].shotType == ShotType.CLOSE_UP || a.clips[it].shotType == ShotType.INTERACTION }) openSignals += "特写 / 互动"
        if (openIdx.any { a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0 }) openSignals += "情绪 / 感叹口述"
        if (a.verifiedFacts.any { it.sourceClipId in openIds || it.visualClipId in openIds }) openSignals += "已核对事实"
        if (openSignals.isNotEmpty()) out += "开场有抓点：${openSignals.joinToString("、")}"

        val clxIds = a.clipIdsOf(clxIdx)
        val clxSignals = ArrayList<String>()
        if (clxIdx.any { a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0 }) clxSignals += "情绪 / 感叹"
        if (a.verifiedFacts.any { it.sourceClipId in clxIds || it.visualClipId in clxIds }) clxSignals += "已核对事实"
        if (clxIdx.any { a.clips[it].shotType == ShotType.CLOSE_UP || a.clips[it].shotType == ShotType.INTERACTION }) clxSignals += "特写 / 互动冲击"
        if (clxSignals.size >= 2) out += "高潮有${clxSignals.joinToString(" + ")}"

        if (ShotType.INTERACTION in allShots) out += "含人物互动镜头，人物关系有画面落点"
        if (allShots.size >= 4) out += "景别层次丰富（${allShots.size} 种：${allShots.joinToString("/") { it.label.substringBefore('/') }}）"
        if (a.verifiedFacts.isNotEmpty()) out += "已有 ${a.verifiedFacts.size} 项已核对事实，可放心引用到发布文案"

        val endIds = a.clipIdsOf(endIdx)
        if (endIdx.any { a.states[it].emotions.isNotEmpty() || a.states[it].exclamations > 0 }) {
            out += "收尾有情绪落点"
        } else if (endIdx.isNotEmpty() && a.verifiedFacts.any { it.sourceClipId in endIds || it.visualClipId in endIds }) {
            out += "收尾有已核对事实落点"
        }
        val transitionCues = a.clips.count { it.entersWithTransition || it.shotType == ShotType.TRANSITION }
        if (transitionCues >= 2 && a.input.hasBgm && a.input.sfxCount + a.input.motionCount > 0) {
            out += "转场、配乐与音效 / 动效节拍齐备"
        }
        if (a.actsAnchoredByChapters) {
            out += "已按 ${a.input.chapters.count { it.endMs > it.startMs }} 个章节锚定四幕"
        }
        return out.take(6)
    }

    private fun buildHeadline(a: Analysis, grade: ArcGrade, score: Int, notes: List<DirectorNote>): String {
        val prefix = "${grade.label}（$score 分）："
        if (notes.isEmpty()) {
            return prefix + "四幕完整、节奏均衡，未发现明显结构问题"
        }
        val top = notes.take(2).joinToString("；") { it.title }
        return prefix + top + if (notes.size > 2) "，另有 ${notes.size - 2} 项建议" else ""
    }

    // ---------------------------------------------------------------------
    // 格式化小工具
    // ---------------------------------------------------------------------

    private fun pct(share: Float): String = "${(share.coerceIn(0f, 1f) * 100f).roundToInt()}%"

    private fun fmtRate(value: Float): String = String.format(Locale.US, "%.2f", value)
}
