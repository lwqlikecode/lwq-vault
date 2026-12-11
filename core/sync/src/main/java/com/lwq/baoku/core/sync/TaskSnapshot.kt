package com.lwq.baoku.core.sync

import com.lwq.baoku.core.data.TaskSyncRecord
import java.math.BigInteger
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The one JSON document the devices exchange through WebDAV.
 *
 * Decoding is deliberately strict: one unreadable row fails the whole snapshot. The import
 * feature skips bad rows because nothing is overwritten there, but here the merged snapshot is
 * written back over the remote copy, so "skip and continue" would silently drop the skipped
 * tasks from the cloud on the next upload.
 *
 * "Strict" means the decoder only accepts what [encode] can produce: every field it writes has
 * to be present, carry the exact JSON type written, and hold a representable value. A missing
 * key is never defaulted (that would invent a task), a fractional number is never rounded (that
 * would invent a timestamp) and an out-of-range number is never truncated (that would invent an
 * importance level).
 */
internal object TaskSnapshot {

    /** Marker written into every snapshot; a different value means "not ours, do not touch". */
    const val Format = "lwq-vault.sync.tasks"

    /** Schema version. A higher number in the file means a newer app wrote it. */
    const val Version = 1

    /**
     * Encodes [tasks] in the order given. Callers own that order and keep it deterministic,
     * so two devices holding the same rows produce the same bytes.
     *
     * Every field is written, nullable ones as JSON null: the decoder requires that, so a
     * snapshot this function produced can always be read back by it.
     */
    fun encode(tasks: List<TaskSyncRecord>, deviceId: String, generatedAt: Long): String {
        val root = JSONObject()
        root.put("format", Format)
        root.put("version", Version)
        root.put("generatedAt", generatedAt)
        root.put("deviceId", deviceId)

        val array = JSONArray()
        tasks.forEach { task ->
            array.put(
                JSONObject().apply {
                    put("syncId", task.syncId)
                    put("title", task.title)
                    put("notes", task.notes)
                    put("dueAt", task.dueAt ?: JSONObject.NULL)
                    put("allDay", task.allDay)
                    put("importance", task.importance)
                    put("reminderAt", task.reminderAt ?: JSONObject.NULL)
                    put("rrule", task.rrule ?: JSONObject.NULL)
                    put("doneAt", task.doneAt ?: JSONObject.NULL)
                    put("sortOrder", task.sortOrder)
                    put("createdAt", task.createdAt)
                    put("updatedAt", task.updatedAt)
                    put("updatedBy", task.updatedBy)
                    put("deletedAt", task.deletedAt ?: JSONObject.NULL)
                },
            )
        }
        root.put("tasks", array)
        return root.toString(2)
    }

    /**
     * Parses a snapshot, or throws [IllegalArgumentException] with a message meant for the
     * user. Every rejection here protects the remote copy: it is never written after a
     * snapshot this function could not fully understand.
     */
    fun decode(json: String): List<TaskSyncRecord> {
        val root = try {
            JSONObject(json)
        } catch (error: JSONException) {
            throw IllegalArgumentException("远端同步文件不是合法的 JSON")
        }

        val format = root.requiredString(FieldFormat, RootDescriptor)
        if (format != Format) {
            throw IllegalArgumentException("远端同步文件不是本应用的同步格式")
        }
        val version = root.requiredInt(FieldVersion, RootDescriptor)
        if (version > Version) {
            throw IllegalArgumentException("远端同步文件来自更新的版本（v$version），当前只支持到 v$Version")
        }
        if (version < 1) {
            throw IllegalArgumentException("远端同步文件的 version 无效（v$version）")
        }
        // Metadata is read even though the engine does not use it: a snapshot without the
        // stamp or the writer is not a file this app produced, and the next PUT would replace
        // it with one that is.
        root.requiredLong(FieldGeneratedAt, RootDescriptor)
        if (root.requiredString(FieldDeviceId, RootDescriptor).isBlank()) {
            throw IllegalArgumentException("$RootDescriptor 的 $FieldDeviceId 为空")
        }

        val array = root.requiredArray(FieldTasks, RootDescriptor)
        val tasks = ArrayList<TaskSyncRecord>(array.length())
        val seen = HashSet<String>(array.length() * 2)
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index)
                ?: throw IllegalArgumentException("远端同步文件第 ${index + 1} 条任务不是 JSON 对象")
            val task = decodeRow(row, index + 1)
            if (!seen.add(task.syncId)) {
                throw IllegalArgumentException("远端同步文件里 syncId 重复：${task.syncId}")
            }
            tasks += task
        }
        return tasks
    }

    private fun decodeRow(row: JSONObject, position: Int): TaskSyncRecord {
        val where = "远端同步文件第 $position 条任务"
        val syncId = row.requiredString(FieldSyncId, where)
        if (syncId.isBlank()) {
            throw IllegalArgumentException("$where 的 $FieldSyncId 为空")
        }
        return TaskSyncRecord(
            syncId = syncId,
            // A blank title is accepted on purpose: the data layer trims a title but never
            // rejects an empty one, so refusing it here would make the app unable to read back
            // a snapshot it just uploaded, and every later sync would fail on its own file.
            title = row.requiredString(FieldTitle, where),
            notes = row.requiredString(FieldNotes, where),
            dueAt = row.optionalLong(FieldDueAt, where),
            allDay = row.requiredBoolean(FieldAllDay, where),
            importance = row.requiredInt(FieldImportance, where),
            reminderAt = row.optionalLong(FieldReminderAt, where),
            rrule = row.optionalString(FieldRrule, where),
            doneAt = row.optionalLong(FieldDoneAt, where),
            sortOrder = row.requiredLong(FieldSortOrder, where),
            createdAt = row.requiredLong(FieldCreatedAt, where),
            updatedAt = row.requiredLong(FieldUpdatedAt, where),
            updatedBy = row.requiredString(FieldUpdatedBy, where),
            deletedAt = row.optionalLong(FieldDeletedAt, where),
        )
    }
}

