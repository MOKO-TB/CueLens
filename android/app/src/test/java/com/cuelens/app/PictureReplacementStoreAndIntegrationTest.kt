package com.cuelens.app

import com.cuelens.app.audio.AudioGainProcessor
import com.cuelens.app.bundle.BundleEditState
import com.cuelens.app.bundle.BundleEditStateCodec
import com.cuelens.app.bundle.BundlePictureReplacement
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.bundle.ProjectBundleSnapshot
import com.cuelens.app.cloud.OverlayTimebase
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.InMemoryKeyValueStore
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.resolvePictureReplacementHistoryTarget
import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.prepublish.PrePublishCheckEngine
import com.cuelens.app.prepublish.PrePublishCheckInput
import com.cuelens.app.prepublish.PrePublishStatus
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementAssociation
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.PictureReplacementSemantics
import com.cuelens.app.replace.PictureReplacementStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 任务卡 07 · 持久化 / 撤销重做载荷 / 工程包往返 / 音频增益与叠层时间基回归。 */
class PictureReplacementStoreAndIntegrationTest {

    private fun clip(id: Long, path: String, durationMs: Long, trimEndMs: Long = 0L, include: Boolean = true, order: Int = 0) = ClipEntity(
        id = id, projectId = 1L, filePath = path, durationMs = durationMs,
        shotType = "MEDIUM", sharpnessScore = 80, exposureScore = 80, stabilityScore = 80, engineTag = "test",
        timelineOrder = order, includeInEdit = include, trimEndMs = trimEndMs,
        manualRedactRegionsJson = if (id == 1L) """[{"id":"mainmask","l":0.75,"t":0.7,"r":0.95,"b":0.85,"e":"MOSAIC","s":0,"en":0}]""" else """[{"id":"suppmask","l":0.05,"t":0.05,"r":0.28,"b":0.25,"e":"MOSAIC","s":0,"en":0}]""",
        sensitiveScanJson = """{"ts":1798287000000,"engine":"fixture","frames":3,"found":0,"auto":0,"elapsed":12,"noFrame":false}"""
    )

    private fun assoc(id: String = "replace-1-1-1000", mainId: Long = 1L, suppId: Long = 2L) = PictureReplacementAssociation(
        associationId = id, projectId = 1L, mainClipId = mainId,
        targetStartMs = 3_000L, targetEndMs = 5_000L, supplementClipId = suppId,
        sourceStartMs = 0L, sourceEndMs = 3_000L, fitMode = PictureFitMode.FIT,
        createdAtMs = 1_000L, updatedAtMs = 1_000L
    )

    @Test
    fun storePersistsAcrossReopenRemovesForDeletedClipAndToleratesCorruption() {
        val kv = InMemoryKeyValueStore()
        val store = PictureReplacementStore(kv)
        val a = assoc()
        val b = assoc(id = "replace-1-1-2000", suppId = 3L).copy(targetStartMs = 6_000L, targetEndMs = 8_000L)
        store.save(a)
        store.save(b)
        assertEquals(listOf("replace-1-1-1000", "replace-1-1-2000"), store.list(1L).map { it.associationId })

        // 杀进程后重进：新 store 读到同一份数据
        val reopened = PictureReplacementStore(kv.reopen())
        assertEquals(a, reopened.list(1L).first())
        // 更新同 id 不产生重复
        val updated = a.copy(fitMode = PictureFitMode.CROP, updatedAtMs = 2_000L)
        reopened.save(updated)
        assertEquals(2, reopened.list(1L).size)
        assertEquals(PictureFitMode.CROP, reopened.list(1L).first { it.associationId == a.associationId }.fitMode)

        // 被删片段作为主片或补充片：对应关联清理（只删关联记录）
        assertEquals(1, reopened.removeForClip(1L, 2L))
        assertEquals(listOf("replace-1-1-2000"), reopened.list(1L).map { it.associationId })
        reopened.clearProject(1L)
        assertTrue(reopened.list(1L).isEmpty())
        assertEquals(0, reopened.removeForClip(1L, 1L))

        // 损坏 JSON 安全降级为空，不抛异常
        val corrupt = PictureReplacementStore(InMemoryKeyValueStore(mapOf(PictureReplacementSemantics.KEY to "{not-json")))
        assertTrue(corrupt.list(1L).isEmpty())
        assertTrue(corrupt.all().isEmpty())
        // 原子替换（历史 / 导入）
        corrupt.replaceProject(1L, listOf(a, b))
        assertEquals(2, corrupt.list(1L).size)
        corrupt.replaceProject(1L, emptyList())
        assertTrue(corrupt.list(1L).isEmpty())
    }

