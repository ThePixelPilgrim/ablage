package de.nereide.ablage.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.git.PendingItems
import de.nereide.ablage.domain.git.ProbeResult
import de.nereide.ablage.domain.ssh.SshKeyStore
import de.nereide.ablage.work.PushRunState
import de.nereide.ablage.work.PushStatusSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the status line says about this remote. */
sealed interface Verification {
    data object Unverified : Verification
    data class Verified(val at: Long) : Verification
    data object HostKeyChanged : Verification
}

/**
 * Everything the one screen shows. [blocked] is what the queue card's state line
 * reports when nothing can be pushed at all — as opposed to [error], which is the
 * outcome of the last Verify.
 */
data class SetupState(
    val remoteUrl: String = "",
    val publicKey: String = "",
    val sizeWarnBytes: Long = SettingsRepository.DEFAULT_SIZE_WARN_BYTES,
    val pendingCount: Int = 0,
    val lastPushAt: Long? = null,
    val pushState: PushRunState = PushRunState.Idle,
    val verification: Verification = Verification.Unverified,
    val blocked: SyncError? = null,
    val verifying: Boolean = false,
    val confirmFingerprint: String? = null,
    /**
     * One-shot: a Verify has just succeeded and the screen owes the user a plain
     * confirmation of it. "Verified on <date>" is a status, not an answer to the
     * tap — it can read the same before and after, so on its own the button gives
     * back nothing but the absence of an error. The screen shows this, then calls
     * [SetupViewModel.verifySuccessShown] to take it down.
     */
    val verifySucceeded: Boolean = false,
    val error: SyncError? = null,
    /**
     * Items whose objects were lost when a corrupt store had to be reset. The
     * screen names them; nothing can bring them back.
     */
    val lostIds: List<String> = emptyList(),
) {
    /** Nothing to push, or something already pushing, means the button is dead. */
    val canPushNow: Boolean
        get() = pendingCount > 0 && pushState !is PushRunState.Pushing && !verifying
}

/**
 * The Setup screen's state.
 *
 * The queue count is read from [openPending] rather than pushed at us: the writer
 * is the truth, the screen is a view of it. It is re-read on every resume and
 * whenever the worker's state changes, which is exactly when it can have moved.
 */
