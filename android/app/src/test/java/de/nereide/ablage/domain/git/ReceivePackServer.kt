package de.nereide.ablage.domain.git

import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.pubkey.AcceptAllPublickeyAuthenticator
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.command.CommandFactory
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * An in-process SSH server that execs the real `git receive-pack` for whatever
 * path the client names. Copied from Strohhalm's MirrorEndToEndTest, which did the
 * same for upload-pack; the quoting and flush-per-chunk notes there still apply.
 */
class ReceivePackServer(private val tmp: TemporaryFolder) {
    private lateinit var server: SshServer

    fun start(): Int {
        server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider(File(tmp.newFolder("hostkey"), "host.ser").toPath())
            publickeyAuthenticator = AcceptAllPublickeyAuthenticator.INSTANCE
            setCommandFactory(GitCommandFactory())
            start()
        }
        return server.port
    }

    fun stop() {
        if (::server.isInitialized) server.stop(true)
    }

    fun url(repo: File): String = "ssh://git@127.0.0.1:${server.port}${repo.absolutePath}"

    /** The SHA256 fingerprint of the generated host key, in OpenSSH form. */
    fun hostKeyFingerprint(): String =
        KeyUtils.getFingerPrint(BuiltinDigests.sha256, server.keyPairProvider.loadKeys(null).first().public)

    /** `git-receive-pack '<path>'` arrives single-quoted, exactly as git sends it. */
    private class GitCommandFactory : CommandFactory {
        override fun createCommand(channel: ChannelSession, command: String): Command = object : Command {
            private lateinit var out: OutputStream
            private lateinit var err: OutputStream
            private lateinit var input: InputStream
            private var callback: ExitCallback? = null
            private var process: Process? = null

            override fun setInputStream(value: InputStream) { input = value }
            override fun setOutputStream(value: OutputStream) { out = value }
            override fun setErrorStream(value: OutputStream) { err = value }
            override fun setExitCallback(value: ExitCallback) { callback = value }

            override fun start(session: ChannelSession, env: Environment) {
                val verb = command.substringBefore(' ').removePrefix("git-")
                require(verb == "receive-pack" || verb == "upload-pack") { "unexpected command $command" }
                val path = command.substringAfter(' ').trim().trim('\'')
                val started = ProcessBuilder("git", verb, path).apply {
                    env.env["GIT_PROTOCOL"]?.let { environment()["GIT_PROTOCOL"] = it }
                }.start()
                process = started
                pump(input, started.outputStream, closeTarget = true)
                pump(started.inputStream, out, closeTarget = false)
                pump(started.errorStream, err, closeTarget = false)
                Thread {
                    val code = started.waitFor()
                    runCatching { out.flush() }
                    callback?.onExit(code)
                }.apply { isDaemon = true }.start()
            }

            override fun destroy(session: ChannelSession) { process?.destroy() }

            private fun pump(from: InputStream, to: OutputStream, closeTarget: Boolean) {
                Thread {
                    runCatching {
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = from.read(buffer)
                            if (n < 0) break
                            to.write(buffer, 0, n)
                            to.flush() // sshd and the process both buffer; copyTo would stall
                        }
                        to.flush()
                        if (closeTarget) to.close()
                    }
                }.apply { isDaemon = true }.start()
            }
        }
    }
}
