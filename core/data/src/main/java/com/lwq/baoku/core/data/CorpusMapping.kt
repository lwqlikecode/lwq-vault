package com.lwq.baoku.core.data

import com.lwq.baoku.core.data.model.CorpusEntry
import com.lwq.baoku.core.database.CorpusEntity
import java.time.Instant

/** Entity <-> domain mapping, so no screen ever touches a Room type. */
fun CorpusEntity.toDomain(): CorpusEntry = CorpusEntry(
    id = id,
    text = text,
    note = note,
    createdAt = Instant.ofEpochMilli(createdAt),
    updatedAt = Instant.ofEpochMilli(updatedAt),
)
