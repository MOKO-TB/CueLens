package com.cuelens.app.storage

import android.content.Context
import com.cuelens.app.data.ClipEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 30 天安全回收站管理器（零 Room 迁移，元数据存于 SharedPreferences("cuelens_recycle_bin")，
 * 独占媒体文件移入 files/recycle_bin/ 暂存；恢复时原样重建 ClipEntity 与媒体路径）。
 */
object RecycleBinManager {
    const val PREF_NAME = "cuelens_recycle_bin"
    private const val KEY_ITEMS = "items_json"
    const val DIR_NAME = "recycle_bin"
    const val RETENTION_MS = 30L * 24 * 60 * 60 * 1000L

    fun trashDir(context: Context): File = File(context.applicationContext.filesDir, DIR_NAME)

    fun loadItems(context: Context, nowMs: Long = System.currentTimeMillis()): List<RecycledClipItem> {
        val raw = context.applicationContext
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, "[]") ?: "[]"
        val parsed = decodeItems(raw)
        val (keep, expired) = StorageHealthEngine.partitionExpired(parsed, nowMs)
        if (expired.isNotEmpty()) {
            expired.forEach { deleteRecycledMedia(it) }
            saveItems(context, keep)
        }
        return keep.sortedByDescending { it.deletedAtMs }
    }

    fun moveClipToTrash(
        context: Context,
        clip: ClipEntity,
        projectTitle: String,
        sharedByOtherClip: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): RecycledClipItem {
        val app = context.applicationContext
        val dir = trashDir(app).apply { mkdirs() }
        val itemId = UUID.randomUUID().toString().take(12)

        // 只有当没有其他片段引用同一媒体路径时，才把文件移入回收站目录
        var recycledPath = ""
        if (!sharedByOtherClip && clip.filePath.isNotBlank()) {
            val src = File(clip.filePath)
            val privateRoot = runCatching { app.filesDir.canonicalPath }.getOrDefault(app.filesDir.absolutePath)
            val srcCanon = runCatching { src.canonicalPath }.getOrDefault(src.absolutePath)
            if (src.exists() && src.isFile && srcCanon.startsWith(privateRoot)) {
                val dst = File(dir, "${itemId}_${src.name}")
                val moved = runCatching {
                    if (src.renameTo(dst)) true
                    else {
                        src.copyTo(dst, overwrite = true)
                        src.delete()
                        true
                    }
                }.getOrDefault(false)
                if (moved && dst.exists()) {
                    recycledPath = dst.absolutePath
                }
            }
        }

        val label = clip.voiceNote
            .replace(Regex("\\[[^\\]]+\\]"), "")
            .trim()
            .take(20)
            .ifBlank { "镜头 #${clip.timelineOrder + 1}" }

        val item = RecycledClipItem(
            id = itemId,
            originalProjectId = clip.projectId,
            projectTitle = projectTitle.ifBlank { "未命名项目" },
            displayLabel = label,
            originalFilePath = clip.filePath,
            recycledFilePath = recycledPath,
            durationMs = clip.durationMs,
            deletedAtMs = nowMs,
            expiresAtMs = nowMs + RETENTION_MS,
            serializedClipJson = encodeClip(clip)
        )

        val current = loadItems(app, nowMs).toMutableList()
        current.add(0, item)
        saveItems(app, current)
        return item
    }

    /** 恢复媒体文件并反序列化 ClipEntity（调用方负责写入 Room 并处理目标项目 ID）。 */
    fun restoreClipEntity(
        context: Context,
        item: RecycledClipItem,
        targetProjectId: Long
    ): ClipEntity? {
        val base = decodeClip(item.serializedClipJson) ?: return null
        var restoredPath = item.originalFilePath
        if (item.recycledFilePath.isNotBlank()) {
            val src = File(item.recycledFilePath)
            if (src.exists() && src.isFile) {
                val dst = File(item.originalFilePath)
                dst.parentFile?.mkdirs()
                val ok = runCatching {
                    if (src.renameTo(dst)) true
                    else {
                        src.copyTo(dst, overwrite = true)
                        src.delete()
                        true
                    }
                }.getOrDefault(false)
                restoredPath = if (ok && dst.exists()) dst.absolutePath else src.absolutePath
            }
        }
        val remaining = loadItems(context).filterNot { it.id == item.id }
        saveItems(context, remaining)
        return base.copy(
            id = 0L,
            projectId = targetProjectId,
            filePath = restoredPath
        )
    }

    fun permanentlyDelete(context: Context, itemId: String): Boolean {
        val items = loadItems(context)
        val target = items.firstOrNull { it.id == itemId } ?: return false
        deleteRecycledMedia(target)
        saveItems(context, items.filterNot { it.id == itemId })
        return true
    }

    fun emptyTrash(context: Context): Int {
        val items = loadItems(context)
        items.forEach { deleteRecycledMedia(it) }
        saveItems(context, emptyList())
        return items.size
    }

    private fun deleteRecycledMedia(item: RecycledClipItem) {
        if (item.recycledFilePath.isNotBlank()) {
            runCatching { File(item.recycledFilePath).delete() }
        }
    }

    private fun saveItems(context: Context, items: List<RecycledClipItem>) {
        context.applicationContext
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, encodeItems(items))
            .apply()
    }

    private fun encodeItems(items: List<RecycledClipItem>): String {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("originalProjectId", item.originalProjectId)
                    put("projectTitle", item.projectTitle)
                    put("displayLabel", item.displayLabel)
                    put("originalFilePath", item.originalFilePath)
                    put("recycledFilePath", item.recycledFilePath)
                    put("durationMs", item.durationMs)
                    put("deletedAtMs", item.deletedAtMs)
                    put("expiresAtMs", item.expiresAtMs)
                    put("serializedClipJson", item.serializedClipJson)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeItems(raw: String): List<RecycledClipItem> {
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                RecycledClipItem(
                    id = o.optString("id"),
                    originalProjectId = o.optLong("originalProjectId"),
                    projectTitle = o.optString("projectTitle"),
                    displayLabel = o.optString("displayLabel"),
                    originalFilePath = o.optString("originalFilePath"),
                    recycledFilePath = o.optString("recycledFilePath"),
                    durationMs = o.optLong("durationMs"),
                    deletedAtMs = o.optLong("deletedAtMs"),
                    expiresAtMs = o.optLong("expiresAtMs"),
                    serializedClipJson = o.optString("serializedClipJson")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeClip(c: ClipEntity): String = JSONObject().apply {
        put("projectId", c.projectId)
        if (c.slotId != null) put("slotId", c.slotId)
        put("filePath", c.filePath)
        put("durationMs", c.durationMs)
        put("shotType", c.shotType)
        put("sharpnessScore", c.sharpnessScore)
        put("exposureScore", c.exposureScore)
        put("stabilityScore", c.stabilityScore)
        put("engineTag", c.engineTag)
        put("voiceNote", c.voiceNote)
        put("locationHint", c.locationHint)
        put("capturedAt", c.capturedAt)
        put("timelineOrder", c.timelineOrder)
        put("includeInEdit", c.includeInEdit)
        put("selectionReason", c.selectionReason)
        put("subtitleDraft", c.subtitleDraft)
        put("subtitleEn", c.subtitleEn)
        put("voiceoverText", c.voiceoverText)
        put("voiceoverPath", c.voiceoverPath)
        put("thumbnailPath", c.thumbnailPath)
        put("trimStartMs", c.trimStartMs)
        put("trimEndMs", c.trimEndMs)
        put("speed", c.speed.toDouble())
        put("transitionType", c.transitionType)
        put("volumeGain", c.volumeGain.toDouble())
        put("visualTags", c.visualTags)
        put("bookmarksJson", c.bookmarksJson)
        put("waveformJson", c.waveformJson)
        put("mediaSourceType", c.mediaSourceType)
        put("isAiStylized", c.isAiStylized)
        put("userLocked", c.userLocked)
        put("brightness", c.brightness.toDouble())
        put("contrast", c.contrast.toDouble())
        put("saturation", c.saturation.toDouble())
        put("vignette", c.vignette.toDouble())
        put("rotationDeg", c.rotationDeg)
        put("mirrorHorizontal", c.mirrorHorizontal)
        put("scaleZoom", c.scaleZoom.toDouble())
        put("kenBurnsMode", c.kenBurnsMode)
        put("audioFadeInMs", c.audioFadeInMs)
        put("audioFadeOutMs", c.audioFadeOutMs)
        put("contributorTag", c.contributorTag)
        if (c.userShotType != null) put("userShotType", c.userShotType)
        if (c.userQualityLabel != null) put("userQualityLabel", c.userQualityLabel)
        put("manualRedactRegionsJson", c.manualRedactRegionsJson)
        put("audioHighlightsJson", c.audioHighlightsJson)
        put("sensitiveScanJson", c.sensitiveScanJson)
    }.toString()

    private fun decodeClip(raw: String): ClipEntity? = runCatching {
        val o = JSONObject(raw)
        ClipEntity(
            projectId = o.optLong("projectId"),
            slotId = if (o.has("slotId") && !o.isNull("slotId")) o.optLong("slotId") else null,
            filePath = o.optString("filePath"),
            durationMs = o.optLong("durationMs", 1000L),
            shotType = o.optString("shotType", "WIDE"),
            sharpnessScore = o.optInt("sharpnessScore", 60),
            exposureScore = o.optInt("exposureScore", 60),
            stabilityScore = o.optInt("stabilityScore", 60),
            engineTag = o.optString("engineTag", "回收站恢复"),
            voiceNote = o.optString("voiceNote"),
            locationHint = o.optString("locationHint"),
            capturedAt = o.optLong("capturedAt", System.currentTimeMillis()),
            timelineOrder = o.optInt("timelineOrder", 0),
            includeInEdit = o.optBoolean("includeInEdit", true),
            selectionReason = o.optString("selectionReason", "回收站恢复"),
            subtitleDraft = o.optString("subtitleDraft"),
            subtitleEn = o.optString("subtitleEn"),
            voiceoverText = o.optString("voiceoverText"),
            voiceoverPath = o.optString("voiceoverPath"),
            thumbnailPath = o.optString("thumbnailPath"),
            trimStartMs = o.optLong("trimStartMs", 0L),
            trimEndMs = o.optLong("trimEndMs", 0L),
            speed = o.optDouble("speed", 1.0).toFloat(),
            transitionType = o.optString("transitionType", "NONE"),
            volumeGain = o.optDouble("volumeGain", 1.0).toFloat(),
            visualTags = o.optString("visualTags"),
            bookmarksJson = o.optString("bookmarksJson"),
            waveformJson = o.optString("waveformJson"),
            mediaSourceType = o.optString("mediaSourceType", "CAMERA_VIDEO"),
            isAiStylized = o.optBoolean("isAiStylized", false),
            userLocked = o.optBoolean("userLocked", false),
            brightness = o.optDouble("brightness", 0.0).toFloat(),
            contrast = o.optDouble("contrast", 1.0).toFloat(),
            saturation = o.optDouble("saturation", 1.0).toFloat(),
            vignette = o.optDouble("vignette", 0.0).toFloat(),
            rotationDeg = o.optInt("rotationDeg", 0),
            mirrorHorizontal = o.optBoolean("mirrorHorizontal", false),
            scaleZoom = o.optDouble("scaleZoom", 1.0).toFloat(),
            kenBurnsMode = o.optString("kenBurnsMode", "NONE"),
            audioFadeInMs = o.optLong("audioFadeInMs", 0L),
            audioFadeOutMs = o.optLong("audioFadeOutMs", 0L),
            contributorTag = o.optString("contributorTag", "主机位"),
            userShotType = if (o.has("userShotType") && !o.isNull("userShotType")) o.optString("userShotType") else null,
            userQualityLabel = if (o.has("userQualityLabel") && !o.isNull("userQualityLabel")) o.optString("userQualityLabel") else null,
            manualRedactRegionsJson = o.optString("manualRedactRegionsJson"),
            audioHighlightsJson = o.optString("audioHighlightsJson"),
            sensitiveScanJson = o.optString("sensitiveScanJson")
        )
    }.getOrNull()
}
