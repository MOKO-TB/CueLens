package com.cuelens.app.cloud

import android.content.Context
import android.graphics.Matrix
import android.media.MediaCodecInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMuxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.cuelens.app.audio.AudioGainProcessor
import com.cuelens.app.audio.AudioMixPreRenderer
import com.cuelens.app.audio.VoiceEnhanceAudioProcessor
import com.cuelens.app.audio.VoiceEnhancePolicy
import com.cuelens.app.branding.ExportBrandingBuilder
import com.cuelens.app.branding.ExportBrandingConfig
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.EdgeFacePrivacyEngine
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.export.ExportOutputFiles
import com.cuelens.app.export.ExportRecoveryLogic
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.FaceRegion
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.reframe.ReframeMode
import com.cuelens.app.reframe.SmartReframeEngine
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.PictureReplacementSemantics
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement
import com.google.common.collect.ImmutableList
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 任务卡 07 · 「只换画面，保留原声」导出器（Media3 Transformer 1.4.1）。
 *
 * 技术路线（独立音轨 + 视频序列分段替换，共用 [PictureReplacementEngine.resolveAll] 映射）：
 * - 视频序列：按时间线顺序逐段构造。被换画面的主片拆成「主片前段 → 补充画面（补充片自带脱敏 + 主片字幕 /
 *   动效 / 角标 / 进度条）→ 主片后段」；其余片段与既有导出同一套视觉处理。视频序列所有条目都 removeAudio；
 * - 独立音轨序列：整条时间线每个片段原声按顺序一条音频序列（removeVideo + 增益处理器 + 变速 + 降噪），
 *   因此主片原声在替换时段**完全不中断**；补充画面 removeAudio，默认静音，不会出现双声；
 * - 辅轨序列：BGM / 环境声 / 音效 / 旁白预混 WAV（与既有导出同一预渲染器）；
 * - 主片字幕通过主片字幕 cue 重绘在补充画面之上（按主片当前速度把成片局部时间换算回主片源时间）；
 * - 补充画面只应用补充片自己的脱敏框，绝不套用主片遮罩。
 */
object PictureReplacementExporter {

    private val ioExecutor = Executors.newSingleThreadExecutor()

    @OptIn(UnstableApi::class)
    fun exportClips(
        context: Context,
        clips: List<ClipEntity>,
        pictureReplacements: List<ResolvedPictureReplacement>,
        bgmTrack: BgmTrack = BgmTrack.NONE,
        customBgmPath: String = "",
        ambiencePath: String = "",
        ambienceGain: Float = 0.12f,
        reframeMode: ReframeMode = ReframeMode.CENTER,
        brandingConfig: ExportBrandingConfig = ExportBrandingConfig(),
        colorLut: ColorLutPreset = ColorLutPreset.ORIGINAL,
        aspectRatio: ExportAspectRatio = ExportAspectRatio.ORIGINAL,
        blurPasserbyFaces: Boolean = false,
        motionOverlays: List<MotionOverlayEntity> = emptyList(),
        sfxEvents: List<SfxEventEntity> = emptyList(),
        subtitleCues: List<SubtitleCueEntity> = emptyList(),
        subtitleStyle: SubtitleStylePreset = SubtitleStylePreset.CLASSIC_DARK,
        aiDisclosureEnabled: Boolean = true,
        burnSubtitlesAndBadge: Boolean = true,
        projectTitle: String = "CueLens",
        voiceEnhanceDspEnabled: Boolean = false,
        sensitiveRedactionEnabled: Boolean = true,
        outputAspectTag: String = "",
        mp4MetadataEntries: List<Pair<String, String>> = emptyList(),
        onTelemetry: ((rawVideoBytes: Long, edgeLatencyMs: Long, passerbyBlurredCount: Int) -> Unit)? = null,
        onProgress: (Int) -> Unit,
        onSuccess: (localPath: String, galleryUri: String?, savedToGallery: Boolean, galleryError: String?) -> Unit,
        onError: (String) -> Unit
    ) {
        if (clips.isEmpty()) {
            onError("合成失败：当前时间线没有可导出的本地视频文件，请至少保留一段素材（工程与上次成功成片已保留）")
            return
        }
        // 没有换画面关联时退回既有导出链路（保持零回归；缺失素材 / 临时输出 / 校验由 LocalTimelineExporter 负责）。
        if (pictureReplacements.isEmpty()) {
            LocalTimelineExporter.exportClips(
                context = context,
                clips = clips,
                bgmTrack = bgmTrack,
                customBgmPath = customBgmPath,
                ambiencePath = ambiencePath,
                ambienceGain = ambienceGain,
                reframeMode = reframeMode,
                brandingConfig = brandingConfig,
                colorLut = colorLut,
                aspectRatio = aspectRatio,
                blurPasserbyFaces = blurPasserbyFaces,
                motionOverlays = motionOverlays,
                sfxEvents = sfxEvents,
                subtitleCues = subtitleCues,
                subtitleStyle = subtitleStyle,
                aiDisclosureEnabled = aiDisclosureEnabled,
                burnSubtitlesAndBadge = burnSubtitlesAndBadge,
                projectTitle = projectTitle,
                voiceEnhanceDspEnabled = voiceEnhanceDspEnabled,
                sensitiveRedactionEnabled = sensitiveRedactionEnabled,
                outputAspectTag = outputAspectTag,
                mp4MetadataEntries = mp4MetadataEntries,
                onTelemetry = onTelemetry,
                onProgress = onProgress,
                onSuccess = onSuccess,
                onError = onError
            )
            return
        }

        // S01：任何入剪片段源文件失效都必须阻止导出并给出原因，不能静默过滤后删镜头。
        val missingClip = clips.firstOrNull { clip ->
            val f = File(clip.filePath)
            !f.exists() || !f.isFile || f.length() <= 0L
        }
        if (missingClip != null) {
            val name = File(missingClip.filePath).name.ifBlank { "未知文件" }
            onError(
                "合成失败：源素材文件缺失或为空（片段 #${missingClip.id} · $name）；未开始合成，" +
                    "工程与上次成功成片已保留，本次未生成新成片。"
            )
            return
        }
        val validClips = clips

        // 注意：clips 参数只含时间线上「已入剪」的片段，而补充画面通常来自素材库（未入剪）；
        // 因此主片须在已入剪片段中，补充片直接取解析结果里的 supplementClip（自带文件路径）即可。
        // S01：任何传入的换画面关联失效 / 待补脱敏 / 补充片缺失都必须报错，不能静默过滤后取消替换。
        val badReplacement = pictureReplacements.firstOrNull { r ->
            val supp = r.supplementClip
            val suppFile = supp?.filePath?.let { File(it) }
            !(r.status == ReplacementStatus.VALID && r.redactionVerified &&
                r.mainClip != null && supp != null &&
                validClips.any { it.id == r.mainClip.id } &&
                suppFile != null && suppFile.exists() && suppFile.isFile && suppFile.length() > 0L)
        }
        if (badReplacement != null) {
            val why = badReplacement.issues.firstOrNull()?.message
                ?: when {
                    badReplacement.mainClip == null || validClips.none { it.id == badReplacement.mainClip?.id } ->
                        "主片不在当前入剪时间线中"
                    badReplacement.supplementClip == null -> "补充画面素材不存在"
                    !badReplacement.redactionVerified -> "补充画面尚未完成脱敏确认"
                    else -> "换画面映射已失效"
                }
            val suppName = badReplacement.supplementClip?.filePath?.let { File(it).name }.orEmpty()
            val detail = if (suppName.isNotBlank() && !why.contains(suppName)) "$why（补充片：$suppName）" else why
            onError(
                "合成失败：换画面关联不可用（$detail）；未取消替换、未生成新成片，工程与上次成功成片已保留。"
            )
            return
        }
        val activeReplacements = pictureReplacements

        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "CueLens")
        if (!outDir.exists()) outDir.mkdirs()

        val appContext = context.applicationContext
        val mainHandler = Handler(Looper.getMainLooper())

