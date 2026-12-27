package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.EditCommitStore
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import org.json.JSONObject
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

internal fun testMetrics(
    shotType: ShotType = ShotType.MEDIUM,
    sharpness: Int = 80,
    exposure: Int = 80,
    stability: Int = 80
): FrameMetrics = FrameMetrics(
    sharpnessScore = sharpness,
    exposureScore = exposure,
    stabilityScore = stability,
    inferredShotType = shotType,
    inferenceTimeMs = 4f,
    engineTag = "test-metrics"
)

internal fun testProject(
    id: Long,
    title: String = "测试项目$id",
    isDemoData: Boolean = false,
    factLedgerJson: String = ""
): ProjectEntity = ProjectEntity(
    id = id,
    title = title,
    templateName = "CUSTOM",
    userIntent = "任务卡 01 测试",
    isDemoData = isDemoData,
    factLedgerJson = factLedgerJson
)

internal fun testSlot(
    id: Long,
    projectId: Long,
    orderIndex: Int = 0,
    shotType: ShotType = ShotType.MEDIUM,
    title: String = "分镜$id",
    isCompleted: Boolean = false
): ShotSlotEntity = ShotSlotEntity(
    id = id,
    projectId = projectId,
    orderIndex = orderIndex,
    title = title,
    shotType = shotType.name,
    guidance = "测试引导",
    isCompleted = isCompleted
)

internal fun testClip(
    id: Long,
    projectId: Long,
    filePath: String = "/tmp/clip_${projectId}_$id.mp4",
    durationMs: Long = 5_000L,
    shotType: ShotType = ShotType.MEDIUM,
    voiceNote: String = "",
    subtitleDraft: String = "",
    subtitleEn: String = "",
    timelineOrder: Int = 0,
    includeInEdit: Boolean = true,
    userLocked: Boolean = false,
    slotId: Long? = null
): ClipEntity = ClipEntity(
    id = id,
    projectId = projectId,
    slotId = slotId,
    filePath = filePath,
    durationMs = durationMs,
    shotType = shotType.name,
    sharpnessScore = 80,
    exposureScore = 80,
    stabilityScore = 80,
    engineTag = "test",
    voiceNote = voiceNote,
    capturedAt = 1_000L + id,
    timelineOrder = timelineOrder,
    includeInEdit = includeInEdit,
    selectionReason = "测试",
    subtitleDraft = subtitleDraft,
    subtitleEn = subtitleEn,
    trimStartMs = 0L,
    trimEndMs = durationMs,
    userLocked = userLocked
)

/**
 * 纯内存 [EditCommitStore]：事务用快照 / 回滚模拟 Room `withTransaction`，并可注入任意写入步骤失败。
 * 同时用于验证「媒体探测在事务外」（probe 内读取 [inTransaction] 必须为 false）。
 */
internal class InMemoryEditCommitStore : EditCommitStore {

    val projects = LinkedHashMap<Long, ProjectEntity>()
    val clips = LinkedHashMap<Long, ClipEntity>()
    val slots = LinkedHashMap<Long, ShotSlotEntity>()
    val cues = mutableListOf<SubtitleCueEntity>()
    val facts = LinkedHashMap<Long, FactCheckEntity>()

    var failOn: String? = null
    var inTransaction: Boolean = false
        private set
    var transactionCount: Int = 0
    var insertClipCount: Int = 0
    var commitCount: Int = 0
    var rollbackCount: Int = 0

    private var nextClipId = 1L
    private var nextCueId = 1L
    private var nextFactId = 1L

    private data class Snapshot(
        val projects: Map<Long, ProjectEntity>,
        val clips: Map<Long, ClipEntity>,
        val slots: Map<Long, ShotSlotEntity>,
        val cues: List<SubtitleCueEntity>,
        val facts: Map<Long, FactCheckEntity>,
        val nextClipId: Long,
        val nextCueId: Long,
        val nextFactId: Long,
        val insertClipCount: Int
    )

