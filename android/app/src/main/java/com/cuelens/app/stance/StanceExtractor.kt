package com.cuelens.app.stance

import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 口述立场抽取器 —— 纯 Kotlin、离线、确定性启发式（不调用大模型、不分析画面像素）。
 *
 * 输入：片段口述场记 / 字幕（逐句字幕优先，否则字幕草稿）+ 事实核对条目；
 * 输出：评价词证据、片段级评价投影、维度正负权重与用户真实立场（推荐 / 褒贬不一 / 中性 / 劝退）。
 *
 * 规则要点（全部可复算）：
 * 1. 词表确定性匹配：从左到右扫描、同位置长词优先，命中后跳过该词，避免「太好吃」重复计入「好吃」；
 * 2. 否定与程度：仅识别紧邻词前的否定前缀（不 / 没 / 没有 / 不算 / 不太 / 不是很 / 并非 / 不是 / 毫无 / 未 / 无）
 *    并翻转极性（权重 × 0.7）；程度词（很 / 太 / 超 / 非常 / 特别 / 真的 …）加成，弱化词（有点 / 稍微 / 略 …）减弱；
 *    命令式「别踩雷 / 不要踩雷」不翻转极性（仍是负向提醒）；
 * 3. 口述与字幕互相包含时只取较长者，避免同一句话重复计数；字幕只使用中文文本；
 * 4. 事实是否已核对沿用 [FactConflictEngine.isEffectivelyVerified]；待裁决冲突与未核对事实不计入已核对依据，并在提示中如实列出；
 * 5. 复杂反讽、方言、语气与词表外表达不识别（界面与说明中如实标注）。
 */
object StanceExtractor {

    private val DEMO_MARKERS = Regex("\\[演示数据]|【演示数据】")
    private val WHITESPACE = Regex("\\s+")
    private val CLAUSE_SPLIT = Regex("[，,。.！!？?；;\\n、]")

    private val NEGATION_PATTERN = Regex("(不是很|不算|不太|没有|并非|不是|毫无|不|没|未|无)$")
    private val INTENSIFIER_PATTERN =
        Regex("(超级|非常|特别|极其|相当|十分|格外|真的|超|太|很|巨|贼|真|蛮|挺|好)$")
    private val SOFTENER_PATTERN = Regex("(一点点|有一点|有点|有些|稍微|微微|略|偏)$")

    const val NEGATION_FACTOR: Float = 0.7f
    const val SOFTENER_FACTOR: Float = 0.65f
    const val WEIGHT_MIN: Float = 0.3f
    const val WEIGHT_MAX: Float = 2.2f
    const val NEUTRAL_TOTAL_THRESHOLD: Float = 1.0f

    /** 词表条目。 */
    data class LexiconEntry(
        val term: String,
        val polarity: EvaluationPolarity,
        val category: EvaluationCategory,
        val weight: Float
    )

    private fun pos(category: EvaluationCategory, weight: Float, vararg terms: String): List<LexiconEntry> =
        terms.map { LexiconEntry(it, EvaluationPolarity.POSITIVE, category, weight) }

    private fun neg(category: EvaluationCategory, weight: Float, vararg terms: String): List<LexiconEntry> =
        terms.map { LexiconEntry(it, EvaluationPolarity.NEGATIVE, category, weight) }