        ioExecutor.execute {
            val auxWavFile = runCatching {
                AudioMixPreRenderer.renderAuxMixWav(
                    context = appContext,
                    clips = validClips,
                    bgmTrack = bgmTrack,
                    sfxEvents = sfxEvents,
                    customBgmPath = customBgmPath,
                    ambiencePath = ambiencePath,
                    ambienceGain = ambienceGain,
                    voiceEnhanceDspEnabled = voiceEnhanceDspEnabled
                )
            }.getOrNull()

            // P01：探测每段源媒体实际时长；有效窗口 = 数据库名义窗口 ∩ 真实媒体终点。
            // 独立音频序列的静音补位、视频裁剪与叠层全局起点都从同一时间线导出，避免音频尾部比画面长。
            val actualDurationByClipId = validClips.mapNotNull { clip ->
                ExportOutputFiles.probeMediaDurationMs(File(clip.filePath))?.let { clip.id to it }
            }.toMap()

            // 脱敏保证预检：路人人脸脱敏开启时，补充画面必须能解出至少一帧，否则无法保证检测有效 → 拦截导出。
            if (blurPasserbyFaces) {
                val badSupp = activeReplacements.firstOrNull { r ->
                    !canDecodeAnyFrame(r.supplementClip!!.filePath)
                }
                if (badSupp != null) {
                    auxWavFile?.delete()
                    mainHandler.post {
                        onError("无法保证补充画面脱敏：补充素材无法解码出有效画面帧（${File(badSupp.supplementClip!!.filePath).name}）；已保留工程与已有成片，请修复素材或移除该换画面后重试。")
                    }
                    return@execute
                }
            }

            // 主片 / 其余片段的自动路人脱敏（时间戳相对各自有效窗口起点）
            val passerbyByClip = mutableMapOf<Long, List<FaceRegion>>()
            var totalFaceDetectMs = 0L
            var totalPasserbyCount = 0
            if (blurPasserbyFaces) {
                validClips.forEach { clip ->
                    val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
                    val exemptCenters = EdgeFacePrivacyEngine.parseExemptCenters(clip.exemptFaceCentersJson)
                    val (faces, elapsedMs) = try {
                        EdgeFacePrivacyEngine.detectFacesInVideo(
                            filePath = clip.filePath,
                            trimStartMs = clip.trimStartMs,
                            trimEndMs = endMs,
                            exemptCenters = exemptCenters
                        )
                    } catch (e: Throwable) {
                        null to 0L
                    }
                    totalFaceDetectMs += elapsedMs
                    val passerby = faces.orEmpty().filter { it.isPasserby }
                    if (passerby.isNotEmpty()) {
                        passerbyByClip[clip.id] = passerby
                        totalPasserbyCount += passerby.size
                    }
                }
            }
            // 补充画面自己的路人检测（只用于补充片正在显示的源区间；时间戳相对 effectiveSourceStart）
            val passerbyByReplacement = mutableMapOf<String, List<FaceRegion>>()
            if (blurPasserbyFaces) {
                activeReplacements.forEach { r ->
                    val supp = r.supplementClip ?: return@forEach
                    val startMs = r.effectiveSourceStartMs
                    val endMs = r.effectiveSourceEndMs.coerceAtLeast(startMs + 200L)
                    val exemptCenters = EdgeFacePrivacyEngine.parseExemptCenters(supp.exemptFaceCentersJson)
                    val (faces, elapsedMs) = try {
                        EdgeFacePrivacyEngine.detectFacesInVideo(supp.filePath, startMs, endMs, exemptCenters)
                    } catch (e: Throwable) {
                        null to 0L
                    }
                    totalFaceDetectMs += elapsedMs
                    val passerby = faces.orEmpty().filter { it.isPasserby }
                    if (passerby.isNotEmpty()) {
                        passerbyByReplacement[r.association.associationId] = passerby
                        totalPasserbyCount += passerby.size
                    }
                }
            }
            val rawVideoBytes = validClips.sumOf { File(it.filePath).length() }
            onTelemetry?.invoke(rawVideoBytes, totalFaceDetectMs, totalPasserbyCount)

            val autoSubjectCenterX = mutableMapOf<Long, Float>()
            if (aspectRatio != ExportAspectRatio.ORIGINAL && reframeMode == ReframeMode.AUTO_SUBJECT) {
                validClips.forEach { clip ->
                    val pts = EdgeFacePrivacyEngine.parseExemptCenters(clip.exemptFaceCentersJson)
                    val cx = if (pts.isNotEmpty()) {
                        pts.map { it.first }.average().toFloat().coerceIn(0f, 1f)
                    } else {
                        estimateClipSubjectCenterX(clip)
                    }
                    autoSubjectCenterX[clip.id] = cx
                }
            }

            // S01 统一输入规格：整条合成只确定一次输出画布；所有与目标显示尺寸不同的片段（含非替换的
            // 补充 / 演示片段）都在效果链末端适配到同一画布，避免多分辨率 + 异帧率切换时解码器 surface 失效。
            val clipDisplaySizes = validClips.associate { clip -> clip.id to resolveDisplaySize(clip.filePath) }
            val explicitAspect = aspectRatio != ExportAspectRatio.ORIGINAL && aspectRatio.width > 0 && aspectRatio.height > 0
            val targetSize = if (explicitAspect) {
                aspectRatio.width to aspectRatio.height
            } else {
                validClips.firstNotNullOfOrNull { clip -> clipDisplaySizes[clip.id] }
            }
            val targetWidth = targetSize?.first ?: 0
            val targetHeight = targetSize?.second ?: 0
            val targetLayout = if (explicitAspect) {
                Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
            } else {
                Presentation.LAYOUT_SCALE_TO_FIT
            }

            // S01 根因修复：换画面导出使用独立音频序列；无音轨片段（如仅视频的演示素材）若不加补位，
            // 音频序列会比视频序列短，Media3 在视频仍需继续解码时提前结束导出，logcat 表现为
            // `Export error after export ended` / 解码器释放后的 `obsolete surface`。为无音轨片段生成等长静音。
            val audioPresenceByClip = validClips.associate { clip -> clip.id to ExportOutputFiles.hasUsableAudioTrack(File(clip.filePath)) }
            // P01：无音轨片段的静音补位时长必须等于其视频输出时长（实际媒体时长 ∩ 名义窗口，再按速度换算），
            // 不能按数据库名义时长；否则旧 S06 A 组的演示片段会补出比画面更长的静音尾（4178/4187 vs 4128/4136）。
            val clipSlots = ExportTimeline.timeline(validClips, actualDurationByClipId)
            val slotByClipId = clipSlots.associateBy { it.clip.id }
            val silentPlan = ExportTimeline.silentPaddingPlan(validClips, actualDurationByClipId) { clip ->
                audioPresenceByClip[clip.id] == true
            }
            val maxSilentClipMs = silentPlan.maxSilentClipMs
            var silentWavFile: File? = null
            if (maxSilentClipMs > 0L) {
                silentWavFile = runCatching { ExportOutputFiles.createSilentWavFile(outDir, maxSilentClipMs) }.getOrNull()
                if (silentWavFile == null) {
                    auxWavFile?.delete()
                    mainHandler.post {
                        onError(
                            ExportRecoveryLogic.formatCompositionFailure(
                                "无法为无音轨片段生成静音补位音轨（工程与上次成功成片已保留，本次未生成新成片）"
                            )
                        )
                    }
                    return@execute
                }
            }

            // S01 统一输入规格（兼容重编码，仅限被换画面的补充片）：
            // Media3 对带 B 帧的补充片在非关键帧/非末尾处裁剪会丢失末尾重排帧（1.5s 片段只输出 43/45 帧，
            // 后续主片顺延导致帧空洞/长帧，S02 报 FRAME_GAP）。先用 Transformer 将补充片整段转成
            // 无 B 帧（Constrained Baseline）临时文件，再在主合成里按目标区间裁剪，换画面边界即可落在准确帧上。
            // 只重编码补充片（不含原声；主片与其它镜头不重编码），临时文件与本次唯一输出同前缀、结束后清理。
            val normalizedSupplements = normalizeReplacementSupplements(appContext, activeReplacements, outDir)
            val normalizedSupplementFiles = normalizedSupplements.first.values.map { File(it) }
            if (normalizedSupplements.second != null) {
                auxWavFile?.delete()
                ExportOutputFiles.deleteOwnedTemp(silentWavFile)
                mainHandler.post {
                    onError(
                        ExportRecoveryLogic.formatCompositionFailure(
                            "${normalizedSupplements.second}（工程与上次成功成片已保留，本次未生成新成片）"
                        )
                    )
                }
                return@execute
            }

            mainHandler.post {
                try {
                    val motionsByClip = motionOverlays.groupBy { it.clipId }
                    val cuesByClip = subtitleCues.groupBy { it.clipId }
                    val totalTimelineMs = ExportTimeline.totalPlayDurationMs(clipSlots).coerceAtLeast(500L)
                    val brandingSummary = ExportBrandingBuilder.buildSummary(
                        projectTitle = projectTitle,
                        verifiedLocation = "",
                        dateLabel = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()),
                        includedClipCount = validClips.size,
                        totalDurationMs = totalTimelineMs
                    )

                    val videoItems = mutableListOf<EditedMediaItem>()
                    val audioItems = mutableListOf<EditedMediaItem>()
                    val replacementByMainClip = activeReplacements.groupBy { it.mainClip!!.id }

                    validClips.forEachIndexed { clipIdx, clip ->
                        val clipSlot = slotByClipId[clip.id]
                            ?: ExportTimeline.timeline(listOf(clip), actualDurationByClipId).first()
                        val safeStart = clipSlot.source.startMs
                        val safeEnd = clipSlot.source.endMs
                        val clipSourceDurMs = clipSlot.source.spanMs.coerceAtLeast(500L)
                        val clipSpeed = clipSlot.speed
                        val clipOutDurMs = clipSlot.playDurationMs
                        val clipGlobalStartMs = clipSlot.globalStartMs
                        val actualSourceDurationMs = actualDurationByClipId[clip.id]

                        // 1) 独立音轨序列：整段片段原声（增益与预览播放器一致；静音片段以 0 增益保持时间线对齐）；
                        //    源文件无音轨时用本次生成的等长静音补位，保证音频序列与视频序列等长、不删镜头也不提前结束。
                        audioItems += if (audioPresenceByClip[clip.id] == true) {
                            buildAudioItemForClip(
                                clip = clip,
                                sourceStartMs = safeStart,
                                sourceEndMs = safeEnd,
                                voiceEnhanceDspEnabled = voiceEnhanceDspEnabled,
                                actualSourceDurationMs = actualSourceDurationMs
                            )
                        } else {
                            buildSilentAudioItem(silentWavFile, clipOutDurMs)
                        }

                        val clipReplacements = replacementByMainClip[clip.id].orEmpty()
                            .filter { it.status == ReplacementStatus.VALID }
                            .sortedBy { it.targetOutputStartMs }

                        if (clipReplacements.isEmpty()) {
                            // 普通片段：与既有导出一致的视觉链路（音频由独立音轨序列承载）
                            videoItems += buildSingleClipVideoItem(
                                clip = clip,
                                sourceStartMs = safeStart,
                                sourceEndMs = safeEnd,
                                clipGlobalStartMs = clipGlobalStartMs,
                                isFirstClip = clipIdx == 0,
                                isLastClip = clipIdx == validClips.lastIndex,
                                cues = cuesByClip[clip.id].orEmpty(),
                                motions = motionsByClip[clip.id].orEmpty(),
                                passerby = passerbyByClip[clip.id].orEmpty(),
                                totalTimelineMs = totalTimelineMs,
                                brandingSummary = brandingSummary,
                                autoSubjectCenterX = autoSubjectCenterX[clip.id],
                                aspectRatio = aspectRatio,
                                reframeMode = reframeMode,
                                colorLut = colorLut,
                                blurPasserbyFaces = blurPasserbyFaces,
                                subtitleStyle = subtitleStyle,
                                aiDisclosureEnabled = aiDisclosureEnabled,
                                burnSubtitlesAndBadge = burnSubtitlesAndBadge,
                                brandingConfig = brandingConfig,
                                sensitiveRedactionEnabled = sensitiveRedactionEnabled,
                                targetWidth = targetWidth,
                                targetHeight = targetHeight,
                                targetLayout = targetLayout,
                                clipDisplaySize = clipDisplaySizes[clip.id],
                                actualSourceDurationMs = actualSourceDurationMs
                            )
                        } else {
                            // 被换画面的主片：拆成「主片前段 → 补充画面 → 主片后段 …」
                            val clipCues = cuesByClip[clip.id].orEmpty()
                            val clipMotions = motionsByClip[clip.id].orEmpty()
                            val clipPasserbyFull = passerbyByClip[clip.id].orEmpty()
                            var cursorSource = safeStart
                            var isFirstPart = true
                            val timelineFirst = clipIdx == 0
                            val timelineLast = clipIdx == validClips.lastIndex
                            clipReplacements.forEachIndexed { repIdx, r ->
                                val partEnd = r.targetStartMs.coerceIn(cursorSource, safeEnd)
                                if (partEnd > cursorSource) {
                                    val partGlobalStart = clipGlobalStartMs + ((cursorSource - safeStart) / clipSpeed).toLong().coerceAtLeast(0L)
                                    val isLastPart = false
                                    videoItems += buildMainPartVideoItem(
                                        clip = clip,
                                        sourceStartMs = cursorSource,
                                        sourceEndMs = partEnd,
                                        partGlobalStartMs = partGlobalStart,
                                        mainSourceStartMs = safeStart,
                                        isFirstTimelinePart = timelineFirst && isFirstPart,
                                        isLastTimelinePart = false,
                                        cues = clipCues,
                                        motions = sliceMotionsForPart(clipMotions, cursorSource - safeStart, partEnd - safeStart, clipSpeed),
                                        passerby = slicePasserbyForPart(clipPasserbyFull, cursorSource - safeStart, partEnd - safeStart, clipSpeed),
                                        totalTimelineMs = totalTimelineMs,
                                        brandingSummary = brandingSummary,
                                        autoSubjectCenterX = autoSubjectCenterX[clip.id],
                                        aspectRatio = aspectRatio,
                                        reframeMode = reframeMode,
                                        colorLut = colorLut,
                                        subtitleStyle = subtitleStyle,
                                        aiDisclosureEnabled = aiDisclosureEnabled,
                                        burnSubtitlesAndBadge = burnSubtitlesAndBadge,
                                        brandingConfig = brandingConfig,
                                        sensitiveRedactionEnabled = sensitiveRedactionEnabled,
                                        targetWidth = targetWidth,
                                        targetHeight = targetHeight,
                                        targetLayout = targetLayout,
                                        clipDisplaySize = clipDisplaySizes[clip.id],
                                        actualSourceDurationMs = actualSourceDurationMs
                                    )
                                    isFirstPart = false
                                }
                                // 补充画面（默认静音；只应用补充片自己的脱敏；主片字幕 / 动效 / 角标 / 进度条保留在画面之上）
                                val supp = r.supplementClip!!
                                val suppForExport = normalizedSupplements.first[supp.filePath]?.let { normalizedPath ->
                                    supp.copy(filePath = normalizedPath)
                                } ?: supp
                                videoItems += buildSupplementVideoItem(
                                    replacement = r,
                                    supplement = suppForExport,
                                    mainCues = clipCues,
                                    mainMotions = clipMotions,
                                    supplementPasserby = passerbyByReplacement[r.association.associationId].orEmpty(),
                                    totalTimelineMs = totalTimelineMs,
                                    brandingSummary = brandingSummary,
                                    colorLut = colorLut,
                                    subtitleStyle = subtitleStyle,
                                    aiDisclosureEnabled = aiDisclosureEnabled,
                                    burnSubtitlesAndBadge = burnSubtitlesAndBadge,
                                    brandingConfig = brandingConfig,
                                    sensitiveRedactionEnabled = sensitiveRedactionEnabled,
                                    targetWidth = targetWidth,
                                    targetHeight = targetHeight
                                )
                                cursorSource = r.targetEndMs.coerceAtMost(safeEnd)
                                val isLastRep = repIdx == clipReplacements.lastIndex
                                if (isLastRep && cursorSource < safeEnd) {
                                    val partGlobalStart = clipGlobalStartMs + ((cursorSource - safeStart) / clipSpeed).toLong().coerceAtLeast(0L)
                                    videoItems += buildMainPartVideoItem(
                                        clip = clip,
                                        sourceStartMs = cursorSource,
                                        sourceEndMs = safeEnd,
                                        partGlobalStartMs = partGlobalStart,
                                        mainSourceStartMs = safeStart,
                                        isFirstTimelinePart = false,
                                        isLastTimelinePart = timelineLast,
                                        cues = clipCues,
                                        motions = sliceMotionsForPart(clipMotions, cursorSource - safeStart, safeEnd - safeStart, clipSpeed),
                                        passerby = slicePasserbyForPart(clipPasserbyFull, cursorSource - safeStart, safeEnd - safeStart, clipSpeed),
                                        totalTimelineMs = totalTimelineMs,
                                        brandingSummary = brandingSummary,
                                        autoSubjectCenterX = autoSubjectCenterX[clip.id],
                                        aspectRatio = aspectRatio,
                                        reframeMode = reframeMode,
                                        colorLut = colorLut,
                                        subtitleStyle = subtitleStyle,
                                        aiDisclosureEnabled = aiDisclosureEnabled,
                                        burnSubtitlesAndBadge = burnSubtitlesAndBadge,
                                        brandingConfig = brandingConfig,
                                        sensitiveRedactionEnabled = sensitiveRedactionEnabled,
                                        targetWidth = targetWidth,
                                        targetHeight = targetHeight,
                                        targetLayout = targetLayout,
                                        clipDisplaySize = clipDisplaySizes[clip.id],
                                        actualSourceDurationMs = actualSourceDurationMs
                                    )
                                }
                            }
                            // 尾段已在最后一个替换的同一轮中补齐；这里不再重复追加（曾因兜底条件重复追加主片尾段导致成片 15s）。
                        }
                    }

                    val sequences = mutableListOf(EditedMediaItemSequence(videoItems))
                    if (audioItems.isNotEmpty()) {
                        sequences.add(EditedMediaItemSequence(audioItems))
                    }
                    if (auxWavFile != null && auxWavFile.exists()) {
                        val auxItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(auxWavFile)))
                            .setRemoveVideo(true)
                            .build()
                        sequences.add(EditedMediaItemSequence(listOf(auxItem)))
                    }
                    val compositionBuilder = Composition.Builder(sequences)
                    if (sequences.size > 1) {
                        compositionBuilder.experimentalSetForceAudioTrack(true)
                    }
                    val composition = compositionBuilder.build()

