package com.cuelens.app.fact

import com.cuelens.app.model.FactCategory
import kotlin.math.abs

/**
 * 口述 vs 画面事实冲突提醒（防幻觉 2.0）· 纯 Kotlin 归一化 / 比对 / 裁决状态机。
 *
 * 输入为口述事实（场记 / 字幕抽取的 [FactSourceTypes.VOICE] 事实）与画面 OCR 事实
 * （招牌 / 菜单抽取的 [FactSourceTypes.VISUAL_OCR] 事实），输出可直接落库的标注行与逐条比对结论；
 * 不依赖 Android / Room / 网络，全部逻辑可在 JVM 单测中直接验证。
 *
 * 判定原则（宁可提示人工裁决，不替用户下结论）：
 * - 价格：抽取货币标记附近的全部数值（兼容 ¥/￥/RMB/元/块/圆/千分位/小数/区间/免费/裸数字），数值有交集即一致，无交集即冲突；
 * - 店名 / 地点：全半角、标点、括号分店、门牌 / 方位 / 总店分店等后缀、经营类型后缀（咖啡馆 / 咖啡等）归一化后比较
 *   名称主体；主体相同且经营类型不矛盾即一致，主体不同且非通用后缀包含即冲突；不做拼音 / 模糊纠错；
 * - 时间：时段（9:00-22:00）逐段比较，或时刻集合求交集；
 * - 其他：只认文本一致 / 包含，不自动判冲突（标注「需人工比对」）；
 * - 没有任何同类画面 OCR 事实时如实返回「无画面核对依据」，绝不把“没 OCR”当成“一致”。
 */
object FactConflictEngine {

    /** 同一口述事实对应多条画面 OCR 原文时的展示拼接符。 */
    const val VISUAL_VALUE_SEPARATOR = " ／ "

    /** 价格数值比较容差（半分钱）。 */
    const val PRICE_EPSILON = 0.005

    // ---------------------------------------------------------------------
    // 归一化：全半角 / 价格 / 名称 / 文本
    // ---------------------------------------------------------------------

    private val CURRENCY_MARKER_REGEX = Regex("[¥\$元块圆]|rmb|cny")
    private val NUMBER_TOKEN_REGEX = Regex("""\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?""")
    private val PLAIN_PRICE_REGEX = Regex(
        """^(?:人均|每人|约|大约|大概|售价|价格|单价|只要|仅需|仅|只需|才|每杯|每份)?\s*(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?)\s*(?:起|左右|上下)?$"""
    )

    private val BRACKET_REGEX = Regex("""[（(【\[][^）)】\]]*[）)】\]]""")
    private val NON_NAME_CHAR_REGEX = Regex("""[^\p{L}\p{Nd}]""")

    private val LEADING_PREFIXES = listOf(
        "这家店叫做", "这家店叫", "这家店是", "店名叫做", "店名是", "店名叫", "店名",
        "名字叫做", "名字是", "名字叫", "拍摄地点", "地点是", "地点在", "地点",
        "位于", "就在", "打卡地", "打卡", "这家", "那家", "一家", "叫做", "叫作", "叫",
        "在", "去", "到", "是"
    )

    /** 门牌 / 方位 / 分店 / 街道门店等修饰后缀（归一化时循环剥离，保留至少 2 个字符的名称主体）。 */
    private val BRANCH_SUFFIX_REGEX = Regex(
        """(?:总店|分店|旗舰店|概念店|直营店|加盟店|体验店|门店|新店|老店|[东西南北]店|[东西南北]门|正门|后门|侧门|入口|出口|店门口|门口|[一二三四五六七八九十\d]{1,3}店|\d{1,4}号(?:店)?|[一二三四五六七八九十]{1,3}号(?:店)?|[a-z]\d{0,3}号(?:店)?|\d{1,3}(?:楼|层|室)|[a-z](?:座|栋))$"""
    )

