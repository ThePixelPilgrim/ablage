package de.nereide.ablage.work

import de.nereide.ablage.domain.git.PendingItems
import de.nereide.ablage.domain.git.StreamSource

/** In-memory [PendingItems]: ids with their subjects, and a record of what was pruned. */
class FakePendingItems(initial: Map<String, String> = emptyMap()) : PendingItems {

    private val items = LinkedHashMap<String, String>(initial)
    val forgotten = mutableListOf<String>()
    var prunes = 0
        private set
    var closed = false
        private set

    override fun writeItem(id: String, files: Map<String, StreamSource>, message: String): String {
        items[id] = message
        return "0".repeat(40)
    }

    override fun pendingIds(): List<String> = items.keys.sorted()

    override fun subject(id: String): String? = items[id]

    override fun forget(id: String) {
        items.remove(id)
        forgotten += id
    }

    override fun prune() {
        prunes++
    }

    override fun close() {
        closed = true
    }
}
