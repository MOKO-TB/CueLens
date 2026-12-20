package com.cuelens.app.agent

import android.content.Context
import com.cuelens.app.audio.AudioSpeechAnalyzer
import com.cuelens.app.audio.EdgeAsrModelManager
import com.cuelens.app.audio.VideoAudioTranscriber
import com.cuelens.app.audio.VoiceoverGenerator
import com.cuelens.app.audio.WordTranscriptEngine
import com.cuelens.app.cloud.LiveDirectorVlmClient
import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.CueRepository
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.VideoHighlightAnalyzer
import com.cuelens.app.edge.narrative.EdgeNarrativeAndroid
import com.cuelens.app.edge.narrative.EdgeNarrativeDraft
import com.cuelens.app.edge.narrative.EdgeNarrativePlanner
import com.cuelens.app.edge.narrative.EdgeNarrativeProvider
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.model.AgentChatMessage
import com.cuelens.app.model.AgentToolStep
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.DirectorCutDiff
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.SfxType
import com.cuelens.app.perspective.PerspectivePlanner
import com.cuelens.app.model.SpeechAnalysisResult
import com.cuelens.app.model.TimelineDiagnosticIssue
import com.cuelens.app.model.VlmConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class AgentEditReport(
    val toolSteps: List<AgentToolStep>,
    val diff: DirectorCutDiff,
    val summaryNote: String,
    val engineLabel: String,
    val usedCloudAgent: Boolean,
    val diagnostics: List<TimelineDiagnosticIssue> = emptyList(),
    /** 整片离线编排时的端侧叙事草稿（分镜/叙事方案、口播要点、字幕文案 + 是否使用端侧小模型）；其他路径为 null。 */
    val edgeNarrative: EdgeNarrativeDraft? = null
)

/**
 * 可变编辑工作台状态（与 Room / JVM 单测共用一套确定性工具执行逻辑）。
 */
