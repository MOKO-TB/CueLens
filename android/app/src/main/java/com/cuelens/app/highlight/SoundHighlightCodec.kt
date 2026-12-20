package com.cuelens.app.highlight

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * 端侧声音高光点的 JSON 编解码、手工增删、成片时间映射与 AI 粗剪参考文本（纯 Kotlin，JVM 可测）。
 *
 * 持久化位置：`ClipEntity.audioHighlightsJson`（按片段原片时间轴保存，与 trimStartMs / trimEndMs 同口径）。
 * 格式：`{"v":1,"engineLabel":"…","analyzedAt":0,"isAnalyzed":true,"audioAvailable":true,"events":[{id,type,startMs,endMs,confidence,source,tags,evidence,note}]}`
 */
object SoundHighlightCodec {

    const val FORMAT_VERSION = 1
    private const val MAX_MANUAL_NOTE_LEN = 80
    private const val MAX_AI_EVENTS_PER_CLIP = 4

    // ------------------------------------------------------------------
    // JSON 编解码
    // ------------------------------------------------------------------

    fun encode(state: ClipSoundHighlightState): String {
        val arr = JSONArray()
        state.events.sortedWith(compareBy<SoundHighlightEvent> { it.startMs }.thenBy { it.endMs }).forEach { e ->
            val tags = JSONArray()
            e.tags.forEach { tags.put(it) }
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("type", e.type.name)
                    .put("startMs", e.startMs)
                    .put("endMs", e.endMs)
                    .put("confidence", roundConfidence(e.confidence))
                    .put("source", e.source.name)
                    .put("tags", tags)
                    .put("evidence", e.evidence)
                    .put("note", e.note)
            )
        }
        return JSONObject()
            .put("v", FORMAT_VERSION)
            .put("engineLabel", state.engineLabel)
            .put("analyzedAt", state.analyzedAtMs)
            .put("isAnalyzed", state.isAnalyzed)
            .put("audioAvailable", state.audioAvailable)
            .put("events", arr)
            .toString()
    }

    /** 容错解码：整体非法 → 空状态；单条非法（字段缺失 / 起止倒置 / id 为空）→ 跳过该条。 */
    fun decode(raw: String?): ClipSoundHighlightState {
        if (raw.isNullOrBlank()) return ClipSoundHighlightState()
        return try {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("events") ?: JSONArray()
            val list = ArrayList<SoundHighlightEvent>(arr.length())
            val seenIds = HashSet<String>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("id", "").trim()
                val start = item.optLong("startMs", -1L)
                val end = item.optLong("endMs", -1L)
                if (id.isBlank() || start < 0L || end <= start || !seenIds.add(id)) continue
                val tags = ArrayList<String>()
                item.optJSONArray("tags")?.let { ta ->
                    for (j in 0 until ta.length()) {
                        val t = ta.optString(j, "").trim()
                        if (t.isNotEmpty()) tags.add(t)
                    }
                }
                list.add(
                    SoundHighlightEvent(
                        id = id,
                        type = SoundEventType.fromNameSafe(item.optString("type", "")),
                        startMs = start,
                        endMs = end,
                        confidence = item.optDouble("confidence", 0.5).toFloat().coerceIn(0f, 1f),
                        source = SoundEventSource.fromNameSafe(item.optString("source", "AUTO")),
                        tags = tags,
                        evidence = item.optString("evidence", ""),
                        note = item.optString("note", "")
                    )
                )
            }
            ClipSoundHighlightState(
                events = sortEvents(list),
                engineLabel = root.optString("engineLabel", ""),
                analyzedAtMs = root.optLong("analyzedAt", 0L),
                isAnalyzed = root.optBoolean("isAnalyzed", false),
                audioAvailable = root.optBoolean("audioAvailable", true)
            )
        } catch (_: Exception) {
            ClipSoundHighlightState()
        }
    }

    fun eventsOf(clip: ClipEntity): List<SoundHighlightEvent> = decode(clip.audioHighlightsJson).events

    /** 当前时间线是否存在已执行过端侧声音分析（或已手动打点）的片段。 */
    fun hasAnyAnalysis(clips: List<ClipEntity>): Boolean =
        clips.any { c -> decode(c.audioHighlightsJson).let { it.isAnalyzed || it.events.isNotEmpty() } }

    /** 合并新的自动识别结果与既有事件：保留全部手工打点，仅替换自动打点。 */
    fun mergeAutoAndManual(existing: List<SoundHighlightEvent>, detectedAuto: List<SoundHighlightEvent>): List<SoundHighlightEvent> {
        val manual = existing.filter { it.isManual }
        val autoIds = detectedAuto.map { it.id }.toSet()
        val keptManual = manual.filter { it.id !in autoIds }
        return sortEvents(keptManual + detectedAuto)
    }

    /** 手工新增一个高光点（保留自动分析结果与元数据）。 */
    fun addManual(state: ClipSoundHighlightState, event: SoundHighlightEvent): ClipSoundHighlightState {
        val base = state.events.filter { it.id != event.id }
        return state.copy(events = sortEvents(base + event))
    }

    /** 手工删除任意高光点（自动 / 手动均可删）。 */
    fun removeEvent(state: ClipSoundHighlightState, eventId: String): ClipSoundHighlightState {
        if (state.events.none { it.id == eventId }) return state
        return state.copy(events = state.events.filter { it.id != eventId })
    }

    /** 仅清除自动识别的高光点，保留全部手工打点。 */
    fun clearAuto(state: ClipSoundHighlightState): ClipSoundHighlightState {
        val manual = state.manualEvents
        if (manual.size == state.events.size) return state
        return state.copy(events = manual)
    }

    // ------------------------------------------------------------------
    // 手动打点构造
    // ------------------------------------------------------------------

    /** 片段当前有效裁剪窗口（原片毫秒，与 buildTimelineSegmentWindows / 导出器口径一致）。 */
    fun trimRangeMs(clip: ClipEntity): LongRange {
        val safeDur = clip.durationMs.coerceAtLeast(500L)
        val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else safeDur
        val safeStart = clip.trimStartMs.coerceIn(0L, (safeDur - 500L).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn((safeStart + 500L).coerceAtMost(safeDur), safeDur)
        return safeStart..safeEnd
    }

    /** 手动打点允许的最大起点偏移（毫秒，相对裁剪起点；至少留 200ms 时长）。 */
    fun manualMaxOffsetMs(clip: ClipEntity): Long {
        val range = trimRangeMs(clip)
        return (range.last - range.first - 200L).coerceAtLeast(0L)
    }

    /**
     * 构造一条手动高光点：起点 = 裁剪起点 + [offsetFromTrimStartMs]，时长 [durationMs]（200ms..窗口剩余）。
     * 越界自动夹取；[note] 去除首尾空白并截断到 80 字。
     */
    fun buildManualEvent(
        clip: ClipEntity,
        type: SoundEventType,
        offsetFromTrimStartMs: Long,
        durationMs: Long,
        note: String,
        nowMs: Long,
        sequence: Int = 1
    ): SoundHighlightEvent {
        val range = trimRangeMs(clip)
        val maxOffset = (range.last - range.first - 200L).coerceAtLeast(0L)
        val offset = offsetFromTrimStartMs.coerceIn(0L, maxOffset)
        val start = range.first + offset
        val maxDur = (range.last - start).coerceAtLeast(200L)
        val dur = durationMs.coerceIn(200L, maxDur)
        return SoundHighlightEvent(
            id = "manual-$nowMs-$sequence",
            type = type,
            startMs = start,
            endMs = start + dur,
            confidence = 1f,
            source = SoundEventSource.MANUAL,
            tags = listOf("手动打点", type.displayName),
            evidence = "手动添加：由用户指定类型与时间范围，未经过端侧自动识别",
            note = note.trim().take(MAX_MANUAL_NOTE_LEN)
        )
    }

    // ------------------------------------------------------------------
    // 成片时间线映射
    // ------------------------------------------------------------------

    /**
     * 把当前启用片段的全部声音高光点映射到成片全局时间（考虑裁剪与倍速）。
     * [enabled] 为 false（总开关关闭）时返回空列表，保证关闭后时间线与片段不显示任何标记。
     */
    fun mapToTimeline(clips: List<ClipEntity>, enabled: Boolean = true): List<TimelineSoundHighlight> {
        if (!enabled) return emptyList()
        val included = clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        if (included.isEmpty()) return emptyList()
        val windows = buildTimelineSegmentWindows(included)
        val out = ArrayList<TimelineSoundHighlight>()
        windows.forEach { w ->
            val events = eventsOf(w.clip)
            if (events.isEmpty()) return@forEach
            val clipSpan = (w.sourceEndMs - w.sourceStartMs).coerceAtLeast(1L)
            val playDur = w.playbackDurationMs
            events.forEach { e ->
                val overlaps = e.endMs > w.sourceStartMs && e.startMs < w.sourceEndMs
                if (!overlaps) {
                    val boundary = if (e.endMs <= w.sourceStartMs) w.globalStartMs else w.globalEndMs
                    out.add(
                        TimelineSoundHighlight(
                            clipIndex = w.index + 1,
                            clipId = w.clip.id,
                            event = e,
                            globalStartMs = boundary,
                            globalEndMs = boundary,
                            withinTrim = false
                        )
                    )
                } else {
                    val s = max(e.startMs, w.sourceStartMs)
                    val en = min(e.endMs, w.sourceEndMs)
                    val gs = w.globalStartMs + (((s - w.sourceStartMs).toDouble() / w.speed).roundToLong()).coerceIn(0L, playDur)
                    val ge = w.globalStartMs + (((en - w.sourceStartMs).toDouble() / w.speed).roundToLong()).coerceIn(0L, playDur)
                    out.add(
                        TimelineSoundHighlight(
                            clipIndex = w.index + 1,
                            clipId = w.clip.id,
                            event = e,
                            globalStartMs = gs,
                            globalEndMs = max(gs, ge),
                            withinTrim = true
                        )
                    )
                }
            }
        }
        return out.sortedWith(compareBy<TimelineSoundHighlight> { it.clipIndex }.thenBy { it.event.startMs })
    }

    // ------------------------------------------------------------------
    // 统计、AI 粗剪参考与导出文本
    // ------------------------------------------------------------------

    fun countByType(events: List<SoundHighlightEvent>): Map<SoundEventType, Int> {
        if (events.isEmpty()) return emptyMap()
        val counts = LinkedHashMap<SoundEventType, Int>()
        SoundHighlightEngineInfo.ORDERED_TYPES.forEach { t ->
            val n = events.count { it.type == t }
            if (n > 0) counts[t] = n
        }
        return counts
    }

    /** 例如「共 5 个高光点（自动 4 / 手动 1）：笑声 1 · 掌声 1 · 欢呼 1 · 碰杯/碗筷 1」。 */
    fun summaryLine(events: List<SoundHighlightEvent>): String {
        if (events.isEmpty()) return "暂无高光点"
        val auto = events.count { it.isAuto }
        val manual = events.count { it.isManual }
        val detail = countByType(events).entries.joinToString(" · ") { "${it.key.displayName} ${it.value}" }
        return "共 ${events.size} 个高光点（自动 $auto / 手动 $manual）：$detail"
    }

    /** 按「类型权重 × 规则分 × 时长系数」给出事件的参考优先级（只用于挑选 AI 粗剪锚点 / 提示词排序）。 */
    fun referenceScore(event: SoundHighlightEvent): Double {
        val typeWeight = when (event.type) {
            SoundEventType.LAUGHTER -> 1.00
            SoundEventType.APPLAUSE -> 1.00
            SoundEventType.CLINK -> 0.95
            SoundEventType.CHEER -> 0.90
            SoundEventType.OTHER -> 0.85
            SoundEventType.AMBIENCE_SHIFT -> 0.60
        }
        val durSec = event.durationMs / 1000.0
        val durFactor = 0.80 + 0.20 * ((durSec - 0.5) / 2.5).coerceIn(0.0, 1.0)
        val conf = if (event.isManual) 1.0 else event.confidence.toDouble().coerceIn(0.05, 1.0)
        return typeWeight * conf * durFactor
    }

    /**
     * 片段内最适合作为粗剪参考锚点的高光点（无则 null）。[enabled] 为 false 时返回 null。
     * 只考虑与当前裁剪窗口有交集的事件；手动打点与自动高光一视同仁。
     */
    fun primaryHighlightForCut(clip: ClipEntity, enabled: Boolean = true): SoundHighlightEvent? {
        if (!enabled) return null
        val range = trimRangeMs(clip)
        val candidates = eventsOf(clip).filter { it.endMs > range.first && it.startMs < range.last }
        return candidates.maxWithOrNull(compareBy<SoundHighlightEvent> { referenceScore(it) }.thenBy { it.startMs })
    }

    /**
     * 生成给 AI 粗剪 / 高光推荐参考的单段声音高光摘要；无高光或开关关闭时返回空串。
     * 只包含端侧启发式标签、时间区间与规则分，不虚构「准确率」。
     */
    fun buildAiReference(clip: ClipEntity, enabled: Boolean = true, maxEvents: Int = MAX_AI_EVENTS_PER_CLIP): String {
        if (!enabled) return ""
        val events = eventsOf(clip).sortedByDescending { referenceScore(it) }.take(maxEvents.coerceAtLeast(1))
        if (events.isEmpty()) return ""
        val parts = events.sortedBy { it.startMs }.map { e ->
            val score = if (e.isManual) "手动" else String.format(Locale.US, "规则分%.2f", e.confidence)
            val tag = e.tags.firstOrNull()?.take(10) ?: e.type.displayName
            val note = if (e.note.isNotBlank()) "，备注:${e.note.take(16)}" else ""
            "${e.type.displayName} ${e.startMs}–${e.endMs}ms($score，$tag$note)"
        }
        return "声音高光(端侧启发式，非准确率): " + parts.joinToString("；")
    }

    /** 供「导出声音高光清单 .txt」使用的完整文本（含来源、诚实标注、逐条依据）。 */
    fun buildExportText(
        projectTitle: String,
        timeline: List<TimelineSoundHighlight>,
        enabled: Boolean = true,
        isDemoData: Boolean = false
    ): String {
        val sb = StringBuilder()
        sb.appendLine("CueLens 端侧声音高光清单")
        sb.appendLine("项目：${projectTitle.ifBlank { "未命名项目" }}${if (isDemoData) "（演示数据）" else ""}")
        sb.appendLine("引擎：${SoundHighlightEngineInfo.ENGINE_LABEL}")
        sb.appendLine("说明：${SoundHighlightEngineInfo.ALGORITHM_NOTE}")
        if (!enabled) {
            sb.appendLine("当前状态：声音高光打点开关已关闭（以下清单不代表当前时间线生效标记）")
        }
        val visible = timeline.filter { it.withinTrim }
        sb.appendLine("生效高光点：${visible.size} 个（裁剪范围外的 ${timeline.size - visible.size} 个未列入；时间均为成片全局时间）")
        sb.appendLine()
        visible.forEachIndexed { idx, t ->
            val e = t.event
            val score = if (e.isManual) "手动打点" else String.format(Locale.US, "规则分 %.2f（非准确率）  %s", e.confidence, e.source.displayName)
            sb.appendLine(
                String.format(
                    Locale.US,
                    "%02d. [%s] 片段#%d  成片 %s–%s（片段内 %d–%dms）  %s",
                    idx + 1, e.type.displayName, t.clipIndex,
                    formatEventTime(t.globalStartMs), formatEventTime(t.globalEndMs),
                    e.startMs, e.endMs, score
                )
            )
            if (e.tags.isNotEmpty()) sb.appendLine("    标签：${e.tags.joinToString(" / ")}")
            if (e.evidence.isNotBlank()) sb.appendLine("    依据：${e.evidence}")
            if (e.note.isNotBlank()) sb.appendLine("    备注：${e.note}")
        }
        return sb.toString()
    }

    private fun sortEvents(events: List<SoundHighlightEvent>): List<SoundHighlightEvent> =
        events.sortedWith(compareBy<SoundHighlightEvent> { it.startMs }.thenBy { it.endMs }.thenBy { it.id })

    private fun roundConfidence(v: Float): Double = ((v.coerceIn(0f, 1f) * 100f).toInt() / 100.0)
}
