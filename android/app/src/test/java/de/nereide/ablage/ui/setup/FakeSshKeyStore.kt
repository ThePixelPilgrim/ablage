package de.nereide.ablage.ui.setup

import de.nereide.ablage.domain.ssh.SshKeyStore
import kotlinx.coroutines.CompletableDeferred
import java.security.KeyPair
import java.security.KeyPairGenerator

/**
 * An RSA pair stands in for the app's Ed25519 one; nothing here signs anything.
 *
 * [gate], when given, holds [publicKeyLine] suspended until the test completes it
 * — the real store suspends too, on the IO hop and on generating a key at first
 * install, and a fake that answers instantly cannot show what happens to the state
 * written while it was away.
 */
class FakeSshKeyStore(
    private val line: String = "ssh-ed25519 AAAAfake ablage@test",
    private val gate: CompletableDeferred<Unit>? = null,
) : SshKeyStore {

    private val pair: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    override fun hasKey(): Boolean = true
    override suspend fun keyPair(): KeyPair = pair
    override suspend fun publicKeyLine(): String {
        gate?.await()
        return line
    }
    override suspend fun regenerate(): KeyPair = pair
}