class MutableEditWorkspace(
    val project: ProjectEntity,
    initialClips: List<ClipEntity>,
    initialMotions: List<MotionOverlayEntity> = emptyList(),
    initialSfx: List<SfxEventEntity> = emptyList(),
    initialSubtitleCues: List<SubtitleCueEntity> = emptyList(),
    var allowLockedClipId: Long? = null
) {
    val clips: MutableList<ClipEntity> = initialClips.sortedBy { it.timelineOrder }.toMutableList()
    val motions: MutableList<MotionOverlayEntity> = initialMotions.toMutableList()
    val sfxEvents: MutableList<SfxEventEntity> = initialSfx.toMutableList()
    val subtitleCues: MutableList<SubtitleCueEntity> = initialSubtitleCues.toMutableList()
    var activeBgm: BgmTrack = BgmTrack.fromNameSafe(project.bgmTrack)
    var activeColorLut: ColorLutPreset = ColorLutPreset.fromNameSafe(project.colorLut)
    var activeAspectRatio: ExportAspectRatio = ExportAspectRatio.fromNameSafe(project.aspectRatio)
    val steps = mutableListOf<AgentToolStep>()
    var trimmedCount = 0
    var removedCount = 0
    var skippedLockedCount = 0

    private fun isProtectedByLock(clip: ClipEntity): Boolean {
        return clip.userLocked && clip.id != allowLockedClipId
    }

    /**
     * OpenFilm `look` 自检自愈机制：提交前校验时间轴一致性，防止全删空片、区间倒挂或越界字幕。
     */
    fun verifyTimelineConsistency(): List<TimelineDiagnosticIssue> {
        val issues = mutableListOf<TimelineDiagnosticIssue>()
        if (clips.isNotEmpty() && clips.none { it.includeInEdit }) {
            val bestIdx = clips.indices.maxByOrNull { i ->
                val c = clips[i]
                c.sharpnessScore + c.stabilityScore + c.exposureScore
            } ?: 0
            clips[bestIdx] = clips[bestIdx].copy(
                includeInEdit = true,
                selectionReason = "Look 自检兜底保留最佳片段"
            )
            issues += TimelineDiagnosticIssue(
                code = "EMPTY_TIMELINE_RECOVERED",
                message = "Look 自检发现全片被移出，已自动恢复画质最佳片段 #${bestIdx + 1}",
                autoFixed = true
            )
        }
        var clampedCount = 0
        for (i in clips.indices) {
            val c = clips[i]
            val maxDur = c.durationMs.coerceAtLeast(600L)
            val s = c.trimStartMs.coerceIn(0L, (maxDur - 500L).coerceAtLeast(0L))
            val rawEnd = if (c.trimEndMs > 0L) c.trimEndMs else maxDur
            val e = rawEnd.coerceIn((s + 500L).coerceAtMost(maxDur), maxDur)
            if (s != c.trimStartMs || e != c.trimEndMs || c.timelineOrder != i) {
                if (s != c.trimStartMs || e != c.trimEndMs) clampedCount++
                clips[i] = c.copy(trimStartMs = s, trimEndMs = e, timelineOrder = i)
            }
        }
        if (clampedCount > 0) {
            issues += TimelineDiagnosticIssue(
                code = "CLIP_RANGE_CLAMPED",
                message = "Look 自检修正了 $clampedCount 段入出点边界",
                autoFixed = true
            )
        }
        val clipDurationMap = clips.associate { it.id to it.durationMs.coerceAtLeast(500L) }
        var fixedCues = 0
        for (i in subtitleCues.indices) {
            val q = subtitleCues[i]
            val maxDur = clipDurationMap[q.clipId] ?: continue
            val s = q.startMs.coerceIn(0L, (maxDur - 250L).coerceAtLeast(0L))
            val e = q.endMs.coerceIn((s + 250L).coerceAtMost(maxDur), maxDur)
            if (s != q.startMs || e != q.endMs) {
                subtitleCues[i] = q.copy(startMs = s, endMs = e)
                fixedCues++
            }
        }
        if (fixedCues > 0) {
            issues += TimelineDiagnosticIssue(
                code = "SUBTITLE_BOUND_FIXED",
                message = "Look 自检校准了 $fixedCues 条越界双语字幕时间轴",
                autoFixed = true
            )
        }
        if (skippedLockedCount > 0) {
            issues += TimelineDiagnosticIssue(
                code = "HUMAN_OVERRIDE_RESPECTED",
                message = "已尊重人工锁定保护，跳过对 $skippedLockedCount 段锁定片段的全局覆盖",
                autoFixed = false
            )
        }
        return issues
    }

    fun recordStep(tool: String, args: String, result: String, ok: Boolean = true) {
        steps.add(AgentToolStep(steps.size + 1, tool, args, result, ok))
    }

    fun executeToolCall(
        toolName: String,
        args: JSONObject,
        speechAnalyzer: (ClipEntity) -> SpeechAnalysisResult,
        voiceoverSynthesizer: (ClipEntity, String) -> Pair<String?, String>
    ): String {
        return when (toolName) {
            "timeline_get" -> {
                val arr = JSONArray()
                clips.forEachIndexed { idx, c ->
                    val endMs = if (c.trimEndMs > 0L) c.trimEndMs else c.durationMs
                    arr.put(
                        JSONObject()
                            .put("index", idx + 1)
                            .put("clipId", c.id)
                            .put("shotType", c.shotType)
                            .put("durationMs", c.durationMs)
                            .put("trimStartMs", c.trimStartMs)
                            .put("trimEndMs", endMs)
                            .put("included", c.includeInEdit)
                            .put("sharpness", c.sharpnessScore)
                            .put("stability", c.stabilityScore)
                            .put("voiceNote", c.voiceNote)
                            .put("subtitleZh", c.subtitleDraft)
                            .put("subtitleEn", c.subtitleEn)
                    )
                }
                val out = JSONObject().put("clips", arr).put("bgmTrack", activeBgm.name).toString()
                recordStep("timeline_get", "{}", "读取 ${clips.size} 段素材")
                out
            }

            "audio_analyze_speech" -> {
                val cid = args.optLong("clipId", -1L)
                val clip = clips.firstOrNull { it.id == cid }
                if (clip == null) {
                    recordStep("audio_analyze_speech", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val res = speechAnalyzer(clip)
                val pauseJson = JSONArray()
                res.pauseGroups.forEach { p ->
                    pauseJson.put(
                        JSONObject()
                            .put("startMs", p.startMs)
                            .put("endMs", p.endMs)
                            .put("durationMs", p.durationMs)
                    )
                }
                val msg = "说话窗 ${res.speechStartMs}..${res.speechEndMs}ms，发现 ${res.pauseGroups.size} 处停顿"
                recordStep("audio_analyze_speech", "clipId=$cid", msg)
                JSONObject()
                    .put("clipId", cid)
                    .put("speechStartMs", res.speechStartMs)
                    .put("speechEndMs", res.speechEndMs)
                    .put("pauseGroups", pauseJson)
                    .put("engine", res.analyzedByEngine)
                    .toString()
            }

            "timeline_cut" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_cut", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val clip = clips[idx]
                if (isProtectedByLock(clip)) {
                    skippedLockedCount++
                    recordStep("timeline_cut", "clipId=$cid", "保留用户锁定片段 #$cid（跳过覆盖）")
                    return """{"skipped":true,"reason":"user_locked"}"""
                }
                val maxDur = clip.durationMs.coerceAtLeast(1000L)
                val sMs = args.optLong("trimStartMs", 0L).coerceIn(0L, (maxDur - 500L).coerceAtLeast(0L))
                val eMs = args.optLong("trimEndMs", maxDur).coerceIn((sMs + 500L).coerceAtMost(maxDur), maxDur)
                val reason = args.optString("reason", "AI 精剪")
                clips[idx] = clip.copy(
                    trimStartMs = sMs,
                    trimEndMs = eMs,
                    includeInEdit = true,
                    selectionReason = reason
                )
                trimmedCount++
                val summary = String.format(Locale.US, "裁至 %.1fs~%.1fs (%s)", sMs / 1000f, eMs / 1000f, reason)
                recordStep("timeline_cut", "clipId=$cid, $sMs..$eMs", summary)
                JSONObject().put("ok", true).put("clipId", cid).put("trimStartMs", sMs).put("trimEndMs", eMs).toString()
            }

            "timeline_remove" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_remove", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val clip = clips[idx]
                if (isProtectedByLock(clip)) {
                    skippedLockedCount++
                    recordStep("timeline_remove", "clipId=$cid", "保留用户锁定片段 #$cid（未移出）")
                    return """{"skipped":true,"reason":"user_locked"}"""
                }
                val reason = args.optString("reason", "AI 剔除")
                clips[idx] = clip.copy(includeInEdit = false, selectionReason = reason)
                removedCount++
                recordStep("timeline_remove", "clipId=$cid", "已移出时间线 ($reason)")
                JSONObject().put("ok", true).put("clipId", cid).toString()
            }

            "timeline_reorder" -> {
                val arr = args.optJSONArray("clipIds") ?: JSONArray()
                val orderIds = (0 until arr.length()).map { arr.optLong(it, -1L) }
                val byId = clips.associateBy { it.id }
                val reordered = mutableListOf<ClipEntity>()
                val used = mutableSetOf<Long>()
                orderIds.forEach { id ->
                    byId[id]?.let {
                        if (used.add(id)) reordered.add(it)
                    }
                }
                clips.filter { it.id !in used }.forEach { reordered.add(it) }
                clips.clear()
                reordered.forEachIndexed { i, c -> clips.add(c.copy(timelineOrder = i)) }
                recordStep("timeline_reorder", "clipIds=$orderIds", "重排 ${clips.size} 段顺序")
                JSONObject().put("ok", true).toString()
            }

            "subtitles_set_bilingual" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("subtitles_set_bilingual", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val zh = args.optString("zh", "").trim()
                val en = args.optString("en", "").trim()
                clips[idx] = clips[idx].copy(subtitleDraft = zh, subtitleEn = en)
                recordStep("subtitles_set_bilingual", "clipId=$cid", "双语：$zh / $en")
                JSONObject().put("ok", true).toString()
            }

            "subtitles_set_timed_cues" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("subtitles_set_timed_cues", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val clip = clips[idx]
                val maxDur = clip.durationMs.coerceAtLeast(500L)
                val arr = args.optJSONArray("cues") ?: JSONArray()
                val parsed = mutableListOf<SubtitleCueEntity>()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val zh = item.optString("zh", item.optString("textZh", "")).trim()
                    val en = item.optString("en", item.optString("textEn", "")).trim()
                    if (zh.isEmpty() && en.isEmpty()) continue
                    val sMs = item.optLong("startMs", 0L).coerceIn(0L, (maxDur - 300L).coerceAtLeast(0L))
                    val eMs = item.optLong("endMs", maxDur).coerceIn((sMs + 300L).coerceAtMost(maxDur), maxDur)
                    parsed.add(
                        SubtitleCueEntity(
                            projectId = project.id,
                            clipId = cid,
                            startMs = sMs,
                            endMs = eMs,
                            textZh = zh,
                            textEn = en
                        )
                    )
                }
                val sorted = parsed.sortedBy { it.startMs }
                subtitleCues.removeAll { it.clipId == cid }
                subtitleCues.addAll(sorted)
                val first = sorted.firstOrNull()
                if (first != null) {
                    clips[idx] = clip.copy(subtitleDraft = first.textZh, subtitleEn = first.textEn)
                }
                recordStep("subtitles_set_timed_cues", "clipId=$cid, count=${sorted.size}", "写入 ${sorted.size} 句时间轴双语字幕")
                JSONObject().put("ok", true).put("count", sorted.size).toString()
            }

            "motion_add" -> {
                val cid = args.optLong("clipId", -1L)
                val mType = MotionType.fromNameSafe(args.optString("motionType"))
                val title = args.optString("title", project.title).take(16)
                val sub = args.optString("subtitle", "").take(28)
                val hex = args.optString("accentHex", "#2563EB")
                val sOff = args.optLong("startOffsetMs", 150L).coerceAtLeast(0L)
                val dur = args.optLong("durationMs", 2200L).coerceIn(800L, 6000L)
                motions.add(
                    MotionOverlayEntity(
                        projectId = project.id,
                        clipId = cid,
                        motionType = mType.name,
                        title = title,
                        subtitle = sub,
                        accentHex = hex,
                        startOffsetMs = sOff,
                        durationMs = dur
                    )
                )
                recordStep("motion_add", "clipId=$cid, ${mType.name}", "添加「${mType.displayName}：$title」")
                JSONObject().put("ok", true).toString()
            }

            "sfx_add" -> {
                val cid = args.optLong("clipId", -1L)
                val sType = SfxType.fromNameSafe(args.optString("sfxType"))
                val atMs = args.optLong("atOffsetMs", 100L).coerceAtLeast(0L)
                sfxEvents.add(
                    SfxEventEntity(
                        projectId = project.id,
                        clipId = cid,
                        sfxType = sType.name,
                        atOffsetMs = atMs,
                        volume = 0.72f
                    )
                )
                recordStep("sfx_add", "clipId=$cid, ${sType.name}", "叠加音效「${sType.displayName}」@${atMs}ms")
                JSONObject().put("ok", true).toString()
            }

            "voiceover_add" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                val text = args.optString("text", "").trim()
                if (idx < 0 || text.isEmpty()) {
                    recordStep("voiceover_add", "clipId=$cid", "片段或文案无效", false)
                    return """{"error":"invalid clipId or text"}"""
                }
                val (wavPath, engineInfo) = voiceoverSynthesizer(clips[idx], text)
                clips[idx] = clips[idx].copy(
                    voiceoverText = text,
                    voiceoverPath = wavPath.orEmpty(),
                    subtitleDraft = clips[idx].subtitleDraft.ifBlank { text }
                )
                recordStep("voiceover_add", "clipId=$cid", "$engineInfo：$text")
                JSONObject().put("ok", true).put("engine", engineInfo).toString()
            }

            "bgm_set" -> {
                val track = BgmTrack.fromNameSafe(args.optString("bgmTrack"))
                activeBgm = track
                recordStep("bgm_set", track.name, "切换配乐：${track.displayName}")
                JSONObject().put("ok", true).put("bgmTrack", track.name).toString()
            }

            "video_apply_lut" -> {
                val preset = ColorLutPreset.fromNameSafe(args.optString("preset"))
                activeColorLut = preset
                recordStep("video_apply_lut", preset.name, "GPU 3D LUT 调色：${preset.displayName}")
                JSONObject().put("ok", true).put("preset", preset.name).toString()
            }

            "speech_trim_fillers" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("speech_trim_fillers", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val clip = clips[idx]
                val speech = speechAnalyzer(clip)
                val sourceText = clip.subtitleDraft.ifBlank { clip.voiceNote }
                val tokens = WordTranscriptEngine.tokenizeAndMarkFillers(
                    text = sourceText,
                    speechStartMs = speech.speechStartMs,
                    speechEndMs = speech.speechEndMs
                ).map { if (it.isFiller || it.isStutter) it.copy(deleted = true) else it }
                val removedFillers = tokens.count { it.deleted }
                val (cleanedText, trimPair) = WordTranscriptEngine.applyTokenDeletions(tokens, clip.durationMs)
                clips[idx] = clip.copy(
                    subtitleDraft = cleanedText.ifBlank { clip.subtitleDraft },
                    trimStartMs = trimPair?.first ?: clip.trimStartMs,
                    trimEndMs = trimPair?.second ?: clip.trimEndMs
                )
                val msg = if (removedFillers > 0) "清理 $removedFillers 处口癖/重复词" else "口播紧凑无需删词"
                recordStep("speech_trim_fillers", "clipId=$cid", msg)
                JSONObject().put("ok", true).put("removedFillers", removedFillers).toString()
            }

            "timeline_set_speed" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_set_speed", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                if (isProtectedByLock(clips[idx])) {
                    skippedLockedCount++
                    recordStep("timeline_set_speed", "clipId=$cid", "保留用户锁定片段 #$cid 变速")
                    return """{"skipped":true,"reason":"user_locked"}"""
                }
                val speed = args.optDouble("speed", 1.0).toFloat().coerceIn(0.5f, 2.0f)
                clips[idx] = clips[idx].copy(speed = speed)
                recordStep("timeline_set_speed", "clipId=$cid, ${speed}x", "设为 ${speed}x 变速")
                JSONObject().put("ok", true).put("speed", speed.toDouble()).toString()
            }

            "timeline_set_transition" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_set_transition", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                if (isProtectedByLock(clips[idx])) {
                    skippedLockedCount++
                    recordStep("timeline_set_transition", "clipId=$cid", "保留用户锁定片段 #$cid 转场")
                    return """{"skipped":true,"reason":"user_locked"}"""
                }
                val tr = ClipTransition.fromNameSafe(args.optString("transitionType"))
                clips[idx] = clips[idx].copy(transitionType = tr.name)
                recordStep("timeline_set_transition", "clipId=$cid, ${tr.displayName}", "转场：${tr.displayName}")
                JSONObject().put("ok", true).put("transitionType", tr.name).toString()
            }

            "export_set_aspect_ratio" -> {
                val ratio = ExportAspectRatio.fromNameSafe(args.optString("aspectRatio"))
                activeAspectRatio = ratio
                recordStep("export_set_aspect_ratio", ratio.displayName, "画幅已切换为 ${ratio.displayName}")
                JSONObject().put("ok", true).put("aspectRatio", ratio.name).toString()
            }

            "timeline_split" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_split", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val clip = clips[idx]
                if (isProtectedByLock(clip)) {
                    skippedLockedCount++
                    recordStep("timeline_split", "clipId=$cid", "保留用户锁定片段 #$cid（未分割）")
                    return """{"skipped":true,"reason":"user_locked"}"""
                }
                val curEnd = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs.coerceAtLeast(1000L)
                val splitAt = args.optLong("splitAtSourceMs", (clip.trimStartMs + curEnd) / 2L)
                if (splitAt <= clip.trimStartMs + 400L || splitAt >= curEnd - 400L) {
                    recordStep("timeline_split", "clipId=$cid@$splitAt", "片段过短或切割点靠近端点", false)
                    return """{"error":"split point too close to edge"}"""
                }
                val firstPart = clip.copy(trimEndMs = splitAt, selectionReason = "AI 分割前半")
                val secondPart = clip.copy(
                    id = 0L,
                    trimStartMs = splitAt,
                    trimEndMs = curEnd,
                    timelineOrder = idx + 1,
                    selectionReason = "AI 分割后半"
                )
                clips[idx] = firstPart
                clips.add(idx + 1, secondPart)
                for (i in clips.indices) {
                    clips[i] = clips[i].copy(timelineOrder = i)
                }
                trimmedCount++
                recordStep("timeline_split", "clipId=$cid@${splitAt}ms", "在 ${String.format(Locale.US, "%.1fs", splitAt / 1000f)} 处一分为二")
                JSONObject().put("ok", true).put("splitAtSourceMs", splitAt).toString()
            }

            "timeline_set_volume" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_set_volume", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                if (isProtectedByLock(clips[idx])) {
                    skippedLockedCount++
                    recordStep("timeline_set_volume", "clipId=$cid", "保留用户锁定片段 #$cid 音量")
                    return """{"skipped":true,"reason":"user_locked"}"""
                }
                val gain = args.optDouble("volumeGain", 1.0).toFloat().coerceIn(0f, 1.5f)
                clips[idx] = clips[idx].copy(volumeGain = gain)
                recordStep("timeline_set_volume", "clipId=$cid, $gain", "原声音量设为 ${(gain * 100).toInt()}%")
                JSONObject().put("ok", true).put("volumeGain", gain.toDouble()).toString()
            }

            "motion_clear_for_clip" -> {
                val cid = args.optLong("clipId", -1L)
                val before = motions.size
                motions.removeAll { it.clipId == cid }
                val cleared = before - motions.size
                recordStep("motion_clear_for_clip", "clipId=$cid", "清除 $cleared 条动效花字")
                JSONObject().put("ok", true).put("clearedCount", cleared).toString()
            }

            "timeline_mark_stylized_beat" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_mark_stylized_beat", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val beatLabel = args.optString("beatLabel", "高光节拍").trim().take(24)
                clips[idx] = clips[idx].copy(selectionReason = beatLabel)
                recordStep("timeline_mark_stylized_beat", "clipId=$cid", "节拍标记：$beatLabel")
                JSONObject().put("ok", true).put("beatLabel", beatLabel).toString()
            }

            "timeline_duplicate" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_duplicate", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val src = clips[idx]
                if (isProtectedByLock(src)) {
                    skippedLockedCount++
                    recordStep("timeline_duplicate", "clipId=$cid", "保留用户锁定片段 #$cid（未复制）")
                    return """{"skipped":true,"reason":"user_locked"}"""
                }
                val copyClip = src.copy(
                    id = 0L,
                    timelineOrder = idx + 1,
                    selectionReason = "AI 复制片段"
                )
                clips.add(idx + 1, copyClip)
                for (i in clips.indices) {
                    clips[i] = clips[i].copy(timelineOrder = i)
                }
                recordStep("timeline_duplicate", "clipId=$cid", "在 #$cid 后生成副本（共 ${clips.size} 段）")
                JSONObject().put("ok", true).put("totalClips", clips.size).toString()
            }

            "timeline_adjust_color" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_adjust_color", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val c = clips[idx]
                if (isProtectedByLock(c)) {
                    skippedLockedCount++
                    recordStep("timeline_adjust_color", "clipId=$cid", "保留用户锁定片段 #$cid 调色")
                    return """{"skipped":true,"reason":"user_locked"}"""
                }
                val b = args.optDouble("brightness", c.brightness.toDouble()).toFloat().coerceIn(-0.4f, 0.4f)
                val ct = args.optDouble("contrast", c.contrast.toDouble()).toFloat().coerceIn(0.6f, 1.5f)
                val sat = args.optDouble("saturation", c.saturation.toDouble()).toFloat().coerceIn(0f, 1.6f)
                val vig = args.optDouble("vignette", c.vignette.toDouble()).toFloat().coerceIn(0f, 0.6f)
                clips[idx] = c.copy(brightness = b, contrast = ct, saturation = sat, vignette = vig)
                recordStep("timeline_adjust_color", "clipId=$cid", String.format(Locale.US, "调色 B=%.2f C=%.2f S=%.2f", b, ct, sat))
                JSONObject().put("ok", true).toString()
            }

            "timeline_set_transform" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_set_transform", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val c = clips[idx]
                if (isProtectedByLock(c)) {
                    skippedLockedCount++
                    recordStep("timeline_set_transform", "clipId=$cid", "保留用户锁定片段 #$cid 变换")
                    return """{"skipped":true,"reason":"user_locked"}"""
                }
                val rot = (((args.optInt("rotationDeg", c.rotationDeg) % 360) + 360) % 360)
                val mirror = args.optBoolean("mirrorHorizontal", c.mirrorHorizontal)
                val zoom = args.optDouble("scaleZoom", c.scaleZoom.toDouble()).toFloat().coerceIn(0.8f, 2.2f)
                clips[idx] = c.copy(rotationDeg = rot, mirrorHorizontal = mirror, scaleZoom = zoom)
                recordStep("timeline_set_transform", "clipId=$cid", "旋转 ${rot}° · 镜像=$mirror · 缩放 ${zoom}x")
                JSONObject().put("ok", true).toString()
            }

            "timeline_set_ken_burns" -> {
                val cid = args.optLong("clipId", -1L)
                val idx = clips.indexOfFirst { it.id == cid }
                if (idx < 0) {
                    recordStep("timeline_set_ken_burns", "clipId=$cid", "片段不存在", false)
                    return """{"error":"clip not found"}"""
                }
                val c = clips[idx]
                if (isProtectedByLock(c)) {
                    skippedLockedCount++
                    recordStep("timeline_set_ken_burns", "clipId=$cid", "保留用户锁定片段 #$cid 运镜")
                    return """{"skipped":true,"reason":"user_locked"}"""
                }
                val kb = KenBurnsMode.fromNameSafe(args.optString("mode"))
                clips[idx] = c.copy(kenBurnsMode = kb.name)
                recordStep("timeline_set_ken_burns", "clipId=$cid, ${kb.name}", "动态运镜：${kb.displayName}")
                JSONObject().put("ok", true).put("mode", kb.name).toString()
            }

            "timeline_focus_contributor" -> {
                val tag = args.optString("contributorTag", "").trim().ifBlank { "主机位" }
                val includeBroll = args.optBoolean("includeCompanionBroll", true)
                val reason = args.optString("reason", "聚焦成员视角").trim()
                val decisions = PerspectivePlanner.planFocusToolAdjustment(clips, tag, includeBroll)
                val byId = clips.associateBy { it.id }
                val next = mutableListOf<ClipEntity>()
                decisions.forEach { d ->
                    val orig = byId[d.clipId] ?: return@forEach
                    if (!d.included && isProtectedByLock(orig)) {
                        skippedLockedCount++
                        next.add(orig.copy(timelineOrder = d.timelineOrder, includeInEdit = true))
                    } else {
                        next.add(
                            orig.copy(
                                timelineOrder = d.timelineOrder,
                                includeInEdit = d.included,
                                trimStartMs = d.trimStartMs,
                                trimEndMs = d.trimEndMs,
                                transitionType = d.transition,
                                selectionReason = d.selectionReason
                            )
                        )
                    }
                }
                val usedIds = next.map { it.id }.toSet()
                clips.filter { it.id !in usedIds }.forEach { c -> next.add(c.copy(timelineOrder = next.size)) }
                clips.clear()
                clips.addAll(next.sortedBy { it.timelineOrder })
                recordStep("timeline_focus_contributor", "tag=$tag, broll=$includeBroll", "视角调权：$tag（$reason）")
                JSONObject().put("ok", true).put("contributorTag", tag).put("includedCount", clips.count { it.includeInEdit }).toString()
            }

            else -> {
                recordStep(toolName, args.toString(), "未知工具", false)
                """{"error":"unknown tool"}"""
            }
        }
    }
}

