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

