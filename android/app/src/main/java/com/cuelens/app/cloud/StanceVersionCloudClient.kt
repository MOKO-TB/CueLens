package com.cuelens.app.cloud

import com.cuelens.app.model.VlmConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** 云端优化多版本文案的一次调用结果：角度标题 + 依据说明 + 模型名 + 实际发送字节数。 */
data class CloudVersionCopy(
    val headline: String,
    val basisSummary: String,
    val model: String,
    val payloadBytes: Long
)

/**
 * 口述立场多版本「角度标题 + 依据说明」的云端优化（可选路径，需用户配置 Key 并主动触发）：
 * - 只上传项目标题、版本名与端侧规则已生成的立场 / 依据摘要（纯文本，不含画面、原片、文件路径或任何个人标识）；
 * - 仅改写角度与表述，版本的片段编排、风格、配乐、调色与快照完全不变；依据仍以端侧抽取的口述评价 / 已核对事实为唯一来源；
 * - 任何失败（无 Key / 网络 / 格式不符 / 空字段）返回 null，调用方保持端侧规则文案并如实提示，来源始终标注、可一键回退端侧版。
 */
object StanceVersionCloudClient {

    const val MAX_HEADLINE_LENGTH = 16
    const val MAX_BASIS_LENGTH = 260
    const val MAX_INPUT_BASIS_LENGTH = 900

    val SYSTEM_PROMPT: String = """
        你是短视频「多版本角度文案」编辑，只能依据给定的端侧立场推断与依据摘要改写角度标题与依据说明。
        【红线】
        1. 禁止新增任何未在输入中出现的评价词、价格、店名、地点、人名、事实或情节；
        2. 保留正负评价的原始倾向，不得把负向写成正向或把正向写成负向，不得编造吐槽点或推荐语；
        3. headline 不超过 $MAX_HEADLINE_LENGTH 个字；basis 不超过 $MAX_BASIS_LENGTH 个字，用 2~4 句说明该版本用了哪些口述评价与已核对事实；
        4. 仅返回纯 JSON：{"headline":"...","basis":"..."}，不要 Markdown 代码块或额外文字。
    """.trimIndent()

    /** 构造用户提示词（纯文本；只包含项目标题、版本名、角色与端侧依据摘要）。 */
    fun buildUserPrompt(
        projectTitle: String,
        versionName: String,
        roleLabel: String,
        localBasisText: String
    ): String = buildString {
        appendLine("项目：${projectTitle.trim().take(30).ifBlank { "未命名项目" }}")
        appendLine("版本：${versionName.trim().take(20)}（$roleLabel）")
        appendLine("端侧规则生成的立场与依据摘要（唯一事实来源）：")
        appendLine(localBasisText.trim().take(MAX_INPUT_BASIS_LENGTH))
        appendLine("请基于以上内容改写该版本的角度标题与依据说明。")
    }

    private fun cleanField(raw: String, maxLen: Int): String {
        val cleaned = raw.trim()
            .trim('"', '“', '”', '\'', '「', '」')
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return ""
        return if (cleaned.length <= maxLen) cleaned else cleaned.take(maxLen - 1).trimEnd() + "…"
    }

    /**
     * 解析云端返回：仅接受包含 `{"headline":"...","basis":"..."}` 的内容；缺字段 / 非法 JSON 返回 null。
     * 自动去掉首尾引号、合并空白，并截断到 [MAX_HEADLINE_LENGTH] / [MAX_BASIS_LENGTH]。
     */
    fun parseResponse(content: String): Pair<String, String>? {
        return try {
            val start = content.indexOf('{')
            val end = content.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val obj = JSONObject(content.substring(start, end + 1))
            val headline = cleanField(obj.optString("headline"), MAX_HEADLINE_LENGTH)
            val basis = cleanField(obj.optString("basis"), MAX_BASIS_LENGTH)
            if (headline.isEmpty() || basis.isEmpty()) null else headline to basis
        } catch (_: Exception) {
            null
        }
    }

    /** 云端优化后的落库文案：自带来源标注，便于导出 / 复制时仍可辨认来源。 */
    fun toStoredCloudSummary(copy: CloudVersionCopy): String = buildString {
        appendLine("【角度】${copy.headline}")
        appendLine(copy.basisSummary)
        appendLine("【来源】云端优化（${copy.model}）· 仅改写角度与表述，评价与事实依据来自端侧规则抽取；可回退端侧版")
    }.trim()

    /** 发送请求（阻塞）；失败 / 无 Key 返回 null。 */
    fun requestOptimizedCopy(
        projectTitle: String,
        versionName: String,
        roleLabel: String,
        localBasisText: String,
        config: VlmConfig
    ): CloudVersionCopy? {
        if (!config.hasValidKey || localBasisText.isBlank()) return null
        return runCatching {
            val endpoint = "${config.baseUrl.trimEnd('/')}/chat/completions"
            val payload = JSONObject()
                .put("model", config.model)
                .put("temperature", 0.4)
                .put(
                    "messages",
                    JSONArray()
                        .put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                        .put(
                            JSONObject().put("role", "user")
                                .put("content", buildUserPrompt(projectTitle, versionName, roleLabel, localBasisText))
                        )
                )
            val body = payload.toString().toByteArray(Charsets.UTF_8)
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            }
            conn.outputStream.use { it.write(body) }
            if (conn.responseCode !in 200..299) {
                return@runCatching null
            }
            val raw = conn.inputStream.bufferedReader().readText()
            val content = JSONObject(raw)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
            val parsed = parseResponse(content) ?: return@runCatching null
            CloudVersionCopy(
                headline = parsed.first,
                basisSummary = parsed.second,
                model = config.model.trim().ifBlank { "云端模型" },
                payloadBytes = body.size.toLong()
            )
        }.getOrNull()
    }
}
