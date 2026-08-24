package de.nereide.ablage.work

import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.git.PendingItems
import de.nereide.ablage.domain.git.PushOutcome

/**
 * @param remaining how many items are still queued when the cycle ends
 * @param blocked set when the whole queue is stuck — nothing configured, or a
 *   changed host key — as opposed to individual items having been rejected
 */
data class CycleResult(
    val pushed: Int,
    val failed: Int,
    val remaining: Int,
    val blocked: SyncError?,
)

/**
 * Pushes every pending item once. Deliberately free of Android and of JGit: the
 * push itself arrives as a function, so every branch is testable with fakes.
 *
 * Idempotent by construction. Each item is forgotten only after the remote has
 * it, and `AlreadyThere` — the remote already holds this exact sha, from a push
 * whose acknowledgement was lost — counts as success.
 */
class PushCycle(
    private val pending: PendingItems,
    private val push: (remoteUrl: String, id: String) -> PushOutcome,
    private val events: PushEvents,
    private val settings: SettingsRepository,
    private val now: () -> Long = System::currentTimeMillis,
) {

    suspend fun run(): CycleResult {
        val ids = pending.pendingIds()
        if (ids.isEmpty()) {
            events.pending(0)
            return CycleResult(pushed = 0, failed = 0, remaining = 0, blocked = null)
        }

        val current = settings.current()
        val remoteUrl = current.remoteUrl
        if (remoteUrl == null || !current.isConfigured) {
            // The share was still saved. Configuration never blocks capture, only
            // delivery, and the user is told once — not once per item.
            events.setupRequired(ids.size)
            events.pending(ids.size)
            return CycleResult(
                pushed = 0,
                failed = 0,
                remaining = ids.size,
                // The factory, not the constructor: a SyncError is produced only
                // inside domain/git, and this is the sanctioned way for work/ to
                // name the one condition it diagnoses on its own.
                blocked = SyncError.notConfigured(),
            )
        }

        var pushed = 0
        var failed = 0
        var forgotAnything = false
        var blocked: SyncError? = null
        // Whether a previous cycle (or a Verify) persisted a host-key block. The
        // first item that goes through disproves it.
        var blockPersisted = current.hostKeyChanged

        for (id in ids) {
            when (val outcome = push(remoteUrl, id)) {
                is PushOutcome.Pushed, is PushOutcome.AlreadyThere -> {
                    // Read the subject before forgetting: afterwards the commit is
                    // unreachable and its message is gone.
                    val subject = pending.subject(id)
                    pending.forget(id)
                    forgotAnything = true
                    settings.setLastPushAt(now())
                    if (blockPersisted) {
                        // The remote just presented the pinned key and took a push.
                        // Leaving the flag set would keep Setup's status line on
                        // "Host key changed!" and its queue card on "Blocked" over a
                        // queue that is in fact draining — a screen that lies, and one
                        // no re-trust is needed to fix.
                        settings.setHostKeyChanged(false)
                        blockPersisted = false
                    }
                    events.pushed(id, subject)
                    pushed++
                }

                is PushOutcome.Rejected -> {
                    failed++
                    events.failed(id, outcome.error)
                    when (outcome.error.code) {
                        SyncErrorCode.HOST_KEY_MISMATCH -> {
                            // Every item would fail the same way, and each failure would
                            // be another notification. Stop and let the user re-trust.
                            //
                            // Persist it: this cycle runs in a background worker, and the
                            // block outlives it. Without the flag the queue card would say
                            // "idle" over a queue that cannot move, Setup's status line
                            // would never say "host key changed!" on a screen opened later,
                            // and the failure notification's re-trust path would have
                            // nothing to act on.
                            settings.setHostKeyChanged(true)
                            blocked = outcome.error
                            break
                        }

                        SyncErrorCode.AUTH_FAILED -> {
                            // Queue-wide just as surely: the remote refused this device's
                            // key, so every remaining item would be refused too, each with
                            // its own notification, and the worker would then retry on a
                            // backoff into a key that will not start working on its own.
                            // Nothing is persisted — the host key is not in question, and
                            // the notification keeps its plain Retry action, which is the
                            // right one once the key has been added on the forge.
                            blocked = outcome.error
                            break
                        }

                        else -> Unit
                    }
                }
            }
        }

        if (forgotAnything) pending.prune()
        val remaining = pending.pendingIds().size
        events.pending(remaining)
        return CycleResult(pushed = pushed, failed = failed, remaining = remaining, blocked = blocked)
    }
}