    @Test
    fun undoRedoExtrasRestoreExactAssociationStatesForCreateRemoveAndReturnOriginal() {
        val a = assoc()
        val b = assoc(id = "replace-1-1-2000").copy(targetStartMs = 6_000L, targetEndMs = 8_000L)
        // step1 新建 a；step2 新建 b；step3 返回原画面移除 a
        val stepCreateA = TimelineStepExtras(pictureReplacementsBefore = emptyList(), pictureReplacementsAfter = listOf(a))
        val stepCreateB = TimelineStepExtras(pictureReplacementsBefore = listOf(a), pictureReplacementsAfter = listOf(a, b))
        val stepRemoveA = TimelineStepExtras(pictureReplacementsBefore = listOf(a, b), pictureReplacementsAfter = listOf(b))
        assertFalse(stepCreateA.isEmpty())
        assertTrue(stepCreateA.hasPictureReplacementState())

        // 三步全部生效：目标为最后一步 after = [b]（a 已返回原画面）
        assertEquals(listOf(b), resolvePictureReplacementHistoryTarget(listOf(stepCreateA, stepCreateB, stepRemoveA), emptyList()))
        // 撤销 step3（移除 a）：最近生效的图片步骤是 step2 → [a, b] 恢复
        assertEquals(listOf(a, b), resolvePictureReplacementHistoryTarget(listOf(stepCreateA, stepCreateB), listOf(stepRemoveA)))
        // 再撤销 step2：最近生效的图片步骤是 step1 → [a]
        assertEquals(listOf(a), resolvePictureReplacementHistoryTarget(listOf(stepCreateA), listOf(stepCreateB, stepRemoveA)))
        // 再撤销 step1：无生效图片步骤，取第一个被撤销步骤的 before = []
        assertEquals(emptyList<PictureReplacementAssociation>(), resolvePictureReplacementHistoryTarget(emptyList(), listOf(stepCreateA, stepCreateB, stepRemoveA)))
        // 重做 step1：生效步骤 [step1] → [a]；重做 step2 → [a,b]；重做 step3 → [b]
        assertEquals(listOf(a), resolvePictureReplacementHistoryTarget(listOf(stepCreateA), listOf(stepCreateB, stepRemoveA)))
        assertEquals(listOf(a, b), resolvePictureReplacementHistoryTarget(listOf(stepCreateA, stepCreateB), listOf(stepRemoveA)))
        assertEquals(listOf(b), resolvePictureReplacementHistoryTarget(listOf(stepCreateA, stepCreateB, stepRemoveA), emptyList()))
        // 完全不涉及换画面的普通步骤：返回 null（不改动现有存储，保持既有撤销 / 重做行为不变）
        val ordinary = TimelineStepExtras(createdClips = listOf(clip(9L, "/tmp/x.mp4", 1_000L)))
        assertNull(resolvePictureReplacementHistoryTarget(listOf(ordinary), emptyList()))
        assertNull(resolvePictureReplacementHistoryTarget(emptyList(), listOf(ordinary)))
        assertTrue(ordinary.isEmpty().not())
    }

