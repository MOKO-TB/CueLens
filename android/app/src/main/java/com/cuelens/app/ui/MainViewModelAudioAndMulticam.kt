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


internal fun MainViewModel.launchSoundHighlightAnalysis(clipsSnapshot: List<ClipEntity>, autoTriggered: Boolean) {
        _isAnalyzingSoundHighlights.value = true
        _soundHighlightMessage.value = if (autoTriggered) {
            "正在后台自动分析 ${clipsSnapshot.size} 段尚未分析的声音（端侧离线，分块处理）…"
        } else null
        _soundHighlightExportPath.value = null
        _soundHighlightProgress.value = 0 to clipsSnapshot.size
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            var autoTotal = 0
            var noAudioCount = 0
            var manualKept = 0
            try {
                clipsSnapshot.forEachIndexed { idx, clip ->
                    _soundHighlightProgress.value = idx to clipsSnapshot.size
                    val latest = repository.getClip(clip.id) ?: clip
                    val state = SoundHighlightAnalyzer.analyzeClip(latest)
                    repository.updateClipAudioHighlights(latest.id, SoundHighlightCodec.encode(state))
                    if (state.audioAvailable) {
                        autoTotal += state.autoEvents.size
                    } else {
                        noAudioCount++
                    }
                    manualKept += state.manualEvents.size
                    _soundHighlightProgress.value = idx + 1 to clipsSnapshot.size
                }
                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                val manualNote = if (manualKept > 0) "，保留手动打点 $manualKept 个" else ""
                _soundHighlightMessage.value = when {
                    noAudioCount == clipsSnapshot.size ->
                        "未检测到可解码音轨（共 ${clipsSnapshot.size} 段，耗时 $elapsed ms）：未生成自动高光点$manualNote，可手动添加"
                    noAudioCount > 0 ->
                        "已分析 ${clipsSnapshot.size} 段（其中 $noAudioCount 段无可用音轨，耗时 $elapsed ms）：新识别 $autoTotal 个高光点$manualNote；规则分仅为启发式把握度，非准确率"
                    else ->
                        "已端侧离线分析 ${clipsSnapshot.size} 段（耗时 $elapsed ms）：新识别 $autoTotal 个声音高光点$manualNote；规则分仅为启发式把握度，非准确率"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _soundHighlightMessage.value = "声音高光分析失败：${e.message ?: "未知错误"}"
            } finally {
                _isAnalyzingSoundHighlights.value = false
                _soundHighlightProgress.value = null
            }
        }
    }


internal fun MainViewModel.addManualSoundHighlightImpl(clipId: Long, type: SoundEventType, offsetFromTrimStartMs: Long, durationMs: Long, note: String) {
        if (_isAnalyzingSoundHighlights.value) {
            _soundHighlightMessage.value = "正在分析声音高光，请稍候再手动添加"
            return
        }
        viewModelScope.launch {
            val clip = repository.getClip(clipId) ?: return@launch
            val state = SoundHighlightCodec.decode(clip.audioHighlightsJson)
            val now = System.currentTimeMillis()
            val seq = state.manualEvents.size + 1
            val event = SoundHighlightCodec.buildManualEvent(clip, type, offsetFromTrimStartMs, durationMs, note, now, seq)
            val next = SoundHighlightCodec.addManual(state, event)
            repository.updateClipAudioHighlights(clipId, SoundHighlightCodec.encode(next))
            _soundHighlightExportPath.value = null
            _soundHighlightMessage.value =
                "已手动添加「${type.displayName}」高光点（原片 ${formatEventTime(event.startMs)}–${formatEventTime(event.endMs)}）"
        }
    }


internal fun MainViewModel.removeSoundHighlightImpl(clipId: Long, eventId: String) {
        if (_isAnalyzingSoundHighlights.value) {
            _soundHighlightMessage.value = "正在分析声音高光，请稍候再编辑"
            return
        }
        viewModelScope.launch {
            val clip = repository.getClip(clipId) ?: return@launch
            val state = SoundHighlightCodec.decode(clip.audioHighlightsJson)
            val target = state.events.firstOrNull { it.id == eventId } ?: return@launch
            val next = SoundHighlightCodec.removeEvent(state, eventId)
            repository.updateClipAudioHighlights(clipId, SoundHighlightCodec.encode(next))
            _soundHighlightExportPath.value = null
            _soundHighlightMessage.value =
                "已删除高光点「${target.type.displayName}」（${formatEventTime(target.startMs)}–${formatEventTime(target.endMs)}）"
        }
    }


