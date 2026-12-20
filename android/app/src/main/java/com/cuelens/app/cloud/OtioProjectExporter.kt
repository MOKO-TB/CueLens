package com.cuelens.app.cloud

import android.content.Context
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.StoryChapter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * OpenTimelineIO (`.otio`) 工业标准工程文件导出器（灵感源自 OpenFilm）：
 * 支持导出至 DaVinci Resolve / Premiere Pro / Final Cut Pro / 剪映等专业 NLE 协作，
 * 保留多轨道结构、裁剪入出点、变速 LinearTimeWarp 与双语字幕 Marker；
 * 可选写入自动章节（Timeline 级 Marker + metadata.chapters），仅作为工程元数据，不改动成片画面。
 */
object OtioProjectExporter {

    private const val RATE_FPS = 30.0

    fun buildOtioJsonString(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        motions: List<MotionOverlayEntity>,
        subtitleCues: List<SubtitleCueEntity>,
        chapters: List<StoryChapter> = emptyList()
    ): String {
        val includedClips = clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        val videoChildren = JSONArray()
        val subtitleTrackChildren = JSONArray()

        val cuesByClip = subtitleCues.groupBy { it.clipId }
        val motionsByClip = motions.groupBy { it.clipId }

        includedClips.forEach { clip ->
            val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs.coerceAtLeast(1000L)
            val durMs = (endMs - clip.trimStartMs).coerceAtLeast(500L)
            val startFrames = msToFrames(clip.trimStartMs)
            val durFrames = msToFrames(durMs)

            val markers = JSONArray()
            motionsByClip[clip.id].orEmpty().forEach { m ->
                markers.put(
                    JSONObject()
                        .put("OTIO_SCHEMA", "Marker.2")
                        .put("name", m.title.ifBlank { m.motionType })
                        .put("color", "BLUE")
                        .put(
                            "marked_range",
                            timeRange(msToFrames(m.startOffsetMs), msToFrames(m.durationMs))
                        )
                        .put(
                            "metadata",
                            JSONObject()
                                .put("motionType", m.motionType)
                                .put("subtitle", m.subtitle)
                        )
                )
            }

            val effects = JSONArray()
            if (kotlin.math.abs(clip.speed - 1.0f) > 0.05f) {
                effects.put(
                    JSONObject()
                        .put("OTIO_SCHEMA", "LinearTimeWarp.1")
                        .put("name", "Speed ${clip.speed}x")
                        .put("effect_name", "LinearTimeWarp")
                        .put("time_scalar", clip.speed.toDouble())
                )
            }

            videoChildren.put(
                JSONObject()
                    .put("OTIO_SCHEMA", "Clip.2")
                    .put("name", clip.shotType + "_" + clip.id)
                    .put("source_range", timeRange(startFrames, durFrames))
                    .put(
                        "media_reference",
                        JSONObject()
                            .put("OTIO_SCHEMA", "ExternalReference.1")
                            .put("target_url", "file://${clip.filePath}")
                            .put("available_range", timeRange(0.0, msToFrames(clip.durationMs.coerceAtLeast(1000L))))
                    )
                    .put("effects", effects)
                    .put("markers", markers)
                    .put(
                        "metadata",
                        JSONObject()
                            .put("cuelens_clip_id", clip.id)
                            .put("transition", clip.transitionType)
                            .put("volume_gain", clip.volumeGain.toDouble())
                            .put("user_locked", clip.userLocked)
                            .put("selection_reason", clip.selectionReason)
                    )
            )

            val clipCues = cuesByClip[clip.id].orEmpty()
            clipCues.forEach { cue ->
                subtitleTrackChildren.put(
                    JSONObject()
                        .put("OTIO_SCHEMA", "Clip.2")
                        .put("name", cue.textZh.ifBlank { cue.textEn }.take(24))
                        .put(
                            "source_range",
                            timeRange(msToFrames(cue.startMs), msToFrames((cue.endMs - cue.startMs).coerceAtLeast(300L)))
                        )
                        .put(
                            "metadata",
                            JSONObject()
                                .put("zh", cue.textZh)
                                .put("en", cue.textEn)
                                .put("clipId", clip.id)
                        )
                )
            }
        }

        val tracks = JSONArray()
            .put(
                JSONObject()
                    .put("OTIO_SCHEMA", "Track.1")
                    .put("name", "V1 - CueLens Main")
                    .put("kind", "Video")
                    .put("children", videoChildren)
            )
        if (subtitleTrackChildren.length() > 0) {
            tracks.put(
                JSONObject()
                    .put("OTIO_SCHEMA", "Track.1")
                    .put("name", "S1 - Bilingual Subtitles")
                    .put("kind", "Audio")
                    .put("children", subtitleTrackChildren)
            )
        }

        // 自动章节：写入 Timeline 级 Marker（专业 NLE 中显示为章节标记）+ metadata.chapters；仅工程元数据，不改动成片画面
        val chapterMarkers = JSONArray()
        val chapterMeta = JSONArray()
        chapters.forEachIndexed { idx, ch ->
            chapterMarkers.put(
                JSONObject()
                    .put("OTIO_SCHEMA", "Marker.2")
                    .put("name", String.format(Locale.US, "%02d %s", idx + 1, ch.title))
                    .put("color", "GREEN")
                    .put("marked_range", timeRange(msToFrames(ch.startMs), msToFrames(ch.durationMs)))
                    .put(
                        "metadata",
                        JSONObject()
                            .put("cuelens_chapter", true)
                            .put("source", ch.source.name)
                            .put("reason", ch.reason)
                    )
            )
            val clipArr = JSONArray()
            ch.clipIds.forEach { clipArr.put(it) }
            chapterMeta.put(
                JSONObject()
                    .put("index", idx + 1)
                    .put("title", ch.title)
                    .put("startMs", ch.startMs)
                    .put("endMs", ch.endMs)
                    .put("source", ch.source.name)
                    .put("clipIds", clipArr)
            )
        }

        val root = JSONObject()
            .put("OTIO_SCHEMA", "Timeline.1")
            .put("name", project.title.ifBlank { "CueLens Project" })
            .put(
                "tracks",
                JSONObject()
                    .put("OTIO_SCHEMA", "Stack.1")
                    .put("name", "tracks")
                    .put("children", tracks)
            )
            .put(
                "metadata",
                JSONObject()
                    .put("generator", "CueLens NLE 0.9.0")
                    .put("colorLut", project.colorLut)
                    .put("aspectRatio", project.aspectRatio)
                    .put("bgmTrack", project.bgmTrack)
                    .put("sharingScope", project.sharingScope)
                    .put("isDemoData", project.isDemoData)
                    .put("chapterCount", chapters.size)
                    .put("chapters", chapterMeta)
            )
        if (chapterMarkers.length() > 0) {
            root.put("markers", chapterMarkers)
        }
        return root.toString(2)
    }

