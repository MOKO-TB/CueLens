package com.cuelens.app.search

import com.cuelens.app.highlight.SoundEventType
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.ShotType
import java.util.Locale

/**
 * 自然语言查询解析器（纯 Kotlin 确定性规则，离线可用，可 JVM 单测）。
 *
 * 支持的五类意图：
 * 1. 声音事件词：「找大家笑的时候」「掌声 / 欢呼 / 碰杯」→ [SoundEventType]；
 * 2. 景别词：「特写 / 远景 / 中景 / 互动 / 转场」→ [ShotType]；
 * 3. 事实类别：「价格 / 多少钱」「店名 / 地点 / 地址」「营业时间 / 几点」→ [FactCategory]；
 * 4. 口播语句：「说到 / 提到 / 那句 / 字幕」→ 优先检索带时间戳的字幕；
 * 5. 章节：「章节 / 高潮章节 / 最热闹」→ 章节命中（高潮按声音高光密度排序）。
 *
 * 另解析时间范围（「前 30 秒 / 最后 10 秒 / 开头 / 结尾 / 00:10 到 00:30 / 第 2 分钟」），
 * 剩余内容词作为关键词（保留连续汉字 / 字母数字串，匹配时再退二字组）。
 * 解析不依赖任何模型；无法识别的查询退化为纯关键词检索。
 */
object NaturalQueryParser {

    /** 声音事件触发词 → 类型（长词在前，避免「环境突变」被「环境」景别词误吞）。 */
    private val SOUND_TRIGGERS: List<Pair<String, SoundEventType>> = listOf(
        "环境突变" to SoundEventType.AMBIENCE_SHIFT,
        "噪声突变" to SoundEventType.AMBIENCE_SHIFT,
        "掌声" to SoundEventType.APPLAUSE,
        "鼓掌" to SoundEventType.APPLAUSE,
        "拍手" to SoundEventType.APPLAUSE,
        "欢呼" to SoundEventType.CHEER,
        "喝彩" to SoundEventType.CHEER,
        "尖叫" to SoundEventType.CHEER,
        "碰杯" to SoundEventType.CLINK,
        "干杯" to SoundEventType.CLINK,
        "碗筷" to SoundEventType.CLINK,
        "笑声" to SoundEventType.LAUGHTER,
        "大家笑" to SoundEventType.LAUGHTER,
        "笑" to SoundEventType.LAUGHTER
    )

    private val SHOT_TRIGGERS: List<Pair<String, ShotType>> = listOf(
        "特写" to ShotType.CLOSE_UP,
        "近景" to ShotType.CLOSE_UP,
        "细节" to ShotType.CLOSE_UP,
        "远景" to ShotType.WIDE,
        "全景" to ShotType.WIDE,
        "环境" to ShotType.WIDE,
        "中景" to ShotType.MEDIUM,
        "互动" to ShotType.INTERACTION,
        "转场" to ShotType.TRANSITION
    )

    private val FACT_TRIGGERS: List<Pair<String, FactCategory>> = listOf(
        "多少钱" to FactCategory.PRICE,
        "价格" to FactCategory.PRICE,
        "价钱" to FactCategory.PRICE,
        "花费" to FactCategory.PRICE,
        "人均" to FactCategory.PRICE,
        "店名" to FactCategory.PLACE,
        "地点" to FactCategory.PLACE,
        "地址" to FactCategory.PLACE,
        "在哪" to FactCategory.PLACE,
        "哪里" to FactCategory.PLACE,
        "位置" to FactCategory.PLACE,
        "营业时间" to FactCategory.TIME,
        "开放时间" to FactCategory.TIME,
        "几点" to FactCategory.TIME,
        "开门" to FactCategory.TIME,
        "关门" to FactCategory.TIME
    )

    private val SPEECH_TRIGGERS = listOf("说到", "提到", "那句", "这句话", "口播", "台词", "字幕", "说")
    private val CHAPTER_TRIGGERS = listOf("章节", "章")
    private val CLIMAX_TRIGGERS = listOf("高潮", "最热闹", "最精彩", "高能")
    private val ALL_SOUND_TRIGGERS = listOf("声音高光", "高光")

    /** 关键词提取时剔除的口语停用词（长词在前）。 */
    private val STOP_WORDS = listOf(
        "的时候", "时候", "帮我", "给我", "一下", "一段", "那段", "那个", "这个", "那道", "这道",
        "大家", "我们", "画面", "镜头", "片段", "素材", "视频", "出现", "包含", "相关", "所有",
        "全部", "定位", "加入", "时间线", "搜索", "检索", "找", "搜", "查", "请", "里", "中",
        "的", "有", "那", "这", "道", "句", "和", "与"
    )

