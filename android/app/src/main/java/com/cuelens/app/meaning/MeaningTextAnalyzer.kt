package com.cuelens.app.meaning

import java.util.Locale
import kotlin.math.roundToLong

/**
 * 任务卡 08 · 文本归一化与可解释词法分析（纯 Kotlin，无 Android 依赖，可 JVM 单测）。
 *
 * 词法单元只保留对「本意」有影响的部分，其余作为可精简内容剔除（不参与差异比较）：
 * - 关键单元：否定词（#NEG）、转折（#CON / #CONC）、范围限定（#RESTRICT）、全称 / 扩大范围（#ALL）、数值与单位（#Q:维度:换算值）；
 * - 可精简单元：口癖 / 填充词、主观标记（我觉得 / 说实话 …）、程度副词、弱化词、连接词、句末语气词与常见助词（的 / 了 / 着 …）；
 * - 同义替换与常见错别字：归一到同一标准词（推荐 / 适合 / 看到 / 插座 / 实惠 …；坐→座、帐→账、象→像、做→作、需→须、即→既、得→的）；
 * - 固定积极说法（不错 / 没踩雷 / 不虚此行 …）不按否定词处理，避免「不错 → 很好」被误报为否定词丢失；
 * - 数值与单位（含中文数字、半小时=30 分钟、块=元、毛/角=0.1 元）统一换算，单位为「MONEY / DISCOUNT」的价格变化由上层转交事实核对。
 *
 * 复杂反讽、方言、词表外改写不识别；这是本检查的已知漏报边界，界面与报告如实说明。
 */
internal object MeaningText {

    private val DEMO_MARKERS = Regex("\\[演示数据]|【演示数据】")
    private val VOICE_TAGS = Regex("\\[打标·[^\\]]*]")
    private val WHITESPACE = Regex("\\s+")

    /** 清洗展示 / 比较文本（保留句子标点用于读音与阅读，仅去掉演示标记、打标标签与多余空白）。 */
    fun clean(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(DEMO_MARKERS, " ")
            .replace(VOICE_TAGS, " ")
            .replace(WHITESPACE, " ")
            .trim()
    }

    /** 是否含可比较的文字内容（只有标点 / 空白视为空）。 */
    fun hasComparableContent(raw: String): Boolean = clean(raw).any { it.isLetterOrDigit() }
}

internal enum class MeaningUnitKind {
    NEGATION,
    CONTRAST,
    CONCESSION,
    SCOPE_RESTRICT,
    SCOPE_UNIVERSAL,
    QUANTITY,
    CONTENT
}

internal data class MeaningQuantity(
    val dimension: String,
    val numeral: Double,
    /** 换算到该维度基准单位后的数值（时间→秒，金额→元，长度→米，重量→克）。 */
    val canonicalAmount: Double,
    val canonicalUnit: String,
    val unitSurface: String,
    val isPrice: Boolean,
    val ordinal: Boolean
) {
    val keyAmount: Long get() = (canonicalAmount * 1000.0).roundToLong()
}

internal data class MeaningUnit(
    val start: Int,
    val end: Int,
    val surface: String,
    val kind: MeaningUnitKind,
    val normKey: String,
    val quantity: MeaningQuantity? = null
) {
    val isStanceMarker: Boolean
        get() = kind == MeaningUnitKind.NEGATION || kind == MeaningUnitKind.CONTRAST ||
            kind == MeaningUnitKind.CONCESSION || kind == MeaningUnitKind.SCOPE_RESTRICT ||
            kind == MeaningUnitKind.SCOPE_UNIVERSAL ||
            (kind == MeaningUnitKind.QUANTITY && quantity?.isPrice != true)
}

internal data class MeaningTextAnalysis(
    val text: String,
    val units: List<MeaningUnit>
)

/**
 * 词法分析器：从左到右扫描，同位置按优先级与最长匹配。
 * 返回的 [MeaningUnit.start]/[end] 是清洗后文本的字符下标，可直接用于界面高亮。
 */
