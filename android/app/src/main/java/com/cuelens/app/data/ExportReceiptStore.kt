package com.cuelens.app.data

import android.content.Context
import com.cuelens.app.receipt.CreationReceiptBuilder
import com.cuelens.app.receipt.LinkedExportInfo

/**
 * 成片导出回执记录：导出成功时把「成片路径 → 已写入 MP4 的回执编号 / 元数据键值」记在本机 SharedPreferences，
 * 供导出页生成同一编号的创作回执时按成片路径反查（不把本机路径写入回执或 MP4）。
 *
 * 键名使用成片绝对路径的 SHA-256 前 24 位（不直接存路径），最多保留最近 [MAX_ENTRIES] 条。
 */
object ExportReceiptStore {

    const val PREF_NAME = "cuelens_export_receipts"
    private const val KEY_ORDER = "exp_order"
    private const val KEY_PREFIX = "exp_"
    private const val MAX_ENTRIES = 32

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun keyFor(outputPath: String): String =
        KEY_PREFIX + CreationReceiptBuilder.sha256Hex(outputPath).take(24)

    /** 记录成片导出时写入 MP4 元数据的回执信息；同步 commit 保证导出成功回调后立即可查。 */
    fun remember(context: Context, outputPath: String, linked: LinkedExportInfo) {
        if (outputPath.isBlank() || linked.receiptNo.isBlank()) return
        val p = prefs(context)
        val key = keyFor(outputPath)
        val order = (p.getString(KEY_ORDER, "").orEmpty().split(',').filter { it.isNotBlank() } + key)
            .distinct()
            .takeLast(MAX_ENTRIES)
        val existing = p.getString(KEY_ORDER, "").orEmpty().split(',').filter { it.isNotBlank() }
        val removed = existing.filter { it !in order }
        val editor = p.edit()
            .putString(key, CreationReceiptBuilder.encodeLinkedExport(linked))
            .putString(KEY_ORDER, order.joinToString(","))
        removed.forEach { editor.remove(it) }
        editor.commit()
    }

    /** 按成片路径读取导出时写入的回执信息；无记录（旧版本导出 / 记录被清除）返回 null。 */
    fun find(context: Context, outputPath: String?): LinkedExportInfo? {
        val path = outputPath?.trim().orEmpty()
        if (path.isEmpty()) return null
        return CreationReceiptBuilder.decodeLinkedExport(prefs(context).getString(keyFor(path), null))
    }

    /** 当前本机保留的导出回执条数（供隐私盘点如实展示）。 */
    fun count(context: Context): Int =
        prefs(context).getString(KEY_ORDER, "").orEmpty()
            .split(',')
            .count { it.isNotBlank() }

    /** 清除本机全部导出回执索引（同步 commit）；不影响已导出的成片与系统相册。 */
    fun clear(context: Context) {
        prefs(context).edit().clear().commit()
    }
}