    /** 评价词表（覆盖好吃 / 踩雷 / 性价比 / 氛围 / 避坑 / 服务 / 颜值 / 综合感受）。 */
    val EVALUATION_LEXICON: List<LexiconEntry> = (
        // ---------------- 口味 ----------------
        pos(EvaluationCategory.TASTE, 1.4f, "好吃到哭", "回味无穷", "入口即化", "唇齿留香") +
            pos(
                EvaluationCategory.TASTE, 1.0f,
                "好吃", "好喝", "好香", "美味", "新鲜", "入味", "香甜", "软糯", "酥脆", "爽口",
                "解腻", "鲜嫩", "多汁", "香脆", "醇厚", "爽滑"
            ) +
            pos(EvaluationCategory.TASTE, 0.9f, "地道", "正宗", "可口") +
            pos(EvaluationCategory.TASTE, 0.8f, "浓郁", "丝滑", "细腻", "软烂", "焦香", "清爽") +
            neg(EvaluationCategory.TASTE, 1.4f, "难吃", "难喝", "不好吃", "不好喝", "难以下咽") +
            neg(
                EvaluationCategory.TASTE, 1.0f,
                "太咸", "太油", "油腻", "很腻", "有点腻", "太腻", "不新鲜", "没味道", "寡淡",
                "不地道", "不正宗", "口感差", "味道差"
            ) +
            neg(EvaluationCategory.TASTE, 0.8f, "太淡", "太甜", "腥", "齁", "夹生", "糊了", "凉了") +
            // ---------------- 性价比 ----------------
            pos(EvaluationCategory.VALUE, 1.5f, "性价比超高", "性价比很高") +
            pos(EvaluationCategory.VALUE, 1.3f, "性价比高", "超值", "物美价廉", "良心价") +
            pos(EvaluationCategory.VALUE, 1.1f, "性价比不错", "性价比可以", "很划算", "挺划算", "真划算", "不贵") +
            pos(EvaluationCategory.VALUE, 0.9f, "划算", "实惠", "便宜", "量足", "分量足", "量大", "免费续", "能吃饱") +
            neg(EvaluationCategory.VALUE, 1.4f, "性价比低", "性价比很差", "性价比超低", "不值这个价", "坑钱", "宰客", "价格刺客", "智商税") +
            neg(EvaluationCategory.VALUE, 1.2f, "太贵", "不值", "性价比不高", "性价比差", "太坑", "不划算", "好贵", "死贵", "贵得离谱") +
            neg(EvaluationCategory.VALUE, 0.8f, "有点贵", "偏贵", "略贵", "贵", "量少", "分量少", "缩水", "亏了", "小贵") +
            // ---------------- 氛围 ----------------
            pos(EvaluationCategory.ATMOSPHERE, 1.2f, "氛围感拉满", "氛围超好", "氛围很好", "氛围感十足") +
            pos(
                EvaluationCategory.ATMOSPHERE, 1.0f,
                "氛围感", "氛围不错", "有氛围", "治愈", "惬意", "温馨", "温暖", "浪漫", "有格调", "松弛感"
            ) +
            pos(EvaluationCategory.ATMOSPHERE, 0.8f, "舒服", "舒适", "放松", "安静", "干净", "整洁", "自在", "轻松", "烟火气", "心情好") +
            neg(EvaluationCategory.ATMOSPHERE, 1.1f, "环境差", "环境很差", "氛围差", "氛围很差", "脏乱差", "没氛围", "氛围一般", "环境一般", "扫兴") +
            neg(EvaluationCategory.ATMOSPHERE, 0.9f, "吵闹", "太吵", "很吵", "嘈杂", "拥挤", "太挤", "闷热", "脏", "不干净", "压抑", "乱糟糟") +
            // ---------------- 服务 ----------------
            pos(EvaluationCategory.SERVICE, 1.3f, "服务很好", "服务超好", "服务周到", "服务贴心") +
            pos(EvaluationCategory.SERVICE, 1.0f, "服务好", "服务不错", "态度好", "态度很好", "热情", "周到", "贴心", "上菜快", "不用排队", "响应快") +
            neg(EvaluationCategory.SERVICE, 1.4f, "服务很差", "服务差", "态度很差", "态度差", "服务超差") +
            neg(EvaluationCategory.SERVICE, 1.1f, "爱答不理", "不耐烦", "态度冷漠", "服务冷漠", "上菜慢", "等太久", "排队久", "排队太久", "等了一小时") +
            neg(EvaluationCategory.SERVICE, 0.9f, "排长队", "大排长龙", "等位久", "上菜很慢") +
            // ---------------- 颜值 ----------------
            pos(EvaluationCategory.APPEARANCE, 1.2f, "颜值很高", "颜值超高", "很出片") +
            pos(EvaluationCategory.APPEARANCE, 1.1f, "高颜值", "颜值高", "颜值在线") +
            pos(EvaluationCategory.APPEARANCE, 0.9f, "好看", "漂亮", "精致", "上镜", "出片", "拍照好看", "有设计感") +
            pos(EvaluationCategory.APPEARANCE, 0.7f, "可爱", "大气", "小清新") +
            neg(EvaluationCategory.APPEARANCE, 1.3f, "照骗", "货不对板", "与图片不符", "图文不符") +
            neg(EvaluationCategory.APPEARANCE, 0.8f, "难看", "不上镜", "卖相一般", "卖相差") +
            // ---------------- 避坑 / 踩雷 ----------------
            pos(EvaluationCategory.PITFALL, 1.3f, "没有踩雷", "没踩雷", "没踩坑", "没有踩坑", "不踩雷", "不踩坑", "避坑成功", "没有翻车", "没翻车") +
            neg(EvaluationCategory.PITFALL, 1.5f, "踩雷", "避雷", "踩坑", "踩大雷", "雷区", "大雷") +
            neg(
                EvaluationCategory.PITFALL, 1.4f,
                "劝退", "别去", "千万不要去", "千万别去", "不要去", "不推荐去", "不推荐", "不会再来了",
                "再也不来", "再也不去", "不会再来", "拉黑", "避雷警告"
            ) +
            neg(
                EvaluationCategory.PITFALL, 1.2f,
                "翻车", "被坑", "坑人", "上当", "血亏", "大冤种", "后悔", "名不副实", "徒有其表",
                "不值一去", "浪费时间", "下头", "败好感", "一言难尽"
            ) +
            neg(
                EvaluationCategory.PITFALL, 1.0f,
                "差评", "糟糕", "太差", "很差", "差劲", "离谱", "无语", "恶心", "吐了", "服了", "就这",
                "呵呵", "告辞", "拉胯", "踩了个大坑"
            ) +
            // ---------------- 综合感受 ----------------
            pos(
                EvaluationCategory.GENERAL, 1.5f,
                "强烈推荐", "强烈安利", "超出预期", "太棒了", "好喜欢", "超喜欢", "太喜欢了", "爱了", "爱死",
                "真香", "没白来", "不虚此行"
            ) +
            pos(
                EvaluationCategory.GENERAL, 1.2f,
                "推荐", "必吃", "必点", "必去", "必冲", "宝藏", "安利", "种草", "种草了", "真不错", "完美",
                "无敌", "一绝", "绝了", "绝绝子", "惊艳", "五星", "好评", "会再来", "值得再来", "值得一试",
                "非常满意", "很满意", "开心", "快乐", "满足", "幸福", "感动", "惊喜", "兴奋"
            ) +
            pos(EvaluationCategory.GENERAL, 0.9f, "喜欢", "满意", "值得", "上头", "点赞", "不错") +
            pos(EvaluationCategory.GENERAL, 0.5f, "还可以", "还行", "过得去") +
            neg(EvaluationCategory.GENERAL, 1.5f, "太失望", "非常失望", "很失望", "失望透顶", "极其失望") +
            neg(EvaluationCategory.GENERAL, 1.2f, "失望", "不怎么样", "不咋地", "不咋样") +
            neg(EvaluationCategory.GENERAL, 0.8f, "一般般", "不太行", "不行") +
            neg(EvaluationCategory.GENERAL, 0.6f, "一般", "普通", "凑合", "勉强", "马虎") +
            neg(EvaluationCategory.GENERAL, 1.1f, "糊弄", "敷衍", "没诚意")
        ).sortedByDescending { it.term.length }

