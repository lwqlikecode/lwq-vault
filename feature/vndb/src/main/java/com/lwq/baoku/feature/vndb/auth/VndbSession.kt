package com.lwq.baoku.feature.vndb.auth

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.domain.VndbAccess
import com.lwq.baoku.feature.vndb.domain.access
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class AccountSnapshot(val auth: AuthInfo, val access: VndbAccess)

sealed interface AccountSession {
    data object LoggedOut : AccountSession
    data class LoggedIn(val account: AccountSnapshot, val generation: Long) : AccountSession
}

class VndbSessionStore {
    private val _session = MutableStateFlow<AccountSession>(AccountSession.LoggedOut)
    val session: StateFlow<AccountSession> = _session
    private var generation = 0L

    @Synchronized
    fun currentGeneration(): Long = generation

    @Synchronized
    fun establish(auth: AuthInfo): AccountSnapshot {
        generation += 1
        val account = AccountSnapshot(auth = auth, access = auth.access())
        _session.value = AccountSession.LoggedIn(account, generation)
        return account
    }

    @Synchronized
    fun clear() {
        generation += 1
        _session.value = AccountSession.LoggedOut
    }
}
