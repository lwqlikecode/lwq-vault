package com.lwq.baoku.feature.vndb.api

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbJsonTest {
    private val token = "demo-demo0-demo0-demo-demo0-demo0-demo"

    @Test
    fun authInfoParsesThreeRequiredFieldsAndKeepsUnknownPermissions() {
        val info = VndbJson.parseAuthInfo(
            """{"id":"u12345","username":"example_user","permissions":["listread","listwrite","other"]}""",
        )
        assertEquals("u12345", info.id)
        assertEquals("example_user", info.username)
        assertEquals(listOf("listread", "listwrite", "other"), info.permissions)
    }

    @Test
    fun authInfoRejectsBadIdAndWrongPermissionsType() {
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseAuthInfo("""{"id":"123","username":"u","permissions":[]}""")
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseAuthInfo("""{"id":"u1","username":"u","permissions":"listread"}""")
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseAuthInfo("""{"id":"u1","username":"u"}""")
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseAuthInfo("""{"id":"u1","username":"","permissions":[]}""")
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseAuthInfo("""{"id":"u1","username":"   ","permissions":[]}""")
        }
    }

    @Test
    fun searchRequestMatchesContractAndNeverCarriesToken() {
        val body = JSONObject(VndbJson.searchRequest("沙耶"))
        assertEquals("search", body.getJSONArray("filters").getString(0))
        assertEquals("=", body.getJSONArray("filters").getString(1))
        assertEquals("沙耶", body.getJSONArray("filters").getString(2))
        assertEquals("searchrank", body.getString("sort"))
        assertEquals(20, body.getInt("results"))
        assertEquals(1, body.getInt("page"))
        assertFalse(body.has("count"))
        assertFalse(body.toString().contains(token))
    }

    @Test
    fun detailRequestCoversSensitiveImageAndSpoilerTags() {
        val body = JSONObject(VndbJson.detailRequest("v17"))
        assertEquals("id", body.getJSONArray("filters").getString(0))
        assertEquals("v17", body.getJSONArray("filters").getString(2))
        assertEquals(1, body.getInt("results"))
        assertEquals(1, body.getInt("page"))
        val fields = body.getString("fields").split(",")
        assertTrue(fields.containsAll(listOf("image.sexual", "image.violence", "tags.spoiler", "tags.id")))
    }

    @Test
    fun searchSummaryParsesNullableFieldsAndStrictImageValues() {
        val results = VndbJson.parseSearchResults(
            """{"results":[{"id":"v17","title":"沙耶之歌","alttitle":null,"released":null,"rating":null,"votecount":null,"image":{"url":"https://t.vndb.org/c/1.jpg","sexual":1.0,"violence":1.0}}],"more":false}""",
        )
        assertEquals(1, results.size)
        assertEquals("v17", results.single().id)
        assertNull(results.single().alttitle)
        assertEquals(1.0, results.single().image!!.sexual!!, 0.0)
        assertEquals(1.0, results.single().image!!.violence!!, 0.0)
        val wrongSexual = VndbJson.parseSearchResults(
            """{"results":[{"id":"v18","title":"x","image":{"url":null,"sexual":"unknown","violence":1.0}}]}""",
        ).single().image!!
        assertTrue(wrongSexual.sexual!!.isNaN())
        assertEquals(1.0, wrongSexual.violence!!, 0.0)
        val wrongViolence = VndbJson.parseSearchResults(
            """{"results":[{"id":"v19","title":"x","image":{"url":null,"sexual":1.0,"violence":"unknown"}}]}""",
        ).single().image!!
        assertEquals(1.0, wrongViolence.sexual!!, 0.0)
        assertTrue(wrongViolence.violence!!.isNaN())
        val nullScores = VndbJson.parseSearchResults(
            """{"results":[{"id":"v20","title":"x","image":{"url":null,"sexual":null,"violence":null}}]}""",
        ).single().image!!
        assertNull(nullScores.sexual)
        assertNull(nullScores.violence)
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseSearchResults("""{"results":[{"id":"v17","title":"x","rating":"8.5"}]}""")
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseSearchResults("""{"results":[{"id":"v17","title":"x","votecount":"100"}]}""")
        }
    }

    @Test
    fun detailParsesOptionalTagsAndFailClosedSpoiler() {
        val detail = VndbJson.parseDetailResponse(
            """{"results":[{"id":"v17","title":"沙耶之歌","alttitle":"沙耶の唄","released":"2003","rating":8.5,"votecount":100,"length_minutes":null,"description":"纯文本","image":null,"developers":[{"name":"Nitro+"}],"tags":[{"id":"g1","name":"纯爱","rating":2.0,"spoiler":0},{"id":"g2","name":"猎奇","rating":1.0,"spoiler":2},{"id":"g3","name":"坏值","rating":1.0,"spoiler":"x"},{"id":"g4","name":"未知等级","rating":1.0,"spoiler":3}]}]}""",
            "v17",
        )!!
        assertEquals(listOf("Nitro+"), detail.developers)
        assertEquals(listOf(0, 2, null, null), detail.tags.map { it.spoiler })
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseDetailResponse("""{"results":[{"id":"v17","title":"x","tags":[{"id":"g1"}]}]}""", "v17")
        }
    }

    @Test
    fun detailRejectsMismatchedIdAndReturnsNullForEmptyResults() {
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseDetailResponse("""{"results":[{"id":"v18","title":"x"}]}""", "v17")
        }
        assertNull(VndbJson.parseDetailResponse("""{"results":[]}""", "v17"))
    }

    @Test
    fun ulistRequestsAlwaysCarryUserAndBaselineFilters() {
        val page = JSONObject(VndbJson.ulistPageRequest("u12345", 2))
        assertEquals("u12345", page.getString("user"))
        assertEquals(100, page.getInt("results"))
        assertEquals(2, page.getInt("page"))
        assertFalse(page.has("count"))
        val baseline = JSONObject(VndbJson.baselineRequest("u12345", "v17"))
        assertEquals("u12345", baseline.getString("user"))
        assertEquals("id", baseline.getJSONArray("filters").getString(0))
        assertEquals("v17", baseline.getJSONArray("filters").getString(2))
        assertEquals(1, baseline.getInt("results"))
    }

    @Test
    fun ulistPageRequiresBooleanMoreAndRejectsEmptyMorePage() {
        val one = """{"results":[{"id":"v17","vote":85,"labels":[{"id":2,"label":"Finished"},{"id":7,"label":"Voted"}],"added":1,"lastmod":2,"voted":3,"vn":{"title":"x","alttitle":null,"released":null,"rating":null,"votecount":null,"image":null}}],"more":true}"""
        val parsed = VndbJson.parseUlistPage(one)
        assertTrue(parsed.more)
        val entry = parsed.entries.single()
        assertEquals("v17", entry.id)
        assertEquals("v17", entry.vn.id)
        assertEquals(entry.id, entry.vn.id)
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseUlistPage(one.replace("\"more\":true", "\"more\":\"true\""))
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseUlistPage("""{"results":[],"more":true}""")
        }
    }

    @Test
    fun ulistVoteRejectsOutOfRangeAndBaselineEmptyMeansNotInList() {
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseBaselineResponse(
                """{"results":[{"id":"v17","vote":9,"labels":[],"lastmod":null,"voted":null}]}""",
                "v17",
            )
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseBaselineResponse(
                """{"results":[{"id":"v18","vote":85,"labels":[],"lastmod":null,"voted":null}]}""",
                "v17",
            )
        }
        assertNull(VndbJson.parseBaselineResponse("""{"results":[]}""", "v17"))
        val baseline = VndbJson.parseBaselineResponse(
            """{"results":[{"id":"v17","vote":85,"labels":[{"id":2,"label":"Finished"}],"lastmod":2,"voted":3}]}""",
            "v17",
        )!!
        assertEquals(85, baseline.vote)
        assertEquals(listOf(2), baseline.labels.map { it.id })
    }

    @Test
    fun labelTableParsesPrivateAndUnknownIdsWithoutDroppingThem() {
        val table = VndbJson.parseLabelTable(
            """{"labels":[{"id":1,"label":"Playing"},{"id":7,"label":"Voted","private":false},{"id":99,"label":"自定义","private":true}]}""",
        )
        assertEquals(listOf(1, 7, 99), table.labels.map { it.id })
        assertTrue(table.labels.last().isPrivate)
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseLabelTable("""{"labels":[{"id":"1","label":"Playing"}]}""")
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseLabelTable("""{"labels":[{"id":1,"label":"Playing","private":"true"}]}""")
        }
    }

    @Test
    fun patchBodyOnlyContainsChangedAllowedKeys() {
        val body = JSONObject(
            VndbJson.patchRequest(UlistPatch(labelsSet = listOf(2), labelsUnset = listOf(1), vote = 85, includeVote = true)),
        )
        assertEquals(listOf(2), body.getJSONArray("labels_set").let { a -> (0 until a.length()).map { a.getInt(it) } })
        assertEquals(listOf(1), body.getJSONArray("labels_unset").let { a -> (0 until a.length()).map { a.getInt(it) } })
        assertEquals(85, body.getInt("vote"))
        assertEquals(setOf("labels_set", "labels_unset", "vote"), body.keySet())
        val clear = JSONObject(VndbJson.patchRequest(UlistPatch(vote = null, includeVote = true)))
        assertEquals(setOf("vote"), clear.keySet())
        assertTrue(clear.isNull("vote"))
        val draft = JSONObject(VndbJson.patchRequest(UlistPatch(vote = 85)))
        assertFalse(draft.has("vote"))
        assertTrue(draft.keySet().isEmpty())
        val noKeys = JSONObject(VndbJson.patchRequest(UlistPatch()))
        assertTrue(noKeys.keySet().isEmpty())
    }

    @Test
    fun malformedJsonIsParseFailureNotAnEmptyList() {
        assertThrows(VndbError.ParseFailure::class.java) { VndbJson.parseSearchResults("not json") }
        assertThrows(VndbError.ParseFailure::class.java) { VndbJson.parseSearchResults("""{"results":{}}""") }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseSearchResults("""{"results":[{"id":"v17","title":3}]}""")
        }
    }

    @Test
    fun newRequestsCarryLanguageTitlesAndScreenshotFields() {
        val searchFields = JSONObject(VndbJson.searchRequest("x")).getString("fields").split(",")
        assertTrue(
            searchFields.containsAll(
                listOf("titles.lang", "titles.title", "titles.latin", "titles.official", "titles.main"),
            ),
        )
        assertFalse(searchFields.any { it.contains("screenshots") })

        val detailFields = JSONObject(VndbJson.detailRequest("v105")).getString("fields").split(",")
        assertTrue(
            detailFields.containsAll(
                listOf(
                    "titles.lang",
                    "titles.title",
                    "screenshots.url",
                    "screenshots.thumbnail",
                    "screenshots.sexual",
                    "screenshots.violence",
                ),
            ),
        )

        val ulistFields = JSONObject(VndbJson.ulistPageRequest("u12345", 1)).getString("fields").split(",")
        assertTrue(
            ulistFields.containsAll(
                listOf("vn.titles.lang", "vn.titles.title", "vn.titles.latin", "vn.titles.official", "vn.titles.main"),
            ),
        )
        assertFalse(ulistFields.any { it.contains("screenshots") })
    }

    @Test
    fun detailParsesTitlesAndScreenshotsAndKeepsOldResponsesCompatible() {
        val detail = VndbJson.parseDetailResponse(
            """{"results":[{"id":"v105","title":"Killer Queen","alttitle":"キラークイーン","titles":[{"lang":"ja","title":"キラークイーン","latin":"Killer Queen","official":true,"main":true},{"lang":"en","title":"Killer Queen","latin":null,"official":true,"main":false}],"screenshots":[{"url":"https://t.vndb.org/sf/1.jpg","thumbnail":"https://t.vndb.org/sf.t/1.jpg","sexual":2,"violence":0},{"url":"https://t.vndb.org/sf/2.jpg","thumbnail":null,"sexual":"unknown","violence":null}]}]}""",
            "v105",
        )!!
        assertEquals(2, detail.titles.size)
        assertEquals("ja", detail.titles[0].lang)
        assertEquals("キラークイーン", detail.titles[0].title)
        assertEquals("Killer Queen", detail.titles[0].latin)
        assertEquals(true, detail.titles[0].main)
        assertEquals(2, detail.screenshots.size)
        assertEquals("https://t.vndb.org/sf.t/1.jpg", detail.screenshots[0].thumbnail)
        assertEquals(2.0, detail.screenshots[0].sexual!!, 0.0)
        assertTrue(detail.screenshots[1].sexual!!.isNaN())
        assertNull(detail.screenshots[1].violence)

        val old = VndbJson.parseDetailResponse("""{"results":[{"id":"v17","title":"x"}]}""", "v17")!!
        assertTrue(old.titles.isEmpty())
        assertTrue(old.screenshots.isEmpty())

        val search = VndbJson.parseSearchResults(
            """{"results":[{"id":"v105","title":"Killer Queen","titles":[{"lang":"ja","title":"キラークイーン"}]}]}""",
        ).single()
        assertEquals("ja", search.titles.single().lang)
    }

    @Test
    fun malformedTitlesAndScreenshotsAreRejected() {
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseSearchResults("""{"results":[{"id":"v17","title":"x","titles":"bad"}]}""")
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseSearchResults("""{"results":[{"id":"v17","title":"x","titles":[{}]}]}""")
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseDetailResponse(
                """{"results":[{"id":"v17","title":"x","screenshots":{}}]}""",
                "v17",
            )
        }
        assertThrows(VndbError.ParseFailure::class.java) {
            VndbJson.parseDetailResponse(
                """{"results":[{"id":"v17","title":"x","screenshots":[{"url":3}]}]}""",
                "v17",
            )
        }
    }
}
