package com.cuelens.app.edge.narrative

import com.cuelens.app.model.ShotType

/**
 * 端侧小模型离线叙事规划 · 提示词协议 v1（纯 Kotlin，可直接 JVM 单测）。
 *
 * 与 `tools/edge_narrative/prompt_spec.py` 中的桌面评测提示词逐字一致：
 * 修改任何一行规则、字段说明或素材行格式都必须同步提升 [PROMPT_VERSION] 并重跑桌面评测与黄金单测，
 * 否则「桌面实测通过的真实输出」与端侧协议不再对应。
 */
object EdgeNarrativePromptBuilder {

    const val PROMPT_VERSION = "edge-narrative-v1"
    const val PROTOCOL_VERSION = "edge-narrative-v1"
    const val MAX_GENERATION_TOKENS = 768
    const val TEMPERATURE = 0f

    private const val SHOT_TYPE_FALLBACK_NOTE = "景别标签"

    /** 系统提示词（与 prompt_spec.py 的 SYSTEM_PROMPT 逐字一致）。 */
    val SYSTEM_PROMPT: String = """
你是 CueLens 的端侧短视频叙事规划助手。请根据输入的素材元数据与真实口述场记，为离线剪辑输出叙事方案、分镜、口播要点与字幕文案。
只输出一个严格 JSON 对象：不要 Markdown 代码块、不要注释、不要解释或多余文字。
规则：
1. storyboard 必须按建议的叙事顺序覆盖输入中的每个 clipId 恰好一次；clipId 只能取输入给出的值。
2. 严禁编造输入中未出现的价格、数字、店名、地点或评价；subtitle 与 voiceoverPoints 只能改写素材中的真实口述、字幕草稿与项目意图，信息不足时用不含数字的概括表达。
3. subtitle 是该镜头的字幕文案：有口述的镜头必须基于口述或字幕草稿改写为一句 6-24 个字；无口述镜头可写不虚构事实的画面描述，没有把握时直接写空字符串 ""（不要写「无」「暂无」）；不含换行、引号、话题标签或表情。
4. voiceoverPoints 是 2-5 条口播要点，每条 6-24 个字，用自己的话按叙事顺序概括要讲的内容，不要整句照抄口述原文；不足 2 条时结合项目意图补足，不要重复。
5. role 用 2-4 个字标注该镜头的叙事角色，如：开场、环境、细节、口播、亮点、过渡、收尾；included=false 的镜头 role 写「备用」、purpose 写「本轮不保留」（不要写「无」）。
6. shotType 只能是 WIDE、MEDIUM、CLOSE_UP、INTERACTION、TRANSITION、TALKING 之一；purpose 用 6-24 个字说明该镜头的叙事作用。
7. included 表示是否保留该镜头：默认 true；只有「低质=是且口述=无」的镜头才可设为 false（至多 1 个），其余一律 true，且至少保留 1 个镜头。
8. summary 用 10-40 个字概括整体叙事思路，不要照抄项目信息行。
9. voiceoverPoints 必须放在顶层对象（与 summary、storyboard 同级），不要放进 storyboard 的元素里；每个 storyboard 元素只含 clipId、included、role、shotType、purpose、subtitle 六个字段。""".trim()

    private const val FORMAT_LINE =
        "【输出格式】只输出一个 JSON 对象，顶层字段为 summary（10-40 字字符串）、storyboard（数组，每段一个元素，含 clipId 整数、included 布尔（默认 true）、role 2-4 字字符串、shotType 六选一枚举、purpose 6-24 字字符串、subtitle 6-24 字字符串（无口述可留空 \"\"））、voiceoverPoints（2-5 条 6-24 字字符串的数组）。不要输出 Markdown、解释或占位符。"

    private val WHITESPACE = Regex("[\\s\\u3000\\u00A0]+")