internal fun MainViewModel.clearAutoSoundHighlightsImpl() {
        if (_isAnalyzingSoundHighlights.value) return
        val included = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        viewModelScope.launch {
            var removed = 0
            included.forEach { c ->
                val latest = repository.getClip(c.id) ?: return@forEach
                val state = SoundHighlightCodec.decode(latest.audioHighlightsJson)
                val next = SoundHighlightCodec.clearAuto(state)
                if (next != state) {
                    removed += state.autoEvents.size
                    repository.updateClipAudioHighlights(latest.id, SoundHighlightCodec.encode(next))
                }
            }
            _soundHighlightExportPath.value = null
            _soundHighlightMessage.value = if (removed > 0) {
                "已清除 $removed 个自动识别的高光点（保留手动打点；可点「重新分析」重建）"
            } else {
                "当前没有自动识别的高光点可清除"
            }
        }
    }


internal fun MainViewModel.exportSoundHighlightListImpl() {
        val project = activeProject.value ?: return
        val cfg = _vlmConfig.value
        val included = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        val timeline = SoundHighlightCodec.mapToTimeline(included, enabled = true)
        if (timeline.none { it.withinTrim }) {
            _soundHighlightMessage.value = "尚无可导出的生效高光点：请先执行端侧分析或手动添加"
            return
        }
        val text = SoundHighlightCodec.buildExportText(
            projectTitle = project.title,
            timeline = timeline,
            enabled = cfg.soundHighlightEnabled,
            isDemoData = project.isDemoData
        )
        viewModelScope.launch(Dispatchers.IO) {
            val outDir = File(getApplication<Application>().getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "CueLens")
            if (!outDir.exists()) outDir.mkdirs()
            val safeName = project.title.replace(Regex("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]"), "_").take(20).ifBlank { "cuelens" }
            val file = File(outDir, "cuelens_sound_highlights_${safeName}_${System.currentTimeMillis()}.txt")
            file.writeText(text, Charsets.UTF_8)
            _soundHighlightExportPath.value = file.absolutePath
            _soundHighlightMessage.value = "已导出声音高光清单（${timeline.count { it.withinTrim }} 个生效高光点）"
        }
    }


