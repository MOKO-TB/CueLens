package com.cuelens.app.cloud

import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.cuelens.app.export.BatchExportLogic
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * 系统相册写入工具：
 * 将导出的成片 MP4 与封面图片直接写入手机系统相册（Movies/CueLens 与 Pictures/CueLens），
 * 兼容 Android 8.0 ~ Android 15 Scoped Storage。
 */
object GalleryMediaPublisher {

    /**
     * 视频写入系统相册的结果：成功时 [uri] 为相册条目（content:// 或 SDK<29 的绝对路径），
     * 失败时 [error] 为可展示的中文原因。调用方据此区分「合成失败」与「本地成片已成功但相册保存失败」。
     */
    data class GalleryPublishResult(
        val success: Boolean,
        val uri: String?,
        val error: String?
    )

    /**
     * 相册写入的最小可测试抽象：
     * - [insertPending] 创建本次待发布条目并返回本次句柄（MediaStore content:// 或旧版文件路径）；
     * - [openOutput] 打开条目输出流；[markPublished] 转正（清除 IS_PENDING / 触发扫描）；
     * - [deletePending] 只在本次创建失败时清理本次句柄，**绝不删除已有相册条目**。
     */
    internal interface VideoGallerySink {
        fun insertPending(displayName: String): String?
        fun openOutput(handle: String): OutputStream?
        fun markPublished(handle: String): Boolean
        fun deletePending(handle: String)
    }

    private class MediaStoreVideoSink(private val context: Context) : VideoGallerySink {
        override fun insertPending(displayName: String): String? {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CueLens")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            return uri.toString()
        }

        override fun openOutput(handle: String): OutputStream? =
            context.contentResolver.openOutputStream(Uri.parse(handle))

        override fun markPublished(handle: String): Boolean {
            val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            return context.contentResolver.update(Uri.parse(handle), values, null, null) > 0
        }

        override fun deletePending(handle: String) {
            runCatching { context.contentResolver.delete(Uri.parse(handle), null, null) }
        }
    }

    private class LegacyFileVideoSink(
        private val context: Context,
        private val moviesDir: File
    ) : VideoGallerySink {
        override fun insertPending(displayName: String): String? {
            if (!moviesDir.exists() && !moviesDir.mkdirs() && !moviesDir.isDirectory) {
                throw IOException("无法创建系统相册目录 Movies/CueLens")
            }
            return File(moviesDir, displayName).absolutePath
        }

        override fun openOutput(handle: String): OutputStream = FileOutputStream(File(handle))

        override fun markPublished(handle: String): Boolean {
            MediaScannerConnection.scanFile(context, arrayOf(handle), arrayOf("video/mp4"), null)
            return true
        }

        override fun deletePending(handle: String) {
            runCatching { File(handle).delete() }
        }
    }

