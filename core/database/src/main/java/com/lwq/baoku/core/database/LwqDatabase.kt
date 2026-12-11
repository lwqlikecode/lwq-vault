package com.lwq.baoku.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The single Room database of the app.
 *
 * No `fallbackToDestructiveMigration()` on purpose: losing the user's todos to a
 * version bump must be a conscious act, so every bump ships a Migration instead.
 */
@Database(
    entities = [TaskEntity::class, CorpusEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class LwqDatabase : RoomDatabase() {

    abstract fun taskDao(): TaskDao

    abstract fun corpusDao(): CorpusDao

    companion object {
        private const val NAME = "lwq-vault.db"

        /**
         * M7 (第 v2 版): adds the corpus table.
         *
         * Additive only — no existing table or column is touched, so a v1 database keeps
         * every task row exactly as it was. The column types and the two index names are
         * spelled the way Room generates them, because the schema JSON committed next to
         * `schemas/` is compared against this at build time; a mismatch is a build error,
         * not a silent runtime surprise.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `corpus` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`text` TEXT NOT NULL, " +
                        "`note` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "`deletedAt` INTEGER" +
                        ")",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_corpus_createdAt` ON `corpus` (`createdAt`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_corpus_deletedAt` ON `corpus` (`deletedAt`)",
                )
            }
        }

        @Volatile
        private var instance: LwqDatabase? = null

        /**
         * M5 (第 v3 版): adds `task.syncId` plus its unique index, for WebDAV sync.
         *
         * Two statements, both additive: `ADD COLUMN` keeps every existing row and the
         * column lands as NULL, which the index tolerates, so a database that has never
         * synced is still valid. No uuid is invented in SQL — each row is stamped by the
         * sync store on its first round, where a generator can be injected and tested.
         *
         * Column text and index name match what Room generates for
         * `TaskEntity.syncId` / `Index(value = [syncId], unique = true)`; the committed
         * schema JSON is compared against this at build time.
         *
         * Public on purpose: a JVM test can drive the two statements against a v2 database
         * it built itself and assert that every task row survives, which is the one claim
         * this migration has to keep and the one that is invisible in production until a
         * user upgrades.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `task` ADD COLUMN `syncId` TEXT")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_task_syncId` ON `task` (`syncId`)",
                )
            }
        }

        /**
         * Process-wide singleton. S6 replaces this with DI; until then every caller
         * goes through here so the app never opens two connections to one file.
         */
        fun get(context: Context): LwqDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LwqDatabase::class.java,
                    NAME,
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
    }
}
