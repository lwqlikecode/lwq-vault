package com.lwq.baoku.feature.vndb.api

data class AuthInfo(
    val id: String,
    val username: String,
    val permissions: List<String>,
)

data class CoverInfo(
    val url: String?,
    val sexual: Double?,
    val violence: Double?,
)

data class VnTitle(
    val lang: String?,
    val title: String,
    val latin: String? = null,
    val official: Boolean? = null,
    val main: Boolean? = null,
)

data class VnScreenshot(
    val url: String?,
    val thumbnail: String?,
    val sexual: Double?,
    val violence: Double?,
)

data class VnSummary(
    val id: String,
    val title: String,
    val alttitle: String?,
    val released: String?,
    val rating: Double?,
    val votecount: Int?,
    val image: CoverInfo?,
    val titles: List<VnTitle> = emptyList(),
)

data class VnTag(
    val id: String,
    val name: String,
    val rating: Double?,
    val spoiler: Int?,
)

data class VnDetail(
    val id: String,
    val title: String,
    val alttitle: String?,
    val released: String?,
    val rating: Double?,
    val votecount: Int?,
    val lengthMinutes: Int?,
    val description: String?,
    val image: CoverInfo?,
    val developers: List<String>,
    val tags: List<VnTag>,
    val titles: List<VnTitle> = emptyList(),
    val screenshots: List<VnScreenshot> = emptyList(),
)

data class ListLabel(val id: Int, val label: String)

data class UlistEntry(
    val id: String,
    val vote: Int?,
    val labels: List<ListLabel>,
    val added: Long?,
    val lastmod: Long?,
    val voted: Long?,
    val vn: VnSummary,
)

data class UlistPage(val entries: List<UlistEntry>, val more: Boolean)

data class ListBaseline(
    val id: String,
    val vote: Int?,
    val labels: List<ListLabel>,
    val lastmod: Long?,
    val voted: Long?,
)

data class UserLabel(val id: Int, val label: String, val isPrivate: Boolean)

data class LabelTable(val labels: List<UserLabel>)

data class UlistPatch(
    val labelsSet: List<Int> = emptyList(),
    val labelsUnset: List<Int> = emptyList(),
    val vote: Int? = null,
    /** false 时 vote 不进入请求；仅 true 时序列化 vote 或 null。 */
    val includeVote: Boolean = false,
)
