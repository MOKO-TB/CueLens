package com.cuelens.app.edge

import com.cuelens.app.model.FrameMetrics

/**
 * 端侧视觉分析抽象接口。
 *
 * Phase 1 默认使用纯像素 CV 实现 [EdgeFrameAnalyzer]；
 * Phase 2 可无缝替换为基于 ONNX Runtime Mobile (INT8) 的景别/美学推理后端。
 */
interface EdgeVisionBackend {
    val backendTag: String

    fun analyzeLuma(
        lumaData: ByteArray,
        width: Int,
        height: Int,
        previousSample: ByteArray?
    ): EdgeAnalysisOutput
}

data class EdgeAnalysisOutput(
    val metrics: FrameMetrics,
    val currentSample: ByteArray
)
