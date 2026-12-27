package com.cuelens.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cuelens.app.compare.CreatorDecisionLogic
import com.cuelens.app.compare.CreatorDecisionSummary
import com.cuelens.app.compare.VersionCompareLogic
import com.cuelens.app.journey.CreatorJourneyInput
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.replace.ResolvedPictureReplacement
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A/B 对比视图的声音输出归属：同一时刻只允许一侧有声，或两侧都静音。 */
private enum class CompareAudioOwner(val shortLabel: String) {
    A("A 有声"),
    B("B 有声"),
    MUTE("都静音")
}

/**
 * 版本 A/B 对比弹窗：
 * - 平板左右并排、手机上下并排展示 A / B 两个版本（可选「当前编辑中」或任一已保存快照）；
 * - 显示版本名、快照时间、工程首次导出时间与差异摘要（片段数 / 总时长 / BGM / LUT / 画幅 / 字幕条数 / 配音 / 变速 / 裁剪 / 转场 / 音量 / 片段级改动）；
 * - 两侧预览复用 [VideoClipPreviewPlayer]，通过 [VideoClipPreviewPlayer.muted] 保证同一时刻仅一侧有声（或都静音），
 *   播放 / 暂停 / 拖动进度由统一控制条经 [VideoClipPreviewPlayer.externalPlayStateRequest] 与
 *   [VideoClipPreviewPlayer.externalSeekRequest] 同步驱动，进度按 [VersionCompareLogic.mapGlobalTime] 映射到另一侧；
 * - 每个已保存版本可一键「切到此版本」，「回滚」可恢复到最近一次切换版本前的完整状态。
 */
