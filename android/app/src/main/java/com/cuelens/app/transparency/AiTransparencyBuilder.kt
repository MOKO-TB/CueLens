package com.cuelens.app.transparency

import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.ShotType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AI 决策说明（透明度面板）生成器（纯 Kotlin，支持 JVM 单测）。
 *
 * 片段级「入选 / 剪掉依据、引擎标签、AI 改编、事实核对状态、是否含演示数据」以及项目级
 * 「实际会离开设备的数据、AI 声明状态、素材与配乐来源」全部由真实持久化字段推导：
 * - 片段：`ClipEntity.selectionReason / engineTag / mediaSourceType / isAiStylized / 字幕 / 配音 / 动效 / 音效 / 调色 …`
 * - 项目：`ProjectEntity.lastPlanEngine / isDemoData / bgm* / colorLut …`
 * - 遥测：`TelemetryRecordEntity`（仅记录字节数的路径才能给出「已上传」的字节级证据）
 * 未配置云端 Key 时如实显示「未上传云端」；无法确认的路径显示「本项目无上传记录」，不做任何编造。
 */
object AiTransparencyBuilder {

    const val PLAN_ENGINE_NONE = "尚未编排"
    const val TASK_AI_VISION_AGENT = "AI_VISION_AGENT"
    const val TASK_AI_AGENT_LOCAL = "AI_AGENT_LOCAL"
    const val TASK_LIVE_DIRECTOR = "LIVE_DIRECTOR_VLM"
    const val TASK_LAN_RELAY_RX = "LAN_RELAY_RX"
    const val TASK_CHAPTER_TITLE_CLOUD = "CHAPTER_TITLE_CLOUD"
    const val TASK_STANCE_VERSION_CLOUD = "STANCE_VERSION_CLOUD"

    /** `selectionReason` 方括号前缀 → 来源说明（NarrativePlannerClient 离线规则编排 / 口述立场多版本衍生写入）。 */
    val REASON_PREFIX_SOURCES: List<Pair<String, String>> = listOf(
        "[端侧曲线]" to "离线规则编排 · 端侧高光曲线",
        "[端侧精剪]" to "离线规则编排 · 端侧精剪（保护口述）",
        "[节拍卡点]" to "离线规则编排 · BGM 节拍卡点",
        "[对话指令]" to "离线规则编排 · 对话指令解析",
        "[对话精剪]" to "离线规则编排 · 对话指令解析",
        "[声音高光·启发式]" to "离线规则编排 · 端侧声音高光参考（启发式 DSP，非 AI 模型）",
        "[立场衍生]" to "离线规则编排 · 口述立场多版本衍生（端侧）",
        "[手账过场]" to "创意过场 · 端侧手账路线渲染（纯 Kotlin Canvas，非生成式模型）",
        "[同行视角]" to "同行多视角编排 · 主视角主线与伙伴补位（纯 Kotlin 规则，非 AI 模型）",
        "[同行视角·反差]" to "同行多视角编排 · 双视角交替反差（纯 Kotlin 规则，非 AI 模型）",
        "[最佳一条]" to "连拍聚类瘦身 · 规则评分推荐保留最佳一条（非 AI 模型）",
        "[故事稿·J/L-Cut]" to "故事稿重排 · 声画错位衔接规则（非 AI 模型）",
        "[气口压缩]" to "静音气口压缩 · 端侧 RMS 能量检测（纯 DSP 规则，非 AI 模型）",
        "[端侧小模型]" to "端侧小模型离线叙事规划（端侧 GGUF，通过协议校验）"
    )

    /** 拍摄 / 导入 / 手动操作写入的固定文案 → 来源说明。 */
    private val KNOWN_REASON_SOURCES: List<Pair<String, String>> = listOf(
        "端侧检测画质偏低" to "拍摄时端侧画质检测（启发式 CV）",
        "待叙事编排" to "尚未编排（拍摄入库时的初始状态）",
        "节拍自动对齐" to "端侧节拍工具（用户手动触发）",
        "从素材相册跨项目复用" to "用户手动操作（素材相册复用）",
        "复制片段副本" to "用户手动操作（复制片段）",
        "已恢复默认参数" to "用户手动操作（恢复默认）",
        "AI 风格化定格创意卡片" to "本地工具链 · AI 风格化定格",
        "照片 Ken Burns 动态运镜" to "本地工具链 · 照片运镜渲染",
        "分割后半段" to "时间线分割（AI 剪辑师或用户手动）",
        "AI 分割" to "AI 剪辑师工具调用 · 分割",
        "演示数据" to "演示数据（程序生成，非真实拍摄）"
    )

