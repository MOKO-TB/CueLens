package com.cuelens.app.model

/**
 * 叙事剪辑视角风格（一键切换内容重点与节奏）。
 */
enum class NarrativeStyle(
    val displayName: String,
    val description: String
) {
    GUIDE("种草攻略", "节奏利落，突出门头、特写与价格/地点真实信息"),
    DIARY("情绪日记", "舒缓沉浸，优先高曝光稳定画面与个人内心感受"),
    HUMOR("搞笑吐槽", "高能开场，优先保留真实吐槽与反转对比镜头");

    companion object {
        fun fromNameSafe(raw: String?): NarrativeStyle {
            return entries.firstOrNull { it.name == raw } ?: GUIDE
        }
    }
}

/**
 * Media3 GPU 3D Color LUT 电影感调色预设。
 */
enum class ColorLutPreset(
    val displayName: String,
    val description: String
) {
    ORIGINAL("原片自然", "保留相机原始色彩与高光层次"),
    FILM_DAILY("胶片日常", "微提对比与青暖胶片感，适合街拍与记录"),
    CLEAN_PORTRAIT("清透人像", "柔化阴影、提亮肤色与自然通透感"),
    CYBER_NIGHT("赛博夜景", "压暗高光、增强冷青高反差，适合夜景霓虹"),
    CAFE_WARM("探店暖调", "奶油暖橙色调，突出咖啡甜品美食质感");

    companion object {
        fun fromNameSafe(raw: String?): ColorLutPreset {
            return entries.firstOrNull { it.name == raw } ?: ORIGINAL
        }
    }
}

/**
 * 端侧人脸脱敏检测框（归一化坐标 0f..1f）。
 */
data class FaceRegion(
    val centerXNorm: Float,
    val centerYNorm: Float,
    val radiusNorm: Float,
    val confidence: Float,
    val timestampMs: Long,
    val isPasserby: Boolean
)

/**
 * 词级口播时间戳与口癖标记（用于文字删词剪辑）。
 */
data class WordToken(
    val index: Int,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val isFiller: Boolean = false,
    val isStutter: Boolean = false,
    val deleted: Boolean = false
)

data class ClipTranscript(
    val clipId: Long,
    val tokens: List<WordToken>,
    val engineLabel: String
)

/**
 * 局域网 NSD 发现的对端设备（手机 <-> 平板拍剪接力）。
 */
data class LanPeerDevice(
    val serviceName: String,
    val host: String,
    val port: Int
)

data class LanRelayState(
    val isReceiving: Boolean = false,
    val localAddress: String = "",
    val discoveredPeers: List<LanPeerDevice> = emptyList(),
    val statusMessage: String = "未开启接力（手机与平板接入同一 Wi-Fi 后即可互传原片）",
    val lastTransferSpeedMbps: Float = 0f
)

/**
 * 原创参数化矢量动效卡类型。
 */
enum class MotionType(val displayName: String) {
    TITLE_POP("弹入标题卡"),
    PRICE_BADGE("价格亮点标"),
    QUOTE_CARD("金句提示卡"),
    CHAPTER_BAR("章节转场条");

    companion object {
        fun fromNameSafe(raw: String?): MotionType {
            return entries.firstOrNull { it.name == raw } ?: TITLE_POP
        }
    }
}

/**
 * 端侧波形合成无版权短音效类型（移植自 SoundSynth 思想）。
 */
enum class SfxType(val displayName: String, val durationMs: Long) {
    WHOOSH("呼啸转场", 320L),
    POP("标签弹出", 160L),
    DING("重点提示", 420L),
    HIT("标题重击", 280L),
    SHIMMER("高光闪烁", 500L),
    CLICK("轻快点击", 90L);

    companion object {
        fun fromNameSafe(raw: String?): SfxType {
            return entries.firstOrNull { it.name == raw } ?: POP
        }
    }
}

/**
 * 口播静音/气口停顿区间。
 */
data class PauseInterval(
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long
)

/**
 * 端侧音频说话区间与停顿分析结果。
 */
data class SpeechAnalysisResult(
    val clipId: Long,
    val totalDurationMs: Long,
    val speechStartMs: Long,
    val speechEndMs: Long,
    val pauseGroups: List<PauseInterval>,
    val analyzedByEngine: String
)

/**
 * AI 工具调用透明执行轨迹记录。
 */
