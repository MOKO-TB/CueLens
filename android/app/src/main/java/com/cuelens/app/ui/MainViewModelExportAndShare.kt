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
import com.cuelens.app.cloud.PictureReplacementExporter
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
import com.cuelens.app.export.ExportRecoveryLogic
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
import com.cuelens.app.replace.PictureReplacementEngine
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


internal fun MainViewModel.openPublishPackImpl() {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        val chapters = activeChapters.value.chapters
        val app = getApplication<Application>()
        _coverSavedMessage.value = null
        viewModelScope.launch {
            _isGeneratingPublishPack.value = true
            val cands = withContext(Dispatchers.IO) {
                PublishPackGenerator.extractCoverCandidates(app, clips, maxCount = 3)
            }
            _coverCandidates.value = cands
            val facts = repository.getFactChecks(project.id)
            val pack = PublishPackGenerator.generateCopyPack(
                project = project,
                clips = clips,
                allFacts = facts,
                platform = PublishPlatform.XIAOHONGSHU,
                config = _vlmConfig.value,
                chapters = chapters
            )
            _publishCopyPack.value = pack
            _isGeneratingPublishPack.value = false
        }
    }


internal fun MainViewModel.generatePublishPackImpl(platform: PublishPlatform) {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        val chapters = activeChapters.value.chapters
        viewModelScope.launch {
            _isGeneratingPublishPack.value = true
            val facts = repository.getFactChecks(project.id)
            val pack = PublishPackGenerator.generateCopyPack(
                project = project,
                clips = clips,
                allFacts = facts,
                platform = platform,
                config = _vlmConfig.value,
                chapters = chapters
            )
            _publishCopyPack.value = pack
            _isGeneratingPublishPack.value = false
        }
    }


internal fun MainViewModel.openShareReviewImpl() {
        val app = getApplication<Application>()
        _shareReviewSavedMessage.value = null
        if (_coverCandidates.value.isNotEmpty() || _isLoadingShareReviewCovers.value) return
        val clips = activeClips.value
        viewModelScope.launch {
            _isLoadingShareReviewCovers.value = true
            val cands = withContext(Dispatchers.IO) {
                runCatching { PublishPackGenerator.extractCoverCandidates(app, clips, maxCount = 3) }.getOrDefault(emptyList())
            }
            _coverCandidates.value = cands
            _isLoadingShareReviewCovers.value = false
        }
    }


internal fun MainViewModel.saveShareReviewBitmapImpl(bitmap: Bitmap, fileNamePrefix: String) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val prefix = fileNamePrefix.ifBlank { "CueLens_Review" }
            val (saved, _) = runCatching {
                GalleryMediaPublisher.publishImageToGallery(app, bitmap, prefix)
            }.getOrDefault(false to null)
            runCatching { if (!bitmap.isRecycled) bitmap.recycle() }
            _shareReviewSavedMessage.value = if (saved) {
                "已保存至系统相册 Pictures/CueLens（1080×1920 JPG）"
            } else {
                "保存分享回顾长图失败，请检查存储权限后重试"
            }
        }
    }


internal fun MainViewModel.saveCoverToGalleryImpl(bitmap: Bitmap) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val (saved, _) = GalleryMediaPublisher.publishImageToGallery(app, bitmap, "CueLens_Cover")
            _coverSavedMessage.value = if (saved) "已保存至系统相册 Pictures/CueLens" else "保存封面失败，请检查存储权限"
        }
    }


internal fun MainViewModel.exportCreationReceiptImpl(receipt: CreationReceipt) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { CreationReceiptFileExporter.exportAll(app, receipt) }
            result.onSuccess { files ->
                _creationReceiptExportFiles.value = files.allPaths
                _creationReceiptMessage.value = "已导出创作回执 ${receipt.receiptNo}（JSON + TXT + Markdown + 可打印 HTML），可在「导出与核验」页签分享"
            }.onFailure { e ->
                _creationReceiptMessage.value = "导出创作回执失败：${e.message ?: "未知错误"}"
            }
        }
    }


internal fun MainViewModel.saveCreationReceiptStickerImpl(bitmap: Bitmap, fileNamePrefix: String) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val prefix = fileNamePrefix.ifBlank { "CueLens_Receipt" }
            val (saved, _) = runCatching {
                GalleryMediaPublisher.publishImageToGallery(app, bitmap, prefix)
            }.getOrDefault(false to null)
            runCatching { if (!bitmap.isRecycled) bitmap.recycle() }
            _creationReceiptMessage.value = if (saved) {
                "已保存回执编号贴纸至系统相册 Pictures/CueLens（1080×1080 JPG · 文本编号贴纸，非二维码）"
            } else {
                "保存回执编号贴纸失败，请检查存储权限后重试"
            }
        }
    }


