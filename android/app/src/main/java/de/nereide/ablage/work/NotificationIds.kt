package de.nereide.ablage.work

/**
 * Stable notification ids.
 *
 * Failures get one id per item, derived from the item id, so one failure never
 * hides another — each carries its own Retry and its own reason. Successes do
 * not: the user asked for the "Pushed" notification to replace the previous one
 * rather than stack, so they all share [PUSHED]. The other fixed ids are for the
 * things there is only ever one of.
 */
object NotificationIds {

    const val SUMMARY: Int = 1
    const val PENDING: Int = 2
    const val SETUP: Int = 3

    /** The one-off "these items could not be recovered" notification. */
    const val LOST: Int = 4

    /** The single, reused "Pushed" notification. Every success overwrites it. */
    const val PUSHED: Int = 5

    private const val ITEM_BASE = 1000
    private const val ITEM_RANGE = 100_000

    /** `hashCode` masked positive: ids are opaque, only distinctness and stability matter. */
    fun forItem(id: String): Int = ITEM_BASE + ((id.hashCode() and 0x7fffffff) % ITEM_RANGE)
}
