package com.cuelens.app.cloud

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.VideoHighlightAnalyzer
import com.cuelens.app.edge.narrative.EdgeNarrativeDraft
import com.cuelens.app.edge.narrative.EdgeNarrativePlanner
import com.cuelens.app.edge.narrative.EdgeNarrativeProvider
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTimeSample
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.FactCheckDraft
import com.cuelens.app.model.NarrativeBeat
import com.cuelens.app.model.NarrativePlanResult
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.VlmConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class DirectorDirective(
    val targetDurationSec: Int?,
    val preferTalking: Boolean,
    val fastPace: Boolean,
    val slowPace: Boolean,
    val excludeOrderIndices: Set<Int>,
    val shortenOrderIndices: Set<Int>,
    val keepOrderIndices: Set<Int>,
    val beatSyncRequested: Boolean
)

/**
 * 端云协同 AI 剪辑师（Director Cut）：
 * - 有有效 VLM Key 时：上传每段 2×3 带时间码拼图条 (~40KB) + 端侧高光窗口建议 + BGM 节拍 + 多轮对话指令；
 * - 无 Key 或离线时：显式标注 `[端侧高光曲线+节拍引擎]` 自动切片，绝不冒充大模型输出。
 */
object NarrativePlannerClient {

    suspend fun planNarrative(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        editInstruction: String,
        config: VlmConfig,
        style: NarrativeStyle = NarrativeStyle.fromNameSafe(project.narrativeStyle),
        bgmTrack: BgmTrack = BgmTrack.fromNameSafe(project.bgmTrack),
        targetDurationSec: Int = project.targetDurationSec,
        /** 可插拔端侧叙事提供器；null 时使用默认占位（当前构建=不可用 → 回退端侧规则）。 */
        edgeProvider: EdgeNarrativeProvider? = null
    ): NarrativePlanResult = planNarrativeDetailed(
        project = project,
        clips = clips,
        editInstruction = editInstruction,
        config = config,
        style = style,
        bgmTrack = bgmTrack,
        targetDurationSec = targetDurationSec,
        edgeProvider = edgeProvider
    ).first

