package com.lwq.baoku.core.data.model

import java.time.Instant

/**
 * One saved piece of text, as the screens see it.
 *
 * Carries no `deletedAt` and no sync author, exactly like [Task]: a value built from this
 * type must never be written back as a whole row.
 */
data class CorpusEntry(
    val id: Long,
    val text: String,
    val note: String,
    val createdAt: Instant,
    val updatedAt: Instant,
)
