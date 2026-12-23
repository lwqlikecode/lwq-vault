package com.lwq.baoku.feature.vndb.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.lwq.baoku.core.designsystem.LwqLayoutMode
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqIconButton
import com.lwq.baoku.core.designsystem.components.LwqScreenTitle
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.rememberLwqLayoutMode
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.CoverInfo
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.domain.VndbAccess
import com.lwq.baoku.feature.vndb.domain.requiresMask
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back

fun accountLabel(session: AccountSession, hasStoredToken: Boolean): String =
    when (session) {
        AccountSession.LoggedOut -> if (hasStoredToken) "token 待验证" else "未登录"
        is AccountSession.LoggedIn -> {
            val access = session.account.access
            // 账号摘要与权限标签的“可读写/可读可写”词序按各自文案契约保留。
            val summary = when {
                !access.canRead -> "无读取权限"
                access.canWrite -> "可读写"
                else -> "只读"
            }
            "${session.account.auth.username} · $summary"
        }
    }

fun permissionLabel(access: VndbAccess): String = when {
    !access.canRead -> "无读取权限"
    access.canWrite -> "可读可写"
    else -> "只读"
}

fun editGateLabel(access: VndbAccess): String = when {
    !access.canRead -> "token 缺少 listread 权限"
    !access.canWrite -> "token 缺少 listwrite 权限"
    else -> ""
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
    val layoutMode = rememberLwqLayoutMode()
    val horizontalSpacing =
        if (layoutMode == LwqLayoutMode.Compact) tokens.spacing.large else tokens.spacing.xlarge

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = horizontalSpacing),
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
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
}

internal data class CoverBounds(val width: Int, val height: Int)

internal fun decodeCoverBounds(bytes: ByteArray): CoverBounds? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    return CoverBounds(options.outWidth, options.outHeight)
}