/**
 * 音视双轨优先（Audio-First + Vision-First）端云协同 AI 剪辑代理：
 * - 若用户需求包含字幕/听写：先用 MediaExtractor + MediaCodec 解码视频真实音轨，走三层音频 ASR 听写逐句原话与时间轴；
 * - 若用户仅要求添加字幕（如「帮我添加中英字幕」）：绝不私自改动配乐、LUT、动效与入出点，也绝不用项目默认名称污染字幕；
 * - 若为综合精剪需求：把逐句真实语音原文与 2×3 关键帧拼图同时送给云端，协同完成口播剪辑、时间轴双语字幕与包装。
 */
object VideoEditAgent {

    private val SUBTITLE_KEYWORDS = listOf("字幕", "双语", "英文", "听写", "转录", "翻译")
    private val NON_SUBTITLE_EDIT_KEYWORDS = listOf(
        "精剪", "裁剪", "去停顿", "去废帧", "删词", "压到", "动效", "标题", "价格", "包装",
        "音效", "声效", "配乐", "音乐", "卡点", "调色", "滤镜", "胶片", "暖调", "夜景", "赛博", "人像",
        "配音", "旁白", "解说", "全套", "一键", "变速", "加速", "慢放", "转场", "闪白", "淡入", "叠化",
        "竖屏", "横屏", "方形", "9:16", "16:9", "3:4", "1:1"
    )

    fun isSubtitleRequest(instruction: String): Boolean {
        val text = instruction.trim()
        if (text.isEmpty()) return true
        return SUBTITLE_KEYWORDS.any { text.contains(it) } ||
            text.contains("全套") || text.contains("一键")
    }

    fun isSubtitleOnlyIntent(instruction: String): Boolean {
        val text = instruction.trim()
        if (text.isEmpty()) return false
        val asksSub = SUBTITLE_KEYWORDS.any { text.contains(it) }
        val asksOther = NON_SUBTITLE_EDIT_KEYWORDS.any { text.contains(it) }
        return asksSub && !asksOther
    }