class SetupViewModel(
    private val settings: SettingsRepository,
    private val keys: SshKeyStore,
    private val openPending: () -> PendingItems,
    pushStatus: PushStatusSource,
    private val probe: suspend (remoteUrl: String, pinned: String?) -> ProbeResult,
    private val requestPush: () -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow(SetupState())
    val state: StateFlow<SetupState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // The line first, the write second. Reading `_state.value` as the
            // receiver of `copy` would sample it *before* this suspends — and it
            // does suspend, on the IO hop and on generating the key at first
            // install — so the resumed write would put a pristine snapshot back
            // and wipe everything the collectors below had recorded meanwhile,
            // the "not set up yet" block included.
            val line = keys.publicKeyLine()
            _state.update { it.copy(publicKey = line) }
        }
        viewModelScope.launch {
            settings.settings.collect { current ->
                _state.update { state ->
                    state.copy(
                        remoteUrl = current.remoteUrl.orEmpty(),
                        sizeWarnBytes = current.sizeWarnBytes,
                        lastPushAt = current.lastPushAt,
                        verification = when {
                            // Read from settings, not from the state we are replacing: a
                            // host-key change found by a background push must show on a
                            // screen opened hours later, in a process that has never run
                            // Verify. `pinHostKey`/`clearHostKey` clear the flag, so
                            // re-trusting is what takes this status line down.
                            current.hostKeyChanged -> Verification.HostKeyChanged
                            current.verifiedAt != null -> Verification.Verified(current.verifiedAt)
                            else -> Verification.Unverified
                        },
                        lostIds = current.lostIds.sorted(),
                    ).withBlock(current.isConfigured)
                }
            }
        }
        viewModelScope.launch {
            pushStatus.state.collect { runState ->
                _state.update { it.copy(pushState = runState) }
                refresh()
            }
        }
        refresh()
    }

    /** Re-reads the queue. Called on resume and whenever the worker moves. */
    fun refresh() {
        viewModelScope.launch {
            val count = withContext(io) { runCatching { openPending().use { it.pendingIds().size } } }
            count.onSuccess { found -> _state.update { it.copy(pendingCount = found) } }
            count.onFailure {
                // The store cannot be read at all. Recovery — naming the lost ids,
                // resetting the repository, raising the notification — belongs to
                // PushWorker and happens in one place; here it is enough to stop
                // showing a count that is not true and to make sure the worker
                // runs. Its recorded loss comes back through `settings`.
                _state.update { it.copy(pendingCount = 0) }
                requestPush()
            }
        }
    }

    fun onRemoteUrlChange(url: String) {
        _state.update { it.copy(remoteUrl = url) }
        viewModelScope.launch { settings.setRemoteUrl(url) }
    }

    fun onSizeWarnMbChange(megabytes: Int) {
        viewModelScope.launch { settings.setSizeWarnBytes(megabytes.toLong() * 1024 * 1024) }
    }

    fun pushNow() = requestPush()

    fun verify() {
        viewModelScope.launch {
            // The remote and the pin come from settings, never from `_state`. This
            // can run before the settings collector's first emission has landed —
            // `MainActivity.handleIntent` calls `retrustHostKey`, which calls this,
            // from `onCreate`, in the same tick as the constructor, while DataStore
            // is still reading the disk. Reading `_state.remoteUrl` there gives ""
            // and the user taps "Trust the new host key" onto a screen with no
            // dialog and no pin. `current()` waits for that first read instead.
            // The typed-but-unsaved field is the fallback, for the tap that arrives
            // between `onRemoteUrlChange` and its write.
            val stored = settings.current()
            val url = stored.remoteUrl?.trim().orEmpty().ifEmpty { _state.value.remoteUrl.trim() }
            if (url.isEmpty()) return@launch
            _state.update { it.copy(verifying = true, error = null, verifySucceeded = false) }
            val pinned = stored.pinnedHostKey
            when (val result = withContext(io) { probe(url, pinned) }) {
                is ProbeResult.FirstUse ->
                    _state.update { it.copy(verifying = false, confirmFingerprint = result.fingerprint) }

                is ProbeResult.Trusted -> {
                    val now = System.currentTimeMillis()
                    // The server presented the pinned key, so whatever block a
                    // background push (or an earlier Verify) persisted is over.
                    // Without this the collector reads `hostKeyChanged` back as true
                    // on the very next emission and forces the status line to "Host
                    // key changed!" again — permanently, over a queue that pushes
                    // fine, and with no re-trust able to help.
                    settings.setHostKeyChanged(false)
                    settings.setVerifiedAt(now)
                    // Read before the update: nothing suspending may run inside it.
                    val configured = settings.current().isConfigured
                    _state.update {
                        it.copy(
                            verifying = false,
                            verification = Verification.Verified(now),
                            verifySucceeded = true,
                        ).withBlock(configured)
                    }
                }

                is ProbeResult.Failed -> {
                    val changed = result.error.code == SyncErrorCode.HOST_KEY_MISMATCH
                    // Persisted for the same reason the push cycle persists it: the
                    // block outlives this screen. The settings collector then reports
                    // it back, which is what keeps a Verify here and a discovery in
                    // the background saying exactly the same thing.
                    if (changed) settings.setHostKeyChanged(true)
                    _state.update {
                        it.copy(
                            verifying = false,
                            error = result.error,
                            verification = if (changed) Verification.HostKeyChanged else it.verification,
                            blocked = if (changed) result.error else it.blocked,
                        )
                    }
                }
            }
        }
    }

    /** The user has read the fingerprint and accepted it. */
    fun confirmHostKey() {
        val fingerprint = _state.value.confirmFingerprint ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            settings.pinHostKey(fingerprint)
            settings.setVerifiedAt(now)
            val configured = settings.current().isConfigured
            _state.update {
                it.copy(
                    confirmFingerprint = null,
                    verification = Verification.Verified(now),
                    // The first Verify on a new remote ends here, not on the Trusted
                    // branch, and it is the one that most needs an answer: accepting
                    // a fingerprint is the moment the user learns whether any of this
                    // works.
                    verifySucceeded = true,
                ).withBlock(configured)
            }
            requestPush()
        }
    }

    /** The confirmation has been on screen long enough; it is not a permanent status. */
    fun verifySuccessShown() {
        _state.update { it.copy(verifySucceeded = false) }
    }

    fun dismissHostKey() {
        _state.update { it.copy(confirmFingerprint = null) }
    }

    /** The user has read which items were lost; stop showing the card. */
    fun dismissLoss() {
        viewModelScope.launch { settings.clearLoss() }
    }

    /**
     * Re-trust after a change: the old pin goes first, so the probe comes back as
     * a first use and the user is shown the new fingerprint to accept explicitly.
     */
    fun retrustHostKey() {
        viewModelScope.launch {
            settings.clearHostKey()
            // `current()` and not `_state`: this arrives from `MainActivity.onCreate`
            // via the notification, before the settings collector's first emission,
            // so the remote on screen would otherwise be blank while the fingerprint
            // dialog is up. `verify()` reads the url from settings for the same
            // reason; this only makes the screen behind the dialog true as well.
            val stored = settings.current()
            _state.update {
                it.copy(
                    remoteUrl = stored.remoteUrl.orEmpty().ifEmpty { it.remoteUrl },
                    verification = Verification.Unverified,
                )
            }
            verify()
        }
    }

    /**
     * The factories, never the constructor: a `SyncError` is produced only inside
     * `domain/git`, and these two named cases on the companion are the sanctioned
     * way for `ui/` to say "nothing can be pushed, and here is why".
     */
    private fun SetupState.withBlock(isConfigured: Boolean): SetupState = copy(
        blocked = when {
            verification is Verification.HostKeyChanged -> SyncError.hostKeyChanged()
            !isConfigured -> SyncError.notConfigured()
            else -> null
        }
    )
}