    private val LEXICON_BY_FIRST_CHAR: Map<Char, List<LexiconEntry>> = EVALUATION_LEXICON.groupBy { it.term.first() }

    // ---------------------------------------------------------------------
    // 基础工具
    // ---------------------------------------------------------------------

    /** 清洗文本：去掉演示标记、合并空白并去除首尾空白。 */
    fun cleanText(raw: String): String =
        DEMO_MARKERS.replace(raw, " ").replace(WHITESPACE, " ").trim()

    private fun intensifierFactor(token: String): Float = when (token) {
        "极其", "超级", "非常", "巨" -> 1.4f
        "特别", "相当", "十分", "格外", "真的", "超", "太", "很", "贼" -> 1.3f
        "真", "好" -> 1.2f
        "蛮", "挺" -> 1.15f
        else -> 1f
    }

    private fun snippetAround(clause: String, matchIndex: Int, termLength: Int): String {
        val maxLen = 22
        if (clause.length <= maxLen) return clause
        val start = (matchIndex - 8).coerceAtLeast(0)
        val end = (matchIndex + termLength + 10).coerceAtMost(clause.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < clause.length) "…" else ""
        return prefix + clause.substring(start, end) + suffix
    }

    /**
     * 从一段文本中抽取评价词证据：按标点切分句，再在分句内从左到右长词优先扫描；
     * 命中后跳过该词，紧邻前缀用于判定否定 / 程度 / 弱化。
     */
    fun extractFromText(
        text: String,
        source: StanceSource,
        clipId: Long?,
        factId: Long? = null
    ): List<StanceEvidenceItem> {
        val cleaned = cleanText(text)
        if (cleaned.isEmpty()) return emptyList()
        val result = mutableListOf<StanceEvidenceItem>()
        for (rawClause in cleaned.split(CLAUSE_SPLIT)) {
            val clause = rawClause.trim()
            if (clause.isEmpty()) continue
            var cursor = 0
            while (cursor < clause.length) {
                val candidates = LEXICON_BY_FIRST_CHAR[clause[cursor]]
                val entry = candidates?.firstOrNull { clause.startsWith(it.term, cursor) }
                if (entry != null) {
                    val beforeTail = clause.substring(0, cursor).takeLast(6)
                    var rest = beforeTail
                    var negated = false
                    var factor = 1f
                    // 1) 紧邻的融合否定（不太 / 不算 / 不是很 / 没有 …）
                    NEGATION_PATTERN.find(rest)?.let {
                        negated = true
                        rest = rest.dropLast(it.value.length)
                    }
                    // 2) 程度副词（很 / 太 / 超 / 非常 …）
                    INTENSIFIER_PATTERN.find(rest)?.let {
                        factor *= intensifierFactor(it.value)
                        rest = rest.dropLast(it.value.length)
                    }
                    // 3) 否定 + 程度（没有很好吃 → 没有 + 很 + 好吃）
                    if (!negated) {
                        NEGATION_PATTERN.find(rest)?.let {
                            negated = true
                            rest = rest.dropLast(it.value.length)
                        }
                    }
                    // 4) 弱化词（有点 / 稍微 / 略 …）
                    SOFTENER_PATTERN.find(rest)?.let {
                        factor *= SOFTENER_FACTOR
                        rest = rest.dropLast(it.value.length)
                    }
                    if (negated) factor *= NEGATION_FACTOR
                    val polarity = if (negated) entry.polarity.inverted() else entry.polarity
                    val weight = (entry.weight * factor).coerceIn(WEIGHT_MIN, WEIGHT_MAX)
                    result += StanceEvidenceItem(
                        clipId = clipId,
                        factId = factId,
                        source = source,
                        category = entry.category,
                        polarity = polarity,
                        term = entry.term,
                        snippet = snippetAround(clause, cursor, entry.term.length),
                        weight = weight,
                        negated = negated
                    )
                    cursor += entry.term.length
                } else {
                    cursor++
                }
            }
        }
        return result
    }

