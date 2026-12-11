package com.lwq.baoku.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.lwq.baoku.core.database.LwqDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * Behaviour of [RoomCorpusRepository] against a real in-memory Room database.
 *
 * Every assertion goes through the repository's public surface except [storedRows], which
 * deliberately looks **past** the DAO's `deletedAt IS NULL` filter: the difference between
 * "the list is empty" and "the row is gone" is the whole point of a tombstone, and no
 * repository method is allowed to observe it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomCorpusRepositoryTest {

    private lateinit var db: LwqDatabase
    private lateinit var repo: RoomCorpusRepository
    private val openDatabases = ArrayList<LwqDatabase>()

    /** Manually advanced, so "did updatedAt refresh" is answerable at all. */
    private var clock: Long = 1_700_000_000_000L

    @Before
    fun setUp() {
        db = openDatabase()
        repo = repositoryOver(db)
    }

    @After
    fun tearDown() {
        openDatabases.forEach { it.close() }
        openDatabases.clear()
    }

    private fun openDatabase(): LwqDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val created = Room.inMemoryDatabaseBuilder(context, LwqDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        openDatabases += created
        return created
    }

    private fun repositoryOver(database: LwqDatabase) = RoomCorpusRepository(
        dao = database.corpusDao(),
        now = { Instant.ofEpochMilli(clock) },
    )

    private fun emptyRepository(): RoomCorpusRepository = repositoryOver(openDatabase())

    private fun entries() = runBlocking { repo.observeAll().first() }

    private fun liveCount() = runBlocking { repo.observeCount().first() }

    /** Rows physically present, tombstones included. */
    private fun storedRows(): Int {
        val cursor = db.query("SELECT COUNT(*) FROM corpus", null)
        cursor.use {
            it.moveToFirst()
            return it.getInt(0)
        }
    }

    @Test
    fun newestEntryComesFirst() = runBlocking {
        repo.add("first")
        clock += 1_000
        repo.add("second")
        assertEquals(listOf("second", "first"), entries().map { it.text })
    }

    @Test
    fun addTrimsBodyAndNote() = runBlocking {
        val id = repo.add("  hello  ", "  source  ")
        val entry = entries().single()
        assertEquals("hello", entry.text)
        assertEquals("source", entry.note)
        assertEquals(id, entry.id)
    }

    @Test
    fun blankBodyIsRefusedAndStoresNothing() = runBlocking {
        var rejected = 0
        for (raw in listOf("", "   ", "\n\t")) {
            try {
                repo.add(raw)
            } catch (expected: IllegalArgumentException) {
                rejected++
            }
        }
        assertEquals(3, rejected)
        assertEquals(0, liveCount())
        assertEquals(0, storedRows())
    }

    @Test
    fun updateRefreshesOnlyUpdatedAt() = runBlocking {
        val id = repo.add("before", "note")
        val created = entries().single().createdAt
        clock += 5_000
        repo.update(id, "after", "new note")
        val entry = entries().single()
        assertEquals("after", entry.text)
        assertEquals("new note", entry.note)
        // createdAt is the entry's position in the list; an edit must not move it.
        assertEquals(created, entry.createdAt)
        assertEquals(Instant.ofEpochMilli(clock), entry.updatedAt)
    }

    @Test
    fun blankUpdateIsRefusedAndLeavesTheRowAlone() = runBlocking {
        val id = repo.add("original")
        try {
            repo.update(id, "   ", "")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
        assertEquals("original", entries().single().text)
    }

    @Test
    fun deleteHidesTheRowButKeepsATombstone() = runBlocking {
        val id = repo.add("keep me")
        clock += 1_000
        repo.delete(id)
        assertEquals(0, liveCount())
        assertEquals(1, storedRows())
    }

    @Test
    fun editingADeletedRowDoesNotResurrectIt() = runBlocking {
        val id = repo.add("doomed")
        repo.delete(id)
        clock += 1_000
        // The editor can be holding a snapshot of a row the user already deleted; the
        // DAO's `WHERE deletedAt IS NULL` is what keeps that write from bringing it back.
        repo.update(id, "edited after delete", "")
        assertEquals(0, liveCount())
        assertEquals(1, storedRows())
    }

    @Test
    fun clearAllCountsLiveRowsOnlyAndIsIdempotent() = runBlocking {
        repo.add("a")
        clock += 1_000
        repo.add("b")
        clock += 1_000
        val doomed = repo.add("c")
        repo.delete(doomed)
        assertEquals(2, liveCount())

        assertEquals(2, repo.clearAll())
        assertEquals(0, liveCount())
        assertEquals(3, storedRows())

        // A second clear must not "succeed" by re-tombstoning rows that are already gone.
        assertEquals(0, repo.clearAll())
        assertEquals(3, storedRows())
    }

    @Test
    fun exportOmitsTombstonesAndDatabaseIds() = runBlocking {
        repo.add("visible", "source")
        clock += 1_000
        val deleted = repo.add("deleted")
        repo.delete(deleted)

        val root = JSONObject(repo.exportJson())
        assertEquals(CorpusTransfer.Format, root.getString("format"))
        assertEquals(CorpusTransfer.Version, root.getInt("version"))
        assertEquals(clock, root.getLong("exportedAt"))
        val rows = root.getJSONArray("entries")
        assertEquals(1, rows.length())
        assertEquals("visible", rows.getJSONObject(0).getString("text"))
        assertFalse("transfer ids would collide with the destination database", rows.getJSONObject(0).has("id"))
    }

    @Test
    fun exportImportRoundTripKeepsContentCreatedAtAndOrder() = runBlocking {
        // The first two rows deliberately share createdAt: id DESC is the visible tie-breaker.
        repo.add("first", "one")
        repo.add("second", "two")
        clock += 1_000
        repo.add("newest", "three")
        val before = entries()

        val json = repo.exportJson()
        val target = emptyRepository()
        assertEquals(ImportOutcome(imported = 3, skipped = 0), target.importJson(json))

        val after = target.observeAll().first()
        assertEquals(before.map { it.text }, after.map { it.text })
        assertEquals(before.map { it.note }, after.map { it.note })
        assertEquals(before.map { it.createdAt }, after.map { it.createdAt })
        assertEquals(List(after.size) { Instant.ofEpochMilli(clock) }, after.map { it.updatedAt })

        // Importing the same file again must not duplicate anything, including tied rows.
        assertEquals(ImportOutcome(imported = 0, skipped = 3), target.importJson(json))
        assertEquals(before.map { it.text }, target.observeAll().first().map { it.text })
    }

    @Test
    fun importSkipsExistingAndRepeatedBodiesRegardlessOfNotes() = runBlocking {
        repo.add("existing", "local note")
        val json = """
            {
              "format": "lwq-vault.corpus",
              "version": 1,
              "entries": [
                {"text": " existing ", "note": "remote note"},
                {"text": "new", "note": "first copy"},
                {"text": "new", "note": "second copy"},
                {"text": {"nested": "objects are not text"}},
                {"text": "   ", "note": "blank rows are ignored"}
              ]
            }
        """.trimIndent()

        assertEquals(ImportOutcome(imported = 1, skipped = 2), repo.importJson(json))

        val stored = entries()
        assertEquals(listOf("new", "existing"), stored.map { it.text })
        assertEquals("first copy", stored.first().note)
        assertEquals("local note", stored.last().note)
        assertEquals(Instant.ofEpochMilli(clock), stored.first().createdAt)
    }

    @Test
    fun importRejectsMalformedForeignFutureAndIncompleteFiles() = runBlocking {
        val cases = listOf(
            "{" to "文件不是合法的 JSON",
            """{"format":"lwq-vault.tasks","version":1,"entries":[]}""" to
                "这不是本应用的语料导出文件",
            """{"format":"lwq-vault.corpus","entries":[]}""" to
                "文件缺少有效的 version，当前只支持 v1",
            """{"format":"lwq-vault.corpus","version":2,"entries":[]}""" to
                "文件来自更新的版本（v2），当前只支持到 v1",
            """{"format":"lwq-vault.corpus","version":1}""" to
                "文件里没有 entries 数组",
        )

        cases.forEach { (json, expectedMessage) ->
            val error = runCatching { repo.importJson(json) }.exceptionOrNull()
            assertEquals(expectedMessage, error?.message)
        }
        assertEquals(0, liveCount())
        assertEquals(0, storedRows())
    }
}
