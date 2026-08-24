package de.nereide.ablage.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The Retry action's target. A broadcast rather than an activity, so retrying
 * from the shade does not throw a screen at someone who only wanted another
 * attempt.
 */
class RetryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RETRY) return
        PushWorker.enqueue(context)
    }

    companion object {
        const val ACTION_RETRY = "de.nereide.ablage.action.RETRY"
    }
}
