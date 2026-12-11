package com.lwq.baoku.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.data.taskSyncStore
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqRadioRow
import com.lwq.baoku.core.designsystem.components.LwqSettingsGroup
import com.lwq.baoku.core.designsystem.components.LwqSettingsRow
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.components.LwqTextField
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.sync.HttpWebDavClient
import com.lwq.baoku.core.sync.SyncConflictStrategy
import com.lwq.baoku.core.sync.SyncResult
import com.lwq.baoku.core.sync.TaskSyncEngine
import com.lwq.baoku.core.sync.WebDavConfig
import com.lwq.baoku.core.sync.WebDavSettingsStore
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen WebDAV page, pushed from the settings hub's "WebDAV 云同步" row.
 *
 * The page is a form plus three one-shot actions, and it says out loud what the feature is not:
 * tasks only (corpus and the system calendar stay local), manual only (no scheduler, no
 * background worker), and one file (no collection management). The copy is part of the
 * contract here - "云同步" on its own reads like an always-on service, which this is not.
 *
 * State handling is deliberately small and boring:
 * - Everything that starts a request is a button tap. Nothing is launched from a
 *   `LaunchedEffect`, so a recomposition cannot fire a second run.
 * - A single `busy` flag gates the tap and disables the inputs, so a double tap is a no-op.
 * - The coroutines live in `rememberCoroutineScope`; leaving the page cancels them, and
 *   [runWebDav] re-throws cancellation instead of turning it into a failed result, so a
 *   finished-but-cancelled request can never write into a composition that is gone.
 */
