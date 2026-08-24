package de.nereide.ablage.work

import androidx.work.WorkInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class PushStatusTest {

    @Test
    fun `a running worker reports the item it is on`() {
        assertEquals(
            PushRunState.Pushing("20260822T080000Z-0001"),
            pushRunState(WorkInfo.State.RUNNING, runAttemptCount = 0, progressId = "20260822T080000Z-0001"),
        )
    }

    @Test
    fun `a running worker that has not reported an item yet is still pushing`() {
        assertEquals(
            PushRunState.Pushing(null),
            pushRunState(WorkInfo.State.RUNNING, runAttemptCount = 0, progressId = null),
        )
    }

    @Test
    fun `an enqueued retry is waiting for the network, not idle`() {
        assertEquals(
            PushRunState.WaitingForNetwork,
            pushRunState(WorkInfo.State.ENQUEUED, runAttemptCount = 2, progressId = null),
        )
    }

    @Test
    fun `a first enqueue is not yet a wait`() {
        assertEquals(
            PushRunState.Idle,
            pushRunState(WorkInfo.State.ENQUEUED, runAttemptCount = 0, progressId = null),
        )
    }

    @Test
    fun `finished work is idle`() {
        assertEquals(PushRunState.Idle, pushRunState(WorkInfo.State.SUCCEEDED, 0, null))
        assertEquals(PushRunState.Idle, pushRunState(WorkInfo.State.FAILED, 3, null))
        assertEquals(PushRunState.Idle, pushRunState(WorkInfo.State.CANCELLED, 0, null))
    }
}
