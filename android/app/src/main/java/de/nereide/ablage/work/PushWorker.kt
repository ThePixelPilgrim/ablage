package de.nereide.ablage.work

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import de.nereide.ablage.AblageApp
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.git.GitErrors
import de.nereide.ablage.domain.git.LocalStoreRecovery
import de.nereide.ablage.domain.git.PinnedHostKeys
import de.nereide.ablage.domain.git.SshTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Drains the pending queue once. All of the decisions are in [PushCycle]; this is
 * the WorkManager shell around it.
 */
class PushWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = try {
        drain()
    } catch (e: CancellationException) {
        // Cancellation is the common path, not a failure: every save enqueues with
        // REPLACE and so cancels the run in flight. [recover] is for a store that
        // cannot be read, and its suspending calls would fail in a dead scope.
        throw e
    } catch (e: Exception) {
        recover(e)
    }

    /**
     * Required, not optional. WorkManager runs an expedited request as a
     * foreground service below API 31 — `WorkForegroundRunnable` branches on
     * `workSpec.expedited && Build.VERSION.SDK_INT < 31` and calls
     * `getForegroundInfoAsync()` — and `CoroutineWorker`'s default implementation
     * throws `IllegalStateException("Not implemented")`. `minSdk` is 26, so
     * without this override every run on API 26–30 fails before it starts and
     * nothing is ever pushed.
     *
     * `ensureChannels()` first: the notification names a channel, and a
     * notification on a channel that does not exist is dropped.
     */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val container = (applicationContext as AblageApp).container
        container.notifier.ensureChannels()
        val count = try {
            withContext(Dispatchers.IO) { container.openPendingItems().use { it.pendingIds().size } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // An unreadable store still gets a notification; doWork() handles it.
            1
        }.coerceAtLeast(1)
        val notification = container.notifier.ongoing(count)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NotificationIds.PENDING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NotificationIds.PENDING, notification)
        }
    }

    /**
     * A store that cannot be read is the one failure a retry cannot mend: the
     * spec's "local repo corrupt" row. Name what is lost, reset the repository so
     * the next share has somewhere to go, tell the user, and record the loss for
     * the Setup screen. Everything else is retried.
     */
    private suspend fun recover(e: Exception): Result {
        if (GitErrors.fromException(e).code != SyncErrorCode.LOCAL_CORRUPT) return Result.retry()
        val container = (applicationContext as AblageApp).container
        val lost = withContext(Dispatchers.IO) { LocalStoreRecovery.reset(container.gitDir) }
        container.settings.recordLoss(lost)
        container.notifier.ensureChannels()
        container.notifier.lost(lost)
        container.notifier.pending(0)
        return Result.success()
    }

    private suspend fun drain(): Result {
        val container = (applicationContext as AblageApp).container
        val notifier = container.notifier
        notifier.ensureChannels()

        if (!hasNetwork()) {
            // Connectivity is checked here rather than with a WorkManager
            // constraint: a constraint defers silently and the user would see
            // nothing at all. The indicator still gets updated.
            val pendingCount = container.openPendingItems().use { it.pendingIds().size }
            notifier.pending(pendingCount)
            return if (pendingCount == 0) Result.success() else Result.retry()
        }

        // The gate, held for the whole drain: the host-key expectation is one
        // process-wide slot, and a Verify running at the same time sets it to
        // trust-on-first-use. Without this, a key exchange in here could read that
        // expectation and accept a key the user never confirmed.
        val result = PinnedHostKeys.gate.withLock {
            val pinned = container.settings.current().pinnedHostKey
            PinnedHostKeys.expect(pinned = pinned, trustOnFirstUse = false)
            SshTransport.install(container.keys.keyPair(), PinnedHostKeys)

            withContext(Dispatchers.IO) {
                container.openPendingItems().use { pending ->
                    PushCycle(
                        pending = pending,
                        push = { url, id ->
                            setProgressAsync(workDataOf(KEY_PROGRESS_ID to id))
                            container.pusher.push(url, id)
                        },
                        events = notifier,
                        settings = container.settings,
                    ).run()
                }
            }
        }

        return when {
            // Blocked means retrying changes nothing until the user acts; the
            // notification already told them what to do.
            result.blocked != null -> Result.success()
            result.failed > 0 -> Result.retry()
            else -> Result.success()
        }
    }

    private fun hasNetwork(): Boolean {
        val manager = applicationContext.getSystemService(ConnectivityManager::class.java)
            ?: return true // cannot tell; let the push try and report a real error
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    companion object {
        const val UNIQUE_NAME = "ablage-push"
        const val KEY_PROGRESS_ID = "id"

        /**
         * Expedited, but with `RUN_AS_NON_EXPEDITED_WORK_REQUEST`: close in time,
         * never blocking the UI, and never failing outright when the expedited
         * quota is spent. `Constraints.NONE` — the worker checks the network itself.
         *
         * `REPLACE`, deliberately, and never `APPEND_OR_REPLACE`: appending turns
         * the new request into a chained one with prerequisites, and WorkManager
         * rejects an expedited request that has prerequisites with an
         * `IllegalArgumentException` thrown right out of `enqueue` — which is the
         * common path, since every save enqueues. `KEEP` would be worse than it
         * looks too: while a failed run sits in its backoff window, `KEEP` would
         * silently drop "Push now" and the Retry action. `REPLACE` always yields a
         * fresh, immediately schedulable run, and cancelling one mid-flight is
         * safe because the cycle is idempotent — an item is forgotten only after
         * the remote has it, and a re-push of the same sha comes back
         * `AlreadyThere`.
         */
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<PushWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
