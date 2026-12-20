package com.cuelens.app.multicam

import com.cuelens.app.data.ProjectEntity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToLong

/** 一次「一键对齐」中单个机位的自动估算输入（[estimate] 为 null 表示音频解码失败 / 无音轨）。 */
data class MulticamAutoInput(
    val clipId: Long,
    val contributorTag: String,
    val clipDurationMs: Long,
    val estimate: MulticamAlignEstimate?,
    val decodeFailureReason: String = ""
)

/**
 * 多机位对齐状态的 JSON 编解码与纯函数状态操作（JVM 可测）。
 *
 * 持久化位置：`ProjectEntity.multicamAlignJson`。
 * 格式：`{"v":1,"anchorClipId":1,"alignedAt":0,"engineLabel":"…","cameras":[…],"pins":[…]}`。
 * 设计要点：
 * - `offsetMs` 为当前采用偏移（可能是用户手动微调值），`autoOffsetMs` 恒为最近一次「一键对齐」的自动估算值；
 * - 重新「一键对齐」时刷新全部自动估算字段，但保留用户手动微调后的采用值（尊重手动选择），可随时「恢复自动」；
 * - 机位标签不落盘，按对齐列表顺序与 `contributorTag` 动态生成（同名多机位自动追加 ·A / ·B）。
 */
object MulticamCodec {

    const val FORMAT_VERSION = 1
    /** 手动偏移允许范围：±1 小时（防止误输入产生荒谬时间线）。 */
    const val MAX_ABS_OFFSET_MS = 3_600_000L

    // ------------------------------------------------------------------
    // JSON 编解码
    // ------------------------------------------------------------------

    fun encode(state: MulticamProjectState): String {
        val camerasArr = JSONArray()
        state.cameras.forEach { c ->
            camerasArr.put(
                JSONObject()
                    .put("clipId", c.clipId)
                    .put("contributorTag", c.contributorTag)
                    .put("offsetMs", c.offsetMs)
                    .put("confidence", round3(c.confidence))
                    .put("status", c.status.name)
                    .put("source", c.source.name)
                    .put("autoOffsetMs", c.autoOffsetMs)
                    .put("autoConfidence", round3(c.autoConfidence))
                    .put("audioAvailable", c.audioAvailable)
                    .put("clipDurationMs", c.clipDurationMs)
                    .put("overlapMs", c.overlapMs)
                    .put("peakScore", round3(c.peakScore))
                    .put("peakMargin", round3(c.peakMargin))
                    .put("peakToSidelobe", round2(c.peakToSidelobe))
                    .put("clapMatched", c.clapMatched)
                    .put("clapTotal", c.clapTotal)
                    .put("waveformRefined", c.waveformRefined)
                    .put("evidence", c.evidence)
                    .put("failureReason", c.failureReason)
                    .put("preference", c.preference.name)
            )
        }
        val pinsArr = JSONArray()
        state.pins.forEach { p ->
            pinsArr.put(
                JSONObject()
                    .put("startMs", p.startMs)
                    .put("endMs", p.endMs)
                    .put("clipId", p.clipId)
            )
        }
        return JSONObject()
            .put("v", FORMAT_VERSION)
            .put("anchorClipId", state.anchorClipId)
            .put("alignedAt", state.alignedAtMs)
            .put("engineLabel", state.engineLabel)
            .put("cameras", camerasArr)
            .put("pins", pinsArr)
            .toString()
    }

