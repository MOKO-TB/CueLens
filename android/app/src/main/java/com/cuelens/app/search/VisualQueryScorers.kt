package com.cuelens.app.search

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.semantic.SemanticRetrievalService
import java.util.Locale

/**
 * 统一检索的画面语义加分边界（可插拔 + 回退，纯 Kotlin）。
 *
 * 基础画面打分（景别 / 标签 / 24 维原型余弦）始终由 [UnifiedSearchEngine] 完成；
 * 本接口只负责「额外神经语义分」：MobileCLIP 启用且查询与片段均有 512 维缓存向量时
 * 返回校准后的加分与依据，否则返回 null（引擎如实回退，不混算向量、不伪造语义效果）。
 */
interface VisualQueryScorer {
    val engineLabel: String
    val isNeural: Boolean

    /** 额外语义分（已校准加权）与可解释依据；不可用返回 null。 */
    fun extraScore(query: String, clip: ClipEntity): Pair<Float, String>?
}

/** 默认回退：MobileCLIP 未启用，仅用现有 24 维特征 + 标签 + 关键词规则。 */
object LegacyVisualQueryScorer : VisualQueryScorer {
    override val engineLabel: String = "24 维端侧画面特征 + 标签 + 关键词规则（离线回退）"
    override val isNeural: Boolean = false
    override fun extraScore(query: String, clip: ClipEntity): Pair<Float, String>? = null
}

/**
 * MobileCLIP 适配器：委托现有 [SemanticRetrievalService]（相册同款路由与校准），
 * 不改变相册筛选 / 搜索与回退行为；查询编码失败或片段无缓存向量时返回 null。
 */
class MobileClipVisualQueryScorer(
    private val service: SemanticRetrievalService
) : VisualQueryScorer {
    override val engineLabel: String
        get() = service.engineInfo().displayName
    override val isNeural: Boolean
        get() = service.isNeuralActive()

    override fun extraScore(query: String, clip: ClipEntity): Pair<Float, String>? {
        val cos = service.neuralCosine(query, clip) ?: return null
        val scoring = service.engineInfo().scoring
        val calibrated = scoring.calibrate(cos) * scoring.semanticWeight
        val evidence = String.format(
            Locale.US,
            "MobileCLIP 语义余弦 %.2f → 校准加分 +%.2f（512 维缓存向量）",
            cos, calibrated
        )
        return calibrated to evidence
    }
}
