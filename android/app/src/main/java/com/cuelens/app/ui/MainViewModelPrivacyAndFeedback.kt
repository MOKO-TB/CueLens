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
import com.cuelens.app.cloud.DemoQuickStartState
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
import com.cuelens.app.benchmark.TrialBenchmarkRecord
import com.cuelens.app.data.FeedbackPanelPreferences
import com.cuelens.app.data.FeedbackPanelFileExporter
import com.cuelens.app.data.TrialBenchmarkFileExporter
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


internal fun MainViewModel.pushRedactionUndo(clipId: Long, before: List<ManualRedactionRegion>) {
        val stack = redactionUndoStacks.getOrPut(clipId) { ArrayDeque() }
        stack.addLast(before)
        while (stack.size > 30) stack.removeFirst()
        _redactionUndoRevision.value += 1
    }


internal fun MainViewModel.mutateRedaction(clipId: Long, message: ((before: Int, after: Int) -> String?)? = null, transform: (List<ManualRedactionRegion>) -> List<ManualRedactionRegion>) {
        viewModelScope.launch {
            val clip = repository.getClip(clipId) ?: return@launch
            val before = ManualRedactionCodec.decode(clip.manualRedactRegionsJson)
            val after = transform(before)
            if (after == before) {
                message?.invoke(before.size, after.size)?.let { _feedbackMessage.value = it }
                return@launch
            }
            pushRedactionUndo(clipId, before)
            repository.updateClipManualRedactRegions(clipId, ManualRedactionCodec.encode(after))
            message?.invoke(before.size, after.size)?.let { _feedbackMessage.value = it }
        }
    }


internal fun MainViewModel.addManualRedactionRegionImpl(clipId: Long, region: ManualRedactionRegion) {
        mutateRedaction(clipId, message = { _, after ->
            val kind = if (region.source == RedactionSource.TEMPLATE) "模板补框" else "手动脱敏框"
            "已添加$kind（${region.originLabel()} · ${region.effect.displayName} · ${region.timeLabel()}），当前片段共 $after 个；预览与导出均生效"
        }) { list -> list + ManualRedactionCodec.normalize(region) }
    }


internal fun MainViewModel.removeManualRedactionRegionImpl(clipId: Long, regionId: String) {
        mutateRedaction(clipId, message = { _, after ->
            "已删除脱敏框，当前片段剩余 $after 个（误删可用「撤销上一步」恢复）"
        }) { list ->
            list.filterNot { it.id == regionId }
        }
    }


internal fun MainViewModel.clearManualRedactionRegionsImpl(clipId: Long) {
        mutateRedaction(clipId, message = { before, _ ->
            if (before > 0) "已清除该片段 $before 个脱敏框（含自动敏感框，可撤销；需要时点「重新扫描」）" else null
        }) { emptyList() }
    }


internal fun MainViewModel.mergeManualRedactionRegionsImpl(clipId: Long) {
        mutateRedaction(clipId, message = { before, after ->
            when {
                before == after -> "没有可合并的重叠脱敏框"
                else -> "已合并重叠脱敏框：$before → $after 个"
            }
        }) { list -> ManualRedactionCodec.mergeOverlapping(list) }
    }


internal fun MainViewModel.undoManualRedactionImpl(clipId: Long) {
        viewModelScope.launch {
            val stack = redactionUndoStacks[clipId] ?: return@launch
            val previous = stack.removeLastOrNull() ?: return@launch
            repository.updateClipManualRedactRegions(clipId, ManualRedactionCodec.encode(previous))
            _redactionUndoRevision.value += 1
            _feedbackMessage.value = "已撤销上一步脱敏操作，当前片段共 ${previous.size} 个框"
        }
    }


