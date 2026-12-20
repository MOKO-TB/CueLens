package com.cuelens.app.edge.narrative

import com.cuelens.app.model.ShotType
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** 协议校验失败原因（code 稳定，供单测与透明度说明引用）。 */
data class EdgeNarrativeValidationError(val code: String, val message: String)

/** JSON 对象抽取结果（纯字符串扫描，不依赖宽松解析器的容错）。 */
data class EdgeNarrativeExtraction(val json: String?, val error: EdgeNarrativeValidationError?)

sealed class EdgeNarrativeParseResult {
    data class Valid(val plan: EdgeNarrativePlan) : EdgeNarrativeParseResult()
    data class Invalid(val error: EdgeNarrativeValidationError, val rawExcerpt: String? = null) : EdgeNarrativeParseResult()
}

/**
 * 端侧小模型输出协议（edge-narrative-v1）解析与校验 —— 纯 Kotlin，可直接 JVM 单测。
 *
 * 校验规则（与提示词规则一一对应，任何一项失败都整体拒绝并由上层回退现有离线规则）：
 * 1) 输出只允许是单个 JSON 对象（可带首尾 Markdown 代码围栏），长度 ≤ [MAX_RAW_CHARS]，不得有解释文字或尾随文本；
 * 2) 字段类型严格：summary/purpose/subtitle/voiceoverPoints 必须是字符串，included 必须是布尔值，clipId 必须是整数；
 * 3) storyboard 必须按任意顺序覆盖输入中的每个 clipId 恰好一次，数量与输入素材数相同；
 * 4) 每段 role 1–6 字、purpose 4–32 字、subtitle 4–32 字、shotType 必须为 6 种景别枚举之一；
 * 5) voiceoverPoints 2–5 条、每条 4–32 字、不重复；
 * 6) 至少保留 1 个镜头；只能排除「无口述且低质」的镜头或本轮指令明确要求去掉的镜头，且至多排除 max(1, 指令排除数) 个；
 * 7) 反编造：summary / purpose / subtitle / voiceoverPoints 中出现的每个阿拉伯数字都必须能在输入语料中找到；
 * 8) 拒绝「无 / … / 待补充 / 一句话叙事思路」等占位文本与换行。
 */
object EdgeNarrativeProtocol {

    const val PROTOCOL_VERSION = "edge-narrative-v1"

    const val MAX_RAW_CHARS = 4096
    const val MAX_STORYBOARD_ITEMS = 8

    const val MIN_SUMMARY_LEN = 6
    const val MAX_SUMMARY_LEN = 60
    const val MAX_ROLE_LEN = 6
    const val MIN_PURPOSE_LEN = 4
    const val MAX_PURPOSE_LEN = 32
    const val MIN_SUBTITLE_LEN = 4
    const val MAX_SUBTITLE_LEN = 32
    const val MIN_VOICEOVER_POINTS = 2
    const val MAX_VOICEOVER_POINTS = 5
    const val MIN_VOICEOVER_POINT_LEN = 4
    const val MAX_VOICEOVER_POINT_LEN = 32

    // 稳定错误码
    const val ERR_EMPTY = "EMPTY_OUTPUT"
    const val ERR_TOO_LONG = "OUTPUT_TOO_LONG"
    const val ERR_NO_JSON = "NO_JSON_OBJECT"
    const val ERR_UNTERMINATED = "UNTERMINATED_JSON"
    const val ERR_TRAILING = "TRAILING_TEXT"
    const val ERR_INVALID_JSON = "INVALID_JSON"
    const val ERR_SUMMARY = "SUMMARY_INVALID"
    const val ERR_STORYBOARD = "STORYBOARD_INVALID"
    const val ERR_COVERAGE = "STORYBOARD_COVERAGE"
    const val ERR_ITEM = "ITEM_INVALID"
    const val ERR_SHOT_TYPE = "SHOT_TYPE_INVALID"
    const val ERR_NONE_INCLUDED = "NONE_INCLUDED"
    const val ERR_EXCLUSION = "EXCLUSION_NOT_ALLOWED"
    const val ERR_VOICEOVER = "VOICEOVER_INVALID"
    const val ERR_PLACEHOLDER = "PLACEHOLDER_TEXT"
    const val ERR_FABRICATED_NUMBER = "FABRICATED_NUMBER"

    private val NUMBER_REGEX = Regex("\\d+(?:\\.\\d+)?")

    private val PLACEHOLDER_TEXTS = setOf(
        "无", "无。", "暂无", "待补充", "待定", "占位", "略", "...", "…", "……",
        "一句话", "一句话叙事思路", "一句字幕文案", "口播要点一", "口播要点二",
        "null", "none", "n/a"
    )

