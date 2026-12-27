package com.cuelens.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val templateName: String,
    val userIntent: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val lastPlanEngine: String = "尚未编排",
    val lastExportPath: String? = null,
    val narrativeStyle: String = "GUIDE",
    val bgmTrack: String = "CAFE_LOFI",
    val targetDurationSec: Int = 0,
    val colorLut: String = "ORIGINAL",
    val blurPasserbyFaces: Boolean = false,
    val aspectRatio: String = "ORIGINAL",
    val customBgmPath: String = "",
    val customBgmName: String = "",
    val customBgmBpm: Int = 0,
    val customBgmBeatsJson: String = "",
    val sharingScope: String = "PUBLIC",
    val activeVersionName: String = "主时间线",
    val firstExportedAt: Long = 0L,
    val subtitleStyle: String = "CLASSIC_DARK",
    val isDemoData: Boolean = false,
    /** 自动章节与小标题 JSON（[com.cuelens.app.edge.ChapterCodec]），空串表示尚未生成。 */
    val chaptersJson: String = "",
    /**
     * 多机位自动对齐状态 JSON（[com.cuelens.app.multicam.MulticamCodec]）：基准机位、各机位偏移 / 置信度 / 手动微调、
     * 机位偏好与手动指定机位区间，空串表示尚未对齐。
     */
    val multicamAlignJson: String = "",
    /**
     * 跨片段事实一致性账本的用户裁决 JSON（[com.cuelens.app.factledger.FactLedgerCodec]）：
     * 按内容派生稳定键记录「采信值 / 无法判断」，空串表示无任何跨片段裁决。
     */
    val factLedgerJson: String = ""
)

@Entity(
    tableName = "shot_slots",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class ShotSlotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val orderIndex: Int,
    val title: String,
    val shotType: String,
    val guidance: String,
    val isCompleted: Boolean = false
)

@Entity(
    tableName = "clips",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class ClipEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val slotId: Long? = null,
    val filePath: String,
    val durationMs: Long,
    val shotType: String,
    val sharpnessScore: Int,
    val exposureScore: Int,
    val stabilityScore: Int,
    val engineTag: String,
    val voiceNote: String = "",
    val locationHint: String = "",
    val capturedAt: Long = System.currentTimeMillis(),
    val timelineOrder: Int = 0,
    val includeInEdit: Boolean = true,
    val selectionReason: String = "待叙事编排",
    val subtitleDraft: String = "",
    val subtitleEn: String = "",
    val voiceoverText: String = "",
    val voiceoverPath: String = "",
    val thumbnailPath: String = "",
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val speed: Float = 1.0f,
    val transitionType: String = "NONE",
    val volumeGain: Float = 1.0f,
    val visualTags: String = "",
    val visualEmbedding: String = "",
    val bookmarksJson: String = "",
    val waveformJson: String = "",
    val exemptFaceCentersJson: String = "",
    val mediaSourceType: String = "CAMERA_VIDEO",
    val isAiStylized: Boolean = false,
    val userLocked: Boolean = false,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val vignette: Float = 0f,
    val rotationDeg: Int = 0,
    val mirrorHorizontal: Boolean = false,
    val scaleZoom: Float = 1f,
    val kenBurnsMode: String = "NONE",
    val audioFadeInMs: Long = 0L,
    val audioFadeOutMs: Long = 0L,
    val contributorTag: String = "主机位",
    val userShotType: String? = null,
    val userQualityLabel: String? = null,
    /**
     * 脱敏框 JSON（[com.cuelens.app.edge.ManualRedactionCodec]）：手动绘制、模板补框与敏感信息启发式自动框
     * （src=SENSITIVE_AUTO）共用，与自动路人脱敏并存。
     */
    val manualRedactRegionsJson: String = "",
    /** 端侧声音高光打点 JSON（[com.cuelens.app.highlight.SoundHighlightCodec]，启发式 DSP + 手动增删），空串表示尚未分析/打点。 */
    val audioHighlightsJson: String = "",
    /**
     * 端侧敏感信息启发式扫描记录 JSON（[com.cuelens.app.privacy.SensitiveRedactionRules.encodeScanInfo]），
     * 空串表示尚未扫描。自动生成的敏感脱敏框与手动 / 模板框共用 `manualRedactRegionsJson`（以 src=SENSITIVE_AUTO 区分）。
     */
    val sensitiveScanJson: String = ""
)

