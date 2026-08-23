package de.nereide.ablage.domain.git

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
    /** Anything else. `status` is JGit's RemoteRefUpdate.Status name. */
    data class Rejected(val status: String, val message: String?) : PushOutcome()
}

/** Pushes `refs/pending/<id>` to `refs/heads/inbox/<id>`. Never force; never fetches. */
class InboxPusher(private val gitDir: File) {

    fun push(remoteUrl: String, id: String): PushOutcome {
        val target = "refs/heads/inbox/$id"
        FileRepositoryBuilder().setGitDir(gitDir).setBare().build().use { repo ->
            val results = Git(repo).push()
                .setRemote(remoteUrl)
                .setRefSpecs(RefSpec("${OrphanCommitWriter.pendingRef(id)}:$target"))
                .setTimeout(TRANSPORT_TIMEOUT_SECONDS)
                .call()
            val update = results.firstOrNull()?.getRemoteUpdate(target)
                ?: return PushOutcome.Rejected("NO_RESULT", "the server returned no status for $target")
            return when (update.status) {
                RemoteRefUpdate.Status.OK -> PushOutcome.Pushed
                RemoteRefUpdate.Status.UP_TO_DATE -> PushOutcome.AlreadyThere
                else -> PushOutcome.Rejected(update.status.name, update.message)
            }
        }
    }

    private companion object {
        /** JGit installs no read timeout unless asked; a dropped connection then blocks forever. */
        const val TRANSPORT_TIMEOUT_SECONDS = 300
    }
}