    @Test
    fun projectBundleRoundTripRemapsIdsKeepsRelativePathsAndDegradesForLegacyClients() {
        val main = clip(1L, "/data/user/0/com.cuelens.app/files/demo_clips/demo_1_wide.mp4", 10_000L, order = 0)
        val supp = clip(2L, "/data/user/0/com.cuelens.app/files/demo_clips/demo_2_transition.mp4", 3_000L, include = false, order = 1)
        val assoc = assoc()
        val bundleEdit = BundleEditState(
            pictureReplacements = listOf(
                BundlePictureReplacement(
                    associationId = assoc.associationId, mainClipId = 1L, mainFilePathRel = main.filePath,
                    targetStartMs = 3_000L, targetEndMs = 5_000L, supplementClipId = 2L,
                    supplementFilePathRel = supp.filePath, sourceStartMs = 0L, sourceEndMs = 3_000L,
                    fitMode = "CROP", version = 1, createdAtMs = 1_000L, updatedAtMs = 1_000L
                )
            )
        )
        val project = ProjectEntity(id = 1L, title = "测试工程", templateName = "T", userIntent = "")
        val snapshot = ProjectBundleSnapshot(
            project = project, slots = emptyList(), clips = listOf(main, supp), factChecks = emptyList(),
            motionOverlays = emptyList(), sfxEvents = emptyList(), subtitleCues = emptyList(),
            timelineVersions = emptyList(), editState = bundleEdit
        )
        val json = ProjectBundleCodec.encodeSnapshot(snapshot)
        assertTrue(json.contains("editStateV1"))
        assertTrue(json.contains("pictureReplacements"))
        // 匿名化：包内不出现本机绝对路径
        assertFalse(json.contains("/data/user/0"))
        assertFalse(json.contains("com.cuelens.app/files"))
        val decoded = ProjectBundleCodec.decodeSnapshot(json)
        val pictures = decoded.editState!!.pictureReplacements
        assertEquals(1, pictures.size)
        assertEquals("demo_1_wide.mp4", pictures.single().mainFilePathRel)
        assertEquals("demo_2_transition.mp4", pictures.single().supplementFilePathRel)
        assertEquals("CROP", pictures.single().fitMode)
        assertEquals(3_000L, pictures.single().targetStartMs)

        // 导入重映射：按新 projectId / 新片段 id 重建关联，媒体路径由新 clip 提供；失效项交由引擎显式提示
        val remapped = ProjectBundleCodec.remapEditStateForImport(
            editState = decoded.editState,
            newProjectId = 7L,
            slotIdMap = emptyMap(),
            clipIdMap = mapOf(1L to 101L, 2L to 102L),
            resolvedPathByRelName = mapOf(
                "demo_1_wide.mp4" to "/new/files/demo_1_wide.mp4",
                "demo_2_transition.mp4" to "/new/files/demo_2_transition.mp4"
            )
        )!!
        val remappedAssoc = remapped.pictureReplacements.single()
        assertEquals(7L, remappedAssoc.projectId)
        assertEquals(101L, remappedAssoc.mainClipId)
        assertEquals(102L, remappedAssoc.supplementClipId)
        assertEquals(PictureFitMode.CROP, remappedAssoc.fitMode)
        assertEquals(3_000L, remappedAssoc.targetStartMs)
        assertEquals(5_000L, remappedAssoc.targetEndMs)
        assertTrue(remappedAssoc.associationId.startsWith("replace-7-101-"))
        // 新工程片段列表上解析：目标范围与画幅处理保持
        val newClips = listOf(main.copy(id = 101L, projectId = 7L), supp.copy(id = 102L, projectId = 7L))
        val resolved = PictureReplacementEngine.resolveAll(7L, newClips, listOf(remappedAssoc)).single()
        assertEquals(com.cuelens.app.replace.ReplacementStatus.VALID, resolved.status)
        assertEquals(PictureFitMode.CROP, resolved.supplementFitMode)

        // 旧客户端 / 旧工程包：没有 pictureReplacements 键 → 解码为空，不影响 01/02 原有扩展段
        val legacy = BundleEditStateCodec.decode(JSONObject().put("shotGoal", JSONObject()))
        assertNull(legacy)
        val decodedNoPicture = BundleEditStateCodec.decode(JSONObject().put("unknownFutureKey", "x"))
        assertNull(decodedNoPicture)
        // 旧客户端忽略未知键：只含 shotGoal 的 editState 解码后 pictureReplacements 为空
        val onlyGoal = JSONObject().put("slotGoal", "ignored")
        assertNull(BundleEditStateCodec.decode(onlyGoal))
        // 新工程包只带换画面段也可独立往返
        val encodedOnly = BundleEditStateCodec.encodeNormalized(bundleEdit, listOf(main, supp))!!
        val decodedOnly = BundleEditStateCodec.decode(encodedOnly)!!
        assertEquals(1, decodedOnly.pictureReplacements.size)
        assertNull(decodedOnly.shotGoal)
        assertNull(decodedOnly.pendingReshoot)
    }

