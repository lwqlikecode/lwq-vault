package com.lwq.baoku.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the WebDAV page says about an installation id that never reached the disk.
 *
 * `WebDavSettingsStore.deviceId` is minted in memory when the write cannot land, and the store
 * marks that honestly with `deviceIdPersisted = false`. The page is the only place that fact can
 * reach a human, and both ways it can be wrong are silent afterwards:
 * - keeping quiet leaves the user with a device that changes identity on every restart, which
 *   only shows up as the other machine seeing a new device in the shared file;
 * - claiming the temporary uuid is the saved identity makes the page lie about durability, and
 *   nothing downstream can tell - the sync still succeeds.
 *
 * So the flag-to-copy mapping is pinned here as a pure function. The composable itself needs a
 * Compose runtime this module does not have in unit tests, and the bridge that reads the store is
 * asserted through [installationIdPersisted], whose two lambdas stand in for the store's getter
 * and flag: the ordering there is the part that regresses silently.
 */
class TemporaryDeviceIdNoticeContractTest {

    @Test
    fun theBridgeResolvesTheIdBeforeItReadsTheFlag() {
        val reads = mutableListOf<String>()

        val persisted = installationIdPersisted(
            readDeviceId = {
                reads += "deviceId"
                "a-stable-uuid"
            },
            readFlag = {
                reads += "deviceIdPersisted"
                true
            },
        )

        // Reading the flag first would report "not on disk" for an id that was never resolved -
        // every launch would warn about a temporary id, on every device.
        assertEquals(listOf("deviceId", "deviceIdPersisted"), reads)
        assertTrue(persisted)
    }

    @Test
    fun theBridgeReportsWhatTheFlagSaysAfterTheRead() {
        // The bridge must not "help": a temporary id has to come back false so the page can warn,
        // and a durable one true so it stays quiet. Folded into one assertion because a bridge
        // that hardcodes either answer is the failure being guarded against.
        assertFalse(
            installationIdPersisted(readDeviceId = { "temporary" }, readFlag = { false }),
        )
        assertTrue(
            installationIdPersisted(readDeviceId = { "on-disk" }, readFlag = { true }),
        )
    }

    @Test
    fun aDurableIdRaisesNoNotice() {
        // The ordinary case, and the regression that matters most: a page that warns on every
        // launch about a perfectly persisted id trains the user to ignore the hint that counts.
        assertNull(temporaryDeviceIdNotice(deviceIdPersisted = true))
    }

    @Test
    fun aTemporaryIdIsCalledTemporary() {
        val notice = requireNotNull(temporaryDeviceIdNotice(deviceIdPersisted = false))

        // The word itself is the contract: the page may not describe a per-process uuid with any
        // phrasing that reads as durable.
        assertTrue("临时标识必须被这样称呼: ${notice.headline}", notice.headline.contains("临时标识"))
        assertFalse("不能把临时标识说成已保存: ${notice.headline}", notice.headline.contains("已保存"))
    }

    @Test
    fun theCostOfATemporaryIdIsSpelledOut() {
        val notice = requireNotNull(temporaryDeviceIdNotice(deviceIdPersisted = false))

        // A restart mints a different uuid, and that is what the other side of the file sees.
        // Both halves are stated because either one alone misleads: "临时" without the restart
        // sounds like cosmetic wording, and the restart without the other device sounds harmless.
        assertTrue("要说清重启就换: ${notice.headline}", notice.headline.contains("重启"))
        assertTrue("要说清云端会当成另一台设备: ${notice.headline}", notice.headline.contains("另一台设备"))
    }

    @Test
    fun theNoticeSaysHowTheStateEnds() {
        val notice = requireNotNull(temporaryDeviceIdNotice(deviceIdPersisted = false))

        // The store retries the write on every read, so the detail has to name the one action
        // that actually retries it (re-entering the page) instead of leaving the user with an
        // error they cannot act on. The sync staying usable is the other half: a warning that
        // does not say "还是能用" reads as "这个功能坏了".
        assertTrue("要说明怎么恢复: ${notice.detail}", notice.detail.contains("重新进入这一页"))
        assertTrue("要说明同步仍可用: ${notice.detail}", notice.detail.contains("同步"))
    }

    @Test
    fun neitherLineQuotesTheUuid() {
        val notice = requireNotNull(temporaryDeviceIdNotice(deviceIdPersisted = false))
        val uuidShaped = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-")

        // The page has no identifier to print: the function is not given one. This pins the
        // consequence - a future change that threads the id in and shows it "for support" would
        // put a throwaway uuid next to durable settings, which is exactly the confusion the
        // hint exists to prevent.
        assertFalse(notice.headline, uuidShaped.containsMatchIn(notice.headline))
        assertFalse(notice.detail, uuidShaped.containsMatchIn(notice.detail))
    }

    @Test
    fun theTwoLinesAreNotEmpty() {
        // A blank line renders as a spacer and the hint silently disappears while the page still
        // believes it warned.
        val notice = requireNotNull(temporaryDeviceIdNotice(deviceIdPersisted = false))

        assertTrue(notice.headline.isNotBlank())
        assertTrue(notice.detail.isNotBlank())
        assertTrue("两行是两件事，不该是同一句", notice.headline != notice.detail)
    }
}
