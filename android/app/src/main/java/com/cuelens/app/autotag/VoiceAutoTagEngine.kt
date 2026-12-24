package com.cuelens.app.autotag

import com.cuelens.app.model.ShotType

/**
 * 语音「一句话自动打标签」解析结果（纯 Kotlin 确定性规则槽位抽取，非 AI 生成）。
 *
 * 例如：
 * - "这是招牌菜特写，一定要留" -> shotType=CLOSE_UP, lockSuggested=true, tags=["必选", "美食/招牌"]
 * - "门口大景很稳，别删，放开场" -> shotType=WIDE, lockSuggested=true, roleHint="开场"
 */
data class VoiceAutoTagResult(
    val rawText: String,
    val detectedShotType: ShotType? = null,
    val lockSuggested: Boolean = false,
    val excludeSuggested: Boolean = false,
    val roleHint: String = "",
    val tags: List<String> = emptyList(),
    val summaryLabel: String = "",
    val formattedNote: String = rawText
) {
    val hasAnyTag: Boolean
        get() = detectedShotType != null || lockSuggested || excludeSuggested || roleHint.isNotBlank() || tags.isNotEmpty()
}

/**
 * 纯 Kotlin 规则槽位抽取器：从口语场记一句话中提取景别、锁定/废弃意向、叙事位置与主题标签。
 */
object VoiceAutoTagEngine {

    private val closeUpKeywords = listOf("特写", "近景", "拉近", "细节", "局部", "微距")
    private val wideKeywords = listOf("全景", "大景", "远景", "广角", "全貌", "外观")
    private val mediumKeywords = listOf("中景", "半身", "桌面", "人物", "互动", "体验")
    private val transitionKeywords = listOf("转场", "过场", "推门", "空镜", "走路", "进店", "衔接")
    private val environmentKeywords = listOf("环境", "氛围", "装修", "门头", "街景", "夜景", "室内")

    private val lockKeywords = listOf("一定要留", "必留", "必选", "别删", "锁定", "保留", "最好", "很稳", "超赞", "重点")
    private val excludeKeywords = listOf("不要了", "废片", "删掉", "拍糊", "手抖", "剔除", "重拍")

    private val rolePatterns = listOf(
        "开场" to listOf("开场", "片头", "开头", "第一镜"),
        "高潮" to listOf("高潮", "亮点", "招牌", "重头戏", "主角"),
        "结尾" to listOf("结尾", "收尾", "片尾", "最后一镜", "总结")
    )

    private val topicPatterns = listOf(
        "美食" to listOf("招牌", "咖啡", "拿铁", "甜品", "面", "饭", "菜", "探店", "好吃"),
        "风景" to listOf("夕阳", "晚霞", "海边", "山", "湖", "蓝天", "光影", "落日"),
        "人物" to listOf("朋友", "合影", "笑", "同学", "老师", "采访", "出镜"),
        "打卡" to listOf("地标", "打卡", "牌匾", "路牌", "门票", "展品")
    )

    fun parse(utterance: String): VoiceAutoTagResult {
        val clean = utterance
            .replace(Regex("\\[打标·[^\\]]+\\]"), "")
            .trim()
        if (clean.isEmpty()) {
            return VoiceAutoTagResult(rawText = "")
        }

        val shotType = when {
            closeUpKeywords.any { clean.contains(it) } -> ShotType.CLOSE_UP
            transitionKeywords.any { clean.contains(it) } -> ShotType.TRANSITION
            wideKeywords.any { clean.contains(it) } || environmentKeywords.any { clean.contains(it) } -> ShotType.WIDE
            mediumKeywords.any { clean.contains(it) } -> ShotType.MEDIUM
            else -> null
        }

        val exclude = excludeKeywords.any { clean.contains(it) }
        val lock = !exclude && lockKeywords.any { clean.contains(it) }

        val roleHint = rolePatterns.firstOrNull { (_, kws) -> kws.any { clean.contains(it) } }?.first.orEmpty()
        val tags = buildList {
            if (lock) add("必选")
            if (exclude) add("待剔除")
            if (roleHint.isNotBlank()) add(roleHint)
            topicPatterns.forEach { (label, kws) ->
                if (kws.any { clean.contains(it) }) add(label)
            }
        }.distinct()

        val labelParts = buildList {
            shotType?.let { add(it.label) }
            addAll(tags)
        }
        val summaryLabel = labelParts.joinToString("·")
        val formattedNote = if (summaryLabel.isNotBlank()) {
            "$clean [打标·$summaryLabel]"
        } else {
            clean
        }

        return VoiceAutoTagResult(
            rawText = clean,
            detectedShotType = shotType,
            lockSuggested = lock,
            excludeSuggested = exclude,
            roleHint = roleHint,
            tags = tags,
            summaryLabel = summaryLabel,
            formattedNote = formattedNote
        )
    }
}
