package com.cuelens.app.audio

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 语音场记：优先系统 SpeechRecognizer；不可用、无结果或识别失败时自动回退内置
 * Paraformer 端侧离线 ASR。录音仅在内存中，不联网、不新增模型依赖。
 */
class VoiceCueManager(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val edgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val recorder = ShortVoiceRecorder()

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var lastSpokenAtMs = 0L
    private var lastSpokenText = ""

    private var recognizer: SpeechRecognizer? = null
    private var systemResultTimeout: Runnable? = null
    @Volatile private var sessionId = 0
    @Volatile private var systemFailed = false
    @Volatile private var fallbackInProgress = false

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
                ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
                tts?.setSpeechRate(1.05f)
            }
        }
    }

    /** 至少间隔 8 秒播报一次，避免频繁打扰。 */
    fun speakHintThrottled(message: String, enabled: Boolean) {
        if (!enabled || !ttsReady || message.isBlank()) return
        val now = System.currentTimeMillis()
        if (message == lastSpokenText && now - lastSpokenAtMs < 20_000L) return
        if (now - lastSpokenAtMs < 8_000L) return
        lastSpokenAtMs = now
        lastSpokenText = message
        val compact = if (message.length > 36) message.take(36) else message
        tts?.speak(compact, TextToSpeech.QUEUE_FLUSH, null, "cue_hint_$now")
    }

    fun isEdgeAsrReady(): Boolean = EdgeAsrModelManager.isModelAvailableFast(
        appContext,
        EdgeAsrModelPreset.PARAFORMER_ZH_SMALL
    )

    /**
     * onEngine 回传“系统识别 / 端侧离线”，UI 必须显示以便用户判断准确性。
     * 系统识别任何错误都尝试一次端侧回退；手动编辑始终可用。
     */
    fun startListening(
        onPartial: (String) -> Unit = {},
        onResult: (String, String) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {},
        onEngine: (String) -> Unit = {}
    ) {
        val currentSession = ++sessionId
        recorder.stop()
        fallbackInProgress = false
        systemFailed = false
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.post {
            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                startEdgeFallback(currentSession, onResult, onError, onEngine)
                return@post
            }
            try {
                recognizer?.destroy()
                val sr = SpeechRecognizer.createSpeechRecognizer(appContext)
                recognizer = sr
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        if (systemFailed || fallbackInProgress) return
                        // 系统识别通常先回调 onEndOfSpeech，再回调 onResults；给最终结果留出时间，
                        // 只有超时才回退，避免把正常系统识别误判为失败。
                        systemResultTimeout?.let { mainHandler.removeCallbacks(it) }
                        val timeout = Runnable {
                            if (sessionId == currentSession && !systemFailed && !fallbackInProgress) {
                                systemFailed = true
                                runCatching { recognizer?.cancel() }
                                startEdgeFallback(currentSession, onResult, onError, onEngine)
                            }
                        }
                        systemResultTimeout = timeout
                        mainHandler.postDelayed(timeout, 1_500L)
                    }
                    override fun onError(error: Int) {
                        if (sessionId != currentSession) return
                        systemResultTimeout?.let { mainHandler.removeCallbacks(it) }
                        systemFailed = true
                        runCatching { sr.cancel() }
                        val decision = VoiceRecognitionPolicy.decide(systemAvailable = true, systemError = error)
                        if (decision.useEdgeOffline) {
                            startEdgeFallback(currentSession, onResult, onError, onEngine)
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        if (sessionId != currentSession) return
                        systemResultTimeout?.let { mainHandler.removeCallbacks(it) }
                        if (fallbackInProgress || systemFailed) return
                        val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        val decision = VoiceRecognitionPolicy.decide(systemAvailable = true, systemText = best)
                        if (!decision.useEdgeOffline) {
                            onResult(best, decision.engine.displayName)
                        } else {
                            systemFailed = true
                            startEdgeFallback(currentSession, onResult, onError, onEngine)
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        if (sessionId != currentSession) return
                        val best = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        if (best.isNotEmpty() && !fallbackInProgress && !systemFailed) onPartial(best)
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                onEngine(VoiceRecognitionEngine.SYSTEM.displayName)
                sr.startListening(intent)
            } catch (e: Exception) {
                systemFailed = true
                startEdgeFallback(currentSession, onResult, onError, onEngine)
            }
        }
    }

    private fun startEdgeFallback(
        session: Int,
        onResult: (String, String) -> Unit,
        onError: (String) -> Unit,
        onEngine: (String) -> Unit
    ) {
        if (session != sessionId || fallbackInProgress) return
        fallbackInProgress = true
        val edgeAutoStop = Runnable {
            if (session == sessionId && fallbackInProgress) recorder.stop()
        }
        mainHandler.post {
            if (session != sessionId) return@post
            runCatching { recognizer?.cancel() }
            onEngine(VoiceRecognitionEngine.EDGE_OFFLINE.displayName)
            mainHandler.postDelayed(edgeAutoStop, 12_000L)
            if (!isEdgeAsrReady()) {
                fallbackInProgress = false
                onError("系统识别不可用，内置端侧离线模型也未就绪，请手动输入场记")
                return@post
            }
            edgeScope.launch {
                withContext(Dispatchers.IO) {
                    recorder.start(
                        maxDurationMs = 12_000L,
                        onPcm = { pcm ->
                            edgeScope.launch {
                                mainHandler.removeCallbacks(edgeAutoStop)
                                val result = EdgeOfflineAsrEngine.transcribePcm16k(
                                    context = appContext,
                                    pcm16k = pcm,
                                    clipStartOffsetMs = 0L,
                                    clipDurationMs = ((pcm.size * 1000L) / VideoAudioExtractor.TARGET_SAMPLE_RATE)
                                )
                                withContext(Dispatchers.Main) {
                                    if (session != sessionId) return@withContext
                                    fallbackInProgress = false
                                    val text = result?.cues?.joinToString("") { it.textZh }?.trim().orEmpty()
                                    if (text.isNotEmpty()) {
                                        onEngine(VoiceRecognitionEngine.EDGE_OFFLINE.displayName)
                                        onResult(text, VoiceRecognitionEngine.EDGE_OFFLINE.displayName)
                                    } else {
                                        onError("端侧离线未识别出清晰内容，请靠近麦克风重试或手动输入")
                                    }
                                }
                            }
                        },
                        onError = { message ->
                            edgeScope.launch {
                                withContext(Dispatchers.Main) {
                                    if (session != sessionId) return@withContext
                                    mainHandler.removeCallbacks(edgeAutoStop)
                                    fallbackInProgress = false
                                    onError(message)
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    fun stopListening() {
        ++sessionId
        fallbackInProgress = false
        recorder.stop()
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.post { runCatching { recognizer?.cancel() } }
    }

    fun release() {
        stopListening()
        recorder.release()
        edgeScope.cancel()
        mainHandler.post {
            runCatching { recognizer?.destroy() }
            recognizer = null
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            tts = null
        }
        EdgeOfflineAsrEngine.releaseRecognizer()
    }
}
