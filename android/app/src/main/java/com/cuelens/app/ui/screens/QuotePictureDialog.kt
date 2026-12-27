package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cuelens.app.camera.StableRangeContexts
import com.cuelens.app.camera.StableRangeDecision
import com.cuelens.app.camera.StableRangeMode
import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.camera.StableRangeSelector
import com.cuelens.app.camera.StableRangeTimeMath
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.quote.QuoteCandidate
import com.cuelens.app.quote.QuoteInsertAnchor
import com.cuelens.app.quote.QuoteInsertDraft
import com.cuelens.app.quote.QuoteLine
import com.cuelens.app.quote.QuoteLineState
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.quote.QuotePreviewMode
import com.cuelens.app.quote.QuotePreviewPlan
import com.cuelens.app.quote.QuoteSearchSession
import com.cuelens.app.quote.QuoteSemantics
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementDraft
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.PictureReplacementValidation
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementSemantics
import com.cuelens.app.ui.QuoteInsertStatus
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.StableRangeDecisionSummary
import com.cuelens.app.ui.components.FilmstripClipBox
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.util.VideoThumbnailBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToLong

/**
 * 任务卡 04 · 剪辑台「从原话找画面」：选原话 → 找画面 → 直接试放 → 确认插入。
 *
 * - 列表保留字幕 ID / 片段 ID / 源媒体时间范围 / 当前时间线位置 / 文本；中英文、重复句可选；仅有场记或字幕草稿时标「片段级」；
 * - 点句子即用现有本地索引检索，自动提取可修改关键词；改词 / 切句时取消旧查询并清空旧结果；最多 3 项，注明来自字幕 / 场记 / 标签 / 画面分析；
 * - 每项显示缩略图、匹配依据、可用秒数、是否已入剪；可循环预览、拖两端调范围、换下一段；未命中可改词 / 手选素材 / 现场补拍 / 保留原话；
 * - 首版语义「插在原话后，会增加时长」；试放前后各约 2 秒 + 选中范围；默认只做草稿；
 * - 确认才提交（一次事务、一次撤销），无可靠句尾时必须由用户选插入点；不直接复用只接受未入剪候选的补拍放置方法。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun QuotePictureDialog(
    project: ProjectEntity?,
    source: ClipEntity,
    clips: List<ClipEntity>,
    subtitles: List<SubtitleCueEntity>,
    facts: List<FactCheckEntity>,
    chapters: List<StoryChapter>,
    applyStatus: QuoteInsertStatus,
    onApply: (QuoteInsertDraft) -> Unit,
    onKeepQuote: () -> Unit,
    onReshoot: (QuoteReshootCallbackContext) -> Unit,
    onClearStatus: () -> Unit,
    onDismiss: () -> Unit,
    /** 任务卡 05：读取候选的稳定区间轻量证据（录制采样 / 历史按需分析）；没有证据时整段与手调仍可用。 */
    stableRecordLookup: (ClipEntity) -> StableRangeRecord? = { null },
    /** 任务卡 07：「只换画面，保留原声」——当前工程已有换画面关联（冲突提示 / 返回原画面）。 */
    existingPictureAssociations: List<PictureReplacementAssociation> = emptyList(),
    validatePictureReplacement: (PictureReplacementDraft) -> PictureReplacementValidation = {
        PictureReplacementValidation(false)
    },
    onSavePictureReplacement: (PictureReplacementDraft) -> PictureReplacementValidation = {
        PictureReplacementValidation(false)
    },
    onRemovePictureReplacement: (String) -> Unit = {},
    pictureReplacementMessage: String? = null,
    onDismissPictureReplacementMessage: () -> Unit = {}
) {
    val lines = remember(clips, subtitles) { QuotePictureEngine.buildLines(clips, subtitles) }
    val searchIndex = remember(source.projectId, clips, subtitles, facts, chapters) {
        QuotePictureEngine.buildSearchIndex(clips = clips, cues = subtitles, facts = facts, chapters = chapters)
    }
    val session = remember(source.id) { QuoteSearchSession() }

    // 源文件可读性（IO 检测；检测完成前按可读处理，提交时仓库层会再次核对真实文件）
    var readablePaths by remember(clips) { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(clips) {
        readablePaths = withContext(Dispatchers.IO) {
            clips.asSequence().map { it.filePath }.filter { it.isNotBlank() }.distinct()
                .filter { path ->
                    val f = File(path)
                    f.exists() && f.isFile && f.length() > 0L
                }.toSet()
        }
    }
    fun readablePath(path: String): Boolean {
        val set = readablePaths
        return if (set == null) path.isNotBlank() else path.isNotBlank() && path in set
    }

    // 原话 / 关键词 / 检索
    var selectedLineKey by remember(source.id) { mutableStateOf(lines.firstOrNull()?.key) }
    var keywordInput by remember(source.id) { mutableStateOf("") }
    var candidates by remember(source.id) { mutableStateOf<List<QuoteCandidate>>(emptyList()) }
    var manualCandidate by remember(source.id) { mutableStateOf<QuoteCandidate?>(null) }
    var isSearching by remember(source.id) { mutableStateOf(false) }
    var searchDone by remember(source.id) { mutableStateOf(false) }
    var searchedQuery by remember(source.id) { mutableStateOf("") }
    var searchedLineKey by remember(source.id) { mutableStateOf<String?>(null) }
    var searchError by remember(source.id) { mutableStateOf<String?>(null) }
    var searchGeneration by remember(source.id) { mutableIntStateOf(0) }
    var pendingQuery by remember(source.id) { mutableStateOf("") }
    var pendingLineKey by remember(source.id) { mutableStateOf<String?>(null) }

    // 草稿：候选 / 范围 / 插入点 / 预览模式（全部留在弹窗内，不改时间线）
    var selectedCandidateKey by remember(source.id) { mutableStateOf<String?>(null) }
    var rangeStartMs by remember(source.id) { mutableLongStateOf(0L) }
    var rangeEndMs by remember(source.id) { mutableLongStateOf(0L) }
    var anchorOverride by remember(source.id) { mutableStateOf<QuoteInsertAnchor?>(null) }
    var previewMode by remember(source.id) { mutableStateOf(QuotePreviewMode.SEQUENCE) }
    var showAnchorPicker by remember(source.id) { mutableStateOf(false) }
    var showManualPicker by remember(source.id) { mutableStateOf(false) }
    // 任务卡 05：⑤ 范围区的「整段 / 推荐区间」切换（null 表示沿用草稿默认范围 / 已手动拖动）。
    var rangeFromStableToggle by remember(source.id) { mutableStateOf<StableRangeMode?>(null) }

    val isCommitting = applyStatus is QuoteInsertStatus.Applying
    val selectedLine = lines.firstOrNull { it.key == selectedLineKey }
    var choosingLine by remember(source.id, selectedLineKey, lines.size) { mutableStateOf(false) }
    val displayedCandidates = remember(candidates, manualCandidate) {
        buildList {
            manualCandidate?.let { add(it) }
            addAll(candidates.filter { it.sourceKey != manualCandidate?.sourceKey })
        }
    }
    val selectedCandidate = displayedCandidates.firstOrNull { it.key == selectedCandidateKey }
    val candidateClip = selectedCandidate?.let { c -> clips.firstOrNull { it.id == c.clipId } }
    val effectiveAnchor: QuoteInsertAnchor? = anchorOverride ?: selectedLine?.defaultSentenceEndAnchor
    val anchorOptions = remember(selectedLine, clips) { selectedLine?.let { QuotePictureEngine.anchorChoices(it, clips) }.orEmpty() }
    val previewPlan: QuotePreviewPlan? = remember(
        selectedCandidate?.key, candidateClip?.id, rangeStartMs, rangeEndMs, effectiveAnchor,
        selectedLine?.key, selectedLine?.displayText, clips, subtitles, readablePaths
    ) {
        val line = selectedLine
        val clip = candidateClip
        if (selectedCandidate != null && line != null && clip != null && effectiveAnchor != null && rangeEndMs > rangeStartMs) {
            QuotePictureEngine.buildPreviewPlan(
                clips = clips,
                cues = subtitles,
                candidate = clip,
                quoteText = line.displayText,
                anchor = effectiveAnchor,
                rangeStartMs = rangeStartMs,
                rangeEndMs = rangeEndMs,
                readableFiles = readablePaths
            )
        } else {
            null
        }
    }
    // 任务卡 05：候选的稳定区间推荐（复用同一套 StableRangeSelector：源媒体毫秒、整段 = 候选可用窗口、推荐区间限制在可用窗口内）。
    val candidateStableCues = remember(candidateClip?.id, subtitles, source.projectId) {
        candidateClip?.let { c -> subtitles.filter { it.clipId == c.id && it.projectId == c.projectId } }.orEmpty()
    }
    val candidateStableRecord = remember(candidateClip?.id, candidateClip?.filePath, candidateClip?.durationMs) {
        candidateClip?.let(stableRecordLookup)
    }
    val candidateRangeInput = remember(
        candidateClip?.id, candidateClip?.filePath, candidateClip?.durationMs, candidateClip?.trimStartMs,
        candidateClip?.trimEndMs, candidateClip?.speed, candidateStableCues, candidateStableRecord
    ) {
        candidateClip?.let {
            StableRangeContexts.buildInput(it, candidateStableCues, candidateStableRecord, wholeSource = false, ignoreTrim = false)
        }
    }
    val candidateRangeDecision: StableRangeDecision? = remember(candidateRangeInput, candidateStableRecord?.evidence) {
        candidateRangeInput?.let { StableRangeSelector.evaluate(it, candidateStableRecord?.evidence) }
    }
    val searchCompleted = searchDone && searchedQuery == keywordInput.trim() && searchedLineKey == selectedLineKey
    val queryEditedNoSearch = !isSearching && !searchDone && keywordInput.isNotBlank() && selectedLine != null
    // 「当前来源」= 当前所选原话所在片段（不是进入弹窗时剪辑台选中的片段）：
    // 检索 / 手选排除它的重复引用，可读性与锁定提示也以它为准。
    val quoteSourceClip = selectedLine?.let { line -> clips.firstOrNull { it.id == line.clipId } } ?: source
    val sourceReadable = readablePath(quoteSourceClip.filePath)
    val sourceLocked = quoteSourceClip.userLocked

    // 任务卡 07 · 「只换画面，保留原声」草稿状态：目标时段默认取所选原话的源时间码区间（夹进主片当前有效范围），
    // 补充画面默认取当前候选与 插入模式的选区；全部只留在弹窗草稿内，确认「只换画面」才保存关联（不改时间线 / 时长）。
    val pictureMainWindow = remember(quoteSourceClip.id, quoteSourceClip.trimStartMs, quoteSourceClip.trimEndMs, quoteSourceClip.durationMs) {
        QuotePictureEngine.effectiveWindow(quoteSourceClip)
    }
    val pictureDefaultTarget = remember(selectedLine?.key, selectedLine?.sourceStartMs, selectedLine?.sourceEndMs, quoteSourceClip.id, quoteSourceClip.trimStartMs, quoteSourceClip.trimEndMs, quoteSourceClip.speed) {
        val win = pictureMainWindow
        val rawS = selectedLine?.sourceStartMs ?: win?.startMs ?: 0L
        val rawE = selectedLine?.sourceEndMs ?: win?.endMs ?: 0L
        PictureReplacementEngine.clampTargetRange(quoteSourceClip, rawS, rawE)
            ?: ((win?.startMs ?: 0L) to (win?.endMs ?: 0L))
    }
    var pictureOpen by remember(source.id, selectedLine?.key) { mutableStateOf(false) }
    var pictureTargetStartMs by remember(selectedLine?.key, selectedCandidate?.key, quoteSourceClip.id, quoteSourceClip.trimStartMs, quoteSourceClip.trimEndMs, quoteSourceClip.speed) {
        mutableLongStateOf(pictureDefaultTarget.first)
    }
    var pictureTargetEndMs by remember(selectedLine?.key, selectedCandidate?.key, quoteSourceClip.id, quoteSourceClip.trimStartMs, quoteSourceClip.trimEndMs, quoteSourceClip.speed) {
        mutableLongStateOf(pictureDefaultTarget.second)
    }
    var pictureSourceStartMs by remember(selectedCandidate?.key, candidateClip?.id, candidateClip?.trimStartMs, candidateClip?.trimEndMs) {
        mutableLongStateOf(rangeStartMs.coerceAtLeast(0L))
    }
    var pictureSourceEndMs by remember(selectedCandidate?.key, candidateClip?.id, candidateClip?.trimStartMs, candidateClip?.trimEndMs) {
        mutableLongStateOf(rangeEndMs.coerceAtLeast(0L))
    }
    var pictureFitMode by remember(source.id) { mutableStateOf(PictureFitMode.FIT) }
    var pictureSaveResult by remember(source.id, selectedCandidate?.key, selectedLine?.key) { mutableStateOf<PictureReplacementValidation?>(null) }
    var pictureShortenHint by remember(source.id, selectedCandidate?.key, selectedLine?.key) { mutableStateOf<String?>(null) }
    val pictureDraft: PictureReplacementDraft? = if (project != null && selectedLine != null && selectedCandidate != null && candidateClip != null) {
        PictureReplacementDraft(
            projectId = project.id,
            mainClipId = quoteSourceClip.id,
            targetStartMs = pictureTargetStartMs,
            targetEndMs = pictureTargetEndMs,
            supplementClipId = candidateClip.id,
            sourceStartMs = pictureSourceStartMs,
            sourceEndMs = pictureSourceEndMs,
            fitMode = pictureFitMode
        )
    } else null
    val pictureValidation: PictureReplacementValidation? = remember(
        pictureDraft, existingPictureAssociations, clips, quoteSourceClip.id, quoteSourceClip.trimStartMs, quoteSourceClip.trimEndMs,
        quoteSourceClip.speed, candidateClip?.id, candidateClip?.trimStartMs, candidateClip?.trimEndMs, rangeStartMs, rangeEndMs
    ) {
        pictureDraft?.let { validatePictureReplacement(it) }
    }
    val existingForMain = remember(existingPictureAssociations, quoteSourceClip.id, clips) {
        existingPictureAssociations.filter { a ->
            a.mainClipId == quoteSourceClip.id ||
                clips.any { c -> c.id == a.mainClipId && c.filePath.isNotBlank() && c.filePath == quoteSourceClip.filePath }
        }
    }
    var previewRequested by remember(pictureOpen, selectedLine?.key, selectedCandidate?.key, pictureDraft, effectiveAnchor, rangeStartMs, rangeEndMs) {
        mutableStateOf(false)
    }
    val editingPicture = pictureOpen && selectedCandidate != null && candidateClip != null
    val candidateReadable = selectedCandidate?.mediaReadable == true && candidateClip != null && readablePath(candidateClip.filePath)
    val canSavePicture = editingPicture && !isCommitting && !sourceLocked && sourceReadable && candidateReadable &&
        pictureValidation?.valid == true && pictureSaveResult?.valid != true
    val canPreview = if (editingPicture) canSavePicture else
        previewPlan != null && candidateReadable && sourceReadable && !isCommitting
    val canConfirm = !editingPicture && selectedLine != null && selectedLine.isInTimeline && !sourceLocked &&
        candidateReadable &&
        effectiveAnchor != null && rangeEndMs - rangeStartMs >= QuoteSemantics.MIN_SPAN_MS &&
        !isCommitting && sourceReadable

    fun cancelSearchAndClearResults() {
        session.cancelAndClear()
        pendingQuery = ""
        pendingLineKey = null
        searchGeneration += 1
        isSearching = false
        searchDone = false
        searchedQuery = ""
        searchedLineKey = null
        searchError = null
        candidates = emptyList()
        manualCandidate = null
    }

    fun resetDraftSelection() {
        selectedCandidateKey = null
        anchorOverride = null
        previewMode = QuotePreviewMode.SEQUENCE
        showAnchorPicker = false
        rangeFromStableToggle = null
        rangeStartMs = 0L
        rangeEndMs = 0L
    }

    fun triggerSearch(input: String, lineKey: String?) {
        val q = input.trim()
        if (q.isEmpty() || lineKey == null) {
            session.cancelAndClear()
            pendingQuery = ""
            pendingLineKey = null
            searchGeneration += 1
            isSearching = false
            searchDone = false
            searchError = null
            candidates = emptyList()
            return
        }
        pendingQuery = q
        pendingLineKey = lineKey
        searchGeneration += 1
    }

    fun selectLine(line: QuoteLine) {
        if (isCommitting) return
        onClearStatus()
        cancelSearchAndClearResults()
        resetDraftSelection()
        showManualPicker = false
        selectedLineKey = line.key
        val kw = QuotePictureEngine.extractKeywords(line.displayText).joinToString(" ")
        keywordInput = kw
        if (kw.isNotBlank()) triggerSearch(kw, line.key)
    }

    fun onKeywordEdited(input: String) {
        if (isCommitting) return
        keywordInput = input.take(80)
        onClearStatus()
        cancelSearchAndClearResults()
        resetDraftSelection()
    }

    fun selectCandidate(candidate: QuoteCandidate) {
        if (isCommitting || selectedCandidate == candidate) return
        onClearStatus()
        onDismissPictureReplacementMessage()
        selectedCandidateKey = candidate.key
        rangeStartMs = candidate.defaultRangeStartMs
        rangeEndMs = candidate.defaultRangeEndMs
        previewMode = QuotePreviewMode.SEQUENCE
        showAnchorPicker = false
        rangeFromStableToggle = null
    }

    fun setRange(newStart: Long, newEnd: Long) {
        val c = candidateClip ?: return
        val lo = selectedCandidate?.usableStartMs ?: 0L
        val hi = selectedCandidate?.usableEndMs ?: c.durationMs
        if (hi - lo < QuoteSemantics.MIN_SPAN_MS) return
        var s = newStart.coerceIn(lo, hi)
        var e = newEnd.coerceIn(lo, hi)
        if (e < s) {
            val t = s; s = e; e = t
        }
        if (e - s < QuoteSemantics.MIN_SPAN_MS) {
            if (newStart != rangeStartMs) s = (e - QuoteSemantics.MIN_SPAN_MS).coerceAtLeast(lo)
            else e = (s + QuoteSemantics.MIN_SPAN_MS).coerceAtMost(hi)
            if (e - s < QuoteSemantics.MIN_SPAN_MS) {
                s = lo
                e = (lo + QuoteSemantics.MIN_SPAN_MS).coerceAtMost(hi)
            }
        }
        rangeStartMs = s
        rangeEndMs = e
    }

    val subjectText = keywordInput.trim().ifBlank { selectedLine?.displayText?.trim()?.take(24).orEmpty() }

    // 打开时默认选中第一句并自动检索（点其它句子会切换并取消旧查询、清空旧结果）
    LaunchedEffect(source.id) {
        onClearStatus()
        val first = lines.firstOrNull()
        if (first != null) {
            selectedLineKey = first.key
            val kw = QuotePictureEngine.extractKeywords(first.displayText).joinToString(" ")
            keywordInput = kw
            if (kw.isNotBlank()) {
                pendingQuery = kw
                pendingLineKey = first.key
                searchGeneration += 1
            }
        }
    }

    // 选中的句子被删除 / 时间线变化导致不在列表时，回退到第一句并重新检索
    LaunchedEffect(lines, selectedLineKey) {
        if (selectedLine == null && (selectedLineKey != null || lines.isNotEmpty())) {
            cancelSearchAndClearResults()
            resetDraftSelection()
            val first = lines.firstOrNull()
            selectedLineKey = first?.key
            val kw = first?.let { QuotePictureEngine.extractKeywords(it.displayText).joinToString(" ") }.orEmpty()
            keywordInput = kw
            if (first != null && kw.isNotBlank()) triggerSearch(kw, first.key)
        }
    }

    // 检索协程：切换句子 / 编辑关键词会令 searchGeneration 变化并取消旧协程；会话令牌保证迟到结果作废
    LaunchedEffect(searchGeneration) {
        if (searchGeneration == 0) return@LaunchedEffect
        val query = pendingQuery.trim()
        val lineKey = pendingLineKey
        if (query.isEmpty() || lineKey == null) return@LaunchedEffect
        val token = session.begin(query)
        isSearching = true
        searchError = null
        // 当前来源 = 该句原话所在片段；排除它及其共享源文件的重复引用（避免把原话自己的画面当补充画面）
        val quotedLine = lines.firstOrNull { it.key == lineKey }
        val searchSource = quotedLine?.let { line -> clips.firstOrNull { it.id == line.clipId } } ?: source
        val result = runCatching {
            withContext(Dispatchers.Default) {
                QuotePictureEngine.buildCandidates(
                    index = searchIndex,
                    source = searchSource,
                    query = query,
                    readableFiles = readablePaths,
                    limit = QuoteSemantics.MAX_CANDIDATES
                )
            }
        }
        if (session.accept(token, query, result.getOrNull())) {
            if (result.isSuccess) {
                candidates = result.getOrDefault(emptyList())
                searchDone = true
                searchedQuery = query
                searchedLineKey = lineKey
            } else {
                candidates = emptyList()
                searchDone = false
                searchError = "检索失败，请重试或手选素材 / 现场补拍。"
            }
            isSearching = false
        }
    }

    // 提交被拒：草稿失效，清空候选选择（保留原话与关键词，便于重新检索 / 改选）
    LaunchedEffect(applyStatus) {
        if (applyStatus is QuoteInsertStatus.Rejected) {
            selectedCandidateKey = null
            showAnchorPicker = false
            previewMode = QuotePreviewMode.SEQUENCE
        }
    }

    Dialog(
        onDismissRequest = { if (!isCommitting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp)
                .widthIn(max = 640.dp)
                .fillMaxHeight(0.95f),
            shape = RoundedCornerShape(CueDimens.radiusXxl),
            color = CueColors.CardSurface
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // 标题栏（固定）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "从原话找画面",
                            fontSize = 19.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "试放不改时间线，确认后可撤销一次。",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = CueColors.InkSecondary
                        )
                    }
                    IconButton(onClick = { if (!isCommitting) onDismiss() }, enabled = !isCommitting) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = CueColors.InkSecondary)
                    }
                }

                // 可滚动正文
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) quoteBody@{
                    if (applyStatus is QuoteInsertStatus.Rejected) {
                        CueStatusBanner(
                            title = "未插入 · 时间线未改动",
                            message = applyStatus.message + " 已清空候选选择，请重新选择候选或调整后再确认。",
                            status = CueStatus.ERROR
                        )
                    }
                    if (selectedLine != null && !sourceReadable) {
                        CueStatusBanner(
                            title = "原话所在片段源文件不可读",
                            message = "文件缺失或为空，无法安全插入；请恢复源文件，或保留原话。",
                            status = CueStatus.ERROR
                        )
                    }
                    if (selectedLine != null && sourceLocked) {
                        CueStatusBanner(
                            title = "原话所在片段已锁定",
                            message = "锁定片段不会被分割或改写；请先在剪辑台解锁该片段，或保留原话。",
                            status = CueStatus.WARNING
                        )
                    }

                    QuoteLinePicker(
                        lines = lines, current = selectedLine, enabled = !isCommitting,
                        open = choosingLine, onOpenChange = { open ->
                            previewRequested = false
                            choosingLine = open
                        },
                        onSelect = ::selectLine
                    )
                    if (choosingLine) return@quoteBody

                    // ② 关键词 + 检索
                    if (selectedLine != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CueTextField(
                                value = keywordInput,
                                onValueChange = { onKeywordEdited(it) },
                                placeholder = "输入找画面的关键词",
                                singleLine = true,
                                enabled = !isCommitting,
                                modifier = Modifier.weight(1f)
                            )
                            CueSecondaryButton(
                                text = "检索",
                                onClick = {
                                    if (isCommitting) return@CueSecondaryButton
                                    onClearStatus()
                                    cancelSearchAndClearResults()
                                    resetDraftSelection()
                                    if (keywordInput.isNotBlank()) triggerSearch(keywordInput, selectedLineKey)
                                },
                                compact = true,
                                enabled = !isCommitting && keywordInput.isNotBlank() && !isSearching
                            )
                        }
                        if (isSearching) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = CueColors.AccentBlue)
                                Text("正在检索「${keywordInput.trim()}」…", fontSize = 11.sp, color = CueColors.InkSecondary)
                            }
                        } else if (queryEditedNoSearch) {
                            Text(
                                text = "关键词已修改：旧查询已取消、旧结果已清空；点「检索」重新查找。",
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = CueColors.AccentCoralInk
                            )
                        }
                        if (searchError != null) {
                            CueStatusBanner(message = searchError ?: "", status = CueStatus.ERROR)
                        }

                        // 未命中 / 可用出口
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            CueSecondaryButton(
                                text = if (showManualPicker) "收起素材列表" else "手选素材",
                                onClick = {
                                    if (isCommitting) return@CueSecondaryButton
                                    showManualPicker = !showManualPicker
                                },
                                compact = true,
                                enabled = !isCommitting && !isSearching
                            )
                            CueSecondaryButton(
                                text = "现场补拍",
                                onClick = {
                                    if (isCommitting) return@CueSecondaryButton
                                    val line = selectedLine
                                    val subject = subjectText.ifBlank { line.displayText.trim().take(24) }
                                    val context = QuotePictureEngine.buildReshootContext(line, effectiveAnchor, keywordInput, subject)
                                    onReshoot(QuoteReshootCallbackContext(context, subject))
                                },
                                compact = true,
                                enabled = !isCommitting
                            )
                        }
                    }

                    if (showManualPicker && selectedLine != null) {
                        val manualClips = remember(clips, quoteSourceClip.id) {
                            QuotePictureEngine.manualPickableClips(clips, quoteSourceClip)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                text = "手选素材（已排除当前来源的重复引用；已入剪优先，未入剪也可选用）",
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary
                            )
                            if (manualClips.isEmpty()) {
                                Text(
                                    text = "当前工程没有其它可手选的素材，可现场补拍或保留原话。",
                                    fontSize = 11.sp,
                                    color = CueColors.InkSecondary
                                )
                            }
                            manualClips.forEach { clip ->
                                QuoteManualClipRow(
                                    clip = clip,
                                    readable = readablePath(clip.filePath),
                                    enabled = !isCommitting,
                                    onClick = {
                                        if (isCommitting) return@QuoteManualClipRow
                                        val cand = QuotePictureEngine.buildManualCandidate(clips, quoteSourceClip, clip, readablePaths)
                                        manualCandidate = cand
                                        showManualPicker = false
                                        selectCandidate(cand)
                                    }
                                )
                            }
                        }
                    }

                    // ③ 候选
                    if (selectedLine != null) {
                        SectionTitle("候选画面" + if (displayedCandidates.isNotEmpty()) " · ${displayedCandidates.size} 项" else "")
                        when {
                            displayedCandidates.isNotEmpty() -> {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    displayedCandidates.forEachIndexed { index, candidate ->
                                        val media = clips.firstOrNull { it.id == candidate.clipId }
                                        QuoteCandidateCard(
                                            index = index,
                                            candidate = candidate,
                                            clip = media,
                                            selected = candidate.key == selectedCandidateKey,
                                            readable = media != null && readablePath(media.filePath),
                                            enabled = !isCommitting,
                                            onClick = { selectCandidate(candidate) }
                                        )
                                    }
                                }
                                Text(
                                    text = "本地匹配仅供参考，请试放确认。已入剪的素材会复用原片，不改动原引用。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                            }
                            searchCompleted -> {
                                CueStatusBanner(
                                    title = "未命中：没有可用的相关候选",
                                    message = "已排除当前来源的重复引用。可以改关键词后点「检索」；或手选素材、现场补拍、保留原话（不改动时间线）。",
                                    status = CueStatus.WARNING
                                )
                            }
                            isSearching -> {
                                Text("正在查找候选…", fontSize = 11.sp, color = CueColors.InkSecondary)
                            }
                            keywordInput.isBlank() -> {
                                Text(
                                    text = "未提取到关键词：请在上方输入关键词（如「窗边」「插座」）后点「检索」，或手选素材 / 现场补拍 / 保留原话。",
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    color = CueColors.InkSecondary
                                )
                            }
                            else -> {
                                Text(
                                    text = "点「检索」查找候选，或直接手选素材 / 现场补拍 / 保留原话。",
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    color = CueColors.InkSecondary
                                )
                            }
                        }
                    }

                    // ④⑤⑥ 草稿：插入方式 / 范围 / 试放
                    if (selectedLine != null && selectedCandidate != null && candidateClip != null) {
                        if (!pictureOpen) {
                            SectionTitle("选择插入位置")
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(CueDimens.radiusLg))
                                    .background(CueColors.SurfaceMuted)
                                    .border(CueDimens.strokeHairline, CueColors.BorderHairline, RoundedCornerShape(CueDimens.radiusLg))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                val defaultEnd = selectedLine.defaultSentenceEndAnchor
                                val reason = QuotePictureEngine.unavailableAnchorReason(selectedLine)
                                if (effectiveAnchor != null) {
                                    Text(
                                        text = "当前插入点：${QuotePictureEngine.anchorLabel(effectiveAnchor, selectedLine, clips)}",
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CueColors.InkPrimary
                                    )
                                    if (effectiveAnchor is QuoteInsertAnchor.SentenceEnd) {
                                        Text(
                                            text = "确认后：在句尾把原话片段安全分割为前后两段（原话前后的内容都保留），新增的候选裁剪引用插在两段之间；" +
                                                "原素材、原引用与源文件不变。",
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp,
                                            color = CueColors.InkSecondary
                                        )
                                    } else {
                                        Text(
                                            text = "确认后：不改动任何已有片段，只在所选剪切点后新增一条候选裁剪引用；原素材、原引用与源文件不变。",
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp,
                                            color = CueColors.InkSecondary
                                        )
                                    }
                                } else {
                                    CueStatusBanner(
                                        title = "需要选择插入点（不会自动改用最近剪切点）",
                                        message = reason ?: "没有可靠句尾：请选插入点。",
                                        status = CueStatus.WARNING
                                    )
                                }
                                // 无可靠句尾：必须选点；有可靠句尾：可改用最近剪切点 / 另选
                                val pickerOptions = if (defaultEnd == null) {
                                    anchorOptions.filter { !it.isSentenceEnd }
                                } else {
                                    anchorOptions
                                }
                                if (defaultEnd == null) {
                                    Text(
                                        text = "请选择插入点：",
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CueColors.InkPrimary
                                    )
                                    CueChoiceChips(
                                        options = pickerOptions,
                                        selected = pickerOptions.firstOrNull { it.anchor == effectiveAnchor },
                                        onSelect = { option ->
                                            if (isCommitting) return@CueChoiceChips
                                            onClearStatus()
                                            anchorOverride = option.anchor
                                            showAnchorPicker = false
                                        },
                                        label = { it.label }
                                    )
                                    if (effectiveAnchor == null) {
                                        Text(
                                            text = "未选择插入点时不能确认。",
                                            fontSize = 11.sp,
                                            color = CueColors.AccentCoralInk
                                        )
                                    }
                                } else {
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        verticalArrangement = Arrangement.spacedBy(0.dp)
                                    ) {
                                        if (anchorOverride != null) {
                                            CueTextAction(
                                                text = "恢复句尾插入",
                                                onClick = {
                                                    if (isCommitting) return@CueTextAction
                                                    onClearStatus()
                                                    anchorOverride = null
                                                    showAnchorPicker = false
                                                },
                                                enabled = !isCommitting
                                            )
                                        }
                                        if (effectiveAnchor !is QuoteInsertAnchor.AfterClip || effectiveAnchor.clipId != selectedLine.clipId) {
                                            CueTextAction(
                                                text = "改用本段末尾（最近剪切点）",
                                                onClick = {
                                                    if (isCommitting) return@CueTextAction
                                                    onClearStatus()
                                                    anchorOverride = QuoteInsertAnchor.AfterClip(selectedLine.clipId)
                                                    showAnchorPicker = false
                                                },
                                                enabled = !isCommitting
                                            )
                                        }
                                        CueTextAction(
                                            text = if (showAnchorPicker) "收起插入点" else "另选插入点",
                                            onClick = {
                                                if (isCommitting) return@CueTextAction
                                                showAnchorPicker = !showAnchorPicker
                                            },
                                            enabled = !isCommitting
                                        )
                                    }
                                    if (showAnchorPicker) {
                                        CueChoiceChips(
                                            options = pickerOptions,
                                            selected = pickerOptions.firstOrNull { it.anchor == effectiveAnchor },
                                            onSelect = { option ->
                                                if (isCommitting) return@CueChoiceChips
                                                onClearStatus()
                                                anchorOverride = if (option.anchor == defaultEnd) null else option.anchor
                                                showAnchorPicker = false
                                            },
                                            label = { it.label }
                                        )
                                    }
                                }
                                if (selectedLine.isClipLevel) {
                                    Text(
                                        text = "说明：这句原话只有场记 / 字幕草稿（片段级、无时间码），所以没有句尾可分割；请在上面点选一个插入点。",
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp,
                                        color = CueColors.InkSecondary
                                    )
                                }
                            }

                            SectionTitle("拖动两端调整范围（候选可用 ${QuotePictureEngine.formatSeconds(selectedCandidate.usableDurationMs)} 秒）")
                            val loMs = selectedCandidate.usableStartMs
                            val hiMs = selectedCandidate.usableEndMs
                            val canDrag = !isCommitting && hiMs - loMs >= QuoteSemantics.MIN_SPAN_MS && selectedCandidate.mediaReadable
                            val selectedMs = (rangeEndMs - rangeStartMs).coerceAtLeast(0L)
                            val previewSelectedPlayMs = previewPlan?.selectedPlayMs
                                ?: QuotePictureEngine.playDurationMs(rangeStartMs, rangeEndMs, candidateClip.speed)
                            // 任务卡 05 · 04 候选预览接入：整段（候选可用窗口）/ 推荐区间（稳定核心 + 留白 + 口述保护）；证据不足时退回手调。
                            candidateRangeDecision?.let { decision ->
                                CueChoiceChips(
                                    options = listOf(StableRangeMode.WHOLE, StableRangeMode.RECOMMENDED),
                                    selected = rangeFromStableToggle,
                                    onSelect = { mode ->
                                        if (isCommitting) return@CueChoiceChips
                                        if (mode == StableRangeMode.RECOMMENDED && !decision.available) return@CueChoiceChips
                                        onClearStatus()
                                        if (mode == StableRangeMode.WHOLE) {
                                            setRange(loMs, hiMs)
                                            rangeFromStableToggle = StableRangeMode.WHOLE
                                        } else {
                                            decision.selected?.let { opt ->
                                                setRange(opt.startMs, opt.endMs)
                                                rangeFromStableToggle = StableRangeMode.RECOMMENDED
                                            }
                                        }
                                    },
                                    label = { mode ->
                                        if (mode == StableRangeMode.WHOLE) {
                                            "整段 ${QuotePictureEngine.formatSeconds(decision.wholePlayMs)} 秒"
                                        } else if (decision.available) {
                                            "推荐区间 ${QuotePictureEngine.formatSeconds(decision.recommendedPlayMs)} 秒"
                                        } else {
                                            "推荐区间（证据不足）"
                                        }
                                    }
                                )
                                StableRangeDecisionSummary(
                                    decision = decision,
                                    option = decision.selected,
                                    maxReasons = 4
                                )
                                if (decision.available) {
                                    Text(
                                        text = "推荐区间会保留完整口述和两侧的留白，仍可拖动微调。",
                                        fontSize = 9.sp,
                                        lineHeight = 13.sp,
                                        color = CueColors.InkSecondary
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(CueDimens.radiusLg))
                                    .background(CueColors.SurfaceMuted)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "源 ${QuotePictureEngine.formatSourceMs(rangeStartMs)}–${QuotePictureEngine.formatSourceMs(rangeEndMs)}" +
                                        "（可用窗口 ${QuotePictureEngine.formatSeconds(loMs)}–${QuotePictureEngine.formatSeconds(hiMs)} 秒）" +
                                        " · 已选 ${QuotePictureEngine.formatSeconds(selectedMs)} 秒" +
                                        " · 预计成片 +${QuotePictureEngine.formatSeconds(previewSelectedPlayMs)} 秒" +
                                        "（速度 ${String.format(java.util.Locale.US, "%.1f", candidateClip.speed.coerceIn(0.5f, 2.0f))}×）",
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CueColors.InkPrimary
                                )
                                RangeSlider(
                                    value = (rangeStartMs / 1000f)..(rangeEndMs / 1000f),
                                    onValueChange = { r ->
                                        if (!canDrag) return@RangeSlider
                                        val newStartRaw = (r.start * 1000f).roundToLong()
                                        val newEndRaw = (r.endInclusive * 1000f).roundToLong()
                                        rangeFromStableToggle = null
                                        setRange(newStartRaw, newEndRaw)
                                    },
                                    valueRange = (loMs / 1000f)..(hiMs.coerceAtLeast(loMs + 1L) / 1000f),
                                    enabled = canDrag,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .semantics { contentDescription = "候选范围两端可拖动" }
                                )
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    val step = 500L
                                    CueSecondaryButton(
                                        text = "起点 −0.5 秒",
                                        onClick = { rangeFromStableToggle = null; setRange(rangeStartMs - step, rangeEndMs) },
                                        compact = true,
                                        enabled = canDrag && rangeStartMs > loMs
                                    )
                                    CueSecondaryButton(
                                        text = "起点 +0.5 秒",
                                        onClick = { rangeFromStableToggle = null; setRange(rangeStartMs + step, rangeEndMs) },
                                        compact = true,
                                        enabled = canDrag && rangeStartMs + step <= rangeEndMs - QuoteSemantics.MIN_SPAN_MS
                                    )
                                    CueSecondaryButton(
                                        text = "终点 −0.5 秒",
                                        onClick = { rangeFromStableToggle = null; setRange(rangeStartMs, rangeEndMs - step) },
                                        compact = true,
                                        enabled = canDrag && rangeEndMs - step >= rangeStartMs + QuoteSemantics.MIN_SPAN_MS
                                    )
                                    CueSecondaryButton(
                                        text = "终点 +0.5 秒",
                                        onClick = { rangeFromStableToggle = null; setRange(rangeStartMs, rangeEndMs + step) },
                                        compact = true,
                                        enabled = canDrag && rangeEndMs < hiMs
                                    )
                                }
                                Text(
                                    text = "采用范围限制在候选片段当前有效窗口内（至少 0.5 秒）；只读取，不改动候选原片段。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                            }

                            if (!candidateReadable) {
                                CueStatusBanner(
                                    title = "候选源文件不可读",
                                    message = "无法试放与采用；请换下一段、重新手选素材，或现场补拍。",
                                    status = CueStatus.ERROR
                                )
                            } else if (previewPlan != null && previewRequested && canPreview) {
                                CueChoiceChips(
                                    options = listOf(QuotePreviewMode.SEQUENCE, QuotePreviewMode.LOOP_CANDIDATE),
                                    selected = previewMode,
                                    onSelect = { mode ->
                                        if (!isCommitting) previewMode = mode
                                    },
                                    label = { it.label }
                                )
                                val caption = if (previewMode == QuotePreviewMode.SEQUENCE) {
                                    "试放衔接：前文 ${QuotePictureEngine.formatSeconds(previewPlan.beforePlayMs)} 秒 ＋ 选中 " +
                                        "${QuotePictureEngine.formatSeconds(previewPlan.selectedPlayMs)} 秒 ＋ 后文 " +
                                        "${QuotePictureEngine.formatSeconds(previewPlan.afterPlayMs)} 秒（共 " +
                                        "${QuotePictureEngine.formatSeconds(previewPlan.totalPlayMs)} 秒，循环播放）。" +
                                        "采用后成片时长增加 ${QuotePictureEngine.formatSeconds(previewPlan.selectedPlayMs)} 秒。"
                                } else {
                                    "循环预览：只循环选中范围 ${QuotePictureEngine.formatSeconds(previewPlan.selectedPlayMs)} 秒（点画面可暂停 / 继续）。"
                                }
                                Text(
                                    text = caption,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CueColors.InkPrimary
                                )
                                QuotePreviewFrame(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(192.dp)
                                        .clip(RoundedCornerShape(CueDimens.radiusLg))
                                ) {
                                    key(previewMode, selectedCandidate.key, candidateClip.id, rangeStartMs, rangeEndMs, effectiveAnchor, selectedLine.key) {
                                        if (previewMode == QuotePreviewMode.SEQUENCE) {
                                            VideoClipPreviewPlayer(
                                                clip = previewPlan.selectedClip,
                                                playlistClips = previewPlan.sequence,
                                                modifier = Modifier.fillMaxSize(),
                                                autoPlay = true,
                                                showSequenceToggle = true,
                                                defaultFullSequence = true,
                                                fillParentHeight = true,
                                                holdOriginalEnabled = false,
                                                suspendPlayback = isCommitting
                                            )
                                        } else {
                                            VideoClipPreviewPlayer(
                                                clip = previewPlan.selectedClip,
                                                modifier = Modifier.fillMaxSize(),
                                                autoPlay = true,
                                                showSequenceToggle = false,
                                                defaultFullSequence = false,
                                                fillParentHeight = true,
                                                holdOriginalEnabled = false,
                                                suspendPlayback = isCommitting
                                            )
                                        }
                                    }
                                }
                                previewPlan.notes.forEach { note ->
                                    Text("· $note", fontSize = 10.sp, lineHeight = 14.sp, color = CueColors.InkSecondary)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (displayedCandidates.size > 1) {
                                        CueSecondaryButton(
                                            text = "换下一段",
                                            onClick = {
                                                if (isCommitting) return@CueSecondaryButton
                                                val idx = displayedCandidates.indexOfFirst { it.key == selectedCandidateKey }
                                                val next = displayedCandidates[(idx + 1).mod(displayedCandidates.size)]
                                                selectCandidate(next)
                                            },
                                            compact = true,
                                            enabled = !isCommitting
                                        )
                                    }
                                    Text(
                                        text = if (displayedCandidates.size > 1) "点画面播放 / 暂停；「换下一段」切换下一个候选。" else "点画面播放 / 暂停。",
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp,
                                        color = CueColors.InkSecondary,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            } else {
                                Text(
                                    text = if (effectiveAnchor == null) "选择插入点后即可试放。" else "点下方「试放」查看插入前后的衔接。",
                                    fontSize = 11.sp,
                                    color = CueColors.InkSecondary
                                )
                            }

                        } else {
                            SectionTitle("只换画面 · 成片时长不变")
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(CueDimens.radiusLg))
                                    .background(CueColors.SurfaceMuted)
                                    .border(CueDimens.strokeHairline, CueColors.BorderHairline, RoundedCornerShape(CueDimens.radiusLg))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "主片：所选原话所在片段 #${quoteSourceClip.id} · 原片总时长 ${QuotePictureEngine.formatSeconds(quoteSourceClip.durationMs)} 秒" +
                                        "（当前有效 ${pictureMainWindow?.let { "${QuotePictureEngine.formatSeconds(it.durationMs)} 秒（${PictureReplacementEngine.fmt(it.startMs)}–${PictureReplacementEngine.fmt(it.endMs)}）" } ?: "无"}）" +
                                        "；导出输出画幅：${ExportAspectRatio.fromNameSafe(project?.aspectRatio).displayName}",
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CueColors.InkPrimary
                                )
                                Text(
                                    text = "补充片静音，沿用自己的脱敏框。目标区间不能与已有替换重叠。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                                if (existingForMain.isNotEmpty()) {
                                    Text(
                                        text = "该主片已有换画面（${existingForMain.size} 条）：",
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CueColors.InkPrimary
                                    )
                                    existingForMain.forEach { a ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = "目标源 ${PictureReplacementEngine.fmt(a.targetStartMs)}–${PictureReplacementEngine.fmt(a.targetEndMs)} → 补充片段 #${a.supplementClipId} · ${a.fitMode.label}",
                                                fontSize = 10.sp,
                                                lineHeight = 14.sp,
                                                color = CueColors.InkPrimary,
                                                modifier = Modifier.weight(1f)
                                            )
                                            CueTextAction(
                                                text = "返回原画面",
                                                onClick = {
                                                    if (!isCommitting) {
                                                        onRemovePictureReplacement(a.associationId)
                                                        pictureSaveResult = null
                                                    }
                                                },
                                                enabled = !isCommitting
                                            )
                                        }
                                    }
                                }
                                if (pictureDraft != null && pictureMainWindow != null) {
                                    if (canSavePicture && previewRequested) {
                                        QuoteReplacementPlayer(
                                            main = quoteSourceClip, supplement = candidateClip, draft = pictureDraft,
                                            cues = subtitles, aspect = ExportAspectRatio.fromNameSafe(project?.aspectRatio)
                                        )
                                    }
                                    val mainWin = pictureMainWindow
                                    val suppWin = remember(candidateClip.id, candidateClip.trimStartMs, candidateClip.trimEndMs, candidateClip.durationMs) {
                                        QuotePictureEngine.effectiveWindow(candidateClip)
                                    }
                                    val targetLo = mainWin.startMs
                                    val targetHi = mainWin.endMs
                                    val targetCanDrag = !isCommitting && targetHi - targetLo >= PictureReplacementSemantics.MIN_TARGET_MS
                                    fun setTarget(s: Long, e: Long) {
                                        PictureReplacementEngine.clampTargetRange(quoteSourceClip, s, e)?.let { (ns, ne) ->
                                            pictureTargetStartMs = ns
                                            pictureTargetEndMs = ne
                                            pictureSaveResult = null
                                            pictureShortenHint = null
                                        }
                                    }
                                    val targetMs = (pictureTargetEndMs - pictureTargetStartMs).coerceAtLeast(0L)
                                    val targetPlayMs = pictureValidation?.targetPlayMs
                                        ?: PictureReplacementEngine.targetPlayDurationMs(quoteSourceClip, pictureTargetStartMs, pictureTargetEndMs)
                                    Text(
                                        text = "目标时段（主片源）${PictureReplacementEngine.fmt(pictureTargetStartMs)}–${PictureReplacementEngine.fmt(pictureTargetEndMs)}" +
                                            "（源 ${QuotePictureEngine.formatSeconds(targetMs)} 秒）→ 成片画面 ${QuotePictureEngine.formatSeconds(targetPlayMs)} 秒" +
                                            "（主片速度 ${String.format(java.util.Locale.US, "%.1f", quoteSourceClip.speed.coerceIn(0.5f, 2.0f))}×；原片总时长 ${QuotePictureEngine.formatSeconds(quoteSourceClip.durationMs)} 秒不变）",
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CueColors.InkPrimary
                                    )
                                    RangeSlider(
                                        value = (pictureTargetStartMs / 1000f)..(pictureTargetEndMs / 1000f),
                                        onValueChange = { r ->
                                            if (!targetCanDrag) return@RangeSlider
                                            PictureReplacementEngine.clampTargetRange(
                                                quoteSourceClip,
                                                (r.start * 1000f).roundToLong(),
                                                (r.endInclusive * 1000f).roundToLong()
                                            )?.let { (s, e) ->
                                                pictureTargetStartMs = s
                                                pictureTargetEndMs = e
                                                pictureSaveResult = null
                                                pictureShortenHint = null
                                            }
                                        },
                                        valueRange = (targetLo / 1000f)..(targetHi.coerceAtLeast(targetLo + 1L) / 1000f),
                                        enabled = targetCanDrag,
                                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "只换画面目标时段两端可拖动" }
                                    )
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        val step = 500L
                                        CueSecondaryButton(text = "目标起点 −0.5 秒", onClick = { setTarget(pictureTargetStartMs - step, pictureTargetEndMs) }, compact = true, enabled = targetCanDrag && pictureTargetStartMs > targetLo)
                                        CueSecondaryButton(text = "目标起点 +0.5 秒", onClick = { setTarget(pictureTargetStartMs + step, pictureTargetEndMs) }, compact = true, enabled = targetCanDrag && pictureTargetStartMs + step <= pictureTargetEndMs - PictureReplacementSemantics.MIN_TARGET_MS)
                                        CueSecondaryButton(text = "目标终点 −0.5 秒", onClick = { setTarget(pictureTargetStartMs, pictureTargetEndMs - step) }, compact = true, enabled = targetCanDrag && pictureTargetEndMs - step >= pictureTargetStartMs + PictureReplacementSemantics.MIN_TARGET_MS)
                                        CueSecondaryButton(text = "目标终点 +0.5 秒", onClick = { setTarget(pictureTargetStartMs, pictureTargetEndMs + step) }, compact = true, enabled = targetCanDrag && pictureTargetEndMs < targetHi)
                                        if (pictureMainWindow.durationMs >= PictureReplacementSemantics.MIN_TARGET_MS) {
                                            CueSecondaryButton(
                                                text = "用所选原话区间 ${PictureReplacementEngine.fmt(pictureDefaultTarget.first)}–${PictureReplacementEngine.fmt(pictureDefaultTarget.second)}",
                                                onClick = { setTarget(pictureDefaultTarget.first, pictureDefaultTarget.second) },
                                                compact = true,
                                                enabled = !isCommitting
                                            )
                                        }
                                    }

                                    if (suppWin != null) {
                                        val srcLo = suppWin.startMs
                                        val srcHi = suppWin.endMs
                                        val srcCanDrag = !isCommitting && srcHi - srcLo >= 200L
                                        val srcSelectedMs = (pictureSourceEndMs - pictureSourceStartMs).coerceAtLeast(0L)
                                        Text(
                                            text = "补充画面：片段 #${candidateClip.id}（源可用 ${PictureReplacementEngine.fmt(srcLo)}–${PictureReplacementEngine.fmt(srcHi)}，共 ${QuotePictureEngine.formatSeconds(suppWin.durationMs)} 秒）" +
                                                "；采用源 ${PictureReplacementEngine.fmt(pictureSourceStartMs)}–${PictureReplacementEngine.fmt(pictureSourceEndMs)}（${QuotePictureEngine.formatSeconds(srcSelectedMs)} 秒，静音 1×）→ 实际使用前 ${QuotePictureEngine.formatSeconds(targetPlayMs)} 秒",
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = CueColors.InkPrimary
                                        )
                                        RangeSlider(
                                            value = (pictureSourceStartMs / 1000f)..(pictureSourceEndMs / 1000f),
                                            onValueChange = { r ->
                                                if (!srcCanDrag) return@RangeSlider
                                                PictureReplacementEngine.clampSourceRange(
                                                    candidateClip,
                                                    (r.start * 1000f).roundToLong(),
                                                    (r.endInclusive * 1000f).roundToLong(),
                                                    minMs = 200L
                                                )?.let { (s, e) ->
                                                    pictureSourceStartMs = s
                                                    pictureSourceEndMs = e
                                                    pictureSaveResult = null
                                                    pictureShortenHint = null
                                                }
                                            },
                                            valueRange = (srcLo / 1000f)..(srcHi.coerceAtLeast(srcLo + 1L) / 1000f),
                                            enabled = srcCanDrag,
                                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "补充画面源范围两端可拖动" }
                                        )
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            fun setSource(s: Long, e: Long) {
                                                PictureReplacementEngine.clampSourceRange(candidateClip, s, e, minMs = 200L)?.let { (ns, ne) ->
                                                    pictureSourceStartMs = ns
                                                    pictureSourceEndMs = ne
                                                    pictureSaveResult = null
                                                    pictureShortenHint = null
                                                }
                                            }
                                            val step = 500L
                                            CueSecondaryButton(text = "补充起点 −0.5 秒", onClick = { setSource(pictureSourceStartMs - step, pictureSourceEndMs) }, compact = true, enabled = srcCanDrag && pictureSourceStartMs > srcLo)
                                            CueSecondaryButton(text = "补充起点 +0.5 秒", onClick = { setSource(pictureSourceStartMs + step, pictureSourceEndMs) }, compact = true, enabled = srcCanDrag && pictureSourceStartMs + step <= pictureSourceEndMs - 200L)
                                            CueSecondaryButton(text = "补充终点 −0.5 秒", onClick = { setSource(pictureSourceStartMs, pictureSourceEndMs - step) }, compact = true, enabled = srcCanDrag && pictureSourceEndMs - step >= pictureSourceStartMs + 200L)
                                            CueSecondaryButton(text = "补充终点 +0.5 秒", onClick = { setSource(pictureSourceStartMs, pictureSourceEndMs + step) }, compact = true, enabled = srcCanDrag && pictureSourceEndMs < srcHi)
                                            CueSecondaryButton(
                                                text = "沿用插入模式的选区",
                                                onClick = { setSource(rangeStartMs, rangeEndMs) },
                                                compact = true,
                                                enabled = srcCanDrag
                                            )
                                        }
                                    } else {
                                        CueStatusBanner(message = "补充片没有可用画面范围，请改选补充片。", status = CueStatus.ERROR)
                                    }

                                    Text(
                                        text = "画幅处理（横竖混拍 / 比例不同时如何把补充画面放进主片画幅）：",
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CueColors.InkPrimary
                                    )
                                    CueChoiceChips(
                                        options = PictureFitMode.entries,
                                        selected = pictureFitMode,
                                        onSelect = { mode ->
                                            if (isCommitting) return@CueChoiceChips
                                            pictureFitMode = mode
                                            pictureSaveResult = null
                                        },
                                        label = { it.label }
                                    )
                                    Text(
                                        text = "${pictureFitMode.hint}；输出画幅 ${ExportAspectRatio.fromNameSafe(project?.aspectRatio).displayName} 时，主片与补充画面按同一目标画幅处理。",
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp,
                                        color = CueColors.InkSecondary
                                    )

                                    val validation = pictureValidation.takeUnless { pictureSaveResult?.valid == true }
                                    if (validation != null && !validation.valid) {
                                        validation.issues.forEach { issue ->
                                            Text(
                                                text = "· ${issue.message}",
                                                fontSize = 11.sp,
                                                lineHeight = 15.sp,
                                                color = CueColors.AccentCoralInk
                                            )
                                        }
                                        if (validation.shortfallMs > 0L) {
                                            val suggested = PictureReplacementEngine.suggestShortenedTarget(
                                                quoteSourceClip,
                                                pictureTargetStartMs,
                                                pictureTargetEndMs,
                                                (pictureSourceEndMs - pictureSourceStartMs).coerceAtLeast(0L)
                                            )
                                            if (suggested != null) {
                                                CueSecondaryButton(
                                                    text = "缩短覆盖到 ${PictureReplacementEngine.fmt(suggested.first)}–${PictureReplacementEngine.fmt(suggested.second)}（适配源片长度）",
                                                    onClick = { setTarget(suggested.first, suggested.second) },
                                                    compact = true,
                                                    enabled = !isCommitting
                                                )
                                            } else {
                                                Text(
                                                    text = "补充片可用画面不足：即使缩短到最短目标仍不够，请改选上方其它候选补充片或现场补拍。",
                                                    fontSize = 10.sp,
                                                    lineHeight = 14.sp,
                                                    color = CueColors.AccentCoralInk
                                                )
                                            }
                                        }
                                        if (validation.conflict) {
                                            Text(
                                                text = "冲突提示：同一主片内首版只允许互不重叠的目标区间；请先在上方「返回原画面」移除已有换画面，或调整目标时段。",
                                                fontSize = 10.sp,
                                                lineHeight = 14.sp,
                                                color = CueColors.AccentCoralInk
                                            )
                                        }
                                    } else if (validation != null && validation.valid) {
                                        if (!PictureReplacementEngine.redactionVerified(candidateClip, sensitiveRedactionEnabled = true)) {
                                            CueStatusBanner(
                                                title = "补充画面尚未完成敏感信息扫描",
                                                message = "可以保存并预览，但导出会被拦截，直到在剪辑台换画面状态卡点「扫描该素材」完成扫描并人工核对（或移除换画面）。补充画面只会应用它自己的脱敏框，不会套用主片遮罩。",
                                                status = CueStatus.WARNING
                                            )
                                        } else {
                                            Text(
                                                text = "校验通过：目标时段在主片有效范围内且与已有换画面不重叠；补充片源够长；成片总时长不变。",
                                                fontSize = 11.sp,
                                                lineHeight = 15.sp,
                                                color = CueColors.AccentEmerald
                                            )
                                        }
                                    }
                                    if (pictureShortenHint != null) {
                                        Text(
                                            text = pictureShortenHint ?: "",
                                            fontSize = 10.sp,
                                            lineHeight = 14.sp,
                                            color = CueColors.AccentBlue
                                        )
                                    }
                                    pictureSaveResult?.let { res ->
                                        if (res.valid) {
                                            Text(
                                                text = "已保存「只换画面，保留原声」：可一键返回原画面或撤销一次；播放器与导出使用同一份时间映射。",
                                                fontSize = 11.sp,
                                                lineHeight = 15.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = CueColors.AccentEmerald
                                            )
                                        } else {
                                            res.issues.forEach { issue ->
                                                Text("· ${issue.message}", fontSize = 10.sp, lineHeight = 14.sp, color = CueColors.AccentCoralInk)
                                            }
                                        }
                                    }
                                    if (!pictureReplacementMessage.isNullOrBlank()) {
                                        Text(
                                            text = pictureReplacementMessage ?: "",
                                            fontSize = 10.sp,
                                            lineHeight = 14.sp,
                                            color = CueColors.AccentBlue
                                        )
                                    }
                                }
                            }
                        }
                    } else if (selectedLine != null && displayedCandidates.isNotEmpty()) {
                        Text(
                            text = "选一段素材后，可以插入或只换画面。",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = CueColors.InkSecondary
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))
                }

                // 筛选原话期间不能误用旧原话的候选和提交按钮。
                if (!choosingLine) Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (selectedCandidate != null && candidateClip != null && pictureSaveResult?.valid != true) {
                        val addedMs = QuotePictureEngine.playDurationMs(rangeStartMs, rangeEndMs, candidateClip.speed)
                        CueChoiceChips(
                            options = listOf(false, true),
                            selected = pictureOpen,
                            onSelect = { replace ->
                                if (!isCommitting && replace != pictureOpen) {
                                    onDismissPictureReplacementMessage()
                                    pictureSaveResult = null
                                    pictureShortenHint = null
                                    if (replace) {
                                        PictureReplacementEngine.clampSourceRange(candidateClip, rangeStartMs, rangeEndMs)
                                            ?.let { (start, end) -> pictureSourceStartMs = start; pictureSourceEndMs = end }
                                    }
                                    pictureOpen = replace
                                }
                            },
                            label = { if (it) "只换画面 · 保留原声" else "插入 · +${QuotePictureEngine.formatSeconds(addedMs)} 秒" },
                            columns = 2
                        )
                    }
                    val anchorMissing = selectedCandidate != null && effectiveAnchor == null
                    if (editingPicture) {
                        val message = when {
                            pictureSaveResult?.valid == true -> "已保留原声并保存换画面，可返回剪辑台。"
                            !candidateReadable || !sourceReadable -> "文件不可读，请恢复文件或更换素材。"
                            sourceLocked -> "原话片段已锁定，请先解锁。"
                            !canSavePicture -> pictureValidation?.issues?.firstOrNull()?.message ?: "请检查画面范围。"
                            !PictureReplacementEngine.redactionVerified(candidateClip, true) -> "可以保存，导出前需完成补充片脱敏扫描。"
                            else -> "仅替换画面，原声、字幕和成片时长不变。"
                        }
                        Text(message, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (canSavePicture || pictureSaveResult?.valid == true) CueColors.InkSecondary else CueColors.AccentCoralInk)
                    } else if (anchorMissing) {
                        Text(
                            text = "未选择插入点，暂时不能确认（不会自动改用最近剪切点）。",
                            fontSize = 11.sp,
                            color = CueColors.AccentCoralInk
                        )
                    } else if (selectedCandidate != null && selectedCandidate.mediaReadable && !canConfirm && !isCommitting) {
                        Text(
                            text = "当前草稿还不能确认：请检查原话是否在时间线 / 片段是否锁定 / 范围是否有效。",
                            fontSize = 11.sp,
                            color = CueColors.AccentCoralInk
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (canPreview) {
                            CueTextAction(
                                text = if (previewRequested) "关闭试放" else "试放",
                                onClick = { previewRequested = !previewRequested }
                            )
                        } else if (!editingPicture) CueTextAction(
                            text = "保留原话",
                            onClick = { if (!isCommitting) onKeepQuote() },
                            enabled = !isCommitting
                        )
                        CueTextAction(
                            text = if (editingPicture && pictureSaveResult?.valid == true) "完成" else "取消",
                            onClick = { if (!isCommitting) onDismiss() },
                            status = CueStatus.NEUTRAL,
                            enabled = !isCommitting
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        if (editingPicture) {
                            CuePrimaryButton(
                                text = if (pictureSaveResult?.valid == true) "已保存" else "确认只换画面",
                                onClick = {
                                    if (!canSavePicture) return@CuePrimaryButton
                                    previewRequested = false
                                    pictureSaveResult = onSavePictureReplacement(pictureDraft ?: return@CuePrimaryButton)
                                },
                                enabled = canSavePicture
                            )
                        } else CuePrimaryButton(
                            text = "确认插入",
                            onClick = {
                                if (!canConfirm) return@CuePrimaryButton
                                val line = selectedLine ?: return@CuePrimaryButton
                                val candidate = selectedCandidate ?: return@CuePrimaryButton
                                val anchor = effectiveAnchor ?: return@CuePrimaryButton
                                onApply(
                                    QuotePictureEngine.buildDraft(
                                        projectId = project?.id ?: source.projectId,
                                        clips = clips,
                                        line = line,
                                        anchor = anchor,
                                        candidate = candidate,
                                        rangeStartMs = rangeStartMs,
                                        rangeEndMs = rangeEndMs,
                                        keywordsInput = keywordInput
                                    )
                                )
                            },
                            enabled = canConfirm,
                            loading = isCommitting
                        )
                    }
                }
            }
        }
    }
}

