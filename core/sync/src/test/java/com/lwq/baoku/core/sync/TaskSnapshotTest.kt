package com.lwq.baoku.core.sync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The wire format: what [TaskSnapshot.encode] writes and everything [TaskSnapshot.decode] refuses.
 *
 * The rejection cases are the point of this file. A string that arrives over a network is not a
 * trusted local value, and the merged snapshot is written back over the remote copy, so a row this
 * decoder "repairs" by defaulting a field is a task that silently changes on the next upload.
 * Robolectric supplies the platform's org.json implementation; the plain JVM jar only stubs it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskSnapshotTest {

    @Test
    fun encodeWritesTheFormatVersionAndMetadata() {
        val encoded = TaskSnapshot.encode(listOf(syncRecord("a")), deviceId = "device-a", generatedAt = 42L)
        val root = JSONObject(encoded)

        assertEquals("lwq-vault.sync.tasks", root.getString("format"))
        assertEquals(1, root.getInt("version"))
        assertEquals(42L, root.getLong("generatedAt"))
        assertEquals("device-a", root.getString("deviceId"))
        assertEquals(1, root.getJSONArray("tasks").length())
    }

    @Test
    fun everyFieldSurvivesARoundTripIncludingNullsAndTombstones() {
        val record = syncRecord(
            syncId = "a",
            title = "买牛奶",
            notes = "两瓶",
            dueAt = 1_700_000_100_000L,
            allDay = true,
            importance = 3,
            reminderAt = 1_700_000_050_000L,
            rrule = "FREQ=DAILY;COUNT=3",
            doneAt = 1_700_000_200_000L,
            sortOrder = 4096L,
            createdAt = 1_699_000_000_000L,
            updatedAt = 1_700_000_300_000L,
            updatedBy = "device-b",
            deletedAt = 1_700_000_400_000L,
        )

        val decoded = TaskSnapshot.decode(TaskSnapshot.encode(listOf(record), "device-a", 7L))

        assertEquals(listOf(record), decoded)
    }

    @Test
    fun nullFieldsAreWrittenAsJsonNullAndReadBackAsNull() {
        val record = syncRecord("a")

        val root = JSONObject(TaskSnapshot.encode(listOf(record), "device-a", 1L))
        val row = root.getJSONArray("tasks").getJSONObject(0)

        assertTrue(row.has("dueAt"))
        assertTrue(row.isNull("dueAt"))
        assertTrue(row.has("deletedAt"))
        assertTrue(row.isNull("deletedAt"))
        assertEquals(record, TaskSnapshot.decode(root.toString()).single())
    }

    @Test
    fun aRowOrderIsPreservedSoTwoDevicesProduceTheSameBytes() {
        val a = syncRecord("a")
        val b = syncRecord("b")

        val first = TaskSnapshot.encode(listOf(a, b), "device-a", 1L)
        val second = TaskSnapshot.encode(listOf(a, b), "device-a", 1L)

        assertEquals(first, second)
        assertEquals(listOf("a", "b"), TaskSnapshot.decode(first).map { it.syncId })
    }

    @Test
    fun textThatIsNotJsonIsRejected() {
        assertRejected("this is not json")
    }

    @Test
    fun anotherApplicationsFormatIsRejected() {
        assertRejected(mutated { it.put("format", "lwq-vault.sync.corpus") })
    }

    @Test
    fun aHigherVersionFailsTheWholeFile() {
        val rejected = assertRejected(mutated { it.put("version", 2) })
        assertTrue(rejected.message!!.contains("更新的版本"))
    }

    @Test
    fun aVersionBelowOneIsRejected() {
        assertRejected(mutated { it.put("version", 0) })
    }

    @Test
    fun aFractionalVersionIsRejected() {
        assertRejected(mutated { it.put("version", 1.5) })
    }

    @Test
    fun aMissingOrUnusableTimestampAndDeviceIdAreRejected() {
        assertRejected(mutated { it.remove("generatedAt") })
        assertRejected(mutated { it.put("generatedAt", 1.5) })
        assertRejected(mutated { it.remove("deviceId") })
        assertRejected(mutated { it.put("deviceId", "  ") })
    }

    @Test
    fun aMissingOrNonArrayTaskListIsRejected() {
        assertRejected(mutated { it.remove("tasks") })
        assertRejected(mutated { it.put("tasks", JSONObject()) })
        assertRejected(mutated { it.put("tasks", JSONObject.NULL) })
    }

    @Test
    fun aTaskThatIsNotAnObjectIsRejected() {
        assertRejected(mutated { root -> root.put("tasks", org.json.JSONArray().put("oops")) })
    }

    @Test
    fun aDuplicateSyncIdFailsTheWholeFile() {
        val duplicated = JSONObject(TaskSnapshot.encode(listOf(syncRecord("a"), syncRecord("b")), "d", 1L))
        val tasks = duplicated.getJSONArray("tasks")
        tasks.getJSONObject(1).put("syncId", "a")

        assertRejected(duplicated.toString())
    }

    @Test
    fun aMissingIdentityOrTitleIsRejected() {
        assertRejected(mutated { firstTask(it).remove("syncId") })
        assertRejected(mutated { firstTask(it).put("syncId", " ") })
        assertRejected(mutated { firstTask(it).remove("title") })
        assertRejected(mutated { firstTask(it).put("title", 12) })
        assertRejected(mutated { firstTask(it).remove("notes") })
    }

    @Test
    fun aFieldOfTheWrongJsonTypeIsRejected() {
        assertRejected(mutated { firstTask(it).put("allDay", "true") })
        assertRejected(mutated { firstTask(it).put("importance", "3") })
        assertRejected(mutated { firstTask(it).put("dueAt", "tomorrow") })
        assertRejected(mutated { firstTask(it).put("rrule", 5) })
        assertRejected(mutated { firstTask(it).put("updatedBy", 7) })
    }

    @Test
    fun aMissingOptionalFieldIsRejectedInsteadOfBeingDefaulted() {
        // The encoder always writes nullable fields as JSON null, so an absent key is a foreign or
        // truncated file - not "no due date". Defaulting it would invent a task version.
        assertRejected(mutated { firstTask(it).remove("dueAt") })
        assertRejected(mutated { firstTask(it).remove("rrule") })
        assertRejected(mutated { firstTask(it).remove("reminderAt") })
        assertRejected(mutated { firstTask(it).remove("doneAt") })
        assertRejected(mutated { firstTask(it).remove("deletedAt") })
    }

    @Test
    fun aMissingRequiredNumericFieldIsRejected() {
        assertRejected(mutated { firstTask(it).remove("createdAt") })
        assertRejected(mutated { firstTask(it).remove("updatedAt") })
        assertRejected(mutated { firstTask(it).remove("sortOrder") })
        assertRejected(mutated { firstTask(it).remove("importance") })
        assertRejected(mutated { firstTask(it).remove("allDay") })
    }

    @Test
    fun aFractionalNumberIsRejectedInsteadOfBeingRounded() {
        assertRejected(mutated { firstTask(it).put("updatedAt", 1_700_000_000_000.5) })
        assertRejected(mutated { firstTask(it).put("importance", 1.5) })
        assertRejected(mutated { firstTask(it).put("dueAt", 12.75) })
    }

    @Test
    fun anOutOfRangeImportanceIsRejected() {
        assertRejected(mutated { firstTask(it).put("importance", 5_000_000_000L) })
    }

    @Test
    fun anOutOfRangeTimestampIsRejected() {
        // A number wider than a Long is not a timestamp this app wrote; it must not be truncated
        // into one that happens to look plausible.
        assertRejected(
            mutated { firstTask(it).put("updatedAt", java.math.BigInteger("999999999999999999999999")) },
        )
    }

    private fun mutated(mutate: (JSONObject) -> Unit): String {
        val root = JSONObject(TaskSnapshot.encode(listOf(syncRecord("a")), deviceId = "device-a", generatedAt = 1_000L))
        mutate(root)
        return root.toString()
    }

    private fun firstTask(root: JSONObject): JSONObject = root.getJSONArray("tasks").getJSONObject(0)

    private fun assertRejected(json: String): IllegalArgumentException {
        try {
            TaskSnapshot.decode(json)
        } catch (error: IllegalArgumentException) {
            return error
        }
        fail("expected the snapshot to be rejected")
        throw AssertionError("unreachable")
    }
}