internal fun MainViewModel.prepareExportLinkedReceipt(project: ProjectEntity, exportedClips: List<ClipEntity>, issuedAtMs: Long, variantLabel: String) : LinkedExportInfo {
        val receiptNo = CreationReceiptBuilder.issueReceiptNo(project, exportedClips, issuedAtMs, variantLabel)
        val config = _vlmConfig.value
        val report = AiTransparencyBuilder.build(
            project = project,
            clips = activeClips.value,
            facts = activeFactChecks.value,
            motions = activeMotionOverlays.value,
            sfx = activeSfxEvents.value,
            cues = activeSubtitleCues.value,
            telemetry = telemetryRecords.value,
            hasValidKey = config.hasValidKey,
            cloudModel = config.model,
            aiDisclosureEnabled = config.aiDisclosureEnabled
        )
        val entries = CreationReceiptBuilder.buildMp4MetadataEntries(receiptNo, config.aiDisclosureEnabled, report)
        return LinkedExportInfo(receiptNo = receiptNo, issuedAtMs = issuedAtMs, metadataEntries = entries)
    }


internal fun MainViewModel.loadWordTranscriptImpl(clip: ClipEntity) {
        viewModelScope.launch {
            _isTranscribing.value = true
            val transcript = WordTranscriptEngine.transcribeClip(clip, _vlmConfig.value)
            _activeTranscript.value = transcript
            _isTranscribing.value = false
        }
    }


internal fun MainViewModel.applyWordTranscriptEditImpl(clip: ClipEntity, updatedTokens: List<WordToken>) {
        viewModelScope.launch {
            val (cleanedText, newTrimRange) = WordTranscriptEngine.applyTokenDeletions(
                tokens = updatedTokens,
                clipDurationMs = clip.durationMs
            )
            if (cleanedText.isNotBlank()) {
                repository.updateClipBilingualSubtitle(clip.id, cleanedText, clip.subtitleEn)
            }
            if (newTrimRange != null) {
                repository.updateClipTrim(clip.id, newTrimRange.first, newTrimRange.second)
            }
            val deletedCount = updatedTokens.count { it.deleted }
            _planSummaryNote.value = if (deletedCount > 0) {
                "口播删词完成：已移除 $deletedCount 个词并更新字幕与入出点"
            } else {
                "已更新口播字幕文稿"
            }
            _activeTranscript.value = null
        }
    }


internal fun MainViewModel.exportSubtitleFileImpl(format: String) {
        val project = activeProject.value ?: return
        val clips = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        if (clips.isEmpty()) {
            _planSummaryNote.value = "请先保留至少一段已启用片段后再导出字幕"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val outFile = SubtitleExporter.exportSubtitleFile(
                context = getApplication(),
                projectTitle = project.title,
                clips = clips,
                format = format,
                subtitleCues = activeSubtitleCues.value
            )
            _subtitleExportPath.value = outFile.absolutePath
        }
    }


internal fun MainViewModel.exportTelemetryCsvImpl() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = repository.getTelemetryRecords()
            val file = TelemetryCsvExporter.exportCsv(getApplication(), list)
            _telemetryCsvPath.value = file.absolutePath
        }
    }


internal fun MainViewModel.clearTelemetryRecordsImpl() {
        viewModelScope.launch {
            repository.clearTelemetryRecords()
            _telemetryCsvPath.value = null
            _privacyDataMessage.value = "已清除本机端云遥测记录"
            _privacyDataRevision.value += 1
        }
    }


internal fun MainViewModel.runDeviceBenchmarkImpl() {
        if (_isRunningBenchmark.value) return
        val app = getApplication<Application>()
        val clips = allClips.value
        val appVersion = runCatching {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            "${info.versionName ?: "未知版本"} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)})"
        }.getOrDefault("未知版本")
        viewModelScope.launch {
            _isRunningBenchmark.value = true
            _benchmarkProgressText.value = "准备端侧基准测试环境…"
            try {
                val report = withContext(Dispatchers.Default) {
                    com.cuelens.app.benchmark.BenchmarkAndroidRunner.runSuite(
                        context = app,
                        appVersion = appVersion,
                        clips = clips,
                        onProgress = { step, total, label ->
                            _benchmarkProgressText.value = "[$step/$total] $label"
                        }
                    )
                }
                _benchmarkReport.value = report
                _benchmarkProgressText.value = "已完成 4 项端侧实测与流量压缩评估"
            } catch (e: Exception) {
                _benchmarkProgressText.value = "基准测试异常：${e.message ?: "请重试"}"
            } finally {
                _isRunningBenchmark.value = false
            }
        }
    }


