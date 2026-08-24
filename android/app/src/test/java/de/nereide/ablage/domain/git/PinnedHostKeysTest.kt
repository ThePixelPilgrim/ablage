package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncErrorCode
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator

class PinnedHostKeysTest {

    private val serverKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public
    private val fingerprint: String = KeyUtils.getFingerPrint(BuiltinDigests.sha256, serverKey)

    private fun accept() = PinnedHostKeys.accept("code.nereide.de:22", null, serverKey, null, null)

    @Test
    fun `an unpinned host is refused unless we are deliberately learning its key`() {
        PinnedHostKeys.expect(pinned = null, trustOnFirstUse = false)
        assertFalse(accept())
        assertEquals(SyncErrorCode.NOT_CONFIGURED, PinnedHostKeys.rejection()?.code)
        assertEquals(fingerprint, PinnedHostKeys.observed())
    }

    @Test
    fun `first use captures the fingerprint when we asked to learn it`() {
        PinnedHostKeys.expect(pinned = null, trustOnFirstUse = true)
        assertTrue(accept())
        assertNull(PinnedHostKeys.rejection())
        assertEquals(fingerprint, PinnedHostKeys.observed())
    }

    @Test
    fun `the pinned key is accepted`() {
        PinnedHostKeys.expect(pinned = fingerprint, trustOnFirstUse = false)
        assertTrue(accept())
        assertNull(PinnedHostKeys.rejection())
    }

    @Test
    fun `a changed key is refused and named, even while learning`() {
        PinnedHostKeys.expect(pinned = "SHA256:somethingelse", trustOnFirstUse = true)
        assertFalse(accept())
        val rejection = PinnedHostKeys.rejection()
        assertEquals(SyncErrorCode.HOST_KEY_MISMATCH, rejection?.code)
        assertEquals("expected SHA256:somethingelse, got $fingerprint", rejection?.detail)
    }

    @Test
    fun `expect clears what the previous connection observed`() {
        PinnedHostKeys.expect(pinned = null, trustOnFirstUse = false)
        accept()
        PinnedHostKeys.expect(pinned = fingerprint, trustOnFirstUse = false)
        assertNull(PinnedHostKeys.observed())
        assertNull(PinnedHostKeys.rejection())
    }
}
