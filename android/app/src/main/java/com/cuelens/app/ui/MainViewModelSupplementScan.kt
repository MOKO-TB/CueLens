package com.cuelens.app.ui

import androidx.lifecycle.viewModelScope
import com.cuelens.app.data.pictureReplacements
import com.cuelens.app.edge.EdgeSensitiveRegionEngine
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.replace.SupplementClipScanner
import com.cuelens.app.replace.SupplementScanCoordinator
import com.cuelens.app.replace.SupplementScanOutcome
import com.cuelens.app.replace.SupplementScanPhase
import com.cuelens.app.replace.SupplementScanUiState
import com.cuelens.app.replace.SupplementScanWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * R11 · 补充素材一键隐私扫描（ViewModel 扩展）。
 *
 * - 只向 R12 暴露 [MainViewModel.requestClipSensitiveScan]（按工程 + 素材 ID）；
 * - 换画面状态卡 / 核对弹窗通过 [scanSupplementClipForReplacement] / [rescanSupplementClip] / [cancelSupplementScan] 接线；
 * - 扫描只更新目标素材的脱敏框与扫描记录两列（受保护写入），不触碰关联、includeInEdit、时间线、字幕或豁免；
 * - 扫描完成后只刷新界面态并提示用户重新走原导出 / 发布前检查，绝不自动导出。
 */

/** 组装协调器：注入 Room、端侧启发式引擎、受保护写入与当前工程 / 总开关。 */
internal fun MainViewModel.buildSupplementScanCoordinator(): SupplementScanCoordinator = SupplementScanCoordinator(
    scope = viewModelScope,
    activeProjectId = { _activeProjectId.value },
    sensitiveRedactionEnabled = { _vlmConfig.value.sensitiveRedactionEnabled },
    loadClip = { clipId -> repository.getClip(clipId) },
    scanner = SupplementClipScanner { target ->
        // 用户显式发起后才读取媒体；后台线程执行，取消时中断阻塞抽帧，结果由协调器再次核对后才落库。
        val result = withContext(Dispatchers.IO) {
            runInterruptible {
                EdgeSensitiveRegionEngine.scanClip(
                    filePath = target.filePath,
                    trimStartMs = target.trimStartMs,
                    trimEndMs = target.scanEndMs
                )
            }
        }
        SupplementScanOutcome(detectedRegions = result.detectedRegions, info = result.info)
    },
    writer = SupplementScanWriter { target, expectedRegionsJson, regionsJson, scanJson ->
        repository.updateClipSensitiveScanIfUnchanged(
            clipId = target.clipId,
            projectId = target.projectId,
            filePath = target.filePath,
            trimStartMs = target.trimStartMs,
            trimEndMs = target.trimEndMs,
            durationMs = target.durationMs,
            expectedRegionsJson = expectedRegionsJson,
            regionsJson = regionsJson,
            scanJson = scanJson
        )
    },
    onState = { clipId, state -> onSupplementScanStateChanged(clipId, state) }
)

/** R11 对 R12 的交接接口实现：按工程 + 素材 ID 请求扫描；同一工程同一素材并发合并。 */
internal fun MainViewModel.requestClipSensitiveScanImpl(projectId: Long, clipId: Long): Boolean =
    supplementScanCoordinator.request(projectId, clipId)

/**
 * 换画面问题行「扫描该素材」：先核对当前工程与换画面关联仍引用该补充素材（关联 ID / 素材 ID），
 * 再按素材 ID 请求扫描；素材归属与文件可读性由协调器异步核对。
 */
fun MainViewModel.scanSupplementClipForReplacement(clipId: Long): Boolean {
    val projectId = _activeProjectId.value ?: return false
    val referenced = repository.pictureReplacements(projectId).any { it.supplementClipId == clipId }
    if (!referenced) {
        _pictureReplacementMessage.value = "换画面关联已不存在，无需扫描补充素材 #$clipId。"
        return false
    }
    return supplementScanCoordinator.request(projectId, clipId)
}

/** 核对弹窗里的显式「重新扫描」：允许覆盖已完成 / 无有效帧记录，但仍核对工程、归属、文件与总开关。 */
fun MainViewModel.rescanSupplementClip(clipId: Long): Boolean {
    val projectId = _activeProjectId.value ?: return false
    return supplementScanCoordinator.request(projectId, clipId, force = true)
}

/** 取消正在进行的补充素材扫描（结果不写入，可重新发起）。 */
fun MainViewModel.cancelSupplementScan(clipId: Long) {
    val projectId = _activeProjectId.value ?: return
    supplementScanCoordinator.cancel(projectId, clipId)
}

/** 工程切换：取消其它工程的扫描任务并清掉它们的瞬时状态，旧回调不会再写库。 */
internal fun MainViewModel.onSupplementScanProjectChanged(projectId: Long?) {
    supplementScanCoordinator.onProjectChanged(projectId)
}

/** 协调器状态回调（主线程）：只更新内存界面态与提示；落库由协调器的受保护写入完成。 */
internal fun MainViewModel.onSupplementScanStateChanged(clipId: Long, state: SupplementScanUiState?) {
    _supplementScanStates.value = if (state == null) {
        _supplementScanStates.value - clipId
    } else {
        _supplementScanStates.value + (clipId to state)
    }
    val projectId = _activeProjectId.value
    if (projectId == null) return
    if (state != null && state.projectId != projectId) return
    when (val phase = state?.phase) {
        is SupplementScanPhase.Running -> {
            _pictureReplacementMessage.value = "正在扫描补充素材 #$clipId（端侧离线抽帧，可取消）…"
        }
        is SupplementScanPhase.Verified -> {
            val counts = SensitiveRedactionRules.formatCounts(phase.categoryCounts)
            _pictureReplacementMessage.value = "补充素材 #$clipId 扫描完成：抽帧 ${phase.info.sampledFrames}，" +
                "自动敏感框 ${phase.autoRegions} 个（$counts），手动 / 模板框 ${phase.manualRegions} 个保留。" +
                "请人工核对；回到换画面卡后重新点「导出」或发布前检查（不会自动导出）。"
        }
        is SupplementScanPhase.NoFrame -> {
            _pictureReplacementMessage.value = "补充素材 #$clipId 未抽到有效画面帧（文件损坏或格式不支持），" +
                "不能视作已通过；请重选补充素材或移除换画面。"
        }
        is SupplementScanPhase.Failed -> {
            _pictureReplacementMessage.value = "补充素材 #$clipId 扫描失败：${phase.message}"
        }
        is SupplementScanPhase.Cancelled -> {
            _pictureReplacementMessage.value = "已取消扫描补充素材 #$clipId，结果未写入；需要时可重新点「扫描该素材」。"
        }
        is SupplementScanPhase.Blocked -> {
            _pictureReplacementMessage.value = "无法扫描补充素材 #$clipId：${phase.message}"
        }
        null -> Unit
    }
}
