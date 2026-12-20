package com.cuelens.app.audio

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ClipTranscript
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.model.WordToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToLong

/**
 * 词级时间戳与口癖删词引擎：
 * - 有 OpenAI 兼容 Key 且支持 Whisper 时优先调用 `/audio/transcriptions` (`word` 级时间戳)
 * - 无 Key 或离线环境自动结合 `AudioSpeechAnalyzer` 的说话窗进行端侧分词与口癖标注
 */
object WordTranscriptEngine {

    private val FILLERS_LONG = listOf("就是说", "那个", "就是", "然后", "其实", "的话", "嗯嗯", "呃呃")
    private val FILLER_SET = setOf(
        "呃", "嗯", "啊", "哦", "哎", "那个", "就是", "然后", "其实", "就是说", "嗯嗯", "呃呃",
        "um", "uh", "er", "like", "actually", "literally"
    )

    suspend fun transcribeClip(clip: ClipEntity, config: VlmConfig): ClipTranscript = withContext(Dispatchers.IO) {
        if (config.hasValidKey) {
            val file = File(clip.filePath)
            if (file.exists() && file.length() in 1L..(18L * 1024L * 1024L)) {
                val cloudTokens = runCatching { requestWhisperWords(file, config) }.getOrNull()
                if (!cloudTokens.isNullOrEmpty()) {
                    return@withContext ClipTranscript(
                        clipId = clip.id,
                        tokens = markFillersAndStutters(cloudTokens),
                        engineLabel = "Cloud Whisper Word-Level"
                    )
                }
            }
        }

        val speech = AudioSpeechAnalyzer.analyzeClip(clip)
        val rawText = clip.subtitleDraft.ifBlank { clip.voiceNote }.ifBlank {
            when (ShotType.fromNameSafe(clip.shotType)) {
                ShotType.WIDE -> "初到现场交代环境氛围"
                ShotType.CLOSE_UP -> "镜头拉近拍细节质感"
                ShotType.TRANSITION -> "画面流畅切换衔接下文"
                else -> "记录现场真实体验感受"
            }
        }
        val tokens = tokenizeAndMarkFillers(
            text = rawText,
            speechStartMs = speech.speechStartMs,
            speechEndMs = speech.speechEndMs
        )
        ClipTranscript(
            clipId = clip.id,
            tokens = tokens,
            engineLabel = "EdgeRMS + 中文口癖分词 (${speech.analyzedByEngine})"
        )
    }

    fun tokenizeAndMarkFillers(
        text: String,
        speechStartMs: Long,
        speechEndMs: Long
    ): List<WordToken> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()

        val rawWords = segmentMixedText(clean)
        if (rawWords.isEmpty()) return emptyList()

        val safeStart = speechStartMs.coerceAtLeast(0L)
        val safeEnd = speechEndMs.coerceAtLeast(safeStart + 500L)
        val span = safeEnd - safeStart
        val totalChars = rawWords.sumOf { it.length.coerceAtLeast(1) }.coerceAtLeast(1)