internal fun MainViewModel.analyzeSensitiveRegionsImpl() {
        if (_isAnalyzingSensitiveRegions.value) return
        if (!_vlmConfig.value.sensitiveRedactionEnabled) {
            _sensitiveScanMessage.value = "敏感信息脱敏已关闭：请先在设置 / 隐私面板或「敏感信息脱敏」卡片中开启后再扫描"
            return
        }
        val included = activeClips.value
            .filter { it.includeInEdit && it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedBy { it.timelineOrder }
        if (included.isEmpty()) {
            _sensitiveScanMessage.value = "当前时间线没有启用的片段可供扫描"
            return
        }
        launchSensitiveScan(included, autoTriggered = false)
    }


internal fun MainViewModel.clearAutoSensitiveRegionsImpl() {
        if (_isAnalyzingSensitiveRegions.value) {
            _sensitiveScanMessage.value = "正在扫描中，请等待扫描完成后再清除自动框"
            return
        }
        viewModelScope.launch {
            val included = activeClips.value.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
            var removed = 0
            var affectedClips = 0
            included.forEach { snapshot ->
                val clip = repository.getClip(snapshot.id) ?: return@forEach
                val existing = ManualRedactionCodec.decode(clip.manualRedactRegionsJson)
                val autoCount = existing.count { it.isAutoSensitive }
                if (autoCount == 0) return@forEach
                val next = existing.filterNot { it.isAutoSensitive }
                pushRedactionUndo(clip.id, existing)
                repository.updateClipSensitiveScan(
                    clipId = clip.id,
                    regionsJson = ManualRedactionCodec.encode(next),
                    scanJson = clip.sensitiveScanJson
                )
                removed += autoCount
                affectedClips++
            }
            _sensitiveScanMessage.value = if (removed > 0) {
                "已清除 $affectedClips 段素材上的 $removed 个自动敏感脱敏框（手动 / 模板框保留，可撤销）；扫描记录保留，不会自动加回，需要时可点「重新扫描」"
            } else {
                "当前没有自动敏感脱敏框可清除"
            }
        }
    }


internal fun MainViewModel.launchSensitiveScan(clipsSnapshot: List<ClipEntity>, autoTriggered: Boolean) {
        if (clipsSnapshot.isEmpty()) return
        _isAnalyzingSensitiveRegions.value = true
        _sensitiveScanMessage.value = null
        _sensitiveScanProgress.value = 0 to clipsSnapshot.size
        viewModelScope.launch {
            var scannedClips = 0
            var noFrameClips = 0
            var autoTotal = 0
            var manualKeptTotal = 0
            val categoryCounts = LinkedHashMap<SensitiveCategory, Int>()
            SensitiveCategory.entries.forEach { categoryCounts[it] = 0 }
            try {
                clipsSnapshot.forEachIndexed { idx, snapshot ->
                    _sensitiveScanProgress.value = idx to clipsSnapshot.size
                    val latest = repository.getClip(snapshot.id) ?: return@forEachIndexed
                    val endMs = if (latest.trimEndMs > 0L) latest.trimEndMs else latest.durationMs
                    val result = withContext(Dispatchers.IO) {
                        EdgeSensitiveRegionEngine.scanClip(
                            filePath = latest.filePath,
                            trimStartMs = latest.trimStartMs,
                            trimEndMs = endMs
                        )
                    }
                    val existing = ManualRedactionCodec.decode(latest.manualRedactRegionsJson)
                    val merged = SensitiveRedactionRules.mergeAutoScan(existing, result.detectedRegions)
                    val autoRegions = SensitiveRedactionRules.autoSensitiveRegions(merged)
                    // 显式重扫才压入撤销栈（自动首扫不改动任何已有用户区域）
                    if (!autoTriggered && merged != existing) {
                        pushRedactionUndo(latest.id, existing)
                    }
                    val info = result.info.copy(autoRegions = autoRegions.size)
                    repository.updateClipSensitiveScan(
                        clipId = latest.id,
                        regionsJson = ManualRedactionCodec.encode(merged),
                        scanJson = SensitiveRedactionRules.encodeScanInfo(info)
                    )
                    scannedClips++
                    if (result.info.noFrame) noFrameClips++
                    autoTotal += autoRegions.size
                    manualKeptTotal += merged.size - autoRegions.size
                    autoRegions.forEach { region ->
                        region.category?.let { cat -> categoryCounts[cat] = (categoryCounts[cat] ?: 0) + 1 }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 单段失败已在引擎内按「未能抽帧」处理；此处兜底，不阻塞后续片段与导出
            } finally {
                _isAnalyzingSensitiveRegions.value = false
                _sensitiveScanProgress.value = null
            }
            if (scannedClips == 0) {
                _sensitiveScanMessage.value = "未能扫描任何片段（原片不存在或已被移除）"
                return@launch
            }
            val countsText = SensitiveRedactionRules.formatCounts(categoryCounts)
            val noFrameNote = if (noFrameClips > 0) "；$noFrameClips 段未能抽取画面帧（已跳过）" else ""
            val keptNote = if (manualKeptTotal > 0) "；手动 / 模板框 $manualKeptTotal 个保持不变" else ""
            _sensitiveScanMessage.value = when {
                autoTriggered && autoTotal > 0 ->
                    "已自动扫描 $scannedClips 段素材：生成 $autoTotal 个敏感脱敏框（$countsText），已进入预览与导出；" +
                        "结果来自像素启发式、不含 OCR，请人工核对（误报可在预览编辑中点按删除或在本卡片列表中删除）$keptNote$noFrameNote"
                autoTriggered ->
                    "已自动扫描 $scannedClips 段素材：未发现可信的敏感区域候选$noFrameNote。若画面确有车牌 / 门牌地址 / 证件 / 手机屏幕通知，" +
                        "可用四类手动框模板或手绘框补打（点为预览中的「手动脱敏」）$keptNote"
                autoTotal > 0 ->
                    "已重新扫描 $scannedClips 段素材：自动敏感脱敏框 $autoTotal 个（$countsText），已进入预览与导出，请人工核对，误报可删除$keptNote$noFrameNote"
                else ->
                    "已重新扫描 $scannedClips 段素材：未发现可信的敏感区域候选$noFrameNote。可用四类手动框模板或手绘框补打$keptNote"
            }
            // 通知预览播放器刷新（重置片段状态 / 重新绘制脱敏层）
            _previewRevision.value += 1
        }
    }


internal fun MainViewModel.rebuildVisualSemanticIndexImpl() {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val visionRouter = EdgeVisionAndroidLoader.from(app)
            // 现有 24 维低层特征索引始终保留（回退与旧展示都依赖它）；MobileCLIP 仅在可插拔后端真正启用时追加
            val semanticService = SemanticAlbumServices.service(app)
            val neuralActive = semanticService.isNeuralActive()
            val all = repository.getAllClipsOnce()
            var updated = 0
            var neuralIndexed = 0
            all.forEach { clip ->
                if (clip.visualEmbedding.isBlank() && File(clip.filePath).exists()) {
                    val profile = EdgeVisualSemanticEngine.analyzeClipVisuals(clip.filePath, clip.durationMs, visionRouter)
                    if (profile != null) {
                        repository.updateClipVisualSemantics(
                            clipId = clip.id,
                            tagsCsv = profile.tags.joinToString(","),
                            embeddingCsv = EdgeVisualSemanticEngine.encodeEmbeddingCsv(profile.embedding)
                        )
                        updated++
                    }
                }
                if (neuralActive && semanticService.cachedEmbedding(clip) == null &&
                    MobileClipKeyframeExtractor.indexClipIfActive(semanticService, clip)
                ) {
                    neuralIndexed++
                }
            }
            if (updated > 0 || neuralIndexed > 0) {
                _planSummaryNote.value = when {
                    !neuralActive -> "已完成 $updated 段素材的 24 维视觉语义索引"
                    neuralIndexed > 0 -> "已完成 $updated 段素材的 24 维视觉语义索引；MobileCLIP 语义向量已缓存 $neuralIndexed 段"
                    else -> "已完成 $updated 段素材的 24 维视觉语义索引；MobileCLIP 向量均已缓存"
                }
            }
        }
    }


internal fun MainViewModel.refreshStorageHealthAndTrashImpl() {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val trash = RecycleBinManager.loadItems(app)
            _recycledClips.value = trash

            val allProjectsList = repository.getAllProjectsOnce()
            val allClipsList = repository.getAllClipsOnce()
            val refs = buildSet<String> {
                allClipsList.forEach { clip ->
                    if (clip.thumbnailPath.isNotBlank()) add(clip.thumbnailPath)
                    if (clip.voiceoverPath.isNotBlank()) add(clip.voiceoverPath)
                    if (clip.filePath.isNotBlank()) add(clip.filePath)
                }
                allProjectsList.forEach { proj ->
                    if (proj.customBgmPath.isNotBlank()) add(proj.customBgmPath)
                    val ambPath = activeAmbiencePath(proj.id)
                    if (ambPath.isNotBlank()) add(ambPath)
                }
            }
            val report = StorageHealthEngine.scanOrphans(
                filesDir = app.filesDir,
                cacheDir = app.cacheDir,
                referencedPaths = refs,
                activeAmbiencePath = _activeProjectId.value?.let { activeAmbiencePath(it) }.orEmpty(),
                keepTimelapseFrames = false
            )
            _storageHealthReport.value = report
        }
    }


internal fun MainViewModel.cleanOrphanFilesImpl() {
        val current = _storageHealthReport.value ?: return
        if (current.orphans.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            _isCleaningStorage.value = true
            try {
                val app = getApplication<Application>()
                val res = StorageHealthEngine.cleanOrphans(app.filesDir, app.cacheDir, current.orphans)
                _privacyDataMessage.value =
                    "已安全清理 ${res.deletedCount} 个孤儿文件，释放约 ${PrivacyDataFlowBuilder.formatBytes(res.freedBytes)}。"
                _privacyDataRevision.value += 1
                refreshStorageHealthAndTrash()
            } finally {
                _isCleaningStorage.value = false
            }
        }
    }


internal fun MainViewModel.restoreRecycledClipImpl(item: RecycledClipItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val projectExists = repository.getProject(item.originalProjectId) != null
            val targetProjectId = when {
                projectExists -> item.originalProjectId
                _activeProjectId.value != null -> _activeProjectId.value!!
                else -> repository.getAllProjectsOnce().firstOrNull()?.id
            }
            if (targetProjectId == null) {
                _privacyDataMessage.value = "请先创建一个项目后再恢复该片段。"
                return@launch
            }
            val restored = RecycleBinManager.restoreClipEntity(app, item, targetProjectId)
            if (restored != null) {
                val newId = repository.insertClipDirect(restored)
                _selectedPreviewClipId.value = newId
                _privacyDataMessage.value = "已恢复片段「${item.displayLabel}」。"
                _privacyDataRevision.value += 1
                refreshStorageHealthAndTrash()
            } else {
                _privacyDataMessage.value = "恢复失败：回收站快照已损坏。"
            }
        }
    }