data class AgentToolStep(
    val stepIndex: Int,
    val toolName: String,
    val argsSummary: String,
    val resultSummary: String,
    val success: Boolean = true
)

/**
 * 原创无版权精确节拍配乐曲目。
 */
enum class BgmTrack(
    val displayName: String,
    val bpm: Int,
    val beatIntervalMs: Long,
    val rawName: String
) {
    NONE("无配乐", 0, 0L, ""),
    CAFE_LOFI("探店 Lo-Fi", 100, 2400L, "bgm_cafe_lofi"),
    CITY_CHILL("城市 Chill", 80, 3000L, "bgm_city_chill"),
    CAMPUS_UPBEAT("校园 Upbeat", 120, 2000L, "bgm_campus_upbeat");

    companion object {
        fun fromNameSafe(raw: String?): BgmTrack {
            return entries.firstOrNull { it.name == raw } ?: CAFE_LOFI
        }
    }
}

/**
 * 拍摄场景模板。
 */
enum class SceneTemplate(
    val displayName: String,
    val subtitle: String,
    val defaultIntent: String
) {
    FOOD_EXPLORE(
        displayName = "美食探店",
        subtitle = "门头环境 · 菜品特写 · 口感价格吐槽",
        defaultIntent = "记录一家特色小店的探店体验与真实感受"
    ),
    CITY_TRAVEL(
        displayName = "城市旅行",
        subtitle = "地标远景 · 街景漫游 · 人物同行故事",
        defaultIntent = "记录周末城市漫游的沿途见闻与情绪节奏"
    ),
    CAMPUS_EVENT(
        displayName = "校园活动",
        subtitle = "现场氛围 · 人物互动 · 高光与个人收获",
        defaultIntent = "记录社团演出或校园活动的高光与幕后细节"
    ),
    CUSTOM(
        displayName = "自定义意图",
        subtitle = "输入你的个人表达主题，生成弹性镜头清单",
        defaultIntent = "用个人视角记录今天值得回看的小事"
    )
}

/**
 * 镜头景别与语义类型。
 */
enum class ShotType(val label: String, val shortHint: String) {
    WIDE("远景/环境", "交代地点与整体空间氛围"),
    MEDIUM("中景/主体", "呈现人物动作或桌面主体布局"),
    CLOSE_UP("特写/细节", "拉近拍摄纹理、招牌、食物或表情细节"),
    INTERACTION("人物互动", "记录同伴交流、递送或现场互动瞬间"),
    TRANSITION("转场镜头", "拍一段推门、走步或遮挡移开做衔接"),
    TALKING("现场口述", "对着镜头或边拍边说一句当下真实感受");

    companion object {
        fun fromNameSafe(raw: String?): ShotType {
            return entries.firstOrNull { it.name == raw } ?: MEDIUM
        }
    }
}

/**
 * 端侧单帧实时分析指标。
 */
data class FrameMetrics(
    val sharpnessScore: Int,
    val exposureScore: Int,
    val stabilityScore: Int,
    val inferredShotType: ShotType,
    val inferenceTimeMs: Float,
    val engineTag: String = ENGINE_CV_V1,
    val lumaHistogram: List<Float> = emptyList(),
    val overexposedRatio: Float = 0f,
    /** 采样网格平均亮度（0..255），-1 表示未知；用于区分「欠曝」与「过曝」两种低曝光分。 */
    val meanLuma: Int = -1,
    /**
     * 画面色偏倾向（-1..1，正值偏暖/橙，负值偏冷/蓝），由 YUV 色度平面均值估计；
     * null 表示本帧没有色度样本（例如仅亮度分析的合成帧）。
     */
    val colorCastBias: Float? = null,
    /**
     * 端侧构图观察（主体重心 / 外接框 / 贴边 / 纹理强度，启发式估计）；
     * null 表示本帧没有构图样本（例如旧入口、合成帧或视频抽帧），此时取景教练只给水平与景别建议。
     */
    val composition: CompositionObservation? = null,
    /**
     * 自研 ONNX 美学模型给出的 0..100 美观分；null 表示本帧未经过美学模型
     * （模型不可用已回退，或来源为缩略图 / 导入视频等纯亮度路径）。
     */
    val aestheticScore: Int? = null,
    /**
     * 自研 ONNX 景别模型给出的 top-1 置信度（0..1）；null 表示本帧景别来自现有
     * EdgeINT8-MLP 手工权重网络 / 启发式规则（未启用自研 ONNX 或已回退）。
     */
    val shotConfidence: Float? = null
) {
    val overallScore: Int
        get() = ((sharpnessScore * 0.4f) + (exposureScore * 0.25f) + (stabilityScore * 0.35f)).toInt()

    val isLowQuality: Boolean
        get() = sharpnessScore < 38 || stabilityScore < 42 || exposureScore < 35

    companion object {
        const val ENGINE_CV_V1 = "EdgeCV-v1 (启发式视觉分析·待升级INT8 ONNX)"
        const val ENGINE_INT8_V2 = "EdgeINT8-MLP + FaceGuard"
        /** 自研 ONNX INT8 景别/美学模型的引擎标签前缀（完整标签带模型版本，见 assets/edge_vision/manifest.json）。 */
        const val ENGINE_ONNX_CNN_PREFIX = "EdgeONNX-CNN"

        fun empty(): FrameMetrics = FrameMetrics(
            sharpnessScore = 0,
            exposureScore = 0,
            stabilityScore = 0,
            inferredShotType = ShotType.MEDIUM,
            inferenceTimeMs = 0f,
            engineTag = ENGINE_CV_V1
        )
    }
}