    private fun snapshot() = Snapshot(
        projects = projects.toMap(),
        clips = clips.toMap(),
        slots = slots.toMap(),
        cues = cues.toList(),
        facts = facts.toMap(),
        nextClipId = nextClipId,
        nextCueId = nextCueId,
        nextFactId = nextFactId,
        insertClipCount = insertClipCount
    )

    private fun restore(s: Snapshot) {
        projects.clear(); projects.putAll(s.projects)
        clips.clear(); clips.putAll(s.clips)
        slots.clear(); slots.putAll(s.slots)
        cues.clear(); cues.addAll(s.cues)
        facts.clear(); facts.putAll(s.facts)
        nextClipId = s.nextClipId
        nextCueId = s.nextCueId
        nextFactId = s.nextFactId
        insertClipCount = s.insertClipCount
    }

    private fun maybeFail(op: String) {
        if (failOn == op) {
            failOn = null
            throw IllegalStateException("simulated_db_failure:$op")
        }
    }

    override suspend fun <T> transaction(block: suspend () -> T): T {
        check(!inTransaction) { "nested transaction" }
        val snap = snapshot()
        inTransaction = true
        transactionCount += 1
        try {
            val result = block()
            commitCount += 1
            return result
        } catch (t: Throwable) {
            restore(snap)
            rollbackCount += 1
            throw t
        } finally {
            inTransaction = false
        }
    }

    override suspend fun getProject(projectId: Long): ProjectEntity? = projects[projectId]

    override suspend fun getClip(clipId: Long): ClipEntity? = clips[clipId]

    override suspend fun getClips(projectId: Long): List<ClipEntity> =
        clips.values.filter { it.projectId == projectId }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id }))

    override suspend fun getSlots(projectId: Long): List<ShotSlotEntity> =
        slots.values.filter { it.projectId == projectId }.sortedWith(compareBy({ it.orderIndex }, { it.id }))

    override suspend fun getSubtitleCues(projectId: Long): List<SubtitleCueEntity> =
        cues.filter { it.projectId == projectId }.sortedWith(compareBy({ it.clipId }, { it.startMs }, { it.id }))

    override suspend fun getFactChecks(projectId: Long): List<FactCheckEntity> =
        facts.values.filter { it.projectId == projectId }.sortedBy { it.id }

    override suspend fun insertClip(clip: ClipEntity): Long {
        maybeFail("insertClip")
        check(!inTransaction || true)
        val id = if (clip.id > 0L) clip.id else nextClipId++
        if (id >= nextClipId) nextClipId = id + 1
        clips[id] = clip.copy(id = id)
        insertClipCount += 1
        return id
    }

    override suspend fun updateClip(clip: ClipEntity) {
        maybeFail("updateClip")
        if (clips.containsKey(clip.id)) clips[clip.id] = clip
    }

    override suspend fun updateClips(clips: List<ClipEntity>) {
        maybeFail("updateClips")
        clips.forEach { c -> if (this.clips.containsKey(c.id)) this.clips[c.id] = c }
    }

    override suspend fun updateSlot(slot: ShotSlotEntity) {
        maybeFail("updateSlot")
        if (slots.containsKey(slot.id)) slots[slot.id] = slot
    }

    override suspend fun deleteClip(clipId: Long) {
        maybeFail("deleteClip")
        clips.remove(clipId)
    }

    override suspend fun replaceSubtitleCuesForClip(projectId: Long, clipId: Long, cues: List<SubtitleCueEntity>) {
        maybeFail("replaceSubtitleCuesForClip")
        this.cues.removeAll { it.projectId == projectId && it.clipId == clipId }
        cues.filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }.forEach { cue ->
            this.cues += cue.copy(id = nextCueId++, projectId = projectId, clipId = clipId)
        }
    }

    override suspend fun replaceFactChecks(projectId: Long, rows: List<FactCheckEntity>) {
        maybeFail("replaceFactChecks")
        facts.entries.removeAll { it.value.projectId == projectId }
        rows.forEach { row ->
            val id = if (row.id > 0L) row.id else nextFactId++
            if (id >= nextFactId) nextFactId = id + 1
            facts[id] = row.copy(id = id, projectId = projectId)
        }
    }

    override suspend fun updateProjectLedgerAndTouch(projectId: Long, ledgerJson: String, nowMs: Long) {
        maybeFail("updateProjectLedgerAndTouch")
        val p = projects[projectId] ?: return
        projects[projectId] = p.copy(factLedgerJson = ledgerJson, updatedAt = nowMs)
    }

    override suspend fun touchProject(projectId: Long, nowMs: Long) {
        maybeFail("touchProject")
        val p = projects[projectId] ?: return
        projects[projectId] = p.copy(updatedAt = nowMs)
    }

    override suspend fun findClipIdByFilePath(projectId: Long, filePath: String): Long? =
        clips.values.filter { it.projectId == projectId && it.filePath == filePath }
            .minOfOrNull { it.id }

    override suspend fun updateClipWaveformIfOwned(projectId: Long, clipId: Long, waveformJson: String): Boolean {
        val clip = clips[clipId]?.takeIf { it.projectId == projectId } ?: return false
        clips[clipId] = clip.copy(waveformJson = waveformJson)
        return true
    }

    override suspend fun updateClipVisualSemanticsIfOwned(
        projectId: Long,
        clipId: Long,
        tagsCsv: String,
        embeddingCsv: String
    ): Boolean {
        val clip = clips[clipId]?.takeIf { it.projectId == projectId } ?: return false
        clips[clipId] = clip.copy(visualTags = tagsCsv, visualEmbedding = embeddingCsv)
        return true
    }

    /** 预留自增片段 id 空间，便于断言候选片段 id。 */
    fun reserveClipIdsUpTo(maxId: Long) {
        if (maxId >= nextClipId) nextClipId = maxId + 1
    }

    fun seedProject(project: ProjectEntity) = projects.put(project.id, project)

    fun seedSlot(slot: ShotSlotEntity) = slots.put(slot.id, slot)

    fun seedClip(clip: ClipEntity) {
        clips[clip.id] = clip
        if (clip.id >= nextClipId) nextClipId = clip.id + 1
    }

    fun seedCues(cues: List<SubtitleCueEntity>) {
        cues.forEach {
            this.cues += it.copy(id = if (it.id > 0L) it.id else nextCueId++)
            if (it.id >= nextCueId) nextCueId = it.id + 1
        }
    }

    fun seedFacts(facts: List<FactCheckEntity>) {
        facts.forEach {
            val id = if (it.id > 0L) it.id else nextFactId++
            this.facts[id] = it.copy(id = id)
            if (id >= nextFactId) nextFactId = id + 1
        }
    }
}