    @Test
    fun prepublishPassesWhenNoReplacementOrAllValidAndGuardsInvalidMappings() {
        val project = ProjectEntity(id = 1L, title = "测试", templateName = "T", userIntent = "", sharingScope = "PRIVATE")
        val main = clip(1L, "/tmp/main.mp4", 10_000L, order = 0)
        val supp = clip(2L, "/tmp/supp.mp4", 3_000L, include = false, order = 1)
        val none = PrePublishCheckEngine.evaluate(PrePublishCheckInput(project = project, clips = listOf(main, supp)))
        val noneItem = none.items.first { it.id == PrePublishCheckEngine.RULE_PICTURE_REPLACEMENT }
        assertEquals(PrePublishStatus.PASS, noneItem.status)
        assertTrue(noneItem.reason.contains("未设置"))

        // 失效（目标越界）→ FAIL 并提示在剪辑台重选或移除
        val invalid = PictureReplacementEngine.resolveAll(1L, listOf(main.copy(trimEndMs = 4_000L), supp), listOf(assoc())).single()
        val invalidReport = PrePublishCheckEngine.evaluate(
            PrePublishCheckInput(project = project, clips = listOf(main.copy(trimEndMs = 4_000L), supp), pictureReplacements = listOf(invalid))
        )
        val invalidItem = invalidReport.items.first { it.id == PrePublishCheckEngine.RULE_PICTURE_REPLACEMENT }
        assertEquals(PrePublishStatus.FAIL, invalidItem.status)
        assertEquals(com.cuelens.app.prepublish.PrePublishAction.TIMELINE, invalidItem.action)
        assertTrue(invalidItem.details.any { it.contains("主片裁剪后") })
    }

    @Test
    fun audioGainMatchesPreviewClampAndHalfVolumeIsMinusSixDecibelsInPcm() {
        // 预览播放器：exoPlayer.volume = volumeGain.coerceIn(0f,1f)；导出端使用同一 clampGainForPlayback
        assertEquals(0f, AudioGainProcessor.clampGainForPlayback(0f))
        assertEquals(0.5f, AudioGainProcessor.clampGainForPlayback(0.5f))
        assertEquals(1f, AudioGainProcessor.clampGainForPlayback(1f))
        assertEquals(1f, AudioGainProcessor.clampGainForPlayback(1.5f))
        assertEquals(1f, AudioGainProcessor.clampGainForPlayback(Float.NaN))

        val pcm = shortArrayOf(1000, -1000, 32767, -32768, 0)
        assertEquals(listOf<Short>(500, -500, 16383, -16384, 0), AudioGainProcessor.applyGain16(pcm, 0.5f).toList())
        assertTrue(AudioGainProcessor.applyGain16(pcm, 0f).all { it.toInt() == 0 })
        assertEquals(pcm.toList(), AudioGainProcessor.applyGain16(pcm, 1f).toList())
        // >1 与播放器一致夹到 1，避免导出比预览更响或削顶
        assertEquals(pcm.toList(), AudioGainProcessor.applyGain16(pcm, 1.5f).toList())
        // 半音量对应约 -6.02 dB（20*log10(0.5)）
        val db = 20.0 * kotlin.math.log10(0.5)
        assertEquals(-6.02, db, 0.01)
    }

    @Test
    fun supplementSubtitleOverlayTimebaseMapsMainSpeedBackToSourceTime() {
        val cue = SubtitleCueEntity(id = 1L, projectId = 1L, clipId = 1L, startMs = 3_000L, endMs = 5_000L, textZh = "窗边这一排很适合自习")
        val cues = listOf(cue)
        // 补充画面区间全局 3.0–5.0s；主片 1×：3.5s 处映射到主片源 3.5s → 命中字幕
        assertEquals(3_500L, OverlayTimebase.sourceTimeMs(3_500_000L, 3_000L, 3_000L))
        assertEquals(0, OverlayTimebase.activeCueIndex(cues, 3_000L, 3_000L, 3_500_000L))
        // 主片 1.25× 变速：目标源 3–5s → 成片 2.4–4.0s；在成片 3.0s 处（补充画面局部 0.6s）应映射回主片源 3.75s
        assertEquals(3_750L, OverlayTimebase.sourceTimeMs(3_000_000L, 2_400L, 3_000L, speed = 1.25f))
        assertEquals(0, OverlayTimebase.activeCueIndex(cues, 3_000L, 2_400L, 3_000_000L, speed = 1.25f))
        // 1.25× 下成片 4.5s（补充片段实际已在 4.0s 结束；此处在主片源 5.625s）不再命中该句
        val after = OverlayTimebase.activeCueIndex(cues, 3_000L, 2_400L, 4_500_000L, speed = 1.25f)
        assertNull(after)
    }
}
