package com.cuelens.app.export

import java.util.Locale

/**
 * S01 · 导出失败可恢复的纯逻辑（无 Android 依赖，JVM 可测）：
 * - 识别模拟器 `c2.goldfish.h264.decoder` 的 obsolete surface / 解码器 surface 回收类失败；
 * - 兼容重试预算最多 1 次（只对上述失败特征生效，非所有失败一律重试）；
 * - 唯一临时输出文件名 / 唯一成片文件名（不覆盖旧成片）；
 * - 统一失败文案前缀，供横幅区分「合成失败」与「本地成功但相册保存失败」。
 */
object ExportRecoveryLogic {

    /** 兼容重试最多一次：首次失败后重跑一次统一输入规格的合成，再失败则如实报错。 */
    const val MAX_COMPATIBILITY_RETRIES = 1

    /** 唯一临时输出前缀（隐藏文件，仅位于应用外部 Movies/CueLens 工作目录，不写入系统相册）。 */
    const val TEMP_FILE_PREFIX = ".cuelens_export_tmp_"

    private val strongSurfaceMarkers = listOf(
        "obsolete surface",
        "non-initialized(obsolete)",
        "non-initialized",
        "codec reported err 0xe/14",
        "unknown error -14",
        "invalid to call at released state",
        "released state",
        "export error after export ended"
    )

    private val codecContextMarkers = listOf(
        "c2.goldfish",
        "mediacodec",
        "codec exception",
        "name=c2.goldfish"
    )

    /**
     * 是否为解码器 surface / codec 回收类失败（可进入一次兼容重试）。
     * 不把「源素材缺失」「相册被拒」「没有可导出片段」等普通失败误判为可重试。
     */
    fun isCodecSurfaceFailure(message: String?): Boolean {
        val raw = message?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val lower = raw.lowercase(Locale.US)
        if (strongSurfaceMarkers.any { lower.contains(it) }) return true
        val hasCodecContext = codecContextMarkers.any { lower.contains(it) }
        return hasCodecContext && (lower.contains("export error after export ended") || lower.contains("codec"))
    }

    /** [retriesUsed] 为已经发生的兼容重试次数；最多只再允许一次。 */
    fun shouldRetryWithCompatibility(message: String?, retriesUsed: Int): Boolean {
        if (retriesUsed < 0 || retriesUsed >= MAX_COMPATIBILITY_RETRIES) return false
        return isCodecSurfaceFailure(message)
    }

    /** 唯一临时输出文件名（同一毫秒 / 并发 / 重试之间也不会冲突；不覆盖任何旧成片）。 */
    fun tempFileName(timestampMs: Long, nonce: String, aspectTag: String = ""): String {
        val safeNonce = nonce.filter { it.isLetterOrDigit() }.take(24).ifEmpty { "run" }
        val safeTag = aspectTag.trim().trim('_', '-').filter { it.isLetterOrDigit() }
        val tagPart = if (safeTag.isEmpty()) "" else "_$safeTag"
        return "${TEMP_FILE_PREFIX}${timestampMs}_${safeNonce}${tagPart}.mp4"
    }

    /**
     * 唯一成片文件名：保持既有 `cuelens_<ts>[_<tag>].mp4` 命名；
     * 若同名已存在（旧成片 / 并发），在 `.mp4` 前追加 `_2`、`_3`…，绝不覆盖旧成片。
     */
    fun finalFileName(timestampMs: Long, aspectTag: String = "", exists: (String) -> Boolean): String {
        val first = BatchExportLogic.buildExportFileName(timestampMs, aspectTag)
        if (!exists(first)) return first
        val stem = first.removeSuffix(".mp4")
        var suffix = 2
        while (true) {
            val candidate = "${stem}_$suffix.mp4"
            if (!exists(candidate)) return candidate
            suffix += 1
        }
    }

    /** 统一给合成失败补上「合成失败：」前缀（已是该前缀则不重复），供界面横幅直接展示原因。 */
    fun formatCompositionFailure(raw: String?): String {
        val base = raw?.trim().orEmpty().ifEmpty { "未知错误" }
        return if (base.startsWith("合成失败") || base.startsWith("换画面导出失败")) base else "合成失败：$base"
    }

    /** 本地成片已通过校验但相册写入失败时的兜底原因。 */
    fun formatGalleryFailure(raw: String?): String =
        raw?.trim().orEmpty().ifEmpty { "写入系统相册失败（未返回具体原因）" }

    /**
     * 拼接异常及其 cause 链的消息，供失败特征识别使用。
     * Media3 的 `onError` 只给出外层 `ExportException("Asset loader error")`，
     * 真正的解码器 / surface 原因在 cause 链里（如 `Invalid to call at Released state`）。
     */
    fun throwableChain(t: Throwable?): String {
        val parts = mutableListOf<String>()
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 8) {
            val msg = cur.message?.trim().orEmpty()
            if (msg.isNotEmpty() && parts.none { it == msg }) parts += msg
            cur = cur.cause
            depth += 1
        }
        return parts.joinToString(" | ")
    }

    /**
     * 面向失败横幅的简明原因：优先取 cause 链中最具体的解码器 / surface 原因；
     * 若只有 Media3 的 `Codec exception: CodecInfo{...}` 长串，则压缩为解码器名称，避免整屏 JSON。
     */
    fun failureDetail(t: Throwable?, fallback: String? = null): String {
        val chain = mutableListOf<String>()
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 8) {
            val msg = cur.message?.trim().orEmpty()
            if (msg.isNotEmpty() && chain.none { it == msg }) chain += msg
            cur = cur.cause
            depth += 1
        }
        val preferred = chain.lastOrNull { msg ->
            val lower = msg.lowercase(Locale.US)
            strongSurfaceMarkers.any { lower.contains(it) } || lower.contains("codec exception") || lower.contains("codec reported")
        }
        val chosen = preferred
            ?: chain.lastOrNull { !it.contains("Asset loader error", ignoreCase = true) }
            ?: chain.lastOrNull()
            ?: fallback?.trim().orEmpty().ifEmpty { "未知错误" }
        if (chosen.contains("CodecInfo{") && chosen.contains("name=")) {
            val name = chosen.substringAfter("name=").substringBefore(",").substringBefore("}").trim()
            if (name.isNotEmpty()) return "解码器异常（$name）"
        }
        return chosen.take(240)
    }
}
