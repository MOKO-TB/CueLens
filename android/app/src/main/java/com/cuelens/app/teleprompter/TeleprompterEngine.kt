package com.cuelens.app.teleprompter

import kotlin.math.roundToLong

/**
 * 语速自适应贴镜提词器 2.0 引擎（纯 Kotlin 标点断句 + 能量门控 VAD 状态机，零外部依赖）。
 */
object TeleprompterEngine {
    const val DEFAULT_MAX_CHARS_PER_LINE = 14
    const val DEFAULT_CHARS_PER_SECOND = 4.2f
    const val MIN_CHARS_PER_SECOND = 2.0f
    const val MAX_CHARS_PER_SECOND = 7.5f
    const val SPEECH_RMS_THRESHOLD = 0.045f
    const val SILENCE_PAUSE_MS = 450L
    private const val MIN_LINE_DURATION_MS = 1_200L

    private val SPLIT_PUNCTUATION = setOf('。', '！', '？', '；', '，', '、', ',', '.', '!', '?', ';', '\n')

    /**
     * 按中英文标点与行宽切分口播稿，每行预估时长至少 1.2 秒。
     */
    fun splitScriptToLines(
        raw: String,
        maxCharsPerLine: Int = DEFAULT_MAX_CHARS_PER_LINE,
        charsPerSecond: Float = DEFAULT_CHARS_PER_SECOND
    ): List<TeleprompterLine> {
        val cleaned = raw.trim().replace("\r\n", "\n")
        if (cleaned.isEmpty()) return emptyList()
        val widthLimit = maxCharsPerLine.coerceIn(6, 32)
        val cps = charsPerSecond.coerceIn(MIN_CHARS_PER_SECOND, MAX_CHARS_PER_SECOND)

        val segments = mutableListOf<String>()
        val buf = StringBuilder()
        for (ch in cleaned) {
            if (ch == '\n') {
                val seg = buf.toString().trim()
                if (seg.isNotEmpty()) segments += seg
                buf.clear()
                continue
            }
            buf.append(ch)
            if (ch in SPLIT_PUNCTUATION) {
                val seg = buf.toString().trim()
                if (seg.isNotEmpty()) segments += seg
                buf.clear()
            }
        }
        val tail = buf.toString().trim()
        if (tail.isNotEmpty()) segments += tail

        val wrapped = mutableListOf<String>()
        for (seg in segments) {
            var start = 0
            while (start < seg.length) {
                val end = (start + widthLimit).coerceAtMost(seg.length)
                val piece = seg.substring(start, end).trim()
                if (piece.isNotEmpty()) wrapped += piece
                start = end
            }
        }

        return wrapped.mapIndexed { idx, text ->
            val estMs = ((text.length / cps) * 1000f).roundToLong().coerceAtLeast(MIN_LINE_DURATION_MS)
            TeleprompterLine(
                index = idx,
                text = text,
                estimatedDurationMs = estMs
            )
        }
    }
}

/**
 * 提词器运行时控制器：能量门控 VAD（rms >= 0.045 -> SPEAKING，静音 > 450ms -> PAUSED），
 * 或在麦克风冲突/关闭自适应时诚实回退匀速滚动。
 */
class TeleprompterController(initialScript: String = "") {
    private var rawScript: String = initialScript
    private var lastSpeechAtMs: Long = -1L
    private var _state: TeleprompterState = TeleprompterState(
        lines = TeleprompterEngine.splitScriptToLines(initialScript)
    )

    val state: TeleprompterState
        get() = _state

    fun loadScript(script: String) {
        if (script == rawScript && _state.lines.isNotEmpty()) return
        rawScript = script
        lastSpeechAtMs = -1L
        val lines = TeleprompterEngine.splitScriptToLines(
            raw = script,
            charsPerSecond = _state.charsPerSecond
        )
        _state = _state.copy(
            lines = lines,
            activeIndex = 0,
            lineProgress = 0f,
            paceState = TeleprompterPaceState.READY
        )
    }

    fun onAudioRms(rms: Float, nowMs: Long) {
        if (!_state.adaptiveEnabled || _state.usingSteadyFallback || _state.lines.isEmpty()) return
        if (_state.paceState == TeleprompterPaceState.FINISHED) return
        if (rms >= TeleprompterEngine.SPEECH_RMS_THRESHOLD) {
            lastSpeechAtMs = nowMs
            if (_state.paceState != TeleprompterPaceState.SPEAKING) {
                _state = _state.copy(paceState = TeleprompterPaceState.SPEAKING)
            }
        } else if (lastSpeechAtMs > 0L && nowMs - lastSpeechAtMs > TeleprompterEngine.SILENCE_PAUSE_MS) {
            if (_state.paceState != TeleprompterPaceState.PAUSED) {
                _state = _state.copy(paceState = TeleprompterPaceState.PAUSED)
            }
        }
    }

