package com.lwq.baoku.feature.vndb.api

interface VndbRemote {
    suspend fun authInfo(token: String): AuthInfo
    suspend fun searchVn(query: String): List<VnSummary>
    suspend fun vnDetail(vnId: String): VnDetail?
}
