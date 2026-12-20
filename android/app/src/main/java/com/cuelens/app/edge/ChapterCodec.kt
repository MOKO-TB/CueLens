package com.cuelens.app.edge

import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.StoryChapter
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** 章节持久化数据的解码结果（章节列表 + 生成时的引擎标注）。 */
data class ChapterDecodeResult(
    val chapters: List<StoryChapter>,
    val engineLabel: String,
    val isCloudRefined: Boolean,
    val updatedAtMs: Long
) {
    companion object {
        val EMPTY = ChapterDecodeResult(emptyList(), "", false, 0L)
    }
}

/**
 * 章节 JSON 编解码与「章节时间戳文本」构建（纯 Kotlin，JVM 可测）。
 *
 * 持久化格式：`{"v":1,"engineLabel":"…","isCloudRefined":false,"updatedAt":0,"chapters":[{id,title,startMs,endMs,clipIds,source,reason}]}`
 */
object ChapterCodec {

    const val FORMAT_VERSION = 1

    fun encode(chapters: List<StoryChapter>, engineLabel: String = "", isCloudRefined: Boolean = false): String {
        val arr = JSONArray()
        chapters.forEach { ch ->
            val clipArr = JSONArray()
            ch.clipIds.forEach { clipArr.put(it) }
            arr.put(
                JSONObject()
                    .put("id", ch.id)
                    .put("title", ch.title)
                    .put("startMs", ch.startMs)
                    .put("endMs", ch.endMs)
                    .put("clipIds", clipArr)
                    .put("source", ch.source.name)
                    .put("reason", ch.reason)
            )
        }
        return JSONObject()
            .put("v", FORMAT_VERSION)
            .put("engineLabel", engineLabel)
            .put("isCloudRefined", isCloudRefined)
            .put("updatedAt", System.currentTimeMillis())
            .put("chapters", arr)
            .toString()
    }

    /** 容错解码：整体非法 → 空；单条非法（缺字段 / 起止倒置）→ 跳过该条。 */
    fun decode(raw: String?): ChapterDecodeResult {
        if (raw.isNullOrBlank()) return ChapterDecodeResult.EMPTY
        return try {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("chapters") ?: JSONArray()
            val list = mutableListOf<StoryChapter>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val start = item.optLong("startMs", -1L)
                val end = item.optLong("endMs", -1L)
                val id = item.optString("id", "")
                if (start < 0L || end <= start || id.isBlank()) continue
                val clipArr = item.optJSONArray("clipIds")
                val clipIds = mutableListOf<Long>()
                if (clipArr != null) {
                    for (j in 0 until clipArr.length()) {
                        val v = clipArr.optLong(j, Long.MIN_VALUE)
                        if (v != Long.MIN_VALUE) clipIds += v
                    }
                }
                list += StoryChapter(
                    id = id,
                    title = item.optString("title", "").trim(),
                    startMs = start,
                    endMs = end,
                    clipIds = clipIds,
                    source = ChapterSource.fromNameSafe(item.optString("source", "")),
                    reason = item.optString("reason", "")
                )
            }
            ChapterDecodeResult(
                chapters = list.sortedBy { it.startMs },
                engineLabel = root.optString("engineLabel", ""),
                isCloudRefined = root.optBoolean("isCloudRefined", false),
                updatedAtMs = root.optLong("updatedAt", 0L)
            )
        } catch (_: Exception) {
            ChapterDecodeResult.EMPTY
        }
    }

    /** 「mm:ss」（不足 1 小时）或「h:mm:ss」。 */
    fun formatTimestamp(ms: Long): String {
        val total = (ms.coerceAtLeast(0L) + 500L) / 1000L
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    /** 单行「00:00–00:07 标题」。 */
    fun timestampLine(chapter: StoryChapter, index: Int? = null): String {
        val prefix = index?.let { String.format(Locale.US, "%02d ", it + 1) } ?: ""
        return "$prefix${formatTimestamp(chapter.startMs)}–${formatTimestamp(chapter.endMs)} ${chapter.title}"
    }

    /** 发布文案 / 导出说明使用的章节时间戳行。 */
    fun timestampLines(chapters: List<StoryChapter>): List<String> =
        chapters.mapIndexed { idx, ch -> timestampLine(ch, idx) }

    /**
     * 「章节时间戳文本」全文：标题、来源标注、逐章起止与切分依据、规则说明；
     * [isDemoData] 为 true 时明确标注演示数据。
     */
    fun buildTimestampText(
        projectTitle: String,
        chapters: List<StoryChapter>,
        engineLabel: String,
        isDemoData: Boolean
    ): String = buildString {
        appendLine("【CueLens 随拍场记 · 章节时间戳】")
        appendLine("作品：$projectTitle${if (isDemoData) "（演示数据，非真实拍摄）" else ""}")
        appendLine("章节数：${chapters.size}")
        appendLine("来源：${sourceSummary(chapters, engineLabel)}")
        appendLine()
        appendLine("章节时间戳（可直接粘贴到视频简介）：")
        chapters.forEachIndexed { idx, ch -> appendLine(timestampLine(ch, idx)) }
        appendLine()
        appendLine("切分依据：")
        chapters.forEachIndexed { idx, ch -> appendLine("${idx + 1}. ${ch.title} —— ${ch.reason.ifBlank { "未标注" }}") }
        appendLine()
        appendLine("规则说明：章节边界由端侧确定性规则按时间线片段顺序、镜头槽位 / 景别、口述场记与字幕切分（3–6 章），")
        appendLine("小标题仅使用片段自带的槽位标题、口述原话、字幕与已核对事实，不编造信息；")
        appendLine("配置云端 Key 并主动点击「云端优化标题」时仅上传章节标题与上述文本（不含画面），失败自动回退端侧标题。")
        appendLine("章节仅用于导航、文案与工程元数据，不改动成片画面。")
    }.trimEnd() + "\n"

    /** 来源汇总：「端侧规则（离线）」/「云端优化标题（模型）+ 手动编辑」等。 */
    fun sourceSummary(chapters: List<StoryChapter>, engineLabel: String): String {
        if (chapters.isEmpty()) return "无章节"
        val sources = chapters.map { it.source }.distinct()
        val parts = sources.map { src ->
            val n = chapters.count { it.source == src }
            if (sources.size == 1) src.label else "${src.label} ×$n"
        }
        val engine = engineLabel.ifBlank { ChapterPlannerEngine.ENGINE_LABEL }
        return "$engine · ${parts.joinToString("、")}"
    }
}