/**
 * 真实 SQLite（sqlite-jdbc，仅 JVM 单测）实现的 [EditCommitStore]：
 * 片段 / 事实用真实表 + `BEGIN/COMMIT/ROLLBACK`，用于验证生产编排在数据库级失败时的原子回滚。
 * 实体字段以 JSON 存在 data 列，主键 / 外键列（projectId、clipId、filePath）与字幕 / 事实行保持真实 SQL 行。
 */
internal class SqliteEditCommitStore : EditCommitStore, AutoCloseable {

    private val conn: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")

    var failOn: String? = null
    var inTransaction: Boolean = false
        private set
    var transactionCount: Int = 0
    var insertClipCount: Int = 0

    init {
        conn.createStatement().use { st ->
            st.execute("PRAGMA foreign_keys = ON")
            st.execute("CREATE TABLE projects (id INTEGER PRIMARY KEY, title TEXT NOT NULL DEFAULT '', isDemoData INTEGER NOT NULL DEFAULT 0, factLedgerJson TEXT NOT NULL DEFAULT '', updatedAt INTEGER NOT NULL DEFAULT 0, lastPlanEngine TEXT NOT NULL DEFAULT '')")
            st.execute("CREATE TABLE shot_slots (id INTEGER PRIMARY KEY, projectId INTEGER NOT NULL, orderIndex INTEGER NOT NULL DEFAULT 0, title TEXT NOT NULL DEFAULT '', shotType TEXT NOT NULL DEFAULT '', guidance TEXT NOT NULL DEFAULT '', isCompleted INTEGER NOT NULL DEFAULT 0)")
            st.execute("CREATE TABLE clips (id INTEGER PRIMARY KEY AUTOINCREMENT, projectId INTEGER NOT NULL, filePath TEXT NOT NULL, data TEXT NOT NULL)")
            st.execute("CREATE TABLE subtitle_cues (id INTEGER PRIMARY KEY AUTOINCREMENT, projectId INTEGER NOT NULL, clipId INTEGER NOT NULL, startMs INTEGER NOT NULL, endMs INTEGER NOT NULL, textZh TEXT NOT NULL, textEn TEXT NOT NULL DEFAULT '')")
            st.execute("CREATE TABLE fact_checks (id INTEGER PRIMARY KEY AUTOINCREMENT, projectId INTEGER NOT NULL, data TEXT NOT NULL)")
        }
    }

