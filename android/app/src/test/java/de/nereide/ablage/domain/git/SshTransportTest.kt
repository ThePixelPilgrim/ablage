package de.nereide.ablage.domain.git

import org.eclipse.jgit.transport.SshSessionFactory
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.KeyPairGenerator

class SshTransportTest {

    @get:Rule val tmp = TemporaryFolder()

    // RSA rather than Ed25519 for the same reason as RemoteProbeTest: sshd 2.14
    // only handles Ed25519 through the net.i2p provider the app supplies.
    private val keyA = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val keyB = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    // SshdEnvironment is a process-wide latch SshdEnvironmentTest asserts on, and
    // SshSessionFactory is a process-wide singleton other tests install into: save
    // and restore both instead of claiming them.
    private var previousHome: Any? = null
    private var previousFactory: SshSessionFactory? = null
    private val homeField = SshdEnvironment::class.java.getDeclaredField("home").apply { isAccessible = true }

    @Before
    fun setUp() {
        AndroidSystemReader.install()
        previousHome = homeField.get(SshdEnvironment)
        homeField.set(SshdEnvironment, null)
        SshdEnvironment.install(tmp.newFolder("sshd-home"))
        previousFactory = SshSessionFactory.getInstance()
    }

    @After
    fun tearDown() {
        SshSessionFactory.setInstance(previousFactory)
        homeField.set(SshdEnvironment, previousHome)
    }

    @Test
    fun `installing the same key twice keeps the factory JGit already caches`() {
        SshTransport.install(keyA, PinnedHostKeys)
        val first = SshSessionFactory.getInstance()
        SshTransport.install(keyA, PinnedHostKeys)
        assertSame(
            "a second factory is a second connection pool; the forge answers the extra connections with an EOF",
            first,
            SshSessionFactory.getInstance(),
        )
    }

    @Test
    fun `a different key replaces the factory`() {
        SshTransport.install(keyA, PinnedHostKeys)
        val first = SshSessionFactory.getInstance()
        SshTransport.install(keyB, PinnedHostKeys)
        assertNotSame(first, SshSessionFactory.getInstance())
    }

    @Test
    fun `install puts the cached factory back when something else took the global slot`() {
        SshTransport.install(keyA, PinnedHostKeys)
        val ours = SshSessionFactory.getInstance()
        SshSessionFactory.setInstance(null)

        SshTransport.install(keyA, PinnedHostKeys)

        assertNotNull(SshSessionFactory.getInstance())
        assertSame("the same key must not build a second factory", ours, SshSessionFactory.getInstance())
    }
}
