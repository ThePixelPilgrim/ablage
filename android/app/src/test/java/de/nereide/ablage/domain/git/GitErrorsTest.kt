package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncErrorCode
import org.eclipse.jgit.api.errors.TransportException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class GitErrorsTest {

    @Test
    fun `an unknown host is unreachable, not a mystery`() {
        assertEquals(
            SyncErrorCode.HOST_UNREACHABLE,
            GitErrors.fromException(UnknownHostException("code.nereide.de")).code,
        )
    }

    @Test
    fun `a socket timeout anywhere in the cause chain is unreachable`() {
        val wrapped = TransportException("remote hung up unexpectedly", SocketTimeoutException("read timed out"))
        assertEquals(SyncErrorCode.HOST_UNREACHABLE, GitErrors.fromException(wrapped).code)
    }

    @Test
    fun `a host key mismatch keeps both fingerprints in the detail`() {
        val error = GitErrors.fromException(HostKeyMismatchException("SHA256:aaa", "SHA256:bbb"))
        assertEquals(SyncErrorCode.HOST_KEY_MISMATCH, error.code)
        assertEquals("expected SHA256:aaa, got SHA256:bbb", error.detail)
    }

    @Test
    fun `MINA's rejected public key is an auth failure, whatever wraps it`() {
        val wrapped = TransportException("session down", IOException("No more authentication methods available"))
        assertEquals(SyncErrorCode.AUTH_FAILED, GitErrors.fromException(wrapped).code)
        assertEquals(SyncErrorCode.AUTH_FAILED, GitErrors.fromException(IOException("Permission denied (publickey)")).code)
    }

    @Test
    fun `a corrupt local object database is named as such`() {
        assertEquals(SyncErrorCode.LOCAL_CORRUPT, GitErrors.fromException(IOException("Invalid object id")).code)
        assertEquals(SyncErrorCode.LOCAL_CORRUPT, GitErrors.fromException(IOException("Packfile corrupt")).code)
    }

    @Test
    fun `anything unrecognised is UNKNOWN and keeps the message`() {
        val error = GitErrors.fromException(IllegalStateException("something else entirely"))
        assertEquals(SyncErrorCode.UNKNOWN, error.code)
        assertEquals("something else entirely", error.detail)
    }

    @Test
    fun `a ref update rejection reports the server's own words`() {
        val error = GitErrors.fromRejection("REJECTED_OTHER_REASON", "pre-receive hook declined")
        assertEquals(SyncErrorCode.REMOTE_REJECTED, error.code)
        assertEquals("REJECTED_OTHER_REASON: pre-receive hook declined", error.detail)
    }

    @Test
    fun `a rejection without a message still says which status came back`() {
        assertEquals("REJECTED_NONFASTFORWARD", GitErrors.fromRejection("REJECTED_NONFASTFORWARD", null).detail)
    }

    @Test
    fun `a rejection whose message names an auth problem is classified as one`() {
        assertEquals(
            SyncErrorCode.AUTH_FAILED,
            GitErrors.fromRejection("REJECTED_OTHER_REASON", "Permission denied to push").code,
        )
    }
}
