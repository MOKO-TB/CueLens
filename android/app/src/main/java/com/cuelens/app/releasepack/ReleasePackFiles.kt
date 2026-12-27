package com.cuelens.app.releasepack

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.cloud.PublishPackGenerator
import com.cuelens.app.cover.CoverAspectPreset
import com.cuelens.app.cover.CoverLayoutStyle
import com.cuelens.app.cover.CoverSpec
import com.cuelens.app.cover.CoverSpecPlanner
import com.cuelens.app.cover.CoverStudioRenderer
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.receipt.CreationReceipt
import com.cuelens.app.receipt.CreationReceiptFormatter
import com.cuelens.app.receipt.CreationReceiptJson
import com.cuelens.app.share.ReviewLayoutPlan
import com.cuelens.app.share.ShareReviewLogic
import com.cuelens.app.share.ShareReviewRenderer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/**
 * 「一句话发布物料包」产物落盘（Android 层）：
 * 封面复用 CoverStudio 渲染、长图复用分享回顾渲染器、回执复用创作回执格式化器、
 * zip 沿用工程包的安全条目路径校验；所有文件写入应用外部私有目录 Documents/CueLens/release_packs/。
 * 不上传任何文件，不写入系统相册之外的公共目录。
 */
object ReleasePackFiles {

    const val PACKS_DIR_NAME = "release_packs"

    fun packsRoot(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        return File(base, "CueLens/$PACKS_DIR_NAME").apply { if (!exists()) mkdirs() }
    }

    fun createPackDir(context: Context, projectTitle: String, timestampMs: Long): File =
        File(packsRoot(context), ReleasePackLogic.packFolderName(projectTitle, timestampMs))
            .apply { if (!exists()) mkdirs() }

    /** 流式复制成片到发布包文件夹（不改动原导出文件）。 */
    fun copyFile(src: File, dst: File): Boolean {
        if (!src.exists() || !src.isFile) return false
        dst.parentFile?.mkdirs()
        return runCatching {
            FileInputStream(src).use { input ->
                FileOutputStream(dst).use { output -> input.copyTo(output, 64 * 1024) }
            }
            dst.length() > 0L
        }.getOrDefault(false)
    }

    /**
     * 封面：端侧优选封面候选帧（复用 PublishPackGenerator）→ CoverStudio 排版渲染 →
     * 按目标画幅居中裁切（1:1 / 9:16 等由 3:4 / 16:9 模板裁切得到）→ JPEG 落盘。
     */
    fun saveCover(
        context: Context,
        clips: List<ClipEntity>,
        title: String,
        subtitle: String,
        aspect: ExportAspectRatio,
        outFile: File
    ): Boolean {
        val candidate = PublishPackGenerator.extractCoverCandidates(context, clips, maxCount = 1).firstOrNull()
            ?: return false
        val frame = runCatching { BitmapFactory.decodeFile(candidate.filePath) }.getOrNull() ?: return false
        val preset = if (aspect == ExportAspectRatio.LANDSCAPE_16_9) {
            CoverAspectPreset.LANDSCAPE_16_9
        } else {
            CoverAspectPreset.PORTRAIT_3_4
        }
        val spec = CoverSpecPlanner.normalize(
            rawTitle = title,
            rawSubtitle = subtitle,
            rawTag = "CUELENS",
            style = CoverLayoutStyle.GRADIENT_BOTTOM,
            aspect = preset
        )
        val rendered = runCatching { CoverStudioRenderer.renderCoverBitmap(frame, spec) }.getOrNull()
        frame.recycle()
        if (rendered == null) return false
        val finalBitmap = cropToAspect(rendered, aspect)
        return writeJpeg(finalBitmap, outFile).also {
            if (finalBitmap !== rendered) rendered.recycle()
            finalBitmap.recycle()
        }
    }

    /** 按目标画幅居中裁切（ORIGINAL 或比例一致时原样返回）。 */
    private fun cropToAspect(bitmap: Bitmap, aspect: ExportAspectRatio): Bitmap {
        if (aspect == ExportAspectRatio.ORIGINAL || aspect.ratio <= 0f) return bitmap
        val current = bitmap.width.toFloat() / bitmap.height.toFloat()
        if (abs(current - aspect.ratio) < 0.01f) return bitmap
        val rect = CoverSpecPlanner.computeCenterCropRect(bitmap.width, bitmap.height, aspect.width, aspect.height)
        val w = (rect[2] - rect[0]).coerceAtLeast(1)
        val h = (rect[3] - rect[1]).coerceAtLeast(1)
        return runCatching { Bitmap.createBitmap(bitmap, rect[0], rect[1], w, h) }.getOrDefault(bitmap)
    }

    /** 分享回顾长图：复用既有渲染器（1080 宽），JPEG 落盘。 */
    fun saveReview(plan: ReviewLayoutPlan, coverPath: String?, outFile: File): Boolean {
        val bitmap = runCatching {
            ShareReviewRenderer.render(plan, coverPath, ShareReviewLogic.BASE_WIDTH)
        }.getOrNull() ?: return false
        return writeJpeg(bitmap, outFile).also { bitmap.recycle() }
    }

    private fun writeJpeg(bitmap: Bitmap, outFile: File): Boolean {
        outFile.parentFile?.mkdirs()
        return runCatching {
            FileOutputStream(outFile).use { fos -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, fos) }
            outFile.length() > 0L
        }.getOrDefault(false)
    }

    /** 创作回执四份文件（JSON / TXT / MD / 可打印 HTML）直接写入发布包文件夹。 */
    fun writeReceiptFiles(receipt: CreationReceipt, dir: File): List<File> {
        dir.mkdirs()
        val base = ReleasePackLogic.RECEIPT_BASE_NAME
        val json = File(dir, "$base.json")
        val txt = File(dir, "$base.txt")
        val md = File(dir, "$base.md")
        val html = File(dir, "$base.html")
        json.writeText(CreationReceiptJson.formatJson(receipt), Charsets.UTF_8)
        txt.writeText(CreationReceiptFormatter.formatPlainText(receipt), Charsets.UTF_8)
        md.writeText(CreationReceiptFormatter.formatMarkdown(receipt), Charsets.UTF_8)
        html.writeText(CreationReceiptFormatter.formatPrintableHtml(receipt), Charsets.UTF_8)
        return listOf(json, txt, md, html)
    }

    /**
     * 可选 zip：把发布包文件夹内全部产物打包为同名 .zip（平铺条目，沿用工程包的安全路径校验）。
     * 已存在的旧 zip 会被本次打包替换（仅替换 zip 本身，不改动任何产物文件）。
     */
    fun zipPackDir(dir: File, zipFile: File): Boolean {
        val files = dir.listFiles()?.filter { it.isFile && it.length() > 0L }?.sortedBy { it.name }.orEmpty()
        if (files.isEmpty()) return false
        return runCatching {
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                files.forEach { file ->
                    val entryName = file.name
                    if (!ProjectBundleCodec.isSafeZipEntryPath(entryName)) return@forEach
                    zos.putNextEntry(ZipEntry(entryName))
                    FileInputStream(file).use { fis -> fis.copyTo(zos, 64 * 1024) }
                    zos.closeEntry()
                }
            }
            zipFile.length() > 0L
        }.getOrDefault(false)
    }
}
