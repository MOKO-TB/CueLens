package com.cuelens.app.cloud

import android.media.MediaCodec
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.container.Mp4OrientationData
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.Mp4Utils
import androidx.media3.muxer.Muxer
import androidx.media3.muxer.Muxer.MuxerException
import com.google.common.collect.ImmutableList
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * P01 · 导出封装器工厂（Media3 InApp 封装，保留末帧显示时长与 mdta 元数据）。
 *
 * 背景：Media3 1.4.1 默认封装（FrameworkMuxer / Android MediaMuxer）与 InAppMuxer 默认的
 * LAST_FRAME_DURATION_BEHAVIOR_INSERT_SHORT_FRAME 会把 MP4 最后一个视频样本的 stts 时长写为 0；
 * 播放器/ffprobe 只能退回按 r_frame_rate（如 1/30 s）估计。若成片最后一段是 VFR/低帧率素材
 * （旧 S06 A/D 组末尾的 640×360 演示片段，源末帧显示 85 ms），画面实际显示结束时间会被截短约 52 ms。
 *
 * 这里复用 Media3 的 [Mp4Muxer] 并把末帧行为设为 DUPLICATE_PREV_DURATION（末帧沿用前一帧间隔，
 * 对源 VFR 末帧即 85 ms；对 CFR 即 33 ms，与原口径一致），同时保持与 InAppMuxer 相同的
 * 旋转元数据与 mdta 文本键值写入（创作回执 / AI 声明），不改变封装品牌与元数据格式。
 */
@OptIn(UnstableApi::class)
internal object ExportMuxerFactory {

    private val SUPPORTED_VIDEO_MIME_TYPES: ImmutableList<String> =
        ImmutableList.of(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H265, MimeTypes.VIDEO_AV1)
    private val SUPPORTED_AUDIO_MIME_TYPES: ImmutableList<String> =
        ImmutableList.of(MimeTypes.AUDIO_AAC)

    /** 创建本次导出的封装器工厂；[metadataEntries] 为写入 moov/udta/meta 的 mdta 键值。 */
    fun create(metadataEntries: List<Pair<String, String>>): Muxer.Factory =
        LastFrameAwareMuxerFactory(metadataEntries.toList())

    private class LastFrameAwareMuxerFactory(
        private val metadataEntries: List<Pair<String, String>>
    ) : Muxer.Factory {

        override fun create(path: String): Muxer {
            val outputStream = try {
                FileOutputStream(path)
            } catch (e: FileNotFoundException) {
                throw MuxerException("Error creating file output stream", e)
            }
            val mp4Muxer = Mp4Muxer.Builder(outputStream)
                .setLastFrameDurationBehavior(Mp4Muxer.LAST_FRAME_DURATION_BEHAVIOR_DUPLICATE_PREV_DURATION)
                .build()
            return LastFrameAwareMuxer(mp4Muxer, metadataEntries)
        }

        override fun getSupportedSampleMimeTypes(trackType: Int): ImmutableList<String> = when (trackType) {
            C.TRACK_TYPE_VIDEO -> SUPPORTED_VIDEO_MIME_TYPES
            C.TRACK_TYPE_AUDIO -> SUPPORTED_AUDIO_MIME_TYPES
            else -> ImmutableList.of()
        }
    }

    /** 与 Media3 InAppMuxer 等价：写入旋转元数据、收集受支持的 mdta 条目，关闭前写入 Mp4Muxer。 */
    private class LastFrameAwareMuxer(
        private val muxer: Mp4Muxer,
        private val fixedMetadataEntries: List<Pair<String, String>>
    ) : Muxer {

        private val metadataEntries = LinkedHashSet<Metadata.Entry>()

        override fun addTrack(format: Format): Muxer.TrackToken {
            val token = muxer.addTrack(format)
            if (MimeTypes.isVideo(format.sampleMimeType)) {
                muxer.addMetadataEntry(Mp4OrientationData(format.rotationDegrees))
            }
            return token
        }

        override fun writeSampleData(
            trackToken: Muxer.TrackToken,
            sampleData: ByteBuffer,
            bufferInfo: MediaCodec.BufferInfo
        ) {
            muxer.writeSampleData(trackToken, sampleData, bufferInfo)
        }

        override fun addMetadataEntry(entry: Metadata.Entry) {
            if (Mp4Utils.isMetadataSupported(entry)) metadataEntries.add(entry)
        }

        override fun close() {
            val merged = LinkedHashSet(metadataEntries)
            for ((key, value) in fixedMetadataEntries) {
                if (key.isNotBlank()) {
                    merged.add(
                        MdtaMetadataEntry(
                            key,
                            value.toByteArray(Charsets.UTF_8),
                            MdtaMetadataEntry.TYPE_INDICATOR_STRING
                        )
                    )
                }
            }
            metadataEntries.clear()
            metadataEntries.addAll(merged)
            for (entry in metadataEntries) {
                muxer.addMetadataEntry(entry)
            }
            muxer.close()
        }
    }
}
