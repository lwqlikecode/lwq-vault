package com.lwq.baoku.feature.vndb.domain

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.CoverInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.UserLabel
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VnTag
import com.lwq.baoku.feature.vndb.api.VnTitle
import java.util.Locale
import kotlin.math.roundToInt

data class VndbAccess(val canRead: Boolean, val canWrite: Boolean)

fun AuthInfo.access(): VndbAccess {
    val read = "listread" in permissions
    return VndbAccess(canRead = read, canWrite = read && "listwrite" in permissions)
}

const val SensitiveCoverThreshold = 1.0
val StatusLabelIds: Set<Int> = setOf(1, 2, 3, 4)
const val VotedLabelId = 7

fun CoverInfo?.requiresMask(): Boolean {
    val cover = this ?: return false
    if (cover.url.isNullOrBlank()) return false
    fun safe(value: Double?): Boolean =
        value != null && value.isFinite() && value in 0.0..SensitiveCoverThreshold
    return !(safe(cover.sexual) && safe(cover.violence))
}

fun preferredVnTitle(fallback: String, titles: List<VnTitle>): String {
    fun titleIn(lang: String): String? = titles.firstOrNull {
        it.lang?.equals(lang, ignoreCase = true) == true && it.title.isNotBlank()
    }?.title
    return titleIn("ja") ?: titleIn("en") ?: fallback
}

fun VnSummary.displayTitle(): String = preferredVnTitle(title, titles)

fun VnDetail.displayTitle(): String = preferredVnTitle(title, titles)

fun secondaryTitle(primary: String, alttitle: String?): String? =
    alttitle?.takeIf { it.isNotBlank() && it != primary }

data class TagGroups(val visible: List<VnTag>, val spoiler: List<VnTag>)

fun groupTags(tags: List<VnTag>): TagGroups = TagGroups(
    visible = tags.filter { it.spoiler == 0 },
    spoiler = tags.filter { it.spoiler != 0 },
)

sealed interface VoteInputResult {
    data class Valid(val apiValue: Int?) : VoteInputResult
    data object Invalid : VoteInputResult
}

private val VotePattern = Regex("^(10(\\.0)?|[1-9](\\.[0-9])?)$")

fun parseVoteInput(text: String): VoteInputResult {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return VoteInputResult.Valid(null)
    if (!VotePattern.matches(trimmed)) return VoteInputResult.Invalid
    val value = (trimmed.toDouble() * 10).roundToInt()
    if (value !in 10..100) return VoteInputResult.Invalid
    return VoteInputResult.Valid(value)
}

fun voteToUi(vote: Int?): String =
    vote?.let { String.format(Locale.US, "%.1f", it / 10.0) } ?: ""

fun writableLabelIds(table: LabelTable): Set<Int> =
    table.labels.map { it.id }.filter { it != 0 && it != VotedLabelId }.toSet()

fun statusOptions(table: LabelTable): List<UserLabel> =
    table.labels.filter { it.id in StatusLabelIds }.distinctBy { it.id }

fun otherOptions(table: LabelTable): List<UserLabel> {
    val writable = writableLabelIds(table)
    return table.labels
        .filter { it.id in writable && it.id !in StatusLabelIds }
        .distinctBy { it.id }
}

data class FavoriteDraft(
    val statusId: Int?,
    val otherIds: Set<Int>,
    val voteText: String,
)

sealed interface PatchPlan {
    data object Invalid : PatchPlan
    data object NoChange : PatchPlan
    data class Ready(val patch: UlistPatch) : PatchPlan
}

fun buildPatch(baseline: ListBaseline?, draft: FavoriteDraft, table: LabelTable): PatchPlan {
    val writable = writableLabelIds(table)
    val status = draft.statusId
    if (status != null && (status !in StatusLabelIds || status !in writable)) return PatchPlan.Invalid
    if (draft.otherIds.any { it !in writable || it in StatusLabelIds }) return PatchPlan.Invalid
    val vote = when (val parsed = parseVoteInput(draft.voteText)) {
        VoteInputResult.Invalid -> return PatchPlan.Invalid
        is VoteInputResult.Valid -> parsed.apiValue
    }
    val current = baseline?.labels.orEmpty().map { it.id }.filter { it in writable }.toSet()
    val target = draft.otherIds + listOfNotNull(status)
    val set = (target - current).sorted()
    val unset = (current - target).sorted()
    val voteChanged = vote != baseline?.vote
    if (set.isEmpty() && unset.isEmpty() && !voteChanged) return PatchPlan.NoChange
    return PatchPlan.Ready(
        UlistPatch(
            labelsSet = set,
            labelsUnset = unset,
            vote = vote,
            includeVote = voteChanged,
        ),
    )
}