internal fun decodeCoverBitmap(bytes: ByteArray, inSampleSize: Int): Bitmap? {
    val options = BitmapFactory.Options().apply {
        this.inSampleSize = inSampleSize.coerceAtLeast(1)
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

internal fun coverInSampleSize(
    sourceWidth: Int,
    sourceHeight: Int,
    targetWidth: Int,
    targetHeight: Int,
): Int {
    if (sourceWidth <= 0 || sourceHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) return 1
    var sample = 1
    while (
        sourceWidth / (sample * 2) >= targetWidth &&
        sourceHeight / (sample * 2) >= targetHeight
    ) {
        sample *= 2
    }
    return sample
}

internal class VndbCoverDecoder(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val boundsDecoder: (ByteArray) -> CoverBounds? = ::decodeCoverBounds,
    private val sampledDecoder: (ByteArray, Int) -> Bitmap? = ::decodeCoverBitmap,
) {
    suspend fun decode(bytes: ByteArray, targetWidth: Int, targetHeight: Int): Bitmap? {
        if (bytes.isEmpty() || targetWidth <= 0 || targetHeight <= 0) return null
        return withContext(ioDispatcher) {
            val bounds = boundsDecoder(bytes) ?: return@withContext null
            if (bounds.width <= 0 || bounds.height <= 0) return@withContext null
            sampledDecoder(
                bytes,
                coverInSampleSize(bounds.width, bounds.height, targetWidth, targetHeight),
            )
        }
    }
}

internal data class CoverKey(val url: String?, val sensitive: Boolean)

internal data class CoverLoadRequest(val key: CoverKey, val token: Long)

internal enum class CoverSlot { MASK, IMAGE, FAILED, PLACEHOLDER }

internal data class CoverSessionState(
    val key: CoverKey = CoverKey(url = null, sensitive = false),
    val revealed: Boolean = true,
    val bitmap: Bitmap? = null,
    val failed: Boolean = false,
    val attempt: Int = 0,
    val token: Long = 0,
) {
    val slot: CoverSlot
        get() = when {
            isMasked -> CoverSlot.MASK
            key.url == null -> CoverSlot.PLACEHOLDER
            bitmap != null -> CoverSlot.IMAGE
            failed -> CoverSlot.FAILED
            else -> CoverSlot.PLACEHOLDER
        }

    private val isMasked: Boolean
        get() = key.url != null && key.sensitive && !revealed

    private val shouldLoad: Boolean
        get() = key.url != null && !isMasked

    fun updateCover(cover: CoverInfo?): CoverSessionState {
        val nextKey = CoverKey(
            url = cover?.url?.takeIf { it.isNotBlank() },
            sensitive = cover.requiresMask(),
        )
        if (nextKey == key) return this
        return CoverSessionState(
            key = nextKey,
            revealed = !nextKey.sensitive,
            token = token + 1,
        )
    }

    fun reveal(): CoverSessionState =
        if (isMasked) {
            copy(revealed = true, bitmap = null, failed = false, token = token + 1)
        } else {
            this
        }

    fun retry(): CoverSessionState =
        if (shouldLoad && failed) {
            copy(bitmap = null, failed = false, attempt = attempt + 1, token = token + 1)
        } else {
            this
        }

    fun beginLoad(): CoverLoadRequest? =
        if (shouldLoad) CoverLoadRequest(key, token) else null

    fun complete(request: CoverLoadRequest, bitmap: Bitmap?): CoverSessionState =
        if (!shouldLoad || request.key != key || request.token != token) {
            this
        } else {
            copy(bitmap = bitmap, failed = bitmap == null)
        }

    companion object {
        fun from(cover: CoverInfo?): CoverSessionState = CoverSessionState().updateCover(cover)
    }
}

@Composable
fun VndbCover(
    cover: CoverInfo?,
    title: String,
    repository: VndbRepository,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    maskedLabel: String = "敏感封面已遮罩",
    revealLabel: String = "显示封面",
    failedLabel: String = "封面加载失败",
    retryLabel: String = "重试封面",
    placeholderLabel: String = "暂无封面",
    onClick: (() -> Unit)? = null,
) {
    val tokens = LocalLwqTokens.current
    val coverKey = CoverKey(
        url = cover?.url?.takeIf { it.isNotBlank() },
        sensitive = cover.requiresMask(),
    )
    var state by remember(coverKey) { mutableStateOf(CoverSessionState.from(cover)) }
    val decoder = remember { VndbCoverDecoder() }
    var targetSize by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(coverKey, state.revealed, state.attempt, state.token, targetSize) {
        val request = state.beginLoad() ?: return@LaunchedEffect
        if (targetSize.width <= 0 || targetSize.height <= 0) return@LaunchedEffect
        val url = request.key.url ?: return@LaunchedEffect
        val bytes = repository.loadCover(url)
        val decoded = bytes?.let { decoder.decode(it, targetSize.width, targetSize.height) }
        state = state.complete(request, decoded)
    }
    val shape = RoundedCornerShape(tokens.shapes.medium)
    val imageClick = if (onClick != null && state.slot == CoverSlot.IMAGE) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .onSizeChanged { targetSize = it }
            .then(imageClick)
            .background(tokens.colors.surfaceVariant, shape)
            .border(1.dp, tokens.colors.hairline, shape),
        contentAlignment = Alignment.Center,
    ) {
        when (state.slot) {
            CoverSlot.MASK -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LwqText(maskedLabel, color = tokens.colors.textSecondary)
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqButton(
                        onClick = { state = state.reveal() },
                        label = revealLabel,
                        modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                    )
                }
            }
            CoverSlot.IMAGE -> {
                Image(
                    bitmap = state.bitmap!!.asImageBitmap(),
                    contentDescription = title,
                    contentScale = contentScale,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            CoverSlot.FAILED -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LwqText(failedLabel, color = tokens.colors.textSecondary)
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqButton(
                        onClick = { state = state.retry() },
                        label = retryLabel,
                        modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                    )
                }
            }
            CoverSlot.PLACEHOLDER -> {
                LwqText(placeholderLabel, color = tokens.colors.textSecondary)
            }
        }
    }
}
