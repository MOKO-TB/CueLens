package com.cuelens.app.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cuelens.app.agent.VideoEditAgent
import com.cuelens.app.audio.AdaptiveBgmSynth
import com.cuelens.app.audio.AmbienceBedSynth
import com.cuelens.app.audio.AmbienceBedType
import com.cuelens.app.audio.AudioBeatDetector
import com.cuelens.app.audio.AudioSpeechAnalyzer
import com.cuelens.app.autotag.VoiceAutoTagEngine
import com.cuelens.app.besttake.BestTakeEngine
import com.cuelens.app.shotlist.SharedShotListPlan
import com.cuelens.app.besttake.BestTakeReport
import com.cuelens.app.branding.ExportBrandingConfig
import com.cuelens.app.bundle.ProjectBundleManager
import com.cuelens.app.history.HistorySummaryItem
import com.cuelens.app.history.TimelineHistoryStack
import com.cuelens.app.jumpcut.JumpCutConfig
import com.cuelens.app.jumpcut.JumpCutEngine
import com.cuelens.app.jumpcut.JumpCutProjectSummary
import com.cuelens.app.preset.RecipePreset
import com.cuelens.app.preset.RecipePresetCodec
import com.cuelens.app.reframe.ReframeFocusSample
import com.cuelens.app.reframe.ReframeMode
import com.cuelens.app.reframe.SmartReframeEngine
import com.cuelens.app.stats.ShootingStatsEngine
import com.cuelens.app.stats.ShootingStatsReport
import com.cuelens.app.storydoc.AdaptiveBgmMood
import com.cuelens.app.storydoc.StoryDocEngine
import com.cuelens.app.storydoc.StoryDocPlan
import com.cuelens.app.audio.EdgeAsrModelManager
import com.cuelens.app.audio.EdgeOfflineAsrEngine
import com.cuelens.app.audio.VideoAudioExtractor
import com.cuelens.app.audio.VoiceCueManager
import com.cuelens.app.audio.WordTranscriptEngine
import com.cuelens.app.cloud.CreativeScriptGenerator
import com.cuelens.app.cloud.DemoProjectInstaller
import com.cuelens.app.cloud.GalleryMediaPublisher
import com.cuelens.app.cloud.LiveDirectorVlmClient
import com.cuelens.app.cloud.LocalTimelineExporter
import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.edge.narrative.EdgeNarrativeAndroid
import com.cuelens.app.edge.narrative.EdgeNarrativeDraft
import com.cuelens.app.cloud.OtioProjectExporter
import com.cuelens.app.cloud.PhotoMotionClipRenderer
import com.cuelens.app.cloud.RouteInterstitialRenderer
import com.cuelens.app.travelogue.TravelogueEngineInfo
import com.cuelens.app.travelogue.TraveloguePlan
import com.cuelens.app.travelogue.TraveloguePlanner
import com.cuelens.app.travelogue.TravelogueTheme
import com.cuelens.app.perspective.ContributorSummary
import com.cuelens.app.perspective.PerspectiveEngineInfo
import com.cuelens.app.perspective.PerspectivePlanner
import com.cuelens.app.cloud.PublishPackGenerator
import com.cuelens.app.cloud.SubtitleExporter
import com.cuelens.app.cloud.TelemetryCsvExporter
import com.cuelens.app.cloud.ChapterTitleClient
import com.cuelens.app.cloud.StanceVersionCloudClient
import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.CueRepository
import com.cuelens.app.data.FeedbackPanelPreferences
import com.cuelens.app.data.FeedbackPanelFileExporter
import com.cuelens.app.data.AiTransparencyFileExporter
import com.cuelens.app.data.CreationReceiptFileExporter
import com.cuelens.app.data.ExportReceiptStore
import com.cuelens.app.data.FeedbackPreferences
import com.cuelens.app.data.StyleDnaPreferences
import com.cuelens.app.styledna.StyleDnaEngineInfo
import com.cuelens.app.styledna.StyleDnaObservation
import com.cuelens.app.styledna.StyleDnaOverrides
import com.cuelens.app.styledna.StyleDnaProfile
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.LocalDataCategory
import com.cuelens.app.data.LocalDataInventory
import com.cuelens.app.data.LocalDataWipeResult
import com.cuelens.app.data.LocalDataWiper
import com.cuelens.app.storage.RecycleBinManager
import com.cuelens.app.storage.RecycledClipItem
import com.cuelens.app.storage.StorageHealthEngine
import com.cuelens.app.storage.StorageHealthReport
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.edge.EdgeFacePrivacyEngine
import com.cuelens.app.edge.EdgeSensitiveRegionEngine
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import com.cuelens.app.edge.semantic.MobileClipKeyframeExtractor
import com.cuelens.app.edge.semantic.SemanticAlbumServices
import com.cuelens.app.edge.vision.EdgeVisionAndroidLoader
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.ChapterDecodeResult
import com.cuelens.app.edge.ChapterEditor
import com.cuelens.app.edge.ChapterPlannerEngine
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.edge.ShotGapEngine
import com.cuelens.app.edge.StoryArcEngine
import com.cuelens.app.export.BatchExportLogic
import com.cuelens.app.export.BatchExportLogic.BatchExportState
import com.cuelens.app.export.BatchExportLogic.BatchPhase
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactRecord
import com.cuelens.app.fact.FactVerdict
import com.cuelens.app.feedback.AnonymousContextBuilder
import com.cuelens.app.feedback.ComparisonRecord
import com.cuelens.app.feedback.FeedbackInvitePolicy
import com.cuelens.app.feedback.FeedbackPanelSnapshot
import com.cuelens.app.feedback.FeedbackPanelStore
import com.cuelens.app.feedback.TrialFeedbackInput
import com.cuelens.app.highlight.SoundEventType
import com.cuelens.app.highlight.SoundHighlightAnalyzer
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.highlight.SoundHighlightEvent
import com.cuelens.app.highlight.TimelineSoundHighlight
import com.cuelens.app.highlight.formatEventTime
import com.cuelens.app.multicam.MulticamAlignEstimate
import com.cuelens.app.multicam.MulticamAlignerConfig
import com.cuelens.app.multicam.MulticamAlignmentStatus
import com.cuelens.app.multicam.MulticamAudioAligner
import com.cuelens.app.multicam.MulticamAudioExtractor
import com.cuelens.app.multicam.MulticamAutoInput
import com.cuelens.app.multicam.MulticamCameraPreference
import com.cuelens.app.multicam.MulticamCodec
import com.cuelens.app.multicam.MulticamCutPlanner
import com.cuelens.app.multicam.MulticamEngineInfo
import com.cuelens.app.multicam.MulticamProjectState
import com.cuelens.app.multicam.MulticamSuggestionResult
import com.cuelens.app.multicam.buildCameraLabels
import com.cuelens.app.multicam.formatOffsetSeconds
import com.cuelens.app.multicam.formatTimelineTime
import com.cuelens.app.privacy.CloudDataFlowCatalog
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.receipt.CreationReceipt
import com.cuelens.app.receipt.CreationReceiptBuilder
import com.cuelens.app.receipt.LinkedExportInfo
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.transparency.AiTransparencyReport
import com.cuelens.app.model.AgentChatMessage
import com.cuelens.app.model.AgentToolStep
import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ChapterClipInput
import com.cuelens.app.model.ChapterPlan
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.model.ClipTranscript
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.CoverCandidate
import com.cuelens.app.model.CreativeFrameStyle
import com.cuelens.app.model.DirectorCutDiff
import com.cuelens.app.model.DirectorNote
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.ExportStatus
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.GapRadarState
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.LanRelayState
import com.cuelens.app.model.LiveDirectorHint
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.MemoryCluster
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.PublishCopyPack
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.PublishPlatform
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.SensitiveCategory
import com.cuelens.app.model.SfxType
import com.cuelens.app.model.SharingScope
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryArcClipInput
import com.cuelens.app.model.StoryArcFactInput
import com.cuelens.app.model.StoryArcInput
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.model.StoryArcSlotInput
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.model.TimeCapsuleDraftEdit
import com.cuelens.app.model.TimeCapsuleLaunchAction
import com.cuelens.app.model.TimelineDiagnosticIssue
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.model.WordToken
import com.cuelens.app.stance.StanceExtractor
import com.cuelens.app.stance.StanceInputMapper
import com.cuelens.app.stance.StanceReport
import com.cuelens.app.stance.StanceVersionPlan
import com.cuelens.app.stance.StanceVersionPlanner
import com.cuelens.app.stance.StanceVersionRole
import com.cuelens.app.stance.VersionBasisSource
import com.cuelens.app.sync.LanRelayController
import com.cuelens.app.sync.LanRelayTransport
import com.cuelens.app.sync.RelayClipMetadata
import com.cuelens.app.ui.components.PrivacyAccessType
import com.cuelens.app.ui.components.PrivacyConsentStore
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import com.cuelens.app.widget.CueLensWidgetUpdater
import com.cuelens.app.widget.WidgetSnapshotFactory
import com.cuelens.app.widget.WidgetSnapshotInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.hypot


