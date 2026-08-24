package de.nereide.ablage.work

import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** What the push machinery is doing right now, as the queue card shows it. */
sealed interface PushRunState {
    data object Idle : PushRunState
    data class Pushing(val id: String?) : PushRunState

    /** Enqueued after a failed attempt: WorkManager is holding it for a retry. */
    data object WaitingForNetwork : PushRunState
}

/**
 * Pure so it can be tested without WorkManager. A first enqueue is *not* a wait —
 * the worker is about to start and saying "waiting for network" would be a lie.
 */
fun pushRunState(state: WorkInfo.State, runAttemptCount: Int, progressId: String?): PushRunState =
    when {
        state == WorkInfo.State.RUNNING -> PushRunState.Pushing(progressId)
        state == WorkInfo.State.ENQUEUED && runAttemptCount > 0 -> PushRunState.WaitingForNetwork
        else -> PushRunState.Idle
    }

/** Lets the Setup screen watch the worker without importing WorkManager itself. */
interface PushStatusSource {
    val state: Flow<PushRunState>
}

class WorkManagerPushStatus(context: Context) : PushStatusSource {

    private val workManager = WorkManager.getInstance(context.applicationContext)

    override val state: Flow<PushRunState> =
        workManager.getWorkInfosForUniqueWorkFlow(PushWorker.UNIQUE_NAME).map { infos ->
            val info = infos.lastOrNull() ?: return@map PushRunState.Idle
            pushRunState(
                state = info.state,
                runAttemptCount = info.runAttemptCount,
                progressId = info.progress.getString(PushWorker.KEY_PROGRESS_ID),
            )
        }
}