internal fun MainViewModel.deleteRecycledClipPermanentlyImpl(item: RecycledClipItem) {
        viewModelScope.launch(Dispatchers.IO) {
            RecycleBinManager.permanentlyDelete(getApplication(), item.id)
            _privacyDataMessage.value = "已彻底销毁「${item.displayLabel}」。"
            _privacyDataRevision.value += 1
            refreshStorageHealthAndTrash()
        }
    }


internal fun MainViewModel.emptyRecycleBinImpl() {
        viewModelScope.launch(Dispatchers.IO) {
            val count = RecycleBinManager.emptyTrash(getApplication())
            _privacyDataMessage.value = "已清空回收站，彻底移除 $count 条记录。"
            _privacyDataRevision.value += 1
            refreshStorageHealthAndTrash()
        }
    }


internal fun MainViewModel.wipeAllLocalDataImpl() {
        if (_isWipingData.value) return
        viewModelScope.launch {
            _isWipingData.value = true
            try {
                val result: LocalDataWipeResult = LocalDataWiper.wipeAll(getApplication())
                _demoQuickStart.value = DemoQuickStartState()
                _demoQuickStartNotice.value = null
                // 内存态复位：配置（Key 已清空）、反馈面板、校准存储、当前项目与剪辑会话
                _vlmConfig.value = repository.loadVlmConfig()
                synchronized(feedbackPreferences) { feedbackPreferences.clear() }
                synchronized(styleDnaPreferences) { styleDnaPreferences.clear() }
                _styleDnaProfile.value = styleDnaPreferences.store().computeProfile()
                _styleDnaAppliedBanner.value = null
                feedbackPanelPreferences.restore()
                _feedbackPanel.value = feedbackPanelPreferences.store().snapshot()
                _feedbackExportFiles.value = emptyList()
                trialBenchmarkPreferences.restore()
                _trialBenchmark.value = trialBenchmarkPreferences.store().snapshot()
                _trialBenchmarkExportFiles.value = emptyList()
                _trialBenchmarkMessage.value = null
                _aiTransparencyExportFiles.value = emptyList()
                resetSettingsBackedStateAfterWipe()
                _creationReceiptExportFiles.value = emptyList()
                _creationReceiptMessage.value = null
                redactionUndoStacks.clear()
                _redactionUndoRevision.value += 1
                clearUndoHistory()
                clearVersionSwitchCheckpoint()
                _agentChatMessages.value = emptyList()
                _agentToolSteps.value = emptyList()
                _lastCutDiff.value = null
                _planSummaryNote.value = null
                _edgeNarrativeDraft.value = null
                _otioExportPath.value = null
                _subtitleExportPath.value = null
                _telemetryCsvPath.value = null
                _chapterExportPath.value = null
                _chapterMessage.value = null
                _activeTranscript.value = null
                _activeProjectId.value = null
                _selectedPreviewClipId.value = null
                _lockedSlotId.value = null
                _currentTab.value = CueTab.PROJECTS
                _exportStatus.value = ExportStatus.Idle
                _storageHealthReport.value = null
                _recycledClips.value = emptyList()
                LocalDataWiper.refreshWidgetAfterWipe(getApplication())
                _privacyDataMessage.value =
                    "已清除全部本地数据：${result.prefsCleared.size} 组偏好设置、${result.filesDeleted} 项文件/目录，释放约 " +
                        PrivacyDataFlowBuilder.formatBytes(result.bytesFreed) +
                        "；项目与片段元数据已清空。系统相册中已导出的成片不受影响。"
                _privacyDataRevision.value += 1
            } catch (e: Exception) {
                _privacyDataMessage.value = "清除本地数据失败：${e.message ?: "未知错误"}，请重试"
            } finally {
                _isWipingData.value = false
            }
        }
    }