        var cursorMs = safeStart
        val tokens = rawWords.mapIndexed { idx, word ->
            val wordDur = if (idx == rawWords.lastIndex) {
                (safeEnd - cursorMs).coerceAtLeast(120L)
            } else {
                ((span.toDouble() * word.length.coerceAtLeast(1)) / totalChars).roundToLong().coerceAtLeast(120L)
            }
            val tokenEnd = (cursorMs + wordDur).coerceAtMost(safeEnd)
            val tok = WordToken(
                index = idx,
                text = word,
                startMs = cursorMs,
                endMs = tokenEnd
            )
            cursorMs = tokenEnd
            tok
        }
        return markFillersAndStutters(tokens)
    }

    fun markFillersAndStutters(tokens: List<WordToken>): List<WordToken> {
        return tokens.mapIndexed { idx, tok ->
            val lower = tok.text.trim().lowercase()
            val isFiller = lower in FILLER_SET
            val prevLower = tokens.getOrNull(idx - 1)?.text?.trim()?.lowercase()
            val isStutter = !prevLower.isNullOrEmpty() && prevLower == lower
            tok.copy(isFiller = isFiller, isStutter = isStutter)
        }
    }

    /**
     * 根据用户勾选删除后的词列表，生成干净字幕文案并计算收紧后的 `(trimStartMs, trimEndMs)`。
     */
    fun applyTokenDeletions(
        tokens: List<WordToken>,
        clipDurationMs: Long
    ): Pair<String, Pair<Long, Long>?> {
        val kept = tokens.filter { !it.deleted }
        if (kept.isEmpty()) return "" to null

        val sb = StringBuilder()
        kept.forEachIndexed { idx, tok ->
            if (idx > 0 && needsSpace(kept[idx - 1].text, tok.text)) {
                sb.append(' ')
            }
            sb.append(tok.text)
        }

        val edgeDeleted = tokens.firstOrNull()?.deleted == true || tokens.lastOrNull()?.deleted == true
        val trimRange = if (edgeDeleted) {
            val safeMax = clipDurationMs.coerceAtLeast(1000L)
            val newStart = kept.first().startMs.coerceIn(0L, (safeMax - 500L).coerceAtLeast(0L))
            val newEnd = kept.last().endMs.coerceIn((newStart + 500L).coerceAtMost(safeMax), safeMax)
            newStart to newEnd
        } else {
            null
        }
        return sb.toString() to trimRange
    }

    private fun needsSpace(prev: String, next: String): Boolean {
        val pLast = prev.lastOrNull() ?: return false
        val nFirst = next.firstOrNull() ?: return false
        return pLast.isLetterOrDigit() && pLast.code < 128 && nFirst.isLetterOrDigit() && nFirst.code < 128
    }

    private fun segmentMixedText(text: String): List<String> {
        val result = mutableListOf<String>()
        val roughChunks = text.split(Regex("[\\s，,。！？!?;；、·]+")).filter { it.isNotBlank() }

        roughChunks.forEach { chunk ->
            if (chunk.all { it.code < 128 }) {
                result.add(chunk)
            } else {
                var i = 0
                while (i < chunk.length) {
                    val matchedFiller = FILLERS_LONG.firstOrNull { f ->
                        chunk.startsWith(f, startIndex = i)
                    }
                    if (matchedFiller != null) {
                        result.add(matchedFiller)
                        i += matchedFiller.length
                        continue
                    }
                    val ch = chunk[i].toString()
                    if (ch in FILLER_SET) {
                        result.add(ch)
                        i++
                        continue
                    }
                    // 对连续实词取 2~3 字语义短词块，兼顾口播删词粒度与可读性
                    val nextSpecial = (i + 1 until minOf(i + 4, chunk.length)).firstOrNull { pos ->
                        FILLERS_LONG.any { chunk.startsWith(it, pos) } || chunk[pos].toString() in FILLER_SET
                    }
                    val end = nextSpecial ?: minOf(i + 3, chunk.length)
                    result.add(chunk.substring(i, end))
                    i = end
                }
            }
        }
        return result
    }

    private fun requestWhisperWords(file: File, config: VlmConfig): List<WordToken>? {
        val endpoint = config.baseUrl.trimEnd('/') + "/audio/transcriptions"
        val boundary = "----CueLensBoundary${System.currentTimeMillis()}"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 25_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        DataOutputStream(conn.outputStream).use { out ->
            fun writeField(name: String, value: String) {
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                out.write(value.toByteArray(Charsets.UTF_8))
                out.writeBytes("\r\n")
            }
            writeField("model", "whisper-1")
            writeField("response_format", "verbose_json")
            writeField("timestamp_granularities[]", "word")

            out.writeBytes("--$boundary\r\n")
            out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\n")
            out.writeBytes("Content-Type: video/mp4\r\n\r\n")
            val buf = ByteArray(16 * 1024)
            FileInputStream(file).use { fis ->
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
            out.writeBytes("\r\n--$boundary--\r\n")
            out.flush()
        }

        val code = conn.responseCode
        if (code !in 200..299) return null
        val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val json = JSONObject(raw)
        val wordsArr = json.optJSONArray("words") ?: return null
        return buildList {
            for (i in 0 until wordsArr.length()) {
                val w = wordsArr.getJSONObject(i)
                val word = w.optString("word", "").trim()
                if (word.isEmpty()) continue
                val sMs = (w.optDouble("start", 0.0) * 1000.0).roundToLong().coerceAtLeast(0L)
                val eMs = (w.optDouble("end", (sMs + 250) / 1000.0) * 1000.0).roundToLong().coerceAtLeast(sMs + 80L)
                add(WordToken(index = size, text = word, startMs = sMs, endMs = eMs))
            }
        }
    }
}