    /** 容错解码：整体非法 → 空状态；单条非法（clipId ≤ 0 / 重复 / 缺字段）→ 跳过该条。 */
    fun decode(raw: String?): MulticamProjectState {
        if (raw.isNullOrBlank()) return MulticamProjectState()
        return try {
            val root = JSONObject(raw)
            val anchorClipId = root.optLong("anchorClipId", 0L)
            val camerasArr = root.optJSONArray("cameras") ?: JSONArray()
            val seen = HashSet<Long>()
            val cameras = ArrayList<MulticamCamera>(camerasArr.length())
            for (i in 0 until camerasArr.length()) {
                val o = camerasArr.optJSONObject(i) ?: continue
                val clipId = o.optLong("clipId", -1L)
                if (clipId <= 0L || !seen.add(clipId)) continue
                val isAnchor = clipId == anchorClipId && anchorClipId > 0L
                val audioAvailable = o.optBoolean("audioAvailable", false)
                val autoOffset = o.optLong("autoOffsetMs", 0L)
                val autoConfidence = o.optDouble("autoConfidence", 0.0).toFloat().coerceIn(0f, 1f)
                val rawStatus = MulticamAlignmentStatus.fromNameSafe(o.optString("status", ""))
                val rawSource = MulticamAlignmentSource.fromNameSafe(o.optString("source", "AUTO"))
                cameras.add(
                    MulticamCamera(
                        clipId = clipId,
                        contributorTag = o.optString("contributorTag", MulticamEngineInfo.MAIN_CAMERA_TAG)
                            .trim().ifBlank { MulticamEngineInfo.MAIN_CAMERA_TAG },
                        offsetMs = if (isAnchor) 0L else o.optLong("offsetMs", autoOffset),
                        confidence = if (isAnchor) 1f else o.optDouble("confidence", 0.0).toFloat().coerceIn(0f, 1f),
                        status = if (isAnchor) MulticamAlignmentStatus.ALIGNED else rawStatus,
                        source = if (isAnchor) MulticamAlignmentSource.AUTO else rawSource,
                        autoOffsetMs = if (isAnchor) 0L else autoOffset,
                        autoConfidence = if (isAnchor) 1f else autoConfidence,
                        audioAvailable = audioAvailable,
                        clipDurationMs = o.optLong("clipDurationMs", 0L).coerceAtLeast(0L),
                        overlapMs = o.optLong("overlapMs", 0L).coerceAtLeast(0L),
                        peakScore = o.optDouble("peakScore", 0.0).toFloat().coerceIn(-1f, 1f),
                        peakMargin = o.optDouble("peakMargin", 0.0).toFloat().coerceIn(0f, 2f),
                        peakToSidelobe = o.optDouble("peakToSidelobe", 0.0).toFloat().coerceIn(0f, 99f),
                        clapMatched = o.optInt("clapMatched", 0).coerceAtLeast(0),
                        clapTotal = o.optInt("clapTotal", 0).coerceAtLeast(0),
                        waveformRefined = o.optBoolean("waveformRefined", false),
                        evidence = o.optString("evidence", ""),
                        failureReason = o.optString("failureReason", ""),
                        preference = MulticamCameraPreference.fromNameSafe(o.optString("preference", "AUTO"))
                    )
                )
            }
            val validIds = cameras.map { it.clipId }.toSet()
            // 基准机位必须存在于机位列表中，否则整体视为损坏状态（避免相对偏移失去参照）。
            if (cameras.isNotEmpty() && anchorClipId !in validIds) return MulticamProjectState()
            val pinsArr = root.optJSONArray("pins") ?: JSONArray()
            val pins = ArrayList<MulticamSegmentPin>()
            for (i in 0 until pinsArr.length()) {
                val o = pinsArr.optJSONObject(i) ?: continue
                val clipId = o.optLong("clipId", -1L)
                val s = o.optLong("startMs", 0L)
                val e = o.optLong("endMs", 0L)
                if (clipId !in validIds || e <= s) continue
                val pin = MulticamSegmentPin(s, e, clipId)
                if (pins.none { it.startMs == pin.startMs && it.endMs == pin.endMs && it.clipId == pin.clipId }) pins.add(pin)
            }
            MulticamProjectState(
                anchorClipId = anchorClipId,
                alignedAtMs = root.optLong("alignedAt", 0L).coerceAtLeast(0L),
                engineLabel = root.optString("engineLabel", ""),
                cameras = cameras,
                pins = pins.sortedBy { it.startMs }
            )
        } catch (_: Exception) {
            MulticamProjectState()
        }
    }

    fun decodeFromProject(project: ProjectEntity?): MulticamProjectState = decode(project?.multicamAlignJson)

    // ------------------------------------------------------------------
    // 一键对齐结果合并
    // ------------------------------------------------------------------

