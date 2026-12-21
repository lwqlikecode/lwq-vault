# VNDB 账号与个人列表实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 `:feature:vndb` 中交付可公开搜索/查看视觉小说、可验证并保存 VNDB token、可读取个人列表与标签，并仅从详情页以 `PATCH /ulist/{vnId}` 写回且强制重读的独立工具箱模块。

**Architecture:** 新模块按 `ui → data → api`、`ui → domain`、`data → auth` 单向依赖；`VndbRepository` 是当前账号代际内个人状态的唯一来源，`VndbApiClient` 只经 `VndbRemote` 暴露网络能力，传输使用 `HttpURLConnection`、编解码使用平台 `org.json`、封面使用 `BitmapFactory` 与有界内存缓存。既有文件只改 `settings.gradle.kts`、`app/build.gradle.kts`、`app/src/main/java/com/lwq/baoku/BaokuApp.kt` 三处装配，其余变化都在 `feature/vndb/` 与 `PROGRESS.md`、`BACKLOG.md`。

**Tech Stack:** Kotlin 2.4.21、Android Gradle Plugin 9.4.1、Compose BOM 2026.11.01、Navigation Compose 2.10.2、Lifecycle 2.11.1、`HttpURLConnection`、`org.json`、Android Keystore AES-256-GCM、JUnit 4.13.2、Robolectric 4.14.1、`com.sun.net.httpserver.HttpServer`。

---

## 0. 执行前检查与硬边界

在仓库根目录 `D:\codex\lwq-vault` 执行：

```powershell
git rev-parse --abbrev-ref HEAD
git status --short
git log -1 --oneline
```

预期：分支为 `feature/vndb-account`；`git status --short` 无输出；HEAD 为 `baf5ef9 文档：设计 VNDB 账号与个人列表`。任何一项不符就停止并向主会话报告，不修改、不暂存、不清理工作树。

固定约束：

- 每个 Task 先写测试、实际运行并看到预期 RED，再写最小实现并看到 GREEN；不得把“编译失败”以外的失败当成 RED，除非该步明确预期未解析符号。
- 所有测试只访问 `127.0.0.1` 的临时 `HttpServer`，token 只用 `demo-demo0-demo0-demo-demo0-demo0-demo`，账号只用虚构的 `u12345` / `example_user`。自动化步骤不访问 `api.vndb.org`，不调用真实 PATCH。
- 只允许新增 `feature/vndb/` 与 `docs/superpowers/plans/2026-12-21-vndb-account.md`，只允许修改 `settings.gradle.kts`、`app/build.gradle.kts`、`app/src/main/java/com/lwq/baoku/BaokuApp.kt`、`PROGRESS.md`、`BACKLOG.md`。不改 Room、版本目录、镜像、`core:*`、其他 feature、`app` 的其余文件。
- 不引入 Coil、Retrofit、Ktor、OkHttp、Glide、Picasso、Gson、Moshi、kotlinx.serialization、coroutines-test 或任何新运行库。测试只新增 `testImplementation(libs.junit)` 与 `testImplementation(libs.robolectric)`。
- UI 只用 `Lwq*` 公共组件与 `LocalLwqTokens.current`；不出现 `MaterialTheme`、`MiuixTheme`、`BaTheme`、`when (skin)`、十六进制颜色字面量或 `isSystemInDarkTheme`。
- 每步命令都在仓库根目录执行；PowerShell 使用 `.\gradlew`。首次需要时加 `--offline` 只用于避免网络抖动，最终门禁不加 `--offline`。
- 每个 Task 末尾提交只包含该 Task 的文件；提交前运行 `git diff --check` 与 `git status --short`。

## 1. 文件结构

新模块文件：

```text
feature/vndb/
├── build.gradle.kts
├── src/main/AndroidManifest.xml
├── src/main/java/com/lwq/baoku/feature/vndb/
│   ├── VndbTool.kt
│   ├── VndbRoutes.kt
│   ├── api/VndbError.kt
│   ├── api/VndbModels.kt
│   ├── api/VndbJson.kt
│   ├── api/VndbTransport.kt
│   ├── api/VndbRemote.kt
│   ├── api/VndbApiClient.kt
│   ├── api/CoverLoader.kt
│   ├── auth/VndbTokenEnvelope.kt
│   ├── auth/VndbTokenStore.kt
│   ├── auth/VndbSession.kt
│   ├── domain/VndbDomain.kt
│   ├── domain/VndbEditState.kt
│   ├── data/VndbRepository.kt
│   ├── ui/VndbUi.kt
│   ├── ui/VndbEntryScreen.kt
│   ├── ui/VndbAccountScreen.kt
│   ├── ui/VndbSearchScreen.kt
│   ├── ui/VndbMineScreen.kt
│   ├── ui/VndbDetailScreen.kt
│   └── ui/VndbEditSheet.kt
└── src/test/java/com/lwq/baoku/feature/vndb/
    ├── api/VndbJsonTest.kt
    ├── api/VndbPublicApiTest.kt
    ├── api/VndbPersonalApiTest.kt
    ├── api/CoverLoaderTest.kt
    ├── auth/VndbTokenEnvelopeTest.kt
    ├── auth/VndbTokenStoreTest.kt
    ├── domain/VndbDomainTest.kt
    ├── domain/VndbEditStateMachineTest.kt
    ├── data/VndbRepositoryReadTest.kt
    ├── data/VndbRepositoryWriteTest.kt
    ├── ui/VndbUiTextTest.kt
    ├── ui/VndbSearchLogicTest.kt
    ├── ui/VndbEditDraftTest.kt
    ├── VndbRoutesTest.kt
    ├── VndbToolRouteContractTest.kt
    └── VndbBoundaryTest.kt
```

既有文件改动仅：

- `settings.gradle.kts`：在 `include(":feature:settings")` 后加 `include(":feature:vndb")`。
- `app/build.gradle.kts`：在 `implementation(project(":feature:settings"))` 后加 `implementation(project(":feature:vndb"))`。
- `app/src/main/java/com/lwq/baoku/BaokuApp.kt`：导入 `VndbTool`，在 `toolEntries` 的 `CorpusTool()` 后加 `VndbTool()`。
- `PROGRESS.md`、`BACKLOG.md`：只追加 VNDB 进度与遗留验收条目。

---

### Task 1: 模块骨架、严格模型与 JSON 编解码

**Files:**
- Create: `feature/vndb/build.gradle.kts`
- Create: `feature/vndb/src/main/AndroidManifest.xml`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbError.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbModels.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbJson.kt`
- Modify: `settings.gradle.kts`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/VndbJsonTest.kt`

- [ ] **Step 1: 写失败测试，先钉死严格读法与请求体**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/VndbJsonTest.kt`：

```kotlin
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
    }

    @Test
    fun detailParsesOptionalTagsAndFailClosedSpoiler() {
        val detail = VndbJson.parseDetailResponse(
            """{"results":[{"id":"v17","title":"沙耶之歌","alttitle":"沙耶の唄","released":"2003","rating":8.5,"votecount":100,"length_minutes":null,"description":"纯文本","image":null,"developers":[{"name":"Nitro+"}],"tags":[{"id":"g1","name":"纯爱","rating":2.0,"spoiler":0},{"id":"g2","name":"猎奇","rating":1.0,"spoiler":2},{"id":"g3","name":"坏值","rating":1.0,"spoiler":"x"}]}]}""",
            "v17",
        )!!
        assertEquals(listOf("Nitro+"), detail.developers)
        assertEquals(listOf(0, 2, null), detail.tags.map { it.spoiler })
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
        val one = """{"results":[{"id":"v17","vote":85,"labels":[{"id":2,"label":"Finished"},{"id":7,"label":"Voted"}],"added":1,"lastmod":2,"voted":3,"vn":{"id":"v17","title":"x","alttitle":null,"released":null,"rating":null,"votecount":null,"image":null}}],"more":true}"""
        assertTrue(VndbJson.parseUlistPage(one).more)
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
}
```

- [ ] **Step 2: 运行测试确认 RED**

先只创建 `feature/vndb/build.gradle.kts`、空 `AndroidManifest.xml` 并在 `settings.gradle.kts` 增加 `include(":feature:vndb")`，让测试源集存在；此时生产类尚未创建。

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.api.VndbJsonTest"`
Expected: FAIL，编译错误包含 `Unresolved reference: VndbJson`、`Unresolved reference: VndbError` 等；不是测试断言通过。

- [ ] **Step 3: 写模块构建文件与严格模型**

`feature/vndb/build.gradle.kts`：

```kotlin
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.lwq.baoku.feature.vndb"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 26
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(project(":core:feature-api"))
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
```

`feature/vndb/src/main/AndroidManifest.xml`：

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android" />
```

`settings.gradle.kts` 只在 `include(":feature:settings")` 后加一行：

```kotlin
include(":feature:vndb")
```

`feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbError.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.api

enum class NetworkFailureKind { Timeout, Dns, Tls, Connection, Unknown }

sealed class VndbError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    data object Unauthorized : VndbError("unauthorized")
    data object Forbidden : VndbError("forbidden")
    data object RateLimited : VndbError("rate limited")
    data class HttpFailure(val status: Int, val detail: String? = null) : VndbError("HTTP $status")
    data class NetworkFailure(
        val kind: NetworkFailureKind,
        override val cause: Throwable? = null,
    ) : VndbError("network: ${kind.name}", cause)
    data object ParseFailure : VndbError("parse failure")
    data object Cancelled : VndbError("cancelled")
    data object InvalidInput : VndbError("invalid input")
    data object StorageFailure : VndbError("storage failure")
}

fun VndbError.userMessage(): String = when (this) {
    VndbError.Unauthorized -> "token 无效或已失效，请到账号页更换"
    VndbError.Forbidden -> "token 权限不足或无权访问该内容"
    VndbError.RateLimited -> "请求过于频繁，请稍后再试"
    is VndbError.HttpFailure -> "请求失败（HTTP $status）"
    is VndbError.NetworkFailure -> "网络连接失败，请检查网络后重试"
    VndbError.ParseFailure -> "响应内容无法解析"
    VndbError.Cancelled -> "请求已取消"
    VndbError.InvalidInput -> "输入内容无效"
    VndbError.StorageFailure -> "凭据保存失败，请重试"
}
```

`feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbModels.kt`：

```kotlin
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

data class VnSummary(
    val id: String,
    val title: String,
    val alttitle: String?,
    val released: String?,
    val rating: Double?,
    val votecount: Int?,
    val image: CoverInfo?,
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
    val includeVote: Boolean = false,
)
```

- [ ] **Step 4: 写 `VndbJson` 严格编解码**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbJson.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.api

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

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

    private fun integer(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
        else -> null
    }

    private fun JSONObject.requiredArray(name: String): JSONArray {
        if (!has(name) || isNull(name)) fail()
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

    private fun JSONObject.summary(): VnSummary = VnSummary(
        id = requiredString("id").also { if (!VnId.matches(it)) fail() },
        title = requiredString("title"),
        alttitle = optionalString("alttitle"),
        released = optionalString("released"),
        rating = optionalDouble("rating"),
        votecount = optionalInt("votecount"),
        image = cover(),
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
            UlistEntry(
                id = row.requiredString("id").also { if (!VnId.matches(it)) fail() },
                vote = row.voteOrNull(),
                labels = row.labels(),
                added = row.optionalLong("added"),
                lastmod = row.optionalLong("lastmod"),
                voted = row.optionalLong("voted"),
                vn = (row.get("vn") as? JSONObject ?: fail()).summary(),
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
            "id,title,alttitle,released,rating,votecount,image.url,image.sexual,image.violence",
        )
        .put("sort", "searchrank")
        .put("results", 20)
        .put("page", 1)
        .toString()

    fun detailRequest(vnId: String): String = JSONObject()
        .put("filters", JSONArray().put("id").put("=").put(vnId))
        .put(
            "fields",
            "id,title,alttitle,released,rating,votecount,length_minutes,description,image.url,image.sexual,image.violence,developers.name,tags.id,tags.name,tags.rating,tags.spoiler",
        )
        .put("results", 1)
        .put("page", 1)
        .toString()

    fun ulistPageRequest(user: String, page: Int): String = JSONObject()
        .put("user", user)
        .put(
            "fields",
            "id,vote,labels.id,labels.label,added,lastmod,voted,vn.title,vn.alttitle,vn.released,vn.rating,vn.votecount,vn.image.url,vn.image.sexual,vn.image.violence",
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
```

- [ ] **Step 5: 运行测试确认 GREEN**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.api.VndbJsonTest"`
Expected: `BUILD SUCCESSFUL`；XML 报告中 `tests="13" failures="0" errors="0"`（若 Robolectric 首次下载依赖导致耗时，等待退出码，不把超时当通过）。

- [ ] **Step 6: 提交**

```powershell
git diff --check
git add settings.gradle.kts feature/vndb/build.gradle.kts feature/vndb/src/main/AndroidManifest.xml feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/VndbJsonTest.kt
git commit -m "功能：建立 VNDB 模块与严格 JSON 合约"
```

---

### Task 2: 传输层与公开 API（authinfo、搜索、详情）

**Files:**
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbTransport.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbRemote.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbApiClient.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/VndbPublicApiTest.kt`

- [ ] **Step 1: 写失败测试，覆盖真实 HttpURLConnection 合约**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/VndbPublicApiTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.api

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class VndbPublicApiTest {
    private data class Recorded(
        val method: String,
        val path: String,
        val authorization: String?,
        val contentType: String?,
        val body: String,
    )

    private lateinit var server: HttpServer
    private lateinit var base: String
    private val requests = mutableListOf<Recorded>()
    private var targetHits = 0
    private var responder: (Recorded, HttpExchange) -> Unit = { _, exchange -> exchange.reply(200, "{}") }
    private val token = "demo-demo0-demo0-demo-demo0-demo0-demo"

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/kana") { exchange ->
            val recorded = Recorded(
                method = exchange.requestMethod,
                path = exchange.requestURI.path,
                authorization = exchange.requestHeaders.getFirst("Authorization"),
                contentType = exchange.requestHeaders.getFirst("Content-Type"),
                body = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) },
            )
            requests += recorded
            try {
                responder(recorded, exchange)
            } catch (_: IOException) {
                // 超时测试里客户端先放弃，服务端随后写失败是预期现象。
            } finally {
                runCatching { exchange.close() }
            }
        }
        server.createContext("/redirected") { exchange ->
            targetHits += 1
            exchange.reply(200, "{}")
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}/kana"
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    private fun HttpExchange.reply(status: Int, body: String, headers: Map<String, String> = emptyMap()) {
        headers.forEach { (key, value) -> responseHeaders.add(key, value) }
        val bytes = body.toByteArray(Charsets.UTF_8)
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
    }

    private fun client(readTimeoutMs: Int = 2_000): VndbApiClient =
        VndbApiClient(VndbTransport(base, readTimeoutMs = readTimeoutMs)) { token }

    @Test
    fun authInfoUsesGetAndTokenHeaderOnly() = runBlocking {
        responder = { _, exchange ->
            exchange.reply(200, """{"id":"u12345","username":"example_user","permissions":["listread"]}""")
        }
        val info = client().authInfo(token)
        assertEquals("u12345", info.id)
        val request = requests.single()
        assertEquals("GET", request.method)
        assertEquals("/kana/authinfo", request.path)
        assertEquals("Token $token", request.authorization)
        assertEquals("", request.body)
    }

    @Test
    fun searchPostsJsonWithoutAuthorizationAndWithoutCount() = runBlocking {
        responder = { _, exchange ->
            exchange.reply(200, """{"results":[{"id":"v17","title":"沙耶之歌"}],"more":false}""")
        }
        val result = client().searchVn("沙耶")
        assertEquals("沙耶之歌", result.single().title)
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("/kana/vn", request.path)
        assertNull(request.authorization)
        assertEquals("application/json", request.contentType)
        assertFalse(request.body.contains("\"count\""))
        assertTrue(request.body.contains("\"search\""))
    }

    @Test
    fun detailPostsIdFilterAndReturnsNullWhenMissing() = runBlocking {
        responder = { _, exchange ->
            exchange.reply(200, """{"results":[{"id":"v17","title":"沙耶之歌","tags":[]}]}""")
        }
        val detail = client().vnDetail("v17")!!
        assertEquals("v17", detail.id)
        assertTrue(requests.single().body.contains("\"v17\""))

        responder = { _, exchange -> exchange.reply(200, """{"results":[]}""") }
        assertNull(client().vnDetail("v404"))
    }

    @Test
    fun nonSuccessStatusesMapToExplicitErrors() = runBlocking {
        val expected = listOf(
            401 to VndbError.Unauthorized,
            403 to VndbError.Forbidden,
            429 to VndbError.RateLimited,
        )
        for ((status, error) in expected) {
            responder = { _, exchange -> exchange.reply(status, "denied") }
            try {
                client().searchVn("x")
                fail("expected $status to fail")
            } catch (actual: VndbError) {
                assertEquals(error, actual)
            }
        }
        responder = { _, exchange -> exchange.reply(500, "server exploded") }
        val failure = try {
            client().searchVn("x")
            fail("expected 500 to fail")
            error("unreachable")
        } catch (actual: VndbError.HttpFailure) {
            actual
        }
        assertEquals(500, failure.status)
        assertEquals("server exploded", failure.detail)
    }

    @Test
    fun redirectsAreNotFollowedAndAuthorizationNeverLeavesTheApiHost() = runBlocking {
        responder = { _, exchange ->
            exchange.reply(302, "", mapOf("Location" to "http://127.0.0.1:${server.address.port}/redirected"))
        }
        val failure = try {
            client().authInfo(token)
            fail("expected redirect to fail")
            error("unreachable")
        } catch (actual: VndbError.HttpFailure) {
            actual
        }
        assertEquals(302, failure.status)
        assertEquals(0, targetHits)
        assertEquals(1, requests.size)
    }

    @Test
    fun errorDetailRedactsEchoedTokenAndIsTruncated() = runBlocking {
        responder = { _, exchange -> exchange.reply(500, "echo $token " + "x".repeat(600)) }
        val failure = try {
            client().authInfo(token)
            fail("expected failure")
            error("unreachable")
        } catch (actual: VndbError.HttpFailure) {
            actual
        }
        assertFalse(failure.detail!!.contains(token))
        assertTrue(failure.detail!!.contains("[已脱敏]"))
        assertTrue(failure.detail!!.length <= 300)
        assertFalse(failure.userMessage().contains(token))
    }

    @Test
    fun timeoutAndBadJsonAreClassified() = runBlocking {
        responder = { _, exchange ->
            Thread.sleep(300)
            exchange.reply(200, "{}")
        }
        val timeout = try {
            client(readTimeoutMs = 80).searchVn("x")
            fail("expected timeout")
            error("unreachable")
        } catch (actual: VndbError.NetworkFailure) {
            actual
        }
        assertEquals(NetworkFailureKind.Timeout, timeout.kind)

        responder = { _, exchange -> exchange.reply(200, "not json") }
        try {
            client().searchVn("x")
            fail("expected parse failure")
        } catch (actual: VndbError.ParseFailure) {
            assertEquals(VndbError.ParseFailure, actual)
        }
    }
}
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.api.VndbPublicApiTest"`
Expected: FAIL，编译错误包含 `Unresolved reference: VndbApiClient`、`Unresolved reference: VndbTransport`。

- [ ] **Step 3: 写传输层与公开接口**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbTransport.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.api

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

