package com.lwq.baoku.feature.vndb

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbBoundaryTest {
    private val forbiddenSourceLiterals = listOf(
        "MaterialTheme", "MiuixTheme", "BaTheme", "isSystemInDarkTheme",
        "Color(0x", "when (skin", "DELETE", "/rlist",
    )
    private val labelMutationPattern = "labels_set.*labels_unset"
    private val labelMutationRegex = Regex(labelMutationPattern)

    private fun firstForbiddenSourceToken(sources: String): String? {
        forbiddenSourceLiterals.firstOrNull { sources.contains(it) }?.let { return it }
        return labelMutationPattern.takeIf { labelMutationRegex.containsMatchIn(sources) }
    }

    private fun repoRoot(): File {
        var current = File(".").absoluteFile
        while (current.parentFile != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "PROGRESS.md").isFile) return current
            current = current.parentFile
        }
        error("repository root not found")
    }

    @Test
    fun moduleDoesNotDependOnSyncOrThirdPartyNetworkJsonImageLibraries() {
        val build = File("build.gradle.kts").readText()
        listOf(
            "core:sync", "core:data", "core:database", "coil", "retrofit", "okhttp",
            "ktor", "glide", "picasso", "gson", "moshi", "kotlinx.serialization",
        ).forEach { forbidden ->
            assertFalse("forbidden dependency: $forbidden", build.contains(forbidden, ignoreCase = true))
        }
        assertTrue(build.contains("core:feature-api"))
        assertTrue(build.contains("libs.junit"))
        assertTrue(build.contains("libs.robolectric"))
    }

    @Test
    fun sourcesStayOnPublicLwqComponentsAndNeverDeleteUlistEntries() {
        val sources = File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }
        val forbidden = firstForbiddenSourceToken(sources)
        assertNull("forbidden source token: $forbidden", forbidden)
        assertTrue(sources.contains("LwqDialogSheet"))
        assertTrue(sources.contains("LwqTextField"))
        assertTrue(sources.contains("LwqRadioRow"))
        assertTrue(sources.contains("LwqCheck"))
    }

    @Test
    fun sourceGuardDetectsLabelSetAndUnsetOnTheSameLine() {
        val source = "val raw = \"labels_set = [1]; labels_unset = [2]\""
        assertEquals(labelMutationPattern, firstForbiddenSourceToken(source))
    }

    @Test
    fun sourceGuardAllowsPatchRequestWithLabelSetAndUnsetOnSeparateLines() {
        val source = """
            fun patchRequest(patch: UlistPatch): String {
                val body = JSONObject()
                if (patch.labelsSet.isNotEmpty()) {
                    body.put("labels_set", JSONArray().apply { patch.labelsSet.forEach(::put) })
                }
                if (patch.labelsUnset.isNotEmpty()) {
                    body.put("labels_unset", JSONArray().apply { patch.labelsUnset.forEach(::put) })
                }
                return body.toString()
            }
        """.trimIndent()
        assertNull(firstForbiddenSourceToken(source))
    }

    @Test
    fun progressAndBacklogBothRecordTheVndbDeliveryBoundary() {
        val root = repoRoot()
        assertTrue(File(root, "PROGRESS.md").readText().contains("VNDB 账号与个人列表"))
        assertTrue(File(root, "BACKLOG.md").readText().contains("VNDB"))
    }
}