    /**
     * 与 [planNarrative] 相同，但同时返回端侧叙事草稿（分镜/叙事方案、口播要点、字幕文案及引擎来源标注）：
     * - 无 Key 离线路径始终返回草稿：已启用且校验通过=端侧小模型；否则=端侧规则回退（附带原因），
     *   回退时 [NarrativePlanResult] 与既有 [buildOfflineRulePlan] 结果逐字段一致；
     * - 云端路径或空素材时草稿为 null（沿用原云端口径）。
     */
    suspend fun planNarrativeDetailed(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        editInstruction: String,
        config: VlmConfig,
        style: NarrativeStyle = NarrativeStyle.fromNameSafe(project.narrativeStyle),
        bgmTrack: BgmTrack = BgmTrack.fromNameSafe(project.bgmTrack),
        targetDurationSec: Int = project.targetDurationSec,
        edgeProvider: EdgeNarrativeProvider? = null
    ): Pair<NarrativePlanResult, EdgeNarrativeDraft?> = withContext(Dispatchers.IO) {
        if (clips.isEmpty()) {
            return@withContext NarrativePlanResult(
                beats = emptyList(),
                facts = emptyList(),
                engineLabel = "无素材",
                isOfflineFallback = true,
                summaryNote = "当前项目尚无拍摄片段"
            ) to null
        }

        // 先在端侧对每段素材做快速时序采样，得到客观画质曲线与推荐高光窗
        val ordered = clips.sortedBy { it.timelineOrder }
        val timelineSamples = ordered.associate { clip ->
            clip.id to VideoHighlightAnalyzer.analyzeClipTimeline(clip.filePath, clip.durationMs)
        }

        if (!config.hasValidKey) {
            val baseline = buildOfflineRulePlan(
                project = project,
                clips = ordered,
                editInstruction = editInstruction,
                style = style,
                bgmTrack = bgmTrack,
                targetDurationSec = targetDurationSec,
                precomputedSamples = timelineSamples,
                fallbackReason = "未配置云端 VLM Key，已启用端侧高光曲线自动精剪",
                useSoundHighlights = config.soundHighlightEnabled
            )
            val request = EdgeNarrativePlanner.buildRequest(
                project = project,
                clips = ordered,
                editInstruction = editInstruction,
                style = style,
                bgmLabel = bgmTrack.displayName,
                targetDurationSec = targetDurationSec,
                facts = extractFactsFromNotes(ordered)
            )
            val draft = EdgeNarrativePlanner.planDraft(request, baseline, edgeProvider)
            return@withContext draft.toNarrativePlanResult(baseline) to draft
        }

        try {
            val vlmResult = requestCloudVlm(
                project = project,
                clips = ordered,
                editInstruction = editInstruction,
                config = config,
                style = style,
                bgmTrack = bgmTrack,
                targetDurationSec = targetDurationSec,
                timelineSamples = timelineSamples
            )
            if (vlmResult != null) {
                return@withContext vlmResult to null
            }
        } catch (e: Exception) {
            return@withContext buildOfflineRulePlan(
                project = project,
                clips = ordered,
                editInstruction = editInstruction,
                style = style,
                bgmTrack = bgmTrack,
                targetDurationSec = targetDurationSec,
                precomputedSamples = timelineSamples,
                fallbackReason = "云端请求失败(${e.message ?: "网络异常"})，已切换端侧高光曲线精剪",
                useSoundHighlights = config.soundHighlightEnabled
            ) to null
        }

        buildOfflineRulePlan(
            project = project,
            clips = ordered,
            editInstruction = editInstruction,
            style = style,
            bgmTrack = bgmTrack,
            targetDurationSec = targetDurationSec,
            precomputedSamples = timelineSamples,
            fallbackReason = "云端返回格式不可解析，已回退至端侧高光曲线精剪",
            useSoundHighlights = config.soundHighlightEnabled
        ) to null
    }