    // ---------------------------------------------------------------------
    // 事实核对整理
    // ---------------------------------------------------------------------

    fun classifyFactKind(category: String, label: String, valueText: String): FactKind {
        val cat = category.trim().uppercase(Locale.US)
        val text = label + valueText
        return when {
            cat == "PRICE" -> FactKind.PRICE
            cat == "TIME" -> FactKind.TIME
            cat == "PLACE" -> if (text.contains("店名") || text.contains("名称") || text.contains("名字")) {
                FactKind.NAME
            } else {
                FactKind.LOCATION
            }
            text.contains("推荐") || text.contains("招牌") || text.contains("必点") || text.contains("必吃") || text.contains("特色菜") ->
                FactKind.RECOMMEND
            text.contains("价格") || text.contains("人均") || text.contains("元") || text.contains("¥") || text.contains("￥") ->
                FactKind.PRICE
            text.contains("地址") || text.contains("地点") || text.contains("位于") || text.contains("路") || text.contains("街") ->
                FactKind.LOCATION
            text.contains("营业") || text.contains("时间") -> FactKind.TIME
            else -> FactKind.OTHER
        }
    }

    /** 整理事实核对条目：有效已核对 / 待裁决冲突 / 未核对。 */
    fun supportFacts(facts: List<StanceFactInput>): List<FactSupportItem> =
        facts.map { fact ->
            val state = FactConflictState.fromNameSafe(fact.conflictState)
            FactSupportItem(
                factId = fact.factId,
                clipId = fact.clipId,
                kind = classifyFactKind(fact.category, fact.label, fact.valueText),
                label = cleanText(fact.label),
                valueText = cleanText(fact.valueText),
                verified = FactConflictEngine.isEffectivelyVerified(fact.verified, state),
                pendingConflict = state == FactConflictState.PENDING,
                conflictState = state.name,
                sourceType = fact.sourceType
            )
        }

