package com.cuelens.app.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.cuelens.app.bundle.BundleEditState
import com.cuelens.app.bundle.BundleImportResult
import com.cuelens.app.bundle.BundlePictureReplacement
import com.cuelens.app.bundle.toBundlePendingReshoot
import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.factledger.FactLedgerEngine
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.bundle.ProjectBundleManager
import com.cuelens.app.bundle.ProjectBundleSnapshot
import com.cuelens.app.capsule.TimeCapsuleNaming
import com.cuelens.app.cloud.PhotoMotionClipRenderer
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactInput
import com.cuelens.app.fact.FactRecord
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.model.AudiencePreset
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipEditSnapshot
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.FactCheckDraft
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.NarrativeBeat
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.SharingScope
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.model.ThemeMode
import com.cuelens.app.model.TimeCapsuleDraftEdit
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.stance.StanceVersionPlan
import com.cuelens.app.perspective.PerspectiveVersionPlan
import com.cuelens.app.stance.VersionBasisSource
import com.cuelens.app.stance.VersionBasisState
import com.cuelens.app.util.ThumbnailManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream


internal suspend fun CueRepository.exportProjectDataSnapshotImpl(projectId: Long) : ProjectBundleSnapshot? {
        val project = dao.getProject(projectId) ?: return null
        // v0.17.1：把任务卡 01/02 存在本机 SharedPreferences 的用户确认 / 待补拍任务作为可选扩展段随包导出
        // （sourceKey / 候选路径由 ProjectBundleCodec.encodeSnapshot 统一归一化为相对媒体名）。
        val goalState = shotGoalStore.get(projectId)
        val pendingReshoot = pendingReshootStore.find(projectId)?.toBundlePendingReshoot()
        val projectClips = dao.getClipsForProject(projectId)
        // 任务卡 07：换画面关联随工程包往返（主片 / 补充片相对文件名由 ProjectBundleEditStateCodec 统一归一化）。
        val bundlePictures = pictureReplacementStore.list(projectId).mapNotNull { a ->
            val main = projectClips.firstOrNull { it.id == a.mainClipId } ?: return@mapNotNull null
            val supp = projectClips.firstOrNull { it.id == a.supplementClipId }
            BundlePictureReplacement(
                associationId = a.associationId,
                mainClipId = a.mainClipId,
                mainFilePathRel = main.filePath,
                targetStartMs = a.targetStartMs,
                targetEndMs = a.targetEndMs,
                supplementClipId = a.supplementClipId,
                supplementFilePathRel = supp?.filePath.orEmpty(),
                sourceStartMs = a.sourceStartMs,
                sourceEndMs = a.sourceEndMs,
                fitMode = a.fitMode.code,
                version = a.version,
                createdAtMs = a.createdAtMs,
                updatedAtMs = a.updatedAtMs
            )
        }
        // 任务卡 08（v0.19.0 集成）：原句记录随工程包往返；人工确认绑定源工程剪辑版本，由 codec 导出时置空。
        val meaningState = meaningStore.exportProjectState(projectId)
            .takeIf { it.sources.isNotEmpty() || it.decisions.isNotEmpty() }
        val editState = BundleEditState(
            shotGoal = goalState.takeIf { it.targets.isNotEmpty() || it.purposes.isNotEmpty() || it.dismissed.isNotEmpty() },
            pendingReshoot = pendingReshoot,
            pictureReplacements = bundlePictures,
            meaningState = meaningState
        ).takeIf { !it.isEmpty() }
        return ProjectBundleSnapshot(
            project = project,
            slots = dao.getSlots(projectId),
            clips = projectClips,
            factChecks = dao.getFactChecks(projectId),
            motionOverlays = dao.getMotionOverlays(projectId),
            sfxEvents = dao.getSfxEvents(projectId),
            subtitleCues = dao.getSubtitleCues(projectId),
            timelineVersions = dao.getTimelineVersions(projectId),
            editState = editState
        )
    }


