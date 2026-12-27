package com.cuelens.app.diagnosis

import com.cuelens.app.edge.ChapterCodec

/** 成片诊断的纯文本格式化（供卡片 / 弹窗 / 导出说明共用；不依赖 Compose / Android）。 */
object FilmDiagnosisFormat {

    /** 定位行：片段号 + 成片时间范围 +（原意提示时）原句时间范围；不可靠时明确标注。 */
    fun locationLabel(item: DiagnosisItem): String {
        val parts = buildList {
            item.clipNumber?.let { add("片段 #$it") }
            val start = item.timelineStartMs
            val end = item.timelineEndMs
            if (start != null && end != null && end > start) {
                add("成片 ${ChapterCodec.formatTimestamp(start)}–${ChapterCodec.formatTimestamp(end)}")
            } else if (start != null) {
                add("成片 ${ChapterCodec.formatTimestamp(start)}")
            }
            if (item.id.startsWith("meaning:")) {
                val sourceStart = item.sourceStartMs
                val sourceEnd = item.sourceEndMs
                if (sourceStart != null && sourceEnd != null && sourceEnd > sourceStart) {
                    add("原句 ${ChapterCodec.formatTimestamp(sourceStart)}–${ChapterCodec.formatTimestamp(sourceEnd)}")
                }
            }
        }
        val base = if (parts.isEmpty()) "未定位到具体片段" else parts.joinToString(" · ")
        return if (item.locationReliable) base else "无法可靠定位（$base）"
    }

    /** 来源摘要：规则检测 / 云端建议分开标识，多个来源用「+」连接（云端来源本身已标明类型，不重复前缀）。 */
    fun sourceSummary(item: DiagnosisItem): String {
        val sources = item.evidence.joinToString(" + ") { evidence ->
            "${evidence.source.label}（${evidence.originalStatus}）"
        }
        return if (item.hasCloudSource && !item.hasRuleSource) sources else "${item.sourceKindLabel} · $sources"
    }

    /** 卡片用简短来源：规则检测 · 来源 A + 来源 B；纯云端建议只显示「云端建议」。 */
    fun sourceKindAndLabels(item: DiagnosisItem): String =
        if (item.hasCloudSource && !item.hasRuleSource) {
            "云端建议"
        } else {
            "${item.sourceKindLabel} · ${item.sourceLabels.joinToString(" + ")}"
        }

    /** 原始依据单行：来源 · 类型 · 原始项 ID · 原状态。 */
    fun evidenceHeadline(evidence: DiagnosisEvidence): String =
        if (evidence.source.isCloud) {
            "${evidence.source.label} · ${evidence.sourceItemId} · 原状态：${evidence.originalStatus}"
        } else {
            "${evidence.source.label} · ${evidence.source.kindLabel} · ${evidence.sourceItemId} · 原状态：${evidence.originalStatus}"
        }
}
