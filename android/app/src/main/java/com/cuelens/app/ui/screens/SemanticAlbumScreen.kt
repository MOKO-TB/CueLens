package com.cuelens.app.ui.screens

import com.cuelens.app.edge.EdgeVisualSemanticEngine
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AddToPhotos
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.content.pm.PackageManager
import com.cuelens.app.camera.ManualRangeLock
import com.cuelens.app.camera.StableRangeEvidence
import com.cuelens.app.camera.StableRangeMode
import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.camera.StableRangeTimeMath
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.MemoryClusterEngine
import com.cuelens.app.edge.semantic.SemanticAlbumServices
import com.cuelens.app.model.MemoryCluster
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.model.TimeCapsuleDraft
import com.cuelens.app.search.LegacyVisualQueryScorer
import com.cuelens.app.search.MobileClipVisualQueryScorer
import com.cuelens.app.search.UnifiedSearchEngine
import com.cuelens.app.search.UnifiedSearchIndex
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.IconButton
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.cuelens.app.ui.components.AlbumSilentThumbnail
import com.cuelens.app.ui.components.CueEmptyState
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueLineIcons
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.StableRangeControlPanel
import com.cuelens.app.ui.components.rememberStableRangePreviewState
import com.cuelens.app.ui.components.PrivacyAccessConsentDialog
import com.cuelens.app.ui.components.PrivacyAccessType
import com.cuelens.app.ui.components.PrivacyConsentStore
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.components.TimeCapsuleEntryCard
import com.cuelens.app.ui.components.UnifiedSearchExampleChips
import com.cuelens.app.ui.components.UnifiedSearchHitCard
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import com.cuelens.app.util.VideoThumbnailBox
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SemanticAlbumScreen(
    /** 任务卡 03：网格滚动位置由 MainActivity 根作用域提升持有，反复切页后保持。 */
    gridState: LazyGridState = rememberLazyGridState(),
    allClips: List<ClipEntity>,
    activeProjectId: Long? = null,
    allSubtitleCues: List<SubtitleCueEntity> = emptyList(),
    isImporting: Boolean,
    isTablet: Boolean = false,
    isWideTablet: Boolean = false,
    /** 端侧基础降噪(DSP)：仅影响详情试听，默认关闭。 */
    voiceEnhanceDspEnabled: Boolean = false,
    onImportFromGallery: (List<Uri>) -> Unit,
    onAttachVoiceNote: (Long, String) -> Unit,
    onImportClipToCurrentProject: (ClipEntity) -> Unit,
    onCreateDiaryFromCluster: (MemoryCluster) -> Unit = {},
    onRebuildVisualIndex: () -> Unit = {},
    /** 时间胶囊 · 回忆重温：相册页入口（与项目页共用同一份端侧聚合结果）。 */
    timeCapsules: List<TimeCapsuleDraft> = emptyList(),
    onOpenTimeCapsule: () -> Unit = {},
    /** 统一检索（自然语言定位）：事实 / 章节 / 时间线片段均为当前项目数据；画面 / 口述 / 声音覆盖全部素材。 */
    factChecks: List<FactCheckEntity> = emptyList(),
    chapters: List<StoryChapter> = emptyList(),
    timelineClips: List<ClipEntity> = emptyList(),
    projectTitle: String = "",
    soundHighlightEnabled: Boolean = true,
    /** 任务卡 05：稳定区间轻量证据读取（录制采样 / 历史按需分析结果）。 */
    stableRecordLookup: (ClipEntity) -> StableRangeRecord? = { null },
    /** 任务卡 05：历史素材按需分析（端侧离线、可取消）；失败抛异常，界面仍可用整段。 */
    onAnalyzeStableRange: suspend (ClipEntity) -> StableRangeEvidence = { throw IllegalStateException("未接入按需分析") },
    /** 任务卡 05：用户确认后应用所选区间（只改片段裁剪字段，不覆盖源文件）；最后一位为是否同时手动锁定。 */
    onApplyStableRange: (ClipEntity, Long, Long, Boolean) -> Unit = { _, _, _, _ -> },
    /** 任务卡 05：保存 / 解除手动锁定区间（start/end 为 null 表示解除；手动锁定优先于自动推荐）。 */
    onSaveStableRangeLock: (ClipEntity, Long?, Long?) -> Unit = { _, _, _ -> }
) {
    val context = LocalContext.current
    // 可插拔语义检索：MobileCLIP 后端启用且已缓存 512 维向量时按语义检索；否则自动回退现有 24 维特征 + 关键词/标签
    val semanticService = remember(context) { SemanticAlbumServices.service(context) }
    val semanticEngine = remember(semanticService) { semanticService.engineInfo() }
    var query by rememberSaveable { mutableStateOf("") }
    var themeDiaryDraft by remember { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(AlbumFilter.ALL) }
    var editFilter by rememberSaveable { mutableStateOf(EditFilter.ALL) }
    var view by rememberSaveable { mutableStateOf(AlbumView.ALL) }
    val focus = LocalFocusManager.current
    var detailClip by remember { mutableStateOf<ClipEntity?>(null) }
    var similarAnchorClip by remember { mutableStateOf<ClipEntity?>(null) }
    // 任务卡 03：长按缩略图无声预览（松开即停）+ 无障碍定时 3 秒预览
    var silentPreview by remember { mutableStateOf(AlbumSilentPreviewState()) }
    LaunchedEffect(silentPreview.clipId, silentPreview.timed) {
        val current = silentPreview
        val previewId = current.clipId
        if (previewId != null && current.timed) {
            delay(AlbumSilentPreviewLogic.A11Y_DURATION_MS)
            silentPreview = AlbumSilentPreviewLogic.onTimedExpired(silentPreview, previewId)
        }
    }
    BackHandler(enabled = silentPreview.active) {
        silentPreview = AlbumSilentPreviewLogic.stop(silentPreview)
    }
    var showGalleryConsent by rememberSaveable { mutableStateOf(false) }
    val memoryClusters = remember(allClips) { MemoryClusterEngine.discoverMemoryClusters(allClips) }

    // 多模态统一检索（自然语言定位片段）：与旧相册检索并存，互不影响
    var showAlbumTools by rememberSaveable { mutableStateOf(false) }
    val unifiedMode = view == AlbumView.UNIFIED
    var referenceMessage by remember { mutableStateOf<String?>(null) }
    fun resetSearch() {
        query = ""
        editFilter = EditFilter.ALL
        selectedFilter = AlbumFilter.ALL
        similarAnchorClip = null
        referenceMessage = null
        focus.clearFocus()
    }
    // 切换检索词 / 筛选条件时停止正在进行的无声预览，避免预览已不在屏幕上的素材
    LaunchedEffect(view, activeProjectId, editFilter, selectedFilter, query, similarAnchorClip) {
        if (silentPreview.active) silentPreview = AlbumSilentPreviewLogic.stop(silentPreview)
    }
    var unifiedSeekMs by remember { mutableStateOf<Long?>(null) }
    var seekNonce by remember { mutableStateOf(1) }
    val clipboard = LocalClipboardManager.current
    val visualScorer = remember(semanticService, semanticEngine) {
        if (semanticEngine.isNeuralSemantic) MobileClipVisualQueryScorer(semanticService)
        else LegacyVisualQueryScorer
    }
    val unifiedEngine = remember(
        unifiedMode, allClips, allSubtitleCues, factChecks, chapters, timelineClips,
        soundHighlightEnabled, visualScorer
    ) {
        if (unifiedMode) UnifiedSearchEngine(
            UnifiedSearchIndex(
                clips = allClips,
                subtitleCues = allSubtitleCues,
                facts = factChecks,
                chapters = chapters,
                timelineClips = timelineClips,
                soundHighlightEnabled = soundHighlightEnabled
            ),
            visualScorer
        ) else null
    }
    val unifiedResult = remember(unifiedEngine, query) { unifiedEngine?.search(query) }

    val colCount = when {
        isWideTablet -> 4
        isTablet || LocalConfiguration.current.screenWidthDp >= 390 -> 3
        else -> 2
    }

    val compactTiles = LocalConfiguration.current.run { screenWidthDp / colCount < 165 * fontScale }
    var denied by rememberSaveable { mutableStateOf(false) }
    var systemDenied by rememberSaveable { mutableStateOf(false) }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(6)
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportFromGallery(uris)
        }
    }

    val mediaPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        denied = grants.isEmpty() || grants.values.any { !it }
        systemDenied = denied
        if (!denied) galleryLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        )
    }

    fun launchSafeGalleryImport() {
        if (isImporting) return
        denied = false
        val perms = PrivacyConsentStore.galleryRuntimePermissions()
        val needRuntimePerm = perms.any {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (PrivacyConsentStore.hasConsented(context, PrivacyAccessType.GALLERY_MEDIA) && !needRuntimePerm) {
            galleryLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
            )
        } else {
            showGalleryConsent = true
        }
    }

    if (showGalleryConsent) {
        PrivacyAccessConsentDialog(
            type = PrivacyAccessType.GALLERY_MEDIA,
            onAllow = {
                showGalleryConsent = false
                PrivacyConsentStore.recordConsent(context, PrivacyAccessType.GALLERY_MEDIA)
                val perms = PrivacyConsentStore.galleryRuntimePermissions()
                val missing = perms.filter {
                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                }.toTypedArray()
                if (missing.isNotEmpty()) {
                    mediaPermLauncher.launch(missing)
                } else {
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    )
                }
            },
            onDeny = { showGalleryConsent = false; systemDenied = false; denied = true }
        )
    }

    val filtered = remember(view, activeProjectId, editFilter, allClips, query, selectedFilter, similarAnchorClip, semanticEngine) {
        if (unifiedMode) return@remember emptyList()
        val anchor = similarAnchorClip
        val base = allClips.filter { it.matchesAlbum(view, activeProjectId, editFilter, selectedFilter) }
        val q = query.trim()
        when {
            // 与旧逻辑一致：找相似排除锚点、按相似度降序；MobileCLIP 与 24 维回退由服务内部路由
            anchor != null -> semanticService.similarClips(anchor, base).map { it.first }
            // 与旧逻辑一致：关键词/标签/语义打分 ≥ 0.28 后按得分降序
            q.isNotEmpty() -> semanticService.search(q, base).map { it.first }
            else -> base
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(colCount),
        state = gridState,
        modifier = Modifier
            .fillMaxSize()
            .background(CueColors.BgCanvas)
            .statusBarsPadding()
            .padding(horizontal = if (isTablet) 24.dp else 18.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(span = { GridItemSpan(colCount) }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val albumActions: @Composable () -> Unit = {
                    if (!unifiedMode) {
                        CueTextAction(if (showAlbumTools) "收起工具" else "相册工具",
                            onClick = { showAlbumTools = !showAlbumTools; focus.clearFocus() })
                    }
                    CuePrimaryButton(if (isImporting) "导入中" else "导入",
                        onClick = { launchSafeGalleryImport() }, icon = Icons.Outlined.AddPhotoAlternate,
                        enabled = !isImporting, loading = isImporting)
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val fontScale = LocalConfiguration.current.fontScale
                    val separateTitle = !unifiedMode && stackAlbumFilters(maxWidth.value, fontScale)
                    val title: @Composable (Modifier) -> Unit = { modifier ->
                        Text("素材相册", modifier, fontSize = 22.sp, lineHeight = 28.sp,
                            fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
                    }
                    if (separateTitle) {
                        Column {
                            title(Modifier.fillMaxWidth())
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) { albumActions() }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            title(Modifier.weight(1f))
                            albumActions()
                        }
                    }
                }
                if (denied) {
                    val consented = systemDenied && PrivacyConsentStore.hasConsented(context, PrivacyAccessType.GALLERY_MEDIA)
                    CueStatusBanner(
                        message = if (consented) "相册权限受限，可用系统选择器只导入选中的照片或视频。"
                            else "未授权导入，仍可浏览已有素材。",
                        status = CueStatus.INFO,
                        actionLabel = if (consented) "手动选择" else "重新授权",
                        onAction = {
                            if (consented) {
                                denied = false
                                galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            } else launchSafeGalleryImport()
                        }
                    )
                }
                AlbumScopeBar(view) { mode ->
                    view = mode
                    referenceMessage = null
                    similarAnchorClip = null
                    focus.clearFocus()
                }
                CueTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        if (it.isNotBlank()) similarAnchorClip = null
                    },
                    leadingIcon = { Icon(Icons.Outlined.Search, null, tint = CueColors.InkSecondary) },
                    trailingIcon = if (query.isNotEmpty()) {
                        { IconButton(onClick = { query = ""; focus.clearFocus() }) {
                            Icon(Icons.Outlined.Close, "清空搜索", tint = CueColors.InkSecondary)
                        } }
                    } else null,
                    placeholder = if (unifiedMode) "找说到价格的那句" else "搜索画面、口述或地点",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!unifiedMode) {
                    AlbumEditFilters(editFilter, selectedFilter,
                        onEdit = { editFilter = it; focus.clearFocus() },
                        onFilter = { selectedFilter = it; focus.clearFocus() })
                    val scope = if (view == AlbumView.PROJECT) projectTitle.ifBlank { "当前项目" } else "全部项目"
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${filtered.size} 项 · $scope", Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            color = CueColors.InkSecondary, fontSize = 12.sp, lineHeight = 17.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // 长项目名被省略后，与右侧操作提示保持固定间距，避免两段文字粘连成一句。
                        Spacer(Modifier.width(8.dp))
                        Text("长按静音预览", color = CueColors.InkSecondary, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        if (!unifiedMode) {
        if (filtered.isEmpty()) {
            item(span = { GridItemSpan(colCount) }) {
                val noProjectMedia = view == AlbumView.PROJECT && allClips.none { it.projectId == activeProjectId }
                StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 16.dp) {
                    Text(when {
                        allClips.isEmpty() -> "相册还没有素材"
                        noProjectMedia -> if (activeProjectId == null) "未选择项目" else "当前项目还没有素材"
                        else -> "没有符合条件的素材"
                    }, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
                    Text(when {
                        allClips.isEmpty() -> "拍摄或导入照片和视频后，在这里查看。"
                        noProjectMedia -> "可查看其他项目的素材，或从设备导入。"
                        else -> "清除搜索词和筛选后，可在当前范围内查看素材。"
                    }, fontSize = 13.sp, lineHeight = 19.sp, color = CueColors.InkSecondary)
                    CueSecondaryButton(text = when {
                        allClips.isEmpty() -> "导入素材"
                        noProjectMedia -> "查看全部素材"
                        else -> "清除搜索与筛选"
                    }, onClick = {
                        when {
                            allClips.isEmpty() -> launchSafeGalleryImport()
                            noProjectMedia -> { resetSearch(); view = AlbumView.ALL }
                            else -> resetSearch()
                        }
                    }, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        if (similarAnchorClip != null) {
            item(span = { GridItemSpan(colCount) }) {
                StudioPill(
                    onClick = { similarAnchorClip = null },
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = CueColors.AccentBlueSoft,
                    borderColor = CueColors.AccentBlue.copy(alpha = 0.3f),
                    horizontalPadding = 14.dp,
                    verticalPadding = 0.dp,
                    cornerRadius = CueDimens.radiusMd,
                    minHeight = CueDimens.pillHeight,
                    minTouchTarget = true
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = CueLineIcons.AiTune,
                            contentDescription = null,
                            tint = CueColors.AccentBlue,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (semanticEngine.isNeuralSemantic) "正在按 MobileCLIP 语义向量找相似画面（点击退出）"
                            else "正在按画面相似度排序（点击退出）",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.AccentBlue,
                            fontWeight = CueTypography.emphasisWeight
                        )
                    }
                }
            }
        }


        if (showAlbumTools) {
            item(span = { GridItemSpan(colCount) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CueStatusBanner(
                        title = "检索引擎 · " + semanticEngine.engineTag,
                        message = semanticEngine.statusText,
                        status = if (semanticEngine.isNeuralSemantic) CueStatus.SUCCESS else CueStatus.INFO
                    )
                    val unindexed = allClips.count { it.visualEmbedding.isBlank() }
                    if (unindexed > 0) {
                        CueTextAction("更新索引（$unindexed 项）", onClick = onRebuildVisualIndex)
                    }
                    TimeCapsuleEntryCard(capsules = timeCapsules, onClick = onOpenTimeCapsule, compact = true)
                }
            }
            if (memoryClusters.isNotEmpty() || allClips.size >= 2) {
                item(span = { GridItemSpan(colCount) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "AI 记忆线索 · 主题影像日记",
                            fontSize = CueTypography.cardTitleSize,
                            lineHeight = CueTypography.cardTitleLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CueTextField(
                                value = themeDiaryDraft,
                                onValueChange = { themeDiaryDraft = it },
                                placeholder = "输入主题如：大学里的第一次 / 这一年的日落",
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            CuePrimaryButton(
                                text = "生成日记",
                                onClick = {
                                    val cluster = MemoryClusterEngine.buildCustomThemeDiary(themeDiaryDraft, allClips)
                                    if (cluster != null) {
                                        onCreateDiaryFromCluster(cluster)
                                        themeDiaryDraft = ""
                                    }
                                },
                                enabled = themeDiaryDraft.isNotBlank() && allClips.isNotEmpty()
                            )
                        }
                        if (memoryClusters.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(memoryClusters, key = { it.id }) { cluster ->
                                    StudioCard(
                                        modifier = Modifier.width(210.dp),
                                        cornerRadius = CueDimens.radiusLg,
                                        containerColor = CueColors.SurfaceSubtle,
                                        contentPadding = CueDimens.spaceMd,
                                        onClick = { onCreateDiaryFromCluster(cluster) }
                                    ) {
                                        Text(cluster.title, fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(cluster.tagSummary, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.AccentBlue, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text("${cluster.dateRangeLabel} · 一键生成回顾 →", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }

        }

        if (filtered.isNotEmpty()) {
            items(filtered, key = { it.id }) { clip ->
                val shot = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType)
                val visualTags = EdgeVisualSemanticEngine.normalizedVisualTags(clip.visualTags)
                StudioCard(
                    cornerRadius = CueDimens.radiusXl,
                    contentPadding = 8.dp,
                    onClick = {
                        // 点击文字区同样打开详情；先停止任何无声预览
                        silentPreview = AlbumSilentPreviewLogic.stop(silentPreview)
                        unifiedSeekMs = null
                        detailClip = clip
                    }
                ) {
                    // 缩略图：长按无声预览（松开停止）、轻点打开详情，读屏可用自定义操作「无声预览 3 秒」
                    AlbumSilentThumbnail(
                        clip = clip,
                        previewState = silentPreview,
                        cornerRadius = CueDimens.radiusMd,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(if (compactTiles) 1f else 4f / 3f),
                        stateLabel = if (clip.includeInEdit) "已入剪" else "未入剪",
                        onTap = {
                            silentPreview = AlbumSilentPreviewLogic.stop(silentPreview)
                            unifiedSeekMs = null
                            detailClip = clip
                        },
                        onHoldStart = {
                            silentPreview = AlbumSilentPreviewLogic.onHoldStart(silentPreview, clip.id)
                        },
                        onHoldEnd = {
                            silentPreview = AlbumSilentPreviewLogic.onHoldEnd(silentPreview, clip.id)
                        },
                        onAccessibilityPreview = {
                            silentPreview = AlbumSilentPreviewLogic.onAccessibilityPreview(silentPreview, clip.id)
                        }
                    ) {
                        Text(
                            if (clip.includeInEdit) "已入剪" else "未入剪",
                            modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                                .clearAndSetSemantics {}
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (clip.includeInEdit) CueColors.AccentEmeraldSoft else CueColors.SurfaceMuted)
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            color = if (clip.includeInEdit) CueColors.AccentEmeraldInk else CueColors.InkSecondary,
                            fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(CueColors.HudSurface)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "${clip.durationMs / 1000}s",
                                fontSize = CueTypography.tagSize,
                                lineHeight = CueTypography.tagLine,
                                color = CueColors.InkPrimary,
                                fontWeight = CueTypography.emphasisWeight
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = shot.label.substringBefore("/"),
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary
                        )
                        if (!compactTiles) Text(
                            text = "清晰${clip.sharpnessScore} · 稳${clip.stabilityScore}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                    if (clip.voiceNote.isNotBlank() || (!compactTiles && visualTags.isNotEmpty())) {
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = clip.voiceNote.ifBlank { visualTags.joinToString(" · ") },
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary,
                            maxLines = if (compactTiles) 1 else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (clip.mediaSourceType == "PHOTO_MOTION" || clip.isAiStylized) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (clip.isAiStylized) "AI风格化定格" else "照片动态运镜",
                            fontSize = CueTypography.tagSize,
                            lineHeight = CueTypography.tagLine,
                            color = CueColors.AccentViolet,
                            fontWeight = CueTypography.emphasisWeight
                        )

                    }
                }
            }
        }
        }

        if (unifiedMode && unifiedResult != null) {
            item(span = { GridItemSpan(colCount) }) {
                UnifiedSearchExampleChips(onPick = { query = it })
            }
            item(span = { GridItemSpan(colCount) }) {
                CueStatusBanner(
                    title = "统一检索 · 能力边界",
                    message = unifiedResult.capabilityNote,
                    status = CueStatus.INFO
                )
            }
            if (query.isNotBlank()) {
                item(span = { GridItemSpan(colCount) }) {
                    Text(
                        text = "解析意图：${unifiedResult.query.intentSummary} · 命中 ${unifiedResult.hits.size} 条（规则打分排序，非概率）",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.InkSecondary
                    )
                }
            }
            referenceMessage?.let { msg ->
                item(span = { GridItemSpan(colCount) }) {
                    CueStatusBanner(
                        message = msg,
                        status = CueStatus.SUCCESS,
                        actionLabel = "清除",
                        onAction = { referenceMessage = null }
                    )
                }
            }
            if (query.isBlank()) {
                item(span = { GridItemSpan(colCount) }) {
                    StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 0.dp) {
                        CueEmptyState(
                            title = "用一句话定位素材",
                            body = "支持事件词（笑/掌声/欢呼/碰杯）、景别词（特写/远景）、事实类别（价格/店名/地点）、时间范围（前30秒/00:10到00:30）与章节（高潮章节）；声音高光与章节需先在剪辑台分析/生成",
                            icon = Icons.Outlined.Search
                        )
                    }
                }
            } else if (unifiedResult.hits.isEmpty()) {
                item(span = { GridItemSpan(colCount) }) {
                    StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 0.dp) {
                        CueEmptyState(
                            title = "未检索到匹配片段",
                            body = "换个说法试试：找大家笑的时候 / 找说到价格那句；口播检索依赖已保存的字幕时间戳，声音高光与章节需先在剪辑台分析/生成",
                            icon = Icons.Outlined.Search
                        )
                        CueTextAction("清空搜索", onClick = { resetSearch() }, modifier = Modifier.fillMaxWidth())
                    }
                }
            } else {
                items(unifiedResult.hits, key = { "${it.clipId}|${it.modality}|${it.startMs}|${it.endMs}|${it.matchedText}" }) { hit ->
                    val hitClip = hit.clipId?.let { id -> allClips.firstOrNull { c -> c.id == id } }
                    UnifiedSearchHitCard(
                        hit = hit,
                        clip = hitClip,
                        onLocate = {
                            if (hitClip != null) {
                                unifiedSeekMs = hit.startMs
                                seekNonce += 1
                                detailClip = hitClip
                            }
                        },
                        onAddToTimeline = {
                            if (hitClip != null) {
                                val window = UnifiedSearchEngine.timelineWindowForHit(hit, hitClip)
                                val toImport = if (window != null) {
                                    hitClip.copy(
                                        trimStartMs = window.first,
                                        trimEndMs = window.last,
                                        selectionReason = "统一检索命中：${hit.modality.displayName} · ${hit.timecodeLabel}"
                                    )
                                } else {
                                    hitClip
                                }
                                onImportClipToCurrentProject(toImport)
                            }
                        },
                        onReference = {
                            clipboard.setText(
                                AnnotatedString(UnifiedSearchEngine.buildReferenceText(hit, hitClip, projectTitle))
                            )
                            referenceMessage = "已复制素材引用到剪贴板（含时间码与命中依据）"
                        }
                    )
                }
            }
        }
    }

    detailClip?.let { clip ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var noteDraft by remember(clip.id) { mutableStateOf(clip.voiceNote) }
        val shot = ShotType.fromNameSafe(clip.shotType)
        val matchedMomentMs = remember(clip.id, query, allSubtitleCues) {
            if (query.isNotBlank()) {
                MemoryClusterEngine.estimateMatchedMomentMs(query, clip, allSubtitleCues)
            } else null
        }
        // 统一检索「定位播放」优先：跳到命中时刻（片段原片时间）
        val seekMs = unifiedSeekMs ?: matchedMomentMs

        // 任务卡 05 · 素材详情：历史素材按需分析（可取消，失败仍可用整段）+ 复用共享「整段 / 推荐区间」预览控件。
        val stableScope = rememberCoroutineScope()
        var stableRecord by remember(clip.id) { mutableStateOf(stableRecordLookup(clip)) }
        var isAnalyzingStable by remember(clip.id) { mutableStateOf(false) }
        var stableAnalysisError by remember(clip.id) { mutableStateOf<String?>(null) }
        var stableMessage by remember(clip.id) { mutableStateOf<String?>(null) }
        var stableJob by remember(clip.id) { mutableStateOf<Job?>(null) }
        DisposableEffect(clip.id) {
            onDispose { stableJob?.cancel() }
        }
        val stableCues = remember(clip.id, allSubtitleCues) {
            allSubtitleCues.filter { it.clipId == clip.id && it.projectId == clip.projectId }
        }
        val stableRangeState = rememberStableRangePreviewState(
            clip = clip,
            record = stableRecord,
            cues = stableCues,
            initialMode = StableRangeMode.RECOMMENDED,
            wholeSource = true,
            ignoreTrim = true
        )
        fun launchStableAnalysis() {
            stableJob?.cancel()
            isAnalyzingStable = true
            stableAnalysisError = null
            stableMessage = null
            val target = clip
            stableJob = stableScope.launch {
                try {
                    val evidence = onAnalyzeStableRange(target)
                    stableRecord = stableRecordLookup(target) ?: (stableRecord ?: StableRangeRecord(target.filePath, target.durationMs)).copy(
                        evidence = evidence,
                        durationMs = evidence.durationMs,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    stableMessage = "按需分析完成：得到 ${evidence.candidates.size} 个有效稳定候选；推荐不会自动应用，请先试看再确认。"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    stableAnalysisError = e.message?.takeIf { it.isNotBlank() } ?: "无法读取视频画面帧"
                } finally {
                    isAnalyzingStable = false
                }
            }
        }
        val previewClip = stableRangeState.previewClip(clip)
        val previewSelection = stableRangeState.selection

        ModalBottomSheet(
            onDismissRequest = {
                stableJob?.cancel()
                detailClip = null
                unifiedSeekMs = null
            },
            sheetState = sheetState,
            containerColor = CueColors.CardSurface,
            contentColor = CueColors.InkPrimary
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    androidx.compose.runtime.key(previewSelection.startMs, previewSelection.endMs, stableRangeState.loopPreview, clip.id) {
                        VideoClipPreviewPlayer(
                            clip = previewClip,
                            autoPlay = true,
                            subtitleCues = allSubtitleCues,
                            voiceEnhanceDspEnabled = voiceEnhanceDspEnabled,
                            externalSeekRequest = seekMs?.let { seekNonce to it },
                            loopSingleClip = stableRangeState.loopPreview
                        )
                    }
                    if (unifiedSeekMs != null) {
                        CueStatusBanner(
                            message = String.format(Locale.US, "已定位到统一检索命中时刻 %.1fs（片段内时间），请直接播放核对", unifiedSeekMs!! / 1000f),
                            status = CueStatus.INFO
                        )
                    } else if (matchedMomentMs != null) {
                        CueStatusBanner(
                            message = String.format(Locale.US, "已定位到搜索匹配时刻 %.1fs，请直接播放核对", matchedMomentMs / 1000f),
                            status = CueStatus.INFO
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${shot.label} · ${clip.durationMs / 1000}s",
                            fontSize = CueTypography.sectionTitleSize,
                            lineHeight = CueTypography.sectionTitleLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = formatDateTime(clip.capturedAt),
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkSecondary
                        )
                    }

                    Text(
                        text = "端侧评分：清晰 ${clip.sharpnessScore} / 曝光 ${clip.exposureScore} / 稳 ${clip.stabilityScore}（${clip.engineTag}）",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.AccentBlue
                    )

                    if (EdgeVisualSemanticEngine.normalizedVisualTags(clip.visualTags).isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            EdgeVisualSemanticEngine.normalizedVisualTags(clip.visualTags).forEach { tag ->
                                CueTag(tag, status = CueStatus.INFO)
                            }
                        }
                    }

                    // 任务卡 05：稳定区间（整段 / 推荐区间）—— 历史素材按需分析、循环试看、时长差与原因、手动调整 / 锁定、确认应用。
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(com.cuelens.app.ui.theme.CueDimens.radiusLg))
                            .background(CueColors.SurfaceMuted)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "任务卡 05 · 稳定区间预览（源媒体毫秒 [起点, 终点)，已做裁剪 / 速度换算，区间不越界）",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.InkPrimary
                        )
                        when {
                            isAnalyzingStable -> {
                                Text(
                                    text = "正在按需分析历史素材：约 250ms 采样、端侧离线、不修改源文件；可随时取消，取消或失败仍可使用整段。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                                CueSecondaryButton(
                                    text = "取消按需分析",
                                    onClick = {
                                        stableJob?.cancel()
                                        stableJob = null
                                        isAnalyzingStable = false
                                        stableAnalysisError = null
                                        stableMessage = "已取消按需分析（未写入任何证据）；仍可使用整段试看或手动调整区间。"
                                    },
                                    compact = true
                                )
                            }
                            stableAnalysisError != null -> {
                                Text(
                                    text = "按需分析失败：${stableAnalysisError}。仍可使用整段试看或手动调整区间（不会写入半截证据）。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.AccentCoral
                                )
                                CueSecondaryButton(
                                    text = "重试按需分析",
                                    onClick = { launchStableAnalysis() },
                                    compact = true
                                )
                            }
                            !stableRangeState.hasRecordEvidence -> {
                                Text(
                                    text = "该素材尚无稳定区间证据（旧版本录制 / 导入 / 历史素材）。可按需分析推荐区间（端侧离线 · 约 250ms 采样 · 可取消 · 失败仍可用整段）。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                                CueSecondaryButton(
                                    text = "按需分析推荐区间",
                                    onClick = { launchStableAnalysis() },
                                    compact = true
                                )
                            }
                        }
                        StableRangeControlPanel(
                            state = stableRangeState,
                            showLoopToggle = true,
                            showManualAdjust = true,
                            showApplyButton = true,
                            applyLabel = "确认应用推荐区间",
                            applying = isAnalyzingStable,
                            maxReasons = 6,
                            onApply = { sel ->
                                onApplyStableRange(clip, sel.startMs, sel.endMs, false)
                                if (sel.mode == StableRangeMode.WHOLE) {
                                    stableRecord = stableRecord?.copy(applied = null, updatedAtMs = System.currentTimeMillis())
                                    stableMessage = "已确认恢复整段（源 0:00.0–${StableRangeTimeMath.formatSourceMs(clip.durationMs)}）；只改片段裁剪记录，源文件未改动，当前工程可撤销一次。"
                                } else {
                                    val saved = (stableRangeState.decision.wholePlayMs - stableRangeState.decision.playMsOf(sel.startMs, sel.endMs)).coerceAtLeast(0L)
                                    stableRecord = (stableRecord ?: StableRangeRecord(clip.filePath, clip.durationMs)).copy(
                                        applied = com.cuelens.app.camera.StableRangeApplied(sel.startMs, sel.endMs, System.currentTimeMillis(), false, "ALBUM_DETAIL"),
                                        updatedAtMs = System.currentTimeMillis()
                                    )
                                    stableMessage = "已确认应用区间 源 ${StableRangeTimeMath.formatSourceMs(sel.startMs)}–${StableRangeTimeMath.formatSourceMs(sel.endMs)}" +
                                        "（比整段少 ${StableRangeTimeMath.formatSeconds(saved)} 秒）；只改片段裁剪记录，未覆盖源文件，当前工程可撤销一次。"
                                }
                            },
                            onSaveLock = { sel ->
                                onSaveStableRangeLock(clip, sel.startMs, sel.endMs)
                                stableRecord = (stableRecord ?: StableRangeRecord(clip.filePath, clip.durationMs)).copy(
                                    manualLock = ManualRangeLock(sel.startMs, sel.endMs, System.currentTimeMillis(), "素材详情手动锁定"),
                                    updatedAtMs = System.currentTimeMillis()
                                )
                                stableMessage = "已手动锁定区间 源 ${StableRangeTimeMath.formatSourceMs(sel.startMs)}–${StableRangeTimeMath.formatSourceMs(sel.endMs)}：" +
                                    "推荐将优先采用该区间（不自动扩展）；只写轻量元数据，不改源文件。"
                            },
                            onClearLock = {
                                onSaveStableRangeLock(clip, null, null)
                                stableRecord = stableRecord?.copy(manualLock = null, updatedAtMs = System.currentTimeMillis())
                                stableMessage = "已解除手动锁定区间。"
                            }
                        )
                        stableMessage?.let { msg ->
                            Text(msg, fontSize = 10.sp, lineHeight = 14.sp, color = CueColors.AccentBlue)
                        }
                    }

                    CueTextField(
                        value = noteDraft,
                        onValueChange = { noteDraft = it },
                        label = "口述场记 / 检索标签",
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CueSecondaryButton(
                            text = "找相似",
                            onClick = {
                                similarAnchorClip = clip
                                query = ""
                                detailClip = null
                            },
                            modifier = Modifier.weight(0.9f),
                            icon = Icons.Outlined.AutoAwesome
                        )
                        CueSecondaryButton(
                            text = "存标签",
                            onClick = {
                                onAttachVoiceNote(clip.id, noteDraft)
                                detailClip = null
                            },
                            modifier = Modifier.weight(0.9f)
                        )
                        CuePrimaryButton(
                            text = "加入粗剪",
                            onClick = {
                                if (noteDraft.trim() != clip.voiceNote) {
                                    onAttachVoiceNote(clip.id, noteDraft)
                                }
                                onImportClipToCurrentProject(clip.copy(voiceNote = noteDraft.trim()))
                                detailClip = null
                            },
                            modifier = Modifier.weight(1.2f),
                            icon = Icons.Outlined.AddToPhotos
                        )
                    }
                }
            }
        }
    }
}

private val albumDateFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
}

private fun formatDateTime(ts: Long): String =
    albumDateFormatter.get()!!.format(Date(ts))
