package com.cuelens.app.replace

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.privacy.SensitiveScanInfo
import java.io.File

/**
 * R11 · 补充素材一键隐私扫描（按素材 ID，纯 Kotlin 模型 / 规则，无 Android 依赖，可 JVM 单测）。
 *
 * 背景：换画面「只换画面，保留原声」选中的补充素材常常不在时间线上（includeInEdit=false），
 * 既有扫描只覆盖已入剪片段，导致补充片未扫描时导出被拦截、文案却指向不存在的入口。
 *
 * 约定：
 * - 扫描以「工程 + 素材 ID」为键，只读目标素材自己的裁剪窗口与文件；
 * - 只写目标素材的 `manualRedactRegionsJson`（合并后，保留手动 / 模板框）与 `sensitiveScanJson` 两列，
 *   不触碰 includeInEdit、时间线顺序、豁免、字幕或关联；
 * - 无有效帧（noFrame / sampledFrames <= 0）、引擎不可用、被取消或未写入都不算通过
 *   （通过口径始终是 [PictureReplacementEngine.redactionVerified]）；
 * - 用户显式发起后才读取媒体；切工程 / 删除 / 换源 / 裁剪变化后旧结果一律不落库。
 */

/**
 * R11 对 R12 的唯一交接接口：按工程 + 素材 ID 请求端侧敏感扫描。
 * R12 只需调用本接口，不要直接触碰扫描队列、合并、落库或扫描记录格式。
 *
 * @return true 表示已受理（新发起，或合并到同一工程同一素材进行中的请求）；
 *         false 表示同步前置校验未通过（工程已切换 / 脱敏总开关关闭）或未受理。
 *         素材缺失、文件不可读、已完成、无有效帧等异步核对结果会写入 [SupplementScanUiState]，
 *         调用方可通过扫描状态流读取，或直接读目标素材的 `sensitiveScanJson`。
 */
fun interface ClipSensitiveScanRequester {
    fun requestClipSensitiveScan(projectId: Long, clipId: Long): Boolean
}

/** 并发合并键：同一工程同一素材。 */
data class SupplementScanKey(val projectId: Long, val clipId: Long)

/** 发起扫描时捕获的素材快照；切工程 / 删除 / 换源 / 裁剪变化后旧结果不得落库。 */
data class SupplementScanTarget(
    val projectId: Long,
    val clipId: Long,
    val filePath: String,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val durationMs: Long,
    val fileLength: Long,
    val fileModifiedAtMs: Long
) {
    /** 扫描抽帧使用的有效结束时间（与既有自动扫描同一口径）。 */
    val scanEndMs: Long get() = if (trimEndMs > 0L) trimEndMs else durationMs

    /** 素材记录是否仍与发起时一致（工程、文件路径、裁剪窗口、时长）。 */
    fun matchesClip(latest: ClipEntity?): Boolean =
        latest != null && latest.projectId == projectId && latest.filePath == filePath &&
            latest.trimStartMs == trimStartMs && latest.trimEndMs == trimEndMs && latest.durationMs == durationMs

    /** 源文件是否仍是发起时那一个（路径、大小、修改时间均未变；用于发现原地换源）。 */
    fun matchesFile(): Boolean {
        val f = File(filePath)
        return f.exists() && f.isFile && f.length() == fileLength && f.lastModified() == fileModifiedAtMs
    }

    companion object {
        fun of(clip: ClipEntity): SupplementScanTarget {
            val f = File(clip.filePath)
            val exists = f.exists() && f.isFile
            return SupplementScanTarget(
                projectId = clip.projectId,
                clipId = clip.id,
                filePath = clip.filePath,
                trimStartMs = clip.trimStartMs,
                trimEndMs = clip.trimEndMs,
                durationMs = clip.durationMs,
                fileLength = if (exists) f.length() else 0L,
                fileModifiedAtMs = if (exists) f.lastModified() else 0L
            )
        }
    }
}