@Entity(
    tableName = "fact_checks",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class FactCheckEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val category: String,
    val label: String,
    val valueText: String,
    val verified: Boolean = false,
    val sourceClipId: Long? = null,
    val sourceType: String = "VOICE",
    /** 口述 vs 画面冲突/核对状态（[com.cuelens.app.fact.FactConflictState] 名称）；NONE 表示无画面核对依据。 */
    val conflictState: String = "NONE",
    /** 冲突时的口述原文（裁决切换与“双方原文”展示）。 */
    val conflictVoiceValue: String = "",
    /** 冲突 / 一致 / 需人工比对时的画面 OCR 原文（多条以 " ／ " 连接）。 */
    val conflictVisualValue: String = "",
    /** 画面 OCR 事实的来源片段 id（回看画面来源片段）。 */
    val conflictVisualClipId: Long? = null,
    /** 冲突 / 一致 / 需人工比对的规则可读说明。 */
    val conflictReason: String = ""
)

@Entity(
    tableName = "motion_overlays",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId"), Index("clipId")]
)
data class MotionOverlayEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val clipId: Long,
    val motionType: String,
    val title: String,
    val subtitle: String = "",
    val accentHex: String = "#2563EB",
    val startOffsetMs: Long = 150L,
    val durationMs: Long = 2200L
)

@Entity(tableName = "sfx_events",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId"), Index("clipId")]
)
data class SfxEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val clipId: Long,
    val sfxType: String,
    val atOffsetMs: Long = 100L,
    val volume: Float = 0.72f
)

@Entity(
    tableName = "subtitle_cues",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId"), Index("clipId")]
)
data class SubtitleCueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val clipId: Long,
    val startMs: Long,
    val endMs: Long,
    val textZh: String,
    val textEn: String = ""
)

@Entity(tableName = "telemetry_records")
data class TelemetryRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val timestampMs: Long = System.currentTimeMillis(),
    val taskType: String,
    val engineLabel: String,
    val rawVideoBytes: Long,
    val cloudPayloadBytes: Long,
    val edgeLatencyMs: Long,
    val cloudLatencyMs: Long,
    val toolStepsCount: Int,
    val note: String = ""
)

@Entity(
    tableName = "timeline_versions",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class TimelineVersionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val name: String,
    val audiencePreset: String = "PUBLIC_GUIDE",
    val narrativeStyle: String = "GUIDE",
    val bgmTrack: String = "CAFE_LOFI",
    val colorLut: String = "ORIGINAL",
    val aspectRatio: String = "ORIGINAL",
    val totalDurationMs: Long = 0L,
    val snapshotsJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis(),
    /** 版本依据摘要（口述立场多版本衍生：用了哪些口述评价 / 已核对事实、选段与编排、口径提示）；手动版本为空串。 */
    val basisSummary: String = "",
    /** 依据文案来源：`LOCAL_RULES`（端侧规则离线）或 `CLOUD:<模型名>`（云端优化，可回退）。 */
    val basisSource: String = "LOCAL_RULES",
    /** 端侧规则生成的依据基线：云端优化后可一键回退到此文案。 */
    val localBasisSummary: String = "",
    /** 立场衍生角色（[com.cuelens.app.stance.StanceVersionRole] 名称）；手动 / 旧版一材多剪版本为空串。 */
    val stanceRole: String = ""
)

/**
 * R11 · 补充素材扫描结果的受保护单次写入（Room DAO 与 JVM SQLite 测试共用同一份 SQL）：
 * 仅当目标素材仍属于该工程、源文件路径 / 裁剪 / 时长未变且现有脱敏框仍为期望值时更新两列，
 * 不触碰 includeInEdit、时间线顺序、豁免、字幕、关联或其它字段；影响 0 行表示素材已变化，旧结果不得落库。
 */