    private class ValidationFailure(val error: EdgeNarrativeValidationError) : RuntimeException(error.message)

    private data class ParsedItem(
        val clipId: Long,
        val included: Boolean,
        val role: String,
        val shotType: ShotType,
        val purpose: String,
        val subtitle: String
    )

    private fun fail(code: String, message: String): Nothing = throw ValidationFailure(EdgeNarrativeValidationError(code, message))

    fun isPlaceholder(text: String): Boolean {
        val t = text.trim()
        if (t in PLACEHOLDER_TEXTS || t.lowercase(Locale.ROOT) in PLACEHOLDER_TEXTS) return true
        val core = t.trim('.', '。', '…', '·', ' ', '，', ',', '-', '_', '—', '~')
        return core.isEmpty()
    }

    /** 去掉首尾 Markdown 代码围栏（仅处理整段输出被 ``` 包裹的情况，不做「从解释文字里抠 JSON」的宽松兜底）。 */
    fun stripCodeFences(raw: String): String {
        var s = raw.trim()
        if (s.startsWith("```")) {
            val firstNewline = s.indexOf('\n')
            s = if (firstNewline >= 0) s.substring(firstNewline + 1) else s.removePrefix("```")
            s = s.trim()
            if (s.endsWith("```")) s = s.removeSuffix("```").trim()
        }
        return s
    }

