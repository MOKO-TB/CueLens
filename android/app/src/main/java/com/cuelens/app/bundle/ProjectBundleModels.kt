package com.cuelens.app.bundle

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.preset.RecipePreset

data class BundleTableCounts(
    val slots: Int = 0,
    val clips: Int = 0,
    val factChecks: Int = 0,
    val motionOverlays: Int = 0,
    val sfxEvents: Int = 0,
    val subtitleCues: Int = 0,
    val timelineVersions: Int = 0
)

data class BundleManifest(
    val formatVersion: Int = ProjectBundleCodec.FORMAT_VERSION,
    val dbSchemaVersion: Int = 18,
    val exportedAtMs: Long,
    val projectTitle: String,
    val dataSha256: String,
    val counts: BundleTableCounts,
    val includedMediaCount: Int = 0
)

/**
 * 单个工程的完整 8 表便携快照。
 */
data class ProjectBundleSnapshot(
    val project: ProjectEntity,
    val slots: List<ShotSlotEntity>,
    val clips: List<ClipEntity>,
    val factChecks: List<FactCheckEntity>,
    val motionOverlays: List<MotionOverlayEntity>,
    val sfxEvents: List<SfxEventEntity>,
    val subtitleCues: List<SubtitleCueEntity>,
    val timelineVersions: List<TimelineVersionEntity>,
    val recipePresets: List<RecipePreset> = emptyList()
)

data class BundleExportResult(
    val filePath: String,
    val byteSize: Long,
    val manifest: BundleManifest
)

data class BundleImportResult(
    val newProjectId: Long,
    val projectTitle: String,
    val counts: BundleTableCounts,
    val restoredMediaCount: Int,
    val missingMediaCount: Int
)