    private fun maybeFail(op: String) {
        if (failOn == op) {
            failOn = null
            throw IllegalStateException("simulated_sqlite_failure:$op")
        }
    }

    override suspend fun <T> transaction(block: suspend () -> T): T {
        check(!inTransaction) { "nested transaction" }
        inTransaction = true
        transactionCount += 1
        conn.autoCommit = false
        try {
            val result = block()
            conn.commit()
            return result
        } catch (t: Throwable) {
            runCatching { conn.rollback() }
            throw t
        } finally {
            runCatching { conn.autoCommit = true }
            inTransaction = false
        }
    }

    override suspend fun getProject(projectId: Long): ProjectEntity? =
        conn.prepareStatement("SELECT id, title, isDemoData, factLedgerJson, updatedAt, lastPlanEngine FROM projects WHERE id = ?").use { ps ->
            ps.setLong(1, projectId)
            ps.executeQuery().use { rs ->
                if (!rs.next()) null else ProjectEntity(
                    id = rs.getLong("id"),
                    title = rs.getString("title"),
                    templateName = "CUSTOM",
                    userIntent = "",
                    isDemoData = rs.getInt("isDemoData") != 0,
                    factLedgerJson = rs.getString("factLedgerJson"),
                    updatedAt = rs.getLong("updatedAt"),
                    lastPlanEngine = rs.getString("lastPlanEngine")
                )
            }
        }

    override suspend fun getClip(clipId: Long): ClipEntity? =
        conn.prepareStatement("SELECT id, projectId, data FROM clips WHERE id = ?").use { ps ->
            ps.setLong(1, clipId)
            ps.executeQuery().use { rs -> if (rs.next()) decodeClip(rs) else null }
        }

    private fun decodeClip(rs: ResultSet): ClipEntity {
        val id = rs.getLong("id")
        val projectId = rs.getLong("projectId")
        val o = JSONObject(rs.getString("data"))
        return ClipEntity(
            id = id,
            projectId = projectId,
            slotId = if (o.isNull("slotId")) null else o.optLong("slotId"),
            filePath = o.optString("filePath"),
            durationMs = o.optLong("durationMs"),
            shotType = o.optString("shotType"),
            sharpnessScore = o.optInt("sharpnessScore"),
            exposureScore = o.optInt("exposureScore"),
            stabilityScore = o.optInt("stabilityScore"),
            engineTag = o.optString("engineTag"),
            voiceNote = o.optString("voiceNote"),
            locationHint = o.optString("locationHint"),
            capturedAt = o.optLong("capturedAt"),
            timelineOrder = o.optInt("timelineOrder"),
            includeInEdit = o.optBoolean("includeInEdit", true),
            selectionReason = o.optString("selectionReason"),
            subtitleDraft = o.optString("subtitleDraft"),
            subtitleEn = o.optString("subtitleEn"),
            thumbnailPath = o.optString("thumbnailPath"),
            trimStartMs = o.optLong("trimStartMs"),
            trimEndMs = o.optLong("trimEndMs"),
            visualTags = o.optString("visualTags"),
            visualEmbedding = o.optString("visualEmbedding"),
            waveformJson = o.optString("waveformJson"),
            bookmarksJson = o.optString("bookmarksJson"),
            mediaSourceType = o.optString("mediaSourceType", "CAMERA_VIDEO"),
            userLocked = o.optBoolean("userLocked", false)
        )
    }

