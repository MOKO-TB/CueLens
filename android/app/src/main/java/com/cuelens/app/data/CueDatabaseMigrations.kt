package com.cuelens.app.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Room 增量迁移注册表（保持 schema version = 19，避免升级时无条件清空用户历史工程）。
 */
object CueDatabaseMigrations {

    /**
     * 幂等加列：仅在 PRAGMA table_info 中不存在目标列时执行 ALTER TABLE。
     */
    fun addColumnIfMissing(
        db: SupportSQLiteDatabase,
        table: String,
        column: String,
        definition: String
    ) {
        val existing = mutableSetOf<String>()
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            if (nameIdx >= 0) {
                while (cursor.moveToNext()) {
                    existing += cursor.getString(nameIdx)
                }
            }
        }
        if (column !in existing) {
            db.execSQL("ALTER TABLE `$table` ADD COLUMN `$column` $definition")
        }
    }

    /**
     * v17 -> v18 增量迁移：无损补齐敏感信息扫描记录与多机位/章节字段。
     */
    val MIGRATION_17_18: Migration = object : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            addColumnIfMissing(db, "projects", "chaptersJson", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "projects", "multicamAlignJson", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "clips", "manualRedactRegionsJson", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "clips", "audioHighlightsJson", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "clips", "sensitiveScanJson", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "fact_checks", "conflictState", "TEXT NOT NULL DEFAULT 'NONE'")
            addColumnIfMissing(db, "fact_checks", "conflictVoiceValue", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "fact_checks", "conflictVisualValue", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "fact_checks", "conflictVisualClipId", "INTEGER")
            addColumnIfMissing(db, "fact_checks", "conflictReason", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "timeline_versions", "basisSummary", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "timeline_versions", "basisSource", "TEXT NOT NULL DEFAULT 'LOCAL_RULES'")
            addColumnIfMissing(db, "timeline_versions", "localBasisSummary", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "timeline_versions", "stanceRole", "TEXT NOT NULL DEFAULT ''")
        }
    }

    /**
     * v18 -> v19 增量迁移：无损补齐跨片段事实一致性账本的用户裁决字段。
     */
    val MIGRATION_18_19: Migration = object : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            addColumnIfMissing(db, "projects", "factLedgerJson", "TEXT NOT NULL DEFAULT ''")
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_17_18, MIGRATION_18_19)
}