    fun exportToFile(
        context: Context,
        project: ProjectEntity,
        clips: List<ClipEntity>,
        motions: List<MotionOverlayEntity>,
        subtitleCues: List<SubtitleCueEntity>,
        chapters: List<StoryChapter> = emptyList()
    ): File {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports").apply {
            if (!exists()) mkdirs()
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeName = project.title.replace(Regex("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]"), "_").take(24)
            .ifBlank { "cuelens" }
        val file = File(dir, "${safeName}_$stamp.otio")
        file.writeText(buildOtioJsonString(project, clips, motions, subtitleCues, chapters), Charsets.UTF_8)
        return file
    }

    private fun msToFrames(ms: Long): Double = (ms.coerceAtLeast(0L) / 1000.0) * RATE_FPS

    private fun timeRange(startFrames: Double, durationFrames: Double): JSONObject {
        return JSONObject()
            .put("OTIO_SCHEMA", "TimeRange.1")
            .put(
                "start_time",
                JSONObject()
                    .put("OTIO_SCHEMA", "RationalTime.1")
                    .put("value", startFrames)
                    .put("rate", RATE_FPS)
            )
            .put(
                "duration",
                JSONObject()
                    .put("OTIO_SCHEMA", "RationalTime.1")
                    .put("value", durationFrames)
                    .put("rate", RATE_FPS)
            )
    }
}
