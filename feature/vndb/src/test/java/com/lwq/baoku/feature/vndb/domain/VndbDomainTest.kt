package com.lwq.baoku.feature.vndb.domain

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.CoverInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.UserLabel
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbJson
import com.lwq.baoku.feature.vndb.api.VnTag
import com.lwq.baoku.feature.vndb.api.VnTitle
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbDomainTest {
    private val table = LabelTable(
        listOf(
            UserLabel(1, "Playing", false),
            UserLabel(2, "Finished", false),
            UserLabel(5, "Wishlist", false),
            UserLabel(7, "Voted", false),
            UserLabel(99, "自定义", true),
        ),
    )

    @Test
    fun canWriteRequiresCanReadAsWellAsListwrite() {
        assertEquals(VndbAccess(false, false), AuthInfo("u1", "a", emptyList()).access())
        assertEquals(VndbAccess(true, false), AuthInfo("u1", "a", listOf("listread")).access())
        assertEquals(VndbAccess(false, false), AuthInfo("u1", "a", listOf("listwrite")).access())
        assertEquals(
            VndbAccess(true, true),
            AuthInfo("u1", "a", listOf("listread", "listwrite")).access(),
        )
        assertEquals(
            VndbAccess(true, true),
            AuthInfo("u1", "a", listOf("listwrite", "listread", "x")).access(),
        )
        assertEquals(VndbAccess(false, false), AuthInfo("u1", "a", listOf("x")).access())
    }

    @Test
    fun voteInputRoundTripsBoundariesAndRejectsPrecisionNoise() {
        assertEquals(VoteInputResult.Valid(10), parseVoteInput("1.0"))
        assertEquals(VoteInputResult.Valid(85), parseVoteInput("8.5"))
        assertEquals(VoteInputResult.Valid(100), parseVoteInput("10.0"))
        assertEquals(VoteInputResult.Valid(15), parseVoteInput("1.5"))
        assertEquals(VoteInputResult.Valid(10), parseVoteInput("1"))
        assertEquals(VoteInputResult.Valid(100), parseVoteInput("10"))
        assertEquals(VoteInputResult.Valid(85), parseVoteInput(" 8.5 "))
        assertEquals(VoteInputResult.Valid(null), parseVoteInput(""))
        assertEquals(VoteInputResult.Valid(null), parseVoteInput("   "))
        assertEquals("8.5", voteToUi(85))
        assertEquals("1.0", voteToUi(10))
        assertEquals("10.0", voteToUi(100))
        assertEquals("", voteToUi(null))
        listOf("0", "10.1", "10.01", "-1", "abc", "1.55", "1.", "0.9", "8.50", "01").forEach { bad ->
            assertEquals("input=$bad", VoteInputResult.Invalid, parseVoteInput(bad))
        }
    }

    @Test
    fun whitelistExcludesVirtualLabelsAndKeepsCustomIds() {
        assertEquals(setOf(1, 2, 5, 99), writableLabelIds(table))
        assertEquals(listOf(1, 2), statusOptions(table).map { it.id })
        assertEquals(listOf(5, 99), otherOptions(table).map { it.id })
        assertFalse(7 in writableLabelIds(table))
        assertFalse(0 in writableLabelIds(table))

        val withVirtualAndDuplicates = LabelTable(
            table.labels + listOf(
                UserLabel(0, "Virtual", false),
                UserLabel(1, "Playing duplicate", false),
                UserLabel(5, "Wishlist duplicate", false),
            ),
        )
        assertEquals(setOf(1, 2, 5, 99), writableLabelIds(withVirtualAndDuplicates))
        assertEquals(listOf(1, 2), statusOptions(withVirtualAndDuplicates).map { it.id })
        assertEquals(listOf(5, 99), otherOptions(withVirtualAndDuplicates).map { it.id })
    }

    @Test
    fun statusSwitchProducesSortedSetAndUnsetWithoutVoted() {
        val baseline = ListBaseline(
            id = "v17",
            vote = 85,
            labels = listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted"), ListLabel(55, "Unknown")),
            lastmod = 1,
            voted = 2,
        )
        val draft = FavoriteDraft(statusId = 2, otherIds = setOf(5), voteText = "8.5")
        val plan = buildPatch(baseline, draft, table)
        assertEquals(
            PatchPlan.Ready(
                UlistPatch(
                    labelsSet = listOf(2, 5),
                    labelsUnset = listOf(1),
                    vote = 85,
                    includeVote = false,
                ),
            ),
            plan,
        )
        val patch = (plan as PatchPlan.Ready).patch
        assertFalse(patch.labelsSet.contains(7))
        assertFalse(patch.labelsSet.contains(55))
        assertFalse(patch.labelsUnset.contains(7))
        assertFalse(patch.labelsUnset.contains(55))

        val multiStateBaseline = ListBaseline(
            id = "v17",
            vote = 85,
            labels = listOf(
                ListLabel(2, "Finished"),
                ListLabel(7, "Voted"),
                ListLabel(55, "Unknown"),
                ListLabel(1, "Playing"),
            ),
            lastmod = 1,
            voted = 2,
        )
        val multiStatePlan = buildPatch(
            multiStateBaseline,
            FavoriteDraft(statusId = 2, otherIds = setOf(99, 5), voteText = "8.5"),
            table,
        )
        assertEquals(
            PatchPlan.Ready(
                UlistPatch(
                    labelsSet = listOf(5, 99),
                    labelsUnset = listOf(1),
                    vote = 85,
                    includeVote = false,
                ),
            ),
            multiStatePlan,
        )

        val multiUnsetBaseline = ListBaseline(
            id = "v17",
            vote = 85,
            labels = listOf(
                ListLabel(99, "自定义"),
                ListLabel(5, "Wishlist"),
                ListLabel(2, "Finished"),
                ListLabel(1, "Playing"),
                ListLabel(7, "Voted"),
                ListLabel(55, "Unknown"),
            ),
            lastmod = 1,
            voted = 2,
        )
        val multiUnsetPlan = buildPatch(
            multiUnsetBaseline,
            FavoriteDraft(statusId = 2, otherIds = emptySet(), voteText = "8.5"),
            table,
        )
        assertEquals(
            PatchPlan.Ready(
                UlistPatch(
                    labelsSet = emptyList(),
                    labelsUnset = listOf(1, 5, 99),
                    vote = 85,
                    includeVote = false,
                ),
            ),
            multiUnsetPlan,
        )

        val upsertLabels = FavoriteDraft(statusId = 2, otherIds = setOf(99, 5), voteText = "")
        assertEquals(
            PatchPlan.Ready(
                UlistPatch(
                    labelsSet = listOf(2, 5, 99),
                    labelsUnset = emptyList(),
                    vote = null,
                    includeVote = false,
                ),
            ),
            buildPatch(null, upsertLabels, table),
        )
        assertEquals(
            PatchPlan.Ready(
                UlistPatch(
                    labelsSet = listOf(2, 5, 99),
                    labelsUnset = emptyList(),
                    vote = 85,
                    includeVote = true,
                ),
            ),
            buildPatch(null, upsertLabels.copy(voteText = "8.5"), table),
        )
    }

    @Test
    fun clearingAllLabelsAndVoteDoesNotDeleteAndKeepsOutsideLabels() {
        val baseline = ListBaseline(
            id = "v17",
            vote = 85,
            labels = listOf(ListLabel(2, "Finished"), ListLabel(7, "Voted"), ListLabel(55, "Unknown")),
            lastmod = 1,
            voted = 2,
        )
        val plan = buildPatch(baseline, FavoriteDraft(null, emptySet(), ""), table)
        assertEquals(
            PatchPlan.Ready(
                UlistPatch(
                    labelsSet = emptyList(),
                    labelsUnset = listOf(2),
                    vote = null,
                    includeVote = true,
                ),
            ),
            plan,
        )
    }

    @Test
    fun noChangeAndInvalidInputsNeverConstructPatch() {
        assertEquals(
            PatchPlan.NoChange,
            buildPatch(null, FavoriteDraft(null, emptySet(), ""), table),
        )
        val baseline = ListBaseline("v17", 85, listOf(ListLabel(2, "Finished")), null, null)
        assertEquals(
            PatchPlan.NoChange,
            buildPatch(baseline, FavoriteDraft(2, emptySet(), "8.5"), table),
        )
        val voteOnlyBaseline = ListBaseline(
            id = "v17",
            vote = 85,
            labels = listOf(ListLabel(2, "Finished"), ListLabel(5, "Wishlist"), ListLabel(99, "自定义")),
            lastmod = 1,
            voted = 2,
        )
        val voteOnlyPlan = buildPatch(
            voteOnlyBaseline,
            FavoriteDraft(statusId = 2, otherIds = setOf(5, 99), voteText = "9.0"),
            table,
        )
        assertEquals(
            PatchPlan.Ready(
                UlistPatch(
                    labelsSet = emptyList(),
                    labelsUnset = emptyList(),
                    vote = 90,
                    includeVote = true,
                ),
            ),
            voteOnlyPlan,
        )
        val voteOnlyBody = JSONObject(VndbJson.patchRequest((voteOnlyPlan as PatchPlan.Ready).patch))
        assertEquals(setOf("vote"), voteOnlyBody.keys().asSequence().toSet())
        assertEquals(90, voteOnlyBody.getInt("vote"))

        val upsertVoteDraft = FavoriteDraft(null, emptySet(), "8.5")
        val upsertVotePlan = buildPatch(null, upsertVoteDraft, table)
        assertEquals(
            PatchPlan.Ready(
                UlistPatch(
                    labelsSet = emptyList(),
                    labelsUnset = emptyList(),
                    vote = 85,
                    includeVote = true,
                ),
            ),
            upsertVotePlan,
        )
        val upsertVoteBody = JSONObject(VndbJson.patchRequest((upsertVotePlan as PatchPlan.Ready).patch))
        assertEquals(setOf("vote"), upsertVoteBody.keys().asSequence().toSet())
        assertEquals(85, upsertVoteBody.getInt("vote"))

        assertEquals(PatchPlan.Invalid, buildPatch(null, FavoriteDraft(3, emptySet(), ""), table))
        assertEquals(PatchPlan.Invalid, buildPatch(null, FavoriteDraft(null, setOf(7), ""), table))
        assertEquals(PatchPlan.Invalid, buildPatch(null, FavoriteDraft(null, setOf(1), ""), table))
        assertEquals(PatchPlan.Invalid, buildPatch(null, FavoriteDraft(null, emptySet(), "10.1"), table))
    }

    @Test
    fun sensitiveCoverFailsClosedAndNullImageIsOrdinaryNoCover() {
        assertFalse((null as CoverInfo?).requiresMask())
        assertFalse(CoverInfo("https://x/1.jpg", 1.0, 1.0).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", 1.0001, 1.0).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", 1.0, 1.0001).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", 2.0, 2.0).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", null, 0.0).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", 0.0, null).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", Double.NaN, 0.0).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", 0.0, Double.NaN).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", Double.POSITIVE_INFINITY, 0.0).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", -0.1, 0.0).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", 0.0, -0.1).requiresMask())
        assertFalse(CoverInfo(null, 2.0, 2.0).requiresMask())
        assertFalse(CoverInfo("  ", 2.0, 2.0).requiresMask())
    }

    @Test
    fun spoilerTagsDefaultToHiddenAndOnlyZeroIsVisible() {
        val tags = listOf(
            VnTag("g1", "可见", 1.0, 0),
            VnTag("g2", "轻度", 1.0, 1),
            VnTag("g3", "重度", 1.0, 2),
            VnTag("g4", "缺失", 1.0, null),
        )
        val groups = groupTags(tags)
        assertEquals(listOf("g1"), groups.visible.map { it.id })
        assertEquals(listOf("g2", "g3", "g4"), groups.spoiler.map { it.id })
    }

    @Test
    fun titlePrefersJapaneseThenEnglishThenTopLevelFallback() {
        val ja = VnTitle("ja", "キラークイーン", "Killer Queen", official = true, main = true)
        val en = VnTitle("en", "Killer Queen", null, official = true, main = false)
        assertEquals("キラークイーン", preferredVnTitle("Killer Queen", listOf(en, ja)))
        assertEquals("Killer Queen", preferredVnTitle("Fallback", listOf(en)))
        assertEquals("Fallback", preferredVnTitle("Fallback", emptyList()))
        assertEquals(
            "日本語",
            preferredVnTitle(
                "Fallback",
                listOf(VnTitle("ja", " ", null), VnTitle("en", "日本語", null)),
            ),
        )
        assertEquals("Fallback", preferredVnTitle("Fallback", listOf(VnTitle("ja", ""))))
    }

    @Test
    fun summariesAndDetailsExposePreferredTitleAndSecondaryTitleDeduplicates() {
        val ja = VnTitle("ja", "キラークイーン", "Killer Queen", official = true, main = true)
        val summary = VnSummary("v105", "Killer Queen", "キラークイーン", null, null, null, null, listOf(ja))
        assertEquals("キラークイーン", summary.displayTitle())
        val detail = VnDetail(
            id = "v105",
            title = "Killer Queen",
            alttitle = "キラークイーン",
            released = null,
            rating = null,
            votecount = null,
            lengthMinutes = null,
            description = null,
            image = null,
            developers = emptyList(),
            tags = emptyList(),
            titles = listOf(ja),
        )
        assertEquals("キラークイーン", detail.displayTitle())
        assertEquals("Killer Queen", secondaryTitle("Fallback", "Killer Queen"))
        assertNull(secondaryTitle("キラークイーン", "キラークイーン"))
        assertNull(secondaryTitle("Fallback", "  "))
        assertNull(secondaryTitle("Fallback", null))
    }
}