internal object MeaningTextAnalyzer {

    private data class Word(val surface: String, val kind: MeaningUnitKind, val normKey: String? = null)

    /** 固定说法：不按否定词处理，映射到标准内容（空串 = 可精简连接词，不产生单元）。 */
    private val IDIOMS: List<Pair<String, String>> = listOf(
        "不错" to "好",
        "不赖" to "好",
        "没白来" to "值得",
        "不虚此行" to "值得",
        "没有踩雷" to "省心",
        "没有踩坑" to "省心",
        "没踩雷" to "省心",
        "没踩坑" to "省心",
        "不踩雷" to "省心",
        "不踩坑" to "省心",
        "不便宜" to "贵",
        "不贵" to "实惠",
        "不得不" to "必须",
        "不能不" to "必须",
        "差不多" to "差不多",
        "无所谓" to "无所谓",
        "不管" to "",
        "不论" to "",
        "无论" to "",
        "不仅" to "",
        "不但" to "",
        "不只" to ""
    ).sortedByDescending { it.first.length }

    /** 含否定 / 程度 / 全称字样但本身是普通内容的词，优先按内容词处理，避免被误拆。 */
    private val PROTECTED_CONTENT: List<String> = listOf(
        "超市", "认真", "真实", "真相", "了解", "目的", "的确", "着急", "太阳", "太空", "太太",
        "成都", "首都", "京都", "都市", "别人", "区别", "告别", "分别", "类别", "性别", "个别",
        "识别", "级别", "一下午", "一下子"
    ).sortedByDescending { it.length }

    /** 可精简的多字词：口癖、主观标记、程度 / 弱化、连接词、句末语气（单字助词另见 [PARTICLE_CHARS]）。 */
    private val DROPPABLE: List<String> = listOf(
        "我个人觉得", "我个人认为", "个人觉得", "我个人", "我觉得", "我感觉", "我觉着",
        "说实话", "讲真", "老实说", "不瞒你说", "在我看来", "总的来说", "整体来说", "怎么说呢",
        "你知道吧", "你知道", "跟你说", "我跟你讲", "就是说",
        "其实", "反正", "然后", "而且", "并且", "还有", "以及", "另外", "同时", "加上", "再说",
        "结果", "于是", "接着", "所以", "因为", "那么", "这么", "如此",
        "真的", "非常", "特别", "超级", "相当", "十分", "格外", "极其", "比较", "还算",
        "有点儿", "有一点", "有点", "稍微", "略微", "越来越", "偏", "太", "很", "挺", "超", "蛮", "真", "贼", "巨",
        "也", "还", "就", "才", "又", "再",
        "那个", "就是", "一下",
        "嗯", "呃", "啊", "哦", "哈", "呀", "嘛", "呢", "吧", "啦", "哟", "哇", "诶", "哎", "额"
    ).sortedByDescending { it.length }

    private val CONTRAST: List<String> = listOf("但是", "可是", "然而", "不过", "反倒", "反而", "偏偏", "却", "但")
        .sortedByDescending { it.length }
    private val CONCESSION: List<String> = listOf("虽然", "尽管", "虽说", "固然", "哪怕", "即使", "就算")
        .sortedByDescending { it.length }

    private val NEGATION: List<String> = listOf(
        "从来没有", "从来没", "从来不", "不可以", "不需要", "没有", "不是", "不太", "不算", "并不", "并没",
        "并未", "从未", "从没", "从不", "不要", "不用", "不能", "不会", "不可", "不必", "无需", "无须",
        "无法", "未能", "未曾", "毫无", "不", "没", "未", "别", "勿"
    ).sortedByDescending { it.length }

    private val RESTRICT: List<String> = listOf(
        "只有", "只是", "仅限", "仅限于", "部分", "有的", "有些", "个别", "偶尔", "有时", "有时候",
        "至少", "单单", "单独", "只", "仅"
    ).sortedByDescending { it.length }