internal fun MainViewModel.alignMulticamImpl() {
        if (_isAligningMulticam.value) return
        val projectId = _activeProjectId.value
        if (projectId == null) {
            _multicamMessage.value = "请先选择项目"
            return
        }
        val included = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        if (included.size < 2) {
            _multicamMessage.value = "多机位对齐至少需要 2 段已启用片段（当前 ${included.size} 段）；可先用「接力」把同行伙伴机位素材传回本机"
            return
        }
        val existing = MulticamCodec.decode(activeProject.value?.multicamAlignJson)
        _isAligningMulticam.value = true
        _multicamMessage.value = null
        _multicamProgress.value = 0 to included.size
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            var rawBytes = 0L
            try {
                // 1) 逐段解码 16kHz 单声道 PCM（IO 线程；仅内存）
                val decoded = ArrayList<MulticamDecodedClip>(included.size)
                included.forEachIndexed { idx, clip ->
                    _multicamProgress.value = idx to included.size
                    val file = File(clip.filePath)
                    rawBytes += withContext(Dispatchers.IO) { runCatching { file.length() }.getOrDefault(0L) }
                    val res = withContext(Dispatchers.IO) { MulticamAudioExtractor.extractMono16k(file) }
                    decoded.add(
                        MulticamDecodedClip(
                            clip = clip,
                            pcm = res.audio?.samples16k,
                            failureReason = if (res.isSuccess) "" else res.message,
                            truncated = res.audio?.truncated == true
                        )
                    )
                    _multicamProgress.value = (idx + 1) to included.size
                }
                val truncatedAny = decoded.any { it.truncated }

                // 2) 选择基准机位
                val audioClips = decoded.filter { it.pcm != null }
                val previousAnchorId = existing.anchorClipId.takeIf { id -> decoded.any { it.clip.id == id } }
                val anchor = decoded.firstOrNull { it.clip.id == previousAnchorId && it.pcm != null }
                    ?: audioClips.firstOrNull { it.clip.contributorTag.trim() == MulticamEngineInfo.MAIN_CAMERA_TAG }
                    ?: audioClips.firstOrNull()
                    ?: decoded.first()
                val anchorTag = anchor.clip.contributorTag.trim().ifBlank { MulticamEngineInfo.MAIN_CAMERA_TAG }
                val anchorLabel = buildCameraLabels(
                    decoded.map { c ->
                        com.cuelens.app.multicam.MulticamCamera(clipId = c.clip.id, contributorTag = c.clip.contributorTag)
                    }
                )[anchor.clip.id] ?: anchorTag

                // 3) 逐机位对齐（CPU 密集 → Dispatchers.Default）
                val alignedAtMs = System.currentTimeMillis()
                val inputs = withContext(Dispatchers.Default) {
                    val config = MulticamAlignerConfig()
                    val anchorFeatures = anchor.pcm?.let {
                        MulticamAudioAligner.extractFeatures(it, keepPcm = config.enableWaveformRefine, config = config)
                    }
                    val result = ArrayList<MulticamAutoInput>(decoded.size)
                    decoded.forEachIndexed { idx, d ->
                        _multicamProgress.value = idx to decoded.size
                        val estimate: MulticamAlignEstimate? = when {
                            d.clip.id == anchor.clip.id -> MulticamAlignEstimate(
                                valid = true,
                                offsetMs = 0L,
                                preciseOffsetMs = 0.0,
                                confidence = 1f,
                                status = MulticamAlignmentStatus.ALIGNED,
                                audioAvailable = d.pcm != null,
                                peakScore = 1f,
                                peakMargin = 0f,
                                peakToSidelobe = 0f,
                                overlapMs = 0L,
                                clapMatched = 0,
                                clapTotal = 0,
                                clapSupported = false,
                                clapConflict = false,
                                waveformRefined = false,
                                waveformCorr = 0f,
                                reason = if (d.pcm == null) d.failureReason else "",
                                evidence = ""
                            )
                            d.pcm == null -> null
                            anchorFeatures == null -> null
                            else -> {
                                val candFeatures = MulticamAudioAligner.extractFeatures(
                                    d.pcm,
                                    keepPcm = config.enableWaveformRefine,
                                    config = config
                                )
                                MulticamAudioAligner.align(anchorFeatures, candFeatures, config)
                            }
                        }
                        val failure = when {
                            d.pcm == null -> d.failureReason
                            d.clip.id != anchor.clip.id && anchorFeatures == null ->
                                "基准机位「$anchorLabel」无可用音轨，无法计算互相关；可改选含音轨的机位为基准，或手动输入偏移"
                            else -> ""
                        }
                        result.add(
                            MulticamAutoInput(
                                clipId = d.clip.id,
                                contributorTag = d.clip.contributorTag,
                                clipDurationMs = d.clip.durationMs,
                                estimate = estimate,
                                decodeFailureReason = failure
                            )
                        )
                        _multicamProgress.value = (idx + 1) to decoded.size
                    }
                    result
                }

                // 4) 合并自动结果（保留手动微调采用值与机位偏好）并持久化
                val next = MulticamCodec.mergeAutoAlignment(
                    existing = existing,
                    anchorClipId = anchor.clip.id,
                    alignedAtMs = alignedAtMs,
                    inputs = inputs,
                    engineLabel = MulticamEngineInfo.ENGINE_LABEL
                )
                repository.updateProjectMulticamAlign(projectId, MulticamCodec.encode(next))
                multicamUndoSnapshot = null
                _multicamRevision.value = _multicamRevision.value + 1

                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                runCatching {
                    repository.recordTelemetry(
                        projectId = projectId,
                        taskType = MulticamEngineInfo.TELEMETRY_TASK_ALIGN,
                        engineLabel = MulticamEngineInfo.TELEMETRY_ENGINE,
                        rawVideoBytes = rawBytes,
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = elapsed,
                        cloudLatencyMs = 0L,
                        toolStepsCount = inputs.size,
                        note = "端侧音频对齐 ${inputs.size} 个机位（基准 $anchorLabel）：已对齐 ${next.autoAlignedCount}，置信度偏低 ${next.lowConfidenceCount}，不可用 ${next.unavailableCount}"
                    )
                }
                val truncatedNote = if (truncatedAny) "；含超过 180 秒的片段，仅分析前 180 秒" else ""
                val manualKept = next.manualAdjustedCount
                val manualNote = if (manualKept > 0) "；保留 $manualKept 个手动微调值" else ""
                _multicamMessage.value = if (next.autoAlignedCount == 0) {
                    "已完成端侧音频检测（共 ${inputs.size} 段，耗时 $elapsed ms$truncatedNote）：未检测到可解码音轨或未找到可靠对齐，未生成自动偏移$manualNote。" +
                        "${next.summaryLine()}。可手动输入偏移，或换用含音轨的素材后重试。"
                } else {
                    "已端侧对齐 ${next.autoAlignedCount} 个机位（共 ${inputs.size} 段，含基准「$anchorLabel」，耗时 $elapsed ms$truncatedNote）：" +
                        "${next.summaryLine()}$manualNote。置信度为启发式规则分，不是准确率；低置信度或失败时可手动微调偏移确认。"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _multicamMessage.value = "多机位音频对齐失败：${e.message ?: "未知错误"}"
            } finally {
                _isAligningMulticam.value = false
                _multicamProgress.value = null
            }
        }
    }