private const val RootDescriptor = "远端同步文件"

private const val FieldFormat = "format"
private const val FieldVersion = "version"
private const val FieldGeneratedAt = "generatedAt"
private const val FieldDeviceId = "deviceId"
private const val FieldTasks = "tasks"
private const val FieldSyncId = "syncId"
private const val FieldTitle = "title"
private const val FieldNotes = "notes"
private const val FieldDueAt = "dueAt"
private const val FieldAllDay = "allDay"
private const val FieldImportance = "importance"
private const val FieldReminderAt = "reminderAt"
private const val FieldRrule = "rrule"
private const val FieldDoneAt = "doneAt"
private const val FieldSortOrder = "sortOrder"
private const val FieldCreatedAt = "createdAt"
private const val FieldUpdatedAt = "updatedAt"
private const val FieldUpdatedBy = "updatedBy"
private const val FieldDeletedAt = "deletedAt"

// org.json's optString() turns a JSON null into the literal "null" and accepts numbers as
// text, optLong() returns 0 for anything it cannot read and casts a 1.5 to 1, and opt() cannot
// tell "absent" from "null". All three are silent corruption for this format, so every field is
// read through the readers below, which distinguish absent / null / wrong type / out of range.

private fun JSONObject.requiredString(name: String, where: String): String {
    if (!has(name)) throw IllegalArgumentException("$where 缺少 $name")
    if (isNull(name)) throw IllegalArgumentException("$where 的 $name 不能为 null")
    val raw = opt(name)
    if (raw !is String) throw IllegalArgumentException("$where 的 $name 不是文本")
    return raw
}

private fun JSONObject.optionalString(name: String, where: String): String? {
    if (!has(name)) throw IllegalArgumentException("$where 缺少 $name")
    if (isNull(name)) return null
    val raw = opt(name)
    if (raw !is String) throw IllegalArgumentException("$where 的 $name 不是文本")
    return raw
}

private fun JSONObject.requiredBoolean(name: String, where: String): Boolean {
    if (!has(name)) throw IllegalArgumentException("$where 缺少 $name")
    if (isNull(name)) throw IllegalArgumentException("$where 的 $name 不能为 null")
    val raw = opt(name)
    if (raw !is Boolean) throw IllegalArgumentException("$where 的 $name 不是布尔值")
    return raw
}

private fun JSONObject.requiredLong(name: String, where: String): Long {
    if (!has(name)) throw IllegalArgumentException("$where 缺少 $name")
    if (isNull(name)) throw IllegalArgumentException("$where 的 $name 不能为 null")
    return integral(name, where)
}

private fun JSONObject.optionalLong(name: String, where: String): Long? {
    if (!has(name)) throw IllegalArgumentException("$where 缺少 $name")
    if (isNull(name)) return null
    return integral(name, where)
}

private fun JSONObject.requiredInt(name: String, where: String): Int {
    if (!has(name)) throw IllegalArgumentException("$where 缺少 $name")
    if (isNull(name)) throw IllegalArgumentException("$where 的 $name 不能为 null")
    val value = integral(name, where)
    if (value < Int.MIN_VALUE || value > Int.MAX_VALUE) {
        throw IllegalArgumentException("$where 的 $name 超出取值范围")
    }
    return value.toInt()
}

/** Reads a JSON number that must be a whole, 64-bit representable integer. */
private fun JSONObject.integral(name: String, where: String): Long {
    val raw = opt(name)
    if (raw !is Number) throw IllegalArgumentException("$where 的 $name 不是数字")
    return when (raw) {
        is Int -> raw.toLong()
        is Long -> raw
        is Short -> raw.toLong()
        is Byte -> raw.toLong()
        // 1.5 has no meaning for any field of this format; rounding it would turn a corrupt
        // value into a plausible timestamp instead of refusing the file.
        is BigInteger -> throw IllegalArgumentException("$where 的 $name 超出 64 位整数范围")
        else -> throw IllegalArgumentException("$where 的 $name 不是整数")
    }
}

private fun JSONObject.requiredArray(name: String, where: String): JSONArray {
    if (!has(name)) throw IllegalArgumentException("$where 缺少 $name")
    if (isNull(name)) throw IllegalArgumentException("$where 的 $name 不能为 null")
    val raw = opt(name)
    if (raw !is JSONArray) throw IllegalArgumentException("$where 的 $name 不是数组")
    return raw
}