    /**
     * 经营类型后缀 → 类型类别（用于区分“同一主体的不同叫法”与“同名不同业态”）。
     * 顺序：长词在前，单字通用后缀在后。
     */
    private val TYPE_SUFFIXES: List<Pair<String, String>> = listOf(
        "咖啡馆" to "COFFEE", "咖啡店" to "COFFEE", "咖啡厅" to "COFFEE", "咖啡屋" to "COFFEE",
        "咖啡吧" to "COFFEE", "咖啡" to "COFFEE", "coffee" to "COFFEE", "cafe" to "COFFEE",
        "奶茶店" to "TEA", "奶茶" to "TEA", "茶馆" to "TEA", "茶楼" to "TEA", "茶社" to "TEA",
        "茶饮" to "TEA", "tea" to "TEA", "茶" to "TEA",
        "小吃店" to "FOOD", "小吃" to "FOOD", "火锅店" to "FOOD", "火锅" to "FOOD",
        "烧烤店" to "FOOD", "烧烤" to "FOOD", "烘焙店" to "FOOD", "面包店" to "FOOD",
        "甜品店" to "FOOD", "甜品" to "FOOD", "餐厅" to "FOOD", "餐馆" to "FOOD",
        "饭店" to "FOOD", "食堂" to "FOOD", "面馆" to "FOOD", "酒吧" to "FOOD",
        "图书馆" to "BOOK", "书店" to "BOOK", "书局" to "BOOK", "书屋" to "BOOK", "书城" to "BOOK",
        "游乐园" to "PARK", "植物园" to "PARK", "动物园" to "PARK", "乐园" to "PARK", "公园" to "PARK",
        "广场" to "SQUARE",
        "步行街" to "STREET", "商业街" to "STREET", "大街" to "STREET", "大道" to "STREET",
        "购物中心" to "FACILITY", "中心" to "FACILITY", "大厦" to "FACILITY", "商场" to "FACILITY",
        "便利店" to "SHOP", "超市" to "SHOP", "商店" to "SHOP", "小店" to "SHOP", "店铺" to "SHOP",
        "门店" to "SHOP", "店" to "SHOP", "铺" to "SHOP", "馆" to "SHOP", "吧" to "SHOP",
        "屋" to "SHOP", "城" to "SHOP"
    )

    private val TIME_RANGE_REGEX = Regex("""(\d{1,2})\s*[:：]\s*(\d{2})\s*[-~～—–至到]\s*(\d{1,2})\s*[:：]\s*(\d{2})""")
    private val CLOCK_REGEX = Regex("""(\d{1,2})\s*[:：]\s*(\d{2})""")

