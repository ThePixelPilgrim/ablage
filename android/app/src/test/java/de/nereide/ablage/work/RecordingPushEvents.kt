package de.nereide.ablage.work

import de.nereide.ablage.domain.SyncError

/** Records the notifications the cycle would raise, in order. */
class RecordingPushEvents : PushEvents {

    val pushed = mutableListOf<Pair<String, String?>>()
    val failed = mutableListOf<Pair<String, SyncError>>()
    val pendingCounts = mutableListOf<Int>()
    val setupRequired = mutableListOf<Int>()

    override fun pushed(id: String, subject: String?) {
        pushed += id to subject
    }

    override fun failed(id: String, error: SyncError) {
        failed += id to error
    }

    override fun pending(count: Int) {
        pendingCounts += count
    }

    override fun setupRequired(count: Int) {
        setupRequired += count
    }
}
