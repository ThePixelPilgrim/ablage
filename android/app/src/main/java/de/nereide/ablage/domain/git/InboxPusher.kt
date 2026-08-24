package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncError
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.RemoteRefUpdate
import java.io.File

sealed class PushOutcome {
    /** The branch was created. */
    data object Pushed : PushOutcome()

    /** The branch already points at this commit: a previous push succeeded but its result was lost. */
    data object AlreadyThere : PushOutcome()

    /** Anything else, already mapped — no library exception ever leaves this package. */
    data class Rejected(val error: SyncError) : PushOutcome()
}

/**
 * Pushes `refs/pending/<id>` to `refs/heads/inbox/<id>`. Never force; never fetches.
 *
 * The caller has already told [PinnedHostKeys] what to expect. A host-key refusal
 * closes the session before JGit learns why, so that recorded reason wins over
 * the transport exception, which by then is a bare end-of-stream.
 */
class InboxPusher(private val gitDir: File) {

    fun push(remoteUrl: String, id: String): PushOutcome {
        val target = "refs/heads/inbox/$id"
        return try {
            FileRepositoryBuilder().setGitDir(gitDir).setBare().build().use { repo ->
                val results = Git(repo).push()
                    .setRemote(remoteUrl)
                    .setRefSpecs(RefSpec("${OrphanCommitWriter.pendingRef(id)}:$target"))
                    .setTimeout(TRANSPORT_TIMEOUT_SECONDS)
                    .call()
                val update = results.firstOrNull()?.getRemoteUpdate(target)
                    ?: return PushOutcome.Rejected(
                        GitErrors.fromRejection("NO_RESULT", "the server returned no status for $target")
                    )
                when (update.status) {
                    RemoteRefUpdate.Status.OK -> PushOutcome.Pushed
                    RemoteRefUpdate.Status.UP_TO_DATE -> PushOutcome.AlreadyThere
                    else -> PushOutcome.Rejected(GitErrors.fromRejection(update.status.name, update.message))
                }
            }
        } catch (e: Exception) {
            PushOutcome.Rejected(PinnedHostKeys.rejection() ?: GitErrors.fromException(e))
        }
    }

    private companion object {
        /** JGit installs no read timeout unless asked; a dropped connection then blocks forever. */
        const val TRANSPORT_TIMEOUT_SECONDS = 300
    }
}