internal fun MainViewModel.exportBenchmarkMarkdownImpl() {
        val report = _benchmarkReport.value ?: return
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val (mdFile, _) = com.cuelens.app.benchmark.BenchmarkAndroidRunner.exportReportFiles(app, report)
            _benchmarkMdPath.value = mdFile.absolutePath
        }
    }


internal fun MainViewModel.exportOtioProjectImpl(includeChapters: Boolean) {
        val project = activeProject.value ?: return
        val clips = activeClips.value
        val motions = activeMotionOverlays.value
        val subtitleCues = activeSubtitleCues.value
        val chapters = if (includeChapters) activeChapters.value.chapters else emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            val file = OtioProjectExporter.exportToFile(
                context = getApplication(),
                project = project,
                clips = clips,
                motions = motions,
                subtitleCues = subtitleCues,
                chapters = chapters
            )
            _otioExportPath.value = file.absolutePath
            _planSummaryNote.value = "已导出 OpenTimelineIO 工程文件：${file.name}（兼容 DaVinci / Premiere / Final Cut" +
                if (chapters.isNotEmpty()) "，含 ${chapters.size} 个章节标记）" else "）"
        }
    }


internal fun MainViewModel.startBatchExportImpl(selectedRatios: Collection<ExportAspectRatio>, burnSubtitlesAndBadge: Boolean) {
        if (_batchExport.value.isActive || _exportStatus.value is ExportStatus.Running) return
        val project = activeProject.value ?: return
        val selectedClips = activeClips.value
            .filter { it.includeInEdit }
            .sortedBy { it.timelineOrder }
        if (selectedClips.isEmpty()) return
        // 任务卡 07：失效 / 待补脱敏的换画面关联与单画幅导出共用同一门禁，先阻止危险批量导出并提示修复。
        val pictureBlockers = pictureReplacementExportBlockers()
        if (pictureBlockers.isNotEmpty()) {
            _pictureReplacementMessage.value = "无法导出：${pictureBlockers.first()}"
            return
        }
        val state = BatchExportLogic.start(selectedRatios, project.title, burnSubtitlesAndBadge) ?: return
        batchExportSnapshot = BatchExportSnapshot(
            projectId = project.id,
            projectTitle = project.title,
            clips = selectedClips,
            pictureReplacements = currentResolvedPictureReplacements(),
            bgmTrack = BgmTrack.fromNameSafe(project.bgmTrack),
            customBgmPath = project.customBgmPath,
            colorLut = ColorLutPreset.fromNameSafe(project.colorLut),
            blurPasserbyFaces = project.blurPasserbyFaces,
            motionOverlays = activeMotionOverlays.value,
            sfxEvents = activeSfxEvents.value,
            subtitleCues = activeSubtitleCues.value,
            subtitleStyle = SubtitleStylePreset.fromNameSafe(project.subtitleStyle),
            aiDisclosureEnabled = _vlmConfig.value.aiDisclosureEnabled,
            voiceEnhanceDspEnabled = _vlmConfig.value.voiceEnhanceDspEnabled,
            sensitiveRedactionEnabled = _vlmConfig.value.sensitiveRedactionEnabled,
            chapterCount = activeChapters.value.chapters.size,
            burnSubtitlesAndBadge = burnSubtitlesAndBadge
        )
        batchRunToken += 1
        _batchExport.value = state
        runBatchExportItem(state.activeIndex, batchRunToken)
    }


internal fun MainViewModel.skipFailedBatchItemImpl() {
        val current = _batchExport.value
        if (!current.isAwaitingDecision) return
        val next = BatchExportLogic.skipFailed(current)
        if (next === current) return
        _batchExport.value = next
        if (next.phase == BatchPhase.RUNNING) {
            runBatchExportItem(next.activeIndex, batchRunToken)
        }
    }


internal fun MainViewModel.retryFailedBatchItemImpl() {
        val current = _batchExport.value
        if (!current.isAwaitingDecision) return
        val next = BatchExportLogic.retryFailed(current)
        if (next === current) return
        _batchExport.value = next
        runBatchExportItem(next.activeIndex, batchRunToken)
    }


