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
import com.cuelens.app.audio.AudioMixPreRenderer
import com.cuelens.app.audio.VoiceEnhanceAudioProcessor
import com.cuelens.app.audio.VoiceEnhancePolicy
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.EdgeFacePrivacyEngine
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.export.BatchExportLogic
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
        onSuccess: (localPath: String, galleryUri: String?, savedToGallery: Boolean) -> Unit,
        onError: (String) -> Unit
    ) {
        val validClips = clips.filter { clip ->
            val f = File(clip.filePath)
            f.exists() && f.length() > 0L
        }

        if (validClips.isEmpty()) {
            onError("没有可导出的本地视频文件，请先拍摄至少一段素材")
            return
        }

        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "CueLens")
        if (!outDir.exists()) outDir.mkdirs()
        val outFile = File(outDir, BatchExportLogic.buildExportFileName(System.currentTimeMillis(), outputAspectTag))
        if (outFile.exists()) outFile.delete()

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

            mainHandler.post {
                try {
                    val motionsByClip = motionOverlays.groupBy { it.clipId }
                    val cuesByClip = subtitleCues.groupBy { it.clipId }
                    val videoItems = validClips.map { clip ->
                        val file = File(clip.filePath)
                        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.fromFile(file))

                        val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
                        val safeStart = clip.trimStartMs.coerceIn(0L, (clip.durationMs - 500L).coerceAtLeast(0L))
                        val safeEnd = endMs.coerceIn((safeStart + 500L).coerceAtMost(clip.durationMs), clip.durationMs)
                        if (safeStart > 0L || safeEnd < clip.durationMs) {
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
                                trimStartMs = safeStart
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
                        val sourceClipDurMs = (safeEnd - safeStart).coerceAtLeast(500L)
                        if (kbMode != KenBurnsMode.NONE) {
                            val durUs = sourceClipDurMs * 1000f
                            videoEffects.add(MatrixTransformation { presentationTimeUs ->
                                val t = (presentationTimeUs.coerceAtLeast(0L).toFloat() / durUs).coerceIn(0f, 1f)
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

                        // 2) 多画幅统一裁切缩放（9:16 / 16:9 / 3:4）
                        if (aspectRatio != ExportAspectRatio.ORIGINAL && aspectRatio.width > 0 && aspectRatio.height > 0) {
                            videoEffects.add(
                                Presentation.createForWidthAndHeight(
                                    aspectRatio.width,
                                    aspectRatio.height,
                                    Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                                )
                            )
                        }

                        val clipSpeed = clip.speed.coerceIn(0.5f, 2.0f)

                        // 3) 叠层效果（自动路人脱敏 + 字幕 + 动效 + 转场 + AI 角标）放在变速前，确保时间轴精确对齐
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
                            aiDisclosureEnabled = aiDisclosureEnabled
                        )
                        if (overlays.isNotEmpty()) {
                            videoEffects.add(OverlayEffect(ImmutableList.copyOf(overlays)))
                        }

                        // 3.5) 端侧基础降噪(DSP)：仅对含人声/口述且未静音的片段原声挂载零延迟 AudioProcessor
                        //      （纯规则 DSP，非 AI 模型；关闭或片段不含人声时完全不介入，原有导出行为不变）
                        if (VoiceEnhancePolicy.shouldEnhanceOriginalAudio(clip, voiceEnhanceDspEnabled)) {
                            audioProcessors.add(VoiceEnhanceAudioProcessor())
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
                    var finished = false

                    val transformerBuilder = Transformer.Builder(appContext)
                    if (mp4MetadataEntries.isNotEmpty()) {
                        // 通过 Media3 InAppMuxer 的 MetadataProvider 将声明与回执编号写入 MP4 的 moov/udta/meta（mdta 键值）
                        val metadataSnapshot = mp4MetadataEntries.toList()
                        val muxerFactory = InAppMuxer.Factory.Builder()
                            .setMetadataProvider { entries ->
                                metadataSnapshot.forEach { (key, value) ->
                                    if (key.isNotBlank()) {
                                        entries.add(
                                            MdtaMetadataEntry(
                                                key,
                                                value.toByteArray(Charsets.UTF_8),
                                                MdtaMetadataEntry.TYPE_INDICATOR_STRING
                                            )
                                        )
                                    }
                                }
                            }
                            .build()
                        transformerBuilder.setMuxerFactory(muxerFactory)
                    }
                    val transformer = transformerBuilder
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                finished = true
                                auxWavFile?.delete()
                                onProgress(98)
                                ioExecutor.execute {
                                    val (savedToGallery, galleryUri) = GalleryMediaPublisher.publishVideoToGallery(
                                        context = appContext,
                                        sourceMp4 = outFile,
                                        displayTitle = projectTitle,
                                        aspectTag = outputAspectTag
                                    )
                                    mainHandler.post {
                                        onProgress(100)
                                        onSuccess(outFile.absolutePath, galleryUri, savedToGallery)
                                    }
                                }
                            }

                            override fun onError(
                                composition: Composition,
                                exportResult: ExportResult,
                                exportException: ExportException
                            ) {
                                finished = true
                                auxWavFile?.delete()
                                val hint = if (auxWavFile != null) {
                                    "（若该机型不支持多轨混音，可切回「无配乐」并移除音效后重试）"
                                } else ""
                                onError("本地导出失败：${exportException.message ?: exportException.errorCodeName}$hint")
                            }
                        })
                        .build()

                    transformer.start(composition, outFile.absolutePath)

                    val pollTask = object : Runnable {
                        override fun run() {
                            if (finished) return
                            val state = transformer.getProgress(progressHolder)
                            if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                                onProgress(progressHolder.progress.coerceIn(0, 99))
                            }
                            mainHandler.postDelayed(this, 250L)
                        }
                    }
                    mainHandler.postDelayed(pollTask, 250L)
                } catch (e: Exception) {
                    auxWavFile?.delete()
                    onError("初始化 Media3 导出器失败：${e.message ?: "未知错误"}")
                }
            }
        }
    }

    fun resolveBgmResId(track: BgmTrack): Int? = when (track) {
        BgmTrack.NONE -> null
        BgmTrack.CAFE_LOFI -> R.raw.bgm_cafe_lofi
        BgmTrack.CITY_CHILL -> R.raw.bgm_city_chill
        BgmTrack.CAMPUS_UPBEAT -> R.raw.bgm_campus_upbeat
    }

    @OptIn(UnstableApi::class)
    private fun buildOverlaysForClip(
        clip: ClipEntity,
        trimStartMs: Long,
        sourceClipDurMs: Long,
        clipCues: List<SubtitleCueEntity>,
        clipMotions: List<MotionOverlayEntity>,
        passerbyRegions: List<FaceRegion>,
        subtitleStyle: SubtitleStylePreset,
        burnSubtitlesAndBadge: Boolean,
        aiDisclosureEnabled: Boolean
    ): List<TextureOverlay> {
        val overlays = mutableListOf<TextureOverlay>()

        // 0) 路人人脸隐私脱敏（即使关闭字幕烧录仍尊重隐私脱敏开关）
        CanvasOverlayRenderer.createPrivacyBlurOverlay(passerbyRegions)?.let {
            overlays.add(it)
        }

        // 0.5) 片段转场效果（黑场渐显 / 闪白 / 柔光叠化）
        val transition = ClipTransition.fromNameSafe(clip.transitionType)
        CanvasOverlayRenderer.createTransitionOverlay(
            transition = transition,
            sourceClipDurMs = sourceClipDurMs,
            speed = clip.speed
        )?.let { overlays.add(it) }

        if (!burnSubtitlesAndBadge) return overlays

        // 1) 中英双语字幕（优先使用逐句时间轴动态字幕，无多句数据时回退静态单句）
        val timedOverlay = CanvasOverlayRenderer.createTimedBilingualSubtitlesOverlay(
            cues = clipCues,
            trimStartMs = trimStartMs,
            style = subtitleStyle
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
            overlays.add(CanvasOverlayRenderer.createAnimatedMotionCardOverlay(motion))
        }

        // 3) 右上角 AI 辅助声明角标（按帧尺寸等比绘制的小圆角角标，不遮挡片头标题卡与字幕）
        if (aiDisclosureEnabled) {
            overlays.add(CanvasOverlayRenderer.createAiDisclosureBadgeOverlay())
        }

        return overlays
    }
}
