package de.nereide.ablage.ui.setup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import de.nereide.ablage.data.FakeDataStore
import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.git.ProbeResult
import de.nereide.ablage.domain.ssh.SshKeyStore
import de.nereide.ablage.work.FakePendingItems
import de.nereide.ablage.work.PushRunState
import de.nereide.ablage.work.PushStatusSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SetupViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val settings = SettingsRepository(FakeDataStore())
    private val pending = FakePendingItems(mapOf("20260822T080000Z-0001" to "ablage: one"))
    private val runState = MutableStateFlow<PushRunState>(PushRunState.Idle)
    private val status = object : PushStatusSource {
        override val state = runState
    }
    private var probeResult: ProbeResult = ProbeResult.FirstUse("SHA256:abc")
    private val probedWith = mutableListOf<Pair<String, String?>>()

    /** Set to hold the probe mid-flight, so the in-progress state can be observed. */
    private var probeGate: CompletableDeferred<Unit>? = null
    private var pushRequests = 0

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(
        settings: SettingsRepository = this.settings,
        keys: SshKeyStore = FakeSshKeyStore(),
    ) = SetupViewModel(
        settings = settings,
        keys = keys,
        openPending = { pending },
        pushStatus = status,
        probe = { url, pinned -> probedWith += url to pinned; probeGate?.await(); probeResult },
        requestPush = { pushRequests++ },
        io = dispatcher,
    )

    @Test
    fun `the card shows the queue, the key and the default threshold`() = runTest(dispatcher) {
        val model = viewModel()
        val state = model.state.value
        assertEquals(1, state.pendingCount)
        assertEquals("ssh-ed25519 AAAAfake ablage@test", state.publicKey)
        assertEquals(25L * 1024 * 1024, state.sizeWarnBytes)
        assertEquals(SyncErrorCode.NOT_CONFIGURED, state.blocked?.code)
    }

    @Test
    fun `the count follows the queue when the screen is resumed`() = runTest(dispatcher) {
        val model = viewModel()
        pending.forget("20260822T080000Z-0001")
        assertEquals("stale until refreshed", 1, model.state.value.pendingCount)

        model.refresh()

        assertEquals(0, model.state.value.pendingCount)
    }

    @Test
    fun `Push now is offered only when there is something to push and nothing running`() =
        runTest(dispatcher) {
            val model = viewModel()
            assertTrue(model.state.value.canPushNow)

            runState.value = PushRunState.Pushing("20260822T080000Z-0001")
            assertFalse(model.state.value.canPushNow)
            assertEquals(PushRunState.Pushing("20260822T080000Z-0001"), model.state.value.pushState)

            runState.value = PushRunState.Idle
            model.pushNow()
            assertEquals(1, pushRequests)
        }

    @Test
    fun `an empty queue offers nothing to push`() = runTest(dispatcher) {
        pending.forget("20260822T080000Z-0001")
        val model = viewModel()
        assertEquals(0, model.state.value.pendingCount)
        assertFalse(model.state.value.canPushNow)
    }

    @Test
    fun `verifying an unknown host asks the user to confirm the fingerprint`() = runTest(dispatcher) {
        val model = viewModel()
        model.onRemoteUrlChange("ssh://git@code.nereide.de/u/r.git")

        model.verify()

        assertEquals(listOf("ssh://git@code.nereide.de/u/r.git" to null), probedWith)
        assertEquals("SHA256:abc", model.state.value.confirmFingerprint)
        assertNull("nothing is pinned until the user says so", settings.current().pinnedHostKey)
    }

    @Test
    fun `confirming pins the key and records the verification`() = runTest(dispatcher) {
        val model = viewModel()
        model.onRemoteUrlChange("ssh://git@code.nereide.de/u/r.git")
        model.verify()

        model.confirmHostKey()

        assertEquals("SHA256:abc", settings.current().pinnedHostKey)
        assertTrue(model.state.value.verification is Verification.Verified)
        assertNull(model.state.value.confirmFingerprint)
        assertNull("nothing blocks pushing now", model.state.value.blocked)
        assertTrue(
            "the first Verify on a new remote ends here and owes the user an answer too",
            model.state.value.verifySucceeded,
        )
    }

    @Test
    fun `dismissing the dialog pins nothing`() = runTest(dispatcher) {
        val model = viewModel()
        model.onRemoteUrlChange("ssh://git@code.nereide.de/u/r.git")
        model.verify()

        model.dismissHostKey()

        assertNull(settings.current().pinnedHostKey)
        assertNull(model.state.value.confirmFingerprint)
    }

    @Test
    fun `a changed host key is reported as such and blocks pushing`() = runTest(dispatcher) {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        settings.pinHostKey("SHA256:old")
        probeResult = ProbeResult.Failed(
            de.nereide.ablage.domain.SyncError(SyncErrorCode.HOST_KEY_MISMATCH, "expected SHA256:old, got SHA256:new"),
            "SHA256:new",
        )
        val model = viewModel()

        model.verify()

        assertEquals(Verification.HostKeyChanged, model.state.value.verification)
        assertEquals(SyncErrorCode.HOST_KEY_MISMATCH, model.state.value.blocked?.code)
        assertTrue("the block must outlive this screen", settings.current().hostKeyChanged)
    }

    @Test
    fun `a host key change found by a background push is on the card before any Verify`() =
        runTest(dispatcher) {
            settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
            settings.pinHostKey("SHA256:old")
            settings.setHostKeyChanged(true)

            val model = viewModel()

            assertEquals(Verification.HostKeyChanged, model.state.value.verification)
            assertEquals(SyncErrorCode.HOST_KEY_MISMATCH, model.state.value.blocked?.code)
            assertTrue("nothing was probed; this came out of settings", probedWith.isEmpty())
        }

    @Test
    fun `re-trusting drops the old key and probes again for confirmation`() = runTest(dispatcher) {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        settings.pinHostKey("SHA256:old")
        val model = viewModel()
        probeResult = ProbeResult.FirstUse("SHA256:new")

        settings.setHostKeyChanged(true)

        model.retrustHostKey()

        assertEquals(listOf("ssh://git@code.nereide.de/u/r.git" to null), probedWith)
        assertEquals("SHA256:new", model.state.value.confirmFingerprint)
        assertFalse("dropping the pin ends the block", settings.current().hostKeyChanged)
        model.confirmHostKey()
        assertEquals("SHA256:new", settings.current().pinnedHostKey)
        assertNull("nothing blocks pushing now", model.state.value.blocked)
    }

    @Test
    fun `verifying a remote that presents the pinned key again lifts the block`() = runTest(dispatcher) {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        settings.pinHostKey("SHA256:abc")
        settings.setHostKeyChanged(true)
        probeResult = ProbeResult.Trusted("SHA256:abc")
        val model = viewModel()
        assertEquals(Verification.HostKeyChanged, model.state.value.verification)

        model.verify()

        assertFalse(
            "a probe that succeeded against the pinned key disproves the block",
            settings.current().hostKeyChanged,
        )
        assertTrue(model.state.value.verification is Verification.Verified)
        assertNull("the queue card must stop saying blocked", model.state.value.blocked)
    }

    @Test
    fun `a running probe is visible as an in-progress verification`() = runTest(dispatcher) {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        settings.pinHostKey("SHA256:abc")
        probeResult = ProbeResult.Trusted("SHA256:abc")
        val gate = CompletableDeferred<Unit>()
        probeGate = gate
        val model = viewModel()

        model.verify()

        assertTrue("the button must be able to say it is working", model.state.value.verifying)
        assertFalse("nothing is confirmed while the probe is still out", model.state.value.verifySucceeded)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.state.value.verifying)
    }

    @Test
    fun `a trusted remote is confirmed once, explicitly`() = runTest(dispatcher) {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        settings.pinHostKey("SHA256:abc")
        probeResult = ProbeResult.Trusted("SHA256:abc")
        val model = viewModel()

        model.verify()

        assertTrue("a success the user can read, not just an absent error", model.state.value.verifySucceeded)

        model.verifySuccessShown()

        assertFalse("the confirmation is an answer, not a status", model.state.value.verifySucceeded)
        assertTrue("the status line stays", model.state.value.verification is Verification.Verified)
    }

    @Test
    fun `a second verify clears the previous confirmation before it answers`() = runTest(dispatcher) {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        settings.pinHostKey("SHA256:abc")
        probeResult = ProbeResult.Trusted("SHA256:abc")
        val model = viewModel()
        model.verify()
        assertTrue(model.state.value.verifySucceeded)

        val gate = CompletableDeferred<Unit>()
        probeGate = gate
        model.verify()

        assertFalse("a stale confirmation must not read as this tap's", model.state.value.verifySucceeded)

        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(model.state.value.verifySucceeded)
    }

    @Test
    fun `re-trusting works before the settings collector has emitted anything`() = runTest(dispatcher) {
        val gated = GatedDataStore()
        val gatedSettings = SettingsRepository(gated)
        gatedSettings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        gatedSettings.pinHostKey("SHA256:old")
        gatedSettings.setHostKeyChanged(true)
        probeResult = ProbeResult.FirstUse("SHA256:new")

        // Constructed and asked to re-trust in the same tick, exactly as
        // MainActivity.handleIntent does out of onCreate: the collector has started
        // but the first read has not landed, so `_state.remoteUrl` is still empty.
        val model = viewModel(gatedSettings)
        assertEquals("", model.state.value.remoteUrl)

        model.retrustHostKey()
        gated.release()
        advanceUntilIdle()

        assertEquals(listOf("ssh://git@code.nereide.de/u/r.git" to null), probedWith)
        assertEquals("SHA256:new", model.state.value.confirmFingerprint)
        assertNull("the old pin is gone", gatedSettings.current().pinnedHostKey)
        assertFalse("dropping the pin ends the block", gatedSettings.current().hostKeyChanged)
    }

    @Test
    fun `a verified remote reports the failure text when the probe fails for another reason`() =
        runTest(dispatcher) {
            settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
            settings.pinHostKey("SHA256:abc")
            probeResult = ProbeResult.Failed(
                de.nereide.ablage.domain.SyncError(SyncErrorCode.AUTH_FAILED, "Permission denied"),
                "SHA256:abc",
            )
            val model = viewModel()

            model.verify()

            assertEquals(SyncErrorCode.AUTH_FAILED, model.state.value.error?.code)
            assertEquals(Verification.Unverified, model.state.value.verification)
        }

    @Test
    fun `the remote url and the threshold are persisted as they are edited`() = runTest(dispatcher) {
        val model = viewModel()

        model.onRemoteUrlChange("ssh://git@example.org/u/r.git")
        model.onSizeWarnMbChange(50)

        assertEquals("ssh://git@example.org/u/r.git", settings.current().remoteUrl)
        assertEquals(50L * 1024 * 1024, settings.current().sizeWarnBytes)
        assertEquals("ssh://git@example.org/u/r.git", model.state.value.remoteUrl)
    }

    @Test
    fun `the last push time is surfaced for the card`() = runTest(dispatcher) {
        settings.setLastPushAt(1_700_000_000_000)
        val model = viewModel()
        assertEquals(1_700_000_000_000, model.state.value.lastPushAt)
    }

    @Test
    fun `items lost to a corrupt store are shown until the user dismisses them`() = runTest(dispatcher) {
        settings.recordLoss(listOf("20260822T090000Z-0002", "20260822T080000Z-0001"))
        val model = viewModel()

        assertEquals(
            listOf("20260822T080000Z-0001", "20260822T090000Z-0002"),
            model.state.value.lostIds,
        )

        model.dismissLoss()

        assertTrue("the card must go away once it has been read", model.state.value.lostIds.isEmpty())
    }

    @Test
    fun `a key that takes its time does not wipe what the collectors wrote meanwhile`() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<Unit>()
            val model = viewModel(keys = FakeSshKeyStore(gate = gate))

            // The key load is still suspended; everything else has already landed.
            assertEquals(SyncErrorCode.NOT_CONFIGURED, model.state.value.blocked?.code)
            assertEquals(1, model.state.value.pendingCount)

            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals("ssh-ed25519 AAAAfake ablage@test", model.state.value.publicKey)
            assertEquals(
                "the key write must not put a pre-suspension snapshot back",
                SyncErrorCode.NOT_CONFIGURED,
                model.state.value.blocked?.code,
            )
            assertEquals(1, model.state.value.pendingCount)
        }

    /**
     * A store whose first read has not come back yet — what DataStore does while it
     * waits for the disk. Writes land immediately; nothing is emitted until
     * [release], so a view model constructed against it has an empty `_state` while
     * `current()` still answers with the truth once the read completes.
     */
    private class GatedDataStore : DataStore<Preferences> {

        private val mutex = Mutex()
        private val state = MutableStateFlow<Preferences>(emptyPreferences())
        private val gate = CompletableDeferred<Unit>()

        override val data: Flow<Preferences> = flow {
            gate.await()
            emitAll(state)
        }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            mutex.withLock {
                val updated = transform(state.value)
                state.value = updated
                updated
            }

        fun release() {
            gate.complete(Unit)
        }
    }
}