class VndbTransport internal constructor(
    baseUrl: String,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 20_000,
    private val maxJsonBytes: Int = 8 * 1024 * 1024,
) {
    private val base = baseUrl.trimEnd('/')

    init {
        val uri = URI(base)
        val loopback = uri.host == "127.0.0.1" || uri.host == "::1" || uri.host == "localhost"
        require(uri.scheme == "https" || (uri.scheme == "http" && loopback)) {
            "VNDB 生产基址必须是 HTTPS；仅回环测试允许 HTTP"
        }
    }

    fun execute(
        method: String,
        path: String,
        body: String? = null,
        token: String? = null,
        expectedStatus: Int,
    ): String {
        val connection = URL(base + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (token != null) {
                connection.setRequestProperty("Authorization", "Token $token")
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            if (status != expectedStatus) {
                throw statusError(status, errorSnippet(connection, token))
            }
            if (status == 204) return ""
            return readLimited(connection.inputStream, maxJsonBytes).toString(Charsets.UTF_8)
        } catch (error: VndbError) {
            throw error
        } catch (error: SocketTimeoutException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Timeout, error)
        } catch (error: UnknownHostException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Dns, error)
        } catch (error: SSLException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Tls, error)
        } catch (error: IOException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Connection, error)
        } finally {
            connection.disconnect()
        }
    }

    private fun statusError(status: Int, detail: String?): VndbError = when (status) {
        401 -> VndbError.Unauthorized
        403 -> VndbError.Forbidden
        429 -> VndbError.RateLimited
        else -> VndbError.HttpFailure(status, detail)
    }

    private fun errorSnippet(connection: HttpURLConnection, token: String?): String? {
        val bytes = try {
            val stream = connection.errorStream ?: return null
            readLimited(stream, 16 * 1024)
        } catch (_: IOException) {
            return null
        }
        val raw = bytes.toString(Charsets.UTF_8)
        val redacted = if (token.isNullOrEmpty()) raw else raw.replace(token, "[已脱敏]")
        return redacted.take(300)
    }

    private fun readLimited(stream: InputStream, limit: Int): ByteArray {
        stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > limit) throw VndbError.ParseFailure
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
    }
}
```

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbRemote.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.api

interface VndbRemote {
    suspend fun authInfo(token: String): AuthInfo
    suspend fun searchVn(query: String): List<VnSummary>
    suspend fun vnDetail(vnId: String): VnDetail?
}
```

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbApiClient.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.api

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class VndbApiClient internal constructor(
    private val transport: VndbTransport,
    private val tokenProvider: () -> String?,
) : VndbRemote {
    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (error: VndbError) {
            throw error
        } catch (error: IOException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Connection, error)
        }
    }

    override suspend fun authInfo(token: String): AuthInfo = io {
        VndbJson.parseAuthInfo(
            transport.execute("GET", "/authinfo", token = token, expectedStatus = 200),
        )
    }

    override suspend fun searchVn(query: String): List<VnSummary> = io {
        VndbJson.parseSearchResults(
            transport.execute("POST", "/vn", body = VndbJson.searchRequest(query), expectedStatus = 200),
        )
    }

    override suspend fun vnDetail(vnId: String): VnDetail? = io {
        VndbJson.parseDetailResponse(
            transport.execute("POST", "/vn", body = VndbJson.detailRequest(vnId), expectedStatus = 200),
            vnId,
        )
    }

    companion object {
        fun production(tokenProvider: () -> String?): VndbApiClient =
            VndbApiClient(VndbTransport("https://api.vndb.org/kana"), tokenProvider)
    }
}
```

- [ ] **Step 4: 运行测试确认 GREEN**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.api.VndbPublicApiTest"`
Expected: `BUILD SUCCESSFUL`；XML 报告中 `tests="7" failures="0" errors="0"`。若超时用例偶发失败，先检查服务端线程是否被 `stop(0)` 中断，不放大超时到让测试变慢。

- [ ] **Step 5: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbTransport.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbRemote.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbApiClient.kt feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/VndbPublicApiTest.kt
git commit -m "功能：接通 VNDB 公开接口与安全传输"
```

---
### Task 3: 纯领域规则（权限、评分、标签差分、内容安全、状态机、路由常量）

**Files:**
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/domain/VndbDomain.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/domain/VndbEditState.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/VndbRoutes.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/domain/VndbDomainTest.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/domain/VndbEditStateMachineTest.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/VndbRoutesTest.kt`

- [ ] **Step 1: 写失败测试，先钉死四条产品判定与边界**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/domain/VndbDomainTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.domain

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.CoverInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.UserLabel
import com.lwq.baoku.feature.vndb.api.VnTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertEquals(VndbAccess(true, true), AuthInfo("u1", "a", listOf("listread", "listwrite")).access())
        assertEquals(VndbAccess(true, true), AuthInfo("u1", "a", listOf("listwrite", "listread", "x")).access())
    }

    @Test
    fun voteInputRoundTripsBoundariesAndRejectsPrecisionNoise() {
        assertEquals(VoteInputResult.Valid(10), parseVoteInput("1.0"))
        assertEquals(VoteInputResult.Valid(85), parseVoteInput("8.5"))
        assertEquals(VoteInputResult.Valid(100), parseVoteInput("10.0"))
        assertEquals(VoteInputResult.Valid(15), parseVoteInput("1.5"))
        assertEquals(VoteInputResult.Valid(null), parseVoteInput(""))
        assertEquals("8.5", voteToUi(85))
        assertEquals("", voteToUi(null))
        listOf("0", "10.1", "10.01", "-1", "abc", "1.55", "1.").forEach { bad ->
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
            PatchPlan.Ready(UlistPatch(labelsSet = listOf(2, 5), labelsUnset = listOf(1), vote = 85, includeVote = false)),
            plan,
        )
        val serialized = plan as PatchPlan.Ready
        assertFalse(serialized.patch.labelsSet.contains(7))
        assertFalse(serialized.patch.labelsUnset.contains(7))
        assertFalse(serialized.patch.labelsUnset.contains(55))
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
            PatchPlan.Ready(UlistPatch(labelsSet = emptyList(), labelsUnset = listOf(2), vote = null, includeVote = true)),
            plan,
        )
    }

    @Test
    fun noChangeAndInvalidInputsNeverConstructPatch() {
        val baseline = ListBaseline("v17", 85, listOf(ListLabel(2, "Finished")), null, null)
        assertEquals(
            PatchPlan.NoChange,
            buildPatch(baseline, FavoriteDraft(2, emptySet(), "8.5"), table),
        )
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
        assertTrue(CoverInfo("https://x/1.jpg", null, 0.0).requiresMask())
        assertTrue(CoverInfo("https://x/1.jpg", Double.NaN, 0.0).requiresMask())
        assertFalse(CoverInfo(null, 2.0, 2.0).requiresMask())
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
}
```

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/domain/VndbEditStateMachineTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.domain

import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.VndbError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbEditStateMachineTest {
    private val draft = FavoriteDraft(2, setOf(5), "8.5")
    private val baseline = ListBaseline("v17", 85, emptyList(), null, null)

    private fun editing(): EditState = reduceEdit(EditState.Closed, EditEvent.Start(draft))

    @Test
    fun onlyEditingCanStartAndDraftChangesStayLocal() {
        assertEquals(EditState.Editing(draft), editing())
        assertEquals(EditState.Closed, reduceEdit(EditState.Closed, EditEvent.Save))
        val changed = draft.copy(statusId = 5)
        assertEquals(EditState.Editing(changed), reduceEdit(editing(), EditEvent.DraftChanged(changed)))
    }

    @Test
    fun savingAndRereadingBlockSecondSaveAndDismiss() {
        val saving = reduceEdit(editing(), EditEvent.Save)
        assertTrue(saving is EditState.Saving)
        assertEquals(saving, reduceEdit(saving, EditEvent.Save))
        assertEquals(saving, reduceEdit(saving, EditEvent.Dismiss))
        val rereading = reduceEdit(saving, EditEvent.PatchAccepted)
        assertTrue(rereading is EditState.Rereading)
        assertEquals(rereading, reduceEdit(rereading, EditEvent.Save))
        assertEquals(rereading, reduceEdit(rereading, EditEvent.Dismiss))
    }

    @Test
    fun successRequiresAcceptedPatchThenBaseline() {
        val saving = reduceEdit(editing(), EditEvent.Save)
        val rereading = reduceEdit(saving, EditEvent.PatchAccepted)
        val succeeded = reduceEdit(rereading, EditEvent.RereadSucceeded(baseline))
        assertTrue(succeeded is EditState.Succeeded)
        assertEquals(EditState.Closed, reduceEdit(succeeded, EditEvent.ExitFinished))
        assertEquals(rereading, reduceEdit(saving, EditEvent.RereadSucceeded(baseline)))
    }

    @Test
    fun failuresPreserveDraftAndAuthFailureIsDistinct() {
        val saving = reduceEdit(editing(), EditEvent.Save)
        val failed = reduceEdit(saving, EditEvent.PatchRejected(VndbError.HttpFailure(500)))
        assertTrue(failed is EditState.Failed)
        assertEquals(EditState.Saving(draft), reduceEdit(failed, EditEvent.Save))
        val auth = reduceEdit(saving, EditEvent.PatchRejected(VndbError.Unauthorized))
        assertTrue(auth is EditState.AuthFailed)
        assertEquals(EditState.Saving(draft), reduceEdit(auth, EditEvent.Save))
        val rereading = reduceEdit(saving, EditEvent.PatchAccepted)
        val refreshFailed = reduceEdit(rereading, EditEvent.RereadFailed)
        assertTrue(refreshFailed is EditState.RefreshFailed)
        assertEquals(refreshFailed, reduceEdit(refreshFailed, EditEvent.Save))
        assertEquals(EditState.Rereading(draft), reduceEdit(refreshFailed, EditEvent.RetryRead))
        assertEquals(EditState.Closed, reduceEdit(refreshFailed, EditEvent.Dismiss))
    }

    @Test
    fun closingFromEditingDiscardsDraftAndRefreshRetryCanSucceed() {
        assertEquals(EditState.Closed, reduceEdit(editing(), EditEvent.Dismiss))
        val saving = reduceEdit(editing(), EditEvent.Save)
        val rereading = reduceEdit(saving, EditEvent.PatchAccepted)
        val refreshFailed = reduceEdit(rereading, EditEvent.RereadFailed)
        val retry = reduceEdit(refreshFailed, EditEvent.RetryRead)
        assertEquals(EditState.Succeeded(baseline), reduceEdit(retry, EditEvent.RereadSucceeded(baseline)))
    }
}
```

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/VndbRoutesTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbRoutesTest {
    @Test
    fun fiveRoutesSharePrefixAndDetailIsParameterized() {
        val expected = setOf(
            "toolbox/vndb",
            "toolbox/vndb/search",
            "toolbox/vndb/mine",
            "toolbox/vndb/account",
            "toolbox/vndb/detail/{vnId}",
        )
        assertEquals(expected, VndbRoutes.immersiveRoutes)
        assertEquals("toolbox/vndb/detail/v17", VndbRoutes.detail("v17"))
        assertTrue(VndbRoutes.immersiveRoutes.all { it.startsWith("toolbox/vndb") })
    }

    @Test
    fun vnIdValidationRejectsEmptyTraversalAndWrongPrefix() {
        assertTrue(VndbRoutes.isValidVnId("v17"))
        assertTrue(VndbRoutes.isValidVnId("v123456"))
        listOf("", "17", "V17", "v", "v17/../x", "v17?x=1", "v17 ").forEach {
            assertFalse("must reject $it", VndbRoutes.isValidVnId(it))
        }
    }
}
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.domain.VndbDomainTest" --tests "com.lwq.baoku.feature.vndb.domain.VndbEditStateMachineTest" --tests "com.lwq.baoku.feature.vndb.VndbRoutesTest"`
Expected: FAIL，未解析 `VndbAccess`、`parseVoteInput`、`buildPatch`、`reduceEdit`、`VndbRoutes`。

- [ ] **Step 3: 写领域纯函数**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/domain/VndbDomain.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.domain

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.CoverInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.UserLabel
import com.lwq.baoku.feature.vndb.api.VnTag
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
    fun safe(value: Double?): Boolean = value != null && value.isFinite() && value <= SensitiveCoverThreshold
    return !(safe(cover.sexual) && safe(cover.violence))
}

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

fun voteToUi(vote: Int?): String = vote?.let { String.format(Locale.US, "%.1f", it / 10.0) } ?: ""

fun writableLabelIds(table: LabelTable): Set<Int> =
    table.labels.map { it.id }.filter { it != 0 && it != VotedLabelId }.toSet()

fun statusOptions(table: LabelTable): List<UserLabel> =
    table.labels.filter { it.id in StatusLabelIds }.distinctBy { it.id }

fun otherOptions(table: LabelTable): List<UserLabel> {
    val writable = writableLabelIds(table)
    return table.labels.filter { it.id in writable && it.id !in StatusLabelIds }.distinctBy { it.id }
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
    val baselineVote = baseline?.vote
    val voteChanged = vote != baselineVote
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
```

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/domain/VndbEditState.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.domain

import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.VndbError

sealed interface EditState {
    data object Closed : EditState
    data class Editing(val draft: FavoriteDraft) : EditState
    data class Saving(val draft: FavoriteDraft) : EditState
    data class Failed(val draft: FavoriteDraft, val error: VndbError) : EditState
    data class AuthFailed(val draft: FavoriteDraft, val error: VndbError) : EditState
    data class Rereading(val draft: FavoriteDraft) : EditState
    data class RefreshFailed(val draft: FavoriteDraft) : EditState
    data class Succeeded(val baseline: ListBaseline) : EditState
}

sealed interface EditEvent {
    data class Start(val draft: FavoriteDraft) : EditEvent
    data class DraftChanged(val draft: FavoriteDraft) : EditEvent
    data object Save : EditEvent
    data object PatchAccepted : EditEvent
    data class PatchRejected(val error: VndbError) : EditEvent
    data class RereadSucceeded(val baseline: ListBaseline) : EditEvent
    data object RereadFailed : EditEvent
    data object RetryRead : EditEvent
    data object Dismiss : EditEvent
    data object ExitFinished : EditEvent
}

fun reduceEdit(state: EditState, event: EditEvent): EditState = when (event) {
    is EditEvent.Start -> if (state is EditState.Closed) EditState.Editing(event.draft) else state
    is EditEvent.DraftChanged -> when (state) {
        is EditState.Editing -> EditState.Editing(event.draft)
        is EditState.Failed -> EditState.Editing(event.draft)
        is EditState.AuthFailed -> EditState.Editing(event.draft)
        else -> state
    }
    EditEvent.Save -> when (state) {
        is EditState.Editing -> EditState.Saving(state.draft)
        is EditState.Failed -> EditState.Saving(state.draft)
        is EditState.AuthFailed -> EditState.Saving(state.draft)
        else -> state
    }
    EditEvent.PatchAccepted -> if (state is EditState.Saving) EditState.Rereading(state.draft) else state
    is EditEvent.PatchRejected -> if (state is EditState.Saving) {
        if (event.error is VndbError.Unauthorized || event.error is VndbError.Forbidden) {
            EditState.AuthFailed(state.draft, event.error)
        } else {
            EditState.Failed(state.draft, event.error)
        }
    } else {
        state
    }
    is EditEvent.RereadSucceeded -> if (state is EditState.Rereading || state is EditState.RefreshFailed) {
        EditState.Succeeded(event.baseline)
    } else {
        state
    }
    EditEvent.RereadFailed -> if (state is EditState.Rereading || state is EditState.RefreshFailed) {
        val draft = if (state is EditState.Rereading) state.draft else (state as EditState.RefreshFailed).draft
        EditState.RefreshFailed(draft)
    } else {
        state
    }
    EditEvent.RetryRead -> if (state is EditState.RefreshFailed) EditState.Rereading(state.draft) else state
    EditEvent.Dismiss -> when (state) {
        EditState.Closed, is EditState.Editing, is EditState.Failed, is EditState.AuthFailed,
        is EditState.RefreshFailed, is EditState.Succeeded -> EditState.Closed
        is EditState.Saving, is EditState.Rereading -> state
    }
    EditEvent.ExitFinished -> if (state is EditState.Succeeded) EditState.Closed else state
}
```

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/VndbRoutes.kt`：

```kotlin
package com.lwq.baoku.feature.vndb

object VndbRoutes {
    const val Entry = "toolbox/vndb"
    const val Search = "toolbox/vndb/search"
    const val Mine = "toolbox/vndb/mine"
    const val Account = "toolbox/vndb/account"
    const val DetailPattern = "toolbox/vndb/detail/{vnId}"
    val immersiveRoutes: Set<String> = setOf(Entry, Search, Mine, Account, DetailPattern)
    private val VnId = Regex("^v[0-9]+$")

    fun detail(vnId: String): String = "toolbox/vndb/detail/$vnId"
    fun isValidVnId(vnId: String): Boolean = VnId.matches(vnId)
}
```

- [ ] **Step 4: 运行测试确认 GREEN**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.domain.VndbDomainTest" --tests "com.lwq.baoku.feature.vndb.domain.VndbEditStateMachineTest" --tests "com.lwq.baoku.feature.vndb.VndbRoutesTest"`
Expected: `BUILD SUCCESSFUL`；三个 XML 报告分别 `tests="8"`、`tests="5"`、`tests="2"`，均 0 失败 0 错误。

- [ ] **Step 5: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/domain feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/VndbRoutes.kt feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/domain feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/VndbRoutesTest.kt
git commit -m "功能：实现 VNDB 权限评分与写回状态规则"
```

---

### Task 4: 独立 TokenStore、版本化 AES-GCM 信封与清除语义

**Files:**
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth/VndbTokenEnvelope.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth/VndbTokenStore.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/auth/VndbTokenEnvelopeTest.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/auth/VndbTokenStoreTest.kt`

- [ ] **Step 1: 写失败测试，先钉死密文格式与“损坏即无有效 token”**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/auth/VndbTokenEnvelopeTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.auth

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbTokenEnvelopeTest {
    private val token = "demo-demo0-demo0-demo-demo0-demo0-demo"
    private val key = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")

    private fun factory(secret: SecretKeySpec = key) = TokenCipherFactory { encrypt, iv ->
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (encrypt) {
                init(Cipher.ENCRYPT_MODE, secret)
            } else {
                init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, iv ?: error("iv required")))
            }
        }
    }

    @Test
    fun roundTripsWithVersionIvAndFreshNonce() {
        val first = VndbTokenEnvelope.seal(token, factory())
        val second = VndbTokenEnvelope.seal(token, factory())
        assertEquals(token, VndbTokenEnvelope.open(first, factory()))
        assertEquals(token, VndbTokenEnvelope.open(second, factory()))
        assertNotEquals(first, second)
        assertFalse(first.contains(token))
        val bytes = Base64.getDecoder().decode(first)
        assertEquals(1, bytes[0].toInt())
        val ivLength = bytes[1].toInt() and 0xff
        assertTrue(ivLength in 12..16)
        assertTrue(bytes.size > 2 + ivLength + 16)
    }

    @Test
    fun tamperingWithIvOrCiphertextFailsAuthentication() {
        val bytes = Base64.getDecoder().decode(VndbTokenEnvelope.seal(token, factory()))
        val badTag = bytes.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val badIv = bytes.copyOf().also { it[2] = (it[2].toInt() xor 1).toByte() }
        assertNull(VndbTokenEnvelope.open(Base64.getEncoder().encodeToString(badTag), factory()))
        assertNull(VndbTokenEnvelope.open(Base64.getEncoder().encodeToString(badIv), factory()))
    }

    @Test
    fun wrongKeyTruncationEmptyAndWrongVersionAreRejected() {
        val other = SecretKeySpec(ByteArray(32) { 9 }, "AES")
        val blob = VndbTokenEnvelope.seal(token, factory())
        assertNull(VndbTokenEnvelope.open(blob, factory(other)))
        assertNull(VndbTokenEnvelope.open("", factory()))
        assertNull(VndbTokenEnvelope.open("AA==", factory()))
        val bytes = Base64.getDecoder().decode(blob)
        assertNull(VndbTokenEnvelope.open(Base64.getEncoder().encodeToString(bytes.copyOf(bytes.size - 3)), factory()))
        val wrongVersion = bytes.copyOf().also { it[0] = 2 }
        assertNull(VndbTokenEnvelope.open(Base64.getEncoder().encodeToString(wrongVersion), factory()))
    }
}
```

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/auth/VndbTokenStoreTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.auth

import android.content.Context
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbTokenStoreTest {
    private val token = "demo-demo0-demo0-demo-demo0-demo0-demo"
    private val key = SecretKeySpec(ByteArray(32) { (it + 7).toByte() }, "AES")
    private val factory = TokenCipherFactory { encrypt, iv ->
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (encrypt) init(Cipher.ENCRYPT_MODE, key)
            else init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv ?: error("iv required")))
        }
    }
    private lateinit var context: Context

    @Before
    fun resetPrefs() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun store(): VndbTokenStore =
        VndbTokenStore(context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE), factory)

    @Test
    fun writePersistsOnlyCiphertextAndNewInstanceCanReadIt() {
        assertTrue(store().write(token))
        val raw = context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(VndbTokenStore.KEY_BLOB, null)!!
        assertNotEquals(token, raw)
        assertFalse(raw.contains(token))
        assertEquals(token, store().read())
        assertEquals("vndb_account", VndbTokenStore.PREFS_NAME)
        assertEquals("token_blob", VndbTokenStore.KEY_BLOB)
    }

    @Test
    fun clearRemovesCiphertextAndCorruptionReturnsNoToken() {
        assertTrue(store().write(token))
        assertTrue(store().clear())
        assertNull(store().read())
        assertFalse(
            context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE)
                .contains(VndbTokenStore.KEY_BLOB),
        )
        context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(VndbTokenStore.KEY_BLOB, "not-a-valid-envelope").commit()
        assertNull(store().read())
    }

    @Test
    fun namesAndAliasStaySeparateFromWebDav() {
        assertEquals("lwq-vault.vndb.token", VndbTokenStore.KEYSTORE_ALIAS)
        assertNotEquals("webdav_sync", VndbTokenStore.PREFS_NAME)
        assertNotEquals("lwq-vault.webdav.password", VndbTokenStore.KEYSTORE_ALIAS)
        assertFalse(store().write("   "))
    }
}
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.auth.VndbTokenEnvelopeTest" --tests "com.lwq.baoku.feature.vndb.auth.VndbTokenStoreTest"`
Expected: FAIL，未解析 `VndbTokenEnvelope`、`VndbTokenStore`、`TokenCipherFactory`。

