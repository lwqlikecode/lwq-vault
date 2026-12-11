package com.lwq.baoku.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.data.corpusRepository
import com.lwq.baoku.core.data.taskRepository
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqDialogSheet
import com.lwq.baoku.core.designsystem.components.LwqSettingsGroup
import com.lwq.baoku.core.designsystem.components.LwqSettingsRow
import com.lwq.baoku.core.designsystem.components.LwqSheetPosition
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.UploadCloud

/**
 * Import / export of tasks and corpus entries.
 *
 * Lives in settings rather than on an individual list screen: it acts on *all* data, not
 * on whatever a current filter happens to show.
 *
 * Files are read and written through the Storage Access Framework, so the app needs no
 * storage permission and the user picks the destination themselves.
 */
@Composable
internal fun DataTransferSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { taskRepository(context.applicationContext) }
    val corpusRepo = remember { corpusRepository(context.applicationContext) }
    var busy by remember { mutableStateOf(false) }
    // Two states, not one: `message` is the content the sheet reads while it fades out, and
    // `messageOpen` is what drives the lifetime. Collapsing them back into `message != null`
    // would unmount the sheet the instant it closes, taking the text with it.
    var message by remember { mutableStateOf<String?>(null) }
    var messageOpen by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                val result = runTransfer {
                    val json = repo.exportJson()
                    // No available stream means the picker handed back a uri we cannot
                    // write to; surfacing that is better than silently doing nothing.
                    val stream = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error("无法写入所选文件")
                    stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
                busy = false
                message = result.fold(
                    onSuccess = { "已导出全部待办" },
                    onFailure = { "导出失败：${it.message ?: "未知错误"}" },
                )
                messageOpen = true
            }
        }
    }

    val corpusExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                val result = runTransfer {
                    val json = corpusRepo.exportJson()
                    val stream = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error("无法写入所选文件")
                    stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
                busy = false
                message = result.fold(
                    onSuccess = { "已导出全部语料" },
                    onFailure = { "导出失败：${it.message ?: "未知错误"}" },
                )
                messageOpen = true
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                val result = runTransfer {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: error("无法读取所选文件")
                    val text = stream.use { it.readBytes().toString(Charsets.UTF_8) }
                    repo.importJson(text)
                }
                busy = false
                message = result.fold(
                    onSuccess = { outcome ->
                        if (outcome.imported == 0 && outcome.skipped == 0) {
                            "文件里没有可导入的待办"
                        } else {
                            "导入 ${outcome.imported} 条，跳过 ${outcome.skipped} 条已存在的"
                        }
                    },
                    onFailure = { "导入失败：${it.message ?: "未知错误"}" },
                )
                messageOpen = true
            }
        }
    }

    val corpusImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                val result = runTransfer {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: error("无法读取所选文件")
                    val text = stream.use { it.readBytes().toString(Charsets.UTF_8) }
                    corpusRepo.importJson(text)
                }
                busy = false
                message = result.fold(
                    onSuccess = { outcome ->
                        if (outcome.imported == 0 && outcome.skipped == 0) {
                            "文件里没有可导入的语料"
                        } else {
                            "导入 ${outcome.imported} 条语料，跳过 ${outcome.skipped} 条重复的"
                        }
                    },
                    onFailure = { "导入失败：${it.message ?: "未知错误"}" },
                )
                messageOpen = true
            }
        }
    }

    LwqSettingsGroup(title = "数据", modifier = modifier) {
        LwqSettingsRow(
            title = "导出待办",
            subtitle = if (busy) "处理中…" else "写成 JSON 文件，存到你想存的地方",
            icon = MiuixIcons.Regular.UploadCloud,
            onClick = if (busy) null else ({ exportLauncher.launch(exportFileName("tasks")) }),
        )
        LwqSettingsRow(
            title = "导入待办",
            subtitle = if (busy) "处理中…" else "读回导出的文件，重复的自动跳过",
            icon = MiuixIcons.Regular.Download,
            // Some file managers report .json as text/plain or octet-stream, so the
            // filter has to stay wide enough to still offer the file.
            onClick = if (busy) {
                null
            } else {
                ({ importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) })
            },
        )
        LwqSettingsRow(
            title = "导出语料",
            subtitle = if (busy) "处理中…" else "将全部语料写成 JSON 文件",
            icon = MiuixIcons.Regular.UploadCloud,
            onClick = if (busy) null else ({ corpusExportLauncher.launch(exportFileName("corpus")) }),
        )
        LwqSettingsRow(
            title = "导入语料",
            subtitle = if (busy) "处理中…" else "读回语料文件，同正文的条目自动跳过",
            icon = MiuixIcons.Regular.Download,
            onClick = if (busy) {
                null
            } else {
                ({ corpusImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) })
            },
        )
    }

    LwqDialogSheet(
        visible = messageOpen && message != null,
        onDismiss = { messageOpen = false },
        position = LwqSheetPosition.Center,
        // The text is cleared only once the sheet has left the composition: emptying it in
        // onDismiss would blank the message while it is still fading.
        onExited = { message = null },
    ) {
        val tokens = LocalLwqTokens.current
        val text = message.orEmpty()
        LwqText("导入导出", fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        LwqText(text, fontSize = 13.sp, color = tokens.colors.textSecondary)
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            LwqButton(onClick = { messageOpen = false }, label = "好")
        }
    }
}

private suspend fun <T> runTransfer(block: suspend () -> T): Result<T> =
    withContext(Dispatchers.IO) { runCatching { block() } }

private fun exportFileName(kind: String): String {
    val day = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))
    return "lwq-$kind-$day.json"
}