    fun tick(deltaMs: Long, nowMs: Long) {
        val current = _state
        if (deltaMs <= 0L || current.lines.isEmpty()) return
        if (current.paceState == TeleprompterPaceState.FINISHED) return

        val shouldAdvance = if (!current.adaptiveEnabled || current.usingSteadyFallback) {
            true
        } else {
            val speaking = current.paceState == TeleprompterPaceState.SPEAKING
            if (speaking && lastSpeechAtMs > 0L && nowMs - lastSpeechAtMs > TeleprompterEngine.SILENCE_PAUSE_MS) {
                _state = current.copy(paceState = TeleprompterPaceState.PAUSED)
                false
            } else {
                speaking
            }
        }
        if (!shouldAdvance) return

        val activeLine = current.lines.getOrNull(current.activeIndex) ?: return
        val nextProgress = current.lineProgress + (deltaMs.toFloat() / activeLine.estimatedDurationMs.coerceAtLeast(600L))
        if (nextProgress >= 1f) {
            if (current.activeIndex + 1 >= current.lines.size) {
                _state = current.copy(
                    lineProgress = 1f,
                    paceState = TeleprompterPaceState.FINISHED
                )
            } else {
                _state = current.copy(
                    activeIndex = current.activeIndex + 1,
                    lineProgress = 0f,
                    paceState = TeleprompterPaceState.SPEAKING
                )
            }
        } else {
            _state = current.copy(
                lineProgress = nextProgress.coerceIn(0f, 1f),
                paceState = if (current.paceState == TeleprompterPaceState.READY) {
                    TeleprompterPaceState.SPEAKING
                } else {
                    current.paceState
                }
            )
        }
    }

    fun stepBackLine() {
        val prev = (_state.activeIndex - 1).coerceAtLeast(0)
        _state = _state.copy(
            activeIndex = prev,
            lineProgress = 0f,
            paceState = if (_state.lines.isEmpty()) TeleprompterPaceState.READY else TeleprompterPaceState.PAUSED
        )
    }

    fun stepForwardLine() {
        if (_state.lines.isEmpty()) return
        val next = (_state.activeIndex + 1).coerceAtMost(_state.lines.lastIndex)
        _state = _state.copy(
            activeIndex = next,
            lineProgress = 0f,
            paceState = TeleprompterPaceState.PAUSED
        )
    }

    fun reset() {
        lastSpeechAtMs = -1L
        _state = _state.copy(
            activeIndex = 0,
            lineProgress = 0f,
            paceState = TeleprompterPaceState.READY
        )
    }

    fun setSpeed(charsPerSecond: Float) {
        val clamped = charsPerSecond.coerceIn(
            TeleprompterEngine.MIN_CHARS_PER_SECOND,
            TeleprompterEngine.MAX_CHARS_PER_SECOND
        )
        val lines = TeleprompterEngine.splitScriptToLines(rawScript, charsPerSecond = clamped)
        val safeIdx = _state.activeIndex.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        _state = _state.copy(
            charsPerSecond = clamped,
            lines = lines,
            activeIndex = safeIdx
        )
    }

    fun setAdaptiveEnabled(enabled: Boolean) {
        lastSpeechAtMs = -1L
        _state = _state.copy(
            adaptiveEnabled = enabled,
            paceState = if (enabled) TeleprompterPaceState.READY else TeleprompterPaceState.SPEAKING
        )
    }

    fun setPlacement(placement: TeleprompterPlacement) {
        _state = _state.copy(placement = placement)
    }

    fun setSteadyFallback(fallback: Boolean, reason: String = "") {
        if (_state.usingSteadyFallback == fallback && _state.fallbackReason == reason) return
        _state = _state.copy(
            usingSteadyFallback = fallback,
            fallbackReason = if (fallback) reason else "",
            paceState = if (fallback && _state.lines.isNotEmpty() && _state.paceState != TeleprompterPaceState.FINISHED) {
                TeleprompterPaceState.SPEAKING
            } else {
                _state.paceState
            }
        )
    }
}