internal fun MainViewModel.updateMulticamState(transform: (MulticamProjectState) -> MulticamProjectState, message: (before: MulticamProjectState, after: MulticamProjectState) -> String? = { _, _ -> null }) {
        if (_isAligningMulticam.value) {
            _multicamMessage.value = "正在对齐音频，请稍候再调整"
            return
        }
        val projectId = _activeProjectId.value ?: return
        viewModelScope.launch {
            val project = repository.getProject(projectId) ?: return@launch
            val before = MulticamCodec.decode(project.multicamAlignJson)
            val after = transform(before)
            if (after == before) return@launch
            repository.updateProjectMulticamAlign(projectId, MulticamCodec.encode(after))
            message(before, after)?.let { _multicamMessage.value = it }
        }
    }


internal fun MainViewModel.camLabel(state: MulticamProjectState, clipId: Long) : String =
        buildCameraLabels(state.cameras)[clipId] ?: state.camera(clipId)?.contributorTag ?: "机位"

    /** 手动微调偏移（±10ms / ±100ms / ±500ms 步进），保留自动估算值供对照。 */


internal fun MainViewModel.adjustMulticamOffsetImpl(clipId: Long, deltaMs: Long) {
        if (deltaMs == 0L) return
        updateMulticamState(
            transform = { MulticamCodec.adjustOffset(it, clipId, deltaMs) },
            message = { _, after ->
                val cam = after.camera(clipId) ?: return@updateMulticamState null
                "已将「${camLabel(after, clipId)}」偏移手动微调为 ${formatOffsetSeconds(cam.offsetMs)}" +
                    "（自动估算 ${formatOffsetSeconds(cam.autoOffsetMs)}；手动值在下次一键对齐时保留）"
            }
        )
    }


internal fun MainViewModel.setMulticamOffsetImpl(clipId: Long, offsetMs: Long) {
        updateMulticamState(
            transform = { MulticamCodec.setOffset(it, clipId, offsetMs) },
            message = { _, after ->
                val cam = after.camera(clipId) ?: return@updateMulticamState null
                "已将「${camLabel(after, clipId)}」偏移设为 ${formatOffsetSeconds(cam.offsetMs)}（${cam.offsetMs} ms，手动微调）"
            }
        )
    }


internal fun MainViewModel.resetMulticamOffsetImpl(clipId: Long) {
        updateMulticamState(
            transform = { MulticamCodec.resetOffset(it, clipId) },
            message = { _, after ->
                val cam = after.camera(clipId) ?: return@updateMulticamState null
                "已将「${camLabel(after, clipId)}」恢复为自动估算偏移 ${formatOffsetSeconds(cam.offsetMs)}" +
                    "（置信度 ${MulticamEngineInfo.confidenceText(cam.confidence)}）"
            }
        )
    }


