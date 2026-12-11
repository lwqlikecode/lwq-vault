package com.lwq.baoku.core.data

import android.content.Context
import android.database.Cursor
import android.database.SQLException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.lwq.baoku.core.database.LwqDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The v2 → v3 upgrade, driven on a database this test builds with the v2 statements Room
 * generated (the committed `schemas/.../2.json`).
 *
 * The migration is the one change in this feature that cannot be undone and that no user sees
 * until it has already run, so the assertions are about what it must *not* do: drop a task row,
 * drop a tombstone, touch the corpus table, or require a value for `syncId`.
 *
 * Room's own migration test helper needs the schema of the *target* version, which only exists
 * after a build has exported it; until then this test drives [LwqDatabase.MIGRATION_2_3]
 * directly against a real SQLite database. The end-to-end "Room opens a v2 file" path is
 * covered once the build has produced `schemas/.../3.json`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskSyncMigrationV2ToV3Test {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val helpers = ArrayList<SupportSQLiteOpenHelper>()

    @After
    fun tearDown() {
        helpers.forEach { it.close() }
        helpers.clear()
        context.deleteDatabase(NAME)
    }

    @Test
    fun addsANullableSyncIdAndKeepsEveryTaskRow() {
        val db = openV2Database()
        db.execSQL(
            """
            INSERT INTO task (title, notes, dueAt, allDay, importance, reminderAt, rrule, doneAt,
                              sortOrder, createdAt, updatedAt, updatedBy, deletedAt)
            VALUES ('open task', 'notes', 1700000060000, 0, 2, 1700000030000, 'FREQ=DAILY',
                    NULL, 1024, 1699999940000, 1699999990000, 'device-b', NULL)
            """,
        )
        db.execSQL(
            """
            INSERT INTO task (title, notes, dueAt, allDay, importance, reminderAt, rrule, doneAt,
                              sortOrder, createdAt, updatedAt, updatedBy, deletedAt)
            VALUES ('finished task', '', NULL, 1, 0, NULL, NULL,
                    1700000050000, 2048, 1699999940000, 1700000050000, 'local', NULL)
            """,
        )
        db.execSQL(
            """
            INSERT INTO task (title, notes, dueAt, allDay, importance, reminderAt, rrule, doneAt,
                              sortOrder, createdAt, updatedAt, updatedBy, deletedAt)
            VALUES ('tombstone', 'gone', NULL, 0, 0, NULL, NULL,
                    NULL, 3072, 1699999940000, 1700000080000, 'local', 1700000080000)
            """,
        )
        val before = taskRows(db)

        LwqDatabase.MIGRATION_2_3.migrate(db)

        assertEquals(
            "every column of every row, tombstones included, survives the upgrade",
            before,
            taskRows(db),
        )
        val ids = db.query("SELECT syncId FROM task").use { cursor ->
            val values = ArrayList<Boolean>()
            while (cursor.moveToNext()) {
                values += cursor.isNull(0)
            }
            values
        }
        assertEquals(
            "the migration invents no identity: the sync store stamps rows on their first round",
            listOf(true, true, true),
            ids,
        )
        val column = taskInfo(db).single { it.name == "syncId" }
        assertEquals("TEXT", column.type)
        assertTrue("an existing database that never synced has no value to put here", !column.notNull)
    }

    @Test
    fun keepsTheCorpusTableUntouched() {
        val db = openV2Database()
        db.execSQL(
            "INSERT INTO corpus (text, note, createdAt, updatedAt, deletedAt) " +
                "VALUES ('a thought', 'about it', 1699999940000, 1699999950000, NULL)",
        )
        db.execSQL(
            "INSERT INTO corpus (text, note, createdAt, updatedAt, deletedAt) " +
                "VALUES ('a deleted thought', '', 1699999940000, 1699999960000, 1699999960000)",
        )
        val before = corpusRows(db)

        LwqDatabase.MIGRATION_2_3.migrate(db)

        assertEquals("sync is scoped to the task table", before, corpusRows(db))
        assertEquals(2, corpusRows(db).size)
    }

    @Test
    fun createsAUniqueIndexOnSyncId() {
        val db = openV2Database()
        db.execSQL(
            "INSERT INTO task (title, notes, dueAt, allDay, importance, reminderAt, rrule," +
                " doneAt, sortOrder, createdAt, updatedAt, updatedBy, deletedAt) " +
                "VALUES ('one', '', NULL, 0, 0, NULL, NULL, NULL, 1024, 1, 1, 'local', NULL)",
        )
        db.execSQL(
            "INSERT INTO task (title, notes, dueAt, allDay, importance, reminderAt, rrule," +
                " doneAt, sortOrder, createdAt, updatedAt, updatedBy, deletedAt) " +
                "VALUES ('two', '', NULL, 0, 0, NULL, NULL, NULL, 2048, 1, 1, 'local', NULL)",
        )

        LwqDatabase.MIGRATION_2_3.migrate(db)

        val index = db.query("PRAGMA index_list(task)").use { cursor ->
            var found: Pair<String, Boolean>? = null
            while (cursor.moveToNext()) {
                val indexName = cursor.getString(cursor.getColumnIndex("name"))
                if (indexName == "index_task_syncId") {
                    found = indexName to (cursor.getInt(cursor.getColumnIndex("unique")) == 1)
                }
            }
            found
        }
        assertNotNull("the sync upsert looks rows up by this index", index)
        assertTrue("two devices must never end up owning one identity", index!!.second)

        val columns = db.query("PRAGMA index_info(index_task_syncId)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getString(cursor.getColumnIndex("name")))
                }
            }
        }
        assertEquals(listOf("syncId"), columns)

        val refused = try {
            db.execSQL("UPDATE task SET syncId = 'same-identity'")
            false
        } catch (expected: SQLException) {
            true
        }
        if (!refused) {
            fail("the unique index must reject two rows claiming one sync id")
        }
    }

    @Test
    fun manyRowsMayStayUnsynced() {
        val db = openV2Database()
        db.execSQL(
            "INSERT INTO task (title, notes, dueAt, allDay, importance, reminderAt, rrule," +
                " doneAt, sortOrder, createdAt, updatedAt, updatedBy, deletedAt) " +
                "VALUES ('one', '', NULL, 0, 0, NULL, NULL, NULL, 1024, 1, 1, 'local', NULL)",
        )

        LwqDatabase.MIGRATION_2_3.migrate(db)
        // The unique index has to tolerate repeated NULLs, or a device that never synced
        // could not even create its second task.
        db.execSQL(
            "INSERT INTO task (title, notes, dueAt, allDay, importance, reminderAt, rrule," +
                " doneAt, sortOrder, createdAt, updatedAt, updatedBy, deletedAt) " +
                "VALUES ('two', '', NULL, 0, 0, NULL, NULL, NULL, 2048, 1, 1, 'local', NULL)",
        )

        assertEquals(
            listOf("one", "two"),
            db.query("SELECT title FROM task ORDER BY sortOrder").use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(cursor.getString(0))
                    }
                }
            },
        )
    }

    // ---- helpers -------------------------------------------------------------

    /** Opens a v2 database, built with the schema Room exported for that version. */
    private fun openV2Database(): SupportSQLiteDatabase {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(NAME)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(2) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            V2_SCHEMA.forEach { db.execSQL(it) }
                        }

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                )
                .build(),
        )
        helpers += helper
        return helper.writableDatabase
    }

    private fun taskRows(db: SupportSQLiteDatabase): List<String> = db.query(
        "SELECT id, title, notes, dueAt, allDay, importance, reminderAt, rrule, doneAt," +
            " sortOrder, createdAt, updatedAt, updatedBy, deletedAt FROM task ORDER BY id",
    ).use { cursor -> rowsOf(cursor) }

    private fun corpusRows(db: SupportSQLiteDatabase): List<String> = db.query(
        "SELECT id, text, note, createdAt, updatedAt, deletedAt FROM corpus ORDER BY id",
    ).use { cursor -> rowsOf(cursor) }

    private fun rowsOf(cursor: Cursor): List<String> = buildList {
        while (cursor.moveToNext()) {
            add(
                (0 until cursor.columnCount).joinToString("|") { index ->
                    if (cursor.isNull(index)) "null" else cursor.getString(index)
                },
            )
        }
    }

    private data class ColumnInfo(val name: String, val type: String, val notNull: Boolean)

    private fun taskInfo(db: SupportSQLiteDatabase): List<ColumnInfo> =
        db.query("PRAGMA table_info(task)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        ColumnInfo(
                            name = cursor.getString(cursor.getColumnIndex("name")),
                            type = cursor.getString(cursor.getColumnIndex("type")),
                            notNull = cursor.getInt(cursor.getColumnIndex("notnull")) != 0,
                        ),
                    )
                }
            }
        }

    private companion object {
        /** Its own file name, so this test never opens the database the app would open. */
        const val NAME = "task-sync-migration.db"

        /** Verbatim `createSql` of `schemas/.../2.json`, with `${TABLE_NAME}` resolved. */
        val V2_SCHEMA = listOf(
            "CREATE TABLE IF NOT EXISTS `task` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`title` TEXT NOT NULL, " +
                "`notes` TEXT NOT NULL, " +
                "`dueAt` INTEGER, " +
                "`allDay` INTEGER NOT NULL, " +
                "`importance` INTEGER NOT NULL, " +
                "`reminderAt` INTEGER, " +
                "`rrule` TEXT, " +
                "`doneAt` INTEGER, " +
                "`sortOrder` INTEGER NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, " +
                "`updatedBy` TEXT NOT NULL, " +
                "`deletedAt` INTEGER" +
                ")",
            "CREATE INDEX IF NOT EXISTS `index_task_doneAt` ON `task` (`doneAt`)",
            "CREATE INDEX IF NOT EXISTS `index_task_deletedAt` ON `task` (`deletedAt`)",
            "CREATE INDEX IF NOT EXISTS `index_task_sortOrder` ON `task` (`sortOrder`)",
            "CREATE TABLE IF NOT EXISTS `corpus` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`text` TEXT NOT NULL, " +
                "`note` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, " +
                "`deletedAt` INTEGER" +
                ")",
            "CREATE INDEX IF NOT EXISTS `index_corpus_createdAt` ON `corpus` (`createdAt`)",
            "CREATE INDEX IF NOT EXISTS `index_corpus_deletedAt` ON `corpus` (`deletedAt`)",
        )
    }
}