internal suspend fun CueRepository.importProjectFromBundleImpl(payload: ProjectBundleManager.VerifiedBundlePayload) : BundleImportResult {
        val snap = payload.snapshot
        val now = System.currentTimeMillis()
        val mediaMap = payload.extractedMediaByName

        var restoredMedia = 0
        var missingMedia = 0
        fun resolveMediaPath(rel: String): String {
            if (rel.isBlank()) return ""
            val clean = ProjectBundleCodec.toRelativeMediaName(rel)
            val file = mediaMap[clean]
            return if (file != null && file.exists()) {
                restoredMedia++
                file.absolutePath
            } else {
                missingMedia++
                ""
            }
        }

        val newProjectId = dao.insertProject(
            snap.project.copy(
                id = 0L,
                title = "${snap.project.title} (导入)",
                customBgmPath = resolveMediaPath(snap.project.customBgmPath),
                createdAt = now,
                updatedAt = now,
                lastExportPath = null
            )
        )

        val slotIdMap = mutableMapOf<Long, Long>()
        for (slot in snap.slots) {
            val insertedId = dao.insertSlot(slot.copy(id = 0L, projectId = newProjectId))
            slotIdMap[slot.id] = insertedId
        }

        val clipIdMap = mutableMapOf<Long, Long>()
        // 包内相对媒体名 → 解包后新绝对路径（仅记录实际恢复的媒体；重复引用同一源文件的多个片段共享同一路径）。
        val resolvedPathByRel = mutableMapOf<String, String>()
        for (clip in snap.clips) {
            val resolvedFile = resolveMediaPath(clip.filePath)
            val resolvedThumb = resolveMediaPath(clip.thumbnailPath)
            val resolvedVo = resolveMediaPath(clip.voiceoverPath)
            val insertedId = dao.insertClip(
                clip.copy(
                    id = 0L,
                    projectId = newProjectId,
                    slotId = clip.slotId?.let { slotIdMap[it] },
                    filePath = resolvedFile,
                    thumbnailPath = resolvedThumb,
                    voiceoverPath = resolvedVo
                )
            )
            clipIdMap[clip.id] = insertedId
            val rel = ProjectBundleCodec.toRelativeMediaName(clip.filePath)
            if (rel.isNotBlank() && resolvedFile.isNotBlank()) resolvedPathByRel[rel] = resolvedFile
        }

        val remapped = ProjectBundleCodec.remapIdsForImport(
            snapshot = snap,
            newProjectId = newProjectId,
            slotIdMap = slotIdMap,
            clipIdMap = clipIdMap
        )
        if (remapped.factChecks.isNotEmpty()) dao.insertFactChecks(remapped.factChecks)
        if (remapped.motionOverlays.isNotEmpty()) dao.insertMotionOverlays(remapped.motionOverlays)
        if (remapped.sfxEvents.isNotEmpty()) dao.insertSfxEvents(remapped.sfxEvents)
        if (remapped.subtitleCues.isNotEmpty()) dao.insertSubtitleCues(remapped.subtitleCues)
        remapped.timelineVersions.forEach { dao.insertTimelineVersion(it) }

        // v0.17.1：按新 projectId / slotId / clipId 与解包后的新媒体路径恢复用户确认与待补拍任务；
        // 旧包没有 editStateV1 时 remapEditStateForImport 返回 null，不写任何新状态。
        ProjectBundleCodec.remapEditStateForImport(
            editState = snap.editState,
            newProjectId = newProjectId,
            slotIdMap = slotIdMap,
            clipIdMap = clipIdMap,
            resolvedPathByRelName = resolvedPathByRel
        )?.let { remappedEdit ->
            remappedEdit.shotGoal?.let { goal -> shotGoalStore.save(newProjectId, goal) }
            remappedEdit.pendingReshoot?.let { pending -> pendingReshootStore.save(pending) }
            // 任务卡 07：换画面关联按新工程 / 新片段 ID 恢复；失效项由引擎重新解析并在界面显式提示。
            if (remappedEdit.pictureReplacements.isNotEmpty()) {
                pictureReplacementStore.replaceProject(newProjectId, remappedEdit.pictureReplacements)
            }
            // 任务卡 08（v0.19.0 集成）：原句记录按新项目 / 新片段键恢复；旧确认不随包，导入后重新计算提示。
            remappedEdit.meaningState?.let { meaning -> meaningStore.importProjectState(meaning) }
        }

        return BundleImportResult(
            newProjectId = newProjectId,
            projectTitle = "${snap.project.title} (导入)",
            counts = ProjectBundleCodec.buildCounts(remapped),
            restoredMediaCount = restoredMedia,
            missingMediaCount = missingMedia
        )
    }