    private fun requestCloudVlm(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        editInstruction: String,
        config: VlmConfig,
        style: NarrativeStyle,
        bgmTrack: BgmTrack,
        targetDurationSec: Int,
        timelineSamples: Map<Long, List<ClipTimeSample>>
    ): NarrativePlanResult? {
        val directive = parseDirectorDirective(editInstruction, targetDurationSec)
        val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
        val userContent = JSONArray()

        val clipMetaSummary = clips.mapIndexed { idx, c ->
            val quality = ((c.sharpnessScore * 0.4f) + (c.exposureScore * 0.25f) + (c.stabilityScore * 0.35f)).toInt()
            val samples = timelineSamples[c.id].orEmpty()
            val (hiStart, hiEnd) = VideoHighlightAnalyzer.findBestHighlightWindow(
                samples,
                c.durationMs,
                (c.durationMs * 0.65f).toLong().coerceIn(1800L, 4500L)
            )
            val soundRef = SoundHighlightCodec.buildAiReference(c, enabled = config.soundHighlightEnabled)
            val soundSuffix = if (soundRef.isNotEmpty()) ", $soundRef" else ""
            "- 第${idx + 1}段 clipId=${c.id}, shotType=${c.shotType}, durationMs=${c.durationMs}, currentTrim=${c.trimStartMs}..${if (c.trimEndMs > 0) c.trimEndMs else c.durationMs}, edgeHighlightMs=$hiStart..$hiEnd, quality=$quality, voiceNote=\"${c.voiceNote}\"$soundSuffix"
        }.joinToString("\n")

        val promptText = buildString {
            appendLine("你是 CueLens 专业 AI 视频剪辑师（Director Cut）。请结合用户创作意图、2×3带时间码拼图条、端侧质量高光区间与对话改剪指令，输出精确到毫秒子段裁剪的严格 JSON（不要加 markdown 代码块）。")
            appendLine("用户意图：${project.userIntent}")
            appendLine("目标叙事风格：${style.displayName}（${style.description}）")
            if (directive.targetDurationSec != null && directive.targetDurationSec > 0) {
                appendLine("期望成片总时长：约 ${directive.targetDurationSec} 秒")
            }
            if (bgmTrack != BgmTrack.NONE) {
                appendLine("当前配乐：${bgmTrack.displayName}（${bgmTrack.bpm} BPM，整拍周期 ${bgmTrack.beatIntervalMs}ms，半拍 ${bgmTrack.beatIntervalMs / 2}ms），请让非口述镜头时长尽量贴合半拍或整拍！")
            }
            if (editInstruction.isNotBlank()) {
                appendLine("用户本轮改剪指令：$editInstruction")
            }
            appendLine("当前片段元数据与端侧高光推荐：\n$clipMetaSummary")
            if (config.soundHighlightEnabled) {
                appendLine("注：声音高光为端侧规则 DSP 启发式参考（非 AI 模型、规则分不代表准确率），仅用于辅助选择保留区间，不得据此编造未出现的内容。")
            }
            appendLine(
                """
                严格返回 JSON 格式：
                {
                  "summary": "一句话剪辑策略说明",
                  "beats": [
                    {
                      "clipId": 1,
                      "included": true,
                      "trimStartMs": 500,
                      "trimEndMs": 2900,
                      "reason": "切这刀的原因(18字内)",
                      "subtitle": "真实口述提炼字幕"
                    }
                  ],
                  "facts": [
                    {"category": "PLACE|PRICE|TIME|OTHER", "label": "店名或价格等标签", "value": "待核对原文值", "sourceClipId": 1}
                  ]
                }
                规则：trimStartMs/trimEndMs 必须在 [0, durationMs] 且间隔至少 1000ms；有 voiceNote 的镜头尽量保留说话完整；低质废片设为 included=false；不得编造未提到的价格/店名。
                """.trimIndent()
            )
        }
        userContent.put(JSONObject().put("type", "text").put("text", promptText))

        // 每段上传 1 张 2×3 带时间码拼图条 (~40KB)
        clips.take(8).forEach { clip ->
            val b64 = VideoHighlightAnalyzer.buildContactSheetBase64(clip.filePath, clip.durationMs)
            if (b64 != null) {
                userContent.put(
                    JSONObject()
                        .put("type", "image_url")
                        .put(
                            "image_url",
                            JSONObject().put("url", "data:image/jpeg;base64,$b64")
                        )
                )
            }
        }

        val payload = JSONObject()
            .put("model", config.model)
            .put("temperature", 0.25)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", userContent)
                )
            )

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 40_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }

        conn.outputStream.use { os ->
            os.write(payload.toString().toByteArray(Charsets.UTF_8))
        }

        val code = conn.responseCode
        val rawBody = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299 || rawBody.isBlank()) {
            throw IllegalStateException("HTTP $code")
        }

        val root = JSONObject(rawBody)
        val content = root.getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val parsed = JSONObject(content)
        val beatsJson = parsed.optJSONArray("beats") ?: return null
        val clipMap = clips.associateBy { it.id }
        val seenIds = mutableSetOf<Long>()
        val beats = mutableListOf<NarrativeBeat>()

        for (i in 0 until beatsJson.length()) {
            val item = beatsJson.getJSONObject(i)
            val cid = item.optLong("clipId", -1L)
            val sourceClip = clipMap[cid] ?: continue
            if (seenIds.add(cid)) {
                val maxDur = sourceClip.durationMs.coerceAtLeast(1000L)
                var sMs = item.optLong("trimStartMs", 0L).coerceIn(0L, (maxDur - 800L).coerceAtLeast(0L))
                var eMs = item.optLong("trimEndMs", maxDur).coerceIn((sMs + 800L).coerceAtMost(maxDur), maxDur)
                if (bgmTrack != BgmTrack.NONE && sourceClip.voiceNote.isBlank()) {
                    val snappedDur = VideoHighlightAnalyzer.snapDurationToBeat(
                        rawMs = eMs - sMs,
                        beatIntervalMs = bgmTrack.beatIntervalMs,
                        maxDurationMs = maxDur - sMs
                    )
                    eMs = (sMs + snappedDur).coerceAtMost(maxDur)
                }
                beats.add(
                    NarrativeBeat(
                        clipId = cid,
                        orderIndex = beats.size,
                        reason = item.optString("reason", "VLM 拼图条精剪"),
                        subtitleDraft = item.optString("subtitle", ""),
                        included = item.optBoolean("included", true),
                        trimStartMs = sMs,
                        trimEndMs = eMs
                    )
                )
            }
        }

        clips.filter { it.id !in seenIds }.forEach { clip ->
            beats.add(
                NarrativeBeat(
                    clipId = clip.id,
                    orderIndex = beats.size,
                    reason = "保留备用片段",
                    subtitleDraft = clip.voiceNote,
                    included = false,
                    trimStartMs = clip.trimStartMs,
                    trimEndMs = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
                )
            )
        }

        val factsJson = parsed.optJSONArray("facts")
        val facts = mutableListOf<FactCheckDraft>()
        if (factsJson != null) {
            for (i in 0 until factsJson.length()) {
                val f = factsJson.getJSONObject(i)
                val value = f.optString("value", "").trim()
                if (value.isNotEmpty()) {
                    facts.add(
                        FactCheckDraft(
                            category = FactCategory.fromNameSafe(f.optString("category")),
                            label = f.optString("label", "待核对信息"),
                            extractedValue = value,
                            sourceClipId = f.optLong("sourceClipId", -1L).takeIf { it > 0 }
                        )
                    )
                }
            }
        }

        return NarrativePlanResult(
            beats = beats,
            facts = if (facts.isNotEmpty()) facts else extractFactsFromNotes(clips),
            engineLabel = "云端 VLM 精剪 (${config.model})",
            isOfflineFallback = false,
            summaryNote = parsed.optString("summary", "已完成低带宽拼图条子段精剪"),
            targetDurationSec = directive.targetDurationSec,
            beatSynced = bgmTrack != BgmTrack.NONE,
            bgmLabel = bgmTrack.displayName
        )
    }

    /**
     * 解析多轮对话式剪辑指令（纯 Kotlin，可直接单测）。
     */
    fun parseDirectorDirective(instruction: String, defaultTargetSec: Int = 0): DirectorDirective {
        val text = instruction.trim()
        val durationMatch = Regex("""(\d{1,2})\s*(?:秒|s|S)""").find(text)
        val parsedSec = durationMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        val targetSec = when {
            parsedSec != null && parsedSec in 5..90 -> parsedSec
            defaultTargetSec > 0 -> defaultTargetSec
            else -> null
        }

        val excludeIndices = mutableSetOf<Int>()
        Regex("""(?:去掉|删掉|移除|不要)第?\s*(\d+)\s*段""").findAll(text).forEach { m ->
            m.groupValues.getOrNull(1)?.toIntOrNull()?.let { if (it >= 1) excludeIndices.add(it - 1) }
        }

        val shortenIndices = mutableSetOf<Int>()
        Regex("""第?\s*(\d+)\s*段.*?(?:剪短|缩短|短一点|一半)""").findAll(text).forEach { m ->
            m.groupValues.getOrNull(1)?.toIntOrNull()?.let { if (it >= 1) shortenIndices.add(it - 1) }
        }

        val keepIndices = mutableSetOf<Int>()
        Regex("""(?:保留|留下|留着)第?\s*(\d+)\s*段""").findAll(text).forEach { m ->
            m.groupValues.getOrNull(1)?.toIntOrNull()?.let { if (it >= 1) keepIndices.add(it - 1) }
        }

        return DirectorDirective(
            targetDurationSec = targetSec,
            preferTalking = text.contains("口述") || text.contains("吐槽") || text.contains("价格") || text.contains("原声") || text.contains("评价"),
            fastPace = text.contains("快") || text.contains("节奏") || text.contains("紧凑") || text.contains("精华") || text.contains("卡点"),
            slowPace = text.contains("舒缓") || text.contains("慢") || text.contains("沉浸"),
            excludeOrderIndices = excludeIndices,
            shortenOrderIndices = shortenIndices,
            keepOrderIndices = keepIndices,
            beatSyncRequested = text.contains("卡点") || text.contains("节拍") || text.contains("鼓点")
        )
    }

    /**
     * 纯本地端侧高光曲线 + 节拍对齐精剪引擎（可直接用于 JVM 单元测试）。
     */
    fun buildOfflineRulePlan(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        editInstruction: String = "",
        style: NarrativeStyle = NarrativeStyle.fromNameSafe(project.narrativeStyle),
        bgmTrack: BgmTrack = BgmTrack.fromNameSafe(project.bgmTrack),
        targetDurationSec: Int = project.targetDurationSec,
        precomputedSamples: Map<Long, List<ClipTimeSample>> = emptyMap(),
        fallbackReason: String = "端侧高光曲线自动精剪",
        /** 是否把片段上的端侧声音高光点作为粗剪锚点参考（总开关关闭时传 false）。 */
        useSoundHighlights: Boolean = true
    ): NarrativePlanResult {
        val directive = parseDirectorDirective(editInstruction, targetDurationSec)
        val preferTalking = directive.preferTalking || style == NarrativeStyle.HUMOR
        val fastPace = directive.fastPace || (style == NarrativeStyle.GUIDE && !directive.slowPace)

        val shotPriority = when (style) {
            NarrativeStyle.GUIDE -> mapOf(
                ShotType.WIDE.name to 0,
                ShotType.TRANSITION.name to 1,
                ShotType.CLOSE_UP.name to 2,
                ShotType.MEDIUM.name to 3,
                ShotType.TALKING.name to 4,
                ShotType.INTERACTION.name to 5
            )
            NarrativeStyle.DIARY -> mapOf(
                ShotType.WIDE.name to 0,
                ShotType.MEDIUM.name to 1,
                ShotType.INTERACTION.name to 2,
                ShotType.CLOSE_UP.name to 3,
                ShotType.TRANSITION.name to 4,
                ShotType.TALKING.name to 5
            )
            NarrativeStyle.HUMOR -> mapOf(
                ShotType.TALKING.name to 0,
                ShotType.INTERACTION.name to 1,
                ShotType.CLOSE_UP.name to 2,
                ShotType.TRANSITION.name to 3,
                ShotType.MEDIUM.name to 4,
                ShotType.WIDE.name to 5
            )
        }

        fun effectiveShotType(clip: ClipEntity): ShotType =
            ShotType.fromNameSafe(clip.userShotType ?: clip.shotType)

        fun isLowQuality(clip: ClipEntity): Boolean = when (
            QualityLabel.entries.firstOrNull { it.name == clip.userQualityLabel }
        ) {
            QualityLabel.GOOD -> false
            QualityLabel.NEEDS_RETAKE -> true
            null -> clip.sharpnessScore < 38 || clip.stabilityScore < 42 || clip.exposureScore < 35
        }

        // 记录原始 0-based 位置，便于“去掉第2段”等对话指令精确命中
        val originalOrderMap = clips.sortedBy { it.timelineOrder }
            .mapIndexed { idx, clip -> clip.id to idx }
            .toMap()

        val sorted = clips.sortedWith(
            compareBy<ClipEntity> { c ->
                if (preferTalking && c.voiceNote.isNotBlank()) -1
                else shotPriority[effectiveShotType(c).name] ?: 6
            }.thenBy { it.capturedAt }
        )

        val activeCandidatesCount = sorted.count { c ->
            val origIdx = originalOrderMap[c.id] ?: -1
            val lowQ = isLowQuality(c)
            origIdx !in directive.excludeOrderIndices && (!lowQ || origIdx in directive.keepOrderIndices)
        }.coerceAtLeast(1)

        val targetTotalMs = directive.targetDurationSec?.let { it * 1000L }
        val perClipBudgetMs = if (targetTotalMs != null) {
            (targetTotalMs / activeCandidatesCount).coerceIn(1200L, 6500L)
        } else {
            when {
                fastPace -> 2600L
                directive.slowPace || style == NarrativeStyle.DIARY -> 4500L
                else -> 3200L
            }
        }

        val beats = sorted.mapIndexed { index, clip ->
            val origIdx = originalOrderMap[clip.id] ?: index
            val quality = ((clip.sharpnessScore * 0.4f) + (clip.exposureScore * 0.25f) + (clip.stabilityScore * 0.35f)).toInt()
            val lowQuality = isLowQuality(clip)

            val forceExcluded = origIdx in directive.excludeOrderIndices
            val forceKeep = origIdx in directive.keepOrderIndices
            val keep = when {
                forceExcluded -> false
                forceKeep -> true
                lowQuality -> false
                fastPace && quality < 55 && clip.voiceNote.isBlank() -> false
                else -> true
            }

            val safeDur = clip.durationMs.coerceAtLeast(1000L)
            val baseWindow = when {
                origIdx in directive.shortenOrderIndices -> (safeDur * 0.45f).toLong().coerceIn(1200L, 2200L)
                clip.voiceNote.isNotBlank() && (preferTalking || forceKeep) -> safeDur
                clip.voiceNote.isNotBlank() -> safeDur.coerceAtMost(perClipBudgetMs.coerceAtLeast(3600L))
                else -> perClipBudgetMs.coerceAtMost(safeDur)
            }

            val snappedWindow = if (bgmTrack != BgmTrack.NONE && clip.voiceNote.isBlank()) {
                VideoHighlightAnalyzer.snapDurationToBeat(
                    rawMs = baseWindow,
                    beatIntervalMs = bgmTrack.beatIntervalMs,
                    maxDurationMs = safeDur
                )
            } else {
                baseWindow.coerceIn(1000L.coerceAtMost(safeDur), safeDur)
            }

            val samples = precomputedSamples[clip.id].orEmpty()
            // 端侧声音高光参考（启发式）：无口述的口播保护镜头优先围绕声音高光点取窗，否则沿用画质曲线 / 节拍取窗
            val soundAnchor = if (keep && clip.voiceNote.isBlank()) {
                SoundHighlightCodec.primaryHighlightForCut(clip, enabled = useSoundHighlights)
            } else {
                null
            }
            val (trimStart, trimEnd) = when {
                snappedWindow >= safeDur - 200L -> 0L to safeDur
                soundAnchor != null -> {
                    val start = (soundAnchor.midpointMs - snappedWindow / 2L).coerceIn(0L, (safeDur - snappedWindow).coerceAtLeast(0L))
                    start to (start + snappedWindow).coerceAtMost(safeDur)
                }
                else -> VideoHighlightAnalyzer.findBestHighlightWindow(samples, safeDur, snappedWindow)
            }

            val cutSecStr = String.format(Locale.US, "%.1fs~%.1fs", trimStart / 1000f, trimEnd / 1000f)
            val reason = when {
                forceExcluded -> "[对话指令] 按要求剔除本段"
                lowQuality && !forceKeep -> "[端侧曲线] 清晰度/稳定性偏低自动剔除"
                origIdx in directive.shortenOrderIndices -> "[对话精剪] 压缩时长保留精华 ($cutSecStr)"
                clip.voiceNote.isNotBlank() -> "[端侧精剪] 保护真实口述完整 ($cutSecStr)"
                soundAnchor != null -> "[声音高光·启发式] 围绕${soundAnchor.type.displayName}保留精华 ($cutSecStr)"
                bgmTrack != BgmTrack.NONE -> "[节拍卡点] 对齐${bgmTrack.bpm}BPM高光窗 ($cutSecStr)"
                else -> "[端侧曲线] 截取画质最高光片段 ($cutSecStr)"
            }

            NarrativeBeat(
                clipId = clip.id,
                orderIndex = index,
                reason = reason,
                subtitleDraft = clip.subtitleDraft.ifBlank { clip.voiceNote },
                included = keep,
                trimStartMs = trimStart,
                trimEndMs = trimEnd
            )
        }

        val facts = extractFactsFromNotes(clips)
        val beatSynced = bgmTrack != BgmTrack.NONE
        val engineName = if (beatSynced) "[端侧高光曲线+节拍引擎]" else "[端侧高光曲线精剪]"
        return NarrativePlanResult(
            beats = beats,
            facts = facts,
            engineLabel = engineName,
            isOfflineFallback = true,
            summaryNote = "$fallbackReason（风格：${style.displayName}${if (beatSynced) " · ${bgmTrack.displayName}" else ""}）",
            targetDurationSec = directive.targetDurationSec,
            beatSynced = beatSynced,
            bgmLabel = bgmTrack.displayName
        )
    }

    /**
     * 从口述场记与口述字幕中提取金额、店名/地点等关键事实，供用户导出前核对与画面 OCR 比对。
     *
     * [subtitleCues] 为 AI 听写 / 精译写入的时间轴字幕（可缺省）：当听写只落了字幕而没回填
     * `voiceNote` 时，仍能从字幕里抽取口述事实；已在 `voiceNote` 出现的句子不重复抽取。
     */
    fun extractFactsFromNotes(
        clips: List<ClipEntity>,
        subtitleCues: List<SubtitleCueEntity> = emptyList()
    ): List<FactCheckDraft> {
        val result = mutableListOf<FactCheckDraft>()
        val priceRegex = Regex("""(?:¥|￥)?\s*\d+(?:\.\d+)?\s*(?:元|块|rmb|RMB)""")
        val shopRegex = Regex("""(?:在|去|到|打卡|叫做|店名[是叫]?)([\u4e00-\u9fa5A-Za-z0-9]{2,12}(?:店|咖啡|茶|馆|书店|公园|广场|餐厅|食堂))""")
        val cuesByClip = subtitleCues.groupBy { it.clipId }

        clips.forEach { clip ->
            if (clip.locationHint.isNotBlank() && clip.locationHint != "相册导入") {
                result.add(
                    FactCheckDraft(
                        category = FactCategory.PLACE,
                        label = "拍摄地点提示",
                        extractedValue = clip.locationHint,
                        sourceClipId = clip.id
                    )
                )
            }
            val voice = clip.voiceNote.trim()
            val spokenPieces = buildList {
                if (voice.isNotEmpty()) add(voice)
                cuesByClip[clip.id].orEmpty()
                    .sortedBy { it.startMs }
                    .forEach { cue ->
                        val text = cue.textZh.trim()
                        if (text.isNotEmpty() && !voice.contains(text) && none { it.contains(text) }) {
                            add(text)
                        }
                    }
            }
            val note = spokenPieces.joinToString("，")
            if (note.isNotBlank()) {
                priceRegex.findAll(note).forEach { m ->
                    result.add(
                        FactCheckDraft(
                            category = FactCategory.PRICE,
                            label = "口述提及价格",
                            extractedValue = m.value.replace(" ", ""),
                            sourceClipId = clip.id
                        )
                    )
                }
                shopRegex.findAll(note).forEach { m ->
                    val name = m.groupValues.getOrNull(1)?.trim().orEmpty()
                    if (name.isNotEmpty()) {
                        result.add(
                            FactCheckDraft(
                                category = FactCategory.PLACE,
                                label = "口述提及地点/店名",
                                extractedValue = name,
                                sourceClipId = clip.id
                            )
                        )
                    }
                }
            }
        }

        // 任务卡 01：去重键带上来源片段与来源类型——两个片段都说到「18元」时是两条独立证据，
        // 不能合并成一条（否则「换来源」无法识别，跨片段事实账本也会缺一侧）。
        return result.distinctBy { "${it.sourceType}:${it.category.name}:${it.sourceClipId ?: "-"}:${it.extractedValue}" }
    }

    /**
     * 解析画面 OCR 识别出的门店招牌/菜单价格 JSON，标注来源 `VISUAL_OCR` 待用户核对。
     */
    fun parseVisualOcrFactsJson(rawContent: String, defaultClipId: Long? = null): List<FactCheckDraft> {
        val start = rawContent.indexOf('[')
        val end = rawContent.lastIndexOf(']')
        val arr = if (start >= 0 && end > start) {
            runCatching { JSONArray(rawContent.substring(start, end + 1)) }.getOrNull()
        } else {
            runCatching {
                val obj = JSONObject(rawContent)
                obj.optJSONArray("facts")
            }.getOrNull()
        } ?: return emptyList()

        val list = mutableListOf<FactCheckDraft>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val value = o.optString("value", "").trim()
            if (value.isEmpty()) continue
            val cat = FactCategory.fromNameSafe(o.optString("category"))
            val label = o.optString("label", "画面识别信息").trim().ifEmpty { "画面识别信息" }
            val cid = o.optLong("clipId", defaultClipId ?: -1L).let { if (it > 0L) it else defaultClipId }
            list.add(
                FactCheckDraft(
                    category = cat,
                    label = label,
                    extractedValue = value,
                    sourceClipId = cid,
                    sourceType = "VISUAL_OCR"
                )
            )
        }
        return list.distinctBy { "${it.category.name}:${it.extractedValue}" }
    }

    /**
     * 画面招牌/菜单价格多模态 OCR 抽取（即使拍片时没开口念出价格，也能从招牌/菜单帧提取待核对事实）。
     */
    suspend fun extractVisualFactsFromKeyframes(
        clips: List<ClipEntity>,
        config: VlmConfig
    ): List<FactCheckDraft> = withContext(Dispatchers.IO) {
        if (!config.hasValidKey) return@withContext emptyList()
        val withThumbs = clips.filter { it.includeInEdit && it.thumbnailPath.isNotBlank() && java.io.File(it.thumbnailPath).exists() }
            .take(4)
        if (withThumbs.isEmpty()) return@withContext emptyList()

        return@withContext runCatching {
            val endpoint = "${config.baseUrl.trimEnd('/')}/chat/completions"
            val contentArr = JSONArray().put(
                JSONObject()
                    .put("type", "text")
                    .put(
                        "text",
                        "请仅提取这些画面中清晰可见的店名招牌、菜品价格、展览名称或地点路牌，绝对不要猜测模糊文字。返回 JSON 数组：[{\"clipId\":1,\"category\":\"PRICE|PLACE|TIME|OTHER\",\"label\":\"招牌/菜单\",\"value\":\"原文\"}]"
                    )
            )
            withThumbs.forEach { clip ->
                val bytes = java.io.File(clip.thumbnailPath).readBytes()
                val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                contentArr.put(
                    JSONObject().put("type", "text").put("text", "clipId=${clip.id}")
                )
                contentArr.put(
                    JSONObject()
                        .put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
                )
            }
            val payload = JSONObject()
                .put("model", config.model)
                .put("temperature", 0.1)
                .put(
                    "messages",
                    JSONArray().put(
                        JSONObject().put("role", "user").put("content", contentArr)
                    )
                )
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return@runCatching emptyList()
            val raw = conn.inputStream.bufferedReader().readText()
            val text = JSONObject(raw)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
            parseVisualOcrFactsJson(text, withThumbs.first().id)
        }.getOrDefault(emptyList())
    }
}