    // ---------------------------------------------------------------------
    // 立场推断
    // ---------------------------------------------------------------------

    /** 由正 / 负向评价权重确定性推断立场（阈值见 docs 与单测）。 */
    fun inferStance(positiveWeight: Float, negativeWeight: Float): UserStance {
        val pos = positiveWeight.coerceAtLeast(0f)
        val neg = negativeWeight.coerceAtLeast(0f)
        val total = pos + neg
        if (total < NEUTRAL_TOTAL_THRESHOLD) return UserStance.NEUTRAL
        val posShare = pos / total
        val negShare = neg / total
        val hasPos = pos > 0f
        val hasNeg = neg > 0f
        return when {
            hasPos && hasNeg && posShare < 0.65f && negShare < 0.65f -> UserStance.MIXED
            posShare >= 0.65f ->
                if (posShare >= 0.75f && pos - neg >= 2.0f) UserStance.RECOMMEND else UserStance.LEAN_RECOMMEND
            negShare >= 0.65f ->
                if (negShare >= 0.75f && neg - pos >= 2.0f) UserStance.AVOID else UserStance.LEAN_AVOID
            else -> UserStance.MIXED
        }
    }

    /** 置信度 0..100：由证据总量与正负差值占比决定；无证据时最低。 */
    fun confidenceOf(stance: UserStance, positiveWeight: Float, negativeWeight: Float): Int {
        val pos = positiveWeight.coerceAtLeast(0f)
        val neg = negativeWeight.coerceAtLeast(0f)
        val total = pos + neg
        if (stance == UserStance.NEUTRAL) {
            return if (total < 0.01f) 25 else 38
        }
        val margin = if (total > 0f) abs(pos - neg) / total else 0f
        return (40f + margin * 25f + min(total, 6f) * 5f).roundToInt().coerceIn(20, 95)
    }

    // ---------------------------------------------------------------------
    // 入口：抽取 + 立场推断
    // ---------------------------------------------------------------------