    private val UNIVERSAL: List<String> = listOf(
        "每一家", "每一个", "每一杯", "每一份", "每一排", "每一种", "所有人", "所有店", "任何时候",
        "全店", "全部", "所有", "全都", "统统", "一律", "任何", "每个", "每家", "每间", "每人",
        "一直", "总是", "永远", "处处", "人人", "整家", "整个", "整间", "整天", "全城", "全网",
        "全天", "全程", "都"
    ).sortedByDescending { it.length }

    /** 同义替换（长词优先）→ 标准内容。 */
    private val SYNONYMS: List<Pair<String, String>> = listOf(
        "性价比不错" to "实惠", "性价比可以" to "实惠", "性价比高" to "实惠",
        "咖啡店" to "咖啡店", "咖啡馆" to "咖啡店", "咖啡厅" to "咖啡店", "咖啡屋" to "咖啡店",
        "店里" to "店里", "店内" to "店里", "店里面" to "店里",
        "看到" to "看到", "看见" to "看到", "见到" to "看到",
        "插座" to "插座", "插口" to "插座", "插孔" to "插座", "插坐" to "插座", "电源" to "插座",
        "加糖" to "加糖", "放糖" to "加糖", "添糖" to "加糖",
        "加冰" to "加冰", "放冰" to "加冰",
        "推荐" to "推荐", "力荐" to "推荐", "安利" to "推荐", "种草" to "推荐", "强推" to "推荐",
        "建议" to "推荐",
        "适合" to "适合", "适宜" to "适合", "合适" to "适合", "适于" to "适合",
        "自习" to "自习", "学习" to "自习", "看书" to "自习",
        "排队" to "排队", "等位" to "排队", "等座" to "排队",
        "营业" to "营业", "开门" to "营业", "开店" to "营业",
        "实惠" to "实惠", "便宜" to "实惠", "划算" to "实惠",
        "昂贵" to "贵", "小贵" to "贵", "贵" to "贵",
        "好吃" to "好吃", "美味" to "好吃", "可口" to "好吃", "味美" to "好吃",
        "环境" to "环境", "氛围" to "环境", "气氛" to "环境",
        "安静" to "安静", "清净" to "安静", "清静" to "安静", "幽静" to "安静",
        "舒服" to "舒服", "舒适" to "舒服", "惬意" to "舒服", "自在" to "舒服",
        "光线" to "光线", "采光" to "光线",
        "价格" to "价格", "价钱" to "价格", "价位" to "价格",
        "分量" to "分量", "份量" to "分量",
        "试了" to "试了", "试过" to "试了", "尝了" to "试了", "尝过" to "试了", "喝了" to "试了", "喝过" to "试了",
        "这一杯" to "这杯", "那杯" to "那杯", "这一家" to "这家", "那家" to "那家",
        "这一排" to "这排", "那一排" to "那排", "这一个" to "这个", "那一个" to "那个",
        "这一份" to "这份", "那一份" to "那份", "这一款" to "这款", "那一款" to "那款"
    ).sortedByDescending { it.first.length }

    /** 由同义替换 / 固定说法产出的标准内容词（多字），另一侧原文出现同词时也按整词单元匹配。 */
    private val CANONICAL_WORDS: List<String> = (
        IDIOMS.map { it.second } + SYNONYMS.map { it.second } + PROTECTED_CONTENT
        ).filter { it.length >= 2 }.distinct().sortedByDescending { it.length }

    private val TYPO_CHARS: Map<Char, Char> = mapOf(
        '坐' to '座',
        '帐' to '账',
        '象' to '像',
        '做' to '作',
        '需' to '须',
        '即' to '既',
        '得' to '的'
    )

    private val PARTICLE_CHARS: Set<Char> = setOf('的', '了', '着', '吗', '呢', '吧', '啊', '呀', '嘛', '哦', '哈', '啦', '哟', '哇', '诶', '哎', '额')