    private fun encodeClip(c: ClipEntity): String = JSONObject()
        .put("slotId", c.slotId ?: JSONObject.NULL)
        .put("filePath", c.filePath)
        .put("durationMs", c.durationMs)
        .put("shotType", c.shotType)
        .put("sharpnessScore", c.sharpnessScore)
        .put("exposureScore", c.exposureScore)
        .put("stabilityScore", c.stabilityScore)
        .put("engineTag", c.engineTag)
        .put("voiceNote", c.voiceNote)
        .put("locationHint", c.locationHint)
        .put("capturedAt", c.capturedAt)
        .put("timelineOrder", c.timelineOrder)
        .put("includeInEdit", c.includeInEdit)
        .put("selectionReason", c.selectionReason)
        .put("subtitleDraft", c.subtitleDraft)
        .put("subtitleEn", c.subtitleEn)
        .put("thumbnailPath", c.thumbnailPath)
        .put("trimStartMs", c.trimStartMs)
        .put("trimEndMs", c.trimEndMs)
        .put("visualTags", c.visualTags)
        .put("visualEmbedding", c.visualEmbedding)
        .put("waveformJson", c.waveformJson)
        .put("bookmarksJson", c.bookmarksJson)
        .put("mediaSourceType", c.mediaSourceType)
        .put("userLocked", c.userLocked)
        .toString()

    override suspend fun getClips(projectId: Long): List<ClipEntity> =
        conn.prepareStatement("SELECT id, projectId, data FROM clips WHERE projectId = ? ORDER BY id ASC").use { ps ->
            ps.setLong(1, projectId)
            ps.executeQuery().use { rs ->
                val out = mutableListOf<ClipEntity>()
                while (rs.next()) out += decodeClip(rs)
                out.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
            }
        }

    override suspend fun getSlots(projectId: Long): List<ShotSlotEntity> =
        conn.prepareStatement("SELECT id, projectId, orderIndex, title, shotType, guidance, isCompleted FROM shot_slots WHERE projectId = ? ORDER BY orderIndex ASC, id ASC").use { ps ->
            ps.setLong(1, projectId)
            ps.executeQuery().use { rs ->
                val out = mutableListOf<ShotSlotEntity>()
                while (rs.next()) {
                    out += ShotSlotEntity(
                        id = rs.getLong("id"),
                        projectId = rs.getLong("projectId"),
                        orderIndex = rs.getInt("orderIndex"),
                        title = rs.getString("title"),
                        shotType = rs.getString("shotType"),
                        guidance = rs.getString("guidance"),
                        isCompleted = rs.getInt("isCompleted") != 0
                    )
                }
                out
            }
        }

    override suspend fun getSubtitleCues(projectId: Long): List<SubtitleCueEntity> =
        conn.prepareStatement("SELECT id, projectId, clipId, startMs, endMs, textZh, textEn FROM subtitle_cues WHERE projectId = ? ORDER BY clipId ASC, startMs ASC, id ASC").use { ps ->
            ps.setLong(1, projectId)
            ps.executeQuery().use { rs ->
                val out = mutableListOf<SubtitleCueEntity>()
                while (rs.next()) {
                    out += SubtitleCueEntity(
                        id = rs.getLong("id"),
                        projectId = rs.getLong("projectId"),
                        clipId = rs.getLong("clipId"),
                        startMs = rs.getLong("startMs"),
                        endMs = rs.getLong("endMs"),
                        textZh = rs.getString("textZh"),
                        textEn = rs.getString("textEn")
                    )
                }
                out
            }
        }

