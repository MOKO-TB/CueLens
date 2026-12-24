package com.cuelens.app.shotlist

import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.ShotType
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * 同伴拍单离线短码编解码器（纯 Kotlin，零 Android 依赖，零联网，零第三方库）。
 *
 * 采用极简 TSV-escaped 文本格式 + URL-safe Base64（前缀 `CUELENS-PLAN-1:`），
 * 体积通常仅 180–500 字节，可在微信/备忘录/短信等任意渠道离线粘贴互传。
 */
object ShotListShareCodec {
    const val PREFIX = "CUELENS-PLAN-1:"
    private const val MAX_CODE_LEN = 8192
    private const val MAX_SLOTS = 20

    fun fromProject(project: ProjectEntity, slots: List<ShotSlotEntity>): SharedShotListPlan {
        val sorted = slots.sortedBy { it.orderIndex }.take(MAX_SLOTS)
        return SharedShotListPlan(
            version = 1,
            title = project.title.trim().ifBlank { "同伴合拍清单" }.take(32),
            templateName = project.templateName.trim().ifBlank { "CUSTOM" }.take(24),
            userIntent = project.userIntent.trim().take(80),
            slots = sorted.map { s ->
                SharedShotSlot(
                    title = s.title.trim().take(24),
                    shotType = ShotType.fromNameSafe(s.shotType).name,
                    guidance = s.guidance.trim().take(60)
                )
            }
        )
    }

    fun encode(plan: SharedShotListPlan): String {
        val sb = StringBuilder()
        sb.append("P\t")
            .append(escape(plan.title.take(32))).append('\t')
            .append(escape(plan.templateName.take(24))).append('\t')
            .append(escape(plan.userIntent.take(80)))
        plan.slots.take(MAX_SLOTS).forEach { s ->
            sb.append('\n')
                .append("S\t")
                .append(escape(s.title.take(24))).append('\t')
                .append(escape(ShotType.fromNameSafe(s.shotType).name)).append('\t')
                .append(escape(s.guidance.take(60)))
        }
        val bytes = sb.toString().toByteArray(StandardCharsets.UTF_8)
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        return PREFIX + b64
    }

    fun decode(rawInput: String): Result<SharedShotListPlan> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("分享码不能为空"))
        }
        if (trimmed.length > MAX_CODE_LEN) {
            return Result.failure(IllegalArgumentException("分享码过长，请检查是否粘贴了多余内容"))
        }
        if (!trimmed.startsWith(PREFIX)) {
            return Result.failure(IllegalArgumentException("格式不支持，需以 $PREFIX 开头"))
        }
        val payload = trimmed.removePrefix(PREFIX).replace(Regex("\\s+"), "")
        val decoded = runCatching {
            String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8)
        }.getOrElse {
            return Result.failure(IllegalArgumentException("分享码已损坏，无法解析"))
        }

        val lines = decoded.split('\n').filter { it.isNotBlank() }
        val header = lines.firstOrNull()?.split('\t')
        if (header == null || header.size < 4 || header[0] != "P") {
            return Result.failure(IllegalArgumentException("拍单头部信息缺失"))
        }

        val title = unescape(header[1]).trim()
        val templateName = unescape(header[2]).trim().ifBlank { "CUSTOM" }
        val intent = unescape(header[3]).trim()
        if (title.isEmpty()) {
            return Result.failure(IllegalArgumentException("拍单标题为空"))
        }

        val slots = lines.drop(1)
            .take(MAX_SLOTS)
            .mapNotNull { line ->
                val cols = line.split('\t')
                if (cols.size < 4 || cols[0] != "S") return@mapNotNull null
                val sTitle = unescape(cols[1]).trim()
                if (sTitle.isEmpty()) return@mapNotNull null
                SharedShotSlot(
                    title = sTitle.take(24),
                    shotType = ShotType.fromNameSafe(unescape(cols[2]).trim()).name,
                    guidance = unescape(cols[3]).trim().take(60)
                )
            }

        if (slots.isEmpty()) {
            return Result.failure(IllegalArgumentException("拍单内没有有效镜头槽位"))
        }

        return Result.success(
            SharedShotListPlan(
                version = 1,
                title = title.take(32),
                templateName = templateName.take(24),
                userIntent = intent.take(80),
                slots = slots
            )
        )
    }

    private fun escape(s: String): String = s
        .replace("\\", "\\\\")
        .replace("\t", "\\t")
        .replace("\n", "\\n")
        .replace("\r", "")

    private fun unescape(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    '\\' -> out.append('\\')
                    else -> out.append(s[i + 1])
                }
                i += 2
            } else {
                out.append(ch)
                i += 1
            }
        }
        return out.toString()
    }
}