    suspend fun runOneSentenceEdit(
        context: Context,
        repository: CueRepository,
        project: ProjectEntity,
        clips: List<ClipEntity>,
        userInstruction: String,
        config: VlmConfig,
        targetClipId: Long? = null,
        playheadSourceMs: Long? = null,
        chatHistory: List<AgentChatMessage> = emptyList(),
        /** 可插拔端侧叙事提供器；null 时按当前设备模型与设置装配（当前构建=未集成推理运行时，必然回退端侧规则）。 */
        edgeProvider: EdgeNarrativeProvider? = null
    ): AgentEditReport = withContext(Dispatchers.IO) {
        val beforeDurationMs = clips.filter { it.includeInEdit }.sumOf {
            val e = if (it.trimEndMs > 0L) it.trimEndMs else it.durationMs
            (e - it.trimStartMs).coerceAtLeast(500L)
        }

        val workspace = MutableEditWorkspace(
            project = project,
            initialClips = clips,
            initialMotions = repository.getMotionOverlays(project.id),
            initialSfx = repository.getSfxEvents(project.id),
            initialSubtitleCues = repository.getSubtitleCues(project.id),
            allowLockedClipId = targetClipId
        )

        val subtitleOnly = isSubtitleOnlyIntent(userInstruction)
        val needSubtitles = isSubtitleRequest(userInstruction)

        val edgeStartNs = System.nanoTime()
        val speechCache = mutableMapOf<Long, SpeechAnalysisResult>()
        val contactSheetCache = mutableMapOf<Long, String>()
        for ((idx, c) in workspace.clips.withIndex()) {
            speechCache[c.id] = AudioSpeechAnalyzer.analyzeClip(c)
            if (config.hasValidKey && idx < 6) {
                VideoHighlightAnalyzer.buildContactSheetBase64(c.filePath, c.durationMs)?.let { b64 ->
                    contactSheetCache[c.id] = b64
                }
            }
        }
        val edgeLatencyMs = ((System.nanoTime() - edgeStartNs) / 1_000_000L).coerceAtLeast(1L)
        val rawVideoBytes = clips.sumOf { c -> File(c.filePath).let { if (it.exists()) it.length() else 0L } }

        val speechSync: (ClipEntity) -> SpeechAnalysisResult = { c ->
            speechCache[c.id] ?: SpeechAnalysisResult(c.id, c.durationMs, 0L, c.durationMs, emptyList(), "无音轨")
        }
        val voSync: (ClipEntity, String) -> Pair<String?, String> = { _, _ -> "PENDING" to "AI 配音待合成" }

        var usedCloud = false
        var summaryNote = ""
        var engineLabel = "[端侧本地工具链]"
        var cloudPayloadBytes = 0L
        var cloudLatencyMs = 0L
        var cloudErrorReason: String? = null

        val transcriptSummaryByClip = mutableMapOf<Long, String>()
        var asrUsedRealAudio = false
        var asrAnyAudioTrack = false
        var asrEngineLabel = ""
        var asrFailureReason: String? = null
        val hasEdgeAsrModel = EdgeAsrModelManager.getInstalledModel(context) != null

        // Step A: 若需要字幕且配置了云端 Key 或已下载端侧离线语音模型，先提取音轨逐句听写原话
        if (needSubtitles && (config.hasValidKey || hasEdgeAsrModel)) {
            val asrStartNs = System.nanoTime()
            val targetClips = if (targetClipId != null) {
                workspace.clips.filter { it.id == targetClipId }
            } else {
                workspace.clips.filter { it.includeInEdit }.ifEmpty { workspace.clips }.take(6)
            }
            val failReasons = mutableListOf<String>()
            for (clip in targetClips) {
                val outcome = VideoAudioTranscriber.transcribeAndTranslateClip(
                    context = context,
                    clip = clip,
                    config = config,
                    contactSheetBase64 = contactSheetCache[clip.id]
                )
                cloudPayloadBytes += outcome.sentBytes
                if (outcome.hasAudioTrack) asrAnyAudioTrack = true
                if (outcome.usedRealAudio && outcome.cues.isNotEmpty()) {
                    asrUsedRealAudio = true
                    asrEngineLabel = outcome.engineLabel
                    val cuesJson = JSONArray()
                    outcome.cues.forEach { q ->
                        cuesJson.put(
                            JSONObject()
                                .put("startMs", q.startMs)
                                .put("endMs", q.endMs)
                                .put("zh", q.textZh)
                                .put("en", q.textEn)
                        )
                    }
                    workspace.executeToolCall(
                        "subtitles_set_timed_cues",
                        JSONObject().put("clipId", clip.id).put("cues", cuesJson),
                        speechSync,
                        voSync
                    )
                    transcriptSummaryByClip[clip.id] = outcome.cues.joinToString(" ") { it.textZh }
                } else if (!outcome.errorDetail.isNullOrBlank()) {
                    failReasons.add(outcome.errorDetail)
                }
            }
            if (failReasons.isNotEmpty()) {
                asrFailureReason = failReasons.distinct().joinToString("；")
            }
            if (!config.hasValidKey) {
                cloudLatencyMs = ((System.nanoTime() - asrStartNs) / 1_000_000L).coerceAtLeast(1L)
            }
        }

        if (config.hasValidKey) {
            val cloudStartNs = System.nanoTime()

            if (subtitleOnly) {
                // 用户仅要求加字幕：绝不触碰配乐、调色、动效与入出点
                if (asrUsedRealAudio && workspace.subtitleCues.isNotEmpty()) {
                    usedCloud = true
                    engineLabel = asrEngineLabel.ifBlank { "AI 听音逐句转录 (${config.model})" }
                    summaryNote = "已从视频原声精准听写并生成共 ${workspace.subtitleCues.size} 句时间轴中英双语字幕（已严格保留原配乐/调色/动效）"
                } else {
                    val visualFallback = runCatching {
                        runSubtitleOnlyTimedVisualFallback(
                            workspace = workspace,
                            instruction = userInstruction,
                            config = config,
                            contactSheets = contactSheetCache,
                            speechAnalyzer = speechSync,
                            voiceoverSynthesizer = voSync
                        )
                    }
                    val fbVal = visualFallback.getOrNull()
                    cloudPayloadBytes += fbVal?.sentBytes ?: 0L
                    if (fbVal != null && fbVal.success) {
                        usedCloud = true
                        val diagPrefix = if (!asrAnyAudioTrack) {
                            "⚠️ 未在视频中检测到可解码音轨，已按时序生成 ${workspace.subtitleCues.size} 句画面解说双语字幕。"
                        } else {
                            "⚠️ 当前模型(${config.model})暂不支持直接听音频（${asrFailureReason ?: "音轨无明显人声或接口拒绝音频"}），已改用按时间分段生成 ${workspace.subtitleCues.size} 句画面解说字幕（未使用项目模板词）；如需逐句听写原话，请在设置切换支持音频输入的模型或开启 Whisper 接口。"
                        }
                        engineLabel = "AI 视觉分段字幕 (${config.model} · 未听音)"
                        summaryNote = "$diagPrefix ${fbVal.summary}"
                    } else {
                        cloudErrorReason = listOfNotNull(
                            asrFailureReason?.takeIf { it.isNotBlank() },
                            fbVal?.errorMessage ?: visualFallback.exceptionOrNull()?.message
                        ).joinToString("；").ifBlank { "云端字幕生成失败" }
                    }
                }
            } else {
                // Tier 1: 多模态图片 + 真实语音原文 + Point-and-Ask + 多轮记忆 Function Calling
                val tier1Res = runCatching {
                    runCloudMultimodalToolLoop(
                        workspace = workspace,
                        instruction = userInstruction,
                        config = config,
                        contactSheets = contactSheetCache,
                        transcripts = transcriptSummaryByClip,
                        hasRealTimedSubtitles = asrUsedRealAudio,
                        targetClipId = targetClipId,
                        playheadSourceMs = playheadSourceMs,
                        chatHistory = chatHistory,
                        speechAnalyzer = speechSync,
                        voiceoverSynthesizer = voSync
                    )
                }
                val tier1Val = tier1Res.getOrNull()
                cloudPayloadBytes += tier1Val?.sentBytes ?: 0L
                if (tier1Val != null && tier1Val.success && workspace.steps.any { it.toolName != "timeline_get" }) {
                    usedCloud = true
                    summaryNote = tier1Val.summary
                    engineLabel = if (asrUsedRealAudio) {
                        "AI 听音+视觉 Tool-Calling (${config.model})"
                    } else {
                        "AI 视觉 Tool-Calling (${config.model})"
                    }
                } else {
                    // Tier 2: 视觉模型直接看拼图条输出结构化剪辑 JSON（保留已听写好的时间轴双语字幕）
                    if (!asrUsedRealAudio) {
                        workspace.steps.clear()
                    }
                    workspace.trimmedCount = 0
                    workspace.removedCount = 0
                    val tier2Res = runCatching {
                        runCloudVisionDirectPlan(
                            workspace = workspace,
                            instruction = userInstruction,
                            config = config,
                            contactSheets = contactSheetCache,
                            transcripts = transcriptSummaryByClip,
                            hasRealTimedSubtitles = asrUsedRealAudio,
                            speechAnalyzer = speechSync,
                            voiceoverSynthesizer = voSync
                        )
                    }
                    val tier2Val = tier2Res.getOrNull()
                    cloudPayloadBytes += tier2Val?.sentBytes ?: 0L
                    if (tier2Val != null && tier2Val.success) {
                        usedCloud = true
                        val warn = if (needSubtitles && !asrUsedRealAudio && !asrFailureReason.isNullOrBlank()) {
                            "⚠️ 音频未听写(${asrFailureReason})；"
                        } else ""
                        summaryNote = "$warn${tier2Val.summary}"
                        engineLabel = if (asrUsedRealAudio) {
                            "AI 听音逐句字幕+视觉精剪 (${config.model})"
                        } else {
                            "AI 视觉看图精剪 (${config.model})"
                        }
                    } else {
                        cloudErrorReason = tier2Val?.errorMessage
                            ?: tier1Val?.errorMessage
                            ?: tier2Res.exceptionOrNull()?.message
                            ?: tier1Res.exceptionOrNull()?.message
                            ?: "云端未返回可用剪辑方案"
                    }
                }
            }
            cloudLatencyMs = ((System.nanoTime() - cloudStartNs) / 1_000_000L).coerceAtLeast(1L)
        }

        var handledOfflineAsrOnly = false
        if (!usedCloud && !config.hasValidKey && asrUsedRealAudio && workspace.subtitleCues.isNotEmpty()) {
            if (subtitleOnly) {
                handledOfflineAsrOnly = true
                engineLabel = asrEngineLabel.ifBlank { "端侧离线ASR (本地逐句听写)" }
                summaryNote = "已通过端侧离线语音模型逐句听写 ${workspace.subtitleCues.size} 句原话时间轴字幕（配置任意云端模型后可自动补全英文翻译）"
            }
        }

        var edgeNarrativeDraft: EdgeNarrativeDraft? = null
        if (!usedCloud && !handledOfflineAsrOnly) {
            if (!asrUsedRealAudio) {
                workspace.steps.clear()
            }
            workspace.trimmedCount = 0
            workspace.removedCount = 0
            val offlineMsg = runDeterministicToolChain(
                workspace = workspace,
                instruction = userInstruction,
                speechAnalyzer = speechSync,
                voiceoverSynthesizer = { _, _ -> "PENDING" to "离线/本地 TTS 配音" },
                targetClipId = targetClipId,
                playheadSourceMs = playheadSourceMs,
                soundHighlightsEnabled = config.soundHighlightEnabled
            )
            if (cloudErrorReason != null) {
                summaryNote = "云端 AI 调用失败（$cloudErrorReason），请点设置→测试连接排查；$offlineMsg"
                engineLabel = "[云端异常已切本地 · $cloudErrorReason]"
            } else if (asrUsedRealAudio && workspace.subtitleCues.isNotEmpty()) {
                summaryNote = "已通过 $asrEngineLabel 听写 ${workspace.subtitleCues.size} 句原话；$offlineMsg"
                engineLabel = "$asrEngineLabel + 端侧工具链"
            } else {
                summaryNote = offlineMsg
                engineLabel = "[端侧本地工具链]"
            }

            // 端侧小模型离线叙事规划（可插拔 + 回退）：仅整片编排（非定点、非仅字幕）时执行。
            // 输出严格校验；失败 / 不可用 / 被关闭时 usedEdgeModel=false，不改动上面现有端侧规则的任何结果，
            // 只在界面方案面板如实展示「未使用端侧小模型 + 原因」。
            if (targetClipId == null && !subtitleOnly) {
                val draft = planEdgeNarrativeForOffline(
                    context = context,
                    project = project,
                    clips = clips,
                    editInstruction = userInstruction,
                    config = config,
                    edgeProvider = edgeProvider
                )
                edgeNarrativeDraft = draft
                if (draft.usedEdgeModel) {
                    val appliedSteps = applyEdgeNarrativeDraftToWorkspace(
                        draft = draft,
                        workspace = workspace,
                        speechAnalyzer = speechSync,
                        voiceoverSynthesizer = { _, _ -> "PENDING" to "离线/本地 TTS 配音" }
                    )
                    summaryNote = "${draft.engineLabel}离线叙事规划：${draft.plan.summary}（分镜 ${draft.plan.storyboard.size} 段 / 保留 ${draft.includedCount} 段 · 口播要点 ${draft.plan.voiceoverPoints.size} 条 · 字幕文案 ${draft.plan.subtitleCopy.size} 条 · 已应用 $appliedSteps 步）；$offlineMsg"
                    engineLabel = "${draft.engineLabel} + 端侧工具链"
                    if (cloudErrorReason != null) {
                        summaryNote = "云端 AI 调用失败（$cloudErrorReason），已改用端侧小模型离线叙事规划；$summaryNote"
                    }
                } else if (cloudErrorReason != null) {
                    summaryNote = "$summaryNote（端侧小模型未采用：${draft.fallbackReason}）"
                }
            }
        }

        // OpenFilm Look 自检自愈 pass：保障不出现空时间轴、倒挂入出点或越界字幕
        val diagnostics = workspace.verifyTimelineConsistency()

        // 真正合成设置了 voiceoverText 的音频文件
        for (i in workspace.clips.indices) {
            val clip = workspace.clips[i]
            if (clip.voiceoverText.isNotBlank() && (clip.voiceoverPath.isBlank() || clip.voiceoverPath == "PENDING")) {
                val (path, _) = VoiceoverGenerator.generateVoiceoverWav(context, clip.id, clip.voiceoverText, config)
                workspace.clips[i] = clip.copy(voiceoverPath = path.orEmpty())
            }
        }

        // 持久化到 Room
        repository.updateClipBatch(workspace.clips)
        repository.updateProjectBgm(project.id, workspace.activeBgm)
        repository.updateProjectColorLut(project.id, workspace.activeColorLut)
        repository.updateProjectAspectRatio(project.id, workspace.activeAspectRatio)
        repository.updateLastPlanEngine(project.id, engineLabel)

        repository.clearMotionOverlays(project.id)
        workspace.motions.forEach { m -> repository.addMotionOverlay(m.copy(id = 0L, projectId = project.id)) }

        repository.clearSfxEvents(project.id)
        workspace.sfxEvents.forEach { s -> repository.addSfxEvent(s.copy(id = 0L, projectId = project.id)) }

        repository.replaceSubtitleCuesForProject(project.id, workspace.subtitleCues)

        // 口述事实来自场记 + 时间轴字幕；画面 OCR 事实来自关键帧招牌/菜单识别。
        // 去重键带 sourceType：同一数值的口述与画面事实都要保留，才能做“口述 vs 画面”比对。
        val voiceFacts = NarrativePlannerClient.extractFactsFromNotes(workspace.clips, workspace.subtitleCues)
        val visualFacts = NarrativePlannerClient.extractVisualFactsFromKeyframes(workspace.clips, config)
        val facts = (voiceFacts + visualFacts).distinctBy { "${it.sourceType}:${it.category.name}:${it.extractedValue}" }
        repository.replaceFactChecks(project.id, facts)

        val afterDurationMs = workspace.clips.filter { it.includeInEdit }.sumOf {
            val e = if (it.trimEndMs > 0L) it.trimEndMs else it.durationMs
            (((e - it.trimStartMs).coerceAtLeast(500L)) / it.speed.coerceIn(0.5f, 2.0f)).toLong().coerceAtLeast(300L)
        }
        val highlights = buildList {
            if (usedCloud) add("AI 已结合视频真实音轨与抽帧画面完成编排")
            if (workspace.trimmedCount > 0) add("精剪 ${workspace.trimmedCount} 段入出点")
            if (workspace.removedCount > 0) add("移出 ${workspace.removedCount} 段废片")
            if (workspace.subtitleCues.isNotEmpty()) {
                add("已生成 ${workspace.subtitleCues.size} 句时间轴中英双语字幕")
            } else if (workspace.clips.any { it.subtitleEn.isNotBlank() }) {
                add("已生成贴合画面的中英双语字幕")
            }
            if (workspace.motions.isNotEmpty()) add("挂载 ${workspace.motions.size} 张矢量动效卡")
            if (workspace.sfxEvents.isNotEmpty()) add("合成 ${workspace.sfxEvents.size} 处波形短音效")
            if (workspace.activeColorLut != ColorLutPreset.ORIGINAL) add("已应用「${workspace.activeColorLut.displayName}」GPU 调色")
            if (workspace.clips.any { it.voiceoverText.isNotBlank() }) add("已添加 AI 旁白配音")
            if (config.soundHighlightEnabled) {
                val soundCount = workspace.clips.sumOf { SoundHighlightCodec.eventsOf(it).size }
                if (soundCount > 0) add("已参考 $soundCount 处端侧声音高光打点（启发式）")
            }
        }

        repository.recordTelemetry(
            projectId = project.id,
            taskType = if (usedCloud) "AI_VISION_AGENT" else "AI_AGENT_LOCAL",
            engineLabel = engineLabel,
            rawVideoBytes = rawVideoBytes,
            cloudPayloadBytes = cloudPayloadBytes,
            edgeLatencyMs = edgeLatencyMs,
            cloudLatencyMs = cloudLatencyMs,
            toolStepsCount = workspace.steps.size,
            note = userInstruction.ifBlank { "一键视觉剪辑" }.take(36)
        )

        val diff = DirectorCutDiff(
            beforeDurationMs = beforeDurationMs,
            afterDurationMs = afterDurationMs,
            trimmedCount = workspace.trimmedCount,
            excludedCount = workspace.removedCount,
            beatSynced = workspace.activeBgm != BgmTrack.NONE,
            bgmLabel = workspace.activeBgm.displayName,
            engineLabel = engineLabel,
            highlights = highlights.ifEmpty { listOf("已按指令更新剪辑状态") }
        )

        AgentEditReport(
            toolSteps = workspace.steps.toList(),
            diff = diff,
            summaryNote = summaryNote,
            engineLabel = engineLabel,
            usedCloudAgent = usedCloud,
            diagnostics = diagnostics,
            edgeNarrative = edgeNarrativeDraft
        )
    }

