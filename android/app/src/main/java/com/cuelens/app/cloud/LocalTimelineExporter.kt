package com.cuelens.app.cloud

import android.content.Context
import android.graphics.Matrix
import android.net.Uri
import android.os.Environment
import android.os.Handler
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
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMuxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.cuelens.app.R
import com.cuelens.app.audio.AudioGainProcessor
import com.cuelens.app.audio.AudioMixPreRenderer
import com.cuelens.app.branding.ExportBrandingBuilder
import com.cuelens.app.branding.ExportBrandingConfig
import com.cuelens.app.reframe.ReframeMode
import com.cuelens.app.reframe.SmartReframeEngine
import com.cuelens.app.audio.VoiceEnhanceAudioProcessor
import com.cuelens.app.audio.VoiceEnhancePolicy
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.EdgeFacePrivacyEngine
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.export.ExportOutputFiles
import com.cuelens.app.export.ExportRecoveryLogic
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.FaceRegion
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.google.common.collect.ImmutableList
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * 基于 Jetpack Media3 Transformer 的本地多片段裁剪、双语字幕与矢量动效烧录、
 * 多音轨预混（BGM 降音 + 合成音效 + AI 配音）无损导出器。
 */
object LocalTimelineExporter {

    private val ioExecutor = Executors.newSingleThreadExecutor()

    @OptIn(UnstableApi::class)
    fun exportClips(
        context: Context,
        clips: List<ClipEntity>,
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
        /** 端侧基础降噪(DSP)：仅对含人声/口述片段的原声与配音生效，默认关闭。 */
        voiceEnhanceDspEnabled: Boolean = false,
        /**
         * 端侧敏感信息脱敏总开关：默认开启。开启时自动生成的敏感脱敏框（src=SENSITIVE_AUTO）与手动 / 模板框
         * 一同进入导出；关闭时仅剔除自动框，手动与模板框仍始终生效（隐私保护不回退）。
         */
        sensitiveRedactionEnabled: Boolean = true,
        /**
         * 多画幅批量导出时的画幅文件名后缀（如 "16x9"）：导出目录与系统相册文件名均追加该后缀；
         * 空串时与单画幅导出命名完全一致。除画幅与文件名外，导出参数与单画幅导出共用同一链路。
         */
        outputAspectTag: String = "",
        /**
         * 可选：写入导出 MP4 metadata 的 mdta 文本键值（AI 辅助声明 + 创作回执编号等，由
         * CreationReceiptBuilder.buildMp4MetadataEntries 生成）。非空时改用 Media3 InAppMuxer 并在
         * moov/udta/meta 写入这些键值；为空时保持原有默认封装路径不变。
         */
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

        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "CueLens")
        if (!outDir.exists()) outDir.mkdirs()

        val appContext = context.applicationContext
        val mainHandler = Handler(Looper.getMainLooper())

        // 后台先执行 BGM(含Audio Ducking) + 合成短音效 + AI 配音预混 + 端侧路人人脸脱敏检测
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

            val passerbyByClip = mutableMapOf<Long, List<FaceRegion>>()
            var totalFaceDetectMs = 0L
            var totalPasserbyCount = 0
            if (blurPasserbyFaces) {
                validClips.forEach { clip ->
                    val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
                    val exemptCenters = EdgeFacePrivacyEngine.parseExemptCenters(clip.exemptFaceCentersJson)
                    val (faces, elapsedMs) = EdgeFacePrivacyEngine.detectFacesInVideo(
                        filePath = clip.filePath,
                        trimStartMs = clip.trimStartMs,
                        trimEndMs = endMs,
                        exemptCenters = exemptCenters
                    )
                    totalFaceDetectMs += elapsedMs
                    val passerby = faces.filter { it.isPasserby }
                    if (passerby.isNotEmpty()) {
                        passerbyByClip[clip.id] = passerby
                        totalPasserbyCount += passerby.size
                    }
                }
            }
            val rawVideoBytes = validClips.sumOf { File(it.filePath).length() }
            onTelemetry?.invoke(rawVideoBytes, totalFaceDetectMs, totalPasserbyCount)

            // P01：探测每段源媒体实际时长；有效窗口 = 数据库名义窗口 ∩ 真实媒体终点，音频/画面/叠层共用同一时间线。
            val actualDurationByClipId = validClips.mapNotNull { clip ->
                ExportOutputFiles.probeMediaDurationMs(File(clip.filePath))?.let { clip.id to it }
            }.toMap()

            // 竖屏智能构图 AUTO_SUBJECT：优先复用已标注同伴人脸中心，否则抽帧执行 Sobel 梯度重心估计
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