    /** 抽取并推断用户真实立场（纯函数：同一输入必得同一输出）。 */
    fun extract(input: StanceInput): StanceReport {
        val clips = input.clips
            .filter { it.durationMs > 0L }
            .sortedWith(compareBy({ it.orderIndex }, { it.clipId }))

        // 1) 片段口述 / 字幕：互相包含时只取较长者，避免同一句被判重
        val clipEvidences = LinkedHashMap<Long, List<StanceEvidenceItem>>()
        val clipHasSpeech = mutableMapOf<Long, Boolean>()
        for (clip in clips) {
            val voice = cleanText(clip.voiceNote)
            val subtitle = cleanText(clip.subtitleText)
            clipHasSpeech[clip.clipId] = voice.isNotEmpty() || subtitle.isNotEmpty()
            clipEvidences[clip.clipId] = when {
                voice.isEmpty() && subtitle.isEmpty() -> emptyList()
                voice.isEmpty() -> extractFromText(subtitle, StanceSource.SUBTITLE, clip.clipId)
                subtitle.isEmpty() -> extractFromText(voice, StanceSource.VOICE, clip.clipId)
                voice == subtitle || voice.contains(subtitle) -> extractFromText(voice, StanceSource.VOICE, clip.clipId)
                subtitle.contains(voice) -> extractFromText(subtitle, StanceSource.SUBTITLE, clip.clipId)
                else -> extractFromText(voice, StanceSource.VOICE, clip.clipId) +
                    extractFromText(subtitle, StanceSource.SUBTITLE, clip.clipId)
            }
        }

        // 2) 事实核对：结构化投影 + 文本中的评价词
        val factSupports = supportFacts(input.facts)
        val factEvidences = mutableListOf<StanceEvidenceItem>()
        input.facts.forEachIndexed { idx, fact ->
            val support = factSupports[idx]
            val shown = support.shortText()
            if (shown.isBlank()) return@forEachIndexed
            val extracted = extractFromText(shown, StanceSource.FACT, support.clipId, support.factId)
            extracted.forEach { ev ->
                factEvidences += ev.copy(snippet = "「${shown.take(24)}」")
            }
        }

        val allEvidences: List<StanceEvidenceItem> =
            clips.flatMap { clipEvidences[it.clipId].orEmpty() } + factEvidences

        // 3) 片段级评价投影
        val evidencesByClip = allEvidences.filter { it.clipId != null }.groupBy { it.clipId!! }
        val clipImpressions = clips.map { clip ->
            val evs = evidencesByClip[clip.clipId].orEmpty()
            val clipFacts = factSupports.filter { it.clipId == clip.clipId }
            ClipStanceImpression(
                clipId = clip.clipId,
                orderIndex = clip.orderIndex,
                positiveWeight = evs.filter { it.polarity == EvaluationPolarity.POSITIVE }.sumOf { it.weight.toDouble() }.toFloat(),
                negativeWeight = evs.filter { it.polarity == EvaluationPolarity.NEGATIVE }.sumOf { it.weight.toDouble() }.toFloat(),
                evidences = evs,
                verifiedFactCount = clipFacts.count { it.verified },
                factCount = clipFacts.size,
                pendingConflictCount = clipFacts.count { it.pendingConflict },
                isUsableShot = clip.qualityUsable,
                hasSpeech = clipHasSpeech[clip.clipId] == true
            )
        }

        // 4) 总体权重与立场
        val positiveWeight = allEvidences.filter { it.polarity == EvaluationPolarity.POSITIVE }.sumOf { it.weight.toDouble() }.toFloat()
        val negativeWeight = allEvidences.filter { it.polarity == EvaluationPolarity.NEGATIVE }.sumOf { it.weight.toDouble() }.toFloat()
        val totalWeight = positiveWeight + negativeWeight
        val positiveShare = if (totalWeight > 0f) positiveWeight / totalWeight else 0.5f
        val stance = inferStance(positiveWeight, negativeWeight)
        val confidence = confidenceOf(stance, positiveWeight, negativeWeight)

        val categoryScores = EvaluationCategory.entries.mapNotNull { cat ->
            val posW = allEvidences.filter { it.category == cat && it.polarity == EvaluationPolarity.POSITIVE }
                .sumOf { it.weight.toDouble() }.toFloat()
            val negW = allEvidences.filter { it.category == cat && it.polarity == EvaluationPolarity.NEGATIVE }
                .sumOf { it.weight.toDouble() }.toFloat()
            if (posW + negW > 0f) CategoryStanceScore(cat, posW, negW) else null
        }

        val positiveTerms = summarizeTerms(allEvidences, EvaluationPolarity.POSITIVE)
        val negativeTerms = summarizeTerms(allEvidences, EvaluationPolarity.NEGATIVE)

        val gaps = mutableListOf<String>()
        if (allEvidences.isEmpty()) {
            gaps += "未从口述场记 / 字幕 / 事实核对中抽取到明确评价词：立场按中性处理，不臆测语气、方言或复杂反讽"
        }
        val pendingCount = factSupports.count { it.pendingConflict }
        if (pendingCount > 0) {
            gaps += "有 $pendingCount 条口述与画面冲突待裁决：相关事实未计为已核对依据"
        }
        val unverifiedCount = factSupports.count { !it.verified && !it.pendingConflict }
        if (unverifiedCount > 0) {
            gaps += "有 $unverifiedCount 条事实尚未核对：未计入已核对事实依据"
        }

        val summaryLine = buildSummaryLine(positiveTerms, negativeTerms, positiveWeight, negativeWeight)
        val stanceLine = buildStanceLine(stance, positiveTerms, negativeTerms, positiveWeight, negativeWeight, allEvidences.isEmpty())

        return StanceReport(
            stance = stance,
            confidence = confidence,
            positiveWeight = positiveWeight,
            negativeWeight = negativeWeight,
            positiveShare = positiveShare,
            evidences = allEvidences,
            clipImpressions = clipImpressions,
            categoryScores = categoryScores,
            factSupports = factSupports,
            topPositiveTerms = positiveTerms,
            topNegativeTerms = negativeTerms,
            summaryLine = summaryLine,
            stanceLine = stanceLine,
            gaps = gaps
        )
    }