    /** 全角 ASCII / 全角空格 → 半角（含全角 ￥ → ¥）。 */
    fun toHalfWidth(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when {
                ch == '\u3000' -> append(' ')
                ch in '\uFF01'..'\uFF5E' -> append((ch.code - 0xFEE0).toChar())
                else -> append(ch)
            }
        }
    }

    /**
     * 价格归一化：返回文本中可解析的全部金额数值（按出现顺序去重）。
     * 支持 `¥18`、`￥18.5`、`18元`、`18块`、`18.50 元`、`RMB 18`、`18元/杯`、`1,280元`、`18-28元`、
     * `免费`（0 元）；无货币标记时接受纯数字（如 `人均18` / `18起`），最后退化为提取裸数字（如 `美式18`）。
     */
    fun normalizePriceValues(raw: String): List<Double> {
        val text = toHalfWidth(raw).lowercase()
        val out = LinkedHashSet<Double>()
        if (text.contains("免费")) out.add(0.0)
        if (CURRENCY_MARKER_REGEX.containsMatchIn(text)) {
            NUMBER_TOKEN_REGEX.findAll(text).forEach { m -> parseAmount(m.value)?.let { out.add(it) } }
        } else {
            PLAIN_PRICE_REGEX.matchEntire(text.trim())?.let { m ->
                parseAmount(m.groupValues[1])?.let { out.add(it) }
            }
            if (out.isEmpty()) {
                NUMBER_TOKEN_REGEX.findAll(text).forEach { m -> parseAmount(m.value)?.let { out.add(it) } }
            }
        }
        return out.toList()
    }

    private fun parseAmount(raw: String): Double? =
        raw.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }

    /** 价格展示：去掉多余小数 0（18.0 → 18，18.50 → 18.5）。 */
    fun formatPrice(value: Double): String {
        val rounded = Math.round(value * 100.0) / 100.0
        return if (abs(rounded - Math.rint(rounded)) < 1e-9) {
            rounded.toLong().toString()
        } else {
            java.math.BigDecimal.valueOf(rounded).stripTrailingZeros().toPlainString()
        }
    }

    private fun formatPriceList(values: List<Double>): String =
        values.joinToString("、") { "${formatPrice(it)} 元" }

    /**
     * 店名 / 地点归一化：全半角 + 小写 → 去括号分店说明 → 仅保留字母 / 数字 / 汉字 →
     * 去“在 / 位于 / 店名是 / 叫做”等口语前缀 → 循环去门牌 / 方位 / 总店分店 / 街道门店等分支后缀。
     */
    fun normalizeName(raw: String): String {
        var s = toHalfWidth(raw).lowercase()
        s = BRACKET_REGEX.replace(s, "")
        s = NON_NAME_CHAR_REGEX.replace(s, "")
        s = stripLeadingPrefixes(s)
        s = stripBranchSuffixes(s)
        return s
    }

    /** 名称主体：在 [normalizeName] 基础上去掉经营类型后缀（咖啡馆 / 咖啡 / 公园 / 广场…）。 */
    fun nameCore(raw: String): String = parseName(raw).core

    /** 仅保留字母 / 数字 / 汉字并转小写（用于文本类比较）。 */
    fun canonicalText(raw: String): String =
        NON_NAME_CHAR_REGEX.replace(toHalfWidth(raw).lowercase(), "")

    private fun stripLeadingPrefixes(input: String): String {
        var s = input
        var guard = 0
        while (guard++ < 2) {
            val hit = LEADING_PREFIXES.firstOrNull { prefix ->
                s.startsWith(prefix) && s.length - prefix.length >= 2
            } ?: break
            s = s.removePrefix(hit)
        }
        return s
    }

    private fun stripBranchSuffixes(input: String): String {
        var s = input
        var guard = 0
        while (guard++ < 4) {
            val m = BRANCH_SUFFIX_REGEX.find(s) ?: break
            val remaining = s.substring(0, m.range.first)
            if (remaining.length < 2) break
            s = remaining
        }
        return s
    }

    private data class NameForm(val canonical: String, val core: String, val typeClasses: Set<String>)

    private fun parseName(raw: String): NameForm {
        val canonical = normalizeName(raw)
        if (canonical.isEmpty()) return NameForm("", "", emptySet())
        // 整串就是经营类型（如口述只说“咖啡馆”）：视为只给出业态、没有名称主体
        TYPE_SUFFIXES.firstOrNull { it.first == canonical }?.let { whole ->
            return NameForm(canonical, "", setOf(whole.second))
        }
        var core = canonical
        val classes = linkedSetOf<String>()
        var guard = 0
        while (guard++ < 3) {
            val hit = TYPE_SUFFIXES.firstOrNull { suffix ->
                core.endsWith(suffix.first) && core.length - suffix.first.length >= 2
            } ?: break
            classes += hit.second
            core = core.dropLast(hit.first.length)
        }
        return NameForm(canonical, core, classes)
    }

    private fun stripAllQualifiers(raw: String): String {
        var s = stripBranchSuffixes(raw)
        var guard = 0
        while (guard++ < 4 && s.isNotEmpty()) {
            val hit = TYPE_SUFFIXES.firstOrNull { s.endsWith(it.first) } ?: break
            s = stripBranchSuffixes(s.dropLast(hit.first.length))
        }
        return s
    }

    private fun genericContainmentMatch(a: String, b: String): Boolean {
        val shorter = if (a.length <= b.length) a else b
        val longer = if (a.length <= b.length) b else a
        if (shorter.length < 2 || !longer.contains(shorter)) return false
        val extra = longer.replaceFirst(shorter, "")
        if (extra.isEmpty()) return false
        return stripAllQualifiers(extra).isEmpty()
    }

    // ---------------------------------------------------------------------
    // 比对
    // ---------------------------------------------------------------------

    private enum class PairKind { MATCH, CONFLICT, UNSUPPORTED }

    private data class PairOutcome(val kind: PairKind, val reason: String = "")

    private fun clockToken(hour: String, minute: String): String? {
        val h = hour.toIntOrNull() ?: return null
        val m = minute.toIntOrNull() ?: return null
        if (h !in 0..24 || m !in 0..59) return null
        return "$h:${m.toString().padStart(2, '0')}"
    }

    private fun comparePrice(voiceRaw: String, visualRaw: String): PairOutcome {
        val a = normalizePriceValues(voiceRaw)
        val b = normalizePriceValues(visualRaw)
        if (a.isNotEmpty() && b.isNotEmpty()) {
            val matched = a.any { x -> b.any { y -> abs(x - y) < PRICE_EPSILON } }
            return if (matched) {
                PairOutcome(PairKind.MATCH, "价格一致：口述 ${formatPriceList(a)} ≈ 画面 ${formatPriceList(b)}")
            } else {
                PairOutcome(PairKind.CONFLICT, "价格数值不一致：口述 ${formatPriceList(a)} ≠ 画面 ${formatPriceList(b)}")
            }
        }
        val ca = canonicalText(voiceRaw)
        val cb = canonicalText(visualRaw)
        return if (ca.isNotEmpty() && ca == cb) {
            PairOutcome(PairKind.MATCH, "价格文本一致：$ca")
        } else {
            PairOutcome(
                PairKind.UNSUPPORTED,
                "价格无法自动解析为数值（口述「${voiceRaw.trim()}」/ 画面「${visualRaw.trim()}」），请人工核对"
            )
        }
    }

    private fun compareName(voiceRaw: String, visualRaw: String): PairOutcome {
        val a = parseName(voiceRaw)
        val b = parseName(visualRaw)
        if (a.canonical.isEmpty() || b.canonical.isEmpty()) {
            return PairOutcome(PairKind.UNSUPPORTED, "店名/地点文本为空，无法自动比对，请人工核对")
        }
        val shownVoice = voiceRaw.trim()
        val shownVisual = visualRaw.trim()
        if (a.canonical == b.canonical) {
            return PairOutcome(PairKind.MATCH, "名称一致：口述「$shownVoice」≈ 画面「$shownVisual」")
        }
        if (a.core.isEmpty() || b.core.isEmpty()) {
            val compatible = a.typeClasses.isEmpty() || b.typeClasses.isEmpty() ||
                a.typeClasses.intersect(b.typeClasses).isNotEmpty()
            return if (compatible) {
                PairOutcome(PairKind.MATCH, "经营类型一致：口述「$shownVoice」≈ 画面「$shownVisual」")
            } else {
                PairOutcome(PairKind.CONFLICT, "经营类型不一致：口述「$shownVoice」≠ 画面「$shownVisual」")
            }
        }
        if (a.core == b.core) {
            val compatible = a.typeClasses.isEmpty() || b.typeClasses.isEmpty() ||
                a.typeClasses.intersect(b.typeClasses).isNotEmpty()
            return if (compatible) {
                PairOutcome(PairKind.MATCH, "名称主体一致：口述「$shownVoice」≈ 画面「$shownVisual」")
            } else {
                PairOutcome(PairKind.CONFLICT, "经营类型不一致：口述「$shownVoice」≠ 画面「$shownVisual」")
            }
        }
        if (genericContainmentMatch(a.canonical, b.canonical)) {
            return PairOutcome(PairKind.MATCH, "名称主体一致：口述「$shownVoice」≈ 画面「$shownVisual」")
        }
        return PairOutcome(PairKind.CONFLICT, "店名/地点名称不一致：口述「$shownVoice」≠ 画面「$shownVisual」")
    }

    private fun compareTime(voiceRaw: String, visualRaw: String): PairOutcome {
        val textA = toHalfWidth(voiceRaw)
        val textB = toHalfWidth(visualRaw)
        val rangesA = TIME_RANGE_REGEX.findAll(textA).mapNotNull { m ->
            val s = clockToken(m.groupValues[1], m.groupValues[2]) ?: return@mapNotNull null
            val e = clockToken(m.groupValues[3], m.groupValues[4]) ?: return@mapNotNull null
            "$s-$e"
        }.toSet()
        val rangesB = TIME_RANGE_REGEX.findAll(textB).mapNotNull { m ->
            val s = clockToken(m.groupValues[1], m.groupValues[2]) ?: return@mapNotNull null
            val e = clockToken(m.groupValues[3], m.groupValues[4]) ?: return@mapNotNull null
            "$s-$e"
        }.toSet()
        val clocksA = CLOCK_REGEX.findAll(textA).mapNotNull { clockToken(it.groupValues[1], it.groupValues[2]) }.toSet()
        val clocksB = CLOCK_REGEX.findAll(textB).mapNotNull { clockToken(it.groupValues[1], it.groupValues[2]) }.toSet()
        if (rangesA.isNotEmpty() && rangesB.isNotEmpty()) {
            val common = rangesA.intersect(rangesB)
            return if (common.isNotEmpty()) {
                PairOutcome(PairKind.MATCH, "时间范围一致：${common.joinToString("、")}")
            } else {
                PairOutcome(
                    PairKind.CONFLICT,
                    "时间范围不一致：口述 ${rangesA.joinToString("、")} ≠ 画面 ${rangesB.joinToString("、")}"
                )
            }
        }
        if (clocksA.isNotEmpty() && clocksB.isNotEmpty()) {
            val common = clocksA.intersect(clocksB)
            return if (common.isNotEmpty()) {
                PairOutcome(PairKind.MATCH, "时间数值一致：${common.joinToString("、")}")
            } else {
                PairOutcome(
                    PairKind.CONFLICT,
                    "时间数值不一致：口述 ${clocksA.joinToString("、")} ≠ 画面 ${clocksB.joinToString("、")}"
                )
            }
        }
        val ca = canonicalText(voiceRaw)
        val cb = canonicalText(visualRaw)
        return when {
            ca.isNotEmpty() && ca == cb -> PairOutcome(PairKind.MATCH, "时间文本一致：$ca")
            ca.isNotEmpty() && cb.isNotEmpty() && (ca.contains(cb) || cb.contains(ca)) ->
                PairOutcome(PairKind.MATCH, "时间文本包含一致")
            else -> PairOutcome(
                PairKind.UNSUPPORTED,
                "时间无法自动解析比对（口述「${voiceRaw.trim()}」/ 画面「${visualRaw.trim()}」），请人工核对"
            )
        }
    }

    private fun compareOther(voiceRaw: String, visualRaw: String): PairOutcome {
        val ca = canonicalText(voiceRaw)
        val cb = canonicalText(visualRaw)
        if (ca.isEmpty() || cb.isEmpty()) {
            return PairOutcome(PairKind.UNSUPPORTED, "文本为空，无法自动比对，请人工核对")
        }
        if (ca == cb) return PairOutcome(PairKind.MATCH, "描述文本一致")
        val shorter = if (ca.length <= cb.length) ca else cb
        val longer = if (ca.length <= cb.length) cb else ca
        if (shorter.length >= 2 && longer.contains(shorter)) {
            return PairOutcome(PairKind.MATCH, "描述文本相互包含")
        }
        return PairOutcome(
            PairKind.UNSUPPORTED,
            "描述性事实不做自动冲突判定（口述「${voiceRaw.trim()}」/ 画面「${visualRaw.trim()}」），请人工比对"
        )
    }

    private fun comparePair(voice: FactInput, visual: FactInput): PairOutcome = when (voice.category) {
        FactCategory.PRICE -> comparePrice(voice.value, visual.value)
        FactCategory.PLACE -> compareName(voice.value, visual.value)
        FactCategory.TIME -> compareTime(voice.value, visual.value)
        FactCategory.OTHER -> compareOther(voice.value, visual.value)
    }

    /**
     * 逐条口述事实与全部画面 OCR 事实比对；返回列表与 [voiceFacts] 一一对应。
     *
     * 同一口述事实有多条同类画面事实时：只要存在一致项即判一致（一致优先）；否则存在矛盾项即判冲突
     * （全部矛盾项合并为双方原文证据）；否则标注“需人工比对”；没有同类画面事实则“无画面核对依据”。
     */
    fun compareAll(voiceFacts: List<FactInput>, visualFacts: List<FactInput>): List<FactComparison> {
        val visuals = visualFacts
            .filter { it.sourceType == FactSourceTypes.VISUAL_OCR && it.value.isNotBlank() }
            .map { it.copy(value = it.value.trim()) }
        return voiceFacts.map { rawVoice ->
            val voice = rawVoice.copy(value = rawVoice.value.trim())
            if (voice.value.isEmpty()) {
                return@map FactComparison(
                    status = FactCompareStatus.NO_VISUAL_BASIS,
                    voiceValue = voice.value,
                    voiceClipId = voice.sourceClipId,
                    reason = "口述事实为空，无法比对"
                )
            }
            val sameCategory = visuals.mapIndexedNotNull { idx, v ->
                if (v.category == voice.category) idx to v else null
            }
            if (sameCategory.isEmpty()) {
                return@map FactComparison(
                    status = FactCompareStatus.NO_VISUAL_BASIS,
                    voiceValue = voice.value,
                    voiceClipId = voice.sourceClipId,
                    reason = "画面 OCR 未识别到「${voice.category.label}」类事实，无画面核对依据"
                )
            }
            val matches = mutableListOf<Triple<Int, FactInput, PairOutcome>>()
            val conflicts = mutableListOf<Triple<Int, FactInput, PairOutcome>>()
            val unsupported = mutableListOf<Triple<Int, FactInput, PairOutcome>>()
            sameCategory.forEach { (idx, visual) ->
                val outcome = comparePair(voice, visual)
                when (outcome.kind) {
                    PairKind.MATCH -> matches += Triple(idx, visual, outcome)
                    PairKind.CONFLICT -> conflicts += Triple(idx, visual, outcome)
                    PairKind.UNSUPPORTED -> unsupported += Triple(idx, visual, outcome)
                }
            }
            when {
                matches.isNotEmpty() -> {
                    val joined = matches.joinToString(VISUAL_VALUE_SEPARATOR) { it.second.value }
                    FactComparison(
                        status = FactCompareStatus.CONSISTENT,
                        voiceValue = voice.value,
                        voiceClipId = voice.sourceClipId,
                        visualValue = joined,
                        visualClipId = matches.first().second.sourceClipId,
                        visualClipIds = matches.map { it.second.sourceClipId },
                        pairedVisualIndexes = matches.map { it.first },
                        reason = matches.first().third.reason
                    )
                }
                conflicts.isNotEmpty() -> {
                    val joined = conflicts.joinToString(VISUAL_VALUE_SEPARATOR) { it.second.value }
                    val baseReason = conflicts.first().third.reason
                    FactComparison(
                        status = FactCompareStatus.CONFLICT,
                        voiceValue = voice.value,
                        voiceClipId = voice.sourceClipId,
                        visualValue = joined,
                        visualClipId = conflicts.first().second.sourceClipId,
                        visualClipIds = conflicts.map { it.second.sourceClipId },
                        pairedVisualIndexes = conflicts.map { it.first },
                        reason = if (conflicts.size > 1) "$baseReason（另有 ${conflicts.size - 1} 条不一致画面信息）" else baseReason
                    )
                }
                else -> {
                    val joined = unsupported.joinToString(VISUAL_VALUE_SEPARATOR) { it.second.value }
                    FactComparison(
                        status = FactCompareStatus.UNSUPPORTED,
                        voiceValue = voice.value,
                        voiceClipId = voice.sourceClipId,
                        visualValue = joined,
                        visualClipId = unsupported.first().second.sourceClipId,
                        visualClipIds = unsupported.map { it.second.sourceClipId },
                        pairedVisualIndexes = unsupported.map { it.first },
                        reason = unsupported.first().third.reason
                    )
                }
            }
        }
    }

    /** 单条口述事实与画面 OCR 事实列表比对的便捷入口。 */
    fun compareOne(voice: FactInput, visualFacts: List<FactInput>): FactComparison =
        compareAll(listOf(voice), visualFacts).single()

    /**
     * 将口述草稿与画面 OCR 草稿整理为落库行：
     * - 口述行按比对结论标注冲突 / 一致 / 需人工比对 / 无依据；
     * - 与口述一致或冲突、或需人工比对的画面事实已并入对应口述行作为双方证据，不再单独成行；
     * - 口述未提及的画面 OCR 事实保留为独立的 [FactSourceTypes.VISUAL_OCR] 行。
     */
    fun buildRows(voiceFacts: List<FactInput>, visualFacts: List<FactInput>): List<AnnotatedFact> {
        val voices = voiceFacts.filter { it.sourceType != FactSourceTypes.VISUAL_OCR }
        val visuals = visualFacts
            .filter { it.sourceType == FactSourceTypes.VISUAL_OCR && it.value.isNotBlank() }
            .map { it.copy(value = it.value.trim()) }
        val comparisons = compareAll(voices, visuals)
        val consumed = mutableSetOf<Int>()
        val rows = mutableListOf<AnnotatedFact>()
        voices.forEachIndexed { index, voice ->
            val cmp = comparisons[index]
            when (cmp.status) {
                FactCompareStatus.CONFLICT -> {
                    consumed += cmp.pairedVisualIndexes
                    rows += AnnotatedFact(
                        category = voice.category,
                        label = voice.label,
                        valueText = voice.value,
                        sourceClipId = voice.sourceClipId,
                        sourceType = voice.sourceType,
                        conflictState = FactConflictState.PENDING,
                        conflictVoiceValue = voice.value,
                        conflictVisualValue = cmp.visualValue,
                        conflictVisualClipId = cmp.visualClipId,
                        conflictReason = cmp.reason
                    )
                }
                FactCompareStatus.CONSISTENT -> {
                    consumed += cmp.pairedVisualIndexes
                    rows += AnnotatedFact(
                        category = voice.category,
                        label = voice.label,
                        valueText = voice.value,
                        sourceClipId = voice.sourceClipId,
                        sourceType = voice.sourceType,
                        conflictState = FactConflictState.CONSISTENT,
                        conflictVoiceValue = voice.value,
                        conflictVisualValue = cmp.visualValue,
                        conflictVisualClipId = cmp.visualClipId,
                        conflictReason = cmp.reason
                    )
                }
                FactCompareStatus.UNSUPPORTED -> {
                    consumed += cmp.pairedVisualIndexes
                    rows += AnnotatedFact(
                        category = voice.category,
                        label = voice.label,
                        valueText = voice.value,
                        sourceClipId = voice.sourceClipId,
                        sourceType = voice.sourceType,
                        conflictState = FactConflictState.UNSUPPORTED,
                        conflictVoiceValue = voice.value,
                        conflictVisualValue = cmp.visualValue,
                        conflictVisualClipId = cmp.visualClipId,
                        conflictReason = cmp.reason
                    )
                }
                FactCompareStatus.NO_VISUAL_BASIS -> {
                    rows += AnnotatedFact(
                        category = voice.category,
                        label = voice.label,
                        valueText = voice.value,
                        sourceClipId = voice.sourceClipId,
                        sourceType = voice.sourceType,
                        conflictState = FactConflictState.NONE
                    )
                }
            }
        }
        visuals.forEachIndexed { index, visual ->
            if (index !in consumed) {
                rows += AnnotatedFact(
                    category = visual.category,
                    label = visual.label.ifBlank { "画面识别信息" },
                    valueText = visual.value,
                    sourceClipId = visual.sourceClipId,
                    sourceType = FactSourceTypes.VISUAL_OCR,
                    conflictState = FactConflictState.NONE
                )
            }
        }
        return rows
    }

    // ---------------------------------------------------------------------
    // 用户裁决状态机
    // ---------------------------------------------------------------------

    /** 多段画面原文中的第一段（采用画面时写入生效值）。 */
    fun primaryVisualValue(raw: String): String =
        raw.split(VISUAL_VALUE_SEPARATOR).map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: raw.trim()

    /** 把用户裁决写入事实记录：采用口述 / 采用画面 → 已核对；标为无法判断 → 不计为已核对。 */
    fun adjudicate(record: FactRecord, verdict: FactVerdict): FactRecord = when (verdict) {
        FactVerdict.ADOPT_VOICE -> applyAdjudication(record, FactConflictState.ADOPTED_VOICE)
        FactVerdict.ADOPT_VISUAL -> applyAdjudication(record, FactConflictState.ADOPTED_VISUAL)
        FactVerdict.UNDETERMINED -> applyAdjudication(record, FactConflictState.UNDETERMINED)
    }

    private fun applyAdjudication(base: FactRecord, state: FactConflictState): FactRecord = when (state) {
        FactConflictState.ADOPTED_VOICE -> base.copy(
            valueText = base.conflictVoiceValue.ifBlank { base.valueText },
            verified = true,
            conflictState = FactConflictState.ADOPTED_VOICE
        )
        FactConflictState.ADOPTED_VISUAL -> base.copy(
            valueText = primaryVisualValue(base.conflictVisualValue).ifBlank { base.valueText },
            verified = true,
            conflictState = FactConflictState.ADOPTED_VISUAL
        )
        FactConflictState.UNDETERMINED -> base.copy(
            valueText = base.conflictVoiceValue.ifBlank { base.valueText },
            verified = false,
            conflictState = FactConflictState.UNDETERMINED
        )
        else -> base
    }

    /**
     * 写回兜底（仓库层调用，防止任何调用方绕过裁决直接勾选）：
     * - 既有记录处于冲突态（待裁决 / 已裁决）时，只接受显式裁决请求，其余更新一律忽略；
     * - 待裁决冲突写入时强制 verified=false；
     * - 已裁决为口述 / 画面时按裁决结果回填生效值与 verified=true；无法判断强制 verified=false。
     */
    fun guardUpdate(existing: FactRecord?, incoming: FactRecord): FactRecord {
        val existingState = existing?.conflictState ?: FactConflictState.NONE
        if (existing != null && existingState.isConflict) {
            return if (incoming.conflictState.isAdjudicated) {
                applyAdjudication(existing, incoming.conflictState)
            } else {
                existing
            }
        }
        return when (incoming.conflictState) {
            FactConflictState.PENDING, FactConflictState.UNDETERMINED -> incoming.copy(verified = false)
            FactConflictState.ADOPTED_VOICE, FactConflictState.ADOPTED_VISUAL ->
                applyAdjudication(existing ?: incoming, incoming.conflictState)
            else -> incoming
        }
    }

    /** 导出前事实门禁计数：待裁决冲突恒需处理；无法判断视为已裁决、不再阻塞导出。 */
    fun needsReview(verified: Boolean, state: FactConflictState): Boolean = when (state) {
        FactConflictState.PENDING -> true
        FactConflictState.UNDETERMINED -> false
        else -> !verified
    }

    /** 有效“已核对”：待裁决与无法判断均不计为已核对。 */
    fun isEffectivelyVerified(verified: Boolean, state: FactConflictState): Boolean =
        verified && state != FactConflictState.PENDING && state != FactConflictState.UNDETERMINED
}

