package com.lwq.baoku.feature.vndb

import android.content.Context
import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.UlistPage
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.data.VndbRepository
import java.lang.reflect.Field
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Process-lifetime recovery owned by [VndbRuntime].
 *
 * Entry and Account are composables: their `LaunchedEffect(repository) { repository.initialize() }`
 * dies with the composition. A user who opens Search/Mine/Detail while `/authinfo` is in flight
 * must still end up signed in, without re-entering Entry or Account.
 *
 * The real [VndbRuntime.repository] factory builds a network-backed repository, so these tests
 * seat a fake repository into the runtime's cache through reflection. Seeding it before the first
 * `repository(context)` call keeps the production factory untouched; the assertions themselves
 * drive the same public entry point every toolbox route uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbRuntimeRecoveryTest {
    private lateinit var context: Context

    private class FakeTokenStore(var stored: String?) : VndbTokenPersistence {
        val readCalls = AtomicInteger()
        val readEntered = CompletableDeferred<Unit>()

        @Volatile
        var failNextRead: Throwable? = null

        override fun read(): String? {
            readCalls.incrementAndGet()
            readEntered.complete(Unit)
            val failure = failNextRead
            if (failure != null) {
                failNextRead = null
                throw failure
            }
            return stored
        }

        override fun write(token: String): Boolean {
            stored = token
            return true
        }

        override fun clear(): Boolean {
            stored = null
            return true
        }
    }

    private class FakeRemote : VndbRemote {
        val authCalls = AtomicInteger()
        val authEntered = CompletableDeferred<Unit>()
        val authGate = CompletableDeferred<Unit>()

        override suspend fun authInfo(token: String): AuthInfo {
            authCalls.incrementAndGet()
            authEntered.complete(Unit)
            authGate.await()
            return AuthInfo("u12345", "example_user", listOf("listread", "listwrite"))
        }

        override suspend fun searchVn(query: String): List<VnSummary> = error("unused")

        override suspend fun vnDetail(vnId: String): VnDetail? = error("unused")

        override suspend fun ulistPage(user: String, page: Int, token: String?): UlistPage = error("unused")

        override suspend fun baseline(user: String, vnId: String, token: String?): ListBaseline? = error("unused")

        override suspend fun labels(): LabelTable = error("unused")

        override suspend fun patchUlist(vnId: String, patch: UlistPatch, token: String): Unit = error("unused")
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        resetRuntime()
    }

    @After
    fun tearDown() {
        resetRuntime()
    }

    @Test
    fun cancelledEntryCallerStillRecoversThroughSharedRuntime() = runBlocking {
        val remote = FakeRemote()
        val store = FakeTokenStore("old-token")
        val repository = VndbRepository(remote, store)
        adopt(repository)

        // Entry is composed: LaunchedEffect(repository) { repository.initialize() }.
        val entryComposition = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val entryInit = entryComposition.launch { repository.initialize() }
        try {
            withTimeout(5_000) { remote.authEntered.await() }

            // /authinfo is still in flight when the user opens Search, Mine and Detail.
            // Those routes only obtain the shared repository from VndbRuntime.
            assertSame(repository, VndbRuntime.repository(context))
            assertSame(repository, VndbRuntime.repository(context))
            assertSame(repository, VndbRuntime.repository(context))

            // Entry leaves composition: its LaunchedEffect is cancelled mid-request.
            entryComposition.cancel()
            withTimeout(5_000) { entryInit.join() }
            assertTrue("Entry's own initialize() still follows its composition", entryInit.isCancelled)
            remote.authGate.complete(Unit)
        } finally {
            entryComposition.cancel()
            remote.authGate.complete(Unit)
        }

        // No Entry/Account is entered again: recovery has to finish on the runtime's own scope.
        val recovered = withTimeoutOrNull(3_000) {
            repository.session.first { it is AccountSession.LoggedIn }
        }
        assertNotNull(
            "cancelling Entry's LaunchedEffect left the saved token logged out until someone " +
                "re-entered Entry/Account to call initialize() a second time",
            recovered,
        )
        val session = recovered as AccountSession.LoggedIn
        assertEquals("u12345", session.account.auth.id)
        assertEquals(1L, session.generation)
        assertTrue(repository.hasStoredToken.value)
        assertEquals("old-token", repository.currentTokenForTest())
        assertEquals("the cancelled attempt is retried exactly once by the owned scope", 2, remote.authCalls.get())
        assertEquals(2, store.readCalls.get())

        val owningJob = readRuntime("initJob") as? Job
        assertNotNull("VndbRuntime must own the initialization job", owningJob)
        assertTrue(owningJob!!.isCompleted)
        assertFalse("caller cancellation must not cancel the runtime-owned job", owningJob.isCancelled)
    }

    @Test
    fun routeAcquisitionsShareOneProcessScopedInitialization() = runBlocking {
        val remote = FakeRemote()
        val store = FakeTokenStore("old-token")
        val repository = VndbRepository(remote, store)
        adopt(repository)

        try {
            // Search/Mine/Detail acquire the shared repository without any Entry/Account effect.
            assertSame(repository, VndbRuntime.repository(context))
            val authStarted = withTimeoutOrNull(5_000) {
                remote.authEntered.await()
                true
            }
            assertTrue(
                "acquiring the shared repository from a route must start stored-token recovery",
                authStarted == true,
            )
            val owningJob = readRuntime("initJob") as? Job
            assertNotNull("VndbRuntime must start initialization for its shared repository", owningJob)

            repeat(3) { assertSame(repository, VndbRuntime.repository(context)) }
            assertSame(
                "concurrent route acquisitions must join the in-flight initialization",
                owningJob,
                readRuntime("initJob"),
            )

            remote.authGate.complete(Unit)
            val recovered = withTimeoutOrNull(3_000) {
                repository.session.first { it is AccountSession.LoggedIn }
            }
            assertNotNull("runtime-triggered initialization did not establish the stored account", recovered)
            assertEquals(1, remote.authCalls.get())
            assertEquals(1, store.readCalls.get())

            // Completed initialization is not repeated by later route entries.
            repeat(3) { assertSame(repository, VndbRuntime.repository(context)) }
            assertSame(owningJob, readRuntime("initJob"))
            assertEquals(1, remote.authCalls.get())
            assertEquals(1, store.readCalls.get())
        } finally {
            remote.authGate.complete(Unit)
        }
    }

    @Test
    fun unexpectedFailureStaysOneShotWhileRepositoryRetrySemanticsRemainIntact() = runBlocking {
        val remote = FakeRemote()
        val store = FakeTokenStore("old-token").apply {
            failNextRead = IllegalStateException("token store exploded")
        }
        val repository = VndbRepository(remote, store)
        adopt(repository)

        VndbRuntime.repository(context)
        val firstRead = withTimeoutOrNull(5_000) {
            store.readEntered.await()
            true
        }
        assertTrue(
            "acquiring the shared repository from a route must start stored-token recovery",
            firstRead == true,
        )
        val owningJob = awaitOwningJob()
        withTimeout(5_000) { owningJob.join() }
        assertEquals("the read failure happened before any network call", 0, remote.authCalls.get())
        assertTrue(repository.session.value is AccountSession.LoggedOut)
        assertEquals(1, store.readCalls.get())

        // Repeated route acquisitions do not stealth-retry the failed initialization.
        repeat(3) { VndbRuntime.repository(context) }
        delay(200)
        assertEquals(1, store.readCalls.get())
        assertSame(owningJob, readRuntime("initJob"))
        assertEquals(0, remote.authCalls.get())

        // Entry/Account's explicit initialize() call still retries, as the repository's own
        // failure semantics promise, and succeeds once the transient store failure is gone.
        remote.authGate.complete(Unit)
        withTimeout(5_000) { repository.initialize() }
        val session = repository.session.value as AccountSession.LoggedIn
        assertEquals("u12345", session.account.auth.id)
        assertEquals(2, store.readCalls.get())
        assertEquals(1, remote.authCalls.get())
    }

    private fun awaitOwningJob(): Job {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            (readRuntime("initJob") as? Job)?.let { return it }
            Thread.sleep(5)
        }
        throw AssertionError("VndbRuntime did not own an initialization job")
    }

    private fun adopt(repository: VndbRepository) {
        writeRuntime("repository", repository)
    }

    private fun resetRuntime() {
        for (name in listOf("initJob", "repository")) {
            val field = runtimeField(name) ?: continue
            val current = field.get(VndbRuntime)
            if (current is Job) current.cancel()
            field.set(VndbRuntime, null)
        }
    }

    private fun readRuntime(name: String): Any? = runtimeField(name)?.get(VndbRuntime)

    private fun writeRuntime(name: String, value: Any?) {
        val field = runtimeField(name) ?: error("VndbRuntime has no field $name")
        field.set(VndbRuntime, value)
    }

    private fun runtimeField(name: String): Field? =
        runCatching { VndbRuntime::class.java.getDeclaredField(name) }.getOrNull()
            ?.apply { isAccessible = true }
}
