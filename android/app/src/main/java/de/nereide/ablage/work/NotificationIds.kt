package de.nereide.ablage.work

/**
 * Stable notification ids.
 *
 * One per item, derived from the item id, so a share's result notification never
 * replaces another share's — the user asked to see each arrival. The fixed ids
 * are for the things there is only ever one of.
 */
object NotificationIds {

    const val SUMMARY: Int = 1
    const val PENDING: Int = 2
    const val SETUP: Int = 3

    /** The one-off "these items could not be recovered" notification. */
    const val LOST: Int = 4

    private const val ITEM_BASE = 1000
    private const val ITEM_RANGE = 100_000

    /** `hashCode` masked positive: ids are opaque, only distinctness and stability matter. */
    fun forItem(id: String): Int = ITEM_BASE + ((id.hashCode() and 0x7fffffff) % ITEM_RANGE)
}