/** 事实来源类型常量（与 FactCheckDraft.sourceType / FactCheckEntity.sourceType 字段取值一致）。 */
object FactSourceTypes {
    const val VOICE = "VOICE"
    const val VISUAL_OCR = "VISUAL_OCR"

    /**
     * 人工修正 / 人工录入（任务卡 01，零 Room 迁移）：用户改写事实文本后该行转为 MANUAL，
     * 后续自动抽取会保留它而不会用旧草稿覆盖；口述 vs 画面比对与跨片段账本仍把它当作口述侧事实参与。
     */
    const val MANUAL = "MANUAL"
}

/** 口述事实与画面 OCR 事实的冲突 / 核对状态（落库为名称字符串）。 */
enum class FactConflictState(val label: String) {
    /** 未获得同类画面 OCR 依据（离线 / 无 Key / 未识别到同类文字）：如实提示“无画面核对依据”。 */
    NONE("无画面核对依据"),

    /** 有同类画面 OCR 依据且归一化后一致。 */
    CONSISTENT("与画面一致"),

    /** 有同类画面 OCR 依据，但规则无法自动归一化比对（不自动判冲突，交人工比对）。 */
    UNSUPPORTED("需人工比对"),

    /** 口述与画面数值或名称矛盾，等待用户裁决；裁决前不得视为已核对。 */
    PENDING("口述与画面不一致"),