internal fun CueRepository.loadVlmConfigImpl() : VlmConfig {
        val rawEnc = prefs.getString("vlm_api_key_enc", null)
        val rawPlain = prefs.getString("vlm_api_key", "") ?: ""
        val apiKey = when {
            !rawEnc.isNullOrEmpty() -> AndroidKeystoreApiKeyCipher.decrypt(rawEnc) ?: rawPlain
            rawPlain.isNotEmpty() -> {
                // 旧版明文自动尝试原地迁移为 Android Keystore AES-256-GCM 密文
                val migrated = AndroidKeystoreApiKeyCipher.encrypt(rawPlain)
                if (!migrated.isNullOrEmpty()) {
                    prefs.edit()
                        .putString("vlm_api_key_enc", migrated)
                        .putBoolean("vlm_api_key_encrypted_flag", true)
                        .remove("vlm_api_key")
                        .apply()
                }
                rawPlain
            }
            else -> ""
        }
        return VlmConfig(
            baseUrl = prefs.getString("vlm_base_url", "https://open.bigmodel.cn/api/paas/v4")
                ?: "https://open.bigmodel.cn/api/paas/v4",
            apiKey = apiKey,
            model = prefs.getString("vlm_model", "glm-4v-flash") ?: "glm-4v-flash",
            earphoneHintsEnabled = prefs.getBoolean("earphone_hints_enabled", false),
            aiDisclosureEnabled = prefs.getBoolean("ai_disclosure_enabled", true),
            themeMode = ThemeMode.fromNameSafe(prefs.getString("theme_mode", ThemeMode.SYSTEM.name)),
            aiLiveDirectorEnabled = prefs.getBoolean("ai_live_director_enabled", true),
            voiceEnhanceDspEnabled = prefs.getBoolean("voice_enhance_dsp_enabled", false),
            soundHighlightEnabled = prefs.getBoolean("sound_highlight_enabled", true),
            sensitiveRedactionEnabled = prefs.getBoolean("sensitive_redaction_enabled", true),
            voiceCommandEnabled = prefs.getBoolean("voice_command_enabled", true),
            edgeNarrativeModelEnabled = prefs.getBoolean("edge_narrative_model_enabled", true)
        )
    }


internal fun CueRepository.saveVlmConfigImpl(config: VlmConfig) {
        val trimmedKey = config.apiKey.trim()
        val editor = prefs.edit()
            .putString("vlm_base_url", config.baseUrl.trim())
            .putString("vlm_model", config.model.trim().ifEmpty { "glm-4v-flash" })
            .putBoolean("earphone_hints_enabled", config.earphoneHintsEnabled)
            .putBoolean("ai_disclosure_enabled", config.aiDisclosureEnabled)
            .putString("theme_mode", config.themeMode.name)
            .putBoolean("ai_live_director_enabled", config.aiLiveDirectorEnabled)
            .putBoolean("voice_enhance_dsp_enabled", config.voiceEnhanceDspEnabled)
            .putBoolean("sound_highlight_enabled", config.soundHighlightEnabled)
            .putBoolean("sensitive_redaction_enabled", config.sensitiveRedactionEnabled)
            .putBoolean("voice_command_enabled", config.voiceCommandEnabled)
            .putBoolean("edge_narrative_model_enabled", config.edgeNarrativeModelEnabled)
        if (trimmedKey.isEmpty()) {
            editor.remove("vlm_api_key_enc")
                .remove("vlm_api_key")
                .putBoolean("vlm_api_key_encrypted_flag", false)
        } else {
            val encrypted = AndroidKeystoreApiKeyCipher.encrypt(trimmedKey)
            if (!encrypted.isNullOrEmpty()) {
                editor.putString("vlm_api_key_enc", encrypted)
                    .putBoolean("vlm_api_key_encrypted_flag", true)
                    .remove("vlm_api_key")
            } else {
                // 设备 Keystore 不可用或加密失败时安全降级并如实标记未加密（不删除用户 Key）
                editor.putString("vlm_api_key", trimmedKey)
                    .remove("vlm_api_key_enc")
                    .putBoolean("vlm_api_key_encrypted_flag", false)
            }
        }
        editor.apply()
    }