internal fun MainViewModel.clearFeedbackCalibrationImpl() {
        viewModelScope.launch {
            // 同时清空内存中的校准存储与 SharedPreferences，避免下次 persist 又写回
            synchronized(feedbackPreferences) { feedbackPreferences.clear() }
            _calibrationRevision.value += 1
            _privacyDataMessage.value = "已清除反馈校准数据（景别 / 画质纠正与提示反馈）"
            _privacyDataRevision.value += 1
        }
    }


internal fun MainViewModel.clearConsentAuditLogImpl() {
        PrivacyConsentStore.resetAllConsents(app)
        resetFeedbackInviteFlags()
        _privacyDataMessage.value = "已清除隐私授权审计日志；相关访问下次使用前会重新弹出说明"
        _privacyDataRevision.value += 1
    }


internal fun MainViewModel.clearApiKeyImpl() {
        val current = _vlmConfig.value
        if (!current.hasValidKey) return
        saveConfig(current.copy(apiKey = ""))
        _privacyDataMessage.value = "已清除本机保存的 API Key，云端路径全部关闭"
        _privacyDataRevision.value += 1
    }


internal fun MainViewModel.clearExportReceiptsImpl() {
        val app = getApplication<Application>()
        ExportReceiptStore.clear(app)
        _creationReceiptExportFiles.value = emptyList()
        _creationReceiptMessage.value = null
        _privacyDataMessage.value = "已清除本机导出回执记录（不影响已导出的成片与系统相册）"
        _privacyDataRevision.value += 1
    }