object ClipSensitiveScanSql {
    const val UPDATE_IF_UNCHANGED: String =
        "UPDATE clips SET manualRedactRegionsJson = :regionsJson, sensitiveScanJson = :scanJson " +
            "WHERE id = :clipId AND projectId = :projectId AND filePath = :filePath " +
            "AND trimStartMs = :trimStartMs AND trimEndMs = :trimEndMs AND durationMs = :durationMs " +
            "AND manualRedactRegionsJson = :expectedRegionsJson"

    /** 把命名占位符按 DAO 参数顺序替换为 `?`（仅 JVM SQLite 测试使用；与 Room 执行同一份 SQL 文本）。 */
    val UPDATE_IF_UNCHANGED_POSITIONAL: String
        get() = UPDATE_IF_UNCHANGED
            .replace(":regionsJson", "?")
            .replace(":scanJson", "?")
            .replace(":clipId", "?")
            .replace(":projectId", "?")
            .replace(":filePath", "?")
            .replace(":trimStartMs", "?")
            .replace(":trimEndMs", "?")
            .replace(":durationMs", "?")
            .replace(":expectedRegionsJson", "?")
}

@Dao
interface CueDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    suspend fun getAllProjectsOnce(): List<ProjectEntity>

    @Query("SELECT * FROM projects WHERE id = :projectId")
    fun observeProject(projectId: Long): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects WHERE id = :projectId")
    suspend fun getProject(projectId: Long): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: ProjectEntity): Long

    @Update
    suspend fun updateProject(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProject(projectId: Long)

    @Query("SELECT * FROM shot_slots WHERE projectId = :projectId ORDER BY orderIndex ASC")
    fun observeSlots(projectId: Long): Flow<List<ShotSlotEntity>>

    @Query("SELECT * FROM shot_slots WHERE projectId = :projectId ORDER BY orderIndex ASC")
    suspend fun getSlots(projectId: Long): List<ShotSlotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSlot(slot: ShotSlotEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSlots(slots: List<ShotSlotEntity>)

    @Query("DELETE FROM shot_slots WHERE projectId = :projectId")
    suspend fun clearSlots(projectId: Long)

    @Update
    suspend fun updateSlot(slot: ShotSlotEntity)

    @Query("SELECT * FROM clips WHERE projectId = :projectId ORDER BY timelineOrder ASC, capturedAt ASC")
    fun observeClipsForProject(projectId: Long): Flow<List<ClipEntity>>

    @Query("SELECT * FROM clips WHERE projectId = :projectId ORDER BY timelineOrder ASC, capturedAt ASC")
    suspend fun getClipsForProject(projectId: Long): List<ClipEntity>

    @Query("SELECT * FROM clips ORDER BY capturedAt DESC")
    fun observeAllClips(): Flow<List<ClipEntity>>

    @Query("SELECT * FROM clips ORDER BY capturedAt DESC")
    suspend fun getAllClipsOnce(): List<ClipEntity>

    @Query("SELECT * FROM clips WHERE id = :clipId")
    suspend fun getClip(clipId: Long): ClipEntity?

    /** 同一项目内按文件路径查重（任务卡 01：防止重复 Finalize 回调 / 连续点按后重复入库）。 */
    @Query("SELECT id FROM clips WHERE projectId = :projectId AND filePath = :filePath ORDER BY id ASC LIMIT 1")
    suspend fun findClipIdByFilePath(projectId: Long, filePath: String): Long?

    /**
     * 任务卡 01：后台分析按列更新，并同时校验素材归属项目。
     * 只改波形 / 视觉标签列，不会回写用户可编辑的场记、字幕、裁剪等字段；素材已删除或不属于该项目时影响 0 行。
     */
    @Query("UPDATE clips SET waveformJson = :waveformJson WHERE id = :clipId AND projectId = :projectId")
    suspend fun updateClipWaveformIfOwned(projectId: Long, clipId: Long, waveformJson: String): Int

    @Query("UPDATE clips SET visualTags = :tagsCsv, visualEmbedding = :embeddingCsv WHERE id = :clipId AND projectId = :projectId")
    suspend fun updateClipVisualSemanticsIfOwned(projectId: Long, clipId: Long, tagsCsv: String, embeddingCsv: String): Int

    /**
     * R11：受保护的扫描结果写入（只改脱敏框与扫描记录两列；素材归属 / 换源 / 裁剪 / 时长 / 现有脱敏框
     * 任一变化时影响 0 行）。SQL 见 [ClipSensitiveScanSql.UPDATE_IF_UNCHANGED]。
     */
    @Query(ClipSensitiveScanSql.UPDATE_IF_UNCHANGED)
    suspend fun updateClipSensitiveScanIfUnchanged(
        regionsJson: String,
        scanJson: String,
        clipId: Long,
        projectId: Long,
        filePath: String,
        trimStartMs: Long,
        trimEndMs: Long,
        durationMs: Long,
        expectedRegionsJson: String
    ): Int

    @Query("UPDATE clips SET waveformJson = :waveformJson WHERE id = :clipId")
    suspend fun updateClipWaveformById(clipId: Long, waveformJson: String): Int

    @Query("UPDATE clips SET visualTags = :tagsCsv, visualEmbedding = :embeddingCsv WHERE id = :clipId")
    suspend fun updateClipVisualSemanticsById(clipId: Long, tagsCsv: String, embeddingCsv: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertClip(clip: ClipEntity): Long

    @Update
    suspend fun updateClip(clip: ClipEntity)

    @Update
    suspend fun updateClips(clips: List<ClipEntity>)

    @Query("UPDATE clips SET timelineOrder = :order, includeInEdit = :included WHERE projectId = :projectId AND id = :clipId")
    suspend fun updateReshootPosition(projectId: Long, clipId: Long, order: Int, included: Boolean)

    @Query("DELETE FROM clips WHERE id = :clipId")
    suspend fun deleteClip(clipId: Long)

    @Query("SELECT * FROM fact_checks WHERE projectId = :projectId ORDER BY id ASC")
    fun observeFactChecks(projectId: Long): Flow<List<FactCheckEntity>>

    @Query("SELECT * FROM fact_checks WHERE projectId = :projectId ORDER BY id ASC")
    suspend fun getFactChecks(projectId: Long): List<FactCheckEntity>

    @Query("SELECT * FROM fact_checks WHERE id = :id")
    suspend fun getFactCheck(id: Long): FactCheckEntity?

    @Query("DELETE FROM fact_checks WHERE projectId = :projectId")
    suspend fun clearFactChecks(projectId: Long)

    /**
     * 任务卡 06：只删除本项目中用户明确选择「删掉无法支撑的断言」的**待核对**事实行（verified = 0）。
     * 已核对事实与其它项目的行不受影响；不新增表 / 列，不触碰任何媒体文件。
     */
    @Query("DELETE FROM fact_checks WHERE projectId = :projectId AND verified = 0 AND id IN (:factIds)")
    suspend fun deleteUnverifiedFactChecks(projectId: Long, factIds: List<Long>): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFactChecks(facts: List<FactCheckEntity>)

    @Update
    suspend fun updateFactCheck(fact: FactCheckEntity)

    @Query("SELECT * FROM motion_overlays WHERE projectId = :projectId ORDER BY id ASC")
    fun observeMotionOverlays(projectId: Long): Flow<List<MotionOverlayEntity>>

    @Query("SELECT * FROM motion_overlays WHERE projectId = :projectId ORDER BY id ASC")
    suspend fun getMotionOverlays(projectId: Long): List<MotionOverlayEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMotionOverlay(overlay: MotionOverlayEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMotionOverlays(overlays: List<MotionOverlayEntity>)

    @Query("DELETE FROM motion_overlays WHERE id = :id")
    suspend fun deleteMotionOverlay(id: Long)

    @Query("DELETE FROM motion_overlays WHERE projectId = :projectId")
    suspend fun clearMotionOverlays(projectId: Long)

    @Query("SELECT * FROM sfx_events WHERE projectId = :projectId ORDER BY id ASC")
    fun observeSfxEvents(projectId: Long): Flow<List<SfxEventEntity>>

    @Query("SELECT * FROM sfx_events WHERE projectId = :projectId ORDER BY id ASC")
    suspend fun getSfxEvents(projectId: Long): List<SfxEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSfxEvent(event: SfxEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSfxEvents(events: List<SfxEventEntity>)

    @Query("DELETE FROM sfx_events WHERE id = :id")
    suspend fun deleteSfxEvent(id: Long)

    @Query("DELETE FROM sfx_events WHERE projectId = :projectId")
    suspend fun clearSfxEvents(projectId: Long)

    @Query("SELECT * FROM telemetry_records ORDER BY timestampMs DESC")
    fun observeTelemetryRecords(): Flow<List<TelemetryRecordEntity>>

    @Query("SELECT * FROM telemetry_records ORDER BY timestampMs DESC")
    suspend fun getTelemetryRecords(): List<TelemetryRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTelemetryRecord(record: TelemetryRecordEntity): Long

    @Query("DELETE FROM telemetry_records")
    suspend fun clearTelemetryRecords()

    @Query("SELECT * FROM subtitle_cues WHERE projectId = :projectId ORDER BY clipId ASC, startMs ASC")
    fun observeSubtitleCues(projectId: Long): Flow<List<SubtitleCueEntity>>

    @Query("SELECT * FROM subtitle_cues WHERE projectId = :projectId ORDER BY clipId ASC, startMs ASC")
    suspend fun getSubtitleCues(projectId: Long): List<SubtitleCueEntity>

    @Query("SELECT * FROM subtitle_cues WHERE clipId = :clipId ORDER BY startMs ASC")
    suspend fun getSubtitleCuesForClip(clipId: Long): List<SubtitleCueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubtitleCues(cues: List<SubtitleCueEntity>)

    @Update
    suspend fun updateSubtitleCue(cue: SubtitleCueEntity)

    @Query("DELETE FROM subtitle_cues WHERE id = :id")
    suspend fun deleteSubtitleCue(id: Long)

    @Query("DELETE FROM subtitle_cues WHERE projectId = :projectId")
    suspend fun clearSubtitleCues(projectId: Long)

    @Query("DELETE FROM subtitle_cues WHERE clipId = :clipId")
    suspend fun clearSubtitleCuesForClip(clipId: Long)

    @Query("DELETE FROM subtitle_cues WHERE projectId = :projectId AND clipId = :clipId")
    suspend fun clearSubtitleCuesForClipInProject(projectId: Long, clipId: Long)

    @Query("SELECT * FROM timeline_versions WHERE projectId = :projectId ORDER BY createdAt DESC")
    fun observeTimelineVersions(projectId: Long): Flow<List<TimelineVersionEntity>>

    @Query("SELECT * FROM timeline_versions WHERE projectId = :projectId ORDER BY createdAt DESC")
    suspend fun getTimelineVersions(projectId: Long): List<TimelineVersionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTimelineVersion(version: TimelineVersionEntity): Long

    @Query("SELECT * FROM timeline_versions WHERE id = :id")
    suspend fun getTimelineVersion(id: Long): TimelineVersionEntity?

    @Update
    suspend fun updateTimelineVersion(version: TimelineVersionEntity)

    @Query("DELETE FROM timeline_versions WHERE id = :id")
    suspend fun deleteTimelineVersion(id: Long)
}

@Database(
    entities = [
        ProjectEntity::class,
        ShotSlotEntity::class,
        ClipEntity::class,
        FactCheckEntity::class,
        MotionOverlayEntity::class,
        SfxEventEntity::class,
        TelemetryRecordEntity::class,
        SubtitleCueEntity::class,
        TimelineVersionEntity::class
    ],
    version = 19,
    // v0.17.1（任务卡 11）：导出 v19 schema 到 android/app/schemas/，作为兼容基线与后续迁移测试依据（运行时无影响）。
    exportSchema = true
)
abstract class CueDatabase : RoomDatabase() {
    abstract fun cueDao(): CueDao

    companion object {
        @Volatile
        private var INSTANCE: CueDatabase? = null

        fun getInstance(context: Context): CueDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CueDatabase::class.java,
                    "cuelens_local.db"
                )
                    .addMigrations(*CueDatabaseMigrations.ALL)
                    .fallbackToDestructiveMigrationFrom(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
