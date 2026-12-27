package com.cuelens.app.refstyle

import com.cuelens.app.preset.RecipePreset

/**
 * 参考片风格临摹（Reference Style Transfer）数据模型。
 *
 * 隐私边界：只保存从参考片提取的「统计风格参数」（节奏 / 颜色 / 运动 / 音频节拍），
 * 不复制参考片画面、音频或任何原始媒体内容到项目；参考片本身不进入素材库。
 */

/** 单个采样帧的低层统计（纯数值，不含像素内容）。 */
data class RefFrameSample(
    val timeMs: Long,
    /** 平均亮度 0..255。 */
    val meanLuma: Float,
    /** 色温倾向 (R-B)/255，-1..1：正偏暖 / 负偏冷。 */
    val warmBias: Float,
    /** 平均饱和度 0..1（(max-min)/max 均值）。 */
    val saturation: Float,
    /** 16 bin 归一化亮度直方图。 */
    val lumaHistogram: List<Float>,
    /** 与上一采样帧的平均绝对亮度差 / 255（0..1），首帧为 0。 */
    val motionEnergy: Float,
    /** 亮度加权水平质心 0..1（用于平移倾向估计）。 */
    val centroidX: Float
)

/** 检测到的镜头切点：硬切或渐变叠化。 */
data class RefShotCut(
    val timeMs: Long,
    val isDissolve: Boolean
)

/** 镜头切分与节奏统计。 */
data class ReferenceRhythmStats(
    val durationMs: Long,
    val shotCount: Int,
    val avgShotMs: Long,
    val cutsPerMinute: Float,
    val hardCutCount: Int,
    val dissolveCount: Int,
    /** 叠化 / 渐变切点占全部切点比例 0..1（无切点为 0）。 */
    val transitionRatio: Float
)

/** 主色 / 色温 / 明暗统计。 */
data class ReferenceColorStats(
    val meanLuma: Float,
    val warmBias: Float,
    val saturation: Float,
    /** 帧间亮度离散度 0..1（越大对比 / 明暗起伏越强）。 */
    val contrast: Float,
    /** 中文色调标签，如「暖调 · 明亮」。 */
    val toneLabel: String
)

/** 运动 / 运镜倾向统计（启发式，非光流）。 */
data class ReferenceMotionStats(
    val meanMotion: Float,
    /** 水平平移倾向 -1..1：正右移 / 负左移。 */
    val panBias: Float,
    val tendencyLabel: String
)

/** 参考片音轨节拍统计。 */
data class ReferenceAudioStats(
    val hasAudio: Boolean,
    val bpm: Int,
    /** 节拍密度：检测到的节拍数 / 分钟。 */
    val beatsPerMinute: Float,
    val beatCount: Int
)

/** 可编辑的风格配方（映射自参考片统计，全部为现有 preset 体系内的合法枚举名）。 */
data class ReferenceStyleRecipe(
    /** 建议单镜头时长（毫秒），已按 BPM 半拍吸附（有音轨时）。 */
    val suggestedShotMs: Long,
    /** ColorLutPreset 名称。 */
    val colorLut: String,
    /** ClipTransition 名称（转场倾向）。 */
    val transition: String,
    /** BgmTrack 名称（按 BPM 最近匹配）。 */
    val bgmTrack: String,
    /** SubtitleStylePreset 名称。 */
    val subtitleStyle: String,
    /** 风格标签（端侧统计推导或云端 VLM 补充）。 */
    val styleTags: List<String> = emptyList(),
    /** 标签来源标注：「端侧启发式」或「云端 VLM (模型名)」。 */
    val tagSource: String = ReferenceStyleAnalyzer.TAG_SOURCE_EDGE
)

/** 一次参考片解析的完整报告：提取特征 + 映射参数 + 依据 + 引擎来源。 */
data class ReferenceStyleReport(
    val analyzedAtMs: Long,
    val durationMs: Long,
    val frameSampleCount: Int,
    val rhythm: ReferenceRhythmStats,
    val color: ReferenceColorStats,
    val motion: ReferenceMotionStats,
    val audio: ReferenceAudioStats,
    val recipe: ReferenceStyleRecipe,
    /** 每条映射参数的推导依据（如实披露启发式规则）。 */
    val basisLines: List<String>,
    /** 引擎来源标注（端侧启发式 / 端侧 + 云端 VLM）。 */
    val engineLabel: String,
    /** 云端失败回退说明；null 表示未请求云端或云端成功。 */
    val cloudFallbackNote: String? = null
)

/** 剪辑台「参考片风格临摹」UI 状态。 */
data class ReferenceStyleUiState(
    val isAnalyzing: Boolean = false,
    val progressText: String? = null,
    val report: ReferenceStyleReport? = null,
    val message: String? = null
)

/** 报告 → 可复用剪辑配方预设（复用 RecipePreset 体系，可在任意项目一键套用）。 */
fun ReferenceStyleRecipe.toRecipePreset(id: String, name: String): RecipePreset = RecipePreset(
    id = id,
    name = name,
    colorLut = colorLut,
    subtitleStyle = subtitleStyle,
    bgmTrack = bgmTrack,
    aspectRatio = "ORIGINAL",
    ambienceType = "OFF",
    progressBarEnabled = true
)