/** 一次扫描的执行结果（纯数据，便于 JVM 单测注入；生产由端侧启发式引擎产出）。 */
data class SupplementScanOutcome(
    val detectedRegions: List<ManualRedactionRegion>,
    val info: SensitiveScanInfo
)

fun interface SupplementClipScanner {
    /** 后台执行扫描；抛异常表示引擎不可用 / 执行失败（不写扫描记录，可重试）。 */
    suspend fun scan(target: SupplementScanTarget): SupplementScanOutcome
}

/** 受保护的扫描结果落库：仅当素材归属 / 源文件 / 裁剪 / 现有脱敏框未变时才写入，返回是否写入。 */
fun interface SupplementScanWriter {
    suspend fun writeIfUnchanged(
        target: SupplementScanTarget,
        expectedRegionsJson: String,
        regionsJson: String,
        scanJson: String
    ): Boolean
}

/** 单次补充素材扫描的界面阶段。 */
sealed interface SupplementScanPhase {
    data object Running : SupplementScanPhase

    /** 已抽到有效帧并写入扫描记录（自动框受总开关控制；手动 / 模板框保留）。 */
    data class Verified(
        val info: SensitiveScanInfo,
        val autoRegions: Int,
        val manualRegions: Int,
        val categoryCounts: Map<com.cuelens.app.model.SensitiveCategory, Int> = emptyMap()
    ) : SupplementScanPhase

    /** 扫描执行成功但未抽到任何有效帧：写入 noFrame 记录，不自动重试，绝不视为通过。 */
    data class NoFrame(val info: SensitiveScanInfo, val manualRegions: Int) : SupplementScanPhase

    /** 引擎不可用 / 异常 / 扫描期间素材变化 / 写入冲突：未写入扫描记录，可重试。 */
    data class Failed(val message: String, val retryable: Boolean = true) : SupplementScanPhase

    /** 用户取消：不写扫描结果。 */
    data object Cancelled : SupplementScanPhase

    /** 前置核对未通过（工程切换 / 素材缺失 / 文件不可读 / 脱敏关闭）：不启动、不读媒体。 */
    data class Blocked(val message: String, val missing: Boolean = false) : SupplementScanPhase
}

data class SupplementScanUiState(
    val projectId: Long,
    val clipId: Long,
    val phase: SupplementScanPhase,
    val updatedAtMs: Long = 0L
) {
    val isRunning: Boolean get() = phase is SupplementScanPhase.Running
    val isRetryableFailure: Boolean get() = phase is SupplementScanPhase.Failed && phase.retryable
}

/** R11 纯规则：素材可扫描性、扫描结果摘要与门禁口径。 */
object SupplementScanRules {

    /** 文件存在、是普通文件且非空（只读元数据，不读取媒体帧）。 */
    fun fileReadable(path: String): Boolean {
        if (path.isBlank()) return false
        val f = File(path)
        return f.exists() && f.isFile && f.length() > 0L
    }

    /** 是否已满足导出脱敏门禁（与换画面 / 发布前检查共用同一口径）。 */
    fun isVerified(clip: ClipEntity?): Boolean = PictureReplacementEngine.redactionVerified(clip, sensitiveRedactionEnabled = true)

    /** 是否已有「扫描过但无有效帧」的记录（不自动循环重扫，也不视为通过）。 */
    fun hasNoFrameRecord(clip: ClipEntity?): Boolean {
        val info = SensitiveRedactionRules.decodeScanInfo(clip?.sensitiveScanJson) ?: return false
        return info.isScanned && (info.noFrame || info.sampledFrames <= 0)
    }

    sealed interface Readiness {
        data object Ready : Readiness
        data class NotReady(val kind: NotReadyKind, val message: String) : Readiness
    }

    enum class NotReadyKind { PROJECT_MISMATCH, MISSING_CLIP, MISSING_FILE, DISABLED, ALREADY_VERIFIED, NO_FRAME_RECORDED }

