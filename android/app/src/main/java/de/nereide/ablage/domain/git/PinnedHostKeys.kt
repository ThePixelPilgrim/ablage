package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.ssh.HostKeyDecision
import de.nereide.ablage.domain.ssh.HostKeyVerifier
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
import org.eclipse.jgit.transport.CredentialsProvider
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import java.net.InetSocketAddress
import java.security.PublicKey
import java.util.concurrent.atomic.AtomicReference

/**
 * Trust-on-first-use host-key pinning for every SSH connection the app makes.
 *
 * An object rather than an instance per push, because JGit caches its session
 * factory process-wide: building a new factory per operation opens a new
 * connection pool, which a forge that limits concurrent SSH connections answers
 * with an unexplained EOF. The per-operation state therefore lives in
 * [expect]ation, which this database consults on each connection.
 *
 * [accept] never throws. MINA calls it during key exchange, and an exception —
 * or a bare `false` — merely closes the session; the cause never reaches JGit,
 * which then reports a "short read" that looks like a network fault. The reason
 * is recorded in [rejection] instead, and callers prefer it over whatever JGit
 * ended up reporting.
 */
object PinnedHostKeys : ServerKeyDatabase {

    private class Expectation(val pinned: String?, val trustOnFirstUse: Boolean)

    private val expectation = AtomicReference(Expectation(null, false))
    private val observed = AtomicReference<String?>(null)
    private val rejection = AtomicReference<SyncError?>(null)

    /** Call immediately before every connection. Clears the previous outcome. */
    fun expect(pinned: String?, trustOnFirstUse: Boolean) {
        expectation.set(Expectation(pinned?.trim()?.takeIf { it.isNotEmpty() }, trustOnFirstUse))
        observed.set(null)
        rejection.set(null)
    }

    /** The fingerprint the server presented on the last connection, if any. */
    fun observed(): String? = observed.get()

    /** Why the last connection was refused here, if it was. */
    fun rejection(): SyncError? = rejection.get()

    override fun lookup(
        connectAddress: String?,
        remoteAddress: InetSocketAddress?,
        config: ServerKeyDatabase.Configuration?,
    ): List<PublicKey> = emptyList()

    override fun accept(
        connectAddress: String?,
        remoteAddress: InetSocketAddress?,
        serverKey: PublicKey?,
        config: ServerKeyDatabase.Configuration?,
        provider: CredentialsProvider?,
    ): Boolean {
        val algorithm = serverKey?.algorithm ?: "unknown"
        val presented = KeyUtils.getFingerPrint(BuiltinDigests.sha256, serverKey)
        if (presented == null) {
            rejection.set(
                SyncError(
                    SyncErrorCode.UNKNOWN,
                    "the server presented no readable host key (algorithm $algorithm)",
                )
            )
            return false
        }
        observed.set(presented)

        val current = expectation.get()
        return when (val decision = HostKeyVerifier.verify(current.pinned, presented)) {
            is HostKeyDecision.Trusted -> true

            is HostKeyDecision.FirstUse ->
                if (current.trustOnFirstUse) {
                    true
                } else {
                    rejection.set(
                        SyncError(
                            SyncErrorCode.NOT_CONFIGURED,
                            "no host key is trusted yet; the server offered $presented ($algorithm)",
                        )
                    )
                    false
                }

            is HostKeyDecision.Mismatch -> {
                rejection.set(
                    SyncError(
                        SyncErrorCode.HOST_KEY_MISMATCH,
                        "expected ${decision.stored}, got ${decision.presented}",
                    )
                )
                false
            }
        }
    }
}
