package de.nereide.ablage.domain.git

import org.eclipse.jgit.lib.CommitBuilder
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.FileMode
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.ObjectInserter
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.RefUpdate
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.TreeFormatter
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import java.io.File
import java.util.TreeMap

/**
 * Writes one item as a parentless commit straight into a bare object database —
 * no working tree, no index, no knowledge of the remote. The commit is kept under
 * `refs/pending/<id>` until [InboxPusher] has pushed it and the caller [forget]s it.
 */
class OrphanCommitWriter(gitDir: File) : AutoCloseable {

    private val repo: Repository = FileRepositoryBuilder().setGitDir(gitDir).setBare().build().also {
        if (!it.objectDatabase.exists()) it.create(true)
    }

    /**
     * @param files paths relative to the item directory (`item.json`, `files/01-x.jpg`)
     *   with their bytes. Streams are the caller's problem; the app reads each content
     *   URI into a temp file or memory before calling this.
     */
    fun writeItem(id: String, files: Map<String, ByteArray>, author: PersonIdent, message: String): ObjectId {
        require(files.containsKey("item.json")) { "an item needs item.json" }
        val itemDir = "items/${id.substring(0, 4)}/${id.substring(4, 6)}/$id"
        repo.newObjectInserter().use { ins ->
            val root = Node()
            for ((rel, bytes) in files) {
                val blob = ins.insert(Constants.OBJ_BLOB, bytes)
                root.put("$itemDir/$rel".split('/'), blob)
            }
            val tree = root.insert(ins)
            val commit = CommitBuilder().apply {
                setTreeId(tree)
                setAuthor(author)
                setCommitter(author)
                setMessage(message)
            }
            val commitId = ins.insert(commit)
            ins.flush()
            val update = repo.updateRef(pendingRef(id))
            update.setNewObjectId(commitId)
            update.isForceUpdate = true
            when (val result = update.update()) {
                RefUpdate.Result.NEW, RefUpdate.Result.FORCED, RefUpdate.Result.FAST_FORWARD, RefUpdate.Result.NO_CHANGE -> Unit
                else -> error("could not record pending item $id: $result")
            }
            return commitId
        }
    }

    fun pendingIds(): List<String> =
        repo.refDatabase.getRefsByPrefix(PENDING_PREFIX).map { it.name.removePrefix(PENDING_PREFIX) }.sorted()

    fun forget(id: String) {
        val update = repo.updateRef(pendingRef(id))
        update.isForceUpdate = true
        update.delete()
    }

    override fun close() = repo.close()

    /** A directory being assembled; children are inserted bottom-up in git's sort order. */
    private class Node {
        val files = TreeMap<String, ObjectId>()
        val dirs = TreeMap<String, Node>()

        fun put(path: List<String>, blob: ObjectId) {
            if (path.size == 1) files[path[0]] = blob
            else dirs.getOrPut(path[0]) { Node() }.put(path.drop(1), blob)
        }

        fun insert(ins: ObjectInserter): ObjectId {
            val entries = files.map { Entry(it.key, FileMode.REGULAR_FILE, it.value) } +
                dirs.map { Entry(it.key, FileMode.TREE, it.value.insert(ins)) }
            // git orders tree entries by name bytes, with a directory compared as
            // if its name ended in '/'. TreeFormatter does not sort for you.
            val sorted = entries.sortedWith { a, b -> compareBytes(sortKey(a), sortKey(b)) }
            val tf = TreeFormatter()
            sorted.forEach { tf.append(it.name, it.mode, it.id) }
            return ins.insert(tf)
        }

        private fun sortKey(e: Entry): ByteArray =
            (if (e.mode == FileMode.TREE) e.name + "/" else e.name).toByteArray(Charsets.UTF_8)

        private fun compareBytes(a: ByteArray, b: ByteArray): Int {
            val n = minOf(a.size, b.size)
            for (i in 0 until n) {
                val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
                if (d != 0) return d
            }
            return a.size - b.size
        }
    }

    companion object {
        const val PENDING_PREFIX = "refs/pending/"
        fun pendingRef(id: String) = PENDING_PREFIX + id
    }
}

/** One tree entry awaiting insertion. */
private class Entry(val name: String, val mode: FileMode, val id: ObjectId)