            // S01 统一输入规格：整条合成只确定一次输出画幅。所有与目标尺寸不同的片段都在视频效果链末端
            // 统一缩放 / 适配到同一画布，避免 Media3 在片段切换时反复重建解码器 / 编码器 surface。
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

            mainHandler.post {
                try {
                    val motionsByClip = motionOverlays.groupBy { it.clipId }
                    val cuesByClip = subtitleCues.groupBy { it.clipId }
                    // P01：统一时间线（有效源窗口 ∩ 真实媒体时长；与 SRT/ASS 共用速度/取整口径）
                    val clipSlots = ExportTimeline.timeline(validClips, actualDurationByClipId)
                    val totalTimelineMs = ExportTimeline.totalPlayDurationMs(clipSlots).coerceAtLeast(500L)
                    val brandingSummary = ExportBrandingBuilder.buildSummary(
                        projectTitle = projectTitle,
                        verifiedLocation = "",
                        dateLabel = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()),
                        includedClipCount = validClips.size,
                        totalDurationMs = totalTimelineMs
                    )
                    val videoItems = validClips.mapIndexed { clipIdx, clip ->
                        val clipSlot = clipSlots[clipIdx]
                        val clipGlobalStartMs = clipSlot.globalStartMs
                        val file = File(clip.filePath)
                        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.fromFile(file))

                        val safeStart = clipSlot.source.startMs
                        val safeEnd = clipSlot.source.endMs
                        if (clipSlot.source.needsMediaClip(clip)) {
                            mediaItemBuilder.setClippingConfiguration(
                                MediaItem.ClippingConfiguration.Builder()
                                    .setStartPositionMs(safeStart)
                                    .setEndPositionMs(safeEnd)
                                    .build()
                            )
                        }

                        val itemBuilder = EditedMediaItem.Builder(mediaItemBuilder.build())
                        val videoEffects = mutableListOf<Effect>()
                        val audioProcessors = mutableListOf<AudioProcessor>()

                        // 1) GPU 3D Color LUT + 片段精细调色 + 画面变换 + Ken Burns 动态运镜
                        ColorLutEngine.createMedia3LutEffect(colorLut)?.let { lutEffect ->
                            videoEffects.add(lutEffect)
                        }
                        if (abs(clip.brightness) > 0.01f) {
                            videoEffects.add(Brightness(clip.brightness.coerceIn(-0.4f, 0.4f)))
                        }
                        if (abs(clip.contrast - 1f) > 0.01f) {
                            videoEffects.add(Contrast((clip.contrast - 1f).coerceIn(-0.5f, 0.6f)))
                        }
                        if (abs(clip.saturation - 1f) > 0.01f) {
                            val satAdj = ((clip.saturation - 1f) * 100f).coerceIn(-100f, 100f)
                            videoEffects.add(HslAdjustment.Builder().adjustSaturation(satAdj).build())
                        }

                        // 1.5) 脱敏框（手动 / 模板 / 敏感信息启发式自动框）：置于画面变换 / 运镜 / 画幅裁切之前，
                        //      使脱敏框随内容一同旋转、镜像、缩放与裁切（归一化坐标始终对应原片画面）；
                        //      敏感信息总开关关闭时仅剔除自动框，手动与模板框不受影响
                        val manualRegions = SensitiveRedactionRules.regionsForRender(
                            ManualRedactionCodec.decode(clip.manualRedactRegionsJson),
                            autoSensitiveEnabled = sensitiveRedactionEnabled
                        )
                        if (manualRegions.isNotEmpty()) {
                            CanvasOverlayRenderer.createManualRedactionOverlay(
                                regions = manualRegions,
                                trimStartMs = safeStart,
                                clipGlobalStartMs = clipGlobalStartMs
                            )?.let { manualOverlay ->
                                videoEffects.add(OverlayEffect(ImmutableList.copyOf(listOf(manualOverlay))))
                            }
                        }

                        val hasTransform = clip.rotationDeg != 0 || clip.mirrorHorizontal || abs(clip.scaleZoom - 1f) > 0.01f
                        if (hasTransform) {
                            val sx = clip.scaleZoom.coerceIn(0.8f, 2.2f) * if (clip.mirrorHorizontal) -1f else 1f
                            val sy = clip.scaleZoom.coerceIn(0.8f, 2.2f)
                            videoEffects.add(
                                ScaleAndRotateTransformation.Builder()
                                    .setRotationDegrees(clip.rotationDeg.toFloat())
                                    .setScale(sx, sy)
                                    .build()
                            )
                        }
                        val kbMode = KenBurnsMode.fromNameSafe(clip.kenBurnsMode)
                        val sourceClipDurMs = clipSlot.source.spanMs.coerceAtLeast(500L)
                        if (kbMode != KenBurnsMode.NONE) {
                            val durUs = sourceClipDurMs * 1000f
                            videoEffects.add(MatrixTransformation { presentationTimeUs ->
                                // v0.17.1 修复：运镜进度按片段局部时间计算（presentationTimeUs 为合成全局时间）。
                                val localUs = OverlayTimebase.clipLocalUs(presentationTimeUs, clipGlobalStartMs)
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

                        // 2) 智能构图平移（9:16 / 3:4 裁切时按主体重心/三分线安全平移）+ 统一输出画幅
                        if (explicitAspect && reframeMode != ReframeMode.CENTER) {
                            val targetAr = aspectRatio.width.toFloat() / aspectRatio.height.toFloat()
                            val centerX = when (reframeMode) {
                                ReframeMode.LEFT_THIRD -> 0.33f
                                ReframeMode.RIGHT_THIRD -> 0.67f
                                ReframeMode.AUTO_SUBJECT -> autoSubjectCenterX[clip.id] ?: 0.5f
                                ReframeMode.CENTER -> 0.5f
                            }
                            val rawTx = SmartReframeEngine.computeTranslateXForCenter(centerX, 16f / 9f, targetAr)
                            val safeTx = (rawTx * 0.45f).coerceIn(-0.32f, 0.32f)
                            if (abs(safeTx) > 0.01f) {
                                videoEffects.add(MatrixTransformation {
                                    android.graphics.Matrix().apply { postTranslate(safeTx, 0f) }
                                })
                            }
                        }
                        val clipDisplay = clipDisplaySizes[clip.id]
                        val needsUniformPresentation = targetWidth > 0 && targetHeight > 0 && (
                            explicitAspect ||
                                clipDisplay == null ||
                                clipDisplay.first != targetWidth ||
                                clipDisplay.second != targetHeight
                            )
                        if (needsUniformPresentation) {
                            // 与主片显示尺寸不同（如 1080p 主片后接 640x360 演示片段）时，
                            // 在效果链末端统一到主画布：ORIGINAL 等比适配留边，多画幅导出沿用铺满裁切。
                            videoEffects.add(
                                Presentation.createForWidthAndHeight(
                                    targetWidth,
                                    targetHeight,
                                    targetLayout
                                )
                            )
                        }

                        val clipSpeed = clipSlot.speed

                        // 3) 叠层效果（自动路人脱敏 + 字幕 + 动效 + 转场 + AI 角标 + 片头/片尾/细线进度条）放在变速前，确保时间轴精确对齐
                        //    （手动脱敏框已在 1.5) 步骤前置到画面变换之前，与自动脱敏并存）
                        val overlays = buildOverlaysForClip(
                            clip = clip,
                            trimStartMs = safeStart,
                            sourceClipDurMs = sourceClipDurMs,
                            clipCues = cuesByClip[clip.id].orEmpty(),
                            clipMotions = motionsByClip[clip.id].orEmpty(),
                            passerbyRegions = passerbyByClip[clip.id].orEmpty(),
                            subtitleStyle = subtitleStyle,
                            burnSubtitlesAndBadge = burnSubtitlesAndBadge,
                            aiDisclosureEnabled = aiDisclosureEnabled,
                            brandingConfig = brandingConfig,
                            brandingSummary = brandingSummary,
                            isFirstClip = clipIdx == 0,
                            isLastClip = clipIdx == validClips.lastIndex,
                            clipGlobalStartMs = clipGlobalStartMs,
                            totalTimelineMs = totalTimelineMs
                        )
                        if (overlays.isNotEmpty()) {
                            videoEffects.add(OverlayEffect(ImmutableList.copyOf(overlays)))
                        }

                        // 3.5) 端侧基础降噪(DSP)：仅对含人声/口述且未静音的片段原声挂载零延迟 AudioProcessor
                        //      （纯规则 DSP，非 AI 模型；关闭或片段不含人声时完全不介入，原有导出行为不变）
                        if (VoiceEnhancePolicy.shouldEnhanceOriginalAudio(clip, voiceEnhanceDspEnabled)) {
                            audioProcessors.add(VoiceEnhanceAudioProcessor())
                        }

                        // 3.6) 任务卡 07 修复：片段音量增益与预览播放器保持一致（先测清：既有导出只按 <=0.02 静音，
                        //      其余增益完全未生效，半音量导出仍是原音量；预览则用 exoPlayer.volume = gain.coerceIn(0,1)）。
                        //      这里对原声逐样本乘同一夹取后的增益；静音仍走既有 removeAudio 分支，不影响 BGM / 旁白 / 音效辅轨。
                        val playbackGain = AudioGainProcessor.clampGainForPlayback(clip.volumeGain)
                        if (clip.volumeGain > 0.02f && playbackGain < 0.999f) {
                            audioProcessors.add(AudioGainProcessor(playbackGain))
                        }

                        // 4) 片段变速（0.5x ~ 2.0x），音画同步变调补偿
                        if (abs(clipSpeed - 1.0f) > 0.01f) {
                            videoEffects.add(SpeedChangeEffect(clipSpeed))
                            if (clip.volumeGain > 0.02f) {
                                audioProcessors.add(SonicAudioProcessor().apply { setSpeed(clipSpeed) })
                            }
                        }

                        if (clip.volumeGain <= 0.02f) {
                            itemBuilder.setRemoveAudio(true)
                        }
                        if (videoEffects.isNotEmpty() || audioProcessors.isNotEmpty()) {
                            itemBuilder.setEffects(Effects(audioProcessors, videoEffects))
                        }
                        itemBuilder.build()
                    }

                    val sequences = mutableListOf(EditedMediaItemSequence(videoItems))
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
                        // P08-FIX1：非帧对齐裁剪起点（VFR/低帧率素材）时，裁剪后的首个视频帧位于相对裁剪起点
                        // 原 PTS（如 59–76ms），而独立音轨从 0 起播；InApp Mp4Muxer 以全轨最小首样本 PTS（音频 0）
                        // 为时间线起点，会把首帧 PTS 拉回 0 并把首帧时长拉到下一帧，造成首帧间隔虚长（S02 FRAME_GAP）。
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
                                                        "本地导出完成但成片校验未通过：$validationError（工程与上次成功成片已保留，本次未生成新成片）"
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
                                                        "成片落盘校验失败：${e.message ?: "未知错误"}（工程与上次成功成片已保留，本次未生成新成片）"
                                                    )
                                                }
                                            }
                                            return@execute
                                        }
                                        // 只有本次临时文件 / 辅轨；已校验最终成片不再删除
                                        auxWavFile?.delete()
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
                                    // 只清理本次已关闭的临时输出；不触碰旧成片与未知文件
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
                                    val hint = if (auxWavFile != null) {
                                        "（若该机型不支持多轨混音，可切回「无配乐」并移除音效后重试）"
                                    } else ""
                                    deliverTerminalError(
                                        "本地导出失败：$rawDetail$hint（工程与上次成功成片已保留，本次未生成新成片）"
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
                                "启动合成失败：${e.message ?: "未知错误"}（工程与上次成功成片已保留，本次未生成新成片）"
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
                    onError(
                        ExportRecoveryLogic.formatCompositionFailure(
                            "初始化 Media3 导出器失败：${e.message ?: "未知错误"}（工程与上次成功成片已保留，本次未生成新成片）"
                        )
                    )
                }
            }
        }
    }

    /** 读取片段显示尺寸（已按旋转元数据换算），用于统一输入规格 / 输出画布。 */
    private fun resolveDisplaySize(filePath: String): Pair<Int, Int>? {
        return runCatching {
            val r = android.media.MediaMetadataRetriever()
            try {
                r.setDataSource(filePath)
                val w = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val h = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val (dw, dh) = if (rot == 90 || rot == 270) h to w else w to h
                if (dw > 0 && dh > 0) dw to dh else null
            } finally {
                runCatching { r.release() }
            }
        }.getOrNull()
    }

    /** 抽中间帧并下采样到 96×54，计算横向 Sobel 梯度重心作为自动构图焦点（纯端侧）。 */
    private fun estimateClipSubjectCenterX(clip: ClipEntity): Float {
        val file = File(clip.filePath)
        if (!file.exists() || file.length() <= 0L) return 0.5f
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
            val midMs = ((clip.trimStartMs.coerceAtLeast(0L) + endMs.coerceAtLeast(0L)) / 2L).coerceAtLeast(0L)
            val raw = retriever.getFrameAtTime(midMs * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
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

    fun resolveBgmResId(track: BgmTrack): Int? = when (track) {
        BgmTrack.NONE -> null
        BgmTrack.CAFE_LOFI -> R.raw.bgm_cafe_lofi
        BgmTrack.CITY_CHILL -> R.raw.bgm_city_chill
        BgmTrack.CAMPUS_UPBEAT -> R.raw.bgm_campus_upbeat
    }

    @OptIn(UnstableApi::class)
    internal fun buildOverlaysForClip(
        clip: ClipEntity,
        trimStartMs: Long,
        sourceClipDurMs: Long,
        clipCues: List<SubtitleCueEntity>,
        clipMotions: List<MotionOverlayEntity>,
        passerbyRegions: List<FaceRegion>,
        subtitleStyle: SubtitleStylePreset,
        burnSubtitlesAndBadge: Boolean,
        aiDisclosureEnabled: Boolean,
        brandingConfig: ExportBrandingConfig = ExportBrandingConfig(),
        brandingSummary: com.cuelens.app.branding.ExportBrandingSummary? = null,
        isFirstClip: Boolean = false,
        isLastClip: Boolean = false,
        clipGlobalStartMs: Long = 0L,
        totalTimelineMs: Long = 0L
    ): List<TextureOverlay> {
        val overlays = mutableListOf<TextureOverlay>()

        // 0) 路人人脸隐私脱敏（即使关闭字幕烧录仍尊重隐私脱敏开关）
        CanvasOverlayRenderer.createPrivacyBlurOverlay(passerbyRegions, clipGlobalStartMs = clipGlobalStartMs)?.let {
            overlays.add(it)
        }

        // 0.5) 片段转场效果（黑场渐显 / 闪白 / 柔光叠化）
        val transition = ClipTransition.fromNameSafe(clip.transitionType)
        CanvasOverlayRenderer.createTransitionOverlay(
            transition = transition,
            sourceClipDurMs = sourceClipDurMs,
            speed = clip.speed,
            clipGlobalStartMs = clipGlobalStartMs
        )?.let { overlays.add(it) }

        if (!burnSubtitlesAndBadge) return overlays

        // 1) 中英双语字幕（优先使用逐句时间轴动态字幕，无多句数据时回退静态单句）
        val timedOverlay = CanvasOverlayRenderer.createTimedBilingualSubtitlesOverlay(
            cues = clipCues,
            trimStartMs = trimStartMs,
            style = subtitleStyle,
            clipGlobalStartMs = clipGlobalStartMs
        )
        if (timedOverlay != null) {
            overlays.add(timedOverlay)
        } else {
            CanvasOverlayRenderer.createBilingualSubtitleOverlay(
                zhText = clip.subtitleDraft,
                enText = clip.subtitleEn,
                style = subtitleStyle
            )?.let { overlays.add(it) }
        }

        // 2) 参数化矢量动效卡片（避开底部字幕，随时间平滑动效显隐）
        clipMotions.forEach { motion ->
            overlays.add(CanvasOverlayRenderer.createAnimatedMotionCardOverlay(motion, clipGlobalStartMs = clipGlobalStartMs))
        }

        // 3) 右上角 AI 辅助声明角标（按帧尺寸等比绘制的小圆角角标，不遮挡片头标题卡与字幕）
        if (aiDisclosureEnabled) {
            overlays.add(CanvasOverlayRenderer.createAiDisclosureBadgeOverlay())
        }

        // 4) 底部 2px 细线播放进度条
        if (brandingConfig.progressBarEnabled && totalTimelineMs > 0L) {
            CanvasOverlayRenderer.createProgressBarOverlay(
                clipGlobalStartMs = clipGlobalStartMs,
                clipDurationMs = sourceClipDurMs,
                totalTimelineMs = totalTimelineMs
            )?.let { overlays.add(it) }
        }

        // 5) 片头极简标题卡 / 片尾摘要卡
        if (brandingSummary != null) {
            if (brandingConfig.introCardEnabled && isFirstClip) {
                CanvasOverlayRenderer.createBrandingCardOverlay(
                    title = brandingSummary.introTitle,
                    metaLine = brandingSummary.introMeta,
                    startOffsetMs = 0L,
                    durationMs = minOf(1_800L, sourceClipDurMs),
                    clipGlobalStartMs = clipGlobalStartMs
                )?.let { overlays.add(it) }
            }
            if (brandingConfig.outroCardEnabled && isLastClip) {
                val cardDur = minOf(1_800L, sourceClipDurMs)
                val startMs = (sourceClipDurMs - cardDur).coerceAtLeast(0L)
                CanvasOverlayRenderer.createBrandingCardOverlay(
                    title = brandingSummary.outroHeadline,
                    metaLine = brandingSummary.outroStatsLine,
                    startOffsetMs = startMs,
                    durationMs = cardDur,
                    clipGlobalStartMs = clipGlobalStartMs
                )?.let { overlays.add(it) }
            }
        }

        return overlays
    }
}
