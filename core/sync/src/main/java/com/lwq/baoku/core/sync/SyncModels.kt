package com.lwq.baoku.core.sync

import java.net.URI

/** How one syncId is resolved when its local and remote rows differ. */
enum class SyncConflictStrategy {
    LastWriteWins,
    PreferLocal,
    PreferRemote,
}

/** Full URL of one writable WebDAV JSON resource; collection management is out of scope. */
data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val conflictStrategy: SyncConflictStrategy = SyncConflictStrategy.LastWriteWins,
) {
    fun validated(): WebDavConfig {
        val normalizedUrl = url.trim()
        val uri = try {
            URI(normalizedUrl)
        } catch (error: Exception) {
            throw IllegalArgumentException("同步文件地址不是合法 URL")
        }
        require(uri.scheme.equals("https", ignoreCase = true)) { "同步文件地址必须使用 HTTPS" }
        require(!uri.host.isNullOrBlank()) { "同步文件地址缺少服务器主机名" }
        require(!uri.path.isNullOrBlank() && !uri.path.endsWith("/")) {
            "同步文件地址必须是完整的文件 URL，不是服务器或目录地址"
        }
        require(uri.userInfo == null) { "账号密码请分别填写，不要放进 URL" }
        require(uri.query == null && uri.fragment == null) { "同步文件地址不能带查询参数或片段" }
        require(username.isNotBlank()) { "请填写 WebDAV 账号" }
        require(password.isNotEmpty()) { "请填写 WebDAV 密码或应用密码" }
        return copy(
            url = normalizedUrl,
            username = username.trim(),
            conflictStrategy = conflictStrategy,
        )
    }
}

/** A remote 200 response. A missing remote file is represented by null, not an empty body. */
data class RemoteFile(
    val body: String,
    val etag: String?,
)

/** Blocking HTTP details stay behind this suspend interface so engine tests need no network. */
interface WebDavClient {
    suspend fun get(config: WebDavConfig): RemoteFile?

    /** Writes relative to the file just read; null means create only if it is still absent. */
    suspend fun put(config: WebDavConfig, body: String, previous: RemoteFile?): String?
}

data class SyncResult(
    val uploaded: Int,
    val downloaded: Int,
    val conflicts: Int,
    val total: Int,
    val finishedAt: Long,
)
