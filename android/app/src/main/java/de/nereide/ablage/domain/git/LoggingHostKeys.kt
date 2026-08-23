package de.nereide.ablage.domain.git

import android.util.Log
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
import org.eclipse.jgit.transport.CredentialsProvider
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import java.net.InetSocketAddress
import java.security.PublicKey

/**
 * SPIKE ONLY — trusts every host key and logs its fingerprint. The real app pins
 * on first use via HostKeyVerifier; this class is deleted by the app plan.
 */
object LoggingHostKeys : ServerKeyDatabase {
    @Volatile var lastFingerprint: String? = null

    override fun lookup(connectAddress: String?, remoteAddress: InetSocketAddress?, config: ServerKeyDatabase.Configuration?): List<PublicKey> = emptyList()

    override fun accept(connectAddress: String?, remoteAddress: InetSocketAddress?, serverKey: PublicKey?, config: ServerKeyDatabase.Configuration?, provider: CredentialsProvider?): Boolean {
        val fp = KeyUtils.getFingerPrint(BuiltinDigests.sha256, serverKey)
        lastFingerprint = fp
        Log.w("AblageSpike", "accepting host $connectAddress with key $fp (SPIKE: no pinning)")
        return true
    }
}
