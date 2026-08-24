package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * A host presented a key other than the pinned one, surfaced as a thrown
 * exception. Distinct from every other failure because it may indicate
 * interception rather than an outage.
 *
 * It is not what the normal path uses: [PinnedHostKeys.accept] never throws by
 * design — an exception out of key exchange is swallowed by MINA and reaches
 * JGit as an unexplained short read — so it records the reason in
 * [PinnedHostKeys.rejection] instead. This type exists so that a host-key
 * failure that does arrive as an exception, wrapped somewhere in JGit's or
 * MINA's transport internals, still classifies to `HOST_KEY_MISMATCH` rather
 * than to `UNKNOWN`.
 */
class HostKeyMismatchException(
    val stored: String,
    val presented: String,
) : Exception("host key mismatch: expected $stored, got $presented")

/**
 * Translates library exceptions and ref-update statuses into [SyncError]. This is
 * the single boundary at which JGit and MINA SSHD types may be inspected; nothing
 * above `domain/git` ever sees a `TransportException`.
 *
 * Classification walks the whole cause chain because the interesting exception is
 * almost never the outermost one — JGit reports "remote hung up unexpectedly" for
 * a timeout, a rejected key and a closed session alike.
 */
object GitErrors {

    fun fromException(t: Throwable): SyncError {
        for (cause in causeChain(t)) {
            classify(cause)?.let { return it }
        }
        return SyncError(SyncErrorCode.UNKNOWN, t.message)
    }

    /**
     * A ref update the server answered and refused. The status name is always
     * included: it is the only part a bug report can be matched on.
     */
    fun fromRejection(status: String, message: String?): SyncError {
        val detail = if (message.isNullOrBlank()) status else "$status: $message"
        val code = message?.let { classifyMessage(it)?.code } ?: SyncErrorCode.REMOTE_REJECTED
        return SyncError(code, detail)
    }

    private fun classify(t: Throwable): SyncError? = when (t) {
        is HostKeyMismatchException ->
            SyncError(SyncErrorCode.HOST_KEY_MISMATCH, "expected ${t.stored}, got ${t.presented}")
        is UnknownHostException -> SyncError(SyncErrorCode.HOST_UNREACHABLE, t.message)
        is SocketTimeoutException -> SyncError(SyncErrorCode.HOST_UNREACHABLE, t.message)
        else -> t.message?.let(::classifyMessage)
    }

    private fun classifyMessage(message: String): SyncError? {
        val lower = message.lowercase()
        return when {
            "auth fail" in lower ||
                "permission denied" in lower ||
                // How MINA reports a rejected public key.
                "no more authentication" in lower ||
                "publickey" in lower ->
                SyncError(SyncErrorCode.AUTH_FAILED, message)

            "connection refused" in lower ||
                "unreachable" in lower ||
                "connection reset" in lower ||
                "timed out" in lower ->
                SyncError(SyncErrorCode.HOST_UNREACHABLE, message)

            "corrupt" in lower || "invalid object" in lower || "checksum mismatch" in lower ->
                SyncError(SyncErrorCode.LOCAL_CORRUPT, message)

            "not found" in lower || "does not appear to be a git repository" in lower ->
                SyncError(SyncErrorCode.REMOTE_REJECTED, message)

            else -> null
        }
    }

    private fun causeChain(t: Throwable): Sequence<Throwable> =
        generateSequence(t) { current -> current.cause.takeIf { it !== current } }
}