internal fun MainViewModel.startLanReceiverImpl() {
        val app = getApplication<Application>()
        val destDir = File(app.filesDir, "clips")
        lanRelayController.startReceiver(
            destDir = destDir,
            onClipReceived = { meta, file, elapsedMs ->
                viewModelScope.launch {
                    var targetId = _activeProjectId.value
                    if (targetId == null) {
                        targetId = repository.createProject(
                            title = meta.projectTitle.ifBlank { "平板接力粗剪" },
                            template = SceneTemplate.CUSTOM,
                            customIntent = meta.userIntent.ifBlank { "手机随拍后通过局域网直传至平板精剪" }
                        )
                        _activeProjectId.value = targetId
                    }
                    repository.updateProjectAspectRatio(targetId, ExportAspectRatio.fromNameSafe(meta.aspectRatio))
                    repository.updateProjectColorLut(targetId, ColorLutPreset.fromNameSafe(meta.colorLut))
                    repository.updateProjectBgm(targetId, BgmTrack.fromNameSafe(meta.bgmTrack))
                    repository.updateProjectStyle(targetId, NarrativeStyle.fromNameSafe(meta.narrativeStyle))
                    val clipId = repository.saveRelayedClip(
                        projectId = targetId,
                        filePath = file.absolutePath,
                        durationMs = meta.durationMs,
                        shotType = ShotType.fromNameSafe(meta.shotType),
                        sharpness = meta.sharpnessScore,
                        exposure = meta.exposureScore,
                        stability = meta.stabilityScore,
                        voiceNote = meta.voiceNote
                    )
                    repository.updateClipContributorTag(clipId, "同行伙伴机位")
                    if (meta.trimEndMs > meta.trimStartMs) {
                        repository.updateClipTrim(clipId, meta.trimStartMs, meta.trimEndMs)
                    }
                    if (meta.speed != 1.0f) {
                        repository.updateClipSpeed(clipId, meta.speed)
                    }
                    if (meta.transitionType != "NONE") {
                        repository.updateClipTransition(clipId, ClipTransition.fromNameSafe(meta.transitionType))
                    }
                    if (meta.volumeGain != 1.0f) {
                        repository.updateClipVolume(clipId, meta.volumeGain)
                    }
                    if (meta.subtitleDraft.isNotBlank() || meta.subtitleEn.isNotBlank()) {
                        repository.updateClipBilingualSubtitle(clipId, meta.subtitleDraft, meta.subtitleEn)
                    }
                    if (meta.bookmarksJson.isNotBlank()) {
                        repository.updateClipBookmarks(clipId, meta.bookmarksJson)
                    }
                    if (meta.subtitleCuesJson.isNotBlank()) {
                        val cues = runCatching {
                            val arr = JSONArray(meta.subtitleCuesJson)
                            (0 until arr.length()).mapNotNull { i ->
                                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                                SubtitleCueEntity(
                                    projectId = targetId,
                                    clipId = clipId,
                                    startMs = o.optLong("startMs", 0L),
                                    endMs = o.optLong("endMs", 1500L),
                                    textZh = o.optString("textZh", ""),
                                    textEn = o.optString("textEn", "")
                                )
                            }
                        }.getOrDefault(emptyList())
                        if (cues.isNotEmpty()) {
                            repository.replaceSubtitleCuesForClip(targetId, clipId, cues)
                        }
                    }
                    enrichClipInBackground(targetId, clipId, file.absolutePath, meta.durationMs, meta.voiceNote)
                    _selectedPreviewClipId.value = clipId
                    val speedMbps = ((file.length() * 8.0 / 1_000_000.0) / (elapsedMs.coerceAtLeast(1L) / 1000.0)).toFloat()
                    repository.recordTelemetry(
                        projectId = targetId,
                        taskType = "LAN_RELAY_RX",
                        engineLabel = "NSD+HTTP LAN Direct",
                        rawVideoBytes = file.length(),
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = elapsedMs,
                        cloudLatencyMs = 0L,
                        toolStepsCount = 1,
                        note = "接收 ${meta.fileName} (${file.length() / 1024}KB)"
                    )
                    _lanRelayState.value = _lanRelayState.value.copy(
                        statusMessage = "已接收手机素材「${meta.fileName}」并自动入库（标记为同行伙伴机位），可切到平板剪辑台查看，或在「多机位自动对齐」中做端侧音频对齐",
                        lastTransferSpeedMbps = speedMbps
                    )
                }
            },
            onStarted = { ip, port ->
                _lanRelayState.value = _lanRelayState.value.copy(
                    isReceiving = true,
                    localAddress = "$ip:$port",
                    statusMessage = "平板接收服务已就绪：$ip:$port（已广播 _cuelens._tcp.）"
                )
            },
            onError = { msg ->
                _lanRelayState.value = _lanRelayState.value.copy(
                    isReceiving = false,
                    statusMessage = "启动接收服务异常：$msg"
                )
            }
        )
    }


