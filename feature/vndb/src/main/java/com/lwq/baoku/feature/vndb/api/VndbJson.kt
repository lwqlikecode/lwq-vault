package com.lwq.baoku.feature.vndb.api

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal fun JSONObject.keySet(): Set<String> = keys().asSequence().toSet()

object VndbJson {
    private val VnId = Regex("^v[0-9]+$")
    private val UserId = Regex("^u[0-9]+$")

    private fun fail(): Nothing = throw VndbError.ParseFailure

    private fun parseObject(text: String): JSONObject = try {
        JSONObject(text)
    } catch (error: JSONException) {
        fail()
    }

    private fun JSONObject.requiredString(name: String): String {
        if (!has(name) || isNull(name)) fail()
        return get(name) as? String ?: fail()
    }

    private fun JSONObject.optionalString(name: String): String? {
        if (!has(name) || isNull(name)) return null
        return get(name) as? String ?: fail()
    }

    private fun JSONObject.requiredInt(name: String): Int {
        if (!has(name) || isNull(name)) fail()
        return integer(get(name)) ?: fail()
    }

    private fun JSONObject.optionalInt(name: String): Int? {
        if (!has(name) || isNull(name)) return null
        return integer(get(name)) ?: fail()
    }

    private fun JSONObject.optionalLong(name: String): Long? {
        if (!has(name) || isNull(name)) return null
        return when (val value = get(name)) {
            is Int -> value.toLong()
            is Long -> value
            else -> fail()
        }
    }

    private fun JSONObject.optionalDouble(name: String): Double? {
        if (!has(name) || isNull(name)) return null
        return (get(name) as? Number)?.toDouble() ?: fail()
    }

    private fun JSONObject.optionalBoolean(name: String, default: Boolean): Boolean {
        if (!has(name) || isNull(name)) return default
        return get(name) as? Boolean ?: fail()
    }

    private fun JSONObject.optionalBooleanOrNull(name: String): Boolean? {
        if (!has(name) || isNull(name)) return null
        return get(name) as? Boolean ?: fail()
    }

    private fun integer(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
        else -> null
    }

    private fun JSONObject.requiredArray(name: String): JSONArray {
        if (!has(name) || isNull(name)) fail()
        return get(name) as? JSONArray ?: fail()
    }

    private fun JSONObject.optionalArray(name: String): JSONArray? {
        if (!has(name) || isNull(name)) return null
        return get(name) as? JSONArray ?: fail()
    }

    private fun JSONArray.objects(): List<JSONObject> =
        (0 until length()).map { get(it) as? JSONObject ?: fail() }

    private fun JSONArray.strings(): List<String> =
        (0 until length()).map { get(it) as? String ?: fail() }

    private fun JSONObject.voteOrNull(): Int? {
        if (!has("vote")) fail()
        if (isNull("vote")) return null
        val value = requiredInt("vote")
        if (value !in 10..100) fail()
        return value
    }

    private fun JSONObject.labels(): List<ListLabel> = requiredArray("labels").objects().map { row ->
        ListLabel(id = row.requiredInt("id"), label = row.requiredString("label"))
    }

    private fun JSONObject.cover(): CoverInfo? {
        if (!has("image") || isNull("image")) return null
        val image = get("image") as? JSONObject ?: fail()
        return CoverInfo(
            url = image.optionalString("url")?.takeIf { it.isNotBlank() },
            sexual = sensitiveNumber(image, "sexual"),
            violence = sensitiveNumber(image, "violence"),
        )
    }

    private fun sensitiveNumber(obj: JSONObject, name: String): Double? {
        if (!obj.has(name) || obj.isNull(name)) return null
        return when (val value = obj.get(name)) {
            is Number -> value.toDouble()
            else -> Double.NaN
        }
    }

    private fun JSONObject.titles(): List<VnTitle> = optionalArray("titles")?.objects()?.map { row ->
        VnTitle(
            lang = row.optionalString("lang"),
            title = row.requiredString("title"),
            latin = row.optionalString("latin"),
            official = row.optionalBooleanOrNull("official"),
            main = row.optionalBooleanOrNull("main"),
        )
    } ?: emptyList()

    private fun JSONObject.screenshots(): List<VnScreenshot> = optionalArray("screenshots")?.objects()?.map { row ->
        VnScreenshot(
            url = row.optionalString("url")?.takeIf { it.isNotBlank() },
            thumbnail = row.optionalString("thumbnail")?.takeIf { it.isNotBlank() },
            sexual = sensitiveNumber(row, "sexual"),
            violence = sensitiveNumber(row, "violence"),
        )
    } ?: emptyList()

    private fun JSONObject.summary(idOverride: String? = null): VnSummary = VnSummary(
        id = idOverride ?: requiredString("id").also { if (!VnId.matches(it)) fail() },
        title = requiredString("title"),
        alttitle = optionalString("alttitle"),
        released = optionalString("released"),
        rating = optionalDouble("rating"),
        votecount = optionalInt("votecount"),
        image = cover(),
        titles = titles(),
    )

    private fun JSONObject.detail(): VnDetail {
        val summary = summary()
        val developers = if (!has("developers") || isNull("developers")) {
            emptyList()
        } else {
            (get("developers") as? JSONArray ?: fail()).objects().map { it.requiredString("name") }
        }
        val tags = if (!has("tags") || isNull("tags")) {
            emptyList()
        } else {
            (get("tags") as? JSONArray ?: fail()).objects().map { tag ->
                VnTag(
                    id = tag.requiredString("id"),
                    name = tag.requiredString("name"),
                    rating = tag.optionalDouble("rating"),
                    spoiler = spoiler(tag),
                )
            }
        }
        return VnDetail(
            id = summary.id,
            title = summary.title,
            alttitle = summary.alttitle,
            released = summary.released,
            rating = summary.rating,
            votecount = summary.votecount,
            lengthMinutes = optionalInt("length_minutes"),
            description = optionalString("description"),
            image = summary.image,
            developers = developers,
            tags = tags,
            titles = summary.titles,
            screenshots = screenshots(),
        )
    }