    /**
     * 用最新自动估算重建对齐状态：
     * - 基准机位固定 offset=0、置信度 1.0；
     * - 其它机位用估算结果刷新 autoOffsetMs / autoConfidence / status / evidence 等；
     * - 若该机位此前是用户手动微调（source=MANUAL），保留其采用偏移（offsetMs）与来源，只刷新自动估算字段供对照；
     * - 机位偏好（自动 / 优先 / 不参与）保留；锚点未变时保留仍有效的机位手动指定区间（pins）。
     */
    fun mergeAutoAlignment(
        existing: MulticamProjectState,
        anchorClipId: Long,
        alignedAtMs: Long,
        inputs: List<MulticamAutoInput>,
        engineLabel: String = MulticamEngineInfo.ENGINE_LABEL
    ): MulticamProjectState {
        val oldById = existing.cameras.associateBy { it.clipId }
        val cameras = ArrayList<MulticamCamera>(inputs.size)
        for (input in inputs) {
            val old = oldById[input.clipId]
            val pref = old?.preference ?: MulticamCameraPreference.AUTO
            if (input.clipId == anchorClipId) {
                val audioOk = input.estimate?.audioAvailable == true
                val evidence = if (audioOk) {
                    "基准机位：其他机位偏移均相对该机位起点（offset = 本机位 t=0 对应基准时间轴时刻）；无需与其他机位做互相关"
                } else {
                    "基准机位（无可用音轨）：其他机位偏移均相对该机位起点，可手动输入偏移；建议改选含音轨的机位为基准"
                }
                cameras.add(
                    MulticamCamera(
                        clipId = input.clipId,
                        contributorTag = input.contributorTag.trim().ifBlank { MulticamEngineInfo.MAIN_CAMERA_TAG },
                        offsetMs = 0L,
                        confidence = 1f,
                        status = MulticamAlignmentStatus.ALIGNED,
                        source = MulticamAlignmentSource.AUTO,
                        autoOffsetMs = 0L,
                        autoConfidence = 1f,
                        audioAvailable = audioOk,
                        clipDurationMs = input.clipDurationMs,
                        overlapMs = 0L,
                        peakScore = 1f,
                        peakMargin = 0f,
                        peakToSidelobe = 0f,
                        clapMatched = 0,
                        clapTotal = 0,
                        waveformRefined = false,
                        evidence = evidence,
                        failureReason = if (audioOk) "" else input.decodeFailureReason.ifBlank { "基准机位无可用音轨" },
                        preference = pref
                    )
                )
                continue
            }
            val tag = input.contributorTag.trim().ifBlank { MulticamEngineInfo.PEER_CAMERA_TAG }
            val est = input.estimate
            if (est == null) {
                val reason = input.decodeFailureReason.ifBlank { MulticamEngineInfo.NO_AUDIO_NOTE }
                val manual = old != null && old.source == MulticamAlignmentSource.MANUAL
                cameras.add(
                    MulticamCamera(
                        clipId = input.clipId,
                        contributorTag = tag,
                        offsetMs = if (manual) old!!.offsetMs else 0L,
                        confidence = 0f,
                        status = MulticamAlignmentStatus.NO_AUDIO,
                        source = if (manual) MulticamAlignmentSource.MANUAL else MulticamAlignmentSource.AUTO,
                        autoOffsetMs = 0L,
                        autoConfidence = 0f,
                        audioAvailable = false,
                        clipDurationMs = input.clipDurationMs,
                        failureReason = reason,
                        evidence = if (manual) {
                            "$reason；当前采用用户手动微调值 ${formatOffsetSeconds(old!!.offsetMs)}（无自动估算）"
                        } else {
                            reason
                        },
                        preference = pref
                    )
                )
                continue
            }
            // 只有锚点未变时，原有手动微调值才与新自动估算处于同一时间轴，才保留手动采用值；
            // 旧基准机位转普通机位时其原先固定 offset=0 并非手动微调，不沿用。
            val keepManual = old != null &&
                old.source == MulticamAlignmentSource.MANUAL &&
                old.clipId != existing.anchorClipId &&
                existing.anchorClipId == anchorClipId
            val evidence = if (keepManual) {
                "${est.evidence}；当前采用用户手动微调值 ${formatOffsetSeconds(old!!.offsetMs)}（自动估算 ${formatOffsetSeconds(est.offsetMs)}，未覆盖手动值）"
            } else {
                est.evidence
            }
            cameras.add(
                MulticamCamera(
                    clipId = input.clipId,
                    contributorTag = tag,
                    offsetMs = if (keepManual) old!!.offsetMs else est.offsetMs,
                    confidence = est.confidence,
                    status = est.status,
                    source = if (keepManual) MulticamAlignmentSource.MANUAL else MulticamAlignmentSource.AUTO,
                    autoOffsetMs = est.offsetMs,
                    autoConfidence = est.confidence,
                    audioAvailable = est.audioAvailable,
                    clipDurationMs = input.clipDurationMs,
                    overlapMs = est.overlapMs,
                    peakScore = est.peakScore,
                    peakMargin = est.peakMargin,
                    peakToSidelobe = est.peakToSidelobe,
                    clapMatched = est.clapMatched,
                    clapTotal = est.clapTotal,
                    waveformRefined = est.waveformRefined,
                    evidence = evidence,
                    failureReason = if (est.status == MulticamAlignmentStatus.NO_AUDIO || est.status == MulticamAlignmentStatus.FAILED) {
                        est.reason
                    } else {
                        ""
                    },
                    preference = pref
                )
            )
        }
        val validIds = cameras.map { it.clipId }.toSet()
        val keepPins = existing.anchorClipId == anchorClipId
        val pins = if (keepPins) {
            existing.pins.filter { it.clipId in validIds && it.endMs > it.startMs }
        } else {
            emptyList()
        }
        return MulticamProjectState(
            anchorClipId = anchorClipId,
            alignedAtMs = alignedAtMs,
            engineLabel = engineLabel,
            cameras = cameras,
            pins = pins
        )
    }

