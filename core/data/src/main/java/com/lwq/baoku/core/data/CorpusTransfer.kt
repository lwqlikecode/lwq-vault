package com.lwq.baoku.core.data

import com.lwq.baoku.core.data.model.CorpusEntry
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant

/**
 * One corpus entry as it appears in a transfer file. There is deliberately no id: every
 * import creates new local rows instead of reproducing another database's primary keys.
 */
data class CorpusDraft(
    val text: String,
    val note: String,
    val createdAt: Instant?,
    val updatedAt: Instant?,
)

/** Versioned JSON for corpus export, kept separate from the task transfer format. */
object CorpusTransfer {
    const val Format = "lwq-vault.corpus"
    const val Version = 1

    fun encode(entries: List<CorpusEntry>, exportedAt: Instant = Instant.now()): String {
        val root = JSONObject()
        root.put("format", Format)
        root.put("version", Version)
        root.put("exportedAt", exportedAt.toEpochMilli())

        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("text", entry.text)
                    put("note", entry.note)
                    put("createdAt", entry.createdAt.toEpochMilli())
                    put("updatedAt", entry.updatedAt.toEpochMilli())
                },
            )
        }
        root.put("entries", array)
        return root.toString(2)
    }

    /**
     * Parses a corpus transfer file. Invalid rows are skipped independently so one bad row
     * does not discard every other readable entry.
     */
    fun decode(json: String): List<CorpusDraft> {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw IllegalArgumentException("文件不是合法的 JSON")
        }

        if (root.stringOrNull("format") != Format) {
            throw IllegalArgumentException("这不是本应用的语料导出文件")
        }
        val version = root.intOrZero("version")
        if (version < 1) {
            throw IllegalArgumentException("文件缺少有效的 version，当前只支持 v$Version")
        }
        if (version > Version) {
            throw IllegalArgumentException("文件来自更新的版本（v$version），当前只支持到 v$Version")
        }
        val array = root.optJSONArray("entries")
            ?: throw IllegalArgumentException("文件里没有 entries 数组")

        val drafts = ArrayList<CorpusDraft>(array.length())
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            val text = row.stringOrNull("text")?.trim().orEmpty()
            if (text.isEmpty()) continue
            drafts += CorpusDraft(
                text = text,
                note = row.stringOrNull("note")?.trim().orEmpty(),
                createdAt = row.millisOrNull("createdAt"),
                updatedAt = row.millisOrNull("updatedAt"),
            )
        }
        return drafts
    }
}

// org.json turns JSON null into the literal string "null" through optString(), and into
// zero through optLong(). Neither is a valid substitution for a missing corpus value.
private fun JSONObject.stringOrNull(name: String): String? =
    if (!has(name) || isNull(name)) null else opt(name) as? String

private fun JSONObject.intOrZero(name: String): Int =
    if (!has(name) || isNull(name)) 0 else optInt(name)

private fun JSONObject.millisOrNull(name: String): Instant? {
    if (!has(name) || isNull(name)) return null
    val raw = opt(name)
    return if (raw is Number) Instant.ofEpochMilli(raw.toLong()) else null
}
