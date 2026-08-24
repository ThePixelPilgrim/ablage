package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.ssh.SshKeyStore
import kotlinx.coroutines.sync.withLock
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.CommitBuilder
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.TreeFormatter
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.RefSpec
import java.io.File

/** What Verify found. The fingerprint comes back even on failure, so Setup can show it. */
sealed interface ProbeResult {
    /** The server presented the pinned key and accepts pushes. */
    data class Trusted(val fingerprint: String) : ProbeResult

    /** Nothing was pinned; show this fingerprint and ask the user to confirm it. */
    data class FirstUse(val fingerprint: String) : ProbeResult

    data class Failed(val error: SyncError, val fingerprint: String?) : ProbeResult
}

/**
 * The Setup screen's Verify: connect, capture the host key, and dry-run a push.
 *
 * A dry run is used rather than a plain `ls-remote` because reading a repository
 * and being allowed to write to it are different permissions on every forge —
 * `git-receive-pack` is refused outright when the key may only read, and finding
 * that out now beats finding it out after the first share.
 *
 * It takes the [keys] because it installs the SSH transport itself. Verify is the
 * first network operation on a fresh install — before any push has ever run — so
 * there is nothing else to have installed it. Without this JGit falls back to its
 * default `SshSessionFactory`, which knows neither this device's key nor
 * [PinnedHostKeys]: the user taps Verify and gets an authentication error, and the
 * fingerprint dialog they came for never appears.
 */
class RemoteProbe(private val gitDir: File, private val keys: SshKeyStore) {

    /**
     * Runs under [PinnedHostKeys.gate]: the expectation this sets asks for
     * trust-on-first-use, and a background push that read it would accept a key
     * nobody has confirmed.
     */
    suspend fun probe(remoteUrl: String, pinned: String?): ProbeResult = PinnedHostKeys.gate.withLock {
        try {
            // trustOnFirstUse: this is the one operation whose purpose is to learn
            // the key. A mismatch against an existing pin is still refused.
            // `expect` first, because it clears what the previous connection saw.
            PinnedHostKeys.expect(pinned = pinned, trustOnFirstUse = true)
            SshTransport.install(keys.keyPair(), PinnedHostKeys)
            FileRepositoryBuilder().setGitDir(gitDir).setBare().build().also {
                if (!it.objectDatabase.exists()) it.create(true)
            }.use { repo ->
                writeProbeCommit(repo)
                try {
                    Git(repo).push()
                        .setRemote(remoteUrl)
                        .setRefSpecs(RefSpec("$PROBE_REF:refs/heads/$PROBE_BRANCH"))
                        .setDryRun(true)
                        .setTimeout(TRANSPORT_TIMEOUT_SECONDS)
                        .call()
                } finally {
                    repo.updateRef(PROBE_REF).apply { isForceUpdate = true }.delete()
                }
            }
            val fingerprint = PinnedHostKeys.observed()
                ?: return@withLock ProbeResult.Failed(
                    GitErrors.fromRejection("NO_HOST_KEY", "the server never presented a host key"),
                    null,
                )
            if (pinned == null) ProbeResult.FirstUse(fingerprint) else ProbeResult.Trusted(fingerprint)
        } catch (e: Exception) {
            ProbeResult.Failed(
                PinnedHostKeys.rejection() ?: GitErrors.fromException(e),
                PinnedHostKeys.observed(),
            )
        }
    }

    /**
     * An empty-tree parentless commit under `refs/verify/` — deliberately not under
     * `refs/pending/`, which would make the queue count an item that does not exist.
     */
    private fun writeProbeCommit(repo: Repository) {
        repo.newObjectInserter().use { ins ->
            val tree = ins.insert(TreeFormatter())
            val ident = PersonIdent("Ablage", "ablage@android")
            val commit = CommitBuilder().apply {
                setTreeId(tree)
                setAuthor(ident)
                setCommitter(ident)
                setMessage("ablage: verify")
            }
            val commitId = ins.insert(commit)
            ins.flush()
            repo.updateRef(PROBE_REF).apply {
                setNewObjectId(commitId)
                isForceUpdate = true
            }.update()
        }
    }

    private companion object {
        const val PROBE_REF = "refs/verify/probe"
        const val PROBE_BRANCH = "inbox/__ablage-verify"
        const val TRANSPORT_TIMEOUT_SECONDS = 300
    }
}
