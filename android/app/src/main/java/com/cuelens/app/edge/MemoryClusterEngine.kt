package com.cuelens.app.edge

import com.cuelens.app.audio.AudioBeatDetector
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.MemoryCluster
import com.cuelens.app.model.ShotType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 相册 AI 记忆线索聚类与命中文案时间戳定位引擎（纯 Kotlin，支持 JVM 单测）。
 */
object MemoryClusterEngine {

    fun discoverMemoryClusters(allClips: List<ClipEntity>): List<MemoryCluster> {
        if (allClips.isEmpty()) return emptyList()
        val clusters = mutableListOf<MemoryCluster>()

        val foodClips = allClips.filter {
            it.visualTags.contains("美食") || it.voiceNote.contains("吃") || it.voiceNote.contains("咖啡") ||
                it.voiceNote.contains("店") || it.voiceNote.contains("元") || it.voiceNote.contains("块")
        }
        if (foodClips.size >= 2) {
            clusters.add(
                buildCluster(
                    id = "cluster_food",
                    title = "城市探店与美食发现 (${foodClips.size}段)",
                    themePrompt = "整理近期探店体验、美食特写与真实价格点评",
                    tagSummary = "探店 · 美食 · 真实体验",
                    clips = foodClips
                )
            )
        }

        val outdoorClips = allClips.filter {
            it.visualTags.contains("晴空") || it.visualTags.contains("日落") ||
                it.visualTags.contains("绿植") || it.shotType == ShotType.WIDE.name
        }
        if (outdoorClips.size >= 2) {
            clusters.add(
                buildCluster(
                    id = "cluster_travel",
                    title = "晴空漫游与远景记录 (${outdoorClips.size}段)",
                    themePrompt = "串联户外风景、街道漫步与个人旅途见闻",
                    tagSummary = "漫游 · 风景 · 治愈日记",
                    clips = outdoorClips
                )
            )
        }

        val nightClips = allClips.filter {
            it.visualTags.contains("夜景") || it.visualTags.contains("暗调")
        }
        if (nightClips.size >= 2) {
            clusters.add(
                buildCluster(
                    id = "cluster_night",
                    title = "夜色霓虹与氛围时刻 (${nightClips.size}段)",
                    themePrompt = "回顾夜晚灯光、街头霓虹与情绪瞬间",
                    tagSummary = "夜景 · 霓虹 · 情绪氛围",
                    clips = nightClips
                )
            )
        }

        val peopleClips = allClips.filter {
            it.visualTags.contains("人像") ||
                it.shotType == ShotType.INTERACTION.name ||
                it.shotType == ShotType.TALKING.name ||
                it.voiceNote.isNotBlank()
        }
        if (peopleClips.size >= 2) {
            clusters.add(
                buildCluster(
                    id = "cluster_people",
                    title = "人物互动与现场口述 (${peopleClips.size}段)",
                    themePrompt = "汇聚同伴互动瞬间与当时的真实吐槽感受",
                    tagSummary = "互动 · 青春 · 原声回忆",
                    clips = peopleClips
                )
            )
        }

        if (clusters.isEmpty() && allClips.size >= 2) {
            val highQuality = allClips
                .sortedByDescending { it.sharpnessScore + it.stabilityScore }
                .take(6)
            clusters.add(
                buildCluster(
                    id = "cluster_highlights",
                    title = "近期高质精选回顾 (${highQuality.size}段)",
                    themePrompt = "将近期高画质生活碎片梳理成阶段影像日记",
                    tagSummary = "精选 · 生活记录",
                    clips = highQuality
                )
            )
        }
        return clusters
    }

    fun buildCustomThemeDiary(themeQuery: String, allClips: List<ClipEntity>): MemoryCluster? {
        val clean = themeQuery.trim()
        if (clean.isEmpty() || allClips.isEmpty()) return null

        val ranked = allClips
            .map { c -> c to EdgeVisualSemanticEngine.scoreQueryMatch(clean, c) }
            .sortedByDescending { it.second }

        val matched = ranked.filter { it.second >= 0.25f }.map { it.first }
        val chosen = if (matched.isNotEmpty()) {
            matched.take(8)
        } else {
            // 若用户搜抽象主题（如“大学里的第一次”），优选含口述或高画质代表片段组建回顾日记
            allClips.sortedByDescending {
                (if (it.voiceNote.isNotBlank()) 35 else 0) + it.sharpnessScore + it.stabilityScore
            }.take(5)
        }.sortedBy { it.capturedAt }

        if (chosen.isEmpty()) return null
        return buildCluster(
            id = "custom_${clean.hashCode()}",
            title = "主题日记 · ${clean.take(14)}",
            themePrompt = "围绕「$clean」串联相关素材生成可编辑阶段回顾短片",
            tagSummary = "主题回顾 · ${chosen.size}段关联素材",
            clips = chosen
        )
    }

    /**
     * 定位搜索词在视频片段中命中的具体时间戳（毫秒），方便用户打开详情直接核对。
     */
    fun estimateMatchedMomentMs(
        query: String,
        clip: ClipEntity,
        cues: List<SubtitleCueEntity>
    ): Long {
        val q = query.trim().lowercase(Locale.getDefault())
        if (q.isNotEmpty()) {
            val matchedCue = cues.firstOrNull { cue ->
                cue.clipId == clip.id &&
                    (cue.textZh.lowercase(Locale.getDefault()).contains(q) ||
                        cue.textEn.lowercase(Locale.getDefault()).contains(q))
            }
            if (matchedCue != null) {
                return matchedCue.startMs.coerceIn(0L, clip.durationMs.coerceAtLeast(1L))
            }
        }
        val bookmarks = AudioBeatDetector.decodeLongListJson(clip.bookmarksJson)
        if (bookmarks.isNotEmpty()) {
            return bookmarks.first().coerceIn(0L, clip.durationMs.coerceAtLeast(1L))
        }
        val safeStart = clip.trimStartMs.coerceAtLeast(0L)
        val safeEnd = (if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs).coerceAtLeast(safeStart + 300L)
        return (safeStart + (safeEnd - safeStart) / 3L).coerceIn(0L, clip.durationMs.coerceAtLeast(1L))
    }

    private fun buildCluster(
        id: String,
        title: String,
        themePrompt: String,
        tagSummary: String,
        clips: List<ClipEntity>
    ): MemoryCluster {
        val sorted = clips.sortedBy { it.capturedAt }
        val fmt = SimpleDateFormat("MM/dd", Locale.getDefault())
        val firstDate = fmt.format(Date(sorted.first().capturedAt))
        val lastDate = fmt.format(Date(sorted.last().capturedAt))
        val dateLabel = if (firstDate == lastDate) firstDate else "$firstDate ~ $lastDate"
        val cover = sorted.firstOrNull { it.thumbnailPath.isNotBlank() }?.thumbnailPath.orEmpty()
        return MemoryCluster(
            id = id,
            title = title,
            themePrompt = themePrompt,
            tagSummary = tagSummary,
            clipIds = sorted.map { it.id },
            coverThumbPath = cover,
            dateRangeLabel = dateLabel
        )
    }
}