@Composable
fun VersionCompareDialog(
    isTablet: Boolean,
    projectTitle: String,
    projectFirstExportedAtMs: Long,
    activeVersionName: String,
    options: List<VersionCompareLogic.VersionCompareOption>,
    motionOverlays: List<MotionOverlayEntity>,
    sfxEvents: List<SfxEventEntity>,
    manualRedactionsByClip: Map<Long, List<ManualRedactionRegion>>,
    blurPasserbyFaces: Boolean,
    aiDisclosureEnabled: Boolean,
    subtitleStyle: SubtitleStylePreset,
    voiceEnhanceDspEnabled: Boolean,
    canApplyVersion: Boolean,
    canRollbackVersionSwitch: Boolean,
    onSwitchVersion: (TimelineVersionEntity) -> Unit,
    onRollbackVersionSwitch: () -> Unit,
    /** 任务卡 08：原意检查入口（与发布前检查共用同一份只读报告；切换版本后可回来看改意提示）。 */
    meaningReport: MeaningCheckReport = MeaningCheckReport.EMPTY,
    onOpenMeaningCheck: () -> Unit = {},
    /** P06：当前编辑中生效 / 失效的换画面关联（只读；已保存版本快照不保存换画面）。 */
    currentPictureReplacements: List<ResolvedPictureReplacement> = emptyList(),
    onDismiss: () -> Unit,
    /** R17：创作过程与成果展示（只读输入；由剪辑台从当前工程真实数据构建，为 null 时不显示入口）。 */
    journeyInput: CreatorJourneyInput? = null
) {
    val initialPair = remember { VersionCompareLogic.pickDefaultComparePair(options, activeVersionName) }
    if (initialPair == null || options.size < 2) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            Surface(modifier = Modifier.fillMaxSize(), color = CueColors.BgCanvas) {
                Column(
                    modifier = Modifier.fillMaxSize().statusBarsPadding().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("暂无可对比的版本", fontSize = CueTypography.sectionTitleSize, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "请先通过「一材多剪 · 派生版本」生成并保存至少一个时间线版本，再进行 A/B 对比。",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.InkSecondary
                    )
                    Spacer(Modifier.height(12.dp))
                    StudioPill(onClick = onDismiss, minTouchTarget = true) {
                        Text("关闭", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary)
                    }
                }
            }
        }
        return
    }

    var sideAId by remember { mutableStateOf(initialPair.first) }
    var sideBId by remember { mutableStateOf(initialPair.second) }
    val optionA = options.firstOrNull { it.versionId == sideAId } ?: options.first()
    val optionB = options.firstOrNull { it.versionId == sideBId && it.versionId != optionA.versionId }
        ?: options.firstOrNull { it.versionId != optionA.versionId }
        ?: options.first()

    // 统一播放控制（同一时刻仅一侧有声或都静音）
    var audioOwner by remember { mutableStateOf(CompareAudioOwner.A) }
    var transportPlaying by remember { mutableStateOf(false) }
    var transportSeq by remember { mutableIntStateOf(0) }
    var playRequest by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    var seekSeq by remember { mutableIntStateOf(0) }
    var seekRequestA by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var seekRequestB by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var posA by remember { mutableLongStateOf(0L) }
    var totalA by remember { mutableLongStateOf(0L) }
    var posB by remember { mutableLongStateOf(0L) }
    var totalB by remember { mutableLongStateOf(0L) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }

    var appliedName by remember { mutableStateOf<String?>(null) }
    var rollbackNote by remember { mutableStateOf<String?>(null) }
    // R17：创作过程与成果展示（只读弹窗；定位时按当前工程时间线换算到当前侧 / 主控侧并跳到该成片位置）
    var showJourney by remember { mutableStateOf(false) }

    // 进度以有声侧时间轴为准；B 侧没有可播放片段时退回 A 侧，避免统一控制条失效
    val masterIsB = audioOwner == CompareAudioOwner.B && totalB > 0L
    val masterTotal = (if (masterIsB) totalB else totalA).coerceAtLeast(0L)
    val masterPos = (scrubMs ?: (if (masterIsB) posB else posA)).coerceIn(0L, masterTotal)

    // P06 · 创作者决定：素材来源只从当前工程可查到的片段读取；已保存版本快照不保存换画面 / 逐句字幕 / 操作来源。
    val context = LocalContext.current
    val replayScope = rememberCoroutineScope()
    val clipSources = remember(options) {
        val map = LinkedHashMap<Long, CreatorDecisionLogic.ClipSource>()
        options.forEach { opt ->
            opt.previewClips.forEach { c ->
                if (c.id !in map) {
                    val path = c.filePath.trim()
                    map[c.id] = CreatorDecisionLogic.ClipSource(
                        clipId = c.id,
                        sourceKey = path,
                        filePath = path,
                        durationMs = c.durationMs,
                        fileExists = path.isNotEmpty() && File(path).exists()
                    )
                }
            }
        }
        map
    }
    val currentPictureEvidence = remember(currentPictureReplacements) {
        CreatorDecisionLogic.pictureEvidenceFrom(currentPictureReplacements)
    }
    val creatorReport = remember(optionA, optionB, clipSources, currentPictureEvidence) {
        CreatorDecisionLogic.compare(
            left = CreatorDecisionLogic.decisionSideOf(optionA, currentPictureEvidence),
            right = CreatorDecisionLogic.decisionSideOf(optionB, currentPictureEvidence),
            sources = clipSources
        )
    }
    val sensitiveTokens = remember(clipSources) {
        CreatorDecisionSummary.sensitiveTokensFrom(clipSources.values)
    }

    var selectedDecisionKey by remember { mutableStateOf<String?>(null) }
    var decisionExportText by remember { mutableStateOf<String?>(null) }
    var decisionExportCopied by remember { mutableStateOf(false) }
    var replayStatus by remember { mutableStateOf("") }
    var replayingDecisionKey by remember { mutableStateOf<String?>(null) }
    var savedJumpIsB by remember { mutableStateOf(false) }
    var savedJumpPosMs by remember { mutableStateOf<Long?>(null) }
    val replayPlayerRef = remember { mutableStateOf<MediaPlayer?>(null) }
    val selectedDecision = creatorReport.items.firstOrNull { it.traceKey == selectedDecisionKey }

    fun stopReplay(resetStatus: Boolean = true) {
        val p = replayPlayerRef.value
        replayPlayerRef.value = null
        replayingDecisionKey = null
        runCatching { p?.stop() }
        runCatching { p?.release() }
        if (resetStatus) replayStatus = ""
    }
    DisposableEffect(Unit) {
        onDispose { stopReplay(false) }
    }

    fun resetTransport() {
        transportPlaying = false
        transportSeq += 1
        playRequest = transportSeq to false
        seekSeq += 1
        seekRequestA = seekSeq to 0L
        seekRequestB = seekSeq to 0L
        scrubMs = null
        posA = 0L
        posB = 0L
    }

    fun issueSeek(targetMs: Long) {
        val aTotal = totalA.coerceAtLeast(0L)
        val bTotal = totalB.coerceAtLeast(0L)
        val target = targetMs.coerceIn(0L, masterTotal)
        val aMs: Long
        val bMs: Long
        if (masterIsB) {
            bMs = target.coerceIn(0L, bTotal)
            aMs = VersionCompareLogic.mapGlobalTime(target, bTotal, aTotal)
        } else {
            aMs = target.coerceIn(0L, aTotal)
            bMs = VersionCompareLogic.mapGlobalTime(target, aTotal, bTotal)
        }
        seekSeq += 1
        seekRequestA = seekSeq to aMs
        seekRequestB = seekSeq to bMs
        posA = aMs
        posB = bMs
    }

    val diff = remember(optionA, optionB) {
        VersionCompareLogic.diff(optionA.summary, optionB.summary, optionA.snapshots, optionB.snapshots)
    }

    fun selectSideA(id: Long) {
        if (id == sideAId) return
        if (id == sideBId) sideBId = sideAId
        sideAId = id
    }

    fun selectSideB(id: Long) {
        if (id == sideBId) return
        if (id == sideAId) sideAId = sideBId
        sideBId = id
    }

    fun seekGlobalFromSide(side: String, globalMs: Long) {
        val aTotal = totalA.coerceAtLeast(0L)
        val bTotal = totalB.coerceAtLeast(0L)
        val target = if (masterIsB) {
            if (side == "B") globalMs
            else if (aTotal > 0L && bTotal > 0L) VersionCompareLogic.mapGlobalTime(globalMs, aTotal, bTotal)
            else null
        } else {
            if (side == "A") globalMs
            else if (aTotal > 0L && bTotal > 0L) VersionCompareLogic.mapGlobalTime(globalMs, bTotal, aTotal)
            else null
        }
        if (target != null) issueSeek(target)
    }

    fun startReplay(item: CreatorDecisionLogic.DecisionItem) {
        stopReplay()
        val clip = item.replayClipId?.let { clipSources[it] }
        if (!item.replayable || clip == null || clip.filePath.isBlank() || !File(clip.filePath).exists()) {
            replayStatus = when {
                item.unrestorable -> "旧素材记录缺失，无法还原与回听；可查看差异或返回"
                item.mediaMissing -> "旧媒体缺失，无法回听；可查看差异或返回"
                else -> "没有可回听的源素材；可查看差异或返回"
            }
            return
        }
        val focus = item.focusSourceMs ?: item.sourceStartMs ?: 0L
        val dur = clip.durationMs.coerceAtLeast(0L)
        val start = (focus - 3_000L).coerceAtLeast(0L)
        val end = if (dur > 0L) (focus + 3_000L).coerceAtMost(dur) else focus + 3_000L
        if (end <= start) {
            replayStatus = "该差异没有可回听的源区间；可查看差异或返回"
            return
        }
        runCatching {
            val mp = MediaPlayer()
            mp.setDataSource(clip.filePath)
            mp.prepare()
            mp.seekTo(start.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            mp.start()
            replayPlayerRef.value = mp
            replayingDecisionKey = item.traceKey
            replayStatus = "正在回听源 ${CreatorDecisionLogic.fmtMs(start)}–${CreatorDecisionLogic.fmtMs(end)}（前后 3 秒）"
            mp.setOnCompletionListener {
                if (replayPlayerRef.value === mp) {
                    replayPlayerRef.value = null
                    replayingDecisionKey = null
                    replayStatus = "回听结束；点「返回」回到原位置"
                }
            }
            mp.setOnErrorListener { _, _, _ ->
                if (replayPlayerRef.value === mp) {
                    replayPlayerRef.value = null
                    replayingDecisionKey = null
                    replayStatus = "回听失败：旧媒体无法解码"
                }
                true
            }
            replayScope.launch {
                delay((end - start).coerceAtLeast(300L))
                if (replayPlayerRef.value === mp) {
                    stopReplay(false)
                    replayStatus = "回听结束；点「返回」回到原位置"
                }
            }
        }.onFailure {
            stopReplay(false)
            replayStatus = "回听失败：无法读取旧媒体"
        }
    }

    fun selectDecision(item: CreatorDecisionLogic.DecisionItem) {
        if (selectedDecisionKey == null) {
            savedJumpIsB = masterIsB
            savedJumpPosMs = masterPos
        }
        stopReplay()
        selectedDecisionKey = item.traceKey
        // 只在可回听（素材存在且文件存在）时按可播放片段累计的全局时间定位；缺失旧媒体不跳位置。
        if (item.replayable) {
            item.globalStartMs?.let { seekGlobalFromSide(item.primarySide, it) }
        }
        startReplay(item)
    }

    fun backFromDecision() {
        stopReplay()
        selectedDecisionKey = null
        replayStatus = ""
        val restore = savedJumpPosMs
        val restoreIsB = savedJumpIsB
        savedJumpPosMs = null
        if (restore != null) {
            val aTotal = totalA.coerceAtLeast(0L)
            val bTotal = totalB.coerceAtLeast(0L)
            val target = when {
                restoreIsB == masterIsB -> restore
                masterIsB -> VersionCompareLogic.mapGlobalTime(restore, aTotal, bTotal)
                else -> VersionCompareLogic.mapGlobalTime(restore, bTotal, aTotal)
            }
            issueSeek(target)
        }
    }

    fun clearDecisionState() {
        stopReplay()
        selectedDecisionKey = null
        replayStatus = ""
        savedJumpPosMs = null
        decisionExportText = null
        decisionExportCopied = false
    }

    fun copyDecisionExport() {
        val text = decisionExportText ?: return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("CueLens 版本差异脱敏摘要", text))
        decisionExportCopied = true
    }

    fun shareDecisionExport() {
        val text = decisionExportText ?: return
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "CueLens 版本差异脱敏摘要")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(intent, "分享版本差异脱敏摘要"))
        }
    }

    // 切换任一侧的对比版本后：暂停、回到起点并清空回听 / 导出 / 选中状态（两侧同步）
    LaunchedEffect(sideAId, sideBId) {
        clearDecisionState()
        resetTransport()
    }

    fun applyVersion(option: VersionCompareLogic.VersionCompareOption) {
        val entity = option.entity ?: return
        if (!canApplyVersion) return
        clearDecisionState()
        onSwitchVersion(entity)
        appliedName = option.name
        rollbackNote = null
        resetTransport()
    }

    val paneA: @Composable (Modifier) -> Unit = { mod ->
        CompareSidePane(
            sideLabel = "A",
            sideTint = CueColors.AccentBlue,
            option = optionA,
            options = options,
            activeVersionName = activeVersionName,
            onSelect = { id -> selectSideA(id) },
            isMuted = audioOwner != CompareAudioOwner.A,
            seekRequest = seekRequestA,
            playRequest = playRequest,
            motionOverlays = motionOverlays,
            sfxEvents = sfxEvents,
            manualRedactionsByClip = manualRedactionsByClip,
            blurPasserbyFaces = blurPasserbyFaces,
            aiDisclosureEnabled = aiDisclosureEnabled,
            subtitleStyle = subtitleStyle,
            voiceEnhanceDspEnabled = voiceEnhanceDspEnabled,
            canApply = canApplyVersion,
            onApply = { applyVersion(optionA) },
            onPosition = { pos, total ->
                posA = pos
                totalA = total
            },
            modifier = mod
        )
    }
    val paneB: @Composable (Modifier) -> Unit = { mod ->
        CompareSidePane(
            sideLabel = "B",
            sideTint = CueColors.AccentViolet,
            option = optionB,
            options = options,
            activeVersionName = activeVersionName,
            onSelect = { id -> selectSideB(id) },
            isMuted = audioOwner != CompareAudioOwner.B,
            seekRequest = seekRequestB,
            playRequest = playRequest,
            motionOverlays = motionOverlays,
            sfxEvents = sfxEvents,
            manualRedactionsByClip = manualRedactionsByClip,
            blurPasserbyFaces = blurPasserbyFaces,
            aiDisclosureEnabled = aiDisclosureEnabled,
            subtitleStyle = subtitleStyle,
            voiceEnhanceDspEnabled = voiceEnhanceDspEnabled,
            canApply = canApplyVersion,
            onApply = { applyVersion(optionB) },
            onPosition = { pos, total ->
                posB = pos
                totalB = total
            },
            modifier = mod
        )
    }

    val transport: @Composable () -> Unit = {
        CompareTransportBar(
            isPlaying = transportPlaying,
            onTogglePlay = {
                if (masterTotal > 0L || transportPlaying) {
                    val next = !transportPlaying
                    transportPlaying = next
                    transportSeq += 1
                    playRequest = transportSeq to next
                }
            },
            enabled = masterTotal > 0L,
            positionMs = masterPos,
            totalMs = masterTotal,
            masterLabel = if (masterIsB) "B" else "A",
            onScrub = { raw -> scrubMs = raw },
            onSeekFinished = {
                val target = scrubMs
                scrubMs = null
                if (target != null && masterTotal > 0L) issueSeek(target)
            },
            audioOwner = audioOwner,
            onSelectAudio = { owner -> audioOwner = owner }
        )
    }

    // P06：点击差异后的回听条（「返回」停止回听并回到原位置）
    val replayBar: @Composable () -> Unit = {
        val item = selectedDecision
        if (item != null) {
            CreatorReplayBar(
                item = item,
                playing = replayingDecisionKey == item.traceKey,
                statusText = replayStatus,
                onReplay = { startReplay(item) },
                onStopReplay = {
                    stopReplay()
                    replayStatus = "已停止回听；点「返回」回到原位置"
                },
                onBack = { backFromDecision() }
            )
        }
    }

    // P06：创作者决定清单（导出摘要只在用户点按「导出脱敏摘要」时生成）
    val creatorPanel: @Composable (Dp) -> Unit = { listMaxHeight ->
        CreatorDecisionPanel(
            report = creatorReport,
            selectedTraceKey = selectedDecisionKey,
            onSelect = { item -> selectDecision(item) },
            exportText = decisionExportText,
            exportCopied = decisionExportCopied,
            onExport = {
                decisionExportText = CreatorDecisionSummary.format(creatorReport, sensitiveTokens)
                decisionExportCopied = false
            },
            onDismissExport = {
                decisionExportText = null
                decisionExportCopied = false
            },
            onCopyExport = { copyDecisionExport() },
            onShareExport = { shareDecisionExport() },
            listMaxHeight = listMaxHeight
        )
    }

    val rollbackBanner: @Composable () -> Unit = {
        if (canRollbackVersionSwitch || rollbackNote != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusMd))
                    .background(CueStatus.INFO.container)
                    .border(1.dp, CueStatus.INFO.border, RoundedCornerShape(CueDimens.radiusMd))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Restore,
                    contentDescription = null,
                    tint = CueStatus.INFO.accent,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = when {
                        rollbackNote != null -> rollbackNote.orEmpty()
                        appliedName != null -> "已应用版本「$appliedName」，当前时间线已更新；可一键回滚到切换前状态"
                        else -> "已发生版本切换：可一键回滚到最近一次切换前的时间线状态"
                    },
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = CueStatus.INFO.content,
                    modifier = Modifier.weight(1f)
                )
                if (canRollbackVersionSwitch) {
                    StudioPill(
                        onClick = {
                            clearDecisionState()
                            onRollbackVersionSwitch()
                            appliedName = null
                            rollbackNote = "已回滚到切换版本前的时间线状态"
                            resetTransport()
                        },
                        containerColor = CueColors.CardSurface,
                        borderColor = CueStatus.INFO.border,
                        horizontalPadding = 10.dp,
                        verticalPadding = 4.dp,
                        minTouchTarget = true
                    ) {
                        Text("回滚", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CueStatus.INFO.content)
                    }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = CueColors.BgCanvas) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = if (isTablet) 20.dp else 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 标题栏：标题、项目与当前应用版本、首次导出时间、关闭
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "版本 A/B 对比",
                                fontSize = CueTypography.dialogTitleSize,
                                fontWeight = FontWeight.Bold,
                                color = CueColors.InkPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "同一时刻仅一侧有声",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.AccentBlue
                            )
                        }
                        Text(
                            text = "$projectTitle · 当前应用版本：$activeVersionName · " + exportTimeLabel(projectFirstExportedAtMs),
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(CueDimens.touchTarget)
                            .clip(CircleShape)
                            .clickable { onDismiss() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "关闭版本对比",
                            tint = CueColors.InkPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                rollbackBanner()

                // 任务卡 08：入口放在版本对照 —— 切换 / 应用版本后可直接检查「剪完是否改变本意」。
                CompareMeaningEntryCard(
                    report = meaningReport,
                    onOpenMeaningCheck = onOpenMeaningCheck
                )

                // R17：从版本对比页进入「创作过程与成果展示」（只读汇总；与创作者决定面板并存）
                if (journeyInput != null) {
                    CreatorJourneyEntryCard(
                        onOpen = { showJourney = true },
                        hint = "沿一条真实原句回看创作意图、拍摄、选材、补拍、保留原声、用户决策与最终结果；只读汇总，不替代 A/B 对比。"
                    )
                }

                if (isTablet) {
                    // 平板：左右并排
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        ) { paneA(Modifier.fillMaxWidth()) }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        ) { paneB(Modifier.fillMaxWidth()) }
                    }
                    transport()
                    replayBar()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 250.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        creatorPanel(110.dp)
                        VersionDiffPanel(diff = diff, maxHeight = 150.dp)
                    }
                } else {
                    // 手机：统一控制条置顶 + 上下并排（A 在上、B 在下），整体可滚动
                    transport()
                    replayBar()
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        paneA(Modifier.fillMaxWidth())
                        paneB(Modifier.fillMaxWidth())
                        creatorPanel(220.dp)
                        VersionDiffPanel(diff = diff, maxHeight = 190.dp)
                    }
                }
            }
        }
    }

    // R17：创作过程与成果展示（只读；附带当前 A/B 两版的创作者决定记录；定位按当前工程时间线跳到成片位置）
    val journeyForDialog = remember(journeyInput, creatorReport) {
        journeyInput?.copy(decisionReport = creatorReport)
    }
    if (showJourney && journeyForDialog != null) {
        CreatorJourneyDialog(
            input = journeyForDialog,
            onLocate = { locator ->
                stopReplay()
                val side = when {
                    optionA.isCurrent -> "A"
                    optionB.isCurrent -> "B"
                    else -> if (masterIsB) "B" else "A"
                }
                seekGlobalFromSide(side, locator.globalStartMs ?: 0L)
                transportPlaying = false
                showJourney = false
                true
            },
            onDismiss = { showJourney = false }
        )
    }
}