/**
 * 缺口雷达状态快照。
 *
 * 任务卡 02 起由 [com.cuelens.app.edge.ShotGoalEngine] 统一生成，所有入口共用同一份匹配与排序结果：
 * - [coveredSlotIds]：有可用素材（已确认目标或可用候选）的槽位（兼容旧口径）；
 * - [confirmedSlotIds] / [inEditSlotIds] / [candidateSlotIds]：分别对应「目标已确认」「已入剪」「仅候选」；
 * - [nextSuggestedSlotId] 是「下一镜」动作的目标：已锁定时取下一个未完成目标；无缺口时指向可选补拍槽位，
 *   同时 [nextShotIsOptionalRetake] 为 true，[nextShotBasisLabel] 说明依据。
 */
data class GapRadarState(
    val totalSlots: Int,
    val completedSlots: Int,
    val completionPercent: Int,
    val nextSuggestedSlotTitle: String,
    val nextSuggestedType: ShotType,
    val radarMessage: String,
    val qualityAlert: String?,
    val missingTypes: List<ShotType>,
    val coveredSlotIds: Set<Long> = emptySet(),
    val nextSuggestedSlotId: Long? = null,
    val confirmedSlotIds: Set<Long> = emptySet(),
    val inEditSlotIds: Set<Long> = emptySet(),
    val candidateSlotIds: Set<Long> = emptySet(),
    val lockedSlotId: Long? = null,
    val optionalRetakeSlotId: Long? = null,
    val nextShotIsOptionalRetake: Boolean = false,
    val nextShotBasisLabel: String = "",
    val slotStates: List<SlotGoalState> = emptyList()
)

/**
 * 叙事粗剪中的一个时间线节拍（含精细子段裁剪区间）。
 */
data class NarrativeBeat(
    val clipId: Long,
    val orderIndex: Int,
    val reason: String,
    val subtitleDraft: String,
    val included: Boolean,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L
)

/**
 * 端侧对单段视频时间轴抽帧评估的数据点。
 */
data class ClipTimeSample(
    val timeMs: Long,
    val sharpness: Int,
    val exposure: Int,
    val stability: Int,
    val overallScore: Int
)

/**
 * 时间线快照（用于 AI 精剪后的一键撤销）。
 */
data class ClipEditSnapshot(
    val clipId: Long,
    val timelineOrder: Int,
    val includeInEdit: Boolean,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val selectionReason: String,
    val subtitleDraft: String,
    val subtitleEn: String = "",
    val voiceoverText: String = "",
    val voiceoverPath: String = "",
    val speed: Float = 1.0f,
    val transitionType: String = "NONE",
    val volumeGain: Float = 1.0f
)

/**
 * AI 剪辑师每次执行后的变更 Diff 摘要。
 */
data class DirectorCutDiff(
    val beforeDurationMs: Long,
    val afterDurationMs: Long,
    val trimmedCount: Int,
    val excludedCount: Int,
    val beatSynced: Boolean,
    val bgmLabel: String,
    val engineLabel: String,
    val highlights: List<String>
)

/**
 * 事实核对条目分类。
 */