    override suspend fun getFactChecks(projectId: Long): List<FactCheckEntity> =
        conn.prepareStatement("SELECT id, projectId, data FROM fact_checks WHERE projectId = ? ORDER BY id ASC").use { ps ->
            ps.setLong(1, projectId)
            ps.executeQuery().use { rs ->
                val out = mutableListOf<FactCheckEntity>()
                while (rs.next()) {
                    val o = JSONObject(rs.getString("data"))
                    out += FactCheckEntity(
                        id = rs.getLong("id"),
                        projectId = rs.getLong("projectId"),
                        category = o.optString("category"),
                        label = o.optString("label"),
                        valueText = o.optString("valueText"),
                        verified = o.optBoolean("verified", false),
                        sourceClipId = if (o.isNull("sourceClipId")) null else o.optLong("sourceClipId"),
                        sourceType = o.optString("sourceType", "VOICE"),
                        conflictState = o.optString("conflictState", "NONE"),
                        conflictVoiceValue = o.optString("conflictVoiceValue"),
                        conflictVisualValue = o.optString("conflictVisualValue"),
                        conflictVisualClipId = if (o.isNull("conflictVisualClipId")) null else o.optLong("conflictVisualClipId"),
                        conflictReason = o.optString("conflictReason")
                    )
                }
                out
            }
        }

    private fun encodeFact(f: FactCheckEntity): String = JSONObject()
        .put("category", f.category)
        .put("label", f.label)
        .put("valueText", f.valueText)
        .put("verified", f.verified)
        .put("sourceClipId", f.sourceClipId ?: JSONObject.NULL)
        .put("sourceType", f.sourceType)
        .put("conflictState", f.conflictState)
        .put("conflictVoiceValue", f.conflictVoiceValue)
        .put("conflictVisualValue", f.conflictVisualValue)
        .put("conflictVisualClipId", f.conflictVisualClipId ?: JSONObject.NULL)
        .put("conflictReason", f.conflictReason)
        .toString()

    override suspend fun insertClip(clip: ClipEntity): Long {
        maybeFail("insertClip")
        // 显式 id（> 0）用于撤销后「重做」按原 id 重建新建片段；与 Room autoGenerate 主键在 id != 0 时的行为一致。
        if (clip.id > 0L) {
            conn.prepareStatement("INSERT INTO clips(id, projectId, filePath, data) VALUES(?, ?, ?, ?)").use { ps ->
                ps.setLong(1, clip.id)
                ps.setLong(2, clip.projectId)
                ps.setString(3, clip.filePath)
                ps.setString(4, encodeClip(clip))
                ps.executeUpdate()
                insertClipCount += 1
                return clip.id
            }
        }
        conn.prepareStatement("INSERT INTO clips(projectId, filePath, data) VALUES(?, ?, ?)", java.sql.Statement.RETURN_GENERATED_KEYS).use { ps ->
            ps.setLong(1, clip.projectId)
            ps.setString(2, clip.filePath)
            ps.setString(3, encodeClip(clip))
            ps.executeUpdate()
            insertClipCount += 1
            ps.generatedKeys.use { rs ->
                rs.next()
                return rs.getLong(1)
            }
        }
    }

    override suspend fun deleteClip(clipId: Long) {
        maybeFail("deleteClip")
        conn.prepareStatement("DELETE FROM clips WHERE id = ?").use { ps ->
            ps.setLong(1, clipId)
            ps.executeUpdate()
        }
    }

    override suspend fun updateClip(clip: ClipEntity) {
        maybeFail("updateClip")
        conn.prepareStatement("UPDATE clips SET filePath = ?, data = ? WHERE id = ? AND projectId = ?").use { ps ->
            ps.setString(1, clip.filePath)
            ps.setString(2, encodeClip(clip))
            ps.setLong(3, clip.id)
            ps.setLong(4, clip.projectId)
            ps.executeUpdate()
        }
    }

    override suspend fun updateClips(clips: List<ClipEntity>) {
        maybeFail("updateClips")
        clips.forEach { updateClip(it) }
    }

    override suspend fun updateSlot(slot: ShotSlotEntity) {
        maybeFail("updateSlot")
        conn.prepareStatement("UPDATE shot_slots SET isCompleted = ? WHERE id = ? AND projectId = ?").use { ps ->
            ps.setInt(1, if (slot.isCompleted) 1 else 0)
            ps.setLong(2, slot.id)
            ps.setLong(3, slot.projectId)
            ps.executeUpdate()
        }
    }