internal fun CueRepository.isApiKeyEncryptedImpl() : Boolean =
        prefs.getBoolean("vlm_api_key_encrypted_flag", false) &&
            AesGcmKeyCodec.isEncryptedFormat(prefs.getString("vlm_api_key_enc", null))



internal fun CueRepository.buildDefaultSlots(projectId: Long, template: SceneTemplate) : List<ShotSlotEntity> {
        val specs: List<Triple<String, ShotType, String>> = when (template) {
            SceneTemplate.FOOD_EXPLORE -> listOf(
                Triple("门头与街道远景", ShotType.WIDE, "拍清楚店铺招牌与周边街道氛围（3~5秒）"),
                Triple("推门/入座转场", ShotType.TRANSITION, "推门或举杯遮挡移开，做进店视觉转场"),
                Triple("店内环境与座位", ShotType.MEDIUM, "交代装修风格、灯光与桌边取景"),
                Triple("菜品/饮品特写", ShotType.CLOSE_UP, "靠近拍纹理、拉丝或气泡，注意防抖"),
                Triple("现场真实评价口述", ShotType.TALKING, "随口说说味道、价格与推荐理由（5秒即可）")
            )

            SceneTemplate.CITY_TRAVEL -> listOf(
                Triple("抵达地标全景", ShotType.WIDE, "横移或固定 4 秒展示目的地开阔场景"),
                Triple("街头行走转场", ShotType.TRANSITION, "低角度脚步或路牌切过画面做转场"),
                Triple("沿途人物与互动", ShotType.INTERACTION, "拍同伴指路、打卡或自然交流瞬间"),
                Triple("城市风物小细节", ShotType.CLOSE_UP, "招牌、门票、光影树叶等局部特写"),
                Triple("旅途此刻感受口述", ShotType.TALKING, "录一句当时最想记住的心情或小插曲")
            )

            SceneTemplate.CAMPUS_EVENT -> listOf(
                Triple("场地全景氛围", ShotType.WIDE, "交代活动现场规模、舞台或海报背景"),
                Triple("准备/幕后花絮", ShotType.MEDIUM, "中景记录道具准备、候场或签到过程"),
                Triple("高光时刻特写", ShotType.CLOSE_UP, "聚焦手部操作、舞台细节或作品亮点"),
                Triple("伙伴欢呼互动", ShotType.INTERACTION, "拍下现场观众反应或同伴击掌瞬间"),
                Triple("活动感想场记", ShotType.TALKING, "口述一句今天最大的收获或有趣细节")
            )

            SceneTemplate.CUSTOM -> listOf(
                Triple("开篇环境建立", ShotType.WIDE, "用远景交代你在哪里、发生了什么"),
                Triple("动作衔接转场", ShotType.TRANSITION, "拍一段自然位移镜头承接下文"),
                Triple("核心主体中景", ShotType.MEDIUM, "稳定记录主角或关键事件过程"),
                Triple("关键细节特写", ShotType.CLOSE_UP, "靠近捕捉质感、文字或情绪细节"),
                Triple("个人观点口述", ShotType.TALKING, "补充一句真实想法，防止后期千篇一律")
            )
        }

        return specs.mapIndexed { index, (title, type, guidance) ->
            ShotSlotEntity(
                projectId = projectId,
                orderIndex = index,
                title = title,
                shotType = type.name,
                guidance = guidance,
                isCompleted = false
            )
        }
    }


