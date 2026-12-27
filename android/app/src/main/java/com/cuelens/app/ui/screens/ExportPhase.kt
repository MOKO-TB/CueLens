package com.cuelens.app.ui.screens

import com.cuelens.app.model.ExportStatus

/**
 * R15：导出结果的一句话标题。每个阶段必须可区分，尤其不能把「相册写入失败」写成已保存 / 已分享。
 */
internal enum class ExportPhase(val title: String) {
    IDLE(""), RENDERING("正在合成"), LOCAL("本地成片已生成"), SAVED("已保存到相册"),
    GALLERY_FAILED("相册写入失败"), RETRYING("正在保存到相册"), FAILED("导出失败")
}

internal fun ExportStatus.resultPhase(): ExportPhase = when (this) {
    ExportStatus.Idle -> ExportPhase.IDLE
    is ExportStatus.Running -> ExportPhase.RENDERING
    is ExportStatus.Failed -> ExportPhase.FAILED
    is ExportStatus.Success -> when {
        savedToGallery -> ExportPhase.SAVED
        galleryRetryInFlight -> ExportPhase.RETRYING
        !galleryError.isNullOrBlank() -> ExportPhase.GALLERY_FAILED
        else -> ExportPhase.LOCAL
    }
}
