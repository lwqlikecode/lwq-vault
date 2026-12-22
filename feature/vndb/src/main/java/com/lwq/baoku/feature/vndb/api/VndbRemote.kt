package com.lwq.baoku.feature.vndb.api

interface VndbRemote {
    suspend fun authInfo(token: String): AuthInfo
    suspend fun searchVn(query: String): List<VnSummary>
    suspend fun vnDetail(vnId: String): VnDetail?
    suspend fun ulistPage(user: String, page: Int, token: String? = null): UlistPage
    suspend fun baseline(user: String, vnId: String, token: String? = null): ListBaseline?
    suspend fun labels(): LabelTable
    suspend fun patchUlist(vnId: String, patch: UlistPatch, token: String)
}
