package com.lwq.baoku.feature.vndb.ui

import android.os.Looper
import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.NetworkFailureKind
import com.lwq.baoku.feature.vndb.api.UlistPage
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.UserLabel
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VnTag
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.domain.EditState
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class VndbDetailViewModelTest {
    private class Store(var value: String? = "old-token") : VndbTokenPersistence {
        override fun read(): String? = value
        override fun write(token: String): Boolean {
            value = token
            return true
        }

        override fun clear(): Boolean {
            value = null
            return true
        }
    }

    private class FakeRemote(
        private val permissions: List<String> = listOf("listread", "listwrite"),
    ) : VndbRemote {
        val auth = AuthInfo("u12345", "example_user", permissions)
        val labelTable = LabelTable(
            listOf(
                UserLabel(1, "Playing", false),
                UserLabel(2, "Finished", false),
                UserLabel(5, "Wishlist", false),
                UserLabel(7, "Voted", false),
                UserLabel(99, "自定义", true),
            ),
        )
        val events = CopyOnWriteArrayList<String>()
        val detailCalls = CopyOnWriteArrayList<String>()
        val labelsCalls = AtomicInteger()
        val baselineCalls = AtomicInteger()
        val patchCalls = CopyOnWriteArrayList<UlistPatch>()

        @Volatile
        var detailHandler: suspend (String) -> VnDetail? = { null }

        @Volatile
        var labelsHandler: suspend () -> LabelTable = { labelTable }

        @Volatile
        var baselineValue: ListBaseline? = oldBaseline

        @Volatile
        var baselineHandler: suspend (String, String) -> ListBaseline? = { _, _ -> baselineValue }

        @Volatile
        var patchHandler: suspend (String, UlistPatch) -> Unit = { _, _ -> }

        override suspend fun authInfo(token: String): AuthInfo = auth

        override suspend fun searchVn(query: String): List<VnSummary> = emptyList()

        override suspend fun vnDetail(vnId: String): VnDetail? {
            detailCalls += vnId
            return detailHandler(vnId)
        }

        override suspend fun ulistPage(user: String, page: Int, token: String?): UlistPage = UlistPage(emptyList(), false)

        override suspend fun baseline(user: String, vnId: String, token: String?): ListBaseline? {
            events += "baseline"
            baselineCalls.incrementAndGet()
            return baselineHandler(user, vnId)
        }

        override suspend fun labels(): LabelTable {
            events += "labels"
            labelsCalls.incrementAndGet()
            return labelsHandler()
        }

        override suspend fun patchUlist(vnId: String, patch: UlistPatch, token: String) {
            patchCalls += patch
            patchHandler(vnId, patch)
        }
    }

    private companion object {
        val oldBaseline = ListBaseline("v17", 85, listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")), 1, 2)
        val refreshed = ListBaseline(
            "v17",
            90,
            listOf(ListLabel(2, "Finished"), ListLabel(7, "Voted")),
            50,
            51,
        )
        val demoDetail = VnDetail(
            id = "v17",
            title = "沙耶之歌",
            alttitle = "Saya no Uta",
            released = "2003-01-01",
            rating = 8.5,
            votecount = 100,
            lengthMinutes = 120,
            description = "简介",
            image = null,
            developers = listOf("Nitro+"),
            tags = listOf(VnTag("g1", "纯爱", 2.0, 0)),
        )
    }

    private fun awaitUntil(description: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            if (System.nanoTime() > deadline) throw AssertionError("Timed out waiting for $description")
            Thread.sleep(5)
        }
    }

    private fun loggedIn(remote: FakeRemote, store: Store = Store()): VndbRepository {
        val repo = VndbRepository(remote, store)
        runBlocking { repo.initialize() }
        assertTrue(repo.session.value is AccountSession.LoggedIn)
        return repo
    }

    private fun personalLoaded(
        remote: FakeRemote,
        vnId: String = "v17",
    ): Pair<VndbRepository, VndbDetailViewModel> {
        val repo = loggedIn(remote)
        val vm = VndbDetailViewModel(repo, vnId)
        vm.loadPersonal()
        awaitUntil("personal state to load") {
            !vm.loadingPersonal && repo.labels.value != null && repo.baselines.value.containsKey(vnId)
        }
        return repo to vm
    }

    @Test
    fun loadPublicInvalidIdFailsWithoutRemoteCall() {
        val remote = FakeRemote()
        val vm = VndbDetailViewModel(VndbRepository(remote, Store()), "bad")

        vm.loadPublic()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(vm.loadingPublic)
        assertEquals("条目编号无效", vm.publicError)
        assertNull(vm.detail)
        assertTrue(remote.detailCalls.isEmpty())
    }

    @Test
    fun loadPublicPublishesDetailAndReportsMissingEntry() {
        val remote = FakeRemote()
        remote.detailHandler = { demoDetail }
        val vm = VndbDetailViewModel(VndbRepository(remote, Store()), "v17")
        vm.loadPublic()
        awaitUntil("detail to load") { !vm.loadingPublic && vm.detail == demoDetail }
        assertNull(vm.publicError)
        assertEquals(listOf("v17"), remote.detailCalls)

        val missingRemote = FakeRemote()
        missingRemote.detailHandler = { null }
        val missingVm = VndbDetailViewModel(VndbRepository(missingRemote, Store()), "v17")
        missingVm.loadPublic()
        awaitUntil("missing entry to settle") { !missingVm.loadingPublic && missingVm.publicError != null }
        assertEquals("条目不存在", missingVm.publicError)
        assertNull(missingVm.detail)
    }

    @Test
    fun loadPublicFailureShowsUserMessageAndRetryCanSucceed() {
        val remote = FakeRemote()
        val error = VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        remote.detailHandler = { throw error }
        val vm = VndbDetailViewModel(VndbRepository(remote, Store()), "v17")

        vm.loadPublic()
        awaitUntil("public failure") { !vm.loadingPublic && vm.publicError == error.userMessage() }
        assertEquals(error.userMessage(), vm.publicError)
        assertNull(vm.detail)

        remote.detailHandler = { demoDetail }
        vm.loadPublic()
        awaitUntil("public retry success") { !vm.loadingPublic && vm.detail == demoDetail }
        assertNull(vm.publicError)
        assertEquals(listOf("v17", "v17"), remote.detailCalls)
    }

    @Test
    fun loadPublicStaleStopsLoadingWithoutClaimingMissingOrExpired() {
        val remote = FakeRemote()
        val repo = VndbRepository(remote, Store())
        val vm = VndbDetailViewModel(repo, "v17") { VndbOutcome.Stale }

        vm.loadPublic()
        awaitUntil("stale public detail to settle") { !vm.loadingPublic }

        assertNull(vm.detail)
        assertEquals("加载未完成，请重试", vm.publicError)
        assertFalse(vm.publicError == "条目不存在")
        assertFalse(vm.publicError!!.contains("过期"))
        assertTrue(remote.detailCalls.isEmpty())
    }

    @Test
    fun loadPersonalRequiresLoggedInReadableSession() {
        val readOnlyRemote = FakeRemote(permissions = listOf("listwrite"))
        val repo = loggedIn(readOnlyRemote)
        val vm = VndbDetailViewModel(repo, "v17")
        vm.loadPersonal()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(vm.loadingPersonal)
        assertNull(vm.labelsError)
        assertNull(vm.baselineError)
        assertEquals(0, readOnlyRemote.labelsCalls.get())
        assertEquals(0, readOnlyRemote.baselineCalls.get())

        val loggedOutRemote = FakeRemote()
        val loggedOutVm = VndbDetailViewModel(VndbRepository(loggedOutRemote, Store(null)), "v17")
        loggedOutVm.loadPersonal()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(loggedOutVm.loadingPersonal)
        assertEquals(0, loggedOutRemote.labelsCalls.get())
        assertEquals(0, loggedOutRemote.baselineCalls.get())
    }

    @Test
    fun loadPersonalLoadsLabelsBeforeBaselineAndPublishesBoth() {
        val remote = FakeRemote()
        val repo = loggedIn(remote)
        val vm = VndbDetailViewModel(repo, "v17")

        vm.loadPersonal()
        awaitUntil("personal state to load") {
            !vm.loadingPersonal && repo.baselines.value.containsKey("v17")
        }

        assertNull(vm.labelsError)
        assertNull(vm.baselineError)
        assertEquals(remote.labelTable, repo.labels.value)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(listOf("labels", "baseline"), remote.events)
        assertEquals(1, remote.labelsCalls.get())
        assertEquals(1, remote.baselineCalls.get())
    }

    @Test
    fun loadPersonalLabelsFailureRecordsLabelsErrorAndSkipsBaseline() {
        val remote = FakeRemote()
        remote.labelsHandler = { throw VndbError.HttpFailure(500) }
        val repo = loggedIn(remote)
        val vm = VndbDetailViewModel(repo, "v17")

        vm.loadPersonal()
        awaitUntil("labels failure") { !vm.loadingPersonal && vm.labelsError != null }

        assertEquals(VndbError.HttpFailure(500).userMessage(), vm.labelsError)
        assertNull(vm.baselineError)
        assertNull(repo.labels.value)
        assertFalse(repo.baselines.value.containsKey("v17"))
        assertEquals(1, remote.labelsCalls.get())
        assertEquals(0, remote.baselineCalls.get())
    }

    @Test
    fun loadPersonalBaselineFailureIsRecordedSeparatelyFromLabels() {
        val remote = FakeRemote()
        remote.baselineHandler = { _, _ -> throw VndbError.RateLimited }
        val repo = loggedIn(remote)
        val vm = VndbDetailViewModel(repo, "v17")

        vm.loadPersonal()
        awaitUntil("baseline failure") { !vm.loadingPersonal && vm.baselineError != null }

        assertNull(vm.labelsError)
        assertEquals(VndbError.RateLimited.userMessage(), vm.baselineError)
        assertEquals(remote.labelTable, repo.labels.value)
        assertFalse(repo.baselines.value.containsKey("v17"))
        assertEquals(1, remote.labelsCalls.get())
        assertEquals(1, remote.baselineCalls.get())
    }

    @Test
    fun loadPersonalStaleLabelsDoNotRequestBaselineOrRecordErrors() {
        val remote = FakeRemote()
        val repo = loggedIn(remote)
        val vm = VndbDetailViewModel(repo, "v17")
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.labelsHandler = {
            entered.complete(Unit)
            gate.await()
            remote.labelTable
        }

        vm.loadPersonal()
        awaitUntil("labels request to start") { entered.isCompleted }
        assertTrue(vm.loadingPersonal)
        runBlocking { repo.clearAccount() }
        gate.complete(Unit)
        awaitUntil("stale labels to settle") { !vm.loadingPersonal }

        assertNull(vm.labelsError)
        assertNull(vm.baselineError)
        assertEquals(0, remote.baselineCalls.get())
        assertTrue(repo.session.value is AccountSession.LoggedOut)
    }

    @Test
    fun loadPersonalStaleBaselineLeavesErrorsUnset() {
        val remote = FakeRemote()
        val repo = loggedIn(remote)
        val vm = VndbDetailViewModel(repo, "v17")
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.baselineHandler = { _, _ ->
            entered.complete(Unit)
            gate.await()
            oldBaseline
        }

        vm.loadPersonal()
        awaitUntil("baseline request to start") { entered.isCompleted }
        assertTrue(vm.loadingPersonal)
        runBlocking { repo.clearAccount() }
        gate.complete(Unit)
        awaitUntil("stale baseline to settle") { !vm.loadingPersonal }

        assertNull(vm.labelsError)
        assertNull(vm.baselineError)
        assertTrue(repo.baselines.value.isEmpty())
        assertEquals(1, remote.labelsCalls.get())
        assertEquals(1, remote.baselineCalls.get())
    }

    @Test
    fun openEditRequiresWritePermissionAndLoadedPersonalState() {
        val readOnlyRemote = FakeRemote(permissions = listOf("listread"))
        val (readOnlyRepo, readOnlyVm) = personalLoaded(readOnlyRemote)
        assertTrue(readOnlyRepo.labels.value != null)
        assertTrue(readOnlyRepo.baselines.value.containsKey("v17"))
        readOnlyVm.openEdit()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(EditState.Closed, readOnlyVm.editState)
        assertNull(readOnlyVm.message)

        val labelsFailedRemote = FakeRemote()
        labelsFailedRemote.labelsHandler = { throw VndbError.HttpFailure(500) }
        val labelsFailedRepo = loggedIn(labelsFailedRemote)
        val labelsFailedVm = VndbDetailViewModel(labelsFailedRepo, "v17")
        labelsFailedVm.loadPersonal()
        awaitUntil("labels failure") { !labelsFailedVm.loadingPersonal && labelsFailedVm.labelsError != null }
        labelsFailedVm.openEdit()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(EditState.Closed, labelsFailedVm.editState)
        assertEquals("标签表加载失败，请重试", labelsFailedVm.message)

        val baselineFailedRemote = FakeRemote()
        baselineFailedRemote.baselineHandler = { _, _ -> throw VndbError.HttpFailure(500) }
        val baselineFailedRepo = loggedIn(baselineFailedRemote)
        val baselineFailedVm = VndbDetailViewModel(baselineFailedRepo, "v17")
        baselineFailedVm.loadPersonal()
        awaitUntil("baseline failure") {
            !baselineFailedVm.loadingPersonal && baselineFailedVm.baselineError != null
        }
        baselineFailedVm.openEdit()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(EditState.Closed, baselineFailedVm.editState)
        assertEquals("个人收藏基线尚未就绪", baselineFailedVm.message)
        assertTrue(baselineFailedRemote.patchCalls.isEmpty())
    }

    @Test
    fun openEditMapsLoadedBaselineAndLoadedNullEntryToDrafts() {
        val remote = FakeRemote()
        val (_, vm) = personalLoaded(remote)
        vm.openEdit()
        assertEquals(
            EditState.Editing(FavoriteDraft(statusId = 1, otherIds = emptySet(), voteText = "8.5")),
            vm.editState,
        )
        assertNull(vm.message)

        val nullBaselineRemote = FakeRemote()
        nullBaselineRemote.baselineValue = null
        val (nullRepo, nullVm) = personalLoaded(nullBaselineRemote)
        assertTrue(nullRepo.baselines.value.containsKey("v17"))
        assertNull(nullRepo.baselines.value["v17"])
        nullVm.openEdit()
        assertEquals(EditState.Editing(FavoriteDraft(null, emptySet(), "")), nullVm.editState)
        assertNull(nullVm.message)
    }

    @Test
    fun draftChangeUpdatesEditingAndDismissClosesWithoutMarkingStale() {
        val remote = FakeRemote()
        val (repo, vm) = personalLoaded(remote)
        vm.openEdit()

        val changed = FavoriteDraft(statusId = 2, otherIds = setOf(5), voteText = "9.0")
        vm.onDraftChanged(changed)
        assertEquals(EditState.Editing(changed), vm.editState)
        assertNull(vm.message)

        vm.dismissEdit()
        assertEquals(EditState.Closed, vm.editState)
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertTrue(remote.patchCalls.isEmpty())

        vm.onDraftChanged(changed)
        assertEquals(EditState.Closed, vm.editState)
    }

    @Test
    fun saveCommittedClosesSheetReportsSavedAndRefreshesRepository() {
        val remote = FakeRemote()
        val (repo, vm) = personalLoaded(remote)
        vm.openEdit()
        val draft = FavoriteDraft(statusId = 2, otherIds = setOf(5), voteText = "9.0")
        vm.onDraftChanged(draft)
        remote.patchHandler = { _, _ -> remote.baselineValue = refreshed }

        vm.save()
        awaitUntil("save committed") { vm.editState == EditState.Closed && vm.message == "已保存" }

        assertEquals("已保存", vm.message)
        assertEquals(1, remote.patchCalls.size)
        val patch = remote.patchCalls.single()
        assertEquals(listOf(2, 5), patch.labelsSet)
        assertEquals(listOf(1), patch.labelsUnset)
        assertEquals(90, patch.vote)
        assertTrue(patch.includeVote)
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertEquals(1L, repo.writeVersion.value)
        assertTrue(repo.staleVnIds.value.isEmpty())

        vm.onSheetExited()
        assertEquals(EditState.Closed, vm.editState)
        assertEquals("已保存", vm.message)
    }

    @Test
    fun saveNoChangeReturnsToEditingWithMessage() {
        val remote = FakeRemote()
        val (repo, vm) = personalLoaded(remote)
        vm.openEdit()
        val draft = (vm.editState as EditState.Editing).draft

        vm.save()
        awaitUntil("no change handled") { vm.message == "没有可保存的更改" }

        assertEquals(EditState.Editing(draft), vm.editState)
        assertEquals("没有可保存的更改", vm.message)
        assertTrue(remote.patchCalls.isEmpty())
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(0L, repo.writeVersion.value)
    }

    @Test
    fun saveFailureKeepsDraftAndReportsUserMessage() {
        val remote = FakeRemote()
        val (repo, vm) = personalLoaded(remote)
        vm.openEdit()
        val draft = FavoriteDraft(statusId = 2, otherIds = setOf(5), voteText = "9.0")
        vm.onDraftChanged(draft)
        remote.patchHandler = { _, _ -> throw VndbError.HttpFailure(500) }

        vm.save()
        awaitUntil("save failed") { vm.editState is EditState.Failed }

        assertEquals(EditState.Failed(draft, VndbError.HttpFailure(500)), vm.editState)
        assertEquals(VndbError.HttpFailure(500).userMessage(), vm.message)
        assertEquals(1, remote.patchCalls.size)
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(0L, repo.writeVersion.value)
        assertEquals(oldBaseline, repo.baselines.value["v17"])

        val edited = draft.copy(voteText = "9.5")
        vm.onDraftChanged(edited)
        assertEquals(EditState.Editing(edited), vm.editState)
        assertNull(vm.message)

        val authRemote = FakeRemote()
        val (authRepo, authVm) = personalLoaded(authRemote)
        authVm.openEdit()
        authVm.onDraftChanged(draft)
        authRemote.patchHandler = { _, _ -> throw VndbError.Unauthorized }
        authVm.save()
        awaitUntil("auth failure") { authVm.editState is EditState.AuthFailed }
        assertEquals(EditState.AuthFailed(draft, VndbError.Unauthorized), authVm.editState)
        assertEquals(VndbError.Unauthorized.userMessage(), authVm.message)
        assertTrue(authRepo.session.value is AccountSession.LoggedIn)
        assertTrue(authRepo.hasStoredToken.value)
        assertEquals(0L, authRepo.writeVersion.value)
    }

    @Test
    fun saveWrittenUnverifiedEntersRefreshFailedAndRetryReadOnlyRereads() {
        val remote = FakeRemote()
        val (repo, vm) = personalLoaded(remote)
        vm.openEdit()
        val draft = FavoriteDraft(statusId = 2, otherIds = emptySet(), voteText = "9.0")
        vm.onDraftChanged(draft)
        val timeout = VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        remote.baselineHandler = { _, _ -> throw timeout }

        vm.save()
        awaitUntil("refresh failed") { vm.editState is EditState.RefreshFailed }

        assertEquals(EditState.RefreshFailed(draft), vm.editState)
        assertEquals(1, remote.patchCalls.size)
        assertEquals(2, remote.baselineCalls.get())
        assertTrue("v17" in repo.staleVnIds.value)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(0L, repo.writeVersion.value)

        remote.baselineHandler = { _, _ -> refreshed }
        vm.retryRead()
        awaitUntil("reread finished") { vm.editState == EditState.Closed && vm.message == "已重新读取" }

        assertEquals("已重新读取", vm.message)
        assertEquals("只重读不得再次发送 PATCH", 1, remote.patchCalls.size)
        assertEquals(3, remote.baselineCalls.get())
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(1L, repo.writeVersion.value)
    }

    @Test
    fun retryReadNullAndFailureReturnToRefreshFailedAndStaleCloses() {
        val remote = FakeRemote()
        val (repo, vm) = personalLoaded(remote)
        vm.openEdit()
        val draft = FavoriteDraft(statusId = 2, otherIds = emptySet(), voteText = "9.0")
        vm.onDraftChanged(draft)
        remote.baselineHandler = { _, _ -> throw VndbError.NetworkFailure(NetworkFailureKind.Timeout) }
        vm.save()
        awaitUntil("refresh failed") { vm.editState is EditState.RefreshFailed }
        assertEquals(2, remote.baselineCalls.get())

        remote.baselineHandler = { _, _ -> null }
        vm.retryRead()
        awaitUntil("null reread handled") {
            remote.baselineCalls.get() == 3 && vm.editState is EditState.RefreshFailed
        }
        assertEquals(EditState.RefreshFailed(draft), vm.editState)
        assertTrue("v17" in repo.staleVnIds.value)
        assertEquals(0L, repo.writeVersion.value)

        remote.baselineHandler = { _, _ -> throw VndbError.HttpFailure(500) }
        vm.retryRead()
        awaitUntil("failed reread handled") {
            remote.baselineCalls.get() == 4 && vm.editState is EditState.RefreshFailed
        }
        assertEquals(EditState.RefreshFailed(draft), vm.editState)
        assertTrue("v17" in repo.staleVnIds.value)
        assertNull(vm.message)

        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.baselineHandler = { _, _ ->
            entered.complete(Unit)
            gate.await()
            refreshed
        }
        vm.retryRead()
        awaitUntil("stale reread to start") { entered.isCompleted }
        assertEquals(EditState.Rereading(draft), vm.editState)
        runBlocking { repo.clearAccount() }
        gate.complete(Unit)
        awaitUntil("stale reread to close") { vm.editState == EditState.Closed }

        assertTrue(repo.baselines.value.isEmpty())
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(0L, repo.writeVersion.value)
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertEquals(1, remote.patchCalls.size)
    }

    @Test
    fun retryReadIsIgnoredOutsideRefreshFailed() {
        val remote = FakeRemote()
        val (_, vm) = personalLoaded(remote)
        vm.openEdit()
        val editing = vm.editState
        val baselineCalls = remote.baselineCalls.get()

        vm.retryRead()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(editing, vm.editState)
        assertEquals(baselineCalls, remote.baselineCalls.get())
        assertNull(vm.message)
        assertTrue(remote.patchCalls.isEmpty())
    }

    @Test
    fun dismissFromRefreshFailedMarksBaselineStaleAndCloses() {
        val remote = FakeRemote()
        val (repo, vm) = personalLoaded(remote)
        vm.openEdit()
        vm.onDraftChanged(FavoriteDraft(statusId = 2, otherIds = emptySet(), voteText = "9.0"))
        remote.baselineHandler = { _, _ -> throw VndbError.NetworkFailure(NetworkFailureKind.Timeout) }
        vm.save()
        awaitUntil("refresh failed") { vm.editState is EditState.RefreshFailed }
        assertTrue("v17" in repo.staleVnIds.value)

        remote.baselineHandler = { _, _ -> refreshed }
        assertTrue(runBlocking { repo.loadBaseline("v17") } is VndbOutcome.Success)
        assertFalse("v17" in repo.staleVnIds.value)

        vm.dismissEdit()
        assertEquals(EditState.Closed, vm.editState)
        assertTrue("放弃未核实的重读必须重新标 stale", "v17" in repo.staleVnIds.value)
        assertEquals(1, remote.patchCalls.size)
    }

    @Test
    fun saveBusyReturnsToEditingWithoutMessage() {
        val remote = FakeRemote()
        val (repo, vm) = personalLoaded(remote)
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.patchHandler = { _, _ ->
            entered.complete(Unit)
            gate.await()
        }
        val scope = CoroutineScope(Dispatchers.Default)
        val external = scope.async { repo.patchAndReread("v17", FavoriteDraft(2, emptySet(), "9.0")) }
        awaitUntil("external write to start") { entered.isCompleted }

        vm.openEdit()
        val draft = FavoriteDraft(statusId = 2, otherIds = emptySet(), voteText = "9.5")
        vm.onDraftChanged(draft)
        vm.save()
        awaitUntil("busy handled") { vm.editState == EditState.Editing(draft) }

        assertEquals(EditState.Editing(draft), vm.editState)
        assertNull(vm.message)
        assertEquals("只允许那一次外部写入", 1, remote.patchCalls.size)

        gate.complete(Unit)
        runBlocking { external.await() }
        scope.cancel()
    }

    @Test
    fun saveStaleClosesAndDismissIgnoredWhileInFlight() {
        val remote = FakeRemote()
        val (repo, vm) = personalLoaded(remote)
        vm.openEdit()
        val draft = FavoriteDraft(statusId = 2, otherIds = emptySet(), voteText = "9.0")
        vm.onDraftChanged(draft)
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.patchHandler = { _, _ ->
            entered.complete(Unit)
            gate.await()
        }
        vm.save()
        awaitUntil("patch in flight") { entered.isCompleted }
        assertEquals(EditState.Saving(draft), vm.editState)

        vm.retryRead()
        vm.dismissEdit()
        assertEquals("Saving 期间关闭与重读都必须被忽略", EditState.Saving(draft), vm.editState)

        runBlocking { repo.clearAccount() }
        gate.complete(Unit)
        awaitUntil("stale save to close") { vm.editState == EditState.Closed }

        assertNull(vm.message)
        assertTrue(repo.baselines.value.isEmpty())
        assertEquals(0L, repo.writeVersion.value)
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertTrue(repo.mine.value.isEmpty())
        assertEquals(1, remote.patchCalls.size)
    }

    @Test
    fun dismissedRefreshFailedRejectsStaleReopenUntilReadOnlyRefreshRestoresEditing() {
        val remote = FakeRemote()
        val (repo, vm) = personalLoaded(remote)
        vm.openEdit()
        val edited = FavoriteDraft(statusId = 2, otherIds = emptySet(), voteText = "9.0")
        vm.onDraftChanged(edited)
        remote.baselineHandler = { _, _ -> throw VndbError.NetworkFailure(NetworkFailureKind.Timeout) }

        // save → WrittenUnverified：204 已确认但重读失败，进入 RefreshFailed。
        vm.save()
        awaitUntil("save unverified to reach RefreshFailed") { vm.editState is EditState.RefreshFailed }
        assertEquals(EditState.RefreshFailed(edited), vm.editState)
        assertEquals(1, remote.patchCalls.size)
        assertTrue("v17" in repo.staleVnIds.value)
        assertEquals(oldBaseline, repo.baselines.value["v17"])

        // 关闭 RefreshFailed：保留 stale 标记与旧 baseline。
        vm.dismissEdit()
        assertEquals(EditState.Closed, vm.editState)
        assertTrue("v17" in repo.staleVnIds.value)
        assertEquals(oldBaseline, repo.baselines.value["v17"])

        // 旧实现会基于旧 baseline 重新进入 Editing；正确行为是拒绝并提示先重新读取。
        vm.openEdit()
        assertEquals("个人状态已过期，请先重新读取", vm.message)
        assertEquals(EditState.Closed, vm.editState)

        // 被拒后即使模拟用户改草稿并保存，也不得发起第二次 PATCH。
        vm.onDraftChanged(FavoriteDraft(statusId = 2, otherIds = setOf(5), voteText = "9.5"))
        vm.save()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(EditState.Closed, vm.editState)
        assertEquals("拒绝后不得再 PATCH", 1, remote.patchCalls.size)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertTrue("v17" in repo.staleVnIds.value)

        // 只读刷新（loadPersonal → loadBaseline）成功：清 stale、换入服务端新 baseline。
        remote.baselineHandler = { _, _ -> refreshed }
        vm.loadPersonal()
        awaitUntil("read-only refresh clears stale") {
            !vm.loadingPersonal && "v17" !in repo.staleVnIds.value &&
                repo.baselines.value["v17"] == refreshed
        }
        assertNull(vm.labelsError)
        assertNull(vm.baselineError)
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals("只读刷新不发 PATCH", 1, remote.patchCalls.size)

        // 刷新后 openEdit 重新可用：草稿来自新 baseline（status=2, vote 9.0）。
        vm.openEdit()
        assertEquals(
            EditState.Editing(FavoriteDraft(statusId = 2, otherIds = emptySet(), voteText = "9.0")),
            vm.editState,
        )
        assertNull(vm.message)

        // 基于新 baseline 的编辑可正常保存提交。
        vm.onDraftChanged(FavoriteDraft(statusId = 2, otherIds = setOf(5), voteText = "9.5"))
        vm.save()
        awaitUntil("recovered save to commit") { vm.editState == EditState.Closed && vm.message == "已保存" }
        assertEquals("已保存", vm.message)
        assertEquals(2, remote.patchCalls.size)
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals("只读恢复一次、再次提交一次", 2L, repo.writeVersion.value)
    }
}