    private data class CloudAttemptOutcome(
        val success: Boolean,
        val summary: String = "",
        val sentBytes: Long = 0L,
        val errorMessage: String? = null
    )

    private fun buildMultimodalUserContent(
        workspace: MutableEditWorkspace,
        instruction: String,
        contactSheets: Map<Long, String>,
        extraFormatInstruction: String,
        transcripts: Map<Long, String> = emptyMap(),
        hasRealTimedSubtitles: Boolean = false,
        includeProjectContext: Boolean = true,
        targetClipId: Long? = null,
        playheadSourceMs: Long? = null,
        /** 是否把片段上的端侧声音高光打点（启发式）作为参考写入提示词；总开关关闭时不写入。 */
        soundHighlightsEnabled: Boolean = true
    ): JSONArray {
        val userContent = JSONArray()
        val header = buildString {
            if (includeProjectContext) {
                appendLine("参考文件夹标签：${workspace.project.title}（注意：这只是项目名称，绝对不要把项目名称或预设模板编成视频字幕或台词！一切内容必须严格以真实音频听写和视频画面为准。）")
            }
            if (targetClipId != null) {
                val phNote = playheadSourceMs?.let { "，当前播放头指针=${it}ms" }.orEmpty()
                appendLine("【Point-and-Ask 定点编辑模式】：用户当前在时间轴上只选中了片段 clipId=$targetClipId$phNote。请只修改该片段或其局部属性/字幕/动效，绝对不要改动其他未选中的片段！")
            }
            appendLine("用户指令：${instruction.ifBlank { "智能精剪、双语字幕与配乐动效" }}")
            if (hasRealTimedSubtitles) {
                appendLine("提示：系统已完成音轨逐句语音听写并写入时间轴双语字幕（subtitles_set_timed_cues），请勿再用单句覆盖。")
            }
            if (soundHighlightsEnabled) {
                appendLine("提示：片段中的「声音高光」为端侧规则 DSP 启发式参考（非 AI 模型、规则分不代表准确率），仅用于辅助选择保留区间与卡点，不得据此编造未出现的内容。")
            }
            appendLine("片段元数据如下，每个片段后紧跟对应的 2×3 时序关键帧拼图图片：")
            workspace.clips.forEachIndexed { idx, c ->
                val speechText = transcripts[c.id].orEmpty()
                val lockMark = if (c.userLocked) ", [USER_LOCKED 禁止覆盖]" else ""
                val soundRef = SoundHighlightCodec.buildAiReference(c, enabled = soundHighlightsEnabled)
                val soundSuffix = if (soundRef.isNotEmpty()) ", $soundRef" else ""
                appendLine(
                    "片段${idx + 1}: clipId=${c.id}, 时长=${c.durationMs}ms, " +
                        "画质(清晰${c.sharpnessScore}/曝光${c.exposureScore}/稳${c.stabilityScore})$lockMark, " +
                        "真实语音听写=\"$speechText\", " +
                        "用户口述=\"${c.voiceNote}\"$soundSuffix"
                )
            }
            append(extraFormatInstruction)
        }
        userContent.put(JSONObject().put("type", "text").put("text", header))

        workspace.clips.take(6).forEachIndexed { idx, clip ->
            val b64 = contactSheets[clip.id]
            if (b64 != null) {
                userContent.put(
                    JSONObject().put("type", "text").put("text", "[以下是 clipId=${clip.id}（第${idx + 1}段）的 2×3 关键帧拼图]")
                )
                userContent.put(
                    JSONObject()
                        .put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
                )
            }
        }
        return userContent
    }

    /**
     * 仅添加字幕场景的视觉分段保底（当接口不支持音频输入时调用）：
     * 彻底屏蔽项目默认模板名，仅根据 2×3 拼图生成多段带时间戳的双语画面解说字幕，且绝不改动 BGM/LUT/动效/裁剪。
     */
    private fun runSubtitleOnlyTimedVisualFallback(
        workspace: MutableEditWorkspace,
        instruction: String,
        config: VlmConfig,
        contactSheets: Map<Long, String>,
        speechAnalyzer: (ClipEntity) -> SpeechAnalysisResult,
        voiceoverSynthesizer: (ClipEntity, String) -> Pair<String?, String>
    ): CloudAttemptOutcome {
        val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
        val formatHint = """
            用户只要求添加中英双语字幕（不要修改裁剪、不要加动效、不要改配乐、不要改调色）。
            请按时间顺序把每段视频的真实视觉过程拆分为 4~8 句时间轴双语字幕，覆盖片段完整时长。
            严禁臆测或套用任何无关剧本（如社团演出、校园活动等），只描述你真实在拼图里看到的动作与画面内容！
            只返回严格 JSON（不要 ```json 代码块）：
            {
              "summary": "简述画面真实内容",
              "clips": [
                {
                  "clipId": 1,
                  "subtitleCues": [
                    {"startMs": 0, "endMs": 4500, "zh": "画面第1段中文描述(16字内)", "en": "English caption for segment 1"},
                    {"startMs": 4500, "endMs": 9000, "zh": "画面第2段中文描述(16字内)", "en": "English caption for segment 2"}
                  ]
                }
              ]
            }
        """.trimIndent()

        val userContent = buildMultimodalUserContent(
            workspace = workspace,
            instruction = instruction,
            contactSheets = contactSheets,
            extraFormatInstruction = formatHint,
            includeProjectContext = false
        )
        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("temperature", 0.2)
            .put(
                "messages",
                JSONArray().put(JSONObject().put("role", "user").put("content", userContent))
            )
        val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        conn.outputStream.use { it.write(bodyBytes) }
        val code = conn.responseCode
        val rawBody = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299 || rawBody.isBlank()) {
            return CloudAttemptOutcome(false, sentBytes = bodyBytes.size.toLong(), errorMessage = LiveDirectorVlmClient.extractHttpError(code, rawBody))
        }
        val content = LiveDirectorVlmClient.extractAssistantContent(rawBody)
        val clean = LiveDirectorVlmClient.stripCodeFences(content)
        val parsed = runCatching { LiveDirectorVlmClient.extractFirstJsonObject(clean) }.getOrNull()
            ?: return CloudAttemptOutcome(false, sentBytes = bodyBytes.size.toLong(), errorMessage = "视觉字幕 JSON 解析失败")
        val clipsArr = parsed.optJSONArray("clips")
            ?: return CloudAttemptOutcome(false, sentBytes = bodyBytes.size.toLong(), errorMessage = "缺少 clips 字幕字段")

