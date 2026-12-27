package com.cuelens.app

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S01 静态契约回归（源码级，不启动 Android）：
 * 锁定「唯一临时输出 → 可读校验 → 才更新路径/回执/相册」「失败横幅有原因/重试/返回编辑」
 * 「区分合成失败与本地成功但相册失败」「单次/批量 token 与冻结快照」等关键接线，防止后续回退。
 */
class S01ExportRecoveryContractTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            "src/main/java/com/cuelens/app/$relative",
            "app/src/main/java/com/cuelens/app/$relative",
            "android/app/src/main/java/com/cuelens/app/$relative",
            relative
        )
        val file = candidates.map { File(it) }.firstOrNull { it.exists() }
            ?: error("source not found: $relative")
        return file.readText()
    }

    @Test
    fun `exporters never write directly to final path and verify before committing`() {
        for (file in listOf("cloud/LocalTimelineExporter.kt", "cloud/PictureReplacementExporter.kt")) {
            val src = source(file)
            assertTrue("$file 必须创建唯一临时输出", src.contains("ExportOutputFiles.createUniqueTempFile"))
            assertTrue("$file 必须校验临时成片可读", src.contains("ExportOutputFiles.verifyReadableMp4"))
            assertTrue("$file 必须校验通过后才提交最终成片", src.contains("ExportOutputFiles.commitVerifiedTemp"))
            assertTrue("$file 只能清理本次临时文件", src.contains("ExportOutputFiles.deleteOwnedTemp"))
            assertTrue("$file 必须识别 obsolete surface 失败", src.contains("shouldRetryWithCompatibility"))
            assertTrue("$file 必须把相册失败原因回传而非只报 false", src.contains("galleryError") || src.contains("publish.error") || src.contains("published.error"))
            assertFalse("$file 不得先写最终文件再校验", src.contains("outFile.absolutePath"))
        }
    }

    @Test
    fun `exporter rejects invalid sources and invalid replacements instead of dropping shots`() {
        val local = source("cloud/LocalTimelineExporter.kt")
        assertTrue(local.contains("源素材文件缺失或为空"))
        assertTrue(local.contains("未生成新成片"))
        val replacement = source("cloud/PictureReplacementExporter.kt")
        assertTrue(replacement.contains("换画面关联不可用"))
        assertFalse("失效换画面不得被静默过滤后继续导出", replacement.contains("val activeReplacements = pictureReplacements.filter"))
        // 根因回归：独立音频序列必须为无音轨片段补等长静音，不能让音频先结束
        assertTrue(replacement.contains("hasUsableAudioTrack"))
        assertTrue(replacement.contains("createSilentWavFile"))
        assertTrue(replacement.contains("buildSilentAudioItem"))
        assertTrue(replacement.contains("音频序列与视频序列等长"))
        // S02 交接回归：补充片带 B 帧时裁剪末尾会丢 2 帧 → 统一规格预转无 B 帧临时文件；只重编码补充片并清理临时文件
        assertTrue(replacement.contains("normalizeReplacementSupplements"))
        assertTrue(replacement.contains("共享同一目标画布") || replacement.contains("normalizedSupplements"))
        assertTrue(replacement.contains("normalizedSupplementFiles.forEach { ExportOutputFiles.deleteOwnedTemp(it) }"))
        assertTrue(replacement.contains("补充片兼容重编码"))
        assertTrue("补充片兼容重编码必须强制 Baseline 无 B 帧", replacement.contains("AVCProfileBaseline"))
        assertTrue(replacement.contains("DefaultEncoderFactory"))
        // 补充片自身脱敏框必须先于 Presentation 绘制，才能随 FIT/CROP 一起变换（不能画到黑边或错位）
        val suppFn = replacement.substringAfter("private fun buildSupplementVideoItem(")
        val overlayAt = suppFn.indexOf("createManualRedactionOverlay")
        val presentationAt = suppFn.indexOf("Presentation.createForWidthAndHeight(targetWidth, targetHeight, fitLayout)")
        assertTrue("补充片脱敏框应先于画幅适配", overlayAt >= 0 && presentationAt > overlayAt)
    }

    @Test
    fun `no audio track clips get silent wav gap instead of shortening audio sequence`() {
        val outputFiles = source("export/ExportOutputFiles.kt")
        assertTrue(outputFiles.contains("fun hasUsableAudioTrack"))
        assertTrue(outputFiles.contains("fun createSilentWavFile"))
        assertTrue(outputFiles.contains("RIFF"))
        val exporter = source("cloud/PictureReplacementExporter.kt")
        assertTrue(exporter.contains("audioPresenceByClip[clip.id] == true"))
        assertTrue(exporter.contains("buildSilentAudioItem(silentWavFile, clipOutDurMs)"))
        assertTrue("静音补位文件必须与其它临时文件一起只清理本次创建的", exporter.contains("deleteOwnedTemp(silentWavFile)"))
    }

    @Test
    fun `gallery publisher returns reason and cleans only its own pending item`() {
        val src = source("cloud/GalleryMediaPublisher.kt")
        assertTrue(src.contains("data class GalleryPublishResult"))
        assertTrue(src.contains("val error: String?"))
        assertTrue(src.contains("internal interface VideoGallerySink"))
        assertTrue(src.contains("internal fun publishVideoWithSink"))
        assertTrue(src.contains("sink.deletePending(handle)"))
        assertTrue(src.contains("contentResolver.delete(Uri.parse(handle)"))
        assertTrue(src.contains("系统相册拒绝创建条目"))
        assertTrue(src.contains("写入系统相册失败"))
        assertTrue(src.contains("IS_PENDING"))
        assertTrue("相册拒绝受控注入必须仅在 debuggable 构建可用", src.contains("FLAG_DEBUGGABLE"))
        assertTrue(src.contains("consumeDebugForcedGalleryFailure"))
        val sinkTest = source("../../../../../test/java/com/cuelens/app/GalleryPublishSinkTest.kt")
        assertTrue(sinkTest.contains("insert returning null"))
        assertTrue(sinkTest.contains("mark published failure"))
    }

    @Test
    fun `single export uses token guards and updates path receipt only after validated success`() {
        val src = source("ui/MainViewModelExportAndShare.kt")
        assertTrue(src.contains("singleExportRunToken"))
        assertTrue(src.contains("if (token != singleExportRunToken"))
        assertTrue(src.contains("ExportOutputFiles.validate") || src.contains("校验通过"))
        // 旧路径更新与回执写入只出现在 onSuccess 回调内
        val onSuccessBlock = src.substringAfter("onSuccess = { path, galleryUri, savedToGallery, galleryError ->", "")
        assertTrue(onSuccessBlock.isNotEmpty())
        assertTrue(onSuccessBlock.contains("ExportReceiptStore.remember"))
        assertTrue(onSuccessBlock.contains("repository.updateLastExportPath(projectId, path)"))
        val onErrorBlock = src.substringAfter("onError = { err ->", "")
        assertFalse("失败回调不得更新 lastExportPath", onErrorBlock.substringBefore("}").contains("updateLastExportPath"))
    }

    @Test
    fun `batch export freezes replacements and distinguishes local success from gallery failure`() {
        val state = source("ui/MainViewModelState.kt")
        assertTrue(state.contains("pictureReplacements: List<ResolvedPictureReplacement>"))
        val vm = source("ui/MainViewModelExportAndShare.kt")
        assertTrue(vm.contains("pictureReplacements = snap.pictureReplacements"))
        assertTrue(vm.contains("galleryError = if (savedToGallery)"))
        val logic = source("export/BatchExportLogic.kt")
        assertTrue(logic.contains("val galleryError: String = \"\""))
        val ui = source("ui/screens/EditStudioExportAndStyle.kt")
        assertTrue(ui.contains("本地可用 · 相册保存失败"))
    }

    @Test
    fun `failure banner offers retry and return to edit and shows preserved old output`() {
        val ui = source("ui/screens/EditStudioExportAndStyle.kt")
        assertTrue(ui.contains("合成未完成"))
        assertTrue(ui.contains("重试导出"))
        assertTrue(ui.contains("返回编辑"))
        assertTrue(ui.contains("上次成功成片仍保留"))
        assertTrue(ui.contains("本地成片已通过校验"))
        assertTrue(ui.contains("写入系统相册失败"))
        assertTrue(ui.contains("重试保存到相册"))
        val screen = source("ui/screens/EditStudioScreen.kt")
        assertTrue("失败 / 相册失败时必须自动切到核对导出页签让横幅可见", screen.contains("shouldReveal"))
        assertTrue(screen.contains("session.phoneBottomTab = 3"))
        assertTrue(screen.contains("session.tabletInspectorTab = 2"))
        // 现有回归文案必须保留：成功分支仍区分相册条目与本地工作副本
        val success = ui.substringAfter("is ExportStatus.Success ->").substringBefore("is ExportStatus.Failed ->")
        assertTrue(success.contains("已导出并保存至系统相册（Movies/CueLens）"))
        assertTrue(success.contains("相册条目："))
        assertTrue(success.contains("本地工作副本："))
    }

    @Test
    fun `retry gallery save and return to edit are wired through both workspaces`() {
        val phone = source("ui/screens/EditStudioPhoneWorkspace.kt")
        val tablet = source("ui/screens/EditStudioTabletWorkspace.kt")
        for (src in listOf(phone, tablet)) {
            assertTrue(src.contains("onRetryGallerySave = actions.onRetryGallerySave"))
            assertTrue(src.contains("onReturnToEdit ="))
        }
        assertTrue(source("ui/screens/EditStudioState.kt").contains("val onRetryGallerySave: () -> Unit = {}"))
        assertTrue(source("MainActivity.kt").contains("onRetryGallerySave = { vm.retryGallerySave() }"))
        assertTrue(source("ui/MainViewModel.kt").contains("fun retryGallerySave()"))
        assertTrue(source("ui/MainViewModelExportAndShare.kt").contains("retryGallerySaveImpl"))
    }

    @Test
    fun `gallery failure path does not delete validated local output and retries only gallery`() {
        val exporter = source("cloud/LocalTimelineExporter.kt")
        val onCompleted = exporter.substringAfter("override fun onCompleted").substringBefore("override fun onError")
        assertTrue(onCompleted.contains("commitVerifiedTemp"))
        assertTrue(onCompleted.contains("GalleryMediaPublisher.publishVideoToGallery"))
        assertTrue("相册失败不得删除已校验成片", !onCompleted.contains("finalFile.delete") && !onCompleted.contains("committedFile.delete"))
        val vm = source("ui/MainViewModelExportAndShare.kt")
        val retryBlock = vm.substringAfter("internal fun MainViewModel.retryGallerySaveImpl()")
        assertTrue(retryBlock.contains("GalleryMediaPublisher.publishVideoToGallery"))
        assertFalse("重试相册只需重传本地成片，不应重新启动合成导出", retryBlock.contains("PictureReplacementExporter.exportClips"))
    }
}
