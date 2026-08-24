package de.nereide.ablage.domain.git

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.CommitBuilder
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.FileMode
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.ObjectInserter
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.RefUpdate
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.TreeFormatter
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import java.io.File
import java.util.Date
import java.util.TreeMap

/**
 * Writes one item as a parentless commit straight into a bare object database —
 * no working tree, no index, no knowledge of the remote. The commit is kept under
 * `refs/pending/<id>` until [InboxPusher] has pushed it and the caller [forget]s it.
 */
class OrphanCommitWriter(
    gitDir: File,
    private val author: PersonIdent = PersonIdent("Ablage", "ablage@android"),
) : PendingItems {

    private val repo: Repository = FileRepositoryBuilder().setGitDir(gitDir).setBare().build().also {
        if (!it.objectDatabase.exists()) it.create(true)
    }

    /**
     * @param files paths relative to the item directory (`item.json`,
     *   `files/01-x.jpg`) with a factory for their bytes. Each stream is opened
     *   once, streamed straight into the object database and closed, so the
     *   largest thing in memory is JGit's buffer, not the file.
     */
    override fun writeItem(id: String, files: Map<String, StreamSource>, message: String): String {
        require(files.containsKey("item.json")) { "an item needs item.json" }
        val itemDir = "items/${id.substring(0, 4)}/${id.substring(4, 6)}/$id"
        repo.newObjectInserter().use { ins ->
            val root = Node()
            for ((rel, source) in files) {
                val blob = source.open().use { stream ->
                    ins.insert(Constants.OBJ_BLOB, source.length, stream)
                }
                root.put("$itemDir/$rel".split('/'), blob)
            }
            val tree = root.insert(ins)
            // Not `CommitBuilder().apply { setAuthor(author) ... }`: CommitBuilder
            // exposes its own `author`/`committer` bean properties, and inside
            // `apply`'s receiver scope an unqualified `author` resolves to
            // *that* property (a getAuthor()/setAuthor() round trip), shadowing
            // this class's `author` field — the commit would end up with a null
            // author. Calling the setters on an explicit receiver avoids it.
            val commit = CommitBuilder()
            commit.setTreeId(tree)
            commit.setAuthor(author)
            commit.setCommitter(author)
            commit.setMessage(message)
            val commitId = ins.insert(commit)
            ins.flush()
            val update = repo.updateRef(pendingRef(id))
            update.setNewObjectId(commitId)
            update.isForceUpdate = true
            when (val result = update.update()) {
                RefUpdate.Result.NEW, RefUpdate.Result.FORCED,
                RefUpdate.Result.FAST_FORWARD, RefUpdate.Result.NO_CHANGE -> Unit
                else -> error("could not record pending item $id: $result")
            }
            return commitId.name
        }
    }

    override fun pendingIds(): List<String> =
        repo.refDatabase.getRefsByPrefix(PENDING_PREFIX).map { it.name.removePrefix(PENDING_PREFIX) }.sorted()

    override fun subject(id: String): String? {
        val ref = repo.exactRef(pendingRef(id)) ?: return null
        return RevWalk(repo).use { walk -> walk.parseCommit(ref.objectId).shortMessage }
    }

    override fun forget(id: String) {
        val update = repo.updateRef(pendingRef(id))
        update.isForceUpdate = true
        update.delete()
    }

    /**
     * Unreachable objects normally survive for two weeks; here they are the
     * bytes of an item that has just been accepted by the remote, and keeping
     * them would make the app's storage grow with every share forever.
     */
    override fun prune() {
        // setExpire only. JGit 6.10.1's public GarbageCollectCommand offers
        // setProgressMonitor, setExpire, setAggressive, setPackKeptObjects,
        // setPreserveOldPacks, setPrunePreserved and call() — there is no
        // setPackExpire; that setter lives on the internal
        // org.eclipse.jgit.internal.storage.file.GC and calling it here would not
        // compile. Loose objects are all this repository ever accumulates (one
        // insert per share, never a fetch), so the loose expire is the one that
        // matters.
        Git(repo).gc().setExpire(Date()).call()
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