    /** 用户裁决：采用口述（口述值作为生效事实，已核对）。 */
    ADOPTED_VOICE("已采用口述"),

    /** 用户裁决：采用画面（画面 OCR 原文作为生效事实，已核对）。 */
    ADOPTED_VISUAL("已采用画面"),

    /** 用户裁决：无法判断（不计为已核对，不写入发布文案 / 分享回顾，不再阻塞导出）。 */
    UNDETERMINED("无法判断");

    val hasVisualBasis: Boolean get() = this != NONE

    val isConflict: Boolean
        get() = this == PENDING || this == ADOPTED_VOICE || this == ADOPTED_VISUAL || this == UNDETERMINED

    val isAdjudicated: Boolean
        get() = this == ADOPTED_VOICE || this == ADOPTED_VISUAL || this == UNDETERMINED

    companion object {
        fun fromNameSafe(raw: String?): FactConflictState = entries.firstOrNull { it.name == raw } ?: NONE
    }
}

/** 用户裁决操作（「回看原片」只用于核对，不改变裁决状态）。 */
enum class FactVerdict(val label: String) {
    ADOPT_VOICE("采用口述"),
    ADOPT_VISUAL("采用画面"),
    UNDETERMINED("标为无法判断")
}

enum class FactCompareStatus {
    /** 有同类画面事实且归一化后一致（无冲突）。 */
    CONSISTENT,