internal fun MainViewModel.startLanDiscoveryImpl() {
        _lanRelayState.value = _lanRelayState.value.copy(
            statusMessage = "正在搜索同一 Wi-Fi 下的 CueLens 设备..."
        )
        lanRelayController.startDiscovery { peers ->
            _lanRelayState.value = _lanRelayState.value.copy(
                discoveredPeers = peers,
                statusMessage = if (peers.isEmpty()) "暂未发现广播端，也可直接输入平板 IP:端口" else "发现 ${peers.size} 台设备"
            )
        }
    }


internal fun MainViewModel.stopLanRelayImpl() {
        lanRelayController.release()
        _lanRelayState.value = LanRelayState(statusMessage = "已关闭局域网拍剪接力")
    }


internal fun MainViewModel.pushActiveProjectToPeerImpl(host: String, port: Int) {
        val clips = activeClips.value
        val project = activeProject.value
        val projectTitle = project?.title ?: "随拍接力"
        val pid = _activeProjectId.value ?: 0L
        val allCues = activeSubtitleCues.value.groupBy { it.clipId }
        if (clips.isEmpty()) {
            _lanRelayState.value = _lanRelayState.value.copy(statusMessage = "当前项目暂无可推送的视频片段")
            return
        }
        viewModelScope.launch {
            _lanRelayState.value = _lanRelayState.value.copy(statusMessage = "正在推流 ${clips.size} 段原片与工程元数据到 $host:$port ...")
            var okCount = 0
            var totalBytes = 0L
            var totalMs = 0L
            var lastMsg = ""
            var lastSpeed = 0f

            withContext(Dispatchers.IO) {
                clips.forEach { clip ->
                    val f = File(clip.filePath)
                    if (f.exists() && f.length() > 0L) {
                        val cuesArr = JSONArray().apply {
                            allCues[clip.id].orEmpty().forEach { cue ->
                                put(
                                    JSONObject()
                                        .put("startMs", cue.startMs)
                                        .put("endMs", cue.endMs)
                                        .put("textZh", cue.textZh)
                                        .put("textEn", cue.textEn)
                                )
                            }
                        }
                        val meta = RelayClipMetadata(
                            projectTitle = projectTitle,
                            durationMs = clip.durationMs,
                            shotType = clip.shotType,
                            sharpnessScore = clip.sharpnessScore,
                            exposureScore = clip.exposureScore,
                            stabilityScore = clip.stabilityScore,
                            voiceNote = clip.voiceNote,
                            fileName = f.name,
                            trimStartMs = clip.trimStartMs,
                            trimEndMs = clip.trimEndMs,
                            speed = clip.speed,
                            transitionType = clip.transitionType,
                            volumeGain = clip.volumeGain,
                            subtitleDraft = clip.subtitleDraft,
                            subtitleEn = clip.subtitleEn,
                            visualTags = clip.visualTags,
                            bookmarksJson = clip.bookmarksJson,
                            subtitleCuesJson = cuesArr.toString(),
                            aspectRatio = project?.aspectRatio ?: "ORIGINAL",
                            colorLut = project?.colorLut ?: "ORIGINAL",
                            bgmTrack = project?.bgmTrack ?: "CAFE_LOFI",
                            narrativeStyle = project?.narrativeStyle ?: "GUIDE",
                            userIntent = project?.userIntent.orEmpty()
                        )
                        val res = LanRelayTransport.sendClipToHost(host, port, f, meta)
                        lastMsg = res.message
                        if (res.success) {
                            okCount++
                            totalBytes += res.bytesSent
                            totalMs += res.elapsedMs
                            lastSpeed = res.speedMbps
                        }
                    }
                }
            }
            if (okCount > 0) {
                repository.recordTelemetry(
                    projectId = pid,
                    taskType = "LAN_RELAY_TX",
                    engineLabel = "NSD+HTTP LAN Direct",
                    rawVideoBytes = totalBytes,
                    cloudPayloadBytes = 0L,
                    edgeLatencyMs = totalMs,
                    cloudLatencyMs = 0L,
                    toolStepsCount = okCount,
                    note = "推流 $okCount 段原片至 $host:$port"
                )
            }
            _lanRelayState.value = _lanRelayState.value.copy(
                statusMessage = if (okCount > 0) "已直传 $okCount 段原片到平板（$lastMsg）" else lastMsg.ifBlank { "推送失败，请确认平板接收端地址" },
                lastTransferSpeedMbps = lastSpeed
            )
        }
    }