    fun build(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        facts: List<FactCheckEntity>,
        motions: List<MotionOverlayEntity>,
        sfx: List<SfxEventEntity>,
        cues: List<SubtitleCueEntity>,
        telemetry: List<TelemetryRecordEntity> = emptyList(),
        hasValidKey: Boolean,
        cloudModel: String = "",
        aiDisclosureEnabled: Boolean
    ): AiTransparencyReport {
        val ordered = clips.sortedWith(compareBy({ it.timelineOrder }, { it.capturedAt }))
        val lastPlanEngine = project.lastPlanEngine.trim()
        val planKinds = classifyEngineLabel(lastPlanEngine)
        val planTouchedCloud = planKinds.any { it.isCloud }
        val planCloudFailed = lastPlanEngine.contains("云端异常")
        val isAgentRun = isAgentEngineLabel(lastPlanEngine)

        val projectTelemetry = telemetry.filter { it.projectId == project.id }
        val agentSent = projectTelemetry.filter {
            (it.taskType == TASK_AI_VISION_AGENT || it.taskType == TASK_AI_AGENT_LOCAL) && it.cloudPayloadBytes > 0L
        }
        val liveSent = projectTelemetry.filter { it.taskType == TASK_LIVE_DIRECTOR && it.cloudPayloadBytes > 0L }
        val chapterSent = projectTelemetry.filter { it.taskType == TASK_CHAPTER_TITLE_CLOUD && it.cloudPayloadBytes > 0L }
        val stanceVersionSent = projectTelemetry.filter { it.taskType == TASK_STANCE_VERSION_CLOUD && it.cloudPayloadBytes > 0L }
        val lanRecords = projectTelemetry.filter { it.taskType == TASK_LAN_RELAY_RX }
        val visualOcrFacts = facts.filter { it.sourceType == "VISUAL_OCR" }
        val motionsByClip = motions.groupBy { it.clipId }
        val sfxByClip = sfx.groupBy { it.clipId }
        val cuesByClip = cues.groupBy { it.clipId }
        val factsByClip = facts.filter { it.sourceClipId != null }.groupBy { it.sourceClipId!! }
        val chapterDecode = ChapterCodec.decode(project.chaptersJson)

        val clipItems = ordered.mapIndexed { index, clip ->
            val clipCues = cuesByClip[clip.id].orEmpty().sortedBy { it.startMs }
            val clipFacts = factsByClip[clip.id].orEmpty()
            val verified = clipFacts.count { it.verified }
            val source = reasonSource(clip.selectionReason, lastPlanEngine)
            val decisionKinds = decisionEngineKinds(clip.selectionReason, planKinds)
            val captureKinds = classifyEngineLabel(clip.engineTag)
            val subtitleKinds = if (clipCues.isNotEmpty() || clip.subtitleEn.isNotBlank()) {
                planKinds.filter { it == AiEngineKind.EDGE_OFFLINE_ASR || it.isCloud }
            } else {
                emptyList()
            }
            val engines = (captureKinds + decisionKinds + subtitleKinds).distinct().map { it.displayName }
            ClipDecisionItem(
                clipId = clip.id,
                orderIndex = index + 1,
                title = "第 ${index + 1} 段 · ${ShotType.fromNameSafe(clip.userShotType ?: clip.shotType).label}",
                shotTypeLabel = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType).label,
                included = clip.includeInEdit,
                decisionLabel = if (clip.includeInEdit) "入选" else "剪掉",
                reason = clip.selectionReason.trim(),
                reasonSource = source,
                engines = engines,
                touchedCloud = decisionKinds.any { it.isCloud } || subtitleKinds.any { it.isCloud },
                qualityLabel = "清晰度 ${clip.sharpnessScore} · 曝光 ${clip.exposureScore} · 稳定 ${clip.stabilityScore}",
                trimLabel = trimLabel(clip),
                adaptations = clipAdaptations(clip, clipCues, motionsByClip[clip.id].orEmpty(), sfxByClip[clip.id].orEmpty()),
                factCheckLabel = factCheckLabel(verified, clipFacts.size),
                factVerifiedCount = verified,
                factTotalCount = clipFacts.size,
                isDemoData = project.isDemoData || clip.engineTag == DemoProjectFactory.DEMO_ENGINE_TAG,
                materialSource = materialSource(clip)
            )
        }

        val dataFlowItems = buildDataFlowItems(
            clips = ordered,
            hasValidKey = hasValidKey,
            lastPlanEngine = lastPlanEngine,
            planTouchedCloud = planTouchedCloud,
            planCloudFailed = planCloudFailed,
            isAgentRun = isAgentRun,
            agentSentCount = agentSent.size,
            agentSentBytes = agentSent.sumOf { it.cloudPayloadBytes },
            liveSentCount = liveSent.size,
            liveSentBytes = liveSent.sumOf { it.cloudPayloadBytes },
            lanCount = lanRecords.size,
            visualOcrFactCount = visualOcrFacts.size,
            chapterSentCount = chapterSent.size,
            chapterSentBytes = chapterSent.sumOf { it.cloudPayloadBytes },
            chapterIsCloudRefined = chapterDecode.isCloudRefined,
            stanceCloudSentCount = stanceVersionSent.size,
            stanceCloudSentBytes = stanceVersionSent.sumOf { it.cloudPayloadBytes }
        )
        val anyCloudUpload = dataFlowItems.any { it.status.leavesDevice }
        val cloudSummary = when {
            anyCloudUpload -> {
                val kinds = dataFlowItems.filter { it.status.leavesDevice }.joinToString("、") { it.kind }
                "本项目曾有数据上传云端（$kinds）；原片视频的合成导出仍全程在本机完成。"
            }
            hasValidKey -> "未上传云端：本项目没有任何云端调用记录（已配置 Key，但下列云端路径均未触发）。"
            else -> "未上传云端：未配置云端 Key，全部画面分析、语音听写与编排均在本机完成。"
        }

        val adaptationSummary = buildAdaptationSummary(project, ordered, motions, sfx, cues)
        // 「未标注引擎」不算出现过，避免在没有记录时冒充一个引擎
        val engineNames = (planKinds + ordered.flatMap { classifyEngineLabel(it.engineTag) } +
            clipItems.flatMap { enginesOf(it.engines) })
            .filter { it != AiEngineKind.UNLABELED }
            .map { it.displayName }
            .distinct()

