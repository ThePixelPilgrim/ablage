package de.nereide.ablage.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpikeRemoteMigrationTest {

    private val spikeRemote = "ssh://git@code.nereide.de/ThePixelPilgrim/ablage-dokumente.git"

    @Test
    fun `an upgrade from the spike keeps the remote the user had configured`() = runTest {
        val settings = SettingsRepository(FakeDataStore())
        val store = FakeSpikeStore(spikeRemote)

        SpikeRemoteMigration.run(store, settings)

        assertEquals(spikeRemote, settings.current().remoteUrl)
        assertTrue("the spike store is dead once it has been read", store.discarded)
    }

    @Test
    fun `a remote already in DataStore is never overwritten`() = runTest {
        val settings = SettingsRepository(FakeDataStore())
        settings.setRemoteUrl("ssh://git@example.org/u/r.git")
        val store = FakeSpikeStore(spikeRemote)

        SpikeRemoteMigration.run(store, settings)

        assertEquals("ssh://git@example.org/u/r.git", settings.current().remoteUrl)
        assertTrue("the file goes either way", store.discarded)
    }

    @Test
    fun `a blank or absent spike remote migrates nothing`() = runTest {
        val settings = SettingsRepository(FakeDataStore())

        SpikeRemoteMigration.run(FakeSpikeStore(null), settings)
        assertNull(settings.current().remoteUrl)

        SpikeRemoteMigration.run(FakeSpikeStore("   "), settings)
        assertNull(settings.current().remoteUrl)
    }

    @Test
    fun `the migration runs once - a discarded store has nothing left to give`() = runTest {
        val settings = SettingsRepository(FakeDataStore())
        val store = FakeSpikeStore(spikeRemote)

        SpikeRemoteMigration.run(store, settings)
        // The user clears the remote afterwards; the spike file is gone, so the
        // next launch must not put it back.
        settings.setRemoteUrl(null)
        SpikeRemoteMigration.run(store, settings)

        assertNull("nothing may resurrect a remote the user removed", settings.current().remoteUrl)
    }

    @Test
    fun `the read happens before the discard`() = runTest {
        val store = object : SpikeRemoteStore {
            var discarded = false
            override fun remote(): String? {
                assertFalse("reading a discarded file would find nothing", discarded)
                return spikeRemote
            }

            override fun discard() {
                discarded = true
            }
        }

        SpikeRemoteMigration.run(store, SettingsRepository(FakeDataStore()))

        assertTrue(store.discarded)
    }

    private class FakeSpikeStore(private var value: String?) : SpikeRemoteStore {
        var discarded = false
        override fun remote(): String? = value
        override fun discard() {
            discarded = true
            value = null
        }
    }
}
