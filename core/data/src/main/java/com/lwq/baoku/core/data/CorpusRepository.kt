package com.lwq.baoku.core.data

import android.content.Context
import com.lwq.baoku.core.data.model.CorpusEntry
import com.lwq.baoku.core.database.CorpusDao
import com.lwq.baoku.core.database.CorpusEntity
import com.lwq.baoku.core.database.LwqDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant

/**
 * Everything the corpus screen is allowed to do to stored data.
 *
 * An interface, not a class, for the same reason [TaskRepository] is one: the screen
 * depends on behaviour instead of on Room.
 *
 * There is no "expire", no "auto classify" and no retention window here. The user writes
 * every row on purpose, so nothing in this feature deletes anything except an explicit
 * tap — which is also why it can be trusted with text the user actually cares about.
 */
interface CorpusRepository {
    fun observeAll(): Flow<List<CorpusEntry>>
    fun observeCount(): Flow<Int>

    /** Appends one entry. [text] is trimmed; a blank body is rejected by the caller. */
    suspend fun add(text: String, note: String = ""): Long

    suspend fun update(id: Long, text: String, note: String)

    suspend fun delete(id: Long)

    /** Clears every live row. Returns how many were tombstoned. */
    suspend fun clearAll(): Int

    /** Every live entry rendered as a corpus transfer file. Tombstones are excluded. */
    suspend fun exportJson(): String

    /**
     * Imports a corpus transfer file. Entries whose trimmed body already exists are skipped;
     * imported rows always receive new local ids.
     */
    suspend fun importJson(json: String): ImportOutcome
}

class RoomCorpusRepository(
    private val dao: CorpusDao,
    private val now: () -> Instant = Instant::now,
) : CorpusRepository {

    override fun observeAll(): Flow<List<CorpusEntry>> =
        dao.observeAll().map { rows -> rows.map(CorpusEntity::toDomain) }

    override fun observeCount(): Flow<Int> = dao.observeCount()

    override suspend fun add(text: String, note: String): Long {
        val body = text.trim()
        require(body.isNotEmpty()) { "corpus text must not be blank" }
        val stamp = now().toEpochMilli()
        return dao.insert(
            CorpusEntity(
                text = body,
                note = note.trim(),
                createdAt = stamp,
                updatedAt = stamp,
            ),
        )
    }

    override suspend fun update(id: Long, text: String, note: String) {
        val body = text.trim()
        require(body.isNotEmpty()) { "corpus text must not be blank" }
        dao.updateContent(id = id, text = body, note = note.trim(), now = now().toEpochMilli())
    }

    override suspend fun delete(id: Long) {
        dao.softDelete(id, now().toEpochMilli())
    }

    override suspend fun clearAll(): Int = dao.softDeleteAll(now().toEpochMilli())

    override suspend fun exportJson(): String =
        CorpusTransfer.encode(dao.allActive().map(CorpusEntity::toDomain), exportedAt = now())

    override suspend fun importJson(json: String): ImportOutcome {
        val drafts = CorpusTransfer.decode(json)
        if (drafts.isEmpty()) return ImportOutcome(imported = 0, skipped = 0)

        // The body is a corpus entry's natural identity; its note is editable metadata.
        // Include rows accepted earlier from this same file so a repeated import is idempotent.
        val seen = dao.allActive().mapTo(mutableSetOf()) { it.text.trim() }
        val stamp = now().toEpochMilli()
        val pending = ArrayList<CorpusEntity>(drafts.size)
        var skipped = 0

        drafts.forEach { draft ->
            if (!seen.add(draft.text)) {
                skipped++
            } else {
                pending += CorpusEntity(
                    text = draft.text,
                    note = draft.note,
                    createdAt = draft.createdAt?.toEpochMilli() ?: stamp,
                    updatedAt = stamp,
                )
            }
        }

        // Export is newest-first while ids increase on insertion. Insert oldest-first so the
        // DAO's `createdAt DESC, id DESC` tie-breaker reproduces the exported order exactly.
        if (pending.isNotEmpty()) dao.insertAll(pending.asReversed())
        return ImportOutcome(imported = pending.size, skipped = skipped)
    }
}

/** Convenience for screens: one repository per process, built from the singleton DB. */
fun corpusRepository(context: Context): CorpusRepository =
    RoomCorpusRepository(LwqDatabase.get(context).corpusDao())