enum class FactCategory(val label: String) {
    PLACE("地点/店名"),
    PRICE("价格/花费"),
    TIME("时间/营业"),
    OTHER("其他事实");

    companion object {
        fun fromNameSafe(raw: String?): FactCategory {
            return entries.firstOrNull { it.name == raw } ?: OTHER
        }
    }
}

/**
 * 事实核对草稿（由 VLM 或本地规则抽取）。
 */
data class FactCheckDraft(
    val category: FactCategory,
    val label: String,
    val extractedValue: String,
    val sourceClipId: Long? = null,
    val sourceType: String = "VOICE"
)

/**
 * 叙事编排结果。
 */
data class NarrativePlanResult(
    val beats: List<NarrativeBeat>,
    val facts: List<FactCheckDraft>,
    val engineLabel: String,
    val isOfflineFallback: Boolean,
    val summaryNote: String,
    val targetDurationSec: Int? = null,
    val beatSynced: Boolean = false,
    val bgmLabel: String = ""
)

/**
 * 应用外观主题模式：跟随系统 / 简约浅色 / 暗夜深色。
 */
enum class ThemeMode(val displayName: String) {
    SYSTEM("跟随系统"),
    LIGHT("简约浅色"),
    DARK("暗夜深色");

    companion object {
        fun fromNameSafe(raw: String?): ThemeMode {
            return entries.firstOrNull { it.name == raw } ?: SYSTEM
        }
    }
}

/**
 * 拍摄现场 AI 视觉导演实时指导建议。
 */
data class LiveDirectorHint(
    val sceneSeen: String,
    val liveTip: String,
    val nextAction: String,
    val matchedSlotTitle: String?,
    val engineLabel: String,
    val updatedAtMs: Long,
    val isError: Boolean = false
)

/**
 * 端云配置与可控开关。
 */
data class VlmConfig(
    val baseUrl: String = "https://open.bigmodel.cn/api/paas/v4",
    val apiKey: String = "",
    val model: String = "glm-4v-flash",
    val earphoneHintsEnabled: Boolean = false,
    val aiDisclosureEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val aiLiveDirectorEnabled: Boolean = true,
    /** 端侧基础降噪(DSP)：人声/口述原声与配音的规则 DSP 降噪，默认关闭（不影响原有行为）。 */
    val voiceEnhanceDspEnabled: Boolean = false,
    /**
     * 端侧声音高光打点（启发式 DSP）总开关：默认开启；关闭后隐藏时间线/片段/清单上的全部声音高光标记，
     * 且不纳入 AI 粗剪与高光推荐参考（已保存的分析结果与手动打点保留，重新开启即恢复）。
     */
    val soundHighlightEnabled: Boolean = true,
    /**
     * 端侧敏感信息脱敏（车牌 / 门牌地址 / 证件 / 手机屏幕通知·聊天界面，纯 Kotlin 像素启发式）总开关：
     * 默认开启；关闭后自动生成的敏感脱敏框不参与预览与导出，手动绘制 / 模板框不受影响（已保存结果保留）。
     */
    val sensitiveRedactionEnabled: Boolean = true,
    /**
     * 取景页语音口令（免触打高光点 / 锁定槽位，端侧离线 ASR 16kHz 短窗关键词匹配）总开关：
     * 默认开启；关闭后立即停止采集并释放麦克风（关键词保存在 cuelens_settings，可在取景页「口令设置」修改）。
     */
    val voiceCommandEnabled: Boolean = true,
    /**
     * 端侧小模型离线叙事规划开关（可插拔提供器 + 回退）：默认开启；无 Key 离线编排时若已安装并校验
     * 0.5B–1.5B GGUF 且注入了可用的端侧推理运行时，则优先采用小模型的分镜/口播要点/字幕文案（严格校验格式，
     * 失败回退现有端侧规则）；当前构建未集成端侧推理运行时，开启时也会如实回退端侧规则并在界面标注。
     */
    val edgeNarrativeModelEnabled: Boolean = true
) {
    val hasValidKey: Boolean
        get() = apiKey.trim().isNotEmpty() && baseUrl.trim().isNotEmpty()
}

/**
 * 成片导出与实时预览画幅比例。
 */