internal fun MainViewModel.exportActiveProjectBundleImpl() {
        val project = activeProject.value ?: run {
            _bundleMessage.value = "请先选择一个工程再导出工程包"
            return
        }
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                _bundleMessage.value = "正在打包「${project.title}」…"
                val snapshot = withContext(Dispatchers.IO) {
                    repository.exportProjectDataSnapshot(project.id)?.copy(
                        recipePresets = _recipePresets.value.filter { !it.id.startsWith("builtin_") }
                    )
                } ?: throw IllegalStateException("工程数据不存在")
                val result = ProjectBundleManager.exportBundle(app, snapshot, includeMedia = true)
                _lastBundlePath.value = result.filePath
                val mb = result.byteSize / (1024.0 * 1024.0)
                _bundleMessage.value = "已导出工程包（${"%.2f".format(mb)} MB · ${result.manifest.counts.clips} 镜 · 含 SHA-256 校验）：${File(result.filePath).name}"
            } catch (e: Exception) {
                _bundleMessage.value = "导出工程包失败：${e.message ?: "请重试"}"
            }
        }
    }


internal fun MainViewModel.importProjectBundleImpl(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                _bundleMessage.value = "正在校验并导入工程包…"
                val verified = ProjectBundleManager.readAndVerifyBundle(app, uri)
                if (verified.snapshot.recipePresets.isNotEmpty()) {
                    val existing = _recipePresets.value.filter { !it.id.startsWith("builtin_") }
                    val merged = (existing + verified.snapshot.recipePresets).distinctBy { it.id }
                    extraPrefs.edit().putString("recipe_presets_json", RecipePresetCodec.encodeList(merged)).apply()
                    _recipePresets.value = RecipePresetCodec.BUILT_IN + merged
                }
                val result = withContext(Dispatchers.IO) { repository.importProjectFromBundle(verified) }
                selectProject(result.newProjectId, CueTab.PROJECTS)
                val missingHint = if (result.missingMediaCount > 0) "（${result.missingMediaCount} 个媒体文件未在包内）" else ""
                _bundleMessage.value = "已导入「${result.projectTitle}」：${result.counts.clips} 条素材 · 已恢复 ${result.restoredMediaCount} 个媒体$missingHint"
            } catch (e: Exception) {
                _bundleMessage.value = "导入工程包失败：${e.message ?: "文件损坏或格式不匹配"}"
            }
        }
    }