- [ ] **Step 3: 写信封与存储实现**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth/VndbTokenEnvelope.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.auth

import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.crypto.Cipher

fun interface TokenCipherFactory {
    fun create(encrypt: Boolean, iv: ByteArray?): Cipher
}

object VndbTokenEnvelope {
    private const val VERSION: Byte = 1
    private const val GCM_TAG_BYTES = 16

    fun seal(token: String, factory: TokenCipherFactory): String {
        val cipher = factory.create(encrypt = true, iv = null)
        val ciphertext = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        require(iv.isNotEmpty() && iv.size <= 255) { "invalid GCM IV length" }
        val envelope = ByteArrayOutputStream()
        envelope.write(VERSION.toInt())
        envelope.write(iv.size)
        envelope.write(iv)
        envelope.write(ciphertext)
        return Base64.getEncoder().encodeToString(envelope.toByteArray())
    }

    fun open(blob: String, factory: TokenCipherFactory): String? {
        return try {
            val bytes = Base64.getDecoder().decode(blob)
            if (bytes.size < 2 + 12 + GCM_TAG_BYTES) return null
            if (bytes[0] != VERSION) return null
            val ivLength = bytes[1].toInt() and 0xff
            if (ivLength !in 12..16) return null
            if (bytes.size < 2 + ivLength + GCM_TAG_BYTES) return null
            val iv = bytes.copyOfRange(2, 2 + ivLength)
            val ciphertext = bytes.copyOfRange(2 + ivLength, bytes.size)
            val cipher = factory.create(encrypt = false, iv = iv)
            val plain = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
            plain.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
```

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth/VndbTokenStore.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.auth

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class VndbTokenStore internal constructor(
    private val prefs: SharedPreferences,
    private val cipherFactory: TokenCipherFactory,
) {
    fun read(): String? {
        val blob = prefs.getString(KEY_BLOB, null) ?: return null
        return VndbTokenEnvelope.open(blob, cipherFactory)
    }

    fun write(token: String): Boolean {
        if (token.isBlank()) return false
        return try {
            val blob = VndbTokenEnvelope.seal(token, cipherFactory)
            prefs.edit().putString(KEY_BLOB, blob).commit()
        } catch (_: Exception) {
            false
        }
    }

    fun clear(): Boolean = try {
        prefs.edit().remove(KEY_BLOB).commit()
    } catch (_: Exception) {
        false
    }

    companion object {
        const val PREFS_NAME = "vndb_account"
        const val KEY_BLOB = "token_blob"
        const val KEYSTORE_ALIAS = "lwq-vault.vndb.token"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        fun create(context: Context): VndbTokenStore = VndbTokenStore(
            prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            cipherFactory = AndroidKeystoreCipherFactory,
        )
    }
}

private object AndroidKeystoreCipherFactory : TokenCipherFactory {
    override fun create(encrypt: Boolean, iv: ByteArray?): Cipher {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = keyStore.getKey(VndbTokenStore.KEYSTORE_ALIAS, null) as? SecretKey ?: generateKey()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (encrypt) {
                init(Cipher.ENCRYPT_MODE, key)
            } else {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv ?: error("iv required")))
            }
        }
    }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            VndbTokenStore.KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
```

- [ ] **Step 4: 运行测试确认 GREEN**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.auth.VndbTokenEnvelopeTest" --tests "com.lwq.baoku.feature.vndb.auth.VndbTokenStoreTest"`
Expected: `BUILD SUCCESSFUL`；信封测试 3 例、存储测试 3 例，0 失败 0 错误。真实 Android Keystore 生成、重启解密只留到第 13 节设备验收，不在这条命令里证明。

- [ ] **Step 5: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/auth
git commit -m "功能：独立加密保存 VNDB token"
```

---

### Task 5: 个人 API（ulist、单条基线、标签表、PATCH）

**Files:**
- Modify: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbRemote.kt`
- Modify: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbApiClient.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/VndbPersonalApiTest.kt`

- [ ] **Step 1: 写失败测试，先钉死显式 user、PATCH 键集合与无 DELETE**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/VndbPersonalApiTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.api

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class VndbPersonalApiTest {
    private data class Recorded(
        val method: String,
        val path: String,
        val query: String?,
        val authorization: String?,
        val contentType: String?,
        val body: String,
    )

    private lateinit var server: HttpServer
    private lateinit var base: String
    private val requests = mutableListOf<Recorded>()
    private var responder: (Recorded, HttpExchange) -> Unit = { _, exchange -> exchange.reply(200, "{}") }
    private val token = "demo-demo0-demo0-demo-demo0-demo0-demo"

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/kana") { exchange ->
            val recorded = Recorded(
                method = exchange.requestMethod,
                path = exchange.requestURI.path,
                query = exchange.requestURI.query,
                authorization = exchange.requestHeaders.getFirst("Authorization"),
                contentType = exchange.requestHeaders.getFirst("Content-Type"),
                body = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) },
            )
            requests += recorded
            try {
                responder(recorded, exchange)
            } catch (_: IOException) {
                // 客户端提前断开时服务端写入失败无需让测试线程报错。
            } finally {
                runCatching { exchange.close() }
            }
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}/kana"
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    private fun HttpExchange.reply(status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
    }

    private fun client(tokenProvider: () -> String? = { token }): VndbApiClient =
        VndbApiClient(VndbTransport(base), tokenProvider)

    private val oneEntry = """{"results":[{"id":"v17","vote":85,"labels":[{"id":2,"label":"Finished"},{"id":7,"label":"Voted"}],"added":1,"lastmod":2,"voted":3,"vn":{"id":"v17","title":"沙耶之歌","alttitle":null,"released":null,"rating":null,"votecount":null,"image":null}}],"more":false}"""

    @Test
    fun ulistPagesCarryExplicitUserAndNoCountForEveryPage() = runBlocking {
        responder = { _, exchange -> exchange.reply(200, oneEntry) }
        val first = client().ulistPage("u12345", 1)
        val second = client().ulistPage("u12345", 2)
        assertEquals("v17", first.entries.single().id)
        assertFalse(second.more)
        assertEquals(2, requests.size)
        requests.forEach { request ->
            assertEquals("POST", request.method)
            assertEquals("/kana/ulist", request.path)
            assertEquals("Token $token", request.authorization)
            assertEquals("application/json", request.contentType)
            val body = JSONObject(request.body)
            assertEquals("u12345", body.getString("user"))
            assertEquals(100, body.getInt("results"))
            assertFalse(body.has("count"))
        }
        assertEquals(1, JSONObject(requests[0].body).getInt("page"))
        assertEquals(2, JSONObject(requests[1].body).getInt("page"))
    }

    @Test
    fun baselineUsesFilterAndSingleResultShape() = runBlocking {
        responder = { _, exchange ->
            exchange.reply(
                200,
                """{"results":[{"id":"v17","vote":85,"labels":[{"id":2,"label":"Finished"}],"lastmod":2,"voted":3}]}""",
            )
        }
        val baseline = client().baseline("u12345", "v17")!!
        assertEquals(85, baseline.vote)
        val body = JSONObject(requests.single().body)
        assertEquals("u12345", body.getString("user"))
        assertEquals("id", body.getJSONArray("filters").getString(0))
        assertEquals("v17", body.getJSONArray("filters").getString(2))
        assertEquals(1, body.getInt("results"))
        assertEquals("id,vote,labels.id,labels.label,lastmod,voted", body.getString("fields"))
    }

    @Test
    fun labelsGetHasAuthorizationAndNoUserOrCountQuery() = runBlocking {
        responder = { _, exchange ->
            exchange.reply(200, """{"labels":[{"id":1,"label":"Playing"},{"id":7,"label":"Voted"}]}""")
        }
        val table = client().labels()
        assertEquals(listOf(1, 7), table.labels.map { it.id })
        val request = requests.single()
        assertEquals("GET", request.method)
        assertEquals("/kana/ulist_labels", request.path)
        assertNull(request.query)
        assertEquals("Token $token", request.authorization)
        assertFalse(request.body.contains("count"))
    }

    @Test
    fun patchOnlySendsAllowedKeysAndRequires204() = runBlocking {
        responder = { _, exchange -> exchange.reply(204, "") }
        val patch = UlistPatch(labelsSet = listOf(2), labelsUnset = listOf(1), vote = 85, includeVote = true)
        client().patchUlist("v17", patch)
        val request = requests.single()
        assertEquals("PATCH", request.method)
        assertEquals("/kana/ulist/v17", request.path)
        assertEquals("Token $token", request.authorization)
        assertEquals("application/json", request.contentType)
        val body = JSONObject(request.body)
        assertEquals(setOf("labels_set", "labels_unset", "vote"), body.keySet())
        assertFalse(body.has("labels"))
        assertFalse(body.has("notes"))
        assertFalse(body.has("started"))
        assertFalse(body.has("finished"))
        assertTrue(requests.none { it.method == "DELETE" })
    }

    @Test
    fun patch401And403DoNotTriggerAnyDeleteOrReread() = runBlocking {
        for ((status, expected) in listOf(401 to VndbError.Unauthorized, 403 to VndbError.Forbidden)) {
            requests.clear()
            responder = { _, exchange -> exchange.reply(status, "denied") }
            try {
                client().patchUlist("v17", UlistPatch(vote = 85, includeVote = true))
                fail("expected $status")
            } catch (actual: VndbError) {
                assertEquals(expected, actual)
            }
            assertEquals(1, requests.size)
            assertEquals("PATCH", requests.single().method)
            assertTrue(requests.none { it.method == "DELETE" || it.path.endsWith("/ulist") })
        }
    }

    @Test
    fun missingTokenFailsBeforeOpeningAConnection() = runBlocking {
        try {
            client { null }.ulistPage("u12345", 1)
            fail("expected Unauthorized")
        } catch (actual: VndbError.Unauthorized) {
            assertEquals(VndbError.Unauthorized, actual)
        }
        assertTrue(requests.isEmpty())
    }
}
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.api.VndbPersonalApiTest"`
Expected: FAIL，`VndbRemote` 尚未声明 `ulistPage`、`baseline`、`labels`、`patchUlist`。

- [ ] **Step 3: 扩展远程接口与客户端**

把 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbRemote.kt` 更新为：

```kotlin
package com.lwq.baoku.feature.vndb.api

interface VndbRemote {
    suspend fun authInfo(token: String): AuthInfo
    suspend fun searchVn(query: String): List<VnSummary>
    suspend fun vnDetail(vnId: String): VnDetail?
    suspend fun ulistPage(user: String, page: Int): UlistPage
    suspend fun baseline(user: String, vnId: String): ListBaseline?
    suspend fun labels(): LabelTable
    suspend fun patchUlist(vnId: String, patch: UlistPatch)
}
```

把 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbApiClient.kt` 更新为：

```kotlin
package com.lwq.baoku.feature.vndb.api

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class VndbApiClient internal constructor(
    private val transport: VndbTransport,
    private val tokenProvider: () -> String?,
) : VndbRemote {
    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (error: VndbError) {
            throw error
        } catch (error: IOException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Connection, error)
        }
    }

    private fun requireToken(): String = tokenProvider() ?: throw VndbError.Unauthorized

    override suspend fun authInfo(token: String): AuthInfo = io {
        VndbJson.parseAuthInfo(
            transport.execute("GET", "/authinfo", token = token, expectedStatus = 200),
        )
    }

    override suspend fun searchVn(query: String): List<VnSummary> = io {
        VndbJson.parseSearchResults(
            transport.execute("POST", "/vn", body = VndbJson.searchRequest(query), expectedStatus = 200),
        )
    }

    override suspend fun vnDetail(vnId: String): VnDetail? = io {
        VndbJson.parseDetailResponse(
            transport.execute("POST", "/vn", body = VndbJson.detailRequest(vnId), expectedStatus = 200),
            vnId,
        )
    }

    override suspend fun ulistPage(user: String, page: Int): UlistPage = io {
        VndbJson.parseUlistPage(
            transport.execute(
                "POST",
                "/ulist",
                body = VndbJson.ulistPageRequest(user, page),
                token = requireToken(),
                expectedStatus = 200,
            ),
        )
    }

    override suspend fun baseline(user: String, vnId: String): ListBaseline? = io {
        VndbJson.parseBaselineResponse(
            transport.execute(
                "POST",
                "/ulist",
                body = VndbJson.baselineRequest(user, vnId),
                token = requireToken(),
                expectedStatus = 200,
            ),
            vnId,
        )
    }

    override suspend fun labels(): LabelTable = io {
        VndbJson.parseLabelTable(
            transport.execute("GET", "/ulist_labels", token = requireToken(), expectedStatus = 200),
        )
    }

    override suspend fun patchUlist(vnId: String, patch: UlistPatch) {
        io {
            transport.execute(
                "PATCH",
                "/ulist/$vnId",
                body = VndbJson.patchRequest(patch),
                token = requireToken(),
                expectedStatus = 204,
            )
            Unit
        }
    }

    companion object {
        fun production(tokenProvider: () -> String?): VndbApiClient =
            VndbApiClient(VndbTransport("https://api.vndb.org/kana"), tokenProvider)
    }
}
```

- [ ] **Step 4: 运行测试确认 GREEN**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.api.VndbPersonalApiTest" --tests "com.lwq.baoku.feature.vndb.api.VndbPublicApiTest"`
Expected: `BUILD SUCCESSFUL`；个人 API 6 例、公开 API 7 例均 0 失败 0 错误。

- [ ] **Step 5: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbRemote.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/VndbApiClient.kt feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/VndbPersonalApiTest.kt
git commit -m "功能：接通 VNDB 个人列表与 PATCH 合约"
```

---

### Task 6: 无认证封面下载、回环策略与 32 MiB 有界内存缓存

**Files:**
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/CoverLoader.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/CoverLoaderTest.kt`

- [ ] **Step 1: 写失败测试，先钉死封面请求不带 token 与不跟随重定向**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/CoverLoaderTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.api

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CoverLoaderTest {
    private lateinit var server: HttpServer
    private lateinit var base: String
    private val authorizationHeaders = mutableListOf<String?>()
    private var targetHits = 0
    private var responder: (HttpExchange) -> Unit = { exchange -> exchange.reply(200, "jpg-bytes".toByteArray()) }

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/cover") { exchange ->
            authorizationHeaders += exchange.requestHeaders.getFirst("Authorization")
            try {
                responder(exchange)
            } catch (_: IOException) {
                // 客户端拒绝超限响应或超时后，服务端写入失败是预期现象。
            } finally {
                runCatching { exchange.close() }
            }
        }
        server.createContext("/target") { exchange ->
            targetHits += 1
            exchange.reply(200, "redirected".toByteArray())
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    private fun HttpExchange.reply(status: Int, bytes: ByteArray, headers: Map<String, String> = emptyMap()) {
        headers.forEach { (key, value) -> responseHeaders.add(key, value) }
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
    }

    @Test
    fun loopbackHttpLoadsBytesWithoutAuthorization() {
        val bytes = CoverLoader(allowLoopbackHttp = true).load("$base/cover/1.jpg")
        assertArrayEquals("jpg-bytes".toByteArray(), bytes)
        assertEquals(listOf<String?>(null), authorizationHeaders)
    }

    @Test
    fun productionPolicyRejectsPlainHttpAndNonLoopbackHosts() {
        val loader = CoverLoader()
        assertNull(loader.load("$base/cover/1.jpg"))
        assertNull(loader.load("http://example.invalid/cover.jpg"))
        assertTrue(authorizationHeaders.isEmpty())
        assertTrue(loader.isAllowed("https://t.vndb.org/c/1.jpg"))
        assertTrue(!loader.isAllowed("http://t.vndb.org/c/1.jpg"))
    }

    @Test
    fun redirectIsFailureAndTargetReceivesNothing() {
        responder = { exchange ->
            exchange.reply(302, ByteArray(0), mapOf("Location" to "$base/target"))
        }
        assertNull(CoverLoader(allowLoopbackHttp = true).load("$base/cover/1.jpg"))
        assertEquals(0, targetHits)
        assertEquals(1, authorizationHeaders.size)
    }

    @Test
    fun oversizedBytesAreRejectedWithoutThrowing() {
        responder = { exchange -> exchange.reply(200, ByteArray(17) { 1 }) }
        assertNull(CoverLoader(allowLoopbackHttp = true, maxBytes = 16).load("$base/cover/1.jpg"))
    }

    @Test
    fun memoryCacheEvictsLeastRecentlyUsedAndHonoursLimit() {
        val cache = CoverMemoryCache(maxBytes = 10)
        cache.put("a", ByteArray(6) { 1 })
        cache.put("b", ByteArray(4) { 2 })
        assertArrayEquals(ByteArray(6) { 1 }, cache.get("a"))
        cache.put("c", ByteArray(6) { 3 })
        assertNull(cache.get("b"))
        assertArrayEquals(ByteArray(6) { 1 }, cache.get("a"))
        assertArrayEquals(ByteArray(6) { 3 }, cache.get("c"))
        assertTrue(cache.sizeBytes() <= 10)
        cache.put("too-large", ByteArray(11))
        assertNull(cache.get("too-large"))
        cache.clear()
        assertEquals(0, cache.sizeBytes())
    }
}
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.api.CoverLoaderTest"`
Expected: FAIL，未解析 `CoverLoader`、`CoverMemoryCache`。

- [ ] **Step 3: 写封面加载与 LRU 缓存**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/CoverLoader.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.api

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

class CoverLoader internal constructor(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 20_000,
    private val allowLoopbackHttp: Boolean = false,
    private val maxBytes: Int = MAX_BYTES,
) {
    fun isAllowed(url: String): Boolean {
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return false
        }
        if (uri.scheme == "https") return true
        val loopback = uri.host == "127.0.0.1" || uri.host == "::1" || uri.host == "localhost"
        return uri.scheme == "http" && allowLoopbackHttp && loopback
    }

    fun load(url: String): ByteArray? {
        if (!isAllowed(url)) return null
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            return null
        }
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (connection.responseCode != 200) return null
            return readLimited(connection.inputStream, maxBytes)
        } catch (_: IOException) {
            return null
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(stream: InputStream, limit: Int): ByteArray? {
        stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > limit) return null
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
    }

    companion object {
        const val MAX_BYTES = 5 * 1024 * 1024
        fun production(): CoverLoader = CoverLoader()
    }
}

class CoverMemoryCache(private val maxBytes: Int = 32 * 1024 * 1024) {
    private val entries = LinkedHashMap<String, ByteArray>(16, 0.75f, true)
    private var bytes = 0