enum class ExportAspectRatio(
    val displayName: String,
    val ratio: Float,
    val width: Int,
    val height: Int
) {
    ORIGINAL("原画幅", 0f, 0, 0),
    PORTRAIT_9_16("竖屏 9:16", 9f / 16f, 1080, 1920),
    LANDSCAPE_16_9("横屏 16:9", 16f / 9f, 1920, 1080),
    SQUARE_1_1("方形 1:1", 1f, 1080, 1080),
    SOCIAL_3_4("社交 3:4", 3f / 4f, 1080, 1440);

    companion object {
        fun fromNameSafe(raw: String?): ExportAspectRatio {
            return entries.firstOrNull { it.name == raw } ?: ORIGINAL
        }
    }
}

/**
 * 片段入场/转场效果。
 */
enum class ClipTransition(
    val displayName: String,
    val durationMs: Long
) {
    NONE("硬切", 0L),
    FADE_BLACK("黑场渐显", 380L),
    FLASH_WHITE("闪白转场", 260L),
    CROSS_DISSOLVE("柔光叠化", 360L);

    companion object {
        fun fromNameSafe(raw: String?): ClipTransition {
            return entries.firstOrNull { it.name == raw } ?: NONE
        }
    }
}

/**
 * 发布平台文案目标。
 */
enum class PublishPlatform(val displayName: String) {
    XIAOHONGSHU("小红书"),
    BILIBILI("B站"),
    DOUYIN("抖音");

    companion object {
        fun fromNameSafe(raw: String?): PublishPlatform {
            return entries.firstOrNull { it.name == raw } ?: XIAOHONGSHU
        }
    }
}

/**
 * 防幻觉发布文案包（严格基于已核对事实）。
 */
data class PublishCopyPack(
    val platform: PublishPlatform,
    val titles: List<String>,
    val body: String,
    val hashtags: List<String>,
    val verifiedFactsUsed: List<String>,
    /** 自动章节时间戳行（「01 00:00–00:07 标题」），同时已追加到正文；未生成章节时为空。 */
    val chapterTimestamps: List<String> = emptyList(),
    /** 章节来源标注（如「端侧规则（离线）」），用于界面如实标注；无章节时为空。 */
    val chapterSourceLabel: String = ""
)

/**
 * 候选封面帧。
 */
data class CoverCandidate(
    val filePath: String,
    val score: Int,
    val timestampMs: Long,
    val clipId: Long
)

/**
 * 端侧 24 维视觉语义特征与美学评分。
 */
data class VisualSemanticProfile(
    val tags: List<String>,
    val embedding: FloatArray,
    val aestheticScore: Int,
    /** 美学分来源：自研 ONNX 模型来源与版本标签；null 表示现有启发式公式。 */
    val aestheticEngineTag: String? = null
)

/**
 * 创意定格 / 照片动态风格化预设。
 */
enum class CreativeFrameStyle(val displayName: String, val badge: String) {
    ORIGINAL("原图动态", "照片运镜"),
    COMIC_INK("漫画手绘", "AI风格化"),
    WATERCOLOR("水彩游记", "AI风格化"),
    POLAROID_FILM("拍立得定格", "创意定格");

    companion object {
        fun fromNameSafe(raw: String?): CreativeFrameStyle {
            return entries.firstOrNull { it.name == raw } ?: ORIGINAL
        }
    }
}

/**
 * 分享范围与隐私合规策略（私密留档 / 好友可见 / 公开发布）。
 */
enum class SharingScope(
    val displayName: String,
    val summary: String,
    val forceBlurPasserby: Boolean,
    val forceAiDisclosure: Boolean,
    val requireFactGate: Boolean
) {
    PRIVATE("私密留档", "保留完整原声与画面，不强制路人打码与声明", false, false, false),
    FRIENDS("好友可见", "脱敏陌生路人、保留同伴互动，自由节奏分享", true, false, false),
    PUBLIC("公开发布", "小红书/B站/抖音合规：强制路人脱敏 + AI声明 + 事实核对门禁", true, true, true);

    companion object {
        fun fromNameSafe(raw: String?): SharingScope {
            return entries.firstOrNull { it.name == raw } ?: PUBLIC
        }
    }
}

/**
 * 一材多剪 · 多分享对象与叙事视角预设。
 */