    override suspend fun replaceSubtitleCuesForClip(projectId: Long, clipId: Long, cues: List<SubtitleCueEntity>) {
        maybeFail("replaceSubtitleCuesForClip")
        conn.prepareStatement("DELETE FROM subtitle_cues WHERE projectId = ? AND clipId = ?").use { ps ->
            ps.setLong(1, projectId)
            ps.setLong(2, clipId)
            ps.executeUpdate()
        }
        val valid = cues.filter { it.textZh.isNotBlank() || it.textEn.isNotBlank() }
        if (valid.isNotEmpty()) {
            conn.prepareStatement("INSERT INTO subtitle_cues(projectId, clipId, startMs, endMs, textZh, textEn) VALUES(?, ?, ?, ?, ?, ?)").use { ps ->
                valid.forEach { cue ->
                    ps.setLong(1, projectId)
                    ps.setLong(2, clipId)
                    ps.setLong(3, cue.startMs)
                    ps.setLong(4, cue.endMs)
                    ps.setString(5, cue.textZh)
                    ps.setString(6, cue.textEn)
                    ps.addBatch()
                }
                ps.executeBatch()
            }
        }
    }

    override suspend fun replaceFactChecks(projectId: Long, rows: List<FactCheckEntity>) {
        maybeFail("replaceFactChecks")
        conn.prepareStatement("DELETE FROM fact_checks WHERE projectId = ?").use { ps ->
            ps.setLong(1, projectId)
            ps.executeUpdate()
        }
        if (rows.isNotEmpty()) {
            conn.prepareStatement("INSERT INTO fact_checks(id, projectId, data) VALUES(?, ?, ?)").use { ps ->
                rows.forEach { row ->
                    val existingId = row.id
                    if (existingId > 0L) {
                        ps.setLong(1, existingId)
                        ps.setLong(2, projectId)
                        ps.setString(3, encodeFact(row))
                        ps.addBatch()
                    }
                }
                ps.executeBatch()
            }
            val newRows = rows.filter { it.id <= 0L }
            if (newRows.isNotEmpty()) {
                conn.prepareStatement("INSERT INTO fact_checks(projectId, data) VALUES(?, ?)").use { ps ->
                    newRows.forEach { row ->
                        ps.setLong(1, projectId)
                        ps.setString(2, encodeFact(row))
                        ps.addBatch()
                    }
                    ps.executeBatch()
                }
            }
        }
    }

    override suspend fun updateProjectLedgerAndTouch(projectId: Long, ledgerJson: String, nowMs: Long) {
        maybeFail("updateProjectLedgerAndTouch")
        conn.prepareStatement("UPDATE projects SET factLedgerJson = ?, updatedAt = ? WHERE id = ?").use { ps ->
            ps.setString(1, ledgerJson)
            ps.setLong(2, nowMs)
            ps.setLong(3, projectId)
            ps.executeUpdate()
        }
    }

    override suspend fun touchProject(projectId: Long, nowMs: Long) {
        maybeFail("touchProject")
        conn.prepareStatement("UPDATE projects SET updatedAt = ? WHERE id = ?").use { ps ->
            ps.setLong(1, nowMs)
            ps.setLong(2, projectId)
            ps.executeUpdate()
        }
    }