    /**
     * 从模型原始文本中抽取单个 JSON 对象（字符串感知的括号配对）。
     * 只接受：可选代码围栏 + 一个完整 JSON 对象 + 尾随空白；其余一律给出明确错误码。
     */
    fun extractJsonObject(raw: String): EdgeNarrativeExtraction {
        if (raw.isBlank()) return EdgeNarrativeExtraction(null, EdgeNarrativeValidationError(ERR_EMPTY, "模型输出为空"))
        if (raw.length > MAX_RAW_CHARS) {
            return EdgeNarrativeExtraction(
                null,
                EdgeNarrativeValidationError(ERR_TOO_LONG, "模型输出 ${raw.length} 字符，超过上限 $MAX_RAW_CHARS 字符")
            )
        }
        val s = stripCodeFences(raw)
        if (!s.startsWith("{")) {
            return EdgeNarrativeExtraction(null, EdgeNarrativeValidationError(ERR_NO_JSON, "输出不是以 { 开头的 JSON 对象"))
        }
        var depth = 0
        var inString = false
        var escaped = false
        var endIndex = -1
        for (i in s.indices) {
            val ch = s[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            endIndex = i
                            break
                        }
                    }
                }
            }
        }
        if (endIndex < 0) {
            return EdgeNarrativeExtraction(null, EdgeNarrativeValidationError(ERR_UNTERMINATED, "JSON 对象未闭合（可能被截断或括号不配对）"))
        }
        val trailing = s.substring(endIndex + 1).trim()
        if (trailing.isNotEmpty()) {
            return EdgeNarrativeExtraction(
                null,
                EdgeNarrativeValidationError(ERR_TRAILING, "JSON 对象之后存在多余文本：${trailing.take(24)}")
            )
        }
        return EdgeNarrativeExtraction(s.substring(0, endIndex + 1), null)
    }

    fun parseAndValidate(raw: String, request: EdgeNarrativeRequest): EdgeNarrativeParseResult {
        val extraction = extractJsonObject(raw)
        extraction.error?.let { return EdgeNarrativeParseResult.Invalid(it, excerpt(raw)) }
        val obj = try {
            JSONObject(extraction.json!!)
        } catch (e: Exception) {
            return EdgeNarrativeParseResult.Invalid(
                EdgeNarrativeValidationError(ERR_INVALID_JSON, "JSON 解析失败：${e.message?.take(80) ?: e.javaClass.simpleName}"),
                excerpt(raw)
            )
        }
        return try {
            EdgeNarrativeParseResult.Valid(validateObject(obj, request))
        } catch (f: ValidationFailure) {
            EdgeNarrativeParseResult.Invalid(f.error, excerpt(raw))
        }
    }

    private fun excerpt(raw: String): String = raw.trim().take(200)

    private fun validateObject(obj: JSONObject, request: EdgeNarrativeRequest): EdgeNarrativePlan {
        val clipMap = request.clipById
        val expectedCount = request.clips.size
        if (expectedCount == 0) fail(ERR_STORYBOARD, "请求中没有素材，无法校验叙事方案")

        // 1) summary
        val summary = requireString(obj, "summary", ERR_SUMMARY)
        checkDisplayText(summary, "summary", MIN_SUMMARY_LEN, MAX_SUMMARY_LEN, ERR_SUMMARY)

        // 2) storyboard
        val arr = obj.opt("storyboard") as? JSONArray ?: fail(ERR_STORYBOARD, "缺少 storyboard 数组")
        if (arr.length() > MAX_STORYBOARD_ITEMS) {
            fail(ERR_STORYBOARD, "storyboard 超过上限 $MAX_STORYBOARD_ITEMS 项（实际 ${arr.length()} 项）")
        }
        if (arr.length() != expectedCount) {
            fail(ERR_COVERAGE, "storyboard 必须覆盖全部 $expectedCount 段素材且不重复，实际 ${arr.length()} 项")
        }

        val parsed = ArrayList<ParsedItem>(expectedCount)
        val seen = HashSet<Long>()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i) as? JSONObject ?: fail(ERR_ITEM, "storyboard[$i] 不是 JSON 对象")
            val rawId = item.opt("clipId")
            if (rawId !is Number) fail(ERR_ITEM, "storyboard[$i] 缺少整数 clipId")
            val d = rawId.toDouble()
            if (!d.isFinite() || d != Math.floor(d) || d < 1.0 || d > 9.0e15) {
                fail(ERR_ITEM, "storyboard[$i] 的 clipId 不是合法整数：$rawId")
            }
            val clipId = d.toLong()
            clipMap[clipId] ?: fail(ERR_ITEM, "storyboard[$i] 的 clipId=$clipId 不在输入素材中")
            if (!seen.add(clipId)) fail(ERR_ITEM, "clipId=$clipId 在 storyboard 中重复出现")

            val included = item.opt("included") as? Boolean
                ?: fail(ERR_ITEM, "clipId=$clipId 的 included 必须为布尔值 true/false")
            val clipInput = clipMap.getValue(clipId)

            // 被排除的镜头不参与成片：role / purpose / shotType 写「无」等占位时归一化为「备用 / 本轮不保留 / 素材原景别」，
            // 其余（保留镜头或非占位非法值）照常严格校验。
            val roleRaw = requireString(item, "role", ERR_ITEM, "clipId=$clipId 的 role").trim()
            val role = if (!included && (roleRaw.isEmpty() || isPlaceholder(roleRaw))) {
                "备用"
            } else {
                checkDisplayText(roleRaw, "clipId=$clipId 的 role", 1, MAX_ROLE_LEN, ERR_ITEM)
                roleRaw
            }

            val shotRaw = requireString(item, "shotType", ERR_SHOT_TYPE, "clipId=$clipId 的 shotType").trim()
            val shotType = if (!included && (shotRaw.isEmpty() || isPlaceholder(shotRaw))) {
                ShotType.fromNameSafe(clipInput.shotType)
            } else {
                ShotType.entries.firstOrNull { it.name == shotRaw.uppercase(Locale.US) }
                    ?: fail(ERR_SHOT_TYPE, "clipId=$clipId 的 shotType 非法：$shotRaw（只允许 6 种景别枚举名）")
            }

            val purposeRaw = requireString(item, "purpose", ERR_ITEM, "clipId=$clipId 的 purpose").trim()
            val purpose = if (!included && (purposeRaw.isEmpty() || isPlaceholder(purposeRaw))) {
                "本轮不保留"
            } else {
                checkDisplayText(purposeRaw, "clipId=$clipId 的 purpose", MIN_PURPOSE_LEN, MAX_PURPOSE_LEN, ERR_ITEM)
                purposeRaw
            }

            // 无口述且无字幕草稿的镜头（或被排除镜头）允许 subtitle 留空 / 占位 → 归一化为空串（不生成字幕文案）；
            // 有口述的保留镜头必须给出 4–32 字且不含编造数字的字幕文案。
            val silentClip = clipInput.voiceNote.isBlank() && clipInput.subtitleDraft.isBlank()
            val subtitleRaw = requireString(item, "subtitle", ERR_ITEM, "clipId=$clipId 的 subtitle").trim()
            val subtitle = if ((silentClip || !included) && (subtitleRaw.isEmpty() || isPlaceholder(subtitleRaw))) {
                ""
            } else {
                checkDisplayText(subtitleRaw, "clipId=$clipId 的 subtitle", MIN_SUBTITLE_LEN, MAX_SUBTITLE_LEN, ERR_ITEM)
                subtitleRaw
            }

            parsed += ParsedItem(clipId, included, role, shotType, purpose, subtitle)
        }

        // 3) 覆盖性（与输入 clipId 集合逐一相等）
        if (seen != clipMap.keys) {
            val missing = clipMap.keys - seen
            val extra = seen - clipMap.keys
            fail(ERR_COVERAGE, "storyboard 未覆盖全部素材：缺少 ${missing.sorted()}，多出 ${extra.sorted()}")
        }

        // 4) 保留 / 排除约束
        val includedCount = parsed.count { it.included }
        if (includedCount < 1) fail(ERR_NONE_INCLUDED, "storyboard 必须至少保留 1 个镜头")
        val excluded = parsed.filter { !it.included }
        val maxExcluded = maxOf(1, request.excludedByInstruction.size)
        if (excluded.size > maxExcluded) {
            fail(ERR_EXCLUSION, "最多排除 $maxExcluded 个镜头（实际排除 ${excluded.size} 个）")
        }
        excluded.forEach { it ->
            val clip = clipMap.getValue(it.clipId)
            val allowedByQuality = clip.lowQuality && clip.voiceNote.isBlank()
            if (!allowedByQuality && it.clipId !in request.excludedByInstruction) {
                fail(ERR_EXCLUSION, "clipId=${it.clipId} 画质正常或有真实口述，不能排除（仅允许排除无口述且低质的镜头，或本轮指令明确要求去掉的镜头）")
            }
        }

        // 5) 口播要点
        val voArr = obj.opt("voiceoverPoints") as? JSONArray ?: fail(ERR_VOICEOVER, "缺少 voiceoverPoints 数组")
        if (voArr.length() !in MIN_VOICEOVER_POINTS..MAX_VOICEOVER_POINTS) {
            fail(ERR_VOICEOVER, "voiceoverPoints 需为 $MIN_VOICEOVER_POINTS–$MAX_VOICEOVER_POINTS 条，实际 ${voArr.length()} 条")
        }
        val points = ArrayList<String>(voArr.length())
        for (i in 0 until voArr.length()) {
            val v = voArr.opt(i) as? String ?: fail(ERR_VOICEOVER, "voiceoverPoints[$i] 不是字符串")
            val t = v.trim()
            checkDisplayText(t, "voiceoverPoints[$i]", MIN_VOICEOVER_POINT_LEN, MAX_VOICEOVER_POINT_LEN, ERR_VOICEOVER)
            points += t
        }
        if (points.distinct().size != points.size) fail(ERR_VOICEOVER, "voiceoverPoints 存在重复条目")

        // 6) 反编造：生成文本里的数字必须在输入语料中出现过
        val corpus = request.sourceCorpus
        val textsToCheck = buildList {
            add("summary" to summary.trim())
            parsed.forEach { add("clipId=${it.clipId} 的 purpose" to it.purpose); add("clipId=${it.clipId} 的 subtitle" to it.subtitle) }
            points.forEachIndexed { idx, p -> add("voiceoverPoints[$idx]" to p) }
        }
        textsToCheck.forEach { (field, text) ->
            NUMBER_REGEX.findAll(text).forEach { m ->
                val token = m.value
                if (!corpus.contains(token)) {
                    fail(ERR_FABRICATED_NUMBER, "$field 中的数字「$token」未在输入素材中出现（疑似编造）：$text")
                }
            }
        }

        // 7) 组装计划（trim 窗口由编排层用端侧规则底稿回填）
        val storyboard = parsed.mapIndexed { idx, it ->
            val dur = clipMap.getValue(it.clipId).durationMs.coerceAtLeast(0L)
            EdgeStoryboardItem(
                clipId = it.clipId,
                orderIndex = idx,
                included = it.included,
                role = it.role,
                shotType = it.shotType,
                purpose = it.purpose,
                subtitle = it.subtitle,
                trimStartMs = 0L,
                trimEndMs = dur,
                durationMs = dur,
                source = "MODEL"
            )
        }
        val subtitleCopy = storyboard.filter { it.included && it.subtitle.isNotBlank() }.map {
            EdgeSubtitleCopy(clipId = it.clipId, text = it.subtitle, source = "MODEL_COPY")
        }
        return EdgeNarrativePlan(
            summary = summary.trim(),
            storyboard = storyboard,
            voiceoverPoints = points,
            subtitleCopy = subtitleCopy
        )
    }

    private fun requireString(obj: JSONObject, key: String, code: String, label: String = key): String {
        val v = obj.opt(key)
        if (v !is String) fail(code, "$label 缺失或不是字符串")
        return v
    }

    private fun checkDisplayText(text: String, field: String, min: Int, max: Int, code: String) {
        val t = text.trim()
        if (t.isEmpty()) fail(code, "$field 为空")
        if (t.any { it == '\n' || it == '\r' || it == '\t' }) fail(code, "$field 不能包含换行或制表符")
        if (t.length !in min..max) fail(code, "$field 长度 ${t.length} 不在 $min–$max 范围：$t")
        if (isPlaceholder(t)) fail(ERR_PLACEHOLDER, "$field 为占位文本：$t")
    }
}