        return AiTransparencyReport(
            projectTitle = project.title,
            isDemoData = project.isDemoData,
            hasCloudKey = hasValidKey,
            cloudModelLabel = if (hasValidKey) cloudModel.trim() else "",
            lastPlanEngine = lastPlanEngine.ifBlank { PLAN_ENGINE_NONE },
            anyCloudUpload = anyCloudUpload,
            cloudSummary = cloudSummary,
            clipItems = clipItems,
            dataFlowItems = dataFlowItems,
            aiDisclosureEnabled = aiDisclosureEnabled,
            aiDisclosureLabel = if (aiDisclosureEnabled) {
                "AI 辅助声明已开启（导出成片写入 AI 角标）"
            } else {
                "AI 辅助声明已关闭"
            },
            aiAdaptationSummary = adaptationSummary,
            materialSourceLabel = materialSourceLabel(ordered),
            bgmSourceLabel = bgmSourceLabel(project),
            factCheckSummary = factCheckSummary(facts),
            engineSummary = engineNames,
            notes = buildNotes(hasValidKey, isAgentRun),
            chapterItems = chapterDecode.chapters.mapIndexed { idx, ch ->
                ChapterDecisionItem(
                    orderIndex = idx + 1,
                    title = ch.title,
                    rangeLabel = "${ChapterCodec.formatTimestamp(ch.startMs)}–${ChapterCodec.formatTimestamp(ch.endMs)}",
                    sourceLabel = ch.source.label,
                    clipCount = ch.clipIds.size,
                    reason = ch.reason
                )
            },
            chapterSourceLabel = if (chapterDecode.chapters.isEmpty()) {
                "尚未生成章节"
            } else {
                ChapterCodec.sourceSummary(chapterDecode.chapters, chapterDecode.engineLabel)
            }
        )
    }

    // ---------------------------------------------------------------------
    // 引擎标签分类（全部基于工程内真实出现的标签文案）
    // ---------------------------------------------------------------------

    /**
     * 把引擎标签原文（可能为复合标签，如「端侧离线ASR (…) + 端侧工具链」）映射为引擎种类列表；
     * 无法识别时返回 [AiEngineKind.UNLABELED]。
     */
    fun classifyEngineLabel(label: String): List<AiEngineKind> {
        val raw = label.trim()
        if (raw.isEmpty() || raw == PLAN_ENGINE_NONE || raw.startsWith("演示数据")) return listOf(AiEngineKind.UNLABELED)
        val kinds = mutableListOf<AiEngineKind>()
        if (raw.contains(DemoProjectFactory.DEMO_ENGINE_TAG)) kinds += AiEngineKind.DEMO_SYNTHETIC
        if (raw.contains("LAN-Relay")) kinds += AiEngineKind.LAN_RELAY
        if (raw.contains(FrameMetrics.ENGINE_INT8_V2) || raw.contains("EdgeINT8")) kinds += AiEngineKind.EDGE_INT8_MODEL
        if (raw.contains(FrameMetrics.ENGINE_ONNX_CNN_PREFIX) || raw.contains("EdgeONNX")) kinds += AiEngineKind.EDGE_ONNX_MODEL
        if (raw.contains(FrameMetrics.ENGINE_CV_V1) || raw.contains("EdgeCV") || raw == "导入视频基线评估") {
            kinds += AiEngineKind.EDGE_CV_HEURISTIC
        }
        if (raw.contains("Media3-")) kinds += AiEngineKind.LOCAL_TOOLCHAIN
        if (raw.contains("端侧离线ASR") || raw.contains("Paraformer") || raw.contains("离线ASR")) kinds += AiEngineKind.EDGE_OFFLINE_ASR
        if (raw.contains("端侧小模型")) kinds += AiEngineKind.EDGE_NARRATIVE_SLM
        if (raw.contains("端侧高光曲线") || raw.contains("[端侧曲线]") || raw.contains("[端侧精剪]") ||
            raw.contains("[节拍卡点]") || raw.contains("[对话指令]") || raw.contains("[对话精剪]")
        ) {
            kinds += AiEngineKind.OFFLINE_RULE_ORCHESTRATION
        }
        if (raw.contains("端侧本地工具链") || raw.contains("端侧工具链") || raw.contains("本机离线 TTS")) {
            kinds += AiEngineKind.LOCAL_TOOLCHAIN
        }
        val cloudMarkers = listOf(
            "云端 VLM", "Tool-Calling", "AI 视觉", "AI 听音", "看图精剪", "Whisper", "双语精译",
            "云端异常", "Cloud Whisper"
        )
        if (cloudMarkers.any { raw.contains(it) }) kinds += AiEngineKind.CLOUD_VLM
        return if (kinds.isEmpty()) listOf(AiEngineKind.UNLABELED) else kinds.distinct()
    }

    /** 把片段上的引擎显示名还原为引擎种类（用于项目级去重汇总）。 */
    private fun enginesOf(displayNames: List<String>): List<AiEngineKind> =
        AiEngineKind.entries.filter { kind -> kind != AiEngineKind.UNLABELED && displayNames.any { it == kind.displayName } }

    /** 该标签是否由 VideoEditAgent（AI 剪辑师）写入（云端或端侧工具链）。 */
    fun isAgentEngineLabel(label: String): Boolean {
        val raw = label.trim()
        if (raw.isEmpty() || raw == PLAN_ENGINE_NONE || raw.startsWith("演示数据")) return false
        if (raw.startsWith("云端 VLM 精剪") || raw.startsWith("[端侧高光曲线")) return false
        return raw.startsWith("[端侧本地工具链]") || raw.startsWith("[云端异常") ||
            raw.startsWith("AI ") || raw.contains("+ 端侧工具链") || raw.startsWith("端侧离线ASR") ||
            raw.contains("端侧小模型")
    }

    /** 片段决策依据的来源说明。 */
    fun reasonSource(reason: String, lastPlanEngine: String): String {
        val raw = reason.trim()
        if (raw.isEmpty()) return "未标注来源（片段字段为空）"
        REASON_PREFIX_SOURCES.firstOrNull { raw.startsWith(it.first) }?.let { return it.second }
        KNOWN_REASON_SOURCES.firstOrNull { raw.contains(it.first) }?.let { return it.second }
        val engine = lastPlanEngine.trim()
        return if (engine.isEmpty() || engine == PLAN_ENGINE_NONE) {
            "AI 剪辑师工具调用（项目未记录编排引擎）"
        } else {
            "AI 剪辑师工具调用（最近一次编排引擎：$engine）"
        }
    }

    private fun decisionEngineKinds(reason: String, planKinds: List<AiEngineKind>): List<AiEngineKind> {
        val raw = reason.trim()
        if (raw.isEmpty()) return listOf(AiEngineKind.UNLABELED)
        if (raw.startsWith("[端侧小模型]")) return listOf(AiEngineKind.EDGE_NARRATIVE_SLM)
        if (REASON_PREFIX_SOURCES.any { raw.startsWith(it.first) }) return listOf(AiEngineKind.OFFLINE_RULE_ORCHESTRATION)
        return when {
            raw.contains("端侧检测画质偏低") -> listOf(AiEngineKind.EDGE_CV_HEURISTIC)
            raw.contains("待叙事编排") -> listOf(AiEngineKind.UNLABELED)
            raw.contains("节拍自动对齐") -> listOf(AiEngineKind.LOCAL_TOOLCHAIN, AiEngineKind.USER_MANUAL)
            raw.contains("从素材相册跨项目复用") || raw.contains("复制片段副本") || raw.contains("已恢复默认参数") ->
                listOf(AiEngineKind.USER_MANUAL)
            raw.contains("AI 风格化定格") || raw.contains("Ken Burns") -> listOf(AiEngineKind.LOCAL_TOOLCHAIN)
            raw.contains("演示数据") -> listOf(AiEngineKind.DEMO_SYNTHETIC)
            raw.contains("分割") && !raw.startsWith("AI 分割") -> listOf(AiEngineKind.USER_MANUAL)
            else -> planKinds
        }
    }

    // ---------------------------------------------------------------------
    // 片段级：AI 改编 / 事实核对 / 素材来源
    // ---------------------------------------------------------------------

    fun clipAdaptations(
        clip: ClipEntity,
        clipCues: List<SubtitleCueEntity>,
        clipMotions: List<MotionOverlayEntity>,
        clipSfx: List<SfxEventEntity>
    ): List<String> {
        val list = mutableListOf<String>()
        if (clipCues.isNotEmpty()) {
            val bilingual = clipCues.any { it.textEn.isNotBlank() }
            list += if (bilingual) "中英双语时间轴字幕（${clipCues.size} 句）" else "时间轴字幕（${clipCues.size} 句）"
        } else if (clip.subtitleEn.isNotBlank()) {
            list += "英文字幕翻译"
        }
        if (clipCues.isEmpty() && clip.subtitleDraft.isNotBlank() && clip.subtitleDraft.trim() != clip.voiceNote.trim()) {
            list += "字幕文案改写（AI 提炼或手动编辑）"
        }
        if (clip.voiceoverText.isNotBlank()) {
            list += if (clip.voiceoverPath.isNotBlank()) "AI 旁白配音（已合成音频）" else "AI 旁白配音文案（未合成音频）"
        }
        if (clip.mediaSourceType == "ROUTE_INTERSTITIAL") {
            list += "端侧手账路线过场（纯 Kotlin Canvas 动态渲染，非生成式模型）"
        } else if (clip.isAiStylized || clip.mediaSourceType == "AI_STYLIZED") {
            list += "AI 风格化定格画面（已标注改编属性）"
        }
        if (clip.mediaSourceType == "PHOTO_MOTION") list += "静态照片 Ken Burns 运镜（本地渲染）"
        if (KenBurnsMode.fromNameSafe(clip.kenBurnsMode) != KenBurnsMode.NONE) {
            list += "运镜：${KenBurnsMode.fromNameSafe(clip.kenBurnsMode).displayName}"
        }
        if (clipMotions.isNotEmpty()) list += "矢量动效卡：${clipMotions.joinToString("、") { it.title }}"
        if (clipSfx.isNotEmpty()) list += "端侧波形合成短音效 ×${clipSfx.size}"
        if (clip.speed != 1f) list += "变速 ${"%.2f".format(Locale.US, clip.speed)}x"
        if (ClipTransition.fromNameSafe(clip.transitionType) != ClipTransition.NONE) {
            list += "转场：${ClipTransition.fromNameSafe(clip.transitionType).displayName}"
        }
        if (clip.brightness != 0f || clip.contrast != 1f || clip.saturation != 1f || clip.vignette != 0f) {
            list += "画面调色参数（亮度 / 对比 / 饱和 / 暗角）"
        }
        if (clip.rotationDeg != 0 || clip.mirrorHorizontal || clip.scaleZoom != 1f) list += "画面变换（旋转 / 镜像 / 缩放）"
        if (clip.audioFadeInMs > 0L || clip.audioFadeOutMs > 0L) list += "音频淡入 / 淡出"
        if (clip.volumeGain != 1f) list += "音量增益 ${"%.2f".format(Locale.US, clip.volumeGain)}"
        if (clip.visualTags.isNotBlank()) list += "端侧视觉语义标签：${clip.visualTags.replace(',', '、')}"
        val trimmed = clip.trimStartMs > 0L || (clip.trimEndMs > 0L && clip.trimEndMs < clip.durationMs)
        if (trimmed) list += "子段裁剪 ${trimLabel(clip)}"
        return if (list.isEmpty()) listOf("无改编（保留原片）") else list
    }

    fun factCheckLabel(verified: Int, total: Int): String = when {
        total <= 0 -> "无关联事实"
        verified >= total -> "事实核对 $verified/$total 已确认"
        verified > 0 -> "事实核对 $verified/$total 已确认（${total - verified} 条待核对）"
        else -> "有待核对事实 $total 条（尚未确认）"
    }

    fun materialSource(clip: ClipEntity): String = when {
        clip.engineTag == DemoProjectFactory.DEMO_ENGINE_TAG -> "演示素材"
        clip.engineTag.startsWith("LAN-Relay") -> "局域网接力"
        else -> when (clip.mediaSourceType) {
            "CAMERA_VIDEO" -> "现场实拍"
            "GALLERY_VIDEO" -> "相册导入"
            "PHOTO_MOTION" -> "照片运镜"
            "AI_STYLIZED" -> "AI 风格化定格"
            "ROUTE_INTERSTITIAL" -> "端侧手账路线过场（非生成式）"
            else -> clip.mediaSourceType.ifBlank { "未标注" }
        }
    }

    private fun trimLabel(clip: ClipEntity): String {
        val end = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs
        return "${sec(clip.trimStartMs)}–${sec(end)} / 原片 ${sec(clip.durationMs)}"
    }

    private fun sec(ms: Long): String = String.format(Locale.US, "%.1fs", ms / 1000f)

    // ---------------------------------------------------------------------
    // 项目级：数据流
    // ---------------------------------------------------------------------

    private fun buildDataFlowItems(
        clips: List<ClipEntity>,
        hasValidKey: Boolean,
        lastPlanEngine: String,
        planTouchedCloud: Boolean,
        planCloudFailed: Boolean,
        isAgentRun: Boolean,
        agentSentCount: Int,
        agentSentBytes: Long,
        liveSentCount: Int,
        liveSentBytes: Long,
        lanCount: Int,
        visualOcrFactCount: Int,
        chapterSentCount: Int = 0,
        chapterSentBytes: Long = 0L,
        chapterIsCloudRefined: Boolean = false,
        stanceCloudSentCount: Int = 0,
        stanceCloudSentBytes: Long = 0L
    ): List<ProjectDataFlowItem> {
        val vlmDest = "云端 VLM 接口 /chat/completions（设置中的 Base URL 与模型）"
        // 关键帧拼图条与口述文本 / 元数据总是随同一次精剪请求发送，共用同一套判定。
        fun planOrAgentStatus(): Pair<DataFlowStatus, String> = when {
            agentSentCount > 0 -> DataFlowStatus.SENT to
                "遥测记录：AI 剪辑师云端调用 $agentSentCount 次，累计 ${bytes(agentSentBytes)}"
            planCloudFailed -> DataFlowStatus.FAILED to
                "最近一次编排：$lastPlanEngine（请求已发出但未成功）"
            planTouchedCloud -> DataFlowStatus.INFERRED to
                "最近一次编排引擎「$lastPlanEngine」为云端路径；该路径不记录字节数"
            hasValidKey -> DataFlowStatus.NO_RECORD to
                "已配置云端 Key，但本项目没有云端编排或遥测记录"
            else -> DataFlowStatus.NOT_SENT to
                "未配置云端 Key：叙事精剪与 AI 剪辑师均走端侧离线规则，不上传"
        }

        val items = mutableListOf<ProjectDataFlowItem>()

        items += ProjectDataFlowItem(
            kind = "原片视频文件",
            payload = "完整原片（合成导出所需全部片段）",
            trigger = "无：Media3 合成、转码与导出均在本机完成",
            destination = "不离端（本机应用私有目录）",
            status = DataFlowStatus.NOT_SENT,
            evidence = "LocalTimelineExporter 仅读写本机文件；原片不随精剪 / 字幕请求上传"
        )

        val (sheetStatus, sheetEvidence) = planOrAgentStatus()
        items += ProjectDataFlowItem(
            kind = "关键帧拼图条",
            payload = "每段 2×3 带时间码关键帧拼图（600×360 JPEG，约 40KB/段，单次最多 8 段）",
            trigger = "运行「叙事精剪 / AI 剪辑师」且配置了云端 Key",
            destination = vlmDest,
            status = sheetStatus,
            evidence = sheetEvidence
        )

        items += ProjectDataFlowItem(
            kind = "口述文本与片段元数据",
            payload = "语音场记文本、景别、时长、裁剪区间、端侧画质分、镜头槽位标题、端侧声音高光标签与时间（启发式，仅开关开启时）、用户改剪指令",
            trigger = "与关键帧拼图条同一次请求（作为提示词文本）",
            destination = vlmDest,
            status = sheetStatus,
            evidence = sheetEvidence
        )

        val audioStatus: Pair<DataFlowStatus, String> = when {
            lastPlanEngine.contains("AI 听音逐句转录") || lastPlanEngine.contains("Whisper 语音识别") -> Pair(
                DataFlowStatus.INFERRED,
                "编排引擎标签显示已上传音轨听写：「$lastPlanEngine」"
            )
            lastPlanEngine.contains("端侧离线ASR") -> Pair(
                DataFlowStatus.NOT_SENT,
                "已用端侧离线 ASR（Paraformer）在本机听写，音频未上传"
            )
            hasValidKey -> Pair(
                DataFlowStatus.NO_RECORD,
                "仅当本机未安装端侧离线语音模型且已配置 Key 时才上传音轨；本项目无记录"
            )
            else -> Pair(DataFlowStatus.NOT_SENT, "未配置云端 Key：音轨仅在本机分析")
        }
        items += ProjectDataFlowItem(
            kind = "视频音轨（音频回退）",
            payload = "片段裁剪区间内的单声道 16kHz WAV（≤6MB 内联，或经 Whisper 接口）",
            trigger = "AI 剪辑师生成字幕时，本机未安装端侧离线语音模型且已配置云端 Key",
            destination = "云端 /chat/completions input_audio 或 /audio/transcriptions",
            status = audioStatus.first,
            evidence = audioStatus.second
        )

        val transcriptStatus: Pair<DataFlowStatus, String> = when {
            lastPlanEngine.contains("双语精译") -> Pair(
                DataFlowStatus.INFERRED,
                "编排引擎标签显示听写文本已发送用于双语精译：「$lastPlanEngine」"
            )
            hasValidKey -> Pair(
                DataFlowStatus.NO_RECORD,
                "已安装端侧离线模型并配置 Key 时会发送听写文本 + 拼图做精译；本项目无记录"
            )
            else -> Pair(DataFlowStatus.NOT_SENT, "未配置云端 Key：听写文本仅保存在本机")
        }
        items += ProjectDataFlowItem(
            kind = "端侧听写文本",
            payload = "端侧离线 ASR 听写出的原话分句文本 + 关键帧拼图",
            trigger = "已安装端侧离线语音模型且配置了云端 Key（用于英文翻译与标点修正）",
            destination = vlmDest,
            status = transcriptStatus.first,
            evidence = transcriptStatus.second
        )

        val ocrStatus: Pair<DataFlowStatus, String> = when {
            visualOcrFactCount > 0 -> Pair(DataFlowStatus.SENT, "事实核对表中有 $visualOcrFactCount 条来源为「画面识别（VISUAL_OCR）」的事实")
            isAgentRun && hasValidKey -> Pair(
                DataFlowStatus.INFERRED,
                "最近一次编排为 AI 剪辑师且已配置 Key；该路径运行后自动抽取画面文字（不记录字节数）"
            )
            hasValidKey -> Pair(DataFlowStatus.NO_RECORD, "已配置 Key，但本项目没有 AI 剪辑师运行记录")
            else -> Pair(DataFlowStatus.NOT_SENT, "未配置云端 Key：不做画面 OCR 抽取")
        }
        items += ProjectDataFlowItem(
            kind = "关键帧缩略图（画面 OCR）",
            payload = "最多 4 张片段缩略图 JPEG（附 clipId 编号）",
            trigger = "AI 剪辑师运行后自动抽取招牌 / 菜单 / 路牌文字事实（需云端 Key）",
            destination = vlmDest,
            status = ocrStatus.first,
            evidence = ocrStatus.second
        )

        items += ProjectDataFlowItem(
            kind = "实时取景帧（AI 视觉导演）",
            payload = "取景器单帧 JPEG（Base64）+ 镜头槽位标题 + 端侧画质指标",
            trigger = "拍摄页开启「AI 视觉导演」且已配置云端 Key，录制间隙按帧分析",
            destination = vlmDest,
            status = if (liveSentCount > 0) DataFlowStatus.SENT else if (hasValidKey) DataFlowStatus.NO_RECORD else DataFlowStatus.NOT_SENT,
            evidence = if (liveSentCount > 0) {
                "遥测记录：实时看图导演 $liveSentCount 次，累计 ${bytes(liveSentBytes)}"
            } else if (hasValidKey) {
                "已配置 Key；本项目没有实时看图导演的遥测记录"
            } else {
                "未配置云端 Key：取景器仅做端侧启发式分析"
            }
        )

        items += ProjectDataFlowItem(
            kind = "原片文件（文字删词回退）",
            payload = "整段原片文件（≤18MB）",
            trigger = "剪辑台片段卡打开「文字删词」，且已配置云端 Key",
            destination = "云端 /audio/transcriptions（Whisper 词级时间戳）",
            status = if (hasValidKey) DataFlowStatus.NO_RECORD else DataFlowStatus.NOT_SENT,
            evidence = if (hasValidKey) {
                "该操作不持久化引擎记录，无法确认本项目是否触发；未配置 Key 时改用端侧 RMS + 分词"
            } else {
                "未配置云端 Key：词级字幕由端侧 RMS + 分词生成"
            }
        )

        items += ProjectDataFlowItem(
            kind = "发布文案生成",
            payload = "项目标题、创作意图、最多 5 条口述 / 字幕片段、已核对事实",
            trigger = "剪辑台生成「发布文案包」且配置了云端 Key",
            destination = vlmDest,
            status = if (hasValidKey) DataFlowStatus.NO_RECORD else DataFlowStatus.NOT_SENT,
            evidence = if (hasValidKey) "该操作不持久化引擎记录，无法确认本项目是否触发" else "未配置云端 Key：文案由本地模板生成"
        )

        val voiceoverCount = clips.count { it.voiceoverPath.isNotBlank() }
        items += ProjectDataFlowItem(
            kind = "AI 配音文案（TTS）",
            payload = "旁白配音文本",
            trigger = "生成 AI 旁白配音且配置了云端 Key（失败自动回退本机 TTS）",
            destination = "云端 /audio/speech",
            status = if (hasValidKey) DataFlowStatus.NO_RECORD else DataFlowStatus.NOT_SENT,
            evidence = when {
                hasValidKey && voiceoverCount > 0 -> "已合成 $voiceoverCount 段配音，但未记录来自云端还是本机 TTS"
                hasValidKey -> "已配置 Key，但本项目没有已合成的配音"
                else -> "未配置云端 Key：使用本机离线 TTS"
            }
        )

        val relayClips = clips.count { it.contributorTag.isNotBlank() && it.contributorTag != "主机位" }
        items += ProjectDataFlowItem(
            kind = "拍剪接力（局域网）",
            payload = "原片视频文件",
            trigger = "用户主动开启手机 ↔ 平板接力（同一 Wi-Fi）",
            destination = "局域网对端设备（NSD + HTTP 直连，不经互联网）",
            status = DataFlowStatus.NOT_SENT,
            evidence = if (lanCount > 0 || relayClips > 0) {
                "局域网直传 ${maxOf(lanCount, relayClips)} 段，仅限本地网络"
            } else {
                "本项目未使用拍剪接力"
            }
        )

        val chapterStatus: Pair<DataFlowStatus, String> = when {
            chapterSentCount > 0 -> DataFlowStatus.SENT to
                "遥测记录：章节标题云端优化 $chapterSentCount 次，累计 ${bytes(chapterSentBytes)}（仅文本）"
            chapterIsCloudRefined -> DataFlowStatus.INFERRED to
                "章节来源标注为「云端优化标题」：该路径不记录字节数时按来源标注判断"
            hasValidKey -> DataFlowStatus.NO_RECORD to
                "已配置 Key，但本项目没有章节标题云端优化的遥测记录（章节切分始终在端侧）"
            else -> DataFlowStatus.NOT_SENT to "未配置云端 Key：章节切分与标题均由端侧规则生成，不上传"
        }
        items += ProjectDataFlowItem(
            kind = "章节标题与口述 / 字幕文本（章节云端优化）",
            payload = "章节标题、每章镜头景别与槽位标题、口述场记与字幕文本、已核对事实（纯文本，不含画面）",
            trigger = "剪辑台章节卡点击「云端优化标题」且配置了云端 Key",
            destination = vlmDest,
            status = chapterStatus.first,
            evidence = chapterStatus.second
        )

        val stanceStatus: Pair<DataFlowStatus, String> = when {
            stanceCloudSentCount > 0 -> DataFlowStatus.SENT to
                "遥测记录：多版本依据云端优化 $stanceCloudSentCount 次，累计 ${bytes(stanceCloudSentBytes)}（仅文本）"
            hasValidKey -> DataFlowStatus.NO_RECORD to
                "已配置 Key，但本项目没有多版本依据云端优化的遥测记录（版本派生与依据抽取始终在端侧）"
            else -> DataFlowStatus.NOT_SENT to "未配置云端 Key：多版本派生与依据摘要均由端侧规则生成，不上传"
        }
        items += ProjectDataFlowItem(
            kind = "版本角度与依据文本（多版本云端优化）",
            payload = "项目标题、版本名、立场推断摘要、各版本引用的口述评价与已核对事实文本（纯文本，不含画面）",
            trigger = "剪辑台版本卡点击「云端优化文案」且配置了云端 Key",
            destination = vlmDest,
            status = stanceStatus.first,
            evidence = stanceStatus.second
        )

        return items
    }

    // ---------------------------------------------------------------------
    // 项目级：改编汇总 / 素材 / 配乐 / 事实
    // ---------------------------------------------------------------------

    private fun buildAdaptationSummary(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        motions: List<MotionOverlayEntity>,
        sfx: List<SfxEventEntity>,
        cues: List<SubtitleCueEntity>
    ): List<String> {
        val cuesByClip = cues.groupBy { it.clipId }
        val list = mutableListOf<String>()
        val cueClips = clips.filter { cuesByClip[it.id]?.isNotEmpty() == true || it.subtitleEn.isNotBlank() }
        if (cueClips.isNotEmpty()) list += "中英双语时间轴字幕（${cueClips.size} 段，${cues.size} 句）"
        val voClips = clips.filter { it.voiceoverText.isNotBlank() }
        if (voClips.isNotEmpty()) list += "AI 旁白配音（${voClips.size} 段）"
        val stylized = clips.count { (it.isAiStylized || it.mediaSourceType == "AI_STYLIZED") && it.mediaSourceType != "ROUTE_INTERSTITIAL" }
        if (stylized > 0) list += "AI 风格化定格画面（${stylized} 段）"
        val travelogueCount = clips.count { it.mediaSourceType == "ROUTE_INTERSTITIAL" }
        if (travelogueCount > 0) list += "端侧手账路线过场（${travelogueCount} 段，非生成式模型）"
        val photoMotion = clips.count { it.mediaSourceType == "PHOTO_MOTION" }
        if (photoMotion > 0) list += "照片 Ken Burns 运镜（${photoMotion} 段）"
        if (motions.isNotEmpty()) list += "矢量动效卡（${motions.size} 张）"
        if (sfx.isNotEmpty()) list += "端侧波形合成短音效（${sfx.size} 处）"
        if (com.cuelens.app.model.ColorLutPreset.fromNameSafe(project.colorLut) != com.cuelens.app.model.ColorLutPreset.ORIGINAL) {
            list += "3D LUT 电影感调色：${com.cuelens.app.model.ColorLutPreset.fromNameSafe(project.colorLut).displayName}（项目级）"
        }
        val transitions = clips.count { ClipTransition.fromNameSafe(it.transitionType) != ClipTransition.NONE }
        if (transitions > 0) list += "片段转场（${transitions} 段）"
        val speed = clips.count { it.speed != 1f }
        if (speed > 0) list += "变速（${speed} 段）"
        val trimmed = clips.count { it.trimStartMs > 0L || (it.trimEndMs > 0L && it.trimEndMs < it.durationMs) }
        if (trimmed > 0) list += "子段裁剪（${trimmed} 段）"
        return if (list.isEmpty()) listOf("无 AI 改编（仅基础拼接）") else list
    }

    private fun materialSourceLabel(clips: List<ClipEntity>): String {
        if (clips.isEmpty()) return "本项目暂无素材"
        val groups = clips.groupBy { materialSource(it) }
        val order = listOf("现场实拍", "相册导入", "照片运镜", "AI 风格化定格", "局域网接力", "演示素材")
        val parts = order.filter { groups.containsKey(it) }.map { "$it ${groups[it]!!.size} 段" } +
            groups.keys.filter { it !in order }.map { "$it ${groups[it]!!.size} 段" }
        return parts.joinToString(" · ") + "（共 ${clips.size} 段）"
    }

    private fun bgmSourceLabel(project: ProjectEntity): String = when {
        project.customBgmPath.isNotBlank() ->
            "外部导入配乐「${project.customBgmName.ifBlank { "本地音频" }}」（公开发布前请确认版权）"
        BgmTrack.fromNameSafe(project.bgmTrack) != BgmTrack.NONE ->
            "内置原创无版权合成配乐「${BgmTrack.fromNameSafe(project.bgmTrack).displayName}」"
        else -> "未使用背景音乐（仅保留现场原声 / 合成短音效）"
    }

    private fun factCheckSummary(facts: List<FactCheckEntity>): String {
        if (facts.isEmpty()) return "本项目暂无需核对的事实"
        val verified = facts.count { it.verified }
        val ocr = facts.count { it.sourceType == "VISUAL_OCR" }
        val src = if (ocr > 0) "，其中 $ocr 条来自画面识别" else ""
        return "事实核对：已确认 $verified / 共 ${facts.size} 条（待核对 ${facts.size - verified} 条$src）"
    }

    private fun buildNotes(hasValidKey: Boolean, isAgentRun: Boolean): List<String> {
        val notes = mutableListOf(
            "片段「决策依据」直接取自片段字段 selectionReason：带方括号前缀的由端侧离线规则编排写入；无前缀的由 AI 剪辑师工具调用或拍摄时端侧检测写入。",
            "项目只记录最近一次编排引擎（lastPlanEngine）；更早的云端叙事精剪不留字节数记录，可能未计入上传统计。",
            "字幕 / 配音 / 调色 / 动效 / 裁剪等字段不记录操作者，可能由 AI 剪辑师或用户手动设置。",
            "端侧离线语音模型（Paraformer-zh-small INT8）为一次性下载，仅下载不上传任何数据。",
            "自动章节：边界与小标题由端侧确定性规则生成；仅在配置 Key 并主动点击「云端优化标题」时上传章节标题与口述 / 字幕文本（不含画面），失败回退端侧标题；章节只用于导航、文案与工程元数据，不改动成片画面。"
        )
        if (!hasValidKey) {
            notes += "当前未配置云端 Key：所有云端路径均不可用，面板中的「未上传云端」为可确定结论。"
        } else if (!isAgentRun) {
            notes += "已配置云端 Key，但「原片文件（文字删词）」「发布文案」「TTS 配音」等操作不持久化引擎记录，只能显示「本项目无上传记录」。"
        }
        return notes
    }

    private fun bytes(v: Long): String = if (v >= 1024L) String.format(Locale.US, "%.1f KB", v / 1024.0) else "$v B"

    // ---------------------------------------------------------------------
    // 导出：纯文本 / Markdown
    // ---------------------------------------------------------------------

    fun formatTimestamp(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    fun formatPlainText(report: AiTransparencyReport, generatedAtMs: Long = System.currentTimeMillis()): String = buildString {
        appendLine("【CueLens 随拍场记 · AI 决策说明】")
        appendLine("作品：${report.projectTitle}${if (report.isDemoData) "（含演示数据，非真实拍摄）" else ""}")
        appendLine("生成时间：${formatTimestamp(generatedAtMs)}")
        appendLine("云端 Key：${if (report.hasCloudKey) "已配置（${report.cloudModelLabel.ifBlank { "未填写模型名" }}）" else "未配置"}")
        appendLine("最近一次编排引擎：${report.lastPlanEngine}")
        appendLine("AI 声明：${report.aiDisclosureLabel}")
        appendLine()
        appendLine("一、数据离开设备概况")
        appendLine(report.cloudSummary)
        report.dataFlowItems.forEach { item ->
            appendLine("· ${item.kind}［${item.status.displayName}］")
            appendLine("    内容：${item.payload}")
            appendLine("    条件：${item.trigger}")
            appendLine("    去向：${item.destination}")
            appendLine("    依据：${item.evidence}")
        }
        appendLine()
        appendLine("二、素材与配乐来源")
        appendLine("素材：${report.materialSourceLabel}")
        appendLine("配乐：${report.bgmSourceLabel}")
        appendLine(report.factCheckSummary)
        appendLine()
        appendLine("三、AI 改编汇总")
        report.aiAdaptationSummary.forEach { appendLine("· $it") }
        appendLine()
        appendLine("四、片段级决策依据（入选 ${report.includedCount} / 剪掉 ${report.excludedCount}）")
        report.clipItems.forEach { clip ->
            appendLine("${clip.title} —— ${clip.decisionLabel}${if (clip.isDemoData) " · 演示数据" else ""}")
            appendLine("    依据：${clip.reason.ifBlank { "（无）" }}")
            appendLine("    来源：${clip.reasonSource}")
            appendLine("    引擎：${clip.engines.joinToString("、")}")
            appendLine("    画质：${clip.qualityLabel}｜裁剪：${clip.trimLabel}")
            appendLine("    改编：${clip.adaptations.joinToString("；")}")
            appendLine("    事实：${clip.factCheckLabel}｜素材：${clip.materialSource}")
        }
        appendLine()
        appendLine("五、自动章节与小标题（${report.chapterSourceLabel}）")
        if (report.chapterItems.isEmpty()) {
            appendLine("尚未生成章节")
        } else {
            report.chapterItems.forEach { ch ->
                appendLine("${ch.orderIndex}. ${ch.rangeLabel} ${ch.title}［${ch.sourceLabel}·${ch.clipCount} 段］")
                appendLine("    依据：${ch.reason.ifBlank { "未标注" }}")
            }
        }
        appendLine()
        appendLine("六、口径与已知限制")
        report.notes.forEach { appendLine("· $it") }
    }.trim()

    fun formatMarkdown(report: AiTransparencyReport, generatedAtMs: Long = System.currentTimeMillis()): String = buildString {
        fun cell(raw: String): String = raw.replace("|", "\\|").replace("\n", " ")
        appendLine("# CueLens AI 决策说明 · ${cell(report.projectTitle)}")
        appendLine()
        appendLine(
            "> 生成时间：${formatTimestamp(generatedAtMs)} · 演示数据：${if (report.isDemoData) "含（非真实拍摄）" else "否"} · " +
                "云端 Key：${if (report.hasCloudKey) "已配置（${cell(report.cloudModelLabel.ifBlank { "未填写模型名" })}）" else "未配置"}"
        )
        appendLine()
        appendLine("## 1. 数据离开设备概况")
        appendLine()
        appendLine("**${cell(report.cloudSummary)}**")
        appendLine()
        appendLine("- 最近一次编排引擎：`${cell(report.lastPlanEngine)}`")
        appendLine("- ${cell(report.aiDisclosureLabel)}")
        appendLine("- 出现过的引擎：${report.engineSummary.joinToString("、") { cell(it) }}")
        appendLine()
        appendLine("| 数据类别 | 内容 | 触发条件 | 去向 | 本项目状态 | 依据 |")
        appendLine("| --- | --- | --- | --- | --- | --- |")
        report.dataFlowItems.forEach { item ->
            appendLine("| ${cell(item.kind)} | ${cell(item.payload)} | ${cell(item.trigger)} | ${cell(item.destination)} | ${item.status.displayName} | ${cell(item.evidence)} |")
        }
        appendLine()
        appendLine("## 2. 素材与配乐来源")
        appendLine()
        appendLine("- 素材：${cell(report.materialSourceLabel)}")
        appendLine("- 配乐：${cell(report.bgmSourceLabel)}")
        appendLine("- ${cell(report.factCheckSummary)}")
        appendLine()
        appendLine("## 3. AI 改编汇总")
        appendLine()
        report.aiAdaptationSummary.forEach { appendLine("- ${cell(it)}") }
        appendLine()
        appendLine("## 4. 片段级决策依据（入选 ${report.includedCount} / 剪掉 ${report.excludedCount}）")
        appendLine()
        report.clipItems.forEach { clip ->
            appendLine("### ${clip.title} —— ${clip.decisionLabel}${if (clip.isDemoData) " · 演示数据" else ""}")
            appendLine()
            appendLine("- 依据：${cell(clip.reason.ifBlank { "（无）" })}")
            appendLine("- 来源：${cell(clip.reasonSource)}")
            appendLine("- 引擎：${clip.engines.joinToString("、") { cell(it) }}")
            appendLine("- 画质：${cell(clip.qualityLabel)} · 裁剪：${cell(clip.trimLabel)}")
            appendLine("- AI 改编：${clip.adaptations.joinToString("；") { cell(it) }}")
            appendLine("- 事实核对：${cell(clip.factCheckLabel)} · 素材：${clip.materialSource}")
            appendLine()
        }
        appendLine("## 5. 自动章节与小标题（${cell(report.chapterSourceLabel)}）")
        appendLine()
        if (report.chapterItems.isEmpty()) {
            appendLine("- 尚未生成章节")
        } else {
            appendLine("| 序号 | 起止 | 标题 | 来源 | 片段数 | 切分依据 |")
            appendLine("| --- | --- | --- | --- | --- | --- |")
            report.chapterItems.forEach { ch ->
                appendLine("| ${ch.orderIndex} | ${ch.rangeLabel} | ${cell(ch.title)} | ${ch.sourceLabel} | ${ch.clipCount} | ${cell(ch.reason.ifBlank { "未标注" })} |")
            }
        }
        appendLine()
        appendLine("## 6. 口径与已知限制")
        appendLine()
        report.notes.forEach { appendLine("- ${cell(it)}") }
    }.trim()
}
