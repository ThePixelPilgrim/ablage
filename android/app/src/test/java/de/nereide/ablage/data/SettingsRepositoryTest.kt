package de.nereide.ablage.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRepositoryTest {

    private val settings = SettingsRepository(FakeDataStore())

    @Test
    fun `a fresh install has no remote, no pinned key and the default threshold`() = runTest {
        val current = settings.current()
        assertNull(current.remoteUrl)
        assertNull(current.pinnedHostKey)
        assertNull(current.verifiedAt)
        assertNull(current.lastPushAt)
        assertEquals(25L * 1024 * 1024, current.sizeWarnBytes)
        assertFalse(current.hostKeyChanged)
        assertFalse(current.isConfigured)
    }

    @Test
    fun `a remote alone is not configured — the host key must be trusted too`() = runTest {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/ablage-dokumente.git")
        assertFalse(settings.current().isConfigured)

        settings.pinHostKey("SHA256:abc")
        assertTrue(settings.current().isConfigured)
    }

    @Test
    fun `every field round-trips`() = runTest {
        settings.setRemoteUrl("ssh://git@example.org/u/r.git")
        settings.setSizeWarnBytes(1_000_000)
        settings.pinHostKey("SHA256:abc")
        settings.setVerifiedAt(1_700_000_000_000)
        settings.setLastPushAt(1_700_000_001_000)

        val current = settings.settings.first()
        assertEquals("ssh://git@example.org/u/r.git", current.remoteUrl)
        assertEquals(1_000_000L, current.sizeWarnBytes)
        assertEquals("SHA256:abc", current.pinnedHostKey)
        assertEquals(1_700_000_000_000, current.verifiedAt)
        assertEquals(1_700_000_001_000, current.lastPushAt)
    }

    @Test
    fun `clearing the host key also clears the verification, so Setup cannot lie`() = runTest {
        settings.pinHostKey("SHA256:abc")
        settings.setVerifiedAt(1_700_000_000_000)

        settings.clearHostKey()

        assertNull(settings.current().pinnedHostKey)
        assertNull(settings.current().verifiedAt)
    }

    @Test
    fun `a host key change is remembered until a key is trusted or dropped`() = runTest {
        settings.pinHostKey("SHA256:abc")
        settings.setHostKeyChanged(true)
        assertTrue("a background push found a different key", settings.current().hostKeyChanged)

        settings.clearHostKey()
        assertFalse("dropping the pin ends the block", settings.current().hostKeyChanged)

        settings.pinHostKey("SHA256:abc")
        settings.setHostKeyChanged(true)
        settings.pinHostKey("SHA256:new")
        assertFalse("trusting the new key ends the block", settings.current().hostKeyChanged)
    }

    @Test
    fun `a blank remote url is stored as no remote at all`() = runTest {
        settings.setRemoteUrl("ssh://git@example.org/u/r.git")
        settings.setRemoteUrl("   ")
        assertNull(settings.current().remoteUrl)
    }

    @Test
    fun `a loss is remembered until it is dismissed`() = runTest {
        assertEquals(emptySet<String>(), settings.current().lostIds)

        settings.recordLoss(listOf("20260822T080000Z-0001"))
        settings.recordLoss(listOf("20260822T090000Z-0002", "20260822T080000Z-0001"))

        assertEquals(
            setOf("20260822T080000Z-0001", "20260822T090000Z-0002"),
            settings.current().lostIds,
        )

        settings.clearLoss()

        assertEquals(emptySet<String>(), settings.current().lostIds)
    }
}