    // ------------------------------------------------------------------
    // 手动微调 / 恢复自动
    // ------------------------------------------------------------------

    /** 手动微调偏移（增量）；基准机位不参与微调（固定 0）。超界自动夹取到 ±1 小时。 */
    fun adjustOffset(state: MulticamProjectState, clipId: Long, deltaMs: Long): MulticamProjectState {
        val cam = state.camera(clipId) ?: return state
        if (clipId == state.anchorClipId) return state
        return setOffset(state, clipId, cam.offsetMs + deltaMs)
    }

    /** 手动设置偏移（绝对值）；自动进入「手动微调」来源，保留自动估算值供对照。 */
    fun setOffset(state: MulticamProjectState, clipId: Long, offsetMs: Long): MulticamProjectState {
        val cam = state.camera(clipId) ?: return state
        if (clipId == state.anchorClipId) return state
        val clamped = offsetMs.coerceIn(-MAX_ABS_OFFSET_MS, MAX_ABS_OFFSET_MS)
        val updated = cam.copy(offsetMs = clamped, source = MulticamAlignmentSource.MANUAL)
        if (updated == cam) return state
        return state.copy(cameras = state.cameras.map { if (it.clipId == clipId) updated else it })
    }

    /** 恢复自动估算值（回到最近一次「一键对齐」的偏移与置信度）。 */
    fun resetOffset(state: MulticamProjectState, clipId: Long): MulticamProjectState {
        val cam = state.camera(clipId) ?: return state
        if (clipId == state.anchorClipId) return state
        val restored = cam.copy(
            offsetMs = cam.autoOffsetMs,
            confidence = cam.autoConfidence,
            source = MulticamAlignmentSource.AUTO
        )
        if (restored == cam) return state
        return state.copy(cameras = state.cameras.map { if (it.clipId == clipId) restored else it })
    }

    // ------------------------------------------------------------------
    // 更换基准机位
    // ------------------------------------------------------------------

    /**
     * 切换基准机位：以新基准机位当前采用偏移为原点整体平移所有机位偏移、自动估算值与手动指定区间；
     * 新基准机位固定 offset=0、置信度 1.0；原基准机位转为普通机位（偏移 = -shift）。
     */
    fun reanchor(state: MulticamProjectState, newAnchorClipId: Long): MulticamProjectState {
        if (!state.isAligned || newAnchorClipId == state.anchorClipId) return state
        val newAnchor = state.camera(newAnchorClipId) ?: return state
        val shift = newAnchor.offsetMs
        val oldAnchorId = state.anchorClipId
        val cameras = state.cameras.map { c ->
            when {
                c.clipId == newAnchorClipId -> c.copy(
                    offsetMs = 0L,
                    autoOffsetMs = 0L,
                    confidence = 1f,
                    autoConfidence = 1f,
                    status = MulticamAlignmentStatus.ALIGNED,
                    source = MulticamAlignmentSource.AUTO,
                    evidence = if (c.audioAvailable) {
                        "基准机位：其他机位偏移均相对该机位起点（offset = 本机位 t=0 对应基准时间轴时刻）；无需与其他机位做互相关"
                    } else {
                        "基准机位（无可用音轨）：其他机位偏移均相对该机位起点，可手动输入偏移；建议改选含音轨的机位为基准"
                    }
                )
                c.clipId == oldAnchorId && oldAnchorId != 0L -> c.copy(
                    offsetMs = c.offsetMs - shift,
                    autoOffsetMs = c.autoOffsetMs - shift,
                    confidence = 1f,
                    autoConfidence = 1f,
                    status = MulticamAlignmentStatus.ALIGNED,
                    source = MulticamAlignmentSource.AUTO,
                    evidence = "原基准机位转为普通机位：偏移 ${formatOffsetSeconds(-shift)}（相对新基准「${newAnchor.contributorTag}」）"
                )
                else -> c.copy(
                    offsetMs = c.offsetMs - shift,
                    autoOffsetMs = c.autoOffsetMs - shift,
                    evidence = if (shift != 0L) {
                        "基准切换后偏移整体平移 ${formatOffsetSeconds(-shift)}；${c.evidence}"
                    } else {
                        c.evidence
                    }
                )
            }
        }
        val pins = state.pins.map { it.copy(startMs = it.startMs - shift, endMs = it.endMs - shift) }
        return state.copy(anchorClipId = newAnchorClipId, cameras = cameras, pins = pins)
    }