        workspace.executeToolCall("timeline_get", JSONObject(), speechAnalyzer, voiceoverSynthesizer)
        var appliedAny = false
        for (i in 0 until clipsArr.length()) {
            val item = clipsArr.optJSONObject(i) ?: continue
            val cid = item.optLong("clipId", workspace.clips.getOrNull(i)?.id ?: -1L)
            val cuesArr = item.optJSONArray("subtitleCues") ?: item.optJSONArray("cues")
            if (cuesArr != null && cuesArr.length() > 0) {
                workspace.executeToolCall(
                    "subtitles_set_timed_cues",
                    JSONObject().put("clipId", cid).put("cues", cuesArr),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
                appliedAny = true
            }
        }
        if (!appliedAny) {
            return CloudAttemptOutcome(false, sentBytes = bodyBytes.size.toLong(), errorMessage = "云端未返回时间轴字幕数组")
        }
        return CloudAttemptOutcome(true, parsed.optString("summary", "已按视频画面分段生成双语字幕"), bodyBytes.size.toLong())
    }

    /**
     * Tier 1：上传多模态关键帧拼图 + 真实听写原文 + Tool-Calling 多轮工具调用。
     */
    private fun runCloudMultimodalToolLoop(
        workspace: MutableEditWorkspace,
        instruction: String,
        config: VlmConfig,
        contactSheets: Map<Long, String>,
        transcripts: Map<Long, String> = emptyMap(),
        hasRealTimedSubtitles: Boolean = false,
        targetClipId: Long? = null,
        playheadSourceMs: Long? = null,
        chatHistory: List<AgentChatMessage> = emptyList(),
        speechAnalyzer: (ClipEntity) -> SpeechAnalysisResult,
        voiceoverSynthesizer: (ClipEntity, String) -> Pair<String?, String>
    ): CloudAttemptOutcome {
        val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
        val tools = EditToolCatalog.buildOpenAiToolsJson()
        var totalSentBytes = 0L

        val systemPrompt = """
            你是 CueLens OpenFilm 风格对话式视频剪辑 Agent（必须认真查看附带的每个 clipId 关键帧拼图图片）。
            规则：
            1. 严格结合你从画面中看到的真实内容与用户口述生成字幕和动效，严禁脱离视频内容编造或套用无关模板。
            2. 支持全套剪辑与 Point-and-Ask 定点精修（timeline_cut / timeline_split / timeline_set_speed / timeline_set_transition / timeline_set_volume / motion_add / motion_clear_for_clip / sfx_add / voiceover_add / bgm_set / video_apply_lut / timeline_mark_stylized_beat 等）。
            3. 尊重 [USER_LOCKED] 标记：除非用户在定点编辑模式中明确选中该片段，否则不得更改锁定片段的入出点、倍速或转场。
            4. 每次调用工具须准确传入对应的 clipId。
        """.trimIndent()

        val userContent = buildMultimodalUserContent(
            workspace = workspace,
            instruction = instruction,
            contactSheets = contactSheets,
            extraFormatInstruction = "请先仔细观察拼图画面内容与真实语音听写，再通过 tool_calls 执行精准剪辑；若系统已写入时间轴双语字幕（subtitles_set_timed_cues），请勿再用单句覆盖。",
            transcripts = transcripts,
            hasRealTimedSubtitles = hasRealTimedSubtitles,
            targetClipId = targetClipId,
            playheadSourceMs = playheadSourceMs,
            soundHighlightsEnabled = config.soundHighlightEnabled
        )

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
        // 注入最近 4 条历史对话以实现 OpenFilm 多轮追问增量剪辑记忆
        chatHistory.takeLast(4).forEach { msg ->
            messages.put(
                JSONObject()
                    .put("role", if (msg.isUser) "user" else "assistant")
                    .put("content", msg.text.take(240))
            )
        }
        messages.put(JSONObject().put("role", "user").put("content", userContent))

        for (round in 0 until 5) {
            val payload = JSONObject()
                .put("model", config.model.trim())
                .put("temperature", 0.25)
                .put("messages", messages)
                .put("tools", tools)
                .put("tool_choice", "auto")
            val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
            totalSentBytes += bodyBytes.size

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 40_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            }
            conn.outputStream.use { it.write(bodyBytes) }

            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299 || raw.isBlank()) {
                return CloudAttemptOutcome(false, sentBytes = totalSentBytes, errorMessage = LiveDirectorVlmClient.extractHttpError(code, raw))
            }

            val choiceMsg = JSONObject(raw)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
            messages.put(choiceMsg)

            val toolCalls = choiceMsg.optJSONArray("tool_calls")
            if (toolCalls == null || toolCalls.length() == 0) {
                val content = choiceMsg.optString("content", "").trim()
                // 若第 0 轮模型未调用任何 tool，但直接输出了 JSON，交由 Tier2 或解析器接管
                if (round == 0 && workspace.steps.isEmpty()) {
                    val directApplied = runCatching {
                        applyVisionPlanJsonToWorkspace(content, workspace, speechAnalyzer, voiceoverSynthesizer)
                    }.getOrNull()
                    if (directApplied != null) {
                        return CloudAttemptOutcome(true, directApplied, totalSentBytes)
                    }
                    return CloudAttemptOutcome(false, sentBytes = totalSentBytes, errorMessage = "模型未返回 tool_calls")
                }
                return CloudAttemptOutcome(true, content.ifBlank { "已完成 AI 视觉工具调用剪辑" }, totalSentBytes)
            }