internal fun MainViewModel.mutateFeedbackPanel(block: (FeedbackPanelStore) -> Unit) {
        val store = feedbackPanelPreferences.store()
        block(store)
        feedbackPanelPreferences.persist()
        _feedbackPanel.value = store.snapshot()
    }


internal fun MainViewModel.submitTrialFeedbackImpl(input: TrialFeedbackInput) {
        viewModelScope.launch(Dispatchers.IO) {
            val snap = feedbackPanelPreferences.store().snapshot()
            val context = AnonymousContextBuilder.build(
                deviceModel = Build.MODEL ?: "",
                androidVersion = Build.VERSION.RELEASE ?: "",
                appVersionName = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "" }
                    .getOrDefault(""),
                hasApiKey = _vlmConfig.value.apiKey.isNotBlank(),
                exportSuccessCount = snap.exportSuccessCount,
                exportFailCount = snap.exportFailCount,
                exportDurationSamplesMs = snap.exportDurationSamplesMs,
                telemetryRecords = repository.getTelemetryRecords()
            )
            synchronized(feedbackPanelPreferences) {
                val store = feedbackPanelPreferences.store()
                val added = store.addFeedback(input, context)
                if (added != null) feedbackPanelPreferences.persist()
                _feedbackPanel.value = store.snapshot()
                _feedbackPanelMessage.value = if (added != null) "已收录反馈 #${added.id}（仅存本机，共 ${store.snapshot().feedbacks.size} 条）" else "提交失败：请先选择整体满意度（1–5 星）"
            }
        }
    }