internal fun MainViewModel.retryUnfinishedBatchItemsImpl() {
        if (batchExportSnapshot == null) return
        val current = _batchExport.value
        val next = BatchExportLogic.requeueUnfinished(current) ?: return
        batchRunToken += 1
        _batchExport.value = next
        runBatchExportItem(next.activeIndex, batchRunToken)
    }


internal fun MainViewModel.runBatchExportItem(index: Int, token: Int) {
        val snap = batchExportSnapshot ?: return
        val state = _batchExport.value
        val item = state.items.getOrNull(index) ?: return
        if (index != state.activeIndex) return
        val ratio = item.ratio
        val tag = BatchExportLogic.aspectFileTag(ratio)
        val burn = snap.burnSubtitlesAndBadge
        val exportStartedAt = System.currentTimeMillis()
        val linkedReceipt = activeProject.value?.takeIf { it.id == snap.projectId }?.let { project ->
            prepareExportLinkedReceipt(project, snap.clips, exportStartedAt, "BATCH_${tag}")
        }
        PictureReplacementExporter.exportClips(
            context = getApplication(),
            clips = snap.clips,
            pictureReplacements = snap.pictureReplacements,
            bgmTrack = snap.bgmTrack,
            customBgmPath = snap.customBgmPath,
            colorLut = snap.colorLut,
            aspectRatio = ratio,
            ambiencePath = activeAmbiencePath(snap.projectId),
            ambienceGain = _ambienceType.value.defaultGain.takeIf { it > 0f } ?: 0.10f,
            reframeMode = _reframeMode.value,
            brandingConfig = _brandingConfig.value,
            blurPasserbyFaces = snap.blurPasserbyFaces,
            motionOverlays = snap.motionOverlays,
            sfxEvents = snap.sfxEvents,
            subtitleCues = snap.subtitleCues,
            subtitleStyle = snap.subtitleStyle,
            aiDisclosureEnabled = snap.aiDisclosureEnabled,
            burnSubtitlesAndBadge = burn,
            projectTitle = snap.projectTitle,
            voiceEnhanceDspEnabled = snap.voiceEnhanceDspEnabled,
            sensitiveRedactionEnabled = snap.sensitiveRedactionEnabled,
            outputAspectTag = tag,
            mp4MetadataEntries = linkedReceipt?.metadataEntries?.map { it.key to it.value }.orEmpty(),
            onTelemetry = { rawBytes, edgeMs, blurCount ->
                viewModelScope.launch {
                    repository.recordTelemetry(
                        projectId = snap.projectId,
                        taskType = "MEDIA3_EXPORT",
                        engineLabel = "Media3+${snap.colorLut.name}+${ratio.name}${if (snap.blurPasserbyFaces) "+FaceGuard($blurCount)" else ""}",
                        rawVideoBytes = rawBytes,
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = edgeMs,
                        cloudLatencyMs = 0L,
                        toolStepsCount = snap.clips.size,
                        note = "批量导出成片 [${ratio.displayName} · $tag] (burn=$burn, chapters=${snap.chapterCount})"
                    )
                }
            },
            onProgress = { pct ->
                if (token == batchRunToken) {
                    _batchExport.value = BatchExportLogic.updateProgress(_batchExport.value, index, pct)
                }
            },
            onSuccess = { path, galleryUri, savedToGallery, galleryError ->
                if (token != batchRunToken) return@exportClips
                linkedReceipt?.let { ExportReceiptStore.remember(getApplication<Application>(), path, it) }
                recordExportOutcome(success = true, startedAtMs = exportStartedAt)
                viewModelScope.launch {
                    repository.updateLastExportPath(snap.projectId, path)
                }
                val next = BatchExportLogic.onItemSuccess(
                    state = _batchExport.value,
                    index = index,
                    outputPath = path,
                    galleryUri = galleryUri,
                    savedToGallery = savedToGallery,
                    galleryError = if (savedToGallery) "" else ExportRecoveryLogic.formatGalleryFailure(galleryError)
                )
                if (next === _batchExport.value) return@exportClips
                _batchExport.value = next
                if (next.phase == BatchPhase.RUNNING) {
                    runBatchExportItem(next.activeIndex, token)
                }
            },
            onError = { err ->
                if (token != batchRunToken) return@exportClips
                recordExportOutcome(success = false, startedAtMs = exportStartedAt)
                _batchExport.value = BatchExportLogic.onItemError(_batchExport.value, index, err)
            }
        )
    }


