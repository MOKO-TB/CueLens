package com.cuelens.app.audio

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ShotType

/**
 * 端侧基础降噪(DSP) 的适用范围判定（纯 Kotlin 规则，可 JVM 单测）：
 * 仅对含人声 / 口述的片段（口述场记、字幕文本、口述镜头或带配音）启用，
 * 纯环境声 / 空镜片段保持原样，避免对非人声素材误加门限。
 */
object VoiceEnhancePolicy {

    /** 与界面一致的名称：端侧基础降噪(DSP)。 */
    const val DISPLAY_NAME = VoiceEnhanceDsp.DISPLAY_NAME

    fun hasSpeech(
        voiceNote: String,
        subtitleDraft: String,
        shotType: String,
        voiceoverPath: String
    ): Boolean = voiceNote.isNotBlank() ||
        subtitleDraft.isNotBlank() ||
        shotType == ShotType.TALKING.name ||
        voiceoverPath.isNotBlank()

    fun clipHasSpeech(clip: ClipEntity): Boolean = hasSpeech(
        voiceNote = clip.voiceNote,
        subtitleDraft = clip.subtitleDraft,
        shotType = clip.shotType,
        voiceoverPath = clip.voiceoverPath
    )

    /** 导出时是否对片段原声挂载 DSP：总开关开启、片段未静音、且片段含人声 / 口述。 */
    fun shouldEnhanceOriginalAudio(clip: ClipEntity, switchOn: Boolean): Boolean =
        switchOn && clip.volumeGain > 0.02f && clipHasSpeech(clip)
}
