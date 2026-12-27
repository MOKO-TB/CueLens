package com.cuelens.app.replace

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.privacy.SensitiveRedactionRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * R11 · 补充素材按素材 ID 扫描协调器（纯 Kotlin，可 JVM 单测；生产由 ViewModel 注入 Room / 引擎 / 作用域）。
 *
 * 行为约定：
 * 1) **并发合并**：同一 `(projectId, clipId)` 同时只跑一个任务；进行中再次请求直接合并返回，不重复读媒体；
 * 2) **用户开始后才读媒体**：`request` 只做同步前置校验（工程 / 总开关），素材归属与文件可读性在协程里只读元数据核对；
 *    真正的抽帧扫描只由 [SupplementClipScanner] 在后台执行；
 * 3) **取消**：`cancel` 立即置 Cancelled 并取消协程；被取消任务的结果不会落库，也不会覆盖取消状态；
 * 4) **旧回调隔离**：落库前重新读取素材并核对工程、归属、源文件路径、裁剪窗口、时长、文件大小 / 修改时间，
 *    再通过 [SupplementScanWriter] 的原子条件更新写入；切工程 / 删除 / 换源 / 裁剪变化一律丢弃旧结果；
 * 5) **只更新目标素材**：合并时以最新已有脱敏框为准（保留手动 / 模板框、替换旧自动框），写入仅两列；
 * 6) **不视作通过**：无有效帧写入 noFrame 记录（不自动重扫循环）但门禁仍不通过；引擎异常 / 写入冲突不写扫描记录，可重试；
 * 7) **不自动导出**：本协调器不调用任何导出入口。
 */