            for (i in 0 until toolCalls.length()) {
                val tc = toolCalls.getJSONObject(i)
                val callId = tc.optString("id", "call_$i")
                val fn = tc.getJSONObject("function")
                val name = fn.getString("name")
                val argsObj = runCatching { JSONObject(fn.optString("arguments", "{}")) }.getOrDefault(JSONObject())

                val toolResult = workspace.executeToolCall(
                    toolName = name,
                    args = argsObj,
                    speechAnalyzer = speechAnalyzer,
                    voiceoverSynthesizer = voiceoverSynthesizer
                )
                messages.put(
                    JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", callId)
                        .put("content", toolResult)
                )
            }
        }
        return CloudAttemptOutcome(true, "已完成多轮 AI 视觉工具协同剪辑", totalSentBytes)
    }

    /**
     * Tier 2：专门适配纯视觉/VLM 模型（如 glm-4v-flash 等不支持 tools 参数的端点），
     * 发送 2×3 关键帧拼图并请求结构化剪辑 JSON，再通过同一套 Tool Executor 落盘。
     */
    private fun runCloudVisionDirectPlan(
        workspace: MutableEditWorkspace,
        instruction: String,
        config: VlmConfig,
        contactSheets: Map<Long, String>,
        transcripts: Map<Long, String> = emptyMap(),
        hasRealTimedSubtitles: Boolean = false,
        speechAnalyzer: (ClipEntity) -> SpeechAnalysisResult,
        voiceoverSynthesizer: (ClipEntity, String) -> Pair<String?, String>
    ): CloudAttemptOutcome {
        val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
        val formatHint = """
            请仔细查看上面的视频关键帧拼图图片与真实语音听写内容，严格结合你在画面里实际看到的场景物体、人物动作与用户指令，返回严格 JSON（不要包含 ```json 代码块或额外解释文字）。
            若需写入字幕且原音频未提供逐句听写，请优先在 `subtitleCues` 数组中给出多段按时间轴切换的中英双语字幕：
            {
              "summary": "简短说明你看到了什么画面及采取的剪辑方案",
              "colorLut": "ORIGINAL|FILM_DAILY|CLEAN_PORTRAIT|CYBER_NIGHT|CAFE_WARM",
              "bgmTrack": "NONE|CAFE_LOFI|CITY_CHILL|CAMPUS_UPBEAT",
              "clips": [
                {
                  "clipId": 1,
                  "included": true,
                  "trimStartMs": 0,
                  "trimEndMs": 4000,
                  "sceneDescription": "你看到的真实画面简述(16字内)",
                  "subtitleCues": [
                    {"startMs": 0, "endMs": 3000, "zh": "第1句真实中文", "en": "Sentence 1 English"}
                  ],
                  "motionType": "NONE|TITLE_POP|PRICE_BADGE|QUOTE_CARD|CHAPTER_BAR",
                  "motionTitle": "若需动效卡填8字内短标题，否则空串",
                  "sfxType": "NONE|WHOOSH|POP|DING|HIT|SHIMMER|CLICK",
                  "voiceoverText": "仅当用户明确要求配音时填写中文旁白，否则空串"
                }
              ]
            }
        """.trimIndent()

        val userContent = buildMultimodalUserContent(
            workspace = workspace,
            instruction = instruction,
            contactSheets = contactSheets,
            extraFormatInstruction = formatHint,
            transcripts = transcripts,
            hasRealTimedSubtitles = hasRealTimedSubtitles,
            soundHighlightsEnabled = config.soundHighlightEnabled
        )
        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("temperature", 0.25)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject().put("role", "user").put("content", userContent)
                )
            )
        val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 40_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        conn.outputStream.use { it.write(bodyBytes) }

        val code = conn.responseCode
        val rawBody = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299 || rawBody.isBlank()) {
            return CloudAttemptOutcome(false, sentBytes = bodyBytes.size.toLong(), errorMessage = LiveDirectorVlmClient.extractHttpError(code, rawBody))
        }

        val content = LiveDirectorVlmClient.extractAssistantContent(rawBody)
        val appliedSummary = applyVisionPlanJsonToWorkspace(content, workspace, speechAnalyzer, voiceoverSynthesizer)
            ?: return CloudAttemptOutcome(
                false,
                sentBytes = bodyBytes.size.toLong(),
                errorMessage = "云端返回非预期 JSON（前30字：${content.take(30)}）"
            )
        return CloudAttemptOutcome(true, appliedSummary, bodyBytes.size.toLong())
    }

    /**
     * 纯 Kotlin 解析云端视觉看图 JSON 并驱动 `MutableEditWorkspace.executeToolCall`（可直接用于 JVM 单测）。
     */
    fun applyVisionPlanJsonToWorkspace(
        rawContent: String,
        workspace: MutableEditWorkspace,
        speechAnalyzer: (ClipEntity) -> SpeechAnalysisResult,
        voiceoverSynthesizer: (ClipEntity, String) -> Pair<String?, String>
    ): String? {
        val clean = LiveDirectorVlmClient.stripCodeFences(rawContent)
        val parsed = runCatching { LiveDirectorVlmClient.extractFirstJsonObject(clean) }.getOrNull() ?: return null
        val clipsArr = parsed.optJSONArray("clips") ?: return null
        if (clipsArr.length() == 0) return null

        workspace.executeToolCall("timeline_get", JSONObject(), speechAnalyzer, voiceoverSynthesizer)

        parsed.optString("colorLut", "").takeIf { it.isNotBlank() }?.let { lut ->
            workspace.executeToolCall(
                "video_apply_lut",
                JSONObject().put("preset", lut),
                speechAnalyzer,
                voiceoverSynthesizer
            )
        }
        parsed.optString("bgmTrack", "").takeIf { it.isNotBlank() }?.let { bgm ->
            workspace.executeToolCall(
                "bgm_set",
                JSONObject().put("bgmTrack", bgm),
                speechAnalyzer,
                voiceoverSynthesizer
            )
        }

        val reorderedIds = mutableListOf<Long>()
        var clearedOverlays = false

        for (i in 0 until clipsArr.length()) {
            val item = clipsArr.optJSONObject(i) ?: continue
            val cid = item.optLong("clipId", -1L)
            if (workspace.clips.none { it.id == cid }) continue
            reorderedIds.add(cid)

            val included = item.optBoolean("included", true)
            val sceneDesc = item.optString("sceneDescription", "AI 视觉精剪")
            if (!included) {
                workspace.executeToolCall(
                    "timeline_remove",
                    JSONObject().put("clipId", cid).put("reason", sceneDesc),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
                continue
            }

            if (item.has("trimStartMs") && item.has("trimEndMs")) {
                workspace.executeToolCall(
                    "timeline_cut",
                    JSONObject()
                        .put("clipId", cid)
                        .put("trimStartMs", item.optLong("trimStartMs", 0L))
                        .put("trimEndMs", item.optLong("trimEndMs", 4000L))
                        .put("reason", sceneDesc),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }

            val timedCuesArr = item.optJSONArray("subtitleCues")
            val hasAlreadyRealCues = workspace.subtitleCues.any { it.clipId == cid }
            if (timedCuesArr != null && timedCuesArr.length() > 0 && !hasAlreadyRealCues) {
                workspace.executeToolCall(
                    "subtitles_set_timed_cues",
                    JSONObject().put("clipId", cid).put("cues", timedCuesArr),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            } else if (!hasAlreadyRealCues) {
                val zh = item.optString("subtitleZh", "").trim()
                val en = item.optString("subtitleEn", "").trim()
                if (zh.isNotEmpty() || en.isNotEmpty()) {
                    workspace.executeToolCall(
                        "subtitles_set_bilingual",
                        JSONObject().put("clipId", cid).put("zh", zh).put("en", en),
                        speechAnalyzer,
                        voiceoverSynthesizer
                    )
                }
            }

            val motionType = item.optString("motionType", "NONE").uppercase(Locale.US)
            val motionTitle = item.optString("motionTitle", "").trim()
            if (motionType != "NONE" && motionTitle.isNotEmpty()) {
                if (!clearedOverlays) {
                    workspace.motions.clear()
                    workspace.sfxEvents.clear()
                    clearedOverlays = true
                }
                workspace.executeToolCall(
                    "motion_add",
                    JSONObject()
                        .put("clipId", cid)
                        .put("motionType", motionType)
                        .put("title", motionTitle)
                        .put("subtitle", sceneDesc.take(20))
                        .put("accentHex", "#2563EB"),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }

            val sfxType = item.optString("sfxType", "NONE").uppercase(Locale.US)
            if (sfxType != "NONE") {
                if (!clearedOverlays) {
                    workspace.motions.clear()
                    workspace.sfxEvents.clear()
                    clearedOverlays = true
                }
                workspace.executeToolCall(
                    "sfx_add",
                    JSONObject().put("clipId", cid).put("sfxType", sfxType).put("atOffsetMs", 120L),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }

            val voText = item.optString("voiceoverText", "").trim()
            if (voText.isNotEmpty()) {
                workspace.executeToolCall(
                    "voiceover_add",
                    JSONObject().put("clipId", cid).put("text", voText),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }
        }

        if (reorderedIds.size > 1) {
            workspace.executeToolCall(
                "timeline_reorder",
                JSONObject().put("clipIds", JSONArray(reorderedIds)),
                speechAnalyzer,
                voiceoverSynthesizer
            )
        }

        return parsed.optString("summary", "已根据视频画面关键帧完成 AI 剪辑与双语字幕生成").trim()
    }

    /**
     * 端侧确定性工具链执行器（无 Key 或云端不可用时运行）：
     * 诚实保留真实口述文案，绝不在无口述时编造“咖啡店”等固定假字幕。
     */
    fun runDeterministicToolChain(
        workspace: MutableEditWorkspace,
        instruction: String,
        speechAnalyzer: (ClipEntity) -> SpeechAnalysisResult,
        voiceoverSynthesizer: (ClipEntity, String) -> Pair<String?, String>,
        targetClipId: Long? = null,
        playheadSourceMs: Long? = null,
        /** 是否参考片段上的端侧声音高光打点（启发式）来取窗；总开关关闭时传 false。 */
        soundHighlightsEnabled: Boolean = true
    ): String {
        val text = instruction.trim()
        val directive = NarrativePlannerClient.parseDirectorDirective(text, workspace.project.targetDurationSec)
        val subtitleOnly = isSubtitleOnlyIntent(text)

        val wantFullPack = targetClipId == null && !subtitleOnly && (text.contains("全套") || text.contains("一键") || text.isBlank())
        val wantSpeechCut = wantFullPack || (!subtitleOnly && (text.contains("口播") || text.contains("停顿") || text.contains("气口") || text.contains("精剪") || text.contains("压到")))
        val wantBilingual = wantFullPack || subtitleOnly || text.contains("双语") || text.contains("英文") || text.contains("字幕")
        val wantMotion = wantFullPack || (!subtitleOnly && (text.contains("动效") || text.contains("标题") || text.contains("价格") || text.contains("包装")))
        val wantClearMotion = !subtitleOnly && (text.contains("去花字") || text.contains("去动效") || text.contains("清动效") || text.contains("清除标题"))
        val wantSplit = !subtitleOnly && (text.contains("一分为二") || text.contains("分割") || text.contains("切一刀"))
        val wantMuteOrVol = !subtitleOnly && (text.contains("静音") || text.contains("降噪") || text.contains("降音量") || text.contains("放大音量") || text.contains("原声"))
        val wantSfx = wantFullPack || (!subtitleOnly && (text.contains("音效") || text.contains("声效") || wantMotion))
        val wantVoiceover = !subtitleOnly && (text.contains("配音") || text.contains("旁白") || text.contains("解说"))
        val wantBgm = wantFullPack || (!subtitleOnly && (text.contains("配乐") || text.contains("音乐") || text.contains("卡点")))
        val wantSpeed = !subtitleOnly && (text.contains("加速") || text.contains("慢放") || text.contains("变速"))
        val wantTransition = wantFullPack || (!subtitleOnly && (text.contains("转场") || text.contains("闪白") || text.contains("淡入") || text.contains("叠化")))

        workspace.executeToolCall("timeline_get", JSONObject(), speechAnalyzer, voiceoverSynthesizer)

        if (!subtitleOnly) {
            val targetAspect = when {
                text.contains("9:16") || text.contains("竖屏") -> ExportAspectRatio.PORTRAIT_9_16
                text.contains("16:9") || text.contains("横屏") -> ExportAspectRatio.LANDSCAPE_16_9
                text.contains("1:1") || text.contains("方形") -> ExportAspectRatio.SQUARE_1_1
                text.contains("3:4") -> ExportAspectRatio.SOCIAL_3_4
                else -> null
            }
            if (targetAspect != null) {
                workspace.executeToolCall(
                    "export_set_aspect_ratio",
                    JSONObject().put("aspectRatio", targetAspect.name),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }
        }

        val wantLut = !subtitleOnly && (text.contains("胶片") || text.contains("暖调") || text.contains("夜景") || text.contains("赛博") || text.contains("人像") || text.contains("调色"))
        if (wantLut) {
            val targetLut = when {
                text.contains("赛博") || text.contains("夜景") -> ColorLutPreset.CYBER_NIGHT
                text.contains("人像") || text.contains("清透") -> ColorLutPreset.CLEAN_PORTRAIT
                text.contains("暖调") || text.contains("探店") -> ColorLutPreset.CAFE_WARM
                else -> ColorLutPreset.FILM_DAILY
            }
            workspace.executeToolCall(
                "video_apply_lut",
                JSONObject().put("preset", targetLut.name),
                speechAnalyzer,
                voiceoverSynthesizer
            )
        }
        if (wantBgm) {
            val targetBgm = when {
                text.contains("舒缓") || text.contains("旅行") -> BgmTrack.CITY_CHILL
                text.contains("活力") || text.contains("校园") || directive.fastPace -> BgmTrack.CAMPUS_UPBEAT
                workspace.activeBgm != BgmTrack.NONE -> workspace.activeBgm
                else -> BgmTrack.CAFE_LOFI
            }
            workspace.executeToolCall(
                "bgm_set",
                JSONObject().put("bgmTrack", targetBgm.name),
                speechAnalyzer,
                voiceoverSynthesizer
            )
        }

        if (wantMotion && targetClipId == null) workspace.motions.clear()
        if (wantSfx && targetClipId == null) workspace.sfxEvents.clear()

        val activeCount = workspace.clips.count { c ->
            val idx = c.timelineOrder
            val lowQ = c.sharpnessScore < 38 || c.stabilityScore < 42 || c.exposureScore < 35
            idx !in directive.excludeOrderIndices && !lowQ
        }.coerceAtLeast(1)
        val perBudgetMs = directive.targetDurationSec?.let { ((it * 1000L) / activeCount).coerceIn(1200L, 6000L) }

        val snapshotList = workspace.clips.toList()
        snapshotList.forEachIndexed { idx, clip ->
            if (targetClipId != null && clip.id != targetClipId) {
                return@forEachIndexed
            }
            if (wantClearMotion) {
                workspace.executeToolCall(
                    "motion_clear_for_clip",
                    JSONObject().put("clipId", clip.id),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }
            if (wantMuteOrVol) {
                val vol = when {
                    text.contains("静音") -> 0.0f
                    text.contains("放大") || text.contains("大声") -> 1.4f
                    else -> 0.35f
                }
                workspace.executeToolCall(
                    "timeline_set_volume",
                    JSONObject().put("clipId", clip.id).put("volumeGain", vol.toDouble()),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }
            if (wantSplit) {
                val splitAt = playheadSourceMs ?: ((clip.trimStartMs + (if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs)) / 2L)
                workspace.executeToolCall(
                    "timeline_split",
                    JSONObject().put("clipId", clip.id).put("splitAtSourceMs", splitAt),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }
            val lowQ = clip.sharpnessScore < 38 || clip.stabilityScore < 42 || clip.exposureScore < 35
            if (!subtitleOnly && targetClipId == null && (idx in directive.excludeOrderIndices || (lowQ && idx !in directive.keepOrderIndices))) {
                workspace.executeToolCall(
                    "timeline_remove",
                    JSONObject().put("clipId", clip.id).put("reason", if (lowQ) "端侧检测画质偏低" else "按指令移出"),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
                return@forEachIndexed
            }

            if (wantSpeechCut) {
                val speech = speechAnalyzer(clip)
                workspace.executeToolCall(
                    "audio_analyze_speech",
                    JSONObject().put("clipId", clip.id),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
                val safeDur = clip.durationMs.coerceAtLeast(1000L)
                var sMs = 0L
                var eMs = safeDur
                val bookmarks = com.cuelens.app.audio.AudioBeatDetector.decodeLongListJson(clip.bookmarksJson)
                // 端侧声音高光（启发式）仅用于无口述镜头的取窗参考；有口述时优先保护口播完整
                val soundAnchor = if (clip.voiceNote.isBlank()) {
                    SoundHighlightCodec.primaryHighlightForCut(clip, enabled = soundHighlightsEnabled)
                } else {
                    null
                }
                var cutReason = if (clip.voiceNote.isNotBlank()) "收紧口播前后静音停顿" else "裁除起手收手废帧"
                if (speech.speechEndMs - speech.speechStartMs in 900L until safeDur && clip.voiceNote.isNotBlank()) {
                    sMs = speech.speechStartMs
                    eMs = speech.speechEndMs
                } else if (soundAnchor != null && safeDur > 2500L) {
                    val span = (perBudgetMs ?: 3200L).coerceIn(1500L, safeDur)
                    val mid = soundAnchor.midpointMs.coerceIn(span / 2L, (safeDur - span / 2L).coerceAtLeast(span / 2L))
                    sMs = (mid - span / 2L).coerceIn(0L, (safeDur - span).coerceAtLeast(0L))
                    eMs = (sMs + span).coerceAtMost(safeDur)
                    cutReason = "[声音高光·启发式] 围绕声音高光「${soundAnchor.type.displayName}」取景"
                } else if (bookmarks.isNotEmpty() && safeDur > 2500L) {
                    val anchor = bookmarks.first().coerceIn(500L, safeDur - 500L)
                    val span = (perBudgetMs ?: 3200L).coerceIn(1500L, safeDur)
                    sMs = (anchor - span / 3L).coerceIn(0L, (safeDur - span).coerceAtLeast(0L))
                    eMs = (sMs + span).coerceAtMost(safeDur)
                } else if (perBudgetMs != null && perBudgetMs < safeDur - 200L) {
                    val snapped = VideoHighlightAnalyzer.snapDurationToBeat(
                        perBudgetMs,
                        workspace.activeBgm.beatIntervalMs,
                        safeDur
                    )
                    sMs = ((safeDur - snapped) / 2L).coerceAtLeast(0L)
                    eMs = (sMs + snapped).coerceAtMost(safeDur)
                } else if (safeDur > 2400L) {
                    sMs = 300L
                    eMs = safeDur - 300L
                }
                if (sMs != clip.trimStartMs || eMs != (if (clip.trimEndMs > 0) clip.trimEndMs else safeDur)) {
                    workspace.executeToolCall(
                        "timeline_cut",
                        JSONObject()
                            .put("clipId", clip.id)
                            .put("trimStartMs", sMs)
                            .put("trimEndMs", eMs)
                            .put("reason", cutReason),
                        speechAnalyzer,
                        voiceoverSynthesizer
                    )
                }
                if (clip.voiceNote.isNotBlank() || text.contains("口癖") || text.contains("删词")) {
                    workspace.executeToolCall(
                        "speech_trim_fillers",
                        JSONObject().put("clipId", clip.id),
                        speechAnalyzer,
                        voiceoverSynthesizer
                    )
                }
            }

            // 离线仅在未生成逐句时间轴字幕时，根据用户真实 voiceNote 补写字幕
            if (wantBilingual && workspace.subtitleCues.none { it.clipId == clip.id }) {
                val zh = clip.subtitleDraft.ifBlank { clip.voiceNote }.trim()
                if (zh.isNotEmpty()) {
                    val en = clip.subtitleEn.ifBlank { clip.voiceNote }
                    workspace.executeToolCall(
                        "subtitles_set_bilingual",
                        JSONObject().put("clipId", clip.id).put("zh", zh).put("en", en),
                        speechAnalyzer,
                        voiceoverSynthesizer
                    )
                }
            }

            if (wantMotion && clip.voiceNote.isNotBlank()) {
                val priceMatch = Regex("""(?:¥|￥)?\s*\d+(?:\.\d+)?\s*(?:元|块)""").find(clip.voiceNote)
                if (priceMatch != null) {
                    workspace.executeToolCall(
                        "motion_add",
                        JSONObject()
                            .put("clipId", clip.id)
                            .put("motionType", MotionType.PRICE_BADGE.name)
                            .put("title", "实测 ${priceMatch.value.replace(" ", "")}")
                            .put("subtitle", "需导出前核对")
                            .put("accentHex", "#D97706"),
                        speechAnalyzer,
                        voiceoverSynthesizer
                    )
                    if (wantSfx) {
                        workspace.executeToolCall(
                            "sfx_add",
                            JSONObject().put("clipId", clip.id).put("sfxType", SfxType.DING.name).put("atOffsetMs", 160L),
                            speechAnalyzer,
                            voiceoverSynthesizer
                        )
                    }
                } else {
                    workspace.executeToolCall(
                        "motion_add",
                        JSONObject()
                            .put("clipId", clip.id)
                            .put("motionType", MotionType.QUOTE_CARD.name)
                            .put("title", clip.voiceNote.take(12))
                            .put("subtitle", "现场真实场记")
                            .put("accentHex", "#2563EB"),
                        speechAnalyzer,
                        voiceoverSynthesizer
                    )
                    if (wantSfx) {
                        workspace.executeToolCall(
                            "sfx_add",
                            JSONObject().put("clipId", clip.id).put("sfxType", SfxType.POP.name).put("atOffsetMs", 180L),
                            speechAnalyzer,
                            voiceoverSynthesizer
                        )
                    }
                }
            }

            if (wantVoiceover && clip.voiceNote.isNotBlank()) {
                workspace.executeToolCall(
                    "voiceover_add",
                    JSONObject().put("clipId", clip.id).put("text", clip.voiceNote),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }

            if (wantSpeed) {
                val targetSpeed = when {
                    text.contains("慢放") && clip.shotType == com.cuelens.app.model.ShotType.CLOSE_UP.name -> 0.75f
                    text.contains("加速") && clip.shotType != com.cuelens.app.model.ShotType.TALKING.name -> 1.5f
                    clip.shotType == com.cuelens.app.model.ShotType.TRANSITION.name -> 1.5f
                    else -> 1.0f
                }
                if (targetSpeed != 1.0f) {
                    workspace.executeToolCall(
                        "timeline_set_speed",
                        JSONObject().put("clipId", clip.id).put("speed", targetSpeed.toDouble()),
                        speechAnalyzer,
                        voiceoverSynthesizer
                    )
                }
            }

            if (wantTransition && idx > 0) {
                val tr = when {
                    text.contains("闪白") -> ClipTransition.FLASH_WHITE
                    text.contains("淡入") -> ClipTransition.FADE_BLACK
                    else -> ClipTransition.CROSS_DISSOLVE
                }
                workspace.executeToolCall(
                    "timeline_set_transition",
                    JSONObject().put("clipId", clip.id).put("transitionType", tr.name),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }
        }

        return "已运行本地端侧工具链 (${workspace.steps.size} 步；仅基于真实口述与画质分析，未编造字幕)"
    }

    /**
     * 整片离线编排的端侧小模型叙事规划入口：
     * 先用现有 [NarrativePlannerClient.buildOfflineRulePlan] 生成规则底稿（裁剪窗口与事实来源），
     * 再交给 [EdgeNarrativePlanner.planDraft] 尝试端侧小模型；不可用/校验失败时自动回退规则底稿。
     */
    suspend fun planEdgeNarrativeForOffline(
        context: Context,
        project: ProjectEntity,
        clips: List<ClipEntity>,
        editInstruction: String,
        config: VlmConfig,
        edgeProvider: EdgeNarrativeProvider? = null
    ): EdgeNarrativeDraft {
        val style = NarrativeStyle.fromNameSafe(project.narrativeStyle)
        val bgm = BgmTrack.fromNameSafe(project.bgmTrack)
        val baseline = NarrativePlannerClient.buildOfflineRulePlan(
            project = project,
            clips = clips,
            editInstruction = editInstruction,
            style = style,
            bgmTrack = bgm,
            targetDurationSec = project.targetDurationSec,
            fallbackReason = "端侧规则离线编排",
            useSoundHighlights = config.soundHighlightEnabled
        )
        val request = EdgeNarrativePlanner.buildRequest(
            project = project,
            clips = clips,
            editInstruction = editInstruction,
            style = style,
            bgmLabel = bgm.displayName,
            targetDurationSec = project.targetDurationSec,
            facts = NarrativePlannerClient.extractFactsFromNotes(clips)
        )
        val provider = edgeProvider ?: EdgeNarrativeAndroid.provider(context, config)
        return EdgeNarrativePlanner.planDraft(request, baseline, provider)
    }

    /**
     * 仅当 [EdgeNarrativeDraft.usedEdgeModel] 为 true 时把端侧小模型的叙事决策应用到编辑工作台（纯 Kotlin，可单测）：
     * - 字幕文案：对已保留、尚无逐句时间轴字幕的镜头写入模型改写后的单句字幕（不覆盖真实听写）；
     * - 排除：按模型分镜把 included=false 的片段移出（用户锁定片段由工具链自动保护）；
     * - 顺序：按模型分镜顺序重排（未出现在分镜中的片段排在最后）；
     * - 入出点毫秒窗口沿用端侧规则底稿 / 确定性工具链结果，不采用小模型的毫秒算术；
     * - 口播要点仅作为方案草稿展示，不自动合成语音。
     * 返回实际执行的工具步数；回退草稿不触碰工作台并返回 0。
     */
    fun applyEdgeNarrativeDraftToWorkspace(
        draft: EdgeNarrativeDraft,
        workspace: MutableEditWorkspace,
        speechAnalyzer: (ClipEntity) -> SpeechAnalysisResult,
        voiceoverSynthesizer: (ClipEntity, String) -> Pair<String?, String>
    ): Int {
        if (!draft.usedEdgeModel) return 0
        workspace.executeToolCall("timeline_get", JSONObject(), speechAnalyzer, voiceoverSynthesizer)
        val before = workspace.steps.size
        val ordered = draft.plan.storyboard.sortedBy { it.orderIndex }
        ordered.filter { it.included }.forEach { item ->
            val clip = workspace.clips.firstOrNull { it.id == item.clipId } ?: return@forEach
            if (item.subtitle.isNotBlank() && workspace.subtitleCues.none { it.clipId == clip.id }) {
                workspace.executeToolCall(
                    "subtitles_set_bilingual",
                    JSONObject()
                        .put("clipId", clip.id)
                        .put("zh", item.subtitle)
                        .put("en", clip.subtitleEn.ifBlank { clip.voiceNote }),
                    speechAnalyzer,
                    voiceoverSynthesizer
                )
            }
        }
        ordered.filter { !it.included }.forEach { item ->
            val clip = workspace.clips.firstOrNull { it.id == item.clipId } ?: return@forEach
            workspace.executeToolCall(
                "timeline_remove",
                JSONObject()
                    .put("clipId", clip.id)
                    .put("reason", "[端侧小模型] ${item.role}：${item.purpose}".take(40)),
                speechAnalyzer,
                voiceoverSynthesizer
            )
        }
        val storyboardIds = ordered.map { it.clipId }
        val currentIds = workspace.clips.map { it.id }
        val targetIds = storyboardIds.filter { it in currentIds } + currentIds.filter { it !in storyboardIds }
        if (targetIds.size > 1 && targetIds != currentIds) {
            workspace.executeToolCall(
                "timeline_reorder",
                JSONObject().put("clipIds", JSONArray(targetIds)),
                speechAnalyzer,
                voiceoverSynthesizer
            )
        }
        return workspace.steps.size - before
    }
}
