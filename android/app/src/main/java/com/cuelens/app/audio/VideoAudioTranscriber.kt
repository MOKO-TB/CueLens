package com.cuelens.app.audio

import android.content.Context
import com.cuelens.app.cloud.LiveDirectorVlmClient
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.VlmConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.UUID
import kotlin.math.roundToLong

data class TranscribedBilingualCue(
    val startMs: Long,
    val endMs: Long,
    val textZh: String,
    val textEn: String
)

data class AudioAsrOutcome(
    val cues: List<TranscribedBilingualCue>,
    val engineLabel: String,
    val usedRealAudio: Boolean,
    val hasAudioTrack: Boolean,
    val sentBytes: Long,
    val errorDetail: String? = null
)

/**
 * 端云协同音频优先（Edge-First + Cloud ASR）多层真实语音听写与双语翻译器：
 * 0) Priority 0（端侧离线首选）：若本机已安装 Sherpa-ONNX INT8 语音模型，先 100% 离线逐句听写视频真实原话，
 *    再结合 2×3 关键帧拼图发给任意用户配置的云端 AI 修正同音字/标点并做高质量英文翻译（彻底摆脱中转代理限制）；
 * 1) Audio Tier 1：若尚未下载端侧模型，尝试 `/chat/completions` 随附 `input_audio` 听写原话；
 * 2) Audio Tier 2：自动回落 `/audio/transcriptions` (Whisper verbose_json) + 模型逐句双语翻译；
 * 3) Audio Tier 3：诚实回报失败原因并引导下载端侧 78MB 离线模型，绝不编造模板台词。
 */
object VideoAudioTranscriber {

    private const val MAX_INLINE_WAV_BYTES = 6 * 1024 * 1024

