package com.cuelens.app.cloud

import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.ChapterPlannerEngine
import com.cuelens.app.model.ChapterClipInput
import com.cuelens.app.model.ChapterPlan
import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.model.VlmConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** 云端标题优化的一次调用结果：优化后的标题（与章节同序）+ 实际发送的字节数。 */
data class CloudChapterTitles(
    val titles: List<String>,
    val model: String,
    val payloadBytes: Long
)

/**
 * 章节小标题的云端优化（可选路径，需用户配置 Key 并主动触发）：
 * - 只上传章节标题、每章镜头景别、槽位标题、口述场记与字幕文本（纯文本，不含任何画面或原片）；
 * - 仅改写标题，章节边界仍由端侧规则决定；
 * - 任何失败（无 Key / 网络 / 格式不符 / 数量不一致）返回 null，由调用方回退端侧标题并如实标注。
 */
object ChapterTitleClient {

    val SYSTEM_PROMPT = """
        你是短视频「章节小标题」助手，风格有故事、有个性但必须忠于素材。
        【红线】
        1. 只能依据下方给出的槽位标题、口述原话、字幕与已核对事实改写标题，禁止编造价格、店名、地点、人名或情节；
        2. 每条标题不超过 16 个字，不要加序号、引号、换行或表情；
        3. 输出条数必须与输入章节数相同，顺序一致；
        4. 仅返回纯 JSON，格式：{"titles":["标题1","标题2","..."]}。
    """.trimIndent()

    fun buildUserPrompt(chapters: List<StoryChapter>, clips: List<ChapterClipInput>): String = buildString {
        appendLine("共 ${chapters.size} 个章节，请逐章改写小标题：")
        chapters.forEachIndexed { idx, ch ->
            val members = clips.filter { it.clipId in ch.clipIds }
            appendLine(
                "${idx + 1}. [${ChapterCodec.formatTimestamp(ch.startMs)}-${ChapterCodec.formatTimestamp(ch.endMs)}] " +
                    "当前标题：${ch.title}"
            )
            appendLine("   镜头：${members.joinToString("、") { it.shotType.label }.ifBlank { "未知" }}")
            members.firstOrNull { it.slotTitle.isNotBlank() }?.let { appendLine("   槽位：${it.slotTitle.take(24)}") }
            members.firstOrNull { it.voiceNote.isNotBlank() }?.let { appendLine("   口述：${it.voiceNote.take(40)}") }
            members.firstOrNull { it.subtitleText.isNotBlank() }?.let { appendLine("   字幕：${it.subtitleText.take(40)}") }
            val facts = members.flatMap { it.verifiedFactValues }.distinct()
            if (facts.isNotEmpty()) appendLine("   已核对事实：${facts.joinToString("、").take(40)}")
        }
    }

    /**
     * 解析云端返回：仅接受 `{"titles":[...]}` 且条数与 [expectedCount] 一致、每条非空；
     * 标题去掉引号 / 序号前缀并截断到 [ChapterPlannerEngine.MAX_TITLE_LENGTH]。不满足返回 null。
     */
    fun parseTitlesResponse(content: String, expectedCount: Int): List<String>? {
        if (expectedCount <= 0) return null
        return try {
            val jsonStart = content.indexOf('{')
            val jsonEnd = content.lastIndexOf('}')
            if (jsonStart < 0 || jsonEnd <= jsonStart) return null
            val arr = JSONObject(content.substring(jsonStart, jsonEnd + 1)).optJSONArray("titles") ?: return null
            if (arr.length() != expectedCount) return null
            val titles = (0 until arr.length()).map { i ->
                arr.optString(i)
                    .trim()
                    .trim('"', '“', '”', '\'')
                    .replace(Regex("^\\d+[.、．)）]\\s*"), "")
                    .replace(Regex("^[（(]\\d+[)）]\\s*"), "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
            if (titles.any { it.isEmpty() }) return null
            titles.map { ChapterPlannerEngine.clampTitle(it) }
        } catch (_: Exception) {
            null
        }
    }

    /** 发送请求（阻塞）；失败返回 null。 */
    fun requestRefinedTitles(
        chapters: List<StoryChapter>,
        clips: List<ChapterClipInput>,
        config: VlmConfig
    ): CloudChapterTitles? {
        if (!config.hasValidKey || chapters.isEmpty()) return null
        return runCatching {
            val endpoint = "${config.baseUrl.trimEnd('/')}/chat/completions"
            val payload = JSONObject()
                .put("model", config.model)
                .put("temperature", 0.5)
                .put(
                    "messages",
                    JSONArray()
                        .put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                        .put(JSONObject().put("role", "user").put("content", buildUserPrompt(chapters, clips)))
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
            val titles = parseTitlesResponse(content, chapters.size) ?: return@runCatching null
            CloudChapterTitles(titles = titles, model = config.model.trim(), payloadBytes = body.size.toLong())
        }.getOrNull()
    }

    /** 用云端标题替换端侧标题，返回标注为 [ChapterSource.CLOUD_REFINED] 的新计划。 */
    fun applyCloudTitles(plan: ChapterPlan, titles: List<String>, model: String): ChapterPlan {
        if (titles.size != plan.chapters.size) return plan
        val refined = plan.chapters.mapIndexed { idx, ch ->
            ch.copy(title = titles[idx], source = ChapterSource.CLOUD_REFINED, reason = "云端优化标题（$model）· 边界由端侧规则决定")
        }
        return plan.copy(
            chapters = refined,
            engineLabel = "云端章节标题优化 ($model) · 边界：${ChapterPlannerEngine.ENGINE_LABEL}",
            isCloudRefined = true,
            summaryNote = "章节边界由端侧规则切分，${refined.size} 个小标题经云端优化（$model）；仅上传了章节标题与口述 / 字幕文本"
        )
    }
}
