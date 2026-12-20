package com.cuelens.app.cloud

import android.content.Context
import android.os.Environment
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import java.io.File
import java.util.Locale

/**
 * 标准 .SRT / .ASS 中英双语字幕外挂文件导出器（支持逐句时间轴多条目与片段裁剪时间换算）。
 */
object SubtitleExporter {

    private data class ExportCueItem(
        val startMs: Long,
        val endMs: Long,
        val zh: String,
        val en: String
    )

    private fun flattenTimelineCues(
        clips: List<ClipEntity>,
        subtitleCues: List<SubtitleCueEntity>
    ): List<ExportCueItem> {
        val included = clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
        val cuesByClip = subtitleCues.groupBy { it.clipId }
        val result = mutableListOf<ExportCueItem>()
        var timelineMs = 0L

        included.forEach { clip ->
            val rawEnd = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
            val safeStart = clip.trimStartMs.coerceIn(0L, (clip.durationMs - 500L).coerceAtLeast(0L))
            val safeEnd = rawEnd.coerceIn((safeStart + 500L).coerceAtMost(clip.durationMs), clip.durationMs)
            val dur = (safeEnd - safeStart).coerceAtLeast(500L)

            val clipCues = cuesByClip[clip.id].orEmpty()
                .filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
                .sortedBy { it.startMs }

            if (clipCues.isNotEmpty()) {
                clipCues.forEach { cue ->
                    val clampedStart = cue.startMs.coerceIn(safeStart, safeEnd)
                    val clampedEnd = cue.endMs.coerceIn(clampedStart, safeEnd)
                    if (clampedEnd > clampedStart) {
                        result.add(
                            ExportCueItem(
                                startMs = timelineMs + (clampedStart - safeStart),
                                endMs = timelineMs + (clampedEnd - safeStart),
                                zh = cue.textZh.trim(),
                                en = cue.textEn.trim()
                            )
                        )
                    }
                }
            } else {
                val zh = clip.subtitleDraft.trim()
                val en = clip.subtitleEn.trim()
                if (zh.isNotEmpty() || en.isNotEmpty()) {
                    result.add(
                        ExportCueItem(
                            startMs = timelineMs,
                            endMs = timelineMs + dur,
                            zh = zh,
                            en = en
                        )
                    )
                }
            }
            timelineMs += dur
        }
        return result
    }

    fun generateSrt(
        clips: List<ClipEntity>,
        subtitleCues: List<SubtitleCueEntity> = emptyList()
    ): String {
        val items = flattenTimelineCues(clips, subtitleCues)
        val sb = StringBuilder()
        var seq = 1

        items.forEach { item ->
            sb.append(seq++).append('\n')
            sb.append(formatSrtTime(item.startMs)).append(" --> ").append(formatSrtTime(item.endMs)).append('\n')
            if (item.zh.isNotEmpty()) sb.append(item.zh).append('\n')
            if (item.en.isNotEmpty()) sb.append(item.en).append('\n')
            sb.append('\n')
        }
        return sb.toString().trimEnd() + "\n"
    }

    fun generateAss(
        clips: List<ClipEntity>,
        projectTitle: String = "CueLens Export",
        subtitleCues: List<SubtitleCueEntity> = emptyList()
    ): String {
        val items = flattenTimelineCues(clips, subtitleCues)
        val sb = StringBuilder()
        sb.appendLine("[Script Info]")
        sb.appendLine("Title: $projectTitle")
        sb.appendLine("ScriptType: v4.00+")
        sb.appendLine("PlayResX: 1920")
        sb.appendLine("PlayResY: 1080")
        sb.appendLine()
        sb.appendLine("[V4+ Styles]")
        sb.appendLine("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding")
        sb.appendLine("Style: CueBilingual,PingFang SC,48,&H00FFFFFF,&H00D6DCE8,&H00111318,&H80111318,-1,0,0,0,100,100,0,0,1,2,1,2,40,40,48,1")
        sb.appendLine()
        sb.appendLine("[Events]")
        sb.appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")

        items.forEach { item ->
            val combined = when {
                item.zh.isNotEmpty() && item.en.isNotEmpty() -> "${item.zh}\\N{\\fs32&H00D6DCE8}${item.en}"
                item.zh.isNotEmpty() -> item.zh
                else -> item.en
            }
            sb.appendLine(
                "Dialogue: 0,${formatAssTime(item.startMs)},${formatAssTime(item.endMs)},CueBilingual,,0,0,0,,$combined"
            )
        }
        return sb.toString()
    }

    fun exportSubtitleFile(
        context: Context,
        projectTitle: String,
        clips: List<ClipEntity>,
        format: String,
        subtitleCues: List<SubtitleCueEntity> = emptyList()
    ): File {
        val ext = if (format.equals("ass", ignoreCase = true)) "ass" else "srt"
        val content = if (ext == "ass") {
            generateAss(clips, projectTitle, subtitleCues)
        } else {
            generateSrt(clips, subtitleCues)
        }
        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "CueLens")
        if (!outDir.exists()) outDir.mkdirs()
        val file = File(outDir, "cuelens_subtitles_${System.currentTimeMillis()}.$ext")
        file.writeText(content, Charsets.UTF_8)
        return file
    }

    private fun formatSrtTime(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val hh = clamped / 3_600_000L
        val mm = (clamped % 3_600_000L) / 60_000L
        val ss = (clamped % 60_000L) / 1000L
        val mmm = clamped % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hh, mm, ss, mmm)
    }

    private fun formatAssTime(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val h = clamped / 3_600_000L
        val mm = (clamped % 3_600_000L) / 60_000L
        val ss = (clamped % 60_000L) / 1000L
        val cs = (clamped % 1000L) / 10L
        return String.format(Locale.US, "%d:%02d:%02d.%02d", h, mm, ss, cs)
    }
}