internal fun MainViewModel.setMulticamAnchorImpl(clipId: Long) {
        updateMulticamState(
            transform = { MulticamCodec.reanchor(it, clipId) },
            message = { before, after ->
                if (after.anchorClipId != clipId) return@updateMulticamState null
                val oldLabel = camLabel(before, before.anchorClipId)
                "已将基准机位由「$oldLabel」切换为「${camLabel(after, clipId)}」，全部机位偏移与机位建议已整体平移重算"
            }
        )
    }


internal fun MainViewModel.setMulticamPreferenceImpl(clipId: Long, preference: MulticamCameraPreference) {
        updateMulticamState(
            transform = { MulticamCodec.setPreference(it, clipId, preference) },
            message = { _, after ->
                val cam = after.camera(clipId) ?: return@updateMulticamState null
                "机位「${camLabel(after, clipId)}」在机位建议中已设为「${preference.displayName}」：${preference.hint}"
            }
        )
    }


internal fun MainViewModel.setMulticamPinImpl(startMs: Long, endMs: Long, clipId: Long) {
        updateMulticamState(
            transform = { MulticamCodec.setPin(it, startMs, endMs, clipId) },
            message = { _, after ->
                "已将 ${formatTimelineTime(startMs)}–${formatTimelineTime(endMs)} 手动指定为「${camLabel(after, clipId)}」（手动选择优先于自动建议）"
            }
        )
    }


internal fun MainViewModel.clearMulticamPinImpl(startMs: Long, endMs: Long) {
        updateMulticamState(
            transform = { MulticamCodec.clearPinRange(it, startMs, endMs) },
            message = { _, _ ->
                "已恢复 ${formatTimelineTime(startMs)}–${formatTimelineTime(endMs)} 的自动机位建议"
            }
        )
    }


internal fun MainViewModel.clearAllMulticamPinsImpl() {
        updateMulticamState(
            transform = { MulticamCodec.clearAllPins(it) },
            message = { before, _ -> if (before.pins.isNotEmpty()) "已清除全部 ${before.pins.size} 处手动指定机位，恢复自动机位建议" else null }
        )
    }


internal fun MainViewModel.applyMulticamSyncCutImpl() {
        if (_isAligningMulticam.value) {
            _multicamMessage.value = "正在对齐音频，请稍候再同步切换"
            return
        }
        val projectId = _activeProjectId.value ?: return
        val clipsSnapshot = activeClips.value
        val project = activeProject.value ?: return
        val state = MulticamCodec.decode(project.multicamAlignJson)
        if (!state.isAligned) {
            _multicamMessage.value = "尚未对齐：请先点「一键对齐」生成机位偏移"
            return
        }
        val plannerCameras = MulticamCutPlanner.plannerCameras(state, clipsSnapshot)
        val suggestions = MulticamCutPlanner.suggest(plannerCameras, state.anchorClipId, state.pins)
        if (!suggestions.isUsable) {
            _multicamMessage.value = "当前没有可应用的机位建议：${suggestions.warnings.firstOrNull() ?: "请检查对齐结果与机位偏好"}"
            return
        }
        if (suggestions.hasLockedCameras) {
            _multicamMessage.value = "存在用户锁定的机位片段：为尊重手动选择，未自动改写时间线；请先在时间线解锁对应片段再同步切换"
            return
        }
        val participating = state.cameras.map { it.clipId }.toSet()
        val rewrite = MulticamCutPlanner.buildTimelineRewrite(clipsSnapshot, suggestions.segments, participating, state.anchorClipId)
        if (rewrite == null) {
            _multicamMessage.value = "无法生成同步切换方案：机位建议为空或分段过短（< 200ms）"
            return
        }
        viewModelScope.launch {
            try {
                val inserted = repository.applyMulticamSyncRewrite(projectId, rewrite)
                multicamUndoSnapshot = MulticamSyncUndoSnapshot(projectId, clipsSnapshot, inserted)
                _multicamRevision.value = _multicamRevision.value + 1
                inserted.firstOrNull()?.let { _selectedPreviewClipId.value = it }
                runCatching {
                    repository.recordTelemetry(
                        projectId = projectId,
                        taskType = MulticamEngineInfo.TELEMETRY_TASK_SYNC,
                        engineLabel = MulticamEngineInfo.TELEMETRY_ENGINE,
                        rawVideoBytes = 0L,
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = 0L,
                        cloudLatencyMs = 0L,
                        toolStepsCount = rewrite.inserts.size,
                        note = "按机位建议同步切换 ${suggestions.segments.size} 段（${suggestions.switchCount} 次切换）：停用原机位 ${rewrite.deactivatedCount} 段，顺延其它片段 ${rewrite.preservedOtherCount} 段"
                    )
                }
                val otherNote = if (rewrite.preservedOtherCount > 0) "；其余 ${rewrite.preservedOtherCount} 段非多机位片段已顺延到多机位序列之后" else ""
                _multicamMessage.value = "已按机位建议同步切换时间线：${suggestions.segments.size} 段、${suggestions.switchCount} 次机位切换，原机位片段已停用并保留（可撤销）$otherNote。" +
                    "分段按 1.0x 原速、无转场重建，请预览确认；手动指定机位 ${suggestions.manualChoiceCount} 处已保留。"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _multicamMessage.value = "同步切换失败：${e.message ?: "未知错误"}"
            }
        }
    }