/** 补拍回调载荷（避免 Compose 回调参数过长；字段与 [QuotePictureEngine.buildReshootContext] 一致）。 */
internal data class QuoteReshootCallbackContext(
    val context: com.cuelens.app.quote.QuoteReshootContext,
    val subject: String
)

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold,
        color = CueColors.InkPrimary
    )
}

@Composable
internal fun QuoteLineCard(
    line: QuoteLine,
    selected: Boolean,
    enabled: Boolean,
    showLocation: Boolean = true,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusLg)
    val isSelected = selected
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isSelected) CueColors.AccentBlueSoft else CueColors.SurfaceMuted)
            .border(
                if (isSelected) CueDimens.strokeEmphasis else CueDimens.strokeHairline,
                if (isSelected) CueColors.AccentBlue else CueColors.BorderHairline,
                shape
            )
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { this.selected = isSelected }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = line.displayText.ifBlank { "（空文本）" },
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (line.isClipLevel) CueTag("片段级", status = CueStatus.WARNING)
            if (line.state == QuoteLineState.CUT_AWAY) CueTag("已剪掉", status = CueStatus.ERROR)
            if (selected) CueTag("已选", status = CueStatus.INFO)
        }
        Text(
            text = if (showLocation) QuotePictureEngine.lineLocationLabel(line)
                else "第 ${line.timelineClipIndex + 1} 段 · ${QuotePictureEngine.formatSourceMs(line.timelineStartMs)}–${QuotePictureEngine.formatSourceMs(line.timelineEndMs)}",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        if (line.textEn.isNotBlank() && line.textZh.isNotBlank()) {
            Text(
                text = "英文：${line.textEn}",
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun QuoteCandidateCard(
    index: Int,
    candidate: QuoteCandidate,
    clip: ClipEntity?,
    readable: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    var details by remember(candidate) { mutableStateOf(false) }
    val shape = RoundedCornerShape(CueDimens.radiusLg)
    val isSelected = selected
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isSelected) CueColors.AccentBlueSoft else CueColors.SurfaceMuted)
            .border(
                if (isSelected) CueDimens.strokeEmphasis else CueDimens.strokeHairline,
                if (isSelected) CueColors.AccentBlue else CueColors.BorderHairline,
                shape
            )
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { this.selected = isSelected }
            .padding(9.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        val thumb = Modifier.width(86.dp).height(64.dp)
        if (clip != null && readable && candidate.mediaReadable) {
            key(clip.filePath, candidate.defaultRangeStartMs, candidate.defaultRangeEndMs) {
                val duration = (candidate.defaultRangeEndMs - candidate.defaultRangeStartMs).coerceAtLeast(1L)
                FilmstripClipBox(
                    clip = clip,
                    sourceStartMs = candidate.defaultRangeStartMs,
                    sourceEndMs = candidate.defaultRangeEndMs,
                    playbackDurationMs = duration,
                    dpPerSecond = 86_000f / duration,
                    frameWidthDp = 86.dp,
                    frameHeightDp = 64.dp,
                    modifier = thumb
                )
            }
        } else {
            VideoThumbnailBox(thumbnailPath = "", modifier = thumb, cornerRadius = 8.dp)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val title = if (candidate.manual) "手选素材" else "候选 ${index + 1}"
            val available = if (readable && candidate.mediaReadable)
                "可用 ${QuotePictureEngine.formatSeconds(candidate.usableDurationMs)} 秒" else "文件不可读"
            Text("$title · $available", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                color = if (readable && candidate.mediaReadable) CueColors.InkPrimary else CueColors.AccentCoralInk)
            val position = when {
                candidate.alreadyInEdit && candidate.timelineIndex >= 0 -> "第 ${candidate.timelineIndex + 1} 段"
                candidate.alreadyInEdit -> "已入剪"
                else -> "素材库（未入剪）"
            }
            val sourceLabel = candidate.matchSourceLabels.joinToString(" / ").ifBlank { "手选" }
            Text("$position · $sourceLabel", fontSize = 11.sp, color = CueColors.InkSecondary,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (selected) {
                CueTextAction(if (details) "收起依据" else "查看匹配依据", onClick = { details = !details })
            }
            if (!details || !selected) return@Column
            Text("片段 #${candidate.clipId} · ${candidate.relevanceNote}", fontSize = 11.sp, color = CueColors.InkPrimary)
            candidate.basisLines.take(2).forEach { basis ->
                Text(
                    text = "· $basis",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (candidate.matchedKeywords.isNotEmpty()) {
                Text(
                    text = "命中关键词：${candidate.matchedKeywords.joinToString("、")}",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary
                )
            }
            Text(
                text = "默认范围 ${QuotePictureEngine.formatSourceMs(candidate.defaultRangeStartMs)}–" +
                    "${QuotePictureEngine.formatSourceMs(candidate.defaultRangeEndMs)}" +
                    "（${QuotePictureEngine.formatSeconds(candidate.defaultRangeEndMs - candidate.defaultRangeStartMs)} 秒，可拖动调整）",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}

@Composable
private fun QuoteManualClipRow(
    clip: ClipEntity,
    readable: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.SurfaceMuted)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        VideoThumbnailBox(
            thumbnailPath = clip.thumbnailPath,
            modifier = Modifier
                .width(64.dp)
                .height(44.dp),
            cornerRadius = 6.dp
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val snippet = clip.subtitleDraft.trim().ifBlank { clip.voiceNote.trim() }.ifBlank { clip.subtitleEn.trim() }
                .ifBlank { clip.visualTags.trim() }.ifBlank { "无文本" }.take(26)
            Text(
                text = "片段 #${clip.id} · $snippet",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val window = QuotePictureEngine.effectiveWindow(clip)
            val usable = window?.durationMs ?: 0L
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                CueTag(
                    text = if (clip.includeInEdit) "已入剪" else "未入剪",
                    status = if (clip.includeInEdit) CueStatus.SUCCESS else CueStatus.NEUTRAL
                )
                CueTag("可用 ${QuotePictureEngine.formatSeconds(usable)} 秒", status = CueStatus.INFO)
                if (!readable) CueTag("文件不可读", status = CueStatus.ERROR)
            }
        }
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            tint = CueColors.InkMuted,
            modifier = Modifier.size(16.dp)
        )
    }
}
