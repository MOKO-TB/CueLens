package com.cuelens.app.cloud

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.RightsAttributionReceipt
import com.cuelens.app.model.SharingScope

/**
 * 素材授权、隐私保护与 AI 辅助改动透明披露回执生成器（纯 Kotlin，支持 JVM 单测）。
 */
object RightsReceiptBuilder {

    fun buildReceipt(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        facts: List<FactCheckEntity>,
        motions: List<MotionOverlayEntity>,
        sfx: List<SfxEventEntity>,
        cues: List<SubtitleCueEntity>,
        aiDisclosureEnabled: Boolean
    ): RightsAttributionReceipt {
        val activeClips = clips.filter { it.includeInEdit }
        val scope = SharingScope.fromNameSafe(project.sharingScope)
        val originalCount = activeClips.count { it.mediaSourceType == "CAMERA_VIDEO" }
        val importedCount = activeClips.count { it.mediaSourceType == "GALLERY_VIDEO" }
        val photoMotionCount = activeClips.count { it.mediaSourceType == "PHOTO_MOTION" }
        val aiStylizedCount = activeClips.count { it.isAiStylized || it.mediaSourceType == "AI_STYLIZED" }

        val bgmLicense = when {
            project.customBgmPath.isNotBlank() ->
                "外部导入配乐「${project.customBgmName.ifBlank { "本地音频" }}」——公开发布前请确认音乐版权或商用授权"
            BgmTrack.fromNameSafe(project.bgmTrack) != BgmTrack.NONE ->
                "内置原创无版权合成配乐「${BgmTrack.fromNameSafe(project.bgmTrack).displayName}」——可安全用于校园/比赛及社交平台"
            else -> "未使用背景音乐（仅保留现场原声/合成短音效）"
        }

        val mods = buildList {
            if (cues.isNotEmpty() || activeClips.any { it.subtitleEn.isNotBlank() }) {
                add("AI 语音听写与中英双语字幕翻译（共 ${cues.size.coerceAtLeast(1)} 处）")
            }
            if (activeClips.any { it.voiceoverText.isNotBlank() }) {
                add("AI 旁白配音合成")
            }
            if (motions.isNotEmpty()) {
                add("参数化矢量动效卡片叠加（${motions.size} 张）")
            }
            if (sfx.isNotEmpty()) {
                add("端侧波形合成短音效（${sfx.size} 处）")
            }
            if (ColorLutPreset.fromNameSafe(project.colorLut) != ColorLutPreset.ORIGINAL) {
                add("3D Color LUT 电影感调色（${ColorLutPreset.fromNameSafe(project.colorLut).displayName}）")
            }
            if (activeClips.any { ClipTransition.fromNameSafe(it.transitionType) != ClipTransition.NONE }) {
                add("片段转场与时间线精剪重组")
            }
            if (photoMotionCount > 0) {
                add("静态照片 Ken Burns 动态运镜入轨（$photoMotionCount 段）")
            }
            if (aiStylizedCount > 0) {
                add("风格化创意定格画面生成（$aiStylizedCount 段，已标注改编属性）")
            }
            val peerClips = activeClips.filter { it.contributorTag.isNotBlank() && it.contributorTag != "主机位" }
            if (peerClips.isNotEmpty()) {
                val tags = peerClips.map { it.contributorTag }.distinct().joinToString("、")
                add("多机位协作共创：已并入来自「$tags」的 ${peerClips.size} 段素材，仅在受邀本地网络传递")
            }
            if (isEmpty()) {
                add("仅做无损基础裁剪与拼接")
            }
        }

        return RightsAttributionReceipt(
            projectTitle = project.title,
            sharingScope = scope,
            originalClipCount = originalCount,
            importedClipCount = importedCount,
            photoMotionCount = photoMotionCount,
            aiStylizedCount = aiStylizedCount,
            bgmLicenseNote = bgmLicense,
            aiModifications = mods,
            verifiedFactCount = facts.count { it.verified },
            totalFactCount = facts.size,
            passerbyBlurEnabled = project.blurPasserbyFaces,
            aiDisclosureEnabled = aiDisclosureEnabled
        )
    }

    fun formatShareableDisclosureText(receipt: RightsAttributionReceipt): String {
        return buildString {
            appendLine("【CueLens 随拍场记 · 素材权益与 AI 辅助声明】")
            appendLine("作品：${receipt.projectTitle}")
            appendLine("分享范围策略：${receipt.sharingScope.displayName}（${receipt.sharingScope.summary}）")
            appendLine(
                "素材构成：现场实拍 ${receipt.originalClipCount} 段 · 相册视频 ${receipt.importedClipCount} 段 · 照片运镜 ${receipt.photoMotionCount} 段 · 风格化定格 ${receipt.aiStylizedCount} 段"
            )
            appendLine("配乐版权：${receipt.bgmLicenseNote}")
            appendLine("隐私与真实性：路人脱敏=${if (receipt.passerbyBlurEnabled) "已开启" else "未开启"} · 事实核对=${receipt.verifiedFactCount}/${receipt.totalFactCount}")
            appendLine("AI 辅助处理项：${receipt.aiModifications.joinToString("；")}")
        }.trim()
    }
}
