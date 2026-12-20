package com.cuelens.app.cloud

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.cuelens.app.export.BatchExportLogic
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * 系统相册写入工具：
 * 将导出的成片 MP4 与封面图片直接写入手机系统相册（Movies/CueLens 与 Pictures/CueLens），
 * 兼容 Android 8.0 ~ Android 15 Scoped Storage。
 */
object GalleryMediaPublisher {

    /**
     * @param aspectTag 多画幅批量导出时的画幅文件名后缀（如 "16x9"）；空串时保持原有命名 `<标题>_<ts>.mp4`。
     */
    fun publishVideoToGallery(
        context: Context,
        sourceMp4: File,
        displayTitle: String = "CueLens",
        aspectTag: String = ""
    ): Pair<Boolean, String?> {
        if (!sourceMp4.exists() || sourceMp4.length() == 0L) return false to null
        val fileName = BatchExportLogic.buildGalleryVideoFileName(
            projectTitle = displayTitle,
            timestampMs = System.currentTimeMillis(),
            aspectTag = aspectTag
        )

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CueLens")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return false to null
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceMp4).use { input ->
                        input.copyTo(out, 64 * 1024)
                    }
                } ?: return false to null
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true to uri.toString()
            }.getOrDefault(false to null)
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                val moviesDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "CueLens"
                )
                if (!moviesDir.exists() && !moviesDir.mkdirs()) return false to null
                val dest = File(moviesDir, fileName)
                FileInputStream(sourceMp4).use { input ->
                    FileOutputStream(dest).use { out ->
                        input.copyTo(out, 64 * 1024)
                    }
                }
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
                true to dest.absolutePath
            }.getOrDefault(false to null)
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