    /** 存在数值或名称矛盾。 */
    CONFLICT,

    /** 没有同类画面 OCR 事实（无 OCR / 离线 / 未识别到同类文字）。 */
    NO_VISUAL_BASIS,

    /** 有同类画面事实，但规则无法自动比对（不自动判冲突）。 */
    UNSUPPORTED
}

/** 事实草稿（口述或画面 OCR），与 Room 解耦的纯值对象。 */
data class FactInput(
    val category: FactCategory,
    val value: String,
    val sourceType: String = FactSourceTypes.VOICE,
    val sourceClipId: Long? = null,
    val label: String = ""
)

/** 单条口述事实的比对结论。 */
data class FactComparison(
    val status: FactCompareStatus,
    val voiceValue: String,
    val voiceClipId: Long?,
    /** 冲突 / 一致 / 需人工比对时对应的画面 OCR 原文（多条以 [FactConflictEngine.VISUAL_VALUE_SEPARATOR] 连接）。 */
    val visualValue: String = "",
    /** 第一条对应画面事实的来源片段 id。 */
    val visualClipId: Long? = null,
    val visualClipIds: List<Long?> = emptyList(),
    /** 已并入本条结论的画面事实在传入 visualFacts 中的下标。 */
    val pairedVisualIndexes: List<Int> = emptyList(),
    /** 规则可读说明（冲突原因 / 一致依据 / 无依据说明）。 */
    val reason: String = ""
)

/** 由 [FactConflictEngine.buildRows] 产出的落库行（仓库再映射为 Room 实体）。 */
data class AnnotatedFact(
    val category: FactCategory,
    val label: String,
    val valueText: String,
    val sourceClipId: Long? = null,
    val sourceType: String = FactSourceTypes.VOICE,
    val conflictState: FactConflictState = FactConflictState.NONE,
    val conflictVoiceValue: String = "",
    val conflictVisualValue: String = "",
    val conflictVisualClipId: Long? = null,
    val conflictReason: String = ""
)

/** 事实记录的冲突/裁决字段视图（纯值对象，用于裁决与写回兜底）。 */
data class FactRecord(
    val valueText: String,
    val verified: Boolean = false,
    val conflictState: FactConflictState = FactConflictState.NONE,
    val conflictVoiceValue: String = "",
    val conflictVisualValue: String = "",
    val conflictVisualClipId: Long? = null,
    val conflictReason: String = ""
)
