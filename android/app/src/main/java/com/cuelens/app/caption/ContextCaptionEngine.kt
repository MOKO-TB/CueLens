package com.cuelens.app.caption

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity

/**
 * 杂志风双语关键词注脚卡候选（零幻觉：仅来源于已核对事实 FactCheckEntity 或真实双语字幕/口述）。
 */
data class ContextCaptionCandidate(
    val id: String,
    val clipId: Long,
    val titleZh: String,
    val subtitleEn: String,
    val sourceLabel: String,
    val accentHex: String
)

/**
 * 双语关键词注脚卡抽取器（纯 Kotlin 确定性规则，非 AI 生成，零幻觉）。
 */
object ContextCaptionEngine {

    // 常见高频探店/旅行实体的保守静态对照表（仅在文本真实命中时映射，绝不凭空编造价格/店名）
    private val glossary = listOf(
        "桂花拿铁" to "Osmanthus Latte",
        "拿铁" to "Caffè Latte",
        "美式" to "Americano",
        "手冲" to "Pour-Over Coffee",
        "抹茶" to "Matcha",
        "提拉米苏" to "Tiramisu",
        "可颂" to "Croissant",
        "日落" to "Golden Sunset",
        "夕阳" to "Evening Glow",
        "海边" to "Seaside View",
        "咖啡馆" to "Coffee House",
        "街角" to "Street Corner",
        "夜景" to "Night Cityscape",
        "校园" to "Campus Walk",
        "图书馆" to "Library",
        "博物馆" to "Museum",
        "老街" to "Old Town",
        "集市" to "Local Market",
        "樱花" to "Sakura",
        "展览" to "Exhibition"
    )

    private val accentPalette = listOf("#2563EB", "#0F766E", "#B45309")

    fun extractCandidates(
        facts: List<FactCheckEntity>,
        clips: List<ClipEntity>,
        maxCount: Int = 3
    ): List<ContextCaptionCandidate> {
        val activeClips = clips.filter { it.includeInEdit }.ifEmpty { clips }
        if (activeClips.isEmpty()) return emptyList()
        val firstClipId = activeClips.first().id

        val out = mutableListOf<ContextCaptionCandidate>()
        val usedTitles = mutableSetOf<String>()

        // 1) 优先取已核对的事实（FactCheckEntity.verified == true）
        facts.filter { it.verified && it.valueText.isNotBlank() }.forEachIndexed { idx, fact ->
            if (out.size >= maxCount) return@forEachIndexed
            val title = fact.valueText.trim().take(18)
            if (!usedTitles.add(title)) return@forEachIndexed
            val enHint = matchGlossary(title) ?: fact.category.ifBlank { "VERIFIED NOTE" }
            out.add(
                ContextCaptionCandidate(
                    id = "fact_${fact.id}",
                    clipId = fact.sourceClipId ?: firstClipId,
                    titleZh = title,
                    subtitleEn = enHint.uppercase(),
                    sourceLabel = "已核对事实",
                    accentHex = accentPalette[idx % accentPalette.size]
                )
            )
        }

        // 2) 从真实字幕或口述中命中词表（严格保证零幻觉）
        if (out.size < maxCount) {
            for (clip in activeClips) {
                if (out.size >= maxCount) break
                val text = listOf(clip.subtitleDraft, clip.voiceNote, clip.locationHint)
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                if (text.isBlank()) continue
                for ((zh, en) in glossary) {
                    if (out.size >= maxCount) break
                    if (text.contains(zh) && usedTitles.add(zh)) {
                        val subEn = clip.subtitleEn.trim().takeIf { it.isNotBlank() && it.length <= 28 } ?: en
                        out.add(
                            ContextCaptionCandidate(
                                id = "gloss_${clip.id}_$zh",
                                clipId = clip.id,
                                titleZh = zh,
                                subtitleEn = subEn,
                                sourceLabel = "口述关键词",
                                accentHex = accentPalette[out.size % accentPalette.size]
                            )
                        )
                    }
                }
            }
        }

        return out
    }

    private fun matchGlossary(text: String): String? {
        return glossary.firstOrNull { (zh, _) -> text.contains(zh) }?.second
    }
}