    private fun summarizeTerms(
        evidences: List<StanceEvidenceItem>,
        polarity: EvaluationPolarity
    ): List<TermSummary> {
        val grouped = LinkedHashMap<String, TermSummary>()
        for (ev in evidences) {
            if (ev.polarity != polarity) continue
            val key = "${ev.category.name}:${ev.term}"
            val old = grouped[key]
            grouped[key] = if (old == null) {
                TermSummary(ev.term, ev.category, ev.polarity, 1, ev.weight)
            } else {
                old.copy(count = old.count + 1, weight = old.weight + ev.weight)
            }
        }
        return grouped.values.sortedWith(
            compareByDescending<TermSummary> { it.weight }
                .thenByDescending { it.count }
                .thenBy { it.category.ordinal }
                .thenBy { it.term }
        )
    }

    private fun buildSummaryLine(
        positiveTerms: List<TermSummary>,
        negativeTerms: List<TermSummary>,
        positiveWeight: Float,
        negativeWeight: Float
    ): String {
        fun join(terms: List<TermSummary>): String =
            if (terms.isEmpty()) "无" else terms.take(4).joinToString("、") { it.chipLabel() }
        return "正向 ${fmt(positiveWeight)}（${join(positiveTerms)}）· 负向 ${fmt(negativeWeight)}（${join(negativeTerms)}）"
    }

    private fun buildStanceLine(
        stance: UserStance,
        positiveTerms: List<TermSummary>,
        negativeTerms: List<TermSummary>,
        positiveWeight: Float,
        negativeWeight: Float,
        noEvidence: Boolean
    ): String {
        fun terms(terms: List<TermSummary>): String =
            if (terms.isEmpty()) "无" else terms.take(3).joinToString("、") { it.term }
        val facts = when {
            noEvidence -> "未从口述场记、字幕或事实核对中抽取到评价词"
            positiveWeight > 0f && negativeWeight > 0f ->
                "正向评价「${terms(positiveTerms)}」（${fmt(positiveWeight)}）与负向评价「${terms(negativeTerms)}」（${fmt(negativeWeight)}）并存"
            positiveWeight > 0f -> "正向评价「${terms(positiveTerms)}」（${fmt(positiveWeight)}），未见负向评价"
            else -> "负向评价「${terms(negativeTerms)}」（${fmt(negativeWeight)}），未见正向评价"
        }
        val conclusion = when (stance) {
            UserStance.RECOMMEND -> "推断真实立场为「${stance.label}」：以推荐、种草表达为主，适合优先出种草攻略版"
            UserStance.LEAN_RECOMMEND -> "推断真实立场为「${stance.label}」：认可多于吐槽，适合优先出种草攻略版"
            UserStance.MIXED -> "推断真实立场为「${stance.label}」：有认可也有明确槽点，适合分版本同时呈现亮点与吐槽"
            UserStance.NEUTRAL -> "推断真实立场为「${stance.label}」：以记录为主，不做推荐或劝退包装"
            UserStance.LEAN_AVOID -> "推断真实立场为「${stance.label}」：槽点多于认可，适合以吐槽 / 避坑口吻呈现"
            UserStance.AVOID -> "推断真实立场为「${stance.label}」：负向评价占主导，建议优先出吐槽版与避坑攻略版"
        }
        return "$facts；$conclusion。"
    }

    private fun fmt(v: Float): String = String.format(Locale.US, "%.1f", v)
}