enum class AudiencePreset(
    val displayName: String,
    val style: NarrativeStyle,
    val targetSec: Int,
    val promptHint: String
) {
    FRIENDS_FUN("给好友看·互动版", NarrativeStyle.HUMOR, 25, "突出同伴互动与搞笑吐槽，节奏轻快"),
    PUBLIC_GUIDE("小红书·攻略版", NarrativeStyle.GUIDE, 30, "突出招牌特写与价格地点真实信息，信息密度高"),
    PERSONAL_DIARY("个人留档·回忆版", NarrativeStyle.DIARY, 0, "保留完整氛围空镜与细腻感受，舒缓治愈"),
    COMPANION_POV("同行伙伴视角", NarrativeStyle.HUMOR, 20, "聚焦人物互动与同行瞬间，切换同行视角叙事");

    companion object {
        fun fromNameSafe(raw: String?): AudiencePreset {
            return entries.firstOrNull { it.name == raw } ?: PUBLIC_GUIDE
        }
    }
}

/**
 * 相册 AI 记忆线索主题聚类。
 */
data class MemoryCluster(
    val id: String,
    val title: String,
    val themePrompt: String,
    val tagSummary: String,
    val clipIds: List<Long>,
    val coverThumbPath: String,
    val dateRangeLabel: String
)

/**
 * 素材授权、隐私与 AI 改动透明披露回执单。
 */
data class RightsAttributionReceipt(
    val projectTitle: String,
    val sharingScope: SharingScope,
    val originalClipCount: Int,
    val importedClipCount: Int,
    val photoMotionCount: Int,
    val aiStylizedCount: Int,
    val bgmLicenseNote: String,
    val aiModifications: List<String>,
    val verifiedFactCount: Int,
    val totalFactCount: Int,
    val passerbyBlurEnabled: Boolean,
    val aiDisclosureEnabled: Boolean
)

/**
 * 校园对比实验 / 自动化效能评测摘要指标。
 */
data class ProjectEvaluationSummary(
    val totalCreationSec: Long,
    val totalCapturedCount: Int,
    val interceptedLowQualityCount: Int,
    val wasteRatePercent: Float,
    val voiceRetainedPercent: Float,
    val avgBandwidthSavedPercent: Float,
    val p50EdgeMs: Long,
    val p95EdgeMs: Long
)

/**
 * 本地导出状态。
 */
sealed class ExportStatus {
    data object Idle : ExportStatus()
    data class Running(val progressPercent: Int) : ExportStatus()
    data class Success(
        val outputPath: String,
        val aiDisclosed: Boolean,
        val galleryUri: String? = null,
        val savedToGallery: Boolean = false,
        /** S01：本地成片已通过可读校验但写入系统相册失败时的原因；null 表示无相册失败。 */
        val galleryError: String? = null,
        /** 重试写入相册时沿用同一工程标题 / 画幅后缀，不重新合成。 */
        val galleryTitle: String = "CueLens",
        val galleryAspectTag: String = "",
        val galleryRetryInFlight: Boolean = false
    ) : ExportStatus()
    data class Failed(val message: String) : ExportStatus()
}

/**
 * OpenFilm 风格对话式 NLE 记忆条。
 */
data class AgentChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val targetClipId: Long? = null,
    val toolCallsSummary: List<String> = emptyList(),
    val diagnosticNote: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * OpenFilm `look` 风格时间轴自检诊断问题。
 */
data class TimelineDiagnosticIssue(
    val code: String,
    val message: String,
    val autoFixed: Boolean
)

/**
 * 电影级专业相机参数状态（灵感源自 Blackmagic Cam / 飓风相机）。
 */
data class ProCameraSettings(
    val enabled: Boolean = false,
    val isoManual: Int? = null,          // null = AUTO，否则 50..6400
    val shutterDenominator: Int? = null, // null = AUTO，否则 e.g. 24/48/50/60/120/250/500/1000/2000
    val wbKelvin: Int? = null,           // null = AUTO，否则 2800..8000
    val evIndex: Int = 0,                // -4..+4
    val focusDistance: Float? = null,    // null = AF，否则 0.0f(无穷远)..10.0f(微距 diopters)
    val focalMmLabel: String = "24mm",
    val previewLut: ColorLutPreset = ColorLutPreset.ORIGINAL,
    val fps: Int = 30,
    val resolutionLabel: String = "1080P",
    val shutterAngle180Lock: Boolean = false,
    val aeLocked: Boolean = false,
    val awbLocked: Boolean = false,
    val stabilizationEnabled: Boolean = true,
    val torchEnabled: Boolean = false,
    val logFlatPreview: Boolean = false,
    val showHistogram: Boolean = true,
    val showZebra: Boolean = false,
    val showFocusPeaking: Boolean = false,
    val frameGuide: CinemaFrameGuide = CinemaFrameGuide.OFF
)