    @Synchronized
    fun get(key: String): ByteArray? = entries[key]

    @Synchronized
    fun put(key: String, value: ByteArray) {
        if (value.size > maxBytes) return
        entries.remove(key)?.let { bytes -= it.size }
        entries[key] = value
        bytes += value.size
        while (bytes > maxBytes && entries.isNotEmpty()) {
            val iterator = entries.entries.iterator()
            val eldest = iterator.next()
            iterator.remove()
            bytes -= eldest.value.size
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        bytes = 0
    }

    @Synchronized
    fun sizeBytes(): Int = bytes
}
```

- [ ] **Step 4: 运行测试确认 GREEN**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.api.CoverLoaderTest"`
Expected: `BUILD SUCCESSFUL`；`tests="5" failures="0" errors="0"`。

- [ ] **Step 5: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/api/CoverLoader.kt feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/api/CoverLoaderTest.kt
git commit -m "功能：限制并缓存 VNDB 封面读取"
```

---

### Task 7: 会话代际、账号验证保存与仓库读取编排

**Files:**
- Modify: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth/VndbTokenStore.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth/VndbSession.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/data/VndbRepository.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/data/VndbRepositoryReadTest.kt`

- [ ] **Step 1: 写失败测试，先钉死旧代际丢弃、失败不覆盖 token 与分页只重试失败页**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/data/VndbRepositoryReadTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.data

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.UlistPage
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbRepositoryReadTest {
    private class FakeStore(var value: String?) : VndbTokenPersistence {
        var writeResult = true
        var clearResult = true
        override fun read(): String? = value
        override fun write(token: String): Boolean {
            if (!writeResult) return false
            value = token
            return true
        }
        override fun clear(): Boolean {
            value = null
            return clearResult
        }
    }

    private class FakeRemote : VndbRemote {
        var authHandler: suspend (String) -> AuthInfo = { AuthInfo("u12345", "example_user", listOf("listread", "listwrite")) }
        var searchHandler: suspend (String) -> List<VnSummary> = { emptyList() }
        var detailHandler: suspend (String) -> VnDetail? = { null }
        var pageHandler: suspend (String, Int) -> UlistPage = { _, _ -> UlistPage(emptyList(), false) }
        var baselineHandler: suspend (String, String) -> ListBaseline? = { _, _ -> null }
        var labelsHandler: suspend () -> LabelTable = { LabelTable(emptyList()) }
        var patchHandler: suspend (String, UlistPatch) -> Unit = { _, _ -> }
        val calls = mutableListOf<String>()
        val pages = mutableListOf<Pair<String, Int>>()

        override suspend fun authInfo(token: String): AuthInfo {
            calls += "authInfo"
            return authHandler(token)
        }
        override suspend fun searchVn(query: String): List<VnSummary> {
            calls += "search:$query"
            return searchHandler(query)
        }
        override suspend fun vnDetail(vnId: String): VnDetail? {
            calls += "detail:$vnId"
            return detailHandler(vnId)
        }
        override suspend fun ulistPage(user: String, page: Int): UlistPage {
            calls += "page:$page"
            pages += user to page
            return pageHandler(user, page)
        }
        override suspend fun baseline(user: String, vnId: String): ListBaseline? {
            calls += "baseline:$vnId"
            return baselineHandler(user, vnId)
        }
        override suspend fun labels(): LabelTable {
            calls += "labels"
            return labelsHandler()
        }
        override suspend fun patchUlist(vnId: String, patch: UlistPatch) {
            calls += "patch:$vnId"
            patchHandler(vnId, patch)
        }
    }

    private val summary = VnSummary("v17", "沙耶之歌", null, null, null, null, null)
    private fun entry(id: String) = UlistEntry(id, null, emptyList(), null, null, null, summary.copy(id = id))

    @Test
    fun initializeReadsStoredTokenAndEstablishesAccount() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        val session = repo.session.value as AccountSession.LoggedIn
        assertEquals("u12345", session.account.auth.id)
        assertTrue(session.account.access.canRead)
        assertTrue(session.account.access.canWrite)
        assertEquals(1L, session.generation)
        assertTrue(repo.hasStoredToken.value)
    }

    @Test
    fun failedVerificationDoesNotOverwriteOldTokenOrSession() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        remote.authHandler = { throw VndbError.Unauthorized }
        val outcome = repo.verifyAndSave("bad-token")
        assertEquals(VndbOutcome.Failure(VndbError.Unauthorized), outcome)
        assertEquals("old-token", store.value)
        assertTrue(repo.session.value is AccountSession.LoggedIn)
        assertEquals("old-token", repo.currentTokenForTest())
    }

    @Test
    fun successfulVerificationWritesOnlyAfterAuthAndClearsOldPersonalCaches() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        repo.loadLabels()
        remote.authHandler = { AuthInfo("u999", "new_user", listOf("listread")) }
        val outcome = repo.verifyAndSave("new-token")
        assertTrue(outcome is VndbOutcome.Success)
        assertEquals("new-token", store.value)
        assertNull(repo.labels.value)
        val session = repo.session.value as AccountSession.LoggedIn
        assertEquals("u999", session.account.auth.id)
        assertEquals(2L, session.generation)
        assertEquals(VndbOutcome.Failure(VndbError.StorageFailure), repo.verifyAndSaveWithStoreFailure(remote, store))
    }

    private suspend fun VndbRepository.verifyAndSaveWithStoreFailure(remote: FakeRemote, store: FakeStore): VndbOutcome<*> {
        remote.authHandler = { AuthInfo("u1000", "another", listOf("listread")) }
        store.writeResult = false
        return verifyAndSave("another-token")
    }

    @Test
    fun oldGenerationSearchIsDiscardedAfterAccountClear() = runBlocking {
        val remote = FakeRemote()
        val gate = CompletableDeferred<Unit>()
        remote.searchHandler = { gate.await(); listOf(summary) }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val pending = async { repo.search("沙耶") }
        while (remote.calls.none { it == "search:沙耶" }) { kotlinx.coroutines.yield() }
        repo.clearAccount()
        gate.complete(Unit)
        assertEquals(VndbOutcome.Stale, pending.await())
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertNull(repo.labels.value)
    }

    @Test
    fun invalidVnIdNeverReachesNetwork() = runBlocking {
        val remote = FakeRemote()
        val repo = VndbRepository(remote, FakeStore(null))
        assertEquals(VndbOutcome.Failure(VndbError.InvalidInput), repo.detail("v17/../x"))
        assertTrue(remote.calls.isEmpty())
    }

    @Test
    fun labelsAreCachedUntilForcedAndClearedWithAccount() = runBlocking {
        val remote = FakeRemote()
        remote.labelsHandler = { LabelTable(emptyList()) }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        repo.loadLabels()
        repo.loadLabels()
        assertEquals(1, remote.calls.count { it == "labels" })
        repo.loadLabels(force = true)
        assertEquals(2, remote.calls.count { it == "labels" })
        repo.clearAccount()
        assertNull(repo.labels.value)
        assertEquals(VndbOutcome.Failure(VndbError.Unauthorized), repo.loadLabels())
    }

    @Test
    fun mineLoadsAllPagesWithExplicitUserAndMergesLatestDuplicate() = runBlocking {
        val remote = FakeRemote()
        remote.pageHandler = { _, page ->
            if (page == 1) UlistPage(listOf(entry("v1"), entry("v2")), true)
            else UlistPage(listOf(entry("v2").copy(vote = 85), entry("v3")), false)
        }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val result = repo.loadMine()
        assertTrue(result is VndbOutcome.Success)
        val load = (result as VndbOutcome.Success).value as MineLoad.Complete
        assertEquals(listOf("v1", "v2", "v3"), load.entries.map { it.id })
        assertEquals(85, load.entries.first { it.id == "v2" }.vote)
        assertEquals(listOf("u12345" to 1, "u12345" to 2), remote.pages)
        assertEquals(load.entries, repo.mine.value)
    }

    @Test
    fun laterPageFailureKeepsLoadedEntriesAndRetryOnlyRequestsFailedPage() = runBlocking {
        val remote = FakeRemote()
        remote.pageHandler = { _, page ->
            if (page == 1) UlistPage(listOf(entry("v1")), true)
            else throw VndbError.NetworkFailure(com.lwq.baoku.feature.vndb.api.NetworkFailureKind.Timeout)
        }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val first = repo.loadMine() as VndbOutcome.Success
        val partial = first.value as MineLoad.Partial
        assertEquals(listOf("v1"), partial.entries.map { it.id })
        assertEquals(2, partial.failedPage)
        remote.pageHandler = { _, page ->
            if (page == 2) UlistPage(listOf(entry("v2")), false) else error("page 1 must not be requested")
        }
        val retry = repo.retryMine(partial.entries, partial.failedPage) as VndbOutcome.Success
        val complete = retry.value as MineLoad.Complete
        assertEquals(listOf("v1", "v2"), complete.entries.map { it.id })
        assertEquals(listOf("u12345" to 1, "u12345" to 2, "u12345" to 2), remote.pages)
    }

    @Test
    fun baselinePublishesEmptyAsLoadedAndPermissionsGateBeforeNetwork() = runBlocking {
        val remote = FakeRemote()
        remote.baselineHandler = { _, vnId ->
            if (vnId == "v17") null else ListBaseline(vnId, 85, listOf(ListLabel(2, "Finished")), null, null)
        }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        assertEquals(VndbOutcome.Success(null), repo.loadBaseline("v17"))
        assertTrue(repo.baselines.value.containsKey("v17"))
        val loaded = repo.loadBaseline("v18") as VndbOutcome.Success
        assertEquals(85, loaded.value!!.vote)

        val readOnly = FakeRemote()
        readOnly.authHandler = { AuthInfo("u12345", "example_user", listOf("listwrite")) }
        val gated = VndbRepository(readOnly, FakeStore("old-token"))
        gated.initialize()
        assertEquals(VndbOutcome.Failure(VndbError.Forbidden), gated.loadBaseline("v17"))
        assertEquals(VndbOutcome.Failure(VndbError.Forbidden), gated.loadMine())
        assertTrue(readOnly.calls.none { it.startsWith("baseline") || it.startsWith("page") })
    }
}
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.data.VndbRepositoryReadTest"`
Expected: FAIL，未解析 `VndbRepository`、`VndbTokenPersistence`、`AccountSession`、`MineLoad`。

- [ ] **Step 3: 写会话与 token 持久化接口**

把 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth/VndbTokenStore.kt` 更新为下面内容，只增加 `VndbTokenPersistence` 接口并让原实现实现它，AES-GCM 方法体保持原语义：

```kotlin
package com.lwq.baoku.feature.vndb.auth

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface VndbTokenPersistence {
    fun read(): String?
    fun write(token: String): Boolean
    fun clear(): Boolean
}

class VndbTokenStore internal constructor(
    private val prefs: SharedPreferences,
    private val cipherFactory: TokenCipherFactory,
) : VndbTokenPersistence {
    override fun read(): String? {
        val blob = prefs.getString(KEY_BLOB, null) ?: return null
        return VndbTokenEnvelope.open(blob, cipherFactory)
    }

    override fun write(token: String): Boolean {
        if (token.isBlank()) return false
        return try {
            val blob = VndbTokenEnvelope.seal(token, cipherFactory)
            prefs.edit().putString(KEY_BLOB, blob).commit()
        } catch (_: Exception) {
            false
        }
    }

    override fun clear(): Boolean = try {
        prefs.edit().remove(KEY_BLOB).commit()
    } catch (_: Exception) {
        false
    }

    companion object {
        const val PREFS_NAME = "vndb_account"
        const val KEY_BLOB = "token_blob"
        const val KEYSTORE_ALIAS = "lwq-vault.vndb.token"

        fun create(context: Context): VndbTokenStore = VndbTokenStore(
            prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            cipherFactory = AndroidKeystoreCipherFactory,
        )
    }
}

private object AndroidKeystoreCipherFactory : TokenCipherFactory {
    override fun create(encrypt: Boolean, iv: ByteArray?): Cipher {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = keyStore.getKey(VndbTokenStore.KEYSTORE_ALIAS, null) as? SecretKey ?: generateKey()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (encrypt) {
                init(Cipher.ENCRYPT_MODE, key)
            } else {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv ?: error("iv required")))
            }
        }
    }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            VndbTokenStore.KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
```

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth/VndbSession.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.auth

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.domain.VndbAccess
import com.lwq.baoku.feature.vndb.domain.access
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class AccountSnapshot(val auth: AuthInfo, val access: VndbAccess)

sealed interface AccountSession {
    data object LoggedOut : AccountSession
    data class LoggedIn(val account: AccountSnapshot, val generation: Long) : AccountSession
}

class VndbSessionStore {
    private val _session = MutableStateFlow<AccountSession>(AccountSession.LoggedOut)
    val session: StateFlow<AccountSession> = _session
    private var generation = 0L

    fun currentGeneration(): Long = generation

    fun establish(auth: AuthInfo): AccountSnapshot {
        generation += 1
        val account = AccountSnapshot(auth = auth, access = auth.access())
        _session.value = AccountSession.LoggedIn(account, generation)
        return account
    }

    fun clear() {
        generation += 1
        _session.value = AccountSession.LoggedOut
    }
}
```

- [ ] **Step 4: 写仓库读取编排**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/data/VndbRepository.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.data

import android.content.Context
import com.lwq.baoku.feature.vndb.VndbRoutes
import com.lwq.baoku.feature.vndb.api.CoverLoader
import com.lwq.baoku.feature.vndb.api.CoverMemoryCache
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbApiClient
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.AccountSnapshot
import com.lwq.baoku.feature.vndb.auth.VndbSessionStore
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.auth.VndbTokenStore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

sealed interface VndbOutcome<out T> {
    data class Success<T>(val value: T) : VndbOutcome<T>
    data object Stale : VndbOutcome<Nothing>
    data class Failure(val error: VndbError) : VndbOutcome<Nothing>
}

sealed interface MineLoad {
    data class Complete(val entries: List<UlistEntry>) : MineLoad
    data class Partial(
        val entries: List<UlistEntry>,
        val failedPage: Int,
        val error: VndbError,
    ) : MineLoad
}

