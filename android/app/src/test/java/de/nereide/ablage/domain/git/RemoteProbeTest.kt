package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.ssh.SshKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator

class RemoteProbeTest {

    @get:Rule val tmp = TemporaryFolder()

    private val server = ReceivePackServer(tmp)
    private lateinit var remote: File
    private lateinit var gitDir: File
    private lateinit var keys: SshKeyStore

    // SshdEnvironment is a process-wide latch SshdEnvironmentTest asserts on; save
    // and restore instead of claiming the slot (the same trick as Strohhalm).
    private var previousHome: Any? = null
    private val homeField = SshdEnvironment::class.java.getDeclaredField("home").apply { isAccessible = true }

    @Before
    fun setUp() {
        AndroidSystemReader.install()
        previousHome = homeField.get(SshdEnvironment)
        homeField.set(SshdEnvironment, null)
        SshdEnvironment.install(tmp.newFolder("sshd-home"))

        remote = tmp.newFolder("remote.git")
        ProcessBuilder("git", "init", "--bare", "-b", "main", remote.absolutePath).start().waitFor()
        server.start()

        // RSA: sshd 2.14 handles Ed25519 only through the net.i2p provider (the
        // app's real keys); JDK EdEC keys arrive in 2.15.
        val clientKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        // Deliberately no `SshTransport.install` here. Verify is normally the very
        // first network operation on a fresh install, so the probe has to install
        // the transport itself; installing it from the test would hide a probe that
        // does not, and the bug would only show up on a real phone.
        keys = FixedKeyStore(clientKey)
        gitDir = File(tmp.root, "phone.git")
    }

    @After
    fun tearDown() {
        server.stop()
        homeField.set(SshdEnvironment, previousHome)
    }

    @Test
    fun `an unpinned remote reports the fingerprint for the user to confirm`() = runBlocking {
        val result = RemoteProbe(gitDir, keys).probe(server.url(remote), pinned = null)
        assertEquals(ProbeResult.FirstUse(server.hostKeyFingerprint()), result)
    }

    @Test
    fun `the pinned remote verifies`() = runBlocking {
        val result = RemoteProbe(gitDir, keys).probe(server.url(remote), pinned = server.hostKeyFingerprint())
        assertEquals(ProbeResult.Trusted(server.hostKeyFingerprint()), result)
    }

    @Test
    fun `a changed host key fails with the mismatch, not with a network error`() = runBlocking {
        val result = RemoteProbe(gitDir, keys).probe(server.url(remote), pinned = "SHA256:notthisone")
        assertTrue("got $result", result is ProbeResult.Failed)
        assertEquals(SyncErrorCode.HOST_KEY_MISMATCH, (result as ProbeResult.Failed).error.code)
    }

    @Test
    fun `probing leaves no ref behind that could be mistaken for a pending item`() = runBlocking {
        RemoteProbe(gitDir, keys).probe(server.url(remote), pinned = null)
        OrphanCommitWriter(gitDir).use { writer -> assertTrue(writer.pendingIds().isEmpty()) }
        // Read the bare remote directly — it is a directory in this process's
        // temp folder. `git ls-remote ssh://git@127.0.0.1:<port>/…` would run the
        // *system* OpenSSH client against the in-process MINA server, whose
        // freshly generated host key it has never seen: it fails with "Host key
        // verification failed." and, with stderr merged in, that text alone would
        // fail the assertion whatever the dry run did.
        val heads = ProcessBuilder(
            "git", "--git-dir=" + remote.absolutePath, "for-each-ref", "--format=%(refname)", "refs/heads",
        ).redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        assertTrue("the dry run must not create a branch:\n$heads", heads.isBlank())
    }

    @Test
    fun `probing waits for the host-key gate instead of overwriting a push's expectation`() = runBlocking {
        // Stand in for a drain that is mid-connection: it holds the gate and has
        // set the strict expectation. The probe must not touch it until the gate
        // is free, or the drain's key exchange would read trust-on-first-use.
        PinnedHostKeys.gate.lock()
        PinnedHostKeys.expect(pinned = "SHA256:thedrainspin", trustOnFirstUse = false)

        val probe = async(Dispatchers.IO) { RemoteProbe(gitDir, keys).probe(server.url(remote), pinned = null) }
        try {
            repeat(20) { delay(10) }
            assertTrue("the probe must not have started", probe.isActive)
            assertNull("the drain's expectation must be untouched", PinnedHostKeys.observed())
        } finally {
            // Always: the gate is process-wide, and leaving it held would hang
            // every later test rather than fail this one.
            if (PinnedHostKeys.gate.isLocked) PinnedHostKeys.gate.unlock()
        }
        assertEquals(ProbeResult.FirstUse(server.hostKeyFingerprint()), probe.await())
    }

    /** The device's key pair without the Android Keystore behind it. */
    private class FixedKeyStore(private val pair: KeyPair) : SshKeyStore {
        override fun hasKey(): Boolean = true
        override suspend fun keyPair(): KeyPair = pair
        override suspend fun publicKeyLine(): String = "ssh-rsa AAAAtest ablage@test"
        override suspend fun regenerate(): KeyPair = pair
    }
}