    fun transcribeAndTranslateClip(
        context: Context,
        clip: ClipEntity,
        config: VlmConfig,
        contactSheetBase64: String? = null
    ): AudioAsrOutcome {
        val rawEnd = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
        val safeStart = clip.trimStartMs.coerceIn(0L, (clip.durationMs - 500L).coerceAtLeast(0L))
        val safeEnd = rawEnd.coerceIn((safeStart + 500L).coerceAtMost(clip.durationMs), clip.durationMs)
        val trimmedDur = (safeEnd - safeStart).coerceAtLeast(500L)

        val wav = VideoAudioExtractor.extractClipAudioToWav(
            context = context,
            filePath = clip.filePath,
            trimStartMs = safeStart,
            trimEndMs = safeEnd,
            maxDurationMs = 120_000L
        ) ?: return AudioAsrOutcome(
            cues = emptyList(),
            engineLabel = "视频无音轨",
            usedRealAudio = false,
            hasAudioTrack = false,
            sentBytes = 0L,
            errorDetail = "该视频文件未检测到可解码音轨"
        )

        try {
            if (!wav.hasAudibleAudio) {
                return AudioAsrOutcome(
                    cues = emptyList(),
                    engineLabel = "视频音轨无明显人声",
                    usedRealAudio = false,
                    hasAudioTrack = true,
                    sentBytes = 0L,
                    errorDetail = "音频能量过低(近似静音，RMS=${wav.rmsLevel.toInt()})"
                )
            }

            // Priority 0: 端侧 Sherpa-ONNX 离线语音听写 + 任意云端模型看图语境双语精译
            val edgeRes = EdgeOfflineAsrEngine.transcribePcm16k(
                context = context,
                pcm16k = wav.mono16kSamples,
                clipStartOffsetMs = safeStart,
                clipDurationMs = trimmedDur
            )
            if (edgeRes != null && edgeRes.cues.isNotEmpty()) {
                var transBytes = 0L
                val finalCues = if (config.hasValidKey) {
                    val (polished, bytes) = translateSegmentsWithVisionContext(
                        rawCues = edgeRes.cues,
                        contactSheetBase64 = contactSheetBase64,
                        config = config
                    )
                    transBytes = bytes
                    polished
                } else {
                    edgeRes.cues
                }
                val label = if (config.hasValidKey) {
                    "${edgeRes.engineLabel} + ${config.model} 双语精译"
                } else {
                    "${edgeRes.engineLabel} (离线原话)"
                }
                return AudioAsrOutcome(
                    cues = finalCues,
                    engineLabel = label,
                    usedRealAudio = true,
                    hasAudioTrack = true,
                    sentBytes = transBytes
                )
            }

            if (!config.hasValidKey) {
                return AudioAsrOutcome(
                    cues = emptyList(),
                    engineLabel = "尚未安装端侧语音模型",
                    usedRealAudio = false,
                    hasAudioTrack = true,
                    sentBytes = 0L,
                    errorDetail = "未配置云端 Key 且尚未在设置中下载端侧离线语音模型"
                )
            }

            val wavBytes = wav.wavFile.readBytes()
            var totalSentBytes = 0L
            var tier1Err = ""

            // Audio Tier 1: /chat/completions + input_audio (WAV Base64)
            if (wavBytes.size <= MAX_INLINE_WAV_BYTES) {
                val (cues1, bytes1, err1) = requestMultimodalInputAudio(
                    wavBytes = wavBytes,
                    clipStartOffsetMs = safeStart,
                    clipDurationMs = trimmedDur,
                    config = config
                )
                totalSentBytes += bytes1
                if (cues1.isNotEmpty()) {
                    return AudioAsrOutcome(
                        cues = cues1,
                        engineLabel = "AI 听音逐句转录 (${config.model})",
                        usedRealAudio = true,
                        hasAudioTrack = true,
                        sentBytes = totalSentBytes
                    )
                }
                tier1Err = err1 ?: "未解析到有效时间轴字幕"
            } else {
                tier1Err = "WAV 音频超过 6MB 内联上限"
            }

            // Audio Tier 2: /audio/transcriptions (Whisper verbose_json) + LLM 逐句双语翻译
            val (whisperCues, whisperBytes, whisperErr) = requestWhisperVerbose(
                wavBytes = wavBytes,
                clipStartOffsetMs = safeStart,
                clipDurationMs = trimmedDur,
                config = config
            )
            totalSentBytes += whisperBytes
            if (whisperCues.isNotEmpty()) {
                val (bilingualCues, transBytes) = translateSegmentsBilingual(whisperCues, config)
                totalSentBytes += transBytes
                return AudioAsrOutcome(
                    cues = bilingualCues,
                    engineLabel = "Whisper 语音识别 + ${config.model} 双语对齐",
                    usedRealAudio = true,
                    hasAudioTrack = true,
                    sentBytes = totalSentBytes
                )
            }

            // Audio Tier 3: 诚实返回真实失败诊断并引导下载端侧离线 ASR 模型
            val edgeHint = if (EdgeAsrModelManager.getInstalledModel(context) == null) {
                "可在设置中一键下载 78MB 端侧离线语音模型，即可直接本地听写原话"
            } else null

            val combinedErr = listOfNotNull(
                tier1Err.takeIf { it.isNotBlank() }?.let { "input_audio: $it" },
                whisperErr?.takeIf { it.isNotBlank() }?.let { "whisper: $it" },
                edgeHint
            ).joinToString("; ")
                .ifBlank { "云端接口未支持音频听写" }

            return AudioAsrOutcome(
                cues = emptyList(),
                engineLabel = "音频听写失败",
                usedRealAudio = false,
                hasAudioTrack = true,
                sentBytes = totalSentBytes,
                errorDetail = combinedErr
            )
        } finally {
            runCatching { wav.wavFile.delete() }
        }
    }

