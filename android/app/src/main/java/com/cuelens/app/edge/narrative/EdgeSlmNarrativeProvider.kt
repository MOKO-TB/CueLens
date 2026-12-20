package com.cuelens.app.edge.narrative

import kotlinx.coroutines.CancellationException

/**
 * 默认的端侧小模型叙事规划提供器：
 * 依次检查「设置开关 → 已校验模型 → 推理运行时」→ 构建提示词（含 JSON Schema）→ 调用 [EdgeNarrativeModelRunner]
 * → 用 [EdgeNarrativeProtocol] 严格校验 → 成功返回 [EdgeNarrativeProviderResult.Success]，否则给出稳定错误码与可读原因。
 *
 * 注意：[plan] 只负责「调用模型并校验协议」，与规则底稿的合并 / 回退由 [EdgeNarrativePlanner] 负责。
 */
class EdgeSlmNarrativeProvider(
    private val runner: EdgeNarrativeModelRunner,
    private val model: InstalledEdgeNarrativeModel?,
    private val enabled: Boolean = true,
    private val providerId: String = "edge-slm"
) : EdgeNarrativeProvider {

    override val info: EdgeNarrativeProviderInfo
        get() {
            val runtimeReason = if (runner.available) null else {
                runner.unavailableReason?.takeIf { it.isNotBlank() } ?: "端侧推理运行时不可用"
            }
            val modelInstalled = model != null
            val available = enabled && modelInstalled && runtimeReason == null
            val code: String?
            val reason: String?
            when {
                !enabled -> {
                    code = "DISABLED"
                    reason = "设置中已关闭端侧小模型叙事规划，离线编排直接使用端侧规则"
                }
                runtimeReason != null && !modelInstalled -> {
                    code = "RUNTIME_UNAVAILABLE"
                    reason = "$runtimeReason；同时尚未下载或导入端侧叙事模型"
                }
                runtimeReason != null -> {
                    code = "RUNTIME_UNAVAILABLE"
                    reason = runtimeReason
                }
                !modelInstalled -> {
                    code = "NO_MODEL"
                    reason = "尚未下载或导入端侧叙事模型（0.5B–1.5B GGUF）"
                }
                else -> {
                    code = null
                    reason = null
                }
            }
            val statusText = when {
                available -> "端侧小模型已就绪：${model!!.displayName}（${EdgeNarrativeModelCatalog.formatMb(model.bytes)}MB，本机离线推理）"
                !enabled -> "已关闭端侧小模型叙事规划：离线编排直接使用端侧规则，不调用模型"
                else -> "未启用端侧小模型：$reason；离线编排将回退现有端侧规则并如实标注"
            }
            return EdgeNarrativeProviderInfo(
                providerId = providerId,
                displayName = "端侧小模型离线叙事规划",
                enabled = enabled,
                modelInstalled = modelInstalled,
                runtimeAvailable = runtimeReason == null,
                available = available,
                modelId = model?.modelId.orEmpty(),
                modelDisplayName = model?.displayName.orEmpty(),
                statusText = statusText,
                unavailableReason = reason,
                unavailableCode = code,
                runtimeReason = runtimeReason
            )
        }

    override suspend fun plan(request: EdgeNarrativeRequest): EdgeNarrativeProviderResult {
        val current = info
        if (!current.available) {
            return EdgeNarrativeProviderResult.Failure(
                code = current.unavailableCode ?: "UNAVAILABLE",
                reason = current.unavailableReason ?: current.statusText
            )
        }
        val genRequest = EdgeNarrativePromptBuilder.buildGenerationRequest(request)
        val startNs = System.nanoTime()
        val generation = try {
            runner.generate(genRequest)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val elapsed = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            return EdgeNarrativeProviderResult.Failure(
                code = "RUNNER_EXCEPTION",
                reason = "端侧推理运行时异常：${e.message ?: e.javaClass.simpleName}",
                latencyMs = elapsed
            )
        }
        val elapsed = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
        val latency = if (generation.latencyMs > 0L) generation.latencyMs else elapsed
        val text = generation.text
        if (text.isNullOrBlank()) {
            return EdgeNarrativeProviderResult.Failure(
                code = "GENERATION_FAILED",
                reason = generation.error?.takeIf { it.isNotBlank() } ?: "端侧模型未返回文本",
                latencyMs = latency
            )
        }
        return when (val parsed = EdgeNarrativeProtocol.parseAndValidate(text, request)) {
            is EdgeNarrativeParseResult.Valid -> EdgeNarrativeProviderResult.Success(
                plan = parsed.plan,
                latencyMs = latency,
                promptTokens = generation.promptTokens,
                completionTokens = generation.completionTokens,
                rawExcerpt = text.trim().take(200)
            )
            is EdgeNarrativeParseResult.Invalid -> EdgeNarrativeProviderResult.Failure(
                code = parsed.error.code,
                reason = "端侧小模型输出未通过协议校验（${parsed.error.code}）：${parsed.error.message}",
                latencyMs = latency,
                rawExcerpt = parsed.rawExcerpt
            )
        }
    }
}