class VndbRepository internal constructor(
    private val remote: VndbRemote,
    private val tokenStore: VndbTokenPersistence,
    private val sessionStore: VndbSessionStore = VndbSessionStore(),
    private val coverLoader: CoverLoader = CoverLoader.production(),
) {
    private val tokenCache = AtomicReference<String?>(null)
    private val initialized = AtomicBoolean(false)
    private val _session = sessionStore.session
    val session: StateFlow<AccountSession> = _session
    private val _labels = MutableStateFlow<LabelTable?>(null)
    val labels: StateFlow<LabelTable?> = _labels
    private val _mine = MutableStateFlow<List<UlistEntry>>(emptyList())
    val mine: StateFlow<List<UlistEntry>> = _mine
    private val _mineStale = MutableStateFlow(false)
    val mineStale: StateFlow<Boolean> = _mineStale
    private val _baselines = MutableStateFlow<Map<String, ListBaseline?>>(emptyMap())
    val baselines: StateFlow<Map<String, ListBaseline?>> = _baselines
    private val _staleVnIds = MutableStateFlow<Set<String>>(emptySet())
    val staleVnIds: StateFlow<Set<String>> = _staleVnIds
    private val _writeVersion = MutableStateFlow(0L)
    val writeVersion: StateFlow<Long> = _writeVersion
    private val _hasStoredToken = MutableStateFlow(false)
    val hasStoredToken: StateFlow<Boolean> = _hasStoredToken
    private val coverCache = CoverMemoryCache()

    internal fun currentTokenForTest(): String? = tokenCache.get()

    suspend fun initialize() {
        if (!initialized.compareAndSet(false, true)) return
        val stored = withContext(Dispatchers.IO) { tokenStore.read() }
        _hasStoredToken.value = stored != null
        tokenCache.set(stored)
        if (stored == null) return
        try {
            val info = remote.authInfo(stored)
            if (tokenCache.get() == stored) {
                sessionStore.establish(info)
                _hasStoredToken.value = true
            }
        } catch (_: VndbError) {
            // 无效或暂时不可达的 token 保留在独立存储中，账号页可重新验证或显式清除。
        }
    }

    suspend fun verifyAndSave(token: String): VndbOutcome<AccountSnapshot> {
        val info = try {
            remote.authInfo(token)
        } catch (error: VndbError) {
            return VndbOutcome.Failure(error)
        }
        val written = withContext(Dispatchers.IO) { tokenStore.write(token) }
        if (!written) return VndbOutcome.Failure(VndbError.StorageFailure)
        tokenCache.set(token)
        _hasStoredToken.value = true
        val account = sessionStore.establish(info)
        clearPersonalCaches()
        return VndbOutcome.Success(account)
    }

    suspend fun clearAccount(): Boolean {
        tokenCache.set(null)
        val removed = withContext(Dispatchers.IO) { tokenStore.clear() }
        _hasStoredToken.value = false
        sessionStore.clear()
        clearPersonalCaches()
        return removed
    }

    private fun clearPersonalCaches() {
        _labels.value = null
        _mine.value = emptyList()
        _mineStale.value = false
        _baselines.value = emptyMap()
        _staleVnIds.value = emptySet()
    }

    private fun loggedIn(): AccountSession.LoggedIn? = sessionStore.session.value as? AccountSession.LoggedIn

    private suspend fun <T> publicCall(block: suspend () -> T): VndbOutcome<T> {
        val generation = sessionStore.currentGeneration()
        return try {
            val value = block()
            if (generation != sessionStore.currentGeneration()) VndbOutcome.Stale else VndbOutcome.Success(value)
        } catch (error: VndbError) {
            if (generation != sessionStore.currentGeneration()) VndbOutcome.Stale else VndbOutcome.Failure(error)
        }
    }

    suspend fun search(query: String): VndbOutcome<List<VnSummary>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return VndbOutcome.Failure(VndbError.InvalidInput)
        return publicCall { remote.searchVn(trimmed) }
    }

    suspend fun detail(vnId: String): VndbOutcome<VnDetail?> {
        if (!VndbRoutes.isValidVnId(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
        return publicCall { remote.vnDetail(vnId) }
    }

    suspend fun loadLabels(force: Boolean = false): VndbOutcome<LabelTable> {
        val logged = loggedIn() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
        if (!logged.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
        if (!force) _labels.value?.let { return VndbOutcome.Success(it) }
        val generation = sessionStore.currentGeneration()
        return try {
            val table = remote.labels()
            if (generation != sessionStore.currentGeneration()) {
                VndbOutcome.Stale
            } else {
                _labels.value = table
                VndbOutcome.Success(table)
            }
        } catch (error: VndbError) {
            if (generation != sessionStore.currentGeneration()) VndbOutcome.Stale else VndbOutcome.Failure(error)
        }
    }

    suspend fun loadMine(): VndbOutcome<MineLoad> = loadMineFrom(startPage = 1, initial = emptyList())

    suspend fun retryMine(entries: List<UlistEntry>, failedPage: Int): VndbOutcome<MineLoad> =
        loadMineFrom(startPage = failedPage, initial = entries)

    private suspend fun loadMineFrom(startPage: Int, initial: List<UlistEntry>): VndbOutcome<MineLoad> {
        val logged = loggedIn() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
        if (!logged.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
        val generation = sessionStore.currentGeneration()
        val merged = LinkedHashMap<String, UlistEntry>()
        initial.forEach { merged[it.id] = it }
        var page = startPage
        while (true) {
            val result = try {
                remote.ulistPage(logged.account.auth.id, page)
            } catch (error: VndbError) {
                if (generation != sessionStore.currentGeneration()) return VndbOutcome.Stale
                if (page == startPage && initial.isEmpty()) return VndbOutcome.Failure(error)
                val partial = merged.values.toList()
                _mine.value = partial
                return VndbOutcome.Success(MineLoad.Partial(partial, page, error))
            }
            if (generation != sessionStore.currentGeneration()) return VndbOutcome.Stale
            result.entries.forEach { merged[it.id] = it }
            if (!result.more) break
            page += 1
        }
        val complete = merged.values.toList()
        _mine.value = complete
        _mineStale.value = false
        return VndbOutcome.Success(MineLoad.Complete(complete))
    }

    suspend fun loadBaseline(vnId: String): VndbOutcome<ListBaseline?> {
        if (!VndbRoutes.isValidVnId(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
        val logged = loggedIn() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
        if (!logged.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
        val generation = sessionStore.currentGeneration()
        return try {
            val baseline = remote.baseline(logged.account.auth.id, vnId)
            if (generation != sessionStore.currentGeneration()) {
                VndbOutcome.Stale
            } else {
                _baselines.update { it + (vnId to baseline) }
                _staleVnIds.update { it - vnId }
                VndbOutcome.Success(baseline)
            }
        } catch (error: VndbError) {
            if (generation != sessionStore.currentGeneration()) VndbOutcome.Stale else VndbOutcome.Failure(error)
        }
    }

    suspend fun loadCover(url: String): ByteArray? = withContext(Dispatchers.IO) {
        coverCache.get(url) ?: coverLoader.load(url)?.also { coverCache.put(url, it) }
    }

    companion object {
        fun create(context: Context): VndbRepository {
            lateinit var created: VndbRepository
            val remote = VndbApiClient.production { created.currentTokenForTest() }
            created = VndbRepository(remote, VndbTokenStore.create(context.applicationContext))
            return created
        }
    }
}
```

- [ ] **Step 5: 运行测试确认 GREEN**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.data.VndbRepositoryReadTest"`
Expected: `BUILD SUCCESSFUL`；`tests="9" failures="0" errors="0"`。

- [ ] **Step 6: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth/VndbTokenStore.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/auth/VndbSession.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/data/VndbRepository.kt feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/data/VndbRepositoryReadTest.kt
git commit -m "功能：建立 VNDB 会话代际与读取仓库"
```

---

### Task 8: 写回编排——单一在途、204 后强制重读、失败保留与跨页一致

**Files:**
- Modify: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/data/VndbRepository.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/data/VndbRepositoryWriteTest.kt`

- [ ] **Step 1: 写失败测试，先钉死“204 不是成功”与“重读失败不重发 PATCH”**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/data/VndbRepositoryWriteTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.data

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.NetworkFailureKind
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.UlistPage
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.UserLabel
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbRepositoryWriteTest {
    private class Store(var value: String? = "old-token") : VndbTokenPersistence {
        override fun read(): String? = value
        override fun write(token: String): Boolean {
            value = token
            return true
        }
        override fun clear(): Boolean {
            value = null
            return true
        }
    }

    private class Remote : VndbRemote {
        var baselineValue: ListBaseline? = ListBaseline("v17", 85, listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")), 1, 2)
        var patchCalls = 0
        var baselineCalls = 0
        var patchGate: CompletableDeferred<Unit>? = null
        var baselineGate: CompletableDeferred<Unit>? = null
        var patchError: VndbError? = null
        var baselineError: VndbError? = null
        var mineEntries: List<UlistEntry> = listOf(
            UlistEntry("v17", 85, listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")), 1, 2, 3, VnSummary("v17", "沙耶之歌", null, null, null, null, null)),
        )
        val labelsValue = LabelTable(
            listOf(
                UserLabel(1, "Playing", false),
                UserLabel(2, "Finished", false),
                UserLabel(5, "Wishlist", false),
                UserLabel(7, "Voted", false),
                UserLabel(99, "自定义", true),
            ),
        )

        override suspend fun authInfo(token: String) = AuthInfo("u12345", "example_user", listOf("listread", "listwrite"))
        override suspend fun searchVn(query: String) = emptyList<VnSummary>()
        override suspend fun vnDetail(vnId: String): VnDetail? = null
        override suspend fun ulistPage(user: String, page: Int) = UlistPage(mineEntries, false)
        override suspend fun baseline(user: String, vnId: String): ListBaseline? {
            baselineCalls += 1
            baselineGate?.await()
            baselineError?.let { throw it }
            return baselineValue
        }
        override suspend fun labels() = labelsValue
        override suspend fun patchUlist(vnId: String, patch: UlistPatch) {
            patchCalls += 1
            patchGate?.await()
            patchError?.let { throw it }
        }
    }

    private suspend fun ready(remote: Remote = Remote(), store: Store = Store()): VndbRepository {
        val repo = VndbRepository(remote, store)
        repo.initialize()
        assertTrue(repo.loadLabels() is VndbOutcome.Success)
        assertTrue(repo.loadBaseline("v17") is VndbOutcome.Success)
        return repo
    }

    private val draft = FavoriteDraft(statusId = 2, otherIds = setOf(5), voteText = "8.5")

    @Test
    fun secondSaveIsBlockedAndBaselinePublishesOnlyAfterReread() = runBlocking {
        val remote = Remote()
        val gate = CompletableDeferred<Unit>()
        remote.patchGate = gate
        val repo = ready(remote)
        remote.baselineValue = ListBaseline("v17", 85, listOf(ListLabel(2, "Finished"), ListLabel(5, "Wishlist"), ListLabel(7, "Voted")), 10, 11)
        repo.loadMine()
        val first = async { repo.patchAndReread("v17", draft) }
        while (remote.patchCalls == 0) yield()
        assertEquals(VndbOutcome.Success(WriteResult.Busy), repo.patchAndReread("v17", draft))
        assertEquals(1, remote.patchCalls)
        assertEquals(85, repo.baselines.value["v17"]!!.vote)
        gate.complete(Unit)
        val result = first.await() as VndbOutcome.Success
        val committed = result.value as WriteResult.Committed
        assertEquals(listOf(2, 5), committed.baseline.labels.map { it.id }.filter { it != 7 })
        assertEquals(85, repo.baselines.value["v17"]!!.vote)
        assertEquals(85, repo.mine.value.single().vote)
        assertEquals(1L, repo.writeVersion.value)
        assertEquals(1, remote.patchCalls)
        assertEquals(2, remote.baselineCalls)
    }

    @Test
    fun rereadFailureIsWrittenUnverifiedAndNeverSendsSecondPatch() = runBlocking {
        val remote = Remote()
        remote.baselineError = VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        val repo = ready(remote)
        val outcome = repo.patchAndReread("v17", draft) as VndbOutcome.Success
        assertEquals(WriteResult.WrittenUnverified, outcome.value)
        assertEquals(1, remote.patchCalls)
        assertEquals(2, remote.baselineCalls)
        assertEquals(0L, repo.writeVersion.value)
        assertTrue("v17" in repo.staleVnIds.value)
        assertEquals(85, repo.baselines.value["v17"]!!.vote)

        remote.baselineError = null
        remote.baselineValue = ListBaseline("v17", 85, listOf(ListLabel(2, "Finished")), 20, 21)
        val reread = repo.loadBaseline("v17") as VndbOutcome.Success
        assertEquals(listOf(2), reread.value!!.labels.map { it.id })
        assertFalse("v17" in repo.staleVnIds.value)
        assertEquals(1, remote.patchCalls)
    }

    @Test
    fun rejectedPatchKeepsOldBaselineAndDoesNotReread() = runBlocking {
        val remote = Remote()
        remote.patchError = VndbError.HttpFailure(500)
        val repo = ready(remote)
        val outcome = repo.patchAndReread("v17", draft)
        assertEquals(VndbOutcome.Failure(VndbError.HttpFailure(500)), outcome)
        assertEquals(1, remote.patchCalls)
        assertEquals(1, remote.baselineCalls)
        assertEquals(85, repo.baselines.value["v17"]!!.vote)
        assertEquals(0L, repo.writeVersion.value)
    }

    @Test
    fun unauthorizedOrForbiddenNeverClearsStoredTokenOrSession() = runBlocking {
        for (error in listOf(VndbError.Unauthorized, VndbError.Forbidden)) {
            val remote = Remote()
            remote.patchError = error
            val store = Store()
            val repo = ready(remote, store)
            assertEquals(VndbOutcome.Failure(error), repo.patchAndReread("v17", draft))
            assertEquals("old-token", store.value)
            assertTrue(repo.session.value is AccountSession.LoggedIn)
        }
    }

    @Test
    fun noChangeAndInvalidInputsNeverCallPatch() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        val unchanged = FavoriteDraft(statusId = 1, otherIds = emptySet(), voteText = "8.5")
        assertEquals(VndbOutcome.Success(WriteResult.NoChange), repo.patchAndReread("v17", unchanged))
        assertEquals(VndbOutcome.Failure(VndbError.InvalidInput), repo.patchAndReread("v17", unchanged.copy(otherIds = setOf(7))))
        assertEquals(VndbOutcome.Failure(VndbError.InvalidInput), repo.patchAndReread("v17", unchanged.copy(voteText = "10.1")))
        assertEquals(0, remote.patchCalls)
    }

    @Test
    fun upsertFromEmptyBaselineMarksMineStaleAndStillPublishesServerBaseline() = runBlocking {
        val remote = Remote()
        remote.baselineValue = null
        val repo = ready(remote)
        remote.baselineValue = ListBaseline("v17", 85, listOf(ListLabel(5, "Wishlist"), ListLabel(7, "Voted")), 30, 31)
        val outcome = repo.patchAndReread("v17", FavoriteDraft(statusId = null, otherIds = setOf(5), voteText = "8.5"))
        assertTrue(outcome is VndbOutcome.Success && outcome.value is WriteResult.Committed)
        assertTrue(repo.mineStale.value)
        assertEquals(listOf(5, 7), repo.baselines.value["v17"]!!.labels.map { it.id })
    }

    @Test
    fun generationChangeDuringRereadDiscardsResultAndKeepsOldSnapshot() = runBlocking {
        val remote = Remote()
        val gate = CompletableDeferred<Unit>()
        val repo = ready(remote)
        remote.baselineGate = gate
        val pending = async { repo.patchAndReread("v17", draft) }
        while (remote.baselineCalls < 2) yield()
        repo.clearAccount()
        gate.complete(Unit)
        assertEquals(VndbOutcome.Stale, pending.await())
        assertTrue(repo.baselines.value.isEmpty())
        assertEquals(0L, repo.writeVersion.value)
    }
}
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.data.VndbRepositoryWriteTest"`
Expected: FAIL，未解析 `WriteResult`、`patchAndReread`。

- [ ] **Step 3: 在仓库加入写回类型与单一在途实现**

在 `VndbRepository.kt` 的 `MineLoad` 后加入：

```kotlin
sealed interface WriteResult {
    data class Committed(val baseline: ListBaseline) : WriteResult
    data object NoChange : WriteResult
    data class Unconfirmed(val error: VndbError) : WriteResult
    data object WrittenUnverified : WriteResult
    data object Busy : WriteResult
}
```

在 `VndbRepository` 字段区加入：

```kotlin
private val writeInFlight = AtomicBoolean(false)
```

在 `loadCover` 前加入以下完整方法：

```kotlin
suspend fun patchAndReread(vnId: String, draft: FavoriteDraft): VndbOutcome<WriteResult> {
    if (!VndbRoutes.isValidVnId(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
    val logged = loggedIn() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
    if (!logged.account.access.canRead || !logged.account.access.canWrite) {
        return VndbOutcome.Failure(VndbError.Forbidden)
    }
    if (!writeInFlight.compareAndSet(false, true)) return VndbOutcome.Success(WriteResult.Busy)
    try {
        val generation = sessionStore.currentGeneration()
        val table = _labels.value ?: run {
            when (val loaded = loadLabels()) {
                is VndbOutcome.Success -> loaded.value
                VndbOutcome.Stale -> return VndbOutcome.Stale
                is VndbOutcome.Failure -> return VndbOutcome.Failure(loaded.error)
            }
        }
        if (!_baselines.value.containsKey(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
        val baseline = _baselines.value[vnId]
        val plan = buildPatch(baseline, draft, table)
        val patch = when (plan) {
            PatchPlan.Invalid -> return VndbOutcome.Failure(VndbError.InvalidInput)
            PatchPlan.NoChange -> return VndbOutcome.Success(WriteResult.NoChange)
            is PatchPlan.Ready -> plan.patch
        }
        try {
            remote.patchUlist(vnId, patch)
        } catch (error: VndbError) {
            if (generation != sessionStore.currentGeneration()) return VndbOutcome.Stale
            return VndbOutcome.Failure(error)
        }
        if (generation != sessionStore.currentGeneration()) return VndbOutcome.Stale
        val refreshed = try {
            remote.baseline(logged.account.auth.id, vnId)
        } catch (error: VndbError) {
            if (generation != sessionStore.currentGeneration()) return VndbOutcome.Stale
            _staleVnIds.update { it + vnId }
            return VndbOutcome.Success(WriteResult.WrittenUnverified)
        }
        if (generation != sessionStore.currentGeneration()) return VndbOutcome.Stale
        if (refreshed == null) {
            _staleVnIds.update { it + vnId }
            return VndbOutcome.Success(WriteResult.WrittenUnverified)
        }
        _baselines.update { it + (vnId to refreshed) }
        _staleVnIds.update { it - vnId }
        _writeVersion.update { it + 1 }
        if (baseline == null) {
            _mineStale.value = true
        } else {
            _mine.update { entries ->
                entries.map { entry ->
                    if (entry.id == vnId) {
                        entry.copy(
                            vote = refreshed.vote,
                            labels = refreshed.labels,
                            lastmod = refreshed.lastmod,
                            voted = refreshed.voted,
                        )
                    } else {
                        entry
                    }
                }
            }
        }
        return VndbOutcome.Success(WriteResult.Committed(refreshed))
    } finally {
        writeInFlight.set(false)
    }
}

fun markBaselineStale(vnId: String) {
    _staleVnIds.update { it + vnId }
}
```

同时在文件头补上：

```kotlin
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import com.lwq.baoku.feature.vndb.domain.PatchPlan
import com.lwq.baoku.feature.vndb.domain.buildPatch
```

- [ ] **Step 4: 运行测试确认 GREEN**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.data.VndbRepositoryWriteTest" --tests "com.lwq.baoku.feature.vndb.data.VndbRepositoryReadTest"`
Expected: `BUILD SUCCESSFUL`；写回 7 例、读取 9 例均 0 失败 0 错误。

- [ ] **Step 5: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/data/VndbRepository.kt feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/data/VndbRepositoryWriteTest.kt
git commit -m "功能：强制重读并一致发布 VNDB 写回结果"
```

---

### Task 9: UI 公共骨架、VNDB 入口与账号页

**Files:**
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbUi.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbEntryScreen.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbAccountScreen.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/ui/VndbUiTextTest.kt`

- [ ] **Step 1: 写失败测试，先钉死账号摘要与权限文案**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/ui/VndbUiTextTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.ui

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.AccountSnapshot
import com.lwq.baoku.feature.vndb.domain.VndbAccess
import org.junit.Assert.assertEquals
import org.junit.Test

class VndbUiTextTest {
    private fun logged(access: VndbAccess) = AccountSession.LoggedIn(
        AccountSnapshot(AuthInfo("u12345", "example_user", emptyList()), access),
        generation = 1,
    )

    @Test
    fun accountSummaryDistinguishesLoggedOutStoredAndLoggedIn() {
        assertEquals("未登录", accountLabel(AccountSession.LoggedOut, hasStoredToken = false))
        assertEquals("token 待验证", accountLabel(AccountSession.LoggedOut, hasStoredToken = true))
        assertEquals("example_user · 可读写", accountLabel(logged(VndbAccess(true, true)), true))
        assertEquals("example_user · 只读", accountLabel(logged(VndbAccess(true, false)), true))
        assertEquals("example_user · 无读取权限", accountLabel(logged(VndbAccess(false, false)), true))
    }

    @Test
    fun permissionLabelAndWriteGateAreExplicit() {
        assertEquals("可读可写", permissionLabel(VndbAccess(true, true)))
        assertEquals("只读", permissionLabel(VndbAccess(true, false)))
        assertEquals("无读取权限", permissionLabel(VndbAccess(false, false)))
        assertEquals("token 缺少 listwrite 权限", editGateLabel(VndbAccess(true, false)))
        assertEquals("token 缺少 listread 权限", editGateLabel(VndbAccess(false, false)))
        assertEquals("", editGateLabel(VndbAccess(true, true)))
    }
}
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.ui.VndbUiTextTest"`
Expected: FAIL，未解析 `accountLabel`、`permissionLabel`、`editGateLabel`。

- [ ] **Step 3: 写公共骨架、文本纯函数与 ViewModel 工厂**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbUi.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.lwq.baoku.core.designsystem.LwqLayoutMode
import com.lwq.baoku.core.designsystem.components.LwqIconButton
import com.lwq.baoku.core.designsystem.components.LwqScreenTitle
import com.lwq.baoku.core.designsystem.rememberLwqLayoutMode
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.domain.VndbAccess
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back

fun accountLabel(session: AccountSession, hasStoredToken: Boolean): String = when (session) {
    AccountSession.LoggedOut -> if (hasStoredToken) "token 待验证" else "未登录"
    is AccountSession.LoggedIn -> "${session.account.auth.username} · ${permissionLabel(session.account.access)}"
}

fun permissionLabel(access: VndbAccess): String = when {
    access.canWrite -> "可读写"
    access.canRead -> "只读"
    else -> "无读取权限"
}

fun editGateLabel(access: VndbAccess): String = when {
    access.canWrite -> ""
    access.canRead -> "token 缺少 listwrite 权限"
    else -> "token 缺少 listread 权限"
}

class VndbViewModelFactory<VM : ViewModel>(private val create: () -> VM) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
}

@Composable
fun VndbPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 720.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val mode = rememberLwqLayoutMode()
    val horizontal = if (mode == LwqLayoutMode.Compact) tokens.spacing.large else tokens.spacing.xlarge
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = maxWidth)
                .padding(horizontal = horizontal)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .imePadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = tokens.spacing.medium),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LwqIconButton(
                    icon = MiuixIcons.Regular.Back,
                    onClick = onBack,
                    size = 44.dp,
                    contentDescription = "返回",
                )
                Spacer(Modifier.width(tokens.spacing.small))
                LwqScreenTitle(text = title, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.padding(top = tokens.spacing.medium))
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
}
```

- [ ] **Step 4: 写入口页与账号页**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbEntryScreen.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.data.VndbRepository

@Composable
fun VndbEntryScreen(
    repository: VndbRepository,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onMine: () -> Unit,
    onAccount: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val session by repository.session.collectAsStateWithLifecycle()
    val hasStoredToken by repository.hasStoredToken.collectAsStateWithLifecycle()
    LaunchedEffect(repository) { repository.initialize() }

    VndbPage(title = "VNDB", onBack = onBack) {
        LwqCard {
            LwqText("账号", color = tokens.colors.textSecondary)
            Spacer(Modifier.height(tokens.spacing.xs))
            LwqText(accountLabel(session, hasStoredToken))
        }
        Spacer(Modifier.height(tokens.spacing.medium))
        LwqButton(
            onClick = onSearch,
            label = "搜索视觉小说",
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        )
        Spacer(Modifier.height(tokens.spacing.small))
        LwqButton(
            onClick = onMine,
            label = "我的列表",
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        )
        Spacer(Modifier.height(tokens.spacing.small))
        LwqButton(
            onClick = onAccount,
            label = "账号与 token",
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        )
    }
}
```

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbAccountScreen.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.components.LwqTextField
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import com.lwq.baoku.feature.vndb.data.VndbRepository
import kotlinx.coroutines.launch

class VndbAccountViewModel(private val repository: VndbRepository) : ViewModel() {
    var tokenDraft by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var messageIsError by mutableStateOf(false)
        private set

    fun onTokenChange(value: String) {
        tokenDraft = value
        message = null
    }

    fun verify() {
        if (busy || tokenDraft.isBlank()) return
        busy = true
        message = null
        viewModelScope.launch {
            when (val outcome = repository.verifyAndSave(tokenDraft)) {
                is VndbOutcome.Success -> {
                    tokenDraft = ""
                    message = "已保存"
                    messageIsError = false
                }
                is VndbOutcome.Failure -> {
                    message = outcome.error.userMessage()
                    messageIsError = true
                }
                VndbOutcome.Stale -> {
                    message = "账号已变化，请重新验证"
                    messageIsError = true
                }
            }
            busy = false
        }
    }

    fun clearToken() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val removed = repository.clearAccount()
            message = if (removed) "已清除 token" else "本地凭据清除失败，内存会话已退出"
            messageIsError = !removed
            busy = false
        }
    }
}

@Composable
fun VndbAccountScreen(repository: VndbRepository, onBack: () -> Unit) {
    val tokens = LocalLwqTokens.current
    val session by repository.session.collectAsStateWithLifecycle()
    val hasStoredToken by repository.hasStoredToken.collectAsStateWithLifecycle()
    val vm: VndbAccountViewModel = viewModel(
        key = "vndb-account",
        factory = VndbViewModelFactory { VndbAccountViewModel(repository) },
    )
    LaunchedEffect(repository) { repository.initialize() }

    VndbPage(title = "账号", onBack = onBack, maxWidth = 560.dp) {
        LwqCard {
            LwqText("当前账号", color = tokens.colors.textSecondary)
            Spacer(Modifier.height(tokens.spacing.xs))
            LwqText(accountLabel(session, hasStoredToken))
            when (val current = session) {
                is AccountSession.LoggedIn -> {
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqText("用户 id：${current.account.auth.id}", color = tokens.colors.textSecondary)
                    val permissions = current.account.auth.permissions
                    LwqText(
                        "listread：${if ("listread" in permissions) "有" else "无"} · " +
                            "listwrite：${if ("listwrite" in permissions) "有" else "无"}",
                        color = tokens.colors.textSecondary,
                    )
                    LwqText(permissionLabel(current.account.access), color = tokens.colors.textSecondary)
                }
                AccountSession.LoggedOut -> Unit
            }
        }
        Spacer(Modifier.height(tokens.spacing.medium))
        LwqTextField(
            value = vm.tokenDraft,
            onValueChange = vm::onTokenChange,
            label = "VNDB API token",
            placeholder = "粘贴 token，仅用于验证与保存",
            enabled = !vm.busy,
            keyboardType = KeyboardType.Password,
            visualTransformation = PasswordVisualTransformation(),
        )
        Spacer(Modifier.height(tokens.spacing.medium))
        LwqButton(
            onClick = vm::verify,
            label = if (vm.busy) "验证中…" else "验证并保存",
            enabled = !vm.busy && vm.tokenDraft.isNotBlank(),
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        )
        vm.message?.let { text ->
            Spacer(Modifier.height(tokens.spacing.small))
            LwqText(
                text = text,
                color = if (vm.messageIsError) tokens.colors.danger else tokens.colors.textSecondary,
            )
        }
        Spacer(Modifier.height(tokens.spacing.medium))
        LwqButton(
            onClick = vm::clearToken,
            label = "清除 token",
            enabled = !vm.busy && (hasStoredToken || session is AccountSession.LoggedIn),
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        )
        Spacer(Modifier.height(tokens.spacing.small))
        LwqText(
            "token 只保存在本机的独立加密存储中，界面不会回显明文。",
            color = tokens.colors.textSecondary,
        )
    }
}
```

- [ ] **Step 5: 运行测试并检查公共约束**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.ui.VndbUiTextTest"`
Expected: `BUILD SUCCESSFUL`；`tests="2" failures="0" errors="0"`。随后执行：

```powershell
rg -n "MaterialTheme|MiuixTheme|BaTheme|when \(.*skin|Color\(0x|isSystemInDarkTheme" feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui
```

Expected: 无输出。账号页只在用户点击“验证并保存”后调用 `verifyAndSave`，清除只在显式按钮触发。

- [ ] **Step 6: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbUi.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbEntryScreen.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbAccountScreen.kt feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/ui/VndbUiTextTest.kt
git commit -m "界面：建立 VNDB 入口与账号页"
```

---

### Task 10: 公开搜索、我的列表与统一敏感封面组件

**Files:**
- Modify: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbUi.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbSearchScreen.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbMineScreen.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/ui/VndbSearchLogicTest.kt`

- [ ] **Step 1: 写失败测试，先钉死 300ms 去抖、清空取消与旧请求丢弃**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/ui/VndbSearchLogicTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.ui

import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbSearchLogicTest {
    private fun vn(id: String) = VnSummary(id, id, null, null, null, null, null)

    @Test
    fun blankQueryNeverCallsSearchAndClearsImmediately() = runBlocking {
        var calls = 0
        val controller = SearchController(this, debounceMs = 20, search = {
            calls += 1
            VndbOutcome.Success(emptyList())
        })
        controller.onQueryChange("   ")
        delay(50)
        assertEquals(0, calls)
        assertFalse(controller.state.value.loading)
        assertNull(controller.state.value.results)
        controller.onQueryChange("x")
        controller.clear()
        assertFalse(controller.state.value.loading)
        assertEquals("", controller.state.value.query)
    }

    @Test
    fun debounceCollapsesRapidTypingAndRetryRepeatsCurrentQuery() = runBlocking {
        val queries = mutableListOf<String>()
        var fail = true
        val controller = SearchController(this, debounceMs = 20, search = { query ->
            queries += query
            if (fail) VndbOutcome.Failure(VndbError.HttpFailure(500))
            else VndbOutcome.Success(listOf(vn("v17")))
        })
        controller.onQueryChange("a")
        controller.onQueryChange("ab")
        controller.onQueryChange("abc")
        delay(70)
        assertEquals(listOf("abc"), queries)
        assertTrue(controller.state.value.error!!.contains("500"))
        fail = false
        controller.retry()
        delay(30)
        assertEquals(listOf("abc", "abc"), queries)
        assertEquals(listOf("v17"), controller.state.value.results!!.map { it.id })
    }

    @Test
    fun lateOldResponseCannotOverwriteNewQueryResult() = runBlocking {
        val oldGate = CompletableDeferred<Unit>()
        val controller = SearchController(this, debounceMs = 20, search = { query ->
            if (query == "old") {
                oldGate.await()
                VndbOutcome.Success(listOf(vn("v1")))
            } else {
                VndbOutcome.Success(listOf(vn("v2")))
            }
        })
        controller.onQueryChange("old")
        delay(35)
        controller.onQueryChange("new")
        delay(60)
        assertEquals(listOf("v2"), controller.state.value.results!!.map { it.id })
        oldGate.complete(Unit)
        delay(20)
        assertEquals(listOf("v2"), controller.state.value.results!!.map { it.id })
    }
}
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.ui.VndbSearchLogicTest"`
Expected: FAIL，未解析 `SearchController`。

- [ ] **Step 3: 写搜索控制器与 ViewModel**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbSearchScreen.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqEmptyState
import com.lwq.baoku.core.designsystem.components.LwqIconButton
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.components.LwqTextField
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import com.lwq.baoku.feature.vndb.data.VndbRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close

data class SearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val results: List<VnSummary>? = null,
    val error: String? = null,
)