internal fun MainViewModel.saveCurrentAsRecipePresetImpl() {
        val project = activeProject.value ?: return
        val newPreset = RecipePreset(
            id = "user_${System.currentTimeMillis()}",
            name = "${project.title.take(6)}配方",
            colorLut = project.colorLut,
            subtitleStyle = project.subtitleStyle,
            bgmTrack = project.bgmTrack,
            aspectRatio = project.aspectRatio,
            ambienceType = _ambienceType.value.name,
            progressBarEnabled = _brandingConfig.value.progressBarEnabled
        )
        val customOnly = _recipePresets.value.filter { !it.id.startsWith("builtin_") } + newPreset
        extraPrefs.edit().putString("recipe_presets_json", RecipePresetCodec.encodeList(customOnly)).apply()
        _recipePresets.value = RecipePresetCodec.BUILT_IN + customOnly
        _storyDocMessage.value = "已保存剪辑配方「${newPreset.name}」"
    }


internal fun MainViewModel.applyRecipePresetImpl(preset: RecipePreset) {
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            runCatching { ColorLutPreset.valueOf(preset.colorLut) }.getOrNull()?.let { repository.updateProjectColorLut(projectId, it) }
            runCatching { SubtitleStylePreset.valueOf(preset.subtitleStyle) }.getOrNull()?.let { repository.updateProjectSubtitleStyle(projectId, it) }
            runCatching { BgmTrack.valueOf(preset.bgmTrack) }.getOrNull()?.let { repository.updateProjectBgm(projectId, it) }
            runCatching { ExportAspectRatio.valueOf(preset.aspectRatio) }.getOrNull()?.let { repository.updateProjectAspectRatio(projectId, it) }
            runCatching { AmbienceBedType.valueOf(preset.ambienceType) }.getOrNull()?.let { ambType ->
                selectAmbienceBed(ambType)
            }
            updateBrandingConfig(_brandingConfig.value.copy(progressBarEnabled = preset.progressBarEnabled))
            _previewRevision.value += 1
            _storyDocMessage.value = "已套用剪辑配方「${preset.name}」"
        }
    }


