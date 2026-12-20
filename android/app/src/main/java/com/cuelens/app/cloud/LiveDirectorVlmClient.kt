package com.cuelens.app.cloud

import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.LiveDirectorHint
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.VlmConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 端云协同 AI 现场视觉导演客户端：
 * 1) 连通性测试（SettingsDialog 一键检测 API Key 与端点可用性）
 * 2) 随拍现场取景帧多模态实时分析（384px 低带宽抽帧 ~15KB -> 返回 AI 所见画面 + 构图/拍摄建议）
 * 3) 按用户项目主题动态生成个性化 5 镜头剧本清单
 */
object LiveDirectorVlmClient {

    suspend fun testConnection(config: VlmConfig): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!config.hasValidKey) {
            return@withContext false to "请先填写 Base URL、模型名与 API Key"
        }
        val t0 = System.nanoTime()
        return@withContext try {
            val payload = JSONObject()
                .put("model", config.model.trim())
                .put("max_tokens", 16)
                .put("temperature", 0.0)
                .put(
                    "messages",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("content", "Reply OK.")
                    )
                )
            val (code, rawBody, _) = postChatCompletions(config, payload, readTimeoutMs = 15_000)
            val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            if (code in 200..299 && rawBody.isNotBlank()) {
                val reply = extractAssistantContent(rawBody).take(24).ifBlank { "OK" }
                true to "连接成功 (HTTP $code · ${elapsedMs}ms · ${config.model} · $reply)"
            } else {
                false to "连接失败 (${extractHttpError(code, rawBody)})"
            }
        } catch (e: Exception) {
            false to "网络异常：${e.message ?: "请检查网络或 Base URL"}"
        }
    }

    suspend fun analyzeLiveFrame(
        jpegBase64: String,
        project: ProjectEntity,
        slots: List<ShotSlotEntity>,
        metrics: FrameMetrics,
        config: VlmConfig
    ): Pair<LiveDirectorHint, Long> = withContext(Dispatchers.IO) {
        if (!config.hasValidKey) {
            return@withContext LiveDirectorHint(
                sceneSeen = "离线端侧分析：${metrics.inferredShotType.label}",
                liveTip = "配置多模态 API Key 后，可让 AI 实时看懂画面内容并给出下一镜建议",
                nextAction = "当前清晰度 ${metrics.sharpnessScore} / 曝光 ${metrics.exposureScore}",
                matchedSlotTitle = null,
                engineLabel = FrameMetrics.ENGINE_INT8_V2,
                updatedAtMs = System.currentTimeMillis(),
                isError = false
            ) to 0L
        }

        val pendingSlots = slots.filter { !it.isCompleted }.joinToString("、") { "${it.title}(${ShotType.fromNameSafe(it.shotType).label})" }
            .ifBlank { "所有镜头清单均已覆盖，可自由补拍花絮或特写" }

        val prompt = """
            你是 CueLens 拍摄现场 AI 导演，请观察这张实时取景画面（已转为正向视角）给出简明中文场记指导。
            项目主题：${project.title}
            创作意图：${project.userIntent}
            当前待补齐镜头清单：$pendingSlots
            端侧传感器参考：识别景别=${metrics.inferredShotType.label}，清晰=${metrics.sharpnessScore}，曝光=${metrics.exposureScore}，稳定性=${metrics.stabilityScore}
            请严格返回 JSON（不要加 markdown 代码块）：
            {
              "sceneSeen": "用10-18字描述你当前画面中具体看到了什么物体/人物/光线",
              "liveTip": "给出1条可立即操作的运镜、机位、打光或焦距建议(28字以内)",
              "nextAction": "拍完这镜后下一镜建议拍什么或该说哪句口述(22字以内)",
              "matchedSlotTitle": "最匹配上述待补齐清单的某一项名称，若都不匹配返回空字符串"
            }
        """.trimIndent()

        val userContent = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$jpegBase64"))
            )

        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("temperature", 0.3)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", userContent)
                )
            )

        return@withContext try {
            val (code, rawBody, sentBytes) = postChatCompletions(config, payload, readTimeoutMs = 20_000)
            if (code !in 200..299 || rawBody.isBlank()) {
                val err = extractHttpError(code, rawBody)
                LiveDirectorHint(
                    sceneSeen = "AI 实时看图调用失败 ($err)",
                    liveTip = "请检查设置中的 API Key、模型名是否支持图片输入或网络连通性",
                    nextAction = "当前先按端侧景别雷达提示取景",
                    matchedSlotTitle = null,
                    engineLabel = "云端异常 ($err)",
                    updatedAtMs = System.currentTimeMillis(),
                    isError = true
                ) to sentBytes
            } else {
                val content = extractAssistantContent(rawBody)
                val hint = parseLiveDirectorResponse(content, config.model)
                hint to sentBytes
            }
        } catch (e: Exception) {
            val errMsg = e.message ?: "请求超时"
            LiveDirectorHint(
                sceneSeen = "AI 实时指导请求异常：$errMsg",
                liveTip = "已暂停云端看图，请确认网络稳定后点击右上角「AI 看一眼」重试",
                nextAction = "端侧评分仍实时工作中",
                matchedSlotTitle = null,
                engineLabel = "网络异常",
                updatedAtMs = System.currentTimeMillis(),
                isError = true
            ) to 0L
        }
    }

    suspend fun generateAiShotSlots(
        title: String,
        intent: String,
        config: VlmConfig
    ): List<Triple<String, ShotType, String>>? = withContext(Dispatchers.IO) {
        if (!config.hasValidKey) return@withContext null
        val prompt = """
            你是一位短视频现场导演。请根据用户的具体拍摄主题与个人表达意图，定制 5 个最贴合场景的拍摄镜头清单（按拍摄顺序排列）。
            项目标题：$title
            创作意图：$intent
            严格返回 JSON 数组（不要加 markdown 代码块），共 5 项，每项格式：
            [
              {"title": "6字内短标题", "shotType": "WIDE|TRANSITION|MEDIUM|CLOSE_UP|INTERACTION|TALKING", "guidance": "22字内具体拍摄指令"}
            ]
        """.trimIndent()

        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("temperature", 0.35)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject().put("role", "user").put("content", prompt)
                )
            )

        return@withContext runCatching {
            val (code, rawBody, _) = postChatCompletions(config, payload, readTimeoutMs = 18_000)
            if (code in 200..299 && rawBody.isNotBlank()) {
                parseAiShotSlotsResponse(extractAssistantContent(rawBody))
            } else null
        }.getOrNull()
    }

    fun parseLiveDirectorResponse(rawContent: String, modelLabel: String): LiveDirectorHint {
        val clean = stripCodeFences(rawContent)
        val obj = runCatching { extractFirstJsonObject(clean) }.getOrNull()
        if (obj != null) {
            return LiveDirectorHint(
                sceneSeen = obj.optString("sceneSeen", "").ifBlank { clean.take(36) },
                liveTip = obj.optString("liveTip", "保持稳定运镜 3 秒，留意前景与光线层次"),
                nextAction = obj.optString("nextAction", "拍完可补录一句真实感受场记"),
                matchedSlotTitle = obj.optString("matchedSlotTitle", "").trim().takeIf { it.isNotEmpty() },
                engineLabel = "AI 视觉导演 ($modelLabel)",
                updatedAtMs = System.currentTimeMillis(),
                isError = false
            )
        }
        return LiveDirectorHint(
            sceneSeen = "AI 实时分析",
            liveTip = clean.ifBlank { "画面稳定，可开始录制 3~5 秒素材" }.take(64),
            nextAction = "建议结合现场光线微调机位角度",
            matchedSlotTitle = null,
            engineLabel = "AI 视觉导演 ($modelLabel)",
            updatedAtMs = System.currentTimeMillis(),
            isError = false
        )
    }

    fun parseAiShotSlotsResponse(rawContent: String): List<Triple<String, ShotType, String>>? {
        val clean = stripCodeFences(rawContent)
        val arr = runCatching {
            val start = clean.indexOf('[')
            val end = clean.lastIndexOf(']')
            if (start >= 0 && end > start) JSONArray(clean.substring(start, end + 1)) else null
        }.getOrNull() ?: return null

        val out = mutableListOf<Triple<String, ShotType, String>>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val title = item.optString("title", "").trim()
            val guidance = item.optString("guidance", "").trim()
            val type = ShotType.fromNameSafe(item.optString("shotType", "MEDIUM"))
            if (title.isNotEmpty() && guidance.isNotEmpty()) {
                out.add(Triple(title.take(16), type, guidance.take(54)))
            }
        }
        return out.takeIf { it.size >= 3 }
    }

    fun extractAssistantContent(rawBody: String): String {
        val root = runCatching { JSONObject(rawBody) }.getOrNull() ?: return ""
        val msg = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message") ?: return ""
        val rawContent = msg.opt("content")
        return when (rawContent) {
            is String -> rawContent.trim()
            is JSONArray -> buildString {
                for (i in 0 until rawContent.length()) {
                    val part = rawContent.optJSONObject(i)
                    if (part?.optString("type") == "text") {
                        append(part.optString("text", ""))
                    }
                }
            }.trim()
            else -> msg.optString("content", "").trim()
        }
    }

    fun extractHttpError(code: Int, rawBody: String): String {
        val errMsg = runCatching {
            val root = JSONObject(rawBody)
            root.optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() }
                ?: root.optString("message", "")
        }.getOrNull().orEmpty()
        return if (errMsg.isNotBlank()) "HTTP $code: ${errMsg.take(48)}" else "HTTP $code"
    }

    fun stripCodeFences(raw: String): String {
        var s = raw.trim()
        if (s.startsWith("```json")) s = s.removePrefix("```json")
        else if (s.startsWith("```")) s = s.removePrefix("```")
        if (s.endsWith("```")) s = s.removeSuffix("```")
        return s.trim()
    }

    fun extractFirstJsonObject(clean: String): JSONObject? {
        val start = clean.indexOf('{')
        val end = clean.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return JSONObject(clean.substring(start, end + 1))
    }

    private fun postChatCompletions(
        config: VlmConfig,
        payload: JSONObject,
        readTimeoutMs: Int
    ): Triple<Int, String, Long> {
        val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
        val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        conn.outputStream.use { it.write(bodyBytes) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        return Triple(code, raw, bodyBytes.size.toLong())
    }
}
