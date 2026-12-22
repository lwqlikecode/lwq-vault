package com.lwq.baoku.feature.vndb.ui

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.AccountSnapshot
import com.lwq.baoku.feature.vndb.domain.VndbAccess
import org.junit.Assert.assertEquals
import org.junit.Test

class VndbUiTextTest {
    private fun logged(access: VndbAccess) = AccountSession.LoggedIn(
        AccountSnapshot(AuthInfo("u12345", "example_user", emptyList()), access),
        generation = 1,
    )

    @Test
    fun accountSummaryDistinguishesLoggedOutStoredAndLoggedIn() {
        assertEquals("未登录", accountLabel(AccountSession.LoggedOut, hasStoredToken = false))
        assertEquals("token 待验证", accountLabel(AccountSession.LoggedOut, hasStoredToken = true))
        assertEquals("example_user · 可读写", accountLabel(logged(VndbAccess(true, true)), true))
        assertEquals("example_user · 只读", accountLabel(logged(VndbAccess(true, false)), true))
        assertEquals("example_user · 无读取权限", accountLabel(logged(VndbAccess(false, false)), true))
        assertEquals("example_user · 无读取权限", accountLabel(logged(VndbAccess(false, true)), true))
    }

    @Test
    fun permissionLabelAndWriteGateAreExplicit() {
        assertEquals("可读可写", permissionLabel(VndbAccess(true, true)))
        assertEquals("只读", permissionLabel(VndbAccess(true, false)))
        assertEquals("无读取权限", permissionLabel(VndbAccess(false, false)))
        assertEquals("无读取权限", permissionLabel(VndbAccess(false, true)))
        assertEquals("token 缺少 listwrite 权限", editGateLabel(VndbAccess(true, false)))
        assertEquals("token 缺少 listread 权限", editGateLabel(VndbAccess(false, false)))
        assertEquals("token 缺少 listread 权限", editGateLabel(VndbAccess(false, true)))
        assertEquals("", editGateLabel(VndbAccess(true, true)))
    }
}
