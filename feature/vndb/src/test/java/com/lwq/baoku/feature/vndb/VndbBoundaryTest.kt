package com.lwq.baoku.feature.vndb

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbBoundaryTest {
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
        listOf(
            "MaterialTheme", "MiuixTheme", "BaTheme", "isSystemInDarkTheme",
            "Color(0x", "when (skin", "DELETE", "/rlist", "labels_set.*labels_unset",
        ).forEach { forbidden ->
            assertFalse("forbidden source token: $forbidden", sources.contains(forbidden))
        }
        assertTrue(sources.contains("LwqDialogSheet"))
        assertTrue(sources.contains("LwqTextField"))
        assertTrue(sources.contains("LwqRadioRow"))
        assertTrue(sources.contains("LwqCheck"))
    }

    @Test
    fun progressAndBacklogBothRecordTheVndbDeliveryBoundary() {
        val root = repoRoot()
        assertTrue(File(root, "PROGRESS.md").readText().contains("VNDB 账号与个人列表"))
        assertTrue(File(root, "BACKLOG.md").readText().contains("VNDB"))
    }
}