internal fun MainViewModel.undoMulticamSyncCutImpl() {
        val snap = multicamUndoSnapshot ?: return
        if (snap.projectId != _activeProjectId.value) {
            multicamUndoSnapshot = null
            _multicamRevision.value = _multicamRevision.value + 1
            _multicamMessage.value = "同步切换撤销记录属于其他项目，已失效"
            return
        }
        multicamUndoSnapshot = null
        viewModelScope.launch {
            try {
                repository.undoMulticamSyncRewrite(snap.projectId, snap.previousClips, snap.insertedClipIds)
                _selectedPreviewClipId.value = snap.previousClips.firstOrNull { it.includeInEdit }?.id
                _multicamMessage.value = "已撤销多机位同步切换，恢复应用前的时间线（${snap.previousClips.count { it.includeInEdit }} 段启用片段）"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _multicamMessage.value = "撤销同步切换失败：${e.message ?: "未知错误"}"
            } finally {
                _multicamRevision.value = _multicamRevision.value + 1
            }
        }
    }


internal fun MainViewModel.storyArcInputFrom(project: ProjectEntity, clips: List<ClipEntity>, slots: List<ShotSlotEntity>, facts: List<FactCheckEntity>, cues: List<SubtitleCueEntity>, chapters: List<StoryChapter>, chaptersStale: Boolean, motionCount: Int, sfxCount: Int) : StoryArcInput {
        val included = clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        val windows = buildTimelineSegmentWindows(included)
        val slotsById = slots.associateBy { it.id }
        val cuesByClip = cues.groupBy { it.clipId }
        val clipInputs = windows.mapIndexed { idx, w ->
            val clip = w.clip
            val cueText = cuesByClip[clip.id].orEmpty().sortedBy { it.startMs }
                .joinToString("，") { it.textZh.ifBlank { it.textEn } }
                .trim()
            StoryArcClipInput(
                clipId = clip.id,
                orderIndex = idx,
                shotType = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType),
                slotId = clip.slotId,
                slotTitle = clip.slotId?.let { slotsById[it]?.title }.orEmpty(),
                startMs = w.globalStartMs,
                endMs = w.globalEndMs,
                voiceNote = clip.voiceNote.trim(),
                subtitleText = cueText.ifBlank { clip.subtitleDraft.trim() },
                entersWithTransition = ClipTransition.fromNameSafe(clip.transitionType) != ClipTransition.NONE,
                usable = isClipUsableForStoryArc(clip)
            )
        }
        val slotInputs = slots.sortedBy { it.orderIndex }.map { slot ->
            StoryArcSlotInput(
                slotId = slot.id,
                orderIndex = slot.orderIndex,
                title = slot.title,
                shotType = ShotType.fromNameSafe(slot.shotType),
                guidance = slot.guidance
            )
        }
        val factInputs = facts.map { f ->
            StoryArcFactInput(
                category = FactCategory.fromNameSafe(f.category),
                label = f.label,
                valueText = f.valueText,
                sourceClipId = f.sourceClipId,
                visualClipId = f.conflictVisualClipId,
                sourceType = f.sourceType,
                verified = f.verified,
                conflictState = FactConflictState.fromNameSafe(f.conflictState)
            )
        }
        val bgmTrack = BgmTrack.fromNameSafe(project.bgmTrack)
        val hasCustomBgm = project.customBgmPath.isNotBlank()
        val hasBgm = bgmTrack != BgmTrack.NONE || hasCustomBgm
        val bgmLabel = when {
            hasCustomBgm -> project.customBgmName.ifBlank { "自定义配乐" }
            bgmTrack != BgmTrack.NONE -> bgmTrack.displayName
            else -> ""
        }
        return StoryArcInput(
            clips = clipInputs,
            slots = slotInputs,
            facts = factInputs,
            chapters = chapters,
            chaptersStale = chaptersStale,
            style = NarrativeStyle.fromNameSafe(project.narrativeStyle),
            hasBgm = hasBgm,
            bgmLabel = bgmLabel,
            sfxCount = sfxCount,
            motionCount = motionCount,
            isDemoData = project.isDemoData
        )
    }


