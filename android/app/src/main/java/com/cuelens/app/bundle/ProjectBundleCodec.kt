package com.cuelens.app.bundle

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.model.ShotGoalProjectState
import com.cuelens.app.preset.RecipePreset
import com.cuelens.app.preset.RecipePresetCodec
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.reshoot.PendingReshootRecord
import com.cuelens.app.reshoot.ReshootInsertSlot
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * 便携工程包 `.cuelens.zip` 核心编解码器（纯 Kotlin，支持 JVM 单测）。
 * 覆盖 8 张工程关联表：projects / shot_slots / clips / fact_checks / motion_overlays / sfx_events / subtitle_cues / timeline_versions。
 */
object ProjectBundleCodec {
    const val FORMAT_VERSION = 1

    /** 当前 Room schema 版本（v0.17.0 与 v0.17.1 均为 19，未新增迁移）。旧包 manifest 缺省按 18 读取。 */
    const val DB_SCHEMA_VERSION = 19
    const val MANIFEST_ENTRY = "manifest.json"
    const val DATA_ENTRY = "data.json"
    const val MEDIA_PREFIX = "media/"
    const val EDIT_STATE_ENTRY = "editStateV1"

    /**
     * Zip Slip 路径安全校验：禁止空串、绝对路径、盘符前缀、空字节与 `..` 目录穿越。
     */
    fun isSafeZipEntryPath(entryName: String): Boolean {
        if (entryName.isBlank() || entryName.contains('\u0000')) return false
        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith('/')) return false
        if (normalized.length >= 2 && normalized[0].isLetter() && normalized[1] == ':') return false
        val parts = normalized.split('/')
        if (parts.any { it == ".." }) return false
        return true
    }

    /**
     * 将本机绝对文件路径归一化为包内相对文件名，避免泄漏用户名/目录结构。
     */
    fun toRelativeMediaName(rawPath: String): String {
        if (rawPath.isBlank()) return ""
        val clean = rawPath.replace('\\', '/')
        return clean.substringAfterLast('/')
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    fun encodeManifest(manifest: BundleManifest): String = JSONObject().apply {
        put("formatVersion", manifest.formatVersion)
        put("dbSchemaVersion", manifest.dbSchemaVersion)
        put("exportedAtMs", manifest.exportedAtMs)
        put("projectTitle", manifest.projectTitle)
        put("dataSha256", manifest.dataSha256)
        put("includedMediaCount", manifest.includedMediaCount)
        put("counts", JSONObject().apply {
            put("slots", manifest.counts.slots)
            put("clips", manifest.counts.clips)
            put("factChecks", manifest.counts.factChecks)
            put("motionOverlays", manifest.counts.motionOverlays)
            put("sfxEvents", manifest.counts.sfxEvents)
            put("subtitleCues", manifest.counts.subtitleCues)
            put("timelineVersions", manifest.counts.timelineVersions)
        })
    }.toString(2)

    fun decodeManifest(json: String): BundleManifest {
        val obj = JSONObject(json)
        val c = obj.optJSONObject("counts") ?: JSONObject()
        return BundleManifest(
            formatVersion = obj.optInt("formatVersion", FORMAT_VERSION),
            dbSchemaVersion = obj.optInt("dbSchemaVersion", 18),
            exportedAtMs = obj.optLong("exportedAtMs", 0L),
            projectTitle = obj.optString("projectTitle", "导入工程"),
            dataSha256 = obj.optString("dataSha256", ""),
            includedMediaCount = obj.optInt("includedMediaCount", 0),
            counts = BundleTableCounts(
                slots = c.optInt("slots", 0),
                clips = c.optInt("clips", 0),
                factChecks = c.optInt("factChecks", 0),
                motionOverlays = c.optInt("motionOverlays", 0),
                sfxEvents = c.optInt("sfxEvents", 0),
                subtitleCues = c.optInt("subtitleCues", 0),
                timelineVersions = c.optInt("timelineVersions", 0)
            )
        )
    }

    fun encodeSnapshot(snapshot: ProjectBundleSnapshot): String {
        val root = JSONObject()
        root.put("project", encodeProject(snapshot.project))
        root.put("slots", JSONArray().apply { snapshot.slots.forEach { put(encodeSlot(it)) } })
        root.put("clips", JSONArray().apply { snapshot.clips.forEach { put(encodeClip(it)) } })
        root.put("factChecks", JSONArray().apply { snapshot.factChecks.forEach { put(encodeFact(it)) } })
        root.put("motionOverlays", JSONArray().apply { snapshot.motionOverlays.forEach { put(encodeMotion(it)) } })
        root.put("sfxEvents", JSONArray().apply { snapshot.sfxEvents.forEach { put(encodeSfx(it)) } })
        root.put("subtitleCues", JSONArray().apply { snapshot.subtitleCues.forEach { put(encodeSubtitle(it)) } })
        root.put("timelineVersions", JSONArray().apply { snapshot.timelineVersions.forEach { put(encodeVersion(it)) } })
        if (snapshot.recipePresets.isNotEmpty()) {
            root.put("recipePresets", JSONArray(RecipePresetCodec.encodeList(snapshot.recipePresets)))
        }
        // v0.17.1 可选扩展键：为空时不写，保持与旧版相同的 JSON 形态；sourceKey / 候选路径归一化为相对媒体名。
        BundleEditStateCodec.encodeNormalized(snapshot.editState, snapshot.clips)?.let { editState ->
            root.put(EDIT_STATE_ENTRY, editState)
        }
        return root.toString()
    }

    fun decodeSnapshot(json: String): ProjectBundleSnapshot {
        val root = JSONObject(json)
        val project = decodeProject(root.getJSONObject("project"))
        val slots = decodeArray(root.optJSONArray("slots")) { decodeSlot(it) }
        val clips = decodeArray(root.optJSONArray("clips")) { decodeClip(it) }
        val facts = decodeArray(root.optJSONArray("factChecks")) { decodeFact(it) }
        val motions = decodeArray(root.optJSONArray("motionOverlays")) { decodeMotion(it) }
        val sfx = decodeArray(root.optJSONArray("sfxEvents")) { decodeSfx(it) }
        val cues = decodeArray(root.optJSONArray("subtitleCues")) { decodeSubtitle(it) }
        val versions = decodeArray(root.optJSONArray("timelineVersions")) { decodeVersion(it) }
        val presets = root.optJSONArray("recipePresets")?.toString()?.let { RecipePresetCodec.decodeList(it) }.orEmpty()
        val editState = BundleEditStateCodec.decode(root.optJSONObject(EDIT_STATE_ENTRY))
        return ProjectBundleSnapshot(
            project = project,
            slots = slots,
            clips = clips,
            factChecks = facts,
            motionOverlays = motions,
            sfxEvents = sfx,
            subtitleCues = cues,
            timelineVersions = versions,
            recipePresets = presets,
            editState = editState
        )
    }

    /**
     * 导入时重映射所有外键（projectId / slotId / clipId / sourceClipId / conflictVisualClipId），
     * 防止与本机既有数据库主键冲突。
     */
    fun remapIdsForImport(
        snapshot: ProjectBundleSnapshot,
        newProjectId: Long,
        slotIdMap: Map<Long, Long>,
        clipIdMap: Map<Long, Long>
    ): ProjectBundleSnapshot {
        val now = System.currentTimeMillis()
        val remappedProject = snapshot.project.copy(
            id = newProjectId,
            title = snapshot.project.title,
            createdAt = now,
            updatedAt = now,
            lastExportPath = null
        )
        val remappedSlots = snapshot.slots.map { slot ->
            slot.copy(
                id = slotIdMap[slot.id] ?: 0L,
                projectId = newProjectId
            )
        }
        val remappedClips = snapshot.clips.map { clip ->
            clip.copy(
                id = clipIdMap[clip.id] ?: 0L,
                projectId = newProjectId,
                slotId = clip.slotId?.let { slotIdMap[it] }
            )
        }
        val remappedFacts = snapshot.factChecks.map { fact ->
            fact.copy(
                id = 0L,
                projectId = newProjectId,
                sourceClipId = fact.sourceClipId?.let { clipIdMap[it] },
                conflictVisualClipId = fact.conflictVisualClipId?.let { clipIdMap[it] }
            )
        }
        val remappedMotions = snapshot.motionOverlays.mapNotNull { m ->
            val newClipId = clipIdMap[m.clipId] ?: return@mapNotNull null
            m.copy(id = 0L, projectId = newProjectId, clipId = newClipId)
        }
        val remappedSfx = snapshot.sfxEvents.mapNotNull { s ->
            val newClipId = clipIdMap[s.clipId] ?: return@mapNotNull null
            s.copy(id = 0L, projectId = newProjectId, clipId = newClipId)
        }
        val remappedCues = snapshot.subtitleCues.mapNotNull { c ->
            val newClipId = clipIdMap[c.clipId] ?: return@mapNotNull null
            c.copy(id = 0L, projectId = newProjectId, clipId = newClipId)
        }
        val remappedVersions = snapshot.timelineVersions.map { v ->
            v.copy(id = 0L, projectId = newProjectId)
        }
        return ProjectBundleSnapshot(
            project = remappedProject,
            slots = remappedSlots,
            clips = remappedClips,
            factChecks = remappedFacts,
            motionOverlays = remappedMotions,
            sfxEvents = remappedSfx,
            subtitleCues = remappedCues,
            timelineVersions = remappedVersions,
            recipePresets = snapshot.recipePresets,
            // editState 的 sourceKey / 候选路径依赖解包后的新媒体绝对路径，导入时由 remapEditStateForImport 单独重映射。
            editState = null
        )
    }

    /**
     * v0.17.1 · 导入时重映射可选扩展段 `editStateV1`：
     * - `sourceKey`（包内相对媒体名）→ 解包后的新媒体绝对路径；媒体缺失 / 槽位无效的记录安全丢弃；
     * - 待补拍任务的槽位、锚点片段、候选片段与 `insertSlot` 按新 ID 重映射；候选媒体缺失则整条丢弃。
     *
     * @param resolvedPathByRelName 包内相对媒体名 → 解包后新绝对路径（仅包含实际恢复的媒体）
     */
    internal fun remapEditStateForImport(
        editState: BundleEditState?,
        newProjectId: Long,
        slotIdMap: Map<Long, Long>,
        clipIdMap: Map<Long, Long>,
        resolvedPathByRelName: Map<String, String>
    ): RemappedBundleEditState? {
        if (editState == null) return null
        fun resolveKey(raw: String): String? {
            val rel = toRelativeMediaName(raw)
            if (rel.isBlank()) return null
            return resolvedPathByRelName[rel]?.takeIf { it.isNotBlank() }
        }

        val goal = editState.shotGoal?.let { state ->
            val targets = state.targets.mapNotNull { t ->
                val newSlot = slotIdMap[t.slotId] ?: return@mapNotNull null
                val newKey = resolveKey(t.sourceKey) ?: return@mapNotNull null
                t.copy(projectId = newProjectId, sourceKey = newKey, slotId = newSlot)
            }
            val purposes = state.purposes.mapNotNull { p ->
                val newKey = resolveKey(p.sourceKey) ?: return@mapNotNull null
                p.copy(projectId = newProjectId, sourceKey = newKey)
            }
            val dismissed = state.dismissed.mapNotNull { d ->
                val newSlot = slotIdMap[d.slotId] ?: return@mapNotNull null
                val newKey = resolveKey(d.sourceKey) ?: return@mapNotNull null
                d.copy(sourceKey = newKey, slotId = newSlot)
            }
            ShotGoalProjectState(targets = targets, purposes = purposes, dismissed = dismissed)
                .takeIf { targets.isNotEmpty() || purposes.isNotEmpty() || dismissed.isNotEmpty() }
        }

        val pending = editState.pendingReshoot?.let { p ->
            val newCandidate = clipIdMap[p.candidateClipId] ?: return@let null
            val newCandidatePath = resolveKey(p.candidateFilePathRel) ?: return@let null
            val newInsertSlot = when (val slot = p.insertSlot) {
                null -> null
                ReshootInsertSlot.TimelineStart -> ReshootInsertSlot.TimelineStart
                ReshootInsertSlot.TimelineEnd -> ReshootInsertSlot.TimelineEnd
                is ReshootInsertSlot.AfterClip -> clipIdMap[slot.clipId]?.let { ReshootInsertSlot.AfterClip(it) }
            }
            PendingReshootRecord(
                projectId = newProjectId,
                taskId = p.taskId,
                slotId = p.slotId?.let { slotIdMap[it] },
                title = p.title,
                shotType = p.shotType,
                guidance = p.guidance,
                previousId = p.previousId?.let { clipIdMap[it] },
                nextId = p.nextId?.let { clipIdMap[it] },
                replaceId = p.replaceId?.let { clipIdMap[it] },
                insertSlot = newInsertSlot,
                candidateClipId = newCandidate,
                candidateFilePath = newCandidatePath,
                createdAtMs = p.createdAtMs,
                updatedAtMs = p.updatedAtMs,
                // 任务卡 04：句子定位信息随工程包迁移；字幕 / 片段 id 会重映射，句尾锚点改为「原话片段之后」，
                // 原句文本与片段定位仍保留；来源片段丢失时安全丢弃该上下文（待补拍任务本身仍保留）。
                quote = p.quote?.let { q ->
                    clipIdMap[q.quoteClipId]?.let { newQuoteClipId ->
                        q.copy(
                            quoteCueId = null,
                            quoteClipId = newQuoteClipId,
                            anchorKind = "AFTER_CLIP",
                            anchorClipId = newQuoteClipId,
                            splitSourceMs = null
                        )
                    }
                }
            )
        }

        // 任务卡 07：换画面关联随工程包往返；主片 / 补充片段 ID 与媒体路径全部重映射到新工程。
        // 引用的片段或媒体缺失时不丢弃整条关联：保留并指向重映射后的片段（媒体路径为空 → 解析为失效关联，
        // 界面显式提示「重选或移除」），避免静默改变用户语义。
        val pictures = editState.pictureReplacements.mapNotNull { p ->
            val newMain = clipIdMap[p.mainClipId] ?: return@mapNotNull null
            val newSupp = clipIdMap[p.supplementClipId] ?: return@mapNotNull null
            PictureReplacementAssociation(
                associationId = PictureReplacementEngine.newAssociationId(newProjectId, newMain, p.createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()),
                projectId = newProjectId,
                mainClipId = newMain,
                targetStartMs = p.targetStartMs,
                targetEndMs = p.targetEndMs,
                supplementClipId = newSupp,
                sourceStartMs = p.sourceStartMs,
                sourceEndMs = p.sourceEndMs,
                fitMode = PictureFitMode.fromCodeSafe(p.fitMode),
                version = p.version,
                createdAtMs = p.createdAtMs,
                updatedAtMs = p.updatedAtMs
            )
        }

        // 任务卡 08（v0.19.0 集成）：原句记录随工程包往返，按新 projectId / clipId / utteranceKey 重映射；
        // 人工确认（保留当前剪法 / 授权改写 / 已核对新画面）绑定源工程剪辑版本，不随包迁移（导入后重新计算）。
        val meaning = BundleEditStateCodec.remapMeaningState(
            state = editState.meaningState,
            newProjectId = newProjectId,
            clipIdMap = clipIdMap
        )

        return RemappedBundleEditState(
            shotGoal = goal,
            pendingReshoot = pending,
            pictureReplacements = pictures,
            meaningState = meaning
        )
            .takeIf { it.shotGoal != null || it.pendingReshoot != null || it.pictureReplacements.isNotEmpty() || it.meaningState != null }
    }

    fun buildCounts(snapshot: ProjectBundleSnapshot): BundleTableCounts = BundleTableCounts(
        slots = snapshot.slots.size,
        clips = snapshot.clips.size,
        factChecks = snapshot.factChecks.size,
        motionOverlays = snapshot.motionOverlays.size,
        sfxEvents = snapshot.sfxEvents.size,
        subtitleCues = snapshot.subtitleCues.size,
        timelineVersions = snapshot.timelineVersions.size
    )

    private inline fun <T> decodeArray(arr: JSONArray?, parse: (JSONObject) -> T): List<T> {
        if (arr == null) return emptyList()
        val list = ArrayList<T>(arr.length())
        for (i in 0 until arr.length()) {
            list += parse(arr.getJSONObject(i))
        }
        return list
    }

    private fun encodeProject(p: ProjectEntity) = JSONObject().apply {
        put("id", p.id)
        put("title", p.title)
        put("templateName", p.templateName)
        put("userIntent", p.userIntent)
        put("createdAt", p.createdAt)
        put("updatedAt", p.updatedAt)
        put("lastPlanEngine", p.lastPlanEngine)
        put("narrativeStyle", p.narrativeStyle)
        put("bgmTrack", p.bgmTrack)
        put("targetDurationSec", p.targetDurationSec)
        put("colorLut", p.colorLut)
        put("blurPasserbyFaces", p.blurPasserbyFaces)
        put("aspectRatio", p.aspectRatio)
        put("customBgmPath", toRelativeMediaName(p.customBgmPath))
        put("customBgmName", p.customBgmName)
        put("customBgmBpm", p.customBgmBpm)
        put("customBgmBeatsJson", p.customBgmBeatsJson)
        put("sharingScope", p.sharingScope)
        put("activeVersionName", p.activeVersionName)
        put("firstExportedAt", p.firstExportedAt)
        put("subtitleStyle", p.subtitleStyle)
        put("isDemoData", p.isDemoData)
        put("chaptersJson", p.chaptersJson)
        put("multicamAlignJson", p.multicamAlignJson)
        put("factLedgerJson", p.factLedgerJson)
    }

    private fun decodeProject(o: JSONObject) = ProjectEntity(
        id = o.optLong("id", 0L),
        title = o.optString("title", "导入工程"),
        templateName = o.optString("templateName", "CUSTOM"),
        userIntent = o.optString("userIntent", ""),
        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
        updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
        lastPlanEngine = o.optString("lastPlanEngine", "尚未编排"),
        lastExportPath = null,
        narrativeStyle = o.optString("narrativeStyle", "GUIDE"),
        bgmTrack = o.optString("bgmTrack", "CAFE_LOFI"),
        targetDurationSec = o.optInt("targetDurationSec", 0),
        colorLut = o.optString("colorLut", "ORIGINAL"),
        blurPasserbyFaces = o.optBoolean("blurPasserbyFaces", false),
        aspectRatio = o.optString("aspectRatio", "ORIGINAL"),
        customBgmPath = o.optString("customBgmPath", ""),
        customBgmName = o.optString("customBgmName", ""),
        customBgmBpm = o.optInt("customBgmBpm", 0),
        customBgmBeatsJson = o.optString("customBgmBeatsJson", ""),
        sharingScope = o.optString("sharingScope", "PUBLIC"),
        activeVersionName = o.optString("activeVersionName", "主时间线"),
        firstExportedAt = o.optLong("firstExportedAt", 0L),
        subtitleStyle = o.optString("subtitleStyle", "CLASSIC_DARK"),
        isDemoData = o.optBoolean("isDemoData", false),
        chaptersJson = o.optString("chaptersJson", ""),
        multicamAlignJson = o.optString("multicamAlignJson", ""),
        factLedgerJson = o.optString("factLedgerJson", "")
    )

    private fun encodeSlot(s: ShotSlotEntity) = JSONObject().apply {
        put("id", s.id)
        put("projectId", s.projectId)
        put("orderIndex", s.orderIndex)
        put("title", s.title)
        put("shotType", s.shotType)
        put("guidance", s.guidance)
        put("isCompleted", s.isCompleted)
    }

    private fun decodeSlot(o: JSONObject) = ShotSlotEntity(
        id = o.optLong("id", 0L),
        projectId = o.optLong("projectId", 0L),
        orderIndex = o.optInt("orderIndex", 0),
        title = o.optString("title", ""),
        shotType = o.optString("shotType", "MEDIUM"),
        guidance = o.optString("guidance", ""),
        isCompleted = o.optBoolean("isCompleted", false)
    )

    private fun encodeClip(c: ClipEntity) = JSONObject().apply {
        put("id", c.id)
        put("projectId", c.projectId)
        if (c.slotId != null) put("slotId", c.slotId)
        put("filePath", toRelativeMediaName(c.filePath))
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
        put("voiceoverPath", toRelativeMediaName(c.voiceoverPath))
        put("thumbnailPath", toRelativeMediaName(c.thumbnailPath))
        put("trimStartMs", c.trimStartMs)
        put("trimEndMs", c.trimEndMs)
        put("speed", c.speed.toDouble())
        put("transitionType", c.transitionType)
        put("volumeGain", c.volumeGain.toDouble())
        put("visualTags", c.visualTags)
        put("visualEmbedding", c.visualEmbedding)
        put("bookmarksJson", c.bookmarksJson)
        put("waveformJson", c.waveformJson)
        put("exemptFaceCentersJson", c.exemptFaceCentersJson)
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
    }

    private fun decodeClip(o: JSONObject) = ClipEntity(
        id = o.optLong("id", 0L),
        projectId = o.optLong("projectId", 0L),
        slotId = if (o.has("slotId") && !o.isNull("slotId")) o.optLong("slotId") else null,
        filePath = o.optString("filePath", ""),
        durationMs = o.optLong("durationMs", 0L),
        shotType = o.optString("shotType", "MEDIUM"),
        sharpnessScore = o.optInt("sharpnessScore", 0),
        exposureScore = o.optInt("exposureScore", 0),
        stabilityScore = o.optInt("stabilityScore", 0),
        engineTag = o.optString("engineTag", ""),
        voiceNote = o.optString("voiceNote", ""),
        locationHint = o.optString("locationHint", ""),
        capturedAt = o.optLong("capturedAt", 0L),
        timelineOrder = o.optInt("timelineOrder", 0),
        includeInEdit = o.optBoolean("includeInEdit", true),
        selectionReason = o.optString("selectionReason", "待叙事编排"),
        subtitleDraft = o.optString("subtitleDraft", ""),
        subtitleEn = o.optString("subtitleEn", ""),
        voiceoverText = o.optString("voiceoverText", ""),
        voiceoverPath = o.optString("voiceoverPath", ""),
        thumbnailPath = o.optString("thumbnailPath", ""),
        trimStartMs = o.optLong("trimStartMs", 0L),
        trimEndMs = o.optLong("trimEndMs", 0L),
        speed = o.optDouble("speed", 1.0).toFloat(),
        transitionType = o.optString("transitionType", "NONE"),
        volumeGain = o.optDouble("volumeGain", 1.0).toFloat(),
        visualTags = o.optString("visualTags", ""),
        visualEmbedding = o.optString("visualEmbedding", ""),
        bookmarksJson = o.optString("bookmarksJson", ""),
        waveformJson = o.optString("waveformJson", ""),
        exemptFaceCentersJson = o.optString("exemptFaceCentersJson", ""),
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
        manualRedactRegionsJson = o.optString("manualRedactRegionsJson", ""),
        audioHighlightsJson = o.optString("audioHighlightsJson", ""),
        sensitiveScanJson = o.optString("sensitiveScanJson", "")
    )

    private fun encodeFact(f: FactCheckEntity) = JSONObject().apply {
        put("id", f.id)
        put("projectId", f.projectId)
        put("category", f.category)
        put("label", f.label)
        put("valueText", f.valueText)
        put("verified", f.verified)
        if (f.sourceClipId != null) put("sourceClipId", f.sourceClipId)
        put("sourceType", f.sourceType)
        put("conflictState", f.conflictState)
        put("conflictVoiceValue", f.conflictVoiceValue)
        put("conflictVisualValue", f.conflictVisualValue)
        if (f.conflictVisualClipId != null) put("conflictVisualClipId", f.conflictVisualClipId)
        put("conflictReason", f.conflictReason)
    }

    private fun decodeFact(o: JSONObject) = FactCheckEntity(
        id = o.optLong("id", 0L),
        projectId = o.optLong("projectId", 0L),
        category = o.optString("category", ""),
        label = o.optString("label", ""),
        valueText = o.optString("valueText", ""),
        verified = o.optBoolean("verified", false),
        sourceClipId = if (o.has("sourceClipId") && !o.isNull("sourceClipId")) o.optLong("sourceClipId") else null,
        sourceType = o.optString("sourceType", "VOICE"),
        conflictState = o.optString("conflictState", "NONE"),
        conflictVoiceValue = o.optString("conflictVoiceValue", ""),
        conflictVisualValue = o.optString("conflictVisualValue", ""),
        conflictVisualClipId = if (o.has("conflictVisualClipId") && !o.isNull("conflictVisualClipId")) o.optLong("conflictVisualClipId") else null,
        conflictReason = o.optString("conflictReason", "")
    )

    private fun encodeMotion(m: MotionOverlayEntity) = JSONObject().apply {
        put("id", m.id)
        put("projectId", m.projectId)
        put("clipId", m.clipId)
        put("motionType", m.motionType)
        put("title", m.title)
        put("subtitle", m.subtitle)
        put("accentHex", m.accentHex)
        put("startOffsetMs", m.startOffsetMs)
        put("durationMs", m.durationMs)
    }

    private fun decodeMotion(o: JSONObject) = MotionOverlayEntity(
        id = o.optLong("id", 0L),
        projectId = o.optLong("projectId", 0L),
        clipId = o.optLong("clipId", 0L),
        motionType = o.optString("motionType", ""),
        title = o.optString("title", ""),
        subtitle = o.optString("subtitle", ""),
        accentHex = o.optString("accentHex", "#2563EB"),
        startOffsetMs = o.optLong("startOffsetMs", 150L),
        durationMs = o.optLong("durationMs", 2200L)
    )

    private fun encodeSfx(s: SfxEventEntity) = JSONObject().apply {
        put("id", s.id)
        put("projectId", s.projectId)
        put("clipId", s.clipId)
        put("sfxType", s.sfxType)
        put("atOffsetMs", s.atOffsetMs)
        put("volume", s.volume.toDouble())
    }

    private fun decodeSfx(o: JSONObject) = SfxEventEntity(
        id = o.optLong("id", 0L),
        projectId = o.optLong("projectId", 0L),
        clipId = o.optLong("clipId", 0L),
        sfxType = o.optString("sfxType", ""),
        atOffsetMs = o.optLong("atOffsetMs", 100L),
        volume = o.optDouble("volume", 0.72).toFloat()
    )

    private fun encodeSubtitle(c: SubtitleCueEntity) = JSONObject().apply {
        put("id", c.id)
        put("projectId", c.projectId)
        put("clipId", c.clipId)
        put("startMs", c.startMs)
        put("endMs", c.endMs)
        put("textZh", c.textZh)
        put("textEn", c.textEn)
    }

    private fun decodeSubtitle(o: JSONObject) = SubtitleCueEntity(
        id = o.optLong("id", 0L),
        projectId = o.optLong("projectId", 0L),
        clipId = o.optLong("clipId", 0L),
        startMs = o.optLong("startMs", 0L),
        endMs = o.optLong("endMs", 0L),
        textZh = o.optString("textZh", ""),
        textEn = o.optString("textEn", "")
    )

    private fun encodeVersion(v: TimelineVersionEntity) = JSONObject().apply {
        put("id", v.id)
        put("projectId", v.projectId)
        put("name", v.name)
        put("audiencePreset", v.audiencePreset)
        put("narrativeStyle", v.narrativeStyle)
        put("bgmTrack", v.bgmTrack)
        put("colorLut", v.colorLut)
        put("aspectRatio", v.aspectRatio)
        put("totalDurationMs", v.totalDurationMs)
        put("snapshotsJson", v.snapshotsJson)
        put("createdAt", v.createdAt)
        put("basisSummary", v.basisSummary)
        put("basisSource", v.basisSource)
        put("localBasisSummary", v.localBasisSummary)
        put("stanceRole", v.stanceRole)
    }

    private fun decodeVersion(o: JSONObject) = TimelineVersionEntity(
        id = o.optLong("id", 0L),
        projectId = o.optLong("projectId", 0L),
        name = o.optString("name", "导入版本"),
        audiencePreset = o.optString("audiencePreset", "PUBLIC_GUIDE"),
        narrativeStyle = o.optString("narrativeStyle", "GUIDE"),
        bgmTrack = o.optString("bgmTrack", "CAFE_LOFI"),
        colorLut = o.optString("colorLut", "ORIGINAL"),
        aspectRatio = o.optString("aspectRatio", "ORIGINAL"),
        totalDurationMs = o.optLong("totalDurationMs", 0L),
        snapshotsJson = o.optString("snapshotsJson", "[]"),
        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
        basisSummary = o.optString("basisSummary", ""),
        basisSource = o.optString("basisSource", "LOCAL_RULES"),
        localBasisSummary = o.optString("localBasisSummary", ""),
        stanceRole = o.optString("stanceRole", "")
    )
}