    override suspend fun findClipIdByFilePath(projectId: Long, filePath: String): Long? =
        conn.prepareStatement("SELECT id FROM clips WHERE projectId = ? AND filePath = ? ORDER BY id ASC LIMIT 1").use { ps ->
            ps.setLong(1, projectId)
            ps.setString(2, filePath)
            ps.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else null }
        }

    override suspend fun updateClipWaveformIfOwned(projectId: Long, clipId: Long, waveformJson: String): Boolean {
        val clip = getClip(clipId)?.takeIf { it.projectId == projectId } ?: return false
        conn.prepareStatement("UPDATE clips SET data = ? WHERE id = ? AND projectId = ?").use { ps ->
            ps.setString(1, encodeClip(clip.copy(waveformJson = waveformJson)))
            ps.setLong(2, clipId)
            ps.setLong(3, projectId)
            return ps.executeUpdate() > 0
        }
    }

    override suspend fun updateClipVisualSemanticsIfOwned(
        projectId: Long,
        clipId: Long,
        tagsCsv: String,
        embeddingCsv: String
    ): Boolean {
        val clip = getClip(clipId)?.takeIf { it.projectId == projectId } ?: return false
        conn.prepareStatement("UPDATE clips SET data = ? WHERE id = ? AND projectId = ?").use { ps ->
            ps.setString(1, encodeClip(clip.copy(visualTags = tagsCsv, visualEmbedding = embeddingCsv)))
            ps.setLong(2, clipId)
            ps.setLong(3, projectId)
            return ps.executeUpdate() > 0
        }
    }

    override fun close() {
        runCatching { conn.close() }
    }

    fun seedProject(project: ProjectEntity, lastPlanEngine: String = "尚未编排") {
        conn.prepareStatement("INSERT INTO projects(id, title, isDemoData, factLedgerJson, updatedAt, lastPlanEngine) VALUES(?, ?, ?, ?, ?, ?)").use { ps ->
            ps.setLong(1, project.id)
            ps.setString(2, project.title)
            ps.setInt(3, if (project.isDemoData) 1 else 0)
            ps.setString(4, project.factLedgerJson)
            ps.setLong(5, project.updatedAt)
            ps.setString(6, lastPlanEngine)
            ps.executeUpdate()
        }
    }

    fun seedSlot(slot: ShotSlotEntity) {
        conn.prepareStatement("INSERT INTO shot_slots(id, projectId, orderIndex, title, shotType, guidance, isCompleted) VALUES(?, ?, ?, ?, ?, ?, ?)").use { ps ->
            ps.setLong(1, slot.id)
            ps.setLong(2, slot.projectId)
            ps.setInt(3, slot.orderIndex)
            ps.setString(4, slot.title)
            ps.setString(5, slot.shotType)
            ps.setString(6, slot.guidance)
            ps.setInt(7, if (slot.isCompleted) 1 else 0)
            ps.executeUpdate()
        }
    }

    fun seedClip(clip: ClipEntity) {
        conn.prepareStatement("INSERT INTO clips(id, projectId, filePath, data) VALUES(?, ?, ?, ?)").use { ps ->
            ps.setLong(1, clip.id)
            ps.setLong(2, clip.projectId)
            ps.setString(3, clip.filePath)
            ps.setString(4, encodeClip(clip))
            ps.executeUpdate()
        }
    }

    fun seedFact(fact: FactCheckEntity) {
        conn.prepareStatement("INSERT INTO fact_checks(id, projectId, data) VALUES(?, ?, ?)").use { ps ->
            ps.setLong(1, fact.id)
            ps.setLong(2, fact.projectId)
            ps.setString(3, encodeFact(fact))
            ps.executeUpdate()
        }
    }

    fun seedCues(cues: List<SubtitleCueEntity>) {
        if (cues.isEmpty()) return
        conn.prepareStatement("INSERT INTO subtitle_cues(projectId, clipId, startMs, endMs, textZh, textEn) VALUES(?, ?, ?, ?, ?, ?)").use { ps ->
            cues.forEach { cue ->
                ps.setLong(1, cue.projectId)
                ps.setLong(2, cue.clipId)
                ps.setLong(3, cue.startMs)
                ps.setLong(4, cue.endMs)
                ps.setString(5, cue.textZh)
                ps.setString(6, cue.textEn)
                ps.addBatch()
            }
            ps.executeBatch()
        }
    }

    fun countRows(table: String): Int =
        conn.createStatement().use { st -> st.executeQuery("SELECT COUNT(*) FROM $table").use { rs -> rs.next(); rs.getInt(1) } }

    fun slotCompleted(slotId: Long): Boolean =
        conn.prepareStatement("SELECT isCompleted FROM shot_slots WHERE id = ?").use { ps ->
            ps.setLong(1, slotId)
            ps.executeQuery().use { rs -> rs.next() && rs.getInt(1) != 0 }
        }
}
