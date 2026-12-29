package com.cuelens.app.data

import android.content.Context
import com.cuelens.app.audio.EdgeOfflineAsrEngine
import com.cuelens.app.cloud.DemoProjectInstaller
import com.cuelens.app.widget.CueLensWidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore

/** 全部本地数据清除的结果（用于面板如实反馈删了什么）。 */
data class LocalDataWipeResult(
    val databaseCleared: Boolean,
    val prefsCleared: List<String>,
    val filesDeleted: Int,
    val bytesFreed: Long
)

/**
 * 本地数据清除器：
 * - 「全部本地数据清除」= 清空 Room 全部表 + 清空应用全部 SharedPreferences（含导出回执索引）+ 删除应用私有 / 外部私有 / 缓存目录内容
 *   （含原片副本、导出成片、离线模型、反馈、审计日志、API Key）+ 删除本机 Keystore 中的 API Key 加密密钥与回执签名密钥。
 * - 数据库使用 Room `clearAllTables()`，保持连接有效，所有正在观察的 Flow 会自动收到空表通知，避免已关闭数据库句柄问题。
 * - 系统相册（Movies/CueLens 由 MediaStore 管理）中已导出的成片不属于应用私有数据，不会被删除。
 */
object LocalDataWiper {

    /** 本机 Keystore 中由 CueLens 创建的密钥别名（与 AndroidKeystoreApiKeyCipher / ReceiptKeystoreSigner 一致）。 */
    private val KEYSTORE_ALIASES = listOf(
        "cuelens_vlm_api_key_v1",
        "cuelens_receipt_sign_v1"
    )

    suspend fun wipeAll(context: Context): LocalDataWipeResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        DemoProjectInstaller.withLocalDataWipe(app) { wipePrivateData(app) }
    }

    private fun wipePrivateData(app: Context): LocalDataWipeResult {
        // 先释放可能持有模型文件句柄的识别器，再删文件
        runCatching { EdgeOfflineAsrEngine.releaseRecognizer() }

        val beforeBytes = LocalDataInventory.dirSize(app.filesDir) +
            LocalDataInventory.dirSize(app.cacheDir) +
            (app.getExternalFilesDir(null)?.let { LocalDataInventory.dirSize(it) } ?: 0L)

        CueDatabase.getInstance(app).clearAllTables()

        val clearedPrefs = LocalDataInventory.PREF_FILE_NAMES.mapNotNull { name ->
            runCatching {
                app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
                name
            }.getOrNull()
        }
        // 偏好清空后同步删除本机 Keystore 中的密钥材料（容错，不阻断清除）。
        deleteKeystoreEntries()

        var deleted = 0
        deleted += deleteChildren(app.filesDir)
        deleted += deleteChildren(app.cacheDir)
        app.getExternalFilesDir(null)?.let { deleted += deleteChildren(it) }

        val afterBytes = LocalDataInventory.dirSize(app.filesDir) +
            LocalDataInventory.dirSize(app.cacheDir) +
            (app.getExternalFilesDir(null)?.let { LocalDataInventory.dirSize(it) } ?: 0L)

        return LocalDataWipeResult(
            databaseCleared = true,
            prefsCleared = clearedPrefs,
            filesDeleted = deleted,
            bytesFreed = (beforeBytes - afterBytes).coerceAtLeast(0L)
        )
    }

    /** 删除 CueLens 在本机 Android Keystore 中的 API Key 加密密钥与回执签名密钥；任何异常都静默忽略。 */
    private fun deleteKeystoreEntries() {
        runCatching {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            KEYSTORE_ALIASES.forEach { alias ->
                runCatching {
                    if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
                }
            }
        }
    }

    /** 删除目录下所有子项（保留目录本身），返回删除的顶层条目数。 */
    fun deleteChildren(dir: File): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        var count = 0
        dir.listFiles()?.forEach { child ->
            if (deleteRecursively(child)) count++
        }
        return count
    }

    private fun deleteRecursively(file: File): Boolean {
        return runCatching {
            if (file.isDirectory) file.deleteRecursively() else file.delete()
            !file.exists()
        }.getOrDefault(false)
    }

    /** 全部清除后把 5 款桌面小组件重置为空工程状态，避免首页继续显示已删除的项目标题 / 待办 / 章节。 */
    fun refreshWidgetAfterWipe(context: Context) {
        runCatching {
            CueLensWidgetUpdater.resetAfterWipe(context)
        }
    }
}