class SearchController(
    private val scope: CoroutineScope,
    private val debounceMs: Long,
    private val search: suspend (String) -> VndbOutcome<List<VnSummary>>,
) {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state
    private var timer: Job? = null
    private var request: Job? = null
    private var sequence = 0L

    fun onQueryChange(raw: String) {
        timer?.cancel()
        request?.cancel()
        val current = ++sequence
        val query = raw.trim()
        _state.value = SearchUiState(query = raw)
        if (query.isEmpty()) return
        timer = scope.launch {
            delay(debounceMs)
            if (current != sequence) return@launch
            start(query, current)
        }
    }

    fun retry() {
        val query = _state.value.query.trim()
        if (query.isEmpty()) return
        timer?.cancel()
        request?.cancel()
        start(query, ++sequence)
    }

    fun clear() {
        sequence += 1
        timer?.cancel()
        request?.cancel()
        _state.value = SearchUiState()
    }

    private fun start(query: String, current: Long) {
        _state.update { it.copy(loading = true, results = null, error = null) }
        request = scope.launch {
            when (val outcome = search(query)) {
                is VndbOutcome.Success -> if (current == sequence) {
                    _state.update { it.copy(loading = false, results = outcome.value, error = null) }
                }
                is VndbOutcome.Failure -> if (current == sequence) {
                    _state.update { it.copy(loading = false, results = null, error = outcome.error.userMessage()) }
                }
                VndbOutcome.Stale -> Unit
            }
        }
    }
}

class VndbSearchViewModel(repository: VndbRepository) : ViewModel() {
    private val controller = SearchController(viewModelScope, debounceMs = 300, search = repository::search)
    val state: StateFlow<SearchUiState> = controller.state
    fun onQueryChange(value: String) = controller.onQueryChange(value)
    fun retry() = controller.retry()
    fun clear() = controller.clear()
}