    /** 换画面问题行 / 核对弹窗用来决定显示「扫描该素材 / 重选 / 移除 / 人工核对」。 */
    fun readiness(
        activeProjectId: Long?,
        projectId: Long,
        clip: ClipEntity?,
        sensitiveRedactionEnabled: Boolean
    ): Readiness {
        if (activeProjectId != projectId) {
            return Readiness.NotReady(NotReadyKind.PROJECT_MISMATCH, "工程已切换，请在当前工程重新操作。")
        }
        if (clip == null || clip.projectId != projectId) {
            return Readiness.NotReady(NotReadyKind.MISSING_CLIP, "补充素材不存在或不属于当前工程，请重选或移除换画面。")
        }
        if (!fileReadable(clip.filePath)) {
            return Readiness.NotReady(NotReadyKind.MISSING_FILE, "补充素材 #${clip.id} 源文件缺失或为空，无法扫描；请恢复文件、重选或移除。")
        }
        if (!sensitiveRedactionEnabled) {
            return Readiness.NotReady(NotReadyKind.DISABLED, "敏感信息脱敏已关闭：请先开启后再扫描补充素材 #${clip.id}。")
        }
        if (isVerified(clip)) {
            return Readiness.NotReady(NotReadyKind.ALREADY_VERIFIED, "补充素材 #${clip.id} 已完成敏感信息扫描。")
        }
        if (hasNoFrameRecord(clip)) {
            return Readiness.NotReady(NotReadyKind.NO_FRAME_RECORDED, "补充素材 #${clip.id} 上次扫描未抽到有效画面帧，不能视作已通过；请重选或移除换画面。")
        }
        return Readiness.Ready
    }

    /** 协调器启动扫描前的决定（[force] = 用户在核对弹窗里显式「重新扫描」）。 */
    sealed interface Decision {
        data object Start : Decision
        data object AlreadyVerified : Decision
        data object NoFrameRecorded : Decision
        data class Blocked(val message: String, val missing: Boolean) : Decision
    }

    fun decide(
        activeProjectId: Long?,
        projectId: Long,
        clip: ClipEntity?,
        sensitiveRedactionEnabled: Boolean,
        force: Boolean = false
    ): Decision {
        if (activeProjectId != projectId) {
            return Decision.Blocked("工程已切换，请在当前工程重新操作。", missing = false)
        }
        if (clip == null || clip.projectId != projectId) {
            return Decision.Blocked("补充素材不存在或不属于当前工程，请重选或移除换画面。", missing = true)
        }
        if (!fileReadable(clip.filePath)) {
            return Decision.Blocked("补充素材 #${clip.id} 源文件缺失或为空，无法扫描；请恢复文件、重选或移除。", missing = true)
        }
        if (!sensitiveRedactionEnabled) {
            return Decision.Blocked("敏感信息脱敏已关闭：请先开启后再扫描补充素材 #${clip.id}。", missing = false)
        }
        if (isVerified(clip)) return if (force) Decision.Start else Decision.AlreadyVerified
        if (hasNoFrameRecord(clip)) return if (force) Decision.Start else Decision.NoFrameRecorded
        return Decision.Start
    }

    /** 目标素材当前扫描结果摘要（从真实持久化数据推导，不依赖瞬时界面状态）。 */
    fun scanSummary(clip: ClipEntity?, clipId: Long): String? {
        val info = SensitiveRedactionRules.decodeScanInfo(clip?.sensitiveScanJson) ?: return null
        if (!info.isScanned) return null
        val regions = ManualRedactionCodec.decode(clip?.manualRedactRegionsJson)
        val auto = regions.filter { it.isAutoSensitive }
        val manual = regions.size - auto.size
        if (info.noFrame || info.sampledFrames <= 0) {
            return "补充片 #$clipId 上次扫描未抽到有效画面帧，不能视作已通过；手动 / 模板框 $manual 个保留。"
        }
        val counts = SensitiveRedactionRules.countByCategory(auto)
        return "补充片 #$clipId 已扫描：抽帧 ${info.sampledFrames}，自动敏感框 ${auto.size} 个（${SensitiveRedactionRules.formatCounts(counts)}），" +
            "手动 / 模板框 $manual 个保留；启发式不含 OCR，请人工核对。"
    }
}