internal fun MainViewModel.enrichClipInBackground(projectId: Long, clipId: Long, filePath: String, durationMs: Long, initialVoiceNote: String) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(filePath)
            if (!file.exists()) return@launch

            if (projectId <= 0L) {
                runCatching {
                    val bars = AudioBeatDetector.extractWaveformBars(file, barCount = 32)
                    repository.updateClipWaveform(clipId, AudioBeatDetector.encodeFloatListJson(bars))
                }
                return@launch
            }

            // 任务卡 01：先登记后台任务代次与用户修改版本快照；波形 / 视觉标签改为按列 + 校验归属项目的条件更新，
            // 不再整行回写，所以与用户手改场记/字幕/裁剪交错时不会把旧快照覆盖回去。
            val token = repository.beginBackgroundAnalysis(projectId, clipId)

            runCatching {
                val bars = AudioBeatDetector.extractWaveformBars(file, barCount = 32)
                repository.updateClipWaveformIfOwned(projectId, clipId, AudioBeatDetector.encodeFloatListJson(bars))
            }

            val profile = EdgeVisualSemanticEngine.analyzeClipVisuals(filePath, durationMs, EdgeVisionAndroidLoader.from(app))
            if (profile != null) {
                repository.updateClipVisualSemanticsIfOwned(
                    projectId = projectId,
                    clipId = clipId,
                    tagsCsv = profile.tags.joinToString(","),
                    embeddingCsv = EdgeVisualSemanticEngine.encodeEmbeddingCsv(profile.embedding)
                )
            }
            // 可插拔 MobileCLIP 语义索引：仅当后端启用（资产校验通过且注入了端侧推理运行时）时抽关键帧并缓存 512 维向量；
            // 当前构建默认未启用（回退 24 维特征），此分支不执行、不产生额外耗时
            runCatching {
                val semanticService = SemanticAlbumServices.service(app)
                if (semanticService.isNeuralActive()) {
                    val stub = ClipEntity(
                        id = clipId,
                        projectId = projectId,
                        filePath = filePath,
                        durationMs = durationMs,
                        shotType = "",
                        sharpnessScore = 0,
                        exposureScore = 0,
                        stabilityScore = 0,
                        engineTag = ""
                    )
                    MobileClipKeyframeExtractor.indexClipIfActive(semanticService, stub)
                }
            }

            if (initialVoiceNote.isBlank() && EdgeAsrModelManager.getInstalledModel(app) != null) {
                // 已有逐句字幕（用户手改 / 局域网接力回传）时不再自动听写，避免任何覆盖。
                val existingCues = runCatching { repository.getSubtitleCuesForClip(clipId) }.getOrDefault(emptyList())
                val clipNow = runCatching { repository.getClip(clipId) }.getOrNull()
                if (clipNow == null || clipNow.projectId != projectId || existingCues.isNotEmpty()) return@launch

                val extracted = VideoAudioExtractor.extractClipAudioToWav(app, filePath, 0L, durationMs)
                if (extracted != null && extracted.hasAudibleAudio) {
                    val asrRes = EdgeOfflineAsrEngine.transcribePcm16k(
                        context = app,
                        pcm16k = extracted.mono16kSamples,
                        clipStartOffsetMs = 0L,
                        clipDurationMs = durationMs
                    )
                    if (asrRes != null && asrRes.cues.isNotEmpty()) {
                        val fullText = asrRes.cues.joinToString("，") { it.textZh.trim() }.trim()
                        val cues = asrRes.cues.map { seg ->
                            com.cuelens.app.edit.TranscriptionSuggestionCue(
                                startMs = seg.startMs,
                                endMs = seg.endMs,
                                textZh = seg.textZh,
                                textEn = seg.textEn
                            )
                        }
                        if (fullText.isNotEmpty() || cues.any { it.textZh.isNotBlank() || it.textEn.isNotBlank() }) {
                            // 提交时再次校验项目 / 素材 / 任务代次 / 用户修改版本：
                            // - 用户已手改或清空场记/字幕 → 仅保存为可选建议（Suggested），不覆盖任何内容；
                            // - 素材/项目缺失或已有更新任务 → 丢弃；
                            // - 校验通过 → 场记 + 字幕时间轴 + 事实重建 + 账本裁剪在同一事务内提交，失败整体回滚。
                            val outcome = repository.commitAutoTranscription(
                                token = token,
                                payload = com.cuelens.app.data.EditCommitOrchestrator.AutoTranscriptionPayload(fullText, cues)
                            )
                            if (outcome is com.cuelens.app.data.EditCommitOrchestrator.AutoTranscriptionCommitOutcome.Suggested) {
                                refreshPendingAutoSuggestions(projectId)
                            }
                        }
                    }
                    runCatching { extracted.wavFile.delete() }
                }
            }
        }
    }


