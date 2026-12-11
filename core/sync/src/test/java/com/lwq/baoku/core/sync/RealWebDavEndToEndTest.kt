package com.lwq.baoku.core.sync

import androidx.room.Room
import com.lwq.baoku.core.data.RoomTaskSyncStore
import com.lwq.baoku.core.database.LwqDatabase
import com.lwq.baoku.core.database.TaskEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 真实的 WebDAV 端到端两轮同步：生产 [WebDavConfig.validated]、生产 [HttpWebDavClient]、
 * 生产 [TaskSyncEngine]、真实 [RoomTaskSyncStore] 与 Robolectric 内存 Room 全部是真货，
 * 只有服务器是环境变量指过来的那台。
 *
 * 这是一条 **opt-in** 的测试。只有同时给出
 * `LWQ_WEBDAV_TEST_URL` / `LWQ_WEBDAV_TEST_USERNAME` / `LWQ_WEBDAV_TEST_PASSWORD`
 * 三个环境变量它才会连接服务器；缺任何一个就 [assumeTrue] 在测试方法第一行结束，
 * 也就是任何 socket 建立之前，所以在没有这套变量的机器上
 * `./gradlew :core:sync:testDebugUnitTest` 只有一条 skipped，没有一次网络访问。
 *
 * 全程守三条边界：
 *
 * - 只碰一个**专用的、运行前不存在的**远端文件。第一步 GET 必须是 404；服务器上若已有内容，
 *   测试立刻失败，一个字节都不写回去，绝不覆盖别人的文件。
 * - 不建集合、不发 DELETE、不做任何清理（MKCOL/DELETE 归运行者）。测试结束后文件留在远端。
 * - 不打印 URL、账号、密码或 Authorization。报告行只有 ETag、字节数、条数和次数。
 *
 * 服务器侧前置条件：URL 是**完整的文件 URL**（[WebDavConfig.validated] 要求 https、非空路径、
 * 不以 `/` 结尾、不带查询参数），父集合已存在且该账号可读可写。父集合缺失时服务器回 409，
 * [HttpWebDavClient] 会把它报成 [WebDavConflictException]。
 *
 * 不要求也不假设服务器返回 ETag。[HttpWebDavClient] 的条件写规则按 validator 分岔：
 * `previous == null` 发 `If-None-Match: *`（创建保护），`previous.etag != null` 发
 * `If-Match`（并发保护），既有文件但服务器没给 validator 时**不带任何校验头**、只能
 * 无条件写。第 4 步按本次运行**实际观测到的** validator 走对应断言：服务器给了 ETag
 * 就要求第二次写带上它；没给就要求那是一次无条件写。三个校验头本身的
 * 行为由 `HttpWebDavClientTest` 在本地服务器上逐个断言。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RealWebDavEndToEndTest {

    @Test
    fun aNewRemoteFileIsCreatedThenReplacedAndASecondRoomInstanceDownloadsIt() =
        runBlocking {
            // 这一步在环境变量缺失时直接抛出 assumption 失败：没有任何请求被发出。
            val config = optInConfig()
            val client = RecordingWebDavClient(delegate = HttpWebDavClient())

            val deviceA = openDatabase()
            val deviceB = openDatabase()
            try {
                // ---- 0. 专用新文件：初始 GET 必须 404 -----------------------------
                // 非 404 就停下、一个字节都不写：覆盖既有远端文件是最不能"顺手"做的一件事。
                val existing = client.get(config)
                assertNull(
                    "该 URL 上已存在远端文件：本测试只创建专用的新文件，不会覆盖既有内容；" +
                        "请改用一个新的、当前不存在的测试文件 URL",
                    existing,
                )
                assertEquals(1, client.gets.size)
                assertTrue("初始 GET 必须是 404（远端还没有文件）", !client.gets.single().found)
                report("0 初始 GET", "404，远端文件不存在：${client.gets.single()}")

                // ---- 1. 首轮：本地一条任务，真实 PUT 创建文件 ----------------------
                val roundsAt = 1_760_000_000_000L
                seedTask(
                    db = deviceA,
                    title = TITLE_1,
                    notes = NOTES_1,
                    dueAt = DUE_1,
                    importance = 2,
                    sortOrder = 1024L,
                )

                // 两个 id 按顺序发放：只有从未同步过的行才该消耗一个。
                val pendingIds = ArrayDeque(listOf(SYNC_ID_1, SYNC_ID_2))
                val storeA = RoomTaskSyncStore(deviceA, newSyncId = { pendingIds.removeFirst() })
                val engineA = TaskSyncEngine(
                    store = storeA,
                    client = client,
                    deviceId = "device-a",
                    now = { roundsAt },
                )

                val first = engineA.sync(config)

                assertEquals("一条从未同步过的本地任务，首轮应当被上传", 1, first.uploaded)
                assertEquals(0, first.downloaded)
                assertEquals(0, first.conflicts)
                assertEquals(1, first.total)
                assertEquals("只该为一条行生成一个 syncId", listOf(SYNC_ID_2), pendingIds.toList())
                assertEquals("首轮必须且只能发一次 PUT", 1, client.puts.size)

                val created = client.puts.single()
                assertNull(
                    "远端不存在文件时必须以 If-None-Match: * 创建，因此 previous 为 null",
                    created.previous,
                )
                assertEquals(1, created.taskCount)

                val uploadedRoot = JSONObject(created.body)
                assertEquals("lwq-vault.sync.tasks", uploadedRoot.getString("format"))
                assertEquals(1, uploadedRoot.getInt("version"))
                assertEquals("device-a", uploadedRoot.getString("deviceId"))
                assertEquals(roundsAt, uploadedRoot.getLong("generatedAt"))

                val uploadedTasks = TaskSnapshot.decode(created.body)
                assertEquals(1, uploadedTasks.size)
                assertEquals(SYNC_ID_1, uploadedTasks.single().syncId)
                assertEquals(TITLE_1, uploadedTasks.single().title)
                report(
                    "1 首轮上传",
                    "uploaded=${first.uploaded} downloaded=${first.downloaded} " +
                        "conflicts=${first.conflicts} total=${first.total} " +
                        "PUT 字节=${created.byteCount} 任务数=${created.taskCount} " +
                        "PUT 返回 ETag=${etagOrNone(created.etag)}",
                )

                // ---- 2. 真实 GET 回读：远端存着同一份任务 --------------------------
                val firstRead = checkNotNull(client.get(config)) {
                    "PUT 成功后同一 URL 必须能读回文件"
                }
                val remoteTasks = TaskSnapshot.decode(firstRead.body)
                assertEquals("回读到的行必须与上传的行逐字段一致", uploadedTasks, remoteTasks)
                report(
                    "2 GET 回读",
                    "任务数=${remoteTasks.size} 响应字节=${firstRead.body.byteCount()} " +
                        "GET ETag=${etagOrNone(firstRead.etag)}",
                )

                // ---- 3. 第二轮没有变化：不得重复 PUT -------------------------------
                val second = engineA.sync(config)

                assertEquals(0, second.uploaded)
                assertEquals(0, second.downloaded)
                assertEquals(0, second.conflicts)
                assertEquals(1, second.total)
                assertEquals("第二轮内容无变化，不能重复 PUT", 1, client.puts.size)

                val secondRead = checkNotNull(client.get(config)) {
                    "第二轮之后远端文件仍然必须可读"
                }
                assertEquals(
                    "两轮之间没有内容变化，远端字节必须逐字节相同",
                    firstRead.body,
                    secondRead.body,
                )
                report(
                    "3 第二轮",
                    "uploaded=0，PUT 次数仍为 ${client.puts.size}；" +
                        "GET ETag=${etagOrNone(secondRead.etag)}",
                )

                // ---- 4. 既有文件：本地新增一条 → 一次写入，校验头按实际 validator 走 ----
                seedTask(
                    db = deviceA,
                    title = TITLE_2,
                    notes = NOTES_2,
                    dueAt = null,
                    importance = 0,
                    sortOrder = 2048L,
                )

                val third = engineA.sync(config)

                assertEquals("新增的那一条是本轮唯一要上传的行", 1, third.uploaded)
                assertEquals(0, third.downloaded)
                assertEquals(0, third.conflicts)
                assertEquals(2, third.total)
                assertEquals("既有文件需要写，第二次同步必须再发一次 PUT", 2, client.puts.size)
                assertTrue("两条行各自消耗一个 syncId", pendingIds.isEmpty())

                val replaced = client.puts.last()
                assertTrue("远端文件已存在，previous 不能再是 null", replaced.previous != null)
                // 按本次运行实际有过的 validator 分岔，两种服务器都能跑通：
                // 给了 ETag 就必须条件写（If-Match），没给就只能无条件写。
                val validatorSeen = firstRead.etag
                if (validatorSeen == null) {
                    assertNull(
                        "本次运行里服务器没给过 ETag，既有文件的写入只能是无条件写；" +
                            "此时带 If-Match 会让每次同步都变成 412",
                        replaced.previous?.etag,
                    )
                } else {
                    assertTrue(
                        "本次运行里服务器给过 ETag，既有文件的写入必须带上它做 If-Match 保护",
                        replaced.previous?.etag != null,
                    )
                }
                assertEquals(2, replaced.taskCount)
                assertEquals(
                    "既有行不能被这次写丢掉",
                    listOf(SYNC_ID_1, SYNC_ID_2),
                    TaskSnapshot.decode(replaced.body).map { it.syncId }.sorted(),
                )
                report(
                    "4 既有文件写入",
                    "uploaded=${third.uploaded} total=${third.total} " +
                        "PUT 次数=${client.puts.size}；previous.etag=" +
                        "${etagOrNone(replaced.previous?.etag)}（" +
                        (if (validatorSeen == null) "无条件覆盖写" else "按 If-Match 条件写") +
                        "），本次 PUT ETag=${etagOrNone(replaced.etag)}",
                )

                val readAfterReplace = checkNotNull(client.get(config)) {
                    "覆盖写之后远端文件仍然必须可读"
                }
                assertEquals(2, TaskSnapshot.decode(readAfterReplace.body).size)
                report(
                    "4 GET 回读",
                    "任务数=2 响应字节=${readAfterReplace.body.byteCount()} " +
                        "GET ETag=${etagOrNone(readAfterReplace.etag)}",
                )

                // ---- 5. 第二个 Room 实例：真实下载并合并 ---------------------------
                val engineB = TaskSyncEngine(
                    store = RoomTaskSyncStore(deviceB),
                    client = client,
                    deviceId = "device-b",
                    now = { roundsAt + 1_000L },
                )

                val fourth = engineB.sync(config)

                assertEquals("远端已持有全部任务，第二台设备不需要上传", 0, fourth.uploaded)
                assertEquals("第二台设备的空表应当收下两条任务", 2, fourth.downloaded)
                assertEquals(0, fourth.conflicts)
                assertEquals(2, fourth.total)
                assertEquals("第二台设备不得产生新的 PUT", 2, client.puts.size)

                val rowsB = deviceB.taskDao().allForSync()
                assertEquals(2, rowsB.size)
                val byId = rowsB.associateBy { it.syncId }

                val rowOne = checkNotNull(byId[SYNC_ID_1]) { "第二台设备缺少第一条任务" }
                assertTrue("远端行必须拿到本地自增主键，而不是沿用 syncId", rowOne.id > 0L)
                assertEquals(TITLE_1, rowOne.title)
                assertEquals(NOTES_1, rowOne.notes)
                assertEquals(DUE_1, rowOne.dueAt)
                assertEquals(2, rowOne.importance)
                assertEquals(1024L, rowOne.sortOrder)
                assertEquals(CREATED_AT, rowOne.createdAt)
                assertEquals(UPDATED_AT, rowOne.updatedAt)
                // 上传的是本机记录，作者字段原样随行；远端赢了不等于字段被重写。
                assertEquals("local", rowOne.updatedBy)
                assertNull(rowOne.deletedAt)

                val rowTwo = checkNotNull(byId[SYNC_ID_2]) { "第二台设备缺少第二条任务" }
                assertTrue(rowTwo.id > 0L)
                assertEquals(TITLE_2, rowTwo.title)
                assertEquals(NOTES_2, rowTwo.notes)
                assertNull(rowTwo.dueAt)
                assertEquals(0, rowTwo.importance)
                assertEquals(2048L, rowTwo.sortOrder)

                // 模板里先取成局部值：带 lambda 的表达式直接插进字符串模板容易读错。
                val idsB = rowsB.map { it.id }
                val syncIdsB = rowsB.map { it.syncId }
                report(
                    "5 第二台设备",
                    "downloaded=${fourth.downloaded} total=${fourth.total} " +
                        "本地行 id=$idsB syncId=$syncIdsB",
                )

                report(
                    "汇总",
                    "GET 次数=${client.gets.size}，PUT 次数=${client.puts.size}；" +
                        "首轮 PUT ETag=${etagOrNone(created.etag)}，" +
                        "回读 GET ETag=${etagOrNone(firstRead.etag)}，" +
                        "第二轮后 GET ETag=${etagOrNone(secondRead.etag)}，" +
                        "覆盖写 PUT ETag=${etagOrNone(replaced.etag)}，" +
                        "覆盖写后 GET ETag=${etagOrNone(readAfterReplace.etag)}。" +
                        "远端文件未删除：清理由运行者事后处理。",
                )
            } finally {
                deviceA.close()
                deviceB.close()
            }
        }

    // ---- 环境变量：唯一决定这条测试跑不跑的地方 --------------------------------

    /**
     * 读出三个环境变量并交给生产校验。
     *
     * [assumeTrue] 在任何客户端、数据库或 socket 之前执行：变量不齐时这条测试显示为 skipped，
     * 而不是失败，也不会留下任何请求痕迹。
     */
    private fun optInConfig(): WebDavConfig {
        val url = System.getenv("LWQ_WEBDAV_TEST_URL")?.trim().orEmpty()
        val username = System.getenv("LWQ_WEBDAV_TEST_USERNAME")?.trim().orEmpty()
        val password = System.getenv("LWQ_WEBDAV_TEST_PASSWORD").orEmpty()

        assumeTrue(
            "未同时提供 LWQ_WEBDAV_TEST_URL / LWQ_WEBDAV_TEST_USERNAME / " +
                "LWQ_WEBDAV_TEST_PASSWORD，跳过真实 WebDAV 端到端测试（未发出任何请求）",
            url.isNotEmpty() && username.isNotEmpty() && password.isNotEmpty(),
        )

        // 生产校验：https、完整文件路径、不带 userInfo/查询参数，账号密码非空。
        return WebDavConfig(url = url, username = username, password = password).validated()
    }

    // ---- 依赖装配 -------------------------------------------------------------

    /** Robolectric 的应用 Context 上开一个进程内的空 Room 库，与 App 的磁盘库互不相干。 */
    private fun openDatabase(): LwqDatabase = Room.inMemoryDatabaseBuilder(
        RuntimeEnvironment.getApplication(),
        LwqDatabase::class.java,
    ).allowMainThreadQueries().build()

    /** 用户在 UI 里写下的一条待办：没有 syncId，等第一次同步时盖章。 */
    private suspend fun seedTask(
        db: LwqDatabase,
        title: String,
        notes: String,
        dueAt: Long?,
        importance: Int,
        sortOrder: Long,
    ) {
        db.taskDao().insert(
            TaskEntity(
                title = title,
                notes = notes,
                dueAt = dueAt,
                allDay = false,
                importance = importance,
                sortOrder = sortOrder,
                createdAt = CREATED_AT,
                updatedAt = UPDATED_AT,
            ),
        )
    }

    /** 一条报告行。只写 ETag、字节数、条数、次数：URL、账号、密码一律不出现。 */
    private fun report(step: String, detail: String) {
        println("[真实 WebDAV] $step：$detail")
    }

    private fun etagOrNone(etag: String?): String = etag ?: "（服务器未返回）"

    /** 快照按 UTF-8 计字节：上传与回读的大小都用这一把尺子。 */
    private fun String.byteCount(): Int = toByteArray(Charsets.UTF_8).size

    private companion object {
        const val SYNC_ID_1 = "e2e-sync-id-1"
        const val SYNC_ID_2 = "e2e-sync-id-2"

        const val TITLE_1 = "端到端冒烟任务：买牛奶"
        const val NOTES_1 = "由真实 WebDAV 测试上传"
        const val TITLE_2 = "端到端冒烟任务：第二条"
        const val NOTES_2 = "既有远端文件上的第二条：走一次覆盖写"

        const val CREATED_AT = 1_759_999_940_000L
        const val UPDATED_AT = 1_759_999_940_000L
        const val DUE_1 = 1_760_003_600_000L
    }
}

