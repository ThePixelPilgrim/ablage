package de.nereide.ablage.domain.git

import java.io.InputStream

/**
 * One file's bytes, opened only when git is ready to consume them.
 *
 * The length is required because JGit's object inserter must know it up front,
 * and it is the reason a 300 MB video never becomes a `ByteArray`: the share
 * layer resolves the size from the content provider (spooling to the cache
 * directory when the provider will not say) and hands over a factory, not data.
 */
class StreamSource(val length: Long, val open: () -> InputStream)

/**
 * The local queue of items that have been captured but not yet pushed — the only
 * view of the git object database that the rest of the app is allowed to have.
 * Everything JGit stays behind it, which is also what makes the push loop and the
 * view models testable with a hand-written fake.
 */
interface PendingItems : AutoCloseable {

    /**
     * Writes one item as a parentless commit and records it at `refs/pending/<id>`.
     *
     * @param files paths relative to the item directory: `item.json`, `files/01-x.jpg`
     * @return the commit sha, in hex
     */
    fun writeItem(id: String, files: Map<String, StreamSource>, message: String): String

    /** Ids of every item still waiting to be pushed, in arrival order. */
    fun pendingIds(): List<String>

    /** The commit subject recorded for [id], or null when there is no such item. */
    fun subject(id: String): String?

    /** Drops `refs/pending/<id>`. The objects survive until [prune]. */
    fun forget(id: String)

    /** Deletes objects no pending ref reaches. Call after forgetting, never before. */
    fun prune()
}