internal suspend fun CueRepository.splitClipAtImpl(projectId: Long, clipId: Long, splitSourceMs: Long) : Long? {
        val clip = dao.getClip(clipId) ?: return null
        val safeStart = clip.trimStartMs.coerceIn(0L, (clip.durationMs - 500L).coerceAtLeast(0L))
        val safeEnd = (if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs)
            .coerceIn((safeStart + 500L).coerceAtMost(clip.durationMs), clip.durationMs)
        if (safeEnd - safeStart < 1000L) return null
        val splitPoint = splitSourceMs.coerceIn(safeStart + 500L, safeEnd - 500L)

        val allClips = dao.getClipsForProject(projectId).sortedBy { it.timelineOrder }
        val targetOrder = clip.timelineOrder
        val shifted = allClips.filter { it.id != clipId && it.timelineOrder > targetOrder }
            .map { it.copy(timelineOrder = it.timelineOrder + 1) }
        if (shifted.isNotEmpty()) {
            dao.updateClips(shifted)
        }

        val allCues = dao.getSubtitleCues(projectId).filter { it.clipId == clipId }
        val leftCues = allCues.filter { it.startMs < splitPoint }.map { cue ->
            cue.copy(endMs = cue.endMs.coerceAtMost(splitPoint))
        }.filter { it.endMs > it.startMs }
        val rightCues = allCues.filter { it.endMs > splitPoint }.map { cue ->
            cue.copy(id = 0L, startMs = cue.startMs.coerceAtLeast(splitPoint))
        }.filter { it.endMs > it.startMs }

        val firstSubtitleZh = leftCues.firstOrNull()?.textZh ?: clip.subtitleDraft
        val firstSubtitleEn = leftCues.firstOrNull()?.textEn ?: clip.subtitleEn
        val secondSubtitleZh = rightCues.firstOrNull()?.textZh ?: if (leftCues.isEmpty()) clip.subtitleDraft else ""
        val secondSubtitleEn = rightCues.firstOrNull()?.textEn ?: if (leftCues.isEmpty()) clip.subtitleEn else ""
        // 端侧声音高光点按原片时间轴存储：以分割点归属分配到左右片段，不重复、不丢失
        val audioHighlightState = SoundHighlightCodec.decode(clip.audioHighlightsJson)
        val leftAudioHighlightsJson = if (audioHighlightState.events.isEmpty()) {
            clip.audioHighlightsJson
        } else {
            SoundHighlightCodec.encode(audioHighlightState.copy(events = audioHighlightState.events.filter { it.midpointMs < splitPoint }))
        }
        val rightAudioHighlightsJson = if (audioHighlightState.events.isEmpty()) {
            clip.audioHighlightsJson
        } else {
            SoundHighlightCodec.encode(audioHighlightState.copy(events = audioHighlightState.events.filter { it.midpointMs >= splitPoint }))
        }

        dao.updateClip(
            clip.copy(
                trimEndMs = splitPoint,
                subtitleDraft = firstSubtitleZh,
                subtitleEn = firstSubtitleEn,
                audioHighlightsJson = leftAudioHighlightsJson
            )
        )

        val rightClipId = dao.insertClip(
            clip.copy(
                id = 0L,
                timelineOrder = targetOrder + 1,
                trimStartMs = splitPoint,
                trimEndMs = safeEnd,
                subtitleDraft = secondSubtitleZh,
                subtitleEn = secondSubtitleEn,
                voiceoverText = "",
                voiceoverPath = "",
                transitionType = ClipTransition.NONE.name,
                selectionReason = "${clip.selectionReason} · 分割后半段",
                audioHighlightsJson = rightAudioHighlightsJson,
                // 后半段继承的自动敏感框只覆盖前半段的采样结果：清空扫描记录，进入剪辑台时会重新按后半段抽帧扫描
                sensitiveScanJson = ""
            )
        )

        dao.clearSubtitleCuesForClip(clipId)
        if (leftCues.isNotEmpty()) {
            dao.insertSubtitleCues(leftCues.map { it.copy(id = 0L, projectId = projectId, clipId = clipId) })
        }
        if (rightCues.isNotEmpty()) {
            dao.insertSubtitleCues(rightCues.map { it.copy(id = 0L, projectId = projectId, clipId = rightClipId) })
        }

        val leftDurMs = splitPoint - safeStart
        val clipMotions = dao.getMotionOverlays(projectId).filter { it.clipId == clipId }
        clipMotions.filter { it.startOffsetMs >= leftDurMs }.forEach { m ->
            dao.deleteMotionOverlay(m.id)
            dao.insertMotionOverlay(
                m.copy(
                    id = 0L,
                    clipId = rightClipId,
                    startOffsetMs = (m.startOffsetMs - leftDurMs).coerceAtLeast(0L)
                )
            )
        }
        val clipSfx = dao.getSfxEvents(projectId).filter { it.clipId == clipId }
        clipSfx.filter { it.atOffsetMs >= leftDurMs }.forEach { s ->
            dao.deleteSfxEvent(s.id)
            dao.insertSfxEvent(
                s.copy(
                    id = 0L,
                    clipId = rightClipId,
                    atOffsetMs = (s.atOffsetMs - leftDurMs).coerceAtLeast(0L)
                )
            )
        }

        touchProject(projectId)
        return rightClipId
    }


