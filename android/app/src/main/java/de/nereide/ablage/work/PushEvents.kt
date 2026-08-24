package de.nereide.ablage.work

import de.nereide.ablage.domain.SyncError

/**
 * What a push cycle reports. Implemented by `PushNotifier` in the app and by a
 * recorder in tests — which is the whole reason [PushCycle] does not raise
 * notifications itself.
 */
interface PushEvents {

    /** One item arrived on the remote. [subject] is its commit subject, if known. */
    fun pushed(id: String, subject: String?)

    /** One item could not be pushed. */
    fun failed(id: String, error: SyncError)

    /** How many items are still waiting. Zero means "take the indicator down". */
    fun pending(count: Int)

    /** Nothing can be pushed until the app is set up; [count] items are waiting. */
    fun setupRequired(count: Int)
}
