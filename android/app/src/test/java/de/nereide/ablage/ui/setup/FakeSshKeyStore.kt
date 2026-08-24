package de.nereide.ablage.ui.setup

import de.nereide.ablage.domain.ssh.SshKeyStore
import java.security.KeyPair
import java.security.KeyPairGenerator

/** An RSA pair stands in for the app's Ed25519 one; nothing here signs anything. */
class FakeSshKeyStore(private val line: String = "ssh-ed25519 AAAAfake ablage@test") : SshKeyStore {

    private val pair: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    override fun hasKey(): Boolean = true
    override suspend fun keyPair(): KeyPair = pair
    override suspend fun publicKeyLine(): String = line
    override suspend fun regenerate(): KeyPair = pair
}
