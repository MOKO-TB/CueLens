package com.cuelens.app.receipt

import com.cuelens.app.edge.ChapterCodec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 可验证创作回执 / 成片数据护照 · 纯 Kotlin 易读文本、Markdown 与可打印 HTML 格式化。
 *
 * 三种格式内容口径一致，全部来自 [CreationReceipt] 的真实字段；不输出本机目录、账号或私钥
 * （数字签名公钥与指纹为公开验证信息，随回执输出）。
 * 说明：工程未引入 PDF 生成依赖，PDF 由「可打印 HTML 在浏览器中打印 / 另存为 PDF」或
 * 浏览器打印 Markdown 代替；HTML 为自包含文件（内联 CSS、无外部资源、无联网请求）。
 */
object CreationReceiptFormatter {

    // ---------------------------------------------------------------------
    // 展示辅助
    // ---------------------------------------------------------------------

    /** 与章节时间戳一致的「mm:ss」/「h:mm:ss」口径（四舍五入到秒）。 */
    fun formatClock(ms: Long): String = ChapterCodec.formatTimestamp(ms)

    /** 精确到 0.1 秒的时长文案（如「4.0 秒」）。 */
    fun formatSeconds(ms: Long): String = String.format(Locale.US, "%.1f 秒", ms.coerceAtLeast(0L) / 1000.0)

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            else -> "$safe B"
        }
    }

    fun formatUtcTimestamp(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(ms))

    fun formatDurationSummary(ms: Long): String = "${formatClock(ms)}（${formatSeconds(ms)} / $ms ms）"

    fun shortHash(hash: String?, chars: Int = 16): String {
        if (hash.isNullOrBlank()) return "不可用"
        val n = chars.coerceIn(4, hash.length)
        return hash.take(n) + if (hash.length > n) "…" else ""
    }

    fun buildStickerFileNamePrefix(receipt: CreationReceipt): String {
        val safeNo = receipt.receiptNo.replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(28).ifBlank { "Receipt" }
        return "CueLens_Receipt_$safeNo"
    }

    private fun sourceHashText(src: ReceiptSourceItem): String =
        if (src.hashStatus == ReceiptDigestStatus.HASHED && !src.sha256.isNullOrBlank()) {
            "SHA-256：${src.sha256}"
        } else {
            "SHA-256：不可用（${src.hashStatus.label}：${src.hashDetail.ifBlank { "未提供" }}）"
        }

    private fun exportedVideoText(ev: ReceiptExportedVideo): String {
        val d = ev.digest
        if (!ev.exported) return "尚未导出成片（${d.detail.ifBlank { "本回执基于当前时间线快照" }}）"
        val hashText = if (d.hasHash) "SHA-256：${d.sha256}" else "SHA-256：不可用（${d.status.label}：${d.detail.ifBlank { "未提供" }}）"
        return "${d.fileName} ｜ ${formatBytes(d.sizeBytes)}（${d.sizeBytes} 字节）｜ $hashText"
    }

    private fun mp4StatusLabel(embedded: Boolean): String =
        if (embedded) "已写入（回执编号 + AI 辅助声明）" else "未写入"

    private fun factLine(fact: ReceiptFactItem): String = buildString {
        append("[${fact.category}] ${fact.label} = ${fact.value.ifBlank { "（空）" }}")
        append(" ｜ 来源：${fact.sourceTypeLabel}")
        append(" ｜ 状态：${fact.statusLabel}")
        append(" ｜ 画面核对：${fact.conflictStateLabel}")
        if (fact.note.isNotBlank()) append(" ｜ 说明：${fact.note}")
    }

    private fun engineText(receipt: CreationReceipt): String =
        receipt.aiParticipation.engineLabels.joinToString("、").ifBlank { "尚无引擎记录" }

    private fun bgmInfoText(receipt: CreationReceipt): String {
        val bgm = receipt.bgm
        if (!bgm.customImported && bgm.trackCode == "NONE") return "${bgm.displayName}（未使用背景音乐）"
        return "${bgm.displayName}（${if (bgm.customImported) "外部导入" else "内置曲目"} · ${bgm.trackCode}" +
            if (bgm.bpm > 0) " · ${bgm.bpm} BPM）" else "）"
    }

    private fun leavingDataFlows(receipt: CreationReceipt): List<ReceiptDataFlowItem> =
        receipt.aiParticipation.cloud.dataFlows.filter { it.leavesDevice }

    private fun verificationSteps(): List<String> = listOf(
        "取本回执 JSON 的 content 对象，按键名 UTF-16 码元升序、无多余空白序列化为规范 JSON（UTF-8），计算 SHA-256，应等于外层 contentHash。",
        "核对 JSON 外层 receiptNo / generatedAt 与 content 内同名字段一致；receiptNo 格式为 CLR-<UTC yyyyMMdd>-<12 位大写十六进制>。",
        "如成片 MP4 含 mdta 键 com.cuelens.receipt.no，其值应与 receiptNo 一致；com.cuelens.ai.disclosure 为导出时冻结的 AI 辅助声明。",
        "数字签名：若 signature.signed=true，按 payloadSpec 以「cuelens.receipt.sig.v1\\n回执编号\\ncontentHash」构造 UTF-8 签名原文，用 signature.publicKeySpki（X.509 SubjectPublicKeyInfo，Base64 解码）还原 EC P-256 公钥，以 SHA256withECDSA 验证 signature.signature（ASN.1 DER，Base64）；SHA-256(公钥 SPKI DER) 应等于 signature.publicKeyFingerprint。",
        "旧版与未签名：schemaVersion 1 的旧版回执无 signature 字段，仅按第 1–2 步校验内容哈希；signed=false 的回执同样只校验内容哈希，未签名原因见 signature.unsignedReason。",
        "应用内「验签」页签或本工程纯函数 ReceiptSignatureVerifier.verify(json) 可一次完成哈希 + 签名 + 指纹校验；脱离应用可用 tools/verify_receipt.py 桌面脚本离线核验。"
    )

    /** 数字签名状态一行摘要（TXT / MD / HTML / 弹窗口径一致）。 */
    fun signatureStatusLabel(receipt: CreationReceipt): String {
        val sig = receipt.signature
        return if (sig.signed) {
            "已签名（${sig.algorithm} · ECDSA P-256 · ${sig.keyOrigin.ifBlank { "本机密钥" }}）"
        } else {
            "未签名（${sig.unsignedReason.ifBlank { "未提供原因" }}）"
        }
    }

    /** 数字签名明细（键值对，三种格式共用口径）。 */
    private fun signatureDetailRows(receipt: CreationReceipt): List<Pair<String, String>> {
        val sig = receipt.signature
        return buildList {
            add("状态" to if (sig.signed) "已签名" else "未签名")
            add("签名算法" to "${sig.algorithm}（ECDSA P-256 / ${sig.curve}）")
            add("签名原文" to ReceiptSignatureCodec.PAYLOAD_SPEC)
            add("签名值编码" to sig.signatureEncoding)
            if (sig.signed) {
                add("密钥来源" to sig.keyOrigin.ifBlank { "未标注" })
                add("签名时间" to "${formatUtcTimestamp(sig.signedAtMs)}（本机时钟，非可信时间戳）")
                add("公钥指纹（SHA-256(SPKI DER)）" to sig.publicKeyFingerprint)
                add("签名值（DER/Base64）" to sig.signatureBase64)
                add("公钥（X.509 SPKI/Base64）" to sig.publicKeySpkiBase64)
            } else {
                add("未签名原因" to sig.unsignedReason.ifBlank { "未提供原因" })
            }
        }
    }

    // ---------------------------------------------------------------------
    // 纯文本
    // ---------------------------------------------------------------------

    fun formatPlainText(receipt: CreationReceipt): String = buildString {
        appendLine("【CueLens 随拍场记 · 可验证创作回执 / 成片数据护照】")
        appendLine("回执编号：${receipt.receiptNo}")
        appendLine("内容摘要（SHA-256）：${receipt.contentHash}")
        appendLine("生成时间：${formatUtcTimestamp(receipt.generatedAtMs)}（Unix ms：${receipt.generatedAtMs}）")
        appendLine("工具版本：${receipt.tool.versionLabel} · 回执格式 ${receipt.tool.receiptSchema}")
        appendLine("MP4 元数据：${mp4StatusLabel(receipt.mp4Metadata.embedded)}")
        appendLine("数字签名：${signatureStatusLabel(receipt)}")
        if (receipt.project.isDemoData) appendLine("数据声明：含演示数据（程序生成素材，非真实拍摄）")
        appendLine()

        appendLine("一、项目与成片摘要")
        appendLine("作品：${receipt.project.title} ｜ 模板：${receipt.project.templateLabel} ｜ 叙事风格：${receipt.project.narrativeStyleLabel} ｜ 分享范围：${receipt.finalCut.sharingScopeLabel}")
        appendLine("创作意图：${receipt.project.intent.ifBlank { "（未填写）" }}")
        appendLine("成片时长：${formatDurationSummary(receipt.finalCut.durationMs)} ｜ 入选 ${receipt.finalCut.includedClipCount} 段 / 剪掉 ${receipt.finalCut.excludedClipCount} 段")
        appendLine(
            "成片规格：${receipt.finalCut.aspectRatioLabel}（${receipt.finalCut.resolutionLabel}） ｜ 调色：${receipt.finalCut.colorLutLabel} ｜ " +
                "字幕样式：${receipt.finalCut.subtitleStyleLabel} ｜ 逐句字幕 ${receipt.finalCut.subtitleCueCount} 句（${receipt.finalCut.subtitleClipCount} 段）"
        )
        appendLine(
            "时间线元素：动效 ${receipt.finalCut.motionCount} 张 ｜ 合成音效 ${receipt.finalCut.sfxCount} 处 ｜ 手动脱敏 ${receipt.finalCut.manualRedactionClipCount} 段 ｜ " +
                "路人自动脱敏 ${if (receipt.finalCut.passerbyBlurEnabled) "已开启" else "未开启"} ｜ 端侧 DSP 降噪 ${if (receipt.finalCut.voiceEnhanceDspEnabled) "已开启" else "未开启"}"
        )
        appendLine("成片 AI 角标：${if (receipt.finalCut.aiBadgeBurned) "已开启" else "未开启"} ｜ AI 辅助声明：${receipt.aiParticipation.declaration.label}")
        appendLine("成片文件：${exportedVideoText(receipt.finalCut.exportedVideo)}")
        appendLine()

        appendLine("二、源素材清单（成片实际使用 ${receipt.sources.size} 段，按时间线顺序）")
        if (receipt.sources.isEmpty()) {
            appendLine("（无启用素材）")
        } else {
            receipt.sources.forEach { src ->
                appendLine(
                    "${src.index}. ${src.fileName} ｜ 原片 ${formatClock(src.durationMs)}（${formatSeconds(src.durationMs)} / ${src.durationMs} ms）｜ " +
                        "采用 ${formatClock(src.trimStartMs)}–${formatClock(src.trimEndMs)}（${formatSeconds(src.timelineDurationMs)} / ${src.timelineDurationMs} ms / ${src.speedLabel}）"
                )
                appendLine(
                    "   大小：${formatBytes(src.sizeBytes)}（${src.sizeBytes} 字节） ｜ 来源：${src.materialSource} · ${src.contributor} · ${src.shotTypeLabel}"
                )
                appendLine("   ${sourceHashText(src)}（${src.hashStatus.label}：${src.hashDetail}）")
            }
        }
        appendLine("说明：文件名不含本机目录；SHA-256 按源文件整文件计算（非裁剪子段）；文件缺失或不可读时如实标注且不填充哈希。")
        appendLine()

        appendLine("三、AI 参与环节与声明（沿用「AI 决策说明」透明度面板真实引擎标签）")
        appendLine("AI 声明：${receipt.aiParticipation.declaration.label}")
        appendLine("最近一次编排引擎：${receipt.aiParticipation.lastPlanEngine}")
        appendLine("出现过的引擎：${engineText(receipt)}")
        appendLine("AI 改编汇总：")
        receipt.aiParticipation.adaptationSummary.forEach { appendLine("  · $it") }
        appendLine("云端与数据流：${receipt.aiParticipation.cloud.summary}")
        val leaving = leavingDataFlows(receipt)
        if (leaving.isEmpty()) {
            appendLine("离开设备的数据流：无（完整逐项数据流见 JSON aiParticipation.cloud.dataFlows）")
        } else {
            appendLine("离开设备的数据流：")
            leaving.forEach { appendLine("  · ${it.kind}［${it.statusLabel}］${it.evidence}") }
            appendLine("  其余数据流逐项状态见 JSON aiParticipation.cloud.dataFlows。")
        }
        appendLine("参与环节（按成片片段）：")
        if (receipt.aiParticipation.processes.isEmpty()) {
            appendLine("  （无启用片段）")
        } else {
            receipt.aiParticipation.processes.forEach { proc ->
                appendLine("  ${proc.orderIndex}) ${proc.title}${if (proc.touchedCloud) " ｜ 涉及云端" else ""}")
                appendLine("     引擎：${proc.engines.joinToString("、").ifBlank { "（无引擎记录）" }}")
                appendLine("     依据来源：${proc.reasonSource}")
                appendLine("     改编：${proc.adaptations.joinToString("；")}")
            }
        }
        appendLine()

        appendLine("四、事实核对（${receipt.facts.summary.removePrefix("事实核对：")}）")
        appendLine("已核对（${receipt.facts.verifiedCount} 条）：")
        if (receipt.facts.verified.isEmpty()) {
            appendLine("  （暂无已核对事实）")
        } else {
            receipt.facts.verified.forEach { appendLine("  · ${factLine(it)}") }
        }
        appendLine("未核对（${receipt.facts.unverifiedCount} 条）：")
        if (receipt.facts.unverified.isEmpty()) {
            appendLine("  （暂无未核对事实）")
        } else {
            receipt.facts.unverified.forEach { appendLine("  · ${factLine(it)}") }
        }
        appendLine("口径：仅「已核对」计入已核对；口述与画面不一致待裁决、标为无法判断的条目均不计为已核对。")
        appendLine()

        appendLine("五、章节时间戳（${receipt.chapters.sourceLabel}）")
        if (receipt.chapters.items.isEmpty()) {
            appendLine("尚未生成章节")
        } else {
            receipt.chapters.items.forEach { ch ->
                appendLine(
                    String.format(Locale.US, "%02d", ch.index) + " ${ch.rangeLabel} ${ch.title} ｜ ${ch.sourceLabel} · ${ch.clipCount} 段 · " +
                        "${formatSeconds(ch.durationMs)}"
                )
                appendLine("   依据：${ch.reason.ifBlank { "未标注" }}")
            }
        }
        appendLine()

        appendLine("六、配乐与素材来源")
        appendLine("素材来源：${receipt.materialSourceLabel}")
        appendLine("配乐：${receipt.bgm.sourceLabel}")
        appendLine("配乐版权提示：${receipt.bgm.licenseNote}")
        appendLine("配乐信息：${bgmInfoText(receipt)}")
        appendLine()

        appendLine("七、MP4 元数据与写入说明")
        appendLine("状态：${mp4StatusLabel(receipt.mp4Metadata.embedded)}")
        appendLine("说明：${receipt.mp4Metadata.note}")
        if (receipt.mp4Metadata.entries.isEmpty()) {
            appendLine("写入键值：（无）")
        } else {
            appendLine("写入键值：")
            receipt.mp4Metadata.entries.forEach { entry -> appendLine("  ${entry.key} = ${entry.value}") }
        }
        appendLine()

        appendLine("八、核验方式与已知限制")
        appendLine("数字签名与离线验签：")
        signatureDetailRows(receipt).forEach { (k, v) -> appendLine("  $k：$v") }
        appendLine("核验方式：")
        verificationSteps().forEachIndexed { idx, step -> appendLine("  ${idx + 1}. $step") }
        appendLine("已知限制与口径：")
        receipt.limitations.forEach { appendLine("  · $it") }
    }.trimEnd() + "\n"

    // ---------------------------------------------------------------------
    // Markdown
    // ---------------------------------------------------------------------

    private fun mdCell(raw: String): String =
        raw.replace("\\", "\\\\").replace("|", "\\|").replace("\r\n", "<br>").replace("\n", "<br>").trim()

    fun formatMarkdown(receipt: CreationReceipt): String = buildString {
        appendLine("# CueLens 可验证创作回执 / 成片数据护照 · ${mdCell(receipt.project.title)}")
        appendLine()
        appendLine("> 回执编号：`${receipt.receiptNo}`  ")
        appendLine("> 内容摘要（SHA-256）：`${receipt.contentHash}`  ")
        appendLine("> 生成时间：${formatUtcTimestamp(receipt.generatedAtMs)}（Unix ms：${receipt.generatedAtMs}）  ")
        appendLine("> 工具版本：${mdCell(receipt.tool.versionLabel)} · 回执格式 `${receipt.tool.receiptSchema}`  ")
        appendLine("> MP4 元数据：${mp4StatusLabel(receipt.mp4Metadata.embedded)}  ")
        appendLine("> 数字签名：${mdCell(signatureStatusLabel(receipt))}")
        if (receipt.project.isDemoData) {
            appendLine(">")
            appendLine("> **演示数据声明**：本项目含程序生成素材，非真实拍摄。")
        }
        appendLine()
        appendLine("## 1. 项目与成片摘要")
        appendLine()
        appendLine("| 字段 | 内容 |")
        appendLine("| --- | --- |")
        appendLine("| 作品 | ${mdCell(receipt.project.title)} |")
        appendLine("| 模板 / 叙事风格 | ${mdCell(receipt.project.templateLabel)} / ${mdCell(receipt.project.narrativeStyleLabel)} |")
        appendLine("| 创作意图 | ${mdCell(receipt.project.intent.ifBlank { "（未填写）" })} |")
        appendLine("| 分享范围 | ${mdCell(receipt.finalCut.sharingScopeLabel)} |")
        appendLine("| 成片时长 | ${formatDurationSummary(receipt.finalCut.durationMs)} |")
        appendLine("| 时间线片段 | 入选 ${receipt.finalCut.includedClipCount} 段 / 剪掉 ${receipt.finalCut.excludedClipCount} 段 |")
        appendLine("| 画幅 / 调色 / 字幕 | ${mdCell(receipt.finalCut.aspectRatioLabel)}（${mdCell(receipt.finalCut.resolutionLabel)}） / ${mdCell(receipt.finalCut.colorLutLabel)} / ${mdCell(receipt.finalCut.subtitleStyleLabel)} |")
        appendLine("| 字幕 / 动效 / 音效 | 逐句字幕 ${receipt.finalCut.subtitleCueCount} 句（${receipt.finalCut.subtitleClipCount} 段） / 动效 ${receipt.finalCut.motionCount} 张 / 音效 ${receipt.finalCut.sfxCount} 处 |")
        appendLine("| 隐私与降噪 | 手动脱敏 ${receipt.finalCut.manualRedactionClipCount} 段 · 路人自动脱敏 ${if (receipt.finalCut.passerbyBlurEnabled) "已开启" else "未开启"} · 端侧 DSP 降噪 ${if (receipt.finalCut.voiceEnhanceDspEnabled) "已开启" else "未开启"} |")
        appendLine("| 成片 AI 角标 | ${if (receipt.finalCut.aiBadgeBurned) "已开启" else "未开启"} |")
        appendLine("| 成片文件 | ${mdCell(exportedVideoText(receipt.finalCut.exportedVideo))} |")
        appendLine()
        appendLine("## 2. 源素材清单（成片实际使用 ${receipt.sources.size} 段）")
        appendLine()
        if (receipt.sources.isEmpty()) {
            appendLine("- 无启用素材")
        } else {
            appendLine("| # | 文件 | 原片时长 | 采用区间（成片时长 / 倍速） | 大小 | 来源 | SHA-256 |")
            appendLine("| --- | --- | --- | --- | --- | --- | --- |")
            receipt.sources.forEach { src ->
                val hashCell = if (src.hashStatus == ReceiptDigestStatus.HASHED && !src.sha256.isNullOrBlank()) {
                    "`${src.sha256}`（${src.hashStatus.label}）"
                } else {
                    "不可用（${src.hashStatus.label}：${mdCell(src.hashDetail)}）"
                }
                appendLine(
                    "| ${src.index} | ${mdCell(src.fileName)} | ${formatClock(src.durationMs)}（${formatSeconds(src.durationMs)}） | " +
                        "${formatClock(src.trimStartMs)}–${formatClock(src.trimEndMs)}（${formatSeconds(src.timelineDurationMs)} / ${src.speedLabel}） | " +
                        "${formatBytes(src.sizeBytes)} | ${mdCell(src.materialSource)} · ${mdCell(src.contributor)} · ${mdCell(src.shotTypeLabel)} | $hashCell |"
                )
            }
            appendLine()
            appendLine("说明：文件名不含本机目录；SHA-256 按源文件整文件计算（非裁剪子段）；文件缺失或不可读时如实标注且不填充哈希。")
        }
        appendLine()
        appendLine("## 3. AI 参与环节与声明")
        appendLine()
        appendLine("- AI 声明：${mdCell(receipt.aiParticipation.declaration.label)}")
        appendLine("- 最近一次编排引擎：${mdCell(receipt.aiParticipation.lastPlanEngine)}")
        appendLine("- 出现过的引擎（沿用透明度面板真实引擎标签）：${mdCell(engineText(receipt))}")
        appendLine("- 云端与数据流：${mdCell(receipt.aiParticipation.cloud.summary)}")
        appendLine("- AI 改编汇总：")
        receipt.aiParticipation.adaptationSummary.forEach { appendLine("  - ${mdCell(it)}") }
        val leaving = leavingDataFlows(receipt)
        if (leaving.isEmpty()) {
            appendLine("- 离开设备的数据流：无（完整数据流见 JSON `aiParticipation.cloud.dataFlows`）")
        } else {
            appendLine("- 离开设备的数据流：")
            leaving.forEach { appendLine("  - ${mdCell(it.kind)}［${mdCell(it.statusLabel)}］：${mdCell(it.evidence)}") }
            appendLine("  - 其余数据流逐项状态见 JSON `aiParticipation.cloud.dataFlows`。")
        }
        appendLine()
        appendLine("### 参与环节（按成片片段）")
        appendLine()
        if (receipt.aiParticipation.processes.isEmpty()) {
            appendLine("- （无启用片段）")
        } else {
            receipt.aiParticipation.processes.forEach { proc ->
                appendLine("#### ${proc.orderIndex}. ${mdCell(proc.title)}${if (proc.touchedCloud) "（涉及云端）" else ""}")
                appendLine()
                appendLine("- 引擎：${mdCell(proc.engines.joinToString("、").ifBlank { "（无引擎记录）" })}")
                appendLine("- 依据来源：${mdCell(proc.reasonSource)}")
                appendLine("- 改编：${mdCell(proc.adaptations.joinToString("；"))}")
                appendLine()
            }
        }
        appendLine("## 4. 事实核对（${mdCell(receipt.facts.summary.removePrefix("事实核对："))}）")
        appendLine()
        appendLine("### 已核对（${receipt.facts.verifiedCount} 条）")
        appendLine()
        if (receipt.facts.verified.isEmpty()) {
            appendLine("- 暂无已核对事实")
        } else {
            appendLine("| 分类 | 条目 | 生效值 | 来源 | 画面核对 | 说明 |")
            appendLine("| --- | --- | --- | --- | --- | --- |")
            receipt.facts.verified.forEach { fact ->
                appendLine("| ${mdCell(fact.category)} | ${mdCell(fact.label)} | ${mdCell(fact.value.ifBlank { "（空）" })} | ${mdCell(fact.sourceTypeLabel)} | ${mdCell(fact.conflictStateLabel)} | ${mdCell(fact.note.ifBlank { "—" })} |")
            }
        }
        appendLine()
        appendLine("### 未核对（${receipt.facts.unverifiedCount} 条）")
        appendLine()
        if (receipt.facts.unverified.isEmpty()) {
            appendLine("- 暂无未核对事实")
        } else {
            appendLine("| 分类 | 条目 | 当前值 | 来源 | 状态 | 画面核对 | 说明 |")
            appendLine("| --- | --- | --- | --- | --- | --- | --- |")
            receipt.facts.unverified.forEach { fact ->
                appendLine("| ${mdCell(fact.category)} | ${mdCell(fact.label)} | ${mdCell(fact.value.ifBlank { "（空）" })} | ${mdCell(fact.sourceTypeLabel)} | ${mdCell(fact.statusLabel)} | ${mdCell(fact.conflictStateLabel)} | ${mdCell(fact.note.ifBlank { "—" })} |")
            }
        }
        appendLine()
        appendLine("口径：仅「已核对」计入已核对；口述与画面不一致待裁决、标为无法判断的条目均不计为已核对。")
        appendLine()
        appendLine("## 5. 章节时间戳（${mdCell(receipt.chapters.sourceLabel)}）")
        appendLine()
        if (receipt.chapters.items.isEmpty()) {
            appendLine("- 尚未生成章节")
        } else {
            appendLine("| 序号 | 时间戳 | 标题 | 来源 | 片段数 | 切分依据 |")
            appendLine("| --- | --- | --- | --- | --- | --- |")
            receipt.chapters.items.forEach { ch ->
                appendLine("| ${ch.index} | ${ch.rangeLabel} | ${mdCell(ch.title)} | ${mdCell(ch.sourceLabel)} | ${ch.clipCount} | ${mdCell(ch.reason.ifBlank { "未标注" })} |")
            }
        }
        appendLine()
        appendLine("## 6. 配乐与素材来源")
        appendLine()
        appendLine("- 素材来源：${mdCell(receipt.materialSourceLabel)}")
        appendLine("- 配乐：${mdCell(receipt.bgm.sourceLabel)}")
        appendLine("- 配乐版权提示：${mdCell(receipt.bgm.licenseNote)}")
        appendLine("- 配乐信息：${mdCell(bgmInfoText(receipt))}")
        appendLine()
        appendLine("## 7. MP4 元数据与写入说明")
        appendLine()
        appendLine("- 状态：${mp4StatusLabel(receipt.mp4Metadata.embedded)}")
        appendLine("- 说明：${mdCell(receipt.mp4Metadata.note)}")
        if (receipt.mp4Metadata.entries.isEmpty()) {
            appendLine("- 写入键值：（无）")
        } else {
            appendLine()
            appendLine("| 键 | 值 |")
            appendLine("| --- | --- |")
            receipt.mp4Metadata.entries.forEach { entry ->
                appendLine("| `${mdCell(entry.key)}` | ${mdCell(entry.value)} |")
            }
        }
        appendLine()
        appendLine("## 8. 核验方式与已知限制")
        appendLine()
        appendLine("### 数字签名与离线验签")
        appendLine()
        appendLine("| 字段 | 内容 |")
        appendLine("| --- | --- |")
        signatureDetailRows(receipt).forEach { (k, v) ->
            val cell = if (k.contains("Base64") || k.contains("指纹")) "`${mdCell(v)}`" else mdCell(v)
            appendLine("| ${mdCell(k)} | $cell |")
        }
        appendLine()
        appendLine("### 核验步骤")
        appendLine()
        verificationSteps().forEachIndexed { idx, step -> appendLine("${idx + 1}. ${mdCell(step)}") }
        appendLine()
        appendLine("### 已知限制与口径")
        appendLine()
        receipt.limitations.forEach { appendLine("- ${mdCell(it)}") }
    }.trimEnd() + "\n"

    // ---------------------------------------------------------------------
    // 可打印 HTML（自包含、无外链、无联网请求；浏览器打印 / 另存为 PDF）
    // ---------------------------------------------------------------------

    fun escapeHtml(raw: String): String = buildString(raw.length + 16) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private fun htmlText(raw: String): String = escapeHtml(raw).replace("\r\n", "<br>").replace("\n", "<br>")

    private fun htmlTag(text: String, cssClass: String = ""): String =
        "<span class=\"tag${if (cssClass.isNotBlank()) " $cssClass" else ""}\">${escapeHtml(text)}</span>"

    private fun htmlKvRow(key: String, valueHtml: String): String =
        "<tr><th>${escapeHtml(key)}</th><td>$valueHtml</td></tr>"

    fun formatPrintableHtml(receipt: CreationReceipt): String = buildString {
        val title = escapeHtml(receipt.project.title)
        appendLine("<!DOCTYPE html>")
        appendLine("<html lang=\"zh-CN\">")
        appendLine("<head>")
        appendLine("<meta charset=\"utf-8\">")
        appendLine("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        appendLine("<title>创作回执 ${escapeHtml(receipt.receiptNo)} · $title</title>")
        appendLine("<style>")
        appendLine(
            """
            :root { --ink:#111318; --sub:#4B5160; --muted:#7A8191; --line:#DDD8CC; --bg:#F4F1EA; --card:#FFFFFF; --blue:#1D4ED8; --green:#166534; --amber:#92400E; --red:#B42318; }
            * { box-sizing: border-box; }
            body { margin: 0; padding: 24px 12px 40px; background: var(--bg); color: var(--ink); font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", "Noto Sans CJK SC", sans-serif; font-size: 13px; line-height: 1.65; }
            .toolbar { max-width: 940px; margin: 0 auto 14px; display: flex; flex-wrap: wrap; align-items: center; gap: 10px; color: var(--sub); font-size: 12px; }
            .toolbar button { border: 1px solid var(--ink); background: var(--ink); color: #fff; border-radius: 10px; padding: 9px 16px; font-size: 13px; font-weight: 600; cursor: pointer; }
            .sheet { max-width: 940px; margin: 0 auto; background: var(--card); border: 1px solid var(--line); border-radius: 18px; padding: 36px 40px 30px; box-shadow: 0 8px 30px rgba(17,19,24,.06); }
            header { border-bottom: 2px solid var(--ink); padding-bottom: 18px; margin-bottom: 22px; }
            .brand { font-size: 12px; letter-spacing: .08em; color: var(--blue); font-weight: 700; margin-bottom: 8px; }
            h1 { margin: 0 0 6px; font-size: 26px; line-height: 1.3; word-break: break-word; }
            .meta { color: var(--sub); font-size: 12px; margin-bottom: 14px; }
            .ids { display: grid; grid-template-columns: 1fr; gap: 8px; margin: 12px 0 10px; }
            .idbox { border: 1px solid var(--line); border-radius: 12px; padding: 10px 14px; background: #FAF8F3; }
            .idbox .k { display: block; font-size: 11px; color: var(--muted); margin-bottom: 2px; }
            .mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, "Liberation Mono", monospace; }
            .idbox .v { font-size: 14px; font-weight: 700; word-break: break-all; }
            .idbox .v.hash { font-size: 12px; font-weight: 600; }
            .tags { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
            .tag { display: inline-block; border: 1px solid #CFC9BB; background: #F5F2EA; border-radius: 7px; padding: 2px 8px; font-size: 11px; font-weight: 600; line-height: 1.6; }
            .tag.ok { border-color: #A7D8B5; background: #EAF7EE; color: var(--green); }
            .tag.warn { border-color: #F0C98A; background: #FDF4E3; color: var(--amber); }
            .tag.info { border-color: #B8CDF7; background: #EDF3FF; color: var(--blue); }
            .tag.err { border-color: #F2B8B0; background: #FDECEA; color: var(--red); }
            section { margin-top: 24px; }
            h2 { font-size: 16px; margin: 0 0 10px; padding-left: 10px; border-left: 4px solid var(--blue); line-height: 1.3; }
            h3 { font-size: 13.5px; margin: 14px 0 6px; }
            p { margin: 6px 0; }
            .note { color: var(--sub); font-size: 11.5px; }
            table { width: 100%; border-collapse: collapse; margin: 8px 0 10px; font-size: 12px; }
            th, td { border: 1px solid var(--line); padding: 7px 8px; text-align: left; vertical-align: top; word-break: break-word; }
            th { background: #F5F2EA; font-weight: 600; color: var(--sub); white-space: nowrap; }
            table.kv th { width: 150px; white-space: normal; }
            table.sources td:nth-child(2) { min-width: 126px; word-break: break-word; }
            .hash { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, "Liberation Mono", monospace; font-size: 11px; word-break: break-all; }
            .callout { border: 1px solid var(--line); border-left: 4px solid var(--blue); border-radius: 10px; padding: 10px 14px; background: #FAF8F3; margin: 8px 0; }
            .callout.warn { border-left-color: var(--amber); background: #FDF7EC; }
            .callout.ok { border-left-color: var(--green); background: #F1F8F3; }
            ol, ul { margin: 6px 0 8px; padding-left: 22px; }
            li { margin: 3px 0; }
            .two-col { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
            footer { margin-top: 28px; padding-top: 12px; border-top: 1px solid var(--line); color: var(--muted); font-size: 11px; }
            @media (max-width: 680px) { .sheet { padding: 22px 16px; } .two-col { grid-template-columns: 1fr; } table.kv th { width: 112px; } }
            @media print {
              @page { size: A4; margin: 13mm 12mm; }
              body { background: #fff; padding: 0; font-size: 10.5pt; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
              .no-print { display: none !important; }
              .sheet { max-width: none; border: none; border-radius: 0; box-shadow: none; padding: 0; }
              header { margin-bottom: 12px; padding-bottom: 10px; }
              h1 { font-size: 20pt; }
              section { margin-top: 14px; break-inside: auto; }
              h2 { font-size: 12.5pt; break-after: avoid; }
              h3 { break-after: avoid; }
              table { font-size: 8.8pt; }
              tr, .idbox, .callout { break-inside: avoid; }
              .idbox { background: #FAF8F3 !important; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
              th { background: #F5F2EA !important; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
            }
            """.trimIndent()
        )
        appendLine("</style>")
        appendLine("</head>")
        appendLine("<body>")
        appendLine("<div class=\"toolbar no-print\">")
        appendLine("  <button type=\"button\" onclick=\"window.print()\">打印 / 另存为 PDF</button>")
        appendLine("  <span>本 HTML 为自包含文件（无外部资源、无联网请求）：在浏览器中点击「打印 / 另存为 PDF」，目标选择「另存为 PDF」即可得到 PDF。工程未直接生成 PDF 文件。</span>")
        appendLine("</div>")
        appendLine("<main class=\"sheet\">")
        appendLine("<header>")
        appendLine("  <div class=\"brand\">CUELENS 随拍场记 · 可验证创作回执 / 成片数据护照</div>")
        appendLine("  <h1>$title</h1>")
        appendLine("  <div class=\"meta\">生成时间：${escapeHtml(formatUtcTimestamp(receipt.generatedAtMs))}（Unix ms：${receipt.generatedAtMs}） · 工具版本：${escapeHtml(receipt.tool.versionLabel)} · 回执格式：${escapeHtml(receipt.tool.receiptSchema)}</div>")
        appendLine("  <div class=\"ids\">")
        appendLine("    <div class=\"idbox\"><span class=\"k\">回执编号</span><span class=\"v mono\">${escapeHtml(receipt.receiptNo)}</span></div>")
        appendLine("    <div class=\"idbox\"><span class=\"k\">内容摘要（SHA-256，content 规范 JSON）</span><span class=\"v mono hash\">${escapeHtml(receipt.contentHash)}</span></div>")
        appendLine("  </div>")
        appendLine("  <div class=\"tags\">")
        appendLine("    ${if (receipt.mp4Metadata.embedded) htmlTag("MP4 元数据已写入：回执编号 + AI 辅助声明", "ok") else htmlTag("MP4 元数据未写入", "warn")}")
        appendLine("    ${if (receipt.signature.signed) htmlTag("数字签名已附加：ECDSA P-256", "ok") else htmlTag("未签名（原因见第 7 节）", "warn")}")
        appendLine("    ${if (receipt.project.isDemoData) htmlTag("含演示数据 · 非真实拍摄", "warn") else htmlTag("非演示项目", "info")}")
        appendLine("    ${htmlTag("已核对事实 ${receipt.facts.verifiedCount}/${receipt.facts.totalCount}", if (receipt.facts.unverifiedCount == 0) "ok" else "warn")}")
        appendLine("    ${htmlTag("源素材 ${receipt.sources.size} 段")}")
        appendLine("  </div>")
        appendLine("</header>")

        // 1. 项目与成片摘要
        appendLine("<section>")
        appendLine("<h2>1. 项目与成片摘要</h2>")
        appendLine("<table class=\"kv\">")
        appendLine(htmlKvRow("作品", escapeHtml(receipt.project.title)))
        appendLine(htmlKvRow("模板 / 叙事风格", "${escapeHtml(receipt.project.templateLabel)} / ${escapeHtml(receipt.project.narrativeStyleLabel)}"))
        appendLine(htmlKvRow("创作意图", htmlText(receipt.project.intent.ifBlank { "（未填写）" })))
        appendLine(htmlKvRow("分享范围", escapeHtml(receipt.finalCut.sharingScopeLabel)))
        appendLine(htmlKvRow("成片时长", escapeHtml(formatDurationSummary(receipt.finalCut.durationMs))))
        appendLine(htmlKvRow("时间线片段", "入选 ${receipt.finalCut.includedClipCount} 段 / 剪掉 ${receipt.finalCut.excludedClipCount} 段"))
        appendLine(htmlKvRow("画幅 / 分辨率", "${escapeHtml(receipt.finalCut.aspectRatioLabel)}（${escapeHtml(receipt.finalCut.resolutionLabel)}）"))
        appendLine(htmlKvRow("调色 / 字幕样式", "${escapeHtml(receipt.finalCut.colorLutLabel)} / ${escapeHtml(receipt.finalCut.subtitleStyleLabel)}"))
        appendLine(htmlKvRow("字幕 / 动效 / 音效", "逐句字幕 ${receipt.finalCut.subtitleCueCount} 句（${receipt.finalCut.subtitleClipCount} 段） · 动效 ${receipt.finalCut.motionCount} 张 · 合成音效 ${receipt.finalCut.sfxCount} 处"))
        appendLine(htmlKvRow("隐私与降噪", "手动脱敏 ${receipt.finalCut.manualRedactionClipCount} 段 · 路人自动脱敏 ${if (receipt.finalCut.passerbyBlurEnabled) "已开启" else "未开启"} · 端侧 DSP 降噪 ${if (receipt.finalCut.voiceEnhanceDspEnabled) "已开启" else "未开启"}"))
        appendLine(htmlKvRow("成片 AI 角标", "${if (receipt.finalCut.aiBadgeBurned) "已开启" else "未开启"} · ${escapeHtml(receipt.aiParticipation.declaration.label)}"))
        appendLine(htmlKvRow("成片文件", htmlText(exportedVideoText(receipt.finalCut.exportedVideo))))
        appendLine("</table>")
        appendLine("</section>")

        // 2. 源素材清单
        appendLine("<section>")
        appendLine("<h2>2. 源素材清单（成片实际使用 ${receipt.sources.size} 段，按时间线顺序）</h2>")
        if (receipt.sources.isEmpty()) {
            appendLine("<p class=\"note\">无启用素材。</p>")
        } else {
            appendLine("<table class=\"sources\">")
            appendLine("<thead><tr><th>#</th><th>文件名</th><th>原片时长</th><th>采用区间 / 成片时长</th><th>大小</th><th>来源</th><th>SHA-256（整文件）</th></tr></thead>")
            appendLine("<tbody>")
            receipt.sources.forEach { src ->
                val hashHtml = if (src.hashStatus == ReceiptDigestStatus.HASHED && !src.sha256.isNullOrBlank()) {
                    "<span class=\"hash\">${escapeHtml(src.sha256!!)}</span><br>${htmlTag(src.hashStatus.label, "ok")}"
                } else {
                    "${htmlTag("不可用：" + src.hashStatus.label, "warn")}<br><span class=\"note\">${escapeHtml(src.hashDetail.ifBlank { "未提供" })}</span>"
                }
                val sourceType = "${escapeHtml(src.materialSource)} · ${escapeHtml(src.contributor)} · ${escapeHtml(src.shotTypeLabel)}"
                appendLine(
                    "<tr><td>${src.index}</td><td>${escapeHtml(src.fileName)}</td><td>${formatClock(src.durationMs)}<br><span class=\"note\">${formatSeconds(src.durationMs)}</span></td>" +
                        "<td>${formatClock(src.trimStartMs)}–${formatClock(src.trimEndMs)}<br><span class=\"note\">${formatSeconds(src.timelineDurationMs)} / ${escapeHtml(src.speedLabel)}</span></td>" +
                        "<td>${formatBytes(src.sizeBytes)}<br><span class=\"note\">${src.sizeBytes} 字节</span></td><td>$sourceType</td><td>$hashHtml</td></tr>"
                )
            }
            appendLine("</tbody></table>")
            appendLine("<p class=\"note\">文件名不含本机目录；SHA-256 按源文件整文件计算（非裁剪子段）；文件缺失或不可读时如实标注且不填充哈希。</p>")
        }
        appendLine("</section>")

        // 3. AI 参与
        appendLine("<section>")
        appendLine("<h2>3. AI 参与环节与声明</h2>")
        appendLine("<div class=\"callout\"><strong>AI 声明：</strong>${escapeHtml(receipt.aiParticipation.declaration.label)}<br><strong>最近一次编排引擎：</strong>${escapeHtml(receipt.aiParticipation.lastPlanEngine)}<br><strong>云端与数据流：</strong>${escapeHtml(receipt.aiParticipation.cloud.summary)}</div>")
        appendLine("<p><strong>出现过的引擎（沿用「AI 决策说明」透明度面板真实引擎标签）：</strong></p>")
        appendLine("<div class=\"tags\">${receipt.aiParticipation.engineLabels.joinToString("") { htmlTag(it, "info") }.ifBlank { htmlTag("尚无引擎记录") }}</div>")
        appendLine("<h3>AI 改编汇总</h3>")
        appendLine("<ul>${receipt.aiParticipation.adaptationSummary.joinToString("") { "<li>${escapeHtml(it)}</li>" }}</ul>")
        val leaving = leavingDataFlows(receipt)
        appendLine("<h3>离开设备的数据流</h3>")
        if (leaving.isEmpty()) {
            appendLine("<p class=\"note\">无（完整逐项数据流见 JSON <span class=\"mono\">aiParticipation.cloud.dataFlows</span>）。</p>")
        } else {
            appendLine("<ul>${leaving.joinToString("") { "<li><strong>${escapeHtml(it.kind)}</strong>［${escapeHtml(it.statusLabel)}］${escapeHtml(it.evidence)}</li>" }}</ul>")
            appendLine("<p class=\"note\">其余数据流逐项状态见 JSON <span class=\"mono\">aiParticipation.cloud.dataFlows</span>。</p>")
        }
        appendLine("<h3>参与环节（按成片片段）</h3>")
        if (receipt.aiParticipation.processes.isEmpty()) {
            appendLine("<p class=\"note\">无启用片段。</p>")
        } else {
            receipt.aiParticipation.processes.forEach { proc ->
                appendLine("<div class=\"callout\">")
                appendLine("<strong>${proc.orderIndex}. ${escapeHtml(proc.title)}</strong>${if (proc.touchedCloud) " " + htmlTag("涉及云端", "warn") else ""}")
                appendLine("<div><strong>引擎：</strong>${escapeHtml(proc.engines.joinToString("、").ifBlank { "（无引擎记录）" })}</div>")
                appendLine("<div><strong>依据来源：</strong>${escapeHtml(proc.reasonSource)}</div>")
                appendLine("<div><strong>改编：</strong>${escapeHtml(proc.adaptations.joinToString("；"))}</div>")
                appendLine("</div>")
            }
        }
        appendLine("</section>")

        // 4. 事实核对
        appendLine("<section>")
        appendLine("<h2>4. 事实核对（${escapeHtml(receipt.facts.summary.removePrefix("事实核对："))}）</h2>")
        appendLine("<h3>已核对（${receipt.facts.verifiedCount} 条）</h3>")
        if (receipt.facts.verified.isEmpty()) {
            appendLine("<p class=\"note\">暂无已核对事实。</p>")
        } else {
            appendLine("<table><thead><tr><th>分类</th><th>条目</th><th>生效值</th><th>来源</th><th>画面核对</th><th>说明</th></tr></thead><tbody>")
            receipt.facts.verified.forEach { f ->
                appendLine("<tr><td>${escapeHtml(f.category)}</td><td>${escapeHtml(f.label)}</td><td>${escapeHtml(f.value.ifBlank { "（空）" })}</td><td>${escapeHtml(f.sourceTypeLabel)}</td><td>${htmlTag(f.conflictStateLabel, if (f.conflictState == "CONSISTENT") "ok" else "")}</td><td>${escapeHtml(f.note.ifBlank { "—" })}</td></tr>")
            }
            appendLine("</tbody></table>")
        }
        appendLine("<h3>未核对（${receipt.facts.unverifiedCount} 条）</h3>")
        if (receipt.facts.unverified.isEmpty()) {
            appendLine("<p class=\"note\">暂无未核对事实。</p>")
        } else {
            appendLine("<table><thead><tr><th>分类</th><th>条目</th><th>当前值</th><th>来源</th><th>状态</th><th>画面核对</th><th>说明</th></tr></thead><tbody>")
            receipt.facts.unverified.forEach { f ->
                val css = if (f.conflictState == "PENDING" || f.conflictState == "UNDETERMINED") "warn" else ""
                appendLine("<tr><td>${escapeHtml(f.category)}</td><td>${escapeHtml(f.label)}</td><td>${escapeHtml(f.value.ifBlank { "（空）" })}</td><td>${escapeHtml(f.sourceTypeLabel)}</td><td>${htmlTag(f.statusLabel, css)}</td><td>${escapeHtml(f.conflictStateLabel)}</td><td>${escapeHtml(f.note.ifBlank { "—" })}</td></tr>")
            }
            appendLine("</tbody></table>")
        }
        appendLine("<p class=\"note\">口径：仅「已核对」计入已核对；口述与画面不一致待裁决、标为无法判断的条目均不计为已核对。</p>")
        appendLine("</section>")

        // 5. 章节
        appendLine("<section>")
        appendLine("<h2>5. 章节时间戳（${escapeHtml(receipt.chapters.sourceLabel)}）</h2>")
        if (receipt.chapters.items.isEmpty()) {
            appendLine("<p class=\"note\">尚未生成章节。</p>")
        } else {
            appendLine("<table><thead><tr><th>序号</th><th>时间戳</th><th>标题</th><th>来源</th><th>片段数</th><th>切分依据</th></tr></thead><tbody>")
            receipt.chapters.items.forEach { ch ->
                appendLine("<tr><td>${ch.index}</td><td class=\"mono\">${escapeHtml(ch.rangeLabel)}</td><td>${escapeHtml(ch.title)}</td><td>${escapeHtml(ch.sourceLabel)}</td><td>${ch.clipCount}</td><td>${escapeHtml(ch.reason.ifBlank { "未标注" })}</td></tr>")
            }
            appendLine("</tbody></table>")
        }
        appendLine("</section>")

        // 6. 配乐与素材来源
        appendLine("<section>")
        appendLine("<h2>6. 配乐与素材来源</h2>")
        appendLine("<table class=\"kv\">")
        appendLine(htmlKvRow("素材来源", escapeHtml(receipt.materialSourceLabel)))
        appendLine(htmlKvRow("配乐", escapeHtml(receipt.bgm.sourceLabel)))
        appendLine(htmlKvRow("配乐版权提示", escapeHtml(receipt.bgm.licenseNote)))
        appendLine(htmlKvRow("配乐信息", escapeHtml(bgmInfoText(receipt))))
        appendLine("</table>")
        appendLine("</section>")

        // 7. MP4 元数据与核验
        appendLine("<section>")
        appendLine("<h2>7. MP4 元数据与可验证性</h2>")
        appendLine("<div class=\"callout${if (receipt.mp4Metadata.embedded) " ok" else " warn"}\"><strong>MP4 元数据状态：</strong>${escapeHtml(mp4StatusLabel(receipt.mp4Metadata.embedded))}<br>${escapeHtml(receipt.mp4Metadata.note)}</div>")
        if (receipt.mp4Metadata.entries.isEmpty()) {
            appendLine("<p class=\"note\">未记录写入 MP4 的键值。</p>")
        } else {
            appendLine("<table><thead><tr><th>mdta 键</th><th>写入值</th></tr></thead><tbody>")
            receipt.mp4Metadata.entries.forEach { e ->
                appendLine("<tr><td class=\"hash\">${escapeHtml(e.key)}</td><td>${htmlText(e.value)}</td></tr>")
            }
            appendLine("</tbody></table>")
        }
        appendLine("<h3>数字签名与离线验签</h3>")
        appendLine("<div class=\"callout${if (receipt.signature.signed) " ok" else " warn"}\"><strong>数字签名状态：</strong>${escapeHtml(signatureStatusLabel(receipt))}</div>")
        appendLine("<table class=\"kv\">")
        signatureDetailRows(receipt).forEach { (k, v) ->
            val valueHtml = if (k.contains("Base64") || k.contains("指纹")) "<span class=\"hash\">${escapeHtml(v)}</span>" else htmlText(v)
            appendLine(htmlKvRow(k, valueHtml))
        }
        appendLine("</table>")
        appendLine("<h3>核验方式</h3><ol>${verificationSteps().joinToString("") { "<li>${escapeHtml(it)}</li>" }}</ol>")
        appendLine("</section>")

        // 8. 限制
        appendLine("<section>")
        appendLine("<h2>8. 已知限制与口径</h2>")
        appendLine("<ul>${receipt.limitations.joinToString("") { "<li>${escapeHtml(it)}</li>" }}</ul>")
        appendLine("</section>")

        appendLine("<footer>本回执由 CueLens 随拍场记在端侧生成，不含本机目录、账号或私钥（签名公钥与指纹为公开验证信息）。回执编号 ${escapeHtml(receipt.receiptNo)} · 内容摘要 ${escapeHtml(receipt.contentHash)} · 生成时间 ${escapeHtml(formatUtcTimestamp(receipt.generatedAtMs))}。</footer>")
        appendLine("</main>")
        appendLine("</body>")
        appendLine("</html>")
    }.trimEnd() + "\n"
}