    /**
     * 纯流程：将已校验的本地 MP4 通过 [sink] 写入相册。
     * 仅当本次条目创建、完整写入（字节数一致）并转正成功后才返回成功；
     * 任一步失败（拒绝创建 / 拒绝打开输出流 / 复制异常 / 字节数不一致 / 转正失败）只清理**本次句柄**，
     * 不在相册留下半成品或空 pending 条目。
     */
    internal fun publishVideoWithSink(
        sourceMp4: File,
        displayName: String,
        sink: VideoGallerySink
    ): GalleryPublishResult {
        if (!sourceMp4.exists() || !sourceMp4.isFile) {
            return GalleryPublishResult(false, null, "本地成片不存在，无法写入系统相册")
        }
        if (sourceMp4.length() <= 0L) {
            return GalleryPublishResult(false, null, "本地成片为空（0 字节），无法写入系统相册")
        }
        var pendingHandle: String? = null
        try {
            val handle = sink.insertPending(displayName)
                ?: return GalleryPublishResult(false, null, "系统相册拒绝创建条目（MediaStore.insert 返回空）")
            pendingHandle = handle
            val outStream = sink.openOutput(handle)
            if (outStream == null) {
                sink.deletePending(handle)
                pendingHandle = null
                return GalleryPublishResult(false, null, "系统相册拒绝打开输出流")
            }
            var copied = 0L
            outStream.use { out ->
                FileInputStream(sourceMp4).use { input ->
                    copied = input.copyTo(out, 64 * 1024)
                }
            }
            if (copied != sourceMp4.length()) {
                sink.deletePending(handle)
                pendingHandle = null
                return GalleryPublishResult(
                    false, null,
                    "写入相册字节数不一致（已写 $copied / 应为 ${sourceMp4.length()}）"
                )
            }
            if (!sink.markPublished(handle)) {
                sink.deletePending(handle)
                pendingHandle = null
                return GalleryPublishResult(false, null, "相册条目转正失败（IS_PENDING 未清除）")
            }
            pendingHandle = null
            return GalleryPublishResult(true, handle, null)
        } catch (t: Throwable) {
            if (pendingHandle != null) {
                // 输出流已由 use 关闭后再清理；只清理本次创建的条目
                sink.deletePending(pendingHandle)
            }
            return GalleryPublishResult(
                false, null,
                "写入系统相册失败（${t.message?.take(160) ?: t.javaClass.simpleName}）"
            )
        }
    }

    /**
     * 写入系统相册视频（Movies/CueLens）。
     * @param aspectTag 多画幅批量导出时的画幅文件名后缀（如 "16x9"）；空串时保持原有命名 `<标题>_<ts>.mp4`。
     */
    /**
     * 仅 Debug 构建可用的相册拒绝受控注入：在应用私有目录放 `s01_force_gallery_failure` 标记文件，
     * 下一次写入相册会一次性返回失败原因（不创建 MediaStore 条目），用于复测「本地成功但相册保存失败」。
     * Release / 非 debuggable 构建永远返回 null；不读取任何外部可控输入。
     */
    internal fun consumeDebugForcedGalleryFailure(context: Context): String? {
        val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return null
        val marker = File(context.filesDir, "s01_force_gallery_failure")
        if (!marker.exists()) return null
        runCatching { marker.delete() }
        return "调试注入：模拟系统相册拒绝写入（QA 受控失败，已消耗一次性标记）"
    }

    fun publishVideoToGallery(
        context: Context,
        sourceMp4: File,
        displayTitle: String = "CueLens",
        aspectTag: String = ""
    ): GalleryPublishResult {
        consumeDebugForcedGalleryFailure(context)?.let { injected ->
            return GalleryPublishResult(false, null, injected)
        }
        val fileName = BatchExportLogic.buildGalleryVideoFileName(
            projectTitle = displayTitle,
            timestampMs = System.currentTimeMillis(),
            aspectTag = aspectTag
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishVideoWithSink(sourceMp4, fileName, MediaStoreVideoSink(context))
        } else {
            @Suppress("DEPRECATION")
            val moviesDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "CueLens"
            )
            publishVideoWithSink(sourceMp4, fileName, LegacyFileVideoSink(context, moviesDir))
        }
    }

    fun publishImageToGallery(
        context: Context,
        bitmap: Bitmap,
        fileNamePrefix: String = "CueLens_Cover"
    ): Pair<Boolean, String?> {
        val fileName = "${fileNamePrefix}_${System.currentTimeMillis()}.jpg"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CueLens")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return false to null
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)
                } ?: return false to null
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true to uri.toString()
            }.getOrDefault(false to null)
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                val picDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "CueLens"
                )
                if (!picDir.exists() && !picDir.mkdirs()) return false to null
                val dest = File(picDir, fileName)
                FileOutputStream(dest).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)
                }
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("image/jpeg"), null)
                true to dest.absolutePath
            }.getOrDefault(false to null)
        }
    }
}