                    val progressHolder = ProgressHolder()
                    var attemptSeq = 0
                    var terminalDelivered = false

                    fun deliverTerminalError(rawMessage: String) {
                        if (terminalDelivered) return
                        terminalDelivered = true
                        auxWavFile?.delete()
                        ExportOutputFiles.deleteOwnedTemp(silentWavFile)
                        normalizedSupplementFiles.forEach { ExportOutputFiles.deleteOwnedTemp(it) }
                        onError(ExportRecoveryLogic.formatCompositionFailure(rawMessage))
                    }

                    fun startAttempt(retryIndex: Int) {
                        if (terminalDelivered) return
                        attemptSeq += 1
                        val attempt = attemptSeq
                        val tempFile = try {
                            ExportOutputFiles.createUniqueTempFile(outDir, outputAspectTag)
                        } catch (e: Throwable) {
                            deliverTerminalError(
                                "无法创建唯一临时输出文件：${e.message ?: "未知错误"}（工程与上次成功成片已保留，本次未生成新成片）"
                            )
                            return
                        }
                        var attemptFinished = false
                        if (retryIndex > 0) onProgress(5)

                        // P01：统一使用 InApp Mp4Muxer，并把末帧时长设为沿用前一帧间隔（保留 VFR 末帧显示时长）；
                        // 同时写入回执 / AI 声明 mdta 键值与旋转元数据（与 InAppMuxer 等价）。
                        // P08-FIX1：非帧对齐裁剪起点（如主片 0.3s / 补充片源 1.25s）时，裁剪后的首个视频帧
                        // 位于相对裁剪起点的原 PTS（59–76ms），而独立音轨从 0 起播；InApp Mp4Muxer 以全轨最小首样本
                        // PTS 为时间线起点会把首帧 PTS 拉回 0、首帧时长拉到下一帧（首帧间隔 145–166ms，S02 FRAME_GAP）。
                        // 启用「文件从首个视频帧开始」：仅丢弃首个视频帧之前的音频样本，视频各帧 PTS/时长、
                        // 叠加层、字幕/遮罩与换画面映射均保持不变。
                        val transformer = Transformer.Builder(appContext)
                            .setMuxerFactory(ExportMuxerFactory.create(mp4MetadataEntries))
                            .setEnsureFileStartsOnVideoFrameEnabled(true)
                            .addListener(object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                    if (attemptFinished || attempt != attemptSeq || terminalDelivered) return
                                    attemptFinished = true
                                    // 临时成片已由 Media3 关闭；先校验可读，通过后才提交唯一最终成片并写相册。
                                    ioExecutor.execute {
                                        val validationError = ExportOutputFiles.verifyReadableMp4(tempFile)
                                        if (validationError != null) {
                                            ExportOutputFiles.deleteOwnedTemp(tempFile)
                                            mainHandler.post {
                                                if (attempt == attemptSeq && !terminalDelivered) {
                                                    deliverTerminalError(
                                                        "换画面导出完成但成片校验未通过：$validationError（工程与上次成功成片已保留，本次未生成新成片）"
                                                    )
                                                }
                                            }
                                            return@execute
                                        }
                                        val finalFile = try {
                                            ExportOutputFiles.commitVerifiedTemp(tempFile, outDir, outputAspectTag)
                                        } catch (e: Throwable) {
                                            ExportOutputFiles.deleteOwnedTemp(tempFile)
                                            mainHandler.post {
                                                if (attempt == attemptSeq && !terminalDelivered) {
                                                    deliverTerminalError(
                                                        "换画面成片落盘校验失败：${e.message ?: "未知错误"}（工程与上次成功成片已保留，本次未生成新成片）"
                                                    )
                                                }
                                            }
                                            return@execute
                                        }
                                        // 只清本次辅轨 / 静音补位 / 补充片兼容重编码临时文件；已校验最终成片保留，供本地播放 / 分享与相册重试
                                        auxWavFile?.delete()
                                        ExportOutputFiles.deleteOwnedTemp(silentWavFile)
                                        normalizedSupplementFiles.forEach { ExportOutputFiles.deleteOwnedTemp(it) }
                                        mainHandler.post {
                                            if (attempt == attemptSeq && !terminalDelivered) onProgress(98)
                                        }
                                        val published = GalleryMediaPublisher.publishVideoToGallery(
                                            context = appContext,
                                            sourceMp4 = finalFile,
                                            displayTitle = projectTitle,
                                            aspectTag = outputAspectTag
                                        )
                                        mainHandler.post {
                                            if (attempt == attemptSeq && !terminalDelivered) {
                                                terminalDelivered = true
                                                onProgress(100)
                                                onSuccess(
                                                    finalFile.absolutePath,
                                                    published.uri,
                                                    published.success,
                                                    if (published.success) null else ExportRecoveryLogic.formatGalleryFailure(published.error)
                                                )
                                            }
                                        }
                                    }
                                }

                                override fun onError(
                                    composition: Composition,
                                    exportResult: ExportResult,
                                    exportException: ExportException
                                ) {
                                    if (attemptFinished || attempt != attemptSeq || terminalDelivered) return
                                    attemptFinished = true
                                    ExportOutputFiles.deleteOwnedTemp(tempFile)
                                    val rawChain = ExportRecoveryLogic.throwableChain(exportException)
                                    val rawDetail = ExportRecoveryLogic.failureDetail(exportException, exportException.errorCodeName)
                                    if (ExportRecoveryLogic.shouldRetryWithCompatibility(rawChain, retriesUsed = retryIndex)) {
                                        // 统一输入规格已启用；仍命中解码器 surface 回收特征时最多再重跑一次
                                        mainHandler.post {
                                            if (attempt == attemptSeq && !terminalDelivered) {
                                                startAttempt(retryIndex = retryIndex + 1)
                                            }
                                        }
                                        return
                                    }
                                    deliverTerminalError(
                                        "换画面导出失败：$rawDetail（工程与上次成功成片已保留，本次未生成新成片）"
                                    )
                                }
                            })
                            .build()

                        try {
                            transformer.start(composition, tempFile.absolutePath)
                        } catch (e: Throwable) {
                            attemptFinished = true
                            ExportOutputFiles.deleteOwnedTemp(tempFile)
                            deliverTerminalError(
                                "启动换画面合成失败：${e.message ?: "未知错误"}（工程与上次成功成片已保留，本次未生成新成片）"
                            )
                            return
                        }

                        val pollTask = object : Runnable {
                            override fun run() {
                                if (attemptFinished || attempt != attemptSeq || terminalDelivered) return
                                val state = transformer.getProgress(progressHolder)
                                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                                    onProgress(progressHolder.progress.coerceIn(0, 99))
                                }
                                mainHandler.postDelayed(this, 250L)
                            }
                        }
                        mainHandler.postDelayed(pollTask, 250L)
                    }

                    startAttempt(retryIndex = 0)
                } catch (e: Exception) {
                    auxWavFile?.delete()
                    ExportOutputFiles.deleteOwnedTemp(silentWavFile)
                    normalizedSupplementFiles.forEach { ExportOutputFiles.deleteOwnedTemp(it) }
                    onError(
                        ExportRecoveryLogic.formatCompositionFailure(
                            "初始化换画面导出器失败：${e.message ?: "未知错误"}（工程与上次成功成片已保留，本次未生成新成片）"
                        )
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 补充片兼容重编码（S01：消除带 B 帧补充片裁剪末尾丢帧）
    // ------------------------------------------------------------------

    /**
     * 将本工程生效换画面用到的补充片整段转为无 B 帧临时 MP4（仅视频、去掉原声；主片与其它镜头不重编码）。
     * 返回（源绝对路径 -> 临时文件路径, 错误原因）；任一失败时清理本次已生成的全部临时文件并返回错误。
     * 使用独立 HandlerThread 创建 / 驱动 Transformer，调用方（导出器 ioExecutor）等待完成后再进入主合成。
     */
    private fun normalizeReplacementSupplements(
        context: Context,
        activeReplacements: List<ResolvedPictureReplacement>,
        outDir: File
    ): Pair<Map<String, String>, String?> {
        val uniquePaths = activeReplacements
            .mapNotNull { it.supplementClip?.filePath }
            .filter { it.isNotBlank() }
            .distinct()
        if (uniquePaths.isEmpty()) return emptyMap<String, String>() to null

        val normalized = LinkedHashMap<String, String>()
        val created = mutableListOf<File>()
        val errorHolder = arrayOfNulls<String>(1)
        val latch = CountDownLatch(1)
        val thread = HandlerThread("s01-supplement-normalize")
        thread.start()
        val handler = Handler(thread.looper)
        handler.post {
            fun fail(message: String) {
                if (errorHolder[0] == null) errorHolder[0] = message
                latch.countDown()
            }
            fun normalizeAt(index: Int) {
                if (errorHolder[0] != null) return
                if (index >= uniquePaths.size) {
                    latch.countDown()
                    return
                }
                val source = File(uniquePaths[index])
                if (!source.exists() || source.length() <= 0L) {
                    fail("补充片源文件缺失或为空（${source.name}）")
                    return
                }
                val temp = try {
                    ExportOutputFiles.createUniqueTempFile(outDir, "norm_supp")
                } catch (t: Throwable) {
                    fail("无法创建补充片兼容重编码临时文件：${t.message ?: t.javaClass.simpleName}")
                    return
                }
                created += temp
                val displaySize = resolveDisplaySize(source.absolutePath)
                if (displaySize == null) {
                    ExportOutputFiles.deleteOwnedTemp(temp)
                    created.remove(temp)
                    fail("补充片 ${source.name} 无法读取显示尺寸，不能统一输入规格")
                    return
                }
                // 必须带一个恒等尺寸的 Presentation 效果，强制 Media3 真正重编码为无 B 帧视频；
                // 若只 setRemoveAudio(true) 而无视频效果，Transformer 可能直接复用/转封装原视频，B 帧仍保留。
                val edited = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source)))
                    .setRemoveAudio(true)
                    .setEffects(
                        Effects(
                            emptyList(),
                            listOf(
                                Presentation.createForWidthAndHeight(
                                    displaySize.first,
                                    displaySize.second,
                                    Presentation.LAYOUT_SCALE_TO_FIT
                                )
                            )
                        )
                    )
                    .build()
                val transformer = try {
                    val baselineSettings = VideoEncoderSettings.Builder()
                        .setEncodingProfileLevel(
                            MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
                            MediaCodecInfo.CodecProfileLevel.AVCLevel41
                        )
                        .build()
                    Transformer.Builder(context)
                        // 显式要求 Baseline 编码（非默认设置会强制 videoNeedsEncoding=true，避免直接复用带 B 帧原视频）
                        .setEncoderFactory(
                            DefaultEncoderFactory.Builder(context)
                                .setRequestedVideoEncoderSettings(baselineSettings)
                                .build()
                        )
                        .addListener(object : Transformer.Listener {
                            override fun onTransformationCompleted(mediaItem: MediaItem) {
                                val verifyError = try {
                                    ExportOutputFiles.verifyReadableMp4(temp)
                                } catch (t: Throwable) {
                                    "无法校验（${t.message ?: t.javaClass.simpleName}）"
                                }
                                if (verifyError != null) {
                                    ExportOutputFiles.deleteOwnedTemp(temp)
                                    created.remove(temp)
                                    fail("补充片 ${source.name} 兼容重编码结果校验失败：$verifyError")
                                    return
                                }
                                normalized[source.absolutePath] = temp.absolutePath
                                normalizeAt(index + 1)
                            }

                            override fun onTransformationError(mediaItem: MediaItem, exception: Exception) {
                                ExportOutputFiles.deleteOwnedTemp(temp)
                                created.remove(temp)
                                fail(
                                    "补充片 ${source.name} 无法统一输入规格：${
                                        ExportRecoveryLogic.failureDetail(exception, exception.message ?: exception.javaClass.simpleName)
                                    }"
                                )
                            }
                        })
                        .build()
                } catch (t: Throwable) {
                    ExportOutputFiles.deleteOwnedTemp(temp)
                    created.remove(temp)
                    fail("补充片 ${source.name} 兼容重编码初始化失败：${t.message ?: t.javaClass.simpleName}")
                    return
                }
                try {
                    transformer.start(edited, temp.absolutePath)
                } catch (t: Throwable) {
                    ExportOutputFiles.deleteOwnedTemp(temp)
                    created.remove(temp)
                    fail("补充片 ${source.name} 兼容重编码启动失败：${t.message ?: t.javaClass.simpleName}")
                }
            }
            try {
                normalizeAt(0)
            } catch (t: Throwable) {
                fail("补充片兼容重编码异常：${t.message ?: t.javaClass.simpleName}")
            }
        }
        latch.await()
        thread.quitSafely()
        val error = errorHolder[0]
        if (error != null) {
            created.forEach { ExportOutputFiles.deleteOwnedTemp(it) }
            return emptyMap<String, String>() to error
        }
        return normalized.toMap() to null
    }

    // ------------------------------------------------------------------
    // 媒体条目构建
    // ------------------------------------------------------------------

    private fun clippedMediaItem(
        path: String,
        startMs: Long,
        endMs: Long,
        durationMs: Long,
        actualSourceDurationMs: Long? = null
    ): MediaItem {
        val builder = MediaItem.Builder().setUri(Uri.fromFile(File(path)))
        // P01：以真实媒体时长为裁剪判据——名义终点（=数据库时长）小于真实容器时也必须裁剪，
        // 否则会多播源尾部（旧 S06 15 秒保护版相机片段 5131 ms vs 容器 5197 ms → +97.3 ms）。
        val needsClip = startMs > 0L || if (actualSourceDurationMs != null && actualSourceDurationMs > 0L) {
            endMs < actualSourceDurationMs
        } else {
            endMs < durationMs
        }
        if (needsClip) {
            builder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs.coerceAtLeast(0L))
                    .setEndPositionMs(endMs.coerceAtLeast(startMs + 1L))
                    .build()
            )
        }
        return builder.build()
    }

    /** S01：无音轨片段的等长静音补位条目（只在本条音频序列内占住对应时长，不改变画面、不引入补充片原声）。 */
    private fun buildSilentAudioItem(silentWavFile: File?, durationMs: Long): EditedMediaItem {
        val wav = requireNotNull(silentWavFile) { "缺少静音补位音轨" }
        val builder = MediaItem.Builder().setUri(Uri.fromFile(wav))
        if (durationMs > 0L) {
            builder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(0L)
                    .setEndPositionMs(durationMs)
                    .build()
            )
        }
        return EditedMediaItem.Builder(builder.build()).setRemoveVideo(true).build()
    }

    private fun buildAudioItemForClip(
        clip: ClipEntity,
        sourceStartMs: Long,
        sourceEndMs: Long,
        voiceEnhanceDspEnabled: Boolean,
        actualSourceDurationMs: Long? = null
    ): EditedMediaItem {
        val media = clippedMediaItem(clip.filePath, sourceStartMs, sourceEndMs, clip.durationMs, actualSourceDurationMs)
        val builder = EditedMediaItem.Builder(media).setRemoveVideo(true)
        val processors = mutableListOf<AudioProcessor>()
        if (VoiceEnhancePolicy.shouldEnhanceOriginalAudio(clip, voiceEnhanceDspEnabled)) {
            processors.add(VoiceEnhanceAudioProcessor())
        }
        // 与预览播放器一致的增益：<=0.02 视为静音（用 0 增益保留时间线长度，避免后续片段原声提前）；
        // 其余用 clamp(0..1) 与播放器 exoPlayer.volume 完全相同。
        val gain = if (clip.volumeGain <= 0.02f) 0f else AudioGainProcessor.clampGainForPlayback(clip.volumeGain)
        if (gain < 0.999f) processors.add(AudioGainProcessor(gain))
        val speed = clip.speed.coerceIn(0.5f, 2.0f)
        if (abs(speed - 1.0f) > 0.01f) {
            processors.add(SonicAudioProcessor().apply { setSpeed(speed) })
        }
        if (processors.isNotEmpty()) builder.setEffects(Effects(processors, emptyList()))
        return builder.build()
    }

    /** 普通整段片段：与既有 LocalTimelineExporter 同一视觉链路，只把音频移到独立音轨序列。 */
    private fun buildSingleClipVideoItem(
        clip: ClipEntity,
        sourceStartMs: Long,
        sourceEndMs: Long,
        clipGlobalStartMs: Long,
        isFirstClip: Boolean,
        isLastClip: Boolean,
        cues: List<SubtitleCueEntity>,
        motions: List<MotionOverlayEntity>,
        passerby: List<FaceRegion>,
        totalTimelineMs: Long,
        brandingSummary: com.cuelens.app.branding.ExportBrandingSummary?,
        autoSubjectCenterX: Float?,
        aspectRatio: ExportAspectRatio,
        reframeMode: ReframeMode,
        colorLut: ColorLutPreset,
        blurPasserbyFaces: Boolean,
        subtitleStyle: SubtitleStylePreset,
        aiDisclosureEnabled: Boolean,
        burnSubtitlesAndBadge: Boolean,
        brandingConfig: ExportBrandingConfig,
        sensitiveRedactionEnabled: Boolean,
        targetWidth: Int,
        targetHeight: Int,
        targetLayout: Int,
        clipDisplaySize: Pair<Int, Int>?,
        actualSourceDurationMs: Long? = null
    ): EditedMediaItem {
        val media = clippedMediaItem(clip.filePath, sourceStartMs, sourceEndMs, clip.durationMs, actualSourceDurationMs)
        val itemBuilder = EditedMediaItem.Builder(media).setRemoveAudio(true)
        val sourceDurMs = (sourceEndMs - sourceStartMs).coerceAtLeast(500L)
        val clipSpeed = clip.speed.coerceIn(0.5f, 2.0f)
        val effects = buildVisualEffects(
            clip = clip,
            sourceStartMs = sourceStartMs,
            sourceEndMs = sourceEndMs,
            partGlobalStartMs = clipGlobalStartMs,
            cues = cues,
            motions = motions,
            passerby = passerby,
            totalTimelineMs = totalTimelineMs,
            brandingSummary = brandingSummary,
            isFirstClip = isFirstClip,
            isLastClip = isLastClip,
            autoSubjectCenterX = autoSubjectCenterX,
            aspectRatio = aspectRatio,
            reframeMode = reframeMode,
            colorLut = colorLut,
            subtitleStyle = subtitleStyle,
            aiDisclosureEnabled = aiDisclosureEnabled,
            burnSubtitlesAndBadge = burnSubtitlesAndBadge,
            brandingConfig = brandingConfig,
            sensitiveRedactionEnabled = sensitiveRedactionEnabled,
            applyClipTransition = true,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            targetLayout = targetLayout,
            clipDisplaySize = clipDisplaySize
        )
        if (abs(clipSpeed - 1.0f) > 0.01f) effects.add(SpeedChangeEffect(clipSpeed))
        if (effects.isNotEmpty()) itemBuilder.setEffects(Effects(emptyList(), effects))
        return itemBuilder.build()
    }

    /** 被替换主片的一段（前段 / 两替换之间 / 后段）：保留主片全部视觉效果与叠层，音频在独立音轨序列。 */
    private fun buildMainPartVideoItem(
        clip: ClipEntity,
        sourceStartMs: Long,
        sourceEndMs: Long,
        partGlobalStartMs: Long,
        mainSourceStartMs: Long,
        isFirstTimelinePart: Boolean,
        isLastTimelinePart: Boolean,
        cues: List<SubtitleCueEntity>,
        motions: List<MotionOverlayEntity>,
        passerby: List<FaceRegion>,
        totalTimelineMs: Long,
        brandingSummary: com.cuelens.app.branding.ExportBrandingSummary?,
        autoSubjectCenterX: Float?,
        aspectRatio: ExportAspectRatio,
        reframeMode: ReframeMode,
        colorLut: ColorLutPreset,
        subtitleStyle: SubtitleStylePreset,
        aiDisclosureEnabled: Boolean,
        burnSubtitlesAndBadge: Boolean,
        brandingConfig: ExportBrandingConfig,
        sensitiveRedactionEnabled: Boolean,
        targetWidth: Int,
        targetHeight: Int,
        targetLayout: Int,
        clipDisplaySize: Pair<Int, Int>?,
        actualSourceDurationMs: Long? = null
    ): EditedMediaItem {
        val media = clippedMediaItem(clip.filePath, sourceStartMs, sourceEndMs, clip.durationMs, actualSourceDurationMs)
        val itemBuilder = EditedMediaItem.Builder(media).setRemoveAudio(true)
        val clipSpeed = clip.speed.coerceIn(0.5f, 2.0f)
        val effects = buildVisualEffects(
            clip = clip,
            sourceStartMs = sourceStartMs,
            sourceEndMs = sourceEndMs,
            partGlobalStartMs = partGlobalStartMs,
            cues = cues,
            motions = motions,
            passerby = passerby,
            totalTimelineMs = totalTimelineMs,
            brandingSummary = brandingSummary,
            isFirstClip = isFirstTimelinePart,
            isLastClip = isLastTimelinePart,
            autoSubjectCenterX = autoSubjectCenterX,
            aspectRatio = aspectRatio,
            reframeMode = reframeMode,
            colorLut = colorLut,
            subtitleStyle = subtitleStyle,
            aiDisclosureEnabled = aiDisclosureEnabled,
            burnSubtitlesAndBadge = burnSubtitlesAndBadge,
            brandingConfig = brandingConfig,
            sensitiveRedactionEnabled = sensitiveRedactionEnabled,
            // 主片后段在目标边界处硬切，不重复播放整段片头转场
            applyClipTransition = isFirstTimelinePart || (sourceStartMs <= mainSourceStartMs),
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            targetLayout = targetLayout,
            clipDisplaySize = clipDisplaySize
        )
        if (abs(clipSpeed - 1.0f) > 0.01f) effects.add(SpeedChangeEffect(clipSpeed))
        if (effects.isNotEmpty()) itemBuilder.setEffects(Effects(emptyList(), effects))
        return itemBuilder.build()
    }

    /**
     * 主片视觉链路（主片整段 / 前段 / 后段共用）：色彩 / 调色 / 主片自带脱敏 / 变换 / KenBurns / 画幅裁切 /
     * 既有叠层（路人、转场、主片字幕、动效、AI 角标、进度条、片头片尾卡）。不改既有导出器的实现。
     */
    @OptIn(UnstableApi::class)
    private fun buildVisualEffects(
        clip: ClipEntity,
        sourceStartMs: Long,
        sourceEndMs: Long,
        partGlobalStartMs: Long,
        cues: List<SubtitleCueEntity>,
        motions: List<MotionOverlayEntity>,
        passerby: List<FaceRegion>,
        totalTimelineMs: Long,
        brandingSummary: com.cuelens.app.branding.ExportBrandingSummary?,
        isFirstClip: Boolean,
        isLastClip: Boolean,
        autoSubjectCenterX: Float?,
        aspectRatio: ExportAspectRatio,
        reframeMode: ReframeMode,
        colorLut: ColorLutPreset,
        subtitleStyle: SubtitleStylePreset,
        aiDisclosureEnabled: Boolean,
        burnSubtitlesAndBadge: Boolean,
        brandingConfig: ExportBrandingConfig,
        sensitiveRedactionEnabled: Boolean,
        applyClipTransition: Boolean,
        targetWidth: Int,
        targetHeight: Int,
        targetLayout: Int,
        clipDisplaySize: Pair<Int, Int>?
    ): MutableList<Effect> {
        val effects = mutableListOf<Effect>()
        val sourceDurMs = (sourceEndMs - sourceStartMs).coerceAtLeast(500L)

        ColorLutEngine.createMedia3LutEffect(colorLut)?.let { effects.add(it) }
        if (abs(clip.brightness) > 0.01f) effects.add(Brightness(clip.brightness.coerceIn(-0.4f, 0.4f)))
        if (abs(clip.contrast - 1f) > 0.01f) effects.add(Contrast((clip.contrast - 1f).coerceIn(-0.5f, 0.6f)))
        if (abs(clip.saturation - 1f) > 0.01f) {
            val satAdj = ((clip.saturation - 1f) * 100f).coerceIn(-100f, 100f)
            effects.add(HslAdjustment.Builder().adjustSaturation(satAdj).build())
        }

        // 主片自己的脱敏框（补充画面绝不使用这里的框）
        val manualRegions = SensitiveRedactionRules.regionsForRender(
            ManualRedactionCodec.decode(clip.manualRedactRegionsJson),
            autoSensitiveEnabled = sensitiveRedactionEnabled
        )
        if (manualRegions.isNotEmpty()) {
            CanvasOverlayRenderer.createManualRedactionOverlay(
                regions = manualRegions,
                trimStartMs = sourceStartMs,
                clipGlobalStartMs = partGlobalStartMs
            )?.let { effects.add(OverlayEffect(ImmutableList.copyOf(listOf(it)))) }
        }

        val hasTransform = clip.rotationDeg != 0 || clip.mirrorHorizontal || abs(clip.scaleZoom - 1f) > 0.01f
        if (hasTransform) {
            val sx = clip.scaleZoom.coerceIn(0.8f, 2.2f) * if (clip.mirrorHorizontal) -1f else 1f
            val sy = clip.scaleZoom.coerceIn(0.8f, 2.2f)
            effects.add(
                ScaleAndRotateTransformation.Builder()
                    .setRotationDegrees(clip.rotationDeg.toFloat())
                    .setScale(sx, sy)
                    .build()
            )
        }
        val kbMode = KenBurnsMode.fromNameSafe(clip.kenBurnsMode)
        if (kbMode != KenBurnsMode.NONE) {
            val durUs = sourceDurMs * 1000f
            effects.add(MatrixTransformation { presentationTimeUs ->
                val localUs = OverlayTimebase.clipLocalUs(presentationTimeUs, partGlobalStartMs)
                val t = (localUs.toFloat() / durUs).coerceIn(0f, 1f)
                val m = Matrix()
                when (kbMode) {
                    KenBurnsMode.ZOOM_IN -> {
                        val s = 1f + 0.16f * t
                        m.postScale(s, s)
                    }
                    KenBurnsMode.ZOOM_OUT -> {
                        val s = 1.16f - 0.16f * t
                        m.postScale(s, s)
                    }
                    KenBurnsMode.PAN_LEFT -> {
                        m.postScale(1.12f, 1.12f)
                        m.postTranslate(-0.08f * t, 0f)
                    }
                    KenBurnsMode.PAN_RIGHT -> {
                        m.postScale(1.12f, 1.12f)
                        m.postTranslate(0.08f * t, 0f)
                    }
                    KenBurnsMode.NONE -> Unit
                }
                m
            })
        }

        val explicitAspect = aspectRatio != ExportAspectRatio.ORIGINAL && aspectRatio.width > 0 && aspectRatio.height > 0
        if (explicitAspect && reframeMode != ReframeMode.CENTER) {
            val targetAr = aspectRatio.width.toFloat() / aspectRatio.height.toFloat()
            val centerX = when (reframeMode) {
                ReframeMode.LEFT_THIRD -> 0.33f
                ReframeMode.RIGHT_THIRD -> 0.67f
                ReframeMode.AUTO_SUBJECT -> autoSubjectCenterX ?: 0.5f
                ReframeMode.CENTER -> 0.5f
            }
            val rawTx = SmartReframeEngine.computeTranslateXForCenter(centerX, 16f / 9f, targetAr)
            val safeTx = (rawTx * 0.45f).coerceIn(-0.32f, 0.32f)
            if (abs(safeTx) > 0.01f) {
                effects.add(MatrixTransformation { Matrix().apply { postTranslate(safeTx, 0f) } })
            }
        }
        // S01 统一输入规格：与目标画布不同的普通片段 / 主片段也适配到同一输出尺寸。
        // 主片本身已与目标一致时不重复加 Presentation；异尺寸片段（如 640x360 演示片段）不再改变编码器画布。
        val needsPresentation = targetWidth > 0 && targetHeight > 0 && (
            explicitAspect ||
                clipDisplaySize == null ||
                clipDisplaySize.first != targetWidth ||
                clipDisplaySize.second != targetHeight
            )
        if (needsPresentation) {
            effects.add(
                Presentation.createForWidthAndHeight(
                    targetWidth,
                    targetHeight,
                    targetLayout
                )
            )
        }

        val overlayClip = if (applyClipTransition) clip else clip.copy(transitionType = "NONE")
        val overlays = LocalTimelineExporter.buildOverlaysForClip(
            clip = overlayClip,
            trimStartMs = sourceStartMs,
            sourceClipDurMs = sourceDurMs,
            clipCues = cues,
            clipMotions = motions,
            passerbyRegions = passerby,
            subtitleStyle = subtitleStyle,
            burnSubtitlesAndBadge = burnSubtitlesAndBadge,
            aiDisclosureEnabled = aiDisclosureEnabled,
            brandingConfig = brandingConfig,
            brandingSummary = brandingSummary,
            isFirstClip = isFirstClip,
            isLastClip = isLastClip,
            clipGlobalStartMs = partGlobalStartMs,
            totalTimelineMs = totalTimelineMs
        )
        if (overlays.isNotEmpty()) {
            effects.add(OverlayEffect(ImmutableList.copyOf(overlays)))
        }
        return effects
    }

    /**
     * 补充画面条目：补充片源范围（1×）静音播放，只应用补充片自己的脱敏框（手动 / 模板 / 自动，按总开关过滤）；
     * 在其之上保留主片字幕（按主片速度映射回主片源时间）、主片动效、AI 角标、进度条与画幅适配。
     */
    @OptIn(UnstableApi::class)
    private fun buildSupplementVideoItem(
        replacement: ResolvedPictureReplacement,
        supplement: ClipEntity,
        mainCues: List<SubtitleCueEntity>,
        mainMotions: List<MotionOverlayEntity>,
        supplementPasserby: List<FaceRegion>,
        totalTimelineMs: Long,
        brandingSummary: com.cuelens.app.branding.ExportBrandingSummary?,
        colorLut: ColorLutPreset,
        subtitleStyle: SubtitleStylePreset,
        aiDisclosureEnabled: Boolean,
        burnSubtitlesAndBadge: Boolean,
        brandingConfig: ExportBrandingConfig,
        sensitiveRedactionEnabled: Boolean,
        targetWidth: Int,
        targetHeight: Int
    ): EditedMediaItem {
        val srcStart = replacement.effectiveSourceStartMs
        val srcEnd = replacement.effectiveSourceEndMs.coerceAtLeast(srcStart + 1L)
        val media = clippedMediaItem(supplement.filePath, srcStart, srcEnd, supplement.durationMs)
        // 补充片默认静音：不进入任何音频序列，移除自身音轨，避免双声
        val itemBuilder = EditedMediaItem.Builder(media).setRemoveAudio(true)
        val effects = mutableListOf<Effect>()
        val globalStart = replacement.globalOutputStartMs
        val targetPlayMs = (replacement.globalOutputEndMs - replacement.globalOutputStartMs).coerceAtLeast(1L)

        ColorLutEngine.createMedia3LutEffect(colorLut)?.let { effects.add(it) }

        // 补充画面自己的脱敏框：只读补充片 JSON（手动 / 模板 / 敏感自动按总开关过滤），时间以补充片源时间为准。
        // S01：必须先于画幅适配（Presentation）绘制——ManualRedactionRegion 坐标相对「补充片原片画面」，
        // 提前绘制后随 FIT 等比留边 / CROP 居中裁切一同变换，避免 FIT 时框被画到黑边上、CROP 时错位。
        val suppRegions = SensitiveRedactionRules.regionsForRender(
            replacement.supplementRedactionRegions,
            autoSensitiveEnabled = sensitiveRedactionEnabled
        )
        val suppOverlays = mutableListOf<TextureOverlay>()
        CanvasOverlayRenderer.createManualRedactionOverlay(
            regions = suppRegions,
            trimStartMs = srcStart,
            clipGlobalStartMs = globalStart
        )?.let { suppOverlays.add(it) }
        if (supplementPasserby.isNotEmpty()) {
            CanvasOverlayRenderer.createPrivacyBlurOverlay(supplementPasserby, clipGlobalStartMs = globalStart)?.let { suppOverlays.add(it) }
        }
        if (suppOverlays.isNotEmpty()) {
            effects.add(OverlayEffect(ImmutableList.copyOf(suppOverlays)))
        }

        // 画幅处理：不同方向 / 比例时，把补充片适配到主片输出画幅（FIT 等比留边 / CROP 等比铺满裁切）
        val fitLayout = when (replacement.supplementFitMode) {
            com.cuelens.app.replace.PictureFitMode.FIT -> Presentation.LAYOUT_SCALE_TO_FIT
            com.cuelens.app.replace.PictureFitMode.CROP -> Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
        }
        if (targetWidth > 0 && targetHeight > 0) {
            // 与整条合成共用同一目标画布（不再按每个主片单独解析尺寸），保证编码器输出规格固定。
            effects.add(Presentation.createForWidthAndHeight(targetWidth, targetHeight, fitLayout))
        }

        // 主片字幕 / 动效 / 角标 / 进度条：保留在主片原声不断的同时继续显示在补充画面之上
        val layered = mutableListOf<TextureOverlay>()
        if (burnSubtitlesAndBadge) {
            CanvasOverlayRenderer.createTimedBilingualSubtitlesOverlay(
                cues = mainCues,
                trimStartMs = replacement.targetStartMs,
                style = subtitleStyle,
                clipGlobalStartMs = globalStart,
                speed = replacement.mainSpeed
            )?.let { layered.add(it) }

            val shiftedMotions = mainMotions.mapNotNull { m ->
                val oldStart = m.startOffsetMs
                val oldEnd = oldStart + m.durationMs.coerceAtLeast(600L)
                val ovStart = max(oldStart, replacement.targetOutputStartMs)
                val ovEnd = min(oldEnd, replacement.targetOutputEndMs)
                if (ovEnd <= ovStart) null else m.copy(
                    startOffsetMs = (ovStart - replacement.targetOutputStartMs).coerceAtLeast(0L),
                    durationMs = (ovEnd - ovStart).coerceAtLeast(200L)
                )
            }
            shiftedMotions.forEach { m ->
                layered.add(CanvasOverlayRenderer.createAnimatedMotionCardOverlay(m, clipGlobalStartMs = globalStart))
            }
            if (aiDisclosureEnabled) {
                layered.add(CanvasOverlayRenderer.createAiDisclosureBadgeOverlay())
            }
            if (brandingConfig.progressBarEnabled && totalTimelineMs > 0L) {
                CanvasOverlayRenderer.createProgressBarOverlay(
                    clipGlobalStartMs = globalStart,
                    clipDurationMs = targetPlayMs,
                    totalTimelineMs = totalTimelineMs
                )?.let { layered.add(it) }
            }
            // 目标覆盖到片尾（主片后段为空）时把片尾摘要卡继续画在补充画面上；片头卡由主片前段负责
            if (brandingSummary != null && brandingConfig.outroCardEnabled && replacement.globalOutputEndMs >= replacement.mainGlobalEndMs - 1L) {
                val cardDur = minOf(1_800L, targetPlayMs)
                CanvasOverlayRenderer.createBrandingCardOverlay(
                    title = brandingSummary.outroHeadline,
                    metaLine = brandingSummary.outroStatsLine,
                    startOffsetMs = (targetPlayMs - cardDur).coerceAtLeast(0L),
                    durationMs = cardDur,
                    clipGlobalStartMs = globalStart
                )?.let { layered.add(it) }
            }
        }
        if (layered.isNotEmpty()) {
            effects.add(OverlayEffect(ImmutableList.copyOf(layered)))
        }
        if (effects.isNotEmpty()) itemBuilder.setEffects(Effects(emptyList(), effects))
        return itemBuilder.build()
    }

    // ------------------------------------------------------------------
    // 主片分段辅助：动效 / 路人框 / 画面尺寸 / 帧可解检测
    // ------------------------------------------------------------------

    /** 把主片动效卡按「片段内源时间区间」切片到某个主片段（[partSrcOffsetStart, partSrcOffsetEnd) 相对主片有效起点）。 */
    private fun sliceMotionsForPart(
        motions: List<MotionOverlayEntity>,
        partSrcOffsetStartMs: Long,
        partSrcOffsetEndMs: Long,
        speed: Float
    ): List<MotionOverlayEntity> {
        if (motions.isEmpty()) return emptyList()
        val s = speed.coerceIn(0.5f, 2.0f)
        val partOutStart = (partSrcOffsetStartMs / s).toLong()
        val partOutEnd = (partSrcOffsetEndMs / s).toLong()
        return motions.mapNotNull { m ->
            val mStart = m.startOffsetMs
            val mEnd = mStart + m.durationMs.coerceAtLeast(600L)
            val ovStart = max(mStart, partOutStart)
            val ovEnd = min(mEnd, partOutEnd)
            if (ovEnd <= ovStart) null else m.copy(
                startOffsetMs = (ovStart - partOutStart).coerceAtLeast(0L),
                durationMs = (ovEnd - ovStart).coerceAtLeast(200L)
            )
        }
    }

    /** 主片路人框切片：输入时间戳相对主片有效起点；输出时间戳相对该主片段起点。 */
    private fun slicePasserbyForPart(
        faces: List<FaceRegion>,
        partSrcOffsetStartMs: Long,
        partSrcOffsetEndMs: Long,
        speed: Float
    ): List<FaceRegion> {
        if (faces.isEmpty()) return emptyList()
        val s = speed.coerceIn(0.5f, 2.0f)
        val partOutStart = (partSrcOffsetStartMs / s).toLong()
        val partOutEnd = (partSrcOffsetEndMs / s).toLong()
        return faces.mapNotNull { f ->
            if (f.timestampMs < partOutStart || f.timestampMs >= partOutEnd) null
            else f.copy(timestampMs = f.timestampMs - partOutStart)
        }
    }

    private fun resolveDisplaySize(filePath: String): Pair<Int, Int>? {
        return runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(filePath)
                val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val (dw, dh) = if (rot == 90 || rot == 270) h to w else w to h
                if (dw > 0 && dh > 0) dw to dh else null
            } finally {
                runCatching { r.release() }
            }
        }.getOrNull()
    }

    private fun canDecodeAnyFrame(filePath: String): Boolean {
        return runCatching {
            val file = File(filePath)
            if (!file.exists() || file.length() <= 0L) return@runCatching false
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(filePath)
                val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val mid = (dur / 2L).coerceAtLeast(0L)
                val frame = r.getFrameAtTime(mid * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frame != null) {
                    frame.recycle()
                    true
                } else {
                    false
                }
            } finally {
                runCatching { r.release() }
            }
        }.getOrDefault(false)
    }

    private fun estimateClipSubjectCenterX(clip: ClipEntity): Float {
        val file = File(clip.filePath)
        if (!file.exists() || file.length() <= 0L) return 0.5f
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
            val midMs = ((clip.trimStartMs.coerceAtLeast(0L) + endMs.coerceAtLeast(0L)) / 2L).coerceAtLeast(0L)
            val raw = retriever.getFrameAtTime(midMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return 0.5f
            val w = 96
            val h = (raw.height * w / raw.width.coerceAtLeast(1)).coerceIn(32, 96)
            val small = android.graphics.Bitmap.createScaledBitmap(raw, w, h, true)
            if (small !== raw && !raw.isRecycled) raw.recycle()
            val px = IntArray(w * h)
            small.getPixels(px, 0, w, 0, 0, w, h)
            if (!small.isRecycled) small.recycle()
            val luma = IntArray(px.size) { i ->
                val c = px[i]
                (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            }
            SmartReframeEngine.computeSubjectCenterXFromLuma(luma, w, h)
        } catch (_: Throwable) {
            0.5f
        } finally {
            runCatching { retriever.release() }
        }
    }
}