    private val NUMERAL = "(?:[0-9]+(?:\\.[0-9]+)?|[零〇一二两三四五六七八九十百千万半]+)"
    private val QUANTITY_UNITS = listOf(
        "个小时", "分钟", "小时", "钟头", "刻钟", "秒钟", "秒", "个月", "周", "天", "年",
        "块钱", "块", "元", "圆", "毛", "角", "折", "公里", "千米", "公斤", "千克", "斤", "米",
        "号线", "站", "杯", "瓶", "个", "份", "件", "位", "人", "家", "间", "层", "楼", "次", "回", "遍",
        "%", "度"
    ).sortedByDescending { it.length }

    private val QUANTITY_REGEX: Regex = Regex(
        "(第)?($NUMERAL)\\s*(" + QUANTITY_UNITS.joinToString("|") { Regex.escape(it) } + ")"
    )
    private val TIME_POINT_REGEX: Regex = Regex(
        "(第)?($NUMERAL)点(半)?(?=半|钟|整|开|关|营业|到|左右|前|后|开始|结束|上班)"
    )

    private data class UnitDef(
        val dimension: String,
        val canonicalUnit: String,
        val factor: Double,
        val isPrice: Boolean = false
    )

    private fun unitDef(surface: String): UnitDef? = when (surface) {
        "秒钟", "秒" -> UnitDef("TIME", "秒", 1.0)
        "分钟" -> UnitDef("TIME", "分钟", 60.0)
        "个小时", "小时", "钟头" -> UnitDef("TIME", "小时", 3600.0)
        "刻钟" -> UnitDef("TIME", "刻钟", 900.0)
        "天" -> UnitDef("TIME", "天", 86_400.0)
        "周" -> UnitDef("TIME", "周", 604_800.0)
        "个月", "月" -> UnitDef("TIME", "个月", 2_592_000.0)
        "年" -> UnitDef("TIME", "年", 31_536_000.0)
        "元", "圆", "块", "块钱" -> UnitDef("MONEY", "元", 1.0, isPrice = true)
        "毛", "角" -> UnitDef("MONEY", "元", 0.1, isPrice = true)
        "折" -> UnitDef("DISCOUNT", "折", 1.0, isPrice = true)
        "杯" -> UnitDef("COUNT_VESSEL", "杯", 1.0)
        "瓶" -> UnitDef("COUNT_VESSEL", "瓶", 1.0)
        "个", "份", "件" -> UnitDef("COUNT_ITEM", "个", 1.0)
        "位", "人" -> UnitDef("COUNT_PERSON", "人", 1.0)
        "家", "间" -> UnitDef("COUNT_STORE", "家", 1.0)
        "层", "楼" -> UnitDef("COUNT_FLOOR", "层", 1.0)
        "次", "回", "遍" -> UnitDef("COUNT_TIMES", "次", 1.0)
        "号线" -> UnitDef("COUNT_LINE", "号线", 1.0)
        "站" -> UnitDef("COUNT_STATION", "站", 1.0)
        "米" -> UnitDef("DISTANCE", "米", 1.0)
        "公里", "千米" -> UnitDef("DISTANCE", "公里", 1000.0)
        "斤" -> UnitDef("WEIGHT", "斤", 500.0)
        "公斤", "千克" -> UnitDef("WEIGHT", "公斤", 1000.0)
        "%" -> UnitDef("PERCENT", "%", 1.0)
        "度" -> UnitDef("TEMPERATURE", "度", 1.0)
        else -> null
    }

    // ---------------------------------------------------------------------
    // 入口
    // ---------------------------------------------------------------------

    fun analyze(raw: String): MeaningTextAnalysis = analyzeCleaned(MeaningText.clean(raw))

