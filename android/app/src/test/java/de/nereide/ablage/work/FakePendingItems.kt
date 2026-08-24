package de.nereide.ablage.work

import de.nereide.ablage.domain.git.PendingItems
import de.nereide.ablage.domain.git.StreamSource

/** In-memory [PendingItems]: ids with their subjects, and a record of what was pruned. */
class FakePendingItems(initial: Map<String, String> = emptyMap()) : PendingItems {

    private val items = LinkedHashMap<String, String>(initial)
    private val written = mutableMapOf<String, Map<String, ByteArray>>()
    val forgotten = mutableListOf<String>()
    var prunes = 0
        private set
    var closed = false
        private set

    /** The relative paths written for [id]. */
    fun writtenPaths(id: String): List<String> = written[id]?.keys?.toList().orEmpty()

    /** The bytes written for one relative path, as text. */
    fun writtenText(id: String, path: String): String =
        String(requireNotNull(written[id]?.get(path)) { "nothing written at $id/$path" })

    override fun writeItem(id: String, files: Map<String, StreamSource>, message: String): String {
        written[id] = files.mapValues { (_, source) -> source.open().use { it.readBytes() } }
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