internal fun MainViewModel.exportTimelineMp4Impl(burnSubtitlesAndBadge: Boolean) {
        if (_batchExport.value.isActive) return
        val project = activeProject.value ?: return
        startTimelineExport(
            project = project,
            clips = activeClips.value,
            motionOverlays = activeMotionOverlays.value,
            sfxEvents = activeSfxEvents.value,
            subtitleCues = activeSubtitleCues.value,
            burnSubtitlesAndBadge = burnSubtitlesAndBadge
        )
    }


internal fun MainViewModel.startTimelineExport(project: ProjectEntity, clips: List<ClipEntity>, motionOverlays: List<MotionOverlayEntity>, sfxEvents: List<SfxEventEntity>, subtitleCues: List<SubtitleCueEntity>, burnSubtitlesAndBadge: Boolean = true) {
        // S01：单次导出运行中 / 批量运行中忽略重复点击，避免并发 Transformer 争用编码器或旧回调覆盖新状态。
        if (_exportStatus.value is ExportStatus.Running || _batchExport.value.isActive) return
        val projectId = project.id
        val bgmTrack = BgmTrack.fromNameSafe(project.bgmTrack)
        val colorLut = ColorLutPreset.fromNameSafe(project.colorLut)
        val subtitleStyle = SubtitleStylePreset.fromNameSafe(project.subtitleStyle)
        val aspectRatio = ExportAspectRatio.fromNameSafe(project.aspectRatio)
        val blurPasserby = project.blurPasserbyFaces
        val selectedClips = clips
            .filter { it.includeInEdit }
            .sortedBy { it.timelineOrder }

        if (selectedClips.isEmpty()) {
            _exportStatus.value = ExportStatus.Failed("当前时间线没有启用的片段，请至少保留一段素材")
            return
        }

        // 任务卡 07 · 换画面门禁：失效 / 重叠 / 源片太短 / 脱敏无法保证的关联都在此处阻止危险导出并提示修复；
        // 导出失败不会修改工程、不会删除已有成片（新文件名另存，失败只报错）。
        val pictureResolved = currentResolvedPictureReplacements()
        val pictureBlockers = PictureReplacementEngine.exportBlockingIssues(pictureResolved)
        if (pictureBlockers.isNotEmpty()) {
            val msg = "无法导出：${pictureBlockers.first()}"
            _exportStatus.value = ExportStatus.Failed(msg)
            _pictureReplacementMessage.value = msg
            return
        }

        singleExportRunToken += 1
        val token = singleExportRunToken
        _exportStatus.value = ExportStatus.Running(5)
        val exportStartedAt = System.currentTimeMillis()
        val linkedReceipt = prepareExportLinkedReceipt(
            project = project,
            exportedClips = selectedClips,
            issuedAtMs = exportStartedAt,
            variantLabel = "SINGLE_${aspectRatio.name}"
        )
        PictureReplacementExporter.exportClips(
            context = getApplication(),
            clips = selectedClips,
            pictureReplacements = pictureResolved,
            bgmTrack = bgmTrack,
            customBgmPath = project.customBgmPath,
            colorLut = colorLut,
            aspectRatio = aspectRatio,
            ambiencePath = activeAmbiencePath(projectId),
            ambienceGain = _ambienceType.value.defaultGain.takeIf { it > 0f } ?: 0.10f,
            reframeMode = _reframeMode.value,
            brandingConfig = _brandingConfig.value,
            blurPasserbyFaces = blurPasserby,
            motionOverlays = motionOverlays,
            sfxEvents = sfxEvents,
            subtitleCues = subtitleCues,
            subtitleStyle = subtitleStyle,
            aiDisclosureEnabled = _vlmConfig.value.aiDisclosureEnabled,
            burnSubtitlesAndBadge = burnSubtitlesAndBadge,
            projectTitle = project.title,
            voiceEnhanceDspEnabled = _vlmConfig.value.voiceEnhanceDspEnabled,
            sensitiveRedactionEnabled = _vlmConfig.value.sensitiveRedactionEnabled,
            mp4MetadataEntries = linkedReceipt.metadataEntries.map { it.key to it.value },
            onTelemetry = { rawBytes, edgeMs, blurCount ->
                viewModelScope.launch {
                    repository.recordTelemetry(
                        projectId = projectId,
                        taskType = "MEDIA3_EXPORT",
                        engineLabel = "Media3+${colorLut.name}+${aspectRatio.name}${if (blurPasserby) "+FaceGuard($blurCount)" else ""}",
                        rawVideoBytes = rawBytes,
                        cloudPayloadBytes = 0L,
                        edgeLatencyMs = edgeMs,
                        cloudLatencyMs = 0L,
                        toolStepsCount = selectedClips.size,
                        note = "导出成片 ($burnSubtitlesAndBadge)"
                    )
                }
            },
            onProgress = { pct ->
                if (token == singleExportRunToken && _exportStatus.value is ExportStatus.Running) {
                    _exportStatus.value = ExportStatus.Running(pct)
                }
            },
            onSuccess = { path, galleryUri, savedToGallery, galleryError ->
                // 过期回调（已开始新导出 / 已切项目）不得改写当前状态、路径与回执
                if (token != singleExportRunToken || _activeProjectId.value != projectId) return@exportClips
                // 导出器已完成可读校验通过并提交唯一最终文件：此时才写入回执与 lastExportPath
                ExportReceiptStore.remember(getApplication<Application>(), path, linkedReceipt)
                viewModelScope.launch {
                    repository.updateLastExportPath(projectId, path)
                }
                recordExportOutcome(success = true, startedAtMs = exportStartedAt)
                recordStyleDnaObservation(
                    source = "EXPORT",
                    project = activeProject.value ?: project,
                    clips = activeClips.value
                )
                _exportStatus.value = ExportStatus.Success(
                    outputPath = path,
                    aiDisclosed = _vlmConfig.value.aiDisclosureEnabled,
                    galleryUri = galleryUri,
                    savedToGallery = savedToGallery,
                    galleryError = if (savedToGallery) null else ExportRecoveryLogic.formatGalleryFailure(galleryError),
                    galleryTitle = project.title,
                    galleryAspectTag = ""
                )
            },
            onError = { err ->
                if (token != singleExportRunToken || _activeProjectId.value != projectId) return@exportClips
                recordExportOutcome(success = false, startedAtMs = exportStartedAt)
                _exportStatus.value = ExportStatus.Failed(ExportRecoveryLogic.formatCompositionFailure(err))
            }
        )
    }


