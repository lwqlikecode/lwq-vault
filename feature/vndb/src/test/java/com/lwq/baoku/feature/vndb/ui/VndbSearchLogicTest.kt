package com.lwq.baoku.feature.vndb.ui

import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class VndbSearchLogicTest {
    private fun vn(id: String) = VnSummary(id, id, null, null, null, null, null)

    private suspend fun awaitState(
        controller: SearchController,
        description: String,
        predicate: (SearchUiState) -> Boolean,
    ) {
        try {
            withTimeout(5_000) { controller.state.first(predicate) }
        } catch (timeout: TimeoutCancellationException) {
            throw AssertionError("Timed out waiting for $description; state=${controller.state.value}", timeout)
        }
    }

    @Test
    fun blankQueryNeverCallsSearchAndClearsImmediately() = runBlocking {
        var calls = 0
        val controller = SearchController(this, debounceMs = 20, search = {
            calls += 1
            VndbOutcome.Success(emptyList())
        })
        controller.onQueryChange("   ")
        delay(50)
        assertEquals(0, calls)
        assertFalse(controller.state.value.loading)
        assertNull(controller.state.value.results)
        controller.onQueryChange("x")
        controller.clear()
        assertFalse(controller.state.value.loading)
        assertEquals("", controller.state.value.query)
    }

    @Test
    fun debounceCollapsesRapidTypingAndRetryRepeatsCurrentQuery() = runBlocking {
        val queries = mutableListOf<String>()
        var fail = true
        val controller = SearchController(this, debounceMs = 20, search = { query ->
            queries += query
            if (fail) VndbOutcome.Failure(VndbError.HttpFailure(500))
            else VndbOutcome.Success(listOf(vn("v17")))
        })
        controller.onQueryChange("a")
        controller.onQueryChange("ab")
        controller.onQueryChange("abc")
        awaitState(controller, "abc search to fail") { it.error != null }
        assertEquals(listOf("abc"), queries)
        assertTrue(controller.state.value.error!!.contains("500"))
        fail = false
        controller.retry()
        awaitState(controller, "retry to publish v17") { it.results?.map(VnSummary::id) == listOf("v17") }
        assertEquals(listOf("abc", "abc"), queries)
        assertEquals(listOf("v17"), controller.state.value.results!!.map { it.id })
    }

    @Test
    fun lateOldResponseCannotOverwriteNewQueryResult() = runBlocking {
        val oldStarted = CompletableDeferred<Unit>()
        val oldGate = CompletableDeferred<Unit>()
        val controller = SearchController(this, debounceMs = 20, search = { query ->
            if (query == "old") {
                oldStarted.complete(Unit)
                oldGate.await()
                VndbOutcome.Success(listOf(vn("v1")))
            } else {
                VndbOutcome.Success(listOf(vn("v2")))
            }
        })
        controller.onQueryChange("old")
        withTimeout(5_000) { oldStarted.await() }
        controller.onQueryChange("new")
        awaitState(controller, "new query to publish v2") { it.results?.map(VnSummary::id) == listOf("v2") }
        assertEquals(listOf("v2"), controller.state.value.results!!.map { it.id })
        oldGate.complete(Unit)
        delay(50)
        assertEquals(listOf("v2"), controller.state.value.results!!.map { it.id })
    }

    @Test
    fun staleCurrentRequestLeavesLoadingInsteadOfHanging() = runBlocking {
        val stale: VndbOutcome<List<VnSummary>> = VndbOutcome.Stale
        val searched = CompletableDeferred<Unit>()
        val controller = SearchController(this, debounceMs = 20, search = {
            searched.complete(Unit)
            stale
        })
        controller.onQueryChange("abc")
        withTimeout(5_000) { searched.await() }
        awaitState(controller, "current stale request to leave loading") { !it.loading }
        assertFalse(controller.state.value.loading)
        assertNull(controller.state.value.results)
        assertNull(controller.state.value.error)
        assertEquals("abc", controller.state.value.query)
    }

    @Test
    fun lateOldStaleResponseCannotOverwriteNewQueryResult() = runBlocking {
        val oldStarted = CompletableDeferred<Unit>()
        var oldReply: Continuation<VndbOutcome<List<VnSummary>>>? = null
        var oldReturned = false
        val controller = SearchController(this, debounceMs = 20, search = { query ->
            if (query == "old") {
                // suspendCoroutine 忽略请求取消，让旧查询真的在新结果落地后才返回。
                val reply: VndbOutcome<List<VnSummary>> = suspendCoroutine { continuation ->
                    oldReply = continuation
                    oldStarted.complete(Unit)
                }
                oldReturned = true
                reply
            } else {
                VndbOutcome.Success(listOf(vn("v2")))
            }
        })
        controller.onQueryChange("old")
        withTimeout(5_000) { oldStarted.await() }
        controller.onQueryChange("new")
        awaitState(controller, "new query to publish v2") { it.results?.map(VnSummary::id) == listOf("v2") }
        val settled = SearchUiState(query = "new", loading = false, results = listOf(vn("v2")), error = null)
        assertEquals(settled, controller.state.value)

        oldReply!!.resume(VndbOutcome.Stale)
        delay(50)
        assertTrue("old request must have returned Stale late", oldReturned)
        assertEquals(settled, controller.state.value)
        assertEquals(listOf("v2"), controller.state.value.results!!.map { it.id })
        assertFalse(controller.state.value.loading)
        assertNull(controller.state.value.error)
    }
}
