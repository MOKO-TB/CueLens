package com.cuelens.app.factledger

import org.json.JSONObject

/**
 * 跨片段事实裁决的持久化编解码（纯 Kotlin + org.json，可 JVM 单测）。
 *
 * 持久化位置：`ProjectEntity.factLedgerJson`。结构：
 * `{"v":1,"decisions":{"<issueKey>":{"resolution":"ADOPTED|UNDETERMINED","adoptedValue":"…","decidedAtMs":123}}}`
 *
 * 解码宽容：空串 / 非法 JSON / 未知裁决名一律安全降级（不丢数据、不崩溃）；
 * issueKey 为内容派生稳定键（见 [FactLedgerEngine.issueKey]），事实行重建后裁决仍可回挂。
 */
object FactLedgerCodec {

    private const val VERSION = 1

    fun encode(decisions: Map<String, CrossFactAdjudication>): String {
        if (decisions.isEmpty()) return ""
        val obj = JSONObject()
        decisions.forEach { (key, decision) ->
            obj.put(
                key,
                JSONObject()
                    .put("resolution", decision.resolution.name)
                    .put("adoptedValue", decision.adoptedValue)
                    .put("decidedAtMs", decision.decidedAtMs)
            )
        }
        return JSONObject().put("v", VERSION).put("decisions", obj).toString()
    }

    fun decode(raw: String?): Map<String, CrossFactAdjudication> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw).optJSONObject("decisions") ?: return emptyMap()
            val out = linkedMapOf<String, CrossFactAdjudication>()
            obj.keys().forEach { key ->
                val o = obj.optJSONObject(key) ?: return@forEach
                val resolution = CrossFactResolution.fromNameSafe(o.optString("resolution"))
                if (resolution == CrossFactResolution.PENDING) return@forEach
                out[key] = CrossFactAdjudication(
                    resolution = resolution,
                    adoptedValue = o.optString("adoptedValue", ""),
                    decidedAtMs = o.optLong("decidedAtMs", 0L)
                )
            }
            out
        }.getOrDefault(emptyMap())
    }
}
