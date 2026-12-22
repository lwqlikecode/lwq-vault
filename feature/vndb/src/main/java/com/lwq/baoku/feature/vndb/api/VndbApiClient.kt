package com.lwq.baoku.feature.vndb.api

import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class VndbApiClient internal constructor(
    private val transport: VndbTransport,
    private val tokenProvider: () -> String?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : VndbRemote {
    private suspend fun <T> io(block: () -> T): T = withContext(ioDispatcher) {
        try {
            block()
        } catch (error: VndbError) {
            throw error
        } catch (error: IOException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Connection, error)
        }
    }

    private fun requireToken(): String = tokenProvider() ?: throw VndbError.Unauthorized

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

    override suspend fun ulistPage(user: String, page: Int, token: String?): UlistPage = io {
        VndbJson.parseUlistPage(
            transport.execute(
                "POST",
                "/ulist",
                body = VndbJson.ulistPageRequest(user, page),
                token = token ?: requireToken(),
                expectedStatus = 200,
            ),
        )
    }

    override suspend fun baseline(user: String, vnId: String, token: String?): ListBaseline? = io {
        VndbJson.parseBaselineResponse(
            transport.execute(
                "POST",
                "/ulist",
                body = VndbJson.baselineRequest(user, vnId),
                token = token ?: requireToken(),
                expectedStatus = 200,
            ),
            vnId,
        )
    }

    override suspend fun labels(): LabelTable = io {
        VndbJson.parseLabelTable(
            transport.execute("GET", "/ulist_labels", token = requireToken(), expectedStatus = 200),
        )
    }

    override suspend fun patchUlist(vnId: String, patch: UlistPatch, token: String) {
        io {
            transport.execute(
                "PATCH",
                "/ulist/$vnId",
                body = VndbJson.patchRequest(patch),
                token = token,
                expectedStatus = 204,
            )
            Unit
        }
    }

    companion object {
        fun production(tokenProvider: () -> String?): VndbApiClient =
            VndbApiClient(VndbTransport("https://api.vndb.org/kana"), tokenProvider)
    }
}
