package com.cuelens.app.cloud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import com.cuelens.app.edge.vision.EdgeVisionAndroidLoader
import com.cuelens.app.model.CoverCandidate
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.PublishCopyPack
import com.cuelens.app.model.PublishPlatform
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.model.VlmConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 防幻觉“封面 + 平台发布文案包”生成器：
 * - 封面候选帧按端侧美学评分 + 清晰度自动筛选；
 * - 文案严格基于「事实核对卡」中用户已勾选确认的店名/价格/地点生成，杜绝 AI 编造虚假信息。
 */
object PublishPackGenerator {

    fun extractCoverCandidates(
        context: Context,
        clips: List<ClipEntity>,
        maxCount: Int = 3
    ): List<CoverCandidate> {
        val active = clips.filter { it.includeInEdit && File(it.filePath).exists() }
        if (active.isEmpty()) return emptyList()

        val coverDir = File(context.cacheDir, "covers").apply { if (!exists()) mkdirs() }
        val visionRouter = EdgeVisionAndroidLoader.from(context)
        val scored = mutableListOf<Pair<CoverCandidate, Int>>()

        active.take(6).forEach { clip ->
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(clip.filePath)
                val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
                val startMs = clip.trimStartMs.coerceIn(0L, (clip.durationMs - 400L).coerceAtLeast(0L))
                val span = (endMs - startMs).coerceAtLeast(400L)
                val probeTimes = listOf(
                    startMs + span / 4L,
                    startMs + span / 2L,
                    startMs + (span * 3L) / 4L
                )
                probeTimes.forEachIndexed { idx, tMs ->
                    val bmp = retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: return@forEachIndexed
                    val profile = EdgeVisualSemanticEngine.extractVisualProfileFromBitmap(bmp, visionRouter)
                    val combinedScore = ((profile.aestheticScore * 0.65f) + (clip.sharpnessScore * 0.35f)).toInt()
                    val outFile = File(coverDir, "cand_${clip.id}_${idx}_${System.currentTimeMillis()}.jpg")
                    FileOutputStream(outFile).use { fos ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                    }
                    bmp.recycle()
                    scored.add(
                        CoverCandidate(
                            filePath = outFile.absolutePath,
                            score = combinedScore,
                            timestampMs = tMs,
                            clipId = clip.id
                        ) to combinedScore
                    )
                }
            } catch (_: Exception) {
                // 单段抽帧失败不阻断其余候选
            } finally {
                runCatching { retriever.release() }
            }
        }

