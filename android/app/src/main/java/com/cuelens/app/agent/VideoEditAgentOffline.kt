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


/**
 * 离线端侧确定性工具链与端侧小模型叙事草稿规划（由 [VideoEditAgent] 委托调用，保持对外 API 100% 兼容）。
 */
internal object VideoEditAgentOffline {
    /**
     * 端侧确定性工具链执行器（无 Key 或云端不可用时运行）：
     * 诚实保留真实口述文案，绝不在无口述时编造“咖啡店”等固定假字幕。
     */
    internal fun runDeterministicToolChain(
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
        val subtitleOnly = VideoEditAgent.isSubtitleOnlyIntent(text)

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
    internal suspend fun planEdgeNarrativeForOffline(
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
    internal fun applyEdgeNarrativeDraftToWorkspace(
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
