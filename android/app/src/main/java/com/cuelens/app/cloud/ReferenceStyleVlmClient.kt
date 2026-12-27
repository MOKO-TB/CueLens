package com.cuelens.app.cloud

import com.cuelens.app.model.VlmConfig
import com.cuelens.app.refstyle.ReferenceStyleAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 参考片风格临摹 · 可选云端 VLM 关键帧风格标签客户端。
 *
 * 仅在用户配置 Key 且显式勾选「云端补充风格标签」时调用：
 * 发送 ≤ 3 张 384px 低带宽关键帧 JPEG（与实时看图同口径），返回风格标签；
 * 任何失败（无 Key / 网络异常 / 格式不符）返回 null，由调用方如实回退端侧启发式。
 * 不上传参考片视频 / 音频本身。
 */
object ReferenceStyleVlmClient {

    /** 成功返回 (风格标签, 请求字节数)；失败返回 null。 */
    suspend fun analyzeStyleKeyframes(
        keyframeJpegs: List<String>,
        config: VlmConfig
    ): Pair<List<String>, Long>? = withContext(Dispatchers.IO) {
        if (!config.hasValidKey || keyframeJpegs.isEmpty()) return@withContext null
        val prompt = """
            你是短视频风格分析师。下面是同一支参考片的 ${keyframeJpegs.size} 张关键帧（按时间顺序）。
            请只从画面视觉风格角度归纳标签（色调 / 光线 / 氛围 / 题材），不要描述具体人物身份或隐私信息。
            严格返回 JSON（不要加 markdown 代码块）：
            {"styleTags": ["4-8个中文短标签，每个不超过8字，如：暖调胶片、夜景霓虹、清新日系、高对比"]}
        """.trimIndent()

        val userContent = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
        keyframeJpegs.take(3).forEach { b64 ->
            userContent.put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
            )
        }
        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("temperature", 0.2)
            .put(
                "messages",
                JSONArray().put(JSONObject().put("role", "user").put("content", userContent))
            )

        return@withContext runCatching {
            val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
            val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            }
            conn.outputStream.use { it.write(bodyBytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299 || raw.isBlank()) return@runCatching null
            val tags = ReferenceStyleAnalyzer.parseCloudTags(LiveDirectorVlmClient.extractAssistantContent(raw))
            if (tags.isEmpty()) null else tags to bodyBytes.size.toLong()
        }.getOrNull()
    }
}
