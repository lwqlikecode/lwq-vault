package com.lwq.baoku.feature.vndb.ui

import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.UserLabel
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import org.junit.Assert.assertEquals
import org.junit.Test

class VndbEditDraftTest {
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
    fun draftMapsStatusOtherLabelsAndVoteWhileIgnoringVotedAndUnknown() {
        val baseline = ListBaseline(
            id = "v17",
            vote = 85,
            labels = listOf(ListLabel(1, "Playing"), ListLabel(5, "Wishlist"), ListLabel(7, "Voted"), ListLabel(55, "Unknown")),
            lastmod = 1,
            voted = 2,
        )
        assertEquals(
            FavoriteDraft(statusId = 1, otherIds = setOf(5), voteText = "8.5"),
            draftFromBaseline(baseline, table),
        )
    }

    @Test
    fun emptyBaselineMapsToUnsetStatusNoOtherAndEmptyVote() {
        assertEquals(FavoriteDraft(null, emptySet(), ""), draftFromBaseline(null, table))
    }
}
