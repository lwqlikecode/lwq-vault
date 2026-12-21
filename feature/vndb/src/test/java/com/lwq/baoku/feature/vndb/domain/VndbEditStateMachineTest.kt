package com.lwq.baoku.feature.vndb.domain

import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.VndbError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbEditStateMachineTest {
    private val draft = FavoriteDraft(2, setOf(5), "8.5")
    private val baseline = ListBaseline("v17", 85, emptyList(), null, null)
    private val serverError: VndbError = VndbError.HttpFailure(500)

    private fun editing(): EditState = reduceEdit(EditState.Closed, EditEvent.Start(draft))

    @Test
    fun onlyEditingCanStartAndDraftChangesStayLocal() {
        assertEquals(EditState.Editing(draft), editing())
        assertEquals(EditState.Closed, reduceEdit(EditState.Closed, EditEvent.Save))

        val changed = draft.copy(statusId = 5)
        assertEquals(EditState.Editing(changed), reduceEdit(editing(), EditEvent.DraftChanged(changed)))
        val failed = EditState.Failed(draft, serverError)
        assertEquals(EditState.Editing(changed), reduceEdit(failed, EditEvent.DraftChanged(changed)))
        val authFailed = EditState.AuthFailed(draft, VndbError.Unauthorized)
        assertEquals(EditState.Editing(changed), reduceEdit(authFailed, EditEvent.DraftChanged(changed)))

        val nonClosedStates = listOf<EditState>(
            EditState.Saving(draft),
            EditState.Rereading(draft),
            EditState.RefreshFailed(draft),
            EditState.Succeeded(baseline),
        )
        nonClosedStates.forEach { state ->
            assertEquals(state, reduceEdit(state, EditEvent.Start(changed)))
        }
        (nonClosedStates + EditState.Closed).forEach { state ->
            assertEquals(state, reduceEdit(state, EditEvent.DraftChanged(changed)))
        }
    }

    @Test
    fun savingAndRereadingBlockSecondSaveAndDismiss() {
        val saving = reduceEdit(editing(), EditEvent.Save)
        assertTrue(saving is EditState.Saving)
        assertEquals(saving, reduceEdit(saving, EditEvent.Save))
        assertEquals(saving, reduceEdit(saving, EditEvent.Dismiss))

        val rereading = reduceEdit(saving, EditEvent.PatchAccepted)
        assertTrue(rereading is EditState.Rereading)
        assertEquals(rereading, reduceEdit(rereading, EditEvent.Save))
        assertEquals(rereading, reduceEdit(rereading, EditEvent.Dismiss))

        val nonSavingStates = listOf<EditState>(
            EditState.Closed,
            editing(),
            EditState.Failed(draft, serverError),
            EditState.AuthFailed(draft, VndbError.Unauthorized),
            EditState.Rereading(draft),
            EditState.RefreshFailed(draft),
            EditState.Succeeded(baseline),
        )
        nonSavingStates.forEach { state ->
            assertEquals(state, reduceEdit(state, EditEvent.PatchAccepted))
            assertEquals(state, reduceEdit(state, EditEvent.PatchRejected(serverError)))
        }
    }

    @Test
    fun successRequiresAcceptedPatchThenBaseline() {
        val saving = reduceEdit(editing(), EditEvent.Save)
        val rereading = reduceEdit(saving, EditEvent.PatchAccepted)
        val succeeded = reduceEdit(rereading, EditEvent.RereadSucceeded(baseline))
        assertTrue(succeeded is EditState.Succeeded)
        assertEquals(EditState.Succeeded(baseline), succeeded)
        assertEquals(EditState.Closed, reduceEdit(succeeded, EditEvent.ExitFinished))
        assertEquals(saving, reduceEdit(saving, EditEvent.RereadSucceeded(baseline)))
        assertEquals(editing(), reduceEdit(editing(), EditEvent.RereadSucceeded(baseline)))
        assertEquals(succeeded, reduceEdit(succeeded, EditEvent.Save))
    }

    @Test
    fun failuresPreserveDraftAndAuthFailureIsDistinct() {
        val saving = reduceEdit(editing(), EditEvent.Save)
        val failed = reduceEdit(saving, EditEvent.PatchRejected(serverError))
        assertEquals(EditState.Failed(draft, serverError), failed)
        assertTrue(failed is EditState.Failed)
        assertEquals(EditState.Saving(draft), reduceEdit(failed, EditEvent.Save))

        val unauthorized = reduceEdit(saving, EditEvent.PatchRejected(VndbError.Unauthorized))
        assertEquals(EditState.AuthFailed(draft, VndbError.Unauthorized), unauthorized)
        assertTrue(unauthorized is EditState.AuthFailed)
        assertEquals(EditState.Saving(draft), reduceEdit(unauthorized, EditEvent.Save))
        val forbiddenError = VndbError.Forbidden
        val forbidden = reduceEdit(saving, EditEvent.PatchRejected(forbiddenError))
        assertEquals(EditState.AuthFailed(draft, forbiddenError), forbidden)
        assertEquals(EditState.Saving(draft), reduceEdit(forbidden, EditEvent.Save))
        assertEquals(EditState.Closed, reduceEdit(unauthorized, EditEvent.Dismiss))
        assertEquals(EditState.Closed, reduceEdit(failed, EditEvent.Dismiss))

        val rereading = reduceEdit(saving, EditEvent.PatchAccepted)
        val refreshFailed = reduceEdit(rereading, EditEvent.RereadFailed)
        assertTrue(refreshFailed is EditState.RefreshFailed)
        assertEquals(EditState.RefreshFailed(draft), refreshFailed)
        assertEquals(refreshFailed, reduceEdit(refreshFailed, EditEvent.Save))
        assertEquals(EditState.Rereading(draft), reduceEdit(refreshFailed, EditEvent.RetryRead))
        assertEquals(EditState.Closed, reduceEdit(refreshFailed, EditEvent.Dismiss))
        assertEquals(saving, reduceEdit(saving, EditEvent.RereadFailed))

        listOf<EditState>(
            EditState.Closed,
            editing(),
            saving,
            failed,
            EditState.AuthFailed(draft, VndbError.Unauthorized),
            EditState.Succeeded(baseline),
            rereading,
        ).forEach { state ->
            assertEquals(state, reduceEdit(state, EditEvent.RetryRead))
        }
    }

    @Test
    fun closingFromEditingDiscardsDraftAndRefreshRetryCanSucceed() {
        assertEquals(EditState.Closed, reduceEdit(editing(), EditEvent.Dismiss))
        assertEquals(EditState.Closed, reduceEdit(EditState.Closed, EditEvent.Dismiss))
        assertEquals(EditState.Closed, reduceEdit(EditState.Succeeded(baseline), EditEvent.Dismiss))

        val saving = reduceEdit(editing(), EditEvent.Save)
        val rereading = reduceEdit(saving, EditEvent.PatchAccepted)
        val refreshFailed = reduceEdit(rereading, EditEvent.RereadFailed)
        assertEquals(
            EditState.Succeeded(baseline),
            reduceEdit(refreshFailed, EditEvent.RereadSucceeded(baseline)),
        )
        val retry = reduceEdit(refreshFailed, EditEvent.RetryRead)
        assertEquals(EditState.Rereading(draft), retry)
        assertEquals(EditState.Succeeded(baseline), reduceEdit(retry, EditEvent.RereadSucceeded(baseline)))

        listOf<EditState>(
            EditState.Closed,
            editing(),
            saving,
            EditState.Failed(draft, serverError),
            EditState.AuthFailed(draft, VndbError.Unauthorized),
            rereading,
            refreshFailed,
        ).forEach { state ->
            assertEquals(state, reduceEdit(state, EditEvent.ExitFinished))
        }
    }
}
