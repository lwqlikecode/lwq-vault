package com.lwq.baoku.feature.vndb.ui

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.AccountSnapshot
import com.lwq.baoku.feature.vndb.domain.VndbAccess
import org.junit.Assert.assertEquals
import org.junit.Test

class VndbUiTextTest {
    private fun loggedIn(access: VndbAccess): AccountSession.LoggedIn =
        AccountSession.LoggedIn(
            account = AccountSnapshot(
                auth = AuthInfo(id = "u1", username = "example_user", permissions = emptyList()),
                access = access,
            ),
            generation = 1L,
        )

    @Test
    fun accountSummaryDistinguishesLoggedOutStoredAndLoggedIn() {
        assertEquals("未登录", accountLabel(AccountSession.LoggedOut, hasStoredToken = false))
        assertEquals("token 待验证", accountLabel(AccountSession.LoggedOut, hasStoredToken = true))
        assertEquals("example_user · 可读写", accountLabel(loggedIn(VndbAccess(true, true)), hasStoredToken = true))
        assertEquals("example_user · 只读", accountLabel(loggedIn(VndbAccess(true, false)), hasStoredToken = true))
        assertEquals("example_user · 无读取权限", accountLabel(loggedIn(VndbAccess(false, false)), hasStoredToken = true))
    }

    @Test
    fun permissionLabelAndWriteGateAreExplicit() {
        assertEquals("可读可写", permissionLabel(canRead = true, canWrite = true))
        assertEquals("只读", permissionLabel(canRead = true, canWrite = false))
        assertEquals("无读取权限", permissionLabel(canRead = false, canWrite = false))
        assertEquals("token 缺少 listwrite 权限", editGateLabel(canRead = true, canWrite = false))
        assertEquals("token 缺少 listread 权限", editGateLabel(canRead = false, canWrite = false))
        assertEquals("", editGateLabel(canRead = true, canWrite = true))
    }
}
