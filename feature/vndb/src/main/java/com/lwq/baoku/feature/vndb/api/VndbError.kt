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
