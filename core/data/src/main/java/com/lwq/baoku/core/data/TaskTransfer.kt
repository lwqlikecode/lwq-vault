package com.lwq.baoku.core.data

import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant

/**
 * One task as it appears in a transfer file.
 *
 * Deliberately has **no id**: importing must never try to reproduce the exporting
 * device's primary keys, or a second import would collide with rows that already exist.
 */
data class TaskDraft(
    val title: String,
    val notes: String,
    val dueAt: Instant?,
    val allDay: Boolean,
    val importance: Importance,
    val reminderAt: Instant?,
    val rrule: String?,
    val doneAt: Instant?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
)

/** What an import did, so the UI can say something more useful than "ok". */
data class ImportOutcome(val imported: Int, val skipped: Int)

/**
 * JSON encoding for the import/export feature.
 *
 * Built on `org.json` (part of the platform) rather than kotlinx.serialization: one
 * file format does not justify a compiler plugin and a generated-serializer surface
 * across the whole data module.
 */
object TaskTransfer {

    /** Marker written into every file; a wrong value means "this is not ours". */
    const val Format = "lwq-vault.tasks"
    const val Version = 1

    fun encode(tasks: List<Task>, exportedAt: Instant = Instant.now()): String {
        val root = JSONObject()
        root.put("format", Format)
        root.put("version", Version)
        root.put("exportedAt", exportedAt.toEpochMilli())

        val array = JSONArray()
        tasks.forEach { task ->
            array.put(
                JSONObject().apply {
                    put("title", task.title)
                    put("notes", task.notes)
                    put("dueAt", task.dueAt?.toEpochMilli() ?: JSONObject.NULL)
                    put("allDay", task.allDay)
                    put("importance", task.importance.level)
                    put("reminderAt", task.reminderAt?.toEpochMilli() ?: JSONObject.NULL)
                    put("rrule", task.rrule ?: JSONObject.NULL)
                    put("doneAt", task.doneAt?.toEpochMilli() ?: JSONObject.NULL)
                    put("createdAt", task.createdAt.toEpochMilli())
                    put("updatedAt", task.updatedAt.toEpochMilli())
                },
            )
        }
        root.put("tasks", array)
        return root.toString(2)
    }

    /**
     * Parses a transfer file.
     *
     * Throws [IllegalArgumentException] with a message meant for the user when the file
     * is not one of ours, is from a newer version, or is malformed. Individual rows that
     * cannot be understood are skipped rather than failing the whole import — a single
     * bad row should not cost the user the other 200.
     */
    fun decode(json: String): List<TaskDraft> {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw IllegalArgumentException("文件不是合法的 JSON")
        }

        val format = root.stringOrNull("format")
        if (format != Format) {
            throw IllegalArgumentException("这不是本应用的待办导出文件")
        }
        val version = root.intOrZero("version")
        if (version > Version) {
            throw IllegalArgumentException("文件来自更新的版本（v$version），当前只支持到 v$Version")
        }
        val array = root.optJSONArray("tasks")
            ?: throw IllegalArgumentException("文件里没有 tasks 数组")

        val drafts = ArrayList<TaskDraft>(array.length())
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            val title = row.stringOrNull("title")?.trim().orEmpty()
            // A task with no title renders as a blank row the user cannot identify; skip it.
            if (title.isEmpty()) continue
            drafts += TaskDraft(
                title = title,
                notes = row.stringOrNull("notes").orEmpty(),
                dueAt = row.millisOrNull("dueAt"),
                allDay = row.optBoolean("allDay", false),
                importance = Importance.fromLevel(row.intOrZero("importance")),
                reminderAt = row.millisOrNull("reminderAt"),
                rrule = row.stringOrNull("rrule"),
                doneAt = row.millisOrNull("doneAt"),
                createdAt = row.millisOrNull("createdAt"),
                updatedAt = row.millisOrNull("updatedAt"),
            )
        }
        return drafts
    }
}

// org.json's optString() returns the literal "null" for a JSON null, and optLong()
// returns 0 — both silently wrong for this format, so read through these instead.

private fun JSONObject.stringOrNull(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name)

private fun JSONObject.intOrZero(name: String): Int =
    if (!has(name) || isNull(name)) 0 else optInt(name)

private fun JSONObject.millisOrNull(name: String): Instant? {
    if (!has(name) || isNull(name)) return null
    val raw = opt(name)
    return if (raw is Number) Instant.ofEpochMilli(raw.toLong()) else null
}