internal fun MainViewModel.applyBestTakeSlimmingImpl() {
        val clips = activeClips.value
        if (clips.isEmpty()) return
        val before = snapshotClipsForVersion(clips)
        val report = BestTakeEngine.analyzeProject(clips)
        val slim = BestTakeEngine.computeSlimSelection(report, clips, _bestTakeCustomPicks.value)
        if (slim.excludeClipIds.isEmpty()) {
            _storyDocMessage.value = "当前没有可瘦身的重复镜头"
            return
        }
        val updated = BestTakeEngine.applySlimmingToClips(clips, slim)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.updateClipsBatch(updated) }
            pushUndoSnapshots(before)
            _bestTakeCustomPicks.value = emptyMap()
            _previewRevision.value += 1
            val lockNote = if (slim.protectedLockedClipIds.isNotEmpty()) {
                "，已保护 ${slim.protectedLockedClipIds.size} 条锁定镜头"
            } else {
                ""
            }
            _storyDocMessage.value = "已瘦身隐藏 ${slim.excludeClipIds.size} 条重复镜头$lockNote（可撤销）"
        }
    }


internal fun MainViewModel.applyStoryDocPlanImpl(plan: StoryDocPlan) {
        val clips = activeClips.value
        if (clips.isEmpty()) return
        val before = snapshotClipsForVersion(clips)
        val result = StoryDocEngine.applyJlCutFlow(plan, clips)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.updateClipsBatch(result.updatedClips) }
            pushUndoSnapshots(before)
            _previewRevision.value += 1
            _storyDocMessage.value = result.summary
        }
    }


internal fun MainViewModel.generateAdaptiveBgmForProjectImpl(mood: AdaptiveBgmMood, durationMs: Long) {
        val project = activeProject.value ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val safeDuration = durationMs.coerceIn(AdaptiveBgmSynth.MIN_DURATION_MS, AdaptiveBgmSynth.MAX_DURATION_MS)
                val outDir = File(app.filesDir, "bgm").apply { mkdirs() }
                val outFile = File(outDir, "adaptive_bgm_${mood.name.lowercase()}_${System.currentTimeMillis()}.wav")
                val beatsJson = withContext(Dispatchers.Default) {
                    AdaptiveBgmSynth.writeWavFile(outFile, safeDuration, mood)
                    AdaptiveBgmSynth.buildBeatTimestampsJson(safeDuration, mood)
                }
                withContext(Dispatchers.IO) {
                    repository.updateProjectCustomBgm(
                        projectId = project.id,
                        path = outFile.absolutePath,
                        name = "四幕自适应·${mood.label} (${mood.bpm}BPM)",
                        bpm = mood.bpm,
                        beatsJson = beatsJson
                    )
                }
                _storyDocMessage.value = "已合成并绑定四幕免版权配乐：${mood.label}（${mood.bpm}BPM，${safeDuration / 1000}s）"
            } catch (e: Exception) {
                _storyDocMessage.value = "合成四幕配乐失败：${e.message ?: "请重试"}"
            }
        }
    }


