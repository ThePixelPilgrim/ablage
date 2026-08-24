package de.nereide.ablage.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationIdsTest {

    @Test
    fun `the fixed ids are distinct and outside the per-item range`() {
        val fixed =
            listOf(
                NotificationIds.SUMMARY,
                NotificationIds.PENDING,
                NotificationIds.SETUP,
                NotificationIds.LOST,
                NotificationIds.PUSHED,
            )
        assertEquals(fixed.size, fixed.toSet().size)
        fixed.forEach { assertTrue("$it must be below the item range", it < 1000) }
    }

    @Test
    fun `an item's id is stable across calls`() {
        assertEquals(
            NotificationIds.forItem("20260822T080000Z-0001"),
            NotificationIds.forItem("20260822T080000Z-0001"),
        )
    }

    @Test
    fun `different items get different ids, so one does not replace another`() {
        assertNotEquals(
            NotificationIds.forItem("20260822T080000Z-0001"),
            NotificationIds.forItem("20260822T080100Z-0002"),
        )
    }

    @Test
    fun `an item's id is always positive and never collides with the fixed ones`() {
        val ids = (0 until 500).map { NotificationIds.forItem("20260822T0800%02dZ-%04x".format(it % 60, it)) }
        ids.forEach { assertTrue("$it must be in the item range", it >= 1000) }
    }
}
