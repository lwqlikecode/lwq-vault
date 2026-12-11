package com.lwq.baoku.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * [WebDavConfig.validated]: the only gate between a typed string and an HTTP request.
 *
 * The address is a *file*, not a server and not a collection: the client only speaks GET and PUT
 * to that one URL and never lists or creates a directory, so a host-only or trailing-slash address
 * would start "working" against a resource the app cannot actually sync with. Those cases are the
 * two that look most plausible to a user copying a URL out of a WebDAV client.
 */
class WebDavConfigValidationTest {

    @Test
    fun aFullFileUrlIsAcceptedAndTrimmed() {
        val config = WebDavConfig(
            url = "  https://dav.example.com/vault/tasks.json  ",
            username = "  vault-user  ",
            password = "vault-secret",
        )

        val validated = config.validated()

        assertEquals("https://dav.example.com/vault/tasks.json", validated.url)
        assertEquals("vault-user", validated.username)
        assertEquals("vault-secret", validated.password)
        assertEquals(SyncConflictStrategy.LastWriteWins, validated.conflictStrategy)
    }

    @Test
    fun aHostWithoutAFilePathIsRejected() {
        val message = rejectionOf("https://example.com")

        assertTrue(message, message.contains("完整的文件 URL"))
    }

    @Test
    fun aDirectoryAddressIsRejected() {
        val message = rejectionOf("https://example.com/dav/")

        assertTrue(message, message.contains("完整的文件 URL"))
    }

    @Test
    fun aPlainHttpAddressIsRejected() {
        val message = rejectionOf("http://example.com/dav/tasks.json")

        assertTrue(message, message.contains("HTTPS"))
    }

    @Test
    fun credentialsInsideTheUrlAreRejected() {
        val message = rejectionOf("https://user:secret@example.com/dav/tasks.json")

        assertTrue(message, message.contains("不要放进 URL"))
    }

    @Test
    fun queryStringsAndFragmentsAreRejected() {
        val withQuery = rejectionOf("https://example.com/dav/tasks.json?rev=1")
        val withFragment = rejectionOf("https://example.com/dav/tasks.json#top")

        assertTrue(withQuery, withQuery.contains("查询参数"))
        assertTrue(withFragment, withFragment.contains("查询参数"))
    }

    @Test
    fun anAddressWithoutAHostIsRejected() {
        val message = rejectionOf("https:///dav/tasks.json")

        assertTrue(message, message.contains("主机名"))
    }

    @Test
    fun textThatIsNotAUrlIsRejected() {
        val message = rejectionOf("not a url")

        assertTrue(message, message.contains("合法 URL"))
    }

    @Test
    fun theAccountAndPasswordAreRequired() {
        val noUser = try {
            WebDavConfig(url = "https://example.com/dav/tasks.json", username = " ", password = "p").validated()
            fail("expected a missing account to be rejected")
            ""
        } catch (error: IllegalArgumentException) {
            error.message.orEmpty()
        }
        val noPassword = try {
            WebDavConfig(url = "https://example.com/dav/tasks.json", username = "u", password = "").validated()
            fail("expected a missing password to be rejected")
            ""
        } catch (error: IllegalArgumentException) {
            error.message.orEmpty()
        }

        assertTrue(noUser, noUser.contains("账号"))
        assertTrue(noPassword, noPassword.contains("密码"))
    }

    private fun rejectionOf(url: String): String {
        try {
            WebDavConfig(url = url, username = "vault-user", password = "vault-secret").validated()
        } catch (error: IllegalArgumentException) {
            return error.message.orEmpty()
        }
        fail("expected the address to be rejected: $url")
        throw AssertionError("unreachable")
    }
}