internal suspend fun CueRepository.applyNarrativePlanImpl(
    projectId: Long,
    beats: List<NarrativeBeat>,
    facts: List<FactCheckDraft>,
    engineLabel: String
) {
    editFenceMutex.withLock {
        var guardsToDrop: List<Long> = emptyList()
        val now = System.currentTimeMillis()
        CueDatabase.getInstance(appContext).withTransaction {
            val existing = dao.getClipsForProject(projectId)
            val beatMap = beats.associateBy { it.clipId }
            val updated = existing.mapIndexed { idx, clip ->
                val beat = beatMap[clip.id]
                if (beat != null) {
                    val resolvedStart = beat.trimStartMs.coerceIn(0L, (clip.durationMs - 500L).coerceAtLeast(0L))
                    val rawEnd = if (beat.trimEndMs > 0L) beat.trimEndMs else clip.durationMs
                    val resolvedEnd = rawEnd.coerceIn((resolvedStart + 500L).coerceAtMost(clip.durationMs), clip.durationMs)
                    clip.copy(
                        timelineOrder = beat.orderIndex,
                        includeInEdit = beat.included,
                        selectionReason = beat.reason,
                        subtitleDraft = beat.subtitleDraft,
                        trimStartMs = resolvedStart,
                        trimEndMs = resolvedEnd
                    )
                } else {
                    clip.copy(timelineOrder = beats.size + idx)
                }
            }
            // 编排写入字幕文本属于用户触发的修改：递增字幕版本，令在途自动听写结果降级为可选建议。
            updated.forEachIndexed { idx, clip ->
                val old = existing[idx]
                if (old.subtitleDraft != clip.subtitleDraft || old.subtitleEn != clip.subtitleEn) {
                    editFenceStore.bumpSubtitleEdit(
                        projectId,
                        clip.id,
                        cleared = clip.subtitleDraft.isBlank() && clip.subtitleEn.isBlank()
                    )
                }
            }
            dao.updateClips(updated)
            val project = dao.getProject(projectId) ?: return@withTransaction

            // 任务卡 01：事实更新统一交给协调引擎——按证据保留确认/裁决，保留人工修正行与其它片段事实，
            // 并与跨片段账本联动。叙事编排草稿与当前全部片段/字幕的确定性抽取合并，避免丢掉字幕里的事实。
            if (facts.isNotEmpty()) {
                val clipsAfter = dao.getClipsForProject(projectId)
                val allCues = dao.getSubtitleCues(projectId)
                val autoDrafts = NarrativePlannerClient.extractFactsFromNotes(clipsAfter, allCues)
                val mergedDrafts = (facts + autoDrafts).distinctBy {
                    "${it.sourceType}:${it.category.name}:${it.sourceClipId ?: "-"}:${it.extractedValue.trim()}"
                }
                val outcome = reconcileFactsInTransaction(
                    projectId = projectId,
                    drafts = mergedDrafts,
                    scopeClipIds = null,
                    nowMs = now
                )
                guardsToDrop = outcome?.guardsToDrop.orEmpty()
                val latest = dao.getProject(projectId)
                if (latest != null) {
                    dao.updateProject(
                        latest.copy(
                            updatedAt = now,
                            lastPlanEngine = engineLabel
                        )
                    )
                }
            } else {
                // 没有新事实草稿时不清空既有事实（旧实现会整表清空，人工修正行与他人片段事实随之丢失）。
                val currentFacts = dao.getFactChecks(projectId)
                val clipsAfter = dao.getClipsForProject(projectId)
                val ledger = FactLedgerEngine.retainAdjudicationsFor(project.factLedgerJson, currentFacts, clipsAfter)
                dao.updateProject(
                    project.copy(
                        updatedAt = now,
                        lastPlanEngine = engineLabel,
                        factLedgerJson = ledger
                    )
                )
            }
        }
        if (guardsToDrop.isNotEmpty()) factManualGuardStore.removeIds(projectId, guardsToDrop)
    }
}