/** 一次 GET 的结果，足够证明"初始 404"和"回读有内容"。 */
private data class GetCall(
    val found: Boolean,
    val etag: String?,
    val bytes: Int,
)

/** 一次 PUT 的请求体与响应，用来断言字段、条数、previous 有没有 validator、远端 ETag。 */
private data class PutCall(
    val body: String,
    val previous: RemoteFile?,
    val etag: String?,
) {
    val byteCount: Int get() = body.toByteArray(Charsets.UTF_8).size

    val taskCount: Int get() = JSONObject(body).getJSONArray("tasks").length()
}

/**
 * 包住生产 [HttpWebDavClient] 的旁路记录器：请求全由真客户端发出，这里只抄下结果。
 *
 * 引擎的 [SyncResult] 只说"上传了几条"，而这里能回答"到底发了几次请求、新文件是用
 * `If-None-Match: *` 建的吗、既有文件的 previous 带不带 ETag、服务器回的 ETag 是什么"，
 * 都是 [SyncResult] 看不见的。
 */
private class RecordingWebDavClient(private val delegate: WebDavClient) : WebDavClient {

    val gets = mutableListOf<GetCall>()
    val puts = mutableListOf<PutCall>()

    override suspend fun get(config: WebDavConfig): RemoteFile? {
        val file = delegate.get(config)
        gets += GetCall(
            found = file != null,
            etag = file?.etag,
            bytes = file?.body?.toByteArray(Charsets.UTF_8)?.size ?: 0,
        )
        return file
    }

    override suspend fun put(config: WebDavConfig, body: String, previous: RemoteFile?): String? {
        // 先发请求再记账：失败的一轮不留一条"成功"的记录。
        val etag = delegate.put(config, body, previous)
        puts += PutCall(body = body, previous = previous, etag = etag)
        return etag
    }
}