    private val WINDOW_REGEX = Regex("""(\d{1,2}):(\d{2})\s*(?:到|至|-|~|—)\s*(\d{1,2}):(\d{2})""")
    private val NTH_MINUTE_REGEX = Regex("""第\s*(\d+)\s*分钟""")
    private val FROM_START_REGEX = Regex("""前\s*(\d+(?:\.\d+)?)\s*(秒|分钟|分)""")
    private val FROM_END_REGEX = Regex("""(?:最后|末尾)\s*(\d+(?:\.\d+)?)\s*(秒|分钟|分)""")
    private val POINT_CLOCK_REGEX = Regex("""(\d{1,2}):(\d{2})""")
    private val POINT_SECONDS_REGEX = Regex("""(\d+(?:\.\d+)?)\s*秒""")
    private val TOKEN_SPLIT_REGEX = Regex("""[^\p{IsHan}a-z0-9]+""")

    fun parse(raw: String): ParsedSearchQuery {
        val text = raw.trim().lowercase(Locale.ROOT)
        if (text.isEmpty()) {
            return ParsedSearchQuery(
                raw = raw, keywords = emptyList(), soundTypes = emptySet(), shotTypes = emptySet(),
                factCategories = emptySet(), speechIntent = false, chapterIntent = false,
                climaxIntent = false, timeConstraint = SearchTimeConstraint.None, intentSummary = "空查询"
            )
        }
        var residual = text
        val summaryParts = mutableListOf<String>()

        // 1) 声音事件（先移除「搞笑」避免误判为笑声；「声音高光 / 高光」泛指全部自动事件）
        residual = residual.replace("搞笑", " ")
        val soundTypes = linkedSetOf<SoundEventType>()
        for (trigger in ALL_SOUND_TRIGGERS) {
            if (residual.contains(trigger)) {
                soundTypes += SoundEventType.entries.filter { it.isAutoDetectable }
                residual = residual.replace(trigger, " ")
            }
        }
        for ((trigger, type) in SOUND_TRIGGERS) {
            if (residual.contains(trigger)) {
                soundTypes += type
                residual = residual.replace(trigger, " ")
            }
        }
        if (soundTypes.isNotEmpty()) {
            summaryParts += "声音事件：" + soundTypes.joinToString("、") { it.displayName }
        }

        // 2) 章节 / 高潮（在景别之前处理，避免「高潮章节」残留）
        var climax = false
        for (trigger in CLIMAX_TRIGGERS) {
            if (residual.contains(trigger)) {
                climax = true
                residual = residual.replace(trigger, " ")
            }
        }
        var chapter = climax
        for (trigger in CHAPTER_TRIGGERS) {
            if (residual.contains(trigger)) {
                chapter = true
                residual = residual.replace(trigger, " ")
            }
        }
        if (chapter) summaryParts += if (climax) "章节（高潮优先）" else "章节"

        // 3) 景别
        val shotTypes = linkedSetOf<ShotType>()
        for ((trigger, type) in SHOT_TRIGGERS) {
            if (residual.contains(trigger)) {
                shotTypes += type
                residual = residual.replace(trigger, " ")
            }
        }
        if (shotTypes.isNotEmpty()) summaryParts += "景别：" + shotTypes.joinToString("、") { it.label.substringBefore('/') }

        // 4) 事实类别
        val factCategories = linkedSetOf<FactCategory>()
        for ((trigger, category) in FACT_TRIGGERS) {
            if (residual.contains(trigger)) {
                factCategories += category
                residual = residual.replace(trigger, " ")
            }
        }
        if (factCategories.isNotEmpty()) summaryParts += "事实类别：" + factCategories.joinToString("、") { it.label }

        // 5) 口播语句意图
        var speech = false
        for (trigger in SPEECH_TRIGGERS) {
            if (residual.contains(trigger)) {
                speech = true
                residual = residual.replace(trigger, " ")
            }
        }
        if (speech) summaryParts += "口播语句"

        // 6) 时间范围
        val timeConstraint = parseTimeConstraint(residual)
        if (timeConstraint !is SearchTimeConstraint.None) {
            summaryParts += "时间：" + timeConstraint.describe()
            residual = stripTimePhrases(residual)
        }

        // 7) 剩余内容词 → 关键词
        for (stop in STOP_WORDS) residual = residual.replace(stop, " ")
        val keywords = TOKEN_SPLIT_REGEX.split(residual)
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in STOP_WORDS }
            .distinct()
        if (keywords.isNotEmpty()) summaryParts += "关键词：" + keywords.joinToString("、")

