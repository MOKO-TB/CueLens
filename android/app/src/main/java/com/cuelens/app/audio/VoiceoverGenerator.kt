package com.cuelens.app.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.cuelens.app.model.VlmConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume

/**
 * 端云协同 AI 配音生成器：
 * - 若用户配置了兼容 `/audio/speech` 的云端 Key（优先 OpenAI 格式接口），可尝试云端生成 WAV；
 * - 未配置或云端不支持时，无感降级使用手机本地 Android TextToSpeech 离线合成配音 WAV。
 */
object VoiceoverGenerator {

    suspend fun generateVoiceoverWav(
        context: Context,
        clipId: Long,
        text: String,
        config: VlmConfig
    ): Pair<String?, String> = withContext(Dispatchers.IO) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext null to "配音文本为空"

        val dir = File(context.filesDir, "voiceover").apply { if (!exists()) mkdirs() }
        val outFile = File(dir, "vo_${clipId}_${System.currentTimeMillis()}.wav")

        if (config.hasValidKey) {
            val cloudOk = runCatching { requestCloudTtsWav(clean, config, outFile) }.getOrDefault(false)
            if (cloudOk && outFile.exists() && outFile.length() > 1000L) {
                return@withContext outFile.absolutePath to "云端 AI 配音"
            }
            if (outFile.exists()) outFile.delete()
        }

        val localOk = withTimeoutOrNull(12_000L) {
            synthesizeWithLocalTts(context.applicationContext, clean, outFile)
        } ?: false

        if (localOk && outFile.exists() && outFile.length() > 44L) {
            outFile.absolutePath to "本机离线 TTS 配音"
        } else {
            if (outFile.exists()) outFile.delete()
            null to "当前设备未启用中文离线语音引擎，已保留文字配音标注"
        }
    }

    private fun requestCloudTtsWav(text: String, config: VlmConfig, outFile: File): Boolean {
        val endpoint = config.baseUrl.trimEnd('/') + "/audio/speech"
        val payload = JSONObject()
            .put("model", "tts-1")
            .put("input", text)
            .put("voice", "alloy")
            .put("response_format", "wav")

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

        if (conn.responseCode !in 200..299) return false
        conn.inputStream.use { input ->
            FileOutputStream(outFile).use { output -> input.copyTo(output) }
        }
        return true
    }

    private suspend fun synthesizeWithLocalTts(
        appContext: Context,
        text: String,
        outFile: File
    ): Boolean = suspendCancellableCoroutine { cont ->
        var tts: TextToSpeech? = null
        val utteranceId = "vo_${System.currentTimeMillis()}"

        tts = TextToSpeech(appContext) { status ->
            if (status != TextToSpeech.SUCCESS) {
                runCatching { tts?.shutdown() }
                if (cont.isActive) cont.resume(false)
                return@TextToSpeech
            }
            val langRes = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
            if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                runCatching { tts?.shutdown() }
                if (cont.isActive) cont.resume(false)
                return@TextToSpeech
            }
            tts?.setSpeechRate(1.06f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(uid: String?) {}
                override fun onDone(uid: String?) {
                    runCatching { tts?.shutdown() }
                    if (cont.isActive) cont.resume(true)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(uid: String?) {
                    runCatching { tts?.shutdown() }
                    if (cont.isActive) cont.resume(false)
                }
            })

            val params = Bundle()
            val code = tts?.synthesizeToFile(text, params, outFile, utteranceId)
            if (code != TextToSpeech.SUCCESS) {
                runCatching { tts?.shutdown() }
                if (cont.isActive) cont.resume(false)
            }
        }

        cont.invokeOnCancellation {
            runCatching { tts?.shutdown() }
        }
    }
}