internal fun MainViewModel.runOneSentenceAgentEditImpl(instruction: String, targetClipId: Long?, playheadSourceMs: Long?) {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        if (clips.isEmpty()) {
            _planSummaryNote.value = "请先录制或导入至少一段视频素材"
            return
        }
        val beforeSnapshots = clips.map { c ->
            ClipEditSnapshot(
                clipId = c.id,
                timelineOrder = c.timelineOrder,
                includeInEdit = c.includeInEdit,
                trimStartMs = c.trimStartMs,
                trimEndMs = if (c.trimEndMs > 0L) c.trimEndMs else c.durationMs,
                selectionReason = c.selectionReason,
                subtitleDraft = c.subtitleDraft,
                subtitleEn = c.subtitleEn,
                voiceoverText = c.voiceoverText,
                voiceoverPath = c.voiceoverPath,
                speed = c.speed,
                transitionType = c.transitionType,
                volumeGain = c.volumeGain
            )
        }

        val cleanPrompt = instruction.ifBlank { "全套智能精剪与字幕包装" }
        val userMsg = AgentChatMessage(
            id = System.nanoTime(),
            isUser = true,
            text = cleanPrompt,
            targetClipId = targetClipId
        )
        val priorHistory = _agentChatMessages.value
        _agentChatMessages.value = (priorHistory + userMsg).takeLast(12)

        viewModelScope.launch {
            _isPlanning.value = true
            val report = VideoEditAgent.runOneSentenceEdit(
                context = getApplication(),
                repository = repository,
                project = project,
                clips = clips,
                userInstruction = instruction,
                config = _vlmConfig.value,
                targetClipId = targetClipId,
                playheadSourceMs = playheadSourceMs,
                chatHistory = priorHistory,
                edgeProvider = EdgeNarrativeAndroid.provider(getApplication(), _vlmConfig.value)
            )
            pushUndoSnapshots(beforeSnapshots, "AI 剪辑师编排")
            _agentToolSteps.value = report.toolSteps
            val diagNote = report.diagnostics.joinToString("；") { it.message }
            val aiMsg = AgentChatMessage(
                id = System.nanoTime(),
                isUser = false,
                text = report.summaryNote.ifBlank { "已完成编排" },
                targetClipId = targetClipId,
                toolCallsSummary = report.toolSteps
                    .filter { it.toolName != "timeline_get" }
                    .takeLast(4)
                    .map { "${it.toolName}: ${it.resultSummary}" },
                diagnosticNote = diagNote
            )
            _agentChatMessages.value = (_agentChatMessages.value + aiMsg).takeLast(12)
            _lastCutDiff.value = report.diff
            _edgeNarrativeDraft.value = report.edgeNarrative
            _planSummaryNote.value = "${report.engineLabel} · ${report.summaryNote}"
            _previewRevision.value = _previewRevision.value + 1
            _isPlanning.value = false
        }
    }