@Composable
fun VndbSearchScreen(repository: VndbRepository, onBack: () -> Unit, onOpenDetail: (String) -> Unit) {
    val tokens = LocalLwqTokens.current
    val vm: VndbSearchViewModel = viewModel(
        key = "vndb-search",
        factory = VndbViewModelFactory { VndbSearchViewModel(repository) },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    VndbPage(title = "搜索", onBack = onBack) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LwqTextField(
                value = state.query,
                onValueChange = vm::onQueryChange,
                modifier = Modifier.weight(1f),
                placeholder = "输入关键词搜索",
                imeAction = ImeAction.Search,
                onImeAction = vm::retry,
            )
            if (state.query.isNotEmpty()) {
                Spacer(Modifier.width(tokens.spacing.xs))
                LwqIconButton(
                    icon = MiuixIcons.Regular.Close,
                    onClick = vm::clear,
                    size = 44.dp,
                    iconSize = 20.dp,
                    contentDescription = "清除搜索",
                )
            }
        }
        Spacer(Modifier.height(tokens.spacing.medium))
        when {
            state.query.isBlank() && state.results == null -> {
                LwqText("输入关键词搜索", color = tokens.colors.textSecondary)
            }
            state.loading -> LwqText("加载中…", color = tokens.colors.textSecondary)
            state.error != null -> {
                LwqText(state.error!!, color = tokens.colors.danger)
                Spacer(Modifier.height(tokens.spacing.small))
                LwqButton(onClick = vm::retry, label = "重试")
            }
            state.results != null && state.results!!.isEmpty() -> {
                LwqEmptyState(title = "未找到相关作品", subtitle = "换一个关键词再试")
            }
            state.results != null -> {
                state.results!!.forEach { vn ->
                    LwqCard(modifier = Modifier.clickable { onOpenDetail(vn.id) }) {
                        VndbCover(
                            cover = vn.image,
                            title = vn.title,
                            repository = repository,
                            modifier = Modifier.fillMaxWidth().height(140.dp),
                        )
                        Spacer(Modifier.height(tokens.spacing.small))
                        LwqText(
                            text = vn.title,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        vn.alttitle?.let { LwqText(it, color = tokens.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        LwqText(
                            text = "评分 ${vn.rating ?: "暂无"} · ${vn.votecount ?: 0} 人评分",
                            color = tokens.colors.textSecondary,
                        )
                    }
                    Spacer(Modifier.height(tokens.spacing.small))
                }
            }
        }
    }
}
```

在 `VndbUi.kt` 末尾追加统一封面组件：

```kotlin
@Composable
fun VndbCover(
    cover: com.lwq.baoku.feature.vndb.api.CoverInfo?,
    title: String,
    repository: VndbRepository,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalLwqTokens.current
    val url = cover?.url
    val sensitive = cover.requiresMask()
    var revealed by remember(url) { mutableStateOf(!sensitive) }
    var attempt by remember(url) { mutableIntStateOf(0) }
    var bitmap by remember(url) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url, revealed, attempt) {
        if (url == null || !revealed) return@LaunchedEffect
        val bytes = repository.loadCover(url)
        bitmap = bytes?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        failed = bitmap == null
    }
    Box(
        modifier = modifier
            .background(tokens.colors.surfaceVariant, androidx.compose.foundation.shape.RoundedCornerShape(tokens.shapes.medium))
            .border(1.dp, tokens.colors.hairline, androidx.compose.foundation.shape.RoundedCornerShape(tokens.shapes.medium)),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            androidx.compose.foundation.Image(
                bitmap = image.asImageBitmap(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (cover != null && url != null && sensitive && !revealed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LwqText("敏感封面已遮罩", color = tokens.colors.textSecondary)
                Spacer(Modifier.height(tokens.spacing.xs))
                LwqButton(
                    onClick = { revealed = true },
                    label = "显示封面",
                    modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                )
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LwqText(if (failed) "封面加载失败" else "暂无封面", color = tokens.colors.textSecondary)
                if (failed) {
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqButton(
                        onClick = { failed = false; attempt += 1 },
                        label = "重试封面",
                        modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                    )
                }
            }
        }
    }
}
```

在 `VndbUi.kt` 顶部补齐该组件所需导入：

```kotlin
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.domain.requiresMask
```

- [ ] **Step 4: 写我的列表页**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbMineScreen.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqEmptyState
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.data.MineLoad
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.domain.voteToUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class MineUiState(
    val loading: Boolean = false,
    val entries: List<UlistEntry> = emptyList(),
    val error: String? = null,
    val failedPage: Int? = null,
)

class VndbMineViewModel(private val repository: VndbRepository) : ViewModel() {
    var state by mutableStateOf(MineUiState())
        private set
    private var loadJob: Job? = null

    fun refresh() {
        loadJob?.cancel()
        state = state.copy(loading = true, error = null, failedPage = null)
        loadJob = viewModelScope.launch {
            state = when (val outcome = repository.loadMine()) {
                is VndbOutcome.Success -> when (val load = outcome.value) {
                    is MineLoad.Complete -> MineUiState(entries = load.entries)
                    is MineLoad.Partial -> MineUiState(
                        entries = load.entries,
                        error = load.error.userMessage(),
                        failedPage = load.failedPage,
                    )
                }
                is VndbOutcome.Failure -> MineUiState(error = outcome.error.userMessage())
                VndbOutcome.Stale -> MineUiState()
            }
        }
    }

    fun retryFailedPage() {
        val page = state.failedPage ?: return
        loadJob?.cancel()
        state = state.copy(loading = true, error = null)
        loadJob = viewModelScope.launch {
            state = when (val outcome = repository.retryMine(state.entries, page)) {
                is VndbOutcome.Success -> when (val load = outcome.value) {
                    is MineLoad.Complete -> MineUiState(entries = load.entries)
                    is MineLoad.Partial -> MineUiState(
                        entries = load.entries,
                        error = load.error.userMessage(),
                        failedPage = load.failedPage,
                    )
                }
                is VndbOutcome.Failure -> state.copy(loading = false, error = outcome.error.userMessage())
                VndbOutcome.Stale -> MineUiState()
            }
        }
    }

    fun clear() {
        loadJob?.cancel()
        state = MineUiState()
    }
}

@Composable
fun VndbMineScreen(
    repository: VndbRepository,
    onBack: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onAccount: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val session by repository.session.collectAsStateWithLifecycle()
    val stale by repository.mineStale.collectAsStateWithLifecycle()
    val vm: VndbMineViewModel = viewModel(
        key = "vndb-mine",
        factory = VndbViewModelFactory { VndbMineViewModel(repository) },
    )
    val current = session as? AccountSession.LoggedIn
    LaunchedEffect(current?.generation) {
        if (current?.account?.access?.canRead == true) vm.refresh()
        else vm.clear()
    }

    VndbPage(title = "我的列表", onBack = onBack) {
        when {
            current == null -> {
                LwqEmptyState(title = "先到账号页登录", subtitle = "登录后可读取个人列表与标签")
                LwqButton(onClick = onAccount, label = "去账号页")
            }
            !current.account.access.canRead -> {
                LwqEmptyState(title = "token 缺少 listread 权限", subtitle = "请到账号页更换 token")
                LwqButton(onClick = onAccount, label = "去账号页")
            }
            vm.state.loading && vm.state.entries.isEmpty() -> LwqText("加载中…", color = tokens.colors.textSecondary)
            vm.state.error != null && vm.state.entries.isEmpty() -> {
                LwqText(vm.state.error!!, color = tokens.colors.danger)
                Spacer(Modifier.height(tokens.spacing.small))
                LwqButton(onClick = vm::refresh, label = "重试")
            }
            vm.state.entries.isEmpty() -> LwqEmptyState(title = "列表还是空的", subtitle = "在作品详情页保存收藏后会出现在这里")
            else -> {
                if (stale) {
                    LwqCard {
                        LwqText("列表已过期，请重新加载", color = tokens.colors.textSecondary)
                        Spacer(Modifier.height(tokens.spacing.xs))
                        LwqButton(onClick = vm::refresh, label = "重新加载")
                    }
                    Spacer(Modifier.height(tokens.spacing.small))
                }
                vm.state.entries.forEach { entry ->
                    LwqCard(modifier = Modifier.clickable { onOpenDetail(entry.id) }) {
                        VndbCover(
                            cover = entry.vn.image,
                            title = entry.vn.title,
                            repository = repository,
                            modifier = Modifier.fillMaxWidth().height(120.dp),
                        )
                        Spacer(Modifier.height(tokens.spacing.small))
                        LwqText(entry.vn.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        LwqText(
                            "评分 ${voteToUi(entry.vote).ifEmpty { "未评分" }} · " +
                                entry.labels.joinToString(" / ") { it.label }.ifEmpty { "无标签" },
                            color = tokens.colors.textSecondary,
                        )
                    }
                    Spacer(Modifier.height(tokens.spacing.small))
                }
                if (vm.state.failedPage != null) {
                    LwqText("加载失败，点击重试", color = tokens.colors.danger)
                    LwqButton(onClick = vm::retryFailedPage, label = "重试这一页")
                }
            }
        }
    }
}
```

- [ ] **Step 5: 运行测试确认 GREEN**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.ui.VndbSearchLogicTest" --tests "com.lwq.baoku.feature.vndb.data.VndbRepositoryReadTest"`
Expected: `BUILD SUCCESSFUL`；搜索逻辑 3 例、仓库读取 9 例均通过。三皮肤下的搜索、我的列表与封面视觉只做第 13 节设备验收，不用该命令冒充完成。

- [ ] **Step 6: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbUi.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbSearchScreen.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbMineScreen.kt feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/ui/VndbSearchLogicTest.kt
git commit -m "界面：实现 VNDB 搜索我的列表与敏感封面"
```

---

### Task 11: 详情页、收藏编辑浮层与只重读的失败恢复

**Files:**
- Modify: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/data/VndbRepository.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbDetailScreen.kt`
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbEditSheet.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/ui/VndbEditDraftTest.kt`

- [ ] **Step 1: 写失败测试，先钉死编辑基线到草稿的映射**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/ui/VndbEditDraftTest.kt`：

```kotlin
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
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.ui.VndbEditDraftTest"`
Expected: FAIL，未解析 `draftFromBaseline`。

- [ ] **Step 3: 在仓库补上只重读入口**

在 `VndbRepository.kt` 的 `markBaselineStale` 后加入：

```kotlin
suspend fun confirmReread(vnId: String): VndbOutcome<ListBaseline?> {
    if (!VndbRoutes.isValidVnId(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
    val logged = loggedIn() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
    if (!logged.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
    val generation = sessionStore.currentGeneration()
    return try {
        val refreshed = remote.baseline(logged.account.auth.id, vnId)
        if (generation != sessionStore.currentGeneration()) return VndbOutcome.Stale
        if (refreshed == null) {
            _staleVnIds.update { it + vnId }
            VndbOutcome.Success(null)
        } else {
            val wasInList = _baselines.value[vnId] != null
            _baselines.update { it + (vnId to refreshed) }
            _staleVnIds.update { it - vnId }
            _writeVersion.update { it + 1 }
            if (wasInList) {
                _mine.update { entries ->
                    entries.map { entry ->
                        if (entry.id == vnId) {
                            entry.copy(vote = refreshed.vote, labels = refreshed.labels, lastmod = refreshed.lastmod, voted = refreshed.voted)
                        } else {
                            entry
                        }
                    }
                }
            } else {
                _mineStale.value = true
            }
            VndbOutcome.Success(refreshed)
        }
    } catch (error: VndbError) {
        if (generation != sessionStore.currentGeneration()) VndbOutcome.Stale else VndbOutcome.Failure(error)
    }
}
```

- [ ] **Step 4: 写编辑草稿映射与编辑浮层**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbEditSheet.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCheck
import com.lwq.baoku.core.designsystem.components.LwqDialogSheet
import com.lwq.baoku.core.designsystem.components.LwqRadioRow
import com.lwq.baoku.core.designsystem.components.LwqSettingsRow
import com.lwq.baoku.core.designsystem.components.LwqSheetHeader
import com.lwq.baoku.core.designsystem.components.LwqSheetPosition
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.components.LwqTextField
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.domain.EditState
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import com.lwq.baoku.feature.vndb.domain.PatchPlan
import com.lwq.baoku.feature.vndb.domain.StatusLabelIds
import com.lwq.baoku.feature.vndb.domain.buildPatch
import com.lwq.baoku.feature.vndb.domain.otherOptions
import com.lwq.baoku.feature.vndb.domain.statusOptions
import com.lwq.baoku.feature.vndb.domain.voteToUi
import com.lwq.baoku.feature.vndb.domain.writableLabelIds

fun draftFromBaseline(baseline: ListBaseline?, table: LabelTable): FavoriteDraft {
    val writable = writableLabelIds(table)
    val labels = baseline?.labels.orEmpty().map { it.id }
    val status = labels.firstOrNull { it in StatusLabelIds && it in writable }
    val others = labels.filter { it in writable && it !in StatusLabelIds }.toSet()
    return FavoriteDraft(statusId = status, otherIds = others, voteText = voteToUi(baseline?.vote))
}

private fun EditState.draft(): FavoriteDraft? = when (this) {
    is EditState.Editing -> draft
    is EditState.Saving -> draft
    is EditState.Failed -> draft
    is EditState.AuthFailed -> draft
    is EditState.Rereading -> draft
    is EditState.RefreshFailed -> draft
    EditState.Closed, is EditState.Succeeded -> null
}

private fun EditState.editable(): Boolean = this is EditState.Editing || this is EditState.Failed || this is EditState.AuthFailed

@Composable
fun VndbEditSheet(
    visible: Boolean,
    state: EditState,
    baseline: ListBaseline?,
    table: LabelTable?,
    onDraftChanged: (FavoriteDraft) -> Unit,
    onSave: () -> Unit,
    onRetryRead: () -> Unit,
    onDismiss: () -> Unit,
    onExited: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val retained = remember { mutableStateOf<Pair<EditState, FavoriteDraft>?>(state.draft()?.let { state to it }) }
    LaunchedEffect(state) {
        state.draft()?.let { retained.value = state to it }
    }
    val shown = retained.value ?: return
    val draft = shown.second
    val effectiveState = if (state is EditState.Closed || state is EditState.Succeeded) shown.first else state
    val enabled = effectiveState.editable()
    val plan = if (table == null) PatchPlan.Invalid else buildPatch(baseline, draft, table)
    val inFlight = effectiveState is EditState.Saving || effectiveState is EditState.Rereading

    LwqDialogSheet(
        visible = visible,
        onDismiss = { if (!inFlight) onDismiss() },
        position = LwqSheetPosition.Bottom,
        onExited = onExited,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                LwqSheetHeader(title = "编辑收藏")
                Spacer(Modifier.height(tokens.spacing.small))
                if (baseline == null) {
                    LwqText("保存会把该作品加入列表。", color = tokens.colors.textSecondary)
                    Spacer(Modifier.height(tokens.spacing.xs))
                }
                LwqText(
                    "清空标签与评分不等于移出列表，首版没有移出功能；Voted 由服务端维护。",
                    color = tokens.colors.textSecondary,
                )
                Spacer(Modifier.height(tokens.spacing.medium))
                LwqText("收藏状态", color = tokens.colors.textSecondary)
                if (table != null) {
                    statusOptions(table).forEach { option ->
                        val selected = draft.statusId == option.id
                        LwqRadioRow(
                            title = option.label,
                            selected = selected,
                            onClick = {
                                if (enabled) {
                                    onDraftChanged(draft.copy(statusId = if (selected) null else option.id))
                                }
                            },
                        )
                    }
                }
                Spacer(Modifier.height(tokens.spacing.medium))
                LwqText("其他标签", color = tokens.colors.textSecondary)
                if (table != null) {
                    otherOptions(table).forEach { option ->
                        val checked = option.id in draft.otherIds
                        val toggle = {
                            if (enabled) {
                                onDraftChanged(
                                    draft.copy(
                                        otherIds = if (checked) draft.otherIds - option.id else draft.otherIds + option.id,
                                    ),
                                )
                            }
                        }
                        LwqSettingsRow(
                            title = option.label,
                            onClick = if (enabled) toggle else null,
                            trailing = {
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                        .clickable(enabled = enabled) { toggle() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LwqCheck(checked = checked, onCheckedChange = { if (enabled) toggle() })
                                }
                            },
                        )
                    }
                }
                Spacer(Modifier.height(tokens.spacing.medium))
                LwqTextField(
                    value = draft.voteText,
                    onValueChange = { if (enabled) onDraftChanged(draft.copy(voteText = it)) },
                    label = "评分（1.0–10.0，可留空）",
                    placeholder = "例如 8.5",
                    keyboardType = KeyboardType.Decimal,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (draft.voteText.isNotBlank() && plan == PatchPlan.Invalid) {
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqText("评分需为 1.0–10.0，最多一位小数", color = tokens.colors.danger)
                }
                if (plan == PatchPlan.NoChange) {
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqText("没有可保存的更改", color = tokens.colors.textSecondary)
                }
                when (effectiveState) {
                    is EditState.Failed -> LwqText("写入未确认：${effectiveState.error.userMessage()}", color = tokens.colors.danger)
                    is EditState.AuthFailed -> LwqText("${effectiveState.error.userMessage()}；已保存 token 仍保留，请到账号页处理", color = tokens.colors.danger)
                    is EditState.RefreshFailed -> LwqText("已写入，但状态读取失败；请只重新读取，不要重复保存。", color = tokens.colors.danger)
                    else -> Unit
                }
                Spacer(Modifier.height(tokens.spacing.medium))
                Column(Modifier.fillMaxWidth()) {
                    LwqButton(
                        onClick = onDismiss,
                        label = "关闭",
                        enabled = !inFlight,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                    )
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqButton(
                        onClick = onSave,
                        label = if (inFlight) "保存中…" else "保存",
                        enabled = enabled && plan is PatchPlan.Ready,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                    )
                    if (effectiveState is EditState.RefreshFailed) {
                        LwqButton(
                            onClick = onRetryRead,
                            label = "重新读取",
                            enabled = true,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                        )
                    }
                }
            }
        }
    }
}
```

- [ ] **Step 5: 写详情页 ViewModel 与页面**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbDetailScreen.kt`：

```kotlin
package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqEmptyState
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.VndbRoutes
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.data.WriteResult
import com.lwq.baoku.feature.vndb.domain.EditEvent
import com.lwq.baoku.feature.vndb.domain.EditState
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import com.lwq.baoku.feature.vndb.domain.buildPatch
import com.lwq.baoku.feature.vndb.domain.groupTags
import com.lwq.baoku.feature.vndb.domain.reduceEdit
import com.lwq.baoku.feature.vndb.domain.voteToUi
import kotlinx.coroutines.launch

class VndbDetailViewModel(
    private val repository: VndbRepository,
    private val vnId: String,
) : ViewModel() {
    var loadingPublic by mutableStateOf(true)
        private set
    var detail by mutableStateOf<VnDetail?>(null)
        private set
    var publicError by mutableStateOf<String?>(null)
        private set
    var loadingPersonal by mutableStateOf(false)
        private set
    var baselineError by mutableStateOf<String?>(null)
        private set
    var labelsError by mutableStateOf<String?>(null)
        private set
    var editState by mutableStateOf<EditState>(EditState.Closed)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var revealSpoilers by mutableStateOf(false)
        private set

    fun loadPublic() {
        if (!VndbRoutes.isValidVnId(vnId)) {
            loadingPublic = false
            publicError = "条目编号无效"
            return
        }
        loadingPublic = true
        publicError = null
        viewModelScope.launch {
            when (val outcome = repository.detail(vnId)) {
                is VndbOutcome.Success -> {
                    detail = outcome.value
                    loadingPublic = false
                    if (outcome.value == null) publicError = "条目不存在"
                }
                is VndbOutcome.Failure -> {
                    loadingPublic = false
                    publicError = outcome.error.userMessage()
                }
                VndbOutcome.Stale -> loadingPublic = false
            }
        }
    }

    fun loadPersonal() {
        val current = repository.session.value as? AccountSession.LoggedIn ?: return
        if (!current.account.access.canRead) return
        loadingPersonal = true
        baselineError = null
        labelsError = null
        viewModelScope.launch {
            when (val labels = repository.loadLabels()) {
                is VndbOutcome.Success -> labelsError = null
                is VndbOutcome.Failure -> labelsError = labels.error.userMessage()
                VndbOutcome.Stale -> loadingPersonal = false
            }
            if (labelsError == null) {
                when (val baseline = repository.loadBaseline(vnId)) {
                    is VndbOutcome.Success -> baselineError = null
                    is VndbOutcome.Failure -> baselineError = baseline.error.userMessage()
                    VndbOutcome.Stale -> Unit
                }
            }
            loadingPersonal = false
        }
    }

    fun toggleSpoilers() {
        revealSpoilers = !revealSpoilers
    }

    fun openEdit() {
        val current = repository.session.value as? AccountSession.LoggedIn ?: return
        if (!current.account.access.canWrite) return
        val table = repository.labels.value
        if (table == null) {
            message = "标签表加载失败，请重试"
            return
        }
        val baselineLoaded = repository.baselines.value.containsKey(vnId)
        if (!baselineLoaded) {
            message = "个人收藏基线尚未就绪"
            return
        }
        val draft = draftFromBaseline(repository.baselines.value[vnId], table)
        editState = reduceEdit(editState, EditEvent.Start(draft))
        message = null
    }

    fun onDraftChanged(draft: FavoriteDraft) {
        editState = reduceEdit(editState, EditEvent.DraftChanged(draft))
        message = null
    }

    fun dismissEdit() {
        val state = editState
        if (state is EditState.Saving || state is EditState.Rereading) return
        if (state is EditState.RefreshFailed) repository.markBaselineStale(vnId)
        editState = reduceEdit(state, EditEvent.Dismiss)
    }

    fun onSheetExited() {
        if (editState is EditState.Succeeded) editState = reduceEdit(editState, EditEvent.ExitFinished)
    }

    fun save() {
        val state = editState
        val draft = when (state) {
            is EditState.Editing -> state.draft
            is EditState.Failed -> state.draft
            is EditState.AuthFailed -> state.draft
            else -> return
        }
        editState = reduceEdit(state, EditEvent.Save)
        viewModelScope.launch {
            when (val outcome = repository.patchAndReread(vnId, draft)) {
                is VndbOutcome.Success -> when (val result = outcome.value) {
                    is WriteResult.Committed -> {
                        editState = reduceEdit(editState, EditEvent.PatchAccepted)
                        editState = reduceEdit(editState, EditEvent.RereadSucceeded(result.baseline))
                        editState = reduceEdit(editState, EditEvent.ExitFinished)
                        message = "已保存"
                    }
                    WriteResult.NoChange -> {
                        editState = EditState.Editing(draft)
                        message = "没有可保存的更改"
                    }
                    WriteResult.Busy -> editState = EditState.Editing(draft)
                    WriteResult.WrittenUnverified -> {
                        editState = reduceEdit(editState, EditEvent.PatchAccepted)
                        editState = reduceEdit(editState, EditEvent.RereadFailed)
                    }
                    is WriteResult.Unconfirmed -> {
                        editState = reduceEdit(editState, EditEvent.PatchRejected(result.error))
                        message = result.error.userMessage()
                    }
                }
                is VndbOutcome.Failure -> {
                    editState = reduceEdit(editState, EditEvent.PatchRejected(outcome.error))
                    message = outcome.error.userMessage()
                }
                VndbOutcome.Stale -> editState = EditState.Closed
            }
        }
    }

    fun retryRead() {
        if (editState !is EditState.RefreshFailed) return
        editState = reduceEdit(editState, EditEvent.RetryRead)
        viewModelScope.launch {
            when (val outcome = repository.confirmReread(vnId)) {
                is VndbOutcome.Success -> if (outcome.value != null) {
                    editState = reduceEdit(editState, EditEvent.RereadSucceeded(outcome.value))
                    editState = reduceEdit(editState, EditEvent.ExitFinished)
                    message = "已重新读取"
                } else {
                    editState = reduceEdit(editState, EditEvent.RereadFailed)
                }
                is VndbOutcome.Failure -> editState = reduceEdit(editState, EditEvent.RereadFailed)
                VndbOutcome.Stale -> editState = EditState.Closed
            }
        }
    }
}

@Composable
fun VndbDetailScreen(
    repository: VndbRepository,
    vnId: String,
    onBack: () -> Unit,
    onAccount: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val session by repository.session.collectAsStateWithLifecycle()
    val baselines by repository.baselines.collectAsStateWithLifecycle()
    val labels by repository.labels.collectAsStateWithLifecycle()
    val staleIds by repository.staleVnIds.collectAsStateWithLifecycle()
    val vm: VndbDetailViewModel = viewModel(
        key = "vndb-detail-$vnId",
        factory = VndbViewModelFactory { VndbDetailViewModel(repository, vnId) },
    )
    val current = session as? AccountSession.LoggedIn
    LaunchedEffect(vnId) { vm.loadPublic() }
    LaunchedEffect(current?.generation) { if (current?.account?.access?.canRead == true) vm.loadPersonal() }
    val baseline = baselines[vnId]
    val baselineLoaded = baselines.containsKey(vnId)

    VndbPage(title = "详情", onBack = onBack) {
        when {
            vm.loadingPublic -> LwqText("加载中…", color = tokens.colors.textSecondary)
            vm.publicError != null -> {
                LwqText(vm.publicError!!, color = tokens.colors.danger)
                Spacer(Modifier.height(tokens.spacing.small))
                LwqButton(onClick = vm::loadPublic, label = "重试")
            }
            vm.detail == null -> LwqEmptyState(title = "条目不存在")
            else -> {
                val detail = vm.detail!!
                VndbCover(
                    cover = detail.image,
                    title = detail.title,
                    repository = repository,
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                )
                Spacer(Modifier.height(tokens.spacing.medium))
                LwqText(detail.title)
                detail.alttitle?.let { LwqText(it, color = tokens.colors.textSecondary) }
                LwqText(
                    "评分 ${detail.rating ?: "暂无"} · ${detail.votecount ?: 0} 人评分" +
                        (detail.released?.let { " · $it" } ?: ""),
                    color = tokens.colors.textSecondary,
                )
                detail.lengthMinutes?.let { LwqText("时长约 $it 分钟", color = tokens.colors.textSecondary) }
                if (detail.developers.isNotEmpty()) {
                    LwqText("制作：${detail.developers.joinToString(" / ")}", color = tokens.colors.textSecondary)
                }
                detail.description?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(tokens.spacing.medium))
                    LwqText(it)
                }
                Spacer(Modifier.height(tokens.spacing.medium))
                val groups = groupTags(detail.tags)
                if (groups.visible.isNotEmpty()) {
                    LwqText("标签", color = tokens.colors.textSecondary)
                    groups.visible.forEach { tag -> LwqText(tag.name) }
                }
                if (groups.spoiler.isNotEmpty()) {
                    LwqButton(
                        onClick = vm::toggleSpoilers,
                        label = if (vm.revealSpoilers) "收起剧透标签（${groups.spoiler.size}）" else "含剧透标签（${groups.spoiler.size}）",
                    )
                    if (vm.revealSpoilers) groups.spoiler.forEach { tag -> LwqText(tag.name, color = tokens.colors.textSecondary) }
                }
                Spacer(Modifier.height(tokens.spacing.large))
                LwqCard {
                    LwqText("个人收藏", color = tokens.colors.textSecondary)
                    when {
                        current == null -> {
                            LwqText("登录后可查看个人收藏与评分")
                            Spacer(Modifier.height(tokens.spacing.xs))
                            LwqButton(onClick = onAccount, label = "去账号页")
                        }
                        !current.account.access.canRead -> {
                            LwqText("token 缺少 listread 权限", color = tokens.colors.danger)
                            Spacer(Modifier.height(tokens.spacing.xs))
                            LwqButton(onClick = onAccount, label = "去账号页")
                        }
                        vm.loadingPersonal -> LwqText("个人状态加载中…", color = tokens.colors.textSecondary)
                        vm.labelsError != null -> {
                            LwqText("标签表加载失败：${vm.labelsError}", color = tokens.colors.danger)
                            LwqButton(onClick = vm::loadPersonal, label = "重试个人状态")
                        }
                        vm.baselineError != null -> {
                            LwqText(vm.baselineError!!, color = tokens.colors.danger)
                            LwqButton(onClick = vm::loadPersonal, label = "重试个人状态")
                        }
                        !baselineLoaded -> LwqText("个人状态尚未加载", color = tokens.colors.textSecondary)
                        else -> {
                            if (baseline == null) {
                                LwqText("尚未加入列表")
                            } else {
                                LwqText("评分 ${voteToUi(baseline.vote).ifEmpty { "未评分" }}")
                                LwqText(
                                    "标签 ${baseline.labels.joinToString(" / ") { it.label }.ifEmpty { "无" }}",
                                    color = tokens.colors.textSecondary,
                                )
                            }
                            if (vnId in staleIds) {
                                LwqText("个人状态已过期，请重新读取", color = tokens.colors.danger)
                                LwqButton(onClick = vm::loadPersonal, label = "重新读取个人状态")
                            }
                            if (!current.account.access.canWrite) {
                                Spacer(Modifier.height(tokens.spacing.xs))
                                LwqText(editGateLabel(current.account.access), color = tokens.colors.textSecondary)
                            } else {
                                Spacer(Modifier.height(tokens.spacing.small))
                                LwqButton(
                                    onClick = vm::openEdit,
                                    label = "编辑收藏",
                                    enabled = baselineLoaded && labels != null,
                                    modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                                )
                            }
                        }
                    }
                    vm.message?.let { LwqText(it, color = tokens.colors.textSecondary) }
                }
            }
        }
    }
    VndbEditSheet(
        visible = vm.editState !is EditState.Closed && vm.editState !is EditState.Succeeded,
        state = vm.editState,
        baseline = baseline,
        table = labels,
        onDraftChanged = vm::onDraftChanged,
        onSave = vm::save,
        onRetryRead = vm::retryRead,
        onDismiss = vm::dismissEdit,
        onExited = vm::onSheetExited,
    )
}
```

在 `VndbDetailScreen.kt` 补 `defaultMinSize` 导入：

```kotlin
import androidx.compose.foundation.layout.defaultMinSize
```

- [ ] **Step 6: 运行测试确认 GREEN**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.ui.VndbEditDraftTest" --tests "com.lwq.baoku.feature.vndb.data.VndbRepositoryWriteTest"`
Expected: `BUILD SUCCESSFUL`；草稿映射 2 例、写回仓库 7 例均 0 失败 0 错误。详情与浮层的键盘、滚动、三皮肤视觉留到第 13 节设备验收。

- [ ] **Step 7: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/data/VndbRepository.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbDetailScreen.kt feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/ui/VndbEditSheet.kt feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/ui/VndbEditDraftTest.kt
git commit -m "界面：实现 VNDB 详情与收藏编辑浮层"
```

---

### Task 12: `VndbTool` 路由注册与 `:app` 三处装配

**Files:**
- Create: `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/VndbTool.kt`
- Modify: `app/build.gradle.kts`
- Modify: `app/src/main/java/com/lwq/baoku/BaokuApp.kt`
- Test: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/VndbToolRouteContractTest.kt`

- [ ] **Step 1: 写失败测试，先钉死工具入口与五条沉浸路由**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/VndbToolRouteContractTest.kt`：

```kotlin
package com.lwq.baoku.feature.vndb

import com.lwq.baoku.core.featureapi.ToolEntry
import com.lwq.baoku.core.featureapi.toolRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbToolRouteContractTest {
    private val tool: ToolEntry = VndbTool()

    @Test
    fun toolIdentityOrderAndIconMatchTheToolboxContract() {
        assertEquals("vndb", tool.id)
        assertEquals("VNDB", tool.title)
        assertEquals("搜索视觉小说，管理收藏与评分", tool.description)
        assertEquals(2, tool.order)
        assertNotNull(tool.icon)
        assertEquals("toolbox/vndb", toolRoute(tool.id))
    }

    @Test
    fun fiveRoutesAreExactlyTheImmersiveSetAndKeepPrefix() {
        assertEquals(
            setOf(
                "toolbox/vndb",
                "toolbox/vndb/search",
                "toolbox/vndb/mine",
                "toolbox/vndb/account",
                "toolbox/vndb/detail/{vnId}",
            ),
            tool.immersiveRoutes,
        )
        assertTrue(tool.immersiveRoutes.all { it.startsWith("toolbox/vndb") })
    }
}
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.VndbToolRouteContractTest"`
Expected: FAIL，未解析 `VndbTool`。

- [ ] **Step 3: 写工具入口与共享仓库运行时**

创建 `feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/VndbTool.kt`：

```kotlin
package com.lwq.baoku.feature.vndb

import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.lwq.baoku.core.featureapi.ToolEntry
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.ui.VndbAccountScreen
import com.lwq.baoku.feature.vndb.ui.VndbDetailScreen
import com.lwq.baoku.feature.vndb.ui.VndbEntryScreen
import com.lwq.baoku.feature.vndb.ui.VndbMineScreen
import com.lwq.baoku.feature.vndb.ui.VndbSearchScreen
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Favorites

object VndbRuntime {
    @Volatile
    private var repository: VndbRepository? = null

    fun repository(context: Context): VndbRepository {
        repository?.let { return it }
        return synchronized(this) {
            repository ?: VndbRepository.create(context.applicationContext).also { repository = it }
        }
    }
}

class VndbTool : ToolEntry {
    override val id = "vndb"
    override val title = "VNDB"
    override val description = "搜索视觉小说，管理收藏与评分"
    override val icon = MiuixIcons.Regular.Favorites
    override val order = 2
    override val immersiveRoutes: Set<String> = VndbRoutes.immersiveRoutes

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(VndbRoutes.Entry) {
            val repository = VndbRuntime.repository(LocalContext.current)
            VndbEntryScreen(
                repository = repository,
                onBack = { navController.popBackStack() },
                onSearch = { navController.navigate(VndbRoutes.Search) },
                onMine = { navController.navigate(VndbRoutes.Mine) },
                onAccount = { navController.navigate(VndbRoutes.Account) },
            )
        }
        builder.composable(VndbRoutes.Search) {
            val repository = VndbRuntime.repository(LocalContext.current)
            VndbSearchScreen(
                repository = repository,
                onBack = { navController.popBackStack() },
                onOpenDetail = { vnId -> navController.navigate(VndbRoutes.detail(vnId)) },
            )
        }
        builder.composable(VndbRoutes.Mine) {
            val repository = VndbRuntime.repository(LocalContext.current)
            VndbMineScreen(
                repository = repository,
                onBack = { navController.popBackStack() },
                onOpenDetail = { vnId -> navController.navigate(VndbRoutes.detail(vnId)) },
                onAccount = { navController.navigate(VndbRoutes.Account) },
            )
        }
        builder.composable(VndbRoutes.Account) {
            val repository = VndbRuntime.repository(LocalContext.current)
            VndbAccountScreen(
                repository = repository,
                onBack = { navController.popBackStack() },
            )
        }
        builder.composable(
            route = VndbRoutes.DetailPattern,
            arguments = listOf(navArgument("vnId") { type = NavType.StringType }),
        ) { entry ->
            val repository = VndbRuntime.repository(LocalContext.current)
            VndbDetailScreen(
                repository = repository,
                vnId = entry.arguments?.getString("vnId").orEmpty(),
                onBack = { navController.popBackStack() },
                onAccount = { navController.navigate(VndbRoutes.Account) },
            )
        }
    }
}
```

- [ ] **Step 4: 装配应用依赖与工具列表**

在 `app/build.gradle.kts` 的 `dependencies` 中、`implementation(project(":feature:settings"))` 后加：

```kotlin
implementation(project(":feature:vndb"))
```

在 `app/src/main/java/com/lwq/baoku/BaokuApp.kt` 的 feature 导入区加：

```kotlin
import com.lwq.baoku.feature.vndb.VndbTool
```

把 `toolEntries` 改为：

```kotlin
private val toolEntries: List<ToolEntry> = listOf(
    CalendarTool(),
    CorpusTool(),
    VndbTool(),
)
```

保持 `toolEntries` 仍声明在 `featureRegistry` 之前，`ToolboxFeature(toolEntries)` 不改；`:feature:toolbox` 不导入 `VndbTool`。

- [ ] **Step 5: 运行测试与装配编译**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.VndbToolRouteContractTest" :app:compileDebugKotlin`
Expected: `BUILD SUCCESSFUL`；工具合约 2 例通过，`:app:compileDebugKotlin` 成功。

- [ ] **Step 6: 提交**

```powershell
git diff --check
git add feature/vndb/src/main/java/com/lwq/baoku/feature/vndb/VndbTool.kt feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/VndbToolRouteContractTest.kt app/build.gradle.kts app/src/main/java/com/lwq/baoku/BaokuApp.kt
git commit -m "功能：将 VNDB 工具接入工具箱与导航"
```

---

### Task 13: 边界守卫、文档、最终门禁与三皮肤人工验收矩阵

**Files:**
- Create: `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/VndbBoundaryTest.kt`
- Modify: `PROGRESS.md`
- Modify: `BACKLOG.md`

- [ ] **Step 1: 写失败测试，先钉死依赖/皮肤边界与文档落点**

创建 `feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/VndbBoundaryTest.kt`：

```kotlin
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
```

- [ ] **Step 2: 运行测试确认 RED**

Run: `.\gradlew :feature:vndb:testDebugUnitTest --tests "com.lwq.baoku.feature.vndb.VndbBoundaryTest"`
Expected: FAIL；前两例通过，第三例失败于 `PROGRESS.md` 尚无“VNDB 账号与个人列表”条目，证明文档守卫有效。

- [ ] **Step 3: 追加进度与待办记录**

在 `PROGRESS.md` 顶部、第一条 `---` 之后插入（保持“最新的放最上面”）：

```markdown
## 2026-12-21 · VNDB 账号与个人列表

**做了什么**

新增独立 `:feature:vndb` 工具箱模块：公开搜索与详情、`GET /authinfo` 验证后经独立 AES-256-GCM 存储保存 token、`POST /ulist` 显式 `user` 串行翻页、`GET /ulist_labels` 白名单、详情页唯一写入口经 `PATCH /ulist/{vnId}` 写入并在 `204` 后强制重读。搜索/详情/我的列表/账号/编辑浮层全部走 `Lwq*` 公共组件；敏感封面默认遮罩且不下载字节，剧透标签默认折叠；未登录、无 `listread`、缺 `listwrite` 与基线失败均有独立门控。

**产物**

- `feature/vndb/` 的 api、auth、domain、data、ui 与 `VndbTool.kt`；仅改 `settings.gradle.kts`、`app/build.gradle.kts`、`BaokuApp.kt` 三处装配。
- 本地 `HttpServer` 合约测试、Robolectric 严格 JSON/TokenStore 测试、领域纯函数与仓库读写状态测试；不访问真实 VNDB 写接口。

**怎么验的**

- 实现完成后实际执行 `.\gradlew :feature:vndb:testDebugUnitTest`、`.\gradlew testDebugUnitTest`、`.\gradlew :app:assembleDebug`、`.\gradlew lintDebug`，以退出码与 XML/任务输出为准；未执行或失败的项目在此条中保留未完成状态，不写成通过。
- 自动化只证明本地合约与纯逻辑；三皮肤、深浅色、三档布局、键盘/滚动/返回、44dp 命中区与禁用语义按下方人工矩阵在设备或模拟器验收，并保留截图/界面树/录屏。

**遗留**

- 真实 VNDB token、真实 Android Keystore 重启解密、真实权限门控、真实读取与写回、真实网络失败路径仍待用户在自己的设备与账号上验收；未验收前保持未验收。
- 首版不提供移出列表（DELETE）、笔记/日期编辑、离线队列与自动重试。
```

在 `BACKLOG.md` 末尾追加：

```markdown

## VNDB 真实环境与人工 UI 验收

**为什么**：自动化测试只覆盖 `127.0.0.1` 合约、严格 JSON、AES-GCM 信封、领域规则与仓库状态；真实 VNDB 账号写回、真实 Android Keystore 与三皮肤设备渲染需要人工证据，不能用单测代替。

**怎么算做完**：在用户设备上逐项完成规格第 9 节五项真实验收，并按本计划第 13 节的三皮肤 × 深浅色 × Compact/Medium/Expanded 矩阵记录搜索、详情、账号、我的列表、编辑浮层五处截图、界面树或录屏；未执行项目明确记为未验收。真实写回前确认使用自己的测试账号，清空全部标签与评分后条目仍在列表，全程无 DELETE。

**卡点**：需要用户提供真实 token、设备与账号确认；自动化测试不访问真实写接口。
```

- [ ] **Step 4: 运行模块测试、完整门禁与边界测试**

Run: `.\gradlew :feature:vndb:testDebugUnitTest`
Expected: `BUILD SUCCESSFUL`；报告包含全部 VNDB 单测（JSON、公开/个人 API、TokenStore、领域、搜索、仓库读写、边界守卫），0 失败 0 错误。若出现失败，先修复并重新提交，不以局部通过替代。

Run: `.\gradlew testDebugUnitTest`
Expected: `BUILD SUCCESSFUL`，所有模块 JVM 单测通过。

Run: `.\gradlew :app:assembleDebug`
Expected: `BUILD SUCCESSFUL`，`app/build/outputs/apk/debug/` 生成可安装 APK；记录实际 APK 大小与 SHA-256。

Run: `.\gradlew lintDebug`
Expected: `BUILD SUCCESSFUL`，不新增 VNDB 相关 lint error；记录实际报告路径。

Run: `git diff --check`
Expected: 无输出、退出码 0。

- [ ] **Step 5: 完成三皮肤 × 深浅色 × 三档布局的人工验收矩阵**

以下矩阵全部是**人工设备/模拟器验收**，自动化测试不冒充完成；每行五项（搜索、详情、账号、我的列表、编辑浮层）都检查并记录证据。建议证据目录 `build/vndb-ui-acceptance/<skin>-<theme>-<width>/`，至少包含每页截图或界面树，浮层另存打开与失败态。

| 皮肤 | 主题 | 宽度档 | 搜索 | 详情 | 账号 | 我的列表 | 编辑浮层 |
|---|---|---|---|---|---|---|---|
| Material3 | 浅色 | Compact | [ ] | [ ] | [ ] | [ ] | [ ] |
| Material3 | 浅色 | Medium | [ ] | [ ] | [ ] | [ ] | [ ] |
| Material3 | 浅色 | Expanded | [ ] | [ ] | [ ] | [ ] | [ ] |
| Material3 | 深色 | Compact | [ ] | [ ] | [ ] | [ ] | [ ] |
| Material3 | 深色 | Medium | [ ] | [ ] | [ ] | [ ] | [ ] |
| Material3 | 深色 | Expanded | [ ] | [ ] | [ ] | [ ] | [ ] |
| Miuix | 浅色 | Compact | [ ] | [ ] | [ ] | [ ] | [ ] |
| Miuix | 浅色 | Medium | [ ] | [ ] | [ ] | [ ] | [ ] |
| Miuix | 浅色 | Expanded | [ ] | [ ] | [ ] | [ ] | [ ] |
| Miuix | 深色 | Compact | [ ] | [ ] | [ ] | [ ] | [ ] |
| Miuix | 深色 | Medium | [ ] | [ ] | [ ] | [ ] | [ ] |
| Miuix | 深色 | Expanded | [ ] | [ ] | [ ] | [ ] | [ ] |
| BlueArchive | 浅色 | Compact | [ ] | [ ] | [ ] | [ ] | [ ] |
| BlueArchive | 浅色 | Medium | [ ] | [ ] | [ ] | [ ] | [ ] |
| BlueArchive | 浅色 | Expanded | [ ] | [ ] | [ ] | [ ] | [ ] |
| BlueArchive | 深色 | Compact | [ ] | [ ] | [ ] | [ ] | [ ] |
| BlueArchive | 深色 | Medium | [ ] | [ ] | [ ] | [ ] | [ ] |
| BlueArchive | 深色 | Expanded | [ ] | [ ] | [ ] | [ ] | [ ] |

每格至少核对：加载/内容/空态/错误重试/未登录/缺权限/只读/禁用态；长标题、长标签、长简介、长错误正常换行或两行省略；返回、清除、显示封面、保存、重试、状态行、标签行、清除评分命中区不小于 44dp；键盘弹出时输入与保存可达、浮层可滚到底部；系统返回按“键盘 → 浮层 → 页面”逐级消费，`Saving`/`Rereading` 时返回或点蒙层不关闭；遮罩封面、剧透折叠、错误色、选中态、禁用态在明暗两套 token 下清晰；Compact 底栏隐藏，Medium/Expanded 保留 Rail 且内容不超最大宽度。

真实环境验收按规格第 9 节逐项另记，不在本矩阵勾选中代替：

- [ ] 真实 token 与 Keystore：验证成功、强停重开仍登录、首选项无明文、清除后需重输。
- [ ] 真实权限门控：仅 `listread` 只读；缺 `listread` 不发个人请求；401/403 后 token 仍在。
- [ ] 真实读取：显式 `user` 翻页完整、私有标签可见、敏感封面默认遮罩、剧透默认折叠。
- [ ] 真实写回：状态互斥、标签、评分、Voted 自动变化；清空后条目仍在；全程无 DELETE。
- [ ] 真实失败路径：断网/服务端错误时草稿保留、无自动重试、手动重试符合状态机；204 后重读失败只允许“重新读取”。

- [ ] **Step 6: 提交最终文档与边界守卫**

```powershell
git diff --check
git add feature/vndb/src/test/java/com/lwq/baoku/feature/vndb/VndbBoundaryTest.kt PROGRESS.md BACKLOG.md
git commit -m "文档：记录 VNDB 实现与验收边界"
```

---

## 自审记录

### 规格覆盖映射

| 规格章节 | 覆盖任务 |
|---|---|
| 1 目标与范围、四条产品判定 | Task 3 的评分/标签差分/状态机/内容安全；Task 8 写回；Task 11 编辑入口仅详情 |
| 2.1 模块独立、依赖方向 | Task 1 模块骨架；Task 12 `VndbTool`；Task 13 边界守卫 |
| 2.2 三处装配 | Task 1 `settings.gradle.kts`；Task 12 `app/build.gradle.kts`、`BaokuApp.kt` |
| 2.3 依赖与运行时选型 | Task 1 构建文件；Task 2 `HttpURLConnection`；Task 6 封面；Task 13 禁止依赖扫描 |
| 3 路由与导航、沉浸集合 | Task 3 `VndbRoutes`；Task 12 `VndbTool` 注册五页与参数化详情 |
| 4.1 传输、错误、脱敏、不重试 | Task 2 传输与公开 API 测试；Task 5 个人 API；Task 7/8 仓库不自动重试 |
| 4.2 authinfo、权限推导 | Task 1 模型；Task 3 `access()`；Task 5 authInfo；Task 7 验证保存 |
| 4.3 公开搜索/详情 | Task 1 严格 JSON；Task 2 API；Task 10 搜索；Task 11 详情 |
| 4.4 ulist 分页、基线 | Task 1 模型；Task 5 API；Task 7 显式 user 串行分页与单条基线；Task 8 写后重读 |
| 4.5 标签表、白名单 | Task 1 标签表；Task 3 白名单/状态/其他标签；Task 7 缓存；Task 11 编辑选项 |
| 4.6 PATCH 与 204 后重读 | Task 3 差分/状态机；Task 5 PATCH 合约；Task 8 单一在途与强制重读；Task 11 浮层 |
| 4.7 封面 | Task 6 下载策略/LRU；Task 10 `VndbCover` 默认遮罩；Task 11 详情封面 |
| 5.1 独立 TokenStore | Task 4 信封/存储/别名/清除；Task 7 持久化接口 |
| 5.2 token 生命周期 | Task 7 验证成功才保存、失败不覆盖、显式清除；Task 9 账号页 |
| 5.3 会话代际与旧响应 | Task 7 代际捕获/丢弃/清缓存；Task 8 写回代际检查 |
| 5.4 权限门控 | Task 3 真值表；Task 7 仓库门控；Task 9 入口/账号；Task 10/11 页面门控 |
| 5.5 敏感封面/剧透 | Task 3 fail-closed 与分组；Task 10 遮罩组件；Task 11 剧透折叠 |
| 6.1 页面状态 | Task 9/10/11 的加载/空/错误/门控状态；Task 10 搜索去抖/取消/保留 |
| 6.2 写回状态机 | Task 3 `reduceEdit` 测试；Task 8 仓库写回；Task 11 浮层状态映射 |
| 6.3 跨页一致 | Task 8 `writeVersion`/mine 就地更新/新条目过期；Task 11 `confirmReread` |
| 7 三皮肤 UI 约束 | Task 9/10/11 仅用 `Lwq*` 与 token；Task 13 源码守卫与人工矩阵 |
| 8.1/8.2 测试分层 | Task 1/2/4/5/6/7/8/10/11 的 Robolectric、HttpServer、纯函数测试 |
| 8.3 最终门禁 | Task 13 四条 Gradle 命令与 diff 检查 |
| 8.4 三皮肤矩阵 | Task 13 的 18 行人工矩阵与证据要求 |
| 9 用户真实验收 | Task 13 单独五项清单；计划不声称已完成 |
| 10 交付边界 | 执行前检查、文件清单、Task 13 边界测试与最终提交 |

### 占位符扫描

计划内不保留未实现分支、空泛错误处理或“后续再补”的测试；所有新增文件都有完整测试或明确保留既有实现体的增量修改。执行前用以下命令复核：

```powershell
rg -n "T[B]D|T[O]DO|implement [l]ater|fill in [d]etails|类似前[任]务|同[上]|待[补]" docs/superpowers/plans/2026-12-21-vndb-account.md
```

Expected: 无输出。若实现期间发现规格与代码冲突，先回到对应 Task 补失败测试，再改实现与文档，不把冲突留成未定义行为。

### 类型与签名一致性

- 模型名统一为 `AuthInfo`、`CoverInfo`、`VnSummary`、`VnDetail`、`VnTag`、`ListLabel`、`UlistEntry`、`UlistPage`、`ListBaseline`、`UserLabel`、`LabelTable`、`UlistPatch`；JSON、API、领域、仓库与 UI 均引用这一套。
- 错误统一为 `VndbError` 子类；`HttpFailure(status, detail)`、`NetworkFailure(kind, cause)`、`StorageFailure`、`InvalidInput` 在后续任务中保持同形。
- 远程接口统一为 `VndbRemote` 的七个 suspend 方法；`VndbApiClient` 与测试假实现均实现同一接口。
- 仓库结果统一为 `VndbOutcome<T>`（`Success`/`Stale`/`Failure`）、`MineLoad`（`Complete`/`Partial`）与 `WriteResult`（`Committed`/`NoChange`/`Unconfirmed`/`WrittenUnverified`/`Busy`）；Task 8/11 不引入第二套返回类型。
- 领域入口统一为 `access()`、`parseVoteInput()`、`voteToUi()`、`writableLabelIds()`、`statusOptions()`、`otherOptions()`、`buildPatch()`、`reduceEdit()`、`draftFromBaseline()`、`requiresMask()`、`groupTags()`；Task 9/10/11 只调用这些已定义签名。
- UI 统一经 `VndbRepository` 的 `session`、`labels`、`mine`、`baselines`、`staleVnIds`、`writeVersion` 与挂起方法取数；页面不直接调用 `VndbApiClient` 或拼 HTTP。