    fun analyzeCleaned(text: String): MeaningTextAnalysis {
        val units = mutableListOf<MeaningUnit>()
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            if (ch.isWhitespace() || isPunctuation(ch)) {
                i++
                continue
            }
            val next = scanAt(text, i, units)
            i = if (next > i) next else i + 1
        }
        return MeaningTextAnalysis(text, units)
    }

    private fun isPunctuation(ch: Char): Boolean {
        if (ch.isLetterOrDigit()) return false
        return ch != '%' && ch != '¥' && ch != '￥'
    }

    /** 在位置 [i] 尝试所有规则；命中返回新的下标，未命中返回 [i]。 */
    private fun scanAt(text: String, i: Int, out: MutableList<MeaningUnit>): Int {
        val ch = text[i]
        // 1) 固定说法（不错 / 没踩雷 / 不得不 …）
        IDIOMS.firstOrNull { text.startsWith(it.first, i) }?.let { (surface, canonical) ->
            val end = i + surface.length
            if (canonical.isNotEmpty()) emitCanonical(canonical, i, end, surface, out)
            return end
        }
        // 2) 受保护内容词（超市 / 成都 / 了解 …）
        PROTECTED_CONTENT.firstOrNull { text.startsWith(it, i) }?.let { word ->
            out += MeaningUnit(i, i + word.length, word, MeaningUnitKind.CONTENT, "w:$word")
            return i + word.length
        }
        // 3) 可精简词（口癖 / 主观标记 / 程度 / 弱化 / 连接词 / 语气词）
        DROPPABLE.firstOrNull { text.startsWith(it, i) }?.let { return i + it.length }
        // 4) 转折 / 让步
        CONTRAST.firstOrNull { text.startsWith(it, i) }?.let { word ->
            out += MeaningUnit(i, i + word.length, word, MeaningUnitKind.CONTRAST, "#CON")
            return i + word.length
        }
        CONCESSION.firstOrNull { text.startsWith(it, i) }?.let { word ->
            out += MeaningUnit(i, i + word.length, word, MeaningUnitKind.CONCESSION, "#CONC")
            return i + word.length
        }
        // 5) 否定
        NEGATION.firstOrNull { text.startsWith(it, i) }?.let { word ->
            out += MeaningUnit(i, i + word.length, word, MeaningUnitKind.NEGATION, "#NEG")
            return i + word.length
        }
        // 6) 范围限定 / 全称
        RESTRICT.firstOrNull { text.startsWith(it, i) }?.let { word ->
            // 单字「只」紧跟在数字后多为量词（一只 / 两只），按内容处理
            val prevChar = text.getOrNull(i - 1)
            val measureWord = word == "只" && prevChar != null && (prevChar.isDigit() || prevChar in "一二两三四五六七八九十半")
            if (!measureWord) {
                out += MeaningUnit(i, i + word.length, word, MeaningUnitKind.SCOPE_RESTRICT, "#RESTRICT")
                return i + word.length
            }
        }
        UNIVERSAL.firstOrNull { text.startsWith(it, i) }?.let { word ->
            out += MeaningUnit(i, i + word.length, word, MeaningUnitKind.SCOPE_UNIVERSAL, "#ALL")
            return i + word.length
        }
        // 7) 数值 + 单位（含时间点「九点半」）
        TIME_POINT_REGEX.matchAt(text, i)?.let { m ->
            val numeral = parseNumber(m.groupValues[2]) ?: return@let
            val half = m.groupValues[3].isNotBlank()
            val end = m.range.last + 1
            val amount = numeral + if (half) 0.5 else 0.0
            val q = MeaningQuantity(
                dimension = "TIME_POINT",
                numeral = amount,
                canonicalAmount = amount,
                canonicalUnit = "点",
                unitSurface = if (half) "点半" else "点",
                isPrice = false,
                ordinal = m.groupValues[1].isNotBlank()
            )
            out += MeaningUnit(i, end, text.substring(i, end), MeaningUnitKind.QUANTITY, "q:${q.dimension}:${q.keyAmount}", q)
            return end
        }
        QUANTITY_REGEX.matchAt(text, i)?.let { m ->
            val unitSurface = m.groupValues[3]
            val def = unitDef(unitSurface)
            val numeral = parseNumber(m.groupValues[2])
            if (def != null && numeral != null) {
                val end = m.range.last + 1
                val q = MeaningQuantity(
                    dimension = def.dimension,
                    numeral = numeral,
                    canonicalAmount = numeral * def.factor,
                    canonicalUnit = def.canonicalUnit,
                    unitSurface = unitSurface,
                    isPrice = def.isPrice,
                    ordinal = m.groupValues[1].isNotBlank()
                )
                out += MeaningUnit(i, end, text.substring(i, end), MeaningUnitKind.QUANTITY, "q:${q.dimension}:${q.keyAmount}", q)
                return end
            }
        }
        // 8) 同义替换 → 标准内容
        SYNONYMS.firstOrNull { text.startsWith(it.first, i) }?.let { (surface, canonical) ->
            val end = i + surface.length
            emitCanonical(canonical, i, end, surface, out)
            return end
        }
        // 9) 标准内容词（另一侧直接写标准词时保持一致匹配）
        CANONICAL_WORDS.firstOrNull { text.startsWith(it, i) }?.let { word ->
            out += MeaningUnit(i, i + word.length, word, MeaningUnitKind.CONTENT, "w:$word")
            return i + word.length
        }
        // 10) 单字：错别字归一 / 助词剔除 / 普通内容
        val mapped = TYPO_CHARS[ch] ?: ch
        if (mapped in PARTICLE_CHARS) return i + 1
        if (!mapped.isWhitespace() && !isPunctuation(mapped) && mapped.isLetterOrDigit()) {
            out += MeaningUnit(i, i + 1, ch.toString(), MeaningUnitKind.CONTENT, "c:${mapped.lowercaseChar()}")
            return i + 1
        }
        return i + 1
    }

    /** 把标准内容再分词成单元：多字标准词 → w:词；单字 → c:字（与原文直接出现的标准词保持同一键）。 */
    private fun emitCanonical(canonical: String, rawStart: Int, rawEnd: Int, rawSurface: String, out: MutableList<MeaningUnit>) {
        var i = 0
        var first = true
        while (i < canonical.length) {
            val word = CANONICAL_WORDS.firstOrNull { canonical.startsWith(it, i) }
            if (word != null) {
                out += MeaningUnit(rawStart, rawEnd, if (first) rawSurface else word, MeaningUnitKind.CONTENT, "w:$word")
                i += word.length
                first = false
                continue
            }
            val ch = canonical[i]
            val mapped = TYPO_CHARS[ch] ?: ch
            if (mapped !in PARTICLE_CHARS && mapped.isLetterOrDigit()) {
                out += MeaningUnit(rawStart, rawEnd, if (first) rawSurface else ch.toString(), MeaningUnitKind.CONTENT, "c:${mapped.lowercaseChar()}")
                first = false
            }
            i++
        }
    }

    /** 解析阿拉伯数字或中文数字（支持 半 / 两 / 十 / 百 / 千 / 万）。 */
    internal fun parseNumber(raw: String): Double? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        if (s == "半") return 0.5
        if (s.all { it.isDigit() || it == '.' }) return s.toDoubleOrNull()
        var total = 0.0
        var section = 0.0
        var number = 0.0
        for (c in s) {
            when (c) {
                '零', '〇' -> Unit
                '一' -> number = 1.0
                '二', '两' -> number = 2.0
                '三' -> number = 3.0
                '四' -> number = 4.0
                '五' -> number = 5.0
                '六' -> number = 6.0
                '七' -> number = 7.0
                '八' -> number = 8.0
                '九' -> number = 9.0
                '十' -> {
                    if (number == 0.0) number = 1.0
                    section += number * 10.0
                    number = 0.0
                }
                '百' -> {
                    section += number * 100.0
                    number = 0.0
                }
                '千' -> {
                    section += number * 1000.0
                    number = 0.0
                }
                '万' -> {
                    total += (section + number) * 10000.0
                    section = 0.0
                    number = 0.0
                }
                else -> return null
            }
        }
        return total + section + number
    }

    /** 中文数字解析的兜底：保留给格式化工具与测试使用。 */
    internal fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else String.format(Locale.US, "%.2f", value)
}