    private fun spoiler(tag: JSONObject): Int? {
        if (!tag.has("spoiler") || tag.isNull("spoiler")) return null
        return when (val value = integer(tag.get("spoiler"))) {
            0, 1, 2 -> value
            else -> null
        }
    }

    fun parseAuthInfo(text: String): AuthInfo {
        val root = parseObject(text)
        val id = root.requiredString("id")
        if (!UserId.matches(id)) fail()
        val username = root.requiredString("username")
        if (username.isBlank()) fail()
        val permissions = root.requiredArray("permissions").strings()
        return AuthInfo(id = id, username = username, permissions = permissions)
    }

    fun parseSearchResults(text: String): List<VnSummary> =
        parseObject(text).requiredArray("results").objects().map { it.summary() }

    fun parseDetailResponse(text: String, expectedId: String): VnDetail? {
        val rows = parseObject(text).requiredArray("results").objects()
        if (rows.isEmpty()) return null
        val detail = rows.first().detail()
        if (detail.id != expectedId) fail()
        return detail
    }

    fun parseUlistPage(text: String): UlistPage {
        val root = parseObject(text)
        val more = if (!root.has("more") || root.isNull("more")) fail() else root.get("more") as? Boolean ?: fail()
        val entries = root.requiredArray("results").objects().map { row ->
            val id = row.requiredString("id").also { if (!VnId.matches(it)) fail() }
            UlistEntry(
                id = id,
                vote = row.voteOrNull(),
                labels = row.labels(),
                added = row.optionalLong("added"),
                lastmod = row.optionalLong("lastmod"),
                voted = row.optionalLong("voted"),
                vn = (row.get("vn") as? JSONObject ?: fail()).summary(idOverride = id),
            )
        }
        if (more && entries.isEmpty()) fail()
        return UlistPage(entries = entries, more = more)
    }

    fun parseBaselineResponse(text: String, expectedId: String): ListBaseline? {
        val rows = parseObject(text).requiredArray("results").objects()
        if (rows.isEmpty()) return null
        val row = rows.first()
        val id = row.requiredString("id")
        if (!VnId.matches(id) || id != expectedId) fail()
        return ListBaseline(
            id = id,
            vote = row.voteOrNull(),
            labels = row.labels(),
            lastmod = row.optionalLong("lastmod"),
            voted = row.optionalLong("voted"),
        )
    }

    fun parseLabelTable(text: String): LabelTable {
        val rows = parseObject(text).requiredArray("labels").objects()
        return LabelTable(
            rows.map { row ->
                UserLabel(
                    id = row.requiredInt("id"),
                    label = row.requiredString("label"),
                    isPrivate = row.optionalBoolean("private", false),
                )
            },
        )
    }

    fun searchRequest(query: String): String = JSONObject()
        .put("filters", JSONArray().put("search").put("=").put(query))
        .put(
            "fields",
            "id,title,alttitle,titles.lang,titles.title,titles.latin,titles.official,titles.main,released,rating,votecount,image.url,image.sexual,image.violence",
        )
        .put("sort", "searchrank")
        .put("results", 20)
        .put("page", 1)
        .toString()

    fun detailRequest(vnId: String): String = JSONObject()
        .put("filters", JSONArray().put("id").put("=").put(vnId))
        .put(
            "fields",
            "id,title,alttitle,titles.lang,titles.title,titles.latin,titles.official,titles.main,released,rating,votecount,length_minutes,description,image.url,image.sexual,image.violence,screenshots.url,screenshots.thumbnail,screenshots.sexual,screenshots.violence,developers.name,tags.id,tags.name,tags.rating,tags.spoiler",
        )
        .put("results", 1)
        .put("page", 1)
        .toString()

    fun ulistPageRequest(user: String, page: Int): String = JSONObject()
        .put("user", user)
        .put(
            "fields",
            "id,vote,labels.id,labels.label,added,lastmod,voted,vn.title,vn.alttitle,vn.titles.lang,vn.titles.title,vn.titles.latin,vn.titles.official,vn.titles.main,vn.released,vn.rating,vn.votecount,vn.image.url,vn.image.sexual,vn.image.violence",
        )
        .put("sort", "lastmod")
        .put("reverse", true)
        .put("results", 100)
        .put("page", page)
        .toString()

    fun baselineRequest(user: String, vnId: String): String = JSONObject()
        .put("user", user)
        .put("fields", "id,vote,labels.id,labels.label,lastmod,voted")
        .put("filters", JSONArray().put("id").put("=").put(vnId))
        .put("results", 1)
        .put("page", 1)
        .toString()

    fun patchRequest(patch: UlistPatch): String {
        val body = JSONObject()
        if (patch.labelsSet.isNotEmpty()) {
            body.put("labels_set", JSONArray().apply { patch.labelsSet.forEach(::put) })
        }
        if (patch.labelsUnset.isNotEmpty()) {
            body.put("labels_unset", JSONArray().apply { patch.labelsUnset.forEach(::put) })
        }
        if (patch.includeVote) {
            body.put("vote", patch.vote ?: JSONObject.NULL)
        }
        return body.toString()
    }
}