@Composable
internal fun WebDavSettingsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val tokens = LocalLwqTokens.current

    val store = remember(appContext) { WebDavSettingsStore(appContext) }
    // One engine for the page: the client holds no per-run state, and re-creating it per
    // request would only rebuild the same object.
    val engine = remember(appContext) {
        TaskSyncEngine(
            store = taskSyncStore(appContext),
            client = HttpWebDavClient(),
            deviceId = store.deviceId,
        )
    }

    // Whether this launch's installation id really reached the disk, which decides the one hint
    // at the top of the server group.
    //
    // This is the page's only read-only bridge, and it exists because the store's facts are not
    // observable to Compose: `deviceId` is a plain getter and `deviceIdPersisted` a plain `var`,
    // so a `remember` snapshot taken here is the whole of the wiring. The order - read the id,
    // then the flag - lives in [installationIdPersisted] below, which is where it can be asserted:
    // the flag starts as `false` before anything was resolved, so a bare flag read would report a
    // perfectly durable device as temporary. The id itself never reaches the screen: a temporary
    // uuid shown next to durable things would read as a stable identifier, and that is the one
    // claim this hint must not make.
    fun readDeviceIdPersisted(): Boolean =
        installationIdPersisted(
            readDeviceId = { store.deviceId },
            readFlag = { store.deviceIdPersisted },
        )

    // Re-read after every action below: a save that committed proves storage is writable again,
    // and the store retries the id write on each read, so the hint can go away in place instead
    // of waiting for the next visit.
    var deviceIdPersisted by remember { mutableStateOf(readDeviceIdPersisted()) }

    // Read once per entry. The read is guarded: a damaged Keystore entry must leave the form
    // usable - empty fields plus one line saying why - instead of taking the page down on open,
    // which would leave no way to repair the stored config from here.
    val loaded = remember(appContext) { runCatching { store.load() } }
    val saved = loaded.getOrNull() ?: WebDavConfig()

    var url by rememberSaveable { mutableStateOf(saved.url) }
    var username by rememberSaveable { mutableStateOf(saved.username) }
    // Deliberately NOT saveable: rememberSaveable hands its values to the activity's saved
    // state, which the system writes to disk when it needs the memory back - the one place this
    // feature promises never to leave a plaintext password. A rotation re-reads the password from
    // the Keystore-backed store below, so only edits that were never saved are lost.
    var password by remember { mutableStateOf(saved.password) }
    var strategy by rememberSaveable { mutableStateOf(saved.conflictStrategy) }

    // Shown above the fields so a long URL is readable in full instead of scrolled inside a
    // one-line box. Empty until something is saved.
    var savedUrl by remember(appContext) { mutableStateOf(saved.url) }

    // Both hints describe the state the store was in when the page opened, so both have to be
    // clearable: a save writes a config this page just validated, and the user has by then
    // re-entered the password. A banner that cannot be dismissed would keep asking them to fix
    // something they already fixed, until they leave the page and come back.
    //
    // A stored URL and account with no password means the Keystore entry would not decrypt (a
    // restored backup, a cleared keystore). Without the hint the password box simply looks empty
    // and the user only learns why when 保存配置 answers "请填写 WebDAV 密码或应用密码".
    var passwordReentryNeeded by remember {
        mutableStateOf(
            saved.url.isNotBlank() && saved.username.isNotBlank() && saved.password.isEmpty(),
        )
    }
    var configLoadError by remember { mutableStateOf(loaded.exceptionOrNull()?.message) }

    // Not saveable on purpose: a restored `busy = true` would come back with no request
    // behind it and leave every control disabled for good.
    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeIsError by remember { mutableStateOf(false) }
    var lastResult by remember { mutableStateOf<SyncResult?>(null) }

    fun draftConfig(): WebDavConfig = WebDavConfig(
        url = url,
        username = username,
        password = password,
        conflictStrategy = strategy,
    )

    // The single gate every action goes through. `block` receives `markSaved`, called as soon as
    // the run has persisted the config: a 立即同步 saves before it talks to the server, so even a
    // failed request afterwards leaves "已保存的地址" telling the truth about which file was
    // targeted. Reporting that only on success would keep showing the previous URL.
    fun launchAction(
        progress: String,
        block: suspend (markSaved: (String) -> Unit) -> WebDavReport,
    ) {
        if (busy) return
        busy = true
        busyLabel = progress
        notice = null
        noticeIsError = false
        // A stale summary next to a fresh error reads as "it worked": clear the previous run's
        // counts before this one starts rather than only when it succeeds.
        lastResult = null
        var persistedUrl: String? = null
        scope.launch {
            val outcome = runWebDav { block { persistedUrl = it } }
            busy = false
            // The hint describes the last thing we knew about storage; a finished run is new
            // evidence, so re-read the fact instead of leaving a stale warning on screen.
            deviceIdPersisted = readDeviceIdPersisted()
            persistedUrl?.let { persisted ->
                savedUrl = persisted
                // The store now holds a config this run wrote, so both hints are answered. Runs
                // on the failure path too: 立即同步 saves before it talks to the server, so a
                // network error afterwards still means the config was persisted.
                passwordReentryNeeded = false
                configLoadError = null
            }
            outcome.fold(
                onSuccess = { report ->
                    notice = report.message
                    report.result?.let { lastResult = it }
                },
                onFailure = { error ->
                    // The core throws IllegalArgumentException with a Chinese message for every
                    // rejected input, and IO failures carry the server's own text. Show it
                    // verbatim: a generic "失败" would hide the one detail worth acting on.
                    notice = error.message ?: "请求失败，没有可显示的详细信息"
                    noticeIsError = true
                },
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        SettingsPageHeader(title = "WebDAV 云同步", onBack = onBack)

        Spacer(Modifier.height(14.dp))
        LwqSettingsGroup(title = "怎么同步") {
            LwqSettingsRow(
                title = "只同步待办",
                subtitle = "待办的标题、备注、时间、重复规则和完成状态会同步；删除也会同步，以墓碑形式保留，所以别的设备能删掉同一条。语料和系统日历不参与。",
            )
            LwqSettingsRow(
                title = "手动触发",
                subtitle = "只有点「立即同步」才会跑一次。没有后台、定时或打开即同步，关掉页面就什么都不做。",
            )
            LwqSettingsRow(
                title = "一个文件",
                subtitle = "地址要填服务器上允许 GET 与 PUT 的某个文件的完整 HTTPS 地址，不是目录；例如 https://dav.example.com/lwq/tasks.json 。",
            )
        }

        Spacer(Modifier.height(10.dp))
        LwqSettingsGroup(title = "服务器") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                if (configLoadError != null) {
                    // Last-resort branch: the store could not even be read. The form still
                    // works as a blank one, so the user can overwrite the broken record here.
                    // Cleared by the same save that makes the store readable again.
                    LwqText(
                        "读取本机已保存的配置失败：$configLoadError 下面按空配置显示，重新填写并保存即可覆盖。",
                        fontSize = 12.sp,
                        color = tokens.colors.danger,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                // Named `hint` rather than `notice`: this page already has a `notice` state for
                // the result line under the buttons, and shadowing it here would read like the
                // same thing when it is the opposite end of the page.
                temporaryDeviceIdNotice(deviceIdPersisted)?.let { hint ->
                    // Same slot and colour as the two other "this is about your machine, not
                    // your typing" hints: above the fields, because nothing the user types here
                    // fixes it, and reading nothing about the temporary id is deliberate - see
                    // readDeviceIdPersisted above.
                    LwqText(hint.headline, fontSize = 12.sp, color = tokens.colors.danger)
                    Spacer(Modifier.height(6.dp))
                    LwqText(hint.detail, fontSize = 12.sp, color = tokens.colors.textSecondary)
                    Spacer(Modifier.height(12.dp))
                }
                if (savedUrl.isNotBlank()) {
                    LwqText("已保存的地址", fontSize = 12.sp, color = tokens.colors.textSecondary)
                    Spacer(Modifier.height(3.dp))
                    LwqText(savedUrl, fontSize = 12.sp, color = tokens.colors.primary)
                    Spacer(Modifier.height(12.dp))
                }
                LwqTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = "同步文件 URL",
                    placeholder = "https://…/tasks.json",
                    singleLine = true,
                    enabled = !busy,
                    keyboardType = KeyboardType.Uri,
                )
                Spacer(Modifier.height(12.dp))
                LwqTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = "账号",
                    placeholder = "WebDAV 用户名",
                    singleLine = true,
                    enabled = !busy,
                )
                Spacer(Modifier.height(12.dp))
                if (passwordReentryNeeded) {
                    // The stored password did not decrypt. Say it here rather than letting the
                    // empty box look like a field the user already filled; the save that stores
                    // the new password clears it.
                    LwqText(
                        "已保存的密码在本机解不开（换过设备或系统密钥被清除），请重新输入密码。",
                        fontSize = 12.sp,
                        color = tokens.colors.danger,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                LwqTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = "密码",
                    placeholder = if (passwordReentryNeeded) "请重新输入密码" else "密码或应用密码",
                    singleLine = true,
                    enabled = !busy,
                    keyboardType = KeyboardType.Password,
                    visualTransformation = PasswordVisualTransformation(),
                )
                Spacer(Modifier.height(10.dp))
                LwqText(
                    "密码用 Android Keystore 加密后保存在本机，只用于访问这个同步文件。",
                    fontSize = 12.sp,
                    color = tokens.colors.textSecondary,
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        LwqSettingsGroup(title = "冲突策略") {
            // Three rows rather than a popup: each choice needs its one-line consequence read
            // next to it, and there is no default that is obviously right for everyone.
            SyncConflictStrategy.entries.forEach { option ->
                LwqRadioRow(
                    title = option.title(),
                    subtitle = option.hint(),
                    selected = strategy == option,
                    // No enabled parameter on this row; the guard is what keeps a request in
                    // flight from changing the strategy it would apply on the way back.
                    onClick = { if (!busy) strategy = option },
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LwqButton(
                onClick = {
                    launchAction("正在保存配置…") { markSaved ->
                        val config = draftConfig().validated()
                        store.save(config)
                        markSaved(config.url)
                        WebDavReport(message = "已保存配置。")
                    }
                },
                label = "保存配置",
                modifier = Modifier.weight(1f),
                enabled = !busy,
            )
            LwqButton(
                onClick = {
                    launchAction("正在测试连接…") {
                        // Check only: it reads the remote file to prove the URL and the
                        // credentials work. No task row is read, written or reconciled, and
                        // nothing is persisted either - a typo you only tested should not become
                        // the saved config behind your back.
                        engine.check(draftConfig().validated())
                        WebDavReport(message = "测试连接通过：这个地址和这组账号可用。")
                    }
                },
                label = "测试连接",
                modifier = Modifier.weight(1f),
                enabled = !busy,
            )
            LwqButton(
                onClick = {
                    launchAction("正在与服务器同步…") { markSaved ->
                        val config = draftConfig().validated()
                        // Saved before the run, not after: a sync that succeeds against a
                        // config the page then forgets would make the next visit lie about
                        // which file was synced.
                        store.save(config)
                        markSaved(config.url)
                        val result = engine.sync(config)
                        WebDavReport(
                            message = "同步完成。",
                            result = result,
                        )
                    }
                },
                label = "立即同步",
                modifier = Modifier.weight(1f),
                enabled = !busy,
            )
        }

        if (busy || notice != null || lastResult != null) {
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth()) {
                if (busy) {
                    LwqText(busyLabel, fontSize = 12.sp, color = tokens.colors.textSecondary)
                }
                if (notice != null) {
                    LwqText(
                        notice.orEmpty(),
                        fontSize = 12.sp,
                        color = if (noticeIsError) tokens.colors.danger else tokens.colors.textSecondary,
                    )
                }
                lastResult?.let { result ->
                    Spacer(Modifier.height(6.dp))
                    LwqText(
                        "上传 ${result.uploaded} 条 · 下载 ${result.downloaded} 条 · " +
                            "冲突 ${result.conflicts} 条 · 共 ${result.total} 条",
                        fontSize = 12.sp,
                        color = tokens.colors.textPrimary,
                    )
                    Spacer(Modifier.height(3.dp))
                    LwqText(
                        "完成于 ${formatFinishedAt(result.finishedAt)}",
                        fontSize = 12.sp,
                        color = tokens.colors.textSecondary,
                    )
                }
            }
        }

        Spacer(Modifier.height(LocalBottomBarInset.current + 16.dp))
    }
}

/** What one action reports back to the page. */
private data class WebDavReport(
    val message: String,
    val result: SyncResult? = null,
)

/** The two lines [temporaryDeviceIdNotice] hands the page. */
internal data class TemporaryDeviceIdNotice(val headline: String, val detail: String)

/**
 * The installation id is read before its flag is, and the pair is reported as one answer.
 *
 * The store hands out two separate facts - a `deviceId` getter that mints or loads the id and
 * retries the write, and a `deviceIdPersisted` flag that starts at `false` until something has
 * been resolved. Reading only the flag is the tempting version (one line, no getter) and it is
 * wrong: before the first `deviceId` read the flag means "nothing resolved yet", not "not on
 * disk", so the page would warn about a temporary id on every launch, including on devices where
 * the id has been on disk all along.
 *
 * Both facts are passed in as lambdas because this module's unit tests have no Android runtime to
 * build a real store from: the ordering is the part that regresses silently, so it is what the
 * test can watch.
 *
 * @param readDeviceId the store's `deviceId` getter - the read that settles which id this launch
 *   uses, and the only read that can turn the flag true.
 * @param readFlag the store's `deviceIdPersisted`, read second and reported as-is.
 */
internal fun installationIdPersisted(
    readDeviceId: () -> String,
    readFlag: () -> Boolean,
): Boolean {
    readDeviceId()
    return readFlag()
}

/**
 * What the page says about an installation id that never reached the disk, or null when the id
 * on disk is the one this launch syncs with.
 *
 * Pulled out of the composable because this module has no Compose test runtime: the page itself
 * cannot be rendered by a unit test, and "when do we warn" plus "what exactly do we claim" is the
 * part that can go quietly wrong. The claim a wrong version would make - that a per-process uuid
 * is the saved device identity - is invisible afterwards: the sync keeps working, the file just
 * starts attributing writes to a new device.
 *
 * Two sentences, because they answer two different questions: [TemporaryDeviceIdNotice.headline]
 * says the id is temporary and what that costs across a restart, [TemporaryDeviceIdNotice.detail]
 * says the sync still runs and how the state ends. Neither line quotes the uuid.
 */
internal fun temporaryDeviceIdNotice(deviceIdPersisted: Boolean): TemporaryDeviceIdNotice? =
    if (deviceIdPersisted) {
        null
    } else {
        TemporaryDeviceIdNotice(
            headline = "本机的同步标识没能存进本机存储（它是同步文件里区分哪台设备写的编号），这次运行用的是临时标识：重启应用后会换一个新的，云端会把同一个文件当成另一台设备写的。",
            detail = "同步照常能完成。腾出存储空间后重新进入这一页会再试一次保存，保存成功后这条提示就不再出现。",
        )
    }

/**
 * Runs one request off the main thread.
 *
 * [CancellationException] is re-thrown rather than folded into a failure: the scope dies with
 * the composition, and a swallowed cancellation would let the request finish and then write a
 * result into state nobody owns any more.
 */
private suspend fun runWebDav(block: suspend () -> WebDavReport): Result<WebDavReport> =
    withContext(Dispatchers.IO) {
        try {
            Result.success(block())
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

private val finishedAtFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

private fun formatFinishedAt(at: Long): String =
    Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(finishedAtFormat)

private fun SyncConflictStrategy.title(): String = when (this) {
    SyncConflictStrategy.LastWriteWins -> "按更新时间"
    SyncConflictStrategy.PreferLocal -> "本地优先"
    SyncConflictStrategy.PreferRemote -> "云端优先"
}

private fun SyncConflictStrategy.hint(): String = when (this) {
    SyncConflictStrategy.LastWriteWins -> "两侧都改过同一条时，留下更新时间更晚的那份"
    SyncConflictStrategy.PreferLocal -> "冲突时保留本机版本，用它覆盖云端"
    SyncConflictStrategy.PreferRemote -> "冲突时采用云端版本，用它覆盖本机"
}
