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
import com.lwq.baoku.core.data.taskRepository
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqDialogSheet
import com.lwq.baoku.core.designsystem.components.LwqSettingsGroup
import com.lwq.baoku.core.designsystem.components.LwqSettingsRow
import com.lwq.baoku.core.designsystem.components.LwqSheetPosition
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.UploadCloud

/**
 * Import / export of the task list.
 *
 * Lives in settings rather than on the task screen: it acts on *all* data, not on
 * whatever the current filter happens to show, and it is not something a user reaches
 * for while going through their day.
 *
 * Files are read and written through the Storage Access Framework, so the app needs no
 * storage permission and the user picks the destination themselves.
 */
@Composable
internal fun DataTransferSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { taskRepository(context.applicationContext) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                val result = runCatching {
                    val json = repo.exportJson()
                    // No available stream means the picker handed back a uri we cannot
                    // write to; surfacing that is better than silently doing nothing.
                    val stream = context.contentResolver.openOutputStream(uri)
                        ?: error("无法写入所选文件")
                    stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
                busy = false
                message = result.fold(
                    onSuccess = { "已导出全部待办" },
                    onFailure = { "导出失败：${it.message ?: "未知错误"}" },
                )
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                val result = runCatching {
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
            }
        }
    }

    LwqSettingsGroup(title = "数据", modifier = modifier) {
        LwqSettingsRow(
            title = "导出待办",
            subtitle = if (busy) "处理中…" else "写成 JSON 文件，存到你想存的地方",
            icon = MiuixIcons.Regular.UploadCloud,
            onClick = if (busy) null else ({ exportLauncher.launch(exportFileName()) }),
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
    }

    val text = message
    if (text != null) {
        LwqDialogSheet(
            onDismiss = { message = null },
            position = LwqSheetPosition.Center,
        ) {
            val tokens = LocalLwqTokens.current
            LwqText("导入导出", fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            LwqText(text, fontSize = 13.sp, color = tokens.colors.textSecondary)
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                LwqButton(onClick = { message = null }, label = "好")
            }
        }
    }
}

private fun exportFileName(): String {
    val day = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))
    return "lwq-tasks-$day.json"
}