    /** JSON Schema：约束顶层结构与枚举/数组长度；运行时支持时用于约束解码（如 llama.cpp `-jf`）。 */
    val JSON_SCHEMA: String = """
{"type":"object","properties":{"summary":{"type":"string"},"storyboard":{"type":"array","minItems":1,"maxItems":8,"items":{"type":"object","properties":{"clipId":{"type":"integer"},"included":{"type":"boolean"},"role":{"type":"string"},"shotType":{"type":"string","enum":["WIDE","MEDIUM","CLOSE_UP","INTERACTION","TRANSITION","TALKING"]},"purpose":{"type":"string"},"subtitle":{"type":"string"}},"required":["clipId","included","role","shotType","purpose","subtitle"],"additionalProperties":false}},"voiceoverPoints":{"type":"array","minItems":2,"maxItems":5,"items":{"type":"string"}}},"required":["summary","storyboard","voiceoverPoints"],"additionalProperties":false}
""".trim()

    /** 折叠空白并截断（与 Python `" ".join(text.split())` + 省略号截断一致）。 */
    fun normalizeText(text: String, limit: Int): String {
        val s = text.trim().replace(WHITESPACE, " ")
        return if (s.length <= limit) s else s.substring(0, limit) + "…"
    }

    fun buildUserPrompt(request: EdgeNarrativeRequest): String {
        val style = request.style
        val targetLabel = if (request.targetDurationSec > 0) "${request.targetDurationSec}秒" else "自动"
        val instruction = normalizeText(request.editInstruction, 60).ifEmpty { "（无，按一键精剪）" }
        val sorted = request.sortedClips
        val lines = ArrayList<String>(sorted.size + 6)
        lines += "【项目】标题：${normalizeText(request.projectTitle, 30)}｜意图：${normalizeText(request.userIntent, 80)}｜" +
            "风格：${style.displayName}（${style.name}：${style.description}）｜目标时长：$targetLabel｜配乐：${normalizeText(request.bgmLabel, 20)}"
        lines += "【本轮指令】$instruction"
        lines += "【素材】（共 ${sorted.size} 段，按拍摄顺序；“无”表示未提供）"
        sorted.forEach { c ->
            val shotLabel = shotTypeLabel(c.shotType)
            lines += "- clipId=${c.clipId}｜序=${c.order}｜景别=${c.shotType}（$shotLabel）｜时长=${c.durationMs}ms｜" +
                "画质=${c.qualityScore}｜低质=${if (c.lowQuality) "是" else "否"}｜" +
                "地点=${normalizeText(c.locationHint, 20).ifEmpty { "无" }}｜" +
                "口述=${normalizeText(c.voiceNote, 80).ifEmpty { "无" }}｜" +
                "字幕草稿=${normalizeText(c.subtitleDraft, 40).ifEmpty { "无" }}"
        }
        if (request.facts.isNotEmpty()) {
            val factText = request.facts.joinToString("；") { f ->
                val clipSuffix = f.clipId?.let { "（clipId=$it）" } ?: ""
                "${f.categoryLabel} ${f.value}$clipSuffix"
            }
            lines += "【已抽取事实】$factText"
        }
        lines += FORMAT_LINE
        lines += "请直接输出最终 JSON："
        return lines.joinToString("\n")
    }

    private fun shotTypeLabel(raw: String): String {
        val known = ShotType.entries.firstOrNull { it.name == raw } ?: return raw.ifBlank { SHOT_TYPE_FALLBACK_NOTE }
        return known.label
    }

    /** 组装一次可交给 [EdgeNarrativeModelRunner] 的生成请求（ChatML 包装由具体运行时负责）。 */
    fun buildGenerationRequest(request: EdgeNarrativeRequest): EdgeNarrativeGenerationRequest =
        EdgeNarrativeGenerationRequest(
            systemPrompt = SYSTEM_PROMPT,
            userPrompt = buildUserPrompt(request),
            jsonSchema = JSON_SCHEMA,
            maxTokens = MAX_GENERATION_TOKENS,
            temperature = TEMPERATURE
        )
}
