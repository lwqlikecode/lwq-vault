package com.lwq.baoku.feature.vndb.api

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class VndbApiClient internal constructor(
    private val transport: VndbTransport,
    @Suppress("unused") private val tokenProvider: () -> String?,
) : VndbRemote {
    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (error: VndbError) {
            throw error
        } catch (error: IOException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Connection, error)
        }
    }

    override suspend fun authInfo(token: String): AuthInfo = io {
        VndbJson.parseAuthInfo(
            transport.execute("GET", "/authinfo", token = token, expectedStatus = 200),
        )
    }

    override suspend fun searchVn(query: String): List<VnSummary> = io {
        VndbJson.parseSearchResults(
            transport.execute("POST", "/vn", body = VndbJson.searchRequest(query), expectedStatus = 200),
        )
    }

    override suspend fun vnDetail(vnId: String): VnDetail? = io {
        VndbJson.parseDetailResponse(
            transport.execute("POST", "/vn", body = VndbJson.detailRequest(vnId), expectedStatus = 200),
            vnId,
        )
    }

    companion object {
        fun production(tokenProvider: () -> String?): VndbApiClient =
            VndbApiClient(VndbTransport("https://api.vndb.org/kana"), tokenProvider)
    }
}
