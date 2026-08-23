package de.nereide.ablage.domain.git

import org.eclipse.jgit.transport.SshSessionFactory
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import org.eclipse.jgit.transport.sshd.SshdSessionFactoryBuilder
import java.io.File
import java.security.KeyPair

/**
 * Registers JGit's MINA-backed SSH transport with the app's in-memory key and a
 * host-key policy. The factory is built once; JGit caches it process-wide.
 * Call after [SshdEnvironment.install].
 */
object SshTransport {
    @Synchronized
    fun install(keyPair: KeyPair, hostKeys: ServerKeyDatabase) {
        val home = SshdEnvironment.homeDir()
        val factory = SshdSessionFactoryBuilder()
            .setPreferredAuthentications("publickey")
            .setHomeDirectory(home)
            .setSshDirectory(File(home, ".ssh"))
            .setDefaultKeysProvider { listOf(keyPair) }
            .setServerKeyDatabase { _, _ -> hostKeys }
            .build(null)
        SshSessionFactory.setInstance(factory)
    }
}