/**
 * S01：本地成片已通过可读校验、但上次写入系统相册失败时，仅对同一本地成片重试写入相册。
 * 不重新合成、不覆盖成片、不改变 lastExportPath / 回执；重复点击在飞行中忽略；过期状态直接放弃。
 */
internal fun MainViewModel.retryGallerySaveImpl() {
        val current = _exportStatus.value as? ExportStatus.Success ?: return
        if (current.savedToGallery || current.galleryRetryInFlight) return
        if (File(current.outputPath).let { !it.exists() || !it.isFile || it.length() <= 0L }) return
        val token = singleExportRunToken
        _exportStatus.value = current.copy(galleryRetryInFlight = true)
        viewModelScope.launch(Dispatchers.IO) {
            val published = GalleryMediaPublisher.publishVideoToGallery(
                context = getApplication(),
                sourceMp4 = File(current.outputPath),
                displayTitle = current.galleryTitle,
                aspectTag = current.galleryAspectTag
            )
            withContext(Dispatchers.Main) {
                if (token != singleExportRunToken) return@withContext
                val latest = _exportStatus.value as? ExportStatus.Success ?: return@withContext
                if (latest.outputPath != current.outputPath) return@withContext
                _exportStatus.value = if (published.success) {
                    latest.copy(
                        galleryUri = published.uri,
                        savedToGallery = true,
                        galleryError = null,
                        galleryRetryInFlight = false
                    )
                } else {
                    latest.copy(
                        galleryUri = null,
                        savedToGallery = false,
                        galleryError = ExportRecoveryLogic.formatGalleryFailure(published.error),
                        galleryRetryInFlight = false
                    )
                }
            }
        }
    }


internal fun MainViewModel.createMediaIntentImpl(filePath: String, shareMode: Boolean) : Intent? {
        val file = File(filePath)
        if (!file.exists()) return null
        val context = getApplication<Application>()
        val uri = FileProvider.getUriForFile(
            context,
            "com.cuelens.app.fileprovider",
            file
        )
        return if (shareMode) {
            Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "video/mp4")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }


internal fun MainViewModel.createFileShareIntentImpl(filePath: String, mimeType: String) : Intent? {
        val file = File(filePath)
        if (!file.exists()) return null
        val context = getApplication<Application>()
        val uri = FileProvider.getUriForFile(context, "com.cuelens.app.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