internal fun MainViewModel.deleteFeedbackImpl(id: Long) {
        mutateFeedbackPanel { if (it.deleteFeedback(id)) _feedbackPanelMessage.value = "已删除反馈 #$id" }
    }


internal fun MainViewModel.saveComparisonImpl(record: ComparisonRecord) {
        var ok = false
        mutateFeedbackPanel {
            ok = if (record.id == 0L) {
                it.addComparison(record.scene, record.cueLens, record.baseline) != null
            } else {
                it.updateComparison(record)
            }
        }
        _feedbackPanelMessage.value = if (ok) {
            if (record.id == 0L) "已新增对照记录（共 ${_feedbackPanel.value.comparisons.size} 条）" else "已更新对照记录 #${record.id}"
        } else {
            "保存失败：请检查素材数 ≥ 废片数、耗时 ≥ 0、评分 1–5"
        }
    }


internal fun MainViewModel.deleteComparisonImpl(id: Long) {
        mutateFeedbackPanel { if (it.deleteComparison(id)) _feedbackPanelMessage.value = "已删除对照记录 #$id" }
    }


internal fun MainViewModel.exportFeedbackPanelImpl() {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                FeedbackPanelFileExporter.exportAll(app, feedbackPanelPreferences.store().snapshot())
            }
            result.onSuccess { files ->
                _feedbackExportFiles.value = files.allPaths
                _feedbackPanelMessage.value = "已导出 3 个匿名文件（CSV ×2 + Markdown 报告），可在「汇总与导出」中分享"
            }.onFailure { e ->
                _feedbackPanelMessage.value = "导出失败：${e.message ?: "未知错误"}"
            }
        }
    }


internal fun MainViewModel.clearFeedbackPanelImpl() {
        mutateFeedbackPanel { it.clearAllData() }
        _feedbackExportFiles.value = emptyList()
        _feedbackPanelMessage.value = "已清除全部反馈与对照评测数据（本机）"
        _privacyDataRevision.value += 1
    }


// ---------------------------------------------------------------------------
// 真人试用匿名记录（任务卡 10）
// - 记录开关默认关闭；未同意时 add/update 被存储层拒绝，但不影响拍摄、剪辑、导出等主流程；
// - 每次变更只在应用私有 SharedPreferences 中保存匿名记录与同意开关，不上传、不写日志。
// ---------------------------------------------------------------------------

internal fun MainViewModel.setTrialRecordingConsentImpl(allowed: Boolean) {
        synchronized(trialBenchmarkPreferences) {
            val store = trialBenchmarkPreferences.store()
            store.setRecordingConsent(allowed)
            trialBenchmarkPreferences.persist()
            _trialBenchmark.value = store.snapshot()
            _trialBenchmarkMessage.value = if (allowed) {
                "已同意记录匿名试用数据（仅存本机；可随时撤回、逐条删除或一键清除）"
            } else {
                "已撤回记录同意：停止记录新数据；已有 ${store.snapshot().records.size} 条记录保留，可查看或删除"
            }
        }
    }


