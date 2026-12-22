package com.cuelens.app.util

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 轻量级隐私安全本地崩溃日志记录器（仅写入应用私有目录 `files/crash_logs/`，最多保留 5 份，从不上传）。
 */
object LocalCrashLogger {
    private const val DIR_NAME = "crash_logs"
    private const val MAX_FILES = 5
    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val entry = formatCrashEntry(
                    threadName = thread.name,
                    throwable = throwable,
                    timestampMs = System.currentTimeMillis()
                )
                writeEntry(File(appContext.filesDir, DIR_NAME), entry)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /**
     * 格式化精简崩溃摘要（纯 Kotlin 可 JVM 单测，自动剔除可能包含用户名的路径片段）。
     */
    fun formatCrashEntry(
        threadName: String,
        throwable: Throwable,
        timestampMs: Long = System.currentTimeMillis()
    ): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(timestampMs))
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stackLines = sw.toString()
            .lineSequence()
            .take(24)
            .map { line -> sanitizePath(line) }
            .joinToString("\n")
        val msg = sanitizePath(throwable.message.orEmpty().take(240))
        return buildString {
            appendLine("time=$ts")
            appendLine("thread=$threadName")
            appendLine("type=${throwable.javaClass.name}")
            if (msg.isNotBlank()) appendLine("message=$msg")
            appendLine("stack:")
            appendLine(stackLines)
        }
    }

    private fun sanitizePath(raw: String): String {
        return raw
            .replace(Regex("/data/user/\\d+/"), "<app_data>/")
            .replace(Regex("/storage/emulated/\\d+/"), "<storage>/")
    }

    private fun writeEntry(dir: File, content: String) {
        dir.mkdirs()
        val outFile = File(dir, "crash_${System.currentTimeMillis()}.log")
        outFile.writeText(content, Charsets.UTF_8)
        val all = dir.listFiles { f -> f.isFile && f.extension.equals("log", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        all.drop(MAX_FILES).forEach { runCatching { it.delete() } }
    }
}
