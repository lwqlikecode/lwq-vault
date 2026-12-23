package com.lwq.baoku.feature.vndb.ui

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lwq.baoku.core.designsystem.components.LwqIconButton
import com.lwq.baoku.core.designsystem.components.LwqScreenTitle
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.VndbRoutes
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back

fun vndbReviewsUrl(vnId: String): String? =
    if (VndbRoutes.isValidVnId(vnId)) "https://vndb.org/$vnId/reviews" else null

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun VndbReviewsDialog(
    vnId: String,
    onDismiss: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val url = vndbReviewsUrl(vnId)
    var webView by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose { webView?.destroy() }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(tokens.colors.surface),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = tokens.spacing.large, vertical = tokens.spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LwqIconButton(
                    icon = MiuixIcons.Regular.Back,
                    onClick = onDismiss,
                    size = 44.dp,
                    contentDescription = "返回",
                )
                Spacer(Modifier.width(tokens.spacing.small))
                LwqScreenTitle(text = "评论", modifier = Modifier.weight(1f))
            }
            if (url == null) {
                LwqText(
                    text = "条目编号无效",
                    modifier = Modifier.padding(tokens.spacing.large),
                    color = tokens.colors.danger,
                )
            } else {
                AndroidView(
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = WebViewClient()
                            loadUrl(url)
                            webView = this
                        }
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }
}