/**
 * 任务卡 01：在已开启的 Room 事务内重建事实核对清单（调用方负责 `withTransaction` 与 `editFenceMutex`）。
 * 返回协调结果（含保留 / 重置计数与需清理的人工修正守卫），供调用方在事务提交后清理守卫。
 */
internal suspend fun CueRepository.reconcileFactsInTransaction(
    projectId: Long,
    drafts: List<FactCheckDraft>,
    scopeClipIds: Set<Long>?,
    nowMs: Long
): com.cuelens.app.fact.FactReconcileOutcome? {
    val project = dao.getProject(projectId) ?: return null
    val clips = dao.getClipsForProject(projectId)
    val existing = dao.getFactChecks(projectId)
    val guards = factManualGuardStore.list(projectId)
    val outcome = com.cuelens.app.fact.FactReconciliationEngine.reconcile(
        projectId = projectId,
        existing = existing,
        drafts = drafts,
        clipIds = clips.map { it.id }.toSet(),
        manualGuards = guards,
        isDemoProject = project.isDemoData,
        scopeClipIds = scopeClipIds
    )
    dao.clearFactChecks(projectId)
    if (outcome.rows.isNotEmpty()) {
        dao.insertFactChecks(outcome.rows.map { it.copy(projectId = projectId) })
    }
    val ledger = FactLedgerEngine.retainAdjudicationsFor(project.factLedgerJson, outcome.rows, clips)
    dao.updateProject(project.copy(factLedgerJson = ledger, updatedAt = nowMs))
    return outcome
}


internal suspend fun CueRepository.replaceFactChecksImpl(projectId: Long, facts: List<FactCheckDraft>) {
    editFenceMutex.withLock {
        var guardsToDrop: List<Long> = emptyList()
        CueDatabase.getInstance(appContext).withTransaction {
            val outcome = reconcileFactsInTransaction(
                projectId = projectId,
                drafts = facts,
                scopeClipIds = null,
                nowMs = System.currentTimeMillis()
            )
            guardsToDrop = outcome?.guardsToDrop.orEmpty()
        }
        if (guardsToDrop.isNotEmpty()) factManualGuardStore.removeIds(projectId, guardsToDrop)
    }
}