class SupplementScanCoordinator(
    private val scope: CoroutineScope,
    private val activeProjectId: () -> Long?,
    private val sensitiveRedactionEnabled: () -> Boolean,
    private val loadClip: suspend (Long) -> ClipEntity?,
    private val scanner: SupplementClipScanner,
    private val writer: SupplementScanWriter,
    private val onState: (clipId: Long, state: SupplementScanUiState?) -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private class RunToken(val projectId: Long, val clipId: Long) {
        @Volatile
        var cancelled: Boolean = false
    }

    private val lock = Any()
    private val jobs = LinkedHashMap<SupplementScanKey, Job>()
    private val tokens = HashMap<Long, RunToken>()
    private val states = LinkedHashMap<Long, SupplementScanUiState>()

    /** 当前内存中的扫描阶段（按素材 ID）；进程重启后以素材持久化的扫描记录为准。 */
    fun stateOf(clipId: Long): SupplementScanUiState? = synchronized(lock) { states[clipId] }

    /** 正在进行（含排队）的扫描任务数（测试 / 诊断用）。 */
    fun activeJobCount(): Int = synchronized(lock) { jobs.size }

    /**
     * 请求扫描某工程某素材。
     * @return true = 已受理（新发起或合并到进行中的同一请求）；false = 同步前置校验未通过。
     */
    fun request(projectId: Long, clipId: Long, force: Boolean = false): Boolean {
        val key = SupplementScanKey(projectId, clipId)
        var jobToStart: Job? = null
        var stateToPublish: SupplementScanUiState? = null
        synchronized(lock) {
            val existing = jobs[key]
            if (existing != null && !existing.isCompleted) return true
            val prev = states[clipId]
            val prevToken = tokens[clipId]
            if (prev != null && prev.projectId == projectId && prev.phase is SupplementScanPhase.Running &&
                prevToken != null && prevToken.projectId == projectId
            ) return true
            when {
                activeProjectId() != projectId -> {
                    stateToPublish = SupplementScanUiState(
                        projectId, clipId,
                        SupplementScanPhase.Blocked("工程已切换，请在当前工程重新操作。", missing = false),
                        clock()
                    )
                }
                !sensitiveRedactionEnabled() -> {
                    stateToPublish = SupplementScanUiState(
                        projectId, clipId,
                        SupplementScanPhase.Blocked("敏感信息脱敏已关闭：请先开启后再扫描补充素材 #$clipId。", missing = false),
                        clock()
                    )
                }
                else -> {
                    val token = RunToken(projectId, clipId)
                    val job = scope.launch(start = CoroutineStart.LAZY) { runScan(projectId, clipId, force, token) }
                    jobs[key] = job
                    tokens[clipId] = token
                    job.invokeOnCompletion {
                        synchronized(lock) { if (jobs[key] === job) jobs.remove(key) }
                    }
                    jobToStart = job
                    stateToPublish = SupplementScanUiState(projectId, clipId, SupplementScanPhase.Running, clock())
                }
            }
        }
        stateToPublish?.let { publish(it) }
        jobToStart?.start()
        return jobToStart != null
    }

    /** 取消某工程某素材进行中的扫描（不写结果）；无进行中任务时为空操作。 */
    fun cancel(projectId: Long, clipId: Long) {
        val key = SupplementScanKey(projectId, clipId)
        var job: Job? = null
        var stateToPublish: SupplementScanUiState? = null
        synchronized(lock) {
            val current = states[clipId]
            val token = tokens[clipId]
            val running = jobs[key]
            if (running == null && current?.phase !is SupplementScanPhase.Running) return
            // 只取消属于该工程的任务；跨工程调用不得影响其它工程的素材。
            if ((token != null && token.projectId != projectId) || (current != null && current.projectId != projectId)) return
            job = jobs.remove(key)
            tokens.remove(clipId)?.cancelled = true
            val cancelled = SupplementScanUiState(projectId, clipId, SupplementScanPhase.Cancelled, clock())
            states[clipId] = cancelled
            stateToPublish = cancelled
        }
        job?.cancel()
        stateToPublish?.let { publish(it) }
    }

    /** 当前工程切换：取消其它工程的进行中任务并清掉它们的瞬时状态（旧回调不会再写库）。 */
    fun onProjectChanged(projectId: Long?) {
        val toCancel = mutableListOf<Job>()
        val removed = mutableListOf<Long>()
        synchronized(lock) {
            val jobIt = jobs.entries.iterator()
            while (jobIt.hasNext()) {
                val e = jobIt.next()
                if (e.key.projectId != projectId) {
                    toCancel += e.value
                    jobIt.remove()
                }
            }
            val tokenIt = tokens.entries.iterator()
            while (tokenIt.hasNext()) {
                val e = tokenIt.next()
                if (e.value.projectId != projectId) {
                    e.value.cancelled = true
                    tokenIt.remove()
                }
            }
            val stateIt = states.entries.iterator()
            while (stateIt.hasNext()) {
                val e = stateIt.next()
                if (e.value.projectId != projectId) {
                    removed += e.key
                    stateIt.remove()
                }
            }
        }
        toCancel.forEach { it.cancel() }
        removed.forEach { onState(it, null) }
    }

    private fun publish(state: SupplementScanUiState) {
        synchronized(lock) { states[state.clipId] = state }
        onState(state.clipId, state)
    }

    /** 仅当 [token] 仍是该素材当前任务时才发布终态；已被取消 / 替换 / 清掉的旧任务结果直接丢弃。 */
    private fun finish(token: RunToken, state: SupplementScanUiState?) {
        val accepted: Boolean
        synchronized(lock) {
            if (tokens[token.clipId] !== token) return
            tokens.remove(token.clipId)
            if (state == null) states.remove(token.clipId) else states[token.clipId] = state
            accepted = true
        }
        if (accepted) onState(token.clipId, state)
    }

    private fun RunToken.throwIfCancelled() {
        if (cancelled) throw CancellationException("supplement_scan_cancelled")
    }

    private suspend fun runScan(projectId: Long, clipId: Long, force: Boolean, token: RunToken) {
        try {
            // 1) 只读元数据核对：工程、素材归属、文件可读性（不读媒体帧）
            val clip = loadClip(clipId)
            token.throwIfCancelled()
            coroutineContext.ensureActive()
            when (val decision = SupplementScanRules.decide(
                activeProjectId = activeProjectId(),
                projectId = projectId,
                clip = clip,
                sensitiveRedactionEnabled = sensitiveRedactionEnabled(),
                force = force
            )) {
                SupplementScanRules.Decision.Start -> Unit
                SupplementScanRules.Decision.AlreadyVerified -> {
                    val c = clip ?: return
                    finish(token, verifiedState(c, projectId))
                    return
                }
                SupplementScanRules.Decision.NoFrameRecorded -> {
                    val c = clip ?: return
                    finish(token, noFrameState(c, projectId))
                    return
                }
                is SupplementScanRules.Decision.Blocked -> {
                    finish(
                        token,
                        SupplementScanUiState(
                            projectId, clipId,
                            SupplementScanPhase.Blocked(decision.message, missing = decision.missing),
                            clock()
                        )
                    )
                    return
                }
            }
            val current = clip ?: return
            val target = SupplementScanTarget.of(current)

            // 2) 后台扫描（用户发起后才读媒体）；异常 = 引擎不可用 / 执行失败，不写扫描记录
            val outcome = scanner.scan(target)
            token.throwIfCancelled()
            coroutineContext.ensureActive()
            val noFrame = outcome.info.noFrame || outcome.info.sampledFrames <= 0
            val detected = if (noFrame) emptyList() else outcome.detectedRegions

            // 3) 以最新素材为准合并，并通过原子条件写入落库；写入冲突（扫描期间手动框变化）重试一次
            var lastConflict: String? = null
            for (attempt in 0 until 2) {
                token.throwIfCancelled()
                coroutineContext.ensureActive()
                if (activeProjectId() != projectId) {
                    finish(token, null)
                    return
                }
                val latest = loadClip(clipId)
                if (latest == null || !target.matchesClip(latest)) {
                    val message = when {
                        latest == null -> "补充素材 #$clipId 已被删除，扫描结果未写入。"
                        latest.filePath != target.filePath -> "补充素材 #$clipId 在扫描期间已换源，旧扫描结果未写入；请重新扫描新素材。"
                        else -> "补充素材 #$clipId 在扫描期间裁剪范围已变化，旧扫描结果未写入；请重新扫描。"
                    }
                    finish(
                        token,
                        SupplementScanUiState(
                            projectId, clipId,
                            SupplementScanPhase.Failed(message, retryable = latest != null),
                            clock()
                        )
                    )
                    return
                }
                if (!target.matchesFile()) {
                    finish(
                        token,
                        SupplementScanUiState(
                            projectId, clipId,
                            SupplementScanPhase.Failed(
                                "补充素材 #$clipId 的源文件在扫描期间发生变化，旧扫描结果未写入；请重新扫描。",
                                retryable = true
                            ),
                            clock()
                        )
                    )
                    return
                }
                val existing = ManualRedactionCodec.decode(latest.manualRedactRegionsJson)
                val merged = SensitiveRedactionRules.mergeAutoScan(existing, detected)
                val autoRegions = SensitiveRedactionRules.autoSensitiveRegions(merged)
                val manualCount = merged.size - autoRegions.size
                val info = outcome.info.copy(autoRegions = autoRegions.size)
                val mergedJson = ManualRedactionCodec.encode(merged)
                val scanJson = SensitiveRedactionRules.encodeScanInfo(info)
                token.throwIfCancelled()
                coroutineContext.ensureActive()
                val written = writer.writeIfUnchanged(
                    target = target,
                    expectedRegionsJson = latest.manualRedactRegionsJson,
                    regionsJson = mergedJson,
                    scanJson = scanJson
                )
                if (written) {
                    val phase = if (noFrame) {
                        SupplementScanPhase.NoFrame(info, manualCount)
                    } else {
                        SupplementScanPhase.Verified(
                            info = info,
                            autoRegions = autoRegions.size,
                            manualRegions = manualCount,
                            categoryCounts = SensitiveRedactionRules.countByCategory(autoRegions)
                        )
                    }
                    finish(token, SupplementScanUiState(projectId, clipId, phase, clock()))
                    return
                }
                lastConflict = "素材在扫描期间被修改（裁剪 / 换源 / 手动脱敏框已变化）"
            }
            finish(
                token,
                SupplementScanUiState(
                    projectId, clipId,
                    SupplementScanPhase.Failed(
                        "${lastConflict ?: "写入冲突"}，扫描结果未写入；请重试。",
                        retryable = true
                    ),
                    clock()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (token.cancelled) return
            val reason = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "未知错误"
            finish(
                token,
                SupplementScanUiState(
                    projectId, clipId,
                    SupplementScanPhase.Failed(
                        "扫描引擎不可用或执行失败：$reason；未写入扫描结果，可重试。",
                        retryable = true
                    ),
                    clock()
                )
            )
        } finally {
            synchronized(lock) { if (tokens[clipId] === token) tokens.remove(clipId) }
        }
    }

    private fun verifiedState(clip: ClipEntity, projectId: Long): SupplementScanUiState {
        val info = SensitiveRedactionRules.decodeScanInfo(clip.sensitiveScanJson)
        val regions = ManualRedactionCodec.decode(clip.manualRedactRegionsJson)
        val auto = regions.filter { it.isAutoSensitive }
        return SupplementScanUiState(
            projectId = projectId,
            clipId = clip.id,
            phase = SupplementScanPhase.Verified(
                info = info ?: com.cuelens.app.privacy.SensitiveScanInfo(),
                autoRegions = auto.size,
                manualRegions = regions.size - auto.size,
                categoryCounts = SensitiveRedactionRules.countByCategory(auto)
            ),
            updatedAtMs = clock()
        )
    }

    private fun noFrameState(clip: ClipEntity, projectId: Long): SupplementScanUiState {
        val info = SensitiveRedactionRules.decodeScanInfo(clip.sensitiveScanJson)
        val regions = ManualRedactionCodec.decode(clip.manualRedactRegionsJson)
        val manual = regions.count { !it.isAutoSensitive }
        return SupplementScanUiState(
            projectId = projectId,
            clipId = clip.id,
            phase = SupplementScanPhase.NoFrame(
                info = info ?: com.cuelens.app.privacy.SensitiveScanInfo(),
                manualRegions = manual
            ),
            updatedAtMs = clock()
        )
    }
}