        return ParsedSearchQuery(
            raw = raw,
            keywords = keywords,
            soundTypes = soundTypes,
            shotTypes = shotTypes,
            factCategories = factCategories,
            speechIntent = speech,
            chapterIntent = chapter,
            climaxIntent = climax,
            timeConstraint = timeConstraint,
            intentSummary = if (summaryParts.isEmpty()) "纯关键词检索" else summaryParts.joinToString("；")
        )
    }

    /**
     * 关键词命中：优先整串子串匹配；连续汉字串 ≥3 字时退化为二字组（「夜景航拍」→「夜景」），
     * 返回实际命中的子串（供依据展示），未命中返回 null。
     */
    fun firstKeywordIn(text: String, keywords: List<String>): String? {
        if (text.isEmpty() || keywords.isEmpty()) return null
        val lower = text.lowercase(Locale.ROOT)
        for (kw in keywords) {
            if (lower.contains(kw)) return kw
        }
        for (kw in keywords) {
            if (kw.length >= 3 && kw.any { it.code > 0x2E7F }) {
                for (i in 0..kw.length - 2) {
                    val gram = kw.substring(i, i + 2)
                    if (gram !in STOP_WORDS && lower.contains(gram)) return gram
                }
            }
        }
        return null
    }

    private fun parseTimeConstraint(text: String): SearchTimeConstraint {
        WINDOW_REGEX.find(text)?.let { m ->
            val (h1, m1, h2, m2) = m.destructured
            val start = (h1.toLong() * 60 + m1.toLong()) * 1000L
            val end = (h2.toLong() * 60 + m2.toLong()) * 1000L
            if (end > start) return SearchTimeConstraint.Window(start, end)
        }
        NTH_MINUTE_REGEX.find(text)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return@let
            if (n >= 1L) return SearchTimeConstraint.Window((n - 1) * 60_000L, n * 60_000L)
        }
        FROM_START_REGEX.find(text)?.let { m ->
            val ms = amountToMs(m.groupValues[1], m.groupValues[2])
            if (ms > 0L) return SearchTimeConstraint.FromStart(ms)
        }
        FROM_END_REGEX.find(text)?.let { m ->
            val ms = amountToMs(m.groupValues[1], m.groupValues[2])
            if (ms > 0L) return SearchTimeConstraint.FromEnd(ms)
        }
        if (text.contains("开头") || text.contains("片头") || text.contains("开始")) {
            return SearchTimeConstraint.FromStart(DEFAULT_EDGE_MS)
        }
        if (text.contains("结尾") || text.contains("末尾") || text.contains("片尾") || text.contains("最后")) {
            return SearchTimeConstraint.FromEnd(DEFAULT_EDGE_MS)
        }
        POINT_CLOCK_REGEX.find(text)?.let { m ->
            val t = (m.groupValues[1].toLong() * 60 + m.groupValues[2].toLong()) * 1000L
            return SearchTimeConstraint.Window((t - 2000L).coerceAtLeast(0L), t + 3000L)
        }
        POINT_SECONDS_REGEX.find(text)?.let { m ->
            val t = (m.groupValues[1].toDouble() * 1000).toLong()
            return SearchTimeConstraint.Window((t - 2000L).coerceAtLeast(0L), t + 3000L)
        }
        return SearchTimeConstraint.None
    }

    private fun stripTimePhrases(text: String): String {
        var r = text
        r = WINDOW_REGEX.replace(r, " ")
        r = NTH_MINUTE_REGEX.replace(r, " ")
        r = FROM_START_REGEX.replace(r, " ")
        r = FROM_END_REGEX.replace(r, " ")
        r = POINT_CLOCK_REGEX.replace(r, " ")
        r = POINT_SECONDS_REGEX.replace(r, " ")
        for (w in listOf("开头", "片头", "开始", "结尾", "末尾", "片尾", "最后", "分钟", "第")) {
            r = r.replace(w, " ")
        }
        return r
    }

    private fun amountToMs(amount: String, unit: String): Long {
        val v = amount.toDoubleOrNull() ?: return 0L
        return when (unit) {
            "秒" -> (v * 1000).toLong()
            else -> (v * 60_000).toLong()
        }
    }

    private const val DEFAULT_EDGE_MS = 10_000L
}