internal fun MainViewModel.runNarrativePlanImpl(editInstruction: String) {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        if (clips.isEmpty()) {
            _planSummaryNote.value = "请先录制或导入至少一段视频素材"
            return
        }
        val style = NarrativeStyle.fromNameSafe(project.narrativeStyle)
        val bgmTrack = BgmTrack.fromNameSafe(project.bgmTrack)

        val beforeSnapshots = clips.map { c ->
            ClipEditSnapshot(
                clipId = c.id,
                timelineOrder = c.timelineOrder,
                includeInEdit = c.includeInEdit,
                trimStartMs = c.trimStartMs,
                trimEndMs = if (c.trimEndMs > 0L) c.trimEndMs else c.durationMs,
                selectionReason = c.selectionReason,
                subtitleDraft = c.subtitleDraft
            )
        }
        val beforeDurationMs = clips.filter { it.includeInEdit }.sumOf {
            val e = if (it.trimEndMs > 0L) it.trimEndMs else it.durationMs
            (e - it.trimStartMs).coerceAtLeast(500L)
        }

        viewModelScope.launch {
            _isPlanning.value = true
            val (result, edgeDraft) = NarrativePlannerClient.planNarrativeDetailed(
                project = project,
                clips = clips,
                editInstruction = editInstruction,
                config = _vlmConfig.value,
                style = style,
                bgmTrack = bgmTrack,
                targetDurationSec = project.targetDurationSec,
                edgeProvider = EdgeNarrativeAndroid.provider(getApplication(), _vlmConfig.value)
            )
            _edgeNarrativeDraft.value = edgeDraft
            pushUndoSnapshots(beforeSnapshots, "叙事编排")

            repository.applyNarrativePlan(
                projectId = project.id,
                beats = result.beats,
                facts = result.facts,
                engineLabel = result.engineLabel
            )

            val snapMap = beforeSnapshots.associateBy { it.clipId }
            val afterDurationMs = result.beats.filter { it.included }.sumOf {
                (it.trimEndMs - it.trimStartMs).coerceAtLeast(500L)
            }
            val trimmedCount = result.beats.count { b ->
                val old = snapMap[b.clipId]
                old != null && (old.trimStartMs != b.trimStartMs || old.trimEndMs != b.trimEndMs)
            }
            val excludedCount = result.beats.count { !it.included }
            val highlights = buildList {
                if (trimmedCount > 0) add("精细重切了 $trimmedCount 段高光入出点")
                if (excludedCount > 0) add("剔除/留备 $excludedCount 段低质或冗余镜头")
                if (result.beatSynced) add("已对齐 ${result.bgmLabel} 节拍点")
            }

            _lastCutDiff.value = DirectorCutDiff(
                beforeDurationMs = beforeDurationMs,
                afterDurationMs = afterDurationMs,
                trimmedCount = trimmedCount,
                excludedCount = excludedCount,
                beatSynced = result.beatSynced,
                bgmLabel = result.bgmLabel,
                engineLabel = result.engineLabel,
                highlights = highlights
            )
            val dnaMod = synchronized(styleDnaPreferences) {
                styleDnaPreferences.store().computeModulation(requireAutoApply = true)
            }
            if (dnaMod.applied) {
                dnaMod.recommendedLut?.let { repository.updateProjectColorLut(project.id, it) }
                _styleDnaAppliedBanner.value = dnaMod.explanationBanner
            }
            _planSummaryNote.value = "${result.engineLabel} · ${result.summaryNote}" +
                if (dnaMod.applied) " · ${dnaMod.explanationBanner}" else ""
            _previewRevision.value = _previewRevision.value + 1
            _isPlanning.value = false
        }
    }