@Composable
private fun CompareMeaningEntryCard(
    report: MeaningCheckReport,
    onOpenMeaningCheck: () -> Unit
) {
    val summary = when {
        report.evaluatedUtteranceCount == 0 -> "暂无可核对的口述 / 字幕原句"
        report.highRiskCount > 0 -> "发现 ${report.highRiskCount} 处高风险、${report.mediumRiskCount} 处中风险疑似改意"
        report.mediumRiskCount > 0 -> "发现 ${report.mediumRiskCount} 处中风险疑似改意"
        report.hasAnyFinding -> "${report.lowRiskCount + report.infoCount} 条低风险 / 仅提示待核对"
        else -> "未发现否定 / 转折 / 范围 / 数值单位方面的疑似改意"
    }
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        contentPadding = 10.dp,
        containerColor = if (report.hasRisk) CueStatus.WARNING.container else CueColors.SurfaceSubtle,
        borderColor = if (report.hasRisk) CueStatus.WARNING.border else CueColors.BorderHairline
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.FactCheck,
                contentDescription = null,
                tint = if (report.hasRisk) CueStatus.WARNING.accent else CueColors.AccentBlue,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "剪完后检查是否改变了本意 · 原意检查",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$summary（只做规则提示，不判断真伪、不自动改写成片）",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            StudioPill(
                onClick = onOpenMeaningCheck,
                containerColor = if (report.hasRisk) CueColors.CardSurface else CueColors.AccentBlueSoft,
                borderColor = if (report.hasRisk) CueStatus.WARNING.border else CueColors.AccentBlue.copy(alpha = 0.35f),
                horizontalPadding = 10.dp,
                verticalPadding = 5.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = "原意检查",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (report.hasRisk) CueColors.InkPrimary else CueColors.AccentBlue,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun CompareSidePane(
    sideLabel: String,
    sideTint: Color,
    option: VersionCompareLogic.VersionCompareOption,
    options: List<VersionCompareLogic.VersionCompareOption>,
    activeVersionName: String,
    onSelect: (Long) -> Unit,
    isMuted: Boolean,
    seekRequest: Pair<Int, Long>?,
    playRequest: Pair<Int, Boolean>?,
    motionOverlays: List<MotionOverlayEntity>,
    sfxEvents: List<SfxEventEntity>,
    manualRedactionsByClip: Map<Long, List<ManualRedactionRegion>>,
    blurPasserbyFaces: Boolean,
    aiDisclosureEnabled: Boolean,
    subtitleStyle: SubtitleStylePreset,
    voiceEnhanceDspEnabled: Boolean,
    canApply: Boolean,
    onApply: () -> Unit,
    onPosition: (posMs: Long, totalMs: Long) -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(modifier = modifier, cornerRadius = 16.dp, contentPadding = 10.dp) {
        // 版本名 + 角色标签
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(22.dp).clip(CircleShape).background(sideTint),
                contentAlignment = Alignment.Center
            ) {
                Text(sideLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CueColors.OnInkPrimary)
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = option.name,
                fontSize = CueTypography.cardTitleSize,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (option.isCurrent) {
                CompareTag(text = "实时编辑中", color = CueColors.AccentBlue)
            } else if (option.name == activeVersionName) {
                CompareTag(text = "当前应用", color = CueColors.AccentEmeraldInk)
            }
            if (isMuted) {
                Spacer(Modifier.width(4.dp))
                CompareTag(text = "静音", color = CueColors.InkSecondary)
            } else {
                Spacer(Modifier.width(4.dp))
                CompareTag(text = "有声", color = CueColors.AccentBlue)
            }
        }
        Spacer(Modifier.height(2.dp))
        val timeText = if (option.isCurrent) {
            "最近修改 ${formatCompareTime(option.createdAtMs)}"
        } else {
            "快照保存 ${formatCompareTime(option.createdAtMs)}"
        }
        Text(
            text = timeText,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        Spacer(Modifier.height(2.dp))

        // 版本选择器（A/B 两侧可各自切换；与另一侧重复时自动对调）
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEach { opt ->
                val selected = opt.versionId == option.versionId
                val label = if (opt.isCurrent) VersionCompareLogic.CURRENT_VERSION_NAME else opt.name
                StudioPill(
                    onClick = { onSelect(opt.versionId) },
                    containerColor = if (selected) CueColors.InkPrimary else CueColors.SurfaceMuted,
                    horizontalPadding = 9.dp,
                    verticalPadding = 5.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = label,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) CueColors.OnInkPrimary else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        // 复用现有成片监视器：静音侧仍同步画面播放，但关闭画面点击与点人脸豁免，避免绕过统一控制条
        val previewClip = option.previewClips.firstOrNull { it.includeInEdit && File(it.filePath).exists() }
            ?: option.previewClips.firstOrNull()
        VideoClipPreviewPlayer(
            clip = previewClip,
            modifier = Modifier.fillMaxWidth(),
            playlistClips = option.previewClips,
            motionOverlays = motionOverlays,
            subtitleCues = option.subtitleCues,
            sfxEvents = sfxEvents,
            bgmTrack = option.bgmTrack,
            customBgmPath = option.customBgmPath,
            colorLut = option.colorLut,
            aspectRatio = option.aspectRatio,
            blurPasserbyFaces = blurPasserbyFaces,
            aiDisclosureEnabled = aiDisclosureEnabled,
            showSequenceToggle = true,
            defaultFullSequence = true,
            subtitleStyle = subtitleStyle,
            voiceEnhanceDspEnabled = voiceEnhanceDspEnabled,
            muted = isMuted,
            holdOriginalEnabled = false,
            videoSurfaceTapTogglesPlayback = false,
            externalSeekRequest = seekRequest,
            externalPlayStateRequest = playRequest,
            onGlobalPositionChanged = { globalMs, totalMs, _, _, _ -> onPosition(globalMs, totalMs) },
            onToggleFaceExempt = null,
            manualRedactionsByClip = manualRedactionsByClip
        )
        Spacer(Modifier.height(6.dp))

        // 该版本的关键属性（与差异摘要同口径）
        val s = option.summary
        Text(
            text = buildString {
                append("入选 ${s.includedClipCount}/${s.totalClipCount} 段")
                append(" · ${VersionCompareLogic.formatDurationMs(s.totalDurationMs)}")
                append(" · BGM ${s.bgmLabel}")
                append(" · LUT ${s.colorLut.displayName}")
                append(" · ${s.aspectRatio.displayName}")
                append(" · 字幕 ${s.subtitleCount} 条")
                if (s.subtitleCount > 0 && !s.subtitleCountIsCueBased) append("（草稿）")
                s.audiencePreset?.let { append(" · 预设 ${it.displayName}") }
            },
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = CueColors.InkSecondary
        )
        Spacer(Modifier.height(6.dp))

        val entity = option.entity
        if (entity != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StudioPill(
                    onClick = onApply,
                    enabled = canApply,
                    containerColor = CueColors.InkPrimary,
                    horizontalPadding = 12.dp,
                    verticalPadding = 6.dp,
                    minTouchTarget = true
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.SwapHoriz,
                            contentDescription = null,
                            tint = CueColors.OnInkPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (option.name == activeVersionName) "重置到此版本快照" else "一键切到此版本",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.OnInkPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        } else {
            Text(
                text = "当前编辑中：实时读取工程状态，仅作对比基准，不会写库",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}

@Composable
private fun CompareTag(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(CueColors.SurfaceMuted)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(text = text, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
private fun CompareTransportBar(
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    enabled: Boolean,
    positionMs: Long,
    totalMs: Long,
    masterLabel: String,
    onScrub: (Long) -> Unit,
    onSeekFinished: () -> Unit,
    audioOwner: CompareAudioOwner,
    onSelectAudio: (CompareAudioOwner) -> Unit
) {
    StudioCard(cornerRadius = 16.dp, contentPadding = 8.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(CueDimens.touchTarget)
                    .clip(CircleShape)
                    .clickable(enabled = enabled || isPlaying, onClick = onTogglePlay),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (enabled || isPlaying) CueColors.InkPrimary else CueColors.SurfaceMuted),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = if (isPlaying) "暂停两端预览" else "同步播放两端预览",
                        tint = if (enabled || isPlaying) CueColors.OnInkPrimary else CueColors.InkMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Slider(
                value = positionMs.coerceIn(0L, totalMs.coerceAtLeast(1L)).toFloat(),
                onValueChange = { raw -> if (enabled) onScrub(raw.toLong()) },
                onValueChangeFinished = { onSeekFinished() },
                enabled = enabled,
                valueRange = 0f..totalMs.coerceAtLeast(1L).toFloat(),
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = CueColors.InkPrimary,
                    activeTrackColor = CueColors.InkPrimary,
                    inactiveTrackColor = CueColors.SurfaceMuted
                )
            )
            Text(
                text = String.format(Locale.US, "%.1fs / %.1fs", positionMs / 1000f, totalMs / 1000f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                maxLines = 1
            )
        }
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (audioOwner == CompareAudioOwner.MUTE) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "声音输出：",
                fontSize = 10.sp,
                color = CueColors.InkSecondary,
                maxLines = 1,
                softWrap = false
            )
            CompareAudioOwner.entries.forEach { owner ->
                val selected = owner == audioOwner
                StudioPill(
                    onClick = { onSelectAudio(owner) },
                    containerColor = if (selected) CueColors.AccentBlueSoft else CueColors.SurfaceMuted,
                    borderColor = if (selected) CueColors.AccentBlue.copy(alpha = 0.45f) else null,
                    horizontalPadding = 10.dp,
                    verticalPadding = 5.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = owner.shortLabel,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) CueColors.AccentBlue else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        Text(
            text = "同一时刻仅一侧有声；拖动进度条按总时长比例同步两侧，当前进度以 $masterLabel 侧时间轴为准",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary,
            modifier = Modifier.padding(start = 2.dp, top = 2.dp)
        )
    }
}

@Composable
private fun VersionDiffPanel(
    diff: VersionCompareLogic.VersionDiff,
    maxHeight: Dp,
    modifier: Modifier = Modifier
) {
    StudioCard(modifier = modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.Compare,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = "差异摘要（A → B）",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = if (diff.hasDifferences) "${diff.changedRowCount} 项不同" else "无差异",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (diff.hasDifferences) CueColors.AccentBlue else CueColors.InkSecondary
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = diff.summaryLine,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = CueColors.InkSecondary
        )
        Spacer(Modifier.height(4.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            diff.rows.forEach { row -> VersionDiffRowView(row) }
            Spacer(Modifier.height(2.dp))
            Text(
                text = "说明：A/B 预览复用版本快照重建（排序 / 入选 / 裁剪 / 变速 / 转场 / 音量 / 字幕草稿 / 配音 + BGM / LUT / 画幅）；" +
                    "片段调色参数、逐句时间轴字幕、动效 / 音效 / 脱敏沿用当前工程设置，不随快照回放；快照侧不沿用当前自定义配乐。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}

@Composable
private fun VersionDiffRowView(row: VersionCompareLogic.VersionDiffRow) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CueDimens.radiusSm))
            .background(if (row.changed) CueColors.AccentBlueSoft else Color.Transparent)
            .padding(horizontal = 6.dp, vertical = 3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = row.label,
                fontSize = 11.sp,
                fontWeight = if (row.changed) FontWeight.Bold else FontWeight.Medium,
                color = if (row.changed) CueColors.InkPrimary else CueColors.InkSecondary,
                maxLines = 1,
                modifier = Modifier.width(76.dp)
            )
            Text(
                text = row.leftText,
                fontSize = 10.sp,
                color = CueColors.InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "→",
                fontSize = 10.sp,
                color = CueColors.InkMuted,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Text(
                text = row.rightText,
                fontSize = 10.sp,
                fontWeight = if (row.changed) FontWeight.Bold else FontWeight.Normal,
                color = if (row.changed) CueColors.InkPrimary else CueColors.InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        if (row.changed && row.note.isNotBlank()) {
            Text(
                text = row.note,
                fontSize = 10.sp,
                color = CueColors.AccentBlue,
                modifier = Modifier.padding(start = 76.dp)
            )
        }
    }
}

private fun formatCompareTime(ms: Long): String {
    if (ms <= 0L) return "—"
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}

private fun exportTimeLabel(firstExportedAtMs: Long): String =
    if (firstExportedAtMs > 0L) "首次导出 ${formatCompareTime(firstExportedAtMs)}" else "尚未导出成片"