    // ------------------------------------------------------------------
    // 机位偏好 / 手动指定区间
    // ------------------------------------------------------------------

    fun setPreference(state: MulticamProjectState, clipId: Long, preference: MulticamCameraPreference): MulticamProjectState {
        val cam = state.camera(clipId) ?: return state
        if (cam.preference == preference) return state
        return state.copy(cameras = state.cameras.map { if (it.clipId == clipId) it.copy(preference = preference) else it })
    }

    /**
     * 手动指定某时段使用某机位（尊重用户手动选择）：新增区间优先于旧区间，重叠的旧区间会被裁剪或移除。
     * 无效区间（起止倒置 / 机位不存在）会被忽略。
     */
    fun setPin(state: MulticamProjectState, startMs: Long, endMs: Long, clipId: Long): MulticamProjectState {
        if (state.camera(clipId) == null || endMs <= startMs) return state
        val pin = MulticamSegmentPin(startMs, endMs, clipId)
        val next = ArrayList<MulticamSegmentPin>()
        for (existing in state.pins) {
            if (existing.endMs <= pin.startMs || existing.startMs >= pin.endMs) {
                next.add(existing)
                if (existing.clipId == pin.clipId && existing.startMs == pin.startMs && existing.endMs == pin.endMs) return state
            } else {
                if (existing.startMs < pin.startMs) next.add(existing.copy(endMs = pin.startMs))
                if (existing.endMs > pin.endMs) next.add(existing.copy(startMs = pin.endMs))
            }
        }
        next.add(pin)
        return state.copy(pins = dedupePins(next))
    }

    /** 清除与 [startMs, endMs) 重叠的手动指定区间（重叠部分归还自动建议；区间外的部分保留）。 */
    fun clearPinRange(state: MulticamProjectState, startMs: Long, endMs: Long): MulticamProjectState {
        if (state.pins.isEmpty() || endMs <= startMs) return state
        val next = ArrayList<MulticamSegmentPin>()
        for (existing in state.pins) {
            if (existing.endMs <= startMs || existing.startMs >= endMs) {
                next.add(existing)
            } else {
                if (existing.startMs < startMs) next.add(existing.copy(endMs = startMs))
                if (existing.endMs > endMs) next.add(existing.copy(startMs = endMs))
            }
        }
        return state.copy(pins = dedupePins(next))
    }

    fun clearAllPins(state: MulticamProjectState): MulticamProjectState =
        if (state.pins.isEmpty()) state else state.copy(pins = emptyList())

    /** 是否存在与 [startMs, endMs) 有交集的手动指定区间。 */
    fun hasPinInRange(state: MulticamProjectState, startMs: Long, endMs: Long): Boolean =
        state.pins.any { it.startMs < endMs && it.endMs > startMs }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    private fun dedupePins(pins: List<MulticamSegmentPin>): List<MulticamSegmentPin> =
        pins.filter { it.endMs > it.startMs }
            .distinctBy { Triple(it.startMs, it.endMs, it.clipId) }
            .sortedWith(compareBy<MulticamSegmentPin> { it.startMs }.thenBy { it.endMs }.thenBy { it.clipId })

    private fun round3(v: Float): Double = ((v * 1000f).roundToLong() / 1000.0)
    private fun round2(v: Float): Double = ((v * 100f).roundToLong() / 100.0)

    /** 一行可读摘要（如「基准：主机位；同行伙伴机位 +2.350s（置信度 0.82（高））」）。 */
    fun summaryText(state: MulticamProjectState): String = state.summaryLine()

    /** 调试 / 日志用摘要（不参与界面展示逻辑）。 */
    fun debugLine(state: MulticamProjectState): String = String.format(
        Locale.US,
        "anchor=%d cameras=%d pins=%d alignedAt=%d",
        state.anchorClipId,
        state.cameras.size,
        state.pins.size,
        state.alignedAtMs
    )
}
