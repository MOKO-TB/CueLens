package com.cuelens.app.director

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.KeyEvent
import java.util.Locale

/**
 * 蓝牙耳机路由检测、私密导航声道 TTS 耳语播报及 MediaSession 盲操桥接器。
 * 离开取景页或组件销毁时必须调用 release()，避免占用媒体按键或泄露句柄。
 */
class EarbudHardwareController(
    context: Context,
    private val onRouteChanged: (AudioOutputRoute) -> Unit,
    private val onBlindKeyAction: (Int) -> Unit,
    private val onTtsReadyChanged: (Boolean) -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    private var mediaSession: MediaSession? = null
    private var lastSpokenAtMs = 0L
    private var lastSpokenText = ""
    private var deviceCallbackRegistered = false

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            onRouteChanged(detectOutputRoute())
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            onRouteChanged(detectOutputRoute())
        }
    }

    init {
        if (audioManager != null) {
            runCatching {
                audioManager?.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
                deviceCallbackRegistered = true
            }
        }
        onRouteChanged(detectOutputRoute())
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
                val ok = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
                tts?.setSpeechRate(0.96f)
                tts?.setPitch(0.94f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                    tts?.setAudioAttributes(attrs)
                }
                ttsReady = ok
                mainHandler.post { onTtsReadyChanged(ok) }
            }
        }
    }

    fun detectOutputRoute(): AudioOutputRoute {
        val manager = audioManager ?: return AudioOutputRoute.UNKNOWN
        val devices = runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
            ?: return AudioOutputRoute.UNKNOWN
        var hasWired = false
        var hasSpeaker = false
        for (d in devices) {
            when (d.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> return AudioOutputRoute.BLUETOOTH_EARBUD
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET -> hasWired = true
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> hasSpeaker = true
                else -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET || d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
                    ) {
                        if (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET) return AudioOutputRoute.BLUETOOTH_EARBUD
                    }
                }
            }
        }
        return when {
            hasWired -> AudioOutputRoute.WIRED_HEADSET
            hasSpeaker -> AudioOutputRoute.SPEAKER
            else -> AudioOutputRoute.UNKNOWN
        }
    }

    fun setMediaSessionActive(active: Boolean) {
        if (active) {
            if (mediaSession == null) {
                mediaSession = runCatching {
                    MediaSession(appContext, "CueLensEarbudDirector").apply {
                        setCallback(object : MediaSession.Callback() {
                            override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                                val event = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                                } else {
                                    @Suppress("DEPRECATION")
                                    mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                                }
                                if (event != null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                                    mainHandler.post { onBlindKeyAction(event.keyCode) }
                                    return true
                                }
                                return super.onMediaButtonEvent(mediaButtonIntent)
                            }

                            override fun onPlay() {
                                mainHandler.post { onBlindKeyAction(EarbudDirectorEngine.KEYCODE_MEDIA_PLAY_PAUSE) }
                            }

                            override fun onPause() {
                                mainHandler.post { onBlindKeyAction(EarbudDirectorEngine.KEYCODE_MEDIA_PLAY_PAUSE) }
                            }

                            override fun onSkipToNext() {
                                mainHandler.post { onBlindKeyAction(EarbudDirectorEngine.KEYCODE_MEDIA_NEXT) }
                            }

                            override fun onSkipToPrevious() {
                                mainHandler.post { onBlindKeyAction(EarbudDirectorEngine.KEYCODE_MEDIA_PREVIOUS) }
                            }
                        })
                        setPlaybackState(
                            PlaybackState.Builder()
                                .setActions(
                                    PlaybackState.ACTION_PLAY or
                                        PlaybackState.ACTION_PAUSE or
                                        PlaybackState.ACTION_PLAY_PAUSE or
                                        PlaybackState.ACTION_SKIP_TO_NEXT or
                                        PlaybackState.ACTION_SKIP_TO_PREVIOUS
                                )
                                .setState(PlaybackState.STATE_PLAYING, 0L, 1.0f)
                                .build()
                        )
                    }
                }.getOrNull()
            }
            runCatching { mediaSession?.isActive = true }
        } else {
            runCatching { mediaSession?.isActive = false }
        }
    }

    fun tryWhisper(
        message: String,
        posture: ShootingPosture,
        enabled: Boolean,
        earbudOnlyGuard: Boolean = true,
        voiceCueActive: Boolean = false,
        isRecording: Boolean = false,
        forceBypassCooldown: Boolean = false
    ): WhisperDecision {
        val route = detectOutputRoute()
        val now = System.currentTimeMillis()
        val decision = EarbudDirectorEngine.decideWhisper(
            message = message,
            route = route,
            posture = posture,
            enabled = enabled,
            earbudOnlyGuard = earbudOnlyGuard,
            voiceCueActive = voiceCueActive,
            isRecording = isRecording,
            nowMs = now,
            lastSpokenAtMs = if (forceBypassCooldown) 0L else lastSpokenAtMs,
            lastSpokenText = if (forceBypassCooldown) "" else lastSpokenText
        )
        if (!decision.shouldSpeak) return decision
        if (!ttsReady) return WhisperDecision(false, reason = "系统 TTS 尚未就绪")

        lastSpokenAtMs = now
        lastSpokenText = message.trim()
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0.72f)
        }
        runCatching {
            tts?.speak(decision.text, TextToSpeech.QUEUE_FLUSH, params, "earbud_whisper_$now")
        }
        return decision
    }

    fun release() {
        if (deviceCallbackRegistered) {
            runCatching { audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback) }
            deviceCallbackRegistered = false
        }
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ttsReady = false
    }
}
