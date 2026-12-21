package com.lwq.baoku.feature.vndb.domain

import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.VndbError

sealed interface EditState {
    data object Closed : EditState
    data class Editing(val draft: FavoriteDraft) : EditState
    data class Saving(val draft: FavoriteDraft) : EditState
    data class Failed(val draft: FavoriteDraft, val error: VndbError) : EditState
    data class AuthFailed(val draft: FavoriteDraft, val error: VndbError) : EditState
    data class Rereading(val draft: FavoriteDraft) : EditState
    data class RefreshFailed(val draft: FavoriteDraft) : EditState
    data class Succeeded(val baseline: ListBaseline) : EditState
}

sealed interface EditEvent {
    data class Start(val draft: FavoriteDraft) : EditEvent
    data class DraftChanged(val draft: FavoriteDraft) : EditEvent
    data object Save : EditEvent
    data object PatchAccepted : EditEvent
    data class PatchRejected(val error: VndbError) : EditEvent
    data class RereadSucceeded(val baseline: ListBaseline) : EditEvent
    data object RereadFailed : EditEvent
    data object RetryRead : EditEvent
    data object Dismiss : EditEvent
    data object ExitFinished : EditEvent
}

fun reduceEdit(state: EditState, event: EditEvent): EditState = when (event) {
    is EditEvent.Start ->
        if (state is EditState.Closed) EditState.Editing(event.draft) else state
    is EditEvent.DraftChanged -> when (state) {
        is EditState.Editing -> EditState.Editing(event.draft)
        is EditState.Failed -> EditState.Editing(event.draft)
        is EditState.AuthFailed -> EditState.Editing(event.draft)
        else -> state
    }
    EditEvent.Save -> when (state) {
        is EditState.Editing -> EditState.Saving(state.draft)
        is EditState.Failed -> EditState.Saving(state.draft)
        is EditState.AuthFailed -> EditState.Saving(state.draft)
        else -> state
    }
    EditEvent.PatchAccepted ->
        if (state is EditState.Saving) EditState.Rereading(state.draft) else state
    is EditEvent.PatchRejected -> if (state is EditState.Saving) {
        if (event.error is VndbError.Unauthorized || event.error is VndbError.Forbidden) {
            EditState.AuthFailed(state.draft, event.error)
        } else {
            EditState.Failed(state.draft, event.error)
        }
    } else {
        state
    }
    is EditEvent.RereadSucceeded ->
        if (state is EditState.Rereading || state is EditState.RefreshFailed) {
            EditState.Succeeded(event.baseline)
        } else {
            state
        }
    EditEvent.RereadFailed -> when (state) {
        is EditState.Rereading -> EditState.RefreshFailed(state.draft)
        is EditState.RefreshFailed -> EditState.RefreshFailed(state.draft)
        else -> state
    }
    EditEvent.RetryRead ->
        if (state is EditState.RefreshFailed) EditState.Rereading(state.draft) else state
    EditEvent.Dismiss -> when (state) {
        EditState.Closed, is EditState.Editing, is EditState.Failed, is EditState.AuthFailed,
        is EditState.RefreshFailed, is EditState.Succeeded -> EditState.Closed
        is EditState.Saving, is EditState.Rereading -> state
    }
    EditEvent.ExitFinished ->
        if (state is EditState.Succeeded) EditState.Closed else state
}
