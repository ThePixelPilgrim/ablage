package de.nereide.ablage.domain.git

import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPairGenerator

class OrphanCommitPushTest {

    @get:Rule val tmp = TemporaryFolder()

    private val server = ReceivePackServer(tmp)
    private lateinit var remote: File

    // SshdEnvironment is a process-wide latch that SshdEnvironmentTest asserts on;
    // save and restore instead of claiming the slot (same trick as Strohhalm).
    private var previousHome: Any? = null
    private val homeField = SshdEnvironment::class.java.getDeclaredField("home").apply { isAccessible = true }

    private fun git(vararg args: String, cwd: File): String {
        val p = ProcessBuilder("git", *args).directory(cwd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals("git ${args.joinToString(" ")} failed:\n$out", 0, p.waitFor())
        return out.trim()
    }

    private fun source(bytes: ByteArray) = StreamSource(bytes.size.toLong()) { bytes.inputStream() }

    @Before
    fun setUp() {
        AndroidSystemReader.install()
        previousHome = homeField.get(SshdEnvironment)
        homeField.set(SshdEnvironment, null)
        SshdEnvironment.install(tmp.newFolder("sshd-home"))

        remote = tmp.newFolder("remote.git")
        git("init", "--bare", "-b", "main", remote.absolutePath, cwd = tmp.root)
        server.start()

        // RSA: sshd 2.14 handles Ed25519 only via the net.i2p provider (the app's
        // real keys); JDK EdEC keys arrive in 2.15. Same as Strohhalm's tests.
        val clientKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        SshTransport.install(clientKey, AcceptAnyHostKey)
    }

    @After
    fun tearDown() {
        server.stop()
        homeField.set(SshdEnvironment, previousHome)
    }

    @Test
    fun `an item becomes a parentless commit on inbox slash id and survives git fsck`() {
        val id = "20260822T140000Z-7f3a"
        val gitDir = File(tmp.root, "phone.git")
        val json = "{\n  \"id\": \"$id\",\n  \"tags\": []\n}\n".toByteArray()
        val writer = OrphanCommitWriter(gitDir)
        val commit = writer.writeItem(
            id = id,
            files = mapOf(
                "item.json" to source(json),
                "files/01-a.txt" to source("hello\n".toByteArray()),
                "files/02-b.bin" to source(byteArrayOf(0, 1, 2)),
            ),
            message = "ablage: $id hello",
        )
        assertEquals(listOf(id), writer.pendingIds())

        val outcome = InboxPusher(gitDir).push(server.url(remote), id)
        assertEquals(PushOutcome.Pushed, outcome)

        val files = git("ls-tree", "-r", "--name-only", "inbox/$id", cwd = remote)
        assertEquals(
            "items/2026/08/$id/files/01-a.txt\nitems/2026/08/$id/files/02-b.bin\nitems/2026/08/$id/item.json",
            files,
        )
        assertEquals(String(json), git("cat-file", "-p", "inbox/$id:items/2026/08/$id/item.json", cwd = remote) + "\n")
        assertEquals("must be parentless", "", git("log", "-1", "--format=%P", "inbox/$id", cwd = remote))
        assertEquals("ablage: $id hello", git("log", "-1", "--format=%s", "inbox/$id", cwd = remote))
        assertEquals(commit, git("rev-parse", "inbox/$id", cwd = remote))
        git("fsck", "--strict", cwd = remote)

        // Pushing the same item again is not an error (acknowledgement lost, retried).
        assertEquals(PushOutcome.AlreadyThere, InboxPusher(gitDir).push(server.url(remote), id))

        writer.forget(id)
        assertTrue(writer.pendingIds().isEmpty())
        writer.close()
    }

    @Test
    fun `a different commit under the same id is rejected, not overwritten`() {
        val id = "20260822T140100Z-0001"
        val gitDir = File(tmp.root, "phone.git")
        val writer = OrphanCommitWriter(gitDir)
        writer.writeItem(id, mapOf("item.json" to source("a".toByteArray())), "one")
        assertEquals(PushOutcome.Pushed, InboxPusher(gitDir).push(server.url(remote), id))
        writer.forget(id)
        writer.writeItem(id, mapOf("item.json" to source("b".toByteArray())), "two")
        val outcome = InboxPusher(gitDir).push(server.url(remote), id)
        assertTrue("got $outcome", outcome is PushOutcome.Rejected)
        assertEquals("a", git("cat-file", "-p", "inbox/$id:items/2026/08/$id/item.json", cwd = remote))
        writer.close()
    }
}

/** Test-only: trust every host key. The app pins; that is the next plan's work. */
object AcceptAnyHostKey : ServerKeyDatabase {
    override fun lookup(connectAddress: String?, remoteAddress: java.net.InetSocketAddress?, config: ServerKeyDatabase.Configuration?) =
        emptyList<java.security.PublicKey>()
    override fun accept(connectAddress: String?, remoteAddress: java.net.InetSocketAddress?, serverKey: java.security.PublicKey?, config: ServerKeyDatabase.Configuration?, provider: org.eclipse.jgit.transport.CredentialsProvider?) = true
}