        val top = scored.sortedByDescending { it.second }.take(maxCount)
        val keepPaths = top.map { it.first.filePath }.toSet()
        scored.forEach { (cand, _) ->
            if (cand.filePath !in keepPaths) {
                runCatching { File(cand.filePath).delete() }
            }
        }
        return top.map { it.first }
    }

    fun renderCoverWithTitle(
        sourcePath: String,
        title: String,
        subtitle: String = "",
        badge: String = "CueLens 随拍场记"
    ): Bitmap? {
        val raw = runCatching { BitmapFactory.decodeFile(sourcePath) }.getOrNull() ?: return null
        val mutable = raw.copy(Bitmap.Config.ARGB_8888, true)
        if (raw !== mutable) raw.recycle()
        val canvas = Canvas(mutable)
        val w = mutable.width.toFloat()
        val h = mutable.height.toFloat()

        // 底部渐暗蒙版提升文字对比度
        val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h * 0.45f, 0f, h,
                Color.TRANSPARENT, Color.argb(210, 12, 14, 18),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, h * 0.45f, w, h, gradPaint)

        // 顶部小徽章
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(200, 37, 99, 235)
            style = Paint.Style.FILL
        }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (w * 0.028f).coerceIn(22f, 40f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bTw = badgeTextPaint.measureText(badge) + 32f
        val bH = badgeTextPaint.textSize * 1.8f
        canvas.drawRoundRect(RectF(w * 0.05f, h * 0.06f, w * 0.05f + bTw, h * 0.06f + bH), 24f, 24f, badgePaint)
        canvas.drawText(badge, w * 0.05f + 16f, h * 0.06f + bH * 0.68f, badgeTextPaint)

        // 大号标题
        val cleanTitle = title.trim().ifEmpty { "今日随拍记录" }.take(18)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (w * 0.062f).coerceIn(40f, 88f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(8f, 0f, 3f, Color.argb(180, 0, 0, 0))
        }
        val subText = subtitle.trim().take(28)
        val titleY = if (subText.isNotEmpty()) h * 0.84f else h * 0.89f
        canvas.drawText(cleanTitle, w * 0.05f, titleY, titlePaint)

        if (subText.isNotEmpty()) {
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(235, 226, 232, 240)
                textSize = (w * 0.034f).coerceIn(24f, 48f)
            }
            canvas.drawText(subText, w * 0.05f, h * 0.91f, subPaint)
        }
        return mutable
    }

    /**
     * 生成防幻觉发布文案包：
     * 只允许引用 `verifiedFacts`（即用户已在「事实核对卡」打勾确认的内容）。
     * [chapters] 非空时，章节标题与起止时间会追加到正文并单独放入 `chapterTimestamps`（云端 / 本地路径一致）。
     */
    suspend fun generateCopyPack(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        allFacts: List<FactCheckEntity>,
        platform: PublishPlatform,
        config: VlmConfig,
        chapters: List<StoryChapter> = emptyList()
    ): PublishCopyPack = withContext(Dispatchers.IO) {
        val verifiedFacts = allFacts.filter { it.verified }
        val factLines = verifiedFacts.map { "${it.label}: ${it.valueText}" }
        val speechSnippets = clips
            .filter { it.includeInEdit }
            .mapNotNull { it.subtitleDraft.ifBlank { it.voiceNote }.trim().takeIf(String::isNotEmpty) }
            .take(5)

        val pack = if (config.hasValidKey) {
            requestCloudCopyPack(project, speechSnippets, factLines, platform, config)
                ?: buildOfflineCopyPack(project, speechSnippets, verifiedFacts, platform)
        } else {
            buildOfflineCopyPack(project, speechSnippets, verifiedFacts, platform)
        }
        withChapters(pack, chapters)
    }

    /** 把章节时间戳（标题 + 起止时间 + 来源标注）追加到文案正文；[chapters] 为空时原样返回。 */
    fun withChapters(pack: PublishCopyPack, chapters: List<StoryChapter>): PublishCopyPack {
        if (chapters.isEmpty()) return pack
        val lines = ChapterCodec.timestampLines(chapters)
        val sourceLabel = ChapterCodec.sourceSummary(chapters, "")
        val block = buildString {
            append("\n\n⏱ 章节：")
            lines.forEach { append("\n").append(it) }
            append("\n（章节来源：").append(sourceLabel).append("）")
        }
        return pack.copy(
            body = pack.body + block,
            chapterTimestamps = lines,
            chapterSourceLabel = sourceLabel
        )
    }

    fun buildOfflineCopyPack(
        project: ProjectEntity,
        speechSnippets: List<String>,
        verifiedFacts: List<FactCheckEntity>,
        platform: PublishPlatform
    ): PublishCopyPack {
        val factBadges = verifiedFacts.map { "${it.label}：${it.valueText}" }
        val factSummary = if (factBadges.isNotEmpty()) {
            "\n\n📌 已核对真实信息：\n" + factBadges.joinToString("\n") { "• $it" }
        } else ""
        val firstLine = speechSnippets.firstOrNull() ?: project.userIntent.ifBlank { project.title }
        val snippetBlock = if (speechSnippets.isNotEmpty()) {
            speechSnippets.joinToString("；") { it.take(36) }
        } else {
            project.userIntent
        }

        return when (platform) {
            PublishPlatform.XIAOHONGSHU -> PublishCopyPack(
                platform = platform,
                titles = listOf(
                    "真实测评｜${project.title}！${firstLine.take(14)}",
                    "不踩雷实拍：${project.title}现场体验分享",
                    "周末随拍Vlog｜${project.title}"
                ),
                body = "今天用随拍记录了一下「${project.title}」的真实感受～\n$snippetBlock$factSummary\n\n所有细节均按现场实拍留档，欢迎评论区交流体验！",
                hashtags = listOf("#随拍Vlog", "#真实体验", "#生活记录", "#日常碎片"),
                verifiedFactsUsed = factBadges
            )

            PublishPlatform.BILIBILI -> PublishCopyPack(
                platform = platform,
                titles = listOf(
                    "【随拍Vlog】${project.title}：${firstLine.take(18)}",
                    "${project.title} 全程实录与真实体验分享",
                    "带着手机去记录｜${project.title}"
                ),
                body = "本期视频记录：${project.userIntent}\n现场口述重点：$snippetBlock$factSummary\n\n拍摄与剪辑均在手机端本地完成，欢迎一键三连支持！",
                hashtags = listOf("#Vlog", "#记录生活", "#校园日常", "#随手拍"),
                verifiedFactsUsed = factBadges
            )

            PublishPlatform.DOUYIN -> PublishCopyPack(
                platform = platform,
                titles = listOf(
                    "${project.title}真实情况来了！${firstLine.take(12)}",
                    "30秒带你沉浸式看 ${project.title}",
                    "实拍不吹不黑：${project.title}"
                ),
                body = "$snippetBlock$factSummary\n#随拍记录 #真实测评 #日常Vlog",
                hashtags = listOf("#随拍记录", "#真实测评", "#日常Vlog", "#生活碎片"),
                verifiedFactsUsed = factBadges
            )
        }
    }

    private fun requestCloudCopyPack(
        project: ProjectEntity,
        speechSnippets: List<String>,
        verifiedFactLines: List<String>,
        platform: PublishPlatform,
        config: VlmConfig
    ): PublishCopyPack? {
        return runCatching {
            val endpoint = "${config.baseUrl.trimEnd('/')}/chat/completions"
            val sys = """
                你是严谨的短视频发布文案助手。
                【防幻觉绝对红线】
                1. 你只能引用下方「已核对真实事实」中列出的店名、价格、地点、时间；
                2. 若「已核对真实事实」为空，绝对禁止编造任何价格、店名、地址或营业时间；
                3. 仅返回纯 JSON，格式：{"titles":["标题1","标题2","标题3"],"body":"正文","hashtags":["#标签1","#标签2"]}。
            """.trimIndent()
            val user = buildString {
                appendLine("目标平台：${platform.displayName}")
                appendLine("项目主题：${project.title}（意图：${project.userIntent}）")
                appendLine("实拍口述原话：${speechSnippets.joinToString(" | ").ifBlank { "无口述，请聚焦画面记录感" }}")
                appendLine("已核对真实事实（唯一可信来源）：${verifiedFactLines.joinToString("；").ifBlank { "无（严禁编造任何价格/店名）" }}")
            }

            val payload = JSONObject()
                .put("model", config.model)
                .put("temperature", 0.4)
                .put(
                    "messages",
                    JSONArray()
                        .put(JSONObject().put("role", "system").put("content", sys))
                        .put(JSONObject().put("role", "user").put("content", user))
                )

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null

            val raw = conn.inputStream.bufferedReader().readText()
            val content = JSONObject(raw)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
            val jsonStart = content.indexOf('{')
            val jsonEnd = content.lastIndexOf('}')
            if (jsonStart < 0 || jsonEnd <= jsonStart) return null
            val parsed = JSONObject(content.substring(jsonStart, jsonEnd + 1))
            val titlesArr = parsed.optJSONArray("titles") ?: JSONArray()
            val titles = (0 until titlesArr.length()).mapNotNull { titlesArr.optString(it).takeIf(String::isNotBlank) }
            val body = parsed.optString("body", "").trim()
            val tagsArr = parsed.optJSONArray("hashtags") ?: JSONArray()
            val tags = (0 until tagsArr.length()).mapNotNull { tagsArr.optString(it).takeIf(String::isNotBlank) }
            if (titles.isEmpty() || body.isEmpty()) return null
            PublishCopyPack(
                platform = platform,
                titles = titles.take(3),
                body = body,
                hashtags = tags.ifEmpty { listOf("#CueLens", "#随拍场记") },
                verifiedFactsUsed = verifiedFactLines
            )
        }.getOrNull()
    }
}
