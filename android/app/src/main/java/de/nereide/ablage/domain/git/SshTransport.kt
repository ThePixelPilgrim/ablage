package de.nereide.ablage.domain.git

import org.eclipse.jgit.transport.SshSessionFactory
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import org.eclipse.jgit.transport.sshd.SshdSessionFactory
import org.eclipse.jgit.transport.sshd.SshdSessionFactoryBuilder
import java.io.File
import java.security.KeyPair

/**
 * Registers JGit's MINA-backed SSH transport with the app's in-memory key and a
 * host-key policy. Call after [SshdEnvironment.install].
 *
 * Idempotent on purpose. Every caller — `RemoteProbe` on each Verify, `PushWorker`
 * on each run — installs before it connects, because none of them can know whether
 * another has run first in this process. JGit caches the factory process-wide, so
 * building a new one per operation opens a new connection pool and a forge that
 * limits concurrent SSH connections answers with a bare end-of-stream that looks
 * like a network fault (Strohhalm's `JGitMirror.kt:360-390`). So: same public key
 * and same host-key database means the installed factory is kept — and merely put
 * back into JGit's slot if something else took it — and a real change closes the
 * outgoing factory rather than leaking its threads.
 */
object SshTransport {

    private var installed: SshdSessionFactory? = null
    private var installedKey: ByteArray? = null
    private var installedHostKeys: ServerKeyDatabase? = null

    @Synchronized
    fun install(keyPair: KeyPair, hostKeys: ServerKeyDatabase) {
        // The encoded public key, not the KeyPair identity: `SshKeyStore.keyPair()`
        // is free to hand back a fresh object for the same key material.
        val publicKey: ByteArray = keyPair.public.encoded
        val current = installed
        if (current != null && installedHostKeys === hostKeys && installedKey.contentEquals(publicKey)) {
            if (SshSessionFactory.getInstance() !== current) SshSessionFactory.setInstance(current)
            return
        }
        val home = SshdEnvironment.homeDir()
        val factory = SshdSessionFactoryBuilder()
            .setPreferredAuthentications("publickey")
            .setHomeDirectory(home)
            .setSshDirectory(File(home, ".ssh"))
            .setDefaultKeysProvider { listOf(keyPair) }
            .setServerKeyDatabase { _, _ -> hostKeys }
            .build(null)
        SshSessionFactory.setInstance(factory)
        installed = factory
        installedKey = publicKey
        installedHostKeys = hostKeys
        current?.close()
    }
}