    private fun requestMultimodalInputAudio(
        wavBytes: ByteArray,
        clipStartOffsetMs: Long,
        clipDurationMs: Long,
        config: VlmConfig
    ): Triple<List<TranscribedBilingualCue>, Long, String?> {
        val b64Wav = Base64.getEncoder().encodeToString(wavBytes)
        val prompt = """
            请严格仔细地听取附带的真实视频音频（有效时长 ${clipDurationMs}ms），逐句听写视频里人物实际说出的每一句话，并给出自然准确的中英双语对照字幕。
            严格要求：
            1. 必须完全忠实于你真实听到的音频原话，严禁臆测、编造剧情，也严禁套用任何项目名称或模板套话。
            2. 按说话自然停顿切分为多条时间轴字幕（通常每 2~5 秒一句，覆盖从头到尾的完整说话内容）。
            3. 如果原声说中文：`zh` 填逐字听写修正标点后的原话中文，`en` 填准确自然的英文翻译；如果原声说英文：`en` 填原话英文，`zh` 填对应准确中文翻译。
            4. 如果音频中确实没有人说话或只有环境噪音，返回 {"language":"none","cues":[]}。
            5. 只输出严格 JSON，不要包含 ```json 代码块或额外解释文字：
            {"language":"zh","cues":[{"startMs":0,"endMs":3200,"zh":"听写出的第一句原话","en":"Accurate English translation of sentence 1"}]}
        """.trimIndent()

        val userContent = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(
                JSONObject()
                    .put("type", "input_audio")
                    .put(
                        "input_audio",
                        JSONObject()
                            .put("data", b64Wav)
                            .put("format", "wav")
                    )
            )

        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("temperature", 0.1)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject().put("role", "user").put("content", userContent)
                )
            )

        val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
        val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        return try {
            conn.outputStream.use { it.write(bodyBytes) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299 || raw.isBlank()) {
                Triple(emptyList(), bodyBytes.size.toLong(), LiveDirectorVlmClient.extractHttpError(code, raw))
            } else {
                val content = LiveDirectorVlmClient.extractAssistantContent(raw)
                val cues = parseTimedCuesJson(content, clipStartOffsetMs, clipDurationMs)
                if (cues.isEmpty()) {
                    Triple(emptyList(), bodyBytes.size.toLong(), "模型未输出有效说话句（${content.take(40)}）")
                } else {
                    Triple(cues, bodyBytes.size.toLong(), null)
                }
            }
        } catch (e: Exception) {
            Triple(emptyList(), bodyBytes.size.toLong(), e.message ?: "请求异常")
        } finally {
            conn.disconnect()
        }
    }

    private fun requestWhisperVerbose(
        wavBytes: ByteArray,
        clipStartOffsetMs: Long,
        clipDurationMs: Long,
        config: VlmConfig
    ): Triple<List<TranscribedBilingualCue>, Long, String?> {
        val boundary = "CueLensBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val baos = ByteArrayOutputStream()
        fun appendPart(name: String, value: String) {
            baos.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            baos.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(Charsets.UTF_8))
            baos.write("$value\r\n".toByteArray(Charsets.UTF_8))
        }
        appendPart("model", "whisper-1")
        appendPart("response_format", "verbose_json")
        appendPart("timestamp_granularities[]", "segment")

        baos.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
        baos.write(
            "Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n"
                .toByteArray(Charsets.UTF_8)
        )
        baos.write("Content-Type: audio/wav\r\n\r\n".toByteArray(Charsets.UTF_8))
        baos.write(wavBytes)
        baos.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        val bodyBytes = baos.toByteArray()

        val endpoint = config.baseUrl.trimEnd('/') + "/audio/transcriptions"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        return try {
            conn.outputStream.use { it.write(bodyBytes) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299 || raw.isBlank()) {
                Triple(emptyList(), bodyBytes.size.toLong(), LiveDirectorVlmClient.extractHttpError(code, raw))
            } else {
                val cues = parseWhisperVerboseJson(raw, clipStartOffsetMs, clipDurationMs)
                if (cues.isEmpty()) {
                    Triple(emptyList(), bodyBytes.size.toLong(), "Whisper 返回文本为空")
                } else {
                    Triple(cues, bodyBytes.size.toLong(), null)
                }
            }
        } catch (e: Exception) {
            Triple(emptyList(), bodyBytes.size.toLong(), e.message ?: "Whisper 请求异常")
        } finally {
            conn.disconnect()
        }
    }

    private fun translateSegmentsWithVisionContext(
        rawCues: List<TranscribedBilingualCue>,
        contactSheetBase64: String?,
        config: VlmConfig
    ): Pair<List<TranscribedBilingualCue>, Long> {
        if (contactSheetBase64.isNullOrBlank()) {
            return translateSegmentsBilingual(rawCues, config)
        }
        val listText = buildString {
            rawCues.forEachIndexed { idx, c ->
                appendLine("$idx: ${c.textZh}")
            }
        }
        val prompt = """
            下方是端侧离线语音识别从视频真实原声逐句转写出的对白，同时附带了视频画面 2×3 关键帧拼图。
            请结合画面语境，仅做同音错别字微调、标点补全，并为每句生成准确自然的英文双语翻译（若原句本为英文，则 `zh` 填中文翻译、`en` 填修正标点后的原句）。
            严禁臆测改写说话原意！只返回严格 JSON（不要代码块）：
            {"cues":[{"index":0,"zh":"中文句","en":"English translation"}]}

            端侧语音识别原话列表：
            $listText
        """.trimIndent()

        val userContent = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$contactSheetBase64"))
            )

        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("temperature", 0.1)
            .put(
                "messages",
                JSONArray().put(JSONObject().put("role", "user").put("content", userContent))
            )

        val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
        val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 40_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        return try {
            conn.outputStream.use { it.write(bodyBytes) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code in 200..299 && raw.isNotBlank()) {
                val content = LiveDirectorVlmClient.extractAssistantContent(raw)
                val merged = applyBilingualTranslationJson(content, rawCues)
                if (merged.any { it.textEn.isNotBlank() }) {
                    return merged to bodyBytes.size.toLong()
                }
            }
            val (fallbackCues, textBytes) = translateSegmentsBilingual(rawCues, config)
            fallbackCues to (bodyBytes.size.toLong() + textBytes)
        } catch (_: Exception) {
            val (fallbackCues, textBytes) = translateSegmentsBilingual(rawCues, config)
            fallbackCues to (bodyBytes.size.toLong() + textBytes)
        } finally {
            conn.disconnect()
        }
    }

    private fun translateSegmentsBilingual(
        rawCues: List<TranscribedBilingualCue>,
        config: VlmConfig
    ): Pair<List<TranscribedBilingualCue>, Long> {
        val listText = buildString {
            rawCues.forEachIndexed { idx, c ->
                appendLine("$idx: ${c.textZh}")
            }
        }
        val prompt = """
            以下是语音识别逐句转写出的视频原话。请严格基于原意校对标点并补全准确的英文翻译（若原句本身是英文，则 `zh` 填中文翻译、`en` 填原句）。
            严禁增删或改写原话意思。仅返回严格 JSON（不要代码块）：
            {"cues":[{"index":0,"zh":"中文句","en":"English translation"}]}

            原话列表：
            $listText
        """.trimIndent()

        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("temperature", 0.1)
            .put(
                "messages",
                JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
            )

        val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
        val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 40_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        return try {
            conn.outputStream.use { it.write(bodyBytes) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299 || raw.isBlank()) {
                rawCues to bodyBytes.size.toLong()
            } else {
                val content = LiveDirectorVlmClient.extractAssistantContent(raw)
                applyBilingualTranslationJson(content, rawCues) to bodyBytes.size.toLong()
            }
        } catch (_: Exception) {
            rawCues to bodyBytes.size.toLong()
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 纯 Kotlin 解析模型返回的多句时间轴双语字幕 JSON（支持 ms 与 sec 字段，可直接用于 JVM 单测）。
     */
    fun parseTimedCuesJson(
        rawContent: String,
        clipStartOffsetMs: Long,
        clipDurationMs: Long
    ): List<TranscribedBilingualCue> {
        val clean = LiveDirectorVlmClient.stripCodeFences(rawContent)
        if (clean.isBlank()) return emptyList()

        val cuesArr = runCatching {
            val obj = LiveDirectorVlmClient.extractFirstJsonObject(clean)
            when {
                obj?.has("cues") == true -> obj.optJSONArray("cues")
                obj?.has("subtitles") == true -> obj.optJSONArray("subtitles")
                else -> {
                    val s = clean.indexOf('[')
                    val e = clean.lastIndexOf(']')
                    if (s >= 0 && e > s) JSONArray(clean.substring(s, e + 1)) else null
                }
            }
        }.getOrNull() ?: return emptyList()

        val safeDur = clipDurationMs.coerceAtLeast(500L)
        val parsed = mutableListOf<TranscribedBilingualCue>()
        val rawItems = (0 until cuesArr.length()).mapNotNull { cuesArr.optJSONObject(it) }
        if (rawItems.isEmpty()) return emptyList()

        for ((idx, item) in rawItems.withIndex()) {
            val zh = item.optString("zh", item.optString("textZh", item.optString("text", ""))).trim()
            val en = item.optString("en", item.optString("textEn", "")).trim()
            if (zh.isEmpty() && en.isEmpty()) continue

            val fallbackStart = (idx.toLong() * safeDur) / rawItems.size
            val fallbackEnd = (((idx + 1).toLong() * safeDur) / rawItems.size).coerceAtLeast(fallbackStart + 300L)

            val rawStartVal = when {
                item.has("startMs") -> item.optDouble("startMs", fallbackStart.toDouble())
                item.has("startSec") -> item.optDouble("startSec", fallbackStart / 1000.0) * 1000.0
                item.has("start") -> {
                    val v = item.optDouble("start", 0.0)
                    val endPeek = item.optDouble("end", v + 2.0)
                    if (endPeek <= 300.0 && safeDur >= 3_000L) v * 1000.0 else v
                }
                else -> fallbackStart.toDouble()
            }

            val rawEndVal = when {
                item.has("endMs") -> item.optDouble("endMs", fallbackEnd.toDouble())
                item.has("endSec") -> item.optDouble("endSec", fallbackEnd / 1000.0) * 1000.0
                item.has("end") -> {
                    val v = item.optDouble("end", fallbackEnd.toDouble())
                    if (v <= 300.0 && safeDur >= 3_000L) v * 1000.0 else v
                }
                else -> fallbackEnd.toDouble()
            }

            val sLocal = rawStartVal.roundToLong().coerceIn(0L, (safeDur - 300L).coerceAtLeast(0L))
            val eLocal = rawEndVal.roundToLong().coerceIn((sLocal + 300L).coerceAtMost(safeDur), safeDur)

            parsed.add(
                TranscribedBilingualCue(
                    startMs = clipStartOffsetMs + sLocal,
                    endMs = clipStartOffsetMs + eLocal,
                    textZh = zh,
                    textEn = en
                )
            )
        }
        return parsed.sortedBy { it.startMs }
    }

    /**
     * 纯 Kotlin 解析 Whisper `verbose_json` 响应（支持 segments 或按标点切分 text）。
     */
    fun parseWhisperVerboseJson(
        rawJson: String,
        clipStartOffsetMs: Long,
        clipDurationMs: Long
    ): List<TranscribedBilingualCue> {
        val obj = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return emptyList()
        val safeDur = clipDurationMs.coerceAtLeast(500L)
        val out = mutableListOf<TranscribedBilingualCue>()

        val segments = obj.optJSONArray("segments")
        if (segments != null && segments.length() > 0) {
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONObject(i) ?: continue
                val txt = seg.optString("text", "").trim()
                if (txt.isEmpty()) continue
                val sLocal = (seg.optDouble("start", 0.0) * 1000.0).roundToLong()
                    .coerceIn(0L, (safeDur - 300L).coerceAtLeast(0L))
                val eLocal = (seg.optDouble("end", safeDur / 1000.0) * 1000.0).roundToLong()
                    .coerceIn((sLocal + 300L).coerceAtMost(safeDur), safeDur)
                out.add(
                    TranscribedBilingualCue(
                        startMs = clipStartOffsetMs + sLocal,
                        endMs = clipStartOffsetMs + eLocal,
                        textZh = txt,
                        textEn = ""
                    )
                )
            }
        }

        if (out.isEmpty()) {
            val fullText = obj.optString("text", "").trim()
            if (fullText.isNotEmpty()) {
                val sentences = fullText.split(Regex("""[。！？!?\.]+"""))
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                if (sentences.isNotEmpty()) {
                    val totalChars = sentences.sumOf { it.length }.coerceAtLeast(1)
                    var cursor = 0L
                    sentences.forEachIndexed { idx, sentence ->
                        val slice = if (idx == sentences.lastIndex) {
                            safeDur - cursor
                        } else {
                            ((sentence.length.toDouble() / totalChars) * safeDur).roundToLong()
                                .coerceAtLeast(300L)
                        }
                        val end = (cursor + slice).coerceIn((cursor + 300L).coerceAtMost(safeDur), safeDur)
                        out.add(
                            TranscribedBilingualCue(
                                startMs = clipStartOffsetMs + cursor,
                                endMs = clipStartOffsetMs + end,
                                textZh = sentence,
                                textEn = ""
                            )
                        )
                        cursor = end.coerceAtMost(safeDur)
                    }
                }
            }
        }
        return out.sortedBy { it.startMs }
    }

    /**
     * 纯 Kotlin 合并逐句双语翻译结果（可直接用于 JVM 单测）。
     */
    fun applyBilingualTranslationJson(
        rawContent: String,
        rawCues: List<TranscribedBilingualCue>
    ): List<TranscribedBilingualCue> {
        val clean = LiveDirectorVlmClient.stripCodeFences(rawContent)
        val obj = runCatching { LiveDirectorVlmClient.extractFirstJsonObject(clean) }.getOrNull()
            ?: return rawCues
        val arr = obj.optJSONArray("cues") ?: return rawCues
        val map = mutableMapOf<Int, Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val idx = item.optInt("index", i)
            val zh = item.optString("zh", "").trim()
            val en = item.optString("en", "").trim()
            if (zh.isNotEmpty() || en.isNotEmpty()) {
                map[idx] = zh to en
            }
        }
        return rawCues.mapIndexed { idx, cue ->
            val translated = map[idx]
            if (translated != null) {
                cue.copy(
                    textZh = translated.first.ifBlank { cue.textZh },
                    textEn = translated.second.ifBlank { cue.textEn }
                )
            } else {
                cue
            }
        }
    }
}
