package de.nereide.ablage.work

import de.nereide.ablage.data.FakeDataStore
import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.git.PushOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushCycleTest {

    private val remote = "ssh://git@example.org/u/ablage-dokumente.git"
    private val settings = SettingsRepository(FakeDataStore())
    private val events = RecordingPushEvents()

    private suspend fun configure() {
        settings.setRemoteUrl(remote)
        settings.pinHostKey("SHA256:abc")
    }

    private fun cycle(
        pending: FakePendingItems,
        push: (String, String) -> PushOutcome,
    ) = PushCycle(pending, push, events, settings, now = { 1_700_000_000_000 })

    @Test
    fun `each pushed item is notified, forgotten and pruned once`() = runTest {
        configure()
        val pending = FakePendingItems(
            mapOf(
                "20260822T080000Z-0001" to "ablage: 20260822T080000Z-0001 a link",
                "20260822T080100Z-0002" to "ablage: 20260822T080100Z-0002 a photo",
            )
        )
        val pushedTo = mutableListOf<String>()

        val result = cycle(pending) { url, id ->
            assertEquals(remote, url)
            pushedTo += id
            PushOutcome.Pushed
        }.run()

        assertEquals(listOf("20260822T080000Z-0001", "20260822T080100Z-0002"), pushedTo)
        assertEquals(pushedTo, pending.forgotten)
        assertEquals("pruned once for the whole cycle, not once per item", 1, pending.prunes)
        assertEquals(2, events.pushed.size)
        assertEquals("ablage: 20260822T080000Z-0001 a link", events.pushed.first().second)
        assertEquals(listOf(0), events.pendingCounts)
        assertEquals(CycleResult(pushed = 2, failed = 0, remaining = 0, blocked = null), result)
        assertEquals(1_700_000_000_000, settings.current().lastPushAt)
        assertFalse("a clean cycle records no host-key block", settings.current().hostKeyChanged)
    }

    @Test
    fun `a sha already on the remote counts as success`() = runTest {
        configure()
        val pending = FakePendingItems(mapOf("20260822T080000Z-0001" to "ablage: x"))

        val result = cycle(pending) { _, _ -> PushOutcome.AlreadyThere }.run()

        assertEquals(listOf("20260822T080000Z-0001"), pending.forgotten)
        assertEquals(1, events.pushed.size)
        assertTrue(events.failed.isEmpty())
        assertEquals(0, result.remaining)
    }

    @Test
    fun `a rejected item is kept, notified, and does not stop the others`() = runTest {
        configure()
        val pending = FakePendingItems(
            mapOf(
                "20260822T080000Z-0001" to "ablage: one",
                "20260822T080100Z-0002" to "ablage: two",
            )
        )
        val error = SyncError(SyncErrorCode.REMOTE_REJECTED, "pre-receive hook declined")

        val result = cycle(pending) { _, id ->
            if (id.endsWith("0001")) PushOutcome.Rejected(error) else PushOutcome.Pushed
        }.run()

        assertEquals(listOf("20260822T080100Z-0002"), pending.forgotten)
        assertEquals(listOf("20260822T080000Z-0001" to error), events.failed)
        assertEquals(CycleResult(pushed = 1, failed = 1, remaining = 1, blocked = null), result)
        assertEquals(listOf(1), events.pendingCounts)
    }

    @Test
    fun `a changed host key blocks the rest of the queue immediately`() = runTest {
        configure()
        val pending = FakePendingItems(
            mapOf(
                "20260822T080000Z-0001" to "ablage: one",
                "20260822T080100Z-0002" to "ablage: two",
            )
        )
        val mismatch = SyncError(SyncErrorCode.HOST_KEY_MISMATCH, "expected SHA256:a, got SHA256:b")
        var attempts = 0

        val result = cycle(pending) { _, _ ->
            attempts++
            PushOutcome.Rejected(mismatch)
        }.run()

        assertEquals("must stop after the first item", 1, attempts)
        assertEquals(listOf("20260822T080000Z-0001" to mismatch), events.failed)
        assertEquals(mismatch, result.blocked)
        assertEquals(2, result.remaining)
        assertTrue(pending.forgotten.isEmpty())
        assertEquals("nothing was forgotten, so nothing is pruned", 0, pending.prunes)
        assertTrue(
            "the block must be persisted, or Setup never learns of it",
            settings.current().hostKeyChanged,
        )
    }

    @Test
    fun `a refused key blocks the rest of the queue without touching the host key`() = runTest {
        configure()
        val pending = FakePendingItems(
            mapOf(
                "20260822T080000Z-0001" to "ablage: one",
                "20260822T080100Z-0002" to "ablage: two",
            )
        )
        val refused = SyncError(SyncErrorCode.AUTH_FAILED, "Auth fail")
        var attempts = 0

        val result = cycle(pending) { _, _ ->
            attempts++
            PushOutcome.Rejected(refused)
        }.run()

        assertEquals("must stop after the first item", 1, attempts)
        assertEquals(listOf("20260822T080000Z-0001" to refused), events.failed)
        assertEquals(refused, result.blocked)
        assertEquals(2, result.remaining)
        assertTrue(pending.forgotten.isEmpty())
        assertEquals("nothing was forgotten, so nothing is pruned", 0, pending.prunes)
        assertFalse(
            "the host key is not in question; recording a block would offer the wrong remedy",
            settings.current().hostKeyChanged,
        )
    }

    @Test
    fun `a successful push lifts a host-key block left by an earlier cycle`() = runTest {
        configure()
        settings.setHostKeyChanged(true)
        val pending = FakePendingItems(mapOf("20260822T080000Z-0001" to "ablage: one"))

        val result = cycle(pending) { _, _ -> PushOutcome.Pushed }.run()

        assertEquals(listOf("20260822T080000Z-0001"), pending.forgotten)
        assertFalse(
            "the persisted block must not outlive the condition it describes",
            settings.current().hostKeyChanged,
        )
        assertNull(result.blocked)
    }

    @Test
    fun `an unconfigured app keeps the items and asks for setup exactly once`() = runTest {
        val pending = FakePendingItems(mapOf("20260822T080000Z-0001" to "ablage: one"))
        var attempts = 0

        val result = cycle(pending) { _, _ -> attempts++; PushOutcome.Pushed }.run()

        assertEquals("nothing may be pushed before setup", 0, attempts)
        assertEquals(listOf(1), events.setupRequired)
        assertEquals(SyncErrorCode.NOT_CONFIGURED, result.blocked?.code)
        assertEquals(1, result.remaining)
        assertNull(settings.current().lastPushAt)
        assertFalse("not configured is not a host-key change", settings.current().hostKeyChanged)
    }

    @Test
    fun `a remote without a trusted host key still counts as unconfigured`() = runTest {
        settings.setRemoteUrl(remote)
        val pending = FakePendingItems(mapOf("20260822T080000Z-0001" to "ablage: one"))

        val result = cycle(pending) { _, _ -> PushOutcome.Pushed }.run()

        assertEquals(listOf(1), events.setupRequired)
        assertEquals(SyncErrorCode.NOT_CONFIGURED, result.blocked?.code)
    }

    @Test
    fun `an empty queue clears the pending indicator and touches nothing else`() = runTest {
        configure()
        val pending = FakePendingItems()

        val result = cycle(pending) { _, _ -> error("must not push") }.run()

        assertEquals(listOf(0), events.pendingCounts)
        assertTrue(events.setupRequired.isEmpty())
        assertEquals(CycleResult(pushed = 0, failed = 0, remaining = 0, blocked = null), result)
    }
}