/**
 * AI 配参所依据的光线分区（经时间窗聚合 + 滞回后判定）。
 */
enum class LightingZone(val label: String) {
    DARK("弱光"),
    NORMAL("自然光"),
    BRIGHT("高光");
}

/**
 * AI 配参所依据的运动分区（经时间窗聚合 + 滞回后判定）。
 */
enum class MotionZone(val label: String) {
    STEADY("稳定"),
    MOVING("动态");
}

/**
 * 配参建议卡中的单项：before → after + 数值化依据。
 */
data class AiAdviceItem(
    val key: String,
    val label: String,
    val before: String,
    val after: String,
    val rationale: String,
    /** 用户已锁定（AE-L / WB-L / 180° 快门角锁）或设备不支持：保持原值不改动。 */
    val locked: Boolean = false,
    val changed: Boolean = false
)

/**
 * AI 智能配参推荐结果。
 *
 * 推荐值来自 [com.cuelens.app.edge.AiCameraAdviceEngine]：基于 1~2 秒多帧聚合后的稳定指标与场景模板推导，
 * 并已夹取到设备能力范围、尊重用户锁定项；[items] 逐项给出 before→after 与依据，供建议卡展示。
 */
data class AiCameraAdvice(
    val recommendedIso: Int,
    val recommendedShutterDenom: Int,
    val recommendedKelvin: Int,
    val recommendedEvIndex: Int,
    val recommendedLut: ColorLutPreset,
    val reason: String,
    val recommendedFps: Int = 30,
    val recommended180Lock: Boolean = true,
    val recommendedStabilization: Boolean = true,
    val lightingZone: LightingZone = LightingZone.NORMAL,
    val motionZone: MotionZone = MotionZone.STEADY,
    /** 数值化证据摘要（测光 / 抖动 / 清晰度 / 景别 / 偏色 / 模板 / 槽位）。 */
    val evidenceSummary: String = "",
    /** 证据一致性 0..100：各指标在时间窗内的离散度越低越高。 */
    val consistency: Int = 100,
    val sampleCount: Int = 1,
    val windowMs: Long = 0L,
    val items: List<AiAdviceItem> = emptyList(),
    /** 设备支持手动 ISO / 快门；false 时应用层会回退为自动曝光 + EV。 */
    val manualExposureRecommended: Boolean = true,
    /** 设备支持手动白平衡；false 时应用层会保留 AWB。 */
    val manualWhiteBalanceRecommended: Boolean = true,
    /** 快门角说明（如 "180°" / "216°（弱光放宽）"）。 */
    val shutterAngleLabel: String = "180°"
)

/**
 * 电影画幅安全框预设。
 */
enum class CinemaFrameGuide(val displayName: String, val aspectRatio: Float) {
    OFF("关闭", 0f),
    SCOPE_239("2.39:1 宽银幕", 2.39f),
    WIDESCREEN_16_9("16:9", 16f / 9f),
    VERTICAL_9_16("9:16 竖屏框", 9f / 16f),
    SQUARE_1_1("1:1 方画幅", 1f);

    companion object {
        fun fromNameSafe(raw: String?): CinemaFrameGuide =
            entries.firstOrNull { it.name == raw } ?: OFF
    }
}

/**
 * 关键帧静态/动态 Ken Burns 运镜预设。
 */
enum class KenBurnsMode(val displayName: String) {
    NONE("无运镜"),
    ZOOM_IN("缓慢推进"),
    ZOOM_OUT("缓慢拉远"),
    PAN_LEFT("柔和左移"),
    PAN_RIGHT("柔和右移");

    companion object {
        fun fromNameSafe(raw: String?): KenBurnsMode =
            entries.firstOrNull { it.name == raw } ?: NONE
    }
}

/**
 * 成片双语字幕样式预设。
 */
enum class SubtitleStylePreset(val displayName: String) {
    CLASSIC_DARK("经典黑底"),
    CINEMA_YELLOW("电影黄字"),
    MINIMAL_WHITE("极简纯白"),
    VARIETY_STROKE("综艺描边");

    companion object {
        fun fromNameSafe(raw: String?): SubtitleStylePreset =
            entries.firstOrNull { it.name == raw } ?: CLASSIC_DARK
    }
}