internal fun MainViewModel.setTrialMediaSharingConsentImpl(allowed: Boolean) {
        synchronized(trialBenchmarkPreferences) {
            val store = trialBenchmarkPreferences.store()
            store.setMediaSharingConsent(allowed)
            trialBenchmarkPreferences.persist()
            _trialBenchmark.value = store.snapshot()
            _trialBenchmarkMessage.value = if (allowed) {
                "已单独同意在需要时分享原片/截图（仅本机标记；匿名试用统计导出本身不包含原片/截图）"
            } else {
                "已撤回原片/截图分享同意；不影响匿名统计导出"
            }
        }
    }


internal fun MainViewModel.addTrialBenchmarkRecordImpl(record: TrialBenchmarkRecord) {
        var added: TrialBenchmarkRecord? = null
        var consented = false
        synchronized(trialBenchmarkPreferences) {
            val store = trialBenchmarkPreferences.store()
            consented = store.snapshot().recordingConsent
            added = store.addRecord(record)
            if (added != null) trialBenchmarkPreferences.persist()
            _trialBenchmark.value = store.snapshot()
        }
        _trialBenchmarkMessage.value = when {
            added != null -> "已记录匿名试用 #${added!!.id}（仅存本机，共 ${_trialBenchmark.value.records.size} 条）"
            !consented -> "未同意记录匿名试用数据：本次未保存，不影响正常创作"
            else -> "保存失败：请检查匿名编号/版本标签格式、同组计数是否填全、分子是否不超过分母、完成与放弃原因是否一致"
        }
    }


internal fun MainViewModel.deleteTrialBenchmarkRecordImpl(id: Long) {
        synchronized(trialBenchmarkPreferences) {
            val store = trialBenchmarkPreferences.store()
            val removed = store.deleteRecord(id)
            if (removed) trialBenchmarkPreferences.persist()
            _trialBenchmark.value = store.snapshot()
            _trialBenchmarkMessage.value = if (removed) {
                "已删除匿名试用记录 #$id（本机剩余 ${store.snapshot().records.size} 条）"
            } else {
                "记录 #$id 不存在或已删除"
            }
        }
    }


internal fun MainViewModel.clearTrialBenchmarkRecordsImpl() {
        synchronized(trialBenchmarkPreferences) {
            val store = trialBenchmarkPreferences.store()
            store.clearAll()
            trialBenchmarkPreferences.persist()
            _trialBenchmark.value = store.snapshot()
            _trialBenchmarkExportFiles.value = emptyList()
            _trialBenchmarkMessage.value = "已清除全部匿名试用记录，并撤回记录与原片/截图分享同意（已导出文件不受影响）"
            _privacyDataRevision.value += 1
        }
    }


internal fun MainViewModel.exportTrialBenchmarkImpl() {
        viewModelScope.launch(Dispatchers.IO) {
            val snapshot = synchronized(trialBenchmarkPreferences) {
                trialBenchmarkPreferences.store().snapshot()
            }
            val result = runCatching {
                TrialBenchmarkFileExporter.exportAll(app, snapshot)
            }
            result.onSuccess { files ->
                _trialBenchmarkExportFiles.value = files.allPaths
                val exportDir = files.recordsCsvPath.substringBeforeLast('/')
                _trialBenchmarkMessage.value = "已导出匿名试用记录 CSV 与 Markdown 汇总报告（${snapshot.records.size} 条记录；空栏目写「待实测」），位于应用专属外部目录 $exportDir（不是系统公共 Documents；卸载应用会清除，可用下方「分享」另存到公共 Documents / 网盘）"
            }.onFailure { e ->
                _trialBenchmarkMessage.value = "导出失败：${e.message ?: "未知错误"}"
            }
        }
    }


internal fun MainViewModel.exportAiTransparencyImpl(report: AiTransparencyReport) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { AiTransparencyFileExporter.exportAll(app, report) }
            result.onSuccess { files ->
                _aiTransparencyExportFiles.value = files.allPaths
                _aiTransparencyMessage.value = "已导出 AI 决策说明（TXT + Markdown），可在「导出说明」页签分享"
            }.onFailure { e ->
                _aiTransparencyMessage.value = "导出失败：${e.message ?: "未知错误"}"
            }
        }
    }