internal fun MainViewModel.selectAmbienceBedImpl(type: AmbienceBedType) {
        _ambienceType.value = type
        val project = activeProject.value ?: return
        if (type == AmbienceBedType.OFF) {
            extraPrefs.edit()
                .remove("ambience_path_${project.id}")
                .putString("ambience_type_${project.id}", type.name)
                .apply()
            _storyDocMessage.value = "已关闭独立环境声床（不影响原有 BGM）"
            return
        }
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val durMs = activeClips.value.filter { it.includeInEdit }.sumOf { it.durationMs }.coerceIn(6_000L, 180_000L)
                val outDir = File(app.filesDir, "bgm").apply { mkdirs() }
                val outFile = File(outDir, "ambience_${type.name.lowercase()}_${System.currentTimeMillis()}.wav")
                withContext(Dispatchers.Default) { AmbienceBedSynth.writeWavFile(outFile, durMs, type) }
                extraPrefs.edit()
                    .putString("ambience_path_${project.id}", outFile.absolutePath)
                    .putString("ambience_type_${project.id}", type.name)
                    .apply()
                _storyDocMessage.value = "已绑定独立环境声床：${type.label}（导出时与 BGM、人声三层混音）"
            } catch (e: Exception) {
                _storyDocMessage.value = "合成环境声床失败：${e.message ?: "请重试"}"
            }
        }
    }


internal fun MainViewModel.runAutoJumpCutImpl(minSilenceMs: Long) {
        val projectId = _activeProjectId.value ?: return
        val clips = activeClips.value.filter { it.includeInEdit }
        if (clips.isEmpty() || _isAnalyzingJumpCut.value) return
        val before = snapshotClipsForVersion(activeClips.value)
        _isAnalyzingJumpCut.value = true
        viewModelScope.launch {
            try {
                val cfg = JumpCutConfig(minSilenceMs = minSilenceMs, paddingMs = 120L)
                val plans = withContext(Dispatchers.IO) {
                    clips.map { c ->
                        val analysis = AudioSpeechAnalyzer.analyzeClip(c)
                        JumpCutEngine.planForClip(c, analysis.pauseGroups, cfg)
                    }
                }
                val summary = JumpCutEngine.summarize(plans)
                _jumpCutSummary.value = summary
                if (summary.affectedClipCount > 0) {
                    val (updates, inserts) = JumpCutEngine.buildAppliedClips(
                        originalClips = activeClips.value,
                        plansByClipId = plans.associateBy { it.clipId }
                    )
                    withContext(Dispatchers.IO) {
                        repository.updateClipsBatch(updates)
                        inserts.forEach { repository.insertClipDirect(it) }
                    }
                    val after = snapshotClipsForVersion(updates + inserts)
                    pushUndoSnapshots(before, "气口压缩(${summary.totalRemovedPauses}处)", after)
                    _previewRevision.value += 1
                    _storyDocMessage.value = "气口压缩完成：跳过 ${summary.totalRemovedPauses} 处停顿，约省 ${"%.1f".format(summary.totalSavedMs / 1000.0)}s（支持撤销）"
                } else {
                    _storyDocMessage.value = "未发现超过 ${minSilenceMs}ms 的可压缩停顿"
                }
            } catch (e: Exception) {
                _storyDocMessage.value = "静音气口分析失败：${e.message ?: "请重试"}"
            } finally {
                _isAnalyzingJumpCut.value = false
            }
        }
    }


internal fun MainViewModel.setReframeModeImpl(mode: ReframeMode) {
        _reframeMode.value = mode
        val clip = activeClips.value.firstOrNull { it.id == _selectedPreviewClipId.value }
            ?: activeClips.value.firstOrNull()
        val samples = if (clip != null && clip.exemptFaceCentersJson.isNotBlank()) {
            EdgeFacePrivacyEngine.parseExemptCenters(clip.exemptFaceCentersJson).mapIndexed { i, pt ->
                ReframeFocusSample(timeMs = i * 500L, centerXNorm = pt.first, confidence = 0.9f)
            }
        } else {
            listOf(ReframeFocusSample(0L, 0.5f, 0.6f))
        }
        val plan = SmartReframeEngine.buildClipPlan(
            clipId = clip?.id ?: 0L,
            samples = samples,
            mode = mode
        )
        _reframeSummary.value = "${plan.summary}（导出 9:16 / 3:4 时自动生效，纯端侧无生成）"
    }

